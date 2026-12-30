'use strict';
// node main/scale.test.js --scale runs the detached DOM benchmark.
// Times include JS/DOM work, not Chromium layout, painting or disk IPC.
const assert = require('node:assert/strict');
const { test } = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const { JSDOM } = require('jsdom');
const read = f => fs.readFileSync(path.join(__dirname, '../ui', f), 'utf8');
const app = read('app.js');
function section(start, end, source = app) {
  const pos = source.indexOf(start), last = source.indexOf(end, pos);
  assert.ok(pos >= 0 && last > pos);
  return source.slice(pos, last);
}
function page(t) {
  const { window: w } = new JSDOM(read('index.html'), { runScripts: 'outside-only' });
  t.after(() => w.close());
  const $ = id => w.document.getElementById(id);
  const el = (tag, cls, text) => {
    const node = w.document.createElement(tag);
    if (cls) node.className = cls;
    if (text != null) node.textContent = text;
    return node;
  };
  const frames = [];
  const flush = () => { while (frames.length) frames.shift()(); };
  const api = { on() {}, docs: { api: async () => require('../resources/docs/api.json') } };
  Object.assign(w, { $, el, api, script: {}, current: { id: 'one', loader: 'fabric', luaSupported: true },
    activeTab: 'console', MAX_LOG: Number(/const MAX_LOG = (\d+)/.exec(app)[1]), logLines: [], editor: {}, icon: () => el('span'), fileIcon: () => el('span'),
    requestAnimationFrame: fn => frames.push(fn), T: x => x, toast() {}, refreshScriptTools() {}, refreshAddonState() {},
    modSub: 'installed', modState: { busy: new Set() }, updateInstance: '', modUpdates: new Map(), modNotice() {}, errText: e => e.message,
    luaparse: require('../ui/vendor/luaparse/luaparse') });
  w.eval(section('const LEVELS =', 'const history = []', read('console.js')) +
    section('let scriptFiles =', '// ---------------------------------------------------------------- live syntax') +
    section('async function loadInstalledMods()', 'let modHits =', read('mods.js')) +
    '\nObject.assign(window, { pushLog, redrawLog, loadScripts, loadInstalledMods });');
  w.eval(read('lua-editor.js'));
  w.eval(read('ai-check.js') + '\n' + read('ai-view.js'));
  return { w, $, api, flush };
}
const makeEditor = (w, $) => new w.LuaEditor({
  textarea: $('codeArea'), highlight: $('highlight'), gutter: $('gutter'), popup: $('completions'),
});
async function measure(label, action) {
  const start = performance.now();
  await action();
  console.log(label, (performance.now() - start).toFixed(1), 'ms');
}
if (process.argv.includes('--scale')) test('large launcher data', async t => {
  const { w, $, api, flush } = page(t);
  const scroll = (node, steps = 30) => {
    for (let i = 0; i < steps; i++) {
      node.scrollTop = i * 20;
      node.dispatchEvent(new w.Event('scroll'));
      flush();
    }
  };
  api.mods = { list: async () => Array.from({ length: 300 }, (_, i) =>
    ({ projectId: 'mod' + i, title: 'Mod ' + i, file: 'file-' + i + '.jar', enabled: true })) };
  api.listScripts = async () => Array.from({ length: 200 }, (_, i) => ({ name: 'file-' + i + '.lua' }));
  w.activeTab = 'overview';
  await measure('overview', async () => { await w.loadScripts(); await w.loadInstalledMods(); });
  assert.equal($('scriptList').childElementCount + $('modInstalled').childElementCount, 0);
  w.activeTab = 'mods';
  await measure('modsFirst', w.loadInstalledMods);
  await measure('modsRemaining', flush);
  assert.equal($('modInstalled').childElementCount, 300);
  w.activeTab = 'scripts';
  await measure('scripts200', w.loadScripts);
  await measure('reopenLists', async () => { await w.loadScripts(); await w.loadInstalledMods(); });
  await measure('scrollLists', () => { scroll($('scriptList')); scroll($('modInstalled')); });
  const turns = Array.from({ length: 400 }, (_, i) => i % 2 ?
    { role: 'assistant', content: 'Example\n\x60\x60\x60lua\nprint(' + i + ')\n\x60\x60\x60' } : { role: 'user', content: 'Request ' + i });
  const cfg = { provider: 'openai', model: 'test', id: 'fixture', base: 'https://test.invalid' };
  api.ai = { history: async () => ({ cfg, chats: [{ id: 'x', turns }], systemTokens: 80000 }) };
  await measure('chat400', async () => { await w.luaAI.load(); await Promise.resolve(); });
  await measure('typeChat', () => { $('aiPrompt').value = 'a'; $('aiPrompt').oninput(); });
  await measure('scrollChat', () => scroll($('aiMessages')));
  const editor = makeEditor(w, $);
  const script = Array.from({ length: 10000 }, (_, i) => 'x = ' + i + ' -- example').join('\n');
  await measure('open10k', () => { editor.value = script; editor.setBreakpoints([]); flush(); });
  await measure('type10k', () => {
    $('codeArea').value += 'a';
    $('codeArea').dispatchEvent(new w.Event('input'));
    flush();
  });
  await measure('scroll10k', () => scroll($('codeArea')));
  editor.value = '';
  w.activeTab = 'console';
  await measure('log100k', () => {
    for (let i = 0; i < 100000; i++) {
      w.pushLog({ level: 'INFO', text: 'sample #' + i, instanceId: 'one' });
      if (i % 500 === 499) flush();
    }
  });
  await measure('filterLog', () => { $('logSearch').value = '#999'; w.redrawLog(); });
  await measure('scrollLog', () => scroll($('log')));
  assert.ok($('log').textContent.includes('#99999'));
});

