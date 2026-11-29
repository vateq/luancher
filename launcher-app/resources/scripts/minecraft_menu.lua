-- minecraft_menu.lua: a MinecraftGui. Everything inside it is drawn with the game's own widgets (buttons, text box,
-- slider, checkbox) and font, so it fits into the main menu, the pause menu or a container screen.
-- Shown in the main menu and the pause menu. Compare with a LocalGui (Luancher style): change the class below.
local Create = Services.InstanceService.Create

local gui = Create("MinecraftGui")
gui.Name = "MinecraftMenu"
gui.ShowOn = { Enum.ShowOn.MainMenu, Enum.ShowOn.Pause }

local panel = Create("Frame", gui)
panel.Position = UDim2.fromOffset(6, 40)
panel.Size = UDim2.fromOffset(160, 132)
panel.BackgroundColor = Color3.fromRGB(0, 0, 0)
panel.BackgroundTransparency = 0.4
panel.BorderSize = 0
panel.Draggable = true
Create("ListLayout", panel).Padding = UDim.new(0, 4)
local pad = Create("Padding", panel)
pad.PaddingLeft, pad.PaddingTop, pad.PaddingRight = UDim.new(0, 4), UDim.new(0, 4), UDim.new(0, 4)

local function add(cls, order)
  local o = Create(cls, panel)
  o.Size = UDim2.new(1, 0, 0, 20)
  o.LayoutOrder = order
  return o
end

local title = add("TextLabel", 1)
title.Text = "Minecraft style"
title.Size = UDim2.new(1, 0, 0, 12)

local name = add("TextBox", 2)
name.PlaceholderText = "Type a message"

local send = add("TextButton", 3)
send.Text = "Say it"
send.MouseButton1Click:Connect(function()
  Services.SoundService.PlayClick()
  Services.NotificationService.Notify({ title = "Minecraft menu", text = name.Text ~= "" and name.Text or "(empty)" })
end)

local volume = add("Slider", 4)
volume.Text = "Volume"
volume.Min, volume.Max, volume.Step, volume.Value = 0, 100, 5, 50

local check = add("Checkbox", 5)
check.Text = "Remember me"
check.Toggled:Connect(function(on) print("Remember me:", on) end)
