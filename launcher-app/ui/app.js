'use strict';
const api = window.luancher;
const $ = id => document.getElementById(id);
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const icon = (name, cls) => {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  if (cls) svg.setAttribute('class', cls);
  const use = document.createElementNS(ns, 'use');
  use.setAttribute('href', '#i-' + name);
  svg.appendChild(use);
  return svg;
};

let state = null;
let current = null; // selected instance
let script = { name: null, dirty: false };
let bridgeUp = false;
let activeTab = 'overview';
const logLines = [];
const MAX_LOG = 5000;

// ---------------------------------------------------------------- helpers
function toast(message, isError = false, action = null) {
  const t = $('toast');
  t.textContent = message;
  t.className = 'toast' + (isError ? ' error' : '') + (action ? ' with-action' : '');
  if (action) {
    const b = el('button', 'toast-action', action.label);
    b.onclick = () => { t.hidden = true; action.run(); };
    t.appendChild(b);
  }
  t.hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { t.hidden = true; }, action ? 12000 : isError ? 6000 : 2800);
}

const errText = err => String((err && err.message) || err).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function call(fn, ...args) {
  try { return await fn(...args); } catch (err) { toast(errText(err), true); throw err; }
}

/**
 * Modal form. fields: [{name, label, type: 'text' | 'select', value, options: [{value, label}], note(fn)}]
 * Resolves with {name: value} or null.
 */
function dialog({ title, text = '', fields, ok = 'OK', validate, content = null, wide = false }) {
  return new Promise(resolve => {
    const modal = $('modal');
    $('modalForm').classList.toggle('preview', wide);
    $('modalTitle').textContent = title;
    $('modalText').textContent = text;
    $('modalText').hidden = !text;
    $('modalOk').textContent = ok;
    $('modalError').textContent = '';
    const box = $('modalFields');
    box.innerHTML = '';
    const inputs = {};
    for (const f of fields) {
      const label = el('label');
      if (f.label) label.appendChild(el('span', null, f.label));
      let input;
      if (f.type === 'select') {
        input = el('select');
        for (const o of f.options) { const op = el('option', null, o.label); op.value = o.value; input.appendChild(op); }
        input.value = f.value;
      } else {
        input = el('input');
        input.autocomplete = 'off';
        input.value = f.value || '';
        if (f.placeholder) input.placeholder = f.placeholder;
      }
      inputs[f.name] = input;
      label.appendChild(input);
      if (f.note) {
        const note = el('div', 'field-note');
        const upd = () => { const r = f.note(input.value); note.textContent = r ? r.text : ''; note.className = 'field-note' + (r && r.ok ? ' ok' : ''); };
        input.addEventListener('change', upd); input.addEventListener('input', upd); upd();
        label.appendChild(note);
      }
      box.appendChild(label);
    }
    if (content) box.appendChild(content);
    modal.hidden = false;
    const first = box.querySelector('input,select');
    setTimeout(() => { first && first.focus(); first && first.select && first.select(); }, 30);
    const close = result => { modal.hidden = true; $('modalForm').onsubmit = null; $('modalCancel').onclick = null; resolve(result); };
    $('modalForm').onsubmit = async e => {
      e.preventDefault();
      const values = {};
      for (const [k, v] of Object.entries(inputs)) values[k] = v.value.trim();
      const error = validate ? await validate(values) : null;
      if (error) { $('modalError').textContent = error; return; }
      close(values);
    };
    $('modalCancel').onclick = () => close(null);
  });
}
async function prompt(opts) {
  const r = await dialog({ ...opts, fields: [{ name: 'v', value: opts.value }], validate: opts.validate && (v => opts.validate(v.v)) });
  return r ? r.v : null;
}
function confirmBox(title, text, ok = 'OK') { return dialog({ title, text, fields: [], ok }).then(Boolean); }

const fmtGb = mb => (mb / 1024).toFixed(mb % 1024 ? 1 : 0) + ' GB';
const fmtNum = n => n >= 1e6 ? (n / 1e6).toFixed(1) + 'M' : n >= 1e3 ? Math.round(n / 1e3) + 'k' : String(n);
function versionColors(v) {
  if (/^26\./.test(v)) return ['var(--accent)', 'var(--accent-dark)'];
  if (/^25\./.test(v)) return ['#4fb8d9', '#1d5f7a'];
  if (/^1\.21\.(9|10|11)/.test(v)) return ['#7b8cff', '#3a3f9a'];
  if (/^1\.21\.[5-8]/.test(v)) return ['#b07bff', '#5a2f9a'];
  return ['#e0a050', '#8a5520'];
}

