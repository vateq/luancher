'use strict';
(() => {
  const list = $('galleryList'), image = $('galleryPreview'), hint = $('galleryHint');
  const body = $('galleryBody'), selected = $('gallerySelection');
  const worlds = $('galleryWorlds'), shots = $('galleryShots');
  let kind, item, version = 0, preview = 0, owner;
  function clear() {
    preview++;
    item = null;
    selected.hidden = image.hidden = true;
    image.removeAttribute('src');
    hint.textContent = '';
  }
  async function show(next) {
    clear();
    const serial = preview, id = owner;
    item = next;
    for (const b of list.children) b.setAttribute('aria-pressed', String(b.dataset.name === next.name));
    selected.hidden = false;
    hint.append(el('span', 'file-name', next.name));
    $('galleryShow').textContent = kind === 'saves' ? 'Open folder' : 'Show file';
    try {
      const data = await api.gallery.preview(id, kind, next);
      if (serial !== preview || id !== current.id || !data) return;
      image.classList.toggle('world', kind === 'saves');
      image.onerror = () => {
        if (serial === preview) {
          image.hidden = true;
          hint.append(el('br'), 'Preview unavailable. Open the folder to view this file.');
        }
      };
      image.alt = next.name;
      image.src = data;
      image.hidden = false;
    } catch (e) { if (serial === preview && current.id === id) hint.append(el('br'), errText(e)); }
  }
  async function refresh(visible = true) {
    const serial = ++version, id = current?.id;
    const keep = id === owner && item?.name;
    clear();
    owner = id;
    list.replaceChildren();
    const hidden = !visible || !kind || !id;
    body.hidden = $('galleryRefresh').hidden = $('galleryOpen').hidden = $('galleryCount').hidden = hidden;
    worlds.setAttribute('aria-pressed', String(kind === 'saves'));
    shots.setAttribute('aria-pressed', String(kind === 'screenshots'));
    if (hidden) return;
    $('galleryCount').textContent = '…';
    list.textContent = 'Preparing…';
    try {
      const entries = await api.gallery.list(id, kind);
      if (version !== serial || id !== current.id) return;
      $('galleryCount').textContent = entries.length;
      list.textContent = entries.length ? '' : kind === 'saves' ? 'No worlds yet. Create one in singleplayer.' : 'No screenshots yet. Press F2 in game.';
      const fragment = document.createDocumentFragment();
      for (const entry of entries) {
        const button = el('button');
        button.type = 'button';
        button.dataset.name = entry.name;
        button.append(el('span', '', entry.name), el('small', '', new Date(entry.modified).toLocaleString()));
        button.onclick = () => { if (version === serial && id === current.id) return show(entry); };
        fragment.append(button);
      }
      list.append(fragment);
      if (entries.length) await show(entries.find(e => e.name === keep) || entries[0]);
    } catch (e) {
      if (serial === version) { list.textContent = errText(e); $('galleryCount').hidden = true; }
    }
  }
  async function toggle(type) {
    kind = kind === type ? null : type;
    await refresh();
    if (kind === type && !body.hidden && owner === current.id) body.scrollIntoView?.({ block: 'nearest' });
  }
  worlds.onclick = () => toggle('saves');
  shots.onclick = () => toggle('screenshots');
  $('galleryRefresh').onclick = () => refresh();
  async function open(entry) {
    if (owner !== current.id) return;
    try { await api.gallery.open(owner, kind, entry); }
    catch (e) { toast(errText(e), true); }
  }
  $('galleryOpen').onclick = () => open(null);
  $('galleryShow').onclick = () => open(item);
  $('galleryTrash').onclick = async () => {
    const target = item, serial = preview, id = owner;
    if (!target || id !== current.id) return;
    if (!await confirmBox('Move to Recycle Bin', T('Move ' + target.name + ' to the Recycle Bin?') + '\n' + current.name, 'Move')) return;
    if (serial !== preview || current.id !== id || target !== item) return;
    try { await api.gallery.trash(id, kind, target); toast('Moved to the Recycle Bin'); }
    catch (e) { toast(errText(e), true); }
    if (serial === preview && current.id === id) await refresh();
  };
  window.galleryView = { refresh };
})();
