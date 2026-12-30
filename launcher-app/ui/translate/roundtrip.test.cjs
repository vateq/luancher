'use strict';
// Run with node launcher-app/ui/translate/roundtrip.test.cjs from a checkout.
// Load the same scripts, in the same order, as the game's offline translator.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { test } = require('node:test');

const context = vm.createContext({ console });
for (const name of [
  'vendor/luaparse/luaparse', 'translate/apiblocks', 'translate/blockdefs', 'translate/blockgen',
  'vendor/blockly/lua_compressed', 'translate/lua2py', 'translate/py2lua', 'translate/lua2blocks',
]) {
  const filename = path.resolve(__dirname, '..', name + '.js');
  vm.runInContext(fs.readFileSync(filename, 'utf8'), context, { filename });
}
const T = context.CodeTranslate;
const blocks = (code, name = 'test') => T.blocksFile(T.luaToBlocks(code).state, name);
const roundTrip = code => T.pyToLua(T.luaToPy(code));

test('arrays, numeric dictionary keys and multiple results survive mPy conversion', () => {
  const code = roundTrip([
    'local names, page = {}, 1',
    'names[#names + 1] = "hat.glb"',
    'local lookup = { [0] = 9 }',
    'local ok, err = pcall(loadModel, names[page])',
    'assert(ok and lookup[0] == 9, "error")',
  ].join('\n'));
  assert.match(code, /table\.insert\(names, "hat\.glb"\)/);
  assert.match(code, /ok, err = pcall\(loadModel, names\[page\]\)/);
  assert.match(code, /assert\(ok and lookup\[0\] == 9/);
});

test('a generated callback does not replace the function it wraps', () => {
  const code = T.luaToPy('local function button(fn) click:Connect(function() attempt(fn) end) end');
  assert.match(code, /attempt\(fn\)/);
  assert.doesNotMatch(code, /def fn\(/);
});

test('a packet read is evaluated once and repeated conversion does not nest truth checks', () => {
  const lua = 'hookfunction(Enum.Packet.Attack, function(p) if p:Get("foo") then p:Cancel() end end)';
  const once = T.luaToPy(lua);
  const twice = T.luaToPy(T.pyToLua(once));
  assert.equal(twice.match(/\.Get\(/g).length, 1);
  assert.equal(twice, once);
});

test('block procedures can see the variables of a simultaneous declaration', () => {
  const code = T.cleanBlocksLua(blocks('local a, b = 1, 2\nlocal function sum() return a + b end\nprint(sum())'), false);
  assert.match(code, /^local a, b\nfunction sum\(/);
  assert.match(code, /\na, b = 1, 2/);
});

test('a forward reference in a tuple preserves both the list index and the other local', () => {
  const lua = T.pyToLua([
    'def push(item):',
    '    queue.append(item)',
    'queue, first = [], 1',
    'push(7)',
    'print(queue[first - 1])',
  ].join('\n'));
  assert.match(lua, /local first\b/);
  assert.match(lua, /print\(queue\[first\]\)/);
});

test('raw locals and closures retain their scope without disabling independent procedures', () => {
  const code = T.cleanBlocksLua(blocks([
    'local file = "hat.glb"',
    'local function readHat() return "models/" .. file end',
    'local function showHat() print(readHat()) end',
    'local function twice(n) return n * 2 end',
    'showHat()',
    'print(twice(3))',
  ].join('\n')), false);
  assert.match(code, /local file = "hat\.glb"[\s\S]+local function readHat\(\)[\s\S]+local function showHat\(\)/);
  assert.doesNotMatch(code, /\bfile2\b/);
  assert.match(code, /^function twice\(/m);
});

test('a dynamic Lua for loop keeps its signed step even when the list is empty', () => {
  const code = 'local n = 0\nfor i = 1, n do print(i) end\nfor j = n, 1, -1 do print(j) end';
  const result = T.cleanBlocksLua(blocks(code), false);
  assert.match(result, /for i = 1, n do/);
  assert.match(result, /for j = n, 1, -1 do/);
  assert.doesNotMatch(result, /math\.abs/);
});

test('missing dictionary values translate to get while assignments stay writable', () => {
  const code = T.luaToPy('local cache = {}\nlocal key = "a"\nlocal found = cache[key]\ncache[key] = 1');
  assert.match(code, /found = cache\.get\(key\)/);
  assert.match(code, /cache\[key\] = 1/);
});

test('an unrestricted Heartbeat callback still runs outside a world', () => {
  const code = blocks('Services.RunService.Heartbeat:Connect(function() print("tick") end)');
  assert.doesNotMatch(T.cleanBlocksLua(code, false), /InGame\(/);
});

test('CRLF block metadata round trips even with a comment terminator in a text field', () => {
  const code = blocks('print("a ]==] b")').replace(/\n/g, '\r\n');
  T.parseLua(code);
  const marker = T.BLOCKS.MARK;
  const data = JSON.parse(code.slice(code.lastIndexOf(marker) + marker.length, code.lastIndexOf(T.BLOCKS.END)));
  assert.match(JSON.stringify(data), /a \]==\] b/);
  const py = T.luaToPy(code);
  assert.match(py, /a \]==\] b/);
  assert.doesNotMatch(py, /SCRATCHCODE/);
});

test('all bundled examples parse through each editor path', () => {
  const dir = path.resolve(__dirname, '../../resources/scripts');
  const files = fs.readdirSync(dir).filter(name => name.endsWith('.lua'));
  assert.ok(files.includes('model_hat.lua'));
  for (const name of files) {
    const source = fs.readFileSync(path.join(dir, name), 'utf8');
    const block = blocks(source, name);
    const lua = roundTrip(source);
    for (const code of [block, lua, roundTrip(block), blocks(lua, name)]) {
      assert.doesNotThrow(() => T.parseLua(code), name);
    }
  }
});

test('page reads preserve continuations and recipe details are optional records', () => {
  const code = roundTrip([
    'local book = Services.CraftingService',
    'local rows, cursor = book.GetRecipeBook(0, 16)',
    'local chunks, nextOffset = Services.WorldService.GetLoadedChunks(0, 64)',
    'local data = book.GetRecipeDetails(1)',
    'if not data then return end',
  ].join('\n'));
  assert.match(code, /rows, cursor = book.GetRecipeBook\(0, 16\)/);
  assert.match(code, /chunks, nextOffset = Services.WorldService.GetLoadedChunks\(0, 64\)/);
  assert.match(code, /if not data then/);
  assert.doesNotMatch(code, /#data/);
});

test('an optional height list is safe before joining a world', () => {
  // Lua treats an empty result as present. A condition written in mPy
  // directly should still treat the empty list as false.
  const code = roundTrip('local area = Services.WorldService.GetHeights(0, 0, 2, 2)\nif not area then return end');
  assert.match(code, /if not area then/);
  const native = T.pyToLua('area = Services.WorldService.GetHeights(0, 0, 2, 2)\nif not area:\n    return');
  assert.match(native, /#\(area or \{\}\) == 0/);
  assert.equal(code.match(/GetHeights/g).length, 1);
});

test('property keys, category buckets and list fields survive Lua and block conversion', () => {
  const py = T.luaToPy([
    'local col = { items = {} }',
    'col.items[#col.items + 1] = "one"',
    'local buckets = {}',
    'for _, name in ipairs(categories) do buckets[name] = {} end',
    'table.insert(buckets[category], col)',
    'for k, v in pairs(props or {}) do col[k] = v end',
  ].join('\n'));
  assert.match(py, /"items": \[\]/);
  assert.match(py, /col\.items\.append\("one"\)/);
  assert.match(py, /buckets\[name\] = \[\]/);
  assert.match(py, /in \(props or \{\}\)\.items\(\)/);
  assert.match(py, /col\[k\] = v/);
  const fromBlocks = blocks('local labels = {"one", "two"}\nlocal layer = 1\nprint(labels[layer])');
  assert.match(T.luaToPy(fromBlocks), /labels\[layer - 1\]/);
});

test('protected imports stay dot calls and service results stay separate', () => {
  const back = roundTrip([
    'local ok, ESP = pcall(require, "esplib")',
    'local beacons = ESP.Blocks({ Blocks = {"beacon"} })',
    'local p, cursor = Services.EntityService.GetAttributeIndex(0, 4)',
    'local hit, point = Services.WorldService.Trace(start, finish)',
  ].join('\n'));
  assert.match(back, /ESP\.Blocks\(/);
  assert.doesNotMatch(back, /unpack\(/);
});

test('nested unary minus does not start a Lua comment', () => {
  const lua = T.pyToLua('print(--2)');
  assert.match(lua, /-\(-2\)/);
  T.parseLua(lua);
  T.parseLua(blocks(lua));
});

test('a numeric zero or empty string in a Lua choice survives mPy truth rules', () => {
  assert.match(T.luaToPy('print(true and 0 or 6)'), /0 if True else 6/);
  assert.match(T.luaToPy('print(true and "" or "fallback")'), /"" if True else "fallback"/);
  assert.match(T.luaToPy('print(true and false or 6)'), /False or 6/);
  assert.match(T.luaToPy('print(z and 0 or 6)'), /z is not None and z is not False/);
  assert.doesNotMatch(roundTrip('local offset = 0\noffset = nil\nprint(offset and "more" or "")'), /offset ~= 0/);
});
