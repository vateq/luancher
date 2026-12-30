local loaded, reads = true, 0
local name = "minecraft:dirt"
native("worldChunkLoaded", function(x, z)
  assert(x == 1 and z == -2)
  return loaded
end)
native("blockGet", function(x, y, z)
  assert(loaded and x == 1 and y == 64 and z == -2)
  reads = reads + 1
  return {x=x, y=y, z=z, id=name}
end)
boot([=[
-- Missing features fail at first use, without keeping the script alive or breaking unrelated APIs.
local w, b = Services.WorldService, Services.Blocks
local ok, err = pcall(w.LevelChanged.Connect, function() end)
assert(not ok and err:find("worldListen") and not w.LevelChanged:HasConnections())
assert(not pcall(w.GetBounds))
local pos = Vector3.new(1,64,-1.2)
assert(not pcall(b.WatchBlock, pos, function() end))
changes = 0
b:GetBlockChangedSignal(pos):Once(function(before, after)
  changes = changes + 1
  assert(before.Id == "minecraft:stone" and after.Id == "minecraft:air")
end)
]=])
assert(send("busy") and reads == 1)
loaded = false
tick(3)
assert(reads == 1)
loaded, name = true, "minecraft:stone"
tick()
assert(reads == 2 and changes == 0)
name = "minecraft:air"
tick(2)
assert(reads == 3 and changes == 1 and not send("busy"))
