-- Match the merged PacketSpy cursor format and Java return arities. No network or game.
local level,menu,generation=1,7,5
local packets,seqs,blocked,modified,recording,sequence={}, {}, false,false,true,71
local clears,takes,clicks,stops=0,0,0,0
native("actionContext",function() return level,menu end)
native("spyStats",function()
  return {Recording=recording,Generation=generation,Cursor={Generation=generation,Cost=#packets,Total=#packets}}
end)
local function packet(class,seq,incoming)
  local id=#packets+1
  packets[id]={Id=id,Class=class,Blocked=blocked,Modified=modified,Direction=incoming and "Incoming" or "Outgoing",
    Reason=blocked and "HookPacket" or nil}
  seqs[id]=seq
end
native("spyPage",function(g,c,t,limit)
  assert(g==generation and t==c and limit<=128)
  local out={}
  for i=c+1,#packets do out[#out+1]=packets[i] end
  return {Packets=out,Reset=false,Missed=0}
end)
native("spyField",function(id,name) assert(name=="sequence") return seqs[id] end)
native("spyList",function(since,untilId,class,dir,limit,blocked,modified)
  assert(dir=="in" and limit<=64 and blocked==false and modified==false)
  local out={}
  for i=since+1,#packets do
    local p=packets[i]
    if p.Class==class and p.Blocked==blocked and p.Modified==modified then out[#out+1]=p end
  end
  return out
end)
player.Attributes={BlockReach=4,EntityReach=3}
player.eyeY=65
native("entityGet",function(id)
  if id==99 then return nil end
  local x=id==1 and 2 or 20
  return {uuid="mob",BoundingBox={Min={X=x,Y=64,Z=2},Max={X=x+1,Y=66,Z=3}}}
end)
native("entityAttack",function(id) assert(id==1) packet("ServerboundAttackPacket") end)
native("entityInteract",function(id) packet("ServerboundInteractPacket") return false,"pass" end)
native("attack",function() return false,"No entity under the crosshair" end)
native("itemInteract",function() return "busy" end)
native("invItem",function(i) if i==1 then return {slot=1,count=2,id="minecraft:stick"} end end)
native("invItems",function() return {} end)
native("invMove",function(a,b,n)
  if n==0 then return 0 end
  if b==9 then error("The mouse is holding an item") end
  packet("ServerboundContainerClickPacket")
  return n or 2
end)
native("blockGet",function(x,y,z) return {x=x,y=y,z=z,id="minecraft:stone"} end)
native("blockInteract",function() packet("ServerboundUseItemOnPacket",sequence) return true,"success" end)
native("blockBreakStep",function() packet("ServerboundPlayerActionPacket",sequence) return false end)
native("blockBreakTicks",function() return 2 end)
native("blockPacketMine",function(x,y,z,kind) if kind=="stop" then stops=stops+1 end packet("ServerboundPlayerActionPacket",0) end)
native("blockStopBreak",function() stops=stops+1 end)
native("tradesOpen",function() return true end)
native("containerInfo",function() return {id=8} end)
native("tradeSelect",function() packet("ServerboundSelectTradePacket") end)
native("tradeTake",function() clicks=clicks+1 return false end)
native("craftClear",function() clears=clears+1 end)
native("craftFill",function() packet("ServerboundContainerClickPacket") return 1 end)
native("craftPlace",function() packet("ServerboundPlaceRecipePacket") return true end)
native("craftInfo",function() return {Result={id="minecraft:wrong_item"}} end)
native("craftTake",function() takes=takes+1 return 1 end)
native("craftRecipes",function(id) return {{Id=1,Result=id,Count=1,Craftable=true}} end)
boot("")
local a,e=Services.ActionService,Services.EntityService
local block=Services.Blocks.GetBlock(1,64,3)
assert(select("#",e.Attack(1))==0 and select(2,e.EntityInteract(1))=="pass")
assert(select("#",Services.InventoryService.MoveItem(1,2))==1 and Services.InventoryService.MoveItem(1,2)==2)
assert(a.Try("Attack",99).Reason=="missing_entity" and a:Try("Attack",2).Reason=="out_of_reach")
assert(a.Try("Attack",{Id=1,UUID="stale"}).Reason=="missing_entity")
assert(a.Try("Attack").Status=="NotSent" and a.Try("Attack").Reason=="no_target")
assert(not pcall(a.Try,"NoSuchAction"))
assert(a.Try("Break",Services.Blocks.GetBlock(10,64,3)).Reason=="out_of_reach")
assert(a.Try("MoveItem",2,3).Reason=="missing_item" and a.Try("MoveItem",1,9).Error:find("mouse"))
assert(a.Try("MoveItem",1,2,1).Results[1]==1 and a.Try("MoveItem",1,2,0).Status=="NotSent")
assert(a.Try("ItemInteract").Reason=="busy" and a.Try("ItemInteract","stick").Reason=="missing_item")
local hit=a.Try("Attack",1)
assert(hit.Results.n==0 and hit.Status=="Sent" and a.GetActionStatus(hit)=="Sent")
local use=a.Try("Interact",1)
assert(use.Status=="Sent" and use.Results.n==2 and use.Results[1]==false and use.Results[2]=="pass")
blocked=true
local dropped=a.Try("Attack",1)
assert(dropped.Status=="NotSent" and dropped.BlockReason=="HookPacket" and dropped.Blocked==1)
blocked=false
recording=false
assert(a.Try("Attack",1).Status=="Unknown")
assert(a.Try("Attack").Status=="NotSent" and a.Try("ItemInteract").Status=="NotSent")
recording=true
local function ack(n) packet("ClientboundBlockChangedAckPacket",n,true) end
modified=true
local changed=a.Try("BlockInteract",block)
modified=false
ack(71)
assert(a.GetActionStatus(changed)=="Sent" and changed.Modified)
ack(71)
local result=a.Try("BlockInteract",block)
ack(70)
modified=true
ack(71)
assert(a:GetActionStatus(result)=="Sent")
modified=false
ack(71)
assert(a.GetActionStatus(result)=="Confirmed" and a.GetActionStatus(hit)=="Sent")
sequence=72
result=a.Try("BlockInteract",block)
generation=generation+1
ack(72)
assert(select(2,a.GetActionStatus(result))=="capture_reset")
local trade,grid,mine,dig,craft
spawn(function() trade=a.Try("Trade",1) end)
spawn(function() grid=a.Try("SlotCraft",{"stick"}) end)
spawn(function() mine=a.Try("PacketMine",block) end)
spawn(function() dig=a.Try("Break",block,0.05) end)
menu=8
tick(2)
assert(trade.Reason=="menu_changed" and trade.Status=="Sent" and trade.Results[1]==0 and clicks==0)
assert(grid.Reason=="menu_changed" and grid.Status=="NotSent" and clears==1)
assert(dig.Reason=="timeout" and not dig.Results[1] and stops==1)
level=2
tick(5)
assert(mine.Reason=="world_changed" and stops==1 and not mine.Results[1])
spawn(function() craft=a.Try("FastCraft","stick") end)
tick(21)
assert(craft.Reason=="timeout" and craft.Status=="Sent" and takes==0 and clears==2,craft.Error or craft.Reason)
spawn(function() trade=a.Try("Trade",1) end)
tick(3)
assert(trade.Reason=="result_not_ready" and trade.Status=="Sent")
online=false
assert(a.Try("Attack",1).Reason=="no_world" and not send("busy"))
