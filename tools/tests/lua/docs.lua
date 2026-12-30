-- Host for the exact generated Learn / Recipes snippets and solutions.
local key = CASE:match("^[^/]+")
local menu = key:sub(1,5) == "Menu."
local library = key:sub(1,8) == "Library."
local refSample = key:sub(1, 4) == "Ref."
local answer = CASE == key .. "/answer"
local cursor, config, speed, stopped, requests = false, nil, nil, false, 0
if CASE == "Recipe.Settings/existing" then config = '{"enabled":false}' end
if CASE == "settings-window/existing" then config = '{"show":false}' end
local configPath = key == "settings-window" and "docs-window.json" or "docs-menu.json"
local items = {}
for i=1,41 do items[i] = {slot=i, empty=true, count=0, id="minecraft:air"} end
if menu or key == "Guide.menu" then online = false end
if refSample or menu then
  player.yaw, player.pitch = 90, 0
  if not key:match("^Ref%.Empty%.") then items[1] = {slot=1, id="minecraft:stone", name="Stone", count=12} end
  items[10] = {slot=10, id="minecraft:stone", name="Stone", count=5}
  items[11] = {slot=11, id="minecraft:arrow", name="Arrow", count=8}
  native("invItem", function(slot) if not items[slot].empty then return table.clone(items[slot]) end end)
  native("selectedSlot", function() if online then return 1 end end)
  native("containerPlayerSlot", function(i) assert(i==1) return 36 end)
  native("playerName", function() if online then return player.name end end)
  native("critState", function() return {inWater=false} end)
  native("gameMenuTitle", function() return "Supply chest" end)
  native("gameMenuId", function() return "chest" end)
  native("serverInfo", function() return {ping=42} end)
  native("hudState", function() return {titleTime=60, title="Round 1"} end)
  native("sidebar", function() return {Lines={{Text="Coins: 1250"}}} end)
  native("storageKeys", function() return {"layout.map", "zoom", "layout.hud"} end)
  native("storageGet", function() return nil end)
  native("mousePosition", function() return 12, 4 end)
  native("screenSize", function() return 320, 240 end)
  native("lightAt", function(x,y,z) assert(x==1 and y==64 and z==2) return 14,4,14 end)
  native("eventsDropped", function() return 0 end)
  local function block() return {id="minecraft:stone",name="Stone",x=1,y=63,z=2} end
  native("blockTarget", block)
  native("blocksInRadius", function(r, filter, limit)
    assert(r==4 and filter and limit==32)
    return {block()}
  end)
  local function sheep() return {name="Sheep",health=8,distance=4,entityId=23} end
  native("entities", function(r, kind)
    assert(r == 12 and kind == "living")
    return {{name="Cow",health=10,distance=6,entityId=22}, sheep()}
  end)
  native("entityTarget", function()
    if key == "Ref.EntityService.GetTarget" or key == "Ref.PlayerService.GetTarget" then return sheep() end
    return nil
  end)
end
native("invItems", function() return table.deepclone(items) end)
native("cursorUnlock", function() cursor = true end)
native("cursorLock", function() cursor = false end)
native("blockGet", function(x,y,z)
  if not library then assert(x == 1 and z == 2 and y == (answer and 64 or 63)) end
  local name = y == 64 and "Air" or "Stone"
  return {x=x, y=y, z=z, id="minecraft:" .. name:lower(), name=name}
end)
local files = {}
native("fileExists", function(path) return files[path] ~= nil, false end)
native("fileRead", function(path)
  if library then return files[path] end
  assert(path == configPath)
  return config
end)
native("fileWrite", function(path, data, append)
  if library then files[path] = (append and files[path] or "") .. data return end
  assert(path == configPath and not append)
  config = data
end)
local cancelled = false
native("httpCancel", function(id) assert(id == 7) cancelled = true return true end)
native("httpStart", function(url, method, body, headers, binary)
  assert(url == "https://example.com/" and (method or "GET") == "GET")
  assert(binary == (key == "HttpService.Request"))
  return 7
end)
native("httpPoll", function(id)
  assert(id == 7)
  requests = requests + 1
  if requests == 1 or CASE == "HttpService.Request/slow" or key == "Guide.cancel" then return nil end
  if key == "HttpService.Request" then return true, 200, "YWJj", {}, 3 end
  return true, 200, "Offline HTML", {["content-type"]="text/html"}
end)
local modelPath = key == "Guide.hand" and "models/bird/bird.glb" or "hat.glb"
native("modelAnimations", function(id)
  assert(assets[id] == modelPath)
  return {{Name="Spin", Duration=2.5}}
end)
native("modelPlay", function(id, clip, loop, value)
  assert(assets[id] == modelPath and clip == "Spin" and loop and value == 1)
  speed = value
end)
native("modelSpeed", function(id, value)
  assert(assets[id] and ((speed == 1 and value == 0) or (key == "Guide.hand" and speed == 0 and value == 0.5)))
  speed = value
end)
native("modelStop", function(id) assert(assets[id] and speed == (key == "Guide.hand" and 0.5 or 0)) stopped = true end)

