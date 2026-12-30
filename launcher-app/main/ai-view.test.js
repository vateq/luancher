'use strict';
// A detached document with stubbed IPC. Never load app.js or Electron.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { JSDOM } = require('jsdom');
const lua = require('../ui/vendor/luaparse/luaparse');
const docs = require('../resources/docs/api.json');
const read = f => fs.readFileSync(path.join(__dirname, '../ui', f), 'utf8');
const cfg = { id: 'test', provider: 'openai', model: 'mock-model', base: 'https://test.invalid/v1', hasKey: true };
const answer = (id, content, interrupted = '') => ({ id, turns: [
  { role: 'user', content: 'Ask about ' + id },
  { role: 'assistant', content, interrupted, model: cfg.model },
] });
function view(t, handlers = {}) {
  const { window } = new JSDOM(read('index.html'), { runScripts: 'outside-only' });
  t.after(() => window.close());
  const $ = id => window.document.getElementById(id);
  // Most tests compare exact messages. The console has its own test.
  const attached = $('aiConsole').checked;
  $('aiConsole').checked = false;
  const el = (tag, cls, text) => {
    const node = window.document.createElement(tag);
    if (cls) node.className = cls;
    if (text) node.textContent = text;
    return node;
  };
  const ai = { settings: async () => cfg, history: async () => ({ cfg, chats: [] }), ...handlers };
  let delta;
  const calls = [];
  Object.assign(window, {
    $, el, current: { id: 'one', name: 'first', luaSupported: true }, script: { name: 'hat.lua' },
    logLines: [{ instanceId: 'one', level: 'ERROR', text: 'first' }], editor: { value: 'local x = 1' },
    luaparse: lua, T: s => s, errText: e => e.message, activeTab: 'ai', toast: text => calls.push(text),
    target: () => null, bridgeUp: true, gamesHere: () => [], confirmBox: async () => true,
    api: { ai, on: (name, fn) => { if (name === 'ai:delta') delta = fn; }, docs: { api: async () => docs },
      bridge: { list: async () => [{ pid: 10, player: 'Test' }], eval: async (id, code, pid) => calls.push({ id, code, pid }) } },
  });
  window.eval(read('ai-check.js') + '\n' + read('ai-view.js'));
  const load = async id => { window.current.id = id; await window.luaAI.load(); };
  const submit = prompt => { $('aiPrompt').value = prompt; return $('aiComposer').onsubmit({ preventDefault() {} }); };
  const buttons = label => [...$('aiMessages').querySelectorAll('button')].filter(b => b.textContent === label);
  return { $, window, attached, calls, load, submit, buttons, delta: text => delta({ id: 'one', text }) };
}

test('late chat history cannot replace a different instance or leave stale controls enabled', async t => {
  const late = Promise.withResolvers();
  const { $, load } = view(t, {
    history: id => id === 'two' ? late.promise : Promise.resolve({ cfg, chats: [answer(id, 'visible')] }),
  });
  await load('one');
  $('aiPrompt').value = 'a private draft';
  const pending = load('two');
  assert.equal($('aiHistory').options.length, 0);
  assert.equal($('aiDelete').disabled, true);
  assert.equal($('aiPrompt').value, '');
  await load('one');
  late.resolve({ cfg, chats: [answer('two', 'wrong history')] });
  await pending;
  assert.equal($('aiPrompt').value, 'a private draft');
  assert.match($('aiMessages').textContent, /visible/);
  assert.doesNotMatch($('aiMessages').textContent, /wrong history/);
});

test('stream survives switching instances and sends only the selected attachment snapshots', async t => {
  const pending = Promise.withResolvers();
  let payload;
  const { $, window, load, submit, delta } = view(t, { send: (id, input) => { payload = input; return pending.promise; } });
  await load('one');
  for (const id of ['aiError', 'aiScript']) { $(id).checked = true; $(id).onchange(); }
  window.editor.value = 'changed';
  window.logLines.push({ instanceId: 'one', level: 'ERROR', text: 'later' });
  window.luaAI.refreshControls();
  assert.equal($('aiError').title, 'first');
  const sent = submit('fix');
  assert.equal(payload.error, 'first');
  assert.equal(payload.script, 'local x = 1');
  delta('part 1');
  await load('two');
  delta(' part 2');
  assert.doesNotMatch($('aiMessages').textContent, /part 1/);
  assert.equal($('aiSend').disabled, true);
  await load('one');
  assert.match($('aiMessages').textContent, /part 1 part 2/);
  pending.resolve(answer('chat', 'complete'));
  await sent;
  assert.match($('aiMessages').textContent, /complete/);
  assert.equal($('aiError').checked, false);
  assert.equal($('aiScript').checked, false);
});

test('each message carries the whole console of this instance, without private data, newest lines first to stay', async t => {
  const limits = { context: 200000 };
  let payload;
  const { $, window, attached, load, submit } = view(t, {
    history: async () => ({ cfg: { ...cfg, limits }, systemTokens: 1000, chats: [] }),
    settings: async () => ({ ...cfg, limits }),
    send: async (id, input) => { payload = input; return answer('chat', 'ok'); },
  });
  assert.equal(attached, true);
  $('aiConsole').checked = true;
  window.logLines = [{ instanceId: 'one', level: 'INFO', text: 'start' }, { instanceId: 'two', level: 'INFO', text: 'other game' },
    ...Array.from({ length: 3000 }, (_, i) => ({ instanceId: 'one', level: 'INFO', text: 'line ' + i })),
    { instanceId: 'one', level: 'WARN', text: 'C:\\Users\\somebody\\AppData\\x.log' }];
  await load('one');
  await submit('what happened');
  const lines = payload.console.split('\n');
  assert.equal(lines.length, 3002);
  assert.equal(lines[0], 'start');
  assert.equal(lines[3000], 'line 2999');
  assert.doesNotMatch(payload.console, /other game|somebody/);
  $('aiConsole').checked = false;
  await submit('without');
  assert.equal(payload.console, '');
  // A model with less room gets the newest part.
  const small = view(t, {
    history: async () => ({ cfg: { ...cfg, limits: { context: 9000 } }, systemTokens: 1000, chats: [] }),
    send: async (id, input) => { payload = input; return answer('chat', 'ok'); },
  });
  small.$('aiConsole').checked = true;
  small.window.logLines = window.logLines;
  await small.load('one');
  await small.submit('again');
  assert.match(payload.console, /^\[older lines left out\]\n/);
  assert.match(payload.console, /line 2999/);
  assert.ok(payload.console.length < 25000);
});

const F = '\x60'.repeat(3);
const settle = () => new Promise(resolve => setTimeout(resolve, 20));

