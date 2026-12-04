'use strict';
// Luancher Lua for VS Code: completions and hovers for the Luancher API, and running code in the game through the
// mod's local bridge (127.0.0.1 + a random token from <instance>/luancher-bridge.json, see Bridge.java).
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');
const http = require('http');
const os = require('os');
const vm = require('vm');
const assist = require('./assist');
const launcher = require('./launcher');

// ---- Lua <-> Python translation (the launcher's own translators, loaded once into a sandbox)
let translator = null;
function getTranslator(context) {
  if (translator) return translator;
  const sandbox = {};
  sandbox.window = sandbox;
  vm.createContext(sandbox);
  for (const f of ['luaparse.js', 'lua2py.js', 'py2lua.js']) {
    vm.runInContext(fs.readFileSync(path.join(context.extensionPath, 'translate', f), 'utf8'), sandbox, { filename: f });
  }
  translator = sandbox.CodeTranslate;
  return translator;
}

// Translate the open script: Lua -> Python (PyCode) or Python -> Lua. The result opens next to it as a new file
// (my_script.lua -> my_script.py); the old file stays until you delete it.
async function translateFile(context, to) {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return;
  const doc = ed.document;
  const from = doc.languageId === 'python' || doc.languageId === 'mpy' || /\.m?py$/i.test(doc.fileName) ? 'python' : 'lua';
  if (from === to) return;
  if (/\.(blocks\.lua|mblock|block)$/i.test(doc.fileName)) return;
  let out;
  try {
    const T = getTranslator(context);
    out = to === 'python' ? T.luaToPy(doc.getText()) : T.pyToLua(doc.getText());
  } catch (e) {
    const msg = String(e && e.message || e).replace(/^\[(\d+):(\d+)\]/, 'line $1:');
    vscode.window.showErrorMessage(`Luancher: could not translate to ${to === 'python' ? 'Python' : 'Lua'}: ${msg}. Fix it first.`);
    return;
  }
  if (doc.isUntitled) {
    const nd = await vscode.workspace.openTextDocument({ language: to === 'python' ? 'mpy' : 'mlua', content: out });
    await vscode.window.showTextDocument(nd, vscode.ViewColumn.Beside);
    return;
  }
  const base = doc.fileName.replace(/(\.blocks)?\.lua$|\.m?py$|\.mlua$/i, '');
  const m = /\.m(lua|py)$/i.test(doc.fileName);
  const file = base + (to === 'python' ? (m ? '.mpy' : '.py') : (m ? '.mlua' : '.lua'));
  if (fs.existsSync(file)) {
    const pick = await vscode.window.showWarningMessage(`${path.basename(file)} already exists. Replace it?`, { modal: true }, 'Replace');
    if (pick !== 'Replace') return;
  }
  fs.writeFileSync(file, out, 'utf8');
  const nd = await vscode.workspace.openTextDocument(file);
  await vscode.window.showTextDocument(nd, vscode.ViewColumn.Beside);
  vscode.window.setStatusBarMessage(`Luancher: translated to ${path.basename(file)}. Read it over: translation is a best effort`, 5000);
}

let output;
let status;
let execItem;
let resetItem;
let saveItem;
let logTimer = null;
let logSince = 0;
let lastBridge = null;
let treeTicks = 0;
let completions = [];
let examples = {};          // "Services.PlayerService.Jump" / "Block:Break" -> example code (data/api.json)
let diagnostics;
let scriptsTree;

// ---------------------------------------------------------------- instances and the bridge
function instancesRoot() {
  const l = launcher.readLink();
  if (l) return path.join(l.dir, 'instances');
  const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
  return path.join(process.env.LUANCHER_HOME || path.join(appData, 'Luancher'), 'instances');
}
const launcherInstanceDirs = () => launcher.instanceDirs();

// A running game writes luancher-bridge.json (and luancher-bridge-<pid>.json when two games share an instance).
function readBridge(dir) {
  let files = ['luancher-bridge.json'];
  try { files = files.concat(fs.readdirSync(dir).filter(n => /^luancher-bridge-\d+\.json$/.test(n))); } catch { return null; }
  for (const f of files) {
    try {
      const b = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
      if (b.pid) { try { process.kill(b.pid, 0); } catch (e) { if (e.code !== 'EPERM') continue; } }
      if (b.port && b.token) return { ...b, dir };
    } catch { /* half written or gone */ }
  }
  return null;
}

