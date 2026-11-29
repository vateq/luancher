-- explorer.lua: an explorer for the live game. Left: the `game` tree (Entities, Players, Blocks, Inventory, World,
-- Camera, LocalPlayer, UserInterface), the Services and the open menu. Right: every property of the selection.
-- Click a node to see its properties, click again (or right-click) to open it. "Copy" copies the properties as text.
-- J hides / shows the window, M frees the mouse. Values refresh every second.
local Create = Services.InstanceService.Create
local ACCENT = Color3.fromHex("#3DDC84")
local BG, BG2, ROW, SEL = Color3.fromRGB(18, 21, 29), Color3.fromRGB(26, 31, 43), Color3.fromRGB(26, 31, 43), Color3.fromRGB(36, 60, 92)
local DIM, TEXT, KEY = Color3.fromRGB(139, 147, 167), Color3.fromRGB(226, 230, 238), Color3.fromRGB(150, 200, 255)
local es, ps, game_ = Services.EntityService, Services.PlayerService, Services.GameService

local gui = Create("LocalGui")
gui.ShowOn = Enum.ShowOn.Everywhere

local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(440, 260)
win.Position = UDim2.fromOffset(40, 40)
win.BackgroundColor = BG
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.5

local title = Create("TextLabel", win)
title.Position = UDim2.fromOffset(8, 2)
title.Size = UDim2.new(1, -80, 0, 16)
title.TextXAlignment = Enum.TextXAlignment.Left
title.TextColor = ACCENT
title.Text = "Explorer"

local copyBtn = Create("TextButton", win)
copyBtn.Position = UDim2.new(1, -62, 0, 3)
copyBtn.Size = UDim2.fromOffset(38, 14)
copyBtn.Text = "Copy"
local close = Create("TextButton", win)
close.Position = UDim2.new(1, -20, 0, 3)
close.Size = UDim2.fromOffset(16, 14)
close.Text = "×"

local tree = Create("ScrollingFrame", win)
tree.Position = UDim2.fromOffset(6, 20)
tree.Size = UDim2.fromOffset(180, 234)
tree.BackgroundColor = BG2
Create("ListLayout", tree).Padding = UDim.new(0, 0)

local props = Create("ScrollingFrame", win)
props.Position = UDim2.fromOffset(190, 20)
props.Size = UDim2.fromOffset(244, 234)
props.BackgroundColor = BG2
Create("ListLayout", props).Padding = UDim.new(0, 0)

-- ---------------------------------------------------------------- data
local function fmt(v)
  local t = type(v)
  if t == "string" then return string.format("%q", v) end
  if t == "number" then return (v == math.floor(v)) and tostring(v) or string.format("%.3f", v) end
  if t == "table" then
    if getmetatable(v) == Vector3 then return "Vector3(" .. tostring(v) .. ")" end
    local n = 0
    for _ in pairs(v) do n = n + 1 end
    return n == 0 and "{}" or ("{" .. n .. " fields}")
  end
  return tostring(v)
end

