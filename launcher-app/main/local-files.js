'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');

const unsafe = 'Use local files and folders without links or parent paths.';

function component(name) {
  if (!name || name.length > 255 || /[\x00-\x1f<>:"/\\|?*]|[. ]$/.test(name) ||
      /^(con|prn|aux|nul|conin\$|conout\$|com[0-9¹²³]|lpt[0-9¹²³]) *(?:\.|$)/i.test(name)) {
    throw new Error(unsafe);
  }
  return name;
}

// Check every component below the selected root, including directory junctions.
async function directory(root, parts = [], create = false) {
  let dir = root;
  for (const part of [null, ...parts]) {
    if (part !== null) dir = path.join(dir, component(part));
    if (create) {
      try { await fs.mkdir(dir); } catch (e) { if (e.code !== 'EEXIST') throw e; }
    }
    const stat = await fs.lstat(dir);
    if (!stat.isDirectory() || stat.isSymbolicLink()) throw new Error(unsafe);
  }
  return dir;
}

async function regular(file) {
  const stat = await fs.lstat(file);
  if (!stat.isFile() || stat.isSymbolicLink()) throw new Error(unsafe);
  return stat;
}

// Reserve a new directory atomically, even for concurrent imports of the same model.
async function uniqueFolder(root, stem) {
  component(stem);
  for (let n = 1; n <= 1000; n++) {
    const dir = path.join(root, n === 1 ? stem : stem + '-' + n);
    try { await fs.mkdir(dir); return dir; }
    catch (e) { if (e.code !== 'EEXIST') throw e; }
  }
  throw new Error('Choose a different file name.');
}

// A scanner may briefly keep the destination open on Windows. Retry only
// the atomic rename, never remove the old destination to get past a lock.
async function replace(staged, destination) {
  for (let attempt = 0; ; attempt++) {
    try { await fs.rename(staged, destination); return; }
    catch (e) {
      if (attempt === 2 || !['EPERM', 'EACCES', 'EBUSY'].includes(e.code)) throw e;
      await new Promise(resolve => setTimeout(resolve, 40 * (attempt + 1)));
    }
  }
}

module.exports = { directory, regular, component, uniqueFolder, unsafe, replace };
