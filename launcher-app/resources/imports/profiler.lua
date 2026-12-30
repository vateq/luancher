-- Measure function calls and report elapsed time.
-- Example
--   local Profiler = require("profiler")
--   local values = { 7, 3, 9, 2 }
--   Profiler.Measure("sort", table.sort, values)
--   print("Sorted", values)
--   Profiler.Report()

local Profiler = {}

local stats = {}
local open = {}
local clock = os.clock

local function add(name, dt)
  local s = stats[name]
  if not s then s = { Name = name, Calls = 0, Total = 0, Max = 0 } stats[name] = s end
  s.Calls = s.Calls + 1
  s.Total = s.Total + dt
  if dt > s.Max then s.Max = dt end
end

local function label(name, caller)
  assert(type(name) == "string" and name ~= "", "Profiler." .. caller .. ": expected a label")
end
function Profiler.Begin(name)
  label(name, "Begin")
  open[name] = clock()
end
function Profiler.End(name)
  label(name, "End")
  local t = open[name]
  if t then add(name, clock() - t) open[name] = nil end
end

-- Measure(name, fn, ...): runs fn now and counts its time. Returns what fn returns.
function Profiler.Measure(name, fn, ...)
  label(name, "Measure")
  assert(type(fn) == "function", "Profiler.Measure: expected a function")
  local t = clock()
  local r = table.pack(pcall(fn, ...))
  add(name, clock() - t)
  if not r[1] then error(r[2], 2) end
  return unpack(r, 2, r.n)
end

-- Wrap(name, fn): the same function, timed every time it runs.
function Profiler.Wrap(name, fn)
  label(name, "Wrap")
  assert(type(fn) == "function", "Profiler.Wrap: expected a function")
  return function(...) return Profiler.Measure(name, fn, ...) end
end

-- Get(): {Name, Calls, Total, Average, Max} sorted by total time (seconds).
function Profiler.Get()
  local out = {}
  for _, s in pairs(stats) do
    out[#out + 1] = { Name = s.Name, Calls = s.Calls, Total = s.Total, Average = s.Total / s.Calls, Max = s.Max }
  end
  table.sort(out, function(a, b) return a.Total > b.Total end)
  return out
end

local function ms(s) return string.format("%.2f ms", s * 1000) end

function Profiler.Report()
  local list = Profiler.Get()
  if #list == 0 then print("Profiler: nothing measured yet") return end
  print("Profiler: name | calls | total | average | worst")
  for _, s in ipairs(list) do
    print(string.format("  %s | %d | %s | %s | %s", s.Name, s.Calls, ms(s.Total), ms(s.Average), ms(s.Max)))
  end
end

function Profiler.Reset() stats = {} open = {} end

local hudConn, hudLines = nil, 0
-- HideHud() stops updates and removes the profiler lines.
function Profiler.HideHud()
  if hudConn then hudConn:Disconnect() hudConn = nil end
  for i = 1, hudLines do Services.HudService.Remove("profiler" .. i) end
  hudLines = 0
end

function Profiler.ShowOnHud(x, y, lines)
  assert(lines == nil or type(lines) == "number" and lines % 1 == 0 and lines >= 1 and lines <= 32,
    "Profiler.ShowOnHud: expected 1-32 lines")
  assert((x == nil or type(x) == "number") and (y == nil or type(y) == "number"),
    "Profiler.ShowOnHud: expected numeric coordinates")
  Profiler.HideHud()
  hudLines = lines or 5
  local n = 0
  hudConn = Services.RunService.Heartbeat:Connect(function()
    n = n + 1
    if n % 20 ~= 0 then return end
    local list = Profiler.Get()
    for i = 1, hudLines do
      local s = list[i]
      Services.HudService.SetText("profiler" .. i, s and string.format("%s: %s avg, %s worst", s.Name, ms(s.Average), ms(s.Max)) or "",
        x or 4, (y or 120) + (i - 1) * 10, Color3.fromRGB(255, 210, 90))
    end
  end)
end

return Profiler
