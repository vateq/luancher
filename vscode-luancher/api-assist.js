'use strict';
// Pure helpers shared by completions, signature help and diagnostics.
const parser = require('./translate/luaparse');

// A single pass preserves offsets and newlines even for -- in strings, long brackets and Python comments.
function mask(text, python = false) {
  const pattern = python ? /#[^\n]*|"""|'''|["']/g : /--\[(=*)\[|--[^\n]*|\[(=*)\[|["']/g;
  let m, from = 0, out = '', unfinished = false;
  while ((m = pattern.exec(text))) {
    const start = m.index;
    const token = m[0];
    const long = python ? token.length === 3 && !token.startsWith('#') : m[1] !== undefined || m[2] !== undefined;
    if (long) {
      const close = python ? token : ']' + (m[1] ?? m[2]) + ']';
      const end = text.indexOf(close, pattern.lastIndex);
      if (end < 0) unfinished = true;
      pattern.lastIndex = end < 0 ? text.length : end + close.length;
    } else if (token === '"' || token === "'") {
      let i = pattern.lastIndex;
      while (i < text.length && text[i] !== '\n' && text[i] !== token) i += text[i] === '\\' ? 2 : 1;
      if (i >= text.length) unfinished = true;
      pattern.lastIndex = Math.min(text.length, i + Number(text[i] === token));
    } else if (pattern.lastIndex === text.length) unfinished = true;
    out += text.slice(from, start) + text.slice(start, pattern.lastIndex).replace(/[^\r\n]/g, ' ');
    from = pattern.lastIndex;
  }
  return { text: out + text.slice(from), unfinished };
}

function buildIndex(completions, data) {
  const keys = new Map(), children = new Map(), types = new Map(), elementTypes = new Map(), metadata = new Map();
  const classes = new Set((data.classes || []).map(c => c.name));
  const records = data.records || {}, optionTables = data.optionTables || {};
  const recordGroups = Object.entries(records).map(([name, fields]) => {
    classes.add(name);
    const items = Object.entries(fields).map(([label, type]) => {
      const key = name + '.' + label;
      completions.push({ key, path: key, parent: name + '.', label, detail: type, fn: false });
      return { kind: 'field', name: label, type, desc: (data.recordHelp?.[name]?.[label] || 'Field of ' + name + '.') + ' ' + (type.endsWith('?') ? 'Check for nil.' : '') };
    });
    return { name, items };
  });
  for (const [prefix, groups] of [['Services.', data.services], ['', data.classes], ['', recordGroups]]) {
    for (const group of groups || []) {
      for (const item of group.items) {
        const key = prefix + group.name + '.' + item.name;
        const signal = item.kind === 'event' || (item.kind === 'field' && ['Signal', 'event'].includes(item.type));
        metadata.set(key, { ...item, signal });
        const dictionary = /^table<string, (\w+)>$/.exec(item.type);
        if (dictionary) elementTypes.set(key, dictionary[1]);
        const type = signal ? 'Signal' : (item.type || '').split(',')[0].replace(/(?:\?| or nil)$/, '');
        if (classes.has(type)) types.set(key, type);
        if (type.endsWith('[]') && classes.has(type.slice(0, -2))) elementTypes.set(key, type.slice(0, -2));
      }
    }
  }
  for (const item of data.globals || []) {
    metadata.set(item.name, item);
    if (classes.has(item.type)) types.set(item.name, item.type);
  }
  for (const lib of data.libraries || []) {
    const owner = 'require.' + lib.name;
    const namespace = new Set();
    const entries = lib.items || lib.functions.map(signature => ({ name: signature.split('(')[0], signature, desc: lib.about }));
    for (const item of entries) {
      // Keep returned objects local to their module. ESP's Item and the game's Item have different methods.
      const method = item.name.includes(':') && !item.name.startsWith(lib.module + '.');
      const name = method ? item.name : item.name.slice(lib.module.length + 1);
      const path = method ? name : lib.name + '.' + name;
      const parts = name.split(/[.:]/);
      const key = owner + (method ? '#' : '.') + parts.join('.');
      if (!method && parts.length > 1 && !namespace.has(parts[0])) {
        namespace.add(parts[0]);
        completions.push({ key: owner + '.' + parts[0], parent: owner + '.', path: lib.name + '.' + parts[0],
          label: parts[0], detail: lib.about, fn: false });
      }
      if (item.type) types.set(key, owner + '#' + item.type);
      metadata.set(key, item);
      completions.push({ key, path, label: parts.pop(), parent: key.slice(0, key.lastIndexOf('.') + 1),
        detail: item.signature.slice(item.name.length) + ' ' + item.desc, fn: true });
    }
  }
  for (const c of completions) {
    c.meta = metadata.get(c.key);
    keys.set(c.key, c);
    const parent = c.parent.toLowerCase();
    if (!children.has(parent)) children.set(parent, []);
    children.get(parent).push(c);
  }
  // Enum.Packet keys are exact, but the hook dispatcher matches substrings
  // of protocol IDs. Use the same generated index as the completion list.
  const packets = new Map();
  for (const c of children.get('enum.packet.') || []) {
    const m = /^"([^"]+)" \(([^)]+)\)/.exec(c.detail);
    if (!m) continue;
    const id = m[1];
    const direction = { 'you send': 'out', 'server sends': 'in' }[m[2]] || 'both';
    packets.set(c.label.toLowerCase(), { id, direction, c });
  }
  for (const { id, c } of packets.values()) {
    const extra = [];
    for (const row of packets.values()) {
      if (row.id !== id && row.id.includes(id)) extra.push(row.c.label);
    }
    if (extra.length) c.detail += ' As a hook filter this also matches ' + extra.slice(0, 3).join(', ') +
      (extra.length > 3 ? ' and ' + (extra.length - 3) + ' more' : '') + '. Avoid applying the same edit twice.';
  }
  // Older names are left out of completions but still work, so they get no warning.
  return { packets, legacy: new Set(data.legacy || []), keys, children, types, elementTypes, records, recordHelp: data.recordHelp || {}, optionTables, enums: new Set(Object.keys(data.enumMembers || {})) };
}

