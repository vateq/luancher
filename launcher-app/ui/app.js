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
const MAX_LOG = 100000;

// ---------------------------------------------------------------- helpers
function toast(message, isError = false, action = null) {
  const t = $('toast');
  t.textContent = message;
  t.className = 'toast' + (isError ? ' error' : '') + (action ? ' with-action' : '');
  if (action) {
    const b = el('button', 'toast-action', action.label);
    b.onclick = async () => {
      t.hidden = true;
      try { await action.run(); } catch (e) { toast(errText(e), true); }
    };
    t.appendChild(b);
  }
  t.hidden = false;
  clearTimeout(toast.timer);
  t.onfocusout = null;
  toast.timer = setTimeout(() => {
    if (t.contains(document.activeElement)) t.onfocusout = () => { t.hidden = true; };
    else t.hidden = true;
  }, action ? 12000 : isError ? 6000 : 2800);
}

const errText = err => {
  const text = String((err && err.message) || err).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
  const detail = /^((?:Java \d+\+|HTTP \d+) · )(.+)$/.exec(text);
  if (detail) return detail[1] + T(detail[2]);
  if (/^(?:ENOSPC|EDQUOT)\b/.test(text)) return 'Disk full. Free up space and try again.';
  if (/^(?:EROFS|EBUSY|EPERM|EACCES)\b/.test(text)) return 'Cannot write the file. Close the game and check folder permissions.';
  return text;
};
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
    if (!modal.hidden) { resolve(null); return; }
    const previous = document.activeElement;
    $('modalForm').classList.toggle('preview', wide);
    $('modalTitle').textContent = title;
    $('modalText').textContent = text;
    $('modalText').hidden = !text;
    $('modalOk').textContent = ok;
    $('modalOk').disabled = false;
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
        if (f.maxLength) input.maxLength = f.maxLength;
        input.value = f.value || '';
        if (f.placeholder) input.placeholder = f.placeholder;
      }
      inputs[f.name] = input;
      if (!f.label) input.setAttribute('aria-labelledby', 'modalTitle');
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
    const first = box.querySelector('input:not(:disabled), select:not(:disabled), textarea:not(:disabled)');
    (first || $('modalCancel')).focus();
    if (first?.matches('input[type=text],input:not([type])')) first.select();
    let closed = false, validating = false;
    const close = result => {
      closed = true;
      modal.hidden = true;
      $('modalOk').disabled = false;
      $('modalForm').onsubmit = $('modalCancel').onclick = null;
      if (previous?.isConnected && !previous.closest('[hidden]')) previous.focus();
      resolve(result);
    };
    $('modalForm').onsubmit = async e => {
      e.preventDefault();
      if (validating || closed || $('modalOk').disabled) return;
      const values = {};
      for (const [k, v] of Object.entries(inputs)) values[k] = v.value.trim();
      validating = true;
      let error;
      try { error = validate ? await validate(values) : null; }
      catch (err) { error = errText(err); }
      finally { validating = false; }
      if (closed) return;
      if (error) { $('modalError').textContent = error; first?.focus(); return; }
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

function modalKey(e, modal, cancel) {
  if (e.key === 'Escape') {
    e.preventDefault();
    cancel();
  } else if (e.key === 'Tab') {
    const items = [...modal.querySelectorAll('button, input, select, textarea, a[href], [tabindex]')]
      .filter(node => node.tabIndex >= 0 && !node.matches(':disabled, input[type=hidden]') && !node.closest('[hidden], [inert]'));
    const index = items.indexOf(document.activeElement);
    if (index < 0 || index === (e.shiftKey ? 0 : items.length - 1)) {
      e.preventDefault();
      items.at(e.shiftKey ? -1 : 0)?.focus();
    }
  }
}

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
function renderInstanceList() {
  const list = $('instanceList');
  const focused = list.contains(document.activeElement) && document.activeElement.dataset.id;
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
    li.dataset.id = inst.id;
    li.setAttribute('role', 'button');
    li.setAttribute('aria-current', String(inst.id === current.id));
    li.title = inst.name;
    li.tabIndex = 0;
    li.onclick = () => selectInstance(inst.id).catch(() => {}); // call reports the error
    list.appendChild(li);
    if (focused && focused === inst.id) li.focus({ preventScroll: true });
  }
}
let instanceRequest = 0, selectingInstance = false;
async function selectInstance(id) {
  if (id === current.id && !selectingInstance) return;
  const owner = script, revision = owner.revision, origin = current.id;
  if (id !== origin &&
      script.dirty && !(await confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard'))) return;
  if (current.id !== origin || owner !== script || revision !== script.revision) return;
  const serial = ++instanceRequest;
  selectingInstance = true;
  try {
    const next = await call(api.selectInstance, id);
    if (serial !== instanceRequest || current.id !== origin || id === origin || next.selected !== id) return;
    if (script.dirty && (owner !== script || revision !== script.revision)) {
      const discard = await confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard');
      if (serial !== instanceRequest || current.id !== origin) return;
      if (!discard) { await call(api.selectInstance, origin); return; }
    }
    state = next;
    closeEditor();
    render();
    refreshTab();
  } finally {
    if (serial === instanceRequest) selectingInstance = false;
  }
}

function render(keepForm = false) {
  const previous = current?.id;
  current = state.instances.find(i => i.id === state.selected) || state.instances[0];
  if (previous !== current.id) {
    bridgeUp = false;
    if (debugState) showDebugState(null);
    scriptFiles = [];
    debugToastId = 0;
    $('bridgePill').hidden = $('gameTarget').hidden = true;
    updateEditorButtons();
    pollBridge();
  }
  $('appVersion').textContent = 'v' + state.version;
  document.querySelectorAll('.lua-ver').forEach(s => { s.textContent = state.luaVersion; });

  renderInstanceList();

  const name = state.account.name;
  $('accountName').toggleAttribute('data-verbatim', !!name);
  $('accountName').textContent = name || 'Add account';
  $('accountType').parentElement.hidden = !name;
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
  $('luaKeys').hidden = !current.luaSupported;
  $('overviewFolders').classList.toggle('no-lua', !current.luaSupported);

  $('ovVersion').textContent = current.mcVersion;
  $('ovLoader').textContent = current.loader === 'fabric' ? `Fabric ${current.loaderVersion || '(latest stable)'}` : 'Vanilla';
  $('ovMemory').textContent = fmtGb(current.memoryMb);

  renderPlay();
  updateScriptGuide();
  if (!keepForm || previous !== current.id) fillSettings();
  updatePrompt();
}

function gamesHere() { return (state.games || []).filter(g => g.instanceId === current.id); }
const launchFailures = new Map();
function renderLaunchState() {
  const failure = launchFailures.get(current.id);
  const account = state.accounts.find(a => a.id === failure?.accountId);
  $('launchFailure').hidden = !failure || !account;
  $('firstAccount').hidden = !!state.account?.name;
  $('firstInstall').hidden = !!current.installed;
  $('firstLaunch').hidden = state.busy || !$('launchFailure').hidden || ($('firstAccount').hidden && $('firstInstall').hidden);
  if (!failure || !account) return;
  $('failureInstance').textContent = current.name + ' · ' + account.name;
  $('failureText').textContent = failure.message;
  $('launchRetry').disabled = state.busy || state.games.some(g => g.accountId === account.id);
}
function renderPlay() {
  renderLaunchState();
  const btn = $('playBtn');
  const active = state.account || {};
  const mine = (state.games || []).find(g => g.accountId === active.id && g.instanceId === current.id);
  btn.classList.toggle('running', Boolean(mine));
  btn.classList.toggle('busy', state.busy);
  const elsewhere = (state.games || []).find(g => g.accountId === active.id && g.instanceId !== current.id);
  $('playLabel').textContent = state.busy ? 'INSTALLING…' : !active.name ? 'Add account' :
    mine ? 'CLOSE GAME' : elsewhere ? 'PLAYING ELSEWHERE' : current.installed ? 'PLAY' : 'INSTALL & PLAY';
  btn.querySelector('use').setAttribute('href', mine ? '#i-stop' : '#i-play');
  btn.disabled = state.busy || Boolean(elsewhere);
  $('playMoreBtn').disabled = state.busy;
  $('playMoreBtn').hidden = state.accounts.length < 2;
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
    x.setAttribute('aria-label', T(x.title) + ' · ' + g.name);
    x.appendChild(icon('close'));
    x.onclick = async () => {
      try { await api.stop(g.runId); } catch (e) { toast(errText(e), true); }
    };
    chip.appendChild(x);
    box.appendChild(chip);
  }
}

function fillSettings() {
  const f = $('settingsForm').elements;
  f.name.value = current.name;
  f.memoryMb.step = current.memoryMb % 512 ? '1' : '512';
  f.memoryMb.value = current.memoryMb;
  f.width.value = current.width;
  f.height.value = current.height;
  f.jvmArgs.value = current.jvmArgs || '';
  f.javaPath.value = current.javaPath || '';
  $('memoryValue').textContent = fmtGb(current.memoryMb);
  if (activeTab === 'settings') window.instanceTools?.refreshMemory();
  $('closeOnLaunch').checked = state.closeOnLaunch;
  $('dataDir').textContent = 'Launcher data: ' + state.dataDir;
}

// ---------------------------------------------------------------- play
let gameRefresh = 0;
async function refreshGames() {
  const serial = ++gameRefresh, before = state;
  const next = await api.getState();
  if (serial !== gameRefresh) return false;
  if (!before || before !== state || next.selected !== current?.id) {
    // Account or instance changes own their own selection and editor state.
    if (state && current) {
      state.games = next.games;
      state.busy = next.busy;
      renderPlay();
    }
    return false;
  }
  state = next;
  render(true);
  return true;
}
async function startGame(accountId) {
  if (state.busy) return;
  const id = current.id;
  launchFailures.delete(id);
  state.busy = true;
  renderPlay();
  setProgress('Preparing…', 0, 1);
  try { await api.play(id, accountId); }
  catch (e) {
    const message = errText(e);
    launchFailures.set(id, { accountId, message });
    if (current.id !== id || !state.accounts.some(a => a.id === accountId)) toast(message, true);
    renderLaunchState();
  }
  try { await refreshGames(); }
  catch (e) { state.busy = false; renderPlay(); toast(errText(e), true); }
}
$('launchRetry').onclick = () => {
  const failure = launchFailures.get(current.id);
  if (!failure || state.busy || !state.accounts.some(a => a.id === failure.accountId) ||
      state.games.some(g => g.accountId === failure.accountId)) return;
  return startGame(failure.accountId);
};
$('launchDismiss').onclick = () => { launchFailures.delete(current.id); renderLaunchState(); };
$('playBtn').onclick = async () => {
  const active = state.account || {};
  const mine = (state.games || []).find(g => g.accountId === active.id && g.instanceId === current.id);
  if (mine) {
    try { await api.stop(mine.runId); } catch (e) { toast(errText(e), true); }
    return;
  }
  if (!active.name) return openAccounts();
  await startGame(state.account.id);
};
$('playMoreBtn').onclick = () => openAccounts();

const STAGE_WEIGHT = { meta: [0, 2], client: [2, 6], libraries: [6, 25], assets: [25, 70], java: [70, 95], mods: [95, 99], done: [100, 100] };
function setProgress(label, done, total, stage) {
  const [a, b] = STAGE_WEIGHT[stage] || [0, 100];
  const pct = a + (b - a) * (total ? Math.min(1, done / total) : 0);
  $('progressFill').style.width = pct.toFixed(1) + '%';
  if (total || stage === 'done') $('progress').setAttribute('aria-valuenow', String(Math.round(pct)));
  else $('progress').removeAttribute('aria-valuenow');
  $('progressLabel').textContent = label;
  const mib = n => (n / 1048576).toFixed(1);
  $('progressCount').textContent = total > 1 ? (stage === 'client'
    ? `${mib(done)} / ${mib(total)} MiB` : `${done} / ${total}`) : '';
}

api.on('progress', p => setProgress(p.label, p.done, p.total, p.stage));
function storageNotice({ scope = 'config', message, action, token }) {
  const ai = scope === 'ai';
  const box = $(ai ? 'aiStorageWarning' : 'storageWarning');
  box.hidden = !message;
  box.replaceChildren();
  if (!message) return;
  const note = el('span', '', message);
  box.append(note);
  function button(label, fn) {
    const b = el('button', 'ghost-btn', label);
    b.type = 'button';
    b.onclick = async () => {
      if (!box.contains(b)) return;
      const buttons = box.querySelectorAll('button');
      buttons.forEach(x => { x.disabled = true; });
      try { await fn(); }
      catch (e) { toast(errText(e), true); }
      finally { buttons.forEach(x => { x.disabled = false; }); }
    };
    box.append(b);
  }
  async function recover(kind) {
    if (!ai && kind === 'reload' && script.dirty) return toast('Save your script before reloading settings. Your edits are still in the editor.', true);
    if (!ai && selectingInstance) return;
    if (!ai) clearTimeout(lookSaveTimer);
    const next = await api.recover(scope, kind, token);
    if (ai) {
      await window.luaAI?.reload();
      if (note.isConnected) box.hidden = true;
      return;
    }
    if (next.selected !== current.id) {
      if (script.dirty) return toast('Save your script before reloading settings. Your edits are still in the editor.', true);
      closeEditor();
    }
    state = next;
    storageNotice({ message: state.storageWarning, action: state.storageAction });
    if (kind === 'reload') {
      applyLook({ ...state.look, accent: state.theme });
      renderThemeSettings();
    }
    render();
    refreshTab();
    if (!next.storageWarning) toast('Ready');
  }
  button('Open folder', () => api.storageFolder(scope));
  if (action) button('Reload', () => recover('reload'));
  if (action === 'continue') button('Continue with recovered data', () => recover('continue'));
  if (!action) button('Close', () => { box.hidden = true; });
}
api.on('storage:warning', storageNotice);
api.on('scripts:warning', ({ id, message }) => { if (id === current?.id) toast(message, true); });
api.on('status', async s => {
  try { if (!await refreshGames()) return; }
  catch (e) { toast(errText(e), true); return; }
  if (s.state === 'running') toast(current.luaSupported ? 'Game started. In game: Right Shift = scripts, F9 = Lua console' : 'Game started');
  if (s.state === 'idle' && s.code && s.code !== 0) { toast('The game closed with an error. Details are in the Console tab.', true); switchTab('console'); }
});
// VS Code asked the launcher to show a script ("Open in Luancher")
api.on('link', async m => {
  if (!m || m.type !== 'open') return;
  try {
    if (m.id) {
      await selectInstance(m.id);
      if (current.id !== m.id) return;
    }
    switchTab('scripts');
    if (m.name) await openScript(m.name);
  } catch { /* the instance is gone */ }
});
api.on('window', w => { $('maxIcon').querySelector('use').setAttribute('href', w.maximized ? '#i-restore' : '#i-max'); });

// ---------------------------------------------------------------- bridge (game connection)
// With several games of this instance, Run / Reset / the Lua prompt go to the picked game or to all of them.
let bridgeRequest = 0;
async function updateTargets(id, serial) {
  let list = [];
  try { list = await api.bridge.list(id); } catch { list = []; }
  if (current.id !== id || serial !== bridgeRequest) return;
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
  const serial = ++bridgeRequest;
  const id = current?.id;
  let up = false;
  if (id && state && gamesHere().length) {
    try { up = await api.bridge.available(id); } catch { up = false; }
    if (up && serial === bridgeRequest) await updateTargets(id, serial);
  }
  if (serial !== bridgeRequest || id !== current?.id) return;
  if (!up) $('gameTarget').hidden = true;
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
const { pushLog, redrawLog } = initConsole();

// ---------------------------------------------------------------- tabs
function switchTab(name) {
  activeTab = name;
  document.querySelectorAll('.tab').forEach(t => {
    const selected = t.dataset.tab === name;
    t.classList.toggle('active', selected);
    t.setAttribute('aria-selected', String(selected));
    t.tabIndex = selected ? 0 : -1;
    if (selected) t.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  });
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === 'tab-' + name));
  if (name === 'console') { $('consoleDot').hidden = true; redrawLog(); }
  refreshTab();
}
function refreshTab() {
  window.galleryView?.refresh(activeTab === 'overview');
  if (activeTab === 'settings') {
    window.instanceTools?.refreshMemory();
    window.luaAI?.loadSettings();
    previousVersion();
  }
  if (activeTab === 'console') window.instanceTools?.loadCrashes();
  if (activeTab === 'ai') window.luaAI?.load();
  if (activeTab === 'scripts' || activeTab === 'overview') loadScripts();
  if (activeTab === 'mods' || activeTab === 'overview') loadInstalledMods();
  if (activeTab === 'mods') refreshBrowse();
  if (activeTab === 'addons') loadAddons();
  if (activeTab === 'docs') loadDocs();
}
document.querySelectorAll('.tab').forEach(t => {
  const panel = $('tab-' + t.dataset.tab);
  t.id = 'nav-' + t.dataset.tab;
  t.setAttribute('role', 'tab');
  t.setAttribute('aria-controls', panel.id);
  t.setAttribute('aria-selected', String(t.dataset.tab === activeTab));
  t.tabIndex = t.dataset.tab === activeTab ? 0 : -1;
  panel.setAttribute('role', 'tabpanel');
  panel.setAttribute('aria-labelledby', t.id);
  t.onclick = () => switchTab(t.dataset.tab);
});

