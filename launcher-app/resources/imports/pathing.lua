-- Find routes and register optional walking and mining commands.
-- Example
--   local Path = require("pathing")
--   Path.SetOptions({ sprint = false })
--   Path.RegisterCommands()
--   print("Use /goto x y z to walk")
--   print("Use /stop to cancel")

local act, ps, cam, blocks, items, es = Services.ActionService, Services.PlayerService, Services.CameraService,
  Services.Blocks, Services.ItemService, Services.EntityService
local Pathing = {}

local opts = { sprint = true, human = true, turnSpeed = 2.2, stepTimeout = 3, retries = 4, maxNodes = 30000 }
local busy, cancel, generation = false, false, 0

local digging
local function cancelDig()
  if digging and ps.InGame() then pcall(digging.PacketMineAbort, digging) end
  digging = nil
end
local function release()
  cancelDig()
  act.StopMoving("forward")
  act.StopJump()
  act.Sprint(false)
end

-- A sleeping walk must not resume or release a newer walk's controls.
local function active(id)
  return id == generation and not cancel and ps.InGame() and ps.GetHealth() ~= 0
end
local function run(fn)
  if busy then release() end
  generation = generation + 1
  busy, cancel = true, false
  local id = generation
  local listeners = {}
  local function invalidate()
    if id == generation then cancel, digging = true, nil end
  end
  local ok, result = pcall(function()
    -- A disconnect and join or an instant respawn can both happen between two wakeups.
    listeners[1] = Services.RunService.WorldLeft:Connect(invalidate)
    listeners[2] = Services.ServerService.Respawned:Connect(invalidate)
    listeners[3] = ps.OnDeath:Connect(invalidate)
    return fn(id)
  end)
  for _, listener in ipairs(listeners) do listener:Disconnect() end
  if generation == id then
    busy = false
    release()
  end
  if not ok then error(result, 0) end
  return result
end

local function positive(v) return type(v) == "number" and v > 0 and v < math.huge end
function Pathing.SetOptions(o)
  assert(type(o) == "table", "Pathing.SetOptions: expected an options table")
  for k, v in pairs(o) do
    if k == "retries" then
      assert(type(v) == "number" and v % 1 == 0 and v >= 0, "Pathing.SetOptions: invalid retries")
    elseif k == "turnSpeed" or k == "stepTimeout" or k == "maxNodes" then
      assert(positive(v), "Pathing.SetOptions: invalid " .. k)
    elseif k == "sprint" or k == "human" then
      assert(type(v) == "boolean", "Pathing.SetOptions: expected a boolean " .. k)
    end
  end
  for k, v in pairs(o) do opts[k] = v end
end
function Pathing.IsBusy() return busy end
function Pathing.Stop()
  cancelDig()
  generation = generation + 1
  busy, cancel = false, true
  act.StopMoving()
  act.StopJump()
  act.Sprint(false)
  cam.StopTracking()
end

local function notify(t) Services.NotificationService.Notify({ title = "Pathing", text = t }) end
local function flatDist(a, b) local dx, dz = a.X - b.X, a.Z - b.Z return math.sqrt(dx * dx + dz * dz) end
local function angleDiff(a, b) return (a - b + 540) % 360 - 180 end

-- Walks one path. Aims a little ahead (two nodes) so corners are cut smoothly like a player would.
local function walk(path, id, target, distance)
  for i = 2, #path do
    local node = path[i]
    local center = Vector3.new(node.X + 0.5, node.Y, node.Z + 0.5)
    local n = 0
    while true do
      if not active(id) then return false end
      local pos = ps.GetPosition()
      if target then
        local fresh = es.GetEntity(target.Id)
        if not fresh or fresh.Alive == false or fresh.UUID ~= target.UUID
          or pos:DistanceTo(fresh.Position) <= distance + 1 then return false end
      end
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

local function route(goal, range, id)
  local center = goal + Vector3.new(0.5, 0, 0.5)
  for _ = 0, opts.retries do
    if not active(id) then break end
    local path, reached = act.Pathfind(goal, { maxNodes = opts.maxNodes })
    if #path < 2 then return reached or ps.GetPosition():DistanceTo(center) <= (range or 1.5) end
    if walk(path, id) and (reached or ps.GetPosition():DistanceTo(center) <= (range or 1.5)) then return true end
  end
  return false
end

