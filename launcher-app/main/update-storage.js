'use strict';
// Treat app.asar as one file. No generic recursive removal: the manifest
// must account for every file and every subdirectory before we touch it.
const fs = (process.versions.electron ? require('original-fs') : require('node:fs')).promises;
const path = require('node:path');
const crypto = require('node:crypto');
const { directory, unsafe } = require('./local-files');
const { digest } = require('./previous-version');

const release = /^\d+(?:\.\d+){1,3}$/;
const hex = /^[a-f0-9]{64}$/;
const asset = /^Luancher(?:-(?:Portable|Setup)-[\w.-]+)?\.exe$/i;
const fingerprint = files => crypto.createHash('sha256').update(JSON.stringify(files)).digest('hex').slice(0, 20);
const identity = st => [st.dev, st.ino, st.size, st.nlink, st.mtimeMs, st.ctimeMs].join('/');

async function downloadFolder(root, info, hash) {
  const parent = await directory(root, ['launcher-updates'], true);
  if (!hex.test(hash) || !asset.test(info.asset.name)) throw Error(unsafe);
  const dir = path.join(parent, hash);
  try { await fs.mkdir(dir); }
  catch (e) {
    if (e.code !== 'EEXIST') throw e;
    // Never mark an unknown, pre-existing directory as our own.
    return directory(parent, [hash]);
  }
  const record = { version: info.version, sha256: hash, name: info.asset.name, size: info.asset.size, portable: info.portable };
  await fs.writeFile(path.join(dir, 'backup.json'), JSON.stringify(record), { flag: 'wx', flush: true });
  return dir;
}

async function inspect(dir, key, portable, download) {
  const manifest = path.join(dir, 'backup.json');
  const stat = await fs.lstat(manifest);
  if (!stat.isFile() || stat.nlink !== 1 || stat.size > 4000000) throw Error(unsafe);
  const data = JSON.parse(await fs.readFile(manifest, 'utf8'));
  if (typeof data.version !== 'string' || !release.test(data.version)) throw Error(unsafe);
  const files = new Map(), dirs = [];
  async function walk(base) {
    for (const leaf of await fs.readdir(base)) {
      const file = path.join(base, leaf);
      const st = await fs.lstat(file);
      if (st.isSymbolicLink()) throw Error(unsafe);
      if (st.isDirectory()) { await walk(file); dirs.push(file); }
      else if (st.isFile() && st.nlink === 1) files.set(file, identity(st));
      else throw Error(unsafe);
    }
  }
  await walk(dir);
  if (files.get(manifest) !== identity(stat)) throw Error(unsafe);
  files.delete(manifest);
  if (download) {
    if (data.version !== download || data.portable !== portable || data.sha256 !== key || !asset.test(data.name) ||
        !Number.isSafeInteger(data.size) || data.size < 1 || dirs.length || files.size !== 1) throw Error(unsafe);
    const file = path.join(dir, data.name);
    if (files.has(file)) {
      if ((await fs.lstat(file)).size !== data.size || await digest(file) !== key) throw Error(unsafe);
    } else if (!files.has(file + '.part') || (await fs.lstat(file + '.part')).size > data.size) throw Error(unsafe);
  } else {
    const hashes = data.files;
    if (!hashes?.['Luancher.exe'] || key !== data.version + '-' + fingerprint(hashes) ||
        (portable ? files.size !== 1 : !hashes['resources/app.asar'] || !hashes['icudtl.dat']) ||
        files.size !== Object.keys(hashes).length) throw Error(unsafe);
    for (const sub of dirs) {
      if (![...files.keys()].some(file => file.startsWith(sub + path.sep))) throw Error(unsafe);
    }
    for (const file of files.keys()) {
      const hash = hashes[path.relative(dir, file).split(path.sep).join('/')];
      if (!hex.test(hash) || await digest(file) !== hash) throw Error(unsafe);
    }
  }
  files.set(manifest, identity(stat));
  return { files, dirs };
}

async function discard(root, parent, key, portable, download = false) {
  const dir = await directory(parent, [key]);
  const { files, dirs } = await inspect(dir, key, portable, download);
  // Recheck identity after hashing. A lock, changed file or new writer makes
  // us leave the directory alone. Only use non-recursive removal.
  for (const [file, id] of files) {
    if (identity(await fs.lstat(file)) !== id) throw Error(unsafe);
  }
  if (download && (await fs.readdir(dir)).length !== files.size) throw Error(unsafe);
  for (const [file, id] of files) {
    await directory(root, path.relative(root, path.dirname(file)).split(path.sep));
    if (identity(await fs.lstat(file)) !== id) throw Error(unsafe);
    await fs.unlink(file);
  }
  for (const sub of [...dirs, dir]) {
    await directory(root, path.relative(root, sub).split(path.sep));
    await fs.rmdir(sub);
  }
}

async function prune(root, portable, current, running, newer) {
  if (!release.test(current)) return;
  // A manually opened rollback copy cannot confirm a successful upgrade.
  for (const name of ['launcher-updates', 'launcher-backups']) {
    const relative = path.relative(path.join(root, name), running);
    if (!path.isAbsolute(relative) && relative !== '..' && !relative.startsWith('..' + path.sep)) return;
  }
  const parent = await directory(root, ['launcher-backups', portable ? 'portable' : 'installed']);
  const names = (await fs.readdir(parent)).filter(key => /^\d+(?:\.\d+){1,3}-[a-f0-9]{20}$/.test(key) && newer(current, key.slice(0, -21)));
  names.sort((a, b) => b.slice(0, -21).localeCompare(a.slice(0, -21), 'en', { numeric: true }));
  const downloads = await directory(root, ['launcher-updates']).catch(() => null);
  const pending = new Map();
  for (const hash of downloads ? await fs.readdir(downloads) : []) {
    if (!hex.test(hash)) continue;
    try {
      const marker = path.join(await directory(downloads, [hash]), 'backup.json');
      const st = await fs.lstat(marker);
      if (!st.isFile() || st.nlink !== 1 || st.size > 1024) continue;
      const record = JSON.parse(await fs.readFile(marker, 'utf8'));
      if (record.portable === portable && release.test(record.version) && !newer(record.version, current)) {
        pending.set(hash, record.version);
      }
    } catch { /* Do not claim pre-existing folders without a marker. */ }
  }
  if (names.length <= 2 && !pending.size) return;
  let retained = 0;
  for (const key of names) {
    try {
      if (retained < 2) {
        await inspect(await directory(parent, [key]), key, portable, false);
        retained++;
      } else await discard(root, parent, key, portable);
    } catch { /* not ours, locked, or no longer a complete copy */ }
  }
  if (!retained) return;
  for (const [hash, version] of pending) {
    try { await discard(root, downloads, hash, portable, version); }
    catch { /* keep unknown or active downloads */ }
  }
}

module.exports = { downloadFolder, prune };
