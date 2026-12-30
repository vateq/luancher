-- Save locations and display markers for the current dimension.
-- Example
--   local Points = require("waypoints")
--   Points.RegisterCommands()
--   Points.ShowAll({ Beam = false })
--   print("Use /wp add base to save a location")
--   print("Use /wp list to see your waypoints")

local WP = {}

local wps = Services.WaypointService
local bbs = Services.BillboardService
local ps = Services.PlayerService
local render = Services.RenderService
local hud = Services.HudService
local run = Services.RunService

local labels = {}
local beams = {}
local visibleOptions, joined, left, changed
WP.Color = Color3.fromRGB(61, 220, 132)
WP.DeathColor = Color3.fromRGB(255, 90, 90)

local function say(t) Services.ChatService.Show("§a[WP]§r " .. t) end

function WP.Add(name, pos)
  assert(type(name) == "string" and name ~= "", "WP.Add: expected a waypoint name")
  if pos ~= nil then
    assert(type(pos) == "table" and type(pos.X) == "number" and type(pos.Y) == "number" and type(pos.Z) == "number",
      "WP.Add: expected a Vector3 position")
  end
  local p = pos and wps.Add(name, pos.X, pos.Y, pos.Z) or wps.Add(name)
  if visibleOptions then WP.ShowAll(visibleOptions) end
  return p
end
function WP.Remove(name)
  wps.Remove(name)
  if labels[name] then labels[name]:Remove() labels[name] = nil end
  if beams[name] then beams[name]:Remove() beams[name] = nil end
end
function WP.Get(name) return wps.Get(name) end
function WP.GetAll() return wps.GetAll() end

local function clearMarkers()
  for _, l in pairs(labels) do l:Remove() end
  for _, b in pairs(beams) do b:Remove() end
  labels, beams = {}, {}
end

function WP.HideAll()
  clearMarkers()
  if joined then joined:Disconnect() end
  if left then left:Disconnect() end
  if changed then changed:Disconnect() end
  visibleOptions, joined, left, changed = nil, nil, nil, nil
end

-- ShowAll(opts?): opts.Beam (default true) draws a vertical line, opts.MaxDistance (default 100000).
function WP.ShowAll(opts)
  assert(opts == nil or type(opts) == "table", "WP.ShowAll: expected an options table")
  if opts then
    assert(opts.MaxDistance == nil or type(opts.MaxDistance) == "number" and opts.MaxDistance >= 0 and opts.MaxDistance < math.huge,
      "WP.ShowAll: expected a finite non-negative MaxDistance")
    assert(opts.Beam == nil or type(opts.Beam) == "boolean", "WP.ShowAll: expected a boolean Beam")
  end
  local ok, err = pcall(function()
    clearMarkers()
    opts = opts or {}
    visibleOptions = opts
    if not joined then
      joined = run.WorldJoined:Connect(function() WP.ShowAll(visibleOptions) end)
      left = run.WorldLeft:Connect(clearMarkers)
      changed = Services.WorldService.OnDimensionChanged:Connect(function() WP.ShowAll(visibleOptions) end)
    end
    if not run.IsInGame() then return end
    for _, w in ipairs(wps.GetAll()) do
      local color = w.Name == "death" and WP.DeathColor or WP.Color
      local center = w.Position + Vector3.new(0.5, 0, 0.5)
      labels[w.Name] = bbs.AddPoint(center + Vector3.new(0, 1.5, 0), { Text = w.Name, Distance = true, Color = color,
        MaxDistance = opts.MaxDistance or 100000 })
      if opts.Beam ~= false then
        beams[w.Name] = render.DrawLine(center, center + Vector3.new(0, 64, 0), { Color = color, Thickness = 2, Transparency = 0.3 })
      end
    end
  end)
  if not ok then
    WP.HideAll()
    error("WP.ShowAll: " .. tostring(err), 2)
  end
end

