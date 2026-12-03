-- hudstats.lua (library): FPS, CPS, ping, coordinates, direction and more on the HUD in one line of code.
--
--   local Hud = require("hudstats")
--   Hud.Show()                                            -- FPS, CPS, ping, XYZ, direction, biome
--   Hud.Show({ "fps", "cps", "ping", "coords" }, { X = 4, Y = 30, Color = Color3.fromRGB(61, 220, 132) })
--   Hud.Hide()
--   print(Hud.GetCPS())                                   -- left clicks in the last second
--
-- Items: fps, cps, ping, coords, nether (overworld <-> nether coordinates), direction, biome, speed, time, day,
-- players, light, tps-free clock (time). Add your own: Hud.AddItem("hp", function() return "HP " .. math.floor(Services.PlayerService.GetHealth()) end)
local Hud = {}

local ps, hud, run = Services.PlayerService, Services.HudService, Services.RunService
local ITEMS = {}
local ORDER = { "fps", "cps", "ping", "coords", "direction", "biome" }

local clicks = {}
Services.EventService.OnClick:Connect(function(_, e)
  if e and e.Button ~= "Left" then return end
  clicks[#clicks + 1] = os.clock()
end)
function Hud.GetCPS()
  local now = os.clock()
  local keep = {}
  for _, t in ipairs(clicks) do if now - t <= 1 then keep[#keep + 1] = t end end
  clicks = keep
  return #keep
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

function Hud.AddItem(name, fn) ITEMS[name] = fn end

local conn, shown = nil, {}

function Hud.Hide()
  if conn then conn:Disconnect() conn = nil end
  for id in pairs(shown) do hud.Remove(id) end
  shown = {}
end

-- Show(items?, opts?): opts.X, opts.Y (top left of the list), opts.Color, opts.Spacing (pixels, default 10),
-- opts.Every (ticks between updates, default 5).
function Hud.Show(items, opts)
  Hud.Hide()
  items = items or ORDER
  opts = opts or {}
  local x, y0, step = opts.X or 4, opts.Y or 16, opts.Spacing or 10
  local color = opts.Color or Color3.fromRGB(230, 235, 242)
  local every, n = opts.Every or 5, 0
  conn = run.Heartbeat:Connect(function()
    if not run.IsInGame() then return end
    local p = ps.GetPosition()
    if lastPos then speed = speed * 0.7 + ((p - lastPos).Magnitude * 20) * 0.3 end
    lastPos = p
    n = n + 1
    if n % every ~= 1 and every > 1 then return end
    for i, name in ipairs(items) do
      local fn = ITEMS[name]
      local id = "hudstats_" .. name
      local ok, text = pcall(fn or function() return name .. "?" end)
      hud.SetText(id, ok and text or (name .. ": " .. tostring(text)), x, y0 + (i - 1) * step, color)
      shown[id] = true
    end
  end)
end

return Hud
