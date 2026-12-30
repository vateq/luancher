-- Measure a full dispatcher tick and busy check. The host owns ten independent Lua states.
local callback = VARIANT == "heartbeat" and "Services.RunService.Heartbeat:Connect(function() n = n + 1 end)"
  or "Services.RunService.WorldJoined:Connect(function() end)"
boot("n = 0\n" .. callback)
local steps = 1
function bench()
  dispatch("tick")
  steps = steps + 1
  assert(dispatch("busy"))
  if VARIANT == "heartbeat" then assert(n == steps) end
  checkErrors()
end