document.addEventListener('keydown', e => {
  if (!$('modal').hidden) return modalKey(e, $('modal'), () => $('modalCancel').click());
  if (!$('accountsModal').hidden) return modalKey(e, $('accountsModal'), () => closeAccounts(false));
  if (e.defaultPrevented) return;
  if (e.key === 'Escape' && e.target === $('codeArea')) {
    e.preventDefault();
    $('nav-scripts').focus();
    return;
  }
  if (['Enter', ' '].includes(e.key) && e.target.matches('#scriptList li[tabindex], #instanceList li[tabindex]')) {
    e.preventDefault();
    if (!e.repeat) e.target.click();
  }
  if (['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(e.key) && e.target.matches('#scriptList li[tabindex], #instanceList li[tabindex]')) {
    if (e.key === 'End' || (e.key === 'ArrowDown' && !e.target.nextElementSibling)) e.target.parentElement.finishRows?.();
    const items = [...e.target.parentElement.querySelectorAll('li[tabindex]')];
    const i = items.indexOf(e.target);
    e.preventDefault();
    items[e.key === 'Home' ? 0 : e.key === 'End' ? items.length - 1 : i + (e.key === 'ArrowDown' ? 1 : -1)]?.focus();
  }
  if (e.target.matches('.tab') && ['ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(e.key)) {
    e.preventDefault();
    const tabs = [...document.querySelectorAll('.tab')];
    const next = e.key === 'Home' ? 0 : e.key === 'End' ? tabs.length - 1 :
      (tabs.indexOf(e.target) + (e.key === 'ArrowRight' ? 1 : -1) + tabs.length) % tabs.length;
    tabs[next].focus();
    tabs[next].click();
  }
  if (e.ctrlKey && e.key.toLowerCase() === 'f') {
    const input = activeTab === 'console' ? $('logSearch') : activeTab === 'mods'
      ? modFilter() : activeTab === 'ai' ? $('aiSearch') : null;
    if (input) { e.preventDefault(); input.focus(); input.select(); }
  }
});

const canDiscard = () => !script.dirty || confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard');

// ---------------------------------------------------------------- scripts
const editor = new window.LuaEditor({
  textarea: $('codeArea'), highlight: $('highlight'), gutter: $('gutter'), popup: $('completions'), minimap: $('minimap'),
  onChange: () => {
    if (!script.name) return;
    script.revision = (script.revision || 0) + 1;
    if (!script.dirty) { script.dirty = true; markDirty(); }
    $('savedHint').textContent = '';
    checkSyntaxSoon();
  },
  onRun: profile => profile ? runWithProfile() : runScript(),
  onCondition: line => window.scriptDebug.edit(line),
  onBreakpoints: (lines, line) => {
    if (line) {
      const state = editor.conditions.get(line) || T(editor.breakpoints.has(line) ? 'On' : 'Off');
      $('breakpointStatus').textContent = T('Breakpoint') + ' ' + line + ' · ' + state;
    }
    saveBreakpoints(lines);
    sendBreakpoints();
  },
});

// the icon of a script file: Lua, Python or blocks (by extension, .m* too)
function fileIcon(name) {
  const n = String(name || '').toLowerCase();
  const kind = /\.(blocks\.lua|mblock|block)$/.test(n) ? 'blk' : /\.m?py$/.test(n) ? 'py' : 'lua';
  return icon('lang-' + kind, 'lang-icon');
}

let scriptFiles = [], listSerial = 0;
function syncScriptRows() {
  const list = $('scriptList');
  const next = list.byName?.get(script.name);
  const old = list.selectedRow;
  if (old && old !== next) {
    old.classList.remove('active', 'dirty');
    old.setAttribute('aria-current', 'false');
  }
  if (next) {
    next.classList.add('active');
    next.setAttribute('aria-current', 'true');
    next.classList.toggle('dirty', !!script.dirty);
  }
  list.selectedRow = next;
}
function updateScriptGuide() {
  const available = current.luaSupported && scriptFiles.some(f => f.name === 'hello.lua');
  $('openHello').hidden = !available;
  $('scriptCountHint').hidden = !!available;
  $('editorHello').hidden = !available || !!script.name;
  const hint = $('helloHint');
  hint.hidden = !available || script.name !== 'hello.lua';
  if (hint.hidden) return;
  hint.textContent = bridgeUp ? 'Enter a world and click Run (F5) to see coordinates and health. Reset stops all scripts.'
    : gamesHere().length ? 'Waiting for the Lua mod to connect. If Run stays disabled, check the Console.'
    : !state.account.name ? 'Choose Microsoft for online play or an offline name for singleplayer.'
    : 'Start the game first, then Run sends the script to it';
}
$('openHello').onclick = $('editorHello').onclick = async () => {
  const id = current.id;
  if (!current.luaSupported || !scriptFiles.some(f => f.name === 'hello.lua')) return;
  if (activeTab !== 'scripts') switchTab('scripts');
  if (script.name !== 'hello.lua') {
    try { await openScript('hello.lua'); }
    catch { if (id === current.id) await loadScripts(); return; }
  }
  if (id === current.id && script.name === 'hello.lua' && activeTab === 'scripts') $('codeArea').focus();
};
async function loadScripts() {
  const id = current.id, serial = ++listSerial, ul = $('scriptList');
  if (ul.instance !== id) {
    ul.instance = id;
    ul.byName = ul.selectedRow = ul.finishRows = null;
    ul.replaceChildren();
    scriptFiles = [];
  }
  let files;
  try { [files] = await Promise.all([api.listScripts(id), refreshAddonState()]); }
  catch (e) { if (current.id === id && serial === listSerial) toast(errText(e), true); return; }
  if (current.id !== id || serial !== listSerial) return;
  refreshScriptTools();
  scriptFiles = files;
  window.scriptDebug?.filesChanged(id, files);
  $('ovScripts').textContent = files.length;
  const focused = ul.contains(document.activeElement) && document.activeElement.dataset.name;
  // The list can finish refreshing while the user is typing a new name.
  const draft = ul.querySelector('.new-row');
  if (!script.dirty && script.name && !files.some(f => f.name === script.name)) closeEditor();
  updateScriptGuide();
  if (!draft && files.length && activeTab === 'overview') return;
  const listKey = JSON.stringify([id, current.luaSupported, files.map(f => f.name)]);
  if (!draft && files.length && ul.childElementCount && ul.listKey === listKey) return syncScriptRows();
  ul.listKey = listKey;
  const rows = ul.byName = new Map();
  ul.selectedRow = null;
  const editing = draft && draft.dataset.instance === id;
  if (editing) {
    for (const item of [...ul.children]) if (item !== draft && !item.classList.contains('new-hint')) item.remove();
  } else ul.replaceChildren();
  // Paint a usable first page. End and keyboard navigation can request the
  // rest immediately. A newer list owns a different map and cancels this one.
  let folder = null, offset = 0;
  function appendRows(limit) {
    if (ul.byName !== rows || offset === files.length) return;
    if (current.id !== id) { ul.listKey = ul.finishRows = null; return; }
    const end = Math.min(offset + limit, files.length);
    while (offset < end) appendFile(files[offset++]);
    syncScriptRows();
    if (offset < files.length) requestAnimationFrame(() => appendRows(64));
    else ul.finishRows = null;
  }
  function appendFile(f) {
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
    li.setAttribute('role', 'button');
    li.setAttribute('aria-current', String(f.name === script.name));
    rows.set(f.name, li);
    li.tabIndex = 0;
    li.onclick = () => {
      if (current.id !== id) return;
      if (script.name === f.name) { readSerial++; return; }
      return openScript(f.name).catch(() => {}); // call reports read errors
    };
    ul.appendChild(li);
    if (focused === f.name) li.focus({ preventScroll: true });
  }
  ul.finishRows = null;
  if (files.length > 100 && !focused && !editing && !ul.scrollTop) {
    ul.finishRows = () => appendRows(files.length);
    appendRows(40);
  } else appendRows(files.length);
  if (!files.length) {
    const empty = el('li', 'empty-state', current.luaSupported ? 'No scripts yet' : 'Lua needs ' + state.luaVersion);
    empty.hidden = !!editing;
    if (current.luaSupported) {
      const add = el('button', 'ghost-btn small', 'New script');
      add.onclick = () => $('newScriptBtn').onclick();
      empty.append(add);
    }
    ul.appendChild(empty);
  }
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
  box.title = msg ? 'Click to go to the line' : '✓ No syntax errors';
  box.onclick = line ? () => editor.gotoLine(line) : null;
  box.setAttribute('role', line ? 'button' : 'status');
  box.tabIndex = line ? 0 : -1;
  box.onkeydown = line ? event => {
    if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); box.click(); }
  } : null;
  editor.setError(line, msg);
}

