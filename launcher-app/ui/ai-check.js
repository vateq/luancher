'use strict';

// Follow literal service names and simple Lua locals. Dynamic lookups are
// intentionally left alone. No generated code is evaluated by this check.
function checkLuancherLua(parser, api, source, translate = text => text) {
  return checkLuancherLua.inspect(parser, api, source, translate).issues;
}

checkLuancherLua.inspect = function (parser, api, source, translate = text => text) {
  const scopes = [new Map()];
  const issues = new Set();
  const fixes = new Map(); // start offset of a wrong service -> its replacement
  const services = new Map();
  if (Array.isArray(api?.services)) {
    for (const service of api.services) {
      if (service?.name && Array.isArray(service.items)) {
        services.set(service.name, new Set(service.items.map(item => item?.name)));
      }
    }
  }
  // Older names are left out of the docs but still work.
  for (const name of api?.legacy || []) {
    const [, service, item, ...rest] = name.split('.');
    if (!services.has(service)) services.set(service, new Set());
    if (item) services.get(service).add([item, ...rest].join('.'));
  }
  if (!services.size) issues.add(translate('Documentation missing. Reinstall Luancher.'));
  function resolve(node) {
    if (!node) return null;
    if (node.type === 'Identifier') {
      if (!node.isLocal && node.name === 'Services') return [];
      for (let i = scopes.length - 1; i >= 0; i--) {
        if (scopes[i].has(node.name)) return scopes[i].get(node.name);
      }
    }
    const field = node.type === 'MemberExpression' ? node.identifier.name
      : node.type === 'IndexExpression' && node.index.type === 'StringLiteral' ? node.index.raw.slice(1, -1) : null;
    if (field) {
      const base = resolve(node.base);
      if (base && base.length < 3) return [...base, field];
    }
    return null;
  }
  try {
    parser.parse(source, {
      luaVersion: '5.1', locations: true, ranges: true, scope: true, comments: false,
      onCreateScope() { scopes.push(new Map()); },
      onDestroyScope() { scopes.pop(); },
      onLocalDeclaration(name) { scopes.at(-1).set(name, null); },
      onCreateNode(node) {
        if (node.type === 'LocalStatement' || node.type === 'AssignmentStatement') {
          const values = node.init.map(resolve);
          node.variables.forEach((v, i) => {
            if (v.type !== 'Identifier') return;
            const scope = scopes.findLast(s => s.has(v.name)) || scopes.at(-1);
            scope.set(v.name, values[i] || null);
          });
        }
        if (!services.size) return;
        const call = ['CallExpression', 'TableCallExpression', 'StringCallExpression'].includes(node.type);
        if (!call && node.type !== 'MemberExpression' && node.type !== 'IndexExpression') return;
        const protectedCall = node.type === 'CallExpression' && node.base.type === 'Identifier' &&
          !node.base.isLocal && ['pcall', 'xpcall'].includes(node.base.name);
        const path = resolve(protectedCall ? node.arguments[0] : call ? node.base : node);
        if (!path?.length) return;
        const [service, field, method] = path;
        const members = services.get(service);
        // The index lists functions and signals, but can omit properties
        // such as Players.LocalPlayer. Follow nested calls only on API tables.
        const missing = field && call && members && (method
          ? [...members].some(name => name?.startsWith(field + '.')) && !members.has(field + '.' + method)
          : !members.has(field));
        if (missing && !method) {
          // The right function on the wrong service: exactly one service has it.
          const owners = api.services.filter(s => s?.items?.some(item => item?.name === field && item.kind !== 'field'));
          const wrong = (protectedCall ? node.arguments[0] : node.base).base;
          if (owners.length === 1 && wrong?.range) {
            fixes.set(wrong.range[0], { end: wrong.range[1], text: 'Services.' + owners[0].name,
              label: service + '.' + field + ' → ' + owners[0].name + '.' + field });
          }
        }
        if ((!field && !members) || missing) {
          issues.add('L' + node.loc.start.line + ' · ' + translate('Unknown service or function') + ' · Services.' + path.join('.'));
        }
      },
    });
  } catch (e) {
    issues.add(e.message);
    return { issues: [...issues], syntaxError: e.name === 'SyntaxError' && Number.isInteger(e.line) };
  }
  return { issues: [...issues], syntaxError: false, ...(fixes.size ? { fixes } : {}) };
};

// Move calls to the service which really has the function. Everything else stays byte for byte.
checkLuancherLua.repair = function (parser, api, source) {
  const { fixes } = checkLuancherLua.inspect(parser, api, source);
  if (!fixes?.size) return { source, labels: [] };
  const labels = new Set();
  let fixed = source;
  for (const [start, fix] of [...fixes].sort((a, b) => b[0] - a[0])) {
    fixed = fixed.slice(0, start) + fix.text + fixed.slice(fix.end);
    labels.add(fix.label);
  }
  try { parser.parse(fixed, { luaVersion: '5.1', comments: false }); } catch { return { source, labels: [] }; }
  return { source: fixed, labels: [...labels] };
};

// At most one local hint. Never rewrite, submit or execute the proposed change.
checkLuancherLua.suggest = function (parser, api, source, issues, syntaxError) {
  if (syntaxError) {
    if (!/<eof>/.test(issues.at(-1)) || source.length > 200000) return;
    for (const token of ['end', ')', '}', ']', 'end)']) {
      try {
        parser.parse(source + '\n' + token, { luaVersion: '5.1', comments: false });
        return '<EOF> → ' + token;
      } catch { /* try another closing token */ }
    }
    return;
  }
  const match = /Services\.([\w.]+)$/.exec(issues[0]);
  if (!match || !Array.isArray(api?.services)) return;
  const [service, ...fields] = match[1].split('.');
  const actual = fields.length ? fields.join('.') : service;
  const names = fields.length ? api.services.find(s => s?.name === service)?.items : api.services;
  if (!Array.isArray(names) || actual.length > 64) return;
  let best = '', distance = 3;
  for (const entry of names) {
    const name = entry?.name;
    if (typeof name !== 'string' || name.length > 64 || Math.abs(name.length - actual.length) > 2) continue;
    let previous = Array.from({ length: actual.length + 1 }, (_, i) => i);
    for (let i = 1; i <= name.length; i++) {
      const row = [i];
      for (let j = 1; j <= actual.length; j++) {
        const cost = name[i - 1].toLowerCase() === actual[j - 1].toLowerCase() ? 0 : 1;
        row.push(Math.min(row[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost));
      }
      previous = row;
    }
    const d = previous.at(-1);
    if (d < distance) { distance = d; best = name; }
    else if (d === distance) best = '';
  }
  if (best) return actual + ' → ' + best;
};

if (typeof module !== 'undefined') module.exports = checkLuancherLua;
