'use strict';
const { app, BrowserWindow, ipcMain, shell, clipboard, screen } = require('electron');
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const paths = require('./paths');
const store = require('./store');
const installer = require('./installer');
const launcher = require('./launch');
const modrinth = require('./modrinth');
const bridge = require('./bridge');
const auth = require('./auth');
const updater = require('./updater');
const link = require('./link');

let win = null;
let config = store.load();
// Running games: several at once (other accounts, other instances). runId -> { child, instanceId, accountId, name, pid }
const games = new Map();
let nextRun = 1;
const runningOn = id => [...games.values()].some(g => g.instanceId === id);

// ---------------------------------------------------------------- accounts
// config.accounts = [{ id, type: 'offline' | 'msa', name, uuid?, xuid?, refresh?, token?, expires? }], config.activeAccount = id
const accountId = a => (a.type === 'msa' ? 'msa:' + a.uuid : 'off:' + a.name.toLowerCase());
function migrateAccounts() {
  if (!Array.isArray(config.accounts)) config.accounts = [];
  if (config.account && config.account.name && !config.accounts.length) {
    const a = { ...config.account, type: config.account.type === 'msa' ? 'msa' : 'offline' };
    a.id = accountId(a);
    config.accounts.push(a);
    config.activeAccount = a.id;
  }
  delete config.account;
  if (!config.accounts.some(a => a.id === config.activeAccount)) config.activeAccount = config.accounts[0] ? config.accounts[0].id : null;
}
migrateAccounts();
const activeAccount = () => config.accounts.find(a => a.id === config.activeAccount) || null;
function upsertAccount(a) {
  a.id = accountId(a);
  const i = config.accounts.findIndex(x => x.id === a.id);
  if (i >= 0) config.accounts[i] = { ...config.accounts[i], ...a }; else config.accounts.push(a);
  config.activeAccount = a.id;
  store.save(config);
}
let busy = false;

const resourcesDir = app.isPackaged ? path.join(process.resourcesPath, 'resources') : path.join(__dirname, '..', 'resources');
const bundledModsDir = path.join(resourcesDir, 'mods');
const exampleScriptsDir = path.join(resourcesDir, 'scripts');
const importsDir = path.join(resourcesDir, 'imports');
const docsDir = path.join(resourcesDir, 'docs');

// Example scripts from older Luancher versions (Polish names). They are moved to scripts/old_examples once,
// because the English versions replace them.
const OLD_EXAMPLES = ['auto_atak.lua', 'auto_jedzenie.lua', 'auto_narzedzie.lua', 'bloki.lua', 'handel.lua', 'kopanie_tunel.lua',
  'kopanie_zyla.lua', 'luancher_gui.lua', 'menu_konto.lua', 'menu_roblox.lua', 'panel_demo.lua', 'sklep_duch.lua', 'witaj.lua'];

function send(channel, payload) {
  if (win && !win.isDestroyed()) win.webContents.send(channel, payload);
}

function findInstance(id) {
  const inst = config.instances.find(i => i.id === id);
  if (!inst) throw new Error('No such instance');
  return inst;
}
const gameDirOf = id => paths.instanceDir(findInstance(id).id);

// Script names may contain sub-folders ("pvp/aura.lua"), but never leave the scripts folder.
function safeScriptName(name) {
  if (typeof name !== 'string' || !/^([^\\/:*?"<>|.][^\\/:*?"<>|]{0,63}\/){0,4}[^\\/:*?"<>|.][^\\/:*?"<>|]{0,63}\.(lua|py|mlua|mpy|mblock|block)$/i.test(name)) {
    throw new Error('A script name must end with .lua, .py, .mlua, .mpy, .mblock or .block and must not contain \\ : * ? " < > |');
  }
  return name;
}

// Examples rewritten in a newer Luancher: name -> revision. An instance with an older copy gets the new one;
// the old copy is kept as <name>.old.lua when it differs.
const UPDATED_EXAMPLES = { 'modmenu.lua': 3 };

