local speed, playing, stops = nil, false, 0
native("modelAnimations", function(id)
  if assets[id] == "hat.obj" then return {} end
  assert(assets[id] == "bird.glb")
  return { {Name="flap", Duration=2.5} }
end)
N.modelPlay = function(id, clip, loop, value)
  if assets[id] ~= "bird.glb" or clip ~= "flap" then return false, "Unknown model animation" end
  assert(loop == false and value == 0.5)
  playing, speed = true, value
  return true
end
native("modelSpeed", function(id, value)
  assert(playing and assets[id] == "bird.glb" and (value == 0 or value == 1))
  speed = value
end)
native("modelStop", function(id)
  assert(assets[id] == "bird.glb")
  playing, stops = false, stops + 1
end)
-- Assets can be inspected and animated in the menu. Attaching requires a living target in a world.
online=false
boot([=[
local m = Services.ModelService.Load("bird.glb")
assert(not pcall(m.AttachTo,Services.Players.LocalPlayer,Enum.BodyPart.Head))
-- Older builds can play animations without the new progress or frame callbacks.
assert(not pcall(m.GetAnimationProgress) and not pcall(m.GetAnimationEndedSignal))
for _, signal in ipairs({Services.RunService.OnFrame, Services.RunService.ResourcesReloaded}) do
  assert(not pcall(signal.Connect,print) and not signal:HasConnections())
end
local clips = m:GetAnimations()
assert(#clips == 1 and clips[1].Name == "flap" and clips[1].Duration == 2.5)
assert(not pcall(m.PlayAnimation, "missing"))
assert(not pcall(m.PlayAnimation, "flap", "false"))
assert(not pcall(m.PlayAnimation, "flap", false, -1))
m:PlayAnimation(clips[1].Name, false, 0.5)
waitTicks(1)
m.SetAnimationSpeed(0)
waitTicks(1)
assert(not pcall(m.SetAnimationSpeed, 17) and not pcall(m.SetAnimationSpeed, 0/0))
m:SetAnimationSpeed(1)
m.StopAnimation()
m:Unload()
assert(not pcall(m.GetAnimations) and not pcall(m.PlayAnimation, "flap", false, 0.5))
assert(not pcall(m.StopAnimation) and not pcall(m.SetAnimationSpeed, 1))
local still = Services.ModelService.Load("hat.obj")
assert(#still.GetAnimations() == 0 and not pcall(still.PlayAnimation, "flap"))
still.Unload()
]=])
assert(playing and speed == 0.5)
tick()
assert(playing and speed == 0)
tick()
assert(not playing and stops == 1 and speed == 1 and not next(assets) and not send("busy"))
