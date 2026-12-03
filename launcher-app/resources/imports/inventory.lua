-- inventory.lua (library): auto refill of the hotbar, durability warnings and sorting chests.
--
--   local Inv = require("inventory")
--   Inv.AutoRefill()                         -- a hotbar stack runs low: the same item moves in from the backpack
--   Inv.DurabilityWarning({ Percent = 10 })  -- a warning (and a sound) when a tool or armor is almost broken
--   Inv.SortContainer()                      -- sorts the open chest by item, merging stacks
--   Inv.SortInventory()                      -- sorts your backpack (slots 10-36)
--   Inv.SortKey(Enum.KeyCode.R)              -- press R in a chest (or the inventory) to sort it
local Inv = {}

local inv = Services.InventoryService
local run = Services.RunService

local function note(t) Services.NotificationService.Notify({ title = "Inventory", text = t }) end

-- AutoRefill(opts?): opts.Below (refill when a stack has fewer items, default 2), opts.Every (ticks, default 4).
local refillConn
function Inv.AutoRefill(opts)
  opts = opts or {}
  if refillConn then refillConn:Disconnect() end
  local below, every, n = opts.Below or 2, opts.Every or 4, 0
  local last = {}           -- what each hotbar slot held, so an emptied slot is refilled too
  refillConn = run.Heartbeat:Connect(function()
    n = n + 1
    if n % every ~= 0 or not run.IsInGame() or inv.IsOpen() then return end
    local items = inv.GetItems()
    for slot = 1, 9 do
      local it = items[slot]
      local id = (it and not it.Empty) and it.Id or nil
      local want = id or last[slot]
      if want and (not id or (it.Count < below and it.Count < (it.MaxStack or 64))) then
        for s = 10, 36 do
          local b = items[s]
          if b and not b.Empty and b.Id == want and (not id or b.Key == it.Key) then
            inv.MoveItem(s, slot)
            break
          end
        end
      end
      if id then last[slot] = id end
    end
  end)
  return { Stop = function() if refillConn then refillConn:Disconnect() refillConn = nil end end }
end

-- DurabilityWarning(opts?): opts.Percent (default 10), opts.Sound (default true). Warns once per item.
local duraConn
function Inv.DurabilityWarning(opts)
  opts = opts or {}
  if duraConn then duraConn:Disconnect() end
  local warned, n = {}, 0
  duraConn = run.Heartbeat:Connect(function()
    n = n + 1
    if n % 20 ~= 0 or not run.IsInGame() then return end
    local check = { Services.ItemService.GetHeldItem() }
    for s = 37, 41 do check[#check + 1] = Services.ItemService.GetItem(s) end
    for _, it in ipairs(check) do
      if it and it.MaxDurability and it.Durability then
        local pct = it.Durability / it.MaxDurability * 100
        local key = it.Id .. "@" .. tostring(it.Slot)
        if pct <= (opts.Percent or 10) then
          if not warned[key] then
            warned[key] = true
            Services.TitleService.Show("", "§c" .. it.Name .. ": " .. it.Durability .. " uses left", 2, 0.2, 0.5)
            if opts.Sound ~= false then Services.SoundService.Play("minecraft:block.note_block.pling", 1, 0.6) end
          end
        else
          warned[key] = nil
        end
      end
    end
  end)
  return { Stop = function() if duraConn then duraConn:Disconnect() duraConn = nil end end }
end

local function sortSlots(slotList, getItem, move)
  -- Wanted order: by item id, then by name; equal items merged by moving them next to each other.
  local entries = {}
  for _, s in ipairs(slotList) do
    local it = getItem(s)
    if it and not it.Empty then entries[#entries + 1] = { slot = s, id = it.Id, key = it.Key or it.Id, name = it.Name or "" } end
  end
  table.sort(entries, function(a, b) if a.id ~= b.id then return a.id < b.id end return a.name < b.name end)
  local moved = 0
  for i, e in ipairs(entries) do
    local target = slotList[i]
    if e.slot ~= target then
      move(e.slot, target)
      moved = moved + 1
      for _, o in ipairs(entries) do if o ~= e and o.slot == target then o.slot = e.slot end end
      e.slot = target
      wait(0.05)
    end
  end
  return moved
end

-- SortContainer(): sorts the open chest / barrel / shulker box (not the player part).
function Inv.SortContainer()
  local c = inv.GetContainer()
  if not inv.IsOpen() or c.IsPlayerInventory then note("Open a chest first") return 0 end
  local items = inv.GetContainerItems()
  local slots, byslot = {}, {}
  for _, it in ipairs(items) do
    if not it.PlayerSlot then slots[#slots + 1] = it.Slot byslot[it.Slot] = it end
  end
  table.sort(slots)
  local function fresh(s)
    for _, it in ipairs(inv.GetContainerItems()) do if it.Slot == s then return it end end
  end
  return sortSlots(slots, fresh, function(a, b) inv.Move(a, b) end)
end

-- SortInventory(): sorts the backpack (10-36); the hotbar and armor stay.
function Inv.SortInventory()
  local slots = {}
  for s = 10, 36 do slots[#slots + 1] = s end
  return sortSlots(slots, function(s) return Services.ItemService.GetItem(s) end, function(a, b) inv.SwapSlots(a, b) end)
end

-- SortKey(key): press it with a chest open to sort the chest, otherwise sorts your inventory.
function Inv.SortKey(key)
  Services.BindService.CreateBind({
    bind = key or Enum.KeyCode.R,
    bindtype = Enum.BindType.Press,
    bindstart = function()
      local c = inv.IsOpen() and inv.GetContainer()
      local n = (c and not c.IsPlayerInventory) and Inv.SortContainer() or Inv.SortInventory()
      note("Sorted (" .. tostring(n) .. " moves)")
    end,
  })
end

return Inv
