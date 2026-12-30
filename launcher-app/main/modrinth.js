'use strict';
// Modrinth: search and install Fabric mods into an instance's mods folder.
// What we installed is remembered in mods/.luancher-mods.json so the UI can show names and icons.
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const { getJson, download, isValid, explain } = require('./net');

const API = 'https://api.modrinth.com/v2';
const MANIFEST = '.luancher-mods.json';
// Installed by the launcher itself; never offered for removal as a dependency.
const BUILT_IN = new Set(['P7dR8mSH']); // fabric-api

async function readManifest(modsDir) {
  try { return JSON.parse(await fsp.readFile(path.join(modsDir, MANIFEST), 'utf8')); }
  catch (e) { if (e.code === 'ENOENT') return {}; throw e; }
}
async function writeManifest(modsDir, data, staging = modsDir) {
  await fsp.mkdir(modsDir, { recursive: true });
  const dest = path.join(modsDir, MANIFEST);
  const tmp = path.join(staging, MANIFEST + '.tmp');
  await fsp.writeFile(tmp, JSON.stringify(data, null, 2));
  await fsp.rename(tmp, dest);
}

async function search({ query, mcVersion, loader = 'fabric', offset = 0, sort = 'relevance' }) {
  const facets = [['project_type:mod'], [`versions:${mcVersion}`], [`categories:${loader}`], ['client_side!=unsupported']];
  const url = `${API}/search?query=${encodeURIComponent(query || '')}&limit=24&offset=${offset}`
    + `&index=${encodeURIComponent(sort)}&facets=${encodeURIComponent(JSON.stringify(facets))}`;
  const res = await getJson(url);
  return {
    total: res.total_hits,
    hits: res.hits.map(h => ({
      id: h.project_id, slug: h.slug, title: h.title, description: h.description, author: h.author,
      downloads: h.downloads, icon: h.icon_url || '', categories: (h.display_categories || h.categories || []).slice(0, 4),
      clientSide: h.client_side,
    })),
  };
}

async function bestVersion(projectId, mcVersion, loader) {
  const q = `loaders=${encodeURIComponent(JSON.stringify([loader]))}&game_versions=${encodeURIComponent(JSON.stringify([mcVersion]))}`;
  const versions = await getJson(`${API}/project/${encodeURIComponent(projectId)}/version?${q}`);
  const compatible = versions.filter(v => matches(v, mcVersion, loader) && v.project_id === projectId);
  compatible.sort((a, b) => Date.parse(b.date_published) - Date.parse(a.date_published));
  return compatible.find(v => v.version_type === 'release') || compatible[0] || null;
}

