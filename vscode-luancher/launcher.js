'use strict';
// Auto-connect to the Luancher launcher. While the launcher runs it writes <Luancher data>/launcher-link.json
// (a port and a token on 127.0.0.1). The extension finds it by itself, shows the launcher and its instances in the
// status bar, and can start the game, open a script in the launcher and open an instance's scripts folder.
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');
const http = require('http');
const os = require('os');

let link = null;       // { port, token, pid, file }
let state = null;      // the launcher's /status answer
let item = null;
let api = null;        // { findBridge, scriptsDirOf }
let announced = false;

function dataDirs() {
  const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
  const dirs = [];
  if (process.env.LUANCHER_HOME) dirs.push(process.env.LUANCHER_HOME);
  const extra = vscode.workspace.getConfiguration('luancher').get('dataDir', '');
  if (extra) dirs.push(extra);
  dirs.push(path.join(appData, 'Luancher'));
  return dirs;
}

function alive(pid) {
  if (!pid) return true;
  try { process.kill(pid, 0); return true; } catch (e) { return e.code === 'EPERM'; }
}

function readLink() {
  for (const dir of dataDirs()) {
    try {
      const l = JSON.parse(fs.readFileSync(path.join(dir, 'launcher-link.json'), 'utf8'));
      if (l.port && l.token && alive(l.pid)) return { ...l, dir };
    } catch { /* not there */ }
  }
  return null;
}

