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
const language = require('./api-assist');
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
  if (!ed) return vscode.window.showInformationMessage('Open a script in the text editor first.');
  const doc = ed.document;
  const from = doc.languageId === 'python' || doc.languageId === 'mpy' || /\.m?py$/i.test(doc.fileName) ? 'python' : 'lua';
  if (/\.(blocks\.lua|mblock|block)$/i.test(doc.fileName)) return vscode.window.showInformationMessage('Open the generated Lua as text and save a .mlua copy before translating.');
  if (from === to) return vscode.window.showInformationMessage('The open script is already ' + (to === 'lua' ? 'Lua.' : 'Python.'));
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
  try { fs.writeFileSync(file, out, 'utf8'); }
  catch (error) { return vscode.window.showErrorMessage('Could not write ' + path.basename(file) + '. ' + error.message); }
  const nd = await vscode.workspace.openTextDocument(file);
  await vscode.window.showTextDocument(nd, vscode.ViewColumn.Beside);
  vscode.window.setStatusBarMessage(`Luancher: translated to ${path.basename(file)}. Read it over: translation is a best effort`, 5000);
}

let output;
let status;
let execItem;
let resetItem;
let logTimer = null;
let logSince = 0;
let lastBridge = null;
let treeTicks = 0;
let completions = [];
let index = language.buildIndex([], {});
let diagnostics;
let runtime, pickedGame;
const scriptGames = new WeakMap();
function sameGame(a, b) {
  return !!a && !!b && a.dir === b.dir && a.port === b.port && a.token === b.token;
}
let scriptsTree;

// ---------------------------------------------------------------- instances and the bridge
function instancesRoot() {
  const l = launcher.readLink();
  if (l) return path.join(l.dir, 'instances');
  const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
  const custom = vscode.workspace.getConfiguration('luancher').get('dataDir');
  return path.join(process.env.LUANCHER_HOME || custom || path.join(appData, 'Luancher'), 'instances');
}
const launcherInstanceDirs = () => launcher.instanceDirs();

// A running game writes luancher-bridge.json (and luancher-bridge-<pid>.json when two games share an instance).
function bridgeChoices(dir) {
  const choices = [];
  let files = ['luancher-bridge.json'];
  try { files = files.concat(fs.readdirSync(dir).filter(n => /^luancher-bridge-\d+\.json$/.test(n))); } catch { return []; }
  for (const f of files) {
    try {
      const b = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
      if (b.pid) { try { process.kill(b.pid, 0); } catch (e) { if (e.code !== 'EPERM') continue; } }
      if (b.port && b.token && !choices.some(g => g.token === b.token && g.port === b.port)) choices.push({ ...b, dir });
    } catch { /* half written or gone */ }
  }
  return choices;
}

function readBridge(dir) {
  const games = bridgeChoices(dir);
  if (pickedGame?.dir === dir) return games.find(g => sameGame(g, pickedGame)) || null;
  return games.length === 1 ? games[0] : null;
}

/** The instance folder that contains `file` (…/instances/<id>/scripts/…), or null. */
function instanceOfFile(file) {
  if (!file) return null;
  let d = path.dirname(file);
  while (d !== path.dirname(d)) {
    if (path.basename(d).toLowerCase() === 'scripts') {
      const owner = path.dirname(d);
      if (fs.existsSync(path.join(owner, 'mods')) || launcherInstanceDirs().some(dir => !path.relative(dir, owner))
          || !path.relative(instancesRoot(), path.dirname(owner))) return owner;
    }
    d = path.dirname(d);
  }
  return null;
}

