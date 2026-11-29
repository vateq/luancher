-- auto_tool.lua: AutoTool written in Lua. While you mine (left button on a block) it takes the fastest tool
-- that still drops the block. Block.Tool says what mines it ("pickaxe", "axe", "shovel", "hoe", "shears", "sword",
-- "none"), Block.ToolTier which material is needed, and ItemService.GetMiningSpeed computes the speed.
local blocks, items, uis = Services.Blocks, Services.ItemService, Services.UserInputService

local function bestTool(block)
  local best, bestSpeed = nil, 1
  for _, it in items.GetItems() do
    if not it.Empty and it.Slot <= 36 and (it.ToolType == block.Tool or block.Tool == "none") then
      local speed, drops = items.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if it.Durability and it.Durability <= 3 then speed = 0 end   -- leave almost broken tools alone
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  return best
end

local last
while true do
  if Services.PlayerService.InGame() and uis.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) then
    local b = blocks.GetTargetBlock()
    if b and not b.Air then
      local k = b.X .. "," .. b.Y .. "," .. b.Z
      if k ~= last then
        last = k
        local tool = bestTool(b)
        if tool and tool.Slot ~= items.GetSelectedSlot() then tool:Select() end
      end
    end
  else
    last = nil
  end
  waitTicks(1)
end
