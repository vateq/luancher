local uuid = "00000000-0000-0000-0000-000000000123"
player.uuid = uuid
local entity = {UUID=uuid, Id=17, Pose="standing",Equipment={},Passengers={},Effects={}}
local size, cooldown, reads = 50, 0, 0
native("entityState", function(id)
  assert(id==uuid)
  reads = reads + 1
  return table.deepclone(entity)
end)
native("entityDetails", function(id) assert(id==17) return {Variants={coat="orange"}} end)
native("worldBounds", function() return { Border = { Size=size } } end)
native("itemCooldown", function(slot) assert(slot==41) return cooldown end)
boot([=[
local w, e, i = Services.WorldService, Services.EntityService, Services.ItemService
local state = e:GetState(Services.Players.LocalPlayer)
assert(state.Pose=="standing" and e.GetVariants(17).coat=="orange")
assert(not pcall(e.GetStateChangedSignal,"bad") and not pcall(e.GetStateChangedSignal,state.UUID,0))
changes, borders, uses = {},0,0
local signal=e:GetStateChangedSignal(state,1)
local a=signal:Connect(function(before,after)
  changes[#changes+1]={before,after}
  if after then after.Equipment.head=nil end
end)
local b=w.OnBorderChanged:Once(function(before,after)
  assert(before.Size==50 and after.Size==48)
  borders=borders+1
end)
local c=i:GetCooldownChangedSignal(41):Connect(function(before,after)
  assert(before~=after)
  uses=uses+1
end)
waitTicks(8)
signal:DisconnectAll()
c:Disconnect()
]=])
entity.Equipment.head={Id="hat",Count=1,Damage=5}
size, cooldown=48,0.5
tick(2)
entity.Equipment.head.Damage=6
entity.Effects.speed=2
entity.Passengers[1]="passenger"
cooldown=0
tick()
entity.Vehicle,entity.Pose="mount","riding"
tick()
entity=nil
tick(2)
assert(#changes==4 and changes[2][1].Equipment.head.Damage==5 and not changes[4][2])
entity={UUID=uuid,Id=88,Equipment={}}
tick(2)
local n=reads
tick(5)
assert(changes[5][1]==nil and #changes==5 and uses==2 and borders==1 and not send("busy") and reads==n)
