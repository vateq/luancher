-- timers.lua (library): run code later, every few seconds, a number of times, or at most once in a while.
--
--   local Timers = require("timers")
--   local t = Timers.Every(5, function() print("5 seconds passed") end)   -- t:Cancel() stops it
--   Timers.After(2, function() print("2 seconds later") end)
--   Timers.Repeat(3, 1, function(i) print("tick " .. i) end)              -- 3 times, 1 s apart
--   local hit = Timers.Cooldown(0.5, function(e) e:Attack() end)            -- hit(e) runs at most every 0.5 s
--   local save = Timers.Debounce(1, function() print("saved") end)          -- runs 1 s after the last call
--   Timers.Every(1, fn, { InGameOnly = true })                              -- skips while you are not in a world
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

local function start(seconds, times, fn, opts)
  assert(type(fn) == "function", "timers: give a function")
  opts = opts or {}
  local self = setmetatable({ Active = true, Count = 0, Interval = seconds }, Timer)
  local next = clock() + seconds
  self.conn = run.Heartbeat:Connect(function()
    if not self.Active then return end
    if clock() < next then return end
    next = next + self.Interval
    if clock() > next then next = clock() + self.Interval end   -- the game froze: no burst of catch-up calls
    if opts.InGameOnly and not run.IsInGame() then return end
    self.Count = self.Count + 1
    local ok, err = pcall(fn, self.Count, self)
    if not ok then print("timers: " .. tostring(err)) end
    if times and self.Count >= times then self:Cancel() end
  end)
  return self
end

-- Every(seconds, fn, opts?): fn(count, timer) every `seconds` until timer:Cancel().
function Timers.Every(seconds, fn, opts) return start(seconds, nil, fn, opts) end
-- After(seconds, fn): fn once after `seconds`.
function Timers.After(seconds, fn, opts) return start(seconds, 1, fn, opts) end
-- Repeat(times, seconds, fn): fn(i) `times` times, `seconds` apart.
function Timers.Repeat(times, seconds, fn, opts) return start(seconds, times, fn, opts) end

-- Cooldown(seconds, fn): a function that runs fn only when `seconds` passed since it last ran. Returns true if it ran.
function Timers.Cooldown(seconds, fn)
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
  local timer
  return function(...)
    local args = { ... }
    if timer then timer:Cancel() end
    timer = Timers.After(seconds, function() fn(unpack(args)) end)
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
  s = math.max(0, s)
  local h = math.floor(s / 3600)
  local m = math.floor(s / 60) % 60
  local sec = s % 60
  if h > 0 then return string.format("%d:%02d:%02d", h, m, math.floor(sec)) end
  return string.format("%d:%05.2f", m, sec)
end

return Timers
