-- In-memory UI model, never a desktop window or input event.
local nodes, removed, step = {}, 0, 0
local function create(class, parent)
  local o = {ClassName = class, parent = parent, Visible = true, MouseButton1Click = {}, MouseButton2Click = {}}
  nodes[#nodes + 1] = o
  o.MouseEnter, o.MouseLeave = {}, {}
  function o.MouseEnter:Connect(fn) o.enter = fn end
  function o.MouseLeave:Connect(fn) o.leave = fn end
  function o.MouseButton1Click:Connect(fn) o.click = fn end
  function o.MouseButton2Click:Connect(fn) o.right = fn end
  function o:IsDestroyed() return o.dead end
  function o:Destroy() self.dead = true end
  function o:GetChildren() return {} end
  return o
end
local function click(label)
  for i = #nodes, 1, -1 do
    local node = nodes[i]
    if node.Text == label and node.Visible and (not node.parent or node.parent.Visible) then
      if node.click then node.click() return end
      if node.parent and node.parent.click then node.parent.click() return end
    end
  end
  error("Missing test control " .. label)
end
local function find(fragment)
  for _, node in ipairs(nodes) do
    if node.Text and node.Text:find(fragment, 1, true) then return node end
  end
  error("Missing " .. fragment)
end
Services.InstanceService = {Create = create, IsInstance = function() return false end}
Services.RenderService = {GetThemeColor = function() return {} end}
Services.CursorService = {Lock = function() end, Unlock = function() end}
Services.BindService = {CreateBind = function() return {} end, DeleteBind = function() end}
if measureTraffic then
  -- Same controls and live capture as the real spy. Only the Minecraft UI tree is substituted.
  local tools = toolsChunk()
  local spy = tools.packetspy.load()
  local status = find("Ready")
  local cursor
  function trafficStart()
    assert(spy.IsOpen and not ps.GetCaptureInfo().Recording and #logs == 0)
    click("● Record")
    click("Follow")
    cursor = ps.GetCaptureInfo().Cursor
    trafficStart = nil
  end
  function trafficCheck(expected)
    assert(spy.IsOpen and #logs == 0, logs[1])
    local info = ps.GetCaptureInfo()
    assert(info.Recording and info.Total == expected)
    local measured = tools.packets.Measure(ps.GetPackets({limit = 110}))
    assert(measured.Envelopes == 10 and measured.Count == 100 and measured.Bytes == 900 and measured.Unavailable == 0)
    local page = ps.GetPage(nil, 1)
    assert(page.Missed == info.Total - info.Count and info.Count <= info.Budget)
    local nextPage = ps.GetPage(cursor, 1)
    assert(nextPage.Missed == info.Total - info.Count - cursor.Total)
    assert(nextPage.Packets[1].Id == info.Oldest and nextPage.HasMore)
    cursor = info.Cursor
    assert(status.Text:find("5000 kept") and not status.Text:find("missed"), status.Text)
    print("Capture", info.Count, "retained", page.Missed, "evicted", status.Text)
  end
  function trafficClose()
    click("×")
    for i=1,5 do dispatch("tick") end
    ps.ClearCapture()
    assert(not spy.IsOpen and not ps.GetCaptureInfo().Recording and ps.GetCaptureInfo().Count == 0)
    nodes = {}
    trafficCheck, trafficClose = nil, nil
  end
  return
end
-- Each simulated interaction below advances one screen refresh.
local clock = ticks
ticks = function() return step * 5 end
local clipText
local source = ps.Create("set_health", {health = 17, food = 5, saturation = 3}, "in")
Services.ClipboardService = {Set = function(text) clipText = text end}
Services.UserInputService.GetScreenSize = function() return {X = 512, Y = 264} end
local mine = false
local info = {Generation = 1, Sequence = 0, Session = 1, Total = 0, Oldest = 0}
Services.PacketService = {
  ToCode = ps.ToCode, Modify = ps.Modify, ExportFields = ps.ExportFields,
  GetCaptureInfo = function() return info end,
  StartCapture = function() end, StopCapture = function() end,
  GetPackets = function() return {{Name = "set_health", Class = "ClientboundSetHealthPacket", Direction = "Incoming", Id = source.Id, Time = 1,
    Bundled = true, BundleId = 10, BundleIndex = 2, Blocked = true, Reason = "HookPacket", HookId = 21, Script = "demo"}} end,
  GetChanges = function() return {Steps = {{Script = "demo", HookId = 20,
    Fields = {{Field = "health", Before = 17, After = 9}}}}} end,
  GetFields = function() return {health = 17} end,
  GetBlocks = function() return {{Direction = "in", Name = "set_health", Mine = mine, Owners = mine and 2 or 1},
    {Direction = "out", Name = "other_type", Mine = true, Owners = 1}} end,
  Block = function(name) assert(name == "set_health" and not mine) mine = true end,
  Unblock = function(name) assert(name == "set_health" and mine) mine = false removed = removed + 1 end
}
spawn = function(f) f() end
warn = function(message) error(message) end
wait = function()
  step = step + 1
  if step == 1 then
    find("Press ● Record")
    find("From the server")
    find("To the server")
    find("3. Packet details")
    click("Save view")
    find("Record packets before saving")
    click("Pause")
    find("Press Record before pausing")
    click("Changes")
    find("Select a packet to see changes")
    click("Fields")
    local hide = find("Hide type")
    hide.enter()
    local tip = find("Delivery continues normally")
    assert(tip.Visible)
    hide.leave()
    assert(not tip.Visible)
    click("● Record") info.Sequence = 1 info.Oldest = 1 info.Total = 1
  elseif step == 2 then click("Follow")
  elseif step == 3 then
    click("× 1.00s")
    find("bundle #10[2]")
    find("Replay affects your client only")
    find("Play edited").enter()
    find("server receives nothing")
    for _, node in ipairs(nodes) do
      if node.ClassName == "TextBox" and node.Text == "17" then node.Text = "11" end
    end
    click("Changes")
    find("Blocked by HookPacket #21")
    find("health   17  →  9")
    click("Fields")
    click("Copy Lua")
    assert(clipText and loadstring(clipText) and clipText:find("11") and clipText:find("PacketService.Resend"))
    click("Save view")
    local saved = P.Read("view.jsonl")
    assert(saved.Count == 1 and saved.Packets[1].Fields.health == 17 and saved.Packets[1].ParentId == 10)
    click("Save view")
    find("File already exists")
    click("Block type") assert(mine) click("Rules")
  elseif step == 4 then click("script") assert(removed == 0) click("spy x2") assert(removed == 1 and not mine)
  elseif step == 5 then click("other") assert(removed == 1) click("Block type") assert(mine)
  elseif step == 6 then click("×") assert(removed == 2 and not mine)
  else error("Window did not close") end
end
local tool = toolsChunk().packetspy.load({Path = "view.jsonl"})
assert(step == 6 and not tool.IsOpen)
print("PASS compact packet spy, changes, edited Lua, file save, rules and cleanup")
Services.UserInputService.GetScreenSize = function() return {X = 960, Y = 540} end

nodes, step = {}, 0
info.Sequence, info.Total = 0, 0
local reads, previews = 0, 0
Services.PacketService.GetPackets = function(opts)
  reads = reads + 1
  assert(opts.Until == info.Sequence and opts.limit == 1000)
  local packets = {}
  for i = math.max(opts.since + 1, opts.Until - 999), opts.Until do
    local health = i % 2 == 0
    packets[#packets + 1] = {
      Id = i, Time = i / 4000, Name = health and "set_health" or "container_close",
      Class = health and "ClientboundSetHealthPacket" or "ClientboundContainerClosePacket",
      Direction = "Incoming", Modified = health, Bundled = health
    }
  end
  return packets
end
Services.PacketService.GetFields = function()
  previews = previews + 1
  return {health = 15}
end
wait = function()
  step = step + 1
  if step == 1 then
    click("● Record")
    click("Follow")
    for _, node in ipairs(nodes) do
      if node.PlaceholderText then node.Text = "clientbound -close" end
    end
  elseif step == 2 then
    click("Pause")
  elseif step == 3 then
    find("View paused")
    assert(reads == 1)
    click("Resume")
  elseif step == 4 then
    find("1000 missed")
    find("1 type")
    click("Reset filters")
  elseif step == 5 then
    find("2 types")
    click("Edited")
    click("Bundle")
  elseif step == 6 then
    find("1 type")
    click("Blocked")
  elseif step == 7 then
    find("No matches.")
    find("5000 kept")
    click("Reset filters")
  elseif step == 8 then
    find("5000 kept")
    find("2 types")
    find("← 4000/s")
    assert(reads == 6 and previews <= 60 * reads)
    info.Time = info.Time + 1
    return
  elseif step == 9 then
    find("← 0/s")
    click("Clear")
    return
  elseif step == 10 then
    find("0 kept")
    find("← 0/s")
    click("■ Stop")
    click("×")
    return
  else error("Busy spy did not close") end
  info.Total, info.Sequence = info.Total + 1000, info.Sequence + 1000
  info.Time = info.Total / 4000
end
local busy = toolsChunk().packetspy.load()
assert(step == 10 and not busy.IsOpen)
print("PASS packet spy overflow, pause, search, filters and view reset")

nodes, step = {}, 0
ticks = clock
local menuChanged, released, value
Services.GameService = {
  IsInGame = function() return false end, CurrentMenuId = function() return 0 end,
  CurrentMenuName = function() return "test" end, CurrentMenuTitle = function() return "Test" end,
  CurrentMenuClass = function() return "TestMenu" end, GetServer = function() return { Flag = value } end,
  OnMenuChange = {Connect = function(_, fn)
    menuChanged = fn
    return {Disconnect = function() released = true end}
  end}
}
game = {Name = "game", ClassName = "Game", GetChildren = function() return {} end, IsInGame = function() return false end}
wait = function()
  step = step + 1
  if step == 1 then
    value = false
    find("▤ Menu").click()
    find("Server.Flag")
    find("false")
    value = true
    menuChanged()
    find("true")
  elseif step == 2 then click("×")
  else error("Explorer did not close") end
end
local explorer = toolsChunk().explorer.load()
assert(step == 2 and released and not explorer.IsOpen)
print("PASS explorer refresh and disconnect")

-- Bound every fixed control, not just the outer frame. Children of scrolling lists
-- are laid out by Minecraft and are intentionally allowed beyond their viewport.
local function checkLayout(name, width, height)
  local rects, controls, lists = {}, {}, 0
  for _,o in ipairs(nodes) do
    local parent = o.parent and rects[o.parent]
    if not o.parent then
      rects[o] = {0,0,width,height}
    elseif parent and o.Size and o.Visible and o.parent.ClassName ~= "ScrollingFrame" then
      local p, s = o.Position or UDim2.fromOffset(0,0), o.Size
      local x = parent[1] + p.X.Offset + p.X.Scale * parent[3]
      local y = parent[2] + p.Y.Offset + p.Y.Scale * parent[4]
      local w, h = s.X.Offset + s.X.Scale * parent[3], s.Y.Offset + s.Y.Scale * parent[4]
      local label = name .. " " .. (o.Text or o.ClassName)
      assert(w>0 and h>0 and x>=0 and y>=0 and x+w<=width and y+h<=height,
        string.format("%s outside %dx%d at %g,%g size %gx%g",label,width,height,x,y,w,h))
      rects[o] = {x,y,w,h,label}
      if o.ClassName=="ScrollingFrame" then lists=lists+1 end
      if o.ClassName=="TextBox" or o.ClassName=="TextButton" or o.ClassName=="ScrollingFrame" then
        for _,r in ipairs(controls) do
          assert(x+w<=r[1] or y+h<=r[2] or x>=r[1]+r[3] or y>=r[2]+r[4], label.." overlaps "..r[5])
        end
        controls[#controls+1]=rects[o]
      end
    end
  end
  assert(lists>=(name=="packetspy" and 3 or 2), name.." missing scrollable lists")
end

Services.EventService = {OnAnyEvent={Connect=function() return {Disconnect=function() end} end}}
for _,size in ipairs({{320,240},{400,300},{491,251},{512,264},{960,240},{960,540}}) do
  Services.UserInputService.GetScreenSize = function() return {X=size[1],Y=size[2]} end
  for _,name in ipairs({"packetspy","explorer","nbt","entities","events"}) do
    nodes, step = {}, 0
    wait = function()
      step=step+1
      assert(step==1, name.." did not close")
      checkLayout(name,size[1],size[2])
      if name=="packetspy" then
        click("Changes")
        checkLayout(name,size[1],size[2])
        click("Fields")
      end
      click("×")
    end
    local t=toolsChunk()[name].load({X=800,Y=900})
    assert(step==1 and not t.IsOpen,name)
  end
end
print("PASS five tool layouts at six screen sizes including 320x240")

nodes,step={},0
local nbt=string.rep("🐾",5000)
game.IsInGame=function() return true end
Services.UserInputService.GetScreenSize=function() return {X=320,Y=240} end
Services.ItemService={
  GetItem=function(slot) assert(slot==4) return {Slot=slot,Name="Test",Key="test",Count=1} end,
  GetNbt=function(slot) assert(slot==4) return nbt end
}
wait=function()
  step=step+1
  assert(step==1)
  local lines=0
  for _,node in ipairs(nodes) do
    if node.Text and node.Text:find("🐾",1,true) then
      lines=lines+1
      assert(node.Text:gsub("🐾",""):match("^ *$"),"truncated UTF-8")
    end
  end
  assert(lines==200)
  click("Copy NBT")
  assert(clipText==nbt)
  click("×")
end
assert(not toolsChunk().nbt.load({Slot=4}).IsOpen)
print("PASS narrow NBT wraps Unicode rows and copies the full selected slot")
