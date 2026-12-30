'use strict';
// node tools/test_docs.js with jsdom available. No Electron, browser, network or game.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { JSDOM } = require('jsdom');
const read = file => fs.readFileSync(path.resolve(__dirname, '../launcher-app', file), 'utf8');
const model = JSON.parse(read('resources/docs/api.json'));
const dom = new JSDOM(read('ui/index.html'), { url: 'https://docs.invalid', runScripts: 'outside-only' });
const w = dom.window, d = w.document;
const $ = id => d.getElementById(id);
const one = sel => d.querySelector(sel);
const el = (tag, cls, text) => {
  const node = d.createElement(tag);
  if (cls) node.className = cls;
  if (text) node.textContent = text;
  return node;
};
w.HTMLElement.prototype.scrollIntoView = () => {};
for (const name of ['lua-editor', 'markdown', 'docs-view']) w.eval(read('ui/' + name + '.js'));
const notices = [], calls = [];
let copied, last, cleared, online = true, error = false, pid = 12;
const submissions = [], resets = [];
let games = [{ pid: 12, player: 'A' }, { pid: 15, player: 'B' }];
const bridge = {
  async list() { return games.slice(); },
  async logs(id, since, pid) {
    calls.push([id, since, pid]);
    if (since !== 9) return { next: since || 9, entries: [] };
    return { next: 11, entries: [
      { source: 'other.lua', text: 'irrelevant', level: 'error' },
      { source: 'console', text: error ? 'console:1: syntax error' : '42', level: error ? 'error' : 'info' },
    ] };
  },
  async eval(...args) { submissions.push(args); last = args; return { ok: true }; },
  async reset(...args) { cleared = args; resets.push(args); },
};
let sharedDocument = read('resources/docs/LUA-API.md');
const api = { bridge, docs: { api: async () => model, get: async () => { if (!sharedDocument) throw new Error('Missing document'); return sharedDocument; } }, copy: async t => { copied = t; } };
const load = w.createDocsView({ api, $, el, icon: () => el('span'), toast: s => notices.push(s), errText: e => e.message,
  isActive: () => true, game: () => ({ id: 'my-instance', pid, up: online }) });
