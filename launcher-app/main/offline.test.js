'use strict';
// node --test --test-isolation=none main/offline.test.js from launcher-app. No Electron, JVM or internet.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { once } = require('node:events');
const { createAI } = require('./ai');
const client = require('./ai-client');
const net = require('./net');
const modrinth = require('./modrinth');
const bridge = require('./bridge');
const link = require('./link');
const check = require('../ui/ai-check');
const lua = require('../ui/vendor/luaparse/luaparse');
const api = require('../resources/docs/api.json');
const sha = (data, name = 'sha1') => crypto.createHash(name).update(data).digest('hex');
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
const fetchLocal = global.fetch;
const server = http.createServer((req, res) => serve(req, res));
let root, base, serve, installer;
const downloadBase = 'https://downloads.test';
const file = name => path.join(root, name);
before(async () => {
  root = await fs.mkdtemp(path.resolve('.luancher-test-'));
  process.env.LUANCHER_HOME = root;
  process.env.APPDATA = root;
  await fs.writeFile(file('LUA-API.md'), 'fallback');
  installer = require('./installer');
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  base = 'http://127.0.0.1:' + server.address().port;
  global.fetch = (url, opts) => {
    if (new URL(url).origin === downloadBase) url = base + new URL(url).pathname;
    assert.equal(new URL(url).hostname, '127.0.0.1');
    return fetchLocal(url, opts);
  };
});
after(async () => {
  link.stop();
  server.closeAllConnections();
  server.close();
  if (root && path.dirname(root) === process.cwd() && path.basename(root).startsWith('.luancher-test-')) {
    await fs.rm(root, { recursive: true, force: true });
  }
});
const key = 'mock-credential-012345';
const safeStorage = {
  isEncryptionAvailable: () => true,
  encryptString: s => Buffer.from(s).reverse(),
  decryptString: bytes => Buffer.from(bytes).reverse().toString(),
};
const create = () => createAI({ root, docsDir: root, safeStorage, clipboard: { readText: () => key } });
const cfg = { provider: 'custom' };
const setup = async ai => {
  const configure = action => ai.configure({ ...cfg, base, action, model: 'mock-model' });
  await configure('paste');
  const list = await configure('models');
  assert.deepEqual(list.models, ['mock-model']);
  const selected = await configure('model');
  assert.equal(JSON.stringify(selected).includes(key), false);
  return { providerId: selected.id, model: selected.model, prompt: 'Write Lua' };
};
const delta = text => 'data: ' + JSON.stringify({ choices: [{ delta: { content: text } }] }) + '\r\n\r\n';
const readBody = async req => { let data = ''; for await (const chunk of req) data += chunk; return JSON.parse(data); };

test('provider URLs, redirects and separated keys', async () => {
  for (const base of ['http://example.test', 'http://localhost.example.test', 'https://x:y@example.test', 'file:///a', 'https://example.test/?secret=1']) {
    assert.throws(() => client.endpoint('custom', base), /HTTPS/);
  }
  assert.equal(client.endpoint('custom', base + '/v1/chat/completions'), base + '/v1');
  assert.equal(client.endpoint('openai', base), 'https://api.openai.com/v1');
  const ai = create();
  await ai.configure({ ...cfg, base, action: 'paste' });
  for (const other of [{ provider: 'openai' }, { ...cfg, base: base + '/another' }]) {
    const changed = await ai.configure({ ...other, action: 'select' });
    assert.equal(changed.hasKey, false);
    await assert.rejects(ai.configure({ ...other, action: 'models' }), /Settings/);
  }
  let requests = 0;
  serve = (req, res) => { requests++; res.writeHead(307, { Location: base + '/other' }); res.end(); };
  await assert.rejects(ai.configure({ ...cfg, base, action: 'models' }), /Connection/);
  assert.equal(requests, 1);
});

test('local streaming server, full docs, redacted split key, usage, private attachments and durable history', async t => {
  t.after(() => fs.rm(file('LUANCHER-FULL.md'), { force: true }));
  const bodies = [];
  serve = async (req, res) => {
    assert.equal(req.headers.authorization, 'Bearer ' + key);
    if (req.url === '/v1/models') return res.end(JSON.stringify({ data: [{ id: key }, { id: 'mock-model', context_length: 65536, max_input_tokens: 64000 }] }));
    assert.equal(req.url, '/v1/chat/completions');
    bodies.push(await readBody(req));
    const reply = Buffer.from(delta('ś' + key.slice(0, 7)) + delta(key.slice(7) + ' ✓') +
      'data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":8}}\n\ndata: [DONE]\n\n');
    const split = reply.indexOf('ś') + 1;
    res.write(reply.subarray(0, split));
    await wait(10);
    res.end(reply.subarray(split));
  };
  const ai = create(), input = await setup(ai);
  const docs = 'doc'.repeat(100000) + '\nServices.HttpService\nServices.ModelService.LoadAsync\nend of docs';
  await fs.writeFile(file('LUANCHER-FULL.md'), docs);
  const chunks = [];
  const chat = await ai.send('first', { ...input, script: 'local private=1', error: 'private error' }, text => chunks.push(text));
  assert.equal(chunks.join(''), 'ś[redacted] ✓');
  assert.deepEqual(chat.turns[1].usage, { input: 12, output: 8 });
  assert.equal(bodies[0].messages[0].content.endsWith(docs), true);
  assert.match(bodies[0].messages[0].content.slice(0, 6000), /Decline only when the request has nothing to do with Minecraft/);
  const system = bodies[0].messages[0].content;
  assert.match(system, /By default.*Execute.*Clear/);
  assert.match(system, /Only when explicitly requested.*scripts\/autorun.*once/);
  const rules = system.slice(0, -docs.length);
  assert.match(rules, /may use Services\.HttpService as documented/);
  assert.doesNotMatch(rules, /No HttpService|ModelService|AttachTo|LoadAsync|BodyPart/);
  assert.match(rules, /Follow the supplied documentation/);
  assert.match(bodies[0].messages[1].content, /private error/);
  const first = await create().history('first');
  assert.equal(first.chats.length, 1);
  assert.deepEqual(first.cfg.limits, { input: 64000, context: 65536 });
  assert.ok(first.systemTokens > 90000);
  await assert.rejects(ai.rename('first', chat.id, 'different', 'ignored'));
  assert.equal(await ai.rename('first', chat.id, first.cfg.id, '  My chat  '), 'My chat');
  assert.equal((await create().history('first')).chats[0].title, 'My chat');
  assert.equal((await ai.history('second')).chats.length, 0);
  await fs.unlink(file('LUANCHER-FULL.md'));
  await ai.send('first', { ...input, id: chat.id }, () => {});
  assert.equal(bodies[1].messages[0].content.endsWith('fallback'), true);
  assert.equal(JSON.stringify(bodies[1]).includes('private'), false);
  assert.equal(JSON.stringify(bodies[1]).includes('My chat'), false);
  for (const name of await fs.readdir(file('ai'))) {
    const data = await fs.readFile(file('ai/' + name), 'utf8');
    assert.equal(data.includes(key) || data.includes('private'), false);
  }
  await ai.remove('first', chat.id);
  assert.equal((await ai.history('first')).chats.length, 0);
});

test('Anthropic headers, docs cache and SSE token counters via loopback', async t => {
  t.mock.method(global, 'fetch', (url, opts) => {
    assert.equal(new URL(url).origin, 'https://api.anthropic.com');
    return fetchLocal(base + new URL(url).pathname, opts);
  });
  const ai = create();
  serve = async (req, res) => {
    assert.equal(req.headers['x-api-key'], key);
    assert.equal(req.headers['anthropic-version'], '2023-06-01');
    if (req.url === '/v1/models') return res.end('{"data":[{"id":"test"}]}');
    assert.equal(req.url, '/v1/messages');
    const body = await readBody(req);
    assert.equal(body.system[1].text, 'fallback');
    assert.equal(body.system[1].cache_control.type, 'ephemeral');
    res.end('data: {"message":{"usage":{"input_tokens":10,"cache_read_input_tokens":9}}}\n\n' +
      'data: {"delta":{"text":"Lua"}}\n\ndata: {"usage":{"output_tokens":4}}\n\ndata: {"type":"message_stop"}\n\n');
  };
  for (const action of ['paste', 'models', 'model']) await ai.configure({ provider: 'anthropic', action, model: 'test' });
  const { id } = await ai.settings();
  const result = await ai.send('first', { providerId: id, model: 'test', prompt: 'Lua' }, () => {});
  assert.deepEqual(result.turns[1].usage, { input: 10, cached: 9, output: 4 });
});

