'use strict';
// A fresh offline extension host. Only extension assets are read from disk.
// Documents, instance links, HTTP, timers and all commands live in memory.
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const { EventEmitter } = require('events');
const root = path.resolve(__dirname, '../vscode-luancher');
const manifest = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'));
const noop = () => {};
const disposable = { dispose: noop };
const flush = () => new Promise(resolve => setImmediate(resolve));

class Uri {
  constructor(file, scheme = 'file') { this.fsPath = file; this.scheme = scheme; }
  static file(file) { return new Uri(file); }
  static joinPath(base, ...parts) { return Uri.file(path.join(base.fsPath, ...parts)); }
  toString() { return this.scheme + ':' + this.fsPath; }
}
class Position {
  constructor(line, character) { Object.assign(this, { line, character }); }
}
class Range {
  constructor(a, b, c, d) {
    this.start = typeof a === 'number' ? new Position(a, b) : a;
    this.end = typeof a === 'number' ? new Position(c, d) : b;
  }
}
class Emitter {
  constructor() {
    this.listeners = new Set();
    this.event = fn => { this.listeners.add(fn); return { dispose: () => this.listeners.delete(fn) }; };
  }
  fire(value) { for (const fn of this.listeners) fn(value); }
}
function record(...keys) {
  return class { constructor(...args) { keys.forEach((key, i) => { this[key] = args[i]; }); } };
}

