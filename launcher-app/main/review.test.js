'use strict';
// Exercise the real file queue and previews in a detached DOM, without Electron.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const vm = require('node:vm');
const { JSDOM } = require('jsdom');
const files = require('./script-files');
const ui = name => require('node:fs').readFileSync(path.resolve(__dirname, '../ui', name), 'utf8');
const name = 'nested/test.lua';
const original = 'local n = 1\r\nprint(n)\r\n';
async function temp(t) {
  const root = await fs.mkdtemp(path.resolve('.luancher-revisions-'));
  t.after(async () => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-revisions-\w+$/);
    await fs.rm(root, { recursive: true, force: true });
  });
  const file = path.join(root, 'scripts', name);
  await files.save(root, name, original, true);
  return { root, file, read: () => fs.readFile(file, 'utf8') };
}

test('version limit, concurrent conditional saves, isolated paths and byte-exact snapshots', async t => {
  const { root, read } = await temp(t);
  const versions = () => files.history(root, name);
  assert.deepEqual(await versions(), []);
  await files.save(root, name, original, false, original);
  assert.deepEqual(await versions(), []);
  const [a, b] = await Promise.allSettled(['first', 'second'].map(v => files.save(root, name, v, false, original)));
  assert.equal(a.status, 'fulfilled');
  assert.match(b.reason.message, /changed on disk/);
  const first = (await versions())[0];
  assert.equal(await files.history(root, name, first.id), original);
  await assert.rejects(files.history(root, name, '../other.bak'), /Version unavailable/);
  await assert.rejects(files.history(root, 'other.lua', first.id), /Version unavailable/);
  await assert.rejects(files.save(root, '../elsewhere.lua', 'test', true), /local files/);
  for (let n = 0; n < 24; n++) await files.save(root, name, 'revision ' + n, false);
  assert.equal(await read(), 'revision 23');
  const list = await versions();
  assert.equal(list.length, 20);
  assert.ok(list.every((v, i) => !i || v.time < list[i - 1].time));
  assert.equal(await files.history(root, name, list[0].id), 'revision 22');
  assert.equal(await files.history(root, name, list.at(-1).id), 'revision 3');
  await assert.rejects(files.history(root, name, first.id), /Version unavailable/);
  assert.deepEqual(await fs.readdir(path.join(root, 'scripts')), ['nested']);
  const [dir] = await fs.readdir(path.join(root, '.luancher-history'));
  assert.equal((await fs.readdir(path.join(root, '.luancher-history', dir))).length, 20);
});

test('failure writing a snapshot or replacing the script leaves original data and history intact', async t => {
  const { root, file, read } = await temp(t);
  await files.save(root, name, 'saved', false, original);
  const existing = await files.history(root, name);
  for (const stage of ['snapshot', 'script']) {
    const rename = fs.rename;
    const fault = t.mock.method(fs, 'rename', async (src, dest) => {
      if (stage === 'snapshot' ? dest.endsWith('.bak') : dest === file) {
        throw Object.assign(new Error(), { code: 'ENOSPC' });
      }
      return rename(src, dest);
    });
    await assert.rejects(files.save(root, name, 'unsaved', false, 'saved'), /Disk full/);
    fault.mock.restore();
    assert.equal(await read(), 'saved');
    assert.deepEqual(await files.history(root, name), existing);
    assert.equal(await files.history(root, name, existing[0].id), original);
    assert.deepEqual(await fs.readdir(path.dirname(file)), ['test.lua']);
  }
  await fs.unlink(file);
  await assert.rejects(files.save(root, name, 'stale', false, 'saved'), /changed on disk/);
  await assert.rejects(read(), { code: 'ENOENT' });
});

