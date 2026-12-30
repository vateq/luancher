'use strict';
const fs = require('fs');
const path = require('path');
const paths = require('./paths');

const DEFAULT_INSTANCE = {
  id: 'glowna',
  name: 'Luancher 26.3',
  mcVersion: '26.3',
  loader: 'fabric',
  loaderVersion: null,
  memoryMb: 4096,
  width: 1280,
  height: 720,
  jvmArgs: '',
  javaPath: '',
  icon: 'grass',
};

const DEFAULTS = {
  accounts: [],
  activeAccount: null,
  selected: 'glowna',
  closeOnLaunch: false,
  instances: [DEFAULT_INSTANCE],
};

const recovery = require('./recovery');
const damaged = 'Some settings, accounts or instances could not be read. The original is backed up. Review the list, then click Continue to save what was recovered.';
const locked = 'Cannot read settings. Your files are unchanged. Check folder permissions, then click Reload.';
const recovered = 'An interrupted save was backed up. Check your accounts and instances.';
const cosmetic = 'Invalid display settings were reset. Your original settings are backed up.';
const tmp = paths.config + '.tmp';
const record = value => value && typeof value === 'object' && !Array.isArray(value);
let original = null, blocked = '', notice = '', repaired = false, notify, retryable = false;
function read() {
  try { return fs.readFileSync(paths.config); }
  catch (e) { if (e.code !== 'ENOENT') throw e; return null; }
}

function decode(bytes, staged = false) {
  const text = bytes.toString('utf8');
  if (!bytes.equals(Buffer.from(text))) throw Error();
  const data = JSON.parse(text);
  if (!record(data) || (staged && !Array.isArray(data.instances))) throw Error();
  // Keep usable rows visible without ever writing a filtered list over the original.
  const rows = (items, valid) => {
    const seen = new Set();
    if (!Array.isArray(items)) { blocked = damaged; return []; }
    return items.filter(row => {
      if (!record(row) || !valid(row) || seen.has(row.id)) { blocked = damaged; return false; }
      seen.add(row.id);
      return true;
    });
  };
  const goodName = row => typeof row.name === 'string' && row.name.trim();
  const account = a => goodName(a) && (!a.type || a.type === 'offline' ||
    (a.type === 'msa' && typeof a.uuid === 'string' && a.uuid &&
      (a.expires == null || Number.isFinite(a.expires)) &&
      [a.token, a.refresh].every(v => v == null || typeof v === 'string')));
  const accounts = rows(data.accounts === undefined ? [] : data.accounts,
    a => typeof a.id === 'string' && a.id && account(a));
  if (data.account && (!record(data.account) || !account(data.account))) { delete data.account; blocked = damaged; }
  // Match backup and pack imports, including preview and build suffixes.
  const version = s => typeof s === 'string' && /^\d[\da-z.+_-]{0,40}$/i.test(s) && !s.endsWith('.');
  const instances = rows(data.instances === undefined ? [DEFAULT_INSTANCE] : data.instances,
    i => typeof i.id === 'string' && /^[a-z0-9_-]+$/i.test(i.id) && goodName(i) &&
      (i.mcVersion === undefined || version(i.mcVersion)) && (i.loaderVersion == null || version(i.loaderVersion)) &&
      (i.loader === undefined || ['fabric', 'vanilla'].includes(i.loader)) &&
      [i.javaPath, i.jvmArgs, i.icon].every(v => v == null || typeof v === 'string') &&
      [i.memoryMb, i.width, i.height].every(v => v === undefined || (Number.isFinite(v) && v > 0)))
    .map(i => ({ ...DEFAULT_INSTANCE, ...i }));
  if (!instances.length) { blocked = damaged; instances.push({ ...DEFAULT_INSTANCE }); }
  if (!instances.some(i => i.id === data.selected)) data.selected = instances[0].id;
  // A cosmetic field can be reset independently, without hiding any accounts.
  function reset(object, key) { delete object[key]; repaired = true; }
  const w = data.window;
  if (w !== undefined) {
    if (!record(w)) reset(data, 'window');
    else {
      if (w.maximized !== undefined && typeof w.maximized !== 'boolean') reset(w, 'maximized');
      const bounds = ['x', 'y', 'width', 'height'];
      if (bounds.some(k => w[k] !== undefined) && (!bounds.every(k =>
          Number.isInteger(w[k]) && Math.abs(w[k]) < 100000) || w.width < 1 || w.height < 1)) {
        for (const key of bounds) reset(w, key);
      }
    }
  }
  if (data.closeOnLaunch !== undefined && typeof data.closeOnLaunch !== 'boolean') reset(data, 'closeOnLaunch');
  const hex = v => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v);
  if (data.theme !== undefined && !hex(data.theme)) reset(data, 'theme');
  const look = data.look;
  if (look != null) {
    if (!record(look)) reset(data, 'look');
    else {
      const range = (n, min, max) => Number.isFinite(n) && n >= min && n <= max;
      const checks = {
        accent: hex, secondary: hex, scale: v => range(v, 80, 200), radius: v => range(v, 0, 20),
        patternSize: v => range(v, 16, 64), patternStrength: v => range(v, 0, 100),
        tone: v => ['midnight', 'graphite', 'navy', 'oled', 'tinted', 'forest', 'wine'].includes(v),
        pattern: v => ['grid', 'blueprint', 'dots', 'diagonal', 'hex', 'none'].includes(v),
        glow: v => typeof v === 'boolean', motion: v => typeof v === 'boolean', gridCards: v => typeof v === 'boolean',
      };
      for (const [k, check] of Object.entries(checks)) if (look[k] !== undefined && !check(look[k])) reset(look, k);
    }
  }
  return { ...DEFAULTS, ...data, accounts, instances };
}

