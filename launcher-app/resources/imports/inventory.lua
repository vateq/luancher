-- Refill the hotbar, warn about durability and sort an open inventory.
-- Example
--   local Inv = require("inventory")
--   local limit = 10
--   Inv.DurabilityWarning({ Percent = limit })
--   Inv.SortKey(Enum.KeyCode.R)
--   print("Press R to sort the open chest or backpack")

local Inv = {}

local inv = Services.InventoryService
local run = Services.RunService

local function note(t) Services.NotificationService.Notify({ title = "Inventory", text = t }) end

-- AutoRefill(opts?): opts.Below (refill when a stack has fewer items, default 2), opts.Every (ticks, default 4).
local refillConn
function Inv.AutoRefill(opts)
  assert(opts == nil or type(opts) == "table", "Inv.AutoRefill: expected an options table")
  opts = opts or {}
  assert(opts.Every == nil or type(opts.Every) == "number" and opts.Every >= 1 and opts.Every < math.huge,
    "Inv.AutoRefill: expected a positive Every interval")
  assert(opts.Below == nil or type(opts.Below) == "number" and opts.Below >= 0 and opts.Below < math.huge,
    "Inv.AutoRefill: expected a non-negative Below threshold")
  if refillConn then refillConn:Disconnect() end
  local below, every, n = opts.Below or 2, math.max(1, math.floor(opts.Every or 4)), 0
  local last = {}           -- what each hotbar slot held, so an emptied slot is refilled too
  refillConn = run.Heartbeat:Connect(function()
    n = n + 1
    if not run.IsInGame() then last = {} return end
    if n % every ~= 0 or inv.IsOpen() then return end
    local items = inv.GetItems()
    for slot = 1, 9 do
      local it = items[slot]
      local id = (it and not it.Empty) and it.Id or nil
      local want = id and it or last[slot]
      if want and (not id or (it.Count < below and it.Count < (it.MaxStack or 64))) then
        for s = 10, 36 do
          local b = items[s]
          if b and not b.Empty and b.Id == want.Id and b.Key == want.Key then
            local moved = inv.MoveItem(s, slot)
            if moved > 0 then b.Count = b.Count - moved end
            if b.Count <= 0 then b.Empty = true end
            break
          end
        end
      end
      if id then last[slot] = it end
    end
  end)
  local connection = refillConn
  return { Stop = function() connection:Disconnect() end }
end

-- DurabilityWarning(opts?): opts.Percent (default 10), opts.Sound (default true). Warns once per item.
local duraConn
function Inv.DurabilityWarning(opts)
  assert(opts == nil or type(opts) == "table", "Inv.DurabilityWarning: expected an options table")
  opts = opts or {}
  assert(opts.Percent == nil or type(opts.Percent) == "number" and opts.Percent >= 0 and opts.Percent <= 100,
    "Inv.DurabilityWarning: expected Percent from 0 to 100")
  assert(opts.Sound == nil or type(opts.Sound) == "boolean", "Inv.DurabilityWarning: expected a boolean Sound")
  if duraConn then duraConn:Disconnect() end
  local warned, n = {}, 0
  duraConn = run.Heartbeat:Connect(function()
    n = n + 1
    if not run.IsInGame() then
      if next(warned) then warned = {} end
      return
    end
    if n % 20 ~= 0 then return end
    local check = { Services.ItemService.GetHeldItem() }
    for s = 37, 41 do check[#check + 1] = Services.ItemService.GetItem(s) end
    for _, it in ipairs(check) do
      if it and it:IsDamageable() and it.Durability then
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
  local connection = duraConn
  return { Stop = function() connection:Disconnect() end }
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
      if move(e.slot, target) == false then break end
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
  local c = run.IsInGame() and inv.IsOpen() and inv.GetContainer()
  if not c or c.IsPlayerInventory or c.Ghost then note("Open a chest first") return 0 end
  local items = inv.GetContainerItems()
  local slots, byslot = {}, {}
  for _, it in ipairs(items) do
    if not it.PlayerSlot then slots[#slots + 1] = it.Slot byslot[it.Slot] = it end
  end
  table.sort(slots)
  return sortSlots(slots, function(s) return byslot[s] end, function(a, b)
    if not run.IsInGame() or not inv.IsOpen() or inv.GetContainer().Id ~= c.Id then return false end
    inv.Move(a, b)
  end)
end

-- SortInventory(): sorts the backpack (10-36); the hotbar and armor stay.
function Inv.SortInventory()
  local slots = {}
  for s = 10, 36 do slots[#slots + 1] = s end
  local items = inv.GetItems()
  return sortSlots(slots, function(s) return items[s] end, function(a, b)
    if not run.IsInGame() then return false end
    inv.SwapSlots(a, b)
  end)
end

-- SortKey(key): press it with a chest open to sort the chest, otherwise sorts your inventory.
local sortBinds = setmetatable({}, {__mode="k"})
function Inv.SortKey(key)
  local ok, bind = pcall(Services.BindService.CreateBind, {
    bind = key or Enum.KeyCode.R,
    bindtype = Enum.BindType.Press,
    bindstart = function()
      local c = inv.IsOpen() and inv.GetContainer()
      local n = (c and not c.IsPlayerInventory) and Inv.SortContainer() or Inv.SortInventory()
      note("Sorted (" .. tostring(n) .. " moves)")
    end,
  })
  assert(ok, "Inv.SortKey: " .. tostring(bind))
  for previous in pairs(sortBinds) do
    if previous.Key == bind.Key then previous:Delete() sortBinds[previous] = nil end
  end
  sortBinds[bind] = true
end

return Inv
