-- Services: the Luancher API. Everything is reached as Services.<Name>.<Function>(...); the live game is the `game` tree.
-- Functions may also be called with a colon (Services.PlayerService:SetSpeed(2)); the service is ignored.
local I = ...
local native, connect, spawn, rawerror = I.native, I.connect, I.spawn, I.rawerror
local idOf, keyOf = I.idOf, I.keyOf
local floor, sqrt, max, min = math.floor, math.sqrt, math.max, math.min

local function check(cond, msg) if not cond then rawerror(msg, 3) end end

-- ---------------------------------------------------------------------------
-- Signal
local Signal = {}
Signal.__index = function(self, k) return I.bound(self, Signal[k]) end
-- new(onFirstConnect?): creates a signal. The optional initializer runs on its first connection.
function Signal.new(onFirstConnect)
  return setmetatable({ list = {}, onFirst = onFirstConnect }, Signal)
end
do
-- Subscribe fn and return a connection. Once listeners disconnect before the callback can fire again.
local function subscribe(self, fn, once)
  check(type(fn) == "function", "Connect: expected a function")
  local c, list = { Connected = true }, self.list
  local h = { fn = fn, c = c, once = once }
  function c.Disconnect()
    if not h.fn then return end
    c.Connected, h.fn = false, nil
    I.live.n = I.live.n - 1
    for i = #list, 1, -1 do
      if list[i] == h then table.remove(list, i); break end
    end
    if #list == 0 and self.onIdle then self.onIdle() end
  end
  c.disconnect = c.Disconnect
  list[#list + 1] = h
  I.live.n = I.live.n + 1
  -- onFirst runs once whenever it is armed, also after a service rearmed it with listeners still connected.
  local init = self.onFirst or (#list == 1 and self.onActive)
  if init then
    self.onFirst = nil
    local ok, err = pcall(init)
    if not ok then
      c.Disconnect()
      if not self.onActive then self.onFirst = init end
      rawerror(err, 2)
    end
  end
  return c
end
-- Connect(fn) returns a connection. Call connection:Disconnect() to release the listener.
function Signal:Connect(fn) return subscribe(self, fn, false) end
-- Once(fn) returns a connection that disconnects before the first call to fn.
function Signal:Once(fn) return subscribe(self, fn, true) end
end
-- Wait(timeout?) returns the next event's arguments, or no values after timeout seconds.
function Signal:Wait(timeout)
  check(coroutine.running(), "Signal.Wait: cannot wait in a synchronous hook")
  local limit = timeout and tonumber(timeout)
  check(not timeout or (limit and limit >= 0 and limit < math.huge), "Signal.Wait: expected a timeout in seconds")
  local result
  -- GLB waits end on stop, death or world exit without firing a false completion event.
  local version = self._animationVersion
  local current = version and native.inGame() and I.actionGuard(false)
  local c = self:Once(function(...) result = table.pack(...) end)
  local deadline = limit and ticks() + limit * 20
  while c.Connected and (not deadline or ticks() < deadline) do
    if version and (version ~= self._animationVersion or current and not current()) then break end
    waitTicks(1)
  end
  c:Disconnect()
  if result and (not version or version == self._animationVersion and (not current or current())) then
    return unpack(result, 1, result.n)
  end
end
-- Fire(...) passes all arguments to the current listeners, in connection order.
function Signal:Fire(...)
  local list = self.list
  if #list == 0 then return end
  -- Handlers can disconnect a later listener, add a new one or fire recursively.
  if #list > 1 then
    local snapshot = {}
    for i = 1, #list do snapshot[i] = list[i] end
    list = snapshot
  end
  for i = 1, #list do
    local h = list[i]
    local fn = h.fn
    if fn then
      if h.once then h.c.Disconnect() end
      if self.quiet then
        I.schedule(fn, true, ...)
      else
        spawn(fn, ...)
      end
    end
  end
end
-- DisconnectAll() removes all listeners. The signal can be used again.
function Signal:DisconnectAll()
  for i = #self.list, 1, -1 do self.list[i].c.Disconnect() end
end
-- HasConnections() returns true when at least one listener is connected.
function Signal:HasConnections() return #self.list > 0 end

-- Share a resource across a list of signals. Start on the first subscriber, release on the last.
function I.signalGroup(signals, start, stop)
  local active = 0
  local function acquire()
    active = active + 1
    if active == 1 then start() end
  end
  local function release()
    active = active - 1
    if active == 0 then stop() end
  end
  for _, signal in ipairs(signals) do
    signal.onActive, signal.onIdle = acquire, release
  end
end

-- Subscribe to an optional native target or menu sampler for exactly the lifetime of the signal's listeners.
function I.sampleSignal(signal, name)
  if not native.signalListen then return end
  signal.onActive = function() I.sample(name, true) end
  signal.onIdle = function() I.sample(name, false) end
end

-- Distinguish two sessions even when disconnect and reconnect are processed in the same tick.
I.session, I.respawn = 0, 0
-- A same-dimension respawn can replace the player between two ticks without a leave event.
connect("packetrespawn", function() I.respawn = I.respawn + 1 end)
-- Record the actual level and menu identities. Numeric menu IDs can repeat even within one connection.
function I.actionSnapshot(data)
  if data and native.actionContext then
    local level, menu = native.actionContext()
    rawset(data, "_levelToken", level)
    rawset(data, "_menuToken", menu)
    rawset(data, "_session", I.session)
  end
  return data
end
connect("leave", function() I.session = I.session + 1 end)
connect("join", function() I.session = I.session + 1 end)

-- Poll only while a signal has listeners. A fresh reader owns each subscription period.
function I.poll(signals, interval, reader, immediate, release)
  local connection
  I.signalGroup(signals, function()
    local poll = reader()
    local nextTick = ticks() + (immediate and interval or 1)
    connection = connect("tick", poll, interval, nextTick)
    if immediate then poll() end
  end, function()
    if connection then connection.disconnect(); connection = nil end
    if release then release() end
  end)
end
Signal.connect, Signal.once, Signal.wait, Signal.fire = Signal.Connect, Signal.Once, Signal.Wait, Signal.Fire
I.Signal = Signal
_G.Signal = Signal

-- ---------------------------------------------------------------------------
-- Vector3
local Vector3 = {}
Vector3.__index = function(v, k)
  if k == "Magnitude" then return sqrt(v.X * v.X + v.Y * v.Y + v.Z * v.Z) end
  if k == "Unit" then local m = sqrt(v.X * v.X + v.Y * v.Y + v.Z * v.Z); if m == 0 then return v end return Vector3.new(v.X / m, v.Y / m, v.Z / m) end
  if k == "x" then return v.X elseif k == "y" then return v.Y elseif k == "z" then return v.Z end
  return Vector3[k]
end
function Vector3.new(x, y, z) return setmetatable({ X = tonumber(x) or 0, Y = tonumber(y) or 0, Z = tonumber(z) or 0 }, Vector3) end
Vector3.__add = function(a, b) return Vector3.new(a.X + b.X, a.Y + b.Y, a.Z + b.Z) end
Vector3.__sub = function(a, b) return Vector3.new(a.X - b.X, a.Y - b.Y, a.Z - b.Z) end
Vector3.__mul = function(a, b)
  if type(a) == "number" then return Vector3.new(b.X * a, b.Y * a, b.Z * a) end
  if type(b) == "number" then return Vector3.new(a.X * b, a.Y * b, a.Z * b) end
  return Vector3.new(a.X * b.X, a.Y * b.Y, a.Z * b.Z)
end
Vector3.__div = function(a, b) return Vector3.new(a.X / b, a.Y / b, a.Z / b) end
Vector3.__unm = function(a) return Vector3.new(-a.X, -a.Y, -a.Z) end
Vector3.__eq = function(a, b) return a.X == b.X and a.Y == b.Y and a.Z == b.Z end
Vector3.__tostring = function(v) return string.format("%.2f, %.2f, %.2f", v.X, v.Y, v.Z) end
function Vector3:Dot(o) return self.X * o.X + self.Y * o.Y + self.Z * o.Z end
function Vector3:Cross(o) return Vector3.new(self.Y * o.Z - self.Z * o.Y, self.Z * o.X - self.X * o.Z, self.X * o.Y - self.Y * o.X) end
function Vector3:Lerp(o, t) return self + (o - self) * t end
function Vector3:DistanceTo(o) return (self - o).Magnitude end
function Vector3:Floor() return Vector3.new(floor(self.X), floor(self.Y), floor(self.Z)) end
Vector3.zero = Vector3.new(0, 0, 0)
_G.Vector3 = Vector3
I.isVector3 = function(v) return getmetatable(v) == Vector3 end

-- Accepts (Vector3), (x, y, z), (block/entity object) and returns x, y, z.
local function xyz(a, b, c, what)
  if type(a) == "number" and type(b) == "number" and type(c) == "number" then return a, b, c end
  if type(a) == "table" then
    local p = a.X and a or a.x and a or a.Position
    if type(p) == "table" then
      local x, y, z = p.X or p.x, p.Y or p.y, p.Z or p.z
      if type(x) == "number" and type(y) == "number" and type(z) == "number" then return x, y, z end
    end
  end
  rawerror((what or "position") .. ": expected a Vector3 or x, y, z", 3)
end

local function color3int(c, default)
  if c == nil then return default end
  if type(c) == "number" then return c end
  if type(c) == "table" and c.R then return floor(c.R * 255 + 0.5) * 65536 + floor(c.G * 255 + 0.5) * 256 + floor(c.B * 255 + 0.5) end
  rawerror("expected a Color3", 3)
end
I.color3int = color3int

-- Services table; each service tolerates both "." and ":" calls.
-- Bind a service function to its receiver without adding a nil to a zero-argument call.
function I.withoutSelf(obj, fn)
  return function(...)
    if rawequal((...), obj) then return fn(select(2, ...)) end
    return fn(...)
  end
end
Services = {}
-- Read one field of a native snapshot, preserving false values. The snapshot requires a live world.
function I.worldField(read, key)
  if not native.inGame() then return nil end
  return read()[key]
end
local function service(name, t)
  for k, fn in pairs(t) do
    if type(fn) == "function" then
      t[k] = I.withoutSelf(t, fn)
    end
  end
  t.ClassName = name
  Services[name] = t
  return t
end
I.service = service

-- ---------------------------------------------------------------------------
-- Objects for blocks and entities
-- Methods work with both obj:Method() and obj.Method() (as in Services.Blocks.GetDeleted()[1].UnDelete()).
local function bound(obj, fn)
  if type(fn) ~= "function" then return fn end
  return function(...)
    if rawequal((...), obj) then return fn(...) end
    return fn(obj, ...)
  end
end
I.bound = bound

-- Extra data fields (Size, Armor, State, Velocity...) come straight from Java with uppercase keys.
-- Tables with X, Y, Z become Vector3 (also inside other tables), once per object.
local function vecify(v)
  if type(v) ~= "table" or getmetatable(v) then return v end
  if type(v.X) == "number" and type(v.Y) == "number" and type(v.Z) == "number" and next(v, nil) ~= nil then
    local n = 0
    for _ in pairs(v) do n = n + 1 end
    if n == 3 then return Vector3.new(v.X, v.Y, v.Z) end
  end
  for k, x in pairs(v) do if type(x) == "table" then v[k] = vecify(x) end end
  return v
end
local function extra(obj, d, k)
  if type(k) ~= "string" then return nil end
  local v = d[k]
  if v == nil then return nil end
  if type(v) == "table" then
    local done = rawget(obj, "_v")
    if not done then done = {}; rawset(obj, "_v", done) end
    if not done[k] then v = vecify(v); d[k] = v; done[k] = true end
  end
  return v
end

-- Block fields (a block from Services.Blocks, game.Blocks, a raycast...). Data is read when you get the block;
-- block:Refresh() reads it again. Faces, VisibleFaces, BestFace and IsVisible are read each time you ask.
-- @field Block.X (number): block coordinates (also .Y and .Z, whole numbers).
-- @field Block.Position (Vector3): the block corner (X, Y, Z). The center is Position + Vector3.new(0.5, 0.5, 0.5).
-- @field Block.Id (string): "minecraft:stone".
-- @field Block.Name (string): the name shown in game ("Stone").
-- @field Block.Air (boolean): true for air.
-- @field Block.Hardness (number): how long it takes to mine (-1 = unbreakable).
-- @field Block.Tool (string): the tool that mines it fastest ("pickaxe", "axe", "shovel", "hoe" or "none").
-- @field Block.ToolTier (string): the lowest tier that drops it ("wood", "stone", "iron", "diamond").
-- @field Block.RequiresTool (boolean): true when it drops nothing without the right tool.
-- @field Block.Transparency (number): 0-1, settable: makes the block see-through on your screen only.
-- @field Block.Deleted (boolean): true after block:Delete() (hidden on your client).
-- @field Block.Faces (list of Face): the 6 sides: Top, Bottom, North, South, East, West. Loop: for i, face in block.Faces do ... end
-- @field Block.VisibleFaces (list of Face): only the faces your eyes can see, the most visible first.
-- @field Block.BestFace (Face or nil): the most visible face (nearest on a tie); nil when you cannot see the block.
-- @field Block.IsVisible (boolean): true when your eyes see any part of the block (blocks in the way hide it).
-- @field Block.State (table): block state properties ({facing = "north", half = "top"...}).
-- @field Block.Solid (boolean): true for solid blocks. Also FullBlock, Liquid, Fluid, Replaceable.
-- @field Block.Light (number): light level here; also SkyLight, BlockLight, LightEmission, CanSeeSky.
-- @field Block.Exposed (boolean): true when at least one side touches air.
-- @field Block.Biome (string): the biome id at the block.
-- @field Block.RedstonePower (number): redstone power it gets (0-15); Powered = power above 0.
-- @field Block.Item (string): the item id of the block.
-- @field Block.DropsWithHeldItem (boolean): true when the held item makes it drop.
-- @field Block.BlastResistance (number): explosion resistance. Also Friction, SpeedFactor.
-- @field Block.Collision (boolean): true when it has a collision box; CollisionBox gives its size.
-- @field Block.HasBlockEntity (boolean): chests, furnaces, signs...; BlockEntity holds its data.
-- @field Block.SignText (table or nil): signs: {Front = {4 lines}, Back = {4 lines}}.
local Block = {}
local blockFields = { x = "X", y = "Y", z = "Z", id = "Id", name = "Name", air = "Air", hardness = "Hardness", deleted = "Deleted", transparency = "Transparency",
  tool = "Tool", requiresTool = "RequiresTool", toolTier = "ToolTier" }
local function makeBlock(data)
  if not data then return nil end
  local b = { _d = data }
  return setmetatable(b, Block)
end
Block.__index = function(b, k)
  local d = rawget(b, "_d")
  if k == "Position" then return Vector3.new(d.x, d.y, d.z) end
  if k == "ClassName" then return "Block" end
  if I.faceKeys[k] then
    if not native.inGame() then return nil end
    return I.faceKey(b, k, native.blockFaces(d.x, d.y, d.z))
  end
  for lk, uk in pairs(blockFields) do if uk == k then return d[lk] end end
  local m = Block[k]
  if m ~= nil then return bound(b, m) end
  return extra(b, d, k)
end
Block.__newindex = function(b, k, v)
  local d = rawget(b, "_d")
  if k == "Transparency" then
    check(type(v) == "number", "Transparency: expected a number 0-1")
    native.blockSetTransparency(d.x, d.y, d.z, v)
    d.transparency = max(0, min(1, v))
  else
    rawerror("A block field cannot be changed: " .. tostring(k) .. " (available: Transparency)", 2)
  end
end
Block.__tostring = function(b) local d = rawget(b, "_d"); return string.format("Block(%s @ %d, %d, %d)", d.id, d.x, d.y, d.z) end
Block.__eq = function(a, b) local x, y = rawget(a, "_d"), rawget(b, "_d"); return x.x == y.x and x.y == y.y and x.z == y.z end
function Block:ResetTransparency() self.Transparency = 0 end
function Block:Delete() local d = rawget(self, "_d"); local ok = native.blockDelete(d.x, d.y, d.z); if ok then d.deleted = true end; return ok end
function Block:UnDelete() local d = rawget(self, "_d"); local ok = native.blockUndelete(d.x, d.y, d.z); if ok then d.deleted = false end; return ok end
Block.Undelete = Block.UnDelete
-- Refresh() updates the block and returns it, or nil when the world is unavailable.
function Block:Refresh()
  if not native.inGame() then return nil end
  local data = native.blockGet(self.X, self.Y, self.Z)
  if not data then return nil end
  rawset(self, "_d", data)
  rawset(self, "_v", nil)
  return self
end
function Block:Highlight(color) native.blockHighlight(self.X, self.Y, self.Z, color3int(color, native.themeGet())) end
function Block:Unhighlight() native.blockHighlight(self.X, self.Y, self.Z, -1) end
function Block:Interact() return I.actionCall("blockInteract", self.X, self.Y, self.Z) end
do
-- One-hit blocks and creative mode finish on START. The server stores a position only for slower blocks.
local function breakTicks(b)
  if native.playerInfo().gamemode == "creative" then return 1 end
  return native.blockBreakTicks(b.x, b.y, b.z)
end
-- block:GetBreakTime(): seconds to mine it with the held item (nil = can't be mined).
function Block:GetBreakTime()
  if not native.inGame() then return nil end
  local t = breakTicks(rawget(self, "_d"))
  if t >= 0 then return t / 20 end
end
-- Return a fresh snapshot or nil without looking up blocks in unloaded chunks.
local function readBlock(b)
  if native.worldChunkLoaded and not native.worldChunkLoaded(b.x, b.z) then return nil end
  return native.blockGet(b.x, b.y, b.z)
end
-- Recheck the target before each step. Only abort a live dig in the original world.
local function digGuard(self, b)
  local current = I.actionGuard(false)
  local slot = native.selectedSlot and native.selectedSlot()
  local function tool() return slot and native.invItem(slot) or {} end
  local held = tool()
  local function validDig()
    local valid, dead = current()
    if not valid then return false, dead end
    local now = readBlock(b)
    if not now then I.actionReason("unloaded") return false, true end
    if now.air or now.id == "minecraft:air" then return false, true, true end
    if now.id ~= b.id or not I.equalFields(now.State, b.State) then
      I.actionReason("block_changed")
      return false, true
    end
    local item = tool()
    if slot and (slot ~= native.selectedSlot() or held.id ~= item.id or held.damage ~= item.damage
        or held.Key ~= item.Key or not I.equalFields(held.Components, item.Components)) then
      I.actionReason("tool_changed")
      return false, true
    end
    return true
  end
  -- startDestroyBlock and raw START both precede vanilla's next carried-item sync.
  if I.selectionTick == ticks() then
    rawset(self, "_preparing", validDig)
    waitTicks(1)
    if rawget(self, "_preparing") ~= validDig then return function() return false end end
    rawset(self, "_preparing", nil)
  end
  return validDig, current
end
-- block:PacketMine(extraTicks?) sends START, then STOP only for slower blocks. A change of tool or
-- target aborts the pending dig. Returns true if the client observes air within two ticks of the last packet.
-- A fast generator can replace the block before this is visible. Call again on a fresh block to send a new START.
function Block:PacketMine(extra)
  if not native.inGame() then I.actionReason("no_world") return false end
  local b = rawget(self, "_d")
  local valid, current = digGuard(self, b)
  if not valid() then return false end
  local t = breakTicks(b)
  if t < 0 then I.actionReason("unbreakable") return false end
  local delay = t > 1 and floor(t + (extra or 1)) or 0
  check(delay == delay and delay < math.huge, "PacketMine: expected a finite number of ticks")
  I.actionCall("blockPacketMine", b.x, b.y, b.z, "start")
  if t > 1 then
    for _ = 1, max(1, delay) do
      rawset(self, "_dig", valid)
      waitTicks(1)
      if rawget(self, "_dig") ~= valid then return false end
      rawset(self, "_dig", nil)
      local ok, abort, air = valid()
      if not ok then
        if abort then self:PacketMineAbort() end
        return air == true
      end
    end
    I.actionCall("blockPacketMine", b.x, b.y, b.z, "stop")
  end
  for _ = 1, 2 do
    waitTicks(1)
    if not current() then return false end
    local block = readBlock(b)
    if not block then I.actionReason("unloaded") return false end
    if block.air or block.id == "minecraft:air" then return true end
  end
  I.actionReason("no_block_change")
  return false
end
-- block:PacketMineStart() sends a single START immediately. Repeat START for every new one-hit block.
-- If you just changed hotbar slots, waitTicks(1) first so the server knows which item you hold.
function Block:PacketMineStart() native.blockPacketMine(self.X, self.Y, self.Z, "start") end
-- block:PacketMineStop() sends one STOP for a previously started slow block. It cannot start a new dig.
function Block:PacketMineStop()
  rawset(self, "_preparing", nil)
  rawset(self, "_dig", nil)
  native.blockPacketMine(self.X, self.Y, self.Z, "stop")
end
-- block:PacketMineAbort() aborts the active dig. It cannot undo a block already destroyed by START.
function Block:PacketMineAbort()
  rawset(self, "_preparing", nil)
  if rawget(self, "_clientDig") and not rawget(self, "_dig") then
    rawset(self, "_clientDig", nil)
    native.blockStopBreak()
    return
  end
  rawset(self, "_dig", nil)
  native.blockPacketMine(self.X, self.Y, self.Z, "abort")
end
-- block:Place(options?): places the held block here. Against a neighbouring block, or right in the air when there
-- is none (airplace). options: {Face = "up" | "down" | "north" | "south" | "east" | "west", Offhand = true,
-- Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach.
function Block:Place(opts)
  opts = type(opts) == "table" and opts or {}
  local face = opts.Face
  if face ~= nil then face = string.lower(tostring(I.isEnumItem(face) and face.Name or face)) end
  return native.blockPlace(self.X, self.Y, self.Z, face, opts.Offhand == true, opts.Airplace ~= false, opts.Swing ~= false)
end
-- Break(timeout?) returns whether the client sees air after mining for at most timeout seconds (default 10).
-- The client can predict removal before the server replies. Changing the tool or target aborts the attempt.
function Block:Break(timeout)
  if not native.inGame() then I.actionReason("no_world") return false end
  local d = rawget(self, "_d")
  local valid = digGuard(self, d)
  local ok, _, air = valid()
  if not ok then return air == true end
  local limit = (timeout or 10) * 20
  local done = I.actionCall("blockBreakStep", d.x, d.y, d.z, true)
  local n = 0
  while not done and n < limit do
    rawset(self, "_clientDig", valid)
    waitTicks(1)
    if rawget(self, "_clientDig") ~= valid then return false end
    rawset(self, "_clientDig", nil)
    n = n + 1
    local proceed, abort, gone = valid()
    if not proceed then
      if abort then native.blockStopBreak() end
      return gone == true
    end
    done = I.actionCall("blockBreakStep", d.x, d.y, d.z, false)
  end
  if not done then I.actionReason("timeout") native.blockStopBreak() end
  return done
end
end
function Block:DistanceTo(o) return Vector3.new(self.X + 0.5, self.Y + 0.5, self.Z + 0.5):DistanceTo(o.Position or o) end

-- Entity fields (from Services.EntityService, game.Entities, events...). Data is read when you get the entity;
-- entity:Refresh() reads it again. Faces, VisibleFaces, BestFace and IsVisible are read each time you ask.
-- @field Entity.Id (number): the entity id in this world.
-- @field Entity.Name (string): its name ("Zombie", a player name, a custom name).
-- @field Entity.Type (string): "minecraft:zombie".
-- @field Entity.TypeName (string): "Player", "Monster", "Animal", "Villager", "Item", "Experience", "Projectile", "Vehicle" or "Other".
-- @field Entity.Position (Vector3): feet position (also .X, .Y, .Z).
-- @field Entity.EyePosition (Vector3): eye position.
-- @field Entity.Health (number): health (also MaxHealth, HealthPercent, Absorption).
-- @field Entity.Distance (number): distance from you; HorizontalDistance ignores height.
-- @field Entity.IsPlayer (boolean): true for players; IsLocalPlayer for you.
-- @field Entity.Yaw (number): where it looks (also Pitch, HeadYaw, BodyYaw, LookVector).
-- @field Entity.Alive (boolean): false once it died or was removed.
-- @field Entity.UUID (string): its UUID.
-- @field Entity.Hitbox (Hitbox): its box on your client: Size, Offset, Visible, Color... (see the guide, Hitboxes).
-- @field Entity.Faces (list of Face): the 6 sides of its box. Loop: for i, face in entity.Faces do ... end
-- @field Entity.VisibleFaces (list of Face): only the sides your eyes can see (blocks in the way hide them), the most visible first.
-- @field Entity.BestFace (Face or nil): the most visible side; nil when a wall hides the whole entity.
-- @field Entity.IsVisible (boolean): true when your eyes see any part of it.
-- @field Entity.CanSee (boolean): true when it can see you (the game's line of sight check).
-- @field Entity.Size (Vector3): box size; BoundingBox has Min and Max.
-- @field Entity.Velocity (Vector3): movement per tick; Speed is its length in blocks per second.
-- @field Entity.OnGround (boolean): also Sprinting, Sneaking, Swimming, InWater, InLava, OnFire, Invisible, Glowing, Riding, Sleeping, FallFlying, Climbing.
-- @field Entity.Hostile (boolean): true for monsters that attack you; Aggressive, Leashed, Persistent for mobs.
-- @field Entity.Armor (table): {Head, Chest, Legs, Feet} items; also ArmorValue, MainHand, OffHand.
-- @field Entity.Effects (list): {Id, Level, Duration} of its potion effects.
-- @field Entity.Attributes (table): MaxHealth, MovementSpeed, AttackDamage, Armor, ArmorToughness, KnockbackResistance, Scale, EntityReach.
-- @field Entity.Ping (number): players: latency in ms; also TabName, SkinModel, IsFriend, HeldSlot, Gamemode.
-- @field Entity.Tamed (boolean): wolves, cats, parrots; also Sitting, OwnedByMe.
-- @field Entity.OwnerName (string): projectiles: who shot it; OwnerId, MyProjectile.
-- @field Entity.Item (table): an item on the ground: {Id, Name, Count...}; ItemAge, PickupDelay. XP orbs have XP.
local Entity = {}
local entityFields = { entityId = "Id", type = "Type", name = "Name", x = "X", y = "Y", z = "Z", health = "Health",
  maxHealth = "MaxHealth", distance = "Distance", isPlayer = "IsPlayer", ghost = "Ghost", yaw = "Yaw", pitch = "Pitch",
  uuid = "UUID", profession = "Profession", level = "Level", alive = "Alive", typeName = "TypeName" }

-- Entity.Hitbox: the entity's box on your client (crosshair, hits, F3+B). Collisions and the server keep their own.
--   hb.Size = Vector3.new(3, 3, 3)      size in blocks
--   hb.Offset = Vector3.new(0, 1, 0)    moves the box; hb.Position = a world position for its center
--   hb.Visible = true                   draws it (like F3+B, for this entity only)
--   hb.Color = Color3.fromRGB(255, 0, 0); hb.Transparency = 0.7 (fill; 1 = outline only); hb.Rotation = 45 (drawn only)
--   hb.LineWidth = 2; hb.IsModified; hb:Reset() (everything back)
local HITBOX_PROPS = "Size, Offset, Position, Visible, Color, Transparency, Rotation, LineWidth"
local function hitboxOf(id)
  local api = {}
  function api.ResetSize() native.hitboxSet(id, 0 / 0, 0 / 0, 0 / 0) end
  function api.Reset() native.hitboxReset(id) end
  function api.SetSize(a, b, c)
    local x, y, z = xyz(a, b, c, "Hitbox.SetSize"); native.hitboxSet(id, x, y, z)
  end
  function api.Show(color)
    native.hitboxShow(id, color3int(color, native.hitboxInfo(id).color))
  end
  function api.Hide() native.hitboxShow(id, -1) end
  return setmetatable({}, {
    __index = function(self, k)
      if api[k] then local f = api[k]; return function(a, ...) if a == self then return f(...) end return f(a, ...) end end
      local d = native.hitboxInfo(id)
      if k == "Size" then return Vector3.new(d.sx, d.sy, d.sz) end
      if k == "Position" then return Vector3.new(d.cx, d.cy, d.cz) end
      if k == "Offset" then return Vector3.new(d.ox, d.oy, d.oz) end
      if k == "Visible" then return d.visible end
      if k == "IsModified" then return d.modified end
      if k == "Color" then return Color3.fromInt and Color3.fromInt(d.color) or d.color end
      if k == "Transparency" then return d.transparency end
      if k == "Rotation" then return d.rotation end
      if k == "LineWidth" then return d.width end
      if k == "EntityId" then return id end
      return nil
    end,
    __newindex = function(_, k, v)
      if k == "Size" then local x, y, z = xyz(v, nil, nil, "Hitbox.Size"); native.hitboxSet(id, x, y, z)
      elseif k == "Offset" then local x, y, z = xyz(v, nil, nil, "Hitbox.Offset"); native.hitboxOffset(id, x, y, z)
      elseif k == "Position" then
        local x, y, z = xyz(v, nil, nil, "Hitbox.Position")
        local d = native.hitboxInfo(id)
        native.hitboxOffset(id, d.ox + x - d.cx, d.oy + y - d.cy, d.oz + z - d.cz)
      elseif k == "Visible" then native.hitboxShow(id, v and native.hitboxInfo(id).color or -1)
      elseif k == "Color" then native.hitboxStyle(id, "color", color3int(v, 0xFFD34D))
      elseif k == "Transparency" then check(type(v) == "number", "Hitbox.Transparency: a number 0-1"); native.hitboxStyle(id, "transparency", v)
      elseif k == "Rotation" then
        if I.isVector3(v) then v = v.Y end
        check(type(v) == "number", "Hitbox.Rotation: degrees (a number)"); native.hitboxStyle(id, "rotation", v)
      elseif k == "LineWidth" then check(type(v) == "number", "Hitbox.LineWidth: a number"); native.hitboxStyle(id, "width", v)
      else rawerror("Hitbox: you can set " .. HITBOX_PROPS, 2) end
    end,
    __tostring = function() return "Hitbox(" .. id .. ")" end,
  })
end
-- entity._d is the raw data; entity._d.Hitbox works too (the same object as entity.Hitbox).
local RawEntityData = { __index = function(d, k) if k == "Hitbox" then return hitboxOf(rawget(d, "entityId")) end end }
local function makeEntity(data)
  if not data then return nil end
  if getmetatable(data) == nil then setmetatable(data, RawEntityData) end
  return setmetatable({ _d = data }, Entity)
end
Entity.__index = function(e, k)
  local d = rawget(e, "_d")
  if k == "Position" then return Vector3.new(d.x, d.y, d.z) end
  if k == "EyePosition" then return Vector3.new(d.x, d.eyeY, d.z) end
  if k == "ClassName" then return d.isPlayer and "Player" or "Entity" end
  if k == "Hitbox" then return hitboxOf(d.entityId) end
  if I.faceKeys[k] then
    if not native.inGame() then return nil end
    return I.faceKey(e, k, native.entityFaces(d.entityId) or {})
  end
  for lk, uk in pairs(entityFields) do if uk == k then return d[lk] end end
  local m = Entity[k]
  if m ~= nil then return bound(e, m) end
  return extra(e, d, k)
end
Entity.__newindex = function() rawerror("Entity fields are read-only", 2) end
Entity.__tostring = function(e) local d = rawget(e, "_d"); return string.format("Entity(%s \"%s\" #%d)", d.type, d.name, d.entityId) end
Entity.__eq = function(a, b) return rawget(a, "_d").entityId == rawget(b, "_d").entityId end
function Entity:Refresh() local d = native.entityGet(self.Id); if d then rawset(self, "_d", d); rawset(self, "_v", nil) end; return d ~= nil end
-- ResetData(dataType): undo what code changed on this entity (Enum.DataType.Hitbox, "Glow", "Highlight", "Billboard", "All").
function Entity:ResetData(dataType) return Services.EntityService.ResetData(self.Id, dataType) end
-- IsAlive() returns false for a dead or unloaded entity.
function Entity:IsAlive()
  local data = native.entityGet(self.Id)
  return data ~= nil and data.alive ~= false
end
function Entity:Attack() return native.entityAttack(self.Id) end
function Entity:Interact() return native.entityInteract(self.Id) end
function Entity:LookAt(speed)
  local d = native.entityGet(self.Id) or rawget(self, "_d")
  return Services.CameraService.LookAt(Vector3.new(d.x, d.eyeY, d.z), speed)
end
function Entity:Highlight(color) native.entityHighlight(self.Id, color3int(color, 0xFF5D6C)) end
function Entity:Unhighlight() native.entityHighlight(self.Id, -1) end
-- entity:Glow(on, color?): the glow outline, seen through walls. With a color (Color3) the outline has that color (Chams).
function Entity:Glow(on, color)
  native.entityGlow(self.Id, on ~= false)
  if on ~= false and color ~= nil then native.entityGlowColor(self.Id, color3int(color, 0xFFFFFF))
  else native.entityGlowColor(self.Id, -1) end
end
-- entity:GetExplosionDamage(pos, power): damage an explosion at pos would do to this entity (see WorldService).
function Entity:GetExplosionDamage(pos, power)
  if not native.inGame() then return nil end
  local x, y, z = xyz(pos, nil, nil, "GetExplosionDamage")
  return native.explosionDamage(x, y, z, power or 6, self.Id)
end
function Entity:DistanceTo(o) return self.Position:DistanceTo(o.Position or o) end

-- Faces: block.Faces / entity.Faces are the 6 sides (Top, Bottom, North, South, East, West) of the block's shape or
-- the entity's box, read when you ask (so read them again after moving). Loop: for i, face in block.Faces do ... end
-- face.Name, Direction ("up", "north"...), Normal, Center (= Position), Size (Vector3, 0 across the face), Area,
-- IsVisible (your eyes see part of it: blocks in the way hide it), VisibleAmount (0-1, how much of it),
-- IsFacingYou, IsExposed (no full block glued to it), IsOnScreen, ScreenX, ScreenY, Distance, InReach,
-- AimPoint (a visible point on it; X, Y, Z are that point, so CameraService.LookAt(face) aims at what you see),
-- face.Block / face.Entity. face:LookAt(speed?), face:SilentLookAt(seconds?, speed?).
-- block.VisibleFaces: only the visible ones, the most visible first. block.BestFace: the first of them, or nil.
-- block.IsVisible: true when any face is visible. Entities have the same.
-- @field Face.Name (string): "Top", "Bottom", "North", "South", "East" or "West".
-- @field Face.Direction (string): "up", "down", "north", "south", "east" or "west" (as block:Place's Face).
-- @field Face.Normal (Vector3): the direction the face points to, e.g. (0, 1, 0) for Top.
-- @field Face.Center (Vector3): the middle of the face (also .Position).
-- @field Face.Size (Vector3): its size, 0 across the face: Top of a full block = (1, 0, 1), of a slab too.
-- @field Face.Area (number): width x height in blocks.
-- @field Face.IsVisible (boolean): your eyes see part of it: rays to 9 points on it, blocks in the way hide it.
-- @field Face.VisibleAmount (number): 0-1, how much of it you see (the part of the 9 points that are seen).
-- @field Face.IsFacingYou (boolean): it points towards your eyes (a face pointing away can never be seen).
-- @field Face.IsExposed (boolean): no full block is glued to it (false = it can never be seen).
-- @field Face.IsOnScreen (boolean): its aim point is inside the screen; ScreenX and ScreenY give where.
-- @field Face.Distance (number): from your eyes to its aim point.
-- @field Face.InReach (boolean): its visible part is within your reach (blocks: mining reach; entities: attack reach).
-- @field Face.AimPoint (Vector3): a point on its visible part (the center when nothing is visible).
-- @field Face.X (number): X, Y, Z = AimPoint, so CameraService.LookAt(face) aims at the part you can see.
-- @field Face.Block (Block or nil): the block it belongs to (nil for an entity face).
-- @field Face.Entity (Entity or nil): the entity it belongs to (nil for a block face).
do
  local Face = {}
  local vecKeys = { Normal = true, Center = true, AimPoint = true, Size = true }
  Face.__index = function(f, k)
    local d = rawget(f, "_d")
    if k == "Position" then k = "Center" end
    if vecKeys[k] then local v = d[k] return Vector3.new(v.X, v.Y, v.Z) end
    if k == "X" or k == "Y" or k == "Z" then return d.AimPoint[k] end
    if k == "ClassName" then return "Face" end
    if k == "Block" then local o = rawget(f, "_o") return o.ClassName == "Block" and o or nil end
    if k == "Entity" then local o = rawget(f, "_o") return o.ClassName ~= "Block" and o or nil end
    if k == "Parent" then return rawget(f, "_o") end
    if Face[k] ~= nil then return bound(f, Face[k]) end
    return d[k]
  end
  Face.__newindex = function() rawerror("Face fields are read-only", 2) end
  Face.__tostring = function(f) return "Face(" .. rawget(f, "_d").Name .. " of " .. tostring(rawget(f, "_o")) .. ")" end
  -- face:LookAt(speed?): turns the camera to the face's AimPoint (speed as CameraService.LookAt).
  function Face:LookAt(speed) return Services.CameraService.LookAt(self.AimPoint, speed) end
  -- face:SilentLookAt(seconds?, speed?): the player (not the camera) turns to the AimPoint, see CameraService.SilentLookAt.
  function Face:SilentLookAt(seconds, speed) return Services.CameraService.SilentLookAt(self.AimPoint, seconds, speed) end
  local listMT = { __call = function(t, _, i) i = (i or 0) + 1; local v = t[i]; if v ~= nil then return i, v end end }
  local function list(t) return setmetatable(t, listMT) end
  local function makeFaces(owner, raw)
    local out = {}
    for i, d in ipairs(raw) do out[i] = setmetatable({ _d = d, _o = owner }, Face) end
    return out
  end
  I.faceKeys = { Faces = true, VisibleFaces = true, BestFace = true, IsVisible = true }
  I.faceKey = function(owner, k, raw)
    local faces = makeFaces(owner, raw)
    if k == "Faces" then return list(faces) end
    local vis = {}
    for _, f in ipairs(faces) do if rawget(f, "_d").IsVisible then vis[#vis + 1] = f end end
    table.sort(vis, function(a, b)
      local x, y = rawget(a, "_d"), rawget(b, "_d")
      if x.VisibleAmount ~= y.VisibleAmount then return x.VisibleAmount > y.VisibleAmount end
      return x.Distance < y.Distance
    end)
    if k == "VisibleFaces" then return list(vis) end
    if k == "BestFace" then return vis[1] end
    return vis[1] ~= nil
  end
end

-- Lists returned by services can be looped directly: for i, e in es.GetEntities() do ... end (ipairs works too).
local ListMT = { __call = function(t, _, i) i = (i or 0) + 1; local v = t[i]; if v ~= nil then return i, v end end }
local function list(t) return setmetatable(t, ListMT) end
local function wrapList(src, maker) local out = {} for i, d in ipairs(src) do out[i] = maker(d) end return list(out) end

-- ---------------------------------------------------------------------------
-- CursorService
local CursorLocked = Signal.new()
connect("cursorlocked", function() CursorLocked:Fire() end)
service("CursorService", {
  Unlock = function() native.cursorUnlock() end,
  Lock = function() native.cursorLock() end,
  IsLocked = function() return native.cursorLocked() end,
  IsUnlocked = function() return native.screenOpen() == "lua" end,
  Toggle = function() if native.screenOpen() == "lua" then native.cursorLock() else native.cursorUnlock() end end,
  GetPosition = function() local x, y = native.mousePosition(); return x, y end,
})
Services.CursorService.Locked = CursorLocked

-- @field Inst.RememberPosition (boolean or string): Set this on a Frame or ScrollingFrame after Position. Dragging saves its position under a per-script key. Use a string key, true for the current Name or false to disable saving.
-- @field Inst.Tooltip (string): Plain text shown when the pointer rests on this UI element. Use an empty string to hide it.

-- ---------------------------------------------------------------------------
-- UserInputService
local InputBegan, InputEnded = Signal.new(), Signal.new()
I.signalGroup({ InputBegan, InputEnded }, function() native.watchAllKeys(true) end,
  function() native.watchAllKeys(false) end)
local function inputObject(name)
  local key = I.keyByName[name]
  local mouse = name:match("^mouse(%d)$")
  return {
    KeyCode = key or name,
    UserInputType = mouse and Enum.UserInputType["MouseButton" .. mouse] or Enum.UserInputType.Keyboard,
    Name = key and key.Name or name,
  }
end
connect("key", function(name, pressed)
  if pressed then
    if InputBegan:HasConnections() then InputBegan:Fire(inputObject(name)) end
  else
    if InputEnded:HasConnections() then InputEnded:Fire(inputObject(name)) end
  end
end)
-- A mouse button: Enum.UserInputType.MouseButton1-5, 1-5, "Left" / "Right" / "Middle", "M1", "mouse2"... (default 1).
do -- (own block: the main chunk is near the 200 locals limit)
local MOUSE_NAMES = { left = 1, right = 2, middle = 3, m1 = 1, m2 = 2, m3 = 3, m4 = 4, m5 = 5 }
local function mouseNumber(button, where)
  if button == nil then return 1 end
  local n
  if I.isEnumItem(button) then n = tonumber(tostring(button.Value):match("(%d)%s*$") or tostring(button.Name):match("(%d)%s*$"))
  elseif type(button) == "number" then n = floor(button)
  else
    local t = tostring(button):lower():gsub("%s", "")
    n = MOUSE_NAMES[t] or tonumber(t:match("^mouse(%d)$") or t:match("^mousebutton(%d)$") or t:match("^button(%d)$"))
  end
  check(n and n >= 1 and n <= 8, where .. ": give a mouse button: 1-5, \"Left\", \"Right\", \"Middle\" or Enum.UserInputType.MouseButton1")
  return n
end
-- IsMouseButtonDown(button?): true while that mouse button is down: pressed by you or held by a script
-- (Press / Hold / Click). button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1 (default 1).
local function isMouseButtonDown(button) return native.isKeyDown("mouse" .. mouseNumber(button, "IsMouseButtonDown")) end
I.isMouseButtonDown = isMouseButtonDown
service("UserInputService", {
  -- IsKeyDown(key): true while the key is down, pressed by you or held by a script. key = Enum.KeyCode.W, "w", "space"...
  IsKeyDown = function(key) return native.isKeyDown(keyOf(key)) end,
  IsMouseButtonDown = isMouseButtonDown,
  -- IsMouseButtonPressed(button?): like IsMouseButtonDown, but only your real mouse (scripts holding a button do not count).
  IsMouseButtonPressed = function(button) return native.mouseDown(mouseNumber(button, "IsMouseButtonPressed")) end,
  -- IsLeftMouseDown(): the same as IsMouseButtonDown(1).
  IsLeftMouseDown = function() return isMouseButtonDown(1) end,
  -- IsRightMouseDown(): the same as IsMouseButtonDown(2).
  IsRightMouseDown = function() return isMouseButtonDown(2) end,
  -- IsMiddleMouseDown(): the same as IsMouseButtonDown(3).
  IsMiddleMouseDown = function() return isMouseButtonDown(3) end,
  -- GetMouseLocation(): {X, Y} of the mouse in Lua UI pixels.
  GetMouseLocation = function() local x, y = native.mousePosition(); return { X = x, Y = y } end,
  -- GetScreenSize(): {X, Y}, the screen size in Lua UI pixels.
  GetScreenSize = function() local w, h = native.screenSize(); return { X = w, Y = h } end,
  -- GetOpenScreen(): the name of the open window ("InventoryScreen", "ChatScreen", "lua" for a Lua menu...) or nil.
  GetOpenScreen = function() return native.screenOpen() end,
  -- CloseScreen(): closes whatever window is open (chest, menu, chat). Minecraft keys (and simulated clicks) only act with no window open, unless SetMenuInput(true).
  CloseScreen = function() return native.screenClose() end,
  -- Click(input): a simulated tap, like a real key or mouse press: Minecraft key bindings react (attack, use,
  -- inventory...) and so do Luancher binds and IsKeyDown. input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g".
  Click = function(input) native.simInput(keyOf(input), "click", 1) end,
  -- Press(input, seconds?): presses and lets go by itself after seconds (default one tap). Does not wait.
  Press = function(input, seconds) native.simInput(keyOf(input), "click", math.max(1, floor((seconds or 0.05) * 20 + 0.5))) end,
  -- Hold(input): holds the key or button down until Release(input) or the end of the script.
  Hold = function(input) native.simInput(keyOf(input), "down") end,
  -- Release(input): lets go of a held key or button.
  Release = function(input) native.simInput(keyOf(input), "up") end,
  -- ReleaseAll(): lets go of everything this script holds.
  ReleaseAll = function() native.simReleaseAll() end,
  -- SetMenuInput(true): every Minecraft key binding keeps working while a window is open (inventory, chests, chat,
  -- the Escape menu on a server), for simulated keys and buttons (Hold, Press, Click) and for PlayerService /
  -- ActionService movement: walking, jumping, sneaking, sprinting, attack and mining, use and place, drop, hotbar
  -- keys, swap hands. Your own clicks and typing still go to the window. Ends with the script; SetMenuInput(false) turns it off.
  SetMenuInput = function(on) native.simMenuInput(on ~= false) end,
  -- IsMenuInput(): true while a script has SetMenuInput on.
  IsMenuInput = function() return native.simMenuInput() end,
  -- SetMissDelay(false): a left click that hits nothing (air, too far) no longer blocks attacking and mining for
  -- half a second, so holding attack while the crosshair crosses gaps keeps mining at once. Ends with the script;
  -- SetMissDelay(true) brings the normal delay back. IsMissDelay(): false while a script has it off.
  SetMissDelay = function(on) native.simMissDelay(on ~= false) end,
  IsMissDelay = function() return native.simMissDelay() end,
})
end
Services.UserInputService.InputBegan = InputBegan
Services.UserInputService.InputEnded = InputEnded

-- ---------------------------------------------------------------------------
-- BindService
-- A bind runs code when a key or mouse button is used. bind = Enum.KeyCode.X, "g", or Enum.UserInputType.MouseButton1
-- ... MouseButton5 (4 and 5 are the side buttons). Types: Press (bindstart on press, bindend on release), Hold (start
-- on press, end on release), Toggle (each press switches between start and end), DoubleTap (start on two quick presses).
local binds = {}
local bindsByKey = {}
local Bind = {}
Bind.__index = function(self, k) return bound(self, Bind[k]) end
Bind.__tostring = function(b) return "Bind(" .. b.Key .. ", " .. b.BindType .. ")" end
local function callBind(b, fn, ...)
  if fn then spawn(fn, b, ...) end
end
-- bind:Delete(): removes it. bind:SetEnabled(on): pauses it (an active Hold / Toggle bind ends).
function Bind:Delete() Services.BindService.DeleteBind(self) end
function Bind:SetEnabled(on)
  self.Enabled = on ~= false
  if not self.Enabled and self.Active then self.Active = false; callBind(self, self.bindend) end
end
-- bind:IsActive(): true while a Hold bind is held or a Toggle bind is on.
function Bind:IsActive() return self.Active == true end
-- bind:SetActive(on): switches a Toggle bind by code (runs bindstart / bindend).
function Bind:SetActive(on)
  on = on ~= false
  if self.Active == on then return end
  self.Active = on
  if on then callBind(self, self.bindstart) else callBind(self, self.bindend) end
end
-- bind:Trigger(): runs bindstart now, as if the key was pressed.
function Bind:Trigger() callBind(self, self.bindstart) end
-- bind:SetKey(key): moves the bind to another key or mouse button.
function Bind:SetKey(key)
  check(not self._deleted, "Bind.SetKey: bind has been deleted")
  local new = keyOf(key)
  if new == self.Key then return end
  native.watchKey(new)
  native.watchKey(self.Key, false)
  local old = bindsByKey[self.Key]
  if old then
    for j = #old, 1, -1 do if old[j] == self then table.remove(old, j) end end
    if #old == 0 then bindsByKey[self.Key] = nil end
  end
  self.Key, self.KeyCode = new, I.keyByName[new]
  bindsByKey[new] = bindsByKey[new] or {}
  table.insert(bindsByKey[new], self)
  if self.BindType == "hold" and self.Active then
    self.Active = false
    callBind(self, self.bindend, os.clock() - (self.since or os.clock()))
  end
end
local function modifiersDown(b)
  for _, m in ipairs(b.modifiers) do if not native.isKeyDown(m) then return false end end
  return true
end
local function ready(b)
  if b.cooldown and b.lastFire and os.clock() - b.lastFire < b.cooldown then return false end
  b.lastFire = os.clock()
  b.Presses = b.Presses + 1
  return true
end
connect("key", function(name, pressed)
  local list = bindsByKey[name]
  if not list then return end
  for _, b in ipairs(table.clone(list)) do
    if b.Enabled and b.Key == name then
      if b.BindType == "hold" then
        if pressed and modifiersDown(b) and ready(b) then b.Active = true; b.since = os.clock(); callBind(b, b.bindstart)
        elseif not pressed and b.Active then b.Active = false; callBind(b, b.bindend, os.clock() - (b.since or os.clock())) end
      elseif b.BindType == "toggle" then
        if pressed and modifiersDown(b) and ready(b) then
          b.Active = not b.Active
          if b.Active then callBind(b, b.bindstart) else callBind(b, b.bindend) end
        end
      elseif b.BindType == "double" then
        if pressed and modifiersDown(b) then
          local now = os.clock()
          if b.lastTap and now - b.lastTap <= b.window then
            b.lastTap = nil
            if ready(b) then callBind(b, b.bindstart) end
          else b.lastTap = now end
        end
      else -- press
        if pressed and modifiersDown(b) then if ready(b) then callBind(b, b.bindstart) end
        elseif not pressed and b.bindend then callBind(b, b.bindend) end
      end
    end
  end
end)
-- whileactive(bind, dt): runs every tick while a Hold bind is held or a Toggle bind is on.
local whileOn
local function watchWhile()
  if whileOn then return end
  whileOn = connect("tick", function()
    for _, b in ipairs(table.clone(binds)) do
      if b.Enabled and b.Active and b.whileactive then
        local ok, err = I.tryCallback(b.whileactive, b, 0.05)
        if not ok then native.log("ERROR", "Bind " .. b.Name .. ": " .. tostring(err)) end
      end
    end
  end)
end
local BindService = service("BindService", {
  -- CreateBind({bind, bindtype?, bindstart?, bindend?, whileactive?, modifiers?, cooldown?, window?, name?}):
  -- bind = key or mouse button (MouseButton1-5); bindtype = Enum.BindType.Press / Hold / Toggle / DoubleTap;
  -- modifiers = {Enum.KeyCode.LeftControl}; cooldown = seconds between triggers; window = seconds between the two
  -- taps of DoubleTap (0.3). bindend gets how long a Hold bind was held. Returns the bind.
  CreateBind = function(opts)
    check(type(opts) == "table", "CreateBind: expected a table {bind=Enum.KeyCode.X, bindtype=Enum.BindType.Hold, bindstart=function() end}")
    local key = keyOf(opts.bind or opts.key or opts.Key)
    local bindType = opts.bindtype or opts.type or opts.BindType or Enum.BindType.Press
    bindType = I.isEnumItem(bindType) and bindType.Value or tostring(bindType):lower()
    if bindType == "doubletap" then bindType = "double" end
    check(bindType == "hold" or bindType == "toggle" or bindType == "press" or bindType == "double",
      "CreateBind: bindtype must be Press, Hold, Toggle or DoubleTap")
    local mods = {}
    for _, m in ipairs(opts.modifiers or {}) do mods[#mods + 1] = keyOf(m) end
    local b = setmetatable({
      Key = key, KeyCode = I.keyByName[key], BindType = bindType, Name = opts.name or key, Enabled = true, Active = false, Presses = 0,
      bindstart = opts.bindstart or opts.onStart or opts.callback, bindend = opts.bindend or opts.onEnd, modifiers = mods,
      whileactive = opts.whileactive or opts.whileheld or opts.whileActive, cooldown = tonumber(opts.cooldown),
      window = tonumber(opts.window) or 0.3,
    }, Bind)
    for _, field in ipairs({ "bindstart", "bindend", "whileactive" }) do
      check(not b[field] or type(b[field]) == "function", "CreateBind: " .. field .. " must be a function")
    end
    native.watchKey(key)
    if b.whileactive then watchWhile() end
    I.live.n = I.live.n + 1
    binds[#binds + 1] = b
    bindsByKey[key] = bindsByKey[key] or {}
    table.insert(bindsByKey[key], b)
    return b
  end,
  -- DeleteBind(bind, name or key): removes binds.
  DeleteBind = function(x)
    local ended = {}
    for i = #binds, 1, -1 do
      local b = binds[i]
      if b == x or i == x or b.Name == x or (type(x) ~= "number" and b.Key == (I.isEnumItem(x) and x.Value or x)) then
        if b.Active and b.bindend then ended[#ended + 1] = b end
        b.Active, b.Enabled, b._deleted = false, false, true
        table.remove(binds, i)
        native.watchKey(b.Key, false)
        I.live.n = I.live.n - 1
        local list = bindsByKey[b.Key]
        for j = #list, 1, -1 do if list[j] == b then table.remove(list, j) end end
        if #list == 0 then bindsByKey[b.Key] = nil end
      end
    end
    if whileOn then
      local needed = false
      for _, b in ipairs(binds) do if b.whileactive then needed = true break end end
      if not needed then whileOn.disconnect(); whileOn = nil end
    end
    for _, b in ipairs(ended) do spawn(b.bindend, b) end
  end,
  ClearBinds = function()
    local snapshot = table.clone(binds)
    for i = #snapshot, 1, -1 do Services.BindService.DeleteBind(snapshot[i]) end
  end,
  GetBind = function(name)
    local key = I.isEnumItem(name) and name.Value or name
    for _, b in ipairs(binds) do if b.Name == name or b.Key == key then return b end end
  end,
  -- GetBinds(): every bind of this script.
  GetBinds = function() local out = {} for i, b in ipairs(binds) do out[i] = b end return list(out) end,
  -- IsBound(key): true when a bind of this script uses that key.
  IsBound = function(key) local l = bindsByKey[keyOf(key)] return l ~= nil and #l > 0 end,
  -- WaitForKey(timeout?): waits for the next key or mouse button you press and returns its Enum.KeyCode (or the
  -- key name); nil after timeout seconds. Handy for "press a key to set the bind".
  WaitForKey = function(timeout)
    check(coroutine.running(), "WaitForKey: cannot wait in a synchronous hook")
    local input = InputBegan:Wait(timeout)
    return input and input.KeyCode
  end,
})
BindService.Binds = binds

-- ---------------------------------------------------------------------------
-- MinecraftSettings
local function settingsGroup()
  local g = {}
  g.set = function(setting, value)
    local name = idOf(setting, "setting")
    if I.isEnumItem(value) then value = value.Value end
    native.settingSet(name, value)
  end
  g.get = function(setting) return native.settingGet(idOf(setting, "setting")) end
  g.set, g.get = I.withoutSelf(g, g.set), I.withoutSelf(g, g.get)
  g.Set, g.Get = g.set, g.get
  return g
end
local MinecraftSettings = service("MinecraftSettings", {
  Set = function(name, value) if I.isEnumItem(value) then value = value.Value end native.settingSet(idOf(name), value) end,
  Get = function(name) return native.settingGet(idOf(name)) end,
  List = function() return native.settingList() end,
})
MinecraftSettings.VideoSettings = settingsGroup()
MinecraftSettings.AudioSettings = settingsGroup()
MinecraftSettings.ControlSettings = settingsGroup()
MinecraftSettings.ChatSettings = settingsGroup()

-- ---------------------------------------------------------------------------
-- PlayerService
local function mod(key) return function(v)
  if v == nil or v == false then native.playerClear(key) else native.playerSet(key, v == true and 1 or v) end
end end
local PlayerService = service("PlayerService", {
  -- LookAt(target, seconds?, speed?): the player (head, body, walking) turns to target, the camera does not move.
  -- Same as CameraService.SilentLookAt. ClearLook() ends it.
  LookAt = function(...) return Services.CameraService.SilentLookAt(...) end,
  ClearLook = function() native.silentLook(nil) end,
  SetSpeed = function(mult) check(type(mult) == "number", "SetSpeed: give a multiplier, e.g. 2"); if mult == 1 then native.playerClear("speed") else native.playerSet("speed", mult) end end,
  GetSpeed = function() return native.playerGet("speed") or 1 end,
  ResetSpeed = function() native.playerClear("speed") end,
  SetFly = mod("fly"),
  IsFlying = function() return I.worldField(native.playerInfo, "flying") end,
  SetFlySpeed = function(mult) if mult == 1 then native.playerClear("flySpeed") else native.playerSet("flySpeed", mult) end end,
  SetNoFall = mod("noFall"),
  -- SetCriticals(true): every attack packet you send (clicks, KillAura, Entity:Attack) is preceded by two tiny
  -- position packets, so the server counts the hit as a critical while you stand on the ground.
  SetCriticals = mod("criticals"),
  SetAutoSprint = mod("autoSprint"),
  -- SetFastPlace(true): holding right click places blocks / uses items every tick, without the normal 4-tick wait.
  SetFastPlace = mod("fastPlace"),
  -- SetKnockback(h, v): scales the knockback the server gives you (hits, explosions). 0, 0 = none, nil = normal.
  SetKnockback = function(h, v)
    if h == nil then native.playerClear("knockbackH") native.playerClear("knockbackV") return end
    native.playerSet("knockbackH", h) native.playerSet("knockbackV", v or h)
  end,
  -- SetNoSlow(true): eating, bows, shields, soul sand, honey, cobwebs and berry bushes do not slow you down.
  SetNoSlow = mod("noSlow"),
  -- SetSlippy(0.98): every block is that slippery (ice 0.98, blue ice 0.989, normal 0.6). nil = normal.
  SetSlippy = function(f) if f == nil or f == false then native.playerClear("slippy") else native.playerSet("slippy", tonumber(f) or 0.98) end end,
  -- GetVehicle(): what you ride {Id, Type, Position, Velocity, OnGround, Yaw}, or nil.
  GetVehicle = function()
    local v = native.vehicle()
    if not v then return nil end
    return { Id = v.id, Type = v.type, Position = Vector3.new(v.x, v.y, v.z), Velocity = Vector3.new(v.vx, v.vy, v.vz),
      OnGround = v.onGround, Yaw = v.yaw }
  end,
  -- SetVehicleVelocity(Vector3): moves what you ride (boats, horses, pigs, minecarts). Returns false when you ride nothing.
  SetVehicleVelocity = function(a, b, c)
    local x, y, z = xyz(a, b, c, "SetVehicleVelocity")
    return native.vehicleVelocity(x, y, z)
  end,
  -- SetJesus(true): walk on water and lava (sneak to go in).
  SetJesus = mod("jesus"),
  -- SetTimer(2): the game ticks for you faster (2 = twice as fast, 0.5 = slower). nil or 1 = normal.
  SetTimer = function(t) if t == nil or t == 1 then native.playerClear("timer") else native.playerSet("timer", t) end end,
  SetStepHeight = function(h) if h == nil then native.playerClear("step") else native.playerSet("step", h) end end,
  SetJumpPower = function(p) if p == nil then native.playerClear("jump") else native.playerSet("jump", p) end end,
  SetGravity = function(g) if g == nil then native.playerClear("gravity") else native.playerSet("gravity", g) end end,
  SetReach = function(r)
    if r == nil then native.playerClear("blockReach"); native.playerClear("entityReach")
    else native.playerSet("blockReach", r); native.playerSet("entityReach", r) end
  end,
  SetSafeFallDistance = function(d) if d == nil then native.playerClear("safeFall") else native.playerSet("safeFall", d) end end,
  GetMods = function() return native.playerMods() end,
  ResetAll = function() for k in pairs(native.playerMods()) do native.playerClear(k) end end,
  Info = function() if not native.inGame() then return nil end return native.playerInfo() end,
  GetName = function() return native.playerName() end,
  GetPosition = function()
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    return Vector3.new(i.x, i.y, i.z)
  end,
  GetBlockPosition = function()
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    return Vector3.new(floor(i.x), floor(i.y), floor(i.z))
  end,
  GetVelocity = function()
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    return Vector3.new(i.vx, i.vy, i.vz)
  end,
  SetVelocity = function(a, b, c) local x, y, z = xyz(a, b, c, "SetVelocity"); native.playerVelocity(x, y, z, false) end,
  AddVelocity = function(a, b, c) local x, y, z = xyz(a, b, c, "AddVelocity"); native.playerVelocity(x, y, z, true) end,
  Jump = function(force) return native.playerJump(force == true) end,
  Sprint = function(on) native.playerSprint(on ~= false) end,
  Sneak = function(on) native.hold("sneak", on ~= false) end,
  Walk = function(direction, seconds)
    native.hold(direction or "forward", true)
    if seconds then wait(seconds); native.hold(direction or "forward", false) end
  end,
  StopMoving = function() for _, a in ipairs({ "forward", "back", "left", "right", "jump", "sneak", "sprint" }) do native.hold(a, false) end end,
  GetHealth = function() return I.worldField(native.playerInfo, "health") end,
  GetMaxHealth = function() return I.worldField(native.playerInfo, "maxHealth") end,
  GetHunger = function() return I.worldField(native.playerInfo, "food") end,
  GetSaturation = function() return I.worldField(native.playerInfo, "saturation") end,
  GetArmor = function() return I.worldField(native.playerInfo, "armor") end,
  GetXP = function()
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    return i.xpLevel, i.xpProgress
  end,
  GetGamemode = function() return I.worldField(native.playerInfo, "gamemode") end,
  IsOnGround = function() return native.playerOnGround() end,
  -- In the air: not on the ground, not swimming, not climbing, not flying.
  IsInAir = function()
    if not native.inGame() then return nil end
    local c = native.critState()
    return not c.onGround and not c.inWater and not c.inLava and not c.climbing and not c.flying and not c.passenger
  end,
  GetFallDistance = function() return I.worldField(native.critState, "fall") end,
  IsInWater = function() return I.worldField(native.critState, "inWater") end,
  IsInLava = function() return I.worldField(native.critState, "inLava") end,
  IsClimbing = function() return I.worldField(native.critState, "climbing") end,
  IsSwimming = function() return I.worldField(native.playerInfo, "swimming") end,
  -- CritPossible(): a hit right now would be a critical hit (the same checks as Minecraft):
  -- falling, not on the ground, not climbing, not in water, not blind, not riding, not sprinting, attack charged > 90%.
  CritPossible = function(minCharge)
    if not native.inGame() then return nil end
    local c = native.critState()
    return c.fall > 0 and not c.onGround and not c.climbing and not c.inWater and not c.blind
      and not c.passenger and not c.sprinting and c.charge > (minCharge or 0.9)
  end,
  -- GetCritState(): the raw data a crit decision needs, so code can do its own math:
  -- {Fall, VelocityY, OnGround, InWater, InLava, Climbing, InWeb, Levitation, Flying, Gliding, Riding, Blind, Sprinting, Charge, JumpDown}
  GetCritState = function()
    if not native.inGame() then return nil end
    local c = native.critState()
    return { Fall = c.fall, VelocityY = c.vy, OnGround = c.onGround, InWater = c.inWater, InLava = c.inLava,
      Climbing = c.climbing, InWeb = c.inWeb, Levitation = c.levitation, Flying = c.flying, Gliding = c.gliding,
      Riding = c.passenger, Blind = c.blind, Sprinting = c.sprinting, Charge = c.charge, JumpDown = c.jumpDown }
  end,
  -- MacePossible(): holding a mace and falling far enough for a smash attack (more than 1.5 blocks, not on elytra).
  MacePossible = function()
    if not native.inGame() then return nil end
    local c = native.critState()
    return c.holdingMace and c.mace
  end,
  HasEffect = function(effect)
    if not native.inGame() then return false end
    local id = idOf(effect, "effect"); if not id:find(":") then id = "minecraft:" .. id:lower() end
    for _, e in ipairs(native.playerEffects()) do if e.id == id then return true, e.level, e.seconds end end
    return false
  end,
  AddClientEffect = function(effect, seconds, level) native.playerEffectClient(idOf(effect, "effect"), seconds or 30, level or 1) end,
  RemoveClientEffect = function(effect) native.playerEffectClient(idOf(effect, "effect"), 0, 1) end,
  Respawn = function() native.playerRespawn() end,
  RunCommand = function(cmd) native.playerCommand(tostring(cmd)) end,
  InGame = function() return native.inGame() end,
  -- SetSpeedMode(Enum.SpeedMode.Velocity, 2): Attribute, Velocity, CFrame, Effect or Strafe. nil turns it off.
  SetSpeedMode = function(mode, value) native.speedMode(mode and idOf(mode, "mode") or "", value or 2) end,
  -- SetFlyMode(Enum.FlyMode.CFrame, 1): Creative, Velocity, CFrame, Glide or Jetpack. nil turns it off.
  SetFlyMode = function(mode, value) native.flyMode(mode and idOf(mode, "mode") or "", value or 1) end,
  GetMovementModes = function() local sm, sv, fm, fv = native.movementModes(); return { Speed = sm, SpeedValue = sv, Fly = fm, FlyValue = fv } end,
  ResetMovement = function() native.speedMode("", 1); native.flyMode("", 1) end,
})

-- ---------------------------------------------------------------------------
-- ItemService
local ItemMT = {}

-- Validate a player slot or a player item. Container item numbers use a different coordinate system.
function I.playerSlot(slot, what, limit)
  if type(slot) == "table" then
    check(slot.PlayerSlot == nil, what .. ": use a player slot, not a container item")
    slot = slot.Slot
  end
  slot = tonumber(slot)
  check(slot and slot % 1 == 0 and slot >= 1 and slot <= (limit or 41),
    what .. ": expected an integer slot from 1 to " .. (limit or 41))
  return slot
end

-- Map the documented outside click (-1) to the native menu's outside slot (0).
function I.menuSlot(slot)
  slot = tonumber(slot)
  check(slot and slot % 1 == 0 and slot >= -1, "InventoryService: expected a menu slot (1-based), or -1 outside")
  return slot == -1 and 0 or slot
end

local toolType, toolTier
-- ToolType: pickaxe, axe, shovel, hoe, sword, shears, spear, mace, trident or "none". ToolTier: wood, stone, copper, iron, gold, diamond, netherite or "none".
local toolKinds = { "pickaxe", "shovel", "hoe", "sword", "spear", "axe" }
toolType = function(id)
  local name = id:gsub("^.*:", "")
  for _, k in ipairs(toolKinds) do if name:sub(-#k - 1) == "_" .. k then return k end end
  if name == "shears" or name == "mace" or name == "trident" then return name end
  return "none"
end
local tiers = { wooden = "wood", stone = "stone", copper = "copper", iron = "iron", golden = "gold", diamond = "diamond", netherite = "netherite" }
toolTier = function(id)
  if toolType(id) == "none" then return "none" end
  return tiers[(id:gsub("^.*:", ""):match("^(%a+)_"))] or "none"
end
local function itemObj(d)
  if not d or d.empty then return d and setmetatable({ Slot = d.slot, Id = "minecraft:air", Count = 0, Empty = true, Name = "Air", Kind = "none" }, ItemMT) or nil end
  local it = {
    Slot = d.slot, Id = d.id, Name = d.name, Count = d.count, Kind = d.kind, Empty = false,
    Durability = d.maxDamage and (d.maxDamage - d.damage) or nil, MaxDurability = d.maxDamage, Damage = d.damage,
    Enchantments = d.enchantments or {}, UseTicks = d.useTicks, Stackable = d.stackable, Charged = d.charged, ChargeTicks = d.chargeTicks,
    ToolType = toolType(d.id), ToolTier = toolTier(d.id),
  }
  -- extra data from Java (Rarity, MaxStack, Food, Lore, AttackDamage, AttackSpeed, Components...)
  for k, v in pairs(d) do if type(k) == "string" and k:match("^%u") and it[k] == nil then it[k] = v end end
  return setmetatable(it, ItemMT)
end
-- q: an item object (same Key), a filter table {Id=, Name=, Key=, Kind=, Slot=, Lore=}, a function, an Enum,
-- or a string (kind, id, exact name, or part of the id).
local function matches(it, q)
  if not it or it.Empty then return false end
  if type(q) == "function" then return q(it) end
  if I.isEnumItem(q) then
    if q.EnumType == "ItemKind" then return it.Kind == q.Value end
    return it.Id == q.Value
  end
  if type(q) == "table" then
    if getmetatable(q) == ItemMT then return q.Key ~= nil and it.Key == q.Key or (q.Key == nil and it.Id == q.Id and it.Name == q.Name) end
    if q.Key ~= nil and it.Key ~= q.Key then return false end
    local id = I.isEnumItem(q.Id) and q.Id.Value or q.Id
    if id ~= nil and it.Id ~= id and it.Id ~= "minecraft:" .. tostring(id) then return false end
    if q.Name ~= nil and it.Name ~= q.Name then return false end
    if q.Kind ~= nil and it.Kind ~= (I.isEnumItem(q.Kind) and q.Kind.Value or tostring(q.Kind)) then return false end
    if q.Slot ~= nil and it.Slot ~= q.Slot then return false end
    if q.Lore ~= nil then
      local found = false
      for _, line in ipairs(it.Lore or {}) do if tostring(line):find(q.Lore, 1, true) then found = true break end end
      if not found then return false end
    end
    return true
  end
  q = tostring(q):lower()
  if it.Kind == q then return true end
  if it.Id == q or it.Id == "minecraft:" .. q:gsub(" ", "_") then return true end
  if it.Name:lower() == q then return true end
  return it.Id:find(q:gsub(" ", "_"), 1, true) ~= nil
end
local function allItems() return native.inGame() and wrapList(native.invItems(), itemObj) or list({}) end
local function findItem(q)
  local items = allItems()
  if #items == 0 then return nil end
  if getmetatable(q) == ItemMT and q.PlayerSlot == nil and matches(items[q.Slot], q) then return items[q.Slot] end
  local sel = native.selectedSlot()
  if matches(items[sel], q) then return items[sel] end
  for i = 1, 9 do if matches(items[i], q) then return items[i] end end
  for i = 10, 41 do if matches(items[i], q) then return items[i] end end
end

local ItemService
function I.selectHotbar(slot)
  local previous = native.selectedSlot and native.selectedSlot()
  native.setSelectedSlot(slot)
  if previous ~= slot then I.selectionTick = ticks() end
end
-- Select an optional query and return the hand to use, or nil if no matching item exists.
function I.useHand(q, hand)
  if q ~= nil then
    local item = ItemService.SelectItem(q)
    if not item then return nil end
    if item.Slot == 41 and not hand then return "off" end
  end
  return hand and tostring(hand) or "main"
end
ItemService = service("ItemService", {
  GetItems = allItems,
  -- WriteBook(pages, title?): writes the book and quill in your hand ({"page 1", "page 2", ...}, up to 100 pages of
  -- 1024 characters). With a title (up to 32 characters) the book is signed. Returns the number of pages.
  WriteBook = function(pages, title)
    check(type(pages) == "table", "WriteBook: give a list of pages")
    local t = {}
    for i, p in ipairs(pages) do t[i] = (tostring(p):gsub(string.char(1), "")) end
    return native.bookWrite(table.concat(t, string.char(1)), title and tostring(title) or nil)
  end,
  -- GetItem(slot): returns the player item at slot 1-41, or nil for an empty slot or outside a world.
  GetItem = function(slot)
    if not native.inGame() then return nil end
    return itemObj(native.invItem(I.playerSlot(slot, "GetItem")))
  end,
  GetHeldItem = function()
    local slot = native.selectedSlot()
    if slot then return itemObj(native.invItem(slot)) end
  end,
  FindItem = findItem,
  FindItems = function(q) local out = {} for _, it in ipairs(allItems()) do if matches(it, q) then out[#out + 1] = it end end return list(out) end,
  CountItem = function(q) local n = 0 for _, it in ipairs(allItems()) do if matches(it, q) then n = n + it.Count end end return n end,
  HasItem = function(q) return findItem(q) ~= nil end,
  SelectSlot = function(slot) I.selectHotbar(I.playerSlot(slot, "SelectSlot", 9)) end,
  GetSelectedSlot = function() return native.selectedSlot() end,
  -- Puts the item in the hand: selects it on the hotbar, or swaps it from the backpack into the current slot.
  SelectItem = function(q)
    local it
    if q == nil then it = ItemService.GetHeldItem() else it = findItem(q) end
    if not it then return nil end
    if it.Slot <= 9 then I.selectHotbar(it.Slot); return it end
    if it.Slot == 41 then return it end
    local target = native.selectedSlot()
    native.swapToHotbar(it.Slot, target)
    waitTicks(2)
    if not native.inGame() or native.selectedSlot() ~= target then return nil end
    local held = ItemService.GetItem(target)
    return matches(held, it) and held or nil
  end,
  -- Packets, not mouse clicks: these work with a menu open too. q (optional) first puts that item in the hand.
  -- Interact = use (the targeted entity, then the targeted block, then the item: cast the rod, throw, place).
  -- Returns local "entity", "block", "item", "busy" or "none" (false when q was not found).
  Interact = function(q, hand)
    hand = I.useHand(q, hand)
    if not hand then return false end
    return I.actionCall("itemInteract", hand, false)
  end,
  -- UseItem(q, hand): only the item itself (never the block or entity in front of you).
  UseItem = function(q, hand)
    hand = I.useHand(q, hand)
    if not hand then return false end
    return native.itemInteract(hand, true)
  end,
  -- Hit = attack the targeted entity, start breaking the targeted block, or swing. Returns "entity", "block" or "none".
  Hit = function(q) if q ~= nil and not ItemService.SelectItem(q) then return false end return native.itemHit() end,
  -- InteractStart: starts using the item (eat, drink, draw a bow, charge a trident, block with a shield)
  -- and keeps using it until InteractStop, even with a menu open.
  InteractStart = function(q, hand)
    hand = I.useHand(q, hand)
    if not hand then return false end
    local what = native.itemInteractStart(hand, true)
    return what
  end,
  InteractStop = function() native.itemInteractStop() end,
  Swing = function(hand) native.itemSwing(hand and tostring(hand) or "main") end,
  UseOffhand = function() return native.itemInteract("off", false) end,
  StopUsing = function() native.itemInteractStop(); native.releaseUse() end,
  IsUsing = function() if not native.inGame() then return false, 0 end return native.usingItem() end,
  GetAttackCharge = function() if not native.inGame() then return nil end return native.attackCharge() end,
  GetCooldown = function(slot)
    if not native.inGame() then return nil end
    return native.itemCooldown(I.playerSlot(slot or native.selectedSlot(), "GetCooldown"))
  end,
  DropItem = function(all) native.dropSelected(all == true) end,
  SwapHands = function() native.swapHands() end,
  -- GetMiningSpeed(item or slot, block): how fast that item breaks the block (1 = hand). Second value: whether it drops.
  GetMiningSpeed = function(item, a, b, c)
    if not native.inGame() then return nil end
    local slot = I.playerSlot(item or native.selectedSlot(), "GetMiningSpeed")
    local x, y, z = xyz(a, b, c, "GetMiningSpeed")
    return native.miningSpeed(slot, x, y, z)
  end,
  -- CanHarvest(item or slot, block): true when breaking the block with that item drops it.
  CanHarvest = function(item, a, b, c)
    if not native.inGame() then return nil end
    local slot = I.playerSlot(item or native.selectedSlot(), "CanHarvest")
    local x, y, z = xyz(a, b, c, "CanHarvest")
    local _, ok = native.miningSpeed(slot, x, y, z)
    return ok
  end,
})

-- Item fields (from ItemService, InventoryService, entity.MainHand...).
-- @field Item.Slot (number): 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand. Menu items use 1-based menu slots instead.
-- @field Item.MenuId (number or nil): ID of the menu that supplied this item, including empty slots.
-- @field Item.PlayerSlot (boolean or nil): true for a menu slot backed by the player inventory. Use InventoryService.GetPlayerSlot(Slot) for its player index.
-- @field Item.Id (string): "minecraft:diamond_sword".
-- @field Item.Name (string): the name shown (a custom name when it has one; HasCustomName).
-- @field Item.Count (number): how many in the stack; MaxStack is the most a stack holds.
-- @field Item.Empty (boolean): true for an empty slot.
-- @field Item.Key (string): the same for items with the same id and data (name, lore, enchantments); durability does not count.
-- @field Item.Durability (number): uses left; MaxDurability, Damage, DurabilityPercent, Unbreakable.
-- @field Item.ToolType (string): "pickaxe", "axe", "shovel", "hoe", "sword" or "none"; Kind is a wider kind ("bow", "food"...).
-- @field Item.Enchantments (list): {Id, Level}; Glint, Enchantable, RepairCost.
-- @field Item.Lore (list of string): its lore lines.
-- @field Item.Food (table or nil): {Nutrition, Saturation, CanAlwaysEat} for food.
-- @field Item.AttackDamage (number): also AttackSpeed.
-- @field Item.EquipSlot (string): armour: "Head", "Chest", "Legs", "Feet"; ArmorValue, ArmorToughness.
-- @field Item.IsBlock (boolean): true for blocks you can place; BlockId is the block.
-- @field Item.Effects (list): potions and tipped arrows: {Id, Level, Duration}.
-- @field Item.Contents (list): shulker boxes and bundles: the stacks inside.
-- @field Item.Cooldown (number): 0-1, the item cooldown (ender pearls, shields...).
-- @field Item.Components (table): every data component as text; CustomData is the custom_data tag.
-- @method Item:Select(): puts it in your hand (hotbar slot, or swaps it into the hotbar). Returns true when it is held.
-- @method Item:Interact(): selects it and uses it (right click).
-- @method Item:Hit(): selects it and attacks with it (left click).
-- @method Item:InteractStart(): selects it and starts holding use (bow, food, shield).
-- @method Item:InteractStop(): lets go of use.
-- @method Item:Refresh(): the item in its slot now.
-- Methods on item objects: item:Select(), item:Interact(), item:Hit(), item:InteractStart(), item:InteractStop().
ItemMT.__index = {
  Select = function(it) return ItemService.SelectItem(it) end,
  Interact = function(it) return ItemService.Interact(it) end,
  Hit = function(it) return ItemService.Hit(it) end,
  InteractStart = function(it) return ItemService.InteractStart(it) end,
  InteractStop = function() ItemService.InteractStop() end,
  Refresh = function(it)
    if it.PlayerSlot ~= nil then
      if not native.inGame() or it._session ~= I.session or it.MenuId ~= native.containerInfo().id then return nil end
      return Services.InventoryService.GetContainerItem(it.Slot)
    end
    return ItemService.GetItem(it.Slot)
  end,
}

-- Convert one raw menu entry into a snapshot with the menu's 1-based slot and identity.
function I.menuItem(d, id)
  local item = itemObj(d)
  item.PlayerSlot, item.MenuId, item._session = d.playerSlot == true, id, I.session
  return item
end

-- ---------------------------------------------------------------------------
-- InventoryService
local function clickType(t)
  if t == nil then return "pickup" end
  if I.isEnumItem(t) then return t.Value end
  return tostring(t)
end
-- Validate a physical menu slot. Unlike a click, a read cannot address the space outside the window.
function I.menuIndex(slot, caller)
  slot = tonumber(slot)
  check(slot and slot >= 1 and slot % 1 == 0, caller .. ": expected a positive integer menu slot")
  if not native.inGame() then return nil end
  local menu = native.containerInfo()
  check(slot <= menu.slots, caller .. ": slot " .. slot .. " is outside this menu (1-" .. menu.slots .. ")")
  return slot, menu
end

do
  local map, last, session
  -- Invert the native player-to-menu mapping once per menu, including empty slots and the offhand.
  function I.lookupPlayerSlot(index, menu)
    if menu.ghost then return nil end
    if not last or session ~= I.session or last.id ~= menu.id or last.type ~= menu.type or last.slots ~= menu.slots then
      local slots = {}
      for i = 1, 41 do
        local slot = native.containerPlayerSlot(i)
        if slot then slots[slot] = i end
      end
      map, last, session = slots, menu, I.session
    end
    return map[index]
  end
end
-- Return the current container summary after the caller has checked that a world is active.
function I.containerSnapshot()
  local c = native.containerInfo()
  return { Id = c.id, Type = c.type, Title = c.title, SlotCount = c.slots, IsPlayerInventory = c.isPlayerInventory, Ghost = c.ghost }
end
local SavedScreen = {}
SavedScreen.__index = SavedScreen
SavedScreen.__tostring = function(s) return "SavedScreen(" .. tostring(s.Title) .. ")" end
I.SavedScreen = SavedScreen
-- saved:Restore(): show the window again without asking the server. Returns false after changing worlds or dying.
-- The server does not reopen it. If the server closed the container meanwhile, clicks in it do nothing there.
function SavedScreen:Restore() return native.invRestoreScreen(self.Id) == true end
-- saved:Discard(): forget the window. One script can keep 16.
function SavedScreen:Discard() native.invDiscardScreen(self.Id) end
local InventoryService
InventoryService = service("InventoryService", {
  Open = function() native.invOpen() end,
  -- Close({nopackets = true}) closes only on the client; the server still thinks the container is open.
  Close = function(opts) native.invClose(type(opts) == "table" and (opts.nopackets or opts.noPackets) == true) end,
  CloseInventory = function(opts) native.invClose(type(opts) == "table" and (opts.nopackets or opts.noPackets) == true) end,
  IsOpen = function() return native.invIsOpen() end,
  -- SaveScreen(): remember the open chest, inventory or other container window. Returns a SavedScreen or nil.
  -- saved:Restore() shows it again later, even after Close({nopackets = true}). Works until you change worlds or press Clear.
  SaveScreen = function()
    local id, container, title = native.invSaveScreen()
    return id and setmetatable({ Id = id, ContainerId = container, Title = title }, I.SavedScreen) or nil
  end,
  -- GetContainer() returns the active menu, or nil outside a world.
  GetContainer = function()
    if not native.inGame() then return nil end
    return I.containerSnapshot()
  end,
  GetItems = function() return allItems() end,
  -- GetContainerItem(slot): returns the menu Item at a 1-based slot, including Empty, PlayerSlot and MenuId.
  -- Returns nil outside a world. Use ItemService.GetItem for player slot numbers.
  GetContainerItem = function(slot)
    local index, menu = I.menuIndex(slot, "GetContainerItem")
    if not index then return nil end
    local entry = native.containerItems()[index]
    check(entry and entry.slot == index, "GetContainerItem: menu slot " .. index .. " is no longer available")
    return I.menuItem(entry, menu.id)
  end,
  -- GetPlayerSlot(menuSlot): returns the player slot (1-41) for a 1-based menu slot, even if empty.
  -- Returns nil for non-player slots, ghost inventories or outside a world. Inverse of GetContainerSlot.
  GetPlayerSlot = function(menuSlot)
    local index, menu = I.menuIndex(menuSlot, "GetPlayerSlot")
    if not index then return nil end
    return I.lookupPlayerSlot(index, menu)
  end,
  GetContainerItems = function()
    local out = {}
    if not native.inGame() then return list(out) end
    local id = native.containerInfo().id
    for i, d in ipairs(native.containerItems()) do out[i] = I.menuItem(d, id) end
    return list(out)
  end,
  Find = function(q) local it = findItem(q); return it and it.Slot or nil, it end,
  Click = function(slot, button, mode) return native.containerClick(I.menuSlot(slot), button or 0, clickType(mode)) end,
  -- ClickSlot(slot, Enum.UserInputType.MouseButton1 / 2, shift): clicks a slot of the open chest, furnace, etc. like the mouse.
  -- Slot numbers are the yellow ones from the debug option (1 = first slot of the container).
  ClickSlot = function(slot, button, shift)
    if I.isEnumItem(button) then button = button.Value:match("^mouse(%d)$") or button.Name:match("^M(%d)$") or false end
    local b = button == nil and 1 or tonumber(button)
    check(b == 1 or b == 2, "ClickSlot: button 1 (left) or 2 (right)")
    if shift then return native.containerClick(I.menuSlot(slot), b - 1, "quick_move") end
    return native.containerClick(I.menuSlot(slot), b - 1, "pickup")
  end,
  ShiftClickSlot = function(slot) return native.containerClick(I.menuSlot(slot), 0, "quick_move") end,
  -- Player slot (1-9 hotbar, 10-36 backpack, ...) -> its number in the open container, so you can click your own items too.
  -- GetContainerSlot(playerSlot) returns the menu index for player slot 1-41, or nil if unavailable or outside a world.
  GetContainerSlot = function(playerSlot)
    local slot = I.playerSlot(playerSlot, "GetContainerSlot")
    if not native.inGame() then return nil end
    return native.containerPlayerSlot(slot)
  end,
  ClickPlayerSlot = function(playerSlot, button, shift)
    local slot = native.containerPlayerSlot(I.playerSlot(playerSlot, "GetContainerSlot"))
    check(slot ~= nil, "ClickPlayerSlot: this player slot is not shown in the open window")
    return InventoryService.ClickSlot(slot, button, shift)
  end,
  QuickMove = function(slot) return native.containerClick(I.menuSlot(slot), 0, "quick_move") end,
  Drop = function(slot, all) return native.containerClick(I.menuSlot(slot), all and 1 or 0, "throw") end,
  Swap = function(slot, hotbar)
    local target = hotbar == 41 and 41 or I.playerSlot(hotbar or 1, "Swap", 9)
    return native.containerClick(I.menuSlot(slot), target - 1, "swap")
  end,
  Move = function(from, to)
    check(native.inGame(), "InventoryService.Move: join a world first")
    local size = native.containerInfo().slots
    from, to = I.playerSlot(from, "Move", size), I.playerSlot(to, "Move", size)
    if from == to then return end
    native.containerClick(from, 0, "pickup")
    native.containerClick(to, 0, "pickup")
    native.containerClick(from, 0, "pickup")
  end,
  -- Player inventory helper: swaps a backpack slot (10-36) into a hotbar slot (1-9).
  MoveToHotbar = function(slot, hotbar)
    native.swapToHotbar(I.playerSlot(slot, "MoveToHotbar"), I.playerSlot(hotbar or native.selectedSlot(), "MoveToHotbar", 9))
  end,
  -- Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet..head), 41 offhand. These work with no menu open
  -- (inventory clicks are packets) and with a chest open. An item object works as a slot too.
  -- MoveItem(from, to, count?): moves the stack (or count items) to another slot; a different item there swaps places.
  -- Returns the local moved count. A click can be corrected by the server later.
  MoveItem = function(from, to, count)
    return I.actionCall("invMove", I.playerSlot(from, "MoveItem"), I.playerSlot(to, "MoveItem"), count)
  end,
  -- SwapSlots(a, b): two slots trade places.
  SwapSlots = function(a, b)
    return native.invMove(I.playerSlot(a, "SwapSlots"), I.playerSlot(b, "SwapSlots"))
  end,
  -- ToOffhand(slot or item): puts that item in the offhand (the offhand item goes to its slot).
  ToOffhand = function(slot)
    if type(slot) == "table" and slot.Slot then slot = I.playerSlot(slot, "ToOffhand") end
    if type(slot) ~= "number" then local it = findItem(slot); check(it, "ToOffhand: no such item"); slot = it.Slot end
    check(slot ~= 41, "ToOffhand: that is the offhand slot")
    native.invOffhand(I.playerSlot(slot, "Offhand", 40))
  end,
  -- FromOffhand(slot?): takes the offhand item out into that slot (default: the first empty backpack or hotbar slot).
  FromOffhand = function(slot)
    if slot == nil then
      local items = allItems()
      check(#items > 0, "FromOffhand: join a world first")
      for _, i in ipairs({ 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 1, 2, 3, 4, 5, 6, 7, 8, 9 }) do
        if items[i].Empty then slot = i break end
      end
      check(slot, "FromOffhand: the inventory is full")
    end
    native.invOffhand(I.playerSlot(slot, "Offhand", 40))
  end,
  CountItem = function(q) return ItemService.CountItem(q) end,
  -- GetInventory(): every non-empty slot as {Name, Id, Slot, Count, IsDurable, Durability, MaxDurability, Unbreakable}.
  -- Durability is -1 for items that do not wear out and for unbreakable ones.
  GetInventory = function()
    local out = {}
    if not native.inGame() then return list(out) end
    for _, d in ipairs(native.invItems()) do
      if not d.empty then
        local it = itemObj(d)
        it.Unbreakable = d.Unbreakable == true or d.unbreakable == true
        it.IsDurable = d.durable == true or (d.maxDamage or 0) > 0 or it.Unbreakable
        it.Durability = (d.maxDamage and not it.Unbreakable) and (d.maxDamage - d.damage) or -1
        out[#out + 1] = it
      end
    end
    return list(out)
  end,
  -- InventoryMove({from, to}) or InventoryMove(from, to): moves between player slots without opening the inventory.
  InventoryMove = function(a, b)
    local from, to = a, b
    if type(a) == "table" then from = a[1] or a.fromSlot or a.from; to = a[2] or a.toSlot or a.to end
    check(type(from) == "number" and type(to) == "number", "InventoryMove: give {fromSlot, toSlot}")
    return InventoryService.MoveItem(from, to)
  end,
  SelectSlot = function(slot) I.selectHotbar(I.playerSlot(slot, "SelectSlot", 9)) end,
  GetSelectedSlot = function() return native.selectedSlot() end,
  -- EquipItem(q, hotbarSlot): finds an item, moves it to the hotbar if needed and selects it.
  EquipItem = function(q, hotbar)
    local it = findItem(q)
    if not it then return nil end
    local target = I.playerSlot(hotbar or native.selectedSlot(), "EquipItem", 9)
    if it.Slot ~= target then
      if it.Slot <= 9 and not hotbar then target = it.Slot else native.invMove(it.Slot, target) end
    end
    I.selectHotbar(target)
    return target
  end,
})

;(function()
-- OnItemAmountChange(old, new, item): the count of one kind of item changed (picked up, fished, eaten, used, dropped).
-- A kind is the item's Key: same id AND same data (name, lore, enchantments...), so two papers with different names
-- are two kinds. item is the stack that changed (the new one when something was added), or {Id, Name, Key, Count = 0}
-- when the last one is gone. Count only the same kind with ItemService.CountItem(item).
local OnItemAmountChange = Signal.new()
-- Return the stack key shared by matching items across player slots.
local function stackKeyOf(d) return d.Key or (d.id .. "|" .. tostring(d.name)) end
local OnSlotChanged, OnContainerSlotChanged = Signal.new(), Signal.new()

-- Compare two slot snapshots. The native stack key deliberately excludes damage.
local function slotChanged(a, b)
  return a.empty ~= b.empty or a.id ~= b.id or a.name ~= b.name or a.Key ~= b.Key
    or a.count ~= b.count or a.damage ~= b.damage or a.maxDamage ~= b.maxDamage
end

-- Publish a slot delta with separate before/after objects so handlers cannot change the next comparison.
local function slotDeltas(signal, before, after, menuId)
  for i, d in ipairs(after) do
    local prev = before[i]
    if prev and slotChanged(prev, d) then
      if menuId then
        signal:Fire(d.slot, I.menuItem(table.deepclone(prev), menuId), I.menuItem(table.deepclone(d), menuId), menuId)
      else
        signal:Fire(d.slot, itemObj(table.deepclone(prev)), itemObj(table.deepclone(d)))
      end
      if not signal:HasConnections() then break end
    end
  end
end

-- Count stacks only when the total-count signal has listeners. Reuse an existing slot snapshot on first use.
local function summarize(current)
  local totals, slots = {}, {}
  for _, d in ipairs(current) do
    if not d.empty then
      local k = stackKeyOf(d)
      totals[k] = (totals[k] or 0) + d.count
      slots[d.slot] = { key = k, count = d.count, data = d }
    end
  end
  return totals, slots
end

I.poll({ OnItemAmountChange, OnSlotChanged }, 1, function()
  local last
  return function()
    if native.inGame() then
      local current = native.invItems()
      if last and last.session ~= I.session then last = nil end
      if last and OnSlotChanged:HasConnections() then slotDeltas(OnSlotChanged, last.items, current) end
      if not OnItemAmountChange:HasConnections() then
        last = { items = current, session = I.session }
        return
      end
      local totals, slots = summarize(current)
      if last and not last.totals then last.totals, last.slots = summarize(last.items) end
      if last then
        -- the slot that changed for a kind: grew when the total grew, shrank (or emptied) when it shrank
        local function changedSlot(k, grew)
          local best
          for slot, cur in pairs(slots) do
            if cur.key == k then
              local before = last.slots[slot]
              local was = before and before.key == k and before.count or 0
              if (grew and cur.count > was) or (not grew and cur.count < was) then best = cur break end
            end
          end
          if not best then for _, cur in pairs(slots) do if cur.key == k then best = cur break end end end
          return best
        end
        for k, n in pairs(totals) do
          local o = last.totals[k] or 0
          if o ~= n then
            local c = changedSlot(k, n > o)
            OnItemAmountChange:Fire(o, n, itemObj(c.data))
          end
        end
        for k, o in pairs(last.totals) do
          if totals[k] == nil then
            local old
            for _, prev in pairs(last.slots) do if prev.key == k then old = prev.data break end end
            local it = itemObj(old)
            it.Count, it.Empty = 0, true
            OnItemAmountChange:Fire(o, 0, it)
          end
        end
      end
      last = { totals = totals, slots = slots, items = current, session = I.session }
    else
      last = nil
    end
  end
end, true)
-- OnItemAmountChange(old, new, item) fires when the total count for a stack key changes.
ItemService.OnItemAmountChange = OnItemAmountChange
-- OnSlotChanged(slot, before, after) compares player slots 1-41 each tick. Both Items include Empty.
-- Detects moves, stack data, counts and damage changes. The first snapshot is silent.
InventoryService.OnSlotChanged = OnSlotChanged

I.poll({ OnContainerSlotChanged }, 2, function()
  local previous, menuId, session
  return function()
    if not native.inGame() or not native.invIsOpen() then previous = nil return end
    local menu = native.containerInfo()
    if menu.ghost then previous = nil return end
    local current = native.containerItems()
    if previous and session == I.session and menu.id == menuId and #current == #previous then
      slotDeltas(OnContainerSlotChanged, previous, current, menuId)
    end
    previous, menuId, session = current, menu.id, I.session
  end
end, true)
-- OnContainerSlotChanged(slot, before, after, menuId) compares an open real menu every two ticks.
-- Slots start at 1. Both Items include Empty and PlayerSlot. A new menu starts with a silent snapshot.
InventoryService.OnContainerSlotChanged = OnContainerSlotChanged
end)()

-- ---------------------------------------------------------------------------
-- PacketService
local function packet(name, id, desc) return { Name = name, PacketId = id or name, Description = desc } end
local sentThisTick, sentTick = 0, -1
-- Count a send or replay against the shared per-tick allowance.
function I.packetBudget()
  if ticks() ~= sentTick then sentTick = ticks(); sentThisTick = 0 end
  check(sentThisTick < 40, "PacketService: limit 40 packets per tick")
  sentThisTick = sentThisTick + 1
end

-- Encode packet fields without rounding doubles or turning NaN into a missing field.
function I.packetJson(fields)
  check(type(fields) == "table", "PacketService: expected a table of fields")
  local seen = {}
  local function encode(v, depth)
    check(depth < 24, "PacketService: fields are nested too deeply")
    if type(v) == "number" then
      check(v == v and math.abs(v) < math.huge, "PacketService: expected a finite number")
      return string.format("%.17g", v)
    end
    if type(v) ~= "table" then return I.jsonEncode(v) end
    check(not seen[v], "PacketService: fields contain a cycle")
    seen[v] = true
    local out, n, array = {}, #v, #v > 0
    for k in pairs(v) do
      if type(k) ~= "number" or k ~= floor(k) or k < 1 or k > n then array = false break end
    end
    if array or (depth > 0 and next(v) == nil) then
      for i = 1, n do out[i] = encode(v[i], depth + 1) end
      seen[v] = nil
      return "[" .. table.concat(out, ",") .. "]"
    end
    for k, x in pairs(v) do
      out[#out + 1] = I.jsonEncode(tostring(k)) .. ":" .. encode(x, depth + 1)
    end
    seen[v] = nil
    return "{" .. table.concat(out, ",") .. "}"
  end
  return encode(fields, 0)
end

-- Accept both a captured summary and a predefined packet descriptor.
function I.packetName(p)
  local name = p
  if type(p) == "table" then name = p.PacketId or p.Name end
  check(type(name) == "string" and name:find("%S"), "PacketService: expected a packet id")
  return name
end

-- Warn about a packet name that can never match. A typo would otherwise look like a hook that does nothing.
local packetHints = { hit = "attack", damage = "attack", swing = "punch", swing_hand = "punch", arm = "punch" }
function I.checkPacketName(where, name, dir, exact)
  local ok, all = pcall(function() return Enum.Packet.GetEnumItems() end)
  if not ok or #all == 0 or type(name) ~= "string" then return end
  local low = name:lower():gsub("minecraft:", "")
  if low == "" or low == "*" then return end
  local other
  for _, x in ipairs(all) do
    local match = x.Value == low or not exact and x.Value:find(low, 1, true) ~= nil
    if not match and not exact then
      for class in x.Class:gmatch("[^, ]+") do if class:lower() == low then match = true end end
    end
    if match then
      if dir == "both" or x.Type == "both" or x.Type == dir then return end
      other = other or x
    end
  end
  local hint = packetHints[low]
  if other and not hint then
    native.log("WARN", where .. ": " .. other.Value .. " is an " .. (other.Type == "out" and "outgoing" or "incoming")
      .. ' packet. Use direction "' .. other.Type .. '".')
  else
    native.log("WARN", where .. ': no packet matches "' .. name .. '".' .. (hint and ' Did you mean "' .. hint .. '"?' or "")
      .. " Type Enum.Packet. to see all names.")
  end
end

-- Return a numeric capture id or explain how to obtain one for a signal.
function I.packetId(p)
  if type(p) == "table" then
    check(p.Id ~= nil, "PacketService: missing Id. Call StartCapture() before receiving signals or use HookPacket.")
    p = p.Id
  end
  local id = tonumber(p)
  check(id and id > 0 and id < math.huge and id == floor(id), "PacketService: expected a packet from GetPackets or Create, or its Id")
  return id
end

local PacketSent, PacketReceived
do
  local filter, direction, active
  -- Create a reusable network signal. Reconnecting after StopListening must also work
  -- when older callbacks are still connected to this very signal.
  function I.packetSignal(start, idle)
    local s = Signal.new()
    s.onIdle = idle
    local function subscribe(method)
      return I.bound(s, function(self, fn)
        check(type(fn) == "function", "Connect: expected a function")
        start()
        local c = method(self, fn)
        if not Signal.DisconnectAll and method == Signal.Connect then
          -- Older dispatchers lack the last-disconnect callback.
          local off = c.Disconnect
          c.Disconnect = function()
            if not c.Connected then return end
            off()
            if not s:HasConnections() then idle() end
          end
          c.disconnect = c.Disconnect
        end
        return c
      end)
    end
    s.Connect, s.Once = subscribe(Signal.Connect), subscribe(Signal.Once)
    s.connect, s.once = s.Connect, s.Once
    return s
  end
  -- Subscribe once for both packet directions.
  local function listen()
    if active then return end
    native.packetSubscribe(true, filter, direction)
    active = true
  end
  -- Apply name and direction filters even when listening is paused.
  function I.packetFilter(name, dir)
    if name ~= nil then name = I.packetName(name) end
    if I.isEnumItem(dir) then dir = dir.Value end
    native.packetSubscribe(active, name, dir)
    filter, direction = name, dir
  end
  -- Pause both signals without removing the script's callbacks.
  function I.stopPackets()
    native.packetSubscribe(false)
    active = false
  end
  -- Stop feeding the script when both packet signals are idle.
  local function idle()
    if active and not PacketSent:HasConnections() and not PacketReceived:HasConnections() then I.stopPackets() end
  end
  PacketSent = I.packetSignal(listen, idle)
  PacketReceived = I.packetSignal(listen, idle)
  connect("packet", function(dir, name, blocked, flags)
    local id, parent, index, reason, scriptName, hook = native.packetNext()
    local info = { Id = id, BundleId = parent, BundleIndex = index, Reason = reason, Script = scriptName, HookId = hook,
      Name = name, Blocked = blocked, Modified = flags == 1 or flags == 3,
      Bundled = flags == 2 or flags == 3, Direction = dir == "sent" and "out" or "in" }
    if dir == "sent" then PacketSent:Fire(info) else PacketReceived:Fire(info) end
  end)
end
local PacketService = service("PacketService", {
  -- Send(descriptor, ...): send a predefined packet. Send, Resend and Process share a limit of 40 per tick.
  Send = function(p, ...)
    check(p ~= nil, "Send: give a packet, e.g. Services.PacketService.InventoryPackets.InventoryClose")
    local name = type(p) == "table" and p.Name or tostring(p)
    I.packetBudget()
    native.packetSend(name, ...)
  end,
  -- Block(packetId, direction?): drop this id until Unblock, Clear or disconnect. Defaults to outgoing.
  -- The whole id is needed, e.g. "attack" for a hit. An unknown id is reported in the console.
  Block = function(p, dir)
    dir = (I.isEnumItem(dir) and dir.Value) or dir or "out"
    native.packetRule(dir, I.packetName(p), true)
    I.checkPacketName("PacketService.Block", I.packetName(p), dir, true)
  end,
  -- Unblock(packetId, direction?): remove the block for that direction (outgoing by default).
  Unblock = function(p, dir)
    native.packetRule((I.isEnumItem(dir) and dir.Value) or dir or "out", I.packetName(p), false)
  end,
  -- GetBlocks(): active rules across scripts, each with Name, Direction, Mine and Owners (count).
  GetBlocks = function() return list(native.spyRules()) end,
  -- StopListening(): pause this script's packet signals until a new connection is made. Returns nothing.
  StopListening = function() I.stopPackets() end,
  -- SetEventFilter(name?, direction?): limit future signals by id substring and "in" or "out" before queuing.
  -- Call with no arguments to reset. Does not affect hooks or capture. Returns nothing.
  SetEventFilter = function(name, dir) I.packetFilter(name, dir) end,
  -- GetEventStats(): per-script Listening, Delivered, Queued, Pending, Dropped, QueueDropped, ScriptDropped and Busy.
  -- Pending awaits dispatch. Busy counts skipped hook calls, separate from lost signals. Totals last until Clear.
  GetEventStats = function() return native.packetEvents() end,

  -- StartCapture({Budget = 20000}?): record and return a starting id for GetPackets({since = id}).
  -- Budget is the size of this script's view in small packet units. Heavy packets cost more. The buffer is shared.
  -- PacketSent and PacketReceived include Id during capture. Pass the event itself to GetFields or Resend.
  StartCapture = function(options)
    check(options == nil or type(options) == "table", "StartCapture: expected {Budget = 20000}")
    local budget = options and (options.Budget or options.budget)
    check(budget == nil or type(budget) == "number" and budget == floor(budget) and budget >= 1 and budget <= 20000,
      "StartCapture: budget must be an integer from 1 to 20000")
    return native.spyStart(budget)
  end,
  -- StopCapture(): stop recording for this script. The bounded history stays readable.
  StopCapture = function() native.spyStop() end,
  -- ClearCapture(): discard the shared packet history and invalidate saved ids.
  ClearCapture = function() native.spyClear() end,
  -- GetCaptureInfo(): returns Recording, Count, Total, Oldest, Sequence, Readers, Session, Generation, Budget, Cursor and Time.
  -- Time is the current time in seconds on the same clock as captured entries.
  -- Session changes on disconnect. Generation changes on disconnect or ClearCapture().
  GetCaptureInfo = function() return native.spyStats() end,
  -- GetPage(cursor?, limit?): one atomic page of Packets, oldest first, with Cursor, HasMore, Missed and Reset.
  -- Pass the previous Cursor to continue, or GetCaptureInfo().Cursor for future traffic. Default 200, maximum 1000.
  GetPage = function(cursor, limit)
    check(cursor == nil or type(cursor) == "table" and type(cursor.Generation) == "number"
      and type(cursor.Cost) == "number" and type(cursor.Total) == "number", "GetPage: expected a page Cursor")
    limit = limit or 200
    check(type(limit) == "number" and limit == floor(limit) and limit >= 1 and limit <= 1000, "GetPage: limit must be 1..1000")
    local page = native.spyPage(cursor and cursor.Generation or -1, cursor and cursor.Cost or 0, cursor and cursor.Total or 0, limit)
    page.Packets = list(page.Packets)
    return page
  end,
  -- GetPackets({name = "move", direction = "out", since = id, limit = 200, blocked = false}): newest matches,
  -- oldest first. Optional modified and bundled booleans filter edits and bundle children before the limit.
  -- Entries include Id, Direction, Name, Class, Time, Blocked, Modified, Bundled, BundleId and BundleIndex (one-based).
  -- Reason on dropped packets is Block, HookPacket, EventService or Deferred. Hook cancellations include Script and HookId.
  GetPackets = function(o)
    o = o or {}
    local dir = o.direction or o.Direction
    if I.isEnumItem(dir) then dir = dir.Value end
    local blocked = o.blocked
    if blocked == nil then blocked = o.Blocked end
    local modified, bundled = o.modified, o.bundled
    if modified == nil then modified = o.Modified end
    if bundled == nil then bundled = o.Bundled end
    check(modified == nil or type(modified) == "boolean", "GetPackets: modified must be true or false")
    check(bundled == nil or type(bundled) == "boolean", "GetPackets: bundled must be true or false")
    return list(native.spyList(o.since or o.Since, o["until"] or o.Until, o.name or o.Name, dir, o.limit or o.Limit, blocked, modified, bundled))
  end,
  -- GetChanges(packet or id): summary plus Steps in hook order. Each step has Script, HookId and Fields
  -- with Field, Before and After previews. Truncated marks more than 16 steps. HookId 0 denotes Modify.
  GetChanges = function(p) return vecify(native.spyChanges(I.packetId(p))) end,
  -- IsKept(packet or id): true while this id is available in capture, storage or a hook.
  IsKept = function(p)
    local id = type(p) == "table" and p.Id or p
    return tonumber(id) ~= nil and native.spyKept(id)
  end,
  -- GetInfo(packet or id): the stored summary, including Name, Id, Direction and Class. Expired ids raise an error.
  GetInfo = function(p) return native.spyInfo(I.packetId(p)) end,
  -- GetField(packet or id, path, options?): read a field or dotted path such as "change.position.X" or "packets.1.health".
  -- Read payload.Channel for the custom payload channel ID, or payload.brand for the text of minecraft:brand.
  -- For a list or array, {Start = 1, Count = 64} returns a slice and the total length. Maximum 512, one-based.
  -- Example: local bytes, total = ps.GetField(p, "chunkData.buffer", {Start = 1, Count = 32})
  -- Pass true to use the export format, e.g. {Snbt = text} for NBT or {Present = false} for an empty Optional.
  GetField = function(p, field, export)
    check(type(field) == "string" and field ~= "", "GetField: give a field name")
    local id = I.packetId(p)
    if type(export) == "table" then
      local first, count = export.Start or export.start or 1, export.Count or export.count or 64
      check(type(first) == "number" and first == floor(first) and first >= 1 and first <= 2147483647,
        "GetField: Start must be a one-based index")
      check(type(count) == "number" and count == floor(count) and count >= 0 and count <= 512,
        "GetField: Count must be 0..512")
      local slice, total = native.spyField(id, field, false, first, count)
      return vecify(slice), total
    end
    return vecify(native.spyField(id, field, export == true))
  end,
  -- GetEncodedSize(packet or id): payload bytes before packet id, framing and compression. A bundle sums its children.
  -- Runs the packet codec on demand. Some types require an active registry or have no public codec.
  GetEncodedSize = function(p) return native.spySize(I.packetId(p)) end,
  -- GetFields(packet or id, preview?): field table. Pass true for just scalars and vectors. Vectors are Vector3, text is plain, empty optionals are nil.
  -- Large lists show a bounded preview. ToCode uses complete values or reports an error.
  GetFields = function(p, preview) return vecify(native.spyFields(I.packetId(p), preview == true)) end,
  -- GetPacketTypes(filter?, direction?): vanilla Name, Class, Group and Direction ("in" or "out") before capture.
  -- filter matches part of the id or Java class. Group is the declaring package, which may span several phases.
  GetPacketTypes = function(filter, dir)
    check(filter == nil or type(filter) == "string", "GetPacketTypes: expected a name or class substring")
    if I.isEnumItem(dir) then dir = dir.Value end
    return list(native.spyTypes(filter, dir))
  end,
  -- GetProtocolPackets(phase?, direction?): Name, Direction, Phase and numeric WireId from the local protocol.
  -- phase defaults to "play". Other phases are "handshake", "status", "login" and "configuration".
  GetProtocolPackets = function(phase, dir)
    if I.isEnumItem(dir) then dir = dir.Value end
    return list(native.spyProtocol(phase, dir))
  end,
  -- GetFieldSchema(nameOrClass, direction?): fields keyed by name with Type, GenericType, Optional, Nullable,
  -- ElementType for arrays, collections and optionals, and EnumValues for enums or their elements.
  GetFieldSchema = function(nameOrClass, dir)
    if I.isEnumItem(dir) then dir = dir.Value end
    return native.spySchema(tostring(nameOrClass), dir)
  end,
  -- GetFieldTypes(nameOrClass, direction?): field name to Java type. Specify "in" or "out" for shared ids.
  GetFieldTypes = function(nameOrClass, dir)
    if I.isEnumItem(dir) then dir = dir.Value end
    return native.spyFieldTypes(tostring(nameOrClass), dir)
  end,
  -- ToString(packet or id): the packet's Java text representation.
  ToString = function(p) return native.spyText(I.packetId(p)) end,
  -- Resend(packet, changes?): send an outgoing packet or handle an incoming one locally. Changes are optional.
  -- Requires an active play connection. Packets exclusive to other protocol phases are rejected.
  Resend = function(p, changes)
    local id = I.packetId(p)
    I.packetBudget()
    native.spySend(id, changes and I.packetJson(changes) or nil)
  end,
  -- Modify(packet, changes): return a changed copy without sending it. Nested records accept partial tables.
  -- For set_entity_data use {packedItems={Patch={{id=9, value=12}}}} to edit an existing numeric metadata entry.
  -- Use the metadata id (0-254). Its position in the list can differ. The original serializer, order and other values are preserved.
  -- Missing, duplicate and unsupported entries raise an error.
  -- To clear Optional or nullable fields use {Present = false}. Item stacks accept {Id = "minecraft:stone", Count = 2} or {Nbt = snbt}.
  Modify = function(p, changes) return native.spyInfo(native.spyModify(I.packetId(p), I.packetJson(changes or {}))) end,
  -- ReplaySeries(packets, intervalTicks?): validate incoming packets and replay locally starting next tick.
  -- Returns a handle with Cancel(), Status, Completed, Total and Error. Default spacing is one tick.
  -- Zero spacing uses the remaining shared budget. ClearCapture, disconnect and respawn invalidate pending work.
  ReplaySeries = function(packets, intervalTicks)
    check(type(packets) == "table" and #packets > 0 and #packets <= 512, "ReplaySeries: expected 1..512 incoming packets")
    local interval = intervalTicks == nil and 1 or intervalTicks
    check(type(interval) == "number" and interval >= 0 and interval < math.huge and floor(interval) == interval,
      "ReplaySeries: intervalTicks must be a non-negative integer")
    local ids = {}
    for k in pairs(packets) do
      check(type(k) == "number" and k == floor(k) and k >= 1 and k <= #packets, "ReplaySeries: expected a list of packets")
    end
    for i = 1, #packets do
      local p = packets[i]
      local id = I.packetId(p)
      check(type(id) == "number" and id > 0 and id == floor(id), "ReplaySeries: invalid packet at index " .. i)
      local ok, err = pcall(native.spySeriesCheck, id)
      check(ok, "ReplaySeries: packet " .. i .. ": " .. tostring(err))
      ids[i] = id
    end
    local h = { Status = "Pending", Completed = 0, Total = #ids }
    local epoch, due, connection = native.spyEpoch(), ticks() + 1
    local function finish(status, reason)
      h.Status, h.Error = status, reason
      connection.disconnect()
    end
    -- Cancel(): stop future replays and return true if the series was still active.
    function h:Cancel()
      if not connection.Connected() then return false end
      finish("Cancelled")
      return true
    end
    connection = connect("tick", function()
      if native.spyEpoch() ~= epoch then finish("Cancelled", "The world or capture changed") return end
      if ticks() < due then return end
      while connection.Connected() and (sentTick ~= ticks() or sentThisTick < 40) do
        h.Status = "Running"
        I.packetBudget()
        local ok, err = pcall(native.spyProcess, ids[h.Completed + 1])
        if not ok then
          finish("Failed", tostring(err))
          native.log("ERROR", "ReplaySeries: " .. h.Error)
          return
        end
        h.Completed = h.Completed + 1
        if not connection.Connected() then return end
        if h.Completed == #ids then finish("Completed") return end
        if native.spyEpoch() ~= epoch then finish("Cancelled", "The world or capture changed") return end
        due = ticks() + interval
        if interval > 0 then return end
      end
    end)
    return h
  end,
  -- Process(packet): handle an incoming packet locally. Outgoing packets require Resend.
  Process = function(p)
    I.packetBudget()
    native.spyProcess(I.packetId(p))
  end,
  -- Create(nameOrClass, fields?, direction?): build a packet without sending it. Example: Create("set_carried_item", {slot = 0}, "out").
  -- Use "in" or "out" to select a direction for shared ids. Text components accept strings or {Json = json}.
  -- Create("custom_payload", {payload={Channel="minecraft:brand", brand="Luancher"}}, "out") builds an outgoing
  -- brand payload. Use "in" for the incoming direction.
  -- Entity movement delta accepts {xa=1, ya=0, za=0} or {steps={{xa=1, ya=0, za=0, ticks=1}}} in protocol units.
  -- Registry keys and holders accept "registry|id". Use decimal strings for long integers outside Lua's exact range.
  -- NBT fields accept {Snbt = text}. For "bundle" use {packets = {{Class = "ClientboundSetHealthPacket", Fields = {health = 15}}}}.
  Create = function(nameOrClass, fields, dir)
    if I.isEnumItem(dir) then dir = dir.Value end
    return native.spyInfo(native.spyCreate(tostring(nameOrClass), I.packetJson(fields or {}), dir))
  end,
  -- GetKnownPackets(): "name=Class" for every packet seen since the game started.
  GetKnownPackets = function() return list(native.spyClasses()) end,
  -- ExportFields(packet or id): a field table for Create. Includes SNBT, decimal strings for large longs and typed
  -- bundle children {Class, Fields}. Raises an error on unsupported values or if reconstruction fails.
  ExportFields = function(p) return native.spyExport(I.packetId(p)) end,
  -- ToCode(packet or id): executable Lua that recreates and replays the packet in its original direction.
  ToCode = function(p)
    local info = native.spyInfo(I.packetId(p))
    local f = native.spyExport(info.Id)
    local function lit(v, ind)
      if type(v) == "string" then return string.format("%q", v) end
      if type(v) == "number" then
        check(v == v and math.abs(v) < math.huge, "ToCode: cannot export non-finite numbers")
        return string.format("%.17g", v)
      end
      if type(v) ~= "table" then return tostring(v) end
      local keys = {}
      for k in pairs(v) do keys[#keys + 1] = k end
      table.sort(keys, function(a, b)
        if type(a) ~= type(b) then return type(a) == "number" end
        return a < b
      end)
      local parts = {}
      for i, k in ipairs(keys) do
        local key = k == i and "" or ("[" .. lit(k, "") .. "] = ")
        parts[i] = ind .. "  " .. key .. lit(v[k], ind .. "  ")
      end
      if #parts == 0 then return "{}" end
      return "{\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "}"
    end
    return "local PacketService = Services.PacketService\n" ..
      "local p = PacketService.Create(" .. string.format("%q", info.Class) .. ", " .. lit(f, "") ..
      ', "' .. (info.Direction == "Incoming" and "in" or "out") .. '")\n' ..
      "PacketService.Resend(p)\n"
  end,
})

-- ---------------------------------------------------------------------------
-- HookService: hooks run before the game goes on, so they can look at, change or stop what happens.
-- HookPacket(name?, fn, direction?): fn(packet) runs for every matching packet before it is sent (outgoing) or
-- before the game handles it (incoming). Return false (or call packet:Cancel()) to drop it, change fields with
-- packet:Set(field, value) or return a table {field = value}; return nothing to let it through unchanged.
-- Hooks run right away on the game thread: keep them quick, they cannot wait(). Packets your own script sends
-- while it runs are not hooked by that script.
local packetHooks, hookSeq = {}, 0
local Packet = {}
Packet.__index = function(p, k)
  if k == "Fields" then
    local f = vecify(native.spyFields(rawget(p, "Id")))
    -- Preserve edits and the identity of tables already returned by Get.
    local cache = rawget(p, "_read")
    if cache then
      for key, v in pairs(cache) do
        if v == Packet then f[key] = nil else f[key] = v end
      end
      rawset(p, "_read", nil)
    end
    rawset(p, "Fields", f)
    return f
  end
  if k == "Class" then
    local c = native.spyInfo(rawget(p, "Id")).Class
    rawset(p, "Class", c)
    return c
  end
  return Packet[k]
end
Packet.__tostring = function(p) return "Packet(" .. p.Name .. ", " .. p.Direction .. ")" end
-- packet:Get(field): return one field or nil without reading the rest of the packet.
function Packet:Get(field)
  local fields = rawget(self, "Fields")
  if fields then return fields[field] end
  if type(field) ~= "string" then return nil end
  local cache = rawget(self, "_read")
  if not cache then cache = {}; rawset(self, "_read", cache) end
  local value = cache[field]
  if value == nil then
    value = vecify(native.spyHookField(self.Id, field))
    cache[field] = value == nil and Packet or value
  end
  if value == Packet then return nil end
  return value
end
-- packet:Set(field, value): change a field, or pass nil to clear an Optional.
function Packet:Set(field, value)
  local changes = rawget(self, "_changes")
  if not changes then changes = {}; rawset(self, "_changes", changes) end
  changes[field] = value == nil and { Present = false } or value
  local fields = rawget(self, "Fields")
  if fields then fields[field] = value; return end
  local cache = rawget(self, "_read")
  if not cache then cache = {}; rawset(self, "_read", cache) end
  cache[field] = value == nil and Packet or value
end
-- packet:Cancel(): the packet is dropped (not sent / not handled by the game). A held packet is thrown away.
function Packet:Cancel()
  rawset(self, "_cancel", true)
  if rawget(self, "_held") then rawset(self, "_held", nil) native.spyHeld(self.Id, false) end
end
function Packet:IsCancelled() return rawget(self, "_cancel") == true end
function Packet:ToString() return native.spyText(rawget(self, "Id")) end

-- packet:Hold(): stop the packet and keep it until packet:Send(). Call it inside the hook. Put packets in a table to send them
-- together later. Clear, a disconnect or changing servers forgets them unsent.
function Packet:Hold()
  if rawget(self, "_held") then return self end
  check(rawget(self, "_open"), "packet:Hold: call it inside the hook, before it returns")
  local changes = rawget(self, "_changes")
  native.spyHold(self.Id, changes and next(changes) ~= nil and I.packetJson(changes) or nil)
  rawset(self, "_held", true)
  rawset(self, "_cancel", true)
  return self
end
-- packet:Send(): let a held packet go now, with changes made by Set before Hold. Works once. Returns false if it is already gone.
function Packet:Send()
  if not rawget(self, "_held") then return false end
  rawset(self, "_held", nil)
  return native.spyHeld(self.Id, true)
end
-- packet:Delay(seconds): stop the packet and send it by itself after this time. Call it inside the hook.
function Packet:Delay(seconds)
  check(type(seconds) == "number" and seconds >= 0 and seconds < math.huge, "packet:Delay: give the time in seconds, e.g. packet:Delay(0.5)")
  self:Hold()
  Services.RunService.Delay(seconds, function() self:Send() end)
  return self
end

local PacketHook = {}
PacketHook.__index = PacketHook
PacketHook.__tostring = function(h) return "PacketHook(" .. h.Filter .. ", " .. h.Direction .. ")" end
-- hook:Unhook(): stops the hook. hook:SetEnabled(false) pauses it.
function PacketHook:Unhook() Services.HookService.UnhookPacket(self) end
function PacketHook:SetEnabled(on) self.Enabled = on ~= false end

I.sync.packet = function(hookId, packetId, outgoing, name, bundled, parent, index)
  local h = packetHooks[hookId]
  if not h or not h.Enabled then return nil end
  local p = setmetatable({ Id = packetId, Name = name, BundleId = parent, BundleIndex = index, Bundled = bundled == true, Direction = outgoing and "Outgoing" or "Incoming" },
    Packet)
  h.Count = h.Count + 1
  rawset(p, "_open", true)
  local ok, r = I.tryCallback(h.fn, p)
  rawset(p, "_open", nil)
  if not ok then
    -- The original goes out after an error, so a held copy would be sent twice.
    if rawget(p, "_held") then rawset(p, "_held", nil) native.spyHeld(packetId, false) end
    native.log("ERROR", "HookPacket(" .. h.Filter .. "): " .. tostring(r))
    return nil
  end
  if r == false or rawget(p, "_cancel") then h.Cancelled = h.Cancelled + 1 return false end
  local changes = rawget(p, "_changes")
  if type(r) == "table" then
    changes = changes or {}
    for k, v in pairs(r) do changes[k] = v end
  end
  if changes and next(changes) ~= nil then return I.packetJson(changes) end
  return nil
end

local function hookDir(d)
  if d == nil then return "both" end
  if I.isEnumItem(d) then return d.Value end
  d = tostring(d):lower()
  if d:sub(1, 2) == "ou" or d == "sent" or d == "send" then return "out" end
  if d:sub(1, 2) == "in" or d == "received" or d == "receive" then return "in" end
  return "both"
end

-- Internal subscriptions share the native dispatcher, but only their owning signal can release them.
I.serviceHooks = {}
local HookService = service("HookService", {
  -- HookPacket(name?, fn, direction?): name = Enum.Packet.Attack, a packet name ("attack", "move_player_pos", "set_health"), a class
  -- ("ServerboundUseItemPacket"), part of a name ("move"), or nil for every packet. direction = Enum.PacketDirection
  -- or "out" / "in" (default both). Returns a hook with Unhook(), SetEnabled(on), Count and Cancelled.
  -- "attack" is the hit that deals damage. "punch" is only the arm swing. A name that matches no packet is reported in the console.
  -- packet.BundleIndex starts at 1 for children. BundleId refers to the captured envelope. Cancelling a child leaves its siblings intact.
  -- Use the explicit "bundle" filter to inspect or replace packets on the envelope before individual child hooks.
  -- A failing callback or invalid edit leaves the last valid packet in place. GetEventStats().Busy counts
  -- reentrant calls skipped by this script. Incoming protocol transitions and network controls bypass hooks.
  HookPacket = function(a, b, c)
    local filter, fn, dir
    if type(a) == "function" then fn, dir = a, b else filter, fn, dir = a, b, c end
    check(type(fn) == "function", "HookPacket: give a function, e.g. HookPacket(\"attack\", function(packet) return false end)")
    if type(filter) == "table" then filter = filter.PacketId or filter.Name or filter.Class end
    if filter == "*" then filter = nil end
    hookSeq = hookSeq + 1
    local h = setmetatable({ Id = hookSeq, Filter = filter and tostring(filter) or "*", Direction = hookDir(dir), Enabled = true,
      Count = 0, Cancelled = 0, fn = fn }, PacketHook)
    packetHooks[h.Id] = h
    native.hookPacket(h.Id, h.Direction, filter and tostring(filter) or nil)
    if filter then I.checkPacketName("HookPacket", tostring(filter), h.Direction) end
    return h
  end,
  -- UnhookPacket(hook or name) removes a script hook or all script hooks with that name. Service listeners stay active.
  UnhookPacket = function(x)
    for id, h in pairs(packetHooks) do
      if h == x or (not I.serviceHooks[id] and type(x) == "string" and h.Filter == x) then
        packetHooks[id], I.serviceHooks[id] = nil, nil
        native.unhookPacket(id)
      end
    end
  end,
  -- UnhookAll() removes all hooks created by the script. It leaves service signals subscribed.
  UnhookAll = function()
    for id in pairs(packetHooks) do
      if not I.serviceHooks[id] then
        packetHooks[id] = nil
        native.unhookPacket(id)
      end
    end
  end,
  -- GetHooks() returns the script's packet hooks in registration order, excluding service subscriptions.
  GetHooks = function()
    local out = {}
    for id, h in pairs(packetHooks) do
      if not I.serviceHooks[id] then out[#out + 1] = h end
    end
    table.sort(out, function(x, y) return x.Id < y.Id end)
    return list(out)
  end,
})

-- Global functions, without a service.
-- hookfunction(packet, fn, direction?): fn(packet) runs before the game sends or handles this packet. It goes on by itself unless you
-- stop it with packet:Cancel(), packet:Delay(seconds) or packet:Hold(). Name it with Enum.Packet.Attack or "attack".
-- "*" catches every packet. direction = "out" (you send it) or "in" (from the server). Returns a hook with Unhook().
-- hookfunction(func, fn): replace a Luancher function for this script. Returns the old function, so you can still call it.
function hookfunction(target, fn, direction)
  check(type(fn) == "function", "hookfunction: give a function as the second argument, e.g. hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)")
  if type(target) ~= "function" then
    check(type(target) == "string" or I.isEnumItem(target), "hookfunction: the first argument is a packet (Enum.Packet.Attack) or a function (Services.ChatService.Send)")
    return Services.HookService.HookPacket(target, fn, direction)
  end
  local found = false
  for _, svc in pairs(Services) do
    if type(svc) == "table" then
      for k, v in pairs(svc) do
        if rawequal(v, target) then rawset(svc, k, I.withoutSelf(svc, fn)) found = true
        elseif type(v) == "table" and not getmetatable(v) then
          for name, inner in pairs(v) do if rawequal(inner, target) then rawset(v, name, fn) found = true end end
        end
      end
    end
  end
  check(found, "hookfunction: this function does not belong to Services. Use hookmetamethod for methods of objects.")
  return target
end

local namecall = setmetatable({}, { __mode = "k" })
local mainThread = {}
local function thread() return coroutine.running() or mainThread end
-- getnamecallmethod(): the name of the called method, inside a "__namecall" hook.
function getnamecallmethod() return namecall[thread()] end
-- hookmetamethod(object, name, fn): replace "__index", "__newindex", "__tostring" or "__namecall" for this kind of object, e.g. every
-- Block. "__namecall" runs fn(self, ...) on each method call. Returns the old one. Ends with Clear.
function hookmetamethod(object, name, fn)
  check(type(name) == "string" and name:sub(1, 2) == "__", 'hookmetamethod: the second argument is a name such as "__index" or "__namecall"')
  check(type(fn) == "function", "hookmetamethod: give a function as the third argument")
  local mt = type(object) == "table" and getmetatable(object)
  check(type(mt) == "table", "hookmetamethod: this object has no metamethods")
  local key = name == "__namecall" and "__index" or name
  local old = rawget(mt, key)
  if type(old) == "table" then
    local t = old
    if key == "__index" then old = function(_, k) return t[k] end else old = function(_, k, v) t[k] = v end end
  end
  if name ~= "__namecall" then rawset(mt, name, fn) return old end
  check(old, "hookmetamethod: this object has no methods")
  local function restore(id, before, ...) namecall[id] = before return ... end
  rawset(mt, "__index", function(o, k)
    local v = old(o, k)
    if type(v) ~= "function" then return v end
    return function(...)
      local id = thread()
      local before = namecall[id]
      namecall[id] = k
      -- block.Break() without the object works like block:Break().
      if rawequal((...), o) then return restore(id, before, fn(...)) end
      return restore(id, before, fn(o, ...))
    end
  end)
  return function(self, ...) return old(self, getnamecallmethod())(self, ...) end
end
-- ---------------------------------------------------------------------------
-- EventService
-- The game's actions as events you see before they happen: EventService.OnAttack:Connect(function(entity, event) end).
-- EventService.CancelEvent(event) stops the action (inside the handler, before it returns or waits). A cancelled
-- event is kept: EventService.UnCancelEvent(event) later lets it happen after all (the action runs then).
-- The event object equals its type: event == Enum.Events.Attack. Your own script's actions do not fire its events.
do
local EVENT_KINDS = {
  -- kind = { Name, what the handler gets first (field of the event), what UnCancel / FireEvent does for a made event }
  attack = { "Attack", "Entity", function(e) if e.Entity then e.Entity:Attack() end end },
  ["break"] = { "Break", "Block", function(e) if e.Block then spawn(function() e.Block:Break() end) end end },
  place = { "Place", "Block", function(e) if e.Block then e.Block:Place() end end },
  interact = { "Interact", "Block", function(e) if e.Block then e.Block:Interact() end end },
  interact_entity = { "InteractEntity", "Entity", function(e) if e.Entity then e.Entity:Interact() end end },
  use_item = { "UseItem", "Item", function() Services.ItemService.UseItem() end },
  click = { "Click", "Target", function(e)
    local b = ({ Left = "MouseButton1", Right = "MouseButton2", Middle = "MouseButton3" })[e.Button or "Left"] or "MouseButton1"
    Services.ActionService.Press(Enum.UserInputType[b])
  end },
  inventory_open = { "InventoryOpen", "Inventory", nil },
  inventory_close = { "InventoryClose", "Inventory", function() Services.InventoryService.Close() end },
  inventory_click = { "InventoryClick", "Slot", function(e) if e.Slot then Services.InventoryService.ClickSlot(e.Slot, e.Button or 1) end end },
  screen_open = { "ScreenOpen", "Screen", nil },
  chat = { "Chat", "Message", function(e) Services.ChatService.Send(e.Message) end },
  command = { "Command", "Message", function(e) Services.ChatService.Send("/" .. tostring(e.Message)) end },
  chat_message = { "ChatMessage", "Message", nil },
  drop = { "Drop", "Item", function(e) Services.ItemService.DropItem(e.All) end },
  slot_change = { "SlotChange", "Slot", function(e) if e.Slot then Services.InventoryService.SelectSlot(e.Slot) end end },
  swap_hands = { "SwapHands", "Item", function() Services.ItemService.SwapHands() end },
  jump = { "Jump", "Position", function() Services.ActionService.Jump() end },
  sneak = { "Sneak", "On", nil },
  sprint = { "Sprint", "On", nil },
  damage = { "Damage", "Amount", nil },
  velocity = { "Velocity", "Velocity", nil },
  explosion = { "Explosion", "Position", nil },
  teleport = { "Teleport", "Position", nil },
  death = { "Death", "Message", nil },
  respawn = { "Respawn", "Position", function() Services.PlayerService.Respawn() end },
}
local EVENT_FIELDS = { message = "Message", sender = "Sender", button = "Button", hand = "Hand", face = "Face", amount = "Amount",
  health = "Health", old = "OldHealth", on = "On", all = "All", from = "From", action = "Action", screen = "Screen", title = "Title",
  server = "ByServer" }

local Event = {}
Event.__index = function(self, k) return bound(self, Event[k]) end
Event.__eq = I.enumEq
Event.__tostring = function(e) return "Enum.Events." .. tostring(e.Name) end
-- event:Cancel() / event:UnCancel() / event:IsCancelled(): the same as the EventService functions.
function Event:Cancel() return Services.EventService.CancelEvent(self) end
function Event:UnCancel() return Services.EventService.UnCancelEvent(self) end
function Event:IsCancelled() return self.Cancelled == true end

local function eventKindOf(t)
  if I.isEnumItem(t) then
    check(t.EnumType == "Events", "expected Enum.Events.X, got " .. tostring(t))
    return t.Value
  end
  if getmetatable(t) == Event then return t.Value end
  check(type(t) == "string" and t ~= "", "expected Enum.Events.X or a name for your own event")
  for kind, def in pairs(EVENT_KINDS) do if def[1] == t or kind == t then return kind end end
  return t
end

local function newEvent(kind, id, cancelable, cancelled)
  local def = EVENT_KINDS[kind]
  local ev = setmetatable({ EnumType = "Events", Value = kind, Name = def and def[1] or kind, Id = id,
    Cancelable = cancelable ~= false, Cancelled = cancelled == true, Time = os.clock() }, Event)
  ev.Type = def and Enum.Events[def[1]] or kind
  return ev
end

local function fillEvent(ev, d)
  if d.entity then ev.Entity = makeEntity(native.entityGet(d.entity)) end
  if d.x then
    ev.Position = Vector3.new(d.x, d.y, d.z)
    if native.inGame() then ev.Block = makeBlock(native.blockGet(d.x, d.y, d.z)) end
  end
  if d.ax and native.inGame() then ev.Against = makeBlock(native.blockGet(d.ax, d.ay, d.az)) end
  if d.px then ev.Position = Vector3.new(d.px, d.py, d.pz) end
  if d.vx then ev.Velocity = Vector3.new(d.vx, d.vy, d.vz) end
  if d.slot then
    ev.Slot = d.slot
    if (ev.Value == "use_item" or ev.Value == "drop") and native.inGame() then ev.Item = itemObj(native.invItem(d.slot)) end
  end
  if ev.Value == "swap_hands" and native.inGame() then ev.Item = itemObj(native.invItem(native.selectedSlot())) end
  if ev.Value == "click" then ev.Target = ev.Entity or ev.Block end
  if (ev.Value == "respawn" or ev.Value == "jump") and not ev.Position and native.inGame() then ev.Position = Services.PlayerService.GetPosition() end
  if d.type then
    ev.Inventory = { Title = d.title or "", Type = d.type, Size = d.size or 0, ContainerId = d.containerId or 0,
      IsPlayerInventory = d.type == "inventory" or d.type == "creative" }
  end
  if d.containerId and not d.type then ev.ContainerId = d.containerId end
  for k, v in pairs(d) do local f = EVENT_FIELDS[k]; if f and ev[f] == nil then ev[f] = v end end
  local def = EVENT_KINDS[ev.Value]
  ev.Data = def and ev[def[2]]
  return ev
end

local eventSignals = {}   -- kind -> Signal
-- Subscribe once per execution and kind, including the independent wildcard subscription.
local function watchEvent(signal, kind)
  local listening = false
  I.signalGroup({ signal }, function()
    native.eventListen(kind, true)
    listening = true
  end, function()
    if listening then
      listening = false
      native.eventListen(kind, false)
    end
  end)
end
-- Return the shared signal for this event. User-defined events stay local to the script.
local function eventSignal(kind)
  local s = eventSignals[kind]
  if not s then
    s = Signal.new()
    if EVENT_KINDS[kind] then
      watchEvent(s, kind)
    else
      s.onIdle = function() eventSignals[kind] = nil end
    end
    eventSignals[kind] = s
  end
  return s
end
local OnAnyEvent = Signal.new()
watchEvent(OnAnyEvent, "*")

-- Runs the handlers (they run right away, until they wait).
local function dispatchEvent(ev)
  ev._live = true
  local s = eventSignals[ev.Value]
  if s then s:Fire(ev.Data, ev) end
  OnAnyEvent:Fire(ev.Data, ev)
  ev._live = false
  return not ev.Cancelled
end

I.sync.event = function(kind, id, cancelable, cancelled, d)
  local ev = fillEvent(newEvent(kind, id, cancelable, cancelled), d or {})
  dispatchEvent(ev)
  return ev.Cancelable and ev.Cancelled == true
end

local EventService = service("EventService", {
  -- CancelEvent(event): stops the action. Call it in the handler, before it waits. False when the event cannot be
  -- cancelled (Sneak, Sprint) or already happened.
  CancelEvent = function(ev)
    check(getmetatable(ev) == Event, "CancelEvent: give the event your handler got")
    if not ev.Cancelable then return false end
    if ev._live or ev._made then ev.Cancelled = true return true end
    return ev.Cancelled == true
  end,
  -- UnCancelEvent(event): in the handler it takes the cancel back. Later (after wait) it lets the cancelled action
  -- happen now: the attack hits, the block starts breaking, the menu opens or closes, the message is sent...
  -- Returns true when the action ran. The last 256 cancelled events can be let through.
  UnCancelEvent = function(ev)
    check(getmetatable(ev) == Event, "UnCancelEvent: give the event your handler got")
    if ev._live then ev.Cancelled = false return true end
    if not ev.Cancelled then return false end
    if ev._made then
      ev.Cancelled = false
      local def = EVENT_KINDS[ev.Value]
      if def and def[3] then def[3](ev) end
      return true
    end
    if native.eventReplay(ev.Id) then ev.Cancelled = false return true end
    return false
  end,
  -- IsCancelled(event)
  IsCancelled = function(ev) return type(ev) == "table" and ev.Cancelled == true end,
  -- CreateEvent(type, fields?): an event of Enum.Events.X (or your own name) that you fire with FireEvent.
  -- fields: {Entity = e, Block = b, Message = "hi", ...}. Firing an Enum.Events event that nobody cancels also does
  -- the action (Attack hits the entity, Chat sends the message, Jump jumps...).
  CreateEvent = function(t, fields)
    local kind = eventKindOf(t)
    local ev = newEvent(kind, nil, true, false)
    ev._made = true
    if type(fields) == "table" and getmetatable(fields) == nil then
      for k, v in pairs(fields) do ev[k] = v end
    elseif fields ~= nil then
      local def = EVENT_KINDS[kind]
      ev[def and def[2] or "Data"] = fields
    end
    if ev.Value == "click" and not ev.Target then ev.Target = ev.Entity or ev.Block end
    local def = EVENT_KINDS[kind]
    if ev.Data == nil and def then ev.Data = ev[def[2]] end
    if ev.Data == nil then ev.Data = fields end
    return ev
  end,
  -- FireEvent(event): runs this script's handlers (OnX and OnAnyEvent); when nobody cancels, a game event does its
  -- action. Returns true when it went through.
  FireEvent = function(ev)
    check(getmetatable(ev) == Event, "FireEvent: give an event from CreateEvent")
    ev.Time = os.clock()
    local ok = dispatchEvent(ev)
    if ok then
      local def = EVENT_KINDS[ev.Value]
      if ev._made and def and def[3] then def[3](ev) end
    end
    return ok
  end,
  -- Connect(type, fn): fn(data, event) for that event type (Enum.Events.X or your own name).
  Connect = function(t, fn)
    check(type(fn) == "function", "EventService.Connect: expected a function")
    return eventSignal(eventKindOf(t)):Connect(fn)
  end,
  -- GetEventTypes(): every Enum.Events item.
  GetEventTypes = function() return Enum.Events:GetEnumItems() end,
})
-- OnAnyEvent(data, event): every event (also the ones you make). print(event, event == Enum.Events.Break)
EventService.OnAnyEvent = OnAnyEvent
-- OnAttack(entity, event): you hit an entity (left click or code from another script). Cancel = no hit.
EventService.OnAttack = eventSignal("attack")
-- OnBreak(block, event): you start breaking a block (once per block while you hold). Cancel = it is not mined.
EventService.OnBreak = eventSignal("break")
-- OnPlace(block, event): right click on a block while holding a block. block = where it would go, event.Against = the clicked block.
EventService.OnPlace = eventSignal("place")
-- OnInteract(block, event): right click on a block (chest, door, lever...) without a block in hand.
EventService.OnInteract = eventSignal("interact")
-- OnInteractEntity(entity, event): right click on an entity (villager, boat, horse...).
EventService.OnInteractEntity = eventSignal("interact_entity")
-- OnUseItem(item, event): right click with an item in the air (eat, throw, draw a bow...).
EventService.OnUseItem = eventSignal("use_item")
-- OnClick(target, event): a mouse click in the world, before attack / break / use. target = Entity, Block or nil; event.Button = "Left" / "Right" / "Middle". Cancelling a left click also stops holding it.
EventService.OnClick = eventSignal("click")
-- OnInventoryOpen(inventory, event): a menu with slots opens. inventory = {Title, Type ("inventory", "creative", "generic_9x3", "furnace"...), Size, ContainerId, IsPlayerInventory}.
EventService.OnInventoryOpen = eventSignal("inventory_open")
-- OnInventoryClose(inventory, event): the menu closes (ESC / E, the server or code). Cancel = it stays open.
EventService.OnInventoryClose = eventSignal("inventory_close")
-- OnInventoryClick(slot, event): a slot click in a menu. event.Button, event.Action ("pickup", "quick_move", "swap", "throw"...).
EventService.OnInventoryClick = eventSignal("inventory_click")
-- OnScreenOpen(screen, event): any other screen opens (Chat, Pause, Death...). screen = its name.
EventService.OnScreenOpen = eventSignal("screen_open")
-- OnChat(message, event): a chat message you send. Cancel = it is not sent.
EventService.OnChat = eventSignal("chat")
-- OnCommand(command, event): a /command you send (without the "/").
EventService.OnCommand = eventSignal("command")
-- OnChatMessage(message, event): a chat message from the server or a player (event.Sender). Cancel = hidden.
EventService.OnChatMessage = eventSignal("chat_message")
-- OnDrop(item, event): you drop the held item (Q). event.All = the whole stack.
EventService.OnDrop = eventSignal("drop")
-- OnSlotChange(slot, event): the selected hotbar slot changes (1-9). event.From = the old slot.
EventService.OnSlotChange = eventSignal("slot_change")
-- OnSwapHands(item, event): F swaps the hands.
EventService.OnSwapHands = eventSignal("swap_hands")
-- OnJump(position, event): you jump. Cancel = no jump.
EventService.OnJump = eventSignal("jump")
-- OnSneak(on, event): you start (true) or stop (false) sneaking. Cannot be cancelled.
EventService.OnSneak = eventSignal("sneak")
-- OnSprint(on, event): you start or stop sprinting. Cannot be cancelled.
EventService.OnSprint = eventSignal("sprint")
-- OnDamage(amount, event): your health goes down. event.Health = the new health. Cancelling only skips the health packet (the server still hurt you).
EventService.OnDamage = eventSignal("damage")
-- OnVelocity(velocity, event): the server pushes you (knockback). Cancel = no knockback.
EventService.OnVelocity = eventSignal("velocity")
-- OnExplosion(position, event): an explosion; event.Velocity = its push on you. Cancel = no push.
EventService.OnExplosion = eventSignal("explosion")
-- OnTeleport(position, event): the server moves you (teleport, rubber band).
EventService.OnTeleport = eventSignal("teleport")
-- OnDeath(message, event): you died. Cancel = no death screen.
EventService.OnDeath = eventSignal("death")
-- OnRespawn(position, event): you press Respawn.
EventService.OnRespawn = eventSignal("respawn")
end
PacketService.PacketSent = PacketSent
PacketService.PacketReceived = PacketReceived
PacketService.InventoryPackets = {
  InventoryClose = packet("container_close", "container_close", "Close the open container (optional: id)"),
  OpenInventory = packet("open_inventory", "player_command", "Tells the server the inventory was opened"),
  SetHeldSlot = packet("set_carried_item", "set_carried_item", "Change the held slot (1-9)"),
  SwapOffhand = packet("swap_offhand", "player_action", "Swap hands"),
  DropItem = packet("drop_item", "player_action", "Drop 1 item from the hand"),
  DropStack = packet("drop_all_items", "player_action", "Drop the whole stack from the hand"),
  SelectTrade = packet("select_trade", "select_trade", "Select a trade offer (1..n)"),
}
PacketService.MovementPackets = {
  OnGround = packet("on_ground", "move_player_status_only", "On-ground state (true/false)"),
  Position = packet("position", "move_player_pos", "Position x, y, z [, onGround]"),
  Rotation = packet("rotation", "move_player_rot", "Rotation yaw, pitch [, onGround]"),
  StartSprint = packet("start_sprinting", "player_command", "Start sprinting"),
  StopSprint = packet("stop_sprinting", "player_command", "Stop sprinting"),
  StartElytra = packet("start_fall_flying", "player_command", "Open the elytra"),
}
PacketService.ActionPackets = {
  Respawn = packet("respawn", "client_command", "Respawn after death"),
  RequestStats = packet("request_stats", "client_command", "Request statistics"),
  ReleaseUseItem = packet("release_use_item", "player_action", "Release the used item"),
  StopSleeping = packet("stop_sleeping", "player_command", "Leave the bed"),
}

-- ---------------------------------------------------------------------------
-- Blocks
-- Compare flat property maps and sign lines without depending on table identity or key order.
function I.equalFields(a, b)
  if a == b then return true end
  if not a or not b then return false end
  for k, v in pairs(a) do if b[k] ~= v then return false end end
  for k, v in pairs(b) do if a[k] ~= v then return false end end
  return true
end

-- Compare real block state, incoming redstone power and both sign faces, excluding light and player-dependent data.
function I.sameBlock(a, b)
  if a.id ~= b.id or a.Fluid ~= b.Fluid or a.RedstonePower ~= b.RedstonePower or not I.equalFields(a.State, b.State) then
    return false
  end
  local s, t = a.SignText, b.SignText
  return s == t or (s and t and I.equalFields(s.Front, t.Front) and I.equalFields(s.Back, t.Back))
end

local deletedBlocks
-- one block, an Enum, or a list of them -> "id;id;..." for native.blocksInRadius
function I.blockIds(block)
  if type(block) == "table" and not I.isEnumItem(block) and block.Id == nil then
    local ids = {}
    for i, b in ipairs(block) do ids[i] = idOf(b, "block") end
    return table.concat(ids, ";")
  end
  return idOf(block, "block")
end
service("Blocks", {
  -- GetBlock(pos or x, y, z) returns a block snapshot, or nil outside a world.
  GetBlock = function(a, b, c)
    local x, y, z = xyz(a, b, c, "GetBlock")
    if not native.inGame() then return nil end
    return makeBlock(native.blockGet(x, y, z))
  end,
  -- GetBlockChangedSignal(pos, intervalTicks?): returns a Signal for a Vector3 or block position.
  -- Connect(function(before, after) ... end) gets two Block snapshots when ID, state, fluid, redstone power or
  -- sign text changes. Samples every tick by default. Keep the position loaded. A dimension switch resets the baseline.
  GetBlockChangedSignal = function(pos, intervalTicks)
    local x, y, z = xyz(pos, nil, nil, "GetBlockChangedSignal")
    local interval = intervalTicks == nil and 1 or intervalTicks
    check(type(interval) == "number" and interval >= 1 and interval % 1 == 0,
      "GetBlockChangedSignal: intervalTicks must be a positive integer")
    for _, v in ipairs({ x, y, z }) do
      check(v >= -2147483648 and v < 2147483648, "GetBlockChangedSignal: invalid block coordinates")
    end
    x, y, z = floor(x), floor(y), floor(z)
    local signal = Signal.new()
    I.poll({ signal }, interval, function()
      local previous, dimension, session
      return function()
        if not native.inGame() then previous = nil return end
        if native.worldChunkLoaded and not native.worldChunkLoaded(x, z) then previous = nil return end
        local current = native.blockGet(x, y, z)
        local where = I.observeWorld().dimension
        if current and previous and dimension == where and session == I.session and not I.sameBlock(previous, current) then
          signal:Fire(makeBlock(previous), makeBlock(table.deepclone(current)))
        end
        previous, dimension, session = current, where, I.session
      end
    end, true)
    return signal
  end,
  -- PlaceBlock(pos, options?): places the held block at pos, also in the air. Same options as block:Place().
  PlaceBlock = function(pos, opts)
    local x, y, z = xyz(pos, nil, nil, "PlaceBlock")
    return Block.Place({ X = math.floor(x), Y = math.floor(y), Z = math.floor(z) }, opts)
  end,
  -- GetTargetBlock() returns the targeted block or nil when looking elsewhere or outside a world.
  GetTargetBlock = function() if not native.inGame() then return nil end return I.actionSnapshot(makeBlock(native.blockTarget())) end,
  -- GetBlocksInRadius(radius, filter?, limit?): filter is one block or a list of blocks.
  GetBlocksInRadius = function(radius, filter, limit)
    if not native.inGame() then return list({}) end
    return wrapList(native.blocksInRadius(radius or 5, filter and I.blockIds(filter) or nil, limit), makeBlock)
  end,
  -- FindBlocks(block or {blocks}, radius?, limit?): those blocks, nearest first. As far as the render distance (loaded chunks),
  -- fast: parts of chunks without them are skipped.
  FindBlocks = function(block, radius, limit)
    if not native.inGame() then return list({}) end
    return wrapList(native.blocksInRadius(radius or 16, I.blockIds(block), limit or 256), makeBlock)
  end,
  FindNearest = function(block, radius)
    if not native.inGame() then return nil end
    return makeBlock(native.blocksInRadius(radius or 16, I.blockIds(block), 1)[1])
  end,
  ResetAllTransparency = function() native.blockResetAllTransparency() end,
  -- GetDeleted(): the blocks deleted with block:Delete() (client side), so they can be restored with :UnDelete().
  GetDeleted = function() return deletedBlocks() end,
  RestoreAll = function()
    native.blockResetAllTransparency()
    for _, b in ipairs(deletedBlocks()) do b:UnDelete() end
  end,
  ClearHighlights = function() native.clearHighlights() end,
})
-- Blocks.OnTarget: fires when the block under the crosshair changes, with the block or nil.
do
  local OnBlockTarget = Signal.new()
  I.sampleSignal(OnBlockTarget, "blocktarget")
  connect("blocktarget", function()
    if OnBlockTarget.list[1] then OnBlockTarget:Fire(native.inGame() and I.actionSnapshot(makeBlock(native.blockTarget())) or nil) end
  end)
  Services.Blocks.OnTarget = OnBlockTarget
end

function deletedBlocks()
  return wrapList(native.nilInstances(), function(d)
    d.air, d.deleted, d.transparency, d.hardness = false, true, 0, 0
    return makeBlock(d)
  end)
end

-- ---------------------------------------------------------------------------
-- Entities, players, villagers
local function lowerSet(v)
  if v == nil then return nil end
  if type(v) ~= "table" or I.isEnumItem(v) then v = { v } end
  local set = {}
  for _, x in pairs(v) do
    local s = I.isEnumItem(x) and (x.EnumType == "EntityType" and x.Value or x.Value) or tostring(x)
    set[s:lower()] = true
    set[(s:lower():gsub("^minecraft:", ""))] = true
  end
  return set
end
-- GetEntities(32) or GetEntities({range = 128, ignorenames = {"Player1234"}, ignoretypenames = {"Item"},
--   typenames = {"Monster"}, types = {Enum.Entities.Zombie}, ignoretypes = {...}})
local function getEntities(a, filter)
  if not native.inGame() then return list({}) end
  local o = type(a) == "table" and a or { range = a, type = filter }
  local range = o.range or o.Range or o.radius or o.Radius or 32
  local typeFilter = o.type or o.Type
  local raw = native.entities(range, typeFilter and idOf(typeFilter, "entity") or nil)
  local ignNames = lowerSet(o.ignorenames or o.IgnoreNames)
  local ignTypeNames = lowerSet(o.ignoretypenames or o.IgnoreTypeNames)
  local onlyTypeNames = lowerSet(o.typenames or o.TypeNames)
  local onlyTypes = lowerSet(o.types or o.Types)
  local ignTypes = lowerSet(o.ignoretypes or o.IgnoreTypes)
  local out = {}
  for _, d in ipairs(raw) do
    local tn, ty = d.typeName:lower(), d.type:lower()
    local short = ty:gsub("^minecraft:", "")
    local ok = not (ignNames and ignNames[d.name:lower()])
      and not (ignTypeNames and ignTypeNames[tn])
      and not (onlyTypeNames and not onlyTypeNames[tn])
      and not (onlyTypes and not (onlyTypes[ty] or onlyTypes[short]))
      and not (ignTypes and (ignTypes[ty] or ignTypes[short]))
    if ok and o.alive ~= false and o.Alive ~= false then ok = d.alive end
    if ok then out[#out + 1] = makeEntity(d) end
  end
  return list(out)
end
-- OnTarget fires when the entity under the crosshair changes (items on the ground count), with the entity or nil.
local OnTarget = Signal.new()
I.sampleSignal(OnTarget, "target")
connect("target", function(id)
  if OnTarget.list[1] then OnTarget:Fire(id and native.inGame() and I.actionSnapshot(makeEntity(native.entityGet(id))) or nil) end
end)
-- ResetData selector: an entity, an id, a UUID string, a type ("minecraft:zombie" / Enum.Entities.Zombie),
-- a TypeName ("Monster", "Player"...) or "All".
local TYPE_NAMES = { player = true, monster = true, animal = true, item = true, experience = true, projectile = true, vehicle = true, other = true }
local function selectorOf(sel)
  if sel == nil or sel == "All" or sel == "all" or sel == "*" then return "all", "" end
  if type(sel) == "table" and rawget(sel, "_d") then return "id", tostring(sel.Id) end
  if type(sel) == "number" then return "id", tostring(floor(sel)) end
  if I.isEnumItem(sel) then return "type", idOf(sel, "entity") end
  local s = tostring(sel)
  if s:match("^%x+%-%x+%-%x+%-%x+%-%x+$") then return "uuid", s end
  if TYPE_NAMES[s:lower()] then return "typename", s end
  return "type", s
end
local function dataTypeOf(t)
  if t == nil then return "all" end
  if I.isEnumItem(t) then return t.Name:lower() end
  return tostring(t):lower()
end
local EntityService = service("EntityService", {
  GetEntities = getEntities,
  GetLiving = function(radius) if not native.inGame() then return list({}) end return wrapList(native.entities(radius or 32, "living"), makeEntity) end,
  GetNearest = function(radius, filter) if not native.inGame() then return nil end return makeEntity(native.entities(radius or 32, filter and idOf(filter, "entity") or "living")[1]) end,
  GetEntity = function(id) return makeEntity(native.entityGet(id)) end,
  -- EntityInteract(entity): right-click interaction sent straight to the server, without aiming the camera
  -- or pressing a mouse button. Returns the local consumed flag and result name. Neither confirms a server response.
  EntityInteract = function(entity)
    check(entity ~= nil, "EntityInteract: give an entity, e.g. Services.VillagerService.GetNearest(4)")
    local id = type(entity) == "table" and entity.Id or entity
    check(type(id) == "number" and id % 1 == 0, "EntityInteract: expected an entity or its numeric ID")
    return I.actionCall("entityInteract", id)
  end,
  -- Attack(entity) takes an Entity or its Id. Returns no values. Use ActionService.Try for packet evidence.
  -- The server decides the damage (your weapon, charge, criticals); watch the cooldown with ItemService.GetAttackCharge().
  Attack = function(entity)
    check(entity ~= nil, "Attack: give an entity, e.g. Services.EntityService.GetNearest(4)")
    local id = type(entity) == "table" and entity.Id or entity
    check(type(id) == "number" and id % 1 == 0, "Attack: expected an entity or its numeric ID")
    return I.actionCall("entityAttack", id)
  end,
  -- GetTarget(): the entity under the crosshair (mobs, players, items on the ground, XP orbs...), or nil.
  GetTarget = function() if not native.inGame() then return nil end return I.actionSnapshot(makeEntity(native.entityTarget())) end,
  -- ResetData(selector, dataType): undo what code changed. Returns how many entities were reset.
  --   EntityService.ResetData(entity, Enum.DataType.Hitbox)   ResetData("Monster", "Glow")   ResetData("All")
  ResetData = function(sel, dataType)
    local kind, value = selectorOf(sel)
    return native.entityReset(kind, value, dataTypeOf(dataType))
  end,
})
EntityService.OnTarget = OnTarget

local LocalPlayer
LocalPlayer = setmetatable({}, {
  __index = function(_, k)
    if k == "ClassName" then return "LocalPlayer" end
    if k == "Name" then return native.playerName() end
    local method = PlayerService[k]
    if type(method) == "function" then return I.withoutSelf(LocalPlayer, method) end
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    if k == "Position" then return Vector3.new(i.x, i.y, i.z) end
    if k == "Velocity" then return Vector3.new(i.vx, i.vy, i.vz) end
    local map = { Health = "health", MaxHealth = "maxHealth", Hunger = "food", Food = "food", Saturation = "saturation",
      Level = "xpLevel", Armor = "armor", Gamemode = "gamemode", OnGround = "onGround", Flying = "flying",
      Sprinting = "sprinting", Sneaking = "sneaking", Yaw = "yaw", Pitch = "pitch", Id = "entityId", SelectedSlot = "selectedSlot" }
    if map[k] then return i[map[k]] end
    return PlayerService[k]
  end,
  __newindex = function() rawerror("LocalPlayer: use Services.PlayerService to change things", 2) end,
  __tostring = function() return "LocalPlayer" end,
})
local PlayerAdded, PlayerRemoving = Signal.new(), Signal.new()
I.poll({ PlayerAdded, PlayerRemoving }, 20, function()
  local players = {}
  return function()
    local now = {}
    if native.inGame() then
      for _, d in ipairs(native.players()) do now[d.name] = d end
      for name, d in pairs(now) do if not players[name] then PlayerAdded:Fire(makeEntity(d)) end end
      for name, d in pairs(players) do if not now[name] then PlayerRemoving:Fire(makeEntity(d)) end end
    end
    players = now
  end
end, true)
local Players = service("Players", {
  GetPlayers = function() return native.inGame() and wrapList(native.players(), makeEntity) or list({}) end,
  GetPlayer = function(name)
    if not native.inGame() then return nil end
    for _, d in ipairs(native.players()) do if d.name:lower() == tostring(name):lower() then return makeEntity(d) end end
  end,
  GetNearestPlayer = function(radius) if not native.inGame() then return nil end return makeEntity(native.entities(radius or 64, "players")[1]) end,
})
Players.LocalPlayer = LocalPlayer
Players.PlayerAdded = PlayerAdded
Players.PlayerRemoving = PlayerRemoving

local function offer(d)
  local function st(s) return s and { Id = s.id, Count = s.count, Name = s.name } or nil end
  return { Index = d.index, CostA = st(d.costA), CostB = st(d.costB), Result = st(d.result), Uses = d.uses, MaxUses = d.maxUses, OutOfStock = d.outOfStock }
end
local function itemEnum(id)
  if not id or id == "minecraft:air" then return Enum.Items.Air end
  local ok, e = pcall(function() return Enum.Items[(id:gsub("^minecraft:", ""))] end)
  if ok and e then return e end
  return id
end
local VillagerService
VillagerService = service("VillagerService", {
  FindVillagers = function(radius, profession)
    local out = {}
    if not native.inGame() then return list(out) end
    for _, d in ipairs(native.villagers(radius or 16)) do
      if not profession or d.profession == tostring(profession):lower() then out[#out + 1] = makeEntity(d) end
    end
    return list(out)
  end,
  GetNearest = function(radius, profession) return VillagerService.FindVillagers(radius, profession)[1] end,
  IsTrading = function() return native.inGame() and native.tradesOpen() end,
  -- GetTrades(): {Input = {{Enum.Items.Carrot, 22}, {Enum.Items.Air, 0}}, Output = {Enum.Items.Emerald, 1}, IsLocked = false,
  --   Price, BasePrice, PriceChange (+ = price up, - = price down), IsDiscounted, IsMarkedUp, Demand, SpecialPriceDiff, Uses, MaxUses, UsesLeft, Xp}
  GetTrades = function()
    local out = {}
    if not VillagerService.IsTrading() then return list(out) end
    for _, d in ipairs(native.tradesFull()) do
      out[#out + 1] = {
        Index = d.index,
        Input = { { itemEnum(d.aId), d.aCount }, { itemEnum(d.bId), d.bCount } },
        Output = { itemEnum(d.rId), d.rCount },
        OutputName = d.rName,
        IsLocked = d.locked,
        Uses = d.uses, MaxUses = d.maxUses, UsesLeft = d.maxUses - d.uses,
        Price = d.aCount, BasePrice = d.aBase, PriceChange = d.aCount - d.aBase,
        IsDiscounted = d.aCount < d.aBase, IsMarkedUp = d.aCount > d.aBase,
        Demand = d.demand, SpecialPriceDiff = d.specialPriceDiff, PriceMultiplier = d.priceMultiplier, Xp = d.xp,
      }
    end
    return list(out)
  end,
  GetOffers = function() return VillagerService.IsTrading() and wrapList(native.trades(), offer) or list({}) end,
  FindTrade = function(q)
    for _, o in ipairs(VillagerService.GetOffers()) do
      if o.Result and matches({ Id = o.Result.Id, Name = o.Result.Name, Kind = "", Empty = false }, q) then return o end
    end
  end,
  -- Trade(index or item, times) returns the number of local result clicks, not a server purchase count.
  Trade = function(which, times)
    if not VillagerService.IsTrading() then return 0, "The trading window is not open" end
    local menu = native.containerInfo().id
    local current = I.actionGuard(true)
    local function open()
      if not current() then return false end
      if VillagerService.IsTrading() and native.containerInfo().id == menu then return true end
      I.actionReason("menu_changed")
      return false
    end
    local index = type(which) == "number" and which or nil
    check(not index or (index >= 1 and index % 1 == 0), "Trade: expected a 1-based offer index")
    if not index then local o = VillagerService.FindTrade(which); if not o then return 0, "No such offer" end index = o.Index end
    local done = 0
    for _ = 1, times or 1 do
      if not open() then break end
      I.actionCall("tradeSelect", index)
      waitTicks(2)
      if not open() then break end
      if not I.actionCall("tradeTake") then I.actionReason("result_not_ready") break end
      done = done + 1
      waitTicks(2)
    end
    return done
  end,
  Close = function(opts) InventoryService.Close(opts) end,
})

-- ---------------------------------------------------------------------------
-- GhostService (client only: never sends packets)
local ghostInventories = {}
local GhostInventory = {}
GhostInventory.__index = function(self, k) return bound(self, GhostInventory[k]) end
function GhostInventory:Close() native.ghostInventoryClose(self.Id) end
function GhostInventory:IsOpen() return native.screenOpen() == "GhostInventoryScreen" and not self.closed end
local function itemSpec(v)
  if v == nil then return nil end
  if type(v) == "table" and not I.isEnumItem(v) then return idOf(v.item or v.Item or "air"), v.count or v.Count or 1, v.name or v.Name end
  return idOf(v, "item"), 1, nil
end
connect("ghostinv", function(id, slot, inChest, button, mode)
  button = button + 1 -- 1 = left, 2 = right, like MouseButton1/2
  local inv = ghostInventories[id]
  if not inv then return end
  if inChest then
    local s = inv.Slots[slot]
    if s then s.Clicked:Fire(button, mode) end
    inv.SlotClicked:Fire(slot, button, mode)
  else
    inv.PlayerSlotClicked:Fire(slot, button, mode)
  end
end)
connect("ghostinvclose", function(id)
  local inv = ghostInventories[id]
  if not inv then return end
  inv.closed, ghostInventories[id] = true, nil
  inv.Closed:Fire()
  inv.Closed:DisconnectAll()
  inv.SlotClicked:DisconnectAll()
  inv.PlayerSlotClicked:DisconnectAll()
  for _, slot in ipairs(inv.Slots) do slot.Clicked:DisconnectAll() end
end)
local GhostService = service("GhostService", {
  SpawnItem = function(opts, item, count, name)
    if type(opts) ~= "table" then opts = { slot = opts, item = item, count = count, name = name } end
    local id, c, n = itemSpec(opts.item)
    native.ghostItem(opts.slot or native.selectedSlot(), id, opts.count or c or 1, opts.name or n or "")
  end,
  SpawnBlock = function(opts, b, c, block)
    if type(opts) ~= "table" or I.isVector3(opts) then
      if type(opts) == "number" then opts = { position = Vector3.new(opts, b, c), block = block } else opts = { position = opts, block = b } end
    end
    local x, y, z = xyz(opts.position or opts.Position or opts, nil, nil, "SpawnBlock")
    native.ghostBlock(x, y, z, idOf(opts.block or opts.Block, "block"))
  end,
  SpawnEntity = function(opts)
    check(type(opts) == "table", "SpawnEntity: expected a table {entity=Enum.Entities.Zombie, position=Vector3.new(...)}")
    local x, y, z = xyz(opts.position or opts.Position or Services.PlayerService.GetPosition(), nil, nil, "SpawnEntity")
    local id = native.ghostEntity(idOf(opts.entity or opts.Entity, "entity"), x, y, z, opts.name or "", opts.yaw or 0)
    local e = makeEntity(native.entityGet(id)) or makeEntity({ entityId = id, x = x, y = y, z = z, eyeY = y, type = idOf(opts.entity or opts.Entity), name = opts.name or "" })
    rawset(e, "Move", I.withoutSelf(e, function(a, b, c) local nx, ny, nz = xyz(a, b, c, "Move"); native.ghostEntityMove(id, nx, ny, nz) end))
    rawset(e, "Destroy", function() native.ghostEntityRemove(id) end)
    return e
  end,
  -- SpawnInventory({slots = {[1] = Enum.Items.Diamond, [9] = "Diamond Sword"}, title = "Shop", rows = 3})
  SpawnInventory = function(opts)
    opts = opts or {}
    local slots = opts.slots or opts.Slots or {}
    local maxSlot = 0
    local spec = {}
    for k, v in pairs(slots) do
      check(type(k) == "number" and k % 1 == 0 and k >= 1 and k <= 54, "SpawnInventory: slot numbers 1-54")
      maxSlot = max(maxSlot, k)
      local id, count, name = itemSpec(v)
      spec[#spec + 1] = floor(k) .. "=" .. id .. "*" .. floor(count) .. "*" .. tostring(name or ""):gsub("[;*=]", "")
    end
    local rows = opts.rows or opts.Rows or max(1, math.ceil(maxSlot / 9))
    check(type(rows) == "number" and rows % 1 == 0 and rows >= 1 and rows <= 6 and rows * 9 >= maxSlot, "SpawnInventory: use 1-6 rows with space for all slots")
    local id = native.ghostInventory(rows, tostring(opts.title or opts.Title or "Inventory"), table.concat(spec, ";"))
    local inv = setmetatable({ Id = id, Rows = rows, Slots = {}, SlotClicked = Signal.new(), PlayerSlotClicked = Signal.new(), Closed = Signal.new() }, GhostInventory)
    for i = 1, rows * 9 do
      local slotIndex = i
      local s = { Index = i, Clicked = Signal.new() }
      s.Item = slots[i]
      s.Set = I.withoutSelf(s, function(item, count, name)
        local sid, c, n = itemSpec(item)
        s.Item = item
        native.ghostInventorySet(id, slotIndex, sid or "air", count or c or 1, name or n or "")
      end)
      function s.Clear() s:Set("air") end
      inv.Slots[i] = s
    end
    ghostInventories[id] = inv
    return inv
  end,
  Clear = function() native.ghostClear(); native.ghostName(nil) end,
  -- SetGamemode(Enum.Gamemode.Creative): only your client switches (creative inventory, flying); the server keeps the real one.
  SetGamemode = function(mode) native.ghostGamemode(idOf(mode, "game mode")) end,
  -- SetName("Steve"): your name as only you see it (above your head in F5, Tab list).
  SetName = function(name) native.ghostName(name and tostring(name) or nil) end,
  ResetName = function() native.ghostName(nil) end,
})

-- ---------------------------------------------------------------------------
-- Camera
local Camera = setmetatable({}, {
  __index = function(_, k)
    if k == "Name" or k == "ClassName" then return "Camera" end
    local method = Services.CameraService[k]
    if type(method) == "function" then return I.withoutSelf(Services.CameraService.CurrentCamera, method) end
    local c = native.cameraInfo()
    if not c then return nil end
    if k == "Position" then return Vector3.new(c.x, c.y, c.z) end
    if k == "LookVector" then return Vector3.new(c.lx, c.ly, c.lz) end
    if k == "Yaw" then return c.yaw elseif k == "Pitch" then return c.pitch end
    if k == "FieldOfView" then return c.fov end
    if k == "Perspective" then return Enum.Perspective:FromValue(c.perspective) end
    return Services.CameraService[k]
  end,
  __newindex = function(_, k, v)
    if k == "FieldOfView" then native.settingSet("Fov", v)
    elseif k == "Perspective" then native.settingSet("Perspective", idOf(v))
    else rawerror("Camera: you can change FieldOfView and Perspective", 2) end
  end,
})
-- Rotation style for this script: "human" (default for speed tables and SetHumanize(true)) or "linear".
local humanize = false
-- speed: nil/0 = at once; number = degrees per tick (or, with SetHumanize(true), a speed multiplier where 10 = normal);
-- table {Human = true, Speed = 1}; or the string "human".
local function rotateArgs(speed)
  if type(speed) == "table" then
    local human = speed.Human ~= false and speed.human ~= false
    return tonumber(speed.Speed or speed.speed) or 1, human
  end
  if speed == "human" then return 1, true end
  speed = tonumber(speed) or 0
  if humanize and speed > 0 then return speed / 10, true end
  return speed, false
end
local function rotateTo(yaw, pitch, speed)
  local s, human = rotateArgs(speed)
  native.rotateEx(yaw, pitch, s, human)
end
local function lookAtPoint(x, y, z, speed)
  local yaw, pitch = native.anglesTo(x, y, z)
  rotateTo(yaw, pitch, speed)
end
-- Silent look target: entity -> follow it, block / Vector3 / x, y, z -> a point. Returns the native args.
local function silentArgs(a, b, c, d, e)
  if type(a) == "table" and getmetatable(a) == Entity then return "entity", a.Id, nil, nil, b, c end
  if type(a) == "table" and getmetatable(a) == Block then return "point", a.X + 0.5, a.Y + 0.5, a.Z + 0.5, b, c end
  if type(a) == "table" then return "point", a.X, a.Y, a.Z, b, c end
  return "point", a, b, c, d, e
end
service("CameraService", {
  -- SilentLookAt(target, seconds?, speed?): the player turns to target (head, body, walking with W, hits, item
  -- use) while the camera stays where you look; in F5 you see the head turn. target = entity (followed while it
  -- moves), block, Vector3 or x, y, z. speed = degrees per tick (default 25, 0 = instant). Lasts until
  -- ClearSilentLook(), the next SilentLookAt, the given seconds, or the end of the script.
  SilentLookAt = function(a, b, c, d, e)
    local mode, x, y, z, seconds, speed = silentArgs(a, b, c, d, e)
    check(type(x) == "number" and (mode == "entity" or type(y) == "number" and type(z) == "number"),
      "SilentLookAt: give an entity, block, Vector3 or x, y, z")
    native.silentLook(mode, x, y, z, tonumber(seconds) or 0, tonumber(speed))
  end,
  -- SilentRotation(yaw, pitch, seconds?, speed?): like SilentLookAt, with angles.
  SilentRotation = function(yaw, pitch, seconds, speed) native.silentLook("angles", yaw, pitch, nil, tonumber(seconds) or 0, tonumber(speed)) end,
  -- ClearSilentLook(): the player looks where the camera looks again.
  ClearSilentLook = function() native.silentLook(nil) end,
  -- IsSilentTurning(): true while the player is still turning to the silent target.
  IsSilentTurning = function() return native.silentTurning() end,
  IsSilentLooking = function() return native.silentLooking() end,
  -- LookAt(target, speed): target = Vector3, block, entity or x, y, z.
  LookAt = function(a, b, c, speed)
    if type(a) == "table" and getmetatable(a) == Entity then
      local p = a.EyePosition or a.Position
      return lookAtPoint(p.X, p.Y, p.Z, b)
    end
    if type(a) == "table" and getmetatable(a) == Block then return lookAtPoint(a.X + 0.5, a.Y + 0.5, a.Z + 0.5, b) end
    local x, y, z = xyz(a, b, c, "LookAt")
    if type(a) == "table" then speed = b end
    return lookAtPoint(x, y, z, speed)
  end,
  SetRotation = function(yaw, pitch, speed) rotateTo(yaw, pitch, speed) end,
  -- Human-like aim: SetHumanize(true) makes every LookAt / SetRotation of this script move like a hand on a mouse.
  SetHumanize = function(on) humanize = on ~= false end,
  IsHumanized = function() return humanize end,
  -- Track(entity, speed?, human?): keep aiming at a moving entity (spring motion) until StopTracking() or the
  -- player moves the mouse. speed 1 = normal.
  Track = function(entity, speed, human)
    check(type(entity) == "table" and type(entity.Id) == "number" or type(entity) == "number", "Track: expected an entity")
    native.camTrack(type(entity) == "number" and entity or entity.Id, tonumber(speed) or 1, human ~= false)
  end,
  StopTracking = function() native.camTrack(nil) end,
  IsTracking = function() return native.camTracking() end,
  -- WaitForRotation(timeout) returns false on timeout, death or world change, true when the rotation finishes.
  WaitForRotation = function(timeout)
    local t, current = 0, I.actionGuard(false)
    while native.cameraMoving() and not native.camTracking() do
      waitTicks(1)
      if not current() then return false end
      t = t + 1
      if timeout and t >= timeout * 20 then return false end
    end
    return true
  end,
  -- GetRotation(): yaw, pitch of the player (pitch 90 = straight down).
  GetRotation = function()
    if not native.inGame() then return nil end
    local i = native.playerInfo()
    return i.yaw, i.pitch
  end,
  Cancel = function() native.cancelCamera() end,
  IsMoving = function() return native.cameraMoving() end,
  SetPerspective = function(p) native.settingSet("Perspective", idOf(p)) end,
  SetFieldOfView = function(f) native.settingSet("Fov", f) end,
  GetInfo = function() return native.cameraInfo() end,
  -- Freecam: the camera flies on its own (WASD, space/shift, sprint = faster), the player stays where it is.
  -- The crosshair targets from the camera, so you can break, place, use and hit what the camera looks at
  -- (the server still needs it to be in reach of the player).
  -- SetFreecam(true, 1.5) or SetFreecam(true, {Speed = 1, Rotate = true, ScrollSpeed = 0.25, ToggleOnDamage = false,
  -- ToggleOnDeath = true}). Rotate: the player turns to what the camera targets. ScrollSpeed: how much the mouse
  -- wheel changes the speed (0 = the wheel picks hotbar slots as usual).
  SetFreecam = function(on, opts)
    if type(opts) == "table" then
      native.camFreecam(on ~= false, opts.Speed, opts.Rotate, opts.ScrollSpeed, opts.ToggleOnDamage, opts.ToggleOnDeath)
    else
      native.camFreecam(on ~= false, opts)
    end
  end,
  IsFreecam = function() return native.camState().freecam end,
  GetFreecamSpeed = function() return native.camState().freecamSpeed end,
  -- SetFreecamPosition(pos, yaw?, pitch?): moves the free camera there, and turns it (freecam must be on).
  SetFreecamPosition = function(pos, yaw, pitch)
    local x, y, z = xyz(pos, nil, nil, "SetFreecamPosition")
    native.camFreecamPos(x, y, z, yaw, pitch)
  end,
  -- Freelook: look around (also in third person) without turning the player.
  SetFreelook = function(on) native.camFreelook(on ~= false) end,
  -- Zoom: 1 = normal, 4 = four times closer. Does not touch the FOV setting.
  SetZoom = function(z) native.camZoom(tonumber(z) or 1) end,
  -- SetDistance(8): third-person camera distance (nil = normal, 4). clip = true: goes through walls.
  SetDistance = function(d, clip) native.camDistance(d, clip == true) end,
  SetNoHurtCam = function(on) native.camNoHurt(on ~= false) end,
  SetViewBobbing = function(on) native.camNoBob(on == false) end,
  -- GetState(): {Freecam, Freelook, Zoom, Distance, Clip, NoHurtCam, NoBob, Position, Yaw, Pitch} (the real camera).
  GetState = function()
    local s = native.camState()
    return { Freecam = s.freecam, Freelook = s.freelook, Zoom = s.zoom, Distance = s.distance, Clip = s.clip,
      NoHurtCam = s.noHurtCam, NoBob = s.noBob, Position = s.x and Vector3.new(s.x, s.y, s.z) or nil, Yaw = s.yaw, Pitch = s.pitch }
  end,
  GetPosition = function() local s = native.camState(); return s.x and Vector3.new(s.x, s.y, s.z) or nil end,
  -- WorldToScreen(pos): where a world point is on the screen in Lua UI pixels: x, y, onScreen. nil when behind you.
  WorldToScreen = function(a, b, c)
    local x, y, z = xyz(a, b, c, "WorldToScreen")
    return native.worldToScreen(x, y, z)
  end,
  ResetAll = function()
    native.camFreecam(false) native.camFreelook(false) native.camZoom(1) native.camDistance(nil, false)
    native.camNoHurt(false) native.camNoBob(false)
  end,
})
Services.CameraService.CurrentCamera = Camera

-- ---------------------------------------------------------------------------
-- The game tree: game.Entities, game.Blocks, game.UserInterface, game.World... (what the explorer shows).
-- A folder has Name, ClassName, GetChildren(), FindFirstChild(name) and its own functions; "." and ":" both work.
local function folder(name, methods, lookup)
  local obj = {}
  local m = {}
  for k, fn in pairs(methods) do
    m[k] = type(fn) == "function" and function(a, ...) if rawequal(a, obj) then return fn(...) end return fn(a, ...) end or fn
  end
  if not m.FindFirstChild then
    m.FindFirstChild = function(a, b)
      local n = rawequal(a, obj) and b or a
      for _, c in ipairs(methods.GetChildren and methods.GetChildren() or {}) do if c.Name == n then return c end end
    end
  end
  return setmetatable(obj, {
    __index = function(_, k)
      if k == "Name" or k == "ClassName" then return name end
      if m[k] ~= nil then return m[k] end
      if lookup then return lookup(k) end
    end,
    __newindex = function() rawerror("game." .. name .. " is read-only", 2) end,
    __tostring = function() return name end,
  })
end
I.folder = folder

local function raycastResult(r)
  if not r then return nil end
  local res = { Position = Vector3.new(r.x, r.y, r.z), Distance = r.distance, Face = r.face }
  if r.type == "entity" then res.Entity = makeEntity(r.entity); res.Hit = res.Entity
  else res.Block = makeBlock(r.block); res.Hit = res.Block end
  return res
end

local World = folder("World", {
  -- Raycast(origin, direction): direction's length is the distance. Raycast() = what you look at (20 blocks).
  Raycast = function(origin, direction)
    if not native.inGame() then return nil end
    if origin == nil then return raycastResult(native.raycast(20)) end
    if type(origin) == "number" then return raycastResult(native.raycast(origin)) end
    check(I.isVector3(origin) and I.isVector3(direction), "Raycast: give a distance or two Vector3 values (origin, direction)")
    local len = direction.Magnitude
    local u = direction.Unit
    return raycastResult(native.raycast(origin.X, origin.Y, origin.Z, u.X, u.Y, u.Z, len))
  end,
  GetInfo = function() if not native.inGame() then return nil end return native.worldInfo() end,
  GetChildren = function() return {} end,
}, function(k)
  if not native.inGame() then return nil end
  local w = native.worldInfo()
  if k == "Time" then return w.time end
  if k == "ClockTime" then return ((w.time / 1000) + 6) % 24 end
  if k == "Day" then return w.day end
  if k == "IsDay" then return w.time < 12542 or w.time > 23460 end
  local map = { IsRaining = "raining", IsThundering = "thundering", Dimension = "dimension", Biome = "biome",
    Fps = "fps", Server = "server", IsSingleplayer = "singleplayer", PlayerCount = "playerCount", Light = "light" }
  if map[k] then return w[map[k]] end
end)

local Entities = folder("Entities", {
  -- GetChildren(radius?): every loaded entity (nearest first), 64 blocks by default.
  GetChildren = function(radius)
    if not native.inGame() then return list({}) end
    return EntityService.GetEntities({ range = radius or 64 })
  end,
  GetPlayers = function() return Players.GetPlayers() end,
  GetNearest = function(radius, filter) return EntityService.GetNearest(radius, filter) end,
  GetTarget = function() return EntityService.GetTarget() end,
  GetEntity = function(id) return EntityService.GetEntity(id) end,
}, function(k)
  if k == "LocalPlayer" then return LocalPlayer end
  if k == "Target" then return native.inGame() and EntityService.GetTarget() or nil end
end)

local Blocks = folder("Blocks", {
  -- GetChildren(radius?): the non-air blocks around you (4 blocks, at most 128).
  GetChildren = function(radius)
    if not native.inGame() then return list({}) end
    return Services.Blocks.GetBlocksInRadius(radius or 4, nil, 128)
  end,
  GetBlock = function(a, b, c) return Services.Blocks.GetBlock(a, b, c) end,
  FindBlocks = function(block, radius, limit) return Services.Blocks.FindBlocks(block, radius, limit) end,
  FindNearest = function(block, radius) return Services.Blocks.FindNearest(block, radius) end,
  GetDeleted = function() return deletedBlocks() end,
}, function(k)
  if k == "Target" then return native.inGame() and Services.Blocks.GetTargetBlock() or nil end
end)

local PlayersFolder = folder("Players", {
  GetChildren = function() return native.inGame() and Players.GetPlayers() or list({}) end,
  GetPlayer = function(name) return Players.GetPlayer(name) end,
}, function(k) if k == "LocalPlayer" then return LocalPlayer end end)

local Inventory = folder("Inventory", {
  GetChildren = function() return native.inGame() and Services.InventoryService.GetInventory() or {} end,
})

local gameOrder = { "Entities", "Players", "Blocks", "Inventory", "World", "Camera", "LocalPlayer" }
local gameChildren = { Entities = Entities, Players = PlayersFolder, Blocks = Blocks, Inventory = Inventory, World = World,
  Camera = Camera, LocalPlayer = LocalPlayer }
-- Adds a child to the game tree (ui.lua adds UserInterface).
I.addToGame = function(name, obj)
  if not gameChildren[name] then gameOrder[#gameOrder + 1] = name end
  gameChildren[name] = obj
end
game = folder("game", {
  GetChildren = function()
    local out = {}
    for i, n in ipairs(gameOrder) do out[i] = gameChildren[n] end
    return out
  end,
  IsInGame = function() return native.inGame() end,
}, function(k) return gameChildren[k] end)

-- ---------------------------------------------------------------------------
-- 3D drawings (RenderService.DrawLine / DrawBox)
local newDrawing
local function anchor(id, which, v)
  if v == "camera" or v == nil then native.r3Anchor(id, which, "camera") return end
  if type(v) == "table" and rawget(v, "_d") then
    if v.ClassName == "Block" then native.r3Anchor(id, which, "block", v.X, v.Y, v.Z)
    else native.r3Anchor(id, which, "entity", v.Id, which == 1 and 0.5 or 0.5) end
    return
  end
  local x, y, z = xyz(v, nil, nil, "drawing position")
  native.r3Anchor(id, which, "point", x, y, z)
end
local Drawing = {}
local drawingProps = { Color = true, Transparency = true, FillTransparency = true, Thickness = true, Visible = true,
  AlwaysOnTop = true, MaxDistance = true, Size = true }
Drawing.__index = function(d, k)
  if k == "Remove" or k == "Destroy" then return function() native.r3Remove(rawget(d, "id")); rawset(d, "removed", true) end end
  return rawget(d, "_p")[k]
end
Drawing.__newindex = function(d, k, v)
  local id = rawget(d, "id")
  if k == "From" or k == "Target" then anchor(id, 1, v)
  elseif k == "To" then anchor(id, 2, v)
  elseif k == "Color" then native.r3Set(id, "Color", color3int(v, 0xFFFFFF))
  elseif k == "Size" then local x, y, z = xyz(v, nil, nil, "Size"); native.r3Set(id, "Size", x, y, z)
  elseif drawingProps[k] then native.r3Set(id, k, v)
  else rawerror("Drawing: unknown field " .. tostring(k), 2) end
  rawget(d, "_p")[k] = v
end
Drawing.__tostring = function(d) return "Drawing(" .. rawget(d, "kind") .. " #" .. rawget(d, "id") .. ")" end
newDrawing = function(kind, a, b, props)
  local id = native.r3New(kind)
  local d = setmetatable({ id = id, kind = kind, _p = {} }, Drawing)
  anchor(id, 1, a)
  if kind == "line" then anchor(id, 2, b) end
  for k, v in pairs(props or {}) do d[k] = v end
  return d
end

-- ---------------------------------------------------------------------------
-- Render, chat, HUD, notifications, sound
local NO_RENDER = { Fire = "noRenderFire", Water = "noRenderWater", Totem = "noRenderTotem", Pumpkin = "noRenderPumpkin",
  Vignette = "noRenderVignette", Portal = "noRenderPortal", Nausea = "noRenderNausea" }
service("RenderService", {
  SetFullbright = function(on) native.fullbright(on ~= false) end,
  -- SetItemPhysics(true): items on the ground lie flat and stop bobbing and spinning.
  SetItemPhysics = function(on) if on ~= false then native.playerSet("itemPhysics", 1) else native.playerClear("itemPhysics") end end,
  -- GetBlocks(block or {blocks}, limit?, fromCamera?): those blocks in every loaded chunk (all the game can draw, the whole
  -- render distance), nearest to the camera first (also in freecam). fromCamera = false: nearest to the player first.
  --   for _, b in ipairs(Services.RenderService.GetBlocks({"diamond_ore", "deepslate_diamond_ore"})) do b:Highlight() end
  GetBlocks = function(block, limit, fromCamera)
    check(block ~= nil, "GetBlocks: give a block or a list of blocks")
    return wrapList(native.renderBlocks(I.blockIds(block), limit, fromCamera ~= false), makeBlock)
  end,
  -- GetEntities(limit?, fromCamera?): every entity your game knows and can draw (not only near you), nearest first.
  GetEntities = function(limit, fromCamera)
    local out = {}
    for _, d in ipairs(native.renderEntities(limit, fromCamera ~= false)) do out[#out + 1] = makeEntity(d) end
    return list(out)
  end,
  -- SetNoRender("Fire", true) or SetNoRender({Fire = true, Pumpkin = true, ...}): hides screen effects.
  -- Parts: Fire, Water (overlays), Totem (animation), Pumpkin (also powder snow), Vignette, Portal, Nausea.
  SetNoRender = function(what, on)
    local function one(name, v)
      local key = NO_RENDER[name]
      check(key ~= nil, "SetNoRender: unknown part " .. tostring(name) .. " (Fire, Water, Totem, Pumpkin, Vignette, Portal, Nausea)")
      if v then native.playerSet(key, 1) else native.playerClear(key) end
    end
    if type(what) == "table" then for k, v in pairs(what) do one(k, v) end else one(what, on ~= false) end
  end,
  Highlight = function(obj, color)
    check(type(obj) == "table" and obj.Highlight, "Highlight: give a block or an entity")
    obj:Highlight(color)
  end,
  Unhighlight = function(obj) obj:Unhighlight() end,
  ClearHighlights = function() native.clearHighlights() end,
  SetFov = function(f) native.settingSet("Fov", f) end,
  SetPerspective = function(p) native.settingSet("Perspective", idOf(p)) end,
  -- SetXray(true, {blocks = {Enum.Blocks.Diamond_Ore, ...}, transparency = 1}): every other block becomes see-through
  -- (keeps its texture and collision at transparency below 1). SetXray(false) turns it off.
  SetXray = function(on, opts)
    opts = opts or {}
    local blocks = opts.blocks or opts.Blocks or I.defaultXray
    local ids = {}
    for _, b in ipairs(blocks) do ids[#ids + 1] = idOf(b, "block") end
    native.xraySet(on ~= false, table.concat(ids, ";"), opts.transparency or opts.Transparency or 1)
  end,
  IsXray = function() return native.xrayOn() end,
  -- DrawLine(from, to): a 3D line drawn every frame (follows moving entities without lag).
  -- from / to: Vector3, an entity, a block, or "camera" (the tracer start). Returns a drawing:
  --   line.Color = Color3.new(1, 0, 0)  line.Transparency = 0.3  line.Thickness = 2  line.Visible = false
  --   line.From = ... / line.To = ...  line:Remove()
  DrawLine = function(from, to, props) return newDrawing("line", from, to, props) end,
  -- DrawBox(target, props): a box around an entity or a block, or at a Vector3 with props.Size.
  -- Box fields: Color, Transparency, FillTransparency (1 = no fill), Thickness, Visible, AlwaysOnTop, Size, MaxDistance.
  DrawBox = function(target, props) return newDrawing("box", target, nil, props) end,
  ClearDrawings = function() native.r3Clear() end,
  GetDrawingCount = function() return native.r3Count() end,
})
I.defaultXray = { "diamond_ore", "deepslate_diamond_ore", "iron_ore", "deepslate_iron_ore", "gold_ore", "deepslate_gold_ore",
  "emerald_ore", "deepslate_emerald_ore", "redstone_ore", "deepslate_redstone_ore", "lapis_ore", "deepslate_lapis_ore",
  "coal_ore", "deepslate_coal_ore", "copper_ore", "deepslate_copper_ore", "nether_gold_ore", "nether_quartz_ore",
  "ancient_debris", "spawner", "chest", "trapped_chest", "barrel", "lava", "water", "obsidian", "amethyst_block", "budding_amethyst" }

-- A chat message: {Text, Source = "player" | "system" | "client", Age = seconds since it came,
-- Interactions = {{Text, Action, Value, Hover, Click()}, ...}}. Interactions are the clickable parts of the message:
-- Action is "run_command", "suggest_command", "open_url", "copy_to_clipboard", "custom"... and Click() does what clicking it does.
local function chatMessage(m)
  if type(m) ~= "table" then return m end
  local inter = {}
  for i, it in ipairs(m.Interactions or {}) do
    local id = it.Id
    it.Id = nil
    it.Click = function() return native.chatClick(id) end
    inter[i] = it
  end
  m.Interactions = list(inter)
  return m
end
local MessageReceived = Signal.new()
connect("chat", function(text, sender, message) MessageReceived:Fire(text, sender, chatMessage(message)) end)
local myCommands = {}
connect("chatcmd", function(name, rest)
  local c = myCommands[name]
  if not c then return end
  local args = {}
  for w in rest:gmatch("%S+") do args[#args + 1] = w end
  c.Callback(args, rest)
end)
local ChatService
ChatService = service("ChatService", {
  -- Send("Hej!") writes in chat, Send("/say Hej!") runs a command. Max once a second.
  Send = function(text) native.chatSend(tostring(text)) end,
  -- CreateCommand("heal", function(args, raw) ... end, "description"): typing /heal runs the function instead of sending it.
  CreateCommand = function(name, callback, description)
    if type(name) == "table" then
      callback = name.callback or name.Callback; description = name.description or name.Description; name = name.name or name.Name
    end
    check(type(name) == "string", "CreateCommand: give a command name")
    check(type(callback) == "function", "CreateCommand: give a function")
    name = (name:lower():gsub("^/", ""))
    native.chatCommand(name, true)
    local cmd = { Name = name, Description = description or "", Callback = callback }
    cmd.Delete = function() ChatService.DeleteCommand(name) end
    myCommands[name] = cmd
    return cmd
  end,
  DeleteCommand = function(name)
    if type(name) == "table" then name = name.Name end
    name = (tostring(name):lower():gsub("^/", ""))
    if myCommands[name] then native.chatCommand(name, false); myCommands[name] = nil; return true end
    return false
  end,
  -- Removes only the commands this script created.
  ClearCommands = function() for name in pairs(myCommands) do native.chatCommand(name, false) end; myCommands = {} end,
  GetCommands = function() local out = {} for _, c in pairs(myCommands) do out[#out + 1] = c end; table.sort(out, function(a, b) return a.Name < b.Name end); return list(out) end,
  Show = function(...) native.chatShow(I.joinArgs(...)) end,
  ActionBar = function(...) native.actionbar(I.joinArgs(...)) end,
  RunCommand = function(cmd) native.playerCommand(tostring(cmd)) end,
  -- GetMessages(100): the last 100 chat messages, oldest first (messages[#messages] is the newest).
  -- Each one: {Text, Source, Age, Interactions}. messages[1].Interactions[1].Click() clicks its first clickable part.
  GetMessages = function(count)
    local out = {}
    for i, m in ipairs(native.chatMessages(count or 100)) do out[i] = chatMessage(m) end
    return list(out)
  end,
})
ChatService.MessageReceived = MessageReceived

service("HudService", {
  SetText = function(id, text, x, y, color) native.hudText(tostring(id), tostring(text), x or 4, y or 4, color3int(color, 0xFFFFFF)) end,
  Remove = function(id) native.hudRemove(tostring(id)) end,
  Clear = function() native.hudClear() end,
})

-- ---------------------------------------------------------------------------
-- SidebarService, ScoreboardService, BossBarService, ActionBarService, TitleService
-- Data the server shows on the HUD, a script's own copies (client side only), and switches to hide each part.
local function seconds(v, default) return math.floor((tonumber(v) or default) * 20 + 0.5) end

local function sidebarData()
  local s = native.sidebar()
  if not s then return nil end
  local lines = {}
  for i, l in ipairs(s.Lines) do lines[i] = l.Text end
  s.Text = lines
  return s
end
local SidebarChanged = Signal.new()
local SidebarService = service("SidebarService", {
  -- Get(): the sidebar as shown: {Title, Objective, Local, Lines = {{Text, Score, ScoreText, Owner}, ...}, Text = {line strings}}
  -- top line first, or nil when there is no sidebar.
  Get = function() return sidebarData() end,
  GetTitle = function() local s = native.sidebar(); return s and s.Title or nil end,
  -- GetLines(): the line texts, top first ({} when there is no sidebar).
  GetLines = function() local s = sidebarData(); return s and s.Text or {} end,
  -- Find(text): the first line containing text (plain find), or nil.
  Find = function(text)
    local s = sidebarData()
    if not s then return nil end
    for i, l in ipairs(s.Lines) do if l.Text:find(tostring(text), 1, true) then return l.Text, i end end
  end,
  -- Set(title, lines): shows your own sidebar (client side, only you see it). lines = list of strings, top first, max 15.
  Set = function(title, lines)
    check(type(lines) == "table", "SidebarService.Set: give a title and a list of lines")
    local parts = {}
    for i, l in ipairs(lines) do parts[i] = tostring(l):gsub("\n", " ") end
    native.sidebarSet(tostring(title or ""), table.concat(parts, "\n"))
  end,
  -- Clear(): removes your own sidebar and brings back the server's one.
  Clear = function() native.sidebarClear() end,
  SetVisible = function(on) native.hudVisible("sidebar", on ~= false) end,
  IsVisible = function() return native.hudIsVisible("sidebar") end,
})
-- OnChange(sidebar): the title or a line changed (sidebar is nil when it disappeared).
I.poll({ SidebarChanged }, 1, function()
  local last = ""
  return function()
    if not native.inGame() then return end
    local s = sidebarData()
    local key = s and (s.Title .. "\0" .. table.concat(s.Text, "\0")) or ""
    if key ~= last then
      last = key
      SidebarChanged:Fire(s)
    end
  end
end)
SidebarService.OnChange = SidebarChanged

local function teamOf(p)
  if not native.inGame() then return nil end
  if type(p) == "table" then p = p.Name end
  return native.sbPlayerTeam(tostring(p))
end
service("ScoreboardService", {
  -- GetObjectives(): {Name, DisplayName, Criteria, RenderType, Slots = {"sidebar", "list", ...}} for every objective.
  GetObjectives = function() if not native.inGame() then return {} end return native.sbObjectives() end,
  GetObjective = function(name) if not native.inGame() then return nil end return native.sbObjective(tostring(name)) end,
  -- GetDisplayed(slot): the objective name shown in "sidebar", "list" (Tab) or "below_name", or nil.
  GetDisplayed = function(slot)
    if not native.inGame() then return nil end
    return native.sbDisplayed(tostring(slot or "sidebar"))
  end,
  -- GetScores(objective) returns {Owner, Text, Score, ScoreText, Hidden} entries, highest first, or nil if unavailable.
  GetScores = function(objective) if not native.inGame() then return nil end return native.sbScores(tostring(objective)) end,
  -- GetScore(player, objective): the number, or nil. player = a name or an entity.
  GetScore = function(p, objective)
    if not native.inGame() then return nil end
    if type(p) == "table" then p = p.Name end
    return native.sbScore(tostring(p), tostring(objective))
  end,
  -- GetTeams(): {Name, DisplayName, Prefix, Suffix, Color, Players = {names}} for every team.
  GetTeams = function() if not native.inGame() then return {} end return native.sbTeams() end,
  -- GetTeam(player): the team of a player (a name or an entity), or nil.
  GetTeam = teamOf,
  -- IsTeammate(player): true when the player is in your team.
  IsTeammate = function(p)
    if not native.inGame() then return false end
    local mine, theirs = native.sbPlayerTeam(native.playerName()), teamOf(p)
    return mine ~= nil and theirs ~= nil and mine.Name == theirs.Name
  end,
})

-- Boss bars
local BarMT = {}
local function makeBar(id)
  return setmetatable({ Id = id }, BarMT)
end
BarMT.__index = function(b, k)
  if k == "Remove" or k == "Destroy" then return function() native.bossBarRemove(rawget(b, "Id")) end end
  for _, d in ipairs(native.bossBars()) do
    if d.Id == rawget(b, "Id") then return d[k] end
  end
  if k == "Exists" then return false end
end
BarMT.__newindex = function(b, k, v)
  if k == "Color" or k == "Overlay" then v = I.isEnumItem(v) and v.Value or tostring(v) end
  native.bossBarSet(rawget(b, "Id"), k, k == "Progress" and (tonumber(v) or 0) or v)
end
BarMT.__tostring = function(b) return "BossBar " .. tostring(b.Name) end

local OnBarAdded, OnBarRemoved, OnBarChanged = Signal.new(), Signal.new(), Signal.new()
I.poll({ OnBarAdded, OnBarRemoved, OnBarChanged }, 1, function()
  local last = {}
  return function()
    if not native.inGame() then return end
    local now = {}
    for _, d in ipairs(native.bossBars()) do
      now[d.Id] = d
      local old = last[d.Id]
      if not old then OnBarAdded:Fire(d)
      elseif old.Name ~= d.Name or math.abs(old.Progress - d.Progress) > 1e-4 or old.Color ~= d.Color then OnBarChanged:Fire(d, old) end
    end
    for id, d in pairs(last) do if not now[id] then OnBarRemoved:Fire(d) end end
    last = now
  end
end)
local BossBarService = service("BossBarService", {
  -- GetBossBars(): {Id, Name, Progress (0-1), Color, Overlay, DarkenScreen, PlayMusic, CreateFog, Local} for every bar shown.
  GetBossBars = function() return native.bossBars() end,
  -- Find(text): the first bar whose name contains text, or nil.
  Find = function(text)
    for _, d in ipairs(native.bossBars()) do if d.Name:find(tostring(text), 1, true) then return d end end
  end,
  -- Create({Name, Progress, Color, Overlay}): your own bar (client side). Change bar.Name / Progress / Color / Overlay,
  -- bar:Remove(). Color: Enum.BossBarColor or "pink", "blue", "red", "green", "yellow", "purple", "white".
  -- Overlay: Enum.BossBarOverlay or "progress", "notched_6", "notched_10", "notched_12", "notched_20".
  Create = function(o)
    if type(o) ~= "table" then o = { Name = o } end
    local c, ov = o.Color or "purple", o.Overlay or "progress"
    return makeBar(native.bossBarAdd(tostring(o.Name or ""), tonumber(o.Progress) or 1,
      I.isEnumItem(c) and c.Value or tostring(c), I.isEnumItem(ov) and ov.Value or tostring(ov)))
  end,
  SetVisible = function(on) native.hudVisible("bossbars", on ~= false) end,
  IsVisible = function() return native.hudIsVisible("bossbars") end,
})
BossBarService.OnAdded = OnBarAdded
BossBarService.OnRemoved = OnBarRemoved
-- OnChanged(bar, old): name, progress or color changed.
BossBarService.OnChanged = OnBarChanged

-- Action bar: the text line above the hotbar.
local OnActionBar = Signal.new()
local ActionBarService = service("ActionBarService", {
  -- GetText(): the action bar text shown now ("" when none).
  GetText = function() local h = native.hudState(); return h.actionbarTime > 0 and h.actionbar or "" end,
  IsShowing = function() return native.hudState().actionbarTime > 0 end,
  -- Show(text): shows text there (client side, about 3 seconds).
  Show = function(...) native.actionbar(I.joinArgs(...)) end,
  SetVisible = function(on) native.hudVisible("actionbar", on ~= false) end,
  IsVisible = function() return native.hudIsVisible("actionbar") end,
})
-- OnMessage(text): a new action bar message (from the server or from Show).
I.poll({ OnActionBar }, 1, function()
  local lastText, lastTime = nil, 0
  return function()
    if not native.inGame() then return end
    local h = native.hudState()
    if h.actionbarTime > lastTime or (h.actionbarTime > 0 and h.actionbar ~= lastText) then OnActionBar:Fire(h.actionbar) end
    lastText, lastTime = h.actionbar, h.actionbarTime
  end
end)
ActionBarService.OnMessage = OnActionBar

-- Titles: the big text in the middle of the screen.
local OnTitle = Signal.new()
local TitleService = service("TitleService", {
  -- GetTitle(), GetSubtitle(): what is shown now ("" when nothing).
  GetTitle = function() local h = native.hudState(); return h.titleTime > 0 and h.title or "" end,
  GetSubtitle = function() local h = native.hudState(); return h.titleTime > 0 and h.subtitle or "" end,
  IsShowing = function() return native.hudState().titleTime > 0 end,
  -- GetTimes(): fadeIn, stay, fadeOut in seconds.
  GetTimes = function() local h = native.hudState(); return h.fadeIn / 20, h.stay / 20, h.fadeOut / 20 end,
  -- Show(title, subtitle?, stay?, fadeIn?, fadeOut?): client side, times in seconds (3, 0.5, 1 by default).
  Show = function(title, subtitle, stay, fadeIn, fadeOut)
    native.titleShow(tostring(title or ""), tostring(subtitle or ""), seconds(fadeIn, 0.5), seconds(stay, 3), seconds(fadeOut, 1))
  end,
  Clear = function() native.titleClear() end,
  SetVisible = function(on) native.hudVisible("title", on ~= false) end,
  IsVisible = function() return native.hudIsVisible("title") end,
})
-- OnTitle(title, subtitle): a new title (from the server or from Show).
I.poll({ OnTitle }, 1, function()
  local lastTitle, lastTime = nil, 0
  return function()
    if not native.inGame() then return end
    local h = native.hudState()
    if h.titleTime > lastTime or (h.titleTime > 0 and h.title ~= lastTitle) then OnTitle:Fire(h.title, h.subtitle) end
    lastTitle, lastTime = h.title, h.titleTime
  end
end)
TitleService.OnTitle = OnTitle

-- ---------------------------------------------------------------------------
-- DialogService: the dialog windows of 1.21.6+ (server menus with text, items, inputs and buttons: the /dialog
-- command, server links, quick actions). Read the open dialog, fill its inputs, press its buttons the same way a
-- click does, or show your own dialog (client side) whose buttons call your functions.
do -- (its own block: the main chunk is near the 200 locals limit)
local localDialogs = {}
-- @field Dialog.Id (number): its number; DialogService.Get().LocalId is the same while it is open.
-- @field Dialog.ButtonClicked (event): (label, values) when one of its buttons is pressed; values = {key = value} of the inputs.
-- @field Dialog.Closed (event): fires once when it closes (button, Esc, another screen, dialog:Close()).
local DialogObj = {}
DialogObj.__index = function(self, k) return bound(self, DialogObj[k]) end
-- dialog:IsOpen(): true while your dialog is on screen.
function DialogObj:IsOpen() local d = native.dialogGet() return d ~= nil and d.LocalId == self.Id end
-- dialog:Close(): closes it (no button runs).
function DialogObj:Close() if self:IsOpen() then native.dialogClose(true) end end

local function dialogValues(data, types)
  local values = {}
  if type(data) == "table" then
    for k, v in pairs(data) do
      if types[k] == "boolean" then v = v == true or v == 1 or v == "true" end
      values[k] = v
    end
  end
  return values
end
connect("dialogaction", function(id, action, data)
  local d = localDialogs[id]
  if not d then return end
  local values = dialogValues(data, d.types)
  local index = tonumber(tostring(action):match("^b(%d+)$"))
  local b = index and d.buttons[index]
  if b and b.Callback then spawn(b.Callback, values) end
  d.ButtonClicked:Fire(b and b.Label or action, values)
end)
connect("dialogclosed", function(id)
  local d = localDialogs[id]
  if not d then return end
  localDialogs[id] = nil
  d.Closed:Fire()
  d.ButtonClicked:DisconnectAll()
  d.Closed:DisconnectAll()
end)

local INPUT_TYPES = { text = "text", boolean = "boolean", checkbox = "boolean", option = "single_option",
  options = "single_option", single_option = "single_option", slider = "number_range", number = "number_range",
  number_range = "number_range" }
local function textComponent(v) if type(v) == "table" then return v end return tostring(v or "") end

-- Turns the simple table of Show() into the game's dialog JSON.
local function dialogJson(o, types)
  local body = {}
  local bodyIn = o.Body or o.Text
  if type(bodyIn) == "string" then bodyIn = { bodyIn } end
  for _, b in ipairs(bodyIn or {}) do
    if type(b) == "table" and (b.Item or b.item) then
      local item = idOf(b.Item or b.item, "item")
      body[#body + 1] = { type = "minecraft:item", item = { id = item, count = b.Count or 1 },
        description = (b.Text or b.Description) and { contents = textComponent(b.Text or b.Description) } or nil }
    else
      body[#body + 1] = { type = "minecraft:plain_message", contents = textComponent(b), width = o.Width }
    end
  end
  local inputs = {}
  for i, inp in ipairs(o.Inputs or {}) do
    local key = tostring(inp.Key or ("input" .. i))
    check(key:match("^[%a_][%w_]*$"), "DialogService.Show: an input Key is letters, digits and _ (got \"" .. key .. "\")")
    local kind = INPUT_TYPES[tostring(inp.Type or "text"):lower()]
    check(kind, "DialogService.Show: input Type is text, boolean, option or slider")
    types[key] = kind == "boolean" and "boolean" or kind
    local j = { type = "minecraft:" .. kind, key = key, label = textComponent(inp.Label or key) }
    if kind == "text" then
      j.initial = inp.Default ~= nil and tostring(inp.Default) or nil
      j.max_length = inp.MaxLength
      j.width = inp.Width
      if inp.Lines then j.multiline = { max_lines = inp.Lines } end
    elseif kind == "boolean" then
      j.initial = inp.Default == true
    elseif kind == "single_option" then
      local opts = {}
      for k, op in ipairs(inp.Options or {}) do
        local id, label = op, op
        if type(op) == "table" then id, label = op.Id or op.Label or tostring(k), op.Label or op.Id end
        opts[#opts + 1] = { id = tostring(id), display = textComponent(label), initial = (inp.Default ~= nil and tostring(inp.Default) == tostring(id)) or nil }
      end
      check(#opts > 0, "DialogService.Show: an option input needs Options")
      j.options = opts
      j.width = inp.Width
    else
      j.start = inp.Min or 0
      j["end"] = inp.Max or 100
      j.step = inp.Step
      j.initial = inp.Default
      j.width = inp.Width
    end
    inputs[#inputs + 1] = j
  end
  local actions = {}
  local buttons = o.Buttons or { { Label = "OK" } }
  for i, b in ipairs(buttons) do
    if type(b) == "string" then b = { Label = b }; buttons[i] = b end
    actions[#actions + 1] = { label = textComponent(b.Label or ("Button " .. i)), tooltip = b.Tooltip and textComponent(b.Tooltip) or nil,
      width = b.Width, action = { type = "minecraft:dynamic/custom", id = "luancher:b" .. i } }
  end
  local j = { type = "minecraft:multi_action", title = textComponent(o.Title or "Dialog"),
    external_title = o.ExternalTitle and textComponent(o.ExternalTitle) or nil,
    can_close_with_escape = o.CanEscape ~= false, pause = o.Pause == true,
    after_action = o.KeepOpen and "none" or "close", columns = o.Columns or 1, actions = actions }
  if #body > 0 then j.body = body end
  if #inputs > 0 then j.inputs = inputs end
  return j, buttons
end

local OnDialogOpened, OnDialogClosed = Signal.new(), Signal.new()
I.poll({ OnDialogOpened, OnDialogClosed }, 1, function()
  local lastId
  return function()
    local d = native.dialogGet()
    local id = d and d.Id
    if id ~= lastId then
      if lastId then OnDialogClosed:Fire() end
      if d then OnDialogOpened:Fire(d) end
      lastId = id
    end
  end
end)
local DialogService = service("DialogService", {
  -- IsOpen(): true while a dialog window is on screen.
  IsOpen = function() return native.dialogGet() ~= nil end,
  -- Get(): the open dialog, or nil. {Type ("notice", "confirmation", "multi_action", "dialog_list", "server_links"),
  -- Title, ExternalTitle, Text (all body text), Body = {{Type = "text"|"item", Text, Item, Count, Name}},
  -- Inputs = {{Key, Type ("text"|"boolean"|"option"|"slider"), Label, Value (now), Checked, Options = {{Id, Label}}, Min, Max, Step}},
  -- Buttons = {{Index, Label, Tooltip, Action ("run_command", "open_url", "dynamic/custom"...), Command, Url, CustomId}},
  -- CanEscape, Pause, Local (shown by a script)}.
  Get = function() return native.dialogGet() end,
  -- GetTitle(), GetText(): the title and the body text of the open dialog ("" when none).
  GetTitle = function() local d = native.dialogGet() return d and d.Title or "" end,
  GetText = function() local d = native.dialogGet() return d and d.Text or "" end,
  -- GetButtons(): the labels of its buttons, in order.
  GetButtons = function()
    local d, out = native.dialogGet(), {}
    if d then for i, b in ipairs(d.Buttons) do out[i] = b.Label end end
    return out
  end,
  -- Click(button): presses a button by its number (1 = first) or label (exact, then any part, any case).
  -- It runs what the button runs: the server's command, its custom action with the inputs' values...
  Click = function(button)
    check(type(button) == "number" or type(button) == "string", "DialogService.Click: give a button number or label")
    native.dialogClick(button)
  end,
  -- SetInput(key, value): fills an input: text, true/false for a checkbox, an option's id, label or number,
  -- a number for a slider. GetInput(key): its value now, as the server would get it.
  SetInput = function(key, value) native.dialogSet(tostring(key), value) end,
  GetInput = function(key)
    local d = native.dialogGet()
    if not d then return nil end
    for _, inp in ipairs(d.Inputs) do if inp.Key == key then return inp.Value end end
  end,
  -- Close(quiet?): closes the dialog like Esc (its cancel action runs, if it has one). Close(true): just closes it.
  Close = function(quiet) native.dialogClose(quiet == true) end,
  -- WaitFor(title?, timeout?): waits for a dialog (whose title contains title), returns it or nil after timeout seconds.
  WaitFor = function(title, timeout)
    local t = 0
    while true do
      local d = native.dialogGet()
      if d and (title == nil or d.Title:lower():find(tostring(title):lower(), 1, true)) then return d end
      if timeout and t >= timeout * 20 then return nil end
      waitTicks(1)
      t = t + 1
    end
  end,
  -- Show(options) -> dialog: your own dialog (client side, the server sees nothing). options:
  -- {Title, Body (text or a list of texts and {Item, Count, Text}), Inputs = {{Key, Type = "text"|"boolean"|"option"|"slider",
  -- Label, Default, Options (for option), Min, Max, Step (for slider), MaxLength, Lines (for text)}},
  -- Buttons = {"OK", {Label, Tooltip, Callback = function(values) end}}, Columns, CanEscape (true), KeepOpen, Width}.
  -- values = {key = value} of the inputs. dialog.ButtonClicked(label, values), dialog.Closed(), dialog:Close().
  -- Show(json): a dialog in the game's own format (the JSON of /dialog show), as a string or a table.
  Show = function(o)
    local types, buttons = {}, {}
    local json
    if type(o) == "string" then json = o
    else
      check(type(o) == "table", "DialogService.Show: give a table of options or the dialog JSON")
      if o.type then json = I.jsonEncode(o)
      else local j; j, buttons = dialogJson(o, types); json = I.jsonEncode(j) end
    end
    local id = native.dialogShow(json)
    local d = setmetatable({ Id = id, buttons = buttons, types = types, ButtonClicked = Signal.new(), Closed = Signal.new() }, DialogObj)
    localDialogs[id] = d
    return d
  end,
})
-- OnOpened(dialog): a dialog window opened (dialog as Get() returns it). OnClosed(): it closed.
DialogService.OnOpened = OnDialogOpened
DialogService.OnClosed = OnDialogClosed
end

-- ---------------------------------------------------------------------------
-- CraftingService: the 2x2 grid of the inventory (always there) or an open crafting table (3x3).
-- Open a table with block:Interact() (Services.Blocks.FindNearest("crafting_table", 4):Interact()).
local function itemKey(v)
  if I.isEnumItem(v) then v = v.Value elseif type(v) == "table" then v = v.Id end
  check(type(v) == "string" and v ~= "", "CraftingService: give an item id like \"oak_planks\" or \"minecraft:stick\"")
  if v:find(":", 1, true) then return v end
  return "minecraft:" .. v:lower():gsub("%s+", "_")
end
local function recipesFor(item, craftableOnly, anyGrid)
  if not native.inGame() then return {} end
  local key = item and itemKey(item) or ""
  local list = native.craftRecipes(key, craftableOnly, anyGrid)
  -- Not an id? Try the display name ("Oak Planks").
  if #list == 0 and item and type(item) == "string" and not item:find(":", 1, true) then
    for _, r in ipairs(native.craftRecipes("", craftableOnly, anyGrid)) do
      if r.Name:lower() == item:lower() then list[#list + 1] = r end
    end
  end
  return list
end
local function waitResult(ticks, current, expected)
  for _ = 1, ticks do
    if not current() then return nil end
    local g = native.craftInfo()
    if g and g.Result and not g.Result.empty and (not expected or g.Result.id == expected) then return g.Result end
    waitTicks(1)
  end
  I.actionReason("timeout")
  return nil
end
local CraftingService = service("CraftingService", {
  -- GetGrid(): {Type = "inventory" or "crafting_table", Width, Height, Grid = {item ids, "" = empty}, Result = item}
  -- or nil when another window (chest...) is open.
  GetGrid = function()
    if not native.inGame() then return nil end
    local g = native.craftInfo()
    if g then g.Result = itemObj(g.Result) end
    return g
  end,
  IsTableOpen = function()
    if not native.inGame() then return false end
    local g = native.craftInfo()
    return g ~= nil and g.Type == "crafting_table"
  end,
  -- GetRecipes(item?, craftableOnly?): recipes from your recipe book that fit the open grid:
  -- {Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}. No item = all of them.
  GetRecipes = function(item, craftableOnly) return list(recipesFor(item, craftableOnly, false)) end,
  -- CanCraft(item): true when you have the items for it and it fits the open grid. Second value: needs a crafting table.
  CanCraft = function(item)
    if #recipesFor(item, true, false) > 0 then return true, false end
    return false, #recipesFor(item, true, true) > 0
  end,
  -- FastCraft(item, count?): crafts with the recipe book, like clicking the recipe there. count = how many items
  -- you want (default: one craft), or "all". Returns the local inventory increase. The server may correct it.
  FastCraft = function(item, count)
    local all = count == "all" or count == math.huge
    local want = all and math.huge or (tonumber(count) or 1)
    local first = recipesFor(item, true, false)[1]
    if not first then
      if #recipesFor(item, true, true) > 0 then
        rawerror("CraftingService.FastCraft: " .. tostring(item) .. " needs a crafting table. Open one first (block:Interact()).", 2)
      end
      rawerror("CraftingService.FastCraft: you cannot craft " .. tostring(item) .. " now (missing items, or the recipe is not in your recipe book)", 2)
    end
    local current = I.actionGuard(true)
    local before = ItemService.CountItem(first.Result)
    local made = 0
    while made < want do
      local r = recipesFor(item, true, false)[1]
      if not r then break end
      I.actionCall("craftPlace", r.Id, all)
      if not waitResult(20, current, first.Result) then break end
      I.actionCall("craftTake", all)
      waitTicks(2)
      if not current() then break end
      local now = ItemService.CountItem(first.Result) - before
      if now <= made then I.actionReason("no_inventory_change") break end
      made = now
    end
    if current() then I.actionCall("craftClear") end
    return made
  end,
  -- SlotCraft(slots, take?): puts items into the grid yourself. slots = {[1] = "oak_planks", [4] = "oak_planks"};
  -- grid slots are numbered left to right, top to bottom (1-4 in the inventory, 1-9 in a crafting table), nil = empty.
  -- Takes the result unless take is false. Returns the result item (or nil when nothing matches the pattern).
  SlotCraft = function(slots, take)
    check(type(slots) == "table", "CraftingService.SlotCraft: give a table like {[1] = \"oak_planks\", [4] = \"oak_planks\"}")
    local current = I.actionGuard(true)
    I.actionCall("craftClear")
    waitTicks(1)
    if not current() then return nil end
    for i = 1, 9 do
      if slots[i] ~= nil then
        local placed = I.actionCall("craftFill", i, itemKey(slots[i]), 1)
        if placed < 1 then I.actionCall("craftClear") rawerror("CraftingService.SlotCraft: no " .. tostring(slots[i]) .. " in the inventory", 2) end
      end
    end
    local output = waitResult(20, current)
    if not output then
      if current() then I.actionCall("craftClear") end
      return nil
    end
    local result = itemObj(output)
    if take ~= false then I.actionCall("craftTake", false) I.actionCall("craftClear") end
    return result
  end,
  -- PlaceRecipe(recipe or id, all?): only puts the items of a recipe into the grid (the recipe book click).
  PlaceRecipe = function(r, all) return native.craftPlace(type(r) == "table" and r.Id or r, all == true) end,
  -- Take(all?): takes the result into the inventory (all = shift-click, as many as the grid allows). Returns the count.
  Take = function(all) return native.craftTake(all == true) end,
  -- Clear(): every item in the grid back into the inventory.
  Clear = function() return native.craftClear() end,
})

service("NotificationService", {
  Notify = function(opts, text, duration, color)
    if type(opts) ~= "table" then opts = { title = opts, text = text, duration = duration, color = color } end
    native.notify(tostring(opts.title or opts.Title or I.NAME), tostring(opts.text or opts.Text or ""),
      opts.duration or opts.Duration or 4, color3int(opts.color or opts.Color, native.themeGet()))
  end,
})

service("SoundService", {
  Play = function(sound, volume, pitch)
    local id = idOf(sound, "sound")
    native.playSound(id, volume or 1, pitch or 1)
  end,
  PlayClick = function() native.playSound("minecraft:ui.button.click", 1, 1) end,
  PlayLevelUp = function() native.playSound("minecraft:entity.player.levelup", 1, 1) end,
})

-- ---------------------------------------------------------------------------
-- RunService, StorageService
local Heartbeat = Signal.new()
-- Relay one tick without allocating a second coroutine around Signal.Fire.
connect("tick", function(n)
  if Heartbeat.list[1] then Signal.Fire(Heartbeat, 0.05, n) end
end, nil, nil, true)
local RunService = service("RunService", {
  -- Delay(seconds, fn, ...) schedules one call to fn with all supplied arguments.
  Delay = function(seconds, fn, ...)
    check(type(fn) == "function", "RunService.Delay: expected a function")
    spawn(function(...) wait(seconds); fn(...) end, ...)
  end,
  Spawn = function(fn, ...) spawn(fn, ...) end,
  Wait = function(seconds) return wait(seconds) end,
  GetTick = function() return ticks() end,
  IsInGame = function() return native.inGame() end,
})
RunService.Heartbeat = Heartbeat
RunService.Stepped = Heartbeat
RunService.RenderStepped = Heartbeat
RunService.WorldJoined = Signal.new()
RunService.WorldLeft = Signal.new()
connect("join", function() RunService.WorldJoined:Fire() end)
connect("leave", function() RunService.WorldLeft:Fire() end)


-- ---------------------------------------------------------------------------
-- FishService: only reads the fishing hook. Casting and reeling are up to you
-- (e.g. Services.ItemService.UseItem("fishing_rod") with the rod in hand).
local OnBite, OnCatch = Signal.new(), Signal.new()
I.poll({ OnBite, OnCatch }, 1, function()
  local wasBiting, bitAt = false, -1000
  return function()
    if not native.inGame() then wasBiting, bitAt = false, -1000; return end
    local h = native.fishState()
    local biting = h ~= nil and h.biting
    if biting and not wasBiting then bitAt = ticks(); OnBite:Fire() end
    if h == nil and (wasBiting or ticks() - bitAt <= 20) and bitAt > 0 then bitAt = -1000; OnCatch:Fire() end
    wasBiting = biting
  end
end, true)
local FishService = service("FishService", {
  -- GetHook(): nil without a cast rod, otherwise {Position, InWater, Biting, Hooked}.
  GetHook = function()
    if not native.inGame() then return nil end
    local h = native.fishState()
    if h then return { Position = Vector3.new(h.x, h.y, h.z), InWater = h.inWater, Biting = h.biting, Hooked = h.hooked } end
  end,
  IsBiting = function() local h = native.inGame() and native.fishState(); return h and h.biting or false end,
})
FishService.OnBite = OnBite
FishService.OnCatch = OnCatch

-- ---------------------------------------------------------------------------
-- ActionService: moving by simulated keys (like holding W/A/S/D yourself) and pathfinding.
local moveKeys = { forward = "forward", backward = "back", back = "back", left = "left", right = "right" }
local function move(dir, seconds, sprint)
  native.hold(dir, true)
  if sprint then native.hold("sprint", true) native.playerSprint(true) end
  if seconds then
    wait(seconds)
    native.hold(dir, false)
    if sprint then native.hold("sprint", false) end
  end
end
local function flat(v) return math.sqrt(v.X * v.X + v.Z * v.Z) end
local ActionService
ActionService = service("ActionService", {
  -- MoveForward(seconds): walks for that long. Without seconds it keeps walking until StopMoving().
  MoveForward = function(seconds) move("forward", seconds) end,
  SprintForward = function(seconds) move("forward", seconds, true) end,
  MoveBackward = function(seconds) move("back", seconds) end,
  MoveLeft = function(seconds) move("left", seconds) end,
  MoveRight = function(seconds) move("right", seconds) end,
  -- StartMoving("forward"/"backward"/"left"/"right") holds a direction; StopMoving(dir) lets go (no dir = everything).
  StartMoving = function(dir) native.hold(moveKeys[tostring(dir):lower()] or "forward", true) end,
  StopMoving = function(dir)
    if dir then native.hold(moveKeys[tostring(dir):lower()] or "forward", false) return end
    for _, a in ipairs({ "forward", "back", "left", "right", "jump", "sneak", "sprint" }) do native.hold(a, false) end
  end,
  Jump = function() native.press("jump", 2) end,
  -- Hold jump (seconds, or until StopJump) e.g. for swimming up.
  StartJump = function() native.hold("jump", true) end,
  StopJump = function() native.hold("jump", false) end,
  Sneak = function(on) native.hold("sneak", on ~= false) end,
  Sprint = function(on) native.hold("sprint", on ~= false) if on ~= false then native.playerSprint(true) end end,
  IsMoving = function() return flat(Services.PlayerService.GetVelocity()) > 0.01 end,
  -- Simulated buttons, like a real press: input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g".
  -- Minecraft key bindings react (attack, use, walking, inventory...), and so do binds and IsKeyDown.
  -- Press(input, seconds?): presses and lets go by itself (default one tap). Does not wait.
  Press = function(input, seconds) native.simInput(keyOf(input), "click", math.max(1, floor((seconds or 0.05) * 20 + 0.5))) end,
  -- Hold(input, seconds?): holds the button down until Release(input); with seconds it lets go by itself after that.
  Hold = function(input, seconds)
    if seconds then native.simInput(keyOf(input), "click", math.max(1, floor(seconds * 20 + 0.5)))
    else native.simInput(keyOf(input), "down") end
  end,
  -- Release(input): lets go of a held button. ReleaseAll(): lets go of every button this script holds.
  Release = function(input) native.simInput(keyOf(input), "up") end,
  ReleaseAll = function() native.simReleaseAll() end,
  -- IsMouseButtonDown(button?): true while that mouse button is down (yours or held by a script); button = 1-5,
  -- "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1. IsKeyDown(key): the same for a key.
  IsMouseButtonDown = function(button) return I.isMouseButtonDown(button) end,
  IsKeyDown = function(key) return native.isKeyDown(keyOf(key)) end,
  -- IsAttacking(), IsUsing(): true while attack (left) / use (right) is held, by you or by a script.
  IsAttacking = function() return I.isMouseButtonDown(1) end,
  IsUsing = function() return I.isMouseButtonDown(2) end,
  -- Pathfind(x, y, z): the way there as a list of block positions in order (Vector3, feet level, the first is where
  -- you stand). Second value: true when the goal was reached, false = the path goes as close as it could get.
  -- Walks, steps up 1 block, drops up to 3, swims; avoids lava, fire, cactus, cobweb and magma.
  -- Only uses loaded chunks. opts.maxNodes (default 20000) limits how hard it searches.
  -- Returns an empty list and false outside a world.
  Pathfind = function(a, b, c, opts)
    if not native.inGame() then return list({}), false end
    local x, y, z
    if type(a) == "table" then x, y, z = xyz(a, nil, nil, "Pathfind") opts = b else x, y, z = a, b, c end
    opts = opts or {}
    local r = native.pathfind(floor(x), floor(y), floor(z), opts.maxNodes)
    local out = {}
    for i, pt in ipairs(r.path) do out[i] = Vector3.new(pt.x, pt.y, pt.z) end
    return list(out), r.reached
  end,
})

-- ---------------------------------------------------------------------------
-- EnchantService: enchantments on items and the enchanting table.
local function itemArg(q)
  if q == nil then return ItemService.GetHeldItem() end
  if type(q) == "number" then return ItemService.GetItem(q) end
  if type(q) == "table" and q.Slot then return ItemService.GetItem(q.Slot) end
  return ItemService.FindItem(q)
end
local function enchName(e) return (I.isEnumItem(e) and e.Value or tostring(e)):lower():gsub("^minecraft:", ""):gsub(" ", "_") end
local EnchantService
EnchantService = service("EnchantService", {
  -- GetEnchantments(item or slot or nil = held): list of {Id = "sharpness", Level = 5}.
  GetEnchantments = function(q)
    local it = itemArg(q)
    local out = {}
    if it and not it.Empty then for id, lvl in pairs(it.Enchantments) do out[#out + 1] = { Id = id, Level = lvl } end end
    table.sort(out, function(x, y) return x.Id < y.Id end)
    return list(out)
  end,
  GetLevel = function(q, ench)
    local it = itemArg(q)
    return it and not it.Empty and it.Enchantments[enchName(ench)] or 0
  end,
  HasEnchantment = function(q, ench) return EnchantService.GetLevel(q, ench) > 0 end,
  IsEnchanted = function(q) local it = itemArg(q); return it ~= nil and not it.Empty and next(it.Enchantments) ~= nil end,
  -- Enchanting table (it must be open). GetOptions(): 3 options {Option, Cost, Lapis, Hint, HintName, HintLevel, Available}.
  IsTableOpen = function() return native.inGame() and (pcall(native.enchantOptions)) or false end,
  GetOptions = function()
    if not native.inGame() then return list({}) end
    local r = native.enchantOptions()
    local out = {}
    for i, o in ipairs(r.options) do
      out[i] = { Option = o.option, Cost = o.cost, Lapis = o.lapis, Hint = o.hint, HintName = o.hintName, HintLevel = o.hintLevel, Available = o.available }
    end
    return list(out), r.lapisCount, r.item
  end,
  -- Enchant(1/2/3): presses that option like clicking it. Returns false when it cannot be bought.
  Enchant = function(option) return native.enchantClick(option) end,
})

-- ---------------------------------------------------------------------------
-- ServerService: the server you are on, the tab list, leaving and joining.
local ServerService
ServerService = service("ServerService", {
  -- Respawned:Connect(function(info) ... end): after an incoming respawn is applied.
  -- info.PreviousDimension and info.Dimension are ids. DimensionChanged distinguishes a dimension switch.
  Respawned = Signal.new(),
  -- ConnectionChanged:Connect(function(info) ... end): Kind is Phase, Transfer or Disconnected.
  -- ConnectionId groups events for one connection. Phase is the protocol id. Transfers include Host and Port.
  -- Disconnected includes the final Reason. Server-list pings use the status phase. Events arrive on a later tick.
  -- Up to 64 transitions are buffered per script before dispatch. The oldest is discarded on overflow.
  ConnectionChanged = I.packetSignal(function() native.watchConnections(true) end, function() native.watchConnections(false) end),
  -- GetConnectionInfo(): ConnectionId, Connected, Memory, Phase, Accepting, AverageReceived and AverageSent for the play connection.
  -- Averages are Minecraft's smoothed packet counts per second. Without a play connection Phase is "offline".
  GetConnectionInfo = function() return native.packetConnection() end,
  -- Ping(address): wait up to ten seconds for a Minecraft server-list reply without joining. One pending query per script.
  -- Returns Success, Ping (ms), Protocol, Version, Motd, Online and MaxPlayers (-1 if hidden), or Success=false and Error.
  Ping = function(address)
    check(type(address) == "string" and address:find("%S"), "ServerService.Ping: expected a server address")
    check(coroutine.running(), "ServerService.Ping: call from a script or spawn(), outside synchronous hooks")
    native.serverPing(address)
    -- Finish polling even if the caller's coroutine is abandoned before the reply.
    local result
    spawn(function()
      repeat
        waitTicks(1)
        local ok, data = pcall(native.serverPingPoll)
        result = ok and data or nil
        if not ok then result = { Success = false, Error = tostring(data) } end
      until result
    end)
    while not result do waitTicks(1) end
    return result
  end,
  -- GetInfo(): {Address, Name, Singleplayer, Connected, Ping, Players, Brand, LastAddress}
  GetInfo = function()
    local i = native.serverInfo()
    return { Address = i.address, Name = i.name, Singleplayer = i.singleplayer, Connected = i.connected,
      Ping = i.ping or -1, Players = i.players or 0, Brand = i.brand or "", LastAddress = i.last }
  end,
  GetAddress = function() return native.serverInfo().address end,
  GetPing = function() return native.serverInfo().ping or -1 end,
  IsSingleplayer = function() return native.serverInfo().singleplayer end,
  -- GetPlayers(): the tab list {Name, UUID, Ping, Gamemode, DisplayName}, also players far away.
  GetPlayers = function()
    local out = {}
    for i, p in ipairs(native.tabList()) do
      out[i] = { Name = p.name, UUID = p.uuid, Ping = p.ping, Gamemode = p.gamemode, DisplayName = p.display }
    end
    table.sort(out, function(a, b) return a.Name:lower() < b.Name:lower() end)
    return list(out)
  end,
  IsOnline = function(name)
    name = tostring(name):lower()
    for _, p in ipairs(native.tabList()) do if p.name:lower() == name then return true end end
    return false
  end,
  -- Disconnect(): queue leaving the current world and return false if already out of game.
  Disconnect = function() return native.serverDisconnect() end,
  -- Connect(address): request a server connection from the menu and return true when queued.
  Connect = function(address)
    check(address ~= nil and tostring(address):find("%S"), "Connect: give a server address")
    return native.serverConnect(tostring(address))
  end,
  -- Reconnect(): joins the last server again (after Disconnect or a kick).
  Reconnect = function()
    local last = native.serverInfo().last
    check(last and last ~= "", "Reconnect: no server was joined yet")
    if native.inGame() then native.serverDisconnect() repeat waitTicks(1) until not native.inGame() waitTicks(10) end
    return native.serverConnect(last)
  end,
})
connect("serverconnection", function(info) ServerService.ConnectionChanged:Fire(info) end)
connect("packetrespawn", function(before, after)
  ServerService.Respawned:Fire({ PreviousDimension = before, Dimension = after, DimensionChanged = before ~= after })
end)

-- ---------------------------------------------------------------------------
-- Keep observer reads of dimension and weather to one native snapshot per tick, including block watches.
do
  local epoch, tick, sample
  -- Return the current observer snapshot without exposing the shared table to scripts.
  function I.observeWorld()
    if tick ~= ticks() or epoch ~= I.session then
      sample = native.worldInfo()
      tick, epoch = ticks(), I.session
    end
    return sample
  end
end

-- WorldService: time, weather, dimension, biome and light.
service("WorldService", {
  -- GetInfo() returns nil outside a world, otherwise one snapshot of Time, Day, Dimension, Biome, Light,
  -- IsRaining, IsThundering, PlayerCount (loaded players), FPS, Singleplayer and Server.
  GetInfo = function()
    if not native.inGame() then return nil end
    local i = native.worldInfo()
    return { Time = i.time, Day = i.day, Dimension = i.dimension, Biome = i.biome, Light = i.light,
      IsRaining = i.raining, IsThundering = i.thundering, PlayerCount = i.playerCount, FPS = i.fps,
      Singleplayer = i.singleplayer, Server = i.server }
  end,
  -- GetExplosionDamage(pos, power?, entity?): the damage an explosion at pos does to the entity (default: you), worked
  -- out like the server: distance, blocks in the way, difficulty, armor, protection and resistance. power: end crystal 6
  -- (default), respawn anchor and bed 5, TNT 4, creeper 3. For CrystalAura: place where it hurts the target, not you.
  GetExplosionDamage = function(pos, power, entity)
    if not native.inGame() then return nil end
    local x, y, z = xyz(pos, nil, nil, "GetExplosionDamage")
    return native.explosionDamage(x, y, z, power or 6, entity and (type(entity) == "table" and entity.Id or entity) or nil) or 0
  end,
  GetTime = function() return I.worldField(native.worldInfo, "time") end,          -- 0-24000 (0 = sunrise, 6000 = noon, 18000 = midnight)
  GetDay = function() return I.worldField(native.worldInfo, "day") end,
  IsDay = function()
    if not native.inGame() then return nil end
    local t = native.worldInfo().time
    return t < 12542 or t > 23460
  end,
  IsNight = function()
    if not native.inGame() then return nil end
    local t = native.worldInfo().time
    return t >= 12542 and t <= 23460
  end,
  IsRaining = function() return I.worldField(native.worldInfo, "raining") end,
  IsThundering = function() return I.worldField(native.worldInfo, "thundering") end,
  GetDimension = function() return I.worldField(native.worldInfo, "dimension") end,  -- "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"
  GetBiome = function(a, b, c)
    if not native.inGame() then return nil end
    if a == nil then return native.worldInfo().biome end
    local x, y, z = xyz(a, b, c, "GetBiome")
    local _, _, _, biome = native.lightAt(x, y, z)
    return biome
  end,
  -- GetLight(pos): light level 0-15 there (max of block and sky light), plus block light and sky light.
  GetLight = function(a, b, c)
    if not native.inGame() then return nil end
    local x, y, z
    if a == nil then local i = native.playerInfo() x, y, z = i.x, i.y, i.z else x, y, z = xyz(a, b, c, "GetLight") end
    return native.lightAt(x, y, z)
  end,
  -- CanMobsSpawn(pos): block light 0 (mobs spawn in the dark since 1.18).
  CanMobsSpawn = function(a, b, c)
    if not native.inGame() then return nil end
    local x, y, z = xyz(a, b, c, "CanMobsSpawn")
    local _, blockLight = native.lightAt(x, y, z)
    return blockLight == 0
  end,
})

-- Compare samples from the same play session. Opening a world or reconnecting establishes a fresh baseline.
;(function()
-- Start a shared reader only for subscribed signals and dispatch each new pair of samples.
local function watch(signals, interval, read, compare, keepDuringTransfer)
  I.poll(signals, interval, function()
    local previous, session
    return function()
      if not native.inGame() then
        if not keepDuringTransfer or session ~= I.session then previous = nil end
        return
      end
      local current = read()
      if previous and session == I.session then compare(previous, current) end
      previous, session = current, I.session
    end
  end, true)
end

-- Notify listeners only when a scalar value changed, including transitions to zero or false.
local function changed(signal, before, after)
  if before ~= after then signal:Fire(before, after) end
end

local dimension, biome, weather, day = Signal.new(), Signal.new(), Signal.new(), Signal.new()
watch({ dimension, biome, weather, day }, 1, I.observeWorld, function(a, b)
  changed(dimension, a.dimension, b.dimension)
  changed(biome, a.biome, b.biome)
  if a.raining ~= b.raining or a.thundering ~= b.thundering then
    weather:Fire(a.raining, b.raining, a.thundering, b.thundering)
  end
  changed(day, a.day, b.day)
end, true)
-- OnDimensionChanged(before, after) gives both dimension IDs when the client changes dimension in one session.
Services.WorldService.OnDimensionChanged = dimension
-- OnBiomeChanged(before, after) gives the previous and current biome IDs at your position.
Services.WorldService.OnBiomeChanged = biome
-- OnWeatherChanged(wasRaining, raining, wasThundering, thundering) reports a change in either flag.
Services.WorldService.OnWeatherChanged = weather
-- OnDayChanged(before, after) gives both day numbers, including time skips.
Services.WorldService.OnDayChanged = day

local health, absorption, armor = Signal.new(), Signal.new(), Signal.new()
local food, saturation, xp, mode = Signal.new(), Signal.new(), Signal.new(), Signal.new()
watch({ health, absorption, armor, food, saturation, xp, mode }, 5, native.playerInfo, function(a, b)
  if a.uuid ~= b.uuid then return end
  if a.health ~= b.health or a.maxHealth ~= b.maxHealth then
    health:Fire(a.health, b.health, a.maxHealth, b.maxHealth)
  end
  changed(absorption, a.absorption, b.absorption)
  changed(armor, a.armor, b.armor)
  changed(food, a.food, b.food)
  changed(saturation, a.saturation, b.saturation)
  if a.xpLevel ~= b.xpLevel or a.xpProgress ~= b.xpProgress then
    xp:Fire(a.xpLevel, b.xpLevel, a.xpProgress, b.xpProgress)
  end
  changed(mode, a.gamemode, b.gamemode)
end)
-- OnHealthChanged(before, after, maxBefore, maxAfter) reports healing, damage or maximum health changes every five ticks.
Services.PlayerService.OnHealthChanged = health
-- OnAbsorptionChanged(before, after) compares absorption points every five ticks.
Services.PlayerService.OnAbsorptionChanged = absorption
-- OnArmorChanged(before, after) compares armor points every five ticks.
Services.PlayerService.OnArmorChanged = armor
-- OnHungerChanged(before, after) compares food levels every five ticks.
Services.PlayerService.OnHungerChanged = food
-- OnSaturationChanged(before, after) compares food saturation every five ticks.
Services.PlayerService.OnSaturationChanged = saturation
-- OnXPChanged(levelBefore, levelAfter, progressBefore, progressAfter) compares level and bar fraction every five ticks.
Services.PlayerService.OnXPChanged = xp
-- OnGamemodeChanged(before, after) compares game mode names every five ticks.
Services.PlayerService.OnGamemodeChanged = mode

local selected, using, movement = Signal.new(), Signal.new(), Signal.new()
watch({ selected }, 1, native.selectedSlot, function(a, b) changed(selected, a, b) end)
-- OnSelectedSlotChanged(before, after) compares selected hotbar indices (1-9) each tick, even for empty slots.
Services.InventoryService.OnSelectedSlotChanged = selected

watch({ using }, 1, function()
  local active, duration = native.usingItem()
  return { active = active, duration = duration }
end, function(a, b)
  if a.active ~= b.active then using:Fire(a.active, b.active, a.duration, b.duration) end
end)
-- OnUsingChanged(before, after, ticksBefore, ticksAfter) reports the start or end of sustained item use.
-- Sampled each tick. Stopping use does not tell you whether it completed or was cancelled.
Services.ItemService.OnUsingChanged = using

watch({ movement }, 1, function()
  local c = native.critState()
  return { OnGround = c.onGround, InWater = c.inWater, InLava = c.inLava, InWeb = c.inWeb, Climbing = c.climbing,
    Riding = c.passenger, Flying = c.flying, Gliding = c.gliding, Sprinting = c.sprinting }
end, function(a, b)
  if not I.equalFields(a, b) then movement:Fire(a, table.clone(b)) end
end)
-- OnMovementChanged(before, after) compares movement flags each tick. Both tables include OnGround, InWater,
-- InLava, InWeb, Climbing, Riding, Flying, Gliding and Sprinting. Coordinate changes alone do not trigger it.
Services.PlayerService.OnMovementChanged = movement
end)()

-- ---------------------------------------------------------------------------
-- WaypointService: named places, saved between games (per world/server).
local function wpKey()
  local i = native.serverInfo()
  local dimension = native.inGame() and native.worldInfo().dimension or ""
  if i.singleplayer and dimension ~= "" then
    local id = native.worldSaveId()
    check(id, "WaypointService: local save is unavailable")
    return "waypoints-local:" .. id .. ":" .. dimension
  end
  local where = i.address ~= "" and i.address or "single"
  return "waypoints:" .. where .. ":" .. dimension
end
local function wpLoad() return Services.StorageService.Get(wpKey(), {}) end
local function wpSave(t) Services.StorageService.Set(wpKey(), t) end
function I.waypointList(points)
  local me = native.inGame() and Services.PlayerService.GetPosition() or Vector3.new(0, 0, 0)
  local out = {}
  for n, w in pairs(points) do
    local pos = Vector3.new(w[1], w[2], w[3])
    out[#out + 1] = { Name = n, Position = pos, Distance = (pos - me).Magnitude }
  end
  table.sort(out, function(a, b) return a.Distance < b.Distance end)
  return list(out)
end
local WaypointService
WaypointService = service("WaypointService", {
  -- Add("base", pos?) - pos defaults to where you stand.
  Add = function(name, a, b, c)
    local x, y, z
    if a == nil then local p = Services.PlayerService.GetBlockPosition() x, y, z = p.X, p.Y, p.Z else x, y, z = xyz(a, b, c, "Waypoint") end
    local t = wpLoad()
    t[tostring(name)] = { floor(x), floor(y), floor(z) }
    wpSave(t)
    return Vector3.new(floor(x), floor(y), floor(z))
  end,
  Remove = function(name) local t = wpLoad(); t[tostring(name)] = nil; wpSave(t) end,
  Get = function(name) local w = wpLoad()[tostring(name)]; return w and Vector3.new(w[1], w[2], w[3]) or nil end,
  -- GetAll(): list of {Name, Position, Distance} for this save or server and dimension, nearest first.
  GetAll = function() return I.waypointList(wpLoad()) end,
  -- GetLegacy() returns old shared singleplayer points for the current dimension in GetAll format.
  -- Empty outside singleplayer. Copy a chosen point with Add(name, position). The old data stays intact.
  GetLegacy = function()
    if not native.inGame() or not native.serverInfo().singleplayer then return list({}) end
    local key = "waypoints:single:" .. native.worldInfo().dimension
    return I.waypointList(Services.StorageService.Get(key, {}))
  end,
  -- Show(name, color) / Hide(name): highlights the waypoint block.
  Show = function(name, color) local p = WaypointService.Get(name); if p then Services.RenderService.Highlight(Services.Blocks.GetBlock(p), color) end return p end,
  Hide = function(name) local p = WaypointService.Get(name); if p then Services.RenderService.Unhighlight(Services.Blocks.GetBlock(p)) end end,
})

-- ---------------------------------------------------------------------------
-- GameService: where the game is (main menu, multiplayer list, a world, a chest...). Every menu has an id:
-- main_menu, singleplayer, multiplayer, settings, video_settings, pause, chat, inventory, chest, ... or "none" in game.
local OnMenuChange, OnGameJoin, OnGameLeave = Signal.new(), Signal.new(), Signal.new()
local OnResourcePackRequest, OnResourcePackAcceptSuccess = Signal.new(), Signal.new()
connect("rprequest", function(url, required, id) OnResourcePackRequest:Fire(url, required, id) end)
connect("rpsuccess", function(url, id) OnResourcePackAcceptSuccess:Fire(url, id) end)
I.sampleSignal(OnMenuChange, "menu")
connect("menu", function(id, old) OnMenuChange:Fire(id, old) end)
connect("join", function() OnGameJoin:Fire() end)
connect("leave", function() OnGameLeave:Fire() end)
local GameService = service("GameService", {
  IsInGame = function() return native.gameInGame() end,
  -- IsInMenu(id?): a menu is open (any, or that one). In game with no menu open this is false.
  IsInMenu = function(id)
    local cur = native.gameMenuId()
    if id == nil then return cur ~= "none" end
    return cur == tostring(id)
  end,
  CurrentMenuId = function() return native.gameMenuId() end,
  CurrentMenuName = function() return native.gameMenuName() end,
  -- CurrentMenuTitle(): the title the menu shows (e.g. a chest's custom name).
  CurrentMenuTitle = function() return native.gameMenuTitle() end,
  CurrentMenuClass = function() return native.gameMenuClass() end,
  GetMenuName = function(id) return native.gameMenuName(tostring(id)) end,
  -- GetMenuIds(): {main_menu = "Main menu", ...}: every id with a fixed name.
  GetMenuIds = function() return native.gameMenuIds() end,
  -- GetServer(): {InGame, Singleplayer, Address, Name, Dimension, Players}
  GetServer = function() return native.gameServer() end,
  -- ResetGame(): undoes what code changed (player mods, hitboxes, glow, xray, packet blocks...). The Reset button does this too.
  ResetGame = function() native.resetGame() end,
  -- CloseMenu(): closes the open menu (pause, chest, inventory...). Returns true if one was open.
  CloseMenu = function() return native.gameCloseMenu() end,
  -- AcceptResourcePack(): clicks "Yes" on the server's resource pack question (the game downloads and loads it).
  -- AcceptResourcePack(false): tells the server the pack was accepted and loaded, without downloading it.
  -- Returns true when there was a pack to accept.
  AcceptResourcePack = function(download) return native.rpAccept(download ~= false) end,
  -- GetResourcePackRequests(): packs the server asked for that got no answer yet: {{Url, Hash, Required, Id}, ...}
  GetResourcePackRequests = function() return list(native.rpRequests()) end,
})
GameService.OnMenuChange = OnMenuChange
-- OnResourcePackRequest:Connect(function(url, required, id) end): the server asks to use a resource pack.
GameService.OnResourcePackRequest = OnResourcePackRequest
-- OnResourcePackAcceptSuccess:Connect(function(url, id) end): the client told the server the pack loaded fine.
GameService.OnResourcePackAcceptSuccess = OnResourcePackAcceptSuccess
GameService.OnGameJoin = OnGameJoin
GameService.OnGameLeave = OnGameLeave

-- ClipboardService: the system clipboard.
service("ClipboardService", {
  -- Set(text): copies text to the clipboard.
  Set = function(text) native.clipboardSet(tostring(text)) end,
  -- Get(): the text in the clipboard ("" when none).
  Get = function() return native.clipboardGet() end,
})

-- ---------------------------------------------------------------------------
-- JavaService: runs Java code inside the game (compiled by the game's Java), for anything the Lua API does not cover.
-- Full Java access: Minecraft, Fabric and every mod are on the classpath. Only run code you trust.
-- The code is the body of a method with `mc` (Minecraft), `player` (LocalPlayer or null) and `args` (Object[]) ready.
-- `import` lines at the top are allowed, `return value` gives the value back to Lua (numbers, strings, tables...).
-- A source with its own class runs that class's static run() or run(Object[] args). The first compile takes ~1 s;
-- the same code is compiled only once.
local function javaArgs(...) if select("#", ...) == 0 then return nil end return I.jsonEncode({ ... }) end
service("JavaService", {
  -- ExecuteJavaCode(code, ...): compiles (once) and runs the code now. Extra arguments arrive in args[0], args[1]...
  ExecuteJavaCode = function(code, ...) return native.javaRun(tostring(code), javaArgs(...)) end,
  -- Compile(code): returns a Lua function that runs the compiled code: local f = Compile(src); f(1, 2)
  Compile = function(code)
    local id = native.javaCompile(tostring(code))
    return function(...) return native.javaCall(id, javaArgs(...)) end
  end,
  -- IsAvailable(): false when the game runs on a Java without a compiler.
  IsAvailable = function() return native.javaAvailable() end,
})

-- ---------------------------------------------------------------------------
-- AccountService: the account the game was started with (Microsoft or offline). No tokens or passwords, ever.
--   local a = Services.AccountService.GetInfo()   -- {Name, UUID, Type = "microsoft" | "offline", Offline, Microsoft}
--   if Services.AccountService.IsMicrosoft() then print("premium account " .. a.Name) end
-- SetName works only on an offline account and only in the main menu (not in a world).
service("AccountService", {
  GetName = function() return (native.accountInfo()) end,
  GetUUID = function() local _, id = native.accountInfo(); return id end,
  IsOffline = function() local _, _, off = native.accountInfo(); return off end,
  IsMicrosoft = function() local _, _, off = native.accountInfo(); return not off end,
  GetAccountType = function() local _, _, off = native.accountInfo(); return off and "offline" or "microsoft" end,
  GetInfo = function()
    local name, id, off = native.accountInfo()
    return { Name = name, UUID = id, Type = off and "offline" or "microsoft", Offline = off, Microsoft = not off }
  end,
  -- SetName("Player1"): the next world or server you join uses this name.
  SetName = function(name) native.accountSetName(tostring(name)) end,
})

-- Serializer for StorageService: plain data only (numbers, strings, booleans, tables of those).
local function serialize(v, depth)
  depth = depth or 0
  check(depth < 20, "StorageService: tables nested too deep")
  local t = type(v)
  if t == "number" then return string.format("%.17g", v) end
  if t == "boolean" then return tostring(v) end
  if t == "string" then return string.format("%q", v) end
  if t == "table" then
    if I.isVector3(v) then return string.format("Vector3.new(%.17g,%.17g,%.17g)", v.X, v.Y, v.Z) end
    local parts = {}
    for k, val in pairs(v) do parts[#parts + 1] = "[" .. serialize(k, depth + 1) .. "]=" .. serialize(val, depth + 1) end
    return "{" .. table.concat(parts, ",") .. "}"
  end
  rawerror("StorageService: cannot save a value of type " .. t, 3)
end
local function deserialize(s)
  local f = loadstring("return " .. s)
  if not f then return nil end
  setfenv(f, { Vector3 = Vector3 })
  local ok, v = pcall(f)
  if ok then return v end
end
-- SwarmService: messages between all games started from this Luancher (other instances, other accounts), for
-- swarms of bots that follow one leader.
--   Services.SwarmService.Send("goto 100 64 200")
--   Services.SwarmService.OnMessage:Connect(function(text, sender, channel) print(sender .. ": " .. text) end)
do
local SwarmMessage = Signal.new()
connect("swarm", function(channel, text, sender) SwarmMessage:Fire(text, sender, channel) end)
local SwarmService = service("SwarmService", {
  -- Send(text, channel?): to every other game. channel (default "main") lets several swarms run apart.
  Send = function(text, channel) native.swarmSend(tostring(channel or "main"), tostring(text)) end,
  -- GetId(): this game's id in the swarm (changes every start).
  GetId = function() return native.swarmId() end,
})
SwarmService.OnMessage = SwarmMessage
end

-- Adds functions to a service that already exists (works with both Service.Fn() and Service:Fn()).
function I.extend(svc, t)
  for k, fn in pairs(t) do
    if type(fn) == "function" then
      svc[k] = I.withoutSelf(svc, fn)
    else
      svc[k] = fn
    end
  end
  return svc
end

-- ---------------------------------------------------------------------------
-- ModService: the mods in this instance, and calling their Java code by name.
--   for _, m in ipairs(Services.ModService.GetMods()) do print(m.Id, m.Version) end
--   local Api = Services.ModService.GetClass("me.mod.SomeApi")     -- a class: call its static methods
--   print(Api:getVersion())                                        -- Java method getVersion()
--   local obj = Services.ModService.New("me.mod.Thing", 5)         -- new Thing(5)
--   print(obj:Get("field"), obj:getName())
-- Java objects come back as proxies; plain values (numbers, strings, booleans) come back as they are.
do
local JavaMethods = {}
local JavaMeta = {}
local function proxy(id, cls)
  return setmetatable({ __h = id, __c = cls }, JavaMeta)
end
local function fromJava(tag, v, cls)
  if tag == "h" then return proxy(v, cls) end
  return v
end
local function fromItem(v)
  if type(v) == "table" and v.__h then return proxy(v.__h, v.__c) end
  return v
end
local function toJava(v, depth)
  depth = depth or 0
  if type(v) ~= "table" then return v end
  local h = rawget(v, "__h")
  if h then return { __h = h } end
  check(depth < 16, "ModService: tables nested too deep")
  if I.isVector3(v) then return { v.X, v.Y, v.Z } end
  local out = {}
  for k, x in pairs(v) do out[k] = toJava(x, depth + 1) end
  return out
end
local function args(...)
  local n = select("#", ...)
  if n == 0 then return nil end
  local parts = {}
  for i = 1, n do parts[i] = I.jsonEncode(toJava((select(i, ...)))) end
  return "[" .. table.concat(parts, ",") .. "]"
end
local function target(t)
  if type(t) == "table" and rawget(t, "__h") then return rawget(t, "__h") end
  check(type(t) == "string", "ModService: give a class name or a Java object")
  return t
end

JavaMethods.Call = function(self, name, ...) return fromJava(native.modCall(target(self), tostring(name), args(...))) end
JavaMethods.Get = function(self, field) return fromJava(native.modGet(target(self), tostring(field))) end
JavaMethods.Set = function(self, field, value) native.modSet(target(self), tostring(field), args(value)) end
JavaMethods.GetClassName = function(self) return (native.modObjInfo(rawget(self, "__h"))) end
JavaMethods.ToString = function(self) local _, s = native.modObjInfo(rawget(self, "__h")); return s end
JavaMethods.IsClass = function(self) local _, _, c = native.modObjInfo(rawget(self, "__h")); return c end
-- GetMembers(): {Name = "getName()", Kind = "method" | "field", Type, Static}, to see what you can call.
JavaMethods.GetMembers = function(self)
  local out = {}
  for _, m in ipairs(native.modMembers(rawget(self, "__h"))) do
    out[#out + 1] = { Name = m.name, Kind = m.kind, Type = m.type, Static = m.static }
  end
  return list(out)
end
-- ToTable(): a Java List / Set / array as a Lua list, a Map as {{Key, Value}, ...}.
JavaMethods.ToTable = function(self)
  local out = {}
  for i, v in ipairs(native.modItems(rawget(self, "__h"))) do
    if type(v) == "table" and not v.__h and (v.key ~= nil or v.value ~= nil) then
      out[i] = { Key = fromItem(v.key), Value = fromItem(v.value) }
    else
      out[i] = fromItem(v)
    end
  end
  return list(out)
end
JavaMethods.Release = function(self) native.modRelease(rawget(self, "__h")) end

JavaMeta.__index = function(self, k)
  local m = JavaMethods[k]
  if m then return m end
  if type(k) ~= "string" or k:sub(1, 2) == "__" then return nil end
  -- obj:anyJavaMethod(...) calls the Java method of that name
  return function(a, ...)
    if rawequal(a, self) then return JavaMethods.Call(self, k, ...) end
    if a == nil and select("#", ...) == 0 then return JavaMethods.Call(self, k) end
    return JavaMethods.Call(self, k, a, ...)
  end
end
JavaMeta.__tostring = function(self)
  local cls, s = native.modObjInfo(rawget(self, "__h"))
  return "Java " .. tostring(cls) .. ": " .. tostring(s)
end
JavaMeta.__eq = function(a, b) return rawget(a, "__h") == rawget(b, "__h") end

local function modObj(m)
  if not m then return nil end
  return { Id = m.id, Name = m.name, Version = m.version, Description = m.description, Authors = list(m.authors or {}), Environment = m.environment }
end

service("ModService", {
  -- GetMods(): every mod in this instance (Fabric, Minecraft and Java count too): {Id, Name, Version, Description, Authors}.
  GetMods = function()
    local out = {}
    for _, m in ipairs(native.modList()) do out[#out + 1] = modObj(m) end
    return list(out)
  end,
  GetMod = function(id) return modObj(native.modInfo(tostring(id))) end,
  IsLoaded = function(id) return native.modInfo(tostring(id)) ~= nil end,
  -- GetClass("full.class.Name"): the class, to call static methods (Cls:method()) and read static fields (Cls:Get("X")).
  GetClass = function(name)
    local id = native.modClass(tostring(name))
    return proxy(id, (native.modObjInfo(id)))
  end,
  -- Call("full.class.Name", "staticMethod", args...): calls a static method.
  Call = function(cls, method, ...) return fromJava(native.modCall(target(cls), tostring(method), args(...))) end,
  -- New("full.class.Name", args...): makes a new object.
  New = function(cls, ...) return fromJava(native.modNew(tostring(cls), args(...))) end,
  -- Get / Set a static field: Get("full.class.Name", "FIELD").
  Get = function(cls, field) return fromJava(native.modGet(target(cls), tostring(field))) end,
  Set = function(cls, field, value) native.modSet(target(cls), tostring(field), args(value)) end,
  -- GetEntrypoints("client"): the objects mods registered for a Fabric entrypoint ("main", "client", "modmenu"...):
  -- {Mod = "modid", Object = proxy}.
  GetEntrypoints = function(key)
    local out = {}
    for _, e in ipairs(native.modEntrypoints(tostring(key or "client"))) do
      out[#out + 1] = { Mod = e.mod, Object = e.handle and proxy(e.handle) or nil, Error = e.error }
    end
    return list(out)
  end,
})
end

-- ---------------------------------------------------------------------------
-- FileService: files in scripts/workspace, for configs and saved data. Paths are relative to that folder.
--   local cfg = Services.FileService.LoadConfig("aura", { Range = 4.5, Players = true })
--   cfg.Range = 5; Services.FileService.SaveConfig("aura", cfg)       -- scripts/workspace/aura.json
do
local function pretty(v, ind, seen)
  ind = ind or ""
  if type(v) ~= "table" or I.isVector3(v) then return I.jsonEncode(v) end
  if not next(v) then return "[]" end
  seen = seen or {}
  check(not seen[v], "FileService.WriteJSON: the table contains itself")
  seen[v] = true
  local n, count = #v, 0
  local isList = n > 0
  for k in pairs(v) do
    if type(k) ~= "number" or k % 1 ~= 0 or k < 1 or k > n then isList = false break end
    count = count + 1
  end
  local inner = ind .. "  "
  local parts = {}
  if isList and count == n then
    for i = 1, n do parts[i] = inner .. pretty(v[i], inner, seen) end
    seen[v] = nil
    return "[\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "]"
  end
  local keys = {}
  for k, x in pairs(v) do if type(x) ~= "function" then keys[#keys + 1] = k end end
  table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
  for i, k in ipairs(keys) do parts[i] = inner .. I.jsonEncode(tostring(k)) .. ": " .. pretty(v[k], inner, seen) end
  seen[v] = nil
  if #parts == 0 then return "{}" end
  return "{\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "}"
end
local function cfgPath(name)
  check(name ~= nil and name ~= "", "FileService: expected a config name")
  name = tostring(name)
  if not name:find("%.%w+$") then name = name .. ".json" end
  return name
end
local function fill(t, defaults)
  for k, v in pairs(defaults) do
    if t[k] == nil then t[k] = table.deepclone(v)
    elseif type(v) == "table" and type(t[k]) == "table" and not I.isVector3(v) then fill(t[k], v) end
  end
  return t
end
-- Return the path string or fail before an omitted argument creates a file named "nil".
local function pathOf(path)
  check(path ~= nil and path ~= "", "FileService: expected a file or folder path")
  return tostring(path)
end
local FileService
FileService = service("FileService", {
  ReadFile = function(path) return native.fileRead(pathOf(path)) end,
  WriteFile = function(path, text) native.fileWrite(pathOf(path), tostring(text), false) end,
  AppendFile = function(path, text) native.fileWrite(pathOf(path), tostring(text), true) end,
  Exists = function(path) return (native.fileExists(tostring(path))) end,
  IsFolder = function(path) local _, f = native.fileExists(tostring(path)); return f end,
  -- ListFiles(folder?, recursive?): {Name, Path, IsFolder, Size, Modified}
  ListFiles = function(folder, recursive)
    local out = {}
    for _, f in ipairs(native.fileList(folder and tostring(folder) or nil, recursive == true)) do
      out[#out + 1] = { Name = f.name, Path = f.path, IsFolder = f.folder, Size = f.size, Modified = f.modified }
    end
    return list(out)
  end,
  MakeFolder = function(path) native.fileMkdir(pathOf(path)) end,
  Delete = function(path)
    check(path ~= nil and path ~= "", "FileService.Delete: expected a file or folder path")
    return native.fileDelete(tostring(path))
  end,
  Move = function(from, to)
    check(from ~= nil and to ~= nil and from ~= "" and to ~= "", "FileService.Move: expected source and destination paths")
    native.fileMove(tostring(from), tostring(to))
  end,
  -- ReadJSON(path, default): the decoded value, or default when the file is missing or broken.
  ReadJSON = function(path, default)
    local s = native.fileRead(pathOf(path))
    if not s then return default end
    local ok, v = pcall(I.jsonDecode, s)
    if ok and v ~= nil then return v end
    native.log("WARN", "FileService.ReadJSON: " .. tostring(path) .. " is not valid JSON")
    return default
  end,
  WriteJSON = function(path, value) native.fileWrite(pathOf(path), pretty(value) .. "\n", false) end,
  -- LoadConfig(name, defaults): workspace/name.json, with every missing key taken from defaults.
  LoadConfig = function(name, defaults)
    local t = FileService.ReadJSON(cfgPath(name), nil)
    if type(t) ~= "table" then t = {} end
    if type(defaults) == "table" then fill(t, defaults) end
    return t
  end,
  SaveConfig = function(name, t) FileService.WriteJSON(cfgPath(name), t) end,
  GetFolder = function() return "scripts/workspace" end,
})
end

-- ---------------------------------------------------------------------------
-- Item editor: everything about an item, like the item editor plugins. Changing items needs creative mode, or a
-- singleplayer world. Names and lore take & colour codes: "&6&lFire Sword", "&#FF8800orange".
--   Services.ItemService.EditItem({ Name = "&cFire Sword", Lore = {"&7Burns everything"},
--     Enchantments = { Sharpness = 10, Fire_Aspect = 2 }, Unbreakable = true })
do
local function ench(list0)
  local out = {}
  for _, e in ipairs(list0 or {}) do out[#out + 1] = { Id = e.id, Level = e.level } end
  return list(out)
end
local function enchIn(t)
  if t == nil then return nil end
  local out = {}
  for k, v in pairs(t) do
    if type(k) == "number" and type(v) == "table" then
      out[#out + 1] = { id = tostring(v.Id or v.id or v[1]), level = tonumber(v.Level or v.level or v[2]) or 1 }
    elseif type(k) == "number" then
      out[#out + 1] = { id = tostring(v), level = 1 }
    else
      out[#out + 1] = { id = tostring(k):lower(), level = tonumber(v) or 1 }
    end
  end
  return out
end
local function itemData(d)
  if not d then return nil end
  return {
    Id = d.id, Count = d.count, MaxStack = d.maxStack, Name = d.name, DisplayName = d.displayName,
    Lore = list(d.lore or {}), Enchantments = ench(d.enchantments), StoredEnchantments = ench(d.storedEnchantments),
    Damage = d.damage, MaxDamage = d.maxDamage, Unbreakable = d.unbreakable, Glint = d.glint, Rarity = d.rarity,
    Components = d.components or {}, Give = d.give,
  }
end
local KEYS = { Id = "id", Count = "count", Name = "name", Lore = "lore", Damage = "damage", Unbreakable = "unbreakable",
  Glint = "glint", Components = "components", Give = "give" }
I.extend(ItemService, {
  -- GetItemData(slot?): {Id, Count, Name, Lore, Enchantments = {{Id, Level}}, Damage, MaxDamage, Unbreakable, Glint,
  -- Components = {["minecraft:x"] = "value"}, Give = "/give syntax"}. slot: 1-41, default the held item.
  GetItemData = function(slot)
    if not native.inGame() then return nil end
    return itemData(native.itemEditGet(slot or native.selectedSlot()))
  end,
  -- EditItem(changes) or EditItem(slot, changes): changes Name, Lore, Enchantments ({Sharpness = 5} or
  -- {{Id = "sharpness", Level = 5}}), StoredEnchantments (books), Count, Damage, Unbreakable, Glint (true / false /
  -- "default"), Id (another item, keeping the data), Components ({["minecraft:max_stack_size"] = "64"}).
  -- Returns "creative" or "singleplayer" (where it was applied).
  EditItem = function(slot, changes)
    if type(slot) == "table" then slot, changes = nil, slot end
    check(type(changes) == "table", "EditItem: give a table of changes")
    local c = {}
    for k, v in pairs(changes) do
      local key = KEYS[k] or KEYS[(tostring(k):gsub("^%l", string.upper))]
      if key then c[key] = v end
    end
    if changes.Glint == "default" then c.glint = "default" end
    c.enchantments = enchIn(changes.Enchantments or changes.enchantments)
    c.storedEnchantments = enchIn(changes.StoredEnchantments or changes.storedEnchantments)
    if type(changes.Lore) == "string" then c.lore = { changes.Lore } end
    return native.itemEditSet(slot or native.selectedSlot(), I.jsonEncode(c))
  end,
  -- GiveItem('diamond_sword[enchantments={sharpness:5}] 1', slot?): an item from /give syntax (needs creative or singleplayer).
  GiveItem = function(give, slot) return native.itemEditGive(tostring(give), slot) end,
  -- GetEnchantmentList(): every enchantment id ("minecraft:sharpness", ...).
  GetEnchantmentList = function()
    if not native.inGame() then return list({}) end
    return list(native.itemEditEnchantments())
  end,
  -- CanEditItems(): true, "creative" / "singleplayer", or false and why.
  CanEditItems = function() return native.itemEditCanEdit() end,
})
end

-- The small Luancher logo in the top left corner of the game (saved: it stays off after a restart).
I.extend(Services.RenderService, {
  SetLogo = function(on) native.logoSet(on ~= false) end,
  IsLogoShown = function() return native.logoGet() end,
  -- SetThemeColor(Color3 or "#RRGGBB"): the Luancher theme colour in game (menus, logo, notifications, new Lua UI).
  -- The launcher calls it by itself when you pick another theme. Saved: it stays after a restart.
  SetThemeColor = function(c)
    if type(c) == "string" then c = Color3.fromHex(c) end
    native.themeSet(I.color3int(c))
  end,
  -- GetThemeColor(): the theme colour as a Color3 (use it to give your own UI the launcher's colour).
  GetThemeColor = function() return Color3.fromInt(native.themeGet()) end,
})

-- VersionService: which Minecraft version and client brand servers see. Clear restores the real values.
service("VersionService", {
  -- SetVersion("1.21.1", protocol?, pingOnly?): servers see this version. The protocol number is looked up from the
  -- name (GetVersionList); give it for other versions. pingOnly = true changes only the server list ping, joining
  -- uses the real version. SetVersion(nil) puts back the real version.
  -- A server without ViaVersion refuses a version it does not run; a server with ViaVersion sends that version's
  -- packets, which this game cannot read for other versions, so joining with a fake version mostly fails.
  SetVersion = function(name, protocol, pingOnly)
    if name ~= nil then name = tostring(name) end
    native.versionSet(name, protocol, pingOnly == true)
  end,
  -- GetVersion(): {Name, Protocol, RealName, RealProtocol, Spoofed, PingOnly, Brand}
  GetVersion = function()
    local v = native.versionGet()
    return { Name = v.name, Protocol = v.protocol, RealName = v.realName, RealProtocol = v.realProtocol,
      Spoofed = v.spoofed, PingOnly = v.pingOnly, Brand = v.brand }
  end,
  -- GetRealVersion(): the running game version name and its protocol number.
  GetRealVersion = function() local v = native.versionGet() return v.realName, v.realProtocol end,
  -- SetBrand("vanilla"): the client brand servers see (normally "fabric"). SetBrand(nil) puts back the real one.
  SetBrand = function(brand) native.versionBrand(brand ~= nil and tostring(brand) or nil) end,
  -- GetBrand(): the brand servers see now.
  GetBrand = function() return native.versionGet().brand end,
  -- GetProtocol("1.20.1"): the protocol number of a version (763), or nil.
  GetProtocol = function(name) return native.versionProtocol(tostring(name)) end,
  -- GetVersionList(): {["1.8.9"] = 47, ...} every version with a known protocol number.
  GetVersionList = function() return native.versionList() end,
  -- Reset(): the real version and brand again.
  -- ResetVersion(): the real version again (the brand stays). Reset(): the real version and the real brand.
  ResetVersion = function() native.versionSet(nil) end,
  Reset = function() native.versionSet(nil) native.versionBrand(nil) end,
})

service("StorageService", {
  Set = function(key, value) native.storageSet(tostring(key), value ~= nil and serialize(value) or nil) end,
  Get = function(key, default)
    local s = native.storageGet(tostring(key))
    if s == nil then return default end
    local v = deserialize(s)
    if v == nil then return default end
    return v
  end,
  Delete = function(key) native.storageSet(tostring(key), nil) end,
  Keys = function() return native.storageKeys() end,
})


-- ---------------------------------------------------------------------------
-- HttpService: cookie-free GET, POST, PUT, PATCH, DELETE and HEAD over HTTP(S).
-- The request body and response are each limited to 8 MiB. Invalid arguments and quotas raise Lua errors.
-- Clear cancels outstanding requests. A server may already have received the request.
local JSON_ESC = { ['"'] = '\\"', ['\\'] = '\\\\', ['\n'] = '\\n', ['\r'] = '\\r', ['\t'] = '\\t', ['\b'] = '\\b', ['\f'] = '\\f' }
local function jsonEncode(v, seen)
  local t = type(v)
  if v == nil then return "null" end
  if t == "boolean" then return tostring(v) end
  if t == "number" then
    if v ~= v or v == math.huge or v == -math.huge then return "null" end
    -- Keep short decimals, but preserve coordinates and large integers across a JSON round trip.
    if v == floor(v) and math.abs(v) < 1e15 then return string.format("%.0f", v) end
    local text = string.format("%.14g", v)
    return tonumber(text) == v and text or string.format("%.17g", v)
  end
  if t == "string" then
    return '"' .. v:gsub('[%c"\\]', function(c) return JSON_ESC[c] or string.format("\\u%04x", c:byte()) end) .. '"'
  end
  if t == "table" then
    seen = seen or {}
    if seen[v] then rawerror("JSONEncode: the table contains itself", 3) end
    seen[v] = true
    local out = {}
    local n = #v
    local isArray = n > 0 or next(v) == nil
    if isArray then
      for k in pairs(v) do
        if type(k) ~= "number" or k < 1 or k > n or k ~= floor(k) then isArray = false break end
      end
    end
    if isArray then
      for i = 1, n do out[i] = jsonEncode(v[i], seen) end
      seen[v] = nil
      return "[" .. table.concat(out, ",") .. "]"
    end
    for k, val in pairs(v) do
      if type(val) ~= "function" then out[#out + 1] = jsonEncode(tostring(k)) .. ":" .. jsonEncode(val, seen) end
    end
    seen[v] = nil
    return "{" .. table.concat(out, ",") .. "}"
  end
  rawerror("JSONEncode: cannot encode a " .. t, 3)
end

local JSON_UNESC = { b = "\b", f = "\f", n = "\n", r = "\r", t = "\t", ['"'] = '"', ["\\"] = "\\", ["/"] = "/" }
local function utf8char(cp)
  if cp < 0x80 then return string.char(cp) end
  if cp < 0x800 then return string.char(0xC0 + floor(cp / 64), 0x80 + cp % 64) end
  if cp < 0x10000 then return string.char(0xE0 + floor(cp / 4096), 0x80 + floor(cp / 64) % 64, 0x80 + cp % 64) end
  return string.char(0xF0 + floor(cp / 262144), 0x80 + floor(cp / 4096) % 64, 0x80 + floor(cp / 64) % 64, 0x80 + cp % 64)
end
local function jsonDecode(s)
  local pos = 1
  local function err(msg) rawerror("JSONDecode: " .. msg .. " at character " .. pos, 4) end
  local function ws() pos = s:find("[^ \t\r\n]", pos) or #s + 1 end
  local value
  local function str()
    pos = pos + 1
    local out = {}
    while true do
      local c = s:sub(pos, pos)
      if c == "" then err("unfinished string") end
      if c == '"' then pos = pos + 1 break end
      if c == "\\" then
        local e = s:sub(pos + 1, pos + 1)
        if JSON_UNESC[e] then
          out[#out + 1] = JSON_UNESC[e]
          pos = pos + 2
        elseif e == "u" then
          local cp = tonumber(s:sub(pos + 2, pos + 5), 16) or err("bad \\u escape")
          pos = pos + 6
          if cp >= 0xD800 and cp <= 0xDBFF and s:sub(pos, pos + 1) == "\\u" then
            local lo = tonumber(s:sub(pos + 2, pos + 5), 16)
            if lo then cp = 0x10000 + (cp - 0xD800) * 0x400 + (lo - 0xDC00); pos = pos + 6 end
          end
          out[#out + 1] = utf8char(cp)
        else
          err("bad escape")
        end
      else
        local nxt = s:find('["\\]', pos) or #s + 1
        out[#out + 1] = s:sub(pos, nxt - 1)
        pos = nxt
      end
    end
    return table.concat(out)
  end
  function value()
    ws()
    local c = s:sub(pos, pos)
    if c == "{" then
      pos = pos + 1
      local obj = {}
      ws()
      if s:sub(pos, pos) == "}" then pos = pos + 1 return obj end
      while true do
        ws()
        if s:sub(pos, pos) ~= '"' then err("expected a key") end
        local k = str()
        ws()
        if s:sub(pos, pos) ~= ":" then err("expected ':'") end
        pos = pos + 1
        obj[k] = value()
        ws()
        local d = s:sub(pos, pos)
        pos = pos + 1
        if d == "}" then return obj end
        if d ~= "," then err("expected ',' or '}'") end
      end
    elseif c == "[" then
      pos = pos + 1
      local arr = {}
      ws()
      if s:sub(pos, pos) == "]" then pos = pos + 1 return arr end
      while true do
        arr[#arr + 1] = value()
        ws()
        local d = s:sub(pos, pos)
        pos = pos + 1
        if d == "]" then return arr end
        if d ~= "," then err("expected ',' or ']'") end
      end
    elseif c == '"' then
      return str()
    elseif s:sub(pos, pos + 3) == "true" then
      pos = pos + 4 return true
    elseif s:sub(pos, pos + 4) == "false" then
      pos = pos + 5 return false
    elseif s:sub(pos, pos + 3) == "null" then
      pos = pos + 4 return nil
    end
    local num = s:match("^-?%d+%.?%d*[eE]?[-+]?%d*", pos)
    if not num or num == "" then err("unexpected '" .. c .. "'") end
    pos = pos + #num
    return tonumber(num)
  end
  local v = value()
  ws()
  if pos <= #s then err("extra text after the value") end
  return v
end
I.jsonEncode, I.jsonDecode = jsonEncode, jsonDecode

-- Copy a header table without cookie fields and optionally set the content type once, regardless of case.
function I.httpHeaders(headers, contentType)
  check(headers == nil or type(headers) == "table", "HttpService: expected a headers table")
  local clean = {}
  for key, value in pairs(headers or {}) do
    check(type(key) == "string" and not key:find("[%s%c:]"), "HttpService: invalid header name")
    local name = key:lower()
    if name ~= "cookie" and name ~= "cookie2" and name ~= "set-cookie" and name ~= "set-cookie2"
      and not (contentType and name == "content-type") then
      clean[key] = value
    end
  end
  if contentType then clean["Content-Type"] = I.isEnumItem(contentType) and contentType.Value or tostring(contentType) end
  return clean
end

do
  local codes
  -- response:ReadBytes(first?, count?): a raw Lua byte string from a binary response, one-based, up to 64 KiB.
  local function readBytes(r, first, count)
    first = first or 1
    check(type(first) == "number" and first == floor(first) and first >= 1 and first <= r.ByteLength + 1,
      "ReadBytes: first must be a one-based byte index")
    count = count or math.min(65536, r.ByteLength - first + 1)
    check(type(count) == "number" and count == floor(count) and count >= 0 and count <= 65536,
      "ReadBytes: count must be 0..65536")
    count = math.min(count, r.ByteLength - first + 1)
    if count == 0 then return "" end
    if not codes then
      codes = { [61] = 0 }
      local alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
      for i = 1, 64 do codes[alphabet:byte(i)] = i - 1 end
    end
    local offset, skip = floor((first - 1) / 3) * 4 + 1, (first - 1) % 3
    local out = {}
    for i = offset, offset + floor((skip + count - 1) / 3) * 4, 4 do
      local a, b, c, d = r.Body:byte(i, i + 3)
      local n = ((codes[a] * 64 + codes[b]) * 64 + codes[c]) * 64 + codes[d]
      out[#out + 1] = string.char(floor(n / 65536), floor(n / 256) % 256, n % 256)
    end
    return table.concat(out):sub(skip + 1, skip + count)
  end

  -- Begin a request and return its cancelable handle. Polling is shared by all waiters.
  function I.beginHttp(url, method, body, headers, binary, contentType)
    check(type(url) == "string", "Http: expected a URL string")
    check(binary == nil or type(binary) == "boolean", "Http: Binary must be true or false")
    if type(body) == "table" then body = jsonEncode(body) end
    if body ~= nil then body = tostring(body) end
    headers = I.httpHeaders(headers, contentType)
    local id = native.httpStart(url, method, body, next(headers) and jsonEncode(headers) or nil, binary == true)
    local handle = { Status = "Pending" }
    local response
    -- Cancel(): discard an outstanding request and return true once, or false if already finished.
    function handle:Cancel()
      if response or not native.httpCancel(id) then return false end
      response = { Success = false, StatusCode = 0, StatusMessage = "Cancelled", Cancelled = true,
        Body = "", Headers = {}, ByteLength = 0 }
      self.Status = "Cancelled"
      return true
    end
    -- Poll(): return the response when ready, or nil while pending. Safe to call again.
    function handle:Poll()
      if response then return response end
      local ok, status, data, heads, length = native.httpPoll(id)
      if ok == nil then return nil end
      if not ok then
        response = { Success = false, StatusCode = 0, StatusMessage = tostring(status), Body = "", Headers = {}, ByteLength = 0 }
      else
        response = { Success = status >= 200 and status < 300, StatusCode = status, StatusMessage = "HTTP " .. status,
          Body = data, Headers = I.httpHeaders(heads), ByteLength = length, Encoding = binary and "base64" or "utf-8" }
        if binary then response.ReadBytes = readBytes end
      end
      self.Status = response.Success and "Completed" or "Failed"
      return response
    end
    -- Poll once. A native failure becomes a failed response instead of an error.
    local function step()
      local ok, err = pcall(handle.Poll, handle)
      if not ok then
        pcall(native.httpCancel, id)
        response = { Success = false, StatusCode = 0, StatusMessage = tostring(err), Body = "", Headers = {}, ByteLength = 0 }
        handle.Status = "Failed"
      end
      return response
    end
    -- Await(): yield until completion or cancellation and return the response.
    function handle:Await()
      while not step() do waitTicks(1) end
      return response
    end
    -- Drain the native entry even when a waiting coroutine gets abandoned or cannot yield.
    spawn(function()
      while not step() do waitTicks(1) end
    end)
    return handle
  end

  -- Validate request options and return a pending handle.
  function I.httpOptions(opts)
    check(type(opts) == "table" and (opts.Url or opts.url), "Http: expected {Url = \"https://...\"}")
    local binary = opts.Binary
    if binary == nil then binary = opts.binary end
    local body = opts.Body
    if body == nil then body = opts.body end
    return I.beginHttp(opts.Url or opts.url, opts.Method or opts.method, body, opts.Headers or opts.headers, binary)
  end
end

-- Submit a text request and wait for its response.
local function httpRequest(url, method, body, headers, contentType)
  return I.beginHttp(url, method, body, headers, nil, contentType):Await()
end
local function httpFail(r) return r.StatusCode > 0 and ("HTTP " .. r.StatusCode) or r.StatusMessage end

-- Return a response table for Get and Post even when the native request fails to start.
function I.httpResponse(...)
  local ok, response = pcall(httpRequest, ...)
  if ok then return response end
  return { Success = false, StatusCode = 0, StatusMessage = tostring(response), Body = "", Headers = {}, ByteLength = 0 }
end

-- HTTP(S) requests with no cookies. Request and response headers omit Cookie and Set-Cookie fields.
service("HttpService", {
  -- HttpGet(url) -> body text. Errors when the request fails or the status is not 2xx. Waits for the answer.
  HttpGet = function(url)
    local r = httpRequest(url)
    if not r.Success then rawerror("HttpGet failed: " .. httpFail(r), 2) end
    return r.Body
  end,
  GetAsync = function(url)
    local r = httpRequest(url)
    if not r.Success then rawerror("GetAsync failed: " .. httpFail(r), 2) end
    return r.Body
  end,
  -- Get(url) -> {Success, StatusCode, StatusMessage, Body, Headers, ByteLength}. Never errors.
  Get = function(url) return I.httpResponse(url) end,
  -- Request({Url, Method?, Body?, Headers?, Binary?}): return immediately with Status, Cancel(), Poll() and Await().
  -- Cancel affects only this request. Invalid input raises a Lua error. Clear cancels all requests owned by the script.
  -- Up to 16 pending per script. Each request has a 20 s total timeout, 64 KiB of request headers and 8 MiB per body.
  -- Local URLs work when specified directly. Cross-origin redirects only forward bodyless GET or HEAD without custom headers.
  -- Redirects to another local origin and HTTPS downgrades fail. HTTP tasks belong to the script across server changes.
  Request = function(opts) return I.httpOptions(opts) end,
  -- RequestAsync({Url, Method?, Body?, Headers?, Binary?}): wait for a response. Tables are sent as JSON.
  -- GET (default), POST, PUT, PATCH, DELETE and HEAD. Binary = true returns a lossless base64 Body and ByteLength.
  -- response:ReadBytes(first?, count?) returns a raw Lua string, one-based, up to 65536 bytes per call.
  RequestAsync = function(opts) return I.httpOptions(opts):Await() end,
  -- PostAsync(url, data, contentType?, headers?) -> the answer body. data: text, or a table (sent as JSON).
  -- Errors when the request fails or the status is not 2xx.
  PostAsync = function(url, data, contentType, headers)
    local r = httpRequest(url, "POST", data, headers, contentType)
    if not r.Success then rawerror("PostAsync failed: " .. httpFail(r) .. (r.Body ~= "" and (": " .. r.Body:sub(1, 200)) or ""), 2) end
    return r.Body
  end,
  -- Post(url, data, headers?) -> {Success, StatusCode, StatusMessage, Body, Headers, ByteLength}. Never errors.
  Post = function(url, data, headers) return I.httpResponse(url, "POST", data, headers) end,
  -- PostJson(url, table) -> the answer decoded from JSON (or nil when it is empty).
  PostJson = function(url, t)
    local r = httpRequest(url, "POST", jsonEncode(t), { ["Content-Type"] = "application/json" })
    if not r.Success then rawerror("PostJson failed: " .. httpFail(r) .. (r.Body ~= "" and (": " .. r.Body:sub(1, 200)) or ""), 2) end
    if r.Body == "" then return nil end
    local ok, v = pcall(jsonDecode, r.Body)
    if ok then return v end
    return r.Body
  end,
  -- SendWebhook(url, message): sends a Discord webhook. message = text, or a table like
  -- {content = "hi", username = "Bot", embeds = {{title = "T", description = "D", color = 0x3DDC84}}}.
  -- Returns true, or false and the error. Discord allows about 5 messages per 2 seconds per webhook.
  SendWebhook = function(url, message)
    if type(message) ~= "table" then message = { content = tostring(message) } end
    local r = httpRequest(url, "POST", jsonEncode(message), { ["Content-Type"] = "application/json" })
    if r.Success then return true end
    return false, httpFail(r) .. (r.Body ~= "" and (": " .. r.Body:sub(1, 200)) or "")
  end,
  -- HttpGetJson(url) -> decoded table
  HttpGetJson = function(url)
    local r = httpRequest(url)
    if not r.Success then rawerror("HttpGetJson failed: " .. httpFail(r), 2) end
    return jsonDecode(r.Body)
  end,
  -- HttpGetAsync(url, callback(ok, bodyOrError)) runs in the background and returns at once.
  HttpGetAsync = function(url, callback)
    check(callback == nil or type(callback) == "function", "HttpGetAsync: expected a callback function")
    spawn(function()
      local r = I.httpResponse(url)
      if callback then callback(r.Success, r.Success and r.Body or httpFail(r)) end
    end)
  end,
  JSONEncode = function(v) return jsonEncode(v) end,
  JSONDecode = function(s)
    check(type(s) == "string", "JSONDecode: expected a string")
    return jsonDecode(s)
  end,
  UrlEncode = function(s)
    return (tostring(s):gsub("[^%w%-_%.~]", function(c) return string.format("%%%02X", c:byte()) end))
  end,
  GenerateGUID = function(braces)
    local g = string.format("%08x-%04x-4%03x-%04x-%06x%06x", math.random(0, 0x7fffffff), math.random(0, 0xffff),
      math.random(0, 0xfff), 0x8000 + math.random(0, 0x3fff), math.random(0, 0xffffff), math.random(0, 0xffffff))
    return braces == false and g:upper() or "{" .. g:upper() .. "}"
  end,
})

-- ---------------------------------------------------------------------------
-- EffectService: the potion effects the player has now.
local function effectObj(e)
  return {
    Id = e.id, Name = e.name, Level = e.level, Amplifier = e.level - 1,
    Duration = e.seconds, Ticks = e.ticks, Infinite = e.infinite, Ambient = e.ambient, Visible = e.visible,
    Category = e.category, Beneficial = e.beneficial, Color = Color3.fromInt(e.color),
  }
end
local function effectKey(effect)
  local id = idOf(effect, "effect")
  if not id:find(":") then id = "minecraft:" .. id:lower() end
  return id
end
local function currentEffects()
  local out = list({})
  if not native.inGame() then return out end
  for _, e in ipairs(native.effectList()) do out[#out + 1] = effectObj(e) end
  return out
end
local OnEffectAdded, OnEffectRemoved, OnEffectChanged = Signal.new(), Signal.new(), Signal.new()
I.poll({ OnEffectAdded, OnEffectRemoved, OnEffectChanged }, 1, function()
  local last = {}
  return function()
    local now = {}
    for _, e in ipairs(currentEffects()) do now[e.Id] = e end
    for id, e in pairs(now) do
      local o = last[id]
      if not o then OnEffectAdded:Fire(e)
      elseif o.Level ~= e.Level or e.Ticks > o.Ticks + 1 then OnEffectChanged:Fire(e, o) end
    end
    for id, o in pairs(last) do if not now[id] then OnEffectRemoved:Fire(o) end end
    last = now
  end
end, true)
service("EffectService", {
  -- GetEffects() -> list of {Id, Name, Level, Amplifier, Duration (seconds, -1 = infinite), Ticks, Infinite,
  --   Ambient, Visible, Category ("beneficial" / "harmful" / "neutral"), Beneficial, Color}
  GetEffects = function() return currentEffects() end,
  GetEffect = function(effect)
    local id = effectKey(effect)
    for _, e in ipairs(currentEffects()) do if e.Id == id then return e end end
    return nil
  end,
  HasEffect = function(effect) return Services.EffectService.GetEffect(effect) ~= nil end,
  GetLevel = function(effect) local e = Services.EffectService.GetEffect(effect) return e and e.Level or 0 end,
  GetDuration = function(effect) local e = Services.EffectService.GetEffect(effect) return e and e.Duration or 0 end,
  -- Client-side only: only you see it, the server does not know about it.
  AddClientEffect = function(effect, seconds, level) native.playerEffectClient(effectKey(effect), seconds or 30, level or 1) end,
  RemoveClientEffect = function(effect) native.playerEffectClient(effectKey(effect), 0, 1) end,
  OnEffectAdded = OnEffectAdded,
  OnEffectRemoved = OnEffectRemoved,
  OnEffectChanged = OnEffectChanged,
})

-- ---------------------------------------------------------------------------
-- BillboardService: ESP labels / boxes / health bars / tracers on entities, blocks and points.
local BillboardMT = {}
local BillboardMethods = {}
local BB_PROPS = { Text = "string", Color = "color", Background = "color", BackgroundTransparency = "number", Offset = "number",
  MaxDistance = "number", TextScale = "number", Box = "boolean", Health = "boolean", Distance = "boolean",
  Tracer = "boolean", Name = "boolean", Visible = "boolean" }
local function bbTarget(id, target, a, b)
  if type(target) == "number" and a == nil then native.bbSet(id, "Entity", target) return end
  if type(target) == "number" then native.bbSet(id, "Block", target, a, b) return end
  if type(target) == "table" then
    if I.isVector3(target) then native.bbSet(id, "Point", target.X, target.Y, target.Z) return end
    if type(target.Id) == "number" then native.bbSet(id, "Entity", target.Id) return end
    if target.X and target.Y and target.Z then native.bbSet(id, "Block", target.X, target.Y, target.Z) return end
  end
  rawerror("Billboard: the target must be an entity, a block, a Vector3, an entity id or x, y, z", 4)
end
local function applyBB(self, k, v)
  local kind = BB_PROPS[k]
  if not kind then rawerror("Billboard has no property '" .. tostring(k) .. "'", 3) end
  local id = rawget(self, "_id")
  if kind == "color" then native.bbSet(id, k, color3int(v, 0xFFFFFF))
  elseif kind == "string" then native.bbSet(id, k, tostring(v))
  else native.bbSet(id, k, v) end
  rawget(self, "_props")[k] = v
end
BillboardMT.__newindex = applyBB
BillboardMT.__index = function(self, k)
  if BillboardMethods[k] then return bound(self, BillboardMethods[k]) end
  return rawget(self, "_props")[k]
end
function BillboardMethods:SetTarget(target, a, b) bbTarget(rawget(self, "_id"), target, a, b) end
function BillboardMethods:Remove() native.bbRemove(rawget(self, "_id")) end
BillboardMethods.Destroy = BillboardMethods.Remove

local function newBillboard(opts, target, a, b)
  local id = native.bbNew()
  local self = setmetatable({ _id = id, _props = {} }, BillboardMT)
  local ok, err = pcall(function()
    bbTarget(id, target, a, b)
    for k, v in pairs(type(opts) == "table" and opts or {}) do applyBB(self, k, v) end
  end)
  if not ok then native.bbRemove(id); rawerror(err, 2) end
  return self
end
service("BillboardService", {
  -- Add(target, {Text, Color, Box, Health, Distance, Tracer, Name, ...}) -> billboard.
  -- target: an entity, a block, a Vector3 point, or an entity id.
  Add = function(target, opts) return newBillboard(opts, target) end,
  AddEntity = function(entity, opts) return newBillboard(opts, entity) end,
  -- AddBlock(x, y, z, opts) or AddBlock(block or Vector3, opts): label above the block; Box = outline of the block.
  AddBlock = function(x, y, z, opts)
    if type(x) == "table" then
      return newBillboard(y, xyz(x, nil, nil, "AddBlock"))
    end
    return newBillboard(opts, xyz(x, y, z, "AddBlock"))
  end,
  AddPoint = function(pos, opts) return newBillboard(opts, pos) end,
  Clear = function() native.bbClear() end,
  Count = function() return native.bbCount() end,
})

-- PlayerService: health stats in one call, plus a few shortcuts.
Services.PlayerService.GetHealthStats = function()
  if not native.inGame() then return nil end
  local i = native.playerInfo()
  return { Health = i.health, MaxHealth = i.maxHealth, Absorption = i.absorption, Hunger = i.food,
    Saturation = i.saturation, Armor = i.armor, XPLevel = i.xpLevel, XPProgress = i.xpProgress }
end
Services.PlayerService.GetAbsorption = function() return I.worldField(native.playerInfo, "absorption") end
Services.PlayerService.GetFood = function() return I.worldField(native.playerInfo, "food") end
Services.PlayerService.IsHungry = function(below, extra)
  if not native.inGame() then return nil end
  if below == Services.PlayerService then below = extra end
  return native.playerInfo().food < (tonumber(below) or 20)
end
-- GetEffects() returns the same effect list as EffectService.GetEffects(), empty outside a world.
Services.PlayerService.GetEffects = function() return currentEffects() end

-- (in a function: the main chunk is out of local variable slots)
;(function()
-- ---------------------------------------------------------------------------
-- Luancher: the Luancher menu and console, logs in the chat, and MLua (run code from a string).
do
local OnMenuOpen, OnConsoleOpen = Signal.new(), Signal.new()
local OnConsoleLog = Signal.new()
-- Set the log origin before the first resume. Nested tasks and protected calls inherit it.
OnConsoleLog.quiet = true
connect("luancheropen", function(what)
  if what == "console" then OnConsoleOpen:Fire() else OnMenuOpen:Fire() end
end)
connect("consolelog", function(text, level, source) OnConsoleLog:Fire(text, level, source) end)

local MLua = {
  -- MLua.Version: the engine version (for example "1.0.2"). It goes up with every Luancher engine update.
  Version = native.mluaVersion(),
}
-- MLua.Run(code, ...): runs Lua code from a string and returns what it returns (like loadstring(code)(...)).
-- A syntax error or an error in the code stops your script with that error; wrap it in pcall to catch it.
function MLua.Run(code, ...)
  if code == MLua then return MLua.Run(...) end
  check(type(code) == "string", "MLua.Run: give the code as a string")
  local f, err = loadstring(code, "=MLua.Run")
  if not f then rawerror("MLua.Run: " .. tostring(err), 2) end
  return f(...)
end
-- MLua.Load(code): compiles the code to a function without running it (nil, error on a syntax error).
function MLua.Load(code, extra)
  if code == MLua then code = extra end
  check(type(code) == "string", "MLua.Load: give the code as a string")
  return loadstring(code, "=MLua.Load")
end

local Luancher = service("Luancher", {
  -- DisableMenuOpening(): the Luancher keys (F9 console, scripts panel) and the game's keys open no menus,
  -- for example while your UI has a text box. Your own code can still open menus. Turns on again when the script ends.
  DisableMenuOpening = function() return native.menuOpening(false) end,
  EnableMenuOpening = function() return native.menuOpening(true) end,
  -- IsMenuOpeningEnabled(): false while any script turned menu opening off.
  IsMenuOpeningEnabled = function() return native.menuOpening() end,
  -- ShowLogsInChat(on?): every console line (print, warn, errors) is also shown in the chat. No argument = on.
  ShowLogsInChat = function(on) if on == nil then on = true end return native.chatLogs(on and true or false) end,
  IsShowingLogsInChat = function() return native.chatLogs() end,
  -- GetVersion(): the MLua engine version, same as Luancher.MLua.Version.
  GetVersion = function() return native.mluaVersion() end,
})
Luancher.MLua = MLua
-- OnMenuOpen(): the Luancher scripts panel opened.
Luancher.OnMenuOpen = OnMenuOpen
-- OnConsoleOpen(): the F9 console opened.
Luancher.OnConsoleOpen = OnConsoleOpen
-- OnConsoleLog(message, type, source) receives a console line, its type ("print", "warn" or "error") and script name.
-- Output and errors from the handler stay visible without triggering more log events, even after a wait.
Luancher.OnConsoleLog = OnConsoleLog
end

-- ChatService.IsChatting(): the chat (T or /) is open.
Services.ChatService.IsChatting = function() return native.isChatting() end
-- GetChatText(): the text typed in the open chat box, or nil when the chat is closed.
Services.ChatService.GetChatText = function() return native.chatText() end

-- GameService.Title: the game window's title. Title.Get() -> "Minecraft* 26.3 - Multiplayer (3rd-party Server)".
-- Title.Set("MLua minecraft") changes it until Title.Reset() (or the game restarts).
do
local Title = {}
-- Title.Get(): the window title now, e.g. "Minecraft* 26.3 - Multiplayer (3rd-party Server)".
function Title.Get() return native.windowTitle() end
-- Title.Set(text): a new window title (until Title.Reset() or a restart).
function Title.Set(text, extra)
  if text == Title then text = extra end
  check(text ~= nil, "Title.Set: give the new title, e.g. Title.Set('MLua minecraft')")
  native.setWindowTitle(tostring(text))
end
-- Title.Reset(): Minecraft's own title again.
function Title.Reset() native.setWindowTitle(nil) end
Services.GameService.Title = Title

-- GameService.Window: the game window. Sizes and positions are in screen points (as the system shows them).
local Window = {}
local function un(a, b) if a == Window then return b end return a end
-- GetSize() -> {Width, Height} (also X, Y); GetPixelSize() -> the drawing size in pixels.
function Window.GetSize() local w = native.windowInfo(); return { X = w.width, Y = w.height, Width = w.width, Height = w.height } end
function Window.GetPixelSize() local w = native.windowInfo(); return { X = w.pixelWidth, Y = w.pixelHeight, Width = w.pixelWidth, Height = w.pixelHeight } end
-- SetSize(width, height) or SetSize({X = w, Y = h}): at least 320 x 240.
function Window.SetSize(width, height, extra)
  if width == Window then width, height = height, extra end
  local w, h = width, height
  if type(w) == "table" then w, h = w.X or w.Width, w.Y or w.Height end
  check(type(w) == "number" and type(h) == "number", "Window.SetSize: give width and height")
  return native.windowSet("size", w, h)
end
-- GetPosition() -> {X, Y} (the top left corner). SetPosition(x, y) or SetPosition({X = x, Y = y}).
function Window.GetPosition() local w = native.windowInfo(); return { X = w.x, Y = w.y } end
-- SetPosition(x, y) or SetPosition({X = x, Y = y}): moves the window.
function Window.SetPosition(x, y, extra)
  if x == Window then x, y = y, extra end
  if type(x) == "table" then x, y = x.X, x.Y end
  check(type(x) == "number" and type(y) == "number", "Window.SetPosition: give x and y")
  return native.windowSet("position", x, y)
end
-- Maximize(), Minimize(), Restore(): like the window buttons.
function Window.Maximize() return native.windowSet("maximize") end
function Window.Minimize() return native.windowSet("minimize") end
function Window.Restore() return native.windowSet("restore") end
-- Focus(): brings the window to the front.
function Window.Focus() return native.windowSet("focus") end
function Window.IsFocused() return native.windowInfo().focused end
-- IsFullscreen(): true in fullscreen (F11).
function Window.IsFullscreen() return native.windowInfo().fullscreen end
-- SetFullscreen(on?): no argument = on.
function Window.SetFullscreen(on, extra)
  on = un(on, extra)
  if on == nil then on = true end
  return native.windowSet("fullscreen", on and true or false)
end
-- GetInfo() -> {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}
function Window.GetInfo()
  local w = native.windowInfo()
  return { X = w.x, Y = w.y, Width = w.width, Height = w.height, PixelWidth = w.pixelWidth,
    PixelHeight = w.pixelHeight, Fullscreen = w.fullscreen, Focused = w.focused }
end
Services.GameService.Window = Window
end

-- Blocks.GetTarget(): the block under the crosshair (same as GetTargetBlock), or nil.
Services.Blocks.GetTarget = function() return Services.Blocks.GetTargetBlock() end
-- PlayerService.GetTarget(): what you look at: the entity under the crosshair, else the block, else nil.
Services.PlayerService.GetTarget = function()
  return Services.EntityService.GetTarget() or Services.Blocks.GetTargetBlock()
end
Services.PlayerService.GetTargetEntity = function() return Services.EntityService.GetTarget() end
Services.PlayerService.GetTargetBlock = function() return Services.Blocks.GetTargetBlock() end
-- Click(button?): a real mouse click: "Left" (default; attack or start mining), "Right" (use / place), "Middle" (pick block).
Services.PlayerService.Click = function(button, extra)
  if button == Services.PlayerService then button = extra end
  button = button or "Left"
  if type(button) == "table" then button = button.Name end
  button = tostring(button):gsub("^%l", string.upper)
  if button == "M1" or button == "Mouse1" then button = "Left"
  elseif button == "M2" or button == "Mouse2" then button = "Right"
  elseif button == "M3" or button == "Mouse3" then button = "Middle" end
  return native.playerClick(button)
end
-- IsMouseButtonDown(button?): see UserInputService.IsMouseButtonDown.
Services.PlayerService.IsMouseButtonDown = function(button, b2)
  if button == Services.PlayerService then button = b2 end
  return I.isMouseButtonDown(button)
end
Services.PlayerService.LeftClick = function() return native.playerClick("Left") end
Services.PlayerService.RightClick = function() return native.playerClick("Right") end
Services.PlayerService.MiddleClick = function() return native.playerClick("Middle") end
-- Attack(entity?) requests an attack. With an entity it returns no values. With no argument it returns
-- whether the client found a crosshair target. Neither form confirms damage.
Services.PlayerService.Attack = function(entity, extra)
  if entity == Services.PlayerService then entity = extra end
  if entity ~= nil then return Services.EntityService.Attack(entity) end
  return (I.actionCall("attack"))
end
-- Interact(entity?) returns the local consumed flag and, for an explicit entity, the result name too.
-- Without an argument it targets the entity or block under the crosshair. It does not wait for the server.
Services.PlayerService.Interact = function(entity, extra)
  if entity == Services.PlayerService then entity = extra end
  if entity ~= nil then return Services.EntityService.EntityInteract(entity) end
  return (I.actionCall("interact"))
end
-- UseItem(): uses the held item (eat, throw, shoot...), like a right click into the air.
Services.PlayerService.UseItem = function() return (native.useItem()) end
-- The player's events, the same signals as Services.EventService.On* (handlers get (thing, event)).
Services.PlayerService.OnClick = Services.EventService.OnClick
Services.PlayerService.OnInteract = Services.EventService.OnInteract
Services.PlayerService.OnInteractEntity = Services.EventService.OnInteractEntity
Services.PlayerService.OnAttack = Services.EventService.OnAttack
Services.PlayerService.OnBreak = Services.EventService.OnBreak
Services.PlayerService.OnPlace = Services.EventService.OnPlace
Services.PlayerService.OnUseItem = Services.EventService.OnUseItem
Services.PlayerService.OnJump = Services.EventService.OnJump
Services.PlayerService.OnDrop = Services.EventService.OnDrop
Services.PlayerService.OnSlotChange = Services.EventService.OnSlotChange
Services.PlayerService.OnSwapHands = Services.EventService.OnSwapHands
Services.PlayerService.OnDamage = Services.EventService.OnDamage
Services.PlayerService.OnDeath = Services.EventService.OnDeath
Services.PlayerService.OnRespawn = Services.EventService.OnRespawn
Services.PlayerService.OnSneak = Services.EventService.OnSneak
Services.PlayerService.OnSprint = Services.EventService.OnSprint
Services.PlayerService.OnVelocity = Services.EventService.OnVelocity
Services.PlayerService.OnTeleport = Services.EventService.OnTeleport

-- InventoryService.SlotClick(slot, clickType?): clicks a slot of the open menu (chest, furnace, your inventory...).
-- clickType: Enum.InventoryClickType.M1 (default), M2, ShiftM1, ShiftM2, Middle, Drop, DropAll, DoubleClick,
-- Key1-Key9 (swap with that hotbar slot), Offhand; or its name as a string ("ShiftM1"). slot -1 = outside the window.
Services.InventoryService.SlotClick = function(slot, clickType, extra)
  if slot == Services.InventoryService then slot, clickType = clickType, extra end
  check(type(slot) == "number", "SlotClick: give the slot number")
  local ct = clickType or Enum.InventoryClickType.M1
  if type(ct) == "string" then ct = Enum.InventoryClickType[ct] end
  check(I.isEnumItem(ct) and ct.EnumType == "InventoryClickType", "SlotClick: use Enum.InventoryClickType, e.g. Enum.InventoryClickType.ShiftM1")
  local mode, button = ct.Value:match("^(.-):(%d+)$")
  return native.containerClick(I.menuSlot(slot), tonumber(button), mode)
end

-- NBT: an item's data as text (SNBT, the format /give and /data use) or as a table.
do
local function snbtKey(k)
  k = tostring(k)
  if k:match("^[%w_%.%+%-]+$") then return k end
  return '"' .. k:gsub('\\', '\\\\'):gsub('"', '\\"') .. '"'
end
local function toSnbt(v)
  local t = type(v)
  if t == "string" then return '"' .. v:gsub('\\', '\\\\'):gsub('"', '\\"') .. '"' end
  if t == "number" then
    if v == math.floor(v) and v >= -2147483648 and v <= 2147483647 then return tostring(v) end
    return tostring(v) .. "d"
  end
  if t == "boolean" then return v and "true" or "false" end
  check(t == "table", "NBT: tables, strings, numbers and booleans only")
  local n = #v
  if n > 0 or next(v) == nil then
    local out = {}
    for i = 1, n do out[i] = toSnbt(v[i]) end
    if n == 0 then return "{}" end
    return "[" .. table.concat(out, ",") .. "]"
  end
  local out = {}
  for k, x in pairs(v) do out[#out + 1] = snbtKey(k) .. ":" .. toSnbt(x) end
  table.sort(out)
  return "{" .. table.concat(out, ",") .. "}"
end
local IS = Services.ItemService
local function slotOf(item, what)
  return I.playerSlot(item or native.selectedSlot(), what)
end
-- GetNbt(item?, asTable?): the item's NBT (item = slot number or item object; nothing = the held item).
-- GetNbt() -> '{count:1,id:"minecraft:diamond_sword",components:{...}}'; GetNbt(1, true) -> a table.
Services.ItemService.GetNbt = function(item, asTable, extra)
  if not native.inGame() then return nil end
  if item == IS then item, asTable = asTable, extra end
  if item == true then item, asTable = nil, true end
  return native.itemNbt(slotOf(item, "GetNbt"), asTable == true)
end
-- GetNbtTable(item?): the same as GetNbt(item, true).
Services.ItemService.GetNbtTable = function(item, extra)
  if not native.inGame() then return nil end
  if item == IS then item = extra end
  return native.itemNbt(slotOf(item, "GetNbtTable"), true)
end
-- SetNbt(item, nbt): replaces the item in that slot (text or table, like GetNbt gives). Creative mode only.
-- Returns true, or false and why. Example: change the name with components = {["minecraft:custom_name"] = "Hi"}.
Services.ItemService.SetNbt = function(item, nbt, extra)
  if item == IS then item, nbt = nbt, extra end
  if nbt == nil then nbt, item = item, nil end
  if type(nbt) == "table" then nbt = toSnbt(nbt) end
  check(type(nbt) == "string", "SetNbt: give the NBT as text or a table")
  return native.itemSetNbt(slotOf(item, "SetNbt"), nbt)
end
-- ToSnbt(table): a table as SNBT text. IsValidNbt(text): true when it is a valid item (id, count), else false, error.
Services.ItemService.ToSnbt = function(t, extra) if t == IS then t = extra end return toSnbt(t) end
Services.ItemService.IsValidNbt = function(text, extra)
  if text == IS then text = extra end
  if type(text) == "table" then text = toSnbt(text) end
  local ok, a, b = pcall(native.nbtCheck, tostring(text))
  if ok then return true, a, b end
  return false, tostring(a)
end
end

-- TextureService: items look different on your screen only (the server and other players see nothing).
--   SetTexture(Enum.Items.Stick, Enum.Items.Blaze_Rod)        sticks look like blaze rods (in the hand, menus, ground)
--   SetTexture({Name = "Magic"}, "magic.png")                 items named "...Magic..." show textures/magic.png in menus
--   SetTexture({Id = "minecraft:paper", Nbt = "custom_model_data"}, "https://example.com/icon.png")
-- item: an Enum.Items item, an id ("minecraft:stick" or "stick"), an item object, or a filter {Id, Name, Nbt}
-- (Name = part of the custom name, Nbt = text the item's NBT contains). The newest matching rule wins.
-- Pictures (PNG, any square size) are drawn in menus, the hotbar and other screens; in the hand and the world an
-- item rule (another item's look) is used. Files are in the instance's textures folder (TextureService.GetFolder()).
do
local Rule = {}
Rule.__index = Rule
Rule.__tostring = function(r) return "TextureRule(" .. r.Id .. ", " .. r.Source .. ")" end
-- rule:Remove(): the item looks normal again.
function Rule:Remove() return native.textureRemove(self.Id) end
Rule.Destroy = Rule.Remove

local function filterOf(item)
  if item == nil then return nil, nil, nil end
  if I.isEnumItem(item) then return item.Value end
  if type(item) == "string" then return item end
  check(type(item) == "table", "TextureService: give an item (Enum.Items.X, an id or {Id, Name, Nbt})")
  local id = item.Id or item.id
  if I.isEnumItem(id) then id = id.Value end
  local name = item.Name or item.name
  if getmetatable(item) ~= nil and item.Slot ~= nil then name = nil end   -- an item object: match by id
  return id, name, item.Nbt or item.nbt or item.NBT
end
local function isImage(src)
  return src:match("^https?://") ~= nil or src:lower():match("%.png$") ~= nil
end
local function add(item, kind, src)
  local id, name, nbt = filterOf(item)
  check(id ~= nil or name ~= nil or nbt ~= nil, "TextureService: say which items (an id, or {Name = ...} / {Nbt = ...})")
  local rid = native.textureRule(id, name, nbt, kind, src)
  return setmetatable({ Id = rid, Source = src, Kind = kind == "item" and "Item" or "Image" }, Rule)
end
service("TextureService", {
  -- SetTexture(item, look): look = another item (Enum.Items.X or an id) or a picture (file "x.png" or a URL).
  -- Returns a rule: rule:Remove().
  SetTexture = function(item, look)
    check(look ~= nil, "SetTexture: give the new look (Enum.Items.X, \"file.png\" or a URL)")
    if I.isEnumItem(look) then return add(item, "item", look.Value) end
    if type(look) == "table" and look.Id then return add(item, "item", I.isEnumItem(look.Id) and look.Id.Value or look.Id) end
    look = tostring(look)
    return add(item, isImage(look) and "image" or "item", look)
  end,
  -- SetItemTexture(item, otherItem): the item looks like the other item everywhere.
  SetItemTexture = function(item, other)
    if I.isEnumItem(other) then other = other.Value end
    return add(item, "item", tostring(other))
  end,
  -- SetItemImage(item, png): a PNG picture (file in the textures folder, a full path, or an http(s) URL).
  SetItemImage = function(item, png) return add(item, "image", tostring(png)) end,
  -- GetImageStatus(png) -> "loading", "ready" or the error. WaitForImage(png, timeout?) waits until it is loaded.
  GetImageStatus = function(png) return native.textureStatus(tostring(png)) end,
  WaitForImage = function(png, timeout)
    local t = 0
    while true do
      local s = native.textureStatus(tostring(png))
      if s ~= "loading" then return s == "ready", s end
      if t >= (timeout or 10) then return false, "timeout" end
      wait(0.1); t = t + 0.1
    end
  end,
  -- Remove(rule), Clear(): this script's rules (they also end with the script).
  Remove = function(rule) if rule then return native.textureRemove(rule.Id) end end,
  Clear = function() native.textureClear() end,
  Count = function() return native.textureCount() end,
  -- GetFolder(): the textures folder of this instance (made if missing).
  GetFolder = function() return native.textureFolder() end,
})
end

-- DiscordPresenceService: your Discord status ("Playing Luancher") with text, pictures, a timer and buttons.
-- Needs the Discord desktop app. Start(applicationId): the id of an application from discord.com/developers
-- (its name is the "Playing ..." text; upload the Luancher logo there under Rich Presence > Art Assets as "luancher").
--   local D = Services.DiscordPresenceService
--   D.Start("123456789012345678")
--   D.SetPresence({Details = "Mining diamonds", State = "In a world", LargeImage = "luancher", LargeText = "Luancher",
--     StartTime = true, Buttons = {{Label = "Luancher", Url = "https://github.com/..."}}})
-- Images are art asset names or https:// picture URLs. The status stays while the script runs.
do
local D
local started = 0
local function activity(o)
  local a = {}
  if o.Details or o.details then a.details = tostring(o.Details or o.details) end
  if o.State or o.state then a.state = tostring(o.State or o.state) end
  local st = o.StartTime or o.startTime
  if st == true then st = started end
  local et = o.EndTime or o.endTime
  if st or et then a.timestamps = { start = st and math.floor(st) or nil, ["end"] = et and math.floor(et) or nil } end
  local li, lt = o.LargeImage or o.largeImage, o.LargeText or o.largeText
  local si, stx = o.SmallImage or o.smallImage, o.SmallText or o.smallText
  if li or lt or si or stx then
    a.assets = { large_image = li, large_text = lt, small_image = si, small_text = stx }
  end
  local b = o.Buttons or o.buttons
  if type(b) == "table" and #b > 0 then
    a.buttons = {}
    for i = 1, math.min(2, #b) do
      local x = b[i]
      check(type(x) == "table" and (x.Label or x.label) and (x.Url or x.url), "SetPresence: Buttons = {{Label = \"...\", Url = \"https://...\"}}")
      a.buttons[i] = { label = tostring(x.Label or x.label), url = tostring(x.Url or x.url) }
    end
  end
  local p = o.Party or o.party
  if type(p) == "table" then a.party = { id = "luancher", size = { p[1] or p.Size or 1, p[2] or p.Max or 1 } } end
  return a
end
D = service("DiscordPresenceService", {
  -- Start(applicationId): connects to the Discord app. Errors when Discord is not running.
  Start = function(appId)
    check(appId ~= nil, "Start: give your Discord application id (discord.com/developers/applications)")
    native.discordStart(tostring(appId))
    started = os.time()
    for _ = 1, 40 do
      local s = native.discordStatus()
      if s ~= "connecting" then break end
      wait(0.05)
    end
    return native.discordStatus() == "connected"
  end,
  -- SetPresence({Details, State, LargeImage, LargeText, SmallImage, SmallText, StartTime = true or a unix time,
  -- EndTime, Buttons = {{Label, Url}} (max 2), Party = {1, 4}})
  SetPresence = function(o)
    check(type(o) == "table", "SetPresence: give a table, e.g. {Details = \"Playing\", LargeImage = \"luancher\"}")
    native.discordSet(I.jsonEncode(activity(o)))
  end,
  -- Clear(): removes the status (still connected). Stop(): disconnects.
  Clear = function() native.discordSet(nil) end,
  Stop = function() native.discordStop() end,
  IsConnected = function() return native.discordStatus() == "connected" end,
  -- GetStatus() -> "connected", "connecting", "Discord is not running", "error: ..."; and the Discord user name.
  GetStatus = function() return native.discordStatus() end,
})
end

-- GameService: joining and leaving worlds and servers.
-- Leave(): leaves the world or server (to the main menu). Returns false when you are not in one.
Services.GameService.Leave = function() return native.serverDisconnect() end
-- Connect(ip, port?): joins a server ("play.example.com", 25565 or "play.example.com:25565"). Leaves the current
-- world first. Returns true when the connection started.
Services.GameService.Connect = function(ip, port, extra)
  if ip == Services.GameService then ip, port = port, extra end
  check(ip ~= nil, "Connect: give the server address, e.g. Connect(\"play.example.com\", 25565)")
  local addr = tostring(ip)
  if port ~= nil then addr = addr .. ":" .. math.floor(tonumber(port) or 25565) end
  if native.inGame() then
    native.serverDisconnect()
    local t = 0
    repeat wait(0.05); t = t + 1 until not native.inGame() or t > 200
    wait(0.5)
  end
  return native.serverConnect(addr)
end
-- Reconnect(): leaves and joins the last server again.
Services.GameService.Reconnect = function() return Services.ServerService.Reconnect() end
-- GetWorlds(): the singleplayer world folder names. JoinWorld(folder): opens one (leaves the current world first).
Services.GameService.GetWorlds = function() return native.worldList() end
Services.GameService.JoinWorld = function(name, extra)
  if name == Services.GameService then name = extra end
  check(name ~= nil, "JoinWorld: give the world folder name (see GameService.GetWorlds())")
  if native.inGame() then
    native.serverDisconnect()
    local t = 0
    repeat wait(0.05); t = t + 1 until not native.inGame() or t > 200
    wait(0.5)
  end
  return native.worldOpen(tostring(name))
end
-- GetAddress(): the server address ("" in singleplayer). IsSingleplayer(): true in your own world.
Services.GameService.GetAddress = function() return native.serverInfo().address end
Services.GameService.IsSingleplayer = function() return native.serverInfo().singleplayer end
-- Quit(): closes Minecraft like the Quit Game button.
Services.GameService.Quit = function() return native.gameQuit() end

-- ---------------------------------------------------------------- more helpers for items, inventory, blocks, entities
-- Player slots: 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand.
I.extend(Services.InventoryService, {
  -- GetFreeSlots(): the empty slot numbers of the hotbar and backpack (1-36).
  GetFreeSlots = function()
    local out = {}
    for _, it in ipairs(allItems()) do if it.Slot <= 36 and it.Empty then out[#out + 1] = it.Slot end end
    return list(out)
  end,
  GetFreeSlotCount = function() return #Services.InventoryService.GetFreeSlots() end,
  -- IsFull(): no empty slot in the hotbar and backpack.
  IsFull = function() return native.inGame() and #Services.InventoryService.GetFreeSlots() == 0 end,
  -- GetHotbar(): items of slots 1-9 (empty slots are items with Empty = true).
  GetHotbar = function() local all, out = allItems(), {} for i = 1, 9 do out[i] = all[i] end return list(out) end,
  -- GetBackpack(): items of slots 10-36.
  GetBackpack = function() local all, out = allItems(), {} for i = 10, 36 do out[#out + 1] = all[i] end return list(out) end,
  -- GetArmor(): {Head, Chest, Legs, Feet}; a missing piece is nil.
  GetArmor = function()
    local all = allItems()
    local function n(it) if it and not it.Empty then return it end end
    return { Head = n(all[40]), Chest = n(all[39]), Legs = n(all[38]), Feet = n(all[37]) }
  end,
  GetOffhand = function() local it = allItems()[41] if it and not it.Empty then return it end end,
  -- FindAll(q): every stack that matches (same queries as ItemService.FindItem).
  FindAll = function(q) local out = {} for _, it in ipairs(allItems()) do if matches(it, q) then out[#out + 1] = it end end return list(out) end,
  -- GetSummary(): {[Key] = {Id, Name, Count}} with every kind of item you carry and its total count.
  GetSummary = function()
    local out = {}
    for _, it in ipairs(allItems()) do
      if not it.Empty then
        local k = it.Key or it.Id
        local e = out[k]
        if e then e.Count = e.Count + it.Count else out[k] = { Id = it.Id, Name = it.Name, Count = it.Count } end
      end
    end
    return out
  end,
})

-- item:Drop(all?), item:Equip(hotbar?), item:MoveTo(slot, count?), item:CountAll() (same kind in the whole inventory),
-- item:IsArmor(), item:IsFood(), item:IsTool(), item:IsWeapon() (item.IsBlock is a field).

-- Durability: item.Durability (uses left), item.MaxDurability, item.Damage and item.DurabilityPercent are fields.
-- item:GetDurability() -> left, max, percent (nil for items that do not wear out or are unbreakable).
-- item:IsDamageable(), item:IsLowDurability(percent?) (default 10 %).
ItemMT.__index.IsDamageable = function(it) return (it.MaxDurability or 0) > 0 and not it.Unbreakable end
ItemMT.__index.GetDurability = function(it)
  if not it:IsDamageable() then return nil end
  local left = it.Durability or it.MaxDurability
  return left, it.MaxDurability, left * 100 / it.MaxDurability
end
ItemMT.__index.IsLowDurability = function(it, percent)
  local _, _, p = it:GetDurability()
  return p ~= nil and p <= (percent or 10)
end
-- ItemService.GetDurability(slot?): left, max, percent of the item in a slot (the held item when nil).
Services.ItemService.GetDurability = function(slot, extra)
  if slot == Services.ItemService then slot = extra end
  local it
  if slot == nil then it = ItemService.GetHeldItem() else it = ItemService.GetItem(slot) end
  if not it or it.Empty then return nil end
  return it:GetDurability()
end
-- InventoryService.GetDamagedItems(percent?): every item at or under percent durability (default 100 = any wear),
-- the most worn first. Armor and the offhand count too.
Services.InventoryService.GetDamagedItems = function(percent, extra)
  if percent == Services.InventoryService then percent = extra end
  local out = {}
  for _, it in ipairs(allItems()) do
    local left, max, p = it:GetDurability()
    if p and left < max and p <= (percent or 100) then out[#out + 1] = it end
  end
  table.sort(out, function(a, b) return a.Durability / a.MaxDurability < b.Durability / b.MaxDurability end)
  return list(out)
end
-- Drop(all?) throws one item or the whole stack from its slot. Returns whether the click was sent.
ItemMT.__index.Drop = function(it, all)
  local slot = it.Slot
  check(not it.MenuId or (native.inGame() and it._session == I.session and it.MenuId == native.containerInfo().id),
    "Item.Drop: the menu changed")
  if it.PlayerSlot == nil then
    slot = InventoryService.GetContainerSlot(slot)
    check(slot, "Item.Drop: this player slot is not shown in the open window")
  end
  return InventoryService.Drop(slot, all)
end
ItemMT.__index.Equip = function(it, hotbar) return Services.InventoryService.EquipItem(it, hotbar) end
ItemMT.__index.MoveTo = function(it, slot, count) return Services.InventoryService.MoveItem(it, slot, count) end
ItemMT.__index.CountAll = function(it) return Services.ItemService.CountItem(it) end
ItemMT.__index.IsArmor = function(it) return it.EquipSlot ~= nil and it.EquipSlot ~= "MainHand" and it.EquipSlot ~= "OffHand" end
ItemMT.__index.IsFood = function(it) return it.Food ~= nil end
ItemMT.__index.IsTool = function(it) return it.ToolType ~= nil and it.ToolType ~= "none" end
ItemMT.__index.IsWeapon = function(it) return it.Kind == "sword" or it.Kind == "bow" or it.Kind == "crossbow" or it.Kind == "trident" or it.Kind == "mace" or (it.AttackDamage or 0) > 1 end
do
  local methods = ItemMT.__index
  ItemMT.__index = function(it, key) return bound(it, methods[key]) end
end


-- block:GetNeighbor(face) with face "up", "down", "north", "south", "east", "west" (or Enum.NormalId), block:GetNeighbors(),
-- block:Above(), block:Below().
local FACES = { up = { 0, 1, 0 }, top = { 0, 1, 0 }, down = { 0, -1, 0 }, bottom = { 0, -1, 0 }, north = { 0, 0, -1 }, front = { 0, 0, -1 },
  south = { 0, 0, 1 }, back = { 0, 0, 1 }, east = { 1, 0, 0 }, right = { 1, 0, 0 }, west = { -1, 0, 0 }, left = { -1, 0, 0 } }
function Block:GetNeighbor(face)
  local f = FACES[tostring(I.isEnumItem(face) and face.Name or face):lower()]
  check(f ~= nil, "GetNeighbor: face is up, down, north, south, east or west")
  return Services.Blocks.GetBlock(self.X + f[1], self.Y + f[2], self.Z + f[3])
end
function Block:GetNeighbors()
  local out = {}
  for _, name in ipairs({ "up", "down", "north", "south", "east", "west" }) do out[name] = self:GetNeighbor(name) end
  return out
end
function Block:Above() return self:GetNeighbor("up") end
function Block:Below() return self:GetNeighbor("down") end

-- entity:PredictPosition(seconds): where the entity will be if it keeps its velocity (for aiming at moving targets).
function Entity:PredictPosition(seconds)
  local v = self.Velocity
  local t = (seconds or 0.05) * 20
  return Vector3.new(self.X + v.X * t, self.Y + v.Y * t, self.Z + v.Z * t)
end
-- entity:IsLookingAt(target?, maxAngle?): true when the entity looks at target (a position, block or entity; you by
-- default) within maxAngle degrees (default 15).
function Entity:IsLookingAt(target, maxAngle)
  local to
  if target == nil then to = Services.PlayerService.GetPosition() + Vector3.new(0, 1.5, 0)
  elseif I.isVector3(target) then to = target
  elseif target.EyePosition then to = target.EyePosition
  else to = target.Position + Vector3.new(0.5, 0.5, 0.5) end
  local dir = (to - self.EyePosition).Unit
  local look = self.LookVector
  local dot = dir.X * look.X + dir.Y * look.Y + dir.Z * look.Z
  return math.deg(math.acos(math.max(-1, math.min(1, dot)))) <= (maxAngle or 15)
end
end)()

-- ModelService objects are local to this script. The native owner also releases them on Clear.
;(function()
local Model, Attachment = {}, {}
Model.__index = function(self, key) return bound(self, Model[key]) end
Attachment.__index = function(self, key) return bound(self, Attachment[key]) end

-- Validate a finite component against the native range and return it unchanged.
local function component(v, name, lo, hi)
  check(type(v) == "number" and v >= lo and v <= hi,
    "ModelService: " .. name .. " must be a finite number from " .. lo .. " to " .. hi)
  return v
end

-- Convert an options table to native fields. Missing fields keep the native defaults or previous values.
local function options(opts)
  check(type(opts) == "table", "ModelService: expected an options table")
  local out = {}
  for key, v in pairs(opts) do
    if key == "Offset" or key == "Rotation" then
      check(I.isVector3(v), "ModelService: " .. key .. " must be a Vector3")
      local prefix = key == "Offset" and "o" or "r"
      local limit = key == "Offset" and 1024 or 1e9
      out[prefix .. "x"] = component(v.X, key .. ".X", -limit, limit)
      out[prefix .. "y"] = component(v.Y, key .. ".Y", -limit, limit)
      out[prefix .. "z"] = component(v.Z, key .. ".Z", -limit, limit)
    elseif key == "Scale" then
      out.scale = component(v, key, 0.000001, 1024)
    elseif key == "Color" then
      check(getmetatable(v) == Color3, "ModelService: Color must be a Color3")
      out.r = component(v.R, "Color.R", 0, 1)
      out.g = component(v.G, "Color.G", 0, 1)
      out.b = component(v.B, "Color.B", 0, 1)
    elseif key == "Transparency" then
      out.a = 1 - component(v, key, 0, 1)
    elseif key == "FitEquipment" or key == "HideWhenSleeping" or key == "HideInFirstPerson" then
      check(type(v) == "boolean", "ModelService: " .. key .. " must be a boolean")
      out[key:sub(1, 1):lower() .. key:sub(2)] = v
    else
      rawerror("ModelService: unknown option '" .. tostring(key) .. "'", 3)
    end
  end
  return out
end

-- @field Model.Name (string): the name of the loaded model.
-- @field Model.VertexCount (number): number of vertices in the mesh.
-- @field Model.TriangleCount (number): number of triangles in the mesh.
-- @field Model.Size (Vector3): width, height and depth before scaling or rotation.
-- @field Model.BoundsMin (Vector3): minimum coordinates of the loaded triangles in model space.
-- @field Model.BoundsMax (Vector3): maximum coordinates of the loaded triangles in model space.
-- AttachTo(entity, part, opts?) returns a local Attachment. Use Services.Players.LocalPlayer or another entity
-- and Enum.BodyPart.Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back. Options are Offset (Vector3 in
-- blocks), Rotation (Vector3 in degrees), Scale (0.000001 to 1024), Color (Color3), Transparency (0-1) and HideInFirstPerson (default true).
-- FitEquipment adds room for worn gear. HideWhenSleeping hides the model during sleep. Both default to false.
-- The living target must support render layers. The attachment follows its UUID across respawns and portals.
-- Positive Y is up, positive Z is forward. Each Offset component must be between -1024 and 1024 blocks.
function Model:AttachTo(entity, part, opts)
  check(self._id, "Model.AttachTo: model has been unloaded")
  check(native.inGame(), "Model.AttachTo: join a world first")
  local id = type(entity) == "table" and entity.Id or entity
  check(type(id) == "number" and id % 1 == 0 and id >= -2147483648 and id <= 2147483647, "Model.AttachTo: expected an entity, e.g. Services.Players.LocalPlayer")
  if I.isEnumItem(part) and part.EnumType == "BodyPart" then part = part.Value end
  check(type(part) == "string" and Enum.BodyPart:FromValue(part),
    "Model.AttachTo: expected Enum.BodyPart.Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back")
  local values = options(opts == nil and {} or opts)
  local handle = native.modelAttach(self._id, id, part, values)
  local attachment = setmetatable({ _handle = handle, _model = self }, Attachment)
  self._attachments[attachment] = true
  return attachment
end

-- Return a native animation function for a live model, or report a missing capability on older builds.
local function animation(model, key)
  check(model._id, "Model: this model has been unloaded")
  check(native[key], "Model: this mod build has no GLB animation support")
  return native[key]
end

do
  local endings = {}
  connect("modelanimationend", function(id, clip)
    local signal = endings[id]
    if signal then signal:Fire(clip) end
  end)

  -- GetAnimationProgress() returns Name, Time and Duration in seconds, Progress (0 to 1),
  -- Loop, Speed, Playing and Finished. Returns nil in the rest pose, including after StopAnimation().
  function Model:GetAnimationProgress()
    return animation(self, "modelAnimationProgress")(self._id)
  end

  -- GetAnimationEndedSignal() returns a Signal that fires with the clip name on natural completion.
  -- Connect before PlayAnimation. Pausing and stopping do not fire it. Loops only end for zero-duration clips.
  -- Wait returns no values on stop, death or world change. Unload disconnects the signal.
  function Model:GetAnimationEndedSignal()
    local listen = animation(self, "modelAnimationListen")
    if self._ended then return self._ended end
    local id, signal = self._id, Signal.new()
    signal._animationVersion = 0
    signal.onActive = function()
      check(self._id, "Model: this model has been unloaded")
      listen(id, true)
      endings[id] = signal
    end
    signal.onIdle = function()
      if endings[id] == signal then
        endings[id] = nil
        if self._id then listen(id, false) end
      end
    end
    self._ended = signal
    return signal
  end
end

-- GetAnimations() returns a list of {Name, Duration} clips in seconds, empty for a static model.
function Model:GetAnimations()
  return list(animation(self, "modelAnimations")(self._id))
end

-- PlayAnimation(name, loop?, speed?) restarts a GLB clip on every attachment of this model. Returns nothing.
-- Loop defaults to true. Speed defaults to 1, with 0 for pause and 16 for the maximum speed.
function Model:PlayAnimation(name, loop, speed)
  check(type(name) == "string" and name ~= "", "Model.PlayAnimation: expected a clip name from GetAnimations()")
  check(loop == nil or type(loop) == "boolean", "Model.PlayAnimation: loop must be a boolean")
  if speed ~= nil then component(speed, "animation speed", 0, 16) end
  animation(self, "modelPlay")(self._id, name, loop, speed)
end

-- SetAnimationSpeed(speed) changes playback without restarting the current clip. Use 0 to pause or 1 to resume.
-- Accepts 0 to 16. Returns nothing.
function Model:SetAnimationSpeed(speed)
  component(speed, "animation speed", 0, 16)
  animation(self, "modelSpeed")(self._id, speed)
end

-- StopAnimation() restores the rest pose on every attachment of this model. Returns nothing.
function Model:StopAnimation()
  animation(self, "modelStop")(self._id)
  if self._ended then self._ended._animationVersion = self._ended._animationVersion + 1 end
end

-- Set(opts) updates only the supplied AttachTo options. Returns nothing.
function Attachment:Set(opts)
  check(self._handle, "Attachment.Set: attachment has been removed")
  native.modelUpdate(self._handle, options(opts))
end

-- Remove() detaches this instance. Safe to repeat. Returns nothing.
function Attachment:Remove()
  if not self._handle then return end
  native.modelDetach(self._handle)
  self._model._attachments[self] = nil
  self._handle, self._model = nil, nil
end

-- Unload() removes all attachments and releases the model. Safe to repeat. Returns nothing.
function Model:Unload()
  if not self._id then return end
  for attachment in pairs(self._attachments) do attachment:Remove() end
  if self._ended then self._ended:DisconnectAll() end
  native.modelUnload(self._id)
  self._id = nil
end

-- Validate a workspace-relative OBJ or GLB path and return it with forward slashes.
local function modelPath(path)
  check(type(path) == "string" and path ~= "", "ModelService.Load: expected a path like models/hat.glb")
  path = path:gsub("\\", "/")
  check(not path:find("^/") and not path:find("[:%c]") and not ("/" .. path .. "/"):find("/../", 1, true),
    "ModelService.Load: use a relative path inside scripts/workspace")
  local lower = path:lower()
  check(lower:match("%.obj$") or lower:match("%.glb$"), "ModelService.Load: expected an .obj or .glb file")
  return path
end

-- Wrap a completed import. Native ownership keeps live attachments, not unused meshes, alive.
local function wrapModel(data)
  local low = Vector3.new(data.minX, data.minY, data.minZ)
  local high = Vector3.new(data.maxX, data.maxY, data.maxZ)
  return setmetatable({
    Name = data.name, VertexCount = data.vertices, TriangleCount = data.triangles,
    Size = high - low, BoundsMin = low, BoundsMax = high, _id = data.id, _attachments = {},
  }, Model)
end

-- ModelService loads client-only 3D models from scripts/workspace. Clear releases imports and attachments.
service("ModelService", {
  -- Load(path) returns a Model from a relative .obj (optional .mtl and PNG) or .glb path, e.g. "models/hat.glb".
  -- Invalid files raise a Lua error. Use pcall(Services.ModelService.Load, path) to display it in a UI.
  Load = function(path)
    local file = modelPath(path)
    check(native.modelLoad, "ModelService.Load: this mod build has no native 3D model support")
    return wrapModel(native.modelLoad(file))
  end,
  -- LoadAsync(path) returns a Model or raises the import error. File parsing runs in the background.
  -- Call from a script, spawn or a signal callback. Yields while pending. Older builds fall back to Load.
  -- Waits at most 1200 ticks. A load started in a world discards its result after death or world change.
  -- Menu imports can finish after joining.
  LoadAsync = function(path)
    if not (native.modelLoadAsync and native.modelLoadPoll) then return Services.ModelService.Load(path) end
    check(coroutine.running(), "ModelService.LoadAsync: use spawn outside a synchronous hook")
    local file = modelPath(path)
    local current = native.inGame() and I.actionGuard(false)
    local job = native.modelLoadAsync(file)
    local deadline, stale = ticks() + 1200, false
    while true do
      local data = native.modelLoadPoll(job)
      if data then
        if not stale then return wrapModel(data) end
        native.modelUnload(data.id)
        rawerror("ModelService.LoadAsync: player or world changed during import", 2)
      end
      -- Java expires unpolled jobs. Never keep a stalled worker alive by polling forever.
      if ticks() >= deadline then rawerror("ModelService.LoadAsync: import timed out", 2) end
      waitTicks(1)
      if current and not stale then stale = not current() end
    end
  end,
})
end)()

-- Native world queries read only client data. No query should load a missing chunk.
;(function()
-- Require a native capability on first use, keeping unrelated scripts usable on older builds.
local function query(key)
  check(native[key], "World queries require a newer mod build (missing " .. key .. ")")
  return native[key]
end

-- Validate a finite coordinate and return it without rounding.
local function coordinate(n, caller)
  check(type(n) == "number" and n > -math.huge and n < math.huge, caller .. ": expected finite coordinates")
  return n
end

-- Read XYZ from a vector or positioned object. Floor only block coordinates, including negatives.
local function position(pos, caller, block)
  local x, y, z = xyz(pos, nil, nil, caller)
  coordinate(x, caller)
  coordinate(y, caller)
  coordinate(z, caller)
  if block then return floor(x), floor(y), floor(z) end
  return x, y, z
end

-- Return a validated, case-insensitive choice in its canonical form.
local function choice(value, values, field)
  if value == nil then return values[1] end
  if type(value) == "string" then
    for _, name in ipairs(values) do if name:lower() == value:lower() then return name end end
  end
  rawerror(field .. ": expected " .. table.concat(values, ", "), 3)
end

-- Return an options table or reject unknown fields before an interaction is sent.
local function settings(opts, allowed, caller)
  if opts == nil then return {} end
  check(type(opts) == "table", caller .. ": expected an options table")
  for k in pairs(opts) do check(allowed[k], caller .. ": unknown option " .. tostring(k)) end
  return opts
end

-- Add world-space Vector3 corners to a list of boxes, preserving missing-terrain errors.
local function boxes(result, reason)
  if not result then return nil, reason end
  for _, b in ipairs(result) do
    b.Min = Vector3.new(b.MinX, b.MinY, b.MinZ)
    b.Max = Vector3.new(b.MaxX, b.MaxY, b.MaxZ)
  end
  return list(result)
end

-- Return the six coordinates of a finite, non-empty box within the native size limit.
local function bounds(lo, hi, caller)
  local x, y, z = position(lo, caller .. " min")
  local a, b, c = position(hi, caller .. " max")
  check(a > x and b > y and c > z and a - x <= 8 and b - y <= 8 and c - z <= 8,
    caller .. ": each side must be greater than zero and at most 8 blocks")
  return x, y, z, a, b, c
end

I.extend(Services.WorldService, {
  -- IsChunkLoaded(x, z) returns true if the column at these block coordinates is loaded, false outside a world.
  IsChunkLoaded = function(x, z)
    x, z = coordinate(x, "IsChunkLoaded"), coordinate(z, "IsChunkLoaded")
    return native.inGame() and query("worldChunkLoaded")(floor(x), floor(z)) or false
  end,
  -- GetColumn(x, z) takes block coordinates. Returns ChunkX, ChunkZ and available SurfaceY, MotionY,
  -- MotionNoLeavesY (highest matching block, inclusive), or nil if the column is not loaded.
  GetColumn = function(x, z)
    x, z = coordinate(x, "GetColumn"), coordinate(z, "GetColumn")
    if not native.inGame() then return nil end
    return query("worldColumn")(floor(x), floor(z))
  end,
  -- GetBounds() returns inclusive MinY and MaxY, SeaLevel, dimension properties and Border, or nil outside a world.
  GetBounds = function()
    if not native.inGame() then return nil end
    return query("worldBounds")()
  end,
  -- GetBlockCollisions(min, max) returns overlapping block boxes with Vector3 Min and Max, or nil and a reason.
  -- Each side may span up to 8 blocks. An empty list means no collision. Missing terrain returns nil, "unloaded".
  GetBlockCollisions = function(min, max)
    local x, y, z, a, b, c = bounds(min, max, "GetBlockCollisions")
    if not native.inGame() then return nil, "no_world" end
    return boxes(query("worldCollisions")(x, y, z, a, b, c))
  end,
  -- ClipAxis(min, max, axis, distance) returns signed travel allowed by blocks along X, Y or Z, or nil and a reason.
  -- Use a box up to 8 blocks per side and a distance from -16 to 16. The player does not move.
  ClipAxis = function(min, max, axis, distance)
    local x, y, z, a, b, c = bounds(min, max, "ClipAxis")
    check(axis ~= nil, "ClipAxis: expected X, Y or Z")
    axis = choice(axis, { "X", "Y", "Z" }, "ClipAxis axis")
    check(type(distance) == "number" and distance >= -16 and distance <= 16, "ClipAxis: expected a distance from -16 to 16")
    if not native.inGame() then return nil, "no_world" end
    return query("worldClipAxis")(x, y, z, a, b, c, axis, distance)
  end,
  -- Trace(origin, direction, options?) returns a hit with Kind (Block, Fluid, Entity or Unloaded), Position,
  -- Distance and optional Face and BlockPosition, or nil and "miss" or "no_world". Direction length sets range (0, 256].
  -- Shape = Outline/Collision/Visual, Fluid = None/Source/Any/Water, Entities = Pickable/None/Living/All. First is default.
  Trace = function(origin, direction, options)
    local x, y, z = position(origin, "Trace origin")
    local dx, dy, dz = position(direction, "Trace direction")
    local length2 = dx * dx + dy * dy + dz * dz
    check(length2 > 0 and length2 <= 256 * 256, "Trace: direction length must be greater than zero and at most 256")
    local opts = settings(options, { Shape = true, Fluid = true, Entities = true }, "Trace")
    local shape = choice(opts.Shape, { "Outline", "Collision", "Visual" }, "Trace Shape")
    local fluid = choice(opts.Fluid, { "None", "Source", "Any", "Water" }, "Trace Fluid")
    local entities = choice(opts.Entities, { "Pickable", "None", "Living", "All" }, "Trace Entities")
    if not native.inGame() then return nil, "no_world" end
    local hit, reason = query("worldTrace")(x, y, z, dx, dy, dz, shape, fluid, entities)
    if not hit then return nil, reason end
    hit.Position = Vector3.new(hit.X, hit.Y, hit.Z)
    if hit.BlockX then hit.BlockPosition = Vector3.new(hit.BlockX, hit.BlockY, hit.BlockZ) end
    return hit
  end,
})

local watches = {}
connect("blockwatch", function(id, before, after)
  local signal = watches[id]
  if signal then signal:Fire(before, after) end
end)

I.extend(Services.Blocks, {
  -- GetBoxes(pos, kind?) returns world-space boxes with Vector3 Min and Max, or nil if unloaded.
  -- Choose Collision (default), Outline, Support, Visual, Interaction or Fluid. Empty lists mean no shape.
  GetBoxes = function(pos, kind)
    local x, y, z = position(pos, "GetBoxes", true)
    kind = choice(kind, { "Collision", "Outline", "Support", "Visual", "Interaction", "Fluid" }, "GetBoxes kind")
    if not native.inGame() then return nil end
    return boxes(query("blockBoxes")(x, y, z, kind))
  end,
  -- GetFluid(pos) returns Id, Empty, Source, Amount, Height and optional Flow (Vector3), or nil if unloaded.
  GetFluid = function(pos)
    local x, y, z = position(pos, "GetFluid", true)
    if not native.inGame() then return nil end
    local fluid = query("blockFluid")(x, y, z)
    if fluid and fluid.FlowX then fluid.Flow = Vector3.new(fluid.FlowX, fluid.FlowY, fluid.FlowZ) end
    return fluid
  end,
  -- GetSignals(pos) returns Signal and Direct power by side (up, down, north, south, east, west), or nil if unloaded.
  GetSignals = function(pos)
    local x, y, z = position(pos, "GetSignals", true)
    if not native.inGame() then return nil end
    return query("blockSignals")(x, y, z)
  end,
  -- WatchBlock(pos, callback) returns a connection. Receives callback(before, after) on native state changes each tick.
  -- Snapshots have Id and State, or are nil for unknown terrain. Tracks the current dimension. Up to 64 per script.
  -- Use GetBlockChangedSignal for sign text and redstone power. Call connection:Disconnect() to release this watch.
  WatchBlock = function(pos, callback)
    check(type(callback) == "function", "WatchBlock: expected a callback")
    local x, y, z = position(pos, "WatchBlock", true)
    local unwatch = query("blockUnwatch")
    local id = query("blockWatch")(x, y, z)
    check(id, "WatchBlock: the native watch could not be created")
    local signal = Signal.new()
    watches[id] = signal
    signal.onIdle = function()
      watches[id] = nil
      unwatch(id)
    end
    return signal:Connect(callback)
  end,
  -- InteractAt(pos, face, point, options?) uses a block at a local Vector3 point (0-1 per axis).
  -- Face is up/down/north/south/east/west. Offhand and Swing are optional booleans. Returns consumed, result.
  -- This sends a game interaction. The server decides the outcome.
  InteractAt = function(pos, face, point, options)
    local x, y, z = position(pos, "InteractAt", true)
    local a, b, c = position(point, "InteractAt point")
    check(a >= 0 and a <= 1 and b >= 0 and b <= 1 and c >= 0 and c <= 1, "InteractAt: hit coordinates must be from 0 to 1")
    if I.isEnumItem(face) then face = face.Name end
    check(face ~= nil, "InteractAt: expected a face")
    face = choice(face, { "up", "down", "north", "south", "east", "west" }, "InteractAt face")
    local opts = settings(options, { Offhand = true, Swing = true }, "InteractAt")
    check(opts.Offhand == nil or type(opts.Offhand) == "boolean", "InteractAt: Offhand must be a boolean")
    check(opts.Swing == nil or type(opts.Swing) == "boolean", "InteractAt: Swing must be a boolean")
    if not native.inGame() then return false, "no_world" end
    return query("blockInteractAt")(x, y, z, face, a, b, c, opts.Offhand, opts.Swing)
  end,
})

-- Return an integer entity ID without treating zero as missing.
local function entityId(entity, caller)
  local id = type(entity) == "table" and entity.Id or entity
  check(type(id) == "number" and id % 1 == 0 and id >= -2147483648 and id <= 2147483647,
    caller .. ": expected an entity or its numeric ID")
  return id
end

I.extend(Services.EntityService, {
  -- GetEntityByUUID(uuid) returns a fresh Entity for this UUID in the current level, or nil if it is out of range.
  GetEntityByUUID = function(uuid)
    check(type(uuid) == "string" and uuid ~= "", "GetEntityByUUID: expected a UUID string")
    if not native.inGame() then return nil end
    return makeEntity(query("entityByUUID")(uuid))
  end,
  -- GetDetails(entity) takes an Entity or numeric ID and returns Id, UUID, Variants, pose, air, freezing, owners and equipment, or nil.
  GetDetails = function(entity)
    if not native.inGame() then return nil end
    local id = entityId(entity, "GetDetails")
    local data = query("entityDetails")(id)
    if data then data.Id = id end
    return data
  end,
  -- GetAttributes(entity) takes an Entity or ID. Returns synchronized attributes by ID with Base, Value and Modifiers,
  -- or nil for missing or non-living entities.
  GetAttributes = function(entity)
    if not native.inGame() then return nil end
    local id = entityId(entity, "GetAttributes")
    return query("entityAttributes")(id)
  end,
})

-- Compare the nested value tables produced by native snapshots, including removed keys and false values.
local function same(a, b)
  if a == b then return true end
  if type(a) ~= "table" or type(b) ~= "table" then return false end
  for k, v in pairs(a) do if not same(v, b[k]) then return false end end
  for k in pairs(b) do if a[k] == nil then return false end end
  return true
end

-- Read only while subscribed. The first sample of a session is silent. Nil is a valid sample.
local function observe(signal, interval, read, includeMenus)
  I.poll({ signal }, interval, function()
    local session, previous
    return function()
      if not includeMenus and not native.inGame() then session, previous = nil, nil return end
      local current = read()
      if session == I.session and not same(previous, current) then
        signal:Fire(previous, type(current) == "table" and table.deepclone(current) or current)
      end
      previous, session = current, I.session
    end
  end, true)
end

-- Page through live client data without retaining iterators or forcing a full snapshot.
local function page(key, caller, offset, limit, maxLimit, ...)
  offset = offset == nil and 0 or offset
  limit = limit == nil and math.min(256, maxLimit) or limit
  check(type(offset) == "number" and offset % 1 == 0 and offset >= 0 and offset < 65536,
    caller .. ": expected an offset from 0 to 65535")
  check(type(limit) == "number" and limit % 1 == 0 and limit >= 1 and limit <= maxLimit,
    caller .. ": expected a limit from 1 to " .. maxLimit)
  -- Keep the page and continuation positions explicit for mPy tuple assignment.
  if not native.inGame() then return nil, nil end
  local rows, nextOffset, reason = query(key)(offset, limit, ...)
  if rows == nil then return nil, nextOffset end
  return list(rows), nextOffset, reason
end

I.extend(Services.InventoryService, {
  -- GetMenuState(menuId?) returns MenuId, StateId, Carried and up to 512 one-based Slots, or nil outside a world.
  -- Each slot has Slot, Active, CanTake, MaxCount and stack fields Empty, Id, Count, Damage, ComponentHash.
  -- PlayerSlot is a boolean as in GetContainerItems(). PlayerSlotIndex is 1-41 when applicable.
  -- CanPlaceCarried and CarriedLimit require a cursor stack.
  -- A mismatched ID or a local ghost menu returns nil and "menu_changed" or "ghost".
  GetMenuState = function(menuId)
    check(menuId == nil or (type(menuId) == "number" and menuId % 1 == 0 and menuId >= 0 and menuId <= 2147483647),
      "GetMenuState: expected a non-negative menu ID")
    if not native.inGame() then return nil end
    local state, reason = query("menuState")(menuId, false)
    if not state then return nil, reason end
    for _, row in ipairs(state.Slots) do
      row.PlayerSlotIndex, row.PlayerSlot = row.PlayerSlot, row.PlayerSlot ~= nil
    end
    return state
  end,
})
I.extend(Services.EntityService, {
  -- GetEntityIndex(offset?, limit?) returns a page of loaded entities {Id, UUID, Type} and nextOffset, or nil outside a world.
  -- Start at 0. Limit defaults to 256, maximum 1024. A nil nextOffset ends the live scan (third result "scan_limit" at 65536).
  -- Entries may move between pages. Use UUID for identity and EntityChanged for arrivals and departures.
  GetEntityIndex = function(offset, limit)
    return page("entityIndex", "GetEntityIndex", offset, limit, 1024)
  end,
})
I.extend(Services.WorldService, {
  -- GetLoadedChunks(offset?, limit?) returns a page of {ChunkX, ChunkZ} and nextOffset without loading terrain, or nil outside a world.
  -- Start at 0, stop at nil. Limit defaults to 256, maximum 1024. Use ChunkChanged for subsequent loads and unloads.
  -- Scans only the client cache (up to 65536 positions).
  GetLoadedChunks = function(offset, limit)
    return page("loadedChunks", "GetLoadedChunks", offset, limit, 1024)
  end,
  -- GetChunkSections(chunkX, chunkZ) takes integer chunk coordinates from GetLoadedChunks, not block coordinates.
  -- Returns up to 256 sections from bottom to top. Each has SectionY, inclusive MinY and MaxY, OnlyAir, HasFluid,
  -- RandomBlockTicks, RandomFluidTicks and sorted Biomes IDs. Tick flags describe eligible content, not actual updates.
  -- Returns nil with "no_world", "unloaded" or "section_limit". Never loads terrain.
  GetChunkSections = function(chunkX, chunkZ)
    for _, v in ipairs({chunkX or false, chunkZ or false}) do
      check(type(v) == "number" and v % 1 == 0 and v >= -1875000 and v < 1875000,
        "GetChunkSections: expected two integer chunk coordinates from -1875000 to 1874999")
    end
    if not native.inGame() then return nil, "no_world" end
    local rows, reason = query("chunkSections")(chunkX, chunkZ)
    if not rows then return nil, reason end
    for _, row in ipairs(rows) do row.Biomes = list(row.Biomes) end
    return list(rows), nil
  end,
  -- GetEntityCollisions(min, max, mover?) returns up to 128 entity boxes that can block the mover (default local player).
  -- Each row has Id, UUID, Type and world-space Vector3 Min and Max. Each query side must span more than 0 and at most
  -- 8 blocks. Pushable mobs need not block movement. Returns nil with "no_world", "unloaded", "unavailable" for a
  -- missing mover or "collision_limit". No terrain is loaded.
  GetEntityCollisions = function(min, max, mover)
    local x, y, z, a, b, c = bounds(min, max, "GetEntityCollisions")
    if mover ~= nil then mover = entityId(mover, "GetEntityCollisions") end
    if not native.inGame() then return nil, "no_world" end
    local hits, reason = query("entityCollisions")(x, y, z, a, b, c, mover)
    return boxes(hits), reason
  end,
  -- GetSimulationDistance() returns the server simulation distance in chunks, or nil outside a world.
  GetSimulationDistance = function()
    if not native.inGame() then return nil end
    return query("simulationDistance")()
  end,
})
I.extend(Services.ItemService, {
  -- GetUseState() returns Hand ("Main" or "Off"), RemainingTicks and CooldownGroup for the item in use.
  -- When idle only RemainingTicks = 0 is present. Returns nil outside a world.
  GetUseState = function()
    if not native.inGame() then return nil end
    return query("useState")()
  end,
})
I.extend(Services.Players, {
  -- GetOnlinePlayers(offset?, limit?) returns client-known profiles and nextOffset, including players outside entity range.
  -- Entries have UUID, Name, Listed, Gamemode, Ping and Order. Start at 0, stop at nil. Limit defaults to 256, maximum 1024.
  -- Returns nil outside a world. Third result "scan_limit" indicates a capped scan at 65536 entries.
  GetOnlinePlayers = function(offset, limit)
    return page("onlinePlayers", "GetOnlinePlayers", offset, limit, 1024)
  end,
})
local menuState, useState, simulation, roster = Signal.new(), Signal.new(), Signal.new(), Signal.new()
observe(menuState, 1, function() return query("menuState")(nil, true) end)
observe(useState, 1, function() return query("useState")() end)
observe(simulation, 20, Services.WorldService.GetSimulationDistance)
observe(roster, 20, function() return query("rosterRevision")() end)
-- OnMenuStateChanged(before, after) compares MenuId, StateId and Carried each tick without fetching Slots.
Services.InventoryService.OnMenuStateChanged = menuState
-- OnUseStateChanged(before, after) compares GetUseState() every tick including remaining time.
Services.ItemService.OnUseStateChanged = useState
-- OnSimulationDistanceChanged(before, after) compares the server simulation distance every 20 ticks.
Services.WorldService.OnSimulationDistanceChanged = simulation
-- OnRosterChanged(before, after) samples membership, listed status and gamemode every 20 ticks.
-- Snapshots contain Count and Revision, with Truncated beyond 65536 profiles. Ping changes alone are ignored.
Services.Players.OnRosterChanged = roster

I.extend(Services.CraftingService, {
  -- GetRecipeBook(offset?, limit?) returns a page of known recipe displays and nextOffset, or nil outside a world.
  -- Start at 0, stop at nil. Limit defaults to 128, maximum 128. Rows include Id, Type, Category, Highlighted,
  -- optional Group and the first available Result item ID, Name and Count. Display IDs belong to the current session.
  -- Third result "scan_limit" marks a capped scan at 65536 entries.
  GetRecipeBook = function(offset, limit)
    return page("recipeBook", "GetRecipeBook", offset, limit, 128)
  end,
  -- GetRecipeDetails(id) returns a known display with optional Station, Width, Height, Duration (ticks), Experience
  -- and Ingredients (one list of item ID alternatives per input, not a grid). Missing Ingredients means unavailable.
  -- Truncated marks more than 32 inputs or 64 alternatives. Returns nil outside a world or nil, "unknown_recipe".
  GetRecipeDetails = function(id)
    check(type(id) == "number" and id % 1 == 0 and id >= 0 and id <= 2147483647,
      "GetRecipeDetails: expected a non-negative display Id from GetRecipeBook")
    if not native.inGame() then return nil end
    return query("recipeDetails")(id)
  end,
  -- GetRecipeBookState() returns Count, Revision and Settings keyed by book type (Open, Filtering), or nil outside a world.
  GetRecipeBookState = function()
    if not native.inGame() then return nil end
    return I.actionSnapshot(query("recipeBookState")())
  end,
})
local bookChanged = Signal.new()
observe(bookChanged, 10, function() return query("recipeBookState")() end)
-- OnRecipeBookChanged(before, after) compares book rebuilds and settings every 10 ticks. Highlight changes alone are ignored.
Services.CraftingService.OnRecipeBookChanged = bookChanged

local function advancementId(id)
  check(type(id) == "string" and (id:match("^[a-z0-9._%-]+:[a-z0-9._/%-]+$") or id:match("^[a-z0-9._/%-]+$")),
    "PlayerService: expected an advancement ID such as minecraft:story/root")
end
I.extend(Services.PlayerService, {
  -- GetAdvancements(offset?, limit?) returns a page of client-known advancements and nextOffset, or nil outside a world.
  -- Rows contain Id, Done, Progress (0-1) and optional Parent, Title and Hidden. Start at 0, stop at nil. Limit 1-128 (default 128).
  -- Third result "scan_limit" marks a capped scan at 65536 entries.
  GetAdvancements = function(offset, limit)
    return page("advancements", "GetAdvancements", offset, limit, 128)
  end,
  -- GetAdvancement(id) adds Description when available, Requirements (all groups, any name per group) and Criteria
  -- keyed by name with Done and optional ObtainedAt (Unix milliseconds). Truncated marks the 128-entry or 256-character name cap.
  -- Returns nil outside a world or nil, "unknown_advancement" if the server has not shared this ID.
  GetAdvancement = function(id)
    advancementId(id)
    if not native.inGame() then return nil end
    return query("advancement")(id, false)
  end,
  -- GetAdvancementChangedSignal(id) returns a signal firing (before, after) every 20 ticks on changes to this advancement.
  -- Snapshots contain Id, Done, Progress and a criterion Revision, or nil for a missing advancement.
  GetAdvancementChangedSignal = function(id)
    advancementId(id)
    local signal = Signal.new()
    observe(signal, 20, function() return query("advancement")(id, true) end)
    return signal
  end,
})

I.extend(Services.ItemService, {
  -- GetMapData(slot?) reads a player slot (1-41, default main hand). Returns Id, Scale, Locked, Revision, Colors,
  -- Palette and Decorations. For x,y from 0 to 127 use Palette[Colors[1 + x + y*128] + 1] for unsigned ARGB.
  -- Up to 256 decorations have Type, Sprite, signed X and Y in half pixels from center, Rotation (0-15), optional Name.
  -- Truncated marks extra decorations. Returns nil outside a world or nil with "not_map" or "unavailable".
  GetMapData = function(slot)
    if slot ~= nil then slot = I.playerSlot(slot, "GetMapData") end
    if not native.inGame() then return nil end
    return query("mapData")(slot, false)
  end,
  -- GetMapChangedSignal(slot?) watches a player slot (default main hand) every 10 ticks, only while connected.
  -- Fires (before, after) with Id, Scale, Locked and Revision for pixels and decorations, or nil for unavailable maps.
  GetMapChangedSignal = function(slot)
    if slot ~= nil then slot = I.playerSlot(slot, "GetMapChangedSignal") end
    local signal = Signal.new()
    observe(signal, 10, function() return query("mapData")(slot, true) end)
    return signal
  end,
})
I.extend(Services.ChatService, {
  -- GetCommandChildren(path?, offset?, limit?) returns child nodes and nextOffset, or nil, "unknown_path".
  -- Start at "" and append node Names separated by spaces, including argument names instead of values.
  -- Each node has Name, Kind (Literal or Argument), Executable, Children, optional Redirect ("" for root),
  -- Examples and optional ArgumentType for arguments. Paths allow 32 nodes. Pages hold 1-128 nodes. Outside a world returns nil.
  GetCommandChildren = function(path, offset, limit)
    if path == nil then path = "" end
    check(type(path) == "string" and #path <= 4096 and not path:find("%c"),
      "GetCommandChildren: expected a command path without control characters")
    return page("commandChildren", "GetCommandChildren", offset, limit, 128, (path:gsub("^/", "", 1)))
  end,
  -- RequestCommandSuggestions(command, timeoutTicks?) completes a /command without running it. The server may see the input.
  -- Waits up to 100 ticks (1-100, at most 5 seconds) for Count and Items as in GetCommandSuggestions(), without a selection.
  -- Returns nil and no_world, chat_open, busy, world_changed, cancelled or timeout when unavailable.
  RequestCommandSuggestions = function(command, timeoutTicks)
    check(type(command) == "string" and command:sub(1,1) == "/" and #command <= 1024 and not command:find("%c"),
      "RequestCommandSuggestions: expected a single /command up to 256 characters")
    if timeoutTicks == nil then timeoutTicks = 100 end
    check(type(timeoutTicks) == "number" and timeoutTicks % 1 == 0 and timeoutTicks >= 1 and timeoutTicks <= 100,
      "RequestCommandSuggestions: expected 1-100 ticks")
    if not native.inGame() then return nil, "no_world" end
    local session = I.session
    local result, reason, ticket = query("commandRequest")(command)
    for i = 1, timeoutTicks do
      if reason ~= "pending" then break end
      waitTicks(1)
      if session ~= I.session or not native.inGame() then
        query("commandPoll")(ticket, true)
        return nil, "world_changed"
      end
      result, reason = query("commandPoll")(ticket, false)
    end
    if reason == "pending" then
      query("commandPoll")(ticket, true)
      return nil, "timeout"
    end
    return result, reason
  end,
  -- GetCommandSuggestions() reads the visible chat popup without sending requests. Returns nil when hidden or outside a world.
  -- Count, Selected, FirstVisible and First describe the full list (one-based). Items starts at First and holds up to 128
  -- suggestions with Text (up to 1024 characters), optional Tooltip (512), Start and End (zero-based UTF-16, end exclusive).
  -- FirstVisible tracks scrolling. First can differ so Items[Selected - First + 1] includes the selection even
  -- when it is off screen. Truncated marks extra entries.
  GetCommandSuggestions = function()
    if not native.inGame() then return nil end
    return query("commandSuggestions")(false)
  end,
})
local suggestionsChanged = Signal.new()
observe(suggestionsChanged, 2, function() return query("commandSuggestions")(true) end)
-- OnCommandSuggestionsChanged(before, after) compares Count, Selected, FirstVisible and popup Revision every two ticks.
-- A hidden popup is nil. Read GetCommandSuggestions() for the actual entries.
Services.ChatService.OnCommandSuggestionsChanged = suggestionsChanged

-- Reject disconnected or stale snapshots before dispatch. Java also checks both object identities on the client thread.
local function submit(source, key, ...)
  if not native.inGame() then return false, "no_world" end
  if rawget(source, "_session") ~= I.session then return false, "world_changed" end
  local level, menu = rawget(source, "_levelToken"), rawget(source, "_menuToken")
  if not level or not menu then return false, "missing_context" end
  return query(key)(level, menu, ...)
end

I.extend(Services.InventoryService, {
  -- SetCrafterSlot(station, slot, enabled) enables or disables an empty slot (1-9) in a Crafter from GetStation().
  -- Returns true for one packet or false with a reason such as menu_changed, world_changed, occupied or unchanged.
  SetCrafterSlot = function(station, slot, enabled)
    check(type(station) == "table" and station.Type == "Crafter" and type(station.Disabled) == "table",
      "SetCrafterSlot: expected a Crafter snapshot from GetStation()")
    check(type(slot) == "number" and slot % 1 == 0 and slot >= 1 and slot <= 9,
      "SetCrafterSlot: expected a slot from 1 to 9")
    check(type(enabled) == "boolean", "SetCrafterSlot: expected enabled to be true or false")
    return submit(station, "crafterSlot", station.MenuId, slot, enabled, station.Disabled[slot])
  end,
  -- GetBundle(slot) reads a one-based menu slot. Returns a bundle with Slot, MenuId, StateId, PlayerSlot (boolean),
  -- optional PlayerSlotIndex, Items (up to 64 stacks), SelectableCount and Selected (1-based, 0 for none).
  -- Returns nil outside a world, or nil with not_bundle, invalid_slot or ghost. Truncated marks additional items.
  GetBundle = function(slot)
    check(type(slot) == "number" and slot % 1 == 0 and slot >= 1 and slot <= 512,
      "GetBundle: expected a menu slot from 1 to 512")
    if not native.inGame() then return nil end
    local bundle, reason = query("bundleInfo")(slot)
    if not bundle then return nil, reason end
    return I.actionSnapshot(bundle)
  end,
  -- SelectBundleItem(bundle, index) selects an entry from GetBundle(), 1 to SelectableCount, or 0 to clear.
  -- Returns true for one packet or false with a reason such as item_changed, state_changed, menu_changed or unchanged.
  SelectBundleItem = function(bundle, index)
    check(type(bundle) == "table" and type(bundle.SelectableCount) == "number" and type(bundle.Slot) == "number",
      "SelectBundleItem: expected a snapshot from GetBundle()")
    check(type(index) == "number" and index % 1 == 0 and index >= 0 and index <= bundle.SelectableCount,
      "SelectBundleItem: expected an index from 1 to SelectableCount, or 0 to clear")
    return submit(bundle, "selectBundle", bundle.MenuId, bundle.StateId, bundle.Slot, index,
      bundle.ComponentHash, bundle.Selected)
  end,
})
I.extend(Services.CraftingService, {
  -- SetRecipeBookSettings(state, kind, open, filtering) uses a GetRecipeBookState() snapshot and two booleans.
  -- Kind is CRAFTING, FURNACE, BLAST_FURNACE or SMOKER. Filtering means only craftable recipes.
  -- Returns true for one packet or false with a reason such as menu_changed, world_changed, state_changed or unchanged.
  SetRecipeBookSettings = function(state, kind, open, filtering)
    check(type(state) == "table" and type(state.Settings) == "table",
      "SetRecipeBookSettings: expected a snapshot from GetRecipeBookState()")
    check(type(kind) == "string", "SetRecipeBookSettings: expected a book type such as CRAFTING")
    kind = kind:upper()
    local previous = state.Settings[kind]
    check(previous and (kind == "CRAFTING" or kind == "FURNACE" or kind == "BLAST_FURNACE" or kind == "SMOKER"),
      "SetRecipeBookSettings: unknown book type")
    check(type(open) == "boolean" and type(filtering) == "boolean",
      "SetRecipeBookSettings: expected open and filtering to be booleans")
    return submit(state, "recipeSettings", kind, open, filtering, previous.Open, previous.Filtering)
  end,
  -- GetRecipeGrid(id) returns a crafting display with Id, Shaped and Slots in display order. Shaped grids include
  -- Width and Height. Slots have Slot, Empty, Choices (item IDs), and one-based Row and Column for shaped grids.
  -- Up to 32 slots and 64 choices each. Truncated marks extra choices. Returns nil outside a world, or nil with
  -- unknown_recipe, not_crafting or grid_limit. Use the display Id from GetRecipeBook().
  GetRecipeGrid = function(id)
    check(type(id) == "number" and id % 1 == 0 and id >= 0 and id <= 2147483647,
      "GetRecipeGrid: expected a non-negative display Id from GetRecipeBook")
    if not native.inGame() then return nil end
    return query("recipeGrid")(id)
  end,
})
I.extend(Services.Blocks, {
  -- PickBlock(block, includeData?) requests the current target's item in Creative. Pass GetTargetBlock() or OnTarget's Block.
  -- includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
  PickBlock = function(block, includeData)
    check(getmetatable(block) == Block and rawget(block, "_levelToken"),
      "PickBlock: expected the block from GetTargetBlock() or OnTarget")
    check(includeData == nil or type(includeData) == "boolean", "PickBlock: expected a boolean includeData")
    return submit(block, "pickBlock", block.X, block.Y, block.Z, block.Id, includeData == true)
  end,
})
I.extend(Services.EntityService, {
  -- PickEntity(entity, includeData?) requests the current target's item in Creative. Pass GetTarget() or OnTarget's Entity.
  -- includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
  PickEntity = function(entity, includeData)
    check(getmetatable(entity) == Entity and rawget(entity, "_levelToken"),
      "PickEntity: expected the entity from GetTarget() or OnTarget")
    check(includeData == nil or type(includeData) == "boolean", "PickEntity: expected a boolean includeData")
    return submit(entity, "pickEntity", entity.Id, entity.UUID, includeData == true)
  end,
  -- GetLastDamageSource(entity, maxAgeTicks?) returns the client's last known source within 0-1200 ticks (default 40).
  -- Includes Source="Client", EntityId and optional DamageType, CauseId (attacker), DirectId (e.g. arrow) and Position.
  -- Local damage may be predicted. Returns nil outside a world, for missing entities or if no recent source is known.
  GetLastDamageSource = function(entity, maxAgeTicks)
    if maxAgeTicks == nil then maxAgeTicks = 40 end
    check(type(maxAgeTicks) == "number" and maxAgeTicks % 1 == 0 and maxAgeTicks >= 0 and maxAgeTicks <= 1200,
      "GetLastDamageSource: expected maxAgeTicks from 0 to 1200")
    if not native.inGame() then return nil end
    return vecify(query("lastDamageSource")(entityId(entity, "GetLastDamageSource"), maxAgeTicks))
  end,
  -- GetAttributeIndex(offset?, limit?) returns Id, UUID, Type and Attributes keyed by ID with Base and Value.
  -- Scans 1-32 loaded entities (default 32) from offset 0 and returns visible living rows, nextOffset and optional scan_limit.
  -- Truncated marks more than 64 attributes or 1024 registry candidates. Use GetAttributes for modifiers.
  -- Client values may include local changes. Returns nil outside a world. Empty pages may still have a nextOffset.
  GetAttributeIndex = function(offset, limit)
    return page("attributeIndex", "GetAttributeIndex", offset, limit, 32)
  end,
  -- GetAttributeModifierIndex(offset?, limit?) returns visible living entities with Id, UUID, Type and Modifiers.
  -- Each modifier has Attribute, Id, Amount and Operation. Only client-known, synchronized attributes are included.
  -- Scans 1-32 loaded entities (default 32) from offset 0. Follow nextOffset even on empty pages until nil.
  -- Truncated marks incomplete rows (64 modifiers or 1024 attributes). Third result "scan_limit" at 65536.
  -- Returns nil outside a world. Use GetAttributeIndex for the corresponding base and computed values.
  GetAttributeModifierIndex = function(offset, limit)
    local rows, cursor, reason = page("modifierIndex", "GetAttributeModifierIndex", offset, limit, 32)
    if rows then for _, row in ipairs(rows) do row.Modifiers = list(row.Modifiers) end end
    return rows, cursor, reason
  end,
  -- GetEffectIndex(offset?, limit?) returns Id, UUID, Type and Effects as in EffectService.GetEffects().
  -- Scans 1-32 loaded entities (default 32) from offset 0 and returns visible living rows, nextOffset and optional scan_limit.
  -- Only client-known effects are included. Truncated marks more than 64 per entity. Returns nil outside a world.
  GetEffectIndex = function(offset, limit)
    local rows, cursor, reason = page("effectIndex", "GetEffectIndex", offset, limit, 32)
    if rows then
      for _, row in ipairs(rows) do
        for i, effect in ipairs(row.Effects) do row.Effects[i] = effectObj(effect) end
        row.Effects = list(row.Effects)
      end
    end
    return rows, cursor, reason
  end,
  -- GetEquipmentIndex(offset?, limit?) returns a page of loaded living entities visible to the player and nextOffset.
  -- Scans 1-128 entities (default 128), excluding invisible entities without testing walls. Empty pages may have a nextOffset.
  -- Each row has Id, UUID, Type and Equipment keyed like GetState(). Start at 0, stop at nil. Returns nil outside a world.
  GetEquipmentIndex = function(offset, limit)
    return page("equipmentIndex", "GetEquipmentIndex", offset, limit, 128)
  end,
})
I.extend(Services.ItemService, {
  -- GetActiveCooldowns(offset?, limit?) returns active CooldownGroup, DurationTicks, RemainingTicks and Fraction (0-1)
  -- for each group, including those absent from inventory, and nextOffset. Limit 1-256 (default 256).
  -- Start at 0, stop at nil. Third result scan_limit marks 65536 scanned entries. Returns nil outside a world.
  GetActiveCooldowns = function(offset, limit)
    return page("activeCooldowns", "GetActiveCooldowns", offset, limit, 256)
  end,
})
I.extend(Services.WorldService, {
  -- GetHeights(x, z, width, depth) reads a rectangle from its minimum block coordinates. Each side is 1-32 blocks.
  -- Returns a list ordered by Z then X. Each row has X, Z, Loaded and available SurfaceY, MotionY, MotionNoLeavesY
  -- as in GetColumn(). Missing terrain has Loaded=false. Never loads terrain. Returns nil outside a world.
  GetHeights = function(x, z, width, depth)
    x, z = floor(coordinate(x, "GetHeights")), floor(coordinate(z, "GetHeights"))
    check(type(width) == "number" and width % 1 == 0 and width >= 1 and width <= 32
      and type(depth) == "number" and depth % 1 == 0 and depth >= 1 and depth <= 32,
      "GetHeights: expected integer width and depth from 1 to 32")
    check(x >= -30000000 and z >= -30000000 and x + width <= 30000000 and z + depth <= 30000000,
      "GetHeights: rectangle outside block coordinate limits")
    if not native.inGame() then return nil end
    return list(query("areaHeights")(x, z, width, depth))
  end,
  -- GetRespawnPoint() returns the client world's default spawn with Dimension, Position, X, Y, Z, Yaw and Pitch.
  -- A personal bed or anchor and the actual next spawn location can differ. Returns nil when unavailable.
  GetRespawnPoint = function()
    if not native.inGame() then return nil end
    local point = query("respawnPoint")()
    if point then point.Position = Vector3.new(point.X, point.Y, point.Z) end
    return point
  end,
  -- GetTickState() returns TickRate, Frozen, RunsNormally and StepsRemaining, or nil outside a world.
  -- RunsNormally is the client's current simulation decision. It can be true during a step while Frozen is true.
  GetTickState = function()
    if not native.inGame() then return nil end
    return query("tickState")()
  end,
  -- GetTickRate() returns the server's configured ticks per second, or nil outside a world. This is not a measured TPS.
  GetTickRate = function()
    if not native.inGame() then return nil end
    return query("tickRate")()
  end,
})
-- OnRespawnPointChanged(before, after) compares the client world's default spawn every ten ticks.
Services.WorldService.OnRespawnPointChanged = Signal.new()
observe(Services.WorldService.OnRespawnPointChanged, 10, Services.WorldService.GetRespawnPoint)
-- OnTickStateChanged(before, after) compares GetTickState each client tick, including individual steps.
Services.WorldService.OnTickStateChanged = Signal.new()
observe(Services.WorldService.OnTickStateChanged, 1, function() return query("tickState")() end)
local tickRateChanged = Signal.new()
observe(tickRateChanged, 10, Services.WorldService.GetTickRate)
-- OnTickRateChanged(before, after) compares the configured tick rate every ten ticks while subscribed.
Services.WorldService.OnTickRateChanged = tickRateChanged

-- Read only the small fields needed by these signals. Never invoke user code inside the synchronous packet hook.
-- A separate bounded queue per signal avoids sharing a capture filter or enabling packet recording.
local function incoming(signal, handlers, limit, batch)
  local hooks, clock, pending
  I.signalGroup({signal}, function()
    hooks = {}
    local function receive(packet, read)
      if not native.inGame() then return end
      if not pending or pending.session ~= I.session then pending = {session=I.session, items={}} end
      if #pending.items >= limit then pending.truncated = true return end
      read(packet, pending, limit)
    end
    for class, handler in pairs(handlers) do
      local hook = Services.HookService.HookPacket(class, function(packet) receive(packet, handler) end, "in")
      I.serviceHooks[hook.Id] = true
      hooks[#hooks+1] = hook
    end
    clock = connect("tick", function()
      local data = pending
      pending = nil
      if not data or data.session ~= I.session or #data.items == 0 or not native.inGame() then return end
      if batch then
        signal:Fire({Source="Incoming", Positions=list(data.items), Truncated=data.truncated == true, Tick=ticks()})
      else
        local current = clock
        for _, row in ipairs(data.items) do
          if clock ~= current then break end
          row.Source, row.Truncated = "Incoming", data.truncated == true
          signal:Fire(row)
        end
      end
    end)
  end, function()
    if clock then clock.disconnect() end
    for _, hook in ipairs(hooks) do hook:Unhook() end
    clock, hooks, pending = nil, nil, nil
  end)
end

-- OnHurtPacket(event) reports incoming damage notices at the next client tick. EntityId is the victim.
-- DamageType, optional CauseId (attacker), DirectId (e.g. arrow) and Position come from the packet.
-- Source="Incoming" describes a server notice before any later hook edits. It does not confirm health loss.
-- Truncated marks more than 256 notices in a tick. Uses HookService while subscribed.
Services.EntityService.OnHurtPacket = Signal.new()
incoming(Services.EntityService.OnHurtPacket, {
  ClientboundDamageEventPacket = function(packet, data)
    local cause, direct = packet:Get("sourceCauseId"), packet:Get("sourceDirectId")
    data.items[#data.items+1] = {EntityId=packet:Get("entityId"), DamageType=packet:Get("sourceType"),
      CauseId=cause ~= -1 and cause or nil, DirectId=direct ~= -1 and direct or nil, Position=packet:Get("sourcePosition")}
  end,
}, 256)

-- OnItemPickup(event) reports incoming pickup notices at the next tick with ItemEntityId, CollectorId and Count.
-- Source="Incoming" describes the pickup packet, including XP orbs. Read inventory separately to verify a slot change.
-- Truncated marks more than 256 notices in a tick. Uses HookService while subscribed.
Services.EntityService.OnItemPickup = Signal.new()
incoming(Services.EntityService.OnItemPickup, {
  ClientboundTakeItemEntityPacket = function(packet, data)
    data.items[#data.items+1] = {ItemEntityId=packet:Get("itemId"), CollectorId=packet:Get("playerId"), Count=packet:Get("amount")}
  end,
}, 256)

-- OnBlockUpdates(batch) reports single and section block update positions together on the next client Tick.
-- Positions holds up to 512 Vector3 values in packet order, including repeats. Truncated marks overflow.
-- Source="Incoming" excludes client predictions and full chunk loads. A later hook can change or cancel an update.
-- Uses HookService while subscribed. Read the current block separately to see what the client applied.
Services.Blocks.OnBlockUpdates = Signal.new()
incoming(Services.Blocks.OnBlockUpdates, {
  ClientboundBlockUpdatePacket = function(packet, data)
    data.items[#data.items+1] = packet:Get("pos")
  end,
  ClientboundSectionBlocksUpdatePacket = function(packet, data, limit)
    local origin = packet:Get("sectionPos")
    if type(origin) ~= "table" or not origin.x or not origin.y or not origin.z then return end
    local x, y, z = origin.x*16, origin.y*16, origin.z*16
    for _, packed in ipairs(packet:Get("positions")) do
      if #data.items >= limit or type(packed) ~= "number" then data.truncated = true break end
      -- SectionPos packs local X, Z and Y into three four-bit fields.
      data.items[#data.items+1] = Vector3.new(x + floor(packed/256)%16, y + packed%16, z + floor(packed/16)%16)
    end
  end,
}, 512, true)

-- Keep one baseline per script and signal, releasing it on the last Disconnect or Once.
local function watchChanges(signal, key, interval, each)
  local function release()
    query(key)(true)
  end
  I.poll({signal}, interval, function()
    local session
    return function()
      local online = native.inGame()
      if session ~= nil and (session ~= I.session or not online) then
        release()
        session = nil
      end
      if not online then return end
      session = I.session
      local changes = query(key)(false)
      if not changes then return end
      if each then
        for _, entry in ipairs(changes) do signal:Fire(entry) end
      else
        signal:Fire(changes)
      end
    end
  end, true, release)
end
-- OnMessageDeleted(message) fires when a signed chat line becomes a deletion marker (checked every two ticks).
-- Id is the Base64 signature, Text is the original line (up to 1024 characters), AddedTick is its HUD tick.
-- Only the newest 1000 lines are tracked. Clearing or trimming chat does not count as deletion.
Services.ChatService.OnMessageDeleted = Signal.new()
watchChanges(Services.ChatService.OnMessageDeleted, "chatDeletions", 2, true)
-- OnAdvancementsChanged(changes) reports Added, Updated (progress replaced) and Removed advancement IDs every 10 ticks.
-- Truncated marks more than 256 changes or a scan beyond 65536 rows. Use GetAdvancement(id) for criteria.
Services.PlayerService.OnAdvancementsChanged = Signal.new()
watchChanges(Services.PlayerService.OnAdvancementsChanged, "advancementChanges", 10)
-- OnRecipesChanged(changes) reports Added, Updated and Removed display IDs after book rebuilds, checked every 10 ticks.
-- Truncated marks more than 256 changes or a scan beyond 65536 rows. For settings use OnRecipeBookChanged.
Services.CraftingService.OnRecipesChanged = Signal.new()
watchChanges(Services.CraftingService.OnRecipesChanged, "recipeChanges", 10)

-- Check identifiers before passing them to a registry lookup.
local function catalogId(id)
  check(type(id) == "string" and #id <= 1024 and (id:match("^[a-z0-9._%-]+:[a-z0-9._/%-]+$") or id:match("^[a-z0-9._/%-]+$")),
    "Registry: expected an ID such as minecraft:item")
  return id
end
I.extend(Services.WorldService, {
  -- GetRegistries(offset?, limit?) returns client registry IDs and nextOffset, or nil outside a world.
  -- Offset starts at zero. Pages hold 1-256 IDs and the third result is "scan_limit" at 65536 rows.
  GetRegistries = function(offset, limit)
    return page("registries", "GetRegistries", offset, limit, 256)
  end,
  -- GetRegistryEntries(registry, offset?, limit?) returns up to 256 entry IDs and nextOffset.
  -- Returns nil outside a world or nil, "unknown_registry". The third result is "scan_limit" at 65536 rows.
  GetRegistryEntries = function(registry, offset, limit)
    return page("registryEntries", "GetRegistryEntries", offset, limit, 256, catalogId(registry))
  end,
  -- GetRegistryTags(registry, offset?, limit?) returns up to 256 tag IDs without # and nextOffset.
  -- Returns nil outside a world or nil, "unknown_registry". The third result is "scan_limit" at 65536 rows.
  GetRegistryTags = function(registry, offset, limit)
    return page("registryTagNames", "GetRegistryTags", offset, limit, 256, catalogId(registry))
  end,
  -- GetRegistryTagMembers(registry, tag, offset?, limit?) returns up to 256 entry IDs and nextOffset. A leading # is optional.
  -- Returns nil outside a world or nil and unknown_registry or unknown_tag. The third result is "scan_limit" at 65536 rows.
  GetRegistryTagMembers = function(registry, tag, offset, limit)
    if type(tag) == "string" then tag = tag:gsub("^#", "", 1) end
    return page("registryTagPage", "GetRegistryTagMembers", offset, limit, 256, catalogId(registry), catalogId(tag))
  end,
})
I.extend(Services.GameService, {
  -- GetDisconnectReason() returns the visible disconnect screen's reason (up to 4096 characters), otherwise nil.
  -- To observe disconnects as they happen, connect to ServerService.ConnectionChanged and read info.Reason.
  GetDisconnectReason = function()
    return query("disconnectReason")()
  end,
})

-- Use a stable UUID across despawns. The current entity ID can be reused by an unrelated entity.
local function targetUUID(target)
  if target == Services.Players.LocalPlayer then
    check(native.inGame(), "EntityService: join a world before reading LocalPlayer")
    target = native.playerInfo().uuid
  elseif type(target) == "table" then
    target = target.UUID
  end
  check(type(target) == "string" and #target == 36 and target:match("^%x%x%x%x%x%x%x%x%-%x%x%x%x%-%x%x%x%x%-%x%x%x%x%-%x+$"),
    "EntityService: expected an Entity or a UUID in 8-4-4-4-12 format")
  return target
end

I.extend(Services.EntityService, {
  -- GetVariants(entity) accepts an Entity or numeric ID and returns variant components by ID, or nil if unloaded.
  -- The available keys depend on the type of entity. Each value is a registry ID or a variant name.
  GetVariants = function(entity)
    local details = Services.EntityService.GetDetails(entity)
    return details and details.Variants
  end,
  -- GetState(entityOrUUID) returns Id, UUID, Pose, Alive, Vehicle and Passengers (UUIDs), or nil if unloaded.
  -- Living entities also include Health, Absorption, Effects (levels) and Equipment (Id, Count, Damage, ComponentHash).
  GetState = function(entityOrUUID)
    if not native.inGame() then return nil end
    return query("entityState")(targetUUID(entityOrUUID))
  end,
  -- GetStateChangedSignal(entityOrUUID, intervalTicks?) returns a Signal for changes to GetState, every 5 ticks by default.
  -- Connect(function(before, after) ... end). Either snapshot may be nil when the entity enters or leaves range.
  -- LocalPlayer can be observed from the main menu. Its UUID is resolved again in each new session.
  GetStateChangedSignal = function(entityOrUUID, intervalTicks)
    local uuid, session
    if entityOrUUID ~= Services.Players.LocalPlayer then uuid = targetUUID(entityOrUUID) end
    local interval = intervalTicks == nil and 5 or intervalTicks
    check(type(interval) == "number" and interval % 1 == 0 and interval >= 1,
      "GetStateChangedSignal: expected a positive integer interval")
    local read = query("entityState")
    local signal = Signal.new()
    observe(signal, interval, function()
      if entityOrUUID == Services.Players.LocalPlayer and session ~= I.session then
        uuid, session = targetUUID(entityOrUUID), I.session
      end
      return read(uuid)
    end)
    return signal
  end,
})

-- Return sorted registry IDs, preserving native no_world, unknown_id and unknown_tag results.
local function registry(key, kind, value)
  check(kind ~= nil, "Registry kind: expected Block, Item, Fluid or Entity")
  kind = choice(kind, { "Block", "Item", "Fluid", "Entity" }, "Registry kind")
  if kind == "Entity" and type(value) == "table" and not I.isEnumItem(value) and value.Type then value = value.Type end
  local id = idOf(value, key)
  check(type(id) == "string" and id ~= "", "Registry: expected a non-empty ID")
  if not native.inGame() then return nil, "no_world" end
  local values, reason = query(key)(kind, id)
  if not values then return nil, reason end
  return list(values)
end

I.extend(Services.WorldService, {
  -- GetTags(kind, id) returns sorted tag IDs for a Block, Item, Fluid or Entity ID, object or Enum.
  -- Returns nil and "unknown_id" or "no_world" when unavailable. Example: GetTags("Item", "minecraft:oak_log").
  GetTags = function(kind, id) return registry("registryTags", kind, id) end,
  -- GetTagMembers(kind, tag) returns sorted Block, Item, Fluid or Entity IDs, or nil and "unknown_tag" or "no_world".
  -- The leading # is optional. Example: GetTagMembers("Block", "#minecraft:logs").
  GetTagMembers = function(kind, tag) return registry("registryMembers", kind, tag) end,
})

do
  local watches, clock = {}
  -- Sample each live player slot once per tick. Each signal keeps its own baseline and listener lifetime.
  local function pollCooldowns()
    local snapshot = table.clone(watches)
    if not native.inGame() then
      for _, watch in ipairs(snapshot) do watch.session, watch.value = nil, nil end
      return
    end
    local samples = {}
    for _, watch in ipairs(snapshot) do
      -- A previous callback can disconnect or replace a later subscription in this snapshot.
      if watch.signal then
        local index = watch.index
        if samples[index] == nil then samples[index] = native.itemCooldown(index) end
        local value = samples[index]
        if watch.session == I.session and watch.value ~= value then
          watch.signal:Fire(watch.value, value)
        end
        watch.value, watch.session = value, I.session
      end
    end
  end

  -- Register an independent cooldown signal for index and unsubscribe the clock when the last signal goes idle.
  function I.watchCooldown(signal, index)
    local watch
    signal.onActive = function()
      local value
      if native.inGame() then value = native.itemCooldown(index) end
      watch = {signal=signal, index=index, value=value, session=value ~= nil and I.session or nil}
      watches[#watches+1] = watch
      if not clock then clock = connect("tick", pollCooldowns, 1, ticks()+1) end
    end
    signal.onIdle = function()
      if not watch then return end
      table.remove(watches, table.find(watches, watch))
      watch.signal = nil
      watch = nil
      if #watches == 0 then clock.disconnect() clock = nil end
    end
  end
end

I.extend(Services.ItemService, {
  -- GetComponents(slot) returns effective component values by ID and a list of unavailable IDs.
  -- Accepts a player Item or slot 1-41. Returns nil for an empty slot or outside a world.
  GetComponents = function(slot)
    local i = I.playerSlot(slot, "GetComponents")
    if not native.inGame() then return nil end
    local data, unavailable = query("itemComponents")(i)
    if not data then return nil end
    return data, list(unavailable)
  end,
  -- CompareSlots(a, b) returns three booleans: same item type, same type and components, same stack including count.
  -- Use player Items or slots 1-41. Returns nil outside a world.
  CompareSlots = function(a, b)
    local first, second = I.playerSlot(a, "CompareSlots"), I.playerSlot(b, "CompareSlots")
    if not native.inGame() then return nil end
    return query("itemCompare")(first, second)
  end,
  -- GetCooldownChangedSignal(slot) returns a Signal for one player slot (1-41). Receives before, after fractions (0-1)
  -- each tick the value changes, including when a different stack replaces the item.
  GetCooldownChangedSignal = function(slot)
    local index = I.playerSlot(slot, "GetCooldownChangedSignal")
    local signal = Signal.new()
    I.watchCooldown(signal, index)
    return signal
  end,
})

-- Reject stale station data before any packet, including a menu ID reused after a reconnect.
local function currentMenu(station, kind)
  check(type(station) == "table" and type(station.MenuId) == "number" and type(station.Type) == "string",
    "InventoryService: expected a snapshot from GetStation()")
  check(station.Type == kind, "InventoryService: expected an open " .. kind)
  if not native.inGame() or station._session ~= I.session then return false end
  local menu = native.containerInfo()
  return not menu.ghost and menu.id == station.MenuId
end

I.extend(Services.InventoryService, {
  -- GetStation() returns a snapshot with Type, MenuId and visible station data, or nil when no supported menu is open.
  -- Furnace: Progress, FuelRemaining, Lit. BrewingStand: Ticks, TotalTicks, Fuel. Smithing: RecipeError. Anvil: Cost.
  -- Stonecutter and Loom: Choices, Selected (0 for none). Beacon: Levels, Payment, Primary, Secondary.
  -- CartographyTable has Map, Additional and Result stacks. Crafter has Powered, Grid, Disabled (slots 1-9) and Result.
  -- Lectern: Page, PageCount, Text, Title, Author. Input and Result stacks are included where available.
  GetStation = function()
    -- A lectern has a real menu but its book screen need not be an AbstractContainerScreen.
    if not native.inGame() or native.containerInfo().ghost then return nil end
    local data = query("stationInfo")()
    if not data and native.stationExtra then data = native.stationExtra() end
    if data and data.Type == "Crafter" then return I.actionSnapshot(data) end
    if data then data._session = I.session end
    return data
  end,
  -- ChooseStationOption(station, index) selects a one-based entry in a Loom or Stonecutter snapshot from GetStation().
  -- Returns true when sent or false and a reason if the menu changed or the selection failed.
  ChooseStationOption = function(station, index)
    check(type(station) == "table" and (station.Type == "Stonecutter" or station.Type == "Loom"),
      "ChooseStationOption: expected a Stonecutter or Loom from GetStation()")
    if not currentMenu(station, station.Type) then return false, "menu_changed" end
    check(type(station.Choices) == "table" and type(index) == "number" and index % 1 == 0 and index >= 1 and index <= #station.Choices,
      "ChooseStationOption: expected a visible choice starting at 1")
    local current = query("stationInfo")()
    if not current or current.Type ~= station.Type or current.MenuId ~= station.MenuId
      or not same(current.Choices[index], station.Choices[index]) then return false, "choice_changed" end
    return query("stationChoose")(station.MenuId, station.Type, index)
  end,
  -- RenameAnvilItem(station, name) submits a plain name to the Anvil from GetStation(). Returns true or false and a reason.
  RenameAnvilItem = function(station, name)
    check(type(name) == "string", "RenameAnvilItem: expected a plain text name")
    if not currentMenu(station, "Anvil") then return false, "menu_changed" end
    return query("stationRename")(station.MenuId, name)
  end,
  -- SetBeaconEffects(station, primary, secondary?) submits effect IDs or Enums using the open Beacon's payment.
  -- Pass a snapshot from GetStation(). Returns true when sent, or false and a reason.
  SetBeaconEffects = function(station, primary, secondary)
    if not currentMenu(station, "Beacon") then return false, "menu_changed" end
    local first = idOf(primary, "SetBeaconEffects primary")
    if secondary ~= nil then secondary = idOf(secondary, "SetBeaconEffects secondary") end
    return query("stationBeacon")(station.MenuId, first, secondary)
  end,
  -- SetLecternPage(station, page) requests a one-based page of the Lectern from GetStation(). Returns true or false and a reason.
  SetLecternPage = function(station, page)
    if not currentMenu(station, "Lectern") then return false, "menu_changed" end
    check(type(station.PageCount) == "number" and type(page) == "number" and page % 1 == 0 and page >= 1 and page <= station.PageCount,
      "SetLecternPage: expected a visible page starting at 1")
    return query("lecternPage")(station.MenuId, page)
  end,
})

I.extend(Services.Blocks, {
  -- GetBlockEntity(pos) returns Type and visible sign, banner, lectern, head or bell data at a block.
  -- Sign Front and Back include Lines, Color and Glowing. Returns nil and "none", "unloaded" or "no_world" if absent.
  GetBlockEntity = function(pos)
    local x, y, z = position(pos, "GetBlockEntity", true)
    if not native.inGame() then return nil, "no_world" end
    return query("blockEntityAt")(x, y, z)
  end,
  -- GetBlockEntityChangedSignal(pos) returns a Signal for GetBlockEntity snapshots at a fixed block.
  -- Receives before and after every two ticks when data changes, including nil on unload or removal.
  GetBlockEntityChangedSignal = function(pos)
    local x, y, z = position(pos, "GetBlockEntityChangedSignal", true)
    local signal, read = Signal.new(), query("blockEntityAt")
    observe(signal, 2, function() return read(x, y, z) end)
    return signal
  end,
  -- GetSignEditor() returns Position, Side, four Lines and MaxWidth for the active sign editor, or nil.
  GetSignEditor = function()
    if not native.inGame() then return nil end
    local editor = query("signEditor")()
    if editor then
      editor.Position = Vector3.new(editor.X, editor.Y, editor.Z)
      editor._session = I.session
    end
    return editor
  end,
  -- SubmitSign(editor, lines?) submits four plain strings to the matching open editor and closes it.
  -- Defaults to editor.Lines from GetSignEditor(). Returns true when sent or false and a reason.
  SubmitSign = function(editor, lines)
    check(type(editor) == "table" and (editor.Side == "Front" or editor.Side == "Back"),
      "SubmitSign: expected a snapshot from GetSignEditor()")
    if not native.inGame() or editor._session ~= I.session then return false, "editor_changed" end
    if lines == nil then lines = editor.Lines end
    check(type(lines) == "table" and #lines == 4, "SubmitSign: expected four sign lines")
    for i = 1, 4 do
      check(type(lines[i]) == "string" and not lines[i]:find("%c"), "SubmitSign: expected plain text on line " .. i)
    end
    local x, y, z = position(editor, "SubmitSign", true)
    return query("signSubmit")(x, y, z, editor.Side, lines[1], lines[2], lines[3], lines[4])
  end,
})

local menuChanged, stationChanged, editorChanged, borderChanged = Signal.new(), Signal.new(), Signal.new(), Signal.new()
observe(menuChanged, 1, function()
  local menu = I.containerSnapshot()
  if not menu.IsPlayerInventory or native.invIsOpen() or menu.Ghost then return menu end
end)
observe(stationChanged, 4, InventoryService.GetStation)
observe(editorChanged, 2, Services.Blocks.GetSignEditor)
observe(borderChanged, 5, function()
  local bounds = Services.WorldService.GetBounds()
  return bounds and bounds.Border
end)
-- OnContainerChanged(before, after) compares open menu snapshots every tick. Closed menus are nil.
Services.InventoryService.OnContainerChanged = menuChanged
-- OnStationChanged(before, after) compares GetStation() every four ticks, including opening and closing (nil).
Services.InventoryService.OnStationChanged = stationChanged
-- OnSignEditorChanged(before, after) compares GetSignEditor() every two ticks, including opening and closing (nil).
Services.Blocks.OnSignEditorChanged = editorChanged
-- OnBorderChanged(before, after) compares GetBounds().Border every five ticks, including movement and resizing.
Services.WorldService.OnBorderChanged = borderChanged

I.extend(Services.WorldService, {
  -- GetPrecipitationChangedSignal(pos) returns a Signal for Rain, Thunder and Precipitation changes at a fixed block.
  -- Receives before and after snapshots every five ticks when changed. An unloaded block gives nil.
  GetPrecipitationChangedSignal = function(pos)
    local x, y, z = position(pos, "GetPrecipitationChangedSignal", true)
    local signal, read = Signal.new(), query("weatherAt")
    observe(signal, 5, function()
      local w = read(x, y, z)
      if w then return { Rain = w.Rain, Thunder = w.Thunder, Precipitation = w.Precipitation } end
    end)
    return signal
  end,
  -- GetWeatherAt(pos) returns local Precipitation, BiomePrecipitation, BaseTemperature, Rain and Thunder,
  -- Grass/Foliage/Water RGB integers, Sky/Fog/WaterFog RGB tables, SunAngle, MoonAngle, Clock, OverworldClock
  -- and GameTime. Returns nil outside the world or for an unloaded block.
  GetWeatherAt = function(pos)
    local x, y, z = position(pos, "GetWeatherAt", true)
    if not native.inGame() then return nil end
    return query("weatherAt")(x, y, z)
  end,
})

I.extend(Services.CameraService, {
  -- GetMatrices() returns Position and column-major Rotation and ViewProjection arrays, or nil without a camera.
  GetMatrices = function()
    if not native.inGame() then return nil end
    local data = query("cameraMatrices")()
    if data then data.Position = Vector3.new(data.X, data.Y, data.Z) end
    return data
  end,
  -- ScreenRay(uiX, uiY) returns world origin and unit direction as two Vector3 values, or nil without a ray.
  ScreenRay = function(uiX, uiY)
    coordinate(uiX, "ScreenRay")
    coordinate(uiY, "ScreenRay")
    if not native.inGame() then return nil end
    local x, y, z, dx, dy, dz = query("screenRay")(uiX, uiY)
    if x then return Vector3.new(x, y, z), Vector3.new(dx, dy, dz) end
    return nil
  end,
})

I.extend(Services.RunService, {
  -- GetDroppedEventCount() returns the number of events lost to this execution's full event queue.
  GetDroppedEventCount = function() return query("eventsDropped")() end,
})

I.extend(Services.NotificationService, {
  -- Narrate(text) queues up to 512 characters with the system narrator. Returns false if disabled or blank.
  Narrate = function(text)
    check(type(text) == "string", "Narrate: expected a string")
    return query("narrateUi")(text)
  end,
})

-- @field LocalEffect.Handle (number): this sound or particle's ID. Stays available after Remove for OnEnded comparisons.
local LocalEffect = {}
LocalEffect.__index = function(self, key) return bound(self, LocalEffect[key]) end
-- Remove() stops this local sound or particle. Returns false if it has already ended or been removed.
function LocalEffect:Remove()
  if not self._handle then return false end
  local removed = query("effectRemove")(self._handle)
  self._handle = nil
  return removed
end
-- Convert an owned native handle to a LocalEffect or pass through the creation error.
local function localEffect(handle, reason)
  if not handle then return nil, reason end
  return setmetatable({ _handle = handle, Handle = handle }, LocalEffect)
end

I.extend(Services.RunService, {
  -- GetScriptProfile() returns Name, Execution, Status, Enabled, MemoryKiB, EventsDropped and Callbacks even in menus.
  -- With profiling enabled (Shift+F5), callback rows have Callback, Resumes, TotalMs, MeanMs and MaxMs.
  -- Timings include nested calls and exclude waits and debugger pauses. Memory covers this Lua state.
  GetScriptProfile = function()
    return query("scriptProfile")()
  end,
})

local function soundOptions(volume, pitch, loop, caller)
  check(volume == nil or (type(volume) == "number" and volume >= 0 and volume <= 4), caller .. ": expected volume from 0 to 4")
  check(pitch == nil or (type(pitch) == "number" and pitch >= 0.5 and pitch <= 2), caller .. ": expected pitch from 0.5 to 2")
  check(loop == nil or type(loop) == "boolean", caller .. ": expected a boolean loop flag")
  return volume or 1, pitch or 1, loop or false
end

I.extend(Services.SoundService, {
  -- PlayAt(sound, pos, volume?=1, pitch?=1, loop?=false) returns a local positional LocalEffect or nil and a reason.
  -- Volume is 0 to 4, pitch is 0.5 to 2. Call effect:Remove() to stop playback early. Clear stops owned effects.
  PlayAt = function(sound, pos, volume, pitch, loop)
    local id = idOf(sound, "sound")
    local x, y, z = position(pos, "PlayAt")
    volume, pitch, loop = soundOptions(volume, pitch, loop, "PlayAt")
    if not native.inGame() then return nil, "no_world" end
    return localEffect(query("playSoundAt")(id, x, y, z, volume, pitch, loop))
  end,
  -- PlayOn(sound, entity, volume?=1, pitch?=1, loop?=false) follows an Entity, LocalPlayer or numeric entity ID.
  -- Volume is 0 to 4, pitch is 0.5 to 2. Returns a LocalEffect or nil with no_world, no_entity, unknown_sound or not_started.
  PlayOn = function(sound, entity, volume, pitch, loop)
    if not native.inGame() then return nil, "no_world" end
    local id = entityId(entity, "PlayOn")
    volume, pitch, loop = soundOptions(volume, pitch, loop, "PlayOn")
    return localEffect(query("playSoundOn")(idOf(sound, "sound"), id, volume, pitch, loop))
  end,
})
local ended = Signal.new()
connect("localsoundend", function(handle, reason) ended:Fire(handle, reason) end)
-- OnEnded(handle, reason) fires for this execution's PlayAt and PlayOn sounds. Compare handle to effect.Handle.
-- Reason is finished, removed, entity_removed or world_changed.
Services.SoundService.OnEnded = ended

local function particleColor(value, key)
  if value == nil then return nil end
  if type(value) == "table" then
    for _, channel in ipairs({"R", "G", "B"}) do
      local v = value[channel]
      check(type(v) == "number" and v >= 0 and v <= 1, "SpawnParticle: expected " .. key .. " to be a Color3")
    end
    return color3int(value)
  end
  check(type(value) == "number" and value % 1 == 0 and value >= 0 and value <= 0xFFFFFF,
    "SpawnParticle: expected " .. key .. " to be a Color3 or RGB integer")
  return value
end

I.extend(Services.RenderService, {
  -- SpawnParticle(id, pos, velocity?, opts?) returns a local particle as a LocalEffect or nil and a reason.
  -- Velocity defaults to zero with each axis in [-16, 16]. Options include Color and TargetColor (Color3 or RGB),
  -- Scale (0.01-4) and Block (ID, Block or Enum). Use TargetColor for dust_color_transition and Block for block particles.
  -- Use effect:Remove() or Clear to remove it early.
  SpawnParticle = function(id, pos, velocity, opts)
    id = idOf(id, "particle")
    local x, y, z = position(pos, "SpawnParticle")
    local dx, dy, dz = 0, 0, 0
    if velocity ~= nil then
      dx, dy, dz = position(velocity, "SpawnParticle")
      check(max(math.abs(dx), math.abs(dy), math.abs(dz)) <= 16, "SpawnParticle: expected velocity from -16 to 16 per axis")
    end
    if not native.inGame() then return nil, "no_world" end
    if opts == nil then return localEffect(query("simpleParticle")(id, x, y, z, dx, dy, dz)) end
    check(type(opts) == "table", "SpawnParticle: expected an options table")
    for key in pairs(opts) do
      check(key == "Color" or key == "TargetColor" or key == "Scale" or key == "Block",
        "SpawnParticle: unknown option " .. tostring(key))
    end
    local scale = opts.Scale
    check(scale == nil or (type(scale) == "number" and scale >= 0.01 and scale <= 4),
      "SpawnParticle: expected Scale from 0.01 to 4")
    local block
    if opts.Block ~= nil then block = idOf(opts.Block, "block") end
    return localEffect(query("simpleParticle")(id, x, y, z, dx, dy, dz,
      particleColor(opts.Color, "Color"), scale, block, particleColor(opts.TargetColor, "TargetColor")))
  end,
  -- GetDisplayInfo() returns Width, Height, UiWidth, UiHeight, GuiScale, Language, Resources and Packs, even in menus.
  GetDisplayInfo = function() return query("displayInfo")() end,
  -- GetTextLayout(text, width?) wraps up to 4096 characters using the game font. Returns Width, Height,
  -- LineHeight and parallel arrays Lines and Widths. The optional width is in UI pixels.
  GetTextLayout = function(text, width)
    check(type(text) == "string", "GetTextLayout: expected a string")
    check(width == nil or (type(width) == "number" and width >= 1 and width <= 1048576),
      "GetTextLayout: expected a width from 1 to 1048576")
    return query("textLayout")(text, width)
  end,
})
local teams, objectives = Signal.new(), Signal.new()
observe(teams, 5, Services.ScoreboardService.GetTeams)
observe(objectives, 5, Services.ScoreboardService.GetObjectives)
-- OnTeamsChanged(before, after) compares visible scoreboard teams and their members every five ticks.
Services.ScoreboardService.OnTeamsChanged = teams
-- OnObjectivesChanged(before, after) compares scoreboard objectives and their display slots every five ticks.
Services.ScoreboardService.OnObjectivesChanged = objectives
I.extend(Services.ScoreboardService, {
  -- GetScoresChangedSignal(objective) returns a Signal for the named objective's GetScores() array.
  -- Receives the previous and current entries on changes, sampled every five ticks.
  GetScoresChangedSignal = function(objective)
    check(type(objective) == "string" and objective ~= "", "GetScoresChangedSignal: expected an objective name")
    local signal = Signal.new()
    observe(signal, 5, function() return Services.ScoreboardService.GetScores(objective) end)
    return signal
  end,
})
local displayChanged = Signal.new()
observe(displayChanged, 10, Services.RenderService.GetDisplayInfo, true)
-- OnDisplayChanged(before, after) compares display, language and resource data every ten ticks, even in menus.
Services.RenderService.OnDisplayChanged = displayChanged

-- Link a signal's first and last listeners to the native stream, including Once, Wait and DisconnectAll.
local function stream(event, signal, toggle)
  local listening = false
  signal.onActive = function()
    if toggle then query(toggle)(true) else query("worldListen")(event, true) end
    listening = true
  end
  signal.onIdle = function()
    if listening then
      listening = false
      if toggle then native[toggle](false) else native.worldListen(event, false) end
    end
  end
  connect(event, function(...) signal:Fire(...) end)
end
local sounds, particles, frames = Signal.new(), Signal.new(), Signal.new()
stream("localsound", sounds, "soundListen")
stream("localparticles", particles, "particleListen")
stream("hudframes", frames, "hudFrames")
-- OnFrame(deltaSeconds) fires on each completed client frame, including menus. Keep callbacks short.
-- RenderStepped remains a Heartbeat alias and fires once per tick.
Services.RunService.OnFrame = Signal.new()
stream("renderframe", Services.RunService.OnFrame, "renderFrames")
-- ResourcesReloaded(generation) fires after each successful resource load with its increasing generation number.
Services.RunService.ResourcesReloaded = Signal.new()
stream("resourcesreloaded", Services.RunService.ResourcesReloaded, "resourceReloads")
-- OnSound(data) receives Id, Category, Volume, Pitch, Relative, Loop, X, Y, Z and Distance for local playback.
Services.SoundService.OnSound = sounds
-- OnParticles(batch, skipped) receives up to 128 local spawns (Id, X, Y, Z, DX, DY, DZ) per tick and the overflow count.
Services.RenderService.OnParticles = particles
-- HudFrames(count, partialTick) reports HUD draws since the last tick and the most recent partial tick, once per active tick.
Services.RunService.HudFrames = frames
local level, chunk, entity, blockEntity = Signal.new(), Signal.new(), Signal.new(), Signal.new()
stream("worldLevel", level)
stream("worldChunk", chunk)
stream("worldEntity", entity)
stream("worldBlockEntity", blockEntity)
-- LevelChanged(event) receives Dimension on entering a new client level, even in the same dimension.
Services.WorldService.LevelChanged = level
-- ChunkChanged(event) receives Dimension, ChunkX, ChunkZ (chunk coordinates) and Loaded on chunk load or unload.
Services.WorldService.ChunkChanged = chunk
-- EntityChanged(event) receives Dimension, Id, UUID, Type, X, Y, Z and Loaded. Unloading does not imply death.
Services.EntityService.EntityChanged = entity
-- BlockEntityChanged(event) receives Dimension, Type, X, Y, Z and Loaded for block entities such as signs.
Services.Blocks.BlockEntityChanged = blockEntity
end)()

-- Observe only the synchronous native call. Packets sent by other scripts while we wait are unrelated.
;(function()
  local current = setmetatable({}, {__mode="k"})
  local function running() return coroutine.running() or current end
  local function pack(...) return {n=select("#", ...), ...} end
  local function sequence(packet)
    local ok, value = pcall(Services.PacketService.GetField, packet, "sequence")
    if ok and type(value) == "number" and value > 0 then return value end
  end
  local sequenced = {ServerboundPlayerActionPacket=true, ServerboundUseItemOnPacket=true, ServerboundUseItemPacket=true}
  local function observePackets(result, cursor, generation)
    local page = Services.PacketService.GetPage(cursor, 128)
    if page.Reset or page.Missed > 0 or page.HasMore then result.Incomplete = true end
    for _, packet in ipairs(page.Packets) do
      if packet.Direction == "Outgoing" and result.classes[packet.Class] then
        if packet.Blocked then
          result.Blocked = result.Blocked + 1
          result.BlockReason = packet.Reason
          if packet.Reason == "Deferred" then result.Incomplete = true end
        else
          result.Sent = result.Sent + 1
          result.PacketId, result.Generation = packet.Id, generation
          result.Sequence = not packet.Modified and sequenced[packet.Class] and sequence(packet) or nil
          if packet.Modified then result.Modified = true end
        end
      end
    end
  end

  -- Call the original native function and preserve its return count. Capture is always controlled by the caller.
  function I.actionCall(key, ...)
    local result = current[running()]
    if not result then return native[key](...) end
    local stats = Services.PacketService.GetCaptureInfo()
    local values = pack(pcall(native[key], ...))
    if not stats.Recording then
      result.Incomplete = true
    elseif not pcall(observePackets, result, stats.Cursor, stats.Generation) then
      result.Incomplete = true
    end
    if not values[1] then rawerror(values[2], 2) end
    return unpack(values, 2, values.n)
  end

  -- Attach a local reason to an opt-in attempt without adding a return value to legacy calls.
  function I.actionReason(reason)
    local result = current[running()]
    if result then result.Reason = reason end
  end

  -- Return a guard for a multi-tick action. The same numeric menu ID can belong to a new screen.
  function I.actionGuard(menu)
    local session, respawn = I.session, I.respawn
    local level, initial
    if native.actionContext then level, initial = native.actionContext() end
    return function()
      if session ~= I.session or respawn ~= I.respawn or not native.inGame() then I.actionReason("world_changed") return false end
      if native.actionContext then
        local now, active = native.actionContext()
        if now ~= level then I.actionReason("world_changed") return false end
        if menu and initial ~= active then I.actionReason("menu_changed") return false end
      end
      -- Only the original world is safe for cancelling an unfinished block break.
      if native.playerHealth and (native.playerHealth() or 0) <= 0 then I.actionReason("player_dead") return false, true end
      return true
    end
  end

  local clicks = {ServerboundContainerClickPacket=true}
  local mining = {ServerboundPlayerActionPacket=true}
  local classes = {
    Attack = {ServerboundAttackPacket=true},
    Interact = {ServerboundInteractPacket=true, ServerboundUseItemOnPacket=true},
    ItemInteract = {ServerboundInteractPacket=true, ServerboundUseItemOnPacket=true, ServerboundUseItemPacket=true},
    BlockInteract = {ServerboundUseItemOnPacket=true},
    Break = mining, PacketMine = mining, MoveItem = clicks, SlotCraft = clicks,
    Trade = {ServerboundSelectTradePacket=true, ServerboundContainerClickPacket=true},
    FastCraft = {ServerboundPlaceRecipePacket=true, ServerboundContainerClickPacket=true},
  }
  -- Test the closest point of the target box, not its center. Reach is only a local preflight check.
  local function outOfReach(box, attribute)
    if not box then return false end
    local me = native.playerInfo()
    local reach = me.Attributes and me.Attributes[attribute]
    if not reach or not me.eyeY then return false end
    local lo, hi = box.Min, box.Max
    local x = max(lo.X-me.x, 0, me.x-hi.X)
    local y = max(lo.Y-me.eyeY, 0, me.eyeY-hi.Y)
    local z = max(lo.Z-me.z, 0, me.z-hi.Z)
    return x*x+y*y+z*z > reach*reach
  end
  local function attempt(result, subject, ...)
    result.thread = running()
    current[result.thread] = result
    local name = result.Action
    if not native.inGame() then result.Reason="no_world" return end
    if type(subject) == "table" and rawget(subject, "_session") and subject._session ~= I.session then
      result.Reason="world_changed" return
    end
    if name == "Attack" or name == "Interact" then
      if subject ~= nil then
        local id = type(subject) == "table" and subject.Id or subject
        check(type(id) == "number" and id % 1 == 0 and id >= -2147483648 and id <= 2147483647,
          name .. ": expected an entity or its numeric ID")
        local target = native.entityGet(id)
        if not target or (type(subject)=="table" and subject.UUID and subject.UUID ~= target.uuid) then
          result.Reason="missing_entity" return
        end
        if outOfReach(target.BoundingBox, "EntityReach") then result.Reason="out_of_reach" return end
      end
      return Services.PlayerService[name](subject)
    elseif name == "ItemInteract" then
      return ItemService.Interact(subject, ...)
    elseif name == "MoveItem" then
      local from, to = I.playerSlot(subject, name), I.playerSlot((...), name)
      if from == to then result.Reason="same_slot" return 0 end
      local item = ItemService.GetItem(from)
      if not item or item.Empty then result.Reason="missing_item" return 0 end
      return InventoryService.MoveItem(from, ...)
    elseif name == "Trade" then
      return VillagerService.Trade(subject, ...)
    elseif name == "FastCraft" or name == "SlotCraft" then
      return CraftingService[name](subject, ...)
    end
    check(getmetatable(subject)==Block, name .. ": expected a Block")
    local lo = subject.Position
    if outOfReach({Min=lo,Max=lo+Vector3.new(1,1,1)}, "BlockReach") then result.Reason="out_of_reach" return end
    if name == "BlockInteract" then return subject:Interact() end
    if name == "Break" then return subject:Break(...) end
    return subject:PacketMine(...)
  end

I.extend(Services.ActionService, {
  -- Try(action, ...) runs one action with its usual arguments. Names are Attack or Interact (optional entity),
  -- ItemInteract (item?, hand?), BlockInteract, Break or PacketMine (Block first), MoveItem, Trade, FastCraft and SlotCraft.
  -- Returns Status, Reason, Error, Results (original values with n), Sent and Blocked counts. Use PacketService.StartCapture()
  -- before Try for packet evidence. NotSent means no action packet, Sent means at least one passed outgoing hooks,
  -- Unknown means evidence was incomplete. A sent request can still fail. Try never changes capture settings.
  Try = function(action, ...)
    check(classes[action], "ActionService.Try: unknown action " .. tostring(action))
    local result = {Action=action, classes=classes[action], Sent=0, Blocked=0, session=I.session}
    local function execute(...) result.Results = pack(attempt(result, ...)) end
    local ok, err = pcall(execute, ...)
    if result.thread then current[result.thread] = nil end
    result.thread, result.classes = nil, nil
    if not ok then result.Error = tostring(err) end
    local values = result.Results
    if result.Sent > 0 then result.Status = "Sent"
    elseif result.Incomplete then result.Status = "Unknown"
    else result.Status = "NotSent" end
    if not result.Reason then
      if result.Error then result.Reason = "error"
      elseif result.Blocked > 0 then result.Reason = result.BlockReason == "Deferred" and "deferred" or "blocked"
      elseif (action == "Attack" or action == "Interact") and values[1] == false
        and not values[2] and result.Sent == 0 then result.Status, result.Reason = "NotSent", "no_target"
      elseif action == "ItemInteract" and values[1] == false then result.Reason = "missing_item"
      elseif action == "ItemInteract" and values[1] == "busy" then result.Status, result.Reason = "NotSent", "busy"
      elseif action == "Trade" and values[2] then result.Reason = values[2]
      elseif result.Incomplete then result.Reason = "capture_unavailable"
      elseif result.Status == "NotSent" then result.Reason = "no_packet"
      elseif result.Modified then result.Reason = "modified"
      else result.Reason = "unconfirmed" end
    end
    return result
  end,
  -- GetActionStatus(result) checks a Try result without waiting. Returns status and reason. Keep capture running.
  -- Confirmed means a server acknowledgement matched the exact positive sequence of the last unmodified request.
  -- Only the latest 64 unmodified, unblocked replies still in capture are checked. A missing ack leaves Sent.
  -- This confirms processing, never damage, a block change, a trade or an inventory count. Unsequenced actions stay Sent.
  GetActionStatus = function(result)
    check(type(result)=="table" and classes[result.Action] and result.Status, "GetActionStatus: expected a Try result")
    if result.Status ~= "Sent" or not result.Sequence or result.Incomplete or result.Modified then
      return result.Status, result.Reason
    end
    if result.session ~= I.session or not native.inGame() then return "Sent", "world_changed" end
    local info = Services.PacketService.GetCaptureInfo()
    if info.Generation ~= result.Generation then return "Sent", "capture_reset" end
    local replies = Services.PacketService.GetPackets({since=result.PacketId, name="ClientboundBlockChangedAckPacket",
      direction="in", limit=64, blocked=false, modified=false})
    for _, packet in ipairs(replies) do
      if packet.Class=="ClientboundBlockChangedAckPacket" and sequence(packet)==result.Sequence then
        result.Status = "Confirmed"
        if result.Reason == "unconfirmed" then result.Reason = "sequence_ack" end
        break
      end
    end
    return result.Status, result.Reason
  end,
})
end)()
