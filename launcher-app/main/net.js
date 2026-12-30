'use strict';
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const crypto = require('crypto');
const { pipeline } = require('stream/promises');
const { Transform } = require('stream');

const USER_AGENT = 'Luancher/0.6.0';
const pause = i => new Promise(resolve => setTimeout(resolve, 400 * 2 ** i));
const diskError = e => ['ENOSPC', 'EDQUOT', 'EACCES', 'EPERM', 'EBUSY', 'EROFS'].includes(e.code);
function explain(e) {
  if (['ENOSPC', 'EDQUOT'].includes(e.code)) return new Error('Disk full. Free up space and try again.');
  if (diskError(e)) return new Error('Cannot write the file. Close the game and check folder permissions.');
  const code = e.cause?.code || e.code;
  if (['ECONNRESET', 'ERR_STREAM_PREMATURE_CLOSE', 'UND_ERR_SOCKET', 'EPIPE'].includes(code)) {
    return new Error('Incomplete download. Retry to resume.');
  }
  if (['ENETUNREACH', 'ENOTFOUND', 'ECONNREFUSED', 'EAI_AGAIN', 'ETIMEDOUT', 'EHOSTUNREACH'].includes(code)) {
    return new Error('Connection failed. Check your internet connection and retry.');
  }
  if (e.name === 'TimeoutError' || e.name === 'AbortError' || e.message === 'fetch failed' || e.cause?.code?.startsWith('UND_ERR_')) {
    return new Error('Connection failed. Check your internet connection and retry.');
  }
  return e;
}

const redirects = new Set([301, 302, 303, 307, 308]);
const blocked = () => Object.assign(new Error('Unsafe or repeated download redirect. Check the source and retry.'), { permanent: true });

// Only public, credential-free GETs. Signed asset links keep their exact query.
// The mrpack format adds its own stricter host check to every step.
async function fetchDownload(url, { signal, headers } = {}, fetcher = fetch, check) {
  const seen = new Set();
  const safeHeaders = { 'User-Agent': USER_AGENT };
  for (const [name, value] of Object.entries(headers || {})) {
    if (/^(range|accept-encoding|accept)$/i.test(name)) safeHeaders[name] = value;
  }
  let next = url, previous;
  for (;;) {
    signal?.throwIfAborted();
    let dest;
    try { dest = new URL(next, previous); } catch { throw blocked(); }
    const host = dest.hostname.toLowerCase().replace(/\.$/, '');
    if (dest.protocol !== 'https:' || dest.username || dest.password || dest.port || dest.hash ||
        !host.includes('.') || host.endsWith('.localhost') || host.endsWith('.local') ||
        /^[\d.]+$/.test(host) || seen.has(dest.href) || seen.size > 5) throw blocked();
    check?.(dest.href);
    seen.add(dest.href);
    const response = await fetcher(dest.href, { redirect: 'manual', credentials: 'omit', signal, headers: safeHeaders });
    if (!redirects.has(response.status)) return response;
    await response.body?.cancel();
    next = response.headers.get('location');
    if (!next?.trim()) throw blocked();
    previous = dest;
  }
}

async function fetchWithRetry(url, options = {}, attempts = 4) {
  for (let i = 0; ; i++) {
    try {
      const res = await fetchDownload(url, { signal: AbortSignal.timeout(20000), ...options });
      if (res.ok) return res;
      await res.body?.cancel();
      const hint = res.status === 429 ? 'Too many requests. Wait a minute and try again.'
        : 'Download unavailable. Check your connection and try again later.';
      const error = new Error('HTTP ' + res.status + ' · ' + hint);
      error.status = res.status;
      error.permanent = res.status < 500 && ![408, 429].includes(res.status);
      throw error;
    } catch (e) {
      if (e.permanent || i + 1 >= attempts || options.signal?.aborted) throw explain(e);
      await pause(i);
    }
  }
}

async function getJson(url, attempts) {
  try { return await (await fetchWithRetry(url, {}, attempts)).json(); }
  catch (e) {
    if (e instanceof SyntaxError) throw new Error('Download unavailable. Check your connection and try again later.');
    throw explain(e);
  }
}

async function hashFile(file, algorithm) {
  const hash = crypto.createHash(algorithm);
  for await (const chunk of fs.createReadStream(file)) hash.update(chunk);
  return hash.digest('hex');
}
const sha1File = file => hashFile(file, 'sha1');

async function exists(file) {
  try { await fsp.access(file); return true; } catch { return false; }
}