test('the AI starts code only when the user asks, and Stop ends it', async t => {
  let reply = 'Done.\n' + F + 'mlua run\nprint("hi")\n' + F;
  const resets = [];
  const { $, window, load, submit, buttons, calls } = view(t, { send: async () => answer('one', reply) });
  window.api.bridge.reset = async (...args) => resets.push(args);
  window.confirmBox = async () => assert.fail('the user already asked');
  const runs = () => calls.filter(c => c.code);
  await load('one');
  await submit('What does the console say?');
  assert.equal(runs().length, 0, 'text from the console or a script cannot start code');
  for (const prompt of ['zrób to i uruchom', 'run it', 'tak']) await submit(prompt);
  assert.deepEqual(runs().map(c => c.code), Array(3).fill('print("hi")\n'));
  assert.match($('aiMessages').textContent, /Running in game/);
  await buttons('Stop')[0].onclick();
  assert.deepEqual(resets, [['one', 10, 'console']]);
  reply = F + 'mlua run\nprint(\n' + F;
  await submit('uruchom');
  assert.equal(runs().length, 3, 'broken code never runs');
  assert.equal($('aiStatus').hidden, false);
  reply = F + 'mlua\nprint(1)\n' + F;
  await submit('uruchom');
  assert.equal(runs().length, 3, 'a block without the run mark waits for the button');
  // Reading the history again must not start anything.
  reply = F + 'mlua run\nprint(1)\n' + F;
  await load('two');
  await load('one');
  assert.equal(runs().length, 3);
});

test('a function on the wrong service is moved to the right one before it runs', async t => {
  const code = 'local p = Services.PlayerService\nlocal hp = p.GetHealth()\nprint(p.GetAttackCharge(), Services.PlayerService.GetAttackCharge())\n';
  const { $, load, submit, calls } = view(t, { send: async () => answer('one', F + 'mlua run\n' + code + F) });
  await load('one');
  await submit('run a script');
  await settle();
  const fixed = 'local p = Services.PlayerService\nlocal hp = p.GetHealth()\nprint(Services.ItemService.GetAttackCharge(), Services.ItemService.GetAttackCharge())\n';
  assert.equal(calls.find(c => c.code).code, fixed);
  assert.match($('aiMessages').textContent, /PlayerService\.GetAttackCharge → ItemService\.GetAttackCharge/);
  assert.equal($('aiMessages').querySelector('pre').textContent.trim(), fixed.trim());
  assert.equal($('aiMessages').querySelector('.ai-error'), null);
});

test('the free AI corrects an invented function once, a paid provider is never asked again by itself', async t => {
  const bad = F + 'mlua run\nServices.PlayerService.InventedCall()\n' + F, good = F + 'mlua run\nprint("ok")\n' + F;
  for (const provider of ['free', 'openai']) {
    const prompts = [];
    const config = { ...cfg, provider, limits: { context: 200000 } };
    const { load, submit, calls, $ } = view(t, {
      history: async () => ({ cfg: config, systemTokens: 1000, chats: [] }),
      send: async (id, input) => { prompts.push(input.prompt); return answer('one', prompts.length === 1 || provider === 'openai' ? bad : good); },
    });
    $('aiProvider').value = provider;
    await load('one');
    await submit('run it');
    await settle();
    assert.equal(prompts.length, provider === 'free' ? 2 : 1);
    if (provider === 'free') {
      assert.match(prompts[1], /Launcher check: [\s\S]*InventedCall[\s\S]*PlayerService has only: [\s\S]*GetPosition/);
      assert.equal(calls.filter(c => c.code).at(-1).code, 'print("ok")\n');
    }
  }
});

test('status, colours and formatting of an answer, typed as nodes and never as HTML', async t => {
  const pending = Promise.withResolvers();
  const { $, window, load, submit, delta } = view(t, { send: () => pending.promise });
  window.eval(read('lua-editor.js'));
  await load('one');
  const sent = submit('hello');
  const state = () => $('aiMessages').querySelector('.ai-status').textContent;
  assert.equal(state(), 'Thinking…');
  delta('Hi **there**\n' + F + 'mlua\nlocal x = 1');
  assert.equal(state(), 'Writing…');
  assert.equal($('aiMessages').querySelector('.ai-code .tk-kw').textContent, 'local', 'coloured while it is written');
  pending.resolve(answer('one', 'Hi **there** <img src=x>\n' + F + 'mlua\nlocal x = "<b>"\n' + F + '\n' + F + 'mpy\ndef f():\n  return 1\n' + F));
  await sent;
  const panel = $('aiMessages');
  assert.equal(panel.querySelector('.ai-status'), null);
  assert.equal(panel.querySelector('strong').textContent, 'there');
  assert.equal(panel.querySelector('img, b'), null);
  assert.deepEqual([...panel.querySelectorAll('.ai-lang')].map(n => n.textContent), ['mLua', 'mPy']);
  assert.deepEqual([...panel.querySelectorAll('.tk-kw')].map(n => n.textContent), ['local', 'def', 'return']);
});

test('Enter sends, Shift+Enter does not, and the chat list opens chats and folds away', async t => {
  const sent = [];
  const { $, window, load } = view(t, {
    history: async () => ({ cfg, chats: [answer('a', 'first answer'), answer('b', 'second answer')] }),
    send: async (id, input) => { sent.push(input.prompt); return answer('a', 'ok'); },
  });
  await load('one');
  const list = () => [...$('aiChats').querySelectorAll('button')];
  assert.deepEqual(list().map(b => b.textContent), ['Ask about a', 'Ask about b']);
  list()[1].onclick();
  assert.match($('aiMessages').textContent, /second answer/);
  assert.equal($('aiTitle').textContent, 'Ask about b');
  assert.ok(list()[1].classList.contains('active'));
  const press = shiftKey => $('aiPrompt').dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', shiftKey, cancelable: true }));
  $('aiPrompt').value = 'question';
  press(true);
  assert.deepEqual(sent, []);
  press(false);
  await settle();
  assert.deepEqual(sent, ['question']);
  $('aiSideToggle').onclick();
  assert.ok($('tab-ai').classList.contains('folded'));
  assert.equal($('aiSideToggle').getAttribute('aria-expanded'), 'false');
  assert.ok($('aiSettings').contains($('aiConsole')), 'the console switch lives in Settings');
});

