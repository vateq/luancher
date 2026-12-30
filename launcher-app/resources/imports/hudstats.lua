-- Show a configurable list of live values on the HUD.
-- Example
--   local Hud = require("hudstats")
--   local function hp() return "HP " .. Services.PlayerService.GetHealth() end
--   Hud.AddItem("health", hp)
--   Hud.Show({ "fps", "coords", "health" }, { Every = 10 })
--   print("HUD updates twice a second")

-- Items include fps, cps, ping, coords, nether, direction, biome, speed, time, day, players and light.
local Hud = {}

local ps, hud, run = Services.PlayerService, Services.HudService, Services.RunService
local ITEMS = {}
local ORDER = { "fps", "cps", "ping", "coords", "direction", "biome" }

local clicks, clickConnection = {}, nil
local function prune(now)
  while clicks[1] and now - clicks[1] > 1 do table.remove(clicks, 1) end
end
local function recordClick(_, e)
  if e and e.Button ~= "Left" then return end
  local now = os.clock()
  prune(now)
  clicks[#clicks + 1] = now
end
local function trackClicks()
  if not clickConnection or not clickConnection.Connected then
    clickConnection = Services.EventService.OnClick:Connect(recordClick)
  end
end
-- Keep standalone GetCPS compatible with scripts that start measuring at require time.
trackClicks()
function Hud.GetCPS()
  trackClicks()
  prune(os.clock())
  return #clicks
end

local DIRS = { "S", "SW", "W", "NW", "N", "NE", "E", "SE" }
local lastPos, speed = nil, 0

ITEMS.fps = function() return "FPS " .. tostring(game.World.Fps or "?") end
ITEMS.cps = function() return "CPS " .. Hud.GetCPS() end
ITEMS.ping = function()
  if game.World.IsSingleplayer then return "Ping -" end
  return "Ping " .. tostring(Services.ServerService.GetPing()) .. " ms"
end
ITEMS.coords = function()
  local p = ps.GetPosition()
  return string.format("XYZ %.1f / %.1f / %.1f", p.X, p.Y, p.Z)
end
ITEMS.nether = function()
  local p = ps.GetPosition()
  local nether = tostring(game.World.Dimension) == "minecraft:the_nether"
  local f = nether and 8 or 1 / 8
  return string.format("%s %d / %d", nether and "Overworld" or "Nether", math.floor(p.X * f), math.floor(p.Z * f))
end
ITEMS.direction = function()
  local yaw = Services.CameraService.GetRotation()
  local i = math.floor(((yaw % 360) + 22.5) / 45) % 8 + 1
  return "Facing " .. DIRS[i] .. string.format(" (%.0f)", yaw % 360)
end
ITEMS.biome = function()
  local b = tostring(game.World.Biome or "?"):gsub("^minecraft:", ""):gsub("_", " ")
  return "Biome " .. b
end
ITEMS.speed = function() return string.format("Speed %.2f b/s", speed) end
ITEMS.time = function()
  local t = game.World.ClockTime or 0
  return string.format("Time %02d:%02d", math.floor(t), math.floor((t % 1) * 60))
end
ITEMS.day = function() return "Day " .. tostring(game.World.Day or "?") end
ITEMS.players = function() return "Players " .. tostring(game.World.PlayerCount or "?") end
ITEMS.light = function() return "Light " .. tostring(game.World.Light or "?") end

function Hud.AddItem(name, fn)
  assert(type(name) == "string" and name ~= "", "Hud.AddItem: expected a name")
  assert(type(fn) == "function" or fn == nil, "Hud.AddItem: expected a function or nil")
  ITEMS[name] = fn
end

local conn, shown = nil, {}

local function clearLines()
  for id in pairs(shown) do hud.Remove(id) end
  shown = {}
  lastPos, speed = nil, 0
end

-- Hide() removes the HUD and releases the click listener. GetCPS() starts listening again.
function Hud.Hide()
  if conn then conn:Disconnect() conn = nil end
  if clickConnection then clickConnection:Disconnect() clickConnection = nil end
  clearLines()
end

-- Show(items?, opts?): opts.X, opts.Y (top left of the list), opts.Color, opts.Spacing (pixels, default 10),
-- opts.Every (ticks between updates, default 5).
function Hud.Show(items, opts)
  assert(items == nil or type(items) == "table" and #items <= 32, "Hud.Show: expected a list of up to 32 item names")
  for _, name in ipairs(items or ORDER) do
    assert(type(name) == "string" and name ~= "", "Hud.Show: expected item names")
  end
  assert(opts == nil or type(opts) == "table", "Hud.Show: expected an options table")
  for _, key in ipairs({"Every","X","Y","Spacing"}) do
    if opts and opts[key] ~= nil then
      assert(type(opts[key]) == "number" and math.abs(opts[key]) < math.huge, "Hud.Show: expected finite " .. key)
    end
  end
  Hud.Hide()
  items = items or ORDER
  opts = opts or {}
  local x, y0, step = opts.X or 4, opts.Y or 16, opts.Spacing or 10
  local color = opts.Color or Color3.fromRGB(230, 235, 242)
  local every, n = math.max(1, math.floor(opts.Every or 5)), 0
  if table.find(items, "cps") then trackClicks() end
  local measureSpeed = table.find(items, "speed") ~= nil
  conn = run.Heartbeat:Connect(function()
    if not run.IsInGame() then
      if next(shown) or lastPos then clearLines() end
      n = 0
      return
    end
    if measureSpeed then
      local p = ps.GetPosition()
      if lastPos then speed = speed * 0.7 + ((p - lastPos).Magnitude * 20) * 0.3 end
      lastPos = p
    end
    n = n + 1
    if n % every ~= 1 and every > 1 then return end
    for i, name in ipairs(items) do
      local fn = ITEMS[name]
      local id = "hudstats_" .. name
      local ok, text = pcall(fn or function() return name .. "?" end)
      local line = ok and tostring(text) or (name .. ": " .. tostring(text))
      if shown[id] ~= line then
        hud.SetText(id, line, x, y0 + (i - 1) * step, color)
        shown[id] = line
      end
    end
  end)
end

return Hud
