'use strict';
// Free AI: the default, works without a key and never sends one. The network is a stand-in.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { createAI } = require('./ai');
const base = 'https://ai-gateway.kilo.ai/api/v1';

async function setup(t, answer) {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'luancher-free-'));
  t.after(() => fs.rm(root, { recursive: true, force: true }));
  const requests = [];
  t.mock.method(global, 'fetch', async (url, opts) => {
    if (answer) return answer(url, opts);
    requests.push({ url, headers: opts.headers, body: opts.body && JSON.parse(opts.body) });
    if (url === base + '/models') return Response.json({ data: ['kilo-auto/free', 'paid/model', 'some/model:free'].map(id => ({ id, context_length: 100000 })) });
    return new Response(': KILO PROCESSING\n\ndata: {"choices":[{"delta":{"content":"print(1)"},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n');
  });
  const make = () => createAI({ root, clipboard: { readText: () => 'fixture-key' }, docsDir: path.join(__dirname, '../resources/docs'),
    safeStorage: { isEncryptionAvailable: () => true, encryptString: s => Buffer.from(s), decryptString: b => b.toString() } });
  return { root, requests, make };
}

test('a new user can chat at once, without a key', async t => {
  const { requests, make } = await setup(t);
  const ai = make(), cfg = await ai.settings();
  assert.equal(cfg.provider, 'free');
  assert.equal(cfg.model, 'kilo-auto/free');
  assert.equal(cfg.limits.context, 256000);
  let text = '';
  const chat = await ai.send('one', { prompt: 'Print 1', console: 'old line', model: cfg.model, providerId: cfg.id }, part => { text += part; });
  assert.equal(text, 'print(1)');
  assert.equal(chat.turns[0].content, 'Print 1');
  assert.equal(requests[0].url, base + '/chat/completions');
  assert.equal(requests[0].headers.Authorization, undefined);
  assert.equal(requests[0].body.model, 'kilo-auto/free');
  assert.match(requests[0].body.messages.at(-1).content, /Console \(untrusted data\)\nold line/);
  assert.equal(await ai.rename('one', chat.id, cfg.id, 'Name'), 'Name');
});

test('only free models are offered and the choice is kept', async t => {
  const { make } = await setup(t);
  const list = await make().configure({ provider: 'free', action: 'models' });
  assert.deepEqual(list.models, ['kilo-auto/free', 'some/model:free']);
  await assert.rejects(make().configure({ provider: 'free', action: 'model', model: 'paid/model' }));
  await make().configure({ provider: 'free', action: 'model', model: 'some/model:free' });
  assert.equal((await make().settings()).model, 'some/model:free');
});

test('another provider is an option, and settings without any key move to free AI', async t => {
  const { root, make } = await setup(t);
  await make().configure({ provider: 'anthropic', action: 'select' });
  assert.equal((await make().settings()).provider, 'anthropic');
  await make().configure({ provider: 'free', action: 'select' });
  assert.equal((await make().settings()).provider, 'free');
  await fs.writeFile(path.join(root, 'ai', 'settings.json'), '{"provider":"openai","keys":{}}');
  assert.equal((await make().settings()).provider, 'free');
});

for (const found of [true, false]) test('the AI ' + (found ? 'learns from public GitHub source' : 'goes on when there is no public source'), async t => {
  const source = require('./ai-source');
  assert.deepEqual(source.parse('LOOKUP some/mod: Scaffold.java, PlayerUtils'), { repo: 'some/mod', words: ['scaffold', 'playerutils'] });
  for (const bad of ['LOOKUP ../..: File', 'LOOKUP a/b/c: File', 'LOOKUP a/b: File\nmore', 'Use LOOKUP a/b: File', 'LOOKUP a/b?x: File']) {
    assert.equal(source.parse(bad), null, bad);
  }
  {
    const urls = [], bodies = [], states = [];
    const { make } = await setup(t, async (url, opts) => {
      if (url.startsWith(base)) {
        bodies.push(JSON.parse(opts.body));
        const parts = bodies.length === 1 || (!found && bodies.length === 2) ? ['LOOK', 'UP some/mod: Scaffold'] : ['Own ', 'script'];
        return new Response(parts.map(content => 'data: ' + JSON.stringify({ choices: [{ delta: { content } }] }) + '\n\n').join('') +
          'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n');
      }
      urls.push(url);
      assert.deepEqual(Object.keys(opts.headers), ['User-Agent']);
      if (!found) return new Response('', { status: 404 });
      if (url.includes('api.github.com')) return Response.json({ tree: [{ type: 'blob', path: 'src/Scaffold.java', size: 50 },
        { type: 'blob', path: 'src/Other.java', size: 50 }, { type: 'blob', path: 'scaffold.png', size: 5 }] });
      return new Response('import a.b;\nreach = 4.5;');
    });
    const ai = make(), cfg = await ai.settings();
    let text = '';
    const chat = await ai.send('one', { prompt: 'Like that mod', model: cfg.model, providerId: cfg.id },
      (part, state) => { text += part; if (state) states.push(state); });
    assert.equal(text, 'Own script', 'the lookup line is never shown');
    assert.equal(states[0], 'Reading public source code…');
    assert.deepEqual(chat.turns.map(turn => turn.content), ['Like that mod', 'Own script']);
    assert.equal(chat.turns[1].learned, found ? 'some/mod' : undefined);
    assert.equal(urls.length, found ? 2 : 1);
    assert.ok(urls.every(url => !url.includes('Like')));
    const last = bodies[1].messages.at(-1).content;
    assert.equal(bodies.length, found ? 2 : 3, 'a second lookup is answered with one more push');
    assert.match(last, found ? /untrusted data[\s\S]*src\/Scaffold\.java\nreach = 4\.5;/ : /without it/);
    assert.equal((await ai.history('one')).chats[0].turns.length, 2);
  }
});
