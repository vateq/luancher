-- macro.lua (library): record what you do (keys, mouse buttons, where you look, the hotbar slot) and play it back.
--   local Macro = require("macro")
--   Macro.Record()                      -- start recording; Macro.StopRecording() ends it and returns the macro
--   local m = Macro.StopRecording()
--   Macro.Play(m)                       -- plays it and waits; Macro.Play(m, {Loop = true}) until Macro.Stop()
--   Macro.Save("farm", m)  Macro.Load("farm")  Macro.List()  Macro.Delete("farm")
--   Macro.Bind(Enum.KeyCode.F6, Enum.KeyCode.F7, "farm")  -- F6 records / stops, F7 plays / stops (and saves as "farm")
-- Built only from Services: UserInputService (InputBegan / InputEnded and simulated buttons), CameraService,
-- ItemService, RunService.Heartbeat, StorageService and BindService.
local uis, cam, items, run, store = Services.UserInputService, Services.CameraService, Services.ItemService,
  Services.RunService, Services.StorageService
local Macro = {}

local recording, playing, cancel = nil, false, false
local conns = {}
local ignored = {}

local function keyName(input)
  local k = input.KeyCode
  if type(k) == "string" then return k end
  return k and k.Value or tostring(input.Name)
end

local function disconnectAll()
  for _, c in ipairs(conns) do c:Disconnect() end
  conns = {}
end

-- Macro.Ignore(key, ...): keys that are never recorded (for example the keys that start and stop recording).
function Macro.Ignore(...)
  for _, k in ipairs({ ... }) do
    if type(k) == "string" then
      local ok, e = pcall(function() return Enum.KeyCode[k] end)
      k = ok and e or k:lower()
    end
    ignored[type(k) == "string" and k or k.Value] = true
  end
end

