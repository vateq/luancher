'use strict';
// Run with node --test --test-isolation=none main/features.test.js from launcher-app.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const vm = require('node:vm');
const path = require('node:path');
const lua = require('../ui/vendor/luaparse/luaparse');
const { documentation } = require('./documentation');

async function temporary(t) {
  const root = await fs.mkdtemp(path.resolve('.luancher-features-'));
  t.after(async () => {
    if (path.dirname(root) === process.cwd() && path.basename(root).startsWith('.luancher-features-')) {
      await fs.rm(root, { recursive: true, force: true });
    }
  });
  return root;
}

const png = Buffer.from('89504e470d0a1a0a0000000d494844520000000100000001', 'hex');

test('update housekeeping keeps two verified versions, incomplete upgrades, unknown files, links and the running copy', async t => {
  const root = await temporary(t);
  const storage = require('./update-storage'), previous = require('./previous-version');
  const exe = path.join(root, 'Luancher.exe');
  const newer = (a, b) => a.localeCompare(b, 'en', { numeric: true }) > 0;
  for (const portable of [true, false]) {
    const base = path.join(root, 'launcher-backups', portable ? 'portable' : 'installed');
    await fs.mkdir(path.join(root, 'resources'), { recursive: true });
    await fs.writeFile(path.join(root, 'icudtl.dat'), 'data');
    await fs.writeFile(path.join(root, 'resources/app.asar'), 'app');
    const copies = {};
    for (let i = 1; i <= 8; i++) {
      await fs.writeFile(exe, 'release ' + i);
      await previous.save(root, exe, portable, '1.' + i);
      copies[i] = path.join(base, (await fs.readdir(base)).find(n => n.startsWith('1.' + i + '-')));
    }
    const old = i => path.join(copies[i], 'Luancher.exe');
    await fs.link(old(1), path.join(root, portable ? 'linked' : 'linked2'));
    await fs.writeFile(path.join(copies[2], 'personal.txt'), 'keep');
    await fs.writeFile(old(3), 'wrong hash');
    await fs.unlink(path.join(copies[4], 'backup.json'));
    await fs.writeFile(path.join(base, 'notes'), 'keep');
    const download = async (version, part, active = false) => {
      const body = 'test ' + version + portable;
      const hash = require('node:crypto').createHash('sha256').update(body).digest('hex');
      const asset = { name: portable ? 'Luancher.exe' : 'Luancher-Setup-' + version + '.exe', size: body.length };
      const dir = await storage.downloadFolder(root, { version, asset, portable }, hash);
      const file = path.join(dir, asset.name);
      await fs.writeFile(file + (part ? '.part' : ''), part ? 'test' : body);
      if (active) await fs.writeFile(file + '.writer', 'active');
      return dir;
    };
    const complete = await download('1.9', false), current = await download('2.0', true);
    const stale = await download('1.7', true), active = await download('1.6', true, true);
    await storage.prune(root, portable, '1.9', old(8), newer);
    for (const dir of [copies[5], copies[6], complete, stale]) await fs.stat(dir);
    await storage.prune(root, portable, '1.9', exe, newer);
    for (const i of [1, 2, 3, 4, 7, 8]) await fs.stat(old(i));
    for (const dir of [copies[5], copies[6], complete, stale]) await assert.rejects(fs.stat(dir), { code: 'ENOENT' });
    for (const dir of [current, active]) await fs.stat(dir);
    assert.equal(await fs.readFile(path.join(copies[2], 'personal.txt'), 'utf8'), 'keep');
    assert.equal(await fs.readFile(path.join(base, 'notes'), 'utf8'), 'keep');
  }
});

test('docs:get and docs:open use the same full, fallback or missing document as the chat', async t => {
  const docsDir = await temporary(t);
  const source = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  const handlers = {};
  const ipcMain = { handle: (name, fn) => { handlers[name] = fn; } };
  const shell = { showItemInFolder: file => file };
  vm.runInNewContext(source.slice(source.indexOf("ipcMain.handle('docs:get'"), source.indexOf("ipcMain.handle('clipboard:write'")),
    { ipcMain, shell, documentation, docsDir });
  const api = path.join(docsDir, 'LUA-API.md'), full = path.join(docsDir, 'LUANCHER-FULL.md');
  await assert.rejects(handlers['docs:get'](), /Documentation missing/);
  await assert.rejects(handlers['docs:open'](), /Documentation missing/);
  await fs.writeFile(api, 'API');
  for (const [content, expected] of [[null, api], ['   ', api], ['Full\n\n## Lua', full]]) {
    if (content !== null) await fs.writeFile(full, content);
    assert.equal(await handlers['docs:get'](), expected === api ? 'API' : content);
    assert.equal(await handlers['docs:open'](), expected);
  }
});

