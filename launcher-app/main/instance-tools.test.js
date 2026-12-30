'use strict';
// A detached DOM and injected IPC fakes, with no Electron or system dialogs.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { JSDOM } = require('jsdom');
const read = f => fs.readFileSync(path.join(__dirname, '../ui', f), 'utf8');

function view(t) {
  const { window } = new JSDOM(read('index.html'), { runScripts: 'outside-only' });
  t.after(() => window.close());
  const $ = id => window.document.getElementById(id);
  const events = {}, calls = [];
  const api = {
    on: (key, fn) => { events[key] = fn; },
    memory: async () => ({ free: 3200, total: 8192 }),
    copy: text => calls.push(text), models: {}, backup: {}, crashes: {},
  };
  Object.assign(window, {
    $, api, script: {}, current: { id: 'one', name: 'Instance', memoryMb: 24576 },
    state: {}, activeTab: 'overview', fmtGb: mb => mb / 1024 + ' GB', toast: text => calls.push(text), errText: e => e.message,
    el: (tag, cls, label) => {
      const node = window.document.createElement(tag);
      node.className = cls;
      if (label) node.textContent = label;
      return node;
    },
  });
  const app = read('app.js');
  const settings = app.slice(app.indexOf('function fillSettings()'), app.indexOf('// ---------------------------------------------------------------- play'));
  window.eval(read('instance-tools.js') + '\n' + settings + '\nwindow.fillSettings = fillSettings;');
  return { window, api, $, calls, events, tools: window.instanceTools };
}

test('Settings only reveals a previous launcher after a click and keeps that action usable after a failed verification', async t => {
  const { window, api, $, calls } = view(t);
  const src = read('app.js');
  const panel = src.slice(src.indexOf('// ---------------------------------------------------------------- launcher updates'), src.indexOf('// ---------------------------------------------------------------- start'));
  window.eval(panel + '\nwindow.readPrevious = previousVersion;');
  const control = $('updatePrevious');
  let version = null, valid = false;
  const actions = [];
  api.update = { previous: async reveal => {
    actions.push(reveal);
    if (!reveal) return version;
    if (!valid) throw Error('Could not verify');
  } };
  await window.readPrevious();
  assert.ok(control.hidden);
  version = '0.6.0';
  await window.readPrevious();
  assert.ok(!control.hidden);
  assert.match(control.textContent, /Show previous version · v0\.6\.0/);
  assert.deepEqual(actions, [false, false]);
  await control.onclick();
  assert.equal(calls.at(-1), 'Could not verify');
  assert.equal(control.disabled, false);
  valid = true;
  await control.onclick();
  assert.match(calls.at(-1), /Close this launcher/);
  assert.deepEqual(actions, [false, false, true, true]);
});

test('memory supports saved large and nonstandard values, offers optional advice and respects JVM overrides', async t => {
  const { window, api, $, calls, tools } = view(t);
  const form = $('settingsForm').elements;
  window.fillSettings();
  assert.equal(form.memoryMb.value, '24576');
  window.current.memoryMb = 5123;
  window.fillSettings();
  assert.equal(form.memoryMb.value, '5123');
  await tools.refreshMemory();
  assert.match($('memoryWarning').textContent, /low/);
  assert.equal($('memoryTarget').textContent, '2 GB');
  assert.equal(form.memoryMb.value, '5123');
  $('memoryApply').onclick();
  assert.equal(form.memoryMb.value, '2048');
  assert.equal($('memoryWarning').hidden, true);
  form.jvmArgs.value = '-Xmx1G';
  await tools.refreshMemory();
  assert.match($('memoryWarning').textContent, /overrides/);
  assert.equal($('memorySuggestion').hidden, true);
  form.jvmArgs.value = '';
  api.memory = async () => ({ total: 4096, free: 900 });
  await tools.refreshMemory();
  assert.equal($('memorySuggestion').hidden, true);
  assert.deepEqual(calls, []);
});

test('a backup cannot include an unsaved edit and its progress and cancellation stay on the original instance', async t => {
  const { window, api, $, calls, events } = view(t);
  const pending = Promise.withResolvers();
  api.backup.start = () => pending.promise;
  api.backup.cancel = id => { calls.push(id); pending.resolve(null); };
  window.script.dirty = true;
  await $('backupStart').onclick();
  assert.deepEqual(calls, ['Unsaved changes']);
  window.script.dirty = false;
  const starting = $('backupStart').onclick();
  window.current = { id: 'two' };
  events['backup:progress']({ id: 'one', total: 500, done: 100 });
  assert.equal($('backupProgress').position, 0.2);
  await $('backupCancel').onclick();
  await starting;
  assert.equal(calls[1], 'one');
  assert.equal($('backupStart').hidden, false);
  assert.equal($('backupStatus').textContent, 'Backup cancelled');
});

test('console reads reports only on request, shows the hint and ignores a late report list', async t => {
  const { window, api, $, calls, tools } = view(t);
  const panel = $('crashPanel'), list = $('crashList');
  api.crashes.list = id => { calls.push(id); return [{ name: 'crash-1.txt', hint: 'Check mods' }]; };
  await tools.loadCrashes();
  assert.deepEqual(calls, []);
  panel.ontoggle = null;
  panel.open = true;
  await tools.loadCrashes();
  assert.match(list.textContent, /Check mods/);
  assert.deepEqual(calls, ['one']);
  const late = Promise.withResolvers();
  api.crashes.list = id => id === 'one' ? late.promise : [];
  const pending = tools.loadCrashes();
  window.current.id = 'two';
  await tools.loadCrashes();
  late.resolve([{ name: 'wrong', hint: 'wrong' }]);
  await pending;
  assert.equal(list.textContent, 'No crash reports for this instance.');
});

