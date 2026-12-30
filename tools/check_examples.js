'use strict';
// Offline Lua 5.1 syntax and public API checks. Run after gen_api.py --docs-only.
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const parser = require('../launcher-app/ui/vendor/luaparse/luaparse');
const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8');
const api = JSON.parse(read('launcher-app/resources/docs/api.json'));
const paths = new Set(), returns = new Map(), signals = new Set(), methods = new Set();
const enums = new Set(api.enums);
const failures = new Set(), checked = new Set();
let count = 0, calls = 0;

for (const line of read('launcher-app/resources/docs/completions.txt').split('\n')) {
  const name = line.split('|')[0];
  if (!name || name.startsWith('#')) continue;
  paths.add(name.replaceAll(':', '.'));
  if (name.includes(':')) methods.add(name.split(':').pop());
}
const packetIds = new Set([...paths].filter(k => k.startsWith('Enum.Packet.')).map(k => k.toLowerCase()));
for (const name of api.legacy) paths.add(name);
for (const [prefix, groups] of [['Services.', api.services], ['', api.classes]]) {
  for (const group of groups) {
    for (const item of group.items) {
      const key = prefix + group.name + '.' + item.name;
      assert(paths.has(key), 'Missing completion for ' + key);
      if (item.kind === 'event' || (item.kind === 'field' && ['Signal', 'event'].includes(item.type))) signals.add(key);
      const type = (item.type || '').replace(/(?:\?| or nil)$/, '');
      if (api.classes.some(c => c.name === type)) returns.set(key, type);
    }
  }
}
for (const lib of api.libraries) {
  for (const item of lib.items) {
    const owner = 'lib.' + lib.name;
    const name = item.name.startsWith(lib.module + '.') ? item.name.slice(lib.module.length) : '.object.' + item.name;
    const key = owner + name.replaceAll(':', '.');
    paths.add(key);
    if (item.type) returns.set(key, owner + '.object.' + item.type);
    if (name.includes(':')) methods.add(name.split(':').pop());
  }
}
for (const m of ['Disconnect', 'Connect', 'Wait', 'Once', 'Fire', 'GetEnumItems', 'FromValue', 'HasConnections']) methods.add(m);
const { declarations, publicErrors, regression } = require('./check_public');
regression();
require('./check_results').verifyResults(api);
const base = 'lua-mod/src/main/resources/assets/luancher/lua/';
const sourceMembers = declarations(['services', 'ui', 'prelude'].map(file => read(base + file + '.lua')));
for (const error of publicErrors(sourceMembers, api, read('docs/LUANCHER-FULL.md'))) failures.add(error);
const roots = new Set(['Services', 'Enum', 'Vector2', 'Vector3', 'UDim', 'UDim2', 'Signal', 'Color3', 'game']);
const runtime = new Set(['assert', 'error', 'ipairs', 'pairs', 'next', 'select', 'tonumber', 'tostring', 'type', 'unpack',
  'pcall', 'xpcall', 'setmetatable', 'getmetatable', 'rawget', 'rawset', 'rawequal', 'print', 'require', 'loadstring',
  'hookfunction', 'hookmetamethod', 'getnamecallmethod', 'warn', 'wait', 'waitTicks', 'ticks', 'spawn', 'on', 'once', 'inspect_value']);
const builtin = new Set(('math.abs math.ceil math.deg math.floor math.max math.min math.random math.sqrt math.sin math.cos math.rad math.atan2 math.acos math.pi ' +
  'string.format string.lower string.sub string.upper string.find string.gmatch string.match string.rep string.byte string.char string.gsub ' +
  'table.concat table.insert table.remove table.sort table.unpack table.maxn os.clock os.time os.date os.difftime').split(' '));
const ui = new Set('LocalGui MinecraftGui WorldGui Frame TextLabel TextButton TextBox Toggle Checkbox Slider Dropdown ScrollingFrame ListLayout ItemIcon ImageLabel ImageButton Corner Stroke Gradient Padding'.split(' '));

