'use strict';
// Private, per-file recovery. No paths or backup contents go to the renderer.
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');

const keep = 6;
const grace = 120000;
const suffix = /^(\d{4}-\d\d-\d\dT\d\d-\d\d-\d\d-\d{3}Z)-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.bak$/;
const privateCopy = name => /^\.(?:config|settings|[a-f0-9]{64})\.json\.recovery-.*\.bak$/i.test(name);
const pending = 'Another copy may be saving. Your files are unchanged. Wait two minutes, then click Reload.';
const failed = 'Could not make a backup. Saving is paused. Free up space or check permissions, then click Reload.';
const changed = 'Settings changed on disk. Your saved data is safe. Click Reload to use the latest settings.';

function stat(file) {
  try {
    const s = fs.lstatSync(file);
    if (!s.isFile() || s.isSymbolicLink()) throw new Error(failed);
    return s;
  } catch (e) { if (e.code !== 'ENOENT') throw e; return null; }
}

function same(file, bytes) {
  const info = stat(file);
  return !!info && info.size === bytes.length && fs.readFileSync(file).equals(bytes);
}

// Keep the first original and the five most recent recoveries for this file.
// Prune only our own exact filenames, only after the new copy is durable.
function preserve(file, bytes, stage = false) {
  const source = stage ? file + '.tmp' : file;
  const dir = path.dirname(file), prefix = '.' + path.basename(file) + '.recovery-';
  try {
    const previous = fs.readdirSync(dir).filter(name => name.startsWith(prefix) && suffix.test(name.slice(prefix.length)))
      .sort().map(name => path.join(dir, name));
    if (!same(source, bytes)) throw new Error(changed);
    if (!stage && previous.length && same(previous.at(-1), bytes)) return;
    // Keep creation order even if two recoveries land in the same millisecond.
    const last = previous.length ? path.basename(previous.at(-1)).slice(prefix.length, prefix.length + 24) : '';
    const time = Date.parse(last.replace(/T(\d\d)-(\d\d)-(\d\d)-/, 'T$1:$2:$3.'));
    const date = new Date(Math.max(Date.now(), (time || 0) + 1));
    const copy = path.join(dir, prefix + date.toISOString().replace(/[:.]/g, '-') + '-' + randomUUID() + '.bak');
    if (stage) {
      // Same-directory rename retains the original security descriptor.
      fs.renameSync(source, copy);
    } else {
      // Native copy preserves file attributes on Windows. Do not follow links
      // or overwrite an earlier recovery, even on a timestamp collision.
      fs.copyFileSync(source, copy, fs.constants.COPYFILE_EXCL);
      if (process.platform !== 'win32') fs.chmodSync(copy, fs.statSync(source).mode & 0o777);
      const fd = fs.openSync(copy, 'r+');
      try { fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
      if (!same(copy, bytes)) throw new Error(failed);
    }
    for (const old of previous.slice(1).slice(0, Math.max(0, previous.length + 1 - keep))) {
      try { if (stat(old)) fs.unlinkSync(old); } catch { /* a locked copy can wait */ }
    }
  } catch (e) { throw new Error(e.message === changed ? changed : failed); }
}

// Hold a small PID marker from before opening .tmp until after publication.
// PIDs may be reused after a reboot. Except for a confirmed dead process,
// require a full idle period on both files before reclaiming the marker.
function acquire(file, stage = file + '.tmp') {
  const marker = file + '.writer';
  const info = stat(marker);
  if (info) {
    const pid = Number(fs.readFileSync(marker, 'utf8'));
    let dead = false;
    if (Number.isSafeInteger(pid) && pid > 0) {
      try { process.kill(pid, 0); } // existence check only
      catch (e) { dead = e.code === 'ESRCH'; }
    }
    const now = stat(marker);
    if (!now || now.ino !== info.ino || now.mtimeMs !== info.mtimeMs) throw new Error(pending);
    if (!dead && Date.now() - Math.max(now.mtimeMs, stat(stage)?.mtimeMs ?? 0) < grace) throw new Error(pending);
    fs.unlinkSync(marker);
  }
  let fd;
  try { fd = fs.openSync(marker, 'wx', 0o600); }
  catch (e) { if (e.code === 'EEXIST') throw new Error(pending); throw e; }
  const owner = fs.fstatSync(fd);
  const release = () => {
    try { if (stat(marker)?.ino === owner.ino) fs.unlinkSync(marker); } catch { /* fail closed */ }
  };
  try {
    try { fs.writeFileSync(fd, String(process.pid)); }
    finally { fs.closeSync(fd); }
  } catch (e) { release(); throw e; }
  return release;
}

function recoverStage(file) {
  const tmp = file + '.tmp';
  const info = stat(tmp);
  if (!info) return;
  // Older versions do not create a writer marker.
  if (Date.now() - info.mtimeMs < grace && !stat(file + '.writer')) throw new Error(pending);
  const release = acquire(file);
  try {
    const now = stat(tmp);
    if (!now) return;
    if (now.ino !== info.ino || now.mtimeMs !== info.mtimeMs || now.size !== info.size) throw new Error(pending);
    if (!stat(file)) {
      // Preserve the only remaining bytes even when truncated. The ordinary
      // reader will validate them before allowing any write.
      fs.copyFileSync(tmp, file, fs.constants.COPYFILE_EXCL);
    }
    preserve(file, fs.readFileSync(tmp), true);
    return true;
  } finally { release(); }
}

module.exports = { acquire, recoverStage, preserve, pending, failed, changed, privateCopy, grace };