test('imports show progress, allow cancellation, and leave the open instance and editor intact', async t => {
  const { window, api, $, calls, events } = view(t);
  const pending = Promise.withResolvers();
  window.script.dirty = true;
  api.importInstance = async kind => { calls.push(kind); return kind === 'restore' ? 'new' : pending.promise; };
  api.getState = async () => ({ instances: [window.current, { id: 'new', name: 'Backup' }] });
  window.renderInstanceList = () => calls.push('updated');
  api.backup.cancel = async id => { assert.equal(id, null); pending.resolve(null); };
  const upload = $('importPack').onclick();
  events['instance:progress']({ done: 2, total: 8 });
  assert.equal($('importStatus').textContent, '25%');
  assert.equal($('restoreBackup').disabled, true);
  await $('importCancel').onclick();
  await upload;
  assert.equal($('importCancel').hidden, true);
  await $('restoreBackup').onclick();
  assert.equal($('importStatus').textContent, 'Backup');
  assert.equal(window.current.id, 'one');
  assert.equal(window.script.dirty, true);
  assert.deepEqual(calls, ['mrpack', 'restore', 'updated', 'Instance created']);
});

test('gallery ignores late previews and requires confirmation for the selected item in the same instance', async t => {
  const { window, api, $, calls } = view(t);
  const first = Promise.withResolvers();
  const shot = { name: 'shot.png', modified: 3 };
  window.T = s => s;
  window.confirmBox = async () => false;
  api.gallery = {
    list: async (id, kind) => kind === 'saves' ? [{ name: 'world', modified: 1 }] : [shot],
    preview: (id, kind) => kind === 'saves' ? first.promise : 'data:image/png;base64,shot',
    trash: async (id, kind, item) => calls.push([id, kind, item.name]),
  };
  window.eval(read('gallery.js'));
  const load = $('galleryWorlds').onclick();
  await Promise.resolve();
  await $('galleryShots').onclick();
  first.resolve('data:image/png;base64,old');
  await load;
  assert.match($('galleryPreview').src, /shot$/);
  await $('galleryTrash').onclick();
  window.confirmBox = async () => { window.current.id = 'two'; return true; };
  await $('galleryTrash').onclick();
  assert.deepEqual(calls, []);
  await window.galleryView.refresh();
  window.confirmBox = async (title, text) => { assert.match(text, /shot\.png/); return true; };
  api.gallery.list = async () => [];
  await $('galleryTrash').onclick();
  assert.deepEqual(calls, [['two', 'screenshots', 'shot.png'], 'Moved to the Recycle Bin']);
  assert.match($('galleryList').textContent, /F2/);
  assert.equal($('gallerySelection').hidden, true);
  await $('galleryWorlds').onclick();
  assert.match($('galleryList').textContent, /singleplayer/);
});

test('all translations match the full key list and the new UI has unique element IDs', t => {
  const { window, $ } = view(t);
  const ids = [...window.document.querySelectorAll('[id]')].map(e => e.id);
  assert.equal(new Set(ids).size, ids.length);
  const warnings = [];
  window.console.warn = text => warnings.push(text);
  Object.defineProperty(window, 'localStorage', { value: { getItem() {}, setItem() {} } });
  window.eval(read('i18n.js'));
  const langs = fs.readdirSync(path.join(__dirname, '../ui/lang')).filter(f => f.endsWith('.js'));
  for (const file of langs) window.eval(read('lang/' + file));
  assert.deepEqual(warnings, []);
  $('galleryList').innerHTML = '<button>Worlds</button>';
  $('galleryHint').innerHTML = '<span class="file-name">Settings</span>';
  $('log').innerHTML = '<div>Settings<button>Explain</button></div>';
  for (const code of ['pl', ...langs.map(f => f.slice(0, -3))]) {
    const i = window.I18N;
    i.setLang(code);
    assert.equal(i.lang, code);
    assert.equal($('galleryList').textContent, 'Worlds');
    assert.equal($('galleryHint').textContent, 'Settings');
    assert.equal($('log').textContent, 'Settings' + i.t('Explain'));
    assert.match(i.t('GLB or OBJ with MTL and PNG, up to 16 MiB'), /16/);
    assert.match(i.t('Model and related files exceed 16 MiB.'), /16/);
    assert.match(i.t('No screenshots yet. Press F2 in game.'), /F2/);
    for (const key of i.KEYS.slice(i.KEYS.indexOf('Max 16 MTL libraries, 128 materials and 16 textures.'))) {
      if (key !== 'Modrinth .mrpack') assert.notEqual(i.t(key), key, code + ' ' + key);
    }
  }
});

test('empty lists offer the appropriate first step and stale library actions cannot target another instance', async t => {
  const { window, api, $, calls } = view(t);
  const source = read('app.js');
  const scripts = source.slice(source.indexOf('let scriptFiles ='), source.indexOf('// ---------------------------------------------------------------- live syntax'));
  const addons = source.slice(source.indexOf('let addonOn ='), source.indexOf('// ---------------------------------------------------------------- docs'));
  window.current.luaSupported = true;
  Object.assign(window, {
    icon: () => window.document.createElement('span'), highlightLua: s => s, refreshScriptTools() {},
    call: async () => calls.push('changed'),
  });
  api.addons = { list: async () => [] };
  api.imports = { list: async () => [] };
  api.listScripts = async () => [];
  window.eval(scripts + '\n' + addons + '\nwindow.loadScripts = loadScripts; window.loadAddons = loadAddons;');
  await window.loadScripts();
  assert.match($('scriptList').textContent, /No scripts yet/);
  assert.equal($('scriptList').querySelector('button').textContent, 'New script');
  await window.loadAddons();
  assert.match($('addonList').textContent, /No addons/);
  assert.match($('importList').textContent, /No libraries/);
  api.imports.list = async () => [{ id: 'library', example: '', installed: true, outdated: true }];
  await window.loadAddons();
  window.current.id = 'two';
  const actions = $('importList').querySelectorAll('button.danger,button.primary-btn');
  assert.equal(actions.length, 2);
  for (const action of actions) await action.onclick();
  assert.deepEqual(calls, []);
  window.current.luaSupported = false;
  window.state.luaVersion = '26.3';
  await window.loadScripts();
  assert.equal($('scriptList').querySelector('button'), null);
  assert.match($('scriptList').textContent, /26\.3/);
});

