-- Luancher UI: Services.InstanceService.Create, UDim2, Color3, Vector2, TweenService. Drawn by Luancher at its own GUI scale.
local I = ...
local native, connect, spawn, rawerror, Signal = I.native, I.connect, I.spawn, I.rawerror, I.Signal
local floor, max, min = math.floor, math.max, math.min

local function check(cond, msg) if not cond then rawerror(msg, 3) end end

-- ---------------------------------------------------------------------------
-- Value types
local UDim = {}
UDim.__index = UDim
function UDim.new(scale, offset) return setmetatable({ Scale = scale or 0, Offset = offset or 0 }, UDim) end
UDim.__tostring = function(u) return string.format("{%g, %g}", u.Scale, u.Offset) end
_G.UDim = UDim

local UDim2 = {}
UDim2.__index = function(u, k)
  if k == "X" then return UDim.new(u.xs, u.xo) end
  if k == "Y" then return UDim.new(u.ys, u.yo) end
  if k == "Width" then return UDim.new(u.xs, u.xo) end
  if k == "Height" then return UDim.new(u.ys, u.yo) end
  return UDim2[k]
end
function UDim2.new(xs, xo, ys, yo)
  if getmetatable(xs) == UDim then return setmetatable({ xs = xs.Scale, xo = xs.Offset, ys = xo.Scale, yo = xo.Offset }, UDim2) end
  return setmetatable({ xs = xs or 0, xo = xo or 0, ys = ys or 0, yo = yo or 0 }, UDim2)
end
function UDim2.fromOffset(x, y) return UDim2.new(0, x or 0, 0, y or 0) end
function UDim2.fromScale(x, y) return UDim2.new(x or 0, 0, y or 0, 0) end
UDim2.__add = function(a, b) return UDim2.new(a.xs + b.xs, a.xo + b.xo, a.ys + b.ys, a.yo + b.yo) end
UDim2.__sub = function(a, b) return UDim2.new(a.xs - b.xs, a.xo - b.xo, a.ys - b.ys, a.yo - b.yo) end
UDim2.__eq = function(a, b) return a.xs == b.xs and a.xo == b.xo and a.ys == b.ys and a.yo == b.yo end
UDim2.__tostring = function(u) return string.format("{%g, %g}, {%g, %g}", u.xs, u.xo, u.ys, u.yo) end
function UDim2:Lerp(o, t) return UDim2.new(self.xs + (o.xs - self.xs) * t, self.xo + (o.xo - self.xo) * t, self.ys + (o.ys - self.ys) * t, self.yo + (o.yo - self.yo) * t) end
_G.UDim2 = UDim2

local Vector2 = {}
Vector2.__index = function(v, k)
  if k == "Magnitude" then return math.sqrt(v.X * v.X + v.Y * v.Y) end
  return Vector2[k]
end
function Vector2.new(x, y) return setmetatable({ X = x or 0, Y = y or 0 }, Vector2) end
Vector2.__add = function(a, b) return Vector2.new(a.X + b.X, a.Y + b.Y) end
Vector2.__sub = function(a, b) return Vector2.new(a.X - b.X, a.Y - b.Y) end
Vector2.__mul = function(a, b) if type(a) == "number" then return Vector2.new(b.X * a, b.Y * a) end return Vector2.new(a.X * b, a.Y * b) end
Vector2.__eq = function(a, b) return a.X == b.X and a.Y == b.Y end
Vector2.__tostring = function(v) return string.format("%g, %g", v.X, v.Y) end
function Vector2:Lerp(o, t) return Vector2.new(self.X + (o.X - self.X) * t, self.Y + (o.Y - self.Y) * t) end
_G.Vector2 = Vector2

