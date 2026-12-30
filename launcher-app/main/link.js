'use strict';
// The launcher link: a tiny local server so the VS Code extension finds the launcher by itself and can ask it for the
// instances, start the game and open a script. Like the game's bridge it listens on 127.0.0.1 only, on a random port,
// with a random token, both written to <Luancher data>/launcher-link.json while the launcher runs.
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

let server = null;
let file = null;

/** start(root, handlers): handlers = { status(), play(id), focus(), open(id, name) } (may be async) */
function start(root, handlers) {
  const token = crypto.randomBytes(24).toString('hex');
  file = path.join(root, 'launcher-link.json');
  server = http.createServer((req, res) => {
    const reply = (code, obj) => {
      const body = Buffer.from(JSON.stringify(obj));
      res.writeHead(code, { 'Content-Type': 'application/json', 'Content-Length': body.length });
      res.end(body);
    };
    if (req.headers['x-luancher-token'] !== token) return reply(403, { error: 'bad token' });
    req.on('error', () => {});
    let data = '';
    req.setEncoding('utf8');
    req.on('data', d => { data += d; if (data.length > 65536) req.destroy(); });
    req.on('end', async () => {
      let json = {};
      try { json = data ? JSON.parse(data) : {}; } catch { return reply(400, { error: 'bad json' }); }
      try {
        const route = req.method + ' ' + req.url.split('?')[0];
        if (route === 'GET /status') return reply(200, await handlers.status());
        if (route === 'POST /play') {
          // A first install can take minutes. The authenticated request has
          // been fully received, so only lift the idle timeout for its reply.
          res.setTimeout(0);
          return reply(200, { ok: true, runId: await handlers.play(json.id ? String(json.id) : null) });
        }
        if (route === 'POST /focus') { await handlers.focus(); return reply(200, { ok: true }); }
        if (route === 'POST /open') { await handlers.open(String(json.id || ''), String(json.name || '')); return reply(200, { ok: true }); }
        return reply(404, { error: 'unknown endpoint ' + route });
      } catch (e) {
        return reply(500, { error: e.message || String(e) });
      }
    });
  });
  server.requestTimeout = 15000;
  server.headersTimeout = 10000;
  server.setTimeout(30000);
  server.listen(0, '127.0.0.1', () => {
    try {
      fs.mkdirSync(root, { recursive: true });
      fs.writeFileSync(file, JSON.stringify({ port: server.address().port, token, pid: process.pid }), { mode: 0o600 });
    } catch { /* read-only data folder: VS Code simply does not find the launcher */ }
  });
  server.on('error', () => {});
}

function stop() {
  try { if (file) { const cur = JSON.parse(fs.readFileSync(file, 'utf8')); if (cur.pid === process.pid) fs.unlinkSync(file); } } catch { /* gone */ }
  if (server) server.close();
  server = null;
}

module.exports = { start, stop };
