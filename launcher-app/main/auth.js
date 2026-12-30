'use strict';
// Microsoft account login for online play: Microsoft OAuth (in a login window) -> Xbox Live -> XSTS -> Minecraft services.
// The refresh token is kept encrypted with Electron's safeStorage (Windows DPAPI), never in plain text.
const { BrowserWindow, safeStorage, session } = require('electron');

// The public client id the official launcher family uses for desktop logins (no secret, redirect to the desktop page).
const CLIENT_ID = '00000000402b5328';
const REDIRECT = 'https://login.live.com/oauth20_desktop.srf';
const SCOPE = 'service::user.auth.xboxlive.com::MBI_SSL';

async function request(url, options) {
  try { return await fetch(url, { ...options, signal: AbortSignal.timeout(20000), redirect: 'error' }); }
  catch { throw new Error('Connection failed. Check your internet connection and retry.'); }
}

const USER_AGENT = 'Luancher/0.6.0';
const invalidLogin = 'Invalid login response. Try signing in again.';

function required(value) {
  if (typeof value !== 'string' || !value.trim()) throw new Error(invalidLogin);
  return value;
}

async function post(url, body, form) {
  const res = await request(url, {
    method: 'POST',
    headers: {
      'User-Agent': USER_AGENT,
      Accept: 'application/json',
      'Content-Type': form ? 'application/x-www-form-urlencoded' : 'application/json',
    },
    body: form ? new URLSearchParams(body).toString() : JSON.stringify(body),
  });
  const json = await res.json().catch(() => null);
  if (!res.ok) {
    const err = new Error(explain(url, res.status, json) || 'HTTP ' + res.status + ' · Microsoft sign-in failed. Try again.');
    err.status = res.status;
    throw err;
  }
  if (!json || typeof json !== 'object') throw new Error(invalidLogin);
  return json;
}

function explain(url, status, json) {
  if (json && json.XErr) {
    const x = String(Number(json.XErr));
    if (x === '2148916233') return 'This Microsoft account has no Xbox profile yet. Sign in once at xbox.com, then try again.';
    if (x === '2148916235') return 'Xbox Live is unavailable in your region. Check your account region on xbox.com.';
    if (x === '2148916236' || x === '2148916237') return 'This account needs adult verification on xbox.com.';
    if (x === '2148916238') return 'Ask an adult to add this account to a Microsoft family first.';
    return 'Xbox sign-in failed. Check your profile on xbox.com and try again.';
  }
  if (status === 429) return 'Too many requests. Wait a minute and try again.';
  if (url.includes('login.live.com') && json?.error === 'invalid_grant') return 'Session expired. Sign in with Microsoft again.';

  return null;
}

/** Opens the Microsoft sign-in page and resolves with the authorization code. */
function askForCode(parent) {
  return new Promise((resolve, reject) => {
    const crypto = require('node:crypto');
    const state = crypto.randomBytes(24).toString('hex');
    const verifier = crypto.randomBytes(48).toString('base64url');
    const challenge = crypto.createHash('sha256').update(verifier).digest('base64url');
    // Use a fresh in-memory session for cookies and redirect observers.
    const ses = session.fromPartition('luancher-msa-' + crypto.randomUUID());
    const win = new BrowserWindow({
      width: 520, height: 680, parent, modal: !!parent, title: 'Sign in with Microsoft', autoHideMenuBar: true,
      backgroundColor: '#ffffff', webPreferences: { session: ses, nodeIntegration: false, contextIsolation: true, sandbox: true },
    });
    let done = false;
    let direct;
    // Some desktop responses omit state. Only the network layer can attest
    // to the source of a server redirect. A renderer navigation cannot.
    ses.webRequest?.onBeforeRedirect(details => {
      if (done || details.resourceType !== 'mainFrame' || details.webContentsId !== win.webContents.id) return;
      direct = undefined;
      try {
        const source = new URL(details.url);
        if (source.origin !== 'https://login.live.com' || !/^\/(?:oauth20_authorize|login|ppsecure\/post)\.srf$/i.test(source.pathname) ||
            ![301, 302, 303, 307, 308].includes(details.statusCode)) return;
        // A redirect from a different authorization request is not evidence
        // for this attempt, even if it came from the same Microsoft host.
        for (const [field, expected] of Object.entries({ client_id: CLIENT_ID, redirect_uri: REDIRECT, state, code_challenge: challenge })) {
          const supplied = source.searchParams.getAll(field);
          if (supplied.length && (supplied.length !== 1 || supplied[0] !== expected)) return;
        }
        direct = new URL(details.redirectURL).href;
      } catch { /* malformed redirect */ }
    });
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    const check = (url, redirected = false) => {
      if (done || typeof url !== 'string' || !url.startsWith(REDIRECT)) return false;
      const u = new URL(url);
      if (u.origin + u.pathname !== REDIRECT) return false;
      done = true;
      const codes = u.searchParams.getAll('code');
      const fragment = new URLSearchParams(u.hash.slice(1));
      const states = [...u.searchParams.getAll('state'), ...fragment.getAll('state')];
      const verifiedRedirect = redirected && direct === u.href && !fragment.has('code') && !fragment.has('error');
      const error = u.searchParams.get('error');
      win.close();
      if (error === 'access_denied') reject(new Error('Login cancelled'));
      else if (!states.length && !verifiedRedirect) reject(new Error('Microsoft did not return the sign-in state. Start sign-in again.'));
      else if (states.length && (states.length !== 1 || states[0] !== state)) reject(new Error('This Microsoft response belongs to a different sign-in. Start sign-in again.'));
      else if (error || fragment.has('error') || fragment.has('code') || codes.length !== 1 || !codes[0]) reject(new Error('Microsoft sign-in failed. Try again.'));
      else resolve({ code: codes[0], verifier, review: !states.length });
      return true;
    };
    const navigate = isRedirect => (e, url, _inPlace, mainFrame) => {
      if (mainFrame === false || e.isMainFrame === false) return;
      if (check(e.url || url?.url || url, isRedirect)) e.preventDefault();
    };
    win.webContents.on('will-redirect', navigate(true));
    win.webContents.on('will-navigate', navigate(false));
    win.webContents.on('did-navigate', (_e, url) => check(url, true));
    win.on('closed', () => {
      ses.webRequest?.onBeforeRedirect(null);
      if (!done) { done = true; reject(new Error('Login cancelled')); }
    });
    const url = 'https://login.live.com/oauth20_authorize.srf?' + new URLSearchParams({
      client_id: CLIENT_ID, response_type: 'code', scope: SCOPE, redirect_uri: REDIRECT, prompt: 'select_account', state,
      code_challenge_method: 'S256', code_challenge: challenge,
    });
    win.loadURL(url).catch(() => {
      if (done) return;
      done = true;
      win.close();
      reject(new Error('Connection failed. Check your internet connection and retry.'));
    });
  });
}

