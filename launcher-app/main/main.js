'use strict';
const { app, BrowserWindow, ipcMain, shell, clipboard, screen, dialog } = require('electron');
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const paths = require('./paths');
const store = require('./store');
const installer = require('./installer');
const launcher = onDemand(() => require('./launch'));
const modrinth = require('./modrinth');
const bridge = onDemand(() => require('./bridge'));
const auth = onDemand(() => require('./auth'));
const updater = onDemand(() => require('./updater'));
const link = require('./link');
const scriptFiles = require('./script-files');
const { documentation } = require('./documentation');
const { explain, runPool } = require('./net');
const exportBackup = opts => require('./backup').exportBackup(opts);
const importInstance = opts => require('./instance-import').importInstance(opts);
const gallery = onDemand(() => require('./gallery'));
const crashes = onDemand(() => require('./crashes'));
const os = require('node:os');

// Only load a feature when an IPC handler actually uses it.
function onDemand(load) {
  let module;
  return new Proxy({}, { get: (_, key) => (module ??= load())[key] });
}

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
  const accounts = [...config.accounts];
  const i = accounts.findIndex(x => x.id === a.id);
  if (i >= 0) accounts[i] = { ...accounts[i], ...a }; else accounts.push(a);
  saveAccounts(accounts, a.id);
}
function saveAccounts(accounts, activeAccount) {
  try { store.save({ ...config, accounts, activeAccount }); }
  catch (e) { throw explain(e); }
  Object.assign(config, { accounts, activeAccount });
}
let busy = false;

const resourcesDir = app.isPackaged ? path.join(process.resourcesPath, 'resources') : path.join(__dirname, '..', 'resources');
const bundledModsDir = path.join(resourcesDir, 'mods');
const exampleScriptsDir = path.join(resourcesDir, 'scripts');
const importsDir = path.join(resourcesDir, 'imports');
const docsDir = path.join(resourcesDir, 'docs');
let ai;
const assistant = () => ai ??= require('./ai').createAI({ root: paths.root, docsDir, safeStorage: require('electron').safeStorage,
  clipboard, onWarning: data => send('storage:warning', data) });
let storageTimer;
function scheduleRecovery() {
  clearTimeout(storageTimer);
  if (store.retryDelay) storageTimer = setTimeout(store.retryPending, store.retryDelay);
}
store.onWarning(message => {
  scheduleRecovery();
  send('storage:warning', { message, action: store.action });
});
scheduleRecovery();
const changingMods = new Set();
let updating = false;
let importing = false, backupJob = null;
function checkBackup(id) {
  if (backupJob?.id === id) throw new Error('Wait for the backup to finish or cancel it.');
}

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
  if (typeof name === 'string' && (/[\x00-\x1f]/.test(name) ||
      name.split('/').some(part => /^(con|prn|aux|nul|com\d|lpt\d)(\.|$)/i.test(part) || /[ .]$/.test(part)))) {
    throw new Error('This file name is not allowed');
  }
  if (typeof name !== 'string' || !/^([^\\/:*?"<>|.][^\\/:*?"<>|]{0,63}\/){0,4}[^\\/:*?"<>|.][^\\/:*?"<>|]{0,63}\.(lua|py|mlua|mpy|mblock|block)$/i.test(name)) {
    throw new Error('A script name must end with .lua, .py, .mlua, .mpy, .mblock or .block and must not contain \\ : * ? " < > |');
  }
  return name;
}

const bundles = onDemand(() => require('./bundles').createBundles(exampleScriptsDir, importsDir));
const seedScripts = id => bundles.seed(paths.instanceDir(id));

