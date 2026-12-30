-- Both engines use identical game data. Only the protocol of the native adapter changes.
native("watchAllKeys", noop)
native("packetListen", function(on) subscriptions.packet=on or nil end)
native("packetBlock", noop)
native("packetRule", noop)
native("hookPacket", noop)
native("spyList", empty)
native("spyFields", function() return {health=17, food=15, display="label"} end)
native("spyHookField", function(_, key) return ({health=17, food=15, display="label"})[key] end)
native("spyInfo", function(id) return {Id=id,Name="set_health",Direction="Incoming",Class="ClientboundSetHealthPacket"} end)
if LEGACY then
  native("eventListen", function(kind) subscriptions[kind]=true end)
  N.signalListen=nil
end

native("pathfind",function() return {path={},reached=false} end)
for _,api in ipairs({"sidebarSet","silentLook","rotateEx","cameraMoving","camTracking","camTrack","cancelCamera","playerSprint"}) do native(api,noop) end
if TEST_NAME=="imports/humancam.lua" then
  native("anglesTo",function() return 1,2 end)
  native("blockTarget",function() return {x=2,y=63,z=0,id="minecraft:stone",air=false} end)
  native("entityTarget",function() return {entityId=8,name="Target",x=2,y=64,z=0} end)
end
if VARIANT=="probe" then
  if TEST_NAME=="macro menu" or TEST_NAME:sub(1,8)=="no world" then online=false end
  if TEST_NAME:sub(1,5)=="sort " then
    native("invIsOpen",function() return true end)
    native("containerInfo",function() return {id=5,slots=2,ghost=TEST_NAME=="sort ghost"} end)
    native("containerItems",function() return {{slot=1,empty=true},{slot=2,id="minecraft:stone",name="Stone",count=2}} end)
    native("containerClick",noop)
  end
  local original = N.readModule
  N.readModule=function(name)
    if name=="counter" or name=="counter.lua" then
      return true, "loads=loads+1 return {}", "libraries/counter.lua"
    end
    return original(name)
  end
  native("fileWrite",function(_,text) FILE_VALUE=text end)
  if TEST_NAME=="occupied block" then
    native("blockGet",function(x,y,z) return {x=x,y=y,z=z,id="minecraft:dirt",air=false} end)
  end
  world.time=12520
  native("serverInfo",function() return {address="",singleplayer=true} end)
  if TEST_NAME=="waypoint remote" then native("serverInfo",function() return {address="server",singleplayer=false} end) end
  native("worldSaveId",function() return "local-id" end)
  native("storageGet",function(key)
    if key=="waypoints:single:minecraft:overworld" or key=="waypoints:server:minecraft:overworld" then return '{["base"]={[1]=1,[2]=64,[3]=3}}' end
  end)
  native("httpStart",function(_,_,body,headers)
    HTTP_BODY,HTTP_HEADERS=body,headers
    return 17
  end)
  native("httpPoll",function() return true,200,"false",{},5 end)
  native("packetNext",function() return 23 end)
  native("itemInteract",function(hand) HAND=hand return "item" end)
  local function slot(n)
    if n==41 then return {slot=n,id="minecraft:shield",count=1,name="Shield",kind="other",Key="shield"} end
    if n==1 or n==2 then return {slot=n,id="minecraft:stone",count=n,name="Stone",kind="block",Key="stone"} end
    return {slot=n,empty=true}
  end
  native("invItem",slot)
  native("invItems",function() local out={} for n=1,41 do out[n]=slot(n) end return out end)
  native("setSelectedSlot",noop)
end

if TEST_NATIVES then
  for key,fn in pairs(TEST_NATIVES) do N[key]=fn end
  TEST_NATIVES=nil
end
if VARIANT=="small" then width,height=320,240 end
boot(TEST_CODE,TEST_NAME)
if VARIANT=="probe" then
  if TEST_NAME=="native:bundle" and not LEGACY then
    local child = Services.PacketService.GetFields(FIXTURE).packets[1]
    assert(child.Class=="ClientboundSetHealthPacket" and child.health==child.Fields.health)
  end
  if subscriptions.packet then send("packet","received","set_health",false,0) end
  if TEST_NAME:sub(1,5)=="hook:" then
    local direction=false
    if LEGACY then direction="in" end
    HOOK_REPLY=send("sync","packet",1,12,direction,TEST_NAME=="hook:nil" and "set_score" or "set_health")
  end
  tick(5)
  RESULT=tostring(OUT)
elseif VARIANT=="small" then
  tick(12)
  for _,w in pairs(widgets) do
    if w.Draggable and w.Size and w.Position then
      local p,s=w.Position,w.Size
      local x,y=width*p[1]+p[2],height*p[3]+p[4]
      local right,bottom=x+width*s[1]+s[2],y+height*s[3]+s[4]
      assert(x>=0 and y>=0 and right<=width and bottom<=height,
        string.format("%s at %g,%g to %g,%g outside %dx%d",TEST_NAME,x,y,right,bottom,width,height))
    end
  end
  RESULT="ok"
else
  tick(24)
  RESULT=table.concat({created-destroyed,#Services.BindService.GetBinds(),tostring(capture),tostring(send("busy")),#warnings},"/")
end
finish()
