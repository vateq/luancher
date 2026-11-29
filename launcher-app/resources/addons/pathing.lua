-- pathing.lua (addon): Baritone-like movement on top of ActionService.Pathfind.
--   local Pathing = require("pathing")
--   Pathing.Goto(Vector3.new(100, 64, -20))          -- walk there (re-paths when stuck), returns true / false
--   Pathing.GotoBlock("minecraft:crafting_table")      -- walk next to the nearest block of that kind
--   Pathing.Follow(entityOrName, 3)                    -- follow at 3 blocks until Pathing.Stop()
--   Pathing.Mine("minecraft:iron_ore", 8)              -- find, walk to and mine 8 blocks (picks the best tool)
--   Pathing.Stop()   Pathing.IsBusy()   Pathing.SetOptions({sprint = true, human = true})
--   Pathing.RegisterCommands()                         -- chat: /goto x y z, /goto <block>, /follow <name>, /mine <block> [n], /stop
-- Turning is smooth (human camera) and only happens when the direction really changes, so it does not look robotic.
-- Only loaded chunks are searched. Avoids lava, fire, cactus, cobweb and magma (see ActionService.Pathfind).
local act, ps, cam, blocks, items, es = Services.ActionService, Services.PlayerService, Services.CameraService,
  Services.Blocks, Services.ItemService, Services.EntityService
local Pathing = {}

local opts = { sprint = true, human = true, turnSpeed = 2.2, stepTimeout = 3, retries = 4, maxNodes = 30000 }
local busy, cancel = false, false

function Pathing.SetOptions(o) for k, v in pairs(o) do opts[k] = v end end
function Pathing.IsBusy() return busy end
function Pathing.Stop()
  cancel = true
  act.StopMoving()
  act.StopJump()
  cam.StopTracking()
end

local function notify(t) Services.NotificationService.Notify({ title = "Pathing", text = t }) end
local function flatDist(a, b) local dx, dz = a.X - b.X, a.Z - b.Z return math.sqrt(dx * dx + dz * dz) end
local function angleDiff(a, b) return (a - b + 540) % 360 - 180 end