test('long Lua files keep multiline syntax, breakpoints and the full editable source across scrolls', t => {
  const { w, $ } = page(t);
  const editor = makeEditor(w, $), area = $('codeArea'), hl = $('highlight');
  const source = '--[=[\n' + '<safe>\n'.repeat(9998) + ']=] print(1)';
  editor.value = source;
  editor.setBreakpoints([4501]);
  area.scrollTop = 4500 * 20;
  area.scrollLeft = 13;
  editor.syncScroll();
  assert.ok(hl.querySelector('.tk-com').textContent.includes('<safe>'));
  assert.ok(hl.textContent.length < 2000);
  assert.equal(hl.querySelector('safe'), null);
  assert.match(hl.firstChild.style.transform, /-13px/);
  assert.equal($('gutter').querySelector('.gutter-bp').textContent, '4501');
  area.value += ' -- end';
  area.dispatchEvent(new w.Event('input'));
  editor.setPausedLine(10000);
  assert.match(hl.textContent, /print\(1\) -- end/);
  assert.equal(editor.value, source + ' -- end');
  editor.lang = 'python';
  editor.value = '# test';
  assert.equal(hl.querySelector('.tk-com').textContent, '# test');
  assert.equal(area.scrollTop, 0);
});

test('console retains 100k lines for search and copy, pages older results and clears all filters safely', async t => {
  const { w, $, api, flush } = page(t);
  const log = $('log');
  for (let i = 0; i < 100000; i++) w.pushLog({ level: i === 100 ? 'ERROR' : 'INFO', text: 'line-' + i });
  flush();
  assert.equal(w.logLines.length, 100000);
  assert.equal(log.firstChild.textContent, 'Load more');
  assert.doesNotMatch(log.textContent, /line-99600/);
  log.firstChild.onclick();
  assert.match(log.textContent, /line-99600/);
  let copy;
  api.copy = s => { copy = s; };
  await $('copyLogBtn').onclick();
  assert.equal(copy.split('\n').length, 100000);
  $('logSearch').value = 'line-100';
  w.redrawLog();
  assert.ok(log.querySelector('.l-ERROR button'));
  await $('copyLogBtn').onclick();
  assert.ok(copy.startsWith('line-100\n'));
  w.activeTab = 'scripts';
  w.pushLog('line-100000');
  w.activeTab = 'console';
  w.redrawLog();
  assert.match(log.textContent, /line-100000/);
  assert.ok(w.logLines.length <= 100000);
  $('clearLogBtn').onclick();
  assert.equal(w.logLines.length, 0);
  assert.equal(log.querySelector('button'), null);
});

