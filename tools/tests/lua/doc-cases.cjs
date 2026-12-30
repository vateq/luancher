// Send the exact generated snippets to Docs.java, one UTF-8 sample per line.
'use strict';
const api = require('../../../launcher-app/resources/docs/api.json');
const cases = [];
function add(key, sample) {
  cases.push(key + '\t' + Buffer.from(sample).toString('base64'));
}
for (const lesson of api.lessons) {
  add(lesson.key, lesson.example);
  if (lesson.key === 'settings-window') add(lesson.key + '/existing', lesson.example);
  if (lesson.key === 'ModelService.Load') add(lesson.key + '/retry', lesson.example);
  if (lesson.example.split(lesson.original).length !== 2) throw Error('Ambiguous solution for ' + lesson.key);
  add(lesson.key + '/answer', lesson.example.replace(lesson.original, () => lesson.answer));
}
for (const recipe of api.recipes) {
  add(recipe.key, recipe.example);
  if (recipe.key === 'Entity:Highlight') add(recipe.key + '/miss', recipe.example);
  if (recipe.key === 'Recipe.Settings') add(recipe.key + '/existing', recipe.example);
  if (recipe.key === 'HttpService.Request') add(recipe.key + '/slow', recipe.example);
}

// Require a distinct runnable example for each visible outcome, using the shipped API text.
const reference = require('./reference.json');
const samples = new Map();
for (const group of [...api.services, ...api.classes]) {
  for (const item of group.items) {
    const key = group.name + (item.sep || '.') + item.name;
    if (reference[key] || [
      'PlayerService.GetPosition', 'PlayerService.GetBlockPosition', 'PlayerService.GetHealth',
      'PlayerService.GetHunger', 'PlayerService.GetHealthStats', 'PlayerService.GetVelocity',
      'PlayerService.Respawn', 'WorldService.GetDay',
    ].includes(key)) add('Menu.' + key, item.example);
    if (reference[key]) {
      samples.set(key, item.example);
      add('Ref.' + key + '/' + reference[key], item.example);
    }
  }
}
for (const key of Object.keys(reference)) if (!samples.has(key)) throw Error('Missing reference sample for ' + key);
if (samples.size < 60 || new Set(samples.values()).size !== samples.size) throw Error('Expected distinct samples');

// Single-slot reads return nil for empty slots, while list entries carry Empty = true.
for (const [service, name, result] of [
  ['ItemService', 'GetHeldItem', 'Empty hand'], ['ItemService', 'GetDurability', 'Hold a tool or weapon'],
  ['Item', 'Refresh', 'Hold an item first'], ['EnchantService', 'IsEnchanted', 'Hold an item first'],
]) {
  const group = [...api.services, ...api.classes].find(g => g.name === service);
  add('Ref.Empty.' + service + '.' + name + '/' + result, group.items.find(item => item.name === name).example);
}

// The same workflow can document multiple library methods. Execute its exact text once.
const libraries = new Map();
for (const lib of api.libraries) {
  libraries.set(lib.example, lib.name);
  for (const item of lib.items) libraries.set(item.example, item.name);
}
for (const [code, name] of libraries) add('Library.' + name, code);

// Exercise the exact public examples, including methods sharing a single snippet.
const publicExamples = new Map([...api.services, ...api.classes].flatMap(group => group.items.map(m =>
  [group.name + (m.sep || '.') + m.name, m.example])));
for (const key of ['Packet:Set', 'Packet:Delay', 'PlayerService.CritPossible', 'ItemService.GetAttackCharge',
  'PlayerService.Attack', 'PlayerService.GetCritState', 'PlayerService.Walk', 'PacketService.MovementPackets', 'Block:PacketMine',
  'Block:Break', 'PacketService.Send', 'PlayerService.SetVelocity', 'PlayerService.AddVelocity',
  'Entity:Attack', 'EntityService.Attack', 'Block:Place']) {
  if (!publicExamples.has(key)) throw Error('Missing reference ' + key);
  add('Vanilla.' + key, publicExamples.get(key));
  if (key === 'PlayerService.Attack') add('Vanilla.' + key + '/valid', publicExamples.get(key));
  if (key === 'Block:Place') add('Vanilla.' + key + '/empty', publicExamples.get(key));
  if (key === 'Block:PacketMine') add('Vanilla.' + key + '/instant', publicExamples.get(key));
}
for (const [test, names] of Object.entries({
  worldLevel: ['WorldService.LevelChanged'], worldChunk: ['WorldService.ChunkChanged'],
  worldEntity: ['EntityService.EntityChanged'], worldBlockEntity: ['Blocks.BlockEntityChanged'],
  localsound: ['SoundService.OnSound'], localparticles: ['RenderService.OnParticles'],
  hudframes: ['RunService.HudFrames'], display: ['RenderService.OnDisplayChanged'],
  trace: ['WorldService.Trace'], signals: ['Blocks.GetBoxes', 'Blocks.GetFluid', 'Blocks.GetSignals'],
  box: ['WorldService.GetBlockCollisions', 'WorldService.ClipAxis'],
  attributes: ['EntityService.GetAttributeIndex'], effects: ['EntityService.GetEffectIndex'],
  respawn: ['WorldService.GetRespawnPoint', 'WorldService.OnRespawnPointChanged'],
  steps: ['WorldService.GetTickState', 'WorldService.OnTickStateChanged'],
  damage: ['EntityService.GetLastDamageSource'], hurt: ['EntityService.OnHurtPacket'],
  pickup: ['EntityService.OnItemPickup'], changesBatch: ['Blocks.OnBlockUpdates'],
  frame: ['RunService.OnFrame'], reload: ['RunService.ResourcesReloaded'],
  clip: ['Model:GetAnimationEndedSignal', 'Model:GetAnimationProgress'],
  clipList: ['Model:GetAnimations', 'Model:PlayAnimation', 'Model:SetAnimationSpeed', 'Model:StopAnimation'],
  focus: ['Inst:CaptureFocus', 'Inst:ReleaseFocus'],
  selection: ['Inst:GetSelection', 'Inst:SelectText', 'Inst:IsFocused'],
  rename: ['Inst.TabIndex', 'Inst.Tooltip', 'Inst.SelectionStart', 'Inst.CursorPosition'],
})) {
  const code = publicExamples.get(names[0]);
  if (!code || !names.every(name => publicExamples.get(name) === code)) throw Error('Review public examples for ' + names);
  add('Workflow.' + test + '/reference', code);
}

