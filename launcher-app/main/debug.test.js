'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const { JSDOM } = require('jsdom');
const bridge = require('./bridge');
const ui = name => fs.readFileSync(path.join(__dirname, '../ui', name), 'utf8');

test('profile and conditions use authenticated loopback, pin execution and avoid executing on an old mod', async t => {
  const dir = fs.mkdtempSync(path.resolve('.luancher-debug-'));
  t.after(() => {
    assert.equal(path.dirname(dir), process.cwd());
    assert.match(path.basename(dir), /^\.luancher-debug-\w+$/);
    fs.rmSync(dir, { recursive: true, force: true });
  });
  const pid = process.pid, name = 'scripts/demo.lua', calls = [];
  const info = { port: 23456, pid, token: 'test-token' };
  fs.writeFileSync(path.join(dir, 'luancher-bridge.json'), JSON.stringify(info));
  let old = true, paused = false, number = 7, features;
  t.mock.method(require('node:http'), 'request', (opts, callback) => {
    const req = new (require('node:events').EventEmitter)();
    assert.equal(opts.host, '127.0.0.1');
    assert.equal(opts.headers['X-Luancher-Token'], info.token);
    let data;
    req.write = b => { data = JSON.parse(b); };
    req.end = () => {
      calls.push([opts.path, data]);
      const send = (json, statusCode = 200) =>
        callback(Object.assign(require('node:stream').Readable.from([JSON.stringify(json)]), { statusCode, complete: true }));
      if (opts.path === '/debug/state') {
        assert.equal(opts.method, 'GET');
        return send({ paused, features });
      }
      assert.equal(opts.method, 'POST');
      if (opts.path === '/debug/profile') {
        if (old) return send({ error: 'unknown endpoint POST /debug/profile' });
        if (!data.name) return send({ error: 'Expected a string in name' }, 400);
        return send({ Name: name, Execution: number, Enabled: true, Callbacks: [] });
      }
      if (opts.path === '/execute') return send({ ok: true, execution: 7 });
      assert.equal(opts.path, '/debug/breakpoints');
      return send({ ok: true, count: data.lines.length });
    };
    return req;
  });
  const points = [2, { line: 8, condition: 'i >= 3' }];
  await assert.rejects(bridge.profileRun(dir, name), /Update the Lua mod/);
  await assert.rejects(bridge.debugBreakpoints(dir, name, points, 'all'), /Update the Lua mod/);
  assert.deepEqual(calls.map(c => c[0]), ['/debug/state', '/debug/profile', '/debug/state', '/debug/profile']);
  await bridge.debugBreakpoints(dir, name, [2], pid);
  assert.deepEqual(calls.at(-1), ['/debug/breakpoints', { name, lines: [2] }]);
  await bridge.run(dir, name, pid);
  assert.deepEqual(calls.at(-1), ['/execute', { name }]);
  old = false;
  await bridge.debugBreakpoints(dir, name, points, pid);
  assert.deepEqual(calls.at(-1)[1], { name, lines: points });
  await assert.rejects(bridge.profileRun(dir, name, 'all'), /one game/);
  const started = await bridge.profileRun(dir, name);
  assert.deepEqual(started, { pid, execution: 7 });
  assert.deepEqual(calls.at(-1), ['/execute', { name, profile: true }]);
  await assert.rejects(bridge.profileRead(dir, name, pid), /No such execution/);
  paused = true;
  await assert.rejects(bridge.profileRead(dir, name, pid, 7), /Resume/);
  paused = false;
  assert.equal((await bridge.profileRead(dir, name, pid, 7)).Execution, 7);
  assert.deepEqual(calls.at(-1), ['/debug/profile', { name, execution: 7 }]);
  number = 8;
  await assert.rejects(bridge.profileRead(dir, name, pid, 7), /No such execution/);
  assert.equal(calls.filter(c => c[0] === '/execute').length, 2);
  calls.length = 0;
  number = 7;
  features = ['conditions'];
  paused = true;
  await bridge.debugBreakpoints(dir, name, points, pid);
  await assert.rejects(bridge.profileRun(dir, name), /Update the Lua mod/);
  await assert.rejects(bridge.profileRead(dir, name, pid, 7), /Update the Lua mod/);
  features = ['profile'];
  await assert.rejects(bridge.debugBreakpoints(dir, name, points, pid), /Update the Lua mod/);
  await assert.rejects(bridge.profileRun(dir, name), /Resume/);
  paused = false;
  features = ['profile', 'conditions'];
  await bridge.profileRun(dir, name);
  await bridge.profileRead(dir, name, pid, 7);
  features = [];
  await assert.rejects(bridge.profileRun(dir, name), /Update the Lua mod/);
  await assert.rejects(bridge.debugBreakpoints(dir, name, points, pid), /Update the Lua mod/);
  await bridge.debugBreakpoints(dir, name, [3], pid);
  assert.deepEqual(calls.filter(c => c[0] !== '/debug/state'), [
    ['/debug/breakpoints', { name, lines: points }],
    ['/execute', { name, profile: true }],
    ['/debug/profile', { name, execution: 7 }],
    ['/debug/breakpoints', { name, lines: [3] }],
  ]);
});

