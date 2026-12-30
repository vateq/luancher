'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const { pipeline } = require('node:stream/promises');
const { directory, regular, component, uniqueFolder, unsafe } = require('./local-files');
const { privateCopy } = require('./recovery');

// Explicit game data only. Do not copy launch credentials, bridge descriptors,
// logs, crash reports, the launcher config, local AI chats or JVM arguments.
const folders = new Set(['saves', 'mods', 'config', 'scripts', 'resourcepacks', 'shaderpacks', 'screenshots']);
const settings = new Set(['options.txt', 'optionsof.txt', 'optionsshaders.txt', 'servers.dat', 'hotbar.nbt']);
const changed = 'Instance files changed during backup. Close the game and retry.';
const empty = 'No saved instance data yet.';

async function inventory(root, signal) {
  const files = [], dirs = [];
  let total = 0;
  async function visit(parts) {
    signal.throwIfAborted();
    const dir = path.join(root, ...parts);
    const info = await fs.lstat(dir);
    if (!info.isDirectory() || info.isSymbolicLink()) throw new Error(unsafe);
    if (parts.length) dirs.push({ parts, modified: info.mtimeMs, ino: info.ino });
    for (const entry of await fs.readdir(dir, { withFileTypes: true })) {
      signal.throwIfAborted();
      const name = entry.name;
      if (!parts.length) {
        const key = name.toLowerCase();
        if (!folders.has(key) && !settings.has(key)) continue;
        if (entry.isSymbolicLink() || entry.isDirectory() !== folders.has(key)) throw new Error(unsafe);
      }
      if (name === 'session.lock' || privateCopy(name) || /^luancher-bridge(-\d+)?\.json$/i.test(name) ||
          /^\.luancher-.*\.tmp$/.test(name) || (parts[0] === 'mods' && entry.isDirectory() && name.startsWith('.luancher-'))) continue;
      const child = [...parts, component(name)];
      if (entry.isDirectory()) { await visit(child); continue; }
      const st = await regular(path.join(root, ...child));
      files.push({ parts: child, size: st.size, modified: st.mtimeMs, ino: st.ino });
      total += st.size;
    }
  }
  await visit([]);
  if (!files.length) throw new Error(empty);
  return { files, dirs, total };
}

// The new folder belongs exclusively to this operation. Roll back only entries
// we created, even if somebody puts other files in it during a long export.
async function exportBackup({ instances, instance, parent, signal, progress }) {
  const { id, name, mcVersion, loader, loaderVersion, memoryMb, width, height } = instance;
  let source;
  try { source = await directory(instances, [id]); }
  catch (e) { if (e.code === 'ENOENT') throw new Error(empty); throw e; }
  await directory(parent);
  const rel = path.relative(await fs.realpath(instances), await fs.realpath(parent));
  if (!rel || (!path.isAbsolute(rel) && rel !== '..' && !rel.startsWith('..' + path.sep))) {
    throw new Error('Choose a backup folder outside the instances folder.');
  }
  const { files, dirs, total } = await inventory(source, signal);
  const space = await fs.statfs(parent);
  if (space.bavail * space.bsize < total) throw new Error('Disk full. Free up space and try again.');
  signal.throwIfAborted();
  const out = await uniqueFolder(parent, 'Luancher-' + id + '-' + new Date().toISOString().slice(0, 10));
  const game = path.join(out, 'game');
  const made = [out], created = [];
  let done = 0, last = 0;
  const report = force => {
    if (!force && Date.now() - last < 120) return;
    last = Date.now();
    progress?.({ done, total });
  };
  async function write(target, fn) {
    const handle = await fs.open(target, 'wx');
    created.push(target);
    try { await fn(handle); }
    finally { await handle.close(); }
  }
  try {
    report(true);
    const marker = path.join(out, 'INCOMPLETE');
    await write(marker, f => f.writeFile(''));
    for (const target of [game, ...dirs.map(d => path.join(game, ...d.parts))]) {
      signal.throwIfAborted();
      await fs.mkdir(target);
      made.push(target);
    }
    for (const file of files) {
      signal.throwIfAborted();
      const dir = await directory(source, file.parts.slice(0, -1));
      const src = path.join(dir, file.parts.at(-1)), dst = path.join(game, ...file.parts);
      const matches = st => st.size === file.size && st.mtimeMs === file.modified && st.ino === file.ino;
      if (!matches(await regular(src))) throw new Error(changed);
      await write(dst, async output => {
        const input = await fs.open(src, 'r');
        try {
          if (!matches(await input.stat())) throw new Error(changed);
          const stream = input.createReadStream(file.size ? { end: file.size - 1 } : {});
          stream.on('data', chunk => { done += chunk.length; report(false); });
          await pipeline(stream, output.createWriteStream(), { signal });
        } finally { await input.close(); }
      });
      if ((await regular(dst)).size !== file.size) throw new Error(changed);
    }
    for (const dir of dirs) {
      signal.throwIfAborted();
      const st = await fs.lstat(path.join(source, ...dir.parts));
      if (!st.isDirectory() || st.isSymbolicLink() || st.ino !== dir.ino || st.mtimeMs !== dir.modified) throw new Error(changed);
    }
    // Re-check the earliest files as well. Another editor may have changed
    // their contents while the rest of the world was being copied.
    for (const file of files) {
      signal.throwIfAborted();
      const st = await regular(path.join(source, ...file.parts));
      if (st.size !== file.size || st.mtimeMs !== file.modified || st.ino !== file.ino) throw new Error(changed);
    }
    const metadata = { name, mcVersion, loader, loaderVersion, memoryMb, width, height, files: files.length, bytes: total };
    if (instance.packApi) metadata.packApi = { file: instance.packApi.file, sha1: instance.packApi.sha1 };
    await write(path.join(out, 'instance.json'), f => f.writeFile(JSON.stringify(metadata, null, 2)));
    signal.throwIfAborted();
    await fs.unlink(marker);
    created.shift();
    report(true);
    return { folder: out, files: files.length, bytes: total };
  } catch (e) {
    for (const target of created.reverse()) await fs.unlink(target).catch(() => {});
    for (const dir of made.reverse()) await fs.rmdir(dir).catch(() => {});
    throw e;
  }
}

module.exports = { exportBackup, inventory };
