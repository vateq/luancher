'use strict';
// A static test for saved answers. Parse Lua data only. Never run generated code.
const fs = require('node:fs');
const path = require('node:path');
const lua = require('../launcher-app/ui/vendor/luaparse/luaparse');
const api = require('../vscode-luancher/data/api.json');
const tasks = require('./ai-eval.json');
const byId = new Map(tasks.map(t => [t.id, t]));
const examples = new Map(api.recipes.map(r => [r.key, r.example]));
// The prompts about delayed hits and queued clicks use the guide. The
// packet reference now demonstrates a swing with Send and Cancel buttons.
const guide = fs.readFileSync(path.join(__dirname, '../vscode-luancher/data/guide.md'), 'utf8');
const guideBlocks = blocks(guide).map(code => code.trim());
examples.set('Guide.hold', guideBlocks.find(code => code.includes('Enum.Packet.Container_Click') && code.includes('packet:Hold()')));
examples.set('Guide.delay', guideBlocks.find(code => code.includes('Enum.Packet.Attack') && code.includes('packet:Delay(0.5)')));
const symbols = new Map(), types = new Set(api.classes.map(c => c.name));
const methods = new Set();
const normalize = key => key.replaceAll(':', '.');
const controls = new Set(('LocalGui MinecraftGui WorldGui Frame TextLabel TextButton TextBox Toggle Checkbox Slider Dropdown ' +
  'ScrollingFrame ListLayout ItemIcon ImageLabel ImageButton Corner Stroke Gradient Padding').split(' '));
const std = new Set(('hookfunction hookmetamethod getnamecallmethod print warn assert error select tostring tonumber type pairs ipairs next pcall xpcall wait waitTicks spawn ticks ' +
  'require on once unpack rawget rawset rawequal getmetatable setmetatable loadstring ' +
  'string.byte string.char string.dump string.find string.format string.gmatch string.gsub string.len string.lower string.match ' +
  'string.rep string.reverse string.sub string.upper table.concat table.insert table.maxn table.remove table.sort table.unpack ' +
  'math.abs math.acos math.asin math.atan math.atan2 math.ceil math.cos math.cosh math.deg math.exp math.floor math.fmod ' +
  'math.frexp math.ldexp math.log math.log10 math.max math.min math.modf math.pow math.rad math.random math.randomseed ' +
  'math.sin math.sinh math.sqrt math.tan math.tanh os.clock os.time os.date coroutine.create coroutine.resume ' +
  'coroutine.running coroutine.status coroutine.wrap coroutine.yield').split(' '));