test('slow addon and library lists, failed toggles and failed clipboard writes keep the current controls usable', async t => {
  const { window: w, $, api, calls } = view(t);
  const source = read('app.js');
  const old = Promise.withResolvers(), delayed = Promise.withResolvers();
  Object.assign(w, { icon: () => w.el('span'), highlightLua: s => s, T: s => s });
  w.current.luaSupported = true;
  const failed = async () => { throw Error('locked'); };
  api.addons = { list: () => old.promise, set: failed };
  api.imports = { list: () => delayed.promise, install: failed };
  api.copy = failed;
  w.eval(source.slice(source.indexOf('async function call('), source.indexOf('/**\n * Modal form')) +
    source.slice(source.indexOf('let addonOn ='), source.indexOf('// ---------------------------------------------------------------- docs')) +
    '\nObject.assign(window, { loadAddons, loadImports, enabled: () => addonOn.test });');
  const earlier = w.loadAddons(), imports = w.loadImports();
  w.current.id = 'two';
  api.addons.list = async () => [];
  api.imports.list = async () => [];
  await w.loadAddons();
  w.current.id = 'one';
  api.addons.list = async () => [{ id: 'test', name: 'Current', enabled: true }];
  api.imports.list = async () => [{ id: 'lib', name: 'Current library', example: '' }];
  await w.loadAddons();
  old.resolve([{ id: 'test', name: 'Previous', enabled: false }]);
  delayed.resolve([]);
  await Promise.all([earlier, imports]);
  assert.equal(w.enabled(), true);
  assert.equal($('addonList').querySelector('h3').textContent, 'Current');
  api.imports.list = failed;
  await w.loadImports();
  assert.equal($('importList').querySelector('h3').textContent, 'Current library');
  for (const b of w.document.querySelectorAll('#addonList button, #importList button')) {
    await b.onclick();
    assert.equal(b.disabled, false);
  }
  assert.deepEqual(calls, ['locked', 'locked', 'locked', 'locked']);
});

test('late appearance and instance saves cannot revert the selection or a newer theme', async t => {
  const { window: w, api, $, calls } = view(t);
  const app = read('app.js'), late = Promise.withResolvers(), theme = Promise.withResolvers();
  let timer;
  Object.assign(w, {
    setTimeout: fn => { timer = fn; }, look: { accent: '#111111' }, applyLook: value => { w.look = value; },
    state: { selected: 'one', theme: '#111111' }, render() { calls.push('render'); },
  });
  api.saveInstance = () => late.promise;
  api.setOption = async (key, value) => {
    if (value === '#222222') return theme.promise;
    return { selected: 'one', [key]: value };
  };
  w.eval(app.slice(app.indexOf('async function call('), app.indexOf('/**\n * Modal form')) +
    app.slice(app.indexOf("$('settingsForm').onsubmit"), app.indexOf("$('deleteInstanceBtn').onclick")) +
    app.slice(app.indexOf('let lookSaveTimer'), app.indexOf('function swatchRow')) +
    '\nwindow.setLook = setLook;');
  const submit = () => $('settingsForm').onsubmit({ target: $('settingsForm'), preventDefault() {} });
  const saving = submit();
  await w.setLook({ accent: '#222222' }, false);
  const older = timer();
  w.current.id = 'two';
  w.state = { selected: 'two', theme: '#111111' };
  await w.setLook({ accent: '#111111', radius: 2 }, false);
  await timer();
  theme.resolve({ selected: 'one', theme: '#222222' });
  late.resolve({ selected: 'one' });
  await Promise.all([older, saving]);
  assert.equal(w.state.selected, 'two');
  assert.equal(w.state.theme, '#111111');
  assert.equal(w.state.look.radius, 2);
  api.saveInstance = async () => { throw Error('read only'); };
  await submit();
  assert.deepEqual(calls, ['read only']);
});

test('a replaced instance list during installation checks never returns a missing selection', async () => {
  const main = read('../main/main.js');
  const config = { instances: [{ id: 'a' }], selected: 'a', accounts: [] };
  const check = Promise.withResolvers();
  const ctx = { config, activeAccount: () => null, games: new Map(), paths: {}, store: {}, busy: false,
    app: { getVersion: () => '1' }, installer: { isInstalled: () => check.promise, luaSupported: () => true } };
  require('node:vm').runInNewContext(main.slice(main.indexOf('async function stateFor()'), main.indexOf('// Window size:')), ctx);
  const reading = ctx.stateFor();
  config.instances = [{ id: 'b' }];
  config.selected = 'b';
  check.resolve(true);
  const state = await reading;
  assert.equal(state.selected, 'b');
  assert.equal(state.instances[0].id, 'b');
});

test('Explain controls on a console error and a crash use the selected entry only on demand', async t => {
  const { window, api, $, calls, tools } = view(t);
  const source = read('console.js');
  window.T = s => s;
  window.luaAI = { explain: async text => calls.push(text) };
  window.eval(source.slice(source.indexOf('const isLua ='), source.indexOf('function redrawLog()')) + '\nwindow.makeLine = makeLine;');
  const line = window.makeLine({ level: 'ERROR', text: 'error' });
  assert.equal(window.makeLine({ level: 'INFO', text: 'ok' }).querySelector('button'), null);
  window.activeTab = 'console';
  $('crashPanel').open = true;
  api.crashes.list = async () => [{ name: 'crash-test.txt', hint: 'hint' }];
  api.crashes.excerpt = async (id, name) => id + '/' + name;
  await tools.loadCrashes();
  assert.deepEqual(calls, []);
  await line.querySelector('button').onclick();
  await [...$('crashList').querySelectorAll('button')].find(b => b.textContent === 'Explain').onclick();
  assert.deepEqual(calls, ['error', 'one/crash-test.txt']);
});

