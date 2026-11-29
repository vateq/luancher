-- auto_attack.lua: auto attack with auto crit. G toggles it, the settings window can be dragged (K = cursor).
-- "Crosshair" mode hits what you look at (a normal left click). "Aura" picks the nearest target in range by itself
-- and does NOT turn your camera unless you enable "Aim at target" (then it aims like a human hand, not a robot).
-- Crits: "Smart" hits when the hit will be critical, or when a crit is impossible anyway (water, ladder...),
-- "Crits only" waits for a crit, "Off" hits at full charge. Auto jump jumps for the crit.
-- Note: aura is against the rules on most servers. Use it in singleplayer.
local Create = Services.InstanceService.Create
local ps, es, items, act, cam = Services.PlayerService, Services.EntityService, Services.ItemService, Services.ActionService,
  Services.CameraService
local ACCENT = Color3.fromHex("#3DDC84")

local cfg = Services.StorageService.Get("auto_attack", {
  mode = "Crosshair", crit = "Smart", jump = true, mace = true, aim = false, range = 3.5,
  monsters = true, players = false, animals = false,
})
local function save() Services.StorageService.Set("auto_attack", cfg) end
local on = false

-- ---------------------------------------------------------------- window
local gui = Create("LocalGui")
gui.Name = "AutoAttack"
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(170, 212)
win.Position = UDim2.new(1, -180, 0, 40)
win.BackgroundColor = Color3.fromRGB(20, 24, 33)
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.6
local list = Create("Frame", win)
list.Position = UDim2.fromOffset(6, 4)
list.Size = UDim2.new(1, -12, 1, -8)
list.BackgroundTransparency = 1
list.BorderSize = 0
Create("ListLayout", list).Padding = UDim.new(0, 3)
local order = 0
local function add(cls, h, props)
  order = order + 1
  local o = Create(cls, list)
  o.Size = UDim2.new(1, 0, 0, h)
  o.LayoutOrder = order
  for k, v in pairs(props or {}) do o[k] = v end
  return o
end
local title = add("TextLabel", 12, { Text = "Auto attack (G): off", TextColor = ACCENT, TextXAlignment = Enum.TextXAlignment.Left })
local onToggle = add("Toggle", 14, { Text = "Enabled" })
onToggle.Toggled:Connect(function(v) on = v end)
local mode = add("Dropdown", 16, { Options = { "Crosshair", "Aura" }, Selected = cfg.mode })
mode.SelectionChanged:Connect(function(v) cfg.mode = v save() end)
local crit = add("Dropdown", 16, { Options = { "Smart", "Crits only", "Off" }, Selected = cfg.crit })
crit.SelectionChanged:Connect(function(v) cfg.crit = v save() end)
for _, opt in ipairs({ { "jump", "Auto jump for crits" }, { "mace", "Mace smash" }, { "aim", "Aim at target (aura)" },
                       { "monsters", "Target: monsters" }, { "players", "Target: players" }, { "animals", "Target: animals" } }) do
  local t = add("Toggle", 14, { Text = opt[2] })
  t.Value = cfg[opt[1]]
  t.Toggled:Connect(function(v) cfg[opt[1]] = v save() end)
end
local range = add("Slider", 22, { Text = "Aura range", Min = 2, Max = 6, Step = 0.5, Value = cfg.range })
range.ValueChanged:Connect(function(v) cfg.range = v save() end)

local function setOn(v)
  on = v
  onToggle.Value = v
  title.Text = "Auto attack (G): " .. (v and "ON" or "off")
  Services.ChatService.ActionBar(title.Text)
  if not v and cam.IsTracking() then cam.StopTracking() end
end
Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() setOn(not on) end })

-- ---------------------------------------------------------------- target
local function wanted(e)
  if not e or e.Ghost or (e.Health and e.Health <= 0) then return false end
  local t = e.TypeName
  return (t == "Monster" and cfg.monsters) or (t == "Player" and cfg.players) or (t == "Animal" and cfg.animals)
end

local function findTarget()
  if cfg.mode == "Crosshair" then
    local e = es.GetTarget()
    return wanted(e) and e or nil
  end
  local best, bestD
  for _, e in es.GetEntities({ range = cfg.range }) do
    if wanted(e) and e.Name ~= ps.GetName() and (not bestD or e.Distance < bestD) then best, bestD = e, e.Distance end
  end
  return best
end

local tracked
local function hit(target)
  if cfg.mode == "Aura" then target:Attack() else items.Hit() end
end

-- ---------------------------------------------------------------- loop
while true do
  local target = on and ps.InGame() and findTarget() or nil
  -- Aim: follow the target smoothly while it is the current one, stop when there is none.
  if cfg.mode == "Aura" and cfg.aim and target then
    if tracked ~= target.Id then tracked = target.Id cam.Track(target, 1, true) end
  elseif tracked then
    tracked = nil
    cam.StopTracking()
  end
  if target then
    if cfg.mace and ps.MacePossible() then
      hit(target)
    elseif cfg.crit == "Off" then
      if items.GetAttackCharge() >= 0.95 then hit(target) end
    else
      local ready = items.GetAttackCharge() > 0.9
      local inFluid = ps.IsInWater() or ps.IsInLava() or ps.IsClimbing()
      if cfg.jump and ready and ps.IsOnGround() and not inFluid then
        act.Jump()                                   -- jump, the crit comes while falling
      elseif cfg.crit == "Crits only" then
        if ps.CritPossible() then hit(target) end
      else
        -- Smart: hit while falling (crit), or right away when no crit can come (water, ladder, flying...).
        local c = ps.GetCritState()
        local noCrit = c.InWater or c.InLava or c.Climbing or c.InWeb or c.Levitation or c.Flying or c.Gliding or c.Riding
        if ready and (noCrit or ps.CritPossible() or (c.OnGround and not cfg.jump)) then hit(target) end
      end
    end
  end
  waitTicks(1)
end
