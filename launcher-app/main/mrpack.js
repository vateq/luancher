'use strict';
const crypto = require('node:crypto');
const { openZip, parts, invalid, checksum, verify } = require('./pack-zip');
const { unsafe } = require('./local-files');
const { fetchDownload } = require('./net');

const hosts = new Set(['cdn.modrinth.com', 'github.com', 'raw.githubusercontent.com', 'gitlab.com']);
const forbidden = 'The modpack uses a download host that is not allowed.';
const offline = 'Connection failed. Check your internet connection and retry.';
// A release URL can point to a signed asset on the service's CDN. These
// additional hosts are never valid in modrinth.index.json itself.
function redirectHost(url, origin) {
  const host = url.hostname;
  if (origin === 'github.com' || origin === 'raw.githubusercontent.com') {
    return host.endsWith('.githubusercontent.com') || host === 'codeload.github.com';
  }
  if (origin === 'cdn.modrinth.com') return host === 'cdn-raw.modrinth.com';
  if (origin === 'gitlab.com') {
    return host === 'uploads.gitlab.com' || host === 'gitlab.com' ||
      (host === 'storage.googleapis.com' && /^\/gitlab-(?:gprd-|prd-)?(?:uploads|artifacts|packages)(?:-storage)?\//.test(url.pathname));
  }
  return false;
}
function allowed(url, origin) {
  let parsed;
  try { parsed = new URL(url); } catch { throw new Error(forbidden); }
  if (typeof url !== 'string' || parsed.protocol !== 'https:' ||
      !(hosts.has(parsed.hostname) || redirectHost(parsed, origin)) ||
      parsed.username || parsed.password || parsed.port || parsed.hash) throw new Error(forbidden);
  return parsed.href;
}

async function *download(item, signal, fetcher) {
  let failure = offline;
  for (const url of item.downloads) {
    signal.throwIfAborted();
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 30000);
    try {
      let response;
      try {
        const origin = new URL(url).hostname;
        response = await fetchDownload(url, { signal: AbortSignal.any([signal, controller.signal]),
          headers: { 'Accept-Encoding': 'identity' } }, fetcher, next => allowed(next, origin));
      } catch (e) {
        signal.throwIfAborted();
        if (e.permanent || e.message === forbidden) throw new Error(forbidden);
        continue;
      }
      if (response.status !== 200 || !response.body) {
        await response.body?.cancel();
        failure = 'A modpack file is unavailable. Try again later or choose another pack version.';
        continue;
      }
      const sha1 = crypto.createHash('sha1'), sha512 = crypto.createHash('sha512');
      let length = 0;
      try {
        for await (const chunk of response.body) {
          signal.throwIfAborted();
          timer.refresh();
          length += chunk.length;
          if (length > item.fileSize) throw new Error(checksum);
          sha1.update(chunk);
          sha512.update(chunk);
          yield chunk;
        }
      } catch (e) {
        signal.throwIfAborted();
        throw new Error(e.message === checksum ? checksum : offline);
      }
      if (length !== item.fileSize || sha1.digest('hex') !== item.hashes.sha1.toLowerCase() ||
          sha512.digest('hex') !== item.hashes.sha512.toLowerCase()) throw new Error(checksum);
      return;
    } finally { clearTimeout(timer); controller.abort(); }
  }
  throw new Error(failure);
}

function target(name) {
  const segments = parts(name);
  if (segments.some(s => /^(\.luancher-|luancher-bridge(?:-\d+)?\.json$|launcher-link\.json$)/i.test(s))) throw new Error(unsafe);
  return segments;
}

async function prepare(source, signal, fetcher = global.fetch) {
  const zip = await openZip(source, signal);
  try {
    const index = zip.entries.get('modrinth.index.json');
    verify(index && index.size <= 4 * 1024 * 1024);
    const chunks = [];
    for await (const chunk of zip.content(index)) chunks.push(chunk);
    let doc;
    try { doc = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks))); }
    catch { throw new Error(invalid); }
    verify(doc?.formatVersion === 1 && doc.game === 'minecraft' && typeof doc.name === 'string' &&
      typeof doc.versionId === 'string' && doc.versionId.trim() &&
      doc.name.trim() && Array.isArray(doc.files) && doc.files.length <= 20000 && doc.dependencies?.minecraft);
    const deps = doc.dependencies;
    if (Object.keys(deps).some(k => !['minecraft', 'fabric-loader'].includes(k))) {
      throw new Error('This launcher supports Fabric and vanilla modpacks only.');
    }
    if (Object.hasOwn(deps, 'fabric-loader')) verify(typeof deps['fabric-loader'] === 'string' && deps['fabric-loader']);
    const settings = { name: doc.name, mcVersion: deps.minecraft, loader: deps['fabric-loader'] ? 'fabric' : 'vanilla',
      loaderVersion: deps['fabric-loader'] ?? null };
    const plan = new Map();
    for (const item of doc.files) {
      verify(item && typeof item.path === 'string');
      if (['unsupported', 'optional'].includes(item.env?.client)) continue;
      const path = target(item.path), key = item.path.toLowerCase();
      verify(!plan.has(key) && (item.env == null || item.env.client === 'required') &&
        Number.isSafeInteger(item.fileSize) && item.fileSize >= 0 &&
        typeof item.hashes?.sha1 === 'string' && /^[a-f0-9]{40}$/i.test(item.hashes.sha1) &&
        typeof item.hashes.sha512 === 'string' && /^[a-f0-9]{128}$/i.test(item.hashes.sha512) &&
        Array.isArray(item.downloads) && item.downloads.length);
      const downloads = item.downloads.map(url => allowed(url));
      plan.set(key, { path, size: item.fileSize, data: () => download({ ...item, downloads }, signal, fetcher) });
      if (/^mods\/fabric-api-[^/]+\.jar$/i.test(item.path)) {
        verify(!settings.packApi);
        settings.packApi = { file: path[1], sha1: item.hashes.sha1.toLowerCase() };
      }
    }
    // Client-specific overrides supersede generic overrides, never a hashed file.
    for (const prefix of ['overrides/', 'client-overrides/']) {
      for (const [name, entry] of zip.entries) {
        if (!name.startsWith(prefix)) continue;
        const relative = name.slice(prefix.length), key = relative.toLowerCase();
        const path = target(relative);
        verify(!plan.has(key) || plan.get(key).override);
        plan.set(key, { path, size: entry.size, override: true, data: () => zip.content(entry) });
      }
    }
    let total = 0;
    for (const [key, { size }] of plan) {
      total += size;
      if (size > 1024 ** 3 || total > 8 * 1024 ** 3) {
        throw new Error('Modpack too large. The limits are 1 GiB per file and 8 GiB in total.');
      }
      for (let i = key.indexOf('/'); i >= 0; i = key.indexOf('/', i + 1)) verify(!plan.has(key.slice(0, i)));
    }
    return { settings, total, close: zip.close, async copy(out) {
      for (const item of plan.values()) {
        signal.throwIfAborted();
        await out.write(item.path, item.size, item.data());
      }
    } };
  } catch (e) { await zip.close(); throw e; }
}

module.exports = { prepare };
