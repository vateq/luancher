'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const zlib = require('node:zlib');
const crypto = require('node:crypto');
const { exportBackup } = require('./backup');
const { importInstance } = require('./instance-import');

async function fixture(t) {
  const root = await fs.mkdtemp(path.resolve('.luancher-import-'));
  t.after(async () => {
    if (path.dirname(root) === process.cwd() && path.basename(root).startsWith('.luancher-import-')) {
      await fs.rm(root, { recursive: true, force: true });
    }
  });
  const instances = path.join(root, 'instances'), published = [], controller = new AbortController();
  const options = { instances, signal: controller.signal, defaults: {}, slug: s => s.toLowerCase(), taken: id => id === 'import-test',
    commit: item => published.push(item), fetcher: () => assert.fail('Unexpected request') };
  await fs.mkdir(path.join(instances, 'import-test-2'), { recursive: true });
  await fs.writeFile(path.join(instances, 'import-test-2/keep'), 'old');
  return { root, instances, controller, published, options };
}

test('restore copies the actual export into a fresh instance, preserves loader and rejects an incomplete backup', async t => {
  const { root, instances, options, published } = await fixture(t);
  const instance = { id: 'one', name: 'Test', mcVersion: '26.3', loader: 'fabric', loaderVersion: '0.18.6', memoryMb: 5120 };
  await fs.mkdir(path.join(instances, 'one/saves/example'), { recursive: true });
  await fs.writeFile(path.join(instances, 'one/saves/example/level.dat'), 'world');
  const { folder } = await exportBackup({ ...options, instance, parent: root });
  const run = () => importInstance({ ...options, kind: 'restore', source: folder });
  const marker = path.join(folder, 'INCOMPLETE');
  await fs.writeFile(marker, '');
  await assert.rejects(run(), /INCOMPLETE/);
  await fs.unlink(marker);
  const first = await run(), second = await run();
  assert.deepEqual(published, [first, second]);
  assert.equal(first.id, 'import-test-3');
  assert.equal(second.id, 'import-test-4');
  assert.equal(first.mcVersion, instance.mcVersion);
  assert.equal(first.loaderVersion, instance.loaderVersion);
  assert.equal(first.loader, 'fabric');
  assert.equal(first.memoryMb, 5120);
  assert.equal(await fs.readFile(path.join(instances, first.id, 'saves/example/level.dat'), 'utf8'), 'world');
  assert.equal(await fs.readFile(path.join(instances, 'import-test-2/keep'), 'utf8'), 'old');
  await fs.writeFile(path.join(folder, 'game/saves/example/level.dat'), 'shortened');
  await assert.rejects(run(), /Incomplete/);
  await fs.writeFile(path.join(folder, 'instance.json'), '{"loader":"../"}');
  await assert.rejects(run(), /backup folder/);
  assert.equal(published.length, 2);
});

// Tiny, deterministic ZIPs made in memory. All HTTP responses are injected.
function archive(entries) {
  const local = [], central = [];
  let pos = 0;
  for (const [name, content, attr = 0, stored = false, corrupt = false] of entries) {
    const n = Buffer.from(name), raw = Buffer.from(content);
    const data = stored ? raw : zlib.deflateRawSync(raw);
    const h = Buffer.alloc(30), cd = Buffer.alloc(46);
    h.writeUInt32LE(0x04034b50);
    h.writeUInt16LE(20, 4);
    h.writeUInt16LE(stored ? 0 : 8, 8);
    h.writeUInt32LE(corrupt ? 0 : zlib.crc32(raw), 14);
    h.writeUInt32LE(data.length, 18);
    h.writeUInt32LE(raw.length, 22);
    h.writeUInt16LE(n.length, 26);
    cd.writeUInt32LE(0x02014b50);
    h.copy(cd, 6, 4);
    cd.writeUInt32LE(attr, 38);
    cd.writeUInt32LE(pos, 42);
    local.push(h, n, data);
    pos += h.length + n.length + data.length;
    central.push(cd, n);
  }
  const end = Buffer.alloc(22), table = Buffer.concat(central);
  end.writeUInt32LE(0x06054b50);
  end.writeUInt16LE(entries.length, 8);
  end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(table.length, 12);
  end.writeUInt32LE(pos, 16);
  return Buffer.concat([...local, table, end]);
}

