-- Change the session while actions are asleep. A new menu can have the same ID and slots.
local level, held, jobsHttp, listening = 1, {}, {}, {}
local steps, stops, takes, clears, places, pathReads, late, aborts = 0,0,0,0,0,0,0,0
local turning, httpResult, httpId = false, false, 0
local function listen(id,on)
  assert((not listening[id])==on)
  listening[id]=on or nil
end
native("eventListen",listen)
native("actionContext",function() if online then return level,4 end end)
native("playerHealth",function() assert(online) return player.health,20 end)
native("blockGet",function(x,y,z) return {x=x,y=y,z=z,id="minecraft:stone"} end)
native("blockBreakStep",function() steps=steps+1 return false end)
native("blockStopBreak",function() stops=stops+1 end)
native("blockBreakTicks",function() return 500 end)
native("blockPacketMine",function(x,y,z,stage)
  if stage=="abort" then aborts=aborts+1 elseif stage~="start" then late=late+1 end
end)
native("tradesOpen",function() return true end)
native("containerInfo",function() return {id=4} end)
native("tradeSelect",noop)
native("tradeTake",function() takes=takes+1 return true end)
native("invItems",function() return {} end)
native("craftClear",function() clears=clears+1 end)
native("craftPlace",function() places=places+1 return true end)
native("craftTake",function() takes=takes+1 return 1 end)
native("craftRecipes",function(id) return {{Id=1,Result=id,Craftable=true}} end)
native("craftInfo",function() return {Result={id="minecraft:stick"}} end)
native("pathfind",function()
  pathReads=pathReads+1
  return {path={{x=1,y=64,z=2},{x=1,y=65,z=5}},reached=true}
end)
native("entities",function() return {} end)
native("blocksInRadius",function() return {{x=1,y=64,z=3,id="minecraft:stone"}} end)
native("anglesTo",function() return 0,0 end)
native("hold",function(key,on) held[key]=on or nil end)
native("playerSprint",noop)
native("camTracking",function() return false end)
native("cameraMoving",function() return turning end)
native("cancelCamera",function() turning=false end)
native("rotateEx",function() turning=true end)
native("modelPlay",noop)
native("modelStop",noop)
native("modelAnimationListen",listen)
native("httpStart",function()
  httpId=httpId+1
  jobsHttp[httpId]=true
  return httpId
end)
native("httpPoll",function(id)
  assert(jobsHttp[id])
  if not httpResult then return nil end
  jobsHttp[id]=nil
  if httpResult=="timeout" then return false,"request timed out" end
  return true,200,"ok",{},2
end)
native("httpCancel",function(id) jobsHttp[id]=nil return true end)
player.yaw,player.pitch=0,0
boot("")
local path=require("pathing")
assert(not pcall(Services.Blocks.GetBlock(1,64,3).PacketMine,math.huge))
for _,kind in ipairs({"death","respawn","level","reconnect","disconnect"}) do
  online,player.health=true,20
  send("join")
  local b=Services.Blocks.GetBlock(1,64,3)
  local model=Services.ModelService.Load("bird.glb")
  model:PlayAnimation("idle",true)
  local done={}
  spawn(function() done.broken=b:Break() end)
  spawn(function() done.mined=b:PacketMine() end)
  spawn(function() done.trade=Services.VillagerService.Trade(1,3) end)
  spawn(function() done.craft=Services.CraftingService.FastCraft("stick",5) end)
  spawn(function() done.route=path.Goto(1,65,5) end)
  turning=true
  spawn(function() done.camera=Services.CameraService.WaitForRotation() end)
  spawn(function() done.clip=table.pack(model:GetAnimationEndedSignal():Wait()) end)
  spawn(function()
    local ok,asset=pcall(Services.ModelService.LoadAsync,"hat.glb")
    if ok then asset:Unload() end
    done.loaded=ok
  end)
  httpResult=false
  spawn(function() done.http=Services.HttpService.Get("https://example.invalid") end)
  checkErrors()
  assert(held.forward and path.IsBusy() and next(jobs) and next(jobsHttp))
  local stepCount,takeCount,placeCount,paths=steps,takes,places,pathReads
  if kind=="death" then
    player.health=0
    send("sync","event","death",42,true,false,{message="test"})
  elseif kind=="respawn" then
    send("packetrespawn",world.dimension,world.dimension)
  elseif kind=="level" then
    level=level+1
    world.dimension="minecraft:the_nether"
    send("packetrespawn","minecraft:overworld",world.dimension)
  else
    online=false
    send("leave")
    if kind=="reconnect" then online=true send("join") end
  end
  httpResult=kind=="disconnect" and "timeout" or "ok"
  tick(4)
  assert(steps==stepCount and takes==takeCount and places==placeCount and clears==0,kind.." stale action")
  assert(pathReads==paths and not path.IsBusy() and not next(held) and done.route==false,kind.." path")
  assert(done.broken==false and done.mined==false and done.trade==0 and done.craft==0,kind.." results")
  assert(done.camera==false and done.clip and done.clip.n==0,kind.." animation")
  assert(done.loaded==false and not next(jobs),kind.." import")
  assert(done.http.Success==(kind~="disconnect") and not next(jobsHttp),kind.." HTTP")
  model:Unload()
  assert(not next(assets) and not next(listening) and not send("busy"),kind.." leftovers")
