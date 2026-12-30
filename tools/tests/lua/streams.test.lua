local active, starts, stops = {}, 0, 0
N.worldListen = function(event, enable)
  if enable then
    assert(not active[event])
    active[event] = true
    starts = starts + 1
  else
    assert(active[event])
    active[event] = nil
    stops = stops + 1
  end
  return true
end
local watching = false
native("blockWatch", function(x, y, z)
  assert(x == -2 and y == 64 and z == 3 and not watching)
  watching = true
  return 7
end)
native("blockUnwatch", function(id) assert(watching and id == 7) watching = false end)
boot([=[
local w, b, e = Services.WorldService, Services.Blocks, Services.EntityService
local p = Vector3.new(-1.1, 64, 3)
assert(not pcall(b.WatchBlock, p, nil))
count = 0
local c = b:WatchBlock(p, function(before, after)
  count = count + 1
  if count == 1 then assert(before.Id == "a" and after == nil)
  else assert(before == nil and after.Id == "b") end
end)
local level = w.LevelChanged:Connect(function(data) dim = data.Dimension end)
local second = w.LevelChanged:Once(function(data) first = data.Dimension end)
e.EntityChanged:Once(function(data) removed = data.UUID == "local" and data.Loaded == false end)
b.BlockEntityChanged:Connect(function(data) sign = data.Type end)
b.BlockEntityChanged:Connect(function() called = true end)
local data = w.ChunkChanged:Wait(1)
assert(data.ChunkX == -2 and data.Loaded)
c.disconnect()
c:Disconnect()
assert(not second.Connected and level.Connected)
level:Disconnect()
b.BlockEntityChanged:DisconnectAll()
assert(not w.ChunkChanged:Wait(0))
finished = true
]=])
assert(watching and starts == 4 and stops == 0 and send("busy"))
send("blockwatch", 7, {Id="a"}, nil)
send("blockwatch", 7, nil, {Id="b"})
send("worldEntity", {UUID="local", Loaded=false})
send("worldBlockEntity", {Type="sign"})
send("worldLevel", {Dimension="a"})
send("worldLevel", {Dimension="b"})
send("worldChunk", {ChunkX=-2, Loaded=true})
assert(stops == 2 and active.worldLevel and active.worldBlockEntity)
tick()
send("blockwatch", 7, nil, {Id="c"})
assert(finished and not watching and count == 2 and called and removed and sign == "sign" and first == "a" and dim == "b")
assert(not next(active) and starts == 5 and stops == 5 and not send("busy"))