const file = Buffer.from('mock mod');
const hash = type => crypto.createHash(type).update(file).digest('hex');
const entry = { path: 'mods/fabric-api-1.jar', hashes: { sha1: hash('sha1'), sha512: hash('sha512') },
  fileSize: file.length, downloads: ['https://cdn.modrinth.com/data/project/file.jar'] };
const pack = { name: 'Test', game: 'minecraft', formatVersion: 1, versionId: 'v1',
  dependencies: { minecraft: '26.3', 'fabric-loader': '0.18.6' }, files: [entry] };
async function setup(t) {
  const context = await fixture(t);
  const source = path.join(context.root, 'test.mrpack');
  const run = async (data, entries = [], options = {}) => {
    await fs.writeFile(source, archive([['modrinth.index.json', JSON.stringify(data)], ...entries]));
    return importInstance({ ...context.options, kind: 'mrpack', source, ...options });
  };
  return { ...context, run };
}

test('mrpack checks both hashes, applies client overrides and skips server and optional files', async t => {
  const { run, instances, published } = await setup(t);
  const progress = [], urls = [];
  const result = await run({ ...pack, files: [entry, { env: { client: 'unsupported' }, path: 'mods/server.jar' },
    { env: { client: 'optional' }, path: 'mods/optional.jar' }] },
  [['overrides/config/new.txt', 'generic'], ['client-overrides/config/new.txt', 'client'],
    ['server-overrides/server.txt', 'unused'], ['overrides/options.txt', 'game', 0, true]],
  { fetcher: async (url, opts) => { urls.push(url); assert.equal(opts.redirect, 'manual'); return new Response(file); },
    progress: p => progress.push(p) });
  assert.equal(result.loaderVersion, '0.18.6');
  assert.equal(result.packApi.sha1, hash('sha1'));
  assert.deepEqual(published, [result]);
  assert.deepEqual(urls, entry.downloads);
  assert.equal(progress.at(-1).done, progress.at(-1).total);
  const dir = path.join(instances, result.id);
  assert.deepEqual((await fs.readdir(dir)).sort(), ['config', 'mods', 'options.txt']);
  assert.deepEqual(await fs.readFile(path.join(dir, entry.path)), file);
  assert.equal(await fs.readFile(path.join(dir, 'config/new.txt'), 'utf8'), 'client');
});

test('mrpack rejects untrusted hosts, redirect targets, bad digests, collisions, links, traversal and bad CRC', async t => {
  const { run, instances, published } = await setup(t);
  const index = change => ({ ...pack, files: [{ ...entry, ...change }] });
  for (const path of ['../test', 'dir\\evil', '/abs', 'C:/outside', 'mods/CON.jar', 'a:stream', 'dir./test', 'luancher-bridge.json']) {
    await assert.rejects(run({ ...pack, files: [] }, [['overrides/' + path, 'bad']]), /without links/);
    await assert.rejects(run(index({ path })), /without links/);
  }
  for (const url of ['http://cdn.modrinth.com/file', 'https://cdn.modrinth.com.evil.test/a', 'https://user@github.com/x',
    'https://127.0.0.1/x', 'https://github.com:1234/x']) {
    await assert.rejects(run(index({ downloads: [url] })), /host/);
  }
  await assert.rejects(run(pack, [], { fetcher: async () => Response.redirect('https://untrusted.invalid', 302) }), /host/);
  const mock = { fetcher: async () => new Response(file) };
  await assert.rejects(run(index({ hashes: { ...entry.hashes, sha1: [entry.hashes.sha1] } })), /Invalid/);
  await assert.rejects(run(index({ fileSize: 1024 ** 3 + 1 })), /1 GiB/);
  await assert.rejects(run({ ...pack, files: Array.from({ length: 9 }, (_, i) =>
    ({ ...entry, path: 'mods/file' + i + '.jar', fileSize: 1024 ** 3 })) }), /8 GiB/);
  await assert.rejects(run({ ...pack, dependencies: { minecraft: '26.3', 'fabric-loader': '' } }), /Invalid/);
  await assert.rejects(run(index({ fileSize: file.length - 1 }), [], mock), /Checksum/);
  for (const [key, hash] of Object.entries(entry.hashes)) {
    await assert.rejects(run(index({ hashes: { ...entry.hashes, [key]: '0'.repeat(hash.length) } }), [], mock), /Checksum/);
  }
  await assert.rejects(run(pack, [['overrides/bad', 'bad', 0xa0000000]]), /Invalid/);
  await assert.rejects(run(pack, [['overrides/' + entry.path.toUpperCase(), 'bad']]), /Invalid/);
  await assert.rejects(run(pack, [['overrides/config/bad', 'bad', 0, false, true]], mock), /Checksum/);
  await assert.rejects(run({ ...pack, dependencies: { minecraft: '1.21', forge: '1' } }), /Fabric/);
  assert.deepEqual(published, []);
  assert.deepEqual(await fs.readdir(instances), ['import-test-2']);
});

