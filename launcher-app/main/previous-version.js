'use strict';
// Electron's patched fs would interpret app.asar as a directory. Back it up
// as one immutable file together with the runtime needed to start it.
const disk = process.versions.electron ? require('original-fs') : require('node:fs');
const fs = disk.promises;
const path = require('node:path');
const crypto = require('node:crypto');
const { directory, unsafe, component } = require('./local-files');

const invalid = 'The previous version could not be verified. Your current version is unchanged.';
async function digest(file) {
  const stat = await fs.lstat(file);
  if (!stat.isFile() || stat.isSymbolicLink()) throw new Error(unsafe);
  const hash = crypto.createHash('sha256');
  for await (const chunk of disk.createReadStream(file)) hash.update(chunk);
  return hash.digest('hex');
}

async function inventory(exe, portable) {
  const files = new Map([['Luancher.exe', exe]]);
  if (portable) return files;
  const base = path.dirname(exe);
  async function visit(relative = '') {
    for (const entry of await fs.readdir(path.join(base, relative), { withFileTypes: true })) {
      const key = relative ? relative + '/' + entry.name : entry.name;
      if (!relative && !/^(?:locales|resources|icudtl\.dat|vk_swiftshader_icd\.json|[^/]+\.(?:dll|pak|bin))$/i.test(key)) continue;
      if (relative === 'resources' && !/^(?:app\.asar(?:\.unpacked)?|resources|elevate\.exe)$/i.test(entry.name)) continue;
      if (entry.isSymbolicLink()) throw new Error(unsafe);
      if (entry.isDirectory()) await visit(key);
      else if (entry.isFile()) files.set(key, path.join(base, key));
    }
  }
  await visit();
  if (!files.has('resources/app.asar') || !files.has('icudtl.dat')) throw new Error(invalid);
  return files;
}

const copies = (root, portable, create) => directory(root, ['launcher-backups', portable ? 'portable' : 'installed'], create);
async function verify(folder, expected) {
  const manifest = path.join(folder, 'backup.json');
  if (!(await fs.lstat(manifest)).isFile()) throw new Error(invalid);
  const record = JSON.parse(await fs.readFile(manifest, 'utf8'));
  if (!record.files?.['Luancher.exe']) throw new Error(invalid);
  if (expected && JSON.stringify(record.files) !== JSON.stringify(expected)) throw new Error(invalid);
  for (const [name, hash] of Object.entries(record.files)) {
    const parts = name.split('/');
    const leaf = component(parts.pop());
    const dir = await directory(folder, parts);
    if (await digest(path.join(dir, leaf)) !== hash) throw new Error(invalid);
  }
  return record.version;
}

async function save(root, exe, portable, version) {
  const parent = await copies(root, portable, true);
  const files = await inventory(exe, portable);
  const hashes = {};
  for (const [key, file] of files) hashes[key] = await digest(file);
  // A retry after a cancelled setup can reuse an identical verified copy.
  const key = crypto.createHash('sha256').update(JSON.stringify(hashes)).digest('hex').slice(0, 20);
  const name = component(version + '-' + key);
  let target = path.join(parent, name);
  try {
    await directory(parent, [name]);
    try {
      if (await verify(target, hashes) === version) return;
    } catch { /* leave an incomplete or damaged backup untouched */ }
    target = path.join(parent, component(version + '-' + crypto.randomBytes(10).toString('hex')));
  } catch (e) { if (e.code !== 'ENOENT') throw e; }
  const stage = await fs.mkdtemp(path.join(parent, '.preparing-'));
  try {
    for (const [key, source] of files) {
      const destination = path.join(stage, key);
      await fs.mkdir(path.dirname(destination), { recursive: true });
      await fs.copyFile(source, destination, disk.constants.COPYFILE_EXCL);
      if (await digest(destination) !== hashes[key]) throw new Error(invalid);
    }
    await fs.writeFile(path.join(stage, 'backup.json'), JSON.stringify({ version, files: hashes }), { flag: 'wx', flush: true });
    await fs.rename(stage, target);
  } catch (e) {
    // Only the just-created private staging directory belongs to this attempt.
    if (path.dirname(stage) === parent && path.basename(stage).startsWith('.preparing-')) {
      await fs.rm(stage, { recursive: true, force: true }).catch(() => {});
    }
    throw e;
  }
}

// Never spawn a program from a user-writable backup folder. The explicit
// action reveals the verified executable for a manual, offline return.
async function previous(root, portable, current, check) {
  let parent;
  try { parent = await copies(root, portable, false); }
  catch (e) { if (e.code === 'ENOENT') return null; throw e; }
  const candidates = [];
  for (const name of await fs.readdir(parent)) {
    if (!/^[\w.-]+-[a-f0-9]{20}$/.test(name) || name.slice(0, -21) === current) continue;
    const info = await fs.lstat(path.join(parent, name));
    if (info.isDirectory() && !info.isSymbolicLink()) candidates.push({ name, time: info.mtimeMs });
  }
  candidates.sort((a, b) => b.time - a.time);
  const selected = candidates[0]?.name.slice(0, -21);
  for (const { name } of candidates) {
    if (name.slice(0, -21) !== selected) continue;
    const folder = path.join(parent, name);
    if (!check) return name.slice(0, -21);
    try {
      if (await verify(folder) === name.slice(0, -21)) return path.join(folder, 'Luancher.exe');
    } catch { /* try an earlier complete copy */ }
  }
  if (check) throw new Error(invalid);
  return null;
}
module.exports = { save, previous, digest };
