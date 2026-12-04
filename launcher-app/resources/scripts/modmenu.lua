-- modmenu.lua: a Meteor-style client written in Lua. Insert (or /menu in chat) opens the menu.
--   One window: categories on the left, modules in the middle, the chosen module's settings on the right.
--   Left click a module = on / off. Right click (or ›) = its settings and key bind (click Bind, press a key).
--   The search box finds a module in every category. "Active" lists what is on, "Settings" sets up the menu itself.
--   Enabled modules are listed in the top-right corner. Everything is saved between games (StorageService).
-- Add your own module: copy one of the module{...} blocks below. onEnable / onDisable / onTick(m) / onChange(m, id).
-- Modules marked "(addon)" come from popular Meteor addons.
-- Note: many of these modules are against the rules on servers. Use them in singleplayer or where they are allowed.
local Create = Services.InstanceService.Create
local ps, es, items, inv, cam, render, act, bbs = Services.PlayerService, Services.EntityService, Services.ItemService,
  Services.InventoryService, Services.CameraService, Services.RenderService, Services.ActionService, Services.BillboardService
local blocks, chat, uis, run, notify = Services.Blocks, Services.ChatService, Services.UserInputService, Services.RunService,
  Services.NotificationService
local store = Services.StorageService

local ACCENT = Color3.fromHex("#3DDC84")
local BG, BG2, ON_BG = Color3.fromRGB(18, 21, 29), Color3.fromRGB(26, 31, 43), Color3.fromRGB(31, 92, 62)
local TEXT, DIM = Color3.fromRGB(232, 235, 242), Color3.fromRGB(139, 147, 167)
local CATEGORIES = { "Combat", "Player", "Movement", "Render", "World", "Misc" }

local saved = store.Get("modmenu", { modules = {}, columns = {}, folded = {} })
saved.modules = saved.modules or {}
saved.columns = saved.columns or {}
saved.folded = saved.folded or {}
local function save() store.Set("modmenu", saved) end

local modules, byCat, byName = {}, {}, {}
for _, c in ipairs(CATEGORIES) do byCat[c] = {} end

-- ---------------------------------------------------------------- helpers
local function every(n) return run.GetTick() % n == 0 end
local function eye() return ps.GetPosition() + Vector3.new(0, 1.62, 0) end
local function say(text) notify.Notify({ title = "Mod menu", text = text }) end
local function lookVector()
  local yaw, pitch = cam.GetRotation()
  local ry, rp = math.rad(yaw), math.rad(pitch)
  return Vector3.new(-math.sin(ry) * math.cos(rp), -math.sin(rp), math.cos(ry) * math.cos(rp))
end
local function flatLook()
  local yaw = cam.GetRotation()
  local ry = math.rad(yaw)
  return Vector3.new(-math.sin(ry), 0, math.cos(ry))
end
local function feet()
  local p = ps.GetPosition()
  return math.floor(p.X), math.floor(p.Y + 0.01), math.floor(p.Z)
end
local function isAir(x, y, z)
  local b = blocks.GetBlock(x, y, z)
  return b == nil or b.Air or b.Id == "minecraft:water" or b.Id == "minecraft:lava"
end
local function movingKeys()
  return uis.IsKeyDown(Enum.KeyCode.W) or uis.IsKeyDown(Enum.KeyCode.A) or uis.IsKeyDown(Enum.KeyCode.S) or uis.IsKeyDown(Enum.KeyCode.D)
end
-- Puts an item from the hotbar in the hand, runs fn, then goes back to the old slot.
local function withItem(q, fn)
  local it = items.FindItem(q)
  if not it or it.Slot > 9 then
    it = inv.EquipItem(q)
    if not it then return false end
  end
  local old = items.GetSelectedSlot()
  if it.Slot ~= old then items.SelectSlot(it.Slot) end
  local ok, a, b = pcall(fn, it)
  if items.GetSelectedSlot() ~= old then items.SelectSlot(old) end
  if not ok then error(a, 0) end
  return a, b
end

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
  byName[def.name] = def
  table.insert(byCat[def.cat], def)
  return def
end

local function persist(m)
  saved.modules[m.name] = { on = m.enabled, key = m.key, values = m.values }
  save()
end
local setEnabled

-- ================================================================ COMBAT
local function wanted(m, e)
  if not e or e.Ghost or (e.Health and e.Health <= 0) or e.Name == ps.GetName() then return false end
  local t = e.TypeName
  return (t == "Monster" and m.values.monsters) or (t == "Player" and m.values.players) or (t == "Animal" and m.values.animals)
end
local TARGETS = {
  { id = "monsters", type = "toggle", text = "Monsters", default = true },
  { id = "players", type = "toggle", text = "Players", default = false },
  { id = "animals", type = "toggle", text = "Animals", default = false },
}
local function withTargets(list)
  for _, t in ipairs(TARGETS) do list[#list + 1] = { id = t.id, type = t.type, text = t.text, default = t.default } end
  return list
end

-- Distance from the eyes to the closest point of the entity's box (what the server checks), not to its feet.
local function reachTo(e, from)
  local bb = e.BoundingBox
  if not bb then return e.Distance end
  local function clamp(v, lo, hi) return v < lo and lo or (v > hi and hi or v) end
  local p = Vector3.new(clamp(from.X, bb.Min.X, bb.Max.X), clamp(from.Y, bb.Min.Y, bb.Max.Y), clamp(from.Z, bb.Min.Z, bb.Max.Z))
  return (p - from).Magnitude, p
end
local function anglesTo(from, p)
  local d = p - from
  local yaw = math.deg(math.atan2(-d.X, d.Z))
  local pitch = -math.deg(math.atan2(d.Y, math.sqrt(d.X * d.X + d.Z * d.Z)))
  return yaw, pitch
end
local function angleDiff(a, b) return math.abs(((a - b) + 540) % 360 - 180) end
local packets = Services.PacketService
local critsOn = false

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
  settings = withTargets({
    { id = "range", type = "slider", text = "Reach", min = 2, max = 6, step = 0.1, default = 3.0 },
    { id = "priority", type = "dropdown", text = "Priority", options = { "Distance", "Health", "Angle" }, default = "Distance" },
    { id = "rotate", type = "dropdown", text = "Rotate", options = { "Silent", "Camera", "None" }, default = "Silent" },
    { id = "crits", type = "dropdown", text = "Crits", options = { "Packet", "Jump", "Off" }, default = "Packet" },
    { id = "charge", type = "slider", text = "Charge", min = 0.5, max = 1, step = 0.05, default = 0.92 },
  }),
  onDisable = function(m) if m.tracked then cam.StopTracking() m.tracked = nil end end,
  onTick = function(m)
    local v = m.values
    local from = eye()
    local myYaw = cam.GetRotation()
    local best, bestScore, bestPoint
    for _, e in es.GetEntities({ range = v.range + 3 }) do
      if wanted(m, e) then
        local reach, point = reachTo(e, from)
        if reach <= v.range then
          local score
          if v.priority == "Health" then score = e.Health or 0
          elseif v.priority == "Angle" then score = angleDiff(anglesTo(from, point), myYaw)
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
      if c.OnGround and not c.InWater and not c.Climbing then act.Jump() return end
      if not c.OnGround and c.VelocityY > -0.08 and not c.InWater and not c.Climbing and not c.Flying then return end
    end
    if v.rotate == "Silent" then
      local yaw, pitch = anglesTo(from, bestPoint)
      packets.Send("rotation", yaw, pitch)
    end
    local c = ps.GetCritState()
    local wasSprinting = c.Sprinting
    if wasSprinting and v.crits ~= "Off" then packets.Send("stop_sprinting") end
    if v.crits == "Packet" and not mace and not critsOn then packetCrit() end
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
  name = "TriggerBot", cat = "Combat", desc = "Hits what is under the crosshair when charged",
  settings = withTargets({ { id = "charge", type = "slider", text = "Charge", min = 0.5, max = 1, step = 0.05, default = 0.95 } }),
  onTick = function(m)
    if uis.GetOpenScreen() ~= nil and uis.GetOpenScreen() ~= "lua" then return end
    local e = ps.GetTargetEntity()
    if e and wanted(m, e) and (items.GetAttackCharge() >= m.values.charge or ps.MacePossible()) then e:Attack() end
  end,
})

module({
  name = "AimAssist", cat = "Combat", desc = "Turns the camera smoothly to the nearest target",
  settings = withTargets({
    { id = "range", type = "slider", text = "Range", min = 3, max = 12, step = 0.5, default = 6 },
    { id = "fov", type = "slider", text = "FOV", min = 20, max = 360, step = 10, default = 90 },
    { id = "speed", type = "slider", text = "Speed", min = 0.2, max = 3, step = 0.1, default = 0.8 },
  }),
  onDisable = function(m) if m.tracked then cam.StopTracking() m.tracked = nil end end,
  onTick = function(m)
    if not every(2) then return end
    local v, from, myYaw = m.values, eye(), cam.GetRotation()
    local best, bestD
    for _, e in es.GetEntities({ range = v.range }) do
      if wanted(m, e) then
        local d = reachTo(e, from)
        if angleDiff(anglesTo(from, e.Position + Vector3.new(0, 1, 0)), myYaw) <= v.fov / 2 and (not bestD or d < bestD) then best, bestD = e, d end
      end
    end
    if best and m.tracked ~= best.Id then m.tracked = best.Id cam.Track(best, v.speed, true)
    elseif not best and m.tracked then cam.StopTracking() m.tracked = nil end
  end,
})

