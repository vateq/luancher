local calls = 0
native("modifierIndex",function(offset,limit)
  calls=calls+1
  assert(online and limit==32)
  if offset==0 then return {},32 end
  assert(offset==32)
  return {{Id=7,Type="minecraft:cow",UUID="cow",Modifiers={
    {Id="test:ring",Attribute="minecraft:max_health",Amount=2,Operation="ADD_VALUE"}
  },Truncated=true}},nil,"scan_limit"
end)
native("chunkSections",function(x,z)
  calls=calls+1
  assert(online and x==-2)
  if z==7 then return nil,"unloaded" end
  return {{SectionY=-3,MinY=-48,MaxY=-33,OnlyAir=false,HasFluid=true,
    RandomBlockTicks=false,RandomFluidTicks=true,Biomes={"minecraft:ocean"}}}
end)
native("entityCollisions",function(x,y,z,a,b,c,id)
  calls=calls+1
  assert(online and x==-3 and y==0 and z==0 and a==1 and b==2 and c==1)
  if id==99 then return nil,"unavailable" end
  if id==0 then return nil,"collision_limit" end
  if id==7 then return {} end
  assert(id==nil)
  return {{Id=7,UUID="boat",Type="minecraft:oak_boat",MinX=-1,MinY=1,MinZ=0,MaxX=1,MaxY=3,MaxZ=2}}
end)
boot("")
local w,e=Services.WorldService,Services.EntityService
local lo,hi=Vector3.new(-3,0,0),Vector3.new(1,2,1)
assert(not pcall(w.GetChunkSections,1.5,2) and not pcall(w.GetChunkSections,-2))
assert(not pcall(w.GetChunkSections,1875000,0) and not pcall(w.GetChunkSections,0/0,0))
assert(not pcall(w.GetEntityCollisions,hi,lo) and not pcall(w.GetEntityCollisions,lo,hi,"self"))
assert(not pcall(w.GetEntityCollisions,lo,Vector3.new(6,1,1)))
assert(not pcall(e.GetAttributeModifierIndex,-1,1) and not pcall(e.GetAttributeModifierIndex,0,33))
assert(calls==0)
local page,nextOffset=e:GetAttributeModifierIndex()
assert(#page==0 and nextOffset==32)
local rows,last,reason=e.GetAttributeModifierIndex(nextOffset,32)
assert(rows[1].Modifiers[1].Id=="test:ring" and rows[1].Truncated and not last and reason=="scan_limit")
local section=w:GetChunkSections(-2,6)[1]
assert(section.Biomes[1]=="minecraft:ocean" and section.MaxY==-33 and section.HasFluid)
assert(select(2,w.GetChunkSections(-2,7))=="unloaded")
local box=w:GetEntityCollisions(lo,hi)[1]
assert(box.Id==7 and box.Min.X==-1 and box.Max.Z==2 and (box.Max-box.Min).Y==2)
assert(#w.GetEntityCollisions(lo,hi,box)==0)
assert(select(2,w.GetEntityCollisions(lo,hi,99))=="unavailable")
assert(select(2,w.GetEntityCollisions(lo,hi,0))=="collision_limit")
online=false
assert(not e.GetAttributeModifierIndex() and select(2,w.GetChunkSections(-2,6))=="no_world")
assert(select(2,w.GetEntityCollisions(lo,hi))=="no_world" and calls==8 and not send("busy"))
