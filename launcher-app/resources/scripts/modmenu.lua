-- modmenu.lua: a Meteor-style click GUI written in Lua. Insert (or /menu in chat) opens it.
--   Left click a module = on / off.  Right click = its settings (and its key bind).  Drag a column by its header.
--   Enabled modules are listed in the top-right corner. Everything is saved between games (StorageService).
-- Add your own module: copy one of the module{...} blocks below. onEnable / onDisable / onTick(m) / onChange(m, id).
-- Note: many of these modules are against the rules on servers. Use them in singleplayer.
local Create = Services.InstanceService.Create
local ps, es, items, cam, render, act, bbs = Services.PlayerService, Services.EntityService, Services.ItemService,
  Services.CameraService, Services.RenderService, Services.ActionService, Services.BillboardService
local store = Services.StorageService

local ACCENT = Color3.fromHex("#3DDC84")
local BG, BG2, ON_BG = Color3.fromRGB(18, 21, 29), Color3.fromRGB(26, 31, 43), Color3.fromRGB(31, 92, 62)
local TEXT, DIM = Color3.fromRGB(232, 235, 242), Color3.fromRGB(139, 147, 167)
local CATEGORIES = { "Combat", "Movement", "Render", "World", "Player" }
local COL_W, ROW_H = 104, 13

local saved = store.Get("modmenu", { modules = {}, columns = {} })
saved.modules = saved.modules or {}
saved.columns = saved.columns or {}
local function save() store.Set("modmenu", saved) end

local modules, byCat = {}, {}
for _, c in ipairs(CATEGORIES) do byCat[c] = {} end

