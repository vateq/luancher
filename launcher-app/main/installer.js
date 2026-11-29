'use strict';
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const paths = require('./paths');
const { getJson, download, runPool, isValid } = require('./net');
const { rulesAllow, mavenPath, libraryKey, OS_NAME } = require('./rules');

const VERSION_MANIFEST = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json';
const JAVA_RUNTIMES = 'https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json';
const FABRIC_META = 'https://meta.fabricmc.net/v2';
const MODRINTH = 'https://api.modrinth.com/v2';
const RESOURCES_URL = 'https://resources.download.minecraft.net';
/** The Lua mod is built for exactly this Minecraft version. Other versions start without it. */
const LUA_MC_VERSION = '26.3';
const OLDEST_VERSION = '1.21';
const luaSupported = instance => instance.loader === 'fabric' && instance.mcVersion === LUA_MC_VERSION;

async function readJsonIfExists(file) {
  try { return JSON.parse(await fsp.readFile(file, 'utf8')); } catch { return null; }
}

async function writeJson(file, data) {
  await fsp.mkdir(path.dirname(file), { recursive: true });
  await fsp.writeFile(file, JSON.stringify(data, null, 2));
}

async function latestFabricLoader(mcVersion) {
  const list = await getJson(`${FABRIC_META}/versions/loader/${encodeURIComponent(mcVersion)}`);
  const stable = list.find(e => e.loader.stable) || list[0];
  if (!stable) throw new Error(`Fabric does not support Minecraft ${mcVersion} yet`);
  return stable.loader.version;
}

/** Releases from the newest down to 1.21, each with {id, lua} (lua = the Lua mod works on it). */
async function listReleases() {
  const manifest = await getJson(VERSION_MANIFEST);
  const releases = manifest.versions.filter(v => v.type === 'release').map(v => v.id);
  const end = releases.indexOf(OLDEST_VERSION);
  const list = end >= 0 ? releases.slice(0, end + 1) : releases.slice(0, 30);
  if (!list.includes(LUA_MC_VERSION)) list.unshift(LUA_MC_VERSION);
  return list.map(id => ({ id, lua: id === LUA_MC_VERSION }));
}

/** Loads the vanilla version JSON (downloading it when needed). */
async function vanillaVersion(mcVersion, offline) {
  const file = path.join(paths.versions, mcVersion, `${mcVersion}.json`);
  const cached = await readJsonIfExists(file);
  if (cached && offline) return cached;
  try {
    const manifest = await getJson(VERSION_MANIFEST);
    const entry = manifest.versions.find(v => v.id === mcVersion);
    if (!entry) throw new Error(`Minecraft ${mcVersion} is not in Mojang's version list`);
    await download({ url: entry.url, dest: file, sha1: entry.sha1 });
    return JSON.parse(await fsp.readFile(file, 'utf8'));
  } catch (err) {
    if (cached) return cached;
    throw err;
  }
}

async function fabricProfile(mcVersion, loaderVersion) {
  const id = `fabric-loader-${loaderVersion}-${mcVersion}`;
  const file = path.join(paths.versions, id, `${id}.json`);
  let profile = await readJsonIfExists(file);
  if (!profile) {
    profile = await getJson(`${FABRIC_META}/versions/loader/${encodeURIComponent(mcVersion)}/${encodeURIComponent(loaderVersion)}/profile/json`);
    await writeJson(file, profile);
  }
  return profile;
}

