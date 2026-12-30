-- PyCode runtime: the helpers that Python scripts (.py), translated to Lua by PyTranspiler, call as __py.*.
-- Lists and tuples are Lua arrays with the List metatable, dicts are Lua tables with the Dict metatable,
-- so both can be passed to any Luancher service as they are. Python indexes from 0; Lua arrays from 1.

local getinfo = ...
local py = {}
local unpack, select, type, tostring, tonumber, pairs, ipairs, next = unpack, select, type, tostring, tonumber, pairs, ipairs, next
local rawget, rawset, getmetatable, setmetatable, error, floor = rawget, rawset, getmetatable, setmetatable, error, math.floor
local sfmt, srep, ssub, sfind, sgsub, slower, supper, sbyte, schar = string.format, string.rep, string.sub, string.find, string.gsub,
  string.lower, string.upper, string.byte, string.char
local tinsert, tremove, tconcat, tsort = table.insert, table.remove, table.concat, table.sort
local luaprint = print

local List = { __pytype = "list" }
local Dict = { __pytype = "dict" }
local Kw = { __pytype = "kwargs" }
py.ListMT, py.DictMT = List, Dict

function py.list(t) return setmetatable(t or {}, List) end
function py.dict(t) return setmetatable(t or {}, Dict) end
function py.kw(t) return setmetatable(t, Kw) end
function py.dict_lit(t) return setmetatable(t, Dict) end

local function isList(t) return getmetatable(t) == List end
local function isDict(t) return getmetatable(t) == Dict end

-- a list: a PyCode list, a plain Lua array, or a list a service returned (those have a metatable with only __call)
local function isArray(t)
  if type(t) ~= "table" then return false end
  local mt = getmetatable(t)
  if mt == List then return true end
  if mt == Dict or mt == Kw then return false end
  if mt ~= nil and (type(mt) ~= "table" or rawget(mt, "__index") ~= nil or rawget(mt, "__pyclass")) then return false end
  return t[1] ~= nil or next(t) == nil
end

-- keyword arguments arrive as the last argument (a Kw table); returns it and the count without it
local function kwargs(n, ...)
  if n > 0 then
    local last = select(n, ...)
    if getmetatable(last) == Kw then return last, n - 1 end
  end
  return nil, n
end

-- ------------------------------------------------------------------ classes and exceptions

local function classOf(o)
  local mt = getmetatable(o)
  if type(mt) == "table" and rawget(mt, "__pyclass") then return mt end
  return nil
end

local METAMETHODS = {
  __add = "__add__", __sub = "__sub__", __mul = "__mul__", __div = "__truediv__", __mod = "__mod__", __pow = "__pow__",
  __unm = "__neg__", __lt = "__lt__", __le = "__le__",
}

function py.class(name, base)
  local cls = { __pyclass = true, __name__ = name, __base = base }
  cls.__index = cls
  for mm, pm in pairs(METAMETHODS) do
    cls[mm] = function(a, b)
      local o = classOf(a) and a or b
      local f = o[pm]
      if not f then error("unsupported operand for " .. pm:sub(3, -3) .. ": '" .. name .. "'", 2) end
      if o == a then return f(a, b) end
      local r = o["__r" .. pm:sub(3)]
      if r then return r(b, a) end
      return f(a, b)
    end
  end
  cls.__eq = function(a, b)
    local f = a.__eq__
    if f then return py.truth(f(a, b)) end
    return rawequal(a, b)
  end
  cls.__tostring = function(o)
    local f = o.__str__ or o.__repr__
    if f then return f(o) end
    return "<" .. name .. " object>"
  end
  setmetatable(cls, {
    __index = base,
    __call = function(c, ...)
      local o = setmetatable({}, c)
      local init = c.__init__
      if init then init(o, ...) end
      return o
    end,
    __tostring = function() return "<class '" .. name .. "'>" end,
  })
  return cls
end

-- super(): calls go to the method of the base class, with the same self
local Super = {}
function py.super(cls, self)
  if not cls then error("super() only works inside a method of a class", 2) end
  return setmetatable({ cls = rawget(cls, "__base"), self = self }, Super)
end

local function isinstance(o, cls)
  if getmetatable(cls) == List then
    for _, c in ipairs(cls) do if isinstance(o, c) then return true end end
    return false
  end
  if cls == py.int then return type(o) == "number" and o == floor(o) end
  if cls == py.float then return type(o) == "number" end
  if cls == py.str then return type(o) == "string" end
  if cls == py.bool then return type(o) == "boolean" end
  if cls == py.list or cls == py.tuple then return isList(o) or (type(o) == "table" and getmetatable(o) == nil and o[1] ~= nil) end
  if cls == py.dict then return isDict(o) end
  local c = classOf(o)
  while c do
    if c == cls then return true end
    c = rawget(c, "__base")
  end
  return false
end
py.isinstance = isinstance

py.Exception = py.class("Exception", nil)
function py.Exception.__init__(self, msg, ...)
  self.args = py.list({ msg, ... })
  self.message = msg == nil and "" or py.str(msg)
