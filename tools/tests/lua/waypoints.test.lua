local saved, id, address = {}, "world-a", ""
local messages={}
native("chatCommand",noop)
native("chatShow",function(message) messages[#messages+1]=message end)
native("serverInfo",function() return {address=address,singleplayer=address==""} end)
native("worldSaveId",function() return id end)
native("storageSet",function(key,value) saved[key]=value end)
native("storageGet",function(key) return saved[key] end)
boot([=[
local wp=Services.WaypointService
Services.StorageService.Set("waypoints:single:minecraft:overworld", {old={1,2,3}})
require("waypoints").RegisterCommands()
wp.Add("base",10,70,-3)
waitTicks(1)
assert(wp.Get("base")==nil,"same-dimension saves shared a waypoint")
assert(#wp:GetAll()==0 and wp.Get("old")==nil)
local old=wp:GetLegacy()
assert(#old==1 and old[1].Name=="old" and old[1].Position.Z==3)
wp.Add("base",20,64,5)
waitTicks(1)
assert(wp.Get("base")==nil and #wp.GetLegacy()==0)
wp.Add("base",30,90,3)
waitTicks(1)
assert(wp.Get("base").X==10 and wp.Get("old")==nil)
wp.Remove("base")
waitTicks(1)
assert(wp.Get("base").X==20 and wp.Get("old").X==1)
wp.Remove("old")
assert(wp.GetLegacy()[1].Name=="old")
waitTicks(1)
assert(#wp.GetLegacy()==0)
wp.Add("base",100,64,0)
waitTicks(1)
assert(#wp.GetLegacy()==0)
Services.ChatService.ClearCommands()
finished=true
]=])
id="world-b"
tick()
send("chatcmd","wp","legacy")
assert(messages[#messages]:find("old  1 2 3"))
send("chatcmd","wp","import old")
assert(messages[#messages]:find("Copied old"))
send("chatcmd","wp","import old")
assert(messages[#messages]:find("already has a point"))
world.dimension="minecraft:the_nether"
tick()
world.dimension,id="minecraft:overworld","world-a"
tick()
id="world-b"
tick()
address="test.example"
tick()
assert(saved["waypoints:test.example:minecraft:overworld"])
online=false
send("leave")
tick()
assert(finished and not send("busy"))
