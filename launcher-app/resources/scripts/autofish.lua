-- autofish.lua: J toggles automatic fishing. Casting and reeling are a normal right click
-- (ItemService.Interact); FishService only says when a fish bites. The window shows what you caught.
-- It also watches the rod: when it is almost broken it takes another one or stops. No bite for 45 s = cast again.
local Create = Services.InstanceService.Create
local fs, items, ps = Services.FishService, Services.ItemService, Services.PlayerService
local ACCENT = Color3.fromHex("#3DDC84")
local on, caught, lastCatchAt, castAt = false, 0, -1000, 0
local loot = {}

-- ---------------------------------------------------------------- window
local gui = Create("LocalGui")
gui.Name = "AutoFish"
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(170, 150)
win.Position = UDim2.new(1, -180, 1, -170)
win.BackgroundColor = Color3.fromRGB(20, 24, 33)
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local title = Create("TextLabel", win)
title.Position = UDim2.fromOffset(6, 3)
title.Size = UDim2.new(1, -12, 0, 12)
title.TextXAlignment = Enum.TextXAlignment.Left
title.TextColor = ACCENT
local delay = Create("Slider", win)
delay.Position = UDim2.fromOffset(6, 18)
delay.Size = UDim2.new(1, -12, 0, 22)
delay.Text = "Reel delay (ticks)"
delay.Min, delay.Max, delay.Step, delay.Value = 0, 10, 1, 2
local lines = {}
for i = 1, 7 do
  local l = Create("TextLabel", win)
  l.Position = UDim2.fromOffset(6, 42 + (i - 1) * 14)
  l.Size = UDim2.new(1, -12, 0, 12)
  l.TextXAlignment = Enum.TextXAlignment.Left
  l.Text = ""
  lines[i] = l
end

local function refresh()
  title.Text = "Fishing (J): " .. (on and "ON" or "off") .. "  ·  " .. caught
  local sorted = {}
  for name, n in pairs(loot) do sorted[#sorted + 1] = { name, n } end
  table.sort(sorted, function(a, b) return a[2] > b[2] end)
  for i = 1, #lines do lines[i].Text = sorted[i] and (sorted[i][2] .. "x " .. sorted[i][1]) or "" end
end
refresh()

-- ---------------------------------------------------------------- rod
local function goodRod()
  for _, it in items.GetItems() do
    if it.Id == "minecraft:fishing_rod" and (not it.Durability or it.Durability > 3) then return it end
  end
end

local function cast()
  if not on then return end
  local rod = goodRod()
  if not rod then
    on = false refresh()
    Services.NotificationService.Notify({ title = "Fishing", text = "No fishing rod (or all are almost broken)" })
    return
  end
  if items.GetSelectedSlot() ~= rod.Slot then rod:Select() waitTicks(2) end
  if not fs.GetHook() then items.Interact() end
  castAt = Services.RunService.GetTick()
end

fs.OnBite:Connect(function()
  if not on then return end
  waitTicks(delay.Value)
  items.Interact()                                -- reel in
end)
fs.OnCatch:Connect(function()
  caught = caught + 1
  lastCatchAt = os.clock()
  refresh()
  if on then wait(0.6) cast() end
end)
-- Whatever lands in the inventory right after a catch is loot.
items.OnItemAmountChange:Connect(function(old, new, item)
  if new > old and os.clock() - lastCatchAt < 3 and item.Id ~= "minecraft:fishing_rod" then
    loot[item.Name] = (loot[item.Name] or 0) + (new - old)
    refresh()
  end
end)

Services.BindService.CreateBind({ bind = Enum.KeyCode.J, bindstart = function()
  on = not on
  refresh()
  if on then cast() end
end })

-- Safety net: the bobber disappeared, or nothing bit for 45 s.
while true do
  wait(1)
  if on and ps.InGame() then
    local hook = fs.GetHook()
    local now = Services.RunService.GetTick()
    if not hook then wait(1) if on and not fs.GetHook() then cast() end
    elseif now - castAt > 45 * 20 and not fs.IsBiting() then items.Interact() wait(0.8) cast() end
  end
end