function request(method, route, body, timeout = 4000) {
  const l = link || readLink();
  if (!l) return Promise.reject(new Error('The Luancher launcher is not running'));
  const payload = body ? Buffer.from(JSON.stringify(body)) : null;
  return new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1', port: l.port, path: route, method, timeout,
      headers: { 'X-Luancher-Token': l.token, 'Content-Type': 'application/json', ...(payload ? { 'Content-Length': payload.length } : {}) },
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
    req.on('timeout', () => req.destroy(new Error('The launcher did not answer in time')));
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

const selected = () => state && state.instances.find(i => i.id === state.selected);
const playing = id => state && state.games.some(g => g.instanceId === id);

async function refresh() {
  const l = readLink();
  if (!l) {
    if (link) { link = null; state = null; announced = false; }
    render();
    return;
  }
  link = l;
  try {
    state = await request('GET', '/status');
    if (!announced) {
      announced = true;
      const inst = selected();
      vscode.window.setStatusBarMessage('Luancher: connected to the launcher' + (inst ? ' (' + inst.name + ')' : ''), 4000);
    }
  } catch { state = null; }
  render();
}

function render() {
  if (!item) return;
  if (!state) {
    item.text = '$(rocket) Launcher';
    item.tooltip = 'The Luancher launcher is not running. Click to see what you can do.';
    item.backgroundColor = undefined;
    return;
  }
  const inst = selected();
  const name = inst ? inst.name : 'no instance';
  item.text = (state.busy ? '$(sync~spin) ' : playing(inst && inst.id) ? '$(vm-running) ' : '$(rocket) ') + name;
  item.tooltip = new vscode.MarkdownString('**Luancher ' + state.version + '** is connected\n\n'
    + state.instances.map(i => (i.id === state.selected ? '● ' : '○ ') + i.name + ' · ' + i.mcVersion + (playing(i.id) ? ' · playing' : '')).join('\n\n')
    + '\n\nClick: play, open scripts, choose an instance');
}

async function menu() {
  if (!state) await refresh();
  if (!state) {
    const pick = await vscode.window.showInformationMessage('Luancher: the launcher is not running. Start Luancher and VS Code connects to it by itself.', 'Open the guide');
    if (pick) vscode.commands.executeCommand('luancher.openGuide');
    return;
  }
  const inst = selected();
  const items = [];
  if (inst && !playing(inst.id)) items.push({ label: '$(play) Play ' + inst.name, run: () => play(inst.id) });
  if (inst) items.push({ label: '$(folder-opened) Open the scripts folder of ' + inst.name, run: () => openScripts(inst) });
  const ed = vscode.window.activeTextEditor;
  if (ed && inst) items.push({ label: '$(link-external) Show this script in the launcher', run: () => openInLauncher(ed.document.uri) });
  items.push({ label: '$(window) Show the launcher', run: () => request('POST', '/focus').catch(e => vscode.window.showWarningMessage('Luancher: ' + e.message)) });
  const others = state.instances.filter(i => !inst || i.id !== inst.id);
  if (others.length) items.push({ label: 'Other instances', kind: vscode.QuickPickItemKind ? vscode.QuickPickItemKind.Separator : undefined });
  for (const i of others) {
    items.push({ label: (playing(i.id) ? '$(vm-running) ' : '$(circle-outline) ') + i.name, description: i.mcVersion + (i.luaSupported ? '' : ' · no Lua'),
      run: async () => {
        const what = await vscode.window.showQuickPick([
          ...(playing(i.id) ? [] : ['Play']), 'Open scripts folder', 'Use for Execute and Clear, including scripts from other instances'], { placeHolder: i.name });
        if (what === 'Play') return play(i.id);
        else if (what === 'Open scripts folder') openScripts(i);
        else if (what) await vscode.workspace.getConfiguration('luancher').update('instanceDir', i.dir, vscode.ConfigurationTarget.Global);
      } });
  }
  const pick = await vscode.window.showQuickPick(items, { placeHolder: 'Luancher ' + state.version + (inst ? ' · ' + inst.name : '') });
  if (pick && pick.run) return pick.run();
}

async function play(id) {
  try {
    if (!id) { await refresh(); id = state && state.selected; }
    if (!state) return vscode.window.showWarningMessage('Start Luancher first. VS Code reconnects automatically.');
    if (!id) return vscode.window.showWarningMessage('Choose an instance in Luancher before using Play.');
    const inst = state.instances.find(i => i.id === id);
    if (!inst) return vscode.window.showWarningMessage('This instance is no longer available. Open the launcher menu again.');
    if (playing(id)) return vscode.window.showInformationMessage(inst.name + ' is already running.');
    vscode.window.setStatusBarMessage('Starting ' + inst.name + '…', 5000);
    await request('POST', '/play', { id }, 10 * 60 * 1000);
    await refresh();
    vscode.window.setStatusBarMessage(inst.luaSupported ? 'Wait for the Lua game connection, then press F5 to execute a script.'
      : 'This instance starts without Lua. Scripts require Fabric 26.3.', 6000);
  } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

function openScripts(inst) {
  vscode.commands.executeCommand('vscode.openFolder', vscode.Uri.file(path.join(inst.dir, 'scripts')), true);
}

async function openInLauncher(uri) {
  if (!state) await refresh();
  if (!state) { vscode.window.showWarningMessage('Luancher: the launcher is not running.'); return; }
  const file = uri && uri.fsPath || (vscode.window.activeTextEditor && vscode.window.activeTextEditor.document.fileName);
  let target = null;
  for (const i of state.instances) {
    const rel = file ? path.relative(path.join(i.dir, 'scripts'), file) : '..';
    if (!rel.startsWith('..') && !path.isAbsolute(rel)) { target = { id: i.id, name: rel.split(path.sep).join('/') }; break; }
  }
  if (!target) { vscode.window.showWarningMessage('Luancher: this file is not in the scripts folder of a launcher instance.'); return; }
  try { await request('POST', '/open', target); } catch (e) { vscode.window.showErrorMessage('Luancher: ' + e.message); }
}

/** The instance folders the launcher knows about (for require completions and finding the game). */
function instanceDirs() {
  if (!state) return [];
  const first = selected();
  return [...(first ? [first] : []), ...state.instances.filter(i => i !== first)].map(i => i.dir);
}

/** Called by Execute when the game is not running: offer to start it. */
async function offerPlay(message, dir) {
  if (!state) await refresh();
  if (!state) {
    vscode.window.showWarningMessage(message + ' Start Luancher to connect automatically.');
    return;
  }
  const inst = dir ? state.instances.find(i => !path.relative(dir, i.dir)) : selected();
  if (!inst || playing(inst.id)) return vscode.window.showWarningMessage(message);
  if (!inst.luaSupported) return vscode.window.showWarningMessage(inst.name + ' has no Lua support. Select a Fabric 26.3 instance.');
  const pick = await vscode.window.showWarningMessage(message, 'Play ' + inst.name);
  if (pick) play(inst.id);
}

function register(context, extApi) {
  api = extApi;
  item = vscode.window.createStatusBarItem('luancher.launcher', vscode.StatusBarAlignment.Left, 53);
  item.name = 'Luancher launcher';
  item.command = 'luancher.launcher';
  render();
  item.show();
  context.subscriptions.push(item,
    vscode.commands.registerCommand('luancher.launcher', menu),
    vscode.commands.registerCommand('luancher.play', () => play()),
    vscode.commands.registerCommand('luancher.openInLauncher', uri => openInLauncher(uri instanceof vscode.Uri ? uri : null)),
    vscode.commands.registerCommand('luancher.focusLauncher', () => request('POST', '/focus').catch(e => vscode.window.showWarningMessage('Luancher: ' + e.message))),
  );
  const timer = setInterval(refresh, 2000);
  context.subscriptions.push({ dispose: () => clearInterval(timer) });
  refresh();
}

module.exports = { register, instanceDirs, offerPlay, readLink, request };
