'use strict';
// This scanner intentionally does not import the generator or its completions.
const parser = require('../launcher-app/ui/vendor/luaparse/luaparse');
const assert = require('node:assert/strict');

function pathOf(node) {
  if (!node) return '';
  if (node.type === 'MemberExpression') return pathOf(node.base) + '.' + node.identifier.name;
  if (node.type === 'IndexExpression' && node.index.type === 'StringLiteral') return pathOf(node.base) + '.' + pathOf(node.index);
  if (node.type === 'StringLiteral') return node.raw.slice(1, -1);
  return node.name || '';
}

function declarations(sources, visit) {
  const members = new Map();
  for (const source of sources) {
    const aliases = new Map(), calls = [], writes = [], signals = new Set(), tables = new Map();
    const isService = n => n?.type === 'CallExpression' && ['service', 'I.service'].includes(pathOf(n.base));
    const owner = n => 'Services.' + pathOf(n.arguments[0]);
    const resolve = name => {
      const [base, ...fields] = name.split('.');
      return [aliases.get(base) || base, ...fields].join('.');
    };
    function kind(val) {
      if (val.type === 'FunctionDeclaration') return 'fn';
      const ctor = pathOf(val.base);
      if (val.type === 'CallExpression' && ['Signal.new', 'eventSignal', 'barSignal', 'I.packetSignal'].includes(ctor)) return 'event';
      if (signals.has(pathOf(val)) || /^Services\.EventService\.On/.test(pathOf(val))) return 'event';
      return '';
    }
    parser.parse(source, {
      luaVersion: '5.1', comments: false, ranges: !!visit,
      onCreateNode(n) {
        if (isService(n) || (n.type === 'CallExpression' && pathOf(n.base) === 'I.extend')) calls.push(n);
        if (n.type === 'FunctionDeclaration' && n.identifier) writes.push([pathOf(n.identifier), n]);
        if (n.type !== 'LocalStatement' && n.type !== 'AssignmentStatement') return;
        n.init.forEach((value, i) => {
          const key = pathOf(n.variables[i]);
          if (!key) return;
          if (isService(value)) aliases.set(key, owner(value));
          if (value.type === 'TableConstructorExpression' && !key.includes('.')) tables.set(key, value);
          if (kind(value) === 'event') signals.add(key);
          if (key.includes('.')) writes.push([key, value]);
        });
      },
    });
    function record(key, value) {
      if (!key.startsWith('Services.') || !/^[A-Za-z]\w*$/.test(key.split('.').pop())) return;
      if (visit) visit(key.slice(9), value, source);
      members.set(key, kind(value));
      if (value.type === 'TableConstructorExpression') {
        for (const f of value.fields) if (f.key) record(key + '.' + pathOf(f.key), f.value);
      }
    }
    for (const call of calls) {
      const [arg, fields] = call.arguments;
      const name = isService(call) ? owner(call) : resolve(pathOf(arg));
      if (!/^Services\.\w+$/.test(name)) throw new Error('Unresolved service declaration ' + name);
      members.set(name, 'service');
      const table = fields?.fields ? fields : tables.get(pathOf(fields));
      if (!table) throw new Error('Unresolved public table of ' + name);
      for (const f of table.fields) if (f.key) record(name + '.' + pathOf(f.key), f.value);
    }
    for (const [key, value] of writes) {
      const full = resolve(key);
      if (!full.startsWith('Services.')) {
        if (visit && value.type === 'FunctionDeclaration' && value.identifier) {
          visit(full.replace(/\.(\w+)$/, value.identifier.indexer === ':' ? ':$1' : '.$1'), value, source);
        }
        continue;
      }
      record(full, value);
      if (value.type === 'CallExpression' && pathOf(value.base) === 'settingsGroup') {
        for (const fn of ['Get', 'Set', 'get', 'set']) members.set(full + '.' + fn, 'fn');
      }
      // A signal has the API of Signal. Its internal Fire override is not a nested service.
      if (value.type === 'Identifier' && kind(value) !== 'event') {
        const table = tables.get(value.name);
        for (const f of table?.fields || []) if (f.key) record(full + '.' + pathOf(f.key), f.value);
        for (const [method, fn] of writes) {
          if (method.startsWith(value.name + '.') && fn.type === 'FunctionDeclaration' && !method.includes('__')) {
            record(full + method.slice(value.name.length), fn);
          }
        }
      }
    }
  }
  return members;
}

