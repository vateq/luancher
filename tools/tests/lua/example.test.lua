local items = {}
for i = 1, 41 do items[i] = { slot = i, empty = true } end
local target = { x = 1, y = 64, z = 2, id = "minecraft:lever", State = { powered = "false" }, RedstonePower = 0 }
native("invItems", function() return table.deepclone(items) end)
native("invIsOpen", function() return false end)
native("blockTarget", function() return table.deepclone(target) end)
native("blockGet", function() return table.deepclone(target) end)
boot(read("launcher-app/resources/scripts/watch_changes.lua"))
tick()
items[1] = { slot = 1, name = "Stone", id = "minecraft:stone", count = 3 }
target.State.powered, target.RedstonePower = "true", 15
player.health = 16
tick(5)
world.dimension = "minecraft:the_end"
tick()
assert(send("busy"))
local output = table.concat(logs, "\n")
assert(output:find("Dimension%s+minecraft:overworld%s+%->%s+minecraft:the_end"), output)
assert(output:find("Player slot%s+1.-Stone%s+3"), output)
assert(output:find("power%s+15"), output)
assert(output:find("Health%s+20%s+%->%s+16"), output)
