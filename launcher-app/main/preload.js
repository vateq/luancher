'use strict';
const { contextBridge, ipcRenderer } = require('electron');

const invoke = (channel, ...args) => ipcRenderer.invoke(channel, ...args);

contextBridge.exposeInMainWorld('luancher', {
  getState: () => invoke('state:get'),
  storageFolder: scope => invoke('storage:folder', scope),
  recover: (scope, action, token) => invoke('storage:recover', scope, action, token),
  ai: {
    settings: () => invoke('ai:settings'),
    configure: input => invoke('ai:configure', input),
    history: id => invoke('ai:history', id),
    rename: (id, chat, provider, name) => invoke('ai:rename', id, chat, provider, name),
    remove: (id, chat) => invoke('ai:remove', id, chat),
    send: (id, input) => invoke('ai:send', id, input),
    stop: () => invoke('ai:stop'),
  },
  createScript: (id, name, content) => invoke('scripts:create', id, name, content),
  backup: {
    start: id => invoke('backup:start', id),
    cancel: id => invoke('backup:cancel', id),
  },
  memory: () => invoke('memory:get'),
  gallery: {
    list: (id, type) => invoke('gallery:list', id, type),
    preview: (id, type, item) => invoke('gallery:preview', id, type, item),
    open: (id, type, item) => invoke('gallery:folder', id, type, item),
    trash: (id, type, item) => invoke('gallery:trash', id, type, item),
  },
  crashes: {
    excerpt: (id, name) => invoke('crashes:excerpt', id, name),
    list: id => invoke('crashes:list', id),
    show: (id, name) => invoke('crashes:show', id, name),
  },
  update: {
    check: () => invoke('update:check'), install: () => invoke('update:install'),
    previous: reveal => invoke('update:previous', reveal),
    ready: () => invoke('update:ready'),
  },
  setAccount: name => invoke('account:set', name),
  loginMicrosoft: () => invoke('account:microsoft'),
  confirmMicrosoft: (id, accepted) => invoke('account:confirm', id, accepted),
  selectAccount: id => invoke('account:select', id),
  removeAccount: id => invoke('account:remove', id),
  setOption: (key, value) => invoke('option:set', key, value),
  saveInstance: instance => invoke('instance:save', instance),
  createInstance: data => invoke('instance:create', data),
  importInstance: kind => invoke('instance:import', kind),
  deleteInstance: id => invoke('instance:delete', id),
  selectInstance: id => invoke('instance:select', id),
  listVersions: () => invoke('versions:list'),
  play: (id, accountId) => invoke('game:play', id, accountId),
  stop: (runId, instanceId) => invoke('game:stop', runId, instanceId),
  openFolder: (id, sub) => invoke('folder:open', id, sub),
  listScripts: id => invoke('scripts:list', id),
  readScript: (id, name) => invoke('scripts:read', id, name),
  writeScript: (id, name, content, createOnly = false, expected) => invoke('scripts:write', id, name, content, createOnly, expected),
  scriptHistory: (id, name, version) => invoke('scripts:history', id, name, version),
  deleteScript: (id, name) => invoke('scripts:delete', id, name),
  mods: {
    search: (id, query, offset, sort) => invoke('mods:search', id, query, offset, sort),
    list: id => invoke('mods:list', id),
    updates: id => invoke('mods:updates', id),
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
    profileRun: (id, name, pid) => invoke('bridge:profileRun', id, name, pid),
    profileRead: (id, name, pid, execution) => invoke('bridge:profileRead', id, name, pid, execution),
    reset: (id, pid, name) => invoke('bridge:reset', id, pid, name),
  },
  window: action => invoke('window:' + action),
  on: (channel, fn) => {
    const allowed = ['progress', 'log', 'status', 'window', 'link', 'ai:delta', 'account:review', 'backup:progress', 'instance:progress', 'storage:warning', 'scripts:warning'];
    if (!allowed.includes(channel)) return;
    ipcRenderer.on(channel, (_e, payload) => fn(payload));
  },
});
