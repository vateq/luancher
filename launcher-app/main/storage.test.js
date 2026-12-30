'use strict';
// File fixtures and extracted handlers only. No desktop, network or real user profile.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { explain } = require('./net');
const { createAI } = require('./ai');
const scripts = require('./script-files');
const read = file => fs.readFileSync(path.join(__dirname, file), 'utf8');
const failure = code => Object.assign(new Error('private details'), { code });

function fixture(t) {
  const root = fs.mkdtempSync(path.resolve('.luancher-recovery-'));
  t.after(() => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-recovery-\w+$/);
    fs.rmSync(root, { recursive: true, force: true });
  });
  const file = path.join(root, 'config.json');
  const storage = {};
  const deps = { fs: Object.create(fs), path, './paths': { config: file }, './recovery': require('./recovery') };
  vm.runInNewContext(read('store.js'), { require: name => deps[name], Buffer, module: storage });
  const store = storage.exports;
  const config = store.load();
  config.accounts.push({ id: 'off:local', type: 'offline', name: 'Local' });
  config.activeAccount = 'off:local';
  return { root, file, store, config, disk: deps.fs };
}

function copies(file) {
  return fs.readdirSync(path.dirname(file)).filter(n => n.startsWith('.' + path.basename(file) + '.recovery-') && n.endsWith('.bak'))
    .sort().map(n => path.join(path.dirname(file), n));
}
function abandoned(file, bytes) {
  fs.writeFileSync(file + '.tmp', bytes);
  const old = new Date(Date.now() - 300000);
  fs.utimesSync(file + '.tmp', old, old);
}

test('bad config syntax, accounts and instances need consent and an exact private backup', t => {
  const { config, store, file } = fixture(t);
  for (const bad of ['{"accounts":', 'null', '[]', Buffer.from([255]), { accounts: 'secret' },
    { accounts: [null, ...config.accounts] }, { account: { name: 12 } }, { accounts: [{ id: 'foo', name: {} }] },
    { instances: [null] }, { instances: [{ id: '../other', name: 'broken' }] },
    { instances: [{ ...config.instances[0], loaderVersion: '../other' }] },
  ]) {
    const bytes = Buffer.isBuffer(bad) ? bad : Buffer.from(typeof bad === 'string' ? bad : JSON.stringify(bad));
    fs.writeFileSync(file, bytes);
    const safe = store.load();
    assert.equal(store.readOnly, true);
    assert.match(store.warning, /backed up/);
    assert.equal(store.action, 'continue');
    assert.ok(safe.instances.length);
    assert.ok(safe.accounts.every(a => typeof a.name === 'string'));
    if (bad?.accounts?.length === 2) assert.equal(safe.accounts[0].name, 'Local');
    assert.throws(() => store.save(safe), /Continue/);
    assert.ok(fs.readFileSync(file).equals(bytes));
    assert.ok(!fs.existsSync(file + '.tmp'));
    assert.doesNotMatch(store.warning, /secret|Local|private/);
    const copy = copies(file).at(-1);
    assert.deepEqual(fs.readFileSync(copy), bytes);
    assert.equal(fs.statSync(copy).mode & 0o777, fs.statSync(file).mode & 0o777);
    store.resume(safe);
    assert.equal(store.readOnly, false);
    assert.ok(store.load().instances.length);
    assert.ok(fs.readFileSync(copy).equals(bytes));
  }
  assert.equal(copies(file).length, 6);
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), '{"accounts":');
});

test('imported versions with build and preview suffixes remain usable on restart', t => {
  const { config, store } = fixture(t);
  Object.assign(config.instances[0], { mcVersion: '26.3-pre_1', loaderVersion: '0.18.6+build.2' });
  store.save(config);
  assert.equal(store.load().instances[0].mcVersion, '26.3-pre_1');
  assert.equal(store.readOnly, false);
});

