local x, frozen, reads, spawns = 1, false, 0, 0
native("attributeIndex",function(offset,limit)
  assert(online and limit==32)
  if offset==0 then return {},32 end
  assert(offset==32)
  return {{Id=7,UUID="a",Attributes={["minecraft:max_health"]={Base=20,Value=24}}}},nil,"scan_limit"
end)
native("effectIndex",function(offset,limit)
  assert(online and offset==0 and limit==3)
  return {{Id=7,UUID="a",Effects={{id="minecraft:speed",level=2,ticks=40,seconds=2,color=255}}},
          {Id=8,UUID="b",Effects={}}},3
end)
native("respawnPoint",function()
  assert(online)
  spawns=spawns+1
  return {X=x,Y=64,Z=-5,Yaw=90,Pitch=0,Dimension="minecraft:overworld"}
end)
native("tickState",function()
  assert(online)
  reads=reads+1
  return {Frozen=frozen,TickRate=20,RunsNormally=not frozen,StepsRemaining=0}
end)
boot("")
local e,w=Services.EntityService,Services.WorldService
local rows,nextOffset=e:GetAttributeIndex()
assert(#rows==0 and nextOffset==32)
local data,last,reason=e.GetAttributeIndex(nextOffset)
assert(data[1].Attributes["minecraft:max_health"].Value==24 and not last and reason=="scan_limit")
local effects,cursor=e:GetEffectIndex(0,3)
local effect=effects[1].Effects[1]
assert(effect.Level==2 and effect.Amplifier==1 and effect.Duration==2 and effect.Color.B==1 and #effects[2].Effects==0 and cursor==3)
assert(not pcall(e.GetEffectIndex,0,33) and not pcall(e.GetAttributeIndex,-1))
assert(w:GetRespawnPoint().Position.Z==-5 and not w:GetTickState().Frozen)
tick(12)
assert(reads==1 and spawns==1)
local changed,stepped=0,0
w.OnRespawnPointChanged:Once(function(a,b)
  assert(a.Position.X==1 and b.Position.X==2 and b.Position.Magnitude>0)
  changed=changed+1
end)
w.OnTickStateChanged:Once(function(a,b)
  assert(not a.Frozen and b.Frozen and not b.RunsNormally)
  stepped=stepped+1
end)
x,frozen=2,true
tick(12)
assert(changed==1 and stepped==1)
local a,b=reads,spawns
tick(12)
assert(reads==a and spawns==b)
online=false
assert(not e.GetEffectIndex() and not e.GetAttributeIndex() and not w.GetRespawnPoint() and not w.GetTickState())
