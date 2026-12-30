'use strict';
// Client for the mod's local bridge (see Bridge.java). The game writes <instance>/luancher-bridge.json with
// {port, token, pid}; every request goes to 127.0.0.1 with the token in X-Luancher-Token.
const fs = require('fs');
const path = require('path');
const http = require('http');

const alive = pid => { if (!pid) return true; try { process.kill(pid, 0); return true; } catch { return false; } };
function readInfo(file) {
  try {
    const data = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!Number.isInteger(data.port) || data.port < 1 || data.port > 65535 ||
        typeof data.token !== 'string' || !/^[!-~]{1,512}$/.test(data.token) ||
        (data.pid != null && (!Number.isSafeInteger(data.pid) || data.pid <= 0)) || !alive(data.pid)) return null;
    return data;
  } catch { return null; }
}

/** Every running game of this instance (several games can share one instance folder). */
function list(gameDir) {
  let names = [];
  try { names = fs.readdirSync(gameDir).filter(n => /^luancher-bridge-\d+\.json$/.test(n)); } catch { /* no folder */ }
  const out = [];
  for (const n of names) {
    const file = path.join(gameDir, n);
    const b = readInfo(file);
    if (b) out.push(b);
    else {
      // a game that was killed (no shutdown hook) leaves its file behind
      try { const d = JSON.parse(fs.readFileSync(file, 'utf8')); if (d.pid && !alive(d.pid)) fs.unlinkSync(file); } catch { /* being written or gone */ }
    }
  }
  if (!out.length) { const main = readInfo(path.join(gameDir, 'luancher-bridge.json')); if (main) out.push(main); }
  return out;
}

/** The game with that pid, or the newest game of the instance. */
function info(gameDir, pid) {
  if (pid != null) {
    if (!/^[1-9]\d*$/.test(String(pid))) return null;
    const b = readInfo(path.join(gameDir, `luancher-bridge-${pid}.json`)) || readInfo(path.join(gameDir, 'luancher-bridge.json'));
    return b && String(b.pid) === String(pid) ? b : null;
  }
  return readInfo(path.join(gameDir, 'luancher-bridge.json')) || list(gameDir)[0] || null;
}

function request(gameDir, method, route, body, timeout = 7000, pid = null) {
  const b = info(gameDir, pid);
  if (!b) return Promise.reject(new Error('The game is not running (or the Lua mod is not loaded in this instance)'));
  const payload = body ? Buffer.from(JSON.stringify(body)) : null;
  return new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1', port: b.port, path: route, method, timeout,
      headers: { 'X-Luancher-Token': b.token, 'Content-Type': 'application/json', ...(payload ? { 'Content-Length': payload.length } : {}) },
    }, res => {
      let data = '';
      res.on('error', () => reject(new Error('The game closed the connection.')));
      res.setEncoding('utf8');
      res.on('data', d => { data += d; });
      res.on('end', () => {
        if (!res.complete || !data) return reject(new Error('The game sent an incomplete response.'));
        if (route.startsWith('/completions')) return resolve(data);
        try {
          const json = JSON.parse(data || '{}');
          if (res.statusCode >= 400 || json.error) reject(Object.assign(new Error(json.error || `HTTP ${res.statusCode}`), { status: res.statusCode }));
          else resolve(json);
        } catch (e) { reject(e); }
      });
    });
    req.on('timeout', () => req.destroy(new Error('The game did not answer in time')));
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

// pid (optional): which game; 'all' runs it in every game of the instance.
function each(gameDir, pid, fn) {
  if (pid !== 'all') return fn(pid || null);
  const games = list(gameDir);
  if (!games.length) return Promise.reject(new Error('The game is not running (or the Lua mod is not loaded in this instance)'));
  return Promise.all(games.map(g => fn(g.pid))).then(r => r[0]);
}

