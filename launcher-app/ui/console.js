'use strict';

function initConsole() {
  const LEVELS = { INFO: true, WARN: true, ERROR: true };
  const isLua = entry => /\] (Luancher|LuaRuntime|Lua)\b|\[Luancher\]/.test(entry.text);
  function logFilter() {
    const lua = $('luaOnly').checked, query = $('logSearch').value.trim().toLowerCase();
    return entry => {
      const level = entry.level === 'FATAL' ? 'ERROR' : entry.level === 'DEBUG' ? 'INFO' : entry.level;
      return LEVELS[level] !== false && (!lua || isLua(entry)) && (!query || entry.text.toLowerCase().includes(query));
    };
  }
  function makeLine(entry) {
    const row = el('div', 'l-' + (entry.level === 'INPUT' ? 'INPUT' : isLua(entry) && entry.level === 'INFO' ? 'LUA' : entry.level), entry.text);
    if (entry.level === 'ERROR' || entry.level === 'FATAL') {
      const fix = window.luaAI?.canFix?.(entry);
      const explain = el('button', 'ghost-btn small', fix ? 'Fix' : 'Explain');
      explain.onclick = () => window.luaAI.explain(entry.text, !!fix && window.luaAI.canFix(entry));
      row.append(explain);
    }
    return row;
  }
  // Keep search and Copy independent of the visible page. The character budget also
  // bounds very long stack traces. Render at most one update per animation frame.
  const LOG_PAGE = 200;
  let logChars = 0, logPending = false, logQueued = false, logAIQueued = false;
  let matches = [], visible = logFilter(), logStart = 0;
  function renderLogPage(older = false) {
    const log = $('log'), frag = document.createDocumentFragment();
    const end = older ? Math.min(logStart, matches.length) : matches.length;
    const previous = older ? log.scrollHeight - log.scrollTop : 0;
    logStart = Math.max(0, end - LOG_PAGE);
    if (logStart) {
      const more = el('button', 'ghost-btn small', 'Load more');
      more.onclick = () => renderLogPage(true);
      frag.append(more);
    }
    for (let i = logStart; i < end; i++) {
      const entry = matches[i];
      if (entry.level === 'ERROR' || entry.level === 'FATAL') {
        frag.append(makeLine(entry));
        continue;
      }
      // Adjacent messages with the same styling share a text node.
      const lines = [entry.text];
      while (i + 1 < end && matches[i + 1].level === entry.level &&
          (entry.level !== 'INFO' || isLua(entry) === isLua(matches[i + 1]))) lines.push(matches[++i].text);
      frag.append(makeLine({ level: entry.level, text: lines.join('\n') }));
    }
    if (older) {
      log.firstElementChild?.remove();
      log.prepend(frag);
      log.scrollTop = log.scrollHeight - previous;
    } else {
      if (!frag.childNodes.length) frag.append(el('div', 'empty', logLines.length
        ? 'No matching log entries.' : 'Game logs appear here after you click Play.'));
      log.replaceChildren(frag);
      log.scrollTop = log.scrollHeight;
      logPending = false;
    }
  }
  function redrawLog() {
    visible = logFilter();
    matches = logLines.filter(visible);
    renderLogPage();
  }
  function flushLog() {
    logQueued = false;
    if (!logPending || activeTab !== 'console') return;
    const log = $('log');
    if (log.scrollTop + log.clientHeight >= log.scrollHeight - 30) renderLogPage();
  }
  $('log').onscroll = () => { if (!logQueued) flushLog(); };
  function pushLog(entry) {
    if (typeof entry === 'string') entry = { level: 'INFO', text: entry };
    logLines.push(entry);
    logChars += entry.text.length;
    if (activeTab === 'console') {
      if (visible(entry)) { matches.push(entry); logPending = true; }
      else if (logLines.length === 1) logPending = true;
    }
    if (logLines.length > MAX_LOG || logChars > 16000000) {
      let prune = 0;
      const batch = Math.min(1000, Math.floor(logLines.length / 10));
      while (prune < logLines.length - 1 && (logLines.length - prune > MAX_LOG ||
          logChars > 16000000 || prune < batch)) {
        logChars -= logLines[prune++].text.length;
      }
      const removed = logLines.splice(0, prune);
      if (activeTab === 'console') {
        const count = removed.filter(visible).length;
        matches.splice(0, count);
        logStart = Math.max(0, logStart - count);
        logPending = true;
      } else matches = [];
    }
    if (activeTab !== 'console' && (entry.level === 'ERROR' || entry.level === 'FATAL')) {
      $('consoleDot').hidden = false;
      if (activeTab === 'ai' && !logAIQueued) {
        logAIQueued = true;
        queueMicrotask(() => { logAIQueued = false; window.luaAI?.refreshControls(); });
      }
    }
    if (activeTab === 'console' && logPending && !logQueued) {
      logQueued = true;
      requestAnimationFrame(flushLog);
    }
  }
  api.on('log', pushLog);
  document.querySelectorAll('.filters input[data-level]').forEach(cb => {
    cb.onchange = () => { LEVELS[cb.dataset.level] = cb.checked; redrawLog(); };
  });
  $('luaOnly').onchange = redrawLog;
  let logTimer;
  $('logSearch').oninput = () => { clearTimeout(logTimer); logTimer = setTimeout(redrawLog, 120); };
  $('clearLogBtn').onclick = () => { logLines.length = logChars = 0; redrawLog(); };
  $('copyLogBtn').onclick = async () => {
    await api.copy(logLines.filter(logFilter()).map(e => e.text).join('\n'));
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
    const id = current.id;
    try { await api.bridge.eval(id, code, target()); }
    catch (err) {
      pushLog({ level: 'ERROR', instanceId: id, text: '[Luancher] ' + errText(err) });
      toast(errText(err), true);
    }
  };
  $('promptInput').addEventListener('keydown', e => {
    if (e.key === 'ArrowUp' && historyPos > 0) { e.preventDefault(); $('promptInput').value = history[--historyPos]; }
    if (e.key === 'ArrowDown') { e.preventDefault(); historyPos = Math.min(history.length, historyPos + 1); $('promptInput').value = history[historyPos] || ''; }
  });

  return { pushLog, redrawLog };
}