-- TrackDeaths(): saves a "death" waypoint where you die (and shows it).
local deathConn
function WP.TrackDeaths()
  if deathConn then return end
  deathConn = Services.EventService.OnDeath:Connect(function()
    local p = ps.GetBlockPosition()
    wps.Add("death", p.X, p.Y, p.Z)
    say(string.format("You died at %d %d %d. /wp to death", p.X, p.Y, p.Z))
    WP.ShowAll(visibleOptions)
  end)
end

-- Compass(name): an arrow and the distance on the HUD, pointing to the waypoint. Compass(nil) hides it.
local compassConn
local ARROWS = { "↑", "↗", "→", "↘", "↓", "↙", "←", "↖" }
function WP.Compass(name, x, y)
  assert(not name or type(name) == "string" and name ~= "", "WP.Compass: expected a waypoint name or nil")
  assert((x == nil or type(x) == "number") and (y == nil or type(y) == "number"), "WP.Compass: expected numeric coordinates")
  if compassConn then compassConn:Disconnect() compassConn = nil hud.Remove("wp_compass") end
  if not name then return end
  local shown = false
  compassConn = run.Heartbeat:Connect(function()
    if not run.IsInGame() then
      if shown then hud.Remove("wp_compass") shown = false end
      return
    end
    shown = true
    local target = wps.Get(name)
    if not target then hud.SetText("wp_compass", name .. ": not here", x or 4, y or 80) return end
    local me = ps.GetPosition()
    local d = target + Vector3.new(0.5, 0, 0.5) - me
    local yaw = Services.CameraService.GetRotation()
    local want = math.deg(math.atan2(-d.X, d.Z))
    local rel = ((want - yaw) % 360 + 22.5) % 360
    local arrow = ARROWS[math.floor(rel / 45) % 8 + 1]
    hud.SetText("wp_compass", string.format("%s %s %.0fm", arrow, name, d.Magnitude), x or 4, y or 80, name == "death" and WP.DeathColor or WP.Color)
  end)
end

-- /wp legacy lists points saved before worlds had separate keys. /wp import <name> copies one without overwriting.
function WP.RegisterCommands()
  Services.ChatService.CreateCommand("wp", function(args)
    local cmd, name = args[1], args[2]
    if cmd == "add" and name then local p = WP.Add(name) say(("Added %s at %d %d %d"):format(name, p.X, p.Y, p.Z))
    elseif (cmd == "del" or cmd == "remove") and name then WP.Remove(name) say("Removed " .. name)
    elseif cmd == "show" then WP.ShowAll() say("Showing waypoints")
    elseif cmd == "hide" then WP.HideAll() WP.Compass(nil) say("Hidden")
    elseif cmd == "to" and name then WP.Compass(name) say("Compass to " .. name .. " (/wp hide to stop)")
    elseif cmd == "legacy" then
      local old = wps.GetLegacy()
      if #old == 0 then say("No shared points in this dimension.") return end
      say("These points may belong to other saves. Use /wp import <name> to copy one.")
      for _, w in ipairs(old) do say(("%s  %d %d %d"):format(w.Name, w.Position.X, w.Position.Y, w.Position.Z)) end
    elseif cmd == "import" and name then
      name = table.concat(args, " ", 2)
      if wps.Get(name) then say("This save already has a point named " .. name) return end
      for _, w in ipairs(wps.GetLegacy()) do
        if w.Name == name then
          WP.Add(name, w.Position)
          say("Copied " .. name .. " to this save.")
          return
        end
      end
      say("No shared point named " .. name)
    elseif cmd == "list" or cmd == nil then
      local all = wps.GetAll()
      if #all == 0 then say("No waypoints. Use /wp add <name> or /wp legacy.") end
      for _, w in ipairs(all) do say(("%s: %d %d %d (%.0fm)"):format(w.Name, w.Position.X, w.Position.Y, w.Position.Z, w.Distance)) end
    else
      say("/wp add <name>, /wp del <name>, /wp list, /wp show, /wp hide, /wp to <name>, /wp legacy, /wp import <name>")
    end
  end, "Waypoints: add, del, list, show, hide, to, legacy, import")
end

return WP