function nearest(label, siblings) {
  const a = label.toLowerCase();
  if (a.length > 80) return [];
  const ranked = [];
  for (const item of siblings) {
    const b = item.label.toLowerCase();
    if (Math.abs(a.length - b.length) > 3) continue;
    let prev = Array.from({ length: b.length + 1 }, (_, j) => j), older;
    for (let i = 1; i <= a.length; i++) {
      const row = [i];
      for (let j = 1; j <= b.length; j++) {
        row[j] = Math.min(prev[j] + 1, row[j - 1] + 1, prev[j - 1] + Number(a[i - 1] !== b[j - 1]));
        if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) row[j] = Math.min(row[j], older[j - 2] + 1);
      }
      older = prev;
      prev = row;
    }
    const distance = prev[b.length];
    if (distance <= Math.min(3, Math.ceil(a.length / 3))) ranked.push({ label: item.label, distance });
  }
  return ranked.sort((x, y) => x.distance - y.distance).slice(0, 3).map(r => r.label);
}

// Check only a statically identifiable path. A reassigned or shadowed alias
// is ambiguous, so omit its diagnostics rather than guessing which value won.
function luaMembers(source, index, check, results) {
  const members = [], aliases = new Map(), shadowed = new Set();
  function bind(id, init) {
    if (id?.type !== 'Identifier') return;
    if (aliases.has(id.name) || init?.type !== 'MemberExpression' || init.base.name !== 'Services' || init.base.isLocal) {
      shadowed.add(id.name);
      return;
    }
    const key = 'Services.' + init.identifier.name;
    if (index.keys.has(key) || index.legacy.has(key)) aliases.set(id.name, key);
  }
  const ast = parser.parse(source, {
    luaVersion: '5.1', comments: false, ranges: true, scope: true,
    onCreateNode(n) {
      if (n.type === 'MemberExpression') members.push(n);
      if (n.type === 'LocalStatement') n.variables.forEach((v, i) => bind(v, n.init[i]));
      if (n.type === 'AssignmentStatement' || n.type === 'ForGenericStatement') n.variables.forEach(v => bind(v));
      if (n.type === 'ForNumericStatement') bind(n.variable);
      if (n.type === 'FunctionDeclaration') {
        bind(n.identifier);
        n.parameters.forEach(v => bind(v));
      }
    },
  });
  const paths = new Map();
  for (const n of members) {
    const base = n.base;
    let parent = paths.get(base);
    if (base.type === 'Identifier') {
      if (!base.isLocal && ['Services', 'Enum'].includes(base.name)) parent = base.name;
      if (base.isLocal && !shadowed.has(base.name)) parent = aliases.get(base.name);
    }
    if (!parent) continue;
    const key = check(parent, n.identifier.name, n.identifier.range[0]);
    if (key) paths.set(n, key);
  }
  if (source.includes('hookfunction')) checkHooks(ast, index, check, results);
}

