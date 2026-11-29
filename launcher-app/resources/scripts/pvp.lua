-- pvp.lua: aim assist, player ESP, auto hit with smart crits and auto armor, with a see-through menu.
--   Right Ctrl   open / close the menu (friends list and the on/off switches)
--   right mouse button (hold, with a sword in hand)   aim assist: silently look at the nearest enemy within 5 blocks
-- Friends and teammates (the same scoreboard team) are never targeted and are green in the ESP; enemies are red.
-- This replaces aim_assist.lua; do not run both (they use the same button).

------------------------------------------------------------------ settings
local MENU_KEY = Enum.KeyCode.RightControl
local AIM_KEY = Enum.UserInputType.MouseButton2   -- right mouse button
local AIM_RANGE = 5          -- blocks
local AIM_SPEED = 0          -- degrees per tick; 0 = instant, 25 = smooth
local HIT_RANGE = 3.0        -- blocks (the vanilla reach)
local ESP_RANGE = 64
local ENEMY = Color3.fromRGB(255, 70, 70)
local FRIEND = Color3.fromRGB(70, 230, 110)

local Players, Camera, Player = Services.Players, Services.CameraService, Services.PlayerService
local Items, Inv, Storage = Services.ItemService, Services.InventoryService, Services.StorageService
local Create = Services.InstanceService.Create

local cfg = Storage.Get("pvp", { friends = {}, aim = true, esp = true, autohit = false, autoarmor = false })
local function save() Storage.Set("pvp", cfg) end

------------------------------------------------------------------ who is a friend
local function isFriendName(name)
  name = tostring(name):lower()
  for _, f in ipairs(cfg.friends) do if f:lower() == name then return true end end
  return false
end

local function isAlly(p)
  if isFriendName(p.Name) then return true end
  local ok, mate = pcall(Services.ScoreboardService.IsTeammate, p)
  return ok and mate == true
end

local function isMe(p) return p.Name == Player.GetName() end

-- The nearest enemy player within range, or nil.
local function nearestEnemy(range)
  local best
  for _, p in ipairs(Players.GetPlayers()) do
    if not isMe(p) and p.Alive ~= false and (p.Health or 1) > 0 and p.Distance <= range and not isAlly(p) then
      if not best or p.Distance < best.Distance then best = p end
    end
  end
  return best
end

------------------------------------------------------------------ aim assist (hold right mouse button with a sword)
local aimId
local function holdingSword()
  local it = Items.GetHeldItem()
  return it ~= nil and not it.Empty and (it.Id or ""):match("_sword$") ~= nil
end
local function stopAim()
  if aimId then Camera.ClearSilentLook() end
  aimId = nil
end

Services.BindService.CreateBind({
  bind = AIM_KEY, bindtype = Enum.BindType.Hold, name = "Aim assist",
  whileactive = function()
    if not cfg.aim or not holdingSword() then stopAim() return end
    local target = nearestEnemy(AIM_RANGE)
    if not target then stopAim() return end
    if target.Id ~= aimId then
      aimId = target.Id
      Camera.SilentLookAt(target, nil, AIM_SPEED)   -- keeps following the player while it moves
    end
  end,
  bindend = stopAim,
})

------------------------------------------------------------------ player ESP
local boxes = {}   -- entity Id -> drawing

local function clearEsp()
  for id, d in pairs(boxes) do d:Remove() boxes[id] = nil end
end

local function updateEsp()
  if not cfg.esp then clearEsp() return end
  local seen = {}
  for _, p in ipairs(Players.GetPlayers()) do
    if not isMe(p) and p.Distance <= ESP_RANGE then
      seen[p.Id] = true
      local color = isAlly(p) and FRIEND or ENEMY
      local d = boxes[p.Id]
      if not d then
        d = Services.RenderService.DrawBox(p, { Color = color, Thickness = 2, FillTransparency = 0.85 })
        boxes[p.Id] = d
      elseif d.Color ~= color then
        d.Color = color
      end
    end
  end
  for id, d in pairs(boxes) do
    if not seen[id] then d:Remove() boxes[id] = nil end
  end
