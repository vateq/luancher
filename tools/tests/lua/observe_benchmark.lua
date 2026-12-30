-- One script VM. Count every mocked world check and snapshot read separately from callback delivery.
local variant, count = VARIANT:match("^(%a+)(%d+)$")
count=tonumber(count)
local frames,worldChecks,reads,events,changing=0,0,0,0,variant=="active"
native("inGame",function() worldChecks=worldChecks+1 return online end)
native("menuState",function() reads=reads+1 return {MenuId=1,StateId=0,Carried={Count=1}} end)
native("useState",function() reads=reads+1 return {RemainingTicks=0} end)
native("tickState",function() reads=reads+1 return {TickRate=20,Frozen=false,RunsNormally=true,StepsRemaining=0} end)
native("containerInfo",function() reads=reads+1 return {id=4,type="chest",title="Chest",slots=90,isPlayerInventory=false} end)
native("itemCooldown",function(slot)
  reads=reads+1
  return changing and frames%2 or 0
end)
boot("")
local items,inv=Services.ItemService,Services.InventoryService
local shared={items.OnUseStateChanged,inv.OnMenuStateChanged,Services.WorldService.OnTickStateChanged,inv.OnContainerChanged}
local function changed() events=events+1 end
for i=1,count do
  local signal
  if variant=="shared" then signal=shared[1+(i-1)%4]
  else signal=items.GetCooldownChangedSignal(variant=="slots" and (i-1)%41+1 or 1) end
  signal:Connect(changed)
end
worldChecks,reads=0,0
function bench()
  frames=frames+1
  dispatch("tick")
  assert(dispatch("busy"))
  checkErrors()
end
function counts()
  assert(events==(changing and frames*count or 0))
  return string.format("%.1f reads + %.1f inGame",reads/frames,worldChecks/frames)
end