/** Merges vanilla and Fabric libraries into a list of {path, url, sha1, size}. Fabric wins on conflicts. */
function resolveLibraries(vanilla, fabric) {
  const byKey = new Map();
  for (const lib of vanilla.libraries) {
    if (!rulesAllow(lib.rules)) continue;
    const art = lib.downloads && lib.downloads.artifact;
    if (art) byKey.set(libraryKey(lib.name), { name: lib.name, path: art.path, url: art.url, sha1: art.sha1, size: art.size });
    // Legacy (pre-1.19) native classifiers.
    const nativeKey = lib.natives && lib.natives[OS_NAME];
    if (nativeKey && lib.downloads && lib.downloads.classifiers) {
      const c = lib.downloads.classifiers[nativeKey.replace('${arch}', '64')];
      if (c) byKey.set(libraryKey(lib.name) + ':' + nativeKey, { name: lib.name, path: c.path, url: c.url, sha1: c.sha1, size: c.size, native: true });
    }
  }
  for (const lib of (fabric ? fabric.libraries : [])) {
    const rel = mavenPath(lib.name);
    const base = (lib.url || 'https://maven.fabricmc.net/').replace(/\/?$/, '/');
    // Fabric overrides vanilla copies of the same artifact (e.g. ASM).
    const key = libraryKey(lib.name);
    byKey.set(key, { name: lib.name, path: rel, url: base + rel, sha1: lib.sha1, size: lib.size });
  }
  return [...byKey.values()];
}

async function installJava(component, report) {
  const all = await getJson(JAVA_RUNTIMES);
  const platform = process.arch === 'arm64' ? 'windows-arm64' : 'windows-x64';
  const entry = all[platform] && all[platform][component] && all[platform][component][0];
  if (!entry) throw new Error(`Mojang has no Java ${component} for ${platform}`);
  const dir = path.join(paths.runtime, component);
  const marker = path.join(dir, '.luancher-version');
  const java = path.join(dir, 'bin', 'javaw.exe');
  try {
    if ((await fsp.readFile(marker, 'utf8')) === entry.manifest.sha1 && fs.existsSync(java)) return java;
  } catch { /* not installed yet */ }
  const manifest = await getJson(entry.manifest.url);
  const files = Object.entries(manifest.files);
  for (const [rel, info] of files) {
    if (info.type === 'directory') await fsp.mkdir(path.join(dir, rel), { recursive: true });
  }
  const tasks = files.filter(([, info]) => info.type === 'file').map(([rel, info]) => () => download({
    url: info.downloads.raw.url, dest: path.join(dir, rel), sha1: info.downloads.raw.sha1, size: info.downloads.raw.size,
  }));
  await runPool(tasks, 16, (d, t) => report('java', `Java ${entry.version.name}`, d, t));
  await fsp.writeFile(marker, entry.manifest.sha1);
  return java;
}

async function installAssets(vanilla, report) {
  const idx = vanilla.assetIndex;
  const indexFile = path.join(paths.assets, 'indexes', `${idx.id}.json`);
  await download({
    url: idx.url, dest: indexFile, sha1: idx.sha1, size: idx.size,
    mirrors: [path.join(paths.officialMinecraft, 'assets', 'indexes', `${idx.id}.json`)],
  });
  const index = JSON.parse(await fsp.readFile(indexFile, 'utf8'));
  const tasks = Object.values(index.objects).map(obj => () => {
    const rel = `${obj.hash.slice(0, 2)}/${obj.hash}`;
    return download({
      url: `${RESOURCES_URL}/${rel}`, dest: path.join(paths.assets, 'objects', rel), sha1: obj.hash, size: obj.size,
      mirrors: [path.join(paths.officialMinecraft, 'assets', 'objects', rel)],
    });
  });
  await runPool(tasks, 24, (d, t) => report('assets', 'Game assets (sounds, languages)', d, t));
}

async function installFabricApi(mcVersion, modsDir, report) {
  report('mods', 'Fabric API', 0, 1);
  const query = `game_versions=${encodeURIComponent(JSON.stringify([mcVersion]))}&loaders=${encodeURIComponent('["fabric"]')}`;
  const versions = await getJson(`${MODRINTH}/project/fabric-api/version?${query}`);
  if (!versions.length) throw new Error(`No Fabric API for Minecraft ${mcVersion}`);
  const file = versions[0].files.find(f => f.primary) || versions[0].files[0];
  await fsp.mkdir(modsDir, { recursive: true });
  for (const name of await fsp.readdir(modsDir)) {
    if (/^fabric-api-.*\.jar$/.test(name) && name !== file.filename) await fsp.unlink(path.join(modsDir, name));
  }
  await download({ url: file.url, dest: path.join(modsDir, file.filename), sha1: file.hashes.sha1, size: file.size });
  report('mods', 'Fabric API', 1, 1);
}