end

------------------------------------------------------------------ auto hit with smart crits
-- Hits mostly as criticals: while you are in the air it waits for the falling moment of the jump.
-- When you stay on the ground (not holding jump), or cannot crit (water, ladder, riding, flying),
-- it hits normally once the attack is fully charged.
local function autoHit()
  if not cfg.autohit or Services.GameService.CurrentMenuId() ~= "none" then return end
  local target = nearestEnemy(HIT_RANGE)
  if not target then return end
  local c = Player.GetCritState()
  local charge = Items.GetAttackCharge()
  local hit = false
  if Player.CritPossible(0.9) then
    hit = true
  elseif charge >= 0.95 then
    local cannotCrit = c.InWater or c.InLava or c.Climbing or c.Riding or c.Flying or c.Gliding or c.InWeb or c.Levitation
    local stayingDown = c.OnGround and not c.JumpDown
    hit = cannotCrit or stayingDown
  end
  if hit then target:Attack() end
end

------------------------------------------------------------------ auto armor, sword, totem, gapples
local MATERIAL = { leather = 1, golden = 2, copper = 2.5, chainmail = 3, turtle = 3.5, iron = 4, diamond = 6, netherite = 7 }
local PIECES = { { "helmet", 40 }, { "chestplate", 39 }, { "leggings", 38 }, { "boots", 37 } }   -- armor slot numbers
local SWORD = { wooden = 4, golden = 4, stone = 5, copper = 5.5, iron = 6, diamond = 7, netherite = 8 }

local function itemName(it) return (it.Id or ""):gsub("^minecraft:", "") end
local function ench(it, e) return it.Enchantments and it.Enchantments[e] or 0 end
local function healthFrac(it)
  if not it.MaxDurability or it.MaxDurability <= 0 then return 1 end
  return (it.Durability or it.MaxDurability) / it.MaxDurability
end

local function armorScore(it, piece)
  if not it or it.Empty then return 0 end
  local name = itemName(it)
  local mat = name:match("^(%a+)_" .. piece .. "$")
  if not mat or not MATERIAL[mat] then return 0 end
  if healthFrac(it) < 0.05 then return 0.1 end            -- almost broken
  return MATERIAL[mat] + ench(it, "protection") * 0.6 + ench(it, "unbreaking") * 0.02 + healthFrac(it) * 0.01
end

local function swordScore(it)
  if not it or it.Empty then return 0 end
  local mat = itemName(it):match("^(%a+)_sword$")
  if not mat then return 0 end
  local dmg = tonumber(it.AttackDamage) or SWORD[mat] or 4
  local sharp = ench(it, "sharpness")
  return dmg + (sharp > 0 and 0.5 * sharp + 0.5 or 0) + ench(it, "fire_aspect") * 0.3 + healthFrac(it) * 0.01
end

local function menuOk()
  local m = Services.GameService.CurrentMenuId()
  return m == "none" or m == "inventory"
end

-- Does one fix per call (one inventory click at a time), returns true when it moved something.
local function autoArmorStep()
  local items = Items.GetItems()
  local bySlot = {}
  for _, it in ipairs(items) do bySlot[it.Slot] = it end

  -- armor
  for _, pc in ipairs(PIECES) do
    local piece, armorSlot = pc[1], pc[2]
    local cur = armorScore(bySlot[armorSlot], piece)
    local best, bestScore = nil, cur
    for slot = 1, 36 do
      local s = armorScore(bySlot[slot], piece)
      if s > bestScore then best, bestScore = slot, s end
    end
    if best then Inv.MoveItem(best, armorSlot) return true end
  end

  -- best sword to hotbar slot 1
  local bestSword, bestScore = nil, swordScore(bySlot[1])
  for slot = 2, 36 do
    local s = swordScore(bySlot[slot])
    if s > bestScore then bestSword, bestScore = slot, s end
  end
  if bestSword then Inv.SwapSlots(bestSword, 1) return true end

  -- totem to the offhand
  local off = bySlot[41]
  if not (off and itemName(off) == "totem_of_undying") then
    for slot = 1, 36 do
      local it = bySlot[slot]
      if it and itemName(it) == "totem_of_undying" then Inv.ToOffhand(slot) return true end
    end
  end

  -- golden apples to hotbar slot 2 (enchanted ones first)
  local function isGap(it) local n = it and itemName(it) return n == "enchanted_golden_apple" or n == "golden_apple" end
  local function gapRank(it) return itemName(it) == "enchanted_golden_apple" and 2 or 1 end
  local cur = bySlot[2]
  if not isGap(cur) or gapRank(cur) < 2 then
    for slot = 1, 36 do
      local it = bySlot[slot]
      if slot ~= 1 and slot ~= 2 and isGap(it) and (not isGap(cur) or gapRank(it) > gapRank(cur)) then
        Inv.SwapSlots(slot, 2) return true
      end
    end
  end
  return false
