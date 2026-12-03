-- itemeditor.lua: an item editor like the server plugins. Press K (also in your inventory) to open it.
-- Edits the item in your hand: name and lore with & colours (&6&lGold bold, &#FF8800 hex), count, durability,
-- unbreakable, enchantment glint, any enchantment at any level, and the full item data in /give syntax.
-- Changing items needs creative mode, or a singleplayer world (works in survival there too).
local Create = Services.InstanceService.Create
local items = Services.ItemService
local ACCENT = Color3.fromHex("#3DDC84")
local MUTED = Color3.fromRGB(150, 158, 175)
local KEY = Enum.KeyCode.K

local function notify(t) Services.NotificationService.Notify({ title = "Item editor", text = t }) end

local gui = Create("LocalGui")
gui.Name = "ItemEditor"
gui.ShowOn = { Enum.ShowOn.Game, Enum.ShowOn.Inventory }
gui.Enabled = false

local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(280, 352)
win.Position = UDim2.new(0.5, -140, 0.5, -176)
win.BackgroundColor = Color3.fromRGB(22, 26, 35)
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.5

local function label(parent, text, x, y, w, color)
  local l = Create("TextLabel", parent)
  l.Position = UDim2.fromOffset(x, y)
  l.Size = UDim2.fromOffset(w or 120, 12)
  l.BackgroundTransparency = 1
  l.TextXAlignment = Enum.TextXAlignment.Left
  l.TextColor = color or MUTED
  l.Text = text
  return l
end
local function box(parent, x, y, w, placeholder)
  local b = Create("TextBox", parent)
  b.Position = UDim2.fromOffset(x, y)
  b.Size = UDim2.fromOffset(w, 16)
  b.PlaceholderText = placeholder or ""
  b.Text = ""
  return b
end
local function button(parent, text, x, y, w, fn)
  local b = Create("TextButton", parent)
  b.Position = UDim2.fromOffset(x, y)
  b.Size = UDim2.fromOffset(w, 16)
  b.Text = text
  Create("Corner", b).CornerRadius = UDim.new(0, 3)
  b.MouseButton1Click:Connect(fn)
  return b
end

local icon = Create("ItemIcon", win)
icon.Position = UDim2.fromOffset(8, 6)
icon.Size = UDim2.fromOffset(18, 18)
local title = label(win, "Item editor", 30, 6, 160, ACCENT)
local sub = label(win, "", 30, 16, 240)
button(win, "×", 258, 4, 16, function() gui.Enabled = false; Services.CursorService.Lock() end)

label(win, "Name (& colours)", 8, 30)
local nameBox = box(win, 8, 42, 264, "&6&lMy sword")

label(win, "Lore (one line per box)", 8, 62)
local loreBoxes = {}
for i = 1, 4 do loreBoxes[i] = box(win, 8, 74 + (i - 1) * 18, 264, i == 1 and "&7First line" or "") end

local count = Create("Slider", win)
count.Position = UDim2.fromOffset(8, 148); count.Size = UDim2.fromOffset(128, 24)
count.Text = "Count"; count.Min, count.Max, count.Step, count.Value = 1, 99, 1, 1
local dmg = Create("Slider", win)
dmg.Position = UDim2.fromOffset(144, 148); dmg.Size = UDim2.fromOffset(128, 24)
dmg.Text = "Durability"; dmg.Min, dmg.Max, dmg.Step, dmg.Value = 0, 100, 1, 100

local unbreak = Create("Toggle", win)
unbreak.Position = UDim2.fromOffset(8, 176); unbreak.Size = UDim2.fromOffset(128, 16); unbreak.Text = "Unbreakable"
local glint = Create("Dropdown", win)
glint.Position = UDim2.fromOffset(144, 176); glint.Size = UDim2.fromOffset(128, 16)
glint.Options = { "Glint: default", "Glint: on", "Glint: off" }; glint.Selected = "Glint: default"

-- Enchantments: pick one, type a level, Add. The list below shows what the item will have.
label(win, "Enchantments", 8, 198)
local enchPick = Create("Dropdown", win)
enchPick.Position = UDim2.fromOffset(8, 210); enchPick.Size = UDim2.fromOffset(150, 16)
local levelBox = box(win, 162, 210, 40, "level")
local enchList = Create("ScrollingFrame", win)
enchList.Position = UDim2.fromOffset(8, 230); enchList.Size = UDim2.fromOffset(264, 48)
enchList.BackgroundTransparency = 0.6
Create("ListLayout", enchList).Padding = UDim.new(0, 1)

label(win, "/give data (paste one and press Give)", 8, 284)
local giveBox = box(win, 8, 296, 264, "diamond_sword[enchantments={sharpness:5}]")

local current = nil        -- data of the held item
local enchants = {}        -- { {Id, Level}, ... } as edited

local function short(id) return (tostring(id):gsub("^minecraft:", "")) end

local function showEnchants()
  for _, c in ipairs(enchList:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  for i, e in ipairs(enchants) do
    local row = Create("Frame", enchList)
    row.Size = UDim2.new(1, -6, 0, 14); row.BackgroundTransparency = 1; row.LayoutOrder = i
    label(row, short(e.Id) .. " " .. e.Level, 2, 1, 200, Color3.fromRGB(190, 160, 255))
    local x = button(row, "x", 240, 0, 16, function() table.remove(enchants, i); showEnchants() end)
    x.Size = UDim2.fromOffset(16, 14)
  end
end

button(win, "Add", 206, 210, 66, function()
  local id = enchPick.Selected
  if not id or id == "" then notify("Pick an enchantment") return end
  local lv = tonumber(levelBox.Text) or 1
  for _, e in ipairs(enchants) do if short(e.Id) == id then e.Level = lv; showEnchants() return end end
  enchants[#enchants + 1] = { Id = id, Level = lv }
  showEnchants()
end)

local function load()
  current = items.GetItemData()
  local can, why = items.CanEditItems()
  sub.Text = can and ("Applies in " .. why) or ("Read only: " .. tostring(why))
  sub.TextColor = can and MUTED or Color3.fromRGB(255, 120, 100)
  if not current then
    title.Text = "Item editor: hold an item"
    icon.Item = nil
    return
  end
  icon.Item = current.Id
  title.Text = current.DisplayName
  nameBox.Text = current.Name or ""
  for i = 1, 4 do loreBoxes[i].Text = current.Lore[i] or "" end
  count.Max = math.max(current.MaxStack or 64, 1)
  count.Value = current.Count
  if current.MaxDamage then
    dmg.Visible = true
    dmg.Max = current.MaxDamage
    dmg.Value = current.MaxDamage - current.Damage
  else
    dmg.Visible = false
  end
  unbreak.Value = current.Unbreakable == true
  glint.Selected = current.Glint == nil and "Glint: default" or (current.Glint and "Glint: on" or "Glint: off")
  local isBook = current.Id == "minecraft:enchanted_book"
  enchants = {}
  for _, e in ipairs(isBook and current.StoredEnchantments or current.Enchantments) do enchants[#enchants + 1] = { Id = e.Id, Level = e.Level } end
  showEnchants()
  giveBox.Text = current.Give .. (current.Count > 1 and (" " .. current.Count) or "")
end

local function apply()
  if not current then notify("Hold an item first") return end
  local lore = {}
  for i = 1, 4 do if loreBoxes[i].Text ~= "" then lore[#lore + 1] = loreBoxes[i].Text end end
  local list = {}
  for _, e in ipairs(enchants) do list[#list + 1] = { Id = e.Id, Level = e.Level } end
  local changes = {
    Name = nameBox.Text, Lore = lore, Count = count.Value, Unbreakable = unbreak.Value,
    Glint = glint.Selected == "Glint: on" or (glint.Selected == "Glint: default" and "default" or false),
  }
  if current.Id == "minecraft:enchanted_book" then changes.StoredEnchantments = list else changes.Enchantments = list end
  if current.MaxDamage then changes.Damage = current.MaxDamage - dmg.Value end
  local ok, err = pcall(items.EditItem, changes)
  if ok then notify("Item changed") else notify(tostring(err)) end
  wait(0.1)
  load()
end

button(win, "Apply", 8, 318, 84, apply)
button(win, "Give /give data", 96, 318, 100, function()
  local ok, err = pcall(items.GiveItem, giveBox.Text)
  if ok then notify("Item made") else notify(tostring(err)) end
  wait(0.1)
  load()
end)
button(win, "Reload", 200, 318, 72, load)
label(win, "Copy: select the /give box, Ctrl+A, Ctrl+C", 8, 338, 264)

local okList, all = pcall(items.GetEnchantmentList)
if okList then
  local opts = {}
  for _, id in ipairs(all) do opts[#opts + 1] = short(id) end
  enchPick.Options = opts
  enchPick.Selected = opts[1]
end

Services.BindService.CreateBind({
  bind = KEY,
  bindtype = Enum.BindType.Press,
  bindstart = function()
    gui.Enabled = not gui.Enabled
    if gui.Enabled then load(); Services.CursorService.Unlock() else Services.CursorService.Lock() end
  end,
})
notify("Press K to edit the item in your hand")