// Match only actual signatures in their owning service section. Code fences,
// prose and the table of contents cannot make a missing signature pass.
function publicErrors(source, api, handbook) {
  // Names in "legacy" work in scripts but are left out of the docs on purpose.
  const old = new Set(api.legacy || []);
  const json = new Map(), markdown = new Map();
  for (const group of api.services) {
    const owner = 'Services.' + group.name;
    json.set(owner, 'service');
    for (const item of group.items) json.set(owner + '.' + item.name, item.kind);
  }
  let owner = '', code = false;
  for (const line of handbook.split(/\r?\n/)) {
    if (line.startsWith('```')) code = !code;
    if (code) continue;
    if (line.startsWith('#')) {
      owner = line.match(/^### (Services\.\w+)$/)?.[1] || '';
      if (owner) markdown.set(owner, 'service');
    }
    if (!owner) continue;
    const sig = line.replace('- `' + owner.slice('Services.'.length) + '.', '- `').match(/^- `([\w.]+)(:Connect\(|\(|[ `])/);
    if (!sig) continue;
    const key = sig[1].startsWith('Services.') ? sig[1] : owner + '.' + sig[1];
    if (key.startsWith(owner + '.')) markdown.set(key, sig[2] === '(' ? 'fn' : sig[2] === ':Connect(' ? 'event' : 'field');
  }
  const errors = [];
  for (const [label, entries] of [['api.json', json], ['LUANCHER-FULL.md', markdown]]) {
    for (const key of entries.keys()) {
      if (!source.has(key)) errors.push(label + ' documents an undeclared member ' + key);
    }
    for (const [key, kind] of source) {
      if (old.has(key)) continue;
      if (!entries.has(key)) errors.push(label + ' missing ' + key);
      else if (kind && entries.get(key) !== kind) errors.push(label + ' expected ' + kind + ' for ' + key);
    }
  }
  for (const [key, kind] of json) {
    if (!markdown.has(key) || (kind !== 'table' && markdown.get(key) !== kind)) errors.push('Incomplete handbook entry ' + key);
  }
  return errors;
}

function regression() {
  const fixture = declarations(['local demo = service("Demo", { Read = function() end })\n' +
    'I.extend(demo, { More = function() end })\ndemo.Ready = Signal.new()\nServices.Demo.OnOther = demo.Ready']);
  const items = ['Read','More','Ready','OnOther'].map((name, i) => ({ name, kind: i < 2 ? 'fn' : 'event' }));
  const api = { services: [{ name: 'Demo', items }] };
  const doc = '### Services.Demo\n- `Read()`\n- `More()`\n- `Ready:Connect(fn)`\n- `OnOther:Connect(fn)`';
  assert.equal(fixture.size, 5);
  const stale = new Map(fixture);
  stale.delete('Services.Demo.More');
  const extra = publicErrors(stale, api, doc);
  assert.equal(extra.length, 2);
  assert(extra.every(error => error.endsWith('undeclared member Services.Demo.More')));
  assert.deepEqual(publicErrors(fixture, api, doc), []);
  for (const field of ['Demo', 'Read', 'More', 'Ready', 'OnOther']) {
    const broken = { services: field === 'Demo' ? [] : [{ name: 'Demo', items: items.filter(i => i.name !== field) }] };
    assert(publicErrors(fixture, broken, doc).some(msg => msg.startsWith('api.json missing') && msg.endsWith(field)));
    assert(publicErrors(fixture, api, doc.replace(field, 'Missing')).some(msg => msg.startsWith('LUANCHER-FULL.md missing') && msg.endsWith(field)));
  }
}

module.exports = { declarations, publicErrors, regression };