async function isValid(file, sha1, size, sha256) {
  try {
    const st = await fsp.stat(file);
    if (!st.isFile() || (size != null ? st.size !== size : !st.size)) return false;
    if (sha256 && await hashFile(file, 'sha256') !== sha256.toLowerCase()) return false;
    return !sha1 || await sha1File(file) === sha1.toLowerCase();
  } catch { return false; }
}

// Only append bytes when a published digest lets us verify the complete file.
// A server can ignore Range, so a 200 response always starts a new file.
async function transfer({ url, size, sha1, sha256, progress }, tmp) {
  let offset = 0;
  if (sha1 || sha256) {
    offset = (await fsp.stat(tmp).catch(() => null))?.size || 0;
    // Mojang sometimes publishes a hash without a size. A completed part
    // stranded between verification and rename is usable even offline.
    if (offset && (size == null || size === offset) && await isValid(tmp, sha1, size, sha256)) return;
    if (offset && size != null && offset >= size) offset = 0;
  }
  const controller = new AbortController();
  const timeout = () => controller.abort();
  const timer = setTimeout(timeout, 30000);
  try {
    const headers = { 'Accept-Encoding': 'identity' };
    if (offset) headers.Range = 'bytes=' + offset + '-';
    const res = await fetchWithRetry(url, { headers, signal: controller.signal }, 1);
    let total = size;
    if (res.status === 206) {
      const range = /^bytes (\d+)-(\d+)\/(\d+)$/.exec(res.headers.get('content-range'));
      if (!offset || !range || +range[1] !== offset || +range[2] !== +range[3] - 1 || (size != null && +range[3] !== size)) {
        await fsp.rm(tmp, { force: true });
        throw new Error('Invalid download range. Retry the download.');
      }
      total = +range[3];
    } else if (res.status === 200) {
      offset = 0;
      if (total == null && !res.headers.get('content-encoding') && res.headers.has('content-length')) total = Number(res.headers.get('content-length'));
    } else throw new Error('Download unavailable. Check your connection and try again later.');
    let written = offset;
    let last = 0;
    const measure = new Transform({
      transform(chunk, _encoding, next) {
        timer.refresh();
        written += chunk.length;
        if (total != null && written > total) return next(new Error('Download size mismatch. Retry the download.'));
        if (progress && Date.now() - last >= 120) { last = Date.now(); progress(written, total); }
        next(null, chunk);
      },
    });
    await pipeline(res.body, measure, fs.createWriteStream(tmp, { flags: offset ? 'a' : 'w' }));
    clearTimeout(timer);
    if (total != null && written < total) throw new Error('Incomplete download. Retry to resume.');
    if (!await isValid(tmp, sha1, total, sha256)) {
      await fsp.rm(tmp, { force: true });
      throw new Error('Checksum mismatch. Retry the download.');
    }
    progress?.(written, total || written);
  } catch (e) {
    if (e.status === 416 && offset) { await fsp.rm(tmp, { force: true }); e.permanent = false; }
    throw e;
  } finally { clearTimeout(timer); controller.abort(); }
}

async function download(options) {
  const { dest, sha1, sha256, size, mirrors = [] } = options;
  const tmp = dest + '.part';
  try {
    if (!options.force && await isValid(dest, sha1, size, sha256)) return false;
    await fsp.mkdir(path.dirname(dest), { recursive: true });
    for (const local of mirrors) {
      if (local && (sha1 || sha256) && await isValid(local, sha1, size, sha256)) {
        await fsp.copyFile(local, tmp);
        if (await isValid(tmp, sha1, size, sha256)) { await fsp.rename(tmp, dest); return true; }
      }
    }
    for (let i = 0; ; i++) {
      try { await transfer(options, tmp); break; }
      catch (e) {
        if (i >= 3 || e.permanent || diskError(e)) throw e;
        await pause(i);
      }
    }
    await fsp.rename(tmp, dest);
    return true;
  } catch (e) { throw explain(e); }
}

// Drain in-flight writes before releasing the installation lock on failure.
async function runPool(tasks, concurrency, onProgress) {
  let done = 0, index = 0, failure;
  await Promise.all(Array.from({ length: Math.min(concurrency, tasks.length) }, async () => {
    while (!failure && index < tasks.length) {
      try {
        await tasks[index++]();
        done++;
        onProgress?.(done, tasks.length);
      } catch (e) { failure ||= e; }
    }
  }));
  if (failure) throw failure;
}

module.exports = { fetchDownload, fetchWithRetry, getJson, download, runPool, isValid, exists, sha1File, explain };
