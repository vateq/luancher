# Luancher Lua API

This is the complete reference for writing Lua scripts for **Luancher**, a Minecraft launcher with a Fabric mod
that runs Lua 5.1.5 scripts inside the game (Minecraft 26.3). The API is Luancher's own: services
(`Services.X`), the live game as a tree (`game.Entities`, `game.Blocks`, `game.UserInterface`...), UI made with
`Services.InstanceService.Create`, `Enum` and signals with `:Connect`. It is written so you can paste this whole file
into an AI assistant and ask it to write scripts.

> **Notes for AI assistants writing Luancher scripts**
>
> 1. The language is **Lua 5.1** (no `goto`, no integer division `//`, no `utf8` library, use `unpack`, not `table.unpack`).
> 2. Get services as **`Services.Name`** (for example `Services.PlayerService`). There is **no** `game:GetService`,
>    no `Instance.new`, no `workspace`, no `task` library and no `tick()`: this is not Roblox. UI objects come from
>    `Services.InstanceService.Create(class, parent)`, the world from the `game` tree (section 3b), time from `os.clock()`.
> 3. Functions are called with a dot: `Services.PlayerService.SetSpeed(2)`. A colon call also works.
>    Object methods use a colon: `block:Break()`, `entity:Attack()`, `item:Select()`.
> 4. Code is **run**, like in an executor. There is no start/stop: a run ends by itself when it has
>    nothing left to do (no waiting threads, no connections, no UI, no drawings). The **Reset** button (End key)
>    ends all running code and undoes what it changed in the game. `wait(seconds)` and `waitTicks(n)` pause **without** freezing the game (20 ticks = 1 second).
>    Every loop must wait, or the run is ended after 100 ms.
> 5. Use `spawn(fn)` for parallel work. Signal callbacks may call `wait()`.
> 6. Changes to the game stay after a run ends by itself (speed, fly, hitboxes, x-ray, packet blocks). Undo them with code
>    (`PlayerService.SetSpeed(1)`, `EntityService.ResetData(entity, Enum.DataType.Hitbox)`, `GameService.ResetGame()`)
>    or with the **Reset** button, which also removes what code created (binds, UI, drawings, billboards, commands).
> 6b. The engine gives **data** (rich tables about entities, blocks, items, menus, packets), your code does the math,
>    and services **act**, mostly with packets: `ItemService.Interact`, `Entity:Attack`, `PacketService.Send` work
>    with a menu open and do not move the mouse.
> 7. Do not turn the camera unless the feature needs it. When it does, prefer the human camera:
>    `Services.CameraService.LookAt(target, "human")` or `CameraService.SetHumanize(true)`, and
>    `CameraService.Track(entity)` for following a moving target. Block breaking (`block:Break()`) and attacking
>    (`entity:Attack()`) do not need the camera to point at the target.
> 8. The API gives primitives. Higher level logic (choose the best tool, pick a target, decide when to eat) belongs
>    in the script. Do not invent functions that are not listed in this file.
> 9. Strings work wherever an enum is expected: `"diamond_sword"`, `"minecraft:diamond_sword"`, `Enum.Items.Diamond_Sword`.

## Contents

