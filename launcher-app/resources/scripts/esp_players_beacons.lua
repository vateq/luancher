-- esp_players_beacons.lua: ESP for every player and every beacon block around you (needs the "ESP Library" addon).
-- Players: box, tracer, name, health and distance. Beacons: box, tracer and a label, up to 128 blocks away.
-- B turns the beacon ESP on / off, P the player ESP. Clear (End) removes everything.
local ok, ESP = pcall(require, "esplib")
if not ok then
  error("This script needs the ESP Library addon. Open the launcher, go to Addons and install \"ESP Library\".", 0)
end

local players = ESP.new({
  Boxes = true, Tracers = true, Names = true, Health = true, Distance = true, MaxDistance = 128,
  Filter = function(e) return e.TypeName == "Player" end,
}):Start()

local beacons = ESP.Blocks({
  Blocks = { Enum.Blocks.Beacon },
  Boxes = true, Tracers = true, Labels = true, Distance = true,
  MaxDistance = 128,
  Color = Color3.fromRGB(80, 220, 255),
}):Start()

local function say(text) Services.ChatService.ActionBar(text) end
say("ESP: players + beacons (P / B toggle)")

Services.BindService.CreateBind({ bind = Enum.KeyCode.B, bindstart = function()
  if beacons.running then beacons:Stop() say("Beacon ESP: off") else beacons:Start() say("Beacon ESP: on (" .. beacons:Count() .. ")") end
end })
Services.BindService.CreateBind({ bind = Enum.KeyCode.P, bindstart = function()
  if players.running then players:Stop() say("Player ESP: off") else players:Start() say("Player ESP: on (" .. players:Count() .. ")") end
end })
