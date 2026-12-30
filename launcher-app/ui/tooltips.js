'use strict';
// Tooltips in the look of the launcher instead of the system ones. The title attribute goes away only while its
// tooltip shows, so screen readers and translations keep using it.
(() => {
  const tip = document.createElement('div');
  tip.className = 'tooltip';
  tip.setAttribute('aria-hidden', 'true');
  tip.setAttribute('data-verbatim', '');
  let owner, text, timer;
  function hide() {
    clearTimeout(timer);
    tip.remove();
    if (owner && !owner.hasAttribute('title')) owner.title = text;
    owner = null;
  }
  function show() {
    if (!owner?.isConnected) return hide();
    tip.textContent = text;
    document.body.append(tip);
    const zoom = Number(document.body.style.zoom) || 1;
    const box = owner.getBoundingClientRect(), size = tip.getBoundingClientRect();
    const below = box.bottom + 8 + size.height < innerHeight;
    const top = below ? box.bottom + 8 : box.top - size.height - 8;
    const left = Math.max(8, Math.min(box.left + (box.width - size.width) / 2, innerWidth - size.width - 8));
    tip.style.top = Math.max(8, top) / zoom + 'px';
    tip.style.left = left / zoom + 'px';
  }
  document.addEventListener('mouseover', e => {
    const next = e.target.closest?.('[title]');
    if (owner && owner.contains(e.target) && (!next || next === owner)) return;
    hide();
    if (!next?.title) return;
    owner = next;
    text = next.title;
    next.removeAttribute('title');
    timer = setTimeout(show, 450);
  });
  for (const type of ['mousedown', 'wheel', 'keydown']) document.addEventListener(type, hide, { capture: true, passive: true });
  document.addEventListener('mouseleave', hide);
  addEventListener('blur', hide);
})();