end
function py.Exception.__str__(self) return self.message end
for _, n in ipairs({ "ValueError", "TypeError", "KeyError", "IndexError", "RuntimeError", "AttributeError", "ZeroDivisionError",
  "StopIteration", "NotImplementedError", "AssertionError" }) do
  py[n] = py.class(n, py.Exception)
end

-- raise X("msg") -> a Lua error "file.py:LINE: X: msg" (so it shows like any error), the object is kept for except
local lastRaised, lastObj, current
function py.raise(e)
  if type(e) == "table" and rawget(e, "__pyclass") then e = e() end
  local text
  if classOf(e) then
    local name = classOf(e).__name__
    text = (name == "Exception" and "" or name .. ": ") .. tostring(e)
  else
    text = py.str(e)
  end
  local info = getinfo(2, "Sl")
  local where = info and info.currentline and info.currentline > 0 and (info.short_src .. ":" .. info.currentline .. ": ") or ""
  lastRaised, lastObj = where .. text, e
  error(lastRaised, 0)
end

function py.reraise(err)
  error(err ~= nil and err or current, 0)
end

-- the value of "except ... as e": an exception object; str(e) is the message
function py.exception(err)
  current = err
  if err == lastRaised and lastObj ~= nil and classOf(lastObj) then return lastObj end
  local msg = type(err) == "string" and (err:gsub("^[^:\n]+:%d+: ", "")) or py.str(err)
  local e = py.Exception(msg)
  e.raw = err
  return e
end

-- return inside try: the pcall'ed function returns a marker with the values
local RET = {}
function py.ret(...) return { [RET] = true, n = select("#", ...), ... } end
function py.isret(v) return type(v) == "table" and v[RET] == true end
function py.retval(v) return unpack(v, 1, v.n) end

-- ------------------------------------------------------------------ text

local function repr(v, seen)
  if type(v) == "string" then
    if v:find("'", 1, true) and not v:find('"', 1, true) then return '"' .. v .. '"' end
    return "'" .. v:gsub("\\", "\\\\"):gsub("'", "\\'"):gsub("\n", "\\n") .. "'"
  end
  return py.str(v, seen)
end

local function numstr(n)
  if n ~= n then return "nan" end
  if n == math.huge then return "inf" end
  if n == -math.huge then return "-inf" end
  if n == floor(n) and n > -1e15 and n < 1e15 then return sfmt("%d", n) end
  local s = sfmt("%.15g", n)
  if tonumber(s) ~= n then s = sfmt("%.17g", n) end
  return s
end

