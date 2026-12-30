-- Enum: enumerations. Registry enums (Items, Blocks, Entities, Effects, Sounds) are filled lazily
-- from the game, so Enum.Items.Diamond_Sword works for every item in Minecraft 26.3.
local I = ...
local native, rawerror = I.native, I.rawerror

local EnumItem = {}
EnumItem.__index = EnumItem
EnumItem.__tostring = function(e) return "Enum." .. e.EnumType .. "." .. e.Name end
EnumItem.__eq = function(a, b) return a.EnumType == b.EnumType and a.Value == b.Value end
local function enumItem(enumType, name, value)
  return setmetatable({ Name = name, Value = value, EnumType = enumType }, EnumItem)
end
I.isEnumItem = function(v) return getmetatable(v) == EnumItem end
I.enumEq = EnumItem.__eq

-- "minecraft:diamond_sword" -> "Diamond_Sword"
local function prettyName(id)
  local path = id:gsub("^minecraft:", ""):gsub(":", "_")
  return (path:gsub("(%a)([%w]*)", function(a, b) return a:upper() .. b end))
end

local function staticEnum(typeName, entries)
  local e, list, byValue = {}, {}, {}
  for _, pair in ipairs(entries) do
    local it = enumItem(typeName, pair[1], pair[2])
    e[pair[1]] = it
    list[#list + 1] = it
    byValue[pair[2]] = byValue[pair[2]] or it
  end
  return setmetatable(e, {
    __index = function(_, k)
      if k == "GetEnumItems" then return function() return list end end
      if k == "FromValue" then return function(a, v) if a == e then return byValue[v] end return byValue[a] end end
      rawerror("Enum." .. typeName .. " has no item '" .. tostring(k) .. "'", 2)
    end,
    __tostring = function() return "Enum." .. typeName end,
  }), byValue
end

local function registryEnum(typeName, kind)
  local list
  local t = {}
  return setmetatable(t, {
    __index = function(self, k)
      if k == "GetEnumItems" then
        return function()
          if not list then
            list = {}
            for _, id in ipairs(native.registryList(kind)) do list[#list + 1] = self[prettyName(id)] end
          end
          return list
        end
      end
      if type(k) ~= "string" then rawerror("Enum." .. typeName .. ": expected a name", 2) end
      local id = native.registryHas(kind, k)
      if not id then rawerror("Enum." .. typeName .. "." .. k .. " does not exist in Minecraft 26.3", 2) end
      local it = enumItem(typeName, k, id)
      rawset(self, k, it)
      return it
    end,
    __tostring = function() return "Enum." .. typeName end,
  })
end

-- ---------------------------------------------------------------------------
local keys = {}
for c in ("ABCDEFGHIJKLMNOPQRSTUVWXYZ"):gmatch(".") do keys[#keys + 1] = { c, c:lower() } end
local digits = { "Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine" }
for i, name in ipairs(digits) do keys[#keys + 1] = { name, tostring(i - 1) } end
for i, name in ipairs(digits) do keys[#keys + 1] = { "Keypad" .. name, "keypad." .. (i - 1) } end
for i = 1, 12 do keys[#keys + 1] = { "F" .. i, "f" .. i } end
for _, p in ipairs({
  { "Space", "space" }, { "Return", "enter" }, { "Enter", "enter" }, { "Tab", "tab" }, { "Backspace", "backspace" },
  { "Escape", "escape" }, { "LeftShift", "left.shift" }, { "RightShift", "right.shift" },
  { "LeftControl", "left.control" }, { "RightControl", "right.control" }, { "LeftAlt", "left.alt" }, { "RightAlt", "right.alt" },
  { "Up", "up" }, { "Down", "down" }, { "Left", "left" }, { "Right", "right" },
  { "Insert", "insert" }, { "Delete", "delete" }, { "Home", "home" }, { "End", "end" },
  { "PageUp", "page.up" }, { "PageDown", "page.down" }, { "CapsLock", "caps.lock" },
  { "Backquote", "grave.accent" }, { "Minus", "minus" }, { "Equals", "equal" },
  { "LeftBracket", "left.bracket" }, { "RightBracket", "right.bracket" }, { "BackSlash", "backslash" },
  { "Semicolon", "semicolon" }, { "Quote", "apostrophe" }, { "Comma", "comma" }, { "Period", "period" }, { "Slash", "slash" },
  { "MouseButton1", "mouse1" }, { "MouseButton2", "mouse2" }, { "MouseButton3", "mouse3" },
  { "MouseButton4", "mouse4" }, { "MouseButton5", "mouse5" },
}) do keys[#keys + 1] = p end
local KeyCode, keyByValue = staticEnum("KeyCode", keys)
I.keyByName = keyByValue

local Perspective = staticEnum("Perspective", {
  { "FirstPerson", "FIRST_PERSON" }, { "ThirdPersonBack", "THIRD_PERSON_BACK" }, { "ThirdPersonFront", "THIRD_PERSON_FRONT" } })

-- Enum.Packet.Move_Player_Pos: every packet of the game (filled from the game on first use).
-- Item fields: Name, Value (= PacketId, the packet name "move_player_pos"), Type ("out" = you send it, "in" = the
-- server sends it, "both"), Class ("ServerboundMovePlayerPacket$Pos"), Phase ("game", "configuration"...).
-- Enum.Packet["move_player_pos"] and Enum.Packet.FromValue("move_player_pos") work too.
local function packetEnum()
  local byName, byValue, list
  local function build()
    if list then return end
    byName, byValue, list = {}, {}, {}
    for _, d in ipairs(native.packetTypes()) do
      local it = byValue[d.id]
      if it then
        if it.Type ~= d.dir then it.Type = "both" end
        if d.class ~= "" and not it.Class:find(d.class, 1, true) then it.Class = it.Class .. ", " .. d.class end
      else
        it = enumItem("Packet", prettyName(d.id), d.id)
        it.Type, it.PacketId, it.Class, it.Phase = d.dir, d.id, d.class, d.phase
        byValue[d.id] = it
        byName[it.Name] = it
        list[#list + 1] = it
      end
    end
    table.sort(list, function(a, b) return a.Name < b.Name end)
  end
  return setmetatable({}, {
    __index = function(_, k)
      if k == "GetEnumItems" then return function() build(); return list end end
      if k == "FromValue" then return function(a, v) build(); return byValue[v == nil and a or v] end end
      build()
      local it = byName[k] or byValue[k]
      if it then return it end
      if type(k) == "string" then
        local low = k:lower()
        for _, x in ipairs(list) do if x.Name:lower() == low then return x end end
      end
      rawerror("Enum.Packet has no packet '" .. tostring(k) .. "' (see Enum.Packet.GetEnumItems())", 2)
    end,
    __tostring = function() return "Enum.Packet" end,
  })
end

Enum = setmetatable({
  KeyCode = KeyCode,
  BodyPart = staticEnum("BodyPart", {
    { "Head", "Head" }, { "Body", "Body" }, { "RightHand", "RightHand" }, { "LeftHand", "LeftHand" },
    { "RightLeg", "RightLeg" }, { "LeftLeg", "LeftLeg" }, { "Back", "Back" },
  }),
  Events = staticEnum("Events", { { "Attack", "attack" }, { "Break", "break" }, { "Place", "place" }, { "Interact", "interact" }, { "InteractEntity", "interact_entity" }, { "UseItem", "use_item" }, { "Click", "click" }, { "InventoryOpen", "inventory_open" }, { "InventoryClose", "inventory_close" }, { "InventoryClick", "inventory_click" }, { "ScreenOpen", "screen_open" }, { "Chat", "chat" }, { "Command", "command" }, { "ChatMessage", "chat_message" }, { "Drop", "drop" }, { "SlotChange", "slot_change" }, { "SwapHands", "swap_hands" }, { "Jump", "jump" }, { "Sneak", "sneak" }, { "Sprint", "sprint" }, { "Damage", "damage" }, { "Velocity", "velocity" }, { "Explosion", "explosion" }, { "Teleport", "teleport" }, { "Death", "death" }, { "Respawn", "respawn" } }),
  BindType = staticEnum("BindType", { { "Hold", "hold" }, { "Toggle", "toggle" }, { "Press", "press" }, { "DoubleTap", "double" } }),
  UserInputType = staticEnum("UserInputType", {
    { "Keyboard", "keyboard" }, { "MouseButton1", "mouse1" }, { "MouseButton2", "mouse2" }, { "MouseButton3", "mouse3" },
    { "MouseButton4", "mouse4" }, { "MouseButton5", "mouse5" } }),
  VideoSettings = staticEnum("VideoSettings", {
    { "MaxFps", "MaxFps" }, { "RenderDistance", "RenderDistance" }, { "SimulationDistance", "SimulationDistance" },
    { "Fov", "Fov" }, { "Brightness", "Brightness" }, { "GuiScale", "GuiScale" }, { "VSync", "VSync" },
    { "Fullscreen", "Fullscreen" }, { "ViewBobbing", "ViewBobbing" }, { "Particles", "Particles" }, { "Clouds", "Clouds" },
    { "EntityShadows", "EntityShadows" }, { "EntityDistance", "EntityDistance" }, { "AmbientOcclusion", "AmbientOcclusion" },
    { "BiomeBlend", "BiomeBlend" }, { "Mipmaps", "Mipmaps" }, { "FovEffects", "FovEffects" },
    { "DistortionEffects", "DistortionEffects" }, { "Perspective", "Perspective" } }),
  AudioSettings = staticEnum("AudioSettings", {
    { "Master", "MasterVolume" }, { "Music", "MusicVolume" }, { "Blocks", "BlocksVolume" }, { "Hostile", "HostileVolume" },
    { "Players", "PlayersVolume" }, { "Ambient", "AmbientVolume" }, { "Weather", "WeatherVolume" } }),
  ControlSettings = staticEnum("ControlSettings", {
    { "Sensitivity", "Sensitivity" }, { "InvertMouseY", "InvertMouseY" }, { "AutoJump", "AutoJump" },
    { "ToggleSprint", "ToggleSprint" }, { "ToggleCrouch", "ToggleCrouch" } }),
  ChatSettings = staticEnum("ChatSettings", { { "Scale", "ChatScale" }, { "Opacity", "ChatOpacity" }, { "Width", "ChatWidth" } }),
  Perspective = Perspective,
  Particles = staticEnum("Particles", { { "All", "ALL" }, { "Decreased", "DECREASED" }, { "Minimal", "MINIMAL" } }),
  Clouds = staticEnum("Clouds", { { "Off", "OFF" }, { "Fast", "FAST" }, { "Fancy", "FANCY" } }),
  ClickType = staticEnum("ClickType", {
    { "Pickup", "pickup" }, { "QuickMove", "quick_move" }, { "Swap", "swap" }, { "Clone", "clone" },
    { "Throw", "throw" }, { "QuickCraft", "quick_craft" }, { "PickupAll", "pickup_all" } }),
  ItemKind = staticEnum("ItemKind", {
    { "Bow", "bow" }, { "Crossbow", "crossbow" }, { "Trident", "trident" }, { "Spear", "spear" }, { "FishingRod", "rod" },
    { "Throwable", "throwable" }, { "Food", "food" }, { "Drink", "drink" }, { "Melee", "melee" }, { "Axe", "axe" },
    { "Tool", "tool" }, { "Shield", "shield" }, { "Block", "block" }, { "Other", "other" } }),
  EasingStyle = staticEnum("EasingStyle", {
    { "Linear", "Linear" }, { "Quad", "Quad" }, { "Cubic", "Cubic" }, { "Quart", "Quart" }, { "Sine", "Sine" },
    { "Exponential", "Exponential" }, { "Back", "Back" }, { "Bounce", "Bounce" }, { "Elastic", "Elastic" } }),
  EasingDirection = staticEnum("EasingDirection", { { "In", "In" }, { "Out", "Out" }, { "InOut", "InOut" } }),
  TextXAlignment = staticEnum("TextXAlignment", { { "Left", "left" }, { "Center", "center" }, { "Right", "right" } }),
  TextYAlignment = staticEnum("TextYAlignment", { { "Top", "top" }, { "Center", "center" }, { "Bottom", "bottom" } }),
  FillDirection = staticEnum("FillDirection", { { "Vertical", "vertical" }, { "Horizontal", "horizontal" } }),
  DataType = staticEnum("DataType", {
    { "Hitbox", "hitbox" }, { "Glow", "glow" }, { "Highlight", "highlight" }, { "Billboard", "billboard" }, { "All", "all" } }),
  Packet = packetEnum(),
  PacketDirection = staticEnum("PacketDirection", { { "Outgoing", "out" }, { "Incoming", "in" } }),
  ShowOn = staticEnum("ShowOn", {
    { "Game", "game" }, { "MainMenu", "mainmenu" }, { "Multiplayer", "multiplayer" }, { "Everywhere", "everywhere" },
    { "Hud", "hud" }, { "Inventory", "inventory" }, { "Chat", "chat" }, { "Pause", "pause" } }),
  SpeedMode = staticEnum("SpeedMode", {
    { "Attribute", "attribute" }, { "Velocity", "velocity" }, { "CFrame", "cframe" }, { "Effect", "effect" }, { "Strafe", "strafe" } }),
  FlyMode = staticEnum("FlyMode", {
    { "Creative", "creative" }, { "Velocity", "velocity" }, { "CFrame", "cframe" }, { "Glide", "glide" }, { "Jetpack", "jetpack" } }),
  Gamemode = staticEnum("Gamemode", {
    { "Survival", "survival" }, { "Creative", "creative" }, { "Adventure", "adventure" }, { "Spectator", "spectator" } }),
  EntityType = staticEnum("EntityType", {
    { "Player", "Player" }, { "Monster", "Monster" }, { "Animal", "Animal" }, { "Item", "Item" }, { "Experience", "Experience" },
    { "Projectile", "Projectile" }, { "Vehicle", "Vehicle" }, { "Other", "Other" } }),
  Items = registryEnum("Items", "item"),
  Blocks = registryEnum("Blocks", "block"),
  Entities = registryEnum("Entities", "entity"),
  -- InventoryClickType: how InventoryService.SlotClick clicks (M1 = left, M2 = right, Shift = move to the other side,
  -- Middle = creative copy, Drop / DropAll = Q / Ctrl+Q, DoubleClick = collect all, Key1-9 / Offhand = swap with the hotbar or offhand).
  InventoryClickType = staticEnum("InventoryClickType", { { "M1", "pickup:0" }, { "M2", "pickup:1" }, { "ShiftM1", "quick_move:0" }, { "ShiftM2", "quick_move:1" }, { "Middle", "clone:2" }, { "Drop", "throw:0" }, { "DropAll", "throw:1" }, { "DoubleClick", "pickup_all:0" }, { "Key1", "swap:0" }, { "Key2", "swap:1" }, { "Key3", "swap:2" }, { "Key4", "swap:3" }, { "Key5", "swap:4" }, { "Key6", "swap:5" }, { "Key7", "swap:6" }, { "Key8", "swap:7" }, { "Key9", "swap:8" }, { "Offhand", "swap:40" } }),
  Effects = registryEnum("Effects", "effect"),
  Sounds = registryEnum("Sounds", "sound"),
}, { __index = function(_, k) rawerror("Enum." .. tostring(k) .. " does not exist", 2) end })

-- Turns an EnumItem, a name ("Diamond Sword") or an id into the string Java expects.
I.idOf = function(v, what)
  if I.isEnumItem(v) then return v.Value end
  if type(v) == "string" then return v end
  if type(v) == "table" and type(v.Id) == "string" then return v.Id end
  rawerror((what or "value") .. ": expected an Enum or a string, got " .. type(v), 3)
end
I.keyOf = function(v)
  if I.isEnumItem(v) then return v.Value end
  if type(v) == "string" then
    local named = rawget(KeyCode, v)
    if named then return named.Value end
    return v:lower()
  end
  rawerror("expected Enum.KeyCode or a key name", 3)
end
