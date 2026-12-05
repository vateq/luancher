-- Luancher prelude. Runs once per script state before the user's code.
-- Receives the native function table N, the script source and its name.
-- Everything Java-facing stays in local upvalues, so scripts never see Java objects.
local N, SOURCE, NAME, IS_CONSOLE = ...

local KILL = "\1luancher:stop"   -- not \0: Java reads the error message as a C string and would see ""
local rawpcall, rawxpcall, rawerror, select, type, tostring, unpack = pcall, xpcall, error, select, type, tostring, unpack
local co_create, co_resume, co_status, co_yield, co_running = coroutine.create, coroutine.resume, coroutine.status, coroutine.yield, coroutine.running
local sethook = debug.sethook
local traceback = debug.traceback
local gcinfo, floor, concat, insert, remove = gcinfo, math.floor, table.concat, table.insert, table.remove
local rawcollect = collectgarbage
local MEMORY_LIMIT_KB = N.memoryLimitKb()

-- ---------------------------------------------------------------------------
-- Native calls return (ok, ...). On failure the message is raised at the caller's line.
local function call(fn, ...)
  local r = { fn(...) }
  if not r[1] then rawerror(r[2], 3) end
  return unpack(r, 2, table.maxn(r))
end
local native = {}
for k, fn in pairs(N) do
  native[k] = function(...) return call(fn, ...) end
end

-- ---------------------------------------------------------------------------
-- Time/memory budget. Hooks are per coroutine in this Lua build, so every coroutine installs it.
local over = N.over
-- Debugger: breakpoints come from the launcher. With none for this script the hook only counts instructions;
-- with some it also watches lines of this script's own code. On a breakpoint the game waits for the launcher.
local getinfo, getlocal, getupvalue = debug.getinfo, debug.getlocal, debug.getupvalue
local CHUNK = "=" .. tostring(NAME)
local bpLines, bpVersion, stepping = nil, -1, false
local hook
local function lineSet(list)
  if not list then return nil end
  local set = {}
  for _, n in ipairs(list) do set[n] = true end
  return set