local function printed(expected)
  local text = table.concat(logs, "\n"):gsub(" +", " ")
  assert(text:find(expected, 1, true), "Expected " .. expected .. ", got " .. text)
end
local function toggle(label, value) send("ui", widget(label).id, "change", value) end

local selectedHotbar=8
if key=="PacketService.Create" then
  native("setSelectedSlot",function(slot) selectedHotbar=slot end)
end
local highlight
if key=="Entity:Highlight" then
  native("entityTarget", function()
    if not CASE:find("/miss") then return {name="Cow",entityId=4,distance=2,health=8} end
  end)
  native("entityGet", function(id) assert(id==4) return {entityId=id,alive=true} end)
  native("entityHighlight", function(id,color) assert(id==4) highlight=color end)
end
if library then
  local store = {}
  player.yaw, player.pitch = 90, 0
  native("storageKeys", function() return table.keys(store) end)
  native("storageGet", function(k) return store[k] end)
  native("storageSet", function(k,v) store[k]=v end)
  native("serverInfo", function() return {address="server", ping=42} end)
  native("packetConnection", function() return {ConnectionId=1, Connected=true, Phase="play", AverageReceived=20, AverageSent=5} end)
  native("invItem", function(slot) if not items[slot].empty then return table.clone(items[slot]) end end)
  native("selectedSlot", function() if online then return 1 end end)
  native("entities", function() return {} end)
  native("playerName", function() if online then return player.name end end)
  native("blockTarget", noop)
  native("hudText", noop)
  native("hudRemove", noop)
  native("chatCommand", noop)
  native("sidebarSet", noop)
  native("sidebarClear", noop)
  native("notify", noop)
  native("cameraMoving", function() return false end)
  native("hold", function(_, active) assert(not active) end)
  native("invIsOpen", function() return false end)
  native("isKeyDown", function() return false end)
  native("screenSize", function() return 960,540 end)
  native("blocksInRadius", function() return {} end)
  native("blockHighlight", noop)
  native("pathfind", function() return {path={},reached=true} end)
  native("rotateEx", noop)
  native("anglesTo", function() return 0,-30 end)
  native("spySize", function() return 14 end)
  native("spyStats", function() return {Recording=capturing, Generation=3, Total=sequence, Sequence=sequence} end)
  native("spyList", function()
    return {{Id=sequence, Direction="Outgoing", Name="move_player_pos", Class="Pos", Time=1, Modified=true}}
  end)
end

local readTask = key:match("^Read%.(.+)")
local workflow = key:match("^Workflow%.(.+)")
local vanilla = key:match("^Vanilla%.(.+)")
if not vanilla and not readTask and not workflow then
  example()
  tick(2)
end
if vanilla then vanillaCase(vanilla, example, printed)
elseif workflow then
  guideWorkflows(workflow, CASE:match("/(.+)$") or "", printed)
elseif readTask then
  guideReads(readTask, CASE:match("/(.+)$") or "", printed)
elseif library then
  tick(120)
elseif menu then
  tick(30)
  if key == "Menu.PlayerService.GetPosition" then printed("Join a world first") end
  if key == "Menu.WorldService.GetTime" then printed("Clock --:--") end
  if key == "Menu.ItemService.GetSelectedSlot" then printed("Active slot - none") end