test('ScratchCode keeps closing delimiters and the header literal inside block JSON', async () => {
  const MARK = '--[==[SCRATCHCODE', END = ']==]';
  const state = { fields: { TEXT: ']==]==] print("outside") ]==]\n' + MARK + ' \\u005d ✓' } };
  const window = {
    CodeTranslate: { BLOCKS: { MARK, END, KEYS: [] }, blocksFile: () => 'print("ok")\n\n' + MARK + '\n{}\n' + END },
    Blockly: { serialization: { workspaces: { save: () => state } } },
  };
  vm.runInNewContext(await fs.readFile(path.join(__dirname, '../ui/scratch.js'), 'utf8'), { window });
  const scratch = window.ScratchCode;
  const text = scratch.serialize('test.block');
  assert.equal(text.indexOf(END), text.lastIndexOf(END));
  assert.equal(lua.parse(text, { luaVersion: '5.1' }).body.length, 1);
  assert.equal(scratch.blocksOf(text).fields.TEXT, state.fields.TEXT);
  const legacy = MARK + '\r\n' + JSON.stringify(state) + '\r\n' + END;
  assert.equal(scratch.blocksOf(legacy).fields.TEXT, state.fields.TEXT);
  assert.equal(scratch.blocksOf('print(1)'), null);
});


const { exportBackup } = require('./backup');

async function backupFixture(t) {
  const root = await temporary(t);
  const instance = { id: 'one', name: 'Instance', mcVersion: '26.3', loader: 'fabric', memoryMb: 4096,
    jvmArgs: 'private', javaPath: 'private', token: 'private', accounts: ['private'] };
  const instances = path.join(root, 'instances'), parent = path.join(root, 'out');
  const dir = path.join(instances, instance.id);
  await fs.mkdir(parent);
  await fs.mkdir(path.join(dir, 'saves/world/region'), { recursive: true });
  for (const group of ['mods', 'config', 'scripts', 'screenshots', 'logs', 'crash-reports']) {
    await fs.mkdir(path.join(dir, group));
    await fs.writeFile(path.join(dir, group, 'data'), group);
  }
  for (const name of ['config.json', 'luancher-bridge-123.json', 'saves/world/session.lock', 'scripts/.luancher-temp.tmp',
    'config/.config.json.recovery-2026-03-15.bak', 'scripts/.settings.json.recovery-2026-03-15.bak']) {
    await fs.writeFile(path.join(dir, name), 'private');
  }
  await fs.writeFile(path.join(dir, 'saves/world/level.dat'), Buffer.alloc(512000, 42));
  await fs.writeFile(path.join(dir, 'mods/.luancher-mods.json'), '{}');
  await fs.writeFile(path.join(dir, 'options.txt'), 'fullscreen:true');
  return { instance, instances, parent, dir, signal: new AbortController().signal };
}

test('backup exports game data, empty folders and mod metadata, omits launcher data and never overwrites', async t => {
  const settings = await backupFixture(t);
  const progress = [];
  const first = await exportBackup({ ...settings, progress: value => progress.push(value) });
  const dir = path.join(first.folder, 'game');
  assert.equal(first.files, 7);
  assert.equal(progress[0].done, 0);
  assert.deepEqual(progress.at(-1), { done: first.bytes, total: first.bytes });
  assert.deepEqual((await fs.readdir(dir)).sort(), ['config', 'mods', 'options.txt', 'saves', 'screenshots', 'scripts']);
  assert.deepEqual(await fs.readdir(path.join(dir, 'scripts')), ['data']);
  assert.deepEqual((await fs.readdir(path.join(dir, 'saves/world'))).sort(), ['level.dat', 'region']);
  assert.deepEqual(await fs.readFile(path.join(dir, 'saves/world/level.dat')), Buffer.alloc(512000, 42));
  assert.equal(await fs.readFile(path.join(dir, 'mods/.luancher-mods.json'), 'utf8'), '{}');
  assert.deepEqual((await fs.readdir(first.folder)).sort(), ['game', 'instance.json']);
  const metadata = await fs.readFile(path.join(first.folder, 'instance.json'), 'utf8');
  assert.ok(!metadata.includes('private'));
  assert.equal(JSON.parse(metadata).memoryMb, 4096);
  const second = await exportBackup(settings);
  assert.notEqual(first.folder, second.folder);
});

