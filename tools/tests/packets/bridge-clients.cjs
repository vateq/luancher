'use strict';
// Run the checked-in clients with in-memory dependencies. The only output is the wire
// requests for BoundaryChecks. No Electron, extension activation, discovery or sockets.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { EventEmitter } = require('node:events');
const target = { dir: path.resolve('virtual instance'), port: 32123, token: 'test-token', pid: 123 };
const name = "Światy/Δ #2 [a] + '🙂.MLUA";
const code = 'print("Łódź")\n-- ✓';
const fileName = path.join(target.dir, 'scripts', name);
const editor = { document: { fileName, getText: () => code }, selection: { isEmpty: false } };
const vscode = {
  EventEmitter: class { fire() {} }, Uri: class {},
  window: { activeTextEditor: editor, showInputBox: () => code, setStatusBarMessage() {}, showErrorMessage: assert.fail },
  workspace: { getConfiguration: () => ({ get: () => true }) },
};
const wires = [], sites = new Set();
let rejectPoints = false;

function request(opts, receive) {
  const stack = new Error().stack;
  const site = [...sites].find(s => stack.includes(s + ':'));
  if (site) sites.delete(site);
  const req = new EventEmitter(), chunks = [];
  req.write = chunk => chunks.push(Buffer.from(chunk));
  req.end = chunk => {
    if (chunk != null && typeof chunk !== "function") req.write(chunk);
    const body = Buffer.concat(chunks);
    const headers = { Host: opts.host + ':' + opts.port, ...opts.headers };
    assert.equal(Number(headers['Content-Length'] || 0), body.length);
    const first = opts.method + ' ' + opts.path + ' HTTP/1.1';
    const head = [first, ...Object.entries(headers).map(([k, v]) => k + ': ' + v), '', ''].join('\r\n');
    wires.push(Buffer.concat([Buffer.from(head), body]).toString('base64'));
    const res = new EventEmitter();
    res.complete = true;
    res.setEncoding = () => {};
    res.statusCode = 200;
    let data = { ok: true, execution: 42, running: [name], entries: [], next: 1, paused: false };
    if (opts.path === '/scripts') data = [];
    if (opts.path === '/debug/profile') {
      if (!JSON.parse(body).name) {
        res.statusCode = 400;
        data = { error: 'Expected a string in name' };
      } else data = { Name: name, Execution: 42, Enabled: true, Callbacks: [] };
    }
    if (opts.path === '/debug/breakpoints' && rejectPoints) {
      rejectPoints = false;
      res.statusCode = 400;
      data = { error: 'Simulated rejected update' };
    }
    receive(res);
    res.emit('data', JSON.stringify(data));
    res.emit('end');
  };
  return req;
}

function client(file, expose = '') {
  const module = { exports: {} };
  const mocks = {
    http: { request }, path, vscode, os: {}, vm: {},
    fs: { readFileSync: () => JSON.stringify(target), readdirSync: () => ['luancher-bridge-123.json'] },
    './assist': {}, './launcher': {}, './api-assist': { buildIndex: () => ({}) },
    './run-on-save': { createSaveRuns: () => ({ saveBeforeRun: () => true }) },
  };
  const source = fs.readFileSync(file, 'utf8');
  // Fail when a new call site has no scenario, even if its route already has one.
  source.split('\n').forEach((line, i) => {
    if (/\brequest\([^,]*,\s*['"](?:POST|GET)['"]/.test(line)) sites.add(file + ':' + (i + 1));
  });
  vm.runInNewContext(source + '\n' + expose, {
    module, Buffer, target, process: { kill(pid, signal) { assert.equal(pid, target.pid); assert.equal(signal, 0); } },
    require(key) { assert.ok(Object.hasOwn(mocks, key), 'Unexpected client dependency ' + key); return mocks[key]; },
    setTimeout() {}, setInterval() {}, clearInterval() {},
  }, { filename: file });
  return module.exports;
}

async function main() {
  const app = client('launcher-app/main/bridge.js');
  const dir = target.dir;
  await app.status(dir);
  await app.scripts(dir);
  await app.logs(dir, 23);
  await app.evalCode(dir, code);
  await app.run(dir, name);
  await app.reset(dir);
  await app.debugState(dir);
  await app.debugBreakpoints(dir, name, [4, { line: 12, condition: 'hp <= 5' }]);
  await app.debugCommand(dir, 'step');
  const run = await app.profileRun(dir, name);
  await app.profileRead(dir, name, run.pid, run.execution);

  const ext = client('vscode-luancher/extension.js', `
    findBridge = () => target;
    output = { show() {} };
    status = {};
    module.exports = { runFile, runSelection, resetGame, runScriptByName, evalPrompt, evalCode, tick,
                       ScriptsProvider, findBridge, request, scriptName };
  `);
  await ext.runFile();
  editor.document.isUntitled = true;
  await ext.runFile();
  await ext.runSelection();
  await ext.evalPrompt();
  await ext.evalCode(code);
  await ext.runScriptByName({ scriptName: name });
  await ext.tick();
  await new ext.ScriptsProvider().getChildren();
  await ext.resetGame();
  const { LuancherDebugSession } = client('vscode-luancher/debugger.js');
  const debug = new LuancherDebugSession(ext);
  await debug.on_launch({}, { program: fileName });
  const points = { source: { path: fileName }, breakpoints: [{ line: 3 }, { line: 7, condition: ' x == 2 ' }] };
  await debug.on_setBreakpoints({}, points);
  rejectPoints = true;
  await debug.on_setBreakpoints({}, points);
  await debug.on_configurationDone({});
  await debug.poll();
  await debug.on_continue({});
  await debug.stop(true);
  assert.deepEqual([...sites], [], 'Missing client request coverage: ' + [...sites].join(', '));
  assert.ok(wires.length > 0);
  const output = wires.join('\n') + '\n';
  if (process.argv[2]) fs.writeFileSync(process.argv[2], output);
  else process.stdout.write(output);
}
main().catch(e => { console.error(e); process.exitCode = 1; });
