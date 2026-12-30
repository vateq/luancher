boot("")
local wp=require("waypoints")
local removed,fail=0,true
Services.WaypointService.GetAll=function() return {{Name="home",Position=Vector3.new(0,64,0)}} end
local function marker() return {Remove=function() removed=removed+1 end} end
Services.BillboardService.AddPoint=marker
Services.RenderService.DrawLine=function()
  if fail then error("drawing limit") end
  return marker()
end
local ok,why=pcall(wp.ShowAll)
assert(not ok and tostring(why):find("drawing limit"))
assert(removed==1 and not send("busy"),"failed marker left drawings or listeners")
fail=false
wp.ShowAll()
wp.HideAll()
assert(removed==3 and not send("busy"))
