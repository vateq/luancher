-- A filter from an earlier Start can wake after Stop and a new Start.
native("entities",function()
  return {{entityId=8,uuid="uuid",name="Other",alive=true,type="minecraft:cow",typeName="Animal"}}
end)
native("playerName",function() return player.name end)
boot("")
for _,fail in ipairs({true,false}) do
  local first=true
  local tracker=require("esplib").new({Boxes=false,Tracers=false,Distance=false,Names=false,Health=false,
    Filter=function()
      if first then first=false waitTicks(1) if fail then error("late filter") end end
      return true
    end})
  local success
  spawn(function() success=pcall(tracker.Start,tracker) end)
  tracker:Stop()
  tracker:Start()
  tick(2)
  assert(tracker.running and success==not fail and tracker:Count()==1,"stale refresh stopped the replacement")
  tracker:Stop()
  assert(not send("busy") and tracker:Count()==0,"stale refresh leaked a heartbeat")
end
