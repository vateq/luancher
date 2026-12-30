local items, slots, menuId = {}, {}, 1
local open, ghost = true, false
local reads, menuReads, clicks = 0, 0, 0
local function empty(slot) return { slot = slot, empty = true, id = "minecraft:air", count = 0 } end
local function pick(slot, damage)
  return { slot = slot, id = "minecraft:iron_pickaxe", name = "Pick", Key = "pick1", damage = damage,
    maxDamage = 250, count = 1, kind = "tool" }
end
for i = 1, 41 do items[i] = empty(i) end
items[10] = pick(10, 4)
slots[1], slots[2] = pick(1, 4), empty(2)
slots[2].playerSlot = true
native("invItems", function() assert(online) reads = reads + 1 return table.deepclone(items) end)
native("invIsOpen", function() return open end)
native("containerInfo", function() return { id = menuId, slots = 2, ghost = ghost } end)
native("containerItems", function() menuReads = menuReads + 1 return table.deepclone(slots) end)
native("containerClick", function(slot, button, mode)
  assert((slot == 2 and mode == "throw") or (slot == 0 and mode == "pickup"))
  clicks = clicks + 1
  return true
end)
local scans = 0
native("containerPlayerSlot", function(slot)
  scans = scans + 1
  if menuId == 1 and slot == 10 then return 2 end
  if menuId == 2 and slot == 41 then return 1 end
end)
boot([=[
local inv = Services.InventoryService
for _, bad in ipairs({ 0, -1, 1.5, 3, "bad" }) do assert(not pcall(inv.GetContainerItem, bad)) end
assert(not pcall(inv.GetPlayerSlot, 0) and not pcall(inv.GetPlayerSlot, 3))
assert(inv:GetPlayerSlot(2) == 10 and inv.GetPlayerSlot(1) == nil)
assert(inv.GetContainerSlot(10) == 2)
local first = inv:GetContainerItem(1)
assert(first.MenuId == 1 and not first.PlayerSlot)
assert(inv.GetContainerItem(2).PlayerSlot and inv.GetContainerItem(2).Empty)
Services.ItemService.GetItems()[10]:Drop()
assert(inv:SlotClick(-1, "M1"))
assert(not pcall(inv.Move, 1, 3))
changed, menuChanges, totals = {}, 0, 0
local a = inv.OnSlotChanged:Connect(function(slot, before, after)
  changed[#changed + 1] = {slot, before.Empty, after.Empty, before.Damage, after.Damage}
  after.Name = "changed by a listener"
end)
local b = Services.ItemService.OnItemAmountChange:Connect(function(old, new)
  assert(old == 1 and new == 0)
  totals = totals + 1
end)
local c = inv.OnContainerSlotChanged:Connect(function(slot, before, after, id)
  assert(slot == 2 and before.Empty and after.PlayerSlot and after.Damage == 8 and id == 1)
  menuChanges = menuChanges + 1
end)
waitTicks(5)
assert(not first:Refresh() and not pcall(first.Drop))
assert(inv:GetPlayerSlot(1) == 41 and inv:GetPlayerSlot(2) == nil)
local second = inv.GetContainerItem(1)
waitTicks(1)
assert(not second:Refresh() and not pcall(second.Drop))
assert(not inv.GetPlayerSlot(1) and not inv:GetContainerItem(2) and not inv:GetContainerSlot(1))
waitTicks(4)
assert(not inv.GetPlayerSlot(1))
a:Disconnect()
b:Disconnect()
c:Disconnect()
]=])
assert(scans == 43 and clicks == 2 and reads == 2 and #changed == 0)
items[10], items[41] = empty(10), pick(41, 4)
tick()
assert(reads == 3 and #changed == 2 and changed[1][1] == 10 and changed[1][3] and changed[2][2])
items[41].damage = 8
slots[2] = pick(2, 8)
slots[2].playerSlot = true
tick()
assert(changed[3][4] == 4 and changed[3][5] == 8 and menuChanges == 1 and totals == 0)
items[41] = empty(41)
slots[2] = empty(2)
menuId = 2
tick(2)
assert(totals == 1 and #changed == 4 and menuChanges == 1)
items[41] = pick(41, 8)
send("leave")
send("join")
tick()
online = false
tick()
online, ghost = true, true
tick(4)
local prev, prevMenus = reads, menuReads
tick(12)
assert(reads == prev and menuReads == prevMenus and not send("busy"))
assert(scans == 84 and #changed == 4 and menuChanges == 1 and totals == 1)
