-- blocks.lua: Blocks and Services.Blocks.GetDeleted. B: blocks within 5.5 become half transparent,
-- N: deletes the block under the crosshair (only for you), U: restores the last deleted one, R: resets everything.
local blocks = Services.Blocks
local bs = Services.BindService

bs.CreateBind({ bind = Enum.KeyCode.B, bindstart = function()
  for _, b in ipairs(blocks.GetBlocksInRadius(5.5)) do
    if not b.Air then b.Transparency = 0.5 end
  end
end })
bs.CreateBind({ bind = Enum.KeyCode.N, bindstart = function()
  local b = blocks.GetTargetBlock()
  if b then b:Delete() end
end })
bs.CreateBind({ bind = Enum.KeyCode.U, bindstart = function()
  local deleted = Services.Blocks.GetDeleted()
  if #deleted > 0 then deleted[#deleted].UnDelete() end
end })
bs.CreateBind({ bind = Enum.KeyCode.R, bindstart = function()
  blocks.ResetAllTransparency()
  blocks.RestoreAll()
end })
