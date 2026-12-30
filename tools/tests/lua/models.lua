boot([=[
local m = Services.ModelService
assert(Enum.BodyPart:FromValue("Head") == Enum.BodyPart.Head)
for _, path in ipairs({ "", "../hat.obj", "/hat.glb", "C:\\hat.obj", "a/../../hat.obj", "hat.png" }) do
  assert(not pcall(m.LoadAsync, path))
end
local ok, err = pcall(m.LoadAsync, "models/broken.obj")
assert(not ok and err:find("end of message"))
local model = m:LoadAsync("models\\hat.glb")
assert(model.Name == "hat.glb" and model.VertexCount == 18 and model.TriangleCount == 6)
assert(model.Size == Vector3.new(3, 3, 1) and model.BoundsMin.X == -2 and model.BoundsMax.Z == 0)
local me = Services.Players.LocalPlayer
for _, opts in ipairs({ { Scale = 0/0 }, { Scale = 1/0 }, { Scale = 1025 }, { Offset = Vector3.new(0, -1025, 0) },
  { Rotation = Vector3.new(0, 0, 1e10) }, { Transparency = -1 }, { HideInFirstPerson = 1 }, { Typo = 0 } }) do
  assert(not pcall(model.AttachTo, me, Enum.BodyPart.Head, opts))
end
assert(not pcall(model.AttachTo, me, Enum.KeyCode.G))
local a = model:AttachTo(me, Enum.BodyPart.Head, {
  Color = Color3.new(0.1, 0.2, 0.3), Transparency = 0.25, HideInFirstPerson = false, Scale = 0.5,
})
local b = model.AttachTo(me, Enum.BodyPart.Body)
a:Set({ Offset = Vector3.new(0, 0.25, 0) })
assert(not pcall(a.Set, { Scale = 0 }))
waitTicks(1)
b:Remove()
b.Remove()
model.Unload()
model:Unload()
a:Remove()
assert(not pcall(a.Set, {}) and not pcall(model.AttachTo, me, Enum.BodyPart.Head))
local sync = m.Load("hat.obj")
sync:Unload()
finished = true
]=])
if VARIANT == "async" then
  assert(loads == 1 and polls == 1 and send("busy"))
  tick(2)
  assert(polls == 4)
else
  assert(polls == 0)
end
local o = attached[1].opts
assert(o.hideInFirstPerson == false and o.r == 0.1 and o.g == 0.2 and o.b == 0.3 and o.a == 0.75)
assert(o.oy == 0.25 and o.scale == 0.5 and attached[2].part == "Body" and attached[2].opts.hideInFirstPerson)
tick()
assert(finished and loads == 3 and detaches == 2 and unloads == 2)
assert(not next(jobs) and not next(assets) and not next(attached) and not send("busy"))
