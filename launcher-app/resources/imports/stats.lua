-- Track session and lifetime counters and listen for changes.
-- Example
--   local Stats = require("stats")
--   Stats.Start()
--   Stats.OnChange:Connect(function(name, value)
--     if name == "Jumps" then print("Jumps", value) end
--   end)

local E, ps, run, store = Services.EventService, Services.PlayerService, Services.RunService, Services.StorageService
local Stats = {}

local NAMES = { "PlayTime", "Distance", "BlocksMined", "BlocksPlaced", "Hits", "Kills", "Deaths", "DamageTaken",
  "Jumps", "ItemsGained" }
local session, total = {}, nil
local started = false
local changed = Signal.new()

-- Stats.OnChange: fires (name, sessionValue) when a counter changes (PlayTime and Distance once a second).
Stats.OnChange = changed

local function loadTotal()
  if not total then
    total = store.Get("stats:total", {}) or {}
    for _, n in ipairs(NAMES) do total[n] = total[n] or 0 end
  end
  return total
end

local function fire(name)
  changed:Fire(name, session[name])
end

-- Stats.Add(name, amount?): adds to a counter (also your own names), for the session and the total.
function Stats.Add(name, amount)
  assert(type(name) == "string" and name ~= "", "Stats.Add: expected a counter name")
  assert(amount == nil or type(amount) == "number" and math.abs(amount) < math.huge, "Stats.Add: expected a finite amount")
  amount = amount or 1
  loadTotal()
  session[name] = (session[name] or 0) + amount
  total[name] = (total[name] or 0) + amount
  fire(name)
end

local function saveTotal() if total then store.Set("stats:total", total) end end

-- Stats.Get(): this session's counters. Distance in blocks, PlayTime and DamageTaken in seconds / health points.
function Stats.Get()
  local out = {}
  for k, v in pairs(session) do out[k] = v end
  return out
end

-- Stats.GetTotal(): every counter over all time.
function Stats.GetTotal()
  local out = {}
  for k, v in pairs(loadTotal()) do out[k] = v end
  return out
end

function Stats.Reset()
  for k in pairs(session) do session[k] = 0 end
end

function Stats.ResetTotal()
  total = nil
  store.Delete("stats:total")
  loadTotal()
end

-- Stats.Format(seconds): "h:mm:ss".
function Stats.Format(s)
  assert(s == nil or type(s) == "number" and math.abs(s) < math.huge, "Stats.Format: expected finite seconds")
  s = math.floor(s or 0)
  return ("%d:%02d:%02d"):format(math.floor(s / 3600), math.floor(s % 3600 / 60), s % 60)
end

-- Kills are estimates. Count an observed death close to you within three seconds of a hit.
local recentHits = {}

local function subscribe(connections)
  local function listen(signal, fn)
    connections[#connections+1] = signal:Connect(fn)
  end
  loadTotal()
  for _, n in ipairs(NAMES) do session[n] = session[n] or 0 end

  listen(E.OnBreak, function(block)
    if not block then return end
    local x, y, z = block.X, block.Y, block.Z
    spawn(function()   -- OnBreak fires when breaking starts: count it when the block is really gone
      for _ = 1, 200 do
        wait(0.05)
        if not run.IsInGame() then return end
        local b = Services.Blocks.GetBlock(x, y, z)
        if b and b.Air then Stats.Add("BlocksMined") return end
        if not Services.UserInputService.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) then
          wait(0.1)
          if not run.IsInGame() then return end
          b = Services.Blocks.GetBlock(x, y, z)
          if b and b.Air then Stats.Add("BlocksMined") end
          return
        end
      end
    end)
  end)
  listen(E.OnPlace, function(block)
    if not block then return end
    local x, y, z = block.X, block.Y, block.Z
    run.Delay(0.15, function()
      if not run.IsInGame() then return end
      local b = Services.Blocks.GetBlock(x, y, z)
      if b and not b.Air then Stats.Add("BlocksPlaced") end
    end)
  end)
  listen(E.OnAttack, function(entity)
    Stats.Add("Hits")
    if entity and entity.Id then recentHits[entity.Id] = { Entity = entity, UUID = entity.UUID, Time = os.clock() } end
  end)
  listen(E.OnDeath, function() Stats.Add("Deaths") end)
  listen(E.OnDamage, function(amount) if type(amount) == "number" and amount > 0 then Stats.Add("DamageTaken", amount) end end)
  listen(E.OnJump, function() Stats.Add("Jumps") end)
  if Services.ItemService.OnItemAmountChange then
    listen(Services.ItemService.OnItemAmountChange, function(old, new)
      if new > old and Services.UserInputService.GetOpenScreen() == nil then Stats.Add("ItemsGained", new - old) end
    end)
  end

  if run.WorldLeft then listen(run.WorldLeft, saveTotal) end
