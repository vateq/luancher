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
    if (!data.port || !data.token || !alive(data.pid)) return null;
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
  if (pid) return readInfo(path.join(gameDir, `luancher-bridge-${pid}.json`));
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
      res.setEncoding('utf8');
      res.on('data', d => { data += d; });
      res.on('end', () => {
        if (route.startsWith('/completions')) return resolve(data);
        try {
          const json = JSON.parse(data || '{}');
          if (res.statusCode >= 400 || json.error) reject(new Error(json.error || `HTTP ${res.statusCode}`));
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

module.exports = {
  list,
  available: (gameDir, pid) => info(gameDir, pid === 'all' ? null : pid) !== null,
  status: (gameDir, pid) => request(gameDir, 'GET', '/status', null, 7000, pid === 'all' ? null : pid),
  scripts: (gameDir, pid) => request(gameDir, 'GET', '/scripts', null, 7000, pid === 'all' ? null : pid),
  logs: (gameDir, since, pid) => request(gameDir, 'GET', '/logs?since=' + (Number(since) || 0), null, 7000, pid === 'all' ? null : pid),
  evalCode: (gameDir, code, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/eval', { code: String(code) }, 7000, p)),
  // run: a new run of the script every time
  run: (gameDir, name, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/execute', { name: String(name) }, 7000, p)),
  // reset: ends all running code and undoes what it changed in the game
  reset: (gameDir, pid) => each(gameDir, pid, p => request(gameDir, 'POST', '/reset', null, 7000, p)),
  // debugger: breakpoints of one script (lines), the paused state, continue / step / stop
  debugBreakpoints: (gameDir, name, lines, pid) => each(gameDir, pid,
    p => request(gameDir, 'POST', '/debug/breakpoints', { name: String(name), lines: (lines || []).map(Number) }, 4000, p)),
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