function matches(version, mcVersion, loader) {
  return version?.loaders?.includes(loader) && version.game_versions?.includes(mcVersion);
}
const jar = name => /^[^\\/:*?"<>|\x00-\x1f]{1,120}\.jar$/i.test(name);
const protectedFile = name => /^(fabric-api-|luancher-lua-)/i.test(name);
const incompatible = 'A required mod is missing or incompatible. Check the Minecraft and Fabric versions.';

function pinnedByOther(manifest, current, version) {
  return current.some(m => m.enabled && m.projectId !== version.project_id &&
    manifest[m.file]?.requires?.some(d => d.project_id === version.project_id && d.version_id && d.version_id !== version.id));
}

// Compare the proposed versions with the mods that stay installed. In
// particular, the *old* root's requirements no longer apply during an update.
function checkPlan(plan, current, manifest) {
  const remaining = current.filter(m => m.enabled && m.projectId && !plan.has(m.projectId));
  const active = new Map(remaining.map(m => [m.projectId, manifest[m.file]]));
  for (const [id, item] of plan) {
    if (pinnedByOther(manifest, remaining, item.version)) throw new Error(incompatible);
    if (item.old?.enabled !== false) active.set(id, { versionId: item.version.id, conflicts: item.conflicts });
  }
  for (const [id, info] of active) {
    for (const dep of info.conflicts || []) {
      for (const [other, { versionId }] of active) {
        if (id === other || (!plan.has(id) && !plan.has(other))) continue;
        if ((dep.project_id || dep.version_id) && (!dep.project_id || dep.project_id === other) &&
            (!dep.version_id || dep.version_id === versionId)) throw new Error(incompatible);
      }
    }
  }
}

async function updates({ mcVersion, modsDir }) {
  const manifest = await readManifest(modsDir);
  const out = [];
  const current = await list(modsDir, manifest);
  for (const mod of current) {
    if (!mod.projectId || mod.builtIn) continue;
    const version = await bestVersion(mod.projectId, mcVersion, 'fabric');
    const old = manifest[mod.file];
    if (!version || (old.versionId ? version.id === old.versionId : version.version_number === mod.version)) continue;
    if (pinnedByOther(manifest, current, version)) continue;
    if (old.published && Date.parse(version.date_published) <= Date.parse(old.published)) continue;
    out.push({ id: mod.projectId, version: version.version_number });
  }
  return out;
}

// Resolve and verify the whole required graph before changing any installed jar.
async function install({ projectId, mcVersion, loader = 'fabric', modsDir, report, trash }) {
  if (BUILT_IN.has(projectId)) return [];
  const manifest = await readManifest(modsDir);
  const current = await list(modsDir, manifest);
  const plan = new Map(), resolved = new Map();
  async function visit(id, pin) {
    if (BUILT_IN.has(id)) return id;
    if (!id && !pin) throw new Error(incompatible);
    if (resolved.has(id)) {
      if (pin && pin !== resolved.get(id)) throw new Error(incompatible);
      return id;
    }
    const installed = id && current.find(m => m.projectId === id);
    if (installed && id !== projectId) {
      if (!installed.enabled) throw new Error('Enable the required mod first.');
      const info = manifest[installed.file];
      if ((!pin || info.versionId === pin) && info.versionId && info.mcVersion === mcVersion && info.requires &&
          info.sha1 && await isValid(path.join(modsDir, installed.file), info.sha1)) {
        resolved.set(id, info.versionId);
        for (const dep of info.requires) await visit(dep.project_id, dep.version_id);
        return id;
      }
    }
    const version = pin ? await getJson(API + '/version/' + encodeURIComponent(pin)) : await bestVersion(id, mcVersion, loader);
    if (!matches(version, mcVersion, loader) || (id && id !== version.project_id) || (pin && version.id !== pin)) throw new Error(incompatible);
    id = version.project_id;
    if (!id) throw new Error(incompatible);
    if (BUILT_IN.has(id)) return id;
    if (resolved.has(id)) {
      if (version.id !== resolved.get(id)) throw new Error(incompatible);
      return id;
    }
    const old = current.find(m => m.projectId === id);
    if (old && id !== projectId && !old.enabled) throw new Error('Enable the required mod first.');
    resolved.set(id, version.id);
    const project = await getJson(API + '/project/' + encodeURIComponent(id));
    const file = version.files.find(f => f.primary) || version.files[0];
    if (project.client_side === 'unsupported' || !file || !jar(file.filename) || protectedFile(file.filename) ||
        !file.hashes?.sha1 || !file.url.startsWith('https://')) throw new Error(incompatible);
    const name = file.filename;
    if ([...plan.values()].some(p => p.file.filename.toLowerCase() === name.toLowerCase()) ||
        current.some(m => m.file.toLowerCase() === name.toLowerCase() && m.projectId !== id)) throw new Error('Choose a different file name.');
    const requires = [], conflicts = [];
    plan.set(id, { file, version, project, old, requires, conflicts });
    const deps = [...(version.dependencies || [])].sort((a, b) => Number(!!b.version_id) - Number(!!a.version_id));
    for (const dep of deps) {
      if (dep.dependency_type === 'required') {
        const project_id = await visit(dep.project_id, dep.version_id);
        requires.push({ project_id, version_id: dep.version_id });
      } else if (dep.dependency_type === 'incompatible') {
        conflicts.push({ project_id: dep.project_id, version_id: dep.version_id });
      }
    }
    return id;
  }
  await visit(projectId);
  checkPlan(plan, current, manifest);
  await fsp.mkdir(modsDir, { recursive: true });
  const dir = await fsp.mkdtemp(path.join(modsDir, '.luancher-'));
  const backups = [], placed = [];
  try {
    for (const { file, project } of plan.values()) {
      report?.('Downloading ' + project.title);
      await download({ url: file.url, dest: path.join(dir, file.filename + '.tmp'), sha1: file.hashes.sha1, size: file.size });
    }
    for (const [id, { file, version, project, old, requires, conflicts }] of plan) {
      for (const mod of current.filter(m => m.projectId === id)) {
        const name = mod.file + (mod.enabled ? '' : '.disabled');
        const src = path.join(modsDir, name), backup = path.join(dir, name + '.bak');
        await fsp.rename(src, backup);
        backups.push({ src, backup });
      }
      for (const [name, info] of Object.entries(manifest)) if (info.projectId === id) delete manifest[name];
      const target = path.join(modsDir, file.filename + (old?.enabled === false ? '.disabled' : ''));
      await fsp.rename(path.join(dir, file.filename + '.tmp'), target);
      placed.push(target);
      manifest[file.filename] = {
        projectId: id, title: project.title, version: version.version_number, versionId: version.id,
        published: version.date_published, mcVersion, sha1: file.hashes.sha1, icon: project.icon_url || '',
        description: project.description, dependency: old?.dependency ?? (id !== projectId),
        requires, conflicts,
      };
    }
    await writeManifest(modsDir, manifest, dir);
  } catch (e) {
    for (const file of placed) await fsp.unlink(file);
    for (const { src, backup } of backups) await fsp.rename(backup, src);
    await fsp.rm(dir, { recursive: true, force: true });
    throw explain(e);
  }
  for (const { backup } of backups) await trash(backup).catch(() => {});
  await fsp.rmdir(dir).catch(() => {}); // retain backups if the Recycle Bin was unavailable
  return [...plan.values()].map(item => item.project.title);
}

/** Every jar in the mods folder, with Modrinth info where we have it. */
async function list(modsDir, manifest) {
  manifest ??= await readManifest(modsDir);
  let names = [];
  try { names = await fsp.readdir(modsDir); } catch { return []; }
  const out = [];
  for (const name of names) {
    const disabled = /\.jar\.disabled$/i.test(name);
    if (!/\.jar$/i.test(name) && !disabled) continue;
    const file = disabled ? name.slice(0, -'.disabled'.length) : name;
    const m = manifest[file] || {};
    const builtIn = protectedFile(file);
    out.push({ file, enabled: !disabled, title: m.title || file.replace(/\.jar$/, ''), version: m.version || '', icon: m.icon || '',
      projectId: m.projectId || null, builtIn, dependency: !!m.dependency });
  }
  return out.sort((a, b) => Number(b.builtIn) - Number(a.builtIn) || a.title.localeCompare(b.title));
}

async function setEnabled(modsDir, file, enabled) {
  const on = path.join(modsDir, file), off = on + '.disabled';
  if (fs.existsSync(on) && fs.existsSync(off)) throw new Error('Choose a different file name.');
  if (enabled && fs.existsSync(off)) await fsp.rename(off, on);
  if (!enabled && fs.existsSync(on)) await fsp.rename(on, off);
}

async function forget(modsDir, file) {
  const manifest = await readManifest(modsDir);
  delete manifest[file];
  await writeManifest(modsDir, manifest);
}

module.exports = { search, install, list, setEnabled, forget, updates, protectedFile };