for (const state of ['menu', 'miss']) add('Workflow.trace/' + state, publicExamples.get('WorldService.Trace'));
for (const state of ['menu', 'unloaded']) {
  add('Workflow.signals/' + state, publicExamples.get('Blocks.GetSignals'));
  add('Workflow.box/' + state, publicExamples.get('WorldService.GetBlockCollisions'));
}
for (const [test, key] of Object.entries({
  actionStatus: 'ActionService.Try', entityBoxes: 'WorldService.GetEntityCollisions', sections: 'WorldService.GetChunkSections',
  modifiers: 'EntityService.GetAttributeModifierIndex',
})) {
  if (publicExamples.has(key)) add('Workflow.' + test + '/reference', publicExamples.get(key));
}
if (publicExamples.get('Inst.RememberPosition') !== publicExamples.get('Inst.Tooltip')) {
  add('Workflow.remember/reference', publicExamples.get('Inst.RememberPosition'));
}

// Additional guide examples must run from the Markdown itself, including library imports.
const blocks = [...api.guideMarkdown.matchAll(/^```lua\s*\n([\s\S]*?)^```/gm)].map(m => m[1]);
for (const [key, needle] of Object.entries({
  flight: 'print("Vertical step"', landing: 'print("Ground flag"', mining: 'print("Dig action"',
  lag: 'print("Client tick"', prediction: 'print("Processed through"',
  menu: 'pos and pos.Y or "No world"', panel: 'win:Every(10',
  hand: 'models/bird/bird.glb', cancelPacket: 'hookfunction(Enum.Packet.Attack, function(packet)\n  packet:Cancel()',
  unhook: 'wait(5)\nhook:Unhook()', delay: 'packet:Delay(0.5)', hold: 'packet:Hold()',
  cancel: 'if not job:Poll() then job:Cancel() end',
})) {
  const match = blocks.filter(code => code.includes(needle));
  if (match.length !== 1) throw Error('Expected one guide example for ' + key);
  add('Guide.' + key, match[0]);
}
for (const [key, [needle, ...variants]] of Object.entries({
  profile: ['count % 20 == 0 then print("Position"'], screen: ['not slot.PlayerSlot and not slot.Empty'],
  sign: ['preview(blocks.GetSignEditor())'], popup: ['popup.Selected - popup.First'], lectern: ['book.Page < book.PageCount'], grid: ['book.GetRecipeBook(offset, 32)'],
  helmets: ['GetEquipmentIndex(offset, 32)'], crafter: ['inv.SetCrafterSlot(station, 1, false)', 'menu_changed'],
  bundle: ['inv.SelectBundleItem(bundle, 1)', 'item_changed'], filter: ['state.Settings.CRAFTING.Open, true)', 'state_changed'],
  pick: ['entities.PickEntity(entity, false)', 'entity', 'world_changed', 'target_changed'],
  legacy: ['local copyName = ""', 'copy'],
})) {
  const match = blocks.filter(code => code.includes(needle));
  if (match.length !== 1) throw Error('Expected one guide example for ' + key);
  if (key === 'sign') {
    const event = api.services.find(g => g.name === 'Blocks').items.find(i => i.name === 'OnSignEditorChanged');
    const source = event.hasSetup ? event.example.slice(event.example.indexOf('\n') + 1) : event.example;
    if (match[0].trim() !== source) throw Error('Sign examples differ');
    match[0] = event.example;
  }
  add('Read.' + key, match[0]);
  for (const variant of variants) add('Read.' + key + '/' + variant,
    variant === 'copy' ? match[0].replace('copyName = ""', 'copyName = "base"') : match[0]);
}
for (const [key, [needle, ...variants]] of Object.entries({
  outcomes: ['local mode = "normal"', 'main', 'callback', 'spawn'],
  commands: ['local roots, nextOffset = chat.GetCommandChildren'], suggest: ['RequestCommandSuggestions("/he"', 'busy', 'timeout'],
  catalog: ['local members, cursor = world.GetRegistryTagMembers', 'gone'], changes: ['Signed line deleted'],
  sound: ['sounds.PlayOn('], particles: ['render.SpawnParticle("dust_color_transition"'],
  profileRows: ['local profile = run.GetScriptProfile()', 'timed'], rename: ['panel.RememberPosition = "rename-panel"', 'saved'],
})) {
  const match = blocks.filter(code => code.includes(needle));
  if (match.length !== 1) throw Error('Expected one workflow for ' + key);
  add('Workflow.' + key, match[0]);
  for (const variant of variants) add('Workflow.' + key + '/' + variant,
    key === 'outcomes' ? match[0].replace('mode = "normal"', 'mode = "' + variant + '"') : match[0]);
}
process.stdout.write(cases.join('\n') + '\n');
