-- auto_waterskill.lua: when you fall 4+ blocks, places water under you right before the ground (water MLG),
-- and picks it back up into the bucket after landing. Needs a water bucket in the inventory.
-- Then it goes back to the previous slot and view direction. Works only with no window open (like a real click).
local ps, items, blocks, cam = Services.PlayerService, Services.ItemService, Services.Blocks, Services.CameraService
local MIN_FALL = 4        -- fall height that triggers it
local PLACE_AT = 2.8      -- feet height above the ground (eyes are 1.6 higher, reach is 4.5)

-- Height above the first block you can stand on (nil when there is nothing within 40 blocks).
local function groundBelow()
  local p = ps.GetPosition()
  local x, z = math.floor(p.X), math.floor(p.Z)
  for y = math.floor(p.Y) - 1, math.floor(p.Y) - 40, -1 do
    local b = blocks.GetBlock(x, y, z)
    if b and not b.Air then return p.Y - (y + 1), b end
  end
end

local function safeLanding(b)
  local id = b.Id
  return id:find("water") or id:find("slime_block") or id:find("hay_block") or id:find("cobweb")
    or id:find("powder_snow") or id:find("bed") or id:find("honey_block") or id:find("scaffolding")
end

while true do
  if ps.InGame() and not ps.IsOnGround() and ps.IsInAir() and ps.GetVelocity().Y < -0.3 then
    local height, ground = groundBelow()
    local total = ps.GetFallDistance() + (height or 0)
    if height and total >= MIN_FALL and not safeLanding(ground) and items.HasItem("water_bucket") then
      local slot = items.GetSelectedSlot()
      local yaw, pitch = cam.GetRotation()
      items.SelectItem("water_bucket")      -- bucket in hand and looking down early
      -- Wait until the ground is in reach. The click happens at the start of the next tick, before the player
      -- moves, so the current height is what counts.
      while ps.InGame() and not ps.IsOnGround() and not ps.IsInWater() do
        cam.SetRotation(yaw, 90)
        height = groundBelow()
        if not height then break end
        if height <= PLACE_AT then
          items.Interact()                  -- places the water
          break
        end
        waitTicks(1)
      end
      -- wait for landing in the water or on the ground
      local t = 0
      while ps.InGame() and not ps.IsOnGround() and not ps.IsInWater() and t < 40 do waitTicks(1) t = t + 1 end
      waitTicks(2)
      -- pick the water back up if the hand holds an empty bucket
      local held = items.GetHeldItem()
      if held and held.Id == "minecraft:bucket" then
        cam.SetRotation(yaw, 90)
        waitTicks(1)
        items.Interact()
        waitTicks(2)
      end
      items.SelectSlot(slot)
      cam.SetRotation(yaw, pitch, "human")  -- turn back calmly
      waitTicks(10)
    end
  end
  waitTicks(1)
end
