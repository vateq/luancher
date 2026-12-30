native("entityIndex",function(start,limit)
  assert(limit==1)
  if start==0 then return {{Id=7}},1 end
  assert(start==1)
  return {{Id=9}}
end)
boot(read("lua-mod/build/tmp/lua-offline/paging.mpy.lua"),"paging.mpy")
assert(not send("busy"))
local py=__pyruntime()
local first,second=py.unpack({"first","second"})
assert(first=="first" and second=="second")
online=false
local page,offset=py.unpack(Services.EntityService.GetEntityIndex())
assert(page==nil and offset==nil)