for (const [prefix, groups] of [['Services.', api.services], ['', api.classes]]) {
  for (const group of groups) {
    const owner = prefix + group.name;
    symbols.set(owner, { kind: 'table' });
    for (const it of group.items) {
      const key = owner + (it.sep || '.') + it.name;
      symbols.set(normalize(key), { ...it, key });
      if (it.sep === ':') methods.add(it.name);
      examples.set(group.name + (it.sep || '.') + it.name, it.example);
    }
  }
}
for (const lib of api.libraries) {
  for (const item of lib.items) examples.set(item.name, item.example);
  for (const sig of lib.functions) {
    const key = sig.split('(')[0];
    if (key.startsWith(lib.module + '.')) {
      const root = 'require.' + lib.name;
      const member = root + key.slice(lib.module.length);
      symbols.set(member, { kind: 'fn', key: member });
    }
  }
}
for (const line of fs.readFileSync(path.join(__dirname, '../vscode-luancher/data/completions.txt'), 'utf8').split('\n')) {
  const [key, detail] = line.split('|');
  if (key && /^(game|script|Enum)\./.test(key)) {
    symbols.set(normalize(key), { kind: detail?.startsWith('(') ? 'fn' : 'field', key });
  }
}
const enumNames = new Set(api.enums);
const packetIds = new Set([...symbols.keys()].filter(k => k.startsWith('Enum.Packet.')).map(k => k.toLowerCase()));
const signal = name => symbols.get(name)?.kind === 'event' || symbols.get(name)?.type === 'Signal';
const receiver = name => {
  const type = symbols.get(name)?.type?.replace(/\?$/, '');
  return signal(name) ? 'Signal' : symbols.get(name)?.kind === 'field' && types.has(type) ? type : name;
};
function lookup(name) {
  const cut = name.lastIndexOf('.');
  if (cut < 0) return symbols.get(name);
  return symbols.get(receiver(name.slice(0, cut)) + name.slice(cut));
}
function blocks(answer) {
  const md = answer.replace(/\r\n?/g, '\n');
  if (!/^\s*```/m.test(md)) return [md];
  return [...md.matchAll(/^[ \t]*```(?:m?lua(?:5\.1)?)?[ \t]*\n([\s\S]*?)^[ \t]*```[ \t]*$/gim)].map(m => m[1]);
}
const callKinds = new Set(['CallExpression', 'StringCallExpression', 'TableCallExpression']);
function analyze(code) {
  const calls = new Set(), members = new Set(), ui = new Set(), errors = new Set();
  const fail = (n, msg) => errors.add('Line ' + n.loc.start.line + ': ' + msg);
  const ast = lua.parse(code, { luaVersion: '5.1', locations: true, comments: false, scope: true });
  const references = new Set(ast.globals);
  const globals = new Set(['Services', 'Enum', 'Vector2', 'Vector3', 'UDim', 'UDim2', 'Signal', 'Color3', 'game',
    'script', 'string', 'math', 'table', 'os', 'coroutine', ...std]);
  let env = new Map();
  const inferred = new Map(), callbacks = new Map(), localReturns = new Map();
  const literal = n => n?.type === 'StringLiteral' ? n.raw.slice(1, -1) : '';
  const args = n => Array.isArray(n.arguments) ? n.arguments : [n.argument || n.arguments];
  function result(name) {
    if (name === 'hookfunction') return 'PacketHook';
    const type = lookup(name)?.type?.replace(/(?:\?| or nil)$/, '');
    return types.has(type) || type?.endsWith('[]') ? type : localReturns.get(name) || '';
  }
  function value(n) {
    if (!n) return '';
    if (n.type === 'Identifier') {
      if (env.has(n.name)) return env.get(n.name);
      return globals.has(n.name) && !n.isLocal ? n.name : '';
    }
    if (n.type === 'StringLiteral') return 'string';
    if (n.type === 'MemberExpression' || n.type === 'IndexExpression') {
      const base = value(n.base);
      const label = n.identifier?.name || literal(n.index);
      if (base.endsWith('[]')) return base.slice(0, -2);
      if (!base || !label) return '';
      return (signal(base) ? base : receiver(base)) + '.' + label;
    }
    if (callKinds.has(n.type)) {
      const name = value(n.base);
      if (name === 'require' && literal(args(n)[0])) return 'require.' + literal(args(n)[0]);
      return result(name);
    }
    if (n.type === 'LogicalExpression') return value(n.right) || value(n.left);
    return '';
  }
  function inspectCall(n, target, params) {
    const name = value(target);
    if (!name) {
      const method = target?.identifier?.name;
      if (method && !methods.has(method) && !std.has('string.' + method) && target.indexer === ':') {
        fail(n, 'Unknown method :' + method);
      }
      return;
    }
    if (name.startsWith('#')) return;
    const meta = lookup(name);
    if (!std.has(name) && !['fn', 'method'].includes(meta?.kind)) {
      fail(n, 'Unknown or non-callable API ' + name);
      return;
    }
    calls.add(meta?.key || name);
    const cut = name.lastIndexOf('.');
    if (cut > 0 && signal(name.slice(0, cut))) calls.add(name.slice(0, cut) + ':' + name.slice(cut + 1));
    if (name === 'Services.InstanceService.Create') {
      const cls = literal(params[0]);
      if (cls && !controls.has(cls)) fail(n, 'Unknown UI class ' + cls);
      if (cls) ui.add(cls);
    }
    const cb = params.find(a => a?.type === 'FunctionDeclaration');
    if (cb && name === 'hookfunction') callbacks.set(cb, ['Packet']);
    if (cb && /^Services\.PacketService\.Packet(Sent|Received)\./.test(name)) callbacks.set(cb, ['PacketInfo']);
    if (cb && /^Services\.InventoryService\.OnSlotChanged\./.test(name)) callbacks.set(cb, ['', 'Item', 'Item']);
    if (cb && /^Services\.EventService\.On\w+\./.test(name)) callbacks.set(cb, ['', 'Event']);
  }
  function member(n) {
    if (n.type === 'IndexExpression' && !literal(n.index) && value(n.base).startsWith('Services')) {
      fail(n, 'Dynamic service index cannot be verified');
      return;
    }
    const name = value(n);
    if (!name || name.startsWith('#')) return;
    members.add(name);
    const [root, field, entry] = name.split('.');
    if (root === 'Enum') {
      if (field === 'Packet' && entry && !packetIds.has(('Enum.Packet.' + entry).toLowerCase())) fail(n, 'Unknown enum ' + name);
      else if (!enumNames.has(field) || (entry && !symbols.has(name) && !['Packet', 'Sounds'].includes(field))) fail(n, 'Unknown enum ' + name);
    } else if (root === 'Services' || (types.has(root) && root !== 'JavaObject' && root !== 'string' && root !== 'math' && root !== 'table')) {
      if (field && !lookup(name) && !name.endsWith('[]')) fail(n, 'Unknown member ' + name);
    }
  }
  function walk(n, fn = '') {
    if (!n?.type) return;
    const old = env;
    if (n.type === 'FunctionDeclaration' && n.identifier?.name) {
      fn = '#' + n.identifier.name + '@' + n.loc.start.line;
      env.set(n.identifier.name, fn);
    }
    if (Array.isArray(n.body)) env = new Map(env);
    if (n.type === 'FunctionDeclaration') {
      if (!n.identifier) fn = '';
      n.parameters.forEach((v, i) => env.set(v.name, callbacks.get(n)?.[i] || ''));
    }
    if (n.type === 'ReturnStatement' && fn) localReturns.set(fn, value(n.arguments[0]));
    if (n.type === 'ForNumericStatement') env.set(n.variable.name, '');
    if (n.type === 'ForGenericStatement') {
      const seq = n.iterators[0];
      const list = seq?.type === 'CallExpression' ? value(seq.arguments[0]) : '';
      n.variables.forEach((v, i) => env.set(v.name, i === 1 && list.endsWith('[]') ? list.slice(0, -2) : ''));
    }
    if (callKinds.has(n.type)) {
      const params = args(n);
      inspectCall(n, n.base, params);
      if (['pcall', 'xpcall'].includes(value(n.base)) && params[0]) inspectCall(n, params[0], params.slice(1));
    }
    if (n.type === 'MemberExpression' || n.type === 'IndexExpression') member(n);
    if (n.type === 'Identifier' && !n.isLocal && !env.has(n.name) && !globals.has(n.name) && references.has(n)) {
      fail(n, 'Unknown global ' + n.name);
    }
    if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') {
      const initial = n.init.map(v => value(v));
      const first = n.init[0];
      if (first?.type === 'CallExpression' && ['pcall', 'xpcall'].includes(value(first.base))) {
        initial[1] = result(value(first.arguments[0]));
      }
      n.init.forEach(v => walk(v, fn));
      n.variables.forEach((v, i) => {
        if (v.type !== 'Identifier') return walk(v, fn);
        const type = initial[i] || '';
        // A button callback can remove a model before its later branch loads it.
        if (n.type === 'AssignmentStatement' && types.has(type)) {
          inferred.set(v.name, inferred.has(v.name) && inferred.get(v.name) !== type ? '' : type);
        }
        env.set(v.name, type || (!n.init.length ? inferred.get(v.name) : '') || '');
      });
      return;
    }
    for (const [key, child] of Object.entries(n)) {
      if (key === 'globals') continue;
      if (Array.isArray(child)) child.forEach(v => walk(v, fn));
      else if (child?.type) walk(child, fn);
    }
    env = old;
  }
  // Discover the types of forward-declared values, then check using those hints.
  walk(ast);
  calls.clear(); members.clear(); ui.clear(); errors.clear();
  walk(ast);
  return { calls, members, ui, errors };
}

function evaluate(task, answer) {
  const parts = blocks(answer);
  if (!parts.length) return ['No complete Lua block found'];
  const problems = [];
  let complete = false;
  parts.forEach((code, i) => {
    let report;
    try { report = analyze(code); }
    catch (e) { problems.push('Block ' + (i + 1) + ': ' + e.message); return; }
    for (const error of report.errors) problems.push('Block ' + (i + 1) + ': ' + error);
    for (const name of task.forbiddenCalls || []) {
      if (report.calls.has(name)) problems.push('Forbidden call ' + name);
    }
    const missing = [];
    for (const [criteria, found] of [[task.requiredCalls, report.calls], [task.requiredMembers, report.members], [task.requiredControls, report.ui]]) {
      for (const name of criteria || []) if (!found.has(name)) missing.push(name);
    }
    if (!missing.length) complete = true;
    else if (parts.length === 1) problems.push('Missing: ' + missing.join(', '));
  });
  if (!complete && parts.length > 1) problems.push('No single Lua block meets all requirements');
  return problems;
}

function selfTest() {
  const assert = require('node:assert/strict');
  const handbook = fs.readFileSync(path.join(__dirname, '../docs/LUANCHER-FULL.md'), 'utf8');
  const { checkHandbook } = require('./check_handbook');
  checkHandbook(handbook, tasks);
  const positionTask = byId.get('position');
  for (const replacement of ['', '- `PlayerService.GetPosition()`']) {
    assert.throws(() => checkHandbook(handbook.replace(/^- `PlayerService\.GetPosition\(.*$/gm, replacement), [positionTask]), /GetPosition/);
  }
  assert.equal(byId.size, 40);
  assert.equal(tasks.length, 40);
  for (const task of tasks) {
    const code = examples.get(task.exampleKey);
    assert(code && task.prompt && task.requiredCalls.length, task.id);
    const issues = evaluate(task, code);
    assert.deepEqual(issues, [], task.id + ' ' + issues.join(', '));
    assert.deepEqual(evaluate(task, 'Try this:\n```lua\n' + code + '\n```'), [], task.id);
    assert(evaluate(task, '-- ' + task.requiredCalls.join(' ') + '\nprint("no solution")').length, task.id);
  }
  const observe = byId.get('observe-hook');
  const observeHealth = examples.get('Packet:Get');
  assert(evaluate(observe, observeHealth.replace('Set_Health', 'Set_Helath')).some(e => e.includes('Unknown enum')),
    'Misspelled packet names must fail offline');
  assert.deepEqual(evaluate(observe, observeHealth.replace('Set_Health', 'set_health')), []);
  const position = byId.get('position');
  for (const code of ['print(', 'print(Services.PlayerService.GetPosition)', 'print("Services.PlayerService.GetPosition()")',
    'local p=Services.PlayerService\nprint(p.GetPositon())', 'print(Services.PlayerService.GetPosition())\nServices.Bogus.Do()',
    'print(Services.PlayerService.GetPosition())\nServices.PlayerService()',
    'print(Services.PlayerService.GetPosition())\nlocal key = "PlayerService"\nServices[key].Bad()',
    'print(Services.PlayerService.GetPosition())\nlocal t = Services.InstanceService.Create("FakeButton")',
    'print(Services.PlayerService.GetPosition())\nlocal t = Services.HttpService.NotARequest',
    'print(Services.PlayerService.GetPosition())\nlocal x=Enum.BodyPart.Haed',
    'print(Services.PlayerService.GetPosition())\nlocal v=Vector3.new(0,0,0)\nv:Missing()']) {
    assert(evaluate(position, code).length, code);
  }
  assert.deepEqual(evaluate(position, 'local p = Services["PlayerService"]\nlocal get = p.GetPosition\nprint(get())'), []);
  assert(evaluate(byId.get('observe-hook'), examples.get('Packet:Get') + '\nServices.PacketService.Resend(1)').some(e => e.includes('Forbidden')));
  console.log(tasks.length + ' handbook lookups passed with plain and fenced examples. Invalid syntax, names and missing or forbidden calls rejected.');
}

