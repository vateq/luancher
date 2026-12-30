'use strict';
const assert = require('node:assert/strict');
const flush = () => new Promise(resolve => setImmediate(resolve));
function pending() {
  let finish;
  const promise = new Promise(resolve => { finish = resolve; });
  return { promise, finish };
}

// Uses the in-memory VS Code host and its fake timers. A status response can
// arrive several ticks later than the debug state acquired on the bridge thread.
async function exercise(Session) {
  async function start(options = {}) {
    const bridge = { token: 'first', port: 1100, dir: 'game' };
    const game = { bridge, state: { paused: false }, status: { running: [] }, calls: [], messages: [] };
    const session = new Session({
      findBridge: () => game.bridge, scriptName: () => 'short.mlua',
      request: async (target, method, route, body) => {
        game.calls.push(route);
        assert.equal(target, bridge);
        if (game.bridge !== bridge) throw Error('Game closed');
        if (route === '/execute' && options.error) throw Error('main failed');
        if (route === '/debug/state') return game.state;
        if (route === '/status') return game.status;
        if (route === '/debug/command') { game.cmd = body.command; return game.command || { ok: true }; }
        return { ok: true };
      },
    });
    game.session = session;
    game.events = kind => game.messages.filter(m => m.event === kind);
    game.send = (command, args = {}) => session.handleMessage({ type: 'request', command, arguments: args });
    game.poll = async count => {
      for (let i = 0; i < count; ++i) { await session.poll(); await flush(); }
    };
    game.pause = id => { game.state = { paused: true, script: 'short.mlua', line: 2 + id, id }; };
    session.onDidSendMessage(event => game.messages.push(event));
    await game.send('initialize');
    await game.send('launch', { program: 'short.mlua', ...options });
    await game.send('configurationDone');
    return game;
  }

  const quick = await start();
  assert.equal(quick.events('initialized').length, 1);
  assert.equal(quick.session.idle, 0);
  await quick.poll(3);
  assert.equal(quick.session.idle, 3);
  assert.equal(quick.events('terminated').length, 0);
  await quick.poll(3);
  assert.equal(quick.calls.filter(r => r === '/status').length, 4);
  assert.equal(quick.events('terminated').length, 1);
  await quick.send('disconnect');
  assert.equal(quick.events('terminated').length, 1);
  assert.ok(!quick.calls.includes('/reset'));

  const job = await start();
  await job.poll(3);
  const old = pending();
  job.status = old.promise;
  await job.poll(1);
  job.pause(1);
  await job.poll(2);
  assert.equal(job.session.polling, false);
  assert.equal(job.calls.filter(r => r === '/status').length, 4);
  assert.equal(job.events('stopped').length, 1);
  assert.equal(job.session.idle, 0, 'pausing must reset earlier idle polls');
  await job.send('next');
  assert.equal(job.cmd, 'step');
  old.finish({ running: [] });
  await flush();
  assert.equal(job.session.idle, 0, 'a stale pre-pause status must not end the session after Step');
  job.pause(2);
  await job.poll(1);
  assert.equal(job.events('stopped').at(-1).body.reason, 'step');
  const late = pending();
  job.command = late.promise;
  const stepping = job.send('stepIn');
  job.pause(3);
  await job.poll(1);
  late.finish({ ok: true });
  await stepping;
  await job.poll(1);
  assert.equal(job.session.paused?.id, 3, 'a late acknowledgment must not discard the new stop');
  assert.equal(job.events('stopped').length, 3);
  await job.send('continue');
  job.state = { paused: false };
  job.status = { running: ['short.mlua'] };
  await job.poll(4);
  assert.equal(job.session.idle, 0);
  job.status = { running: [] };
  await job.poll(4);
  assert.equal(job.events('terminated').length, 1);

  const error = await start({ error: true });
  assert.match(error.events('output').at(-1).body.output, /main failed/);
  assert.equal(error.events('terminated').length, 1);
  assert.ok(!error.calls.includes('/reset'));
  for (const replacement of [null, { port: 1101, token: 'second' }]) {
    const closed = await start();
    closed.pause(1);
    await closed.poll(1);
    closed.bridge = replacement;
    await closed.poll(2);
    assert.equal(closed.events('terminated').length, 1, 'closed game or a different instance');
    assert.ok(!closed.calls.includes('/reset'));
  }
  const rejected = new Session({ findBridge: () => null });
  const ends = [];
  rejected.onDidSendMessage(m => { if (m.event === 'terminated') ends.push(m); });
  await rejected.on_launch({}, { program: 'short.mlua' });
  await rejected.on_disconnect({});
  assert.equal(ends.length, 1);
  console.log('Debug sessions: short run, pause, step, delayed responses, error, disconnect and game closure passed.');
}
module.exports = { exercise };
