-- Create toggles and hold-to-zoom bindings.
-- Example
--   local Keys = require("quickkeys")
--   local function toggle(on) print("Toggle", on) end
--   Keys.Toggle(Enum.KeyCode.G, toggle)
--   Keys.Zoom(Enum.KeyCode.C, 3)
--   print("G toggles a message, hold C to zoom")

local Keys = {}

local binds = Services.BindService
local ps, cam, run = Services.PlayerService, Services.CameraService, Services.RunService

local function note(name, on) Services.ActionBarService.Show(name .. ": " .. (on and "§aon" or "§coff")) end

local function create(caller, opts)
  local ok, bind = pcall(binds.CreateBind, opts)
  assert(ok, "Keys." .. caller .. ": " .. tostring(bind))
  return bind
end
-- Keep independent custom toggles. Reinstalling the same preset on the same key replaces its old bind.
local presets = setmetatable({}, {__mode="k"})
local function preset(name, fn, ...)
  local ok, bind = pcall(fn, ...)
  assert(ok, "Keys." .. name .. ": " .. tostring(bind))
  for old, kind in pairs(presets) do
    if kind == name and old.Key == bind.Key then old:Delete() presets[old] = nil end
  end
  presets[bind] = name
  return bind
end

-- Toggle(key, fn(on), name?): a key that switches something on and off; fn gets true / false.
function Keys.Toggle(key, fn, name)
  assert(name == nil or type(name) == "string", "Keys.Toggle: expected a name")
  assert(type(fn) == "function", "Keys.Toggle: expected a function")
  local on, revision = false, 0
  local function flip(bind)
    -- Trigger() also calls bindstart directly. Keep Active in sync for disable and delete.
    on = not on
    bind.Active = on
    revision = revision + 1
    local current = revision
    local ok, err = pcall(fn, on)
    -- A yielding callback may finish after another press or after the bind was removed.
    if current == revision and bind.Enabled then
      if not ok then on = not on bind.Active = on
      elseif name then note(name, on) end
    end
    if not ok then error(err, 0) end
  end
  return create("Toggle", {
    bind = key, bindtype = Enum.BindType.Toggle,
    bindstart = flip, bindend = flip,
  })
end

function Keys.ToggleSneak(key)
  return preset("ToggleSneak", Keys.Toggle, key or Enum.KeyCode.LeftControl, function(on) Services.ActionService.Sneak(on) end, "Sneak")
end

function Keys.ToggleSprint(key)
  local conn
  return preset("ToggleSprint", Keys.Toggle, key or Enum.KeyCode.V, function(on)
    if conn then conn:Disconnect() conn = nil end
    if on then conn = run.Heartbeat:Connect(function()
      if run.IsInGame() and Services.UserInputService.IsKeyDown(Enum.KeyCode.W) then ps.Sprint(true) end
    end) end
  end, "Sprint")
end

local autoConn
function Keys.AutoSprint(on)
  assert(on == nil or type(on) == "boolean", "Keys.AutoSprint: expected a boolean")
  if autoConn then autoConn:Disconnect() autoConn = nil end
  if on == false then return end
  autoConn = run.Heartbeat:Connect(function()
    if run.IsInGame() and Services.UserInputService.IsKeyDown(Enum.KeyCode.W) and ps.GetHunger() > 6 then ps.Sprint(true) end
  end)
end

-- Zoom(key, amount?): hold the key to zoom in (default 4x).
function Keys.Zoom(key, amount)
  assert(amount == nil or type(amount) == "number" and amount > 0 and amount < math.huge,
    "Keys.Zoom: expected a positive amount")
  local z = amount or 4
  return preset("Zoom", binds.CreateBind, {
    bind = key or Enum.KeyCode.C, bindtype = Enum.BindType.Hold,
    bindstart = function() cam.SetZoom(z) end,
    bindend = function() cam.SetZoom(1) end,
  })
end

function Keys.Fullbright(key)
  return preset("Fullbright", Keys.Toggle, key or Enum.KeyCode.B, function(on) Services.RenderService.SetFullbright(on) end, "Fullbright")
end

return Keys
