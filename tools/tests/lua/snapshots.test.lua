local speed, polls=20,0
native("tickRate",function() assert(online) polls=polls+1 return speed end)
native("activeCooldowns",function(offset,limit)
  assert(online and offset==0 and limit==256)
  return {{CooldownGroup="shield",RemainingTicks=10,DurationTicks=20,Fraction=0.5}}
end)
native("equipmentIndex",function(offset,limit)
  assert(online and limit==128)
  if offset==0 then return {},128 end
  assert(offset==128)
  return {{Id=7,Type="minecraft:pig",UUID="abc",Equipment={saddle={Id="minecraft:saddle"}}}}
end)
native("areaHeights",function(x,z,w,d)
  assert(online and x==-2 and z==3 and w==2 and d==1)
  return {{X=x,Z=z,Loaded=true,SurfaceY=71},{X=x+1,Z=z,Loaded=false}}
end)
native("recipeGrid",function(id)
  if id==2 then return nil,"not_crafting" end
  if id==3 then return nil,"unknown_recipe" end
  assert(online and id==0)
  return {Id=0,Shaped=true,Width=2,Height=1,Slots={{Slot=1,Empty=true,Choices={}},
    {Slot=2,Row=1,Column=2,Choices={"minecraft:oak_planks"}}}}
end)
online=false
boot([=[
local w,i,e,b=Services.WorldService,Services.ItemService,Services.EntityService,Services.CraftingService
assert(not w.GetHeights(0,0,1,1) and not w.GetTickRate() and not i:GetActiveCooldowns())
assert(not e.GetEquipmentIndex() and not b.GetRecipeGrid(0))
assert(not pcall(w.GetHeights,0,0,32,33) and not pcall(w.GetHeights,0,0,0,2))
assert(not pcall(w.GetHeights,29999999,0,2,1) and not pcall(w.GetHeights,0/0,0,1,1))
assert(not pcall(i.GetActiveCooldowns,0,257) and not pcall(e.GetEquipmentIndex,0,129))
assert(not pcall(b.GetRecipeGrid,-1))
waitTicks(1)
local area=w:GetHeights(-1.3,3.8,2,1)
assert(area[1].SurfaceY==71 and area[2].Loaded==false and area[2].SurfaceY==nil)
local page,cursor=e:GetEquipmentIndex()
assert(#page==0 and cursor==128)
local row=e.GetEquipmentIndex(cursor)[1]
assert(row.Id==7 and row.UUID=="abc" and row.Equipment.saddle.Id=="minecraft:saddle")
assert(i:GetActiveCooldowns()[1].RemainingTicks==10)
local grid=b:GetRecipeGrid(0)
assert(grid.Slots[1].Empty and grid.Slots[2].Choices[1]=="minecraft:oak_planks")
assert(select(2,b.GetRecipeGrid(2))=="not_crafting" and select(2,b.GetRecipeGrid(3))=="unknown_recipe")
assert(w:GetTickRate()==20)
w.OnTickRateChanged:Once(function(old,now) assert(old==20 and now==15) updated=true end)
]=])
online=true
send("join")
tick()
assert(polls==2 and not updated)
speed=15
tick(10)
assert(updated and not send("busy"))
local before=polls
tick(25)
assert(before==polls)