function markDirty() {
  window.scriptReview?.refresh();
  syncScriptRows();
}

function updateEditorButtons() {
  const has = Boolean(script.name);
  if (current) updateScriptGuide();
  const lua = has && langOf(script.name) === 'lua' && !script.blocks;
  $('conditionBtn').hidden = $('profileBtn').hidden = !lua;
  $('profileBtn').disabled = !bridgeUp || profiling;
  window.scriptDebug?.refreshOwner();
  window.scriptReview?.refresh();
  $('scriptHistoryBtn').hidden = !has;
  $('langSwitch').hidden = $('deleteScriptBtn').hidden = $('saveScriptBtn').hidden = !has;
  $('saveScriptBtn').disabled = !has;
  $('deleteScriptBtn').disabled = !has;
  $('runScriptBtn').disabled = !has || !bridgeUp;
  $('resetGameBtn').disabled = !bridgeUp;
  $('runScriptBtn').title = bridgeUp ? 'Save and run in game (F5). Every click is a new run' : 'Start the game to run scripts from here';
  updateLangSwitch();
}

function closeEditor() {
  readSerial++;
  setBlockMode(false);
  script = { name: null, dirty: false };
  editor.value = '';
  editor.disabled = true;
  checkSyntaxSoon(0);
  $('editorName').textContent = 'Choose a script';
  $('savedHint').textContent = '';
  updateEditorButtons();
}