// Copies bundled example scripts into the instance. Each example is copied once (tracked in .examples),
// so examples added in a newer Luancher appear, and ones the user deleted do not come back.
async function seedScripts(instanceId) {
  const dir = path.join(paths.instanceDir(instanceId), 'scripts');
  await fsp.mkdir(dir, { recursive: true });
  // The fixed folders the game also makes: autorun (runs at start), workspace (files of scripts), libraries (require).
  for (const f of ['autorun', 'workspace', 'libraries']) await fsp.mkdir(path.join(dir, f), { recursive: true });
  const markerPath = path.join(dir, '.examples');
  const oldMarker = path.join(dir, '.przyklady');
  let copied;
  try {
    copied = new Set((await fsp.readFile(markerPath, 'utf8')).split(/\r?\n/).filter(Boolean));
  } catch {
    copied = new Set();
    if (fs.existsSync(oldMarker)) {
      // Upgrade from the Polish examples: move them out of the way once.
      const old = path.join(dir, 'old_examples');
      for (const name of OLD_EXAMPLES) {
        const f = path.join(dir, name);
        if (fs.existsSync(f)) {
          await fsp.mkdir(old, { recursive: true });
          await fsp.rename(f, path.join(old, name)).catch(() => {});
        }
      }
    } else {
      // First run: treat examples already present as copied.
      for (const n of await fsp.readdir(dir)) if (n.endsWith('.lua')) copied.add(n);
    }
  }
  let examples = [];
  try { examples = (await fsp.readdir(exampleScriptsDir)).filter(n => n.endsWith('.lua')); } catch { return; }
  for (const name of examples) {
    if (copied.has(name)) continue;
    const target = path.join(dir, name);
    try { await fsp.copyFile(path.join(exampleScriptsDir, name), target, fs.constants.COPYFILE_EXCL); } catch { /* exists */ }
    copied.add(name);
  }
  for (const [name, rev] of Object.entries(UPDATED_EXAMPLES)) {
    const tag = name + '@' + rev;
    if (copied.has(tag) || !examples.includes(name)) continue;
    const target = path.join(dir, name);
    try {
      const fresh = await fsp.readFile(path.join(exampleScriptsDir, name));
      const old = await fsp.readFile(target).catch(() => null);
      if (old && !old.equals(fresh)) await fsp.writeFile(path.join(dir, name.replace(/\.lua$/, '.old.lua')), old);
      await fsp.writeFile(target, fresh);
    } catch { /* leave it */ }
    copied.add(tag);
  }
  await fsp.writeFile(markerPath, [...copied].join('\n') + '\n');
}

async function stateFor() {
  const instances = await Promise.all(config.instances.map(async i => ({
    ...i, installed: await installer.isInstalled(i), luaSupported: installer.luaSupported(i),
  })));
  return {
    account: activeAccount() ? { id: activeAccount().id, name: activeAccount().name, type: activeAccount().type } : { name: '', type: 'offline' },
    accounts: config.accounts.map(a => ({ id: a.id, name: a.name, type: a.type, active: a.id === config.activeAccount,
      playing: [...games.values()].filter(g => g.accountId === a.id).map(g => g.instanceId) })),
    games: [...games.entries()].map(([runId, g]) => ({ runId, instanceId: g.instanceId, accountId: g.accountId, name: g.name, pid: g.pid })),
    selected: config.selected,
    closeOnLaunch: config.closeOnLaunch,
    theme: config.theme || '#3ddc84',
    look: config.look || null,
    instances,
    running: games.size ? [...games.values()][games.size - 1].instanceId : null,
    busy,
    dataDir: paths.root,
    version: app.getVersion(),
    luaVersion: installer.LUA_MC_VERSION,
  };
}

