local subscriptions, enabled, disabled = {target=true, blocktarget=true, menu=true}, 0, 0
local function listen(name, state)
  assert((subscriptions[name] or false) ~= state)
  if state then enabled = enabled + 1 else disabled = disabled + 1 end
  subscriptions[name] = state or nil
end
native("eventsDropped",function() return 7 end)
native("signalListen",listen)
native("hudFrames",function(on) listen("frames",on) end)
native("soundListen",function(on) listen("sound",on) end)
local installed = false
N.particleListen = function(on)
  if not installed then return false, "missing particle hook" end
  listen("particles",on)
  return true
end
local scale, reads = 1, 0
native("displayInfo", function()
  reads = reads + 1
  return { GuiScale=scale, Packs={"pack"} }
end)
native("textLayout",function(text,width)
  assert(text=="abc" and width==12)
  return {Lines={"ab","c"}, Widths={12,6}, Width=12, Height=18}
end)
native("narrateUi",function(text) return text=="ok" end)
native("cameraMatrices",function() return {X=0,Y=64,Z=9,Rotation={0,1}} end)
native("screenRay",function(x,y) if x==0 and y==7 then return 0,64,9,0,1,0 end end)
native("weatherAt",function(x,y,z) assert(x==-2 and y==64 and z==9) return {Rain=.5} end)
native("playSoundAt",function(id,x,y,z,v,p,loop)
  assert(id=="minecraft:ui.button.click" and x==-1.2 and y==64 and z==9 and v==0 and p==1 and loop)
  return 42
end)
native("simpleParticle",function(id,x,y,z,dx,dy,dz)
  if id=="minecraft:dust" then return nil,"requires_parameters" end
  assert(x==-1.2 and dx==0 and dy==1 and dz==0)
  return 43
end)
local removed={}
native("effectRemove", function(handle)
  assert(not removed[handle])
  removed[handle]=true
  return handle==42
end)
boot([=[
local c, r, s = Services.CameraService, Services.RenderService, Services.SoundService
assert(Services.RunService:GetDroppedEventCount()==7)
local p=Vector3.new(-1.2,64,9)
assert(Services.WorldService:GetWeatherAt(p).Rain==0.5)
local origin, direction=c:ScreenRay(0,7)
assert(origin==c.GetMatrices().Position and direction.Y==1 and not c.ScreenRay(11,12))
assert(not pcall(c.ScreenRay,0/0,0))
assert(r:GetTextLayout("abc",12).Lines[2]=="c" and not pcall(r.GetTextLayout,"abc",0))
assert(Services.NotificationService.Narrate("ok") and not Services.NotificationService:Narrate(""))
local sound=s:PlayAt("minecraft:ui.button.click",p,0,nil,true)
assert(sound.Remove() and not sound:Remove() and not pcall(s.PlayAt,"sound",p,2,0))
local particle=r.SpawnParticle("minecraft:flame",p,direction)
assert(not particle:Remove() and not particle:Remove())
local missing,why=r:SpawnParticle("minecraft:dust",p)
assert(not missing and why=="requires_parameters")
assert(not pcall(r.SpawnParticle,"minecraft:flame",p,Vector3.new(0,17,0)))
local ok,err=pcall(r.OnParticles.Connect,function() end)
assert(not ok and tostring(err):find("missing particle hook") and not r.OnParticles:HasConnections())
local off=on("target",function(id) event=id end)
once("menu",function(name) menu=name end)
Services.GameService.OnMenuChange:Once(function(_,old) previous=old end)
Services.Blocks.OnTarget:Once(function(block) assert(not block) blockDone=true end)
Services.EntityService.OnTarget:Once(function(entity) assert(not entity) entityDone=true end)
Services.RunService.HudFrames:Once(function(n,partial) assert(partial==.4) frames=n end)
s.OnSound:Once(function(data) soundId=data.Id end)
waitTicks(1)
off:Disconnect()
assert(not c.GetMatrices() and not c.ScreenRay(0,7) and not Services.WorldService.GetWeatherAt(p))
local handle,reason=s.PlayAt("sound",p)
assert(not handle and reason=="no_world")
assert(select(2,r:SpawnParticle("minecraft:flame",p))=="no_world")
assert(r.GetTextLayout("abc",12).Height==18 and Services.NotificationService.Narrate("ok"))
r.OnDisplayChanged:Once(function(before,after)
  assert(before.GuiScale==1)
  resized=after.GuiScale
end)
local batch,skipped=r.OnParticles:Wait(1)
assert(#batch==1 and batch[1].Id=="flame")
overflow=skipped
]=])
assert(enabled==5 and disabled==3 and subscriptions.target and subscriptions.blocktarget and subscriptions.menu)
online=false
send("target",88)
send("blocktarget")
send("menu","options","pause")
send("hudframes",5,.4)
send("localsound",{Id="music"})
assert(subscriptions.target and disabled==7 and previous=="pause" and menu=="options")
assert(event==88 and blockDone and entityDone and frames==5 and soundId=="music")
installed=true
tick()
assert(subscriptions.particles and not subscriptions.target)
send("localparticles",{{Id="flame"}},9)
scale=2
tick(20)
assert(reads==2 and resized==2 and overflow==9 and removed[42] and removed[43])
assert(not next(subscriptions) and enabled+3==disabled and not send("busy"))
