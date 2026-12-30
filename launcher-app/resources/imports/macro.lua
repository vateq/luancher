-- Review saved recordings or record a new sequence.
-- Example
--   local Macro = require("macro")
--   local names = Macro.List()
--   print("Saved recordings", #names)
--   for _, name in ipairs(names) do print(name) end
--   print("Recording", Macro.IsRecording())

local uis, cam, items, run, store = Services.UserInputService, Services.CameraService, Services.ItemService,
  Services.RunService, Services.StorageService
local Macro = {}

local recording, playing, cancel = nil, false, false
local conns = {}
local ignored = {}
-- Explicit exclusions persist. Shortcut exclusions follow their live binds through SetKey and Delete.
local shortcuts = setmetatable({}, {__mode="k"})
local function excluded(key)
  if ignored[key] then return true end
  for bind in pairs(shortcuts) do
    if bind.Enabled and bind.Key == key then return true end
  end
  return false
end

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
  local keys = {}
  for i = 1, select("#", ...) do
    local k = select(i, ...)
    if type(k) == "string" then
      local ok, e = pcall(function() return Enum.KeyCode[k] end)
      k = ok and e or k:lower()
    end
    if type(k) == "table" then k = k.Value end
    assert(type(k) == "string" and k ~= "", "Macro.Ignore: expected key names or KeyCode values")
    keys[i] = k
  end
  for _, k in ipairs(keys) do ignored[k] = true end
end

-- Macro.Record(options?): starts recording. Options: {Look = true (record where you look), Slot = true (record the
-- hotbar slot), InMenus = false (include input in in-game screens when true)}. Time pauses outside a world.
function Macro.Record(opts)
  assert(opts == nil or type(opts) == "table", "Macro.Record: expected an options table")
  if recording then return false end
  opts = opts or {}
  recording = { Version = 1, Events = {}, Ticks = 0 }
  local rec, down = recording, {}
  local function add(e) e.T = rec.Ticks rec.Events[#rec.Events + 1] = e end
  local function menuOpen() return uis.GetOpenScreen() ~= nil and not opts.InMenus end
  conns[#conns + 1] = uis.InputBegan:Connect(function(input)
    local k = keyName(input)
    if excluded(k) or not Services.PlayerService.InGame() or menuOpen() then return end
    down[k] = true
    add({ K = k, D = true })
  end)
  conns[#conns + 1] = uis.InputEnded:Connect(function(input)
    local k = keyName(input)
    if not down[k] then return end
    down[k] = nil
    add({ K = k, D = false })
  end)
  local lastYaw, lastPitch, lastSlot
  local function pause()
    -- Do not carry a held input across a disconnect, even if its release never reaches the client.
    for k in pairs(down) do add({ K = k, D = false }); down[k] = nil end
    lastYaw, lastPitch, lastSlot = nil, nil, nil
  end
  conns[#conns + 1] = run.WorldLeft:Connect(pause)
  conns[#conns + 1] = run.Heartbeat:Connect(function()
    if not Services.PlayerService.InGame() then pause(); return end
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
function Macro.Length(m)
  assert(m == nil or type(m) == "table" and type(m.Ticks) == "number", "Macro.Length: expected a recording")
  return (m and m.Ticks or 0) / 20
end

-- Macro.Play(macro or name, options?): plays it back and waits until it ends. Options: {Loop = false, Times = 1,
-- Speed = 1 (2 = twice as fast), Look = true (turn the camera like when recorded), RelativeLook = false (turns are
-- added to where you look now instead of the exact angles), OnLoop = function(n)}. Returns false when stopped.
-- Repeating requires a positive duration. Each loop lasts at least one client tick.
-- Example: Macro.Play(Macro.Load("route"), {Speed=2, Times=3})
function Macro.Play(m, opts)
  if type(m) == "string" then m = Macro.Load(m) end
  assert(type(m) == "table" and type(m.Events) == "table", "Macro.Play(macro): record one with Macro.Record / StopRecording or Macro.Load")
  if playing then return false end
  opts = opts or {}
  assert(type(opts) == "table", "Macro.Play: expected an options table")
  assert(opts.OnLoop == nil or type(opts.OnLoop) == "function", "Macro.Play: expected a function for OnLoop")
  assert(opts.Times == nil or type(opts.Times) == "number" and opts.Times % 1 == 0 and opts.Times >= 0,
    "Macro.Play: expected a non-negative integer Times")
  for i, event in ipairs(m.Events) do
    assert(type(event) == "table" and type(event.T) == "number" and event.T >= 0 and event.T < math.huge,
      "Macro.Play: invalid event time at index " .. i)
  end
  local speed = tonumber(opts.Speed or 1)
  assert(speed and speed == speed and math.abs(speed) < math.huge, "Macro.Play: Speed must be finite")
  speed = math.max(0.05, speed)
  local times = opts.Loop and math.huge or (opts.Times or 1)
  assert(type(m.Ticks) == "number" and m.Ticks >= 0 and m.Ticks < math.huge, "Macro.Play: invalid duration")
  assert(m.Ticks > 0 or times <= 1, "Macro.Play: record at least one tick before repeating")
  local duration = m.Ticks
  playing, cancel = true, false
  local held = {}
  local ok, err = pcall(function()
    local n, carry = 0, 0
    while n < times and not cancel do
      if not Services.PlayerService.InGame() then cancel = true; break end
      n = n + 1
      if opts.OnLoop then pcall(opts.OnLoop, n) end
      if cancel or not Services.PlayerService.InGame() then cancel = true; break end
      local baseYaw, basePitch
      if opts.RelativeLook and opts.Look ~= false then baseYaw, basePitch = cam.GetRotation() end
      local firstYaw, firstPitch
      local i, start = 1, ticks()
      local events = m.Events
      -- Sample the recording clock once per client tick. Several events can be due together.
      while not cancel do
        if not Services.PlayerService.InGame() then cancel = true; break end
        local tick = carry + (ticks() - start) * speed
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
        if tick >= duration and i > #events then
          -- Preserve fractional progress across repetitions without starting several loops in one tick.
          carry = tick < 2 * duration and tick - duration or 0
          break
        end
        waitTicks(1)
      end
      for k in pairs(held) do uis.Release(k) end
      held = {}
    end
  end)
  -- Cleanup may itself fail. Release the other keys and retry only unfinished releases once.
  for attempt = 1, 2 do
    for k in pairs(held) do
      local released, why = pcall(uis.Release, k)
      if released then held[k] = nil
      elseif attempt == 2 and ok then ok, err = false, why end
    end
  end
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
  assert(type(name) == "string" and name ~= "", "Macro.Bind: expected a name")
  assert(playOpts == nil or type(playOpts) == "table", "Macro.Bind: expected an options table")
  local binds = Services.BindService
  local function say(t) Services.NotificationService.Notify({ title = "Macro", text = t }) end
  local ok, record = pcall(binds.CreateBind, { bind = recordKey, name = "Macro record", bindstart = function()
    if Macro.IsRecording() then
      local m = Macro.StopRecording()
      Macro.Save(name, m)
      say(("Saved \"%s\": %.1f s, %d events"):format(name, m.Seconds, #m.Events))
    elseif not Macro.IsPlaying() then
      Macro.Record()
      say("Recording... press again to stop")
    end
  end })
  assert(ok, "Macro.Bind: " .. tostring(record))
  local valid, play = pcall(binds.CreateBind, { bind = playKey, name = "Macro play", bindstart = function()
    if Macro.IsPlaying() then Macro.Stop() say("Stopped") return end
    if Macro.IsRecording() then return end
    local m = Macro.Load(name)
    if not m then say("Record \"" .. name .. "\" first") return end
    say("Playing \"" .. name .. "\"")
    Macro.Start(m, playOpts)
  end })
  if not valid or play.Key == record.Key then
    record:Delete()
    if valid then play:Delete() end
    error("Macro.Bind: " .. (valid and "choose two distinct keys" or tostring(play)), 2)
  end
  local key = record.Key .. "/" .. play.Key
  for old, pair in pairs(shortcuts) do
    if pair == key then old:Delete() shortcuts[old] = nil end
  end
  shortcuts[record], shortcuts[play] = key, key
end

return Macro
