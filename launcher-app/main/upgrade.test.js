'use strict';
// Optionally exercise the actual 0.6.0 readers/writers without spawning git or
// Electron. From launcher-app in PowerShell, pipe the output of this command:
// $s=@{}; 'paths','store','main','auth' | ForEach-Object { $s[$_] = (git show "main:launcher-app/main/$_.js") -join ( [char]10 ) }
// To include every legacy example and library, run the following lines before piping $s:
// $s.pack=@{}; git ls-tree -r main -- resources/scripts resources/imports | ForEach-Object {
//   if ($_ -match 'blob ([\da-f]+)\s+resources/(.+\.lua)$') { $blob=$Matches[1]; $name=$Matches[2]
//     $s.pack[$name]=@{sha=$blob; text=((git show "main:launcher-app/resources/$name") -join ([char]10))} } }
// ConvertTo-Json -Compress -Depth 5 $s | node main/upgrade.test.js --legacy-stdin
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const test = require('node:test');
const scriptFiles = require('./script-files');
const legacy = process.argv.includes('--legacy-stdin') ? JSON.parse(fs.readFileSync(0, 'utf8')) : null;
const safeStorage = {
  isEncryptionAvailable: () => true,
  encryptString: s => Buffer.from(s).reverse(),
  decryptString: b => Buffer.from(b).reverse().toString(),
};
const plain = obj => JSON.parse(JSON.stringify(obj));
const read = file => fs.readFileSync(file, 'utf8');

// Only the data modules, account migration and example copier. No Electron,
// login, network, real profile directory or top-level main.js initialization.
function profile(root, exampleScriptsDir, sources) {
  function load(name, deps) {
    const module = { exports: {} };
    vm.runInNewContext(sources?.[name] ?? read(path.join(__dirname, name + '.js')), {
      module, Buffer, process: { env: { LUANCHER_HOME: root, APPDATA: root } },
      require: key => { assert.ok(Object.hasOwn(deps, key), key); return deps[key]; },
    });
    return module.exports;
  }
  const paths = load('paths', { path, os: {} });
  assert.equal(paths.config, path.join(root, 'config.json'));
  const store = load('store', { path, fs, './paths': paths, './recovery': require('./recovery') });
  const auth = load('auth', { electron: { safeStorage } });
  const main = sources?.main ?? read(path.join(__dirname, 'main.js'));
  const part = (from, to) => {
    const a = main.indexOf(from), b = main.indexOf(to, a);
    assert.ok(a >= 0 && b > a, from);
    return main.slice(a, b);
  };
  const ctx = { paths, path, fs, fsp: fs.promises, scriptFiles, exampleScriptsDir, config: store.load(), OLD_EXAMPLES: [], explain: e => e };
  vm.runInNewContext(part('const accountId =', 'const activeAccount ='), ctx);
  if (sources) vm.runInNewContext(part('const UPDATED_EXAMPLES', 'async function stateFor'), ctx);
  else {
    const bundles = require('./bundles').createBundles(exampleScriptsDir);
    ctx.seedScripts = id => bundles.seed(paths.instanceDir(id));
  }
  return { ...ctx, store, auth };
}

// --legacy-stdin optionally carries pack[path] = {sha, text}. Check each
// original Git blob before using it as input to the migration.
function originalPack() {
  const result = {};
  if (!legacy?.pack) return result;
  const sha = (algorithm, bytes) => require('node:crypto').createHash(algorithm).update(bytes).digest('hex');
  const hashes = require('./bundle-legacy');
  assert.deepEqual(Object.keys(legacy.pack).sort(), Object.keys(hashes).sort());
  for (const [file, { sha: oid, text }] of Object.entries(legacy.pack)) {
    const src = [text, text + '\n'].find(s => sha('sha1', 'blob ' + Buffer.byteLength(s) + '\0' + s) === oid);
    assert.ok(src, file);
    assert.equal(sha('sha256', src.replace(/\r\n/g, '\n')), hashes[file], file);
    result[file] = src;
  }
  return result;
}