test('cosmetic faults only reset damaged fields, preserve the original once and leave saving enabled', t => {
  const { config, store, file } = fixture(t);
  for (const invalid of [{ window: { width: 'number', height: 20, maximized: true } }, { theme: 10 },
    { closeOnLaunch: 'false' }, { look: [] }, { look: { scale: { toString: null }, radius: 5 } }]) {
    const bytes = JSON.stringify({ ...config, ...invalid });
    fs.writeFileSync(file, bytes);
    const out = store.load();
    assert.equal(store.readOnly, false);
    assert.match(store.warning, /reset/);
    assert.equal(out.accounts[0].name, 'Local');
    assert.equal(out.closeOnLaunch, false);
    if (invalid.look?.radius) assert.deepEqual({ ...out.look }, { radius: 5 });
    if (invalid.window) assert.deepEqual({ ...out.window }, { maximized: true });
    const copiesBefore = copies(file);
    store.save(out);
    assert.deepEqual(copies(file), copiesBefore);
    assert.equal(fs.readFileSync(copiesBefore.at(-1), 'utf8'), bytes);
    store.load();
    assert.equal(store.warning, '');
  }
});

test('first saves and abandoned stages are backed up, using the primary whenever present', t => {
  const { file, store, config } = fixture(t);
  const bytes = JSON.stringify(config);
  abandoned(file, bytes);
  assert.equal(store.load().activeAccount, 'off:local');
  assert.match(store.warning, /interrupted/);
  assert.equal(fs.readFileSync(file, 'utf8'), bytes);
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), bytes);
  for (const stale of ['{"name"', Buffer.from([255]), JSON.stringify({ ...config, theme: '#123456' })]) {
    abandoned(file, stale);
    const loaded = store.load();
    assert.equal(loaded.activeAccount, 'off:local');
    assert.equal(loaded.theme, undefined);
    assert.equal(store.readOnly, false);
    assert.equal(fs.existsSync(file + '.tmp'), false);
    assert.deepEqual(fs.readFileSync(copies(file).at(-1)), Buffer.from(stale));
    store.save(loaded);
  }
  fs.unlinkSync(file);
  abandoned(file, '{"name"');
  const safe = store.load();
  assert.throws(() => store.save(safe), /Continue/);
  store.resume(safe);
  assert.equal(fs.readFileSync(copies(file).at(-1), 'utf8'), '{"name"');
});

test('a fresh stage or a live writer keeps ownership, even if the write started long ago', t => {
  const { file, store, config } = fixture(t);
  store.save(config);
  fs.writeFileSync(file + '.tmp', 'fresh');
  assert.equal(store.load().activeAccount, config.activeAccount);
  assert.throws(() => store.save(config), /Reload/);
  assert.ok(store.retryDelay > 0);
  assert.equal(fs.readFileSync(file + '.tmp', 'utf8'), 'fresh');
  const release = require('./recovery').acquire(file);
  abandoned(file, 'still writing');
  store.load();
  assert.equal(store.action, 'reload');
  assert.equal(fs.readFileSync(file + '.tmp', 'utf8'), 'still writing');
  assert.deepEqual(copies(file), []);
  store.retryPending();
  assert.equal(store.readOnly, true);
  release();
  store.retryPending();
  store.save(config);
  assert.equal(store.readOnly, false);
});

test('retry for an older writer only resumes an intact, unchanged primary without user input', t => {
  const { file, store, config } = fixture(t);
  store.save(config);
  fs.writeFileSync(file + '.tmp', 'partial');
  const safe = store.load();
  abandoned(file, 'partial');
  store.save(safe);
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), 'partial');
  fs.writeFileSync(file + '.tmp', 'another');
  store.load();
  fs.writeFileSync(file, '{broken');
  store.retryPending();
  assert.equal(store.readOnly, true);
  assert.match(store.warning, /changed on disk/);
  store.load();
  abandoned(file, 'another');
  assert.equal(store.retryDelay, 0);
  store.retryPending();
  assert.equal(store.readOnly, true);
  assert.equal(fs.readFileSync(file, 'utf8'), '{broken');
  store.load();
  assert.equal(store.action, 'continue');
});

test('failed backup and changed primary never accept an outdated Continue click', t => {
  const { file, store, config } = fixture(t);
  fs.writeFileSync(file, '{bad');
  const fault = t.mock.method(fs, 'copyFileSync', () => { throw failure('ENOSPC'); });
  const safe = store.load();
  assert.equal(store.action, 'reload');
  assert.throws(() => store.resume(safe), /backup/);
  assert.equal(fs.readFileSync(file, 'utf8'), '{bad');
  fault.mock.restore();
  store.load();
  fs.writeFileSync(file, JSON.stringify(config));
  assert.throws(() => store.resume(safe), /changed on disk/);
  assert.equal(store.load().accounts[0].name, 'Local');
  assert.equal(store.readOnly, false);
});

