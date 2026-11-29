-- pathing_commands.lua: chat commands for the "pathing" addon (install it in the launcher: Addons tab).
--   /goto x y z     /goto diamond_ore     /follow <name>     /mine iron_ore 8     /stop
local ok, Pathing = pcall(require, "pathing")
if not ok then
  error("The pathing addon is not installed. Open the launcher, go to Addons and install \"Pathing\".", 0)
end
Pathing.RegisterCommands()
print("Pathing commands ready: /goto, /follow, /mine, /stop")