const key = (node, k, options = {}) => node.dispatchEvent(new w.KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true, ...options }));
const search = query => {
  $('docSearch').value = query;
  $('docSearch').oninput();
  key($('docSearch'), 'Enter');
};
const cmd = label => [...d.querySelectorAll('#docRef button')].find(b => b.textContent === label);
const choose = (id, value) => { $(id).value = value; $(id).onchange(); };
async function main() {
  assert.deepEqual(require('./test_docs_search')(), []);
  const md = w.renderMarkdown('# One\n# One\n[x](#one) [bad](#a"focus="a) `<b>`');
  assert.deepEqual(Array.from(md.toc, h => h.id), ['one', 'one-1']);
  assert(md.html.includes('data-anchor="one"') && !md.html.includes('data-anchor="a"') && md.html.includes('&lt;b&gt;'));
  await Promise.all([load(), load()]);
  assert(one('.ref-card'), $('docRef').textContent);
  assert(d.querySelectorAll('.doc-item').length <= 60);
  key(d, 'f', { ctrlKey: true });
  assert.equal(d.activeElement, $('docSearch'));
  search('PakcetService creat');
  assert.match(one('.ref-sig').textContent, /PacketService.Create/);
  cmd('☆ Favorite').click();
  assert.match(w.localStorage.getItem('docs.favorites'), /PacketService.Create/);
  cmd('Edit').click();
  const ta = one('.ref-edit');
  ta.value = 'print(42)';
  ta.oninput();
  cmd('Done').click();
  await cmd('Copy').onclick();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(copied, 'print(42)');
  online = false;
  await cmd('Execute').onclick();
  assert.match(one('.doc-error').textContent, /Lua-enabled/);
  online = true;
  pid = null;
  await cmd('Execute').onclick();
  assert.match(one('.doc-error').textContent, /Select a game/);
  pid = 1234;
  await cmd('Execute').onclick();
  assert.match(one('.doc-error').textContent, /No connected game/);
  assert.equal(submissions.length, 0);
  pid = null;
  const second = games.pop();
  await cmd('Execute').onclick();
  games.push(second);
  pid = 12;
  assert.deepEqual(last, ['my-instance', 'print(42)', 12]);
  assert.equal(one('.doc-output').textContent, '42');
  assert.deepEqual(calls[0], ['my-instance', 0, 12]);
  cmd('Enum.PacketDirection').click();
  assert.match(one('.ref-sig').textContent, /Enum.PacketDirection/);
  key(d, 'ArrowLeft', { altKey: true });
  assert.equal(one('.ref-edit').value, 'print(42)');
  error = true;
  await cmd('Execute').onclick();
  assert.match(one('.doc-error').textContent, /syntax error/);
  cmd('Restore').click();
  assert.match(one('.ref-edit').value, /set_carried_item/);
  choose('docList', 'favorites');
  assert.equal(d.querySelectorAll('.doc-item').length, 1);
  choose('docList', 'recent');
  assert.match(one('.doc-item').textContent, /Create/);
  choose('docList', '');
  search('damage');
  choose('docKind', 'event');
  assert.match(one('.ref-sig').textContent, /OnDamage:Connect/);
  key($('docSearch'), 'ArrowDown');
  key($('docSearch'), 'Enter');
  assert.match(one('.ref-sig').textContent, /PlayerService.OnDamage/);
  choose('docKind', 'enum');
  search('Enum.Items.Diamond_Sword');
  assert.equal(one('.ref-sig').textContent, 'Enum.Items');
  await cmd('Diamond_Sword').onclick();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(copied, 'Enum.Items.Diamond_Sword');
  search('Enum.Items.Diamnod_Sword');
  assert(cmd('Diamond_Sword'), 'Typo in a fully qualified registry member');
  search('Enum.BodyPart');
  for (const part of Object.keys(model.enumMembers.BodyPart)) assert(cmd(part), part);
  choose('docKind', 'method');
  search('Signal.new');
  assert.match(one('.ref-sig').textContent, /^Signal\.new\(/);
  choose('docKind', 'library');
  search('Timers.After');
  assert.match(one('.ref-edit').value, /require\("timers"\)/);
  for (const lib of model.libraries) {
    search(lib.name);
    assert.equal(d.querySelectorAll('.doc-functions button').length, lib.items.length, lib.name);
  }
  search('panels');
  $('docRef').scrollTop = 320;
  $('docToc').scrollTop = 45;
  one('.doc-functions button').click();
  assert.match(one('.ref-edit').value, /require\("panels"\)/);
  assert(d.querySelectorAll('.doc-item').length <= 60);
  $('docBack').click();
  assert.equal($('docRef').scrollTop, 320);
  assert.equal($('docToc').scrollTop, 45);
  choose('docKind', '');
  search('PacketService.Create');
  assert.match(one('.ref-edit').value, /set_carried_item/);
  cmd('PacketService.Resend').click();
  assert.match(one('.ref-sig').textContent, /PacketService.Resend/);
  search('HttpService.Request');
  assert(cmd('HttpRequest:Cancel'));
  $('docBack').click();
  assert.match(one('.ref-sig').textContent, /PacketService.Resend/);
  $('docBack').click();
  assert.match(one('.ref-sig').textContent, /PacketService.Create/);
  search('InventoryService.GetMenuState');
  assert.match(one('.doc-fields').textContent, /Slots · MenuSlot\[\]/);
  assert.match(one('.doc-fields').textContent, /CanPlaceCarried/);
  search('InventoryService.OnMenuStateChanged');
  assert.match(one('.doc-fields').textContent, /Before and after/);
  assert(!one('.doc-fields').textContent.includes('Slots'));
  search('[ERROR] demo.lua:19: Http: too many requests at once (limit 16)');
  assert.match($('docRef').textContent, /job:Cancel/);
  one('[data-mode=errors]').click();
  const messages = [...model.guideMarkdown.split('### Common errors')[1].split('\n## ')[0]
    .matchAll(/^\| `([^`]+)` \| /gm)].map(m => m[1]);
  assert.equal(d.querySelectorAll('.doc-item').length, messages.length);
  for (const message of messages) {
    search('[12:01] [ERROR] demo.mlua:14: ' + message + ' (more detail) at demo.mlua:18');
    assert.equal(one('.ref-sig').textContent.trim(), message);
    assert.match($('docRef').textContent, /How to fix it/);
  }
  cmd('What happens after Execute?').click();
  assert.match(one('#docToc [aria-current=true]').textContent, /What happens after Execute/);
  assert.match($('docBody').textContent, /Reached the end/);
  $('docBack').click();
  cmd('All messages and fixes').click();
  assert.match(one('#docToc [aria-current=true]').textContent, /Common errors/);
  $('docBack').click();
  assert.equal(one('.ref-sig').textContent.trim(), messages.at(-1));
  one('[data-mode=ref]').click();
  search('EntityService.GetAttributeIndex');
  assert.match(one('.doc-fields').textContent, /Value before modifiers/);
  search('WorldService.OnTickStateChanged');
  assert.match(one('.doc-fields').textContent, /Target ticks per second/);
  search('Packet:Cancel');
  cmd('Cancel and delay packets').click();
  assert.match(one('#docToc [aria-current=true]').textContent, /Cancel a packet/);
  $('docBack').click();
  const timings = [];
  for (const [query, expected] of [
    ['jak założyć model na głowę', 'ModelService.Load'], ['załozyc modle na glowe', 'ModelService.Load'],
    ['how to wear a model on my head', 'ModelService.Load'], ['win:Every', 'Window:Every'],
    ['zamknij okno', 'Window:CloseButton'], ['anuluj pakiet', 'Packet:Cancel'], ['hookfunction', 'hookfunction'], ['opóźnij pakiet', 'Packet:Delay'],
    ['odczyt ekranu menu', 'GetMenuState'], ['układ składników przepisu', 'GetRecipeGrid'],
    ['menu z przełącznikami', 'ToggleMenu'], ['zapisz ustawienia', 'Settings'], ['anuluj żądanie HTTP', 'HttpService.Request'],
    ['reakcja na czat', 'Recipe.Chat'], ['obserwuj slot', 'OnSlotChanged'], ['odczyt pozycji gracza', 'GetPosition'],
  ]) {
    const start = performance.now();
    search(query);
    timings.push(performance.now() - start);
    const current = one('#docToc [aria-current=true]');
    const sample = model.recipes.find(it => it.title === current?.textContent);
    assert((sample?.key || current?.textContent || '').includes(expected), query + ' → ' + current?.textContent);
  }
  timings.sort((a,b) => a-b);
  console.log('Full Docs search + DOM (ms), median ' + timings[Math.floor(timings.length/2)].toFixed(1) +
    ', max ' + timings.at(-1).toFixed(1) + ', ' + timings.length + ' queries');
  search('jak założyć model na głowę');
  cmd('Edit').click();
  one('.ref-edit').setSelectionRange(3, 10);
  cmd('Model:AttachTo').click();
  assert.match(one('.ref-sig').textContent, /model:AttachTo/);
  assert.match(one('.doc-fields').textContent, /HideInFirstPerson/);
  key(d, 'ArrowLeft', { altKey: true });
  assert.equal(one('#docRef textarea:not(.hidden)').selectionEnd, 10);
  one('[data-mode=learn]').click();
  assert.equal(d.querySelectorAll('.doc-item').length, model.lessons.length);
  assert.match(one('#docRef h2').textContent, /What is a script/);
  for (const [i, step] of model.lessons.entries()) {
    if (i) cmd('Next step').click();
    assert.equal(one('.ref-edit').value, step.example);
    const solution = one('.doc-solution');
    solution.open = true;
    solution.dispatchEvent(new w.Event('toggle'));
    assert.equal(solution.querySelector('textarea').value, step.example.replace(step.original, step.answer));
    assert.equal(one('.ref-edit').value, step.example);
  }
  assert.match(one('.ref-edit').value, /Enum.BodyPart.Head/);
  $('docRef').scrollTop = 470;
  cmd('Enum.BodyPart').click();
  assert.equal(one('.ref-sig').textContent, 'Enum.BodyPart');
  $('docBack').click();
  assert(one('.doc-solution').open);
  assert.equal($('docRef').scrollTop, 470);
  one('[data-mode=recipes]').click();
  assert.equal(d.querySelectorAll('.doc-item').length, model.recipes.length);
  for (const [i, recipe] of model.recipes.entries()) {
    d.querySelectorAll('.doc-item')[i].click();
    assert.equal(one('.ref-edit').value, recipe.example);
    if (recipe.key.startsWith('Packet') || recipe.key === 'Global.hookfunction') {
      assert(one('.doc-warning'));
      assert(cmd('How the server sees it'), recipe.key);
    }
  }
  search('Delay a swing');
  cmd('How the server sees it').click();
  assert.match(one('#docToc [aria-current=true]').textContent, /How the server sees it/);
  assert.match($('docBody').textContent, /Move_Player_Pos_Rot/);
  $('docBack').click();
  assert.match(one('.ref-edit').value, /:Hold\(/);
  search('watch slot');
  assert.match(one('.ref-edit').value, /OnSlotChanged/);
  search('packet');
  assert.match(one('.ref-edit').value, /hookfunction/);
  assert(one('.doc-warning'));
  one('[data-mode=guide]').click();
  assert(one('#docBody pre[data-lua] + button'));
  assert.match($('docBody').textContent, /Rare drop alert to Discord/);
  assert(!$('docBody').textContent.includes('Part 2: full reference (generated from the source)'));
  for (const link of d.querySelectorAll('#docBody a[data-anchor]')) assert($(link.dataset.anchor), 'Missing anchor ' + link.dataset.anchor);
  $('docBody').scrollTop = 713;
  one('#docBody a[data-anchor]').click();
  $('docBody').scrollTop = 0;
  $('docBack').click();
  assert.equal($('docBody').scrollTop, 713);
  search('JSONDecode: expected a string');
  assert.match(one('#docToc [aria-current=true]').textContent, /Common errors/);
  search('');
  const firstExample = one('#docBody pre[data-lua]').textContent;
  one('#docBody pre[data-lua] + button + button').click();
  const guideEditor = one('#docBody textarea');
  assert.equal(guideEditor.value, firstExample);
  assert.equal(d.activeElement, guideEditor);
  assert.equal(submissions.length, 2);
  guideEditor.value = 'print(42)';
  guideEditor.oninput();
  pid = 'all';
  error = false;
  await one('#docBody .ref-actions .primary-btn').onclick();
  assert.deepEqual(submissions.slice(-2), [['my-instance', 'print(42)', 12], ['my-instance', 'print(42)', 15]]);
  assert.equal(one('#docBody .doc-output').textContent, '[A] 42\n[B] 42');
  pid = 12;
  await $('docCopy').onclick();
  assert.equal(copied, read('resources/docs/LUA-API.md'));
  sharedDocument = null;
  await $('docCopy').onclick();
  assert.equal(copied, model.guideMarkdown);
  assert.match(notices.at(-1), /guide only/);
  sharedDocument = read('resources/docs/LUANCHER-FULL.md') + '\nUpdated on disk';
  await $('docCopy').onclick();
  assert.equal(copied, sharedDocument);
  await $('docClear').onclick();
  assert.deepEqual(cleared, ['my-instance', 12, 'console']);
  pid = 'all';
  await $('docClear').onclick();
  assert.deepEqual(resets.slice(1), [['my-instance', 12, 'console'], ['my-instance', 15, 'console']]);
  console.log('Docs UI, Markdown, search, editing, history, lessons and mocked game bridge passed.');
}
main().catch(e => { console.error(e); process.exitCode = 1; }).finally(() => w.close());
