-- g_build_clicker.lua: G turns everything on / off.
--   Fast place: holding right click places blocks every tick (no 4-tick wait).
--   Edge sneak: crouches by itself when you stand over the edge of a block, so you can bridge backwards.
--   Autoclicker: while you hold the left mouse button, it hits what you look at at a random 9-14 CPS.
-- Clear (End) turns it all off.
local ps, uis, es, blocks, run =
  Services.PlayerService, Services.UserInputService, Services.EntityService, Services.Blocks, Services.RunService

local MIN_CPS, MAX_CPS = 9, 14
local on = false
local sneaking = false     -- crouch set by this script (a crouch you hold yourself is left alone)
local clickAcc, cps = 0, MIN_CPS

local function say(text) Services.ChatService.ActionBar(text) end

local function setSneak(v)
  if v ~= sneaking then sneaking = v ps.Sneak(v) end
end

local function toggle()
  on = not on
  ps.SetFastPlace(on)
  if not on then setSneak(false) end
  say(on and "§aBuild + clicker: ON" or "§cBuild + clicker: OFF")
end

Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = toggle })

-- Edge sneak: the block under the middle of your feet is air while you stand on the ground = over the edge.
local function edgeCheck()
  if not ps.IsOnGround() then setSneak(false) return end
  local p = game.LocalPlayer.Position
  local below = blocks.GetBlock(math.floor(p.X), math.floor(p.Y - 0.5), math.floor(p.Z))
  setSneak(below == nil or below.Air == true)
end

-- Autoclicker: one hit every 1/cps seconds; cps is picked again after each hit, so the rhythm is not even.
local function clicker()
  if not uis.IsMouseButtonPressed(1) or uis.GetOpenScreen() then clickAcc = 0 return end
  clickAcc = clickAcc + cps / 20
  if clickAcc < 1 then return end
  clickAcc = clickAcc - 1
  cps = MIN_CPS + math.random() * (MAX_CPS - MIN_CPS)
  local target = es.GetTarget()
  -- Only living things and vehicles: hitting an item or XP orb would get you kicked.
  local t = target and target.TypeName
  if t == "Player" or t == "Monster" or t == "Animal" or t == "Vehicle" then es.Attack(target) end
end

run.Heartbeat:Connect(function()
  if not on then return end
  edgeCheck()
  clicker()
end)

say("Build + clicker loaded: press G")
