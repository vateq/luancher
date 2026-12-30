-- Run the real scheduler and Signals with in-memory movement, camera and slot services.
local act, player, entities, cam, items, input = Services.ActionService, Services.PlayerService,
  Services.EntityService, Services.CameraService, Services.ItemService, Services.UserInputService
local game, forward, jump, sprint = true, false, false, false
local path, target, reads, slots, found = {}, nil, 0, {}, {}
local here = Vector3.new(0.5, 64, 0.5)
player.InGame = function() return game end
player.GetPosition = function() assert(game) return here end
player.IsInWater = function() return false end
act.StartMoving = function() forward = true end
act.StartJump = function() jump = true end
act.StopMoving = function() forward = false end
act.StopJump = function() jump = false end
act.Sprint = function(x) sprint = x end
act.Pathfind = function() assert(game, "path outside world") return path, false end
cam.GetRotation = function() reads = reads + 1; assert(game, "camera outside world") return 0, 0 end
cam.IsMoving = function() return false end
cam.SetRotation = function() end
cam.StopTracking = function() end
items.GetSelectedSlot = function() assert(game, "slot outside world") return 1 end
items.SelectSlot = function(s) slots[#slots+1] = {s, ticks()} end
input.GetOpenScreen = function() return nil end
local held = {}
input.Hold = function(k) held[k] = true end
input.Release = function(k) held[k] = nil end
entities.GetEntities = function()
  local done = false
  return function() if target and not done then done = true return 1, target end end
end
entities.GetEntity = function(id) if target and target.Id == id then return target end end
local function step(n) for _ = 1, n or 1 do dispatch("tick") end end
local function expect(ok, what) if not ok then found[#found+1] = what end end
local P, M = pathingChunk(), macroChunk()
path = {here, Vector3.new(0, 65, 5)}
target = {Id=8, UUID="test", Name="Test", Position=Vector3.new(0, 65, 9)}
P.Follow("test")
assert(forward and jump and sprint, "walk did not start")
local old = target
target = nil
step()
expect(not forward and not jump and not sprint, "lost target")
P.Stop()
step(11)
local loops = 0
local ok = pcall(M.Play, {Ticks=0, Events={}}, {Loop=true, OnLoop=function()
  loops = loops + 1
  if loops > 1 then M.Stop() end -- guards the old implementation from hanging the suite
end})
expect(not ok and loops == 0 and not M.IsPlaying(), "empty loop")
local start = ticks()
local dense = {Ticks=4, Events={{T=1,Slot=1},{T=2,Slot=2},{T=3,Slot=3},{T=4,Slot=4}}}
M.Start(dense, {Speed=2})
step(2)
expect(not M.IsPlaying() and #slots == 4 and slots[1][2] == start+1 and slots[4][2] == start+2, "speed 2")
step(3)
game, reads = false, 0
M.Record()
step(3)
game = true
step()
input.InputBegan:Fire({KeyCode="x"})
game = false
step(2)
game = true
step()
local rec = M.StopRecording()
expect(rec.Ticks == 2 and reads == 2 and #rec.Events == 6 and rec.Events[4].D == false
  and rec.Events[4].T == 1 and rec.Events[5].Yaw == 0, "menu sampling")
assert(#found == 0, table.concat(found,", "))
target = old
P.Follow(target)
assert(forward and jump)
P.Stop()
P.Follow("test")
step()
assert(forward and P.IsBusy())
target = {Id=8, UUID="another", Name="Other", Position=old.Position}
step()
assert(not forward and not jump and not sprint)
P.Stop()
target, path = old, {}
P.Follow("test")
assert(P.IsBusy() and not forward)
P.Stop()
path = {here, Vector3.new(0, 65, 5)}
local arrived
spawn(function() arrived = P.Goto(0,65,5) end)
assert(forward)
game = false
step()
assert(not P.IsBusy() and arrived == false and not forward and not jump and not sprint)
game = true
local original = act.Pathfind
act.Pathfind = function() error("unavailable") end
assert(not pcall(P.Goto,0,65,5) and not P.IsBusy())
act.Pathfind = original
slots, start = {}, ticks()
M.Start(dense, {Speed=0.5})
step(7)
assert(M.IsPlaying() and #slots == 3)
step()
assert(not M.IsPlaying() and slots[4][2] == start + 8)
M.Start({Ticks=3, Events={}}, {Speed=2,Times=2})
step(2)
assert(M.IsPlaying())
step()
assert(not M.IsPlaying())
M.Start({Ticks=80, Events={{T=0,K="x",D=true}}})
assert(held.x)
game = false
step()
assert(not held.x and not M.IsPlaying())
game = true
M.Start({Ticks=10, Events={}}, {Loop=true})
M.Stop()
step()
assert(not M.IsPlaying())
assert(not Services.RunService.Heartbeat:HasConnections() and not input.InputBegan:HasConnections())
assert(#logs == 0, logs[1])
print("PASS destination loss, zero-duration loops, speed and in-world recording")

local samplesApi = toolsChunk().packets
local server, id, connected = Services.ServerService, 1, true
server.GetConnectionInfo = function() return {ConnectionId=id, Connected=connected, AverageReceived=80} end
server.GetPing = function() assert(connected); return 48 end
local samples, why
spawn(function() samples, why = samplesApi.SampleConnection(3, 2) end)
step(3)
assert(samples == nil)
step()
assert(#samples == 3 and not why and samples[3].Tick == samples[1].Tick+4 and samples[1].Ping == 48)
spawn(function() samples, why = samplesApi.SampleConnection(5, 1) end)
id = 2
step()
assert(#samples == 1 and why == "Connection changed")
connected = false
samples, why = samplesApi.SampleConnection(1)
assert(#samples == 0 and why == "Disconnected")
assert(not pcall(samplesApi.SampleConnection,0) and not pcall(samplesApi.SampleConnection,1,1.5))
assert(not pcall(samplesApi.SampleConnection,2,1) and #logs == 0)
print("PASS raw connection samples, interval, transfer and disconnect")
