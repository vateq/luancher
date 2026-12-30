local hits, interactions = 0, 0
local function box()
  return { MinX = -2, MinY = 62, MinZ = 0, MaxX = -1, MaxY = 62.5, MaxZ = 1 }
end
local function checkPos(x, y, z) assert(x == -2 and y == 62 and z == 0) end
native("worldChunkLoaded", function(x, z) assert(x == -2 and z == 0) return true end)
native("worldColumn", function(x, z)
  assert(x == -2 and z == 0)
  return { ChunkX = -1, ChunkZ = 0, MotionY = 62 }
end)
native("worldBounds", function() return { MinY = -64, MaxY = 319, Border = { Size = 100 } } end)
native("blockBoxes", function(x, y, z, kind)
  checkPos(x, y, z)
  if kind == "Fluid" then return {} end
  assert(kind == "Collision")
  return { box() }
end)
native("blockFluid", function(x, y, z)
  checkPos(x, y, z)
  return { Id = "minecraft:water", FlowX = 0, FlowY = -1, FlowZ = 0 }
end)
native("blockSignals", function(x, y, z)
  checkPos(x, y, z)
  return { east = { Signal = 8, Direct = 6 } }
end)
native("worldCollisions", function(x, y, z, a, b, c)
  if x < -5 then return nil, "unloaded" end
  assert(x == -1.5 and y == 62 and z == 0 and a == -1 and b == 64 and c == 1)
  return { box() }
end)
native("worldClipAxis", function(x, y, z, a, b, c, axis, distance)
  assert(x == -1.5 and y == 62 and z == 0 and a == -1 and b == 64 and c == 1)
  assert(axis == "Y" and distance == -2)
  return -0.5
end)
native("worldTrace", function(x, y, z, dx, dy, dz, shape, fluid, entities)
  assert(x == -1.5 and y == 62 and z == 0 and dx == 0 and dy == -16 and dz == 0)
  hits = hits + 1
  if hits == 1 then
    assert(shape == "Collision" and fluid == "Any" and entities == "None")
    return { Kind = "Block", X = -1.5, Y = 58, Z = 0, BlockX = -2, BlockY = 57, BlockZ = 0, Distance = 4 }
  end
  assert(shape == "Outline" and fluid == "None" and entities == "Pickable")
  if hits == 2 then return { Kind = "Unloaded", X = -1.5, Y = 50, Z = 0 } end
  return nil, "miss"
end)
native("blockInteractAt", function(x, y, z, face, a, b, c, offhand, swing)
  checkPos(x, y, z)
  assert(face == "up" and a == 0.5 and b == 1 and c == 0.5)
  interactions = interactions + 1
  if interactions == 1 then assert(offhand == false and swing == false)
  else assert(offhand == nil and swing == nil) end
  return true, "success"
end)
native("entityByUUID", function(uuid) if uuid == player.uuid then return table.clone(player) end end)
native("entityDetails", function(id) assert(id == 17) return { Pose = "standing", Air = 300 } end)
native("entityAttributes", function(id)
  if id == 17 then return { speed = { Base = 1, Value = 2, Modifiers = {} } } end
end)
online = false
boot([=[
local w, b, e = Services.WorldService, Services.Blocks, Services.EntityService
local lo, hi = Vector3.new(-1.5, 62, 0), Vector3.new(-1, 64, 1)
local point, dir = Vector3.new(0.5, 1, 0.5), Vector3.new(0, -16, 0)
assert(not w.IsChunkLoaded(0, 0) and not w.GetColumn(0, 0) and not w.GetBounds())
assert(not b.GetFluid(lo) and not b.GetBoxes(lo) and not b.GetSignals(lo))
assert(not e:GetDetails(1) and not e.GetAttributes(1) and not e.GetEntityByUUID("local"))
assert(select(2, w.Trace(lo, dir)) == "no_world")
assert(select(2, w.ClipAxis(lo, hi, "Y", 1)) == "no_world")
assert(select(2, w.GetBlockCollisions(lo, hi)) == "no_world")
assert(select(2, b.InteractAt(lo, "up", point)) == "no_world")
waitTicks(1)
assert(w:IsChunkLoaded(lo.X, lo.Z) and w:GetColumn(lo.X, lo.Z).MotionY == 62)
assert(w:GetBounds().Border.Size == 100)
assert(b:GetFluid(lo).Flow == Vector3.new(0, -1, 0) and b:GetSignals(lo).east.Direct == 6)
assert(b:GetBoxes(lo)[1].Min == Vector3.new(-2, 62, 0) and #b.GetBoxes(lo, "fluid") == 0)
assert(w:GetBlockCollisions(lo, hi)[1].Max == Vector3.new(-1, 62.5, 1))
assert(select(2, w.GetBlockCollisions(Vector3.new(-6, 62, 0), hi)) == "unloaded")
assert(w:ClipAxis(lo, hi, "y", -2) == -0.5)
local h = w:Trace(lo, dir, { Shape = "collision", Fluid = "Any", Entities = "None" })
assert(h.Position == Vector3.new(-1.5, 58, 0) and h.BlockPosition == Vector3.new(-2, 57, 0))
assert(w.Trace(lo, dir).Kind == "Unloaded" and select(2, w.Trace(lo, dir)) == "miss")
local used, result = b:InteractAt(lo, "Up", point, { Offhand = false, Swing = false })
assert(used and result == "success" and b.InteractAt(lo, "up", point))
local ent = e:GetEntityByUUID("local")
assert(ent.Id == 17 and ent.Name == "Test" and not e.GetEntityByUUID("missing"))
assert(e:GetDetails(ent).Air == 300 and e.GetAttributes(17).speed.Value == 2 and not e:GetAttributes(2))
assert(not pcall(e.GetDetails, {}) and not pcall(e.GetAttributes, 1.5) and not pcall(e.GetEntityByUUID, 5))
assert(not pcall(w.GetColumn, math.huge, 0) and not pcall(b.GetFluid, Vector3.new(0/0, 0, 0)))
assert(not pcall(w.GetBlockCollisions, hi, lo) and not pcall(w.GetBlockCollisions, lo, hi + Vector3.new(9, 0, 0)))
assert(not pcall(w.ClipAxis, lo, hi, "A", -1) and not pcall(w.ClipAxis, lo, hi, "Y", -17))
assert(not pcall(w.Trace, lo, Vector3.new(0, 0, 0)) and not pcall(w.Trace, lo, dir * 17))
assert(not pcall(w.Trace, lo, dir, {Entity="None"}) and not pcall(w.Trace, lo, dir, {Shape="Bad"}))
assert(not pcall(b.GetBoxes, lo, false) and not pcall(b.InteractAt, lo, "oops", point))
assert(not pcall(b.InteractAt, lo, "up", dir) and not pcall(b.InteractAt, lo, "up", point, {Swing=1}))
finished = true
]=])
online = true
tick()
assert(interactions == 2 and hits == 3 and finished and not send("busy"))