test('config read locks, external edits, failed flush and locked rename keep the last commit', t => {
  const { store, config, file, disk } = fixture(t);
  store.save(config);
  const original = fs.readFileSync(file, 'utf8');
  disk.readFileSync = () => { throw failure('EACCES'); };
  const safe = store.load();
  delete disk.readFileSync;
  assert.throws(() => store.save(safe), /permissions/);
  const loaded = store.load();
  for (const [fn, code] of [['writeFileSync','ENOSPC'],['fsyncSync','EDQUOT'],['renameSync','EBUSY']]) {
    disk[fn] = () => { throw failure(code); };
    assert.throws(() => store.save({ ...loaded, selected: 'other' }), { code });
    delete disk[fn];
    assert.equal(fs.readFileSync(file, 'utf8'), original);
    assert.ok(!fs.existsSync(file + '.tmp'));
  }
  fs.writeFileSync(file, 'external');
  assert.throws(() => store.save(loaded), /changed on disk/);
  assert.equal(fs.readFileSync(file, 'utf8'), 'external');
});

test('rejected settings, account and instance operations never commit through the next resize', t => {
  const { config, store, file, disk } = fixture(t);
  store.save(config);
  const main = read('main.js'), handlers = {};
  const ctx = { config, store, explain, busy: false, installer: { LUA_MC_VERSION: '26.3' },
    stateFor: () => ({}), findInstance: id => config.instances.find(i => i.id === id),
    runningOn: () => false, checkBackup() {}, changingMods: new Set(), pushThemeToGames() {}, fs,
    paths: { instanceDir: id => path.join(path.dirname(file), id) }, ipcMain: { handle(k, fn) { handlers[k] = data => fn({}, data); } } };
  vm.runInNewContext(main.slice(main.indexOf('const accountId ='), main.indexOf('let busy =')) +
    main.slice(main.indexOf('function commitConfig('), main.indexOf("ipcMain.handle('versions:list'")), ctx);
  handlers['instance:create']({ name: 'Other' });
  const saved = JSON.stringify(config);
  disk.renameSync = () => { throw failure('ENOSPC'); };
  for (const action of [() => handlers['instance:save']({ id: 'other', name: 'new', closeOnLaunch: true }),
    () => handlers['instance:select']('glowna'), () => handlers['instance:create']({ name: 'third' }),
    () => handlers['instance:delete']('glowna'), () => ctx.upsertAccount({ name: 'New', type: 'offline' })]) {
    assert.throws(action, /Disk full/);
    assert.equal(JSON.stringify(config), saved);
  }
  delete disk.renameSync;
  ctx.commitConfig({ window: { maximized: true } });
  assert.equal(store.load().instances.length, 2);
  assert.equal(store.load().activeAccount, 'off:local');
});

function assistant(root, onWarning) {
  return createAI({ root, onWarning, docsDir: path.resolve(__dirname, '../resources/docs'),
    safeStorage: { isEncryptionAvailable: () => true, encryptString: s => Buffer.from(s).reverse(),
      decryptString: b => Buffer.from(b).reverse().toString() }, clipboard: { readText: () => 'fixture-secret' } });
}
const mock = { provider: 'custom', base: 'https://test.invalid/v1', model: 'test-model' };
test('malformed AI settings and chats are never rewritten or included in errors', async t => {
  const { root } = fixture(t);
  const ai = assistant(root), dir = path.join(root, 'ai'), settings = path.join(dir,'settings.json');
  fs.mkdirSync(dir);
  for (const text of ['{"fixture-secret":', 'null', '{"provider":"openai","keys":{"bad":{"encrypted":2}}}',
    '{"provider":"openai","keys":{"bad":{"encrypted":"x","limits":{"model":{"context":"invalid"}}}}}']) {
    fs.writeFileSync(settings, text);
    await assert.rejects(ai.configure({ ...mock, action: 'paste' }), /^Error: AI settings are damaged\.[^{}]*$/);
    assert.equal(fs.readFileSync(settings, 'utf8'), text);
  }
  fs.unlinkSync(settings);
  const cfg = await ai.configure({ ...mock, action: 'paste' });
  const file = path.join(dir, require('node:crypto').createHash('sha256').update(cfg.id + '\none').digest('hex') + '.json');
  for (const text of ['[{"fixture-secret":', '{}', '[null]', '[{"id":"test","turns":[]}]',
    '[{"id":"test","turns":[{"role":"user","content":"ok"},{"role":"assistant","content":"ok","model":{}}]}]',
    '[{"id":"test","turns":[{"role":"system","content":"bad"}]}]']) {
    fs.writeFileSync(file, text);
    await assert.rejects(ai.history('one'), /Chat history is damaged/);
    await assert.rejects(ai.remove('one','test'), /Chat history is damaged/);
    assert.equal(fs.readFileSync(file, 'utf8'), text);
  }
});

