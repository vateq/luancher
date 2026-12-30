local calls, removes, wp, info = 0, 0, 0, 0
native("hudText", function(id,value)
  assert(id=="hudstats_fps" and value=="FPS "..world.fps)
  calls=calls+1
end)
native("hudRemove", function(id) if id=="hudstats_fps" then removes=removes+1 end end)
native("playerInfo", function() info=info+1 return table.clone(player) end)
native("storageGet", function(key) if key:find("waypoints:") then wp=wp+1 end end)
native("serverInfo", function() return {address="server"} end)
native("invItems", function() return {} end)
native("playerName", function() return player.name end)
local uuid="first"
native("entities", function() return {{entityId=8,uuid=uuid,name="Other",alive=true,type="minecraft:cow",typeName="Animal"}} end)
boot([=[
local Hud = require("hudstats")
Hud.Show({"fps"}, {Every=1})
testEsp = require("esplib").new({Boxes=false,Tracers=false,Names=false,Health=false,Distance=false})
testEsp:Refresh()
assert(testEsp.items[8].entity.UUID=="first")
]=])
uuid="second"
testEsp:Refresh()
assert(testEsp.items[8].entity.UUID==uuid)
tick(5)
assert(calls==1 and info==0)
world.fps=120
tick()
online=false
tick(2)
assert(removes==1 and calls==2)
online=true
tick()
assert(calls==3)
local hud=require("hudstats")
hud.Hide()
assert(removes==2 and not send("busy"))
assert(hud.GetCPS()==0 and send("busy"))
Services.EventService.OnClick:Fire(nil,{Button="Left"})
assert(hud.GetCPS()==1)
hud.Hide()
assert(not send("busy"))
local WP=require("waypoints")
WP.ShowAll()
tick(2)
world.dimension="minecraft:the_end"
tick(2)
assert(wp==2,wp)
WP.HideAll()
world.dimension="minecraft:overworld"
tick(2)
assert(wp==2)
local timer=require("speedrun")
timer.Start()
timer.Stop()
player.x=22
tick(2)
assert(timer.GetTime()==0)
local stats=require("stats")
stats.Start()
for i=1,3 do
  Services.EventService.OnAttack:Fire({
    Id=i,UUID="original",Health=0,DistanceTo=function() return 1 end,
    Refresh=function(self)
      if self.Id==2 then self.UUID="replacement" end
      return self.Id~=1
    end
  })
end
tick(6)
assert(stats.Get().Hits==3 and stats.Get().Kills==1)