function check(label, code) {
  count++;
  if (!code || checked.has(code)) return;
  checked.add(code);
  let ast;
  try { ast = parser.parse(code, { luaVersion: '5.1', locations: true, comments: false, scope: true }); }
  catch (err) { failures.add(label + ' ' + err.message); return; }
  let aliases = new Map();
  const locals = new Set();
  const fail = (n, msg) => failures.add(label + ':' + n.loc.start.line + ' ' + msg);
  for (const g of ast.globals) {
    if (!roots.has(g.name) && !runtime.has(g.name) && !['math', 'string', 'table', 'os', 'script', 'log', 'coroutine'].includes(g.name)) {
      fail(g, 'Undefined global ' + g.name);
    }
  }
  const arg = n => n?.type === 'StringLiteral' ? n.raw.slice(1, -1) : '';
  function resolve(n) {
    if (!n) return '';
    if (n.type === 'Identifier') return aliases.get(n.name) || (roots.has(n.name) || ['math', 'string', 'table', 'os'].includes(n.name) ? n.name : '');
    if (n.type === 'CallExpression') {
      if (n.base.name === 'require' && arg(n.arguments[0])) return 'lib.' + arg(n.arguments[0]);
      const name = resolve(n.base);
      if (['Vector3', 'Vector2', 'UDim', 'UDim2', 'Color3'].includes(name.split('.')[0])) return name.split('.')[0];
      return returns.get(name) || '';
    }
    if (n.type === 'MemberExpression') {
      let parent = resolve(n.base);
      if (!parent) return '';
      if (signals.has(parent)) parent = 'Signal';
      else if (n.base.type !== 'CallExpression') parent = returns.get(parent) || parent;
      return parent + '.' + n.identifier.name;
    }
    return '';
  }
  function visit(n) {
    if (!n || !n.type) return;
    const outer = aliases;
    if (Array.isArray(n.body)) aliases = new Map(outer);
    if (n.type === 'ForGenericStatement') for (const v of n.variables) aliases.delete(v.name);
    if (n.type === 'ForNumericStatement') aliases.delete(n.variable.name);
    if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') {
      n.variables.forEach((v, i) => {
        if (v.type !== 'Identifier') return;
        locals.add(v.name);
        const value = resolve(n.init[i]);
        if (value) aliases.set(v.name, value);
        else aliases.delete(v.name);
      });
    }
    if (n.type === 'FunctionDeclaration') {
      if (n.identifier) locals.add(n.identifier.name);
      for (const p of n.parameters) { locals.add(p.name); aliases.delete(p.name); }
    }
    if (n.type === 'CallExpression') {
      const key = resolve(n.base);
      const fn = n.base.identifier?.name;
      if (key) {
        calls++;
        if (key === 'Services.InstanceService.Create' && arg(n.arguments[0]) && !ui.has(arg(n.arguments[0]))) fail(n, 'Unknown UI class ' + arg(n.arguments[0]));
        if (!paths.has(key) && !builtin.has(key) && !/^lib\.\w+\./.test(key)) fail(n, 'Unknown function ' + key);
        if (key.startsWith('lib.') && api.libraries.some(l => key.startsWith('lib.' + l.name + '.')) && !paths.has(key)) fail(n, 'Unknown library function ' + key);
      } else if (n.base.type === 'Identifier' && !locals.has(n.base.name) && !runtime.has(n.base.name)) fail(n, 'Unknown global ' + n.base.name);
      else if (n.base.indexer === ':' && !methods.has(fn) && !builtin.has('string.' + fn) && !['getFps', 'add', 'size'].includes(fn)) fail(n, 'Unknown method :' + fn);
    }
    if (n.type === 'MemberExpression') {
      const key = resolve(n);
      const parts = key.split('.');
      if (parts.length === 2 && api.classes.some(c => c.name === parts[0]) && !paths.has(key) &&
          !['math', 'string', 'table', 'JavaObject'].includes(parts[0])) fail(n, 'Unknown object member ' + key);
      if (parts[0] === 'Enum' && parts[1] === 'Packet' && parts[2]) {
        if (!packetIds.has(parts.slice(0, 3).join('.').toLowerCase())) fail(n, 'Unknown packet ' + key);
      } else if (parts[0] === 'Enum' && (!enums.has(parts[1]) || (parts.length === 3 && !paths.has(key) && parts[1] !== 'Sounds'))) fail(n, 'Unknown enum ' + key);
      if (parts[0] === 'Services' && !paths.has(key) && (parts.length <= 3 || paths.has(parts.slice(0, -1).join('.')))) fail(n, 'Unknown service member ' + key);
    }
    for (const child of Object.values(n)) {
      if (Array.isArray(child)) child.forEach(visit);
      else if (child?.type) visit(child);
    }
    aliases = outer;
  }
  visit(ast);
}