function view(t) {
  const { window: w } = new JSDOM(ui('index.html'), { url: 'https://test.invalid/', runScripts: 'outside-only' });
  t.after(() => w.close());
  const $ = id => w.document.getElementById(id);
  const calls = [];
  const el = (tag, cls, text) => {
    const node = w.document.createElement(tag);
    if (cls) node.className = cls;
    if (text) node.textContent = text;
    return node;
  };
  Object.assign(w, { $, el, current: { id: 'one' }, script: { name: 'demo.lua' }, scriptFiles: [{ name: 'libraries/test.lua' }],
    langOf: () => 'lua', T: s => s, errText: e => e.message, toast: msg => calls.push(msg), bridgeUp: true,
    target: () => 10, saveScript: async () => true, loadScripts: async () => {}, activeTab: 'scripts',
    api: { bridge: {
      debugBreakpoints: async (...args) => calls.push(args),
      profileRun: async (...args) => { calls.push(['profile', ...args]); return { pid: 10, execution: 7 }; },
      profileRead: async (...args) => {
        calls.push(['read', ...args]);
        return { Status: 'RUNNING', MemoryKiB: 23, Callbacks: ['demo.lua:3 #1', 'libraries/test.lua:2 #2', '(other callbacks)'].map(Callback =>
          ({ Callback, Resumes: 5, TotalMs: 21, MeanMs: 4.2, MaxMs: 13 })) };
      },
    } },
  });
  w.eval(ui('lua-editor.js'));
  const app = ui('app.js');
  const slice = (a, b) => app.slice(app.indexOf(a), app.indexOf(b, app.indexOf(a)));
  w.eval(slice('function dialog(', 'const fmtGb') + slice('async function runScript()', 'let debugState =') +
    '\nObject.assign(window, { sendBreakpoints, loadBreakpoints, runWithProfile });');
  w.editor = new w.LuaEditor({
    textarea: $('codeArea'), highlight: $('highlight'), popup: $('completions'), gutter: $('gutter'),
    onRun: profile => profile && w.runWithProfile(), onCondition: n => w.scriptDebug.edit(n),
    onBreakpoints: lines => { w.saveBreakpoints(lines); w.sendBreakpoints(); },
  });
  w.editor.disabled = false;
  w.editor.value = 'local i = 0\nwhile i < 3 do\n  i = i+1\nend';
  w.eval(ui('script-debug.js'));
  const key = (key, shiftKey = false) => $('codeArea').dispatchEvent(new w.KeyboardEvent('keydown', { key, shiftKey, cancelable: true }));
  return { w, key, $, calls };
}

test('F9, Shift+F9, invalid conditions, movement with lines and reopening mixed points', async t => {
  const { w, key, $, calls } = view(t);
  const area = $('codeArea'), editor = w.editor;
  area.setSelectionRange(12, 12);
  key('F9');
  assert.equal(editor.breakpoints.has(2), true);
  key('F9', true);
  const enter = async value => {
    $('modalFields').querySelector('input').value = value;
    await $('modalForm').onsubmit({ preventDefault() {} });
    await Promise.resolve();
  };
  for (const bad of ['i = 4', 'not flag == 1', 'i > true', 'count()', 'a'.repeat(257), 'i < 1e500']) {
    await enter(bad);
    assert.match($('modalError').textContent, /count >= 5/);
    assert.equal(editor.conditions.size, 0);
  }
  await enter('i >= 3');
  assert.equal($('gutter').querySelector('.gutter-condition').title, 'i >= 3');
  $('conditionBtn').onclick();
  assert.equal($('modalFields').querySelector('input').value, 'i >= 3');
  await enter('not flag');
  area.setRangeText('\n', 0, 0, 'end');
  area.dispatchEvent(new w.Event('input'));
  editor.toggleBreakpoint(1);
  editor.setBreakpoints(w.loadBreakpoints('demo.lua'));
  await w.sendBreakpoints();
  assert.deepEqual(JSON.parse(JSON.stringify(calls.at(-1)[2])), [1, { line: 3, condition: 'not flag' }]);
  area.setSelectionRange(13, 13);
  key('F9', true);
  await enter('');
  assert.ok(editor.breakpoints.has(3));
  assert.equal(editor.conditions.size, 0);
  key('F9');
  assert.equal(editor.breakpoints.has(3), false);
});