test('Continue keeps the draft and only enables explicit execution for complete syntax', async t => {
  const partial = answer('one', '```lua\nlocal m = Services.ModelServ', 'limited');
  const code = 'local m = Services.ModelService.Load("hat.glb")\n';
  let input;
  const { $, window, calls, load, buttons } = view(t, {
    history: async () => ({ cfg, chats: [partial] }),
    send: async (id, request) => {
      input = request;
      return answer('one', '```lua\n' + code + '```\n\n  ``` lua\r\nlocal =\r\n  ```');
    },
  });
  window.api.docs.api = async () => ({ services: docs.services.filter(s => s.name !== 'ModelService') });
  await load('one');
  assert.equal(buttons('Run in game').length, 0);
  $('aiPrompt').value = 'future question';
  await buttons('Continue')[0].onclick();
  assert.ok(input.resume);
  assert.equal(input.id, partial.id);
  assert.equal($('aiPrompt').value, 'future question');
  assert.equal(buttons('Continue').length, 0);
  const runs = buttons('Run in game');
  assert.equal(runs.length, 2);
  assert.equal(runs[0].disabled, false);
  assert.equal(runs[1].disabled, true);
  assert.equal(buttons('Fix').length, 2);
  await runs[1].onclick();
  assert.deepEqual(calls, []);
  await runs[0].onclick();
  assert.deepEqual(calls[0], { id: 'one', code, pid: 10 });
});

test('cancellation and a changed target cannot execute code, All games stays limited to confirmed recipients', async t => {
  const { window, calls, load, buttons } = view(t, {
    history: async () => ({ cfg, chats: [answer('one', 'print(1)')] }),
  });
  await load('one');
  const run = buttons('Run in game')[0];
  window.confirmBox = async () => false;
  await run.onclick();
  window.confirmBox = async () => { window.current.id = 'two'; return true; };
  await run.onclick();
  assert.deepEqual(calls, []);
  window.current.id = 'one';
  const games = [{ pid: 10, player: 'Name1' }, { pid: 20, player: 'Name2' }];
  window.api.bridge.list = async () => games;
  window.target = () => 'all';
  window.confirmBox = async (_, text) => {
    assert.match(text, /Name1, Name2/);
    games.push({ pid: 30, player: 'Late' });
    return true;
  };
  await run.onclick();
  assert.deepEqual(calls, [
    { id: 'one', code: 'print(1)', pid: 10 },
    { id: 'one', code: 'print(1)', pid: 20 },
    'Running',
  ]);
});

test('Explain previews redacted text, then sends only the edited excerpt to a fresh chat after approval', async t => {
  const sent = [];
  const { window, $, calls, load } = view(t, {
    history: async () => ({ cfg, chats: [answer('old', 'private')] }),
    send: async (id, input) => { sent.push(input); return answer('new', 'check the code'); },
  });
  await load('one');
  $('aiScript').checked = true;
  $('aiScript').onchange();
  window.switchTab = name => { window.activeTab = name; };
  const error = 'error private@example.org\naccessToken: secret\nBearer tokenstring';
  window.dialog = async ({ content }) => {
    assert.match(content.textContent, /mock-model/);
    assert.doesNotMatch(content.querySelector('textarea').value, /private|secret|tokenstring/);
    return null;
  };
  await window.luaAI.explain(error);
  assert.deepEqual(sent, []);
  assert.equal($('aiScript').checked, true);
  window.dialog = async ({ content }) => {
    content.querySelector('textarea').value = 'edited';
    return {};
  };
  await window.luaAI.explain(error);
  assert.equal(sent.length, 1);
  assert.equal(sent[0].error, 'edited');
  assert.equal(sent[0].script, '');
  assert.equal(sent[0].id, undefined);
  assert.match(sent[0].prompt, /Explain/);
  window.dialog = async () => { window.current.id = 'two'; return {}; };
  await window.luaAI.explain(error);
  assert.equal(sent.length, 1);
  assert.deepEqual(calls, []);
});

test('answers propose one local correction without running code or requesting another reply', async t => {
  let count = 0;
  const { window, $, calls, load, buttons, submit } = view(t, {
    send: async () => answer('one', '```lua\n' +
      (++count === 1 ? 'Services.ModelService.Lod("x")\nServices.ModelService.Lod("y")' : 'if true then\nprint(1)') + '\n```'),
  });
  window.api.docs.api = async () => ({ services: [{ name: 'ModelService', items: [{ name: 'Load' }] }] });
  await load('one');
  await submit('test');
  await new Promise(resolve => setImmediate(resolve));
  assert.match($('aiMessages').textContent, /Lod → Load/);
  assert.equal(buttons('Fix').length, 1);
  assert.equal(count, 1);
  await submit('second');
  await new Promise(resolve => setImmediate(resolve));
  assert.match($('aiMessages').textContent, /<EOF> → end/);
  assert.equal(count, 2);
  assert.deepEqual(calls, []);
});

test('AI estimates local input including attachments, warns and searches titles or reply text without sending', async t => {
  const renamed = [];
  const { window, $, load } = view(t, {
    history: async () => ({ cfg: { ...cfg, limits: { context: 65536 } }, systemTokens: 92000,
      chats: [answer('a', 'test'), { ...answer('b', 'needle'), title: 'Model hat' }] }),
    rename: async (...args) => { renamed.push(args); return 'other'; },
    send: () => assert.fail('Unexpected send'),
  });
  await load('one');
  const estimate = () => $('aiEstimate').textContent;
  assert.match(estimate(), /context limit/);
  const old = estimate();
  $('aiPrompt').value = 'a'.repeat(1600);
  $('aiPrompt').oninput();
  assert.notEqual(estimate(), old);
  const withDraft = estimate();
  $('aiScript').checked = true;
  $('aiScript').onchange();
  assert.notEqual(estimate(), withDraft);
  const search = $('aiSearch');
  search.value = 'missing';
  search.oninput();
  assert.match($('aiHistory').textContent, /No matching chats/);
  search.value = 'NEEDLE';
  search.oninput();
  assert.match($('aiHistory').textContent, /Model hat/);
  search.onkeydown({ key: 'Enter' });
  assert.match($('aiMessages').textContent, /needle/);
  window.dialog = async () => ({ title: 'other' });
  await $('aiRename').onclick();
  assert.deepEqual(renamed, [['one', 'b', cfg.id, 'other']]);
  assert.equal($('aiHistory').selectedOptions[0].textContent, 'other');
  search.value = 'oth';
  search.oninput();
  assert.equal($('aiHistory').options.length, 1);
  assert.equal($('aiPrompt').value.length, 1600);
});