test('mrpack follows signed release redirects, keeps the index strict and still checks the final bytes', async t => {
  const { run } = await setup(t);
  const github = 'https://github.com/x/y/releases/download/v1/mod.jar';
  const index = url => ({ ...pack, files: [{ ...entry, downloads: [url] }] });
  const redirect = (to, bytes = file) => ({ fetcher: async (url, opts) => {
    assert.equal(opts.credentials, 'omit');
    assert.equal(opts.redirect, 'manual');
    return url === to ? new Response(bytes) : Response.redirect(to, 302);
  } });
  for (const [from, to] of [
    [github, 'https://objects.githubusercontent.com/abc?signature=123'],
    [github, 'https://release-assets.githubusercontent.com/asset'],
    ['https://gitlab.com/release', 'https://uploads.gitlab.com/files/1'],
    [entry.downloads[0], 'https://cdn-raw.modrinth.com/data/file'],
  ]) {
    await assert.rejects(run(index(to)), /host/);
    await run(index(from), [], redirect(to));
  }
  for (const to of ['https://objects.githubusercontent.com.example.org/file', 'https://evilgithubusercontent.com/a',
    'http://objects.githubusercontent.com/abc', 'https://x@objects.githubusercontent.com/a', 'https://127.0.0.1/']) {
    await assert.rejects(run(index(github), [], redirect(to)), /host/);
  }
  await assert.rejects(run(index(github), [], redirect('https://objects.githubusercontent.com/a', Buffer.alloc(file.length))), /Checksum/);
});

test('mrpack cancellation and a failed config commit clean up only the fresh instance', async t => {
  const { run, controller, published, instances } = await setup(t);
  await assert.rejects(run(pack, [], { fetcher: async () => new Response(file), commit: () => { throw Error('disk full'); } }), /disk full/);
  await assert.rejects(run(pack, [], { fetcher: async () => { controller.abort(); return new Response(file); } }), { name: 'AbortError' });
  assert.deepEqual(await fs.readdir(instances), ['import-test-2']);
  assert.deepEqual(published, []);
});

