'use strict';

function initAccounts() {
  // Account manager: several Microsoft and offline accounts; the active one is used by PLAY, ▶ starts one more game.
  function renderAccounts() {
    const box = $('accountList');
    box.innerHTML = '';
    if (!state.accounts.length) { box.appendChild(el('div', 'empty-accounts', 'No accounts yet. Add a Microsoft account or an offline name.')); return; }
    for (const a of state.accounts) {
      const row = el('div', 'account-row' + (a.active ? ' active' : ''));
      const av = el('div', 'avatar', a.name.slice(0, 2).toUpperCase());
      row.appendChild(av);
      const who = el('div', 'who');
      who.appendChild(el('b', null, a.name));
      const type = el('small', null, a.type === 'msa' ? 'Microsoft account' : 'Offline');
      if (a.playing.length) type.append(' · ', el('span', null, 'Already playing'));
      who.appendChild(type);
      row.appendChild(who);
      if (a.active) row.appendChild(el('span', 'tag', 'used by PLAY'));
      else {
        const use = el('button', 'ghost-btn', 'Use');
        use.type = 'button';
        use.title = 'Use this account for PLAY';
        use.setAttribute('aria-label', T(use.title) + ' · ' + a.name);
        use.onclick = async () => { state = await call(api.selectAccount, a.id); render(); renderAccounts(); $('accountsClose').focus(); };
        row.appendChild(use);
      }
      const play = el('button', 'icon-btn');
      play.type = 'button';
      play.title = a.playing.length ? 'Already playing' : 'Start a game with this account now (more games can run at once)';
      play.setAttribute('aria-label', T(play.title) + ' · ' + a.name);
      play.disabled = a.playing.length > 0 || state.busy;
      play.appendChild(icon('play'));
      play.onclick = async () => { closeAccounts(false); await startGame(a.id); };
      row.appendChild(play);
      const del = el('button', 'icon-btn');
      del.type = 'button';
      del.title = 'Remove this account from Luancher';
      del.setAttribute('aria-label', T(del.title) + ' · ' + a.name);
      del.appendChild(icon('trash'));
      del.onclick = async () => {
        $('accountsModal').hidden = true;
        try {
          if (!(await confirmBox('Remove account', `Remove ${a.name} from Luancher? You can add it again later.`, 'Remove'))) return;
          state = await call(api.removeAccount, a.id);
          render();
          renderAccounts();
        } finally { showAccounts(del.isConnected ? del : $('accountsClose')); }
      };
      row.appendChild(del);
      box.appendChild(row);
    }
  }
  let accountsDone = null, accountsOpener;
  function showAccounts(control = $('accountsClose')) {
    $('accountsModal').hidden = false;
    control.focus();
  }
  function openAccounts() {
    if (accountsDone || !$('modal').hidden) return Promise.resolve(false);
    accountsOpener = document.activeElement;
    renderAccounts();
    showAccounts();
    return new Promise(resolve => { accountsDone = resolve; });
  }
  function closeAccounts(accept) {
    $('accountsModal').hidden = true;
    accountsOpener?.focus();
    if (accountsDone) { accountsDone(Boolean(accept && state.account?.name)); accountsDone = null; }
  }
  $('accountsClose').onclick = () => closeAccounts(true);
  $('accountsModal').onclick = e => { if (e.target === $('accountsModal')) closeAccounts(false); };
  api.on('account:review', async ({ id, name }) => {
    if (!$('modal').hidden) return api.confirmMicrosoft(id, false);
    const visible = !$('accountsModal').hidden;
    $('accountsModal').hidden = true;
    try {
      const ok = await confirmBox('Microsoft account', T('Microsoft omitted the sign-in state. Continue only if this Minecraft profile is yours.') + '\n\n' + name, 'Continue');
      await api.confirmMicrosoft(id, ok);
    } finally { if (visible) showAccounts(); }
  });
  $('addMsaBtn').onclick = async () => {
    if ($('addMsaBtn').disabled) return;
    const first = !state.accounts.length, opened = accountsDone;
    $('addMsaBtn').disabled = true;
    toast('Sign in in the Microsoft window');
    try {
      state = await api.loginMicrosoft();
      toast(T('Signed in as ') + state.account.name);
      if (first && opened && opened === accountsDone) closeAccounts(true);
    } catch (err) { toast(errText(err), true); }
    finally { $('addMsaBtn').disabled = false; }
    render(true);
    renderAccounts();
  };
  $('addOfflineBtn').onclick = async () => {
    const first = !state.accounts.length;
    $('accountsModal').hidden = true;
    try {
      const name = await prompt({
        title: 'Offline name', text: 'Any name for singleplayer and offline servers. 3-16 characters: letters, digits or _.', value: '', ok: 'Add',
        validate: v => (/^[A-Za-z0-9_]{3,16}$/.test(v) ? null : 'The name must have 3-16 characters: letters, digits or _'),
      });
      if (name) { state = await call(api.setAccount, name); render(); }
      renderAccounts();
    } finally {
      if (first && state.account?.name) closeAccounts(true);
      else showAccounts($('addOfflineBtn'));
    }
  };
  $('editAccountBtn').onclick = openAccounts;
  $('accountCard').ondblclick = openAccounts;

  return { openAccounts, closeAccounts };
}
