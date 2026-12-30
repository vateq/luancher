local reads, checks, value = 0, 0, 0
native("inGame",function() checks=checks+1 return online end)
native("itemCooldown",function(slot)
  assert(online and (slot==1 or slot==2))
  reads=reads+1
  return value
end)
boot("")
local items=Services.ItemService
local a,b,c=items.GetCooldownChangedSignal(1),items:GetCooldownChangedSignal({Slot=1}),items.GetCooldownChangedSignal(2)
assert(a~=b and reads==0)
local seen={}
local function record(old,new)
  assert(old~=new)
  seen[#seen+1]={old,new}
end
a:Once(function(old,new)
  record(old,new)
  b:DisconnectAll()
  b:Connect(record)
end)
b:Connect(function() error("stale callback") end)
c:Connect(record)
checks,reads=0,0
value=0.25
tick()
assert(#seen==2 and reads==3 and checks==2) -- two slots and the new baseline for b
assert(seen[1][1]==0 and seen[1][2]==0.25)
a:Connect(record)
checks,reads=0,0
value=0.5
tick()
assert(#seen==5 and reads==2 and checks==1)
a:DisconnectAll()
c:DisconnectAll()
tick()
assert(reads==3 and #seen==5)
online=false
send("leave")
tick(3)
assert(reads==3)
online=true
value=0
send("join")
tick()
assert(#seen==5 and reads==4)
value=1
tick()
assert(#seen==6 and seen[6][1]==0 and seen[6][2]==1)
b:DisconnectAll()
tick(3)
assert(reads==5 and not send("busy"))