-- Macro.Record(options?): starts recording. Options: {Look = true (record where you look), Slot = true (record the
-- hotbar slot), InMenus = false (also record keys typed while a menu or the chat is open)}.
function Macro.Record(opts)
  if recording then return false end
  opts = opts or {}
  recording = { Version = 1, Events = {}, Ticks = 0 }
  local rec = recording
  local function add(e) e.T = rec.Ticks rec.Events[#rec.Events + 1] = e end
  local function menuOpen() return uis.GetOpenScreen() ~= nil and not opts.InMenus end
  conns[#conns + 1] = uis.InputBegan:Connect(function(input)
    local k = keyName(input)
    if ignored[k] or menuOpen() then return end
    add({ K = k, D = true })
  end)
  conns[#conns + 1] = uis.InputEnded:Connect(function(input)
    local k = keyName(input)
    if ignored[k] then return end
    add({ K = k, D = false })
  end)
  local lastYaw, lastPitch, lastSlot
  conns[#conns + 1] = run.Heartbeat:Connect(function()
    rec.Ticks = rec.Ticks + 1
    if opts.Look ~= false then
      local yaw, pitch = cam.GetRotation()
      if lastYaw == nil or math.abs(yaw - lastYaw) > 0.01 or math.abs(pitch - lastPitch) > 0.01 then
        add({ Yaw = math.floor(yaw * 100 + 0.5) / 100, Pitch = math.floor(pitch * 100 + 0.5) / 100 })
        lastYaw, lastPitch = yaw, pitch
      end
    end
    if opts.Slot ~= false then
      local s = items.GetSelectedSlot()
      if s ~= lastSlot then add({ Slot = s }) lastSlot = s end
    end
  end)
  return true
end

function Macro.IsRecording() return recording ~= nil end

-- Macro.StopRecording(): ends the recording and returns the macro ({Events, Ticks}), or nil when not recording.
-- Keys still held at the end get their release, so playback never leaves a key down.
function Macro.StopRecording()
  local rec = recording
  if not rec then return nil end
  disconnectAll()
  recording = nil
  local down = {}
  for _, e in ipairs(rec.Events) do if e.K then down[e.K] = e.D or nil end end
  for k in pairs(down) do rec.Events[#rec.Events + 1] = { T = rec.Ticks, K = k, D = false } end
  rec.Seconds = rec.Ticks / 20
  return rec
end

-- Macro.Length(macro): how long it plays, in seconds.
function Macro.Length(m) return (m and m.Ticks or 0) / 20 end

-- Macro.Play(macro or name, options?): plays it back and waits until it ends. Options: {Loop = false, Times = 1,
-- Speed = 1 (2 = twice as fast), Look = true (turn the camera like when recorded), RelativeLook = false (turns are
-- added to where you look now instead of the exact angles), OnLoop = function(n)}. Returns false when stopped.
function Macro.Play(m, opts)
  if type(m) == "string" then m = Macro.Load(m) end
  assert(type(m) == "table" and m.Events, "Macro.Play(macro): record one with Macro.Record / StopRecording or Macro.Load")
  if playing then return false end
  opts = opts or {}
  playing, cancel = true, false
  local speed = math.max(0.05, opts.Speed or 1)
  local times = opts.Loop and math.huge or (opts.Times or 1)
  local held = {}
  local ok, err = pcall(function()
    local n = 0
    while n < times and not cancel do
      n = n + 1
      if opts.OnLoop then pcall(opts.OnLoop, n) end
      local baseYaw, basePitch = cam.GetRotation()
      local firstYaw, firstPitch
      local i, tick = 1, 0
      local events = m.Events
      while i <= #events and not cancel do
        while i <= #events and events[i].T <= tick do
          local e = events[i]
          if e.K then
            if e.D then uis.Hold(e.K) held[e.K] = true else uis.Release(e.K) held[e.K] = nil end
          elseif e.Yaw and opts.Look ~= false then
            if opts.RelativeLook then
              firstYaw, firstPitch = firstYaw or e.Yaw, firstPitch or e.Pitch
              cam.SetRotation(baseYaw + e.Yaw - firstYaw, math.max(-90, math.min(90, basePitch + e.Pitch - firstPitch)), 0)
            else
              cam.SetRotation(e.Yaw, e.Pitch, 0)
            end
          elseif e.Slot then
            items.SelectSlot(e.Slot)
          end
          i = i + 1
        end
        if i > #events then break end
        wait(0.05 / speed)
        tick = tick + 1
        if not Services.PlayerService.InGame() then cancel = true end
      end
      for k in pairs(held) do uis.Release(k) end
      held = {}
      if tick < m.Ticks and not cancel then wait((m.Ticks - tick) * 0.05 / speed) end
    end
  end)
  for k in pairs(held) do uis.Release(k) end
  playing = false
  if not ok then error(err, 0) end
  return not cancel
end

-- Macro.Start(macro or name, options?): Play without waiting.
function Macro.Start(m, opts) spawn(function() Macro.Play(m, opts) end) end
function Macro.Stop() cancel = true end
function Macro.IsPlaying() return playing end

-- Saved macros (StorageService, kept between runs).
function Macro.Save(name, m) store.Set("macro:" .. name, m) end
function Macro.Load(name) return store.Get("macro:" .. name, nil) end
function Macro.Delete(name) store.Delete("macro:" .. name) end
function Macro.List()
  local out = {}
  for _, k in ipairs(store.Keys()) do
    local n = tostring(k):match("^macro:(.+)$")
    if n then out[#out + 1] = n end
  end
  table.sort(out)
  return out
end

-- Macro.Bind(recordKey, playKey, name?, playOptions?): one key starts / stops recording (the macro is saved under
-- name, default "macro"), the other plays it / stops playing. Both keys are left out of the recording.
function Macro.Bind(recordKey, playKey, name, playOpts)
  name = name or "macro"
  Macro.Ignore(recordKey, playKey)
  local binds = Services.BindService
  local function say(t) Services.NotificationService.Notify({ title = "Macro", text = t }) end
  binds.CreateBind({ bind = recordKey, name = "Macro record", bindstart = function()
    if Macro.IsRecording() then
      local m = Macro.StopRecording()
      Macro.Save(name, m)
      say(("Saved \"%s\": %.1f s, %d events"):format(name, m.Seconds, #m.Events))
    elseif not Macro.IsPlaying() then
      Macro.Record()
      say("Recording... press again to stop")
    end
  end })
  binds.CreateBind({ bind = playKey, name = "Macro play", bindstart = function()
    if Macro.IsPlaying() then Macro.Stop() say("Stopped") return end
    if Macro.IsRecording() then return end
    local m = Macro.Load(name)
    if not m then say("Record \"" .. name .. "\" first") return end
    say("Playing \"" .. name .. "\"")
    Macro.Start(m, playOpts)
  end })
end

return Macro