let readSerial = 0;
async function openScript(name) {
  if (script.dirty && name === script.name) return;
  const previous = script, revision = script.revision, id = current.id;
  if (script.dirty && name !== script.name && !(await confirmBox('Unsaved changes', `Discard the changes in ${script.name}?`, 'Discard'))) return;
  if (previous !== script || revision !== script.revision || id !== current.id) return;
  const serial = ++readSerial;
  const content = await call(api.readScript, id, name);
  if (serial !== readSerial || id !== current.id || previous !== script || revision !== script.revision) return;
  if (addonOn.scratchcode && langOf(name) === 'blocks') {
    await call(window.loadBlockTools);
    if (serial !== readSerial || id !== current.id || previous !== script || revision !== script.revision) return;
  }
  const blocks = blockEditorFor(name);
  script = { name, dirty: false, blocks, base: content };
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
  markDirty();
}

async function saveScript() {
  if (!script.name || script.reviewing) return false;
  if (script.blocks) {
    editor.value = window.ScratchCode.serialize(script.name);
    if (!$('blockLua').hidden) showBlockLua();
  }
  const saving = script, text = editor.value, revision = script.revision, id = current.id;
  const queued = saving.pending;
  const work = (async () => {
    if (queued) await queued;
    if (saving !== script || current.id !== id) return;
    const bytes = scriptLineEndings(saving.base, text);
    await api.writeScript(id, saving.name, bytes, false, saving.base);
    saving.base = bytes;
  })();
  saving.pending = work;
  try { await work; }
  catch (e) {
    if (saving.pending === work) {
      const message = errText(e);
      const copy = message.startsWith('The script changed on disk.') && saving === script && saving.dirty;
      toast(message, true, copy ? { label: 'Save as script', run: () => saveConflictCopy(id, saving) } : null);
    }
    return false;
  } finally { if (saving.pending === work) delete saving.pending; }
  if (saving !== script || id !== current.id || revision !== script.revision || text !== editor.value) return false;
  script.dirty = false;
  markDirty();
  $('savedHint').textContent = bridgeUp ? 'Saved' : 'Saved. In game: Right Shift, then Run';
  return true;
}
async function saveConflictCopy(id, owner) {
  const active = () => current.id === id && owner === script && !owner.pending && owner.dirty;
  if (!active()) return;
  const leaf = owner.name.split('/').pop();
  const suffix = leaf.match(SCRIPT_EXT)[0];
  const stem = leaf.slice(0, -suffix.length).slice(0, 50);
  const value = await prompt({ title: 'Save as script', value: stem + '-copy' + suffix, ok: 'Save',
    validate: v => {
      if (!v.toLowerCase().endsWith(suffix.toLowerCase()) || /[\\/:*?"<>|]/.test(v) || v.startsWith('.')) return 'This file name is not allowed';
      return scriptFiles.some(f => f.name.toLowerCase() === v.toLowerCase()) ? 'Choose a different file name.' : null;
    } });
  if (!value || !active()) return;
  const revision = owner.revision;
  try {
    const text = owner.blocks ? window.ScratchCode.serialize(value) : editor.value;
    await api.writeScript(id, value, scriptLineEndings(owner.base, text), true);
    if (current.id !== id) return;
    await loadScripts();
    if (!active() || revision !== owner.revision) return;
    owner.dirty = false;
    await openScript(value);
    toast('Saved');
  } catch (e) { toast(errText(e), true); }
}
function scriptLineEndings(base, text) {
  if (base?.includes('\r\n') && !/(^|[^\r])\n/.test(base)) return text.replace(/\r?\n/g, '\r\n');
  if (base?.includes('\n') && !base.includes('\r')) return text.replace(/\r\n/g, '\n');
  return text;
}
async function runScript() {
  return executeScript(false);
}
let profiling = false;
async function runWithProfile() {
  if (profiling || !script.name || langOf(script.name) !== 'lua' || script.blocks) return;
  profiling = true;
  $('profileBtn').disabled = true;
  try { await executeScript(true); }
  finally { profiling = false; $('profileBtn').disabled = !bridgeUp; }
}
async function executeScript(profile) {
  if (!script.name) return;
  if (!bridgeUp) { toast('Start the game first, then Run sends the script to it', true); return; }
  const executing = script, id = current.id, pid = target();
  if (profile && pid === 'all') return toast('Choose one game to profile.', true);
  const valid = () => executing === script && id === current.id && !script.dirty && pid === target();
  if (!await saveScript()) return;
  if (!valid() || !await sendBreakpoints(pid) || !valid()) return;
  try {
    if (profile) return await window.scriptDebug.run(id, executing, pid);
    const r = await api.bridge.run(id, script.name, pid);
    if (!valid()) return;
    if (r && r.ok === false) toast(r.error || 'Could not run the script', true);
    else { $('savedHint').textContent = 'Running'; toast(T('Running') + ' · ' + script.name); }
  } catch (err) { if (executing === script && id === current.id) toast(errText(err), true); }
}

document.addEventListener('keydown', e => {
  if (!$('modal').hidden || !$('accountsModal').hidden || e.defaultPrevented) return;
  if (e.ctrlKey && e.key.toLowerCase() === 's' && activeTab === 'scripts') { e.preventDefault(); saveScript(); }
  if (e.key === 'End' && activeTab === 'scripts' && bridgeUp && !e.ctrlKey && !e.shiftKey && !e.target.closest?.('input, textarea, select, [contenteditable]')) { e.preventDefault(); stopAllScripts(); }
  if (debugState && activeTab === 'scripts' && (e.key === 'F8' || e.key === 'F10')) { e.preventDefault(); debugCommand(e.key === 'F8' ? 'continue' : 'step'); }
});

// ---- debugger: click a line number for a breakpoint. A script that reaches one waits in the game; the panel under the
// code shows its variables and call stack, and Continue / Step / Stop answer it. Breakpoints are kept per script.
const bpKey = name => `luancher.bp.${current.id}.${name}`;
function loadBreakpoints(name) {
  try {
    const points = JSON.parse(localStorage.getItem(bpKey(name)));
    if (!Array.isArray(points)) return [];
    return points.filter(point => {
      const line = point?.line ?? point;
      if (!Number.isInteger(line) || line < 1 || line > editor.lineCount) return false;
      return typeof point === 'number' || (typeof point.condition === 'string' &&
        !!point.condition.trim() && window.scriptDebug.validCondition(point.condition));
    });
  } catch { return []; }
}
function saveBreakpoints(lines) {
  if (!script.name) return;
  try {
    if (lines.length) localStorage.setItem(bpKey(script.name), JSON.stringify(lines)); else localStorage.removeItem(bpKey(script.name));
  } catch (err) { toast(T('Breakpoint') + ' · ' + errText(err), true); }
  showBreakpointCount();
}
function showBreakpointCount() {
  const n = editor.breakpoints.size, box = $('dbgCount');
  box.hidden = !n || !script.name;
  box.textContent = n;
}
let sendingPoints = Promise.resolve();
async function sendBreakpoints(pid = 'all') {
  showBreakpointCount();
  if (!bridgeUp || !script.name || langOf(script.name) !== 'lua') return true;
  const id = current.id, owner = script, points = editor.points();
  const work = sendingPoints.then(() => api.bridge.debugBreakpoints(id, owner.name, points, pid));
  sendingPoints = work.catch(() => {});
  try { await work; return true; }
  catch (e) {
    if (!points.some(p => p.condition)) return true;
    if (current.id === id && script === owner) toast(errText(e), true);
    return false;
  }
}
let debugState = null, debugBusy = false, debugToastId = 0;
async function pollDebugger() {
  if (debugBusy || !current) return;
  if (!bridgeUp) { if (debugState) showDebugState(null); return; }
  debugBusy = true;
  try {
    const id = current.id, st = await api.bridge.debugState(id, 'all');
    if (current.id !== id) return;
    showDebugState(st && st.paused ? st : null);
  } catch { showDebugState(null); }
  finally { debugBusy = false; }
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
    const m = String(fr).match(/:(\d+)$/);
    const link = m && st.script === script.name;
    const d = el(link ? 'button' : 'div', null, fr);
    if (link) d.onclick = () => { if (st.script === script.name) editor.gotoLine(Number(m[1])); };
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
  if (!script.name) return;
  try { await api.bridge.reset(current.id, target(), script.name); $('savedHint').textContent = 'Stopped, game changes undone'; } catch (err) { toast(errText(err), true); }
};
async function stopAllScripts() {
  try { await api.bridge.reset(current.id, target()); toast('Stopped, game changes undone'); } catch (err) { toast(errText(err), true); }
}
// New script, like VS Code: an empty row at the top of the list; type the name (the icon follows the extension:
// .lua / .mlua, .py / .mpy, .mblock / .block), Enter makes it, Esc or an empty name cancels.
const NAME_OK = /^([^\/:*?"<>|.][^\/:*?"<>|]{0,40}\/){0,3}[^\/:*?"<>|.][^\/:*?"<>|]{0,59}$/;
function scriptFileName(typed) {
  const t = typed.trim();
  return /\.(lua|mlua|py|mpy|mblock|block)$/i.test(t) ? t : t + '.lua';
}
$('newScriptBtn').onclick = () => {
  const instance = current.id;
  const ul = $('scriptList');
  const old = ul.querySelector('.new-row');
  if (old) { old.querySelector('input').focus(); return; }
  const li = el('li', 'new-row');
  li.dataset.instance = instance;
  let ico = fileIcon('x.lua');
  const input = el('input', 'new-name');
  input.setAttribute('aria-label', 'New script');
  input.placeholder = 'name.lua, .py, .mblock...';
  input.spellcheck = false;
  const hint = el('li', 'new-hint');
  hint.setAttribute('role', 'status');
  hint.hidden = true;
  li.append(ico, input);
  ul.prepend(li);
  li.after(hint);
  input.focus();
  let done = false;
  const empty = ul.querySelector('.empty-state');
  if (empty) empty.hidden = true;
  const close = () => {
    done = true;
    li.remove();
    hint.remove();
    const placeholder = ul.querySelector('.empty-state');
    if (placeholder && instance === current.id) placeholder.hidden = false;
  };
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
      else msg = 'Press Enter to create the script.';
    }
    hint.hidden = !msg; hint.textContent = msg; hint.classList.toggle('bad', bad);
    li.classList.toggle('bad', bad);
    return !bad;
  };
  const create = async () => {
    if (done || instance !== current.id) return;
    const t = input.value.trim();
    if (!t) { close(); return; }
    if (!check()) return;
    const file = scriptFileName(t);
    close();
    if (scriptFiles.some(f => f.name === file)) { await openScript(file); return; }
    const k = langOf(file);
    if (k === 'blocks') {
      await call(window.loadBlockTools);
      if (instance !== current.id) return;
    }
    const template = k === 'python' ? PY_TEMPLATE(file)
      : k === 'blocks' ? (window.ScratchCode ? window.ScratchCode.starterFile(file) : `-- ${file}\n`)
      : `-- ${file}\n-- Run it in game (Right Shift) or with "Run" here. Reset (End in game) ends all code and undoes its changes.\n\nlocal ps = Services.PlayerService\n\nprint("Hello from " .. script.name)\n\nServices.RunService.Heartbeat:Connect(function()\n  if ps.InGame() then\n    -- runs every tick (20 times a second) until Reset\n  end\nend)\n`;
    await createEditorFile(file, template);
  };
  input.addEventListener('input', check);
  input.addEventListener('keydown', e => {
    if (e.key === 'Enter') { e.preventDefault(); create().catch(e => toast(errText(e), true)); }
    if (e.key === 'Escape') { e.preventDefault(); close(); $('newScriptBtn').focus(); }
  });
  input.addEventListener('blur', () => setTimeout(() => {
    if (done) return;
    if (input.value.trim() && check()) create().catch(e => toast(errText(e), true));
    else close();
  }, 120));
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
  return Boolean(addonOn.scratchcode && langOf(name) === 'blocks');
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
      script.revision = (script.revision || 0) + 1;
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
  if (script.name && !script.dirty && Boolean(script.blocks) !== blockEditorFor(script.name)) openScript(script.name).catch(() => {});
}

