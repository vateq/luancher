-- Leave during the two-tick pickup delay. An immediate join must not restore a slot from the old player.
local code=read("launcher-app/resources/scripts/auto_waterskill.lua")
native("selectedSlot",function() if online then return 3 end end)
native("setSelectedSlot",function(slot) assert(online and slot==3,"no player") slots=slots+1 end)
native("invItem",function() return nil end)
boot([[
local ps,cam,items=Services.PlayerService,Services.CameraService,Services.ItemService
falling=true
slots,uses=0,0
ps.IsOnGround=function() return not falling end
ps.IsInAir=function() return true end
ps.IsInWater=function() return false end
ps.GetVelocity=function() return Vector3.new(0,-1,0) end
ps.GetFallDistance=function() return 5 end
Services.Blocks.GetBlock=function() return {Id="minecraft:stone",Air=false} end
items.HasItem=function() return true end
items.SelectItem=function() return {} end
items.Interact=function() uses=uses+1 falling=false end
cam.GetRotation=function() return 0,0 end
cam.SetRotation=function() end
]]..code)
assert(uses==1)
online=false
send("leave")
tick(3)
online=true
send("join")
falling=true
tick()
assert(uses==2 and slots==0)
send("leave")
send("join")
tick(4)
assert(slots==0,"slot leaked to another world")
falling=true
tick(5)
assert(uses==3 and slots==1)