elseif refSample then
  if key == "Ref.ChatService.MessageReceived" then
    send("chat", "Hello")
    assert(#logs == 0)
    send("chat", "Test: !where")
  end
  tick(30)
  printed(CASE:match("^[^/]+/(.+)$"))
elseif key == "Guide.panel" then
  tick(11)
  assert(cursor and hasText("Height 64"))
  click("X")
  tick(11)
  assert(created == destroyed and not send("busy"))
elseif key == "Guide.menu" then printed("No world 0 false")
elseif key == "hello" then printed(answer and "Hello, Alex!" or "Ready")
elseif key == "score" then printed(answer and "Score 10" or "Score 5")
elseif key == "choice" then printed(answer and "hat.glb" or "Choose a file")
elseif key == "function" then printed(answer and "Hello Sam" or "Hello Alex")
elseif key == "PlayerService.GetPosition" then
  printed("64")
  if answer then assert(logs[1] == "64") else printed("1") printed("2") end
elseif key == "Vector3.new" then printed(answer and "3 3" or "5 5")
elseif key == "PlayerService.GetBlockPosition" then printed(answer and "on Air" or "on Stone")
elseif key == "EventService.FireEvent" then printed(answer and "low health: 7" or "low health: 4")
elseif key == "settings-window" then
  local label = "Show coordinate"
  local coordinate = widget(answer and "Start 1" or "Start 64")
  local existing = CASE=="settings-window/existing"
  assert(cursor and widget("Frame") and TOGGLE_VALUE(widget(label).Value)==(not existing))
  assert(coordinate.Visible == (not existing))
  toggle(label,existing)
  assert(coordinate.Visible == existing)
  printed("Saved setting " .. tostring(existing))
  assert(config:match('"show"%s*:%s*' .. tostring(existing)))
elseif key == "head-fit" then
  printed("Wearing hat.glb")
  assert(attached[1].part=="Head" and attached[1].opts.scale==0.5)
  assert(attached[1].opts.oy==(answer and 0.3125 or 0.25))
  tick(120)
  assert(detaches==1 and unloads==1)
elseif key == "Inst.Activated" then
  assert(cursor)
  click("Count: 0")
  click(answer and "Count: 5" or "Count: 1")
  widget(answer and "Count: 10" or "Count: 2")
elseif key == "textbox" then
  assert(cursor)
  click("Check path")
  printed(answer and "File models/cap.obj" or "File hat.glb")
elseif key == "load" then
  printed(answer and "hat.glb 18" or "hat.glb 6")
  assert(unloads == 1)
elseif key == "ModelService.Load" then
  assert(cursor)
  if CASE == "ModelService.Load/retry" then
    send("ui", widget("TextBox").id, "text", "models/broken.obj")
    click("Wear on head")
    assert(#warnings == 1 and warnings[1]:find("invalid face index") and not next(assets))
    table.remove(warnings)
    send("ui", widget("TextBox").id, "text", "models/hat.glb")
    click("Check file and retry")
    assert(assets[2] == "models/hat.glb")
  else
    click("Wear on head")
  end
  assert(attached[1].part == "Head" and attached[1].opts.scale == (answer and 0.5 or 0.9))
  click("Remove hat")
  assert(detaches == 1 and unloads == 1 and not next(assets))
  click("Wear on head") -- leave one model for Clear
  assert(attached[2])
elseif key == "Recipe.ToggleMenu" then
  assert(cursor and widget("Show coordinates").Visible == false)
  toggle("Show options", true)
  assert(widget("Show coordinates").Visible)
  toggle("Show coordinates", true)
  printed("Show coordinates true")
  printed("64")
elseif key == "Recipe.Settings" then
  local existing = CASE == "Recipe.Settings/existing"
  -- ui.lua can send the string "false". UiApi.set converts non-boolean Value via lua_tonumber.
  local value = widget("Remember this switch").Value
  assert(value == true or value == false or value == "false", tostring(value))
  local selected = TOGGLE_VALUE(value)
  assert(cursor and selected == (not existing))
  toggle("Remember this switch", existing)
  printed("Saved " .. tostring(existing))
  assert(config:match('"enabled"%s*:%s*' .. tostring(existing)))
elseif key == "Recipe.Hud" then
  assert(hasText("X 1   Y 64   Z 2"))
  online = false
  tick()
  assert(hasText("Waiting for a world"))
elseif key == "InventoryService.OnSlotChanged" then
  items[1] = {slot=1, id="minecraft:stone", name="Stone", count=3}
  tick(5)
  printed("empty -> Stone x3")
elseif key == "Recipe.Chat" then
  send("chat", "ignored")
  send("chat", "HELLO there")
  printed("Greetings 1 HELLO there")
elseif key == "HttpService.Request" then
  tick(42)
  if CASE == "HttpService.Request/slow" then
    assert(cancelled)
    printed("Cancelled")
  else
    assert(not cancelled)
    printed("base64 3 Preview length 3")
  end
elseif key == "Model:PlayAnimation" then
  assert(speed == 1 and attached[1].part == "Head")
  tick(40)
  assert(speed == 0 and not stopped)
  tick(40)
  assert(stopped and unloads == 1 and detaches == 1)
elseif key == "HttpService.RequestAsync" then
  printed("Offline HTML")
  assert(requests == 2)
elseif key == "Entity:Highlight" then
  if CASE:find("/miss") then printed("Aim at an entity") assert(not highlight)
  else
    assert(highlight and highlight~=-1)
    tick(65)
    assert(highlight==-1)
  end
elseif key == "PacketHook:SetEnabled" then
  assert(not gamePacket("attack"))
  send("key","g",true)
  send("key","g",false)
  assert(gamePacket("attack"))
  send("key","g",true)
  assert(not gamePacket("attack"))
elseif key == "Global.hookfunction" then
  assert(not gamePacket("attack") and gamePacket("punch"))
elseif key == "Guide.flight" then
  assert(gamePacket("move_player_pos",false,{y=75}))
  assert(gamePacket("client_tick_end"))
  assert(gamePacket("move_player_pos_rot",false,{y=74}))
  printed("Vertical step -1")
  assert(#logs==1)
elseif key == "Guide.landing" then
  assert(gamePacket("move_player_status_only",false,{onGround=false}))
  assert(gamePacket("move_player_pos",false,{onGround=true}))
  printed("Ground flag false")
  printed("Ground flag true")
elseif key == "Guide.mining" then
  for _,step in ipairs({"START_DESTROY_BLOCK","STOP_DESTROY_BLOCK"}) do
    assert(gamePacket("player_action",false,{action=step,sequence=8}))
    printed("Dig action "..step)
  end
elseif key == "Guide.lag" then
  for i=1,3 do assert(gamePacket("client_tick_end")) end
  printed("Client tick 3")
elseif key == "Guide.prediction" then
  assert(gamePacket("block_changed_ack",true,{sequence=7}))
  printed("Processed through 7")
elseif key == "Packet:Cancel" then
  assert(not gamePacket("attack") and gamePacket("punch"))
  tick(12)
  assert(#packetsSent == (answer and 2 or 1))
  tick(200)
  assert(gamePacket("attack"), "the hook must end after ten seconds")
elseif key == "Packet:Hold" then
  assert(gamePacket("container_click"), "a deferred chest click is ignored after the menu closes")
  assert(not gamePacket("punch") and gamePacket("attack"))
  tick(3)
  assert(cursor)
  click("Cancel")
  assert(#packetsSent == 2 and not held[2])
  assert(not gamePacket("punch"))
  tick(3)
  click("Send")
  assert(#packetsSent==3 and packetsSent[3]==4 and not held[4])
elseif key == "Guide.hold" then
  assert(not gamePacket("container_click") and not gamePacket("container_click") and gamePacket("attack"))
  send("key", "v", true)
  assert(table.concat(packetsSent, ",") == "3,1,2", "held clicks go out in order")
elseif key == "PacketService.Create" then
  printed("set_carried_item Outgoing")
  assert(packetsSent[1] == 7 and selectedHotbar==1, "raw slot zero must match local slot one")
elseif key == "Guide.cancelPacket" then assert(not gamePacket("attack") and gamePacket("punch"))
elseif key == "Guide.unhook" then
  assert(not gamePacket("attack"))
  tick(102)
  assert(gamePacket("attack"))
elseif key == "Guide.delay" then
  assert(not gamePacket("attack") and #packetsSent == 0)
  tick(12)
  assert(#packetsSent == 1)
elseif key == "Guide.hand" then
  assert(polls >= 2 and attached[1].part == "RightHand" and speed == 1)
  tick(105)
  assert(stopped and unloads == 1 and detaches == 1)
elseif key == "Guide.cancel" then
  tick(42)
  printed("Cancelled")
  assert(cancelled)
else error("Missing assertions for " .. key) end
tick(3)
finish()
assert(#warnings == 0, table.concat(warnings, "\n"))
assert(not capturing and not next(jobs))
-- Like LuaScript's host cleanup, release owned resources before closing the VM.
-- No synthetic Lua 'clear' event. Config writes outlive the execution.
for handle in pairs(attached) do N.modelDetach(handle) end
for id in pairs(assets) do N.modelUnload(id) end
for id in pairs(widgets) do N.uiDestroy(id) end
local failedLoads = CASE == "ModelService.Load/retry" and 1 or 0
assert(loads == unloads + failedLoads and nextHandle == detaches and created == destroyed)
