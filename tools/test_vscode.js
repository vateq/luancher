'use strict';
// Minimal VS Code values sufficient for language providers. Never activate the extension or its bridge.
const assert = require('node:assert/strict');
const path = require('node:path');
const Module = require('node:module');
const language = require('../vscode-luancher/api-assist');
const data = require('../vscode-luancher/data/api.json');
const fs = require('node:fs');
const extensionPath = path.resolve(__dirname, '../vscode-luancher');
class Position {
  constructor(line, character) { Object.assign(this, { line, character }); }
  translate(lines, chars) { return new Position(this.line + lines, this.character + chars); }
}
class Range { constructor(start, end) { Object.assign(this, { start, end }); } }
class MarkdownString {
  constructor(value = '') { this.value = value; }
  appendMarkdown(s) { this.value += s; }
  appendCodeblock(s) { this.value += s; }
  appendText(s) { this.value += s; }
}
const vscode = { Position, Range, MarkdownString, CompletionItemKind: {}, CodeActionKind: { QuickFix: 'quickfix' },
  CompletionItem: class { constructor(label) { this.label = label; } },
  SnippetString: class { constructor(value) { this.value = value; } },
  Hover: class { constructor(md) { this.md = md; } },
  SignatureInformation: class {}, ParameterInformation: class {}, SignatureHelp: class {},
  CodeAction: class {}, WorkspaceEdit: class { replace(uri, range, label) { this.label = label; } } };
