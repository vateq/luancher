'use strict';
// A filename alone is never evidence that a player still has our original.
const fs = require('node:fs/promises');
const path = require('node:path');
const { createHash } = require('node:crypto');
const local = require('./local-files');
const scripts = require('./script-files');
const legacy = require('./bundle-legacy');
const { explain } = require('./net');

const digest = bytes => createHash('sha256').update(bytes.toString('latin1').replace(/\r\n/g, '\n'), 'latin1').digest('hex');
const locations = ['libraries', 'imports', 'addons'];
const skipped = 'Some scripts could not be updated. Check file permissions and links, then reopen Scripts to retry.';

async function existing(root, relative) {
  try {
    const file = await scripts.scriptPath(root, relative);
    if ((await local.regular(file)).nlink !== 1) throw Error(local.unsafe);
    return { file, relative, bytes: await fs.readFile(file) };
  } catch (e) { if (e.code !== 'ENOENT') throw explain(e); return null; }
}

function createBundles(examples, imports) {
  // The packaged resources are immutable for this process. A new launcher
  // reads its own new bundle, while .examples survives across installations.
  let loaded;
  async function catalog() {
    const entries = [];
    async function add(folder, name, info) {
      const key = (info ? 'imports/' : 'scripts/') + name;
      try {
        local.component(name);
        const bytes = await fs.readFile(path.join(folder, name));
        entries.push({ name, key, info, bytes, hash: digest(bytes) });
      } catch { entries.push({ name, key, info, failed: true }); }
    }
    try {
      for (const e of await fs.readdir(examples, { withFileTypes: true })) {
        if (e.isFile() && e.name.endsWith('.lua') && !e.name.startsWith('.')) await add(examples, e.name);
      }
    } catch (e) {
      // Releases ship libraries only. Without a scripts folder there is nothing to copy.
      if (e.code !== 'ENOENT') entries.push({ failed: true });
    }
    if (imports) {
      try {
        const modules = JSON.parse(await fs.readFile(path.join(imports, 'imports.json'), 'utf8'));
        for (const info of modules) await add(imports, info.file, info);
      } catch { entries.push({ failed: true }); }
    }
    return entries;
  }
  function all() {
    return loaded ??= catalog().then(entries => {
      if (entries.some(e => e.failed)) loaded = null;
      return entries;
    }, e => { loaded = null; throw explain(e); });
  }
  async function library(root, name) {
    for (const dir of locations) {
      const item = await existing(root, dir + '/' + name);
      if (item) return item;
    }
  }

  async function readMarker(root) {
    const old = await existing(root, '.examples');
    const text = old?.bytes.toString('utf8') || '';
    const copied = new Set(), hashes = new Map();
    for (const line of text.split(/\r?\n/)) {
      const match = /^sha256:([a-f0-9]{64}):(.+)$/.exec(line);
      if (match) hashes.set(match[2], match[1]);
      else if (line) copied.add(line);
    }
    return { text, copied, hashes };
  }
  function recognized(item, entry, marker) {
    const hash = digest(item.bytes);
    return hash === entry.hash || hash === legacy[entry.key] || hash === marker.hashes.get(entry.key);
  }

  async function sync(root, installId) {
    await fs.mkdir(path.dirname(root), { recursive: true });
    const dir = await local.directory(path.dirname(root), [path.basename(root), 'scripts'], true);
    let incomplete = false;
    for (const part of ['autorun', 'workspace', 'libraries']) {
      try { await local.directory(dir, [part], true); } catch { incomplete = true; }
    }
    // Without a readable marker never recreate potentially deleted files.
    const marker = await readMarker(root).catch(e => {
      if (installId != null) throw e;
      return { copied: new Set(), hashes: new Map() };
    });
    const { copied, hashes } = marker;
    const entries = await all();
    if (installId != null && !entries.some(e => e.info?.id === installId)) throw Error('Unknown import');
    for (const entry of entries) {
      if (installId != null && entry.info?.id !== installId) continue;
      if (installId != null && entry.failed) throw Error(skipped);
      if (entry.failed) { incomplete = true; continue; }
      const { name, key, info, hash, bytes } = entry;
      // Preserve 0.6.0's marker as well: otherwise rolling back would force
      // its modmenu update even on a customized or intentionally deleted file.
      if (name === 'modmenu.lua' && !info) copied.add('modmenu.lua@4');
      if (installId == null && hashes.get(key) === hash) continue;
      try {
        const item = info ? await library(root, name) : await existing(root, name);
        if (!item) {
          if (installId != null) await scripts.save(root, 'libraries/' + name, bytes, true);
          else if (!info && marker.text !== undefined && !copied.has(name)) await scripts.save(root, name, bytes, true);
        } else if (digest(item.bytes) !== hash && recognized(item, entry, marker)) {
          await scripts.save(root, item.relative, bytes, false, item.bytes);
        } else if (installId != null && !recognized(item, entry, marker)) {
          throw Error('Local changes kept. Rename the file in the scripts folder before reinstalling.');
        }
        if (!info) copied.add(name);
        hashes.set(key, hash);
      } catch (e) {
        if (installId != null) throw e;
        // Never advance the hash of a failed item. The next sync retries it.
        incomplete = true;
      }
    }
    if (marker.text === undefined) return skipped;
    const next = [...copied, ...Array.from(hashes, ([name, hash]) => 'sha256:' + hash + ':' + name)].join('\n') + '\n';
    if (marker.text !== next) await scripts.write(path.join(dir, '.examples'), next);
    return incomplete ? skipped : null;
  }
  const queue = (root, action) => scripts.change(path.join(root, 'scripts', '.examples.seed'), action);
  return {
    seed: root => queue(root, () => sync(root)).catch(() => skipped),
    install: (root, id) => queue(root, () => sync(root, id)),
    async list(root) {
      const marker = await readMarker(root).catch(() => ({ hashes: new Map() }));
      return Promise.all((await all()).filter(e => e.info).map(async entry => {
        const mine = await library(root, entry.name).catch(() => null);
        if (entry.failed || mine === null) return { ...entry.info, unavailable: true };
        const modified = !!mine && !recognized(mine, entry, marker);
        return { ...entry.info, installed: !!mine, modified, outdated: !!mine && !modified && digest(mine.bytes) !== entry.hash };
      }));
    },
    remove: (root, id, trash) => queue(root, async () => {
      const entry = (await all()).find(e => e.info && e.info.id === id);
      if (!entry) throw new Error('Unknown import');
      const mine = await library(root, entry.name);
      if (mine) await trash(mine.file);
    }),
  };
}

module.exports = { createBundles, skipped };
