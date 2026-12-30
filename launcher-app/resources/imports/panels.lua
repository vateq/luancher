-- Create draggable tabbed windows and searchable lists with a fixed number of rows.
-- Example
--   local Panels = require("panels")
--   local win = Panels.Window("Palette   /   K for cursor")
--   local tab = win:Tab("Colors")
--   win:Search(tab, { "Blue", "Green", "Red" }, print)
--   win:BindCursor(Enum.KeyCode.K)

local create, offset = Services.InstanceService.Create, UDim2.fromOffset
local Panels, Window = {}, {}
local function finite(n) return type(n) == "number" and math.abs(n) < math.huge end
local function live(parent)
  return type(parent) == "table" and type(parent.IsDestroyed) == "function" and not parent:IsDestroyed()
end
Window.__index = Window

-- Place a regular Instance inside a page. Coordinates and sizes are in UI pixels.
function Panels.Place(parent, kind, x, y, width, height, text)
  assert(live(parent), "Panels.Place: expected a live parent")
  assert(finite(x) and finite(y) and finite(width) and finite(height), "Panels.Place: expected finite coordinates and size")
  local object
  local ok, err = pcall(function()
    object = create(kind, parent)
    object.Position, object.Size = offset(x, y), offset(width, height)
    if text then object.Text = text end
  end)
  if not ok then
    if object then object:Destroy() end
    error("Panels.Place: " .. tostring(err), 2)
  end
  return object
end

-- Window(title, width?, height?) returns a window. Content starts below the title and tab strip.
function Panels.Window(title, width, height)
  width, height = width or 280, height or 220
  assert(title == nil or type(title) == "string", "Panels.Window: expected a title")
  assert(finite(width) and width >= 120 and finite(height) and height >= 80,
    "Panels.Window: expected a size of at least 120 by 80")
  local root = create("LocalGui")
  root.ShowOn = Enum.ShowOn.Everywhere
  local frame = create("Frame", root)
  frame.Size = offset(width, height)
  frame.Position = UDim2.new(0.5, -math.floor(width/2), 0.5, -math.floor(height/2))
  frame.Draggable = true
  create("Corner", frame).CornerRadius = UDim.new(0, 7)
  local caption = Panels.Place(frame, "TextLabel", 8, 2, width-16, 16, title)
  local theme = Services.RenderService.GetThemeColor()
  caption.TextColor = theme
  local win = setmetatable({ Root=root, Frame=frame, Width=width-16, Height=height-48,
    Theme=theme, Caption=caption, pages={}, tabs={}, connections={} }, Window)
  win:On(root.Destroying, function()
    win.Closed = true
    if win.bind then win.bind:Delete() win.bind = nil end
    for _, c in ipairs(win.connections) do c:Disconnect() end
    win.connections = {}
  end)
  return win
end

