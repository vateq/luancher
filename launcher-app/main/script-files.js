'use strict';

const fs = require('node:fs/promises');
const { constants } = require('node:fs');
const path = require('node:path');
const { randomUUID, createHash } = require('node:crypto');
const { explain } = require('./net');
const local = require('./local-files');

// Serialise changes per path so two fast Saves cannot commit out of order.
const pending = new Map();
function change(file, fn) {
  const key = process.platform === 'win32' ? file.toLowerCase() : file;
  const previous = pending.get(key) || Promise.resolve();
  const next = previous.catch(() => {}).then(fn).finally(() => {
    if (pending.get(key) === next) pending.delete(key);
  });
  pending.set(key, next);
  return next;
}

async function publish(file, content, createOnly) {
  const dir = path.dirname(file);
  const tmp = path.join(dir, '.luancher-' + randomUUID() + '.tmp');
  try {
    await fs.mkdir(dir, { recursive: true });
    await fs.writeFile(tmp, Buffer.isBuffer(content) ? content : String(content), { flag: 'wx', flush: true });
    if (createOnly) {
      // Publish exclusively even if another editor just created the same name.
      try { await fs.link(tmp, file); }
      catch (e) {
        if (!['EPERM', 'ENOSYS', 'ENOTSUP', 'EOPNOTSUPP'].includes(e.code)) throw e;
        await fs.copyFile(tmp, file, constants.COPYFILE_EXCL);
      }
    } else {
      await local.replace(tmp, file);
    }
    return true;
  } catch (e) {
    if (e.code === 'EEXIST') throw new Error('Choose a different file name.');
    throw explain(e);
  } finally { await fs.unlink(tmp).catch(() => {}); }
}

function write(file, content, createOnly = false) {
  return change(file, () => publish(file, content, createOnly));
}

// Keep snapshots outside scripts (including autorun), exports and AI history.
const KEEP = 20;
const snapshot = /^\d{13}-[0-9a-f-]{36}\.bak$/;
const conflict = 'The script changed on disk. Save your edits under another name and reopen the file.';
const missing = 'Version unavailable. Reopen version history and try again.';
function historyParts(name) {
  const key = process.platform === 'win32' ? name.toLowerCase() : name;
  return ['.luancher-history', createHash('sha256').update(key).digest('hex')];
}
async function versions(dir) {
  return (await fs.readdir(dir)).filter(n => snapshot.test(n)).sort().reverse();
}
async function history(root, name, version) {
  try {
    const dir = await local.directory(root, historyParts(name));
    if (version === undefined) {
      return (await versions(dir)).slice(0, KEEP).map(id => ({ id, time: Number(id.slice(0, 13)) }));
    }
    if (typeof version !== 'string' || !snapshot.test(version)) throw new Error(missing);
    const file = path.join(dir, version);
    await local.regular(file);
    const bytes = await fs.readFile(file);
    if (!require('node:buffer').isUtf8(bytes)) throw new Error('This script version is damaged. Keep the backup and choose another version.');
    return bytes.toString('utf8');
  } catch (e) {
    if (e.code === 'ENOENT') {
      if (version === undefined) return [];
      throw new Error(missing);
    }
    throw explain(e);
  }
}
async function scriptPath(root, name, create = false) {
  const parts = name.split('/');
  const base = local.component(parts.pop());
  const dir = await local.directory(root, ['scripts', ...parts], create);
  const file = path.join(dir, base);
  try { await local.regular(file); }
  catch (e) { if (!create || e.code !== 'ENOENT') throw e; }
  return file;
}

// Commit a flushed copy of the exact old bytes before replacing the live file.
// The precondition runs inside the same queue as Save, Undo and deletion.
function save(root, name, text, createOnly, expected) {
  const target = path.join(root, 'scripts', name);
  return change(target, async () => {
    try {
      const file = await scriptPath(root, name, createOnly || expected === undefined);
      if (createOnly) return publish(file, text, true);
      let old;
      try { old = await fs.readFile(file); }
      catch (e) {
        if (e.code !== 'ENOENT' || expected !== undefined) throw e;
        return publish(file, text, true);
      }
      if (expected !== undefined && !old.equals(Buffer.from(expected))) throw new Error(conflict);
      if (old.equals(Buffer.from(text))) return true;
      const dir = await local.directory(root, historyParts(name), true);
      const previous = await versions(dir);
      const time = Math.max(Date.now(), Number(previous[0]?.slice(0, 13) || 0) + 1);
      const id = time + '-' + randomUUID() + '.bak';
      const backup = path.join(dir, id);
      await publish(backup, old, false);
      try {
        // A separate editor may have saved while we were writing the snapshot.
        await local.regular(file);
        if (!old.equals(await fs.readFile(file))) throw new Error(conflict);
        await publish(file, text, false);
      } catch (e) {
        await fs.unlink(backup).catch(() => {});
        throw e;
      }
      // Prune only after a successful commit. Retry locked entries next save.
      for (const stale of previous.slice(KEEP - 1)) await fs.unlink(path.join(dir, stale)).catch(() => {});
      return true;
    } catch (e) {
      if (e.code === 'ENOENT' && expected !== undefined) throw new Error(conflict);
      throw explain(e);
    }
  });
}

module.exports = { write, change, save, history, scriptPath };