test('AI write failures keep encrypted settings, prevent sending with a pending save and protect restored history', async t => {
  const { root } = fixture(t);
  const ai = assistant(root), dir = path.join(root, 'ai'), settings = path.join(dir,'settings.json');
  let cfg, sent = 0, replace;
  t.mock.method(global, 'fetch', async url => {
    if (url.endsWith('/models')) return Response.json({ data: [{ id: mock.model }] });
    sent++;
    replace?.();
    return new Response('data: {"choices":[{"delta":{"content":"ok"}}]}\n\ndata: [DONE]\n\n');
  });
  for (const action of ['paste','models','model']) cfg = await ai.configure({ ...mock, action });
  const original = fs.readFileSync(settings, 'utf8');
  assert.ok(!original.includes('fixture-secret'));
  const fault = t.mock.method(fs.promises, 'rename', async () => { throw failure('ENOSPC'); });
  await assert.rejects(ai.configure({ ...mock, action: 'forget' }), /Disk full/);
  fault.mock.restore();
  assert.equal(fs.readFileSync(settings, 'utf8'), original);
  const send = () => ai.send('one', { providerId: cfg.id, model: mock.model, prompt: 'example' }, () => {});
  await send();
  const file = path.join(dir, fs.readdirSync(dir).find(n => n !== 'settings.json'));
  fs.writeFileSync(file + '.tmp', 'partial');
  await assert.rejects(send(), /Another copy/);
  assert.equal(sent, 1);
  assert.equal(fs.readFileSync(file + '.tmp','utf8'), 'partial');
  fs.unlinkSync(file + '.tmp');
  replace = () => fs.writeFileSync(file, '[]');
  await assert.rejects(send(), /changed on disk/);
  assert.equal(fs.readFileSync(file, 'utf8'), '[]');
});

test('transient file locks retry, permanent locks preserve the script, corrupt snapshots are not restored', async t => {
  const { root } = fixture(t), name = 'example.lua';
  await scripts.save(root, name, 'before', true);
  const original = fs.promises.rename;
  let locks = 1;
  const fault = t.mock.method(fs.promises, 'rename', async (src, dest) => {
    if (dest.endsWith(name) && locks-- > 0) throw failure('EPERM');
    return original(src, dest);
  });
  await scripts.save(root, name, 'after', false, 'before');
  locks = 4;
  await assert.rejects(scripts.save(root, name, 'lost', false, 'after'), /permissions/);
  fault.mock.restore();
  assert.equal(fs.readFileSync(path.join(root, 'scripts', name),'utf8'), 'after');
  const [version] = await scripts.history(root, name);
  const dir = path.join(root, '.luancher-history');
  const file = path.join(dir, fs.readdirSync(dir)[0], version.id);
  fs.writeFileSync(file, Buffer.from([255]));
  await assert.rejects(scripts.history(root, name, version.id), /version is damaged/);
  assert.deepEqual(fs.readFileSync(file), Buffer.from([255]));
});