test('profile rows open script and library lines, refresh pins the run and stale reads cannot reopen the panel', async t => {
  const { w, $, calls, key } = view(t);
  key('F5', true);
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(calls.at(-1), ['read', 'one', 'demo.lua', 10, 7]);
  assert.match($('profileStats').textContent, /23 KiB/);
  const rows = $('profileRows');
  assert.equal(rows.children.length, 3);
  assert.equal(rows.querySelectorAll('button').length, 2);
  assert.equal(rows.children[0].cells.length, 5);
  rows.querySelector('button').click();
  assert.equal($('codeArea').value.slice($('codeArea').selectionStart, $('codeArea').selectionEnd), '  i = i+1');
  w.openScript = async file => { w.script.name = file; };
  rows.children[1].click();
  await Promise.resolve();
  assert.equal(w.script.name, 'libraries/test.lua');
  await $('profileRefresh').onclick();
  assert.equal(calls.filter(c => c[0] === 'profile').length, 1);
  const pending = Promise.withResolvers();
  w.api.bridge.profileRead = () => pending.promise;
  const refresh = $('profileRefresh').onclick();
  w.current.id = 'two';
  w.scriptDebug.refreshOwner();
  pending.resolve({ Callbacks: [] });
  await refresh;
  assert.ok($('profilePanel').hidden);
  assert.equal(rows.children.length, 0);
});

test('completion selection follows the keyboard and leaves no stale active descendant', t => {
  const { w, key, $ } = view(t);
  const area = $('codeArea'), popup = $('completions');
  w.editor.items = ['print', 'pretty'].map(label => ({ label, fn: true, parent: '', detail: '' }));
  w.editor.value = 'pr';
  w.editor.suggest(true);
  assert.equal(popup.getAttribute('role'), 'listbox');
  assert.equal(area.getAttribute('aria-activedescendant'), popup.firstChild.id);
  key('ArrowDown');
  assert.equal(popup.lastChild.getAttribute('aria-selected'), 'true');
  assert.equal(popup.firstChild.getAttribute('aria-selected'), 'false');
  assert.equal(area.getAttribute('aria-activedescendant'), popup.lastChild.id);
  key('Escape');
  assert.ok(popup.hidden);
  assert.ok(!area.hasAttribute('aria-activedescendant'));
});

test('loopback compatibility failure stops a conditional execution and leaves ordinary Run working', async t => {
  const { w, $, calls } = view(t);
  w.api.bridge.debugBreakpoints = async (_, name, points) => {
    if (points[0]?.condition) throw new Error('Update the Lua mod and restart the game to use this feature.');
  };
  w.api.bridge.run = async () => calls.push('ran');
  w.editor.setBreakpoints([{ line: 3, condition: 'flag' }]);
  await $('profileBtn').onclick();
  assert.match(calls[0], /Update the Lua mod/);
  assert.equal(calls.length, 1);
  assert.equal($('profileBtn').disabled, false);
  w.editor.setBreakpoints([3]);
  await w.runScript();
  assert.ok(calls.includes('ran'));
});

test('damaged saved points never become unconditional stops or reach the bridge', t => {
  const { w } = view(t);
  const load = raw => {
    w.localStorage.setItem('luancher.bp.one.demo.lua', raw);
    w.editor.setBreakpoints(w.loadBreakpoints('demo.lua'));
    return JSON.parse(JSON.stringify(w.editor.points()));
  };
  for (const raw of ['bad', '{}', 'null']) assert.deepEqual(load(raw), []);
  const valid = [1, { line: 3, condition: 'flag' }];
  assert.deepEqual(load(JSON.stringify([null, '4', 0, -1, 200, { line: 2, condition: false },
    { line: 4, condition: 'run()' }, ...valid, 3])), valid);
  Object.defineProperty(w, 'localStorage', { get() { throw new Error('blocked'); } });
  assert.doesNotThrow(() => w.editor.toggleBreakpoint(4));
  assert.equal(w.$('dbgCount').textContent, '3');
});