async function createEditorFile(file, template) {
  const id = current.id, previous = script;
  await call(api.writeScript, id, file, template, true);
  if (current.id !== id) return;
  await loadScripts();
  if (current.id === id && previous === script) await openScript(file);
}

$('newBlockBtn').onclick = async () => {
  const instance = current.id;
  try { await call(window.loadBlockTools); } catch { return; }
  if (current.id !== instance) return;
  const name = await prompt({
    title: 'New block script', text: 'Name of the block script (ScratchCode). It is saved as name.mblock', value: 'my_blocks', ok: 'Create',
    validate: v => (/^([^\\/:*?"<>|.][^\\/:*?"<>|]{0,40}\/)?[^\\/:*?"<>|.][^\\/:*?"<>|]{0,59}$/.test(v) ? null : 'This file name is not allowed'),
  });
  if (!name || current.id !== instance) return;
  const file = name.replace(/\.(blocks\.lua|mblock|block)$/i, '') + '.mblock';
  try {
    if (scriptFiles.some(f => f.name === file)) { await openScript(file); return; }
    await createEditorFile(file, window.ScratchCode.starterFile(file));
  } catch (e) { toast(errText(e), true); }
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
  const instance = current.id;
  if (!(await confirmBox(label + ' · ' + T('Off'), 'Enable the addon for this instance and translate the script?', 'Turn on'))) return false;
  if (current.id !== instance) return false;
  await call(api.addons.set, instance, id, true);
  if (current.id !== instance) return false;
  await refreshAddonState();
  if (current.id !== instance) return false;
  refreshScriptTools();
  return Boolean(addonOn[id]);
}
async function switchLanguage(to) {
  if (!script.name) return;
  const id = current.id, original = script, revision = script.revision;
  const unchanged = () => current.id === id && script === original && revision === original.revision;
  const from = langOf(script.name);
  if (to === from) return;
  if (to === 'blocks' && !(await ensureAddon('scratchcode', 'ScratchCode'))) return;
  if (to === 'blocks' || from === 'blocks') await call(window.loadBlockTools);
  if (!unchanged()) return;
  if (to === 'python' && !(await ensureAddon('pycode', 'PyCode'))) return;
  if (!unchanged()) return;
  const T = window.CodeTranslate;
  const old = script.name;
  const oldText = from === 'blocks' ? window.ScratchCode.serialize(old) : editor.value;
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
  const replacing = scriptFiles.some(f => f.name === file);
  if (replacing && !(await confirmBox('Replace file', file + '\n' + window.I18N.t('Replace the existing file with the translated script?'), 'Replace'))) {
    if (to === 'blocks') { setBlockMode(Boolean(script.blocks)); if (script.blocks) await openScript(script.name); }
    return;
  }
  if (!unchanged()) return;
  if (to === 'blocks') text = window.ScratchCode.serialize(file);
  // look before changing: the old code next to the new one
  const shown = to === 'blocks' ? T.cleanBlocksLua(text) : text;
  const ok = await dialog({
    title: `Translate to ${LANG_NAME[to]}?`, wide: true, ok: 'Change',
    text: old + ' → ' + file + '\n' + window.I18N.t('The old file will go to the Recycle Bin. Use Undo to restore it.')
      + (to === 'blocks' && raw ? '\n' + window.I18N.t('Lua blocks kept') + ' · ' + raw : ''),
    fields: [], content: previewPanes(old, from, oldText, file, to, shown),
  });
  if (!ok || !unchanged()) {
    if (to === 'blocks') setBlockMode(false);
    return;
  }
  $('langSwitch').classList.add('busy');
  let replaced;
  try {
    if (replacing) replaced = await call(api.readScript, id, file);
    if (!unchanged()) return;
    await call(api.writeScript, id, file, text, !replacing, replaced);
    if (!unchanged()) return;
    await call(api.deleteScript, id, old);
    if (!unchanged()) return;
    script.dirty = false;
    await loadScripts();
    if (current.id !== id) return;
    await openScript(file);
  } finally {
    $('langSwitch').classList.remove('busy');
    if (to === 'blocks' && script === original) setBlockMode(false);
  }
  toast(`Translated to ${LANG_NAME[to]}: ${file}. The old ${old} is in the Recycle Bin`, false, {
    label: 'Undo',
    run: async () => {
      if (current.id !== id || script.name !== file || script.dirty) { toast('Undo unavailable. The open script changed.', true); return; }
      const translated = script;
      const onDisk = await call(api.readScript, id, file);
      if (onDisk !== text || script !== translated || script.dirty) { toast('Undo unavailable. The open script changed.', true); return; }
      await call(api.writeScript, id, old, oldText, true);
      if (script !== translated || script.dirty) return;
      if (replacing) await call(api.writeScript, id, file, replaced, false, text);
      else await call(api.deleteScript, id, file);
      if (current.id !== id || script !== translated || script.dirty) return;
      await loadScripts();
      if (current.id !== id) return;
      await openScript(old);
      toast(`Back to ${old}`);
    },
  });
}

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
document.querySelectorAll('#langSwitch button').forEach(b => {
  b.onclick = () => switchLanguage(b.dataset.lang).catch(e => toast(errText(e), true));
});