test('a late game status cannot replace a new instance and a lost bridge clears its previous target', async t => {
  const { window, api, $ } = view(t);
  const source = read('app.js');
  const late = Promise.withResolvers();
  let renders = 0;
  Object.assign(window, { renderPlay() {}, render: keep => { assert.equal(keep, true); renders++; },
    updatePrompt() {}, updateEditorButtons() {}, gamesHere: () => [], bridgeUp: true });
  api.getState = () => late.promise;
  window.eval(source.slice(source.indexOf('let gameRefresh'), source.indexOf('async function startGame')) +
    source.slice(source.indexOf('let bridgeRequest'), source.indexOf('setInterval(pollBridge')) +
    '\nwindow.refreshGames = refreshGames; window.pollBridge = pollBridge;');
  const pending = window.refreshGames();
  window.current.id = 'two';
  window.state = { selected: 'two' };
  late.resolve({ selected: 'one', games: [], busy: false });
  await pending;
  assert.equal(window.state.selected, 'two');
  assert.equal(renders, 0);
  api.getState = async () => ({ selected: 'two', games: [], busy: false });
  await window.refreshGames();
  assert.equal(renders, 1);
  $('gameTarget').hidden = false;
  await window.pollBridge();
  assert.equal($('gameTarget').hidden, true);
});

test('deferred block editor shares one load, retries a failed script and loads actual generators in order', async t => {
  const { window } = view(t);
  const loaded = [];
  let failed = false;
  window.luaparse = require('../ui/vendor/luaparse/luaparse');
  for (const file of ['translate/lua2py.js', 'translate/py2lua.js', 'block-tools.js']) window.eval(read(file));
  assert.equal(window.Blockly, undefined);
  assert.equal(typeof window.CodeTranslate.pyToLua, 'function');
  window.document.head.append = tag => {
    const file = tag.getAttribute('src');
    if (!failed && file.includes('blocks_compressed')) {
      failed = true;
      tag.onerror();
    } else {
      window.eval(read(file));
      loaded.push(file);
      tag.onload();
    }
  };
  const first = window.loadBlockTools();
  assert.equal(first, window.loadBlockTools());
  await assert.rejects(first, /load the editor tools/);
  await Promise.all([window.loadBlockTools(), window.loadBlockTools()]);
  assert.equal(loaded.length, 9);
  assert.equal(new Set(loaded).size, 9);
  assert.equal(loaded.at(-1), 'scratch.js');
  assert.equal(typeof window.Blockly.inject, 'function');
  assert.equal(typeof window.lua.luaGenerator.workspaceToCode, 'function');
  assert.equal(typeof window.CodeTranslate.luaToBlocks, 'function');
  assert.ok(window.ScratchCode.isBlockFile('test.block'));
  assert.ok(window.ScratchCode.blocksOf(window.ScratchCode.starterFile('test.block')));
});

function navigation(t) {
  const page = view(t);
  const { window, api } = page;
  api.on = () => {};
  const src = read('app.js');
  const section = (start, end) => {
    const a = src.indexOf(start), b = src.indexOf(end, a);
    assert.ok(a >= 0 && b > a, start);
    return src.slice(a, b);
  };
  Object.assign(window, { T: s => s, state: { accounts: [], account: { name: 'Test' } }, loadScripts() {}, loadInstalledMods() {} });
  window.eval([
    section('function dialog(', 'const fmtGb'),
    section('function switchTab(', 'const canDiscard'),
    read('accounts.js'),
    'const { openAccounts, closeAccounts } = initAccounts();',
    'Object.assign(window, { dialog, openAccounts });',
  ].join('\n'));
  page.key = (key, shiftKey = false) => {
    const e = new window.KeyboardEvent('keydown', { key, shiftKey, bubbles: true, cancelable: true });
    window.document.activeElement.dispatchEvent(e);
    return e.defaultPrevented;
  };
  return page;
}

test('dialog focus wraps both ways and cancellation isolates the next form from late validation', async t => {
  const { window, $, key } = navigation(t);
  const doc = window.document;
  $('newScriptBtn').focus();
  const late = Promise.withResolvers();
  const first = window.dialog({ title: 'Choose', fields: [{ name: 'x', value: 'test' }], validate: () => late.promise });
  const input = $('modalFields').querySelector('input');
  assert.equal(doc.activeElement, input);
  assert.equal(input.getAttribute('aria-labelledby'), 'modalTitle');
  assert.ok(key('Tab', true));
  assert.equal(doc.activeElement, $('modalOk'));
  assert.ok(key('Tab'));
  assert.equal(doc.activeElement, input);
  const pending = $('modalForm').onsubmit({ preventDefault() {} });
  assert.ok(key('Escape'));
  assert.equal(await first, null);
  assert.equal(doc.activeElement, $('newScriptBtn'));
  const second = window.dialog({ title: 'Delete', fields: [] });
  assert.equal(doc.activeElement, $('modalCancel'));
  late.resolve(null);
  await pending;
  assert.equal($('modal').hidden, false);
  assert.equal($('modalTitle').textContent, 'Delete');
  assert.ok(key('Escape'));
  assert.equal(await second, null);
  const field = doc.createElement('textarea');
  const preview = window.dialog({ title: 'Review', fields: [], content: field });
  assert.equal(doc.activeElement, field);
  key('Escape');
  assert.equal(await preview, null);
  $('editAccountBtn').focus();
  const accounts = window.openAccounts();
  assert.equal(doc.activeElement, $('accountsClose'));
  key('Tab');
  assert.equal(doc.activeElement, $('addMsaBtn'));
  key('Escape');
  assert.equal(await accounts, false);
  assert.equal(doc.activeElement, $('editAccountBtn'));
});