async function msaToken(params) {
  const ms = await post('https://login.live.com/oauth20_token.srf', { client_id: CLIENT_ID, redirect_uri: REDIRECT, scope: SCOPE, ...params }, true);
  required(ms.access_token);
  if (ms.refresh_token != null || params.grant_type === 'authorization_code') required(ms.refresh_token);
  return ms;
}

/** Microsoft access token -> Minecraft access token and profile. */
async function minecraftLogin(msAccess) {
  const xbl = await post('https://user.auth.xboxlive.com/user/authenticate', {
    Properties: { AuthMethod: 'RPS', SiteName: 'user.auth.xboxlive.com', RpsTicket: msAccess },
    RelyingParty: 'http://auth.xboxlive.com', TokenType: 'JWT',
  });
  const uhs = required(xbl.DisplayClaims?.xui?.[0]?.uhs);
  const xsts = await post('https://xsts.auth.xboxlive.com/xsts/authorize', {
    Properties: { SandboxId: 'RETAIL', UserTokens: [required(xbl.Token)] },
    RelyingParty: 'rp://api.minecraftservices.com/', TokenType: 'JWT',
  });
  const mc = await post('https://api.minecraftservices.com/authentication/login_with_xbox', {
    identityToken: `XBL3.0 x=${uhs};${required(xsts.Token)}`,
  });
  const res = await request('https://api.minecraftservices.com/minecraft/profile', {
    headers: { Authorization: 'Bearer ' + required(mc.access_token), 'User-Agent': USER_AGENT },
  });
  if (res.status === 404) throw new Error('No Minecraft profile found. Choose an account with Minecraft Java Edition.');
  if (!res.ok) throw new Error('HTTP ' + res.status + ' · Microsoft sign-in failed. Try again.');
  const profile = await res.json().catch(() => null);
  return {
    token: mc.access_token, expires: Date.now() + (mc.expires_in || 86400) * 1000 - 60000,
    uuid: required(profile?.id), name: required(profile?.name), xuid: xsts.DisplayClaims?.xui?.[0]?.xid,
  };
}

function seal(s) {
  if (!s || !safeStorage.isEncryptionAvailable()) throw new Error('Unable to secure the login. Check system encryption and sign in again.');
  return 'enc:' + safeStorage.encryptString(s).toString('base64');
}
const unseal = s => {
  if (!s || !s.startsWith('enc:')) return null;
  try { return safeStorage.decryptString(Buffer.from(s.slice(4), 'base64')); } catch { return null; }
};

/** Full interactive login. Returns the account object to store in the config. */
async function login(parent, confirmProfile) {
  const { code, verifier, review } = await askForCode(parent);
  const ms = await msaToken({ code, code_verifier: verifier, grant_type: 'authorization_code' });
  const mc = await minecraftLogin(ms.access_token);
  if (review && !await confirmProfile?.(mc.name)) throw new Error('Login cancelled');
  return {
    type: 'msa', name: mc.name, uuid: mc.uuid, xuid: mc.xuid || '0',
    refresh: seal(ms.refresh_token), token: seal(mc.token), expires: mc.expires,
  };
}

/** A valid Minecraft token for launching, refreshing it with the stored refresh token when needed. */
async function ensureToken(account, onRefresh) {
  if (!account || account.type !== 'msa') return null;
  const token = unseal(account.token);
  if (token && account.expires > Date.now()) return { account, token };
  const refresh = unseal(account.refresh);
  if (!refresh) throw new Error('Session expired. Sign in with Microsoft again.');
  const ms = await msaToken({ refresh_token: refresh, grant_type: 'refresh_token' });
  // Persist rotation before contacting Xbox. A later outage must not lose the new token.
  if (ms.refresh_token && onRefresh) onRefresh(seal(ms.refresh_token));
  const mc = await minecraftLogin(ms.access_token);
  if (mc.uuid !== account.uuid) throw new Error('Profile changed. Sign in with Microsoft again.');
  const updated = { ...account, name: mc.name, uuid: mc.uuid, xuid: mc.xuid || account.xuid || '0',
    refresh: seal(ms.refresh_token || refresh), token: seal(mc.token), expires: mc.expires };
  return { account: updated, token: mc.token };
}

module.exports = { login, ensureToken };
