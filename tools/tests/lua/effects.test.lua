local calls,particles=0,0
native("scriptProfile",function()
  return {Name="demo",Execution=5,Enabled=true,Status="running",MemoryKiB=125,EventsDropped=0,
          Callbacks={{Callback="heartbeat",Resumes=12,TotalMs=3,MeanMs=.25,MaxMs=1}}}
end)
native("playSoundOn",function(id,entity,volume,pitch,loop)
  assert(online and id=="entity.player.levelup")
  calls=calls+1
  if entity==-1 then return nil,"no_entity" end
  assert(entity==17 and volume==1 and pitch==1 and not loop)
  return 7
end)
native("effectRemove",function(h) assert(h==7) return true end)
native("simpleParticle",function(id,x,y,z,dx,dy,dz,...)
  particles=particles+1
  assert(x==1 and y==64 and z==2 and dx==0 and dy==0 and dz==0)
  local rgb,scale,block,target=...
  if id=="flame" then assert(select("#",...)==0)
  elseif id=="block" then assert(block=="minecraft:stone" and rgb==nil and scale==nil)
  else assert(id=="dust_color_transition" and rgb==0x00C8FF and scale==1.5 and target==0 and block==nil) end
  return 10+particles
end)
online=false
boot([=[
local run,s,r=Services.RunService,Services.SoundService,Services.RenderService
local profile=run:GetScriptProfile()
assert(profile.MemoryKiB==125 and profile.Callbacks[1].Resumes==12)
local p=Services.Players.LocalPlayer
local pos=Vector3.new(1,64,2)
assert(select(2,s.PlayOn("sound",p))=="no_world")
assert(select(2,r.SpawnParticle("block",pos,nil,{Block="stone"}))=="no_world")
waitTicks(1)
assert(not pcall(s.PlayOn,"sound",1.5) and not pcall(s.PlayOn,"sound",p,5))
assert(not pcall(s.PlayOn,"sound",p,1,0) and not pcall(s.PlayOn,"sound",p,1,1,1))
assert(select(2,s.PlayOn("entity.player.levelup",-1))=="no_entity")
local effect=s:PlayOn("entity.player.levelup",p)
s.OnEnded:Once(function(h,reason) ended=h==effect.Handle and reason=="removed" end)
assert(effect:Remove() and effect.Handle==7 and not effect:Remove())
for _,opts in ipairs({false,{Scale=0},{Scale=4.1},{Block=false},{Color={R=2}},{TargetColor=-1},{Typo=1}}) do
  assert(not pcall(r.SpawnParticle,"flame",pos,nil,opts))
end
assert(r.SpawnParticle("flame",pos).Handle==11)
assert(r:SpawnParticle("block",pos,nil,{Block={Id="minecraft:stone"}}).Handle==12)
assert(r.SpawnParticle("dust_color_transition",pos,nil,{Color=Color3.fromRGB(0,200,255),Scale=1.5,TargetColor=0}).Handle==13)
local model=Services.ModelService.Load("models/hat.glb")
local hat=model:AttachTo(p,Enum.BodyPart.Head,{FitEquipment=true,HideWhenSleeping=false})
assert(not pcall(hat.Set,hat,{FitEquipment=1}) and not pcall(hat.Set,hat,{HideWhenSleeping="yes"}))
waitTicks(1)
hat:Set({FitEquipment=false,HideWhenSleeping=true})
]=])
online=true
send("join")
tick()
local opts=attached[1].opts
assert(opts.fitEquipment and opts.hideWhenSleeping==false)
send("localsoundend",7,"removed")
tick()
assert(ended and calls==2 and particles==3 and not opts.fitEquipment and opts.hideWhenSleeping and not send("busy"))
