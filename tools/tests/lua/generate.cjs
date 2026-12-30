'use strict';
// A reproducible grammar, including nested expressions and a mock service read in every program.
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
const seed = 0x1030abcd;
let state = seed;
function rnd(n) {
  state ^= state << 13;
  state ^= state >>> 17;
  state ^= state << 5;
  return (state >>> 0) % n;
}
const one = (...args) => args[rnd(args.length)];
function expr(d, py) {
  if (!d || !rnd(5)) return one('a', 'b', String(rnd(12)), '(-' + (rnd(8) + 1) + ')');
  const left = expr(d - 1, py);
  switch (rnd(7)) {
    case 0: return '(-' + left + ')';
    case 1: return '(' + left + ' % ' + (rnd(8) + 1) + ')';
    case 2: return '(' + left + (py ? ' ** 2)' : ' ^ 2)');
    default: return '(' + left + one(' + ', ' - ', ' * ') + expr(d - 1, py) + ')';
  }
}
function program(i, py) {
  const a = 'Services.PlayerService.GetHealth() - ' + rnd(27);
  const x = expr(3, py), y = expr(2, py);
  const cond = 'not (' + x + one(' < ', ' >= ', ' == ', ' <= ', py ? ' != ' : ' ~= ') + y + ')'
    + one(' and ', ' or ') + '(a > ' + rnd(14) + ')';
  const n = rnd(6) + 2, k = rnd(3);
  const word = one('"a=b"', '"left + right"', '"x\\ny"', '"#id"', '"x,y"', '"[1]"');
  const common = (py ? 'a = ' : 'local a = ') + a + '\n' + (py ? 'b = ' : 'local b = ') + (rnd(11)-5) + '\n';
  const body = [
    ['print(' + x + ' - ' + y + ')'],
    py ? ['if ' + cond + ':', '    print(' + x + ')', 'else:', '    print(' + y + ')']
      : ['if ' + cond + ' then print(' + x + ') else print(' + y + ') end'],
    py ? ['arr = [' + x + ', ' + y + ', b]', 'arr.append(a)', 'print(arr[' + k + '] + arr[-1])']
      : ['local arr = {' + x + ', ' + y + ', b}', 'arr[#arr + 1] = a', 'print(arr[' + (k+1) + '] + arr[#arr])'],
    py ? ['total = 0', 'for i in range(' + n + ', 0, -1):', '    total = total + i * ' + x, 'print(total)']
      : ['local total = 0', 'for i = ' + n + ', 1, -1 do total = total + i * ' + x + ' end', 'print(total)'],
    py ? ['def choose(x, y):', '    if x < y:', '        return x', '    return y', 'print(choose(' + x + ', ' + y + '))']
      : ['local function choose(x,y) if x < y then return x end return y end', 'print(choose(' + x + ', ' + y + '))'],
    py ? ['s = ' + word, 'print(s + str(a) + s)'] : ['local s = ' + word, 'print(s .. a .. s)'],
    py ? ['t = {"x": ' + x + ', "y": b}', 'print(t["x"] - t["y"])']
      : ['local t = {x=' + x + ', y=b}', 'print(t.x - t.y)'],
    py ? ['print(' + x + ' if ' + cond + ' else ' + y + ')']
      : ['local v = (' + cond + ') and ' + x + ' or ' + y, 'print(v)'],
    py ? ['a, b = b, a', 'print(a - b)'] : ['a, b = b, a',
      i % 5 === 0 ? 'local z = b - b; print(z and 0 or a)' : 'print(a - b)'],
    py ? ['print((a + b) ** 2 % ' + n + ')'] : ['print((a + b) ^ 2 % ' + n + ')'],
    py ? ['arr = [a, b, ' + x + ']', 'total = 0', 'for v in arr:', '    total = total + v', 'print(total)']
      : ['local arr = {a, b, ' + x + '}', 'local total = 0', 'for i,v in ipairs(arr) do total = total + v end', 'print(total)'],
    py ? ['print(a - (b - ' + x + '))'] : ['print(a - (b - ' + x + '))'],
  ];
  return common + body[i % body.length].join('\n') + '\n';
}
const lines = [];
function record(i, kind, value) {
  lines.push([i, kind, Buffer.from(value).toString('base64')].join('\t'));
}
function blocks(code) {
  try {
    return T.blocksFile(T.luaToBlocks(code).state, 'generated').split('\n--[==[SCRATCHCODE')[0];
  } catch (e) {
    throw Error(e.message + '\n' + code);
  }
}
for (let i=0; i<640; i++) {
  const py = i >= 512;
  // Read the actual value, independent of Lua and Python's different print formats.
  const src = program(i, py).replace(/\bprint\(/g, 'recordResult(');
  const lua = py ? T.pyToLua(src) : src;
  const block = blocks(lua);
  const mpy = T.luaToPy(lua);
  record(i, py ? 'original.mpy' : 'original', src);
  record(i, 'blocks', block);
  record(i, 'reverse', py ? lua : T.pyToLua(mpy));
  record(i, 'back.mpy', mpy);
  record(i, 'via-blocks.mpy', T.luaToPy(block));
  record(i, 'via-mpy-blocks', blocks(T.pyToLua(mpy)));
}
// Check observable closure results in Lua 5.1, including a second trip through the block editor.
const closures = [
  'local b=9 local buttons={} local function make(n) local b={n=n}\n'
    + '  b.click=function() return b.n end table.insert(buttons,b) end\n'
    + 'make(1) make(2) recordResult(buttons[1].click()*100 + buttons[2].click()*10 + b)',
  'local b=9 local handlers={} for _,b in ipairs({1,2}) do local v=b\n'
    + '  table.insert(handlers,function() return v end) end recordResult(handlers[1]()*100+handlers[2]()*10+b)',
  'local b=4 local player=9 local Services={Players={PlayerAdded={Connect=function(_,fn) fn(2) end}}}\n'
    + 'local read Services.Players.PlayerAdded:Connect(function(b) local v=b read=function() return v end end)\n'
    + 'recordResult(read()*100 + player*10 + b)',
  'local function first() return b end local b=9 recordResult((first() or 0)*10+b)',
  'local function button(b) local id = b return function() return id end end\n'
    + 'local x = button(1) local y = button(2) recordResult(x()*10 + y())',
  'local buttons = {} for i=1,2 do local id = i buttons[i]=function() return id end end\n'
    + 'recordResult(buttons[1]()*10 + buttons[2]())',
  'local b=4 local function button(b) local b=b+1 return function() return b end end\n'
    + 'local x=button(1) local y=button(2) recordResult(x()*100 + y()*10 + b)',
  'local b=3 local first=function() return b end local b=7 recordResult(first()*10+b)',
  'local b=9 local player=4 local Services={Players={PlayerAdded={Connect=function(_,fn) fn(2) end}}}\n'
    + 'Services.Players.PlayerAdded:Connect(function(b) recordResult(b*100 + player) end)',
  'local b=9 local function button(b) return function() b=b+1 return b end end\n'
    + 'local x=button(1) local y=button(2) recordResult(x()*1000 + y()*100 + x()*10 + b)',
  'local x=1 local read=function() return x end if x then local x=2 recordResult(read()*10+x) end',
  'local function step(n) local x=n if n>1 then step(n-1) end return x end recordResult(step(3))',
];
closures.forEach((source, i) => {
  const block = blocks(source);
  record('closure' + i, 'original', source);
  record('closure' + i, 'blocks', block);
  record('closure' + i, 'reopened', blocks(block));
});
fs.writeFileSync('lua-mod/build/tmp/lua-offline/generated.tsv', lines.join('\n'));
console.log('Generated 512 Lua and 128 mPy programs with seed 0x' + seed.toString(16));
