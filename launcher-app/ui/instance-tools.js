'use strict';

(() => {
  const start = $('backupStart'), cancel = $('backupCancel');
  const progress = $('backupProgress'), status = $('backupStatus');
  let exporting;
  start.onclick = async () => {
    if (exporting) return;
    if (script.dirty) { toast('Unsaved changes', true); return; }
    exporting = current;
    $('importPack').disabled = $('importBackup').disabled = $('restoreBackup').disabled = true;
    start.hidden = true;
    cancel.hidden = status.hidden = progress.hidden = false;
    progress.removeAttribute('value');
    status.textContent = exporting.name;
    try {
      const result = await api.backup.start(exporting.id);
      if (result) {
        status.textContent = result.folder;
        toast('Backup complete');
      } else status.textContent = 'Backup cancelled';
    } catch (e) { status.textContent = errText(e); toast(errText(e), true); }
    finally {
      exporting = null;
      $('importPack').disabled = $('importBackup').disabled = $('restoreBackup').disabled = false;
      cancel.hidden = progress.hidden = true;
      start.hidden = cancel.disabled = false;
    }
  };
  cancel.onclick = async () => {
    if (!exporting) return;
    cancel.disabled = true;
    try { await api.backup.cancel(exporting.id); }
    catch (e) { cancel.disabled = false; toast(errText(e), true); }
  };
  api.on('backup:progress', event => {
    if (!exporting || event.id !== exporting.id) return;
    progress.max = event.total || 1;
    progress.value = event.done;
    const mib = bytes => (bytes / 1048576).toFixed(1);
    status.textContent = exporting.name + ' · ' + mib(event.done) + ' / ' + mib(event.total) + ' MiB';
  });

  const importBox = $('instanceImport'), choices = $('importChoices'), importBar = $('importBar');
  const importing = $('importStatus'), cancelImport = $('importCancel');
  async function importInstance(kind) {
    if (choices.hidden || exporting) return;
    importBox.open = true;
    choices.hidden = start.disabled = $('restoreBackup').disabled = true;
    importing.hidden = importBar.hidden = cancelImport.hidden = false;
    importBar.removeAttribute('value');
    importing.textContent = 'Preparing…';
    try {
      const created = await api.importInstance(kind);
      if (!created) { importing.hidden = true; return; }
      // The player can keep editing while the import runs. Only update the list.
      state.instances = (await api.getState()).instances;
      renderInstanceList();
      const row = [...$('instanceList').children].find(li => li.dataset.id === created);
      row?.scrollIntoView?.({ block: 'nearest' });
      importing.textContent = state.instances.find(i => i.id === created)?.name || created;
      toast('Instance created', false, row && { label: 'Show', run: () => row.onclick() });
    } catch (e) { importing.textContent = errText(e); toast(errText(e), true); }
    finally {
      choices.hidden = start.disabled = $('restoreBackup').disabled = cancelImport.disabled = false;
      cancelImport.hidden = importBar.hidden = true;
    }
  }
  $('importBackup').onclick = $('restoreBackup').onclick = () => importInstance('restore');
  $('importPack').onclick = () => importInstance('mrpack');
  cancelImport.onclick = async () => {
    cancelImport.disabled = true;
    try { await api.backup.cancel(null); } catch (e) { toast(errText(e), true); cancelImport.disabled = false; }
  };
  api.on('instance:progress', event => {
    importBar.max = event.total || 1;
    importBar.value = event.done;
    importing.textContent = Math.floor(event.done * 100 / importBar.max) + '%';
  });

  const form = $('settingsForm').elements;
  let memory, suggested, sample = 0;
  function showMemory() {
    if (!memory) return;
    const { free, total } = memory;
    const override = /(?:^|\s)(?:-Xmx|-XX:MaxHeapSize=)/i.test(form.jvmArgs.value);
    // Leave room for native allocations and other programs. A recommendation
    // is a starting point only. Save settings remains a separate user action.
    suggested = Math.floor(Math.min(4096, total / 2, free - 1024) / 512) * 512;
    $('memoryFree').textContent = fmtGb(free) + ' / ' + fmtGb(total);
    $('memorySuggestion').hidden = suggested < 1024 || override;
    $('memoryTarget').textContent = suggested >= 1024 ? fmtGb(suggested) : '';
    $('memoryApply').disabled = Number(form.memoryMb.value) === suggested;
    const warning = $('memoryWarning');
    warning.textContent = override ? 'A JVM argument overrides the memory slider.'
      : Number(form.memoryMb.value) > free - 1024 ? 'System memory may be low. Close other apps or reduce game memory.' : '';
    warning.hidden = !warning.textContent;
    $('memoryHint').hidden = false;
  }
  async function refreshMemory() {
    const version = ++sample;
    try {
      const value = await api.memory();
      if (version !== sample) return;
      memory = value;
      showMemory();
    } catch { if (version === sample) $('memoryHint').hidden = true; }
  }
  form.memoryMb.addEventListener('input', showMemory);
  form.jvmArgs.addEventListener('input', showMemory);
  $('memoryRefresh').onclick = refreshMemory;
  $('memoryApply').onclick = () => {
    if ($('memorySuggestion').hidden || !suggested) return;
    form.memoryMb.value = suggested;
    form.memoryMb.dispatchEvent(new Event('input', { bubbles: true }));
  };

  const panel = $('crashPanel'), list = $('crashList');
  let request = 0;
  async function loadCrashes() {
    const version = ++request;
    list.replaceChildren();
    if (!panel.open || !current) return;
    const id = current.id;
    list.textContent = 'Preparing…';
    try {
      const reports = await api.crashes.list(id);
      if (version !== request || id !== current.id) return;
      list.textContent = reports.length ? '' : 'No crash reports for this instance.';
      for (const { name, hint } of reports) {
        const row = el('div', 'crash-item'), info = el('div');
        info.append(el('b', '', name), el('span', '', hint));
        const show = el('button', 'ghost-btn small', 'Show file');
        const explain = el('button', 'ghost-btn small', 'Explain');
        explain.onclick = async () => {
          if (current.id !== id) return;
          try {
            const excerpt = await api.crashes.excerpt(id, name);
            if (current.id === id && version === request) await window.luaAI.explain(excerpt);
          } catch (e) { toast(errText(e), true); }
        };
        show.onclick = async () => {
          if (current.id !== id) return;
          try { await api.crashes.show(id, name); }
          catch (e) { toast(errText(e), true); await loadCrashes(); }
        };
        row.append(info, explain, show);
        list.append(row);
      }
    } catch (e) {
      if (version === request && id === current.id) list.textContent = errText(e);
    }
  }
  panel.ontoggle = loadCrashes;

  window.instanceTools = { refreshMemory, loadCrashes };
})();
