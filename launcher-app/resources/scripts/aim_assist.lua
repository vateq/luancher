-- aim_assist.lua: while you hold the right mouse button with a sword in hand, your player silently turns to the nearest player within RANGE blocks.
-- The camera does not move (others and the server see your head turn; in F5 you see it too).
-- Every tick it checks again, so it switches to whoever is nearest. Let go of the button to stop.

local KEY = Enum.UserInputType.MouseButton2   -- the button to hold (right mouse button; or e.g. Enum.KeyCode.R)
local RANGE = 5                -- blocks
local SPEED = 0                -- degrees per tick; 0 = instant, 25 = smooth

local Players, Camera = Services.Players, Services.CameraService
local current                  -- the Id of the player we look at now

local function holdingSword()
  local it = Services.ItemService.GetHeldItem()
  return it ~= nil and not it.Empty and (it.Id or ""):match("_sword$") ~= nil
end

local function stop()
  if current then Camera.ClearSilentLook() end
  current = nil
end

Services.BindService.CreateBind({
  bind = KEY,
  bindtype = Enum.BindType.Hold,
  name = "Aim assist",
  whileactive = function()
    local target = holdingSword() and Players.GetNearestPlayer(RANGE)
    if not target then stop() return end
    if target.Id ~= current then
      current = target.Id
      Camera.SilentLookAt(target, nil, SPEED)   -- follows the player while it moves
    end
  end,
  bindend = stop,
})

print("Aim assist: hold right click with a sword to look at the nearest player within " .. RANGE .. " blocks")