async function stateFor() {
  const source = config.instances;
  const instances = await Promise.all(source.map(async i => ({
    ...i, installed: await installer.isInstalled(i), luaSupported: installer.luaSupported(i),
  })));
  // Creating or removing an instance during the disk check can change both
  // the list and the selection. Never combine two different revisions.
  if (source !== config.instances) return stateFor();
  return {
    account: activeAccount() ? { id: activeAccount().id, name: activeAccount().name, type: activeAccount().type } : { name: '', type: 'offline' },
    accounts: config.accounts.map(a => ({ id: a.id, name: a.name, type: a.type, active: a.id === config.activeAccount,
      playing: [...games.values()].filter(g => g.accountId === a.id).map(g => g.instanceId) })),
    games: [...games.entries()].map(([runId, g]) => ({ runId, instanceId: g.instanceId, accountId: g.accountId, name: g.name, pid: g.pid })),
    selected: config.selected,
    closeOnLaunch: config.closeOnLaunch,
    theme: config.theme || '#3ddc84',
    look: config.look ? cleanLook(config.look) : null,
    instances,
    running: games.size ? [...games.values()][games.size - 1].instanceId : null,
    busy,
    dataDir: paths.root,
    storageWarning: store.warning,
    storageAction: store.action,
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
  width = Math.min(area.width, Math.max(760, Math.min(width, 1600)));
  height = Math.min(area.height, Math.max(520, Math.min(height, 1000)));
  return { width, height, x: area.x + Math.round((area.width - width) / 2), y: area.y + Math.round((area.height - height) / 2) };
}

function rememberBounds() {
  if (!win || win.isDestroyed() || win.isMinimized() || store.readOnly) return;
  const window = { ...(win.isMaximized() ? (config.window || {}) : win.getBounds()), maximized: win.isMaximized() };
  try { commitConfig({ window }); }
  catch (e) { send('storage:warning', { message: e.message, action: store.action || 'reload' }); }
}

function createWindow() {
  const bounds = initialBounds();
  win = new BrowserWindow({
    ...bounds,
    minWidth: 760,
    minHeight: 520,
    frame: false,
    backgroundColor: '#0b0d12',
    title: 'Luancher',
    icon: path.join(__dirname, '..', 'ui', 'icon-64.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  win.removeMenu();
  win.webContents.on('will-navigate', event => event.preventDefault());
  win.webContents.on('destroyed', () => ai?.stop());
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
ipcMain.handle('update:install', async () => {
  if (busy || updating || changingMods.size || importing || backupJob) throw new Error('An installation is in progress');
  if (games.size) throw new Error('Close the game first');
  updating = true;
  try {
    const result = await updater.install();
    updating = result === 'restart';
    return result;
  } catch (e) { updating = false; throw e; }
});

// Provider access and local file pickers are restricted to the main frame.
function mainHandle(channel, handler) {
  ipcMain.handle(channel, (event, ...args) => {
    if (!win || event.sender !== win.webContents || event.senderFrame !== win.webContents.mainFrame) throw new Error('Access denied');
    return handler(...args);
  });
}
mainHandle('update:previous', reveal => updater.previousVersion(reveal === true));
mainHandle('update:ready', () => { if (!updating) return updater.ready(); });
mainHandle('storage:folder', async scope => {
  const dir = scope === 'ai' ? path.join(paths.root, 'ai') : paths.root;
  if (await shell.openPath(dir)) throw new Error('Folder not allowed');
});
mainHandle('storage:recover', async (scope, action, token) => {
  if (scope === 'ai') {
    if (action === 'continue') await assistant().resume(token, config.selected);
    return;
  }
  if (busy || signingIn || backupJob || changingMods.size || updating || importing) throw new Error('An installation is in progress');
  if (action === 'continue') {
    try { store.resume(config); } catch (e) { throw explain(e); }
  } else if (action === 'reload') {
    if (games.size) throw new Error('Close the game first');
    config = store.load();
    migrateAccounts();
    scheduleRecovery();
  }
  return stateFor();
});
const aiHandle = (channel, handler) => mainHandle('ai:' + channel, handler);
aiHandle('settings', () => assistant().settings());
aiHandle('configure', input => assistant().configure(input));
aiHandle('history', id => assistant().history(findInstance(id).id));
aiHandle('rename', (id, chat, provider, name) => assistant().rename(findInstance(id).id, chat, provider, name));
aiHandle('remove', (id, chat) => assistant().remove(findInstance(id).id, chat));
aiHandle('send', (id, input) => assistant().send(findInstance(id).id, input, (text, state) => send('ai:delta', { id, text, state })));
aiHandle('stop', () => ai?.stop());

ipcMain.handle('account:set', (_e, name) => {
  if (typeof name !== 'string' || !/^[A-Za-z0-9_]{3,16}$/.test(name)) {
    throw new Error('The name must have 3-16 characters: letters, digits or _');
  }
  upsertAccount({ type: 'offline', name });
  return stateFor();
});
ipcMain.handle('account:select', (_e, id) => {
  if (!config.accounts.some(a => a.id === id)) throw new Error('Unknown account');
  saveAccounts(config.accounts, id);
  return stateFor();
});
ipcMain.handle('account:remove', (_e, id) => {
  const accounts = config.accounts.filter(a => a.id !== id);
  saveAccounts(accounts, config.activeAccount === id ? accounts[0]?.id || null : config.activeAccount);
  return stateFor();
});

// Microsoft account: online play (servers with online-mode). The login window is Microsoft's own page.
let signingIn = false, profileReview;
function confirmProfile(name) {
  return new Promise(resolve => {
    const id = require('node:crypto').randomUUID();
    const timeout = setTimeout(() => profileReview?.finish(false), 90000);
    profileReview = { id, finish(ok) {
      clearTimeout(timeout);
      profileReview = null;
      resolve(ok);
    } };
    send('account:review', { id, name });
  });
}
mainHandle('account:confirm', (id, accepted) => {
  if (profileReview && profileReview.id === id) profileReview.finish(accepted === true);
});
mainHandle('account:microsoft', async () => {
  if (signingIn) throw new Error('Sign in in the Microsoft window');
  signingIn = true;
  try {
    upsertAccount(await auth.login(win, confirmProfile));
    return await stateFor();
  } finally { signingIn = false; }
});

// A rejected save must not reappear later through the next resize or close.
function commitConfig(patch) {
  try { store.save({ ...config, ...patch }); }
  catch (e) { throw explain(e); }
  Object.assign(config, patch);
}
ipcMain.handle('option:set', (_e, key, value) => {
  if (key === 'closeOnLaunch') commitConfig({ closeOnLaunch: Boolean(value) });
  if (key === 'theme' && /^#[0-9a-f]{6}$/i.test(String(value))) {
    commitConfig({ theme: String(value).toLowerCase() });
    pushThemeToGames();
  }
  if (key === 'look' && value && typeof value === 'object') commitConfig({ look: cleanLook(value) });
  return stateFor();
});

ipcMain.handle('instance:select', (_e, id) => {
  findInstance(id);
  commitConfig({ selected: id });
  return stateFor();
});

ipcMain.handle('instance:save', (_e, data) => {
  const inst = findInstance(data.id);
  checkBackup(data.id);
  if (busy) throw new Error('An installation is in progress');
  const memory = Number(data.memoryMb);
  const updated = { ...inst,
    name: String(data.name || '').trim().slice(0, 40) || inst.name,
    memoryMb: Number.isFinite(memory) ? Math.min(32768, Math.max(1024, Math.round(memory))) : inst.memoryMb,
    width: Math.max(640, Number(data.width) || inst.width),
    height: Math.max(480, Number(data.height) || inst.height),
    jvmArgs: String(data.jvmArgs || ''),
    javaPath: String(data.javaPath || '').trim(),
  };
  const patch = { instances: config.instances.map(i => i === inst ? updated : i) };
  if (typeof data.closeOnLaunch === 'boolean') patch.closeOnLaunch = data.closeOnLaunch;
  commitConfig(patch);
  return stateFor();
});

ipcMain.handle('instance:create', (_e, data) => {
  const name = String(data.name || '').trim().slice(0, 40) || 'New instance';
  const mcVersion = String(data.mcVersion || installer.LUA_MC_VERSION);
  if (!/^[0-9][0-9a-z.\-]{1,20}$/i.test(mcVersion)) throw new Error('Unknown Minecraft version');
  const loader = data.loader === 'vanilla' ? 'vanilla' : 'fabric';
  let id = store.slug(name);
  if (/^(con|prn|aux|nul|com\d|lpt\d)$/i.test(id)) id = 'instance-' + id;
  const base = id;
  let index = 2;
  while (config.instances.some(i => i.id === id) || fs.existsSync(paths.instanceDir(id))) id = base + '-' + index++;
  const instance = { ...store.DEFAULT_INSTANCE, id, name, mcVersion, loader, loaderVersion: null };
  commitConfig({ instances: [...config.instances, instance], selected: id });
  return stateFor();
});

ipcMain.handle('instance:delete', (_e, id) => {
  checkBackup(id);
  if (busy || changingMods.has(id)) throw new Error('An installation is in progress');
  if (config.instances.length <= 1) throw new Error('At least one instance has to stay');
  if (runningOn(id)) throw new Error('Close the game first');
  // Only removes it from the list. Files stay on disk so worlds and scripts are never lost.
  const instances = config.instances.filter(i => i.id !== id);
  commitConfig({ instances, selected: config.selected === id ? instances[0].id : config.selected });
  return stateFor();
});

ipcMain.handle('versions:list', () => installer.listReleases());

mainHandle('backup:start', async id => {
  const instance = findInstance(id);
  if (busy || importing || backupJob || updating || changingMods.has(id)) throw new Error('An installation is in progress');
  if (runningOn(id)) throw new Error('Close the game first');
  const controller = new AbortController();
  backupJob = { id, controller };
  try {
    const choice = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'createDirectory', 'dontAddToRecent'] });
    if (choice.canceled || choice.filePaths.length !== 1 || config.selected !== id) return null;
    backupJob.pending = exportBackup({ instances: paths.instances, instance, parent: choice.filePaths[0], signal: controller.signal,
      progress: data => send('backup:progress', { id, ...data }) });
    return await backupJob.pending;
  } catch (e) {
    if (controller.signal.aborted) return null;
    throw explain(e);
  } finally { backupJob = null; }
});
mainHandle('backup:cancel', id => {
  if (backupJob && backupJob.id === id) backupJob.controller.abort();
});
mainHandle('instance:import', async kind => {
  if (kind !== 'restore' && kind !== 'mrpack') throw new Error('Access denied');
  if (busy || importing || backupJob || updating) throw new Error('An installation is in progress');
  const controller = new AbortController();
  backupJob = { id: null, controller };
  try {
    const options = kind === 'restore' ? { properties: ['openDirectory', 'dontAddToRecent'] } : {
      properties: ['openFile', 'dontAddToRecent'], filters: [{ name: 'Modrinth', extensions: ['mrpack'] }],
    };
    const choice = await dialog.showOpenDialog(win, options);
    if (choice.canceled || choice.filePaths.length !== 1) return null;
    backupJob.pending = importInstance({
      instances: paths.instances, source: choice.filePaths[0], kind, defaults: store.DEFAULT_INSTANCE,
      slug: store.slug, taken: id => config.instances.some(i => i.id.toLowerCase() === id.toLowerCase()),
      signal: controller.signal, progress: data => send('instance:progress', data),
      commit: instance => {
        const base = instance.name;
        const names = new Set(config.instances.map(i => i.name.toLowerCase()));
        for (let n = 2; names.has(instance.name.toLowerCase()); n++) {
          const suffix = ' (' + n + ')';
          instance.name = base.slice(0, 40 - suffix.length) + suffix;
        }
        const instances = [...config.instances, instance];
        store.save({ ...config, instances });
        config.instances = instances;
      },
    });
    const instance = await backupJob.pending;
    return instance.id;
  } catch (e) {
    if (controller.signal.aborted) return null;
    throw explain(e);
  } finally { backupJob = null; }
});
mainHandle('memory:get', () => ({
  total: Math.floor(os.totalmem() / 1048576), free: Math.floor(os.freemem() / 1048576),
}));
mainHandle('gallery:list', (id, type) => gallery.list(paths.instances, findInstance(id).id, type));
mainHandle('gallery:preview', (id, type, item) => gallery.preview(paths.instances, findInstance(id).id, type, item));
mainHandle('gallery:folder', async (id, type, item) => {
  findInstance(id);
  const dir = item ? await gallery.resolve(paths.instances, id, type, item) : await gallery.folder(paths.instances, id, type, true);
  if (item && type === 'screenshots') return shell.showItemInFolder(dir);
  if (await shell.openPath(dir)) throw new Error('Folder not allowed');
});
mainHandle('gallery:trash', async (id, type, item) => {
  findInstance(id);
  checkBackup(id);
  if (busy || updating || changingMods.has(id)) throw new Error('An installation is in progress');
  if (runningOn(id)) throw new Error('Close the game first');
  changingMods.add(id);
  try {
    const file = await gallery.resolve(paths.instances, id, type, item);
    await shell.trashItem(file);
  } finally { changingMods.delete(id); }
});
mainHandle('crashes:list', id => crashes.listCrashes(paths.instances, findInstance(id).id));
mainHandle('crashes:excerpt', (id, name) => crashes.excerpt(paths.instances, findInstance(id).id, name));
mainHandle('crashes:show', async (id, name) => {
  const file = await crashes.reportPath(paths.instances, findInstance(id).id, name);
  shell.showItemInFolder(file);
});

ipcMain.handle('folder:open', async (_e, id, sub) => {
  const allowed = ['', 'mods', 'scripts', 'logs', 'screenshots', 'saves', 'scripts/imports', 'scripts/libraries', 'scripts/autorun', 'scripts/workspace', 'config'];
  if (!allowed.includes(sub || '')) throw new Error('Folder not allowed');
  const dir = path.join(gameDirOf(id), sub || '');
  await fsp.mkdir(dir, { recursive: true });
  return shell.openPath(dir);
});

// ---------------------------------------------------------------- scripts
async function listLua(root, rel = '', skipped = () => {}) {
  const out = [];
  const stats = [];
  let entries;
  try {
    // A failed seed (including an unsafe scripts folder) no longer stops
    // listing, so the reader must independently reject directory links.
    const dir = path.join(root, rel);
    if ((!rel && !(await fsp.lstat(path.dirname(root))).isDirectory()) || !(await fsp.lstat(dir)).isDirectory()) {
      skipped();
      return out;
    }
    entries = await fsp.readdir(dir, { withFileTypes: true });
  } catch (e) {
    if (e.code === 'ENOENT') return out;
    if (rel) { skipped(); return out; }
    throw explain(e);
  }
  for (const e of entries) {
    if (e.name.startsWith('.')) continue;
    const r = rel ? rel + '/' + e.name : e.name;
    if (e.isDirectory() && rel.split('/').length < 4) out.push(...await listLua(root, r, skipped));
    else if (e.isFile() && /\.(lua|py|mlua|mpy|mblock|block)$/i.test(e.name)) {
      stats.push(async () => {
        try {
          const st = await fsp.lstat(path.join(root, r));
          if (st.nlink > 1) skipped();
          else if (st.isFile()) out.push({ name: r, size: st.size, modified: st.mtimeMs });
        } catch (e) {
          // A file can disappear between enumeration and stat.
          if (e.code !== 'ENOENT') skipped();
        }
      });
    }
  }
  await runPool(stats, 8);
  return out;
}

let lastWarning;
function scriptWarning(id, incomplete) {
  if (!incomplete) { if (lastWarning === id) lastWarning = null; return; }
  if (lastWarning !== id && config.selected === id) {
    lastWarning = id;
    send('scripts:warning', { id, message: require('./bundles').skipped });
  }
}
ipcMain.handle('scripts:list', async (_e, id) => {
  const inst = findInstance(id);
  let incomplete = !store.readOnly && installer.luaSupported(inst) && backupJob?.id !== id && await seedScripts(id);
  const files = await listLua(path.join(paths.instanceDir(id), 'scripts'), '', () => { incomplete = true; });
  scriptWarning(id, incomplete);
  return files.sort((a, b) => (a.name.includes('/') - b.name.includes('/')) || a.name.localeCompare(b.name));
});

ipcMain.handle('scripts:read', async (_e, id, name) => {
  const file = await scriptFiles.scriptPath(gameDirOf(id), safeScriptName(name));
  return fsp.readFile(file, 'utf8');
});

mainHandle('scripts:history', (id, name, version) =>
  scriptFiles.history(gameDirOf(id), safeScriptName(name), version));

ipcMain.handle('scripts:write', async (_e, id, name, content, createOnly, expected) => {
  checkBackup(id);
  if (typeof content !== 'string' || (expected !== undefined && typeof expected !== 'string')) {
    throw new Error('The script changed on disk. Save your edits under another name and reopen the file.');
  }
  return scriptFiles.save(gameDirOf(id), safeScriptName(name), content, createOnly === true, expected);
});

ipcMain.handle('scripts:create', async (_e, id, name, content) => {
  checkBackup(id);
  safeScriptName(name);
  if (!/^[^/\\\x00-\x1f]+\.lua$/i.test(name) || /^(con|prn|aux|nul|com\d|lpt\d)\./i.test(name)) {
    throw new Error('This file name is not allowed');
  }
  return scriptFiles.save(gameDirOf(id), name, content, true);
});

ipcMain.handle('scripts:delete', (_e, id, name) => {
  checkBackup(id);
  const root = gameDirOf(id);
  const file = path.join(root, 'scripts', safeScriptName(name));
  return scriptFiles.change(file, async () => shell.trashItem(await scriptFiles.scriptPath(root, name)));
});

// ---------------------------------------------------------------- mods (Modrinth)
const modsDirOf = id => path.join(gameDirOf(id), 'mods');

ipcMain.handle('mods:search', (_e, id, query, offset, sort) => {
  const inst = findInstance(id);
  if (inst.loader !== 'fabric') throw new Error('Mods need a Fabric instance');
  return modrinth.search({ query, mcVersion: inst.mcVersion, loader: 'fabric', offset: Number(offset) || 0, sort: sort || 'relevance' });
});

ipcMain.handle('mods:list', (_e, id) => modrinth.list(modsDirOf(id)));

ipcMain.handle('mods:updates', (_e, id) => {
  const instance = findInstance(id);
  if (instance.loader !== 'fabric') throw new Error('Mods need a Fabric instance');
  return modrinth.updates({ mcVersion: instance.mcVersion, modsDir: modsDirOf(id) });
});

function modAction(channel, action) {
  ipcMain.handle(channel, async (event, id, ...args) => {
    checkBackup(id);
    if (busy || updating || changingMods.has(id)) throw new Error('An installation is in progress');
    if (runningOn(id)) throw new Error('Close the game first');
    changingMods.add(id);
    try { return await action(event, id, ...args); } finally { changingMods.delete(id); }
  });
}

modAction('mods:install', async (_e, id, projectId) => {
  const inst = findInstance(id);
  if (inst.loader !== 'fabric') throw new Error('Mods need a Fabric instance');
  if (typeof projectId !== 'string' || !/^[A-Za-z0-9]{4,16}$/.test(projectId)) throw new Error('Bad project id');
  return modrinth.install({
    projectId, mcVersion: inst.mcVersion, loader: 'fabric', modsDir: modsDirOf(id),
    report: label => send('progress', { stage: 'mods', label, done: 0, total: 1 }), trash: f => shell.trashItem(f),
  });
});

function safeModFile(file) {
  if (typeof file !== 'string' || !/^[^\\/:*?"<>|]{1,120}\.jar$/i.test(file)) throw new Error('Bad file name');
  if (modrinth.protectedFile(file)) throw new Error('Bad file name');
  return file;
}
modAction('mods:toggle', async (_e, id, file, enabled) => {
  await modrinth.setEnabled(modsDirOf(id), safeModFile(file), Boolean(enabled));
  return modrinth.list(modsDirOf(id));
});
modAction('mods:remove', async (_e, id, file) => {
  const dir = modsDirOf(id);
  safeModFile(file);
  for (const f of [file, file + '.disabled']) if (fs.existsSync(path.join(dir, f))) await shell.trashItem(path.join(dir, f));
  await modrinth.forget(dir, file);
  return modrinth.list(dir);
});

// ---------------------------------------------------------------- imports (bundled Lua modules for require)
ipcMain.handle('imports:list', (_e, id) => bundles.list(gameDirOf(id)));
ipcMain.handle('imports:install', async (_e, id, importId) => {
  checkBackup(id);
  await bundles.install(gameDirOf(id), importId);
  return true;
});
ipcMain.handle('imports:remove', async (_e, id, importId) => {
  checkBackup(id);
  await bundles.remove(gameDirOf(id), importId, file => shell.trashItem(file));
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
  checkBackup(id);
  if (!ADDONS.some(a => a.id === addonId)) throw new Error('Unknown addon');
  const st = await addonState(id);
  st[addonId] = Boolean(enabled);
  await fsp.mkdir(path.dirname(addonFileOf(id)), { recursive: true });
  await fsp.writeFile(addonFileOf(id), JSON.stringify(st, null, 2));
  return ADDONS.map(a => ({ ...a, enabled: st[a.id] === true }));
});

// ---------------------------------------------------------------- docs
ipcMain.handle('docs:get', async () => (await documentation(docsDir)).text);
ipcMain.handle('docs:api', async () => JSON.parse(await fsp.readFile(path.join(docsDir, 'api.json'), 'utf8')));
ipcMain.handle('docs:completions', async () => {
  try { return await fsp.readFile(path.join(docsDir, 'completions.txt'), 'utf8'); } catch { return ''; }
});
ipcMain.handle('docs:open', async () => shell.showItemInFolder((await documentation(docsDir)).file));
ipcMain.handle('clipboard:write', (_e, text) => { clipboard.writeText(String(text)); return true; });

// ---------------------------------------------------------------- bridge to the running game
ipcMain.handle('bridge:available', (_e, id, pid) => bridge.available(gameDirOf(id), pid));
ipcMain.handle('bridge:list', (_e, id) => bridge.list(gameDirOf(id)).map(g => ({ pid: g.pid, player: g.player || null })));
ipcMain.handle('bridge:status', (_e, id, pid) => bridge.status(gameDirOf(id), pid));
ipcMain.handle('bridge:scripts', (_e, id, pid) => bridge.scripts(gameDirOf(id), pid));
ipcMain.handle('bridge:logs', (_e, id, since, pid) => bridge.logs(gameDirOf(id), since, pid));
ipcMain.handle('bridge:eval', (_e, id, code, pid) => bridge.evalCode(gameDirOf(id), code, pid));
ipcMain.handle('bridge:run', (_e, id, name, pid) => bridge.run(gameDirOf(id), safeScriptName(name), pid));
ipcMain.handle('bridge:profileRun', (_e, id, name, pid) => bridge.profileRun(gameDirOf(id), safeScriptName(name), pid));
ipcMain.handle('bridge:profileRead', (_e, id, name, pid, execution) =>
  bridge.profileRead(gameDirOf(id), safeScriptName(name), pid, execution));
ipcMain.handle('bridge:reset', (_e, id, pid, name) =>
  bridge.reset(gameDirOf(id), pid, name == null || name === 'console' ? name : safeScriptName(name)));
ipcMain.handle('bridge:debugBreakpoints', (_e, id, name, lines, pid) => bridge.debugBreakpoints(gameDirOf(id), safeScriptName(name), lines, pid));
ipcMain.handle('bridge:debugState', (_e, id, pid) => bridge.debugState(gameDirOf(id), pid));
ipcMain.handle('bridge:debugCommand', (_e, id, command, pid) => bridge.debugCommand(gameDirOf(id), command, pid));

// The launcher theme colour also colours the Luancher menus in game (config/luancher-client.json, "accent").
async function writeGameTheme(id) {
  const file = path.join(gameDirOf(id), 'config', 'luancher-client.json');
  let cfg = {};
  try {
    cfg = JSON.parse(await fsp.readFile(file, 'utf8'));
    if (!cfg || Array.isArray(cfg) || typeof cfg !== 'object') throw Error();
  } catch (e) {
    if (e.code !== 'ENOENT') {
      send('log', { level: 'WARN', text: '[Luancher] Cannot read luancher-client.json. Check the file. The game theme was left unchanged.' });
      return;
    }
  }
  const accent = config.theme || '#3ddc84';
  if (cfg.accent === accent) return;
  cfg.accent = accent;
  try {
    await fsp.mkdir(path.dirname(file), { recursive: true });
    await scriptFiles.write(file, JSON.stringify(cfg, null, 2));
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
    radius: num(v.radius, 0, 20), scale: num(v.scale, 80, 200),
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
  if (store.readOnly) throw new Error(store.warning);
  checkBackup(id);
  if (busy || changingMods.has(id) || updating) throw new Error('An installation is in progress');
  const acc = accId ? config.accounts.find(a => a.id === accId) : activeAccount();
  if (!acc) throw new Error('Add an account first');
  for (const g of games.values()) {
    if (g.accountId === acc.id) throw new Error(`${acc.name} is already playing. Pick another account for a second game`);
  }
  const instance = findInstance(id);
  busy = true;
  send('status', { state: 'installing', instanceId: id });
  try {
    let lastProgress = 0;
    const plan = await installer.prepare(instance, {
      bundledModsDir,
      report: (stage, label, done, total) => {
        if (done && done !== total && Date.now() - lastProgress < 100) return;
        lastProgress = Date.now();
        send('progress', { stage, label, done, total });
      },
    });
    store.save(config); // persists the resolved Fabric loader version
    if (installer.luaSupported(instance)) {
      scriptWarning(id, await seedScripts(id));
      await writeGameTheme(id);
    }
    const loaderText = instance.loader === 'fabric' ? `, Fabric ${instance.loaderVersion}` : '';
    send('log', { level: 'INFO', text: `[Luancher] Starting ${instance.name} (Minecraft ${instance.mcVersion}${loaderText}) as ${acc.name}` });
    if (!installer.luaSupported(instance)) {
      send('log', { level: 'WARN', text: `[Luancher] Lua scripts work only on Minecraft ${installer.LUA_MC_VERSION} with Fabric. This instance starts without the Lua mod.` });
    }
    let account = { name: acc.name };
    if (acc.type === 'msa') {
      const r = await auth.ensureToken(acc, refresh => {
        acc.refresh = refresh;
        store.save(config);
      });
      Object.assign(acc, r.account);
      store.save(config);
      account = { type: 'msa', name: r.account.name, uuid: r.account.uuid, xuid: r.account.xuid, accessToken: r.token };
    }
    if (!config.accounts.includes(acc)) throw new Error('Unknown account');
    const runId = nextRun++;
    const logName = runningOn(id) ? `${instance.id}-${acc.name}` : instance.id;
    const child = launcher.start(plan, instance, account, {
      logName,
      onLine: line => send('log', { ...line, instanceId: id, text: games.size > 1 ? `[${acc.name}] ${line.text}` : line.text }),
      onExit: (code, logFile) => {
        games.delete(runId);
        send('log', { level: code === 0 ? 'INFO' : 'ERROR', text: `[Luancher] Game of ${acc.name} closed (code ${code}). Log: ${logFile}` });
        send('status', { state: games.size ? 'running' : 'idle', code });
        if (win && !win.isDestroyed() && !win.isVisible()) win.show();
      },
    });
    await require('events').once(child, 'spawn').catch(() => { throw new Error('Java could not start. Check Custom Java and JVM arguments.'); });
    games.set(runId, { child, instanceId: id, accountId: acc.id, name: acc.name, pid: child.pid });
    send('status', { state: 'running', instanceId: id });
    if (config.closeOnLaunch) setTimeout(() => games.has(runId) && win && win.hide(), 4000);
    return runId;
  } catch (err) {
    const failure = explain(err);
    send('status', { state: 'error', instanceId: id, message: failure.message });
    throw failure;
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
app.on('window-all-closed', async () => {
  const job = backupJob;
  if (job) {
    job.controller.abort();
    await job.pending?.catch(() => {});
  }
  app.quit();
});
app.on('will-quit', () => link.stop());
