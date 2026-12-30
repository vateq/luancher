boot([=[
local run = Services.RunService
local function add(msg) order = (order or "") .. msg end
local later
local c = run.Heartbeat:Once(function(dt, tick)
  assert(dt==0.05 and tick==1)
  add("a")
  later:Disconnect()
  once("tick",function(n) assert(n==2) add("c") end)
  waitTicks(1)
  add("b")
end)
later = on("tick", function() error("stale callback") end)
local raw = on("custom",function() add("d") end,1,99,true)
waitTicks(2)
raw:Disconnect()
raw:Disconnect()
]=])
assert(order=="a" and send("busy"))
tick()
send("custom")
tick()
assert(order=="abcd" and not send("busy"))
