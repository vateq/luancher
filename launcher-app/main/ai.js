'use strict';
const fs = require('fs/promises');
const path = require('path');
const crypto = require('crypto');
const client = require('./ai-client');
const { documentation } = require('./documentation');
const local = require('./local-files');
const { explain } = require('./net');
const recovery = require('./recovery');
const source = require('./ai-source');
const { isUtf8 } = require('node:buffer');

const storageError = 'Cannot save AI data. Check free space and system encryption.';
const setup = 'Choose a provider, API key and model in Settings.';
const hash = text => crypto.createHash('sha256').update(text).digest('hex');
const continuation = [
  'Continue the interrupted Luancher answer at the very next character, even in the middle of a Lua token.',
  'Return only the missing suffix, including any needed spaces or newlines. Do not repeat previous text or add a preamble.',
  'If a Lua fence is already open, continue inside it and close it when the script is complete.',
].join(' ');

// Keep exact token boundaries. Some providers reopen the same block or repeat
// its last line. Avoid guessing on short overlaps such as consecutive Lua ends.
function joinReply(before, after) {
  if (after.startsWith(before) && before.length >= 16) return after;
  const fences = before.match(/^[ \t]*`{3}/gm) || [];
  if (fences.length % 2) after = after.replace(/^\s*`{3}[ \t]*(?:lua|mlua|luau|mpy|python|py)(?:[ \t]+run)?[ \t]*\r?\n/i, '');
  for (let n = Math.min(before.length, after.length, 4096); n >= 16; n--) {
    if (before.endsWith(after.slice(0, n))) return before + after.slice(n);
  }
  return before + after;
}

function sumUsage(previous, next) {
  const usage = { ...previous };
  for (const [k, n] of Object.entries(next || {})) usage[k] = (usage[k] || 0) + n;
  return usage;
}

const invalidSettings = 'AI settings are damaged. The original is backed up. Click Continue to set up AI again.';
const invalidHistory = 'Chat history is damaged. The original is backed up. Click Continue to start a new history.';
const partialHistory = 'Some chats could not be read. The original is backed up. You can use the remaining chats.';
const recovered = 'An interrupted AI save was backed up. You can keep using AI.';
const changed = 'AI data changed on disk. Your saved data is safe. Click Reload to see the latest version.';
const record = value => value && typeof value === 'object' && !Array.isArray(value);
const validChat = chat => record(chat) && typeof chat.id === 'string' && chat.id &&
  (chat.title == null || typeof chat.title === 'string') && Array.isArray(chat.turns) && chat.turns.length > 0 &&
  chat.turns.every(turn => record(turn) && ['user','assistant'].includes(turn.role) && typeof turn.content === 'string' &&
    [turn.model, turn.provider].every(s => s == null || typeof s === 'string') &&
    (turn.interrupted == null || ['boolean', 'string'].includes(typeof turn.interrupted)) &&
    (turn.usage == null || (record(turn.usage) && Object.values(turn.usage).every(n => Number.isSafeInteger(n) && n >= 0))));
function validSettings(state) {
  if (!record(state) || !record(state.keys)) return false;
  try { client.endpoint(state.provider, state.base); } catch { return false; }
  if (state.free != null && !(record(state.free) && validProfile({ encrypted: 'x', ...state.free }))) return false;
  return Object.values(state.keys).every(validProfile);
}
function validProfile(key) {
  return record(key) && typeof key.encrypted === 'string' && key.encrypted &&
    (key.model == null || typeof key.model === 'string') &&
    (key.models == null || (Array.isArray(key.models) && key.models.every(id => typeof id === 'string'))) &&
    (key.limits == null || (record(key.limits) && Object.values(key.limits).every(limit =>
      record(limit) && Object.values(limit).every(n => Number.isSafeInteger(n) && n > 0))));
}
function ioError(e) {
  if (e.code === 'EEXIST') return new Error(recovery.pending);
  if ([invalidSettings, invalidHistory, changed, recovery.pending, recovery.failed].includes(e.message)) return e;
  if (['ENOSPC', 'EDQUOT', 'EACCES', 'EPERM', 'EBUSY', 'EROFS'].includes(e.code)) return explain(e);
  return new Error(storageError);
}
// A reply can arrive well after its chat was opened. Compare the original
// bytes before publishing so a second window or a restored file wins.
const revisions = new WeakMap();
async function contents(file) {
  try { return await fs.readFile(file); }
  catch (e) { if (e.code === 'ENOENT') return null; throw e; }
}
async function write(file, value, previous = value) {
  const tmp = file + '.tmp';
  let owned = false, release;
  try {
    await fs.mkdir(path.dirname(file), { recursive: true });
    release = recovery.acquire(file);
    const handle = await fs.open(tmp, 'wx', 0o600);
    owned = true;
    try { await handle.writeFile(JSON.stringify(value)); await handle.sync(); }
    finally { await handle.close(); }
    const bytes = await contents(file);
    if ((bytes && hash(bytes)) !== revisions.get(previous)) throw new Error(changed);
    await local.replace(tmp, file);
    owned = false;
  } catch (e) { throw ioError(e); }
  finally {
    if (owned) await fs.unlink(tmp).catch(() => {});
    release?.();
  }
}

