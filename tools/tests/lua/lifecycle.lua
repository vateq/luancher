-- Strict, local fixtures. Any native not listed here or in the common host is missing and fails on use.
local subscriptions = {target=true, blocktarget=true, menu=true}
local function subscription(name,on)
  assert((subscriptions[name] or false) ~= on, "unbalanced registration: "..name)
  subscriptions[name]=on or nil
end
native("signalListen",subscription)
native("eventListen",subscription)
native("worldListen",subscription)
native("packetSubscribe",function(on) subscriptions.packet=on or nil end)
native("packetEvents",function() return {Dropped=0} end)
native("packetNext",noop)
-- Real packet names, so a script with a misspelled Enum.Packet fails here.
native("packetTypes",function()
  local list={}
  for id,dir,class,phase in read("tools/packet-names.txt"):gmatch("([%w_]+)|(%w+)|([^|\r\n]*)|([^|\r\n]*)") do
    list[#list+1]={id=id,dir=dir,class=class,phase=phase}
  end
  return list
end)
native("hookPacket",function(id) subscriptions["hook"..id]=true end)
native("unhookPacket",function(id) subscriptions["hook"..id]=nil end)
local capture=false
local cursor={Generation=1,Total=0,Cost=0}
native("spyStart",function() capture=true return 1 end)
native("spyStop",function() capture=false end)
native("spyStats",function()
  return {Recording=capture, Count=0, Total=0, Oldest=0, Sequence=0, Readers=capture and 1 or 0, Session=1,
          Generation=1, Budget=1000, Cursor=cursor}
end)
native("spyPage",function() return {Packets={}, Cursor=cursor, HasMore=false, Missed=0, Reset=false} end)
native("spySize",function() return 0 end)
native("hold",function(_,enabled) assert(enabled==false, "expected cleanup only") end)
native("packetConnection",function() return {Phase="Play"} end)
for _,name in ipairs({"hudText","hudRemove","chatCommand","chatShow","notify","fileMkdir","fileWrite",
                      "storageSet","storageGet","fileRead","cursorUnlock","cursorLock","blockTarget","entityTarget"}) do
  native(name,noop)
end
local function empty() return {} end
native("entityIndex",empty)
native("commandChildren",function() assert(online) return {{Name="help",Kind="Literal",Children=1}} end)
native("areaHeights",function(x,z,w,d)
  assert(online and w==7 and d==7)
  local t={}
  for i=1,w*d do t[i]={X=x+(i-1)%w,Z=z+math.floor((i-1)/w),Loaded=false} end
  return t
end)
native("recipeBook",empty)
native("recipeBookState",function() return {Count=0,Revision=1,Settings={}} end)
for _,name in ipairs({"fileList","entities","players","blocksInRadius","storageKeys","effectList","itemEditEnchantments","spyRules","spyClasses"}) do
  native(name,empty)
end
native("accountInfo",function() return player.name,player.uuid,true end)
local width,height=900,500
if VARIANT=="menu" and TEST_NAME:match("^scripts/") then width,height=320,240 end
native("screenSize",function() return width,height end)
native("tickState",function() return {TickRate=20,Frozen=false,StepsRemaining=0,RunsNormally=true} end)
native("screenOpen",noop)
native("cursorLocked",function() return false end)
native("containerInfo",function() assert(online) return {id=0,slots=46,isPlayerInventory=true,type="inventory",title="",ghost=false} end)
native("containerItems",function() assert(online) return {} end)
native("gameMenuId",function() return online and "Game" or "MainMenu" end)
native("mousePosition",function() return 0,0 end)
native("mouseDown",function() return false end)
native("isKeyDown",function() return false end)
native("playerOnGround",function() if online then return true end end)
native("fishState",noop)
native("actionbar",noop)
native("cameraInfo",function() if online then return {x=1,y=65,z=2,lx=0,ly=0,lz=1,yaw=0,pitch=0} end end)
native("serverInfo",function() return {address="example",ping=10} end)
native("playerName",function() if online then return player.name end end)
native("selectedSlot",function() if online then return 1 end end)
native("worldBounds",function() return {MinY=-64, MaxY=319} end)
native("worldColumn",function() return {ChunkX=0,ChunkZ=0,SurfaceY=63} end)
native("weatherAt",function() return {Precipitation="NONE"} end)
native("worldTrace",noop)
native("blockGet",function(x,y,z) assert(online) return {x=x,y=y,z=z,id="minecraft:air",air=true} end)
native("invIsOpen",function() return false end)
native("invItem",function(i) assert(online) return {slot=i,empty=true} end)
native("invItems",function()
  assert(online)
  local items={}
  for i=1,41 do items[i]={slot=i,empty=true} end
  return items
end)
player.uuid="00000000-0000-0000-0000-000000000123"
player.yaw,player.pitch,player.armor,player.vx,player.vy,player.vz=0,0,0,0,0,0
assert(not Services and not dispatch and created==0)
if OFFLINE_OWNER then
  -- The game is a fixture. The two LuaScript owners, HUD maps, bind counts and UI trees are real.
  for _, name in ipairs({"uiNew","uiParent","uiDestroy","uiSet","uiSetUDim","uiSetOptions",
                        "hudText","hudRemove","hudClear","watchAllKeys"}) do
    N[name]=assert(OFFLINE_OWNER[name],name)
  end
  OFFLINE_OWNER=nil
  native("watchKey",OFFLINE_WATCH)
  OFFLINE_WATCH=nil
  boot(TEST_CODE,TEST_NAME)
  function cycle(phase)
    if phase=="leave" then
      online=false
      send("leave")
    elseif phase=="join" then
      world.dimension="minecraft:the_nether"
      player.entityId=24
      online=true
      send("join")
    end
    tick(14)
    if VARIANT=="menu" and (TEST_NAME=="scripts/world_probe.lua" or TEST_NAME=="scripts/watch_changes.lua") then
      assert(#warnings==1 and warnings[1]=="Join a world first")
    else
      assert(#warnings==0,warnings[1])
    end
    return #Services.BindService.GetBinds()
  end
  finish()
  return
end
if TRANSLATION then prepareTranslation() end
boot(TEST_CODE,MPY_CODE and TEST_NAME .. ".mpy" or TEST_NAME)
tick(12)
if not online then
  online=true
  send("join")
  tick(12)
  online=false
  send("leave")
  tick(6)
else
  -- Clear while the player is still in the world. The next Execute should recreate the same live resources.
  local names={}
  for name in pairs(subscriptions) do names[#names+1]=name end
  table.sort(names)
  RESOURCE_STATE=table.concat({created-destroyed,#Services.BindService.GetBinds(),
    tostring(capture),tostring(send("busy")),table.concat(names,",")},"/")
end
if VARIANT=="menu" and (TEST_NAME=="scripts/world_probe.lua" or TEST_NAME=="scripts/watch_changes.lua") then
  assert(#warnings==1 and warnings[1]=="Join a world first" and not send("busy"))
else
  assert(#warnings==0, warnings[1])
end
-- Draggable windows must start within the UI viewport even at Minecraft's small 320 x 240 scale.
local count=0
for _,w in pairs(widgets) do
  if w.Draggable and w.Size and w.Position then
    count=count+1
    local p,s=w.Position,w.Size
    local x,y=width*p[1]+p[2],height*p[3]+p[4]
    local right,bottom=x+width*s[1]+s[2],y+height*s[3]+s[4]
    assert(x>=0 and y>=0 and right<=width and bottom<=height,
      string.format("%s window at %g,%g to %g,%g outside %dx%d",TEST_NAME,x,y,right,bottom,width,height))
  end
end
if TEST_NAME=="scripts/modmenu.lua" then assert(count==7,"missing menu columns") end
if TRANSLATION then compareTranslation(subscriptions,capture) end
