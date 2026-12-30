'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const { directory, regular, component } = require('./local-files');

const changed = 'The item changed. Refresh the list and try again.';
const noPreview = 'Preview unavailable. Open the folder to view this file.';

async function folder(instances, id, type, create = false) {
  if (!['saves', 'screenshots'].includes(type)) throw new Error('Access denied');
  return directory(instances, [id, type], create);
}

async function inspect(dir, type, name) {
  if (typeof name !== 'string' || name.startsWith('.')) throw new Error('Access denied');
  const file = path.join(dir, component(name));
  let stat, identity;
  if (type === 'saves') {
    await directory(dir, [name]);
    identity = await fs.lstat(file);
    try { stat = await regular(path.join(file, 'level.dat')); }
    catch (e) {
      if (e.code !== 'ENOENT') throw e;
      stat = await regular(path.join(file, 'level.dat_old'));
    }
  } else {
    if (!/\.png$/i.test(name)) throw new Error('Access denied');
    stat = identity = await regular(file);
  }
  return { name, modified: stat.mtimeMs, stamp: [identity.ino, identity.birthtimeMs, stat.ino, stat.mtimeMs, stat.size].join('/') };
}

async function list(instances, id, type) {
  let dir;
  try { dir = await folder(instances, id, type); }
  catch (e) { if (e.code === 'ENOENT') return []; throw e; }
  const out = [];
  for (const entry of await fs.readdir(dir, { withFileTypes: true })) {
    if (type === 'saves' ? !entry.isDirectory() : !entry.isFile()) continue;
    try { out.push(await inspect(dir, type, entry.name)); }
    catch { /* skip links, partial worlds and files that disappeared */ }
  }
  return out.sort((a, b) => b.modified - a.modified || a.name.localeCompare(b.name));
}

async function resolve(instances, id, type, item) {
  const dir = await folder(instances, id, type);
  const current = await inspect(dir, type, item.name);
  if (current.stamp !== item.stamp) throw new Error(changed);
  return path.join(dir, current.name);
}

async function preview(instances, id, type, item) {
  const target = await resolve(instances, id, type, item);
  const image = type === 'saves' ? path.join(target, 'icon.png') : target;
  let st;
  try { st = await regular(image); }
  catch (e) { if (type === 'saves' && e.code === 'ENOENT') return null; throw e; }
  if (st.size < 24 || st.size > 32 * 1024 * 1024) throw new Error(noPreview);
  const handle = await fs.open(image, 'r');
  try {
    const current = await handle.stat();
    if (current.ino !== st.ino || current.dev !== st.dev || current.size !== st.size) throw new Error(changed);
    const bytes = Buffer.alloc(st.size);
    for (let offset = 0; offset < st.size;) {
      const { bytesRead } = await handle.read(bytes, offset, st.size - offset);
      if (!bytesRead) throw new Error(noPreview);
      offset += bytesRead;
    }
    const w = bytes.readUInt32BE(16), h = bytes.readUInt32BE(20);
    if (bytes.readUInt32BE(0) !== 0x89504e47 || bytes.readUInt32BE(4) !== 0x0d0a1a0a ||
        bytes.readUInt32BE(12) !== 0x49484452 || !w || !h || w * h > 33554432) throw new Error(noPreview);
    return 'data:image/png;base64,' + bytes.toString('base64');
  } finally { await handle.close(); }
}

module.exports = { folder, list, resolve, preview };
