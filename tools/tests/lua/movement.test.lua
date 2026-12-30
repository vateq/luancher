local selected, using, duration = 1, false, 0
local state = { onGround = true, inWater = false, passenger = false, climbing = false, gliding = false }
local reads = 0
native("selectedSlot", function() assert(online) reads = reads + 1 return selected end)
native("usingItem", function() assert(online) reads = reads + 1 return using, duration end)
native("critState", function() assert(online) reads = reads + 1 return table.clone(state) end)
boot([=[
moves, slots, uses = {}, {}, {}
local a = Services.PlayerService.OnMovementChanged:Connect(function(before, after)
  moves[#moves + 1] = {before, table.clone(after)}
  after.Riding = true
end)
local b = Services.InventoryService.OnSelectedSlotChanged:Connect(function(before, after)
  slots[#slots + 1] = {before, after}
end)
local c = Services.ItemService.OnUsingChanged:Connect(function(...)
  uses[#uses + 1] = table.pack(...)
end)
waitTicks(6)
a:Disconnect()
b:Disconnect()
c:Disconnect()
]=])
state.onGround, state.inWater, selected, using, duration = false, true, 9, true, 1
tick()
duration, state.vy = 2, -0.5
tick()
assert(#moves == 1 and #slots == 1 and #uses == 1)
state.passenger, selected, using, duration = true, 1, false, 0
tick()
assert(#moves == 2 and moves[1][1].OnGround and moves[1][2].InWater)
assert(moves[2][1].Riding == false and moves[2][2].Riding)
assert(#slots == 2 and slots[1][2] == 9 and slots[2][2] == 1)
assert(#uses == 2 and uses[1][1] == false and uses[1][2] and uses[2][3] == 2 and uses[2][4] == 0)
online = false
tick()
state.passenger, selected, using, online = false, 3, true, true
tick(2)
local last = reads
tick(3)
assert(last == reads and #moves == 2 and #slots == 2 and #uses == 2 and not send("busy"))
