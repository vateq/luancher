-- Match Events.java: one entry per execution and kind, including the wildcard.
local active, starts, stops = {}, 0, 0
local fail = true
N.eventListen = function(kind, enabled)
  assert(type(enabled)=="boolean" and not active[kind] == enabled, "unbalanced: "..kind)
  if fail then fail=false return false,"registration failed" end
  if enabled then
    active[kind]=true
    starts=starts+1
  else
    active[kind]=nil
    stops=stops+1
  end
  return true
end
native("readModule",noop)
boot([=[
local E=Services.EventService
local ok,why=pcall(require,"missing")
assert(not ok and why:find("scripts/, scripts/libraries/, scripts/lib/, scripts/imports/ and scripts/addons/",1,true))
assert(not pcall(E.OnJump.Connect, print) and not E.OnJump:HasConnections())
local total=0
for _,event in ipairs(E.GetEventTypes()) do
  local signal=assert(E["On"..event.Name],event.Name)
  local a=signal:Connect(function() end)
  local b=E:Connect(event,function() end)
  a:Disconnect()
  a:Disconnect()
  assert(b.Connected)
  signal:DisconnectAll()
  total=total+1
end
kinds=total
local c=E.Connect("custom",function(value) assert(value==42) end)
E.FireEvent(E.CreateEvent("custom",42))
c:Disconnect()
local again=E.Connect("custom",function(value) custom=value end)
E.FireEvent(E.CreateEvent("custom",43))
again:Disconnect()
hits=0
E.OnAnyEvent:Once(function(_,event) any=event.Name end)
local regular=E:Connect("Jump",function() hits=hits+1 end)
E.OnJump:Once(function() hits=hits+1 end)
waitTicks(1)
regular:Disconnect()
assert(not E.OnJump:Wait(0))
E.OnJump:Once(function()
  waitTicks(1)
  ran=true
end)
E.OnAnyEvent:Once(function() all=true end)
]=])
assert(kinds==26 and custom==43 and starts==kinds+2 and stops==kinds)
assert(active.jump and active["*"])
send("sync","event","jump",7,true,false,{})
assert(hits==2 and any=="Jump" and active.jump and not active["*"])
tick()
assert(active.jump and active["*"])
send("sync","event","jump",8,true,false,{})
assert(not next(active) and all and not ran and starts==stops and send("busy"))
tick()
assert(ran and not send("busy"))
online=false
send("sync","event","place",9,true,false,{x=1,y=2,z=3,ax=0,ay=2,az=3})
send("sync","event","swap_hands",10,true,false,{})
send("sync","event","drop",11,true,false,{slot=1})
assert(not send("busy"))