if (legacy?.pack) test('every 0.6.0 example and installed library upgrades only if pristine and keeps its exact original in history', async t => {
  const root = fs.mkdtempSync(path.resolve('.luancher-bundles-'));
  t.after(() => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-bundles-\w+$/);
    fs.rmSync(root, { force: true, recursive: true });
  });
  const entries = Object.entries(originalPack());
  const resources = path.resolve(__dirname, '../resources');
  const modules = require('./bundles').createBundles(path.join(resources, 'scripts'), path.join(resources, 'imports'));
  for (const edited of [false, true]) {
    const dir = path.join(root, edited ? 'custom' : 'original');
    const relative = key => key.replace(/^scripts\//, '').replace(/^imports\//, 'libraries/');
    const file = name => path.join(dir, 'scripts', name);
    const marker = [];
    fs.mkdirSync(file('libraries'), { recursive: true });
    for (const [key, src] of entries) {
      if (key.startsWith('scripts/')) marker.push(relative(key));
      fs.writeFileSync(file(relative(key)), src.replace(/\n/g, '\r\n') + (edited ? '-- player edit' : ''));
    }
    fs.writeFileSync(file('.examples'), marker.join('\n') + '\nmodmenu.lua@4\n');
    await modules.seed(dir);
    await modules.seed(dir);
    for (const [key, src] of entries) {
      const name = relative(key), old = src.replace(/\n/g, '\r\n');
      const current = read(path.join(resources, key));
      const changed = old.replace(/\r\n/g, '\n') !== current.replace(/\r\n/g, '\n');
      assert.equal(read(file(name)), edited ? old + '-- player edit' : changed ? current : old, key);
      const history = await scriptFiles.history(dir, name);
      assert.equal(history.length, !edited && changed ? 1 : 0, key);
      if (history.length) assert.equal(await scriptFiles.history(dir, name, history[0].id), old, key);
    }
  }
});

async function firstStart(t, app, dir, examples, imports) {
  const { JSDOM } = require('jsdom');
  const main = read(path.join(__dirname, 'main.js'));
  const slice = (a,b) => main.slice(main.indexOf(a), main.indexOf(b, main.indexOf(a)));
  const handlers = {}, net = require('./net');
  const ctx = { ...app, path, fs, fsp: fs.promises, busy: false, backupJob: null, games: new Map(),
    app: { getVersion: () => 'test' }, ...net, cleanLook: look => look,
    installer: { isInstalled: async () => true, luaSupported: () => true, LUA_MC_VERSION: '26.3' },
    exampleScriptsDir: examples, importsDir: imports, onDemand: fn => fn(),
    require: key => { assert.equal(key, './bundles'); return require(key); },
    ipcMain: { handle(k, fn) { handlers[k] = (...args) => fn(null, ...args); } } };
  vm.runInNewContext(slice('const activeAccount =', 'function upsertAccount') +
    slice('function findInstance(', 'const gameDirOf =') + slice('const bundles =', '// Window size:') +
    slice('async function listLua(', "ipcMain.handle('scripts:read'"), ctx);
  const view = f => read(path.join(__dirname, '../ui', f));
  const { window: w } = new JSDOM(view('index.html'), { url: 'https://test.invalid/', runScripts: 'outside-only' });
  t.after(() => w.close());
  const automatic = [], pending = [];
  w.setInterval = w.setTimeout = w.requestIdleCallback = w.requestAnimationFrame = () => {};
  w.ResizeObserver = class { observe() {} };
  w.createDocsView = () => () => {};
  w.HTMLCanvasElement.prototype.getContext = () => ({ measureText: () => ({ width: 390 }), clearRect() {}, fillRect() {} });
  const track = p => { pending.push(p); return p; };
  w.luancher = {
    on() {}, getState: ctx.stateFor, listScripts: i => track(handlers['scripts:list'](i)),
    mods: { list: () => track(require('./modrinth').list(path.join(dir, 'mods'))) },
    addons: { list: async () => [] }, play: () => automatic.push('play'),
    bridge: { available: async () => true, list: async () => [],
      run: () => automatic.push('run'), eval: () => automatic.push('eval') },
  };
  w.eval(['i18n.js', 'lua-editor.js', 'accounts.js', 'console.js', 'mods.js', 'app.js'].map(view).join('\n'));
  await new Promise(resolve => setImmediate(resolve));
  await Promise.all(pending);
  await new Promise(resolve => setImmediate(resolve));
  const $ = key => w.document.getElementById(key);
  assert.equal($('accountName').textContent, 'Online', $('toast').textContent);
  assert.equal($('instanceList').childElementCount, 2);
  assert.equal($('ovMods').textContent, '2');
  assert.ok(Number($('ovScripts').textContent) >= 5);
  assert.deepEqual(automatic, []);
}