test('one tab stop across navigation, Space on list rows and Escape out of the editor', t => {
  const { window, $, key } = navigation(t);
  const doc = window.document;
  const tabs = [...doc.querySelectorAll('[role=tab]')];
  assert.equal(tabs.length, 8);
  for (const tab of tabs) {
    const panel = $(tab.getAttribute('aria-controls'));
    assert.equal(panel.getAttribute('aria-labelledby'), tab.id);
  }
  tabs[0].focus();
  assert.ok(key('ArrowRight'));
  assert.equal(doc.activeElement, $('nav-scripts'));
  assert.equal($('nav-scripts').getAttribute('aria-selected'), 'true');
  assert.equal(tabs.filter(tab => tab.tabIndex === 0).length, 1);
  const li = doc.createElement('li');
  li.tabIndex = 0;
  let actions = 0;
  li.onclick = () => ++actions;
  $('scriptList').append(li);
  li.focus();
  assert.ok(key(' '));
  assert.ok(key('Enter'));
  assert.equal(actions, 2);
  $('codeArea').disabled = false;
  $('codeArea').focus();
  key('Escape');
  assert.equal(doc.activeElement, $('nav-scripts'));
  key('Home');
  assert.equal(doc.activeElement, $('nav-overview'));
});

test('a late script list preserves the focused filename draft and Escape restores the new button', async t => {
  const { window, api, $, key } = navigation(t);
  const source = read('app.js');
  const pending = Promise.withResolvers();
  api.listScripts = () => pending.promise;
  Object.assign(window, { refreshScriptTools() {}, refreshAddonState() {}, fileIcon: () => window.el('span') });
  window.eval([
    source.slice(source.indexOf('let scriptFiles ='), source.indexOf('// ---------------------------------------------------------------- live syntax')),
    source.slice(source.indexOf("$('newScriptBtn').onclick = () =>"), source.indexOf('// ---- PyCode and ScratchCode')),
    'window.loadScripts = loadScripts;',
  ].join('\n'));
  const loading = window.loadScripts();
  $('newScriptBtn').onclick();
  const field = $('scriptList').querySelector('input');
  field.value = 'new name';
  pending.resolve([{ name: 'hello.lua' }]);
  await loading;
  assert.equal(window.document.activeElement, field);
  assert.equal(field.value, 'new name');
  assert.match($('scriptList').textContent, /hello\.lua/);
  key('Escape');
  assert.equal(window.document.activeElement, $('newScriptBtn'));
  assert.equal($('scriptList').querySelector('input'), null);
});

