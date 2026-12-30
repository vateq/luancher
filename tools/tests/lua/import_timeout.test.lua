-- ModelImports.expire removes unpolled jobs. A stalled worker must stop receiving polls.
local last, n=0,0
native("modelLoadAsync",function() return 95 end)
native("modelLoadPoll",function(id)
  assert(id==95)
  n,last=n+1,ticks()
  return nil
end)
boot([[
local ok,msg=pcall(Services.ModelService.LoadAsync,"slow.glb")
assert(not ok and msg:find("import timed out",1,true))
ended=true
]])
online=false
send("leave")
tick(1200)
assert(ended and not send("busy") and n==1201)
tick(1200)
assert(ticks()-last>=1200 and n==1201 and not send("busy"))