1. [Scripts, files and the editor](#1-scripts-files-and-the-editor)
2. [Runtime: threads, waiting and events](#2-runtime-threads-waiting-and-events)
3. [Data types](#3-data-types)
   * [The game tree](#3b-the-game-tree)
4. [Modules and addons (`require`)](#4-modules-and-addons-require)
5. [User interface](#5-user-interface)
6. [ESP and billboards](#6-esp-and-billboards)
   * [Inventory](#6a-inventory), [Game state and menus](#6b-game-state-and-menus-gameservice), [Packets and the packet spy](#6c-packets-and-the-packet-spy), [Java code](#6e-java-code-javaservice), [HUD: titles, action bar, boss bars, scoreboard](#6f-hud-titles-action-bar-boss-bars-scoreboard), [Crafting](#6g-crafting-craftingservice), [Events](#6h-events-see-and-cancel-what-happens-eventservice), [Luancher and MLua](#6i-luancher-mlua-and-the-console-servicesluancher), [The game window](#6j-the-game-window-gameservicetitle-and-gameservicewindow), [Hitboxes, targets and clicks](#6k-hitboxes-targets-and-clicks), [Items: NBT, slot clicks and textures](#6l-items-nbt-slot-clicks-and-textures), [Discord status](#6m-discord-status-discordpresenceservice), [Explorer](#6d-explorer)
7. [Camera, including human-like aim](#7-camera-including-human-like-aim)
8. [Common recipes](#8-common-recipes)
9. [HTTP](#9-http)
10. [Running code from the launcher or VS Code](#10-running-code-from-the-launcher-or-vs-code)
11. [Sandbox limits](#11-sandbox-limits)

Part 2 (generated from the source code) lists every service function, object method and enum.

## 1. Scripts, files and the editor

* Every `.lua` file in the instance's `scripts` folder is a separate script with its own Lua state. Sub-folders are allowed
  (`scripts/pvp/aura.lua`, the script's name is then `pvp/aura.lua`).
* **Right Shift** in game and in every menu (or the "◆ Luancher Lua" button in the main menu) opens the script panel: a file tree,
  editor tabs with a minimap and a scrollbar, **Run**, **Reset** and Save.
  **F9** opens the console in game and in every menu (logs, errors and a Lua prompt; drag over the log to select text, Ctrl+C copies, Ctrl+A selects all).
  **End** is Reset: it ends all running code and undoes its game changes.
* Run starts a new run every time (the file list shows how many are running). Code runs in the main menu too,
  so a script can show UI there (`gui.ShowOn`) and react with `GameService.OnMenuChange`.
* Editor keys: Ctrl+S save, F5 or Ctrl+Enter save and run, Ctrl+Space completions, Ctrl+/ comment, Ctrl+D duplicate line.
* The launcher's **Scripts** tab has the same files with a code editor (with a minimap) and Run / Reset.

## 2. Runtime: threads, waiting and events

| Function | What it does |
|---|---|
| `print(...)`, `warn(...)` | Writes to the F9 console, the editor output and the launcher console |
| `wait(seconds)` | Pauses this thread. Returns the time waited |
| `waitTicks(n)` | Pauses for n game ticks (20 per second) |
| `spawn(fn, ...)` | Starts fn in a new thread right away |
| `Services.RunService.Delay(seconds, fn, ...)` | Starts fn later |
| `on(event, fn)`, `once(event, fn)` | Low-level events: `"tick"`, `"chat"`, `"join"`, `"leave"`, `"target"`, `"blocktarget"`, `"menu"`, `"key"` |
| `script.name` | This script's file name |
| `os.clock()`, `ticks()` | Time in seconds, game ticks since the run started |
| `require(name)` | Loads a module, see section 4 |

**Signals** (`MouseButton1Click`, `RunService.Heartbeat`, `FishService.OnBite`, `EffectService.OnEffectAdded` and so on) have
`:Connect(fn)` (returns a connection with `:Disconnect()`), `:Once(fn)` and `:Wait(timeoutSeconds)`.

```lua
-- Typical structure of a script
local ps = Services.PlayerService
local enabled = false

Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function()
  enabled = not enabled
  Services.ChatService.ActionBar("My feature: " .. (enabled and "ON" or "off"))
end })

-- The connection keeps this run alive until Reset.
Services.RunService.Heartbeat:Connect(function()
  if enabled and ps.InGame() then
    -- work every tick
  end
end)
```

### Binds: keys and mouse buttons (BindService)

```lua
local binds = Services.BindService
-- Press (default): bindstart on press, bindend on release.
binds.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })
-- Hold: whileactive runs every tick while the key is held; bindend gets how long it was held.
binds.CreateBind({ bind = Enum.UserInputType.MouseButton4, bindtype = Enum.BindType.Hold,
  whileactive = function(bind, dt) print("held") end,
  bindend = function(bind, seconds) print("held for", seconds) end })
-- Toggle: each press switches between bindstart and bindend.
local t = binds.CreateBind({ bind = Enum.KeyCode.R, bindtype = Enum.BindType.Toggle,
  bindstart = function() print("on") end, bindend = function() print("off") end })
-- DoubleTap: two quick presses (window = seconds between them, 0.3 by default).
binds.CreateBind({ bind = Enum.KeyCode.Space, bindtype = Enum.BindType.DoubleTap, window = 0.25,
  bindstart = function() print("double jump") end })
-- Modifiers and a cooldown.
binds.CreateBind({ bind = Enum.KeyCode.F, modifiers = { Enum.KeyCode.LeftControl }, cooldown = 1,
  bindstart = function() print("Ctrl+F, at most once a second") end })
```

* Mouse buttons: `Enum.UserInputType.MouseButton1` (left), `MouseButton2` (right), `MouseButton3` (middle),
  `MouseButton4` and `MouseButton5` (the side buttons). `Enum.KeyCode.MouseButton4/5` work too.
* A bind has `Key`, `BindType`, `Name`, `Enabled`, `Active`, `Presses` and the methods `Delete()`, `SetEnabled(on)`,
  `IsActive()`, `SetActive(on)` (switch a Toggle bind by code), `Trigger()` (run bindstart now) and `SetKey(key)`.
* `GetBind(name or key)`, `GetBinds()`, `IsBound(key)`, `DeleteBind(bind, name or key)`, `ClearBinds()`.
* `BindService.WaitForKey(timeout?)` waits for the next key or mouse button you press and returns it, for
  "press a key to set the bind" menus.

A script without loops or connections just runs and ends: `print(Services.EntityService.GetTarget())`.

**Standard libraries.** `string`, `table`, `math` and `os.clock` are the normal Lua 5.1 ones, with these extras:
`table.find(t, value, init?)`, `table.clear`, `table.clone`, `table.deepclone`, `table.create(n, value)`, `table.pack`,
`table.unpack`, `table.keys`, `table.values`, `table.count`, `table.map(t, fn)`, `table.filter(t, fn)`, `table.reverse`,
`string.split(s, sep)` (plain text, `"a,,b"` gives three parts), `string.trim`, `string.startswith`, `string.endswith`,
`string.contains`, `math.clamp(x, min, max)`, `math.round` (halves away from zero), `math.sign`, `math.lerp(a, b, t)`.
String functions also work as methods: `("a b"):split(" ")`.
Text from the server: `string.removeformat(s)` (also `string.removetextnbt`) drops color codes (`§6`, `&6`, hex) and
JSON text, and `string.getnumber(s, index?)` reads a number out of it: `"§6Money: §e$1,234.50"` gives `1234.5`,
`"2.5k"` gives `2500`. `string.getnumbers(s)` returns all of them.

## 3. Data types

| Type | Constructors and members |
|---|---|
| `Vector3` | `Vector3.new(x, y, z)`, `+ - * /`, `.X .Y .Z`, `.Magnitude`, `.Unit`, `:DistanceTo(v)`, `:Dot(v)`, `:Cross(v)`, `:Lerp(v, t)` |
| `Vector2` | `Vector2.new(x, y)` |
| `UDim`, `UDim2` | `UDim.new(scale, offset)`, `UDim2.new(xs, xo, ys, yo)`, `UDim2.fromOffset(x, y)`, `UDim2.fromScale(x, y)`; `.X.Offset`, `.Y.Scale` |
| `Color3` | `Color3.new(r, g, b)` (0-1), `Color3.fromRGB(r, g, b)` (0-255), `Color3.fromHex("#3DDC84")`, `Color3.fromHSV(h, s, v)` |
| Block | from `Services.Blocks`: `.X .Y .Z .Position .Id .Name .Air .Hardness .Tool .ToolTier .RequiresTool .Transparency` and methods (Part 2) |
| Entity | from `Services.EntityService`: `.Id .Name .Type .TypeName .Position .EyePosition .Health .MaxHealth .Distance .IsPlayer .Hitbox` |
| Item | from `Services.ItemService`: `.Slot .Id .Name .Count .Empty .Durability .MaxDurability .ToolType` and `:Select()` |

**More data on every object.** Entities, blocks and items carry many more fields (vectors are `Vector3`):

| Object | Extra fields |
|---|---|
| Entity | `Size`, `BoundingBox` (`.Min`, `.Max`), `Velocity`, `LookVector`, `EyeHeight`, `OnGround`, `Sprinting`, `Sneaking`, `Swimming`, `InWater`, `InLava`, `OnFire`, `FireTicks`, `Invisible`, `Glowing`, `Silent`, `NoGravity`, `FallDistance`, `Age`, `DisplayName`, `CustomName`, `Team`, `Vehicle`, `Passengers`, `HitboxModified` |
| Living entity | `ArmorValue`, `Armor` (`{Head, Chest, Legs, Feet}`, each `{Id, Name, Count, Durability, MaxDurability, Enchantments}`), `MainHand`, `OffHand`, `Absorption`, `HurtTime`, `DeathTime`, `HeadYaw`, `BodyYaw`, `IsBaby`, `UsingItem`, `Blocking`, `Effects` (`{Id, Level, Duration}`), `Gamemode` (players) |
| Item on the ground | `Item` (`{Id, Name, Count, ...}`), `ItemAge`; XP orb: `XP` |
| Block | `State` (`{facing = "north", ...}`), `Solid`, `FullBlock`, `Liquid`, `Fluid`, `Replaceable`, `LightEmission`, `Light`, `BlastResistance`, `Friction`, `SpeedFactor`, `HasBlockEntity`, `Collision`, `CollisionBox` |
| Item | `Key`, `Rarity`, `MaxStack`, `HasCustomName`, `Food` (`{Nutrition, Saturation, CanAlwaysEat}`), `Lore`, `AttackDamage`, `AttackSpeed`, `Components` |

**Item kinds.** `item.Key` is the same for items of the same id **and** the same data (name, lore, enchantments, custom data;
durability does not count). Two papers with different names have different Keys. Item queries
(`FindItem`, `FindItems`, `CountItem`, `SelectItem`, `HasItem`) take a string (kind, id, exact name), an item object
(same Key), a filter table `{Id =, Name =, Key =, Kind =, Slot =, Lore = "text in a lore line"}` or a function.
`ItemService.OnItemAmountChange:Connect(function(old, new, item) end)` fires per Key, with the stack that changed:

```lua
Services.ItemService.OnItemAmountChange:Connect(function(old, new, item)
  if new > old then print("got", new - old, item.Name, "now", Services.ItemService.CountItem(item)) end
end)
```

`Entity:Refresh()` / `Block:Refresh()` read fresh data. `EntityService.ResetData(selector, Enum.DataType.X)` undoes code changes
(`Hitbox`, `Glow`, `Highlight`, `Billboard`, `All`); the selector is an entity, an id, a UUID, a type, a TypeName or `"All"`.

`Entity.TypeName` is one of `"Player"`, `"Monster"`, `"Animal"`, `"Villager"`, `"Item"`, `"Experience"`, `"Projectile"`, `"Vehicle"`, `"Other"`.
Inventory slots: 1-9 hotbar, 10-36 main inventory, 37-40 armor, 41 offhand.

## 3b. The game tree

`game` is the live game as a tree. Every node has `Name`, `ClassName`, `GetChildren()` and `FindFirstChild(name)`;
"." and ":" calls both work. The explorer (`explorer.lua`) shows this tree.

| Node | Children and members |
|---|---|
| `game.Entities` | `GetChildren(radius?)` every loaded entity, nearest first (64 blocks); `GetPlayers()`, `GetNearest(radius, filter)`, `GetEntity(id)`, `.Target`, `.LocalPlayer` |
| `game.Players` | `GetChildren()` the players in the world, `GetPlayer(name)`, `.LocalPlayer` |
| `game.Blocks` | `GetChildren(radius?)` non-air blocks around you (4 blocks, max 128); `GetBlock(x, y, z)`, `FindBlocks(block or {blocks}, radius up to 128, limit)`, `FindNearest(block, radius)`, `GetDeleted()`, `.Target` |
| `game.Inventory` | `GetChildren()` the item stacks you carry |
| `game.World` | `.Time`, `.ClockTime`, `.Day`, `.IsDay`, `.IsRaining`, `.IsThundering`, `.Dimension`, `.Biome`, `.Fps`, `.Server`, `.IsSingleplayer`, `.PlayerCount`, `.Light`, `Raycast(origin, direction)`, `GetInfo()` |
| `game.Camera` | `.Position`, `.LookVector`, `.Yaw`, `.Pitch`, `.FieldOfView`, `.Perspective` (settable: `FieldOfView`, `Perspective`) |
| `game.LocalPlayer` | you: `.Name`, `.Position`, `.Health`, `.Food`, `.Id`... |
| `game.UserInterface` | the guis of this script (`LocalGui`, `MinecraftGui`, `WorldGui`), `ClearAllChildren()` |

`game:IsInGame()` is false in the menus; then the world nodes have no children.

```lua
for _, e in game.Entities:GetChildren(16) do
  if e.TypeName == "Monster" then print(e.Name, math.floor(e.Distance)) end
end
local hit = game.World.Raycast()            -- what you look at: hit.Block or hit.Entity, hit.Position, hit.Distance
print(game.Blocks.Target, game.World.Time, #game.Inventory:GetChildren())
```

## 4. Modules and addons (`require`)

`require("name")` loads `scripts/name.lua`, `scripts/lib/name.lua` or `scripts/addons/name.lua` (in that order), runs it once
per script and returns what the file returns. Circular requires raise an error.

```lua
-- scripts/lib/util.lua
local M = {}
function M.round(x) return math.floor(x + 0.5) end
return M

-- any script
local util = require("util")
print(util.round(2.6))
```

**Addons** are modules you install from the launcher's **Addons** tab (they are copied into `scripts/addons`):

* `humancam`: human-looking camera moves (`HumanCam.LookAt`, `Glance`, `Follow`, `LookAround`, profiles `calm`, `normal`, `fast`).
* `pathing`: Baritone-like movement (`Pathing.Goto(pos)`, `GotoBlock(id)`, `Follow(name)`, `Mine(id, count)`, `Stop()`,
  `RegisterCommands()` for `/goto`, `/follow`, `/mine`, `/stop`).

## 5. User interface

UI objects are made with **`Services.InstanceService.Create(class, parent?)`**. A gui is the root and is shown as soon as
it is created (its `Parent` is `game.UserInterface`; `gui.Parent = nil` hides it, `gui:Destroy()` removes it):

* **`LocalGui`**: Luancher style (dark panels, rounded corners, smooth font). Sizes are in Lua UI pixels; the player sets
  the overall size in "LuaClient settings".
* **`MinecraftGui`**: looks like the game's own menus. Buttons, text boxes, sliders, checkboxes and dropdowns use the
  Minecraft widget textures and font, and the gui uses Minecraft's GUI scale (a 200 x 20 button is as big as the
  "Singleplayer" button). Any element can override it with `Style = "Local"` or `Style = "Minecraft"`.
* **`WorldGui`**: floats above an entity, a block or a point (`Adornee`, `StudsOffset`, `MaxDistance`).

```lua
local Create = Services.InstanceService.Create

local gui = Create("LocalGui")
local frame = Create("Frame", gui)
frame.Size = UDim2.fromOffset(180, 120)
frame.Position = UDim2.new(0, 20, 0, 30)
frame.BackgroundColor = Color3.fromRGB(20, 24, 33)
frame.Draggable = true
Create("Corner", frame).CornerRadius = UDim.new(0, 8)
local stroke = Create("Stroke", frame)
stroke.Color, stroke.Thickness, stroke.Transparency = Color3.fromHex("#3DDC84"), 1, 0.4
local pad = Create("Padding", frame)
pad.PaddingLeft, pad.PaddingTop = UDim.new(0, 6), UDim.new(0, 6)
Create("ListLayout", frame).Padding = UDim.new(0, 4)

local fly = Create("Toggle", frame)
fly.Size = UDim2.new(1, 0, 0, 16)
fly.Text = "Fly"
fly.Toggled:Connect(function(on) Services.PlayerService.SetFly(on) end)

Services.CursorService.Unlock()   -- free the mouse to click the UI in game (Esc locks it again)
```

A Minecraft-style button in the main menu and the pause menu:

```lua
local Create = Services.InstanceService.Create
local gui = Create("MinecraftGui")
gui.ShowOn = { Enum.ShowOn.MainMenu, Enum.ShowOn.Pause }
local b = Create("TextButton", gui)
b.Position = UDim2.fromOffset(6, 40)
b.Size = UDim2.fromOffset(120, 20)
b.Text = "My button"
b.MouseButton1Click:Connect(function() Services.SoundService.PlayClick() end)
```

* **Classes:** guis `LocalGui`, `MinecraftGui`, `WorldGui`; elements `Frame`, `ScrollingFrame`, `TextLabel`, `TextButton`,
  `TextBox`, `Toggle`, `Checkbox`, `Slider` (`Min`, `Max`, `Step`, `Value`), `Dropdown` (`Options`, `Selected`),
  `ItemIcon` (`Item`), `ListLayout` (`Padding`, `FillDirection`). `Services.InstanceService.GetClasses()` lists them.
* **Modifiers** (put inside an element): `Corner` (`CornerRadius`), `Stroke` (`Color`, `Thickness`, `Transparency`, `Enabled`),
  `Gradient` (`StartColor`, `EndColor`, `StartTransparency`, `EndTransparency`, `Rotation`), `Padding` (`PaddingLeft/Top/Right/Bottom`).
* **Properties:** `Name`, `Parent`, `Position`, `Size`, `AnchorPoint`, `Visible`, `ZIndex`, `LayoutOrder`, `BackgroundColor`,
  `BackgroundTransparency` (alias `Transparency`), `BorderColor`, `BorderSize`, `Draggable`, `Active`, `ClipsDescendants`,
  `Text`, `TextColor`, `TextSize`, `TextTransparency`, `TextWrapped`, `TextXAlignment`, `TextYAlignment`, `PlaceholderText`,
  `AccentColor`, `Style`, `AbsolutePosition`, `AbsoluteSize`. A gui also has `ShowOn`, `Enabled`, `DisplayOrder`.
* **Events:** `MouseButton1Click`, `MouseButton2Click`, `Activated`, `MouseButton1Down/Up`, `MouseEnter`, `MouseLeave`, `Toggled`,
  `ValueChanged`, `SelectionChanged`, `Focused`, `FocusLost(enterPressed)`, `DragEnded`, `Changed`, `GetPropertyChangedSignal("Text")`.
* **Methods:** `Destroy`, `Clone`, `GetChildren`, `GetDescendants`, `FindFirstChild`, `FindFirstChildOfClass`, `WaitForChild`,
  `ClearAllChildren`, `IsA` (a class, `"Gui"`, `"Element"`, `"Modifier"`), `GetProperties`, `GetFullName`, `CaptureFocus`,
  `ReleaseFocus`. Children are reachable by name: `frame.Title`.
* `gui.ShowOn` decides where it is visible: `Enum.ShowOn.Game` (default), `MainMenu`, `Multiplayer`, `Pause`, `Inventory`,
  `Chat`, `Hud`, `Everywhere`, or a table of several. `gui.Enabled = false` hides it.
* Animations: `Services.TweenService.Create(obj, 0.3, { Position = UDim2.fromOffset(40, 40) }):Play()`; the second argument is
  seconds or `{Time, Style = Enum.EasingStyle.Quad, Direction = Enum.EasingDirection.Out, RepeatCount, Reverses, Delay}`.
* The UI is drawn above inventories and chests and stays clickable there.

## 6. ESP and billboards

`Services.BillboardService` draws labels, boxes, health bars and tracers on entities, blocks and points, visible through walls.

```lua
local bbs = Services.BillboardService
for _, e in Services.EntityService.GetEntities({ range = 48 }) do
  if e.TypeName == "Monster" then
    bbs.AddEntity(e, { Name = true, Distance = true, Box = true, Health = true, Color = Color3.fromRGB(255, 90, 90) })
  end
end
local chest = bbs.AddBlock(Vector3.new(10, 64, -3), { Text = "Chest", Color = Color3.fromRGB(255, 150, 40), Distance = true })
chest.Text = "Loot!"      -- properties can be changed later
chest:Remove()
```

Billboard properties: `Text`, `Color`, `Background`, `BackgroundTransparency`, `Offset`, `MaxDistance`, `TextScale`, `Box`, `Health`,
`Distance`, `Tracer`, `Name`, `Visible`. Methods `:SetTarget(target)`, `:Remove()`. `BillboardService.Clear()` removes all of this script's billboards.

For full custom drawing use a `WorldGui` with `Adornee = entity` (or a block or a Vector3), `StudsOffset`, `MaxDistance`,
and normal UI children; or `CameraService.WorldToScreen(pos)` and position your own `TextLabel` every tick.

**3D lines and boxes.** `RenderService.DrawLine(from, to, props)` and `RenderService.DrawBox(target, props)` draw in the world
every frame, so a line to an entity follows it smoothly. `from` / `to` / `target` can be a `Vector3`, a block, an entity or
`"camera"` (the crosshair, for tracers). They return a Drawing: change `Color`, `Thickness`, `Transparency`, `FillTransparency`,
`Visible` at any time, `:Remove()` it. `RenderService.ClearDrawings()`, `GetDrawingCount()`.

```lua
local r = Services.RenderService
local tracer = r.DrawLine("camera", zombie, { Color = Color3.fromRGB(255, 80, 80), Thickness = 2 })
local box = r.DrawBox(zombie, { Color = Color3.new(1, 1, 1), FillTransparency = 0.8 })
```

The `esplib` addon builds a full ESP from these:

```lua
local ESP = require("esplib")
local esp = ESP.new({ Boxes = true, Tracers = true, Names = true, Health = true, MaxDistance = 64,
  Filter = function(e) return e.TypeName == "Monster" or e.IsPlayer end })
esp:Start()               -- esp:Stop(), esp:Count(), esp:Set("Tracers", false)
local one = ESP.Add(Services.EntityService.GetTarget(), { Color = Color3.new(1, 1, 0) })   -- one entity; one:Remove()
```

Block ESP marks blocks instead of entities. It rescans with `FindBlocks` every `Interval` ticks (default 20):

```lua
local beacons = ESP.Blocks({ Blocks = { Enum.Blocks.Beacon, "minecraft:spawner" }, Tracers = true, MaxDistance = 128,
  Color = Color3.fromRGB(80, 220, 255) }):Start()   -- beacons:GetBlocks(), :Count(), :Stop()
local one = ESP.AddBlock(Services.Blocks.GetBlock(10, 64, 10))   -- one block; one:Remove()
```

The example script `esp_players_beacons.lua` shows players and beacons together (P / B toggle them).

## 6a. Inventory

Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor, 41 offhand. These are inventory clicks (packets), so they work
with no menu open, and with a chest open when the slot is shown.

```lua
local inv = Services.InventoryService
inv.MoveItem(5, 20)            -- the stack from slot 5 to slot 20 (a different item there swaps places)
inv.MoveItem(5, 20, 8)         -- only 8 items; returns how many moved
inv.SwapSlots(1, 36)
inv.ToOffhand("totem")         -- slot number, item object or item query
inv.FromOffhand()              -- to the first empty slot, or inv.FromOffhand(9)
```

## 6b. Game state and menus (GameService)

Every menu has an id: `main_menu`, `singleplayer`, `multiplayer`, `settings`, `pause`, `chat`, `inventory`, `chest`, ...
and `"none"` in game with no menu open.

```lua
local game_ = Services.GameService
print(game_.IsInGame(), game_.IsInMenu(), game_.CurrentMenuId(), game_.CurrentMenuName(), game_.CurrentMenuTitle())
game_.OnMenuChange:Connect(function(id, old) print("menu", old, "->", id) end)
game_.OnGameJoin:Connect(function() print("joined", game_.GetServer().Address) end)
game_.OnGameLeave:Connect(function() print("left") end)
game_.CloseMenu()    -- closes the open menu
game_.ResetGame()    -- undoes every game change made by code (the Reset button does this and ends all code)
```

`GetServer()` returns `{InGame, Singleplayer, Address, Name, Dimension, Players}`. `GetMenuIds()` lists the known ids.

## 6c. Packets and the packet spy

Packets are the main way services act. `PacketService.Block(name, direction)` cancels packets, `Modify` edits them, and the spy
records everything the client sends and receives:

```lua
local packets = Services.PacketService
packets.StartCapture()
Services.ActionService.Jump()
wait(0.5)
packets.StopCapture()
local list = packets.GetPackets({ direction = "out" })   -- {Id, Name, Class, Direction, Time, Blocked}
for _, pk in ipairs(list) do print(pk.Direction, pk.Name) end
local pk = list[1]
if pk then
  print(packets.GetFields(pk))                   -- {x = 10.5, y = 64, onGround = true, ...}
  packets.Resend(pk)                             -- send it again (outgoing) or process it again (incoming)
  packets.Resend(pk, { onGround = true })        -- with changed fields
  print(packets.ToCode(pk))                      -- Lua code that creates this packet
end
local p = packets.Create("ServerboundSetCarriedItemPacket", { slot = 2 })
```

Also `StartCapture/StopCapture/ClearCapture/GetPackets(filter)`, `GetFieldTypes`, `ToString`, `Process`, `GetKnownPackets`.
The **`packetspy.lua`** script is a ready remote spy: run it, press **K** to show the window and **M** for the mouse.
It records, filters, shows fields, resends, blocks and copies code.

### Hooks: see, change or drop a packet (HookService)

`Services.HookService.HookPacket(name?, fn, direction?)` calls `fn(packet)` for every matching packet **before** it is sent
(`"out"`) or **before** the game handles it (`"in"`, default both). The hook runs on the game thread, in order, so what it
returns decides what happens to the packet:

```lua
local hooks = Services.HookService

-- Drop every arm swing (the server never sees it).
local h = hooks.HookPacket("punch", function(packet) return false end, "out")

-- Change a field of an incoming packet before the game handles it.
hooks.HookPacket("set_health", function(packet)
  print(packet.Name, packet:Get("health"))
  packet:Set("health", 20)            -- the game sees full health
end, "in")

-- Look at everything that goes out.
hooks.HookPacket(nil, function(packet) print(packet:ToString()) end, "out")

wait(5)
print(h.Count, h.Cancelled)           -- how many packets the hook saw and dropped
h:Unhook()                            -- or h:SetEnabled(false); hooks.UnhookAll()
```

* `name` is a packet name from the spy (`move_player_pos`, `set_health`, `punch`), part of one, or a class
  (`ServerboundUseItemPacket`); `nil` hooks every packet.
* `packet.Name`, `packet.Class`, `packet.Direction` ("Outgoing" or "Incoming"), `packet.Fields` (all fields), `packet:Get(field)`,
  `packet:Set(field, value)`, `packet:Cancel()`, `packet:IsCancelled()`, `packet:ToString()`.
* Return `false` (or call `packet:Cancel()`) to drop it. Changes made with `Set` (or a returned table of fields) are applied to the packet.
* Packets that the hook's own script sends while the hook runs are not hooked again, so a hook can send packets safely.
* `HookService.GetHooks()` lists the hooks of the script; they end with the run (Reset).

**Packet-based player mods.** `PlayerService.SetCriticals(true)` makes every attack on the ground a critical hit with packets (no jump; the hit reaches the server two ticks later, because Minecraft 26.3 allows only one position packet per tick). `PacketService.Resend` of a position packet also waits for a free tick.
`PlayerService.SetNoFall(true)` edits outgoing move packets, so it works with any fly mode. `ItemService.Interact`, `UseItem`,
`Hit`, `InteractStart/Stop` and `Entity:Attack()` use packets too and work while a menu is open.

### Enum.Packet and the packet spy window

`Enum.Packet` has every packet of the game: `Enum.Packet.Move_Player_Pos.Value` is `"move_player_pos"`, `.Type` is
`"out"` (you send it), `"in"` (the server sends it) or `"both"`, `.Class` the Java class. Use it anywhere a packet name
goes: `HookService.HookPacket(Enum.Packet.Attack, fn)`, `PacketService.Block(Enum.Packet.Attack)`.
`HookPacket("*", fn)` hooks every packet.

The **packetspy.lua** script shows every packet type with its count (`move_player_pos x120`); click one to see each
time it was sent, click that to see its fields and Resend it, Block / Unblock the type, copy Lua code or the fields,
or hide the type.

## 6e. Java code (JavaService)

When the Lua API has no function for something, run Java inside the game. The code is compiled by the game's own Java
(the first compile takes about a second, the same code is compiled once) and has Minecraft, Fabric and every mod on the
classpath. `mc` (Minecraft), `player` (LocalPlayer or null) and `args` (Object[]) are ready; `import` lines may come first;
`return` gives a value back to Lua (numbers, strings, booleans, lists and maps become Lua values).

```lua
local java = Services.JavaService
local name = java.ExecuteJavaCode([[
  import net.minecraft.world.level.block.Blocks;
  return player.getName().getString() + " stands on " + mc.level.getBlockState(player.blockPosition().below()).getBlock().getName().getString();
]])
local add = java.Compile("return ((Number) args[0]).intValue() + ((Number) args[1]).intValue();")
print(name, add(2, 3))
```

A source with its own class runs its `static run()` / `run(Object[] args)`. Errors come back as Lua errors with the line
number. This is full Java access, so run only code you trust.

## 6f. HUD: titles, action bar, boss bars, scoreboard

These services read what the server shows, let a script show its own version (client side, only you see it) and hide
each part with `SetVisible(false)`. Their signals check the HUD every tick, so they also fire for server messages.

| Service | Main functions |
|---|---|
| `TitleService` | `GetTitle()`, `GetSubtitle()`, `IsShowing()`, `GetTimes()`, `Show(title, subtitle?, stay?, fadeIn?, fadeOut?)` (seconds), `Clear()`, `OnTitle(title, subtitle)` |
| `ActionBarService` (the text above the hotbar) | `GetText()`, `IsShowing()`, `Show(text)`, `OnMessage(text)` |
| `BossBarService` | `GetBossBars()`, `Find(text)`, `Create({Name, Progress, Color, Overlay})` gives a bar you change (`bar.Progress = 0.3`, `bar:Remove()`), `OnAdded`, `OnRemoved`, `OnChanged` |
| `SidebarService` (scoreboard on the right) | `Get()`, `GetTitle()`, `GetLines()`, `Find(text)`, `Set(title, lines)`, `Clear()`, `OnChange(sidebar)` |
| `ScoreboardService` | `GetObjectives()`, `GetObjective(name)`, `GetDisplayed("sidebar" / "list" / "below_name")`, `GetScores(objective)`, `GetScore(player, objective)`, `GetTeams()`, `GetTeam(player)`, `IsTeammate(player)` |

All of them also have `SetVisible(bool)` and `IsVisible()` (except ScoreboardService, which has no HUD part).
Boss bar colors are `"pink"`, `"blue"`, `"red"`, `"green"`, `"yellow"`, `"purple"`, `"white"`; overlays are `"progress"`,
`"notched_6"`, `"notched_10"`, `"notched_12"`, `"notched_20"`. Only bars made by your script can be changed.

```lua
-- Show the coins from the server sidebar as a boss bar, and hide the sidebar itself.
local bar = Services.BossBarService.Create({ Name = "Coins", Progress = 0, Color = "yellow" })
Services.SidebarService.SetVisible(false)
Services.SidebarService.OnChange:Connect(function(sb)
  local line = sb and Services.SidebarService.Find("Coins")
  local coins = line and tonumber(line:match("%d+")) or 0
  bar.Name = "Coins: " .. coins
  bar.Progress = math.clamp(coins / 1000, 0, 1)
end)
Services.TitleService.OnTitle:Connect(function(title) print("Title:", title) end)
```

## 6g. Crafting (CraftingService)

The 2x2 grid of your inventory works without opening anything. For 3x3 recipes open a crafting table first:
`block:Interact()` right-clicks a block (crafting table, chest, furnace, door, button...).

| Function | What it does |
|---|---|
| `FastCraft(item, count?)` | Crafts with the recipe book, like clicking the recipe there. `count` = how many items, `"all"` = as many as you can. Returns how many were made |
| `SlotCraft(slots, take?)` | Puts items into the grid yourself: `{[1] = "oak_planks", [3] = "oak_planks"}` (slots left to right, top to bottom: 1-4 in the inventory, 1-9 in a table). Takes the result unless `take` is false, returns it |
| `GetRecipes(item?, craftableOnly?)` | Recipes from your recipe book that fit the open grid: `{Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}` |
| `CanCraft(item)` | `true` when you have the items and it fits; second value `true` = it needs a crafting table |
| `GetGrid()`, `IsTableOpen()` | The open grid: `{Type, Width, Height, Grid, Result}` |
| `PlaceRecipe(recipe, all?)`, `Take(all?)`, `Clear()` | The single steps: put a recipe in, take the result, empty the grid |

```lua
local cs = Services.CraftingService
cs.FastCraft("oak_planks", "all")
local tbl = Services.Blocks.FindNearest("crafting_table", 4)
if tbl then tbl:Interact() wait(0.3) cs.FastCraft("wooden_pickaxe") Services.GameService.CloseMenu() end
```

## 6h. Events: see and cancel what happens (EventService)

`EventService` tells you about the game's actions **before** they happen, and you can cancel them. Every handler gets
the thing the event is about and the event object:

```lua
local E = Services.EventService

E.OnAttack:Connect(function(entity, event)            -- you hit an entity
  if entity.Name == "Friend" then E.CancelEvent(event) end
end)
E.OnBreak:Connect(function(block, event) print("breaking", block) end)
E.OnClick:Connect(function(target, event) print(event.Button, target) end)   -- Entity, Block or nil
E.OnInventoryOpen:Connect(function(inventory, event) print(inventory.Type, inventory.Title) end)
E.OnInventoryClose:Connect(function(inventory, event) end)

E.OnAnyEvent:Connect(function(data, event)
  print(event, event == Enum.Events.Break)              -- Enum.Events.Break true
end)
```

* `EventService.CancelEvent(event)` (or `event:Cancel()`) stops the action. Call it in the handler, before it waits.
* A cancelled event is kept. `EventService.UnCancelEvent(event)` (or `event:UnCancel()`) later lets it happen after all:
  the attack hits, the block is broken (in survival it starts breaking), the menu opens or closes, the message is sent.

```lua
-- Every chest stays open 2 seconds longer.
E.OnInventoryClose:Connect(function(inventory, event)
  if inventory.IsPlayerInventory then return end
  E.CancelEvent(event)
  wait(2)
  E.UnCancelEvent(event)
end)
```

* The event object: `event.Name` ("Attack"), `event.Type` (`Enum.Events.Attack`), `event.Cancelled`,
  `event.Cancelable`, `event.Time`, `event.Data` (what the handler got first) and fields such as `Entity`, `Block`,
  `Position`, `Velocity`, `Item`, `Slot`, `Message`, `Button`, `Inventory`. `event == Enum.Events.X` compares the type.
* Events (`Enum.Events.*`): `Attack`, `Break`, `Place`, `Interact`, `InteractEntity`, `UseItem`, `Click`,
  `InventoryOpen`, `InventoryClose`, `InventoryClick`, `ScreenOpen`, `Chat`, `Command`, `ChatMessage`, `Drop`,
  `SlotChange`, `SwapHands`, `Jump`, `Sneak`, `Sprint` (these two cannot be cancelled), `Damage`, `Velocity`
  (cancel = no knockback), `Explosion`, `Teleport`, `Death`, `Respawn`. Each one has `EventService.On<Name>`.
* `EventService.CreateEvent(type, fields?)` makes an event: `Enum.Events.X` or your own name. `EventService.FireEvent(event)`
  runs your handlers; a game event that nobody cancels also does its action (`Chat` sends `Message`, `Attack` hits
  `Entity`, `Jump` jumps). `EventService.Connect(type, fn)` listens by type, also for your own names.
* Your script's own actions (for example `EntityService.Attack` in your code) do not fire your script's events, so a
  handler never loops on itself. Other scripts see them.

## 6i. Luancher, MLua and the console (Services.Luancher)

```lua
local L = Services.Luancher
print(L.MLua.Version)                                  -- "1.0.1": the engine version (1.0.2, 1.0.3... with each update)
local a, b = L.MLua.Run([[print("hi"); return 10, ...]], 5)   -- runs code from a string: a = 10, b = 5
local f, err = L.MLua.Load("return 1 +")              -- compiles only: nil and the syntax error

L.DisableMenuOpening()        -- F9, Right Shift and the game's menu keys open nothing (e.g. while your text box is focused)
L.EnableMenuOpening()         -- also happens on its own when the script ends
print(L.IsMenuOpeningEnabled())

L.OnMenuOpen:Connect(function() print("Luancher panel opened") end)
L.OnConsoleOpen:Connect(function() print("F9 console opened") end)
L.OnConsoleLog:Connect(function(message, type, source)   -- type: "print", "warn" or "error"
  if type == "error" then Services.ChatService.Show("Error in " .. source) end
end)
L.ShowLogsInChat(true)        -- every console line also appears in the chat
```

* `warn("text")` writes a yellow line and the script goes on. `error("text")` stops the script with that error.
* In the chat, `/run print("hi")` or `/lua code` runs Lua like the F9 console; what it prints shows in the chat.
  Quotes around the code are optional: `/run "Services.PlayerService.Jump()"`.
* `Services.ChatService.IsChatting()` is true while the chat (T or /) is open; `GetChatText()` is what is typed.

## 6j. The game window (GameService.Title and GameService.Window)

```lua
local G = Services.GameService
print(G.Title.Get())               -- "Minecraft* 26.3 - Multiplayer (3rd-party Server)"
G.Title.Set("MLua minecraft")
G.Title.Reset()

local W = G.Window
print(W.GetSize().Width, W.GetSize().Height, W.GetPosition().X)
W.SetSize(1280, 720)
W.SetPosition(100, 100)
W.Maximize(); W.Minimize(); W.Restore(); W.Focus()
W.SetFullscreen(true)              -- like F11
print(W.GetInfo())                 -- {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}
```

Joining and leaving:

```lua
G.Leave()                          -- to the main menu
G.Connect("play.example.com", 25565)   -- or G.Connect("play.example.com:25565"); leaves the current world first
G.Reconnect()                      -- the last server again
print(G.GetWorlds())               -- singleplayer world folders
G.JoinWorld("New World")
print(G.GetAddress(), G.IsSingleplayer())
G.Quit()                           -- closes Minecraft
```

## 6k. Hitboxes, targets and clicks

```lua
local mob = Services.EntityService.GetTarget()          -- the entity you look at (or nil)
local block = Services.Blocks.GetTarget()               -- the block you look at
local any = Services.PlayerService.GetTarget()          -- the entity, else the block, else nil

if mob then
  local hb = mob.Hitbox                                  -- also mob._d.Hitbox
  hb.Size = Vector3.new(2, 3, 2)                         -- your client uses this box: crosshair, hits, F3+B
  hb.Offset = Vector3.new(0, 1, 0)                       -- moves the box; hb.Position = a world point for its center
  hb.Visible = true                                      -- drawn like F3+B, for this entity only
  hb.Color = Color3.fromRGB(255, 0, 0)
  hb.Transparency = 0.6                                  -- fill (1 = outline only)
  hb.Rotation = 45                                       -- degrees around Y (drawn only: a box cannot turn)
  hb.LineWidth = 2
  print(hb.IsModified, hb.Size, hb.Position)
  hb:Reset()                                             -- everything back
end

local P = Services.PlayerService
P.Click("Left")      -- a real click: attack / start mining; "Right" = use / place; "Middle" = pick block
P.Attack()           -- hit the entity you look at (or P.Attack(entity))
P.Interact()         -- right click what you look at (or P.Interact(entity))
P.UseItem()          -- use the held item
P.OnClick:Connect(function(target, event) print(event.Button, target) end)   -- same as EventService.OnClick
```

The server keeps its own hitboxes: a bigger box lets you aim at the entity from further around it, but the server
still checks the reach.

## 6l. Items: NBT, slot clicks and textures

```lua
local IS = Services.ItemService
print(IS.GetNbt())                -- the held item: {components:{...},count:1,id:"minecraft:diamond_sword"}
local t = IS.GetNbt(1, true)      -- slot 1 as a table
t.components["minecraft:custom_name"] = "Magic Blade"
print(IS.SetNbt(1, t))            -- true (creative mode only), or false and why
print(IS.IsValidNbt('{id:"minecraft:stick",count:3}'))

local Inv = Services.InventoryService
Inv.SlotClick(37, Enum.InventoryClickType.ShiftM1)   -- M1, M2, ShiftM1, ShiftM2, Middle, Drop, DropAll,
Inv.SlotClick(12, "M2")                              -- DoubleClick, Key1-Key9, Offhand

local TS = Services.TextureService                   -- only your screen changes
TS.SetTexture(Enum.Items.Stick, Enum.Items.Blaze_Rod)                -- sticks look like blaze rods everywhere
TS.SetTexture({ Name = "Magic" }, "magic.png")                        -- textures/magic.png in menus and the hotbar
TS.SetTexture({ Id = "minecraft:paper", Nbt = "secret" }, "https://example.com/icon.png")
print(TS.GetFolder())                                                 -- where to put your PNG files
```

The rules stay while the script runs (the script keeps running until you stop it). A PNG is drawn in menus, the
hotbar and other screens; in the hand and the world use another item's look.

## 6m. Discord status (DiscordPresenceService)

Shows what you do in your Discord profile ("Playing ..."). It needs the Discord desktop app and an application id:
make an application at discord.com/developers/applications (its name is what "Playing" shows), and under Rich
Presence > Art Assets upload the Luancher logo as `luancher`.

```lua
local D = Services.DiscordPresenceService
D.Start("123456789012345678")                 -- your application id
D.SetPresence({ Details = "Mining diamonds", State = "Survival", LargeImage = "luancher", LargeText = "Luancher",
  StartTime = true, Buttons = { { Label = "Get Luancher", Url = "https://example.com" } } })
print(D.GetStatus())                          -- "connected", your Discord name
D.Clear()
```

## 6d. Explorer

**`explorer.lua`** shows the `game` tree (Entities, Players, Blocks, Inventory, World, Camera, LocalPlayer and the
explorer's own UserInterface), the Services and the open menu, with a properties panel and a Copy button. Run it, press **J** to show it and **M** for the mouse.

## 7. Camera, including human-like aim

```lua
local cam = Services.CameraService
cam.LookAt(block)                         -- instant
cam.LookAt(block, 8)                      -- 8 degrees per tick, linear
cam.LookAt(entity, "human")               -- like a hand on a mouse: eased, slightly curved, small overshoot
cam.LookAt(pos, { Human = true, Speed = 1.5 })
cam.SetHumanize(true)                     -- every LookAt / SetRotation of this script becomes human
cam.WaitForRotation(2)                    -- wait until the move is done (max 2 s)
cam.Track(entity, 1, true)                -- keep aiming at a moving entity; cam.StopTracking()
local yaw, pitch = cam.GetRotation()
```

Also: `SetFreecam(on, speed)`, `SetFreelook(on)`, `SetZoom(z)`, `SetDistance(d, clip)`, `SetNoHurtCam(on)`, `SetViewBobbing(on)`,
`WorldToScreen(pos)`, `GetState()`, `ResetAll()`. Moving the mouse yourself cancels a scripted rotation.

Silent look: the player turns to a target (head, body, hits, item use, and W walks toward it), while the camera
stays where you look. In F5 you see the head and body turn. An entity target is followed while it moves. It lasts
until it is cleared, replaced, its seconds pass, or the script ends.

```lua
cam.SilentLookAt(entity)                  -- same as Services.PlayerService.LookAt(entity)
cam.SilentLookAt(block, 2, 10)            -- for 2 seconds, turning 10 degrees per tick (default 25, 0 = instant)
cam.SilentRotation(90, 30)                -- with angles
cam.IsSilentTurning()                     -- still turning?
cam.ClearSilentLook()                     -- PlayerService.ClearLook(); cam.IsSilentLooking()
```

### Simulated buttons

`ActionService` presses keys and mouse buttons like a real player, so Minecraft bindings react (attack, use, walk...):

```lua
local a = Services.ActionService
a.Press(Enum.UserInputType.MouseButton1)       -- one tap (attack)
a.Press(Enum.KeyCode.E, 0.2)                    -- pressed for 0.2 s, then let go
a.Hold(Enum.UserInputType.MouseButton2)         -- hold use (eat, draw a bow) until Release
a.Hold(Enum.KeyCode.W, 2)                       -- hold W for 2 seconds (does not wait)
a.Release(Enum.UserInputType.MouseButton2)      -- let go; a.ReleaseAll() lets go of everything
```

## 8. Common recipes

```lua
-- Best tool for a block (write this kind of logic yourself; the API only gives the facts)
local function bestTool(block)
  local best, bestSpeed = nil, 1
  for _, it in Services.ItemService.GetItems() do
    if not it.Empty and it.Slot <= 36 then
      local speed, drops = Services.ItemService.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  return best
end

-- Health and effects
local h = Services.PlayerService.GetHealthStats()   -- {Health, MaxHealth, Absorption, Hunger, Saturation, Armor, XPLevel, XPProgress}
for _, e in ipairs(Services.EffectService.GetEffects()) do print(e.Name, e.Level, e.Duration) end
Services.EffectService.OnEffectAdded:Connect(function(e) print("New effect", e.Name) end)

-- Walking somewhere
local path, reached = Services.ActionService.Pathfind(Vector3.new(100, 64, 20))
require("pathing").Goto(Vector3.new(100, 64, 20))   -- the pathing addon walks there

-- Saving settings between games
local cfg = Services.StorageService.Get("myfeature", { range = 4 })
cfg.range = 5
Services.StorageService.Set("myfeature", cfg)

-- Chat command
Services.ChatService.CreateCommand("heal", function(args) print("args:", args[1]) end, "Example command")
```

## 9. HTTP

`Services.HttpService` downloads (GET) and sends (POST, PUT, PATCH, DELETE), up to 8 MB, with no cookies.

```lua
local http = Services.HttpService
local ok, body = pcall(http.HttpGet, "https://example.com/data.json")
if ok then
  local data = http.JSONDecode(body)
end
http.HttpGetAsync(url, function(ok, bodyOrError) end)      -- without blocking

-- Send data
http.PostAsync("https://example.com/api", { score = 10 })  -- a table is sent as JSON; returns the answer
local r = http.RequestAsync({ Url = "https://example.com/api", Method = "PUT", Body = "text",
  Headers = { ["Authorization"] = "Bearer ..." } })         -- {Success, StatusCode, StatusMessage, Body, Headers}
local answer = http.PostJson("https://example.com/api", { a = 1 })   -- the answer decoded from JSON

-- Discord webhook
http.SendWebhook(webhookUrl, "Hello from Luancher")
http.SendWebhook(webhookUrl, { username = "Bot", embeds = { { title = "Diamonds!", description = "Found 3", color = 0x3DDC84 } } })
```

## 10. Running code from the launcher or VS Code

While the game runs, the mod listens on `127.0.0.1` only, with a random port and a secret token written to
`<instance>/luancher-bridge.json`. The launcher's Scripts tab (**Run**, **Reset**) and Console tab (**Lua prompt**),
and the Luancher VS Code extension use it to run code, reset and stream the Lua log.

## 11. Sandbox limits

No `io`, no `os.execute`, no bytecode loading, no direct Java access from Lua (only through `JavaService`, see 6e). A single resume may run at most 100 ms, memory is limited to 64 MB.
`require` only reads `.lua` files from the scripts folder. HTTP is GET only. Note that fly, speed, reach, packets, aura and
x-ray break the rules of most servers; use them in singleplayer or where the server owner allows it.