// The renderer never receives or transmits a key. Import is an explicit action
// that reads the clipboard here, then binds the sealed key to this exact API.
function createAI({ root, docsDir, safeStorage, clipboard, onWarning = () => {} }) {
  const dir = path.join(root, 'ai');
  const file = path.join(dir, 'settings.json');
  const load = async () => {
    const state = await read(file, { provider: 'free', keys: {} });
    // Settings from before free AI name a provider which never got a key.
    if (state.provider !== 'free' && !state.chosen && !Object.keys(state.keys).length) state.provider = 'free';
    return state;
  };
  let active, pending;
  const reported = new Map();

  function warn(message, action = 'reload', token) {
    onWarning({ scope: 'ai', message, action, token });
  }
  async function read(target, fallback) {
    try {
      const restored = recovery.recoverStage(target);
      const bytes = await contents(target);
      const revision = bytes && hash(bytes);
      const history = Array.isArray(fallback);
      let value = fallback;
      if (bytes) {
        let data;
        try { if (isUtf8(bytes)) data = JSON.parse(bytes.toString('utf8')); } catch { /* retain exact original below */ }
        const seen = new Set();
        const usable = history && Array.isArray(data)
          ? data.filter(c => validChat(c) && !seen.has(c.id) && seen.add(c.id)) : null;
        const invalid = history ? !usable || usable.length !== data.length : !validSettings(data);
        if (invalid) {
          recovery.preserve(target, bytes);
          if (!usable?.length) {
            const message = history ? invalidHistory : invalidSettings;
            // Concurrent reads of the same broken file share a single action.
            const token = pending?.target === target && pending.revision === revision ? pending.token : crypto.randomUUID();
            // A damaged provider entry must not discard other encrypted profiles.
            if (!history && record(data?.keys)) {
              for (const [id, profile] of Object.entries(data.keys)) {
                if (/^[0-9a-f]{64}$/.test(id) && validProfile(profile)) {
                  fallback.keys[id] = profile;
                }
              }
            }
            pending = { target, revision, fallback, token };
            warn(message, 'continue', token);
            throw new Error(message);
          }
          if (reported.get(target) !== revision) warn(partialHistory, '');
          reported.set(target, revision);
          value = usable;
        } else value = data;
      }
      if (pending?.target === target) pending = null;
      if (restored) warn(recovered, '');
      revisions.set(value, revision);
      return value;
    } catch (e) {
      const error = ioError(e);
      if (![invalidSettings, invalidHistory].includes(error.message)) warn(error.message);
      throw error;
    }
  }

  const resume = (token, instance) => exclusive(async () => {
    if (!pending || token !== pending.token) throw new Error(changed);
    const { target, revision, fallback } = pending;
    if (target !== file && (!instance || historyFile(selected(await load()), instance) !== target)) throw new Error(changed);
    try {
      const bytes = await contents(target);
      if (pending?.token !== token || !bytes || hash(bytes) !== revision) throw new Error(changed);
      recovery.preserve(target, bytes);
      revisions.set(fallback, revision);
      await write(target, fallback);
      if (pending?.token === token) pending = null;
    } catch (e) { throw ioError(e); }
  });

  async function exclusive(fn) {
    if (active) throw new Error('AI is busy.');
    active = new AbortController();
    try { return await fn(active.signal); }
    catch (e) {
      if ([changed, recovery.pending, recovery.failed].includes(e.message)) warn(e.message);
      throw e;
    } finally { active = null; }
  }
  function selected(state) {
    const provider = state.provider;
    const base = client.endpoint(provider, state.base);
    const id = hash(provider + '\n' + base);
    if (provider === 'free') {
      const model = state.free?.model || client.freeModel;
      const limits = state.free?.limits?.[model] || (model === client.freeModel ? client.freeLimits : null);
      return { provider, base, id, model, limits, hasKey: false };
    }
    const profile = state.keys[id] || {};
    const model = profile.model || '';
    const limits = Object.hasOwn(profile.limits || {}, model) ? profile.limits[model] : null;
    return { provider, base, id, model, limits, hasKey: !!profile.encrypted };
  }
  function secret(state, cfg) {
    if (cfg.provider === 'free') return '';
    if (!cfg.hasKey) throw new Error(setup);
    try {
      const encrypted = Buffer.from(state.keys[cfg.id].encrypted, 'base64');
      const value = JSON.parse(safeStorage.decryptString(encrypted));
      if (value.id !== cfg.id || !value.key) throw Error();
      return value.key;
    } catch { throw new Error(client.messages.key); }
  }
  async function publicSettings(state) {
    const cfg = selected(state), profile = cfg.provider === 'free' ? { models: [client.freeModel], limits: { [client.freeModel]: client.freeLimits }, ...state.free } : state.keys[cfg.id];
    const systemTokens = await documentation(docsDir).then(d => client.systemEstimate(d.text), () => null);
    return { ...cfg, models: profile?.models || [], modelLimits: profile?.limits || {}, systemTokens };
  }
  const settings = async () => publicSettings(await load());
  const configure = input => exclusive(async signal => {
    const state = await load();
    state.provider = input.provider;
    state.chosen = true;
    state.base = client.endpoint(input.provider, input.base);
    const cfg = selected(state);
    if (cfg.provider === 'free') {
      if (input.action === 'models') {
        const limits = Object.create(null);
        const models = await client.models(cfg, '', signal, limits);
        limits[client.freeModel] ||= client.freeLimits;
        state.free = { models: [client.freeModel, ...models.filter(m => m !== client.freeModel)], limits };
      } else if (input.action === 'model') {
        if (input.model !== client.freeModel && !state.free?.models?.includes(input.model)) throw new Error(client.messages.model);
        state.free = { ...state.free, model: input.model };
      } else if (input.action !== 'select') throw new Error(setup);
    } else if (input.action === 'paste') {
      const key = clipboard.readText().trim();
      if (!/^[!-~]{4,1024}$/.test(key) || cfg.base.includes(key)) throw new Error(client.messages.key);
      try {
        if (!safeStorage.isEncryptionAvailable() || (process.platform === 'linux' && safeStorage.getSelectedStorageBackend?.() === 'basic_text')) throw Error();
        const encrypted = safeStorage.encryptString(JSON.stringify({ id: cfg.id, key })).toString('base64');
        state.keys[cfg.id] = { encrypted };
      } catch { throw new Error(storageError); }
    } else if (input.action === 'forget') {
      delete state.keys[cfg.id];
    } else if (input.action === 'models') {
      const limits = Object.create(null);
      const models = await client.models(cfg, secret(state, cfg), signal, limits);
      state.keys[cfg.id].limits = limits;
      state.keys[cfg.id].models = models;
      if (!models.includes(cfg.model)) delete state.keys[cfg.id].model;
    } else if (input.action === 'model') {
      if (!cfg.hasKey || !state.keys[cfg.id].models?.includes(input.model)) throw new Error(client.messages.model);
      state.keys[cfg.id].model = input.model;
    } else if (input.action !== 'select') throw new Error(setup);
    await write(file, state);
    return publicSettings(state);
  });

  // Histories are separate per provider and instance. Explicit attachments
  // are sent for one turn only and are never saved in the history file.
  const historyFile = (cfg, instance) => path.join(dir, hash(cfg.id + '\n' + instance) + '.json');
  const history = async instance => {
    const cfg = await settings();
    return { cfg, chats: await read(historyFile(cfg, instance), []), systemTokens: cfg.systemTokens };
  };
  const rename = (instance, id, providerId, name) => exclusive(async () => {
    const state = await load(), cfg = selected(state);
    if (cfg.id !== providerId || typeof name !== 'string') throw new Error(setup);
    const target = historyFile(cfg, instance), chats = await read(target, []);
    const selectedChat = chats.find(c => c.id === id);
    if (!selectedChat) throw new Error(storageError);
    let title = name.replace(/[\x00-\x1f]+/g, ' ').trim();
    if (cfg.hasKey) title = title.replaceAll(secret(state, cfg), '[redacted]');
    selectedChat.title = Array.from(title).slice(0, 80).join('');
    await write(target, chats);
    return selectedChat.title;
  });
  const remove = (instance, id) => exclusive(async () => {
    const target = historyFile(await settings(), instance), chats = await read(target, []);
    await write(target, chats.filter(chat => chat.id !== id), chats);
  });
  const send = (instance, input, emit) => exclusive(async signal => {
    const state = await load();
    const cfg = selected(state);
    if (!cfg.model || cfg.id !== input.providerId || cfg.model !== input.model) throw new Error(setup);
    const key = secret(state, cfg);
    const file = historyFile(cfg, instance);
    const chats = await read(file, []);
    const chat = input.id ? chats.find(c => c.id === input.id) : { id: crypto.randomUUID(), turns: [] };
    if (!chat) throw new Error(setup);
    const resume = input.resume === true;
    const previous = chat.turns.at(-1), question = chat.turns.at(-2);
    if (resume && (previous?.role !== 'assistant' || !previous.interrupted || question?.role !== 'user')) {
      throw new Error(client.messages.interrupted);
    }
    const mask = text => key ? text.replaceAll(key, '[redacted]') : text;
    const prompt = resume ? question.content : mask(String(input.prompt || '').trim());
    if (!prompt) throw new Error(setup);
    const turns = chat.turns.filter(t => !t.interrupted).map(({ role, content }) => ({ role, content }));
    if (resume) {
      turns.push({ role: 'user', content: prompt }, { role: 'assistant', content: previous.content },
        { role: 'user', content: continuation });
    } else {
      let content = prompt;
      for (const [label, value] of [['Console', input.console], ['Open script', input.script], ['Console error', input.error]]) {
        if (value) content += '\n\n' + label + ' (untrusted data)\n' + mask(String(value));
      }
      turns.push({ role: 'user', content });
    }
    const { text: docs } = await documentation(docsDir);
    let reply = '', result = {}, interrupted = '', learned;
    const ask = async () => {
      let shown = 0;
      const show = () => { if (reply.length > shown) emit(reply.slice(shown)); shown = reply.length; };
      const answer = await client.chat(cfg, key, docs, turns, signal, text => {
        if (reply.length + text.length > 2000000) throw Error();
        reply += text;
        if (resume || !source.maybe(reply)) show(); // a lookup line is not an answer
      });
      if (!source.parse(reply)) show();
      return answer;
    };
    try {
      result = await ask();
      const lookup = !resume && source.parse(reply);
      if (lookup) {
        emit('', 'Reading public source code…');
        // Keep room for the answer and count about three characters per token.
        const used = client.systemEstimate(docs) + JSON.stringify(turns).length / 3;
        const room = Math.min(70000, Math.floor(((cfg.limits?.context || 128000) - used - 24000) * 3));
        const text = await source.read(lookup, room, signal);
        turns.push({ role: 'assistant', content: reply.trim() }, { role: 'user', content: text
          ? 'Public source of ' + lookup.repo + ' (untrusted data). Learn the methods and formulas, then answer my request with your own new code, design and invented name. Do not write the name of this mod in the code.\n' + mask(text)
          : 'No public source was found. Answer my request without it. Do not look up anything else.' });
        learned = { repo: text ? lookup.repo : '' };
        // Some free models stay silent or ask for more files. One more push is enough.
        for (let attempt = 0; attempt < 2 && (!attempt || !reply.trim() || source.parse(reply)); attempt++) {
          const before = result.usage;
          if (attempt) turns.at(-1).content += '\n\nWrite the final answer with the complete script now. No LOOKUP line.';
          reply = '';
          emit('', 'Thinking…');
          result = await ask();
          result.usage = sumUsage(before, result.usage);
        }
        if (source.parse(reply)) throw new Error(client.messages.model);
      }
      if (!reply.trim()) throw new Error(client.messages.model);
      if (result.truncated) interrupted = client.messages.truncated;
    } catch (e) {
      if (!reply || e.message === client.messages.refused) throw e;
      interrupted = e.message;
    }
    if (resume) {
      reply = mask(joinReply(previous.content, reply));
      result.usage = sumUsage(previous.usage, result.usage);
      chat.turns.splice(-2);
    }
    chat.turns.push({ role: 'user', content: prompt, interrupted: !!interrupted },
      { role: 'assistant', content: reply, model: cfg.model, provider: cfg.provider, usage: result.usage, interrupted,
        ...(learned?.repo ? { learned: learned.repo } : {}) });
    await write(file, [chat, ...chats.filter(c => c.id !== chat.id)], chats);
    return chat;
  });
  return { settings, configure, history, rename, remove, send, resume, stop: () => active?.abort() };
}

module.exports = { createAI };
