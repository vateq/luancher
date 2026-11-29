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

function load() {
  try {
    const data = JSON.parse(fs.readFileSync(paths.config, 'utf8'));
    const merged = { ...DEFAULTS, ...data };
    if (!Array.isArray(merged.instances) || merged.instances.length === 0) merged.instances = [DEFAULT_INSTANCE];
    merged.instances = merged.instances.map(i => ({ ...DEFAULT_INSTANCE, ...i }));
    return merged;
  } catch {
    return JSON.parse(JSON.stringify(DEFAULTS));
  }
}

function save(config) {
  fs.mkdirSync(path.dirname(paths.config), { recursive: true });
  const tmp = paths.config + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(config, null, 2));
  fs.renameSync(tmp, paths.config);
}

function slug(name) {
  const base = name.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/ł/g, 'l')
    .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'instance';
  return base.slice(0, 32);
}

module.exports = { load, save, slug, DEFAULT_INSTANCE };