for (const group of [...api.services, ...api.classes]) {
  for (const item of group.items) {
    if (!item.example) failures.add('Missing example ' + group.name + '.' + item.name);
    check(group.name + '.' + item.name, item.example);
  }
}
for (const lib of api.libraries) {
  for (const item of lib.items) check(lib.name + '/' + item.name, item.example);
}
const modelHat = 'launcher-app/resources/scripts/model_hat.lua';
if (fs.existsSync(path.resolve(__dirname, '..', modelHat))) check(modelHat, read(modelHat));
for (const kind of api.enums) check('Enum.' + kind, api.enumExamples[kind]);
for (const template of require('../vscode-luancher/templates').templates(api.lessons, api.recipes)) {
  if (template.lang === 'lua') check('template ' + template.label, template.body('demo.mlua').trim());
}
for (const [label, snippet] of Object.entries(JSON.parse(read('vscode-luancher/snippets/luancher.json')))) {
  const defaults = new Map();
  const code = snippet.body.join('\n')
    .replace(/\x24\{1\/\(\.\*\)\/\x24\{1:\/capitalize\}\/\}/g, () => {
      const first = snippet.body.join('\n').match(/\x24\{1\|(\w+)/)[1];
      return first[0].toUpperCase() + first.slice(1);
    })
    .replace(/\x24\{\d+\|([^|]+)\|\}/g, (_, options) => options.split(',')[0])
    .replace(/\x24\{(\d+):([^}]*)\}/g, (_, id, value) => {
      defaults.set(id, value);
      return value;
    })
    .replace(/\x24\{TM_FILENAME\}/g, 'demo.mlua').replace(/\x24(\d+)/g, (_, id) => defaults.get(id) || '');
  check('snippet ' + label, code);
}
for (const file of ['README.md', 'docs/blocks.md', 'docs/guide.md', 'docs/LUANCHER-FULL.md', 'vscode-luancher/README.md']) {
  const text = read(file);
  for (const match of text.matchAll(/^```lua\s*\n([\s\S]*?)^```/gm)) check(file + '@' + (text.slice(0, match.index).split('\n').length + 1), match[1].trim());
}
const handbook = read('docs/LUANCHER-FULL.md');
require('./check_libraries').checkLibraries(api, read, handbook);
const { guideMarkdown, ...index } = api;
assert(Buffer.byteLength(handbook) < 313000, 'Handbook must stay below 313000 bytes');
const server = guideMarkdown.split('## How the server sees it\n')[1]?.split('\n## ')[0].trim();
assert(server && handbook.includes(server), 'Missing the shared vanilla rules chapter');
assert.equal((server.match(/```lua\n/g) || []).length, 5);
const tableIndex = handbook.split('## Returned tables\n')[1].split('\n## ')[0];
for (const [name, fields] of Object.entries(api.records)) {
  const row = tableIndex.split('\n').find(line => line.startsWith('- `' + name + '` '));
  assert(row, 'Missing table ' + name);
  const expanded = {};
  for (const group of row.split('` ')[1].split(' / ')) {
    const [names, type] = group.split(': ');
    for (const field of names.split(', ')) expanded[field] = type;
  }
  assert.deepEqual(expanded, fields, 'Incorrect fields for ' + name);
}
assert(guideMarkdown.startsWith(read('docs/guide.md').trimEnd() + '\n\n## All methods\n'), 'The launcher guide must match docs/guide.md');
// Every method of every object has one described row, e.g. `block:Break()`.
for (const call of ['block:Break', 'packet:Cancel', 'packet:Delay', 'entity:Attack', 'item:Drop', 'element:Destroy']) {
  assert(guideMarkdown.includes('| `' + call + '('), 'Missing in All methods: ' + call);
}
const blank = guideMarkdown.split('\n## All methods\n')[1].match(/^\| `[^`]+` \|\s*\|$/gm);
assert.equal(blank, null, 'Methods without a description: ' + blank);
const errors = guideMarkdown.split('### Common errors')[1].split('\n## ')[0].trim();
assert(errors.includes('JSONDecode: expected a string') && handbook.includes(errors));
assert.deepEqual(JSON.parse(read('vscode-luancher/data/api.json')), index, 'VS Code data differs from the launcher');
assert.equal(read('vscode-luancher/data/completions.txt'), read('launcher-app/resources/docs/completions.txt'));
const sections = new Map();
let current;
for (const line of handbook.split(/\r?\n/)) {
  if (line.startsWith('#')) {
    current = undefined;
    if (line.startsWith('### ')) sections.set(line.slice(4), current = new Set());
  }
  if (current && line.startsWith('- `')) {
    const sig = line.split('`')[1].replace(')->', ') -> ');
    const fields = sig.match(/^(\w+(?:, \w+)+) : (.+)$/);
    if (fields) {
      for (const name of fields[1].split(', ')) current.add(name + ' : ' + fields[2]);
    } else current.add(sig);
  }
}
// Expanding the handbook's compact registry must recover exactly the real names.
const recovered = Object.fromEntries(Object.keys(api.registryMembers).map(k => [k, []]));
for (const [, title, body] of handbook.matchAll(/^#### (Enum\..*)\n\n```text\n([^`]+)```/gm)) {
  for (const owner of title.split(' and ')) {
    const names = recovered[owner.slice(5)];
    for (const token of body.trim().replace(/,\n/g, ',').split(/\s+/)) {
      const expand = text => {
        const match = text.match(/\{([^{}]+)\}/);
        if (!match) return names.push(text);
        for (const part of match[1].split(',')) expand(text.replace(match[0], part));
      };
      expand(token);
    }
  }
}
for (const [kind, names] of Object.entries(recovered)) {
  assert.deepEqual(names.sort(), [...api.registryMembers[kind]].sort(), 'Registry changed for ' + kind);
}
const samples = [...handbook.matchAll(/^```lua\s*\n([\s\S]*?)^```/gm)].map(m => m[1].trim());
assert.equal(samples.length, new Set(samples).size, 'Repeated handbook sample');
const blocks = new Set(samples);
const sourceExample = item => item.hasSetup ? item.example.replace(/^-- [^\n]*\n/, '') : item.example;
const reviews = new Set(), serverActions = new Set();
function checkSetup(name, item) {
  if (item.hasSetup) assert(/^-- .+\n/.test(item.example), 'Missing setup line ' + name);
  const text = item.example;
  const code = text.replace(/--[^\n]*/g, '');
  if (!/\b(print|warn)\s*\(/.test(code) || /then return end|(?:GetPosition|GetBlockPosition)\(\) [+-]/.test(code)) {
    assert(/--|Join a world/.test(text), 'Explain requirements or show a result for ' + name);
  }
  if (/[.:](Send|Resend|Attack|EntityInteract|ClickSlot|PickBlock|PickEntity|SubmitSign|WriteBook|SetRecipeBookSettings|SetCrafterSlot|SelectBundleItem|PacketMine|Trade|PlaceBlock|RequestCommandSuggestions)\s*\(/.test(code)) {
    assert(text.startsWith('-- Server action possible.'), 'Label the server action in ' + name);
  }
  if (text.startsWith('-- Server action possible.')) serverActions.add(code);
  if (item.hasSetup) reviews.add(text);
}
for (const lib of api.libraries) for (const item of [lib, ...lib.items]) checkSetup(item.name, item);
for (const group of [...api.services, ...api.classes]) {
  const service = api.services.includes(group);
  const title = (service ? 'Services.' : '') + group.name;
  const signatures = sections.get(title);
  assert(signatures, 'Missing reference section ' + title);
  const members = new Set();
  for (const item of group.items) {
    assert(!members.has(item.name), 'Duplicate member ' + group.name + '.' + item.name);
    members.add(item.name);
    const receiver = item.sep === '.' && item.kind === 'method' ? title : title[0].toLowerCase() + title.slice(1);
    let sig = (service || item.kind === 'field' ? '' : receiver + item.sep) + item.name;
    if (item.kind === 'event') sig += ':Connect(function(' + item.params + ') end) -> Connection';
    else if (item.kind === 'table') sig += ' : table';
    else if (item.kind === 'field') sig += ' : ' + item.type;
    else sig += '(' + item.params + ')' + (item.type ? ' -> ' + item.type : '');
    if (!signatures.has(sig) && !(service && signatures.has(group.name + '.' + sig))) failures.add('Missing signature under ' + title + ' ' + sig);
    // The full reference keeps flows, not 30 variants of a listener that only prints.
    checkSetup(title + '.' + item.name, item);
    const original = sourceExample(item);
    const demo = original.replace(/--.*/g, '').trim();
    const printOnly = /^[\w.]+:(Connect|Once)\(function\([^)]*\)\s+print\([^\n]*\)\s*end\)$/.test(demo);
    const complex = demo.replace(/\bfor [^\n]+ do\s+print\([^\n]*\)\s*end\b/g, '');
    const workflow = demo.split('\n').filter(line => line.trim()).length > 6 ||
      (!printOnly && /\b(for|function|while|repeat|spawn|pcall|waitTicks)\b|:Connect\(/.test(complex));
    const protectedGroup = ['PacketService', 'HookService', 'HttpService', 'FileService', 'ModelService', 'Model', 'Attachment'].includes(group.name);
    const warning = /--.*\b(?:warning|caution|never|do not|permission|unsafe|trusted|private|only send|rules?)\b/i.test(original)
      || (original.split('\n').length > 3 && /--.*\b(?:server|singleplayer)\b/i.test(original));
    if (item.handwritten && (workflow || protectedGroup || warning) && !blocks.has(original.trim())) failures.add('Lost example ' + title + '.' + item.name);
    if (item.kind === 'field') assert(item.type, 'Missing type ' + group.name + '.' + item.name);
  }
}
assert.equal(handbook, read('launcher-app/resources/docs/LUANCHER-FULL.md'));
assert.equal(handbook, read('vscode-luancher/data/LUANCHER-FULL.md'));
assert(!('fullMarkdown' in api), 'Load the handbook through docs:get');
for (const step of api.lessons) {
  assert(step.task && step.result && step.original && step.answer);
  assert.equal(step.example.split(step.original).length, 2);
  assert(handbook.includes(step.task) && handbook.includes('`' + step.answer + '`'));
  check('solution ' + step.title, step.example.replace(step.original, () => step.answer));
}
for (const key of ['Global.hookfunction', 'PacketHook:SetEnabled', 'Entity:Highlight', 'Packet:Hold', 'PacketService.Create',
  'HttpService.Request', 'HttpService.RequestAsync', 'Model:PlayAnimation', 'Recipe.Settings', 'Recipe.Chat',
  'Recipe.Hud', 'Recipe.ToggleMenu', 'InventoryService.OnSlotChanged']) {
  assert(api.recipes.some(r => r.key === key), 'Missing recipe for ' + key);
}
for (const entry of [...api.libraries, ...api.lessons, ...api.recipes]) {
  assert(entry.example && handbook.includes(sourceExample(entry)), 'Missing example for ' + (entry.title || entry.name));
}
assert(handbook.includes('scripts/autorun/'));
assert(read('vscode-luancher/data/completions.txt').includes('Services.HttpService.HttpGet'));
assert(sourceMembers.size > 400, 'Lua declaration scan did not run');
console.log(reviews.size + ' setup notes, ' + serverActions.size + ' marked server actions.');
console.log(sourceMembers.size + ' service declarations checked directly in Lua');
console.log(count + ' entries, ' + checked.size + ' distinct Lua examples, ' + calls + ' resolved calls');
if (failures.size) {
  console.error([...failures].join('\n'));
  process.exitCode = 1;
}
