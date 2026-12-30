'use strict';

(() => {
  const panel = $('aiMessages');
  const promptBox = $('aiPrompt');
  const historyList = $('aiHistory');
  const search = $('aiSearch');
  const provider = $('aiProvider');
  const address = $('aiBase');
  const model = $('aiModel');
  const configButtons = [provider, address, model, $('aiPaste'), $('aiForget'), $('aiModels')];
  let cfg, chats = [], chat, sending, configuring = false, instance, revision = 0, reference;
  const status = (text = '', box = $('aiStatus')) => { box.hidden = !text; box.textContent = text; };
  const setupHint = 'Choose a provider, API key and model in Settings.';
  // The launcher's own follow-up after its check of the code. Shown as a small note, not as the user's words.
  const checkNote = 'Launcher check: ';
  const scopeReply = 'Sorry, I can only help with Luancher code.';
  const contextHint = 'Context too long. Start a new chat or choose a larger context window.';
  const consoleBox = $('aiConsole');
  try { if (localStorage.getItem('luancher.aiConsole') === '0') consoleBox.checked = false; } catch { /* session only */ }
  consoleBox.onchange = () => {
    try { localStorage.setItem('luancher.aiConsole', consoleBox.checked ? '1' : '0'); } catch { /* session only */ }
    refreshControls();
  };
  // The chat list folds away, and stays that way after a restart.
  function foldChats(folded) {
    $('tab-ai').classList.toggle('folded', folded);
    $('aiSideToggle').setAttribute('aria-expanded', String(!folded));
  }
  let folded = false;
  try { folded = localStorage.getItem('luancher.aiFolded') === '1'; } catch { /* session only */ }
  foldChats(folded);
  $('aiSideToggle').onclick = () => {
    folded = !folded;
    foldChats(folded);
    try { localStorage.setItem('luancher.aiFolded', folded ? '1' : '0'); } catch { /* session only */ }
  };
  $('aiNewMini').onclick = () => $('aiNew').onclick();
  const draftCost = () => tokens(promptBox.value) + (attachedCode?.cost || 0) + attachmentCost(attachedError);
  const fitsFresh = extra => chat && systemTokens + extra <= budget(cfg.limits, cfg.provider);
  function freshChat() {
    status();
    display(null);
    promptBox.focus();
  }
  function contextAction(box, extra) {
    // Keep the draft and its visible attachment choices. Neither action sends it.
    if (fitsFresh(extra)) button(box, 'New chat', freshChat);
    else button(box, 'Settings', openSetup);
  }
  function guidance(message, retry = false) {
    const box = $('aiStatus');
    status(message);
    if (message === contextHint) {
      contextAction(box, draftCost());
    } else if (message === setupHint || /^(Check the API|No API credit)/.test(message)) {
      button(box, 'Settings', openSetup);
    } else if (retry && /^(Too many requests|Connection failed|The response was interrupted)/.test(message)) {
      button(box, 'Try again', () => submit(promptBox.value));
    }
  }
  const redact = text => redactAll(String(text || '').slice(0, 8000));
  const redactAll = text => text
    .replace(/(?:--?(?:accessToken|clientId|xuid|username|uuid)|(?:authorization|x-api-key|api[_-]?key|password|(?:access|refresh)[_-]?token|cookie)["']?)[:=\s]+[^\r\n]*/gi, '[redacted]')
    .replace(/\b(?:Bearer\s+\S+|https?:\/\/\S+|\S+@\S+\.\S+|[A-Za-z0-9_-]{32,})/gi, '[redacted]')
    .replace(/(?:[A-Z]:[\\/]Users[\\/]|\/(?:home|Users)\/)[^\\/\r\n]+/gi, '[user]');
  const repairs = new WeakMap();
  function lastError() {
    let i = logLines.findLastIndex(e => e.instanceId === current?.id && ['ERROR', 'FATAL'].includes(e.level));
    if (i < 0) return '';
    // XML logs include the traceback in one entry. Plain stdout can split it.
    const frame = e => e?.instanceId === current.id && /^(?:stack traceback:|\s+.+:\s*in\s+|\s+\.\.\.)/.test(e.text);
    for (let n = 0; n < 80 && i > 0 && frame(logLines[i]) && logLines[i - 1].instanceId === current.id; n++) i--;
    const lines = [logLines[i].text];
    while (lines.length < 80 && frame(logLines[++i])) lines.push(logLines[i].text);
    return redact(lines.join('\n'));
  }
  // The whole console of this instance. Only the oldest lines go when it does not fit the model.
  function fullConsole(room) {
    if (!consoleBox.checked) return '';
    const lines = [];
    let left = Math.min(400000, Math.floor(room * 2.5));
    for (let i = logLines.length - 1; i >= 0; i--) {
      const entry = logLines[i];
      if (entry.instanceId && entry.instanceId !== current?.id) continue;
      if ((left -= entry.text.length + 1) < 0) { lines.push('[older lines left out]'); break; }
      lines.push(entry.text);
    }
    return lines.length ? redactAll(lines.reverse().join('\n')) : '';
  }
  const openCode = () => script.name && !script.blocks && editor.value;
  const busy = () => !!sending || configuring;
  const drafts = new Map();
  let attachedCode, attachedError;
  const draftKey = () => cfg.id + '/' + instance;
  const titleOf = item => item.title || item.turns[0].content.slice(0, 72);
  let systemTokens, historyTokens = 0;
  // Match the system estimate's UTF-8 byte heuristic, without transferring
  // drafts, scripts or private errors to main or the network as the user types.
  function tokens(text) {
    if (!text) return 0;
    let bytes = text.length;
    for (let i = 0; i < text.length; i++) {
      const code = text.charCodeAt(i);
      if (code > 127) bytes += code < 2048 || (code >= 0xd800 && code <= 0xdfff) ? 1 : 2;
    }
    return Math.ceil(bytes / 3.2) + 6;
  }
  const tooLarge = 'Estimated input exceeds the context limit. Choose a larger model before sending.';
  const attachmentCost = text => text ? tokens(text) + 10 : 0;
  function budget(limits, provider) {
    const reserve = Math.min(limits?.output || Infinity, provider === 'anthropic' ? 16000 : 4096);
    return Math.max(0, Math.min(limits?.input || Infinity, (limits?.context || Infinity) - reserve));
  }
  function estimate(node, extra, prior = historyTokens) {
    node.replaceChildren();
    const settings = node === $('aiModelHint');
    const base = settings ? cfg?.systemTokens : systemTokens;
    if (!base || (settings ? !cfg?.model : !instance)) return;
    const total = base + prior + extra;
    const limit = budget(cfg?.limits, cfg?.provider);
    const known = Number.isFinite(limit);
    const risk = !known || total >= limit * 0.9;
    node.classList.toggle('warn', risk);
    node.append(el('span', '', 'Estimated input tokens'), ' ≈ ' + total.toLocaleString());
    if (known) node.append(' / ' + limit.toLocaleString());
    const draft = node === $('aiEstimate');
    const overflow = draft && fitsFresh(extra) ? contextHint : tooLarge;
    if (risk) node.append(' · ', el('span', '', total > limit ? overflow : known
      ? 'This may exceed the context limit. Start a new chat or choose a larger model.'
      : 'Context limit unknown. Check that the model has room for the input and reply.'));
    if (draft && total > limit && !busy() && $('aiStatus').hidden) contextAction(node, extra);
  }
  function estimateDraft() {
    estimate($('aiEstimate'), draftCost());
  }
  promptBox.oninput = estimateDraft;
  function filterHistory() {
    const query = search.value.trim().toLowerCase();
    historyList.replaceChildren();
    if (!query) historyList.add(new Option(T('New chat'), ''));
    for (const item of chats) {
      if (query && !titleOf(item).toLowerCase().includes(query) &&
          !item.turns.some(t => t.content.toLowerCase().includes(query))) continue;
      historyList.add(new Option(titleOf(item), item.id));
    }
    const none = !historyList.options.length;
    if (none) historyList.add(new Option(T('No matching chats'), ''));
    historyList.value = none ? '' : chat?.id || '';
    if (!none && historyList.selectedIndex < 0) {
      const hint = new Option(T('Search chats') + ' (' + historyList.options.length + ')', '');
      hint.disabled = true;
      historyList.prepend(hint);
      historyList.selectedIndex = 0;
    }
    historyList.disabled = busy() || none || !instance;
    drawChats();
  }
  // The visible list of chats. It follows the hidden select, which holds the filtered state.
  function drawChats() {
    const list = $('aiChats');
    list.replaceChildren();
    for (const option of historyList.options) {
      if (!option.value) continue;
      const item = el('button', 'ai-chat' + (option.value === chat?.id ? ' active' : ''));
      item.type = 'button';
      item.disabled = historyList.disabled;
      item.setAttribute('aria-current', String(option.value === chat?.id));
      const name = el('span', '', option.text);
      name.setAttribute('data-verbatim', '');
      item.append(name);
      item.onclick = () => { historyList.value = option.value; historyList.onchange(); };
      list.append(item);
    }
    if (search.value.trim() && !list.children.length) list.append(el('div', 'muted', 'No matching chats'));
    const title = $('aiTitle');
    title.textContent = chat ? titleOf(chat) : 'Lua AI';
  }
  search.oninput = filterHistory;
  search.onkeydown = e => {
    if (e.key !== 'Enter' || !search.value || historyList.disabled) return;
    const first = [...historyList.options].find(o => o.value);
    if (first) { historyList.value = first.value; historyList.onchange(); }
  };
  function clearAttachments() {
    attachedCode = attachedError = null;
    $('aiScript').checked = $('aiError').checked = false;
  }
  $('aiScript').onchange = () => {
    attachedCode = $('aiScript').checked && openCode() ? { name: script.name, source: editor.value, cost: attachmentCost(editor.value) } : null;
    refreshControls();
  };
  $('aiError').onchange = () => {
    attachedError = $('aiError').checked ? lastError() : null;
    refreshControls();
  };
  function leaveChat() {
    if (instance && cfg) {
      if (promptBox.value) drafts.set(draftKey(), { text: promptBox.value, chat: chat?.id });
      else drafts.delete(draftKey());
    }
    instance = chat = null;
    chats = [];
    clearAttachments();
    panel.replaceChildren();
    historyList.replaceChildren();
    search.value = '';
    historyTokens = 0;
    promptBox.value = '';
    status();
  }
  function configured() {
    return cfg?.model && cfg.provider === provider.value && model.value === cfg.model &&
      (cfg.provider !== 'custom' || address.value.trim() === cfg.base);
  }
  function refreshControls() {
    configButtons.forEach(b => { b.disabled = !!busy(); });
    model.disabled = busy() || !model.options.length;
    const loading = !instance || instance !== current?.id;
    const locked = loading || busy();
    promptBox.disabled = loading;
    $('aiStop').hidden = !sending || instance !== sending.instance;
    $('aiSend').hidden = !$('aiStop').hidden;
    $('aiSend').disabled = locked;
    search.disabled = $('aiNew').disabled = $('aiNewMini').disabled = locked;
    historyList.disabled = locked || (!!search.value.trim() && ![...historyList.options].some(o => o.value));
    $('aiRename').disabled = $('aiDelete').disabled = locked || !chat;
    $('aiRename').hidden = $('aiDelete').hidden = !chat;
    for (const item of $('aiChats').querySelectorAll('button')) item.disabled = locked;
    $('aiErrorChip').hidden = consoleBox.checked && !attachedError; // the console already has it
    $('aiScript').disabled = locked || (!attachedCode && !openCode());
    const error = attachedError || redact(repairs.get(chat)?.entry?.text) || lastError();
    $('aiError').disabled = locked || !error;
    $('aiFixError').hidden = !chat || !error;
    $('aiFixError').disabled = locked;
    $('aiScript').title = attachedCode?.name || script.name || '';
    $('aiError').title = error?.slice(0, 400) || '';
    $('aiScript').checked = !!attachedCode;
    $('aiError').checked = !!attachedError;
    $('aiDestination').textContent = configured() ? new URL(cfg.base).host + ' · ' + cfg.model : '';
    estimateDraft();
    $('aiDestination').title = configured() ? cfg.base + ($('aiEstimate').textContent ? '\n' + $('aiEstimate').textContent : '') : '';
  }
  function applyConfig(next) {
    const changed = cfg && cfg.model !== next.model;
    if (cfg && cfg.id !== next.id) leaveChat();
    cfg = next;
    provider.value = cfg.provider;
    $('aiAddress').hidden = provider.value !== 'custom';
    address.value = provider.value === 'custom' ? cfg.base : '';
    $('aiForget').hidden = !cfg.hasKey;
    $('aiPaste').hidden = cfg.provider === 'free';
    $('aiFreeHint').hidden = cfg.provider !== 'free';
    model.replaceChildren();
    for (const id of cfg.models || (cfg.model ? [cfg.model] : [])) {
      const limit = budget(cfg.modelLimits?.[id], cfg.provider);
      const marker = !Number.isFinite(limit) ? '?' : (cfg.systemTokens > limit ? '⚠ ' : '') + limit.toLocaleString();
      model.add(new Option(id + ' · ' + marker, id));
    }
    model.value = cfg.model;
    estimate($('aiModelHint'), 0, 0);
    if (changed && instance) display(chat);
    refreshControls();
  }
  async function configure(action) {
    if (busy()) return;
    revision++;
    configuring = true;
    refreshControls();
    const box = $('aiConfigStatus');
    status(action === 'models' ? 'Preparing…' : '', box);
    try {
      const next = await api.ai.configure({ action, provider: provider.value, base: address.value.trim(), model: model.value });
      applyConfig(next);
      if (action === 'paste' || action === 'model') toast('Settings saved');
      status('', box);
    } catch (e) {
      status(errText(e), box);
    } finally {
      configuring = false;
      refreshControls();
      if (activeTab === 'ai') load();
    }
  }
  provider.onchange = () => {
    const custom = provider.value === 'custom';
    $('aiAddress').hidden = !custom;
    if (custom) { address.focus(); address.oninput(); }
    else configure('select');
  };
  address.oninput = () => { model.replaceChildren(); $('aiModelHint').replaceChildren(); model.disabled = true; $('aiForget').hidden = true; };
  address.onblur = e => {
    if (configButtons.includes(e.relatedTarget)) return;
    if (address.value && address.value !== cfg?.base) configure('select');
  };
  address.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); configure('select'); } };
  $('aiPaste').onclick = () => configure('paste');
  $('aiForget').onclick = () => configure('forget');
  $('aiModels').onclick = () => configure('models');
  model.onchange = () => configure('model');
  function openSetup() {
    switchTab('settings');
    $('aiSettings').open = true;
    $('aiSettings').scrollIntoView?.({ block: 'center' });
    provider.focus();
  }
  $('aiSetup').onclick = openSetup;

  function button(row, label, action) {
    const b = el('button', 'ghost-btn small', label);
    b.type = 'button';
    b.onclick = async () => {
      if (busy() || b.disabled || b.getAttribute('aria-disabled') === 'true') return;
      b.setAttribute('aria-disabled', 'true');
      try { await action(); } catch (e) { toast(errText(e), true); }
      finally { b.removeAttribute('aria-disabled'); }
    };
    row.append(b);
    return b;
  }
  async function save(source, open = false, ext = '.lua') {
    const id = current.id, thread = chat;
    const taken = new Set(scriptFiles.map(f => f.name.toLowerCase()));
    if (script.name) taken.add(script.name.toLowerCase());
    let value = 'script' + ext;
    for (let n = 2; taken.has(value); n++) value = 'script-' + n + ext;
    const filename = v => v.toLowerCase().endsWith(ext) ? v : v + ext;
    const entered = await prompt({ title: 'Save as script', value, ok: 'Save',
      validate: v => !/^[^./\\:*?"<>|][^/\\:*?"<>|]{0,63}\.(?:lua|py)$/i.test(filename(v)) ? 'This file name is not allowed'
        : taken.has(filename(v).toLowerCase()) ? 'Choose a different file name.' : null });
    if (!entered || current.id !== id) return;
    const name = filename(entered);
    await api.createScript(id, name, source);
    if (thread) repairs.set(thread, { source, name });
    if (id !== current.id) return;
    const show = async () => {
      if (id !== current.id) return;
      switchTab('scripts');
      await openScript(name);
    };
    await loadScripts();
    if (open && !script.dirty) return show();
    if (id === current.id) toast('Saved', false, { label: 'Show', run: show });
  }
  function insert(source) {
    if (!script.name || script.blocks || langOf(script.name) !== 'lua') return save(source, true);
    switchTab('scripts');
    const area = $('codeArea');
    area.focus();
    editor.replaceRange(source, area.selectionStart, area.selectionEnd);
    if (chat) repairs.set(chat, { name: script.name, source: editor.value });
  }
  // asked: the user told the AI to run it, so there is no second question.
  async function run(source, asked = false) {
    if (!bridgeUp || !current.luaSupported) throw new Error('Start the game first');
    const id = current.id, selection = target(), thread = chat;
    const games = await api.bridge.list(id);
    if (id !== current.id || selection !== target()) return;
    // Pin the actual recipients before confirmation. A second game can start
    // while the dialog is open and must not receive the code implicitly.
    const recipients = games.filter(g => selection === 'all' || (selection == null ? games.length === 1 : g.pid === selection));
    if (!recipients.length || recipients.some(g => !Number.isSafeInteger(g.pid) || g.pid <= 0)) throw new Error('Could not run the script');
    const names = recipients.map(g => g.player || gamesHere().find(r => r.pid === g.pid)?.name || String(g.pid));
    const destination = current.name + ' · ' + (selection === 'all' ? T('All games') + ' · ' : '') + names.join(', ');
    if (!asked && !await confirmBox('Run in game', destination + '\n' + T('Review the code before running it.'), 'Run in game')) return;
    if (id !== current.id || selection !== target()) return;
    if (thread !== chat) return;
    const prior = repairs.get(thread);
    const repair = { source, name: prior?.source === source ? prior.name : null };
    if (thread) repairs.set(thread, repair);
    await Promise.all(recipients.map(async g => {
      try {
        const result = await api.bridge.eval(id, source, g.pid);
        if (result?.ok === false) throw new Error(result.error || 'Could not run the script');
      } catch (e) {
        repair.entry = { instanceId: id, level: 'ERROR', text: '[Luancher] ' + errText(e) };
        pushLog(repair.entry);
        throw e;
      }
    }));
    toast('Running');
    return () => Promise.all(recipients.map(g => api.bridge.reset(id, g.pid, 'console')));
  }
  function looksLikeLua(text) {
    if (/^\s*(?:local\s+\w+\s*=|Services\.\w+\.|print\s*\(|function\s+\w+\s*\()/.test(text)) return true;
    try { return window.luaparse.parse(text, { luaVersion: '5.1', comments: false }).body.length > 0; }
    catch { return false; }
  }
  const languageOf = name => /^(?:mpy|python|py)$/i.test(name) ? 'mPy' : /^(?:|m?lua|luau)$/i.test(name) ? 'mLua' : name;
  function paint(pre, source, language) {
    const light = language === 'mPy' ? window.highlightPy : language === 'mLua' ? window.highlightLua : null;
    if (light) pre.innerHTML = light(source).replace(/\n$/, ''); // the highlighters escape the code
    else pre.textContent = source;
  }
  const getReference = () => reference ||= api.docs.api().catch(() => { reference = null; return null; });
  const pyToLua = source => window.CodeTranslate.pyToLua(source);
  function block(parent, original, name, interrupted) {
    let source = original;
    const language = languageOf(name);
    const card = el('div', 'ai-code'), row = el('div', 'ai-row'), pre = el('pre');
    const label = el('span', 'ai-lang', language);
    label.setAttribute('data-verbatim', '');
    row.append(label);
    card.append(row, pre);
    parent.append(card);
    paint(pre, source, language);
    button(row, 'Copy', async () => { await api.copy(source); toast('Example copied'); });
    if (interrupted) return;
    if (language === 'mPy' && window.CodeTranslate) {
      button(row, 'Save as script', () => save(source, false, '.py'));
      try {
        pyToLua(source);
        button(row, 'Run in game', () => run(pyToLua(source))).classList.add('run');
      } catch (e) { card.append(el('div', 'ai-error', errText(e))); }
      return;
    }
    if (language !== 'mLua') {
      card.append(el('div', 'ai-error', 'Only Lua blocks can run here.'));
      return;
    }
    pre.className = 'ai-lua';
    button(row, 'Insert into editor', () => insert(source));
    button(row, 'Save as script', () => save(source));
    const review = button(row, 'Review changes', () => window.scriptReview.edit(source));
    review.disabled = true;
    const execute = button(row, 'Run in game', () => run(source));
    execute.classList.add('run');
    execute.disabled = true;
    getReference().then(data => {
      const repaired = checkLuancherLua.repair(window.luaparse, data, source);
      if (repaired.labels.length) {
        source = repaired.source;
        paint(pre, source, language);
        const note = el('div', 'ai-fixed');
        note.append(el('span', '', 'Fixed automatically'), ' · ' + repaired.labels.join(', '));
        card.append(note);
      }
      const { issues, syntaxError } = checkLuancherLua.inspect(window.luaparse, data, source, T);
      execute.disabled = syntaxError;
      review.disabled = syntaxError;
      review.title = 'Compare with the open Lua script before saving.';
      if (!issues.length) return;
      const warning = el('div', 'ai-error');
      warning.append(el('strong', '', syntaxError ? 'Errors' : 'Warnings'), '\n', issues.join('\n'));
      const suggestion = checkLuancherLua.suggest(window.luaparse, data, source, issues, syntaxError);
      if (suggestion) warning.append('\n', el('strong', '', 'Suggested fix'), '\n', el('code', '', suggestion));
      card.append(warning);
      const prompt = 'Make one minimal correction for this diagnostic. Return the complete Luancher Lua script.\n' +
        issues.at(syntaxError ? -1 : 0) + '\n\n' + source;
      button(warning, 'Fix', () => submit(prompt, true));
    });
  }
  // Bold, inline code, headings and lists of an answer, built as nodes. Never as HTML from the model.
  function prose(text) {
    const node = el('div', 'ai-text');
    text.split('\n').forEach((line, i) => {
      if (i) node.append('\n');
      const heading = /^#{1,5}\s+(.*)$/.exec(line);
      line = heading ? heading[1] : line.replace(/^(\s*)[-*]\s+/, '$1•  ');
      const target = heading ? node.appendChild(el('strong')) : node;
      for (const part of line.split(/(`[^`]+`|\*\*[^*]+\*\*)/)) {
        if (/^`[^`]+`$/.test(part)) target.append(el('code', '', part.slice(1, -1)));
        else if (/^\*\*[^*]+\*\*$/.test(part)) target.append(el('strong', '', part.slice(2, -2)));
        else if (part) target.append(part);
      }
    });
    return node;
  }
  const FENCES = /^[ \t]*`{3}[ \t]*([^\s`]*)([^\r\n]*)\r?\n([\s\S]*?)^[ \t]*`{3}[ \t]*\r?$/gm;
  function turn({ role, content, usage, model, provider, interrupted, learned }, target = panel) {
    const node = el('div', 'ai-turn ' + role);
    const plain = text => { if (text) node.append(role === 'user' ? el('div', 'ai-text', text) : text === scopeReply ? el('div', '', text) : prose(text)); };
    if (role === 'user' && content.startsWith(checkNote)) {
      node.className = 'ai-turn ai-check';
      node.append(el('span', '', 'Checking the code…'));
      node.title = content.slice(checkNote.length, 600);
    } else if (role === 'user') plain(content);
    else {
      const stats = el('div', 'ai-usage', model);
      // Anthropic reports uncached input separately. OpenAI includes cache hits in the prompt total.
      const extra = (provider || cfg?.provider) === 'anthropic' ? (usage?.cached || 0) + (usage?.created || 0) : 0;
      const total = usage?.input == null ? null : usage.input + extra;
      const regular = total != null && (usage.cached != null || usage.created != null)
        ? total - (usage.cached || 0) - (usage.created || 0) : null;
      const counters = { ...usage, input: total, regular: regular >= 0 ? regular : null };
      for (const [key, label] of [['input', 'Input tokens'], ['regular', 'Uncached input'], ['cached', 'Cache read'], ['created', 'Cache write'], ['output', 'Output tokens']]) {
        const n = counters[key];
        if (n == null) continue;
        const counter = el('span', key === 'cached' && n ? 'ai-cache' : '');
        counter.append(el('span', '', label), ' ' + n.toLocaleString());
        if (key === 'cached' && total > 0 && n <= total) counter.append(' (' + Math.round(100 * n / total) + '%)');
        stats.append('  ·  ', counter);
      }
      let start = 0;
      for (const match of content.matchAll(FENCES)) {
        plain(content.slice(start, match.index).trim());
        block(node, match[3], match[1], interrupted);
        start = match.index + match[0].length;
      }
      if (!start && looksLikeLua(content)) {
        block(node, content, 'lua', interrupted);
      } else plain(content.slice(start).trim());
      if (interrupted) node.append(el('div', 'ai-error', interrupted));
      if (learned) {
        const note = el('div', 'ai-learned');
        const name = el('span', '', 'github.com/' + learned);
        name.setAttribute('data-verbatim', '');
        note.append(el('span', '', 'Methods learned from'), ' ', name);
        node.append(note);
      }
      node.append(stats);
    }
    target.append(node);
  }
  function display(next) {
    chat = next;
    panel.replaceChildren();
    search.value = '';
    filterHistory();
    historyTokens = chat?.turns.reduce((sum, t) => sum + (t.interrupted ? 0 : tokens(t.content)), 0) || 0;
    if (chat) {
      // Only page the view. Sending and token estimates still use the full conversation.
      let before = chat.turns.length;
      const more = button(panel, 'Load more', () => {
        const distance = panel.scrollHeight - panel.scrollTop;
        prependTurns();
        panel.scrollTop = panel.scrollHeight - distance;
      });
      function prependTurns() {
        const page = document.createDocumentFragment(), end = before;
        before = Math.max(0, end - 32);
        for (let i = before; i < end; i++) turn(chat.turns[i], page);
        more.after(page);
        if (!before) more.remove();
      }
      prependTurns();
      const last = chat.turns.at(-1);
      if (last?.role === 'assistant' && last.interrupted) {
        button(panel.lastElementChild, 'Continue', () => submit('', false, true));
        const cost = el('div', 'ai-estimate');
        estimate(cost, tokens(last.content) + tokens(chat.turns.at(-2)?.content) + 100);
        panel.lastElementChild.append(cost);
      } else if (last?.role === 'assistant' && last.content.trim() === scopeReply) {
        button(panel.lastElementChild, 'New chat', () => $('aiNew').onclick());
      }
    }
    else {
      const empty = el('div', 'ai-empty');
      empty.append(el('h3', '', 'Lua AI'), el('div', '', configured() ? 'Review the code before running it.' : setupHint));
      if (!configured()) button(empty, 'Settings', openSetup);
      const examples = [
        'Create a Lua UI to load a 3D model from scripts/workspace and attach it to my head.',
        'Create a Lua panel with a button to show or hide my coordinates.',
        'Show a local notification when a chat message mentions my name. Do not send a reply.',
      ];
      const starters = el('div', 'ai-starters');
      for (const example of examples) {
        button(starters, example, () => {
          const draft = promptBox.value;
          const replace = examples.some(s => T(s) === draft);
          const start = replace ? 0 : promptBox.selectionStart;
          const end = replace ? draft.length : promptBox.selectionEnd;
          const text = (start && !/\s/.test(draft[start - 1]) ? '\n' : '') + T(example) +
            (end < draft.length && !/\s/.test(draft[end]) ? '\n' : '');
          if (draft.length - (end - start) + text.length > promptBox.maxLength) {
            return status('Shorten the draft to make room for this example.');
          }
          promptBox.setRangeText(text, start, end, 'end');
          estimateDraft();
          promptBox.focus();
        });
      }
      empty.append(starters, el('div', 'ai-privacy', 'Chats stay on disk. Each request sends the full documentation, chat and selected attachments to your provider.'));
      if (cfg?.provider === 'free') empty.append(el('div', 'ai-privacy', $('aiFreeHint').textContent));
      panel.append(empty);
    }
    refreshControls();
    panel.scrollTop = chat ? panel.scrollHeight : 0;
  }
  async function load() {
    if (!current || configuring) return;
    refreshControls();
    if (instance === current.id && cfg) {
      if (!configured() && chat) guidance(setupHint);
      else status();
      return;
    }
    const id = current.id, serial = ++revision;
    leaveChat();
    refreshControls();
    if (sending?.instance === id) {
      instance = id;
      chats = sending.chats;
      systemTokens = sending.systemTokens;
      promptBox.value = drafts.get(draftKey())?.text || '';
      display(sending.chat);
      showStream();
      return;
    }
    try {
      const data = await api.ai.history(id);
      if (serial !== revision || current.id !== id) return;
      applyConfig(data.cfg);
      instance = id;
      chats = data.chats;
      systemTokens = data.systemTokens;
      const draft = drafts.get(draftKey());
      promptBox.value = draft?.text || '';
      display(draft ? chats.find(c => c.id === draft.chat) : chats[0]);
      if (draft?.error) guidance(draft.error);
      else if (chat && !configured()) guidance(setupHint);
      drafts.delete(draftKey());
    } catch (e) { if (serial === revision && current.id === id) status(errText(e)); }
  }
  historyList.onchange = () => { clearAttachments(); status(); display(chats.find(c => c.id === historyList.value)); };
  $('aiNew').onclick = () => { clearAttachments(); freshChat(); };
  $('aiRename').onclick = async () => {
    const selected = chat, serial = revision;
    if (!selected || busy()) return;
    const result = await dialog({ title: 'Rename chat', fields: [{ name: 'title', value: titleOf(selected), maxLength: 80 }], ok: 'Save' });
    if (!result || busy() || selected !== chat || serial !== revision || instance !== current?.id) return;
    try {
      const title = await api.ai.rename(instance, selected.id, cfg.id, result.title);
      if (serial !== revision) return;
      selected.title = title;
      search.value = '';
      filterHistory();
    } catch (e) { if (serial === revision) status(errText(e)); }
  };
  $('aiDelete').onclick = async () => {
    const selected = chat, serial = revision;
    if (!chat || !await confirmBox('Delete chat', titleOf(chat), 'Remove')) return;
    if (revision !== serial || selected !== chat || busy()) return;
    try {
      await api.ai.remove(instance, chat.id);
      if (revision !== serial) return;
      chats = chats.filter(c => c !== selected);
      if (chat !== selected) { filterHistory(); return; }
      clearAttachments();
      display(chats[0]);
    } catch (e) { if (revision === serial && selected === chat) status(errText(e)); }
  };

  api.on('ai:delta', event => {
    if (event.id !== sending?.instance) return;
    sending.text += event.text;
    sending.state = event.state || 'Writing…';
    if (event.id === instance) drawStream();
  });
  let streamTimer;
  // Draw the first part at once, then at most every 80 ms: a long answer is parsed again each time.
  function drawStream() {
    if (streamTimer) return;
    streamNow();
    streamTimer = setTimeout(() => { streamTimer = 0; if (sending?.view?.isConnected) streamNow(); }, 80);
  }
  function streamNow() {
    const { view, text, state } = sending;
    if (!view) return;
    const stick = panel.scrollTop + panel.clientHeight >= panel.scrollHeight - 40;
    view.replaceChildren();
    // Close an unfinished block for the preview.
    const open = (text.match(/^[ \t]*`{3}/gm) || []).length % 2;
    const shown = open ? text + '\n```' : text;
    let start = 0;
    for (const match of shown.matchAll(FENCES)) {
      const before = shown.slice(start, match.index).trim();
      if (before) view.append(prose(before));
      const card = el('div', 'ai-code'), pre = el('pre');
      paint(pre, match[3], languageOf(match[1]));
      card.append(pre);
      view.append(card);
      start = match.index + match[0].length;
    }
    const rest = shown.slice(start).trim();
    if (rest) view.append(prose(rest));
    view.append(statusLine(state));
    if (stick) panel.scrollTop = panel.scrollHeight;
  }
  function statusLine(text) {
    const line = el('div', 'ai-status');
    line.setAttribute('role', 'status');
    line.append(el('i'), el('span', '', text));
    return line;
  }
  function showStream() {
    if (!chat) panel.replaceChildren();
    if (!sending.resume) turn({ role: 'user', content: sending.prompt });
    sending.view = el('div', 'ai-turn assistant');
    panel.append(sending.view);
    streamNow();
    panel.scrollTop = panel.scrollHeight;
  }
  // Match by the actual log entry, never by similar text in another chat.
  const canFix = entry => !!chat && instance === current?.id && entry.instanceId === instance && repairs.get(chat)?.entry === entry;
  $('aiFixError').onclick = () => explain(attachedError || repairs.get(chat)?.entry?.text || lastError(), true);
  async function explain(text, followUp = false) {
    if (busy()) { toast('AI is busy.', true); return; }
    const id = current.id, original = chat;
    await load();
    if (id !== current.id || instance !== id || busy() || (followUp && (!original || original !== chat))) return;
    if (!configured()) {
      toast(setupHint, true);
      openSetup();
      return;
    }
    const destination = cfg.id, chosen = cfg.model;
    const prompt = T(followUp ? 'Fix this Lua error and return the complete script.' : 'Explain this Luancher error and suggest one fix.');
    const content = el('div', 'explain-preview');
    const field = el('textarea');
    field.value = redact(text);
    field.spellcheck = false;
    field.setAttribute('aria-label', T('Review before sending'));
    const cost = el('div', 'ai-estimate');
    const message = el('input');
    message.value = prompt;
    message.setAttribute('aria-label', T('Fix last error'));
    content.append(el('b', '', cfg.base + ' · ' + chosen), followUp ? message : el('p', '', prompt), field);
    const code = el('textarea');
    if (followUp) {
      const repair = repairs.get(original);
      const related = script.name && (repair?.name === script.name || (!repair?.source &&
        (text.includes('[' + script.name + ']') || text.startsWith(script.name + ':'))));
      code.value = (related && openCode()) || repair?.source || attachedCode?.source || '';
      code.spellcheck = false;
      const label = el('label');
      label.append(el('span', '', 'Script code'), code);
      content.append(label);
    }
    const update = () => estimate(cost, tokens(message.value) + attachmentCost(field.value) + attachmentCost(code.value), followUp ? historyTokens : 0);
    field.oninput = code.oninput = message.oninput = update;
    update();
    content.append(cost);
    const ok = await dialog({ title: 'Review before sending',
      text: followUp ? 'Send this excerpt, this chat and the full documentation. Remove private details first.'
        : 'Send this excerpt and the full documentation in a new chat. Remove private details first.',
      fields: [], content, ok: 'Send',
      validate: () => !field.value.trim() || !message.value.trim() ? 'Review before sending' : null });
    if (!ok || !field.value.trim() || busy() || id !== current.id || instance !== id ||
        cfg.id !== destination || cfg.model !== chosen || !configured() || (followUp && original !== chat)) return;
    clearAttachments();
    if (!followUp) display(null);
    if (activeTab !== 'ai' || !followUp) switchTab('ai');
    return submit(message.value.trim(), false, false, field.value, code.value);
  }
  // Only the user's own words may start code. Text in the console or a script never can.
  const RUN_WORDS = /(?<!\p{L})(?:run|execute|launch|start|uruch[oa]m|odpal|włącz|wlacz|wykona|wystartuj|puść|pusc|ausführ|starte|ejecut|lanza|lance|exécut|démarr|esegui|avvia|execut|inicia|spust|запус|выполн|викона)|运行|执行|启动/iu;
  const YES = /^(?:tak|yes|yep|ok|okej|okay|sure|dawaj|pewnie|jasne|ja|sí|si|oui|sim|ano|да|так|好)(?!\p{L})/iu;
  const wantsRun = text => RUN_WORDS.test(text) || (text.length < 40 && YES.test(text.trim()));
  function lastBlocks(updated) {
    const last = updated.turns.at(-1);
    if (last?.role !== 'assistant' || last.interrupted) return [];
    return [...last.content.matchAll(FENCES)].map(m => ({ language: languageOf(m[1]), run: /(?:^|\s)run(?:\s|$)/i.test(m[2]), source: m[3] }));
  }
  function activity(text) {
    panel.querySelector('.ai-status')?.remove();
    if (!text) return;
    panel.append(statusLine(text));
    panel.scrollTop = panel.scrollHeight;
  }
  // After an answer: let the free AI correct unknown functions once, then run what the user asked to run.
  async function followUp(updated, prompt) {
    const same = () => instance === current?.id && chat === updated && !busy();
    const data = await getReference();
    if (!same()) return;
    let blocks = lastBlocks(updated);
    const check = source => {
      const repaired = checkLuancherLua.repair(window.luaparse, data, source).source;
      return { source: repaired, ...checkLuancherLua.inspect(window.luaparse, data, repaired) };
    };
    const issues = data?.services ? blocks.filter(b => b.language === 'mLua').flatMap(b => check(b.source).issues) : [];
    if (issues.length && cfg.provider === 'free') {
      const names = new Set(issues.map(text => /Services\.(\w+)/.exec(text)?.[1]));
      const lists = data.services.filter(s => names.has(s.name)).map(s => s.name + ' has only: ' + s.items.map(i => i.name).join(', '));
      const request = checkNote + 'these calls do not exist or have an error.\n' + issues.slice(0, 20).join('\n') + '\n' + lists.join('\n') +
        '\nFind the right functions in the documentation. Reply with the complete corrected script' +
        (blocks.some(b => b.run) ? ' in the same run block.' : '.');
      if (systemTokens + historyTokens + tokens(request) <= budget(cfg.limits, cfg.provider)) {
        updated = await submit(request, true);
        if (!updated || !same()) return;
        blocks = lastBlocks(updated);
      }
    }
    const wanted = blocks.findLast(b => b.run);
    if (!wanted || !wantsRun(prompt)) return;
    activity('Running the code…');
    try {
      let source = wanted.source;
      if (wanted.language === 'mPy') source = pyToLua(source);
      else {
        const result = check(source);
        if (result.syntaxError) throw new Error(result.issues.at(-1));
        source = result.source;
      }
      const stop = await run(source, true);
      activity('');
      if (!stop || !same()) return;
      const note = el('div', 'ai-running');
      note.append(el('i'), el('span', '', 'Running in game. End in game stops it.'));
      button(note, 'Stop', async () => { await stop(); note.remove(); });
      panel.append(note);
      panel.scrollTop = panel.scrollHeight;
    } catch (e) { activity(''); if (same()) guidance(errText(e)); }
  }
  async function submit(prompt, fix = false, resume = false, excerpt = null, source = '') {
    if ((!resume && !prompt.trim()) || busy() || instance !== current.id) return;
    if (!configured()) { guidance(setupHint); return; }
    const compose = !fix && !resume && excerpt == null;
    const input = { prompt, resume, id: chat?.id, providerId: cfg.id, model: cfg.model,
      script: compose ? attachedCode?.source : source,
      error: excerpt ?? (compose ? attachedError : '') };
    const snapshot = { attachedCode, attachedError };
    const extra = resume ? tokens(chat?.turns.at(-2)?.content) + tokens(chat?.turns.at(-1)?.content) + 100
      : tokens(prompt) + attachmentCost(input.script) + attachmentCost(input.error);
    if (systemTokens && systemTokens + historyTokens + extra > budget(cfg.limits, cfg.provider)) {
      const original = chat, selected = cfg, id = instance;
      if (!await confirmBox('Review before sending', compose && fitsFresh(extra) ? contextHint : tooLarge, 'Send anyway')) return;
      if (busy() || selected !== cfg || chat !== original || instance !== id || current.id !== id ||
          !configured() || (compose && (promptBox.value !== prompt || attachedCode !== snapshot.attachedCode || attachedError !== snapshot.attachedError))) return;
    }
    if (!resume) {
      const room = budget(cfg.limits, cfg.provider) - (systemTokens || 0) - historyTokens - extra - 200;
      input.console = fullConsole(Number.isFinite(room) ? Math.max(0, room) : 20000);
    }
    status();
    if (compose) {
      promptBox.value = '';
      clearAttachments();
    }
    sending = { instance, text: '', state: 'Thinking…', resume, prompt, chat, chats, systemTokens };
    refreshControls();
    showStream();
    let updated;
    try {
      updated = await api.ai.send(instance, input);
      if (instance !== sending.instance) { updated = null; return; }
      chats = [updated, ...chats.filter(c => c.id !== updated.id)];
      display(updated);
    } catch (e) {
      if (instance === sending.instance) {
        display(chat);
        if (compose && !promptBox.value) {
          promptBox.value = prompt;
          ({ attachedCode, attachedError } = snapshot);
        }
        guidance(errText(e), compose && promptBox.value === prompt);
      } else if (compose) {
        const key = input.providerId + '/' + sending.instance;
        const draft = drafts.get(key) || { chat: input.id, text: prompt };
        draft.error = errText(e);
        drafts.set(key, draft);
      }
    } finally { sending = null; refreshControls(); }
    if (updated && compose) await followUp(updated, prompt);
    return updated;
  }
  $('aiComposer').onsubmit = e => { e.preventDefault(); return submit(promptBox.value); };
  // The whole box is the text field: a click beside the text puts the caret in it.
  $('aiComposer').onmousedown = e => {
    if (e.target.closest('button, label, textarea') || promptBox.disabled) return;
    e.preventDefault();
    promptBox.focus();
  };
  $('aiStop').onclick = () => api.ai.stop();
  promptBox.onkeydown = e => {
    // Enter sends, Shift+Enter makes a new line.
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); submit(promptBox.value); }
  };
  let loadingSettings;
  function loadSettings() {
    if (cfg || configuring) return;
    return loadingSettings ??= api.ai.settings().then(next => {
      if (!cfg && !configuring) applyConfig(next);
    }).catch(e => status(errText(e), $('aiConfigStatus'))).finally(() => { loadingSettings = null; });
  }
  async function reload() {
    if (busy()) throw new Error('AI is busy.');
    ++revision;
    leaveChat();
    cfg = null;
    await load();
    if (!cfg && activeTab === 'settings') await loadSettings();
  }
  window.luaAI = { load, loadSettings, refreshControls, explain, reload, canFix };
})();
