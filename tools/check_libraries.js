'use strict';
// Parse Lua independently of the Python generator. Follow exports, factory results,
// prototype aliases and named methods on the objects a public function returns.
const assert = require('node:assert/strict');
const parser = require('../launcher-app/ui/vendor/luaparse/luaparse');

function pathOf(node) {
  if (node?.type === 'MemberExpression') return pathOf(node.base) + node.indexer + node.identifier.name;
  if (node?.type === 'StringLiteral') return node.raw.slice(1, -1);
  if (node?.type === 'IndexExpression') return pathOf(node.base) + '.' + pathOf(node.index);
  return node?.name || '';
}

function exportsOf(text, connectArgs) {
  const tree = parser.parse(text, { luaVersion: '5.1', comments: false });
  const result = body => body.findLast(s => s.type === 'ReturnStatement')?.arguments[0];
  const module = pathOf(result(tree.body));
  const members = new Map(), writes = [], locals = new Map(), names = new Map();
  const isFn = node => node?.type === 'FunctionDeclaration';
  function scan(body) {
    for (const st of body) {
      if (st.type === 'DoStatement') scan(st.body);
      if (isFn(st)) {
        const name = pathOf(st.identifier);
        if (st.isLocal) locals.set(name, st);
        else writes.push([name, st]);
      }
      if (!['LocalStatement', 'AssignmentStatement'].includes(st.type)) continue;
      st.init.forEach((v, i) => {
        const k = pathOf(st.variables[i]);
        if (st.type === 'LocalStatement') locals.set(k, v);
        else writes.push([k, v]);
      });
    }
  }
  scan(tree.body);
  const prototypes = new Set(writes.filter(([k]) => k.endsWith('.__index')).map(([k]) => k.split('.')[0]));
  for (const [k, v] of writes) {
    if (k.startsWith(module + '.') && v.type === 'Identifier' && !prototypes.has(v.name)) names.set(v.name, k);
  }
  const add = (name, fn) => members.set(name, fn.parameters.map(p => p.name || p.raw).join(', '));
  function fields(table, prefix) {
    for (const f of table?.fields || []) if (isFn(f.value)) add(prefix + pathOf(f.key), f.value);
  }
  fields(locals.get(module), module + '.');
  function returned(fn, owner) {
    const value = result(fn.body);
    if (!value) return;
    if (value.type === 'TableConstructorExpression') {
      fields(value, (module === 'Inv' ? 'watch' : 'stopwatch') + ':');
    }
    if (value.type !== 'Identifier') return;
    const prefix = value.name;
    for (const st of fn.body) {
      if (isFn(st) && pathOf(st.identifier.base) === prefix) {
        // An explicit self (function view.SetItems(self, items)) is still a method for callers.
        const self = st.identifier.indexer === '.' && st.parameters[0]?.name === 'self';
        add((owner || prefix) + (self ? ':' : st.identifier.indexer) + st.identifier.identifier.name,
          self ? { parameters: st.parameters.slice(1) } : st);
      }
      if (st.type === 'AssignmentStatement' && st.variables[0].type === 'MemberExpression' && pathOf(st.variables[0].base) === prefix) {
        const key = (owner || prefix) + '.' + st.variables[0].identifier.name;
        if (isFn(st.init[0])) add(key, st.init[0]);
        else if (pathOf(st.init[0].base) === prefix) members.set(key, members.get((owner || prefix) + '.' + st.init[0].identifier.name));
      }
    }
  }
  for (const [key, rhs] of writes) {
    const [root] = key.split(/[.:]/);
    const name = (names.get(root) || root) + key.slice(root.length);
    if (!name.includes(':') && !name.startsWith(module + '.')) continue;
    const value = rhs.type === 'Identifier' ? locals.get(rhs.name) : rhs;
    if (isFn(value)) {
      add(name, value);
      returned(value);
    } else if (value?.type === 'CallExpression') {
      const callee = pathOf(value.base);
      if (callee === 'Signal.new') members.set(name + ':Connect', connectArgs);
      const factory = locals.get(callee);
      if (isFn(factory)) returned(factory, name);
    } else if (value?.type === 'TableConstructorExpression') fields(value, name + '.');
  }
  for (const [key, rhs] of writes) {
    if (rhs.type !== 'MemberExpression') continue;
    const other = pathOf(rhs).replace('.', ':');
    if (members.has(other)) members.set(key.replace('.', ':'), members.get(other));
  }
  return { module, members };
}

// A mention in a comment or a printed string is not an example of a call.
function callNames(code) {
  const calls = new Set();
  function visit(n) {
    if (!n?.type) return;
    if (n.type === 'CallExpression' && n.base.type === 'MemberExpression') {
      calls.add(n.base.indexer + n.base.identifier.name);
    }
    for (const child of Object.values(n)) {
      if (Array.isArray(child)) child.forEach(visit);
      else if (child?.type) visit(child);
    }
  }
  visit(parser.parse(code, { luaVersion: '5.1', comments: false }));
  return calls;
}

function checkLibraries(api, read, handbook) {
  const folder = 'launcher-app/resources/imports/';
  const imports = JSON.parse(read(folder + 'imports.json'));
  assert.deepEqual(api.libraries.map(l => l.name), imports.map(l => l.id));
  assert.deepEqual([...callNames('print("t:Run()") -- x.Start()\nt:Stop()')], [':Stop']);
  const source = read('lua-mod/src/main/resources/assets/luancher/lua/services.lua');
  const connectArgs = source.match(/^function Signal:Connect\(([^)]*)\)/m)[1];
  const calls = new Map();
  let count = 0;
  for (const entry of imports) {
    const { module, members } = exportsOf(read(folder + entry.file), connectArgs);
    const lib = api.libraries.find(l => l.name === entry.id);
    assert.equal(lib.module, module);
    assert.deepEqual(lib.items.map(i => i.name).sort(), [...members.keys()].filter(name => !name.startsWith('Tools.packets.')).sort(), entry.id + ' public names');
    assert.deepEqual(lib.functions, lib.items.map(i => i.signature));
    for (const item of lib.items) {
      assert.equal(item.params.replaceAll('?', ''), members.get(item.name), item.name + ' arguments');
      assert.equal(item.signature, item.name + '(' + item.params + ')');
      const ret = item.type ? ' -> ' + item.type : '';
      assert(handbook.includes('`' + item.signature + '`' + ret + ' ' + item.desc), item.signature);
      assert(item.desc.length > 12 && item.example.replace(/^-- [^\n]*\n/, '').startsWith('local ' + module + ' = require("' + entry.id + '")\n'));
      const method = item.name.match(/[.:]\w+$/)[0];
      if (!calls.has(item.example)) calls.set(item.example, callNames(item.example));
      assert(calls.get(item.example).has(method), 'Example must call ' + item.name);
      count++;
    }
  }
  console.log(imports.length + ' libraries, ' + count + ' public signatures and examples checked against Lua.');
}

module.exports = { checkLibraries, exportsOf };