test('unchanged lists keep their nodes, a changed mod or selected script refreshes them', async t => {
  const { w, $, api } = page(t);
  let enabled = true;
  api.mods = { list: async () => [{ title: 'M', file: 'm.jar', enabled }] };
  api.listScripts = async () => [{ name: 'one.lua' }];
  const refresh = async () => { await w.loadScripts(); await w.loadInstalledMods(); };
  await refresh();
  const script = $('scriptList').firstChild, mod = $('modInstalled').firstChild;
  await refresh();
  assert.equal($('scriptList').firstChild, script);
  assert.equal($('modInstalled').firstChild, mod);
  enabled = false;
  w.script.name = 'one.lua';
  await refresh();
  assert.equal($('scriptList').firstChild.getAttribute('aria-current'), 'true');
  assert.equal($('modInstalled').querySelector('input').checked, false);
});

function scriptLister(fsp) {
  const main = read('../main/main.js');
  const { runPool, explain } = require('./net');
  const ctx = { fsp, path, runPool, explain };
  require('node:vm').runInNewContext(main.slice(main.indexOf('async function listLua('), main.indexOf("ipcMain.handle('scripts:list'")), ctx);
  return ctx.listLua;
}

if (process.argv.includes('--scale')) test('main process lists on disk without Electron', async t => {
  const root = fs.mkdtempSync(path.resolve('.luancher-scale-'));
  t.after(() => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-scale-\w+$/);
    fs.rmSync(root, { force: true, recursive: true });
  });
  const dir = path.join(root, 'scripts'), mods = path.join(root, 'mods');
  fs.mkdirSync(dir);
  fs.mkdirSync(mods);
  for (let i = 0; i < 300; i++) {
    fs.writeFileSync(path.join(mods, 'mod-' + i + '.jar'), 'fixture');
    if (i < 200) fs.writeFileSync(path.join(dir, 'script-' + i + '.lua'), 'print(' + i + ')');
  }
  const listLua = scriptLister(fs.promises);
  const modrinth = require('./modrinth');
  await measure('nodeMods300', async () => assert.equal((await modrinth.list(mods)).length, 300));
  await measure('nodeScripts200', async () => assert.equal((await listLua(dir)).length, 200));
});

test('a late mod list cannot roll back a newer result for the same instance', async t => {
  const { w, $, api } = page(t);
  const old = Promise.withResolvers();
  api.mods = { list: () => old.promise };
  const first = w.loadInstalledMods();
  api.mods.list = async () => [{ title: 'New', file: 'new.jar', enabled: false }];
  await w.loadInstalledMods();
  old.resolve([{ title: 'Old', file: 'old.jar', enabled: true }]);
  await first;
  assert.match($('modInstalled').textContent, /new\.jar/);
  assert.doesNotMatch($('modInstalled').textContent, /old\.jar/);
  assert.equal($('modInstalled').querySelector('input').checked, false);
});

test('listing scripts skips vanished and non-file entries, preserves nested metadata and reports access errors', async () => {
  const file = (name, dir = false) => ({ name, isDirectory: () => dir, isFile: () => !dir });
  const fsp = {
    readdir: async dir => dir === 'root' ? [file('nested', true), file('gone.lua'), file('link.py'), file('.hidden.lua')] : [file('file.mblock')],
    lstat: async name => {
      if (name.endsWith('gone.lua')) throw Object.assign(Error(), { code: 'ENOENT' });
      return { isDirectory: () => !/\.(?:lua|py|mblock)$/.test(name), isFile: () => !name.endsWith('link.py'), size: 11, mtimeMs: 42 };
    },
  };
  const listLua = scriptLister(fsp);
  assert.deepEqual(JSON.parse(JSON.stringify(await listLua('root'))), [{ name: 'nested/file.mblock', size: 11, modified: 42 }]);
  let skipped = 0;
  const stat = fsp.lstat;
  fsp.lstat = async name => {
    if (name.endsWith('link.py')) throw Object.assign(Error(), { code: 'EACCES' });
    return stat(name);
  };
  assert.equal((await listLua('root', '', () => skipped++))[0].name, 'nested/file.mblock');
  assert.equal(skipped, 1);
  fsp.lstat = async name => name === 'root' ? { isDirectory: () => false } : stat(name);
  assert.equal((await listLua('root', '', () => skipped++)).length, 0);
  assert.equal(skipped, 2);
  fsp.lstat = async name => name.endsWith('link.py') ? { isFile: () => true, nlink: 2 } : stat(name);
  assert.equal((await listLua('root', '', () => skipped++)).length, 1);
  assert.equal(skipped, 3);
  fsp.readdir = async () => { throw Object.assign(Error(), { code: 'EACCES' }); };
  await assert.rejects(listLua('root'), /permissions/);
});

