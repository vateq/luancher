local failures = 0
native("log",function(level,text)
  assert(level=="ERROR" and text:find("bad toggle"))
  failures=failures+1
end)
boot("")
local seen={}
local bind=require("quickkeys").Toggle("g",function(on)
  seen[#seen+1]=on
  if #seen==1 then waitTicks(1) error("bad toggle") end
end)
bind:Trigger()
tick(2)
assert(failures==1 and not bind.Active,"failed toggle stayed active")
bind:Trigger()
assert(bind.Active and seen[2])
bind:Delete()
assert(not bind.Active and seen[3]==false and not send("busy"))