test('mrpack handles offline, rate limits, a second mirror and cancellation in the middle of a download', async t => {
  const { run, instances, controller, published } = await setup(t);
  await assert.rejects(run(pack, [], { fetcher: async () => { throw Error('private details'); } }), /internet/);
  await assert.rejects(run(pack, [], { fetcher: async () => new Response(null, { status: 429 }) }), /unavailable/);
  const urls = [];
  const vanilla = await run({ ...pack, dependencies: { minecraft: '1.21' },
    files: [{ ...entry, path: 'resourcepacks/test.zip', downloads: ['https://github.com/x/y', ...entry.downloads] }] }, [],
  { fetcher: async url => { urls.push(url); return urls.length === 1 ? new Response(null, { status: 404 }) : new Response(file); } });
  assert.equal(vanilla.loader, 'vanilla');
  assert.equal(urls.length, 2);
  const started = Promise.withResolvers();
  const pending = run(pack, [], { fetcher: async (_, { signal }) => new Response(new ReadableStream({
    start(stream) {
      stream.enqueue(file.subarray(0, 1));
      signal.addEventListener('abort', () => stream.error(signal.reason), { once: true });
    },
    pull() { started.resolve(); },
  })) });
  await started.promise;
  controller.abort();
  await assert.rejects(pending, { name: 'AbortError' });
  assert.deepEqual(published, [vanilla]);
  assert.deepEqual((await fs.readdir(instances)).sort(), ['import-test-2', vanilla.id]);
});

test('preload and main import only the picker result, keep the current selection and roll back a failed save', async t => {
  const { root, instances } = await fixture(t);
  const vm = require('node:vm');
  const handlers = {}, events = {}, saved = [], progress = [];
  const webContents = { mainFrame: {} }, event = { sender: webContents, senderFrame: webContents.mainFrame };
  const chosen = path.join(root, 'pack.mrpack');
  await fs.writeFile(chosen, archive([
    ['modrinth.index.json', JSON.stringify({ ...pack, files: [] })], ['overrides/options.txt', 'ok'],
  ]));
  const config = { instances: [{ id: 'import-test', name: 'Test' }], selected: 'import-test' };
  const choice = { canceled: true, filePaths: [chosen] };
  const store = { DEFAULT_INSTANCE: { memoryMb: 4096 }, slug: name => name.toLowerCase(), save: data => saved.push(data) };
  const main = await fs.readFile(path.join(__dirname, 'main.js'), 'utf8');
  vm.runInNewContext([
    main.slice(main.indexOf('let updating ='), main.indexOf('function send(channel,')),
    main.slice(main.indexOf('function mainHandle('), main.indexOf('const aiHandle =')),
    main.slice(main.indexOf("mainHandle('backup:cancel'"), main.indexOf("mainHandle('memory:get'")),
  ].join('\n'), {
    config, win: { webContents }, busy: false, AbortController, store, paths: { instances }, importInstance,
    send: (key, payload) => events[key](event, payload), ipcMain: { handle: (name, fn) => { handlers[name] = fn; } },
    explain: e => e, dialog: { showOpenDialog: async () => choice },
  });
  let api;
  const ipcRenderer = { invoke: (key, ...args) => handlers[key](event, ...args), on: (key, fn) => { events[key] = fn; } };
  const contextBridge = { exposeInMainWorld: (_, impl) => { api = impl; } };
  const preload = await fs.readFile(path.join(__dirname, 'preload.js'), 'utf8');
  vm.runInNewContext(preload, { require: () => ({ contextBridge, ipcRenderer }) });
  api.on('instance:progress', p => progress.push(p));
  assert.throws(() => handlers['instance:import']({ ...event, senderFrame: {} }, 'mrpack'), /Access denied/);
  await assert.rejects(api.importInstance('arbitrary'), /Access denied/);
  assert.equal(await api.importInstance('mrpack'), null);
  choice.canceled = false;
  const started = api.importInstance('mrpack', 'ignored.mrpack');
  await assert.rejects(api.importInstance('restore'), /progress/);
  assert.equal(await started, 'import-test-3');
  assert.equal(config.selected, 'import-test');
  assert.equal(config.instances[1].name, 'Test (2)');
  assert.equal(config.instances[1].memoryMb, 4096);
  assert.equal(saved.length, 1);
  assert.equal(progress.at(-1).done, 2);
  store.save = () => { throw Error('failed save'); };
  await assert.rejects(api.importInstance('mrpack'), /failed save/);
  assert.equal(config.instances.length, 2);
  assert.deepEqual((await fs.readdir(instances)).sort(), ['import-test-2', 'import-test-3']);
});