-- Walks one path. Aims a little ahead (two nodes) so corners are cut smoothly like a player would.
local function walk(path)
  for i = 2, #path do
    local node = path[i]
    local center = Vector3.new(node.X + 0.5, node.Y, node.Z + 0.5)
    local n = 0
    while true do
      if cancel or not ps.InGame() then return false end
      local pos = ps.GetPosition()
      if flatDist(pos, center) < 0.35 and math.abs(node.Y - pos.Y) < 1.1 then break end
      if n > opts.stepTimeout * 20 then return false end
      local ahead = path[math.min(i + 1, #path)]
      local aim = flatDist(pos, center) < 1.2 and Vector3.new(ahead.X + 0.5, ahead.Y, ahead.Z + 0.5) or center
      local yaw = math.deg(math.atan2(-(aim.X - pos.X), aim.Z - pos.Z))
      local curYaw, curPitch = cam.GetRotation()
      if math.abs(angleDiff(yaw, curYaw)) > 6 and not cam.IsMoving() then
        local pitch = math.max(-10, math.min(25, curPitch))
        cam.SetRotation(yaw, pitch, opts.human and { Human = true, Speed = opts.turnSpeed } or 0)
      end
      act.StartMoving("forward")
      act.Sprint(opts.sprint and math.abs(angleDiff(yaw, curYaw)) < 30)
      if node.Y > path[i - 1].Y + 0.5 or (ps.IsInWater() and node.Y >= math.floor(pos.Y)) then act.StartJump() else act.StopJump() end
      waitTicks(1)
      n = n + 1
    end
  end
  return true
end

local function finish() act.StopMoving() act.StopJump() act.Sprint(false) busy = false end

-- Goto(target, range?): target = Vector3, block or x, y, z. range = how close is close enough (default 0.5).
function Pathing.Goto(a, b, c, range)
  local goal
  if type(a) == "number" then goal = Vector3.new(a, b, c) else goal = a.Position or a; range = b end
  goal = Vector3.new(math.floor(goal.X), math.floor(goal.Y), math.floor(goal.Z))
  busy, cancel = true, false
  for _ = 0, opts.retries do
    if cancel then break end
    local path, reached = act.Pathfind(goal, { maxNodes = opts.maxNodes })
    local center = goal + Vector3.new(0.5, 0, 0.5)
    if #path < 2 then finish() return reached or ps.GetPosition():DistanceTo(center) <= (range or 1.5) end
    if walk(path) then
      local d = ps.GetPosition():DistanceTo(center)
      if reached or d <= (range or 1.5) then finish() return true end
    end
  end
  finish()
  return false
end

local function nearest(id, radius)
  local me = ps.GetPosition()
  local best, bestD
  for _, b in ipairs(blocks.FindBlocks(id, radius or 48, 256)) do
    local d = b:DistanceTo(me)
    if not bestD or d < bestD then best, bestD = b, d end
  end
  return best
end

function Pathing.GotoBlock(id, radius)
  local b = nearest(id, radius)
  if not b then return false, "no " .. tostring(id) .. " nearby" end
  return Pathing.Goto(b.Position, 2.5)
end

local function selectTool(block)
  local best, bestSpeed = nil, 1
  for _, it in items.GetItems() do
    if not it.Empty and it.Slot <= 36 then
      local speed, drops = items.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  if best and best.Slot ~= items.GetSelectedSlot() then best:Select() end
end

-- Mine(id, count, radius): mines the nearest blocks of that kind one by one.
function Pathing.Mine(id, count, radius)
  local mined = 0
  cancel = false
  while mined < (count or 1) and not cancel do
    local b = nearest(id, radius)
    if not b then break end
    if b:DistanceTo(ps.GetPosition() + Vector3.new(0, 1.6, 0)) > 4.3 then Pathing.Goto(b.Position, 3.5) end
    if cancel then break end
    b = blocks.GetBlock(b.Position)
    if b and not b.Air and b:DistanceTo(ps.GetPosition() + Vector3.new(0, 1.6, 0)) <= 4.6 then
      selectTool(b)
      cam.LookAt(b, { Human = true, Speed = 1.5 })
      if b:Break(8) then mined = mined + 1 end
    else
      wait(0.2)
    end
  end
  return mined
end

local function findEntity(who)
  if type(who) == "table" then return who end
  for _, e in es.GetEntities({ range = 64 }) do
    if e.Name and e.Name:lower() == tostring(who):lower() then return e end
  end
end

-- Follow(entity or player name, distance): keeps walking after it until Stop().
function Pathing.Follow(who, distance)
  distance = distance or 3
  cancel = false
  spawn(function()
    busy = true
    while not cancel do
      local e = findEntity(type(who) == "table" and who.Name or who)
      if not e then wait(0.5)
      elseif ps.GetPosition():DistanceTo(e.Position) > distance + 1 then
        local path = act.Pathfind(e.Position, { maxNodes = 8000 })
        if #path >= 2 then
          -- walk only the first part, then re-path to the moving target
          local part = {}
          for i = 1, math.min(#path, 6) do part[i] = path[i] end
          walk(part)
        else wait(0.25) end
      else
        act.StopMoving() act.StopJump()
        waitTicks(4)
      end
    end
    finish()
  end)
end

function Pathing.RegisterCommands()
  local chat = Services.ChatService
  chat.CreateCommand("goto", function(args)
    if #args >= 3 then
      local x, y, z = tonumber(args[1]), tonumber(args[2]), tonumber(args[3])
      if not (x and y and z) then return chat.Show("Usage: /goto x y z  or  /goto <block id>") end
      spawn(function() notify(Pathing.Goto(x, y, z) and "Arrived" or "Could not get there") end)
    elseif args[1] then
      local id = args[1]:find(":") and args[1] or ("minecraft:" .. args[1])
      spawn(function() local ok, err = Pathing.GotoBlock(id) notify(ok and "Arrived" or (err or "Could not get there")) end)
    else chat.Show("Usage: /goto x y z  or  /goto <block id>") end
  end, "Walk to coordinates or the nearest block")
  chat.CreateCommand("follow", function(args)
    if not args[1] then return chat.Show("Usage: /follow <name>") end
    Pathing.Follow(args[1], tonumber(args[2]) or 3)
    notify("Following " .. args[1] .. " (/stop to end)")
  end, "Follow a player or a mob")
  chat.CreateCommand("mine", function(args)
    if not args[1] then return chat.Show("Usage: /mine <block id> [count]") end
    local id = args[1]:find(":") and args[1] or ("minecraft:" .. args[1])
    spawn(function() notify("Mined " .. Pathing.Mine(id, tonumber(args[2]) or 8) .. "x " .. id) end)
  end, "Find and mine blocks")
  chat.CreateCommand("stop", function() Pathing.Stop() notify("Stopped") end, "Stop pathing")
end

return Pathing
