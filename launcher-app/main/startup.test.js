'use strict';
// Offline import/parse benchmark. Never run Electron, app.js or a browser.
// Run from launcher-app with node main/startup.test.js in fresh processes.
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const Module = require('node:module');
const base = path.join(__dirname, '../ui');
const read = f => fs.readFileSync(f, 'utf8');
const cached = new Set(Object.keys(require.cache));
const oldRoot = process.env.LUANCHER_HOME;
process.env.LUANCHER_HOME = __dirname;
const start = performance.now();
const source = read(path.join(__dirname, 'main.js'));
new vm.Script(source);
const direct = [...source.slice(0, source.indexOf('let win =')).matchAll(/^const .+? = require\('([^']+)'\)/gm)].map(m => m[1]);
if (/^const ai = require\('\.\/ai'\)/m.test(source)) direct.push('./ai');
const original = Module._load;
try {
  Module._load = function (id, ...args) {
    return id === 'electron' ? {} : original.call(this, id, ...args);
  };
  for (const id of direct) require(id);
} finally {
  Module._load = original;
  for (const id of Object.keys(require.cache)) if (!cached.has(id) && path.dirname(id) === __dirname) delete require.cache[id];
  if (oldRoot === undefined) delete process.env.LUANCHER_HOME;
  else process.env.LUANCHER_HOME = oldRoot;
}
const main = performance.now() - start;
const files = [...read(path.join(base, 'index.html')).matchAll(/<script src="([^"]+)"/g)].map(m => m[1]);
assert.ok(files.includes('app.js') && direct.includes('./store'));
const uiStart = performance.now();
let bytes = 0;
for (const file of files) {
  const script = read(path.join(base, file));
  bytes += Buffer.byteLength(script);
  new vm.Script(script, { filename: file });
}
console.log(JSON.stringify({ main: +main.toFixed(2), ui: +(performance.now() - uiStart).toFixed(2),
  direct: direct.filter(n => n.startsWith('.')).length, scripts: files.length, bytes }));
