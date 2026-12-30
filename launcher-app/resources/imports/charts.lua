-- Plot a rolling history of non-negative samples in a fixed number of bars.
-- Example
--   local Charts = require("charts")
--   local gui = Services.InstanceService.Create("LocalGui")
--   local chart = Charts.Bars(gui, 8, 8, 240, 64, 16)
--   for i = 1, 16 do chart:Push(i * i) end
--   print("Showing the first sixteen squares")


local Charts = {}
local offset = UDim2.fromOffset

-- Bars(parent, x, y, width, height, capacity?, maximum?) returns a graph with Push(value) and Reset().
-- Omit maximum to scale to the largest visible sample. Reuses all Instances after construction.
function Charts.Bars(parent, x, y, width, height, capacity, maximum)
  assert(type(parent) == "table" and type(parent.IsDestroyed) == "function" and not parent:IsDestroyed(),
    "Charts.Bars: expected a live parent")
  local function finite(n) return type(n) == "number" and math.abs(n) < math.huge end
  assert(finite(x) and finite(y) and finite(width) and finite(height), "Charts.Bars: expected finite coordinates and size")
  capacity = capacity or 24
  assert(type(capacity) == "number" and capacity % 1 == 0 and capacity >= 1 and capacity <= 128,
    "Charts.Bars: expected 1 to 128 bars")
  assert(width >= capacity*2 and height >= 1, "Charts.Bars: size too small for this many bars")
  assert(maximum == nil or (type(maximum) == "number" and maximum > 0 and maximum < math.huge),
    "Charts.Bars: expected a positive maximum")
  local bars, values, pixels = {}, {}, {}
  local step = math.floor(width / capacity)
  local color = Services.RenderService.GetThemeColor()
  for i = 1, capacity do
    local bar = Services.InstanceService.Create("Frame", parent)
    bar.BackgroundColor, bar.BorderSize = color, 0
    bar.Visible = false
    bars[i] = bar
  end
  local chart = {}
  function chart:Push(value)
    assert(not parent:IsDestroyed(), "Chart.Push: the chart's parent was destroyed")
    assert(type(value) == "number" and value >= 0 and value < math.huge, "Chart.Push: expected a non-negative number")
    if #values == capacity then table.remove(values, 1) end
    values[#values+1] = value
    local top = maximum or math.max(0, unpack(values))
    if top == 0 then top = 1 end
    for i, bar in ipairs(bars) do
      local v = values[i-capacity+#values] or 0
      local h = math.floor(height * math.min(1, v/top) + 0.5)
      if pixels[i] ~= h then
        if h > 0 then
          bar.Position = offset(x+(i-1)*step, y+height-h)
          bar.Size = offset(step-1, h)
        end
        bar.Visible = h > 0
        pixels[i] = h
      end
    end
  end
  function chart:Reset()
    if parent:IsDestroyed() then return end
    values, pixels = {}, {}
    for _, bar in ipairs(bars) do bar.Visible = false end
  end
  return chart
end

return Charts