// ---------------------------------------------------------------- rendering
function render() {
  current = state.instances.find(i => i.id === state.selected) || state.instances[0];
  $('appVersion').textContent = 'v' + state.version;
  document.querySelectorAll('.lua-ver').forEach(s => { s.textContent = state.luaVersion; });

  const list = $('instanceList');
  list.innerHTML = '';
  $('instanceCount').textContent = state.instances.length;
  for (const inst of state.instances) {
    const li = el('li', inst.id === current.id ? 'active' : '');
    const ic = el('div', 'inst-icon');
    const [c1, c2] = versionColors(inst.mcVersion);
    ic.style.setProperty('--c1', c1);
    ic.style.setProperty('--c2', c2);
    ic.appendChild(el('span', null, inst.mcVersion.replace(/^1\./, '')));
    const meta = el('div', 'inst-meta');
    meta.appendChild(el('div', 'inst-name', inst.name));
    const sub = el('div', 'inst-sub');
    sub.appendChild(el('span', null, `${inst.mcVersion} · ${inst.loader === 'fabric' ? 'Fabric' : 'Vanilla'}`));
    if (inst.luaSupported) sub.appendChild(el('span', 'mini-chip lua', 'Lua'));
    meta.appendChild(sub);
    li.append(ic, meta);
    if ((state.games || []).some(g => g.instanceId === inst.id)) { const d = el('span', 'inst-running'); d.title = 'Running'; li.appendChild(d); }
    li.onclick = async () => {
      if (inst.id === current.id) return;
      if (script.dirty && !(await confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard'))) return;
      script.dirty = false;
      state = await call(api.selectInstance, inst.id);
      closeEditor();
      render();
      refreshTab();
    };
    list.appendChild(li);
  }

  const name = state.account.name;
  $('accountName').textContent = name || 'Set your name';
  $('accountType').textContent = state.account.type === 'msa' ? 'Microsoft account' : 'Offline account';
  $('accountCard').classList.toggle('online', state.account.type === 'msa');
  const av = $('avatar');
  av.innerHTML = '';
  if (name) av.textContent = name.slice(0, 2).toUpperCase(); else av.appendChild(icon('user'));

  $('instanceName').textContent = current.name;
  const badges = $('badges');
  badges.innerHTML = '';
  const addBadge = (text, cls = '') => badges.appendChild(el('span', 'badge ' + cls, text));
  addBadge('Minecraft ' + current.mcVersion);
  if (current.loader === 'fabric') addBadge('Fabric ' + (current.loaderVersion || 'latest'));
  if (current.luaSupported) addBadge('Lua 5.1.5', 'green'); else addBadge('No Lua scripts', 'warn');
  addBadge(current.installed ? 'Installed' : 'Not downloaded yet');
  $('heroSubtitle').textContent = current.luaSupported
    ? 'Minecraft with Lua 5.1.5 scripts, Modrinth mods and addons'
    : `Lua scripts need Minecraft ${state.luaVersion}. Mods from Modrinth still work here.`;
  $('luaNotice').hidden = current.luaSupported;

  $('ovVersion').textContent = current.mcVersion;
  $('ovLoader').textContent = current.loader === 'fabric' ? `Fabric ${current.loaderVersion || '(latest stable)'}` : 'Vanilla';
  $('ovMemory').textContent = fmtGb(current.memoryMb);

  renderPlay();
  fillSettings();
  updatePrompt();
}

function gamesHere() { return (state.games || []).filter(g => g.instanceId === current.id); }
function renderPlay() {
  const btn = $('playBtn');
  const active = state.account || {};
  const mine = (state.games || []).find(g => g.accountId === active.id && g.instanceId === current.id);
  btn.classList.toggle('running', Boolean(mine));
  btn.classList.toggle('busy', state.busy);
  const elsewhere = (state.games || []).find(g => g.accountId === active.id && g.instanceId !== current.id);
  $('playLabel').textContent = state.busy ? 'INSTALLING…' : mine ? 'CLOSE GAME' : elsewhere ? 'PLAYING ELSEWHERE' : current.installed ? 'PLAY' : 'INSTALL & PLAY';
  btn.querySelector('use').setAttribute('href', mine ? '#i-stop' : '#i-play');
  btn.disabled = state.busy || Boolean(elsewhere);
  $('playMoreBtn').disabled = state.busy;
  $('progress').hidden = !state.busy;
  const box = $('gamesList');
  box.innerHTML = '';
  for (const g of state.games || []) {
    const inst = state.instances.find(i => i.id === g.instanceId);
    const chip = el('span', 'game-chip');
    chip.appendChild(el('span', 'live'));
    chip.appendChild(el('span', null, g.name + (g.instanceId !== current.id && inst ? ' · ' + inst.name : '')));
    const x = el('button');
    x.title = 'Close this game';
    x.appendChild(icon('close'));
    x.onclick = () => api.stop(g.runId);
    chip.appendChild(x);
    box.appendChild(chip);
  }
}

function fillSettings() {
  const f = $('settingsForm');
  f.name.value = current.name;
  f.memoryMb.value = current.memoryMb;
  f.width.value = current.width;
  f.height.value = current.height;
  f.jvmArgs.value = current.jvmArgs || '';
  f.javaPath.value = current.javaPath || '';
  $('memoryValue').textContent = fmtGb(current.memoryMb);
  $('closeOnLaunch').checked = state.closeOnLaunch;
  $('dataDir').textContent = 'Launcher data: ' + state.dataDir;
}

// ---------------------------------------------------------------- play
async function startGame(accountId) {
  state.busy = true;
  renderPlay();
  setProgress('Preparing…', 0, 1);
  try { await call(api.play, current.id, accountId); } catch { /* toast shown */ }
  state = await api.getState();
  render();
}
$('playBtn').onclick = async () => {
  const active = state.account || {};
  const mine = (state.games || []).find(g => g.accountId === active.id && g.instanceId === current.id);
  if (mine) { await api.stop(mine.runId); return; }
  if (!active.name && !(await openAccounts())) return;
  await startGame(state.account.id);
};
$('playMoreBtn').onclick = () => openAccounts();

const STAGE_WEIGHT = { meta: [0, 2], client: [2, 6], libraries: [6, 25], assets: [25, 70], java: [70, 95], mods: [95, 99], done: [100, 100] };
function setProgress(label, done, total, stage) {
  const [a, b] = STAGE_WEIGHT[stage] || [0, 100];
  const pct = a + (b - a) * (total ? done / total : 0);
  $('progressFill').style.width = pct.toFixed(1) + '%';
  $('progressLabel').textContent = label;
  $('progressCount').textContent = total > 1 ? `${done} / ${total}` : '';
}

api.on('progress', p => setProgress(p.label, p.done, p.total, p.stage));
api.on('status', async s => {
  state = await api.getState();
  if (s.state === 'running') toast(current.luaSupported ? 'Game started. In game: Right Shift = scripts, F9 = Lua console' : 'Game started');
  if (s.state === 'idle' && s.code && s.code !== 0) { toast('The game closed with an error. Details are in the Console tab.', true); switchTab('console'); }
  render();
});
// VS Code asked the launcher to show a script ("Open in Luancher")
api.on('link', async m => {
  if (!m || m.type !== 'open') return;
  try {
    if (m.id && state.selected !== m.id) {
      state = await call(api.selectInstance, m.id);
      closeEditor();
      render();
    }
    switchTab('scripts');
    if (m.name) setTimeout(() => openScript(m.name).catch(() => {}), 300);
  } catch { /* the instance is gone */ }
});
api.on('window', w => { $('maxIcon').querySelector('use').setAttribute('href', w.maximized ? '#i-restore' : '#i-max'); });

// ---------------------------------------------------------------- bridge (game connection)
// With several games of this instance, Run / Reset / the Lua prompt go to the picked game or to all of them.
async function updateTargets() {
  let list = [];
  try { list = await api.bridge.list(current.id); } catch { list = []; }
  const sel = $('gameTarget');
  const key = list.map(g => g.pid + ':' + g.player).join(',');
  if (sel.dataset.key !== key) {
    const old = sel.value;
    sel.innerHTML = '';
    if (list.length > 1) {
      const all = el('option', null, 'All games'); all.value = 'all'; sel.appendChild(all);
      for (const g of list) { const o = el('option', null, g.player || 'Game ' + g.pid); o.value = String(g.pid); sel.appendChild(o); }
      sel.value = [...sel.options].some(o => o.value === old) ? old : 'all';
    }
    sel.dataset.key = key;
  }
  sel.hidden = list.length < 2;
}
const target = () => { const sel = $('gameTarget'); return sel.hidden || !sel.value ? null : sel.value === 'all' ? 'all' : Number(sel.value); };
async function pollBridge() {
  let up = false;
  if (current && state && gamesHere().length) {
    try { up = await api.bridge.available(current.id); } catch { up = false; }
    if (up) await updateTargets();
  }
  if (up !== bridgeUp) {
    bridgeUp = up;
    $('bridgePill').hidden = !up;
    if (up) sendBreakpoints();
    updatePrompt();
    updateEditorButtons();
  }
}
setInterval(pollBridge, 1500);

function updatePrompt() {
  const form = $('promptForm');
  if (!form || !current) return;
  form.classList.toggle('off', !bridgeUp);
  $('promptInput').placeholder = bridgeUp
    ? 'Run Lua in the game, e.g. print(Services.PlayerService.GetPosition())   (Up / Down = history)'
    : (current.luaSupported ? 'Start the game to run Lua here' : `Lua needs a Minecraft ${state.luaVersion} instance`);
}

// ---------------------------------------------------------------- console
const LEVELS = { INFO: true, WARN: true, ERROR: true };
const isLua = entry => /\] (Luancher|LuaRuntime|Lua)\b|\[Luancher\]/.test(entry.text);
function lineVisible(entry) {
  const lvl = entry.level === 'FATAL' ? 'ERROR' : entry.level === 'DEBUG' ? 'INFO' : entry.level;
  if (LEVELS[lvl] === false) return false;
  if ($('luaOnly').checked && !isLua(entry)) return false;
  const q = $('logSearch').value.trim().toLowerCase();
  return !q || entry.text.toLowerCase().includes(q);
}
function makeLine(entry) {
  return el('div', 'l-' + (entry.level === 'INPUT' ? 'INPUT' : isLua(entry) && entry.level === 'INFO' ? 'LUA' : entry.level), entry.text);
}
function redrawLog() {
  const log = $('log');
  log.innerHTML = '';
  const frag = document.createDocumentFragment();
  for (const e of logLines) if (lineVisible(e)) frag.appendChild(makeLine(e));
  if (!logLines.length) log.appendChild(el('div', 'empty', 'Game logs appear here after you click Play.'));
  log.appendChild(frag);
  log.scrollTop = log.scrollHeight;
}
function pushLog(entry) {
  if (typeof entry === 'string') entry = { level: 'INFO', text: entry };
  logLines.push(entry);
  const log = $('log');
  if (logLines.length === 1) log.innerHTML = '';
  if (logLines.length > MAX_LOG) { logLines.splice(0, 1000); redrawLog(); return; }
  if ((entry.level === 'ERROR' || entry.level === 'FATAL') && activeTab !== 'console') $('consoleDot').hidden = false;
  if (!lineVisible(entry)) return;
  const stick = log.scrollTop + log.clientHeight >= log.scrollHeight - 30;
  log.appendChild(makeLine(entry));
  if (stick) log.scrollTop = log.scrollHeight;
}
api.on('log', pushLog);
document.querySelectorAll('.filters input[data-level]').forEach(cb => {
  cb.onchange = () => { LEVELS[cb.dataset.level] = cb.checked; redrawLog(); };
});
$('luaOnly').onchange = redrawLog;
$('logSearch').oninput = redrawLog;
$('clearLogBtn').onclick = () => { logLines.length = 0; redrawLog(); };
$('copyLogBtn').onclick = async () => {
  await api.copy(logLines.filter(lineVisible).map(e => e.text).join('\n'));
  toast('Logs copied');
};
const history = [];
let historyPos = 0;
$('promptForm').onsubmit = async e => {
  e.preventDefault();
  const input = $('promptInput');
  const code = input.value.trim();
  if (!code) return;
  if (!bridgeUp) { toast(current.luaSupported ? 'Start the game first' : `Lua needs Minecraft ${state.luaVersion}`, true); return; }
  history.push(code);
  historyPos = history.length;
  input.value = '';
  try { await api.bridge.eval(current.id, code, target()); } catch (err) { toast(errText(err), true); }
};
$('promptInput').addEventListener('keydown', e => {
  if (e.key === 'ArrowUp' && historyPos > 0) { e.preventDefault(); $('promptInput').value = history[--historyPos]; }
  if (e.key === 'ArrowDown') { e.preventDefault(); historyPos = Math.min(history.length, historyPos + 1); $('promptInput').value = history[historyPos] || ''; }
});

// ---------------------------------------------------------------- tabs
function switchTab(name) {
  activeTab = name;
  document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === name));
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === 'tab-' + name));
  if (name === 'console') { $('consoleDot').hidden = true; const log = $('log'); log.scrollTop = log.scrollHeight; }
  refreshTab();
}
function refreshTab() {
  if (activeTab === 'scripts' || activeTab === 'overview') loadScripts();
  if (activeTab === 'mods' || activeTab === 'overview') loadInstalledMods();
  if (activeTab === 'mods' && modSub === 'browse' && (!modState.loaded || modState.instance !== current.id)) searchMods(true);
  if (activeTab === 'addons') loadAddons();
  if (activeTab === 'docs') loadDocs();
}
document.querySelectorAll('.tab').forEach(t => { t.onclick = () => switchTab(t.dataset.tab); });

// ---------------------------------------------------------------- scripts
const editor = new window.LuaEditor({
  textarea: $('codeArea'), highlight: $('highlight'), gutter: $('gutter'), popup: $('completions'), minimap: $('minimap'),
  onChange: () => {
    if (!script.name) return;
    if (!script.dirty) { script.dirty = true; markDirty(); }
    $('savedHint').textContent = '';
    checkSyntaxSoon();
  },
  onRun: () => runScript(),
  onBreakpoints: lines => { saveBreakpoints(lines); sendBreakpoints(); },
});

// the icon of a script file: Lua, Python or blocks (by extension, .m* too)
function fileIcon(name) {
  const n = String(name || '').toLowerCase();
  const kind = /\.(blocks\.lua|mblock|block)$/.test(n) ? 'blk' : /\.m?py$/.test(n) ? 'py' : 'lua';
  return icon('lang-' + kind, 'lang-icon');
}

let scriptFiles = [];
async function loadScripts() {
  await refreshAddonState();
  refreshScriptTools();
  let files = [];
  try { files = await api.listScripts(current.id); } catch { files = []; }
  scriptFiles = files;
  $('ovScripts').textContent = files.length;
  const ul = $('scriptList');
  ul.innerHTML = '';
  let folder = null;
  for (const f of files) {
    const slash = f.name.lastIndexOf('/');
    const dir = slash < 0 ? '' : f.name.slice(0, slash);
    if (dir !== (folder || '') && dir) {
      const h = el('li', 'folder');
      h.append(icon('folder'), document.createTextNode(dir));
      ul.appendChild(h);
    }
    folder = dir;
    const li = el('li', dir ? 'sub' : '');
    li.append(fileIcon(f.name), el('span', null, f.name.slice(slash + 1)));
    li.title = f.name;
    li.dataset.name = f.name;
    if (f.name === script.name) li.classList.add('active');
    if (f.name === script.name && script.dirty) li.classList.add('dirty');
    li.onclick = () => openScript(f.name);
    ul.appendChild(li);
  }
  if (!files.length) ul.appendChild(el('li', 'folder', current.luaSupported ? 'No scripts yet' : 'Lua needs ' + state.luaVersion));
  if (script.name && !files.some(f => f.name === script.name)) closeEditor();
}
// ---------------------------------------------------------------- live syntax check (Lua with luaparse, Python with the translator's parser)
let syntaxTimer = null;
function checkSyntaxSoon(delay = 450) {
  clearTimeout(syntaxTimer);
  syntaxTimer = setTimeout(checkSyntax, delay);
}
function checkSyntax() {
  const box = $('syntaxStatus');
  const lang = script.name && !script.blocks ? langOf(script.name) : null;
  if (!lang || !editor.value.trim()) { box.hidden = true; editor.setError(0); return; }
  let line = 0, msg = '';
  try {
    if (lang === 'python') window.CodeTranslate.pyToLua(editor.value);
    else window.luaparse.parse(editor.value, { luaVersion: '5.1' });
  } catch (err) {
    const text = errText(err);
    const m = text.match(/^\[(\d+):(\d+)\]\s*(.*)$/) || text.match(/^Python line (\d+):\s*(.*)$/);
    if (m) { line = Number(m[1]); msg = m[3] !== undefined ? m[3] : m[2]; } else msg = text;
  }
  box.hidden = false;
  box.className = 'syntax-status ' + (msg ? 'bad' : 'ok');
  box.textContent = msg ? (line ? `Line ${line}: ` : '') + msg : '✓ No syntax errors';
  box.title = msg ? 'Click to go to the line' : (lang === 'python' ? 'Python' : 'Lua 5.1') + ' syntax is fine';
  box.onclick = line ? () => editor.gotoLine(line) : null;
  editor.setError(line, msg);
}