function load() {
  original = null;
  retryable = false;
  blocked = notice = '';
  repaired = false;
  const defaults = { ...DEFAULTS, accounts: [], instances: [{ ...DEFAULT_INSTANCE }] };
  let stageError, first;
  try {
    first = !fs.existsSync(paths.config);
    try { if (recovery.recoverStage(paths.config)) notice = recovered; }
    catch (e) { stageError = e.message === recovery.pending ? recovery.pending : recovery.failed; }
    original = read();
  } catch { blocked = locked; return defaults; }
  let value = defaults;
  if (original !== null) {
    try { value = decode(original, first); }
    catch { blocked = damaged; }
    if (blocked || repaired) {
      try { recovery.preserve(paths.config, original); }
      catch { blocked = recovery.failed; return value; }
      if (!blocked) notice = cosmetic;
    }
  }
  if (stageError) {
    retryable = stageError === recovery.pending && !blocked && original !== null;
    blocked = stageError;
  }
  return value;
}

function checkCurrent() {
  const bytes = read();
  if (bytes === original || (original && bytes?.equals(original))) return;
  blocked = recovery.changed;
  notify?.(blocked);
  throw new Error(blocked);
}

// Never silently adopt a different primary or override a damage warning.
// Only lift the temporary pause on a previously verified, unchanged profile.
function retryPending() {
  if (!retryable || blocked !== recovery.pending) return;
  try {
    checkCurrent();
    const moved = recovery.recoverStage(paths.config);
    checkCurrent();
    retryable = false;
    blocked = '';
    if (moved) notice = recovered;
  } catch (e) {
    if (e.message === recovery.pending || blocked === recovery.changed) return;
    blocked = recovery.failed;
  }
  notify?.(blocked || notice);
}

function save(config, consent = false) {
  if (retryable) retryPending();
  if (blocked && !(consent && blocked === damaged)) throw new Error(blocked);
  checkCurrent();
  if (repaired || blocked === damaged) recovery.preserve(paths.config, original);
  fs.mkdirSync(path.dirname(paths.config), { recursive: true });
  const bytes = Buffer.from(JSON.stringify(config, null, 2));
  let owned = false, release;
  try {
    release = recovery.acquire(paths.config);
    const fd = fs.openSync(tmp, 'wx', 0o600);
    owned = true;
    try { fs.writeFileSync(fd, bytes); fs.fsyncSync(fd); }
    finally { fs.closeSync(fd); }
    checkCurrent();
    fs.renameSync(tmp, paths.config);
    original = bytes;
    repaired = false;
    blocked = notice = '';
  } catch (e) {
    if (owned) { try { fs.unlinkSync(tmp); } catch { /* preserved for recovery */ } }
    if (e.code === 'EEXIST' || e.message === recovery.pending) {
      retryable = !blocked && original !== null;
      blocked = recovery.pending;
      notify?.(blocked);
      throw new Error(blocked);
    }
    throw e;
  } finally { release?.(); }
}

function slug(name) {
  const base = name.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/ł/g, 'l')
    .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'instance';
  return base.slice(0, 32);
}

module.exports = {
  load, save: config => save(config), slug, DEFAULT_INSTANCE,
  retryPending,
  get retryDelay() { return retryable && blocked === recovery.pending ? recovery.grace + 500 : 0; },
  resume(config) {
    if (blocked !== damaged) throw new Error(blocked || recovery.changed);
    save(config, true);
  },
  onWarning(fn) { notify = fn; },
  get warning() { return blocked || notice; },
  get action() { return blocked === damaged ? 'continue' : blocked ? 'reload' : ''; },
  get readOnly() { return !!blocked; },
};