test('diff handles inserted and deleted lines, line endings and bounded large replacements', () => {
  const scope = {};
  vm.runInNewContext(ui('script-review.js').split('(() => {')[0], scope);
  const diff = scope.scriptDiff('same\nold\nsame\nlost\nend', 'same\nnew\nsame\nend');
  assert.equal(diff.added, 1);
  assert.equal(diff.removed, 2);
  assert.match(diff.groups.find(g => g.sign === '+').text, /new/);
  assert.equal(scope.scriptDiff('a', 'a\n').removed, 1);
  assert.equal(scope.scriptDiff('a\r\n', 'a\n').added, 1);
  assert.equal(scope.scriptDiff('', '').removed, 0);
  const large = scope.scriptDiff('a\n'.repeat(5000), 'b\n'.repeat(5000));
  assert.equal(large.removed, 5000);
  assert.equal(large.added, 5000);
});

async function view(t) {
  const { root, file, read } = await temp(t);
  const { window } = new JSDOM(ui('index.html'), { runScripts: 'outside-only' });
  t.after(() => window.close());
  const $ = id => window.document.getElementById(id);
  const toasts = [];
  const writes = [];
  const api = {
    scriptHistory: (id, file, version) => files.history(root, file, version),
    writeScript: (id, file, text, create, base) => {
      assert.equal(id, 'one');
      writes.push(text);
      return files.save(root, file, text, create, base);
    },
  };
  Object.assign(window, {
    api, $, current: { id: 'one' }, script: { name, base: original }, langOf: () => 'lua', T: s => s,
    el: (tag, cls, text) => {
      const e = window.document.createElement(tag);
      if (cls) e.className = cls;
      if (text) e.textContent = text;
      return e;
    },
    toast: (...args) => toasts.push(args), errText: e => e.message,
    openScript: async () => { window.script = { name, base: await read() }; window.scriptReview.refresh(); },
  });
  const app = ui('app.js');
  window.eval(app.slice(app.indexOf('function dialog('), app.indexOf('const fmtGb')) +
    app.slice(app.indexOf('function scriptLineEndings('), app.indexOf('async function runScript()')) + ui('script-review.js'));
  const ready = async () => {
    for (let n = 0; n < 150 && ($('modal').hidden || $('modalOk').disabled); n++) await new Promise(r => setTimeout(r, 5));
    assert.equal($('modal').hidden, false);
    assert.equal($('modalOk').disabled, false);
  };
  const submit = () => $('modalForm').onsubmit({ preventDefault() {} });
  return { $, window, root, file, read, writes, toasts, ready, submit };
}

test('AI edit previews literal code, cancels cleanly, saves on approval, supports one-click undo and history restore', async t => {
  const { $, window, read, writes, ready, submit, toasts } = await view(t);
  const next = 'local n = 2\nprint("<img>")\n';
  const review = () => window.scriptReview.edit(next);
  const cancelled = review();
  await ready();
  const diff = $('modalFields').querySelector('pre');
  assert.match(diff.textContent, /<img>/);
  assert.equal(diff.querySelector('img'), null);
  assert.equal(writes.length, 0);
  $('modalCancel').onclick();
  await cancelled;
  assert.equal(writes.length, 0);
  const accepted = review();
  await ready();
  await submit();
  await accepted;
  const saved = next.replaceAll('\n', '\r\n');
  assert.equal(await read(), saved);
  assert.equal($('scriptUndoBtn').hidden, false);
  const oldAction = toasts.at(-1)[2];
  await $('scriptUndoBtn').onclick();
  assert.equal(await read(), original);
  await oldAction.run();
  assert.equal(writes.length, 2);
  const restore = $('scriptHistoryBtn').onclick();
  await ready();
  assert.equal($('modalFields').querySelectorAll('option').length, 2);
  assert.match($('modalFields').querySelector('pre').textContent, /local n = 2/);
  assert.equal(await read(), original);
  await submit();
  await restore;
  assert.equal(await read(), saved);
  await toasts.at(-1)[2].run();
  assert.equal(await read(), original);
});