end

spawn(function()
  while true do
    if cfg.autoarmor and Player.InGame() and menuOk() then
      local ok, moved = pcall(autoArmorStep)
      if not ok then warn("Auto armor: " .. tostring(moved)) wait(2)
      elseif moved then wait(0.15)                           -- next fix soon
      else wait(0.5) end
    else
      wait(0.5)
    end
  end
end)

------------------------------------------------------------------ main loop
local tick = 0
Services.RunService.Heartbeat:Connect(function()
  if not Player.InGame() then clearEsp() return end
  tick = tick + 1
  if tick % 5 == 0 then updateEsp() end
  autoHit()
end)

------------------------------------------------------------------ menu
local gui = Create("LocalGui")
gui.Enabled = false

local frame = Create("Frame", gui)
frame.Size = UDim2.fromOffset(200, 290)
frame.Position = UDim2.fromOffset(20, 40)
frame.BackgroundColor = Color3.fromRGB(14, 17, 24)
frame.BackgroundTransparency = 0.35
frame.BorderSize = 0
frame.Draggable = true
Create("Corner", frame).CornerRadius = UDim.new(0, 10)
local stroke = Create("Stroke", frame)
stroke.Color, stroke.Thickness, stroke.Transparency = Color3.fromRGB(255, 255, 255), 1, 0.85
local pad = Create("Padding", frame)
pad.PaddingLeft, pad.PaddingRight, pad.PaddingTop, pad.PaddingBottom = UDim.new(0, 10), UDim.new(0, 10), UDim.new(0, 8), UDim.new(0, 8)
Create("ListLayout", frame).Padding = UDim.new(0, 5)

local function label(text, size, color)
  local l = Create("TextLabel", frame)
  l.Size = UDim2.new(1, 0, 0, size + 4)
  l.Text, l.TextSize = text, size
  l.TextColor = color or Color3.fromRGB(235, 238, 245)
  l.TextXAlignment = Enum.TextXAlignment.Left
  return l
end

label("PvP", 11)

local function switch(text, key, onChange)
  local t = Create("Toggle", frame)
  t.Size = UDim2.new(1, 0, 0, 16)
  t.Text = text
  t.AccentColor = FRIEND
  t.Value = cfg[key] == true
  t.Toggled:Connect(function(on)
    cfg[key] = on
    save()
    if onChange then onChange(on) end
  end)
  return t
end

switch("Aim assist (hold right click, sword)", "aim", function(on) if not on then stopAim() end end)
switch("Player ESP", "esp", function(on) if not on then clearEsp() end end)
switch("Auto hit (smart crits)", "autohit")
switch("Auto armor + sword, totem, gapples", "autoarmor")

label("Friends (never targeted)", 8, Color3.fromRGB(160, 168, 185))

local row = Create("Frame", frame)
row.Size = UDim2.new(1, 0, 0, 18)
row.BackgroundTransparency = 1
row.BorderSize = 0
local rowLayout = Create("ListLayout", row)
rowLayout.FillDirection, rowLayout.Padding = Enum.FillDirection.Horizontal, UDim.new(0, 4)

