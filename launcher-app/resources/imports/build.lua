-- Plan block structures, count materials and build them from inventory.
-- Example
--   local Build = require("build")
--   local start = Vector3.new(0, 0, 0)
--   local hut = Build.Box(start, Vector3.new(4, 3, 4), "minecraft:glass", { Hollow = true })
--   print("Blocks", #hut)
--   print("Materials", Build.Materials(hut))

-- Structures are lists of {X, Y, Z, Block} relative to the origin. Run places the lowest layer first.
local blocks, items, ps, cam, store = Services.Blocks, Services.ItemService, Services.PlayerService,
  Services.CameraService, Services.StorageService
local Build = {}

local busy, cancel = false, false
local digging
local progress = { Placed = 0, Skipped = 0, Total = 0, Missing = {} }
local REACH = 4.3

local function floor3(v) return Vector3.new(math.floor(v.X), math.floor(v.Y), math.floor(v.Z)) end
local function finite(n) return type(n) == "number" and math.abs(n) < math.huge end
local function size(n, caller)
  assert(finite(n) and n >= 1 and n % 1 == 0, caller .. ": expected positive whole dimensions")
end
local function point(v, caller)
  -- Preserve the existing shorthand for X alone and omitted axes.
  if finite(v) then return Vector3.new(v, 0, 0) end
  if type(v) == "table" then
    local x, y, z = v.X or v[1], v.Y or v[2], v.Z or v[3]
    if (x or y or z) and finite(x or 0) and finite(y or 0) and finite(z or 0) then
      return Vector3.new(x or 0, y or 0, z or 0)
    end
  end
  error(caller .. ": expected a Vector3 or coordinates", 3)
end
local function structure(list, caller)
  assert(type(list) == "table", caller .. ": expected a structure")
  for i, b in ipairs(list) do
    assert(type(b) == "table" and finite(b.X) and finite(b.Y) and finite(b.Z) and b.Block,
      caller .. ": invalid block at index " .. i)
  end
end
local function idOf(b, caller)
  if type(b) == "table" then b = b.Value or b.Id end
  assert(type(b) == "string" and b ~= "", (caller or "Build") .. ": expected a block ID or Enum.Blocks item")
  if not b:find(":") then b = "minecraft:" .. b:lower():gsub(" ", "_") end
  return b
end

-- ------------------------------------------------------------------ shapes

-- Build.Box(from, to, block, {Hollow = true, Open = true}): a filled box, a hollow one, or only walls (Open: no floor
-- and no roof).
function Build.Box(from, to, block, opts)
  assert(opts == nil or type(opts) == "table", "Build.Box: expected an options table")
  block = idOf(block, "Build.Box")
  opts = opts or {}
  from, to = point(from, "Build.Box"), point(to, "Build.Box")
  local x1, x2 = math.min(from.X, to.X), math.max(from.X, to.X)
  local y1, y2 = math.min(from.Y, to.Y), math.max(from.Y, to.Y)
  local z1, z2 = math.min(from.Z, to.Z), math.max(from.Z, to.Z)
  local list = {}
  for y = y1, y2 do
    for x = x1, x2 do
      for z = z1, z2 do
        local edge = x == x1 or x == x2 or z == z1 or z == z2
        local cap = y == y1 or y == y2
        local keep = true
        if opts.Open then keep = edge
        elseif opts.Hollow then keep = edge or cap end
        if keep then list[#list + 1] = { X = x, Y = y, Z = z, Block = block } end
      end
    end
  end
  return list
end

-- Build.Floor(width, length, block): a flat floor at Y 0.
function Build.Floor(w, l, block)
  size(w, "Build.Floor")
  size(l, "Build.Floor")
  return Build.Box(Vector3.new(0, 0, 0), Vector3.new(w - 1, 0, l - 1), idOf(block, "Build.Floor"))
end

-- Build.Walls(width, length, height, block): four walls, no floor and no roof.
function Build.Walls(w, l, h, block)
  size(w, "Build.Walls")
  size(l, "Build.Walls")
  size(h, "Build.Walls")
  block = idOf(block, "Build.Walls")
  return Build.Box(Vector3.new(0, 0, 0), Vector3.new(w - 1, h - 1, l - 1), block, { Open = true })
end

-- Build.Line(from, to, block): a straight line of blocks (also diagonal).
function Build.Line(from, to, block)
  block = idOf(block, "Build.Line")
  from, to = point(from, "Build.Line"), point(to, "Build.Line")
  local d = to - from
  local n = math.max(math.abs(d.X), math.abs(d.Y), math.abs(d.Z))
  local list, seen = {}, {}
  for i = 0, n do
    local t = n == 0 and 0 or i / n
    local p = floor3(from + d * t + Vector3.new(0.5, 0.5, 0.5))
    local k = p.X .. "," .. p.Y .. "," .. p.Z
    if not seen[k] then seen[k] = true list[#list + 1] = { X = p.X, Y = p.Y, Z = p.Z, Block = block } end
  end
  return list
end

-- Build.Cylinder(radius, height, block, {Hollow = true}): a round tower around X 0, Z 0.
function Build.Cylinder(r, h, block, opts)
  assert(finite(r) and r >= 0, "Build.Cylinder: expected a non-negative radius")
  size(h, "Build.Cylinder")
  assert(opts == nil or type(opts) == "table", "Build.Cylinder: expected an options table")
  block = idOf(block, "Build.Cylinder")
  opts = opts or {}
  local list = {}
  for y = 0, h - 1 do
    for x = -r, r do
      for z = -r, r do
        local d = math.sqrt(x * x + z * z)
        if d <= r + 0.5 and (not opts.Hollow or d > r - 0.5) then
          list[#list + 1] = { X = x, Y = y, Z = z, Block = block }
        end
      end
    end
  end
  return list
end

-- Build.Sphere(radius, block, {Hollow = true}): a ball around 0, 0, 0.
function Build.Sphere(r, block, opts)
  assert(finite(r) and r >= 0, "Build.Sphere: expected a non-negative radius")
  assert(opts == nil or type(opts) == "table", "Build.Sphere: expected an options table")
  block = idOf(block, "Build.Sphere")
  opts = opts or {}
  local list = {}
  for y = -r, r do
    for x = -r, r do
      for z = -r, r do
        local d = math.sqrt(x * x + y * y + z * z)
        if d <= r + 0.5 and (not opts.Hollow or d > r - 0.5) then
          list[#list + 1] = { X = x, Y = y, Z = z, Block = block }
        end
      end
    end
  end
  return list
end

-- Build.Merge(a, b, ...): one structure from several; later ones win where they overlap.
function Build.Merge(...)
  local at, out = {}, {}
  for i = 1, select("#", ...) do
    local list = select(i, ...)
    structure(list, "Build.Merge")
    for _, b in ipairs(list) do
      local k = b.X .. "," .. b.Y .. "," .. b.Z
      if at[k] then out[at[k]] = b else out[#out + 1] = b at[k] = #out end
    end
  end
  return out
end

-- Build.Shift(list, offset): the same structure moved by offset.
function Build.Shift(list, off)
  structure(list, "Build.Shift")
  off = point(off, "Build.Shift")
  local out = {}
  for i, b in ipairs(list) do out[i] = { X = b.X + off.X, Y = b.Y + off.Y, Z = b.Z + off.Z, Block = b.Block } end
  return out
end

-- Build.Rotate(list, quarterTurns): turned around the Y axis by 90 degrees per quarter turn.
function Build.Rotate(list, q)
  structure(list, "Build.Rotate")
  assert(q == nil or finite(q) and q % 1 == 0, "Build.Rotate: expected whole quarter turns")
  q = (q or 1) % 4
  local out = {}
  for i, b in ipairs(list) do
    local x, z = b.X, b.Z
    for _ = 1, q do x, z = -z, x end
    out[i] = { X = x, Y = b.Y, Z = z, Block = b.Block }
  end
  return out
end

-- ------------------------------------------------------------------ copy, save, load

-- Build.Copy(from, to, {Air = false}): reads the blocks of a region of the world (loaded chunks) as a structure,
-- relative to the lower corner. Air is left out unless Air = true.
function Build.Copy(from, to, opts)
  assert(opts == nil or type(opts) == "table", "Build.Copy: expected an options table")
  opts = opts or {}
  from, to = floor3(point(from, "Build.Copy")), floor3(point(to, "Build.Copy"))
  local x1, y1, z1 = math.min(from.X, to.X), math.min(from.Y, to.Y), math.min(from.Z, to.Z)
  local x2, y2, z2 = math.max(from.X, to.X), math.max(from.Y, to.Y), math.max(from.Z, to.Z)
  local list = {}
  for y = y1, y2 do
    for x = x1, x2 do
      for z = z1, z2 do
        local b = blocks.GetBlock(x, y, z)
        if b and (opts.Air or not b.Air) then
          list[#list + 1] = { X = x - x1, Y = y - y1, Z = z - z1, Block = b.Id }
        end
      end
    end
  end
  return list
end

local function storageKey(name, caller)
  assert((type(name) == "string" and name ~= "") or finite(name), caller .. ": expected a structure name")
  return "build:" .. name
end
-- Build.Save(name, list) / Build.Load(name) / Build.List(): structures kept between runs (StorageService).
function Build.Save(name, list)
  structure(list, "Build.Save")
  store.Set(storageKey(name, "Build.Save"), list)
end
function Build.Load(name) return store.Get(storageKey(name, "Build.Load"), nil) end
function Build.Delete(name) store.Delete(storageKey(name, "Build.Delete")) end
function Build.List()
  local out = {}
  for _, k in ipairs(store.Keys()) do
    local n = tostring(k):match("^build:(.+)$")
    if n then out[#out + 1] = n end
  end
  table.sort(out)
  return out
end

-- Build.Materials(list): how many of each block the structure needs, {["minecraft:stone"] = 40, ...}.
function Build.Materials(list)
  structure(list, "Build.Materials")
  local need = {}
  for _, b in ipairs(list) do need[b.Block] = (need[b.Block] or 0) + 1 end
  return need
end

-- Build.Missing(list): what you do not have enough of: {["minecraft:glass"] = 12}, or nil when you have it all.
function Build.Missing(list)
  structure(list, "Build.Missing")
  local miss
  for id, n in pairs(Build.Materials(list)) do
    local have = items.CountItem({ Id = id }) or 0
    if have < n then miss = miss or {} miss[id] = n - have end
  end
  return miss
end

-- ------------------------------------------------------------------ placing

local pathing
local function walkNear(pos)
  if pathing == nil then
    local ok, m = pcall(require, "pathing")
    pathing = ok and m or false
  end
  if not pathing then return false end
  return pathing.Goto(pos, REACH - 1)
end

local function eyes() return ps.GetPosition() + Vector3.new(0, 1.62, 0) end

-- inside the player: placing there would fail
local function blocksPlayer(p)
  local me = ps.GetBlockPosition()
  return p.X == me.X and p.Z == me.Z and (p.Y == me.Y or p.Y == me.Y + 1)
end

local function placeOne(p, id, opts)
  local cur = blocks.GetBlock(p.X, p.Y, p.Z)
  if cur and cur.Id == id then return "done" end
  if not cur then return "blocked" end
  if not cur.Air and not opts.Replace then
    return "blocked"   -- keep the existing block and count it as skipped
  end
  local itemId = (opts.Items and opts.Items[id]) or id
  local query = type(itemId) == "string" and { Id = idOf(itemId) } or itemId
  if not items.HasItem(query) then
    progress.Missing[itemId] = (progress.Missing[itemId] or 0) + 1
    return "missing"
  end
  local center = Vector3.new(p.X + 0.5, p.Y + 0.5, p.Z + 0.5)
  if (center - eyes()).Magnitude > REACH then
    if opts.Walk == false or not walkNear(center) then return "far" end
    if (center - eyes()).Magnitude > REACH then return "far" end
  end
  if blocksPlayer(p) then return "later" end
  if cancel or not ps.InGame() then return "blocked" end
  if not cur.Air then
    digging = cur
    local broken = cur:Break(5)
    digging = nil
    if not broken or cancel then return "blocked" end
    waitTicks(1)
    if cancel or not ps.InGame() then return "blocked" end
    local after = blocks.GetBlock(p)
    if not after or not after.Air then return "blocked" end
  end
  local selected = items.SelectItem(query)
  if cancel or not selected then return "fail" end
  if opts.Look ~= false then
    cam.SilentLookAt(center, 0.4)
    local n = 0
    while cam.IsSilentTurning() and n < 10 do wait(0.05) n = n + 1 end
  end
  if cancel or not ps.InGame() then return "fail" end
  local before = blocks.GetBlock(p)
  if not before or not before.Air then return "blocked" end
  blocks.PlaceBlock(p, { Airplace = opts.Airplace ~= false, Offhand = selected.Slot == 41 })
  wait(opts.Delay or 0.1)
  local now = blocks.GetBlock(p.X, p.Y, p.Z)
  return (now and now.Id == id) and "placed" or "fail"
end

local function options(opts, caller)
  if opts == nil then return end
  assert(type(opts) == "table", caller .. ": expected an options table")
  assert(opts.Delay == nil or finite(opts.Delay) and opts.Delay >= 0, caller .. ": expected a non-negative Delay")
  assert(opts.Items == nil or type(opts.Items) == "table", caller .. ": expected an Items table")
  assert(opts.OnBlock == nil or type(opts.OnBlock) == "function", caller .. ": expected an OnBlock function")
end

-- Build.Run(origin, list, options?): builds it and waits until it is done. Returns true when every block is in place,
-- false and the progress table otherwise. Options: {Delay = 0.1 (seconds between blocks), Walk = true (use the
-- pathing library to get closer), Look = true (turn the player, the camera stays), Airplace = true, Replace = false
-- (break other blocks in the way), Items = {[blockId] = itemId} (when the item has another name),
-- OnBlock = function(placed, total)}.
function Build.Run(origin, list, opts)
  options(opts, "Build.Run")
  if busy then return false, "already building" end
  structure(list, "Build.Run")
  opts = opts or {}
  origin = floor3(point(origin, "Build.Run"))
  if not ps.InGame() then return false, "Join a world before building" end
  progress = { Placed = 0, Skipped = 0, Total = #list, Missing = {} }
  local todo = {}
  for _, b in ipairs(list) do
    todo[#todo + 1] = { P = Vector3.new(origin.X + b.X, origin.Y + b.Y, origin.Z + b.Z), Id = idOf(b.Block, "Build.Run") }
  end
  busy, cancel = true, false
  local function invalidate() cancel, digging = true, nil end
  local left = Services.RunService.WorldLeft:Connect(invalidate)
  local death = ps.OnDeath:Connect(invalidate)
  local respawn = Services.ServerService.Respawned:Connect(invalidate)
  local ok, err = pcall(function()
    for _ = 1, 3 do   -- blocks that could not go in yet (no support, in the way) get two more tries
      if #todo == 0 or cancel then break end
      local me = ps.GetPosition()
      table.sort(todo, function(a, b)
        if a.P.Y ~= b.P.Y then return a.P.Y < b.P.Y end
        return (a.P - me).Magnitude < (b.P - me).Magnitude
      end)
      local again = {}
      local i = 1
      while i <= #todo and not cancel do
        local t = todo[i]
        local r = placeOne(t.P, t.Id, opts)
        if r == "placed" or r == "done" then
          progress.Placed = progress.Placed + 1
          if opts.OnBlock then pcall(opts.OnBlock, progress.Placed, progress.Total) end
        elseif r == "later" or r == "fail" or r == "far" then
          again[#again + 1] = t
        else
          progress.Skipped = progress.Skipped + 1
        end
        i = i + 1
        if not ps.InGame() then cancel = true end
      end
      for remaining = i, #todo do again[#again + 1] = todo[remaining] end
      todo = again
      if #todo > 0 and not cancel and opts.Walk ~= false then
        -- step out of the way of blocks we stand in
        for _, t in ipairs(todo) do if blocksPlayer(t.P) then Services.ActionService.MoveBackward(0.4) wait(0.5) break end end
      end
    end
    progress.Skipped = progress.Skipped + #todo
  end)
  left:Disconnect()
  death:Disconnect()
  respawn:Disconnect()
  if digging then Build.Stop() end
  busy = false
  cam.ClearSilentLook()
  if not ok then return false, err end
  return not cancel and progress.Placed == progress.Total, progress
end

-- Build.Start(origin, list, options?): the same as Run, without waiting (runs in the background).
function Build.Start(origin, list, opts)
  structure(list, "Build.Start")
  origin = point(origin, "Build.Start")
  options(opts, "Build.Start")
  spawn(function() Build.Run(origin, list, opts) end)
end

function Build.Stop()
  cancel = true
  if digging and ps.InGame() then pcall(digging.PacketMineAbort, digging) end
  digging = nil
end
function Build.IsBusy() return busy end
-- Build.GetProgress(): {Placed, Skipped, Total, Missing = {[itemId] = count}}
function Build.GetProgress() return progress end

-- Build.Preview(origin, list, seconds?, color?): outlines every block of the structure for a while (BillboardService
-- is not needed: it uses block highlights).
function Build.Preview(origin, list, seconds, color)
  assert(seconds == nil or finite(seconds) and seconds >= 0, "Build.Preview: expected a non-negative duration")
  structure(list, "Build.Preview")
  origin = floor3(point(origin, "Build.Preview"))
  local shown = {}
  for _, b in ipairs(list) do
    local blk = blocks.GetBlock(origin.X + b.X, origin.Y + b.Y, origin.Z + b.Z)
    if blk and blk.Highlight then blk:Highlight(color or Color3.fromRGB(91, 140, 255)) shown[#shown + 1] = blk end
  end
  Services.RunService.Delay(seconds or 5, function() for _, blk in ipairs(shown) do if blk.Unhighlight then blk:Unhighlight() end end end)
  return #shown
end

-- Build.RegisterCommands(): /build box <w> <h> <l> <block> [hollow], /build copy <x1 y1 z1 x2 y2 z2> <name>,
-- /build paste <name>, /build list, /build stop. Things are built in front of you.
function Build.RegisterCommands()
  local chat = Services.ChatService
  local function say(t) Services.NotificationService.Notify({ title = "Build", text = t }) end
  local function front()
    local p = ps.GetBlockPosition()
    local yaw = cam.GetRotation()
    local r = math.rad(yaw)
    return p + Vector3.new(math.floor(-math.sin(r) * 2 + 0.5), 0, math.floor(math.cos(r) * 2 + 0.5))
  end
  local function finish(ok, pr)
    if ok then say("Done: " .. pr.Placed .. " blocks") return end
    if type(pr) ~= "table" then say(tostring(pr)) return end
    local miss = {}
    for id, n in pairs(pr.Missing) do miss[#miss + 1] = n .. " " .. id:gsub("^minecraft:", "") end
    say(("Placed %d of %d%s"):format(pr.Placed, pr.Total, #miss > 0 and (", missing " .. table.concat(miss, ", ")) or ""))
  end
  chat.CreateCommand("build", function(args)
    local sub = args[1]
    if sub == "box" then
      local w, h, l = tonumber(args[2]) or 3, tonumber(args[3]) or 3, tonumber(args[4]) or 3
      local list = Build.Box(Vector3.new(0, 0, 0), Vector3.new(w - 1, h - 1, l - 1), args[5] or "cobblestone", { Hollow = args[6] == "hollow" })
      spawn(function() finish(Build.Run(front(), list)) end)
    elseif sub == "copy" then
      local n = {}
      for i = 2, 7 do n[#n + 1] = tonumber(args[i]) end
      if #n < 6 or not args[8] then say("/build copy x1 y1 z1 x2 y2 z2 name") return end
      local list = Build.Copy(Vector3.new(n[1], n[2], n[3]), Vector3.new(n[4], n[5], n[6]))
      Build.Save(args[8], list)
      say("Saved " .. #list .. " blocks as " .. args[8])
    elseif sub == "paste" then
      local list = args[2] and Build.Load(args[2])
      if not list then say("No structure called " .. tostring(args[2])) return end
      spawn(function() finish(Build.Run(front(), list)) end)
    elseif sub == "list" then
      local names = Build.List()
      say(#names > 0 and table.concat(names, ", ") or "Nothing saved yet")
    elseif sub == "stop" then
      Build.Stop()
      say("Stopped")
    else
      say("/build box w h l block [hollow] | copy x1 y1 z1 x2 y2 z2 name | paste name | list | stop")
    end
  end, "Build structures")
end

return Build
