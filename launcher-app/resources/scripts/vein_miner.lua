-- vein_miner.lua: look at an ore (or a log) and press V: mines every connected block of the same kind.
-- Walks to blocks out of reach (the pathing addon). Max 64 blocks at a time. The camera stays where it is:
-- Block:Break works without looking at the block.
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

local MAX = 64
local busy = false

local function vein(start)
  local id, seen, out, queue = start.Id, {}, {}, { start.Position }
  local key = function(p) return p.X .. "," .. p.Y .. "," .. p.Z end
  seen[key(start.Position)] = true
  while #queue > 0 and #out < MAX do
    local p = table.remove(queue, 1)
    out[#out + 1] = p
    for x = -1, 1 do for y = -1, 1 do for z = -1, 1 do
      local q = p + Vector3.new(x, y, z)
      if not seen[key(q)] then
        seen[key(q)] = true
        local b = blocks.GetBlock(q)
        if b and b.Id == id then queue[#queue + 1] = q end
      end
    end end end
  end
  return out
end

Services.BindService.CreateBind({ bind = Enum.KeyCode.V, bindstart = function()
  if busy then return end
  local target = blocks.GetTargetBlock()
  if not target or target.Air then return end
  busy = true
  local list = vein(target)
  print("Vein: " .. #list .. " x " .. target.Id)
  for _, pos in ipairs(list) do
    local b = blocks.GetBlock(pos)
    if b and not b.Air then
      if b:DistanceTo(ps.GetPosition() + Vector3.new(0, 1.6, 0)) > 4.3 then Pathing.Goto(pos, 3.5) end
      selectTool(b)
      b:Break(8)
    end
  end
  busy = false
end })
