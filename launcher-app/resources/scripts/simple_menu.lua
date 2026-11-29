-- simple_menu.lua: a small panel. M shows / hides the cursor, the panel can be dragged.
-- Uses Corner, Stroke and Gradient for the look.
-- Note: Fly, Speed and NoFall break the rules of most servers. Use them in singleplayer.
local Create = Services.InstanceService.Create
local ps = Services.PlayerService
local ACCENT = Color3.fromHex("#3DDC84")

local gui = Create("LocalGui")

local frame = Create("Frame", gui)
frame.Size = UDim2.fromOffset(180, 150)
frame.Position = UDim2.new(0, 20, 0, 40)
frame.BackgroundColor = Color3.fromRGB(24, 28, 38)
frame.Draggable = true
Create("Corner", frame).CornerRadius = UDim.new(0, 8)
local stroke = Create("Stroke", frame)
stroke.Color, stroke.Thickness, stroke.Transparency = ACCENT, 1, 0.4
local grad = Create("Gradient", frame)
grad.StartColor, grad.EndColor = Color3.fromRGB(30, 36, 50), Color3.fromRGB(18, 21, 29)
grad.Rotation = 90

local title = Create("TextLabel", frame)
title.Size = UDim2.new(1, 0, 0, 18)
title.BackgroundTransparency = 1
title.Text = "My menu (M = cursor)"
title.TextColor = ACCENT

local list = Create("Frame", frame)
list.Position = UDim2.fromOffset(8, 22)
list.Size = UDim2.new(1, -16, 1, -30)
list.BackgroundTransparency = 1
list.BorderSize = 0
Create("ListLayout", list).Padding = UDim.new(0, 4)

local fly = Create("Toggle", list)
fly.Size = UDim2.new(1, 0, 0, 16); fly.Text = "Fly"
fly.Toggled:Connect(function(on) ps.SetFly(on) end)

local nofall = Create("Checkbox", list)
nofall.Size = UDim2.new(1, 0, 0, 16); nofall.Text = "NoFall"
nofall.Toggled:Connect(function(on) ps.SetNoFall(on) end)

local speed = Create("Slider", list)
speed.Size = UDim2.new(1, 0, 0, 24); speed.Text = "Speed"
speed.Min, speed.Max, speed.Step, speed.Value = 1, 5, 0.5, 1
speed.ValueChanged:Connect(function(v) ps.SetSpeed(v) end)

local bright = Create("TextButton", list)
bright.Size = UDim2.new(1, 0, 0, 18); bright.Text = "Fullbright: off"
Create("Corner", bright).CornerRadius = UDim.new(0, 4)
local on = false
bright.MouseButton1Click:Connect(function()
  on = not on
  Services.RenderService.SetFullbright(on)
  bright.Text = "Fullbright: " .. (on and "on" or "off")
end)

Services.BindService.CreateBind({
  bind = Enum.KeyCode.M,
  bindtype = Enum.BindType.Press,
  bindstart = function() Services.CursorService.Toggle() end,
})
Services.NotificationService.Notify({ title = "Menu", text = "Press M to use the mouse" })
