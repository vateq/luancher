-- packetspy.lua: see, block, edit and resend Minecraft packets.
--
--   Left:    packet types, the newest at the top, with how many were seen (close inventory -> container_close x1).
--   Middle:  click a type: every packet of that type, newest first. Click one.
--   Right:   its fields. Change any value and press "Send edited" to send a changed copy. Resend sends it again as
--            it was (incoming: the game handles it again). Block / Hide work on the whole type.
--
--   Record starts / stops capturing, Pause freezes the lists, Clear empties them. All / Out / In picks the direction,
--   the filter box filters by name or class while you type, Ticks also shows every-tick packets (keep_alive...),
--   Blocked lists blocked and hidden types (click one to undo).
--
-- K hides / shows the window, M frees the mouse, the × button ends the script.
local Create = Services.InstanceService.Create
local packets, clip = Services.PacketService, Services.ClipboardService

local ACCENT = Services.RenderService.GetThemeColor()
local BG, PANEL, ROW, ROW2, SEL = Color3.fromRGB(14, 17, 24), Color3.fromRGB(21, 25, 35), Color3.fromRGB(28, 33, 46),
  Color3.fromRGB(24, 29, 40), Color3.fromRGB(38, 58, 88)
local TEXT, DIM, OUT_C, IN_C, RED = Color3.fromRGB(226, 230, 238), Color3.fromRGB(130, 139, 160),
  Color3.fromRGB(120, 190, 255), Color3.fromRGB(255, 190, 110), Color3.fromRGB(255, 93, 108)
local MAX_KEPT, MAX_ROWS = 5000, 60
local NOISE = { client_tick_end = true, keep_alive = true, ping = true, pong = true, bundle_delimiter = true,
  ping_request = true, pong_response = true, chunk_batch_received = true }

-- ---------------------------------------------------------------- window
local gui = Create("LocalGui")
gui.ShowOn = Enum.ShowOn.Everywhere

local W, H = 800, 370
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(W, H)
win.Position = UDim2.fromOffset(16, 16)
win.BackgroundColor = BG
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 8)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.45

local function frame(parent, x, y, w, h, color)
  local f = Create("Frame", parent)
  f.Position = UDim2.fromOffset(x, y)
  f.Size = UDim2.fromOffset(w, h)
  f.BackgroundColor = color or PANEL
  f.BorderSize = 0
  Create("Corner", f).CornerRadius = UDim.new(0, 5)
  return f
end
local function label(parent, x, y, w, text, color, size)
  local t = Create("TextLabel", parent)
  t.Position = UDim2.fromOffset(x, y)
  t.Size = UDim2.fromOffset(w, 14)
  t.TextXAlignment = Enum.TextXAlignment.Left
  t.TextColor = color or DIM
  t.TextSize = size or 8
  t.Text = text
  return t
end
local function button(parent, text, x, y, w, h)
  local b = Create("TextButton", parent)
  b.Position = UDim2.fromOffset(x, y)
  b.Size = UDim2.fromOffset(w, h or 16)
  b.Text = text
  b.TextSize = 7
  b.BackgroundColor = ROW
  Create("Corner", b).CornerRadius = UDim.new(0, 4)
  return b
end
local function setOn(b, on)
  b.BackgroundColor = on and ACCENT or ROW
  b.TextColor = on and BG or TEXT
end

-- header
local head = frame(win, 0, 0, W, 24, PANEL)
local dot = Create("Frame", head)
dot.Position, dot.Size, dot.BackgroundColor, dot.BorderSize = UDim2.fromOffset(8, 8), UDim2.fromOffset(8, 8), ACCENT, 0
Create("Corner", dot).CornerRadius = UDim.new(0, 4)
label(head, 22, 5, 100, "Packet spy", ACCENT, 9)
local stats = label(head, 100, 5, 420, "", DIM, 7)
local hint = label(head, W - 210, 5, 170, "K hide · M mouse", DIM, 7)
local close = button(head, "×", W - 22, 4, 16, 16)

-- toolbar
local TY = 30
local recBtn = button(win, "● Record", 8, TY, 64)
local pauseBtn = button(win, "Pause", 76, TY, 40)
local clearBtn = button(win, "Clear", 120, TY, 40)
local dirBtns = {}
for i, d in ipairs({ "All", "Out", "In" }) do dirBtns[d] = button(win, d, 168 + (i - 1) * 32, TY, 30) end
local filter = Create("TextBox", win)
filter.Position = UDim2.fromOffset(268, TY)
filter.Size = UDim2.fromOffset(150, 16)
filter.PlaceholderText = "filter: name or class"
filter.Text = ""
filter.TextSize = 7
Create("Corner", filter).CornerRadius = UDim.new(0, 4)
local noiseBtn = button(win, "Ticks", 422, TY, 40)

