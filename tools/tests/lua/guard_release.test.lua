-- Only the test host can look at debug hooks. Sleeping and pooled workers must remain guarded.
local gethook=debug.gethook
boot([[
workers={}
for i=1,32 do
  spawn(function()
    assert(pcall(function() workers[i]=coroutine.running() waitTicks(1) end))
  end)
end
failed=coroutine.create(function() error("expected failure") end)
assert(not coroutine.resume(failed))
wrapped=coroutine.create(function() coroutine.yield() end)
assert(coroutine.resume(wrapped))
spawn(function() sleeper=coroutine.running() waitTicks(1) end)
]])
assert(not gethook(failed) and gethook(wrapped) and gethook(sleeper))
for _,co in ipairs(workers) do assert(gethook(co)) end
tick()
assert(coroutine.resume(wrapped) and not gethook(wrapped) and not gethook(sleeper))
local pooled=0
for _,co in ipairs(workers) do
  if coroutine.status(co)=="dead" then
    assert(not gethook(co))
  else
    assert(gethook(co))
    pooled=pooled+1
  end
end
assert(pooled==16 and not send("busy"))