test('AI recovers abandoned settings and chats, but never a live or fresh writer', async t => {
  const { root } = fixture(t), notices = [];
  const ai = assistant(root, notice => notices.push(notice));
  const cfg = await ai.configure({ ...mock, action: 'paste' });
  const dir = path.join(root, 'ai');
  const file = path.join(dir, require('node:crypto').createHash('sha256').update(cfg.id + '\none').digest('hex') + '.json');
  const valid = [{ id: 'keep', turns: [{ role: 'user', content: 'hello' }] }];
  fs.writeFileSync(file, JSON.stringify(valid));
  for (const target of [path.join(dir, 'settings.json'), file]) {
    const bytes = fs.readFileSync(target);
    abandoned(target, 'stale');
    assert.deepEqual((await ai.history('one')).chats, valid);
    assert.deepEqual(fs.readFileSync(target), bytes);
    assert.match(notices.at(-1).message, /backed up/);
    assert.equal(fs.readFileSync(copies(target)[0], 'utf8'), 'stale');
    assert.ok(!fs.existsSync(target + '.tmp'));
    const release = require('./recovery').acquire(target);
    abandoned(target, 'live');
    await assert.rejects(ai.history('one'), /Another copy/);
    assert.equal(fs.readFileSync(target + '.tmp', 'utf8'), 'live');
    release();
    assert.ok((await ai.history('one')).cfg.hasKey);
  }
  await ai.rename('one', 'keep', cfg.id, 'changed');
  assert.equal((await ai.history('one')).chats[0].title, 'changed');
  assert.doesNotMatch(JSON.stringify(notices), /hello|fixture-secret|\.json/);
});

test('one damaged chat does not block the rest and is kept intact in the original backup', async t => {
  const { root } = fixture(t), notes = [];
  const ai = assistant(root, n => notes.push(n));
  const cfg = await ai.configure({ ...mock, action: 'paste' });
  const file = path.join(root,'ai',require('node:crypto').createHash('sha256').update(cfg.id + '\none').digest('hex') + '.json');
  const good = { id: 'good', turns: [{ role: 'user', content: 'test' }] };
  const raw = JSON.stringify([null, { id: 'bad', turns: [] }, good, good]);
  fs.writeFileSync(file, raw);
  assert.deepEqual((await ai.history('one')).chats, [good]);
  assert.match(notes.at(-1).message, /remaining chats/);
  assert.equal(fs.readFileSync(file, 'utf8'), raw);
  await ai.rename('one', 'good', cfg.id, 'Mine');
  assert.equal((await ai.history('one')).chats[0].title, 'Mine');
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), raw);
  assert.equal(copies(file).length, 1);
});

test('unreadable AI settings and histories require a matching click with an unchanged original', async t => {
  const { root } = fixture(t), notes = [];
  const ai = assistant(root, n => notes.push(n));
  const cfg = await ai.configure({ ...mock, action: 'paste' });
  const dir = path.join(root, 'ai');
  for (const name of [require('node:crypto').createHash('sha256').update(cfg.id + '\none').digest('hex') + '.json', 'settings.json']) {
    const file = path.join(dir, name);
    fs.writeFileSync(file, '{broken');
    await assert.rejects(ai.history('one'), /backed up/);
    const note = notes.at(-1);
    assert.equal(note.action, 'continue');
    assert.equal(fs.readFileSync(file, 'utf8'), '{broken');
    await assert.rejects(ai.resume('wrong'), /Reload/);
    fs.writeFileSync(file, 'updated');
    await assert.rejects(ai.resume(note.token, 'one'), /changed on disk/);
    assert.equal(fs.readFileSync(file, 'utf8'), 'updated');
    await assert.rejects(ai.history('one'), /backed up/);
    const validToken = notes.at(-1).token;
    if (name !== 'settings.json') await assert.rejects(ai.resume(validToken, 'different'), /changed on disk/);
    await ai.resume(validToken, 'one');
    assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), '{broken');
    assert.equal(fs.readFileSync(copies(file)[1], 'utf8'), 'updated');
    assert.equal((await ai.history('one')).chats.length, 0);
  }
  assert.equal((await ai.settings()).hasKey, false);
});

test('AI setup recovery retains encrypted profiles for healthy providers', async t => {
  const { root } = fixture(t), events = [];
  const ai = assistant(root, event => events.push(event));
  const cfg = await ai.configure({ ...mock, action: 'paste' });
  const file = path.join(root, 'ai', 'settings.json');
  const data = JSON.parse(fs.readFileSync(file, 'utf8'));
  data.keys.other = null;
  fs.writeFileSync(file, JSON.stringify(data));
  await assert.rejects(ai.settings(), /backed up/);
  await ai.resume(events.at(-1).token);
  const reopened = await ai.configure({ ...mock, action: 'select' });
  assert.equal(reopened.hasKey, true);
  assert.equal(reopened.id, cfg.id);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).keys, { [cfg.id]: data.keys[cfg.id] });
  assert.doesNotMatch(JSON.stringify(events), /fixture-secret|encrypted/);
});

