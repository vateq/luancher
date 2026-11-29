-- ghost_shop.lua: a ghost chest (GhostService). Only you see it, nothing is sent to the server.
-- K opens the shop, clicking an item shows a notification.
local gs = Services.GhostService

local function openShop()
  local inv = gs.SpawnInventory({
    title = "Shop (ghost)",
    rows = 3,
    slots = {
      [11] = { item = Enum.Items.Diamond_Sword, name = "Sword for 10 coins" },
      [13] = { item = Enum.Items.Golden_Apple, count = 8, name = "Apples for 5 coins" },
      [15] = { item = Enum.Items.Ender_Pearl, count = 16, name = "Pearls for 3 coins" },
      [27] = { item = Enum.Items.Barrier, name = "Close" },
    },
  })
  for _, n in ipairs({ 11, 13, 15 }) do
    inv.Slots[n].Clicked:Connect(function(button)
      Services.NotificationService.Notify("Shop", "Clicked slot " .. n .. (button == 2 and " (right)" or ""))
      Services.SoundService.PlayClick()
    end)
  end
  inv.Slots[27].Clicked:Connect(function() inv:Close() end)
end

Services.BindService.CreateBind({ bind = Enum.KeyCode.K, bindstart = openShop })
print("Shop: press K")