end
assert(stops==1 and aborts==1 and late==0)
-- The follow target is lost. No old wakeup may move the new player.
online=true
send("join")
path.Follow("missing")
assert(path.IsBusy())
send("leave")
send("join")
tick(2)
assert(not next(listening) and not path.IsBusy() and not send("busy"))
-- Mine must not begin another route after respawning during Break.
local mined,previousSteps=nil,steps
spawn(function() mined=path.Mine("stone",3) end)
checkErrors()
assert(steps==previousSteps+1 and path.IsBusy())
send("packetrespawn",world.dimension,world.dimension)
tick(3)
assert(mined==0 and steps==previousSteps+1 and not path.IsBusy() and not next(held))
assert(not next(listening) and not send("busy"))
-- Two Await calls share one job. After a disconnect, cancellation must settle both.
httpResult=false
local request=Services.HttpService.Request({Url="https://example.invalid"})
local a,b
spawn(function() a=request:Await() end)
spawn(function() b=request:Await() end)
send("leave")
assert(request:Cancel() and not request:Cancel())
tick(2)
assert(a and a==b and a.Cancelled and not next(jobsHttp) and not send("busy"))

-- Standalone file imports and finite UI animations work even before joining.
online=false
local obj={x=0}
local tween=Services.TweenService.Create(obj,.15,{x=3})
local ended
spawn(function() ended=tween.Completed:Wait() end)
tween:Play()
spawn(function() Services.ModelService.LoadAsync("bird.glb"):Unload() end)
online=true
send("join")
tick(6)
assert(ended=="Completed" and obj.x==3 and not next(jobs) and not next(assets))
local m=Services.ModelService.Load("bird.glb")
local signal=m:GetAnimationEndedSignal()
local calls=0
local conn=signal:Connect(function() calls=calls+1 end)
m:PlayAnimation("running",true)
spawn(function() assert(select("#",signal:Wait())==0) end)
m:StopAnimation()
tick()
assert(calls==0 and conn.Connected)
m:PlayAnimation("again",false)
send("modelanimationend",m._id,"again")
assert(calls==1)
-- A native completion queued before a transfer may arrive after the player was replaced.
local stale
spawn(function() stale=table.pack(signal:Wait()) end)
send("packetrespawn",world.dimension,world.dimension)
send("modelanimationend",m._id,"old")
tick()
assert(stale.n==0 and calls==2)
conn:Disconnect()
assert(not next(listening) and not send("busy"))
m:Unload()
