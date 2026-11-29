-- tunnel_miner.lua: digs a 1x2 tunnel in the direction you are facing (strip mining) and picks the right tool.
-- Stops at lava, with a full inventory, or after LENGTH blocks. Stopping the script stops it.
local LENGTH = 64
local blocks, items, act, ps = Services.Blocks, Services.ItemService, Services.ActionService, Services.PlayerService
local ok, Pathing = pcall(require, "pathing")
if not ok then
  error("This script walks with the pathing addon. Open the launcher, go to Addons and install \"Pathing\".", 0)
end

-- Our own AutoTool: the fastest tool that still drops the block (Block.Tool + ItemService.GetMiningSpeed).
local function selectTool(block)
  local best, bestSpeed = nil, 1
  for _, it in items.GetItems() do
    if not it.Empty and it.Slot <= 36 then
      local speed, drops = items.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  if best and best.Slot ~= items.GetSelectedSlot() then best:Select() end
end

local notify = function(t) Services.NotificationService.Notify({ title = "Tunnel", text = t }) end

-- Direction: the world axis closest to where you look. The camera is not touched; Block:Break does not need it.
local look = game.Camera.LookVector
local dx, dz = 0, 0
if math.abs(look.X) > math.abs(look.Z) then dx = look.X > 0 and 1 or -1 else dz = look.Z > 0 and 1 or -1 end

local function lavaNear(pos)
  for _, o in ipairs({ { dx, 0, dz }, { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0, 0, -1 }, { 0, 2, 0 }, { 0, -1, 0 } }) do
    local b = blocks.GetBlock(pos + Vector3.new(o[1], o[2], o[3]))
    if b and b.Id:find("lava") then return true end
  end
  return false
end

local function dig(pos)
  local b = blocks.GetBlock(pos)
  if not b or b.Air or b.Id:find("water") or b.Id:find("lava") then return true end
  selectTool(b)
  return b:Break(8)
end

for i = 1, LENGTH do
  local feet = ps.GetBlockPosition() + Vector3.new(dx, 0, dz)
  if lavaNear(feet) or lavaNear(feet + Vector3.new(0, 1, 0)) then notify("Lava ahead, stopped after " .. (i - 1)) break end
  local free = 0
  for s = 1, 36 do local it = items.GetItem(s) if not it or it.Empty then free = free + 1 end end
  if free == 0 then notify("Inventory full") break end
  if not dig(feet + Vector3.new(0, 1, 0)) or not dig(feet) then notify("Can't mine the block") break end
  -- A hole in the floor? Don't walk on.
  local floorB = blocks.GetBlock(feet - Vector3.new(0, 1, 0))
  if floorB and floorB.Air then notify("Hole in front of you") break end
  if not Pathing.Goto(feet, 0.6) then notify("Can't walk forward (stopped after " .. i .. ")") break end
  waitTicks(1)
end
act.StopMoving()
