-- esp_shulkers.lua: ESP for every shulker box (placed blocks, in their own color) and every shulker mob.
-- Works on its own, without the ESP Library addon: RenderService boxes / tracers + BillboardService labels.
-- K turns the tracers on / off. Clear (End) removes everything.
local render, bbs, blocks, es, run =
  Services.RenderService, Services.BillboardService, Services.Blocks, Services.EntityService, Services.RunService

local RANGE = 128     -- how far to look (blocks)
local SCAN = 20       -- ticks between scans
local tracers = true

-- 16 colored shulker boxes + the plain one, each with its dye color.
local COLORS = {
  shulker_box = Color3.fromRGB(150, 110, 150), white = Color3.fromRGB(240, 240, 240), orange = Color3.fromRGB(240, 120, 20),
  magenta = Color3.fromRGB(190, 70, 180), light_blue = Color3.fromRGB(60, 180, 230), yellow = Color3.fromRGB(250, 200, 40),
  lime = Color3.fromRGB(110, 190, 25), pink = Color3.fromRGB(240, 140, 170), gray = Color3.fromRGB(70, 75, 80),
  light_gray = Color3.fromRGB(150, 150, 145), cyan = Color3.fromRGB(20, 140, 145), purple = Color3.fromRGB(120, 40, 170),
  blue = Color3.fromRGB(50, 60, 160), brown = Color3.fromRGB(115, 70, 40), green = Color3.fromRGB(85, 110, 30),
  red = Color3.fromRGB(160, 35, 35), black = Color3.fromRGB(25, 25, 30),
}
local IDS, COLOR_OF = {}, {}
for name, color in pairs(COLORS) do
  local id = name == "shulker_box" and "minecraft:shulker_box" or ("minecraft:" .. name .. "_shulker_box")
  IDS[#IDS + 1] = id
  COLOR_OF[id] = color
end
local MOB_COLOR = Color3.fromRGB(200, 120, 255)

local marks = {}   -- key -> { box, line, tag }

local function unmark(key)
  local m = marks[key]
  if not m then return end
  for _, d in pairs(m) do d:Remove() end
  marks[key] = nil
end

local function mark(key, target, color, label, isBlock)
  local m = {}
  m.box = render.DrawBox(target, { Color = color, FillTransparency = 0.75, MaxDistance = RANGE + 8 })
  if tracers then m.line = render.DrawLine("camera", target, { Color = color, MaxDistance = RANGE + 8 }) end
  if isBlock then
    m.tag = bbs.AddBlock(target, { Text = label, Distance = true, Color = color, MaxDistance = RANGE + 8 })
  else
    m.tag = bbs.AddEntity(target, { Name = true, Distance = true, Box = false, Tracer = false, Color = color, MaxDistance = RANGE + 8 })
  end
  marks[key] = m
end

local function scan()
  local seen = {}
  for _, b in blocks.FindBlocks(IDS, RANGE, 500) do
    local key = "b" .. b.X .. "," .. b.Y .. "," .. b.Z .. b.Id
    seen[key] = true
    if not marks[key] then mark(key, b, COLOR_OF[b.Id] or COLORS.shulker_box, b.Name, true) end
  end
  for _, e in es.GetEntities({ range = RANGE, type = "minecraft:shulker" }) do
    local key = "e" .. e.Id
    seen[key] = true
    if not marks[key] then mark(key, e, MOB_COLOR, nil, false) end
  end
  for key in pairs(marks) do
    if not seen[key] then unmark(key) end
  end
end

local function count() local n = 0 for _ in pairs(marks) do n = n + 1 end return n end

scan()
Services.ChatService.ActionBar("Shulker ESP: " .. count() .. " found (K = tracers)")
run.Heartbeat:Connect(function()
  if run.GetTick() % SCAN == 0 then scan() end
end)

Services.BindService.CreateBind({ bind = Enum.KeyCode.K, bindstart = function()
  tracers = not tracers
  for key in pairs(marks) do unmark(key) end   -- rebuilt on the next scan with / without tracers
  scan()
  Services.ChatService.ActionBar("Shulker tracers: " .. (tracers and "on" or "off"))
end })
