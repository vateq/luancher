'use strict';
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { declarations } = require('./check_public');

function returns(fn, source) {
  const values = [];
  function walk(node) {
    if (!node || typeof node !== 'object' || node.type === 'FunctionDeclaration') return;
    if (node.type === 'ReturnStatement') {
      if (node.arguments.length) values.push(node.arguments.map(arg => source.slice(...arg.range)).join(', '));
    } else for (const child of Object.values(node)) walk(child);
  }
  walk(fn.body);
  return values;
}
function resultBodies() {
  const dir = path.join(__dirname, '../lua-mod/src/main/resources/assets/luancher/lua');
  const results = new Map();
  declarations(['services','ui','prelude'].map(name => fs.readFileSync(path.join(dir, name+'.lua'), 'utf8')),
    (key, node, source) => {
      if (node.type === 'FunctionDeclaration') results.set(key, returns(node, source));
    });
  return results;
}
function verifyResults(api) {
  const actual = resultBodies();
  const published = new Map([...api.services, ...api.classes].flatMap(g =>
    g.items.map(i => [g.name + (i.sep || '.') + i.name, i.type])));
  const groups = fs.readFileSync(path.join(__dirname, 'result_types.py'), 'utf8')
    .match(/LUA_PROCEDURES = """([\s\S]*?)"""/)[1].trim().split(/\r?\n/);
  let count = 0;
  for (const row of groups) {
    const [type, group, ...keys] = row.split(/\s+/);
    assert.equal(type, 'void');
    for (const key of keys) {
      const full = group + key;
      assert.deepEqual(actual.get(full), [], full + ' now has a return value or moved. Review its signature.');
      assert.equal(published.get(full), type, full);
      count++;
    }
  }
  console.log(count + ' Lua procedures checked for value-bearing returns.');
}
module.exports = { resultBodies, verifyResults };
