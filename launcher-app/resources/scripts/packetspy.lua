-- packetspy.lua: a remote spy for Minecraft packets. Records what the game sends and receives.
--   Left:   every packet type seen, with how many (move_player_pos x120). Click one.
--   Middle: each time that packet was sent / received (newest first). Click one.
--   Right:  its fields, and actions: Resend (incoming: the game handles it again), Block / Unblock the type,
--           Code (Lua code that sends it, to the clipboard), Fields (copy the fields), Hide (hide that type).
--   ● Record / ■ Stop   Clear   All / Out / In   filter box (name or class)   Ticks (shows every-tick packets)
-- K hides / shows the window, M frees the mouse.
local Create = Services.InstanceService.Create
local packets, clip = Services.PacketService, Services.ClipboardService
local ACCENT = Color3.fromHex("#3DDC84")
local BG, BG2, ROW, SEL = Color3.fromRGB(18, 21, 29), Color3.fromRGB(26, 31, 43), Color3.fromRGB(32, 38, 52), Color3.fromRGB(36, 60, 92)
local OUT_C, IN_C, DIM, RED = Color3.fromRGB(120, 190, 255), Color3.fromRGB(255, 190, 110), Color3.fromRGB(139, 147, 167), Color3.fromRGB(255, 93, 108)
local MAX_KEPT, MAX_ROWS = 4000, 80

local gui = Create("LocalGui")
gui.ShowOn = Enum.ShowOn.Everywhere

local W, H = 620, 290
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(W, H)
win.Position = UDim2.fromOffset(20, 20)
win.BackgroundColor = BG
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.5

local title = Create("TextLabel", win)
title.Position = UDim2.fromOffset(8, 2)
title.Size = UDim2.new(1, -40, 0, 16)
title.TextXAlignment = Enum.TextXAlignment.Left
title.TextColor = ACCENT
title.Text = "Packet spy"

local close = Create("TextButton", win)
close.Position = UDim2.new(1, -20, 0, 3)
close.Size = UDim2.fromOffset(16, 14)
close.Text = "×"

local function button(text, x, y, w)
  local b = Create("TextButton", win)
  b.Position = UDim2.fromOffset(x, y)
  b.Size = UDim2.fromOffset(w, 16)
  b.Text = text
  Create("Corner", b).CornerRadius = UDim.new(0, 3)
  return b
end
local function label(x, y, w, text, color)
  local t = Create("TextLabel", win)
  t.Position = UDim2.fromOffset(x, y)
  t.Size = UDim2.fromOffset(w, 14)
  t.TextXAlignment = Enum.TextXAlignment.Left
  t.TextColor = color or DIM
  t.Text = text
  return t
end
local function column(x, y, w, h)
  local f = Create("ScrollingFrame", win)
  f.Position = UDim2.fromOffset(x, y)
  f.Size = UDim2.fromOffset(w, h)
  f.BackgroundColor = BG2
  Create("ListLayout", f).Padding = UDim.new(0, 1)
  return f
end

-- toolbar
local recBtn = button("● Record", 6, 20, 62)
local clearBtn = button("Clear", 72, 20, 40)
local dirBox = Create("Dropdown", win)
dirBox.Position = UDim2.fromOffset(116, 20)
dirBox.Size = UDim2.fromOffset(50, 16)
dirBox.Options = { "All", "Out", "In" }
dirBox.Selected = "All"
local filter = Create("TextBox", win)
filter.Position = UDim2.fromOffset(170, 20)
filter.Size = UDim2.fromOffset(90, 16)
filter.PlaceholderText = "filter..."
filter.Text = ""
local noiseBtn = button("Ticks", 264, 20, 40)
local sortBtn = button("Sort: count", 308, 20, 70)
local BTN_BG = noiseBtn.BackgroundColor

-- columns
local COL_Y, COL_H = 54, H - 60
label(6, 40, 180, "Packets")
local groupList = column(6, COL_Y, 180, COL_H)
local instHead = label(190, 40, 150, "Click a packet")
local instList = column(190, COL_Y, 150, COL_H)
local info = label(344, 40, 270, "Click an instance")
local fieldsBox = column(344, COL_Y, 270, COL_H - 40)

local AY = H - 44
local resendBtn = button("Resend", 344, AY, 52)
local blockBtn = button("Block", 399, AY, 52)
local codeBtn = button("Code", 454, AY, 52)
local copyBtn = button("Fields", 509, AY, 52)
local hideBtn = button("Hide", 564, AY, 50)
local status = label(344, H - 24, 270, "")

