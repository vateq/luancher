'use strict';
const { contextBridge, ipcRenderer } = require('electron');

const invoke = (channel, ...args) => ipcRenderer.invoke(channel, ...args);

contextBridge.exposeInMainWorld('luancher', {
  getState: () => invoke('state:get'),
  update: { check: () => invoke('update:check'), install: () => invoke('update:install') },
  setAccount: name => invoke('account:set', name),
  loginMicrosoft: () => invoke('account:microsoft'),
  selectAccount: id => invoke('account:select', id),
  removeAccount: id => invoke('account:remove', id),
  setOption: (key, value) => invoke('option:set', key, value),
  saveInstance: instance => invoke('instance:save', instance),
  createInstance: data => invoke('instance:create', data),
  deleteInstance: id => invoke('instance:delete', id),
  selectInstance: id => invoke('instance:select', id),
  listVersions: () => invoke('versions:list'),
  play: (id, accountId) => invoke('game:play', id, accountId),
  stop: (runId, instanceId) => invoke('game:stop', runId, instanceId),
  openFolder: (id, sub) => invoke('folder:open', id, sub),
  listScripts: id => invoke('scripts:list', id),
  readScript: (id, name) => invoke('scripts:read', id, name),
  writeScript: (id, name, content) => invoke('scripts:write', id, name, content),
  deleteScript: (id, name) => invoke('scripts:delete', id, name),
  mods: {
    search: (id, query, offset, sort) => invoke('mods:search', id, query, offset, sort),
    list: id => invoke('mods:list', id),
    install: (id, projectId) => invoke('mods:install', id, projectId),
    toggle: (id, file, enabled) => invoke('mods:toggle', id, file, enabled),
    remove: (id, file) => invoke('mods:remove', id, file),
  },
  addons: {
    list: id => invoke('addons:list', id),
    set: (id, addonId, enabled) => invoke('addons:set', id, addonId, enabled),
  },
  imports: {
    list: id => invoke('imports:list', id),
    install: (id, importId) => invoke('imports:install', id, importId),
    remove: (id, importId) => invoke('imports:remove', id, importId),
  },
  docs: {
    get: () => invoke('docs:get'),
    api: () => invoke('docs:api'),
    completions: () => invoke('docs:completions'),
    open: () => invoke('docs:open'),
  },
  copy: text => invoke('clipboard:write', text),
  bridge: {
    available: (id, pid) => invoke('bridge:available', id, pid),
    list: id => invoke('bridge:list', id),
    status: (id, pid) => invoke('bridge:status', id, pid),
    debugBreakpoints: (id, name, lines, pid) => invoke('bridge:debugBreakpoints', id, name, lines, pid),
    debugState: (id, pid) => invoke('bridge:debugState', id, pid),
    debugCommand: (id, command, pid) => invoke('bridge:debugCommand', id, command, pid),
    scripts: (id, pid) => invoke('bridge:scripts', id, pid),
    logs: (id, since, pid) => invoke('bridge:logs', id, since, pid),
    eval: (id, code, pid) => invoke('bridge:eval', id, code, pid),
    run: (id, name, pid) => invoke('bridge:run', id, name, pid),
    reset: (id, pid) => invoke('bridge:reset', id, pid),
  },
  window: action => invoke('window:' + action),
  on: (channel, fn) => {
    const allowed = ['progress', 'log', 'status', 'window', 'link'];
    if (!allowed.includes(channel)) return;
    ipcRenderer.on(channel, (_e, payload) => fn(payload));
  },
});
