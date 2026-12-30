-- Script-facing checks. The dispatcher, packet codecs and native conversion are real.
local con = Services.ServerService.GetConnectionInfo()
assert(not con.Connected and con.Phase == "offline" and con.ConnectionId == 0)
local types = ps.GetPacketTypes()
assert(#types == 235, "Check the 26.3 protocol catalog")
assert(#ps.GetPacketTypes("set_health", "out") == 0)
assert(ps.GetPacketTypes("ClientboundSetHealth", "in")[1].Group == "game")
local fields = 0
for _, row in ipairs(types) do
  for _, field in pairs(ps.GetFieldSchema(row.Class, row.Direction)) do
    assert(field.GenericType and field.Type and field.Optional ~= nil and field.Nullable ~= nil)
    fields = fields + 1
  end
end
assert(fields == 592, "Unexpected field count " .. fields)
assert(ps.GetFieldSchema("set_score", "in").display.Optional)
assert(#ps.GetFieldSchema("player_action", "out").action.EnumValues > 3)
for phase, count in pairs({handshake = 1, status = 4, login = 11}) do
  local t = ps.GetProtocolPackets(phase)
  assert(#t == count)
  for _, row in ipairs(t) do assert(type(row.WireId) == "number" and row.Name and row.Phase and row.Direction) end
end
assert(not pcall(ps.GetProtocolPackets, "unknown"))
assert(not pcall(ps.Create, "bad_id"))
assert(not pcall(ps.SetEventFilter, "x", "bad"))
assert(not pcall(ps.StartCapture, {Budget = 0}))
assert(not pcall(ps.GetPage, {}, 0))

local function roundtrip(cls, data, dir)
  local p = ps.Create(cls, data, dir)
  assert(ps.IsKept(p) and ps.GetInfo(p.Id).Class == p.Class)
  assert(loadstring(ps.ToCode(p)))()
  local copy = ps.GetInfo(lastReplay)
  assert(copy.Class == p.Class and copy.Direction == p.Direction)
  return copy
end
local p = roundtrip("set_health", {health = 17, food = 4, saturation = 0}, "in")
assert(ps.GetEncodedSize(p) == 9 and ps.GetFieldTypes("set_health", "in").health == "float")
local score = roundtrip("ClientboundResetScorePacket", {owner = "test", objectiveName = "points"}, "in")
assert(ps.GetFieldSchema(score.Class, "in").objectiveName.Nullable)
local cleared = ps.Modify(score, {objectiveName = {Present = false}})
assert(ps.GetField(cleared, "objectiveName") == nil and ps.GetField(score, "objectiveName") == "points")
local q = ps.Modify(p, {health = 14})
local delta = ps.GetChanges(q).Steps[1].Fields[1]
assert(delta.Field == "health" and delta.Before == 17 and delta.After == 14)
assert(ps.GetField(q, "health") == 14 and ps.GetField(p, "health") == 17)
local ok, err = pcall(ps.GetField, p, "healt")
assert(not ok and err:find("Available") and err:find("health"))
assert(not pcall(ps.Modify, p, {healt = 1}))
assert(not pcall(ps.GetPackets, {modified = "no"}))
local slot = roundtrip("set_carried_item", {slot = 3}, "out")
assert(ps.GetField(slot, "slot") == 3)
assert(not pcall(ps.ReplaySeries, {slot}))
local action = roundtrip("player_action", {pos = {X = 1, Y = -3, Z = 5}, direction = "down", action = "START_DESTROY_BLOCK"}, "out")
assert(ps.GetFields(action).pos.Y == -3 and ps.GetField(action, "direction") == "DOWN")
local v = {X = 1.25, Y = 4, Z = -0.5}
local moved = roundtrip("ClientboundPlayerPositionPacket", {change = {position = v, deltaMovement = v}, relatives = {"X"}}, "in")
assert(ps.GetFields(ps.Modify(moved, {change = {yRot = 19}})).change.position.X == 1.25)
assert(ps.GetField(moved, "change.position.X") == 1.25)
-- 0.6.0 allowed a partial change to the original lower-case Java coordinates.
local shifted = ps.Modify(moved, {change={position={y=12}}})
local at = ps.GetField(shifted, "change.position")
assert(at.X == 1.25 and at.Y == 12 and at.Z == -0.5 and ps.GetField(moved, "change.position.Y") == 4)
local repositioned = ps.GetField(ps.Modify(action, {pos={x=6}}), "pos")
assert(repositioned.X==6 and repositioned.Y==-3 and repositioned.Z==5)
assert(not pcall(ps.Modify,action,{pos={typo=6}}))
local step = roundtrip("ClientboundMoveEntityPacket$Pos", {entityId = 4,
  delta = {steps = {{xa = -10, ya = 2, za = 3, ticks = 1}}}}, "in")
assert(ps.GetField(step, "delta.steps.1.xa") == -10 and ps.GetField(step, "hasPos") and ps.GetEncodedSize(step) > 0)
assert(not pcall(ps.Modify, step, {delta = {steps = {}}}))
assert(ps.GetField(ps.Modify(step, {delta = {xa = 3}}), "delta.xa") == 3)
local unit = roundtrip("ClientboundClearDialogPacket", {}, "in")
assert(ps.GetEncodedSize(unit) == 0 and ps.GetEncodedSize(ps.Modify(unit)) == 0)
local label = 'Welcome "player"\\folder\nLine two: [text] <sample> 100%'
local named = roundtrip("ClientboundServerDataPacket", {motd=label}, "in")
assert(ps.GetField(named,"motd") == label and ps.GetField(lastReplay,"motd") == label)
for _, dir in ipairs({"in","out"}) do
  local payload = roundtrip("custom_payload", {payload={Channel="minecraft:brand", brand="Luancher"}}, dir)
  assert(ps.GetField(payload,"payload.Channel") == "minecraft:brand")
  local edited = ps.Modify(payload, {payload={brand="my client"}})
  assert(ps.GetField(payload,"payload.brand") == "Luancher" and ps.GetFields(edited).payload.brand == "my client")
  assert(ps.ExportFields(edited).payload.Channel == "minecraft:brand")
  assert(not pcall(ps.Modify, payload, {payload={Channel="other:test",brand="bad"}}))
  assert(not pcall(ps.Modify, payload, {payload={brand=string.rep("x",32768)}}))
  assert(not pcall(ps.Create, "custom_payload", {payload={bad=0}}, dir))
end
print("PASS custom payload channel, brand round trips and validation")
local data = roundtrip("ClientboundServerDataPacket", {motd = "first\nsecond", iconBytes = {-1, 0, 1}}, "in")
local slice, length = ps.GetField(data, "iconBytes", {Start = 2, Count = 3})
assert(length == 3 and #slice == 2 and slice[1] == 0 and slice[2] == 1)
assert(not pcall(ps.GetField, data, "iconBytes", {Count = 513}))
assert(ps.GetField(data, "motd") == "first\nsecond" and ps.GetField(data, "iconBytes")[1] == -1)
assert(ps.GetField(ps.Modify(data, {iconBytes = {Present = false}}), "iconBytes") == nil)
local ids = {}
for i = 1, 130 do ids[i] = i end
assert(ps.GetField(roundtrip("remove_entities", {entityIds = ids}, "in"), "entityIds")[130] == 130)
assert(ps.GetField(roundtrip("keep_alive", {id = "9223372036854775807"}, "in"), "id", true) == "9223372036854775807")
local tag = roundtrip("ClientboundTagQueryPacket", {transactionId = 9,
  tag = {Snbt = '{hello:"test",nested:[{b:1b}],bytes:[B;1b,2b],long:9223372036854775807L}'}}, "in")
local exported = ps.ExportFields(tag)
assert(exported.tag.Snbt:find("9223372036854775807") and ps.GetField(tag, "tag", true).Snbt == exported.tag.Snbt)
assert(ps.GetField(ps.Modify(tag, {tag = "{n:3s}"}), "tag", true).Snbt:find("3s"))
assert(not pcall(ps.Modify, tag, {tag = "{"}) and not pcall(ps.Modify, tag, {tag = "[]"}))
local bundle = roundtrip("bundle", {packets = {
  {Class = tag.Class, Fields = exported}, {Class = p.Class, Fields = ps.ExportFields(p)}
}}, "in")
assert(ps.GetField(bundle, "packets.2.health") == 17)
local control = ps.Create("bundle", {packets = {{Class = "ClientboundKeepAlivePacket", Fields = {id = 17}}}}, "in")
local valid, reason = pcall(ps.ReplaySeries, {control})
assert(not valid and reason:find("keep_alive"), tostring(reason))
assert(not pcall(ps.GetField, bundle, "packets.3"))
assert(ps.ExportFields(bundle).packets[1].Fields.tag.Snbt == exported.tag.Snbt)
for _, cls in ipairs({"ClientboundLoginDisconnectPacket", "ClientboundBundleDelimiterPacket", "ClientboundStartConfigurationPacket"}) do
  assert(not pcall(ps.Modify, bundle, {packets = {{Class = cls, Fields = {}}}}))
end
ps.ClearCapture()
assert(not ps.IsKept(p) and not pcall(ps.GetInfo, p))
local valid, message = pcall(ps.GetFields, p)
assert(not valid and message:find("Packet #"..p.Id.." is no longer kept (capture more recently or keep fewer packets)", 1, true))
valid, message = pcall(ps.GetField, p, "health")
assert(not valid and message:find("expired or was cleared. Capture it again.", 1, true))
valid, message = pcall(ps.GetFieldTypes, "not_a_real_packet")
assert(not valid and message:find("Unknown packet: not_a_real_packet (use a name seen in the spy", 1, true))
local version = Services.VersionService
assert(version.GetProtocol("26.3") == 777 and version.GetProtocol("bad") == nil)
version.SetBrand("tests")
version.SetVersion("1.21.1", nil, true)
assert(version.GetVersion().PingOnly and version.GetBrand() == "tests")
assert(not pcall(version.SetBrand, "") and version.GetBrand() == "tests")
version.Reset()
local ping
assert(not pcall(Services.ServerService.Ping, ""))
spawn(function() ping = Services.ServerService.Ping("example.invalid") end)
assert(ping == nil)
dispatch("tick")
assert(ping and ping.Success and ping.Ping == 18)
local dimension
Services.ServerService.Respawned:Connect(function(e) dimension = e.DimensionChanged and e.Dimension end)
dispatch("packetrespawn", "minecraft:overworld", "minecraft:the_end")
assert(dimension == "minecraft:the_end")

dispatch("tick")
for i = 1, 40 do ps.Send("mock") end
assert(not pcall(ps.Send, "mock"))
fakeSeries = true
assert(not pcall(ps.ReplaySeries, {1, 999}) and #replayed == 0)
local series = ps.ReplaySeries({5, 6, 7}, 0)
assert(#replayed == 0)
dispatch("tick")
assert(series.Status == "Completed" and table.concat(replayed, ",") == "5,6,7")
assert(not series:Cancel())
local slow = ps.ReplaySeries({8, 9}, 2)
dispatch("tick")
assert(slow.Completed == 1 and slow:Cancel() and slow.Status == "Cancelled")
dispatch("tick")
dispatch("tick")
assert(#replayed == 4)
local old = ps.ReplaySeries({10})
ps.ClearCapture()
dispatch("tick")
assert(old.Status == "Cancelled" and #replayed == 4)
local burst = ps.ReplaySeries(ids, 0)
dispatch("tick")
assert(burst.Completed == 40 and not pcall(ps.Send, "mock"))
dispatch("tick")
assert(burst.Completed == 80 and burst:Cancel())
fakeSeries = false
assert(#logs == 0, logs[1])
print("PASS API, field conversion, ToCode, shared rate limit and local series")
