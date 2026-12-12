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
4. [Libraries and modules (`require`)](#4-libraries-and-modules-require)
   * [Addons: ScratchCode (blocks) and PyCode (Python)](#4b-addons-scratchcode-blocks-and-pycode-python)
5. [User interface](#5-user-interface)
6. [ESP and billboards](#6-esp-and-billboards)
   * [Inventory](#6a-inventory), [Game state and menus](#6b-game-state-and-menus-gameservice), [Packets and the packet spy](#6c-packets-and-the-packet-spy), [Java code](#6e-java-code-javaservice), [HUD: titles, action bar, boss bars, scoreboard](#6f-hud-titles-action-bar-boss-bars-scoreboard), [Crafting](#6g-crafting-craftingservice), [Events](#6h-events-see-and-cancel-what-happens-eventservice), [Luancher and MLua](#6i-luancher-mlua-and-the-console-servicesluancher), [The game window](#6j-the-game-window-gameservicetitle-and-gameservicewindow), [Hitboxes, targets and clicks](#6k-hitboxes-targets-and-clicks), [Items: NBT, slot clicks and textures](#6l-items-nbt-slot-clicks-and-textures), [Discord status](#6m-discord-status-discordpresenceservice), [Item editor](#6n-item-editor-itemservice), [Other mods](#6o-other-mods-modservice), [Files and configs](#6p-files-and-configs-fileservice), [The Luancher logo](#6q-the-luancher-logo), [Theme colour](#6r-theme-colour), [Game version seen by servers](#6s-game-version-seen-by-servers-versionservice), [What entities, items and blocks tell you](#6t-what-entities-items-and-blocks-tell-you), [Your account](#6u-your-account-accountservice), [Explorer and the tools windows](#6d-explorer-and-the-tools-windows), [Faces: what you can see of a block or entity](#6v-faces-what-you-can-see-of-a-block-or-entity), [Dialog windows](#6w-dialog-windows-dialogservice), [More services](#6x-more-services-ghosts-swarm-villagers-enchanting-clipboard-server)
7. [Camera, including human-like aim](#7-camera-including-human-like-aim)
   * [Keys and mouse buttons](#keys-and-mouse-buttons-userinputservice)
8. [Cookbook: complete scripts](#8-cookbook-complete-scripts)
9. [HTTP](#9-http)
10. [Running code from the launcher or VS Code](#10-running-code-from-the-launcher-or-vs-code)
11. [Sandbox limits](#11-sandbox-limits)

Part 2 (generated from the source code) lists every service function, every object field and method
(Block, Entity, Face, Item, Dialog...) and every enum.

### New in mLua 1.0.10 to 1.0.18

| Version | What came |
|---|---|
| 1.0.18 | `block.Faces` / `entity.Faces`: the 6 sides with `IsVisible`, `IsOnScreen`, `InReach`, `AimPoint`; `VisibleFaces`, `BestFace`, `IsVisible` ([6v](#6v-faces-what-you-can-see-of-a-block-or-entity)) |
| 1.0.17 | `IsMouseButtonDown` in UserInputService, ActionService and PlayerService; `ActionService.IsKeyDown`, `IsAttacking`, `IsUsing` ([7](#keys-and-mouse-buttons-userinputservice)) |
| 1.0.16 | `DialogService`: the dialog windows of 1.21.6+, and your own dialogs ([6w](#6w-dialog-windows-dialogservice)) |
| 1.0.15 | `pcall` no longer leaks memory; a script stopped for memory says so in the log |
| 1.0.13 | `UserInputService.SetMissDelay(false)`: no half-second block after a left click on air |
| 1.0.11, 1.0.12, 1.0.14 | `UserInputService.SetMenuInput(true)`: key bindings, walking and mining keep working with a window open |

## 1. Scripts, files and the editor

* Every script file in the instance's `scripts` folder is a separate script with its own Lua state. Sub-folders are allowed
  (`scripts/pvp/aura.lua`, the script's name is then `pvp/aura.lua`).
* Script files: **`.lua` / `.mlua`** (Lua), **`.py` / `.mpy`** (Python, with the PyCode addon) and **`.block` / `.mblock`**
  (blocks, with the ScratchCode addon; the older `name.blocks.lua` still works). The `m` names (mLua, mPy, mBlock) mark
  a file as a Luancher script, so editors such as VS Code know it at once; both spellings run the same.
  `require("name")` finds `name.lua` and `name.mlua`. Every file has an icon: a planet for Lua, the blue and yellow
  snake halves for Python and an orange puzzle piece for blocks.
* Three **system folders** are always there and cannot be renamed, moved or deleted (they have a lock in the file tree):
  * `autorun/`: every script in it runs by itself once when Minecraft starts (in the main menu, before any world).
  * `libraries/`: modules for `require` (section 4). Libraries installed from the launcher go here.
  * `workspace/`: data files of your scripts (configs, saves, lists). `FileService` reads and writes only here (section 6p).
* File tree: **right click** a file or folder for New script here, New folder here, Open, Run, Rename / move, Duplicate,
  Copy path, Show in Explorer and Delete. A new name may contain a path (`pvp/aura` makes the folder `pvp` and
  `pvp/aura.lua`), `.lua` is added when missing, and a name that is taken becomes `aura (1).lua`, `aura (2).lua` and so on.
  Files and folders can be dragged onto folders.
* **New script** (`+ File`, **Ctrl+N** or a double click on an empty spot of the file tree) works like in VS Code: a
  new row appears right in the file tree (in the selected folder) with an empty name box, and nothing else on the
  screen changes. Type the name: the row's icon follows the extension as you type (`.lua` / `.mlua`, `.py` / `.mpy`,
  `.block` / `.mblock`; no extension = `.lua`). Enter makes the file and opens it, Esc or a click elsewhere with an
  empty name cancels. A taken name shows a yellow note with the name it gets instead (`aura (1).lua`), a name that is
  not allowed a red one. Arrows, Home / End, Ctrl+A / C / V / X and Ctrl+Backspace work in the box. A new file in
  `libraries` starts as a module (`local M = {} ... return M`), a block file starts with empty blocks.
  **Ctrl+Shift+N** (`+ Folder`) makes a new folder the same way; **Rename** turns the row itself into the name box,
  with the name selected without its extension.
* **Right Shift** in game and in every menu (or the "◆ Luancher Lua" button in the main menu) opens the script panel: a file tree,
  editor tabs with a minimap and a scrollbar, **Run**, **Reset** and Save.
  **F9** opens the console in game and in every menu (logs, errors and a Lua prompt; drag over the log to select text, Ctrl+C copies, Ctrl+A selects all).
  **End** is Reset: it ends all running code and undoes its game changes.
* Run starts a new run every time (the file list shows how many are running). Code runs in the main menu too,
  so a script can show UI there (`gui.ShowOn`) and react with `GameService.OnMenuChange`.
* Editor keys: Ctrl+S save, F5 or Ctrl+Enter save and run, Ctrl+Space completions, Ctrl+/ comment, Ctrl+D duplicate line.
* The launcher's **Scripts** tab has the same files with a code editor (with a minimap) and Run / Reset. Its **+**
  button also adds the new file as a row in the list, with the live icon and a note when the name is taken or the
  language needs an addon.
* With the **PyCode** addon, `.py` / `.mpy` files are scripts too (written in Python, section 4b). With **ScratchCode**,
  `.mblock` / `.block` files open in a block editor in the launcher, in the game and in VS Code.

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
| `require(name)` | Loads a module or an import, see section 4 |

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
| Block | from `Services.Blocks`: `.X .Y .Z .Position .Id .Name .Air .Hardness .Tool .ToolTier .RequiresTool .Transparency .Faces .VisibleFaces .BestFace .IsVisible` and methods (Part 2) |
| Entity | from `Services.EntityService`: `.Id .Name .Type .TypeName .Position .EyePosition .Health .MaxHealth .Distance .IsPlayer .Hitbox .Faces .VisibleFaces .BestFace .IsVisible` |
| Face | `block.Faces[i]`, `entity.Faces[i]`: `.Name .Direction .Normal .Center .Size .Area .IsVisible .VisibleAmount .IsFacingYou .IsExposed .IsOnScreen .Distance .InReach .AimPoint`, `:LookAt()` |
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
"." and ":" calls both work. The explorer (`require("tools").explorer.load()`) shows this tree.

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

## 4. Libraries and modules (`require`)

`require("name")` loads `scripts/name.lua`, `scripts/libraries/name.lua`, `scripts/lib/name.lua` or `scripts/imports/name.lua`
(in that order; the old `scripts/addons/` folder still works), runs it once per script and returns what the file returns. Circular requires raise
an error. Use it to share code between your scripts.

```lua
-- scripts/lib/util.lua: a module returns a table of functions
local M = {}

function M.round(x, step)
  step = step or 1
  return math.floor(x / step + 0.5) * step
end

-- "12.3, 64, -5.8" style text for a Vector3
function M.fmtPos(v)
  return string.format("%.1f, %.0f, %.1f", v.X, v.Y, v.Z)
end

-- the nearest entity that passes a test, or nil
function M.nearest(range, test)
  local best
  for _, e in ipairs(Services.EntityService.GetEntities(range)) do
    if test(e) and (best == nil or e.Distance < best.Distance) then best = e end
  end
  return best
end

return M
```

```lua
-- any script
local util = require("util")
print(util.round(2.6), util.round(17, 5))                       -- 3   15
print("I am at " .. util.fmtPos(Services.PlayerService.GetPosition()))
local zombie = util.nearest(16, function(e) return e.Name == "Zombie" end)
if zombie then print("zombie", math.floor(zombie.Distance), "blocks away") end
```

A module can keep state, because it runs once per script:

```lua
-- scripts/lib/counter.lua
local counts = {}
return {
  add = function(key) counts[key] = (counts[key] or 0) + 1 return counts[key] end,
  get = function(key) return counts[key] or 0 end,
}
```

**Libraries** are ready-made modules you install from the launcher's **Addons** tab (section "Libraries"); they are copied into
`scripts/libraries`. A library turns a long piece of code into one line:

* `hudstats`: FPS, CPS, ping, coordinates, direction, biome, speed, time and more on the HUD (`Hud.Show()`).
* `timers`: `Every`, `After`, `Repeat`, `Cooldown`, `Debounce`, `Stopwatch`.
* `waypoints`: waypoints with a beam, a death waypoint, a HUD compass and `/wp` commands.
* `inventory`: auto refill of the hotbar, durability warning, sorting of chests and the inventory.
* `quickkeys`: toggle sneak, toggle / auto sprint, zoom, fullbright, any key as an on/off switch.
* `speedrun`: a speedrun timer with splits (also automatic ones) and the best time.
* `profiler`: find the slow parts of a script (`Measure`, `Wrap`, `Report`, `ShowOnHud`).
* `humancam`: human-looking camera moves (`HumanCam.LookAt`, `Glance`, `Follow`, `LookAround`, profiles `calm`, `normal`, `fast`).
* `pathing`: Baritone-like movement (`Pathing.Goto(pos)`, `GotoBlock(id)`, `Follow(name)`, `Mine(id, count)`, `Stop()`,
  `RegisterCommands()` for `/goto`, `/follow`, `/mine`, `/stop`).
* `esplib`: entity and block ESP with boxes, tracers, names and health (section 6).
* `build`: builds structures from the blocks in your inventory, lowest layer first (`Build.Run(origin, list)`); shapes
  `Box`, `Walls`, `Floor`, `Line`, `Cylinder`, `Sphere`, plus `Rotate`, `Shift`, `Merge`; `Copy` a region of the world,
  `Save` / `Load` it, `Materials` / `Missing` items, `Preview`, and `/build` commands (`RegisterCommands()`).
* `macro`: records keys, mouse buttons, where you look and the hotbar slot, and plays it back with simulated buttons
  (`Record`, `StopRecording`, `Play(m, {Loop, Times, Speed, RelativeLook})`, `Save` / `Load`, `Bind(recordKey, playKey)`).
* `stats`: session and all-time stats: play time, distance, blocks mined and placed, hits, kills, deaths, damage taken,
  jumps, items gained (`Stats.Get()`, `GetTotal()`, `ShowSidebar()`, `OnChange`, your own counters with `Add`).

```lua
-- humancam: look around like a person, then glance at the nearest player
local HumanCam = require("humancam")
HumanCam.SetProfile("calm")
HumanCam.LookAround(3)                               -- 3 seconds of idle looking
local p = Services.Players.GetNearestPlayer(20)
if p then HumanCam.Glance(p) end

-- pathing: walk to a point, then mine 5 iron ore, with chat commands for the rest
local Pathing = require("pathing")
Pathing.RegisterCommands()                           -- /goto x y z, /follow name, /mine id count, /stop
Pathing.Goto(Vector3.new(120, 64, -40))
Pathing.Mine(Enum.Blocks.Iron_Ore, 5)
```

```lua
-- build: a hollow 5 x 4 x 5 hut two blocks in front of you, from cobblestone in your inventory
local Build = require("build")
local hut = Build.Box(Vector3.new(0, 0, 0), Vector3.new(4, 3, 4), "cobblestone", { Hollow = true })
print(Build.Missing(hut))                            -- nil when you have enough, else {["minecraft:cobblestone"] = 12}
local ok, progress = Build.Run(Services.PlayerService.GetBlockPosition() + Vector3.new(2, 0, 0), hut)
print(ok, progress.Placed .. "/" .. progress.Total)

-- macro: F6 records / stops, F7 plays it in a loop / stops
require("macro").Bind(Enum.KeyCode.F6, Enum.KeyCode.F7, "farm", { Loop = true })

-- stats: your session in the sidebar
require("stats").ShowSidebar()
```

Script actions do not fire the same script's events, so blocks placed by `build` in your own script are not counted
by `stats` running in that script; run `stats` in its own script to count everything.

```lua
-- a full HUD, a death compass and handy keys in 6 lines
local Hud, WP, Keys, Inv = require("hudstats"), require("waypoints"), require("quickkeys"), require("inventory")
Hud.Show({ "fps", "cps", "ping", "coords", "direction", "biome" })
WP.TrackDeaths() WP.Compass("death") WP.RegisterCommands()   -- /wp add home, /wp list, /wp show
Keys.ToggleSneak(Enum.KeyCode.V) Keys.Zoom(Enum.KeyCode.C)
Inv.AutoRefill() Inv.DurabilityWarning({ Percent = 10 })

-- timers: every 5 seconds, once after 2 seconds, and a cooldown
local T = require("timers")
T.Every(5, function() print("still here") end)
T.After(2, function() print("2 seconds later") end)
local heal = T.Cooldown(10, function() print("heal") end)   -- runs at most once every 10 seconds
heal() heal()                                        -- the second call does nothing (returns false)
```

## 4b. Addons: ScratchCode (blocks) and PyCode (Python)

Step-by-step guides: [blocks.md](blocks.md) (ScratchCode) and [python.md](python.md) (PyCode).

Addons change how you write scripts. Turn them on per instance in the launcher's **Addons** tab; the choice is saved in
`<instance>/config/luancher-addons.json` (`{"scratchcode": true, "pycode": true}`) and the game reads it too, so no restart
is needed.

### Switching language: mBlock, mLua, mPy

The top right of the script editor (in the launcher and in the game's script panel) has three buttons: **mBlock** (ScratchCode blocks), **mLua** (Lua) and
**mPy** (Python). Pick another one and the open script is translated to that language at once: the file gets the new
ending (`aura.lua` → `aura.py` → `aura.blocks.lua`), the editor changes to fit (Python colours, 4-space indents and `#`
comments, or the block canvas), and the old file goes to the Recycle Bin (in game: to `scripts/.old`). If the addon for
the new language is off, the launcher asks to turn it on first.

The translation writes code the way a person would, not word for word:

| Lua | becomes Python | becomes blocks |
|---|---|---|
| `local t = {}` / `table.insert(t, v)` / `t[1]` / `#t` | `t = []` / `t.append(v)` / `t[0]` / `len(t)` | variables, "in list ... insert at last", "length of" |
| `"Hi " .. name .. "!"` | `f"Hi {name}!"` | "create text with" |
| `for i = 1, 10 do` / `for _, e in ipairs(list) do` | `for i in range(1, 11):` / `for e in list:` | "count with", "for each item" |
| `x ~= nil`, `t[k] or 0` | `x is not None`, `t.get(k) or 0` | "exists", Lua block |
| `Heartbeat:Connect(function() ... end)` | `def on_heartbeat(): ...` and `Heartbeat.Connect(on_heartbeat)` | "every tick" |
| `CreateBind({ bind = Enum.KeyCode.R, bindstart = fn })` | `CreateBind(bind=Enum.KeyCode.R, bindstart=fn)` | "when R is pressed" |
| `local function f(a) ... end` | `def f(a): ...` (with `global` / `nonlocal` where needed) | a function block |

Anything that has no block stays as a grey **Lua** block (one line of code, or one value), so a script never loses a part
when it becomes blocks; you can still edit those lines by hand. Python classes become Lua tables with `Cls.new(...)`,
`try` / `except` becomes `pcall`, and list comprehensions become small functions. Read a translated script over before
you rely on it: the result runs the same in the cases above, but a translator cannot know every intention (for example
whether `t[i]` means a list index or a table key).

### ScratchCode: scripts from blocks

With ScratchCode on, the **Scripts** tab gets a puzzle button: **New block script**. You snap blocks together like in
Scratch, and the launcher turns them into a normal Lua script named `name.blocks.lua`. The game runs it like any other
script (Run, Reset, the in-game panel), and opening it in the launcher shows the blocks again. The **Lua** button next to
Save shows the code the blocks make, so block scripts are also a way to learn Lua.

* **Events** start the code: *when the script starts*, *every tick*, *every N seconds*, *when [key] is pressed / held /
  toggled*, *when I type the chat command /name* (with *command words*), *when a chat message arrives* (with *chat
  message*), *when a player joins / leaves* (with *that player*), *when I take damage / die / respawn / jump / attack*.
* **Actions**: print, show me (a chat line only you see), say in chat, wait, forever (waits a tick each time round), title.
* **Player**: jump, fly / sneak / sprint / no fall damage / auto sprint / criticals on or off, walk speed, click, use the held
  item, attack, hold hotbar slot, run a command.
* **Camera & ESP**: look at (silently or with the camera), stop looking, highlight in a colour, remove highlights, zoom.
* **Game values**: my health / hunger / armor / XP / position, *I am on the ground / in water / flying / able to land a
  critical hit*, *key is held down*, *I hold a sword / axe / food / nothing*, the held item's name, the nearest player /
  mob / monster / animal within N blocks, the entity I look at, all players, *name / health / distance / X / Y / Z of*
  an entity, *exists*, seconds since the script started.
* Plus the usual **Logic**, **Loops**, **Math**, **Text**, **Lists**, **Variables** and **Functions** blocks.

What a small block script becomes (the blocks are kept in a comment at the end of the file; do not edit that part by hand):

```lua
-- when the script starts
Services.RunService.Spawn(function()
  Services.ChatService.Show(tostring('My block script is running!'))
end)

Services.BindService.CreateBind({
  bind = Enum.KeyCode.R,
  bindtype = Enum.BindType.Press,
  bindstart = function()
    if (Services.Players.GetNearestPlayer(6) ~= nil) then
      Services.ChatService.Show(tostring('Nearest player: ' .. (function(e) if e == nil then return nil end return e.Name end)(Services.Players.GetNearestPlayer(6))))
    end
  end,
})

--[==[SCRATCHCODE
{"blocks": ...}
]==]
```

Tips: put *forever* only inside *when the script starts* (or *every N seconds* instead), check *exists* before you use
the nearest player, and use Variables for on / off switches between two events (for example a key that toggles a
variable and *every tick* that reads it). The "continue with next iteration" loop block does not exist in Lua 5.1; use an
*if* instead.

### PyCode: scripts in Python

With PyCode on, files ending in **`.py`** show up in the game and in the launcher next to the `.lua` ones (New script →
`name.py`). When a `.py` script starts, Luancher translates it to Lua and runs that, so **every service, event and Enum is
the same** as in Lua, and an error names the line of your `.py` file (`aura.py:12: ...`).

```python
# hello.py
ps = Services.PlayerService

print(f"Hello {ps.GetName()}, you have {ps.GetHealth():.0f} HP")

def on_tick():
    if ps.InGame() and ps.GetHealth() < 6:
        Services.ActionBarService.Show("Low health!")

Services.RunService.Heartbeat.Connect(on_tick)
```

How Python maps to the Lua API:

| Lua | Python |
|---|---|
| `Services.PlayerService.SetSpeed(2)` | `Services.PlayerService.SetSpeed(2)` (the same) |
| `signal:Connect(fn)` | `signal.Connect(fn)` (a dot: methods get `self` by themselves) |
| `entity:Attack()`, `block:Break()` | `entity.Attack()`, `block.Break()` |
| `CreateBind({ bind = Enum.KeyCode.R, bindstart = fn })` | `CreateBind(bind=Enum.KeyCode.R, bindstart=fn)` (keyword arguments become the option table) or `CreateBind({"bind": Enum.KeyCode.R, "bindstart": fn})` |
| `nil`, `true`, `false`, `~=`, `..` | `None`, `True`, `False`, `!=`, `+` or f-strings |
| `wait(0.5)`, `spawn(fn)` | `wait(0.5)`, `spawn(fn)` (the same globals) |
| `local t = {1, 2, 3}; t[1]` | `t = [1, 2, 3]; t[0]` (lists, tuples and strings count from **0**, `t[-1]` is the last) |
| `for i = 1, 10 do ... end` | `for i in range(1, 11):` |
| `for _, e in ipairs(list) do` | `for e in list:` (also lists from services) |
| `for k, v in pairs(t) do` | `for k, v in d.items():` |
| `pcall(fn)` | `try: ... except Exception as e: ...` |

A decorator connects a function to a signal in one line:

```python
@Services.RunService.Heartbeat.Connect
def every_tick():
    pass

@Services.EventService.OnDamage.Connect
def hurt(amount, event):
    print(f"-{amount:.1f} HP, now {event.Health:.1f}")
```

What works: `def` (default values, `*args`, keyword arguments for functions of the same file), `lambda`, `class` (one base
class, `__init__`, `super()`, `__str__`, `__eq__`, `__add__` and other operators), `if` / `elif` / `else`, `while`,
`for` (over `range`, lists, dicts, strings, `enumerate`, `zip`, `.items()`), `break`, `continue`, `return`, `global`,
`nonlocal`, `try` / `except` / `else` / `finally`, `raise`, `assert`, `del`, `pass`, `import` (Lua modules through
`require`; `math`, `random` and `time` are built in), lists, dicts, tuples, slices (`s[1:3]`, `s[::-1]`), list and dict
comprehensions, f-strings with format specs (`f"{x:.2f}"`, `f"{n:>5}"`, `f"{n:,}"`), `"%d" % n`, `"{}".format(x)`,
`x if c else y`, chained comparisons (`0 < x < 10`), `in`, `not in`, `is`, `**`, `//`, and the builtins `len`, `str`,
`int`, `float`, `bool`, `list`, `dict`, `tuple`, `set`, `range`, `abs`, `min`, `max`, `sum`, `sorted`, `reversed`,
`enumerate`, `zip`, `map`, `filter`, `any`, `all`, `round`, `isinstance`, `type`, `repr`, `chr`, `ord`, `hasattr`,
`getattr`, `setattr`, `callable`, `divmod`, `hex`, `iter`, `next`, `print` (with `sep=`) and the usual exception classes.
String, list and dict methods work (`upper`, `split`, `join`, `strip`, `replace`, `startswith`, `format`, `append`,
`pop`, `sort(key=..., reverse=True)`, `get`, `keys`, `values`, `items`, `setdefault`, ...).

Not supported: `with`, generators (`yield`), `async`, set literals (`{1, 2}`; `set(x)` gives a list without repeats),
bitwise operators, `**kwargs`, the walrus operator, and Python's standard library beyond `math`, `random` and `time`.
`break` / `continue` cannot jump out of a `try` block (put the `try` inside the loop). One `except` per `try` catches every
error. Numbers follow Lua: `7 / 2` is `3.5`, `str(5.0)` is `"5"`.

A bigger Python script with a class and a settings dict:

```python
# crit_aura.py: hold R to hit the nearest monster, only when the hit would be a critical
SETTINGS = {"range": 4.5, "players": False}
ps = Services.PlayerService

class Aura:
    def __init__(self, range_, players=False):
        self.range = range_
        self.players = players
        self.hits = 0

    def target(self):
        best = None
        for e in Services.EntityService.GetEntities(self.range):
            wanted = e.TypeName == "Monster" or (self.players and e.IsPlayer)
            if wanted and (best is None or e.Distance < best.Distance):
                best = e
        return best

    def tick(self, bind=None, dt=None):
        t = self.target()
        if t and ps.CritPossible():
            t.Attack()
            self.hits += 1

aura = Aura(SETTINGS["range"], players=SETTINGS["players"])
Services.BindService.CreateBind(bind=Enum.KeyCode.R, bindtype=Enum.BindType.Hold,
                                whileactive=aura.tick, name="Crit aura",
                                bindend=lambda b, s: print(f"{aura.hits} hits so far"))
print(f"Crit aura ready: hold R (range {aura.range})")
```

Lists from services work like Python lists, and Python lists can be passed to services:

```python
players = Services.Players.GetPlayers()
names = sorted([p.Name for p in players if p.Name != Services.PlayerService.GetName()])
print(f"{len(names)} players near you: {', '.join(names) or 'nobody'}")
closest = min(players, key=lambda p: p.Distance) if players else None
Services.SidebarService.Set("Players", [f"{p.Name}: {p.Distance:.0f}m" for p in players][:15])
```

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
  `ItemIcon` (`Item`), `ImageLabel` and `ImageButton` (pictures, below), `ListLayout` (`Padding`, `FillDirection`).
  `Services.InstanceService.GetClasses()` lists them.
* **Pictures:** `ImageLabel` shows a picture, `ImageButton` is a picture you can click (`MouseButton1Click`, it lights
  up under the mouse). `Image` = a PNG in the instance's `textures` folder (`"icon.png"` or `"icon"`), a full path, an
  `https://` URL (downloaded once) or `"luancher:logo"` (the Luancher logo in your theme colour). `ImageColor` tints it
  (white = as it is), `ImageTransparency` fades it (0 to 1), `ScaleType` = `"Stretch"` (fill the element), `"Fit"`
  (all of it, kept in shape) or `"Crop"` (fill, cut to shape).

```lua
local Create = Services.InstanceService.Create
local gui = Create("LocalGui")
local logo = Create("ImageButton", gui)
logo.Size = UDim2.fromOffset(48, 48)
logo.Position = UDim2.new(1, -60, 0, 12)
logo.Image = "luancher:logo"            -- or "https://example.com/picture.png", or "my_icon.png" in textures/
logo.ScaleType = "Fit"
logo.MouseButton1Click:Connect(function() print("logo clicked") end)
```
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

The `esplib` library (Addons tab, Libraries) builds a full ESP from these:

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

**Durability.** Every item tells how worn it is; no extra service is needed:

```lua
local it = Services.ItemService.GetHeldItem()
if it and it:IsDamageable() then
  local left, max, percent = it:GetDurability()     -- 61, 1561, 3.9
  if it:IsLowDurability(10) then print(it.Name .. " is almost broken: " .. left .. " uses left") end
end
print(Services.ItemService.GetDurability(1))      -- the same for a slot (nil when it does not wear out)
for _, worn in ipairs(Services.InventoryService.GetDamagedItems(50)) do   -- below 50 %, the most worn first
  print(worn.Slot, worn.Name, worn.DurabilityPercent)
end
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
The packet spy is in the **tools** library (Addons tab, Libraries): `require("tools").packetspy.load()` opens it,
**K** hides / shows the window and **M** frees the mouse. It records, filters, shows fields, edits and resends, blocks
and copies code.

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

The packet spy window (`require("tools").packetspy.load()`, in the theme colour; K hides it, M frees the mouse):

* **Left**: every packet type seen, the newest at the top, with its count and rate. Close your inventory and
  `→ container_close x1` jumps to the top.
* **Middle**: click a type to see every packet of that type, newest first, with its time and main fields.
* **Right**: click a packet to see its fields as boxes. Change values and press **Send edited** to send a changed
  copy; **Undo edits** puts the values back. **Resend** sends it again as it was (an incoming packet is handled by the
  game again). **Block type** / **Hide type** work on every packet of that type. **Copy code** copies Lua code that
  sends the packet, **Copy fields** all its fields, **Copy class** the Java class name.
* **● Record** starts capturing, **Pause** freezes the lists, **Clear** empties them. **All / Out / In** pick the
  direction; the filter box filters by name or class while you type. **Ticks** also shows packets sent every tick
  (keep_alive, client_tick_end, ping). **Blocked** lists blocked and hidden types; click one to undo.
* The header shows how many packets you send and receive per second.
* Closing the window unblocks what it blocked.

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

## 6n. Item editor (ItemService)

`scripts/itemeditor.lua` is a ready item editor like the ones in server plugins: press **K**, change the name and lore
(`&` colours and `&#RRGGBB`), count, durability, unbreakable, glint and enchantments (any level), or paste /give data.
The same functions are in `ItemService`:

```lua
local IS = Services.ItemService
local d = IS.GetItemData()             -- the held item (or IS.GetItemData(slot))
print(d.Id, d.Count, d.Name, d.Damage, d.MaxDamage, d.Unbreakable)
for _, e in ipairs(d.Enchantments) do print(e.Id, e.Level) end
print(d.Give)                          -- minecraft:diamond_sword[...] 1, ready for /give

print(IS.CanEditItems())               -- true in creative or in singleplayer
IS.EditItem({                          -- the held item (or IS.EditItem(slot, {...}))
  Name = "&6&lFire Sword", Lore = { "&7Burns", "&#FF8800orange" },
  Enchantments = { sharpness = 7, fire_aspect = 2 }, Unbreakable = true, Glint = true,
})
IS.GiveItem('minecraft:stick[minecraft:custom_name="Wand"]', 5)   -- /give data into slot 5
print(#IS.GetEnchantmentList())        -- every enchantment id of the game
```

Editing works in creative mode and in singleplayer (the server is yours). On other servers the item cannot change.

## 6o. Other mods (ModService)

`ModService` calls the Java code of the other mods you have installed (and of Minecraft). Java objects come back as
proxies: call their methods by name, read and write fields with `Get` and `Set`.

```lua
local M = Services.ModService
for _, m in ipairs(M.GetMods()) do print(m.Id, m.Version, m.Name) end
print(M.IsLoaded("sodium"), M.GetMod("fabricloader").Version)

local mc = M.Call("net.minecraft.client.Minecraft", "getInstance")   -- a static method
print(mc:getFps())                                                    -- any Java method by its name
print(M.Call("java.lang.Math", "max", 3, 9))                          -- 9
print(M.Get("java.lang.Integer", "MAX_VALUE"))                        -- a static field

local list = M.New("java.util.ArrayList")
list:add("a") list:add("b")
print(list:size(), list:ToTable()[2])                                 -- 2   b
print(list:GetClassName(), #list:GetMembers())                        -- java.util.ArrayList, its methods and fields
for _, e in ipairs(M.GetEntrypoints("modmenu")) do print(e) end      -- a mod's entry points (objects)
```

Numbers, strings, booleans, tables (lists and maps), enum names and other proxies are converted to the Java types the
method expects. A mod's API is in its documentation or source code.

## 6p. Files and configs (FileService)

`FileService` reads and writes files in `scripts/workspace` (and only there). Paths are relative to it.

```lua
local F = Services.FileService
F.WriteFile("notes/todo.txt", "find diamonds\n")
F.AppendFile("notes/todo.txt", "build a house\n")
print(F.ReadFile("notes/todo.txt"), F.Exists("notes"), F.IsFolder("notes"))
for _, f in ipairs(F.ListFiles("notes")) do print(f.Name, f.Size, f.IsFolder) end
F.WriteJSON("data.json", { kills = 3, friends = { "Steve" } })
print(F.ReadJSON("data.json").kills)

-- a config that remembers changes: the defaults fill in what the file is missing
local cfg = F.LoadConfig("aura", { Range = 4, Enabled = true })
cfg.Range = 5
F.SaveConfig("aura", cfg)              -- workspace/aura.json
F.Move("data.json", "old/data.json") F.Delete("old")
print(F.GetFolder())                   -- the full path of the workspace folder
```

## 6q. The Luancher logo

The Luancher logo (the planet and moon from the launcher, in your theme colour), the name and the MLua version are
shown in the top left corner of the game (not on the F3 screen). The same picture works in your own GUI:
`ImageLabel.Image = "luancher:logo"` (section 5).
Turn it off in the settings (Right Shift, Settings) or from code:

```lua
Services.RenderService.SetLogo(false)
print(Services.RenderService.IsLogoShown())
```

## 6r. Theme colour

The in-game UI (script panel, windows, the logo, notifications, highlights) uses the theme colour. Changing the colour
in the launcher (Settings, Appearance) changes it in every running game at once. From code:

```lua
Services.RenderService.SetThemeColor(Color3.fromRGB(255, 200, 60))   -- or "#ffc83c"; saved for the next start
print(Services.RenderService.GetThemeColor())                          -- Color3
```

`NotificationService.Notify` and `Block:Highlight` use the theme colour when no colour is given.

## 6s. Game version seen by servers (VersionService)

`VersionService` changes the version the game reports: the protocol number in the handshake sent to a server, the
version on the title screen and F3, and the client brand.

```lua
local V = Services.VersionService
V.SetVersion("1.20.1")                -- servers see protocol 763; the title screen shows 1.20.1
V.SetVersion("1.8.9", nil, true)      -- pingOnly: only the server list ping shows 1.8.9, joining uses the real version
V.SetVersion("custom", 999)           -- a version that is not in the list needs its protocol number
V.SetBrand("vanilla")                 -- the client brand (F3 and what servers are told)
local v = V.GetVersion()              -- {Name, Protocol, RealName, RealProtocol, Spoofed, PingOnly, Brand}
print(v.Name, v.Protocol, V.GetRealVersion(), V.GetProtocol("1.21.1"))
for name, protocol in pairs(V.GetVersionList()) do print(name, protocol) end
V.ResetVersion()                      -- back to the real version (the brand stays)
V.Reset()                             -- back to the real version and brand (Clear does this too)
```

Only the reported version changes: the game still speaks the 26.3 protocol. Use it to get past a server list or a
plugin that checks the version number. Joining a server that really runs another version needs that server to speak
26.3 (for example with ViaVersion); otherwise the connection fails after the handshake. `pingOnly` is the safe way to
see how a server answers other versions.

## 6t. What entities, items and blocks tell you

Every entity, item and block object carries a lot of data. These fields and methods came in mLua 1.0.7.

**Entities** (`Services.EntityService.GetEntities()`, `GetNearest`, events):

```lua
local z = Services.EntityService.GetEntities(32, "zombie")[1]
print(z.Hostile, z.HealthPercent, z.Speed, z.HorizontalDistance, z.CanSee, z.Riding, z.Sleeping, z.FallFlying, z.Climbing)
print(z.Attributes.MaxHealth, z.Attributes.MovementSpeed, z.Attributes.AttackDamage, z.Attributes.Armor,
      z.Attributes.ArmorToughness, z.Attributes.KnockbackResistance, z.Attributes.Scale, z.Attributes.EntityReach)
print(z.Aggressive, z.Leashed, z.Persistent)              -- mobs
print(z.Tamed, z.Sitting, z.OwnedByMe)                    -- wolves, cats, parrots
print(z.Ping, z.TabName, z.SkinModel, z.IsFriend, z.HeldSlot, z.IsLocalPlayer)  -- players
print(z.OwnerId, z.OwnerName, z.MyProjectile)             -- arrows, tridents, pearls
local aim = z:PredictPosition(0.25)                       -- where it will be in 0.25 s
if z:IsLookingAt() then print("it looks at you") end      -- or z:IsLookingAt(otherEntity, 20)
```

**Items** (`ItemService`, `InventoryService`):

```lua
local it = Services.ItemService.GetHeldItem()
print(it.DurabilityPercent, it.Unbreakable, it.Glint, it.Enchantable, it.RepairCost, it.Cooldown, it.CustomData)
print(it.IsBlock, it.BlockId)                             -- blocks you can place
print(it.EquipSlot, it.ArmorValue, it.ArmorToughness)     -- armour: "Head", "Chest", "Legs", "Feet"
for _, fx in ipairs(it.Effects or {}) do print(fx.Id, fx.Level, fx.Duration) end   -- potions, tipped arrows
for _, s in ipairs(it.Contents or {}) do print(s.Id, s.Count) end                  -- shulker boxes, bundles
print(it:IsArmor(), it:IsFood(), it:IsTool(), it:IsWeapon(), it:CountAll())
it:Equip()  it:MoveTo(10)  it:Drop(true)
```

**Inventory**:

```lua
local inv = Services.InventoryService
print(inv.GetFreeSlotCount(), inv.IsFull())
for _, slot in ipairs(inv.GetFreeSlots()) do print("empty", slot) end
local armor = inv.GetArmor()                              -- {Head, Chest, Legs, Feet}, nil where nothing is worn
print(armor.Chest and armor.Chest.DurabilityPercent)
print(#inv.GetHotbar(), #inv.GetBackpack(), inv.GetOffhand())
for _, stack in ipairs(inv.FindAll("arrow")) do print(stack.Slot, stack.Count) end
for key, e in pairs(inv.GetSummary()) do print(e.Name, e.Count) end    -- every kind of item and its total
```

**Blocks**:

```lua
local b = Services.Blocks.GetTargetBlock()
print(b.Biome, b.SkyLight, b.BlockLight, b.CanSeeSky, b.RedstonePower, b.Powered, b.Exposed)
print(b.Item, b.DropsWithHeldItem, b.BlockEntity)
if b.SignText then print(table.concat(b.SignText.Front, " / ")) end
print(b:Above().Id, b:Below().Id, b:GetNeighbor("north").Id)
for face, n in pairs(b:GetNeighbors()) do print(face, n.Id) end
```

## 6u. Your account (AccountService)

The account the game was started with. Scripts never see a token or a password.

```lua
local A = Services.AccountService
local info = A.GetInfo()           -- {Name, UUID, Type = "microsoft" | "offline", Offline, Microsoft}
print(info.Name, info.Type)
if A.IsMicrosoft() then print("premium account") end
print(A.GetName(), A.GetUUID(), A.IsOffline(), A.GetAccountType())
A.SetName("Player1")               -- offline account only, in the main menu: the next world or server uses it
```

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

## 6d. Explorer and the tools windows

The **tools** library (Addons tab, Libraries) holds ready windows for looking inside the game. Each one opens with
`.load()`, returns at once (your script keeps running) and has a key that hides / shows it; **M** frees the mouse.

| Window | Key | What it shows |
|---|---|---|
| `Tools.explorer` | J | the `game` tree (Entities, Players, Blocks, Inventory, World, Camera, LocalPlayer, UserInterface), the Services and the open menu, with a properties panel and a Copy button |
| `Tools.packetspy` | P | packets by name on the left, every packet of that name in the middle, its fields on the right |
| `Tools.nbt` | N | every field and the NBT of the held item, or of a slot you pick |
| `Tools.entities` | U | entities around you with a filter, a range and kinds; details, Highlight, Glow, Look at, Copy id |
| `Tools.events` | Y | a live log of every event (`OnAnyEvent`), with Pause, Clear, a filter and Cancel for one event type |

```lua
local Tools = require("tools")
Tools.explorer.load()
Tools.packetspy.load({ Key = Enum.KeyCode.K })     -- another key to hide / show the window
print(Tools.packetspy.IsOpen)
```

## 6v. Faces: what you can see of a block or entity

Blocks and entity boxes have 6 sides. `block.Faces` and `entity.Faces` give them, each with what your eyes can see
of it. Use them to mine or hit only what is really visible (not through other blocks), or to aim at the visible
part of a half hidden block. Faces are read when you ask, so read them again after you or the camera move.

```lua
local block = Services.Blocks.GetBlock(10, 64, 20)
for i, face in block.Faces do                 -- lists loop directly; ipairs works too
  if face.IsOnScreen and face.IsVisible then
    Services.CameraService.LookAt(face, 100)  -- aims at face.AimPoint, a point of the face you really see
    break                                     -- leaves the loop
  end
end

print(block.IsVisible)                        -- any part visible?
local best = block.BestFace                   -- the most visible face, or nil when the block is hidden
if best and best.InReach then best:LookAt("human") end
for _, f in block.VisibleFaces do print(f.Name, math.floor(f.VisibleAmount * 100) .. "%") end
```

| Face field | Meaning |
|---|---|
| `Name`, `Direction` | `"Top"`, `"Bottom"`, `"North"`, `"South"`, `"East"`, `"West"`; `Direction` is `"up"`, `"north"`... (as `block:Place{Face = ...}`) |
| `Normal`, `Center` (= `Position`), `Size`, `Area` | where it points, its middle, its size (`Size` is 0 across the face: the top of a full block is `(1, 0, 1)`), width x height |
| `IsVisible`, `VisibleAmount` | rays from your eyes to 9 points on the face: visible when any ray reaches it; `VisibleAmount` 0-1 is the part that does |
| `IsFacingYou`, `IsExposed` | it points towards your eyes; no full block is glued to it. A face that fails either can never be visible |
| `IsOnScreen`, `ScreenX`, `ScreenY` | the aim point is inside the screen, and where |
| `Distance`, `InReach` | from your eyes; within mining reach (blocks) or attack reach (entities) |
| `AimPoint` (and `X`, `Y`, `Z`) | a visible point of the face (the center when none). `LookAt(face)` and `face:LookAt(speed)` aim there |
| `Block`, `Entity` | what the face belongs to |

Blocks use their real shape (a slab has a low top face). For entities, blocks in the way hide a face, other
entities do not.

Mining a generator with the camera only, the nearest visible ore first:

```lua
local function nextTarget()
  local best, bestDist
  for _, b in Services.Blocks.FindBlocks("diamond_ore", 5, 30) do
    local f = b.BestFace
    if f and f.InReach and (not best or f.Distance < bestDist) then best, bestDist = f, f.Distance end
  end
  return best
end

while true do
  local face = nextTarget()
  if face then
    face:LookAt(10)
    Services.CameraService.WaitForRotation(1)
    face.Block:Break(3)
  else
    wait(0.2)
  end
end
```

## 6w. Dialog windows (DialogService)

Minecraft 1.21.6 and newer have dialog windows: servers show them with `/dialog` (menus, rules, forms with text
boxes, checkboxes, option buttons and sliders). `DialogService` reads the open one, fills it and presses its
buttons exactly like a click. It can also show your own dialog, which only you see.

```lua
local D = Services.DialogService
local d = D.WaitFor("Shop", 5)                -- waits up to 5 s for a dialog whose title contains "Shop"
if d then
  print(d.Title, d.Text)                      -- also d.Type, d.Body (texts and items), d.Inputs, d.Buttons
  for _, b in ipairs(d.Buttons) do print(b.Index, b.Label, b.Action, b.Command) end
  for _, i in ipairs(d.Inputs) do print(i.Key, i.Type, i.Value) end
  D.SetInput("amount", 64)                    -- text box, checkbox (true/false), option (id, label or number), slider (number)
  D.Click("Buy")                              -- by label (exact, then any part) or number: D.Click(1)
end
D.OnOpened:Connect(function(dialog) print("dialog:", dialog.Title) end)
```

Other functions: `IsOpen()`, `Get()`, `GetTitle()`, `GetText()`, `GetButtons()`, `GetInput(key)`,
`Close()` (like Esc; `Close(true)` closes without the dialog's cancel action), `OnClosed`. A button that runs a
command may first show the game's own "run this command?" screen, as for a real click.

Your own dialog (client side: the server sees nothing; button callbacks get the inputs' values):

```lua
local dialog = Services.DialogService.Show({
  Title = "Settings",
  Body = { "Pick your options", { Item = "diamond_pickaxe", Text = "Mining" } },
  Inputs = {
    { Key = "name", Type = "text", Label = "Name", Default = "Steve" },
    { Key = "auto", Type = "boolean", Label = "Auto mine" },
    { Key = "mode", Type = "option", Label = "Mode", Options = { "fast", "safe" } },
    { Key = "range", Type = "slider", Label = "Range", Min = 1, Max = 6, Step = 1, Default = 4 },
  },
  Buttons = {
    { Label = "Save", Callback = function(v) print(v.name, v.auto, v.mode, v.range) end },
    "Cancel",
  },
})
dialog.Closed:Connect(function() print("closed") end)
```

`Show` also takes the game's own dialog JSON (the same as `/dialog show`), as a string or a table.

## 6x. More services: ghosts, swarm, villagers, enchanting, clipboard, server

| Service | What it does |
|---|---|
| `GhostService` | Things only you see: `SpawnItem`, `SpawnBlock`, `SpawnEntity`, `SpawnInventory({title, rows, slots})` (a fake chest whose clicks call your code), `SetGamemode(Enum.Gamemode.Creative)` (client only), `SetName(name)`, `Clear()` |
| `SwarmService` | Talk between several Minecraft games on this computer: `Send(text, channel?)`, `OnMessage`, `GetId()` |
| `VillagerService` | `FindVillagers(radius, profession)`, `GetNearest`, and with the trade window open: `GetTrades()` (prices, uses, discounts), `FindTrade(item)`, `Trade(index or item, times)` |
| `EnchantService` | Read enchantments: `GetEnchantments(item)`, `GetLevel(item, "sharpness")`, `HasEnchantment`; at an open enchanting table: `GetOptions()`, `Enchant(1/2/3)` |
| `ClipboardService` | `Set(text)`, `Get()` |
| `ServerService` | `GetInfo()`, `GetPing()`, `GetPlayers()` (the whole tab list), `IsOnline(name)`, `Disconnect()`, `Connect(address)`, `Reconnect()` |

```lua
local trades = Services.VillagerService.GetTrades()
for i, t in ipairs(trades) do print(i, t.Output[1], t.Price, t.Uses .. "/" .. t.MaxUses) end
Services.SwarmService.OnMessage:Connect(function(text, from) print(from, text) end)
Services.SwarmService.Send("follow me")
```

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

### Keys and mouse buttons (UserInputService)

Reading input. "Down" counts your own presses **and** buttons a script holds; `IsMouseButtonPressed` is only the real mouse.

```lua
local U = Services.UserInputService
print(U.IsKeyDown(Enum.KeyCode.W), U.IsKeyDown("space"))
print(U.IsMouseButtonDown(1), U.IsMouseButtonDown("Right"), U.IsMouseButtonDown(Enum.UserInputType.MouseButton3))
print(U.IsLeftMouseDown(), U.IsRightMouseDown(), U.IsMouseButtonPressed(2))
print(Services.ActionService.IsAttacking(), Services.ActionService.IsUsing())   -- left / right held
print(Services.PlayerService.IsMouseButtonDown("Left"))
U.InputBegan:Connect(function(input) print("down", input.KeyCode, input.UserInputType) end)
local key = Services.BindService.WaitForKey(5)  -- the next key or mouse button you press
```

Buttons: `1`-`5` (4 and 5 are the side buttons), `"Left"`, `"Right"`, `"Middle"`, `"M1"`, `"mouse2"` or
`Enum.UserInputType.MouseButton1`. `U.Click`, `U.Press`, `U.Hold`, `U.Release` simulate input like `ActionService`.

**With a window open.** Minecraft ignores key bindings while a window (inventory, chest, chat) is open. A script can
change that:

```lua
U.SetMenuInput(true)     -- walking, jumping, attack and mining, use, hotbar keys keep working with a window open
U.SetMissDelay(false)    -- a left click on air no longer blocks attacking and mining for half a second
-- both end with the script; U.IsMenuInput(), U.IsMissDelay()
```

`CloseScreen()` closes the open window and `GetOpenScreen()` names it.

## 8. Cookbook: complete scripts

Each recipe is a whole script: paste it into a new file and press Run. They are written to be read, so change the numbers
and the logic to fit what you want. Recipes that fight or move for you break the rules of most servers; try them in
singleplayer.

### Toggle a feature with a key, show its state

```lua
-- fly_toggle.lua: F toggles flying, Ctrl+F cycles the fly speed. The action bar shows the state.
local ps, binds = Services.PlayerService, Services.BindService
local speeds = { 1, 2, 4, 8 }
local speedIndex = 1
local flying = false

local function show()
  Services.ActionBarService.Show(("Fly: %s  speed x%d"):format(flying and "ON" or "off", speeds[speedIndex]))
end

binds.CreateBind({ bind = Enum.KeyCode.F, name = "Fly", bindstart = function()
  flying = not flying
  ps.SetFly(flying)
  ps.SetFlySpeed(speeds[speedIndex])
  Services.SoundService.PlayClick()
  show()
end })

binds.CreateBind({ bind = Enum.KeyCode.F, modifiers = { Enum.KeyCode.LeftControl }, name = "Fly speed", bindstart = function()
  speedIndex = speedIndex % #speeds + 1
  ps.SetFlySpeed(speeds[speedIndex])
  show()
end })

print("F: fly on/off, Ctrl+F: fly speed")
```

### Auto totem and offhand keeper

```lua
-- auto_totem.lua: keeps a totem of undying in the offhand. Checks 4 times a second, so it is cheap.
local items, inv = Services.ItemService, Services.InventoryService
local OFFHAND = 41

local function hasTotemInOffhand()
  local off = items.GetItem(OFFHAND)
  return off ~= nil and not off.Empty and off.Id == "minecraft:totem_of_undying"
end

Services.RunService.Spawn(function()
  while true do
    if Services.PlayerService.InGame() and not hasTotemInOffhand() and items.HasItem("totem_of_undying") then
      inv.ToOffhand("totem_of_undying")
      Services.ChatService.Show("§6Totem moved to the offhand (" .. items.CountItem("totem_of_undying") .. " left)")
    end
    wait(0.25)
  end
end)
```

### Auto eat when hungry

```lua
-- auto_eat.lua: eats the best food you carry when hunger drops to 14 (of 20) or lower.
local ps, items = Services.PlayerService, Services.ItemService
local HUNGRY_AT = 14
local eating = false

local function bestFood()
  local best
  for _, it in ipairs(items.GetItems()) do
    if not it.Empty and it.Food and it.Slot <= 36 and not it.Id:find("rotten_flesh") and not it.Id:find("spider_eye") then
      if best == nil or it.Food.Nutrition > best.Food.Nutrition then best = it end
    end
  end
  return best
end

Services.RunService.Heartbeat:Connect(function()
  if eating or not ps.InGame() or ps.GetHunger() > HUNGRY_AT then return end
  local food = bestFood()
  if not food then return end
  eating = true
  spawn(function()
    local before = ps.GetHunger()
    items.InteractStart(food)                     -- holds "use" with that item, even with a menu open
    local started = os.clock()
    while ps.GetHunger() <= before and os.clock() - started < 3 do wait(0.1) end
    items.InteractStop()
    print(("Ate %s: hunger %d -> %d"):format(food.Name, before, ps.GetHunger()))
    eating = false
  end)
end)
```

### Critical hit aura on a held key

```lua
-- crit_aura.lua: hold R. Hits the nearest monster (or player, see PLAYERS) only when the hit is a critical
-- and the attack is fully charged, and looks at it silently while R is held.
local ps, cam, items = Services.PlayerService, Services.CameraService, Services.ItemService
local RANGE, PLAYERS = 4.2, false
local friends = { Steve = true, Alex = true }

local function wanted(e)
  if e.Health ~= nil and e.Health <= 0 then return false end
  if e.IsPlayer then return PLAYERS and not friends[e.Name] end
  return e.TypeName == "Monster"
end

local function pick()
  local best
  for _, e in ipairs(Services.EntityService.GetEntities(RANGE)) do
    if wanted(e) and (best == nil or e.Distance < best.Distance) then best = e end
  end
  return best
end

local current
Services.BindService.CreateBind({
  bind = Enum.KeyCode.R, bindtype = Enum.BindType.Hold, name = "Crit aura",
  whileactive = function()
    local t = pick()
    if not t then
      if current then cam.ClearSilentLook() current = nil end
      return
    end
    if not current or current.Id ~= t.Id then current = t cam.SilentLookAt(t, nil, 30) end
    local charge = items.GetAttackCharge()
    if charge >= 0.95 and ps.CritPossible() then
      t:Attack()
    elseif ps.IsOnGround() and charge >= 0.9 then
      ps.Jump()                                  -- jump to land the next hit as a critical
    end
  end,
  bindend = function() cam.ClearSilentLook() current = nil end,
})
```

### Mob and player ESP with colours

```lua
-- esp.lua: boxes and names. Red = monsters, yellow = players, green = friends. G toggles it.
local bbs, r = Services.BillboardService, Services.RenderService
local friends = { Steve = true }
local on = true
local marked = {}            -- entity id -> billboard

local function colourOf(e)
  if e.IsPlayer then return friends[e.Name] and Color3.fromRGB(80, 230, 120) or Color3.fromRGB(255, 210, 60) end
  return Color3.fromRGB(255, 80, 80)
end

local function clear()
  bbs.Clear()
  marked = {}
end

local function refresh()
  local seen = {}
  for _, e in ipairs(Services.EntityService.GetEntities(64)) do
    if e.IsPlayer or e.TypeName == "Monster" then
      seen[e.Id] = true
      if not marked[e.Id] then
        marked[e.Id] = bbs.AddEntity(e, { Name = true, Distance = true, Health = true, Box = true, Color = colourOf(e) })
      end
    end
  end
  for id, bb in pairs(marked) do
    if not seen[id] then bb:Remove() marked[id] = nil end   -- gone or too far
  end
end

Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function()
  on = not on
  if not on then clear() end
  Services.ActionBarService.Show("ESP " .. (on and "on" or "off"))
end })

Services.RunService.Spawn(function()
  while true do
    if on and Services.PlayerService.InGame() then refresh() end
    wait(0.5)                                  -- twice a second is plenty for labels
  end
end)
```

### Ore finder with waypoints

```lua
-- ores.lua: /ores scans 48 blocks around you, marks diamond and ancient debris through walls and
-- saves a waypoint at the nearest one. /ores clear removes the marks.
local Blocks, bbs = Services.Blocks, Services.BillboardService
local WANTED = {
  { Enum.Blocks.Diamond_Ore, "Diamond", Color3.fromRGB(90, 220, 255) },
  { Enum.Blocks.Deepslate_Diamond_Ore, "Diamond", Color3.fromRGB(90, 220, 255) },
  { Enum.Blocks.Ancient_Debris, "Debris", Color3.fromRGB(200, 120, 80) },
}

Services.ChatService.CreateCommand("ores", function(args)
  bbs.Clear()
  if args[1] == "clear" then Services.ChatService.Show("Ore marks removed") return end
  local found, nearest, nearestName = 0, nil, nil
  for _, w in ipairs(WANTED) do
    for _, b in ipairs(Blocks.FindBlocks(w[1], 48, 64)) do
      found = found + 1
      bbs.AddBlock(b, { Text = w[2], Color = w[3], Box = true, Distance = true })
      local d = b.Position:DistanceTo(Services.PlayerService.GetPosition())
      if nearest == nil or d < nearest then nearest, nearestName = d, w[2] .. " " .. b.X .. " " .. b.Y .. " " .. b.Z end
    end
  end
  if found == 0 then Services.ChatService.Show("No ores within 48 blocks") return end
  Services.ChatService.Show(("Found %d ores, nearest: %s (%.0f blocks)"):format(found, nearestName, nearest))
end, "Mark ores around you")
```

### HUD overlay: coordinates, direction, FPS

```lua
-- hud.lua: text in the top left corner, updated 4 times a second.
local ps, hud = Services.PlayerService, Services.HudService
local DIRS = { "S", "SW", "W", "NW", "N", "NE", "E", "SE" }

local function facing()
  local yaw = Services.CameraService.GetRotation()
  return DIRS[math.floor(((yaw % 360) + 22.5) / 45) % 8 + 1]
end

Services.RunService.Spawn(function()
  while true do
    if ps.InGame() then
      local p = ps.GetPosition()
      hud.SetText("pos", ("XYZ %.1f / %.1f / %.1f  %s"):format(p.X, p.Y, p.Z, facing()), 4, 4, Color3.fromRGB(230, 235, 245))
      hud.SetText("fps", ("FPS %d  day %d"):format(game.World.Fps or 0, Services.WorldService.GetDay()), 4, 14, Color3.fromRGB(140, 150, 170))
      local hp = ps.GetHealth()
      hud.SetText("hp", ("HP %.0f / %.0f"):format(hp, ps.GetMaxHealth()), 4, 24,
        hp < 8 and Color3.fromRGB(255, 80, 80) or Color3.fromRGB(61, 220, 132))
    end
    wait(0.25)
  end
end)
```

### Chat commands with arguments

```lua
-- commands.lua: a few useful chat commands. Type /coords, /calc 2*21, /say3 hi, /near.
local chat, ps = Services.ChatService, Services.PlayerService

chat.CreateCommand("coords", function()
  local p = ps.GetBlockPosition()
  chat.Send(("I am at %d %d %d (%s)"):format(p.X, p.Y, p.Z, Services.WorldService.GetDimension()))
end, "Send your coordinates to the chat")

chat.CreateCommand("calc", function(args, raw)
  local expr = table.concat(args, " ")
  if not expr:match("^[%d%s%.%+%-%*/%%%(%)%^]+$") then chat.Show("§cOnly numbers and + - * / % ^ ( )") return end
  local fn = loadstring("return " .. expr)
  local ok, result = pcall(fn)
  chat.Show(ok and (expr .. " = " .. tostring(result)) or ("§c" .. tostring(result)))
end, "A small calculator")

chat.CreateCommand("say3", function(args)
  local text = table.concat(args, " ")
  for i = 1, 3 do chat.Send(text .. " (" .. i .. ")") wait(1.1) end   -- Send is limited to once a second
end, "Say something three times")

chat.CreateCommand("near", function()
  local list = {}
  for _, p in ipairs(Services.Players.GetPlayers()) do
    if p.Name ~= ps.GetName() then list[#list + 1] = ("%s (%.0fm)"):format(p.Name, p.Distance) end
  end
  chat.Show(#list > 0 and ("Near you: " .. table.concat(list, ", ")) or "Nobody near you")
end, "List the players near you")
```

### A settings menu that remembers its values

```lua
-- menu.lua: a draggable panel with a toggle, a slider and a dropdown. Right Ctrl shows / hides it.
-- The values are saved with StorageService and come back the next time.
local Create, store = Services.InstanceService.Create, Services.StorageService
local cfg = store.Get("menu_example", { speed = 1, autoSprint = false, mode = "Normal" })

local gui = Create("LocalGui")
local frame = Create("Frame", gui)
frame.Size, frame.Position = UDim2.fromOffset(200, 132), UDim2.fromOffset(24, 60)
frame.BackgroundColor, frame.BackgroundTransparency = Color3.fromRGB(18, 22, 30), 0.15
frame.Draggable = true
Create("Corner", frame).CornerRadius = UDim.new(0, 8)
local pad = Create("Padding", frame)
pad.PaddingLeft, pad.PaddingTop, pad.PaddingRight = UDim.new(0, 8), UDim.new(0, 8), UDim.new(0, 8)
Create("ListLayout", frame).Padding = UDim.new(0, 6)

local title = Create("TextLabel", frame)
title.Size, title.Text, title.TextColor = UDim2.new(1, 0, 0, 14), "My settings", Color3.fromHex("#3DDC84")

local sprint = Create("Toggle", frame)
sprint.Size, sprint.Text, sprint.Value = UDim2.new(1, 0, 0, 16), "Auto sprint", cfg.autoSprint

local speed = Create("Slider", frame)
speed.Size, speed.Min, speed.Max, speed.Step, speed.Value = UDim2.new(1, 0, 0, 16), 1, 3, 0.25, cfg.speed

local mode = Create("Dropdown", frame)
mode.Size, mode.Options, mode.Selected = UDim2.new(1, 0, 0, 18), { "Normal", "Fast", "Silent" }, cfg.mode

local function apply()
  Services.PlayerService.SetAutoSprint(cfg.autoSprint)
  Services.PlayerService.SetSpeed(cfg.speed)
  store.Set("menu_example", cfg)
end
sprint.Toggled:Connect(function(on) cfg.autoSprint = on apply() end)
speed.ValueChanged:Connect(function(v) cfg.speed = v apply() end)
mode.SelectionChanged:Connect(function(v) cfg.mode = v apply() end)
apply()

Services.BindService.CreateBind({ bind = Enum.KeyCode.RightControl, bindstart = function()
  gui.Enabled = not gui.Enabled
  if gui.Enabled then Services.CursorService.Unlock() end
end })
```

### Auto fishing

```lua
-- autofish.lua: hold a fishing rod and cast once; it reels in on every bite and casts again.
local fish, items = Services.FishService, Services.ItemService
local caught = 0

fish.OnBite:Connect(function()
  wait(0.1 + math.random() * 0.2)       -- a short, human-like delay
  items.Interact()                      -- reel in
  caught = caught + 1
  Services.ActionBarService.Show("Fish caught: " .. caught)
  wait(0.6)
  items.Interact()                      -- cast again
end)

print("Cast your rod, the rest is automatic")
```

### Rare drop alert to Discord

```lua
-- drops.lua: when a rare item lands in your inventory, a Discord message is sent (once per stack change).
local WEBHOOK = "https://discord.com/api/webhooks/..."   -- your webhook URL
local RARE = { diamond = true, netherite_scrap = true, enchanted_golden_apple = true, totem_of_undying = true }
local http = Services.HttpService

Services.ItemService.OnItemAmountChange:Connect(function(old, new, item)
  local id = (item.Id or ""):gsub("^minecraft:", "")
  if new > old and RARE[id] then
    local me = Services.PlayerService.GetName()
    spawn(function()
      local ok, err = pcall(http.SendWebhook, WEBHOOK, { username = "Luancher", embeds = { {
        title = ("%s got %d x %s"):format(me, new - old, item.Name),
        description = ("Now %d in the inventory"):format(Services.ItemService.CountItem(item)),
        color = 0x3DDC84,
      } } })
      if not ok then warn("webhook failed: " .. tostring(err)) end
    end)
  end
end)
```

### Low health warning

```lua
-- low_hp.lua: a red title and a sound when you drop below 6 HP, at most once every 5 seconds.
local ps = Services.PlayerService
local last = 0

Services.EventService.OnDamage:Connect(function(amount, event)
  local hp = event.Health or ps.GetHealth()
  if hp < 6 and os.clock() - last > 5 then
    last = os.clock()
    Services.TitleService.Show("§cLOW HEALTH", ("%.1f HP left, -%.1f"):format(hp, amount), 1.5, 0.1, 0.4)
    Services.SoundService.Play("minecraft:block.note_block.pling", 1, 0.6)
  end
end)
```

### Session stats in the sidebar

```lua
-- stats.lua: your own sidebar with play time, blocks mined, hits and deaths. Only you see it.
local E = Services.EventService
local started = os.clock()
local mined, hits, deaths = 0, 0, 0

E.OnBreak:Connect(function() mined = mined + 1 end)
E.OnAttack:Connect(function() hits = hits + 1 end)
E.OnDeath:Connect(function() deaths = deaths + 1 end)

local function clock(s)
  s = math.floor(s)
  return ("%d:%02d:%02d"):format(math.floor(s / 3600), math.floor(s % 3600 / 60), s % 60)
end

Services.RunService.Spawn(function()
  while true do
    Services.SidebarService.Set("§aSession", {
      "Time: §f" .. clock(os.clock() - started),
      "Mined: §f" .. mined,
      "Hits: §f" .. hits,
      "Deaths: §f" .. deaths,
    })
    wait(1)
  end
end)
```

### Save and load data between runs

```lua
-- homes.lua: /sethome name, /home name (shows the way with a waypoint), /homes. Saved with StorageService.
local store, wp, chat = Services.StorageService, Services.WaypointService, Services.ChatService
local homes = store.Get("homes", {})

chat.CreateCommand("sethome", function(args)
  local name = args[1] or "home"
  local p = Services.PlayerService.GetBlockPosition()
  homes[name] = { x = p.X, y = p.Y, z = p.Z, dim = Services.WorldService.GetDimension() }
  store.Set("homes", homes)
  chat.Show(("Home '%s' saved at %d %d %d"):format(name, p.X, p.Y, p.Z))
end)

chat.CreateCommand("home", function(args)
  local h = homes[args[1] or "home"]
  if not h then chat.Show("§cNo such home. /homes lists them") return end
  wp.Add("home", Vector3.new(h.x, h.y, h.z))
  wp.Show("home", Color3.fromRGB(61, 220, 132))
  chat.Show(("Home is %.0f blocks away"):format(Vector3.new(h.x, h.y, h.z):DistanceTo(Services.PlayerService.GetPosition())))
end)

chat.CreateCommand("homes", function()
  local names = table.keys(homes)
  table.sort(names)
  chat.Show(#names > 0 and ("Homes: " .. table.concat(names, ", ")) or "No homes yet: /sethome name")
end)
```

### Best tool for a block

```lua
-- The API gives the facts (mining speed, drops); choosing is your logic.
local function bestTool(block)
  local best, bestSpeed = nil, 1
  for _, it in ipairs(Services.ItemService.GetItems()) do
    if not it.Empty and it.Slot <= 36 then
      local speed, drops = Services.ItemService.GetMiningSpeed(it, block)
      if block.RequiresTool and not drops then speed = 0 end
      if speed > bestSpeed then best, bestSpeed = it, speed end
    end
  end
  return best
end

-- auto tool: before you start breaking a block, hold the fastest tool for it
Services.EventService.OnBreak:Connect(function(block)
  local tool = bestTool(block)
  if tool and tool.Slot ~= Services.ItemService.GetSelectedSlot() then Services.ItemService.SelectItem(tool) end
end)
```

### Small things worth knowing

```lua
-- Health and effects
local h = Services.PlayerService.GetHealthStats()   -- {Health, MaxHealth, Absorption, Hunger, Saturation, Armor, XPLevel, XPProgress}
for _, e in ipairs(Services.EffectService.GetEffects()) do print(e.Name, e.Level, e.Duration) end
Services.EffectService.OnEffectAdded:Connect(function(e) print("New effect", e.Name) end)

-- Walking somewhere
local path, reached = Services.ActionService.Pathfind(Vector3.new(100, 64, 20))
require("pathing").Goto(Vector3.new(100, 64, 20))   -- the pathing import walks there

-- Run something later, or repeat with a timer you can stop
Services.RunService.Delay(5, function() print("5 seconds later") end)
local running = true
spawn(function() while running do print("tick") wait(1) end end)
Services.RunService.Delay(3.5, function() running = false end)

-- Wait for a signal with a timeout
local message = Services.ChatService.MessageReceived:Wait(10)
print(message and ("first message: " .. message) or "no chat for 10 seconds")

-- Text from the server: colour codes off, numbers out
local line = Services.SidebarService.Find("Money")
if line then print(string.getnumber(string.removeformat(line.Text or tostring(line)))) end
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

### VS Code

Install `extensions/luancher-lua-<version>.vsix` from the repository (Extensions view, `...`, Install from VSIX). It gives:

* the languages **mLua**, **mPy** and **mBlock** with their icons. A `.lua` or `.py` file that uses the Luancher API
  (`Services.`, `Enum.`, `Color3.new`, a Luancher library) or lives in an instance's `scripts` folder opens as mLua /
  mPy by itself (setting `luancher.detectLanguage`; the right click menu switches back);
* completions, hovers with examples, signatures and checks of `Services.X` / `Enum.X` names;
* **the block editor**: `.mblock`, `.block` and `.blocks.lua` files open as blocks, the same blocks as in the launcher
  (drag them from the categories, Tidy up, Show Lua, Run). A Lua file can become blocks: right click, Convert this
  script to blocks;
* **the debugger**: breakpoints in the gutter, Ctrl+F5 (or Run and Debug, "Run in Minecraft") runs the script in the
  game; when it stops, VS Code shows the line, the variables (locals, upvalues) and the call stack; Continue, Step and
  Stop work like in the launcher;
* the status bar (connection, Execute, Reset, Run on save), **CodeLens** Run / Debug / Reset above every script, a
  **colour picker** on `Color3.fromRGB` / `Color3.new` / `Color3.fromHex`, **go to definition** on `require("name")` and
  on your functions, the **outline** (functions, chat commands, binds, events), **run on save** (`luancher.runOnSave`),
  **New script from a template** and snippets (`ltick`, `lcommand`, `ltoggle`, `lwindow`, `limage`, `lrequire`...);
* F5 runs the file, Ctrl+Enter the selection, and the Luancher scripts view in the Explorer lists the game's scripts.

### Debugger

In the launcher's Scripts tab, click a line number to put a breakpoint on it (a red dot; click again to remove it).
Breakpoints are kept for each script and sent to the game when it runs. When the script reaches one, it stops on
that line and the game waits, like in any debugger. The panel under the code shows:

* **Variables**: the locals of the function that stopped and the upvalues it uses, with their type and value;
* **Call stack**: the functions that led there (click one to jump to its line).

In VS Code, click left of a line number for a breakpoint and press Ctrl+F5 (section 10, VS Code).

**Continue** (F8) runs on to the next breakpoint, **Step** (F10) runs one line and stops again (also inside a function
it calls), **Stop** ends the script. Breakpoints work in `spawn` coroutines and in events too. A script that waits
more than 10 minutes goes on by itself. Code typed in the Lua prompt never stops on breakpoints.

## 11. Sandbox limits

No `io`, no `os.execute`, no bytecode loading, no direct Java access from Lua (only through `JavaService`, see 6e). A single resume may run at most 100 ms, memory is limited to 64 MB.
`require` only reads `.lua` files from the scripts folder. Note that fly, speed, reach, packets, aura and
x-ray break the rules of most servers; use them in singleplayer or where the server owner allows it.