local blockedBtn = button(win, "Blocked", 466, TY, 50)

-- the two lists: packet types (left) and the packets of the selected type (middle)
local LY = TY + 40
local LH = H - LY - 8
local function list(x, w, title)
  local head = label(win, x + 2, TY + 22, w, title, DIM, 7)
  local box = Create("ScrollingFrame", win)
  box.Position = UDim2.fromOffset(x, LY)
  box.Size = UDim2.fromOffset(w, LH)
  box.BackgroundColor = PANEL
  box.BorderSize = 0
  Create("Corner", box).CornerRadius = UDim.new(0, 5)
  Create("ListLayout", box).Padding = UDim.new(0, 1)
  return box, head
end
local TW, IW = 220, 240
local typeBox, typeHead = list(8, TW, "Packets (newest first)")
local instBox, instHead = list(8 + TW + 6, IW, "Click a packet type")
local LW = TW

-- right pane
local RX = 8 + TW + 6 + IW + 6
local RW = W - RX - 8
local right = frame(win, RX, TY + 22, RW, H - TY - 30, PANEL)
local pTitle = label(right, 8, 6, RW - 16, "Click a packet", TEXT, 9)
local pSub = label(right, 8, 20, RW - 16, "", DIM, 7)
local fieldsBox = Create("ScrollingFrame", right)
fieldsBox.Position = UDim2.fromOffset(6, 38)
fieldsBox.Size = UDim2.fromOffset(RW - 12, H - TY - 30 - 38 - 66)
fieldsBox.BackgroundColor = BG
fieldsBox.BorderSize = 0
Create("Corner", fieldsBox).CornerRadius = UDim.new(0, 4)
Create("ListLayout", fieldsBox).Padding = UDim.new(0, 1)

local AY = H - TY - 30 - 62
local BW = math.floor((RW - 12 - 9) / 4)
local function act(text, col, row) return button(right, text, 6 + (col - 1) * (BW + 3), AY + (row - 1) * 19, BW, 16) end
local resendBtn, editedBtn, blockBtn, hideBtn = act("Resend", 1, 1), act("Send edited", 2, 1), act("Block type", 3, 1), act("Hide type", 4, 1)
local codeBtn, copyBtn, classBtn, resetBtn = act("Copy code", 1, 2), act("Copy fields", 2, 2), act("Copy class", 3, 2), act("Undo edits", 4, 2)
local status = label(right, 8, AY + 40, RW - 16, "", ACCENT, 7)

-- ---------------------------------------------------------------- state
local kept = {}
local lastId = 0
local recording, paused, showNoise = false, false, false
local dirMode = "All"
local selType = nil             -- "Outgoing|container_close": the type shown in the middle
local showBlocked = false
local selected = nil            -- the packet summary on the right
local fieldVals, fieldBoxes = {}, {}
local blocked, hidden = {}, {}
local summaries = {}            -- packet Id -> short text of its fields
local rate = { Outgoing = {}, Incoming = {} }
local dirty = true
local lastFilter = ""
local function say(t, bad) status.Text = t; status.TextColor = bad and RED or ACCENT end
local function keyOf(p) return p.Direction .. "|" .. p.Name end
local function arrow(dir) return dir == "Outgoing" and "→" or "←" end

