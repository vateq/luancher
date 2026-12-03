-- speedrun.lua (library): a speedrun timer on the HUD with splits, that starts when you start moving.
--
--   local Run = require("speedrun")
--   Run.Start()                     -- the timer starts at your first move (or Run.Start({ Now = true }))
--   Run.Split("Nether")             -- remember the time of a part of the run
--   Run.AutoSplits()                -- splits by themselves: Nether, Fortress (blaze rod), Stronghold (End portal), End, Dragon
--   Run.Stop()                      -- stops and prints the splits; the best time is saved
--   Run.Reset()
local Run = {}

local hud, run, ps = Services.HudService, Services.RunService, Services.PlayerService
local store = Services.StorageService
local t0, stopped, splits, conn, waiting = nil, nil, {}, nil, false
local X, Y = 4, 90

local function fmt(s)
  s = math.max(0, s)
  return string.format("%d:%02d.%02d", math.floor(s / 60), math.floor(s % 60), math.floor((s % 1) * 100))
end
function Run.Format(s) return fmt(s) end

function Run.GetTime()
  if not t0 then return 0 end
  return (stopped or os.clock()) - t0
end

local function draw()
  local best = store.Get("speedrun_best")
  hud.SetText("speedrun_time", "§l" .. fmt(Run.GetTime()), X, Y, stopped and Color3.fromRGB(255, 210, 90) or Color3.fromRGB(61, 220, 132))
  for i, s in ipairs(splits) do hud.SetText("speedrun_split" .. i, s.Name .. "  " .. fmt(s.Time), X, Y + i * 10, Color3.fromRGB(200, 205, 215)) end
  if best then hud.SetText("speedrun_best", "Best " .. fmt(best), X, Y + (#splits + 1) * 10, Color3.fromRGB(150, 158, 175)) end
end

-- Start(opts?): opts.Now = true starts at once; otherwise at the first step. opts.X, opts.Y place the timer (default 4, 90).
function Run.Start(opts)
  Run.Reset()
  opts = opts or {}
  X, Y = opts.X or 4, opts.Y or 90
  local startPos = run.IsInGame() and ps.GetPosition() or nil
  waiting = not opts.Now
  if opts.Now then t0 = os.clock() end
  conn = run.Heartbeat:Connect(function()
    if waiting and run.IsInGame() then
      local p = ps.GetPosition()
      if not startPos then startPos = p end
      if (p - startPos).Magnitude > 0.2 then waiting = false t0 = os.clock() end
    end
    draw()
  end)
end

function Run.Split(name)
  if not t0 then return end
  splits[#splits + 1] = { Name = name or ("Split " .. (#splits + 1)), Time = Run.GetTime() }
end

function Run.Stop()
  if not t0 or stopped then return end
  stopped = os.clock()
  local t = Run.GetTime()
  local best = store.Get("speedrun_best")
  if not best or t < best then store.Set("speedrun_best", t) Services.ChatService.Show("§6New best time: " .. fmt(t)) end
  for _, s in ipairs(splits) do Services.ChatService.Show(s.Name .. ": " .. fmt(s.Time)) end
  Services.ChatService.Show("§aFinal time: " .. fmt(t))
  draw()
end

function Run.Reset()
  if conn then conn:Disconnect() conn = nil end
  for i = 1, #splits + 1 do hud.Remove("speedrun_split" .. i) end
  hud.Remove("speedrun_time") hud.Remove("speedrun_best")
  t0, stopped, splits, waiting = nil, nil, {}, false
end

-- AutoSplits(): splits when you reach the Nether, get a blaze rod, find the End portal, enter the End and kill the dragon.
function Run.AutoSplits()
  local done = {}
  local function once(name) if not done[name] then done[name] = true Run.Split(name) end end
  local n = 0
  run.Heartbeat:Connect(function()
    n = n + 1
    if n % 10 ~= 0 or not t0 or stopped or not run.IsInGame() then return end
    local dim = tostring(game.World.Dimension)
    if dim == "minecraft:the_nether" then once("Nether") end
    if dim == "minecraft:the_end" then once("End") end
    if Services.ItemService.HasItem("minecraft:blaze_rod") then once("Blaze rod") end
    if not done.Stronghold and #Services.Blocks.FindBlocks("minecraft:end_portal_frame", 16) > 0 then once("Stronghold") end
    if dim == "minecraft:the_end" and done.End and not done.Dragon then
      local dragon = false
      for _, e in ipairs(Services.EntityService.GetEntities({ range = 256 })) do if e.Type == "minecraft:ender_dragon" then dragon = true end end
      if not dragon and n > 200 then once("Dragon") Run.Stop() end
    end
  end)
end

return Run