// Window size: the first start fits the screen the window opens on (about 78% of its work area, 16:10, never
// bigger than the screen and never under the minimum), and after that the window opens exactly as the user left it
// (size, position, maximized). Saved bounds that no longer fit any screen fall back to the fitted size.
function initialBounds() {
  const saved = config.window;
  if (saved && saved.width && saved.height) {
    const area = screen.getDisplayMatching(saved).workArea;
    const visible = saved.x + saved.width > area.x + 40 && saved.x < area.x + area.width - 40
      && saved.y >= area.y - 10 && saved.y < area.y + area.height - 40;
    if (visible) return { x: saved.x, y: saved.y, width: Math.min(saved.width, area.width), height: Math.min(saved.height, area.height) };
  }
  const area = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea;
  let width = Math.round(area.width * 0.78);
  let height = Math.round(width / 1.6);
  if (height > area.height * 0.86) { height = Math.round(area.height * 0.86); width = Math.round(height * 1.6); }
  width = Math.max(900, Math.min(width, 1600, area.width));
  height = Math.max(580, Math.min(height, 1000, area.height));
  return { width, height, x: area.x + Math.round((area.width - width) / 2), y: area.y + Math.round((area.height - height) / 2) };
}

function rememberBounds() {
  if (!win || win.isDestroyed() || win.isMinimized()) return;
  config.window = { ...(win.isMaximized() ? (config.window || {}) : win.getBounds()), maximized: win.isMaximized() };
  store.save(config);
}

