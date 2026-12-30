local worldReads, playerReads, blockReads = 0, 0, 0
local block = { x = -2, y = 63, z = 2, id = "minecraft:oak_sign", Fluid = "none", RedstonePower = 0,
  State = { rotation = "2", waterlogged = "false" }, SignText = { Front = {"A"}, Back = {"B"} } }
native("worldInfo", function()
  assert(online)
  worldReads = worldReads + 1
  return table.clone(world)
end)
native("playerInfo", function()
  assert(online)
  playerReads = playerReads + 1
  return table.clone(player)
end)
native("blockGet", function(x, y, z)
  assert(online and x == -2 and y == 63 and z == 2)
  blockReads = blockReads + 1
  return table.deepclone(block)
end)
online = false
boot([=[
local w, p, blocks = Services.WorldService, Services.PlayerService, Services.Blocks
assert(w:GetInfo() == nil)
local pos = Vector3.new(-1.5, 63.5, 2)
assert(not pcall(blocks.GetBlockChangedSignal, pos, 0))
assert(not pcall(blocks.GetBlockChangedSignal, pos, 0.1))
assert(not pcall(blocks.GetBlockChangedSignal, Vector3.new(0/0, 0, 1)))
local watch = blocks:GetBlockChangedSignal(pos)
local slow = blocks.GetBlockChangedSignal(pos, 2)
local subscriptions = {}
changes = {}
local function listen(name, signal)
  subscriptions[#subscriptions + 1] = signal:Connect(function(...)
    local events = changes[name] or {}
    events[#events + 1] = table.pack(...)
    changes[name] = events
  end)
end
listen("weather", w.OnWeatherChanged)
listen("dimension", w.OnDimensionChanged)
listen("day", w.OnDayChanged)
listen("biome", w.OnBiomeChanged)
listen("health", p.OnHealthChanged)
listen("armor", p.OnArmorChanged)
listen("absorption", p.OnAbsorptionChanged)
listen("hunger", p.OnHungerChanged)
listen("saturation", p.OnSaturationChanged)
listen("xp", p.OnXPChanged)
listen("game", p.OnGamemodeChanged)
listen("block", watch)
slow:Once(function(before, after)
  assert(before.State.rotation == "2" and after.State.rotation == "3")
  slowCount = (slowCount or 0) + 1
end)
waitTicks(2)
local info = w.GetInfo()
assert(info.FPS == 60 and info.Time == 6000 and info.Day == 1 and info.Light == 14 and info.PlayerCount == 1)
assert(info.Singleplayer == false and info.IsThundering == false)
info.Dimension = "modified"
waitTicks(14)
for _, s in ipairs(subscriptions) do s:Disconnect() end
finished = true
]=])
assert(not next(changes) and worldReads == 0 and playerReads == 0)
online = true
send("join")
tick(2)
assert(worldReads == 3 and not next(changes))
block.State.rotation = "3"
block.Light = 12
world.raining, world.thundering = true, true
world.day, world.biome = 3, "minecraft:desert"
tick(2)
assert(slowCount == 1 and #changes.block == 1 and changes.block[1][2].State.rotation == "3")
changes.block[1][2].State.rotation = "mutated by callback"
assert(changes.biome[1][1] == "minecraft:plains" and changes.day[1][2] == 3)
assert(changes.weather[1][1] == false and changes.weather[1][4] == true)
tick()
assert(playerReads == 1 and #changes.block == 1)
player.health, player.maxHealth, player.armor, player.absorption = 18, 24, 4, 2
player.food, player.saturation, player.xpLevel, player.xpProgress, player.gamemode = 19, 0, 5, 0, "creative"
world.raining, world.thundering = false, false
block.SignText.Back[1] = "changed"
tick()
block.RedstonePower = 5
tick()
block.State.rotation = nil
tick()
block.Fluid = "minecraft:water"
tick()
block.id = "minecraft:water"
tick()
assert(#changes.block == 6 and changes.block[2][1].SignText.Back[1] == "B" and slowCount == 1)
assert(changes.weather[2][4] == false and playerReads == 2)
assert(changes.health[1][1] == 20 and changes.health[1][4] == 24 and changes.armor[1][2] == 4)
assert(changes.absorption[1][2] == 2 and changes.hunger[1][2] == 19 and changes.saturation[1][2] == 0)
assert(changes.xp[1][1] == 4 and changes.xp[1][4] == 0 and changes.game[1][2] == "creative")
online = false
tick()
world.dimension, block.id, online = "minecraft:the_nether", "minecraft:air", true
tick()
assert(changes.dimension[1][1] == "minecraft:overworld" and #changes.block == 6)
send("leave")
world.dimension, block.id, player.health = "minecraft:overworld", "minecraft:dirt", 20
send("join")
tick(4)
assert(finished and #changes.dimension == 1 and #changes.block == 6 and #changes.health == 1 and not send("busy"))
local w, p, b = worldReads, playerReads, blockReads
tick(20)
assert(w == worldReads and p == playerReads and b == blockReads)
