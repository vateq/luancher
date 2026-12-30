-- Signal.ALL is enabled for compatibility when LuaScript.start() loads the prelude.
local active={target=true, blocktarget=true, menu=true}
local changes=0
native("signalListen",function(name,on)
  assert((active[name] or false)~=on,name)
  active[name]=on or nil
  changes=changes+1
end)
boot([=[
local signals={target=Services.EntityService.OnTarget,blocktarget=Services.Blocks.OnTarget,menu=Services.GameService.OnMenuChange}
waitTicks(1)
for name,signal in pairs(signals) do
  local a=signal:Connect(function() end)
  local b=on(name,function() end)
  a:Disconnect()
  local c=signal:Once(function() end)
  b:Disconnect()
  c:Disconnect()
  assert(not signal:Wait(0))
  signal:Connect(function() end)
  signal:DisconnectAll()
end
]=])
assert(not next(active) and changes==3)
tick()
assert(not next(active) and changes==21 and not send("busy"))