-- Properties of an entity / block / item object: its raw data plus the extra uppercase fields.
local function objectProps(o)
  local out = {}
  local d = rawget(o, "_d")
  if d then
    for k, raw in pairs(d) do
      if type(k) == "string" and k:match("^%u") then
        local ok, v = pcall(function() return o[k] end)   -- vectors become Vector3
        out[#out + 1] = { k, ok and v or raw }
      else
        out[#out + 1] = { tostring(k), raw }
      end
    end
  else
    for k, v in pairs(o) do if type(k) == "string" then out[#out + 1] = { k, v } end end
  end
  table.sort(out, function(a, b) return a[1] < b[1] end)
  return out
end

local function tableProps(t)
  local out = {}
  for k, v in pairs(t) do out[#out + 1] = { tostring(k), v } end
  table.sort(out, function(a, b) return a[1] < b[1] end)
  return out
end

-- Nodes: { name, children = function() -> nodes, props = function() -> {{key, value}} }
local function serviceNode(name, svc)
  return {
    name = name, icon = "◆",
    props = function()
      local out = {}
      for k, v in pairs(svc) do
        if type(k) == "string" then out[#out + 1] = { k, type(v) == "function" and "function" or v } end
      end
      table.sort(out, function(a, b) return a[1] < b[1] end)
      return out
    end,
  }
end

local function entityNode(e)
  return { name = string.format("%s  %.0fm", e.Name, e.Distance or 0), icon = e.TypeName == "Player" and "☺" or "●",
    props = function() e:Refresh() return objectProps(e) end,
    children = function()
      local out = {}
      for _, key in ipairs({ "Armor", "MainHand", "OffHand", "Item", "Effects", "BoundingBox" }) do
        local v = e[key]
        if type(v) == "table" and next(v) ~= nil then
          out[#out + 1] = { name = key, icon = "▫", props = function() return tableProps(e[key] or {}) end }
        end
      end
      return out
    end }
end

local isUi = Services.InstanceService.IsInstance

local WORLD_KEYS = { "Time", "ClockTime", "Day", "IsDay", "IsRaining", "IsThundering", "Dimension", "Biome", "Fps", "Server",
  "IsSingleplayer", "PlayerCount", "Light" }
local CAMERA_KEYS = { "Position", "LookVector", "Yaw", "Pitch", "FieldOfView", "Perspective" }

local function keysProps(o, keys)
  local out = {}
  for _, k in ipairs(keys) do
    local ok, v = pcall(function() return o[k] end)
    out[#out + 1] = { k, ok and v or "?" }
  end
  return out
end

-- One node for anything in the game tree: folders, entities, blocks, items and UI objects.
local nodeOf
local function childNodes(list, limit)
  local out = {}
  for i, c in ipairs(list or {}) do
    if i > (limit or 60) then break end
    out[#out + 1] = nodeOf(c)
  end
  return out
end

nodeOf = function(o)
  if isUi(o) then
    return { name = o.Name .. "  (" .. o.ClassName .. ")", icon = o:IsA("Gui") and "▣" or "▫",
      props = function() return tableProps(o:GetProperties()) end,
      children = #o:GetChildren() > 0 and function() return childNodes(o:GetChildren()) end or nil }
  end
  if type(o) == "table" and o.ClassName == "Block" then
    return { name = string.format("%s  %d %d %d", o.Name or o.Id, o.X, o.Y, o.Z), icon = "■", props = function() return objectProps(o) end }
  end
  if type(o) == "table" and rawget(o, "_d") and o.Id and o.Distance then return entityNode(o) end
  if type(o) == "table" and o.Slot and o.Count then
    return { name = o.Slot .. ": " .. o.Name .. (o.Count > 1 and (" ×" .. o.Count) or ""), icon = "▪", props = function() return tableProps(o) end }
  end
  local name = tostring(o.Name)
  if name == "World" then return { name = name, icon = "◍", props = function() return keysProps(o, WORLD_KEYS) end } end
  if name == "Camera" then return { name = name, icon = "◎", props = function() return keysProps(o, CAMERA_KEYS) end } end
  if name == "LocalPlayer" or o.ClassName == "LocalPlayer" then
    return { name = "LocalPlayer", icon = "☺", props = function()
      if not game:IsInGame() then return { { "InGame", false } } end
      return objectProps(es.GetEntity(o.Id))
    end }
  end
  local limit = name == "Entities" and 40 or 80
  local node = { name = name, icon = "▣",
    props = function()
      local out = { { "ClassName", o.ClassName } }
      local ok, kids = pcall(o.GetChildren)
      out[#out + 1] = { "Children", ok and #kids or 0 }
      for _, k in ipairs({ "Target", "LocalPlayer" }) do
        local okv, v = pcall(function() return o[k] end)
        if okv and v ~= nil then out[#out + 1] = { k, type(v) == "table" and (v.Name or "object") or v } end
      end
      return out
    end,
    children = function() return childNodes(o:GetChildren(), limit) end }
  return node
end

local ROOT = { nodeOf(game),
  { name = "Services", icon = "◆", props = function()
      local out = {}
      for k in pairs(Services) do out[#out + 1] = { k, "service" } end
      table.sort(out, function(a, b) return a[1] < b[1] end)
      return out
    end,
    children = function()
      local names = {}
      for k, v in pairs(Services) do if type(v) == "table" then names[#names + 1] = k end end
      table.sort(names)
      local out = {}
      for _, k in ipairs(names) do out[#out + 1] = serviceNode(k, Services[k]) end
      return out
    end },
  { name = "Menu", icon = "▤", props = function()
      local out = {
        { "IsInGame", game_.IsInGame() }, { "CurrentMenuId", game_.CurrentMenuId() },
        { "CurrentMenuName", game_.CurrentMenuName() }, { "CurrentMenuTitle", game_.CurrentMenuTitle() },
        { "CurrentMenuClass", game_.CurrentMenuClass() },
      }
      for k, v in pairs(game_.GetServer()) do out[#out + 1] = { "Server." .. k, v } end
      return out
    end },
}

-- ---------------------------------------------------------------- tree UI
local open = { ["1"] = true }   -- path -> true (the game node starts open)
local selected, selectedPath = nil, nil

local function showProps()
  for _, c in ipairs(props:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  if not selected then return end
  local ok, list = pcall(selected.props)
  if not ok then list = { { "error", tostring(list) } } end
  title.Text = "Explorer  ·  " .. selected.name
  for i, kv in ipairs(list) do
    local row = Create("Frame", props)
    row.Size = UDim2.new(1, -4, 0, 11)
    row.BackgroundTransparency = 1
    row.LayoutOrder = i
    local k = Create("TextLabel", row)
    k.Size = UDim2.new(0.42, 0, 1, 0)
    k.TextXAlignment = Enum.TextXAlignment.Left
    k.TextSize = 7
    k.TextColor = KEY
    k.Text = kv[1]
    local v = Create("TextLabel", row)
    v.Position = UDim2.new(0.42, 0, 0, 0)
    v.Size = UDim2.new(0.58, 0, 1, 0)
    v.TextXAlignment = Enum.TextXAlignment.Left
    v.TextSize = 7
    v.TextColor = TEXT
    v.Text = fmt(kv[2])
  end
end

local rebuildTree
local order = 0
local function addRow(node, depth, path)
  order = order + 1
  local row = Create("TextButton", tree)
  row.Size = UDim2.new(1, -4, 0, 12)
  row.LayoutOrder = order
  row.TextXAlignment = Enum.TextXAlignment.Left
  row.TextSize = 7
  row.AutoButtonColor = true
  row.BackgroundColor = selectedPath == path and SEL or ROW
  local arrow = node.children and (open[path] and "▾ " or "▸ ") or "   "
  row.Text = string.rep("  ", depth) .. arrow .. (node.icon or "") .. " " .. node.name
  row.TextColor = node.children and TEXT or DIM
  row.MouseButton1Click:Connect(function()
    if node.children and (selectedPath == path or not node.props) then open[path] = not open[path] end
    selected, selectedPath = node, path
    showProps()
    rebuildTree()
  end)
  row.MouseButton2Click:Connect(function()
    if node.children then open[path] = not open[path] rebuildTree() end
  end)
  if node.children and open[path] then
    local ok, kids = pcall(node.children)
    if ok then for i, c in ipairs(kids) do addRow(c, depth + 1, path .. "/" .. i .. c.name) end end
  end
end

rebuildTree = function()
  for _, c in ipairs(tree:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  order = 0
  for i, n in ipairs(ROOT) do addRow(n, 0, tostring(i)) end
end

copyBtn.MouseButton1Click:Connect(function()
  if not selected then return end
  local lines = { selected.name }
  local ok, list = pcall(selected.props)
  if ok then for _, kv in ipairs(list) do lines[#lines + 1] = kv[1] .. " = " .. fmt(kv[2]) end end
  Services.ClipboardService.Set(table.concat(lines, "\n"))
  Services.NotificationService.Notify({ title = "Explorer", text = "Copied " .. (#lines - 1) .. " properties" })
end)
close.MouseButton1Click:Connect(function()
  Services.CursorService.Lock()
  Services.BindService.ClearBinds()
  gui:Destroy()
end)
Services.BindService.CreateBind({ bind = Enum.KeyCode.J, bindtype = Enum.BindType.Press,
  bindstart = function() win.Visible = not win.Visible end })
Services.BindService.CreateBind({ bind = Enum.KeyCode.M, bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end })
game_.OnMenuChange:Connect(function() if selected and selected.name == "Menu" then showProps() end end)

if game:IsInGame() then Services.CursorService.Unlock() end
rebuildTree()
while not gui:IsDestroyed() do
  wait(1)
  if win.Visible and selected then showProps() end
end