test('provider errors are sanitized, Stop cancels a streaming response', async () => {
  const ai = create();
  serve = (_, res) => res.end('{"data":[{"id":"mock-model"}]}');
  const input = await setup(ai);
  for (const [status, message] of [[401, /API key/], [429, /Too many requests/], [400, /Context too long/], [500, /interrupted/]]) {
    serve = (_, res) => { res.writeHead(status); res.end(key + (status === 400 ? ' context_length_exceeded' : '')); };
    await assert.rejects(ai.send('first', input, () => {}), e => !e.message.includes(key) && message.test(e.message));
  }
  serve = (_, res) => res.write(delta('partial'));
  const stopped = await ai.send('first', input, () => ai.stop());
  assert.equal(stopped.turns[1].interrupted, 'Stopped');
});

test('Lua validation handles aliases, syntax errors, strings and comments', () => {
  const validate = source => check(lua, api, source);
  assert.deepEqual(validate('Services.PlayerService.GetPosition() -- Services.Invalid()'), []);
  assert.deepEqual(validate('print("Services.Invalid.None()")'), []);
  assert.equal(validate('local S=Services.PlayerService; S.Unknown()').length, 1);
  assert.equal(validate('Services["FakeService"].Call()').length, 1);
  assert.equal(validate('local =').length, 1);
});

test('interrupted download resumes, rejects checksum and preserves old destination', async () => {
  const dest = file('client.jar');
  const data = Buffer.alloc(64000, 'A');
  const options = { url: downloadBase, dest, sha1: sha(data), size: data.length };
  let requests = 0;
  serve = async (req, res) => {
    requests++;
    if (requests === 1) {
      res.writeHead(200, { 'Content-Length': data.length });
      res.write(data.subarray(0, 10000));
      await wait(85);
      res.destroy();
    } else {
      assert.equal(req.headers.range, 'bytes=10000-');
      res.writeHead(206, { 'Content-Range': 'bytes 10000-63999/64000' });
      res.end(data.subarray(10000));
    }
  };
  assert.equal(await net.download(options), true);
  assert.equal(await net.download(options), false);
  assert.equal(requests, 2);
  assert.deepEqual(await fs.readFile(dest), data);
  await fs.writeFile(dest + '.part', 'leftovers');
  serve = (req, res) => { res.end('new'); };
  await net.download({ url: downloadBase, dest, sha256: sha('new', 'sha256'), size: 3 });
  assert.equal(await fs.readFile(dest, 'utf8'), 'new');
  await assert.rejects(net.download({ url: downloadBase, dest, sha1: sha('bad'), size: 3 }), /Checksum/);
  assert.equal(await fs.readFile(dest, 'utf8'), 'new');
  assert.match(net.explain({ code: 'ENOSPC' }).message, /Disk full/);
});

test('pool drains ongoing writes and cancels pending work on failure', async () => {
  const seen = [];
  await assert.rejects(net.runPool([
    async () => { throw Error('failed'); }, async () => { await wait(25); seen.push(1); }, () => seen.push(2),
  ], 2), /failed/);
  assert.deepEqual(seen, [1]);
});

test('custom Java rejects missing or old installation without launching a process', async () => {
  const exe = file('java/bin/javaw.exe');
  await assert.rejects(installer.customJava(exe, 21), /javaw/);
  await fs.mkdir(path.dirname(exe), { recursive: true });
  await fs.writeFile(exe, 'dummy');
  await fs.writeFile(file('java/release'), 'JAVA_VERSION="17.0.2"');
  await assert.rejects(installer.customJava(exe, 21), /Java 21/);
  assert.equal(await installer.customJava('"' + exe + '"', 17), exe);
});

test('Modrinth handles required cycles, pinned dependencies, failed updates and disabled mods', async t => {
  const modsDir = file('mods');
  let next = 1, missing = true, fail = false;
  const version = id => {
    const n = id === 'root' ? next : 1;
    const content = id + n;
    return { id: content, version_number: String(n), project_id: id, loaders: ['fabric'], game_versions: ['26.3'],
      files: [{ filename: content + '.jar', url: 'https://cdn.modrinth.com/' + content, hashes: { sha1: sha(content) }, size: content.length }],
      dependencies: [{ dependency_type: 'required', project_id: id === 'root' ? 'child' : 'root', version_id: id === 'root' ? 'child1' : null }] };
  };
  t.mock.method(global, 'fetch', async url => {
    const u = new URL(url);
    if (u.hostname === 'cdn.modrinth.com') return new Response(u.pathname.slice(1), { status: fail ? 404 : 200 });
    if (u.pathname === '/v2/version/child1') return Response.json(missing ? { game_versions: [] } : version('child'));
    if (u.pathname.endsWith('/version')) return Response.json([version('root')]);
    return Response.json({ title: u.pathname.split('/').pop() });
  });
  const params = { projectId: 'root', modsDir, mcVersion: '26.3', trash: f => fs.unlink(f) };
  await assert.rejects(modrinth.install(params), /incompatible/);
  assert.deepEqual(await modrinth.list(modsDir), []);
  missing = false;
  assert.deepEqual(await modrinth.install(params), ['root', 'child']);
  await modrinth.setEnabled(modsDir, 'root1.jar', false);
  next = 2;
  assert.deepEqual(await modrinth.updates(params), [{ id: 'root', version: '2' }]);
  fail = true;
  await assert.rejects(modrinth.install(params), /404/);
  assert.equal(await fs.readFile(path.join(modsDir, 'root1.jar.disabled'), 'utf8'), 'root1');
  fail = false;
  await modrinth.install(params);
  assert.equal(await fs.readFile(path.join(modsDir, 'root2.jar.disabled'), 'utf8'), 'root2');
});

test('bridge and launcher link stay on loopback and require tokens', async t => {
  const info = { port: server.address().port, pid: process.pid, token: key };
  await fs.writeFile(file('luancher-bridge.json'), JSON.stringify(info));
  serve = (req, res) => {
    assert.equal(req.headers['x-luancher-token'], key);
    assert.equal(req.url, '/eval');
    res.end('{"ok":true}');
  };
  assert.equal((await bridge.evalCode(root, 'print(1)', process.pid)).ok, true);
  assert.equal(bridge.available(root, '../'), false);
  let longResponse = false;
  const setTimeout = http.ServerResponse.prototype.setTimeout;
  t.mock.method(http.ServerResponse.prototype, 'setTimeout', function (ms, ...args) {
    longResponse = ms === 0;
    return setTimeout.call(this, ms, ...args);
  });
  const fakePlay = t.mock.fn(async id => 'fake-' + id);
  link.start(root, { status: () => ({ ok: true }), play: fakePlay });
  for (let i = 0; i < 50 && !await net.exists(file('launcher-link.json')); i++) await wait(10);
  const local = JSON.parse(await fs.readFile(file('launcher-link.json')));
  const url = 'http://127.0.0.1:' + local.port + '/status';
  assert.equal((await fetch(url)).status, 403);
  const result = await fetch(url, { headers: { 'X-Luancher-Token': local.token } });
  assert.deepEqual(await result.json(), { ok: true });
  const play = token => fetch(new URL('/play', url), {
    method: 'POST', headers: { 'X-Luancher-Token': token }, body: JSON.stringify({ id: 'test' }),
  });
  assert.equal((await play('bad-token')).status, 403);
  assert.equal(fakePlay.mock.callCount(), 0);
  assert.equal(longResponse, false);
  assert.deepEqual(await (await play(local.token)).json(), { ok: true, runId: 'fake-test' });
  assert.equal(longResponse, true);
  assert.equal(fakePlay.mock.callCount(), 1);
  link.stop();
});