async function providerSession(t, respond, provider = 'custom') {
  const root = fs.mkdtempSync(path.resolve('.luancher-chat-'));
  t.after(() => {
    assert.equal(path.dirname(root), process.cwd());
    assert.match(path.basename(root), /^\.luancher-chat-\w+$/);
    fs.rmSync(root, { recursive: true, force: true });
  });
  const docsDir = path.resolve(__dirname, '../resources/docs');
  const manual = fs.readFileSync(path.join(docsDir, 'LUANCHER-FULL.md'), 'utf8');
  const base = require('./ai-client').endpoint(provider, 'https://mock.invalid/v1');
  const requests = [], chunks = [];
  t.mock.method(global, 'fetch', async (url, opts) => {
    if (url === base + '/models') return Response.json({ data: [{ id: 'fixture-model', context_length: 200000 }] });
    assert.equal(url, base + (provider === 'anthropic' ? '/messages' : '/chat/completions'));
    requests.push(JSON.parse(opts.body));
    return respond(requests.length, requests.at(-1), opts.body);
  });
  const ai = require('./ai').createAI({ root, docsDir, clipboard: { readText: () => 'fixture-only-key' },
    safeStorage: { isEncryptionAvailable: () => true, encryptString: s => Buffer.from(s).reverse(),
      decryptString: b => Buffer.from(b).reverse().toString() } });
  for (const action of ['paste', 'models', 'model']) {
    await ai.configure({ action, provider, base, model: 'fixture-model' });
  }
  const env = view(t, { ...ai, send: (id, input) => ai.send(id, input, text => { chunks.push(text); env.delta(text); }) });
  return { env, ai, requests, chunks, root, manual };
}