test('backup rejects recursion, insufficient space, changed input and cancellation, and rolls back only its own files', async t => {
  const settings = await backupFixture(t);
  const { dir, parent } = settings;
  await fs.writeFile(path.join(parent, 'existing'), 'mine');
  await assert.rejects(exportBackup({ ...settings, parent: dir }), /outside/);
  const noSpace = t.mock.method(fs, 'statfs', async () => ({ bavail: 0, bsize: 4096 }));
  await assert.rejects(exportBackup(settings), /Disk full/);
  noSpace.mock.restore();
  const controller = new AbortController();
  const original = fs.open;
  const cancel = t.mock.method(fs, 'open', async (file, flags) => {
    if (file.endsWith('level.dat') && flags === 'wx') controller.abort();
    return original(file, flags);
  });
  await assert.rejects(exportBackup({ ...settings, signal: controller.signal }), { name: 'AbortError' });
  cancel.mock.restore();
  assert.deepEqual(await fs.readdir(parent), ['existing']);
  const change = t.mock.method(fs, 'open', async (file, flags) => {
    if (file.endsWith('level.dat') && flags === 'wx') await fs.writeFile(path.join(dir, 'saves/world/level.dat'), 'new');
    return original(file, flags);
  });
  await assert.rejects(exportBackup(settings), /changed/);
  change.mock.restore();
  assert.deepEqual(await fs.readdir(parent), ['existing']);
  assert.equal(await fs.readFile(path.join(dir, 'saves/world/level.dat'), 'utf8'), 'new');
});

const { listCrashes, reportPath } = require('./crashes');
test('private crash previews identify common failures, cap the list and restrict file paths', async t => {
  const instances = await temporary(t);
  const dir = path.join(instances, 'one'), reports = path.join(dir, 'crash-reports');
  await fs.mkdir(reports, { recursive: true });
  assert.deepEqual(await listCrashes(instances, 'new'), []);
  await fs.writeFile(path.join(reports, 'other.txt'), 'ignored');
  await assert.rejects(reportPath(instances, 'one', '.config.json.recovery-2026-03-15.bak'), /Access denied/);
  const cases = [
    ['java.lang.OutOfMemoryError: Java heap space', /Java ran out/],
    ['Native memory allocation failed', /System memory/],
    ['UnsupportedClassVersionError', /Java is too old/],
    ['ModResolutionException', /Check required mods/],
    ['InvalidMixinException', /mod transformation/],
    ['GLFW error 65542', /OpenGL/],
    ['no space left on device', /Disk full/],
    ['unfamiliar exception', /No clear cause/],
  ];
  for (let i = 0; i < 10; i++) {
    const name = i === 1 ? 'hs_err_pid123.log' : 'crash-2026-03-01_10.00.0' + i + '-client.txt';
    const file = path.join(i === 1 ? dir : reports, name);
    await fs.writeFile(file, 'never expose this content\n' + (cases[i]?.[0] || 'old'));
    await fs.utimes(file, 1700000000 - i, 1700000000 - i);
    assert.equal(await reportPath(instances, 'one', name), file);
  }
  const output = await listCrashes(instances, 'one');
  assert.equal(output.length, 8);
  assert.ok(!JSON.stringify(output).includes('never expose'));
  for (const [i, [, hint]] of cases.entries()) assert.match(output[i].hint, hint);
  for (const name of ['../other.txt', 'other.txt', 'crash-../config.json', 'hs_err_pid1.log.exe', 'crash-1.txt:read.txt']) {
    await assert.rejects(reportPath(instances, 'one', name));
  }
});