const original = Module._load;
Module._load = function (id, ...args) { return id === 'vscode' ? vscode : original.call(this, id, ...args); };
const ext = require('../vscode-luancher/extension')._test;
const features = require('../vscode-luancher/features');
const { LuancherDebugSession } = require('../vscode-luancher/debugger');
Module._load = original;
ext.loadCompletions({ extensionPath });
function document(source) {
  const lines = source.split('\n');
  const end = new Position(lines.length - 1, lines.at(-1).length);
  const offset = p => lines.slice(0, p.line).join('\n').length + Number(p.line > 0) + p.character;
  return { end, fileName: 'test.mlua', languageId: 'mlua', lineCount: lines.length, lineAt: i => ({ text: lines[i] }),
    getText: range => range ? source.slice(offset(range.start), offset(range.end)) : source,
    getWordRangeAtPosition: () => new Range(new Position(end.line, 0), end) };
}
function complete(code, label) {
  const doc = document(code);
  const items = ext.completionProvider.provideCompletionItems(doc, doc.end);
  return items.find(item => item.label === label);
}
assert.match(complete('local e = Services.EventService\ne.OnD', 'OnDamage').insertText.value, /:Connect\(function\(amount, event\)/);
assert(complete('local s = Services.EventService.OnJump\ns:', 'Once'));
assert(complete('local E = Services.EventService\nE.OnDamage:Connect(function(hp, ev)\n  ev.', 'OldHealth'));
assert(complete('local E = Services.EventService\nE.OnDamage:Connect(function(hp, ev)\n  if hp > 0 then ev:', 'Cancel'));
assert(!complete('Services.EventService.OnDamage:Connect(function(hp, ev) end)\nev.', 'OldHealth'));
assert(complete('Services.PacketService.PacketSent:Once(function(info)\n  info.', 'Blocked'));
assert(complete('hookfunction(Enum.Packet.Attack, function(p)\n  p:', 'Set'));
assert(complete('hook', 'hookfunction'));
assert(complete('local h = hookfunction(Enum.Packet.Attack, print)\nh:', 'Unhook'));
assert(!complete('Services.', 'HookService'));
assert(!complete('Services.PacketService.', 'StartCapture'));
assert(complete('local p = Services.PacketService\np.MovementPackets.', 'Rotation'));
assert(complete('local p = Services.PacketService.Create("example", {})\np.', 'Id'));
assert(!complete('local p = Services.PacketService.Create("example", {})\np.', 'Text'));
assert(complete('local c = Services.InstanceService.Create\nlocal label = c("TextLabel")\nlabel.', 'Text'));
assert.match(complete('Signal.', 'new').insertText.value, /^new\(/);
assert.match(complete('local t = Services.InstanceService.Create("TextBox")\nt.', 'GetPropertyChangedSignal').insertText.value, /^:GetPropertyChangedSignal\(/);
assert.match(complete('local t = Services.InstanceService.Create("TextBox")\nt.', 'FocusLost').insertText.value, /function\(enterPressed\)/);
assert(complete('local b = Services.Blocks.GetTargetBlock()\nlocal above = b:Above()\nabove.', 'Name'));
const panel = 'local P = require("panels")\nlocal win = P.Window("Demo")\n';
const every = complete(panel + 'win:', 'Every');
assert.match(every.detail, /Window:Every\(intervalTicks, callback\)/);
assert.match(every.documentation.value, /Heartbeat/);
assert.match(every.documentation.value, /win:CloseButton/);
assert.match(complete(panel + 'win.', 'CloseButton').insertText.value, /^:CloseButton/);
assert(complete(panel + 'local view = win:Search(tab, names, print)\nview:', 'SetItems'));
assert(complete('local T = require("timers")\nlocal timer = T.After(2, print)\ntimer:', 'Cancel'));
assert(complete('local Inv = require("inventory")\nlocal watch = Inv.AutoRefill()\nwatch:', 'Stop'));
assert(complete('local T = require("timers")\nT.', 'Every'));
assert(complete('local T = require("tools")\nT.packetspy.', 'load'));
assert(complete('local m = Services.ModelService.Load("file.glb")\nm:', 'AttachTo'));
assert.match(complete('local m = Services.ModelService.Load("file.glb")\nlocal a = m:AttachTo(player, part)\na.', 'Set').insertText.value, /^:Set/);
assert(complete('Services.Players.LocalPlayer.', 'Position'));
assert(complete('Enum.KeyCode.', 'D'));
assert(!complete('--[=[\nServices.', 'PacketService'));
const inv = 'local inv = Services.InventoryService\n';
assert(complete(inv + 'local m = inv.GetMenuState()\nm.Slots[1].Ca', 'CanTake'));
assert(complete('local rows = Services.EntityService.GetEquipmentIndex()\nrows[i].', 'Equipment'));
const unrelated = document('print(1,');
assert.deepEqual(ext.completionProvider.provideCompletionItems(unrelated, unrelated.end, null, { triggerCharacter: ',' }), []);
assert(complete('Services.Blocks.OnSignEditorChanged:Connect(function(prev, editor)\neditor.', 'Lines'));
assert(complete('Services.PlayerService.OnMovementChanged:Connect(function(prev, now)\nnow.', 'Sprinting'));
assert(complete('local bounds = Services.WorldService.GetBounds()\nbounds.Border.', 'WarningBlocks'));
assert(complete(inv + 'inv.OnContainerSlotChanged:Connect(function(slot, a, b)\nb.', 'Empty'));
assert(complete(inv + 'local m, why = inv.GetMenuState()\nm.', 'Slots'));
assert(complete(inv + 'local m = inv.GetMenuState()\nlocal slot = m.Slots[1]\nslot.', 'CanPlaceCarried'));
assert(complete(inv + 'inv.OnMenuStateChanged:Connect(function(old, now)\nnow.Carried.', 'Count'));
assert(!complete(inv + 'inv.OnMenuStateChanged:Connect(function(old, now)\nnow.', 'Slots'));
assert(complete(inv + 'inv.OnStationChanged:Once(function(prev, curr)\ncurr.', 'PageCount'));
assert(complete('Services.ItemService.GetMapChangedSignal():Connect(function(a,b)\nb.', 'Locked'));
assert(complete('local pl = Services.PlayerService\nlocal watch = pl.GetAdvancementChangedSignal(id)\nwatch:Once(function(prev,next)\nprev.', 'Progress'));
assert(complete('Services.WorldService.ChunkChanged:Connect(function(chunk)\nchunk.', 'ChunkX'));
assert(complete('Services.RenderService.OnParticles:Connect(function(batch, count)\nfor i, p in ipairs(batch) do\np.', 'DX'));
assert(complete('local c = Services.CraftingService.GetRecipeBookState()\nc.Settings.CRAFTING.', 'Filtering'));
assert(complete('local rows, cursor = Services.EntityService.GetEquipmentIndex()\nlocal first = rows[1]\nfirst.', 'Equipment'));
assert(complete('local rows = Services.WorldService.GetHeights(x,z,3,3)\nfor _, cell in ipairs(rows) do\ncell.', 'SurfaceY'));
const attach = 'local ok, hat = pcall(Services.ModelService.Load, "hat.glb")\nlocal a = hat:AttachTo(players[1], Enum.BodyPart.Head, {\n';
assert.equal(complete(attach + 'Of', 'Offset').insertText.value, 'Offset = $0');
assert(complete(attach + 'Offset = Vector3.new(0, 0, 0), -- detail\n', 'Scale'));
assert(!complete(attach + 'Offset = Vector3.new(0, 0, 0), ', 'Offset'));
assert(!complete(attach + 'Offset = ', 'Scale'));
assert(!complete(attach + 'Color = {', 'Scale'));
assert(!complete(attach + '-- Scale', 'Scale'));
assert(!complete(attach + '})\nlocal other = {', 'Scale'));
assert(!complete(attach.replace('players[1], ', ''), 'Offset'));
assert(complete(attach + '})\na:Set({', 'Rotation'));
assert(complete('Services.HttpService.RequestAsync({Headers = {X = "},"}, ', 'Body'));
function hoverText(source) {
  const doc = document(source);
  return ext.hoverProvider.provideHover(doc, doc.end.translate(0, -2)).md.value;
}
assert.match(hoverText(attach + 'Offset'), /Vector3 in blocks/);
assert.match(hoverText('local m = Services.ModelService.Load("file.glb")\nm:AttachTo'), /HideInFirstPerson/);
assert.match(hoverText(inv + 'inv.OnMenuStateChanged'), /Carried : StackSnapshot/);
assert.match(hoverText('Services.ChatService.GetCommandSuggestions'), /Items : Suggestion\[\]/);
assert.match(hoverText('Services.WorldService.GetTickState'), /Target ticks per second/);
assert(complete('local point = Services.WorldService.GetRespawnPoint()\npoint.', 'Yaw'));
assert(complete('local fx = Services.EntityService.GetEffectIndex()\nlocal row = fx[1]\nrow.Effects[1].', 'Amplifier'));
assert(complete('Services.EntityService.OnHurtPacket:Connect(function(hurt)\nhurt.', 'DamageType'));
assert(complete('Services.Blocks.OnBlockUpdates:Once(function(batch)\nbatch.', 'Positions'));
assert(complete('local m = Services.ModelService.Load("hat.glb")\nlocal state = m:GetAnimationProgress()\nstate.', 'Finished'));

const hoverDoc = document('local p = Services.PacketService\np.Create');
const hover = ext.hoverProvider.provideHover(hoverDoc, hoverDoc.end.translate(0, -2));
assert.match(hover.md.value, /PacketRecord/);
assert.match(hover.md.value, /set_carried_item/);
const sig = document('Services.PacketService.Create("a,b", { slot = 1, value = 2 }, ');
assert.equal(ext.signatureProvider.provideSignatureHelp(sig, sig.end).activeParameter, 2);
const completions = fs.readFileSync(path.join(extensionPath, 'data/completions.txt'), 'utf8').trim().split('\n').map(line => {
  const key = line.split('|')[0].replaceAll(':', '.');
  const cut = key.lastIndexOf('.') + 1;
  return { key, parent: key.slice(0, cut), label: key.slice(cut), detail: line.slice(line.indexOf('|') + 1) };
});
const index = language.buildIndex(completions, data);
const check = (text, py = false) => language.problems(text, index, py, !py);
// These are packet filters, not an exact-name subscription list.
const listen = (id, body = 'print(msg.Name)', dir = '') =>
  `hookfunction(Enum.Packet.${id}, function(msg) ${body} end${dir})`;
const move = listen('Move_Player_Pos');
const turn = listen('Move_Player_Pos_Rot');
// The old bundle fields still work but are intentionally hidden from completion.
assert(!complete('hookfunction(Enum.Packet.Attack, function(p) p.', 'Bundled'));
assert.deepEqual(check(listen('Attack','print(msg.Bundled, msg.BundleId, msg.BundleIndex)')), []);
assert.equal(check('hookfunction("player_pos", function(p) p:Sned() end)')[0]?.fixes?.[0], 'Send');
assert.match(check('hookfunction("move_playre_pos", print)')[0]?.message, /move_player_pos/i);
assert.deepEqual(check('hookfunction("move", print)\nhookfunction("set_health", print)'), []);
assert.deepEqual(check('hookfunction(Services.ChatService.Send, function(x) print(x) end)\nhookfunction("attack", print)'), []);
assert.deepEqual(check('hookfunction("player_abilities",print,"in")\nhookfunction("player_abilities",print,"out")'), []);
assert.deepEqual(check('hookfunction("minecraft:attack", print)\nhookfunction("ServerboundPunchPacket", print)'), []);
assert.equal(check('hookfunction("minecraft:attack", print)\nhookfunction(Enum.Packet.Attack, print)').length,1);
assert.deepEqual(check('local a = ' + move + '\nlocal function stop() a:Unhook() end'), []);
assert.equal(check(listen('Attack','msg:Delay(-1)'))[0]?.error, true);
assert.deepEqual(check('hookfunction("player_pos", function(p) p:Cancel() end)'), []);
assert.deepEqual(check('hookfunction("move", function(p) p:Set("x", nil) end)'), []);
assert.deepEqual(check('hookfunction("move", function(p) local inner = function(p) p:Other() end end)'), []);
assert.deepEqual(check('hookfunction("move", function(p) p.Cancel(p) end)'), []);
assert.deepEqual(check('hookfunction("move", function(p) p.DoSomething = true end)'), []);
const capture = 'local saved\nhookfunction(Enum.Packet.Punch, function(msg)\n  saved = msg:Hold()\nend)\n';
assert(complete(capture + 'saved:', 'Send'), 'Suggest Send on a held packet outside the callback');
assert(!complete(capture + 'saved = {}\nsaved:', 'Send'));
assert(!complete(capture + 'msg:', 'Delay'));
assert.equal(check(capture + 'if saved then saved:Sned() end')[0]?.fixes?.[0], 'Send');
assert.match(check(listen('Attack','msg:Delay("later")'))[0]?.message, /seconds/);
assert.match(check(listen('Attack','msg:Name()'))[0]?.message, /field/i);
assert.deepEqual(check('local target = Enum.Packet.Punch\nhookfunction(target, function(p) p:Cancel() end)'), []);
assert.deepEqual(check('local foo = ' + move + '\nfoo:Unhook()\n' + turn), []);
assert.equal(check('local hook = ' + move + '\nlocal function stop() hook:Unhook() end\n' + turn).length,1);
assert.deepEqual(check('local hook = ' + move + '\nlocal un = hook.Unhook\nun(hook)'), []);
const typo = check(listen('Atack'));
assert.equal(typo[0]?.fixes?.[0], 'Attack', 'Unknown Enum.Packet member should suggest a real packet');
assert.equal(check(listen('Attack', 'msg:Canel()'))[0]?.fixes?.[0], 'Cancel');
assert.equal(check(listen('Attack', 'print(msg.Diretion)'))[0]?.fixes?.[0], 'Direction');
assert.equal(check('local h = ' + move + '\nh:Unhok()')[0]?.fixes?.[0], 'Unhook');
assert.equal(check(listen('Attack', 'local saved = msg:Hold() saved:Snd()'))[0]?.fixes?.[0], 'Send');
for (const pair of [[move,turn], [turn,move], [move,move], ['hookfunction("player_pos", print)', turn]]) {
  const overlap = check(pair.join('\n'));
  assert.equal(overlap.length, 1, pair.join('\n'));
  assert.match(overlap[0].message, /both|overlap/i);
  assert(overlap[0].start >= pair[0].length);
}
assert.equal(check('hookfunction(Enum.Packet.Attack)')[0]?.error, true);
assert.equal(check('hookfunction(Enum.Packet.Attack, true)')[0]?.error, true);
assert.match(check(listen('Attack','msg:Delay()'))[0]?.message, /seconds/);
assert.match(check(listen('Attack','msg.Cancel()'))[0]?.message, /:Cancel/);
assert.deepEqual(check('local h = ' + move + '\nh:Unhook()\n' + turn), []);
assert.deepEqual(check(listen('Move_Player_Pos', 'print(msg.Name)', ', "in"') + '\n' + turn), []);
assert.deepEqual(check('hookfunction(Services.ChatService.Send, function(msg) msg:upper() end)'), []);
assert.deepEqual(check(listen('attack', 'do local msg = {} msg:Other() end msg:Cancel()')), []);
assert.deepEqual(check('local hookfunction = print\nhookfunction("x")'), []);
assert.deepEqual(check('local Enum = {Packet={}}\nprint(Enum.Packet.Custom)'), []);
assert.deepEqual(check('if flag then ' + turn + ' else ' + move + ' end'), []);
assert.deepEqual(check('print(Enum.Packet.ATTACK, Enum.Packet:GetEnumItems())'), []);
assert(complete('hookfunction(Enum.Packet.', 'Move_Player_Pos_Rot'));
assert.match(complete('Enum.Packet.', 'Move_Player_Pos').documentation, /Move_Player_Pos_Rot/);
assert(complete('hookfunction(Enum.Packet.Attack, function(msg)\nlocal saved = msg:Hold()\nsaved:', 'Send'));
assert(!complete('hookfunction(Services.ChatService.Send, function(msg)\nmsg:', 'Hold'));
assert.match(complete('hook', 'hookfunction').insertText.value, /function\(packet\)/);

assert.equal(check('--[=[ Services.Wrong() ]=]\nlocal s = "--Hi" -- Services.Bad\nprint(Enum.Items.Mod_Only)').length, 0);
assert.equal(check('print("x") # Services.Wrong', true).length, 0);
assert.equal(check('local bad = // 1')[0].error, true);
const source = 'local a = "--"  local x = Services.PakcetService\nprint(Enum.BodyPart.Haed, Services.PlayerService.getHealth())';
const examples = new Set([...data.classes, ...data.services].flatMap(g => g.items.map(i => i.example)));
for (const example of examples) assert.deepEqual(check(example), [], 'False diagnostic in ' + example);
const issues = check(source);
assert.deepEqual(issues.map(i => i.fixes[0]), ['PacketService', 'Head', 'GetHealth']);
assert.deepEqual(issues.map(i => source.slice(i.start, i.start + i.length)), ['PakcetService', 'Haed', 'getHealth']);
const aliasSource = 'local p, h = Services.PacketService, Services.HttpService\np . GetFieldTpyes()\nh.GeneratGUID()';
const aliases = check(aliasSource);
assert.deepEqual(aliases.map(a => a.fixes[0]), ['GetFieldTypes', 'GenerateGUID']);
assert.deepEqual(aliases.map(a => aliasSource.slice(a.start, a.start + a.length)), ['GetFieldTpyes', 'GeneratGUID']);
assert.deepEqual(check('local p = Services.PacketService\np = {}\np.Other()'), []);
assert.deepEqual(check('local p = Services.PacketService\nlocal function inspect(p) p.Other() end'), []);
// Older names still work, so an old script shows no warning.
assert.deepEqual(check('Services.HookService.HookPacket("move", print)\nlocal p = Services.PacketService\np.StartCapture()\np.GetPackets()'), []);
assert.deepEqual(check('local Services = {}\nServices.Game()'), []);
assert.deepEqual(check('local data = { Services = {} }\ndata.Services.Other()'), []);
assert.deepEqual(check('local p = Services.HttpService\np.RequestAsync({Url="https://example.com/"})'), []);
const fixes = ext.fixesProvider.provideCodeActions({}, null, { diagnostics: [{ source: 'Luancher', code: 'name:Head' }] });
assert.equal(fixes[0].edit.label, 'Head');
console.log('VS Code completions, aliases, hover, signatures, syntax, diagnostics and quick fixes passed.');

const manifest = require('../vscode-luancher/package.json').contributes;
assert.equal(manifest.configuration.properties['luancher.runOnSave'].default, false);
assert(manifest.commands.some(c => c.command === 'luancher.toggleRunOnSave'));
assert(complete('local s = Signal.new()\ns:', 'DisconnectAll'));
assert(complete('Services.PacketService.PacketReceived:Once(function(info)\n  info.', 'Modified'));
assert(complete('local http = Services.HttpService\nhttp.', 'RequestAsync'));
assert(complete('local r = Services.HttpService.Get("https://example.com/")\nr.', 'StatusCode'));
assert(complete('local ok, hat = pcall(Services.ModelService.LoadAsync, "cap.glb")\nhat:', 'PlayAnimation'));
assert(complete('local job = Services.HttpService.Request({Url = "test"})\njob:', 'Cancel'));
assert(complete('local job = Services.HttpService.Request({})\nlocal r = job:Await()\nr:', 'ReadBytes'));
assert(complete('Services.InventoryService.OnSlotChanged:Connect(function(slot, old, new)\n new.', 'Count'));
assert(complete('Services.InventoryService.OnSlotChanged:Connect(function(slot, old, new)\n old.', 'Empty'));
for (const part of Object.keys(data.enumMembers.BodyPart)) assert(complete('Enum.BodyPart.', part));
// Changing an earlier line, even with no change to the member prefix, invalidates the cache.
const edit = document('local p = Services.PacketService\np.');
assert(ext.completionProvider.provideCompletionItems(edit, edit.end).some(c => c.label === 'GetFieldTypes'));
Object.assign(edit, document('local p = Services.ModelService\np.'));
const edited = ext.completionProvider.provideCompletionItems(edit, edit.end);
assert(edited.some(c => c.label === 'LoadAsync') && !edited.some(c => c.label === 'GetFieldTypes'));

async function paletteTests() {
  const commands = new Map(), noop = () => {};
  const sent = [], received = [];
  vscode.EventEmitter = class { fire(data) { received.push(data); } };
  const debug = new LuancherDebugSession({
    findBridge: () => ({}), scriptName: () => 'loop.mlua',
    async request(_, method, route, body) {
      assert.equal(method, 'POST');
      assert.equal(route, '/debug/breakpoints');
      sent.push(body);
      if (body.lines[0]?.condition === 'foo()') throw new Error('Unsupported condition');
      return { ok: true };
    },
  });
  await debug.handleMessage({ type: 'request', command: 'initialize' });
  assert(received[0].body.supportsConditionalBreakpoints);
  const set = args => debug.handleMessage({ type: 'request', command: 'setBreakpoints',
    arguments: { source: { path: 'loop.mlua' }, ...args } });
  await set({ breakpoints: [{ line: 3 }, { line: 5, condition: ' count >= 5 ' }] });
  assert.deepEqual(sent.at(-1), { name: 'loop.mlua', lines: [3, { line: 5, condition: 'count >= 5' }] });
  assert(received.at(-1).body.breakpoints.every(p => p.verified));
  await set({ breakpoints: [{ line: 5, condition: 'foo()' }] });
  const point = received.at(-1).body.breakpoints[0];
  assert(!point.verified && point.message.includes('Unsupported condition'));
  assert.deepEqual(sent.at(-1).lines, []);
  await set({ lines: [7] });
  assert.deepEqual(sent.at(-1).lines, [7]);
  console.log('Conditional breakpoints: mixed lines, rejection and legacy format passed.');
  vscode.commands = {registerCommand: (id, handler) => commands.set(id, handler)};
  vscode.languages = {registerCodeLensProvider: noop, registerColorProvider: noop,
    registerDefinitionProvider: noop, registerDocumentSymbolProvider: noop};
  vscode.workspace = {textDocuments: [], onDidOpenTextDocument: noop, onDidSaveTextDocument: noop,
    onDidCloseTextDocument: noop, onDidChangeConfiguration: noop, openTextDocument: doc => doc};
  features.register({subscriptions: []}, {lessons: data.lessons, recipes: data.recipes, saveRuns: {}});
  for (const [id, entries] of [['luancher.openLesson', data.lessons], ['luancher.openRecipe', data.recipes]]) {
    assert(manifest.commands.some(c => c.command === id));
    for (const [i, entry] of entries.entries()) {
      vscode.window = {
        showQuickPick(options, prefs) {
          assert(prefs.matchOnDetail && options.length === entries.length);
          assert(options[i].label.includes(entry.title));
          return options[i];
        },
        showTextDocument: doc => doc,
      };
      const doc = await commands.get(id)();
      assert.equal(doc.language, 'mlua');
      assert(doc.content.includes(entry.example) && doc.content.includes(entry.text));
      if (entry.task) for (const text of [entry.task, entry.result, entry.original, entry.answer]) assert(doc.content.includes(text));
    }
    vscode.window = {showQuickPick: () => undefined};
    assert.equal(await commands.get(id)(), undefined);
  }
  console.log('Palette: all lessons, tasks, solutions, recipes and cancelled selections passed.');
}

// Measure the real completion provider without an extension host or a running game.
function largeDocumentTest() {
  const lines = ['local ps = Services.PacketService'];
  for (let i=0; i<10000; i++) lines.push('local n' + i + ' = math.floor(' + i + ' / 3) -- a row');
  const doc = {}, prefix = lines.join('\n') + '\n';
  const times = [];
  for (let length=3; length<=10; length++) {
    Object.assign(doc, document(prefix + 'ps.Resend'.slice(0, length)));
    const pos = doc.end;
    const start = performance.now();
    const entries = ext.completionProvider.provideCompletionItems(doc, pos);
    times.push(performance.now() - start);
    assert(entries.some(item => item.label === 'Resend'));
  }
  const first = times.shift(), median = times.sort((a,b) => a-b)[3];
  console.log(doc.lineCount + ' lines, ' + doc.getText().length + ' chars. First completion ' +
    first.toFixed(2) + ' ms, typing median ' + median.toFixed(2) + ' ms.');
}
largeDocumentTest();
async function saveTests() {
  const calls = [];
  let enabled = false;
  const saves = require('../vscode-luancher/run-on-save').createSaveRuns(
    () => enabled, file => file.startsWith('scripts/'), uri => calls.push(uri));
  const file = name => ({ fileName: name, uri: name, isDirty: false });
  const a = file('scripts/a.mlua'), b = file('scripts/b.py');
  saves.saved(a);
  enabled = true;
  saves.saved(file('elsewhere.lua'));
  saves.saved(file('scripts/notes.txt'));
  await new Promise(resolve => setTimeout(resolve, 200));
  assert.deepEqual(calls, []);
  saves.saved(a);
  saves.saved(a);
  saves.saved(b);
  await new Promise(resolve => setTimeout(resolve, 200));
  assert.deepEqual(calls, [a.uri, b.uri]);
  saves.saved(a);
  a.isDirty = true;
  a.save = async () => { a.isDirty = false; saves.saved(a); return true; };
  assert(await saves.saveBeforeRun(a));
  a.isDirty = true;
  a.save = async () => false;
  assert.equal(await saves.saveBeforeRun(a), false);
  saves.saved(b);
  saves.cancel(b);
  await new Promise(resolve => setTimeout(resolve, 200));
  assert.equal(calls.length, 2);
  saves.saved(b);
  enabled = false;
  await new Promise(resolve => setTimeout(resolve, 200));
  enabled = true;
  saves.saved(b);
  saves.dispose();
  await new Promise(resolve => setTimeout(resolve, 200));
  assert.equal(calls.length, 2);
  console.log('Run on save: opt-in, per-file debounce, explicit saves, cancellation and save failure passed.');
}
paletteTests().then(saveTests).then(require("./test_vscode_workflows").run).catch(err => { console.error(err); process.exitCode = 1; });