module({
  name = "Hitboxes", cat = "Combat", desc = "Bigger crosshair hitboxes (client only)",
  settings = withTargets({
    { id = "size", type = "slider", text = "Size", min = 1, max = 5, step = 0.25, default = 2 },
    { id = "show", type = "toggle", text = "Show outlines", default = false },
  }),
  onDisable = function() es.ResetData("All", Enum.DataType.Hitbox) end,
  onTick = function(m)
    if not every(10) then return end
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

module({
  name = "Velocity", cat = "Combat", desc = "Less knockback from hits and explosions",
  settings = {
    { id = "h", type = "slider", text = "Horizontal %", min = 0, max = 100, step = 5, default = 0 },
    { id = "v", type = "slider", text = "Vertical %", min = 0, max = 100, step = 5, default = 0 },
  },
  onEnable = function(m) ps.SetKnockback(m.values.h / 100, m.values.v / 100) end,
  onChange = function(m) ps.SetKnockback(m.values.h / 100, m.values.v / 100) end,
  onDisable = function() ps.SetKnockback(nil) end,
})

module({
  name = "AutoTotem", cat = "Combat", desc = "Keeps a totem in the offhand",
  settings = { { id = "health", type = "slider", text = "Only below HP", min = 1, max = 36, step = 1, default = 36 } },
  onTick = function(m)
    if not every(4) or ps.GetHealth() > m.values.health then return end
    local off = items.GetItem(41)
    if off and off.Id == "minecraft:totem_of_undying" then return end
    if items.HasItem("minecraft:totem_of_undying") then inv.ToOffhand("minecraft:totem_of_undying") end
  end,
})

local ARMOR_SLOT = { boots = 37, leggings = 38, chestplate = 39, helmet = 40 }
local ARMOR_TIER = { leather = 1, golden = 2, chainmail = 3, copper = 3, iron = 4, turtle = 4, diamond = 5, netherite = 6 }
local function armorInfo(it)
  if not it or it.Empty then return nil end
  local id = it.Id:gsub("^minecraft:", "")
  if id == "elytra" then return 39, 0 end
  if id == "turtle_helmet" then return 40, 4 end
  local mat, part = id:match("^(%a+)_(%a+)$")
  local slot = part and ARMOR_SLOT[part]
  if not slot then return nil end
  local score = (ARMOR_TIER[mat] or 1) * 10
  for _, e in pairs(it.Enchantments or {}) do if type(e) == "table" and e.Id and e.Id:find("protection") then score = score + (e.Level or 1) end end
  return slot, score
end
module({
  name = "AutoArmor", cat = "Combat", desc = "Wears the best armor you have",
  settings = { { id = "elytra", type = "toggle", text = "Keep elytra on", default = true } },
  onTick = function(m)
    if not every(10) or inv.IsOpen() then return end
    local best = {}
    for _, it in ipairs(items.GetItems()) do
      if it.Slot and it.Slot <= 36 then
        local slot, score = armorInfo(it)
        if slot and (not best[slot] or score > best[slot].score) then best[slot] = { item = it, score = score } end
      end
    end
    for slot, b in pairs(best) do
      local worn = items.GetItem(slot)
      local wSlot, wScore = armorInfo(worn)
      if worn and worn.Id == "minecraft:elytra" and m.values.elytra then wScore = 999 end
      if b.item.Id ~= "minecraft:elytra" and (not wSlot or b.score > wScore) then inv.SwapSlots(b.item.Slot, slot) return end
    end
  end,
})

module({
  name = "AutoWeapon", cat = "Combat", desc = "Picks your strongest weapon when you attack",
  onEnable = function(m)
    m.conn = ps.OnAttack:Connect(function()
      local best, bestDmg
      for _, it in ipairs(items.GetItems()) do
        if it.Slot and it.Slot <= 9 and not it.Empty and it.AttackDamage and (not bestDmg or it.AttackDamage > bestDmg) then
          best, bestDmg = it, it.AttackDamage
        end
      end
      if best and best.Slot ~= items.GetSelectedSlot() then items.SelectSlot(best.Slot) end
    end)
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "AutoLog", cat = "Combat", desc = "Leaves the server when health is low",
  settings = { { id = "health", type = "slider", text = "Health", min = 1, max = 20, step = 1, default = 6 } },
  onTick = function(m)
    local h = ps.GetHealth()
    if h > 0 and h <= m.values.health and not Services.ServerService.IsSingleplayer() then
      setEnabled(m, false)
      Services.ServerService.Disconnect()
    end
  end,
})

module({
  name = "BowSpam", cat = "Combat", desc = "Shoots as soon as the bow has the charge you set",
  settings = { { id = "ticks", type = "slider", text = "Charge ticks", min = 3, max = 20, step = 1, default = 4 } },
  onTick = function(m)
    local held = items.GetHeldItem()
    if not held or (held.Kind ~= "bow" and held.Kind ~= "crossbow") or not items.IsUsing() then m.t = 0 return end
    m.t = (m.t or 0) + 1
    if m.t >= m.values.ticks then items.InteractStop() m.t = 0 end
  end,
})

module({
  name = "AutoGap", cat = "Combat", desc = "Eats a golden apple when health is low",
  settings = { { id = "health", type = "slider", text = "Health below", min = 4, max = 19, step = 1, default = 10 } },
  onTick = function(m)
    if m.eating or ps.GetHealth() >= m.values.health or ps.GetHealth() <= 0 then return end
    local q = items.HasItem("minecraft:enchanted_golden_apple") and "minecraft:enchanted_golden_apple" or "minecraft:golden_apple"
    if not items.HasItem(q) then return end
    m.eating = true
    spawn(function()
      local before = items.CountItem(q)
      items.InteractStart(q)
      local t = 0
      while items.CountItem(q) >= before and t < 60 do waitTicks(1) t = t + 1 end
      items.InteractStop()
      m.eating = false
    end)
  end,
})

module({
  name = "Surround", cat = "Combat", desc = "Puts obsidian around your feet",
  settings = {
    { id = "block", type = "dropdown", text = "Block", options = { "obsidian", "crying_obsidian", "cobblestone", "netherite_block" }, default = "obsidian" },
    { id = "stay", type = "toggle", text = "Off when you move", default = true },
  },
  onEnable = function(m) m.at = nil end,
  onTick = function(m)
    local x, y, z = feet()
    local here = x .. "," .. y .. "," .. z
    if m.at and m.at ~= here and m.values.stay then setEnabled(m, false) return end
    m.at = m.at or here
    if not every(2) then return end
    local q = "minecraft:" .. m.values.block
    if not items.HasItem(q) then return end
    for _, d in ipairs({ { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) do
      if isAir(x + d[1], y, z + d[2]) then
        withItem(q, function() blocks.PlaceBlock(Vector3.new(x + d[1], y, z + d[2])) end)
        return
      end
    end
  end,
})

module({
  name = "CrystalBreaker", cat = "Combat", desc = "Hits end crystals in reach",
  settings = { { id = "range", type = "slider", text = "Range", min = 2, max = 6, step = 0.5, default = 4.5 } },
  onTick = function(m)
    for _, e in es.GetEntities({ range = m.values.range }) do
      if e.Type == "minecraft:end_crystal" then e:Attack() return end
    end
  end,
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
  name = "AutoReplenish", cat = "Player", desc = "Refills hotbar stacks from the backpack",
  settings = { { id = "min", type = "slider", text = "Refill below", min = 1, max = 32, step = 1, default = 8 } },
  onTick = function(m)
    if not every(10) or inv.IsOpen() then return end
    local all = items.GetItems()
    for _, h in ipairs(all) do
      if h.Slot and h.Slot <= 9 and not h.Empty and h.Stackable and h.Count < m.values.min then
        for _, b in ipairs(all) do
          if b.Slot and b.Slot >= 10 and b.Slot <= 36 and not b.Empty and b.Id == h.Id and b.Name == h.Name then
            inv.MoveItem(b.Slot, h.Slot, math.min(b.Count, (h.MaxStack or 64) - h.Count))
            return
          end
        end
      end
    end
  end,
})

module({ name = "FastPlace", cat = "Player", desc = "No delay between placing blocks",
  onEnable = function() ps.SetFastPlace(true) end, onDisable = function() ps.SetFastPlace(false) end })

module({
  name = "Reach", cat = "Player", desc = "Longer block and entity reach",
  settings = { { id = "reach", type = "slider", text = "Reach", min = 3, max = 8, step = 0.5, default = 5 } },
  onEnable = function(m) ps.SetReach(m.values.reach) end,
  onChange = function(m) ps.SetReach(m.values.reach) end,
  onDisable = function() ps.SetReach(nil) end,
})

module({
  name = "NameProtect", cat = "Player", desc = "Shows another name for you (only you see it)",
  settings = { { id = "name", type = "text", text = "Name", default = "Player" } },
  onEnable = function(m) Services.GhostService.SetName(m.values.name) end,
  onChange = function(m) Services.GhostService.SetName(m.values.name) end,
  onDisable = function() Services.GhostService.ResetName() end,
})

module({
  name = "ChestSwap", cat = "Player", desc = "Swaps elytra and chestplate (turns itself off)",
  onEnable = function(m)
    local worn = items.GetItem(39)
    local wantElytra = not worn or worn.Empty or worn.Id ~= "minecraft:elytra"
    local best, bestScore
    for _, it in ipairs(items.GetItems()) do
      if it.Slot and it.Slot <= 36 and not it.Empty then
        if wantElytra and it.Id == "minecraft:elytra" then best = it break end
        local slot, score = armorInfo(it)
        if not wantElytra and slot == 39 and it.Id ~= "minecraft:elytra" and (not bestScore or score > bestScore) then best, bestScore = it, score end
      end
    end
    if best then inv.SwapSlots(best.Slot, 39) else say("ChestSwap: nothing to swap") end
    spawn(function() waitTicks(1) setEnabled(m, false) end)
  end,
})

module({
  name = "EXPThrower", cat = "Player", desc = "Throws XP bottles at your feet",
  settings = { { id = "delay", type = "slider", text = "Every ticks", min = 1, max = 10, step = 1, default = 2 } },
  onTick = function(m)
    if not every(m.values.delay) or not items.HasItem("minecraft:experience_bottle") then return end
    local yaw = cam.GetRotation()
    packets.Send("rotation", yaw, 90)
    withItem("minecraft:experience_bottle", function() items.UseItem("minecraft:experience_bottle") end)
  end,
})

module({
  name = "AutoRespawn", cat = "Player", desc = "Respawns right after death",
  onTick = function() if every(10) and ps.GetHealth() <= 0 then pcall(ps.Respawn) end end,
})

module({
  name = "AutoFish", cat = "Player", desc = "Reels in on a bite and casts again",
  onEnable = function(m)
    m.conn = Services.FishService.OnBite:Connect(function()
      items.Interact()
      spawn(function() wait(0.6) items.Interact() end)
    end)
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "XCarry", cat = "Player", desc = "Keeps items in the crafting grid (the server is not told you closed it)",
  onEnable = function() packets.Block("container_close", Enum.PacketDirection.Outgoing) end,
  onDisable = function() packets.Unblock("container_close", Enum.PacketDirection.Outgoing) end,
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
module({ name = "Sprint", cat = "Movement", desc = "Always sprint",
  onEnable = function() ps.SetAutoSprint(true) end, onDisable = function() ps.SetAutoSprint(false) end })
module({ name = "NoSlow", cat = "Movement", desc = "Eating, bows, soul sand, honey and webs don't slow you",
  onEnable = function() ps.SetNoSlow(true) end, onDisable = function() ps.SetNoSlow(false) end })
module({ name = "Jesus", cat = "Movement", desc = "Walk on water and lava (sneak to go in)",
  onEnable = function() ps.SetJesus(true) end, onDisable = function() ps.SetJesus(false) end })

module({
  name = "Timer", cat = "Movement", desc = "Your game ticks faster",
  settings = { { id = "speed", type = "slider", text = "Speed", min = 0.1, max = 5, step = 0.1, default = 1.5 } },
  onEnable = function(m) ps.SetTimer(m.values.speed) end,
  onChange = function(m) ps.SetTimer(m.values.speed) end,
  onDisable = function() ps.SetTimer(nil) end,
})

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

module({
  name = "LongJump", cat = "Movement", desc = "Jumps push you forward",
  settings = { { id = "boost", type = "slider", text = "Boost", min = 0.1, max = 2, step = 0.1, default = 0.6 } },
  onEnable = function(m)
    m.conn = ps.OnJump:Connect(function()
      spawn(function() waitTicks(1) ps.AddVelocity(flatLook() * m.values.boost) end)
    end)
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "AirJump", cat = "Movement", desc = "Jump again in the air",
  onTick = function(m)
    local down = uis.IsKeyDown(Enum.KeyCode.Space) and uis.GetOpenScreen() == nil
    if down and not m.was and not ps.IsOnGround() then
      local v = ps.GetVelocity()
      ps.SetVelocity(v.X, 0.42, v.Z)
    end
    m.was = down
  end,
})

module({
  name = "AutoWalk", cat = "Movement", desc = "Walks forward on its own",
  onEnable = function() act.StartMoving("forward") end,
  onDisable = function() act.StopMoving("forward") end,
})

module({
  name = "AutoJump", cat = "Movement", desc = "Jumps whenever you are on the ground and moving",
  onTick = function() if ps.IsOnGround() and movingKeys() then act.Jump() end end,
})

local function edgeAhead(dist)
  local p = ps.GetPosition()
  local v = ps.GetVelocity()
  local d = Vector3.new(v.X, 0, v.Z)
  if d.Magnitude < 0.01 then return false end
  d = d.Unit * dist
  return isAir(math.floor(p.X + d.X), math.floor(p.Y - 0.5), math.floor(p.Z + d.Z))
end

module({
  name = "SafeWalk", cat = "Movement", desc = "Sneaks at edges so you don't fall",
  onDisable = function(m) if m.sneaking then act.Sneak(false) m.sneaking = false end end,
  onTick = function(m)
    local edge = ps.IsOnGround() and edgeAhead(0.45)
    if edge ~= (m.sneaking or false) then act.Sneak(edge) m.sneaking = edge end
  end,
})

module({
  name = "Parkour", cat = "Movement", desc = "Jumps at the last moment on an edge",
  onTick = function() if ps.IsOnGround() and movingKeys() and edgeAhead(0.35) then act.Jump() end end,
})

module({
  name = "Spider", cat = "Movement", desc = "Climb up walls",
  settings = { { id = "speed", type = "slider", text = "Speed", min = 0.1, max = 0.6, step = 0.05, default = 0.25 } },
  onTick = function(m)
    if not uis.IsKeyDown(Enum.KeyCode.W) then return end
    local p, f = ps.GetPosition(), flatLook() * 0.6
    if not isAir(math.floor(p.X + f.X), math.floor(p.Y + 0.5), math.floor(p.Z + f.Z)) then
      local v = ps.GetVelocity()
      ps.SetVelocity(v.X, m.values.speed, v.Z)
    end
  end,
})

module({
  name = "FastClimb", cat = "Movement", desc = "Climb ladders and vines faster",
  settings = { { id = "speed", type = "slider", text = "Speed", min = 0.15, max = 0.6, step = 0.05, default = 0.3 } },
  onTick = function(m)
    if ps.IsClimbing() and uis.IsKeyDown(Enum.KeyCode.W) then
      local v = ps.GetVelocity()
      ps.SetVelocity(v.X, m.values.speed, v.Z)
    end
  end,
})

module({
  name = "AntiVoid", cat = "Movement", desc = "Bounces you up when you fall into the void",
  onTick = function()
    local p = ps.GetPosition()
    if ps.GetFallDistance() < 4 or ps.GetVelocity().Y > -0.1 then return end
    for dy = 1, 40 do if not isAir(math.floor(p.X), math.floor(p.Y) - dy, math.floor(p.Z)) then return end end
    local v = ps.GetVelocity()
    ps.SetVelocity(v.X, 1.2, v.Z)
  end,
})

module({
  name = "Scaffold", cat = "Movement", desc = "Places blocks under you as you walk",
  settings = { { id = "tower", type = "toggle", text = "Tower (space = up)", default = true } },
  onTick = function(m)
    local p = ps.GetPosition()
    local x, y, z = math.floor(p.X), math.floor(p.Y - 0.5), math.floor(p.Z)
    if not isAir(x, y, z) then return end
    local it = items.FindItem(Enum.ItemKind.Block)
    if not it then return end
    withItem(Enum.ItemKind.Block, function() blocks.PlaceBlock(Vector3.new(x, y, z)) end)
    if m.values.tower and uis.IsKeyDown(Enum.KeyCode.Space) and uis.GetOpenScreen() == nil then
      local v = ps.GetVelocity()
      ps.SetVelocity(0, 0.42, 0)
    end
  end,
})

module({
  name = "ElytraBoost", cat = "Movement", desc = "Speeds up gliding while you hold W",
  settings = { { id = "boost", type = "slider", text = "Boost", min = 0.01, max = 0.2, step = 0.01, default = 0.05 } },
  onTick = function(m)
    if ps.GetCritState().Gliding and uis.IsKeyDown(Enum.KeyCode.W) then ps.AddVelocity(lookVector() * m.values.boost) end
  end,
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
local okEsp, ESP = pcall(require, "esplib")
if okEsp then
  module({
    name = "ESP", cat = "Render", desc = "Boxes, tracers, names and health through walls",
    settings = withTargets({
      { id = "range", type = "slider", text = "Range", min = 8, max = 512, step = 8, default = 64 },
      { id = "box", type = "toggle", text = "Box", default = true },
      { id = "fill", type = "toggle", text = "Filled box", default = false },
      { id = "health", type = "toggle", text = "Health bar", default = true },
      { id = "tracer", type = "toggle", text = "Tracers", default = false },
      { id = "items", type = "toggle", text = "Items", default = false },
    }),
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
end

local function freecamOpts(v)
  return { Speed = v.speed, Rotate = v.rotate, ScrollSpeed = v.scroll and 0.25 or 0, ToggleOnDamage = v.damage, ToggleOnDeath = true }
end
module({
  name = "Freecam", cat = "Render", desc = "Fly the camera; break, place and hit what it looks at",
  settings = {
    { id = "speed", type = "slider", text = "Speed", min = 0.1, max = 5, step = 0.1, default = 1 },
    { id = "rotate", type = "toggle", text = "Rotate to target", default = true },
    { id = "scroll", type = "toggle", text = "Wheel = speed", default = true },
    { id = "damage", type = "toggle", text = "Off on damage", default = false },
  },
  onEnable = function(m) cam.SetFreecam(true, freecamOpts(m.values)) end,
  onChange = function(m) cam.SetFreecam(true, freecamOpts(m.values)) end,
  onDisable = function() cam.SetFreecam(false) end,
  -- freecam turns itself off on death or damage: keep the module in step
  onTick = function(m) if every(5) and not cam.IsFreecam() then setEnabled(m, false) end end,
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
module({
  name = "CameraClip", cat = "Render", desc = "Third-person camera further away and through walls",
  settings = { { id = "dist", type = "slider", text = "Distance", min = 2, max = 20, step = 1, default = 6 } },
  onEnable = function(m) cam.SetDistance(m.values.dist, true) end,
  onChange = function(m) cam.SetDistance(m.values.dist, true) end,
  onDisable = function() cam.SetDistance(nil, false) end,
})

local NO_RENDER_PARTS = { "Fire", "Water", "Totem", "Pumpkin", "Vignette", "Portal", "Nausea" }
local function noRenderApply(m, on)
  local t = {}
  for _, p in ipairs(NO_RENDER_PARTS) do t[p] = on and m.values[p:lower()] or false end
  render.SetNoRender(t)
end
local nrSettings = {}
for _, p in ipairs(NO_RENDER_PARTS) do nrSettings[#nrSettings + 1] = { id = p:lower(), type = "toggle", text = p, default = true } end
module({
  name = "NoRender", cat = "Render", desc = "Hides fire, water, pumpkin, totem and other overlays",
  settings = nrSettings,
  onEnable = function(m) noRenderApply(m, true) end,
  onChange = function(m) noRenderApply(m, true) end,
  onDisable = function(m) noRenderApply(m, false) end,
})

local STORAGE = { "chest", "trapped_chest", "barrel", "ender_chest", "shulker_box", "white_shulker_box", "black_shulker_box",
  "furnace", "blast_furnace", "smoker", "hopper", "dispenser", "dropper" }
-- all = the whole render distance (also far away in freecam), else only range blocks around you
local function blockMarker(m, list, color, range, all)
  if not every(40) then return end
  for _, b in ipairs(m.marked or {}) do pcall(b.Unhighlight, b) end
  m.marked = {}
  local found = all and render.GetBlocks(list, 400) or blocks.FindBlocks(list, range, 200)
  for _, b in ipairs(found or {}) do
    b:Highlight(color)
    m.marked[#m.marked + 1] = b
  end
end
local function clearMarks(m) for _, b in ipairs(m.marked or {}) do pcall(b.Unhighlight, b) end m.marked = nil end
module({
  name = "StorageESP", cat = "Render", desc = "Shows chests, barrels, shulkers and furnaces",
  settings = {
    { id = "all", type = "toggle", text = "Whole render distance", default = true },
    { id = "range", type = "slider", text = "Range", min = 16, max = 256, step = 16, default = 64 },
  },
  onTick = function(m) blockMarker(m, STORAGE, Color3.fromRGB(255, 170, 60), m.values.range, m.values.all) end,
  onDisable = clearMarks,
})
module({
  name = "Search", cat = "Render", desc = "Shows the blocks you name (e.g. diamond_ore)",
  settings = {
    { id = "block", type = "text", text = "Blocks (comma separated)", default = "diamond_ore,deepslate_diamond_ore" },
    { id = "all", type = "toggle", text = "Whole render distance", default = true },
    { id = "range", type = "slider", text = "Range", min = 16, max = 256, step = 16, default = 64 },
  },
  onTick = function(m)
    local list = {}
    for id in tostring(m.values.block):gmatch("[^,%s]+") do list[#list + 1] = id end
    if #list > 0 then blockMarker(m, list, Color3.fromRGB(80, 200, 255), m.values.range, m.values.all) end
  end,
  onChange = function(m) clearMarks(m) end,
  onDisable = clearMarks,
})

module({
  name = "LogoutSpots", cat = "Render", desc = "Marks where players left the server",
  onEnable = function(m) m.seen, m.marks = {}, {} end,
  onDisable = function(m) for _, b in pairs(m.marks or {}) do pcall(b.Remove, b) end m.marks = {} end,
  onTick = function(m)
    if not every(10) then return end
    local online = {}
    for _, p in ipairs(Services.ServerService.GetPlayers()) do online[p.Name] = true end
    local near = {}
    for _, e in es.GetEntities({ range = 128, typenames = { "Player" } }) do near[e.Name] = e.Position end
    for name, pos in pairs(m.seen) do
      if not online[name] and not m.marks[name] then
        m.marks[name] = bbs.AddPoint(pos, { Text = name .. " logged out", Color = Color3.fromRGB(255, 93, 108) })
      end
    end
    for name in pairs(online) do if m.marks[name] then pcall(m.marks[name].Remove, m.marks[name]) m.marks[name] = nil end end
    for name, pos in pairs(near) do m.seen[name] = pos end
  end,
})

module({
  name = "HUD", cat = "Render", desc = "Coordinates, direction, ping and speed on the screen",
  onDisable = function() for i = 1, 4 do Services.HudService.Remove("mm_hud" .. i) end end,
  onTick = function()
    if not every(5) then return end
    local p = ps.GetPosition()
    local yaw = cam.GetRotation()
    local dirs = { "South (+Z)", "West (-X)", "North (-Z)", "East (+X)" }
    local dir = dirs[(math.floor(((yaw % 360) + 45) / 90) % 4) + 1]
    local v = ps.GetVelocity()
    local nether = Services.WorldService.GetDimension() == "minecraft:the_nether"
    local hud = Services.HudService
    hud.SetText("mm_hud1", string.format("XYZ %.1f %.1f %.1f", p.X, p.Y, p.Z), 4, 4, TEXT)
    hud.SetText("mm_hud2", nether and string.format("Overworld %.0f %.0f", p.X * 8, p.Z * 8) or string.format("Nether %.0f %.0f", p.X / 8, p.Z / 8), 4, 14, DIM)
    hud.SetText("mm_hud3", "Facing " .. dir, 4, 24, DIM)
    hud.SetText("mm_hud4", string.format("Speed %.1f m/s  Ping %d ms", math.sqrt(v.X * v.X + v.Z * v.Z) * 20,
      Services.ServerService.GetPing() or 0), 4, 34, DIM)
  end,
})

module({
  name = "HealthHud", cat = "Render", desc = "Health, armor and effects on the HUD",
  onDisable = function() for i = 0, 8 do Services.HudService.Remove("mm_hp" .. i) end end,
  onTick = function()
    if not every(10) then return end
    local h = ps.GetHealthStats()
    local hud = Services.HudService
    hud.SetText("mm_hp0", string.format("HP %.1f/%.0f  +%.0f  armor %d  food %d", h.Health, h.MaxHealth, h.Absorption or 0,
      h.Armor or 0, h.Hunger), 4, 48, h.Health < 8 and Color3.fromRGB(255, 93, 108) or TEXT)
    local effects = Services.EffectService.GetEffects()
    for i = 1, 8 do
      local e = effects[i]
      if e then
        hud.SetText("mm_hp" .. i, string.format("%s %d  %s", e.Name, e.Level, e.Infinite and "∞" or (math.floor(e.Duration) .. "s")),
          4, 48 + i * 10, e.Beneficial and Color3.fromRGB(124, 255, 178) or Color3.fromRGB(255, 160, 120))
      else hud.Remove("mm_hp" .. i) end
    end
  end,
})

-- ================================================================ WORLD
module({
  name = "AutoTool", cat = "World", desc = "Best tool while mining",
  onTick = function(m)
    if not uis.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) then m.last = nil return end
    local b = blocks.GetTargetBlock()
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
    if best and best.Slot ~= items.GetSelectedSlot() then
      if best.Slot <= 9 then best:Select() else inv.EquipItem(best) end
    end
  end,
})

module({
  name = "PacketMine", cat = "World", desc = "Click a block once: it is mined with packets, look away freely",
  onTick = function(m)
    local down = uis.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) and uis.GetOpenScreen() == nil
    if down and not m.was and not m.busy then
      local b = blocks.GetTargetBlock()
      if b and not b.Air and b:GetBreakTime() then
        m.busy = true
        spawn(function() pcall(b.PacketMine, b) m.busy = false end)
      end
    end
    m.was = down
  end,
})

module({
  name = "Nuker", cat = "World", desc = "Breaks blocks around you",
  settings = {
    { id = "range", type = "slider", text = "Range", min = 1, max = 5, step = 1, default = 3 },
    { id = "only", type = "text", text = "Only these (empty = all)", default = "" },
    { id = "flat", type = "toggle", text = "Not below your feet", default = true },
  },
  onTick = function(m)
    if m.busy then return end
    local list
    for id in tostring(m.values.only):gmatch("[^,%s]+") do list = list or {} list[#list + 1] = id end
    local _, fy = feet()
    for _, b in ipairs(blocks.GetBlocksInRadius(m.values.range, list, 40) or {}) do
      if not b.Air and b.Hardness and b.Hardness >= 0 and (not m.values.flat or b.Y >= fy) and b.Id ~= "minecraft:water" and b.Id ~= "minecraft:lava" then
        m.busy = true
        spawn(function() pcall(b.Break, b, 5) m.busy = false end)
        return
      end
    end
  end,
})

module({
  name = "AirPlace", cat = "World", desc = "Right click places blocks in the air in front of you",
  settings = { { id = "dist", type = "slider", text = "Distance", min = 1, max = 5, step = 0.5, default = 3 } },
  onTick = function(m)
    local down = uis.IsMouseButtonPressed(Enum.UserInputType.MouseButton2) and uis.GetOpenScreen() == nil
    if down and not m.was then
      local held = items.GetHeldItem()
      local t = blocks.GetTargetBlock()
      if held and held.Kind == "block" and (not t or t.Air) then
        local p = eye() + lookVector() * m.values.dist
        blocks.PlaceBlock(Vector3.new(math.floor(p.X), math.floor(p.Y), math.floor(p.Z)))
      end
    end
    m.was = down
  end,
})

module({
  name = "LiquidFiller", cat = "World", desc = "Fills water and lava sources around you with the held block",
  settings = { { id = "range", type = "slider", text = "Range", min = 1, max = 5, step = 1, default = 4 } },
  onTick = function(m)
    if not every(3) then return end
    local held = items.GetHeldItem()
    if not held or held.Kind ~= "block" then return end
    for _, b in ipairs(blocks.GetBlocksInRadius(m.values.range, { "water", "lava" }, 30) or {}) do
      if b.State and tonumber(b.State.level) == 0 then blocks.PlaceBlock(b.Position) return end
    end
  end,
})

module({
  name = "StashFinder", cat = "World", desc = "Saves a waypoint where many chests are",
  settings = { { id = "min", type = "slider", text = "Chests", min = 3, max = 50, step = 1, default = 8 } },
  onEnable = function(m) m.found = {} end,
  onTick = function(m)
    if not every(100) then return end
    local list = blocks.FindBlocks({ "chest", "barrel", "shulker_box", "trapped_chest" }, 64, 300) or {}
    if #list < m.values.min then return end
    local p = list[1].Position
    local key = math.floor(p.X / 64) .. "," .. math.floor(p.Z / 64)
    if m.found[key] then return end
    m.found[key] = true
    Services.WaypointService.Add("stash " .. key, p)
    say(string.format("Stash: %d containers near %d %d %d", #list, p.X, p.Y, p.Z))
  end,
})

-- Meteor Rejects style addon: harvests grown crops around you and plants again
local CROPS = { ["minecraft:wheat"] = { age = 7, seed = "minecraft:wheat_seeds" }, ["minecraft:carrots"] = { age = 7, seed = "minecraft:carrot" },
  ["minecraft:potatoes"] = { age = 7, seed = "minecraft:potato" }, ["minecraft:beetroots"] = { age = 3, seed = "minecraft:beetroot_seeds" },
  ["minecraft:nether_wart"] = { age = 3, seed = "minecraft:nether_wart" } }
module({
  name = "AutoFarm", cat = "World", desc = "(addon) Harvests grown crops and plants them again",
  settings = { { id = "range", type = "slider", text = "Range", min = 1, max = 5, step = 1, default = 4 } },
  onTick = function(m)
    if m.busy or not every(4) then return end
    for _, b in ipairs(blocks.GetBlocksInRadius(m.values.range, { "wheat", "carrots", "potatoes", "beetroots", "nether_wart" }, 60) or {}) do
      local c = CROPS[b.Id]
      if c and b.State and tonumber(b.State.age) and tonumber(b.State.age) >= c.age then
        m.busy = true
        spawn(function()
          pcall(b.Break, b, 2)
          waitTicks(2)
          if items.HasItem(c.seed) then pcall(withItem, c.seed, function() blocks.PlaceBlock(b.Position) end) end
          m.busy = false
        end)
        return
      end
    end
  end,
})

-- ================================================================ MISC
module({
  name = "AutoReconnect", cat = "Misc", desc = "Joins the server again after a kick",
  settings = { { id = "delay", type = "slider", text = "Wait seconds", min = 1, max = 60, step = 1, default = 5 } },
  onEnable = function(m)
    m.conn = run.WorldLeft:Connect(function()
      local addr = m.lastAddress
      if not addr then return end
      spawn(function() wait(m.values.delay) if m.enabled then Services.ServerService.Connect(addr) end end)
    end)
  end,
  onTick = function(m) if every(100) and not Services.ServerService.IsSingleplayer() then m.lastAddress = Services.ServerService.GetAddress() end end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "AutoAcceptPack", cat = "Misc", desc = "Accepts server resource packs",
  settings = { { id = "download", type = "toggle", text = "Download it (off = only say yes)", default = true } },
  onEnable = function(m)
    m.conn = Services.GameService.OnResourcePackRequest:Connect(function()
      spawn(function() waitTicks(2) Services.GameService.AcceptResourcePack(m.values.download) end)
    end)
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "Spam", cat = "Misc", desc = "Sends a chat message again and again",
  settings = {
    { id = "text", type = "text", text = "Message", default = "Hello!" },
    { id = "delay", type = "slider", text = "Every seconds", min = 2, max = 120, step = 1, default = 30 },
  },
  onTick = function(m) if every(m.values.delay * 20) then pcall(chat.Send, m.values.text) end end,
})

module({
  name = "AntiAFK", cat = "Misc", desc = "Jumps and turns a little every minute",
  onTick = function() if every(1200) then act.Jump() local y, p = cam.GetRotation() cam.SetRotation(y + 15, p, 1) end end,
})

module({
  name = "Notifier", cat = "Misc", desc = "Tells you when players join or leave",
  onEnable = function(m) m.known = nil end,
  onTick = function(m)
    if not every(20) then return end
    local now = {}
    for _, p in ipairs(Services.ServerService.GetPlayers()) do now[p.Name] = true end
    if m.known then
      for n in pairs(now) do if not m.known[n] then chat.Show(n .. " joined") end end
      for n in pairs(m.known) do if not now[n] then chat.Show(n .. " left") end end
    end
    m.known = now
  end,
})

module({
  name = "DeathPosition", cat = "Misc", desc = "Saves a waypoint where you die",
  onEnable = function(m)
    m.conn = ps.OnDeath:Connect(function()
      local p = ps.GetPosition()
      Services.WaypointService.Add("death", p)
      chat.Show(string.format("You died at %.0f %.0f %.0f (waypoint \"death\")", p.X, p.Y, p.Z))
    end)
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

module({
  name = "AutoClicker", cat = "Misc", desc = "Clicks for you while the mouse button is held",
  settings = {
    { id = "cps", type = "slider", text = "Clicks per second", min = 1, max = 20, step = 1, default = 10 },
    { id = "button", type = "dropdown", text = "Button", options = { "Left", "Right" }, default = "Left" },
  },
  onTick = function(m)
    local btn = m.values.button == "Left" and Enum.UserInputType.MouseButton1 or Enum.UserInputType.MouseButton2
    if not uis.IsMouseButtonPressed(btn) or uis.GetOpenScreen() ~= nil then return end
    m.acc = (m.acc or 0) + m.values.cps / 20
    while m.acc >= 1 do
      m.acc = m.acc - 1
      if m.values.button == "Left" then ps.LeftClick() else ps.RightClick() end
    end
  end,
})

-- Meteor addon style: takes everything out of an open chest
module({
  name = "ChestStealer", cat = "Misc", desc = "(addon) Takes all items out of an opened chest",
  settings = { { id = "delay", type = "slider", text = "Ticks between", min = 0, max = 10, step = 1, default = 1 } },
  onTick = function(m)
    if not inv.IsOpen() then m.wait = 0 return end
    local c = inv.GetContainer()
    if c.IsPlayerInventory then return end
    m.wait = (m.wait or 0) - 1
    if m.wait > 0 then return end
    for _, it in ipairs(inv.GetContainerItems()) do
      if not it.Empty and it.Slot < c.SlotCount then
        inv.ShiftClickSlot(it.Slot)
        m.wait = m.values.delay
        return
      end
    end
  end,
})

-- ================================================================ AURAS, VEHICLES, BOOKS, NOTES, SWARM
local world = Services.WorldService

-- Best target for the auras: the nearest wanted entity in range.
local function auraTarget(m, range)
  local best
  for _, e in es.GetEntities({ range = range }) do
    if wanted(m, e) and (not best or e.Distance < best.Distance) then best = e end
  end
  return best
end
-- Two air blocks above and no entity standing there: an end crystal fits.
local function freeAbove(x, y, z)
  if not isAir(x, y + 1, z) or not isAir(x, y + 2, z) then return false end
  for _, e in es.GetEntities({ range = 8 }) do
    local p = e.Position
    if math.abs(p.X - (x + 0.5)) < 1 and math.abs(p.Z - (z + 0.5)) < 1 and p.Y >= y + 0.9 and p.Y < y + 3 then return false end
  end
  return true
end

module({
  name = "CrystalAura", cat = "Combat", desc = "Places and breaks end crystals where they hurt the target most",
  settings = withTargets({
    { id = "range", type = "slider", text = "Place range", min = 2, max = 6, step = 0.5, default = 4.5 },
    { id = "target", type = "slider", text = "Target range", min = 4, max = 14, step = 1, default = 10 },
    { id = "min", type = "slider", text = "Min damage", min = 1, max = 20, step = 0.5, default = 6 },
    { id = "self", type = "slider", text = "Max self damage", min = 0, max = 20, step = 0.5, default = 8 },
    { id = "antisuicide", type = "toggle", text = "Never kill yourself", default = true },
    { id = "place", type = "toggle", text = "Place", default = true },
    { id = "delay", type = "slider", text = "Ticks between", min = 0, max = 10, step = 1, default = 2 },
  }),
  onTick = function(m)
    local v = m.values
    m.t = (m.t or 0) + 1
    if m.t <= v.delay then return end
    local target = auraTarget(m, v.target)
    if not target then return end
    local hp = ps.GetHealth() + (ps.GetHealthStats().Absorption or 0)
    local function safe(selfDmg) return selfDmg <= v.self and not (v.antisuicide and selfDmg >= hp - 1) end
    -- break the first crystal in reach that hurts the target enough
    for _, e in es.GetEntities({ range = v.range + 1 }) do
      if e.Type == "minecraft:end_crystal" then
        if target:GetExplosionDamage(e.Position, 6) >= v.min and safe(world.GetExplosionDamage(e.Position, 6)) then
          e:Attack()
          m.t = 0
          return
        end
      end
    end
    if not v.place or not items.HasItem("minecraft:end_crystal") then return end
    local best, bestDmg
    local from = eye()
    for _, b in ipairs(blocks.FindBlocks({ "obsidian", "bedrock" }, v.range + 1, 120) or {}) do
      local top = Vector3.new(b.X + 0.5, b.Y + 1, b.Z + 0.5)
      if (top - from).Magnitude <= v.range and freeAbove(b.X, b.Y, b.Z) then
        local d = target:GetExplosionDamage(top, 6)
        if d >= v.min and (not bestDmg or d > bestDmg) and safe(world.GetExplosionDamage(top, 6)) then best, bestDmg = b, d end
      end
    end
    if best then
      -- clicking the top of the obsidian with a crystal puts it there
      withItem("minecraft:end_crystal", function() blocks.PlaceBlock(Vector3.new(best.X, best.Y + 1, best.Z)) end)
      m.t = 0
    end
  end,
})

module({
  name = "AnchorAura", cat = "Combat", desc = "(addon) Places, charges and blows up respawn anchors near the target (not in the Nether)",
  settings = withTargets({
    { id = "range", type = "slider", text = "Place range", min = 2, max = 6, step = 0.5, default = 4.5 },
    { id = "min", type = "slider", text = "Min damage", min = 1, max = 20, step = 0.5, default = 6 },
    { id = "self", type = "slider", text = "Max self damage", min = 0, max = 20, step = 0.5, default = 8 },
  }),
  onTick = function(m)
    if m.busy or not every(4) then return end
    if world.GetDimension() == "minecraft:the_nether" then return end
    if not items.HasItem("minecraft:respawn_anchor") or not items.HasItem("minecraft:glowstone") then return end
    local target = auraTarget(m, 10)
    if not target then return end
    local tp, from = target.Position, eye()
    local best, bestDmg
    for dx = -2, 2 do for dz = -2, 2 do for dy = -1, 2 do
      local x, y, z = math.floor(tp.X) + dx, math.floor(tp.Y) + dy, math.floor(tp.Z) + dz
      local c = Vector3.new(x + 0.5, y + 0.5, z + 0.5)
      if isAir(x, y, z) and not isAir(x, y - 1, z) and (c - from).Magnitude <= m.values.range and (c - tp).Magnitude > 1.2 then
        local d = target:GetExplosionDamage(c, 5)
        if d >= m.values.min and (not bestDmg or d > bestDmg) and world.GetExplosionDamage(c, 5) <= m.values.self then
          best, bestDmg = Vector3.new(x, y, z), d
        end
      end
    end end end
    if not best then return end
    m.busy = true
    spawn(function()
      pcall(withItem, "minecraft:respawn_anchor", function() blocks.PlaceBlock(best) end)
      waitTicks(2)
      local b = blocks.GetBlock(best)
      if b and b.Id == "minecraft:respawn_anchor" then
        pcall(withItem, "minecraft:glowstone", function() b:Interact() end)
        waitTicks(2)
        -- anything but glowstone in the hand makes a charged anchor explode
        local old, slot = items.GetSelectedSlot(), nil
        for i = 1, 9 do local it = items.GetItem(i) if not it or it.Empty or it.Id ~= "minecraft:glowstone" then slot = i break end end
        if slot then items.SelectSlot(slot) b:Interact() items.SelectSlot(old) end
      end
      m.busy = false
    end)
  end,
})

module({
  name = "Slippy", cat = "Movement", desc = "Every block is slippery like ice",
  settings = { { id = "friction", type = "slider", text = "Friction", min = 0.6, max = 1.1, step = 0.01, default = 0.98 } },
  onEnable = function(m) ps.SetSlippy(m.values.friction) end,
  onChange = function(m) ps.SetSlippy(m.values.friction) end,
  onDisable = function() ps.SetSlippy(nil) end,
})

module({
  name = "BoatFly", cat = "Movement", desc = "Fly with boats, horses and anything you ride (space up, Ctrl down)",
  settings = {
    { id = "speed", type = "slider", text = "Speed", min = 0.2, max = 4, step = 0.1, default = 1 },
    { id = "vspeed", type = "slider", text = "Up / down speed", min = 0.1, max = 2, step = 0.1, default = 0.5 },
    { id = "fall", type = "slider", text = "Fall when still", min = 0, max = 0.2, step = 0.01, default = 0 },
  },
  onTick = function(m)
    if not ps.GetVehicle() then return end
    local v, free = m.values, uis.GetOpenScreen() == nil
    local f = flatLook()
    local r = Vector3.new(-f.Z, 0, f.X)
    local dir = Vector3.new(0, 0, 0)
    if free then
      if uis.IsKeyDown(Enum.KeyCode.W) then dir = dir + f end
      if uis.IsKeyDown(Enum.KeyCode.S) then dir = dir - f end
      if uis.IsKeyDown(Enum.KeyCode.D) then dir = dir + r end
      if uis.IsKeyDown(Enum.KeyCode.A) then dir = dir - r end
    end
    local h = dir.Magnitude > 0 and dir.Unit * v.speed or Vector3.new(0, 0, 0)
    local y = -v.fall
    if free and uis.IsKeyDown(Enum.KeyCode.Space) then y = v.vspeed
    elseif free and uis.IsKeyDown(Enum.KeyCode.LeftControl) then y = -v.vspeed end
    ps.SetVehicleVelocity(Vector3.new(h.X, y, h.Z))
  end,
})

module({ name = "ItemPhysics", cat = "Render", desc = "Items on the ground lie flat and stop spinning",
  onEnable = function() render.SetItemPhysics(true) end, onDisable = function() render.SetItemPhysics(false) end })

local CHAMS_COLORS = { Player = Color3.fromRGB(255, 93, 108), Monster = Color3.fromRGB(255, 170, 60), Animal = Color3.fromRGB(124, 255, 178) }
module({
  name = "Chams", cat = "Render", desc = "Colored outlines of entities, seen through walls",
  settings = withTargets({ { id = "range", type = "slider", text = "Range", min = 16, max = 256, step = 16, default = 96 } }),
  onEnable = function(m) m.lit = {} end,
  onDisable = function(m)
    for _, e in pairs(m.lit or {}) do pcall(e.Glow, e, false) end
    m.lit = {}
  end,
  onChange = function(m) m.onDisable(m) end,
  onTick = function(m)
    if not every(10) then return end
    local now = {}
    for _, e in es.GetEntities({ range = m.values.range }) do
      if wanted(m, e) then
        now[e.Id] = e
        if not m.lit[e.Id] then e:Glow(true, CHAMS_COLORS[e.TypeName] or ACCENT) end
      end
    end
    for id, e in pairs(m.lit) do if not now[id] then pcall(e.Glow, e, false) end end
    m.lit = now
  end,
})

local WORDS = { "the", "block", "stone", "creeper", "diamond", "river", "night", "village", "torch", "sword", "cave", "sky" }
module({
  name = "BookBot", cat = "Misc", desc = "Writes the book and quill in your hand (turns itself off)",
  settings = {
    { id = "mode", type = "dropdown", text = "Mode", options = { "Text", "Random" }, default = "Text" },
    { id = "text", type = "text", text = "Text (Text mode)", default = "Written by Luancher." },
    { id = "pages", type = "slider", text = "Pages", min = 1, max = 100, step = 1, default = 50 },
    { id = "sign", type = "toggle", text = "Sign it", default = false },
    { id = "title", type = "text", text = "Title", default = "Book" },
  },
  onEnable = function(m)
    local v = m.values
    local pages = {}
    if v.mode == "Text" then
      local text = tostring(v.text)
      for i = 1, #text, 256 do if #pages < v.pages then pages[#pages + 1] = text:sub(i, i + 255) end end
    else
      for p = 1, v.pages do
        local w = {}
        for i = 1, 60 do w[i] = WORDS[math.random(#WORDS)] end
        pages[p] = table.concat(w, " ")
      end
    end
    local ok, err = pcall(items.WriteBook, pages, v.sign and v.title or nil)
    say(ok and ("BookBot: wrote " .. #pages .. " pages") or ("BookBot: " .. tostring(err)))
    spawn(function() waitTicks(1) setEnabled(m, false) end)
  end,
})

-- Note blocks: pitch 0 = F#3 ... 24 = F#5. The song is pitch numbers, "-" is a rest.
module({
  name = "Notebot", cat = "Misc", desc = "Tunes note blocks around you and plays a song",
  settings = {
    { id = "song", type = "text", text = "Pitches 0-24, - = rest", default = "6 6 13 13 15 15 13 - 11 11 10 10 8 8 6" },
    { id = "tempo", type = "slider", text = "Ticks per note", min = 1, max = 20, step = 1, default = 5 },
    { id = "loop", type = "toggle", text = "Loop", default = false },
  },
  onEnable = function(m)
    spawn(function()
      local song = {}
      for tok in tostring(m.values.song):gmatch("%S+") do song[#song + 1] = tonumber(tok) or false end
      local need, order = {}, {}
      for _, p in ipairs(song) do if p and not need[p] then need[p] = true order[#order + 1] = p end end
      local nbs = blocks.FindBlocks("note_block", 4.5, 64) or {}
      if #nbs < #order then
        say("Notebot: needs " .. #order .. " note blocks within reach, found " .. #nbs)
        setEnabled(m, false)
        return
      end
      -- tune: each right click raises the pitch by one
      local blockFor = {}
      for i, p in ipairs(order) do
        local b = nbs[i]
        blockFor[p] = b
        local cur = tonumber(b.State and b.State.note) or 0
        for _ = 1, (p - cur) % 25 do
          if not m.enabled then return end
          b:Interact()
          waitTicks(2)
        end
      end
      repeat
        for _, p in ipairs(song) do
          if not m.enabled then return end
          -- a hit plays the note; the mining is aborted at once so nothing breaks
          if p then blockFor[p]:PacketMineStart() blockFor[p]:PacketMineAbort() end
          waitTicks(m.values.tempo)
        end
      until not m.values.loop or not m.enabled
      setEnabled(m, false)
    end)
  end,
})

-- Swarm: one leader game, the others follow it. Every game started from this Luancher can join (SwarmService).
local swarmCommand = false
module({
  name = "Swarm", cat = "Misc", desc = "Control your other games: /swarm <command>; followers walk to the leader",
  settings = {
    { id = "role", type = "dropdown", text = "Role", options = { "Leader", "Follower" }, default = "Follower" },
    { id = "follow", type = "toggle", text = "Leader: call followers", default = true },
  },
  onEnable = function(m)
    local Swarm = Services.SwarmService
    local okP, Pathing = pcall(require, "pathing")
    m.conn = Swarm.OnMessage:Connect(function(text)
      if m.values.role ~= "Follower" then return end
      local cmd, rest = text:match("^(%S+)%s*(.*)$")
      if cmd == "goto" and okP then
        local x, y, z = rest:match("(%S+) (%S+) (%S+)")
        x, y, z = tonumber(x), tonumber(y), tonumber(z)
        if x and (Vector3.new(x, y, z) - ps.GetPosition()).Magnitude > 4 and not Pathing.IsBusy() then
          spawn(function() Pathing.Goto(x, y, z, 2) end)
        end
      elseif cmd == "say" then pcall(chat.Send, rest)
      elseif cmd == "toggle" and byName[rest] and rest ~= "Swarm" then setEnabled(byName[rest], not byName[rest].enabled)
      elseif cmd == "stop" and okP then Pathing.Stop()
      end
    end)
    if not swarmCommand then
      swarmCommand = true
      chat.CreateCommand("swarm", function(args)
        local text = table.concat(args, " ")
        Swarm.Send(text)
        chat.Show("Swarm: sent \"" .. text .. "\"")
      end, "To all your other games: /swarm say hi, /swarm toggle KillAura, /swarm goto x y z, /swarm stop")
    end
  end,
  onTick = function(m)
    if m.values.role == "Leader" and m.values.follow and every(40) then
      local p = ps.GetPosition()
      Services.SwarmService.Send(string.format("goto %.1f %.1f %.1f", p.X, p.Y, p.Z))
    end
  end,
  onDisable = function(m) if m.conn then m.conn:Disconnect() m.conn = nil end end,
})

-- ================================================================ THE MENU
-- (in its own function: Lua 5.1 allows only 200 locals in one function and the modules above use many)
local function menu()
-- One window: categories on the left, the modules in the middle, the chosen module's settings on the right.
-- Left click a module = on / off, right click (or the arrow) = its settings. The search box looks through every module.

-- ---------------------------------------------------------------- menu settings (saved)
local UI = saved.ui or {}
saved.ui = UI
local function default(k, v) if UI[k] == nil then UI[k] = v end end
default("cat", CATEGORIES[1])
default("array", true)
default("arrayStyle", "Accent")
default("toasts", true)
default("sounds", true)
default("openKey", "Insert")

-- colours: the accent follows the Luancher theme colour (launcher Settings, Appearance)
local okTheme, themeColor = pcall(render.GetThemeColor)
if okTheme and themeColor then ACCENT = themeColor end
local WIN, SIDE, PANEL = Color3.fromRGB(13, 15, 21), Color3.fromRGB(17, 20, 28), Color3.fromRGB(20, 24, 33)
local ROW, ROW_HOVER, LINE = Color3.fromRGB(25, 29, 40), Color3.fromRGB(33, 38, 52), Color3.fromRGB(40, 46, 62)
local FAINT = Color3.fromRGB(92, 99, 118)
local function accentMix(t) return PANEL:Lerp(ACCENT, t) end
local CAT_ICON = { Combat = "⚔", Player = "☺", Movement = "➹", Render = "◉", World = "▦", Misc = "✦" }

local function click()
  if UI.sounds then pcall(Services.SoundService.PlayClick) end
end

local function new(cls, parent, props)
  local o = Create(cls, parent)
  if o.BorderSize ~= nil then o.BorderSize = 0 end
  for k, v in pairs(props or {}) do o[k] = v end
  return o
end
local function corner(o, r) new("Corner", o).CornerRadius = UDim.new(0, r or 4) return o end
local function stroke(o, color, transp)
  local s = new("Stroke", o)
  s.Color, s.Transparency, s.Thickness = color or LINE, transp or 0, 1
  return s
end
local function label(parent, text, props)
  local l = new("TextLabel", parent, { Text = text, BackgroundTransparency = 1, TextColor = TEXT, TextXAlignment = Enum.TextXAlignment.Left })
  for k, v in pairs(props or {}) do l[k] = v end
  return l
end

local function enabledCount(cat)
  local n = 0
  for _, m in ipairs(cat and byCat[cat] or modules) do if m.enabled then n = n + 1 end end
  return n
end

-- ---------------------------------------------------------------- enabling
local refreshArray, refreshRow, refreshSidebar, refreshDetails, refreshTitle
setEnabled = function(m, on, quiet)
  if m.enabled == on then return end
  m.enabled = on
  local fn = on and m.onEnable or m.onDisable
  if fn then local ok, err = pcall(fn, m) if not ok then warn(m.name .. ": " .. tostring(err)) end end
  persist(m)
  if refreshRow then refreshRow(m) refreshSidebar() refreshTitle() if refreshDetails then refreshDetails(m) end end
  refreshArray()
  if not quiet and UI.toasts then
    notify.Notify({ title = m.name, text = on and "enabled" or "disabled", duration = 1.2, color = on and ACCENT or DIM })
  end
end

local function bindKey(m, keyName)
  if m.bind then m.bind:Delete() m.bind = nil end
  m.key = (keyName and keyName ~= "") and keyName or nil
  if m.key then
    local ok, b = pcall(Services.BindService.CreateBind, { bind = m.key, bindstart = function() setEnabled(m, not m.enabled) end })
    if ok then m.bind = b else say("Unknown key: " .. m.key) m.key = nil end
  end
  persist(m)
end

-- ---------------------------------------------------------------- active module list (top right)
local hudGui = Create("LocalGui")
hudGui.Name = "ModMenuArray"
local arrayRows = {}
local function textWidth(s) return math.floor(#s * 5.8 + 0.5) end
refreshArray = function()
  local on = {}
  if UI.array then for _, m in ipairs(modules) do if m.enabled then on[#on + 1] = m end end end
  table.sort(on, function(a, b) if #a.name ~= #b.name then return #a.name > #b.name end return a.name < b.name end)
  for i = 1, math.max(#on, #arrayRows) do
    local r = arrayRows[i]
    if not r then
      r = {}
      r.bg = new("Frame", hudGui, { AnchorPoint = Vector2.new(1, 0), BackgroundColor = WIN, BackgroundTransparency = 0.35, Active = false })
      r.bar = new("Frame", r.bg, { AnchorPoint = Vector2.new(1, 0), Position = UDim2.new(1, 0, 0, 0), Size = UDim2.new(0, 2, 1, 0), Active = false })
      r.text = label(r.bg, "", { Position = UDim2.fromOffset(3, 0), Size = UDim2.new(1, -6, 1, 0), TextXAlignment = Enum.TextXAlignment.Right })
      r.info = label(r.bg, "", { Position = UDim2.fromOffset(3, 0), Size = UDim2.new(1, -6, 1, 0), TextColor = FAINT })
      arrayRows[i] = r
    end
    local m = on[i]
    r.bg.Visible = m ~= nil
    if m then
      local w = textWidth(m.name) + 10
      r.bg.Position = UDim2.new(1, -2, 0, 2 + (i - 1) * 10)
      r.bg.Size = UDim2.fromOffset(w, 10)
      r.text.Text = m.name
      r.m = m
    end
  end
end
-- the colours move: Accent = a soft wave of the theme colour, Rainbow = every colour
local function paintArray(t)
  local n = 0
  for i, r in ipairs(arrayRows) do
    if r.bg.Visible then
      n = n + 1
      local c
      if UI.arrayStyle == "Rainbow" then c = Color3.fromHSV(((t * 0.15) + i * 0.06) % 1, 0.55, 1)
      elseif UI.arrayStyle == "White" then c = TEXT
      else c = ACCENT:Lerp(TEXT, (math.sin(t * 2.2 - i * 0.45) + 1) * 0.18) end
      r.text.TextColor = c
      r.bar.BackgroundColor = c
    end
  end
end

-- ---------------------------------------------------------------- the window
local gui = Create("LocalGui")
gui.Name = "ModMenu"
gui.Enabled = false
gui.DisplayOrder = 10

local screen = uis.GetScreenSize()
local W = math.min(400, math.max(300, (screen.X or 640) - 40))
local H = math.min(240, math.max(170, (screen.Y or 360) - 50))
local SIDE_W, LIST_W = 80, 126
local DETAIL_W = W - SIDE_W - LIST_W - 8

local win = new("Frame", gui, { BackgroundColor = WIN, Size = UDim2.fromOffset(W, H), Draggable = true })
win.Position = UI.x and UDim2.fromOffset(math.max(0, math.min(UI.x, (screen.X or 640) - 60)), math.max(0, math.min(UI.y, (screen.Y or 360) - 30)))
  or UDim2.fromOffset(math.floor(((screen.X or 640) - W) / 2), math.floor(((screen.Y or 360) - H) / 2))
corner(win, 7)
local winStroke = stroke(win, ACCENT, 0.6)
win.DragEnded:Connect(function() UI.x, UI.y = win.Position.X.Offset, win.Position.Y.Offset save() end)

-- title bar: logo, name, how many are on, search, close
local logo = new("ImageLabel", win, { Image = "luancher:logo", ScaleType = "Fit", Position = UDim2.fromOffset(8, 5), Size = UDim2.fromOffset(13, 13), Active = false })
label(win, "Mod Menu", { Position = UDim2.fromOffset(25, 4), Size = UDim2.fromOffset(60, 15), TextSize = 9, TextColor = TEXT })
local countLabel = label(win, "", { Position = UDim2.fromOffset(84, 4), Size = UDim2.fromOffset(70, 15), TextColor = FAINT })
local search = new("TextBox", win, { Position = UDim2.new(1, -150, 0, 4), Size = UDim2.fromOffset(122, 15), BackgroundColor = PANEL,
  PlaceholderText = "⌕  Search modules", TextColor = TEXT })
corner(search, 4)
stroke(search, LINE)
local closeBtn = new("TextButton", win, { Position = UDim2.new(1, -23, 0, 4), Size = UDim2.fromOffset(16, 15), Text = "✕",
  BackgroundColor = PANEL, TextColor = DIM })
corner(closeBtn, 4)
new("Frame", win, { Position = UDim2.fromOffset(0, 23), Size = UDim2.new(1, 0, 0, 1), BackgroundColor = LINE, Active = false })

refreshTitle = function()
  countLabel.Text = enabledCount() .. " / " .. #modules .. " on"
end

-- left: categories
local side = new("Frame", win, { Position = UDim2.fromOffset(4, 28), Size = UDim2.fromOffset(SIDE_W, H - 32), BackgroundColor = SIDE })
corner(side, 5)
local sideList = new("Frame", side, { Position = UDim2.fromOffset(4, 4), Size = UDim2.new(1, -8, 1, -8), BackgroundTransparency = 1 })
new("ListLayout", sideList).Padding = UDim.new(0, 2)

-- middle: modules
local listPanel = new("Frame", win, { Position = UDim2.fromOffset(SIDE_W + 6, 28), Size = UDim2.fromOffset(LIST_W, H - 32), BackgroundColor = PANEL })
corner(listPanel, 5)
local listHead = label(listPanel, "", { Position = UDim2.fromOffset(6, 2), Size = UDim2.new(1, -12, 0, 13), TextColor = ACCENT })
local list = new("ScrollingFrame", listPanel, { Position = UDim2.fromOffset(3, 16), Size = UDim2.new(1, -6, 1, -19), BackgroundTransparency = 1 })
new("ListLayout", list).Padding = UDim.new(0, 2)

-- right: the chosen module
local detail = new("Frame", win, { Position = UDim2.fromOffset(SIDE_W + LIST_W + 8, 28), Size = UDim2.fromOffset(DETAIL_W - 4, H - 32), BackgroundColor = PANEL })
corner(detail, 5)
local detailBody = new("ScrollingFrame", detail, { Position = UDim2.fromOffset(6, 4), Size = UDim2.new(1, -10, 1, -8), BackgroundTransparency = 1 })

-- ---------------------------------------------------------------- categories
local sideButtons = {}
local showList, selectModule, showModule
local function sideButton(name, icon, order, isCat)
  local b = new("TextButton", sideList, { Size = UDim2.new(1, 0, 0, 15), Text = "", BackgroundColor = SIDE, LayoutOrder = order, AutoButtonColor = false })
  corner(b, 4)
  local bar = new("Frame", b, { Position = UDim2.fromOffset(0, 3), Size = UDim2.fromOffset(2, 9), BackgroundColor = ACCENT, Active = false, Visible = false })
  local t = label(b, icon .. " " .. name, { Position = UDim2.fromOffset(6, 0), Size = UDim2.new(1, -8, 1, 0), TextColor = DIM })
  local n = label(b, "", { Position = UDim2.fromOffset(0, 0), Size = UDim2.new(1, -4, 1, 0), TextColor = FAINT, TextXAlignment = Enum.TextXAlignment.Right })
  b.MouseEnter:Connect(function() if UI.cat ~= name then b.BackgroundColor = ROW end end)
  b.MouseLeave:Connect(function() if UI.cat ~= name then b.BackgroundColor = SIDE end end)
  b.MouseButton1Click:Connect(function()
    click()
    search.Text = ""
    UI.cat = name
    save()
    showList()
    if name ~= "Settings" then showModule(selected) end
  end)
  sideButtons[name] = { b = b, bar = bar, t = t, n = n, isCat = isCat }
end
for i, cat in ipairs(CATEGORIES) do sideButton(cat, CAT_ICON[cat] or "•", i, true) end
new("Frame", sideList, { Size = UDim2.new(1, 0, 0, 1), BackgroundColor = LINE, LayoutOrder = 50, Active = false })
sideButton("Active", "●", 60)
sideButton("Settings", "⚙", 70)

refreshSidebar = function()
  for name, s in pairs(sideButtons) do
    local sel = UI.cat == name and search.Text == ""
    s.b.BackgroundColor = sel and accentMix(0.16) or SIDE
    s.bar.Visible = sel
    s.t.TextColor = sel and TEXT or DIM
    if s.isCat then
      local on = enabledCount(name)
      s.n.Text = on > 0 and tostring(on) or ""
      s.n.TextColor = on > 0 and ACCENT or FAINT
    elseif name == "Active" then
      local on = enabledCount()
      s.n.Text = on > 0 and tostring(on) or ""
      s.n.TextColor = ACCENT
    end
  end
end

-- ---------------------------------------------------------------- module rows
local rows = {}          -- module -> its row in the list now shown
local selected = UI.sel and byName[UI.sel] or nil

refreshRow = function(m)
  local r = rows[m]
  if not r then return end
  local sel = selected == m
  r.b.BackgroundColor = m.enabled and accentMix(sel and 0.32 or 0.22) or (sel and ROW_HOVER or ROW)
  r.t.TextColor = m.enabled and TEXT or DIM
  r.dot.BackgroundColor = m.enabled and ACCENT or FAINT
  r.key.Text = m.key and ("[" .. m.key .. "]") or ""
  r.s.Enabled = sel
end

local function addRow(m, order)
  local b = new("TextButton", list, { Size = UDim2.new(1, -4, 0, 14), Text = "", BackgroundColor = ROW, LayoutOrder = order, AutoButtonColor = false })
  corner(b, 3)
  local s = stroke(b, ACCENT, 0.35)
  local dot = new("Frame", b, { Position = UDim2.fromOffset(5, 5), Size = UDim2.fromOffset(4, 4), BackgroundColor = FAINT, Active = false })
  corner(dot, 2)
  local t = label(b, m.name, { Position = UDim2.fromOffset(13, 0), Size = UDim2.new(1, -30, 1, 0) })
  local key = label(b, "", { Position = UDim2.fromOffset(0, 0), Size = UDim2.new(1, -13, 1, 0), TextColor = FAINT, TextXAlignment = Enum.TextXAlignment.Right })
  local more = new("TextButton", b, { AnchorPoint = Vector2.new(1, 0), Position = UDim2.new(1, -1, 0, 1), Size = UDim2.fromOffset(11, 12),
    Text = "›", BackgroundTransparency = 1, TextColor = FAINT })
  rows[m] = { b = b, s = s, dot = dot, t = t, key = key }
  b.MouseEnter:Connect(function() if not m.enabled and selected ~= m then b.BackgroundColor = ROW_HOVER end end)
  b.MouseLeave:Connect(function() refreshRow(m) end)
  b.MouseButton1Click:Connect(function() click() setEnabled(m, not m.enabled) end)
  b.MouseButton2Click:Connect(function() click() selectModule(m) end)
  more.MouseButton1Click:Connect(function() click() selectModule(m) end)
  refreshRow(m)
end

local function matches(m, q)
  q = q:lower()
  return m.name:lower():find(q, 1, true) or (m.desc or ""):lower():find(q, 1, true) or m.cat:lower():find(q, 1, true)
end

local showSettingsPage
showList = function()
  list:ClearAllChildren()
  new("ListLayout", list).Padding = UDim.new(0, 2)
  rows = {}
  local q = search.Text or ""
  local shown = {}
  if q ~= "" then
    for _, m in ipairs(modules) do if matches(m, q) then shown[#shown + 1] = m end end
    listHead.Text = "⌕ " .. #shown .. " found"
  elseif UI.cat == "Active" then
    for _, m in ipairs(modules) do if m.enabled then shown[#shown + 1] = m end end
    listHead.Text = "● Active  " .. #shown
  elseif UI.cat == "Settings" then
    listHead.Text = "⚙ Menu"
    label(list, "How the menu looks and opens. Module settings: right click a module.", { Size = UDim2.new(1, -4, 0, 30),
      TextWrapped = true, TextColor = FAINT, TextYAlignment = Enum.TextYAlignment.Top })
  else
    shown = byCat[UI.cat] or byCat[CATEGORIES[1]]
    listHead.Text = (CAT_ICON[UI.cat] or "") .. " " .. UI.cat .. "  " .. #shown
  end
  table.sort(shown, function(a, b) return a.name < b.name end)
  for i, m in ipairs(shown) do addRow(m, i) end
  if #shown == 0 and UI.cat == "Active" and q == "" then
    label(list, "Nothing is on yet. Left click a module to turn it on.", { Size = UDim2.new(1, -4, 0, 30), TextWrapped = true, TextColor = FAINT })
  elseif #shown == 0 and q ~= "" then
    label(list, "No module matches \"" .. q .. "\".", { Size = UDim2.new(1, -4, 0, 20), TextWrapped = true, TextColor = FAINT })
  end
  refreshSidebar()
  if UI.cat == "Settings" and q == "" then showSettingsPage() end
end
search:GetPropertyChangedSignal("Text"):Connect(function() showList() end)

-- ---------------------------------------------------------------- the settings of one module
local function changed(m, id)
  persist(m)
  if m.enabled and m.onChange then local ok, err = pcall(m.onChange, m, id) if not ok then warn(m.name .. ": " .. tostring(err)) end end
end

local function fieldTitle(text, order)
  label(detailBody, text, { Size = UDim2.new(1, -4, 0, 10), TextColor = FAINT, LayoutOrder = order })
end

local listening = nil   -- the module whose key bind waits for a key
local bindButton = nil

local function control(m, set, order)
  local v = m.values[set.id]
  if set.type == "toggle" then
    local o = new("Toggle", detailBody, { Size = UDim2.new(1, -4, 0, 13), Text = set.text, Value = v == true, LayoutOrder = order, AccentColor = ACCENT })
    o.Toggled:Connect(function(nv) m.values[set.id] = nv changed(m, set.id) end)
  elseif set.type == "slider" then
    local o = new("Slider", detailBody, { Size = UDim2.new(1, -4, 0, 20), Text = set.text, LayoutOrder = order, AccentColor = ACCENT })
    o.Min, o.Max, o.Step, o.Value = set.min, set.max, set.step, v
    o.ValueChanged:Connect(function(nv) m.values[set.id] = nv changed(m, set.id) end)
  elseif set.type == "dropdown" then
    fieldTitle(set.text or set.id, order)
    local o = new("Dropdown", detailBody, { Size = UDim2.new(1, -4, 0, 13), Options = set.options, Selected = v, LayoutOrder = order + 1,
      BackgroundColor = ROW, AccentColor = ACCENT })
    corner(o, 3)
    o.SelectionChanged:Connect(function(nv) m.values[set.id] = nv changed(m, set.id) end)
  elseif set.type == "text" then
    fieldTitle(set.text or set.id, order)
    local o = new("TextBox", detailBody, { Size = UDim2.new(1, -4, 0, 13), PlaceholderText = set.text, Text = tostring(v or ""), LayoutOrder = order + 1,
      BackgroundColor = ROW })
    corner(o, 3)
    o.FocusLost:Connect(function() m.values[set.id] = o.Text changed(m, set.id) end)
  end
end

local detailToggle = nil
refreshDetails = function(m)
  if m and m == selected and detailToggle then
    detailToggle.Text = m.enabled and "ON" or "OFF"
    detailToggle.BackgroundColor = m.enabled and ACCENT or ROW
    detailToggle.TextColor = m.enabled and WIN or DIM
  end
end

local function clearDetail()
  listening = nil
  detailBody:ClearAllChildren()
  local l = new("ListLayout", detailBody)
  l.Padding = UDim.new(0, 3)
  detailToggle = nil
end

showModule = function(m)
  clearDetail()
  if not m then
    label(detailBody, "Mod Menu", { Size = UDim2.new(1, -4, 0, 14), TextSize = 10, TextColor = ACCENT, LayoutOrder = 1 })
    label(detailBody, "Left click a module to turn it on or off.\nRight click it (or ›) for its settings and key bind.\n\n"
      .. (UI.openKey or "Insert") .. " or /menu opens this window, /toggle Name switches a module from chat.",
      { Size = UDim2.new(1, -4, 0, 70), TextWrapped = true, TextColor = DIM, TextYAlignment = Enum.TextYAlignment.Top, LayoutOrder = 2 })
    return
  end
  -- head: name, category, ON / OFF
  local head = new("Frame", detailBody, { Size = UDim2.new(1, -4, 0, 16), BackgroundTransparency = 1, LayoutOrder = 1 })
  label(head, m.name, { Size = UDim2.new(1, -36, 1, 0), TextSize = 10, TextColor = TEXT })
  local tg = new("TextButton", head, { AnchorPoint = Vector2.new(1, 0), Position = UDim2.new(1, 0, 0, 1), Size = UDim2.fromOffset(30, 13), Text = "",
    AutoButtonColor = false })
  corner(tg, 6)
  detailToggle = tg
  refreshDetails(m)
  tg.MouseButton1Click:Connect(function() click() setEnabled(m, not m.enabled) end)
  label(detailBody, (CAT_ICON[m.cat] or "") .. " " .. m.cat, { Size = UDim2.new(1, -4, 0, 9), TextColor = ACCENT, LayoutOrder = 2 })
  if m.desc and m.desc ~= "" then
    local lines = math.max(1, math.ceil(#m.desc * 4.6 / math.max(40, DETAIL_W - 20)))
    label(detailBody, m.desc, { Size = UDim2.new(1, -4, 0, lines * 9 + 2), TextWrapped = true, TextColor = DIM,
      TextYAlignment = Enum.TextYAlignment.Top, LayoutOrder = 3 })
  end
  new("Frame", detailBody, { Size = UDim2.new(1, -4, 0, 1), BackgroundColor = LINE, LayoutOrder = 4, Active = false })
  for i, set in ipairs(m.settings or {}) do control(m, set, 10 + i * 3) end
  if not m.settings or #m.settings == 0 then
    label(detailBody, "No settings.", { Size = UDim2.new(1, -4, 0, 10), TextColor = FAINT, LayoutOrder = 10 })
  end
  -- key bind: click, then press a key (Esc = cancel, Delete / Backspace = no key)
  new("Frame", detailBody, { Size = UDim2.new(1, -4, 0, 1), BackgroundColor = LINE, LayoutOrder = 900, Active = false })
  local kb = new("TextButton", detailBody, { Size = UDim2.new(1, -4, 0, 14), LayoutOrder = 901, BackgroundColor = ROW, TextColor = TEXT,
    Text = "⌨  Bind: " .. (m.key or "none") })
  corner(kb, 3)
  bindButton = kb
  kb.MouseButton1Click:Connect(function()
    click()
    listening = m
    kb.Text = "Press a key…  (Esc cancel, Del clear)"
    kb.BackgroundColor = accentMix(0.3)
  end)
  local reset = new("TextButton", detailBody, { Size = UDim2.new(1, -4, 0, 13), LayoutOrder = 902, BackgroundColor = PANEL, TextColor = FAINT,
    Text = "Reset settings" })
  corner(reset, 3)
  stroke(reset, LINE)
  reset.MouseButton1Click:Connect(function()
    click()
    for _, set in ipairs(m.settings or {}) do m.values[set.id] = set.default changed(m, set.id) end
    showModule(m)
  end)
end

selectModule = function(m)
  local old = selected
  selected = m
  UI.sel = m and m.name or nil
  save()
  if old then refreshRow(old) end
  if m then refreshRow(m) end
  showModule(m)
end

uis.InputBegan:Connect(function(input)
  if not listening or not gui.Enabled then return end
  local name = input.Name
  if input.UserInputType ~= Enum.UserInputType.Keyboard or not name then return end
  local m = listening
  listening = nil
  if name == "Escape" then
    -- keep the old key
  elseif name == "Delete" or name == "Backspace" then bindKey(m, nil)
  else bindKey(m, name) end
  if bindButton then bindButton.Text = "⌨  Bind: " .. (m.key or "none") bindButton.BackgroundColor = ROW end
  refreshRow(m)
end)

-- ---------------------------------------------------------------- the menu's own settings page
local openBind
showSettingsPage = function()
  clearDetail()
  label(detailBody, "Menu settings", { Size = UDim2.new(1, -4, 0, 14), TextSize = 10, TextColor = ACCENT, LayoutOrder = 1 })
  local function toggle(text, key, order, after)
    local o = new("Toggle", detailBody, { Size = UDim2.new(1, -4, 0, 13), Text = text, Value = UI[key] == true, LayoutOrder = order, AccentColor = ACCENT })
    o.Toggled:Connect(function(v) UI[key] = v save() if after then after() end end)
  end
  toggle("Active list (top right)", "array", 2, refreshArray)
  fieldTitle("List colours", 3)
  local st = new("Dropdown", detailBody, { Size = UDim2.new(1, -4, 0, 13), Options = { "Accent", "Rainbow", "White" }, Selected = UI.arrayStyle,
    LayoutOrder = 4, BackgroundColor = ROW, AccentColor = ACCENT })
  corner(st, 3)
  st.SelectionChanged:Connect(function(v) UI.arrayStyle = v save() end)
  toggle("Notifications on toggle", "toasts", 5)
  toggle("Click sounds", "sounds", 6)
  fieldTitle("Open the menu with", 7)
  local kb = new("TextButton", detailBody, { Size = UDim2.new(1, -4, 0, 14), LayoutOrder = 8, BackgroundColor = ROW, TextColor = TEXT, Text = "⌨  " .. UI.openKey })
  corner(kb, 3)
  kb.MouseButton1Click:Connect(function()
    click()
    kb.Text = "Press a key…"
    local conn
    conn = uis.InputBegan:Connect(function(input)
      if input.UserInputType ~= Enum.UserInputType.Keyboard or not input.Name then return end
      conn:Disconnect()
      if input.Name ~= "Escape" then UI.openKey = input.Name save() openBind() end
      kb.Text = "⌨  " .. UI.openKey
    end)
  end)
  new("Frame", detailBody, { Size = UDim2.new(1, -4, 0, 1), BackgroundColor = LINE, LayoutOrder = 20, Active = false })
  local off = new("TextButton", detailBody, { Size = UDim2.new(1, -4, 0, 14), LayoutOrder = 21, BackgroundColor = ROW, TextColor = TEXT, Text = "Turn every module off" })
  corner(off, 3)
  off.MouseButton1Click:Connect(function()
    click()
    for _, m in ipairs(modules) do if m.enabled then setEnabled(m, false, true) end end
    say("Every module is off")
  end)
  local pos = new("TextButton", detailBody, { Size = UDim2.new(1, -4, 0, 14), LayoutOrder = 22, BackgroundColor = ROW, TextColor = TEXT, Text = "Center the window" })
  corner(pos, 3)
  pos.MouseButton1Click:Connect(function()
    click()
    local s = uis.GetScreenSize()
    win.Position = UDim2.fromOffset(math.floor(((s.X or 640) - W) / 2), math.floor(((s.Y or 360) - H) / 2))
    UI.x, UI.y = nil, nil
    save()
  end)
  label(detailBody, #modules .. " modules · the accent is the Luancher theme colour", { Size = UDim2.new(1, -4, 0, 18), TextWrapped = true,
    TextColor = FAINT, LayoutOrder = 30 })
end

-- ---------------------------------------------------------------- open / close
local function setOpen(open)
  if open == gui.Enabled then return end
  gui.Enabled = open
  if open then
    Services.CursorService.Unlock()
    refreshTitle()
    showList()
    if UI.cat ~= "Settings" then showModule(selected) end
    -- a short slide in
    local p = win.Position
    win.Position = UDim2.fromOffset(p.X.Offset, p.Y.Offset + 8)
    Services.TweenService.Create(win, { Time = 0.16, Style = Enum.EasingStyle.Quad, Direction = Enum.EasingDirection.Out }, { Position = p }):Play()
  else
    listening = nil
    Services.CursorService.Lock()
  end
end
closeBtn.MouseButton1Click:Connect(function() click() setOpen(false) end)

local menuBind
openBind = function()
  if menuBind then menuBind:Delete() end
  local ok, b = pcall(Services.BindService.CreateBind, { bind = UI.openKey, bindstart = function()
    if listening then return end
    setOpen(not gui.Enabled)
  end })
  if ok then menuBind = b else UI.openKey = "Insert" menuBind = Services.BindService.CreateBind({ bind = "Insert", bindstart = function() setOpen(not gui.Enabled) end }) end
end
openBind()
Services.CursorService.Locked:Connect(function() if gui.Enabled then gui.Enabled = false listening = nil end end)
chat.CreateCommand("menu", function() setOpen(true) end, "Open the mod menu")
-- /toggle Name in chat (like Meteor's .toggle)
chat.CreateCommand("toggle", function(args)
  local m = args[1] and byName[args[1]]
  if not m then for n, mm in pairs(byName) do if args[1] and n:lower() == args[1]:lower() then m = mm end end end
  if m then setEnabled(m, not m.enabled) chat.Show(m.name .. (m.enabled and " on" or " off")) else chat.Show("No module " .. tostring(args[1])) end
end, "Turn a module on or off: /toggle KillAura")

-- restore modules and binds from the last game
for _, m in ipairs(modules) do
  if m.key then bindKey(m, m.key) end
  if m.wantOn then setEnabled(m, true, true) end
end
refreshTitle()
refreshArray()
say(UI.openKey .. " or /menu opens it. " .. #modules .. " modules")

-- ---------------------------------------------------------------- tick loop
local clock = 0
while true do
  if ps.InGame() then
    for _, m in ipairs(modules) do
      if m.enabled and m.onTick then
        local ok, err = pcall(m.onTick, m)
        if not ok then warn(m.name .. ": " .. tostring(err)) setEnabled(m, false) end
      end
    end
  end
  clock = clock + 0.05
  paintArray(clock)
  waitTicks(1)
end
end
menu()
