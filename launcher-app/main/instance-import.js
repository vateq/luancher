'use strict';
const fs = require('node:fs/promises');
const { Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');
const path = require('node:path');
const { component, directory, regular, unsafe } = require('./local-files');
const { inventory } = require('./backup');

const incomplete = 'Incomplete backup. Choose a finished export without INCOMPLETE.';
const invalid = 'Choose a backup folder containing instance.json and game.';
const version = /^\d[\da-z.+_-]{0,40}$/i;
const valid = n => typeof n === 'string' && version.test(n) && !n.endsWith('.');

async function ensureComplete(dir) {
  try { await fs.lstat(path.join(dir, 'INCOMPLETE')); }
  catch (e) { if (e.code === 'ENOENT') return; throw e; }
  throw new Error(incomplete);
}

async function restore(dir, signal) {
  await directory(dir);
  await ensureComplete(dir);
  const file = path.join(dir, 'instance.json');
  if ((await regular(file)).size > 65536) throw new Error(invalid);
  let metadata;
  try { metadata = JSON.parse(await fs.readFile(file, 'utf8')); }
  catch { throw new Error(invalid); }
  if (!metadata || !['vanilla', 'fabric'].includes(metadata.loader)) throw new Error(invalid);
  const root = await directory(dir, ['game']);
  const { files, dirs, total } = await inventory(root, signal);
  if (metadata.files !== files.length || metadata.bytes !== total) throw new Error(incomplete);
  const { name, loader, mcVersion, loaderVersion } = metadata;
  const settings = { name, loader, mcVersion, loaderVersion };
  if (metadata.packApi) {
    const { file, sha1 } = metadata.packApi;
    if (typeof file !== 'string' || !/^fabric-api-[^\\/:*?"<>|]+\.jar$/i.test(file) ||
        typeof sha1 !== 'string' || !/^[a-f0-9]{40}$/i.test(sha1)) throw new Error(invalid);
    settings.packApi = { file: component(file), sha1 };
  }
  for (const [key, min] of [['memoryMb', 1024], ['width', 640], ['height', 480]]) {
    const n = metadata[key];
    if (Number.isInteger(n) && n >= min && n <= 32768) settings[key] = n;
  }
  return { settings, total, async copy(out) {
    for (const { parts } of dirs) await out.folder(parts);
    for (const entry of files) {
      signal.throwIfAborted();
      const parent = await directory(root, entry.parts.slice(0, -1));
      const src = path.join(parent, entry.parts.at(-1));
      const st = await regular(src);
      if (st.size !== entry.size || st.ino !== entry.ino || st.mtimeMs !== entry.modified) throw new Error(incomplete);
      const handle = await fs.open(src, 'r');
      try {
        const opened = await handle.stat();
        if (opened.ino !== st.ino || opened.dev !== st.dev) throw new Error(unsafe);
        await out.write(entry.parts, entry.size, handle.createReadStream());
      } finally { await handle.close(); }
    }
    await ensureComplete(dir);
  } };
}

// Publish to the instance list only after verification and a successful config save.
// Both registry IDs and unlisted folders (including removed worlds) are reserved.
async function importInstance({ instances, source, kind, defaults, slug, taken, commit, signal, progress, fetcher }) {
  signal.throwIfAborted();
  const pack = kind === 'mrpack';
  let plan;
  try {
    plan = pack ? await require('./mrpack').prepare(source, signal, fetcher) : await restore(source, signal);
  } catch (e) {
    if (!pack && ['ENOENT', 'ENOTDIR'].includes(e.code)) throw new Error(invalid);
    throw e;
  }
  let root;
  const created = [], dirs = [];
  try {
    const { name, mcVersion, loader, loaderVersion } = plan.settings;
    if (typeof name !== 'string' || !name.trim() || !valid(mcVersion) ||
        (loaderVersion != null && !valid(loaderVersion))) throw new Error(pack ? 'Unknown Minecraft version' : invalid);
    const instance = { ...defaults, ...plan.settings, name: name.trim().slice(0, 40),
      loaderVersion: loader === 'fabric' ? loaderVersion || null : null };
    await fs.mkdir(instances, { recursive: true });
    await directory(instances);
    const space = await fs.statfs(instances);
    if (space.bavail * space.bsize < plan.total) throw new Error('Disk full. Free up space and try again.');
    const stem = 'import-' + slug(instance.name);
    for (let i = 1; i <= 10000; i++) {
      const id = component(i === 1 ? stem : stem + '-' + i);
      if (taken(id)) continue;
      const dest = path.join(instances, id);
      try { await fs.mkdir(dest); }
      catch (e) { if (e.code === 'EEXIST') continue; throw e; }
      root = dest;
      dirs.push(root);
      instance.id = id;
      break;
    }
    if (!root) throw new Error('Choose a different file name.');
    let done = 0, last = 0;
    function report(force) {
      if (!force && Date.now() - last < 120) return;
      last = Date.now();
      progress?.({ done, total: plan.total });
    }
    async function folder(parts) {
      signal.throwIfAborted();
      let dir = await directory(root);
      for (const part of parts) {
        dir = path.join(dir, component(part));
        try { await fs.mkdir(dir); dirs.push(dir); }
        catch (e) { if (e.code !== 'EEXIST') throw e; await directory(dir); }
      }
      return dir;
    }
    async function write(parts, size, input) {
      const dest = path.join(await folder(parts.slice(0, -1)), component(parts.at(-1)));
      const handle = await fs.open(dest, 'wx');
      created.push(dest);
      let bytes = 0;
      const measure = new Transform({ transform(chunk, _encoding, next) {
        bytes += chunk.length;
        if (bytes > size) return next(new Error('Download exceeds the expected size.'));
        done += chunk.length;
        report(false);
        next(null, chunk);
      } });
      try { await pipeline(input, measure, handle.createWriteStream(), { signal }); }
      finally { await handle.close(); }
      if (bytes !== size) throw new Error(pack ? 'Checksum mismatch. Retry the download.' : incomplete);
    }
    report(true);
    await plan.copy({ write, folder });
    signal.throwIfAborted();
    report(true);
    if (taken(instance.id)) throw new Error('Choose a different file name.');
    await commit(instance);
    return instance;
  } catch (e) {
    for (const file of created.reverse()) await fs.unlink(file).catch(() => {});
    for (const dir of dirs.reverse()) await fs.rmdir(dir).catch(() => {});
    throw e;
  } finally { await plan.close?.().catch(() => {}); }
}

module.exports = { importInstance };
