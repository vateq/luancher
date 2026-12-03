-- quickkeys.lua (library): common key helpers in one line each.
--
--   local Keys = require("quickkeys")
--   Keys.ToggleSneak(Enum.KeyCode.LeftControl)   -- press to start sneaking, press again to stop
--   Keys.AutoSprint()                            -- always sprint while walking forward
--   Keys.Zoom(Enum.KeyCode.C, 4)                 -- hold C to zoom in 4x (scroll while holding changes it)
--   Keys.Fullbright(Enum.KeyCode.B)              -- B turns fullbright on and off
--   Keys.Toggle(Enum.KeyCode.G, function(on) Services.PlayerService.SetFly(on) end, "Fly")
local Keys = {}

local binds = Services.BindService
local ps, cam, run = Services.PlayerService, Services.CameraService, Services.RunService

local function note(name, on) Services.ActionBarService.Show(name .. ": " .. (on and "§aon" or "§coff")) end

-- Toggle(key, fn(on), name?): a key that switches something on and off; fn gets true / false.
function Keys.Toggle(key, fn, name)
  local on = false
  return binds.CreateBind({
    bind = key, bindtype = Enum.BindType.Press,
    bindstart = function()
      on = not on
      fn(on)
      if name then note(name, on) end
    end,
  })
end

function Keys.ToggleSneak(key)
  return Keys.Toggle(key or Enum.KeyCode.LeftControl, function(on) Services.ActionService.Sneak(on) end, "Sneak")
end

function Keys.ToggleSprint(key)
  local conn
  return Keys.Toggle(key or Enum.KeyCode.V, function(on)
    if conn then conn:Disconnect() conn = nil end
    if on then conn = run.Heartbeat:Connect(function()
      if Services.UserInputService.IsKeyDown(Enum.KeyCode.W) then ps.Sprint(true) end
    end) end
  end, "Sprint")
end

local autoConn
function Keys.AutoSprint(on)
  if autoConn then autoConn:Disconnect() autoConn = nil end
  if on == false then return end
  autoConn = run.Heartbeat:Connect(function()
    if run.IsInGame() and Services.UserInputService.IsKeyDown(Enum.KeyCode.W) and ps.GetHunger() > 6 then ps.Sprint(true) end
  end)
end

-- Zoom(key, amount?): hold the key to zoom in (default 4x). Scrolling while zooming changes the amount.
function Keys.Zoom(key, amount)
  local z = amount or 4
  return binds.CreateBind({
    bind = key or Enum.KeyCode.C, bindtype = Enum.BindType.Hold,
    bindstart = function() cam.SetZoom(z) end,
    bindend = function() cam.SetZoom(1) end,
  })
end

function Keys.Fullbright(key)
  return Keys.Toggle(key or Enum.KeyCode.B, function(on) Services.RenderService.SetFullbright(on) end, "Fullbright")
end

return Keys
