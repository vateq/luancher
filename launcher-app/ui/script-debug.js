'use strict';

(() => {
  const panel = $('profilePanel'), rows = $('profileRows'), hint = $('profileHint');
  const invalid = 'Use a variable, not flag, or a comparison such as count >= 5. Limit 256 characters.';
  let profile, starting;

  // Mirror BreakpointCondition.parse. Never evaluate text from this field.
  function validCondition(value) {
    if (!value) return true;
    if (value.length > 256) return false;
    const m = /^(not\s+)?[A-Za-z_]\w*(?:\s*(==|~=|>=|<=|>|<)\s*(.+))?$/.exec(value);
    if (!m || (m[1] && m[2])) return false;
    if (!m[2]) return true;
    const raw = m[3];
    if (/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/.test(raw)) return Number.isFinite(Number(raw));
    return ['==', '~='].includes(m[2]) && /^(?:true|false|nil|"[^"]*"|'[^']*')$/.test(raw);
  }

  async function edit(line) {
    if (!script.name || script.blocks || !editor.canBreak || editor.ta.disabled) return;
    const owner = script, id = current.id, revision = script.revision;
    const answer = await dialog({
      title: T('Breakpoint') + ' · ' + line, ok: 'Save',
      text: 'Leave blank for a normal breakpoint. F9 removes the breakpoint.',
      fields: [{ name: 'condition', label: 'Condition', placeholder: 'count >= 5', value: editor.conditions.get(line) || '' }],
      validate: ({ condition }) => validCondition(condition) ? null : invalid,
    });
    if (!answer || script !== owner || current.id !== id || script.revision !== revision) return;
    editor.breakpoints.add(line);
    if (answer.condition) editor.conditions.set(line, answer.condition);
    else editor.conditions.delete(line);
    editor.refresh();
    editor.onBreakpoints(editor.points(), line);
  }

  const format = new Intl.NumberFormat(undefined, { maximumFractionDigits: 6 });
  function locate(label, name) {
    const m = /^(.+):([1-9]\d*) #\d+$/.exec(label);
    if (!m) return;
    const file = m[1].replaceAll('\\', '/').replace(/^@/, '');
    // short_src can be truncated. Never guess a file from a suffix alone.
    if (file !== name && !scriptFiles.some(f => f.name === file)) return;
    return { file, line: Number(m[2]) };
  }
  async function jump(ref, location) {
    if (profile !== ref || current.id !== ref.id) return;
    const { file, line } = location;
    if (script.name !== file) await openScript(file);
    if (current.id !== ref.id || script.name !== file || script.blocks) return;
    if (line <= editor.lineCount) editor.gotoLine(line);
  }
  function show(ref, data) {
    rows.replaceChildren();
    const status = { RUNNING: 'Running', FINISHED: 'Done', CLEARED: 'Stopped', ERROR: 'Errors' }[data.Status];
    $('profileStats').replaceChildren(ref.name + ' #' + ref.execution + ' · ', el('span', '', status || data.Status),
      ' · Lua ' + format.format(data.MemoryKiB) + ' KiB');
    for (const sample of data.Callbacks) {
      const row = el('tr'), cell = el('td'), label = String(sample.Callback);
      const source = locate(label, ref.name);
      if (source) {
        const button = el('button', '', label);
        button.type = 'button';
        button.onclick = () => jump(ref, source).catch(e => toast(errText(e), true));
        row.onclick = e => { if (e.target !== button) button.click(); };
        cell.append(button);
      } else cell.textContent = label;
      row.append(cell);
      for (const key of ['Resumes', 'TotalMs', 'MeanMs', 'MaxMs']) row.append(el('td', '', format.format(sample[key])));
      rows.append(row);
    }
    hint.textContent = rows.childElementCount ? '' : 'No callbacks recorded. Refresh after a callback runs.';
  }
  async function refresh(checkFiles = false) {
    const ref = profile;
    if (!ref || ref.id !== current.id || ref.loading) return;
    $('profileRefresh').disabled = ref.loading = true;
    try {
      if (checkFiles) {
        await loadScripts();
        if (profile !== ref || current.id !== ref.id) return;
      }
      const result = await api.bridge.profileRead(ref.id, ref.name, ref.pid, ref.execution);
      if (ref === profile && current.id === ref.id) show(ref, result);
    } catch (e) {
      if (ref === profile && current.id === ref.id) hint.textContent = errText(e);
    } finally {
      ref.loading = false;
      if (ref === profile) $('profileRefresh').disabled = false;
    }
  }
  async function run(id, owner, pid) {
    const request = starting = { id, name: owner.name };
    let result;
    try { result = await api.bridge.profileRun(id, owner.name, pid); }
    finally {
      if (starting === request) starting = null;
    }
    if (request.removed || script !== owner || current.id !== id) return;
    profile = { id, name: owner.name, pid: result.pid, execution: result.execution };
    panel.hidden = false;
    rows.replaceChildren();
    $('profileStats').textContent = owner.name + ' #' + result.execution;
    hint.textContent = '';
    await refresh();
  }
  function close() {
    profile = null;
    panel.hidden = true;
    rows.replaceChildren();
  }
  function refreshOwner() {
    if (profile && (profile.id !== current?.id || !script.name || script.blocks)) close();
  }
  function filesChanged(id, files) {
    if (starting?.id === id && !files.some(f => f.name === starting.name)) starting.removed = true;
    if (profile?.id === id && !files.some(f => f.name === profile.name)) {
      close();
      toast('Profile closed because the script was moved or deleted.', true);
    }
  }
  $('conditionBtn').onclick = () => edit(editor.value.slice(0, $('codeArea').selectionStart).split('\n').length);
  $('profileBtn').onclick = runWithProfile;
  $('profileRefresh').onclick = () => refresh(true);
  $('profileClose').onclick = () => { close(); $('codeArea').focus(); };
  window.scriptDebug = { edit, run, refreshOwner, filesChanged, validCondition };
})();
