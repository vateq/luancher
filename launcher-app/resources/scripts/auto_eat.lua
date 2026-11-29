-- auto_eat.lua: eats when the hunger bar drops below 14, then goes back to the previous slot.
-- Eating is a held right click: InteractStart, then InteractStop once the food count goes down.
local ps, items = Services.PlayerService, Services.ItemService

while true do
  if ps.InGame() and ps.GetHunger() < 14 and items.HasItem(Enum.ItemKind.Food) then
    local slot = items.GetSelectedSlot()
    local food = items.FindItem(Enum.ItemKind.Food)
    local before = items.CountItem(food.Id)
    items.InteractStart(food.Id)
    local t = 0
    while items.CountItem(food.Id) >= before and t < 60 do waitTicks(1) t = t + 1 end
    items.InteractStop()
    items.SelectSlot(slot)
  end
  wait(1)
end
