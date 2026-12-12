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
Signal.__index = Signal
function Signal.new(onFirstConnect)
  return setmetatable({ list = {}, onFirst = onFirstConnect }, Signal)
end
function Signal:Connect(fn)
  check(type(fn) == "function", "Connect: expected a function")
  local c = { Connected = true }
  local live = I.live
  live.n = live.n + 1
  function c.Disconnect() if c.Connected then c.Connected = false; live.n = live.n - 1 end end
  c.disconnect = c.Disconnect
  self.list[#self.list + 1] = { fn = fn, c = c }
  if self.onFirst then local f = self.onFirst; self.onFirst = nil; f() end
  return c
end
function Signal:Once(fn)
  local c
  c = self:Connect(function(...) c:Disconnect(); return fn(...) end)
  return c
end
function Signal:Wait(timeout)
  local result
  local c = self:Connect(function(...) result = { ... } end)
  local waited = 0
  while not result do
    waitTicks(1)
    waited = waited + 1
    if timeout and waited >= timeout * 20 then break end
  end
  c:Disconnect()
  if result then return unpack(result, 1, table.maxn(result)) end
end
function Signal:Fire(...)
  local i = 1
  local list = self.list
  while i <= #list do
    local h = list[i]
    if not h.c.Connected then table.remove(list, i) else
      spawn(h.fn, ...)
      i = i + 1
    end
  end
end
function Signal:HasConnections()
  for _, h in ipairs(self.list) do if h.c.Connected then return true end end
  return false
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
  if type(a) == "number" then return a, b, c end
  if type(a) == "table" then
    if a.X and a.Y and a.Z then return a.X, a.Y, a.Z end
    if a.x and a.y and a.z then return a.x, a.y, a.z end
    if a.Position then local p = a.Position; return p.X, p.Y, p.Z end
  end
  rawerror((what or "position") .. ": expected a Vector3 or x, y, z", 3)
end
I.xyz = xyz

local function color3int(c, default)
  if c == nil then return default end
  if type(c) == "number" then return c end
  if type(c) == "table" and c.R then return floor(c.R * 255 + 0.5) * 65536 + floor(c.G * 255 + 0.5) * 256 + floor(c.B * 255 + 0.5) end
  rawerror("expected a Color3", 3)
end
I.color3int = color3int

-- Services table; each service tolerates both "." and ":" calls.
Services = {}
local function service(name, t)
  for k, fn in pairs(t) do
    if type(fn) == "function" then
      t[k] = function(a, ...) if a == t then return fn(...) end return fn(a, ...) end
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
  return function(a, ...)
    if rawequal(a, obj) then return fn(obj, ...) end
    return fn(obj, a, ...)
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
I.extra = extra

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
  if I.faceKeys[k] then return I.faceKey(b, k, native.blockFaces(d.x, d.y, d.z)) end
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
function Block:Delete() local d = rawget(self, "_d"); local ok = native.blockDelete(d.x, d.y, d.z); d.deleted = true; return ok end
function Block:UnDelete() local d = rawget(self, "_d"); local ok = native.blockUndelete(d.x, d.y, d.z); d.deleted = false; return ok end
Block.Undelete = Block.UnDelete
function Block:Refresh() rawset(self, "_d", native.blockGet(self.X, self.Y, self.Z)); rawset(self, "_v", nil); return self end
function Block:Highlight(color) native.blockHighlight(self.X, self.Y, self.Z, color3int(color, native.themeGet())) end
function Block:Unhighlight() native.blockHighlight(self.X, self.Y, self.Z, -1) end
function Block:Interact() return native.blockInteract(self.X, self.Y, self.Z) end
-- block:GetBreakTime(): seconds to mine it with the held item (nil = can't be mined).
function Block:GetBreakTime() local t = native.blockBreakTicks(self.X, self.Y, self.Z); if t < 0 then return nil end return t / 20 end
-- block:PacketMine(extraTicks?): mines with packets only (start, wait the mining time, stop). The client does not
-- show cracks and you can look elsewhere meanwhile. Returns true when the block is gone.
function Block:PacketMine(extra)
  local t = native.blockBreakTicks(self.X, self.Y, self.Z)
  if t < 0 then return false end
  native.blockPacketMine(self.X, self.Y, self.Z, "start")
  if t > 1 then waitTicks(t + (extra or 1)) end
  native.blockPacketMine(self.X, self.Y, self.Z, "stop")
  waitTicks(2)
  return native.blockGet(self.X, self.Y, self.Z).id == "minecraft:air"
end
-- block:PacketMineStart() / block:PacketMineStop() / block:PacketMineAbort(): the mining packets one by one.
function Block:PacketMineStart() native.blockPacketMine(self.X, self.Y, self.Z, "start") end
function Block:PacketMineStop() native.blockPacketMine(self.X, self.Y, self.Z, "stop") end
function Block:PacketMineAbort() native.blockPacketMine(self.X, self.Y, self.Z, "abort") end
-- block:Place(options?): places the held block here. Against a neighbouring block, or right in the air when there
-- is none (airplace). options: {Face = "up" | "down" | "north" | "south" | "east" | "west", Offhand = true,
-- Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach.
function Block:Place(opts)
  opts = type(opts) == "table" and opts or {}
  local face = opts.Face
  if face ~= nil then face = string.lower(tostring(I.isEnumItem(face) and face.Name or face)) end
  return native.blockPlace(self.X, self.Y, self.Z, face, opts.Offhand == true, opts.Airplace ~= false, opts.Swing ~= false)
end
function Block:Break(timeout)
  local d = rawget(self, "_d")
  local limit = (timeout or 10) * 20
  local done = native.blockBreakStep(d.x, d.y, d.z, true)
  local n = 0
  while not done and n < limit do
    waitTicks(1)
    n = n + 1
    done = native.blockBreakStep(d.x, d.y, d.z, false)
  end
  if not done then native.blockStopBreak() end
  return done
end
function Block:DistanceTo(o) return Vector3.new(self.X + 0.5, self.Y + 0.5, self.Z + 0.5):DistanceTo(o.Position or o) end
I.makeBlock = makeBlock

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
    if type(a) == "table" and not I.isVector3(a) then a, b, c = b, c, nil end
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
  if I.faceKeys[k] then return I.faceKey(e, k, native.entityFaces(d.entityId) or {}) end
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
function Entity:IsAlive() return native.entityGet(self.Id) ~= nil end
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
  local x, y, z = xyz(pos, nil, nil, "GetExplosionDamage")
  return native.explosionDamage(x, y, z, power or 6, self.Id)
end
function Entity:DistanceTo(o) return self.Position:DistanceTo(o.Position or o) end
I.makeEntity = makeEntity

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
I.list = list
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

-- ---------------------------------------------------------------------------
-- UserInputService
local InputBegan, InputEnded
local function startAllKeys() native.watchAllKeys(true) end
InputBegan = Signal.new(startAllKeys)
InputEnded = Signal.new(startAllKeys)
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
Bind.__index = Bind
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
  callBind(self, on and self.bindstart or self.bindend)
end
-- bind:Trigger(): runs bindstart now, as if the key was pressed.
function Bind:Trigger() callBind(self, self.bindstart) end
-- bind:SetKey(key): moves the bind to another key or mouse button.
function Bind:SetKey(key)
  local new = keyOf(key)
  local old = bindsByKey[self.Key]
  if old then for j = #old, 1, -1 do if old[j] == self then table.remove(old, j) end end end
  self.Key, self.KeyCode = new, I.keyByName[new]
  native.watchKey(new)
  bindsByKey[new] = bindsByKey[new] or {}
  table.insert(bindsByKey[new], self)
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
  for _, b in ipairs(list) do
    if b.Enabled then
      if b.BindType == "hold" then
        if pressed and modifiersDown(b) and ready(b) then b.Active = true; b.since = os.clock(); callBind(b, b.bindstart)
        elseif not pressed and b.Active then b.Active = false; callBind(b, b.bindend, os.clock() - (b.since or os.clock())) end
      elseif b.BindType == "toggle" then
        if pressed and modifiersDown(b) and ready(b) then
          b.Active = not b.Active
          callBind(b, b.Active and b.bindstart or b.bindend)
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
local whileOn = false
local function watchWhile()
  if whileOn then return end
  whileOn = true
  connect("tick", function()
    for _, b in ipairs(binds) do
      if b.Enabled and b.Active and b.whileactive then
        local ok, err = pcall(b.whileactive, b, 0.05)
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
    native.watchKey(key)
    local b = setmetatable({
      Key = key, KeyCode = I.keyByName[key], BindType = bindType, Name = opts.name or key, Enabled = true, Active = false, Presses = 0,
      bindstart = opts.bindstart or opts.onStart or opts.callback, bindend = opts.bindend or opts.onEnd, modifiers = mods,
      whileactive = opts.whileactive or opts.whileheld or opts.whileActive, cooldown = tonumber(opts.cooldown),
      window = tonumber(opts.window) or 0.3,
    }, Bind)
    if b.whileactive then watchWhile() end
    binds[#binds + 1] = b
    bindsByKey[key] = bindsByKey[key] or {}
    table.insert(bindsByKey[key], b)
    return b
  end,
  -- DeleteBind(bind, name or key): removes binds.
  DeleteBind = function(x)
    for i = #binds, 1, -1 do
      local b = binds[i]
      if b == x or i == x or b.Name == x or (type(x) ~= "number" and b.Key == (I.isEnumItem(x) and x.Value or x)) then
        if b.Active and b.bindend then spawn(b.bindend, b) end
        b.Active, b.Enabled = false, false
        table.remove(binds, i)
        local list = bindsByKey[b.Key]
        for j = #list, 1, -1 do if list[j] == b then table.remove(list, j) end end
      end
    end
  end,
  -- ClearBinds(): removes every bind of this script.
  ClearBinds = function()
    for i = #binds, 1, -1 do Services.BindService.DeleteBind(binds[i]) end
  end,
  -- GetBind(name or key): the first bind with that name or key.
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
    native.watchAllKeys(true)
    local got
    local c = connect("key", function(name, pressed) if pressed and not got then got = name end end)
    local t = 0
    while not got do
      waitTicks(1)
      t = t + 1
      if timeout and t >= timeout * 20 then break end
    end
    c.disconnect()
    if not got then return nil end
    return I.keyByName[got] or got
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
  IsFlying = function() return native.playerInfo().flying end,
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
  Info = function() return native.playerInfo() end,
  GetName = function() return native.playerName() end,
  GetPosition = function() local i = native.playerInfo(); return Vector3.new(i.x, i.y, i.z) end,
  GetBlockPosition = function() local i = native.playerInfo(); return Vector3.new(floor(i.x), floor(i.y), floor(i.z)) end,
  GetVelocity = function() local i = native.playerInfo(); return Vector3.new(i.vx, i.vy, i.vz) end,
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
  GetHealth = function() return native.playerInfo().health end,
  GetMaxHealth = function() return native.playerInfo().maxHealth end,
  GetHunger = function() return native.playerInfo().food end,
  GetSaturation = function() return native.playerInfo().saturation end,
  GetArmor = function() return native.playerInfo().armor end,
  GetXP = function() local i = native.playerInfo(); return i.xpLevel, i.xpProgress end,
  GetGamemode = function() return native.playerInfo().gamemode end,
  IsOnGround = function() return native.playerOnGround() end,
  -- In the air: not on the ground, not swimming, not climbing, not flying.
  IsInAir = function()
    local c = native.critState()
    return not c.onGround and not c.inWater and not c.inLava and not c.climbing and not c.flying and not c.passenger
  end,
  GetFallDistance = function() return native.critState().fall end,
  IsInWater = function() return native.critState().inWater end,
  IsInLava = function() return native.critState().inLava end,
  IsClimbing = function() return native.critState().climbing end,
  IsSwimming = function() return native.playerInfo().swimming end,
  -- CritPossible(): a hit right now would be a critical hit (the same checks as Minecraft):
  -- falling, not on the ground, not climbing, not in water, not blind, not riding, not sprinting, attack charged > 90%.
  CritPossible = function(minCharge)
    local c = native.critState()
    return c.fall > 0 and not c.onGround and not c.climbing and not c.inWater and not c.blind
      and not c.passenger and not c.sprinting and c.charge > (minCharge or 0.9)
  end,
  -- GetCritState(): the raw data a crit decision needs, so code can do its own math:
  -- {Fall, VelocityY, OnGround, InWater, InLava, Climbing, InWeb, Levitation, Flying, Gliding, Riding, Blind, Sprinting, Charge, JumpDown}
  GetCritState = function()
    local c = native.critState()
    return { Fall = c.fall, VelocityY = c.vy, OnGround = c.onGround, InWater = c.inWater, InLava = c.inLava,
      Climbing = c.climbing, InWeb = c.inWeb, Levitation = c.levitation, Flying = c.flying, Gliding = c.gliding,
      Riding = c.passenger, Blind = c.blind, Sprinting = c.sprinting, Charge = c.charge, JumpDown = c.jumpDown }
  end,
  -- MacePossible(): holding a mace and falling far enough for a smash attack (more than 1.5 blocks, not on elytra).
  MacePossible = function()
    local c = native.critState()
    return c.holdingMace and c.mace
  end,
  GetEffects = function() return native.playerEffects() end,
  HasEffect = function(effect)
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
  if it.Empty then return false end
  if type(q) == "function" then return q(it) end
  if I.isEnumItem(q) then
    if q.EnumType == "ItemKind" then return it.Kind == q.Value end
    return it.Id == q.Value
  end
  if type(q) == "table" then
    if getmetatable(q) == ItemMT then return q.Key ~= nil and it.Key == q.Key or (q.Key == nil and it.Id == q.Id and it.Name == q.Name) end
    if q.Key ~= nil and it.Key ~= q.Key then return false end
    if q.Id ~= nil and it.Id ~= q.Id and it.Id ~= "minecraft:" .. tostring(q.Id) then return false end
    if q.Name ~= nil and it.Name ~= q.Name then return false end
    if q.Kind ~= nil and it.Kind ~= tostring(q.Kind) then return false end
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
local function allItems() return wrapList(native.invItems(), itemObj) end
local function findItem(q)
  local items = allItems()
  local sel = native.selectedSlot()
  if matches(items[sel], q) then return items[sel] end
  for i = 1, 9 do if matches(items[i], q) then return items[i] end end
  for i = 10, 41 do if matches(items[i], q) then return items[i] end end
end

local ItemService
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
  GetItem = function(slot) return itemObj(native.invItem(slot)) end,
  GetHeldItem = function() return itemObj(native.invItem(native.selectedSlot())) end,
  FindItem = findItem,
  FindItems = function(q) local out = {} for _, it in ipairs(allItems()) do if matches(it, q) then out[#out + 1] = it end end return out end,
  CountItem = function(q) local n = 0 for _, it in ipairs(allItems()) do if matches(it, q) then n = n + it.Count end end return n end,
  HasItem = function(q) return findItem(q) ~= nil end,
  SelectSlot = function(slot) native.setSelectedSlot(slot) end,
  GetSelectedSlot = function() return native.selectedSlot() end,
  -- Puts the item in the hand: selects it on the hotbar, or swaps it from the backpack into the current slot.
  SelectItem = function(q)
    local it = q == nil and ItemService.GetHeldItem() or findItem(q)
    if not it then return nil end
    if it.Slot <= 9 then native.setSelectedSlot(it.Slot); return it end
    if it.Slot == 41 then return it end
    local target = native.selectedSlot()
    native.swapToHotbar(it.Slot, target)
    waitTicks(2)
    return ItemService.GetItem(target)
  end,
  -- Packets, not mouse clicks: these work with a menu open too. q (optional) first puts that item in the hand.
  -- Interact = use (the targeted entity, then the targeted block, then the item: cast the rod, throw, place).
  -- Returns what was used: "entity", "block", "item" or "none" (false when q was not found).
  Interact = function(q, hand)
    if q ~= nil and not ItemService.SelectItem(q) then return false end
    return native.itemInteract(hand and tostring(hand) or "main", false)
  end,
  -- UseItem(q, hand): only the item itself (never the block or entity in front of you).
  UseItem = function(q, hand)
    if q ~= nil and not ItemService.SelectItem(q) then return false end
    return native.itemInteract(hand and tostring(hand) or "main", true)
  end,
  -- Hit = attack the targeted entity, start breaking the targeted block, or swing. Returns "entity", "block" or "none".
  Hit = function(q) if q ~= nil and not ItemService.SelectItem(q) then return false end return native.itemHit() end,
  -- InteractStart: starts using the item (eat, drink, draw a bow, charge a trident, block with a shield)
  -- and keeps using it until InteractStop, even with a menu open.
  InteractStart = function(q, hand)
    if q ~= nil and not ItemService.SelectItem(q) then return false end
    local what = native.itemInteractStart(hand and tostring(hand) or "main", true)
    return what
  end,
  InteractStop = function() native.itemInteractStop() end,
  Swing = function(hand) native.itemSwing(hand and tostring(hand) or "main") end,
  UseOffhand = function() return native.itemInteract("off", false) end,
  StopUsing = function() native.itemInteractStop(); native.releaseUse() end,
  IsUsing = function() return native.usingItem() end,
  GetAttackCharge = function() return native.attackCharge() end,
  GetCooldown = function(slot) return native.itemCooldown(slot or native.selectedSlot()) end,
  DropItem = function(all) native.dropSelected(all == true) end,
  SwapHands = function() native.swapHands() end,
  -- GetMiningSpeed(item or slot, block): how fast that item breaks the block (1 = hand). Second value: whether it drops.
  GetMiningSpeed = function(item, a, b, c)
    local slot = type(item) == "table" and item.Slot or tonumber(item) or native.selectedSlot()
    local x, y, z = xyz(a, b, c, "GetMiningSpeed")
    return native.miningSpeed(slot, x, y, z)
  end,
  -- CanHarvest(item or slot, block): true when breaking the block with that item drops it.
  CanHarvest = function(item, a, b, c)
    local slot = type(item) == "table" and item.Slot or tonumber(item) or native.selectedSlot()
    local x, y, z = xyz(a, b, c, "CanHarvest")
    local _, ok = native.miningSpeed(slot, x, y, z)
    return ok
  end,
})

-- Item fields (from ItemService, InventoryService, entity.MainHand...).
-- @field Item.Slot (number): 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand.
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
  Select = function(it) return ItemService.SelectItem(it.Slot <= 9 and function(x) return x.Slot == it.Slot end or it.Id) end,
  Interact = function(it) if it:Select() then return ItemService.Interact() end return false end,
  Hit = function(it) if it:Select() then return ItemService.Hit() end return false end,
  InteractStart = function(it) if it:Select() then return ItemService.InteractStart() end return false end,
  InteractStop = function() ItemService.InteractStop() end,
  Refresh = function(it) return ItemService.GetItem(it.Slot) end,
}

-- OnItemAmountChange(old, new, item): the count of one kind of item changed (picked up, fished, eaten, used, dropped).
-- A kind is the item's Key: same id AND same data (name, lore, enchantments...), so two papers with different names
-- are two kinds. item is the stack that changed (the new one when something was added), or {Id, Name, Key, Count = 0}
-- when the last one is gone. Count only the same kind with ItemService.CountItem(item).
local OnItemAmountChange
local amountWatching = false
local function stackKeyOf(d) return d.Key or (d.id .. "|" .. tostring(d.name)) end
local function watchAmounts()
  if amountWatching then return end
  amountWatching = true
  spawn(function()
    local last
    while true do
      if native.inGame() then
        local totals, slots = {}, {}
        for _, d in ipairs(native.invItems()) do
          if not d.empty then
            local k = stackKeyOf(d)
            totals[k] = (totals[k] or 0) + d.count
            slots[d.slot] = { key = k, count = d.count, data = d }
          end
        end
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
        last = { totals = totals, slots = slots }
      else
        last = nil
      end
      waitTicks(1)
    end
  end)
end
OnItemAmountChange = Signal.new(watchAmounts)
ItemService.OnItemAmountChange = OnItemAmountChange

-- ---------------------------------------------------------------------------
-- InventoryService
local function clickType(t)
  if t == nil then return "pickup" end
  if I.isEnumItem(t) then return t.Value end
  return tostring(t)
end
local InventoryService
InventoryService = service("InventoryService", {
  Open = function() native.invOpen() end,
  -- Close({nopackets = true}) closes only on the client; the server still thinks the container is open.
  Close = function(opts) native.invClose(type(opts) == "table" and (opts.nopackets or opts.noPackets) == true) end,
  CloseInventory = function(opts) native.invClose(type(opts) == "table" and (opts.nopackets or opts.noPackets) == true) end,
  IsOpen = function() return native.invIsOpen() end,
  GetContainer = function()
    local c = native.containerInfo()
    return { Id = c.id, Type = c.type, Title = c.title, SlotCount = c.slots, IsPlayerInventory = c.isPlayerInventory, Ghost = c.ghost }
  end,
  GetItems = function() return allItems() end,
  GetContainerItems = function()
    local out = {}
    for i, d in ipairs(native.containerItems()) do local o = itemObj(d); o.Slot = d.slot; o.PlayerSlot = d.playerSlot; out[i] = o end
    return out
  end,
  Find = function(q) local it = findItem(q); return it and it.Slot or nil, it end,
  Click = function(slot, button, mode) return native.containerClick(slot, button or 0, clickType(mode)) end,
  -- ClickSlot(slot, Enum.UserInputType.MouseButton1 / 2, shift): clicks a slot of the open chest, furnace, etc. like the mouse.
  -- Slot numbers are the yellow ones from the debug option (1 = first slot of the container).
  ClickSlot = function(slot, button, shift)
    local b = I.isEnumItem(button) and tonumber(button.Value:match("%d")) or tonumber(button) or 1
    check(b == 1 or b == 2, "ClickSlot: button 1 (left) or 2 (right)")
    if shift then return native.containerClick(slot, 0, "quick_move") end
    return native.containerClick(slot, b - 1, "pickup")
  end,
  ShiftClickSlot = function(slot) return native.containerClick(slot, 0, "quick_move") end,
  -- Player slot (1-9 hotbar, 10-36 backpack, ...) -> its number in the open container, so you can click your own items too.
  GetContainerSlot = function(playerSlot) return native.containerPlayerSlot(playerSlot) end,
  ClickPlayerSlot = function(playerSlot, button, shift)
    local slot = native.containerPlayerSlot(playerSlot)
    check(slot ~= nil, "ClickPlayerSlot: this player slot is not shown in the open window")
    return InventoryService.ClickSlot(slot, button, shift)
  end,
  QuickMove = function(slot) return native.containerClick(slot, 0, "quick_move") end,
  Drop = function(slot, all) return native.containerClick(slot, all and 1 or 0, "throw") end,
  Swap = function(slot, hotbar) return native.containerClick(slot, (hotbar or 1) - 1, "swap") end,
  Move = function(from, to)
    native.containerClick(from, 0, "pickup")
    native.containerClick(to, 0, "pickup")
    native.containerClick(from, 0, "pickup")
  end,
  -- Player inventory helper: swaps a backpack slot (10-36) into a hotbar slot (1-9).
  MoveToHotbar = function(slot, hotbar) native.swapToHotbar(slot, hotbar or native.selectedSlot()) end,
  -- Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet..head), 41 offhand. These work with no menu open
  -- (inventory clicks are packets) and with a chest open. An item object works as a slot too.
  -- MoveItem(from, to, count?): moves the stack (or count items) to another slot; a different item there swaps places.
  -- Returns how many items moved.
  MoveItem = function(from, to, count)
    from = type(from) == "table" and from.Slot or from
    to = type(to) == "table" and to.Slot or to
    return native.invMove(from, to, count)
  end,
  -- SwapSlots(a, b): two slots trade places.
  SwapSlots = function(a, b)
    a = type(a) == "table" and a.Slot or a
    b = type(b) == "table" and b.Slot or b
    return native.invMove(a, b)
  end,
  -- ToOffhand(slot or item): puts that item in the offhand (the offhand item goes to its slot).
  ToOffhand = function(slot)
    slot = type(slot) == "table" and slot.Slot or slot
    if type(slot) ~= "number" then local it = findItem(slot); check(it, "ToOffhand: no such item"); slot = it.Slot end
    check(slot ~= 41, "ToOffhand: that is the offhand slot")
    native.invOffhand(slot)
  end,
  -- FromOffhand(slot?): takes the offhand item out into that slot (default: the first empty backpack or hotbar slot).
  FromOffhand = function(slot)
    if slot == nil then
      local items = allItems()
      for _, i in ipairs({ 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 1, 2, 3, 4, 5, 6, 7, 8, 9 }) do
        if items[i].Empty then slot = i break end
      end
      check(slot, "FromOffhand: the inventory is full")
    end
    native.invOffhand(slot)
  end,
  CountItem = function(q) return ItemService.CountItem(q) end,
  -- GetInventory(): every non-empty slot as {Name, Id, Slot, Count, IsDurable, Durability, MaxDurability, Unbreakable}.
  -- Durability is -1 for items that do not wear out and for unbreakable ones.
  GetInventory = function()
    local out = {}
    for _, d in ipairs(native.invItems()) do
      if not d.empty then
        local it = itemObj(d)
        it.Unbreakable = d.unbreakable == true
        it.IsDurable = d.durable == true or it.Unbreakable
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
    return native.invMove(from, to)
  end,
  SelectSlot = function(slot) native.setSelectedSlot(slot) end,
  GetSelectedSlot = function() return native.selectedSlot() end,
  -- EquipItem(q, hotbarSlot): finds an item, moves it to the hotbar if needed and selects it.
  EquipItem = function(q, hotbar)
    local it = findItem(q)
    if not it then return nil end
    local target = hotbar or native.selectedSlot()
    if it.Slot ~= target then
      if it.Slot <= 9 and not hotbar then target = it.Slot else native.invMove(it.Slot, target) end
    end
    native.setSelectedSlot(target)
    return target
  end,
})

-- ---------------------------------------------------------------------------
-- PacketService
local function packet(name, id, desc) return { Name = name, PacketId = id or name, Description = desc } end
local sentThisTick, sentTick = 0, -1
local PacketSent, PacketReceived
local function listen() native.packetListen(true) end
PacketSent = Signal.new(listen)
PacketReceived = Signal.new(listen)
connect("packet", function(dir, name, blocked)
  local info = { Name = name, Blocked = blocked, Direction = dir == "sent" and "out" or "in" }
  if dir == "sent" then PacketSent:Fire(info) else PacketReceived:Fire(info) end
end)
local PacketService = service("PacketService", {
  Send = function(p, ...)
    check(p ~= nil, "Send: give a packet, e.g. Services.PacketService.InventoryPackets.InventoryClose")
    local name = type(p) == "table" and p.Name or tostring(p)
    if ticks() ~= sentTick then sentTick = ticks(); sentThisTick = 0 end
    sentThisTick = sentThisTick + 1
    check(sentThisTick <= 40, "PacketService: limit 40 packets per tick")
    native.packetSend(name, ...)
  end,
  -- Block(packetId, Enum.PacketDirection.Outgoing): drops matching packets until Unblock or the script stops.
  Block = function(p, dir)
    local name = type(p) == "table" and p.PacketId or tostring(p)
    native.packetBlock((I.isEnumItem(dir) and dir.Value) or dir or "out", name, true)
  end,
  Unblock = function(p, dir)
    local name = type(p) == "table" and p.PacketId or tostring(p)
    native.packetBlock((I.isEnumItem(dir) and dir.Value) or dir or "out", name, false)
  end,
  StopListening = function() native.packetListen(false) end,

  -- Packet spy (like a remote spy): every packet is kept while capturing, with all its fields.
  -- StartCapture() / StopCapture() (what was captured stays readable until the script ends or ClearCapture()); GetPackets({name = "move", direction = "out", since = id, limit = 200})
  -- returns {Id, Direction, Name, Class, Time, Blocked} (oldest first).
  StartCapture = function() return native.spyStart() end,
  StopCapture = function() native.spyStop() end,
  ClearCapture = function() native.spyClear() end,
  GetPackets = function(o)
    o = o or {}
    local dir = o.direction or o.Direction
    if I.isEnumItem(dir) then dir = dir.Value end
    return list(native.spyList(o.since or o.Since, o["until"] or o.Until, o.name or o.Name, dir, o.limit or o.Limit))
  end,
  -- GetFields(packet or id): every field of the packet ({x = 1.5, onGround = true, ...}); vectors are Vector3.
  GetFields = function(p) return vecify(native.spyFields(type(p) == "table" and p.Id or p)) end,
  GetFieldTypes = function(nameOrClass) return native.spyFieldTypes(tostring(nameOrClass)) end,
  ToString = function(p) return native.spyText(type(p) == "table" and p.Id or p) end,
  -- Resend(packet, {field = value}): sends an outgoing packet again (optionally changed);
  -- for an incoming packet the game handles it again, as if the server had sent it once more.
  Resend = function(p, changes)
    local id = type(p) == "table" and p.Id or p
    if ticks() ~= sentTick then sentTick = ticks(); sentThisTick = 0 end
    sentThisTick = sentThisTick + 1
    check(sentThisTick <= 40, "PacketService: limit 40 packets per tick")
    native.spySend(id, changes and I.jsonEncode(changes) or nil)
  end,
  -- Modify(packet, {field = value}): a changed copy (not sent). Returns it like GetPackets entries.
  Modify = function(p, changes) return native.spyInfo(native.spyModify(type(p) == "table" and p.Id or p, I.jsonEncode(changes or {}))) end,
  -- Process(packet): lets the game handle an incoming packet again.
  Process = function(p) native.spyProcess(type(p) == "table" and p.Id or p) end,
  -- Create("ServerboundSetCarriedItemPacket" or "set_carried_item", {slot = 0}): builds a packet (not sent; send it with Resend).
  Create = function(nameOrClass, fields, dir)
    if I.isEnumItem(dir) then dir = dir.Value end
    return native.spyInfo(native.spyCreate(tostring(nameOrClass), I.jsonEncode(fields or {}), dir))
  end,
  -- GetKnownPackets(): "name=Class" of every packet seen since the game started.
  GetKnownPackets = function() return list(native.spyClasses()) end,
  -- ToCode(packet): Lua code that builds and sends this packet again.
  ToCode = function(p)
    local info = type(p) == "table" and p or native.spyInfo(p)
    local f = native.spyFields(info.Id)
    local function lit(v, ind)
      if type(v) == "string" then return string.format("%q", v) end
      if type(v) ~= "table" then return tostring(v) end
      local keys = {}
      for k in pairs(v) do keys[#keys + 1] = k end
      table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
      local parts = {}
      for _, k in ipairs(keys) do
        local key = type(k) == "number" and "" or ((tostring(k):match("^[%a_][%w_]*$") and k or ("[" .. string.format("%q", k) .. "]")) .. " = ")
        parts[#parts + 1] = ind .. "  " .. key .. lit(v[k], ind .. "  ")
      end
      if #parts == 0 then return "{}" end
      return "{\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "}"
    end
    return "local PacketService = Services.PacketService\n" ..
      "local p = PacketService.Create(" .. string.format("%q", info.Class) .. ", " .. lit(f, "") .. ")\n" ..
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
local HookPacketObj = {}
HookPacketObj.__index = function(p, k)
  if k == "Fields" then
    local f = vecify(native.spyFields(rawget(p, "Id")))
    rawset(p, "Fields", f)
    return f
  end
  if k == "Class" then
    local c = native.spyInfo(rawget(p, "Id")).Class
    rawset(p, "Class", c)
    return c
  end
  return HookPacketObj[k]
end
HookPacketObj.__tostring = function(p) return "Packet(" .. p.Name .. ", " .. p.Direction .. ")" end
-- packet:Get(field): one field. packet:Set(field, value): changes it in the packet that goes on.
function HookPacketObj:Get(field) return self.Fields[field] end
function HookPacketObj:Set(field, value) rawget(self, "_changes")[field] = value; self.Fields[field] = value end
-- packet:Cancel(): the packet is dropped (not sent / not handled by the game).
function HookPacketObj:Cancel() rawset(self, "_cancel", true) end
function HookPacketObj:IsCancelled() return rawget(self, "_cancel") == true end
function HookPacketObj:ToString() return native.spyText(rawget(self, "Id")) end

local PacketHook = {}
PacketHook.__index = PacketHook
PacketHook.__tostring = function(h) return "PacketHook(" .. h.Filter .. ", " .. h.Direction .. ")" end
-- hook:Unhook(): stops the hook. hook:SetEnabled(false) pauses it.
function PacketHook:Unhook() Services.HookService.UnhookPacket(self) end
function PacketHook:SetEnabled(on) self.Enabled = on ~= false end

I.sync.packet = function(hookId, packetId, dir, name)
  local h = packetHooks[hookId]
  if not h or not h.Enabled then return nil end
  local p = setmetatable({ Id = packetId, Name = name, Direction = dir == "out" and "Outgoing" or "Incoming", _changes = {} },
    HookPacketObj)
  h.Count = h.Count + 1
  local ok, r = pcall(h.fn, p)
  if not ok then
    native.log("ERROR", "HookPacket(" .. h.Filter .. "): " .. tostring(r))
    return nil
  end
  if r == false or rawget(p, "_cancel") then h.Cancelled = h.Cancelled + 1 return false end
  local changes = rawget(p, "_changes")
  if type(r) == "table" then for k, v in pairs(r) do changes[k] = v end end
  if next(changes) ~= nil then return I.jsonEncode(changes) end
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

local HookService = service("HookService", {
  -- HookPacket(name?, fn, direction?): name = a packet name ("move_player_pos", "punch", "set_health"), a class
  -- ("ServerboundUseItemPacket"), part of a name ("move"), or nil for every packet. direction = Enum.PacketDirection
  -- or "out" / "in" (default both). Returns a hook: hook:Unhook(), hook:SetEnabled(on), hook.Count, hook.Cancelled.
  HookPacket = function(a, b, c)
    local filter, fn, dir
    if type(a) == "function" then fn, dir = a, b else filter, fn, dir = a, b, c end
    check(type(fn) == "function", "HookPacket: give a function, e.g. HookPacket(\"punch\", function(packet) return false end)")
    if type(filter) == "table" then filter = filter.PacketId or filter.Name or filter.Class end
    if filter == "*" then filter = nil end
    hookSeq = hookSeq + 1
    local h = setmetatable({ Id = hookSeq, Filter = filter and tostring(filter) or "*", Direction = hookDir(dir), Enabled = true,
      Count = 0, Cancelled = 0, fn = fn }, PacketHook)
    packetHooks[h.Id] = h
    native.hookPacket(h.Id, h.Direction, filter and tostring(filter) or nil)
    return h
  end,
  -- UnhookPacket(hook or name): removes that hook, or every hook of that packet name.
  UnhookPacket = function(x)
    for id, h in pairs(packetHooks) do
      if h == x or (type(x) == "string" and h.Filter == x) then
        packetHooks[id] = nil
        native.unhookPacket(id)
      end
    end
  end,
  -- UnhookAll(): removes every hook of this script.
  UnhookAll = function()
    for id in pairs(packetHooks) do native.unhookPacket(id) end
    packetHooks = {}
  end,
  -- GetHooks(): this script's packet hooks.
  GetHooks = function()
    local out = {}
    for _, h in pairs(packetHooks) do out[#out + 1] = h end
    table.sort(out, function(x, y) return x.Id < y.Id end)
    return list(out)
  end,
})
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
Event.__index = Event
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
  if d.x then ev.Position = Vector3.new(d.x, d.y, d.z); ev.Block = makeBlock(native.blockGet(d.x, d.y, d.z)) end
  if d.ax then ev.Against = makeBlock(native.blockGet(d.ax, d.ay, d.az)) end
  if d.px then ev.Position = Vector3.new(d.px, d.py, d.pz) end
  if d.vx then ev.Velocity = Vector3.new(d.vx, d.vy, d.vz) end
  if d.slot then
    ev.Slot = d.slot
    if ev.Value == "use_item" or ev.Value == "drop" then ev.Item = itemObj(native.invItem(d.slot)) end
  end
  if ev.Value == "swap_hands" then ev.Item = itemObj(native.invItem(native.selectedSlot())) end
  if ev.Value == "click" then ev.Target = ev.Entity or ev.Block end
  if ev.Value == "respawn" or ev.Value == "jump" and not ev.Position then ev.Position = Services.PlayerService.GetPosition() end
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
local function eventSignal(kind)
  local s = eventSignals[kind]
  if not s then
    s = Signal.new(function() native.eventListen(kind) end)
    eventSignals[kind] = s
  end
  return s
end
local OnAnyEvent = Signal.new(function() native.eventListen("*") end)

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
    if ev.Data == nil then ev.Data = def and ev[def[2]] or fields end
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
  Connect = function(t, fn) return eventSignal(eventKindOf(t)):Connect(fn) end,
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
  GetBlock = function(a, b, c) local x, y, z = xyz(a, b, c, "GetBlock"); return makeBlock(native.blockGet(x, y, z)) end,
  -- PlaceBlock(pos, options?): places the held block at pos, also in the air. Same options as block:Place().
  PlaceBlock = function(pos, opts)
    local x, y, z = xyz(pos, nil, nil, "PlaceBlock")
    return Block.Place({ X = math.floor(x), Y = math.floor(y), Z = math.floor(z) }, opts)
  end,
  GetTargetBlock = function() return makeBlock(native.blockTarget()) end,
  -- GetBlocksInRadius(radius, filter?, limit?): filter is one block or a list of blocks.
  GetBlocksInRadius = function(radius, filter, limit)
    return wrapList(native.blocksInRadius(radius or 5, filter and I.blockIds(filter) or nil, limit), makeBlock)
  end,
  -- FindBlocks(block or {blocks}, radius?, limit?): those blocks, nearest first. As far as the render distance (loaded chunks),
  -- fast: parts of chunks without them are skipped.
  FindBlocks = function(block, radius, limit)
    return wrapList(native.blocksInRadius(radius or 16, I.blockIds(block), limit or 256), makeBlock)
  end,
  FindNearest = function(block, radius) return makeBlock(native.blocksInRadius(radius or 16, idOf(block, "block"), 1)[1]) end,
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
  connect("blocktarget", function()
    if OnBlockTarget.list[1] then OnBlockTarget:Fire(makeBlock(native.blockTarget())) end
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
    local ok = not (ignNames and ignNames[d.name:lower()])
      and not (ignTypeNames and ignTypeNames[tn])
      and not (onlyTypeNames and not onlyTypeNames[tn])
      and not (onlyTypes and not onlyTypes[ty])
      and not (ignTypes and ignTypes[ty])
    if ok and o.alive ~= false then ok = d.alive end
    if ok then out[#out + 1] = makeEntity(d) end
  end
  return list(out)
end
-- OnTarget fires when the entity under the crosshair changes (items on the ground count), with the entity or nil.
local OnTarget = Signal.new()
connect("target", function(id)
  if OnTarget.list[1] then OnTarget:Fire(id and makeEntity(native.entityGet(id)) or nil) end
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
  GetLiving = function(radius) return wrapList(native.entities(radius or 32, "living"), makeEntity) end,
  GetNearest = function(radius, filter) return makeEntity(native.entities(radius or 32, filter and idOf(filter, "entity") or "living")[1]) end,
  GetEntity = function(id) return makeEntity(native.entityGet(id)) end,
  -- EntityInteract(entity): right-click interaction sent straight to the server, without aiming the camera
  -- or pressing a mouse button (e.g. opens a villager's trades). Returns true when the game accepted it.
  EntityInteract = function(entity)
    check(entity ~= nil, "EntityInteract: give an entity, e.g. Services.VillagerService.GetNearest(4)")
    local id = type(entity) == "number" and entity or entity.Id
    return native.entityInteract(id)
  end,
  -- Attack(entity): one hit, like a left click on it (same as entity:Attack()). entity = Entity or its Id.
  -- The server decides the damage (your weapon, charge, criticals); watch the cooldown with ItemService.GetAttackCharge().
  Attack = function(entity)
    check(entity ~= nil, "Attack: give an entity, e.g. Services.EntityService.GetNearest(4)")
    return native.entityAttack(type(entity) == "number" and entity or entity.Id)
  end,
  -- GetTarget(): the entity under the crosshair (mobs, players, items on the ground, XP orbs...), or nil.
  GetTarget = function() return makeEntity(native.entityTarget()) end,
  -- ResetData(selector, dataType): undo what code changed. Returns how many entities were reset.
  --   EntityService.ResetData(entity, Enum.DataType.Hitbox)   ResetData("Monster", "Glow")   ResetData("All")
  ResetData = function(sel, dataType)
    local kind, value = selectorOf(sel)
    return native.entityReset(kind, value, dataTypeOf(dataType))
  end,
})
EntityService.OnTarget = OnTarget

local playerList = {}
local LocalPlayer = setmetatable({}, {
  __index = function(_, k)
    if k == "ClassName" then return "LocalPlayer" end
    if k == "Name" then return native.playerName() end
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
local PlayerAdded, PlayerRemoving
local watching = false
local function watchPlayers()
  if watching then return end
  watching = true
  spawn(function()
    while true do
      if native.inGame() then
        local now = {}
        for _, d in ipairs(native.players()) do now[d.name] = d end
        for name, d in pairs(now) do if not playerList[name] then PlayerAdded:Fire(makeEntity(d)) end end
        for name, d in pairs(playerList) do if not now[name] then PlayerRemoving:Fire(makeEntity(d)) end end
        playerList = now
      end
      waitTicks(20)
    end
  end)
end
PlayerAdded = Signal.new(watchPlayers)
PlayerRemoving = Signal.new(watchPlayers)
local Players = service("Players", {
  GetPlayers = function() return wrapList(native.players(), makeEntity) end,
  GetPlayer = function(name)
    for _, d in ipairs(native.players()) do if d.name:lower() == tostring(name):lower() then return makeEntity(d) end end
  end,
  GetNearestPlayer = function(radius) return makeEntity(native.entities(radius or 64, "players")[1]) end,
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
I.itemEnum = itemEnum
local VillagerService
VillagerService = service("VillagerService", {
  FindVillagers = function(radius, profession)
    local out = {}
    for _, d in ipairs(native.villagers(radius or 16)) do
      if not profession or d.profession == tostring(profession):lower() then out[#out + 1] = makeEntity(d) end
    end
    return out
  end,
  GetNearest = function(radius, profession) return VillagerService.FindVillagers(radius, profession)[1] end,
  IsTrading = function() return native.tradesOpen() end,
  -- GetTrades(): {Input = {{Enum.Items.Carrot, 22}, {Enum.Items.Air, 0}}, Output = {Enum.Items.Emerald, 1}, IsLocked = false,
  --   Price, BasePrice, PriceChange (+ = price up, - = price down), IsDiscounted, IsMarkedUp, Demand, SpecialPriceDiff, Uses, MaxUses, UsesLeft, Xp}
  GetTrades = function()
    local out = {}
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
  GetOffers = function() return wrapList(native.trades(), offer) end,
  FindTrade = function(q)
    for _, o in ipairs(wrapList(native.trades(), offer)) do
      if o.Result and matches({ Id = o.Result.Id, Name = o.Result.Name, Kind = "", Empty = false }, q) then return o end
    end
  end,
  -- Trade(index or item, times): buys up to `times` times; returns how many trades succeeded.
  Trade = function(which, times)
    local index = type(which) == "number" and which or nil
    if not index then local o = VillagerService.FindTrade(which); if not o then return 0, "No such offer" end index = o.Index end
    local done = 0
    for _ = 1, times or 1 do
      native.tradeSelect(index)
      waitTicks(2)
      if not native.tradeTake() then break end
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
GhostInventory.__index = GhostInventory
function GhostInventory:Close() native.ghostInventoryClose(self.Id) end
function GhostInventory:IsOpen() return native.screenOpen() == "GhostInventoryScreen" and not self.closed end
local function itemSpec(v)
  if v == nil then return nil end
  if type(v) == "table" and not I.isEnumItem(v) then return idOf(v.item or v.Item or "air"), v.count or v.Count or 1, v.name or v.Name end
  return idOf(v, "item"), 1, nil
end
connect("ghostinv", function(id, slot, inChest, button, mode)
  button = button + 1 -- 1 = lewy, 2 = prawy, jak MouseButton1/2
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
  if inv then inv.closed = true; ghostInventories[id] = nil; inv.Closed:Fire() end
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
    local e = makeEntity(native.entityGet(id)) or makeEntity({ entityId = id, x = x, y = y, z = z, eyeY = y, type = idOf(opts.entity), name = opts.name or "" })
    rawset(e, "Move", function(_, a, b, c) local nx, ny, nz = xyz(a, b, c, "Move"); native.ghostEntityMove(id, nx, ny, nz) end)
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
      check(type(k) == "number" and k >= 1 and k <= 54, "SpawnInventory: slot numbers 1-54")
      maxSlot = max(maxSlot, k)
      local id, count, name = itemSpec(v)
      spec[#spec + 1] = floor(k) .. "=" .. id .. "*" .. floor(count) .. "*" .. tostring(name or ""):gsub("[;*=]", "")
    end
    local rows = opts.rows or opts.Rows or max(1, math.ceil(maxSlot / 9))
    local id = native.ghostInventory(rows, tostring(opts.title or opts.Title or "Inventory"), table.concat(spec, ";"))
    local inv = setmetatable({ Id = id, Rows = rows, Slots = {}, SlotClicked = Signal.new(), PlayerSlotClicked = Signal.new(), Closed = Signal.new() }, GhostInventory)
    for i = 1, rows * 9 do
      local slotIndex = i
      local s = { Index = i, Clicked = Signal.new() }
      s.Item = slots[i]
      function s.Set(_, item, count, name)
        local sid, c, n = itemSpec(item)
        s.Item = item
        native.ghostInventorySet(id, slotIndex, sid or "air", count or c or 1, name or n or "")
      end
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
    if type(a) == "table" then return lookAtPoint(a.X, a.Y, a.Z, b) end
    return lookAtPoint(a, b, c, speed)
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
  -- WaitForRotation(timeout): waits until the current LookAt / SetRotation is finished.
  WaitForRotation = function(timeout)
    local t = 0
    while native.cameraMoving() and not native.camTracking() do
      waitTicks(1)
      t = t + 1
      if timeout and t >= timeout * 20 then return false end
    end
    return true
  end,
  -- GetRotation(): yaw, pitch of the player (pitch 90 = straight down).
  GetRotation = function() local i = native.playerInfo(); return i.yaw, i.pitch end,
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
    if origin == nil then return raycastResult(native.raycast(20)) end
    if type(origin) == "number" then return raycastResult(native.raycast(origin)) end
    local len = direction.Magnitude
    local u = direction.Unit
    return raycastResult(native.raycast(origin.X, origin.Y, origin.Z, u.X, u.Y, u.Z, len))
  end,
  GetInfo = function() return native.worldInfo() end,
  GetChildren = function() return {} end,
}, function(k)
  if not native.inGame() then return nil end
  local w = native.worldInfo()
  if k == "Time" then return w.time end
  if k == "ClockTime" then return ((w.time / 1000) + 6) % 24 end
  if k == "Day" then return w.day end
  if k == "IsDay" then return w.time < 12500 or w.time > 23500 end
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
local hudWatchers = {}
local hudWatching = false
local function watchHud(fn)
  hudWatchers[#hudWatchers + 1] = fn
  if hudWatching then return end
  hudWatching = true
  connect("tick", function()
    if not native.inGame() then return end
    for _, w in ipairs(hudWatchers) do
      local ok, err = pcall(w)
      if not ok then native.log("WARN", tostring(err)) end
    end
  end)
end
local function seconds(v, default) return math.floor((tonumber(v) or default) * 20 + 0.5) end

local function sidebarData()
  local s = native.sidebar()
  if not s then return nil end
  local lines = {}
  for i, l in ipairs(s.Lines) do lines[i] = l.Text end
  s.Text = lines
  return s
end
local SidebarChanged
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
SidebarChanged = Signal.new(function()
  local last = ""
  watchHud(function()
    local s = sidebarData()
    local key = s and (s.Title .. "\0" .. table.concat(s.Text, "\0")) or ""
    if key ~= last then
      last = key
      SidebarChanged:Fire(s)
    end
  end)
end)
SidebarService.OnChange = SidebarChanged

local function teamOf(p)
  if type(p) == "table" then p = p.Name end
  return native.sbPlayerTeam(tostring(p))
end
service("ScoreboardService", {
  -- GetObjectives(): {Name, DisplayName, Criteria, RenderType, Slots = {"sidebar", "list", ...}} for every objective.
  GetObjectives = function() return native.sbObjectives() end,
  GetObjective = function(name) return native.sbObjective(tostring(name)) end,
  -- GetDisplayed(slot): the objective name shown in "sidebar", "list" (Tab) or "below_name", or nil.
  GetDisplayed = function(slot) return native.sbDisplayed(tostring(slot or "sidebar")) end,
  -- GetScores(objective): {Owner, Text, Score, ScoreText, Hidden} for every entry, highest score first.
  GetScores = function(objective) return native.sbScores(tostring(objective)) end,
  -- GetScore(player, objective): the number, or nil. player = a name or an entity.
  GetScore = function(p, objective)
    if type(p) == "table" then p = p.Name end
    return native.sbScore(tostring(p), tostring(objective))
  end,
  -- GetTeams(): {Name, DisplayName, Prefix, Suffix, Color, Players = {names}} for every team.
  GetTeams = function() return native.sbTeams() end,
  -- GetTeam(player): the team of a player (a name or an entity), or nil.
  GetTeam = teamOf,
  -- IsTeammate(player): true when the player is in your team.
  IsTeammate = function(p)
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

local OnBarAdded, OnBarRemoved, OnBarChanged
local function watchBars()
  local last = {}
  watchHud(function()
    local now = {}
    for _, d in ipairs(native.bossBars()) do
      now[d.Id] = d
      local old = last[d.Id]
      if not old then OnBarAdded:Fire(d)
      elseif old.Name ~= d.Name or math.abs(old.Progress - d.Progress) > 1e-4 or old.Color ~= d.Color then OnBarChanged:Fire(d, old) end
    end
    for id, d in pairs(last) do if not now[id] then OnBarRemoved:Fire(d) end end
    last = now
  end)
end
local barsWatched = false
local function barSignal() return Signal.new(function() if not barsWatched then barsWatched = true; watchBars() end end) end
OnBarAdded, OnBarRemoved, OnBarChanged = barSignal(), barSignal(), barSignal()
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
local OnActionBar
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
OnActionBar = Signal.new(function()
  local lastText, lastTime = nil, 0
  watchHud(function()
    local h = native.hudState()
    if h.actionbarTime > lastTime or (h.actionbarTime > 0 and h.actionbar ~= lastText) then OnActionBar:Fire(h.actionbar) end
    lastText, lastTime = h.actionbar, h.actionbarTime
  end)
end)
ActionBarService.OnMessage = OnActionBar

-- Titles: the big text in the middle of the screen.
local OnTitle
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
OnTitle = Signal.new(function()
  local lastTitle, lastTime = nil, 0
  watchHud(function()
    local h = native.hudState()
    if h.titleTime > lastTime or (h.titleTime > 0 and h.title ~= lastTitle) then OnTitle:Fire(h.title, h.subtitle) end
    lastTitle, lastTime = h.title, h.titleTime
  end)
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
DialogObj.__index = DialogObj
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
  if b and b.Callback then b.Callback(values) end
  d.ButtonClicked:Fire(b and b.Label or action, values)
end)
connect("dialogclosed", function(id)
  local d = localDialogs[id]
  if not d then return end
  localDialogs[id] = nil
  d.Closed:Fire()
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

local OnDialogOpened, OnDialogClosed
local dialogWatching = false
local function watchDialogs()
  if dialogWatching then return end
  dialogWatching = true
  local lastId = nil
  connect("tick", function()
    local d = native.dialogGet()
    local id = d and d.Id
    if id ~= lastId then
      if lastId then OnDialogClosed:Fire() end
      if d then OnDialogOpened:Fire(d) end
      lastId = id
    end
  end)
end
OnDialogOpened = Signal.new(watchDialogs)
OnDialogClosed = Signal.new(watchDialogs)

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
local function waitResult(ticks)
  for _ = 1, ticks do
    local g = native.craftInfo()
    if g and g.Result and not g.Result.empty then return true end
    waitTicks(1)
  end
  return false
end
local CraftingService = service("CraftingService", {
  -- GetGrid(): {Type = "inventory" or "crafting_table", Width, Height, Grid = {item ids, "" = empty}, Result = item}
  -- or nil when another window (chest...) is open.
  GetGrid = function()
    local g = native.craftInfo()
    if g then g.Result = itemObj(g.Result) end
    return g
  end,
  IsTableOpen = function() local g = native.craftInfo(); return g ~= nil and g.Type == "crafting_table" end,
  -- GetRecipes(item?, craftableOnly?): recipes from your recipe book that fit the open grid:
  -- {Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}. No item = all of them.
  GetRecipes = function(item, craftableOnly) return list(recipesFor(item, craftableOnly, false)) end,
  -- CanCraft(item): true when you have the items for it and it fits the open grid. Second value: needs a crafting table.
  CanCraft = function(item)
    if #recipesFor(item, true, false) > 0 then return true, false end
    return false, #recipesFor(item, true, true) > 0
  end,
  -- FastCraft(item, count?): crafts with the recipe book, like clicking the recipe there. count = how many items
  -- you want (default: one craft), or "all". Returns how many were made. 2x2 recipes work without opening anything.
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
    local before = ItemService.CountItem(first.Result)
    local made = 0
    while made < want do
      local r = recipesFor(item, true, false)[1]
      if not r then break end
      native.craftPlace(r.Id, all)
      if not waitResult(20) then break end
      native.craftTake(all)
      waitTicks(2)
      local now = ItemService.CountItem(first.Result) - before
      if now <= made then break end
      made = now
    end
    native.craftClear()
    return made
  end,
  -- SlotCraft(slots, take?): puts items into the grid yourself. slots = {[1] = "oak_planks", [4] = "oak_planks"};
  -- grid slots are numbered left to right, top to bottom (1-4 in the inventory, 1-9 in a crafting table), nil = empty.
  -- Takes the result unless take is false. Returns the result item (or nil when nothing matches the pattern).
  SlotCraft = function(slots, take)
    check(type(slots) == "table", "CraftingService.SlotCraft: give a table like {[1] = \"oak_planks\", [4] = \"oak_planks\"}")
    native.craftClear()
    waitTicks(1)
    for i = 1, 9 do
      if slots[i] ~= nil then
        local placed = native.craftFill(i, itemKey(slots[i]), 1)
        if placed < 1 then native.craftClear() rawerror("CraftingService.SlotCraft: no " .. tostring(slots[i]) .. " in the inventory", 2) end
      end
    end
    if not waitResult(20) then native.craftClear() return nil end
    local result = itemObj(native.craftInfo().Result)
    if take ~= false then native.craftTake(false) native.craftClear() end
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
connect("tick", function(n) if Heartbeat.list[1] then Heartbeat:Fire(0.05, n) end end)
local RunService = service("RunService", {
  Delay = function(seconds, fn, ...) local args = { ... }; spawn(function() wait(seconds); fn(unpack(args)) end) end,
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
-- (e.g. Services.UserInputService.Click(Enum.UserInputType.MouseButton2) with the rod in hand).
local OnBite, OnCatch
local fishWatching = false
local function watchFish()
  if fishWatching then return end
  fishWatching = true
  spawn(function()
    local wasBiting, bitAt = false, -1000
    while true do
      local h = native.inGame() and native.fishState() or nil
      local biting = h ~= nil and h.biting
      if biting and not wasBiting then bitAt = ticks(); OnBite:Fire() end
      -- Hook gone while (or right after) a fish was biting = the fish was pulled out.
      if h == nil and (wasBiting or ticks() - bitAt <= 20) and bitAt > 0 then bitAt = -1000; OnCatch:Fire() end
      wasBiting = biting
      waitTicks(1)
    end
  end)
end
OnBite = Signal.new(watchFish)
OnCatch = Signal.new(watchFish)
local FishService = service("FishService", {
  -- GetHook(): nil without a cast rod, otherwise {Position, InWater, Biting, Hooked}.
  GetHook = function()
    local h = native.fishState()
    if h then return { Position = Vector3.new(h.x, h.y, h.z), InWater = h.inWater, Biting = h.biting, Hooked = h.hooked } end
  end,
  IsBiting = function() local h = native.fishState(); return h ~= nil and h.biting end,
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
  Pathfind = function(a, b, c, opts)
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
  IsTableOpen = function() return (pcall(native.enchantOptions)) end,
  GetOptions = function()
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
  -- Disconnect(): leaves the world or server (next tick). Connect("play.example.com"): joins a server from the menu.
  Disconnect = function() return native.serverDisconnect() end,
  Connect = function(address) return native.serverConnect(tostring(address)) end,
  -- Reconnect(): joins the last server again (after Disconnect or a kick).
  Reconnect = function()
    local last = native.serverInfo().last
    check(last ~= "", "Reconnect: no server was joined yet")
    if native.inGame() then native.serverDisconnect() repeat waitTicks(1) until not native.inGame() waitTicks(10) end
    return native.serverConnect(last)
  end,
})

-- ---------------------------------------------------------------------------
-- WorldService: time, weather, dimension, biome and light.
service("WorldService", {
  -- GetExplosionDamage(pos, power?, entity?): the damage an explosion at pos does to the entity (default: you), worked
  -- out like the server: distance, blocks in the way, difficulty, armor, protection and resistance. power: end crystal 6
  -- (default), respawn anchor and bed 5, TNT 4, creeper 3. For CrystalAura: place where it hurts the target, not you.
  GetExplosionDamage = function(pos, power, entity)
    local x, y, z = xyz(pos, nil, nil, "GetExplosionDamage")
    return native.explosionDamage(x, y, z, power or 6, entity and (type(entity) == "table" and entity.Id or entity) or nil) or 0
  end,
  GetTime = function() return native.worldInfo().time end,          -- 0-24000 (0 = sunrise, 6000 = noon, 18000 = midnight)
  GetDay = function() return native.worldInfo().day end,
  IsDay = function() local t = native.worldInfo().time; return t < 12542 or t > 23460 end,
  IsNight = function() local t = native.worldInfo().time; return t >= 12542 and t <= 23460 end,
  IsRaining = function() return native.worldInfo().raining end,
  IsThundering = function() return native.worldInfo().thundering end,
  GetDimension = function() return native.worldInfo().dimension end,  -- "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"
  GetBiome = function(a, b, c)
    if a == nil then return native.worldInfo().biome end
    local x, y, z = xyz(a, b, c, "GetBiome")
    local _, _, _, biome = native.lightAt(x, y, z)
    return biome
  end,
  -- GetLight(pos): light level 0-15 there (max of block and sky light), plus block light and sky light.
  GetLight = function(a, b, c)
    local x, y, z
    if a == nil then local i = native.playerInfo() x, y, z = i.x, i.y, i.z else x, y, z = xyz(a, b, c, "GetLight") end
    return native.lightAt(x, y, z)
  end,
  -- CanMobsSpawn(pos): block light 0 (mobs spawn in the dark since 1.18).
  CanMobsSpawn = function(a, b, c)
    local x, y, z = xyz(a, b, c, "CanMobsSpawn")
    local _, blockLight = native.lightAt(x, y, z)
    return blockLight == 0
  end,
})

-- ---------------------------------------------------------------------------
-- WaypointService: named places, saved between games (per world/server).
local function wpKey()
  local i = native.serverInfo()
  local where = i.address ~= "" and i.address or "single"
  return "waypoints:" .. where .. ":" .. (native.inGame() and native.worldInfo().dimension or "")
end
local function wpLoad() return Services.StorageService.Get(wpKey(), {}) end
local function wpSave(t) Services.StorageService.Set(wpKey(), t) end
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
  -- GetAll(): list of {Name, Position, Distance}, nearest first.
  GetAll = function()
    local me = native.inGame() and Services.PlayerService.GetPosition() or Vector3.new(0, 0, 0)
    local out = {}
    for n, w in pairs(wpLoad()) do
      local pos = Vector3.new(w[1], w[2], w[3])
      out[#out + 1] = { Name = n, Position = pos, Distance = (pos - me).Magnitude }
    end
    table.sort(out, function(a, b) return a.Distance < b.Distance end)
    return list(out)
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
      svc[k] = function(a, ...) if a == svc then return fn(...) end return fn(a, ...) end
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
I.javaProxy = proxy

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
local function pretty(v, ind)
  ind = ind or ""
  if type(v) ~= "table" or I.isVector3(v) then return I.jsonEncode(v) end
  local n = #v
  local isList = n > 0 or next(v) == nil
  if isList then for k in pairs(v) do if type(k) ~= "number" then isList = false break end end end
  local inner = ind .. "  "
  local parts = {}
  if isList then
    if n == 0 then return "[]" end
    for i = 1, n do parts[i] = inner .. pretty(v[i], inner) end
    return "[\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "]"
  end
  local keys = {}
  for k, x in pairs(v) do if type(x) ~= "function" then keys[#keys + 1] = k end end
  table.sort(keys, function(a, b) return tostring(a) < tostring(b) end)
  for i, k in ipairs(keys) do parts[i] = inner .. I.jsonEncode(tostring(k)) .. ": " .. pretty(v[k], inner) end
  if #parts == 0 then return "{}" end
  return "{\n" .. table.concat(parts, ",\n") .. "\n" .. ind .. "}"
end
local function cfgPath(name)
  name = tostring(name)
  if not name:find("%.%w+$") then name = name .. ".json" end
  return name
end
local function fill(t, defaults)
  for k, v in pairs(defaults) do
    if t[k] == nil then t[k] = v
    elseif type(v) == "table" and type(t[k]) == "table" and not I.isVector3(v) then fill(t[k], v) end
  end
  return t
end
local FileService
FileService = service("FileService", {
  ReadFile = function(path) return native.fileRead(tostring(path)) end,
  WriteFile = function(path, text) native.fileWrite(tostring(path), tostring(text), false) end,
  AppendFile = function(path, text) native.fileWrite(tostring(path), tostring(text), true) end,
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
  MakeFolder = function(path) native.fileMkdir(tostring(path)) end,
  Delete = function(path) return native.fileDelete(tostring(path)) end,
  Move = function(from, to) native.fileMove(tostring(from), tostring(to)) end,
  -- ReadJSON(path, default): the decoded value, or default when the file is missing or broken.
  ReadJSON = function(path, default)
    local s = native.fileRead(tostring(path))
    if not s then return default end
    local ok, v = pcall(I.jsonDecode, s)
    if ok and v ~= nil then return v end
    native.log("WARN", "FileService.ReadJSON: " .. tostring(path) .. " is not valid JSON")
    return default
  end,
  WriteJSON = function(path, value) native.fileWrite(tostring(path), pretty(value) .. "\n", false) end,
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
  GetItemData = function(slot) return itemData(native.itemEditGet(slot or native.selectedSlot())) end,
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
  GetEnchantmentList = function() return list(native.itemEditEnchantments()) end,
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

-- VersionService: which Minecraft version and client brand servers see. Reset (End) puts back the real ones.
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
  -- GetRealVersion(): the real version name and protocol, e.g. "26.3", 775.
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
-- HttpService: download only. GET requests to http(s) URLs; nothing about you or the game is sent.
local JSON_ESC = { ['"'] = '\\"', ['\\'] = '\\\\', ['\n'] = '\\n', ['\r'] = '\\r', ['\t'] = '\\t', ['\b'] = '\\b', ['\f'] = '\\f' }
local function jsonEncode(v, seen)
  local t = type(v)
  if v == nil then return "null" end
  if t == "boolean" then return tostring(v) end
  if t == "number" then
    if v ~= v or v == math.huge or v == -math.huge then return "null" end
    if v == floor(v) and math.abs(v) < 1e15 then return string.format("%d", v) end
    return string.format("%.14g", v)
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

local function httpRequest(url, method, body, headers)
  check(type(url) == "string", "Http: expected a URL string")
  if type(body) == "table" then body = jsonEncode(body) end
  if body ~= nil then body = tostring(body) end
  local id = native.httpStart(url, method, body, headers and next(headers) and jsonEncode(headers) or nil)
  while true do
    local ok, status, body, headers = native.httpPoll(id)
    if ok ~= nil then
      if not ok then return { Success = false, StatusCode = 0, StatusMessage = tostring(status), Body = "", Headers = {} } end
      return { Success = status >= 200 and status < 300, StatusCode = status, StatusMessage = "HTTP " .. status, Body = body, Headers = headers }
    end
    waitTicks(1)
  end
end
local function httpFail(r) return r.StatusCode > 0 and ("HTTP " .. r.StatusCode) or r.StatusMessage end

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
  -- Get(url) -> {Success, StatusCode, StatusMessage, Body, Headers}. Never errors.
  Get = function(url) return httpRequest(url) end,
  -- RequestAsync({Url, Method = "POST", Body = text or table (sent as JSON), Headers = {...}})
  --   -> {Success, StatusCode, StatusMessage, Body, Headers}. Methods: GET, POST, PUT, PATCH, DELETE, HEAD.
  RequestAsync = function(opts)
    check(type(opts) == "table" and (opts.Url or opts.url), "RequestAsync: expected {Url = \"https://...\"}")
    return httpRequest(opts.Url or opts.url, opts.Method or opts.method, opts.Body or opts.body, opts.Headers or opts.headers)
  end,
  -- PostAsync(url, data, contentType?, headers?) -> the answer body. data: text, or a table (sent as JSON).
  -- Errors when the request fails or the status is not 2xx.
  PostAsync = function(url, data, contentType, headers)
    headers = headers or {}
    if contentType then headers["Content-Type"] = I.isEnumItem(contentType) and contentType.Value or tostring(contentType) end
    local r = httpRequest(url, "POST", data, headers)
    if not r.Success then rawerror("PostAsync failed: " .. httpFail(r) .. (r.Body ~= "" and (": " .. r.Body:sub(1, 200)) or ""), 2) end
    return r.Body
  end,
  -- Post(url, data, headers?) -> {Success, StatusCode, StatusMessage, Body, Headers}. Never errors.
  Post = function(url, data, headers) return httpRequest(url, "POST", data, headers) end,
  -- PostJson(url, table) -> the answer decoded from JSON (or nil when it is empty).
  PostJson = function(url, t)
    local r = httpRequest(url, "POST", jsonEncode(t), { ["Content-Type"] = "application/json" })
    if not r.Success then rawerror("PostJson failed: " .. httpFail(r) .. (r.Body ~= "" and (": " .. r.Body:sub(1, 200)) or ""), 2) end
    if r.Body == "" then return nil end
    local ok, v = pcall(jsonDecode, r.Body)
    return ok and v or r.Body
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
    spawn(function()
      local r = httpRequest(url)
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
local OnEffectAdded, OnEffectRemoved, OnEffectChanged
local effectsWatching = false
local function watchEffects()
  if effectsWatching then return end
  effectsWatching = true
  spawn(function()
    local last = {}
    while true do
      local now = {}
      for _, e in ipairs(currentEffects()) do now[e.Id] = e end
      for id, e in pairs(now) do
        local o = last[id]
        if not o then OnEffectAdded:Fire(e)
        elseif o.Level ~= e.Level or e.Ticks > o.Ticks + 1 then OnEffectChanged:Fire(e, o) end
      end
      for id, o in pairs(last) do if not now[id] then OnEffectRemoved:Fire(o) end end
      last = now
      waitTicks(1)
    end
  end)
end
OnEffectAdded = Signal.new(watchEffects)
OnEffectRemoved = Signal.new(watchEffects)
OnEffectChanged = Signal.new(watchEffects)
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
  if BillboardMethods[k] then return BillboardMethods[k] end
  return rawget(self, "_props")[k]
end
function BillboardMethods:SetTarget(target, a, b) bbTarget(rawget(self, "_id"), target, a, b) end
function BillboardMethods:Remove() native.bbRemove(rawget(self, "_id")) end
BillboardMethods.Destroy = BillboardMethods.Remove

local function newBillboard(opts, target, a, b)
  local id = native.bbNew()
  local self = setmetatable({ _id = id, _props = {} }, BillboardMT)
  bbTarget(id, target, a, b)
  for k, v in pairs(type(opts) == "table" and opts or {}) do applyBB(self, k, v) end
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
      local self = newBillboard(y, 0, 0, 0)
      native.bbSet(rawget(self, "_id"), "Block", x.X, x.Y, x.Z)
      return self
    end
    return newBillboard(opts, x, y, z)
  end,
  AddPoint = function(pos, opts) return newBillboard(opts, pos) end,
  Clear = function() native.bbClear() end,
  Count = function() return native.bbCount() end,
})

-- PlayerService: health stats in one call, plus a few shortcuts.
Services.PlayerService.GetHealthStats = function()
  local i = native.playerInfo()
  return { Health = i.health, MaxHealth = i.maxHealth, Absorption = i.absorption, Hunger = i.food,
    Saturation = i.saturation, Armor = i.armor, XPLevel = i.xpLevel, XPProgress = i.xpProgress }
end
Services.PlayerService.GetAbsorption = function() return native.playerInfo().absorption end
Services.PlayerService.GetFood = function() return native.playerInfo().food end
Services.PlayerService.IsHungry = function(below)
  if below == Services.PlayerService then below = nil end
  return native.playerInfo().food < (tonumber(below) or 20)
end
Services.PlayerService.GetEffects = function() return currentEffects() end

-- (in a function: the main chunk is out of local variable slots)
;(function()
-- ---------------------------------------------------------------------------
-- Luancher: the Luancher menu and console, logs in the chat, and MLua (run code from a string).
do
local OnMenuOpen, OnConsoleOpen = Signal.new(), Signal.new()
local OnConsoleLog = Signal.new()
-- Handlers of OnConsoleLog may print: their lines are not sent to OnConsoleLog again (no loop).
local quietLog = I.quietLog
function OnConsoleLog:Fire(...)
  local i, list = 1, self.list
  while i <= #list do
    local h = list[i]
    if not h.c.Connected then table.remove(list, i) else
      local fn = h.fn
      spawn(function(...) quietLog[coroutine.running()] = true; return fn(...) end, ...)
      i = i + 1
    end
  end
end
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
function MLua.Load(code)
  if code == MLua then code = nil end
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
-- OnConsoleLog(message, type, source): a console line; type is "print", "warn" or "error", source the script name.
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
function Title.Set(text)
  if text == Title then text = nil end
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
function Window.SetFullscreen(on)
  on = un(on, nil)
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
Services.PlayerService.Click = function(button)
  if button == Services.PlayerService then button = nil end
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
-- Attack(entity?): hits that entity, or the one under the crosshair. Returns true when something was hit.
Services.PlayerService.Attack = function(entity)
  if entity == Services.PlayerService then entity = nil end
  if entity ~= nil then return Services.EntityService.Attack(entity) end
  return (native.attack())
end
-- Interact(entity?): right click on that entity, or on what is under the crosshair (entity or block).
Services.PlayerService.Interact = function(entity)
  if entity == Services.PlayerService then entity = nil end
  if entity ~= nil then return Services.EntityService.EntityInteract(entity) end
  return (native.interact())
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
  return native.containerClick(slot, tonumber(button), mode)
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
  if item == nil then return native.selectedSlot() end
  if type(item) == "number" then return item end
  if type(item) == "table" and item.Slot then return item.Slot end
  rawerror(what .. ": give a slot number or an item from ItemService", 3)
end
-- GetNbt(item?, asTable?): the item's NBT (item = slot number or item object; nothing = the held item).
-- GetNbt() -> '{count:1,id:"minecraft:diamond_sword",components:{...}}'; GetNbt(1, true) -> a table.
Services.ItemService.GetNbt = function(item, asTable, extra)
  if item == IS then item, asTable = asTable, extra end
  if item == true then item, asTable = nil, true end
  return native.itemNbt(slotOf(item, "GetNbt"), asTable == true)
end
-- GetNbtTable(item?): the same as GetNbt(item, true).
Services.ItemService.GetNbtTable = function(item) if item == IS then item = nil end return native.itemNbt(slotOf(item, "GetNbtTable"), true) end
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
Services.ItemService.ToSnbt = function(t) if t == IS then t = nil end return toSnbt(t) end
Services.ItemService.IsValidNbt = function(text)
  if text == IS then text = nil end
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
    return out
  end,
  GetFreeSlotCount = function() return #Services.InventoryService.GetFreeSlots() end,
  -- IsFull(): no empty slot in the hotbar and backpack.
  IsFull = function() return #Services.InventoryService.GetFreeSlots() == 0 end,
  -- GetHotbar(): items of slots 1-9 (empty slots are items with Empty = true).
  GetHotbar = function() local all, out = allItems(), {} for i = 1, 9 do out[i] = all[i] end return out end,
  -- GetBackpack(): items of slots 10-36.
  GetBackpack = function() local all, out = allItems(), {} for i = 10, 36 do out[#out + 1] = all[i] end return out end,
  -- GetArmor(): {Head, Chest, Legs, Feet}; a missing piece is nil.
  GetArmor = function()
    local all = allItems()
    local function n(it) if it and not it.Empty then return it end end
    return { Head = n(all[40]), Chest = n(all[39]), Legs = n(all[38]), Feet = n(all[37]) }
  end,
  GetOffhand = function() local it = allItems()[41] if it and not it.Empty then return it end end,
  -- FindAll(q): every stack that matches (same queries as ItemService.FindItem).
  FindAll = function(q) local out = {} for _, it in ipairs(allItems()) do if matches(it, q) then out[#out + 1] = it end end return out end,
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
  if not ItemMT.__index.IsDamageable(it) then return nil end
  local left = it.Durability or it.MaxDurability
  return left, it.MaxDurability, left * 100 / it.MaxDurability
end
ItemMT.__index.IsLowDurability = function(it, percent)
  local _, _, p = ItemMT.__index.GetDurability(it)
  return p ~= nil and p <= (percent or 10)
end
-- ItemService.GetDurability(slot?): left, max, percent of the item in a slot (the held item when nil).
Services.ItemService.GetDurability = function(slot)
  local it = slot == nil and Services.ItemService.GetHeldItem() or Services.ItemService.GetItem(slot)
  if not it or it.Empty then return nil end
  return it:GetDurability()
end
-- InventoryService.GetDamagedItems(percent?): every item at or under percent durability (default 100 = any wear),
-- the most worn first. Armor and the offhand count too.
Services.InventoryService.GetDamagedItems = function(percent)
  local out = {}
  for _, it in ipairs(allItems()) do
    local left, max, p = it:GetDurability()
    if p and left < max and p <= (percent or 100) then out[#out + 1] = it end
  end
  table.sort(out, function(a, b) return a.DurabilityPercent < b.DurabilityPercent end)
  return out
end
ItemMT.__index.Drop = function(it, all) return Services.InventoryService.Drop(it.Slot, all) end
ItemMT.__index.Equip = function(it, hotbar) return Services.InventoryService.EquipItem(it, hotbar) end
ItemMT.__index.MoveTo = function(it, slot, count) return Services.InventoryService.MoveItem(it.Slot, slot, count) end
ItemMT.__index.CountAll = function(it) return Services.ItemService.CountItem(it) end
ItemMT.__index.IsArmor = function(it) return it.EquipSlot ~= nil and it.EquipSlot ~= "MainHand" and it.EquipSlot ~= "OffHand" end
ItemMT.__index.IsFood = function(it) return it.Food ~= nil end
ItemMT.__index.IsTool = function(it) return it.ToolType ~= nil and it.ToolType ~= "none" end
ItemMT.__index.IsWeapon = function(it) return it.Kind == "sword" or it.Kind == "bow" or it.Kind == "crossbow" or it.Kind == "trident" or it.Kind == "mace" or (it.AttackDamage or 0) > 1 end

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
