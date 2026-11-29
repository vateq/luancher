-- xray.lua: X toggles x-ray with full brightness. The window (K = cursor) picks the ores, the transparency
-- of the rest of the world, block highlights and ESP labels (BillboardService) with a counter. Choices are saved.
-- X-ray works on every rendered block (also water, lava and chests). Note: x-ray is cheating on servers.
local Create = Services.InstanceService.Create
local blocks, render, bbs = Services.Blocks, Services.RenderService, Services.BillboardService
local ACCENT = Color3.fromHex("#3DDC84")

-- name in the window, blocks, highlight color, ESP label
local ORES = {
  { "Diamonds", { "diamond_ore", "deepslate_diamond_ore" }, Color3.fromRGB(80, 220, 255), true },
  { "Ancient debris", { "ancient_debris" }, Color3.fromRGB(150, 90, 60), true },
  { "Gold", { "gold_ore", "deepslate_gold_ore", "nether_gold_ore" }, Color3.fromRGB(255, 210, 60) },
  { "Iron", { "iron_ore", "deepslate_iron_ore" }, Color3.fromRGB(220, 180, 150) },
  { "Emeralds", { "emerald_ore", "deepslate_emerald_ore" }, Color3.fromRGB(60, 230, 110), true },
  { "Redstone", { "redstone_ore", "deepslate_redstone_ore" }, Color3.fromRGB(240, 50, 50) },
  { "Lapis", { "lapis_ore", "deepslate_lapis_ore" }, Color3.fromRGB(50, 90, 230) },
  { "Copper", { "copper_ore", "deepslate_copper_ore" }, Color3.fromRGB(230, 130, 80) },
  { "Coal", { "coal_ore", "deepslate_coal_ore" }, Color3.fromRGB(70, 70, 70) },
  { "Chests and spawners", { "chest", "trapped_chest", "barrel", "ender_chest", "shulker_box", "spawner", "trial_spawner", "vault" },
    Color3.fromRGB(255, 150, 40), true },
  { "Lava", { "lava" }, Color3.fromRGB(255, 100, 0) },
  { "Water", { "water" }, Color3.fromRGB(60, 120, 255) },
}
local DEFAULT_ON = { true, true, true, false, true, false, false, false, false, true, true, false }
local cfg = Services.StorageService.Get("xray", { on = DEFAULT_ON, alpha = 1, glow = true, esp = true, fullbright = true })
for i = 1, #ORES do if cfg.on[i] == nil then cfg.on[i] = DEFAULT_ON[i] end end
if cfg.esp == nil then cfg.esp = true end
local function save() Services.StorageService.Set("xray", cfg) end
local active = false
local labels = {}

local function clearLabels()
  for _, b in ipairs(labels) do b:Remove() end
  labels = {}
end

local function chosen()
  local out = {}
  for i, o in ipairs(ORES) do if cfg.on[i] then for _, id in ipairs(o[2]) do out[#out + 1] = "minecraft:" .. id end end end
  return out
end

local function apply()
  if active then
    render.SetXray(true, { blocks = chosen(), transparency = cfg.alpha })
    render.SetFullbright(cfg.fullbright)
  else
    render.SetXray(false)
    render.SetFullbright(false)
    blocks.ClearHighlights()
    clearLabels()
  end
end

-- ---------------------------------------------------------------- window
local gui = Create("LocalGui")
gui.Name = "Xray"
local win = Create("Frame", gui)
win.Size = UDim2.fromOffset(176, 346)
win.Position = UDim2.fromOffset(10, 40)
win.BackgroundColor = Color3.fromRGB(20, 24, 33)
win.Draggable = true
Create("Corner", win).CornerRadius = UDim.new(0, 6)
local stroke = Create("Stroke", win)
stroke.Color, stroke.Transparency = ACCENT, 0.6
local list = Create("Frame", win)
list.Position = UDim2.fromOffset(6, 4)
list.Size = UDim2.new(1, -12, 1, -8)
list.BackgroundTransparency = 1
list.BorderSize = 0
Create("ListLayout", list).Padding = UDim.new(0, 2)
local order = 0
local function add(cls, h, props)
  order = order + 1
  local o = Create(cls, list)
  o.Size = UDim2.new(1, 0, 0, h)
  o.LayoutOrder = order
  for k, v in pairs(props or {}) do o[k] = v end
  return o
end
local title = add("TextLabel", 12, { Text = "X-ray (X): off", TextColor = ACCENT, TextXAlignment = Enum.TextXAlignment.Left })
local onToggle = add("Toggle", 14, { Text = "Enabled" })
local counts = {}
for i, o in ipairs(ORES) do
  local t = add("Toggle", 14, { Text = o[1], TextColor = o[3] })
  t.Value = cfg.on[i]
  t.Toggled:Connect(function(v) cfg.on[i] = v save() if active then apply() end end)
  counts[i] = t
end
local alpha = add("Slider", 22, { Text = "Transparency of the rest", Min = 0.5, Max = 1, Step = 0.05, Value = cfg.alpha })
alpha.ValueChanged:Connect(function(v) cfg.alpha = v save() if active then apply() end end)
local glow = add("Toggle", 14, { Text = "Highlight ores (24 blocks)" })
glow.Value = cfg.glow
glow.Toggled:Connect(function(v) cfg.glow = v save() if not v then blocks.ClearHighlights() end end)
local esp = add("Toggle", 14, { Text = "ESP labels (rare blocks)" })
esp.Value = cfg.esp
esp.Toggled:Connect(function(v) cfg.esp = v save() if not v then clearLabels() end end)
local bright = add("Toggle", 14, { Text = "Full brightness" })
bright.Value = cfg.fullbright
bright.Toggled:Connect(function(v) cfg.fullbright = v save() if active then apply() end end)

local function setOn(v)
  active = v
  onToggle.Value = v
  title.Text = "X-ray (X): " .. (v and "ON" or "off")
  apply()
end
onToggle.Toggled:Connect(setOn)
Services.BindService.CreateBind({ bind = Enum.KeyCode.X, bindstart = function() setOn(not active) end })

-- ---------------------------------------------------------------- highlights, ESP and counters
while true do
  if active and Services.PlayerService.InGame() and (cfg.glow or cfg.esp) then
    blocks.ClearHighlights()
    clearLabels()
    for i, o in ipairs(ORES) do
      local n = 0
      if cfg.on[i] and o[2][1] ~= "lava" and o[2][1] ~= "water" then
        for _, id in ipairs(o[2]) do
          for _, b in ipairs(blocks.FindBlocks("minecraft:" .. id, 24, 64)) do
            n = n + 1
            if cfg.glow then b:Highlight(o[3]) end
            if cfg.esp and o[4] and #labels < 40 then
              labels[#labels + 1] = bbs.AddBlock(b, { Text = o[1], Color = o[3], Distance = true, MaxDistance = 48 })
            end
          end
        end
      end
      counts[i].Text = n > 0 and (o[1] .. " (" .. n .. ")") or o[1]
    end
  end
  wait(2)
end