test('0.6.0 data survives upgrade, rollback and reopening including encrypted credentials and both histories' +
    (legacy ? ' (git show main)' : ' (fixture)'), async t => {
  const root = fs.mkdtempSync(path.resolve('.luancher-upgrade-'));
  t.after(() => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-upgrade-\w+$/);
    fs.rmSync(root, { force: true, recursive: true });
  });
  const bundle = path.join(root, 'examples');
  const pack = originalPack();
  const imports = path.join(root, 'imports');
  fs.mkdirSync(imports);
  fs.writeFileSync(path.join(imports, 'imports.json'), JSON.stringify(['tools','macro'].map(id => ({ id, file: id + '.lua' }))));
  for (const name of ['tools.lua','macro.lua']) fs.writeFileSync(path.join(imports, name), pack['imports/' + name] || 'return 1');
  fs.mkdirSync(bundle);
  fs.writeFileSync(path.join(bundle, 'hello.lua'), pack['scripts/hello.lua'] || 'print(1)');
  for (const name of ['modmenu.lua', 'removed.lua']) fs.writeFileSync(path.join(bundle, name), 'print(1)');
  const old = profile(root, bundle, legacy);
  const seal = s => 'enc:' + safeStorage.encryptString(s).toString('base64');
  const id = 'second';
  const config = {
    ...old.config, window: { x: 10, y: 80, width: 1200, height: 900 }, theme: '#ca55ff',
    look: { accent: '#ca55ff', radius: 5 }, closeOnLaunch: true, selected: id, activeAccount: 'msa:123',
    accounts: [{ id: 'off:local', type: 'offline', name: 'Local' },
      { id: 'msa:123', type: 'msa', name: 'Online', uuid: '123', xuid: '234', expires: Date.now() + 3600000,
        refresh: seal('refresh-fixture'), token: seal('session-fixture') }],
    instances: [old.config.instances[0], { ...old.config.instances[0], id, name: 'Zażółć', loaderVersion: '0.18.6',
      memoryMb: 5120, width: 1440, height: 900, javaPath: 'Z:/example/java.exe', jvmArgs: '-Dtest=1', custom: true }],
  };
  old.store.save(config);
  const dir = old.paths.instanceDir(id), file = n => path.join(dir, 'scripts', n);
  assert.equal(dir, path.join(root, 'instances', id));
  await old.seedScripts(id);
  if (!legacy) await require('./bundles').createBundles(bundle, imports).install(dir, 'tools');
  fs.writeFileSync(file('libraries/tools.lua'), read(path.join(imports, 'tools.lua')).replace(/\n/g, '\r\n'));
  fs.writeFileSync(file('libraries/macro.lua'), '-- player edits');
  fs.mkdirSync(path.join(dir, 'mods'));
  for (const name of ['one.jar', 'two.jar.disabled']) fs.writeFileSync(path.join(dir, 'mods', name), name);
  fs.unlinkSync(file('removed.lua'));
  const files = ['modmenu.lua', 'modmenu.old.lua', 'libraries/user.lua', 'autorun/custom.lua', 'notes.mpy', 'blocks.mblock', 'workspace/data.bin'];
  for (const name of files) fs.writeFileSync(file(name), 'custom ' + name + '\r\n');
  const source = 'print(42)\r\n';
  fs.writeFileSync(file('personal.lua'), source);
  fs.writeFileSync(path.join(bundle, 'new.lua'), 'print(3)');
  // A stale staging file from the legacy writer must not supersede the profile.
  const interrupted = old.paths.config + '.tmp';
  fs.writeFileSync(interrupted, '{"accounts":');
  fs.utimesSync(interrupted, new Date(0), new Date(0));
  const upgraded = profile(root, bundle);
  const originalBackup = fs.readdirSync(root).find(n => /^\.config\.json\.recovery-.*\.bak$/.test(n));
  assert.ok(originalBackup);
  assert.equal(upgraded.store.readOnly, false);
  assert.deepEqual(plain(upgraded.config), plain(config));
  assert.equal((await upgraded.auth.ensureToken(upgraded.config.accounts[1])).token, 'session-fixture');
  const next = path.join(root, 'next');
  fs.cpSync(bundle, next, { recursive: true });
  fs.writeFileSync(path.join(next, 'hello.lua'), 'print("updated")');
  fs.writeFileSync(path.join(imports, 'tools.lua'), 'return 2');
  await firstStart(t, upgraded, dir, next, imports);
  if (!legacy || legacy.pack) {
    assert.equal(read(file('hello.lua')), 'print("updated")');
    assert.equal(read(file('libraries/tools.lua')), 'return 2');
  }
  const modules = require('./bundles').createBundles(next, imports);
  assert.ok((await modules.list(dir)).find(m => m.id === 'macro').modified);
  await assert.rejects(modules.install(dir, 'macro'), /Local changes/);
  await scriptFiles.save(dir, 'personal.lua', 'print(43)', false, source);
  upgraded.config.instances[1].memoryMb = 6144;
  upgraded.store.save(upgraded.config);
  // 0.6.0 had no AI. Create data in the new version and prove 0.6.0
  // leaves it byte-identical while modifying its own files.
  const ai = () => require('./ai').createAI({ root, safeStorage, clipboard: { readText: () => 'ai-fixture' },
    docsDir: path.join(__dirname, '../resources/docs') });
  const provider = { provider: 'custom', base: 'https://test.invalid/v1', model: 'mock-model' };
  const assistant = ai();
  t.mock.method(global, 'fetch', async (url, opts) => {
    assert.equal(opts.headers.Authorization, 'Bearer ai-fixture');
    if (url === provider.base + '/models') return Response.json({ data: [{ id: provider.model }] });
    assert.equal(url, provider.base + '/chat/completions');
    return new Response('data: {"choices":[{"delta":{"content":"print(42)"}}]}\n\ndata: [DONE]\n\n');
  });
  for (const action of ['paste', 'models', 'model']) await assistant.configure({ action, ...provider });
  const cfg = await assistant.settings();
  const chat = await assistant.send(id, { prompt: 'Print 42', model: cfg.model, providerId: cfg.id }, () => {});
  const aiBytes = () => fs.readdirSync(path.join(root, 'ai')).sort().map(n => read(path.join(root, 'ai', n)));
  const before = aiBytes();
  assert.doesNotMatch(before.join(''), /ai-fixture/);
  fs.unlinkSync(path.join(bundle, 'new.lua'));
  const rollback = profile(root, bundle, legacy);
  assert.deepEqual(plain(rollback.config), plain(upgraded.config));
  assert.equal((await rollback.auth.ensureToken(rollback.config.accounts[1])).token, 'session-fixture');
  await rollback.seedScripts(id);
  rollback.config.closeOnLaunch = false;
  rollback.store.save(rollback.config);
  assert.equal(read(file('personal.lua')), 'print(43)');
  fs.writeFileSync(file('personal.lua'), 'print(44)');
  const reopened = profile(root, bundle);
  assert.equal(read(path.join(root, originalBackup)), '{"accounts":');
  assert.deepEqual(plain(reopened.config), plain(rollback.config));
  assert.deepEqual(aiBytes(), before);
  assert.equal((await ai().history(id)).chats[0].id, chat.id);
  await ai().configure({ action: 'models', ...provider });
  const [backup] = await scriptFiles.history(dir, 'personal.lua');
  assert.equal(await scriptFiles.history(dir, 'personal.lua', backup.id), source);
  assert.equal(read(file('personal.lua')), 'print(44)');
  assert.equal(read(file('libraries/macro.lua')), '-- player edits');
  assert.equal(read(path.join(dir, 'mods/one.jar')), 'one.jar');
  assert.equal(read(path.join(dir, 'mods/two.jar.disabled')), 'two.jar.disabled');
  assert.equal(read(file('new.lua')), 'print(3)');
  assert.equal(fs.existsSync(file('removed.lua')), false);
  for (const name of files) assert.equal(read(file(name)), 'custom ' + name + '\r\n');
});