test('storage IPC opens only the private folder and commits only after consent, then reloads external changes', async t => {
  const { root, file, store, config } = fixture(t);
  fs.writeFileSync(file, JSON.stringify({ ...config, accounts: [...config.accounts, null] }));
  const main = read('main.js'), handlers = {}, opened = [];
  const ctx = { config: store.load(), store, explain, busy: false, signingIn: false, backupJob: null, games: new Map(),
    changingMods: new Set(), updating: false, importing: false, shell: { openPath: dir => { opened.push(dir); return ''; } },
    mainHandle: (key, fn) => { handlers[key] = fn; }, paths: { root }, path, stateFor: () => ctx.config,
    scheduleRecovery() { assert.equal(store.retryDelay, 0); } };
  vm.runInNewContext(main.slice(main.indexOf('const accountId ='), main.indexOf('let busy =')) +
    main.slice(main.indexOf("mainHandle('storage:folder'"), main.indexOf('const aiHandle =')), ctx);
  const recover = action => handlers['storage:recover']('config', action);
  await handlers['storage:folder']('../../private');
  await handlers['storage:folder']('ai');
  assert.deepEqual(opened, [root, path.join(root, 'ai')]);
  assert.equal(store.readOnly, true);
  assert.equal(JSON.parse(fs.readFileSync(file)).accounts.length, 2);
  assert.equal((await recover('continue')).accounts.length, 1);
  assert.equal(JSON.parse(fs.readFileSync(file)).accounts.length, 1);
  const notices = [];
  store.onWarning(s => notices.push(s));
  fs.writeFileSync(file, JSON.stringify({ ...config, theme: '#123456' }));
  assert.throws(() => store.save(ctx.config), /Reload/);
  assert.match(notices[0], /Reload/);
  assert.equal((await recover('reload')).theme, '#123456');
  assert.equal(store.readOnly, false);
});

test('a known crashed writer releases even a recent stage while a recent live marker stays protected', t => {
  const { file, config, store } = fixture(t);
  store.save(config);
  fs.writeFileSync(file + '.writer', '9999');
  fs.writeFileSync(file + '.tmp', 'partial');
  const check = t.mock.method(process, 'kill', (pid, signal) => {
    assert.equal(pid, 9999);
    assert.equal(signal, 0);
    throw failure('ESRCH');
  });
  assert.equal(store.load().activeAccount, config.activeAccount);
  check.mock.restore();
  assert.equal(store.readOnly, false);
  assert.ok(!fs.existsSync(file + '.writer'));
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), 'partial');
});

test('200 percent appearance survives a restart and does not trigger recovery', t => {
  const { file, config, store } = fixture(t);
  config.look = { scale: 200 };
  store.save(config);
  assert.equal(store.load().look.scale, 200);
  assert.equal(copies(file).length, 0);
});

test('a stale marker with a reused live PID only yields when the stage is also idle', t => {
  const { file, config, store } = fixture(t);
  store.save(config);
  const marker = file + '.writer';
  const old = new Date(Date.now() - 300000);
  const foreign = process.ppid;
  assert.ok(foreign > 0 && foreign !== process.pid);
  const live = t.mock.method(process, 'kill', (pid, signal) => {
    assert.equal(pid, foreign);
    assert.equal(signal, 0);
    return true;
  });
  const abandonedMarker = () => {
    fs.writeFileSync(marker, String(foreign));
    fs.utimesSync(marker, old, old);
  };
  abandonedMarker();
  fs.writeFileSync(file + '.tmp', 'in progress');
  assert.equal(store.load().activeAccount, config.activeAccount);
  assert.equal(store.readOnly, true);
  assert.equal(fs.readFileSync(file + '.tmp', 'utf8'), 'in progress');
  assert.equal(fs.readFileSync(marker, 'utf8'), String(foreign));
  abandoned(file, 'interrupted');
  store.retryPending();
  assert.equal(store.readOnly, false);
  assert.equal(fs.readFileSync(copies(file)[0], 'utf8'), 'interrupted');
  abandonedMarker();
  store.save(config);
  assert.equal(fs.existsSync(marker), false);
  assert.ok(live.mock.callCount() >= 1);
});