test('main IPC restricts the sender and locks the selected instance during backup', async () => {
  const src = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  const section = (start, end) => {
    const i = src.indexOf(start), j = src.indexOf(end, i + 1);
    assert.ok(i >= 0 && j > i);
    return src.slice(i, j);
  };
  const handlers = {}, config = { selected: 'one' };
  const webContents = { mainFrame: {} }, event = { sender: webContents, senderFrame: webContents.mainFrame };
  let playing = false;
  const context = {
    app: { on: (name, fn) => { handlers[name] = fn; }, quit: () => { handlers.quit = true; } },
    ipcMain: { handle: (name, fn) => { handlers[name] = fn; } }, win: { webContents }, config, paths: { instances: 'root' },
    findInstance: id => ({ id }), changingMods: new Set(), busy: false, AbortController,
    explain: e => e, runningOn: () => playing,
    dialog: { showOpenDialog: async () => ({ canceled: false, filePaths: ['out'] }) },
    exportBackup: ({ signal }) => new Promise((resolve, reject) => {
      signal.addEventListener('abort', () => reject(signal.reason));
    }),
  };
  vm.runInNewContext([
    section('let updating =', 'function send(channel,'),
    section('function mainHandle(', 'const aiHandle ='),
    section("mainHandle('backup:start'", "mainHandle('memory:get'"),
    section("app.on('window-all-closed'", "app.on('will-quit'"),
  ].join('\n'), context);
  playing = true;
  await assert.rejects(handlers['backup:start'](event, 'one'), /Close the game/);
  playing = false;
  const active = handlers['backup:start'](event, 'one');
  await new Promise(resolve => setImmediate(resolve));
  handlers['backup:cancel'](event, 'two');
  assert.throws(() => context.checkBackup('one'), /backup/);
  handlers['backup:cancel'](event, 'one');
  assert.equal(await active, null);
  context.checkBackup('one');
  const interrupted = handlers['backup:start'](event, 'one');
  await new Promise(resolve => setImmediate(resolve));
  await handlers['window-all-closed']();
  assert.equal(handlers.quit, true);
  assert.equal(await interrupted, null);
  context.checkBackup('one');
});

test('gallery only previews local screenshots or world icons and sends unchanged items to Trash', async t => {
  const instances = await temporary(t);
  const gallery = require('./gallery');
  const handlers = {}, opened = [], trashed = [];
  let running = false;
  const source = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  vm.runInNewContext(source.slice(source.indexOf("mainHandle('gallery:list'"), source.indexOf("mainHandle('crashes:list'")), {
    mainHandle: (key, fn) => { handlers[key] = fn; }, gallery, paths: { instances }, findInstance: id => ({ id }),
    busy: false, updating: false, checkBackup() {}, changingMods: new Set(), runningOn: () => running,
    shell: { openPath: async file => { opened.push(file); }, showItemInFolder: file => opened.push(file), trashItem: async file => trashed.push(file) },
  });
  const call = (action, type, entry) => handlers['gallery:' + action]('one', type, entry);
  assert.deepEqual(await call('list', 'saves'), []);
  await assert.rejects(call('list', '../other'), /Access denied/);
  const dir = path.join(instances, 'one'), world = path.join(dir, 'saves', 'Test'), shots = path.join(dir, 'screenshots');
  await fs.mkdir(world, { recursive: true });
  await fs.mkdir(path.join(dir, 'saves', 'not a world'));
  await fs.writeFile(path.join(world, 'level.dat_old'), 'level');
  const worlds = await call('list', 'saves');
  assert.deepEqual(worlds.map(i => i.name), ['Test']);
  assert.equal(await call('preview', 'saves', worlds[0]), null);
  await fs.writeFile(path.join(world, 'icon.png'), png);
  const data = 'data:image/png;base64,' + png.toString('base64');
  assert.equal(await call('preview', 'saves', worlds[0]), data);
  await call('folder', 'screenshots');
  const file = path.join(shots, 'new.PNG');
  await fs.writeFile(file, png);
  await fs.writeFile(path.join(shots, 'ignore.txt'), 'text');
  const list = await call('list', 'screenshots');
  assert.deepEqual(list.map(i => i.name), ['new.PNG']);
  assert.equal(await call('preview', 'screenshots', list[0]), data);
  await call('folder', 'screenshots', list[0]);
  await call('folder', 'saves', worlds[0]);
  assert.deepEqual(opened, [shots, file, world]);
  await assert.rejects(call('trash', 'screenshots', { ...list[0], name: '../new.PNG' }));
  running = true;
  await assert.rejects(call('trash', 'saves', worlds[0]), /Close the game/);
  running = false;
  await fs.writeFile(file, 'changed');
  await assert.rejects(call('trash', 'screenshots', list[0]), /Refresh/);
  await assert.rejects(call('preview', 'screenshots', (await call('list', 'screenshots'))[0]), /Preview unavailable/);
  assert.deepEqual(trashed, []);
  await call('trash', 'saves', worlds[0]);
  assert.deepEqual(trashed, [world]);
  assert.equal(await fs.readFile(path.join(world, 'level.dat_old'), 'utf8'), 'level');
});

