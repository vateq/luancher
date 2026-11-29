-- account_menu.lua: offline account manager in the multiplayer menu and the main menu.
-- A MinecraftGui: its buttons, text box and list look like the game's own menus.
-- The window can be dragged by its title. Remembers the list of names (StorageService).
-- ShowOn decides where the gui is visible: Game (default), MainMenu, Multiplayer, Pause, Inventory, Chat, Hud, Everywhere.
local Create = Services.InstanceService.Create
local acc = Services.AccountService
local store = Services.StorageService
local ACCENT = Color3.fromHex("#3DDC84")
local notify = function(t) Services.NotificationService.Notify({ title = "Accounts", text = t }) end

local gui = Create("MinecraftGui")
gui.Name = "AccountManager"
gui.ShowOn = { Enum.ShowOn.Multiplayer, Enum.ShowOn.MainMenu }

-- A fixed button in the top-right corner: shows / hides the window.
local toggle = Create("TextButton", gui)
toggle.AnchorPoint = Vector2.new(1, 0)
toggle.Position = UDim2.new(1, -4, 0, 4)
toggle.Size = UDim2.fromOffset(90, 20)
toggle.Text = "Accounts"

-- Draggable window.
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(180, 170)
win.Position = UDim2.new(1, -184, 0, 28)
win.BackgroundColor = Color3.fromRGB(0, 0, 0)
win.BackgroundTransparency = 0.35
win.BorderColor = Color3.fromRGB(160, 160, 160)
win.Draggable = true
win.Visible = false
toggle.MouseButton1Click:Connect(function() win.Visible = not win.Visible end)

local title = Create("TextLabel", win)
title.Size = UDim2.new(1, -8, 0, 14)
title.Position = UDim2.fromOffset(4, 2)
title.TextXAlignment = Enum.TextXAlignment.Left
title.TextColor = ACCENT

local function refreshTitle() title.Text = "Now: " .. tostring(acc.GetName()) end
refreshTitle()

local box = Create("TextBox", win)
box.Position = UDim2.fromOffset(4, 18)
box.Size = UDim2.new(1, -52, 0, 20)
box.PlaceholderText = "new name"
box.Text = ""

local list = Create("ScrollingFrame", win)
list.Position = UDim2.fromOffset(4, 42)
list.Size = UDim2.new(1, -8, 1, -46)
list.BackgroundTransparency = 1
list.BorderSize = 0
Create("ListLayout", list).Padding = UDim.new(0, 2)

local names = store.Get("accounts", store.Get("konta", {}))

local function use(name)
  local ok, err = pcall(acc.SetName, name)
  if ok then refreshTitle() notify("Account: " .. name) else notify(tostring(err)) end
end

local rebuild
rebuild = function()
  for _, c in ipairs(list:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  for i, name in ipairs(names) do
    local row = Create("Frame", list)
    row.Size = UDim2.new(1, -4, 0, 20)
    row.BackgroundTransparency = 1
    row.LayoutOrder = i
    local b = Create("TextButton", row)
    b.Size = UDim2.new(1, -22, 1, 0)
    b.Text = name
    b.MouseButton1Click:Connect(function() use(name) end)
    local x = Create("TextButton", row)
    x.Position = UDim2.new(1, -20, 0, 0)
    x.Size = UDim2.fromOffset(20, 20)
    x.Text = "x"
    x.MouseButton1Click:Connect(function()
      table.remove(names, i)
      store.Set("accounts", names)
      rebuild()
    end)
  end
end

local add = Create("TextButton", win)
add.Position = UDim2.new(1, -46, 0, 18)
add.Size = UDim2.fromOffset(42, 20)
add.Text = "Add"
add.MouseButton1Click:Connect(function()
  local n = box.Text:gsub("%s", "")
  if #n < 3 or #n > 16 then notify("Name: 3-16 characters") return end
  table.insert(names, n)
  store.Set("accounts", names)
  box.Text = ""
  rebuild()
  use(n)
end)

rebuild()

-- Services.SidebarService.GetLines()
-- Services.PlayerService.GetName() -- returns string "xVateQ"