/** The instance folder that contains `file` (…/instances/<id>/scripts/…), or null. */
function instanceOfFile(file) {
  if (!file) return null;
  let d = path.dirname(file);
  for (let i = 0; i < 8 && d !== path.dirname(d); i++) {
    if (path.basename(d) === 'scripts' && fs.existsSync(path.join(path.dirname(d), 'mods'))) return path.dirname(d);
    d = path.dirname(d);
  }
  return null;
}

function findBridge(file) {
  const configured = vscode.workspace.getConfiguration('luancher').get('instanceDir');
  if (configured) return readBridge(configured);
  const own = instanceOfFile(file);
  if (own) { const b = readBridge(own); if (b) return b; }
  // the launcher's selected instance first, then every instance it knows, then the instances folder
  for (const dir of launcherInstanceDirs()) { const b = readBridge(dir); if (b) return b; }
  try {
    const root = instancesRoot();
    for (const id of fs.readdirSync(root)) {
      const b = readBridge(path.join(root, id));
      if (b) return b;
    }
  } catch { /* no launcher data */ }
  return null;
}

function request(bridge, method, route, body) {
  const payload = body ? Buffer.from(JSON.stringify(body)) : null;
  return new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1', port: bridge.port, path: route, method, timeout: 7000,
      headers: { 'X-Luancher-Token': bridge.token, 'Content-Type': 'application/json', ...(payload ? { 'Content-Length': payload.length } : {}) },
    }, res => {
      let data = '';
      res.setEncoding('utf8');
      res.on('data', d => { data += d; });
      res.on('end', () => {
        try {
          const json = JSON.parse(data || '{}');
          if (res.statusCode >= 400 || json.error) reject(new Error(json.error || 'HTTP ' + res.statusCode)); else resolve(json);
        } catch (e) { reject(e); }
      });
    });
    req.on('timeout', () => req.destroy(new Error('The game did not answer in time')));
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

function needBridge(file) {
  const b = findBridge(file);
  if (!b) {
    launcher.offerPlay('Luancher: the game is not running.');
    return null;
  }
  return b;
}

// ---------------------------------------------------------------- commands
const isPy = doc => doc.languageId === 'python' || doc.languageId === 'mpy' || /\.m?py$/i.test(doc.fileName);

/** The script's name in the game (path inside the instance's scripts folder), or null for a file elsewhere. */
function scriptName(file, b) {
  if (!file || !b) return null;
  const rel = path.relative(path.join(b.dir, 'scripts'), file);
  if (!rel || rel.startsWith('..') || path.isAbsolute(rel)) return null;
  return rel.split(path.sep).join('/');
}