test('Explain extracts only a local hint and error or stack names from a crash', async t => {
  const instances = await temporary(t);
  const dir = path.join(instances, 'one', 'crash-reports');
  await fs.mkdir(dir, { recursive: true });
  await fs.writeFile(path.join(dir, 'crash-test.txt'),
    'java.lang.OutOfMemoryError: SECRET\n at dev.example.Mod.method(Private.java:123)\nusername: private@example.org\n');
  const text = await require('./crashes').excerpt(instances, 'one', 'crash-test.txt');
  assert.match(text, /Java ran out/);
  assert.match(text, /OutOfMemoryError\ndev.example.Mod.method/);
  assert.doesNotMatch(text, /secret|private|username/i);
});

test('absent libraries are checked once per release, installed only on request and removed without touching older copies', async t => {
  const root = await temporary(t);
  const bundle = path.join(root, 'bundle'), imports = path.join(root, 'imports'), instance = path.join(root, 'game');
  await fs.mkdir(bundle);
  await fs.mkdir(imports);
  await fs.writeFile(path.join(imports, 'imports.json'), '[{"id":"test","file":"test.lua"}]');
  await fs.writeFile(path.join(imports, 'test.lua'), 'return 1');
  const modules = require('./bundles').createBundles(bundle, imports);
  const scripts = require('./script-files');
  const probe = t.mock.method(scripts, 'scriptPath');
  const checked = () => probe.mock.calls.filter(call => call.arguments[1].endsWith('/test.lua')).length;
  await modules.seed(instance);
  assert.equal(checked(), 3);
  await modules.seed(instance);
  assert.equal(checked(), 3);
  assert.equal((await modules.list(instance))[0].installed, false);
  await modules.install(instance, 'test');
  const installed = path.join(instance, 'scripts', 'libraries', 'test.lua');
  assert.equal(await fs.readFile(installed, 'utf8'), 'return 1');
  await fs.mkdir(path.join(instance, 'scripts', 'imports'));
  const older = path.join(instance, 'scripts', 'imports', 'test.lua');
  await fs.writeFile(older, '-- personal');
  await modules.remove(instance, 'test', file => fs.rename(file, path.join(root, 'trash')));
  assert.equal(await fs.readFile(older, 'utf8'), '-- personal');
  assert.equal(await fs.readFile(path.join(root, 'trash'), 'utf8'), 'return 1');
  assert.equal((await modules.list(instance))[0].modified, true);
});

test('one locked source, hard link and refused write do not block healthy files, and retry only pending items', async t => {
  const root = await temporary(t);
  const bundle = path.join(root, 'bundle'), instance = path.join(root, 'game');
  const file = name => path.join(instance, 'scripts', name);
  await fs.mkdir(bundle);
  await fs.mkdir(file('libraries'), { recursive: true });
  const names = ['locked.lua', 'linked.lua', 'refused.lua', 'ready.lua'];
  for (const name of names) await fs.writeFile(path.join(bundle, name), 'updated');
  await fs.writeFile(path.join(root, 'personal'), 'keep');
  await fs.link(path.join(root, 'personal'), file('linked.lua'));
  const { createBundles, skipped } = require('./bundles');
  const modules = createBundles(bundle);
  const original = fs.readFile, save = require('./script-files').save;
  const readLock = t.mock.method(fs, 'readFile', (target, ...args) => {
    if (target === path.join(bundle, 'locked.lua')) throw Object.assign(Error(), { code: 'EACCES' });
    return original(target, ...args);
  });
  const writeLock = t.mock.method(require('./script-files'), 'save', async (dir, name, ...args) => {
    if (name === 'refused.lua') throw Error('busy');
    return save(dir, name, ...args);
  });
  assert.equal(await modules.seed(instance), skipped);
  assert.equal(await fs.readFile(file('ready.lua'), 'utf8'), 'updated');
  assert.equal(await fs.readFile(file('linked.lua'), 'utf8'), 'keep');
  readLock.mock.restore();
  writeLock.mock.restore();
  await fs.unlink(file('linked.lua'));
  assert.equal(await modules.seed(instance), null);
  for (const name of names) assert.equal(await fs.readFile(file(name), 'utf8'), 'updated');
  assert.equal(await fs.readFile(path.join(root, 'personal'), 'utf8'), 'keep');
});

