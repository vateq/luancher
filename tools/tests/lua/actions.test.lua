local level, menu, packets, creative, sameTarget = 1, 2, {}, true, true
native("actionContext",function() assert(online) return level,menu end)
native("containerInfo",function() return {id=7,slots=46} end)
native("stationInfo",noop)
native("stationExtra",function() return {Type="Crafter",MenuId=7,Disabled={true,false}} end)
native("bundleInfo",function(slot)
  if slot==1 then return nil,"not_bundle" end
  assert(slot==46)
  return {Slot=slot,PlayerSlot=true,PlayerSlotIndex=41,MenuId=7,StateId=45,Selected=0,ComponentHash=100,
          Items={{Id="minecraft:stick"}},SelectableCount=1}
end)
native("recipeBookState",function() return {Settings={CRAFTING={Open=false,Filtering=true}}} end)
native("blockTarget",function() return {x=-5,y=63,z=4,id="minecraft:stone"} end)
native("entityTarget",function() return {entityId=82,uuid="uuid-a",type="minecraft:pig"} end)
native("entityDetails",function(id) assert(id==82) return {UUID="uuid-a"} end)
local expected={
  crafterSlot={7,1,true,true},
  selectBundle={7,45,46,1,100,0},
  recipeSettings={"CRAFTING",true,false,false,true},
  pickBlock={-5,63,4,"minecraft:stone",true},
  pickEntity={82,"uuid-a",false},
}
for operation,arguments in pairs(expected) do
  native(operation,function(worldId,menuId,...)
    assert(online)
    if worldId~=level then return false,"world_changed" end
    if menuId~=menu then return false,"menu_changed" end
    if operation=="pickBlock" or operation=="pickEntity" then
      if not creative then return false,"not_creative" end
      if not sameTarget then return false,"target_changed" end
    end
    assert(select("#",...)==#arguments,operation)
    for i,value in ipairs(arguments) do assert(select(i,...)==value,operation.." argument "..i) end
    packets[#packets+1]=operation
    return true
  end)
end
boot([=[
local inv,book,blocks,entities=Services.InventoryService, Services.CraftingService, Services.Blocks, Services.EntityService
local station,bundle=inv:GetStation(),inv.GetBundle(46)
local state=book:GetRecipeBookState()
local block,entity=blocks:GetTargetBlock(),entities:GetTarget()
local details=entities:GetDetails(entity)
assert(details.Id==82 and details.UUID==entity.UUID)
assert(bundle.Items[1].Id=="minecraft:stick" and bundle.PlayerSlotIndex==41 and bundle.PlayerSlot)
assert(select(2,inv.GetBundle(1))=="not_bundle" and not pcall(inv.GetBundle,0))
assert(not pcall(inv.SetCrafterSlot,station,0,true) and not pcall(inv.SetCrafterSlot,station,1,"true"))
assert(not pcall(inv.SelectBundleItem,bundle,2) and not pcall(inv.SelectBundleItem,bundle,0.5))
assert(not pcall(book.SetRecipeBookSettings,state,"wrong",true,false))
assert(not pcall(book.SetRecipeBookSettings,state,"crafting",1,false))
assert(not pcall(blocks.PickBlock,block,"yes") and not pcall(entities.PickEntity,entity,1))
assert(not pcall(blocks.PickBlock,{}) and not pcall(entities.PickEntity,{}))
local actions={
  function() return inv:SetCrafterSlot(station,1,true) end,
  function() return inv:SelectBundleItem(bundle,1) end,
  function() return book.SetRecipeBookSettings(state,"crafting",true,false) end,
  function() return blocks:PickBlock(block,true) end,
  function() return entities.PickEntity(entity) end,
}
local function expect(reason,from)
  for i=from or 1,#actions do
    local ok,why=actions[i]()
    if reason then assert(ok==false and why==reason,tostring(why)) else assert(ok==true) end
  end
end
expect()
waitTicks(1)
expect("not_creative",4)
waitTicks(1)
expect("target_changed",4)
waitTicks(1)
expect("menu_changed")
waitTicks(1)
expect("world_changed")
waitTicks(1)
expect("no_world")
assert(inv.GetBundle(46)==nil)
waitTicks(1)
expect("world_changed")
done=true
]=])
creative=false
tick()
creative,sameTarget=true,false
tick()
sameTarget,menu=true,3
tick()
level=2
tick()
online=false
send("leave")
tick()
online,menu,level=true,2,1
send("join")
tick()
assert(done and #packets==5 and not send("busy"))