local box = Create("TextBox", row)
box.Size = UDim2.new(1, -48, 0, 18)
box.PlaceholderText = "Nickname"
box.BackgroundTransparency = 0.3
Create("Corner", box).CornerRadius = UDim.new(0, 5)

local addBtn = Create("TextButton", row)
addBtn.Size = UDim2.fromOffset(44, 18)
addBtn.Text = "Add"
addBtn.BackgroundTransparency = 0.3
Create("Corner", addBtn).CornerRadius = UDim.new(0, 5)

local addLook = Create("TextButton", frame)
addLook.Size = UDim2.new(1, 0, 0, 18)
addLook.Text = "Add the player I look at"
addLook.BackgroundTransparency = 0.3
Create("Corner", addLook).CornerRadius = UDim.new(0, 5)

local list = Create("ScrollingFrame", frame)
list.Size = UDim2.new(1, 0, 0, 96)
list.BackgroundColor = Color3.fromRGB(0, 0, 0)
list.BackgroundTransparency = 0.6
list.BorderSize = 0
Create("Corner", list).CornerRadius = UDim.new(0, 6)
local listPad = Create("Padding", list)
listPad.PaddingLeft, listPad.PaddingTop, listPad.PaddingRight = UDim.new(0, 5), UDim.new(0, 4), UDim.new(0, 5)
Create("ListLayout", list).Padding = UDim.new(0, 2)

local refreshList
local function addFriend(name)
  name = string.trim(tostring(name or ""))
  if name == "" or isFriendName(name) then return end
  table.insert(cfg.friends, name)
  save()
  refreshList()
end

local function removeFriend(name)
  for i, f in ipairs(cfg.friends) do
    if f:lower() == name:lower() then table.remove(cfg.friends, i) break end
  end
  save()
  refreshList()
end

refreshList = function()
  list:ClearAllChildren()
  local lp = Create("Padding", list)
  lp.PaddingLeft, lp.PaddingTop, lp.PaddingRight = UDim.new(0, 5), UDim.new(0, 4), UDim.new(0, 5)
  Create("ListLayout", list).Padding = UDim.new(0, 2)
  if #cfg.friends == 0 then
    local empty = Create("TextLabel", list)
    empty.Size = UDim2.new(1, 0, 0, 14)
    empty.Text, empty.TextColor = "No friends yet", Color3.fromRGB(140, 148, 165)
    return
  end
  for _, name in ipairs(cfg.friends) do
    local r = Create("Frame", list)
    r.Size = UDim2.new(1, 0, 0, 16)
    r.BackgroundTransparency = 1
    r.BorderSize = 0
    local l = Create("TextLabel", r)
    l.Size = UDim2.new(1, -20, 1, 0)
    l.Text, l.TextColor = name, FRIEND
    l.TextXAlignment = Enum.TextXAlignment.Left
    local x = Create("TextButton", r)
    x.Size = UDim2.fromOffset(16, 14)
    x.Position = UDim2.new(1, -16, 0, 1)
    x.Text = "x"
    x.BackgroundColor = Color3.fromRGB(120, 40, 40)
    x.BackgroundTransparency = 0.3
    Create("Corner", x).CornerRadius = UDim.new(0, 4)
    x.MouseButton1Click:Connect(function() removeFriend(name) end)
  end
end

addBtn.MouseButton1Click:Connect(function() addFriend(box.Text) box.Text = "" end)
box.FocusLost:Connect(function(enter) if enter then addFriend(box.Text) box.Text = "" end end)
addLook.MouseButton1Click:Connect(function()
  local e = Services.EntityService.GetTarget()
  if e and e.IsPlayer then addFriend(e.Name)
  else Services.ChatService.ActionBar("Look at a player first") end
end)

refreshList()

Services.BindService.CreateBind({ bind = MENU_KEY, name = "PvP menu", bindstart = function()
  gui.Enabled = not gui.Enabled
  if gui.Enabled then Services.CursorService.Unlock() else Services.CursorService.Lock() end
end })

print("PvP: Right Ctrl opens the menu, hold right click with a sword for aim assist")
