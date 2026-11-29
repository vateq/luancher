-- hello.lua: your first script. Start it in game: Right Shift, then the ▶ button (or from the launcher's editor).
print("Hello! Script " .. script.name .. " is running.")

local ps, hud, blocks, es = Services.PlayerService, Services.HudService, Services.Blocks, Services.EntityService

-- A HUD line in the top-left corner with your position, health and what you are looking at.
while true do
  if ps.InGame() then
    local p = ps.GetBlockPosition()
    local h = ps.GetHealthStats()
    hud.SetText("pos", string.format("XYZ: %d / %d / %d", p.X, p.Y, p.Z), 4, 4, Color3.fromHex("#7CFFB2"))
    hud.SetText("hp", string.format("HP %.1f / %.0f  ·  food %d", h.Health, h.MaxHealth, h.Hunger), 4, 14)
    local e = es.GetTarget()
    local b = not e and blocks.GetTargetBlock() or nil
    if e then hud.SetText("target", "Entity: " .. e.Name, 4, 24, Color3.fromHex("#FFD27C"))
    elseif b and not b.Air then hud.SetText("target", "Block: " .. b.Id, 4, 24)
    else hud.Remove("target") end
  end
  waitTicks(5)
end