-- ---------------------------------------------------------------- state
local kept = {}            -- packet summaries, oldest first
local lastId = 0
local recording = false
local selGroup, selPacket = nil, nil   -- group key ("Outgoing|move_player_pos"), packet summary
local blocked, hidden = {}, {}
local sortByCount = true
local dirty = true
local function say(t) status.Text = t end

local function fmt(v)
  if type(v) == "table" then
    if getmetatable(v) == Vector3 then return tostring(v) end
    local parts, n = {}, 0
    for k, x in pairs(v) do
      n = n + 1
      if n > 4 then parts[#parts + 1] = "…" break end
      parts[#parts + 1] = (type(k) == "number" and "" or (tostring(k) .. "=")) .. (type(x) == "table" and "{…}" or tostring(x))
    end
    return "{" .. table.concat(parts, ", ") .. "}"
  end
  return tostring(v)
end

local function clearBox(box)
  for _, c in ipairs(box:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
end

local function showFields(p)
  clearBox(fieldsBox)
  if not p then info.Text = "Click an instance" return end
  info.Text = (p.Direction == "Outgoing" and "→ " or "← ") .. p.Class .. string.format("  #%d  %.2fs", p.Id, p.Time)
  local ok, fields = pcall(packets.GetFields, p)
  if not ok then say("Gone: " .. tostring(fields)) return end
  local keys = {}
  for k in pairs(fields) do keys[#keys + 1] = k end
  table.sort(keys)
  if #keys == 0 then keys = { "(no fields)" } end
  for i, k in ipairs(keys) do
    local row = Create("TextLabel", fieldsBox)
    row.Size = UDim2.new(1, -4, 0, 11)
    row.LayoutOrder = i
    row.TextXAlignment = Enum.TextXAlignment.Left
    row.TextSize = 7
    local v = fields[k]
    row.Text = v == nil and k or (k .. " = " .. fmt(v))
    row.TextColor = Color3.fromRGB(220, 224, 232)
  end
end

local NOISE = { client_tick_end = true, keep_alive = true, ping = true, pong = true, bundle_delimiter = true }
local showNoise = false
local function keyOf(p) return p.Direction .. "|" .. p.Name end
local function matches(p)
  if hidden[keyOf(p)] then return false end
  if not showNoise and NOISE[p.Name] then return false end
  local d = dirBox.Selected
  if d == "Out" and p.Direction ~= "Outgoing" then return false end
  if d == "In" and p.Direction ~= "Incoming" then return false end
  local f = filter.Text:lower()
  if f ~= "" and not p.Name:find(f, 1, true) and not p.Class:lower():find(f, 1, true) then return false end
  return true
end

-- Rows are made once and reused (recreating them every refresh would eat clicks made while recording).
local function rowPool(box, onClick)
  local rows, data = {}, {}
  return function(i)
    if not rows[i] then
      local b = Create("TextButton", box)
      b.Size = UDim2.new(1, -4, 0, 12)
      b.LayoutOrder = i
      b.TextXAlignment = Enum.TextXAlignment.Left
      b.TextSize = 7
      b.MouseButton1Click:Connect(function() if data[i] then onClick(data[i]) end end)
      rows[i] = b
    end
    return rows[i]
  end, data, rows
end

local groupRow, groupData, groupRows = rowPool(groupList, function(g)
  selGroup, selPacket = g.key, nil
  showFields(nil)
  dirty = true
end)
local instRow, instData, instRows = rowPool(instList, function(p)
  selPacket = p
  showFields(p)
  dirty = true
end)

local function rebuild()
  dirty = false
  -- groups
  local groups, order = {}, {}
  for _, p in ipairs(kept) do
    if matches(p) then
      local k = keyOf(p)
      local g = groups[k]
      if not g then g = { key = k, name = p.Name, dir = p.Direction, n = 0, last = 0, blocked = false }; groups[k] = g; order[#order + 1] = g end
      g.n = g.n + 1
      g.last = math.max(g.last, p.Id)
      if p.Blocked then g.blocked = true end
    end
  end
  table.sort(order, function(a, b)
    if sortByCount and a.n ~= b.n then return a.n > b.n end
    if not sortByCount then return a.last > b.last end
    return a.name < b.name
  end)
  local shown = math.min(#order, MAX_ROWS)
  for i = 1, shown do
    local g = order[i]
    local b = groupRow(i)
    groupData[i] = g
    b.Visible = true
    b.BackgroundColor = selGroup == g.key and SEL or ROW
    b.TextColor = (blocked[g.key] or g.blocked) and RED or (g.dir == "Outgoing" and OUT_C or IN_C)
    b.Text = string.format("%s %s  x%d", g.dir == "Outgoing" and "→" or "←", g.name, g.n)
  end
  for i = shown + 1, #groupRows do groupRows[i].Visible = false; groupData[i] = nil end

  -- instances of the selected group
  local n = 0
  if selGroup then
    local g = groups[selGroup]
    instHead.Text = g and string.format("%s  x%d", g.name, g.n) or "(no packets)"
    for i = #kept, 1, -1 do
      local p = kept[i]
      if keyOf(p) == selGroup then
        n = n + 1
        local b = instRow(n)
        instData[n] = p
        b.Visible = true
        b.BackgroundColor = (selPacket and selPacket.Id == p.Id) and SEL or ROW
        b.TextColor = p.Blocked and RED or Color3.fromRGB(220, 224, 232)
        b.Text = string.format("#%d  %7.2fs%s", p.Id, p.Time, p.Blocked and "  blocked" or "")
        if n >= MAX_ROWS then break end
      end
    end
  else
    instHead.Text = "Click a packet"
  end
  for i = n + 1, #instRows do instRows[i].Visible = false; instData[i] = nil end
  title.Text = string.format("Packet spy  ·  %d kept  ·  %d types%s", #kept, #order, recording and "  ·  recording" or "")
end

local function poll()
  local new = packets.GetPackets({ since = lastId, limit = 500 })
  for _, p in ipairs(new) do
    kept[#kept + 1] = p
    if p.Id > lastId then lastId = p.Id end
  end
  while #kept > MAX_KEPT do table.remove(kept, 1) end
  if #new > 0 then dirty = true end
end

-- ---------------------------------------------------------------- buttons
recBtn.MouseButton1Click:Connect(function()
  recording = not recording
  if recording then
    lastId = packets.StartCapture()
    recBtn.Text = "■ Stop"
    say("Recording...")
  else
    poll()
    packets.StopCapture()
    recBtn.Text = "● Record"
    say("Stopped: " .. #kept .. " packets")
  end
  dirty = true
end)
clearBtn.MouseButton1Click:Connect(function()
  kept, selGroup, selPacket, hidden = {}, nil, nil, {}
  showFields(nil)
  dirty = true
end)
dirBox.SelectionChanged:Connect(function() dirty = true end)
noiseBtn.MouseButton1Click:Connect(function()
  showNoise = not showNoise
  noiseBtn.BackgroundColor = showNoise and Color3.fromRGB(31, 92, 62) or BTN_BG
  dirty = true
end)
sortBtn.MouseButton1Click:Connect(function()
  sortByCount = not sortByCount
  sortBtn.Text = sortByCount and "Sort: count" or "Sort: newest"
  dirty = true
end)
filter.FocusLost:Connect(function() dirty = true end)

local function need()
  if not selPacket then say("Select an instance first") return false end
  return true
end
resendBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, err = pcall(packets.Resend, selPacket)
  say(ok and ((selPacket.Direction == "Outgoing" and "Sent " or "Handled ") .. selPacket.Name) or tostring(err))
end)
blockBtn.MouseButton1Click:Connect(function()
  local key = selGroup
  if not key then say("Select a packet first") return end
  local dirName, name = key:match("^(.-)|(.*)$")
  local dir = dirName == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming
  if blocked[key] then
    packets.Unblock(name, dir); blocked[key] = nil; say("Unblocked " .. name); blockBtn.Text = "Block"
  else
    packets.Block(name, dir); blocked[key] = true; say("Blocked " .. name); blockBtn.Text = "Unblock"
  end
  dirty = true
end)
codeBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, code = pcall(packets.ToCode, selPacket)
  if ok then clip.Set(code) say("Code copied") else say(tostring(code)) end
end)
copyBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, text = pcall(packets.ToString, selPacket)
  if ok then clip.Set(text) say("Fields copied") else say(tostring(text)) end
end)
hideBtn.MouseButton1Click:Connect(function()
  if not selGroup then say("Select a packet first") return end
  hidden[selGroup] = true
  say("Hidden " .. selGroup:gsub("^.-|", "") .. " (Clear shows it again)")
  selGroup, selPacket = nil, nil
  showFields(nil)
  dirty = true
end)
close.MouseButton1Click:Connect(function()
  if recording then packets.StopCapture() end
  Services.CursorService.Lock()
  gui:Destroy()
  Services.BindService.ClearBinds()
end)

Services.BindService.CreateBind({ bind = Enum.KeyCode.K, bindtype = Enum.BindType.Press,
  bindstart = function() win.Visible = not win.Visible end })
Services.BindService.CreateBind({ bind = Enum.KeyCode.M, bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end })

Services.CursorService.Unlock()
rebuild()
while not gui:IsDestroyed() do
  if recording then poll() end
  if dirty and win.Visible then rebuild() end
  if selGroup then blockBtn.Text = blocked[selGroup] and "Unblock" or "Block" end
  wait(0.25)
end