test('second Fabric installation reuses verified metadata, Java, assets and Fabric API without fetching', async t => {
  const sources = new Map();
  function remote(name, data) {
    const url = 'https://test.invalid/' + name;
    const body = typeof data === 'string' ? data : JSON.stringify(data);
    sources.set(url, body);
    return { url, sha1: sha(body), size: Buffer.byteLength(body) };
  }
  const client = remote('client', 'client');
  const obj = { hash: sha('sound'), size: 5 };
  const assets = remote('assets', { objects: { one: obj, duplicate: obj } });
  const version = remote('vanilla', {
    downloads: { client }, libraries: [], assetIndex: { id: 'assets', ...assets }, javaVersion: { component: 'mockJava' },
  });
  const runtime = remote('runtime', {
    files: {
      'bin/javaw.exe': { type: 'file', downloads: { raw: remote('javaw', 'fake java') } },
      'bin/jvm.dll': { type: 'file', downloads: { raw: remote('library', 'fake jvm') } },
    },
  });
  const fabric = remote('fabric', 'fake api');
  const platform = process.arch === 'arm64' ? 'windows-arm64' : 'windows-x64';
  let offline = false, calls = 0, assetsFetched = 0;
  t.mock.method(global, 'fetch', async url => {
    calls++;
    if (offline) throw Error('Offline');
    if (sources.has(url)) return new Response(sources.get(url));
    if (url.endsWith('version_manifest_v2.json')) return Response.json({ versions: [{ id: '26.3', ...version }] });
    if (url.endsWith('all.json')) return Response.json({ [platform]: { mockJava: [{ manifest: runtime, version: { name: 'java' } }] } });
    if (url.endsWith('/versions/loader/26.3')) return Response.json([{ loader: { stable: true, version: 'mock' } }]);
    if (url.endsWith('profile/json')) return Response.json({ libraries: [] });
    if (url.endsWith(obj.hash)) { assetsFetched++; return new Response('sound'); }
    if (url.includes('fabric-api/version?')) return Response.json([{ loaders: ['fabric'], game_versions: ['26.3'],
      files: [{ ...fabric, filename: 'fabric-api-test.jar', hashes: { sha1: fabric.sha1 } }] }]);
    throw Error('Unexpected request');
  });
  const opts = { bundledModsDir: file('bundle'), report: () => {} };
  const instance = { mcVersion: '26.3', loader: 'fabric', loaderVersion: null, id: 'cached' };
  await fs.mkdir(opts.bundledModsDir);
  await fs.writeFile(file('bundle/luancher-lua-test.jar'), 'lua');
  await installer.prepare(instance, opts);
  assert.equal(assetsFetched, 1);
  calls = 0;
  offline = true;
  const plan = await installer.prepare(instance, opts);
  assert.equal(calls, 0);
  assert.equal(await fs.readFile(plan.java, 'utf8'), 'fake java');
  assert.equal(await fs.readFile(path.join(plan.gameDir, 'mods/fabric-api-test.jar'), 'utf8'), 'fake api');
  assert.equal(await fs.readFile(plan.clientJar, 'utf8'), 'client');
  const another = await installer.prepare({ ...instance, loaderVersion: null, id: 'new-instance' }, opts);
  assert.equal(another.fabric.libraries.length, 0);
  assert.equal(await fs.readFile(path.join(another.gameDir, 'mods/fabric-api-test.jar'), 'utf8'), 'fake api');
  const pinned = { ...instance, packApi: { file: 'fabric-api-pinned.jar', sha1: sha('pack api') } };
  const target = path.join(plan.gameDir, 'mods', pinned.packApi.file);
  await fs.unlink(path.join(plan.gameDir, 'mods/fabric-api-test.jar'));
  await fs.writeFile(target, 'pack api');
  await installer.prepare(pinned, opts);
  assert.equal(await fs.readFile(target, 'utf8'), 'pack api');
  await fs.writeFile(target, 'bad api');
  await assert.rejects(installer.prepare(pinned, opts), /Checksum mismatch/);
  assert.equal(calls, 0);
  await fs.writeFile(plan.java, 'bad bytes');
  const dll = path.join(path.dirname(plan.java), 'jvm.dll');
  await fs.unlink(dll);
  offline = false;
  await installer.prepare(instance, opts);
  assert.equal(calls, 2);
  assert.equal(await fs.readFile(plan.java, 'utf8'), 'fake java');
  assert.equal(await fs.readFile(dll, 'utf8'), 'fake jvm');
});

// Inject only the Electron methods that the unit uses. Never load the real shell.
function withElectron(t, name, stub) {
  const Module = require('node:module');
  const original = Module._load;
  t.mock.method(Module, '_load', function (id, ...args) {
    if (id === 'electron') return stub;
    return original.call(this, id, ...args);
  });
  const resolved = require.resolve(name);
  delete require.cache[resolved];
  t.after(() => { delete require.cache[resolved]; });
  return require(name);
}

test('rotated credentials survive an Xbox error and Microsoft errors never echo a token', async t => {
  const auth = withElectron(t, './auth', { safeStorage });
  const seal = s => 'enc:' + safeStorage.encryptString(s).toString('base64');
  const account = { type: 'msa', refresh: seal('refresh-old') };
  let fail = false;
  t.mock.method(global, 'fetch', async (url, opts) => {
    assert.equal(opts.redirect, 'error');
    if (fail) return Response.json({ error: 'invalid_grant', error_description: key }, { status: 400 });
    if (url.includes('login.live.com')) return Response.json({ access_token: key, refresh_token: 'refresh-new' });
    return Response.json({}, { status: 503 });
  });
  await assert.rejects(auth.ensureToken(account, encrypted => { account.refresh = encrypted; }), /503/);
  assert.equal(account.refresh, seal('refresh-new'));
  fail = true;
  await assert.rejects(auth.ensureToken(account), e => !e.message.includes(key) && /Session expired/.test(e.message));
});

test('updater finds the portable asset and falls back to release page without a digest', async t => {
  const previous = process.env.PORTABLE_EXECUTABLE_FILE;
  process.env.PORTABLE_EXECUTABLE_FILE = file('portable.exe');
  t.after(() => {
    if (previous == null) delete process.env.PORTABLE_EXECUTABLE_FILE;
    else process.env.PORTABLE_EXECUTABLE_FILE = previous;
  });
  let page;
  const updater = withElectron(t, './updater', {
    app: { getVersion: () => '0.1.0', isPackaged: true }, shell: { openExternal: url => { page = url; } },
  });
  const url = 'https://github.com/vateq/luancher/releases/download/mock/Luancher.exe';
  t.mock.method(global, 'fetch', async () => Response.json({ tag_name: 'v0.2.0', assets: [
    { name: 'Luancher.exe', browser_download_url: url, size: 123 },
  ] }));
  assert.equal((await updater.check()).portableUrl, url);
  assert.equal(await updater.install(), 'page');
  assert.equal(page, 'https://github.com/vateq/luancher/releases/latest');
});

test('all locale tables align with the English keys', async () => {
  const vm = require('node:vm');
  const context = vm.createContext({ window: {}, localStorage: { getItem() {} }, document: { readyState: 'loading', addEventListener() {} },
    MutationObserver: class {}, console: { warn: message => assert.fail(message) } });
  const run = async f => vm.runInContext(await fs.readFile(path.join(__dirname, '../ui', f), 'utf8'), context);
  await run('i18n.js');
  context.I18N = context.window.I18N;
  for (const file of await fs.readdir(path.join(__dirname, '../ui/lang'))) await run('lang/' + file);
  assert.equal(Object.keys(context.I18N.LANGS).length, 11);
  assert.ok(context.I18N.KEYS.includes('Run in game'));
});