local Color3 = {}
Color3.__index = Color3
local function clamp01(v) return max(0, min(1, v)) end
function Color3.new(r, g, b) return setmetatable({ R = clamp01(r or 0), G = clamp01(g or 0), B = clamp01(b or 0) }, Color3) end
function Color3.fromRGB(r, g, b) return Color3.new((r or 0) / 255, (g or 0) / 255, (b or 0) / 255) end
function Color3.fromHex(hex)
  hex = tostring(hex):gsub("#", "")
  check(#hex == 6, "Color3.fromHex: expected e.g. \"#3DDC84\"")
  return Color3.fromRGB(tonumber(hex:sub(1, 2), 16), tonumber(hex:sub(3, 4), 16), tonumber(hex:sub(5, 6), 16))
end
function Color3.fromInt(n) return Color3.fromRGB(floor(n / 65536) % 256, floor(n / 256) % 256, n % 256) end
function Color3.fromHSV(h, s, v)
  local i = floor(h * 6)
  local f = h * 6 - i
  local p, q, t = v * (1 - s), v * (1 - f * s), v * (1 - (1 - f) * s)
  i = i % 6
  if i == 0 then return Color3.new(v, t, p) elseif i == 1 then return Color3.new(q, v, p) elseif i == 2 then return Color3.new(p, v, t)
  elseif i == 3 then return Color3.new(p, q, v) elseif i == 4 then return Color3.new(t, p, v) end
  return Color3.new(v, p, q)
end
function Color3:Lerp(o, t) return Color3.new(self.R + (o.R - self.R) * t, self.G + (o.G - self.G) * t, self.B + (o.B - self.B) * t) end
function Color3:ToHex() return string.format("%02X%02X%02X", floor(self.R * 255 + 0.5), floor(self.G * 255 + 0.5), floor(self.B * 255 + 0.5)) end
Color3.__eq = function(a, b) return a:ToHex() == b:ToHex() end
Color3.__tostring = function(c) return string.format("%g, %g, %g", c.R, c.G, c.B) end
_G.Color3 = Color3

-- ---------------------------------------------------------------------------
-- Instances
-- Lua class -> Java class. Roots: LocalGui (Luancher style), MinecraftGui (looks like the game's own menus),
-- WorldGui (floats above an entity, a block or a point).
local NATIVE_CLASSES = { LocalGui = "ScreenGui", MinecraftGui = "ScreenGui", WorldGui = "BillboardGui", Frame = "Frame",
  TextLabel = "TextLabel", TextButton = "TextButton", TextBox = "TextBox", Toggle = "Toggle", Checkbox = "Checkbox",
  Slider = "Slider", Dropdown = "Dropdown", ScrollingFrame = "ScrollingFrame", ListLayout = "UIListLayout", ItemIcon = "ItemIcon",
  ImageLabel = "ImageLabel", ImageButton = "ImageButton" }
local ROOTS = { LocalGui = true, MinecraftGui = true, WorldGui = true }
-- Modifiers: put them inside an element and they change how it is drawn.
local DECORATIVE = { Corner = true, Stroke = true, Padding = true, Gradient = true }
local CLASS_LIST = "LocalGui, MinecraftGui, WorldGui, Frame, TextLabel, TextButton, TextBox, Toggle, Checkbox, Slider, Dropdown, "
  .. "ScrollingFrame, ListLayout, ItemIcon, ImageLabel, ImageButton, Corner, Stroke, Gradient, Padding"
-- Old property names -> new ones (for a clear error message).
local RENAMED = { BackgroundColor3 = "BackgroundColor", BorderColor3 = "BorderColor", TextColor3 = "TextColor",
  AccentColor3 = "AccentColor", BorderSizePixel = "BorderSize", ImageColor3 = "ImageColor" }
-- Lua property -> Java key
local JAVA_KEY = { BackgroundColor = "BackgroundColor3", BorderColor = "BorderColor3", TextColor = "TextColor3",
  AccentColor = "AccentColor3", BorderSize = "BorderSizePixel", ImageColor = "ImageColor3" }

local C = Color3.fromInt
local function defaults(cls)
  local d = {
    Name = cls, Visible = true, Position = UDim2.new(0, 0, 0, 0), Size = UDim2.fromOffset(100, 100), AnchorPoint = Vector2.new(0, 0),
    BackgroundColor = C(0x1A1F2B), BackgroundTransparency = 0, BorderColor = C(0x2E3648), BorderSize = 1,
    ZIndex = 1, LayoutOrder = 0, Draggable = false, Active = true, ClipsDescendants = false, Transparency = 0, Style = "",
  }
  if cls == "LocalGui" or cls == "MinecraftGui" then
    d = { Name = cls, Enabled = true, Visible = true, DisplayOrder = 0, ShowOn = "game", Style = cls == "MinecraftGui" and "Minecraft" or "Local" }
  elseif cls == "TextLabel" or cls == "TextButton" or cls == "TextBox" or cls == "Toggle" or cls == "Checkbox"
      or cls == "Slider" or cls == "Dropdown" or cls == "ItemIcon" or cls == "ImageLabel" or cls == "ImageButton" then
    d.Text, d.TextColor, d.TextSize, d.TextTransparency, d.TextWrapped = "", C(0xE8EBF2), 8, 0, false
    d.TextXAlignment, d.TextYAlignment = Enum.TextXAlignment.Center, Enum.TextYAlignment.Center
    d.AccentColor = C(native.themeGet and native.themeGet() or 0x3DDC84)
    if cls == "TextLabel" then d.Size, d.BackgroundTransparency, d.BorderSize = UDim2.fromOffset(100, 16), 1, 0 end
    if cls == "TextButton" then d.Size, d.BackgroundColor, d.AutoButtonColor, d.Text = UDim2.fromOffset(100, 18), C(0x2B3346), true, "Button" end
    if cls == "TextBox" then
      d.Size, d.BackgroundColor, d.PlaceholderText, d.TextXAlignment = UDim2.fromOffset(120, 18), C(0x10141C), "", Enum.TextXAlignment.Left
      d.ClearTextOnFocus = false
    end
    if cls == "Toggle" or cls == "Checkbox" then
      d.Size, d.BackgroundTransparency, d.BorderSize, d.Value = UDim2.fromOffset(120, 16), 1, 0, false
    end
    if cls == "Slider" then
      d.Size, d.BackgroundTransparency, d.BorderSize = UDim2.fromOffset(140, 24), 1, 0
      d.Value, d.Min, d.Max, d.Step = 0, 0, 100, 0
    end
    if cls == "Dropdown" then d.Size, d.BackgroundColor, d.Options, d.Selected = UDim2.fromOffset(120, 18), C(0x232A3A), {}, "" end
    if cls == "ItemIcon" then d.Size, d.BackgroundTransparency, d.BorderSize, d.Item = UDim2.fromOffset(20, 20), 1, 0, "" end
    -- ImageLabel / ImageButton: Image = a PNG in the textures folder, a full path, an http(s) URL or "luancher:logo";
    -- ScaleType = "Stretch" (fill), "Fit" (whole picture, kept in shape) or "Crop" (fill, cut to shape)
    if cls == "ImageLabel" or cls == "ImageButton" then
      d.Size, d.BackgroundTransparency, d.BorderSize = UDim2.fromOffset(100, 100), 1, 0
      d.Image, d.ImageColor, d.ImageTransparency, d.ScaleType = "", C(0xFFFFFF), 0, "Stretch"
      if cls == "ImageButton" then d.AutoButtonColor = true end
    end
  elseif cls == "WorldGui" then
    d.Size, d.BackgroundTransparency, d.BorderSize = UDim2.fromOffset(100, 30), 1, 0
    d.Adornee, d.StudsOffset, d.MaxDistance, d.AlwaysOnTop, d.Enabled = false, Vector3.new(0, 0.5, 0), 256, true, true
  elseif cls == "ScrollingFrame" then
    -- CanvasHeight is the virtual content height in pixels. Zero uses the measured children.
    d.ClipsDescendants, d.CanvasPosition, d.CanvasHeight = true, 0, 0
  elseif cls == "ListLayout" then
    d = { Name = "ListLayout", Padding = UDim.new(0, 4), FillDirection = Enum.FillDirection.Vertical }
  elseif cls == "Corner" then
    d = { Name = cls, CornerRadius = UDim.new(0, 4) }
  elseif cls == "Stroke" then
    d = { Name = cls, Color = C(0x000000), Thickness = 1, Transparency = 0, Enabled = true }
  elseif cls == "Gradient" then
    d = { Name = cls, StartColor = C(0xFFFFFF), EndColor = C(0xFFFFFF), StartTransparency = 0, EndTransparency = 0, Rotation = 0, Enabled = true }
  elseif cls == "Padding" then
    d = { Name = cls, PaddingLeft = UDim.new(0, 0), PaddingTop = UDim.new(0, 0), PaddingRight = UDim.new(0, 0), PaddingBottom = UDim.new(0, 0) }
  end
  -- Tooltip is plain hover text. Negative TabIndex opts out of keyboard navigation.
  -- Set RememberPosition after Position. A string is a per-script storage key, true uses the current Name.
  if d.Position then d.Tooltip = "" end
  if cls == "Frame" or cls == "ScrollingFrame" then d.RememberPosition = false end
  if cls == "TextBox" or cls == "TextButton" or cls == "ImageButton" or cls == "Toggle"
      or cls == "Checkbox" or cls == "Slider" or cls == "Dropdown" then d.TabIndex = 0 end
  if d.BackgroundTransparency ~= nil then d.Transparency = d.BackgroundTransparency end
  return d
end

local EVENTS = { MouseButton1Click = true, MouseButton2Click = true, Activated = true, MouseEnter = true, MouseLeave = true,
  MouseButton1Down = true, MouseButton1Up = true, MouseButton2Down = true, MouseButton2Up = true, FocusLost = true,
  Focused = true, ValueChanged = true, Toggled = true, SelectionChanged = true, DragEnded = true, Changed = true,
  Destroying = true, Scrolled = true }

local UDIM2_PROPS = { Position = true, Size = true }
local COLOR_PROPS = { Color = true, BackgroundColor = true, BorderColor = true, TextColor = true, AccentColor = true, StartColor = true, EndColor = true,
  ImageColor = true }
local ENUM_PROPS = { TextXAlignment = true, TextYAlignment = true, FillDirection = true }

local state = setmetatable({}, { __mode = "k" })
local byId = {}
local Inst = {}
local InstMT = {}
local UserInterface

local function S(o)
  local s = state[o]
  if not s then rawerror("This is not a UI object", 3) end
  if s.destroyed then rawerror("Object " .. s.props.Name .. " was destroyed (Destroy)", 3) end
  return s
end

local function event(s, name)
  local e = s.events[name]
  if not e then e = Signal.new(); s.events[name] = e end
  return e
end

local function fireChanged(s, o, prop)
  if s.events.Changed then s.events.Changed:Fire(prop) end
  local ps = s.propSignals[prop]
  if ps and not s.destroyed then ps:Fire(o[prop]) end
end

local function finite(n)
  return type(n) == "number" and n > -math.huge and n < math.huge
end

local function udimPx(u)
  if type(u) == "table" then u = u.Offset end
  check(finite(u), "Expected a pixel offset or UDim")
  return u
end

-- Sends the UICorner / UIStroke / UIGradient / UIPadding children of a GuiObject to the renderer.
local function refreshDeco(p)
  local ps = p and state[p]
  if not ps or not ps.id or ps.destroyed then return end
  local corner, stroke, grad, pad
  for _, c in ipairs(ps.children) do
    local cs = state[c]
    if cs.cls == "Corner" then corner = cs.props
    elseif cs.cls == "Stroke" and cs.props.Enabled then stroke = cs.props
    elseif cs.cls == "Gradient" and cs.props.Enabled then grad = cs.props
    elseif cs.cls == "Padding" then pad = cs.props end
  end
  local id = ps.id
  native.uiSet(id, "CornerRadius", corner and udimPx(corner.CornerRadius) or 0)
  native.uiSet(id, "StrokeThickness", stroke and stroke.Thickness or 0)
  if stroke then
    native.uiSet(id, "StrokeColor", I.color3int(stroke.Color))
    native.uiSet(id, "StrokeTransparency", stroke.Transparency)
  end
  native.uiSet(id, "Gradient", grad ~= nil)
  if grad then
    native.uiSet(id, "GradientFrom", I.color3int(grad.StartColor))
    native.uiSet(id, "GradientTo", I.color3int(grad.EndColor))
    native.uiSet(id, "GradientRotation", grad.Rotation)
    native.uiSet(id, "GradientTransparencyFrom", grad.StartTransparency)
    native.uiSet(id, "GradientTransparencyTo", grad.EndTransparency)
  end
  native.uiSet(id, "PaddingLeft", pad and udimPx(pad.PaddingLeft) or 0)
  native.uiSet(id, "PaddingTop", pad and udimPx(pad.PaddingTop) or 0)
  native.uiSet(id, "PaddingRight", pad and udimPx(pad.PaddingRight) or 0)
  native.uiSet(id, "PaddingBottom", pad and udimPx(pad.PaddingBottom) or 0)
end

local function pushProp(s, k, v)
  if DECORATIVE[s.cls] then
    if s.parent then
      s.props[k] = v
      refreshDeco(s.parent)
    end
    return
  end
  if not s.id then return end
  if k == "Transparency" then
    check(type(v) == "number", "Transparency: expected a number 0-1")
    s.props.BackgroundTransparency = v
    native.uiSet(s.id, "BackgroundTransparency", v)
    return
  end
  if k == "BackgroundTransparency" then s.props.Transparency = v end
  if k == "Style" then
    native.uiSet(s.id, k, tostring(v):lower())
    return
  end
  if UDIM2_PROPS[k] then
    check(getmetatable(v) == UDim2, k .. ": expected UDim2.new(...)")
    check(finite(v.xs) and finite(v.xo) and finite(v.ys) and finite(v.yo), k .. ": expected finite coordinates")
    native.uiSetUDim(s.id, k, v.xs, v.xo, v.ys, v.yo)
  elseif k == "AnchorPoint" then
    check(getmetatable(v) == Vector2, "AnchorPoint: expected Vector2.new(x, y)")
    check(finite(v.X) and finite(v.Y), "AnchorPoint: expected finite coordinates")
    native.uiSetUDim(s.id, k, v.X, v.Y, 0, 0)
  elseif COLOR_PROPS[k] then
    native.uiSet(s.id, JAVA_KEY[k], I.color3int(v))
  elseif ENUM_PROPS[k] then
    native.uiSet(s.id, k, I.isEnumItem(v) and v.Value or tostring(v))
  elseif k == "Options" then
    check(type(v) == "table", "Options: expected a list of strings")
    local parts = {}
    for i, opt in ipairs(v) do parts[i] = tostring(opt):gsub("\n", " ") end
    native.uiSetOptions(s.id, table.concat(parts, "\n"), #parts)
  elseif k == "ShowOn" then
    -- Enum.ShowOn.X, "mainmenu" or a list: {Enum.ShowOn.MainMenu, Enum.ShowOn.Multiplayer}
    local list = (type(v) == "table" and not I.isEnumItem(v)) and v or { v }
    local parts = {}
    for i, x in ipairs(list) do parts[i] = (I.isEnumItem(x) and x.Value or tostring(x)):lower() end
    native.uiSet(s.id, k, table.concat(parts, ","))
  elseif k == "Adornee" then
    if v == nil or v == false then native.uiSet(s.id, "AdorneeNone", 0)
    elseif type(v) == "number" then native.uiSet(s.id, "AdorneeEntity", v)
    elseif type(v) == "table" and finite(v.Id) then native.uiSet(s.id, "AdorneeEntity", v.Id)
    elseif type(v) == "table" and finite(v.X) and finite(v.Y) and finite(v.Z) then
      if I.isVector3(v) then native.uiSet(s.id, "AdorneePoint", v.X, v.Y, v.Z)
      else native.uiSet(s.id, "AdorneePoint", v.X + 0.5, v.Y + 1, v.Z + 0.5) end
    else rawerror("Adornee: expected an entity, a block, a Vector3 or nil", 4) end
  elseif k == "StudsOffset" then
    local height = type(v) == "table" and v.Y or v
    check(finite(height), "StudsOffset: expected a height or Vector3")
    native.uiSet(s.id, "StudsOffset", height)
  elseif k == "AlwaysOnTop" then
    -- always drawn on top of the world
  elseif k == "Item" then
    native.uiSet(s.id, k, (v == nil or v == "") and "" or I.idOf(v, "Item"))
  elseif k == "Padding" then
    native.uiSet(s.id, k, udimPx(v))
  elseif k == "Name" or k == "RememberPosition" then
    -- Lua-only
  else
    native.uiSet(s.id, JAVA_KEY[k] or k, v)
  end
end

local function setParent(o, s, p)
  if p == UserInterface then p = nil end
  if p ~= nil then
    local ps = state[p]
    check(ps and not ps.destroyed and not ps.destroying, "Parent: expected a UI object, game.UserInterface or nil")
    check(not ROOTS[s.cls], s.cls .. " is a gui: its Parent can only be game.UserInterface or nil")
    local cur = p
    while cur do
      check(cur ~= o, "Parent: an object cannot be its own ancestor")
      cur = state[cur].parent
    end
  end
  local old = s.parent
  if old then
    local os_ = state[old]
    for i = #os_.children, 1, -1 do if os_.children[i] == o then table.remove(os_.children, i) end end
  end
  s.parent = p
  if p then table.insert(state[p].children, o) end
  if s.id then
    native.uiParent(s.id, p and state[p].id or nil)
  end
  if DECORATIVE[s.cls] then
    if old then refreshDeco(old) end
    if p then refreshDeco(p) end
  end
end

InstMT.__index = function(o, k)
  local s = state[o]
  if not s then return nil end
  if k == "Parent" then return s.parent or (s.rootShown and UserInterface or nil) end
  if k == "ClassName" then return s.cls end
  if s.cls == "TextBox" and (k == "CursorPosition" or k == "SelectionStart") then
    local anchor, cursor = native.uiSelection(S(o).id)
    if k == "SelectionStart" then return anchor end
    return cursor
  end
  local v = s.props[k]
  if v ~= nil then return v end
  if Inst[k] then return I.bound(o, Inst[k]) end
  if EVENTS[k] then return event(s, k) end
  if k == "AbsolutePosition" or k == "AbsoluteSize" then
    if not s.id then return Vector2.new(0, 0) end
    local x, y, w, h = native.uiAbsolute(s.id)
    if k == "AbsolutePosition" then return Vector2.new(x, y) end
    return Vector2.new(w, h)
  end
  for _, c in ipairs(s.children) do if state[c].props.Name == k then return c end end
  return nil
end

InstMT.__newindex = function(o, k, v)
  local s = S(o)
  if k == "Parent" then
    check(not s.destroying, "Cannot reparent an object during Destroy")
    setParent(o, s, v)
    s.rootShown = (v == UserInterface)
    if ROOTS[s.cls] and s.id then native.uiSet(s.id, "Visible", s.rootShown and s.props.Visible ~= false) end
    fireChanged(s, o, "Parent")
    return
  end
  if s.cls == "TextBox" and (k == "CursorPosition" or k == "SelectionStart") then
    check(v ~= nil, k .. ": expected a positive integer position")
    local anchor, cursor = native.uiSelection(s.id)
    if k == "CursorPosition" then o:SelectText(anchor == cursor and v or anchor, v) else o:SelectText(v, cursor) end
    return
  end
  if RENAMED[k] then rawerror(k .. " is now called " .. RENAMED[k], 2) end
  check(s.props[k] ~= nil or k == "Name", s.cls .. " has no property '" .. tostring(k) .. "'")
  -- Validate by property, not by the type of the last assignment. Several fields accept two forms.
  if k == "RememberPosition" then
    if v == nil or v == "" then v = false end
    check(type(v) == "boolean" or type(v) == "string", "RememberPosition: expected a key, true or false")
    local key = v == true and s.props.Name or v
    s.positionKey = key and ("ui.position." .. key) or nil
    if s.positionKey then
      local saved = Services.StorageService.Get(s.positionKey)
      if type(saved) == "table" and finite(saved[1]) and finite(saved[2]) and finite(saved[3]) and finite(saved[4]) then
        o.Position = UDim2.new(saved[1], saved[2], saved[3], saved[4])
      end
    end
  elseif k == "TabIndex" then
    check(finite(v) and v % 1 == 0 and math.abs(v) <= 2147483647, "TabIndex: expected an integer")
  elseif k == "Adornee" then
    if v == nil then v = false end
    if type(v) == "number" then check(finite(v), "Adornee: expected a finite entity ID") end
  elseif k == "Item" then
    if v == nil then v = "" end
  elseif k == "ShowOn" then
    if v == nil then v = "game" end
    check(type(v) == "string" or type(v) == "table", "ShowOn: expected a screen or list")
  elseif k == "Options" then
    if v == nil then v = {} end
  elseif k == "StudsOffset" then
    check(finite(v) or type(v) == "table", "StudsOffset: expected a height or Vector3")
  elseif k == "CornerRadius" or k:sub(1, 7) == "Padding" then
    udimPx(v)
  elseif COLOR_PROPS[k] then
    check(finite(I.color3int(v)), k .. ": expected a color")
  elseif ENUM_PROPS[k] then
    check(type(v) == "string" or I.isEnumItem(v), k .. ": expected a string or enum item")
  elseif type(s.props[k]) == "number" then
    check(finite(v), k .. ": expected a finite number")
  elseif type(s.props[k]) == "boolean" then
    check(type(v) == "boolean", k .. ": expected true/false")
  elseif type(s.props[k]) == "string" then
    if v == nil then v = "" end
    v = tostring(v)
  end
  if k == "Visible" and ROOTS[s.cls] and not s.rootShown then
    s.props[k] = v
    fireChanged(s, o, k)
    return
  end
  pushProp(s, k, v)
  s.props[k] = v
  fireChanged(s, o, k)
end
InstMT.__tostring = function(o) local s = state[o]; return s and s.props.Name or "Instance" end

local function disconnectSignals(signals)
  for _, signal in pairs(signals) do signal:DisconnectAll() end
end

function Inst:Destroy()
  local s = state[self]
  if not s or s.destroyed or s.destroying then return end
  s.destroying = true
  for _, c in ipairs(self:GetChildren()) do c:Destroy() end
  if s.events.Destroying then s.events.Destroying:Fire() end
  if s.parent then
    local ps = state[s.parent]
    for i = #ps.children, 1, -1 do if ps.children[i] == self then table.remove(ps.children, i) end end
  end
  if s.id then native.uiDestroy(s.id); byId[s.id] = nil end
  disconnectSignals(s.events)
  disconnectSignals(s.propSignals)
  s.destroyed = true
  if DECORATIVE[s.cls] and s.parent then refreshDeco(s.parent) end
  s.parent, s.rootShown, s.children = nil, false, {}
end
Inst.Remove = Inst.Destroy
function Inst:GetChildren() local out = {} for i, c in ipairs(S(self).children) do out[i] = c end return out end
function Inst:GetDescendants()
  local out = {}
  local function walk(o) for _, c in ipairs(state[o].children) do out[#out + 1] = c; walk(c) end end
  walk(self)
  return out
end
function Inst:FindFirstChild(name, recursive)
  for _, c in ipairs(S(self).children) do
    if state[c].props.Name == name then return c end
    if recursive then local f = c:FindFirstChild(name, true); if f then return f end end
  end
end
function Inst:FindFirstChildOfClass(cls) for _, c in ipairs(S(self).children) do if state[c].cls == cls then return c end end end
function Inst:WaitForChild(name, timeout)
  local n = 0
  while true do
    local c = self:FindFirstChild(name)
    if c then return c end
    if timeout and n >= timeout * 20 then return nil end
    waitTicks(1); n = n + 1
  end
end
function Inst:ClearAllChildren() for _, c in ipairs(self:GetChildren()) do c:Destroy() end end
-- IsA("Frame"), IsA("Gui") (LocalGui / MinecraftGui / WorldGui), IsA("Element") (anything drawn inside a gui),
-- IsA("Modifier") (Corner, Stroke, Gradient, Padding), IsA("Instance") (everything).
function Inst:IsA(cls)
  local s = S(self)
  if s.cls == cls or cls == "Instance" then return true end
  if cls == "Gui" then return ROOTS[s.cls] == true end
  if cls == "Modifier" then return DECORATIVE[s.cls] == true end
  if cls == "Element" then return not ROOTS[s.cls] and not DECORATIVE[s.cls] and s.cls ~= "ListLayout" end
  return false
end
-- GetProperties(): every property and its value (a copy).
function Inst:GetProperties()
  local s = S(self)
  local out = { ClassName = s.cls }
  for k, v in pairs(s.props) do out[k] = v end
  if s.cls == "TextBox" then out.SelectionStart, out.CursorPosition = native.uiSelection(s.id) end
  return out
end
function Inst:GetFullName()
  local parts, cur = {}, self
  while cur and state[cur] do table.insert(parts, 1, state[cur].props.Name); cur = state[cur].parent end
  return "game.UserInterface." .. table.concat(parts, ".")
end
function Inst:GetPropertyChangedSignal(prop)
  local s = S(self)
  local sig = s.propSignals[prop]
  if not sig then sig = Signal.new(); s.propSignals[prop] = sig end
  return sig
end
-- GetVisibleRows(rowHeight, count, overscan?) returns the inclusive one-based range of fixed-height rows
-- in a ScrollingFrame, or 1, 0 before layout or when empty. Set CanvasHeight to rowHeight * count.
function Inst:GetVisibleRows(rowHeight, count, overscan)
  local s = S(self)
  check(s.cls == "ScrollingFrame", "GetVisibleRows: expected a ScrollingFrame")
  check(type(rowHeight) == "number" and rowHeight >= 1 and rowHeight <= 100000000, "GetVisibleRows: invalid row height")
  check(type(count) == "number" and count >= 0 and count % 1 == 0 and count * rowHeight <= 100000000,
    "GetVisibleRows: expected a whole row count and at most 100000000 pixels")
  if overscan == nil then overscan = 0 end
  check(type(overscan) == "number" and overscan >= 0 and overscan % 1 == 0, "GetVisibleRows: invalid overscan")
  local height = self.AbsoluteSize.Y
  if height <= 0 or count == 0 then return 1, 0 end
  local y = floor(max(0, min(self.CanvasPosition, count * rowHeight - height)))
  return max(1, floor(y / rowHeight) + 1 - overscan), min(count, math.ceil((y + height) / rowHeight) + overscan)
end
-- IsFocused() returns true if this control has keyboard focus.
function Inst:IsFocused() local s = S(self); return s.id ~= nil and native.uiFocused(s.id) end
-- GetSelection() returns anchor, cursor and selected text. Positions start at 1 and count Unicode code points.
function Inst:GetSelection()
  local s = S(self)
  check(s.cls == "TextBox", "GetSelection: expected a TextBox")
  return native.uiSelection(s.id)
end
-- SelectText(anchor, cursor?) selects up to but excluding cursor. A single position collapses the selection.
function Inst:SelectText(anchor, cursor)
  local s = S(self)
  check(s.cls == "TextBox", "SelectText: expected a TextBox")
  if cursor == nil then cursor = anchor end
  check(finite(anchor) and anchor >= 1 and anchor % 1 == 0 and finite(cursor) and cursor >= 1 and cursor % 1 == 0,
    "SelectText: expected positive integer positions")
  native.uiSelection(s.id, anchor, cursor)
end
-- CaptureFocus() gives an interactive control keyboard focus.
function Inst:CaptureFocus() native.uiFocus(S(self).id, true) end
-- ReleaseFocus() releases this control's keyboard focus.
function Inst:ReleaseFocus() native.uiFocus(S(self).id, false) end
function Inst:IsDestroyed() local s = state[self]; return not s or s.destroyed == true end
function Inst:Clone()
  local s = S(self)
  local copy = Services.InstanceService.Create(s.cls)
  for k, v in pairs(s.props) do if k ~= "RememberPosition" then copy[k] = v end end
  if s.props.RememberPosition then copy.RememberPosition = s.props.RememberPosition end
  for _, c in ipairs(s.children) do c:Clone().Parent = copy end
  return copy
end
local function create(cls, parent)
  check(type(cls) == "string", "InstanceService.Create: give a class name, e.g. \"LocalGui\" or \"Frame\"")
  if cls == "ScreenGui" or cls == "BillboardGui" then rawerror("Create: " .. cls .. " is now LocalGui / MinecraftGui / WorldGui", 3) end
  if cls:sub(1, 2) == "UI" and (DECORATIVE[cls:sub(3)] or cls == "UIListLayout") then rawerror("Create: " .. cls .. " is now " .. cls:sub(3), 3) end
  check(NATIVE_CLASSES[cls] or DECORATIVE[cls], "Create: unknown class \"" .. cls .. "\". Available: " .. CLASS_LIST)
  local o = setmetatable({}, InstMT)
  local s = { cls = cls, props = defaults(cls), children = {}, events = {}, propSignals = {} }
  if NATIVE_CLASSES[cls] then
    s.id = native.uiNew(NATIVE_CLASSES[cls])
    byId[s.id] = o
    if cls == "MinecraftGui" then native.uiSet(s.id, "Style", "minecraft") end
  end
  state[o] = s
  if parent ~= nil then
    local ok, err = pcall(function() o.Parent = parent end)
    if not ok then o:Destroy(); rawerror(err, 2) end
  elseif ROOTS[cls] then o.Parent = UserInterface end
  return o
end

I.service("InstanceService", {
  -- Create(class, parent?): a new UI object. A gui (LocalGui, MinecraftGui, WorldGui) is shown right away
  -- (its Parent is game.UserInterface); set Parent = nil to hide it. Elements go inside a gui or another element.
  Create = create,
  -- GetClasses(): the class names Create accepts.
  GetClasses = function()
    local out = {}
    for c in CLASS_LIST:gmatch("[%w]+") do out[#out + 1] = c end
    return out
  end,
  -- IsInstance(v): true for objects made by Create.
  IsInstance = function(v) return state[v] ~= nil end,
})
I.isInstance = function(v) return state[v] ~= nil end

-- game.UserInterface: every gui of this script.
local function guis()
  local out = {}
  for _, o in pairs(byId) do
    local s = state[o]
    if s and ROOTS[s.cls] and s.rootShown and not s.destroyed then out[#out + 1] = o end
  end
  table.sort(out, function(a, b) return state[a].id < state[b].id end)
  return out
end
UserInterface = I.folder("UserInterface", {
  GetChildren = guis,
  ClearAllChildren = function() for _, o in ipairs(guis()) do o:Destroy() end end,
}, function(k)
  for _, o in ipairs(guis()) do if state[o].props.Name == k then return o end end
end)
I.addToGame("UserInterface", UserInterface)

-- Events from Java
connect("ui", function(id, kind, a, b, c, d)
  local o = byId[id]
  if not o then return end
  local s = state[o]
  if not s or s.destroyed then return end
  local ev = s.events
  local function f(name, ...) if ev[name] then ev[name]:Fire(...) end end
  if kind == "click" then
    if a == 1 then f("MouseButton1Click"); f("Activated") elseif a == 2 then f("MouseButton2Click") end
  elseif kind == "down" then
    if a == 1 then f("MouseButton1Down", b, c) elseif a == 2 then f("MouseButton2Down", b, c) end
  elseif kind == "up" then
    if a == 1 then f("MouseButton1Up") elseif a == 2 then f("MouseButton2Up") end
  elseif kind == "enter" then f("MouseEnter")
  elseif kind == "leave" then f("MouseLeave")
  elseif kind == "change" then
    s.props.Value = a
    f("ValueChanged", a)
    if type(a) == "boolean" then f("Toggled", a) end
    fireChanged(s, o, "Value")
  elseif kind == "select" then
    s.props.Selected = a
    f("SelectionChanged", a, b)
    fireChanged(s, o, "Selected")
  elseif kind == "text" then
    s.props.Text = a
    fireChanged(s, o, "Text")
  elseif kind == "caret" then
    if a then fireChanged(s, o, "SelectionStart") end
    if b and not s.destroyed then fireChanged(s, o, "CursorPosition") end
  elseif kind == "focus" then f("Focused")
  elseif kind == "focuslost" then
    if s.cls == "TextBox" then s.props.Text = a end
    f("FocusLost", b)
  elseif kind == "moved" then
    s.props.Position = UDim2.new(a, b, c, d)
    if s.positionKey then
      local ok, err = pcall(Services.StorageService.Set, s.positionKey, {a, b, c, d})
      if not ok then log.warn("Could not save window position: " .. tostring(err)) end
    end
    f("DragEnded")
    if not s.destroyed then fireChanged(s, o, "Position") end
  elseif kind == "scroll" then
    s.props.CanvasPosition = a
    f("Scrolled", a)
    if not s.destroyed then fireChanged(s, o, "CanvasPosition") end
  end
end)

-- ---------------------------------------------------------------------------
-- TweenService
local function ease(style, dir, t)
  local function inF(x)
    if style == "Linear" then return x
    elseif style == "Quad" then return x * x
    elseif style == "Cubic" then return x * x * x
    elseif style == "Quart" then return x * x * x * x
    elseif style == "Sine" then return 1 - math.cos(x * math.pi / 2)
    elseif style == "Exponential" then return x == 0 and 0 or 2 ^ (10 * x - 10)
    elseif style == "Back" then local k = 1.70158; return (k + 1) * x * x * x - k * x * x
    elseif style == "Elastic" then
      if x == 0 or x == 1 then return x end
      return -(2 ^ (10 * x - 10)) * math.sin((x * 10 - 10.75) * (2 * math.pi) / 3)
    elseif style == "Bounce" then
      local y = 1 - x
      local n, dd = 7.5625, 2.75
      local r
      if y < 1 / dd then r = n * y * y
      elseif y < 2 / dd then y = y - 1.5 / dd; r = n * y * y + 0.75
      elseif y < 2.5 / dd then y = y - 2.25 / dd; r = n * y * y + 0.9375
      else y = y - 2.625 / dd; r = n * y * y + 0.984375 end
      return 1 - r
    end
    return x
  end
  if dir == "In" then return inF(t) end
  if dir == "Out" then return 1 - inF(1 - t) end
  if t < 0.5 then return inF(t * 2) / 2 end
  return 1 - inF((1 - t) * 2) / 2
end

local function lerp(a, b, t)
  if type(a) == "number" then return a + (b - a) * t end
  if type(a) == "table" and a.Lerp then return a:Lerp(b, t) end
  if t < 1 then return a end
  return b
end

-- Tween options: a number (seconds) or {Time = 1, Style = Enum.EasingStyle.Quad, Direction = Enum.EasingDirection.Out,
-- RepeatCount = 0 (-1 = forever), Reverses = false, Delay = 0}.
local function tweenInfo(t)
  if type(t) == "number" then t = { Time = t } end
  t = t or {}
  local style, dir = t.Style or t.EasingStyle, t.Direction or t.EasingDirection
  return {
    Time = t.Time or 1,
    EasingStyle = I.isEnumItem(style) and style.Value or style or "Quad",
    EasingDirection = I.isEnumItem(dir) and dir.Value or dir or "Out",
    RepeatCount = t.RepeatCount or 0, Reverses = t.Reverses == true, DelayTime = t.Delay or t.DelayTime or 0,
  }
end

local Tween = {}
Tween.__index = Tween
function Tween:Play()
  if self.PlaybackState == "Playing" then return end
  self.PlaybackState = "Playing"
  self.token = (self.token or 0) + 1
  local token = self.token
  spawn(function()
    local info, obj = self.Info, self.Instance
    if info.DelayTime > 0 then wait(info.DelayTime) end
    local function active()
      if self.token ~= token then return false end
      if state[obj] and state[obj].destroyed then self:Cancel(); return false end
      return true
    end
    if not active() then return end
    local start = {}
    for k in pairs(self.Goals) do start[k] = obj[k] end
    local rounds = info.RepeatCount < 0 and math.huge or info.RepeatCount + 1
    local r = 0
    while r < rounds do
      local forward = true
      for _ = 1, info.Reverses and 2 or 1 do
        local t = 0
        repeat
          if not active() then return end
          t = t + 0.05
          local a = ease(info.EasingStyle, info.EasingDirection, info.Time <= 0 and 1 or min(1, t / info.Time))
          if not forward then a = 1 - a end
          for k, goal in pairs(self.Goals) do
            if not active() then return end
            obj[k] = lerp(start[k], goal, a)
          end
          if t < info.Time or r + 1 < rounds or (forward and info.Reverses) then waitTicks(1) end
        until t >= info.Time
        forward = false
      end
      r = r + 1
    end
    if self.token == token then
      self.PlaybackState = "Completed"
      self.Completed:Fire("Completed")
    end
  end)
end
function Tween:Cancel()
  self.token = (self.token or 0) + 1
  self.PlaybackState = "Cancelled"
  self.Completed:Fire("Cancelled")
end
Tween.Pause = Tween.Cancel

I.service("TweenService", {
  Create = function(obj, info, goals)
    check(obj ~= nil, "TweenService.Create: give an object")
    check(type(goals) == "table", "TweenService.Create: give a goals table, e.g. {Position = UDim2.new(...)}")
    info = tweenInfo(info)
    return setmetatable({ Instance = obj, Info = info, Goals = goals, PlaybackState = "Begin", Completed = Signal.new() }, Tween)
  end,
})

-- ---------------------------------------------------------------------------
setmetatable(Services, {
  __index = function(_, k) rawerror("Services." .. tostring(k) .. " does not exist. See the Docs tab in the launcher (LUA-API.md)", 2) end,
  __newindex = function() rawerror("Services is read-only", 2) end,
})
