'use strict';
// Runs inside the block editor webview: the launcher's ScratchCode editor (scratch.js) talking to the extension.
(function () {
  const vscode = acquireVsCodeApi();
  const SC = window.ScratchCode;
  const $ = id => document.getElementById(id);
  let name = 'script.mblock';
  let loading = false;
  let timer = null;
  let mounted = false;

  function message(html, buttons) {
    const m = $('msg');
    if (!html) { m.style.display = 'none'; return; }
    m.innerHTML = html;
    for (const [label, fn] of buttons || []) {
      const b = document.createElement('button');
      b.textContent = label;
      b.onclick = fn;
      m.appendChild(document.createElement('br'));
      m.appendChild(b);
    }
    m.style.display = 'block';
  }

  function showLua() {
    const pre = $('lua');
    if (pre.classList.contains('on')) { try { pre.textContent = SC.toLua(name); } catch (e) { pre.textContent = String(e); } }
  }

  function changed() {
    if (loading) return;
    clearTimeout(timer);
    timer = setTimeout(() => {
      try {
        vscode.postMessage({ type: 'edit', text: SC.serialize(name) });
        showLua();
      } catch (e) { vscode.postMessage({ type: 'error', text: String(e && e.message || e) }); }
    }, 250);
  }

  function mount() {
    if (mounted) return;
    SC.mount($('blocks'), changed);
    mounted = true;
    new ResizeObserver(() => SC.resize()).observe($('blocks'));
  }

  function load(text) {
    mount();
    loading = true;
    try {
      if (!text.trim()) {
        // a new empty file: the starter blocks
        SC.load(SC.starterFile(name));
        message(null);
        loading = false;
        changed();
        return;
      }
      const state = SC.blocksOf(text);
      if (state) {
        SC.load(text);
        message(null);
      } else {
        SC.load('');
        message('This file has Lua code but no blocks yet.', [
          ['Make blocks from this Lua', () => convert(text)],
          ['Open as text', () => vscode.postMessage({ type: 'text' })],
        ]);
      }
    } catch (e) {
      message('The blocks could not be loaded: ' + String(e && e.message || e).replace(/[<>&]/g, ''), [['Open as text', () => vscode.postMessage({ type: 'text' })]]);
    } finally { loading = false; }
    showLua();
  }

  function convert(text) {
    try {
      const r = window.CodeTranslate.luaToBlocks(text);
      loading = true;
      SC.loadState(r.state);
      loading = false;
      message(null);
      changed();
    } catch (e) {
      loading = false;
      const msg = String(e && e.message || e).replace(/^\[(\d+):(\d+)\]/, 'line $1:');
      vscode.postMessage({ type: 'error', text: 'could not make blocks: ' + msg });
    }
  }

  $('run').onclick = () => vscode.postMessage({ type: 'run' });
  $('reset').onclick = () => vscode.postMessage({ type: 'reset' });
  $('text').onclick = () => vscode.postMessage({ type: 'text' });
  $('tidy').onclick = () => { const ws = window.Blockly.getMainWorkspace(); if (ws) { ws.cleanUp(); changed(); } };
  $('showLua').onclick = () => {
    const pre = $('lua');
    pre.classList.toggle('on');
    $('showLua').textContent = pre.classList.contains('on') ? 'Hide Lua' : 'Show Lua';
    showLua();
    setTimeout(() => SC.resize(), 0);
  };
  window.addEventListener('keydown', e => {
    if (e.key === 'F5') { e.preventDefault(); vscode.postMessage({ type: 'run' }); }
  });

  window.addEventListener('message', e => {
    const m = e.data;
    if (m.type === 'load') {
      name = m.name || name;
      load(m.text || '');
    }
  });

  if (!SC || !SC.available()) {
    message('The block editor did not load (Blockly is missing).');
  }
  vscode.postMessage({ type: 'ready' });
})();
