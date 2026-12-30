-- Roll back listeners if the third subscription fails, then count exactly once after retry.
local active, starts, fail = {}, 0, true
N.eventListen=function(kind,on)
  if on then
    starts=starts+1
    if fail and starts==3 then fail=false return false,"registration failed" end
    assert(not active[kind])
    active[kind]=true
  else active[kind]=nil end
  return true
end
native("storageSet",noop)
native("invItems",function() return {} end)
boot("")
local stats=require("stats")
local ok,why=pcall(stats.Start)
assert(not ok and tostring(why):find("registration failed"))
assert(not next(active) and not send("busy"),"partial stats listeners")
stats.Start()
stats.Start()
Services.EventService.OnJump:Fire()
assert(active.jump and stats.Get().Jumps==1)
