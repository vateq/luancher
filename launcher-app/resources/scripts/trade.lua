-- trade.lua: VillagerService. Stand next to a villager and press J: buys bread up to 5 times.
local vs = Services.VillagerService
local notify = function(t) Services.NotificationService.Notify("Trade", t) end

Services.BindService.CreateBind({
  bind = Enum.KeyCode.J,
  bindstart = function()
    local villager = vs.GetNearest(4)
    if not villager then return notify("No villager nearby") end
    Services.EntityService.EntityInteract(villager)
    for _ = 1, 40 do if vs.IsTrading() then break end waitTicks(1) end
    if not vs.IsTrading() then return notify("The trade window did not open") end
    for _, offer in ipairs(vs.GetTrades()) do
      print(offer.Index, offer.Result and offer.Result.Name)
    end
    local done = vs.Trade(Enum.Items.Bread, 5)
    notify("Bought " .. done .. "x")
    vs.Close()
  end,
})