test('spawn errors, unterminated log lines and token redaction use a fake Java process', async t => {
  const { EventEmitter } = require('node:events');
  const { PassThrough } = require('node:stream');
  const stream = new EventEmitter();
  stream.stdout = new PassThrough();
  stream.stderr = new PassThrough();
  t.mock.method(require('node:child_process'), 'spawn', () => stream);
  const launcher = require('./launch');
  const vanilla = { id: 'mock', mainClass: 'Mock', arguments: { jvm: [], game: ['--accessToken=${auth_access_token}'] },
    assetIndex: { id: 'mock' } };
  const lines = [];
  let log;
  launcher.start({ vanilla, libraries: [], gameDir: file('launch'), clientJar: 'dummy', java: 'fake' },
    { id: 'mock', jvmArgs: '-DapiKey=privateJVM' }, { type: 'msa', accessToken: key, name: 'Tester' }, {
      onLine: line => lines.push(line),
      onExit: (_, path) => { log = path; },
    });
  stream.emit('error', Error(key));
  stream.stdout.end('[main/ERROR] Luancher: ' + key + '\n');
  stream.stderr.end('last line ' + key + ' Authorization: Bearer privateHTTP01928756, next error');
  await Promise.all([once(stream.stdout, 'end'), once(stream.stderr, 'end')]);
  stream.emit('close', -1);
  assert.equal(lines.length, 3);
  assert.ok(lines.every(entry => entry.level === 'ERROR' && !entry.text.includes(key)));
  assert.match(lines.at(-1).text, /last line/);
  let data;
  for (let i = 0; i < 50; i++) {
    data = await fs.readFile(log, 'utf8').catch(() => '');
    if (data.includes('last line')) break;
    await wait(10);
  }
  assert.ok(data.includes('last line') && !data.includes(key));
  assert.doesNotMatch(data, /privateJVM|privateHTTP/);
  assert.match(data, /Bearer <redacted>, next error/);
});

test('redaction leaves console prose and punctuation intact and removes only credential values', () => {
  const { redact } = require('./launch');
  for (const text of [
    'cookie: chocolate chip, still warm', 'password must contain 8 characters',
    'Failed to verify access token: expired. Try again.', 'Failed to verify access token: powód',
    'authorization: denied, password: incorrect', 'Bearer of good news', 'key=inventory; cookie: yes',
    'my_key=veryLongDescriptiveName', 'cookie: minecraft:cookie', 'key=some-long-ordinary-message',
    'accessToken: InvalidCredentialsException (see log)', 'password: PasswordRequiredException',
  ]) assert.equal(redact(text), text);
  const value = 'aBCd3fGhi8jklmnOP4567_+xyz';
  const jwt = 'eyJhbGciOiJIUzI1NiJ9.eyJpZCI6MjN9.QwErT1234567';
  assert.equal(redact('before:x12 and x12 after', 'x12'), 'before:<token> and <token> after');
  assert.equal(redact('Bearer ' + value + '. Next, JWT=' + jwt + '!'), 'Bearer <redacted>. Next, JWT=<redacted>!');
  assert.equal(redact('{"api_key":"' + value + '","reason":"test"}'), '{"api_key":"<redacted>","reason":"test"}');
  assert.equal(redact('clientSecret=' + value + '.part2. Reason: expired'), 'clientSecret=<redacted>. Reason: expired');
  assert.equal(redact('cookie: sid=' + value + '; Path=/\ntoken=' + value + ' expired'), 'cookie: sid=<redacted>; Path=/\ntoken=<redacted> expired');
});

test('wrong range restarts from zero, ignored Range never appends and stale parts recover', async () => {
  const data = 'file contents', dest = file('range.bin');
  const opts = { url: downloadBase, dest, sha1: sha(data), size: data.length };
  let requests = 0;
  serve = (req, res) => {
    requests++;
    if (requests === 1) {
      assert.equal(req.headers.range, 'bytes=3-');
      res.writeHead(206, { 'Content-Range': 'bytes 4-12/13' });
    } else if (requests === 2) assert.equal(req.headers.range, undefined);
    res.end(data);
  };
  await fs.writeFile(dest + '.part', 'fil');
  await net.download(opts);
  assert.equal(requests, 2);
  assert.equal(await fs.readFile(dest, 'utf8'), data);
  await fs.unlink(dest);
  await fs.writeFile(dest + '.part', 'abc');
  await net.download(opts);
  assert.equal(await fs.readFile(dest, 'utf8'), data);
});

test('official OpenAI endpoint, unavailable encryption and offline errors', async t => {
  const unsafe = createAI({ root, docsDir: root, safeStorage: { isEncryptionAvailable: () => false }, clipboard: { readText: () => key } });
  await assert.rejects(unsafe.configure({ provider: 'openai', action: 'paste' }), /encryption/);
  const ai = create();
  const configure = action => ai.configure({ provider: 'openai', action, model: 'mock-model' });
  await configure('paste');
  let offline = false;
  t.mock.method(global, 'fetch', (url, opts) => {
    assert.equal(new URL(url).origin, 'https://api.openai.com');
    if (offline) throw Error(key);
    return fetchLocal(base + new URL(url).pathname, opts);
  });
  serve = async (req, res) => {
    assert.equal(req.headers.authorization, 'Bearer ' + key);
    if (req.url === '/v1/models') return res.end('{"data":[{"id":"mock-model"}]}');
    assert.equal(req.url, '/v1/chat/completions');
    assert.equal((await readBody(req)).stream_options.include_usage, true);
    res.end(delta('hello') + 'data: [DONE]\n\n');
  };
  await configure('models');
  const profile = await configure('model');
  await ai.send('offline', { providerId: profile.id, model: profile.model, prompt: 'Lua' }, () => {});
  offline = true;
  await assert.rejects(configure('models'), e => /Connection/.test(e.message) && !e.message.includes(key));
  assert.equal((await configure('forget')).hasKey, false);
});

test('Anthropic reduces a rejected output limit, resumes twice, joins code and totals usage', async t => {
  const ai = create();
  const configure = action => ai.configure({ provider: 'anthropic', action, model: 'mock-model' });
  await fs.writeFile(file('LUA-API.md'), 'test docs');
  t.mock.method(global, 'fetch', (url, opts) => fetchLocal(base + new URL(url).pathname, opts));
  const attempts = [], requests = [];
  const first = '```lua\nlocal model = Services.ModelServ';
  const rest = 'ice.Load("hat.glb")\nlocal name = model.Name\n';
  const last = 'print(name)\n```';
  serve = async (req, res) => {
    if (req.url === '/v1/models') return res.end('{"data":[{"id":"mock-model"}]}');
    const body = await readBody(req);
    attempts.push(body.max_tokens);
    if (body.max_tokens > 8192) {
      res.writeHead(400);
      return res.end('{"error":{"message":"max_tokens: 16000 > 8192, maximum output tokens"}}');
    }
    const index = requests.push(body) - 1;
    const text = [first, rest, '```lua\nlocal name = model.Name\n' + last][index];
    res.end([{ message: { usage: { input_tokens: 10, cache_read_input_tokens: 100 } } },
      { delta: { text } }, { delta: { stop_reason: index < 2 ? 'max_tokens' : 'end_turn' }, usage: { output_tokens: 5 } },
      { type: 'message_stop' }].map(event => 'data: ' + JSON.stringify(event) + '\n\n').join(''));
  };
  await configure('paste');
  await configure('models');
  const cfg = await configure('model');
  const input = { providerId: cfg.id, model: cfg.model, prompt: 'Build a hat viewer', script: 'private' };
  const chat = await ai.send('long', input, () => {});
  assert.equal(chat.turns[1].interrupted, client.messages.truncated);
  const resume = { ...input, resume: true, id: chat.id };
  const partial = await create().send('long', resume, () => {});
  assert.equal(partial.turns[1].content, first + rest);
  const complete = await create().send('long', resume, () => {});
  assert.equal(complete.turns.length, 2);
  assert.equal(complete.turns[1].content, first + rest + last);
  assert.equal(complete.turns[1].interrupted, '');
  assert.deepEqual(complete.turns[1].usage, { input: 30, output: 15, cached: 300 });
  assert.equal(requests[1].messages.at(-2).content, first);
  assert.equal(requests[1].messages.length, 3);
  assert.ok(!JSON.stringify(requests[1]).includes('private'));
  assert.deepEqual(attempts, [16000, 8192, 16000, 8192, 16000, 8192]);
  await assert.rejects(ai.send('long', resume, () => {}), /interrupted/);
  const stored = await ai.history('long');
  assert.deepEqual(stored.chats, [complete]);
});

