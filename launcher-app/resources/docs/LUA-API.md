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

---

# Part 2: full reference (generated from the source)

Every function below is called as `Services.<Service>.<Function>(...)`. A colon call
(`Services.PlayerService:SetSpeed(2)`) also works. `event` entries are signals: `:Connect(fn)`, `:Wait()`, `:Once(fn)`.

## Services

[AccountService](#servicesaccountservice), [ActionBarService](#servicesactionbarservice), [ActionService](#servicesactionservice), [BillboardService](#servicesbillboardservice), [BindService](#servicesbindservice), [Blocks](#servicesblocks), [BossBarService](#servicesbossbarservice), [CameraService](#servicescameraservice), [ChatService](#serviceschatservice), [ClipboardService](#servicesclipboardservice), [CraftingService](#servicescraftingservice), [CursorService](#servicescursorservice), [DialogService](#servicesdialogservice), [DiscordPresenceService](#servicesdiscordpresenceservice), [EffectService](#serviceseffectservice), [EnchantService](#servicesenchantservice), [EntityService](#servicesentityservice), [EventService](#serviceseventservice), [FileService](#servicesfileservice), [FishService](#servicesfishservice), [GameService](#servicesgameservice), [GhostService](#servicesghostservice), [HookService](#serviceshookservice), [HttpService](#serviceshttpservice), [HudService](#serviceshudservice), [InstanceService](#servicesinstanceservice), [InventoryService](#servicesinventoryservice), [ItemService](#servicesitemservice), [JavaService](#servicesjavaservice), [Luancher](#servicesluancher), [MinecraftSettings](#servicesminecraftsettings), [ModService](#servicesmodservice), [NotificationService](#servicesnotificationservice), [PacketService](#servicespacketservice), [PlayerService](#servicesplayerservice), [Players](#servicesplayers), [RenderService](#servicesrenderservice), [RunService](#servicesrunservice), [ScoreboardService](#servicesscoreboardservice), [ServerService](#servicesserverservice), [SidebarService](#servicessidebarservice), [SoundService](#servicessoundservice), [StorageService](#servicesstorageservice), [SwarmService](#servicesswarmservice), [TextureService](#servicestextureservice), [TitleService](#servicestitleservice), [TweenService](#servicestweenservice), [UserInputService](#servicesuserinputservice), [VersionService](#servicesversionservice), [VillagerService](#servicesvillagerservice), [WaypointService](#serviceswaypointservice), [WorldService](#servicesworldservice)

### Services.AccountService

--------------------------------------------------------------------------- AccountService: the account the game was started with (Microsoft or offline). No tokens or passwords, ever. local a = Services.AccountService.GetInfo()   -- {Name, UUID, Type = "microsoft" | "offline", Offline, Microsoft} if Services.AccountService.IsMicrosoft() then print("premium account " .. a.Name) end SetName works only on an offline account and only in the main menu (not in a world).

- `GetName()`: Returns the name.
- `GetUUID()`: Returns the uuid.
- `IsOffline()`: true when it is offline.
- `IsMicrosoft()`: true when it is microsoft.
- `GetAccountType()`: Returns the account type.
- `GetInfo()`: Returns the info.
- `SetName(name)`: SetName("Player1"): the next world or server you join uses this name.

### Services.ActionBarService

- `GetText()`: the action bar text shown now ("" when none).
- `IsShowing()`: true when it is showing.
- `Show(text)`: shows text there (client side, about 3 seconds).
- `SetVisible(on)`: Sets the visible.
- `IsVisible()`: true when it is visible.
- `OnMessage` (event)

### Services.ActionService

- `MoveForward(seconds)`: walks for that long. Without seconds it keeps walking until StopMoving().
- `SprintForward(seconds)`: Sprint forward.
- `MoveBackward(seconds)`: Move backward.
- `MoveLeft(seconds)`: Move left.
- `MoveRight(seconds)`: Move right.
- `StartMoving(dir)`: StartMoving("forward"/"backward"/"left"/"right") holds a direction; StopMoving(dir) lets go (no dir = everything).
- `StopMoving(dir?)`: Stops moving.
- `Jump()`: Jump.
- `StartJump()`: Hold jump (seconds, or until StopJump) e.g. for swimming up.
- `StopJump()`: Stops jump.
- `Sneak(on)`: Sneak.
- `Sprint(on)`: Sprint.
- `IsMoving()`: true when it is moving.
- `Press(input, seconds?)`: Simulated buttons, like a real press: input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g". Minecraft key bindings react (attack, use, walking, inventory...), and so do binds and IsKeyDown. Press(input, seconds?): presses and lets go by itself (default one tap). Does not wait.
- `Hold(input, seconds?)`: holds the button down until Release(input); with seconds it lets go by itself after that.
- `Release(input)`: lets go of a held button. ReleaseAll(): lets go of every button this script holds.
- `ReleaseAll()`: Release all.
- `IsMouseButtonDown(button?)`: true while that mouse button is down (yours or held by a script); button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1. IsKeyDown(key): the same for a key.
- `IsKeyDown(key)`: true when it is key down.
- `IsAttacking()`: IsAttacking(), IsUsing(): true while attack (left) / use (right) is held, by you or by a script.
- `IsUsing()`: true when it is using.
- `Pathfind(x, y, z)`: the way there as a list of block positions in order (Vector3, feet level, the first is where you stand). Second value: true when the goal was reached, false = the path goes as close as it could get. Walks, steps up 1 block, drops up to 3, swims; avoids lava, fire, cactus, cobweb and magma. Only uses loaded chunks. opts.maxNodes (default 20000) limits how hard it searches.

### Services.BillboardService

- `Add(target, opts)`: Add(target, {Text, Color, Box, Health, Distance, Tracer, Name, ...}) -> billboard. target: an entity, a block, a Vector3 point, or an entity id.
- `AddEntity(entity, opts)`: Adds entity.
- `AddBlock(x, y, z, opts)`: AddBlock(x, y, z, opts) or AddBlock(block or Vector3, opts): label above the block; Box = outline of the block.
- `AddPoint(pos, opts)`: Adds point.
- `Clear()`: Clears it.
- `Count()`: Count.

### Services.BindService

- `CreateBind(opts)`: CreateBind({bind, bindtype?, bindstart?, bindend?, whileactive?, modifiers?, cooldown?, window?, name?}): bind = key or mouse button (MouseButton1-5); bindtype = Enum.BindType.Press / Hold / Toggle / DoubleTap; modifiers = {Enum.KeyCode.LeftControl}; cooldown = seconds between triggers; window = seconds between the two taps of DoubleTap (0.3). bindend gets how long a Hold bind was held. Returns the bind.
- `DeleteBind(bind, name or key)`: removes binds.
- `ClearBinds()`: removes every bind of this script.
- `GetBind(name or key)`: the first bind with that name or key.
- `GetBinds()`: every bind of this script.
- `IsBound(key)`: true when a bind of this script uses that key.
- `WaitForKey(timeout?)`: waits for the next key or mouse button you press and returns its Enum.KeyCode (or the key name); nil after timeout seconds. Handy for "press a key to set the bind".

### Services.Blocks

- `GetBlock(pos or x, y, z)`: Returns the block.
- `PlaceBlock(pos, options?)`: places the held block at pos, also in the air. Same options as block:Place().
- `GetTargetBlock()`: Returns the target block.
- `GetBlocksInRadius(radius, filter?, limit?)`: filter is one block or a list of blocks.
- `FindBlocks(block, radius?, limit?)`: FindBlocks(block or {blocks}, radius?, limit?): those blocks, nearest first. As far as the render distance (loaded chunks), fast: parts of chunks without them are skipped.
- `FindNearest(block, radius?)`: Finds nearest (nil when there is none).
- `ResetAllTransparency()`: Resets all transparency.
- `GetDeleted()`: the blocks deleted with block:Delete() (client side), so they can be restored with :UnDelete().
- `RestoreAll()`: Restore all.
- `ClearHighlights()`: Clears highlights.
- `GetTarget()`: Blocks.GetTarget(): the block under the crosshair (same as GetTargetBlock), or nil.

### Services.BossBarService

- `GetBossBars()`: {Id, Name, Progress (0-1), Color, Overlay, DarkenScreen, PlayMusic, CreateFog, Local} for every bar shown.
- `Find(text)`: the first bar whose name contains text, or nil.
- `Create(o?)`: Create({Name, Progress, Color, Overlay}): your own bar (client side). Change bar.Name / Progress / Color / Overlay, bar:Remove(). Color: Enum.BossBarColor or "pink", "blue", "red", "green", "yellow", "purple", "white". Overlay: Enum.BossBarOverlay or "progress", "notched_6", "notched_10", "notched_12", "notched_20".
- `SetVisible(on)`: Sets the visible.
- `IsVisible()`: true when it is visible.

### Services.CameraService

- `SilentLookAt(target, seconds?, speed?)`: the player turns to target (head, body, walking with W, hits, item use) while the camera stays where you look; in F5 you see the head turn. target = entity (followed while it moves), block, Vector3 or x, y, z. speed = degrees per tick (default 25, 0 = instant). Lasts until ClearSilentLook(), the next SilentLookAt, the given seconds, or the end of the script.
- `SilentRotation(yaw, pitch, seconds?, speed?)`: like SilentLookAt, with angles.
- `ClearSilentLook()`: the player looks where the camera looks again.
- `IsSilentTurning()`: true while the player is still turning to the silent target.
- `IsSilentLooking()`: true when it is silent looking.
- `LookAt(target, speed)`: target = Vector3, block, entity or x, y, z.
- `SetRotation(yaw, pitch, speed)`: Sets the rotation.
- `SetHumanize(on)`: Human-like aim: SetHumanize(true) makes every LookAt / SetRotation of this script move like a hand on a mouse.
- `IsHumanized()`: true when it is humanized.
- `Track(entity, speed?, human?)`: keep aiming at a moving entity (spring motion) until StopTracking() or the player moves the mouse. speed 1 = normal.
- `StopTracking()`: Stops tracking.
- `IsTracking()`: true when it is tracking.
- `WaitForRotation(timeout)`: waits until the current LookAt / SetRotation is finished.
- `GetRotation()`: yaw, pitch of the player (pitch 90 = straight down).
- `Cancel()`: Cancel.
- `IsMoving()`: true when it is moving.
- `SetPerspective(p)`: Sets the perspective.
- `SetFieldOfView(f)`: Sets the field of view.
- `GetInfo()`: Returns the info.
- `SetFreecam(on?, opts)`: Freecam: the camera flies on its own (WASD, space/shift, sprint = faster), the player stays where it is. The crosshair targets from the camera, so you can break, place, use and hit what the camera looks at (the server still needs it to be in reach of the player). SetFreecam(true, 1.5) or SetFreecam(true, {Speed = 1, Rotate = true, ScrollSpeed = 0.25, ToggleOnDamage = false, ToggleOnDeath = true}). Rotate: the player turns to what the camera targets. ScrollSpeed: how much the mouse wheel changes the speed (0 = the wheel picks hotbar slots as usual).
- `IsFreecam()`: true when it is freecam.
- `GetFreecamSpeed()`: Returns the freecam speed.
- `SetFreecamPosition(pos, yaw?, pitch?)`: moves the free camera there, and turns it (freecam must be on).
- `SetFreelook(on)`: Freelook: look around (also in third person) without turning the player.
- `SetZoom(z?)`: Zoom: 1 = normal, 4 = four times closer. Does not touch the FOV setting.
- `SetDistance(8)`: third-person camera distance (nil = normal, 4). clip = true: goes through walls.
- `SetNoHurtCam(on)`: Sets the no hurt cam.
- `SetViewBobbing(on)`: Sets the view bobbing.
- `GetState()`: {Freecam, Freelook, Zoom, Distance, Clip, NoHurtCam, NoBob, Position, Yaw, Pitch} (the real camera).
- `GetPosition()`: Returns the position.
- `WorldToScreen(pos)`: where a world point is on the screen in Lua UI pixels: x, y, onScreen. nil when behind you.
- `ResetAll()`: Resets all.

### Services.ChatService

- `Send(text)`: Send("Hej!") writes in chat, Send("/say Hej!") runs a command. Max once a second.
- `CreateCommand(name?, callback?, description?)`: CreateCommand("heal", function(args, raw) ... end, "description"): typing /heal runs the function instead of sending it.
- `DeleteCommand(name)`: Delete command.
- `ClearCommands()`: Removes only the commands this script created.
- `GetCommands()`: Returns the commands.
- `Show(...)`: Shows it.
- `ActionBar(...)`: Action bar.
- `RunCommand(cmd)`: Run command.
- `GetMessages(100)`: the last 100 chat messages, oldest first (messages[#messages] is the newest). Each one: {Text, Source, Age, Interactions}. messages[1].Interactions[1].Click() clicks its first clickable part.
- `MessageReceived` (event)
- `IsChatting()`: ChatService.IsChatting(): the chat (T or /) is open.
- `GetChatText()`: the text typed in the open chat box, or nil when the chat is closed.

### Services.ClipboardService

ClipboardService: the system clipboard.

- `Set(text)`: copies text to the clipboard.
- `Get()`: the text in the clipboard ("" when none).

### Services.CraftingService

- `GetGrid()`: {Type = "inventory" or "crafting_table", Width, Height, Grid = {item ids, "" = empty}, Result = item} or nil when another window (chest...) is open.
- `IsTableOpen()`: true when it is table open.
- `GetRecipes(item?, craftableOnly?)`: recipes from your recipe book that fit the open grid: {Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}. No item = all of them.
- `CanCraft(item)`: true when you have the items for it and it fits the open grid. Second value: needs a crafting table.
- `FastCraft(item, count?)`: crafts with the recipe book, like clicking the recipe there. count = how many items you want (default: one craft), or "all". Returns how many were made. 2x2 recipes work without opening anything.
- `SlotCraft(slots, take?)`: puts items into the grid yourself. slots = {[1] = "oak_planks", [4] = "oak_planks"}; grid slots are numbered left to right, top to bottom (1-4 in the inventory, 1-9 in a crafting table), nil = empty. Takes the result unless take is false. Returns the result item (or nil when nothing matches the pattern).
- `PlaceRecipe(recipe or id, all?)`: only puts the items of a recipe into the grid (the recipe book click).
- `Take(all?)`: takes the result into the inventory (all = shift-click, as many as the grid allows). Returns the count.
- `Clear()`: every item in the grid back into the inventory.

### Services.CursorService

- `Unlock()`: Unlock.
- `Lock()`: Lock.
- `IsLocked()`: true when it is locked.
- `IsUnlocked()`: true when it is unlocked.
- `Toggle()`: Toggles it.
- `GetPosition()`: Returns the position.
- `Locked` (event)

### Services.DialogService

- `IsOpen()`: true while a dialog window is on screen.
- `Get()`: the open dialog, or nil. {Type ("notice", "confirmation", "multi_action", "dialog_list", "server_links"), Title, ExternalTitle, Text (all body text), Body = {{Type = "text"|"item", Text, Item, Count, Name}}, Inputs = {{Key, Type ("text"|"boolean"|"option"|"slider"), Label, Value (now), Checked, Options = {{Id, Label}}, Min, Max, Step}}, Buttons = {{Index, Label, Tooltip, Action ("run_command", "open_url", "dynamic/custom"...), Command, Url, CustomId}}, CanEscape, Pause, Local (shown by a script)}.
- `GetTitle()`: GetTitle(), GetText(): the title and the body text of the open dialog ("" when none).
- `GetText()`: Returns the text.
- `GetButtons()`: the labels of its buttons, in order.
- `Click(button)`: presses a button by its number (1 = first) or label (exact, then any part, any case). It runs what the button runs: the server's command, its custom action with the inputs' values...
- `SetInput(key, value)`: fills an input: text, true/false for a checkbox, an option's id, label or number, a number for a slider. GetInput(key): its value now, as the server would get it.
- `GetInput(key)`: Returns the input.
- `Close(quiet?)`: closes the dialog like Esc (its cancel action runs, if it has one). Close(true): just closes it.
- `WaitFor(title?, timeout?)`: waits for a dialog (whose title contains title), returns it or nil after timeout seconds.
- `Show(o)`: Show(options) -> dialog: your own dialog (client side, the server sees nothing). options: {Title, Body (text or a list of texts and {Item, Count, Text}), Inputs = {{Key, Type = "text"|"boolean"|"option"|"slider", Label, Default, Options (for option), Min, Max, Step (for slider), MaxLength, Lines (for text)}}, Buttons = {"OK", {Label, Tooltip, Callback = function(values) end}}, Columns, CanEscape (true), KeepOpen, Width}. values = {key = value} of the inputs. dialog.ButtonClicked(label, values), dialog.Closed(), dialog:Close(). Show(json): a dialog in the game's own format (the JSON of /dialog show), as a string or a table.
- `OnOpened` (event): OnOpened(dialog): a dialog window opened (dialog as Get() returns it). OnClosed(): it closed.
- `OnClosed` (event)

### Services.DiscordPresenceService

- `Start(applicationId)`: connects to the Discord app. Errors when Discord is not running.
- `SetPresence(o)`: SetPresence({Details, State, LargeImage, LargeText, SmallImage, SmallText, StartTime = true or a unix time, EndTime, Buttons = {{Label, Url}} (max 2), Party = {1, 4}})
- `Clear()`: removes the status (still connected). Stop(): disconnects.
- `Stop()`: Stops it.
- `IsConnected()`: true when it is connected.
- `GetStatus()`: GetStatus() -> "connected", "connecting", "Discord is not running", "error: ..."; and the Discord user name.

### Services.EffectService

- `GetEffects()`: GetEffects() -> list of {Id, Name, Level, Amplifier, Duration (seconds, -1 = infinite), Ticks, Infinite, Ambient, Visible, Category ("beneficial" / "harmful" / "neutral"), Beneficial, Color}
- `GetEffect(effect)`: Returns the effect.
- `HasEffect(effect)`: true when it has effect.
- `GetLevel(effect)`: Returns the level.
- `GetDuration(effect)`: Returns the duration.
- `AddClientEffect(effect, seconds?, level?)`: Client-side only: only you see it, the server does not know about it.
- `RemoveClientEffect(effect)`: Removes client effect.
- `OnEffectAdded` (event)
- `OnEffectRemoved` (event)
- `OnEffectChanged` (event)

### Services.EnchantService

- `GetEnchantments(q)`: GetEnchantments(item or slot or nil = held): list of {Id = "sharpness", Level = 5}.
- `GetLevel(q, ench)`: Returns the level.
- `HasEnchantment(q, ench)`: true when it has enchantment.
- `IsEnchanted(q)`: true when it is enchanted.
- `IsTableOpen()`: Enchanting table (it must be open). GetOptions(): 3 options {Option, Cost, Lapis, Hint, HintName, HintLevel, Available}.
- `GetOptions()`: Returns the options.
- `Enchant(option)`: Enchant(1/2/3): presses that option like clicking it. Returns false when it cannot be bought.

### Services.EntityService

- `GetEntities(a, filter)`: GetEntities(32) or GetEntities({range = 128, ignorenames = {"Player1234"}, ignoretypenames = {"Item"}, typenames = {"Monster"}, types = {Enum.Entities.Zombie}, ignoretypes = {...}})
- `GetLiving(radius?)`: Returns the living.
- `GetNearest(radius?, filter?)`: Returns the nearest.
- `GetEntity(id)`: Returns the entity.
- `EntityInteract(entity)`: right-click interaction sent straight to the server, without aiming the camera or pressing a mouse button (e.g. opens a villager's trades). Returns true when the game accepted it.
- `Attack(entity)`: one hit, like a left click on it (same as entity:Attack()). entity = Entity or its Id. The server decides the damage (your weapon, charge, criticals); watch the cooldown with ItemService.GetAttackCharge().
- `GetTarget()`: the entity under the crosshair (mobs, players, items on the ground, XP orbs...), or nil.
- `ResetData(selector, dataType)`: undo what code changed. Returns how many entities were reset. EntityService.ResetData(entity, Enum.DataType.Hitbox)   ResetData("Monster", "Glow")   ResetData("All")
- `OnTarget` (event)

### Services.EventService

- `CancelEvent(event)`: stops the action. Call it in the handler, before it waits. False when the event cannot be cancelled (Sneak, Sprint) or already happened.
- `UnCancelEvent(event)`: in the handler it takes the cancel back. Later (after wait) it lets the cancelled action happen now: the attack hits, the block starts breaking, the menu opens or closes, the message is sent... Returns true when the action ran. The last 256 cancelled events can be let through.
- `IsCancelled(ev)`: IsCancelled(event)
- `CreateEvent(type, fields?)`: an event of Enum.Events.X (or your own name) that you fire with FireEvent. fields: {Entity = e, Block = b, Message = "hi", ...}. Firing an Enum.Events event that nobody cancels also does the action (Attack hits the entity, Chat sends the message, Jump jumps...).
- `FireEvent(event)`: runs this script's handlers (OnX and OnAnyEvent); when nobody cancels, a game event does its action. Returns true when it went through.
- `Connect(type, fn)`: fn(data, event) for that event type (Enum.Events.X or your own name).
- `GetEventTypes()`: every Enum.Events item.
- `OnAnyEvent` (event): OnAnyEvent(data, event): every event (also the ones you make). print(event, event == Enum.Events.Break)
- `OnAttack` (event): OnAttack(entity, event): you hit an entity (left click or code from another script). Cancel = no hit.
- `OnBreak` (event): OnBreak(block, event): you start breaking a block (once per block while you hold). Cancel = it is not mined.
- `OnPlace` (event): OnPlace(block, event): right click on a block while holding a block. block = where it would go, event.Against = the clicked block.
- `OnInteract` (event): OnInteract(block, event): right click on a block (chest, door, lever...) without a block in hand.
- `OnInteractEntity` (event): OnInteractEntity(entity, event): right click on an entity (villager, boat, horse...).
- `OnUseItem` (event): OnUseItem(item, event): right click with an item in the air (eat, throw, draw a bow...).
- `OnClick` (event): OnClick(target, event): a mouse click in the world, before attack / break / use. target = Entity, Block or nil; event.Button = "Left" / "Right" / "Middle". Cancelling a left click also stops holding it.
- `OnInventoryOpen` (event): OnInventoryOpen(inventory, event): a menu with slots opens. inventory = {Title, Type ("inventory", "creative", "generic_9x3", "furnace"...), Size, ContainerId, IsPlayerInventory}.
- `OnInventoryClose` (event): OnInventoryClose(inventory, event): the menu closes (ESC / E, the server or code). Cancel = it stays open.
- `OnInventoryClick` (event): OnInventoryClick(slot, event): a slot click in a menu. event.Button, event.Action ("pickup", "quick_move", "swap", "throw"...).
- `OnScreenOpen` (event): OnScreenOpen(screen, event): any other screen opens (Chat, Pause, Death...). screen = its name.
- `OnChat` (event): OnChat(message, event): a chat message you send. Cancel = it is not sent.
- `OnCommand` (event): OnCommand(command, event): a /command you send (without the "/").
- `OnChatMessage` (event): OnChatMessage(message, event): a chat message from the server or a player (event.Sender). Cancel = hidden.
- `OnDrop` (event): OnDrop(item, event): you drop the held item (Q). event.All = the whole stack.
- `OnSlotChange` (event): OnSlotChange(slot, event): the selected hotbar slot changes (1-9). event.From = the old slot.
- `OnSwapHands` (event): OnSwapHands(item, event): F swaps the hands.
- `OnJump` (event): OnJump(position, event): you jump. Cancel = no jump.
- `OnSneak` (event): OnSneak(on, event): you start (true) or stop (false) sneaking. Cannot be cancelled.
- `OnSprint` (event): OnSprint(on, event): you start or stop sprinting. Cannot be cancelled.
- `OnDamage` (event): OnDamage(amount, event): your health goes down. event.Health = the new health. Cancelling only skips the health packet (the server still hurt you).
- `OnVelocity` (event): OnVelocity(velocity, event): the server pushes you (knockback). Cancel = no knockback.
- `OnExplosion` (event): OnExplosion(position, event): an explosion; event.Velocity = its push on you. Cancel = no push.
- `OnTeleport` (event): OnTeleport(position, event): the server moves you (teleport, rubber band).
- `OnDeath` (event): OnDeath(message, event): you died. Cancel = no death screen.
- `OnRespawn` (event): OnRespawn(position, event): you press Respawn.

### Services.FileService

- `ReadFile(path)`: Read file.
- `WriteFile(path, text)`: Write file.
- `AppendFile(path, text)`: Append file.
- `Exists(path)`: Exists.
- `IsFolder(path)`: true when it is folder.
- `ListFiles(folder?, recursive?)`: {Name, Path, IsFolder, Size, Modified}
- `MakeFolder(path)`: Make folder.
- `Delete(path)`: Delete.
- `Move(from, to)`: Move.
- `ReadJSON(path, default)`: the decoded value, or default when the file is missing or broken.
- `WriteJSON(path, value)`: Write json.
- `LoadConfig(name, defaults)`: workspace/name.json, with every missing key taken from defaults.
- `SaveConfig(name, t)`: Save config.
- `GetFolder()`: Returns the folder.

### Services.FishService

- `GetHook()`: nil without a cast rod, otherwise {Position, InWater, Biting, Hooked}.
- `IsBiting()`: true when it is biting.
- `OnBite` (event)
- `OnCatch` (event)

### Services.GameService

- `IsInGame()`: true when it is in game.
- `IsInMenu(id?)`: a menu is open (any, or that one). In game with no menu open this is false.
- `CurrentMenuId()`: Current menu id.
- `CurrentMenuName()`: Current menu name.
- `CurrentMenuTitle()`: the title the menu shows (e.g. a chest's custom name).
- `CurrentMenuClass()`: Current menu class.
- `GetMenuName(id)`: Returns the menu name.
- `GetMenuIds()`: {main_menu = "Main menu", ...}: every id with a fixed name.
- `GetServer()`: {InGame, Singleplayer, Address, Name, Dimension, Players}
- `ResetGame()`: undoes what code changed (player mods, hitboxes, glow, xray, packet blocks...). The Reset button does this too.
- `CloseMenu()`: closes the open menu (pause, chest, inventory...). Returns true if one was open.
- `AcceptResourcePack()`: clicks "Yes" on the server's resource pack question (the game downloads and loads it). AcceptResourcePack(false): tells the server the pack was accepted and loaded, without downloading it. Returns true when there was a pack to accept.
- `GetResourcePackRequests()`: packs the server asked for that got no answer yet: {{Url, Hash, Required, Id}, ...}
- `OnMenuChange` (event)
- `OnResourcePackRequest` (event): OnResourcePackRequest:Connect(function(url, required, id) end): the server asks to use a resource pack.
- `OnResourcePackAcceptSuccess` (event): OnResourcePackAcceptSuccess:Connect(function(url, id) end): the client told the server the pack loaded fine.
- `OnGameJoin` (event)
- `OnGameLeave` (event)
- `Leave()`: GameService: joining and leaving worlds and servers. Leave(): leaves the world or server (to the main menu). Returns false when you are not in one.
- `Connect(ip, port?)`: joins a server ("play.example.com", 25565 or "play.example.com:25565"). Leaves the current world first. Returns true when the connection started.
- `Reconnect()`: leaves and joins the last server again.
- `GetWorlds()`: the singleplayer world folder names. JoinWorld(folder): opens one (leaves the current world first).
- `JoinWorld(name)`: Join world.
- `GetAddress()`: the server address ("" in singleplayer). IsSingleplayer(): true in your own world.
- `IsSingleplayer()`: true when it is singleplayer.
- `Quit()`: closes Minecraft like the Quit Game button.
- `Title` (functions below)
- `Title.Get()`: Title.Get(): the window title now, e.g. "Minecraft* 26.3 - Multiplayer (3rd-party Server)".
- `Title.Set(text)`: Title.Set(text): a new window title (until Title.Reset() or a restart).
- `Title.Reset()`: Title.Reset(): Minecraft's own title again.
- `Window` (functions below)
- `Window.GetSize()`: GetSize() -> {Width, Height} (also X, Y); GetPixelSize() -> the drawing size in pixels.
- `Window.GetPixelSize()`
- `Window.SetSize(width, height)`: SetSize(width, height) or SetSize({X = w, Y = h}): at least 320 x 240.
- `Window.GetPosition()`: GetPosition() -> {X, Y} (the top left corner). SetPosition(x, y) or SetPosition({X = x, Y = y}).
- `Window.SetPosition(x, y)`: SetPosition(x, y) or SetPosition({X = x, Y = y}): moves the window.
- `Window.Maximize()`: Maximize(), Minimize(), Restore(): like the window buttons.
- `Window.Minimize()`
- `Window.Restore()`
- `Window.Focus()`: Focus(): brings the window to the front.
- `Window.IsFocused()`
- `Window.IsFullscreen()`: IsFullscreen(): true in fullscreen (F11).
- `Window.SetFullscreen(on)`: SetFullscreen(on?): no argument = on.
- `Window.GetInfo()`: GetInfo() -> {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}

### Services.GhostService

- `SpawnItem(opts?, item, count?, name?)`: Spawn item.
- `SpawnBlock(opts?, b, c, block?)`: Spawn block.
- `SpawnEntity(opts)`: Spawn entity.
- `SpawnInventory(opts?)`: SpawnInventory({slots = {[1] = Enum.Items.Diamond, [9] = "Diamond Sword"}, title = "Shop", rows = 3})
- `Clear()`: Clears it.
- `SetGamemode(Enum.Gamemode.Creative)`: only your client switches (creative inventory, flying); the server keeps the real one.
- `SetName(name?)`: SetName("Steve"): your name as only you see it (above your head in F5, Tab list).
- `ResetName()`: Resets name.

### Services.HookService

- `HookPacket(name?, fn, direction?)`: name = a packet name ("move_player_pos", "punch", "set_health"), a class ("ServerboundUseItemPacket"), part of a name ("move"), or nil for every packet. direction = Enum.PacketDirection or "out" / "in" (default both). Returns a hook: hook:Unhook(), hook:SetEnabled(on), hook.Count, hook.Cancelled.
- `UnhookPacket(hook or name)`: removes that hook, or every hook of that packet name.
- `UnhookAll()`: removes every hook of this script.
- `GetHooks()`: this script's packet hooks.

### Services.HttpService

- `HttpGet(url)`: HttpGet(url) -> body text. Errors when the request fails or the status is not 2xx. Waits for the answer.
- `GetAsync(url)`: Returns the async.
- `Get(url)`: Get(url) -> {Success, StatusCode, StatusMessage, Body, Headers}. Never errors.
- `RequestAsync(opts)`: RequestAsync({Url, Method = "POST", Body = text or table (sent as JSON), Headers = {...}}) -> {Success, StatusCode, StatusMessage, Body, Headers}. Methods: GET, POST, PUT, PATCH, DELETE, HEAD.
- `PostAsync(url, data, contentType?, headers?)`: PostAsync(url, data, contentType?, headers?) -> the answer body. data: text, or a table (sent as JSON). Errors when the request fails or the status is not 2xx.
- `Post(url, data, headers)`: Post(url, data, headers?) -> {Success, StatusCode, StatusMessage, Body, Headers}. Never errors.
- `PostJson(url, t)`: PostJson(url, table) -> the answer decoded from JSON (or nil when it is empty).
- `SendWebhook(url, message)`: sends a Discord webhook. message = text, or a table like {content = "hi", username = "Bot", embeds = {{title = "T", description = "D", color = 0x3DDC84}}}. Returns true, or false and the error. Discord allows about 5 messages per 2 seconds per webhook.
- `HttpGetJson(url)`: HttpGetJson(url) -> decoded table
- `HttpGetAsync(url, callback?)`: HttpGetAsync(url, callback(ok, bodyOrError)) runs in the background and returns at once.
- `JSONEncode(v)`: Jsonencode.
- `JSONDecode(s)`: Jsondecode.
- `UrlEncode(s)`: Url encode.
- `GenerateGUID(braces)`: Generate guid.

### Services.HudService

- `SetText(id, text, x?, y?, color)`: Sets the text.
- `Remove(id)`: Removes it.
- `Clear()`: Clears it.

### Services.InstanceService

- `Create(class, parent?)`: a new UI object. A gui (LocalGui, MinecraftGui, WorldGui) is shown right away (its Parent is game.UserInterface); set Parent = nil to hide it. Elements go inside a gui or another element.
- `GetClasses()`: the class names Create accepts.
- `IsInstance(v)`: true for objects made by Create.

### Services.InventoryService

- `Open()`: Opens it.
- `Close(opts)`: Close({nopackets = true}) closes only on the client; the server still thinks the container is open.
- `CloseInventory(opts)`: Closes inventory.
- `IsOpen()`: true when it is open.
- `GetContainer()`: Returns the container.
- `GetItems()`: Returns the items.
- `GetContainerItems()`: Returns the container items.
- `Find(q)`: Finds  (nil when there is none).
- `Click(slot, button?, mode)`: Click.
- `ClickSlot(slot, button?, shift?)`: ClickSlot(slot, Enum.UserInputType.MouseButton1 / 2, shift): clicks a slot of the open chest, furnace, etc. like the mouse. Slot numbers are the yellow ones from the debug option (1 = first slot of the container).
- `ShiftClickSlot(slot)`: Shift click slot.
- `GetContainerSlot(playerSlot)`: Player slot (1-9 hotbar, 10-36 backpack, ...) -> its number in the open container, so you can click your own items too.
- `ClickPlayerSlot(playerSlot, button, shift)`: Click player slot.
- `QuickMove(slot)`: Quick move.
- `Drop(slot, all?)`: Drop.
- `Swap(slot, hotbar?)`: Swap.
- `Move(from, to)`: Move.
- `MoveToHotbar(slot, hotbar?)`: Player inventory helper: swaps a backpack slot (10-36) into a hotbar slot (1-9).
- `MoveItem(from, to, count)`: Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet..head), 41 offhand. These work with no menu open (inventory clicks are packets) and with a chest open. An item object works as a slot too. MoveItem(from, to, count?): moves the stack (or count items) to another slot; a different item there swaps places. Returns how many items moved.
- `SwapSlots(a, b)`: two slots trade places.
- `ToOffhand(slot or item)`: puts that item in the offhand (the offhand item goes to its slot).
- `FromOffhand(slot?)`: takes the offhand item out into that slot (default: the first empty backpack or hotbar slot).
- `CountItem(q)`: Count item.
- `GetInventory()`: every non-empty slot as {Name, Id, Slot, Count, IsDurable, Durability, MaxDurability, Unbreakable}. Durability is -1 for items that do not wear out and for unbreakable ones.
- `InventoryMove(x, y)`: InventoryMove({from, to}) or InventoryMove(from, to): moves between player slots without opening the inventory.
- `SelectSlot(slot)`: Select slot.
- `GetSelectedSlot()`: Returns the selected slot.
- `EquipItem(q, hotbarSlot)`: finds an item, moves it to the hotbar if needed and selects it.
- `SlotClick(slot, clickType)`: InventoryService.SlotClick(slot, clickType?): clicks a slot of the open menu (chest, furnace, your inventory...). clickType: Enum.InventoryClickType.M1 (default), M2, ShiftM1, ShiftM2, Middle, Drop, DropAll, DoubleClick, Key1-Key9 (swap with that hotbar slot), Offhand; or its name as a string ("ShiftM1"). slot -1 = outside the window.
- `GetFreeSlots()`: the empty slot numbers of the hotbar and backpack (1-36).
- `GetFreeSlotCount()`: Returns the free slot count.
- `IsFull()`: no empty slot in the hotbar and backpack.
- `GetHotbar()`: items of slots 1-9 (empty slots are items with Empty = true).
- `GetBackpack()`: items of slots 10-36.
- `GetArmor()`: {Head, Chest, Legs, Feet}; a missing piece is nil.
- `GetOffhand()`: Returns the offhand.
- `FindAll(q)`: every stack that matches (same queries as ItemService.FindItem).
- `GetSummary()`: {[Key] = {Id, Name, Count}} with every kind of item you carry and its total count.
- `GetDamagedItems(percent)`: InventoryService.GetDamagedItems(percent?): every item at or under percent durability (default 100 = any wear), the most worn first. Armor and the offhand count too.

### Services.ItemService

- `GetItems()`: Returns the items.
- `WriteBook(pages, title?)`: writes the book and quill in your hand ({"page 1", "page 2", ...}, up to 100 pages of 1024 characters). With a title (up to 32 characters) the book is signed. Returns the number of pages.
- `GetItem(slot)`: Returns the item.
- `GetHeldItem()`: Returns the held item.
- `FindItem(q)`: Finds item (nil when there is none).
- `FindItems(q)`: Finds items (nil when there is none).
- `CountItem(q)`: Count item.
- `HasItem(q)`: true when it has item.
- `SelectSlot(slot)`: Select slot.
- `GetSelectedSlot()`: Returns the selected slot.
- `SelectItem(q?)`: Puts the item in the hand: selects it on the hotbar, or swaps it from the backpack into the current slot.
- `Interact(q?, hand?)`: Packets, not mouse clicks: these work with a menu open too. q (optional) first puts that item in the hand. Interact = use (the targeted entity, then the targeted block, then the item: cast the rod, throw, place). Returns what was used: "entity", "block", "item" or "none" (false when q was not found).
- `UseItem(q, hand)`: only the item itself (never the block or entity in front of you).
- `Hit(q?)`: Hit = attack the targeted entity, start breaking the targeted block, or swing. Returns "entity", "block" or "none".
- `InteractStart(q?, hand?)`: InteractStart: starts using the item (eat, drink, draw a bow, charge a trident, block with a shield) and keeps using it until InteractStop, even with a menu open.
- `InteractStop()`: Interact stop.
- `Swing(hand?)`: Swing.
- `UseOffhand()`: Use offhand.
- `StopUsing()`: Stops using.
- `IsUsing()`: true when it is using.
- `GetAttackCharge()`: Returns the attack charge.
- `GetCooldown(slot?)`: Returns the cooldown.
- `DropItem(all)`: Drop item.
- `SwapHands()`: Swap hands.
- `GetMiningSpeed(item or slot, block)`: how fast that item breaks the block (1 = hand). Second value: whether it drops.
- `CanHarvest(item or slot, block)`: true when breaking the block with that item drops it.
- `OnItemAmountChange` (event)
- `GetItemData(slot?)`: {Id, Count, Name, Lore, Enchantments = {{Id, Level}}, Damage, MaxDamage, Unbreakable, Glint, Components = {["minecraft:x"] = "value"}, Give = "/give syntax"}. slot: 1-41, default the held item.
- `EditItem(slot?, changes)`: EditItem(changes) or EditItem(slot, changes): changes Name, Lore, Enchantments ({Sharpness = 5} or {{Id = "sharpness", Level = 5}}), StoredEnchantments (books), Count, Damage, Unbreakable, Glint (true / false / "default"), Id (another item, keeping the data), Components ({["minecraft:max_stack_size"] = "64"}). Returns "creative" or "singleplayer" (where it was applied).
- `GiveItem(give, slot)`: GiveItem('diamond_sword[enchantments={sharpness:5}] 1', slot?): an item from /give syntax (needs creative or singleplayer).
- `GetEnchantmentList()`: every enchantment id ("minecraft:sharpness", ...).
- `CanEditItems()`: true, "creative" / "singleplayer", or false and why.
- `GetNbt(item?, asTable?)`: the item's NBT (item = slot number or item object; nothing = the held item). GetNbt() -> '{count:1,id:"minecraft:diamond_sword",components:{...}}'; GetNbt(1, true) -> a table.
- `GetNbtTable(item?)`: the same as GetNbt(item, true).
- `SetNbt(item, nbt)`: replaces the item in that slot (text or table, like GetNbt gives). Creative mode only. Returns true, or false and why. Example: change the name with components = {["minecraft:custom_name"] = "Hi"}.
- `ToSnbt(table)`: a table as SNBT text. IsValidNbt(text): true when it is a valid item (id, count), else false, error.
- `IsValidNbt(text)`: true when it is valid nbt.
- `GetDurability(slot)`: ItemService.GetDurability(slot?): left, max, percent of the item in a slot (the held item when nil).

### Services.JavaService

- `ExecuteJavaCode(code, ...)`: compiles (once) and runs the code now. Extra arguments arrive in args[0], args[1]...
- `Compile(code)`: returns a Lua function that runs the compiled code: local f = Compile(src); f(1, 2)
- `IsAvailable()`: false when the game runs on a Java without a compiler.

### Services.Luancher

- `DisableMenuOpening()`: the Luancher keys (F9 console, scripts panel) and the game's keys open no menus, for example while your UI has a text box. Your own code can still open menus. Turns on again when the script ends.
- `EnableMenuOpening()`: Enable menu opening.
- `IsMenuOpeningEnabled()`: false while any script turned menu opening off.
- `ShowLogsInChat(on?)`: every console line (print, warn, errors) is also shown in the chat. No argument = on.
- `IsShowingLogsInChat()`: true when it is showing logs in chat.
- `GetVersion()`: the MLua engine version, same as Luancher.MLua.Version.
- `OnMenuOpen` (event): OnMenuOpen(): the Luancher scripts panel opened.
- `OnConsoleOpen` (event): OnConsoleOpen(): the F9 console opened.
- `OnConsoleLog` (event): OnConsoleLog(message, type, source): a console line; type is "print", "warn" or "error", source the script name.
- `MLua` (functions below)
- `MLua.Run(code, ...)`: MLua.Run(code, ...): runs Lua code from a string and returns what it returns (like loadstring(code)(...)). A syntax error or an error in the code stops your script with that error; wrap it in pcall to catch it.
- `MLua.Load(code)`: MLua.Load(code): compiles the code to a function without running it (nil, error on a syntax error).

### Services.MinecraftSettings

- `Set(name, value)`: Sets the .
- `Get(name)`: Returns the value.
- `List()`: List.

### Services.ModService

- `GetMods()`: every mod in this instance (Fabric, Minecraft and Java count too): {Id, Name, Version, Description, Authors}.
- `GetMod(id)`: Returns the mod.
- `IsLoaded(id)`: true when it is loaded.
- `GetClass(name)`: GetClass("full.class.Name"): the class, to call static methods (Cls:method()) and read static fields (Cls:Get("X")).
- `Call(cls, method, ...)`: Call("full.class.Name", "staticMethod", args...): calls a static method.
- `New(cls, ...)`: New("full.class.Name", args...): makes a new object.
- `Get(cls, field)`: Get / Set a static field: Get("full.class.Name", "FIELD").
- `Set(cls, field, value)`: Sets the .
- `GetEntrypoints(key?)`: GetEntrypoints("client"): the objects mods registered for a Fabric entrypoint ("main", "client", "modmenu"...): {Mod = "modid", Object = proxy}.

### Services.NotificationService

- `Notify(opts?, text?, duration?, color?)`: Notify.

### Services.PacketService

- `Send(p?, ...)`: Sends it.
- `Block(packetId, Enum.PacketDirection.Outgoing)`: drops matching packets until Unblock or the script stops.
- `Unblock(p, dir?)`: Unblock.
- `StopListening()`: Stops listening.
- `StartCapture()`: Packet spy (like a remote spy): every packet is kept while capturing, with all its fields. StartCapture() / StopCapture() (what was captured stays readable until the script ends or ClearCapture()); GetPackets({name = "move", direction = "out", since = id, limit = 200}) returns {Id, Direction, Name, Class, Time, Blocked} (oldest first).
- `StopCapture()`: Stops capture.
- `ClearCapture()`: Clears capture.
- `GetPackets(o?)`: Returns the packets.
- `GetFields(packet or id)`: every field of the packet ({x = 1.5, onGround = true, ...}); vectors are Vector3.
- `GetFieldTypes(nameOrClass)`: Returns the field types.
- `ToString(p)`: To string.
- `Resend(p, changes?)`: Resend(packet, {field = value}): sends an outgoing packet again (optionally changed); for an incoming packet the game handles it again, as if the server had sent it once more.
- `Modify(p, changes?)`: Modify(packet, {field = value}): a changed copy (not sent). Returns it like GetPackets entries.
- `Process(packet)`: lets the game handle an incoming packet again.
- `Create(nameOrClass, fields?, dir)`: Create("ServerboundSetCarriedItemPacket" or "set_carried_item", {slot = 0}): builds a packet (not sent; send it with Resend).
- `GetKnownPackets()`: "name=Class" of every packet seen since the game started.
- `ToCode(packet)`: Lua code that builds and sends this packet again.
- `PacketSent` (event)
- `PacketReceived` (event)

### Services.PlayerService

- `LookAt(target, seconds?, speed?)`: the player (head, body, walking) turns to target, the camera does not move. Same as CameraService.SilentLookAt. ClearLook() ends it.
- `ClearLook()`: Clears look.
- `SetSpeed(mult)`: Sets the speed.
- `GetSpeed()`: Returns the speed.
- `ResetSpeed()`: Resets speed.
- `SetFly(on)`: true / number turns it on, false / nil turns it off
- `IsFlying()`: true when it is flying.
- `SetFlySpeed(mult)`: Sets the fly speed.
- `SetNoFall(on)`: true / number turns it on, false / nil turns it off
- `SetCriticals(on)`: SetCriticals(true): every attack packet you send (clicks, KillAura, Entity:Attack) is preceded by two tiny position packets, so the server counts the hit as a critical while you stand on the ground.
- `SetAutoSprint(on)`: true / number turns it on, false / nil turns it off
- `SetFastPlace(on)`: SetFastPlace(true): holding right click places blocks / uses items every tick, without the normal 4-tick wait.
- `SetKnockback(h, v)`: scales the knockback the server gives you (hits, explosions). 0, 0 = none, nil = normal.
- `SetNoSlow(on)`: SetNoSlow(true): eating, bows, shields, soul sand, honey, cobwebs and berry bushes do not slow you down.
- `SetSlippy(0.98)`: every block is that slippery (ice 0.98, blue ice 0.989, normal 0.6). nil = normal.
- `GetVehicle()`: what you ride {Id, Type, Position, Velocity, OnGround, Yaw}, or nil.
- `SetVehicleVelocity(Vector3)`: moves what you ride (boats, horses, pigs, minecarts). Returns false when you ride nothing.
- `SetJesus(on)`: SetJesus(true): walk on water and lava (sneak to go in).
- `SetTimer(2)`: the game ticks for you faster (2 = twice as fast, 0.5 = slower). nil or 1 = normal.
- `SetStepHeight(h?)`: Sets the step height.
- `SetJumpPower(p?)`: Sets the jump power.
- `SetGravity(g?)`: Sets the gravity.
- `SetReach(r?)`: Sets the reach.
- `SetSafeFallDistance(d?)`: Sets the safe fall distance.
- `GetMods()`: Returns the mods.
- `ResetAll()`: Resets all.
- `Info()`: Info.
- `GetName()`: Returns the name.
- `GetPosition()`: Returns the position.
- `GetBlockPosition()`: Returns the block position.
- `GetVelocity()`: Returns the velocity.
- `SetVelocity(pos or x, y, z)`: Sets the velocity.
- `AddVelocity(pos or x, y, z)`: Adds velocity.
- `Jump(force)`: Jump.
- `Sprint(on)`: Sprint.
- `Sneak(on)`: Sneak.
- `Walk(direction?, seconds?)`: Walk.
- `StopMoving()`: Stops moving.
- `GetHealth()`: Returns the health.
- `GetMaxHealth()`: Returns the max health.
- `GetHunger()`: Returns the hunger.
- `GetSaturation()`: Returns the saturation.
- `GetArmor()`: Returns the armor.
- `GetXP()`: Returns the xp.
- `GetGamemode()`: Returns the gamemode.
- `IsOnGround()`: true when it is on ground.
- `IsInAir()`: In the air: not on the ground, not swimming, not climbing, not flying.
- `GetFallDistance()`: Returns the fall distance.
- `IsInWater()`: true when it is in water.
- `IsInLava()`: true when it is in lava.
- `IsClimbing()`: true when it is climbing.
- `IsSwimming()`: true when it is swimming.
- `CritPossible()`: a hit right now would be a critical hit (the same checks as Minecraft): falling, not on the ground, not climbing, not in water, not blind, not riding, not sprinting, attack charged > 90%.
- `GetCritState()`: the raw data a crit decision needs, so code can do its own math: {Fall, VelocityY, OnGround, InWater, InLava, Climbing, InWeb, Levitation, Flying, Gliding, Riding, Blind, Sprinting, Charge, JumpDown}
- `MacePossible()`: holding a mace and falling far enough for a smash attack (more than 1.5 blocks, not on elytra).
- `GetEffects()`: Returns the effects.
- `HasEffect(effect)`: true when it has effect.
- `AddClientEffect(effect, seconds?, level?)`: Adds client effect.
- `RemoveClientEffect(effect)`: Removes client effect.
- `Respawn()`: Respawn.
- `RunCommand(cmd)`: Run command.
- `InGame()`: In game.
- `SetSpeedMode(Enum.SpeedMode.Velocity, 2)`: Attribute, Velocity, CFrame, Effect or Strafe. nil turns it off.
- `SetFlyMode(Enum.FlyMode.CFrame, 1)`: Creative, Velocity, CFrame, Glide or Jetpack. nil turns it off.
- `GetMovementModes()`: Returns the movement modes.
- `ResetMovement()`: Resets movement.
- `GetHealthStats()`: PlayerService: health stats in one call, plus a few shortcuts.
- `GetAbsorption()`: Returns the absorption.
- `GetFood()`: Returns the food.
- `IsHungry(below)`: true when it is hungry.
- `GetTarget()`: PlayerService.GetTarget(): what you look at: the entity under the crosshair, else the block, else nil.
- `GetTargetEntity()`: Returns the target entity.
- `GetTargetBlock()`: Returns the target block.
- `Click(button?)`: a real mouse click: "Left" (default; attack or start mining), "Right" (use / place), "Middle" (pick block).
- `IsMouseButtonDown(button?)`: see UserInputService.IsMouseButtonDown.
- `LeftClick()`: Left click.
- `RightClick()`: Right click.
- `MiddleClick()`: Middle click.
- `Attack(entity?)`: hits that entity, or the one under the crosshair. Returns true when something was hit.
- `Interact(entity?)`: right click on that entity, or on what is under the crosshair (entity or block).
- `UseItem()`: uses the held item (eat, throw, shoot...), like a right click into the air.
- `OnClick` (event): The player's events, the same signals as Services.EventService.On* (handlers get (thing, event)).
- `OnInteract` (event)
- `OnInteractEntity` (event)
- `OnAttack` (event)
- `OnBreak` (event)
- `OnPlace` (event)
- `OnUseItem` (event)
- `OnJump` (event)
- `OnDrop` (event)
- `OnSlotChange` (event)
- `OnSwapHands` (event)
- `OnDamage` (event)
- `OnDeath` (event)
- `OnRespawn` (event)
- `OnSneak` (event)
- `OnSprint` (event)
- `OnVelocity` (event)
- `OnTeleport` (event)

### Services.Players

- `GetPlayers()`: Returns the players.
- `GetPlayer(name)`: Returns the player.
- `GetNearestPlayer(radius?)`: Returns the nearest player.
- `PlayerAdded` (event)
- `PlayerRemoving` (event)

### Services.RenderService

- `SetFullbright(on)`: Sets the fullbright.
- `SetItemPhysics(true)`: items on the ground lie flat and stop bobbing and spinning.
- `GetBlocks(block?, limit, fromCamera?)`: GetBlocks(block or {blocks}, limit?, fromCamera?): those blocks in every loaded chunk (all the game can draw, the whole render distance), nearest to the camera first (also in freecam). fromCamera = false: nearest to the player first. for _, b in ipairs(Services.RenderService.GetBlocks({"diamond_ore", "deepslate_diamond_ore"})) do b:Highlight() end
- `GetEntities(limit?, fromCamera?)`: every entity your game knows and can draw (not only near you), nearest first.
- `SetNoRender(what, on?)`: SetNoRender("Fire", true) or SetNoRender({Fire = true, Pumpkin = true, ...}): hides screen effects. Parts: Fire, Water (overlays), Totem (animation), Pumpkin (also powder snow), Vignette, Portal, Nausea.
- `Highlight(obj, color)`: Highlight.
- `Unhighlight(obj)`: Unhighlight.
- `ClearHighlights()`: Clears highlights.
- `SetFov(f)`: Sets the fov.
- `SetPerspective(p)`: Sets the perspective.
- `SetXray(on?, opts?)`: SetXray(true, {blocks = {Enum.Blocks.Diamond_Ore, ...}, transparency = 1}): every other block becomes see-through (keeps its texture and collision at transparency below 1). SetXray(false) turns it off.
- `IsXray()`: true when it is xray.
- `DrawLine(from, to)`: a 3D line drawn every frame (follows moving entities without lag). from / to: Vector3, an entity, a block, or "camera" (the tracer start). Returns a drawing: line.Color = Color3.new(1, 0, 0)  line.Transparency = 0.3  line.Thickness = 2  line.Visible = false line.From = ... / line.To = ...  line:Remove()
- `DrawBox(target, props)`: a box around an entity or a block, or at a Vector3 with props.Size. Box fields: Color, Transparency, FillTransparency (1 = no fill), Thickness, Visible, AlwaysOnTop, Size, MaxDistance.
- `ClearDrawings()`: Clears drawings.
- `GetDrawingCount()`: Returns the drawing count.
- `SetLogo(on)`: Sets the logo.
- `IsLogoShown()`: true when it is logo shown.
- `SetThemeColor(c)`: SetThemeColor(Color3 or "#RRGGBB"): the Luancher theme colour in game (menus, logo, notifications, new Lua UI). The launcher calls it by itself when you pick another theme. Saved: it stays after a restart.
- `GetThemeColor()`: the theme colour as a Color3 (use it to give your own UI the launcher's colour).

### Services.RunService

- `Delay(seconds, fn, ...)`: Delay.
- `Spawn(fn, ...)`: Spawn.
- `Wait(seconds)`: Wait.
- `GetTick()`: Returns the tick.
- `IsInGame()`: true when it is in game.
- `Heartbeat` (event)
- `Stepped` (event)
- `RenderStepped` (event)
- `WorldJoined` (event)
- `WorldLeft` (event)

### Services.ScoreboardService

- `GetObjectives()`: {Name, DisplayName, Criteria, RenderType, Slots = {"sidebar", "list", ...}} for every objective.
- `GetObjective(name)`: Returns the objective.
- `GetDisplayed(slot)`: the objective name shown in "sidebar", "list" (Tab) or "below_name", or nil.
- `GetScores(objective)`: {Owner, Text, Score, ScoreText, Hidden} for every entry, highest score first.
- `GetScore(player, objective)`: the number, or nil. player = a name or an entity.
- `GetTeams()`: {Name, DisplayName, Prefix, Suffix, Color, Players = {names}} for every team.
- `GetTeam(player)`: the team of a player (a name or an entity), or nil.
- `IsTeammate(player)`: true when the player is in your team.

### Services.ServerService

- `GetInfo()`: {Address, Name, Singleplayer, Connected, Ping, Players, Brand, LastAddress}
- `GetAddress()`: Returns the address.
- `GetPing()`: Returns the ping.
- `IsSingleplayer()`: true when it is singleplayer.
- `GetPlayers()`: the tab list {Name, UUID, Ping, Gamemode, DisplayName}, also players far away.
- `IsOnline(name)`: true when it is online.
- `Disconnect()`: leaves the world or server (next tick). Connect("play.example.com"): joins a server from the menu.
- `Connect(address)`: Connect.
- `Reconnect()`: joins the last server again (after Disconnect or a kick).

### Services.SidebarService

- `Get()`: the sidebar as shown: {Title, Objective, Local, Lines = {{Text, Score, ScoreText, Owner}, ...}, Text = {line strings}} top line first, or nil when there is no sidebar.
- `GetTitle()`: Returns the title.
- `GetLines()`: the line texts, top first ({} when there is no sidebar).
- `Find(text)`: the first line containing text (plain find), or nil.
- `Set(title, lines)`: shows your own sidebar (client side, only you see it). lines = list of strings, top first, max 15.
- `Clear()`: removes your own sidebar and brings back the server's one.
- `SetVisible(on)`: Sets the visible.
- `IsVisible()`: true when it is visible.
- `OnChange` (event)

### Services.SoundService

- `Play(sound, volume?, pitch?)`: Plays it.
- `PlayClick()`: Plays click.
- `PlayLevelUp()`: Plays level up.

### Services.StorageService

- `Set(key, value?)`: Sets the .
- `Get(key, default)`: Returns the value.
- `Delete(key)`: Delete.
- `Keys()`: Keys.

### Services.SwarmService

- `Send(text, channel?)`: to every other game. channel (default "main") lets several swarms run apart.
- `GetId()`: this game's id in the swarm (changes every start).
- `OnMessage` (event)

### Services.TextureService

- `SetTexture(item, look)`: look = another item (Enum.Items.X or an id) or a picture (file "x.png" or a URL). Returns a rule: rule:Remove().
- `SetItemTexture(item, otherItem)`: the item looks like the other item everywhere.
- `SetItemImage(item, png)`: a PNG picture (file in the textures folder, a full path, or an http(s) URL).
- `GetImageStatus(png)`: GetImageStatus(png) -> "loading", "ready" or the error. WaitForImage(png, timeout?) waits until it is loaded.
- `WaitForImage(png, timeout?)`: Wait for image.
- `Remove(rule?)`: Remove(rule), Clear(): this script's rules (they also end with the script).
- `Clear()`: Clears it.
- `Count()`: Count.
- `GetFolder()`: the textures folder of this instance (made if missing).

### Services.TitleService

- `GetTitle()`: GetTitle(), GetSubtitle(): what is shown now ("" when nothing).
- `GetSubtitle()`: Returns the subtitle.
- `IsShowing()`: true when it is showing.
- `GetTimes()`: fadeIn, stay, fadeOut in seconds.
- `Show(title, subtitle?, stay?, fadeIn?, fadeOut?)`: client side, times in seconds (3, 0.5, 1 by default).
- `Clear()`: Clears it.
- `SetVisible(on)`: Sets the visible.
- `IsVisible()`: true when it is visible.
- `OnTitle` (event)

### Services.TweenService

- `Create(obj?, info, goals)`: Create.

### Services.UserInputService

- `IsKeyDown(key)`: true while the key is down, pressed by you or held by a script. key = Enum.KeyCode.W, "w", "space"...
- `IsMouseButtonDown(button?)`: true while that mouse button is down: pressed by you or held by a script (Press / Hold / Click). button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1 (default 1).
- `IsMouseButtonPressed(button?)`: like IsMouseButtonDown, but only your real mouse (scripts holding a button do not count).
- `IsLeftMouseDown()`: the same as IsMouseButtonDown(1).
- `IsRightMouseDown()`: the same as IsMouseButtonDown(2).
- `IsMiddleMouseDown()`: the same as IsMouseButtonDown(3).
- `GetMouseLocation()`: {X, Y} of the mouse in Lua UI pixels.
- `GetScreenSize()`: {X, Y}, the screen size in Lua UI pixels.
- `GetOpenScreen()`: the name of the open window ("InventoryScreen", "ChatScreen", "lua" for a Lua menu...) or nil.
- `CloseScreen()`: closes whatever window is open (chest, menu, chat). Minecraft keys (and simulated clicks) only act with no window open, unless SetMenuInput(true).
- `Click(input)`: a simulated tap, like a real key or mouse press: Minecraft key bindings react (attack, use, inventory...) and so do Luancher binds and IsKeyDown. input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g".
- `Press(input, seconds?)`: presses and lets go by itself after seconds (default one tap). Does not wait.
- `Hold(input)`: holds the key or button down until Release(input) or the end of the script.
- `Release(input)`: lets go of a held key or button.
- `ReleaseAll()`: lets go of everything this script holds.
- `SetMenuInput(true)`: every Minecraft key binding keeps working while a window is open (inventory, chests, chat, the Escape menu on a server), for simulated keys and buttons (Hold, Press, Click) and for PlayerService / ActionService movement: walking, jumping, sneaking, sprinting, attack and mining, use and place, drop, hotbar keys, swap hands. Your own clicks and typing still go to the window. Ends with the script; SetMenuInput(false) turns it off.
- `IsMenuInput()`: true while a script has SetMenuInput on.
- `SetMissDelay(false)`: a left click that hits nothing (air, too far) no longer blocks attacking and mining for half a second, so holding attack while the crosshair crosses gaps keeps mining at once. Ends with the script; SetMissDelay(true) brings the normal delay back. IsMissDelay(): false while a script has it off.
- `IsMissDelay()`: true when it is miss delay.
- `InputBegan` (event)
- `InputEnded` (event)

### Services.VersionService

VersionService: which Minecraft version and client brand servers see. Reset (End) puts back the real ones.

- `SetVersion(name?, protocol, pingOnly)`: SetVersion("1.21.1", protocol?, pingOnly?): servers see this version. The protocol number is looked up from the name (GetVersionList); give it for other versions. pingOnly = true changes only the server list ping, joining uses the real version. SetVersion(nil) puts back the real version. A server without ViaVersion refuses a version it does not run; a server with ViaVersion sends that version's packets, which this game cannot read for other versions, so joining with a fake version mostly fails.
- `GetVersion()`: {Name, Protocol, RealName, RealProtocol, Spoofed, PingOnly, Brand}
- `GetRealVersion()`: the real version name and protocol, e.g. "26.3", 775.
- `SetBrand(brand?)`: SetBrand("vanilla"): the client brand servers see (normally "fabric"). SetBrand(nil) puts back the real one.
- `GetBrand()`: the brand servers see now.
- `GetProtocol(name)`: GetProtocol("1.20.1"): the protocol number of a version (763), or nil.
- `GetVersionList()`: {["1.8.9"] = 47, ...} every version with a known protocol number.
- `ResetVersion()`: Reset(): the real version and brand again. ResetVersion(): the real version again (the brand stays). Reset(): the real version and the real brand.
- `Reset()`: Resets it.

### Services.VillagerService

- `FindVillagers(radius?, profession?)`: Finds villagers (nil when there is none).
- `GetNearest(radius, profession)`: Returns the nearest.
- `IsTrading()`: true when it is trading.
- `GetTrades()`: {Input = {{Enum.Items.Carrot, 22}, {Enum.Items.Air, 0}}, Output = {Enum.Items.Emerald, 1}, IsLocked = false, Price, BasePrice, PriceChange (+ = price up, - = price down), IsDiscounted, IsMarkedUp, Demand, SpecialPriceDiff, Uses, MaxUses, UsesLeft, Xp}
- `GetOffers()`: Returns the offers.
- `FindTrade(q)`: Finds trade (nil when there is none).
- `Trade(index or item, times)`: buys up to `times` times; returns how many trades succeeded.
- `Close(opts)`: Closes it.

### Services.WaypointService

- `Add(name, a?, b, c)`: Add("base", pos?) - pos defaults to where you stand.
- `Remove(name)`: Removes it.
- `Get(name)`: Returns the value.
- `GetAll()`: list of {Name, Position, Distance}, nearest first.
- `Show(name, color)`: Show(name, color) / Hide(name): highlights the waypoint block.
- `Hide(name)`: Hides it.

### Services.WorldService

--------------------------------------------------------------------------- WorldService: time, weather, dimension, biome and light.

- `GetExplosionDamage(pos, power?, entity?)`: the damage an explosion at pos does to the entity (default: you), worked out like the server: distance, blocks in the way, difficulty, armor, protection and resistance. power: end crystal 6 (default), respawn anchor and bed 5, TNT 4, creeper 3. For CrystalAura: place where it hurts the target, not you.
- `GetTime()`: Returns the time.
- `GetDay()`: Returns the day.
- `IsDay()`: true when it is day.
- `IsNight()`: true when it is night.
- `IsRaining()`: true when it is raining.
- `IsThundering()`: true when it is thundering.
- `GetDimension()`: Returns the dimension.
- `GetBiome(pos or x, y, z)`: Returns the biome.
- `GetLight(pos)`: light level 0-15 there (max of block and sky light), plus block light and sky light.
- `CanMobsSpawn(pos)`: block light 0 (mobs spawn in the dark since 1.18).

## Objects: fields and methods

Objects you get from services (a block, an entity, a face, an item...). Fields are read as `obj.Field`, methods are called as `obj:Method()`.

### BillboardMethods

- `obj:SetTarget(target, a, b)`
- `obj:Remove()`

### Bind

- `obj:Delete()`: bind:Delete(): removes it. bind:SetEnabled(on): pauses it (an active Hold / Toggle bind ends).
- `obj:SetEnabled(on)`
- `obj:IsActive()`: bind:IsActive(): true while a Hold bind is held or a Toggle bind is on.
- `obj:SetActive(on)`: bind:SetActive(on): switches a Toggle bind by code (runs bindstart / bindend).
- `obj:Trigger()`: bind:Trigger(): runs bindstart now, as if the key was pressed.
- `obj:SetKey(key)`: bind:SetKey(key): moves the bind to another key or mouse button.

### Block

- `block.X` (number): block coordinates (also .Y and .Z, whole numbers).
- `block.Position` (Vector3): the block corner (X, Y, Z). The center is Position + Vector3.new(0.5, 0.5, 0.5).
- `block.Id` (string): "minecraft:stone".
- `block.Name` (string): the name shown in game ("Stone").
- `block.Air` (boolean): true for air.
- `block.Hardness` (number): how long it takes to mine (-1 = unbreakable).
- `block.Tool` (string): the tool that mines it fastest ("pickaxe", "axe", "shovel", "hoe" or "none").
- `block.ToolTier` (string): the lowest tier that drops it ("wood", "stone", "iron", "diamond").
- `block.RequiresTool` (boolean): true when it drops nothing without the right tool.
- `block.Transparency` (number): 0-1, settable: makes the block see-through on your screen only.
- `block.Deleted` (boolean): true after block:Delete() (hidden on your client).
- `block.Faces` (list of Face): the 6 sides: Top, Bottom, North, South, East, West. Loop: for i, face in block.Faces do ... end
- `block.VisibleFaces` (list of Face): only the faces your eyes can see, the most visible first.
- `block.BestFace` (Face or nil): the most visible face (nearest on a tie); nil when you cannot see the block.
- `block.IsVisible` (boolean): true when your eyes see any part of the block (blocks in the way hide it).
- `block.State` (table): block state properties ({facing = "north", half = "top"...}).
- `block.Solid` (boolean): true for solid blocks. Also FullBlock, Liquid, Fluid, Replaceable.
- `block.Light` (number): light level here; also SkyLight, BlockLight, LightEmission, CanSeeSky.
- `block.Exposed` (boolean): true when at least one side touches air.
- `block.Biome` (string): the biome id at the block.
- `block.RedstonePower` (number): redstone power it gets (0-15); Powered = power above 0.
- `block.Item` (string): the item id of the block.
- `block.DropsWithHeldItem` (boolean): true when the held item makes it drop.
- `block.BlastResistance` (number): explosion resistance. Also Friction, SpeedFactor.
- `block.Collision` (boolean): true when it has a collision box; CollisionBox gives its size.
- `block.HasBlockEntity` (boolean): chests, furnaces, signs...; BlockEntity holds its data.
- `block.SignText` (table or nil): signs: {Front = {4 lines}, Back = {4 lines}}.
- `obj:ResetTransparency()`
- `obj:Delete()`
- `obj:UnDelete()`
- `obj:Refresh()`
- `obj:Highlight(color)`
- `obj:Unhighlight()`
- `obj:Interact()`
- `obj:GetBreakTime()`: block:GetBreakTime(): seconds to mine it with the held item (nil = can't be mined).
- `obj:PacketMine()`: block:PacketMine(extraTicks?): mines with packets only (start, wait the mining time, stop). The client does not show cracks and you can look elsewhere meanwhile. Returns true when the block is gone.
- `obj:PacketMineStart()`: block:PacketMineStart() / block:PacketMineStop() / block:PacketMineAbort(): the mining packets one by one.
- `obj:PacketMineStop()`
- `obj:PacketMineAbort()`
- `obj:Place(opts)`: block:Place(options?): places the held block here. Against a neighbouring block, or right in the air when there is none (airplace). options: {Face = "up" | "down" | "north" | "south" | "east" | "west", Offhand = true, Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach.
- `obj:Break(timeout)`
- `obj:DistanceTo(o)`
- `obj:GetNeighbor(face)`
- `obj:GetNeighbors()`
- `obj:Above()`
- `obj:Below()`

### Color3

- `Color3.new(r, g, b)`
- `Color3.fromRGB(r, g, b)`
- `Color3.fromHex(hex)`
- `Color3.fromInt(n)`
- `Color3.fromHSV(h, s, v)`
- `obj:Lerp(o, t)`
- `obj:ToHex()`

### Dialog

- `dialog.Id` (number): its number; DialogService.Get().LocalId is the same while it is open.
- `dialog.ButtonClicked` (event): (label, values) when one of its buttons is pressed; values = {key = value} of the inputs.
- `dialog.Closed` (event): fires once when it closes (button, Esc, another screen, dialog:Close()).
- `obj:IsOpen()`: dialog:IsOpen(): true while your dialog is on screen.
- `obj:Close()`: dialog:Close(): closes it (no button runs).

### Entity

- `entity.Id` (number): the entity id in this world.
- `entity.Name` (string): its name ("Zombie", a player name, a custom name).
- `entity.Type` (string): "minecraft:zombie".
- `entity.TypeName` (string): "Player", "Monster", "Animal", "Villager", "Item", "Experience", "Projectile", "Vehicle" or "Other".
- `entity.Position` (Vector3): feet position (also .X, .Y, .Z).
- `entity.EyePosition` (Vector3): eye position.
- `entity.Health` (number): health (also MaxHealth, HealthPercent, Absorption).
- `entity.Distance` (number): distance from you; HorizontalDistance ignores height.
- `entity.IsPlayer` (boolean): true for players; IsLocalPlayer for you.
- `entity.Yaw` (number): where it looks (also Pitch, HeadYaw, BodyYaw, LookVector).
- `entity.Alive` (boolean): false once it died or was removed.
- `entity.UUID` (string): its UUID.
- `entity.Hitbox` (Hitbox): its box on your client: Size, Offset, Visible, Color... (see the guide, Hitboxes).
- `entity.Faces` (list of Face): the 6 sides of its box. Loop: for i, face in entity.Faces do ... end
- `entity.VisibleFaces` (list of Face): only the sides your eyes can see (blocks in the way hide them), the most visible first.
- `entity.BestFace` (Face or nil): the most visible side; nil when a wall hides the whole entity.
- `entity.IsVisible` (boolean): true when your eyes see any part of it.
- `entity.CanSee` (boolean): true when it can see you (the game's line of sight check).
- `entity.Size` (Vector3): box size; BoundingBox has Min and Max.
- `entity.Velocity` (Vector3): movement per tick; Speed is its length in blocks per second.
- `entity.OnGround` (boolean): also Sprinting, Sneaking, Swimming, InWater, InLava, OnFire, Invisible, Glowing, Riding, Sleeping, FallFlying, Climbing.
- `entity.Hostile` (boolean): true for monsters that attack you; Aggressive, Leashed, Persistent for mobs.
- `entity.Armor` (table): {Head, Chest, Legs, Feet} items; also ArmorValue, MainHand, OffHand.
- `entity.Effects` (list): {Id, Level, Duration} of its potion effects.
- `entity.Attributes` (table): MaxHealth, MovementSpeed, AttackDamage, Armor, ArmorToughness, KnockbackResistance, Scale, EntityReach.
- `entity.Ping` (number): players: latency in ms; also TabName, SkinModel, IsFriend, HeldSlot, Gamemode.
- `entity.Tamed` (boolean): wolves, cats, parrots; also Sitting, OwnedByMe.
- `entity.OwnerName` (string): projectiles: who shot it; OwnerId, MyProjectile.
- `entity.Item` (table): an item on the ground: {Id, Name, Count...}; ItemAge, PickupDelay. XP orbs have XP.
- `obj:Refresh()`
- `obj:ResetData(dataType)`: ResetData(dataType): undo what code changed on this entity (Enum.DataType.Hitbox, "Glow", "Highlight", "Billboard", "All").
- `obj:IsAlive()`
- `obj:Attack()`
- `obj:Interact()`
- `obj:LookAt(speed)`
- `obj:Highlight(color)`
- `obj:Unhighlight()`
- `obj:Glow(on, color)`: entity:Glow(on, color?): the glow outline, seen through walls. With a color (Color3) the outline has that color (Chams).
- `obj:GetExplosionDamage(pos, power)`: entity:GetExplosionDamage(pos, power): damage an explosion at pos would do to this entity (see WorldService).
- `obj:DistanceTo(o)`
- `obj:PredictPosition(seconds)`: entity:PredictPosition(seconds): where the entity will be if it keeps its velocity (for aiming at moving targets).
- `obj:IsLookingAt(target, maxAngle)`: entity:IsLookingAt(target?, maxAngle?): true when the entity looks at target (a position, block or entity; you by default) within maxAngle degrees (default 15).

### Event

- `obj:Cancel()`: event:Cancel() / event:UnCancel() / event:IsCancelled(): the same as the EventService functions.
- `obj:UnCancel()`
- `obj:IsCancelled()`

### Face

- `face.Name` (string): "Top", "Bottom", "North", "South", "East" or "West".
- `face.Direction` (string): "up", "down", "north", "south", "east" or "west" (as block:Place's Face).
- `face.Normal` (Vector3): the direction the face points to, e.g. (0, 1, 0) for Top.
- `face.Center` (Vector3): the middle of the face (also .Position).
- `face.Size` (Vector3): its size, 0 across the face: Top of a full block = (1, 0, 1), of a slab too.
- `face.Area` (number): width x height in blocks.
- `face.IsVisible` (boolean): your eyes see part of it: rays to 9 points on it, blocks in the way hide it.
- `face.VisibleAmount` (number): 0-1, how much of it you see (the part of the 9 points that are seen).
- `face.IsFacingYou` (boolean): it points towards your eyes (a face pointing away can never be seen).
- `face.IsExposed` (boolean): no full block is glued to it (false = it can never be seen).
- `face.IsOnScreen` (boolean): its aim point is inside the screen; ScreenX and ScreenY give where.
- `face.Distance` (number): from your eyes to its aim point.
- `face.InReach` (boolean): its visible part is within your reach (blocks: mining reach; entities: attack reach).
- `face.AimPoint` (Vector3): a point on its visible part (the center when nothing is visible).
- `face.X` (number): X, Y, Z = AimPoint, so CameraService.LookAt(face) aims at the part you can see.
- `face.Block` (Block or nil): the block it belongs to (nil for an entity face).
- `face.Entity` (Entity or nil): the entity it belongs to (nil for a block face).
- `obj:LookAt(speed)`: face:LookAt(speed?): turns the camera to the face's AimPoint (speed as CameraService.LookAt).
- `obj:SilentLookAt(seconds, speed)`: face:SilentLookAt(seconds?, speed?): the player (not the camera) turns to the AimPoint, see CameraService.SilentLookAt.

### GhostInventory

- `obj:Close()`
- `obj:IsOpen()`

### HookPacketObj

- `obj:Get(field)`: packet:Get(field): one field. packet:Set(field, value): changes it in the packet that goes on.
- `obj:Set(field, value)`
- `obj:Cancel()`: packet:Cancel(): the packet is dropped (not sent / not handled by the game).
- `obj:IsCancelled()`
- `obj:ToString()`

### Inst

- `obj:Destroy()`
- `obj:GetChildren()`
- `obj:GetDescendants()`
- `obj:FindFirstChild(name, recursive)`
- `obj:FindFirstChildOfClass(cls)`
- `obj:WaitForChild(name, timeout)`
- `obj:ClearAllChildren()`
- `obj:IsA(cls)`: IsA("Frame"), IsA("Gui") (LocalGui / MinecraftGui / WorldGui), IsA("Element") (anything drawn inside a gui), IsA("Modifier") (Corner, Stroke, Gradient, Padding), IsA("Instance") (everything).
- `obj:GetProperties()`: GetProperties(): every property and its value (a copy).
- `obj:GetFullName()`
- `obj:GetPropertyChangedSignal(prop)`
- `obj:CaptureFocus()`
- `obj:ReleaseFocus()`
- `obj:IsDestroyed()`
- `obj:Clone()`

### Item

- `item.Slot` (number): 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand.
- `item.Id` (string): "minecraft:diamond_sword".
- `item.Name` (string): the name shown (a custom name when it has one; HasCustomName).
- `item.Count` (number): how many in the stack; MaxStack is the most a stack holds.
- `item.Empty` (boolean): true for an empty slot.
- `item.Key` (string): the same for items with the same id and data (name, lore, enchantments); durability does not count.
- `item.Durability` (number): uses left; MaxDurability, Damage, DurabilityPercent, Unbreakable.
- `item.ToolType` (string): "pickaxe", "axe", "shovel", "hoe", "sword" or "none"; Kind is a wider kind ("bow", "food"...).
- `item.Enchantments` (list): {Id, Level}; Glint, Enchantable, RepairCost.
- `item.Lore` (list of string): its lore lines.
- `item.Food` (table or nil): {Nutrition, Saturation, CanAlwaysEat} for food.
- `item.AttackDamage` (number): also AttackSpeed.
- `item.EquipSlot` (string): armour: "Head", "Chest", "Legs", "Feet"; ArmorValue, ArmorToughness.
- `item.IsBlock` (boolean): true for blocks you can place; BlockId is the block.
- `item.Effects` (list): potions and tipped arrows: {Id, Level, Duration}.
- `item.Contents` (list): shulker boxes and bundles: the stacks inside.
- `item.Cooldown` (number): 0-1, the item cooldown (ender pearls, shields...).
- `item.Components` (table): every data component as text; CustomData is the custom_data tag.
- `obj:IsDamageable()`: Durability: item.Durability (uses left), item.MaxDurability, item.Damage and item.DurabilityPercent are fields. item:GetDurability() -> left, max, percent (nil for items that do not wear out or are unbreakable). item:IsDamageable(), item:IsLowDurability(percent?) (default 10 %).
- `obj:GetDurability()`
- `obj:IsLowDurability(percent)`
- `obj:Drop(all)`
- `obj:Equip(hotbar)`
- `obj:MoveTo(slot, count)`
- `obj:CountAll()`
- `obj:IsArmor()`
- `obj:IsFood()`
- `obj:IsTool()`
- `obj:IsWeapon()`
- `obj:Select()`: puts it in your hand (hotbar slot, or swaps it into the hotbar). Returns true when it is held.
- `obj:Interact()`: selects it and uses it (right click).
- `obj:Hit()`: selects it and attacks with it (left click).
- `obj:InteractStart()`: selects it and starts holding use (bow, food, shield).
- `obj:InteractStop()`: lets go of use.
- `obj:Refresh()`: the item in its slot now.

### PacketHook

- `obj:Unhook()`: hook:Unhook(): stops the hook. hook:SetEnabled(false) pauses it.
- `obj:SetEnabled(on)`

### Rule

- `obj:Remove()`: rule:Remove(): the item looks normal again.

### Signal

- `Signal.new(onFirstConnect)`
- `obj:Connect(fn)`
- `obj:Once(fn)`
- `obj:Wait(timeout)`
- `obj:Fire(...)`
- `obj:HasConnections()`

### Tween

- `obj:Play()`
- `obj:Cancel()`

### UDim

- `UDim.new(scale, offset)`

### UDim2

- `UDim2.new(xs, xo, ys, yo)`
- `UDim2.fromOffset(x, y)`
- `UDim2.fromScale(x, y)`
- `obj:Lerp(o, t)`

### Vector2

- `Vector2.new(x, y)`
- `obj:Lerp(o, t)`

### Vector3

- `Vector3.new(x, y, z)`
- `obj:Dot(o)`
- `obj:Cross(o)`
- `obj:Lerp(o, t)`
- `obj:DistanceTo(o)`
- `obj:Floor()`

### math

- `math.clamp(x, lo, hi)`: math.clamp(x, min, max), math.round(x) (halves away from zero), math.sign(x) (-1, 0 or 1), math.lerp(a, b, t).
- `math.round(x)`
- `math.sign(x)`
- `math.lerp(a, b, t)`

### string

- `string.split(s, sep)`: string.split(s, sep?): parts between sep (plain text, "," by default). "a,,b" gives {"a", "", "b"}.
- `string.trim(s)`
- `string.startswith(s, prefix)`
- `string.endswith(s, suffix)`
- `string.contains(s, text)`: string.contains(s, text): plain find, no patterns.
- `string.removeformat(s)`
- `string.getnumber(s, index)`
- `string.getnumbers(s)`: string.getnumbers(s): every number in the text, in order.

### table

- `table.find(t, value, init)`: table.find(t, value, init?): index of value in the list part, or nil.
- `table.clear(t)`: table.clear(t): removes every key.
- `table.clone(t)`: table.clone(t): a shallow copy (same metatable).
- `table.deepclone(t, seen)`: table.deepclone(t): a copy with nested tables copied too.
- `table.create(n, value)`: table.create(n, value?): a list of n copies of value.
- `table.pack(...)`
- `table.keys(t)`: table.keys(t), table.values(t), table.count(t) (all keys, not just the list part).
- `table.values(t)`
- `table.count(t)`
- `table.map(t, fn)`: table.map(t, fn), table.filter(t, fn): new lists; fn(value, index).
- `table.filter(t, fn)`
- `table.reverse(t)`: table.reverse(t): a new list in reverse order.

## Enums

`Enum.Items`, `Enum.Blocks`, `Enum.Entities`, `Enum.Effects` and `Enum.Sounds` contain every registry entry of the game (`Enum.Items.Diamond_Sword`, `Enum.Blocks.Deepslate_Diamond_Ore`). Strings like `"minecraft:diamond_sword"` or `"diamond_sword"` are accepted everywhere an enum item is.

- `Enum.KeyCode`
- `Enum.Perspective`
- `Enum.Events`
- `Enum.BindType`
- `Enum.UserInputType`
- `Enum.VideoSettings`
- `Enum.AudioSettings`
- `Enum.ControlSettings`
- `Enum.ChatSettings`
- `Enum.Particles`
- `Enum.Clouds`
- `Enum.ClickType`
- `Enum.ItemKind`
- `Enum.EasingStyle`
- `Enum.EasingDirection`
- `Enum.TextXAlignment`
- `Enum.TextYAlignment`
- `Enum.FillDirection`
- `Enum.DataType`
- `Enum.Packet`
- `Enum.PacketDirection`
- `Enum.ShowOn`
- `Enum.SpeedMode`
- `Enum.FlyMode`
- `Enum.Gamemode`
- `Enum.EntityType`
- `Enum.Items`
- `Enum.Blocks`
- `Enum.Entities`
- `Enum.InventoryClickType`
- `Enum.Effects`
- `Enum.Sounds`

