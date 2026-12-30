-- Schedule delayed or repeating calls and debounce frequent events.
-- Example
--   local Timers = require("timers")
--   local function count(n) print("Tick", n) end
--   Timers.Repeat(3, 1, count)
--   Timers.After(4, function() print("Done") end)
--   print("One tick per second")

local Timers = {}

local run = Services.RunService
local clock = os.clock

local Timer = {}
Timer.__index = Timer

function Timer:Cancel()
  self.Active = false
  if self.conn then self.conn:Disconnect() self.conn = nil end
end

function Timer:IsActive() return self.Active end

local function validate(name, seconds, fn)
  assert(type(seconds) == "number" and seconds >= 0 and seconds < math.huge, name .. ": expected finite, non-negative seconds")
  assert(type(fn) == "function", name .. ": expected a function")
end
local function start(name, seconds, times, fn, opts)
  validate(name, seconds, fn)
  assert(opts == nil or type(opts) == "table", name .. ": expected an options table")
  opts = opts or {}
  assert(opts.InGameOnly == nil or type(opts.InGameOnly) == "boolean", name .. ": expected a boolean InGameOnly")
  local self = setmetatable({ Active = true, Count = 0, Interval = seconds }, Timer)
  if times and times <= 0 then self.Active = false return self end
  local next = clock() + seconds
  self.conn = run.Heartbeat:Connect(function()
    if not self.Active then return end
    if clock() < next then return end
    next = next + self.Interval
    if clock() > next then next = clock() + self.Interval end   -- the game froze: no burst of catch-up calls
    if opts.InGameOnly and not run.IsInGame() then return end
    self.Count = self.Count + 1
    -- A callback can wait for more than one interval. Reserve the last invocation before yielding.
    local final = times and self.Count >= times
    if final then self.conn:Disconnect() self.conn = nil end
    local ok, err = pcall(fn, self.Count, self)
    if not ok then print("timers: " .. tostring(err)) end
    if final then self.Active = false end
  end)
  return self
end

-- Every(seconds, fn, opts?): fn(count, timer) every `seconds` until timer:Cancel().
function Timers.Every(seconds, fn, opts) return start("Timers.Every", seconds, nil, fn, opts) end
-- After(seconds, fn): fn once after `seconds`.
function Timers.After(seconds, fn, opts) return start("Timers.After", seconds, 1, fn, opts) end
-- Repeat(times, seconds, fn): fn(i) `times` times, `seconds` apart.
function Timers.Repeat(times, seconds, fn, opts)
  assert(type(times) == "number" and times % 1 == 0, "Timers.Repeat: expected a whole number of calls")
  return start("Timers.Repeat", seconds, times, fn, opts)
end

-- Cooldown(seconds, fn): a function that runs fn only when `seconds` passed since it last ran. Returns true if it ran.
function Timers.Cooldown(seconds, fn)
  validate("Timers.Cooldown", seconds, fn)
  local last = -math.huge
  return function(...)
    if clock() - last < seconds then return false end
    last = clock()
    fn(...)
    return true
  end
end

-- Debounce(seconds, fn): a function that runs fn `seconds` after the last call (calls in between reset the wait).
function Timers.Debounce(seconds, fn)
  validate("Timers.Debounce", seconds, fn)
  local timer
  return function(...)
    local args = table.pack(...)
    if timer then timer:Cancel() end
    timer = Timers.After(seconds, function() timer = nil fn(unpack(args, 1, args.n)) end)
  end
end

-- Stopwatch(): local sw = Timers.Stopwatch(); ...; print(sw:Elapsed()) -- seconds since it started.
function Timers.Stopwatch()
  local t0 = clock()
  return {
    Elapsed = function() return clock() - t0 end,
    Reset = function() t0 = clock() end,
  }
end

-- Format(seconds): "1:05.30" or "1:02:03".
function Timers.Format(s)
  assert(type(s) == "number" and math.abs(s) < math.huge, "Timers.Format: expected finite seconds")
  s = math.max(0, math.floor(s * 100 + 0.5) / 100)
  local h = math.floor(s / 3600)
  local m = math.floor(s / 60) % 60
  local sec = s % 60
  if h > 0 then return string.format("%d:%02d:%02d", h, m, math.floor(sec)) end
  return string.format("%d:%05.2f", m, sec)
end

return Timers