test('context errors never retry and a failed OpenAI continuation keeps the original response', async () => {
  const ai = create();
  await fs.writeFile(file('LUA-API.md'), 'test docs');
  serve = (_, res) => res.end('{"data":[{"id":"mock-model"}]}');
  const input = await setup(ai);
  serve = (_, res) => res.end(delta('local value = ') + 'data: {"choices":[{"finish_reason":"length"}]}\n\ndata: [DONE]\n\n');
  const partial = await ai.send('retry', input, () => {});
  assert.equal(partial.turns[1].interrupted, client.messages.truncated);
  let requests = 0;
  serve = (_, res) => { requests++; res.writeHead(400); res.end('max_tokens exceeds the context window'); };
  const resume = { ...input, resume: true, id: partial.id };
  await assert.rejects(ai.send('retry', resume, () => {}), /Context/);
  assert.equal(requests, 1);
  assert.deepEqual((await ai.history('retry')).chats, [partial]);
  serve = (_, res) => res.end(delta('42') + 'data: [DONE]\n\n');
  const full = await ai.send('retry', resume, () => {});
  assert.equal(full.turns[1].content, 'local value = 42');
});

test('3D head UI validates against a ModelService fixture, stale indexes only warn', () => {
  const mockApi = { services: [...api.services.filter(s => s.name !== 'ModelService'),
    { name: 'ModelService', items: [{ kind: 'fn', name: 'Load', params: 'path' }] }] };
  const script = `local Create = Services.InstanceService.Create
local models = Services.ModelService
local gui = Create("LocalGui")
local path = Create("TextBox", gui)
path.Text = "hat.glb"
path.Size = UDim2.fromOffset(180, 22)
local wear = Create("TextButton", gui)
wear.Position = UDim2.fromOffset(0, 25)
wear.Size = UDim2.fromOffset(180, 22)
wear.Text = "Wear model"
local model, item
wear.MouseButton1Click:Connect(function()
    if not Services.PlayerService.InGame() then return end
    local ok, nextModel = pcall(models.Load, path.Text)
    if not ok then print(nextModel) return end
    local success, nextItem = pcall(function()
        return nextModel:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {
            Offset = Vector3.new(0, 0.2, 0), Rotation = Vector3.new(0, 0, 0),
            Scale = 1, Color = Color3.fromRGB(255, 255, 255), Transparency = 0,
            HideInFirstPerson = true
        })
    end)
    if not success then nextModel:Unload() print(nextItem) return end
    if item then item:Remove() end
    if model then model:Unload() end
    model, item = nextModel, nextItem
    item:Set({Scale = 1})
    print(model.Name, model.VertexCount, model.TriangleCount, model.Size)
end)
Services.CursorService.Unlock()`;
  assert.deepEqual(check.inspect(lua, mockApi, script), { syntaxError: false, issues: [] });
  const protectedCall = check.inspect(lua, mockApi, script.replace('pcall(models.Load,', 'pcall(models.Import,'));
  assert.equal(protectedCall.syntaxError, false);
  assert.equal(protectedCall.issues.length, 1);
  assert.match(protectedCall.issues[0], /ModelService\.Import/);
  assert.deepEqual(check(lua, mockApi, 'local pcall = print; pcall(Services.Players.LocalPlayer)'), []);
  const stale = { services: mockApi.services.filter(s => s.name !== 'ModelService') };
  for (const index of [null, {}, stale]) {
    const result = check.inspect(lua, index, script);
    assert.ok(result.issues.length);
    assert.equal(result.syntaxError, false);
  }
  assert.equal(check.inspect(lua, mockApi, 'local =').syntaxError, true);
  assert.equal(check.inspect(lua, null, 'local =').syntaxError, true);
  assert.deepEqual(check(lua, mockApi, 'Services.GameService.Window.GetSize()'), []);
  assert.equal(check(lua, mockApi, 'Services.GameService.Window.Unknown()').length, 1);
  assert.equal(check(lua, mockApi, 'local m=Services.ModelService; m.Wrong("hat.glb")').length, 1);
  assert.equal(check(lua, mockApi, 'local m=Services.ModelService; m.Load("hat.glb")').length, 0);
});

test('OAuth rejects missing, mismatched and repeated state before any code exchange', async t => {
  const { EventEmitter } = require('node:events');
  let scenario = '', exchanges = 0;
  class SignInStub extends EventEmitter {
    constructor() {
      super();
      this.webContents = new EventEmitter();
      this.webContents.setWindowOpenHandler = () => {};
    }
    close() { this.emit('closed'); }
    async loadURL(address) {
      const params = new URL(address).searchParams;
      const state = params.get('state');
      assert.ok(state);
      const callback = new URL(params.get('redirect_uri'));
      callback.searchParams.set('code', key);
      if (scenario === 'cancel') callback.searchParams.set('error', 'access_denied');
      if (scenario === 'wrong') callback.searchParams.set('state', 'other');
      if (['correct', 'duplicate'].includes(scenario)) callback.searchParams.set('state', state);
      if (scenario === 'duplicate') callback.searchParams.append('state', 'another');
      this.webContents.emit('will-redirect', { preventDefault() {} }, callback.href);
    }
  }
  const auth = withElectron(t, './auth', { safeStorage, BrowserWindow: SignInStub, session: { fromPartition() { return {}; } } });
  t.mock.method(global, 'fetch', async () => { exchanges++; return Response.json({ error: 'invalid_grant' }, { status: 400 }); });
  for (const [mode, pattern] of [['missing', /did not return the sign-in state/], ['wrong', /different sign-in/],
    ['duplicate', /different sign-in/], ['cancel', /Login cancelled/], ['correct', /Session expired/]]) {
    scenario = mode;
    await assert.rejects(auth.login(), e => pattern.test(e.message) && !e.message.includes(key));
    assert.equal(exchanges, mode === 'correct' ? 1 : 0);
  }
});

test('failed script save preserves the old file, exclusive creation and queued writes avoid data loss', async t => {
  const scripts = require('./script-files');
  const target = file('editor/folder/script.lua');
  await scripts.write(target, 'original', true);
  await assert.rejects(scripts.write(target, 'clobber', true), /different file name/);
  const rename = fs.rename;
  const fault = t.mock.method(fs, 'rename', async (src, dest) => {
    if (dest === target) throw Object.assign(Error(), { code: 'ENOSPC' });
    return rename(src, dest);
  });
  await assert.rejects(scripts.write(target, 'partial'), /Disk full/);
  fault.mock.restore();
  assert.equal(await fs.readFile(target, 'utf8'), 'original');
  const pause = Promise.withResolvers();
  const first = scripts.change(target, () => pause.promise);
  const saves = [scripts.write(target, 'first'), scripts.write(target, 'second')];
  pause.resolve();
  await Promise.all([first, ...saves]);
  assert.equal(await fs.readFile(target, 'utf8'), 'second');
  assert.deepEqual(await fs.readdir(path.dirname(target)), ['script.lua']);
});

test('stale script reads and saves do not discard later edits, including creating a new file', async () => {
  const source = await fs.readFile(path.join(__dirname, '../ui/app.js'), 'utf8');
  const functions = source.slice(source.indexOf('let readSerial ='), source.indexOf('async function runScript()')) +
    source.slice(source.indexOf('async function createEditorFile('), source.indexOf("$('newBlockBtn').onclick"));
  const pending = Promise.withResolvers();
  const script = { name: 'one.lua', revision: 1, dirty: false };
  const editor = { value: 'original' };
  const api = { readScript: () => pending.promise, writeScript: async () => true };
  const state = { current: { id: 'one' }, api, script, editor, call: (fn, ...args) => fn(...args),
    loadScripts: async () => {}, confirmBox: async () => false };
  require('node:vm').runInNewContext(functions, state);
  const opening = state.openScript('two.lua');
  script.dirty = true;
  script.revision++;
  editor.value = 'unsaved';
  pending.resolve('other file');
  await opening;
  assert.equal(editor.value, 'unsaved');
  const saving = state.saveScript();
  script.revision++;
  assert.equal(await saving, false);
  await state.createEditorFile('three.lua', 'template');
  assert.equal(script.dirty, true);
  assert.equal(editor.value, 'unsaved');
});