$('deleteScriptBtn').onclick = async () => {
  const id = current.id, previous = script, revision = script.revision;
  if (!script.name || !(await confirmBox('Move to Recycle Bin', `Move ${script.name} to the Recycle Bin?`, 'Move'))) return;
  if (previous !== script || revision !== script.revision) return;
  try { await call(api.deleteScript, id, previous.name); } catch { return; }
  if (previous !== script || revision !== script.revision) return;
  closeEditor();
  loadScripts();
  toast('Moved to the Recycle Bin');
};

// ---------------------------------------------------------------- mods
const { loadInstalledMods, refreshBrowse, modFilter } = initMods();

// ---------------------------------------------------------------- addons and imports
// Addons (ScratchCode, PyCode) are switched on per instance. Imports are Lua modules copied to scripts/libraries.
let addonOn = {}, addonRead = 0;
async function refreshAddonState() {
  const id = current.id, serial = ++addonRead;
  try {
    const list = await api.addons.list(id);
    if (id !== current.id) return [];
    if (serial === addonRead) addonOn = Object.fromEntries(list.map(a => [a.id, a.enabled]));
    return list;
  } catch (e) {
    if (id === current.id && serial === addonRead) { addonOn = {}; toast(errText(e), true); }
    return [];
  }
}

async function loadAddons() {
  const id = current.id;
  const box = $('addonList');
  const request = box.pending = {};
  if (box.instance !== id) {
    box.instance = id;
    box.replaceChildren();
    $('importList').pending = null;
    $('importList').replaceChildren();
  }
  const list = await refreshAddonState();
  if (id !== current.id || request !== box.pending) return;
  box.innerHTML = '';
  if (!list.length) box.appendChild(el('div', 'empty-state', 'No addons available for this instance.'));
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
      if (id !== current.id || btn.disabled || request !== box.pending) return;
      btn.disabled = true;
      try { await call(api.addons.set, id, a.id, !a.enabled); }
      catch { return; }
      finally { btn.disabled = false; }
      if (id !== current.id) return;
      toast(a.name + ' · ' + T(a.enabled ? 'Disabled' : 'Enabled'));
      await loadAddons();
      if (id === current.id && typeof refreshScriptTools === 'function') refreshScriptTools();
    };
    actions.appendChild(btn);
    card.append(head, el('p', null, a.description), actions);
    box.appendChild(card);
  }
  if (!current.luaSupported) {
    const notice = el('div', 'notice');
    notice.append(icon('info'), el('div', null, `Addons and imports work in a Minecraft ${state.luaVersion} instance, where the Lua mod runs.`));
    box.prepend(notice);
  }
  await loadImports();
}