// Check literal hooks in lexical order. Do not execute user code, infer a
// runtime filter, or combine registrations in mutually exclusive branches.
function checkHooks(ast, index, check, results) {
  function issue(node, message, error = false) {
    results.push({ start: node.range[0], length: node.range[1] - node.range[0], message, error });
  }
  function literal(node) {
    if (node?.type !== 'StringLiteral') return;
    const raw = node.raw;
    if (/^["']/.test(raw) && !raw.includes('\\')) return raw.slice(1, -1).toLowerCase();
  }
  function enumKey(node, group) {
    if (node?.type === 'MemberExpression' && node.base.type === 'MemberExpression' &&
        node.base.identifier.name === group && node.base.base.name === 'Enum' && !node.base.base.isLocal) {
      return node.identifier.name.toLowerCase();
    }
  }
  function packetFilter(node, env) {
    const key = enumKey(node, 'Packet');
    if (key) return index.packets.get(key)?.id;
    if (node?.type === 'Identifier') return env.get(node.name)?.filter;
    return literal(node)?.replace(/^minecraft:/, '');
  }
  function direction(node) {
    const value = literal(node) ?? enumKey(node, 'PacketDirection');
    if (value === undefined) return node && node.type !== 'NilLiteral' ? null : 'both';
    return /^(ou|send$|sent$)/.test(value) ? 'out' : /^(in|receive$|received$)/.test(value) ? 'in' : 'both';
  }
  function hook(node, env, active) {
    const [target, fn, dir] = node.arguments;
    if (!fn || /^(Boolean|String|Numeric|Nil)Literal$|^TableConstructorExpression$/.test(fn.type)) {
      issue(fn || node.base, 'hookfunction needs a callback as argument 2. Try function(packet) print(packet.Name) end.', true);
    }
    const filter = packetFilter(target, env);
    if (filter === undefined) {
      if (target && /^(Boolean|Numeric|Nil)Literal$|^TableConstructorExpression$/.test(target.type)) {
        issue(target, 'Pass an Enum.Packet name, a packet ID or a Services function.', true);
      }
      visit(fn, env, active);
      return;
    }
    if (fn?.type === 'FunctionDeclaration') body(fn, env, { type: 'Packet' });
    else visit(fn, env, active);
    const dirName = direction(dir);
    const match = filter === '*' ? '' : filter;
    const hits = new Set();
    let known = false;
    for (const { id, direction: flow } of index.packets.values()) {
      if (!id.includes(match)) continue;
      known = true;
      for (const side of ['in', 'out']) {
        if ((flow === 'both' || flow === side) && (dirName === 'both' || dirName === side)) hits.add(side + ':' + id);
      }
    }
    // A class name or an extension's protocol can be unavailable offline.
    if (!known && index.packets.size && /^[a-z0-9_]+$/.test(match) && !/^(serverbound|clientbound)/.test(match)) {
      const [fix] = nearest(match, [...index.packets.values()].map(row => ({ label: row.id })));
      issue(target, 'No vanilla packet ID contains "' + match + '".' + (fix ? ' Try "' + fix + '".' : ' Check Enum.Packet.'));
    }
    const conflict = [...hits].find(key => active.has(key));
    if (conflict) {
      issue(target, 'Overlapping hooks for ' + conflict.split(':')[1] + '. Both filters can match the same packet. ' +
        'Use one hook and check packet.Name, or Unhook the first before registering another.');
    }
    const record = { type: 'PacketHook', hits };
    for (const key of hits) {
      if (!active.has(key)) active.set(key, new Set());
      active.get(key).add(record);
    }
    return record;
  }
  function body(n, outer, first) {
    const env = new Map(outer);
    const active = new Map();
    for (const param of n.parameters || n.variables || []) env.delete(param.name);
    if (n.variable) env.delete(n.variable.name);
    if (first && n.parameters[0]?.type === 'Identifier') env.set(n.parameters[0].name, first);
    for (const item of n.body) visit(item, env, active);
  }
  function visit(n, env, active) {
    if (!n?.type) return;
    if (n.type === 'Identifier') return env.get(n.name);
    if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') {
      const values = n.init.map(v => visit(v, env, active));
      n.variables.forEach((v, i) => {
        if (v.type === 'Identifier') {
          const value = values[i];
          // Only infer a captured local if it was empty when the hook was
          // registered. Shadowing and later assignments replace the binding.
          const binding = env.get(v.name);
          if (n.type === 'AssignmentStatement' && binding?.empty && value?.type === 'Packet') {
            binding.type = 'Packet';
            binding.empty = false;
          } else if (value) env.set(v.name, value);
          else if (n.type === 'LocalStatement' && (!n.init[i] || n.init[i].type === 'NilLiteral')) {
            env.set(v.name, { empty: true });
          } else env.delete(v.name);
        }
      });
      return;
    }
    if (n.type === 'MemberExpression') {
      const filter = packetFilter(n, env);
      if (filter) return { filter };
      const receiver = visit(n.base, env, active);
      if (!receiver?.type) return;
      const key = check(receiver.type, n.identifier.name, n.identifier.range[0]);
      const meta = index.keys.get(key)?.meta;
      if (meta?.kind === 'method' || meta?.kind === 'field') return { receiver, meta };
      return;
    }
    if (n.type === 'CallExpression') {
      if (n.base.name === 'hookfunction' && !n.base.isLocal) return hook(n, env, active);
      const callee = visit(n.base, env, active);
      for (const arg of n.arguments) visit(arg, env, active);
      if (!callee?.receiver) return;
      const { meta, receiver } = callee;
      if (meta.kind === 'field') {
        issue(n.base.identifier || n.base, meta.name + ' is a field. Read its value without parentheses.', true);
        return;
      }
      const args = n.arguments;
      const self = n.base.indexer === '.';
      const first = args[self ? 1 : 0];
      if (self && (!args[0] || env.get(args[0].name) !== receiver)) {
        issue(n.base.identifier, 'Use :' + meta.name + '(' + meta.params + ') to pass the receiver.', true);
      } else if (meta.name === 'Delay' && (!first || (first.operator === '-' && first.argument?.type === 'NumericLiteral') ||
          /^(Nil|Boolean|String)Literal$/.test(first.type))) {
        issue(n.base.identifier, 'Use :Delay(seconds) with a non-negative number of seconds.', true);
      } else if (['Get', 'Set'].includes(meta.name) && !first) {
        issue(n.base.identifier, 'Use :' + meta.name + '(' + meta.params + ') with a field name.', true);
      }
      if (meta.name === 'Unhook') for (const key of receiver.hits || []) {
        const owners = active.get(key);
        if (owners?.delete(receiver) && !owners.size) active.delete(key);
      }
      if (meta.type === 'Packet') return { type: 'Packet' };
      return;
    }
    if (Array.isArray(n.body)) {
      visit(n.condition, env, active);
      body(n, env);
      return;
    }
    for (const child of Object.values(n)) {
      if (Array.isArray(child)) { for (const entry of child) visit(entry, env, active); }
      else if (child?.type) visit(child, env, active);
    }
  }
  body(ast, new Map());
}

function problems(source, index, python, syntax) {
  const results = [];
  function check(parent, label, start) {
    // Dynamic registries can contain modded entries.
    if (parent === 'Enum.Packet') {
      const row = index.packets.get(label.toLowerCase());
      if (row) return row.c.key; // Enum.Packet also accepts the raw id, ignoring case.
      if (!index.packets.size) return;
    } else if (parent.startsWith('Enum.') && !index.enums.has(parent.split('.')[1])) return;
    const siblings = index.children.get(parent.toLowerCase() + '.');
    if (!siblings) return;
    const key = parent + '.' + label;
    if (index.keys.has(key) || index.legacy.has(key)) return key;
    const fixes = nearest(label, siblings);
    results.push({ start, length: label.length, fixes,
      message: key + ' is not in the Luancher API.' + (fixes.length ? ' Did you mean ' + fixes.join(' or ') + '?' : '') });
  }
  if (syntax && !python) {
    try {
      luaMembers(source, index, check, results);
      return results;
    } catch (e) {
      if (!Number.isInteger(e.index)) throw e;
      results.push({ start: e.index, length: 1, error: true,
        message: 'Lua 5.1 · ' + e.message.replace(/^\[\d+:\d+\]\s*/, '') });
    }
  }
  // An incomplete expression can still provide useful literal paths.
  const clean = mask(source, python).text;
  for (const match of clean.matchAll(/\b(Services|Enum)((?:[.:][A-Za-z_]\w*)+)/g)) {
    const parts = match[0].split(/[.:]/);
    let parent = parts[0];
    for (const label of parts.slice(1)) {
      parent = check(parent, label, match.index + parent.length + 1);
      if (!parent) break;
    }
  }
  return results;
}

function resolve(path, aliases, index, member = false) {
  const parts = path.replace(/:/g, '.').split('.');
  let value = parts.shift();
  for (let i = 0; i < 5 && aliases[value] && aliases[value] !== value; i++) value = aliases[value];
  for (const part of parts) value = (index.types.get(value) || value) + '.' + part;
  return member ? index.types.get(value) || value : value;
}

// At the cursor a function is usually unfinished. Track open blocks in the masked
// prefix so a callback's parameters stop shadowing outer variables at its end.
// Keep the factory metadata for a saved signal as well as an inline getter.
function callbackTypes(text, types, index, sources = {}, elements = {}) {
  const blocks = [];
  const completed = [];
  for (const token of text.matchAll(/\b(function|do|if|repeat|until|end)\b/g)) {
    if (token[1] === 'end' || token[1] === 'until') {
      const open = blocks.pop();
      if (open?.[1] === 'function') { open.end = token.index; completed.push(open); }
    }
    else blocks.push(token);
  }
  const payloads = { entity: 'Entity', block: 'Block', item: 'Item', position: 'Vector3', velocity: 'Vector3' };
  // A local declared outside a callback may receive a held packet for later use.
  // Limit each search to the callback body and ignore later reassignments.
  if (text.includes('hookfunction') && /:\s*(Hold|Delay)\s*\(/.test(text)) {
    for (const token of completed) {
      const before = text.slice(Math.max(0, token.index - 256), token.index);
      if (!/\bhookfunction\s*\(\s*(?!Services[.:])[\w.]*\s*,\s*$/.test(before)) continue;
      const body = text.slice(token.index, token.end);
      const arg = body.match(/^function\s*\(\s*(\w+)/)?.[1];
      if (!arg) continue;
      const saved = /(?:^|[\n;])\s*(\w+)\s*=\s*(\w+)\s*:\s*(?:Hold|Delay)\s*\(/g;
      for (const m of body.matchAll(saved)) {
        const name = m[1];
        if (m[2] !== arg || !new RegExp('\\blocal\\s+' + name + '\\b').test(text.slice(0, token.index))) continue;
        if (new RegExp('\\b' + name + '\\s*=(?!=)').test(text.slice(token.end))) continue;
        types[name] = 'Packet';
      }
    }
  }
  for (const token of blocks) {
    if (token[1] !== 'function') continue;
    const before = text.slice(Math.max(0, token.index - 256), token.index);
    const factory = before.match(/([\w.:]+)\s*\([^()\n]*\)\s*[.:](?:Once|Connect)\s*\(\s*$/);
    const call = factory || before.match(/([\w.:]+)\s*\(\s*(?:[\w.:]*\s*,\s*)?$/);
    const args = text.slice(token.index, token.index + 160).match(/^function\s*\(([\w,\s]*)\)/);
    if (!call || !args) continue;
    const names = args[1].split(',').map(p => p.trim());
    const [arg, ev] = names;
    const receiver = call[1].replace(/[.:](?:Once|Connect)$/, '');
    const path = sources[receiver] || resolve(receiver, types, index);
    if ((path === 'Services.HookService.HookPacket' || (path === 'hookfunction' &&
        !/hookfunction\s*\(\s*Services[.:]/.test(call[0]))) && arg) {
      types[arg] = 'Packet';
      // A held packet keeps the same methods after the hook returns.
      const assignments = /(?:^|[\n;])\s*(?:local\s+)?(\w+)\s*=\s*(\w+)\s*:\s*(?:Hold|Delay)\s*\(/g;
      for (const match of text.slice(token.index).matchAll(assignments)) {
        if (match[2] === arg) types[match[1]] = 'Packet';
      }
    }
    if (path === 'Services.EventService' && ev) types[ev] = 'Event';
    const event = index.keys.get(path)?.meta;
    if (event?.changeType || event?.payloadTypes) {
      const payloads = event.payloadTypes || [event.changeType, event.changeType];
      names.forEach((name, i) => {
        if (!name || name === '_' || !payloads[i]) return;
        const type = payloads[i].replace(/\?$/, '');
        if (type.endsWith('[]')) elements[name] = type.slice(0, -2);
        else types[name] = type;
      });
      continue;
    }
    if (event?.kind !== 'event') continue;
    const [first, second] = event.params.split(',').map(p => p.trim());
    if (second === 'event' && ev) types[ev] = 'Event';
    if (arg && payloads[first]) types[arg] = payloads[first];
    if (arg && path.startsWith('Services.PacketService.')) types[arg] = 'PacketInfo';
  }
}

// Only inspect the nearby masked prefix. A key belongs to the argument of
// the enclosing call, never to an inner table or to another argument.
function optionContext(text, types, index) {
  const src = text.slice(-4096);
  const stack = [];
  for (const m of src.matchAll(/[()[\]{},;]/g)) {
    const ch = m[0], parent = stack.at(-1);
    if ('({['.includes(ch)) {
      stack.push({ ch, start: m.index, part: m.index + 1, arg: 1, used: new Set() });
    } else if (ch === ',' || ch === ';') {
      if (!parent) continue;
      if (parent.ch === '{') {
        const match = /^\s*(\w+)\s*=/.exec(src.slice(parent.part, m.index));
        if (match) parent.used.add(match[1]);
      }
      parent.part = m.index + 1;
      parent.arg++;
    } else stack.pop();
  }
  const table = stack.at(-1), call = stack.at(-2);
  if (table?.ch !== '{' || call?.ch !== '(' || src.slice(call.part, table.start).trim()) return;
  if (!/^\s*[a-zA-Z_]*$/.test(src.slice(table.part))) return;
  const target = src.slice(0, call.start).match(/([\w.:]+)\s*$/);
  if (!target) return;
  const key = resolve(target[1], types, index);
  const meta = index.keys.get(key)?.meta;
  if (!meta || meta.optionsAt !== call.arg) return;
  return { fields: index.optionTables[meta.optionsType], used: table.used, key };
}

module.exports = { mask, buildIndex, problems, resolve, callbackTypes, optionContext };