async function removeLuaMod(modsDir) {
  let names = [];
  try { names = await fsp.readdir(modsDir); } catch { return; }
  for (const name of names) if (/^luancher-lua-.*\.jar$/.test(name)) await fsp.unlink(path.join(modsDir, name));
}

async function installLuaMod(modsDir, bundledModsDir) {
  let bundled = [];
  try { bundled = (await fsp.readdir(bundledModsDir)).filter(n => n.endsWith('.jar')); } catch { return false; }
  if (!bundled.length) return false;
  await fsp.mkdir(modsDir, { recursive: true });
  for (const name of await fsp.readdir(modsDir)) {
    if (/^luancher-lua-.*\.jar$/.test(name) && !bundled.includes(name)) await fsp.unlink(path.join(modsDir, name));
  }
  for (const name of bundled) await fsp.copyFile(path.join(bundledModsDir, name), path.join(modsDir, name));
  return true;
}

/**
 * Makes sure everything needed to start `instance` is present and returns a launch plan.
 * `report(stage, label, done, total)` is called with progress.
 */
async function prepare(instance, { report, bundledModsDir }) {
  const mcVersion = instance.mcVersion;
  const official = paths.officialMinecraft;

  report('meta', 'Checking the version', 0, 1);
  const vanilla = await vanillaVersion(mcVersion);
  let fabric = null;
  if (instance.loader === 'fabric') {
    if (!instance.loaderVersion) instance.loaderVersion = await latestFabricLoader(mcVersion);
    fabric = await fabricProfile(mcVersion, instance.loaderVersion);
  }

  const clientJar = path.join(paths.versions, mcVersion, `${mcVersion}.jar`);
  const client = vanilla.downloads.client;
  report('client', `Minecraft ${mcVersion}`, 0, 1);
  await download({ url: client.url, dest: clientJar, sha1: client.sha1, size: client.size,
    mirrors: [path.join(official, 'versions', mcVersion, `${mcVersion}.jar`)] });

  const libraries = resolveLibraries(vanilla, fabric);
  await runPool(libraries.map(lib => () => download({
    url: lib.url, dest: path.join(paths.libraries, lib.path), sha1: lib.sha1, size: lib.size,
    mirrors: [path.join(official, 'libraries', lib.path)],
  })), 12, (d, t) => report('libraries', 'Libraries', d, t));

  await installAssets(vanilla, report);

  let logConfig = null;
  if (vanilla.logging && vanilla.logging.client) {
    const f = vanilla.logging.client.file;
    logConfig = { argument: vanilla.logging.client.argument, path: path.join(paths.assets, 'log_configs', f.id) };
    await download({ url: f.url, dest: logConfig.path, sha1: f.sha1, size: f.size });
  }

  const javaComponent = (vanilla.javaVersion && vanilla.javaVersion.component) || 'java-runtime-epsilon';
  const java = instance.javaPath || await installJava(javaComponent, report);

  const gameDir = paths.instanceDir(instance.id);
  const modsDir = path.join(gameDir, 'mods');
  for (const sub of ['mods', 'scripts', 'config', 'logs']) await fsp.mkdir(path.join(gameDir, sub), { recursive: true });
  if (fabric) {
    await installFabricApi(mcVersion, modsDir, report);
    // The Lua mod only loads on the version it was built for; on others it would crash the game.
    if (luaSupported(instance)) await installLuaMod(modsDir, bundledModsDir);
    else await removeLuaMod(modsDir);
  }

  report('done', 'Ready', 1, 1);
  return { vanilla, fabric, libraries, clientJar, java, gameDir, logConfig };
}

/** Quick check used by the UI to show "Install" vs "Play". */
async function isInstalled(instance) {
  const jar = path.join(paths.versions, instance.mcVersion, `${instance.mcVersion}.jar`);
  return isValid(jar);
}

module.exports = { prepare, isInstalled, listReleases, latestFabricLoader, luaSupported, LUA_MC_VERSION };