test('accessible names in all languages and wrapping rules for the longest labels', t => {
  const { window, $ } = navigation(t);
  Object.defineProperty(window, 'localStorage', { value: { getItem() {}, setItem() {} } });
  window.eval(read('i18n.js'));
  for (const file of fs.readdirSync(path.join(__dirname, '../ui/lang'))) window.eval(read('lang/' + file));
  const { document, I18N } = window;
  const controls = [...document.querySelectorAll('button, input, textarea, select')].filter(e => !e.closest('#tab-docs'));
  const widths = [];
  for (const code of Object.keys(I18N.LANGS)) {
    I18N.setLang(code);
    for (const el of controls) {
      const by = el.getAttribute('aria-labelledby');
      const name = el.getAttribute('aria-label') || (by && $(by)?.textContent) ||
        (el.matches('button') ? el.textContent : el.closest('label')?.textContent);
      assert.ok(name?.trim(), code + ' ' + el.outerHTML.slice(0, 100));
    }
    assert.equal($('aiFixError').textContent, I18N.t('Fix last error'));
    assert.equal($('openHello').textContent, I18N.t('Open example hello.lua'));
    if (code !== 'en') assert.notEqual($('openHello').textContent, 'Open example hello.lua');
    assert.equal($('aiDelete').getAttribute('aria-label'), I18N.t('Delete chat'));
    assert.equal($('codeArea').title, I18N.t('Press Esc to leave the editor.'));
    widths.push($('aiFixError').textContent.length);
  }
  assert.equal(widths.length, 11);
  assert.ok(Math.max(...widths) > 'Fix last error'.length);
  // jsdom does not calculate layout. Check overflow policies independently.
  const css = read('styles.css');
  assert.match(css, /\.tabs \{ overflow-x: auto/);
  assert.match(css, /:is\(\.ghost-btn, \.primary-btn, \.subtab\) \{\s*white-space: normal; height: auto;[^}]*overflow-wrap: anywhere/);
  assert.match(css, /@media \(max-height: 700px\)/);
  assert.match(css, /\.subtabs,[^}]*flex-wrap: wrap/);
  // One line with an ellipsis. The whole address and model are in its tooltip.
  assert.match(read('ai.css'), /#aiDestination \{[^}]*text-overflow: ellipsis/);
});

test('button gradients meet 4.5:1 on both ends across theme presets and custom colours', t => {
  const { window } = view(t);
  const src = read('app.js');
  window.eval(src.slice(src.indexOf('const THEMES ='), src.indexOf('let look =')) +
    '\nObject.assign(window, { THEMES, TONES, accentColors, luminance });');
  const ratio = (x, y) => (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
  const colors = [...window.THEMES.map(([, c]) => c), '#000000', '#ffffff', '#080726', '#777777', '#757575', '#0000ff'];
  const muted = read('styles.css').match(/--muted: (#[\da-f]+);/)[1];
  for (const color of colors) {
    const { ink, text, light, shade } = window.accentColors(color);
    for (const fill of [color, light, shade]) {
      assert.ok(ratio(window.luminance(ink), window.luminance(fill)) >= 4.5, color + ' ' + fill);
    }
    for (const [, tone] of Object.values(window.TONES)) {
      if (!tone) continue;
      for (const bg of tone.slice(0, 5)) {
        for (const fg of [text, muted]) assert.ok(ratio(window.luminance(fg), window.luminance(bg)) >= 4.5, fg + ' ' + bg);
      }
    }
  }
});

test('first launch asks for an account, failed downloads give a persistent retry pinned to that instance and account', async t => {
  const { window, api, $, calls } = view(t);
  const src = read('app.js');
  const account = { id: 'alice', name: 'Alice' };
  const blank = { name: '' };
  window.state = { selected: 'one', account: blank, accounts: [], games: [], busy: false };
  window.openAccounts = async () => { calls.push('accounts'); return true; };
  api.getState = async () => ({ ...window.state, busy: false });
  let fail = true;
  api.play = async (id, player) => {
    calls.push([id, player]);
    if (fail) throw new Error('Disk full. Free up space and try again.');
  };
  window.T = text => text;
  window.render = () => window.renderPlay();
  window.eval([
    src.slice(src.indexOf('const launchFailures'), src.indexOf('function fillSettings()')),
    src.slice(src.indexOf('let gameRefresh'), src.indexOf("api.on('progress'")),
    'window.renderPlay = renderPlay;',
  ].join('\n'));
  window.renderPlay();
  assert.equal($('firstAccount').hidden, false);
  assert.equal($('playLabel').textContent, 'Add account');
  await $('playBtn').onclick();
  assert.deepEqual(calls, ['accounts']);
  assert.doesNotMatch(src, /setTimeout\(editAccount/);
  Object.assign(window.state, { account, accounts: [account] });
  window.renderPlay();
  assert.equal($('firstAccount').hidden, true);
  assert.equal($('firstInstall').hidden, false);
  await $('playBtn').onclick();
  assert.equal($('launchFailure').hidden, false);
  assert.match($('failureText').textContent, /Free up space/);
  assert.equal($('launchRetry').disabled, false);
  window.current.id = 'two';
  window.renderPlay();
  assert.equal($('launchFailure').hidden, true);
  await $('launchRetry').onclick();
  assert.equal(calls.length, 2);
  window.current.id = 'one';
  window.state.games = [{ accountId: account.id, instanceId: 'other', name: 'Alice' }];
  window.icon = () => window.el('span');
  window.state.instances = [];
  window.renderPlay();
  assert.equal($('launchRetry').disabled, true);
  await $('launchRetry').onclick();
  assert.equal(calls.length, 2);
  window.state.games = [];
  fail = false;
  window.renderPlay();
  await $('launchRetry').onclick();
  assert.deepEqual(calls, ['accounts', ['one', 'alice'], ['one', 'alice']]);
  assert.equal($('launchFailure').hidden, true);
  window.current.installed = true;
  window.renderPlay();
  assert.equal($('firstLaunch').hidden, true);
});

test('contrast covers every panel, tinted tones, errors and syntax, and changing a theme retains the selected control', t => {
  const { window, $ } = view(t);
  const src = read('app.js'), css = read('styles.css');
  const palette = src.slice(src.indexOf('const THEMES ='), src.indexOf('let look ='));
  const render = src.slice(src.indexOf('function patternCss('), src.indexOf('function applyLook(')) +
    src.slice(src.indexOf('function swatchRow('), src.indexOf('// ---------------------------------------------------------------- launcher updates'));
  window.I18N = { LANGS: { en: 'English' }, lang: 'en' };
  window.eval(palette + '\nlet look = { ...LOOK_DEFAULT }; function setLook(change) { Object.assign(look, change); renderThemeSettings(); }\n' +
    render + '\nObject.assign(window, { THEMES, TONES, mix, luminance, accentColors, renderThemeSettings });');
  const colors = [...css.matchAll(/--(?:text|muted|faint|warn|danger): (#[a-f0-9]{6});|\.tk-[a-z]+ \{ color: (#[a-f0-9]{6});/g)].map(m => m[1] || m[2]);
  assert.ok(colors.length >= 11);
  for (const hex of [...window.THEMES.map(t => t[1]), '#000000', '#ffffff', '#210030', '#777777']) {
    const { text } = window.accentColors(hex);
    for (const [, tone] of Object.values(window.TONES)) {
      const t = tone || window.TONES.midnight[1].map((c, i) => window.mix(c, hex, i < 2 ? .05 : i < 5 ? .07 : .1));
      for (const bg of [...t.slice(0, 5), t[8], t[9]]) {
        for (const fg of [...colors, text]) {
          assert.ok((window.luminance(fg) + .05) / (window.luminance(bg) + .05) >= 4.5, fg + ' on ' + bg);
        }
      }
    }
  }
  window.renderThemeSettings();
  for (const group of ['themeSwatches', 'secondSwatches', 'toneTiles', 'patternTiles']) {
    const button = $(group).querySelectorAll('button')[1];
    button.focus();
    button.click();
    const selected = $(group).querySelectorAll('button')[1];
    assert.equal(window.document.activeElement, selected);
    assert.equal(selected.getAttribute('aria-pressed'), 'true');
  }
  for (const b of window.document.querySelectorAll('button')) {
    if (!b.closest('#tab-docs') && !b.textContent.trim()) assert.ok(b.getAttribute('aria-label')?.trim(), b.outerHTML.slice(0, 80));
  }
  assert.match(css, /@media \(forced-colors: active\)/);
});

test('small windows keep both regions visible in document order and expose download progress', t => {
  const { window: w, $ } = navigation(t);
  const app = read('app.js');
  Object.assign(w, { innerWidth: 800, innerHeight: 600 });
  w.document.body.style.zoom = '2';
  w.eval(app.slice(app.indexOf('function fitWindow()'), app.indexOf('function applyBodyLook')) + '\nfitWindow();');
  assert.ok(w.document.body.classList.contains('stacked-window'));
  assert.equal(w.document.body.style.getPropertyValue('--client-height'), '300px');
  assert.equal($('instanceSidebar').hidden, false);
  assert.equal(w.document.querySelector('main').hidden, false);
  Object.assign(w, { innerWidth: 1920, innerHeight: 1200 });
  w.dispatchEvent(new w.Event('resize'));
  assert.ok(!w.document.body.classList.contains('compact-window'));
  w.eval(app.slice(app.indexOf('const STAGE_WEIGHT'), app.indexOf("api.on('progress'")) + '\nwindow.progress = setProgress;');
  w.progress('Loading', 1, 2, 'assets');
  assert.equal($('progress').getAttribute('role'), 'progressbar');
  assert.equal($('progress').getAttribute('aria-valuenow'), '48');
  w.progress('Starting', 0, 0, 'meta');
  assert.ok(!$('progress').hasAttribute('aria-valuenow'));
  const css = read('styles.css');
  assert.match(css, /\.stacked-window \.scripts \{ flex-direction: column/);
  assert.match(css, /forced-colors: active[\s\S]*outline: 3px solid Highlight/);
  assert.match(app, /'scale', 80, 200/);
});

test('arrows and End move among scripts and instances without immediately opening them', t => {
  const { window, $, key } = navigation(t);
  for (const id of ['scriptList', 'instanceList']) {
    const list = $(id);
    list.replaceChildren();
    for (let i = 0; i < 4; i++) {
      const li = window.document.createElement('li');
      li.tabIndex = 0;
      li.onclick = () => assert.fail('Navigation must not open another script or instance');
      list.append(li);
    }
    list.firstChild.focus();
    key('End');
    assert.equal(window.document.activeElement, list.lastChild);
    key('ArrowUp');
    assert.equal(window.document.activeElement, list.children[2]);
    key('Home');
    assert.equal(window.document.activeElement, list.firstChild);
  }
});

test('from an empty account list to hello.lua on a detached launcher with stubbed IPC', async t => {
  const { window: w } = new JSDOM(read('index.html'), { url: 'https://test.invalid/', runScripts: 'outside-only' });
  t.after(() => w.close());
  const $ = id => w.document.getElementById(id);
  const instance = { id: 'one', name: 'Test', mcVersion: '26.3', loader: 'fabric', memoryMb: 4096,
    luaSupported: true, installed: false, width: 1280, height: 720 };
  const state = { selected: 'one', instances: [instance], account: { name: '' }, accounts: [], games: [],
    storageWarning: 'Some settings, accounts or instances could not be read. The original is backed up. Review the list, then click Continue to save what was recovered.',
    storageAction: 'continue',
    theme: '#3ddc84', luaVersion: '26.3', version: 'test', busy: false };
  const source = fs.readFileSync(path.join(__dirname, '../resources/scripts/hello.lua'), 'utf8');
  const calls = [], timers = {};
  let available = false, files = [{ name: 'hello.lua' }];
  const tick = () => new Promise(resolve => setImmediate(resolve));
  w.setInterval = (fn, delay) => { timers[delay] = fn; };
  w.requestIdleCallback = () => {};
  w.ResizeObserver = class { observe() {} };
  w.createDocsView = () => () => {};
  w.requestAnimationFrame = fn => setImmediate(fn);
  w.HTMLCanvasElement.prototype.getContext = () => ({ measureText: () => ({ width: 390 }), clearRect() {}, fillRect() {} });
  w.luancher = {
    on(event, handler) { if (event === 'storage:warning') w.notice = handler; }, getState: async () => structuredClone(state),
    storageFolder: async scope => calls.push(['folder', scope]),
    recover: async (scope, action) => {
      calls.push([action, scope]);
      state.storageWarning = '';
      state.storageAction = '';
      return structuredClone(state);
    },
    setAccount: async name => {
      state.account = { id: 'player', name, type: 'offline', playing: [], active: true };
      state.accounts = [state.account];
      return structuredClone(state);
    },
    play: async (id, player) => {
      calls.push(['play', id, player]);
      instance.installed = true;
      state.games.push({ accountId: player, instanceId: id, name: state.account.name, pid: 7 });
    },
    listScripts: async () => files,
    readScript: async (id, name) => { calls.push(['read', id, name]); return source; },
    writeScript: async (id, name, bytes) => { assert.equal(bytes, source); calls.push(['save', id, name]); },
    mods: { list: async () => [] }, addons: { list: async () => [] },
    bridge: { available: async () => available, list: async () => [{ pid: 7 }], debugBreakpoints: async () => {},
      run: async (id, name) => { calls.push(['run', id, name]); return { ok: true }; },
      reset: async (id, _pid, name) => calls.push(['reset', id, name]) },
  };
  w.luaparse = require('../ui/vendor/luaparse/luaparse');
  w.localStorage.setItem('luancher.look', '{"accent":["#012345"],"tone":{"toString":1},"scale":0}');
  w.eval(['i18n.js', 'lua-editor.js', 'accounts.js', 'console.js', 'mods.js', 'app.js', 'script-debug.js'].map(read).join('\n'));
  await tick();
  assert.equal(w.document.body.style.zoom, '1');
  assert.equal($('playLabel').textContent, 'Add account', $('toast').textContent);
  assert.equal($('storageWarning').hidden, false);
  assert.ok($('storageWarning').textContent.includes(state.storageWarning));
  w.I18N.setLang('pl');
  assert.equal($('accountName').textContent, 'Dodaj konto');
  assert.equal($('playLabel').textContent, 'Dodaj konto');
  const actions = () => [...$('storageWarning').querySelectorAll('button')];
  assert.deepEqual(actions().map(b => b.textContent), ['Otwórz folder', 'Wczytaj ponownie', 'Kontynuuj z tym, co się udało odczytać']);
  await actions()[0].onclick();
  await actions()[2].onclick();
  assert.ok($('storageWarning').hidden);
  assert.deepEqual(calls.splice(0), [['folder','config'], ['continue','config']]);
  w.notice({ message: 'Changed', action: 'reload' });
  await actions()[1].onclick();
  assert.deepEqual(calls.splice(0), [['reload','config']]);
  w.I18N.setLang('en');
  const add = $('playBtn').onclick();
  assert.equal($('accountsModal').hidden, false);
  const offline = $('addOfflineBtn').onclick();
  $('modalFields').querySelector('input').value = 'TestUser';
  await $('modalForm').onsubmit({ preventDefault() {} });
  await offline;
  assert.equal($('accountsModal').hidden, true);
  await add;
  assert.ok($('accountName').hasAttribute('data-verbatim'));
  assert.equal($('playLabel').textContent, 'INSTALL & PLAY');
  assert.deepEqual(calls, []);
  await $('playBtn').onclick();
  assert.equal($('openHello').hidden, false);
  await $('openHello').onclick();
  assert.equal($('tab-scripts').classList.contains('active'), true);
  assert.equal($('codeArea').value, source.replaceAll('\r\n', '\n'));
  assert.ok($('runScriptBtn').disabled);
  assert.match($('helloHint').textContent, /connect/i);
  available = true;
  await timers[1500]();
  assert.equal($('runScriptBtn').disabled, false);
  assert.match($('helloHint').textContent, /F5/);
  assert.deepEqual(calls, [['play', 'one', 'player'], ['read', 'one', 'hello.lua']]);
  await $('runScriptBtn').onclick();
  assert.deepEqual(calls.slice(-2), [['save', 'one', 'hello.lua'], ['run', 'one', 'hello.lua']]);
  await $('resetGameBtn').onclick();
  assert.deepEqual(calls.at(-1), ['reset', 'one', 'hello.lua'], 'Clear stops the open script only');
  const press = (from, key) => from.dispatchEvent(new w.KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
  const before = calls.length;
  press($('codeArea'), 'End');
  assert.equal(calls.length, before, 'End in the editor moves the caret');
  press(w.document.body, 'End');
  await tick();
  assert.deepEqual(calls.at(-1), ['reset', 'one', undefined], 'End stops every script');
  files = [];
  $('nav-overview').click();
  await tick();
  assert.ok($('openHello').hidden);
  assert.equal($('editorName').textContent, 'Choose a script');
});

test('the first Microsoft account returns to Play only on success and never starts a game', async t => {
  const { window: w, $, api, calls } = navigation(t);
  w.state.account = { name: '' };
  w.render = () => {};
  w.icon = () => w.el('span');
  api.loginMicrosoft = async () => { throw new Error('offline'); };
  api.play = () => assert.fail('Unexpected automatic start');
  const opening = w.openAccounts();
  await $('addMsaBtn').onclick();
  assert.ok(calls.includes('offline'));
  assert.equal($('accountsModal').hidden, false);
  assert.equal($('addMsaBtn').disabled, false);
  const account = { id: 'alice', name: 'Alice', type: 'msa', playing: [], active: true };
  api.loginMicrosoft = async () => ({ account, accounts: [account] });
  await $('addMsaBtn').onclick();
  assert.equal($('accountsModal').hidden, true);
  assert.equal(await opening, true);
});

test('all locales cover progress, editor and wrapped labels while names and code stay verbatim', t => {
  const { window: w, $ } = view(t);
  Object.defineProperty(w, 'localStorage', { get() { throw new Error('blocked'); } });
  w.eval(read('i18n.js'));
  for (const f of fs.readdirSync(path.join(__dirname, '../ui/lang'))) w.eval(read('lang/' + f));
  const i = w.I18N, d = w.document;
  $('accountName').dataset.verbatim = '';
  $('accountName').textContent = 'Ready';
  $('instanceName').textContent = 'Settings';
  $('progressLabel').textContent = 'Checking the version';
  $('syntaxStatus').textContent = '✓ No syntax errors';
  const swatch = d.createElement('button');
  swatch.title = 'Green accent';
  $('themeSwatches').append(swatch);
  const css = read('styles.css');
  let longest = 0;
  for (const lang of Object.keys(i.LANGS)) {
    i.setLang(lang);
    for (const key of i.KEYS) assert.ok(i.t(key).trim(), lang + ' ' + key);
    assert.equal($('accountName').textContent, 'Ready');
    assert.equal($('instanceName').textContent, 'Settings');
    assert.equal($('progressLabel').textContent, i.t('Checking the version'));
    assert.equal($('syntaxStatus').textContent, i.t('✓ No syntax errors'));
    assert.equal(swatch.title, i.t('Green accent'));
    if (lang !== 'en') assert.doesNotMatch($('luaNotice').textContent, /This instance plays normally/);
    if (lang === 'pl') assert.match($('luaNotice').textContent, /Do skryptów utwórz instancję/);
    for (const b of d.querySelectorAll('button:not(#tab-docs *)')) {
      const length = b.textContent.trim().length;
      longest = Math.max(longest, length);
      if (length >= 23) assert.ok(b.matches('.new-instance,.primary-btn,.ghost-btn,.subtab,.play-btn,.tab,.ai-chip'), lang + ' ' + b.outerHTML);
    }
  }
  assert.ok(longest > 30);
  assert.match(css, /\.play-btn #playLabel, \.new-instance > span, \.account-row \.tag \{[^}]*overflow-wrap: anywhere/);
  assert.match(css, /:is\(\.ghost-btn, \.primary-btn, \.subtab\) \{[^}]*white-space: normal/);
});