function py.str(v, seen)
  local t = type(v)
  if t == "string" then return v end
  if t == "nil" then return "None" end
  if t == "boolean" then return v and "True" or "False" end
  if t == "number" then return numstr(v) end
  if t == "table" then
    local mt = getmetatable(v)
    if mt == List or mt == Dict or isArray(v) or (mt == nil and not rawget(v, "__pyclass")) then
      seen = seen or {}
      if seen[v] then return mt == Dict and "{...}" or "[...]" end
      seen[v] = true
      local parts = {}
      if mt == List or (isArray(v) and v[1] ~= nil) then
        for i = 1, #v do parts[i] = repr(v[i], seen) end
        seen[v] = nil
        return "[" .. tconcat(parts, ", ") .. "]"
      end
      for k, val in pairs(v) do parts[#parts + 1] = repr(k, seen) .. ": " .. repr(val, seen) end
      tsort(parts)
      seen[v] = nil
      return "{" .. tconcat(parts, ", ") .. "}"
    end
  end
  return tostring(v)
end

function py.repr(v) return repr(v) end

-- Python format specs: [[fill]align][sign][0][width][,][.precision][type], e.g. ".1f", ">5", "05d", ",", ".0%"
function py.format(v, spec)
  if spec == nil or spec == "" then return py.str(v) end
  local fill, align, rest = spec:match("^(.)([<>%^=])(.*)$")
  if not fill then
    align, rest = spec:match("^([<>%^=])(.*)$")
    fill = " "
    if not align then rest = spec end
  end
  local sign, zero, width, comma, prec, kind = rest:match("^([+%- ]?)(0?)(%d*)(,?)%.?(%d*)([a-zA-Z%%]?)$")
  if not sign then error("bad format spec '" .. spec .. "'", 2) end
  if zero == "0" and not align then fill, align = "0", "=" end
  local s
  if type(v) == "number" then
    local p = prec ~= "" and tonumber(prec) or nil
    if kind == "f" or kind == "F" then s = sfmt("%." .. (p or 6) .. "f", v)
    elseif kind == "e" or kind == "E" then s = sfmt("%." .. (p or 6) .. kind, v)
    elseif kind == "g" or kind == "G" then s = sfmt("%." .. (p or 6) .. kind, v)
    elseif kind == "%" then s = sfmt("%." .. (p or 6) .. "f", v * 100) .. "%"
    elseif kind == "d" then s = sfmt("%d", v < 0 and math.ceil(v) or floor(v))
    elseif kind == "x" or kind == "X" or kind == "o" then s = sfmt("%" .. kind, floor(v))
    elseif kind == "b" then
      local n, b = floor(math.abs(v)), {}
      repeat b[#b + 1] = n % 2; n = floor(n / 2) until n == 0
      s = (v < 0 and "-" or "") .. tconcat(b):reverse()
    elseif p then s = sfmt("%." .. p .. "f", v)
    else s = numstr(v) end
    if comma == "," then
      local int, frac = s:match("^(-?%d+)(.*)$")
      if int then
        local neg = int:sub(1, 1) == "-"
        if neg then int = int:sub(2) end
        int = int:reverse():gsub("(%d%d%d)", "%1,"):reverse():gsub("^,", "")
        s = (neg and "-" or "") .. int .. frac
      end
    end
    if sign == "+" and v >= 0 then s = "+" .. s elseif sign == " " and v >= 0 then s = " " .. s end
  else
    s = py.str(v)
    if prec ~= "" then s = s:sub(1, tonumber(prec)) end
  end
  local w = tonumber(width) or 0
  if #s < w then
    local pad = w - #s
    align = align or (type(v) == "number" and ">" or "<")
    if align == "<" then s = s .. srep(fill, pad)
    elseif align == ">" then s = srep(fill, pad) .. s
    elseif align == "^" then s = srep(fill, floor(pad / 2)) .. s .. srep(fill, pad - floor(pad / 2))
    else
      local sg = s:match("^[+%-]") or ""
      s = sg .. srep(fill, pad) .. s:sub(#sg + 1)
    end
  end
  return s
end

-- "x=%d, y=%.1f" % (x, y)
function py.fmt(s, args)
  local list = isList(args) and args or { args }
  local i = 0
  local out = sgsub(s, "%%([%-+ #0]*%d*%.?%d*)([diouxXeEfFgGcrs%%])", function(flags, k)
    if k == "%" then return "%" end
    i = i + 1
    local v = list[i]
    if k == "s" then return sfmt("%" .. flags .. "s", py.str(v)) end
    if k == "r" then return sfmt("%" .. flags .. "s", repr(v)) end
    if k == "i" or k == "u" then k = "d" end
    if k == "d" then v = (v < 0 and math.ceil(v) or floor(v)) end
    return sfmt("%" .. flags .. k, v)
  end)
  return out
end

-- ------------------------------------------------------------------ operators

function py.truth(v)
  if not v then return false end
  local t = type(v)
  if t == "number" then return v ~= 0 end
  if t == "string" then return v ~= "" end
  if t == "table" then
    local mt = getmetatable(v)
    if mt == List or mt == Dict or mt == nil or isArray(v) then return next(v) ~= nil end
    if classOf(v) then
      local b = v.__bool__
      if b then return b(v) and true or false end
      local l = v.__len__
      if l then return l(v) ~= 0 end
    end
  end
  return true
end

function py.ifelse(c, a, b) if c then return a() end return b() end

function py.add(a, b)
  local ta, tb = type(a), type(b)
  if ta == "number" and tb == "number" then return a + b end
  if ta == "string" and tb == "string" then return a .. b end
  if ta == "string" or tb == "string" then
    if classOf(a) or classOf(b) then return a + b end
    error('can only concatenate str (not "' .. py.typename(ta == "string" and b or a) .. '") to str; use str(x) or an f-string', 2)
  end
  if isArray(a) and isArray(b) and not classOf(a) then
    local r = {}
    for i = 1, #a do r[i] = a[i] end
    for i = 1, #b do r[#a + i] = b[i] end
    return py.list(r)
  end
  return a + b
end

function py.mul(a, b)
  local ta, tb = type(a), type(b)
  if ta == "number" and tb == "number" then return a * b end
  if ta == "string" and tb == "number" then return srep(a, b) end
  if tb == "string" and ta == "number" then return srep(b, a) end
  if ta == "table" and tb == "number" and isArray(a) then
    local r = {}
    for _ = 1, b do for i = 1, #a do r[#r + 1] = a[i] end end
    return py.list(r)
  end
  return a * b
end

function py.mod(a, b)
  if type(a) == "string" then return py.fmt(a, b) end
  return a % b
end

function py.floordiv(a, b) return floor(a / b) end

function py.eq(a, b)
  if a == b then return true end
  if type(a) == "table" and type(b) == "table" and isArray(a) and isArray(b) and not classOf(a) then
    if #a ~= #b then return false end
    for i = 1, #a do if not py.eq(a[i], b[i]) then return false end end
    return true
  end
  if isDict(a) and isDict(b) then
    for k, v in pairs(a) do if not py.eq(v, b[k]) then return false end end
    for k in pairs(b) do if a[k] == nil then return false end end
    return true
  end
  return false
end

function py.contains(c, x)
  local t = type(c)
  if t == "string" then return sfind(c, x, 1, true) ~= nil end
  if t ~= "table" then error("argument of type '" .. py.typename(c) .. "' is not iterable", 2) end
  local mt = getmetatable(c)
  if mt == Dict then return rawget(c, x) ~= nil end
  if classOf(c) and c.__contains__ then return py.truth(c:__contains__(x)) end
  for i = 1, #c do if py.eq(c[i], x) then return true end end
  if mt == List then return false end
  return c[x] ~= nil
end

-- ------------------------------------------------------------------ indexing (0-based for lists, tuples and strings)

local function index0(len, i, what)
  if type(i) ~= "number" then error(what .. " indices must be integers, not " .. py.typename(i), 3) end
  if i < 0 then i = len + i end
  return i + 1
end

function py.getitem(o, k)
  local t = type(o)
  if t == "string" then
    local i = index0(#o, k, "string")
    if i < 1 or i > #o then error("string index out of range", 2) end
    return ssub(o, i, i)
  end
  if t ~= "table" then error("'" .. py.typename(o) .. "' object is not subscriptable", 2) end
  local mt = getmetatable(o)
  if mt == Dict then
    local v = rawget(o, k)
    if v == nil then error("KeyError: " .. repr(k), 2) end
    return v
  end
  if classOf(o) and o.__getitem__ then return o:__getitem__(k) end
  if type(k) == "number" and isArray(o) then
    local i = index0(#o, k, "list")
    if i < 1 or i > #o then error("list index out of range (index " .. k .. ", length " .. #o .. ")", 2) end
    return o[i]
  end
  return o[k]
end

function py.setitem(o, k, v)
  local mt = getmetatable(o)
  if mt == Dict then rawset(o, k, v) return end
  if classOf(o) and o.__setitem__ then o:__setitem__(k, v) return end
  if type(k) == "number" and isArray(o) then
    local i = index0(#o, k, "list")
    if i < 1 or i > #o then error("list assignment index out of range", 2) end
    o[i] = v
    return
  end
  o[k] = v
end

function py.delitem(o, k)
  local mt = getmetatable(o)
  if type(k) == "number" and isArray(o) and o[1] ~= nil then
    tremove(o, index0(#o, k, "list"))
  else
    if mt == Dict and rawget(o, k) == nil then error("KeyError: " .. repr(k), 2) end
    o[k] = nil
  end
end

function py.slice(o, a, b, step)
  local len = type(o) == "string" and #o or #o
  step = step or 1
  if step == 0 then error("slice step cannot be zero", 2) end
  local function norm(i, def)
    if i == nil then return def end
    if i < 0 then i = i + len end
    if step > 0 then return math.max(0, math.min(i, len)) end
    return math.max(-1, math.min(i, len - 1))
  end
  local s = norm(a, step > 0 and 0 or len - 1)
  local e = norm(b, step > 0 and len or -1)
  if type(o) == "string" then
    if step == 1 then return ssub(o, s + 1, e) end
    local r = {}
    for i = s, (step > 0 and e - 1 or e + 1), step do r[#r + 1] = ssub(o, i + 1, i + 1) end
    return tconcat(r)
  end
  local r = {}
  for i = s, (step > 0 and e - 1 or e + 1), step do r[#r + 1] = o[i + 1] end
  return py.list(r)
end

-- ------------------------------------------------------------------ iteration

local function packIter(f, s, c)
  -- turns an iterator that returns several values into one that returns tuples
  return function()
    local r = { f(s, c) }
    c = r[1]
    if c == nil then return nil end
    if #r > 1 then return py.list(r) end
    return r[1]
  end
end

function py.iter(o)
  local t = type(o)
  if t == "function" then return o end
  if t == "string" then
    local i = 0
    return function() i = i + 1 if i <= #o then return ssub(o, i, i) end end
  end
  if t == "table" then
    local mt = getmetatable(o)
    if classOf(o) and o.__iter__ then return py.iter(o:__iter__()) end
    if mt == Dict or (mt == nil and not isArray(o)) or (mt ~= nil and mt ~= List and not isArray(o) and not classOf(o)) then
      local k
      return function() k = next(o, k) return k end
    end
    local i = 0
    return function() i = i + 1 return o[i] end
  end
  if t == "number" then error("'int' object is not iterable (use range(" .. o .. "))", 2) end
  error("'" .. py.typename(o) .. "' object is not iterable", 2)
end

function py.next(it, default)
  local v = it()
  if v == nil then
    if default ~= nil then return default end
    py.raise(py.StopIteration())
  end
  return v
end

function py.items(d)
  if classOf(d) and d.items then return py.iter(d:items()) end
  local k
  return function()
    local v
    k, v = next(d, k)
    return k, v
  end
end

function py.enumerate(o, start)
  local it, i = py.iter(o), (start or 0) - 1
  return function()
    local v = it()
    if v == nil then return nil end
    i = i + 1
    return i, v
  end
end

function py.zip(...)
  local its, n = {}, select("#", ...)
  for i = 1, n do its[i] = py.iter((select(i, ...))) end
  return function()
    local r = {}
    for i = 1, n do
      r[i] = its[i]()
      if r[i] == nil then return nil end
    end
    return unpack(r, 1, n)
  end
end

function py.range_iter(a, b, step)
  if b == nil then a, b = 0, a end
  step = step or 1
  if step == 0 then error("range() step cannot be zero", 2) end
  if type(step) ~= "number" or step % 1 ~= 0 then error("range() step must be an integer", 2) end
  local i = a - step
  return function()
    i = i + step
    if (step > 0 and i < b) or (step < 0 and i > b) then return i end
  end
end

function py.tolist(o)
  if isArray(o) then return o end
  local r = {}
  local it = py.iter(o)
  if type(o) == "function" then it = packIter(o) end
  for v in it do r[#r + 1] = v end
  return r
end

-- Multiple Lua results already match the assignment targets. Keep nil continuations and trailing values.
function py.unpack(o, ...)
  if select("#", ...) > 0 then return o, ... end
  local t = py.tolist(o)
  return unpack(t, 1, #t)
end

-- ------------------------------------------------------------------ builtins

function py.typename(v)
  local t = type(v)
  if t == "nil" then return "NoneType" end
  if t == "number" then return v == floor(v) and "int" or "float" end
  if t == "string" then return "str" end
  if t == "boolean" then return "bool" end
  if t == "table" then
    local mt = getmetatable(v)
    if mt == List then return "list" end
    if mt == Dict then return "dict" end
    local c = classOf(v)
    if c then return c.__name__ end
    if rawget(v, "__pyclass") then return "type" end
    return "table"
  end
  return t
end

function py.print(...)
  local n = select("#", ...)
  local kw
  kw, n = kwargs(n, ...)
  local parts = {}
  for i = 1, n do parts[i] = py.str((select(i, ...))) end
  luaprint(tconcat(parts, kw and kw.sep or " "))
end

function py.len(o)
  local t = type(o)
  if t == "string" then return #o end
  if t == "table" then
    if classOf(o) and o.__len__ then return o:__len__() end
    local mt = getmetatable(o)
    if isArray(o) then return #o end
    local c = 0
    for _ in pairs(o) do c = c + 1 end
    return c
  end
  error("object of type '" .. py.typename(o) .. "' has no len()", 2)
end

function py.int(v, base)
  if v == nil then return 0 end
  if type(v) == "string" then
    local n = tonumber((v:gsub("^%s+", ""):gsub("%s+$", ""):gsub("_", "")), base or 10)
    if not n or (not base and n ~= floor(n)) then error("invalid literal for int(): " .. repr(v), 2) end
    return n
  end
  if type(v) == "boolean" then return v and 1 or 0 end
  if type(v) ~= "number" then error("int() can't convert " .. py.typename(v), 2) end
  return v < 0 and math.ceil(v) or floor(v)
end

function py.float(v)
  if v == nil then return 0 end
  if type(v) == "string" then
    local s = slower(v:gsub("^%s+", ""):gsub("%s+$", ""))
    if s == "inf" or s == "+inf" then return math.huge end
    if s == "-inf" then return -math.huge end
    local n = tonumber(s)
    if not n then error("could not convert string to float: " .. repr(v), 2) end
    return n
  end
  if type(v) == "boolean" then return v and 1 or 0 end
  return v
end

function py.bool(v) return py.truth(v) end

function py.list(t)
  if t == nil then return setmetatable({}, List) end
  local mt = getmetatable(t)
  if mt == nil and type(t) == "table" and isArray(t) then return setmetatable(t, List) end   -- a literal or an array from Lua
  local r = {}
  if type(t) == "function" then for v in packIter(t) do r[#r + 1] = v end
  else for v in py.iter(t) do r[#r + 1] = v end end
  return setmetatable(r, List)
end
-- list(x) of an existing list must copy it; literals call py.list with a fresh table, so both work
local rawlist = py.list
py.list = function(t)
  if getmetatable(t) == List then
    local r = {}
    for i = 1, #t do r[i] = t[i] end
    return setmetatable(r, List)
  end
  return rawlist(t)
end
py.tuple = py.list

function py.dict(t)
  if t == nil then return setmetatable({}, Dict) end
  local mt = getmetatable(t)
  local r = {}
  if mt == Kw or mt == Dict or (mt == nil and not isArray(t)) then
    for k, v in pairs(t) do r[k] = v end
    return setmetatable(r, Dict)
  end
  for pair in py.iter(t) do r[pair[1]] = pair[2] end   -- dict([(k, v), ...])
  return setmetatable(r, Dict)
end

-- set(): a list without repeats (PyCode has no real set type)
function py.set(t)
  local r, seen = {}, {}
  if t ~= nil then
    for v in py.iter(t) do
      if not seen[v] then seen[v] = true r[#r + 1] = v end
    end
  end
  return setmetatable(r, List)
end

function py.range(a, b, step)
  local r = {}
  for v in py.range_iter(a, b, step) do r[#r + 1] = v end
  return setmetatable(r, List)
end

function py.abs(v) return math.abs(v) end
function py.round(v, n)
  local m = 10 ^ (n or 0)
  local r = floor(v * m + 0.5) / m
  return r
end
function py.divmod(a, b) return py.list({ floor(a / b), a % b }) end
function py.chr(n) return schar(n) end
function py.ord(c) return sbyte(c) end
function py.hex(n) return (n < 0 and "-0x" or "0x") .. sfmt("%x", math.abs(n)) end
function py.callable(f)
  return type(f) == "function" or (type(f) == "table" and getmetatable(f) ~= nil and getmetatable(f).__call ~= nil)
end
function py.hasattr(o, k) return o[k] ~= nil end
function py.getattr(o, k, default)
  local v = o[k]
  if v == nil then
    if default ~= nil then return default end
    error("'" .. py.typename(o) .. "' object has no attribute '" .. k .. "'", 2)
  end
  return v
end
function py.setattr(o, k, v) o[k] = v end
function py.type(o)
  local c = classOf(o)
  if c then return c end
  local t = type(o)
  if t == "number" then return o == floor(o) and py.int or py.float end
  if t == "string" then return py.str end
  if t == "boolean" then return py.bool end
  if isList(o) then return py.list end
  if isDict(o) then return py.dict end
  return t
end
function py.input() error("input() is not available in the game; use a chat command or a key bind", 2) end

local function keyOf(kw) return kw and kw.key end

local function minmax(less, name, ...)
  local n = select("#", ...)
  local kw
  kw, n = kwargs(n, ...)
  local key = keyOf(kw)
  local items
  if n == 1 then items = py.tolist((...)) else items = { ... } end
  local best, bestK
  for i = 1, (n == 1 and #items or n) do
    local v = items[i]
    local k = key and key(v) or v
    if best == nil or less(k, bestK) then best, bestK = v, k end
  end
  if best == nil then
    if kw and kw.default ~= nil then return kw.default end
    error(name .. "() arg is an empty sequence", 3)
  end
  return best
end
function py.min(...) return minmax(function(a, b) return a < b end, "min", ...) end
function py.max(...) return minmax(function(a, b) return a > b end, "max", ...) end

function py.sum(t, start)
  local s = start or 0
  for v in py.iter(t) do s = s + v end
  return s
end

function py.any(t) for v in py.iter(t) do if py.truth(v) then return true end end return false end
function py.all(t) for v in py.iter(t) do if not py.truth(v) then return false end end return true end

function py.map(f, ...)
  local r = {}
  if select("#", ...) == 1 then
    for v in py.iter((...)) do r[#r + 1] = f(v) end
  else
    for a, b, c, d in py.zip(...) do r[#r + 1] = f(a, b, c, d) end
  end
  return setmetatable(r, List)
end

function py.filter(f, t)
  local r = {}
  for v in py.iter(t) do
    if (f == nil and py.truth(v)) or (f ~= nil and py.truth(f(v))) then r[#r + 1] = v end
  end
  return setmetatable(r, List)
end

local function sortList(r, kw)
  local key, rev = keyOf(kw), kw and kw.reverse
  local keys = {}
  if key then for i = 1, #r do keys[r[i]] = key(r[i]) end end
  local function less(a, b)
    local ka, kb = a, b
    if key then ka, kb = key(a), key(b) end
    if type(ka) ~= type(kb) then ka, kb = py.str(ka), py.str(kb) end
    if type(ka) == "table" and isArray(ka) then
      for i = 1, math.min(#ka, #kb) do
        if ka[i] ~= kb[i] then if rev then return ka[i] > kb[i] end return ka[i] < kb[i] end
      end
      if rev then return #ka > #kb end
      return #ka < #kb
    end
    if rev then return ka > kb end
    return ka < kb
  end
  tsort(r, less)
  return r
end

function py.sorted(t, kw)
  local r = {}
  for v in py.iter(t) do r[#r + 1] = v end
  return setmetatable(sortList(r, getmetatable(kw) == Kw and kw or nil), List)
end

function py.reversed(t)
  local src, r = py.tolist(t), {}
  for i = #src, 1, -1 do r[#r + 1] = src[i] end
  return setmetatable(r, List)
end

-- ------------------------------------------------------------------ methods: obj.name(...)

local strm, listm, dictm = {}, {}, {}

local function plain(s) return (sgsub(s, "[%^%$%(%)%%%.%[%]%*%+%-%?]", "%%%0")) end
local function trimSet(chars) return chars and "[" .. plain(chars) .. "]" or "%s" end
function strm.upper(s) return supper(s) end
function strm.lower(s) return slower(s) end
function strm.strip(s, c) local p = trimSet(c) return (s:gsub("^" .. p .. "+", ""):gsub(p .. "+$", "")) end
function strm.lstrip(s, c) return (s:gsub("^" .. trimSet(c) .. "+", "")) end
function strm.rstrip(s, c) return (s:gsub(trimSet(c) .. "+$", "")) end
function strm.startswith(s, p) return ssub(s, 1, #p) == p end
function strm.endswith(s, p) return p == "" or ssub(s, -#p) == p end
function strm.find(s, p, start) local i = sfind(s, p, (start or 0) + 1, true) return i and i - 1 or -1 end
function strm.index(s, p) local i = sfind(s, p, 1, true) if not i then error("ValueError: substring not found", 3) end return i - 1 end
function strm.count(s, p)
  if p == "" then return #s + 1 end
  local count, i = 0, 1
  while true do
    local a, b = sfind(s, p, i, true)
    if not a then return count end
    count, i = count + 1, b + 1
  end
end
function strm.replace(s, a, b, n)
  if n and n < 0 then n = nil end
  return (sgsub(s, plain(a), (sgsub(b, "%%", "%%%%")), n))
end
function strm.split(s, sep, maxsplit)
  if sep == "" then error("ValueError: empty separator", 3) end
  local r, i = {}, 1
  if maxsplit and maxsplit < 0 then maxsplit = nil end
  if sep == nil then
    while true do
      local a, b = sfind(s, "%S+", i)
      if not a then break end
      if maxsplit and #r >= maxsplit then r[#r + 1] = ssub(s, a); break end
      r[#r + 1], i = ssub(s, a, b), b + 1
    end
  else
    while not maxsplit or #r < maxsplit do
      local a, b = sfind(s, sep, i, true)
      if not a then break end
      r[#r + 1], i = ssub(s, i, a - 1), b + 1
    end
    r[#r + 1] = ssub(s, i)
  end
  return setmetatable(r, List)
end
function strm.splitlines(s) local r = {} for l in (s .. "\n"):gmatch("(.-)\r?\n") do r[#r + 1] = l end if r[#r] == "" then r[#r] = nil end return setmetatable(r, List) end
function strm.join(s, t)
  local parts = {}
  for v in py.iter(t) do
    if type(v) ~= "string" then error("join() expects strings, got " .. py.typename(v) .. "; use str(x)", 3) end
    parts[#parts + 1] = v
  end
  return tconcat(parts, s)
end
function strm.format(s, ...)
  local args, n = { ... }, select("#", ...)
  local kw
  kw, n = kwargs(n, ...)
  local auto = 0
  return (sgsub(s, "(%b{})", function(m)
    if m == "{{}" then return "{" end
    local inner = ssub(m, 2, -2)
    local name, spec = inner:match("^([^:]*):?(.*)$")
    local v
    if name == "" then auto = auto + 1 v = args[auto]
    elseif tonumber(name) then v = args[tonumber(name) + 1]
    else v = kw and kw[name] end
    return py.format(v, spec)
  end))
end
function strm.isdigit(s) return s ~= "" and s:match("^%d+$") ~= nil end
function strm.isalpha(s) return s ~= "" and s:match("^%a+$") ~= nil end
function strm.isalnum(s) return s ~= "" and s:match("^%w+$") ~= nil end
function strm.isspace(s) return s ~= "" and s:match("^%s+$") ~= nil end
function strm.isupper(s) return s:match("%a") ~= nil and s == supper(s) end
function strm.islower(s) return s:match("%a") ~= nil and s == slower(s) end
function strm.capitalize(s) return supper(ssub(s, 1, 1)) .. slower(ssub(s, 2)) end
function strm.title(s) return (sgsub(slower(s), "(%a)([%w']*)", function(a, b) return supper(a) .. b end)) end
function strm.zfill(s, w) local sg = s:match("^[+%-]") or "" return sg .. srep("0", w - #s) .. ssub(s, #sg + 1) end
function strm.center(s, w, f) return py.format(s, (f or " ") .. "^" .. w) end
function strm.ljust(s, w, f) return py.format(s, (f or " ") .. "<" .. w) end
function strm.rjust(s, w, f) return py.format(s, (f or " ") .. ">" .. w) end
function strm.encode(s) return s end

function listm.append(l, v) l[#l + 1] = v end
function listm.extend(l, t) for v in py.iter(t) do l[#l + 1] = v end end
function listm.insert(l, i, v)
  if i < 0 then i = math.max(0, #l + i) end
  tinsert(l, math.min(i, #l) + 1, v)
end
function listm.pop(l, i)
  if #l == 0 then error("pop from empty list", 3) end
  if i == nil then return tremove(l) end
  return tremove(l, index0(#l, i, "list"))
end
function listm.remove(l, v)
  for i = 1, #l do if py.eq(l[i], v) then tremove(l, i) return end end
  error("ValueError: list.remove(x): x not in list", 3)
end
function listm.index(l, v)
  for i = 1, #l do if py.eq(l[i], v) then return i - 1 end end
  error("ValueError: " .. repr(v) .. " is not in list", 3)
end
function listm.count(l, v) local c = 0 for i = 1, #l do if py.eq(l[i], v) then c = c + 1 end end return c end
function listm.sort(l, kw) sortList(l, getmetatable(kw) == Kw and kw or nil) end
function listm.reverse(l) local n = #l for i = 1, floor(n / 2) do l[i], l[n - i + 1] = l[n - i + 1], l[i] end end
function listm.copy(l) local r = {} for i = 1, #l do r[i] = l[i] end return setmetatable(r, List) end
function listm.clear(l) for i = #l, 1, -1 do l[i] = nil end end

function dictm.get(d, k, default) local v = rawget(d, k) if v == nil then return default end return v end
function dictm.keys(d) local r = {} for k in pairs(d) do r[#r + 1] = k end return setmetatable(r, List) end
function dictm.values(d) local r = {} for _, v in pairs(d) do r[#r + 1] = v end return setmetatable(r, List) end
function dictm.items(d) local r = {} for k, v in pairs(d) do r[#r + 1] = setmetatable({ k, v }, List) end return setmetatable(r, List) end
function dictm.pop(d, k, default)
  local v = rawget(d, k)
  if v == nil then
    if default ~= nil then return default end
    error("KeyError: " .. repr(k), 3)
  end
  rawset(d, k, nil)
  return v
end
function dictm.update(d, t) for k, v in pairs(t) do rawset(d, k, v) end end
function dictm.setdefault(d, k, v) local cur = rawget(d, k) if cur == nil then rawset(d, k, v) return v end return cur end
function dictm.copy(d) local r = {} for k, v in pairs(d) do r[k] = v end return setmetatable(r, Dict) end
function dictm.clear(d) for k in pairs(d) do d[k] = nil end end

local function nomethod(o, name)
  error("'" .. py.typename(o) .. "' object has no attribute '" .. name .. "'", 3)
end

-- obj.name(args): a method of a str / list / dict, a function stored in a field (modules, services: no self),
-- or a method of an object (Luancher objects, classes: called with self)
function py.call(o, name, ...)
  local t = type(o)
  if t == "string" then
    local f = strm[name]
    if not f then nomethod(o, name) end
    return (f(o, ...))
  end
  if t ~= "table" and t ~= "userdata" then
    if o == nil then error("'NoneType' object has no attribute '" .. name .. "' (the value is None: is the name spelled right and set before this line?)", 2) end
    nomethod(o, name)
  end
  local mt = getmetatable(o)
  if mt == List then
    local f = listm[name]
    if f then return (f(o, ...)) end
    nomethod(o, name)
  elseif mt == Dict then
    local f = dictm[name]
    if f then return (f(o, ...)) end
    nomethod(o, name)
  elseif mt == Super then
    local c = o.cls
    local f = c and c[name]
    if not f then error("super() has no method '" .. name .. "'", 2) end
    return f(o.self, ...)
  end
  if t == "table" then
    local raw = rawget(o, name)
    if raw ~= nil then return raw(...) end
  end
  local v = o[name]
  if v ~= nil then return v(o, ...) end
  if t == "table" and (mt == nil or isArray(o)) then
    local f = (isArray(o) and listm[name]) or dictm[name] or listm[name]
    if f then return f(o, ...) end
  end
  nomethod(o, name)
end

-- obj.name as a value: a method of a class instance comes bound to it (so obj.method can be passed as a callback)
function py.attr(o, k)
  if o == nil then error("'NoneType' object has no attribute '" .. k .. "' (the value is None)", 2) end
  local v = o[k]
  if type(v) == "function" and type(o) == "table" and classOf(o) and rawget(o, k) == nil then
    return function(...) return v(o, ...) end
  end
  return v
end

-- @obj.method as a decorator: the method bound to obj
function py.bind(o, name) return function(...) return py.call(o, name, ...) end end

-- ------------------------------------------------------------------ import

local pymath = {}
for k, v in pairs(math) do pymath[k] = v end
pymath.inf, pymath.nan, pymath.e, pymath.tau = math.huge, 0 / 0, math.exp(1), 2 * math.pi
pymath.isnan = function(x) return x ~= x end
pymath.isinf = function(x) return x == math.huge or x == -math.huge end
pymath.hypot = function(...) local s = 0 for i = 1, select("#", ...) do local v = select(i, ...) s = s + v * v end return math.sqrt(s) end
pymath.dist = function(a, b) local s = 0 for i = 1, #a do s = s + (a[i] - b[i]) ^ 2 end return math.sqrt(s) end
pymath.trunc = function(x) return x < 0 and math.ceil(x) or floor(x) end
pymath.copysign = function(a, b) a = math.abs(a) return b < 0 and -a or a end
pymath.log = function(x, base) if base then return math.log(x) / math.log(base) end return math.log(x) end
pymath.log2 = function(x) return math.log(x) / math.log(2) end
pymath.isclose = function(a, b, kw) return math.abs(a - b) <= math.max(1e-9 * math.max(math.abs(a), math.abs(b)), 0) end
pymath.atan2 = math.atan2

local pyrandom = {
  random = function() return math.random() end,
  randint = function(a, b) return math.random(a, b) end,
  uniform = function(a, b) return a + (b - a) * math.random() end,
  choice = function(t) local l = py.tolist(t) if #l == 0 then error("choice from an empty list", 2) end return l[math.random(1, #l)] end,
  shuffle = function(t) for i = #t, 2, -1 do local j = math.random(1, i) t[i], t[j] = t[j], t[i] end end,
  seed = function(s) math.randomseed(s or os.time()) end,
}
pyrandom.randrange = function(a, b) if b == nil then return math.random(0, a - 1) end return math.random(a, b - 1) end

local pytime = {
  time = function() return os.time() end,
  monotonic = function() return os.clock() end,
  perf_counter = function() return os.clock() end,
  sleep = function(s) return wait(s) end,
}

local MODULES = { math = pymath, random = pyrandom, time = pytime }

function py.import(name)
  local m = MODULES[name]
  if m then return m end
  if name == "luancher" then return _G end
  return require(name)
end

function py.import_all(m, env)
  for k, v in pairs(m) do if type(k) == "string" then env[k] = v end end
end

return py
