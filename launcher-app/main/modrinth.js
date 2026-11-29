'use strict';
// Modrinth: search and install Fabric mods into an instance's mods folder.
// What we installed is remembered in mods/.luancher-mods.json so the UI can show names and icons.
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const { getJson, download } = require('./net');

const API = 'https://api.modrinth.com/v2';
const MANIFEST = '.luancher-mods.json';
// Installed by the launcher itself; never offered for removal as a dependency.
const BUILT_IN = new Set(['P7dR8mSH']); // fabric-api

async function readManifest(modsDir) {
  try { return JSON.parse(await fsp.readFile(path.join(modsDir, MANIFEST), 'utf8')); } catch { return {}; }
}
async function writeManifest(modsDir, data) {
  await fsp.mkdir(modsDir, { recursive: true });
  await fsp.writeFile(path.join(modsDir, MANIFEST), JSON.stringify(data, null, 2));
}

async function search({ query, mcVersion, loader = 'fabric', offset = 0, sort = 'relevance' }) {
  const facets = [['project_type:mod'], [`versions:${mcVersion}`], [`categories:${loader}`]];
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
  return versions.find(v => v.version_type === 'release') || versions[0] || null;
}

/** Installs a project (and its required dependencies). Returns the list of installed titles. */
async function install({ projectId, mcVersion, loader = 'fabric', modsDir, report, trash }) {
  const manifest = await readManifest(modsDir);
  const installed = [];
  const visit = async (id, depth) => {
    if (depth > 6 || BUILT_IN.has(id)) return;
    if (Object.values(manifest).some(m => m.projectId === id) && depth > 0) return;
    const version = await bestVersion(id, mcVersion, loader);
    if (!version) {
      if (depth === 0) throw new Error(`This mod has no ${loader} version for Minecraft ${mcVersion}`);
      return; // optional dependency chain without a matching version
    }
    const project = await getJson(`${API}/project/${encodeURIComponent(id)}`);
    const file = version.files.find(f => f.primary) || version.files[0];
    report && report(`Downloading ${project.title}`);
    // Replace an older file of the same project.
    for (const [name, m] of Object.entries(manifest)) {
      if (m.projectId === id && name !== file.filename) {
        for (const f of [name, name + '.disabled']) if (fs.existsSync(path.join(modsDir, f))) await trash(path.join(modsDir, f));
        delete manifest[name];
      }
    }
    await download({ url: file.url, dest: path.join(modsDir, file.filename), sha1: file.hashes.sha1, size: file.size });
    manifest[file.filename] = {
      projectId: id, title: project.title, version: version.version_number, icon: project.icon_url || '',
      description: project.description, dependency: depth > 0,
    };
    installed.push(project.title);
    for (const dep of version.dependencies || []) {
      if (dep.dependency_type === 'required' && dep.project_id) await visit(dep.project_id, depth + 1);
    }
  };
  await visit(projectId, 0);
  await writeManifest(modsDir, manifest);
  return installed;
}

/** Every jar in the mods folder, with Modrinth info where we have it. */
async function list(modsDir) {
  const manifest = await readManifest(modsDir);
  let names = [];
  try { names = await fsp.readdir(modsDir); } catch { return []; }
  const out = [];
  for (const name of names) {
    const disabled = name.endsWith('.jar.disabled');
    if (!name.endsWith('.jar') && !disabled) continue;
    const file = disabled ? name.slice(0, -'.disabled'.length) : name;
    const m = manifest[file] || {};
    const builtIn = /^fabric-api-/.test(file) || /^luancher-lua-/.test(file);
    out.push({ file, enabled: !disabled, title: m.title || file.replace(/\.jar$/, ''), version: m.version || '', icon: m.icon || '',
      projectId: m.projectId || null, builtIn, dependency: !!m.dependency });
  }
  return out.sort((a, b) => Number(b.builtIn) - Number(a.builtIn) || a.title.localeCompare(b.title));
}

async function setEnabled(modsDir, file, enabled) {
  const on = path.join(modsDir, file), off = on + '.disabled';
  if (enabled && fs.existsSync(off)) await fsp.rename(off, on);
  if (!enabled && fs.existsSync(on)) await fsp.rename(on, off);
}

async function forget(modsDir, file) {
  const manifest = await readManifest(modsDir);
  delete manifest[file];
  await writeManifest(modsDir, manifest);
}

module.exports = { search, install, list, setEnabled, forget };
