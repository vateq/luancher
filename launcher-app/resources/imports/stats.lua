-- stats.lua (library): counts what you do: play time, distance, blocks mined and placed, hits, kills, deaths,
-- damage taken, jumps and items gained. For this session and for all time (kept between runs).
--   local Stats = require("stats")
--   Stats.Start()                         -- start counting (the other functions start it too)
--   print(Stats.Get().BlocksMined)        -- this session;  Stats.GetTotal() = all time
--   Stats.ShowSidebar()                   -- your own sidebar with the numbers; Stats.HideSidebar()
--   Stats.OnChange:Connect(function(name, value) end)
--   Stats.Add("Diamonds", 1)              -- your own counters work everywhere too
--   Stats.Reset()   Stats.ResetTotal()   Stats.Format(seconds) -> "1:02:03"
-- Built from Services: EventService (OnBreak, OnPlace, OnAttack, OnDeath, OnDamage, OnJump), ItemService
-- (OnItemAmountChange), PlayerService, EntityService, RunService and StorageService.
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
  s = math.floor(s or 0)
  return ("%d:%02d:%02d"):format(math.floor(s / 3600), math.floor(s % 3600 / 60), s % 60)
end

-- Kills: an entity you hit that dies (or vanishes with no health) within 3 seconds, close to you.
local recentHits = {}

-- Stats.Start(): starts counting. Called by every other function that needs it, so you rarely call it yourself.
function Stats.Start()
  if started then return end
  started = true
  loadTotal()
  for _, n in ipairs(NAMES) do session[n] = session[n] or 0 end

  E.OnBreak:Connect(function(block)
    if not block then return end
    local x, y, z = block.X, block.Y, block.Z
    spawn(function()   -- OnBreak fires when breaking starts: count it when the block is really gone
      for _ = 1, 200 do
        wait(0.05)
        local b = Services.Blocks.GetBlock(x, y, z)
        if b and b.Air then Stats.Add("BlocksMined") return end
        if not Services.UserInputService.IsMouseButtonPressed(Enum.UserInputType.MouseButton1) then
          wait(0.1)
          b = Services.Blocks.GetBlock(x, y, z)
          if b and b.Air then Stats.Add("BlocksMined") end
          return
        end
      end
    end)
  end)
  E.OnPlace:Connect(function(block)
    if not block then return end
    local x, y, z = block.X, block.Y, block.Z
    run.Delay(0.15, function()
      local b = Services.Blocks.GetBlock(x, y, z)
      if b and not b.Air then Stats.Add("BlocksPlaced") end
    end)
  end)
  E.OnAttack:Connect(function(entity)
    Stats.Add("Hits")
    if entity and entity.Id then recentHits[entity.Id] = { Entity = entity, Time = os.clock() } end
  end)
  E.OnDeath:Connect(function() Stats.Add("Deaths") end)
  E.OnDamage:Connect(function(amount) if type(amount) == "number" and amount > 0 then Stats.Add("DamageTaken", amount) end end)
  E.OnJump:Connect(function() Stats.Add("Jumps") end)
  if Services.ItemService.OnItemAmountChange then
    Services.ItemService.OnItemAmountChange:Connect(function(old, new)
      if new > old and Services.UserInputService.GetOpenScreen() == nil then Stats.Add("ItemsGained", new - old) end
    end)
  end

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
            local alive = h.Entity:Refresh()
            local health = alive and h.Entity.Health or 0
            if (not alive or (health or 1) <= 0) and h.Entity:DistanceTo(pos) < 12 then
              recentHits[id] = nil
              Stats.Add("Kills")
            end
          end
        end
      else
        last = nil
      end
      sinceSave = sinceSave + 1
      if sinceSave >= 120 then sinceSave = 0 saveTotal() end   -- every 30 seconds
    end
  end)
  if run.WorldLeft then run.WorldLeft:Connect(saveTotal) end
end

-- Stats.ShowSidebar(options?): your own sidebar with the session numbers, updated every second.
-- Options: {Title = "Session", Total = false (all-time numbers instead), Lines = {"PlayTime", "BlocksMined", ...}}.
local sidebarOn = false
function Stats.ShowSidebar(opts)
  opts = opts or {}
  Stats.Start()
  if sidebarOn then sidebarOn = false wait(1.1) end
  sidebarOn = true
  local lines = opts.Lines or { "PlayTime", "Distance", "BlocksMined", "BlocksPlaced", "Kills", "Deaths" }
  local labels = { PlayTime = "Time", Distance = "Distance", BlocksMined = "Mined", BlocksPlaced = "Placed",
    Hits = "Hits", Kills = "Kills", Deaths = "Deaths", DamageTaken = "Damage taken", Jumps = "Jumps",
    ItemsGained = "Items" }
  spawn(function()
    while sidebarOn do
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
      wait(1)
    end
  end)
end

function Stats.HideSidebar()
  sidebarOn = false
  Services.SidebarService.Clear()
end

-- Stats.Save(): writes the all-time numbers now (it also happens every 30 seconds and when you leave a world).
Stats.Save = saveTotal

return Stats