test('model UI from provider to new file, confirmed bridge request and reviewed same-chat repair', { skip: !fs.existsSync(path.join(__dirname, '../resources/scripts/model_hat.lua')) }, async t => {
  const fixed = read('../resources/scripts/model_hat.lua').trimEnd() + '\n';
  const source = fixed.replace('pcall(models.LoadAsync, file)', 'pcall(models.LoadAsync, "model/" .. file)');
  assert.notEqual(source, fixed);
  assert.match(source, /widget\("Dropdown", "Choose a model"/);
  assert.match(source, /models\.LoadAsync/);
  assert.match(source, /:AttachTo\(Services\.Players\.LocalPlayer, Enum\.BodyPart\.Head/);
  const question = 'zrób UI do wgrania modelu 3D z pliku i założenia go na głowę';
  const executions = [];
  const fence = '\x60'.repeat(3);
  const answer = fence + 'lua\n' + source + fence;
  const { env, ai, requests, chunks, root, manual } = await providerSession(t, n => {
    const reply = n === 1 ? answer : fence + 'lua\n' + fixed + fence;
    const stream = [reply.slice(0, 60), reply.slice(60)].map(content =>
      'data: ' + JSON.stringify({ choices: [{ delta: { content } }] }) + '\n\n').join('');
    return new Response(stream + 'data: [DONE]\n\n');
  });
  const { window, $, load, submit, buttons } = env;
  const gameDirOf = id => { assert.equal(id, 'one'); return path.join(root, 'one'); };
  const handlers = {};
  const ipcMain = { handle: (name, fn) => { handlers[name] = (...args) => fn(null, ...args); } };
  const part = (src, start, end) => {
    const at = src.indexOf(start), until = src.indexOf(end, at);
    assert.ok(at >= 0 && until > at, start);
    return src.slice(at, until);
  };
  const main = read('../main/main.js');
  const handler = key => part(main, "ipcMain.handle('" + key + "'", '\nipcMain.handle(');
  require('node:vm').runInNewContext([
    part(main, 'function safeScriptName(', '\n}'), '}', handler('scripts:create'), handler('bridge:list'), handler('bridge:eval'),
  ].join('\n'), { ipcMain, path, gameDirOf, scriptFiles: require('./script-files'), bridge: require('./bridge'), checkBackup() {} });
  Object.assign(window.api, { createScript: handlers['scripts:create'],
    bridge: { list: handlers['bridge:list'], eval: handlers['bridge:eval'] } });
  const scripts = path.join(gameDirOf('one'), 'scripts');
  fs.mkdirSync(scripts, { recursive: true });
  fs.writeFileSync(path.join(scripts, 'script.lua'), 'original');
  fs.writeFileSync(path.join(gameDirOf('one'), 'luancher-bridge.json'),
    JSON.stringify({ port: 12345, token: 'fixture-bridge', pid: process.pid }));
  t.mock.method(require('node:http'), 'request', (opts, callback) => {
    const req = new (require('node:events').EventEmitter)();
    req.write = bytes => executions.push({ opts, code: JSON.parse(bytes.toString()).code });
    req.end = () => {
      const res = require('node:stream').Readable.from([JSON.stringify(executions.length > 1 ? { ok: true } :
        { ok: false, error: 'model_hat.lua:41 missing model user@example.org\nstack traceback:\n    model_hat.lua:41: in load' })]);
      callback(Object.assign(res, { statusCode: 200, complete: true }));
    };
    return req;
  });
  Object.assign(window, { MAX_LOG: 5000, logLines: [], scriptFiles: [{ name: 'SCRIPT.lua' }], loadScripts: async () => {},
    prompt: async opts => {
      assert.equal(opts.value, 'script-2.lua');
      assert.ok(opts.validate('script'));
      assert.equal(opts.validate('hat-ui'), null);
      return 'hat-ui';
    } });
  window.eval(part(read('console.js'), 'const LEVELS =', "api.on('log', pushLog)") + '\nwindow.pushLog = pushLog; window.redrawLog = redrawLog;');
  await load('one');
  await submit(question);
  assert.equal(requests.length, 1, $('aiStatus').textContent);
  assert.ok(requests[0].messages[0].content.endsWith(manual));
  assert.equal(requests[0].messages[1].content, question);
  assert.equal(chunks.join(''), answer);
  assert.ok(chunks.length > 1);
  assert.equal($('aiMessages').querySelector('.ai-error'), null);
  const run = buttons('Run in game')[0];
  assert.equal(run.disabled, false);
  assert.deepEqual(fs.readdirSync(scripts), ['script.lua']);
  await buttons('Save as script')[0].onclick();
  assert.equal(fs.readFileSync(path.join(scripts, 'hat-ui.lua'), 'utf8'), source);
  assert.equal(fs.readFileSync(path.join(scripts, 'script.lua'), 'utf8'), 'original');
  assert.equal(window.activeTab, 'ai');
  assert.equal(executions.length, 0);
  window.confirmBox = async () => false;
  await run.onclick();
  assert.equal(executions.length, 0);
  window.confirmBox = async () => true;
  await run.onclick();
  assert.equal(executions.length, 1);
  const [{ opts, code }] = executions;
  assert.equal(opts.host, '127.0.0.1');
  assert.equal(opts.headers['X-Luancher-Token'], 'fixture-bridge');
  assert.equal(opts.path, '/eval');
  assert.equal(code, source);
  window.redrawLog();
  assert.match($('log').textContent, /missing model/);
  assert.equal($('aiFixError').hidden, false);
  window.dialog = async () => null;
  await $('aiFixError').onclick();
  assert.equal(requests.length, 1);
  window.dialog = async ({ content }) => {
    const field = content.querySelector('textarea');
    assert.match(field.value, /missing model/);
    assert.match(field.value, /stack traceback:[\s\S]*model_hat.lua:41: in load/);
    assert.doesNotMatch(field.value, /example.org/);
    const code = content.querySelectorAll('textarea')[1];
    assert.equal(code.value, source);
    const estimate = content.querySelector('.ai-estimate');
    const before = estimate.textContent;
    code.value = '-- user edited code for review only\n' + source;
    code.oninput();
    assert.notEqual(estimate.textContent, before);
    content.querySelector('input').value = 'Check only this code';
    field.value = 'missing model at line 41';
    return {};
  };
  window.activeTab = 'console';
  window.switchTab = name => { window.activeTab = name; };
  const fix = $('log').querySelector('.l-ERROR button');
  assert.equal(fix.textContent, 'Fix');
  await fix.onclick();
  assert.equal(window.activeTab, 'ai');
  assert.equal(requests.length, 2);
  assert.equal(requests[1].messages[2].content, answer);
  assert.match(requests[1].messages.at(-1).content, /missing model at line 41/);
  assert.match(requests[1].messages.at(-1).content, /^Check only this code[\s\S]*user edited code/);
  assert.doesNotMatch(requests[1].messages.at(-1).content, /example.org|local x = 1/);
  const { chats } = await ai.history('one');
  assert.equal(chats.length, 1);
  assert.doesNotMatch(JSON.stringify(chats), /missing model at line 41|fixture-only-key|user edited code/);
  assert.equal(executions.length, 1);
  assert.equal(chats[0].turns.length, 4);
  const corrected = buttons('Run in game').at(-1);
  assert.notEqual(corrected, run);
  assert.equal(corrected.disabled, false);
  assert.equal($('aiMessages').querySelector('.ai-error'), null);
  window.redrawLog();
  assert.equal($('log').querySelector('.l-ERROR button').textContent, 'Explain');
  window.confirmBox = async () => false;
  await corrected.onclick();
  assert.equal(executions.length, 1);
  window.confirmBox = async () => true;
  await corrected.onclick();
  assert.equal(executions.length, 2);
  assert.equal(executions[1].code, fixed);
  assert.equal(fs.readFileSync(path.join(scripts, 'hat-ui.lua'), 'utf8'), source);
  assert.equal(requests.length, 2);
});

test('stable full manual prefix and cache counters across providers and follow-up turns', async t => {
  const client = require('./ai-client');
  const manual = read('../resources/docs/LUANCHER-FULL.md');
  const bodies = [];
  let provider;
  t.mock.method(global, 'fetch', async (_url, options) => {
    bodies.push(options.body);
    const events = provider === 'anthropic'
      ? [{ message: { usage: { input_tokens: 10, cache_creation_input_tokens: 20, cache_read_input_tokens: 70 } } },
        { delta: { text: 'ok' } }, { usage: { output_tokens: 1 } }, { type: 'message_stop' }]
      : [{ choices: [{ delta: { content: 'ok' } }] },
        { choices: [], usage: { prompt_tokens: 100, completion_tokens: 1, prompt_tokens_details: { cached_tokens: 70 } } }, '[DONE]'];
    return new Response(events.map(e => 'data: ' + (typeof e === 'string' ? e : JSON.stringify(e)) + '\n\n').join(''));
  });
  const selected = { ...cfg };
  const chat = answer('test', 'ok');
  const env = view(t, { history: async () => ({ cfg: selected, chats: [chat] }) });
  for (provider of ['anthropic', 'openai', 'custom']) {
    selected.provider = provider;
    const turns = [{ role: 'user', content: 'first question' }];
    const send = () => client.chat(selected, 'mock-secret', manual, turns, new AbortController().signal, () => {});
    await send();
    turns.push({ role: 'assistant', content: 'ok' }, { role: 'user', content: 'updated file\nnew text' });
    const { usage } = await send();
    const [a, b] = bodies.splice(0);
    const parsed = JSON.parse(a);
    const prefix = provider === 'anthropic' ? '{"system":' + JSON.stringify(parsed.system)
      : '{"messages":[' + JSON.stringify(parsed.messages[0]);
    assert.ok(prefix.includes(JSON.stringify(manual).slice(1, -1)));
    assert.ok(a.startsWith(prefix) && b.startsWith(prefix));
    assert.deepEqual(Buffer.from(a.slice(0, prefix.length)), Buffer.from(b.slice(0, prefix.length)));
    assert.equal(prefix.includes('first question'), false);
    if (provider === 'anthropic') assert.deepEqual(parsed.system[1].cache_control, { type: 'ephemeral' });
    Object.assign(chat.turns[1], { usage, provider });
    await env.load(provider);
    const stats = env.$('aiMessages').querySelector('.ai-usage').textContent;
    assert.match(stats, /Input tokens 100/);
    assert.ok(stats.includes('Uncached input ' + (provider === 'anthropic' ? 10 : 30)));
    assert.match(stats, /Cache read 70 \(70%\)/);
    assert.equal(stats.includes('Cache write 20'), provider === 'anthropic');
  }
});

test('review receives only the explicitly selected complete Lua block and never executes it', async t => {
  const blocks = ['print("a")', 'print("b")', 'local broken ='].map(s => '\x60\x60\x60lua\n' + s + '\n\x60\x60\x60').join('\n');
  const { window, calls, load, buttons } = view(t, {
    history: async () => ({ cfg, chats: [answer('chat', blocks)] }),
  });
  const edits = [];
  window.scriptReview = { edit: text => edits.push(text) };
  await load('one');
  const review = buttons('Review changes');
  assert.equal(review.length, 3);
  assert.equal(review[2].disabled, true);
  await review[2].onclick();
  assert.deepEqual(edits, []);
  await review[1].onclick();
  assert.deepEqual(edits, ['print("b")\n']);
  assert.deepEqual(calls, []);
});

const stream = (...choices) => new Response(choices.map(c =>
  'data: ' + JSON.stringify({ choices: [typeof c === 'string' ? { delta: { content: c } } : c] }) + '\n\n'
).join('') + 'data: [DONE]\n\n');

test('all evaluation prompts through the composer, full manual, stream, diagnostics, history and confirmed fake bridge', async t => {
  const tasks = require('../../tools/ai-eval.json');
  const { examples, evaluate } = require('../../tools/check_ai');
  const fence = '\x60'.repeat(3), luaBlock = code => fence + 'lua\n' + code + '\n' + fence;
  let next;
  const { env, ai, requests, manual } = await providerSession(t, () => next);
  const { $, buttons, submit, load, calls } = env;
  await load('one');
  const panel = $('aiMessages');
  const reset = () => $('aiNew').onclick();
  const executions = () => calls.filter(c => c?.pid);
  assert.equal(tasks.length, 40);
  for (const [i, task] of tasks.entries()) {
    reset();
    const code = examples.get(task.exampleKey);
    assert.ok(code, task.id);
    // Exercise raw, multiple and split code blocks, including a split inside a token.
    const reply = i === 1 ? code : i === 2 ? luaBlock('print("test")') + '\n' + luaBlock(code) : luaBlock(code);
    const split = Math.floor(reply.length / 2);
    next = i === 0 ? stream({ delta: { content: reply.slice(0, split) }, finish_reason: 'length' }) :
      stream(reply.slice(0, split), reply.slice(split));
    await submit(task.prompt);
    assert.equal($('aiStatus').textContent, '', task.id);
    const { messages } = requests.at(-1);
    assert.ok(messages[0].content.endsWith(manual));
    assert.equal(messages[1].content, task.prompt);
    if (i === 0) {
      assert.equal(buttons('Run in game').length, 0);
      assert.match(panel.textContent, /Response limit/);
      next = stream(reply.slice(split));
      await buttons('Continue')[0].onclick();
      assert.equal(requests.at(-1).messages.at(-2).content, reply.slice(0, split));
    }
    const saved = (await ai.history('one')).chats[0].turns.at(-1);
    assert.equal(saved.content, reply);
    assert.deepEqual(evaluate(task, saved.content), [], task.id);
    const runs = buttons('Run in game');
    assert.equal(runs.length, i === 2 ? 2 : 1, task.id);
    assert.equal(runs.at(-1).disabled, false, task.id);
    assert.equal(buttons('Fix').length, 0, task.id + ' ' + panel.querySelector('.ai-error')?.textContent);
    assert.equal(buttons('Save as script').length, runs.length);
    assert.equal(executions().length, i);
    await runs.at(-1).onclick();
    assert.equal(executions().length, i + 1);
    assert.equal(executions().at(-1).code.trim(), code.trim(), task.id);
  }
  assert.equal(requests.length, tasks.length + 1);
  for (const text of ['Use the PlayerService.', fence + 'mPy\nprint("example")\n' + fence]) {
    reset();
    next = stream(text);
    await submit(tasks[0].prompt);
    assert.equal(buttons('Run in game').length, 0);
    if (text.startsWith(fence)) assert.match(panel.textContent, /Only Lua/);
    next = stream(luaBlock('print(Services.PlayerService.GetPosition())'));
    await submit('Give me the script');
    assert.equal(requests.at(-1).messages.at(-2).content, text);
    assert.equal(buttons('Run in game').length, 1);
  }
  const count = (await ai.history('one')).chats.length;
  for (const [response, expected] of [
    [stream({ delta: { refusal: 'provider-private' } }), /declined/],
    [stream(luaBlock('print("partial")'), { finish_reason: 'content_filter' }), /declined/],
    [new Response('provider-private', { status: 429 }), /Wait a minute/],
    [new Response('provider-private', { status: 401 }), /API key/],
  ]) {
    reset();
    next = response;
    const before = requests.length;
    await submit(tasks[0].prompt);
    assert.equal(requests.length, before + 1);
    assert.match($('aiStatus').textContent, expected);
    assert.doesNotMatch($('aiStatus').textContent, /provider-private/);
    assert.equal($('aiPrompt').value, tasks[0].prompt);
    assert.equal($('aiSend').disabled, false);
    assert.equal($('aiStop').hidden, true);
    assert.equal(buttons('Run in game').length + buttons('Continue').length, 0);
    assert.equal((await ai.history('one')).chats.length, count);
  }
  assert.equal($('aiStatus').querySelector('button').textContent, 'Settings');
  assert.equal(executions().length, tasks.length);
});

test('a missing key leads to Settings, never a request, and keeps the draft', async t => {
  const { $, buttons, load, submit, window } = view(t, {
    history: async () => ({ cfg: { ...cfg, hasKey: false, model: '' }, chats: [] }),
    send: () => assert.fail('sent without a key'),
  });
  let tab;
  window.switchTab = name => { tab = name; };
  $('aiSettings').scrollIntoView = () => {};
  await load('one');
  assert.equal(buttons('Settings').length, 1);
  await submit('a panel');
  await $('aiStatus').querySelector('button').onclick();
  assert.equal(tab, 'settings');
  assert.equal($('aiSettings').open, true);
  assert.equal($('aiPrompt').value, 'a panel');
});

test('AI guides a beginner through billing, retry, context, unrelated requests and missing code without replaying secrets', async t => {
  let next;
  const { env, requests, chunks } = await providerSession(t, () => next);
  const { $, buttons, load, submit, window, calls } = env;
  const hint = $('aiStatus');
  await load('one');
  for (const [status, reason, pattern, action] of [
    [401, 'invalid_api_key', /API key/, 'Settings'],
    [402, 'payment', /credit/, 'Settings'],
    [400, 'Your credit balance is too low', /credit/, 'Settings'],
    [429, 'insufficient_quota', /credit/, 'Settings'],
    [429, 'rate_limit', /Too many requests/, 'Try again'],
  ]) {
    next = new Response('fixture-only-key ' + reason, { status });
    const before = requests.length;
    await submit('explain my script');
    assert.equal(requests.length, before + 1);
    assert.match(hint.textContent, pattern);
    assert.equal(hint.querySelector('button').textContent, action);
    assert.equal($('aiPrompt').value, 'explain my script');
  }
  next = stream('Use Services. fixture-', 'only-key');
  await hint.querySelector('button').onclick();
  assert.match($('aiMessages').textContent, /Use Services/);
  assert.equal($('aiMessages').querySelector('.ai-error'), null, 'an answer without code is fine');
  assert.doesNotMatch(JSON.stringify([chunks.join(''), window.document.body.innerHTML, calls]), /fixture-only-key/);
  next = new Response('context_length_exceeded', { status: 400 });
  await submit('explain more');
  assert.equal(hint.querySelector('button').textContent, 'New chat');
  const count = requests.length;
  await hint.querySelector('button').onclick();
  assert.equal($('aiPrompt').value, 'explain more');
  assert.equal(requests.length, count);
  const decline = 'Sorry, I can only help with Luancher code.';
  next = stream(decline);
  await submit('plan a trip');
  assert.ok(requests.at(-1).messages[0].content.includes(decline));
  assert.equal(requests.at(-1).messages.length, 2);
  assert.equal(buttons('New chat').length, 1);
});

test('long chats page earlier messages in order and keep the latest turn and token estimate', async t => {
  const turns = Array.from({ length: 400 }, (_, i) => ({ role: i % 2 ? 'assistant' : 'user', content: 'message ' + i }));
  const { load, $, buttons } = view(t, { history: async () => ({ cfg, systemTokens: 80000, chats: [{ id: 'x', turns }] }) });
  await load('one');
  const messages = () => Array.from($('aiMessages').querySelectorAll('.ai-text'), n => n.textContent);
  const cost = $('aiEstimate').textContent;
  assert.equal(messages().length, 32);
  assert.equal(messages().at(-1), 'message 399');
  for (let i = 0; i < 12; i++) await buttons('Load more')[0].onclick();
  assert.equal(buttons('Load more').length, 0);
  assert.deepEqual(messages(), turns.map(t => t.content));
  assert.equal($('aiEstimate').textContent, cost);
});

test('Anthropic refusal after partial text does not publish an executable answer or private details', async t => {
  const client = require('./ai-client');
  const chunks = [];
  t.mock.method(global, 'fetch', async () => new Response([
    { delta: { text: 'print("incomplete example")' } },
    { delta: { stop_reason: 'refusal' }, reason: 'private' },
    { type: 'message_stop' },
  ].map(event => 'data: ' + JSON.stringify(event) + '\n\n').join('')));
  await assert.rejects(client.chat({ ...cfg, provider: 'anthropic' }, 'test-only', 'manual', [],
    new AbortController().signal, chunk => chunks.push(chunk)), e => e.message === client.messages.refused);
  assert.doesNotMatch(chunks.join(''), /private/);
});

test('a long chat can be left before sending, preserving the visible draft and attachments', async t => {
  const limited = { ...cfg, limits: { input: 1000 } };
  const { $, load } = view(t, {
    history: async () => ({ cfg: limited, chats: [answer('long', 'a'.repeat(5000))], systemTokens: 200 }),
    send: () => assert.fail('context advice must not send a request'),
  });
  await load('one');
  $('aiPrompt').value = 'review this';
  $('aiScript').checked = true;
  $('aiScript').onchange();
  const action = () => $('aiEstimate').querySelector('button');
  assert.equal(action().textContent, 'New chat');
  await action().onclick();
  assert.equal($('aiPrompt').value, 'review this');
  assert.equal($('aiScript').checked, true);
  assert.equal($('aiHistory').value, '');
  assert.equal(action(), null);
  $('aiPrompt').value = 'b'.repeat(5000);
  $('aiPrompt').oninput();
  assert.equal(action().textContent, 'Settings');
});

test('full manual, conversation and attachments are checked against advertised limits for all providers before sending', async t => {
  const client = require('./ai-client');
  const manual = read('../resources/docs/LUANCHER-FULL.md');
  const systemTokens = client.systemEstimate(manual);
  assert.ok(Buffer.byteLength(manual) > 250000);
  let queries = 0;
  t.mock.method(global, 'fetch', async url => {
    assert.match(url, /\/models$/);
    queries++;
    return Response.json({ data: [
      { id: 'small', max_input_tokens: 32000 },
      { id: 'fits', context_window: 500000, max_output_tokens: 8000 },
      { id: 'unknown' },
      { id: 'near', top_provider: { context_length: systemTokens + 18000 } },
    ] });
  });
  for (const provider of ['anthropic', 'openai', 'custom']) {
    const modelLimits = Object.create(null);
    const models = await client.models({ ...cfg, provider }, 'fixture', new AbortController().signal, modelLimits);
    for (const model of models) {
      const current = { ...cfg, provider, models, modelLimits, model, limits: modelLimits[model], systemTokens };
      const requests = [], warnings = [];
      const env = view(t, {
        history: async () => ({ cfg: current, chats: [], systemTokens }),
        send: async (_, data) => { requests.push(data); return answer('chat', 'Done'); },
      });
      env.window.confirmBox = async (...args) => { warnings.push(args); return false; };
      await env.load('one');
      const options = [...env.$('aiModel').options];
      assert.match(options.find(o => o.value === 'small').text, /⚠/);
      assert.match(options.find(o => o.value === 'unknown').text, /\?/);
      const hint = env.$('aiModelHint').textContent;
      if (model === 'small') assert.match(hint, /exceeds/);
      if (model === 'unknown') assert.match(hint, /unknown/);
      if (model === 'near') {
        env.window.editor.value = 'a'.repeat(65000);
        env.$('aiScript').checked = true;
        env.$('aiScript').onchange();
        assert.match(env.$('aiEstimate').textContent, /exceeds/);
      }
      await env.submit('Lua');
      const warn = model === 'small' || model === 'near';
      assert.equal(warnings.length, Number(warn), provider + '/' + model);
      assert.equal(requests.length, Number(!warn));
      if (warn) assert.equal(env.$('aiPrompt').value, 'Lua');
      env.window.close();
    }
  }
  assert.equal(queries, 3);
});

test('repair previews current linked editor changes and split stack frames without sending on cancel', async t => {
  const { window, $, load, buttons } = view(t, {
    history: async () => ({ cfg, systemTokens: 90000, chats: [answer('chat', 'print(1)')] }),
    send: () => assert.fail('Unexpected send'),
  });
  await load('one');
  window.langOf = () => 'lua';
  window.switchTab = () => {};
  let inserted;
  window.editor.replaceRange = text => { inserted = text; };
  await buttons('Insert into editor')[0].onclick();
  assert.equal(inserted, 'print(1)');
  window.editor.value = 'print("updated")';
  window.logLines.push({ instanceId: 'one', level: 'ERROR', text: '[hat.lua] missing file' },
    { instanceId: 'one', level: 'ERROR', text: 'stack traceback:' },
    { instanceId: 'one', level: 'INFO', text: '    hat.lua:7: in load' },
    { instanceId: 'two', level: 'ERROR', text: '    private.lua:1: in run' });
  let previews = 0;
  window.dialog = async ({ content }) => {
    previews++;
    const [error, code] = content.querySelectorAll('textarea');
    assert.match(error.value, /missing file\nstack traceback:\n    hat.lua:7/);
    assert.doesNotMatch(error.value, /private/);
    assert.equal(code.value, window.editor.value);
    assert.match(content.textContent, /Estimated input/);
    return null;
  };
  await $('aiFixError').onclick();
  assert.equal(previews, 1);
});

test('a failed delete never puts the old error or a removed choice into a different chat', async t => {
  const gate = Promise.withResolvers();
  const { load, $ } = view(t, { history: async id => ({ cfg, chats: [answer(id, id)] }), remove: () => gate.promise });
  await load('one');
  const removal = $('aiDelete').onclick();
  await new Promise(resolve => setImmediate(resolve));
  await load('two');
  gate.reject(new Error('old delete failed'));
  await removal;
  assert.equal($('aiStatus').textContent, '');
  assert.equal($('aiHistory').value, 'two');
});

test('deleting a different chat while navigating refreshes the selector', async t => {
  const gate = Promise.withResolvers();
  const { load, $ } = view(t, { history: async () => ({ cfg, chats: [answer('a', 'one'), answer('b', 'two')] }),
    remove: () => gate.promise });
  await load('one');
  const removal = $('aiDelete').onclick();
  await new Promise(resolve => setImmediate(resolve));
  $('aiHistory').value = 'b';
  $('aiHistory').onchange();
  gate.resolve();
  await removal;
  assert.equal($('aiHistory').value, 'b');
  assert.ok(![...$('aiHistory').options].some(o => o.value === 'a'));
});

test('a failed send while away restores the correct conversation, draft and error once', async t => {
  const gate = Promise.withResolvers();
  const { load, $, submit } = view(t, { history: async () => ({ cfg, chats: [answer('a', 'one'), answer('b', 'two')] }),
    send: () => gate.promise });
  await load('one');
  $('aiHistory').value = 'b';
  $('aiHistory').onchange();
  const task = submit('private draft');
  await load('two');
  gate.reject(new Error('offline'));
  await task;
  assert.equal($('aiStatus').textContent, '');
  await load('one');
  assert.equal($('aiHistory').value, 'b');
  assert.equal($('aiPrompt').value, 'private draft');
  assert.equal($('aiStatus').textContent, 'offline');
  assert.equal($('aiSend').disabled, false);
});

test('three starters edit only the draft, keep user text and recalculate cost before any Send', async t => {
  const { $, window: w, calls, load } = view(t, {
    history: async () => ({ cfg, systemTokens: 93000, chats: [answer('old', 'previous')] }),
    send: () => assert.fail('Starter sent without approval'),
  });
  await load('one');
  const starters = () => [...$('aiMessages').querySelectorAll('.ai-empty button')];
  assert.equal(starters().length, 0);
  $('aiNew').onclick();
  const examples = starters(), prompt = $('aiPrompt');
  assert.equal(examples.length, 3);
  assert.equal(examples.filter(b => b.textContent.includes('3D')).length, 1);
  assert.match(examples[1].textContent, /panel/);
  assert.match(examples[2].textContent, /chat/);
  const empty = $('aiEstimate').textContent;
  for (const b of examples) {
    assert.equal(b.type, 'button');
    await b.onclick();
    assert.equal(prompt.value, b.textContent);
    assert.notEqual($('aiEstimate').textContent, empty);
    assert.equal(w.document.activeElement, prompt);
  }
  prompt.value = 'Use a green background.';
  prompt.oninput();
  await examples[1].onclick();
  assert.equal(prompt.value, 'Use a green background.\n' + examples[1].textContent);
  assert.deepEqual(calls, []);
  assert.equal($('aiStop').hidden, true);
  assert.equal($('aiHistory').options.length, 2);
});

for (const provider of ['anthropic', 'openai', 'custom']) test(provider + ' sends the same complete UTF-8 prefix across turns, attachments and new chats', async t => {
  const bodies = [];
  const { env, requests, manual, ai } = await providerSession(t, (_n, _request, raw) => {
    bodies.push(Buffer.from(raw));
    const events = provider === 'anthropic'
      ? [{ message: { usage: { input_tokens: 11, cache_creation_input_tokens: 20, cache_read_input_tokens: 70 } } },
        { delta: { text: 'ok' } }, { type: 'message_stop', usage: { output_tokens: 1 } }]
      : [{ choices: [{ delta: { content: 'ok' } }] }, { usage: provider === 'custom'
          ? { prompt_cache_hit_tokens: 70, prompt_cache_miss_tokens: 31, completion_tokens: 1 }
          : { prompt_tokens: 101, prompt_tokens_details: { cached_tokens: 70 }, completion_tokens: 1 } }, '[DONE]'];
    return new Response(events.map(e => 'data: ' + (typeof e === 'string' ? e : JSON.stringify(e)) + '\n\n').join(''));
  }, provider);
  await env.load('one');
  await env.submit('First question');
  env.$('aiScript').checked = true;
  env.$('aiScript').onchange();
  await env.submit('Next message');
  env.$('aiNew').onclick();
  await env.submit('Nowy wątek');
  assert.equal((await ai.history('one')).chats.length, 2);
  assert.equal(requests.length, 3);
  assert.match(requests[1].messages.at(-1).content, /local x = 1/);
  assert.equal(requests[2].messages.at(-1).content, 'Nowy wątek');
  const first = requests[0];
  const prefix = Buffer.from(provider === 'anthropic' ? '{"system":' + JSON.stringify(first.system)
    : '{"messages":[' + JSON.stringify(first.messages[0]));
  for (const [i, body] of bodies.entries()) {
    assert.ok(body.subarray(0, prefix.length).equals(prefix), 'prefix changed at request ' + i);
    const data = requests[i];
    if (provider === 'anthropic') {
      assert.equal(data.system[1].text, manual);
      assert.deepEqual(data.system[1].cache_control, { type: 'ephemeral' });
    } else assert.ok(data.messages[0].content.endsWith(manual));
  }
  const stats = env.$('aiMessages').querySelector('.ai-usage').textContent;
  assert.match(stats, /Input tokens 101/);
  assert.match(stats, /Cache read 70/);
  assert.ok(stats.includes('Uncached input ' + (provider === 'anthropic' ? 11 : 31)));
});

test('reloading AI after a disk change updates the chat and keeps the unsent draft', async t => {
  let reply = 'before';
  const env = view(t, {
    history: async () => ({ cfg, chats: [answer('thread', reply)] }),
    send: () => assert.fail('Unexpected send'),
  });
  await env.load('one');
  env.$('aiPrompt').value = 'a private draft';
  reply = 'updated on disk';
  await env.window.luaAI.reload();
  assert.match(env.$('aiMessages').textContent, /updated on disk/);
  assert.equal(env.$('aiPrompt').value, 'a private draft');
});