-- ---------------------------------------------------------------- module definition
local function module(def)
  def.enabled = false
  def.values = {}
  local s = saved.modules[def.name] or {}
  for _, set in ipairs(def.settings or {}) do
    local v = s.values and s.values[set.id]
    if v == nil then v = set.default end
    def.values[set.id] = v
  end
  def.key = s.key
  def.wantOn = s.on
  modules[#modules + 1] = def
  table.insert(byCat[def.cat], def)
  return def
end

local function persist(m)
  saved.modules[m.name] = { on = m.enabled, key = m.key, values = m.values }
  save()
end

-- ================================================================ COMBAT
local function wanted(m, e)
  if not e or e.Ghost or (e.Health and e.Health <= 0) or e.Name == ps.GetName() then return false end
  local t = e.TypeName
  return (t == "Monster" and m.values.monsters) or (t == "Player" and m.values.players) or (t == "Animal" and m.values.animals)
end

-- Distance from the eyes to the closest point of the entity's box (what the server checks), not to its feet.
local function reachTo(e, eye)
  local bb = e.BoundingBox
  if not bb then return e.Distance end
  local function clamp(v, lo, hi) return v < lo and lo or (v > hi and hi or v) end
  local p = Vector3.new(clamp(eye.X, bb.Min.X, bb.Max.X), clamp(eye.Y, bb.Min.Y, bb.Max.Y), clamp(eye.Z, bb.Min.Z, bb.Max.Z))
  return (p - eye).Magnitude, p
end
local function anglesTo(eye, p)
  local d = p - eye
  local yaw = math.deg(math.atan2(-d.X, d.Z))
  local pitch = -math.deg(math.atan2(d.Y, math.sqrt(d.X * d.X + d.Z * d.Z)))
  return yaw, pitch
end
local packets = Services.PacketService
local critsOn = false
local function critsModule() return critsOn end

-- Packet crit: two tiny position packets make the server think we are falling (no real jump).
local function packetCrit()
  local c = ps.GetCritState()
  if not c.OnGround or c.InWater or c.InLava or c.Climbing or c.Riding then return false end
  local p = ps.GetPosition()
  packets.Send("position", p.X, p.Y + 0.0625, p.Z, false)
  packets.Send("position", p.X, p.Y, p.Z, false)
  return true
end

module({
  name = "KillAura", cat = "Combat", desc = "Hits the best target in reach with packets",
  settings = {
    { id = "range", type = "slider", text = "Reach", min = 2, max = 6, step = 0.1, default = 3.0 },
    { id = "priority", type = "dropdown", text = "Priority", options = { "Distance", "Health", "Angle" }, default = "Distance" },
    { id = "rotate", type = "dropdown", text = "Rotate", options = { "Silent", "Camera", "None" }, default = "Silent" },
    { id = "crits", type = "dropdown", text = "Crits", options = { "Packet", "Jump", "Off" }, default = "Packet" },
    { id = "charge", type = "slider", text = "Charge", min = 0.5, max = 1, step = 0.05, default = 0.92 },
    { id = "monsters", type = "toggle", text = "Monsters", default = true },
    { id = "players", type = "toggle", text = "Players", default = false },
    { id = "animals", type = "toggle", text = "Animals", default = false },
  },
  onDisable = function(m) if m.tracked then cam.StopTracking() m.tracked = nil end end,
  onTick = function(m)
    local v = m.values
    local eye = ps.GetPosition() + Vector3.new(0, 1.62, 0)
    local myYaw = cam.GetRotation()
    local best, bestScore, bestPoint
    for _, e in es.GetEntities({ range = v.range + 3 }) do
      if wanted(m, e) then
        local reach, point = reachTo(e, eye)
        if reach <= v.range then
          local score
          if v.priority == "Health" then score = e.Health or 0
          elseif v.priority == "Angle" then score = math.abs(((anglesTo(eye, point) - myYaw) + 540) % 360 - 180)
          else score = reach end
          if not bestScore or score < bestScore then best, bestScore, bestPoint = e, score, point end
        end
      end
    end
    if v.rotate == "Camera" and best and m.tracked ~= best.Id then m.tracked = best.Id cam.Track(best, 1, true) end
    if (not best or v.rotate ~= "Camera") and m.tracked then cam.StopTracking() m.tracked = nil end
    if not best then return end

    local charge = items.GetAttackCharge()
    local mace = ps.MacePossible()
    if not mace and charge < v.charge then
      -- Jump crits: jump just before the attack is charged, so the hit lands while falling.
      if v.crits == "Jump" and ps.IsOnGround() and charge > v.charge - 0.35 then act.Jump() end
      return
    end
    if v.crits == "Jump" and not mace then
      local c = ps.GetCritState()
      -- rising after a jump: wait for the fall (at most ~8 ticks); on the ground: jump first
      if c.OnGround and not c.InWater and not c.Climbing then act.Jump() return end
      if not c.OnGround and c.VelocityY > -0.08 and not c.InWater and not c.Climbing and not c.Flying then return end
    end
    if v.rotate == "Silent" then
      local yaw, pitch = anglesTo(eye, bestPoint)
      packets.Send("rotation", yaw, pitch)
    end
    local c = ps.GetCritState()
    local wasSprinting = c.Sprinting
    if wasSprinting and v.crits ~= "Off" then packets.Send("stop_sprinting") end
    if v.crits == "Packet" and not mace and not critsModule() then packetCrit() end
    best:Attack()
    if wasSprinting and v.crits ~= "Off" then packets.Send("start_sprinting") end
  end,
})

module({
  name = "Criticals", cat = "Combat", desc = "Every hit is a critical (packets, no jumping)",
  onEnable = function() critsOn = true ps.SetCriticals(true) end,
  onDisable = function() critsOn = false ps.SetCriticals(false) end,
})

module({
  name = "Hitboxes", cat = "Combat", desc = "Bigger crosshair hitboxes (client only)",
  settings = {
    { id = "size", type = "slider", text = "Size", min = 1, max = 5, step = 0.25, default = 2 },
    { id = "show", type = "toggle", text = "Show outlines", default = false },
    { id = "monsters", type = "toggle", text = "Monsters", default = true },
    { id = "players", type = "toggle", text = "Players", default = true },
    { id = "animals", type = "toggle", text = "Animals", default = false },
  },
  onDisable = function() es.ResetData("All", Enum.DataType.Hitbox) end,
  onTick = function(m)
    if Services.RunService.GetTick() % 10 ~= 0 then return end
    local s = m.values.size
    for _, e in es.GetEntities({ range = 48, ignoretypenames = { "Item", "Experience", "Projectile", "Other", "Vehicle" } }) do
      if wanted(m, e) then
        e.Hitbox.Size = Vector3.new(s, s, s)
        e.Hitbox.Visible = m.values.show
      elseif e.Hitbox.IsModified then
        e.Hitbox.ResetSize()
        e.Hitbox.Visible = false
      end
    end
  end,
})

-- ================================================================ MOVEMENT
module({
  name = "Speed", cat = "Movement", desc = "Move faster",
  settings = {
    { id = "mode", type = "dropdown", text = "Mode", options = { "Attribute", "Velocity", "CFrame", "Effect", "Strafe" }, default = "Velocity" },
    { id = "value", type = "slider", text = "Speed", min = 1, max = 5, step = 0.25, default = 2 },
  },
  onEnable = function(m) ps.SetSpeedMode(Enum.SpeedMode[m.values.mode], m.values.value) end,
  onChange = function(m) ps.SetSpeedMode(Enum.SpeedMode[m.values.mode], m.values.value) end,
  onDisable = function() ps.SetSpeedMode(nil) end,
})

module({
  name = "Flight", cat = "Movement", desc = "Fly in survival",
  settings = {
    { id = "mode", type = "dropdown", text = "Mode", options = { "Creative", "Velocity", "CFrame", "Glide", "Jetpack" }, default = "Creative" },
    { id = "value", type = "slider", text = "Speed", min = 0.5, max = 5, step = 0.25, default = 1 },
  },
  onEnable = function(m) ps.SetFlyMode(Enum.FlyMode[m.values.mode], m.values.value) end,
  onChange = function(m) ps.SetFlyMode(Enum.FlyMode[m.values.mode], m.values.value) end,
  onDisable = function() ps.SetFlyMode(nil) end,
})

module({ name = "NoFall", cat = "Movement", desc = "No fall damage",
  onEnable = function() ps.SetNoFall(true) end, onDisable = function() ps.SetNoFall(false) end })
module({ name = "AutoSprint", cat = "Movement", desc = "Always sprint",
  onEnable = function() ps.SetAutoSprint(true) end, onDisable = function() ps.SetAutoSprint(false) end })

module({
  name = "Step", cat = "Movement", desc = "Walk up full blocks",
  settings = { { id = "height", type = "slider", text = "Height", min = 1, max = 3, step = 0.5, default = 1 } },
  onEnable = function(m) ps.SetStepHeight(m.values.height) end,
  onChange = function(m) ps.SetStepHeight(m.values.height) end,
  onDisable = function() ps.SetStepHeight(nil) end,
})

module({
  name = "HighJump", cat = "Movement", desc = "Jump higher",
  settings = { { id = "power", type = "slider", text = "Power", min = 0.5, max = 3, step = 0.1, default = 1 } },
  onEnable = function(m) ps.SetJumpPower(0.42 * (1 + m.values.power)) end,
  onChange = function(m) ps.SetJumpPower(0.42 * (1 + m.values.power)) end,
  onDisable = function() ps.SetJumpPower(nil) end,
})

-- ================================================================ RENDER
module({ name = "Fullbright", cat = "Render", desc = "Full brightness everywhere",
  onEnable = function() render.SetFullbright(true) end, onDisable = function() render.SetFullbright(false) end })

module({
  name = "Xray", cat = "Render", desc = "See ores through walls",
  settings = { { id = "alpha", type = "slider", text = "Rest of the world", min = 0.5, max = 1, step = 0.05, default = 1 } },
  onEnable = function(m) render.SetXray(true, { transparency = m.values.alpha }) end,
  onChange = function(m) render.SetXray(true, { transparency = m.values.alpha }) end,
  onDisable = function() render.SetXray(false) end,
})

-- ESP is the esplib addon: boxes and tracers are drawn every frame, so they never lag.
local ESP = require("esplib")
module({
  name = "ESP", cat = "Render", desc = "Boxes, tracers, names and health through walls",
  settings = {
    { id = "range", type = "slider", text = "Range", min = 8, max = 128, step = 8, default = 64 },
    { id = "box", type = "toggle", text = "Box", default = true },
    { id = "fill", type = "toggle", text = "Filled box", default = false },
    { id = "health", type = "toggle", text = "Health bar", default = true },
    { id = "tracer", type = "toggle", text = "Tracers", default = false },
    { id = "monsters", type = "toggle", text = "Monsters", default = true },
    { id = "players", type = "toggle", text = "Players", default = true },
    { id = "animals", type = "toggle", text = "Animals", default = false },
    { id = "items", type = "toggle", text = "Items", default = false },
  },
  onEnable = function(m)
    m.esp = ESP.new({
      Boxes = m.values.box, Tracers = m.values.tracer, Health = m.values.health, Names = true,
      MaxDistance = m.values.range, FillTransparency = m.values.fill and 0.8 or 1,
      Filter = function(e) return wanted(m, e) or (m.values.items and e.TypeName == "Item") end,
    }):Start()
  end,
  onDisable = function(m) if m.esp then m.esp:Stop() m.esp = nil end end,
  onChange = function(m) if m.esp then m.esp:Stop() m.esp = nil end if m.enabled then m.onEnable(m) end end,
})

module({
  name = "Freecam", cat = "Render", desc = "Fly the camera, the player stays",
  settings = { { id = "speed", type = "slider", text = "Speed", min = 0.5, max = 5, step = 0.25, default = 1 } },
  onEnable = function(m) cam.SetFreecam(true, m.values.speed) end,
  onChange = function(m) cam.SetFreecam(true, m.values.speed) end,
  onDisable = function() cam.SetFreecam(false) end,
})
module({
  name = "Zoom", cat = "Render", desc = "Zoom in without changing the FOV",
  settings = { { id = "zoom", type = "slider", text = "Zoom", min = 1.5, max = 10, step = 0.5, default = 4 } },
  onEnable = function(m) cam.SetZoom(m.values.zoom) end,
  onChange = function(m) cam.SetZoom(m.values.zoom) end,
  onDisable = function() cam.SetZoom(1) end,
})
module({ name = "Freelook", cat = "Render", desc = "Look around without turning",
  onEnable = function() cam.SetFreelook(true) end, onDisable = function() cam.SetFreelook(false) end })
module({ name = "NoHurtCam", cat = "Render", desc = "No camera shake when hit",
  onEnable = function() cam.SetNoHurtCam(true) end, onDisable = function() cam.SetNoHurtCam(false) end })
module({ name = "NoBob", cat = "Render", desc = "No view bobbing",
  onEnable = function() cam.SetViewBobbing(false) end, onDisable = function() cam.SetViewBobbing(true) end })

-- ================================================================ WORLD
module({
  name = "AutoTool", cat = "World", desc = "Best tool while mining",
  onTick = function(m)
    if not Services.UserInputService.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) then m.last = nil return end
    local b = Services.Blocks.GetTargetBlock()
    if not b or b.Air then return end
    local k = b.X .. "," .. b.Y .. "," .. b.Z
    if k == m.last then return end
    m.last = k
    local best, bestSpeed = nil, 1
    for _, it in items.GetItems() do
      if not it.Empty and it.Slot <= 36 and not (it.Durability and it.Durability <= 3) then
        local speed, drops = items.GetMiningSpeed(it, b)
        if b.RequiresTool and not drops then speed = 0 end
        if speed > bestSpeed then best, bestSpeed = it, speed end
      end
    end
    if best and best.Slot ~= items.GetSelectedSlot() then best:Select() end
  end,
})