end

-- Stats.Start(): start counting once. Roll back partial subscriptions if a listener fails to register.
function Stats.Start()
  if started then return end
  local connections = {}
  local ok, err = pcall(subscribe, connections)
  if not ok then
    for _, c in ipairs(connections) do c:Disconnect() end
    error("Stats.Start: " .. tostring(err), 2)
  end
  started = true
  spawn(function()
    local last = nil
    local tick, sinceSave = 0, 0
    local secondDistance = 0
    while true do
      wait(0.25)
      if ps.InGame() then
        local pos = ps.GetPosition()
        if last then
          local dx, dz = pos.X - last.X, pos.Z - last.Z
          local d = math.sqrt(dx * dx + dz * dz)
          if d < 10 then secondDistance = secondDistance + d end   -- longer jumps are teleports
        end
        last = pos
        tick = tick + 1
        if tick % 4 == 0 then
          Stats.Add("PlayTime", 1)
          if secondDistance > 0 then Stats.Add("Distance", math.floor(secondDistance * 10 + 0.5) / 10) end
          secondDistance = 0
        end
        -- kills
        local now = os.clock()
        for id, h in pairs(recentHits) do
          if now - h.Time > 3 then
            recentHits[id] = nil
          else
            -- Losing track of an entity or reusing its numeric ID is not a confirmed death.
            if not h.Entity:Refresh() or h.Entity.UUID ~= h.UUID then
              recentHits[id] = nil
            elseif (h.Entity.Health or 1) <= 0 and h.Entity:DistanceTo(pos) < 12 then
              recentHits[id] = nil
              Stats.Add("Kills")
            end
          end
        end
      else
        last, tick, secondDistance, recentHits = nil, 0, 0, {}
      end
      sinceSave = sinceSave + 1
      if sinceSave >= 120 then sinceSave = 0 saveTotal() end   -- every 30 seconds
    end
  end)
end

-- Stats.ShowSidebar(options?): your own sidebar with the session numbers, updated every second.
-- Options: {Title = "Session", Total = false (all-time numbers instead), Lines = {"PlayTime", "BlocksMined", ...}}.
local sidebar
function Stats.ShowSidebar(opts)
  assert(opts == nil or type(opts) == "table", "Stats.ShowSidebar: expected an options table")
  opts = opts or {}
  assert(opts.Title == nil or type(opts.Title) == "string", "Stats.ShowSidebar: expected a title")
  assert(opts.Lines == nil or type(opts.Lines) == "table", "Stats.ShowSidebar: expected a list of counters")
  for _, name in ipairs(opts.Lines or {}) do
    assert(type(name) == "string" and name ~= "", "Stats.ShowSidebar: expected counter names")
  end
  Stats.Start()
  if sidebar then sidebar:Disconnect() end
  local lines = opts.Lines or { "PlayTime", "Distance", "BlocksMined", "BlocksPlaced", "Kills", "Deaths" }
  local labels = { PlayTime = "Time", Distance = "Distance", BlocksMined = "Mined", BlocksPlaced = "Placed",
    Hits = "Hits", Kills = "Kills", Deaths = "Deaths", DamageTaken = "Damage taken", Jumps = "Jumps",
    ItemsGained = "Items" }
  local nextUpdate = 0
  local function update()
    if not run.IsInGame() or ticks() < nextUpdate then return end
    nextUpdate = ticks() + 20
    local t = opts.Total and Stats.GetTotal() or session
    local out = {}
    for _, n in ipairs(lines) do
      local v = t[n] or 0
      if n == "PlayTime" then v = Stats.Format(v)
      elseif n == "Distance" then v = math.floor(v) .. " m"
      elseif n == "DamageTaken" then v = math.floor(v * 10 + 0.5) / 10 end
      out[#out + 1] = (labels[n] or n) .. ": §f" .. tostring(v)
    end
    Services.SidebarService.Set("§a" .. (opts.Title or (opts.Total and "All time" or "Session")), out)
  end
  sidebar = run.Heartbeat:Connect(update)
  update()
end

function Stats.HideSidebar()
  if sidebar then sidebar:Disconnect() sidebar = nil end
  Services.SidebarService.Clear()
end

-- Stats.Save(): writes the all-time numbers now (it also happens every 30 seconds and when you leave a world).
Stats.Save = saveTotal

return Stats