const upgrade = 'Update the Lua mod and restart the game to use this feature.';
const resume = 'Resume the paused script before profiling.';
// Old mods silently ignore the profile flag on /execute. Probe the read-only
// endpoint first. Omitting name invokes its parameter check on the bridge
// thread, even while the game thread is stopped at a breakpoint.
async function probeDiagnostics(dir, pid) {
  try {
    const data = await request(dir, 'POST', '/debug/profile', {}, 3000, pid);
    if (!Array.isArray(data?.Callbacks)) throw new Error(upgrade);
  } catch (e) {
    if (e.status === 400 && e.message === 'Expected a string in name') return;
    if (e.status === 404 || /unknown endpoint/i.test(e.message)) throw new Error(upgrade);
    throw e;
  }
}
async function checkDiagnostics(gameDir, pid, feature, read = false) {
  let state;
  try { state = await request(gameDir, 'GET', '/debug/state', null, 3000, pid); }
  catch (e) {
    if (e.status !== 404 && !/unknown endpoint/i.test(e.message)) throw e;
  }
  if (state?.features !== undefined) {
    if (!Array.isArray(state.features) || !state.features.includes(feature)) throw new Error(upgrade);
  } else if (!read) {
    await probeDiagnostics(gameDir, pid);
  }
  if (feature === 'profile') {
    if (!state) throw new Error(upgrade);
    if (state.paused) throw new Error(resume);
  }
}
async function profileRun(gameDir, name, pid) {
  if (pid === 'all') throw new Error('Choose one game to profile.');
  const game = info(gameDir, pid);
  if (!game?.pid) throw new Error(game ? upgrade : 'Start the game first');
  const p = game.pid;
  await checkDiagnostics(gameDir, p, 'profile');
  const result = await request(gameDir, 'POST', '/execute', { name, profile: true }, 7000, p);
  if (!Number.isSafeInteger(result.execution)) throw new Error(upgrade);
  return { pid: p, execution: result.execution };
}
async function profileRead(gameDir, name, pid, execution) {
  if (!Number.isSafeInteger(pid) || !Number.isSafeInteger(execution) || execution < 0) throw new Error('No such execution');
  await checkDiagnostics(gameDir, pid, 'profile', true);
  try {
    const data = await request(gameDir, 'POST', '/debug/profile', { name, execution }, 7000, pid);
    if (data.Name !== name || data.Execution !== execution || !data.Enabled || !Array.isArray(data.Callbacks)) throw new Error('No such execution');
    return data;
  } catch (e) {
    if (e.status === 404 || /unknown endpoint/i.test(e.message)) throw new Error(upgrade);
    throw e;
  }
}

module.exports = {
  list,
  available: (gameDir, pid) => info(gameDir, pid === 'all' ? null : pid) !== null,
  status: (gameDir, pid) => request(gameDir, 'GET', '/status', null, 7000, pid === 'all' ? null : pid),
  scripts: (gameDir, pid) => request(gameDir, 'GET', '/scripts', null, 7000, pid === 'all' ? null : pid),
  logs: (gameDir, since, pid) => request(gameDir, 'GET', '/logs?since=' + (Number(since) || 0), null, 7000, pid === 'all' ? null : pid),
  evalCode: (gameDir, code, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/eval', { code: String(code) }, 7000, p)),
  // run: a new run of the script every time
  run: (gameDir, name, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/execute', { name: String(name) }, 7000, p)),
  // reset: ends one script ("console" for F9 and Docs code), or all code without a name, and undoes its game changes
  reset: (gameDir, pid, name) => each(gameDir, pid, p => request(gameDir, 'POST', '/reset', name ? { name: String(name) } : null, 7000, p)),
  // debugger: breakpoints of one script (lines), the paused state, continue / step / stop
  profileRun, profileRead,
  debugBreakpoints: (gameDir, name, lines, pid) => each(gameDir, pid, async p => {
    const points = (lines || []).map(v => typeof v === 'object' && v ? { line: Number(v.line), condition: String(v.condition || '') } : Number(v));
    if (points.some(v => v.condition)) {
      p = info(gameDir, p)?.pid;
      if (!p) throw new Error('Start the game first');
      await checkDiagnostics(gameDir, p, 'conditions');
    }
    return request(gameDir, 'POST', '/debug/breakpoints', { name: String(name), lines: points }, 4000, p);
  }),
  debugState: async (gameDir, pid) => {
    const games = pid && pid !== 'all' ? [{ pid }] : list(gameDir);
    for (const g of games) {
      try {
        const st = await request(gameDir, 'GET', '/debug/state', null, 2000, g.pid);
        if (st && st.paused) return { ...st, pid: g.pid };
      } catch { /* that game is busy or gone */ }
    }
    return { paused: false };
  },
  debugCommand: (gameDir, command, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/debug/command', { command: String(command) }, 4000, p)),
};