test('Modrinth changes its own pin, respects other pins and restores jars if the manifest commit fails', async t => {
  const modsDir = file('pinned');
  const manifest = path.join(modsDir, '.luancher-mods.json');
  const params = { modsDir, mcVersion: '26.3', trash: f => fs.unlink(f) };
  const install = projectId => modrinth.install({ ...params, projectId });
  let edition = 1, downloads = 0;
  function version(project, n) {
    const id = project + n;
    return { id, version_number: String(n), project_id: project, loaders: ['fabric'], game_versions: ['26.3'],
      files: [{ filename: id + '.jar', url: 'https://cdn.modrinth.com/' + id, hashes: { sha1: sha(id) }, size: id.length }],
      dependencies: project === 'lib' ? [] : project === 'conflict'
        ? [{ dependency_type: 'incompatible', project_id: 'main' }]
        : [{ dependency_type: 'required', version_id: 'lib' + n }] };
  }
  t.mock.method(global, 'fetch', async url => {
    const u = new URL(url);
    if (u.hostname === 'cdn.modrinth.com') { downloads++; return new Response(u.pathname.slice(1)); }
    if (u.pathname.includes('/version/lib')) return Response.json(version('lib', Number(u.pathname.at(-1))));
    if (u.pathname.endsWith('/version')) return Response.json([version(u.pathname.split('/').at(-2), edition)]);
    return Response.json({ title: u.pathname.split('/').pop() });
  });
  await install('main');
  const original = await fs.readFile(manifest, 'utf8');
  assert.equal(JSON.parse(original)['main1.jar'].requires[0].project_id, 'lib');
  edition = 2;
  const rename = fs.rename;
  const fault = t.mock.method(fs, 'rename', async (src, dest) => {
    if (dest === manifest) throw Object.assign(Error(), { code: 'ENOSPC' });
    return rename(src, dest);
  });
  await assert.rejects(install('main'), /Disk full/);
  fault.mock.restore();
  assert.equal(await fs.readFile(manifest, 'utf8'), original);
  assert.deepEqual((await fs.readdir(modsDir)).sort(), ['.luancher-mods.json', 'lib1.jar', 'main1.jar']);
  for (const id of ['lib1', 'main1']) assert.equal(await fs.readFile(path.join(modsDir, id + '.jar'), 'utf8'), id);
  await install('main');
  await install('other');
  const before = downloads;
  await assert.rejects(install('conflict'), /incompatible/);
  edition = 3;
  await assert.rejects(install('main'), /incompatible/);
  assert.equal(downloads, before);
  assert.deepEqual((await fs.readdir(modsDir)).sort(), ['.luancher-mods.json', 'lib2.jar', 'main2.jar', 'other2.jar']);
});

test('a complete hash-only part can be recovered without internet', async t => {
  const dest = file('no-size.json');
  const content = '{"complete":true}';
  await fs.writeFile(dest + '.part', content);
  let calls = 0;
  t.mock.method(global, 'fetch', async () => { calls++; throw Error('Offline'); });
  await net.download({ url: downloadBase, dest, sha1: sha(content) });
  assert.equal(calls, 0);
  assert.equal(await fs.readFile(dest, 'utf8'), content);
});

test('Anthropic honors a specific budget range and never retries context or authorization errors', async t => {
  const config = { provider: 'anthropic', model: 'mock-model' };
  const chat = () => client.chat(config, key, 'docs', [], new AbortController().signal, () => {});
  const budgets = [];
  let status = 422, message = 'max_tokens must be between 1 and 3,072';
  t.mock.method(global, 'fetch', async (_, opts) => {
    const budget = JSON.parse(opts.body).max_tokens;
    budgets.push(budget);
    return budget === 3072 ? new Response('data: {"type":"message_stop"}\n\n')
      : Response.json({ error: { message } }, { status });
  });
  await chat();
  assert.deepEqual(budgets, [16000, 3072]);
  for (const [code, reason, error] of [[400, 'max_tokens exceeds the context window', 'context'],
      [429, message, 'limit'], [401, message, 'key'], [400, 'invalid_api_key for max_tokens limit', 'key']]) {
    status = code;
    message = reason;
    budgets.length = 0;
    await assert.rejects(chat(), { message: client.messages[error] });
    assert.deepEqual(budgets, [16000]);
  }
});

test('a provider repeating the entire long Lua block on Continue does not duplicate code', async () => {
  const ai = create();
  await fs.writeFile(file('LUA-API.md'), 'test docs');
  serve = (_, res) => res.end('{"data":[{"id":"mock-model"}]}');
  const input = await setup(ai);
  const first = '```lua\n' + '-- long line\n'.repeat(500) + 'print("he';
  const whole = first + 'llo")\n```';
  serve = (_, res) => res.end(delta(first) + 'data: {"choices":[{"finish_reason":"length"}]}\n\ndata: [DONE]\n\n');
  const partial = await ai.send('echo', input, () => {});
  serve = (_, res) => res.end(delta(whole) + 'data: [DONE]\n\n');
  const full = await ai.send('echo', { ...input, resume: true, id: partial.id }, () => {});
  assert.equal(full.turns[1].content, whole);
});

test('incomplete login responses at every step give a safe message and no further requests', async t => {
  const auth = withElectron(t, './auth', { safeStorage });
  const account = { type: 'msa', uuid: 'mock-user', refresh: 'enc:' + safeStorage.encryptString('refresh').toString('base64') };
  const chain = [{ access_token: key }, { Token: key, DisplayClaims: { xui: [{ uhs: key }] } },
    { Token: key, DisplayClaims: { xui: [] } }, { access_token: key }, { id: account.uuid, name: 'Test' }];
  let step = 0, broken = -1;
  t.mock.method(global, 'fetch', async () => {
    const current = step++;
    if (broken === current) return current === 4 ? new Response('bad ' + key) : Response.json({ error: key });
    return Response.json(chain[current]);
  });
  for (broken = 0; broken < chain.length; broken++) {
    step = 0;
    await assert.rejects(auth.ensureToken(account), { message: 'Invalid login response. Try signing in again.' });
    assert.equal(step, broken + 1);
  }
  step = 0;
  const refreshed = await auth.ensureToken(account);
  assert.equal(refreshed.account.name, 'Test');
  assert.equal(refreshed.account.refresh, account.refresh);
  assert.equal(refreshed.token, key);
});

test('Undo after language conversion restores both files, but does not overwrite more recent edits', async () => {
  const source = await fs.readFile(path.join(__dirname, '../ui/app.js'), 'utf8');
  const functions = source.slice(source.indexOf('const LANG_EXT ='), source.indexOf('function updateLangSwitch()')) +
    source.slice(source.indexOf('async function switchLanguage('), source.indexOf('function previewPanes('));
  for (const change of ['none', 'instance', 'editor', 'disk']) {
    const files = new Map([['hat.lua', 'old'], ['hat.py', 'preserve']]);
    let undo, note;
    const state = {
      current: { id: 'one' }, script: { name: 'hat.lua', dirty: true }, editor: { value: 'edited' },
      ensureAddon: async () => true, window: { I18N: { t: text => text }, CodeTranslate: { luaToPy: text => 'converted ' + text } },
      scriptFiles: [...files.keys()].map(name => ({ name })), call: (fn, ...args) => fn(...args),
      $: () => ({ classList: { add() {}, remove() {} } }), loadScripts: async () => {},
      confirmBox: async () => true, dialog: async () => true, previewPanes() {},
      openScript: async name => { state.script = { name, dirty: false }; },
      toast: (msg, error, action) => { if (action) undo = action.run; note = msg; },
      api: {
        writeScript: async (id, name, text, exclusive) => {
          assert.equal(id, 'one');
          if (exclusive) assert.equal(files.has(name), false);
          files.set(name, text);
        },
        readScript: async (id, name) => files.get(name),
        deleteScript: async (id, name) => files.delete(name),
      },
    };
    require('node:vm').runInNewContext(functions, state);
    await state.switchLanguage('python');
    assert.deepEqual([...files], [['hat.py', 'converted edited']]);
    if (change === 'instance') state.current.id = 'two';
    if (change === 'editor') state.script.dirty = true;
    if (change === 'disk') files.set('hat.py', 'newer');
    await undo();
    if (change === 'none') {
      assert.equal(state.script.name, 'hat.lua');
      assert.deepEqual([...files], [['hat.py', 'preserve'], ['hat.lua', 'edited']]);
    } else {
      assert.match(note, /Undo unavailable/);
      assert.deepEqual([...files], [['hat.py', change === 'disk' ? 'newer' : 'converted edited']]);
    }
  }
});