-- Goto(target, range?): target = Vector3, block or x, y, z. range = how close is close enough (default 1.5).
function Pathing.Goto(a, b, c, range)
  local goal
  if type(a) == "number" then
    goal = {X=a, Y=b, Z=c}
  elseif type(a) == "table" then
    goal, range = a.Position or a, b
  end
  local function finite(n) return type(n) == "number" and math.abs(n) < math.huge end
  assert(type(goal) == "table" and finite(goal.X) and finite(goal.Y) and finite(goal.Z),
    "Pathing.Goto: expected a position or three coordinates")
  assert(range == nil or finite(range) and range >= 0, "Pathing.Goto: invalid range")
  if not ps.InGame() then return false end
  goal = Vector3.new(math.floor(goal.X), math.floor(goal.Y), math.floor(goal.Z))
  return run(function(id) return route(goal, range, id) end)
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
  assert(type(id) == "string" and id ~= "" or type(id) == "table", "Pathing.GotoBlock: expected a block ID")
  assert(radius == nil or positive(radius), "Pathing.GotoBlock: invalid radius")
  local b = nearest(id, radius)
  if not b then return false, "no " .. tostring(id) .. " nearby" end
  return Pathing.Goto(b.Position, 2.5)
end

local function selectTool(block)
  if ps.GetGamemode() == "creative" then return true end
  local best, bestSpeed = nil, block.RequiresTool and 0 or 1
  for _, it in items.GetItems() do
    if not it.Empty and it.Slot <= 36 then
      local speed, drops = items.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  if not best then return not block.RequiresTool end
  if best.Slot == items.GetSelectedSlot() then return true end
  if not best:Select() then return false end
  waitTicks(1) -- let the client sync the hotbar before the first START
  local held = ps.InGame() and items.GetHeldItem()
  return held and held.Id == best.Id and held.Key == best.Key
end

-- Mine(id, count, radius): mines the nearest blocks of that kind one by one.
function Pathing.Mine(id, count, radius)
  assert(type(id) == "string" and id ~= "" or type(id) == "table", "Pathing.Mine: expected a block ID")
  assert(radius == nil or positive(radius), "Pathing.Mine: invalid radius")
  assert(count == nil or type(count) == "number" and count >= 0 and count % 1 == 0, "Pathing.Mine: invalid count")
  if not ps.InGame() then return 0 end
  return run(function(token)
    local mined = 0
    while mined < (count or 1) and active(token) do
      local b = nearest(id, radius)
      if not b then break end
      if b:DistanceTo(ps.GetPosition() + Vector3.new(0, 1.6, 0)) > 4.3 then
        route(b.Position, 3.5, token)
        if not active(token) then break end
        release()
      end
      local expected = b.Id
      b = blocks.GetBlock(b.Position)
      if not b or b.Id ~= expected then break end
      if not b.Air and b:DistanceTo(ps.GetPosition() + Vector3.new(0, 1.6, 0)) <= 4.6 then
        if not selectTool(b) or not active(token) then break end
        cam.LookAt(b, { Human = true, Speed = 1.5 })
        if not active(token) then break end
        digging = b
        local done = b:Break(8)
        if generation == token then digging = nil end
        if not done or not active(token) then break end
        mined = mined + 1
        waitTicks(1)
      else
        break
      end
    end
    return mined
  end)
end

local function findEntity(who)
  if type(who) == "table" then
    if who.Id then
      local current = es.GetEntity(who.Id)
      if current and current.Alive ~= false and (not who.UUID or current.UUID == who.UUID) then return current end
      return nil
    end
    who = who.Name
  end
  local name = tostring(who):lower()
  for _, e in es.GetEntities({ range = 64 }) do
    if e.Alive ~= false and e.Name and e.Name:lower() == name then return e end
  end
end

-- Follow(entity or player name, distance?): wait for a lost target without moving. Stop on world exit.
function Pathing.Follow(who, distance)
  assert(type(who) == "string" and who ~= "" or type(who) == "table", "Pathing.Follow: expected a name or entity")
  assert(distance == nil or distance == 0 or positive(distance), "Pathing.Follow: invalid distance")
  distance = distance or 3
  spawn(run, function(id)
    while active(id) do
      local e = findEntity(who)
      local delay = 10
      if e then
        delay = 4
        if ps.GetPosition():DistanceTo(e.Position) > distance + 1 then
          local path = act.Pathfind(e.Position, { maxNodes = 8000 })
          delay = 5
          if #path >= 2 then
            local part = {}
            for i = 1, math.min(#path, 6) do part[i] = path[i] end
            -- Replan immediately after walking, but yield if every node was already reached.
            local start = ticks()
            if walk(part, id, e, distance) then delay = ticks() == start and 1 or 0 end
          end
        end
      end
      if not active(id) then break end
      if delay > 0 then
        release()
        for _ = 1, delay do
          waitTicks(1)
          if cancel or id ~= generation then return end
        end
      end
    end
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
