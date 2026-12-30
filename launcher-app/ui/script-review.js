'use strict';

// Plain-text unified diff. Trim matching edges before the bounded LCS table.
// Large replacements fall back to one complete delete/insert block.
function scriptDiff(before, after) {
  const split = text => text.match(/[^\n]*\n|[^\n]+$/g) || [];
  const a = split(before), b = split(after);
  let start = 0, endA = a.length, endB = b.length;
  while (start < endA && start < endB && a[start] === b[start]) start++;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) { endA--; endB--; }
  const height = endA - start, width = endB - start, stride = width + 1;
  let matrix;
  if (height && width && (height + 1) * stride <= 1500000) {
    matrix = new Uint32Array((height + 1) * stride);
    for (let i = height - 1; i >= 0; i--) {
      for (let j = width - 1; j >= 0; j--) {
        const k = i * stride + j;
        matrix[k] = a[start + i] === b[start + j] ? matrix[k + stride + 1] + 1
          : Math.max(matrix[k + stride], matrix[k + 1]);
      }
    }
  }
  const groups = [];
  let added = 0, removed = 0;
  const line = (sign, n, raw) => {
    const text = raw.endsWith('\n') ? raw.replace(/\r\n$/, ' ␍\n') : raw + ' ∎\n';
    const value = sign + ' ' + String(n + 1).padStart(4) + '  ' + text;
    if (groups.at(-1)?.sign === sign) groups.at(-1).text += value;
    else groups.push({ sign, text: value });
  };
  if (start > 3) groups.push({ sign: ' ', text: '     …\n' });
  for (let i = Math.max(start - 3, 0); i < start; i++) line(' ', i, a[i]);
  let i = start, j = start;
  while (i < endA || j < endB) {
    const k = (i - start) * stride + j - start;
    if (i < endA && j < endB && a[i] === b[j]) {
      line(' ', j, b[j]); i++; j++;
    } else if (i < endA && (j >= endB || !matrix || matrix[k + stride] >= matrix[k + 1])) {
      line('-', i, a[i]); removed++; i++;
    } else {
      line('+', j, b[j]); added++; j++;
    }
  }
  for (; j < Math.min(endB + 3, b.length); j++) line(' ', j, b[j]);
  if (j < b.length) groups.push({ sign: ' ', text: '     …\n' });
  return { groups, added, removed };
}

(() => {
  const changed = 'Undo unavailable. The open script changed.';
  const stale = 'The script changed on disk. Save your edits under another name and reopen the file.';
  const unsaved = 'Save your edits first, then review the changes.';
  const noChanges = 'No changes to save.';
  let undo;
  function refresh() {
    if (undo && (undo.owner !== script || script.dirty || undo.id !== current?.id)) undo = null;
    $('scriptUndoBtn').hidden = !undo;
  }
  function capture() {
    if (script.dirty || script.pending || typeof script.base !== 'string') throw new Error(unsaved);
    return { owner: script, id: current.id, name: script.name, base: script.base };
  }
  function valid(ref) {
    return current.id === ref.id && script === ref.owner && !script.dirty && !script.pending && script.base === ref.base;
  }
  async function commit(ref, next, offerUndo) {
    if (!valid(ref)) throw new Error(offerUndo ? stale : changed);
    const { owner, id, name, base } = ref;
    if (next === base) return;
    // Keep Save and Run behind the same write, even on a slow disk.
    owner.reviewing = true;
    try {
      const work = api.writeScript(id, name, next, false, base);
      owner.pending = work;
      await work;
      if (script !== owner || current.id !== id) return;
      // Typing during the following read cancels the reload, but the write is already durable.
      owner.base = next;
      if (script.dirty) return;
      await openScript(name);
    } finally { delete owner.pending; delete owner.reviewing; }
    if (current.id !== id || script.name !== name || script.base !== next || script.dirty) return;
    undo = offerUndo ? { ...capture(), previous: base } : null;
    refresh();
    const target = undo;
    toast('Saved', false, target ? { label: 'Undo', run: () => revert(target) } : null);
  }
  async function revert(target) {
    if (!target || target !== undo) return toast(changed, true);
    try { await commit(target, target.previous, false); }
    catch (e) { toast(errText(e), true); }
  }
  $('scriptUndoBtn').onclick = () => revert(undo);

  async function review(source) {
    const history = source === undefined;
    if (!history && (!script.name || script.blocks || langOf(script.name) !== 'lua')) {
      toast('Open a Lua script in Scripts first.', true, { label: 'Scripts', run: () => switchTab('scripts') });
      return;
    }
    const ref = capture();
    const entries = history ? await api.scriptHistory(ref.id, ref.name) : [];
    if (!valid(ref)) throw new Error(stale);
    if (history && !entries.length) return toast('No versions yet. Saving changes keeps the last 20 versions here.');
    const content = el('div', 'script-review');
    const head = el('div', 'review-head');
    const name = el('code', '', ref.name);
    const count = el('span', 'review-count');
    count.setAttribute('role', 'status');
    head.append(name, count);
    const diff = el('pre', 'review-diff');
    diff.tabIndex = 0;
    diff.setAttribute('aria-label', T('Review changes'));
    const select = el('select', 'select');
    if (history) {
      select.setAttribute('aria-label', T('Version history'));
      for (const [i, entry] of entries.entries()) {
        select.add(new Option('#' + (entries.length - i) + ' · ' + new Date(entry.time).toLocaleString(), entry.id));
      }
      head.append(select);
    }
    content.append(head, diff);
    if (/^autorun\//i.test(ref.name)) content.prepend(el('p', 'review-warning', 'This script runs automatically when the game starts.'));
    let next, serial = 0;
    const load = async () => {
      const request = ++serial;
      next = undefined;
      $('modalOk').disabled = true;
      diff.replaceChildren();
      count.textContent = 'Preparing…';
      try {
        const proposed = history ? await api.scriptHistory(ref.id, ref.name, select.value)
          : scriptLineEndings(ref.base, source);
        if (request !== serial || !content.isConnected) return;
        if (!valid(ref)) throw new Error(stale);
        if (proposed === ref.base) { count.textContent = noChanges; return; }
        const { groups, added, removed } = scriptDiff(ref.base, proposed);
        count.textContent = '+' + added + '   −' + removed;
        for (const { sign, text } of groups) {
          diff.append(el('span', sign === '+' ? 'review-add' : sign === '-' ? 'review-remove' : '', text));
        }
        diff.scrollTop = 0;
        next = proposed;
        $('modalOk').disabled = false;
      } catch (e) {
        if (request === serial && content.isConnected) count.textContent = errText(e);
      }
    };
    select.onchange = load;
    const accepted = dialog({ title: history ? 'Version history' : 'Review changes',
      text: history ? 'Choose a previous version. Restoring it also saves a copy of the current file.'
        : 'Review the complete replacement. Saving does not run the script.',
      content, wide: true, fields: [], ok: history ? 'Restore version' : 'Save',
      validate: () => !valid(ref) ? stale : next === undefined ? noChanges : null });
    if (content.isConnected) load();
    const ok = await accepted;
    serial++;
    if (ok && next !== undefined) await commit(ref, next, true);
  }
  $('scriptHistoryBtn').onclick = () => review().catch(e => toast(errText(e), true));
  window.scriptReview = { edit: review, refresh };
})();