test('the distribution file rules include runtime modules and exclude offline tests', async () => {
  const { build } = require('../package.json');
  const included = name => build.files.reduce((keep, glob) => {
    const skip = glob.startsWith('!');
    return path.matchesGlob('main/' + name, skip ? glob.slice(1) : glob) ? !skip : keep;
  }, false);
  for (const name of await fs.readdir(__dirname)) {
    if (name.endsWith('.js')) assert.equal(included(name), !name.endsWith('.test.js'), name);
  }
});

test('installed and portable updates choose different assets and only stage verified data', async t => {
  const old = process.env.PORTABLE_EXECUTABLE_FILE;
  t.after(() => {
    if (old == null) delete process.env.PORTABLE_EXECUTABLE_FILE;
    else process.env.PORTABLE_EXECUTABLE_FILE = old;
  });
  const called = [], body = 'test', digest = 'sha256:' + sha(body, 'sha256');
  const assets = ['Luancher.exe', 'Luancher-Setup-2.0.exe'].map(name => ({
    name, digest, size: body.length, browser_download_url: 'https://github.com/vateq/luancher/releases/download/2.0/' + name,
  }));
  t.mock.method(net, 'getJson', async () => ({ tag_name: '2.0', assets }));
  t.mock.method(net, 'download', async opts => { assert.equal(opts.sha256, digest.slice(7)); await fs.writeFile(opts.dest, body); });
  t.mock.method(require('node:os'), 'tmpdir', () => root);
  t.mock.method(require('node:child_process'), 'spawn', (name, args, options) => {
    const child = new (require('node:events').EventEmitter)();
    child.unref = () => {};
    called.push({ name, args, options });
    queueMicrotask(() => child.emit('spawn'));
    return child;
  });
  let version = '1.0', revealed;
  const exe = file('installed/Luancher.exe');
  await fs.mkdir(file('installed/resources/resources/docs'), { recursive: true });
  for (const name of ['Luancher.exe', 'icudtl.dat', 'resources/app.asar', 'resources/resources/docs/api.json']) {
    await fs.writeFile(file('installed/' + name), 'old ' + name);
  }
  await fs.writeFile(file('portable custom.exe'), 'old portable');
  const updater = withElectron(t, './updater', { app: { getVersion: () => version, getPath: () => exe, isPackaged: true, quit() {} },
    shell: { showItemInFolder: value => { revealed = value; } } });
  delete process.env.PORTABLE_EXECUTABLE_FILE;
  await updater.check();
  await updater.install();
  assert.equal(path.basename(called[0].name), assets[1].name);
  process.env.PORTABLE_EXECUTABLE_FILE = file('portable custom.exe');
  await updater.check();
  await updater.install();
  const { options } = called[1];
  assert.equal(options.windowsHide, true);
  assert.equal(await fs.readFile(options.env.STAGE_EXE, 'utf8'), body);
  assert.equal(await fs.readFile(options.env.OLD_EXE, 'utf8'), 'old portable');
  assert.equal(await updater.previousVersion(), null);
  version = '2.0';
  assert.equal(await updater.previousVersion(), '1.0');
  await updater.previousVersion(true);
  assert.equal(await fs.readFile(revealed, 'utf8'), 'old portable');
  await fs.writeFile(revealed, 'broken');
  await assert.rejects(updater.previousVersion(true), /could not be verified/);
  const broken = revealed;
  await require('./previous-version').save(root, options.env.OLD_EXE, true, '1.0');
  await updater.previousVersion(true);
  assert.notEqual(revealed, broken);
  assert.equal(await fs.readFile(revealed, 'utf8'), 'old portable');
  assert.equal(await fs.readFile(broken, 'utf8'), 'broken');
  delete process.env.PORTABLE_EXECUTABLE_FILE;
  await updater.previousVersion(true);
  assert.equal(await fs.readFile(revealed, 'utf8'), 'old Luancher.exe');
  assert.equal(await fs.readFile(path.join(path.dirname(revealed), 'resources/app.asar'), 'utf8'), 'old resources/app.asar');
  assert.notEqual(options.env.STAGE_EXE, options.env.OLD_EXE + '.new');
  assert.match(await fs.readFile(path.join(options.cwd, 'swap.cmd'), 'utf8'), /goto replace/);
});

test('Microsoft desktop redirects bind PKCE, isolate attempts and require review for a missing state', async t => {
  const { EventEmitter } = require('node:events');
  const partitions = new Set(), confirmations = [];
  let mode, redirect, challenge, exchanges = 0;
  const session = { fromPartition(id) {
    assert.ok(!partitions.has(id) && !id.startsWith('persist:'));
    partitions.add(id);
    return { webRequest: { onBeforeRedirect(fn) { redirect = fn; } } };
  } };
  class Window extends EventEmitter {
    constructor() {
      super();
      this.webContents = Object.assign(new EventEmitter(), { id: 11, setWindowOpenHandler() {} });
    }
    close() { this.emit('closed'); }
    async loadURL(address) {
      const params = new URL(address).searchParams;
      challenge = params.get('code_challenge');
      const u = new URL(params.get('redirect_uri'));
      u.searchParams.set('code', key);
      if (mode === 'wrong') u.searchParams.set('state', 'wrong');
      if (mode === 'empty') u.searchParams.set('state', '');
      if (mode === 'fragment') u.hash = 'state=' + params.get('state');
      if (mode === 'other-request') address += '&state=other';
      redirect({ webContentsId: mode === 'other' ? 22 : 11, statusCode: 302, resourceType: 'mainFrame',
        url: mode === 'untrusted' ? 'https://other.invalid/login.srf' : address, redirectURL: u.href });
      this.webContents.emit(mode === 'navigate' ? 'will-navigate' : 'will-redirect',
        { url: u.href, isMainFrame: true, preventDefault() {} });
    }
  }
  const auth = withElectron(t, './auth', { safeStorage, BrowserWindow: Window, session });
  t.mock.method(global, 'fetch', async (url, opts) => {
    if (url.includes('login.live.com')) {
      exchanges++;
      const verifier = new URLSearchParams(opts.body).get('code_verifier');
      assert.equal(crypto.createHash('sha256').update(verifier).digest('base64url'), challenge);
      return Response.json({ access_token: key, refresh_token: key });
    }
    if (url.includes('user.auth')) return Response.json({ Token: key, DisplayClaims: { xui: [{ uhs: 'hash' }] } });
    if (url.includes('xsts.auth')) return Response.json({ Token: key });
    if (url.includes('login_with_xbox')) return Response.json({ access_token: key });
    return Response.json({ id: 'user-id', name: 'Tester' });
  });
  const signIn = () => auth.login(null, async name => { confirmations.push(name); return mode !== 'cancel'; });
  for (mode of ['wrong', 'empty', 'untrusted', 'other', 'other-request', 'navigate']) await assert.rejects(signIn(), /sign-in/);
  assert.equal(exchanges, 0);
  mode = 'cancel';
  await assert.rejects(signIn(), /cancelled/);
  mode = 'missing';
  assert.equal((await signIn()).name, 'Tester');
  mode = 'fragment';
  assert.equal((await signIn()).name, 'Tester');
  assert.deepEqual(confirmations, ['Tester', 'Tester']);
  assert.equal(exchanges, 3);
  assert.equal(redirect, null);
});

