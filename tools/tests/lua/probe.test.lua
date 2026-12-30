native("worldColumn", function(x, z)
  assert(x == 1 and z == 2)
  return { ChunkX = 0, ChunkZ = 0, SurfaceY = 63 }
end)
native("worldTrace", function(x, y, z, dx, dy, dz, shape, fluid, entities)
  assert(x == 1 and y == 64.1 and z == 2 and dx == 0 and dy == -16 and dz == 0)
  assert(shape == "Collision" and fluid == "Any" and entities == "None")
  return { Kind = "Block", X = 1, Y = 64, Z = 2, BlockX = 1, BlockY = 63, BlockZ = 2, Distance = 0.1 }
end)
native("blockFluid", function(x, y, z)
  assert(x == 1 and y == 63 and z == 2)
  return { Empty = false, Id = "minecraft:water", FlowX = 0, FlowY = 0, FlowZ = 1 }
end)
native("blockBoxes", function() return { { MinX = 1, MinY = 63, MinZ = 2, MaxX = 2, MaxY = 64, MaxZ = 3 } } end)
boot(read("launcher-app/resources/scripts/world_probe.lua"))
assert(#logs == 4 and logs[1]:find("Surface Y%s+63") and logs[2]:find("Distance%s+0.1"))
assert(logs[3]:find("minecraft:water") and logs[4]:find("Collision") and not send("busy"))
