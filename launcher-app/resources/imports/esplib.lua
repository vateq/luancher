-- esplib.lua (addon): ESP made of 3D drawings. Boxes and tracers are drawn every frame (not every tick), with
-- entity positions interpolated to the frame, so they never lag behind a moving mob. Names and health use
-- BillboardService.
--
--   local ESP = require("esplib")
--   local esp = ESP.new({ Boxes = true, Tracers = true, Names = true, Health = true, MaxDistance = 64,
--     Filter = function(e) return e.TypeName == "Monster" end })
--   esp:Start()             -- follows matching entities until esp:Stop()
--   esp:Set("Tracers", false)
--   local one = ESP.Add(Services.EntityService.GetTarget(), { Color = Color3.new(1, 1, 0) })  -- a single entity
--   one:Remove()
--
-- Blocks (BlockESP): a box, a tracer and a label on every block of the given kinds, found up to 128 blocks away.
--   local beacons = ESP.Blocks({ Blocks = { "beacon" }, Tracers = true, Color = Color3.fromRGB(80, 220, 255) }):Start()
--   local ores = ESP.Blocks({ Blocks = { Enum.Blocks.Diamond_Ore, "deepslate_diamond_ore" }, MaxDistance = 48 }):Start()
--   ESP.AddBlock(Services.Blocks.GetTargetBlock(), { Color = Color3.new(1, 0, 0) })  -- one block
local ESP = {}
ESP.__index = ESP

local es, render, bbs, run = Services.EntityService, Services.RenderService, Services.BillboardService, Services.RunService

ESP.Colors = {
  Player = Color3.fromRGB(90, 170, 255),
  Monster = Color3.fromRGB(255, 90, 90),
  Animal = Color3.fromRGB(120, 230, 140),
  Item = Color3.fromRGB(255, 210, 90),
  Other = Color3.fromRGB(200, 200, 200),
}

local DEFAULTS = {
  Boxes = true, Tracers = false, Names = true, Health = true, Distance = true,
  MaxDistance = 64, Thickness = 1.5, BoxTransparency = 0, FillTransparency = 0.85, TracerTransparency = 0.2,
  Interval = 5,  -- how often (ticks) the entity list is refreshed; drawing itself is every frame
}

local function colorOf(opts, e)
  if type(opts.Color) == "function" then return opts.Color(e) end
  if opts.Color then return opts.Color end
  return ESP.Colors[e.TypeName] or ESP.Colors.Other
end

-- One entity: a box, a tracer and a name tag.
local Item = {}
Item.__index = Item

local function build(e, opts)
  local self = setmetatable({ entity = e, opts = opts }, Item)
  local color = colorOf(opts, e)
  if opts.Boxes then
    self.box = render.DrawBox(e, { Color = color, Thickness = opts.Thickness, Transparency = opts.BoxTransparency,
      FillTransparency = opts.FillTransparency, MaxDistance = opts.MaxDistance + 8 })
  end
  if opts.Tracers then
    self.line = render.DrawLine("camera", e, { Color = color, Thickness = opts.Thickness, Transparency = opts.TracerTransparency,
      MaxDistance = opts.MaxDistance + 8 })
  end
  if opts.Names or opts.Health or opts.Distance then
    self.tag = bbs.AddEntity(e, { Name = opts.Names, Health = opts.Health, Distance = opts.Distance, Box = false,
      Tracer = false, Color = color, MaxDistance = opts.MaxDistance + 8 })
  end
  return self
end

function Item:Remove()
  if self.box then self.box:Remove() self.box = nil end
  if self.line then self.line:Remove() self.line = nil end
  if self.tag then self.tag:Remove() self.tag = nil end
end
Item.Destroy = Item.Remove

-- ESP.Add(entity, opts): ESP for one entity (stays until :Remove()).
function ESP.Add(e, opts)
  assert(e, "ESP.Add: give an entity")
  local o = {}
  for k, v in pairs(DEFAULTS) do o[k] = v end
  for k, v in pairs(opts or {}) do o[k] = v end
  return build(e, o)
end

-- ESP.new(opts): an ESP for every entity that passes opts.Filter (default: monsters, players and animals).
function ESP.new(opts)
  local self = setmetatable({ opts = {}, items = {}, running = false }, ESP)
  for k, v in pairs(DEFAULTS) do self.opts[k] = v end
  for k, v in pairs(opts or {}) do self.opts[k] = v end
  return self
end

function ESP:Set(key, value)
  self.opts[key] = value
  self:Rebuild()
end

function ESP:Rebuild()
  for id, it in pairs(self.items) do it:Remove() self.items[id] = nil end
  if self.running then self:Refresh() end
end

local function defaultFilter(e)
  return e.TypeName == "Monster" or e.TypeName == "Player" or e.TypeName == "Animal"
end

function ESP:Refresh()
  local o = self.opts
  local filter = o.Filter or defaultFilter
  local seen = {}
  local me = Services.PlayerService.GetName()
  for _, e in es.GetEntities({ range = o.MaxDistance }) do
    if e.Name ~= me and not e.Ghost and filter(e) then
      seen[e.Id] = true
      if not self.items[e.Id] then self.items[e.Id] = build(e, o) end
    end
  end
  for id, it in pairs(self.items) do
    if not seen[id] then it:Remove() self.items[id] = nil end
  end