test('download diagnostics distinguish connectivity, interrupted data, quota and invalid metadata', async () => {
  for (const [code, hint] of [['ENOTFOUND', /connection/], ['ENOSPC', /Disk full/], ['EDQUOT', /Disk full/],
    ['ERR_STREAM_PREMATURE_CLOSE', /Retry to resume/], ['ECONNRESET', /Retry to resume/], ['EACCES', /permissions/]]) {
    assert.match(net.explain(Object.assign(Error(key), { code })).message, hint);
  }
  assert.match(net.explain(Object.assign(Error('fetch failed'), { cause: { code: 'UND_ERR_SOCKET' } })).message, /Retry to resume/);
  serve = (_, res) => { res.writeHead(429); res.end(key); };
  await assert.rejects(net.getJson(downloadBase + '/quota', 1), e => e.status === 429 && /HTTP 429.*Wait a minute/.test(e.message) && !e.message.includes(key));
  serve = (_, res) => res.end('<html>' + key);
  await assert.rejects(net.getJson(downloadBase + '/bad', 1), e => /Check your connection/.test(e.message) && !e.message.includes(key));
});

test('failed account persistence leaves the previous account selected and gives disk advice', async () => {
  const main = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  const config = { accounts: [{ id: 'off:alice', name: 'Alice' }], activeAccount: 'off:alice' };
  const store = { save() { throw Object.assign(Error('unavailable'), { code: 'ENOSPC' }); } };
  const scope = { config, store, explain: net.explain };
  require('node:vm').runInNewContext(main.slice(main.indexOf('const accountId ='), main.indexOf('let busy =')), scope);
  assert.throws(() => scope.upsertAccount({ type: 'offline', name: 'Bob' }), /Free up space/);
  assert.equal(config.activeAccount, 'off:alice');
  assert.equal(config.accounts.length, 1);
});

test('download transport validates each HTTPS destination, bounds redirects and keeps signed URLs and checksums', async t => {
  const request = net.fetchDownload;
  const opts = { headers: { Range: 'bytes=3-', 'Accept-Encoding': 'identity', Authorization: 'private', Cookie: 'private' } };
  for (const [from, to] of [
    ['https://launchermeta.mojang.com/a', 'https://piston-meta.mojang.com/v1/b'],
    ['https://libraries.minecraft.net/a', 'https://resources.download.minecraft.net/b'],
    ['https://meta.fabricmc.net/v2/a', 'https://maven.fabricmc.net/b'],
    ['https://cdn.modrinth.com/a', 'https://cdn-raw.modrinth.com/b'],
    ['https://github.com/x/y/releases/download/v1/a', 'https://release-assets.githubusercontent.com/b?sig=a%2Bb%3D&k=1'],
  ]) {
    const seen = [];
    const result = await request(from, opts, async (url, options) => {
      seen.push(url);
      assert.equal(options.redirect, 'manual');
      assert.equal(options.credentials, 'omit');
      assert.equal(options.headers.Range, 'bytes=3-');
      assert.doesNotMatch(JSON.stringify(options), /private/);
      if (seen.length === 1) return new Response('moved', { status: 301, headers: { Location: '/relative' } });
      if (seen.length === 2) return Response.redirect(to, 307);
      return new Response('verified');
    });
    assert.equal(await result.text(), 'verified');
    assert.deepEqual(seen, [from, new URL('/relative', from).href, to]);
  }
  for (const location of ['http://example.org/a', 'https://name:secret@example.org', 'file:///a', 'https://127.0.0.1/a',
    'https://[::1]/a', 'https://host.local/a', 'https://example.org:8080/a', 'https://[bad', '', '/start']) {
    let calls = 0;
    await assert.rejects(request(downloadBase + '/start', {}, async () => {
      calls++;
      return new Response(null, { status: 302, headers: { location } });
    }), e => e.permanent && !e.message.includes('secret'));
    assert.equal(calls, 1);
  }
  let count = 0;
  await assert.rejects(request(downloadBase, {}, async () => new Response(null, {
    status: 308, headers: { location: '/hop' + (++count) },
  })), /redirect/);
  assert.equal(count, 6);
  await assert.rejects(request('http://example.org/', {}, () => assert.fail('Unexpected transport')), /redirect/);
  const target = file('redirected.jar');
  await fs.writeFile(target, 'previous');
  t.mock.method(global, 'fetch', async url => url === downloadBase + '/' ?
    Response.redirect('https://cdn.modrinth.com/file', 303) : new Response('broken'));
  await assert.rejects(net.download({ url: downloadBase, dest: target, sha256: sha('wanted', 'sha256') }), /Checksum/);
  assert.equal(await fs.readFile(target, 'utf8'), 'previous');
});


test('update interruptions resume by digest. Offline, bad digest and full disk never quit or replace the running build', async t => {
  const prior = process.env.PORTABLE_EXECUTABLE_FILE;
  t.after(() => {
    if (prior == null) delete process.env.PORTABLE_EXECUTABLE_FILE;
    else process.env.PORTABLE_EXECUTABLE_FILE = prior;
  });
  const body = 'a verified update', digest = sha(body, 'sha256');
  const start = [];
  const exe = file('working/Luancher.exe');
  await fs.mkdir(file('working/resources'), { recursive: true });
  for (const name of ['Luancher.exe', 'icudtl.dat', 'resources/app.asar']) await fs.writeFile(file('working/' + name), 'working');
  t.mock.method(require('node:child_process'), 'spawn', () => { start.push('launch'); throw Error('unexpected launch'); });
  const updater = withElectron(t, './updater', { app: { getVersion: () => '1.1', getPath: () => exe, isPackaged: true,
    quit: () => start.push('quit') } });
  t.mock.method(net, 'getJson', async () => ({ tag_name: '2.1', assets: ['Luancher.exe','Luancher-Setup-2.1.exe'].map(name =>
    ({ name, size: body.length, digest: 'sha256:' + digest, browser_download_url: 'https://github.com/vateq/luancher/releases/download/2.1/' + name })) }));
  const timer = global.setTimeout;
  t.mock.method(global, 'setTimeout', (fn, delay, ...args) => timer(fn, delay < 2000 ? 1 : delay, ...args));
  let mode, range;
  t.mock.method(global, 'fetch', async (_url, opts) => {
    range = opts.headers.Range;
    if (mode === 'offline') throw Object.assign(Error('offline'), { code: 'ENETUNREACH' });
    if (mode === 'bad') return new Response('x'.repeat(body.length));
    if (mode === 'partial') return new Response(body.slice(0, 3));
    return new Response(body.slice(3), { status: 206, headers: { 'Content-Range': 'bytes 3-' + (body.length - 1) + '/' + body.length } });
  });
  for (const portable of [false, true]) {
    if (portable) process.env.PORTABLE_EXECUTABLE_FILE = exe;
    else delete process.env.PORTABLE_EXECUTABLE_FILE;
    await updater.check();
    mode = 'offline';
    await assert.rejects(updater.install(), /connection/i);
    mode = 'bad';
    await assert.rejects(updater.install(), /Checksum/);
    mode = 'partial';
    await assert.rejects(updater.install(), /Incomplete/);
    const staged = file('launcher-updates/' + digest + '/' + (portable ? 'Luancher.exe' : 'Luancher-Setup-2.1.exe'));
    await fs.writeFile(staged + '.writer', String(process.pid));
    await fs.utimes(staged + '.writer', new Date(0), new Date(0));
    await assert.rejects(updater.install(), /Another copy/);
    await fs.utimes(staged + '.part', new Date(0), new Date(0));
    mode = 'resume';
    const copy = t.mock.method(fs, 'copyFile', async () => { throw Object.assign(Error('full'), { code: 'ENOSPC' }); });
    await assert.rejects(updater.install(), /Disk full/);
    copy.mock.restore();
    assert.equal(range, 'bytes=3-');
    assert.equal(await fs.readFile(exe, 'utf8'), 'working');
    assert.deepEqual(start, []);
  }
});
