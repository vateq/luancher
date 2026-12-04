-- tools.lua (library): the packet spy and the game explorer as windows you open with one line.
--
--   local Tools = require("tools")
--   Tools.packetspy.load()                 -- packet spy window (K hides it, M frees the mouse)
--   Tools.explorer.load()                  -- game explorer window (J hides it, M frees the mouse)
--   Tools.nbt.load()                       -- the held item: fields and NBT (N hides it)
--   Tools.entities.load()                  -- entities around you, click one for its fields (U hides it)
--   Tools.events.load()                    -- live log of EventService events (Y hides it)
--   Tools.packetspy.load({ Key = Enum.KeyCode.P })   -- another key to hide / show
--
-- load() opens the window and returns at once; your script keeps running. The × button closes the window.
-- Calling load() again while the window is open shows it again instead of opening a second one.
--
-- Packet spy: left = packet types (newest at the top) with counts, middle = every packet of the clicked type,
-- right = its fields (edit them and press "Send edited"), Resend, Block / Hide type, Copy code / fields / class.
-- More windows: Tools.nbt.load() (held item fields and NBT, N), Tools.entities.load() (entities around you, U),
-- Tools.events.load() (live EventService log, cancel a whole event type, Y).
-- Explorer: left = the game tree (Entities, Players, Blocks, Inventory, World, Camera, LocalPlayer, UserInterface),
-- the Services and the open menu; right = every property of the selection.
local Tools = {}

local function tool(name, main)
  local t = { IsOpen = false }
  local show
  function t.load(opts)
    if t.IsOpen then if show then show() end return t end
    t.IsOpen = true
    spawn(function()
      local ok, err = pcall(main, opts or {}, function(f) show = f end)
      t.IsOpen, show = false, nil
      if not ok then warn("tools." .. name .. ": " .. tostring(err)) end
    end)
    return t
  end
  t.Load = t.load
  return t
end

-- ---------------------------------------------------------------- packet spy
Tools.packetspy = tool("packetspy", function(opts, onShow)
local myBinds = {}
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
  for _, bnd in ipairs(myBinds) do Services.BindService.DeleteBind(bnd) end
end)

myBinds[#myBinds + 1] = Services.BindService.CreateBind({ bind = opts.Key or Enum.KeyCode.K, bindtype = Enum.BindType.Press,
  bindstart = function() win.Visible = not win.Visible end })
myBinds[#myBinds + 1] = Services.BindService.CreateBind({ bind = opts.MouseKey or Enum.KeyCode.M, bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end })

onShow(function() win.Visible = true end)
Services.CursorService.Unlock()
setOn(recBtn, false)
rebuild()
while not gui:IsDestroyed() do
  if recording then poll() end
  if filter.Text ~= lastFilter then lastFilter = filter.Text; dirty = true end
  if dirty and win.Visible then rebuild() end
  wait(0.25)
end

end)

-- ---------------------------------------------------------------- explorer
Tools.explorer = tool("explorer", function(opts, onShow)
local myBinds = {}
local Create = Services.InstanceService.Create
local ACCENT = Services.RenderService.GetThemeColor()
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
  for _, bnd in ipairs(myBinds) do Services.BindService.DeleteBind(bnd) end
  gui:Destroy()
end)
myBinds[#myBinds + 1] = Services.BindService.CreateBind({ bind = opts.Key or Enum.KeyCode.J, bindtype = Enum.BindType.Press,
  bindstart = function() win.Visible = not win.Visible end })
myBinds[#myBinds + 1] = Services.BindService.CreateBind({ bind = opts.MouseKey or Enum.KeyCode.M, bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end })
game_.OnMenuChange:Connect(function() if selected and selected.name == "Menu" then showProps() end end)

onShow(function() win.Visible = true end)
if game:IsInGame() then Services.CursorService.Unlock() end
rebuildTree()
while not gui:IsDestroyed() do
  wait(1)
  if win.Visible and selected then showProps() end
end

end)