test('a late Run cannot mark another script as running', async t => {
  const { w, $, calls } = view(t);
  const gate = Promise.withResolvers();
  w.api.bridge.run = () => gate.promise;
  const task = w.runScript();
  await new Promise(resolve => setImmediate(resolve));
  w.script = { name: 'other.lua' };
  gate.resolve({ ok: true });
  await task;
  assert.equal($('savedHint').textContent, '');
  assert.ok(!calls.includes('other.lua is running in game'));
});

test('a file list refresh invalidates a deleted or renamed profile even in a library', async t => {
  const { w, $ } = view(t);
  const app = ui('app.js');
  w.eval(app.slice(app.indexOf('let scriptFiles ='), app.indexOf('// ---------------------------------------------------------------- live syntax')) +
    '\nwindow.loadScripts = loadScripts;');
  w.refreshScriptTools = w.refreshAddonState = () => {};
  w.icon = w.fileIcon = () => w.el('span');
  w.api.listScripts = async () => [{ name: 'libraries/test.lua' }, { name: 'renamed.lua' }];
  await w.runWithProfile();
  const gate = Promise.withResolvers();
  w.api.bridge.profileRead = () => gate.promise;
  const task = $('profileRefresh').onclick();
  w.script = { name: 'libraries/test.lua' };
  await w.loadScripts();
  gate.resolve({ Callbacks: [] });
  await task;
  assert.equal($('profilePanel').hidden, true);
  assert.equal($('profileRows').children.length, 0);
});

function instanceSelector(t) {
  const { w, $ } = view(t);
  const app = ui('app.js'), pending = [], closed = [];
  const instances = ['one','two','three'].map(id => ({ id, name: id, mcVersion: '26.3' }));
  Object.assign(w, {
    state: { instances }, versionColors: () => ['#111', '#222'], call: (fn, id) => fn(id),
    render() { w.current = instances.find(i => i.id === w.state.selected); },
    refreshTab() {}, closeEditor() { closed.push(w.script); w.script = {}; }, confirmBox: async () => false,
  });
  w.api.selectInstance = id => {
    if (id === 'one') return Promise.resolve({ instances, selected: id });
    const gate = Promise.withResolvers();
    pending.push(() => gate.resolve({ instances, selected: id }));
    return gate.promise;
  };
  w.eval(app.slice(app.indexOf('function renderInstanceList()'), app.indexOf('function render(keepForm')) +
    '\nrenderInstanceList();');
  return { w, pending, closed, select: i => $('instanceList').children[i].onclick() };
}
test('late instance selection cannot close the latest editor', async t => {
  const { w, pending, closed, select } = instanceSelector(t);
  const first = select(1), last = select(2);
  pending[1]();
  await last;
  w.script = { name: 'new.lua', dirty: true };
  pending[0]();
  await first;
  assert.equal(closed.length, 1);
  assert.equal(w.current.id, 'three');
});
test('typing during instance selection still requires consent to discard', async t => {
  const { w, pending, closed, select } = instanceSelector(t);
  const task = select(1);
  w.script.dirty = true;
  w.script.revision = 1;
  pending[0]();
  await task;
  assert.equal(w.current.id, 'one');
  assert.equal(closed.length, 0);
});

test('selecting the original instance cancels a late switch without closing edits', async t => {
  const { w, pending, closed, select } = instanceSelector(t);
  const first = select(1);
  await select(0);
  pending[0]();
  await first;
  assert.equal(w.current.id, 'one');
  assert.equal(closed.length, 0);
});

test('returning to the active file cancels an outstanding open', async t => {
  const { w, $ } = view(t);
  const app = ui('app.js'), gate = Promise.withResolvers();
  Object.assign(w, { fileIcon: () => w.el('span'), refreshScriptTools() {}, refreshAddonState() {}, call: fn => fn(),
    addonOn: {}, blockEditorFor: () => false, debugState: null, checkSyntaxSoon() {}, setBlockMode() {}, markDirty() {}, updateEditorButtons() {} });
  w.editor.measureChar = () => {};
  w.api.readScript = () => gate.promise;
  w.api.listScripts = async () => [{ name: 'demo.lua' }, { name: 'other.lua' }];
  w.eval(app.slice(app.indexOf('let scriptFiles ='), app.indexOf('// ---------------------------------------------------------------- live syntax')) +
    app.slice(app.indexOf('let readSerial ='), app.indexOf('async function saveScript()')) +
    '\nwindow.loadScripts = loadScripts;');
  await w.loadScripts();
  const [first, second] = $('scriptList').children;
  const opening = second.onclick();
  first.onclick();
  gate.resolve('print(1)');
  await opening;
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(w.script.name, 'demo.lua');
});