async function loadImports() {
  const id = current.id;
  const box = $('importList');
  const request = box.pending = {};
  let list;
  try { list = await api.imports.list(id); }
  catch (err) {
    if (id === current.id && request === box.pending) toast(errText(err), true);
    return;
  }
  if (id !== current.id || request !== box.pending) return;
  box.innerHTML = '';
  if (!list.length) box.appendChild(el('div', 'empty-state', 'No libraries available for this instance.'));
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
    st.append(icon(a.installed ? 'check' : 'info'), document.createTextNode(a.unavailable ? 'File unavailable' :
      a.modified ? 'Local changes kept. Rename the file in the scripts folder before reinstalling.' :
      a.installed ? (a.outdated ? 'Installed (update available)' : 'Installed') : 'Not installed'));
    actions.appendChild(st);
    const copy = el('button', 'ghost-btn'); copy.append(icon('copy'), document.createTextNode('Copy example'));
    copy.onclick = async () => {
      try { await api.copy(a.example); toast('Example copied'); }
      catch (e) { toast(errText(e), true); }
    };
    actions.appendChild(copy);
    if (a.installed) {
      const rm = el('button', 'ghost-btn danger'); rm.append(icon('trash'), document.createTextNode('Remove'));
      rm.onclick = async () => {
        if (id !== current.id || !await confirmBox('Remove', `Move ${a.file} to the Recycle Bin?`, 'Remove') || id !== current.id) return;
        try {
          await call(api.imports.remove, id, a.id);
          if (id === current.id) { toast(`${a.name} moved to the Recycle Bin`); await loadImports(); }
        }
        catch { /* call already shows the error */ }
      };
      actions.appendChild(rm);
    }
    if (!a.unavailable && (!a.installed || a.outdated)) {
      const ins = el('button', 'primary-btn');
      ins.append(icon('download'), document.createTextNode(a.outdated ? 'Update' : 'Install'));
      ins.onclick = async () => {
        if (id !== current.id || ins.disabled) return;
        ins.disabled = true;
        try {
          await api.imports.install(id, a.id);
          if (id === current.id) toast(`${a.name} installed in scripts/libraries`);
          if (id === current.id) await loadImports();
        } catch (e) { if (id === current.id) toast(errText(e), true); }
        finally { ins.disabled = false; }
      };
      actions.appendChild(ins);
    }
    card.append(head, el('p', null, a.description), pre, actions);
    box.appendChild(card);
  }
}

// ---------------------------------------------------------------- docs
const loadDocs = window.createDocsView({
  api, el, $, icon, toast, errText, confirmBox,
  isActive: () => activeTab === 'docs',
  game: () => ({ id: current?.id, up: bridgeUp, pid: target() }),
});

// ---------------------------------------------------------------- settings
$('settingsForm').elements.memoryMb.oninput = e => { $('memoryValue').textContent = fmtGb(Number(e.target.value)); };
$('settingsForm').onsubmit = async e => {
  e.preventDefault();
  const form = e.target, f = form.elements, id = current.id;
  const request = form.saveRequest = {};
  let next;
  try {
    next = await call(api.saveInstance, {
      id, name: f.name.value, memoryMb: f.memoryMb.value, width: f.width.value, height: f.height.value,
      jvmArgs: f.jvmArgs.value, javaPath: f.javaPath.value, closeOnLaunch: $('closeOnLaunch').checked,
    });
  } catch { return; }
  if (form.saveRequest !== request || id !== current.id || next.selected !== id) return;
  state = next;
  render();
  toast('Settings saved');
};
$('deleteInstanceBtn').onclick = async () => {
  const id = current.id;
  if (!(await confirmBox('Remove instance', `Remove "${current.name}" from the list? Its files (worlds, scripts, mods) stay on disk.`, 'Remove'))) return;
  if (id !== current.id || !await canDiscard() || id !== current.id) return;
  let next;
  try { next = await call(api.deleteInstance, id); } catch { return; }
  launchFailures.delete(id);
  if (current.id !== id) return;
  state = next;
  closeEditor();
  render();
  refreshTab();
};

// ---------------------------------------------------------------- account & instances
const { openAccounts, closeAccounts } = initAccounts();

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
  if (!await canDiscard()) return;
  const id = current.id;
  let next;
  try { next = await call(api.createInstance, r); } catch { return; }
  if (id !== current.id) return;
  state = next;
  closeEditor();
  render();
  refreshTab();
};

document.querySelectorAll('[data-folder]').forEach(b => {
  b.onclick = () => call(api.openFolder, current.id, b.dataset.folder).catch(() => {});
});
document.querySelectorAll('[data-win]').forEach(b => {
  b.onclick = () => call(api.window, b.dataset.win).catch(() => {});
});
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

function luminance(hex) {
  const [r, g, b] = hexRgb(hex).map(byte => {
    const c = byte / 255;
    return c <= .04045 ? c / 12.92 : ((c + .055) / 1.055) ** 2.4;
  });
  return .2126 * r + .7152 * g + .0722 * b;
}