-- ---------------------------------------------------------------- small windows: item NBT, entity list, event log
-- window(title, w, h, opts, key): a themed window with a header, a close button and its own key binds.
local function window(title, W, H, opts, key)
  local Create = Services.InstanceService.Create
  local ACCENT = Services.RenderService.GetThemeColor()
  local w = { binds = {}, colors = {
    BG = Color3.fromRGB(14, 17, 24), PANEL = Color3.fromRGB(21, 25, 35), ROW = Color3.fromRGB(28, 33, 46),
    ROW2 = Color3.fromRGB(24, 29, 40), SEL = Color3.fromRGB(38, 58, 88), TEXT = Color3.fromRGB(226, 230, 238),
    DIM = Color3.fromRGB(130, 139, 160), ACCENT = ACCENT, RED = Color3.fromRGB(255, 93, 108) } }
  local c = w.colors
  w.gui = Create("LocalGui")
  w.gui.ShowOn = Enum.ShowOn.Everywhere
  local win = Create("Frame", w.gui)
  win.Size, win.Position, win.BackgroundColor, win.Draggable = UDim2.fromOffset(W, H), UDim2.fromOffset(opts.X or 60, opts.Y or 40), c.BG, true
  Create("Corner", win).CornerRadius = UDim.new(0, 8)
  local st = Create("Stroke", win) st.Color, st.Transparency = ACCENT, 0.45
  w.win = win
  function w.label(parent, x, y, wd, text, color, size)
    local t = Create("TextLabel", parent)
    t.Position, t.Size, t.TextXAlignment = UDim2.fromOffset(x, y), UDim2.fromOffset(wd, 14), Enum.TextXAlignment.Left
    t.TextColor, t.TextSize, t.Text = color or c.DIM, size or 7, text
    return t
  end
  function w.button(parent, text, x, y, wd)
    local b = Create("TextButton", parent)
    b.Position, b.Size, b.Text, b.TextSize, b.BackgroundColor = UDim2.fromOffset(x, y), UDim2.fromOffset(wd, 16), text, 7, c.ROW
    Create("Corner", b).CornerRadius = UDim.new(0, 4)
    return b
  end
  function w.setOn(b, on) b.BackgroundColor = on and ACCENT or c.ROW; b.TextColor = on and c.BG or c.TEXT end
  function w.box(x, y, wd, ht)
    local f = Create("ScrollingFrame", win)
    f.Position, f.Size, f.BackgroundColor, f.BorderSize = UDim2.fromOffset(x, y), UDim2.fromOffset(wd, ht), c.PANEL, 0
    Create("Corner", f).CornerRadius = UDim.new(0, 5)
    Create("ListLayout", f).Padding = UDim.new(0, 1)
    return f
  end
  function w.textbox(x, y, wd, placeholder)
    local t = Create("TextBox", win)
    t.Position, t.Size, t.PlaceholderText, t.Text, t.TextSize = UDim2.fromOffset(x, y), UDim2.fromOffset(wd, 16), placeholder, "", 7
    Create("Corner", t).CornerRadius = UDim.new(0, 4)
    return t
  end
  -- rows(box, width): reusable clickable rows with two columns; set(n, left, right, color, selected, onClick), hide(from)
  function w.rows(box, width, split)
    local rows, data = {}, {}
    local function set(n, a, b, color, sel, click)
      local r = rows[n]
      if not r then
        local btn = Create("TextButton", box)
        btn.Size, btn.LayoutOrder, btn.Text = UDim2.new(1, -4, 0, 13), n, ""
        btn.MouseButton1Click:Connect(function() if data[n] then data[n]() end end)
        local l1 = w.label(btn, 4, 0, split - 8, "", c.TEXT) l1.Active = false
        local l2 = w.label(btn, split, 0, width - split - 12, "", c.DIM) l2.Active = false
        r = { btn = btn, l1 = l1, l2 = l2 }
        rows[n] = r
      end
      r.btn.Visible, r.btn.BackgroundColor = true, sel and c.SEL or (n % 2 == 0 and c.ROW2 or c.ROW)
      r.l1.Text, r.l1.TextColor, r.l2.Text = a or "", color or c.TEXT, b or ""
      data[n] = click
    end
    local function hide(from) for i = from, #rows do rows[i].btn.Visible = false; data[i] = nil end end
    return set, hide
  end
  local head = Create("Frame", win)
  head.Size, head.BackgroundColor, head.BorderSize = UDim2.fromOffset(W, 22), c.PANEL, 0
  Create("Corner", head).CornerRadius = UDim.new(0, 8)
  w.label(head, 10, 4, 200, title, ACCENT, 9)
  w.label(head, W - 150, 5, 120, key.Name .. " hide · M mouse", c.DIM, 7)
  local close = w.button(head, "×", W - 21, 3, 16)
  w.closed = false
  function w.close()
    if w.closed then return end
    w.closed = true
    if w.onClose then pcall(w.onClose) end
    for _, b in ipairs(w.binds) do Services.BindService.DeleteBind(b) end
    Services.CursorService.Lock()
    w.gui:Destroy()
  end
  close.MouseButton1Click:Connect(w.close)
  w.binds[#w.binds + 1] = Services.BindService.CreateBind({ bind = opts.Key or key, bindtype = Enum.BindType.Press,
    bindstart = function() win.Visible = not win.Visible end })
  w.binds[#w.binds + 1] = Services.BindService.CreateBind({ bind = opts.MouseKey or Enum.KeyCode.M, bindtype = Enum.BindType.Press,
    bindstart = function() Services.CursorService.Toggle() end })
  if game:IsInGame() then Services.CursorService.Unlock() end
  return w