local function fmt(v, long)
  if type(v) == "table" then
    if getmetatable(v) == Vector3 then
      return string.format("%.2f, %.2f, %.2f", v.X, v.Y, v.Z)
    end
    local parts, n = {}, 0
    for k, x in pairs(v) do
      n = n + 1
      if n > (long and 8 or 3) then parts[#parts + 1] = "…" break end
      parts[#parts + 1] = (type(k) == "number" and "" or (tostring(k) .. "=")) .. (type(x) == "table" and "{…}" or tostring(x))
    end
    return "{" .. table.concat(parts, ", ") .. "}"
  end
  if type(v) == "number" and v ~= math.floor(v) then return string.format("%.3f", v) end
  return tostring(v)
end

-- a one-line summary of a packet's fields (made once, only for rows on screen)
local function summary(p)
  local s = summaries[p.Id]
  if s then return s end
  local ok, f = pcall(packets.GetFields, p)
  if not ok or type(f) ~= "table" then s = "" else
    local keys = {}
    for k, v in pairs(f) do if type(v) ~= "table" or getmetatable(v) == Vector3 then keys[#keys + 1] = k end end
    -- numbers, text and vectors first (x=, slot=, message=), true/false flags last
    table.sort(keys, function(a, b)
      local ba, bb = type(f[a]) == "boolean", type(f[b]) == "boolean"
      if ba ~= bb then return bb end
      return a < b
    end)
    local parts = {}
    for i = 1, math.min(4, #keys) do parts[#parts + 1] = keys[i] .. "=" .. fmt(f[keys[i]]) end
    s = table.concat(parts, "  ")
  end
  summaries[p.Id] = s
  return s
end

local function matches(p)
  if hidden[keyOf(p)] then return false end
  if not showNoise and NOISE[p.Name] then return false end
  if dirMode == "Out" and p.Direction ~= "Outgoing" then return false end
  if dirMode == "In" and p.Direction ~= "Incoming" then return false end
  local f = lastFilter:lower()
  if f ~= "" and not p.Name:find(f, 1, true) and not p.Class:lower():find(f, 1, true) then return false end
  return true
end

-- ---------------------------------------------------------------- rows (made once, reused)
-- pool(box, columns): rows with up to three text columns {x, width}; returns add(n, texts, color, bg, click) and hide(from)
local function pool(box, cols, width)
  local rows, data, labels = {}, {}, {}
  local function add(n, texts, color, bg, click)
    if not rows[n] then
      local b = Create("TextButton", box)
      b.Size = UDim2.new(1, -4, 0, 13)
      b.LayoutOrder = n
      b.Text = ""
      b.AutoButtonColor = true
      b.MouseButton1Click:Connect(function() local d = data[n] if d then d() end end)
      local ls = {}
      for c, xw in ipairs(cols) do
        local t = Create("TextLabel", b)
        t.Position = UDim2.fromOffset(xw[1], 0)
        t.Size = UDim2.fromOffset(xw[2], 13)
        t.TextXAlignment = c == 1 and Enum.TextXAlignment.Left or (xw[3] or Enum.TextXAlignment.Left)
        t.TextSize = 7
        t.Active = false
        t.ClipsDescendants = true
        ls[c] = t
      end
      rows[n], labels[n] = b, ls
    end
    local b, ls = rows[n], labels[n]
    if type(texts) == "string" then texts = { texts } end
    b.Visible = true
    b.BackgroundColor = bg or (n % 2 == 0 and ROW2 or ROW)
    for c = 1, #cols do
      ls[c].Text = texts[c] or ""
      ls[c].TextColor = c == 1 and color or DIM
    end
    ls[1].Size = UDim2.fromOffset(texts[2] and cols[1][2] or width - 12, 13)
    data[n] = click
  end
  local function hide(from) for i = from, #rows do rows[i].Visible = false; data[i] = nil end end
  return add, hide, rows
end
local addType, hideTypes, typeRows = pool(typeBox, { { 4, 150 }, { 150, 62, Enum.TextXAlignment.Right } }, TW)
local addInst, hideInsts, instRows = pool(instBox, { { 4, 44 }, { 50, IW - 58 } }, IW)

-- ---------------------------------------------------------------- right pane
local function clearFields()
  for _, c in ipairs(fieldsBox:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  fieldVals, fieldBoxes = {}, {}
end

local function showPacket(p)
  selected = p
  clearFields()
  if not p then pTitle.Text = "Click a packet"; pSub.Text = "" return end
  pTitle.Text = arrow(p.Direction) .. " " .. p.Name
  pTitle.TextColor = p.Direction == "Outgoing" and OUT_C or IN_C
  pSub.Text = string.format("%s  ·  #%d  ·  %.2fs%s", p.Class, p.Id, p.Time, p.Blocked and "  ·  blocked" or "")
  local ok, fields = pcall(packets.GetFields, p)
  if not ok then say("Gone: " .. tostring(fields), true) return end
  local keys = {}
  for k in pairs(fields) do keys[#keys + 1] = k end
  table.sort(keys)
  if #keys == 0 then label(fieldsBox, 0, 0, 200, "  (no fields)", DIM, 7) end
  for i, k in ipairs(keys) do
    local v = fields[k]
    local line = Create("Frame", fieldsBox)
    line.Size = UDim2.new(1, -4, 0, 15)
    line.LayoutOrder = i
    line.BackgroundColor = i % 2 == 0 and ROW2 or BG
    line.BorderSize = 0
    local kl = label(line, 4, 1, 110, k, DIM, 7)
    kl.Size = UDim2.fromOffset(110, 13)
    local editable = type(v) ~= "table"
    if editable then
      local box = Create("TextBox", line)
      box.Position = UDim2.fromOffset(116, 1)
      box.Size = UDim2.new(1, -120, 0, 13)
      box.TextSize = 7
      box.Text = fmt(v, true)
      box.BackgroundColor = ROW
      fieldVals[k], fieldBoxes[k] = v, box
    else
      local vl = label(line, 116, 1, RW - 140, fmt(v, true), TEXT, 7)
      vl.Size = UDim2.new(1, -120, 0, 13)
    end
  end
  blockBtn.Text = blocked[keyOf(p)] and "Unblock type" or "Block type"
end

-- values typed in the boxes that differ from the packet
local function edits()
  local changes, n = {}, 0
  for k, box in pairs(fieldBoxes) do
    local old, txt = fieldVals[k], box.Text
    if txt ~= fmt(old, true) then
      local v
      if type(old) == "number" then v = tonumber(txt)
      elseif type(old) == "boolean" then v = (txt == "true" or txt == "1")
      else v = txt end
      if v == nil then error(k .. ": expected a number", 0) end
      changes[k] = v
      n = n + 1
    end
  end
  return changes, n
end

-- ---------------------------------------------------------------- lists
local function groupsOf()
  local groups, order = {}, {}
  for _, p in ipairs(kept) do
    if matches(p) then
      local k = keyOf(p)
      local g = groups[k]
      if not g then g = { key = k, name = p.Name, dir = p.Direction, n = 0, last = 0, blocked = false }; groups[k] = g; order[#order + 1] = g end
      g.n = g.n + 1
      if p.Id > g.last then g.last = p.Id end
      if p.Blocked then g.blocked = true end
    end
  end
  table.sort(order, function(a, b) return a.last > b.last end)   -- the type seen most recently at the top
  return order, groups
end

local function rebuild()
  dirty = false
  for d, b in pairs(dirBtns) do setOn(b, d == dirMode) end
  setOn(noiseBtn, showNoise)
  setOn(pauseBtn, paused)
  setOn(blockedBtn, showBlocked)
  local n = 0
  local order, groups = groupsOf()
  if showBlocked then
    typeHead.Text = "Blocked and hidden (click to undo)"
    for key in pairs(blocked) do
      local dir, name = key:match("^(.-)|(.*)$")
      n = n + 1
      addType(n, { arrow(dir) .. " " .. name, "blocked" }, RED, nil, function()
        packets.Unblock(name, dir == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming)
        blocked[key] = nil; say("Unblocked " .. name); dirty = true
      end)
    end
    for key in pairs(hidden) do
      local dir, name = key:match("^(.-)|(.*)$")
      n = n + 1
      addType(n, { arrow(dir) .. " " .. name, "hidden" }, DIM, nil, function() hidden[key] = nil; dirty = true end)
    end
    if n == 0 then n = 1; addType(1, "  Nothing blocked or hidden", DIM) end
  else
    typeHead.Text = string.format("Packets (newest first)  ·  %d types", #order)
    for _, g in ipairs(order) do
      n = n + 1
      if n > MAX_ROWS then break end
      local r = #(rate[g.dir][g.name] or {})
      addType(n, { arrow(g.dir) .. " " .. g.name, "x" .. g.n .. (r > 0 and ("  " .. r .. "/s") or "") },
        (blocked[g.key] or g.blocked) and RED or (g.dir == "Outgoing" and OUT_C or IN_C),
        selType == g.key and SEL or nil, function() selType = g.key; dirty = true end)
    end
    if n == 0 then n = 1; addType(1, recording and "  Waiting for packets..." or "  Press ● Record to start", DIM) end
  end
  hideTypes(math.min(n, MAX_ROWS) + 1)

  -- every packet of the selected type, newest first
  local m = 0
  if selType then
    local g = groups[selType]
    instHead.Text = g and string.format("%s %s  ·  x%d", arrow(g.dir), g.name, g.n) or "(none left)"
    for i = #kept, 1, -1 do
      local p = kept[i]
      if keyOf(p) == selType then
        m = m + 1
        addInst(m, { string.format("%.2fs", p.Time), summary(p) },
          p.Blocked and RED or TEXT, (selected and selected.Id == p.Id) and SEL or nil, function() showPacket(p); dirty = true end)
        if m >= MAX_ROWS then break end
      end
    end
  else
    instHead.Text = "Click a packet type"
  end
  hideInsts(m + 1)
end

-- ---------------------------------------------------------------- capture
local function poll()
  local new = packets.GetPackets({ since = lastId, limit = 1000 })
  local now = os.clock()
  for _, p in ipairs(new) do
    kept[#kept + 1] = p
    if p.Id > lastId then lastId = p.Id end
    local r = rate[p.Direction]
    if r then
      local t = r[p.Name]
      if not t then t = {}; r[p.Name] = t end
      t[#t + 1] = now
    end
  end
  while #kept > MAX_KEPT do summaries[table.remove(kept, 1).Id] = nil end
  -- keep only the last second for the rates
  local outN, inN = 0, 0
  for dir, byName in pairs(rate) do
    for name, t in pairs(byName) do
      local keep = {}
      for _, x in ipairs(t) do if now - x <= 1 then keep[#keep + 1] = x end end
      byName[name] = keep
      if dir == "Outgoing" then outN = outN + #keep else inN = inN + #keep end
    end
  end
  stats.Text = string.format("%s  ·  %d kept  ·  → %d/s  ← %d/s", recording and "recording" or "stopped", #kept, outN, inN)
  dot.BackgroundColor = recording and RED or ACCENT
  if #new > 0 and not paused then dirty = true end
end

-- ---------------------------------------------------------------- buttons
recBtn.MouseButton1Click:Connect(function()
  recording = not recording
  if recording then
    lastId = packets.StartCapture()
    recBtn.Text = "■ Stop"
    say("Recording")
  else
    poll()
    packets.StopCapture()
    recBtn.Text = "● Record"
    say("Stopped: " .. #kept .. " packets")
  end
  setOn(recBtn, recording)
  dirty = true
end)
pauseBtn.MouseButton1Click:Connect(function() paused = not paused; dirty = true end)
clearBtn.MouseButton1Click:Connect(function()
  kept, summaries, selType = {}, {}, nil
  showPacket(nil)
  dirty = true
end)
for d, b in pairs(dirBtns) do b.MouseButton1Click:Connect(function() dirMode = d; dirty = true end) end
blockedBtn.MouseButton1Click:Connect(function() showBlocked = not showBlocked; dirty = true end)
noiseBtn.MouseButton1Click:Connect(function() showNoise = not showNoise; dirty = true end)

local function need()
  if not selected then say("Click a packet first", true) return false end
  return true
end
resendBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, err = pcall(packets.Resend, selected)
  say(ok and ((selected.Direction == "Outgoing" and "Sent " or "Handled again: ") .. selected.Name) or tostring(err), not ok)
end)
editedBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, changes, n = pcall(edits)
  if not ok then say(tostring(changes), true) return end
  if n == 0 then say("Change a value first (the boxes on the right)", true) return end
  local sent, err = pcall(packets.Resend, selected, changes)
  say(sent and ("Sent with " .. n .. " change" .. (n == 1 and "" or "s")) or tostring(err), not sent)
end)
resetBtn.MouseButton1Click:Connect(function()
  for k, box in pairs(fieldBoxes) do box.Text = fmt(fieldVals[k], true) end
  say("Edits undone")
end)
blockBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local key, name = keyOf(selected), selected.Name
  local dir = selected.Direction == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming
  if blocked[key] then
    packets.Unblock(name, dir); blocked[key] = nil; say("Unblocked " .. name); blockBtn.Text = "Block type"
  else
    packets.Block(name, dir); blocked[key] = true; say("Blocked " .. name .. " (Blocked to undo)"); blockBtn.Text = "Unblock type"
  end
  dirty = true
end)
hideBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  hidden[keyOf(selected)] = true
  say("Hidden " .. selected.Name .. " (Blocked to show it again)")
  showPacket(nil)
  dirty = true
end)
codeBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, code = pcall(packets.ToCode, selected)
  if ok then clip.Set(code) say("Code copied") else say(tostring(code), true) end
end)
copyBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, text = pcall(packets.ToString, selected)
  if ok then clip.Set(text) say("Fields copied") else say(tostring(text), true) end
end)
classBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  clip.Set(selected.Class) say("Class copied")
end)
close.MouseButton1Click:Connect(function()
  if recording then packets.StopCapture() end
  for key in pairs(blocked) do
    local dir, name = key:match("^(.-)|(.*)$")
    pcall(packets.Unblock, name, dir == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming)
  end
  Services.CursorService.Lock()
  gui:Destroy()
  Services.BindService.ClearBinds()
end)

Services.BindService.CreateBind({ bind = Enum.KeyCode.K, bindtype = Enum.BindType.Press,
  bindstart = function() win.Visible = not win.Visible end })
Services.BindService.CreateBind({ bind = Enum.KeyCode.M, bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end })

Services.CursorService.Unlock()
setOn(recBtn, false)
rebuild()
while not gui:IsDestroyed() do
  if recording then poll() end
  if filter.Text ~= lastFilter then lastFilter = filter.Text; dirty = true end
  if dirty and win.Visible then rebuild() end
  wait(0.25)
end