test('profile start finishing after a rename never leaves a dead source link', async t => {
  const { w, $ } = view(t);
  const gate = Promise.withResolvers();
  w.api.bridge.profileRun = () => gate.promise;
  const task = w.runWithProfile();
  await new Promise(resolve => setImmediate(resolve));
  w.script.dirty = true;
  w.scriptDebug.filesChanged('one', [{ name: 'renamed.lua' }]);
  gate.resolve({ pid: 10, execution: 7 });
  await task;
  assert.ok($('profilePanel').hidden);
});

test('paste, undo and redo keep ordinary and conditional stops on their original statements', async t => {
  const { w, $, calls } = view(t);
  const area = $('codeArea'), ed = w.editor;
  ed.value = 'first()\nsecond()\nwork()\nlast()';
  ed.setBreakpoints([1, { line: 3, condition: 'flag' }, 4]);
  const check = (line, last) => {
    const expected = [1, { line, condition: 'flag' }, last];
    assert.deepEqual(JSON.parse(JSON.stringify(ed.points())), expected);
    assert.deepEqual(JSON.parse(JSON.stringify(w.loadBreakpoints(w.script.name))), expected);
    assert.equal(area.value.split('\n')[line - 1], 'work()');
  };
  const edit = (start, end, text, inputType, selection = 'end') => {
    area.setRangeText(text, start, end, selection);
    area.dispatchEvent(new w.InputEvent('input', { inputType }));
  };
  const start = area.value.indexOf('work()');
  edit(start, start, 'a()\nb()\n', 'insertFromPaste');
  check(5, 6);
  edit(start, area.value.indexOf('work()'), '', 'historyUndo');
  check(3, 4);
  edit(start, start, 'a()\nb()\n', 'historyRedo', 'select');
  check(5, 6);
  edit(area.value.indexOf('second()'), area.value.indexOf('work()'), '', 'deleteByCut');
  check(2, 3);
  edit(area.value.indexOf('work()'), area.value.indexOf('work()'), 'second()\na()\nb()\n', 'historyUndo', 'select');
  check(5, 6);
  await w.sendBreakpoints();
  assert.equal(calls.at(-1)[2][1].line, 5);
});

test('Enter uses the textarea undo stack and inserts above a repeated statement', t => {
  const { w, $, key } = view(t);
  const area = $('codeArea'), ed = w.editor;
  ed.value = 'x()\nx()\nx()';
  ed.setBreakpoints([{ line: 2, condition: 'flag' }, 3]);
  area.focus();
  let inserts = 0;
  w.document.execCommand = (command, _, content) => {
    assert.equal(command, 'insertText');
    inserts++;
    area.setRangeText(content, area.selectionStart, area.selectionEnd, 'end');
    area.dispatchEvent(new w.InputEvent('input', { inputType: 'insertText' }));
    return true;
  };
  area.setSelectionRange(4, 4);
  key('Enter');
  assert.equal(inserts, 1);
  assert.equal(ed.conditions.get(3), 'flag');
  assert.ok(ed.breakpoints.has(4));
  area.setRangeText('', 4, 5, 'end');
  area.dispatchEvent(new w.InputEvent('input', { inputType: 'historyUndo' }));
  assert.equal(ed.conditions.get(2), 'flag');
  assert.ok(ed.breakpoints.has(3));
  area.setRangeText('x()\n', 4, 4, 'end');
  area.dispatchEvent(new w.InputEvent('input', { inputType: 'insertFromPaste' }));
  assert.equal(ed.conditions.get(3), 'flag');
});

test('refresh alone detects an external rename, preserves dirty text and skips the stale profile request', async t => {
  const { w, $, calls } = view(t);
  await w.runWithProfile();
  const original = w.editor.value;
  w.script.dirty = true;
  w.loadScripts = async () => w.scriptDebug.filesChanged('one', [{ name: 'renamed.lua' }]);
  await $('profileRefresh').onclick();
  assert.ok($('profilePanel').hidden);
  assert.equal(w.editor.value, original);
  assert.equal(w.script.dirty, true);
  assert.equal(calls.filter(c => c[0] === 'read').length, 1);
  assert.match(calls.at(-1), /moved or deleted/);
});