function findBridge(file) {
  const configured = vscode.workspace.getConfiguration('luancher').get('instanceDir');
  if (configured) return readBridge(configured);
  const own = instanceOfFile(file);
  // A stopped instance must never redirect a save or a selection into another game.
  if (own) return readBridge(own);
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

async function request(bridge, method, route, body) {
  const run = route === '/execute' && runtime?.begin(bridge, body.name);
  try {
    const reply = await sendRequest(bridge, method, route, body);
    if (run) runtime.started(run, reply.execution);
    if (route === '/reset' && reply.ok !== false) runtime?.clear(bridge, body?.name);
    return reply;
  } catch (error) {
    if (run) runtime.started(run, undefined, error.scriptError);
    throw error;
  }
}

function sendRequest(bridge, method, route, body) {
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
          if (res.statusCode >= 400 || json.error) {
            const error = new Error(json.error || 'HTTP ' + res.statusCode);
            if (route === '/execute' && json.running === false) error.scriptError = json.error;
            reject(error);
          } else resolve(json);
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
    const dir = vscode.workspace.getConfiguration('luancher').get('instanceDir') || instanceOfFile(file);
    if (dir && (bridgeChoices(dir).length > 1 || pickedGame?.dir === dir)) {
      vscode.window.showWarningMessage('Select the running game for ' + path.basename(dir) + ' with Luancher: Choose instance.');
      return null;
    }
    launcher.offerPlay(dir ? 'No game connection for ' + path.basename(dir) + '. Start that Fabric 26.3 instance with Lua enabled.'
      : 'No Lua game connection. Start a Fabric 26.3 instance with Lua enabled.', dir);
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

async function saveForExecution(doc) {
  try {
    if (await saveRuns.saveBeforeRun(doc)) return true;
    vscode.window.showWarningMessage('Execution cancelled because the file was not saved. Save it and try again.');
  } catch (error) {
    vscode.window.showErrorMessage('Could not save ' + path.basename(doc.fileName) + '. ' + error.message + ' Save a writable copy in scripts and retry.');
  }
  return false;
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
  if (!doc) return vscode.window.showInformationMessage('Open a script or choose a lesson before using Execute.');
  const b = needBridge(doc.fileName);
  if (!b) return;
  if (!doc.isUntitled && !(await saveForExecution(doc))) return;
  showLog(false);
  if (!sameGame(b, findBridge(doc.fileName))) return vscode.window.showWarningMessage('The game changed during save. Choose the instance again before Execute.');
  const scripts = path.join(b.dir, 'scripts');
  const rel = path.relative(scripts, doc.fileName);
  try {
    if (!doc.isUntitled && !rel.startsWith('..') && !path.isAbsolute(rel)) {
      const name = rel.split(path.sep).join('/');
      const r = await request(b, 'POST', '/execute', { name });
      if (r.ok === false) throw new Error(r.error || 'could not run');
      status.text = '$(play) ' + name;
      vscode.window.setStatusBarMessage(name + ' executed in ' + path.basename(b.dir) + '. Open the Luancher log for output.', 4000);
    } else {
      // A file outside the instance: run its text in the console state (like the F9 console).
      const code = isPy(doc) ? getTranslator(extContext).pyToLua(doc.getText()) : doc.getText();
      await request(b, 'POST', '/eval', { code });
      const origin = doc.isUntitled ? 'Unsaved code' : 'File outside scripts';
      vscode.window.setStatusBarMessage(origin + ' ran in the ' + path.basename(b.dir) +
        ' console. Save in ' + scripts + ' for file diagnostics.', 7500);
    }
  } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function runSelection() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return vscode.window.showInformationMessage('Open a script and select code or place the caret on a line to execute.');
  let code = ed.selection.isEmpty ? ed.document.lineAt(ed.selection.active.line).text : ed.document.getText(ed.selection);
  if (!code.trim()) return vscode.window.showInformationMessage('The selected text or current line is empty. Choose a line of code.');
  // the game console runs Lua: Python is translated first
  if (isPy(ed.document)) {
    try { code = getTranslator(extContext).pyToLua(code); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + (e.message || e)); return; }
  }
  const b = needBridge(ed.document.fileName);
  if (!b) return;
  showLog(false);
  try { await request(b, 'POST', '/eval', { code }); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function resetGame(uri) {
  const file = uri instanceof vscode.Uri ? uri.fsPath : vscode.window.activeTextEditor?.document.fileName
    || vscode.window.tabGroups?.activeTabGroup?.activeTab?.input?.uri?.fsPath;
  if (!file) return vscode.window.showInformationMessage('Open the script you want to stop. End in game stops every script.');
  const b = needBridge(file);
  if (!b) return;
  const rel = path.relative(path.join(b.dir, 'scripts'), file);
  // Files outside the instance run in the console.
  const name = rel.startsWith('..') || path.isAbsolute(rel) || !path.isAbsolute(file) ? 'console' : rel.split(path.sep).join('/');
  try { await request(b, 'POST', '/reset', { name }); status.text = '$(plug) Luancher'; vscode.window.setStatusBarMessage('Luancher: stopped ' + name + ' and undid its game changes', 3000); }
  catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

async function pickInstance() {
  let ids = [];
  try { ids = fs.readdirSync(instancesRoot()).filter(id => fs.existsSync(path.join(instancesRoot(), id, 'scripts'))); } catch { /* none */ }
  const config = vscode.workspace.getConfiguration('luancher');
  const current = config.get('instanceDir');
  if (!ids.length && !current) return vscode.window.showWarningMessage('No scripts folder found in ' + instancesRoot() + '. Create a Fabric 26.3 instance or check luancher.dataDir.');
  const items = ids.map(id => {
    const dir = path.join(instancesRoot(), id), games = bridgeChoices(dir);
    return { label: id, description: games.length > 1 ? games.length + ' games' : games.length ? 'running' : '', dir, games };
  });
  if (current) items.unshift({ label: 'Automatic selection', description: 'Stop sending all scripts to ' + path.basename(current) });
  const pick = await vscode.window.showQuickPick(items, { placeHolder: 'Choose a scripts folder or set the game for Execute and Clear' });
  if (!pick) return;
  if (!pick.dir) {
    pickedGame = null;
    await config.update('instanceDir', '', vscode.ConfigurationTarget.Global);
    return vscode.window.setStatusBarMessage('Automatic selection enabled. Files inside scripts use their own instance.', 5000);
  }
  const choice = await vscode.window.showQuickPick(['Open scripts folder', 'Use for Execute and Clear, including scripts from other instances'], { placeHolder: pick.label });
  if (choice === 'Open scripts folder') return vscode.commands.executeCommand('vscode.openFolder', vscode.Uri.file(path.join(pick.dir, 'scripts')), true);
  if (choice) {
    let candidate;
    if (pick.games.length > 1) {
      candidate = await vscode.window.showQuickPick(pick.games.map(game => ({
        label: game.pid ? 'Minecraft PID ' + game.pid : 'Minecraft on port ' + game.port, game,
      })), { placeHolder: 'Choose the game that should receive Execute and Clear' });
      if (!candidate) return;
    }
    pickedGame = candidate?.game;
    await config.update('instanceDir', pick.dir, vscode.ConfigurationTarget.Global);
    vscode.window.setStatusBarMessage('All scripts now target ' + pick.label + '. Use Choose instance to return to automatic selection.', 5000);
  }
}

function showLog(focus = true) { output.show(!focus); }

// ---------------------------------------------------------------- log streaming and status bar
async function tick() {
  runtime?.refresh(); // Do not block debug or log polling while the game is paused.
  const ed = vscode.window.activeTextEditor;
  const b = findBridge(ed && ed.document.fileName);
  if (!b) {
    status.text = '$(circle-slash) Luancher';
    status.tooltip = 'No Lua game connection. Click to choose an instance.';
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
    if (!lastBridge || lastBridge.token !== b.token) return;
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
  let data = {};
  try { data = JSON.parse(fs.readFileSync(path.join(context.extensionPath, 'data', 'api.json'), 'utf8')); }
  catch { /* Text completions still work when the optional metadata is missing. */ }
  index = language.buildIndex(completions, data);
  index.lessons = data.lessons;
  index.recipes = data.recipes;
}

function signature(c) {
  const args = c.fn ? (c.detail.match(/^\([^)]*\)/) || ['()'])[0] : '';
  const result = c.meta?.signal ? ':Connect(function(' + eventArgs(c) + ') end)'
    : c.meta?.type ? (c.fn ? ' -> ' : ' : ') + c.meta.type : '';
  return c.path + args + result;
}
function eventArgs(c) {
  return c.meta?.kind === 'event' ? c.meta.params : (c.meta?.desc?.match(/event \(([^)]*)\)/)?.[1] || '');
}
function describe(c, hover = false) {
  const md = new vscode.MarkdownString();
  if (hover) md.appendCodeblock(signature(c), 'lua');
  md.appendText(c.meta?.desc || c.detail.replace(/^\([^)]*\)\s*/, '') || c.path);
  if (c.key === 'hookfunction') md.appendText(' A packet name can match part of an ID. Move_Player_Pos also matches Move_Player_Pos_Rot. Use one hook and check packet.Name for an exact match.');
  if (c.meta?.changeType) md.appendMarkdown('\n\n`before` and `after` each have type `' + c.meta.changeType + '`.');
  if (c.meta?.payloadTypes) md.appendMarkdown('\n\nCallback argument types `' + c.meta.payloadTypes.join('`, `') + '`.');
  if (hover) {
    const types = c.meta?.payloadTypes || [c.meta?.changeType || c.meta?.type];
    for (const raw of types) {
      const type = (raw || '').split(',')[0].replace(/[?\[\]]/g, '');
      const fields = index.records[type];
      if (!fields) continue;
      md.appendMarkdown('\n\n**' + type + ' fields**\n');
      for (const [field, kind] of Object.entries(fields)) {
        const help = index.recordHelp[type]?.[field];
        md.appendMarkdown('\n- `' + field + ' : ' + kind + '`' + (help ? ' ' + help : ''));
      }
    }
    const options = index.optionTables[c.meta?.optionsType];
    if (options) {
      md.appendMarkdown('\n\n**Options**\n');
      for (const [key, detail] of Object.entries(options)) md.appendMarkdown('\n- `' + key + '` ' + detail);
    }
  }
  if (c.meta?.signal) md.appendMarkdown('\n\n`:Once(fn)` listens once. Keep the connection to call `:Disconnect()`.');
  if (/^Services\.(?:PacketService|HookService|PlayerService\.Set(?:Speed|Fly|NoFall))/.test(c.path)) {
    md.appendMarkdown('\n\n**Server rules** — Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers.');
  }
  if (c.meta?.example) {
    md.appendMarkdown('\n\n**Example**');
    md.appendCodeblock(c.meta.example, 'lua');
  }
  if (hover) {
    md.appendMarkdown('\n\n[Guide](command:luancher.openGuide) · [Full handbook](command:luancher.openDocs)');
    md.isTrusted = { enabledCommands: ['luancher.openGuide', 'luancher.openDocs'] };
  }
  return md;
}

function lint(doc) {
  if ((!['lua', 'mlua', 'mblock', 'mpy'].includes(doc.languageId) && !(doc.languageId === 'python' && /[\\/]scripts[\\/]/.test(doc.fileName))) || !completions.length) return;
  if (!vscode.workspace.getConfiguration('luancher').get('diagnostics', true)) { diagnostics.delete(doc.uri); return; }
  const text = doc.getText();
  const syntax = doc.languageId === 'mlua' || (doc.languageId === 'lua' && /\b(?:(?:Services|Enum)[.:]|hookfunction\s*\()/.test(text));
  const out = language.problems(text, index, isPy(doc), syntax).map(issue => {
    const range = new vscode.Range(doc.positionAt(issue.start), doc.positionAt(issue.start + issue.length));
    const d = new vscode.Diagnostic(range, issue.message, issue.error ? vscode.DiagnosticSeverity.Error : vscode.DiagnosticSeverity.Warning);
    d.source = 'Luancher';
    if (issue.fixes?.length) d.code = 'name:' + issue.fixes.join(',');
    return d;
  });
  diagnostics.set(doc.uri, out);
}

const fixesProvider = {
  provideCodeActions(doc, range, context) {
    const fixes = [];
    for (const diagnostic of context.diagnostics) {
      if (diagnostic.source !== 'Luancher' || !/^name:\w+(,\w+)*$/.test(diagnostic.code)) continue;
      for (const label of diagnostic.code.slice(5).split(',')) {
        const fix = new vscode.CodeAction('Replace with ' + label, vscode.CodeActionKind.QuickFix);
        fix.edit = new vscode.WorkspaceEdit();
        fix.edit.replace(doc.uri, diagnostic.range, label);
        fix.diagnostics = [diagnostic];
        fixes.push(fix);
      }
    }
    return fixes;
  },
};

// ---------------------------------------------------------------- the Scripts view (Explorer > Luancher scripts)
class ScriptsProvider {
  constructor() { this._ev = new vscode.EventEmitter(); this.onDidChangeTreeData = this._ev.event; }
  refresh() { this._ev.fire(); }
  getTreeItem(e) { return e; }
  async getChildren() {
    const ed = vscode.window.activeTextEditor;
    const b = findBridge(ed && ed.document.fileName);
    if (!b) {
      const i = new vscode.TreeItem('No Lua game connection');
      i.description = 'start the matching Fabric 26.3 instance';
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
      scriptGames.set(i, b);
      if (s.lastError && s.lastStatus !== 'cleared') {
        i.description = (i.description ? i.description + ' · ' : '') +
          (s.errorKind === 'callback' ? 'callback error' : 'error') + (s.errorLine ? ' line ' + s.errorLine : '');
        i.tooltip += '\n' + (runtime?.describe(s) || s.lastError);
        i.iconPath = new vscode.ThemeIcon('error');
      }
      return i;
    });
  }
}

async function runScriptByName(item) {
  if (!item || !item.scriptName) return vscode.window.showInformationMessage('Choose a file in the Luancher scripts view or press F5 in the editor.');
  const file = item.resourceUri?.fsPath;
  const b = needBridge(file);
  if (!b) return;
  if ((scriptGames.has(item) && !sameGame(scriptGames.get(item), b)) || (file && scriptName(file, b) !== item.scriptName)) {
    return vscode.window.showWarningMessage('The connected instance changed. Refresh the scripts list and select the file again.');
  }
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
  if (!ids.length) { vscode.window.showWarningMessage('No scripts folder found in ' + instancesRoot() + '. Create a Fabric 26.3 instance or check luancher.dataDir.'); return null; }
  const pick = ids.length === 1 ? ids[0] : await vscode.window.showQuickPick(ids, { placeHolder: 'Instance for the new script' });
  return pick ? path.join(instancesRoot(), pick, 'scripts') : null;
}

async function debugFile() {
  const ed = vscode.window.activeTextEditor;
  if (!ed || ed.document.isUntitled) return vscode.window.showInformationMessage('Save a Lua file in the instance scripts folder before starting the debugger.');
  if (!(await saveForExecution(ed.document))) return;
  return vscode.debug.startDebugging(vscode.workspace.getWorkspaceFolder(ed.document.uri), {
    type: 'luancher', request: 'launch', name: 'Run in Minecraft', program: ed.document.fileName,
  });
}

// Lua -> blocks: a .mblock file next to it with the same Lua; the block editor offers to make blocks from it.
async function toBlocks() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return vscode.window.showInformationMessage('Open a script in the text editor first.');
  const doc = ed.document;
  if (doc.isUntitled || !/\.m?lua$/i.test(doc.fileName) || /\.blocks\.lua$/i.test(doc.fileName)) {
    return vscode.window.showInformationMessage('Save a .lua or .mlua file before converting it to blocks. For an existing block script, use Open blocks.');
  }
  const file = doc.fileName.replace(/\.m?lua$/i, '') + '.mblock';
  if (fs.existsSync(file)) {
    const pick = await vscode.window.showWarningMessage(`${path.basename(file)} already exists. Replace it?`, { modal: true }, 'Replace');
    if (pick !== 'Replace') return;
  }
  try { fs.writeFileSync(file, doc.getText(), 'utf8'); }
  catch (error) { return vscode.window.showErrorMessage('Could not write ' + path.basename(file) + '. ' + error.message); }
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
  [/\bGetPackets\s*\(/, 'PacketRecord'],
  [/\bGetHooks\s*\(/, 'PacketHook'],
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

function scanTypes(doc, pos) {
  const source = pos ? doc.getText(new vscode.Range(new vscode.Position(0, 0), pos)) : doc.getText();
  return inferTypes(source, language.mask(source, isPy(doc)).text, isPy(doc));
}

function inferTypes(source, text, python) {
  const types = Object.create(null);
  const elements = Object.create(null), signalSources = Object.create(null);
  let m;
  // `local s = Services.PlayerService` and `local ps, es = Services.PlayerService, Services.EntityService`
  const assign = /(?:^|[\n;])[ \t]*(?:local[ \t]+)?([A-Za-z_]\w*(?:[ \t]*,[ \t]*[A-Za-z_]\w*)*)[ \t]*=(?!=)[ \t]*([^\n;]+)/g;
  while ((m = assign.exec(text))) {
    const names = m[1].split(',').map(s => s.trim());
    const values = splitTop(m[2].replace(/--.*$/, '').replace(/\r/g, '').trim());
    // pcall(fn, ...) returns a boolean followed by the normal result.
    const protectedCall = !python && values[0].trim().match(/^pcall\s*\(\s*([\w.]+)\s*[,)]/);
    names.forEach((name, i) => {
      delete elements[name];
      delete signalSources[name];
      if (protectedCall && i === 1) {
        const key = language.resolve(protectedCall[1], types, index);
        if (index.types.has(key)) { types[name] = index.types.get(key); return; }
      }
      const rhs = (values[i] || '').trim();
      if (!rhs) { delete types[name]; return; }
      const call = rhs.match(/^([\w.:]+)\s*\(/);
      if (call) {
        const key = language.resolve(call[1], types, index);
        if (key === 'hookfunction' && /^hookfunction\s*\(\s*Services[.:]/.test(rhs)) { delete types[name]; return; }
        if (index.keys.get(key)?.meta?.changeType) signalSources[name] = key;
        if (index.types.has(key)) { types[name] = index.types.get(key); return; }
        if (index.elementTypes.has(key)) elements[name] = index.elementTypes.get(key);
        if (key === 'require') {
          const lib = source.slice(m.index, m.index + m[0].length).match(/require\s*\(\s*["']([\w-]+)["']\s*\)((?:\.\w+)*)/);
          if (lib) { types[name] = 'require.' + lib[1] + lib[2]; return; }
        }
        if (index.keys.has(key)) { delete types[name]; return; }
      }
      const known = RETURNS.find(([re]) => re.test(rhs));
      if (known) { types[name] = known[1]; return; }
      const indexed = rhs.match(/^([\w.]+)\s*\[[^\]]+\]$/);
      if (indexed) {
        const type = elements[indexed[1]] || index.elementTypes.get(language.resolve(indexed[1], types, index));
        if (type) { types[name] = type; return; }
      }
      const plain = rhs.match(/^([A-Za-z_][\w.:]*)$/);
      if (plain && plain[1] !== name) types[name] = language.resolve(plain[1], types, index);
      else delete types[name];
    });
  }
  if (!python) language.callbackTypes(text, types, index, signalSources, elements);
  const loop = /for[ \t]+[A-Za-z_]\w*[ \t]*,[ \t]*([A-Za-z_]\w*)[ \t]+in[ \t]+([^\n]+?)[ \t]+do/g;
  while ((m = loop.exec(text))) {
    const iterator = m[2].match(/^\s*(?:(?:ipairs|pairs)\s*\(\s*)?([\w.:]+)/);
    if (iterator) {
      const field = language.resolve(iterator[1], types, index);
      const element = elements[iterator[1]] || index.elementTypes.get(field);
      if (element) { types[m[1]] = element; continue; }
    }
    for (const [re, t] of LIST_OF) if (re.test(m[2])) { types[m[1]] = t; break; }
  }
  for (const [name, element] of Object.entries(elements)) types[name] = element + '[]';
  return types;
}
// Members every object kind has, for a variable whose kind is not known (`for _, x in pairs(list) do x:`).
const OBJECT_KINDS = ['Inst.', 'Block.', 'Entity.', 'Item.'];
const KNOWN_ROOTS = /^(Services|Enum|game|string|table|math|os|coroutine|Color3|Vector3|Vector2|UDim2|UDim)\./;

// Typing more of a member name does not change aliases or comment state.
// Compare actual content so edits above invalidate the last prefix for this document.
const prefixes = new WeakMap();
function completionContext(doc, pos, memberLength) {
  const python = isPy(doc);
  const end = memberLength ? pos.translate(0, -memberLength) : pos;
  const source = doc.getText(new vscode.Range(new vscode.Position(0, 0), end));
  let cached = prefixes.get(doc);
  if (!cached || cached.source !== source || cached.python !== python || cached.index !== index) {
    cached = { source, python, index, masked: language.mask(source, python) };
    prefixes.set(doc, cached);
  }
  return cached;
}

function optionsAt(ctx) {
  if (ctx.python || ctx.masked.unfinished || !ctx.masked.text.slice(-4096).includes('{')) return;
  ctx.types ??= inferTypes(ctx.source, ctx.masked.text, false);
  return language.optionContext(ctx.masked.text, ctx.types, index);
}

const completionProvider = {
  provideCompletionItems(doc, pos, token, context) {
    const line = doc.lineAt(pos.line).text.slice(0, pos.character);
    const libs = assist.requireItems(doc, line, instanceOfFile, launcherInstanceDirs);
    if (libs) return libs;
    const m = line.match(/[A-Za-z_][A-Za-z0-9_.:]*$/) || line.match(/["')\]][.:]\w*$/);
    const prefix = m ? m[0] : '';
    const cut = Math.max(prefix.lastIndexOf('.'), prefix.lastIndexOf(':'));
    let parent = cut < 0 ? '' : prefix.slice(0, cut + 1).replace(/:$/, '.');
    const ctx = completionContext(doc, pos, parent ? prefix.length - cut - 1 : 0);
    if (ctx.masked.unfinished) return [];
    if (!parent) {
      const options = optionsAt(ctx);
      if (options) {
        const assigned = /^\s*=/.test(doc.lineAt(pos.line).text.slice(pos.character));
        return Object.entries(options.fields).filter(([key]) => !options.used.has(key)).map(([key, detail]) => {
          const item = new vscode.CompletionItem(key, vscode.CompletionItemKind.Property);
          item.detail = options.key + ' · ' + key;
          item.documentation = new vscode.MarkdownString(detail);
          item.insertText = assigned ? key : new vscode.SnippetString(key + ' = $0');
          return item;
        });
      }
      // A comma in an ordinary argument list should not open the global menu.
      if (context?.triggerCharacter === ',' || context?.triggerCharacter === '{') return [];
    }
    const indexed = line.match(/([\w.]+)\s*\[[^\]\n]+\]([.:]\w*)$/);
    if (indexed) {
      ctx.types ??= inferTypes(ctx.source, ctx.masked.text, ctx.python);
      const key = language.resolve(indexed[1], ctx.types, index);
      const element = key.endsWith('[]') ? key.slice(0, -2) : index.elementTypes.get(key);
      if (element) parent = element + '.';
    } else if (parent && /^\w/.test(parent)) {
      ctx.types ??= inferTypes(ctx.source, ctx.masked.text, ctx.python);
      parent = language.resolve(parent.slice(0, -1), ctx.types, index, true) + '.';
    }
    const seen = new Set();
    const items = [];
    const parents = [parent.toLowerCase()];
    const unknownVar = parent && /^\w/.test(parent) && !KNOWN_ROOTS.test(parent) && !index.children.has(parent.toLowerCase());
    if (unknownVar && !/^[A-Z]/.test(parent)) parents.push(...OBJECT_KINDS.map(p => p.toLowerCase()));
    const following = doc.lineAt(pos.line).text.slice(pos.character);
    for (const c of parents.flatMap(p => index.children.get(p) || [])) {
      if (seen.has(c.label)) continue;
      if (prefix[cut] === ':' && !isPy(doc) && !c.fn) continue;
      seen.add(c.label);
      const item = new vscode.CompletionItem(c.label, c.fn ? vscode.CompletionItemKind.Method
        : c.meta?.signal || /^event/.test(c.detail) ? vscode.CompletionItemKind.Event
        : c.parent === '' ? vscode.CompletionItemKind.Module : vscode.CompletionItemKind.Property);
      item.detail = signature(c);
      if (c.parent.startsWith('Enum.') && !c.fn) item.documentation = c.detail;
      else item.documentation = describe(c);
      if (c.key === 'hookfunction' && !isPy(doc) && !/^\s*\(/.test(following)) {
        item.insertText = new vscode.SnippetString('hookfunction(Enum.Packet.${1:Attack}, function(packet)\n\t$0\nend)');
      } else if (c.meta?.signal && !isPy(doc) && !/^\s*[.:]/.test(following)) {
        item.insertText = new vscode.SnippetString(c.label + ':Connect(function(' + eventArgs(c) + ')\n\t$0\nend)');
      } else if (c.fn && !/^\s*\(/.test(following)) {
        const colon = !isPy(doc) && c.path.includes(':') && prefix[cut] === '.';
        if (colon) {
          const start = pos.translate(0, cut - prefix.length);
          item.range = new vscode.Range(start, pos);
          item.filterText = '.' + c.label;
        }
        item.insertText = new vscode.SnippetString((colon ? ':' : '') + c.label + '($0)');
      }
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

function lookup(word, doc, pos) {
  return index.keys.get(language.resolve(word, scanTypes(doc, pos), index));
}

const hoverProvider = {
  provideHover(doc, pos) {
    const range = doc.getWordRangeAtPosition(pos, /[A-Za-z_][A-Za-z0-9_.:]*/);
    if (!range) return null;
    // Only up to the part under the cursor: hovering PlayerService in Services.PlayerService.SetSpeed shows the service.
    const full = doc.getText(range);
    const rest = full.slice(pos.character - range.start.character).search(/[.:]/);
    const word = rest < 0 ? full : full.slice(0, pos.character - range.start.character + rest);
    const ctx = completionContext(doc, pos, 0);
    if (ctx.masked.unfinished) return null;
    if (/^\w+$/.test(word)) {
      const opts = optionsAt(ctx);
      if (opts && Object.hasOwn(opts.fields, word)) {
        const md = new vscode.MarkdownString();
        md.appendCodeblock(opts.key + ' · ' + word, 'lua');
        md.appendText(opts.fields[word]);
        return new vscode.Hover(md);
      }
    }
    const hit = lookup(word, doc, pos);
    if (!hit) return null;
    return new vscode.Hover(describe(hit, true));
  },
};

const signatureProvider = {
  provideSignatureHelp(doc, pos) {
    const text = language.mask(doc.getText(new vscode.Range(new vscode.Position(0, 0), pos)), isPy(doc)).text;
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
        const hit = lookup(name[1], doc, pos);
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
  const doc = path.join(context.extensionPath, 'data', file);
  if (!fs.existsSync(doc)) return vscode.window.showWarningMessage('Missing ' + file + '. Reinstall the Luancher VSIX to restore the bundled documentation.');
  return vscode.commands.executeCommand('markdown.showPreview', vscode.Uri.file(doc));
}

let extContext = null;
const saveRuns = require('./run-on-save').createSaveRuns(
  () => vscode.workspace.getConfiguration('luancher').get('runOnSave', false),
  instanceOfFile, uri => runFile(uri)
);
function activate(context) {
  extContext = context;
  output = vscode.window.createOutputChannel('Luancher');
  // Status bar, bottom left: connection (click = choose instance), Execute, Clear.
  status = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 52);
  status.command = 'luancher.pickInstance';
  status.show();
  execItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 51);
  execItem.text = '$(play) Execute';
  execItem.tooltip = 'Run the open file in the game (F5). Ctrl+Enter runs the selection.';
  execItem.command = 'luancher.runFile';
  execItem.show();
  resetItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 50);
  resetItem.text = '$(discard) Clear';
  resetItem.tooltip = 'Stop this script and undo its game changes (End in game stops every script)';
  resetItem.command = 'luancher.resetGame';
  resetItem.show();
  loadCompletions(context);
  diagnostics = vscode.languages.createDiagnosticCollection('luancher');
  const { RuntimeErrors } = require('./runtime-errors');
  runtime = new RuntimeErrors(sendRequest, findBridge, sameGame);
  context.subscriptions.push(runtime);
  scriptsTree = new ScriptsProvider();
  const timers = new Map();
  const cancelLint = doc => { clearTimeout(timers.get(doc)); timers.delete(doc); };
  const lintSoon = doc => {
    cancelLint(doc);
    timers.set(doc, setTimeout(() => { timers.delete(doc); lint(doc); }, 350));
  };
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
    vscode.workspace.onDidChangeTextDocument(e => { runtime.forget(e.document.uri); lintSoon(e.document); }),
    vscode.workspace.onDidCloseTextDocument(d => { cancelLint(d); runtime.forget(d.uri); diagnostics.delete(d.uri); }),
    vscode.workspace.onDidChangeConfiguration(e => {
      if (e.affectsConfiguration('luancher.instanceDir') || e.affectsConfiguration('luancher.diagnostics')) runtime.clear();
      if (e.affectsConfiguration('luancher.diagnostics')) vscode.workspace.textDocuments.forEach(lint);
    }),
    { dispose: () => { for (const timer of timers.values()) clearTimeout(timer); timers.clear(); } },
  );
  context.subscriptions.push(
    output, status, execItem, resetItem,
    vscode.commands.registerCommand('luancher.runFile', runFile),
    vscode.commands.registerCommand('luancher.runSelection', runSelection),
    vscode.commands.registerCommand('luancher.resetGame', resetGame),
    vscode.commands.registerCommand('luancher.showLog', () => showLog(true)),
    vscode.commands.registerCommand('luancher.pickInstance', pickInstance),
    vscode.commands.registerCommand('luancher.openDocs', () => openDoc(context, fs.existsSync(path.join(context.extensionPath, 'data', 'LUANCHER-FULL.md')) ? 'LUANCHER-FULL.md' : 'LUA-API.md')),
    vscode.commands.registerCommand('luancher.openGuide', () => openDoc(context, 'guide.md')),
    vscode.languages.registerCompletionItemProvider(LANGS, completionProvider, '.', ':', '{', ','),
    vscode.languages.registerHoverProvider(LANGS, hoverProvider),
    vscode.languages.registerCodeActionsProvider(LANGS, fixesProvider, { providedCodeActionKinds: [vscode.CodeActionKind.QuickFix] }),
    vscode.languages.registerSignatureHelpProvider(LANGS, signatureProvider, '(', ','),
    vscode.commands.registerCommand('luancher.toPython', () => translateFile(context, 'python')),
    vscode.commands.registerCommand('luancher.toLua', () => translateFile(context, 'lua')),
  );
  const saveItem = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 49);
  saveItem.text = '$(sync) Run on save';
  saveItem.tooltip = 'Scripts run in the game every time you save them. Click to turn it off.';
  saveItem.command = 'luancher.toggleRunOnSave';
  const showSave = () => vscode.workspace.getConfiguration('luancher').get('runOnSave') ? saveItem.show() : saveItem.hide();
  showSave();
  context.subscriptions.push(saveItem, vscode.workspace.onDidChangeConfiguration(e => { if (e.affectsConfiguration('luancher.runOnSave')) showSave(); }));

  context.subscriptions.push(saveRuns);
  require('./features').register(context, {
    instanceOfFile, scriptsDir, saveRuns, lessons: index.lessons, recipes: index.recipes, refreshTree: () => scriptsTree.refresh(),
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

function resolvePath(p, types) { return language.resolve(p, types, index); }
module.exports = { activate, deactivate, _test: { scanTypes, resolvePath, lint, loadCompletions, completionProvider, hoverProvider, signatureProvider, fixesProvider } };