test('switching instances clears old actions before either new list arrives', async t => {
  const { w, $, api } = page(t);
  api.mods = { list: async () => [{ title: 'Old', file: 'old.jar', enabled: true }] };
  api.listScripts = async () => [{ name: 'old.lua' }];
  await w.loadScripts();
  await w.loadInstalledMods();
  assert.ok($('scriptList').childElementCount && $('modInstalled').childElementCount);
  w.current.id = 'two';
  api.mods.list = api.listScripts = async () => [];
  const lists = [w.loadScripts(), w.loadInstalledMods()];
  assert.equal($('scriptList').childElementCount + $('modInstalled').childElementCount, 0);
  await Promise.all(lists);
  assert.match($('scriptList').textContent, /No scripts/);
  assert.match($('modInstalled').textContent, /No mods/);
});

test('scrolling up pauses live output until returning to the bottom, including after retention pruning', t => {
  const { w, $, flush } = page(t);
  const log = $('log');
  w.MAX_LOG = 400;
  for (let i = 0; i < 400; i++) w.pushLog('line-' + i);
  flush();
  Object.defineProperties(log, { scrollHeight: { value: 1000 }, clientHeight: { value: 200 } });
  log.scrollTop = 100;
  w.pushLog('line-400');
  flush();
  assert.doesNotMatch(log.textContent, /line-400/);
  log.firstChild.onclick();
  assert.match(log.textContent, /line-40\n/);
  assert.doesNotMatch(log.textContent, /line-39\n/);
  log.scrollTop = 800;
  log.onscroll();
  assert.match(log.textContent, /line-400/);
});