-- On(signal, callback) tracks a connection until the window is destroyed.
function Window:On(signal, callback)
  assert(not self.Closed, "Window.On: this window is closed")
  assert(type(signal) == "table" and type(signal.Connect) == "function" and type(callback) == "function",
    "Window.On: expected a signal and callback")
  local c = signal:Connect(callback)
  self.connections[#self.connections+1] = c
  return c
end

-- BindCursor(key) binds a cursor toggle for this window. A second call replaces the binding.
function Window:BindCursor(key)
  assert(not self.Closed, "Window.BindCursor: this window is closed")
  local ok, replacement = pcall(Services.BindService.CreateBind, {bind=key, bindstart=function() Services.CursorService.Toggle() end})
  assert(ok, "Window.BindCursor: " .. tostring(replacement))
  if self.bind then self.bind:Delete() end
  self.bind = replacement
end

function Window:Destroy()
  if not self.Closed then self.Root:Destroy() end
end

-- Every(intervalTicks, callback) returns a connection. Passes the current tick to callback.
-- The first call runs on the next Heartbeat. Skips overlapping calls and disconnects when the window closes.
-- A callback already waiting may resume later. Check win.Closed after waiting before changing UI.
-- Example
--   local refresh = win:Every(10, function(tick) label.Text = "Tick " .. tick end)
function Window:Every(intervalTicks, callback)
  assert(type(intervalTicks) == "number" and intervalTicks > 0 and intervalTicks % 1 == 0,
    "Window.Every: expected a positive integer interval in ticks")
  assert(type(callback) == "function", "Window.Every: expected a callback")
  local due, running, connection = 0, false
  connection = self:On(Services.RunService.Heartbeat, function(_, tick)
    if running or tick < due then return end
    due, running = tick + intervalTicks, true
    local ok, err = pcall(callback, tick)
    running = false
    if not ok then
      connection:Disconnect()
      error(err, 0)
    end
  end)
  return connection
end

-- Button(parent, label, x, y, width, callback) returns an 18-pixel button.
function Window:Button(parent, label, x, y, width, callback)
  assert(not self.Closed, "Window.Button: this window is closed")
  assert(type(callback) == "function", "Window.Button: expected a callback")
  assert(live(parent) and finite(x) and finite(y) and finite(width), "Window.Button: invalid parent or geometry")
  local button = Panels.Place(parent, "TextButton", x, y, width, 18, label)
  self:On(button.Activated, callback)
  return button
end

-- CloseButton() adds one X button to the title bar and returns it. Closing releases this window's connections.
-- Example
--   local win = require("panels").Window("Monitor")
--   win:CloseButton()
function Window:CloseButton()
  assert(not self.Closed, "Window.CloseButton: this window is closed")
  if not self.closeButton then
    self.Caption.Size = offset(self.Width-24, 16)
    self.closeButton = self:Button(self.Frame, "X", self.Width-10, 0, 18, function() self:Destroy() end)
  end
  return self.closeButton
end

-- Select(name) makes one tab visible and highlights its button.
function Window:Select(name)
  assert(not self.Closed, "Window.Select: this window is closed")
  assert(self.pages[name], "Window.Select: unknown tab " .. tostring(name))
  self.Selected = name
  for i, button in ipairs(self.tabs) do
    local active = button.Text == name
    self.pages[button.Text].Visible = active
    button.TextColor = active and self.Theme or Color3.fromRGB(203, 209, 224)
  end
end

-- Tab(name) adds a tab and returns its Frame. The first tab is visible by default.
function Window:Tab(name)
  assert(not self.Closed, "Window.Tab: this window is closed")
  assert(type(name) == "string" and name ~= "" and not self.pages[name], "Window.Tab: expected a unique name")
  local count = #self.tabs + 1
  local width = math.floor((self.Width + 4) / count) - 4
  assert(width >= 24, "Window.Tab: no space for another tab")
  local page = Panels.Place(self.Frame, "Frame", 8, 40, self.Width, self.Height)
  page.BackgroundTransparency, page.BorderSize = 1, 0
  self.pages[name] = page
  self.tabs[count] = self:Button(self.Frame, name, 8, 19, width, function() self:Select(name) end)
  for i, button in ipairs(self.tabs) do
    button.Position, button.Size = offset(8+(i-1)*(width+4), 19), offset(width, 18)
  end
  self:Select(self.Selected or name)
  return page
end

-- Search(parent, strings, callback, x?, y?, width?, rows?) builds a paged list and returns its controller.
-- callback(text, originalIndex) receives the unfiltered index. SetItems updates the list without rebuilding UI.
function Window:Search(parent, strings, callback, x, y, width, rows)
  assert(not self.Closed, "Window.Search: this window is closed")
  local function checkItems(items)
    assert(type(items) == "table", "Search.SetItems: expected a list of strings")
    for _, value in ipairs(items) do assert(type(value)=="string", "Search.SetItems: expected strings") end
  end
  checkItems(strings)
  x, y, width, rows = x or 0, y or 0, width or self.Width, rows or 5
  assert(live(parent) and finite(x) and finite(y), "Window.Search: expected a live parent and finite coordinates")
  assert(type(callback) == "function" and finite(width) and width >= 100 and finite(rows) and rows > 0 and rows % 1 == 0,
    "Window.Search: expected a callback, width >= 100 and a positive row count")
  local box = Panels.Place(parent, "TextBox", x, y, width, 18, "")
  box.PlaceholderText = "Search..."
  local view = { Input=box }
  local matches, buttons, page = {}, {}, 1
  local bottom = y + 20*(rows+1)
  local counter = Panels.Place(parent, "TextLabel", x+28, bottom, width-56, 18)
  local function render()
    local pages = math.max(1, math.ceil(#matches/rows))
    page = math.max(1, math.min(page, pages))
    counter.Text = #matches == 0 and "No matches" or page .. " / " .. pages
    for i, button in ipairs(buttons) do
      local index = matches[(page-1)*rows+i]
      button.Visible = index ~= nil
      if index then button.Text = strings[index] end
    end
  end
  local function filter(keepPage)
    local needle = box.Text:lower()
    matches = {}
    if not keepPage then page = 1 end
    for i, text in ipairs(strings) do
      if text:lower():find(needle, 1, true) then matches[#matches+1] = i end
    end
    render()
  end
  for i = 1, rows do
    buttons[i] = self:Button(parent, "", x, y+i*20, width, function()
      local index = matches[(page-1)*rows+i]
      if index then callback(strings[index], index) end
    end)
    buttons[i].TextXAlignment = Enum.TextXAlignment.Left
  end
  self:Button(parent, "<", x, bottom, 25, function() page = page-1 render() end)
  self:Button(parent, ">", x+width-25, bottom, 25, function() page = page+1 render() end)
  self:On(box:GetPropertyChangedSignal("Text"), function() filter(false) end)
  -- SetItems(strings, keepPage?) refreshes matches and optionally stays on the current page.
  -- Example
  --   view:SetItems({"New", "Updated"}, true)
  function view.SetItems(self, items, keepPage)
    -- mPy calls functions stored directly on the controller without an implicit self.
    if self ~= view then items, keepPage = self, items end
    assert(not box:IsDestroyed(), "Search.SetItems: this list is closed")
    checkItems(items)
    strings = items
    filter(keepPage)
  end
  filter()
  return view
end

return Panels