end
local function dbgValue(v)
  local t = type(v)
  if t == "string" then return t, (#v > 200 and (v:sub(1, 200) .. "…") or v) end
  if t ~= "table" then return t, tostring(v) end
  local ok, s = rawpcall(tostring, v)
  if ok and type(s) == "string" and not s:find("^table: ") then return t, s end
  local parts, n = {}, 0
  for k, x in pairs(v) do
    n = n + 1
    if n > 12 then parts[#parts + 1] = "…" break end
    local okx, xs = rawpcall(tostring, x)
    parts[#parts + 1] = (type(k) == "number" and "" or (tostring(k) .. " = ")) .. (type(x) == "table" and "{…}" or (okx and xs or "?"))
  end
  return t, "{" .. concat(parts, ", ") .. "}"
end
local function dbgPause(line)
  local rec = {}
  local function add(scope, name, v)
    if name:sub(1, 1) == "(" then return end
    local t, s = dbgValue(v)
    rec[#rec + 1] = scope .. "\31" .. name .. "\31" .. t .. "\31" .. s
  end
  local i = 1
  while true do
    local name, v = getlocal(3, i)
    if not name then break end
    add("local", name, v)
    i = i + 1
  end
  local info = getinfo(3, "f")
  if info and info.func then
    i = 1
    while true do
      local name, v = getupvalue(info.func, i)
      if not name then break end
      add("upvalue", name, v)
      i = i + 1
    end
  end
  local stack = {}
  for level = 3, 30 do
    local fi = getinfo(level, "Sln")
    if not fi then break end
    if fi.source == CHUNK then stack[#stack + 1] = (fi.name or (fi.what == "main" and "main chunk" or "function")) .. ":" .. tostring(fi.currentline) end
  end
  local cmd = native.debugPause(line, concat(rec, "\30"), concat(stack, "\30"))
  if cmd == "stop" then rawerror(KILL, 0) end
  stepping = cmd == "step"
end
-- which coroutines have the line hook on (hooks are per coroutine)
local lineMask = setmetatable({}, { __mode = "k" })
local function setMask()
  local want = (bpLines or stepping) and true or false
  lineMask[co_running() or "main"] = want
  if want then sethook(hook, "l", 2000) else sethook(hook, "", 2000) end
end
hook = function(ev, line)
  if ev == "line" then
    if (stepping or (bpLines and bpLines[line])) then
      local fi = getinfo(2, "S")
      if fi and fi.source == CHUNK then
        dbgPause(line)
        if not stepping and not bpLines then setMask() end
      end
    end
    return
  end
  if over() then rawerror(KILL, 0) end
  if gcinfo() > MEMORY_LIMIT_KB then
    rawcollect("collect")                              -- garbage first: only live memory counts
    if gcinfo() > MEMORY_LIMIT_KB then rawerror(KILL, 0) end
  end
  if not IS_CONSOLE then
    local v = native.debugVersion()
    if v ~= bpVersion then
      bpVersion = v
      bpLines = lineSet(native.debugLines())
    end
    if lineMask[co_running() or "main"] ~= ((bpLines or stepping) and true or false) then setMask() end
  end
end
local function guard()
  if not IS_CONSOLE and bpVersion < 0 then bpVersion = native.debugVersion(); bpLines = lineSet(native.debugLines()) end
  setMask()
end
guard()

local function killed(err)
  return err == KILL or over()
end

-- ---------------------------------------------------------------------------
-- Sandbox: remove everything that reaches outside the script.
java = nil
luajava = nil
dofile, loadfile, load, module, require, package, io = nil, nil, nil, nil, nil, nil, nil
debug = nil
local os_clock, os_time, os_date = os.clock, os.time, os.date
os = { clock = os_clock, time = os_time, date = function(fmt, t)
  if type(fmt) == "string" and fmt:sub(1, 1) == "!" then fmt = fmt:sub(2) end
  return os_date(fmt, t)
end }

-- require("name"): loads scripts/name.lua, scripts/lib/name.lua or scripts/imports/name.lua once per script
-- and returns what the module returns. Modules run in the same script, so they share Services and globals.
local loadedModules = {}
local loadingModules = {}
function require(name)
  if type(name) ~= "string" then rawerror("require: expected a module name", 2) end
  local v = loadedModules[name]
  if v ~= nil then return v end
  if loadingModules[name] then rawerror("require: '" .. name .. "' requires itself (circular require)", 2) end
  local src, path = native.readModule(name)
  if not src then rawerror("require: module '" .. name .. "' not found (looked in scripts/, scripts/lib/ and scripts/imports/)", 2) end
  local f, err = loadstring(src, "@" .. path)
  if not f then rawerror(err, 2) end
  loadingModules[name] = true
  local ok, r = pcall(f, name)
  loadingModules[name] = nil
  if not ok then rawerror(r, 0) end
  if r == nil then r = true end
  loadedModules[name] = r
  return r
end

local rawloadstring = loadstring
function loadstring(src, chunkname)
  if type(src) ~= "string" then rawerror("loadstring: expected a string", 2) end
  if src:byte(1) == 27 then return nil, "Lua bytecode is blocked" end
  return rawloadstring(src, chunkname)
end

local rawrep = string.rep
string.rep = function(s, n, ...)
  if type(s) == "string" and type(n) == "number" and #s * n > 8 * 1024 * 1024 then
    rawerror("string.rep: the result would be too big", 2)
  end
  return rawrep(s, n, ...)
end

-- Extra string / table / math helpers (the standard Lua 5.1 libraries stay as they are).

-- table.find(t, value, init?): index of value in the list part, or nil.
function table.find(t, value, init)
  for i = init or 1, #t do if t[i] == value then return i end end
  return nil
end
-- table.clear(t): removes every key.
function table.clear(t) for k in pairs(t) do t[k] = nil end end
-- table.clone(t): a shallow copy (same metatable).
function table.clone(t)
  local c = {}
  for k, v in pairs(t) do c[k] = v end
  return setmetatable(c, getmetatable(t))
end
-- table.deepclone(t): a copy with nested tables copied too.
function table.deepclone(t, seen)
  if type(t) ~= "table" then return t end
  seen = seen or {}
  if seen[t] then return seen[t] end
  local c = {}
  seen[t] = c
  for k, v in pairs(t) do c[table.deepclone(k, seen)] = table.deepclone(v, seen) end
  return setmetatable(c, getmetatable(t))
end
-- table.create(n, value?): a list of n copies of value.
function table.create(n, value)
  local t = {}
  for i = 1, n do t[i] = value end
  return t
end
function table.pack(...) return { n = select("#", ...), ... } end
table.unpack = unpack
-- table.keys(t), table.values(t), table.count(t) (all keys, not just the list part).
function table.keys(t) local o = {} for k in pairs(t) do o[#o + 1] = k end return o end
function table.values(t) local o = {} for _, v in pairs(t) do o[#o + 1] = v end return o end
function table.count(t) local n = 0 for _ in pairs(t) do n = n + 1 end return n end
-- table.map(t, fn), table.filter(t, fn): new lists; fn(value, index).
function table.map(t, fn) local o = {} for i = 1, #t do o[i] = fn(t[i], i) end return o end
function table.filter(t, fn) local o = {} for i = 1, #t do if fn(t[i], i) then o[#o + 1] = t[i] end end return o end
-- table.reverse(t): a new list in reverse order.
function table.reverse(t) local o, n = {}, #t for i = 1, n do o[i] = t[n - i + 1] end return o end

-- string.split(s, sep?): parts between sep (plain text, "," by default). "a,,b" gives {"a", "", "b"}.
function string.split(s, sep)
  sep = sep or ","
  local out = {}
  if sep == "" then
    for i = 1, #s do out[i] = s:sub(i, i) end
    return out
  end
  local start = 1
  while true do
    local a, b = s:find(sep, start, true)
    if not a then out[#out + 1] = s:sub(start); return out end
    out[#out + 1] = s:sub(start, a - 1)
    start = b + 1
  end
end
function string.trim(s) return (s:gsub("^%s+", ""):gsub("%s+$", "")) end
function string.startswith(s, prefix) return s:sub(1, #prefix) == prefix end
function string.endswith(s, suffix) return suffix == "" or s:sub(-#suffix) == suffix end
-- string.contains(s, text): plain find, no patterns.
function string.contains(s, text) return s:find(text, 1, true) ~= nil end

-- math.clamp(x, min, max), math.round(x) (halves away from zero), math.sign(x) (-1, 0 or 1), math.lerp(a, b, t).
function math.clamp(x, lo, hi)
  if lo > hi then rawerror("math.clamp: max must be >= min", 2) end
  return x < lo and lo or (x > hi and hi or x)
end
function math.round(x) return x >= 0 and math.floor(x + 0.5) or -math.floor(-x + 0.5) end
function math.sign(x) return x > 0 and 1 or (x < 0 and -1 or 0) end
function math.lerp(a, b, t) return a + (b - a) * t end

-- string.removeformat(s) (also string.removetextnbt): plain text without Minecraft formatting: §/& color codes
-- (§6, §l, §x§f§f§0§0§0§0 hex) and JSON text ({"text":"0.79","color":"gold"} becomes 0.79).
local function jsonText(s)
  local out = {}
  for v in s:gmatch('"text"%s*:%s*"([^"]*)"') do out[#out + 1] = v end
  if #out == 0 then return nil end
  return table.concat(out)
end
function string.removeformat(s)
  s = tostring(s)
  local first = s:match("^%s*([%[{])")
  if first then s = jsonText(s) or s end
  s = s:gsub("\194\167x(\194\167%x)(\194\167%x)(\194\167%x)(\194\167%x)(\194\167%x)(\194\167%x)", "")  -- §x hex colors
  s = s:gsub("\194\167[%w]", "")                                                                     -- §6, §l, §r ...
  s = s:gsub("&[0-9a-fk-orA-FK-OR]", "")                                                             -- &6 style codes
  return s
end
string.removetextnbt = string.removeformat
-- string.getnumber(s, index?): the first (or index-th) number in a text, as a number. Formatting is removed first.
-- "§6Money: §e$1,234.50" -> 1234.5, "Coins: 2.5k" -> 2500 (k, M, B, T), "-0.79" -> -0.79. nil when there is none.
local SUFFIX = { k = 1e3, K = 1e3, m = 1e6, M = 1e6, b = 1e9, B = 1e9, t = 1e12, T = 1e12 }
function string.getnumber(s, index)
  s = string.removeformat(s)
  local i = 0
  -- tonumber of the digits; a one-letter suffix right after them multiplies (2.5k), "5min" does not.
  for sign, num, suf in s:gmatch("(%-?)(%d[%d,]*%.?%d*)(%a*)") do
    i = i + 1
    if i == (index or 1) then
      local n = tonumber((num:gsub(",", "")))
      if not n then return nil end
      if sign == "-" then n = -n end
      if SUFFIX[suf] then n = n * SUFFIX[suf] end
      return n
    end
  end
  return nil
end
-- string.getnumbers(s): every number in the text, in order.
function string.getnumbers(s)
  local out, i = {}, 1
  while true do local n = string.getnumber(s, i) if n == nil then return out end out[i] = n i = i + 1 end
end

-- pcall/xpcall cannot swallow the stop signal, and they are yield-safe: wait() inside pcall works.
-- The protected function runs in its own coroutine; its yields are passed up to the scheduler.
-- The coroutines are reused: every coroutine that calls into Java stays referenced by the Java bridge, so a new one
-- for every pcall would leak memory (about 1.4 KB each) in scripts that pcall many times per second.
local DONE = {}                -- marks "f returned" (a yield of f is passed on to the scheduler instead)
local pool = {}
local function poolBody(f, ...)
  local args = { f, ... }
  while true do
    local fn = args[1]
    args = { co_yield(DONE, fn(unpack(args, 2, table.maxn(args)))) }
  end
end
local function protected(f, ...)
  local co = remove(pool) or co_create(function(...) guard(); return poolBody(...) end)
  local r = { co_resume(co, f, ...) }
  while r[1] and r[2] ~= DONE and co_status(co) == "suspended" do
    local back = { co_yield(unpack(r, 2, table.maxn(r))) }
    r = { co_resume(co, unpack(back, 1, table.maxn(back))) }
  end
  if r[1] and r[2] == DONE then
    if #pool < 16 then pool[#pool + 1] = co end
    return { true, unpack(r, 3, table.maxn(r)) }, co
  end
  return r, co
end
function pcall(f, ...)
  local r
  if type(f) == "function" and co_running() then
    r = protected(f, ...)
  else
    r = { rawpcall(f, ...) }
  end
  if not r[1] and killed(r[2]) then rawerror(KILL, 0) end
  return unpack(r, 1, table.maxn(r))
end
function xpcall(f, handler)
  if type(f) == "function" and co_running() then
    local r, co = protected(f)
    if r[1] then return unpack(r, 1, table.maxn(r)) end
    if killed(r[2]) then rawerror(KILL, 0) end
    return false, handler(r[2])
  end
  local r = { rawxpcall(f, function(e) if killed(e) then return KILL end return handler(e) end) }
  if not r[1] and killed(r[2]) then rawerror(KILL, 0) end
  return unpack(r, 1, table.maxn(r))
end

coroutine.create = function(f)
  if type(f) ~= "function" then rawerror("coroutine.create: expected a function", 2) end
  return co_create(function(...) guard(); return f(...) end)
end
coroutine.resume = function(co, ...)
  local r = { co_resume(co, ...) }
  if not r[1] and killed(r[2]) then rawerror(KILL, 0) end
  return unpack(r, 1, table.maxn(r))
end
coroutine.wrap = function(f)
  local co = coroutine.create(f)
  return function(...)
    local r = { coroutine.resume(co, ...) }
    if not r[1] then rawerror(r[2], 2) end
    return unpack(r, 2, table.maxn(r))
  end
end

-- ---------------------------------------------------------------------------
-- Printing
local function inspect(v, depth, seen)
  local t = type(v)
  if t == "string" then return depth > 0 and string.format("%q", v) or v end
  if t ~= "table" then return tostring(v) end
  local mt = getmetatable(v)
  if type(mt) == "table" and rawget(mt, "__tostring") then return tostring(v) end  -- Enum items, events, Vector3, blocks...
  seen = seen or {}
  if seen[v] then return "{…}" end
  if depth > 2 then return "{…}" end
  seen[v] = true
  local parts, n = {}, 0
  for k, val in pairs(v) do
    n = n + 1
    if n > 20 then parts[#parts + 1] = "…"; break end
    local key = (type(k) == "string" and k:match("^[%a_][%w_]*$")) and k or ("[" .. inspect(k, depth + 1, seen) .. "]")
    parts[#parts + 1] = key .. " = " .. inspect(val, depth + 1, seen)
  end
  return "{" .. concat(parts, ", ") .. "}"
end

local function joinArgs(...)
  local out = {}
  for i = 1, select("#", ...) do out[i] = inspect((select(i, ...)), 0) end
  return concat(out, "  ")
end

-- Coroutines running a Luancher.OnConsoleLog handler: what they print is not sent to OnConsoleLog again.
local quietLog = setmetatable({}, { __mode = "k" })
local function logLine(level, ...) native.log(level, joinArgs(...), quietLog[coroutine.running()] or nil) end
function print(...) logLine("INFO", ...) end
-- warn(...): a yellow console line (the script keeps running). error(...) stops the script with an error.
function warn(...) logLine("WARN", ...) end
log = {
  info = function(...) logLine("INFO", ...) end,
  warn = function(...) logLine("WARN", ...) end,
  error = function(...) logLine("ERROR", ...) end,
}
inspect_value = function(v) return inspect(v, 0) end

-- ---------------------------------------------------------------------------
-- Scheduler: tasks are coroutines that sleep for a number of ticks.
local tasks = {}
local nowTick = 0

local function report(err)
  if killed(err) then rawerror(KILL, 0) end
  native.log("ERROR", tostring(err))
end

local function step(task, ...)
  local ok, res = co_resume(task.co, ...)
  if not ok then
    report(traceback(task.co, tostring(res)):gsub("\n%s*%[C%]: in function 'step'.*$", ""))
    return false
  end
  if co_status(task.co) == "dead" then return false end
  task.wake = nowTick + (type(res) == "number" and res or 1)
  return true
end

function spawn(fn, ...)
  if type(fn) ~= "function" then rawerror("spawn: expected a function", 2) end
  local task = { co = coroutine.create(fn) }
  if step(task, ...) then tasks[#tasks + 1] = task end
end

function waitTicks(n)
  n = floor(tonumber(n) or 1)
  if n < 1 then n = 1 end
  if not co_running() then rawerror("wait() only works in the main script code, in spawn() or in event handlers", 2) end
  return co_yield(n)
end
function wait(seconds) return waitTicks((tonumber(seconds) or 0.05) * 20) end
function ticks() return nowTick end

-- ---------------------------------------------------------------------------
-- Events
local handlers = {}
local started = false
local live = { n = 0 }  -- live Signal connections (services.lua counts them)
local syncHandlers = {} -- handlers Java calls and waits for (hooks): kind -> function(...) return answer end
local function connect(event, fn)
  if type(event) ~= "string" then rawerror("on: the event name must be a string", 2) end
  if type(fn) ~= "function" then rawerror("on: expected a function", 2) end
  local list = handlers[event]
  if not list then list = {}; handlers[event] = list end
  local entry = { fn = fn, user = started }
  list[#list + 1] = entry
  local function off() entry.dead = true end
  return { disconnect = off, Disconnect = off, Connected = function() return not entry.dead end }
end
on = connect
once = function(event, fn)
  local c
  c = connect(event, function(...) c.disconnect(); return fn(...) end)
  return c
end

local function fire(event, ...)
  local list = handlers[event]
  if not list then return end
  local i = 1
  while i <= #list do
    local h = list[i]
    if h.dead then remove(list, i) else
      spawn(h.fn, ...)
      i = i + 1
    end
  end
end

-- ---------------------------------------------------------------------------
-- The script itself. There is no stop: code is executed, and ends when it has nothing left to do
-- (no waiting tasks, no connections, no UI). The Clear button ends all running code.
script = { name = NAME }

-- ---------------------------------------------------------------------------
-- Luancher API: Enum, Services.*, the game tree, InstanceService (UI)
do
  local INTERNAL = { native = native, connect = connect, spawn = spawn, rawerror = rawerror, inspect = inspect,
    joinArgs = joinArgs, NAME = NAME, live = live, sync = syncHandlers, quietLog = quietLog }
  for _, m in ipairs({ "enums", "services", "ui" }) do
    local fn, err = rawloadstring(native.resource(m), "=" .. m .. ".lua")
    if not fn then rawerror(err, 0) end
    fn(INTERNAL)
  end
end

-- ---------------------------------------------------------------------------
-- Dispatcher called from Java for every event (including the first tick).
local mainFn

-- True while the execution still has work: waiting tasks or live connections made by the code.
local function busy()
  if #tasks > 0 or live.n > 0 then return true end
  for event, list in pairs(handlers) do
    for _, h in ipairs(list) do
      if not h.dead and h.user then return true end
    end
  end
  return false
end

local function dispatch(event, a, b, c, d, ...)
  if event == "tick" then
    nowTick = nowTick + 1
    if not started then
      started = true
      if mainFn then spawn(mainFn) end
    end
    local i = 1
    while i <= #tasks do
      local task = tasks[i]
      if task.wake <= nowTick then
        if step(task) then i = i + 1 else remove(tasks, i) end
      else
        i = i + 1
      end
    end
    fire("tick", nowTick)
  elseif event == "busy" then
    return busy()
  elseif event == "sync" then
    local h = syncHandlers[a]
    if h then return h(b, c, d, ...) end
  elseif event == "eval" then
    local f, err = rawloadstring("return " .. a, "=console")
    if not f then f, err = rawloadstring(a, "=console") end
    if not f then native.log("ERROR", err); return end
    spawn(function()
      local r = { f() }
      if table.maxn(r) > 0 then
        local out = {}
        for i = 1, table.maxn(r) do out[i] = inspect(r[i], 1) end
        native.log("INFO", "= " .. concat(out, ", "))
      end
    end)
  else
    fire(event, a, b, c, d)
  end
end

-- PyCode: a .py script arrives already translated to Lua; its first line takes the runtime helpers from here
if not IS_CONSOLE and (NAME:lower():sub(-3) == ".py" or NAME:lower():sub(-4) == ".mpy") then
  local fn, err = rawloadstring(native.resource("pyrt"), "=pyrt.lua")
  if not fn then rawerror(err, 0) end
  local rt = fn()
  __pyruntime = function() return rt end
end

if not IS_CONSOLE then
  local fn, err = rawloadstring(SOURCE, "=" .. NAME)
  if not fn then rawerror(err, 0) end
  mainFn = fn
end

return dispatch
