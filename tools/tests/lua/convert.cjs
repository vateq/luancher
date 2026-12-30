'use strict';
// Same load order as the game translator. Write only to the ignored build directory.
const fs = require('node:fs');
const vm = require('node:vm');
const context = vm.createContext({ console });
for (const name of [
  'vendor/luaparse/luaparse', 'translate/apiblocks', 'translate/blockdefs', 'translate/blockgen',
  'vendor/blockly/lua_compressed', 'translate/lua2py', 'translate/py2lua', 'translate/lua2blocks',
]) {
  const filename = 'launcher-app/ui/' + name + '.js';
  vm.runInContext(fs.readFileSync(filename, 'utf8'), context, { filename });
}
const T = context.CodeTranslate;
const scripts = 'launcher-app/resources/scripts/';
const tmp = 'lua-mod/build/tmp/lua-offline/';
const blocks = (code, name) => T.blocksFile(T.luaToBlocks(code).state, name);
const paths = [];
const sources = new Map(fs.readdirSync(scripts).filter(file => file.endsWith('.lua')).sort()
  .map(name => [name, fs.readFileSync(scripts + name, 'utf8')]));
const examples = new Set([
  'EntityService.GetAttributeIndex', 'EntityService.GetEffectIndex', 'WorldService.GetRespawnPoint',
  'WorldService.GetTickState', 'EntityService.GetLastDamageSource', 'EntityService.OnHurtPacket',
  'EntityService.OnItemPickup', 'Blocks.OnBlockUpdates', 'RunService.OnFrame',
  'RunService.ResourcesReloaded', 'Model:GetAnimationProgress', 'EntityService.GetAttributeModifierIndex',
  'WorldService.GetChunkSections', 'WorldService.GetEntityCollisions', 'Inst.RememberPosition', 'ActionService.Try'
]);
for (const entry of fs.readFileSync('tools/examples.txt', 'utf8').replace(/\r/g, '').split(/^@@ /m)) {
  const [header, ...lines] = entry.split('\n');
  const id = header.split(' ')[0];
  if (!examples.delete(id)) continue;
  const name = 'example-' + id.replace(':', '.') + '.lua';
  const code = lines.join('\n').trim();
  fs.writeFileSync(tmp + name, code);
  sources.set(name, code);
}
if (examples.size) throw Error('Missing examples: ' + [...examples].join(', '));
// Exercise the real synchronously dispatched callback, including valid values
// which Python normally treats as false and the first slot of the hotbar.
const callback = `hookfunction(Enum.Packet.Set_Carried_Item, function(packet)
  local slot = packet:Get("slot")
  if slot then
    local original = packet:Get("slot") or 8
    assert((slot or 8) == original)
    local offset = packet:Get("slot") and 0 or 5
    packet:Set("slot", original + 1 + offset)
  end
end)
hookfunction(Enum.Packet.Rename_Item, function(packet)
  if packet:Get("name") then packet:Cancel() end
end)
hookfunction(Enum.Packet.Container_Click, function(packet)
  local id = packet:Get("containerId")
  local missing = not id
  if not missing then packet:Cancel() end
end)
hookfunction(Enum.Packet.Attack, function(packet)
  packet:Cancel()
  assert(packet:IsCancelled())
end)`;
fs.writeFileSync(tmp + 'example-packet-methods.lua', callback);
sources.set('example-packet-methods.lua', callback);
fs.writeFileSync(tmp + 'roundtrip.txt', [...sources.keys()].join('\n'));
for (const [name, input] of sources) {
  const py = T.luaToPy(input);
  const back = T.pyToLua(py);
  const block = blocks(input, name);
  const variants = {
    'back.lua': back,
    'blocks.lua': block,
    'blocks-back.lua': T.pyToLua(T.luaToPy(block)),
    'back-blocks.lua': blocks(back, name),
    'mpy': py,
    'blocks.mpy': T.luaToPy(block),
  };
  for (const [suffix, code] of Object.entries(variants)) {
    const file = name + '.' + suffix;
    fs.writeFileSync(tmp + file, code);
    paths.push(file);
  }
}
// Include an ordinary mPy assignment without the UI scripts' protected calls.
const paging = [
  'local entities = Services.EntityService',
  'local first, offset = entities.GetEntityIndex(0, 1)',
  'assert(offset == 1 and first[1].Id == 7)',
  'local last, done = entities.GetEntityIndex(offset, 1)',
  'assert(done == nil and last[1].Id == 9)',
].join('\n');
// The menu scripts bind range in a helper. A local parameter must not shadow the builtin outside it.
fs.writeFileSync(tmp + 'paging.mpy', T.luaToPy(paging) + [
  '', 'def apply(range):', '    return range(4)', 'assert apply(lambda n: n + 3) == 7',
  'assert len(range(4)) == 4', '',
].join('\n'));
paths.push('paging.mpy');
fs.writeFileSync(tmp + 'cases.txt', paths.join('\n'));

// The library catalog doubles as runnable documentation. Reject examples that drift from their headers.
const assert = require('node:assert/strict');
const imports = 'launcher-app/resources/imports/';
const manifest = JSON.parse(fs.readFileSync(imports + 'imports.json', 'utf8'));
const ids = [];
for (const { id, file, example } of manifest) {
  if (id === 'tools') {
    // The packet library has a separate author and example format. Still exercise its installed example.
    T.parseLua(fs.readFileSync(imports + file, 'utf8'));
    T.parseLua(example);
    fs.writeFileSync(tmp + id + '.example.lua', example);
    continue;
  }
  assert.match(id, /^[a-z0-9_]+$/);
  assert.equal(file, id + '.lua');
  const source = fs.readFileSync(imports + file, 'utf8');
  assert.equal(example.split('\n').length, 5, file);
  const header = source.split('\n').slice(2, 7).map(line => line.slice(5)).join('\n');
  assert.equal(header, example, file);
  T.parseLua(source);
  T.parseLua(example);
  ids.push(id);
  fs.writeFileSync(tmp + id + '.example.lua', example);
}
assert.deepEqual([...ids.map(id => id + '.lua'), 'tools.lua'].sort(), fs.readdirSync(imports).filter(f => f.endsWith('.lua')).sort());
fs.writeFileSync(tmp + 'libraries.txt', ids.join('\n'));
