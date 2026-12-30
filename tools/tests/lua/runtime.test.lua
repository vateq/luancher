-- Ensure the scheduler, listener lists and timers also behave under a yield or a nested callback.
local now, watched = 0, 0
os.clock = function() return now end
native("watchAllKeys", function(on) watched = watched + (on and 1 or -1) end)
boot([=[
local signal, calls = Signal.new(), 0
for i = 1, 25 do signal.Connect(function() end):Disconnect() end
assert(#signal.list == 0)
local later
signal.Once(function()
  calls = calls + 1
  later:Disconnect()
  signal:Fire()
  signal:Once(function() calls = calls + 10 end)
end)
later = signal:Connect(function() error("removed listener ran") end)
signal:Fire()
assert(calls == 1)
signal.Fire()
assert(calls == 11)
spawn(function()
  local args = table.pack(signal:Wait(1))
  assert(args.n == 3 and args[1] == false and args[2] == 7)
  first = true
end)
signal:Fire(false, 7, nil)
signal:Fire("ignored")
spawn(function() assert(select("#", signal.Wait(0.1)) == 0) timed = true end)
spawn(function() assert(Services.BindService.WaitForKey(0.25) == Enum.KeyCode.G) key = true end)
Services.UserInputService.InputBegan:Once(function(input) assert(input.KeyCode == Enum.KeyCode.G) end)
once("args", function(...) assert(select("#", ...) == 6) full = true end)
Services.RunService:Delay(0.05, function(...) assert(select("#", ...) == 3) delayed = true end, nil, 1, nil)
local timers = require("timers")
fires = 0
timers.After(0, function() fires = fires + 1 waitTicks(4) after = true end)
local debounce = timers.Debounce(0, function(...) assert(select("#", ...) == 3 and (...) == 2) debounced = true end)
debounce(1)
debounce(2, nil, nil)
assert(not timers.Repeat(0, 0, function() error("zero repeat") end):IsActive())
local r = table.pack(pcall(function(...) waitTicks(2) return ... end, 1, nil, nil))
assert(r.n == 4 and r[1] and r[2] == 1)
local ok, err = xpcall(function() waitTicks(1) error("test") end, function() waitTicks(1) return false end)
assert(ok == false and err == false)
assert(not xpcall(function() error("test") end, function() error("handler") end))
assert(select("#", coroutine.wrap(function(...) return ... end)(nil, nil)) == 2)
finished = true
]=])
assert(send("busy") and watched == 1)
send("key", "g", true)
send("args", 1, 2, 3, 4, 5, nil)
for i = 1, 12 do now = i / 20 tick() end
assert(first and timed and full and delayed and key and finished and after and debounced and fires == 1)
assert(watched == 0 and not send("busy"))
