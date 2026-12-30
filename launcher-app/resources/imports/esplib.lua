-- Draw boxes, labels and tracers for matching entities or blocks.
-- Example
--   local ESP = require("esplib")
--   local function monsters(e) return e.TypeName == "Monster" end
--   local view = ESP.new({ Filter = monsters, MaxDistance = 32 })
--   view:Start()
--   print("Nearby monsters", view:Count())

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

local function validate(opts, caller)
  if opts == nil then return end
  assert(type(opts) == "table", caller .. ": expected an options table")
  for _, key in ipairs({"Interval", "MaxDistance", "Limit", "Thickness"}) do
    local v = opts[key]
    assert(v == nil or type(v) == "number" and v >= 0 and v < math.huge, caller .. ": invalid " .. key)
  end
  assert(not opts.Filter or type(opts.Filter) == "function", caller .. ": expected a Filter function")
end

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
  local ok, err = pcall(function()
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
  end)
  if not ok then self:Remove() error("ESP.Add: " .. tostring(err), 2) end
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
  validate(opts, "ESP.Add")
  assert(e, "ESP.Add: give an entity")
  local o = {}
  for k, v in pairs(DEFAULTS) do o[k] = v end
  for k, v in pairs(opts or {}) do o[k] = v end
  return build(e, o)
end

-- ESP.new(opts): an ESP for every entity that passes opts.Filter (default: monsters, players and animals).
function ESP.new(opts)
  validate(opts, "ESP.new")
  local self = setmetatable({ opts = {}, items = {}, running = false }, ESP)
  for k, v in pairs(DEFAULTS) do self.opts[k] = v end
  for k, v in pairs(opts or {}) do self.opts[k] = v end
  return self
end

function ESP:Set(key, value)
  assert(type(key) == "string" and key ~= "", "ESP.Set: expected an option name")
  if key == "Interval" or key == "MaxDistance" then
    assert(value ~= nil, "ESP.Set: expected a number for " .. key)
  elseif key == "Blocks" and self.opts.Blocks then
    assert(type(value) == "table" and #value > 0, "ESP.Set: expected a non-empty Blocks list")
  end
  validate({[key]=value}, "ESP.Set")
  local old = self.opts[key]
  self.opts[key] = value
  local ok, err = pcall(self.Rebuild, self)
  if not ok then
    self.opts[key] = old
    error("ESP.Set: " .. tostring(err), 2)
  end
end

local function clearItems(self)
  for id, it in pairs(self.items) do it:Remove() self.items[id] = nil end
end

local function refresh(self, caller)
  local generation = self.generation
  local ok, err = pcall(self.Refresh, self)
  if not ok then
    if self.generation == generation then self:Stop() end
    error(caller .. ": " .. tostring(err), 2)
  end
end

function ESP:Rebuild()
  clearItems(self)
  if self.running then refresh(self, "ESP.Rebuild") end
end

local function defaultFilter(e)
  return e.TypeName == "Monster" or e.TypeName == "Player" or e.TypeName == "Animal"
end

function ESP:Refresh()
  local generation = self.generation
  if not run.IsInGame() then return clearItems(self) end
  local o = self.opts
  local filter = o.Filter or defaultFilter
  local seen = {}
  local me = Services.PlayerService.GetName()
  for _, e in es.GetEntities({ range = o.MaxDistance }) do
    local show = e.Name ~= me and not e.Ghost and filter(e)
    if generation ~= self.generation then return end
    if show then
      seen[e.Id] = true
      local old = self.items[e.Id]
      if old and old.entity.UUID ~= e.UUID then old:Remove() old = nil end
      if not old then self.items[e.Id] = build(e, o) end
    end
  end
  for id, it in pairs(self.items) do
    if not seen[id] then it:Remove() self.items[id] = nil end
  end
end

function ESP:Start()
  if self.running then return self end
  self.running = true
  local generation = self.generation
  refresh(self, "ESP.Start")
  if self.generation ~= generation then return self end
  self.conn = run.Heartbeat:Connect(function()
    if run.GetTick() % math.max(1, math.floor(self.opts.Interval)) == 0 then refresh(self, "ESP.Start") end
  end)
  return self
end

function ESP:Stop()
  self.running = false
  self.generation = (self.generation or 0) + 1
  if self.conn then self.conn:Disconnect() self.conn = nil end
  clearItems(self)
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
  local ok, err = pcall(function()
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
  end)
  if not ok then self:Remove() error("ESP.AddBlock: " .. tostring(err), 2) end
  return self
end
BlockItem.Remove = Item.Remove
BlockItem.Destroy = Item.Remove

-- ESP.AddBlock(block, opts): ESP for one block (stays until :Remove()).
function ESP.AddBlock(b, opts)
  validate(opts, "ESP.AddBlock")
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
  validate(opts, "ESP.Blocks")
  assert(type(opts) == "table" and type(opts.Blocks) == "table" and #opts.Blocks > 0,
    "ESP.Blocks: give { Blocks = { \"beacon\", ... } }")
  local self = setmetatable({ opts = {}, items = {}, running = false }, BlockESP)
  for k, v in pairs(BLOCK_DEFAULTS) do self.opts[k] = v end
  for k, v in pairs(opts) do self.opts[k] = v end
  return self
end

function BlockESP:Refresh()
  local generation = self.generation
  if not run.IsInGame() then return clearItems(self) end
  local o = self.opts
  local seen = {}
  for _, b in blocks.FindBlocks(o.Blocks, o.MaxDistance, o.Limit) do
    local show = not o.Filter or o.Filter(b)
    if generation ~= self.generation then return end
    if show then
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
