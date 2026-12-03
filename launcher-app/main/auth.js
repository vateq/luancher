'use strict';
// Microsoft account login for online play: Microsoft OAuth (in a login window) -> Xbox Live -> XSTS -> Minecraft services.
// The refresh token is kept encrypted with Electron's safeStorage (Windows DPAPI), never in plain text.
const { BrowserWindow, safeStorage, session } = require('electron');

// The public client id the official launcher family uses for desktop logins (no secret, redirect to the desktop page).
const CLIENT_ID = '00000000402b5328';
const REDIRECT = 'https://login.live.com/oauth20_desktop.srf';
const SCOPE = 'service::user.auth.xboxlive.com::MBI_SSL';

const USER_AGENT = 'Luancher/0.5.1';

async function post(url, body, form) {
  const res = await fetch(url, {
    method: 'POST',
    headers: {
      'User-Agent': USER_AGENT,
      Accept: 'application/json',
      'Content-Type': form ? 'application/x-www-form-urlencoded' : 'application/json',
    },
    body: form ? new URLSearchParams(body).toString() : JSON.stringify(body),
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : {}; } catch { /* not json */ }
  if (!res.ok) {
    const err = new Error(explain(url, res.status, json) || `Login failed (${res.status}) at ${new URL(url).host}`);
    err.status = res.status;
    throw err;
  }
  return json;
}

function explain(url, status, json) {
  if (json && json.XErr) {
    const x = String(json.XErr);
    if (x === '2148916233') return 'This Microsoft account has no Xbox profile yet. Sign in once at xbox.com, then try again.';
    if (x === '2148916235') return 'Xbox Live is not available in your country.';
    if (x === '2148916236' || x === '2148916237') return 'This account needs adult verification on xbox.com.';
    if (x === '2148916238') return 'This is a child account: an adult must add it to a Microsoft family first.';
    return 'Xbox Live refused the login (error ' + x + ').';
  }
  if (url.includes('login.live.com') && json && json.error) return 'Microsoft login: ' + (json.error_description || json.error);
  if (url.includes('minecraftservices') && status === 429) return 'Too many logins, try again in a minute.';
  return null;
}

/** Opens the Microsoft sign-in page and resolves with the authorization code. */
function askForCode(parent) {
  return new Promise((resolve, reject) => {
    const ses = session.fromPartition('luancher-msa-login'); // in memory: nothing stays signed in after the window
    const win = new BrowserWindow({
      width: 520, height: 680, parent, modal: !!parent, title: 'Sign in with Microsoft', autoHideMenuBar: true,
      backgroundColor: '#ffffff', webPreferences: { session: ses, nodeIntegration: false, contextIsolation: true, sandbox: true },
    });
    let done = false;
    const check = url => {
      if (done || !url.startsWith(REDIRECT)) return false;
      done = true;
      const u = new URL(url);
      const code = u.searchParams.get('code');
      const error = u.searchParams.get('error');
      win.close();
      if (code) resolve(code);
      else reject(new Error(error === 'access_denied' ? 'Login cancelled' : 'Microsoft login: ' + (u.searchParams.get('error_description') || error || 'no code')));
      return true;
    };
    win.webContents.on('will-redirect', (e, url) => { if (check(url)) e.preventDefault(); });
    win.webContents.on('will-navigate', (e, url) => { if (check(url)) e.preventDefault(); });
    win.webContents.on('did-navigate', (_e, url) => check(url));
    win.on('closed', () => { if (!done) { done = true; reject(new Error('Login cancelled')); } });
    const url = 'https://login.live.com/oauth20_authorize.srf?' + new URLSearchParams({
      client_id: CLIENT_ID, response_type: 'code', scope: SCOPE, redirect_uri: REDIRECT, prompt: 'select_account',
    });
    win.loadURL(url);
  });
}

async function msaToken(params) {
  return post('https://login.live.com/oauth20_token.srf', { client_id: CLIENT_ID, redirect_uri: REDIRECT, scope: SCOPE, ...params }, true);
}

/** Microsoft access token -> Minecraft access token and profile. */
async function minecraftLogin(msAccess) {
  const xbl = await post('https://user.auth.xboxlive.com/user/authenticate', {
    Properties: { AuthMethod: 'RPS', SiteName: 'user.auth.xboxlive.com', RpsTicket: msAccess },
    RelyingParty: 'http://auth.xboxlive.com', TokenType: 'JWT',
  });
  const uhs = xbl.DisplayClaims.xui[0].uhs;
  const xsts = await post('https://xsts.auth.xboxlive.com/xsts/authorize', {
    Properties: { SandboxId: 'RETAIL', UserTokens: [xbl.Token] },
    RelyingParty: 'rp://api.minecraftservices.com/', TokenType: 'JWT',
  });
  const mc = await post('https://api.minecraftservices.com/authentication/login_with_xbox', {
    identityToken: `XBL3.0 x=${uhs};${xsts.Token}`,
  });
  const res = await fetch('https://api.minecraftservices.com/minecraft/profile', {
    headers: { Authorization: 'Bearer ' + mc.access_token, 'User-Agent': USER_AGENT },
  });
  if (res.status === 404) throw new Error('This Microsoft account does not own Minecraft Java Edition.');
  if (!res.ok) throw new Error('Could not read the Minecraft profile (' + res.status + ')');
  const profile = await res.json();
  return { token: mc.access_token, expires: Date.now() + (mc.expires_in || 86400) * 1000 - 60000, uuid: profile.id, name: profile.name, xuid: xsts.DisplayClaims && xsts.DisplayClaims.xui && xsts.DisplayClaims.xui[0].xid };
}

const seal = s => (safeStorage.isEncryptionAvailable() ? 'enc:' + safeStorage.encryptString(s).toString('base64') : null);
const unseal = s => {
  if (!s || !s.startsWith('enc:')) return null;
  try { return safeStorage.decryptString(Buffer.from(s.slice(4), 'base64')); } catch { return null; }
};

/** Full interactive login. Returns the account object to store in the config. */
async function login(parent) {
  const code = await askForCode(parent);
  const ms = await msaToken({ code, grant_type: 'authorization_code' });
  const mc = await minecraftLogin(ms.access_token);
  return {
    type: 'msa', name: mc.name, uuid: mc.uuid, xuid: mc.xuid || '0',
    refresh: seal(ms.refresh_token), token: seal(mc.token), expires: mc.expires,
  };
}

/** A valid Minecraft token for launching, refreshing it with the stored refresh token when needed. */
async function ensureToken(account) {
  if (!account || account.type !== 'msa') return null;
  const token = unseal(account.token);
  if (token && account.expires > Date.now()) return { account, token };
  const refresh = unseal(account.refresh);
  if (!refresh) throw new Error('Sign in with Microsoft again (the saved login cannot be read).');
  const ms = await msaToken({ refresh_token: refresh, grant_type: 'refresh_token' });
  const mc = await minecraftLogin(ms.access_token);
  const updated = { ...account, name: mc.name, uuid: mc.uuid, xuid: mc.xuid || account.xuid || '0',
    refresh: seal(ms.refresh_token || refresh), token: seal(mc.token), expires: mc.expires };
  return { account: updated, token: mc.token };
}

module.exports = { login, ensureToken };