module({
  name = "Reach", cat = "World", desc = "Longer block and entity reach",
  settings = { { id = "reach", type = "slider", text = "Reach", min = 3, max = 8, step = 0.5, default = 5 } },
  onEnable = function(m) ps.SetReach(m.values.reach) end,
  onChange = function(m) ps.SetReach(m.values.reach) end,
  onDisable = function() ps.SetReach(nil) end,
})

-- ================================================================ PLAYER
module({
  name = "AutoEat", cat = "Player", desc = "Eats when hungry",
  settings = { { id = "below", type = "slider", text = "Hunger below", min = 4, max = 19, step = 1, default = 14 } },
  onTick = function(m)
    if m.eating or ps.GetHunger() >= m.values.below or not items.HasItem(Enum.ItemKind.Food) then return end
    m.eating = true
    spawn(function()
      local slot = items.GetSelectedSlot()
      local food = items.FindItem(Enum.ItemKind.Food)
      local before = items.CountItem(food.Id)
      items.InteractStart(food.Id)
      local t = 0
      while items.CountItem(food.Id) >= before and t < 60 do waitTicks(1) t = t + 1 end
      items.InteractStop()
      items.SelectSlot(slot)
      m.eating = false
    end)
  end,
})

module({
  name = "HealthHud", cat = "Player", desc = "Health, armor and effects on the HUD",
  onDisable = function() for i = 0, 8 do Services.HudService.Remove("mm_hp" .. i) end end,
  onTick = function()
    if Services.RunService.GetTick() % 10 ~= 0 then return end
    local h = ps.GetHealthStats()
    local hud = Services.HudService
    hud.SetText("mm_hp0", string.format("HP %.1f/%.0f  +%.0f  armor %d  food %d", h.Health, h.MaxHealth, h.Absorption or 0,
      h.Armor or 0, h.Hunger), 4, 4, h.Health < 8 and Color3.fromRGB(255, 93, 108) or TEXT)
    local effects = Services.EffectService.GetEffects()
    for i = 1, 8 do
      local e = effects[i]
      if e then
        hud.SetText("mm_hp" .. i, string.format("%s %d  %s", e.Name, e.Level, e.Infinite and "∞" or (math.floor(e.Duration) .. "s")),
          4, 4 + i * 10, e.Beneficial and Color3.fromRGB(124, 255, 178) or Color3.fromRGB(255, 160, 120))
      else hud.Remove("mm_hp" .. i) end
    end
  end,
})