function markDirty() {
  document.querySelectorAll('#scriptList li').forEach(li => li.classList.toggle('dirty', li.dataset.name === script.name && script.dirty));
}

function updateEditorButtons() {
  const has = Boolean(script.name);
  $('saveScriptBtn').disabled = !has;
  $('deleteScriptBtn').disabled = !has;
  $('runScriptBtn').disabled = !has || !bridgeUp;
  $('resetGameBtn').disabled = !bridgeUp;
  $('runScriptBtn').title = bridgeUp ? 'Save and run in game (F5). Every click is a new run' : 'Start the game to run scripts from here';
  updateLangSwitch();
}

function closeEditor() {
  setBlockMode(false);
  script = { name: null, dirty: false };
  editor.value = '';
  editor.disabled = true;
  checkSyntaxSoon(0);
  $('editorName').textContent = 'Choose a script';
  $('savedHint').textContent = '';
  updateEditorButtons();
}

async function openScript(name) {
  if (script.dirty && name !== script.name && !(await confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard'))) return;
  const content = await call(api.readScript, current.id, name);
  const blocks = blockEditorFor(name);
  script = { name, dirty: false, blocks };
  editor.disabled = false;
  editor.lang = langOf(name) === 'python' ? 'python' : 'lua';
  editor.value = content;
  setBlockMode(blocks);
  if (blocks) {
    try { window.ScratchCode.load(content); } catch (err) { toast('Could not open the blocks: ' + errText(err), true); }
    script.dirty = false;
  }
  editor.measureChar();
  editor.canBreak = langOf(name) === 'lua';
  editor.setBreakpoints(editor.canBreak ? loadBreakpoints(name) : []);
  editor.setPausedLine(debugState && debugState.script === name ? debugState.line : 0);
  sendBreakpoints();
  checkSyntaxSoon(0);
  $('editorName').textContent = name;
  $('savedHint').textContent = '';
  updateEditorButtons();
  document.querySelectorAll('#scriptList li').forEach(li => li.classList.toggle('active', li.dataset.name === name));
  markDirty();
}

async function saveScript() {
  if (!script.name) return false;
  if (script.blocks) {
    editor.value = window.ScratchCode.serialize(script.name);
    if (!$('blockLua').hidden) showBlockLua();
  }
  await call(api.writeScript, current.id, script.name, editor.value);
  script.dirty = false;
  markDirty();
  $('savedHint').textContent = bridgeUp ? 'Saved' : 'Saved. In game: Right Shift, then Run';
  return true;
}
async function runScript() {
  if (!script.name) return;
  if (!bridgeUp) { toast('Start the game first, then Run sends the script to it', true); return; }
  await saveScript();
  await sendBreakpoints();
  try {
    const r = await api.bridge.run(current.id, script.name, target());
    if (r && r.ok === false) toast(r.error || 'Could not run the script', true);
    else { $('savedHint').textContent = 'Running'; toast(`${script.name} is running in game`); }
  } catch (err) { toast(errText(err), true); }
}

document.addEventListener('keydown', e => {
  if (e.ctrlKey && e.key.toLowerCase() === 's' && activeTab === 'scripts') { e.preventDefault(); saveScript(); }
  if (debugState && activeTab === 'scripts' && (e.key === 'F8' || e.key === 'F10')) { e.preventDefault(); debugCommand(e.key === 'F8' ? 'continue' : 'step'); }
});

// ---- debugger: click a line number for a breakpoint. A script that reaches one waits in the game; the panel under the
// code shows its variables and call stack, and Continue / Step / Stop answer it. Breakpoints are kept per script.
const bpKey = name => `luancher.bp.${current.id}.${name}`;
function loadBreakpoints(name) {
  try { return (JSON.parse(localStorage.getItem(bpKey(name))) || []).filter(n => Number.isInteger(n) && n > 0); } catch { return []; }
}
function saveBreakpoints(lines) {
  if (!script.name) return;
  if (lines.length) localStorage.setItem(bpKey(script.name), JSON.stringify(lines)); else localStorage.removeItem(bpKey(script.name));
  showBreakpointCount();
}
function showBreakpointCount() {
  const n = editor.breakpoints.size, box = $('dbgCount');
  box.hidden = !n || !script.name;
  box.textContent = n;
}
async function sendBreakpoints() {
  showBreakpointCount();
  if (!bridgeUp || !script.name || langOf(script.name) !== 'lua') return;
  try { await api.bridge.debugBreakpoints(current.id, script.name, [...editor.breakpoints].sort((a, b) => a - b), 'all'); } catch { /* the game may be closing */ }
}
let debugState = null, debugBusy = false, debugToastId = 0;
async function pollDebugger() {
  if (debugBusy || !current) return;
  if (!bridgeUp) { if (debugState) showDebugState(null); return; }
  debugBusy = true;
  try {
    const st = await api.bridge.debugState(current.id, 'all');
    showDebugState(st && st.paused ? st : null);
  } catch { showDebugState(null); }
  debugBusy = false;
}
setInterval(pollDebugger, 400);
function showDebugState(st) {
  const was = debugState;
  if (was && st && was.id === st.id && was.pid === st.pid) return;
  debugState = st;
  $('debugPanel').hidden = !st;
  editor.setPausedLine(st && st.script === script.name ? st.line : 0);
  if (!st) return;
  $('dbgLine').textContent = st.line + (st.script !== script.name ? ' · ' + st.script : '');
  const table = $('dbgVars');
  table.innerHTML = '';
  for (const v of st.variables || []) {
    const tr = el('tr', v.scope === 'upvalue' ? 'up' : '');
    tr.title = v.scope;
    tr.append(el('td', 'v-name', v.name), el('td', 'v-type', v.type), el('td', 'v-val', v.value));
    table.appendChild(tr);
  }
  if (!(st.variables || []).length) { const tr = el('tr'); tr.appendChild(el('td', 'debug-empty', 'No local variables here')); table.appendChild(tr); }
  const stack = $('dbgStack');
  stack.innerHTML = '';
  for (const fr of st.stack || []) {
    const d = el('div', null, fr);
    const m = String(fr).match(/:(\d+)$/);
    if (m && st.script === script.name) d.onclick = () => editor.gotoLine(Number(m[1]));
    stack.appendChild(d);
  }
  if (st.id !== debugToastId) {
    debugToastId = st.id;
    if (activeTab !== 'scripts' || st.script !== script.name) {
      toast('A script is paused at a breakpoint', false, { label: 'Show', run: async () => { switchTab('scripts'); if (st.script !== script.name && scriptFiles.some(f => f.name === st.script)) await openScript(st.script); } });
    }
  }
}
async function debugCommand(command) {
  if (!debugState) return;
  const pid = debugState.pid;
  showDebugState(null);
  try { await api.bridge.debugCommand(current.id, command, pid || 'all'); } catch (err) { toast(errText(err), true); }
}
$('dbgContinue').onclick = () => debugCommand('continue');
$('dbgStep').onclick = () => debugCommand('step');
$('dbgStop').onclick = () => debugCommand('stop');
$('saveScriptBtn').onclick = saveScript;
$('runScriptBtn').onclick = runScript;
$('resetGameBtn').onclick = async () => {
  try { await api.bridge.reset(current.id, target()); $('savedHint').textContent = 'Reset: code ended, game changes undone'; } catch (err) { toast(errText(err), true); }
};
// New script, like VS Code: an empty row at the top of the list; type the name (the icon follows the extension:
// .lua / .mlua, .py / .mpy, .mblock / .block), Enter makes it, Esc or an empty name cancels.
const NAME_OK = /^([^\/:*?"<>|.][^\/:*?"<>|]{0,40}\/){0,3}[^\/:*?"<>|.][^\/:*?"<>|]{0,59}$/;
function scriptFileName(typed) {
  const t = typed.trim();
  return /\.(lua|mlua|py|mpy|mblock|block)$/i.test(t) ? t : t + '.lua';
}
$('newScriptBtn').onclick = () => {
  const ul = $('scriptList');
  const old = ul.querySelector('.new-row');
  if (old) { old.querySelector('input').focus(); return; }
  const li = el('li', 'new-row');
  let ico = fileIcon('x.lua');
  const input = el('input', 'new-name');
  input.placeholder = 'name.lua, .py, .mblock...';
  input.spellcheck = false;
  const hint = el('li', 'new-hint');
  hint.hidden = true;
  li.append(ico, input);
  ul.prepend(li);
  li.after(hint);
  input.focus();
  let done = false;
  const close = () => { done = true; li.remove(); hint.remove(); };
  const check = () => {
    const t = input.value.trim();
    const next = fileIcon(t ? scriptFileName(t) : 'x.lua');
    ico.replaceWith(next); ico = next;
    let msg = '', bad = false;
    if (t && !NAME_OK.test(t)) { msg = 'This file name is not allowed'; bad = true; }
    else if (t) {
      const file = scriptFileName(t);
      const k = langOf(file);
      if (scriptFiles.some(f => f.name === file)) msg = `${file} already exists: Enter opens it`;
      else if (k === 'python' && !addonOn.pycode) msg = 'Python scripts need the PyCode addon (Addons tab)';
      else if (k === 'blocks' && !addonOn.scratchcode) msg = 'Block scripts need the ScratchCode addon (Addons tab)';
    }
    hint.hidden = !msg; hint.textContent = msg; hint.classList.toggle('bad', bad);
    li.classList.toggle('bad', bad);
    return !bad;
  };
  const create = async () => {
    const t = input.value.trim();
    if (!t) { close(); return; }
    if (!check()) return;
    const file = scriptFileName(t);
    close();
    if (scriptFiles.some(f => f.name === file)) { await openScript(file); return; }
    const k = langOf(file);
    const template = k === 'python' ? PY_TEMPLATE(file)
      : k === 'blocks' ? (window.ScratchCode ? window.ScratchCode.starterFile(file) : `-- ${file}\n`)
      : `-- ${file}\n-- Run it in game (Right Shift) or with "Run" here. Reset (End in game) ends all code and undoes its changes.\n\nlocal ps = Services.PlayerService\n\nprint("Hello from " .. script.name)\n\nServices.RunService.Heartbeat:Connect(function()\n  if ps.InGame() then\n    -- runs every tick (20 times a second) until Reset\n  end\nend)\n`;
    await call(api.writeScript, current.id, file, template);
    script.dirty = false;
    await loadScripts();
    await openScript(file);
  };
  input.addEventListener('input', check);
  input.addEventListener('keydown', e => {
    if (e.key === 'Enter') { e.preventDefault(); create(); }
    if (e.key === 'Escape') { e.preventDefault(); close(); }
  });
  input.addEventListener('blur', () => setTimeout(() => { if (!done) { if (input.value.trim() && check()) create(); else close(); } }, 120));
};

// ---- PyCode and ScratchCode in the Scripts tab
const PY_TEMPLATE = file => `# ${file} (PyCode: Python, translated to Lua when it starts)
# Every Luancher service works the same: Services.PlayerService, Services.ChatService, Enum.KeyCode...

ps = Services.PlayerService

print(f"Hello from {script.name}")

def on_tick():
    if ps.InGame():
        pass  # runs every tick (20 times a second) until Reset

Services.RunService.Heartbeat.Connect(on_tick)
`;

function blockEditorFor(name) {
  return Boolean(addonOn.scratchcode && window.ScratchCode && window.ScratchCode.isBlockFile(name));
}

let blockMounted = false;
function setBlockMode(on) {
  $('codeWrap').hidden = on;
  $('blockWrap').hidden = !on;
  $('showLuaBtn').hidden = !on;
  if (!on) { $('blockLua').hidden = true; $('showLuaBtn').classList.remove('active'); return; }
  if (!blockMounted) {
    window.ScratchCode.mount($('blocklyDiv'), () => {
      if (!script.name || !script.blocks) return;
      if (!script.dirty) { script.dirty = true; markDirty(); }
      $('savedHint').textContent = '';
      if (!$('blockLua').hidden) showBlockLua();
    });
    blockMounted = true;
  }
  requestAnimationFrame(() => window.ScratchCode.resize());
}

function showBlockLua() {
  $('blockLua').innerHTML = window.highlightLua(window.ScratchCode.toLua(script.name));
}
$('showLuaBtn').onclick = () => {
  const pre = $('blockLua');
  pre.hidden = !pre.hidden;
  $('showLuaBtn').classList.toggle('active', !pre.hidden);
  if (!pre.hidden) showBlockLua();
  requestAnimationFrame(() => window.ScratchCode.resize());
};
window.addEventListener('resize', () => { if (script.blocks) window.ScratchCode.resize(); });

function refreshScriptTools() {
  $('newBlockBtn').hidden = !addonOn.scratchcode;
  if (typeof updateLangSwitch === 'function') updateLangSwitch();
  // a block file that is open while ScratchCode is turned off (or on) opens again in the right editor
  if (script.name && !script.dirty && Boolean(script.blocks) !== blockEditorFor(script.name)) openScript(script.name);
}

$('newBlockBtn').onclick = async () => {
  const name = await prompt({
    title: 'New block script', text: 'Name of the block script (ScratchCode). It is saved as name.mblock', value: 'my_blocks', ok: 'Create',
    validate: v => (/^([^\\/:*?"<>|.][^\\/:*?"<>|]{0,40}\/)?[^\\/:*?"<>|.][^\\/:*?"<>|]{0,59}$/.test(v) ? null : 'This file name is not allowed'),
  });
  if (!name) return;
  const file = name.replace(/\.(blocks\.lua|mblock|block)$/i, '') + '.mblock';
  if (scriptFiles.some(f => f.name === file)) { await openScript(file); return; }
  await call(api.writeScript, current.id, file, window.ScratchCode.starterFile(file));
  script.dirty = false;
  await loadScripts();
  await openScript(file);
};

// ---- language switch (top right of the editor): mBlock / mLua / mPy. Picking another language translates the script.
const LANG_EXT = { blocks: '.block', lua: '.lua', python: '.py' };
const M_EXT = { blocks: '.mblock', lua: '.mlua', python: '.mpy' };
// every script extension, longest first: the language and the "m" family (.mlua, .mpy, .mblock)
const SCRIPT_EXT = /\.(blocks\.lua|mblock|block|mlua|lua|mpy|py)$/i;
const LANG_NAME = { blocks: 'blocks', lua: 'Lua', python: 'Python' };
function langOf(name) {
  if (/\.(blocks\.lua|mblock|block)$/i.test(name || '')) return 'blocks';
  if (/\.m?py$/i.test(name || '')) return 'python';
  return 'lua';
}
function updateLangSwitch() {
  const lang = script.name ? langOf(script.name) : null;
  document.querySelectorAll('#langSwitch button').forEach(b => {
    const l = b.dataset.lang;
    b.disabled = !script.name || !current || !current.luaSupported;
    b.classList.toggle('active', l === lang);
    const off = (l === 'blocks' && !addonOn.scratchcode) || (l === 'python' && !addonOn.pycode);
    b.classList.toggle('off', off);
  });
}
async function ensureAddon(id, label) {
  if (addonOn[id]) return true;
  if (!(await confirmBox(`${label} is off`, `${label} is an addon. Turn it on for this instance and translate the script?`, 'Turn on'))) return false;
  await call(api.addons.set, current.id, id, true);
  await refreshAddonState();
  refreshScriptTools();
  return Boolean(addonOn[id]);
}
async function switchLanguage(to) {
  if (!script.name) return;
  const from = langOf(script.name);
  if (to === from) return;
  if (to === 'blocks' && !(await ensureAddon('scratchcode', 'ScratchCode'))) return;
  if (to === 'python' && !(await ensureAddon('pycode', 'PyCode'))) return;
  const T = window.CodeTranslate;
  if (from === 'blocks') oldBlocksText = window.ScratchCode.serialize(script.name);
  // the code as it is now in the editor, as Lua (blocks and Python first become Lua)
  let text, raw = 0;
  try {
    const full = from === 'blocks' ? window.ScratchCode.toLua(script.name) : null;
    const lua = from === 'blocks' ? T.cleanBlocksLua(full) : from === 'python' ? T.pyToLua(editor.value) : editor.value;
    if (to === 'lua') text = lua;
    else if (to === 'python') text = T.luaToPy(full || lua);  // the whole blocks text: luaToPy drops the 'local a, b' line itself
    else {
      const r = T.luaToBlocks(lua);
      raw = r.raw;
      setBlockMode(true);
      window.ScratchCode.loadState(r.state);
      text = null;
    }
  } catch (err) {
    if (to === 'blocks') setBlockMode(Boolean(script.blocks));
    const msg = errText(err).replace(/^\[(\d+):(\d+)\]/, 'line $1:');
    toast(`Could not translate to ${LANG_NAME[to]}: ${msg}. Fix it first, nothing was changed`, true);
    return;
  }
  const base = script.name.replace(SCRIPT_EXT, '');
  const file = base + (/\.m(lua|py|block)$/i.test(script.name) ? M_EXT : LANG_EXT)[to];
  if (scriptFiles.some(f => f.name === file) && !(await confirmBox('Replace file', `${file} already exists. Replace it with the translated script?`, 'Replace'))) {
    if (to === 'blocks') { setBlockMode(Boolean(script.blocks)); if (script.blocks) await openScript(script.name); }
    return;
  }
  const old = script.name;
  const oldText = from === 'blocks' ? oldBlocksText : editor.value;
  if (to === 'blocks') text = window.ScratchCode.serialize(file);
  // look before changing: the old code next to the new one
  const shown = to === 'blocks' ? T.cleanBlocksLua(text) : text;
  const ok = await dialog({
    title: `Translate to ${LANG_NAME[to]}?`, wide: true, ok: 'Change',
    text: `${old} becomes ${file}. The old file goes to the Recycle Bin, and "Undo" brings it back.`
      + (to === 'blocks' ? ` Right: the Lua the blocks make${raw ? ` (${raw} part${raw === 1 ? '' : 's'} stay as Lua code blocks)` : ''}.` : ''),
    fields: [], content: previewPanes(old, from, oldText, file, to, shown),
  });
  if (!ok) {
    if (to === 'blocks') setBlockMode(false);
    return;
  }
  $('langSwitch').classList.add('busy');
  try {
    await call(api.writeScript, current.id, file, text);
    await call(api.deleteScript, current.id, old);
    script.dirty = false;
    await loadScripts();
    await openScript(file);
  } finally { $('langSwitch').classList.remove('busy'); }
  toast(`Translated to ${LANG_NAME[to]}: ${file}. The old ${old} is in the Recycle Bin`, false, {
    label: 'Undo',
    run: async () => {
      await call(api.writeScript, current.id, old, oldText);
      if (file !== old) await call(api.deleteScript, current.id, file);
      script.dirty = false;
      await loadScripts();
      await openScript(old);
      toast(`Back to ${old}`);
    },
  });
}
let oldBlocksText = '';

function previewPanes(oldName, from, oldText, newName, to, newText) {
  const pane = (name, lang, code) => {
    const box = el('div', 'tr-pane');
    box.appendChild(el('div', 'tr-name', name));
    const pre = el('pre', 'tr-code');
    const light = lang === 'python' ? window.highlightPy : window.highlightLua;
    pre.innerHTML = light ? light(code) : code.replace(/[&<>]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
    box.appendChild(pre);
    return box;
  };
  const wrap = el('div', 'tr-preview');
  wrap.append(pane(oldName, from, from === 'blocks' ? window.CodeTranslate.cleanBlocksLua(oldText) : oldText), pane(newName, to, newText));
  return wrap;
}
document.querySelectorAll('#langSwitch button').forEach(b => { b.onclick = () => switchLanguage(b.dataset.lang); });

$('deleteScriptBtn').onclick = async () => {
  if (!script.name || !(await confirmBox('Move to Recycle Bin', `Move ${script.name} to the Recycle Bin?`, 'Move'))) return;
  await call(api.deleteScript, current.id, script.name);
  closeEditor();
  loadScripts();
  toast('Moved to the Recycle Bin');
};

// ---------------------------------------------------------------- mods
let modSub = 'browse';
const modState = { query: '', offset: 0, total: 0, loaded: false, instance: null, installedIds: new Set(), busy: new Set() };

document.querySelectorAll('.subtab').forEach(b => {
  b.onclick = () => {
    modSub = b.dataset.sub;
    document.querySelectorAll('.subtab').forEach(x => x.classList.toggle('active', x === b));
    $('modBrowse').hidden = modSub !== 'browse';
    $('modMore').hidden = modSub !== 'browse' || modState.offset >= modState.total;
    $('modInstalled').hidden = modSub !== 'installed';
    $('modSearchWrap').hidden = modSub !== 'browse';
    $('modSort').hidden = modSub !== 'browse';
    if (modSub === 'installed') loadInstalledMods(); else if (!modState.loaded) searchMods(true);
  };
});
let searchTimer = null;
$('modSearch').oninput = () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => searchMods(true), 350); };
$('modSort').onchange = () => searchMods(true);
$('modMore').onclick = () => searchMods(false);

function modNotice(text) { const n = $('modNotice'); n.hidden = !text; n.textContent = text || ''; }

async function loadInstalledMods() {
  let mods = [];
  try { mods = await api.mods.list(current.id); } catch { mods = []; }
  $('ovMods').textContent = mods.length;
  $('modCount').textContent = mods.length;
  modState.installedIds = new Set(mods.filter(m => m.projectId).map(m => m.projectId));
  const box = $('modInstalled');
  box.innerHTML = '';
  if (!mods.length) box.appendChild(el('div', 'empty-state', 'No mods yet. Fabric API and the Lua mod are added when you press Play.'));
  for (const m of mods) {
    const row = el('div', 'mod-row' + (m.enabled ? '' : ' off'));
    const ic = el('div', 'mod-icon');
    if (m.icon) { const img = el('img'); img.src = m.icon; img.alt = ''; ic.appendChild(img); } else ic.appendChild(icon('box'));
    const meta = el('div', 'meta');
    const t = el('div', 'mod-title', m.title);
    if (m.builtIn) t.appendChild(el('small', null, 'added by Luancher'));
    else if (m.dependency) t.appendChild(el('small', null, 'dependency'));
    meta.append(t, el('div', null, m.file + (m.version ? '  ·  ' + m.version : '')));
    row.append(ic, meta);
    if (!m.builtIn) {
      const sw = el('label', 'switch');
      const cb = el('input'); cb.type = 'checkbox'; cb.checked = m.enabled;
      cb.onchange = async () => { try { await api.mods.toggle(current.id, m.file, cb.checked); loadInstalledMods(); } catch (err) { toast(errText(err), true); cb.checked = !cb.checked; } };
      sw.append(cb, el('span'));
      sw.title = m.enabled ? 'Enabled' : 'Disabled';
      const del = el('button', 'icon-btn'); del.title = 'Move to Recycle Bin'; del.appendChild(icon('trash'));
      del.onclick = async () => {
        if (!(await confirmBox('Remove mod', `Move ${m.title} to the Recycle Bin?`, 'Remove'))) return;
        try { await api.mods.remove(current.id, m.file); loadInstalledMods(); renderModHits(); } catch (err) { toast(errText(err), true); }
      };
      row.append(sw, del);
    }
    box.appendChild(row);
  }
}

let modHits = [];
async function searchMods(reset) {
  if (current.loader !== 'fabric') {
    modNotice('This is a Vanilla instance. Mods need a Fabric instance.');
    $('modBrowse').innerHTML = '';
    $('modMore').hidden = true;
    return;
  }
  modNotice('');
  if (reset) { modState.offset = 0; modHits = []; }
  modState.instance = current.id;
  const q = $('modSearch').value.trim();
  const box = $('modBrowse');
  if (reset) { box.innerHTML = ''; box.appendChild(el('div', 'empty-state', 'Searching Modrinth…')); }
  try {
    const res = await api.mods.search(current.id, q, modState.offset, $('modSort').value);
    modState.total = res.total;
    modState.offset += res.hits.length;
    modState.loaded = true;
    modHits = modHits.concat(res.hits);
    renderModHits();
  } catch (err) {
    box.innerHTML = '';
    modNotice('Could not reach Modrinth: ' + errText(err));
  }
}

function renderModHits() {
  const box = $('modBrowse');
  box.innerHTML = '';
  if (!modHits.length && modState.loaded) box.appendChild(el('div', 'empty-state', `No mods found for Minecraft ${current.mcVersion}.`));
  for (const h of modHits) {
    const card = el('div', 'mod-card');
    const ic = el('div', 'mod-icon');
    if (h.icon) { const img = el('img'); img.src = h.icon; img.alt = ''; img.loading = 'lazy'; ic.appendChild(img); } else ic.appendChild(icon('box'));
    const body = el('div', 'mod-body');
    const title = el('div', 'mod-title', h.title);
    title.appendChild(el('small', null, 'by ' + h.author));
    body.append(title, el('div', 'mod-desc', h.description));
    const foot = el('div', 'mod-foot');
    const dl = el('span', 'stat'); dl.append(icon('download'), document.createTextNode(fmtNum(h.downloads)));
    foot.appendChild(dl);
    for (const c of h.categories.slice(0, 2)) foot.appendChild(el('span', 'tag', c));
    if (modState.installedIds.has(h.id)) {
      const mark = el('span', 'installed-mark'); mark.append(icon('check'), document.createTextNode('Installed'));
      foot.appendChild(mark);
    } else {
      const b = el('button', 'primary-btn');
      const busy = modState.busy.has(h.id);
      b.append(icon('download'), document.createTextNode(busy ? 'Installing…' : 'Install'));
      b.disabled = busy;
      b.onclick = () => installMod(h);
      foot.appendChild(b);
    }
    body.appendChild(foot);
    card.append(ic, body);
    box.appendChild(card);
  }
  $('modMore').hidden = modSub !== 'browse' || modState.offset >= modState.total;
}

async function installMod(h) {
  modState.busy.add(h.id);
  renderModHits();
  try {
    const titles = await api.mods.install(current.id, h.id);
    toast(titles.length > 1 ? `Installed ${titles[0]} and ${titles.length - 1} dependencies` : `Installed ${h.title}`);
  } catch (err) { toast(errText(err), true); }
  modState.busy.delete(h.id);
  await loadInstalledMods();
  renderModHits();
}

// ---------------------------------------------------------------- addons and imports
// Addons (ScratchCode, PyCode) are switched on per instance. Imports are Lua modules copied to scripts/libraries.
let addonOn = {};
async function refreshAddonState() {
  try {
    const list = await api.addons.list(current.id);
    addonOn = Object.fromEntries(list.map(a => [a.id, a.enabled]));
    return list;
  } catch { addonOn = {}; return []; }
}

async function loadAddons() {
  const box = $('addonList');
  const list = await refreshAddonState();
  box.innerHTML = '';
  for (const a of list) {
    const card = el('div', 'addon');
    const head = el('div', 'addon-head');
    const ic = el('div', 'addon-icon'); ic.appendChild(icon(a.icon || 'puzzle'));
    const t = el('div');
    t.append(el('h3', null, a.name), el('div', 'tagline', a.tagline));
    head.append(ic, t);
    const actions = el('div', 'addon-actions');
    const st = el('span', 'state' + (a.enabled ? '' : ' off'));
    st.append(icon(a.enabled ? 'check' : 'info'), document.createTextNode(a.enabled ? 'On' : 'Off'));
    actions.appendChild(st);
    const btn = el('button', a.enabled ? 'ghost-btn' : 'primary-btn');
    btn.append(icon(a.enabled ? 'close' : 'check'), document.createTextNode(a.enabled ? 'Turn off' : 'Turn on'));
    btn.onclick = async () => {
      await call(api.addons.set, current.id, a.id, !a.enabled);
      toast(`${a.name} ${a.enabled ? 'turned off' : 'turned on'}`);
      await loadAddons();
      if (typeof refreshScriptTools === 'function') refreshScriptTools();
    };
    actions.appendChild(btn);
    card.append(head, el('p', null, a.description), actions);
    box.appendChild(card);
  }
  await loadImports();
}

async function loadImports() {
  const box = $('importList');
  let list = [];
  try { list = await api.imports.list(current.id); } catch (err) { toast(errText(err), true); }
  box.innerHTML = '';
  for (const a of list) {
    const card = el('div', 'addon');
    const head = el('div', 'addon-head');
    const ic = el('div', 'addon-icon'); ic.appendChild(icon(a.icon || 'puzzle'));
    const t = el('div');
    t.append(el('h3', null, a.name), el('div', 'tagline', a.tagline));
    head.append(ic, t);
    const pre = el('pre');
    pre.innerHTML = window.highlightLua(a.example).replace(/\n$/, '');
    const actions = el('div', 'addon-actions');
    const st = el('span', 'state' + (a.installed ? '' : ' off'));
    st.append(icon(a.installed ? 'check' : 'info'), document.createTextNode(a.installed ? (a.outdated ? 'Installed (update available)' : 'Installed') : 'Not installed'));
    actions.appendChild(st);
    const copy = el('button', 'ghost-btn'); copy.append(icon('copy'), document.createTextNode('Copy example'));
    copy.onclick = async () => { await api.copy(a.example); toast('Example copied'); };
    actions.appendChild(copy);
    if (a.installed) {
      const rm = el('button', 'ghost-btn danger'); rm.append(icon('trash'), document.createTextNode('Remove'));
      rm.onclick = async () => { await call(api.imports.remove, current.id, a.id); toast(`${a.name} moved to the Recycle Bin`); loadImports(); };
      actions.appendChild(rm);
    }
    if (!a.installed || a.outdated) {
      const ins = el('button', 'primary-btn'); ins.append(icon('download'), document.createTextNode(a.outdated ? 'Update' : 'Install'));
      ins.onclick = async () => { await call(api.imports.install, current.id, a.id); toast(`${a.name} installed in scripts/libraries`); loadImports(); };
      actions.appendChild(ins);
    }
    card.append(head, el('p', null, a.description), pre, actions);
    box.appendChild(card);
  }
  if (!current.luaSupported) {
    const n = el('div', 'notice');
    n.append(icon('info'), el('div', null, `Addons and imports work in a Minecraft ${state.luaVersion} instance, where the Lua mod runs.`));
    $('addonList').prepend(n);
  }
}

// ---------------------------------------------------------------- docs
// Two views: Reference (every function from api.json as a card with an example you can run, edit or copy)
// and Guide (the hand-written markdown reference, the same text the "Copy for AI" button copies).
let docText = null;
let docToc = [];
let docApi = null;
let docMode = 'ref';
const docCards = [];      // {card, hay, group}
const docGroups = [];     // {id, title, kind, section, count}
async function loadDocs() {
  if (docMode === 'ref') await loadRef();
  else if (docText === null || !docToc.length) {
    if (docText === null) { try { docText = await api.docs.get(); } catch { docText = '# Docs not found'; } }
    const { html, toc } = window.renderMarkdown(docText);
    $('docBody').innerHTML = html;
    docToc = toc.filter(t => t.level <= 3);
  }
  renderToc();
}
function setDocMode(mode) {
  docMode = mode;
  for (const b of document.querySelectorAll('.doc-mode')) b.classList.toggle('active', b.dataset.mode === mode);
  $('docRef').classList.toggle('hidden', mode !== 'ref');
  $('docBody').classList.toggle('hidden', mode !== 'guide');
  $('docSearch').placeholder = mode === 'ref' ? 'Search functions…' : 'Search the guide…';
  $('docHint').textContent = mode === 'ref'
    ? 'Every function with an example. Run an example in the game or copy it into a script.'
    : 'The whole reference is written so you can paste it into an AI and ask it to write scripts.';
  loadDocs();
}
for (const b of document.querySelectorAll('.doc-mode')) b.onclick = () => setDocMode(b.dataset.mode);

const cleanAbout = t => String(t || '').split('\n').map(l => l.replace(/^-{3,}\s*/, '')).filter(l => l.trim()).join(' ');
function exampleBlock(code) {
  const wrap = el('div', 'ref-ex');
  const pre = el('pre', 'ref-code');
  pre.innerHTML = window.highlightLua(code);
  const ta = el('textarea', 'ref-edit hidden');
  ta.value = code;
  ta.spellcheck = false;
  ta.rows = Math.min(14, code.split('\n').length + 1);
  const bar = el('div', 'ref-actions');
  const btn = (name, label, title) => { const b = el('button', 'ghost-btn small'); b.type = 'button'; b.title = title; b.append(icon(name), label); bar.appendChild(b); return b; };
  const run = btn('play', 'Run', 'Run this example in the game (the output goes to the Console tab)');
  const edit = btn('pencil', 'Edit', 'Change the example before you run it');
  const copy = btn('copy', 'Copy', 'Copy the example');
  const current = () => ta.classList.contains('hidden') ? code : ta.value;
  run.onclick = async () => {
    if (!bridgeUp) { toast('Start the game first, then the examples run in it', true); return; }
    try { await api.bridge.eval(current.id, current(), target()); toast('Sent to the game. The output is in the Console tab.'); }
    catch (err) { toast(errText(err), true); }
  };
  edit.onclick = () => {
    const editing = ta.classList.toggle('hidden') === false;
    pre.classList.toggle('hidden', editing);
    edit.lastChild.textContent = editing ? 'Done' : 'Edit';
    if (editing) ta.focus(); else pre.innerHTML = window.highlightLua(ta.value);
  };
  ta.addEventListener('keydown', e => {
    if (e.key === 'Tab') { e.preventDefault(); ta.setRangeText('  ', ta.selectionStart, ta.selectionEnd, 'end'); }
    if (e.key === 'Enter' && e.ctrlKey) { e.preventDefault(); run.onclick(); }
  });
  copy.onclick = async () => { await api.copy(current()); toast('Example copied'); };
  wrap.append(pre, ta, bar);
  return wrap;
}
function refCard(sig, kind, desc, example, handwritten, group) {
  const card = el('div', 'ref-card');
  const head = el('div', 'ref-head');
  const name = el('code', 'ref-sig');
  name.innerHTML = window.highlightLua(sig);
  head.appendChild(name);
  const badge = el('span', 'ref-badge ' + kind, kind === 'fn' ? 'function' : kind);
  head.appendChild(badge);
  if (handwritten) head.appendChild(el('span', 'ref-badge hand', 'hand-written'));
  card.appendChild(head);
  if (desc) card.appendChild(el('p', 'ref-desc', desc));
  if (example) card.appendChild(exampleBlock(example));
  docCards.push({ card, hay: (sig + ' ' + (desc || '') + ' ' + (example || '')).toLowerCase(), name: sig.toLowerCase(), group });
  return card;
}
async function loadRef() {
  if (docApi) return;
  try { docApi = await api.docs.api(); } catch { docApi = { services: [], classes: [], enums: [] }; }
  const root = $('docRef');
  root.innerHTML = '';
  const addGroup = (id, title, kind, about) => {
    const sec = el('section', 'ref-group');
    sec.id = 'ref-' + id;
    const h = el('h2', null, title);
    h.appendChild(el('span', 'ref-kind', kind));
    sec.appendChild(h);
    if (about) sec.appendChild(el('p', 'ref-about', about));
    root.appendChild(sec);
    const g = { id: sec.id, title, kind, section: sec, count: 0 };
    docGroups.push(g);
    return g;
  };
  for (const s of docApi.services) {
    const g = addGroup(s.name, s.name, 'service', cleanAbout(s.about));
    for (const it of s.items) {
      const sig = it.kind === 'fn' ? `Services.${s.name}.${it.name}(${it.params || ''})` : `Services.${s.name}.${it.name}`;
      g.section.appendChild(refCard(sig, it.kind, it.desc, it.example, it.handwritten, g));
      g.count++;
    }
  }
  for (const c of docApi.classes) {
    const g = addGroup(c.name, c.name, 'object');
    for (const it of c.items) {
      const lower = c.name.charAt(0).toLowerCase() + c.name.slice(1);
      if (it.kind === 'field') {
        const desc = it.type ? `(${it.type}) ${it.desc || ''}` : it.desc;
        g.section.appendChild(refCard(`${lower}.${it.name}`, 'field', desc, it.example, it.handwritten, g));
        g.count++;
        continue;
      }
      const owner = it.sep === ':' ? lower : c.name;
      g.section.appendChild(refCard(`${owner}${it.sep}${it.name}(${it.params || ''})`, 'method', it.desc, it.example, it.handwritten, g));
      g.count++;
    }
  }
  if (docApi.enums && docApi.enums.length) {
    const g = addGroup('Enums', 'Enum', 'enums', 'Fixed lists of values. Type Enum.Name. in the editor to see every value.');
    const list = el('div', 'ref-enums');
    for (const e of docApi.enums) {
      const name = typeof e === 'string' ? e : e.name;
      const chip = el('code', 'ref-enum', 'Enum.' + name);
      list.appendChild(chip);
      docCards.push({ card: chip, hay: ('enum.' + name).toLowerCase(), name: ('enum.' + name).toLowerCase(), group: g });
    }
    g.section.appendChild(list);
  }
  root.appendChild(el('p', 'ref-empty hidden', 'Nothing found. Try another word, for example "break", "attack" or "hook".'));
}
function renderToc() {
  const q = $('docSearch').value.trim().toLowerCase();
  const ul = $('docToc');
  ul.innerHTML = '';
  if (docMode === 'ref') return renderRefToc(q, ul);
  let items = docToc;
  if (q) {
    // search headings and the text below each heading
    const body = $('docBody');
    items = docToc.filter(t => {
      if (t.text.toLowerCase().includes(q)) return true;
      const h = body.querySelector('#' + CSS.escape(t.id));
      let n = h && h.nextElementSibling, text = '';
      while (n && !/^H[1-3]$/.test(n.tagName)) { text += n.textContent; n = n.nextElementSibling; }
      return text.toLowerCase().includes(q);
    });
  }
  for (const t of items) {
    const li = el('li', 'h' + t.level + (q ? ' hit' : ''), t.text);
    li.onclick = () => { const target = $('docBody').querySelector('#' + CSS.escape(t.id)); target && target.scrollIntoView({ block: 'start' }); };
    ul.appendChild(li);
  }
  if (!items.length) ul.appendChild(el('li', null, 'Nothing found'));
}
function renderRefToc(q, ul) {
  // filter the cards: every word must appear; a word with ":" or "." also matches the signature (":Destroy")
  const words = q.split(/\s+/).filter(Boolean);
  const hits = new Map();
  for (const c of docCards) {
    const show = !words.length || words.every(w => (/^[:.]/.test(w) ? c.name : c.hay).includes(w));
    c.card.classList.toggle('hidden', !show);
    if (show) hits.set(c.group, (hits.get(c.group) || 0) + 1);
  }
  let any = false, lastKind = null;
  for (const g of docGroups) {
    const n = hits.get(g) || 0;
    g.section.classList.toggle('hidden', n === 0);
    if (!n) continue;
    any = true;
    if (g.kind !== lastKind) { ul.appendChild(el('li', 'h1', g.kind === 'service' ? 'Services' : g.kind === 'object' ? 'Objects' : 'Enums')); lastKind = g.kind; }
    const li = el('li', 'h2' + (words.length ? ' hit' : ''));
    li.append(el('span', null, g.title), el('span', 'toc-count', String(n)));
    li.onclick = () => g.section.scrollIntoView({ block: 'start' });
    ul.appendChild(li);
  }
  const empty = $('docRef').querySelector('.ref-empty');
  if (empty) empty.classList.toggle('hidden', any);
  if (!any) ul.appendChild(el('li', null, 'Nothing found'));
  if (words.length) $('docRef').scrollTop = 0;
}
let docSearchTimer = 0;
$('docSearch').oninput = () => { clearTimeout(docSearchTimer); docSearchTimer = setTimeout(renderToc, 120); };
$('docBody').addEventListener('click', e => {
  const a = e.target.closest('a[data-anchor]');
  if (!a) return;
  const target = $('docBody').querySelector('#' + CSS.escape(a.dataset.anchor));
  target && target.scrollIntoView({ block: 'start' });
});
$('docCopy').onclick = async () => {
  if (docText === null) { try { docText = await api.docs.get(); } catch { docText = ''; } }
  await api.copy(docText);
  toast('The whole API reference is in the clipboard. Paste it into your AI chat.');
};
$('docOpen').onclick = () => api.docs.open();

// ---------------------------------------------------------------- settings
$('settingsForm').memoryMb.oninput = e => { $('memoryValue').textContent = fmtGb(Number(e.target.value)); };
$('settingsForm').onsubmit = async e => {
  e.preventDefault();
  const f = e.target;
  state = await call(api.saveInstance, {
    id: current.id, name: f.name.value, memoryMb: f.memoryMb.value, width: f.width.value, height: f.height.value,
    jvmArgs: f.jvmArgs.value, javaPath: f.javaPath.value,
  });
  state = await call(api.setOption, 'closeOnLaunch', $('closeOnLaunch').checked);
  render();
  toast('Settings saved');
};
$('deleteInstanceBtn').onclick = async () => {
  if (!(await confirmBox('Remove instance', `Remove "${current.name}" from the list? Its files (worlds, scripts, mods) stay on disk.`, 'Remove'))) return;
  state = await call(api.deleteInstance, current.id);
  closeEditor();
  render();
  refreshTab();
};

// ---------------------------------------------------------------- account & instances
// Account manager: several Microsoft and offline accounts; the active one is used by PLAY, ▶ starts one more game.
function renderAccounts() {
  const box = $('accountList');
  box.innerHTML = '';
  if (!state.accounts.length) { box.appendChild(el('div', 'empty-accounts', 'No accounts yet. Add a Microsoft account or an offline name.')); return; }
  for (const a of state.accounts) {
    const row = el('div', 'account-row' + (a.active ? ' active' : ''));
    const av = el('div', 'avatar', a.name.slice(0, 2).toUpperCase());
    row.appendChild(av);
    const who = el('div', 'who');
    who.appendChild(el('b', null, a.name));
    const playing = a.playing.length ? ' · playing' : '';
    who.appendChild(el('small', null, (a.type === 'msa' ? 'Microsoft account' : 'Offline') + playing));
    row.appendChild(who);
    if (a.active) row.appendChild(el('span', 'tag', 'used by PLAY'));
    else {
      const use = el('button', 'ghost-btn', 'Use');
      use.type = 'button';
      use.title = 'Use this account for PLAY';
      use.onclick = async () => { state = await call(api.selectAccount, a.id); render(); renderAccounts(); };
      row.appendChild(use);
    }
    const play = el('button', 'icon-btn');
    play.type = 'button';
    play.title = a.playing.length ? 'Already playing' : 'Start a game with this account now (more games can run at once)';
    play.disabled = a.playing.length > 0 || state.busy;
    play.appendChild(icon('play'));
    play.onclick = async () => { $('accountsModal').hidden = true; await startGame(a.id); };
    row.appendChild(play);
    const del = el('button', 'icon-btn');
    del.type = 'button';
    del.title = 'Remove this account from Luancher';
    del.appendChild(icon('trash'));
    del.onclick = async () => {
      $('accountsModal').hidden = true;
      if (!(await confirmBox('Remove account', `Remove ${a.name} from Luancher? You can add it again later.`, 'Remove'))) { $('accountsModal').hidden = false; return; }
      state = await call(api.removeAccount, a.id);
      render();
      $('accountsModal').hidden = false;
      renderAccounts();
    };
    row.appendChild(del);
    box.appendChild(row);
  }
}
let accountsDone = null;
function openAccounts() {
  renderAccounts();
  $('accountsModal').hidden = false;
  return new Promise(resolve => { accountsDone = resolve; });
}
function closeAccounts() {
  $('accountsModal').hidden = true;
  if (accountsDone) { accountsDone(Boolean(state.account && state.account.name)); accountsDone = null; }
}
$('accountsClose').onclick = closeAccounts;
$('accountsModal').onclick = e => { if (e.target === $('accountsModal')) closeAccounts(); };
$('addMsaBtn').onclick = async () => {
  toast('Sign in in the Microsoft window');
  try {
    state = await api.loginMicrosoft();
    toast('Signed in as ' + state.account.name);
  } catch (err) { toast(errText(err), true); }
  render();
  renderAccounts();
};
$('addOfflineBtn').onclick = async () => {
  $('accountsModal').hidden = true;
  const name = await prompt({
    title: 'Offline name', text: 'Any name for singleplayer and offline servers. 3-16 characters: letters, digits or _.', value: '', ok: 'Add',
    validate: v => (/^[A-Za-z0-9_]{3,16}$/.test(v) ? null : 'The name must have 3-16 characters: letters, digits or _'),
  });
  if (name) { state = await call(api.setAccount, name); render(); }
  $('accountsModal').hidden = false;
  renderAccounts();
};
const editAccount = openAccounts;
$('editAccountBtn').onclick = editAccount;
$('accountCard').ondblclick = editAccount;

let versionCache = null;
$('newInstanceBtn').onclick = async () => {
  if (!versionCache) {
    try { versionCache = await api.listVersions(); } catch { versionCache = [{ id: state.luaVersion, lua: true }]; toast('Could not load the version list, offline?', true); }
  }
  const r = await dialog({
    title: 'New instance',
    text: 'A separate game folder with its own mods, scripts and worlds.',
    ok: 'Create',
    fields: [
      { name: 'name', label: 'Name', value: 'My instance' },
      { name: 'mcVersion', label: 'Minecraft version', type: 'select', value: state.luaVersion,
        options: versionCache.map(v => ({ value: v.id, label: v.id + (v.lua ? '   (Lua scripts)' : '') })),
        note: v => (v === state.luaVersion ? { ok: true, text: 'Lua scripts, addons and the mod menu work on this version.' }
          : { text: `Lua scripts work only on ${state.luaVersion}. This version gets Fabric and Modrinth mods.` }) },
      { name: 'loader', label: 'Mod loader', type: 'select', value: 'fabric',
        options: [{ value: 'fabric', label: 'Fabric (mods and Lua)' }, { value: 'vanilla', label: 'Vanilla (no mods)' }] },
    ],
    validate: v => (v.name ? null : 'Give it a name'),
  });
  if (!r) return;
  state = await call(api.createInstance, r);
  closeEditor();
  render();
  refreshTab();
};

document.querySelectorAll('[data-folder]').forEach(b => { b.onclick = () => call(api.openFolder, current.id, b.dataset.folder); });
document.querySelectorAll('[data-win]').forEach(b => { b.onclick = () => api.window(b.dataset.win); });
window.addEventListener('beforeunload', e => { if (script.dirty) { e.preventDefault(); e.returnValue = ''; } });

// ---------------------------------------------------------------- look (theme) and language (whole launcher)
const THEMES = [
  ['Green', '#3ddc84'], ['Yellow', '#f5c542'], ['Orange', '#ff9447'], ['Red', '#ff5d6c'], ['Pink', '#ff6fb5'],
  ['Purple', '#a77bff'], ['Blue', '#4d9fff'], ['Cyan', '#2ed3e6'], ['White', '#e8ebf2'],
];
const SECONDS = [['Blue', '#5b8cff'], ['Purple', '#9b6bff'], ['Cyan', '#2ed3e6'], ['Pink', '#ff6fb5'], ['Orange', '#ff9447'], ['Green', '#3ddc84'], ['Grey', '#8b93a7']];
// Background tones: bg, bg-2, panel, panel-2, panel-3, border, border-2, line, code, hover
const TONES = {
  midnight: ['Midnight', ['#0b0d12', '#0f1218', '#151922', '#1b2030', '#222839', '#252b3a', '#313a50', '#161b26', '#0e1117', '#151a24']],
  graphite: ['Graphite', ['#0e0e10', '#131316', '#1a1a1e', '#222227', '#2a2a30', '#2a2a31', '#3a3a43', '#1c1c21', '#111114', '#1c1c21']],
  navy: ['Navy', ['#08101f', '#0b1528', '#101c33', '#162540', '#1c2d4d', '#1f2f4f', '#2b3f66', '#132140', '#0a1324', '#12203a']],
  forest: ['Forest', ['#08100c', '#0b1611', '#111e17', '#17271e', '#1e3127', '#20342a', '#2c4638', '#13211a', '#0a130e', '#14221a']],
  wine: ['Wine', ['#120a0e', '#170d13', '#20131a', '#2a1922', '#34202b', '#38222d', '#4c2f3d', '#241520', '#140b10', '#24151d']],
  oled: ['Black', ['#000000', '#050506', '#0c0c0e', '#141417', '#1b1b1f', '#1d1d22', '#2a2a31', '#111114', '#050506', '#121215']],
  tinted: ['Tinted', null],
};
const PATTERNS = { grid: 'Grid', blueprint: 'Blueprint', dots: 'Dots', diagonal: 'Lines', none: 'None' };
const LOOK_DEFAULT = { accent: '#3ddc84', secondary: '#5b8cff', tone: 'midnight', pattern: 'grid', patternStrength: 35, patternSize: 32,
  radius: 12, scale: 100, glow: true, motion: true, gridCards: true };

function hexRgb(hex) { const n = parseInt(hex.slice(1), 16); return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; }
function rgbHex(r, g, b) { return '#' + [r, g, b].map(v => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0')).join(''); }
function mix(hex, to, t) { const a = hexRgb(hex), b = hexRgb(to); return rgbHex(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t); }
const okHex = h => /^#[0-9a-f]{6}$/i.test(h || '');

let look = Object.assign({}, LOOK_DEFAULT, (() => { try { return JSON.parse(localStorage.getItem('luancher.look') || '{}'); } catch { return {}; } })());

// The background image of a pattern, with alpha a (0-1) and the size in pixels.
function patternCss(kind, a, size, rgb) {
  const c = `rgba(${rgb}, ${a})`, c2 = `rgba(${rgb}, ${Math.min(1, a * 2.2)})`;
  switch (kind) {
    case 'blueprint': return [`linear-gradient(${c2} 1px, transparent 1px), linear-gradient(90deg, ${c2} 1px, transparent 1px), linear-gradient(${c} 1px, transparent 1px), linear-gradient(90deg, ${c} 1px, transparent 1px)`,
      `${size * 4}px ${size * 4}px, ${size * 4}px ${size * 4}px, ${size}px ${size}px, ${size}px ${size}px`];
    case 'dots': return [`radial-gradient(circle at 1px 1px, ${c2} 1.1px, transparent 1.6px)`, `${size / 2}px ${size / 2}px`];
    case 'diagonal': return [`repeating-linear-gradient(135deg, ${c} 0 1px, transparent 1px ${size / 2}px)`, 'auto'];
    case 'none': return ['none', 'auto'];
    default: return [`linear-gradient(${c} 1px, transparent 1px), linear-gradient(90deg, ${c} 1px, transparent 1px)`, `${size}px ${size}px`];
  }
}

// Applies the whole look: colours, background tone, pattern, corners, size, glow and animations.
function applyLook(l) {
  l = Object.assign({}, LOOK_DEFAULT, l || {});
  if (!okHex(l.accent)) l.accent = LOOK_DEFAULT.accent;
  if (!okHex(l.secondary)) l.secondary = LOOK_DEFAULT.secondary;
  look = l;
  const r = document.documentElement.style, hex = l.accent;
  r.setProperty('--accent', hex);
  r.setProperty('--accent-rgb', hexRgb(hex).join(', '));
  r.setProperty('--accent-light', mix(hex, '#ffffff', 0.18));
  r.setProperty('--accent-2', mix(hex, '#000000', 0.18));
  r.setProperty('--accent-dark', mix(hex, '#000000', 0.45));
  r.setProperty('--on-accent', mix(hex, '#000000', 0.86));
  r.setProperty('--second', l.secondary);
  r.setProperty('--second-rgb', hexRgb(l.secondary).join(', '));
  let t = (TONES[l.tone] || TONES.midnight)[1];
  if (!t) t = TONES.midnight[1].map((c, i) => mix(c, hex, i < 2 ? 0.05 : i < 5 ? 0.07 : 0.1));
  const names = ['--bg', '--bg-2', '--panel', '--panel-2', '--panel-3', '--border', '--border-2', '--line', '--code-bg', '--hover'];
  names.forEach((n, i) => r.setProperty(n, t[i]));
  r.setProperty('--bg-rgb', hexRgb(t[0]).join(', '));
  r.setProperty('--panel-rgb', hexRgb(t[2]).join(', '));
  r.setProperty('--glass', `rgba(${hexRgb(t[2]).join(', ')}, .92)`);
  const a = (l.patternStrength / 100) * 0.1, size = l.patternSize;
  const tint = mix('#ffffff', hex, 0.25);
  const [img, sz] = patternCss(l.pattern, a.toFixed(4), size, hexRgb(tint).join(', '));
  const [imgStrong] = patternCss(l.pattern, Math.min(0.5, a * 3.2).toFixed(4), size, hexRgb(mix('#ffffff', hex, 0.5)).join(', '));
  r.setProperty('--pattern', img);
  r.setProperty('--pattern-strong', imgStrong);
  r.setProperty('--pattern-size', sz);
  r.setProperty('--radius', l.radius + 'px');
  document.body && applyBodyLook(l);
  localStorage.setItem('luancher.look', JSON.stringify(l));
  localStorage.setItem('luancher.theme', hex);
  try { editor.refresh(); } catch { /* the editor is not made yet */ }
}
function applyBodyLook(l) {
  document.body.classList.toggle('no-glow', !l.glow);
  document.body.classList.toggle('no-motion', !l.motion);
  document.body.classList.toggle('grid-cards', !!l.gridCards);
  document.body.style.zoom = String(l.scale / 100);
}
applyLook(look);

let lookSaveTimer = null;
async function setLook(change, rerender = true) {
  const accentBefore = look.accent;
  applyLook(Object.assign({}, look, change));
  if (rerender) renderThemeSettings();
  clearTimeout(lookSaveTimer);
  lookSaveTimer = setTimeout(async () => {
    try {
      if (look.accent !== (state.theme || '').toLowerCase() || accentBefore !== look.accent) state = await call(api.setOption, 'theme', look.accent);
      state = await call(api.setOption, 'look', look);
    } catch { /* shown by call */ }
  }, 200);
}

function swatchRow(box, list, cur, onPick, withCustom) {
  box.innerHTML = '';
  for (const [name, hex] of list) {
    const b = el('button', 'swatch' + (box.id === 'secondSwatches' ? ' small' : '') + (hex === cur ? ' active' : ''));
    b.type = 'button';
    b.title = name;
    b.style.background = `linear-gradient(160deg, ${mix(hex, '#ffffff', 0.15)}, ${mix(hex, '#000000', 0.2)})`;
    b.onclick = () => onPick(hex);
    box.appendChild(b);
  }
  if (withCustom) {
    const custom = el('label', 'swatch swatch-custom' + (box.id === 'secondSwatches' ? ' small' : '') + (list.some(t => t[1] === cur) ? '' : ' active'));
    custom.title = 'Custom colour';
    const input = el('input');
    input.type = 'color';
    input.value = cur;
    input.oninput = () => applyLook(Object.assign({}, look, box.id === 'secondSwatches' ? { secondary: input.value } : { accent: input.value }));
    input.onchange = () => onPick(input.value.toLowerCase());
    custom.appendChild(input);
    box.appendChild(custom);
  }
}

function renderThemeSettings() {
  swatchRow($('themeSwatches'), THEMES, look.accent, hex => setLook({ accent: hex }), true);
  swatchRow($('secondSwatches'), SECONDS, look.secondary, hex => setLook({ secondary: hex }), true);

  const tones = $('toneTiles');
  tones.innerHTML = '';
  for (const [id, [name, c]] of Object.entries(TONES)) {
    const b = el('button', 'tile' + (look.tone === id ? ' active' : ''));
    b.type = 'button';
    const sw = el('span', 'tile-swatch');
    const cols = c || TONES.midnight[1].map(x => mix(x, look.accent, 0.08));
    sw.style.background = `linear-gradient(90deg, ${cols[1]} 0 30%, ${cols[0]} 30% 100%)`;
    sw.style.boxShadow = `inset 0 -10px 0 ${cols[2]}`;
    b.append(sw, el('span', null, name));
    b.onclick = () => setLook({ tone: id });
    tones.appendChild(b);
  }

  const pats = $('patternTiles');
  pats.innerHTML = '';
  for (const [id, name] of Object.entries(PATTERNS)) {
    const b = el('button', 'tile' + (look.pattern === id ? ' active' : ''));
    b.type = 'button';
    const sw = el('span', 'tile-swatch');
    const [img, sz] = patternCss(id, 0.22, 12, hexRgb(mix('#ffffff', look.accent, 0.4)).join(', '));
    sw.style.backgroundColor = 'var(--bg)';
    sw.style.backgroundImage = img;
    sw.style.backgroundSize = sz;
    b.append(sw, el('span', null, name));
    b.onclick = () => setLook({ pattern: id });
    pats.appendChild(b);
  }

  const sliders = $('lookSliders');
  sliders.innerHTML = '';
  const slider = (label, key, min, max, step, fmt) => {
    const g = el('label', 'look-group');
    const head = el('span', 'look-label');
    const val = el('b', null, fmt(look[key]));
    head.append(el('span', null, label), val);
    const input = el('input');
    input.type = 'range'; input.min = min; input.max = max; input.step = step; input.value = look[key];
    input.oninput = () => { val.textContent = fmt(Number(input.value)); applyLook(Object.assign({}, look, { [key]: Number(input.value) })); };
    input.onchange = () => setLook({ [key]: Number(input.value) }, false);
    g.append(head, input);
    sliders.appendChild(g);
  };
  slider('Pattern strength', 'patternStrength', 0, 100, 5, v => v + '%');
  slider('Pattern size', 'patternSize', 16, 64, 4, v => v + ' px');
  slider('Corner roundness', 'radius', 0, 20, 1, v => v + ' px');
  slider('Launcher size', 'scale', 80, 130, 5, v => v + '%');

  const toggles = $('lookToggles');
  toggles.innerHTML = '';
  const toggle = (label, key) => {
    const l = el('label', 'check');
    const input = el('input');
    input.type = 'checkbox';
    input.checked = !!look[key];
    input.onchange = () => setLook({ [key]: input.checked }, false);
    l.append(input, document.createTextNode(' ' + label));
    toggles.appendChild(l);
  };
  toggle('Glow', 'glow');
  toggle('Animations', 'motion');
  toggle('Pattern on cards', 'gridCards');
  $('lookReset').onclick = () => setLook(Object.assign({}, LOOK_DEFAULT));

  const sel = $('uiLang');
  if (!sel.options.length) {
    for (const [id, name] of Object.entries(window.I18N.LANGS)) {
      const o = el('option', null, name);
      o.value = id;
      sel.appendChild(o);
    }
    sel.onchange = () => window.I18N.setLang(sel.value);
  }
  sel.value = window.I18N.lang;
}

// ---------------------------------------------------------------- launcher updates (GitHub Releases)
const T = s => (window.I18N && window.I18N.t ? window.I18N.t(s) : s);
let updateInfo = null;
function showUpdate(info) {
  updateInfo = info;
  const st = $('updateStatus');
  st.className = 'update-status' + (info && info.available ? ' new' : '');
  // separate text nodes, so the language switch translates the words and leaves the numbers alone
  st.innerHTML = '';
  const part = t => st.appendChild(el('span', '', t));
  if (!info) part('v' + state.version);
  else if (info.available) { part('New version:'); part(' v' + info.version + ' (v' + info.current + ')'); }
  else { part('v' + info.current + ' · '); part('Up to date'); }
  $('updateInstall').hidden = !(info && info.available);
}
async function checkUpdate(manual) {
  try {
    const info = await api.update.check();
    showUpdate(info);
    if (info.available && !manual) toast(T('A new Luancher version is out') + ': v' + info.version, false, { label: T('Update'), run: installUpdate });
    else if (manual && !info.available) toast('Up to date');
  } catch (err) {
    if (manual) toast(errText(err), true);
  }
}
async function installUpdate() {
  if (state.games && state.games.length) { toast(T('Close the game first'), true); return; }
  $('updateInstall').disabled = true;
  toast(T('Downloading the update...'));
  try { await api.update.install(); } catch (err) { toast(errText(err), true); } finally { $('updateInstall').disabled = false; }
}
$('updateCheck').onclick = () => checkUpdate(true);
$('updateInstall').onclick = installUpdate;

// ---------------------------------------------------------------- start
(async () => {
  state = await api.getState();
  // the saved look (config) wins over this window's copy; an older config only has the theme colour
  applyLook(Object.assign({}, look, state.look || {}, okHex(state.theme) ? { accent: state.theme } : {}));
  applyBodyLook(look);
  renderThemeSettings();
  render();
  redrawLog();
  updateEditorButtons();
  editor.disabled = true;
  editor.refresh();
  api.docs.completions().then(t => editor.setCompletions(t)).catch(() => {});
  loadScripts();
  loadInstalledMods();
  showUpdate(null);
  setTimeout(() => checkUpdate(false), 4000);
  if (!state.account.name) setTimeout(editAccount, 400);
})();