function hints(t) {
  const { w, key } = view(t), editor = w.editor;
  w.eval(ui('lua-hints.js'));
  const api = require('../resources/docs/api.json');
  editor.setCompletions(ui('../resources/docs/completions.txt'), api);
  function complete(text, label, force = false) {
    editor.value = text;
    editor.suggest(force);
    if (editor.popup.hidden) return;
    return editor.matches.find(item => item.label === label);
  }
  return { w, complete, editor, key, api };
}

test('new widget fields, method separators, aliases, and a call with existing parentheses', t => {
  const { editor, complete, key } = hints(t);
  const base = 'local create = Services.InstanceService.Create\nlocal box = create("TextBox")\n';
  for (const name of ['Tooltip', 'TabIndex', 'RememberPosition', 'IsFocused', 'GetSelection', 'SelectText']) {
    assert.ok(complete(base + 'box.', name), name);
    assert.equal(editor.matches.filter(m => m.label === name).length, 1);
  }
  assert.ok(complete(base + 'box.SelecT', 'SelectText'));
  editor.sel = editor.matches.findIndex(m => m.label === 'SelectText');
  key('Tab');
  assert.equal(editor.value, base + 'box:SelectText()');
  assert.equal(editor.ta.selectionStart, editor.value.length - 1);
  editor.value = base + 'box:IsFo()';
  editor.ta.setSelectionRange(editor.value.length - 2, editor.value.length - 2);
  editor.suggest(false);
  key('Enter');
  assert.equal(editor.value, base + 'box:IsFocused()');
  assert.equal(editor.ta.selectionStart, editor.value.length - 2);
  assert.ok(complete('Services.GameService.Window.GetS', 'GetSize')?.fn);
  assert.ok(complete('Enum.KeyCode.', 'D'));
  assert.ok(!complete(base + 'box = nil\nbox.', 'Text'));
  assert.ok(!complete('--[==[\nServices.', 'PlayerService', true));
  assert.ok(!complete('print("Services.', 'PlayerService', true));
});

test('record fields follow returned records, indexed arrays, loops, aliases and callback payloads', t => {
  const { complete, api } = hints(t);
  const inv = 'local inv = Services.InventoryService\nlocal m, why = inv.GetMenuState()\n';
  assert.equal(complete(inv + 'm.', 'Slots').detail, api.records.MenuState.Slots);
  assert.ok(complete(inv + 'm.Slots[1].Ca', 'CanTake'));
  assert.ok(complete(inv + 'local slot = m.Slots[1]\nslot.', 'CanPlaceCarried'));
  assert.ok(complete(inv + 'for _, slot in ipairs(m.Slots) do\nslot.', 'CanTake'));
  assert.ok(complete('local bounds = Services.WorldService.GetBounds()\nbounds.Border.', 'WarningBlocks'));
  assert.ok(complete('Services.PlayerService.OnMovementChanged:Connect(function(prev, now)\nnow.', 'Sprinting'));
  assert.ok(!complete('Services.PlayerService.OnMovementChanged:Connect(function(prev, now) end)\nnow.', 'Sprinting'));
  assert.ok(complete('Services.RenderService.OnParticles:Connect(function(batch, count)\nfor i,p in ipairs(batch) do\np.', 'DX'));
  assert.ok(complete('local rows = Services.EntityService.GetEquipmentIndex()\nrows[i].', 'Equipment'));
});

test('options only in the correct argument and depth, with syntax on acceptance', t => {
  const { complete, key, editor, api } = hints(t);
  const call = 'local ok, hat = pcall(Services.ModelService.Load, "hat.glb")\nlocal a = hat:AttachTo(players[1], Enum.BodyPart.Head, {\n';
  assert.equal(complete(call + 'Of', 'Offset').detail, api.optionTables.Appearance.Offset);
  key('Enter');
  assert.equal(editor.value, call + 'Offset = ');
  assert.ok(complete(call + 'Offset = Vector3.new(0,0,0), -- details\n', 'Scale'));
  assert.ok(!complete(call + 'Offset = Vector3.new(0,0,0), ', 'Offset'));
  for (const bad of ['Offset = ', 'Color = {', '-- Sc', '})\nlocal other = {']) {
    assert.ok(!complete(call + bad, 'Scale', true), bad);
  }
  assert.ok(!complete(call.replace('players[1], ', ''), 'Offset'));
  assert.ok(complete(call + '})\na:Set({', 'Rotation'));
  assert.ok(complete('Services.HttpService.RequestAsync({Headers = {X = "},"}, ', 'Body'));
});