-- ---------------------------------------------------------------- enabling
local refreshArray
local function setEnabled(m, on)
  if m.enabled == on then return end
  m.enabled = on
  local fn = on and m.onEnable or m.onDisable
  if fn then local ok, err = pcall(fn, m) if not ok then warn(m.name .. ": " .. tostring(err)) end end
  if m.row then
    m.row.BackgroundColor = on and ON_BG or BG2
    m.row.TextColor = on and ACCENT or TEXT
  end
  persist(m)
  refreshArray()
end

local function bindKey(m, keyName)
  if m.bind then m.bind:Delete() m.bind = nil end
  m.key = (keyName and keyName ~= "") and keyName:upper() or nil
  if m.key then
    local ok, b = pcall(Services.BindService.CreateBind, { bind = m.key, bindstart = function() setEnabled(m, not m.enabled) end })
    if ok then m.bind = b else Services.NotificationService.Notify("Mod menu", "Unknown key: " .. m.key) m.key = nil end
  end
  persist(m)
end

-- ---------------------------------------------------------------- active module list (top right)
local hudGui = Create("LocalGui")
hudGui.Name = "ModMenuArray"
local arrayLabels = {}
refreshArray = function()
  local on = {}
  for _, m in ipairs(modules) do if m.enabled then on[#on + 1] = m.name end end
  table.sort(on, function(a, b) return #a > #b end)
  for i = 1, math.max(#on, #arrayLabels) do
    local l = arrayLabels[i]
    if not l then
      l = Create("TextLabel", hudGui)
      l.AnchorPoint = Vector2.new(1, 0)
      l.Position = UDim2.new(1, -3, 0, 2 + (i - 1) * 10)
      l.Size = UDim2.fromOffset(110, 10)
      l.TextXAlignment = Enum.TextXAlignment.Right
      l.TextColor = ACCENT
      arrayLabels[i] = l
    end
    l.Text = on[i] or ""
  end
end

-- ---------------------------------------------------------------- click GUI
local gui = Create("LocalGui")
gui.Name = "ModMenu"
gui.Enabled = false

local columns = {}
local function layoutColumn(col)
  local h = 16
  for _, c in ipairs(col.items) do if c.Visible then h = h + c.Size.Y.Offset + 1 end end
  col.frame.Size = UDim2.fromOffset(COL_W, h + 3)
end

local function addSetting(col, m, set, order)
  local o
  if set.type == "toggle" then
    o = Create("Toggle", col.frame)
    o.Size = UDim2.new(1, 0, 0, 12)
    o.Text = set.text
    o.Value = m.values[set.id]
    o.Toggled:Connect(function(v) m.values[set.id] = v persist(m) if m.enabled and m.onChange then pcall(m.onChange, m, set.id) end end)
  elseif set.type == "slider" then
    o = Create("Slider", col.frame)
    o.Size = UDim2.new(1, 0, 0, 20)
    o.Text = set.text
    o.Min, o.Max, o.Step, o.Value = set.min, set.max, set.step, m.values[set.id]
    o.ValueChanged:Connect(function(v) m.values[set.id] = v persist(m) if m.enabled and m.onChange then pcall(m.onChange, m, set.id) end end)
  elseif set.type == "dropdown" then
    o = Create("Dropdown", col.frame)
    o.Size = UDim2.new(1, 0, 0, 13)
    o.Options = set.options
    o.Selected = m.values[set.id]
    o.SelectionChanged:Connect(function(v) m.values[set.id] = v persist(m) if m.enabled and m.onChange then pcall(m.onChange, m, set.id) end end)
  elseif set.type == "key" then
    o = Create("TextBox", col.frame)
    o.Size = UDim2.new(1, 0, 0, 13)
    o.PlaceholderText = "Bind: type a key, Enter"
    o.Text = m.key or ""
    o.FocusLost:Connect(function(enter) if enter then bindKey(m, o.Text) o.Text = m.key or "" end end)
  end
  o.LayoutOrder = order
  o.Visible = false
  col.items[#col.items + 1] = o
  return o
end

for ci, cat in ipairs(CATEGORIES) do
  local frame = Create("Frame", gui)
  local pos = saved.columns[cat]
  frame.Position = pos and UDim2.fromOffset(pos[1], pos[2]) or UDim2.fromOffset(8 + (ci - 1) * (COL_W + 6), 24)
  frame.BackgroundColor = BG
  frame.Draggable = true
  Create("Corner", frame).CornerRadius = UDim.new(0, 5)
  local stroke = Create("Stroke", frame)
  stroke.Color, stroke.Transparency = ACCENT, 0.55
  local pad = Create("Padding", frame)
  pad.PaddingLeft, pad.PaddingRight, pad.PaddingTop = UDim.new(0, 4), UDim.new(0, 4), UDim.new(0, 2)
  local layout = Create("ListLayout", frame)
  layout.Padding = UDim.new(0, 1)
  local header = Create("TextLabel", frame)
  header.Size = UDim2.new(1, 0, 0, 14)
  header.Text = cat
  header.TextColor = ACCENT
  header.LayoutOrder = 0
  local col = { frame = frame, items = {} }
  columns[cat] = col
  frame.DragEnded:Connect(function()
    saved.columns[cat] = { frame.Position.X.Offset, frame.Position.Y.Offset }
    save()
  end)

  for mi, m in ipairs(byCat[cat]) do
    local row = Create("TextButton", frame)
    row.Size = UDim2.new(1, 0, 0, ROW_H)
    row.Text = m.name
    row.TextXAlignment = Enum.TextXAlignment.Left
    row.BackgroundColor = BG2
    row.LayoutOrder = mi * 100
    Create("Corner", row).CornerRadius = UDim.new(0, 3)
    m.row = row
    col.items[#col.items + 1] = row
    local settingRows = {}
    local desc = Create("TextLabel", frame)
    desc.Size = UDim2.new(1, 0, 0, 10)
    desc.Text = m.desc or ""
    desc.TextColor = DIM
    desc.TextXAlignment = Enum.TextXAlignment.Left
    desc.LayoutOrder = mi * 100 + 1
    desc.Visible = false
    col.items[#col.items + 1] = desc
    settingRows[1] = desc
    local all = {}
    for _, s in ipairs(m.settings or {}) do all[#all + 1] = s end
    all[#all + 1] = { id = "_key", type = "key" }
    for si, set in ipairs(all) do settingRows[#settingRows + 1] = addSetting(col, m, set, mi * 100 + 1 + si) end
    row.MouseButton1Click:Connect(function() setEnabled(m, not m.enabled) end)
    row.MouseButton2Click:Connect(function()
      local show = not settingRows[1].Visible
      for _, r in ipairs(settingRows) do r.Visible = show end
      row.Text = (show and "▾ " or "") .. m.name
      layoutColumn(col)
    end)
  end
  layoutColumn(col)
end

-- ---------------------------------------------------------------- open / close
local function setOpen(open)
  gui.Enabled = open
  if open then Services.CursorService.Unlock() else Services.CursorService.Lock() end
end
Services.BindService.CreateBind({ bind = Enum.KeyCode.Insert, bindstart = function() setOpen(not gui.Enabled) end })
Services.CursorService.Locked:Connect(function() gui.Enabled = false end)
Services.ChatService.CreateCommand("menu", function() setOpen(true) end, "Open the mod menu")

-- restore modules and binds from the last game
for _, m in ipairs(modules) do
  if m.key then bindKey(m, m.key) end
  if m.wantOn then setEnabled(m, true) end
end
refreshArray()
Services.NotificationService.Notify({ title = "Mod menu", text = "Insert or /menu opens it" })

-- ---------------------------------------------------------------- tick loop
while true do
  if ps.InGame() then
    for _, m in ipairs(modules) do
      if m.enabled and m.onTick then
        local ok, err = pcall(m.onTick, m)
        if not ok then warn(m.name .. ": " .. tostring(err)) setEnabled(m, false) end
      end
    end
  end
  waitTicks(1)
end
