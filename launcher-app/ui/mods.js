'use strict';

function initMods() {
  let modSub = 'browse', modRequest = 0, updateInstance = '';
  let modUpdates = new Map();
  $('modUpdates').onclick = async () => {
    const id = current.id;
    $('modUpdates').disabled = true;
    try {
      const changes = await api.mods.updates(id);
      if (id !== current.id) return;
      updateInstance = id;
      modUpdates = new Map(changes.map(m => [m.id, m.version]));
      if (!changes.length) toast('Up to date');
      await loadInstalledMods();
    } catch (e) { toast(errText(e), true); }
    finally { $('modUpdates').disabled = false; }
  };
  const modState = { offset: 0, total: 0, loaded: false, instance: null, installedIds: new Set(), busy: new Set() };

  document.querySelectorAll('.subtab').forEach(b => {
    b.onclick = () => {
      modSub = b.dataset.sub;
      document.querySelectorAll('.subtab').forEach(x => {
        x.classList.toggle('active', x === b);
        x.setAttribute('aria-pressed', String(x === b));
      });
      $('modBrowse').hidden = modSub !== 'browse';
      $('modMore').hidden = modSub !== 'browse' || !modState.loaded || modState.offset >= modState.total;
      $('modInstalled').hidden = modSub !== 'installed';
      $('modSearchWrap').hidden = modSub !== 'browse';
      $('installedFilterWrap').hidden = modSub !== 'installed';
      $('installedEmpty').hidden = true;
      if (modSub === 'installed') { clearTimeout(searchTimer); modRequest++; }
      $('modSort').hidden = modSub !== 'browse';
      $('modUpdates').hidden = modSub !== 'installed' || current.loader !== 'fabric';
      if (modSub === 'installed') loadInstalledMods();
      else if (!modState.loaded || modState.instance !== current.id) searchMods(true);
    };
  });
  let searchTimer = null;
  $('modSearch').oninput = () => { modRequest++; modState.loaded = false; $('modMore').hidden = true; clearTimeout(searchTimer); searchTimer = setTimeout(() => searchMods(true), 350); };
  $('modSort').onchange = () => searchMods(true);
  $('modMore').onclick = () => searchMods(false);

  function modNotice(text) { const n = $('modNotice'); n.hidden = !text; n.textContent = text || ''; }

  async function loadInstalledMods() {
    const id = current.id, box = $('modInstalled');
    if (box.instance !== id) {
      box.instance = id;
      box.replaceChildren();
      $('installedFilter').value = '';
      $('installedEmpty').hidden = true;
      modState.installedIds = new Set();
    }
    const request = box.request = (box.request || 0) + 1;
    let mods;
    try { mods = await api.mods.list(id); }
    catch (e) { if (id === current.id && box.request === request) toast(errText(e), true); return; }
    if (id !== current.id || box.request !== request) return;
    $('modUpdates').hidden = modSub !== 'installed' || current.loader !== 'fabric' || !mods.some(m => m.projectId && !m.builtIn);
    if (id !== modState.instance) { modHits = []; modState.loaded = false; }
    if (modSub === 'installed') modNotice(current.loader === 'fabric' ? '' : 'This is a Vanilla instance. Mods need a Fabric instance.');
    $('ovMods').textContent = mods.length;
    $('modCount').textContent = mods.length;
    modState.installedIds = new Set(mods.filter(m => m.projectId).map(m => m.projectId));
    if (modState.loaded && activeTab === 'mods' && modSub === 'browse') renderModHits();
    if (activeTab === 'overview' || modSub !== 'installed') return;
    const listKey = JSON.stringify([id, current.loader, mods, updateInstance, [...modUpdates], [...modState.busy]]);
    const search = $('installedFilter');
    if (mods.length && box.childElementCount === mods.length && box.listKey === listKey) {
      if (search.value) filterInstalled();
      return;
    }
    box.listKey = listKey;
    // Fill the first screen promptly. Rebuild a scrolled list in the same frame
    // so an update near the bottom doesn't jump back to the top.
    const restore = box.contains(document.activeElement) && document.activeElement.modFile;
    const top = box.scrollTop, batch = top || restore ? mods.length : 40;
    $('installedEmpty').hidden = true;
    box.replaceChildren();
    if (!mods.length && current.loader === 'fabric') box.appendChild(el('div', 'empty-state', 'No mods yet. Fabric API and the Lua mod are added when you press Play.'));
    let offset = 0;
    function appendRows() {
      if (request !== box.request || id !== current.id || modSub !== 'installed') return;
      const end = Math.min(offset + batch, mods.length);
      while (offset < end) appendMod(mods[offset++]);
      if (offset < mods.length) requestAnimationFrame(appendRows);
      else if (search.value) filterInstalled();
    }
    appendRows();
    if (top) box.scrollTop = top;
    function appendMod(m) {
      const row = el('div', 'mod-row' + (m.enabled ? '' : ' off'));
      row.filterText = (m.title + ' ' + m.file + ' ' + (m.version || '')).toLowerCase();
      if (search.value) row.hidden = !row.filterText.includes(search.value.trim().toLowerCase());
      const ic = el('div', 'mod-icon');
      if (m.icon) { const img = el('img'); img.loading = 'lazy'; img.src = m.icon; img.alt = ''; ic.appendChild(img); } else ic.appendChild(icon('box'));
      const meta = el('div', 'meta');
      const t = el('div', 'mod-title');
      const title = el('span', null, m.title);
      title.dataset.verbatim = '';
      t.append(title);
      if (m.builtIn) t.appendChild(el('small', null, 'added by Luancher'));
      else if (m.dependency) t.appendChild(el('small', null, 'dependency'));
      meta.append(t, el('div', null, m.file + (m.version ? '  ·  ' + m.version : '')));
      row.append(ic, meta);
      if (!m.builtIn) {
        if (id === updateInstance && modUpdates.has(m.projectId)) {
          const update = el('button', 'primary-btn small');
          update.append(el('span', '', 'Update'), el('span', '', modUpdates.get(m.projectId)));
          update.disabled = modState.busy.has(m.projectId);
          update.onclick = () => { box.listKey = null; update.disabled = true; installMod({ id: m.projectId, title: m.title }); };
          row.append(update);
        }
        const sw = el('label', 'switch');
        const cb = el('input'); cb.type = 'checkbox'; cb.checked = m.enabled;
        cb.modFile = m.file;
        cb.onclick = event => { if (cb.hasAttribute('aria-disabled')) event.preventDefault(); };
        cb.onchange = async () => {
          cb.setAttribute('aria-disabled', 'true');
          try { await api.mods.toggle(id, m.file, cb.checked); await loadInstalledMods(); }
          catch (err) { toast(errText(err), true); cb.checked = m.enabled; }
          finally { cb.removeAttribute('aria-disabled'); }
        };
        sw.append(cb, el('span'));
        sw.title = m.enabled ? 'Enabled' : 'Disabled';
        cb.dataset.verbatim = '';
        cb.setAttribute('aria-label', m.title);
        const del = el('button', 'icon-btn'); del.title = 'Move to Recycle Bin'; del.appendChild(icon('trash'));
        del.setAttribute('aria-label', T(del.title) + ' · ' + m.title);
        del.onclick = async () => {
          if (!(await confirmBox('Remove mod', `Move ${m.title} to the Recycle Bin?`, 'Remove'))) return;
          try { await api.mods.remove(id, m.file); await loadInstalledMods(); renderModHits(); } catch (err) { toast(errText(err), true); }
        };
        row.append(sw, del);
      }
      box.appendChild(row);
      if (restore === m.file && !row.hidden) row.querySelector('input')?.focus({ preventScroll: true });
    }
  }

  function filterInstalled() {
    const query = $('installedFilter').value.trim().toLowerCase();
    let count = 0;
    for (const row of $('modInstalled').querySelectorAll('.mod-row')) {
      const hide = !row.filterText.includes(query);
      if (row.hidden !== hide) row.hidden = hide;
      if (!hide) count++;
    }
    $('installedEmpty').hidden = !query || count > 0 || modSub !== 'installed';
  }
  $('installedFilter').oninput = filterInstalled;

  let modHits = [];
  async function searchMods(reset) {
    clearTimeout(searchTimer);
    const id = current.id, serial = ++modRequest;
    $('modMore').hidden = true;
    if (reset) { modState.loaded = false; modState.offset = modState.total = 0; modHits = []; }
    if (current.loader !== 'fabric') {
      modNotice('This is a Vanilla instance. Mods need a Fabric instance.');
      $('modBrowse').innerHTML = '';
      $('modMore').hidden = true;
      return;
    }
    modNotice('');
    modState.instance = current.id;
    const q = $('modSearch').value.trim();
    const box = $('modBrowse');
    if (reset) { box.innerHTML = ''; box.appendChild(el('div', 'empty-state', 'Searching Modrinth…')); }
    try {
      const res = await api.mods.search(current.id, q, modState.offset, $('modSort').value);
      if (id !== current.id || serial !== modRequest) return;
      modState.total = res.hits.length ? res.total : modState.offset;
      modState.offset += res.hits.length;
      modState.loaded = true;
      modHits = modHits.concat(res.hits);
      renderModHits();
    } catch (err) {
      if (id !== current.id || serial !== modRequest) return;
      if (reset) {
        const retry = el('button', 'ghost-btn', 'Try again');
        retry.type = 'button';
        retry.onclick = () => { if (id === current.id && serial === modRequest) return searchMods(true); };
        box.replaceChildren(retry);
      } else renderModHits();
      modNotice(T('Could not reach Modrinth: ') + T(errText(err)));
    }
  }

  function renderModHits() {
    if (!modState.loaded || modState.instance !== current.id) return;
    const box = $('modBrowse');
    box.innerHTML = '';
    if (!modHits.length && modState.loaded) box.appendChild(el('div', 'empty-state', `No mods found for Minecraft ${current.mcVersion}.`));
    for (const h of modHits) {
      const card = el('div', 'mod-card');
      const ic = el('div', 'mod-icon');
      if (h.icon) { const img = el('img'); img.src = h.icon; img.alt = ''; img.loading = 'lazy'; ic.appendChild(img); } else ic.appendChild(icon('box'));
      const body = el('div', 'mod-body');
      const title = el('div', 'mod-title', h.title);
      const author = el('small');
      const name = el('span', null, h.author);
      name.dataset.verbatim = '';
      author.append(el('span', null, 'Mod author'), ' · ', name);
      title.appendChild(author);
      body.append(title, el('div', 'mod-desc', h.description));
      const foot = el('div', 'mod-foot');
      const dl = el('span', 'stat'); dl.append(icon('download'), document.createTextNode(fmtNum(h.downloads)));
      foot.appendChild(dl);
      for (const c of h.categories.slice(0, 2)) foot.appendChild(el('span', 'tag', c));
      if (h.id === 'P7dR8mSH' || modState.installedIds.has(h.id)) {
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
      const id = current.id;
      const titles = await api.mods.install(id, h.id);
      if (updateInstance === id) modUpdates.delete(h.id);
      toast(titles.length > 1 ? `Installed ${titles[0]} and ${titles.length - 1} dependencies` : `Installed ${h.title}`);
    } catch (err) { toast(errText(err), true); }
    modState.busy.delete(h.id);
    await loadInstalledMods();
    renderModHits();
  }

  function refreshBrowse() {
    if (modSub === 'browse' && (!modState.loaded || modState.instance !== current.id)) searchMods(true);
  }
  const modFilter = () => $(modSub === 'browse' ? 'modSearch' : 'installedFilter');
  return { loadInstalledMods, refreshBrowse, modFilter };
}
