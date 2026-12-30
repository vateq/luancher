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
-- Search combines literal terms across name and class. Example: move player -rot. Blocked, Edited and Bundle
-- filter actual decisions. Rules shows who owns each block. Only rules added by this window can be undone here.
-- Hover over a control for help. Pause freezes the view while recording continues. Save view writes filtered rows under workspace/packets.
-- Changes shows the hook history. Copy Lua includes field edits without sending anything.
-- Tools.packetspy.load({Width = 540, Height = 290}) opens a compact three-column window.
-- More windows: Tools.nbt.load() (held item fields and NBT, N), Tools.entities.load() (entities around you, U),
-- Tools.events.load() (live EventService log, cancel a whole event type, Y).
-- Explorer: left = the game tree (Entities, Players, Blocks, Inventory, World, Camera, LocalPlayer, UserInterface),
-- the Services and the open menu; right = every property of the selection.
local Tools = {}

-- Packet recordings use data only (JSON Lines in scripts/workspace). No code runs when reading a file.
--   local P = require("tools").packets
--   P.Record("before.jsonl", 3, "in:health")
--   P.Record("after.jsonl", 3, "in:health")
--   local diff = P.Compare(P.Read("before.jsonl"), P.Read("after.jsonl"))
--   print(#diff.Changed, #diff.Added, #diff.Removed)
-- Use new file names. Record waits in a script or spawn(). Save a snapshot with P.Save(path, ps.GetPackets()).
-- P.Filter(rows, "out:move -rot @edited") selects outgoing edits. Also supports @blocked and @bundle.
-- Comparisons pair the nth occurrence of each class and direction. Times and session-local ids are ignored.
-- Up to 5000 rows and 2 MiB per file. Missed counts gaps before filtering. Preview marks incomplete fields.
-- Compare returns Incomplete = true if either recording has gaps, expired rows or previews.
local packetMatcher, acquireCapture
do
  local P = {}
  Tools.packets = P
  local format, maxRows, maxBytes, maxLine = "LuancherPackets/1", 5000, 2 * 1024 * 1024, 49152
  local refs, started = 0, false

  -- A spy and one or more timers can share the script's capture. Leave pre-existing readers alone.
  acquireCapture = function()
    local ps = Services.PacketService
    if not ps.GetCaptureInfo().Recording then
      ps.StartCapture()
      started = true
    end
    refs = refs + 1
    local released = false
    return function()
      if released then return end
      released = true
      refs = refs - 1
      if refs == 0 and started then started = false; ps.StopCapture() end
    end
  end

  packetMatcher = function(text)
    assert(text == nil or type(text) == "string", "Packet filter must be text")
    local terms, flags, dir = {}, {}
    for word in (text or ""):lower():gmatch("%S+") do
      if word:sub(1, 3) == "in:" then dir, word = "Incoming", word:sub(4)
      elseif word:sub(1, 4) == "out:" then dir, word = "Outgoing", word:sub(5) end
      if word == "@blocked" then flags.Blocked = true
      elseif word == "@edited" then flags.Modified = true
      elseif word == "@bundle" then flags.Bundled = true
      elseif word ~= "" then
        local exclude = word:sub(1, 1) == "-" and #word > 1
        terms[#terms + 1] = { value = exclude and word:sub(2) or word, exclude = exclude }
      end
    end
    return function(p)
      if dir and dir ~= p.Direction then return false end
      if #terms > 0 then
        local name = (p.Name .. " " .. p.Class):lower()
        for _, term in ipairs(terms) do
          if (name:find(term.value, 1, true) ~= nil) == term.exclude then return false end
        end
      end
      return true
    end, function(p)
      return (not flags.Blocked or p.Blocked) and (not flags.Modified or p.Modified) and (not flags.Bundled or p.Bundled)
    end, next(flags) ~= nil
  end

  local function rows(record)
    assert(type(record) == "table", "Expected a recording or packet list")
    return record.Packets or record
  end
  function P.Filter(record, text)
    local matches, flags = packetMatcher(text)
    local result = {}
    for _, p in ipairs(rows(record)) do
      if flags(p) and matches(p) then result[#result + 1] = p end
    end
    return result
  end

  -- SampleConnection(count?, intervalTicks?) returns raw samples and an optional interruption reason.
  -- Each row includes Tick, Ping in ms (-1 when unknown), ConnectionId and the current GetConnectionInfo fields.
  -- Example: local samples, reason = require("tools").packets.SampleConnection(10, 20)
  --          for _, row in ipairs(samples) do print(row.Tick, row.Ping, row.AverageReceived) end
  -- Reads the current connection only. A server switch ends this series before the next sample.
  function P.SampleConnection(count, intervalTicks)
    count, intervalTicks = count or 10, intervalTicks or 20
    assert(type(count) == "number" and count >= 1 and count <= 3600 and count == math.floor(count),
      "SampleConnection expects 1 to 3600 samples")
    assert(type(intervalTicks) == "number" and intervalTicks >= 1 and intervalTicks <= 1200
      and intervalTicks == math.floor(intervalTicks), "SampleConnection expects 1 to 1200 ticks between samples")
    assert(count == 1 or coroutine.running(), "Use SampleConnection from a script or spawn()")
    local samples, server = {}, Services.ServerService
    for i = 1, count do
      if i > 1 then waitTicks(intervalTicks) end
      local row = server.GetConnectionInfo()
      if not row.Connected then return samples, "Disconnected" end
      if i > 1 and samples[1].ConnectionId ~= row.ConnectionId then return samples, "Connection changed" end
      row.Tick, row.Ping = ticks(), server.GetPing()
      samples[i] = row
    end
    return samples
  end

  local function checkPath(path)
    assert(type(path) == "string" and path:find("%S") and not path:find("^[\\/]") and not path:find("[:%c]")
      and not ("/" .. path:gsub("\\", "/") .. "/"):find("/../", 1, true), "Expected a file path relative to scripts/workspace")
    return path
  end
  local function newFile(path)
    assert(not Services.FileService.Exists(checkPath(path)), "File already exists: " .. path)
  end
  -- Spread large exports over ticks. Each line is bounded independently of the size of the capture.
  local function checkpoint()
    local last = os.clock()
    return function()
      if coroutine.running() and os.clock() - last >= 0.006 then waitTicks(1); last = os.clock() end
    end
  end

  -- ReadBytes(packet, path?, start?, count?) returns a binary string and the full signed byte array length.
  -- Default: all chunkData.buffer bytes from index 1. Up to 2 MiB per call. Large reads may wait between pages.
  -- Example: local bytes, total = require("tools").packets.ReadBytes(p, "lightData.skyUpdates.1", 1, 16)
  function P.ReadBytes(packet, path, start, count)
    if path == nil then path = "chunkData.buffer" end
    if start == nil then start = 1 end
    assert(type(path) == "string" and path ~= "", "ReadBytes expects a field path")
    assert(type(start) == "number" and start >= 1 and start <= 2147483647 and start % 1 == 0,
      "ReadBytes expects a one-based start")
    assert(count == nil or type(count) == "number" and count >= 0 and count <= maxBytes and count % 1 == 0,
      "ReadBytes expects a count from 0 to 2097152")
    local ps, chunks, pause = Services.PacketService, {}, checkpoint()
    local total, left = nil, count or maxBytes
    repeat
      local page, n = ps.GetField(packet, path, {Start = start, Count = math.min(512, left)})
      if not total then
        total = n
        assert(count or n - start + 1 <= maxBytes, "ReadBytes exceeds 2 MiB. Specify a smaller range.")
        left = math.min(left, n - start + 1)
      end
      local length = math.min(512, left)
      assert(total == n and #page == length, "ReadBytes: array changed or missing values")
      for i = 1, length do
        local v = page[i]
        assert(type(v) == "number" and v >= -128 and v <= 127 and v % 1 == 0, "ReadBytes expects signed bytes")
        page[i] = v % 256
      end
      chunks[#chunks + 1] = string.char(unpack(page, 1, length))
      start, left = start + length, left - length
      if left > 0 then pause() end
    until left == 0
    return table.concat(chunks), total
  end

  -- Measure(liveRows, filter?) groups payload bytes by class, largest first. No packet is sent.
  -- Counts captured children instead of bundle envelopes. Blocked rows are counted separately.
  -- Bytes excludes packet ids, framing and compression. Unavailable includes expired ids or missing codecs.
  -- Example: local result = require("tools").packets.Measure(Services.PacketService.GetPackets(), "in:")
  function P.Measure(record, text)
    local ps, pause = Services.PacketService, checkpoint()
    assert(#rows(record) <= maxRows, "Measure expects up to 5000 live packets")
    local result = {Bytes = 0, Count = 0, Blocked = 0, Envelopes = 0, Unavailable = 0, Types = {}}
    local groups = {}
    for _, p in ipairs(P.Filter(record, text)) do
      assert(type(p.Id) == "number" and p.Class and p.Direction, "Measure needs live packets from GetPackets or GetPage")
      if p.Blocked then result.Blocked = result.Blocked + 1
      elseif p.Class == "ClientboundBundlePacket" then result.Envelopes = result.Envelopes + 1
      else
        local ok, bytes = pcall(ps.GetEncodedSize, p)
        if ok then
          local key = p.Direction .. "|" .. p.Class
          local group = groups[key]
          if not group then
            group = {Name = p.Name, Direction = p.Direction, Class = p.Class, Bytes = 0, Count = 0}
            groups[key] = group
            result.Types[#result.Types + 1] = group
          end
          group.Bytes, group.Count = group.Bytes + bytes, group.Count + 1
          result.Bytes, result.Count = result.Bytes + bytes, result.Count + 1
        else
          result.Unavailable = result.Unavailable + 1
          result.Error = result.Error or tostring(bytes)
        end
      end
      pause()
    end
    table.sort(result.Types, function(a, b)
      if a.Bytes ~= b.Bytes then return a.Bytes > b.Bytes end
      if a.Class ~= b.Class then return a.Class < b.Class end
      return a.Direction < b.Direction
    end)
    return result
  end

  local meta = {"Name", "Class", "Time", "Direction", "Blocked", "Modified", "Bundled", "BundleIndex",
    "Reason", "HookId", "Script", "Preview", "Expired"}
  local function encodeRow(p)
    local ps, encode = Services.PacketService, Services.HttpService.JSONEncode
    local row = { CaptureId = p.Id or p.CaptureId, ParentId = p.BundleId or p.ParentId }
    for _, k in ipairs(meta) do row[k] = p[k] end
    if p.Id then
      local ok, fields = pcall(ps.ExportFields, p)
      if ok then row.Fields = fields end
    else row.Fields = p.Fields end
    local line = row.Fields and encode(row)
    if line and #line <= maxLine then return line, row.Preview end
    row.Preview = true
    local ok, preview = pcall(ps.GetFields, p, true)
    row.Fields = ok and preview or {}
    if not ok then row.Expired = true end
    line = encode(row)
    if #line > maxLine then row.Fields = {}; line = encode(row) end
    assert(#line <= maxLine, "Packet metadata too large")
    return line, true
  end

  -- Save(path, rows, filter?) writes a new file and returns Count, Missed and Previews.
  function P.Save(path, record, text)
    newFile(path)
    local selected = P.Filter(record, text)
    assert(#selected <= maxRows, "Over 5000 packets. Narrow the filter.")
    local head = { Format = format, Count = #selected, Missed = record.Missed or 0, Previews = 0 }
    local lines, bytes, pause = {""}, 0, checkpoint()
    for _, p in ipairs(selected) do
      local line, preview = encodeRow(p)
      if preview then head.Previews = head.Previews + 1 end
      bytes = bytes + #line + 1
      assert(bytes <= maxBytes - 256, "Recording exceeds 2 MiB. Narrow the filter.")
      lines[#lines + 1] = line
      pause()
    end
    lines[1] = Services.HttpService.JSONEncode(head)
    newFile(path)
    Services.FileService.WriteFile(path, table.concat(lines, "\n") .. "\n")
    return head
  end

  -- Record(path, seconds, filter?) saves up to the latest 5000 rows from the requested interval.
  function P.Record(path, seconds, text)
    newFile(path)
    assert(type(seconds) == "number" and seconds > 0 and seconds < math.huge, "Record expects a positive duration in seconds")
    assert(coroutine.running(), "Use Record from a script or spawn()")
    packetMatcher(text)
    local ps, release = Services.PacketService, acquireCapture()
    local first = ps.GetCaptureInfo()
    wait(seconds)
    release()
    local last = ps.GetCaptureInfo()
    assert(last.Generation == first.Generation, "Recording interrupted by a disconnect or ClearCapture")
    local items = ps.GetPackets({since = first.Sequence, Until = last.Sequence, limit = maxRows})
    return P.Save(path, {Packets = items, Missed = math.max(0, last.Total - first.Total - #items)}, text)
  end

  -- Read(path) validates a data-only recording. CaptureId is historical and cannot be replayed as a live Id.
  function P.Read(path)
    local data = Services.FileService.ReadFile(checkPath(path))
    assert(data, "Recording not found: " .. path)
    assert(#data <= maxBytes, "Recording exceeds 2 MiB")
    local head, entries, pause = nil, {}, checkpoint()
    for line in data:gmatch("[^\r\n]+") do
      assert(#line <= maxLine and #entries < maxRows, "Recording exceeds the row or line limit")
      local ok, row = pcall(Services.HttpService.JSONDecode, line)
      assert(ok and type(row) == "table", "Invalid recording at line " .. (#entries + (head and 2 or 1)))
      if not head then
        assert(row.Format == format and type(row.Count) == "number" and type(row.Missed) == "number"
          and type(row.Previews) == "number", "Invalid packet recording header")
        head = row
      else
        assert(type(row.Name) == "string" and type(row.Class) == "string" and type(row.Fields) == "table"
          and (row.Direction == "Incoming" or row.Direction == "Outgoing") and row.Id == nil,
          "Invalid packet at line " .. (#entries + 2))
        entries[#entries + 1] = row
      end
      pause()
    end
    assert(head and #entries == head.Count, "Incomplete packet recording")
    head.Packets = entries
    return head
  end

  local function same(a, b)
    if a == b then return true end
    if type(a) ~= "table" or type(b) ~= "table" then return false end
    for k, v in pairs(a) do if not same(v, b[k]) then return false end end
    for k in pairs(b) do if a[k] == nil then return false end end
    return true
  end
  local function changes(a, b)
    local out = {}
    local function compare(k, x, y)
      if not same(x, y) then out[#out + 1] = {Field = k, Before = x, After = y} end
    end
    for k, v in pairs(a.Fields) do compare(k, v, b.Fields[k]) end
    for k, v in pairs(b.Fields) do if a.Fields[k] == nil then compare(k, nil, v) end end
    for _, k in ipairs({"Blocked", "Modified", "Reason", "Bundled", "BundleIndex", "Preview", "Expired"}) do
      compare("@" .. k, a[k], b[k])
    end
    table.sort(out, function(x, y) return tostring(x.Field) < tostring(y.Field) end)
    return out
  end
  -- Compare(before, after, filter?) accepts file names or Read results and returns the differing rows.
  function P.Compare(before, after, text)
    if type(before) == "string" then before = P.Read(before) end
    if type(after) == "string" then after = P.Read(after) end
    local result = {Added = {}, Removed = {}, Changed = {}, Unchanged = 0,
      Incomplete = (before.Missed or 0) > 0 or (after.Missed or 0) > 0}
    local a, b = P.Filter(before, text), P.Filter(after, text)
    local groups, used, pause = {}, {}, checkpoint()
    local function key(p) return p.Direction .. "/" .. p.Class end
    for i, p in ipairs(a) do
      if p.Preview or p.Expired then result.Incomplete = true end
      local k = key(p)
      local group = groups[k] or {next = 1}
      groups[k], group[#group + 1] = group, i
    end
    for _, p in ipairs(b) do
      if p.Preview or p.Expired then result.Incomplete = true end
      local group = groups[key(p)]
      local i = group and group[group.next]
      if i then
        group.next, used[i] = group.next + 1, true
        local diff = changes(a[i], p)
        if #diff == 0 then result.Unchanged = result.Unchanged + 1
        else result.Changed[#result.Changed + 1] = {Before = a[i], After = p, Fields = diff} end
      else result.Added[#result.Added + 1] = p end
      pause()
    end
    for i, p in ipairs(a) do if not used[i] then result.Removed[#result.Removed + 1] = p end end
    return result
  end
end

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

-- Fit the outer frame to Minecraft's scaled UI. Keep lists independently scrollable.
local function fitWindow(width, height, x, y)
  local screen = Services.UserInputService.GetScreenSize()
  local sw, sh = screen.X or 832, screen.Y or 402
  local w = math.floor(math.min(width, sw - 12))
  local h = math.floor(math.min(height, sh - 12))
  return w, h, UDim2.fromOffset(math.max(0, math.min(x, sw - w)), math.max(0, math.min(y, sh - h)))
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

local W, H, origin = fitWindow(math.max(480, tonumber(opts.Width) or 800),
  math.max(240, tonumber(opts.Height) or 370), 6, 6)
local small = W < 480 or H < 240
local compact = small or W < 800
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(W, H)
win.Position = origin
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
local stats = label(head, 100, 5, compact and W - 134 or W - 290, "", DIM, 7)
local function keyName(key)
  return type(key) == "table" and key.Name or tostring(key)
end
local keysHint = keyName(opts.Key or Enum.KeyCode.K) .. " hide · " .. keyName(opts.MouseKey or Enum.KeyCode.M) .. " mouse"
if not compact then label(head, W - 185, 5, 150, keysHint, DIM, 7) end
local tip = label(head, 100, 5, compact and W - 134 or W - 290, "", TEXT, 7)
tip.Visible, tip.ClipsDescendants, stats.ClipsDescendants = false, true, true
local hovered
local function hint(control, text)
  control.MouseEnter:Connect(function()
    hovered = control
    tip.Text = type(text) == "function" and text() or text
    stats.Visible, tip.Visible = false, true
  end)
  control.MouseLeave:Connect(function()
    if hovered == control then hovered = nil; stats.Visible, tip.Visible = true, false end
  end)
end
local close = button(head, "×", W - 22, 4, 16, 16)

-- toolbar
local TY = small and 27 or 30
local recBtn = button(win, "● Record", 8, TY, 64)
local pauseBtn = button(win, "Pause", 76, TY, 40)
local clearBtn = button(win, "Clear", 120, TY, 40)
local dirBtns = {}
for i, d in ipairs({ "All", "Out", "In" }) do dirBtns[d] = button(win, d, 168 + (i - 1) * 32, TY, 30) end
local filter = Create("TextBox", win)
filter.Position = small and UDim2.fromOffset(8, TY + 38) or UDim2.fromOffset(268, TY)
filter.Size = UDim2.fromOffset(small and W - 136 or compact and W - 276 or 150, 16)
filter.PlaceholderText = "Search: move -rot"
filter.Text = opts.Filter or ""
filter.TextSize = 7
Create("Corner", filter).CornerRadius = UDim.new(0, 4)
if compact then TY = TY + (small and 19 or 20) end
local shift = compact and -414 or 0
local noiseBtn = button(win, "Routine", shift + 422, TY, 40)
local blockedBtn = button(win, "Rules", shift + 466, TY, small and 36 or 42)
local dropBtn = button(win, "Blocked", small and 91 or shift + 512, TY, small and 44 or 52)
local modifiedBtn = button(win, "Edited", small and 138 or shift + 568, TY, small and 38 or 44)
local bundleBtn = button(win, "Bundle", small and 179 or shift + 616, TY, small and 42 or 46)
local resetFilterBtn = button(win, "Reset filters", small and 224 or shift + 666, TY, 76)
if small then TY = TY + 19 end
local followBtn = button(win, "Follow", small and W - 124 or shift + 746, TY, 46)

-- the two lists: packet types (left) and the packets of the selected type (middle)
local LY = TY + 40
local LH = H - LY - (small and 60 or 8)
local function list(x, w, title)
  local head = label(win, x + 2, TY + 22, w - 2, title, DIM, 7)
  head.ClipsDescendants = true
  local box = Create("ScrollingFrame", win)
  box.Position = UDim2.fromOffset(x, LY)
  box.Size = UDim2.fromOffset(w, LH)
  box.BackgroundColor = PANEL
  box.BorderSize = 0
  Create("Corner", box).CornerRadius = UDim.new(0, 5)
  Create("ListLayout", box).Padding = UDim.new(0, 1)
  return box, head
end
local TW = compact and math.floor(W * 0.245) or 220
local IW = compact and math.floor(W * 0.275) or 240
local typeBox, typeHead = list(8, TW, "1. Packet types")
local instBox, instHead = list(8 + TW + 6, IW, "2. Recent packets")

-- right pane
local RX = 8 + TW + 6 + IW + 6
local RW = W - RX - 8
local right = frame(win, RX, TY + 22, RW, LH + 18, PANEL)
local pTitle = label(right, 8, 6, RW - 16, "3. Packet details", TEXT, 9)
local pSub = label(right, 8, 20, RW - 16, "Choose a time in the middle list", DIM, 7)
pTitle.ClipsDescendants, pSub.ClipsDescendants, instHead.ClipsDescendants = true, true, true
local fieldsBtn = button(right, "Fields", 6, 36, 44)
local changesBtn = button(right, "Changes", 54, 36, 54)
local saveBtn = button(small and win or right, "Save view", small and W - 74 or RW - 72, small and TY or 36, 66)
local function fieldPanel()
  local box = Create("ScrollingFrame", right)
  box.Position = UDim2.fromOffset(6, 56)
  box.Size = UDim2.fromOffset(RW - 12, LH + 18 - 56 - (small and 4 or 66))
  box.BackgroundColor = BG
  box.BorderSize = 0
  Create("Corner", box).CornerRadius = UDim.new(0, 4)
  Create("ListLayout", box).Padding = UDim.new(0, 1)
  return box
end
local fieldsBox, changesBox = fieldPanel(), fieldPanel()
local showChanges, rendered, saving = false, nil, false
local releaseCapture
local keyWidth = math.min(110, math.floor(RW * 0.39))
changesBox.Visible = false
setOn(fieldsBtn, true)

-- On narrow screens the two rows of actions span all three columns.
local actions = small and win or right
local AY = small and H - 56 or H - TY - 30 - 62
local BW = math.floor(((small and W or RW) - 21) / 4)
local function act(text, col, row) return button(actions, text, 6 + (col - 1) * (BW + 3), AY + (row - 1) * 19, BW, 16) end
local resendBtn, editedBtn, blockBtn, hideBtn = act("Resend", 1, 1), act("Send edited", 2, 1), act("Block type", 3, 1), act("Hide type", 4, 1)
local codeBtn, copyBtn, classBtn, resetBtn = act("Copy Lua", 1, 2), act("Copy fields", 2, 2), act("Copy class", 3, 2), act("Undo edits", 4, 2)
local status = label(actions, 8, AY + 40, (small and W or RW) - 16, compact and keysHint or "Hover over any button for help", ACCENT, 7)
status.ClipsDescendants = true

-- ---------------------------------------------------------------- state
-- A ring makes eviction constant-time. Packet ids are sparse (hooks and Create also allocate ids).
local kept, first, count = {}, 1, 0
local lastId, generation, lastTotal, skipped, evicted = 0, nil, 0, 0, 0
local session = packets.GetCaptureInfo().Session
local recording, paused, showNoise = false, false, false
local dirMode = "All"
local selType = nil             -- "Outgoing|container_close": the type shown in the middle
local showBlocked, onlyDropped, onlyModified, onlyBundled, follow = false, false, false, false, false
local selected = nil            -- the packet summary on the right
local fieldVals, fieldBoxes = {}, {}
local blocked, hidden, rules = {}, {}, {}
local summaries = {}            -- packet Id -> short text of its fields
local rate, recent, clockOffset = {}, 0, 0
local matchName, matchFlags, flagFilter = packetMatcher("")
local dirty = true
local lastFilter = nil
local function say(t, bad) status.Text = t; status.TextColor = bad and RED or ACCENT end
hint(recBtn, "Start or stop collecting packets. Stop keeps the list.")
hint(pauseBtn, "Freeze the list while recording continues.")
hint(clearBtn, "Clear this window only. Saved files and rules stay.")
hint(dirBtns.All, "Show both directions.")
hint(dirBtns.Out, "→ Outgoing packets travel from you to the server.")
hint(dirBtns.In, "← Incoming packets travel from the server to you.")
hint(filter, "Try in:health or out:move -rot. A minus sign excludes a word.")
hint(noiseBtn, "Include routine packets such as ticks, pings and keep-alives.")
hint(blockedBtn, "Click a hidden or spy rule to undo it. Other scripts keep their rules.")
hint(dropBtn, "Show only packets blocked before delivery.")
hint(modifiedBtn, "Show only packets changed by scripts.")
hint(bundleBtn, "Show bundle children. Rates include both envelopes and children.")
hint(resetFilterBtn, "Reset search and filters. Hidden types stay in Rules.")
hint(followBtn, "Follow the newest type. Click a type to stay on it.")
hint(fieldsBtn, "Inspect values. Typing in a box does not send anything.")
hint(changesBtn, "See what scripts changed or why delivery was blocked.")
hint(saveBtn, "Save matching packets to a new file in scripts/workspace.")
hint(resendBtn, function()
  return selected and selected.Direction == "Incoming" and "Apply the original packet again on this client only."
    or "Send the original packet to the server again."
end)
hint(editedBtn, function()
  return selected and selected.Direction == "Incoming" and "Apply your edits locally. The server receives nothing."
    or "Send a copy with your edits to the server."
end)
hint(blockBtn, "Stop delivery of this type. Blocking can interrupt play.")
hint(hideBtn, "Hide this type in the list. Delivery continues normally.")
hint(codeBtn, "Copy a Lua script with your edits. Running it replays the packet.")
hint(copyBtn, "Copy the original field values as a Lua table.")
hint(classBtn, "Copy the Java class name for a packet hook.")
hint(resetBtn, "Restore the original values in the edit boxes.")
hint(close, "Close this window and remove its block rules.")
local function keyOf(p) return p.key or (p.Direction .. "|" .. p.Name) end
local function arrow(dir) return dir == "Outgoing" and "→" or "←" end

-- Keep the window's own rules separate. Closing a spy must not undo existing script rules.
local function syncRules()
  local current = {}
  if packets.GetBlocks then
    for _, rule in ipairs(packets.GetBlocks()) do
      local key = (rule.Direction == "out" and "Outgoing|" or "Incoming|") .. rule.Name
      current[key] = rule
      local old = rules[key]
      if not old or old.Mine ~= rule.Mine or old.Owners ~= rule.Owners then dirty = true end
    end
  else
    for key in pairs(blocked) do current[key] = { Mine = true, Owners = 1 } end
  end
  for key in pairs(rules) do if not current[key] then dirty = true end end
  for key in pairs(blocked) do if not current[key] or not current[key].Mine then blocked[key] = nil end end
  rules = current
  if selected then blockBtn.Text = blocked[keyOf(selected)] and "Unblock type" or "Block type" end
end

local function removeBlock(key)
  syncRules()
  local rule = rules[key]
  if not rule then say("This rule has already been removed") return end
  if not blocked[key] then
    say(rule.Mine and "Set by this script outside the spy" or "Set by another script")
    return
  end
  local dir, name = key:match("^(.-)|(.*)$")
  packets.Unblock(name, dir == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming)
  blocked[key] = nil
  syncRules()
  say(rules[key] and ("Still blocked by another script: " .. name) or ("Unblocked " .. name))
  dirty = true
end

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
  local ok, f = pcall(packets.GetFields, p, true)
  if not ok or type(f) ~= "table" then s = "Expired" else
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
    s = #parts > 0 and table.concat(parts, "  "):gsub("[%c]", " ") or "View details"
  end
  summaries[p.Id] = s
  return s
end

local function setFilter(text)
  lastFilter = text
  matchName, matchFlags, flagFilter = packetMatcher(text)
  dirty = true
end

local function matchesType(p)
  if hidden[keyOf(p)] or not showNoise and NOISE[p.Name] then return false end
  if dirMode == "Out" and p.Direction ~= "Outgoing" then return false end
  if dirMode == "In" and p.Direction ~= "Incoming" then return false end
  return matchName(p)
end

local function matchesFlags(p)
  return (not onlyDropped or p.Blocked) and (not onlyModified or p.Modified)
    and (not onlyBundled or p.Bundled) and matchFlags(p)
end

-- ---------------------------------------------------------------- rows (made once, reused)
-- pool(box, columns): rows with up to three text columns {x, width}; returns add(n, texts, color, bg, click) and hide(from)
local function pool(box, cols, width)
  local rows, data, labels = {}, {}, {}
  local function add(n, texts, color, bg, click)
    if not rows[n] then
      local b = Create("TextButton", box)
      b.Size = UDim2.new(1, -4, 0, small and 24 or 13)
      b.LayoutOrder = n
      b.Text = ""
      b.AutoButtonColor = true
      b.MouseButton1Click:Connect(function() local d = data[n] if d then d() end end)
      local ls = {}
      for c, xw in ipairs(cols) do
        local t = Create("TextLabel", b)
        t.Position = small and UDim2.fromOffset(3, (c - 1) * 11) or UDim2.fromOffset(xw[1], 0)
        t.Size = UDim2.fromOffset(small and width - 11 or xw[2], 13)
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
    if not b.Visible then b.Visible = true end
    local background = bg or (n % 2 == 0 and ROW2 or ROW)
    if b.BackgroundColor ~= background then b.BackgroundColor = background end
    for c = 1, #cols do
      local text, tint = texts[c] or "", c == 1 and color or DIM
      if ls[c].Text ~= text then ls[c].Text = text end
      if ls[c].TextColor ~= tint then ls[c].TextColor = tint end
    end
    if not data[n] or (texts[2] == nil) ~= (ls[2].Visible == false) then
      ls[2].Visible = texts[2] ~= nil
      ls[1].Size = UDim2.fromOffset(not small and texts[2] and cols[1][2] or width - 12, 13)
    end
    data[n] = click
  end
  local function hide(from) for i = from, #rows do rows[i].Visible = false; data[i] = nil end end
  return add, hide, rows
end
local addType, hideTypes = pool(typeBox, { { 4, TW - 54 }, { TW - 50, 42, Enum.TextXAlignment.Right } }, TW)
local addInst, hideInsts = pool(instBox, { { 4, 44 }, { 50, IW - 58 } }, IW)

-- ---------------------------------------------------------------- right pane
local function clearFields()
  for _, c in ipairs(fieldsBox:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  fieldVals, fieldBoxes = {}, {}
end

local function editText(v)
  if type(v) == "number" then return string.format("%.17g", v) end
  if getmetatable(v) == Vector3 then return string.format("%.17g, %.17g, %.17g", v.X, v.Y, v.Z) end
  return tostring(v)
end

local function historyTab(show)
  showChanges = show
  changesBox.Visible, fieldsBox.Visible = show, not show
  setOn(fieldsBtn, not show)
  setOn(changesBtn, show)
  if not show or (selected and rendered == selected) then return end
  for _, c in ipairs(changesBox:GetChildren()) do if c.ClassName ~= "ListLayout" then c:Destroy() end end
  local p, order = selected, 0
  rendered = p
  if not p then
    label(changesBox, 0, 0, RW - 24, "  Select a packet to see changes", DIM, 7)
    return
  end
  local function note(text, color)
    order = order + 1
    local item = label(changesBox, 0, 0, RW - 24, "  " .. text, color, 7)
    item.LayoutOrder, item.ClipsDescendants = order, true
  end
  if p.Reason then
    note("Blocked by " .. p.Reason .. (p.HookId and (" #" .. p.HookId) or "") .. (p.Script and (" · " .. p.Script) or ""), RED)
  end
  local ok, changes = pcall(packets.GetChanges, p)
  if not ok then note(tostring(changes), RED) return end
  for _, step in ipairs(changes.Steps) do
    if order >= 90 then break end
    note(step.Script .. (step.HookId > 0 and (" · hook #" .. step.HookId) or ""), ACCENT)
    for _, field in ipairs(step.Fields) do
      if order >= 90 then break end
      local a, b = fmt(field.Before), fmt(field.After)
      local line = field.Field .. "   " .. a .. "  →  " .. b
      if #line * 4 <= RW - 24 and not line:find("[\r\n]") then note(line, TEXT)
      else
        note(field.Field, DIM)
        note("− " .. a:gsub("[\r\n]", " "), RED)
        note("+ " .. b:gsub("[\r\n]", " "), IN_C)
      end
    end
  end
  if changes.Truncated or order >= 90 then note("More changes omitted", DIM) end
  if #changes.Steps == 0 then note("No script changed these fields", DIM) end
end
fieldsBtn.MouseButton1Click:Connect(function() historyTab(false) end)
changesBtn.MouseButton1Click:Connect(function() historyTab(true) end)

local function showPacket(p)
  selected = p
  historyTab(showChanges)
  clearFields()
  if not p then
    pTitle.Text, pTitle.TextColor = "3. Packet details", TEXT
    pSub.Text = "Choose a time in the middle list"
    resendBtn.Text, editedBtn.Text, blockBtn.Text = "Resend", "Send edited", "Block type"
    return
  end
  say(p.Direction == "Incoming" and "Replay affects your client only" or "Resend sends a copy to the server")
  pTitle.Text = arrow(p.Direction) .. " " .. p.Name
  pTitle.TextColor = p.Direction == "Outgoing" and OUT_C or IN_C
  pSub.Text = string.format("#%d  ·  %.2fs%s", p.Id, p.Time, p.Blocked and "  ·  blocked" or "")
  if p.Modified then pSub.Text = pSub.Text .. "  ·  edited" end
  if p.Bundled then
    local ref = p.BundleId and (" #" .. p.BundleId .. "[" .. p.BundleIndex .. "]") or ""
    pSub.Text = pSub.Text .. "  ·  bundle" .. ref
  end
  if not compact and not p.Bundled then pSub.Text = pSub.Text .. "  ·  " .. p.Class end
  resendBtn.Text = p.Direction == "Incoming" and "Replay" or "Resend"
  editedBtn.Text = p.Direction == "Incoming" and "Play edited" or "Send edited"
  local ok, fields = pcall(packets.GetFields, p)
  if not ok then say("Gone: " .. tostring(fields), true) return end
  local keys = {}
  for k in pairs(fields) do keys[#keys + 1] = k end
  table.sort(keys)
  if #keys == 0 then label(fieldsBox, 0, 0, RW - 24, small and "  No fields" or "  This packet carries no fields", DIM, 7) end
  for i, k in ipairs(keys) do
    local v = fields[k]
    local line = Create("Frame", fieldsBox)
    line.Size = UDim2.new(1, -4, 0, 15)
    line.LayoutOrder = i
    line.BackgroundColor = i % 2 == 0 and ROW2 or BG
    line.BorderSize = 0
    local kl = label(line, 4, 1, keyWidth, k, DIM, 7)
    kl.Size = UDim2.fromOffset(keyWidth, 13)
    kl.ClipsDescendants = true
    local editable = type(v) ~= "table" or getmetatable(v) == Vector3
    if editable then
      local box = Create("TextBox", line)
      box.Position = UDim2.fromOffset(keyWidth + 6, 1)
      box.Size = UDim2.new(1, -keyWidth - 10, 0, 13)
      box.TextSize = 7
      box.Text = editText(v)
      box.BackgroundColor = ROW
      fieldVals[k], fieldBoxes[k] = v, box
    else
      local vl = label(line, keyWidth + 6, 1, RW - keyWidth - 30, fmt(v, true), TEXT, 7)
      vl.Size = UDim2.new(1, -keyWidth - 10, 0, 13)
    end
  end
  blockBtn.Text = blocked[keyOf(p)] and "Unblock type" or "Block type"
end

-- values typed in the boxes that differ from the packet
local function edits()
  local changes, n = {}, 0
  for k, box in pairs(fieldBoxes) do
    local old, txt = fieldVals[k], box.Text
    if txt ~= editText(old) then
      local v
      if type(old) == "number" then v = tonumber(txt)
      elseif type(old) == "boolean" then
        local b = txt:lower()
        if b ~= "true" and b ~= "false" and b ~= "1" and b ~= "0" then error(k .. ": expected true or false", 0) end
        v = (b == "true" or b == "1")
      elseif getmetatable(old) == Vector3 then
        local x, y, z = txt:match("^%s*([^,]+),([^,]+),([^,]+)%s*$")
        if not (tonumber(x) and tonumber(y) and tonumber(z)) then error(k .. ": expected x, y, z", 0) end
        v = Vector3.new(tonumber(x), tonumber(y), tonumber(z))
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
  local groups, order, visible = {}, {}, {}
  local testFlags = flagFilter or onlyDropped or onlyModified or onlyBundled
  -- Newest first, no sorting. Match search terms once per type, then test per-packet flags.
  for offset = count - 1, 0, -1 do
    local p = kept[(first + offset - 1) % MAX_KEPT + 1]
    if not testFlags or matchesFlags(p) then
      local k = p.key
      local g = groups[k]
      if g == nil then
        g = false
        if matchesType(p) then
          g = { key = k, name = p.Name, dir = p.Direction, n = 0 }
          order[#order + 1] = g
          if follow and #order == 1 then selType = k end
        end
        groups[k] = g
      end
      if g then
        g.n = g.n + 1
        if p.Blocked then g.blocked = true end
        if k == selType and #visible < MAX_ROWS then visible[#visible + 1] = p end
      end
    end
  end
  return order, groups, visible
end

local function rebuild()
  dirty = false
  for d, b in pairs(dirBtns) do setOn(b, d == dirMode) end
  setOn(noiseBtn, showNoise)
  setOn(pauseBtn, paused)
  pauseBtn.Text = paused and "Resume" or "Pause"
  setOn(blockedBtn, showBlocked)
  setOn(dropBtn, onlyDropped)
  setOn(modifiedBtn, onlyModified)
  setOn(bundleBtn, onlyBundled)
  setOn(followBtn, follow)
  local n = 0
  local order, groups, visible = groupsOf()
  if showBlocked then
    typeHead.Text = compact and "Rules · click to undo" or "Rules · click spy or hidden to undo"
    local keys = {}
    for key in pairs(rules) do keys[#keys + 1] = key end
    table.sort(keys)
    for _, key in ipairs(keys) do
      local dir, name = key:match("^(.-)|(.*)$")
      local rule = rules[key]
      local owner = blocked[key] and "spy" or rule.Mine and "script" or "other"
      if rule.Owners > 1 then owner = owner .. " x" .. rule.Owners end
      n = n + 1
      addType(n, { arrow(dir) .. " " .. name, owner }, RED, nil, function() removeBlock(key) end)
    end
    for key in pairs(hidden) do
      local dir, name = key:match("^(.-)|(.*)$")
      n = n + 1
      addType(n, { arrow(dir) .. " " .. name, "hidden" }, DIM, nil, function() hidden[key] = nil; dirty = true end)
    end
    if n == 0 then n = 1; addType(1, "  Nothing blocked or hidden", DIM) end
  else
    typeHead.Text = #order == 0 and "1. Packet types" or "1. " .. #order .. (#order == 1 and " type" or " types")
      .. (compact and "" or " · newest first")
    for _, g in ipairs(order) do
      n = n + 1
      local r = rate[g.key] or 0
      addType(n, { arrow(g.dir) .. " " .. g.name, "x" .. g.n .. (r > 0 and ("  " .. r .. "/s") or "") },
        (blocked[g.key] or g.blocked) and RED or (g.dir == "Outgoing" and OUT_C or IN_C),
        selType == g.key and SEL or nil, function()
          if selected and keyOf(selected) ~= g.key then showPacket(nil); say("Choose a time to inspect") end
          selType = g.key; follow = false; dirty = true
        end)
    end
    if n == 0 then
      n = 2
      if count > 0 then
        addType(1, "  No matches.", TEXT)
        addType(2, next(hidden) and "  Check Rules or reset" or "  Try Reset filters", DIM)
        if not showNoise then n = 3; addType(3, "  Or enable Routine", DIM) end
      elseif recording then
        addType(1, paused and "  List paused" or "  Waiting for traffic", TEXT)
        addType(2, paused and "  Choose Resume" or "  Join a world to begin", DIM)
      else
        addType(1, "  Press ● Record", ACCENT)
        addType(2, "  Then choose a type", DIM)
      end
    end
  end
  hideTypes(n + 1)

  -- every packet of the selected type, newest first
  local m = 0
  if selType then
    local g = groups[selType]
    instHead.Text = g and string.format("%s %s  ·  x%d", arrow(g.dir), g.name, g.n) or "Type outside this view"
    for i, p in ipairs(visible) do
      m = i
      local tag = p.Blocked and "× " or p.Modified and "* " or p.Bundled and "+ " or ""
      addInst(i, { tag .. string.format("%.2fs", p.Time), summary(p) },
        p.Blocked and RED or p.Modified and ACCENT or TEXT, (selected and selected.Id == p.Id) and SEL or nil,
        function() showPacket(p); follow = false; dirty = true end)
    end
  else
    instHead.Text = "2. Recent packets"
  end
  if m == 0 then
    addInst(1, "  ← From the server", IN_C)
    addInst(2, "  → To the server", OUT_C)
    addInst(3, "  Pick a type on the left", DIM)
    m = 3
  end
  hideInsts(m + 1)
end

-- ---------------------------------------------------------------- capture
local function resetView(info)
  kept, first, count, summaries, selType = {}, 1, 0, {}, nil
  rate, recent, skipped, evicted = {}, 0, 0, 0
  generation, lastId, lastTotal = info.Generation, info.Sequence, info.Total
  stats.Text = recording and "Recording · waiting for packets" or "Ready · press Record to begin"
  showPacket(nil)
  dirty = true
end

-- The last second is a suffix of the view ring. Each entry joins and leaves the rate once.
local function ageOut(p)
  local n = rate[p.key] - 1
  rate[p.key] = n > 0 and n or nil
  recent = recent - 1
end

local function evict()
  if recent == count then ageOut(kept[first]) end
  evicted = evicted + 1
  local p = kept[first]
  summaries[p.Id], kept[first] = nil, nil
  first, count = first % MAX_KEPT + 1, count - 1
end

local function poll(info, deferStats)
  if info.Generation ~= generation then
    resetView(info)
    lastId, lastTotal = 0, 0
    say("Capture history cleared")
  end
  if paused and recording then stats.Text = "View paused  ·  still recording" return end
  -- Freeze the upper bound too. Arrivals during this poll belong to the next batch.
  local new = {}
  if info.Total > lastTotal then
    new = packets.GetPackets({ since = lastId, Until = info.Sequence, limit = 1000 })
    skipped = skipped + math.max(0, info.Total - lastTotal - #new)
    lastId, lastTotal = info.Sequence, info.Total
  end
  -- Use the same monotonic clock as packet.Time, including during idle ticks. Older mods
  -- have no snapshot time, so align the local clock with their most recent packet.
  if not info.Time and #new > 0 then clockOffset = new[#new].Time - os.clock() end
  local cutoff = (info.Time or os.clock() + clockOffset) - 1
  while count > 0 and kept[first].Id < info.Oldest do evict(); dirty = true end
  for _, p in ipairs(new) do
    if count == MAX_KEPT then evict() end
    p.key = keyOf(p)
    kept[(first + count - 1) % MAX_KEPT + 1] = p
    count = count + 1
    recent = recent + 1
    rate[p.key] = (rate[p.key] or 0) + 1
  end
  if #new > 0 then dirty = true end
  while recent > 0 do
    local oldest = kept[(first + count - recent - 1) % MAX_KEPT + 1]
    if oldest.Time > cutoff then break end
    ageOut(oldest)
    dirty = true
  end
  if deferStats then return end
  local outN, inN = 0, 0
  for key, n in pairs(rate) do
    if key:sub(1, 3) == "Out" then outN = outN + n else inN = inN + n end
  end
  stats.Text = string.format("%s  ·  %d kept  ·  → %d/s  ← %d/s", recording and "recording" or "stopped", count, outN, inN)
    .. (skipped > 0 and ("  ·  " .. skipped .. " missed") or "")
end

-- ---------------------------------------------------------------- buttons
recBtn.MouseButton1Click:Connect(function()
  recording = not recording
  paused = false
  if recording then
    releaseCapture = acquireCapture()
    local info = packets.GetCaptureInfo()
    if generation ~= info.Generation then resetView(info) end
    lastId, lastTotal = info.Sequence, info.Total
    recBtn.Text = "■ Stop"
    say("Recording")
  else
    releaseCapture()
    poll(packets.GetCaptureInfo())
    recBtn.Text = "● Record"
    say("Stopped: " .. count .. " packets")
  end
  dot.BackgroundColor = recording and RED or ACCENT
  setOn(recBtn, recording)
  dirty = true
end)
pauseBtn.MouseButton1Click:Connect(function()
  if recording then paused = not paused; dirty = true else say("Press Record before pausing") end
end)
clearBtn.MouseButton1Click:Connect(function()
  -- The native capture may also be used by another script. Clear this view only.
  resetView(packets.GetCaptureInfo())
  say("View cleared")
end)
dropBtn.MouseButton1Click:Connect(function()
  onlyDropped = not onlyDropped
  if onlyDropped then onlyModified = false end
  dirty = true
end)
modifiedBtn.MouseButton1Click:Connect(function()
  onlyModified = not onlyModified
  if onlyModified then onlyDropped = false end
  dirty = true
end)
bundleBtn.MouseButton1Click:Connect(function() onlyBundled = not onlyBundled; dirty = true end)
followBtn.MouseButton1Click:Connect(function() follow = not follow; dirty = true end)
resetFilterBtn.MouseButton1Click:Connect(function()
  onlyDropped, onlyModified, onlyBundled, showBlocked, showNoise = false, false, false, false, false
  filter.Text, dirMode = "", "All"
  setFilter("")
end)
for d, b in pairs(dirBtns) do b.MouseButton1Click:Connect(function() dirMode = d; dirty = true end) end
blockedBtn.MouseButton1Click:Connect(function() showBlocked = not showBlocked; dirty = true end)
noiseBtn.MouseButton1Click:Connect(function() showNoise = not showNoise; dirty = true end)

local function need()
  if not selected then say("Choose a type, then a time", true) return false end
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
  say(sent and ((selected.Direction == "Incoming" and "Replayed with " or "Sent with ") .. n .. " change" .. (n == 1 and "" or "s")) or tostring(err), not sent)
end)
resetBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  for k, box in pairs(fieldBoxes) do box.Text = editText(fieldVals[k]) end
  say("Edits undone")
end)
blockBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local key, name = keyOf(selected), selected.Name
  local dir = selected.Direction == "Outgoing" and Enum.PacketDirection.Outgoing or Enum.PacketDirection.Incoming
  syncRules()
  if blocked[key] then
    removeBlock(key)
  elseif rules[key] and rules[key].Mine then
    say("Already blocked by this script outside the spy")
  else
    packets.Block(name, dir); blocked[key] = true; say("Blocked " .. name .. " (Rules to undo)"); blockBtn.Text = "Unblock type"
  end
  dirty = true
end)
hideBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  hidden[keyOf(selected)] = true
  say("Hidden " .. selected.Name .. " (Rules to show it again)")
  showPacket(nil)
  dirty = true
end)
saveBtn.MouseButton1Click:Connect(function()
  if saving then return end
  if filter.Text ~= lastFilter then setFilter(filter.Text) end
  local rows = {}
  for i = 0, count - 1 do
    local p = kept[(first + i - 1) % MAX_KEPT + 1]
    if matchesFlags(p) and matchesType(p) then rows[#rows + 1] = p end
  end
  if #rows == 0 then say(count == 0 and "Record packets before saving" or "No matches. Check filters and Rules", true) return end
  saving = true
  saveBtn.Text = "Saving..."
  local ok, result = pcall(function()
    local prefix = "packets/" .. os.date("%Y%m%d-%H%M%S")
    local path, n = opts.Path or (prefix .. ".jsonl"), 1
    while not opts.Path and Services.FileService.Exists(path) do
      n = n + 1
      path = prefix .. "-" .. n .. ".jsonl"
    end
    local head = Tools.packets.Save(path, {Packets = rows, Missed = skipped + evicted})
    return path .. " · " .. head.Count .. (head.Previews > 0 and (" · " .. head.Previews .. " previews") or "")
  end)
  saving = false
  if gui:IsDestroyed() then return end
  saveBtn.Text = "Save view"
  say(tostring(result), not ok)
end)
codeBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local ok, err = pcall(function()
    local changes, n = edits()
    local source = n > 0 and packets.Modify(selected, changes) or selected
    clip.Set(packets.ToCode(source))
  end)
  if ok then say("Lua copied · run it to replay") else say(tostring(err), true) end
end)
copyBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  local function render(v, indent)
    if type(v) == "string" then return string.format("%q", v) end
    if type(v) ~= "table" then return editText(v) end
    local keys, lines = {}, {}
    for k in pairs(v) do keys[#keys + 1] = k end
    table.sort(keys, function(a, b)
      if type(a) ~= type(b) then return type(a) == "number" end
      return a < b
    end)
    for i, k in ipairs(keys) do
      lines[i] = indent .. "  [" .. render(k, "") .. "] = " .. render(v[k], indent .. "  ")
    end
    return #lines == 0 and "{}" or "{\n" .. table.concat(lines, ",\n") .. "\n" .. indent .. "}"
  end
  local ok, text = pcall(function() return render(packets.GetFields(selected), "") end)
  if ok then clip.Set(text) say("Fields copied") else say(tostring(text), true) end
end)
classBtn.MouseButton1Click:Connect(function()
  if not need() then return end
  clip.Set(selected.Class) say("Class copied")
end)
close.MouseButton1Click:Connect(function()
  if recording then releaseCapture() end
  syncRules()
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
stats.Text = "Ready · press Record to begin"
setOn(recBtn, false)
rebuild()
-- Drain live traffic each tick so one refresh does not copy a quarter-second of history into Lua.
-- Keep visual updates and expensive previews at four per second.
local nextDraw = 0
while not gui:IsDestroyed() do
  local info = packets.GetCaptureInfo()
  if session ~= info.Session then
    session, blocked = info.Session, {}
    dirty = true
  end
  if generation and info.Generation ~= generation and not recording then resetView(info) end
  local draw = ticks() >= nextDraw
  if recording and (not paused or draw) then poll(info, not draw) end
  if draw then
    nextDraw = ticks() + 5
    if filter.Text ~= lastFilter then setFilter(filter.Text) end
    if showBlocked and win.Visible then syncRules() end
    if dirty and win.Visible then rebuild() end
  end
  wait(recording and not paused and 0.05 or 0.25)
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

local W, H, origin = fitWindow(440, 260, 40, 40)
local treeWidth = math.floor(W * 0.41)
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(W, H)
win.Position = origin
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
tree.Size = UDim2.fromOffset(treeWidth, H - 26)
tree.BackgroundColor = BG2
Create("ListLayout", tree).Padding = UDim.new(0, 0)

local props = Create("ScrollingFrame", win)
props.Position = UDim2.fromOffset(treeWidth + 10, 20)
props.Size = UDim2.fromOffset(W - treeWidth - 16, H - 26)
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
    if not ok then v = "?" end
    out[#out + 1] = { k, v }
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
local propRows = {}

local function showProps()
  if not selected then return end
  local ok, list = pcall(selected.props)
  if not ok then list = { { "error", tostring(list) } } end
  title.Text = "Explorer  ·  " .. selected.name
  for i, kv in ipairs(list) do
    local entry = propRows[i]
    if not entry then
      local row = Create("Frame", props)
      row.Size = UDim2.new(1, -4, 0, 11)
      row.BackgroundTransparency = 1
      row.LayoutOrder = i
      local k = Create("TextLabel", row)
      k.Size = UDim2.new(0.42, 0, 1, 0)
      k.TextXAlignment = Enum.TextXAlignment.Left
      k.TextSize = 7
      k.TextColor = KEY
      local v = Create("TextLabel", row)
      v.Position = UDim2.new(0.42, 0, 0, 0)
      v.Size = UDim2.new(0.58, 0, 1, 0)
      v.TextXAlignment = Enum.TextXAlignment.Left
      v.TextSize = 7
      v.TextColor = TEXT
      entry = { row = row, key = k, value = v }
      propRows[i] = entry
    end
    local value = fmt(kv[2])
    if not entry.row.Visible then entry.row.Visible = true end
    if entry.key.Text ~= kv[1] then entry.key.Text = kv[1] end
    if entry.value.Text ~= value then entry.value.Text = value end
  end
  for i = #list + 1, #propRows do propRows[i].row.Visible = false end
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
local menuConnection = game_.OnMenuChange:Connect(function()
  if not gui:IsDestroyed() and selected and selected.name == "Menu" then showProps() end
end)

onShow(function() win.Visible = true end)
if game:IsInGame() then Services.CursorService.Unlock() end
rebuildTree()
while not gui:IsDestroyed() do
  wait(1)
  if not gui:IsDestroyed() and win.Visible and selected then showProps() end
end
menuConnection:Disconnect()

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
  local origin
  W, H, origin = fitWindow(W, H, opts.X or 60, opts.Y or 40)
  w.width, w.height = W, H
  win.Size, win.Position, win.BackgroundColor, win.Draggable = UDim2.fromOffset(W, H), origin, c.BG, true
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
        local l2 = w.label(btn, split, 0, math.max(1, width - split - 12), "", c.DIM) l2.Active = false
        l1.ClipsDescendants, l2.ClipsDescendants = true, true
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
  w.label(head, 10, 4, W - 165, title, ACCENT, 9)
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
  if opts.Slot ~= nil then slotBox.Text = tostring(opts.Slot) end
  local copyBtn = w.button(w.win, "Copy NBT", 82, 28, 60)
  local copyF = w.button(w.win, "Copy fields", 146, 28, 64)
  local W, H = w.width, w.height
  local info = w.label(w.win, 216, 29, W - 224, "", c.ACCENT, 7)
  local left = math.floor((W - 22) * 0.457)
  local right = W - 22 - left
  local fieldsBox = w.box(8, 48, left, H - 56)
  local nbtBox = w.box(14 + left, 48, right, H - 56)
  local setF, hideF = w.rows(fieldsBox, left, math.min(86, math.floor(left * .47)))
  local setN, hideN = w.rows(nbtBox, right, right - 12)
  local lastKey, lastNbt, lastFields = nil, "", ""
  local function nbtLines(text)
    -- Wrap the visible rows only. Keep UTF-8 characters intact and leave the full copy untouched.
    local limit = math.max(8, math.floor((right - 20) / 5))
    local rows, depth, start, indent = {}, 0, 1, ""
    for pos = 1, #text do
      local byte = text:byte(pos)
      if byte == 123 or byte == 91 then depth = depth + 1
      elseif byte == 125 or byte == 93 then depth = depth - 1 end
      local component = byte == 44 and depth <= 2
      local split = component
      if not split and pos - start + 1 + #indent >= limit then
        local first, second = text:byte(pos + 1, pos + 2)
        -- JNI can encode an emoji as a surrogate pair in modified UTF-8.
        local lowSurrogate = first == 0xed and second and second >= 0xb0 and second <= 0xbf
        split = first and (first < 128 or first >= 192) and not lowSurrogate
      end
      if split or pos == #text then
        rows[#rows + 1] = indent .. text:sub(start, pos)
        if #rows == 200 then break end
        start, indent = pos + 1, component and "" or "  "
      end
    end
    return rows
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
  local W, H = w.width, w.height
  local narrow = W < 560
  local stride = narrow and math.floor((W - 12) / #kinds) or 50
  for i, k in ipairs(kinds) do
    kindBtns[k] = w.button(w.win, k, (narrow and 8 or 216) + (i - 1) * stride, narrow and 48 or 28, stride - 4)
  end
  local top = narrow and 68 or 48
  local left = math.floor((W - 22) * .484)
  local right = W - 22 - left
  local list = w.box(8, top, left, H - top - (narrow and 50 or 8))
  local det = w.box(14 + left, top, right, H - top - 50)
  local setL, hideL = w.rows(list, left, math.floor(left * .58))
  local setD, hideD = w.rows(det, right, math.floor(right * .42))
  local x = narrow and 8 or 14 + left
  local hl = w.button(w.win, "Highlight", x, H - 46, 66)
  local glow = w.button(w.win, "Glow", x + 70, H - 46, 66)
  local look = w.button(w.win, "Look at", x + 140, H - 46, 66)
  local copy = w.button(w.win, "Copy id", x + 210, H - 46, 68)
  local status = w.label(w.win, x, H - 26, W - x - 8, "Click an entity", c.ACCENT, 7)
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
  local W, H = w.width, w.height
  local narrow = W < 460
  local filter = w.textbox(104, 28, narrow and W - 186 or 130, "filter: event name")
  local cancelBtn = w.button(w.win, "Cancel type", narrow and W - 78 or 238, 28, 70)
  local status = w.label(w.win, narrow and 8 or 314, narrow and 48 or 29,
    narrow and W - 16 or W - 322, "Do something in the game", c.ACCENT, 7)
  local top = narrow and 66 or 48
  local left = math.floor((W - 22) * .48)
  local right = W - 22 - left
  local list = w.box(8, top, left, H - top - 8)
  local det = w.box(14 + left, top, right, H - top - 8)
  local setL, hideL = w.rows(list, left, math.min(70, math.floor(left * .45)))
  local setD, hideD = w.rows(det, right, math.min(100, math.floor(right * .43)))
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