end

function ESP:Start()
  if self.running then return self end
  self.running = true
  self:Refresh()
  self.conn = run.Heartbeat:Connect(function()
    if run.GetTick() % self.opts.Interval == 0 then self:Refresh() end
  end)
  return self
end

function ESP:Stop()
  self.running = false
  if self.conn then self.conn:Disconnect() self.conn = nil end
  for id, it in pairs(self.items) do it:Remove() self.items[id] = nil end
end

function ESP:Count()
  local n = 0
  for _ in pairs(self.items) do n = n + 1 end
  return n
end

-- ---------------------------------------------------------------- BlockESP
local blocks = Services.Blocks
local BLOCK_DEFAULTS = {
  Boxes = true, Tracers = false, Labels = true, Distance = true, MaxDistance = 64, Limit = 200,
  Thickness = 1.5, BoxTransparency = 0, FillTransparency = 0.8, TracerTransparency = 0.2,
  Interval = 20,  -- ticks between scans for new / removed blocks
}
ESP.BlockColors = {
  ["minecraft:beacon"] = Color3.fromRGB(80, 220, 255), ["minecraft:diamond_ore"] = Color3.fromRGB(90, 230, 230),
  ["minecraft:deepslate_diamond_ore"] = Color3.fromRGB(90, 230, 230), ["minecraft:ancient_debris"] = Color3.fromRGB(170, 110, 80),
  ["minecraft:spawner"] = Color3.fromRGB(255, 90, 90), ["minecraft:chest"] = Color3.fromRGB(255, 180, 60),
}
local function blockColor(opts, b)
  if type(opts.Color) == "function" then return opts.Color(b) end
  return opts.Color or ESP.BlockColors[b.Id] or Color3.fromRGB(255, 255, 255)
end
local function blockKey(b) return b.X .. "," .. b.Y .. "," .. b.Z end

local BlockItem = {}
BlockItem.__index = BlockItem
local function buildBlock(b, opts)
  local self = setmetatable({ block = b, opts = opts, id = b.Id }, BlockItem)
  local color = blockColor(opts, b)
  if opts.Boxes then
    self.box = render.DrawBox(b, { Color = color, Thickness = opts.Thickness, Transparency = opts.BoxTransparency,
      FillTransparency = opts.FillTransparency, MaxDistance = opts.MaxDistance + 8 })
  end
  if opts.Tracers then
    self.line = render.DrawLine("camera", b, { Color = color, Thickness = opts.Thickness,
      Transparency = opts.TracerTransparency, MaxDistance = opts.MaxDistance + 8 })
  end
  if opts.Labels or opts.Distance then
    local text = opts.Labels and (type(opts.Labels) == "function" and opts.Labels(b) or b.Name) or ""
    self.tag = bbs.AddBlock(b, { Text = text, Distance = opts.Distance, Color = color, MaxDistance = opts.MaxDistance + 8 })
  end
  return self
end
BlockItem.Remove = Item.Remove
BlockItem.Destroy = Item.Remove

-- ESP.AddBlock(block, opts): ESP for one block (stays until :Remove()).
function ESP.AddBlock(b, opts)
  assert(b, "ESP.AddBlock: give a block")
  local o = {}
  for k, v in pairs(BLOCK_DEFAULTS) do o[k] = v end
  for k, v in pairs(opts or {}) do o[k] = v end
  return buildBlock(b, o)
end

local BlockESP = {}
BlockESP.__index = BlockESP
ESP.BlockESP = BlockESP

-- ESP.Blocks(opts): ESP for every block of the kinds in opts.Blocks (ids, names or Enum.Blocks), refreshed every
-- opts.Interval ticks. Optional opts.Filter(block) -> bool, opts.Color (Color3 or function(block)), opts.Labels
-- (true = the block name, or function(block) -> text).
function ESP.Blocks(opts)
  assert(type(opts) == "table" and type(opts.Blocks) == "table" and #opts.Blocks > 0,
    "ESP.Blocks: give { Blocks = { \"beacon\", ... } }")
  local self = setmetatable({ opts = {}, items = {}, running = false }, BlockESP)
  for k, v in pairs(BLOCK_DEFAULTS) do self.opts[k] = v end
  for k, v in pairs(opts) do self.opts[k] = v end
  return self
end

function BlockESP:Refresh()
  local o = self.opts
  local seen = {}
  for _, b in blocks.FindBlocks(o.Blocks, o.MaxDistance, o.Limit) do
    if not o.Filter or o.Filter(b) then
      local key = blockKey(b)
      seen[key] = true
      local old = self.items[key]
      if old and old.id ~= b.Id then old:Remove() old = nil end
      if not old then self.items[key] = buildBlock(b, o) end
    end
  end
  for key, it in pairs(self.items) do
    if not seen[key] then it:Remove() self.items[key] = nil end
  end
end
BlockESP.Set = ESP.Set
BlockESP.Rebuild = ESP.Rebuild
BlockESP.Start = ESP.Start
BlockESP.Stop = ESP.Stop
BlockESP.Count = ESP.Count
-- GetBlocks(): the blocks shown now.
function BlockESP:GetBlocks()
  local out = {}
  for _, it in pairs(self.items) do out[#out + 1] = it.block end
  return out
end

return ESP