end

local function short(v)
  if type(v) == "table" then
    if getmetatable(v) == Vector3 then return string.format("%.2f, %.2f, %.2f", v.X, v.Y, v.Z) end
    local parts, n = {}, 0
    for k, x in pairs(v) do
      n = n + 1
      if n > 6 then parts[#parts + 1] = "…" break end
      parts[#parts + 1] = (type(k) == "number" and "" or (tostring(k) .. "=")) .. (type(x) == "table" and "{…}" or tostring(x))
    end
    return "{" .. table.concat(parts, ", ") .. "}"
  end
  if type(v) == "number" and v ~= math.floor(v) then return string.format("%.2f", v) end
  return tostring(v)
end
-- every field of a table, sorted, as {key, text} rows
local function fieldsOf(t)
  local keys, out = {}, {}
  for k, v in pairs(t) do if type(v) ~= "function" then keys[#keys + 1] = k end end
  table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
  for _, k in ipairs(keys) do out[#out + 1] = { tostring(k), short(t[k]) } end
  return out
end

-- ---------------------------------------------------------------- item NBT viewer
-- Tools.nbt.load(): the held item (or opts.Slot) with all its fields and its NBT, refreshed while you switch items.
Tools.nbt = tool("nbt", function(opts, onShow)
  local w = window("Item NBT", 460, 300, opts, Enum.KeyCode.N)
  onShow(function() w.win.Visible = true end)
  local c = w.colors
  local slotBox = w.textbox(8, 28, 70, "slot (empty = held)")
  local copyBtn = w.button(w.win, "Copy NBT", 82, 28, 60)
  local copyF = w.button(w.win, "Copy fields", 146, 28, 64)
  local info = w.label(w.win, 216, 29, 236, "", c.ACCENT, 7)
  local fieldsBox = w.box(8, 48, 200, 244)
  local nbtBox = w.box(214, 48, 238, 244)
  local setF, hideF = w.rows(fieldsBox, 200, 86)
  local setN, hideN = w.rows(nbtBox, 238, 236)
  local lastKey, lastNbt, lastFields = nil, "", ""
  local function nbtLines(text)
    -- one line per top-level component, so long NBT stays readable
    local lines, depth, cur = {}, 0, ""
    for ch in text:gmatch(".") do
      cur = cur .. ch
      if ch == "{" or ch == "[" then depth = depth + 1 elseif ch == "}" or ch == "]" then depth = depth - 1 end
      if ch == "," and depth <= 2 then lines[#lines + 1] = cur; cur = "" end
    end
    if cur ~= "" then lines[#lines + 1] = cur end
    -- long lines wrap at 52 characters
    local out = {}
    for _, l in ipairs(lines) do
      while #l > 52 do out[#out + 1] = l:sub(1, 52); l = "  " .. l:sub(53) end
      out[#out + 1] = l
    end
    return out
  end
  copyBtn.MouseButton1Click:Connect(function() Services.ClipboardService.Set(lastNbt) info.Text = "NBT copied" end)
  copyF.MouseButton1Click:Connect(function() Services.ClipboardService.Set(lastFields) info.Text = "Fields copied" end)
  while not w.closed and not w.gui:IsDestroyed() do
    if w.win.Visible and game:IsInGame() then
      local slot = tonumber(slotBox.Text)
      local ok, it = pcall(function() return slot and Services.ItemService.GetItem(slot) or Services.ItemService.GetHeldItem() end)
      local key = ok and it and not it.Empty and (tostring(it.Slot) .. "|" .. tostring(it.Key) .. "|" .. tostring(it.Count) .. "|" .. tostring(it.Durability)) or "none"
      if key ~= lastKey then
        lastKey = key
        if key == "none" then
          info.Text = slot and ("Slot " .. slot .. " is empty") or "Hold an item"
          hideF(1) hideN(1) lastNbt, lastFields = "", ""
        else
          info.Text = it.Name .. "  ·  slot " .. tostring(it.Slot)
          local rows, text = fieldsOf(it), {}
          for i, r in ipairs(rows) do setF(i, r[1], r[2], c.DIM) text[#text + 1] = r[1] .. " = " .. r[2] end
          hideF(#rows + 1)
          lastFields = table.concat(text, "\n")
          local okN, nbt = pcall(Services.ItemService.GetNbt, it.Slot)
          lastNbt = okN and tostring(nbt) or ("(NBT: " .. tostring(nbt) .. ")")
          local lines = nbtLines(lastNbt)
          for i = 1, math.min(#lines, 200) do setN(i, lines[i], "", c.TEXT) end
          hideN(math.min(#lines, 200) + 1)
        end
      end
    end
    wait(0.3)
  end
end)

-- ---------------------------------------------------------------- entity list
-- Tools.entities.load(): every entity around you, nearest first, with a filter. Click one for its fields;
-- Highlight, Glow, Look at, Copy id.
Tools.entities = tool("entities", function(opts, onShow)
  local w = window("Entities", 560, 320, opts, Enum.KeyCode.U)
  onShow(function() w.win.Visible = true end)
  local c = w.colors
  local filter = w.textbox(8, 28, 140, "filter: name or type")
  local range, rangeBtn = 32, nil
  rangeBtn = w.button(w.win, "Range 32", 152, 28, 60)
  local kinds, kind = { "All", "Player", "Monster", "Animal", "Item", "Other" }, "All"
  local kindBtns = {}
  for i, k in ipairs(kinds) do kindBtns[k] = w.button(w.win, k, 216 + (i - 1) * 50, 28, 46) end
  local list = w.box(8, 48, 260, 264)
  local det = w.box(274, 48, 278, 222)
  local setL, hideL = w.rows(list, 260, 150)
  local setD, hideD = w.rows(det, 278, 110)
  local hl = w.button(w.win, "Highlight", 274, 274, 66)
  local glow = w.button(w.win, "Glow", 344, 274, 66)
  local look = w.button(w.win, "Look at", 414, 274, 66)
  local copy = w.button(w.win, "Copy id", 484, 274, 68)
  local status = w.label(w.win, 276, 294, 276, "Click an entity", c.ACCENT, 7)
  local selId, highlighted, glowing = nil, {}, {}
  local function sel() return selId and Services.EntityService.GetEntity(selId) end
  rangeBtn.MouseButton1Click:Connect(function()
    range = range == 16 and 32 or range == 32 and 64 or range == 64 and 128 or 16
    rangeBtn.Text = "Range " .. range
  end)
  for k, b in pairs(kindBtns) do b.MouseButton1Click:Connect(function() kind = k end) end
  hl.MouseButton1Click:Connect(function()
    local e = sel() if not e then return end
    if highlighted[e.Id] then e:Unhighlight() highlighted[e.Id] = nil status.Text = "Highlight off"
    else e:Highlight() highlighted[e.Id] = true status.Text = "Highlighted " .. e.Name end
  end)
  glow.MouseButton1Click:Connect(function()
    local e = sel() if not e then return end
    glowing[e.Id] = not glowing[e.Id]
    e:Glow(glowing[e.Id]) status.Text = glowing[e.Id] and "Glowing" or "Glow off"
  end)
  look.MouseButton1Click:Connect(function() local e = sel() if e then e:LookAt() end end)
  copy.MouseButton1Click:Connect(function() if selId then Services.ClipboardService.Set(tostring(selId)) status.Text = "Id copied" end end)
  w.onClose = function()
    for id in pairs(highlighted) do local e = Services.EntityService.GetEntity(id) if e then pcall(e.Unhighlight, e) end end
    for id in pairs(glowing) do local e = Services.EntityService.GetEntity(id) if e then pcall(e.Glow, e, false) end end
  end
  while not w.closed and not w.gui:IsDestroyed() do
    if w.win.Visible and game:IsInGame() then
      for k, b in pairs(kindBtns) do w.setOn(b, k == kind) end
      local f = filter.Text:lower()
      local n = 0
      local ok, list_ = pcall(Services.EntityService.GetEntities, range)
      for _, e in ipairs(ok and list_ or {}) do
        local tn = e.IsPlayer and "Player" or e.TypeName
        if (kind == "All" or tn == kind or (kind == "Other" and tn ~= "Player" and tn ~= "Monster" and tn ~= "Animal" and tn ~= "Item"))
          and (f == "" or e.Name:lower():find(f, 1, true) or tostring(e.Type):find(f, 1, true)) then
          n = n + 1
          if n > 60 then break end
          local id = e.Id
          setL(n, e.Name, string.format("%.1fm%s", e.Distance or 0, e.Health and string.format("  %.0f hp", e.Health) or ""),
            tn == "Player" and Color3.fromRGB(120, 190, 255) or tn == "Monster" and c.RED or c.TEXT, id == selId,
            function() selId = id end)
        end
      end
      hideL(n + 1)
      local e = sel()
      if e then
        status.Text = e.Name .. "  ·  #" .. e.Id
        local rows = fieldsOf(rawget(e, "_d") or {})
        for i, r in ipairs(rows) do setD(i, r[1], r[2], c.DIM) end
        hideD(#rows + 1)
      elseif selId then status.Text = "Gone" hideD(1) end
    end
    wait(0.5)
  end
end)

-- ---------------------------------------------------------------- event log
-- Tools.events.load(): every EventService event as it happens (attack, break, chat, inventory, damage...), newest first.
-- Click one for its fields. "Cancel type" cancels every event of that type until you press it again.
Tools.events = tool("events", function(opts, onShow)
  local w = window("Events", 540, 300, opts, Enum.KeyCode.Y)
  onShow(function() w.win.Visible = true end)
  local c = w.colors
  local pauseBtn = w.button(w.win, "Pause", 8, 28, 44)
  local clearBtn = w.button(w.win, "Clear", 56, 28, 44)
  local filter = w.textbox(104, 28, 130, "filter: event name")
  local cancelBtn = w.button(w.win, "Cancel type", 238, 28, 70)
  local status = w.label(w.win, 314, 29, 220, "Do something in the game", c.ACCENT, 7)
  local list = w.box(8, 48, 250, 244)
  local det = w.box(264, 48, 268, 244)
  local setL, hideL = w.rows(list, 250, 70)
  local setD, hideD = w.rows(det, 268, 100)
  local log, paused, selected, cancelled = {}, false, nil, {}
  local dirty = true
  local function show(ev)
    selected = ev
    local rows = { { "Name", tostring(ev.Name) }, { "Cancelled", tostring(ev.Cancelled) }, { "Cancelable", tostring(ev.Cancelable) } }
    for _, k in ipairs({ "Entity", "Block", "Position", "Velocity", "Item", "Slot", "Message", "Button", "Inventory", "Amount", "Source" }) do
      local ok, v = pcall(function() return ev[k] end)
      if ok and v ~= nil then rows[#rows + 1] = { k, short(v) } end
    end
    local ok, d = pcall(function() return ev.Data end)
    if ok and d ~= nil then rows[#rows + 1] = { "Data", short(d) } end
    for i, r in ipairs(rows) do setD(i, r[1], r[2], c.DIM) end
    hideD(#rows + 1)
    cancelBtn.Text = cancelled[ev.Name] and "Allow type" or "Cancel type"
  end
  local conn = Services.EventService.OnAnyEvent:Connect(function(data, ev)
    local name = tostring(ev.Name)
    if cancelled[name] and ev.Cancelable then pcall(Services.EventService.CancelEvent, ev) end
    if paused then return end
    table.insert(log, 1, { t = os.clock(), ev = ev, name = name, cancelled = cancelled[name] })
    if #log > 300 then table.remove(log) end
    dirty = true
  end)
  w.onClose = function() conn:Disconnect() end
  pauseBtn.MouseButton1Click:Connect(function() paused = not paused w.setOn(pauseBtn, paused) end)
  clearBtn.MouseButton1Click:Connect(function() log = {} dirty = true end)
  cancelBtn.MouseButton1Click:Connect(function()
    if not selected then status.Text = "Click an event first" return end
    local name = tostring(selected.Name)
    cancelled[name] = not cancelled[name] or nil
    status.Text = cancelled[name] and ("Cancelling every " .. name) or ("Allowing " .. name)
    cancelBtn.Text = cancelled[name] and "Allow type" or "Cancel type"
  end)
  local start = os.clock()
  local lastFilter = ""
  while not w.closed and not w.gui:IsDestroyed() do
    if filter.Text ~= lastFilter then lastFilter = filter.Text dirty = true end
    if dirty and w.win.Visible then
      dirty = false
      local f, n = lastFilter:lower(), 0
      for _, e in ipairs(log) do
        if f == "" or e.name:lower():find(f, 1, true) then
          n = n + 1
          if n > 80 then break end
          local ok, d = pcall(function() return e.ev.Data end)
          setL(n, string.format("%.2fs", e.t - start), e.name .. "  " .. (ok and d ~= nil and short(d) or ""),
            e.cancelled and c.RED or c.DIM, selected == e.ev, function() show(e.ev) dirty = true end)
        end
      end
      hideL(n + 1)
      status.Text = #log .. " events" .. (paused and " · paused" or "")
    end
    wait(0.2)
  end
end)

return Tools