function main(argv) {
  if (argv[0] === '--self-test') return selfTest();
  if (argv[0] === '--list') return tasks.forEach(t => console.log(t.id + '  ' + t.prompt));
  const read = file => fs.readFileSync(file && file !== '-' ? file : 0, 'utf8').replace(/^\uFEFF/, '');
  const batch = argv[0] === '--batch';
  if (!batch && !byId.has(argv[0])) throw new Error('Use --list, --self-test, <id> [answer.lua|-] or --batch answers.json');
  const answers = batch ? JSON.parse(read(argv[1])) : { [argv[0]]: read(argv[1]) };
  let passed = 0;
  const cases = batch ? tasks : [byId.get(argv[0])];
  for (const task of cases) {
    const answer = answers[task.id];
    const issues = typeof answer === 'string' ? evaluate(task, answer) : ['Missing answer'];
    console.log(task.id + (issues.length ? ' FAIL\n  ' + issues.join('\n  ') : ' PASS'));
    if (!issues.length) passed++;
  }
  if (batch) console.log(passed + '/' + cases.length + ' passed');
  if (passed !== cases.length) process.exitCode = 1;
}

if (require.main === module) {
  try { main(process.argv.slice(2)); }
  catch (e) { console.error(e.message); process.exitCode = 2; }
}
module.exports = { analyze, evaluate, examples };