test('long mod lists show the first rows promptly and cancel pending rows on an instance switch', async t => {
  const { w, $, api, flush } = page(t);
  w.activeTab = 'mods';
  api.mods = { list: async () => Array.from({ length: 300 }, (_, i) =>
    ({ file: i + '.jar', title: 'old-' + i, enabled: true })) };
  await w.loadInstalledMods();
  const list = $('modInstalled');
  assert.ok(list.childElementCount > 10 && list.childElementCount < 300);
  flush();
  assert.equal(list.querySelectorAll('input[aria-label]').length, 300);
  assert.equal(list.querySelectorAll('button[aria-label]').length, 300);
  assert.match(list.textContent, /old-299/);
  const last = list.lastElementChild.querySelector('input');
  last.focus();
  assert.equal(w.document.activeElement, last);
  assert.equal(last.tabIndex, 0);
  assert.match(read('styles.css'), /#modInstalled .mod-row:not\(:focus-within\).*content-visibility: auto/);
  list.scrollTop = 5000;
  w.modState.busy.add('mod');
  await w.loadInstalledMods();
  assert.equal(list.childElementCount, 300);
  assert.equal(list.scrollTop, 5000);
  list.scrollTop = 0;
  w.modState.busy.clear();
  await w.loadInstalledMods();
  w.current.id = 'two';
  api.mods.list = async () => [{ file: 'new.jar', title: 'new', enabled: true }];
  await w.loadInstalledMods();
  flush();
  assert.equal(list.childElementCount, 1);
  assert.doesNotMatch(list.textContent, /old-/);
});

test('local mod filter includes filenames, restores all rows, and toggles keep keyboard focus', async t => {
  const { w, $, api, flush } = page(t);
  w.activeTab = 'mods';
  let enabled = false;
  api.mods = {
    list: async () => Array.from({ length: 300 }, (_, i) => ({ file: 'file-' + i + '.jar', title: 'Mod ' + i, enabled })),
    toggle: async (_, name, value) => { assert.equal(name, 'file-299.jar'); enabled = value; },
  };
  await w.loadInstalledMods();
  const search = $('installedFilter'), box = $('modInstalled');
  search.value = 'FILE-299';
  search.oninput();
  flush();
  assert.equal(box.querySelectorAll('.mod-row:not([hidden])').length, 1);
  const cb = box.lastChild.querySelector('input');
  cb.focus();
  cb.checked = true;
  await cb.onchange();
  assert.equal(w.document.activeElement, box.lastChild.querySelector('input'));
  search.value = 'missing';
  search.oninput();
  assert.equal($('installedEmpty').hidden, false);
  search.value = '';
  search.oninput();
  assert.equal(box.querySelectorAll('.mod-row:not([hidden])').length, 300);
});

test('a late install cannot clear a new Modrinth search or replace its retry with pagination', async t => {
  const { w, $, api } = page(t);
  const gate = Promise.withResolvers(), install = Promise.withResolvers(), calls = [];
  const hit = id => ({ id, title: id, author: 'test', downloads: 0, categories: [] });
  api.mods = {
    list: async () => [],
    install: () => install.promise,
    search: async (id, q, offset) => {
      calls.push([id, q, offset]);
      if (calls.length === 2) return gate.promise;
      return { hits: [hit(q)], total: 3 };
    },
  };
  Object.assign(w, { activeTab: 'mods', fmtNum: String });
  w.eval(section("let modSub = 'browse'", 'function refreshBrowse()', read('mods.js')) +
    '\nObject.assign(window, { searchMods, installMod, renderModHits });');
  $('modSearch').value = 'first';
  await w.searchMods(true);
  const active = w.installMod(hit('first'));
  w.current.id = 'two';
  $('modSearch').value = 'next';
  const searching = w.searchMods(true);
  install.resolve(['first']);
  await active;
  assert.match($('modBrowse').textContent, /Searching Modrinth/);
  gate.reject(new Error('offline'));
  await searching;
  w.renderModHits();
  assert.ok($('modMore').hidden);
  assert.match($('modNotice').textContent, /offline/);
  const retry = $('modBrowse').querySelector('button');
  assert.equal(retry.textContent, 'Try again');
  await retry.onclick();
  assert.deepEqual(calls, [['one','first',0],['two','next',0],['two','next',0]]);
  assert.ok($('modNotice').hidden);
  assert.match($('modBrowse').textContent, /next/);
  assert.equal($('modMore').hidden, false);
});


// node main/scale.test.js --window. Renderer only, detached DOM, in-memory IPC.
// Include translation work and the first paint's JS separately from later batches.
async function windowSample() {
  const { window: w } = new JSDOM(read('index.html'), { url: 'https://test.invalid/', runScripts: 'outside-only' });
  const $ = id => w.document.getElementById(id);
  const items = (n, fn) => Array.from({ length: n }, (_, i) => fn(i));
  const instances = items(50, i => ({ id: 'one' + i, name: 'Instance ' + i, mcVersion: '26.3', loader: 'fabric',
    memoryMb: 4096, width: 1280, height: 720, installed: true, luaSupported: true }));
  const files = items(500, i => ({ name: 'example-' + i + '.lua' }));
  const mods = items(200, i => ({ title: 'Mod ' + i, file: i + '.jar', projectId: 'm' + i, enabled: true }));
  const chats = items(100, i => ({ id: 'c' + i, turns: [{ role: 'user', content: 'Question ' + i },
    { role: 'assistant', content: 'Answer ' + i }] }));
  const cfg = { id: 'test', provider: 'openai', model: 'model', base: 'https://test.invalid/v1', hasKey: true };
  const frames = [];
  w.localStorage.setItem('luancher.lang', 'pl');
  w.requestAnimationFrame = fn => frames.push(fn);
  w.requestIdleCallback = w.setInterval = w.setTimeout = () => {};
  w.ResizeObserver = class { observe() {} };
  w.createDocsView = () => () => {};
  w.HTMLCanvasElement.prototype.getContext = () => ({ measureText: () => ({ width: 390 }), clearRect() {}, fillRect() {} });
  w.luaparse = require('../ui/vendor/luaparse/luaparse');
  w.luancher = {
    on() {}, getState: async () => ({ instances, selected: 'one0', account: { name: '' }, accounts: [], games: [],
      version: 'test', luaVersion: '26.3', theme: '#3ddc84' }),
    listScripts: async () => files, readScript: async () => 'print(42)',
    mods: { list: async () => mods }, addons: { list: async () => [] },
    bridge: { available: async () => false, debugBreakpoints: async () => {} },
    ai: { history: async () => ({ chats, cfg, systemTokens: 80000 }) },
  };
  const source = ['i18n.js', 'lua-editor.js', 'accounts.js', 'console.js', 'mods.js', 'app.js', 'ai-check.js', 'ai-view.js'].map(read).join('\n') +
    '\nwindow.tab = switchTab; window.openFile = openScript;';
  const values = {};
  async function time(label, fn) {
    const start = performance.now();
    await fn();
    await new Promise(resolve => setImmediate(resolve));
    values[label] = performance.now() - start;
  }
  const flush = () => { while (frames.length) frames.shift()(); };
  try {
    await time('start', () => w.eval(source));
    assert.equal($('instanceList').childElementCount, 50, $('toast').textContent);
    assert.equal($('ovScripts').textContent, '500');
    assert.equal($('ovMods').textContent, '200');
    flush();
    await time('scriptsFirst', () => w.tab('scripts'));
    await time('scriptsRest', flush);
    assert.equal($('scriptList').childElementCount, 500);
    await time('select', () => w.openFile(files[478].name));
    w.document.querySelector('[data-sub="installed"]').onclick();
    await time('modsFirst', () => w.tab('mods'));
    await time('modsRest', flush);
    assert.equal($('modInstalled').childElementCount, 200);
    await time('ai', () => w.tab('ai'));
    assert.equal($('aiHistory').options.length, 101);
    await time('scriptsAgain', () => w.tab('scripts'));
    flush();
    assert.equal($('scriptList').querySelector('[aria-current=true]').dataset.name, files[478].name);
    return values;
  } finally { w.close(); }
}

if (process.argv.includes('--window')) test('launcher startup and tabs with 50 instances, 500 scripts, 200 mods and 100 conversations', async () => {
  await windowSample();
  const runs = [];
  for (let i = 0; i < 5; i++) runs.push(await windowSample());
  const median = key => runs.map(sample => sample[key]).sort((a,b) => a - b)[2].toFixed(1);
  console.log('Window median ms', Object.fromEntries(Object.keys(runs[0]).map(k => [k, median(k)])));
});

test('script batches finish on demand, reuse rows on selection and discard obsolete work', async t => {
  const { w, $, api, flush } = page(t);
  const list = $('scriptList');
  api.listScripts = async () => Array.from({ length: 500 }, (_, i) => ({ name: 'file' + i + '.lua' }));
  await w.loadScripts();
  assert.ok(list.childElementCount > 0 && list.childElementCount < 500);
  list.finishRows();
  flush();
  assert.equal(list.childElementCount, 500);
  const last = list.lastChild;
  w.script.name = last.dataset.name;
  w.script.dirty = true;
  await w.loadScripts();
  assert.equal(list.lastChild, last);
  assert.equal(last.getAttribute('aria-current'), 'true');
  assert.ok(last.classList.contains('dirty'));
  w.current.id = 'two';
  await w.loadScripts();
  const finish = list.finishRows;
  w.current.id = 'three';
  api.listScripts = async () => [{ name: 'new.lua' }];
  await w.loadScripts();
  finish();
  flush();
  assert.equal(list.childElementCount, 1);
  assert.equal(list.firstChild.dataset.name, 'new.lua');
});