async function runFile(uri) {
  let doc;
  if (uri instanceof vscode.Uri) doc = await vscode.workspace.openTextDocument(uri);
  else {
    const ed = vscode.window.activeTextEditor;
    if (ed) doc = ed.document;
    else {
      const tab = vscode.window.tabGroups && vscode.window.tabGroups.activeTabGroup.activeTab;
      if (tab && tab.input && tab.input.uri) doc = await vscode.workspace.openTextDocument(tab.input.uri);
    }
  }
  if (!doc) return;
  const b = needBridge(doc.fileName);
  if (!b) return;
  if (doc.isDirty) await doc.save();
  showLog(false);
  const scripts = path.join(b.dir, 'scripts');
  const rel = path.relative(scripts, doc.fileName);
  try {
    if (!doc.isUntitled && !rel.startsWith('..') && !path.isAbsolute(rel)) {
      const name = rel.split(path.sep).join('/');
      const r = await request(b, 'POST', '/execute', { name });
      if (r.ok === false) throw new Error(r.error || 'could not run');
      status.text = '$(play) ' + name;
      vscode.window.setStatusBarMessage('Luancher: ' + name + ' is running in game', 3000);
    } else {
      // A file outside the instance: run its text in the console state (like the F9 console).
      const code = isPy(doc) ? getTranslator(extContext).pyToLua(doc.getText()) : doc.getText();
      await request(b, 'POST', '/eval', { code });
      vscode.window.setStatusBarMessage('Luancher: code sent to the game console', 3000);
    }
  } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function runSelection() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return;
  let code = ed.selection.isEmpty ? ed.document.lineAt(ed.selection.active.line).text : ed.document.getText(ed.selection);
  // the game console runs Lua: Python is translated first
  if (isPy(ed.document)) {
    try { code = getTranslator(extContext).pyToLua(code); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + (e.message || e)); return; }
  }
  const b = needBridge(ed.document.fileName);
  if (!b) return;
  showLog(false);
  try { await request(b, 'POST', '/eval', { code }); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function resetGame() {
  const b = needBridge(vscode.window.activeTextEditor && vscode.window.activeTextEditor.document.fileName);
  if (!b) return;
  try { await request(b, 'POST', '/reset'); status.text = '$(plug) Luancher'; vscode.window.setStatusBarMessage('Luancher: reset (code ended, game changes undone)', 3000); }
  catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function pickInstance() {
  let ids = [];
  try { ids = fs.readdirSync(instancesRoot()).filter(id => fs.existsSync(path.join(instancesRoot(), id, 'scripts'))); } catch { /* none */ }
  if (!ids.length) { vscode.window.showWarningMessage('Luancher: no instances found in ' + instancesRoot()); return; }
  const items = ids.map(id => ({ label: id, description: readBridge(path.join(instancesRoot(), id)) ? 'running' : '', dir: path.join(instancesRoot(), id) }));
  const pick = await vscode.window.showQuickPick(items, { placeHolder: 'Open the scripts folder of which instance?' });
  if (!pick) return;
  const choice = await vscode.window.showQuickPick(['Open scripts folder', 'Use for Run (setting luancher.instanceDir)'], { placeHolder: pick.label });
  if (choice === 'Open scripts folder') vscode.commands.executeCommand('vscode.openFolder', vscode.Uri.file(path.join(pick.dir, 'scripts')), true);
  else if (choice) vscode.workspace.getConfiguration('luancher').update('instanceDir', pick.dir, vscode.ConfigurationTarget.Global);
}

function showLog(focus = true) { output.show(!focus); }

// ---------------------------------------------------------------- log streaming and status bar
async function tick() {
  const ed = vscode.window.activeTextEditor;
  const b = findBridge(ed && ed.document.fileName);
  if (!b) {
    status.text = '$(circle-slash) Luancher';
    status.tooltip = 'The game is not running';
    if (lastBridge && scriptsTree) scriptsTree.refresh();
    lastBridge = null;
    return;
  }
  status.text = '$(plug) Luancher';
  status.tooltip = 'Connected to the game (' + path.basename(b.dir) + '). F5 runs the current file.';
  if (!lastBridge || lastBridge.token !== b.token) { logSince = 0; lastBridge = b; if (scriptsTree) scriptsTree.refresh(); }
  else if (scriptsTree && ++treeTicks % 5 === 0) scriptsTree.refresh();
  if (!vscode.workspace.getConfiguration('luancher').get('streamLog')) return;
  try {
    const r = await request(b, 'GET', '/logs?since=' + logSince);
    if (logSince === 0 && r.entries.length > 200) r.entries = r.entries.slice(-200);
    for (const e of r.entries) output.appendLine(`${e.time} ${e.level === 'info' ? '' : e.level.toUpperCase() + ' '}[${e.source}] ${e.text}`);
    logSince = r.next;
  } catch { /* game busy */ }
}

// ---------------------------------------------------------------- completions, hovers and signatures
function loadCompletions(context) {
  try {
    const text = fs.readFileSync(path.join(context.extensionPath, 'data', 'completions.txt'), 'utf8');
    completions = text.split('\n').map(r => r.trim()).filter(r => r && !r.startsWith('#')).map(r => {
      const bar = r.indexOf('|');
      const p = bar < 0 ? r : r.slice(0, bar);
      const detail = bar < 0 ? '' : r.slice(bar + 1);
      const cut = Math.max(p.lastIndexOf('.'), p.lastIndexOf(':'));
      return { path: p, key: p.replace(/:/g, '.'), parent: cut < 0 ? '' : p.slice(0, cut + 1).replace(/:$/, '.'), label: p.slice(cut + 1), detail, fn: detail.startsWith('(') };
    });
  } catch { completions = []; }
  examples = {};
  try {
    const api = JSON.parse(fs.readFileSync(path.join(context.extensionPath, 'data', 'api.json'), 'utf8'));
    for (const s of api.services) for (const it of s.items) if (it.example) examples['Services.' + s.name + '.' + it.name] = it.example;
    for (const c of api.classes) for (const it of c.items) if (it.example) examples[c.name + it.sep + it.name] = it.example;
  } catch { /* no examples */ }
}

function exampleFor(c) {
  return examples[c.path] || examples[c.key] || null;
}

// ---------------------------------------------------------------- diagnostics: unknown services and functions
function lint(doc) {
  if ((!['lua', 'mlua', 'mblock', 'mpy'].includes(doc.languageId) && !(doc.languageId === 'python' && /[\\/]scripts[\\/]/.test(doc.fileName))) || !completions.length) return;
  if (!vscode.workspace.getConfiguration('luancher').get('diagnostics', true)) { diagnostics.delete(doc.uri); return; }
  const keys = new Set(completions.map(c => c.key.toLowerCase()));
  const out = [];
  const blank = m => m.replace(/[^\n]/g, ' ');
  // Comments and strings are not checked (examples in them may name anything).
  const clean = doc.getText()
    .replace(/--\[(=*)\[[\s\S]*?\]\1\]/g, blank)
    .replace(/--[^\n]*/g, blank)
    .replace(/\[(=*)\[[\s\S]*?\]\1\]/g, blank)
    .replace(/"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'/g, blank);
  const re = /\b(Services|Enum)((?:[.:][A-Za-z_]\w*)+)/g;
  let m;
  while ((m = re.exec(clean))) {
    const parts = (m[1] + m[2]).split(/[.:]/);
    // Services.X.Y (and Services.X.Table.Fn) are checked; deeper parts are values the API returns. Enum.X only.
    const depth = m[1] === 'Enum' ? 2 : 4;
    for (let i = 2; i <= Math.min(parts.length, depth); i++) {
      const key = parts.slice(0, i).join('.').toLowerCase();
      if (keys.has(key)) continue;
      const parent = parts.slice(0, i - 1).join('.');
      // A child of something that is not a table of functions (a value, a signal) is not ours to check.
      if (i === 4 && !completions.some(c => c.parent.toLowerCase() === (parent + '.').toLowerCase())) break;
      const start = doc.positionAt(m.index + parent.length + 1);
      const end = doc.positionAt(m.index + parent.length + 1 + parts[i - 1].length);
      const near = completions.filter(c => c.parent.toLowerCase() === (parent + '.').toLowerCase())
        .map(c => c.label).filter(l => l.toLowerCase().startsWith(parts[i - 1].slice(0, 3).toLowerCase())).slice(0, 4);
      const d = new vscode.Diagnostic(new vscode.Range(start, end),
        parts.slice(0, i).join('.') + ' is not in the Luancher API' + (near.length ? ' (did you mean ' + near.join(', ') + '?)' : ''),
        vscode.DiagnosticSeverity.Warning);
      d.source = 'Luancher';
      out.push(d);
      break;
    }
  }
  diagnostics.set(doc.uri, out);
}

// ---------------------------------------------------------------- the Scripts view (Explorer > Luancher scripts)
class ScriptsProvider {
  constructor() { this._ev = new vscode.EventEmitter(); this.onDidChangeTreeData = this._ev.event; }
  refresh() { this._ev.fire(); }
  getTreeItem(e) { return e; }
  async getChildren() {
    const ed = vscode.window.activeTextEditor;
    const b = findBridge(ed && ed.document.fileName);
    if (!b) {
      const i = new vscode.TreeItem('The game is not running');
      i.description = 'start an instance from Luancher';
      i.iconPath = new vscode.ThemeIcon('circle-slash');
      return [i];
    }
    let list = [];
    try { list = await request(b, 'GET', '/scripts'); } catch (e) {
      const i = new vscode.TreeItem('The game is busy');
      i.description = e.message;
      return [i];
    }
    return list.map(s => {
      const i = new vscode.TreeItem(s.name);
      i.description = s.running ? 'running' + (s.executions > 1 ? ' x' + s.executions : '') : '';
      if (s.running) i.iconPath = new vscode.ThemeIcon('debug-start', new vscode.ThemeColor('charts.green'));
      i.contextValue = 'luancherScript';
      i.scriptName = s.name;
      i.resourceUri = vscode.Uri.file(path.join(b.dir, 'scripts', s.name));
      i.command = { command: 'vscode.open', title: 'Open', arguments: [i.resourceUri] };
      i.tooltip = path.join(b.dir, 'scripts', s.name);
      return i;
    });
  }
}

async function runScriptByName(item) {
  if (!item || !item.scriptName) return;
  const b = needBridge(item.resourceUri && item.resourceUri.fsPath);
  if (!b) return;
  try {
    const r = await request(b, 'POST', '/execute', { name: item.scriptName });
    if (r.ok === false) throw new Error(r.error || 'could not run');
    showLog(false);
    setTimeout(() => scriptsTree.refresh(), 400);
  } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function evalPrompt() {
  const code = await vscode.window.showInputBox({ prompt: 'Lua code to run in the game (like the F9 console or /run in chat)', placeHolder: 'print(Services.PlayerService.GetPosition())' });
  if (!code) return;
  const b = needBridge(vscode.window.activeTextEditor && vscode.window.activeTextEditor.document.fileName);
  if (!b) return;
  showLog(false);
  try { await request(b, 'POST', '/eval', { code }); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

/** The scripts folder of the running instance, or of an instance the user picks. */
async function scriptsDir() {
  const ed = vscode.window.activeTextEditor;
  const b = findBridge(ed && ed.document.fileName);
  if (b) return path.join(b.dir, 'scripts');
  const own = ed && instanceOfFile(ed.document.fileName);
  if (own) return path.join(own, 'scripts');
  let ids = [];
  try { ids = fs.readdirSync(instancesRoot()).filter(id => fs.existsSync(path.join(instancesRoot(), id, 'scripts'))); } catch { /* none */ }
  if (!ids.length) { vscode.window.showWarningMessage('Luancher: no instances found in ' + instancesRoot()); return null; }
  const pick = ids.length === 1 ? ids[0] : await vscode.window.showQuickPick(ids, { placeHolder: 'Instance for the new script' });
  return pick ? path.join(instancesRoot(), pick, 'scripts') : null;
}

async function debugFile() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return;
  if (ed.document.isDirty) await ed.document.save();
  vscode.debug.startDebugging(vscode.workspace.getWorkspaceFolder(ed.document.uri), {
    type: 'luancher', request: 'launch', name: 'Run in Minecraft', program: ed.document.fileName,
  });
}

// Lua -> blocks: a .mblock file next to it with the same Lua; the block editor offers to make blocks from it.
async function toBlocks() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return;
  const doc = ed.document;
  const file = doc.fileName.replace(/\.m?lua$/i, '') + '.mblock';
  if (fs.existsSync(file)) {
    const pick = await vscode.window.showWarningMessage(`${path.basename(file)} already exists. Replace it?`, { modal: true }, 'Replace');
    if (pick !== 'Replace') return;
  }
  fs.writeFileSync(file, doc.getText(), 'utf8');
  await vscode.commands.executeCommand('vscode.openWith', vscode.Uri.file(file), 'luancher.blocks');
}

async function evalCode(code) {
  const b = needBridge(vscode.window.activeTextEditor && vscode.window.activeTextEditor.document.fileName);
  if (!b) return;
  showLog(false);
  try { await request(b, 'POST', '/eval', { code }); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

// What the script's variables are: `local ps = Services.PlayerService` makes `ps.` complete like
// `Services.PlayerService.`, `local b = Create("TextButton")` makes `b.` complete UI properties, and so on.
const RETURNS = [
  [/BossBarService[.:]Create\s*\(/, 'BossBar'],
  [/(?:InstanceService\.|\b)Create\s*\(|:Clone\s*\(|:FindFirstChild\w*\s*\(|:WaitForChild\s*\(/, 'Inst'],
  [/Blocks[.:](?:GetBlock|GetTargetBlock|FindNearest)\s*\(|Blocks\.Target\b/, 'Block'],
  [/\b(?:GetTarget|GetNearest|GetEntity|GetNearestPlayer|GetPlayer)\s*\(|Entities\.Target\b/, 'Entity'],
  [/\b(?:GetItem|FindItem|GetHeldItem|GetSelectedItem)\s*\(/, 'Item'],
];
const LIST_OF = [
  [/Entities|GetEntities|GetPlayers|Players[.:]GetChildren|GetLiving/, 'Entity'],
  [/Inventory|FindItems|GetInventory|GetItems/, 'Item'],
  [/Blocks|FindBlocks|GetBlocksInRadius|GetDeleted/, 'Block'],
  [/UserInterface|GetChildren|GetDescendants/, 'Inst'],
];
// "a, f(b, c), {d, e}" -> ["a", "f(b, c)", "{d, e}"]
function splitTop(s) {
  const out = [];
  let depth = 0, cur = '', quote = null;
  for (const ch of s) {
    if (quote) { cur += ch; if (ch === quote) quote = null; continue; }
    if (ch === '"' || ch === "'") quote = ch;
    else if ('([{'.includes(ch)) depth++;
    else if (')]}'.includes(ch)) depth--;
    else if (ch === ',' && depth === 0) { out.push(cur); cur = ''; continue; }
    cur += ch;
  }
  out.push(cur);
  return out;
}

function scanTypes(doc) {
  const types = {};
  const text = doc.getText();
  let m;
  // `local s = Services.PlayerService` and `local ps, es = Services.PlayerService, Services.EntityService`
  const assign = /(?:^|[\n;])[ \t]*(?:local[ \t]+)?([A-Za-z_]\w*(?:[ \t]*,[ \t]*[A-Za-z_]\w*)*)[ \t]*=(?!=)[ \t]*([^\n]+)/g;
  while ((m = assign.exec(text))) {
    const names = m[1].split(',').map(s => s.trim());
    const values = splitTop(m[2].replace(/--.*$/, '').replace(/\r/g, '').trim());
    names.forEach((name, i) => {
      const rhs = (values[i] || '').trim();
      if (!rhs) return;
      const known = RETURNS.find(([re]) => re.test(rhs));
      if (known) { types[name] = known[1]; return; }
      const plain = rhs.match(/^([A-Za-z_][\w.:]*)$/);
      if (plain && plain[1] !== name) types[name] = plain[1].replace(/:/g, '.');
    });
  }
  const loop = /for[ \t]+[A-Za-z_]\w*[ \t]*,[ \t]*([A-Za-z_]\w*)[ \t]+in[ \t]+([^\n]+?)[ \t]+do/g;
  while ((m = loop.exec(text))) {
    for (const [re, t] of LIST_OF) if (re.test(m[2])) { types[m[1]] = t; break; }
  }
  return types;
}
function resolvePath(p, types) {
  for (let i = 0; i < 4; i++) {
    const first = p.split('.')[0];
    const t = types[first];
    if (!t || t === first) break;
    p = t + p.slice(first.length);
  }
  return p;
}

// Members every object kind has, for a variable whose kind is not known (`for _, x in pairs(list) do x:`).
const OBJECT_KINDS = ['Inst.', 'Block.', 'Entity.', 'Item.'];
const KNOWN_ROOTS = /^(Services|Enum|game|string|table|math|os|coroutine|Color3|Vector3|Vector2|UDim2|UDim)\./;

const completionProvider = {
  provideCompletionItems(doc, pos) {
    const line = doc.lineAt(pos.line).text.slice(0, pos.character);
    const libs = assist.requireItems(doc, line, instanceOfFile, launcherInstanceDirs);
    if (libs) return libs;
    if (assist.inStringOrComment(line, line.length, isPy(doc))) return [];
    const m = line.match(/[A-Za-z_][A-Za-z0-9_.:]*$/) || line.match(/["')\]][.:]\w*$/);
    const prefix = m ? m[0] : '';
    const cut = Math.max(prefix.lastIndexOf('.'), prefix.lastIndexOf(':'));
    let parent = cut < 0 ? '' : prefix.slice(0, cut + 1).replace(/:$/, '.');
    const types = parent ? scanTypes(doc) : null;
    if (parent && /^\w/.test(parent)) parent = resolvePath(parent.slice(0, -1).replace(/:/g, '.'), types) + '.';
    const seen = new Set();
    const items = [];
    const parents = [parent.toLowerCase()];
    const unknownVar = parent && /^\w/.test(parent) && !KNOWN_ROOTS.test(parent) && !completions.some(c => c.parent.toLowerCase() === parent.toLowerCase());
    if (unknownVar && !/^[A-Z]/.test(parent)) parents.push(...OBJECT_KINDS.map(p => p.toLowerCase()));
    for (const c of completions) {
      if (!parents.includes(c.parent.toLowerCase()) || seen.has(c.label)) continue;
      seen.add(c.label);
      const item = new vscode.CompletionItem(c.label, c.fn ? vscode.CompletionItemKind.Method
        : /^event/.test(c.detail) ? vscode.CompletionItemKind.Event
        : c.parent === '' ? vscode.CompletionItemKind.Module : vscode.CompletionItemKind.Property);
      item.detail = c.path + (c.fn ? (c.detail.match(/^\([^)]*\)/) || ['()'])[0] : '');
      const doc0 = new vscode.MarkdownString(c.detail.replace(/^\([^)]*\)\s*/, '') || c.path);
      const ex = exampleFor(c);
      if (ex) doc0.appendCodeblock(ex, 'lua');
      item.documentation = doc0;
      if (c.fn) item.insertText = new vscode.SnippetString(c.label + '($0)');
      if (parents.length > 1) item.sortText = 'z' + c.label;   // guesses go after the sure ones
      items.push(item);
    }
    // the language itself: keywords, string / table / math …, and the names in this file
    for (const it of assist.languageItems(doc, parent, line, unknownVar || /^["')\]]/.test(parent))) {
      const label = typeof it.label === 'string' ? it.label : it.label.label;
      if (!seen.has(label)) { seen.add(label); items.push(it); }
    }
    if (!parent) {
      const word = (line.match(/\w*$/) || [''])[0];
      for (const it of assist.documentNames(doc, word)) if (!seen.has(it.label)) { seen.add(it.label); items.push(it); }
    }
    return items;
  },
};

function lookup(word, doc) {
  const key = resolvePath(word.replace(/:/g, '.'), scanTypes(doc));
  return completions.find(c => c.key === key)
    || completions.find(c => key.endsWith('.' + c.label) && c.key.endsWith(key.split('.').slice(-2).join('.')));
}

const hoverProvider = {
  provideHover(doc, pos) {
    const range = doc.getWordRangeAtPosition(pos, /[A-Za-z_][A-Za-z0-9_.:]*/);
    if (!range) return null;
    // Only up to the part under the cursor: hovering PlayerService in Services.PlayerService.SetSpeed shows the service.
    const full = doc.getText(range);
    const rest = full.slice(pos.character - range.start.character).search(/[.:]/);
    const word = rest < 0 ? full : full.slice(0, pos.character - range.start.character + rest);
    const hit = lookup(word, doc);
    if (!hit) return null;
    const sig = '`' + hit.path + (hit.fn ? (hit.detail.match(/^\([^)]*\)/) || ['()'])[0] : '') + '`';
    const md = new vscode.MarkdownString(sig + '\n\n' + hit.detail.replace(/^\([^)]*\)\s*/, ''));
    const ex = exampleFor(hit);
    if (ex) { md.appendMarkdown('\n\n**Example**'); md.appendCodeblock(ex, 'lua'); }
    md.appendMarkdown('\n\n[Luancher guide](command:luancher.openGuide) · [API reference](command:luancher.openDocs)');
    md.isTrusted = true;
    return new vscode.Hover(md);
  },
};

const signatureProvider = {
  provideSignatureHelp(doc, pos) {
    const text = doc.getText(new vscode.Range(new vscode.Position(Math.max(0, pos.line - 20), 0), pos));
    let depth = 0;
    let commas = 0;
    for (let i = text.length - 1; i >= 0; i--) {
      const ch = text[i];
      if (ch === ')' || ch === '}' || ch === ']') depth++;
      else if (ch === '(' || ch === '{' || ch === '[') {
        if (depth > 0) { depth--; continue; }
        if (ch !== '(') return null;
        const name = text.slice(0, i).match(/([A-Za-z_][\w.:]*)\s*$/);
        if (!name) return null;
        const hit = lookup(name[1], doc);
        if (!hit || !hit.fn) return null;
        const params = (hit.detail.match(/^\(([^)]*)\)/) || ['', ''])[1];
        const sig = new vscode.SignatureInformation(hit.path + '(' + params + ')',
          new vscode.MarkdownString(hit.detail.replace(/^\([^)]*\)\s*/, '')));
        sig.parameters = params.split(',').map(p => p.trim()).filter(Boolean).map(p => new vscode.ParameterInformation(p));
        const help = new vscode.SignatureHelp();
        help.signatures = [sig];
        help.activeSignature = 0;
        help.activeParameter = Math.min(commas, Math.max(0, sig.parameters.length - 1));
        return help;
      } else if (ch === ',' && depth === 0) commas++;
    }
    return null;
  },
};

function openDoc(context, file) {
  return vscode.commands.executeCommand('markdown.showPreview', vscode.Uri.file(path.join(context.extensionPath, 'data', file)));
}

let extContext = null;
function activate(context) {
  extContext = context;
  output = vscode.window.createOutputChannel('Luancher');
  // Status bar, bottom left: connection (click = choose instance), Execute, Reset.
  status = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 52);
  status.command = 'luancher.pickInstance';
  status.show();
  execItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 51);
  execItem.text = '$(play) Execute';
  execItem.tooltip = 'Run the open file in the game (F5). Ctrl+Enter runs the selection.';
  execItem.command = 'luancher.runFile';
  execItem.show();
  resetItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 50);
  resetItem.text = '$(debug-restart) Reset';
  resetItem.tooltip = 'End all running code and undo its game changes (the End key in game)';
  resetItem.command = 'luancher.resetGame';
  resetItem.show();
  loadCompletions(context);
  diagnostics = vscode.languages.createDiagnosticCollection('luancher');
  scriptsTree = new ScriptsProvider();
  let lintTimer = null;
  const lintSoon = doc => { clearTimeout(lintTimer); lintTimer = setTimeout(() => lint(doc), 400); };
  vscode.workspace.textDocuments.forEach(lint);
  context.subscriptions.push(
    diagnostics,
    vscode.window.registerTreeDataProvider('luancherScripts', scriptsTree),
    vscode.commands.registerCommand('luancher.refreshScripts', () => scriptsTree.refresh()),
    vscode.commands.registerCommand('luancher.runScript', runScriptByName),
    vscode.commands.registerCommand('luancher.evalPrompt', evalPrompt),
    vscode.commands.registerCommand('luancher.debugFile', debugFile),
    vscode.commands.registerCommand('luancher.toBlocks', toBlocks),
    vscode.workspace.onDidOpenTextDocument(lint),
    vscode.workspace.onDidChangeTextDocument(e => lintSoon(e.document)),
    vscode.workspace.onDidCloseTextDocument(d => diagnostics.delete(d.uri)),
  );
  context.subscriptions.push(
    output, status, execItem, resetItem,
    vscode.commands.registerCommand('luancher.runFile', runFile),
    vscode.commands.registerCommand('luancher.runSelection', runSelection),
    vscode.commands.registerCommand('luancher.resetGame', resetGame),
    vscode.commands.registerCommand('luancher.showLog', () => showLog(true)),
    vscode.commands.registerCommand('luancher.pickInstance', pickInstance),
    vscode.commands.registerCommand('luancher.openDocs', () => openDoc(context, 'LUA-API.md')),
    vscode.commands.registerCommand('luancher.openGuide', () => openDoc(context, 'guide.md')),
    vscode.languages.registerCompletionItemProvider(LANGS, completionProvider, '.', ':'),
    vscode.languages.registerHoverProvider(LANGS, hoverProvider),
    vscode.languages.registerSignatureHelpProvider(LANGS, signatureProvider, '(', ','),
    vscode.commands.registerCommand('luancher.toPython', () => translateFile(context, 'python')),
    vscode.commands.registerCommand('luancher.toLua', () => translateFile(context, 'lua')),
  );
  saveItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 49);
  saveItem.text = '$(sync) Run on save';
  saveItem.tooltip = 'Scripts run in the game every time you save them. Click to turn it off.';
  saveItem.command = 'luancher.toggleRunOnSave';
  const showSave = () => vscode.workspace.getConfiguration('luancher').get('runOnSave') ? saveItem.show() : saveItem.hide();
  showSave();
  context.subscriptions.push(saveItem, vscode.workspace.onDidChangeConfiguration(e => { if (e.affectsConfiguration('luancher.runOnSave')) showSave(); }));

  require('./features').register(context, {
    instanceOfFile, scriptsDir, evalCode, runUri: uri => runFile(uri), refreshTree: () => scriptsTree.refresh(),
  });
  require('./debugger').register(context, { findBridge, request, scriptName });
  launcher.register(context, { findBridge });
  assist.registerAutoSuggest(context);
  require('./blocks').register(context, { runFile, resetGame });

  logTimer = setInterval(tick, 1000);
  context.subscriptions.push({ dispose: () => clearInterval(logTimer) });
  tick();
}

// Lua and mLua / mPy / mBlock files everywhere; plain Python only inside a Luancher instance's scripts folder (other Python projects stay untouched).
const LANGS = [{ language: 'lua' }, { language: 'mlua' }, { language: 'mblock' }, { language: 'mpy' },
  { language: 'python', pattern: '**/scripts/**/*.py' }];

function deactivate() {}

module.exports = { activate, deactivate, _test: { scanTypes, resolvePath, lint } };