function createWindow() {
  const bounds = initialBounds();
  win = new BrowserWindow({
    ...bounds,
    minWidth: 900,
    minHeight: 580,
    frame: false,
    backgroundColor: '#0b0d12',
    title: 'Luancher',
    icon: path.join(__dirname, '..', 'build', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  win.removeMenu();
  if (config.window && config.window.maximized) win.maximize();
  let boundsTimer = null;
  const queueBounds = () => { clearTimeout(boundsTimer); boundsTimer = setTimeout(rememberBounds, 600); };
  win.on('resize', queueBounds);
  win.on('move', queueBounds);
  win.on('close', rememberBounds);
  win.loadFile(path.join(__dirname, '..', 'ui', 'index.html'));
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.on('maximize', () => send('window', { maximized: true }));
  win.on('unmaximize', () => send('window', { maximized: false }));
}

ipcMain.handle('window:minimize', () => win.minimize());
ipcMain.handle('window:maximize', () => (win.isMaximized() ? win.unmaximize() : win.maximize()));
ipcMain.handle('window:close', () => win.close());

ipcMain.handle('state:get', () => stateFor());
ipcMain.handle('update:check', () => updater.check());
ipcMain.handle('update:install', () => updater.install());

ipcMain.handle('account:set', (_e, name) => {
  if (typeof name !== 'string' || !/^[A-Za-z0-9_]{3,16}$/.test(name)) {
    throw new Error('The name must have 3-16 characters: letters, digits or _');
  }
  upsertAccount({ type: 'offline', name });
  return stateFor();
});
ipcMain.handle('account:select', (_e, id) => {
  if (!config.accounts.some(a => a.id === id)) throw new Error('Unknown account');
  config.activeAccount = id;
  store.save(config);
  return stateFor();
});
ipcMain.handle('account:remove', (_e, id) => {
  config.accounts = config.accounts.filter(a => a.id !== id);
  if (config.activeAccount === id) config.activeAccount = config.accounts[0] ? config.accounts[0].id : null;
  store.save(config);
  return stateFor();
});

// Microsoft account: online play (servers with online-mode). The login window is Microsoft's own page.
ipcMain.handle('account:microsoft', async () => {
  upsertAccount(await auth.login(win));
  return stateFor();
});

ipcMain.handle('option:set', (_e, key, value) => {
  if (key === 'closeOnLaunch') config.closeOnLaunch = Boolean(value);
  if (key === 'theme' && /^#[0-9a-f]{6}$/i.test(String(value))) {
    config.theme = String(value).toLowerCase();
    pushThemeToGames();
  }
  if (key === 'look' && value && typeof value === 'object') config.look = cleanLook(value);
  store.save(config);
  return stateFor();
});

ipcMain.handle('instance:select', (_e, id) => {
  findInstance(id);
  config.selected = id;
  store.save(config);
  return stateFor();
});

ipcMain.handle('instance:save', (_e, data) => {
  const inst = findInstance(data.id);
  const memory = Number(data.memoryMb);
  Object.assign(inst, {
    name: String(data.name || inst.name).slice(0, 40),
    memoryMb: Number.isFinite(memory) ? Math.min(32768, Math.max(1024, Math.round(memory))) : inst.memoryMb,
    width: Math.max(640, Number(data.width) || inst.width),
    height: Math.max(480, Number(data.height) || inst.height),
    jvmArgs: String(data.jvmArgs || ''),
    javaPath: String(data.javaPath || ''),
  });
  store.save(config);
  return stateFor();
});

ipcMain.handle('instance:create', (_e, data) => {
  const name = String(data.name || 'New instance').slice(0, 40);
  const mcVersion = String(data.mcVersion || installer.LUA_MC_VERSION);
  if (!/^[0-9][0-9a-z.\-]{1,20}$/i.test(mcVersion)) throw new Error('Unknown Minecraft version');
  const loader = data.loader === 'vanilla' ? 'vanilla' : 'fabric';
  let id = store.slug(name);
  while (config.instances.some(i => i.id === id)) id += '-2';
  config.instances.push({ ...store.DEFAULT_INSTANCE, id, name, mcVersion, loader, loaderVersion: null });
  config.selected = id;
  store.save(config);
  return stateFor();
});

ipcMain.handle('instance:delete', (_e, id) => {
  if (config.instances.length <= 1) throw new Error('At least one instance has to stay');
  if (runningOn(id)) throw new Error('Close the game first');
  // Only removes it from the list. Files stay on disk so worlds and scripts are never lost.
  config.instances = config.instances.filter(i => i.id !== id);
  if (config.selected === id) config.selected = config.instances[0].id;
  store.save(config);
  return stateFor();
});

ipcMain.handle('versions:list', () => installer.listReleases());

ipcMain.handle('folder:open', async (_e, id, sub) => {
  const allowed = ['', 'mods', 'scripts', 'logs', 'screenshots', 'saves', 'scripts/imports', 'scripts/libraries', 'scripts/autorun', 'scripts/workspace', 'config'];
  if (!allowed.includes(sub || '')) throw new Error('Folder not allowed');
  const dir = path.join(gameDirOf(id), sub || '');
  await fsp.mkdir(dir, { recursive: true });
  return shell.openPath(dir);
});

// ---------------------------------------------------------------- scripts
async function listLua(root, rel = '') {
  const out = [];
  let entries = [];
  try { entries = await fsp.readdir(path.join(root, rel), { withFileTypes: true }); } catch { return out; }
  for (const e of entries) {
    if (e.name.startsWith('.')) continue;
    const r = rel ? rel + '/' + e.name : e.name;
    if (e.isDirectory() && rel.split('/').length < 4) out.push(...await listLua(root, r));
    else if (e.isFile() && /\.(lua|py|mlua|mpy|mblock|block)$/i.test(e.name)) {
      const st = await fsp.stat(path.join(root, r));
      out.push({ name: r, size: st.size, modified: st.mtimeMs });
    }
  }
  return out;
}

ipcMain.handle('scripts:list', async (_e, id) => {
  const inst = findInstance(id);
  if (installer.luaSupported(inst)) await seedScripts(id);
  const files = await listLua(path.join(paths.instanceDir(id), 'scripts'));
  return files.sort((a, b) => (a.name.includes('/') - b.name.includes('/')) || a.name.localeCompare(b.name));
});

ipcMain.handle('scripts:read', (_e, id, name) =>
  fsp.readFile(path.join(gameDirOf(id), 'scripts', safeScriptName(name)), 'utf8'));

ipcMain.handle('scripts:write', async (_e, id, name, content) => {
  const file = path.join(gameDirOf(id), 'scripts', safeScriptName(name));
  await fsp.mkdir(path.dirname(file), { recursive: true });
  await fsp.writeFile(file, String(content));
  return true;
});

ipcMain.handle('scripts:delete', (_e, id, name) =>
  shell.trashItem(path.join(gameDirOf(id), 'scripts', safeScriptName(name))));

// ---------------------------------------------------------------- mods (Modrinth)
const modsDirOf = id => path.join(gameDirOf(id), 'mods');

ipcMain.handle('mods:search', (_e, id, query, offset, sort) => {
  const inst = findInstance(id);
  if (inst.loader !== 'fabric') throw new Error('Mods need a Fabric instance');
  return modrinth.search({ query, mcVersion: inst.mcVersion, loader: 'fabric', offset: Number(offset) || 0, sort: sort || 'relevance' });
});

ipcMain.handle('mods:list', (_e, id) => modrinth.list(modsDirOf(id)));

ipcMain.handle('mods:install', async (_e, id, projectId) => {
  const inst = findInstance(id);
  if (inst.loader !== 'fabric') throw new Error('Mods need a Fabric instance');
  if (runningOn(id)) throw new Error('Close the game first, mods load only at start');
  if (typeof projectId !== 'string' || !/^[A-Za-z0-9]{4,16}$/.test(projectId)) throw new Error('Bad project id');
  return modrinth.install({
    projectId, mcVersion: inst.mcVersion, loader: 'fabric', modsDir: modsDirOf(id),
    report: label => send('progress', { stage: 'mods', label, done: 0, total: 1 }), trash: f => shell.trashItem(f),
  });
});

function safeModFile(file) {
  if (typeof file !== 'string' || !/^[^\\/:*?"<>|]{1,120}\.jar$/i.test(file)) throw new Error('Bad file name');
  return file;
}
ipcMain.handle('mods:toggle', async (_e, id, file, enabled) => {
  if (runningOn(id)) throw new Error('Close the game first');
  await modrinth.setEnabled(modsDirOf(id), safeModFile(file), Boolean(enabled));
  return modrinth.list(modsDirOf(id));
});
ipcMain.handle('mods:remove', async (_e, id, file) => {
  if (runningOn(id)) throw new Error('Close the game first');
  const dir = modsDirOf(id);
  safeModFile(file);
  for (const f of [file, file + '.disabled']) if (fs.existsSync(path.join(dir, f))) await shell.trashItem(path.join(dir, f));
  await modrinth.forget(dir, file);
  return modrinth.list(dir);
});

// ---------------------------------------------------------------- imports (bundled Lua modules for require)
async function importManifest() {
  try { return JSON.parse(await fsp.readFile(path.join(importsDir, 'imports.json'), 'utf8')); } catch { return []; }
}
const importsDirOf = id => path.join(gameDirOf(id), 'scripts', 'libraries');
// where older versions installed them (scripts/imports, and before that scripts/addons); still read by require
const oldImportDirsOf = id => [path.join(gameDirOf(id), 'scripts', 'imports'), path.join(gameDirOf(id), 'scripts', 'addons')];
ipcMain.handle('imports:list', async (_e, id) => {
  const list = await importManifest();
  return Promise.all(list.map(async a => {
    let installed = false, outdated = false;
    for (const d of [importsDirOf(id), ...oldImportDirsOf(id)]) {
      try {
        const [mine, bundled] = await Promise.all([fsp.readFile(path.join(d, a.file), 'utf8'), fsp.readFile(path.join(importsDir, a.file), 'utf8')]);
        installed = true;
        outdated = d !== importsDirOf(id) || mine !== bundled;
        break;
      } catch { /* not there */ }
    }
    return { ...a, installed, outdated };
  }));
});
ipcMain.handle('imports:install', async (_e, id, importId) => {
  const a = (await importManifest()).find(x => x.id === importId);
  if (!a) throw new Error('Unknown import');
  const dir = importsDirOf(id);
  await fsp.mkdir(dir, { recursive: true });
  await fsp.copyFile(path.join(importsDir, a.file), path.join(dir, a.file));
  for (const d of oldImportDirsOf(id)) {
    const old = path.join(d, a.file);
    if (fs.existsSync(old)) await shell.trashItem(old);
  }
  return true;
});
ipcMain.handle('imports:remove', async (_e, id, importId) => {
  const a = (await importManifest()).find(x => x.id === importId);
  if (!a) throw new Error('Unknown import');
  for (const d of [importsDirOf(id), ...oldImportDirsOf(id)]) {
    const f = path.join(d, a.file);
    if (fs.existsSync(f)) await shell.trashItem(f);
  }
  return true;
});

// ---------------------------------------------------------------- addons (features that change how you write scripts)
// Enabled addons are stored per instance in <instance>/config/luancher-addons.json, which the game reads too.
const ADDONS = [
  {
    id: 'scratchcode', name: 'ScratchCode', icon: 'puzzle',
    tagline: 'Build scripts from blocks, like Scratch',
    description: 'Adds "New block script" to the Scripts tab. Snap blocks together (events, actions, loops, conditions, '
      + 'variables, lists and the Luancher services); the launcher turns them into a normal Lua script (name.blocks.lua) '
      + 'that the game runs like any other. Open it again to keep editing the blocks, or read the Lua it made to learn.',
  },
  {
    id: 'pycode', name: 'PyCode', icon: 'code',
    tagline: 'Write scripts in Python instead of Lua',
    description: 'Scripts ending in .py run in the game. Python is translated to Lua when the script starts, so every '
      + 'service, event and Enum works the same, and errors point at the line of your .py file. Functions, classes, '
      + 'lists and dicts (indexes from 0), f-strings, comprehensions, try/except, lambda and keyword arguments work.',
  },
];
const addonFileOf = id => path.join(gameDirOf(id), 'config', 'luancher-addons.json');
async function addonState(id) {
  try { return JSON.parse(await fsp.readFile(addonFileOf(id), 'utf8')) || {}; } catch { return {}; }
}
ipcMain.handle('addons:list', async (_e, id) => {
  const st = await addonState(id);
  return ADDONS.map(a => ({ ...a, enabled: st[a.id] === true }));
});
ipcMain.handle('addons:set', async (_e, id, addonId, enabled) => {
  if (!ADDONS.some(a => a.id === addonId)) throw new Error('Unknown addon');
  const st = await addonState(id);
  st[addonId] = Boolean(enabled);
  await fsp.mkdir(path.dirname(addonFileOf(id)), { recursive: true });
  await fsp.writeFile(addonFileOf(id), JSON.stringify(st, null, 2));
  return ADDONS.map(a => ({ ...a, enabled: st[a.id] === true }));
});

// ---------------------------------------------------------------- docs
ipcMain.handle('docs:get', async () => fsp.readFile(path.join(docsDir, 'LUA-API.md'), 'utf8'));
ipcMain.handle('docs:api', async () => JSON.parse(await fsp.readFile(path.join(docsDir, 'api.json'), 'utf8')));
ipcMain.handle('docs:completions', async () => {
  try { return await fsp.readFile(path.join(docsDir, 'completions.txt'), 'utf8'); } catch { return ''; }
});
ipcMain.handle('docs:open', () => shell.showItemInFolder(path.join(docsDir, 'LUA-API.md')));
ipcMain.handle('clipboard:write', (_e, text) => { clipboard.writeText(String(text)); return true; });

// ---------------------------------------------------------------- bridge to the running game
ipcMain.handle('bridge:available', (_e, id, pid) => bridge.available(gameDirOf(id), pid));
ipcMain.handle('bridge:list', (_e, id) => bridge.list(gameDirOf(id)).map(g => ({ pid: g.pid, player: g.player || null })));
ipcMain.handle('bridge:status', (_e, id, pid) => bridge.status(gameDirOf(id), pid));
ipcMain.handle('bridge:scripts', (_e, id, pid) => bridge.scripts(gameDirOf(id), pid));
ipcMain.handle('bridge:logs', (_e, id, since, pid) => bridge.logs(gameDirOf(id), since, pid));
ipcMain.handle('bridge:eval', (_e, id, code, pid) => bridge.evalCode(gameDirOf(id), code, pid));
ipcMain.handle('bridge:run', (_e, id, name, pid) => bridge.run(gameDirOf(id), safeScriptName(name), pid));
ipcMain.handle('bridge:reset', (_e, id, pid) => bridge.reset(gameDirOf(id), pid));
ipcMain.handle('bridge:debugBreakpoints', (_e, id, name, lines, pid) => bridge.debugBreakpoints(gameDirOf(id), safeScriptName(name), lines, pid));
ipcMain.handle('bridge:debugState', (_e, id, pid) => bridge.debugState(gameDirOf(id), pid));
ipcMain.handle('bridge:debugCommand', (_e, id, command, pid) => bridge.debugCommand(gameDirOf(id), command, pid));

// The launcher theme colour also colours the Luancher menus in game (config/luancher-client.json, "accent").
async function writeGameTheme(id) {
  const file = path.join(gameDirOf(id), 'config', 'luancher-client.json');
  let cfg = {};
  try { cfg = JSON.parse(await fsp.readFile(file, 'utf8')); } catch { /* new file */ }
  const accent = config.theme || '#3ddc84';
  if (cfg.accent === accent) return;
  cfg.accent = accent;
  try {
    await fsp.mkdir(path.dirname(file), { recursive: true });
    await fsp.writeFile(file, JSON.stringify(cfg, null, 2), 'utf8');
  } catch (err) { send('log', { level: 'WARN', text: `[Luancher] Could not save the game theme: ${err.message}` }); }
}

// The appearance settings of the launcher (Settings, Appearance). Only known keys and safe values are kept.
function cleanLook(v) {
  const hex = x => (/^#[0-9a-f]{6}$/i.test(String(x)) ? String(x).toLowerCase() : undefined);
  const pick = (x, list) => (list.includes(x) ? x : undefined);
  const num = (x, a, b) => (Number.isFinite(Number(x)) ? Math.min(b, Math.max(a, Number(x))) : undefined);
  const out = {
    accent: hex(v.accent), secondary: hex(v.secondary),
    tone: pick(v.tone, ['midnight', 'graphite', 'navy', 'oled', 'tinted', 'forest', 'wine']),
    pattern: pick(v.pattern, ['grid', 'blueprint', 'dots', 'diagonal', 'hex', 'none']),
    patternStrength: num(v.patternStrength, 0, 100), patternSize: num(v.patternSize, 16, 64),
    radius: num(v.radius, 0, 20), scale: num(v.scale, 80, 130),
    glow: typeof v.glow === 'boolean' ? v.glow : undefined, motion: typeof v.motion === 'boolean' ? v.motion : undefined,
    gridCards: typeof v.gridCards === 'boolean' ? v.gridCards : undefined,
  };
  for (const k of Object.keys(out)) if (out[k] === undefined) delete out[k];
  return out;
}

// A new theme colour goes to the games that run now, through the bridge (the in-game menus change at once).
let pushTimer = null;
function pushThemeToGames() {
  clearTimeout(pushTimer);
  pushTimer = setTimeout(() => {
    const accent = config.theme || '#3ddc84';
    for (const g of games.values()) {
      bridge.evalCode(gameDirOf(g.instanceId), `Services.RenderService.SetThemeColor("${accent}")`, g.pid).catch(() => {});
    }
  }, 250);
}

// ---------------------------------------------------------------- play
// game:play(instanceId, accountId?): starts a game. Several games can run at once (other accounts or instances).
ipcMain.handle('game:play', (_e, id, accId) => play(id, accId));

async function play(id, accId) {
  if (busy) throw new Error('An installation is in progress');
  const acc = accId ? config.accounts.find(a => a.id === accId) : activeAccount();
  if (!acc) throw new Error('Add an account first');
  for (const g of games.values()) {
    if (g.accountId === acc.id) throw new Error(`${acc.name} is already playing. Pick another account for a second game`);
  }
  const instance = findInstance(id);
  busy = true;
  send('status', { state: 'installing', instanceId: id });
  try {
    const plan = await installer.prepare(instance, {
      bundledModsDir,
      report: (stage, label, done, total) => send('progress', { stage, label, done, total }),
    });
    store.save(config); // persists the resolved Fabric loader version
    if (installer.luaSupported(instance)) {
      await seedScripts(id);
      await writeGameTheme(id);
    }
    const loaderText = instance.loader === 'fabric' ? `, Fabric ${instance.loaderVersion}` : '';
    send('log', { level: 'INFO', text: `[Luancher] Starting ${instance.name} (Minecraft ${instance.mcVersion}${loaderText}) as ${acc.name}` });
    if (!installer.luaSupported(instance)) {
      send('log', { level: 'WARN', text: `[Luancher] Lua scripts work only on Minecraft ${installer.LUA_MC_VERSION} with Fabric. This instance starts without the Lua mod.` });
    }
    let account = { name: acc.name };
    if (acc.type === 'msa') {
      const r = await auth.ensureToken(acc);
      Object.assign(acc, r.account);
      store.save(config);
      account = { type: 'msa', name: r.account.name, uuid: r.account.uuid, xuid: r.account.xuid, accessToken: r.token };
    }
    const runId = nextRun++;
    const logName = runningOn(id) ? `${instance.id}-${acc.name}` : instance.id;
    const child = launcher.start(plan, instance, account, {
      logName,
      onLine: line => send('log', games.size > 1 ? { ...line, text: `[${acc.name}] ${line.text}` } : line),
      onExit: (code, logFile) => {
        games.delete(runId);
        send('log', { level: code === 0 ? 'INFO' : 'ERROR', text: `[Luancher] Game of ${acc.name} closed (code ${code}). Log: ${logFile}` });
        send('status', { state: games.size ? 'running' : 'idle', code });
        if (win && !win.isVisible()) win.show();
      },
    });
    games.set(runId, { child, instanceId: id, accountId: acc.id, name: acc.name, pid: child.pid });
    send('status', { state: 'running', instanceId: id });
    if (config.closeOnLaunch) setTimeout(() => games.has(runId) && win && win.hide(), 4000);
    return runId;
  } catch (err) {
    send('status', { state: 'error', message: err.message });
    throw err;
  } finally {
    busy = false;
  }
}

// game:stop(runId?): closes one game; without runId every game of the selected instance... or all of them.
ipcMain.handle('game:stop', (_e, runId, instanceId) => {
  for (const [rid, g] of games) {
    if (runId ? rid === runId : (!instanceId || g.instanceId === instanceId)) g.child.kill();
  }
  return true;
});

// ---------------------------------------------------------------- launcher link (VS Code finds the launcher by itself)
function showWindow() {
  if (!win || win.isDestroyed()) return;
  if (win.isMinimized()) win.restore();
  win.show();
  win.focus();
}

function startLink() {
  link.start(paths.root, {
    status: async () => {
      const s = await stateFor();
      return {
        version: s.version, luaVersion: s.luaVersion, dataDir: s.dataDir, selected: s.selected, busy: s.busy,
        account: s.account,
        instances: s.instances.map(i => ({ id: i.id, name: i.name, mcVersion: i.mcVersion, loader: i.loader,
          installed: i.installed, luaSupported: i.luaSupported, dir: paths.instanceDir(i.id) })),
        games: s.games,
      };
    },
    play: async id => {
      const target = id || config.selected;
      if (!target) throw new Error('No instance selected in the launcher');
      return play(target);
    },
    focus: async () => showWindow(),
    open: async (id, name) => {
      if (id) findInstance(id);
      if (name) safeScriptName(name);
      showWindow();
      send('link', { type: 'open', id, name });
    },
  });
}

app.whenReady().then(() => { createWindow(); startLink(); });
app.on('window-all-closed', () => app.quit());
app.on('will-quit', () => link.stop());