// Keep the chosen colour. Clamp the button gradient only at its low-contrast end.
function accentColors(hex) {
  const dark = luminance(hex) >= .175;
  const ink = dark ? '#000000' : '#ffffff';
  const stop = (to, amount) => {
    for (let i = 9; i > 0; i--) {
      const shade = mix(hex, to, amount * i / 9);
      if (dark ? luminance(shade) >= .175 : luminance(shade) <= .183) return shade;
    }
    return hex;
  };
  let text = hex;
  for (let n = 1; n <= 10 && luminance(text) < .43; n++) text = mix(hex, '#ffffff', n / 10);
  return { ink, text, light: stop('#ffffff', .18), shade: stop('#000000', .18) };
}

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
  const source = l;
  l = { ...LOOK_DEFAULT };
  for (const [key, fallback] of Object.entries(LOOK_DEFAULT)) {
    const value = source?.[key];
    if (typeof value === typeof fallback && (typeof value !== 'number' || Number.isFinite(value))) l[key] = value;
  }
  if (l.scale < 80 || l.scale > 200) l.scale = LOOK_DEFAULT.scale;
  if (!okHex(l.accent)) l.accent = LOOK_DEFAULT.accent;
  if (!okHex(l.secondary)) l.secondary = LOOK_DEFAULT.secondary;
  look = l;
  const r = document.documentElement.style, hex = l.accent;
  r.setProperty('--accent', hex);
  r.setProperty('--accent-rgb', hexRgb(hex).join(', '));
  const colors = accentColors(hex);
  r.setProperty('--accent-light', colors.light);
  r.setProperty('--accent-2', colors.shade);
  r.setProperty('--accent-text', colors.text);
  r.setProperty('--accent-dark', mix(hex, '#000000', 0.45));
  r.setProperty('--on-accent', colors.ink);
  r.setProperty('--second', l.secondary);
  r.setProperty('--second-rgb', hexRgb(l.secondary).join(', '));
  if (!Object.hasOwn(TONES, l.tone)) l.tone = LOOK_DEFAULT.tone;
  let t = TONES[l.tone][1];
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
  try {
    localStorage.setItem('luancher.look', JSON.stringify(l));
    localStorage.setItem('luancher.theme', hex);
  } catch { /* The main process also keeps the appearance settings. */ }
  try { editor.refresh(); } catch { /* the editor is not made yet */ }
}
function fitWindow() {
  const zoom = Number(document.body.style.zoom) || 1;
  const width = window.innerWidth / zoom, height = window.innerHeight / zoom;
  document.body.classList.toggle('compact-window', width < 880 || height < 540);
  document.body.classList.toggle('stacked-window', width < 680 || height < 450);
  document.body.style.setProperty('--client-height', height + 'px');
}
window.addEventListener('resize', fitWindow);
function applyBodyLook(l) {
  document.body.classList.toggle('no-glow', !l.glow);
  document.body.classList.toggle('no-motion', !l.motion);
  document.body.classList.toggle('grid-cards', !!l.gridCards);
  document.body.style.zoom = String(l.scale / 100);
  fitWindow();
}
applyLook(look);

let lookSaveTimer = null, lookRevision = 0, pendingTheme = null;
async function setLook(change, rerender = true) {
  const revision = ++lookRevision;
  applyLook(Object.assign({}, look, change));
  if (rerender) renderThemeSettings();
  clearTimeout(lookSaveTimer);
  lookSaveTimer = setTimeout(async () => {
    const snapshot = { ...look };
    try {
      if (pendingTheme !== null || snapshot.accent !== (state.theme || '').toLowerCase()) {
        pendingTheme = revision;
        const theme = await call(api.setOption, 'theme', snapshot.accent);
        if (revision !== lookRevision) return;
        state.theme = theme.theme;
        pendingTheme = null;
      }
      const saved = await call(api.setOption, 'look', snapshot);
      if (revision === lookRevision) state.look = saved.look;
    } catch { /* shown by call, retry the accent on the next change */ }
  }, 200);
}

function swatchRow(box, list, cur, onPick, withCustom) {
  box.innerHTML = '';
  for (const [name, hex] of list) {
    const b = el('button', 'swatch' + (box.id === 'secondSwatches' ? ' small' : '') + (hex === cur ? ' active' : ''));
    b.type = 'button';
    b.title = name + ' accent';
    b.setAttribute('aria-label', b.title);
    b.setAttribute('aria-pressed', String(hex === cur));
    b.style.background = `linear-gradient(160deg, ${mix(hex, '#ffffff', 0.15)}, ${mix(hex, '#000000', 0.2)})`;
    b.onclick = () => onPick(hex);
    box.appendChild(b);
  }
  if (withCustom) {
    const custom = el('label', 'swatch swatch-custom' + (box.id === 'secondSwatches' ? ' small' : '') + (list.some(t => t[1] === cur) ? '' : ' active'));
    custom.title = 'Custom colour';
    const input = el('input');
    input.type = 'color';
    input.setAttribute('aria-label', custom.title);
    input.value = cur;
    input.oninput = () => applyLook(Object.assign({}, look, box.id === 'secondSwatches' ? { secondary: input.value } : { accent: input.value }));
    input.onchange = () => onPick(input.value.toLowerCase());
    custom.appendChild(input);
    box.appendChild(custom);
  }
}

function renderThemeSettings() {
  const prior = document.activeElement;
  const group = prior?.closest('#themeSwatches, #secondSwatches, #toneTiles, #patternTiles');
  const index = group ? [...group.querySelectorAll('input,button')].indexOf(prior) : -1;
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
    b.setAttribute('aria-pressed', String(look.tone === id));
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
    b.setAttribute('aria-pressed', String(look.pattern === id));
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
  slider('Launcher size', 'scale', 80, 200, 5, v => v + '%');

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
  if (index >= 0) group.querySelectorAll('input,button')[index]?.focus({ preventScroll: true });
}

// ---------------------------------------------------------------- launcher updates (GitHub Releases)
const T = s => (window.I18N && window.I18N.t ? window.I18N.t(s) : s);
async function previousVersion() {
  const b = $('updatePrevious');
  if (!api.update?.previous) return;
  try {
    const version = await api.update.previous(false);
    b.hidden = !version;
    if (version) b.replaceChildren(el('span', '', 'Show previous version'), ' · v' + version);
  } catch { b.hidden = true; }
}
$('updatePrevious').onclick = async () => {
  const b = $('updatePrevious');
  b.disabled = true;
  try {
    await api.update.previous(true);
    toast('Close this launcher, then open the selected Luancher.exe to use the previous version.');
  } catch (e) { toast(errText(e), true); }
  finally { b.disabled = false; }
};
function showUpdate(info) {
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
  if ($('updateInstall').disabled) return;
  if (state.games && state.games.length) { toast(T('Close the game first'), true); return; }
  if (script.dirty) { toast(T('Unsaved changes'), true); switchTab('scripts'); return; }
  $('updateInstall').disabled = true;
  toast(T('Downloading the update...'));
  let restarting = false;
  try { restarting = (await api.update.install()) === 'restart'; }
  catch (err) { toast(errText(err), true); }
  finally { $('updateInstall').disabled = restarting; }
}
$('updateCheck').onclick = () => checkUpdate(true);
$('updateInstall').onclick = installUpdate;

// ---------------------------------------------------------------- start
(async () => {
  state = await api.getState();
  if (state.storageWarning) storageNotice({ message: state.storageWarning, action: state.storageAction });
  // the saved look (config) wins over this window's copy; an older config only has the theme colour
  applyLook(Object.assign({}, look, state.look || {}, okHex(state.theme) ? { accent: state.theme } : {}));
  applyBodyLook(look);
  renderThemeSettings();
  render();
  redrawLog();
  updateEditorButtons();
  editor.disabled = true;
  editor.refresh();
  requestIdleCallback(async () => {
    const [text, data] = await Promise.all([api.docs.completions().catch(() => ''), api.docs.api().catch(() => null)]);
    editor.setCompletions(text, data);
  }, { timeout: 800 });
  loadScripts();
  loadInstalledMods();
  showUpdate(null);
  api.update?.ready?.().catch(() => {});
  setTimeout(() => checkUpdate(false), 4000);
})().catch(err => toast(errText(err), true));
