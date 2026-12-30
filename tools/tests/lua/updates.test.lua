local hooks, fields, damage, pickups, batch = {}, {}, {}, {}
native("hookPacket",function(id,dir,class)
  assert(dir=="in" and not hooks[class])
  hooks[class]=id
end)
native("unhookPacket",function(id)
  for class,active in pairs(hooks) do
    if active==id then hooks[class]=nil return end
  end
  error("Unknown hook")
end)
native("spyHookField",function(id,field) assert(id==42) return fields[field] end)
native("lastDamageSource",function(id,age)
  assert(online and id==17)
  if age==0 then return nil end
  assert(age==40)
  return {Source="Client",EntityId=17,DirectId=2,CauseId=3,Position={X=1,Y=2,Z=3}}
end)
boot("")
local e,b=Services.EntityService,Services.Blocks
assert(not next(hooks))
local source=e:GetLastDamageSource(Services.Players.LocalPlayer)
assert(source.Position.Magnitude>0 and source.Source=="Client" and not e.GetLastDamageSource(17,0))
assert(not pcall(e.GetLastDamageSource,17,1201) and not pcall(e.GetLastDamageSource,17.1))
local function packet(class,t)
  fields=t
  local hook=assert(hooks["Clientbound"..class.."Packet"])
  assert(send("sync","packet",hook,42,false,class)==nil)
end
local hits=e.OnHurtPacket:Connect(function(ev) damage[#damage+1]=ev end)
e.OnItemPickup:Once(function(ev) pickups[#pickups+1]=ev end)
local blocks=b.OnBlockUpdates:Connect(function(ev) batch=ev end)
-- Script hooks and internal receivers share the packet dispatcher but have separate lifetimes.
local service=Services.HookService
local one=service.HookPacket("UserPacket",noop,"in")
assert(hooks.UserPacket==one.Id)
service:UnhookAll()
assert(not hooks.UserPacket and hooks.ClientboundDamageEventPacket and hooks.ClientboundTakeItemEntityPacket
  and hooks.ClientboundBlockUpdatePacket and hooks.ClientboundSectionBlocksUpdatePacket,
  "UnhookAll removed a service receiver")
assert(#service:GetHooks()==0)
service.UnhookPacket("ClientboundBlockUpdatePacket")
local two=service.HookPacket("AnotherPacket",noop,"in")
assert(#service.GetHooks()==1 and service.GetHooks()[1]==two)
two:Unhook()
service.UnhookAll()
assert(not hooks.AnotherPacket and hooks.ClientboundBlockUpdatePacket)
packet("DamageEvent",{entityId=17,sourceDirectId=0,sourceCauseId=3,sourceType="minecraft:arrow",sourcePosition={X=0,Y=1,Z=2}})
packet("DamageEvent",{entityId=10,sourceDirectId=-1,sourceCauseId=-1,sourceType="minecraft:fall"})
packet("TakeItemEntity",{itemId=2,playerId=3,amount=4})
packet("TakeItemEntity",{itemId=5,playerId=3,amount=1})
packet("BlockUpdate",{pos={X=3,Y=2,Z=1}})
packet("SectionBlocksUpdate",{sectionPos={x=-2,y=-3,z=5},positions={0xabc,0}})
assert(not batch and #damage==0 and #pickups==0)
tick()
assert(#damage==2 and damage[1].Source=="Incoming" and damage[1].DirectId==0 and damage[1].CauseId==3)
assert(damage[1].Position.Z==2 and damage[1].DamageType=="minecraft:arrow" and not damage[2].DirectId and not damage[2].CauseId)
assert(#pickups==1 and pickups[1].ItemEntityId==2 and pickups[1].CollectorId==3 and pickups[1].Count==4)
assert(not hooks.ClientboundTakeItemEntityPacket and #batch.Positions==3 and not batch.Truncated)
local p=batch.Positions[2]
assert(p.X==-22 and p.Y==-36 and p.Z==91 and batch.Positions[1].X==3)
local positions={}
for i=1,512 do positions[i]=i end
positions[513]="<truncated>"
packet("SectionBlocksUpdate",{sectionPos={x=0,y=0,z=0},positions=positions})
tick()
assert(#batch.Positions==512 and batch.Truncated)
batch=nil
packet("BlockUpdate",{pos={X=3,Y=2,Z=1}})
send("leave")
send("join")
tick()
assert(not batch)
hits:Disconnect()
blocks:Disconnect()
assert(not next(hooks) and not send("busy"))
online=false
assert(not e.GetLastDamageSource(17))
e.OnItemPickup:Once(function(ev) error("stale pickup") end)
packet("TakeItemEntity",{itemId=1,playerId=3,amount=2})
online=true
tick()
e.OnItemPickup:DisconnectAll()
assert(not next(hooks) and not send("busy"))
