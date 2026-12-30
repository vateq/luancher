-- Model the relevant 26.3 ServerPlayerGameMode branches. Server ticks are independent of client ticks.
local queue,trace,age,remembered,delayed,broken={}, {},0,nil,nil,0
local stage,slot,tool,revision,loaded=0,1,"pick",0,true
local block,speed,reform,visible="stone",1,false,"stone"
local function destroy()
  broken=broken+1
  if not reform then block,visible="air","air" end
end
local function receive(action)
  if action=="start" then
    if speed>=1 or player.gamemode=="creative" then destroy()
    else remembered=age end
  elseif action=="stop" and remembered then
    if speed*(age-remembered+1)>=.7 then destroy() else delayed=remembered end
    remembered=nil
  elseif action=="abort" then remembered=nil end
end
local function advance(count)
  for _=1,count do
    age=age+1
    if delayed and speed*(age-delayed+1)>=1 then destroy() delayed=nil end
    for _,action in ipairs(queue) do receive(action) end
    queue={}
    tick()
  end
end
local function reset(s,gen)
  speed,reform=s,gen
  block,visible,trace,queue,remembered,delayed="stone","stone",{},{},nil,nil
  broken,slot,stage,revision,loaded=0,1,0,0,true
  player.gamemode="survival"
end
local synced
native("setSelectedSlot",function(i) slot=i end)
local function sendAction(action)
  if action=="start" and synced and synced~=slot then trace[#trace+1]="wrong server tool" end
  trace[#trace+1]=action queue[#queue+1]=action
end
native("selectedSlot",function() return slot end)
native("invItem",function() return {id=tool,damage=0,Components={tool=revision}} end)
native("worldChunkLoaded",function() return loaded end)
native("blockGet",function(x,y,z)
  if not loaded then trace[#trace+1]="read unloaded chunk" return nil end
  return {x=x,y=y,z=z,id=visible,air=visible=="air",State={age=stage}}
end)
native("blockBreakTicks",function() return speed<=0 and -1 or math.ceil(1/speed) end)
native("blockPacketMine",function(x,y,z,kind) sendAction(kind) end)
native("blockStopBreak",function() sendAction("abort") end)
native("blockBreakStep",function(x,y,z,start)
  if start then sendAction("start") end
  if speed>=1 then visible="air" return true end -- client prediction
  if not start and age%5==0 then sendAction("stop") return true end
  return false
end)
boot("")
local function target() return Services.Blocks.GetBlock(2,64,3) end
local function attempt(method)
  local out,b={},target()
  spawn(function() out.ok=b[method](b) end)
  checkErrors()
  return out,b
end
local failed={}
local function expect(ok,what) if not ok then failed[#failed+1]=what.." ("..table.concat(trace,",")..")" end end
reset(1,true)
for i=1,3 do
  local a=attempt("PacketMine")
  advance(3)
  expect(broken==i and a.ok==false and #trace==i,"regenerated block needs one START per attempt")
end
reset(.2,false)
local wait=attempt("PacketMine")
tick(6) -- start and stop arrive together
advance(2)
expect(wait.ok==false and delayed and broken==0,"early STOP is delayed, not a confirmation")
advance(4)
expect(broken==1,"server finishes delayed work")
reset(.25,false)
local normal=attempt("PacketMine")
advance(8)
expect(normal.ok and table.concat(trace,",")=="start,stop" and broken==1,"normal block")
reset(-1,false)
player.gamemode="creative"
local creative=attempt("PacketMine")
advance(3)
expect(creative.ok and broken==1 and #trace==1,"creative uses START even on bedrock")
for _,method in ipairs({"PacketMine","Break"}) do
  for _,change in ipairs({"block","state","slot","component","chunk"}) do
    reset(.2,false)
    local a=attempt(method)
    advance(1)
    if change=="block" then block,visible="wood","wood"
    elseif change=="state" then stage=1
    elseif change=="slot" then slot=2
    elseif change=="component" then revision=1
    else loaded=false end
    advance(9)
    expect(a.ok==false and table.concat(trace,",")=="start,abort" and broken==0,method.." stale "..change)
  end
  reset(.2,false)
  local pending,owner=attempt(method)
  advance(1)
  owner:PacketMineAbort()
  advance(10)
  expect(not pending.ok and table.concat(trace,",")=="start,abort",method.." resumed after abort")
  reset(.2,false)
  local b=target()
  visible="wood"
  spawn(function() b[method](b) end)
  advance(10)
  expect(#trace==0,method.." stale snapshot")
end
reset(.2,false)
local pending,owner=attempt("PacketMine")
advance(4)
owner:PacketMineStop()
advance(5)
expect(pending.ok==false and broken==1 and table.concat(trace,",")=="start,stop","manual STOP must not be duplicated")
reset(1,true)
local b=target()
b:PacketMineStart()
b.PacketMineStop()
b:PacketMineAbort()
advance(1)
expect(broken==1 and table.concat(trace,",")=="start,stop,abort","manual packets stay one for one")
reset(1,false)
local quick=attempt("Break")
expect(quick.ok and broken==0,"client prediction is immediate")
advance(1)
expect(broken==1 and #trace==1,"one-hit Break")
-- Hotbar changes are local until MultiPlayerGameMode.tick. START does not run that sync.
for _,method in ipairs({"PacketMine","Break"}) do
  reset(1,false)
  synced=slot
  Services.ItemService.SelectSlot(3)
  local a=attempt(method)
  synced=slot
  advance(4)
  expect(a.ok and table.concat(trace,",")=="start",method.." sent before tool selection")
  reset(1,false)
  synced=slot
  Services.InventoryService.SelectSlot(3)
  local b=attempt(method)
  slot,synced=5,5
  advance(4)
  expect(b.ok==false and #trace==0,method.." tool changed before first START")
end
assert(#failed==0,table.concat(failed,"\n"))
assert(not send("busy"))
