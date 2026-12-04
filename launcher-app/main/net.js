'use strict';
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const crypto = require('crypto');

const USER_AGENT = 'Luancher/0.6.0';

async function fetchWithRetry(url, options = {}, attempts = 4) {
  let lastError;
  for (let i = 0; i < attempts; i++) {
    try {
      const res = await fetch(url, { ...options, headers: { 'User-Agent': USER_AGENT, ...(options.headers || {}) } });
      if (!res.ok) throw new Error(`HTTP ${res.status} for ${url}`);
      return res;
    } catch (err) {
      lastError = err;
      if (i < attempts - 1) await new Promise(r => setTimeout(r, 500 * 2 ** i));
    }
  }
  throw lastError;
}

async function getJson(url) {
  const res = await fetchWithRetry(url);
  return res.json();
}

async function sha1File(file) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha1');
    fs.createReadStream(file).on('error', reject).on('data', d => hash.update(d)).on('end', () => resolve(hash.digest('hex')));
  });
}

async function exists(file) {
  try { await fsp.access(file); return true; } catch { return false; }
}

/** Returns true when file exists and matches the expected sha1 (or size when sha1 is unknown). */
async function isValid(file, sha1, size) {
  try {
    const st = await fsp.stat(file);
    if (!st.isFile()) return false;
    if (size != null && st.size !== size) return false;
    if (sha1) return (await sha1File(file)) === sha1.toLowerCase();
    return true;
  } catch { return false; }
}

/**
 * Downloads `url` to `dest`, verifying sha1. If `mirrors` contains a local file with the same
 * hash (e.g. from the official .minecraft folder), it is copied instead of downloaded.
 */
async function download({ url, dest, sha1, size, mirrors = [] }) {
  if (await isValid(dest, sha1, size)) return false;
  await fsp.mkdir(path.dirname(dest), { recursive: true });
  for (const local of mirrors) {
    if (local && sha1 && await isValid(local, sha1, size)) {
      await fsp.copyFile(local, dest);
      return true;
    }
  }
  const tmp = dest + '.part';
  let lastError;
  for (let attempt = 0; attempt < 4; attempt++) {
    try {
      const res = await fetchWithRetry(url, {}, 1);
      const buf = Buffer.from(await res.arrayBuffer());
      if (sha1) {
        const got = crypto.createHash('sha1').update(buf).digest('hex');
        if (got !== sha1.toLowerCase()) throw new Error(`Wrong SHA1 checksum for ${path.basename(dest)}`);
      }
      await fsp.writeFile(tmp, buf);
      await fsp.rename(tmp, dest);
      return true;
    } catch (err) {
      lastError = err;
      await new Promise(r => setTimeout(r, 500 * 2 ** attempt));
    }
  }
  throw lastError;
}

/** Runs async tasks with limited concurrency, reporting progress after each one. */
async function runPool(tasks, concurrency, onProgress) {
  let done = 0;
  let index = 0;
  const workers = Array.from({ length: Math.min(concurrency, tasks.length) }, async () => {
    while (index < tasks.length) {
      const task = tasks[index++];
      await task();
      done++;
      onProgress && onProgress(done, tasks.length);
    }
  });
  await Promise.all(workers);
}

module.exports = { fetchWithRetry, getJson, download, runPool, isValid, exists, sha1File };