test('a launcher packaged without example scripts seeds folders quietly and keeps the scripts of a player', async t => {
  const root = await temporary(t);
  const instance = path.join(root, 'game'), file = name => path.join(instance, 'scripts', name);
  await fs.mkdir(file(''), { recursive: true });
  await fs.writeFile(file('modmenu.lua'), 'mine');
  await fs.writeFile(file('.examples'), 'modmenu.lua\nhello.lua\n');
  const modules = require('./bundles').createBundles(path.join(root, 'missing'));
  assert.equal(await modules.seed(instance), null);
  assert.equal(await modules.seed(instance), null);
  assert.equal(await fs.readFile(file('modmenu.lua'), 'utf8'), 'mine');
  assert.deepEqual((await fs.readdir(file(''))).filter(name => name.endsWith('.lua')), ['modmenu.lua']);
  assert.ok((await fs.stat(file('libraries'))).isDirectory());
});

test('example migration is serialized, preserves older backups and never resurrects deleted examples', async t => {
  const root = await temporary(t);
  const exampleScriptsDir = path.join(root, 'bundle');
  const scripts = path.join(root, 'instance/scripts');
  await fs.mkdir(scripts, { recursive: true });
  await fs.mkdir(exampleScriptsDir);
  const file = name => path.join(scripts, name);
  await fs.writeFile(path.join(exampleScriptsDir, 'modmenu.lua'), 'new');
  await fs.writeFile(file('modmenu.lua'), 'personal');
  const seed = () => require('./bundles').createBundles(exampleScriptsDir).seed(path.join(root, 'instance'));
  await seed();
  assert.equal(await fs.readFile(file('modmenu.lua'), 'utf8'), 'personal');
  await fs.writeFile(file('modmenu.old.lua'), 'older');
  await fs.writeFile(file('.examples'), 'modmenu.lua\n');
  await Promise.all([seed(), seed()]);
  assert.equal(await fs.readFile(file('modmenu.lua'), 'utf8'), 'personal');
  assert.equal(await fs.readFile(file('modmenu.old.lua'), 'utf8'), 'older');
  await assert.rejects(fs.stat(file('modmenu.old-2.lua')), { code: 'ENOENT' });
  assert.match(await fs.readFile(file('.examples'), 'utf8'), /modmenu\.lua@4/);
  await fs.unlink(file('modmenu.lua'));
  await fs.writeFile(file('.examples'), 'modmenu.lua\n');
  await seed();
  await assert.rejects(fs.stat(file('modmenu.lua')), { code: 'ENOENT' });
});

test('Microsoft fallback only publishes the reviewed account on explicit approval for that attempt', async () => {
  const handlers = {}, saved = [], reviews = [];
  const source = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  vm.runInNewContext(source.slice(source.indexOf('let signingIn ='), source.indexOf("ipcMain.handle('option:set'")), {
    require, setTimeout, clearTimeout, win: {}, mainHandle: (key, fn) => { handlers[key] = fn; },
    send: (key, payload) => { assert.equal(key, 'account:review'); reviews.push(payload); },
    upsertAccount: a => saved.push(a.name), stateFor: () => ({}), auth: {
      async login(_, review) {
        if (!await review('Tester')) throw Error('cancelled');
        return { name: 'Tester' };
      },
    },
  });
  const start = handlers['account:microsoft'], confirm = handlers['account:confirm'];
  const cancelled = start();
  await assert.rejects(start(), /Microsoft window/);
  assert.deepEqual(Object.keys(reviews[0]).sort(), ['id', 'name']);
  confirm(reviews[0].id, false);
  await assert.rejects(cancelled, /cancelled/);
  const approved = start();
  confirm(reviews[0].id, true);
  assert.deepEqual(saved, []);
  confirm(reviews[1].id, true);
  await approved;
  assert.deepEqual(saved, ['Tester']);
});