async function run() {
  const appData = path.resolve(__dirname, 'virtual-data');
  const home = path.join(appData, 'Luancher');
  const dirs = new Set(), files = new Map(), docs = new Map();
  const commands = new Map(), tested = new Set(), builtins = [], registered = {}, timers = new Map();
  const alerts = [], picks = [], inputs = [], confirmations = [], calls = [], output = [], dap = [];
  const prefs = Object.fromEntries(Object.entries(manifest.contributes.configuration.properties)
    .map(([k, v]) => [k.split('.')[1], v.default]));
  const mkdirSync = dir => {
    assert.ok(dir.startsWith(appData + path.sep));
    for (; dir !== appData; dir = path.dirname(dir)) dirs.add(dir);
  };
  const assets = p => [root, path.resolve(root, '../launcher-app/ui')].some(base => p.startsWith(base + path.sep));
  const disk = {
    mkdirSync, existsSync: p => files.has(p) || dirs.has(p) || (assets(p) && fs.existsSync(p)),
    writeFileSync(p, text, opts) {
      assert.ok(dirs.has(path.dirname(p)), p);
      if (opts?.flag === 'wx' && files.has(p)) throw Error('File exists');
      files.set(p, text);
    },
    readFileSync(p, encoding) {
      if (files.has(p)) return files.get(p);
      if (assets(p)) return fs.readFileSync(p, encoding);
      throw Error('No such file in virtual workspace');
    },
    readdirSync(p) {
      if (!dirs.has(p)) throw Error('No such folder');
      return [...dirs, ...files.keys()].filter(f => path.dirname(f) === p).map(f => path.basename(f));
    },
  };
  const instances = ['B', 'A'].map(id => {
    const dir = path.join(home, 'instances', id);
    for (const sub of ['scripts', 'mods']) mkdirSync(path.join(dir, sub));
    return { id, dir, name: id, mcVersion: '26.3', luaSupported: true };
  });
  const [b, a] = instances.map(i => i.dir);
  const connect = (dir, port, name = 'luancher-bridge.json') =>
    disk.writeFileSync(path.join(dir, name), JSON.stringify({ token: 'token' + port, port }));
  connect(home, 1110, 'launcher-link.json');
  connect(b, 1112);
  const state = { version: 'test', selected: 'A', games: [], instances };
  let fail = '', paused = true, runReply, scriptRows;
  const runtimeIssues = new Map();
  const http = { request(options, cb) {
    const req = new EventEmitter();
    let data = '';
    req.write = value => { data += value; };
    req.end = () => {
      const { port, path: route } = options;
      assert.equal(options.host, '127.0.0.1');
      assert.equal(options.headers['X-Luancher-Token'], 'token' + port);
      calls.push({ port, route, body: data && JSON.parse(data) });
      const reply = {
        '/status': port === 1110 ? state : { running: ['first.mlua'] },
        '/scripts': scriptRows || [{ name: 'first.mlua', running: true }],
        '/execute': runReply,
        '/logs?since=0': { entries: [{ time: '12:00', source: 'test', level: 'info', text: 'ready' }], next: 1 },
        '/debug/state': { paused, id: 2, script: 'first.mlua', line: 2, stack: ['run:2', 'main:7'],
          variables: [{ scope: 'local', name: 'count', value: 3, type: 'number' }] },
      }[route] || { ok: true };
      const res = Object.assign(new EventEmitter(), { setEncoding: noop, statusCode: fail === route ? 400 : 200 });
      cb(res);
      res.emit('data', JSON.stringify(fail === route ? { error: 'Rejected by game' } : reply));
      res.emit('end');
    };
    return req;
  } };
  const recent = route => calls.filter(c => c.route === route).at(-1);
  const events = Object.fromEntries(['OpenTextDocument', 'CloseTextDocument', 'ChangeTextDocument',
    'ChangeConfiguration', 'SaveTextDocument'].map(k => ['onDid' + k, new Emitter()]));
  let allowEdit = true;
  const workspace = {
    ...Object.fromEntries(Object.entries(events).map(([k, e]) => [k, e.event])),
    get textDocuments() { return [...docs.values()]; },
    getConfiguration: () => ({
      get: (key, fallback) => prefs[key] ?? fallback,
      update: async (key, val) => {
        prefs[key] = val;
        events.onDidChangeConfiguration.fire({ affectsConfiguration: id => id === 'luancher' || id === 'luancher.' + key });
      },
    }),
    getWorkspaceFolder: noop,
    applyEdit: async edit => {
      await flush();
      if (!allowEdit) return false;
      const doc = docs.get(edit.uri.fsPath);
      doc.text = edit.text;
      doc.isDirty = true;
      return true;
    },
    async openTextDocument(input) {
      const untitled = typeof input !== 'string' && !(input instanceof Uri);
      const file = untitled ? 'Untitled-' + docs.size : input.fsPath || input;
      if (docs.has(file)) return docs.get(file);
      const doc = {
        fileName: file, uri: new Uri(file, untitled ? 'untitled' : 'file'), isUntitled: untitled, version: 1,
        languageId: input.language || path.extname(file).slice(1), isDirty: untitled,
        text: untitled ? input.content : disk.readFileSync(file, 'utf8'),
        get lineCount() { return this.text.split('\n').length; },
        lineAt(line) { return { text: this.text.split('\n')[line] }; },
        offsetAt(pos) { return this.text.split('\n').slice(0, pos.line).reduce((n, l) => n + l.length + 1, pos.character); },
        positionAt(offset) {
          const lines = this.text.slice(0, offset).split('\n');
          return new Position(lines.length - 1, lines.at(-1).length);
        },
        getText(range) { return range ? this.text.slice(this.offsetAt(range.start), this.offsetAt(range.end)) : this.text; },
        async save() { disk.writeFileSync(file, this.text); this.isDirty = false; events.onDidSaveTextDocument.fire(this); return true; },
      };
      docs.set(file, doc);
      events.onDidOpenTextDocument.fire(doc);
      return doc;
    },
  };
  const register = key => (_, provider) => { registered[key] = provider; return disposable; };
  const message = async text => { alerts.push(text); };
  const window = {
    registerTreeDataProvider: register('tree'), registerCustomEditorProvider: register('blocks'),
    createOutputChannel: () => ({ ...disposable, show: noop, appendLine: s => output.push(s) }),
    createStatusBarItem: () => ({ ...disposable, show: noop, hide: noop }),
    showInformationMessage: message, showErrorMessage: message, setStatusBarMessage: message,
    showWarningMessage: async (text, ...choices) => { alerts.push(text); return choices.length ? confirmations.shift() : undefined; },
    showQuickPick: async choices => {
      const pick = picks.shift();
      if (pick === undefined) return;
      const option = typeof pick === 'number' ? choices[pick] : choices.find(c => pick.test(c.label || c));
      assert.ok(option, String(pick));
      return option;
    },
    showInputBox: async opts => { registered.validate = opts.validateInput; return inputs.shift(); },
    showTextDocument: async doc => (window.activeTextEditor = {
      document: doc, selection: { active: new Position(0, 0), isEmpty: true },
    }),
  };
  const vscode = {
    window, workspace, Uri, Position, Range, EventEmitter: Emitter,
    TreeItem: record('label'), ThemeIcon: record(), ThemeColor: record(),
    MarkdownString: record('value'), StatusBarAlignment: {}, ConfigurationTarget: {}, ViewColumn: {}, SymbolKind: {}, CodeActionKind: {},
    DiagnosticSeverity: {}, Diagnostic: record('range', 'message'), InputBoxValidationSeverity: { Warning: 2 },
    CodeLens: record('range', 'command'), DocumentSymbol: record('name'), Location: record('uri', 'range'),
    ColorInformation: record('range', 'color'), ColorPresentation: record('label'),
    Color: record('red', 'green', 'blue', 'alpha'), DebugAdapterInlineImplementation: record('implementation'),
    WorkspaceEdit: class { replace(uri, range, text) { Object.assign(this, { uri, range, text }); } },
    languages: {
      ...Object.fromEntries(['CodeLens', 'Color', 'Definition', 'DocumentSymbol', 'CompletionItem', 'Hover',
        'SignatureHelp', 'CodeActions'].map(k => ['register' + k + 'Provider', register(k)])),
      createDiagnosticCollection: name => name !== 'luancher-runtime' ? { set: noop, delete: noop, ...disposable } : {
        set(uri, items) { runtimeIssues.set(uri.fsPath, items); },
        delete(uri) { runtimeIssues.delete(uri.fsPath); }, ...disposable,
      },
      setTextDocumentLanguage: async (doc, id) => { doc.languageId = id; return doc; },
    },
    commands: {
      registerCommand: (id, fn) => { commands.set(id, fn); return disposable; },
      executeCommand: async (id, ...args) => {
        if (commands.has(id)) { tested.add(id); return commands.get(id)(...args); }
        builtins.push([id, ...args]);
      },
    },
    debug: {
      startDebugging: async (_, cfg) => { registered.launch = cfg; return true; },
      registerDebugConfigurationProvider: register('debugConfig'), registerDebugAdapterDescriptorFactory: register('factory'),
    },
  };
  const builtIn = { path, vm, vscode, fs: disk, http, os: { homedir: () => appData } };
  const cache = new Map();
  const schedule = (fn, ms) => { const key = { ms }; timers.set(key, fn); return key; };
  const cancel = id => timers.delete(id);
  const timer = ms => [...timers].find(([key]) => key.ms === ms)?.[1];
  function load(name, dir = root) {
    if (Object.hasOwn(builtIn, name)) return builtIn[name];
    assert.ok(name.startsWith('.'), name);
    const file = path.resolve(dir, name + '.js');
    assert.ok(file.startsWith(root + path.sep));
    if (cache.has(file)) return cache.get(file).exports;
    const mod = { exports: {} };
    cache.set(file, mod);
    const fn = vm.runInThisContext('(function(require,module,exports,process,setInterval,clearInterval,setTimeout,clearTimeout){\n'
      + fs.readFileSync(file, 'utf8') + '\n})', { filename: file });
    fn(id => load(id, path.dirname(file)), mod, mod.exports, { env: { APPDATA: appData } }, schedule, cancel, schedule, cancel);
    return mod.exports;
  }
  const context = { extensionPath: root, subscriptions: [] };
  const extension = load('./extension');
  extension.activate(context);
  const command = (cmd, ...args) => vscode.commands.executeCommand('luancher.' + cmd, ...args);
  const open = async (file, source) => {
    if (source !== undefined) disk.writeFileSync(file, source);
    const doc = await workspace.openTextDocument(file);
    await window.showTextDocument(doc);
    return doc;
  };
  const declared = manifest.contributes.commands.map(c => c.command).sort();
  assert.deepEqual([...commands.keys()].sort(), declared);
  await flush();
  await command('runFile');
  assert.match(alerts.at(-1), /Open a script/);
  const scripts = path.join(a, 'scripts');
  const doc = await open(path.join(scripts, 'first.mlua'), 'print(1)');
  dirs.delete(path.join(a, 'mods')); // a fresh instance can have scripts before its first launch
  await command('runFile');
  await command('resetGame');
  assert.ok(!recent('/execute') && !recent('/reset'), 'A is offline. Do not send code or Clear to B.');
  assert.match(alerts.at(-1), /connection for A/);
  assert.match((await registered.tree.getChildren())[0].label, /No Lua game/);
  connect(a, 1111);
  await timer(1000)();
  assert.ok(output.some(line => line.includes('ready')));
  await command('showLog');
  await command('runFile');
  assert.deepEqual(recent('/execute'), { port: 1111, route: '/execute', body: { name: 'first.mlua' } });
  await command('runSelection');
  assert.equal(recent('/eval').body.code, 'print(1)');
  inputs.push('print(2)');
  await command('evalPrompt');
  assert.equal(recent('/eval').body.code, 'print(2)');
  await command('resetGame');
  assert.deepEqual(recent('/reset'), { port: 1111, route: '/reset', body: { name: 'first.mlua' } });
  const save = doc.save;
  doc.isDirty = true;
  const before = calls.length;
  doc.save = async () => false;
  await command('runFile');
  assert.match(alerts.at(-1), /cancelled/);
  doc.save = async () => { throw Error('Read-only'); };
  await command('runFile');
  assert.match(alerts.at(-1), /Read-only/);
  assert.equal(calls.length, before);
  doc.save = save;
  assert.equal(prefs.runOnSave, false);
  await command('toggleRunOnSave');
  assert.equal(prefs.runOnSave, true);
  await command('runFile');
  assert.equal(calls.length, before + 1);
  await command('toggleRunOnSave');
  await command('refreshScripts');
  const [item] = await registered.tree.getChildren();
  assert.equal(item.description, 'running');
  await command('runScript', item);
  assert.equal(recent('/execute').body.name, item.scriptName);
  picks.push(/^B$/, /Use for/);
  await command('pickInstance');
  assert.equal(prefs.instanceDir, b);
  await command('runScript', item);
  assert.match(alerts.at(-1), /Refresh the scripts list/);
  assert.equal(recent('/execute').port, 1111);
  picks.push(/Automatic selection/);
  await command('pickInstance');
  assert.equal(prefs.instanceDir, '');
  // Two JVMs in one instance must be distinguishable even with identical script names.
  connect(a, 1113, 'luancher-bridge-42.json');
  const last = recent('/execute');
  await command('runFile');
  assert.equal(recent('/execute'), last);
  assert.match(alerts.at(-1), /Choose instance/);
  picks.push(/^A$/, /Use for/, /1113/);
  await command('pickInstance');
  await command('runFile');
  assert.equal(recent('/execute').port, 1113);
  files.delete(path.join(a, 'luancher-bridge-42.json'));
  await command('resetGame');
  assert.match(alerts.at(-1), /Choose instance/);
  picks.push(/Automatic selection/);
  await command('pickInstance');
  const external = await open(path.join(home, 'outside.mlua'), 'print(17)');
  await command('runFile');
  assert.equal(recent('/eval').body.code, external.text);
  assert.match(alerts.at(-1), /outside scripts.*console.*Save in/i);
  await window.showTextDocument(doc);
  const oldText = doc.text;
  doc.text = 'wait(1)\nerror("late")';
  doc.isDirty = true;
  prefs.streamLog = false;
  runReply = { ok: true, execution: 31 };
  const row = { name: 'first.mlua', running: true, lastStatus: 'running', lastExecution: 31 };
  scriptRows = [row];
  await command('runFile');
  assert.equal(runtimeIssues.size, 0);
  Object.assign(row, { lastError: 'late', errorKind: 'callback', errorCount: 2, errorLine: 2 });
  await timer(1000)();
  await flush();
  const issue = runtimeIssues.get(doc.fileName)[0];
  const monitor = context.subscriptions.find(sub => sub.problems && sub.files);
  const target = monitor.files.get(doc.uri.toString()).game;
  monitor.clear(target, 'different.mlua');
  assert.equal(runtimeIssues.get(doc.fileName)[0], issue);
  assert.equal(issue.range.start.line, 1);
  assert.match(issue.message, /Callback.*still running.*2 errors\nlate/);
  const [errored] = await registered.tree.getChildren();
  assert.match(errored.description, /callback error line 2/);
  Object.assign(row, { lastError: 'fatal', lastStatus: 'error', errorKind: 'main', errorCount: 3, errorLine: 1 });
  await timer(1000)();
  await flush();
  assert.match(runtimeIssues.get(doc.fileName)[0].message, /Main script.*stopped.*3 errors\nfatal/);
  runReply = { ok: true, execution: 32 };
  await command('runFile');
  assert.equal(runtimeIssues.size, 0, 'old failure must not be attached to a rerun');
  runReply = { ok: false, running: false, error: 'fatal' };
  await command('runFile');
  await flush();
  assert.match(runtimeIssues.get(doc.fileName)[0].message, /fatal/);
  events.onDidChangeTextDocument.fire({ document: doc, contentChanges: [] });
  assert.equal(runtimeIssues.size, 0);
  doc.text = oldText;
  await doc.save();
  runReply = undefined;
  scriptRows = undefined;
  prefs.streamLog = true;
  await command('openDocs');
  assert.match(builtins.at(-1)[1].fsPath, /LUANCHER-FULL.md$/);
  await command('openGuide');
  assert.match(builtins.at(-1)[1].fsPath, /guide.md$/);
  picks.push(0, 0);
  for (const id of ['openLesson', 'openRecipe']) {
    await command(id);
    const example = window.activeTextEditor.document;
    assert.ok(example.isUntitled && example.text.length > 10);
    await command('runFile');
    assert.equal(recent('/eval').body.code, example.text);
    assert.match(alerts.at(-1), /Unsaved code.*console.*Save in/);
    assert.equal(recent('/eval').port, 1111);
  }
  picks.push(/Every tick/, /Empty script/);
  inputs.push('folder/new', 'folder/new');
  await command('newScript');
  const added = path.join(scripts, 'folder', 'new.mlua');
  assert.match(files.get(added), /Heartbeat/);
  for (const invalid of ['../test', '/etc', 'test/./a', 'foo:bar']) assert.ok(registered.validate(invalid), invalid);
  assert.equal(registered.validate('folder/new').severity, 2);
  await command('newScript');
  assert.match(files.get(added), /Heartbeat/);
  await command('setLanguage');
  assert.equal(docs.get(added).languageId, 'lua');
  await window.showTextDocument(doc);
  await command('toPython');
  const py = path.join(scripts, 'first.mpy');
  assert.match(files.get(py), /print/);
  await command('toLua'); // dismiss overwrite
  assert.equal(files.get(doc.fileName), 'print(1)');
  await open(path.join(scripts, 'second.mpy'), 'print(2)');
  await command('toLua');
  assert.match(files.get(path.join(scripts, 'second.mlua')), /print/);
  await window.showTextDocument(doc);
  await command('toBlocks');
  const block = path.join(scripts, 'first.mblock');
  assert.equal(files.get(block), doc.text);
  await command('openBlocks', Uri.file(block));
  assert.equal(builtins.at(-1)[2], 'luancher.blocks');
  await command('openAsText', Uri.file(block));
  assert.equal(builtins.at(-1)[2], 'default');
  const loads = [];
  let receive, close;
  const webview = { cspSource: 'mock', asWebviewUri: uri => uri,
    postMessage: m => loads.push(m), onDidReceiveMessage: fn => { receive = fn; } };
  const blockDoc = await workspace.openTextDocument(block);
  await registered.blocks.resolveCustomTextEditor(blockDoc, { webview, onDidDispose: fn => { close = fn; } });
  const scriptsInView = [...webview.html.matchAll(/src="file:([^"]+)"/g)];
  assert.equal(scriptsInView.length, 11);
  for (const [, asset] of scriptsInView) assert.ok(disk.existsSync(asset), asset);
  await receive({ type: 'ready' });
  assert.equal(loads[0].text, doc.text);
  allowEdit = false;
  const initialCalls = calls.length;
  await receive({ type: 'edit', text: 'print(2)' });
  await receive({ type: 'run' });
  assert.equal(calls.length, initialCalls);
  allowEdit = true;
  const editing = receive({ type: 'edit', text: 'print(3)' });
  await receive({ type: 'run' });
  await editing;
  assert.equal(files.get(block), 'print(3)');
  assert.equal(recent('/execute').body.name, 'first.mblock');
  await receive({ type: 'reset' });
  assert.equal(recent('/reset').body.name, 'first.mblock');
  close();

  await command('debugFile');
  const config = registered.debugConfig.resolveDebugConfiguration(null, {});
  assert.equal(config.program, registered.launch.program);
  const session = registered.factory.createDebugAdapterDescriptor().implementation;
  session.onDidSendMessage(event => dap.push(event));
  const send = async (command, args = {}) => {
    await session['on_' + command]({ command, seq: dap.length + 1 }, args);
    return dap.filter(e => e.command === command).at(-1);
  };
  assert.ok((await send('initialize')).body.supportsConditionalBreakpoints);
  assert.ok((await send('launch', config)).success);
  await send('setBreakpoints', { source: { path: doc.fileName }, breakpoints: [{ line: 2, condition: 'count > 1' }] });
  assert.equal(recent('/debug/breakpoints').body.lines[0].condition, 'count > 1');
  await send('configurationDone');
  await session.poll();
  assert.equal((await send('threads')).body.threads[0].name, 'first.mlua');
  assert.equal((await send('stackTrace')).body.stackFrames[1].line, 7);
  const [scope] = (await send('scopes', { frameId: 0 })).body.scopes;
  assert.equal((await send('variables', scope)).body.variables[0].value, '3');
  assert.deepEqual((await send('scopes', { frameId: 1 })).body.scopes, []);
  assert.equal((await send('evaluate')).success, false);
  fail = '/debug/command';
  assert.match((await send('next')).message, /Rejected/);
  fail = '';
  await send('stepIn');
  assert.equal(recent('/debug/command').body.command, 'step');
  paused = false;
  await session.poll();
  await send('disconnect');
  assert.equal(recent('/debug/clear').port, 1111);
  assert.equal(calls.at(-1).route, '/reset');
  // The Java bridge can answer debug/state while Execute is still waiting
  // for a breakpoint on the game thread. Simulate the five-second timeout
  // without sleeping or making a real network call.
  const { LuancherDebugSession } = load('./debugger');
  await require('./test_debug_sessions').exercise(LuancherDebugSession);
  const sent = [], replies = [];
  let timeout, finishStatus, stopId = 1;
  const delayed = new LuancherDebugSession({
    findBridge: () => ({ dir: a }), scriptName: () => 'first.mlua',
    request: async (_, method, route) => {
      sent.push(route);
      if (route === '/execute') return new Promise((resolve, reject) => { timeout = reject; });
      if (route === '/debug/state') return { paused: !!stopId, script: 'first.mlua', line: 1, id: stopId };
      if (route === '/status') return new Promise(resolve => { finishStatus = resolve; });
      return { ok: true };
    },
  });
  delayed.onDidSendMessage(event => replies.push(event));
  await delayed.on_launch({}, config);
  const launching = delayed.on_configurationDone({});
  await timer(250)();
  assert.ok(replies.some(e => e.event === 'stopped'));
  assert.ok(!sent.includes('/status'));
  timeout(new Error('The game did not answer in time'));
  await launching;
  assert.ok(!delayed.stopped);
  await delayed.on_continue({});
  stopId = 0;
  await delayed.poll();
  stopId = 2;
  await delayed.poll();
  assert.equal(delayed.paused.id, 2);
  finishStatus({ running: [] });
  await flush();
  assert.equal(delayed.idle, 0);
  await delayed.on_disconnect({});
  assert.equal(sent.at(-1), '/reset');
  const rejected = registered.factory.createDebugAdapterDescriptor().implementation;
  const previousResets = calls.filter(c => c.route === '/reset').length;
  await rejected.on_launch({}, { program: path.join(home, 'outside.lua') });
  await rejected.on_disconnect({});
  assert.equal(calls.filter(c => c.route === '/reset').length, previousResets);

  await command('play');
  assert.equal(recent('/play').body.id, 'A');
  await command('openInLauncher');
  assert.deepEqual(recent('/open').body, { id: 'A', name: 'first.mlua' });
  await command('focusLauncher');
  assert.equal(recent('/focus').port, 1110);
  picks.push(/Open the scripts/);
  await command('launcher');
  assert.equal(builtins.at(-1)[1].fsPath, scripts);

  mkdirSync(path.join(scripts, 'libraries'));
  const library = path.join(scripts, 'libraries', 'panels.lua');
  disk.writeFileSync(library, 'return {}');
  const source = 'local p = require("panels")\nlocal c = Color3.fromHex("#11AABB")\nServices.RunService.Heartbeat:Once(function() end)';
  const example = await open(path.join(scripts, 'colors.lua'), source);
  assert.equal(example.languageId, 'mlua');
  const outside = await open(path.join(home, 'outside.lua'), 'local p = require("panels")');
  assert.equal(outside.languageId, 'mlua');
  assert.equal(registered.Definition.provideDefinition(example, new Position(0, 20)).uri.fsPath, library);
  assert.ok(registered.DocumentSymbol.provideDocumentSymbols(example).some(s => s.name === 'Heartbeat'));
  assert.equal(registered.CodeLens.provideCodeLenses(example).length, 3);
  const [info] = registered.Color.provideDocumentColors(example);
  assert.match(registered.Color.provideColorPresentations(info.color, { document: example, range: info.range })[0].label, /#11AABB/);
  await window.showTextDocument(example);
  events.onDidChangeTextDocument.fire({ document: example, contentChanges: [{ text: '.', rangeLength: 0, range: new Range(2, 8, 2, 8) }] });
  await timer(30)();
  assert.equal(builtins.at(-1)[0], 'editor.action.triggerSuggest');
  events.onDidCloseTextDocument.fire(example);
  files.delete(path.join(home, 'launcher-link.json'));
  await timer(2000)();
  await command('play');
  assert.match(alerts.at(-1), /Start Luancher/);
  assert.deepEqual([...tested].sort(), declared);
  for (const entry of context.subscriptions) entry.dispose();
  extension.deactivate();
  console.log('Offline VS Code host: ' + tested.size + ' commands, two instances, providers, blocks, debugger and failure paths passed.');
}
module.exports = { run };
if (require.main === module) run().catch(error => { console.error(error); process.exitCode = 1; });