test('external edits, dirty buffers and instance changes cannot be overwritten by review or undo', async t => {
  const { window, ready, submit, read, file, writes, $, toasts } = await view(t);
  window.script.dirty = true;
  await assert.rejects(window.scriptReview.edit('print(1)'), /Save your edits/);
  window.script.dirty = false;
  const stale = window.scriptReview.edit('print(1)');
  await ready();
  window.current.id = 'two';
  await submit();
  assert.match($('modalError').textContent, /changed/);
  $('modalCancel').onclick();
  await stale;
  assert.equal(writes.length, 0);
  window.current.id = 'one';
  const review = window.scriptReview.edit('print(2)');
  await ready();
  await fs.writeFile(file, 'newer');
  await submit();
  await assert.rejects(review, /changed on disk/);
  assert.equal(await read(), 'newer');
  window.script.base = 'newer';
  const valid = window.scriptReview.edit('print(3)');
  await ready();
  await submit();
  await valid;
  await fs.writeFile(file, 'external');
  await toasts.at(-1)[2].run();
  assert.equal(await read(), 'external');
  assert.match(toasts.at(-1)[0], /changed on disk/);
});

test('editor saves use the loaded bytes, preserve CRLF, and offer an exclusive copy on conflict', async t => {
  const { root, file, read } = await temp(t);
  const app = ui('app.js');
  const src = app.slice(app.indexOf('async function saveScript()'), app.indexOf('async function runScript()'));
  const api = { writeScript: (id, name, bytes, create, base) => files.save(root, name, bytes, create, base) };
  const notices = [];
  let opened;
  const state = {
    api, script: { name, base: original, dirty: true }, current: { id: 'one' },
    editor: { value: 'print(1)\n' }, markDirty() {}, $: () => ({}), bridgeUp: false, errText: e => e.message,
    SCRIPT_EXT: /\.lua$/i, toast: (...args) => notices.push(args), scriptFiles: [{ name: 'test-copy.lua' }],
    prompt: async opts => {
      assert.ok(opts.validate(opts.value));
      assert.ok(opts.validate('../test.lua'));
      assert.equal(opts.validate('my-copy.lua'), null);
      return 'my-copy.lua';
    },
    loadScripts: async () => {}, openScript: async copy => { opened = copy; },
  };
  vm.runInNewContext(src, state);
  assert.equal(await state.saveScript(), true);
  assert.equal(await read(), 'print(1)\r\n');
  state.script.dirty = true;
  state.editor.value = 'print(2)\n';
  await fs.writeFile(file, 'changed elsewhere');
  assert.equal(await state.saveScript(), false);
  assert.equal(state.script.dirty, true);
  assert.equal(await read(), 'changed elsewhere');
  await notices.at(-1)[2].run();
  assert.equal(opened, 'my-copy.lua');
  assert.equal(await fs.readFile(path.join(root, 'scripts', opened), 'utf8'), 'print(2)\r\n');
  assert.equal(await read(), 'changed elsewhere');
});

for (const undo of [false, true]) test((undo ? 'Undo' : 'Save') + ' followed by typing during reload keeps the next Save valid', async t => {
  const { window, ready, submit, read, $, toasts } = await view(t);
  const started = Promise.withResolvers(), resume = Promise.withResolvers();
  const next = 'print(3)\r\n';
  const review = async () => {
    const accept = window.scriptReview.edit(next);
    await ready();
    await submit();
    await accept;
  };
  if (undo) await review();
  const app = ui('app.js');
  window.api.readScript = async () => {
    const data = await read();
    started.resolve();
    await resume.promise;
    return data;
  };
  Object.assign(window, { call: (fn, ...args) => fn(...args), editor: {}, bridgeUp: false, markDirty() {} });
  window.eval(app.slice(app.indexOf('let readSerial ='), app.indexOf('async function runScript()')) +
    '\nwindow.openScript = openScript;');
  const work = undo ? $('scriptUndoBtn').onclick() : review();
  await started.promise;
  window.editor.value = 'print(4)\n';
  Object.assign(window.script, { dirty: true, revision: 1 });
  resume.resolve();
  await work;
  assert.equal(await read(), undo ? original : next);
  assert.equal(window.script.dirty, true);
  assert.equal(await window.saveScript(), true, toasts.at(-1)?.[0]);
  assert.equal(await read(), 'print(4)\r\n');
});
