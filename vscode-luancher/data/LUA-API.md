# Luancher Lua API

This is the complete reference for writing Lua scripts for **Luancher**, a Minecraft launcher with a Fabric mod
that runs Lua 5.1.5 scripts inside the game (Minecraft 26.3). The API is Luancher's own: services
(`Services.X`), the live game as a tree (`game.Entities`, `game.Blocks`, `game.UserInterface`...), UI made with
`Services.InstanceService.Create`, `Enum` and signals with `:Connect`. It is written so you can paste this whole file
into an AI assistant and ask it to write scripts.

> **Notes for AI assistants writing Luancher scripts**
>
> 1. The language is **Lua 5.1** (no `goto`, no integer division `//`, no `utf8` library, use `unpack`).
> 2. Get services as **`Services.Name`** (for example `Services.PlayerService`). There is **no** `game:GetService`,
>    no `Instance.new`, no `workspace`, no `task` library and no `tick()`: this is not Roblox. UI objects come from
>    `Services.InstanceService.Create(class, parent)`, the world from the `game` tree (section 3b), time from `os.clock()`.
> 3. Functions are called with a dot: `Services.PlayerService.SetSpeed(2)`. A colon call also works.
>    Object methods use a colon: `block:Break()`, `entity:Attack()`, `item:Select()`.
> 4. Choose **Execute** for a fresh run. The run ends by itself when it has
>    nothing left to do (no waiting threads, no connections, no UI, no drawings). The **Clear** button
>    stops the script you are looking at, the **End** key stops every script. Both restore reversible game settings. `wait(seconds)` and `waitTicks(n)` pause **without** freezing the game (20 ticks = 1 second).
>    Yield in long loops. A single resume has a time budget.
> 5. Use `spawn(fn)` for parallel work. Signal callbacks may call `wait()`.
> 6. The engine gives **data** (rich tables about entities, blocks, items, menus, packets), your code does the math,
>    and services **act**, mostly with packets: `ItemService.Interact`, `Entity:Attack`, `PacketService.Send` work
>    with a menu open and do not move the mouse.
> 7. Do not turn the camera unless the feature needs it. When it does, prefer the human camera with
>    `Services.CameraService.LookAt(target, "human")` or `CameraService.SetHumanize(true)`, and
>    `CameraService.Track(entity)` for following a moving target. Block breaking (`block:Break()`) and attacking
>    (`entity:Attack()`) do not need the camera to point at the target.
> 8. The API gives primitives. Higher level logic (choose the best tool, pick a target, decide when to eat) belongs
>    in the script. Do not invent functions that are not listed in this file.
> 9. Strings work wherever an enum is expected: `"diamond_sword"`, `"minecraft:diamond_sword"`, `Enum.Items.Diamond_Sword`.

## Start here

Choose **Docs → Learn** in the launcher for a beginner course with editable examples, tasks and solutions, or follow the standalone **LUANCHER-FULL.md** handbook. Execute each example separately. Use Clear between experiments.

> Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain explicit permission first.

```lua
local player = Services.PlayerService
if player.InGame() then
  local p = player.GetPosition()
  print("Position", p.X, p.Y, p.Z)
else
  print("Join a world first")
end
```

Read the line in Console. Next, try `p:Floor()` to get whole coordinates. A variable holds a snapshot. Call GetPosition again after moving.

### What happens after Execute?

**Save this as a file in Scripts and choose Execute there.** Docs examples and F9 input run as tasks in the shared console, so they cannot demonstrate a main script failure. Switch to third person with room behind you. Change only the word inside the quotes on the first line. Check F9 and use Clear between runs.

```lua
local mode = "normal"
Services.CameraService.SetDistance(7)
if mode == "main" then error("Main failed") end
if mode == "callback" then
  Services.RunService.Heartbeat:Once(function() error("Tick failed") end)
elseif mode == "spawn" then
  spawn(function() error("Task failed") end)
end
waitTicks(3)
print("Reached the end")
```

| Try | What you should see |
|---|---|
| `"normal"` | The camera moves back. You see **Reached the end**. Finishing the last line leaves the distance in place. |
| `"main"` | **Main failed** appears instead. An uncaught error in the main instructions ends this run and undoes its reversible changes. Other runs keep their changes. |
| `"callback"` or `"spawn"` | A callback is a function that runs when something happens. Here it runs on the next game tick. `spawn` starts a separate task. An error stops just that call or task. You see its error, then **Reached the end**. The camera stays back. |
| **Clear** | Stops every run of the open script, removes its windows and listeners, and restores its reversible game changes. Other scripts keep running. Changes left by a finished run are undone when nothing else is running. |
| **End** | Does the same for all scripts at once, and always undoes changes left by finished runs, including the camera distance. |

Use `pcall` to catch an expected error and choose what happens next. Neither an error nor Clear can erase a file you wrote, retract a message or undo an action a server already accepted.

## Contents

1. [Scripts, files and the editor](#1-scripts-files-and-the-editor)
   * [Editor shortcuts](#finding-a-problem-in-game), [Lua AI and mod updates](#lua-ai-and-installed-mods), [Autorun](#first-world-after-startup)
2. [Runtime: threads, waiting and events](#2-runtime-threads-waiting-and-events)
3. [Data types](#3-data-types)
   * [The game tree](#3b-the-game-tree)
4. [Libraries and modules (`require`)](#4-libraries-and-modules-require)
   * [Addons: ScratchCode (blocks) and PyCode (Python)](#4b-addons-scratchcode-blocks-and-pycode-python)
5. [User interface](#5-user-interface), [Local 3D models](#local-3d-models)
6. [ESP and billboards](#6-esp-and-billboards)
   * [Read a screen](#read-a-screen-and-inspect-its-contents), [Lecterns](#read-a-book-at-a-station), [Recipe grids and pages](#find-a-recipe-and-draw-its-grid), [Snapshot actions](#act-on-a-fresh-snapshot), [Waypoints](#keep-waypoints-per-save)
   * [Inventory](#6a-inventory), [Game state and menus](#6b-game-state-and-menus-gameservice), [Packets](#6c-packets), [Java code](#6e-java-code-javaservice), [HUD: titles, action bar, boss bars, scoreboard](#6f-hud-titles-action-bar-boss-bars-scoreboard), [Crafting](#6g-crafting-craftingservice), [Events](#6h-events-see-and-cancel-what-happens-eventservice), [Luancher and MLua](#6i-luancher-mlua-and-the-console-servicesluancher), [The game window](#6j-the-game-window-gameservicetitle-and-gameservicewindow), [Hitboxes, targets and clicks](#6k-hitboxes-targets-and-clicks), [Items: NBT, slot clicks and textures](#6l-items-nbt-slot-clicks-and-textures), [Discord status](#6m-discord-status-discordpresenceservice), [Item editor](#6n-item-editor-itemservice), [Other mods](#6o-other-mods-modservice), [Files and configs](#6p-files-and-configs-fileservice), [The Luancher logo](#6q-the-luancher-logo), [Theme colour](#6r-theme-colour), [Game version seen by servers](#6s-game-version-seen-by-servers-versionservice), [What entities, items and blocks tell you](#6t-what-entities-items-and-blocks-tell-you), [Your account](#6u-your-account-accountservice), [Explorer and the tools windows](#6d-explorer-and-the-tools-windows), [Faces: what you can see of a block or entity](#6v-faces-what-you-can-see-of-a-block-or-entity), [Dialog windows](#6w-dialog-windows-dialogservice), [More services](#6x-more-services-ghosts-swarm-villagers-enchanting-clipboard-server)
7. [Camera, including human-like aim](#7-camera-including-human-like-aim)
   * [Keys and mouse buttons](#keys-and-mouse-buttons-userinputservice)
8. [Cookbook: complete scripts](#8-cookbook-complete-scripts), [HTTP and JSON](#http-and-json)
9. [Troubleshooting](#9-troubleshooting), [Common errors](#common-errors)
10. [Running code from the launcher or VS Code](#10-running-code-from-the-launcher-or-vs-code)
11. [Sandbox limits](#11-sandbox-limits)

Use **Docs → Reference** for searchable services, object fields, methods and enums. The same index is available in Part 2 of `LUA-API.md`.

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
* The instance's `scripts` folder contains three special folders.
  * `autorun/` runs scripts once on the first Minecraft tick, usually before a world is open. Clear ends these runs. They run automatically again at the next game launch. Move a file out of this folder to skip it next time.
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
  editor tabs with a minimap and a scrollbar, **Execute**, **Clear** and Save.
  **F9** opens the console in game and in every menu (logs, errors and a Lua prompt; drag over the log to select text, Ctrl+C copies, Ctrl+A selects all).
  **End** in game stops every script and undoes reversible game changes. It works in every menu, also in the script panel.
  In chat and other short text fields End moves the text cursor. In the panel editor use Shift+End and Ctrl+End to move it.
  **Clear** stops only the open script.
* Execute creates a new run every time (the file list shows how many are running). Code runs in the main menu too,
  so a script can show UI there (`gui.ShowOn`) and react with `GameService.OnMenuChange`.
* Editor keys: Ctrl+S save, F5 or Ctrl+Enter save and run, Ctrl+Space completions, Ctrl+/ comment, Ctrl+D duplicate line.
* The launcher's **Scripts** tab has the same files with a code editor (with a minimap) and Execute / Clear. Its **+**
  button also adds the new file as a row in the list, with the live icon and a note when the name is taken or the
  language needs an addon.
* With the **PyCode** addon, `.py` / `.mpy` files are scripts too (written in Python, section 4b). With **ScratchCode**,
  `.mblock` / `.block` files open in a block editor in the launcher, in the game and in VS Code.

### Finding a problem in game

In the **in-game editor**, Ctrl+F finds text. F3 and Shift+F3 step through matches. Ctrl+G jumps to a line. After an error in the current file, press F8 to jump to the reported line. For example, search for `GetPosition`, use Ctrl+G to inspect line 1, then F5 or Ctrl+Enter to execute. The launcher's debugger uses F8 for Continue.

### Diagnose a slow script

In the in-game text editor, press **Shift+F5** for a profiled execution. Let the following callback run for a few seconds. A callback is a function that Luancher calls later, here once per game tick. Press **F7** in the same file, then open the **F9** console.

```lua
local count = 0
Services.RunService.Heartbeat:Connect(function()
  count = count + 1
  if count % 20 == 0 then print("Position", Services.PlayerService.GetPosition()) end
end)
```

F7 reports the last execution of that file. Read Lua memory in KiB, then up to 12 callbacks ordered by total time. Compare resumes, total milliseconds and the slowest resume. Times include work called from the callback. A high total with a small maximum suggests frequent work. A large maximum suggests a spike. Clear between experiments. Plain F5 skips timing. F7 cannot reconstruct it afterwards.

To change every matching label, press **Ctrl+H**, type `"Position"`, press Enter, type `"Location"` and press Enter again. Matching is literal and case-insensitive, including comments and strings. Tab switches fields, Esc cancels and Ctrl+Z undoes the entire replacement.

For an intermittent problem, open the saved Lua file from the instance's scripts folder in VS Code. Right-click the gutter beside the line containing `if count`, choose **Add Conditional Breakpoint**, enter `count >= 5` and start **Luancher: Debug file in game (breakpoints)**. Inspect count, then remove the point before continuing if you only want one pause. The game waits while paused. After ten minutes it continues automatically.

A condition tests one captured variable. Use `ready`, `not ready`, `name == "Alex"`, `value ~= nil` or a numeric comparison with `<`, `<=`, `>` or `>=`. Missing variables never match. A local wins over an outer variable. The maximum length is 256 characters. Calls, field access and compound expressions are unsupported. Step pauses on the next line regardless of the condition.

### Lua AI and installed mods

1. Open **Lua AI** and ask. It works at once with a free AI, without an account or a key. It runs on Kilo Gateway, whose model providers may store messages and train on them. To use your own provider, choose Anthropic, OpenAI or an OpenAI-compatible one in **Settings**, paste your API key, use **Load models** and choose a model with room for the handbook and a reply.
2. Open **Lua AI** and choose **New chat**. The selected provider receives the handbook, the chat and the full console of this instance with each request. To leave the console out, turn it off under **Settings → Lua AI**. **Open script** and **Last console error** add optional snapshots. Check them for secrets first. Chats are stored locally.
3. Try "Build a Luancher Lua window with a TextBox for a workspace GLB path, a button to wear it on my head and a Remove button. Handle missing files." Enter sends, Shift+Enter starts a new line. If a response ends early, choose **Continue**.
4. Review the code. Use **Copy**, **Insert into editor** or **Save as script**. **Run in game** asks you to confirm the target. When your own message asks to run the code, for example "make it and run it", the AI starts it in the game by itself and **End** in the game stops it. The launcher checks every answer. A function called on the wrong service is corrected, and the free AI gets one more try when a function does not exist. When you name an open source mod, the AI can read matching files from its public GitHub repository to learn the methods and formulas, then writes its own script. GitHub sees only the repository and file names, never your chat. For a test with no game changes, ask for a read-only script that prints your position.

For a Fabric instance, open **Mods → Installed → Check for updates**. This option appears for supported Modrinth projects. Compare the offered versions, then choose **Update** on the individual mod.

### Back up a Lua project

1. Close the game for that instance. Open **Settings → Instance backup → Export folder** and pick a destination outside the instances directory. Wait for the new folder to finish copying. **Cancel** stops an export in progress.
2. Keep the whole folder private. It includes scripts (including workspace models and autorun), worlds, mods, config, packs, screenshots and game settings when present. Credentials, launcher settings and Lua AI chats are outside the export. Your own scripts and config files can still contain secrets.
3. Choose **Restore backup** and select the exported folder. The launcher creates a new instance and keeps existing ones. Check the selected instance and inspect mods and autorun files before playing. Only restore trusted backups.

### Reading outside a world

Autorun can run in the main menu. Leaving a world can invalidate a snapshot during any wait. Check `Services.RunService.IsInGame()` before actions, then read fresh values. Check the return type of each query.

| Read | In the main menu |
|---|---|
| `Services.PlayerService.GetPosition()` or `Services.Blocks.GetBlock(0, 64, 0)` | nil. Guard it before reading fields. |
| `Services.EntityService.GetEntities(16)` | An empty list. Its length is zero, but the table itself is truthy. |
| `Services.ItemService.IsUsing()` | false and 0. No item is in use. |

```lua
local pos = Services.PlayerService.GetPosition()
local nearby = Services.EntityService.GetEntities(16)
local using = Services.ItemService.IsUsing()
print(pos and pos.Y or "No world", #nearby, using)
```

Even in a world, `Services.ItemService.GetItem(slot)` and `GetHeldItem()` return nil for an empty slot. In the list from `Services.ItemService.GetItems()`, empty slots have `Empty = true`.

### First world after startup

Save this as `scripts/autorun/welcome.mlua`. It waits for the first world instead of reading player data in the menu. Execute it manually while in a world to try the other branch. For every future join, register `run.WorldJoined:Connect(welcome)` outside the condition.

```lua
-- scripts/autorun/welcome.mlua
local run = Services.RunService
local function welcome()
  print("Welcome", Services.PlayerService.GetName())
end
if run.IsInGame() then welcome() else run.WorldJoined:Once(welcome) end
```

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
`:Connect(fn)` (returns a connection with `:Disconnect()`), `:Once(fn)` and `:Wait(timeoutSeconds)`. Disconnect your own connection when other code shares the signal.
Use `:DisconnectAll()` on a signal you own to remove every listener. You can connect again afterwards.

```lua
local ready = Signal.new()
ready:Connect(function() print("Old listener") end)
ready:DisconnectAll()
ready:Once(function(name) print("Ready", name) end)
ready:Fire("hat.glb") -- prints only Ready and the file name
```

```lua
-- Typical structure of a script
local ps = Services.PlayerService
local enabled = false

Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function()
  enabled = not enabled
  Services.ChatService.ActionBar("My feature: " .. (enabled and "ON" or "off"))
end })

-- The connection keeps this run alive until Clear.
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

### A self-updating window

Install **panels** under **Addons → Libraries**. The first update runs on the next Heartbeat. The interval is a positive whole number of ticks. Updates skip overlapping calls. The returned connection can be disconnected early.

```lua
local Panels = require("panels")
local win = Panels.Window("Height")
local tab = win:Tab("Player")
local label = Panels.Place(tab, "TextLabel", 4, 4, 180, 20, "Waiting")
win:CloseButton()
win:Every(10, function(tick)
  local p = Services.PlayerService.GetBlockPosition()
  label.Text = p and ("Height " .. p.Y) or "No world"
end)
Services.CursorService.Unlock()
```

`win:CloseButton()` returns the same X on repeated calls. Closing the window disconnects listeners registered through `win:On` and `win:Every`. If the callback waits, check `win.Closed` after resuming. A callback error disconnects that timer.

### Import a module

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
script (Execute, Clear, the in-game panel), and opening it in the launcher shows the blocks again. The **Lua** button next to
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

### Make a keyboard-friendly rename panel

Execute, hover the text box and press Tab or Shift+Tab to move between controls. Activate **Select color**. The first four letters are highlighted. Type a replacement. Drag the top of the panel, Clear and execute the same saved script again to check the restored position.

```lua
local create = Services.InstanceService.Create
local root = create("LocalGui")
local panel = create("Frame", root)
panel.Size = UDim2.fromOffset(240, 108)
panel.Position = UDim2.fromOffset(20, 20)
panel.Draggable = true
panel.RememberPosition = "rename-panel"
local box = create("TextBox", panel)
box.Size = UDim2.fromOffset(216, 26)
box.Position = UDim2.fromOffset(12, 28)
box.Text = "Blue hat"
box.ClearTextOnFocus = false
box.Tooltip = "Select the color word"
box.TabIndex = 1
local button = create("TextButton", panel)
button.Size = box.Size
button.Position = UDim2.fromOffset(12, 64)
button.Text = "Select color"
button.TabIndex = 2
button.Activated:Connect(function()
  box:CaptureFocus()
  box:SelectText(1, 5)
  local _, _, text = box:GetSelection()
  print(box.SelectionStart, box.CursorPosition, text)
end)
Services.CursorService.Unlock()
```

- `Tooltip` shows plain hover text on positioned controls. `TabIndex` is an integer on buttons, text boxes, toggles, checkboxes, sliders and dropdowns. The lowest index goes first. Equal values follow draw order. A negative value skips Tab navigation.
- Set `RememberPosition` on a Frame or ScrollingFrame **after** Position. A string identifies this frame in the script's storage. True uses its current Name. Use unique keys. Dropping the frame saves it. False disables saving without erasing the old position.
- `CaptureFocus()` and `ReleaseFocus()` apply to interactive controls. An inactive or hidden control cannot take focus. Use `IsFocused()` to check. Disable ClearTextOnFocus to keep text during selection.
- `SelectText(1, 5)` selects positions 1 through 4. Positions count Unicode code points, starting at 1. `SelectText(1)` moves the caret without selecting. `GetSelection()` returns anchor, caret and text. A backward selection has SelectionStart greater than CursorPosition. These are different units from chat suggestion ranges.

### Local 3D models

Put a .glb file, or an .obj with its .mtl and PNG files, in `scripts/workspace/models/` of the instance. Scripts use the path from there, e.g. `models/hat.glb`. Keep the model and its files within 16 MiB in total. In **Docs → Learn**, open **Wear a local model** to try it. Use third person to see the model. Only your client renders it. Clear removes all attachments and models.

**Helmet clearance.** To move a head attachment up by one model pixel, use `worn:Set({Offset = Vector3.new(0, 1/16, 0)})`. Offset replaces the previous vector. Add the extra height to an existing Y value if needed. For automatic clearance use `worn:Set({FitEquipment = true})`, applied before the attachment's own scale. It lifts Head by 1/16 block for a helmet and moves Back outward by 1/16 for chest equipment or 3/16 for wings. It defaults to off. `HideWhenSleeping = true` hides the model while the wearer sleeps.

This example loads `scripts/workspace/hat.glb` directly.

```lua
local ok, model = pcall(Services.ModelService.Load, "hat.glb")
if not ok then warn(tostring(model)) return end
local hat = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {
  Offset = Vector3.new(0, 0.25, 0), Rotation = Vector3.new(0, 0, 0),
  Scale = 1, Color = Color3.new(1, 1, 1), Transparency = 0, HideInFirstPerson = true
})
print(model.Name, model.Size, model.VertexCount, model.TriangleCount)
wait(3)
hat:Set({ Scale = 0.8 })
wait(3)
hat:Remove()
model:Unload()
```

Offset uses blocks and Rotation uses degrees. Transparency goes from 0 (opaque) to 1 (invisible). HideInFirstPerson defaults to true. Choose Head, Body (torso), Back, RightHand, LeftHand, RightLeg or LeftLeg from `Enum.BodyPart`.

### Play a GLB animation

Replace the path with your own model. `LoadAsync` yields while parsing in the background. Use it in a script, spawned function or signal listener. A synchronous packet hook cannot yield. Static models return an empty clip list. Each clip has a Name and Duration in seconds.

```lua
local ok, model = pcall(Services.ModelService.LoadAsync, "models/bird/bird.glb")
if not ok then warn(tostring(model)) return end
local clip = model:GetAnimations()[1]
if not clip then print("Static model") model:Unload() return end
if not Services.RunService.IsInGame() then model:Unload() return end
local bird = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.RightHand)
print(clip.Name, clip.Duration)
model:PlayAnimation(clip.Name, true, 1)
wait(2)
model:SetAnimationSpeed(0)
wait(1)
model:SetAnimationSpeed(0.5)
wait(2)
model:StopAnimation()
bird:Remove()
model:Unload()
```

Playback affects every attachment of this model. PlayAnimation restarts a clip, looping at speed 1 by default. Change speed from 0 (pause) to 16 without restarting. StopAnimation restores the rest pose. Load a second model for independent playback.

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
local zombie = Services.EntityService.GetNearest(24, Enum.Entities.Zombie)
if not zombie then print("No nearby zombie") return end
local tracer = r.DrawLine("camera", zombie, { Color = Color3.fromRGB(255, 80, 80), Thickness = 2 })
local box = r.DrawBox(zombie, { Color = Color3.new(1, 1, 1), FillTransparency = 0.8 })
```

The `esplib` library (Addons tab, Libraries) builds a full ESP from these:

```lua
local ESP = require("esplib")
local esp = ESP.new({ Boxes = true, Tracers = true, Names = true, Health = true, MaxDistance = 64,
  Filter = function(e) return e.TypeName == "Monster" or e.IsPlayer end })
esp:Start()               -- esp:Stop(), esp:Count(), esp:Set("Tracers", false)
local target = Services.EntityService.GetTarget()
if target then ESP.Add(target, { Color = Color3.new(1, 1, 0) }) end
```

Block ESP marks blocks instead of entities. It rescans with `FindBlocks` every `Interval` ticks (default 20):

```lua
local ESP = require("esplib")
local beacons = ESP.Blocks({ Blocks = { Enum.Blocks.Beacon, "minecraft:spawner" }, Tracers = true, MaxDistance = 128,
  Color = Color3.fromRGB(80, 220, 255) }):Start()   -- beacons:GetBlocks(), :Count(), :Stop()
local one = ESP.AddBlock(Services.Blocks.GetBlock(10, 64, 10))   -- one block; one:Remove()
```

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

**Windows.** `inv.Close({nopackets = true})` closes the window only in your game, so the server thinks it is still open.
`inv.SaveScreen()` remembers the open window and `saved:Restore()` shows it again. To close it only on the server, send
`Services.PacketService.InventoryPackets.InventoryClose`.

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
-- game_.CloseMenu()    -- closes the open menu
-- game_.ResetGame()    -- restores reversible game changes (the Clear button does this and ends all code)
```

`GetServer()` returns `{InGame, Singleplayer, Address, Name, Dimension, Players}`. `GetMenuIds()` lists the known ids.

### Read a screen and inspect its contents

Open a chest and execute from the launcher while it is still open. The screen name tells you what you see. The menu is the server-backed inventory behind it. This script totals the items outside your own inventory. Open another chest and run again to compare.

```lua
local inv = Services.InventoryService
local menu, reason = inv.GetMenuState()
if not menu then print(reason or "Join a world first") return end
local total = 0
for _, slot in ipairs(menu.Slots) do
  if not slot.PlayerSlot and not slot.Empty then total = total + slot.Count end
end
print(Services.UserInputService.GetOpenScreen() or "No screen", menu.MenuId, total)
```

Slot numbers here start at 1. `PlayerSlot` is a boolean. `PlayerSlotIndex` is the corresponding player inventory number, when present. `StateId` tracks menu updates. For a live counter, connect to `inv.OnMenuStateChanged` and read `inv.GetMenuState(after.MenuId)` when `after` exists. The event's small snapshots omit Slots.

To inspect a different screen, open chat and type part of a slash command until suggestions appear. Run this from the launcher. It only reads the popup. `Selected` is an index in the full list and `First` is where this slice starts.

```lua
local popup = Services.ChatService.GetCommandSuggestions()
if not popup then print("Open command suggestions first") return end
local item = popup.Items[popup.Selected - popup.First + 1]
if item then print("Suggestion", item.Text, item.Tooltip or "") end
```

**Preview sign edits.** Execute, open a sign and change the first line. The first call shows the current state. The callback prints the side, maximum width in pixels and first line after changes. Closing the editor supplies nil. This example never submits text.

```lua
local blocks = Services.Blocks
local function preview(editor)
  if not editor then print("Sign editor closed") return end
  print(editor.Side, editor.MaxWidth, editor.Lines[1])
end
preview(blocks.GetSignEditor())
blocks.OnSignEditorChanged:Connect(function(_, current)
  preview(current)
end)
```

### Explore a command before asking for suggestions

Start with the command tree already sent to your client. This reads the first page of root commands and then one level below the first branch. The root path is empty. Continue a branch with `parent .. " " .. child.Name`. An Argument uses its declared name, even when the value you would type is a player name. Do not follow redirects indefinitely. The empty redirect points back to the root.

```lua
local chat = Services.ChatService
local roots, nextOffset = chat.GetCommandChildren("", 0, 32)
if not roots then print("Join a world first") return end
for _, root in ipairs(roots) do
  if root.Children > 0 then
    print("Branch", root.Name, root.Children)
    local nodes, why = chat.GetCommandChildren(root.Name, 0, 16)
    if not nodes then print(why) return end
    for _, node in ipairs(nodes) do
      print(node.Name, node.Kind, node.ArgumentType, node.Executable)
    end
    return
  end
end
print("No branch here", nextOffset)
```

Paths contain at most 32 names. Pages have 1–128 nodes. Use the returned offset with the same path for another page. After a reload, `unknown_path` means you should start again at the root.

For actual completions, close chat first. **The server may see the command text.** Use public input only. This asks for suggestions without executing the command. The timeout is 1–100 ticks, default 100. The input starts with / and has at most 256 characters. A pending request can return `busy`. Handle `chat_open`, `cancelled`, `timeout`, `no_world` and `world_changed` before reading Items.

```lua
-- This can send the input to the server for completion. It does not execute the command.
local result, reason = Services.ChatService.RequestCommandSuggestions("/he", 40)
if result then
  for _, suggestion in ipairs(result.Items) do print(suggestion.Text) end
else
  print(reason)
end
```

The result has no Selected or FirstVisible. For the existing on-screen chat popup use `GetCommandSuggestions()` instead. Each suggestion's Start and End are zero-based UTF-16 offsets with an exclusive end.

### Inspect a registry and find a tag

Read the connected client's catalog before using a modded ID. `GetRegistries(0, 32)` lists registry names. `GetRegistryEntries` lists values. A tag groups several values. Read its name first and then its members. Returned tag names omit #. Either form is accepted as input.

```lua
local world = Services.WorldService
local registries = world.GetRegistries(0, 32)
if not registries then print("Join a world first") return end
print("First registry", registries[1])
local kind = "minecraft:block"
local entries, reason = world.GetRegistryEntries(kind, 0, 8)
if not entries then print(reason) return end
print("First block", entries[1])
local tags = world.GetRegistryTags(kind, 0, 16)
if not tags or not tags[1] then print("No visible tag") return end
local members, cursor = world.GetRegistryTagMembers(kind, "#" .. tags[1], 0, 16)
if not members then print(cursor) return end
print(tags[1], table.concat(members, ", "), cursor)
```

Use 1–256 results per page. Only use the second return as an offset if the first is a table. Otherwise it can be `unknown_registry` or `unknown_tag`. For a known block or item, `GetTags("Item", "minecraft:oak_log")` finds its tags. `GetTagMembers("Block", "minecraft:logs")` reads a known group without paging.

### Watch deletions and book changes

Execute once and keep the console open. A signed chat line changed to a deletion marker fires OnMessageDeleted. Clearing chat or losing an old line to scrolling history does not count. The watcher checks the newest 1000 lines every two ticks. The example avoids logging private chat content or signatures.

```lua
Services.ChatService.OnMessageDeleted:Connect(function(message)
  print("Signed line deleted", message.AddedTick)
end)
local function report(label, changes)
  print(label, #changes.Added, #changes.Updated, #changes.Removed)
  if changes.Truncated then print("Rescan", label) end
end
Services.CraftingService.OnRecipesChanged:Connect(function(changes)
  report("Recipes", changes)
end)
Services.PlayerService.OnAdvancementsChanged:Connect(function(changes)
  report("Advancements", changes)
end)
```

The two lists of changes are sampled every ten ticks. Recipe IDs are numeric display IDs for this session. Use GetRecipeDetails for current entries and OnRecipeBookChanged for settings. Advancement IDs are strings. Updated means the progress record was replaced. GetAdvancement gives the actual criteria. If Truncated is true, rebuild from GetRecipeBook or GetAdvancements. A batch can include 256 changes and the scan stops at 65536 rows.

### Tell a server notice from a local change

Use `Services.EntityService`, `Services.Blocks` and `Services.WorldService` to compare incoming notices with current client data.

- To show who hit you, subscribe to `EntityService.OnHurtPacket`. Match `event.EntityId` to your player. `CauseId` can identify the attacker and `DirectId` the projectile. Both are optional. Compare with `EntityService.GetLastDamageSource(player, 40)` for the last two seconds at 20 ticks per second. It can return nil. The client can predict damage. Check current health separately.
- To refresh an inventory counter, watch `EntityService.OnItemPickup` for your `CollectorId`, then read the slot. An XP orb can also trigger a pickup. To update a block overlay, iterate `batch.Positions` from `Blocks.OnBlockUpdates` and read the blocks again. Positions can repeat. A full chunk load does not trigger this signal.
- All three report incoming packets on the next client tick. A later hook can still cancel or edit a packet. If `Truncated` is true, refresh from current state. The limits are 256 notices per event or 512 block positions per tick.

For a status panel, page through `EntityService.GetEffectIndex(offset, 32)` or `GetAttributeIndex(offset, 32)`. Use `row.UUID` as the key. These scan up to 32 loaded entities and return visible living ones. Continue from the second result even on an empty page. Read `WorldService.GetRespawnPoint()` for the world's default spawn, which may differ from your bed. Subscribe to `OnRespawnPointChanged` for updates every ten ticks. `GetTickState()` and `OnTickStateChanged` on the same service expose the client simulation state. A single step can set `RunsNormally` while `Frozen` stays true.

For a smooth progress indicator, keep `RunService.OnFrame` short. It fires after frames even in menus. `RenderStepped` still follows ticks. Refresh cached resource names on `RunService.ResourcesReloaded`. Connect `model:GetAnimationEndedSignal():Connect(function(clip) print(clip) end)` before playing a non-looping clip. Only natural completion fires it. Read `model:GetAnimationProgress()` for `Time` and `Duration` in seconds, or nil in the rest pose.

### Read a book at a station

Open a lectern with a book. Read the current page and request the next one if available. To see the new text, read the station again after the page changes. A lectern only exposes the current page text. A draft can have no title or author.

```lua
local inv = Services.InventoryService
local book = inv.GetStation()
if not book or book.Type ~= "Lectern" then print("Open a lectern") return end
if not book.Page then print("No readable page") return end
print(book.Title or "Draft", book.Author or "", book.Page, book.Text or "")
if book.Page < book.PageCount then
  local sent, reason = inv.SetLecternPage(book, book.Page + 1)
  print(sent and "Page requested" or reason)
end
```

For a furnace use the same station check with `Type == "Furnace"` and inspect `Progress` and `FuelRemaining`. `OnStationChanged(before, after)` samples every four ticks. Either value may be nil on open or close. For a cartography table inspect `Map`, `Additional` and `Result`.

### Find a recipe and draw its grid

Learn a crafting recipe, then run this to find the first shaped display and print the alternatives for each cell. The detail record describes ingredients. The grid preserves empty spaces. Display IDs only belong to this session.

```lua
local book = Services.CraftingService
local offset = 0
repeat
  local rows, nextOffset, reason = book.GetRecipeBook(offset, 32)
  if not rows then print("Join a world first") return end
  for _, row in ipairs(rows) do
    local grid = book.GetRecipeGrid(row.Id)
    if grid and grid.Shaped then
      local detail = book.GetRecipeDetails(row.Id)
      print(row.Name or row.Id, grid.Width, grid.Height, detail and detail.Station)
      for _, cell in ipairs(grid.Slots) do
        print(cell.Row, cell.Column, cell.Empty and "-" or table.concat(cell.Choices, " or "))
      end
      return
    end
  end
  if reason then print(reason) return end
  offset = nextOffset
  if offset then waitTicks(1) end
until not offset
print("No shaped recipe found")
```

**How paging works.** Start `offset` at 0. `limit` is the maximum number scanned this call. Continue with the returned `nextOffset` even for an empty page. Stop at nil. A missing first result means no world. A third result of `"scan_limit"` marks an incomplete scan at 65,536. Yield between pages to share time with the game. Lists are live. Restart on world changes and use UUIDs to deduplicate players or entities.

| Pages | Default limit | Maximum |
|---|---|---|
| GetRecipeBook, GetAdvancements, GetEquipmentIndex | 128 | 128 |
| GetActiveCooldowns | 256 | 256 |
| GetEntityIndex, GetOnlinePlayers, GetLoadedChunks | 256 | 1024 |

For example, find every visible helmet. Equipment scans skip invisible entities and can return an empty page before a match. Visibility here does not test walls.

```lua
local offset, seen, count = 0, {}, 0
repeat
  local rows, nextOffset, reason = Services.EntityService.GetEquipmentIndex(offset, 32)
  if not rows then print("No world") return end
  for _, row in ipairs(rows) do
    local hat = row.Equipment.head
    if hat and not seen[row.UUID] then
      seen[row.UUID], count = true, count + 1
      print(row.UUID, hat.Id)
    end
  end
  if reason then print(reason) end
  offset = nextOffset
  if offset then waitTicks(1) end
until not offset
print("Helmets", count)
```

### Act on a fresh snapshot

A snapshot is a record made at the instant you read something. For the five actions below, keep the original object. Luancher checks the world and menu identities again before submitting. Numeric IDs can be reused after a reconnect. A stale record can point at the wrong object even if the screen looks identical.

Use a private test world. A true result means one packet was sent. Check the next read for the outcome. Clear cannot undo an accepted action. On false, inspect the reason and ask the player to confirm the new target before retrying. Do not retry on a timer.

**Disable a Crafter slot.** Open a Crafter with an empty first cell and an empty cursor. The grid is numbered 1–9. To enable the slot again, take a fresh snapshot and pass true.

```lua
local inv = Services.InventoryService
local station = inv.GetStation()
if not station or station.Type ~= "Crafter" then print("Open a Crafter") return end
if not station.Grid[1].Empty then print("Empty cell 1 first") return end
local sent, reason = inv.SetCrafterSlot(station, 1, false)
print(sent and "Disable requested" or reason)
```

**Select an item inside a bundle.** Put a filled bundle in hotbar slot 1 and open your inventory. Convert the player slot to the current menu slot. Select the first entry, or pass 0 to clear the selection. This changes selection only.

```lua
local inv = Services.InventoryService
local slot = inv.GetContainerSlot(1)
if not slot then print("Open your inventory") return end
local bundle, reason = inv.GetBundle(slot)
if not bundle then print(reason or "No bundle") return end
if bundle.SelectableCount == 0 then print("Bundle is empty") return end
local sent, why = inv.SelectBundleItem(bundle, 1)
print(bundle.Items[1].Id, sent and "Selection requested" or why)
```

**Show only craftable recipes.** Keep the current open/closed state. Use false for the last argument to show all known recipes again. Other book types are FURNACE, BLAST_FURNACE and SMOKER.

```lua
local book = Services.CraftingService
local state = book.GetRecipeBookState()
if not state then print("Join a world first") return end
local sent, reason = book.SetRecipeBookSettings(state, "CRAFTING", state.Settings.CRAFTING.Open, true)
print(sent and "Filter requested" or reason)
```

**Pick the item under the crosshair.** In Creative, aim at a nearby block or entity. Run once from the launcher. The optional second argument requests extra data and defaults to false. A block from a coordinate lookup lacks the required targeting context.

```lua
local entities, blocks = Services.EntityService, Services.Blocks
local entity = entities.GetTarget()
local sent, reason
if entity then
  sent, reason = entities.PickEntity(entity, false)
else
  local block = blocks.GetTargetBlock()
  if not block then print("Aim at a nearby target") return end
  sent, reason = blocks.PickBlock(block, false)
end
print(sent and "Pick requested" or reason)
```

If you get `menu_changed` or `world_changed`, reopen the intended screen and read again. `state_changed`, `item_changed` or `target_changed` means the settings, stack or aim changed. `unchanged` means the requested value is already set. Empty the cursor on `cursor_busy`. Passing malformed arguments can raise a Lua error before any packet is sent.

### Keep waypoints per save

In singleplayer, points are scoped to the save directory and dimension. Renaming that directory changes the ID. Multiplayer uses the server address and dimension. To migrate a point, first join the correct dimension and inspect shared legacy names. They contain no world identifier. Change `copyName` only after checking the coordinates. Existing points stay intact.

```lua
local points = Services.WaypointService
local copyName = ""
local old = points.GetLegacy()
print("Shared points", #old)
for _, point in ipairs(old) do
  print(point.Name, point.Position)
  if point.Name == copyName and copyName ~= "" and not points.Get(copyName) then
    points.Add(copyName, point.Position)
    print("Copied", copyName)
  end
end
```

With the waypoints library, run `require("waypoints").RegisterCommands()`, then use `/wp legacy` and `/wp import base`. Import keeps the old list and skips existing names.

### Follow a player with a local sound

PlayOn follows an entity. Pass the entity, LocalPlayer or its numeric ID. PlayAt stays at one position. Volume defaults to 1 (0–4), pitch to 1 (0.5–2), looping to false. Match the numeric handle because other sounds from your script can finish first.

```lua
local sounds = Services.SoundService
local sound, why = sounds.PlayOn("entity.player.levelup", Services.Players.LocalPlayer, 0.5)
if not sound then warn(why) return end
local connection
connection = sounds.OnEnded:Connect(function(handle, reason)
  if handle == sound.Handle then
    print("Playback ended", reason)
    connection:Disconnect()
  end
end)
```

OnEnded reports `finished`, `removed`, `entity_removed` or `world_changed`. Call `sound:Remove()` to stop early. This signal covers the script's PlayAt and PlayOn sounds only.

### Color a local particle

The third argument is velocity in blocks per tick. Omit it or use nil for zero. Each component must be within −16 to 16. The fourth argument selects dust colors or a block. Use a Color3 or RGB integer, Scale from 0.01 to 4, and a block ID, Block or Enum. A particle can return nil and a reason, so check the first result before calling Remove.

```lua
-- A flame that rises above your head. Only you see it.
if not Services.PlayerService.InGame() then return end
local above = Services.PlayerService.GetPosition() + Vector3.new(0, 2.2, 0)
local render = Services.RenderService
render.SpawnParticle("minecraft:flame", above, Vector3.new(0, 0.05, 0))
render.SpawnParticle("dust_color_transition", above, nil, {
  Color = Color3.fromRGB(0, 200, 255), TargetColor = 0xFF8800, Scale = 1.5
})
render.SpawnParticle("block", above, nil, {Block = "minecraft:oak_planks"})
```

### Read the cost of your own script

Use Shift+F5 in the game editor for this saved script. Open the console after a few ticks. GetScriptProfile works in menus too. Enabled is false on a normal run and the timing list is empty. MemoryKiB covers the current Lua state. EventsDropped counts queue overflow. Compare MeanMs with MaxMs to distinguish typical work from spikes. Waits and debugger pauses are excluded.

```lua
local run = Services.RunService
local samples = 0
local connection = run.Heartbeat:Connect(function()
  samples = samples + 1
end)
waitTicks(5)
connection:Disconnect()
local profile = run.GetScriptProfile()
print("Samples", samples, "Profiling", profile.Enabled, profile.MemoryKiB)
for _, row in ipairs(profile.Callbacks) do
  print(row.Callback, row.Resumes, row.MeanMs, row.MaxMs)
end
```

## 6c. Packets

A packet is one message between your game and the server. `hookfunction` runs your function before a packet goes on. The packet
then goes on by itself, unless you say otherwise:

| In the function | What happens |
|---|---|
| nothing | The packet goes on. |
| `packet:Cancel()` | The packet is stopped for good. |
| `packet:Delay(0.5)` | The packet goes on half a second later. |
| `packet:Hold()` | The packet waits until you call `packet:Send()`. |
| `packet:Get("x")` | Read a field. `packet.Fields` has all of them. |
| `packet:Set("x", 5)` | Change a field before the packet goes on. |

### Cancel a packet

```lua
hookfunction(Enum.Packet.Attack, function(packet)
  packet:Cancel()
end)
```

Hit a mob in singleplayer. It takes no damage. Clear removes the hook. To remove it earlier, keep the result and call `Unhook`:

```lua
local hook = hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)
wait(5)
hook:Unhook()
```

### Delay packets

```lua
hookfunction(Enum.Packet.Attack, function(packet)
  packet:Delay(0.5)
end)
```

To send them when you want, hold them in a table. This keeps inventory clicks until you press V:

```lua
local waiting = {}
hookfunction(Enum.Packet.Container_Click, function(packet)
  table.insert(waiting, packet:Hold())
end)

Services.BindService.CreateBind({ bind = Enum.KeyCode.V, bindstart = function()
  for _, packet in ipairs(waiting) do packet:Send() end
  waiting = {}
end })
```

`packet:Cancel()` on a held packet throws it away. So do Clear and leaving the server.

### Send a packet

```lua
local packets = Services.PacketService
packets.Send(packets.InventoryPackets.SetHeldSlot, 3)

-- Any other packet, built from its fields:
packets.Resend(packets.Create("set_carried_item", { slot = 0 }, "out"))
```

`packets.GetFieldTypes("set_carried_item", "out")` lists the fields of a packet. A script can send 40 packets per tick.

### Good to know

* The name is `Enum.Packet.Attack` or `"attack"`. Type `Enum.Packet.` in the editor to see them all. `"*"` catches every packet.
* Some names exist in both directions. Add `"out"` (you send it) or `"in"` (the server sends it) as the third argument.
* Do not use `wait` inside the function. Use `packet:Delay` or `packet:Hold`.
* A name that matches nothing shows a warning in the console (F9).
* Your own client still plays the swing and the hit sound. `Services.EventService.OnAttack` with `event:Cancel()` stops the hit
  before a packet exists.
* A hook does not see packets sent by its own script, e.g. by `entity:Attack()`.

### Packet names

| You want to catch | Packet | Direction |
|---|---|---|
| You hit an entity. This is the packet that deals damage. Cancel it to stop the hit. | `attack` | out |
| Arm swing on a left click. Cancelling it hides the swing but the hit still counts. | `punch` | out |
| You right-click an entity, e.g. a villager. | `interact` | out |
| You use the held item, e.g. eat, throw or draw a bow. | `use_item` | out |
| You right-click a block with a hand: place, open or press. | `use_item_on` | out |
| You start, stop or finish mining, drop an item, swap hands, release an item or stab with a spear. | `player_action` | out |
| You move without turning. | `move_player_pos` | out |
| You move and turn. | `move_player_pos_rot` | out |
| You turn without moving. | `move_player_rot` | out |
| You start or stop sprinting, leave a bed or start gliding. | `player_command` | out |
| Your movement keys, jump and sneak changed. | `player_input` | out |
| Outgoing: you start or stop flying. Incoming: flight and speed set by the server. | `player_abilities` | both |
| You select a hotbar slot. | `set_carried_item` | out |
| You click a slot in a chest, inventory or other menu. | `container_click` | out |
| A menu closes. | `container_close` | both |
| You press a menu button, e.g. an enchantment. | `container_button_click` | out |
| You pick a villager offer. | `select_trade` | out |
| You click a recipe in the recipe book. | `place_recipe` | out |
| You send a chat message. | `chat` | out |
| You send a command. The text has no slash. | `chat_command` | out |
| You respawn or ask for statistics. | `client_command` | out |
| Sent every tick. | `client_tick_end` | out |
| Another player or mob swings an arm. | `swing_animation` | in |
| Your health and food changed. | `set_health` | in |
| An entity shows the hurt effect. | `hurt_animation` | in |
| An entity took damage, with its cause. | `damage_event` | in |
| Velocity of an entity. Knockback on you also comes this way. | `set_entity_motion` | in |
| An explosion, with your knockback. | `explode` | in |
| The server moves you, e.g. a teleport. | `player_position` | in |
| A message from the server or a plugin. | `system_chat` | in |
| A chat message from a player. | `player_chat` | in |
| The server opens a menu. | `open_screen` | in |
| All items of a menu. | `container_set_content` | in |
| One slot of a menu changed. | `container_set_slot` | in |
| One block changed. | `block_update` | in |
| Several blocks changed at once. | `section_blocks_update` | in |
| An entity appears. | `add_entity` | in |
| Entities disappear. | `remove_entities` | in |
| A sound at a position. | `sound` | in |
| Particles appear. | `level_particles` | in |
| World time. | `set_time` | in |

**Server rules.** Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain explicit permission. A local change or a successful send does not guarantee that a server accepts the action.

### Hook functions and metamethods

`hookfunction` also takes a function of `Services`. It replaces that function for your script and returns the old one:

```lua
local old
old = hookfunction(Services.ChatService.Send, function(text)
  print("sending", text)
  return old(text)
end)
```

`hookmetamethod(object, name, fn)` replaces a metamethod for every object of that kind, e.g. all blocks. `"__index"` runs when a field is
read, `"__newindex"` when it is set and `"__namecall"` when a method is called. `getnamecallmethod()` tells which method it is:

```lua
local block = Services.Blocks.GetTargetBlock()
if not block then return end
local old
old = hookmetamethod(block, "__namecall", function(self, ...)
  print("called", getnamecallmethod())
  return old(self, ...)
end)
block:Highlight()
```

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
local E = Services.EventService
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

* `warn("text")` writes a yellow line and the script goes on. `error("text")` raises an error. See **What happens after Execute?** for the difference between main code and callbacks.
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
-- W.SetSize(1280, 720)
-- W.SetPosition(100, 100)
-- W.Maximize() or W.Minimize() or W.Restore()
-- W.SetFullscreen(true)              -- like F11
print(W.GetInfo())                 -- {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}
```

Joining and leaving:

```lua
local G = Services.GameService
print(G.GetWorlds())
print(G.GetAddress(), G.IsSingleplayer())
-- Choose one action only after checking the world or address.
-- G.Leave()
-- G.JoinWorld("New World")
-- G.Connect("play.example.com", 25565)
-- G.Reconnect()
-- G.Quit() closes Minecraft.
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
-- After checking the target, use P.Attack(mob) or P.Interact(mob) directly.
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

The rules remain active until you remove them or use **Clear**. A PNG is drawn in menus, the
hotbar and other screens; in the hand and the world use another item's look.

## 6n. Item editor (ItemService)

Change an item like the editors in server plugins do: name and lore (`&` colours and `&#RRGGBB`), count, durability,
unbreakable, glint and enchantments (any level), or paste /give data:

```lua
local IS = Services.ItemService
local d = IS.GetItemData()             -- the held item (or IS.GetItemData(slot))
if not d then print("Hold an item first") return end
print(d.Id, d.Count, d.Name, d.Damage, d.MaxDamage, d.Unbreakable)
for _, e in ipairs(d.Enchantments) do print(e.Id, e.Level) end
print(d.Give)                          -- minecraft:diamond_sword[...] 1, ready for /give

print(IS.CanEditItems())               -- true in creative or in singleplayer
local apply = false                    -- only enable with a spare item in singleplayer
if apply and Services.GameService.IsSingleplayer() and IS.CanEditItems() then
  IS.EditItem({
    Name = "&6&lFire Sword", Lore = { "&7Burns", "&#FF8800orange" },
    Enchantments = { sharpness = 7, fire_aspect = 2 }, Unbreakable = true, Glint = true,
  })
  -- IS.GiveItem("minecraft:stick 1", 5) replaces slot 5.
end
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

Paths are relative to `scripts/workspace`. ReadFile returns nil for a missing file. Each text file is limited to **16 MiB in UTF-8** for reading and writing. AppendFile counts the existing bytes too. Oversized writes are rejected before truncating a file. Split large exports across files and use `pcall` to report write errors. Recursive listings walk at most 16 levels.

`FileService` reads and writes files in `scripts/workspace` (and only there). Paths are relative to it.

```lua
local F = Services.FileService
local path = "docs-sample.txt"
if not F.Exists(path) then
  F.WriteFile(path, "Find diamonds")
  F.AppendFile(path, " and build a house")
  print(F.ReadFile(path))
  F.Delete(path)
end
local cfg = F.LoadConfig("docs-prefs", { Range = 4, Enabled = true })
print(cfg.Range)
if not F.Exists("docs-prefs.json") then F.SaveConfig("docs-prefs", cfg) end
print(F.GetFolder())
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
if not it then print("Hold an item first") return end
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
-- A.SetName("Player1")               -- offline account only, in the main menu: the next world or server uses it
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
local villagers = Services.VillagerService
if villagers.IsTrading() then
  for i, t in ipairs(villagers.GetTrades()) do print(i, t.Output[1], t.Price, t.Uses .. "/" .. t.MaxUses) end
end
Services.SwarmService.OnMessage:Connect(function(text, from) print(from, text) end)
-- Services.SwarmService.Send("follow me")
```

## 7. Camera, including human-like aim

```lua
local cam = Services.CameraService
local block = Services.Blocks.GetTargetBlock()
local entity = Services.EntityService.GetNearest(12)
if block then
  cam.LookAt(block, 8)
  cam.WaitForRotation(2)
elseif entity then
  cam.Track(entity, 1, true)
  wait(2)
  cam.StopTracking()
end
print(cam.GetRotation())
```

Also: `SetFreecam(on, speed)`, `SetFreelook(on)`, `SetZoom(z)`, `SetDistance(d, clip)`, `SetNoHurtCam(on)`, `SetViewBobbing(on)`,
`WorldToScreen(pos)`, `GetState()`, `ResetAll()`. Moving the mouse yourself cancels a scripted rotation.

Silent look: the player turns to a target (head, body, hits, item use, and W walks toward it), while the camera
stays where you look. In F5 you see the head and body turn. An entity target is followed while it moves. It lasts
until it is cleared, replaced, its seconds pass, or the script ends.

```lua
local cam = Services.CameraService
local target = Services.EntityService.GetNearest(12) or Services.Blocks.GetTargetBlock()
if target then
  cam.SilentLookAt(target, 2, 10)
  print("Turning", cam.IsSilentTurning())
  wait(2)
  cam.ClearSilentLook()
end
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
`Enum.UserInputType.MouseButton1`. Read input for shortcuts. For actions, call a service directly.

**With a window open.** Minecraft ignores key bindings while a window (inventory, chest, chat) is open. A script can
change that:

```lua
local U = Services.UserInputService
U.SetMenuInput(true)     -- walking, jumping, attack and mining, use, hotbar keys keep working with a window open
U.SetMissDelay(false)    -- a left click on air no longer blocks attacking and mining for half a second
-- both end with the script; U.IsMenuInput(), U.IsMissDelay()
```

`CloseScreen()` closes the open window and `GetOpenScreen()` names it.

## 8. Cookbook: complete scripts

For shorter editable projects, open **Docs → Recipes** or **Quick recipes** in LUANCHER-FULL.md. Try a menu with two switches, saved settings, a coordinate HUD, slot changes, chat notifications, a packet preview, an animated GLB hat or an HTTP response.

Paste each recipe into a new file and choose **Execute**. They are written to be read, so change the numbers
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
    if not before then eating = false return end
    items.InteractStart(food)                     -- holds "use" with that item, even with a menu open
    local started = os.clock()
    while ps.InGame() and ps.GetHunger() <= before and os.clock() - started < 3 do wait(0.1) end
    if not ps.InGame() then eating = false return end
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

## HTTP and JSON

`Services.HttpService` supports HTTP and HTTPS with no automatic cookies. GET, HEAD, POST, PUT, PATCH and DELETE are available. The request body and response body each have an **8 MiB** limit. Request headers fit in **64 KiB** of UTF-8 JSON. At most **16 requests per script** can be pending. Await or cancel outstanding work before starting more.

The connection timeout is 10 seconds. The whole exchange has 20 seconds including DNS, up to 4 redirects and the response body. HTTPS cannot redirect to HTTP. Redirects to a different origin only allow a bodyless GET or HEAD, drop custom headers and reject local destinations. Requests can wait for network I/O, so keep them out of synchronous packet hooks. Never put a secret in a public script or log.

**Cancel a slow request.** Request returns an HttpRequest immediately. Poll returns nil while pending. Await yields until a response is ready. Cancel returns true once if it discards a pending request. It cannot undo work already accepted by a remote server.

```lua
local job = Services.HttpService.Request({Url = "https://example.com/"})
wait(2)
if not job:Poll() then job:Cancel() end
local response = job:Await()
if response.Cancelled then print("Cancelled") return end
print(job.Status, response.StatusCode, response.ByteLength)
```

A cancelled request has StatusCode 0 and Cancelled set to true. With `Binary = true` the Body is base64. On success `response:ReadBytes(1, 16)` gives up to 16 raw bytes, starting at byte 1. Each call reads at most 65536 bytes. See **Recipes → Cancel a slow download** for a complete example.

**Try JSON locally.** GenerateGUID returns an uppercase ID with braces by default. UrlEncode escapes one URL component.

```lua
local http = Services.HttpService
local text = http.JSONEncode({ id = http.GenerateGUID(false), title = "Blue hat" })
local ok, item = pcall(http.JSONDecode, text)
if ok then print(item.id, "?title=" .. http.UrlEncode(item.title)) else warn(tostring(item)) end
```

**Read text.** HttpGet and GetAsync wait and raise an error for unsuccessful responses. For background work, HttpGetAsync takes a callback with a boolean and text. HttpGetJson also decodes JSON.

```lua
local http = Services.HttpService
local ok, text = pcall(http.HttpGet, "https://example.com/")
if ok then print(text:sub(1, 80)) else warn(tostring(text)) end
-- http.GetAsync(url) also waits for the response.
```

**Inspect the response.** Get, Post and RequestAsync wait for a response table. Success means HTTP 2xx. A transport failure can return status 0. Header keys are lowercase. Invalid arguments can raise an error before a request starts.

```lua
-- GET by default. Change the URL and method only for your own endpoint.
local http = Services.HttpService
local ok, r = pcall(http.RequestAsync, {
  Url = "https://example.com/", Method = "GET", Headers = { Accept = "text/html" }
})
if not ok then warn(tostring(r)) return end
if r.Success then print(r.Body:sub(1, 80)) else warn(r.StatusCode, r.StatusMessage) end
```

**Send a payload.** Supply an endpoint you control. A table body becomes JSON. PostAsync returns text, PostJson attempts to decode the reply, and both raise on non-2xx.

```lua
local url = ""
local http = Services.HttpService
local request = { Url = url, Method = "POST", Body = { score = 10 } }
if url == "" then print(http.JSONEncode(request.Body)) return end
local ok, r = pcall(http.RequestAsync, request)
if not ok then warn(tostring(r)) return end
print(r.StatusCode, r.Success and r.Body or r.StatusMessage)
```

### Rare drop alert to Discord

Keep your webhook URL private. This example previews one alert locally until you set the URL. The first boolean from pcall means the Lua call finished. SendWebhook returns a separate success flag.

```lua
local url = ""
local connection
connection = Services.ItemService.OnItemAmountChange:Connect(function(old, new, item)
  if new <= old or not item or item.Id ~= "minecraft:diamond" then return end
  connection:Disconnect()
  local message = "Diamonds gained: " .. (new - old)
  if url == "" then print(message) return end
  spawn(function()
    local ok, sent, err = pcall(Services.HttpService.SendWebhook, url, message)
    if not ok then warn(tostring(sent)) elseif not sent then warn(err) end
  end)
end)
```

## 9. Troubleshooting

| Symptom | First check |
|---|---|
| A target is nil | Enter a world, aim at a loaded target and guard the result with an if. |
| A callback prints twice | Each Execute adds a connection. Disconnect it or use Clear before retesting. |
| The UI is missing | Check Parent, Visible, Enabled, ShowOn and Size. Free the cursor to interact. |
| A model fails to load | Check the relative path, OBJ sidecars and PNG names in scripts/workspace. |
| Changes persist | Clear cannot reverse file writes, messages or completed server actions. |

### Common errors

Open **Docs → What can go wrong?** or paste a console message into the Reference search. Start with the first error in the console. Match the message after the file and line number. Some entries show the stable part of a longer message. Lowercase codes are returned as the second result on refusal. Check the value passed on that line, fix one cause and run again. In the in-game editor F8 visits the error in the current file.

| Engine message or fragment | Meaning | Fix |
|---|---|---|
| `Connect: expected a function` | The signal received a result or nil. | Pass `button.Activated:Connect(refresh)`. Writing `refresh()` calls it immediately. |
| `spawn: expected a function` | The worker was called before scheduling. | Use `spawn(function() wait(1) print("Ready") end)`. |
| `expected Enum.Events.X or a name for your own event` | The event key is empty or has the wrong type. | Use a member of Enum.Events or a nonempty string such as `"LowHealth"` for a custom event. |
| `GetBlock: expected a Vector3 or x, y, z` | One or more coordinates are missing or non-numeric. | Pass `Services.PlayerService.GetBlockPosition()` or three numbers. |
| `Create: unknown class` | This UI class name is unavailable. | Use exact case, e.g. `Services.InstanceService.Create("TextLabel", gui)`. |
| `Parent: expected a UI object, game.UserInterface or nil` | Parent received a name or an invalid object. | Create a LocalGui and pass the returned object as the parent. |
| `AnchorPoint: expected Vector2.new(x, y)` | The alignment point has the wrong type. | Use `Vector2.new(0.5, 0.5)` for the center. Size and Position take UDim2. |
| `Options: expected a list of strings` | The dropdown options are not a table. | Use `picker.Options = {"Head", "Body"}`. |
| `was destroyed (Destroy)` | A callback still uses a deleted control. | Disconnect its update listener before Destroy and create a fresh control next time. |
| `requires itself (circular require)` | A module imports itself, possibly through another module. | Move shared functions into an independent third module. |
| `The script ran too long in one tick` | Work exceeded the time or memory budget. | Yield with `waitTicks(1)` in long loops and bound stored lists. |
| `Hooks must be quick and cannot wait().` | A synchronous hook exceeded its budget. | Copy only the needed values and process them later outside the hook. |
| `PacketService: limit 40 packets per tick` | Send and Resend used the shared allowance. | Remove duplicate listeners and stop repeated sends. |
| `GetField: give a field name` | The name is empty or missing. | Inspect GetFieldTypes for the direction, then pass the exact key as a string. |
| `Http: expected a URL string` | The URL argument is missing or has the wrong type. | Pass the URL string to Get. For RequestAsync use a table with a Url field. |
| `JSONDecode: expected a string` | A whole response or an already decoded value was passed. | Check response.Success and decode response.Body once. HttpGetJson already decodes it. |
| `ModelService.Load: use a relative path inside scripts/workspace` | The path is absolute or escapes the workspace. | Keep the models/ prefix and omit the workspace root. |
| `ModelService.Load: expected an .obj or .glb file` | The selected asset is not a supported model. | Select the OBJ itself with its MTL and PNG nearby, or use GLB. |
| `Model.AttachTo: join a world first` | The player is unavailable in the menu. | Check IsInGame and wait for RunService.WorldJoined if needed. |
| `Model.AttachTo: model has been unloaded` | Unload released the model. | Load it again before attaching. Remove only the attachment when reusing the model. |
| `Attachment.Set: attachment has been removed` | Set received a stale attachment. | Call AttachTo again and store its new return value. |
| `Model.PlayAnimation: expected a clip name from GetAnimations()` | A clip name is missing or empty. | Check that the clips list is nonempty, then pass `clips[1].Name`. |
| `Signal.Wait: cannot wait in a synchronous hook` | A packet hook must finish before the game can continue. | Decide immediately and defer other work to a regular event. |
| `PacketService: expected a packet from GetPackets or Create, or its Id` | Resend got something else. | Pass the packet returned by `Services.PacketService.Create`. |
| `Http: too many requests at once` | This script has 16 pending requests. | Await pending work or call `job:Cancel()` on requests you no longer need. |
| `Http: cookie headers are not supported` | A request included a cookie header. | Remove that header. Choose an endpoint that does not require cookies. |
| `Http: the body is larger than 8 MiB` | The request body is over the byte limit. | Send a smaller payload. Measure encoded bytes before submitting. |
| `Http: request headers exceed 64 KiB` | The UTF-8 header JSON is too large. | Remove unnecessary headers. Keep data in the body. |
| `Expected a relative path inside scripts/workspace` | A path escapes the workspace. | Use a relative name such as `settings/hud.json`. |
| `FileService: the resulting file would exceed 16 MiB (UTF-8)` | The new contents, including previously appended text, exceed the per-file limit. | Start a new file before the next write. |
| `ModelService: unknown option` | A model option is misspelled or unavailable in this build. | Check `Model:AttachTo` for the exact keys and case. Use Offset for manual clearance. |
| `Model and related files exceed 16 MiB` | Combined geometry, materials and images are too large. | Reduce mesh complexity or downsize textures before importing again. |
| `expected an offset from 0 to 65535` | A page starts outside the scan range. | Begin at 0 and use the returned nextOffset until nil. |
| `expected a limit from 1 to` | The requested page is empty or too large. | Omit limit to use the service default. GetRecipeBook accepts at most 128. |
| `SetCrafterSlot: expected a Crafter snapshot from GetStation()` | The open station has the wrong type or no supported menu exists. | Open a Crafter, call `Services.InventoryService.GetStation()` and check Type. |
| `SelectBundleItem: expected an index from 1 to SelectableCount, or 0 to clear` | The selected bundle entry is unavailable. | Refresh with `Services.InventoryService.GetBundle(slot)` and check SelectableCount. |
| `SetRecipeBookSettings: unknown book type` | The requested kind has no settings. | Check `state.Settings.CRAFTING` or use FURNACE, BLAST_FURNACE or SMOKER. |
| `PickBlock: expected the block from GetTargetBlock() or OnTarget` | A coordinate lookup lacks the crosshair context. | Aim at the block and read `Services.Blocks.GetTargetBlock()` immediately before picking. |
| `menu_changed` | The action returned false because the current menu no longer matches the original one. | Read a new snapshot and confirm the intended slot before acting. |
| `world_changed` | The saved context belongs to a different world. | Discard targets on world change. Read again after joining. |
| `target_changed` | The crosshair moved or the target changed identity. | Read the target again. Avoid caching it across waits. |
| `state_changed` | The menu revision, slot state or recipe filter changed. | Recheck the new state and skip any action that is no longer needed. |
| `item_changed` | The bundle or its selected stack changed. | Read the slot and selection again before making a new choice. |
| `RequestCommandSuggestions: expected a single /command up to 256 characters` | The prefix is missing, too long or contains a control character. | Start with / and send one short line. Never include a secret. |
| `ReadBytes expects signed bytes` | The packet field is not a signed byte array. | Check its type, then try `chunkData.buffer` on a captured chunk. |
| `Measure needs live packets from GetPackets or GetPage` | A summary or file record lacks live IDs, classes or directions. | Measure a fresh page's Packets before exporting it. |
| `Expected a unit quaternion` | A rotation has the wrong length. | Supply X, Y, Z and W with a sum of squares of 1. Identity is `{X=0,Y=0,Z=0,W=1}`. |
| `SpawnParticle: expected Scale from 0.01 to 4` | The scale is outside the supported range. | Try `{Scale=1}` as the fourth argument. |
| `TabIndex: expected an integer` | The focus order is fractional or outside the supported range. | Use 0 for default order or -1 to skip the control. |
| `GetSelection: expected a TextBox` | Another control has keyboard focus or the wrong receiver was used. | Store the TextBox itself and call `box:GetSelection()` on it. |
| `Expected a variable, not flag, or a scalar comparison such as count >= 5` | The conditional breakpoint uses unsupported syntax. | Compare one local variable with a literal. For a table field, first assign it to a local. |

## 10. Running code from the launcher or VS Code

While the game runs, the mod listens on `127.0.0.1` only, with a random port and a secret token written to
`<instance>/luancher-bridge.json`. The launcher's Scripts tab (**Execute**, **Clear**) and Console tab (**Lua prompt**),
and the Luancher VS Code extension use it to execute code, clear changes and stream the Lua log.

### VS Code

Install `extensions/luancher-lua-<version>.vsix` from the repository (Extensions view, `...`, Install from VSIX). It gives:

* the languages **mLua**, **mPy** and **mBlock** with their icons. A `.lua` or `.py` file that uses the Luancher API
  (`Services.`, `Enum.`, `Color3.new`, a Luancher library) or lives in an instance's `scripts` folder opens as mLua /
  mPy by itself (setting `luancher.detectLanguage`; the right click menu switches back);
* completions, hovers with examples, signatures and checks for `Services.X` and `Enum.X` names. For `local p = Services.PacketService`, type `p.Creat()` and use the quick fix to select `Create`.
* **the block editor**: `.mblock`, `.block` and `.blocks.lua` files open as blocks, the same blocks as in the launcher
  (drag them from the categories, Tidy up, Show Lua, Run). A Lua file can become blocks: right click, Convert this
  script to blocks;
* **the debugger**: breakpoints in the gutter, Ctrl+F5 (or Run and Debug, "Run in Minecraft") runs the script in the
  game; when it stops, VS Code shows the line, the variables (locals, upvalues) and the call stack; Continue, Step and
  Stop work like in the launcher;
* the status bar (connection, Execute, Clear), **CodeLens** Execute / Debug / Clear above every script, a
  **colour picker** on `Color3.fromRGB` / `Color3.new` / `Color3.fromHex`, **go to definition** on `require("name")` and
  on your functions, the **outline** (functions, chat commands, binds, events),
  **New script from a template** and snippets (`ltick`, `lcommand`, `ltoggle`, `lwindow`, `limage`, `lrequire`...);
* Optional **Run on save** (`luancher.runOnSave`, off by default) executes saved instance scripts. Use **Luancher: Toggle run on save** or the active status bar indicator. This is separate from `scripts/autorun/`.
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

No `io`, no `os.execute`, no bytecode loading, review JavaService and ModService calls before execution. A single resume may run at most 100 ms, memory is limited to 64 MB.
`require` reads `.lua` and `.mlua` modules from the scripts folder. Note that fly, speed, reach, packets, aura and
x-ray break the rules of most servers; use them in singleplayer or where the server owner allows it.

## All methods

Every method you can call on an object, with a colon: `block:Break()`, `packet:Cancel()`, `entity:Attack()`. Select one in **Docs → Reference** for an example.

### attachment

| Method | What it does |
|---|---|
| `attachment:Set(opts)` | Update Offset, Rotation, Scale, Color, Transparency or HideInFirstPerson on this attachment. |
| `attachment:Remove()` | Detach this instance while keeping the model loaded. Safe to repeat. |

### billboard

| Method | What it does |
|---|---|
| `billboard:SetTarget(target, y?, z?)` | Follow an entity or ID, block, Vector3 or x, y, z coordinates. |
| `billboard:Remove()` | Remove the billboard. |
| `billboard:Destroy()` | Alias of Remove. |

### bind

| Method | What it does |
|---|---|
| `bind:Delete()` | bind:Delete(): removes it. bind:SetEnabled(on): pauses it (an active Hold / Toggle bind ends). |
| `bind:SetEnabled(on)` | Turn the bind on or off without removing it. |
| `bind:IsActive()` | bind:IsActive(): true while a Hold bind is held or a Toggle bind is on. |
| `bind:SetActive(on)` | bind:SetActive(on): switches a Toggle bind by code (runs bindstart / bindend). |
| `bind:Trigger()` | bind:Trigger(): runs bindstart now, as if the key was pressed. |
| `bind:SetKey(key)` | bind:SetKey(key): moves the bind to another key or mouse button. |

### block

| Method | What it does |
|---|---|
| `block:ResetTransparency()` | Make the block look normal again after SetTransparency. |
| `block:Delete()` | Hide the block on your screen and walk through it. The server keeps it. Undo with UnDelete. |
| `block:UnDelete()` | Bring back a block hidden with Delete. |
| `block:Refresh()` | Read the block again at the same coordinates and return this object. |
| `block:Highlight(color)` | Draw an outline around the block until Unhighlight. Color is optional. |
| `block:Unhighlight()` | Remove the outline. |
| `block:Interact()` | Right-click the block, e.g. open a chest or press a button. |
| `block:GetBreakTime()` | block:GetBreakTime(): seconds to mine it with the held item (nil = can't be mined). |
| `block:PacketMine(extraTicks?)` | block:PacketMine(extraTicks?) sends START, then STOP only for slower blocks. A change of tool or target aborts the pending dig. Returns true if the client observes air within two ticks of the last packet. A fast generator can replace the block before this is visible. Call again on a fresh block to send a new START. |
| `block:PacketMineStart()` | block:PacketMineStart() sends a single START immediately. Repeat START for every new one-hit block. If you just changed hotbar slots, waitTicks(1) first so the server knows which item you hold. |
| `block:PacketMineStop()` | Send the packet that finishes digging this block. |
| `block:PacketMineAbort()` | Send the packet that cancels digging this block. |
| `block:Place(options?)` | block:Place(options?): places the held block here. Against a neighbouring block, or right in the air when there is none (airplace). options: {Face = "up" / "down" / "north" / "south" / "east" / "west", Offhand = true, Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach. |
| `block:Break(timeout?)` | Break(timeout?) returns whether the client sees air after mining for at most timeout seconds (default 10). The client can predict removal before the server replies. Changing the tool or target aborts the attempt. |
| `block:DistanceTo(o)` | Distance in blocks to a position, block or entity. |
| `block:GetNeighbor(face)` | Adjacent block in the given direction, for example "north". |
| `block:GetNeighbors()` | Map with keys up, down, north, south, east and west. |
| `block:Above()` | The block above this one. |
| `block:Below()` | The block below this one. |
| `block:Undelete()` | Alias of UnDelete. |

### bossBar

| Method | What it does |
|---|---|
| `bossBar:Remove()` | Remove this local bar. |
| `bossBar:Destroy()` | Alias of Remove. |

### color

| Method | What it does |
|---|---|
| `color:Lerp(o, t)` | A color between this one and another. 0 is this one, 1 the other. |
| `color:ToHex()` | The color as text such as "#3DDC84". |

### connection

| Method | What it does |
|---|---|
| `connection:Disconnect()` | Stop listening. Calling this again is safe. |

### dialog

| Method | What it does |
|---|---|
| `dialog:IsOpen()` | dialog:IsOpen(): true while your dialog is on screen. |
| `dialog:Close()` | dialog:Close(): closes it (no button runs). |

### drawing

| Method | What it does |
|---|---|
| `drawing:Remove()` | Remove this 3D drawing. |
| `drawing:Destroy()` | Alias of Remove. |

### entity

| Method | What it does |
|---|---|
| `entity:Refresh()` | Refresh this entity in place. False means it could no longer be found. |
| `entity:ResetData(dataType)` | ResetData(dataType): undo what code changed on this entity (Enum.DataType.Hitbox, "Glow", "Highlight", "Billboard", "All"). |
| `entity:IsAlive()` | IsAlive() returns false for a dead or unloaded entity. |
| `entity:Attack()` | Hit the entity with the held item. |
| `entity:Interact()` | Right-click the entity, e.g. trade with a villager. |
| `entity:LookAt(speed)` | Turn your view toward the entity. |
| `entity:Highlight(color)` | Draw an outline around the entity until Unhighlight. Color is optional. |
| `entity:Unhighlight()` | Remove the outline. |
| `entity:Glow(on, color?)` | entity:Glow(on, color?): the glow outline, seen through walls. With a color (Color3) the outline has that color (Chams). |
| `entity:GetExplosionDamage(pos, power)` | entity:GetExplosionDamage(pos, power): damage an explosion at pos would do to this entity (see WorldService). |
| `entity:DistanceTo(o)` | Distance in blocks to a position, block or entity. |
| `entity:PredictPosition(seconds?)` | entity:PredictPosition(seconds): where the entity will be if it keeps its velocity (for aiming at moving targets). |
| `entity:IsLookingAt(target?, maxAngle?)` | entity:IsLookingAt(target?, maxAngle?): true when the entity looks at target (a position, block or entity; you by default) within maxAngle degrees (default 15). |

### event

| Method | What it does |
|---|---|
| `event:Cancel()` | event:Cancel() / event:UnCancel() / event:IsCancelled(): the same as the EventService functions. |
| `event:UnCancel()` | Undo a cancellation. A delayed call may replay an action while its stored data is available. |
| `event:IsCancelled()` | Read the cancellation state for this dispatch. |

### face

| Method | What it does |
|---|---|
| `face:LookAt(speed?)` | face:LookAt(speed?): turns the camera to the face's AimPoint (speed as CameraService.LookAt). |
| `face:SilentLookAt(seconds?, speed?)` | face:SilentLookAt(seconds?, speed?): the player (not the camera) turns to the AimPoint, see CameraService.SilentLookAt. |

### ghostInventory

| Method | What it does |
|---|---|
| `ghostInventory:Close()` | Close the local menu. |
| `ghostInventory:IsOpen()` | True while the local menu is on screen. |

### hitbox

| Method | What it does |
|---|---|
| `hitbox:Reset()` | Restore the original box. |
| `hitbox:ResetSize()` | Restore the original dimensions. |
| `hitbox:SetSize(size)` | Set dimensions with a Vector3. |
| `hitbox:Show(color?)` | Show the box locally. |
| `hitbox:Hide()` | Hide the box. |

### httpRequest

| Method | What it does |
|---|---|
| `httpRequest:Cancel()` | Discard a pending request. True on successful cancellation. |
| `httpRequest:Poll()` | Response or nil while pending. |
| `httpRequest:Await()` | Yield until completion or cancellation. |

### httpResponse

| Method | What it does |
|---|---|
| `httpResponse:ReadBytes(first?, count?)` | Binary responses only. Raw string starting at byte 1 by default, up to 65536 bytes per call. |

### element

| Method | What it does |
|---|---|
| `element:Destroy()` | Destroy the instance and its descendants. Use IsDestroyed before accessing a stale reference. |
| `element:GetChildren()` | List of the direct children. |
| `element:GetDescendants()` | List of all children, their children and so on. |
| `element:FindFirstChild(name, recursive?)` | First child with this Name, or nil. Pass true to search deeper. |
| `element:FindFirstChildOfClass(cls)` | First child of this class, or nil. |
| `element:WaitForChild(name, timeout?)` | Wait until a child with this Name exists and return it. Returns nil after the timeout. |
| `element:ClearAllChildren()` | Destroy every child. |
| `element:IsA(cls)` | IsA("Frame"), IsA("Gui") (LocalGui / MinecraftGui / WorldGui), IsA("Element") (anything drawn inside a gui), IsA("Modifier") (Corner, Stroke, Gradient, Padding), IsA("Instance") (everything). |
| `element:GetProperties()` | GetProperties(): every property and its value (a copy). |
| `element:GetFullName()` | Path of names from the root, separated by dots. |
| `element:GetPropertyChangedSignal(prop)` | Get a Signal for one property. Read its new value from the instance in the callback. |
| `element:GetVisibleRows(rowHeight, count, overscan?)` | GetVisibleRows(rowHeight, count, overscan?) returns the inclusive one-based range of fixed-height rows in a ScrollingFrame, or 1, 0 before layout or when empty. Set CanvasHeight to rowHeight * count. |
| `element:IsFocused()` | IsFocused() returns true if this control has keyboard focus. |
| `element:GetSelection()` | GetSelection() returns anchor, cursor and selected text. Positions start at 1 and count Unicode code points. |
| `element:SelectText(anchor, cursor?)` | SelectText(anchor, cursor?) selects up to but excluding cursor. A single position collapses the selection. |
| `element:CaptureFocus()` | CaptureFocus() gives an interactive control keyboard focus. |
| `element:ReleaseFocus()` | ReleaseFocus() releases this control's keyboard focus. |
| `element:IsDestroyed()` | True after Destroy. |
| `element:Clone()` | Copy the element with its children. Set Parent to show it. |
| `element:Remove()` | Alias of Destroy. |

### item

| Method | What it does |
|---|---|
| `item:IsDamageable()` | Durability: item.Durability (uses left), item.MaxDurability, item.Damage and item.DurabilityPercent are fields. item:GetDurability() -> left, max, percent (nil for items that do not wear out or are unbreakable). item:IsDamageable(), item:IsLowDurability(percent?) (default 10 %). |
| `item:GetDurability()` | Uses left, the maximum and percent left. Nil for items that do not wear out. |
| `item:IsLowDurability(percent?)` | True at or under this percent of durability (10 by default). |
| `item:Drop(all?)` | Drop(all?) throws one item or the whole stack from its slot. Returns whether the click was sent. |
| `item:Equip(hotbar)` | Put the item in your hand. |
| `item:MoveTo(slot, count)` | Move the item to another slot. |
| `item:CountAll()` | How many of this item you carry in total. |
| `item:IsArmor()` | True for armor. |
| `item:IsFood()` | True for food. |
| `item:IsTool()` | True for tools. |
| `item:IsWeapon()` | True for weapons. |
| `item:Select()` | puts it in your hand (hotbar slot, or swaps it into the hotbar). Returns true when it is held. |
| `item:Interact()` | selects it and uses it (right click). |
| `item:Hit()` | selects it and attacks with it (left click). |
| `item:InteractStart()` | selects it and starts holding use (bow, food, shield). |
| `item:InteractStop()` | lets go of use. |
| `item:Refresh()` | the item in its slot now. |

### object

| Method | What it does |
|---|---|
| `object:Call(name, ...)` | Java proxy returned by ModService. |
| `object:Get(field)` | Java proxy returned by ModService. |
| `object:Set(field, value)` | Java proxy returned by ModService. |
| `object:GetClassName()` | Java proxy returned by ModService. |
| `object:ToString()` | Java proxy returned by ModService. |
| `object:IsClass()` | Java proxy returned by ModService. |
| `object:GetMembers()` | Java proxy returned by ModService. |
| `object:ToTable()` | Java proxy returned by ModService. |
| `object:Release()` | Java proxy returned by ModService. |

### localEffect

| Method | What it does |
|---|---|
| `localEffect:Remove()` | Remove() stops this local sound or particle. Returns false if it has already ended or been removed. |

### model

| Method | What it does |
|---|---|
| `model:AttachTo(entity, part, opts?)` | AttachTo(entity, part, opts?) returns a local Attachment. Use Services.Players.LocalPlayer or another entity and Enum.BodyPart.Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back. Options are Offset (Vector3 in blocks), Rotation (Vector3 in degrees), Scale (0.000001 to 1024), Color (Color3), Transparency (0-1) and HideInFirstPerson (default true). FitEquipment adds room for worn gear. HideWhenSleeping hides the model during sleep. Both default to false. The living target must support render layers. The attachment follows its UUID across respawns and portals. Positive Y is up, positive Z is forward. Each Offset component must be between -1024 and 1024 blocks. |
| `model:GetAnimationProgress()` | GetAnimationProgress() returns Name, Time and Duration in seconds, Progress (0 to 1), Loop, Speed, Playing and Finished. Returns nil in the rest pose, including after StopAnimation(). |
| `model:GetAnimationEndedSignal()` | GetAnimationEndedSignal() returns a Signal that fires with the clip name on natural completion. Connect before PlayAnimation. Pausing and stopping do not fire it. Loops only end for zero-duration clips. Wait returns no values on stop, death or world change. Unload disconnects the signal. |
| `model:GetAnimations()` | GetAnimations() returns a list of {Name, Duration} clips in seconds, empty for a static model. |
| `model:PlayAnimation(name, loop?, speed?)` | PlayAnimation(name, loop?, speed?) restarts a GLB clip on every attachment of this model. Returns nothing. Loop defaults to true. Speed defaults to 1, with 0 for pause and 16 for the maximum speed. |
| `model:SetAnimationSpeed(speed)` | SetAnimationSpeed(speed) changes playback without restarting the current clip. Use 0 to pause or 1 to resume. Accepts 0 to 16. Returns nothing. |
| `model:StopAnimation()` | StopAnimation() restores the rest pose on every attachment of this model. Returns nothing. |
| `model:Unload()` | Detach all instances and release the model. Safe to repeat. |

### packet

| Method | What it does |
|---|---|
| `packet:Get(field)` | Read one field of the packet by name. |
| `packet:Set(field, value)` | Change one field before the packet goes on. |
| `packet:Cancel()` | packet:Cancel(): the packet is dropped (not sent / not handled by the game). A held packet is thrown away. |
| `packet:IsCancelled()` | True when a hook stopped this packet. |
| `packet:ToString()` | The packet as readable text with all its fields. |
| `packet:Hold()` | packet:Hold(): stop the packet and keep it until packet:Send(). Call it inside the hook. Put packets in a table to send them together later. Clear, a disconnect or changing servers forgets them unsent. |
| `packet:Send()` | packet:Send(): let a held packet go now, with changes made by Set before Hold. Works once. Returns false if it is already gone. |
| `packet:Delay(seconds)` | packet:Delay(seconds): stop the packet and send it by itself after this time. Call it inside the hook. |

### hook

| Method | What it does |
|---|---|
| `hook:Unhook()` | Remove the hook. Clear does this for you. |
| `hook:SetEnabled(on)` | Pause the hook with false, resume it with true. |

### rule

| Method | What it does |
|---|---|
| `rule:Remove()` | rule:Remove(): the item looks normal again. |
| `rule:Destroy()` | Alias of Remove. |

### savedScreen

| Method | What it does |
|---|---|
| `savedScreen:Restore()` | saved:Restore(): show the window again without asking the server. Returns false after changing worlds or dying. The server does not reopen it. If the server closed the container meanwhile, clicks in it do nothing there. |
| `savedScreen:Discard()` | saved:Discard(): forget the window. One script can keep 16. |

### signal

| Method | What it does |
|---|---|
| `signal:Connect(fn)` | Register fn and return a Connection. Call Connection:Disconnect to release it. |
| `signal:Once(fn)` | Disconnect immediately before the first callback. Returns a Connection. |
| `signal:Wait(timeout?)` | Yield until the next event and return its arguments. Timeout is in seconds. |
| `signal:Fire(...)` | Notify all current connections with the supplied arguments. |
| `signal:DisconnectAll()` | Remove all listeners from this signal. The signal can be used again. |
| `signal:HasConnections()` | True while at least one callback is connected. |

### tween

| Method | What it does |
|---|---|
| `tween:Play()` | Start the transition. |
| `tween:Cancel()` | Stop the transition where it is. |
| `tween:Pause()` | Alias of Cancel. |

### uDim2

| Method | What it does |
|---|---|
| `uDim2:Lerp(o, t)` | A value between this one and another. 0 is this one, 1 the other. |

### vector

| Method | What it does |
|---|---|
| `vector:Lerp(o, t)` | A point between this one and another. 0 is this one, 1 the other. |

### vector

| Method | What it does |
|---|---|
| `vector:Dot(o)` | Dot product with another vector. |
| `vector:Cross(o)` | Cross product with another vector. |
| `vector:Lerp(o, t)` | A point between this one and another. 0 is this one, 1 the other. |
| `vector:DistanceTo(o)` | Measure straight-line distance to another Vector3. |
| `vector:Floor()` | The same vector with whole numbers, rounded down. |

## How the server sees it

In a private vanilla 26.3 world, run one example at a time. Watch F9, then Clear. A hook sees a packet before delivery. A name matches a fragment. `Move_Player_Pos` also catches `Move_Player_Pos_Rot`. Registering both can run your change twice. Check `p.Name` inside one hook for an exact match.

### Flight counts server ticks

A tick is one game step, usually 1/20 second. With normal gravity and flight disallowed, unsupported hovering can disconnect you after more than 80 server ticks. A drop of exactly 0.03125 blocks still counts as hovering. Support, flight permission and effects also matter. Jump and compare heights. These are client steps, not the server counter.

```lua
local last
hookfunction(Enum.Packet.Move_Player_Pos, function(p)
  local y = p:Get("y")
  if last then print("Vertical step", y - last) end
  last = y
end)
```

### Landing includes the last drop

Walk down a step. The server adds downward travel before checking the ground flag. By default, on a normal block, four blocks cost one health point. Claiming a landing mid-fall can apply damage immediately. A rotation can carry that flag too.

```lua
local last
hookfunction("move_player", function(p)
  local ground = p:Get("onGround")
  if ground ~= last then print("Ground flag", ground) end
  last = ground
end, "out")
```

### Mining starts with START

Mine dirt, then break a flower. START can break a block immediately. Otherwise the server tracks the position and progress. STOP for that position finishes at 70% progress or can schedule a later break. A new instant break needs a fresh START. Stay in reach. Other actions such as dropping an item also use this packet.

```lua
hookfunction(Enum.Packet.Player_Action, function(p)
  print("Dig action", p:Get("action"), p:Get("sequence"))
end)
```

### Lag can group client ticks

Several client steps can arrive in one server tick. A drop followed by a rise can leave the flight check seeing only the rise. Two positions before a client tick ends can disconnect you. Never hold or cancel tick markers. This counts the first three markers sent, not server ticks.

```lua
local n = 0
hookfunction(Enum.Packet.Client_Tick_End, function()
  n = n + 1
  if n <= 3 then print("Client tick", n) end
end)
```

### Prediction can be wrong

Place a block. Your game may draw it before the server decides. An acknowledgement covers actions through a sequence number. It does not prove success. Read the block again after updates. A delayed hit can miss if the target moves. A delayed chest click is ignored after that menu closes.

```lua
hookfunction(Enum.Packet.Block_Changed_Ack, function(p)
  print("Processed through", p:Get("sequence"))
end)
```

---

# Part 2: full reference (generated from the source)

Every function below is called as `Services.<Service>.<Function>(...)`. A colon call
(`Services.PlayerService:SetSpeed(2)`) also works. `event` entries are signals: `:Connect(fn)`, `:Wait()`, `:Once(fn)`.

## Services

[AccountService](#servicesaccountservice), [ActionBarService](#servicesactionbarservice), [ActionService](#servicesactionservice), [BillboardService](#servicesbillboardservice), [BindService](#servicesbindservice), [Blocks](#servicesblocks), [BossBarService](#servicesbossbarservice), [CameraService](#servicescameraservice), [ChatService](#serviceschatservice), [ClipboardService](#servicesclipboardservice), [CraftingService](#servicescraftingservice), [CursorService](#servicescursorservice), [DialogService](#servicesdialogservice), [DiscordPresenceService](#servicesdiscordpresenceservice), [EffectService](#serviceseffectservice), [EnchantService](#servicesenchantservice), [EntityService](#servicesentityservice), [EventService](#serviceseventservice), [FileService](#servicesfileservice), [FishService](#servicesfishservice), [GameService](#servicesgameservice), [GhostService](#servicesghostservice), [HttpService](#serviceshttpservice), [HudService](#serviceshudservice), [InstanceService](#servicesinstanceservice), [InventoryService](#servicesinventoryservice), [ItemService](#servicesitemservice), [JavaService](#servicesjavaservice), [Luancher](#servicesluancher), [MinecraftSettings](#servicesminecraftsettings), [ModService](#servicesmodservice), [ModelService](#servicesmodelservice), [NotificationService](#servicesnotificationservice), [PacketService](#servicespacketservice), [PlayerService](#servicesplayerservice), [Players](#servicesplayers), [RenderService](#servicesrenderservice), [RunService](#servicesrunservice), [ScoreboardService](#servicesscoreboardservice), [ServerService](#servicesserverservice), [SidebarService](#servicessidebarservice), [SoundService](#servicessoundservice), [StorageService](#servicesstorageservice), [SwarmService](#servicesswarmservice), [TextureService](#servicestextureservice), [TitleService](#servicestitleservice), [TweenService](#servicestweenservice), [UserInputService](#servicesuserinputservice), [VersionService](#servicesversionservice), [VillagerService](#servicesvillagerservice), [WaypointService](#serviceswaypointservice), [WorldService](#servicesworldservice)

### Services.AccountService

The current account. SetName requires an offline account in the main menu.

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
- `OnMessage:Connect(function(text) end)` (event)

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
- `Pathfind(pos or x, y, z, options?)`: Pathfind(x, y, z): the way there as a list of block positions in order (Vector3, feet level, the first is where you stand). Second value: true when the goal was reached, false = the path goes as close as it could get. Walks, steps up 1 block, drops up to 3, swims; avoids lava, fire, cactus, cobweb and magma. Only uses loaded chunks. opts.maxNodes (default 20000) limits how hard it searches. Returns an empty list and false outside a world.
- `Try(action, ...)`: Try(action, ...) runs one action with its usual arguments. Names are Attack or Interact (optional entity), ItemInteract (item?, hand?), BlockInteract, Break or PacketMine (Block first), MoveItem, Trade, FastCraft and SlotCraft. Returns Status, Reason, Error, Results (original values with n), Sent and Blocked counts. Use PacketService.StartCapture() before Try for packet evidence. NotSent means no action packet, Sent means at least one passed outgoing hooks, Unknown means evidence was incomplete. A sent request can still fail. Try never changes capture settings.
- `GetActionStatus(result)`: GetActionStatus(result) checks a Try result without waiting. Returns status and reason. Keep capture running. Confirmed means a server acknowledgement matched the exact positive sequence of the last unmodified request. Only the latest 64 unmodified, unblocked replies still in capture are checked. A missing ack leaves Sent. This confirms processing, never damage, a block change, a trade or an inventory count. Unsequenced actions stay Sent.

### Services.BillboardService

- `Add(target, opts)`: Add(target, {Text, Color, Box, Health, Distance, Tracer, Name, ...}) -> billboard. target: an entity, a block, a Vector3 point, or an entity id.
- `AddEntity(entity, opts)`: Adds entity.
- `AddBlock(x, y, z, opts)`: AddBlock(x, y, z, opts) or AddBlock(block or Vector3, opts): label above the block; Box = outline of the block.
- `AddPoint(pos, opts)`: Adds point.
- `Clear()`: Clears it.
- `Count()`: Count.

### Services.BindService

- `CreateBind(options)`: CreateBind({bind, bindtype?, bindstart?, bindend?, whileactive?, modifiers?, cooldown?, window?, name?}): bind = key or mouse button (MouseButton1-5); bindtype = Enum.BindType.Press / Hold / Toggle / DoubleTap; modifiers = {Enum.KeyCode.LeftControl}; cooldown = seconds between triggers; window = seconds between the two taps of DoubleTap (0.3). bindend gets how long a Hold bind was held. Returns the bind.
- `DeleteBind(bindOrNameOrKey)`: DeleteBind(bind, name or key): removes binds.
- `ClearBinds()`: Clears binds.
- `GetBind(name?)`: Returns the bind.
- `GetBinds()`: every bind of this script.
- `IsBound(key)`: true when a bind of this script uses that key.
- `WaitForKey(timeout?)`: waits for the next key or mouse button you press and returns its Enum.KeyCode (or the key name); nil after timeout seconds. Handy for "press a key to set the bind".
- `Binds` (Bind[]): Live binds for this script. Use GetBinds for a snapshot.

### Services.Blocks

- `GetBlock(pos or x, y, z)`: Read a Block at a Vector3 or at three coordinates. Air is also a block.
- `GetBlockChangedSignal(pos, intervalTicks?)`: returns a Signal for a Vector3 or block position. Connect(function(before, after) ... end) gets two Block snapshots when ID, state, fluid, redstone power or sign text changes. Samples every tick by default. Keep the position loaded. A dimension switch resets the baseline.
- `PlaceBlock(pos, options?)`: places the held block at pos, also in the air. Same options as block:Place().
- `GetTargetBlock()`: Block under the crosshair. Check for nil before reading fields.
- `GetBlocksInRadius(radius, filter?, limit?)`: filter is one block or a list of blocks.
- `FindBlocks(block, radius?, limit?)`: FindBlocks(block or {blocks}, radius?, limit?): those blocks, nearest first. As far as the render distance (loaded chunks), fast: parts of chunks without them are skipped.
- `FindNearest(block, radius?)`: Finds nearest (nil when there is none).
- `ResetAllTransparency()`: Resets all transparency.
- `GetDeleted()`: the blocks deleted with block:Delete() (client side), so they can be restored with :UnDelete().
- `RestoreAll()`: Restore all.
- `ClearHighlights()`: Clears highlights.
- `OnTarget:Connect(function(block) end)` (event): The block under the crosshair changed. Receives a Block or nil.
- `GetTarget()`: the block under the crosshair (same as GetTargetBlock), or nil.
- `GetBoxes(pos, kind?)`: GetBoxes(pos, kind?) returns world-space boxes with Vector3 Min and Max, or nil if unloaded. Choose Collision (default), Outline, Support, Visual, Interaction or Fluid. Empty lists mean no shape.
- `GetFluid(pos)`: GetFluid(pos) returns Id, Empty, Source, Amount, Height and optional Flow (Vector3), or nil if unloaded.
- `GetSignals(pos)`: GetSignals(pos) returns Signal and Direct power by side (up, down, north, south, east, west), or nil if unloaded.
- `WatchBlock(pos, callback)`: WatchBlock(pos, callback) returns a connection. Receives callback(before, after) on native state changes each tick. Snapshots have Id and State, or are nil for unknown terrain. Tracks the current dimension. Up to 64 per script. Use GetBlockChangedSignal for sign text and redstone power. Call connection:Disconnect() to release this watch.
- `InteractAt(pos, face, point, options?)`: InteractAt(pos, face, point, options?) uses a block at a local Vector3 point (0-1 per axis). Face is up/down/north/south/east/west. Offhand and Swing are optional booleans. Returns consumed, result. This sends a game interaction. The server decides the outcome.
- `PickBlock(block, includeData?)`: PickBlock(block, includeData?) requests the current target's item in Creative. Pass GetTargetBlock() or OnTarget's Block. includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
- `OnBlockUpdates:Connect(function(batch) end)` (event): reports single and section block update positions together on the next client Tick. Positions holds up to 512 Vector3 values in packet order, including repeats. Truncated marks overflow. Source="Incoming" excludes client predictions and full chunk loads. A later hook can change or cancel an update. Uses HookService while subscribed. Read the current block separately to see what the client applied.
- `GetBlockEntity(pos)`: GetBlockEntity(pos) returns Type and visible sign, banner, lectern, head or bell data at a block. Sign Front and Back include Lines, Color and Glowing. Returns nil and "none", "unloaded" or "no_world" if absent.
- `GetBlockEntityChangedSignal(pos)`: GetBlockEntityChangedSignal(pos) returns a Signal for GetBlockEntity snapshots at a fixed block. Receives before and after every two ticks when data changes, including nil on unload or removal.
- `GetSignEditor()`: GetSignEditor() returns Position, Side, four Lines and MaxWidth for the active sign editor, or nil.
- `SubmitSign(editor, lines?)`: SubmitSign(editor, lines?) submits four plain strings to the matching open editor and closes it. Defaults to editor.Lines from GetSignEditor(). Returns true when sent or false and a reason.
- `OnSignEditorChanged:Connect(function(before, after) end)` (event): compares GetSignEditor() every two ticks, including opening and closing (nil).
- `BlockEntityChanged:Connect(function(event) end)` (event): receives Dimension, Type, X, Y, Z and Loaded for block entities such as signs.

### Services.BossBarService

- `GetBossBars()`: {Id, Name, Progress (0-1), Color, Overlay, DarkenScreen, PlayMusic, CreateFog, Local} for every bar shown.
- `Find(text)`: the first bar whose name contains text, or nil.
- `Create(options)`: Create({Name, Progress, Color, Overlay}): your own bar (client side). Change bar.Name / Progress / Color / Overlay, bar:Remove(). Color: "pink", "blue", "red", "green", "yellow", "purple", "white". Overlay: "progress", "notched_6", "notched_10", "notched_12", "notched_20".
- `SetVisible(on)`: Sets the visible.
- `IsVisible()`: true when it is visible.
- `OnAdded:Connect(function(bar) end)` (event)
- `OnRemoved:Connect(function(bar) end)` (event)
- `OnChanged:Connect(function(bar, old) end)` (event): name, progress or color changed.

### Services.CameraService

- `SilentLookAt(target, seconds?, speed?)`: the player turns to target (head, body, walking with W, hits, item use) while the camera stays where you look; in F5 you see the head turn. target = entity (followed while it moves), block, Vector3 or x, y, z. speed = degrees per tick (default 25, 0 = instant). Lasts until ClearSilentLook(), the next SilentLookAt, the given seconds, or the end of the script.
- `SilentRotation(yaw, pitch, seconds?, speed?)`: like SilentLookAt, with angles.
- `ClearSilentLook()`: the player looks where the camera looks again.
- `IsSilentTurning()`: true while the player is still turning to the silent target.
- `IsSilentLooking()`: true when it is silent looking.
- `LookAt(target, speed?)`: target = Vector3, block, entity or x, y, z.
- `SetRotation(yaw, pitch, speed)`: Sets the rotation.
- `SetHumanize(on)`: Human-like aim: SetHumanize(true) makes every LookAt / SetRotation of this script move like a hand on a mouse.
- `IsHumanized()`: true when it is humanized.
- `Track(entity, speed?, human?)`: keep aiming at a moving entity (spring motion) until StopTracking() or the player moves the mouse. speed 1 = normal.
- `StopTracking()`: Stops tracking.
- `IsTracking()`: true when it is tracking.
- `WaitForRotation(timeout)`: WaitForRotation(timeout) returns false on timeout, death or world change, true when the rotation finishes.
- `GetRotation()`: yaw, pitch of the player (pitch 90 = straight down).
- `Cancel()`: Cancel.
- `IsMoving()`: true when it is moving.
- `SetPerspective(perspective)`: Sets the perspective.
- `SetFieldOfView(degrees)`: Sets the field of view.
- `GetInfo()`: Returns the info.
- `SetFreecam(on, options?)`: Freecam: the camera flies on its own (WASD, space/shift, sprint = faster), the player stays where it is. The crosshair targets from the camera, so you can break, place, use and hit what the camera looks at (the server still needs it to be in reach of the player). SetFreecam(true, 1.5) or SetFreecam(true, {Speed = 1, Rotate = true, ScrollSpeed = 0.25, ToggleOnDamage = false, ToggleOnDeath = true}). Rotate: the player turns to what the camera targets. ScrollSpeed: how much the mouse wheel changes the speed (0 = the wheel picks hotbar slots as usual).
- `IsFreecam()`: true when it is freecam.
- `GetFreecamSpeed()`: Returns the freecam speed.
- `SetFreecamPosition(pos, yaw?, pitch?)`: moves the free camera there, and turns it (freecam must be on).
- `SetFreelook(on)`: Freelook: look around (also in third person) without turning the player.
- `SetZoom(zoom?)`: Zoom: 1 = normal, 4 = four times closer. Does not touch the FOV setting.
- `SetDistance(distance, clip?)`: SetDistance(8): third-person camera distance (nil = normal, 4). clip = true: goes through walls.
- `SetNoHurtCam(on)`: Sets the no hurt cam.
- `SetViewBobbing(on)`: Sets the view bobbing.
- `GetState()`: {Freecam, Freelook, Zoom, Distance, Clip, NoHurtCam, NoBob, Position, Yaw, Pitch} (the real camera).
- `GetPosition()`: Returns the position.
- `WorldToScreen(pos or x, y, z)`: WorldToScreen(pos): where a world point is on the screen in Lua UI pixels: x, y, onScreen. nil when behind you.
- `ResetAll()`: Resets all.
- `GetMatrices()`: GetMatrices() returns Position and column-major Rotation and ViewProjection arrays, or nil without a camera.
- `ScreenRay(uiX, uiY)`: ScreenRay(uiX, uiY) returns world origin and unit direction as two Vector3 values, or nil without a ray.
- `CurrentCamera` (Camera): Live camera properties.

### Services.ChatService

- `Send(text)`: Send text to chat. A leading slash executes a command. Limit messages to one per second.
- `CreateCommand(name, callback, description?)`: CreateCommand("heal", function(args, raw) ... end, "description"): typing /heal runs the function instead of sending it.
- `DeleteCommand(name)`: Delete command.
- `ClearCommands()`: Removes only the commands this script created.
- `GetCommands()`: Returns the commands.
- `Show(...)`: Shows it.
- `ActionBar(...)`: Action bar.
- `RunCommand(cmd)`: Run command.
- `GetMessages(count?)`: GetMessages(100): the last 100 chat messages, oldest first (messages[#messages] is the newest). Each one: {Text, Source, Age, Interactions}. messages[1].Interactions[1].Click() clicks its first clickable part.
- `MessageReceived:Connect(function(text, sender, message) end)` (event): Fires on incoming chat with text, sender and the original message.
- `IsChatting()`: the chat (T or /) is open.
- `GetChatText()`: the text typed in the open chat box, or nil when the chat is closed.
- `GetCommandChildren(path?, offset?, limit?)`: GetCommandChildren(path?, offset?, limit?) returns child nodes and nextOffset, or nil, "unknown_path". Start at "" and append node Names separated by spaces, including argument names instead of values. Each node has Name, Kind (Literal or Argument), Executable, Children, optional Redirect ("" for root), Examples and optional ArgumentType for arguments. Paths allow 32 nodes. Pages hold 1-128 nodes. Outside a world returns nil.
- `RequestCommandSuggestions(command, timeoutTicks?)`: RequestCommandSuggestions(command, timeoutTicks?) completes a /command without running it. The server may see the input. Waits up to 100 ticks (1-100, at most 5 seconds) for Count and Items as in GetCommandSuggestions(), without a selection. Returns nil and no_world, chat_open, busy, world_changed, cancelled or timeout when unavailable.
- `GetCommandSuggestions()`: GetCommandSuggestions() reads the visible chat popup without sending requests. Returns nil when hidden or outside a world. Count, Selected, FirstVisible and First describe the full list (one-based). Items starts at First and holds up to 128 suggestions with Text (up to 1024 characters), optional Tooltip (512), Start and End (zero-based UTF-16, end exclusive). FirstVisible tracks scrolling. First can differ so Items[Selected - First + 1] includes the selection even when it is off screen. Truncated marks extra entries.
- `OnCommandSuggestionsChanged:Connect(function(before, after) end)` (event): compares Count, Selected, FirstVisible and popup Revision every two ticks. A hidden popup is nil. Read GetCommandSuggestions() for the actual entries.
- `OnMessageDeleted:Connect(function(message) end)` (event): fires when a signed chat line becomes a deletion marker (checked every two ticks). Id is the Base64 signature, Text is the original line (up to 1024 characters), AddedTick is its HUD tick. Only the newest 1000 lines are tracked. Clearing or trimming chat does not count as deletion.

### Services.ClipboardService

ClipboardService: the system clipboard.

- `Set(text)`: copies text to the clipboard.
- `Get()`: the text in the clipboard ("" when none).

### Services.CraftingService

- `GetGrid()`: {Type = "inventory" or "crafting_table", Width, Height, Grid = {item ids, "" = empty}, Result = item} or nil when another window (chest...) is open.
- `IsTableOpen()`: true when it is table open.
- `GetRecipes(item?, craftableOnly?)`: recipes from your recipe book that fit the open grid: {Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}. No item = all of them.
- `CanCraft(item)`: true when you have the items for it and it fits the open grid. Second value: needs a crafting table.
- `FastCraft(item, count?)`: crafts with the recipe book, like clicking the recipe there. count = how many items you want (default: one craft), or "all". Returns the local inventory increase. The server may correct it.
- `SlotCraft(slots, take?)`: puts items into the grid yourself. slots = {[1] = "oak_planks", [4] = "oak_planks"}; grid slots are numbered left to right, top to bottom (1-4 in the inventory, 1-9 in a crafting table), nil = empty. Takes the result unless take is false. Returns the result item (or nil when nothing matches the pattern).
- `PlaceRecipe(recipeOrId, all?)`: only puts the items of a recipe into the grid (the recipe book click).
- `Take(all?)`: takes the result into the inventory (all = shift-click, as many as the grid allows). Returns the count.
- `Clear()`: every item in the grid back into the inventory.
- `GetRecipeBook(offset?, limit?)`: GetRecipeBook(offset?, limit?) returns a page of known recipe displays and nextOffset, or nil outside a world. Start at 0, stop at nil. Limit defaults to 128, maximum 128. Rows include Id, Type, Category, Highlighted, optional Group and the first available Result item ID, Name and Count. Display IDs belong to the current session. Third result "scan_limit" marks a capped scan at 65536 entries.
- `GetRecipeDetails(id)`: GetRecipeDetails(id) returns a known display with optional Station, Width, Height, Duration (ticks), Experience and Ingredients (one list of item ID alternatives per input, not a grid). Missing Ingredients means unavailable. Truncated marks more than 32 inputs or 64 alternatives. Returns nil outside a world or nil, "unknown_recipe".
- `GetRecipeBookState()`: GetRecipeBookState() returns Count, Revision and Settings keyed by book type (Open, Filtering), or nil outside a world.
- `OnRecipeBookChanged:Connect(function(before, after) end)` (event): compares book rebuilds and settings every 10 ticks. Highlight changes alone are ignored.
- `SetRecipeBookSettings(state, kind, open, filtering)`: SetRecipeBookSettings(state, kind, open, filtering) uses a GetRecipeBookState() snapshot and two booleans. Kind is CRAFTING, FURNACE, BLAST_FURNACE or SMOKER. Filtering means only craftable recipes. Returns true for one packet or false with a reason such as menu_changed, world_changed, state_changed or unchanged.
- `GetRecipeGrid(id)`: GetRecipeGrid(id) returns a crafting display with Id, Shaped and Slots in display order. Shaped grids include Width and Height. Slots have Slot, Empty, Choices (item IDs), and one-based Row and Column for shaped grids. Up to 32 slots and 64 choices each. Truncated marks extra choices. Returns nil outside a world, or nil with unknown_recipe, not_crafting or grid_limit. Use the display Id from GetRecipeBook().
- `OnRecipesChanged:Connect(function(changes) end)` (event): reports Added, Updated and Removed display IDs after book rebuilds, checked every 10 ticks. Truncated marks more than 256 changes or a scan beyond 65536 rows. For settings use OnRecipeBookChanged.

### Services.CursorService

- `Unlock()`: Free the mouse cursor so the user can click a menu.
- `Lock()`: Lock.
- `IsLocked()`: true when it is locked.
- `IsUnlocked()`: true when it is unlocked.
- `Toggle()`: Toggles it.
- `GetPosition()`: Returns two numbers, x and y. GetMouseLocation on UserInputService returns a table.
- `Locked:Connect(function() end)` (event)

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
- `Show(options)`: Show(options) -> dialog: your own dialog (client side, the server sees nothing). options: {Title, Body (text or a list of texts and {Item, Count, Text}), Inputs = {{Key, Type = "text"|"boolean"|"option"|"slider", Label, Default, Options (for option), Min, Max, Step (for slider), MaxLength, Lines (for text)}}, Buttons = {"OK", {Label, Tooltip, Callback = function(values) end}}, Columns, CanEscape (true), KeepOpen, Width}. values = {key = value} of the inputs. dialog.ButtonClicked(label, values), dialog.Closed(), dialog:Close(). Show(json): a dialog in the game's own format (the JSON of /dialog show), as a string or a table.
- `OnOpened:Connect(function(dialog) end)` (event): a dialog window opened (dialog as Get() returns it). OnClosed(): it closed.
- `OnClosed:Connect(function() end)` (event)

### Services.DiscordPresenceService

- `Start(applicationId)`: connects to the Discord app. Errors when Discord is not running.
- `SetPresence(options)`: SetPresence({Details, State, LargeImage, LargeText, SmallImage, SmallText, StartTime = true or a unix time, EndTime, Buttons = {{Label, Url}} (max 2), Party = {1, 4}})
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
- `OnEffectAdded:Connect(function(effect) end)` (event)
- `OnEffectRemoved:Connect(function(effect) end)` (event)
- `OnEffectChanged:Connect(function(effect, old) end)` (event)

### Services.EnchantService

- `GetEnchantments(itemOrSlot?)`: GetEnchantments(item or slot or nil = held): list of {Id = "sharpness", Level = 5}.
- `GetLevel(query, ench)`: Returns the level.
- `HasEnchantment(query, ench)`: true when it has enchantment.
- `IsEnchanted(itemOrSlot?)`: true when it is enchanted.
- `IsTableOpen()`: Enchanting table (it must be open). GetOptions(): 3 options {Option, Cost, Lapis, Hint, HintName, HintLevel, Available}.
- `GetOptions()`: Returns the options.
- `Enchant(option)`: Enchant(1/2/3): presses that option like clicking it. Returns false when it cannot be bought.

### Services.EntityService

- `GetEntities(optionsOrRadius?, filter?)`: GetEntities(32) or GetEntities({range = 128, ignorenames = {"Player1234"}, ignoretypenames = {"Item"}, typenames = {"Monster"}, types = {Enum.Entities.Zombie}, ignoretypes = {...}})
- `GetLiving(radius?)`: Returns the living.
- `GetNearest(radius?, filter?)`: Nearest match within 32 blocks by default. Filter by "living" (default), "players", an entity ID or Enum.Entities member.
- `GetEntity(id)`: Read a loaded entity by its numeric Id. It may have despawned.
- `EntityInteract(entity)`: right-click interaction sent straight to the server, without aiming the camera or pressing a mouse button. Returns the local consumed flag and result name. Neither confirms a server response.
- `Attack(entity)`: Attack(entity) takes an Entity or its Id. Returns no values. Use ActionService.Try for packet evidence. The server decides the damage (your weapon, charge, criticals); watch the cooldown with ItemService.GetAttackCharge().
- `GetTarget()`: the entity under the crosshair (mobs, players, items on the ground, XP orbs...), or nil.
- `ResetData(selector, dataType)`: undo what code changed. Returns how many entities were reset. EntityService.ResetData(entity, Enum.DataType.Hitbox)   ResetData("Monster", "Glow")   ResetData("All")
- `OnTarget:Connect(function(entity) end)` (event)
- `GetEntityByUUID(uuid)`: GetEntityByUUID(uuid) returns a fresh Entity for this UUID in the current level, or nil if it is out of range.
- `GetDetails(entity)`: GetDetails(entity) takes an Entity or numeric ID and returns Id, UUID, Variants, pose, air, freezing, owners and equipment, or nil.
- `GetAttributes(entity)`: GetAttributes(entity) takes an Entity or ID. Returns synchronized attributes by ID with Base, Value and Modifiers, or nil for missing or non-living entities.
- `GetEntityIndex(offset?, limit?)`: GetEntityIndex(offset?, limit?) returns a page of loaded entities {Id, UUID, Type} and nextOffset, or nil outside a world. Start at 0. Limit defaults to 256, maximum 1024. A nil nextOffset ends the live scan (third result "scan_limit" at 65536). Entries may move between pages. Use UUID for identity and EntityChanged for arrivals and departures.
- `PickEntity(entity, includeData?)`: PickEntity(entity, includeData?) requests the current target's item in Creative. Pass GetTarget() or OnTarget's Entity. includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
- `GetLastDamageSource(entity, maxAgeTicks?)`: GetLastDamageSource(entity, maxAgeTicks?) returns the client's last known source within 0-1200 ticks (default 40). Includes Source="Client", EntityId and optional DamageType, CauseId (attacker), DirectId (e.g. arrow) and Position. Local damage may be predicted. Returns nil outside a world, for missing entities or if no recent source is known.
- `GetAttributeIndex(offset?, limit?)`: GetAttributeIndex(offset?, limit?) returns Id, UUID, Type and Attributes keyed by ID with Base and Value. Scans 1-32 loaded entities (default 32) from offset 0 and returns visible living rows, nextOffset and optional scan_limit. Truncated marks more than 64 attributes or 1024 registry candidates. Use GetAttributes for modifiers. Client values may include local changes. Returns nil outside a world. Empty pages may still have a nextOffset.
- `GetAttributeModifierIndex(offset?, limit?)`: GetAttributeModifierIndex(offset?, limit?) returns visible living entities with Id, UUID, Type and Modifiers. Each modifier has Attribute, Id, Amount and Operation. Only client-known, synchronized attributes are included. Scans 1-32 loaded entities (default 32) from offset 0. Follow nextOffset even on empty pages until nil. Truncated marks incomplete rows (64 modifiers or 1024 attributes). Third result "scan_limit" at 65536. Returns nil outside a world. Use GetAttributeIndex for the corresponding base and computed values.
- `GetEffectIndex(offset?, limit?)`: GetEffectIndex(offset?, limit?) returns Id, UUID, Type and Effects as in EffectService.GetEffects(). Scans 1-32 loaded entities (default 32) from offset 0 and returns visible living rows, nextOffset and optional scan_limit. Only client-known effects are included. Truncated marks more than 64 per entity. Returns nil outside a world.
- `GetEquipmentIndex(offset?, limit?)`: GetEquipmentIndex(offset?, limit?) returns a page of loaded living entities visible to the player and nextOffset. Scans 1-128 entities (default 128), excluding invisible entities without testing walls. Empty pages may have a nextOffset. Each row has Id, UUID, Type and Equipment keyed like GetState(). Start at 0, stop at nil. Returns nil outside a world.
- `OnHurtPacket:Connect(function(event) end)` (event): reports incoming damage notices at the next client tick. EntityId is the victim. DamageType, optional CauseId (attacker), DirectId (e.g. arrow) and Position come from the packet. Source="Incoming" describes a server notice before any later hook edits. It does not confirm health loss. Truncated marks more than 256 notices in a tick. Uses HookService while subscribed.
- `OnItemPickup:Connect(function(event) end)` (event): reports incoming pickup notices at the next tick with ItemEntityId, CollectorId and Count. Source="Incoming" describes the pickup packet, including XP orbs. Read inventory separately to verify a slot change. Truncated marks more than 256 notices in a tick. Uses HookService while subscribed.
- `GetVariants(entity)`: GetVariants(entity) accepts an Entity or numeric ID and returns variant components by ID, or nil if unloaded. The available keys depend on the type of entity. Each value is a registry ID or a variant name.
- `GetState(entityOrUUID)`: GetState(entityOrUUID) returns Id, UUID, Pose, Alive, Vehicle and Passengers (UUIDs), or nil if unloaded. Living entities also include Health, Absorption, Effects (levels) and Equipment (Id, Count, Damage, ComponentHash).
- `GetStateChangedSignal(entityOrUUID, intervalTicks?)`: GetStateChangedSignal(entityOrUUID, intervalTicks?) returns a Signal for changes to GetState, every 5 ticks by default. Connect(function(before, after) ... end). Either snapshot may be nil when the entity enters or leaves range. LocalPlayer can be observed from the main menu. Its UUID is resolved again in each new session.
- `EntityChanged:Connect(function(event) end)` (event): receives Dimension, Id, UUID, Type, X, Y, Z and Loaded. Unloading does not imply death.

### Services.EventService

- `CancelEvent(event)`: stops the action. Call it in the handler, before it waits. False when the event cannot be cancelled (Sneak, Sprint) or already happened.
- `UnCancelEvent(event)`: in the handler it takes the cancel back. Later (after wait) it lets the cancelled action happen now: the attack hits, the block starts breaking, the menu opens or closes, the message is sent... Returns true when the action ran. The last 256 cancelled events can be let through.
- `IsCancelled(event)`: True if the Event is currently cancelled.
- `CreateEvent(type, fields?)`: an event of Enum.Events.X (or your own name) that you fire with FireEvent. fields: {Entity = e, Block = b, Message = "hi", ...}. Firing an Enum.Events event that nobody cancels also does the action (Attack hits the entity, Chat sends the message, Jump jumps...).
- `FireEvent(event)`: runs this script's handlers (OnX and OnAnyEvent); when nobody cancels, a game event does its action. Returns true when it went through.
- `Connect(type, fn)`: fn(data, event) for that event type (Enum.Events.X or your own name).
- `GetEventTypes()`: every Enum.Events item.
- `OnAnyEvent:Connect(function(data, event) end)` (event): every event (also the ones you make). print(event, event == Enum.Events.Break)
- `OnAttack:Connect(function(entity, event) end)` (event): you hit an entity (left click or code from another script). Cancel = no hit.
- `OnBreak:Connect(function(block, event) end)` (event): you start breaking a block (once per block while you hold). Cancel = it is not mined.
- `OnPlace:Connect(function(block, event) end)` (event): right click on a block while holding a block. block = where it would go, event.Against = the clicked block.
- `OnInteract:Connect(function(block, event) end)` (event): right click on a block (chest, door, lever...) without a block in hand.
- `OnInteractEntity:Connect(function(entity, event) end)` (event): right click on an entity (villager, boat, horse...).
- `OnUseItem:Connect(function(item, event) end)` (event): right click with an item in the air (eat, throw, draw a bow...).
- `OnClick:Connect(function(target, event) end)` (event): a mouse click in the world, before attack / break / use. target = Entity, Block or nil; event.Button = "Left" / "Right" / "Middle". Cancelling a left click also stops holding it.
- `OnInventoryOpen:Connect(function(inventory, event) end)` (event): a menu with slots opens. inventory = {Title, Type ("inventory", "creative", "generic_9x3", "furnace"...), Size, ContainerId, IsPlayerInventory}.
- `OnInventoryClose:Connect(function(inventory, event) end)` (event): the menu closes (ESC / E, the server or code). Cancel = it stays open.
- `OnInventoryClick:Connect(function(slot, event) end)` (event): a slot click in a menu. event.Button, event.Action ("pickup", "quick_move", "swap", "throw"...).
- `OnScreenOpen:Connect(function(screen, event) end)` (event): any other screen opens (Chat, Pause, Death...). screen = its name.
- `OnChat:Connect(function(message, event) end)` (event): a chat message you send. Cancel = it is not sent.
- `OnCommand:Connect(function(command, event) end)` (event): a /command you send (without the "/").
- `OnChatMessage:Connect(function(message, event) end)` (event): a chat message from the server or a player (event.Sender). Cancel = hidden.
- `OnDrop:Connect(function(item, event) end)` (event): you drop the held item (Q). event.All = the whole stack.
- `OnSlotChange:Connect(function(slot, event) end)` (event): the selected hotbar slot changes (1-9). event.From = the old slot.
- `OnSwapHands:Connect(function(item, event) end)` (event): F swaps the hands.
- `OnJump:Connect(function(position, event) end)` (event): you jump. Cancel = no jump.
- `OnSneak:Connect(function(on, event) end)` (event): you start (true) or stop (false) sneaking. Cannot be cancelled.
- `OnSprint:Connect(function(on, event) end)` (event): you start or stop sprinting. Cannot be cancelled.
- `OnDamage:Connect(function(amount, event) end)` (event): your health goes down. event.Health = the new health. Cancelling only skips the health packet (the server still hurt you).
- `OnVelocity:Connect(function(velocity, event) end)` (event): the server pushes you (knockback). Cancel = no knockback.
- `OnExplosion:Connect(function(position, event) end)` (event): an explosion; event.Velocity = its push on you. Cancel = no push.
- `OnTeleport:Connect(function(position, event) end)` (event): the server moves you (teleport, rubber band).
- `OnDeath:Connect(function(message, event) end)` (event): you died. Cancel = no death screen.
- `OnRespawn:Connect(function(position, event) end)` (event): you press Respawn.

### Services.FileService

Paths under scripts/workspace. Read or write up to 16 MiB of UTF-8 per file including existing bytes on append. Recursive listings reach 16 levels.

- `ReadFile(path)`: Read a path relative to scripts/workspace. Returns nil if missing.
- `WriteFile(path, text)`: Replace the file contents in scripts/workspace. Clear does not undo writes.
- `AppendFile(path, text)`: Append text as supplied, including any newline you want to add.
- `Exists(path)`: Exists.
- `IsFolder(path)`: true when it is folder.
- `ListFiles(folder?, recursive?)`: {Name, Path, IsFolder, Size, Modified}
- `MakeFolder(path)`: Make folder.
- `Delete(path?)`: Delete.
- `Move(from?, to?)`: Move.
- `ReadJSON(path, default?)`: the decoded value, or default when the file is missing or broken.
- `WriteJSON(path, value)`: Write json.
- `LoadConfig(name, defaults?)`: workspace/name.json, with every missing key taken from defaults.
- `SaveConfig(name, settings)`: Write settings to name.json under scripts/workspace.
- `GetFolder()`: Returns the folder.

### Services.FishService

- `GetHook()`: nil without a cast rod, otherwise {Position, InWater, Biting, Hooked}.
- `IsBiting()`: true when it is biting.
- `OnBite:Connect(function() end)` (event)
- `OnCatch:Connect(function() end)` (event)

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
- `ResetGame()`: Restore reversible game changes. Clear also ends running code.
- `CloseMenu()`: closes the open menu (pause, chest, inventory...). Returns true if one was open.
- `AcceptResourcePack(download?)`: AcceptResourcePack(): clicks "Yes" on the server's resource pack question (the game downloads and loads it). AcceptResourcePack(false): tells the server the pack was accepted and loaded, without downloading it. Returns true when there was a pack to accept.
- `GetResourcePackRequests()`: packs the server asked for that got no answer yet: {{Url, Hash, Required, Id}, ...}
- `OnMenuChange:Connect(function(id, old) end)` (event)
- `OnResourcePackRequest:Connect(function(url, required, id) end)` (event): OnResourcePackRequest:Connect(function(url, required, id) end): the server asks to use a resource pack.
- `OnResourcePackAcceptSuccess:Connect(function(url, id) end)` (event): OnResourcePackAcceptSuccess:Connect(function(url, id) end): the client told the server the pack loaded fine.
- `OnGameJoin:Connect(function() end)` (event)
- `OnGameLeave:Connect(function() end)` (event)
- `Leave()`: GameService: joining and leaving worlds and servers. Leave(): leaves the world or server (to the main menu). Returns false when you are not in one.
- `Connect(ip, port?)`: joins a server ("play.example.com", 25565 or "play.example.com:25565"). Leaves the current world first. Returns true when the connection started.
- `Reconnect()`: leaves and joins the last server again.
- `GetWorlds()`: the singleplayer world folder names. JoinWorld(folder): opens one (leaves the current world first).
- `JoinWorld(name)`: Join world.
- `GetAddress()`: the server address ("" in singleplayer). IsSingleplayer(): true in your own world.
- `IsSingleplayer()`: true when it is singleplayer.
- `Quit()`: closes Minecraft like the Quit Game button.
- `GetDisconnectReason()`: GetDisconnectReason() returns the visible disconnect screen's reason (up to 4096 characters), otherwise nil. To observe disconnects as they happen, connect to ServerService.ConnectionChanged and read info.Reason.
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
- `Window.SetFullscreen(on?)`: SetFullscreen(on?): no argument = on.
- `Window.GetInfo()`: GetInfo() -> {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}

### Services.GhostService

- `SpawnItem(optionsOrSlot, item?, count?, name?)`: Pass {slot, item, count, name} or slot and item with optional count and name.
- `SpawnBlock(optionsOrPositionOrX, yOrBlock?, z?, block?)`: Pass {position, block}, a position and block, or x, y, z, block.
- `SpawnEntity(opts)`: Spawn entity.
- `SpawnInventory(options?)`: SpawnInventory({slots = {[1] = Enum.Items.Diamond, [9] = "Diamond Sword"}, title = "Shop", rows = 3})
- `Clear()`: Clears it.
- `SetGamemode(mode)`: SetGamemode(Enum.Gamemode.Creative): only your client switches (creative inventory, flying); the server keeps the real one.
- `SetName(name?)`: SetName("Steve"): your name as only you see it (above your head in F5, Tab list).
- `ResetName()`: Resets name.

### Services.HttpService

HTTP(S) without cookies. Per script, 16 pending requests. Each body up to 8 MiB, request headers 64 KiB as UTF-8 JSON. Connect in 10 s, 20 s total including at most 4 redirects.

- `HttpGet(url)`: Wait for a GET and return its body. Non-2xx responses raise an error.
- `GetAsync(url)`: Same as HttpGet. This waits for the response.
- `Get(url)`: Wait for a GET. Check Success before reading Body.
- `Request(options)`: Request({Url, Method?, Body?, Headers?, Binary?}): return immediately with Status, Cancel(), Poll() and Await(). Cancel affects only this request. Invalid input raises a Lua error. Clear cancels all requests owned by the script. Up to 16 pending per script. Each request has a 20 s total timeout, 64 KiB of request headers and 8 MiB per body. Local URLs work when specified directly. Cross-origin redirects only forward bodyless GET or HEAD without custom headers. Redirects to another local origin and HTTPS downgrades fail. HTTP tasks belong to the script across server changes.
- `RequestAsync(options)`: Wait for a request with Url, Method, optional Headers and Body. Tables are JSON encoded. Set Binary = true for a base64 Body and ReadBytes.
- `PostAsync(url, data, contentType?, headers?)`: Wait for a POST and return the response body. Non-2xx responses raise an error.
- `Post(url, data, headers?)`: Send text or a table as JSON. Check Success and StatusCode.
- `PostJson(url, table)`: Send JSON. Decode the reply, return nil for an empty body or the raw body on decode failure. Errors on non-2xx.
- `SendWebhook(url, message)`: Send Discord text or a payload table. Check both returned values and keep the URL private.
- `HttpGetJson(url)`: Decode the GET response. HTTP or JSON errors raise a Lua error.
- `HttpGetAsync(url, callback?)`: Start a background GET. The callback receives (success, bodyOrError).
- `JSONEncode(value)`: Encode a Lua value as JSON text.
- `JSONDecode(text)`: Parse JSON text. Invalid text can raise an error. JSON null becomes nil.
- `UrlEncode(text)`: Percent-encode a URL component such as one query value.
- `GenerateGUID(braces?)`: Generate a random identifier. Pass false to omit the default braces.

### Services.HudService

- `SetText(id, text, x?, y?, color?)`: Sets the text.
- `Remove(id)`: Removes it.
- `Clear()`: Clears it.

### Services.InstanceService

- `Create(className, parent?)`: Create an Inst. Start with LocalGui, MinecraftGui or WorldGui, then pass the parent to create each child.
- `GetClasses()`: the class names Create accepts.
- `IsInstance(v)`: true for objects made by Create.

### Services.InventoryService

- `Open()`: Opens it.
- `Close(options?)`: Close({nopackets = true}) closes only on the client; the server still thinks the container is open.
- `CloseInventory(options?)`: Closes inventory.
- `IsOpen()`: true when it is open.
- `SaveScreen()`: remember the open chest, inventory or other container window. Returns a SavedScreen or nil. saved:Restore() shows it again later, even after Close({nopackets = true}). Works until you change worlds or press Clear.
- `GetContainer()`: GetContainer() returns the active menu, or nil outside a world.
- `GetItems()`: Returns the items.
- `GetContainerItem(slot)`: returns the menu Item at a 1-based slot, including Empty, PlayerSlot and MenuId. Returns nil outside a world. Use ItemService.GetItem for player slot numbers.
- `GetPlayerSlot(menuSlot)`: returns the player slot (1-41) for a 1-based menu slot, even if empty. Returns nil for non-player slots, ghost inventories or outside a world. Inverse of GetContainerSlot.
- `GetContainerItems()`: Returns the container items.
- `Find(query)`: Finds  (nil when there is none).
- `Click(slot, button?, mode?)`: Click.
- `ClickSlot(slot, button?, shift?)`: ClickSlot(slot, Enum.UserInputType.MouseButton1 / 2, shift): clicks a slot of the open chest, furnace, etc. like the mouse. Slot numbers are the yellow ones from the debug option (1 = first slot of the container).
- `ShiftClickSlot(slot)`: Shift click slot.
- `GetContainerSlot(playerSlot)`: Player slot (1-9 hotbar, 10-36 backpack, ...) -> its number in the open container, so you can click your own items too. GetContainerSlot(playerSlot) returns the menu index for player slot 1-41, or nil if unavailable or outside a world.
- `ClickPlayerSlot(playerSlot, button, shift)`: Click player slot.
- `QuickMove(slot)`: Quick move.
- `Drop(slot, all?)`: Drop.
- `Swap(slot, hotbar?)`: Swap.
- `Move(from, to)`: Move.
- `MoveToHotbar(slot, hotbar?)`: Player inventory helper: swaps a backpack slot (10-36) into a hotbar slot (1-9).
- `MoveItem(from, to, count)`: Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet..head), 41 offhand. These work with no menu open (inventory clicks are packets) and with a chest open. An item object works as a slot too. MoveItem(from, to, count?): moves the stack (or count items) to another slot; a different item there swaps places. Returns the local moved count. A click can be corrected by the server later.
- `SwapSlots(slotA, slotB)`: two slots trade places.
- `ToOffhand(slot or item)`: puts that item in the offhand (the offhand item goes to its slot).
- `FromOffhand(slot?)`: takes the offhand item out into that slot (default: the first empty backpack or hotbar slot).
- `CountItem(query)`: Count item.
- `GetInventory()`: every non-empty slot as {Name, Id, Slot, Count, IsDurable, Durability, MaxDurability, Unbreakable}. Durability is -1 for items that do not wear out and for unbreakable ones.
- `InventoryMove(from, to)`: InventoryMove({from, to}) or InventoryMove(from, to): moves between player slots without opening the inventory.
- `SelectSlot(slot)`: Select slot.
- `GetSelectedSlot()`: Returns the selected slot.
- `EquipItem(query, hotbarSlot)`: finds an item, moves it to the hotbar if needed and selects it.
- `OnSlotChanged:Connect(function(slot, before, after) end)` (event): compares player slots 1-41 each tick. Both Items include Empty. Detects moves, stack data, counts and damage changes. The first snapshot is silent.
- `OnContainerSlotChanged:Connect(function(slot, before, after, menuId) end)` (event): compares an open real menu every two ticks. Slots start at 1. Both Items include Empty and PlayerSlot. A new menu starts with a silent snapshot.
- `OnSelectedSlotChanged:Connect(function(before, after) end)` (event): compares selected hotbar indices (1-9) each tick, even for empty slots.
- `SlotClick(slot, clickType?)`: clicks a slot of the open menu (chest, furnace, your inventory...). clickType: Enum.InventoryClickType.M1 (default), M2, ShiftM1, ShiftM2, Middle, Drop, DropAll, DoubleClick, Key1-Key9 (swap with that hotbar slot), Offhand; or its name as a string ("ShiftM1"). slot -1 = outside the window.
- `GetFreeSlots()`: the empty slot numbers of the hotbar and backpack (1-36).
- `GetFreeSlotCount()`: Returns the free slot count.
- `IsFull()`: no empty slot in the hotbar and backpack.
- `GetHotbar()`: items of slots 1-9 (empty slots are items with Empty = true).
- `GetBackpack()`: items of slots 10-36.
- `GetArmor()`: {Head, Chest, Legs, Feet}; a missing piece is nil.
- `GetOffhand()`: Returns the offhand.
- `FindAll(query)`: every stack that matches (same queries as ItemService.FindItem).
- `GetSummary()`: {[Key] = {Id, Name, Count}} with every kind of item you carry and its total count.
- `GetDamagedItems(percent?)`: every item at or under percent durability (default 100 = any wear), the most worn first. Armor and the offhand count too.
- `GetMenuState(menuId?)`: GetMenuState(menuId?) returns MenuId, StateId, Carried and up to 512 one-based Slots, or nil outside a world. Each slot has Slot, Active, CanTake, MaxCount and stack fields Empty, Id, Count, Damage, ComponentHash. PlayerSlot is a boolean as in GetContainerItems(). PlayerSlotIndex is 1-41 when applicable. CanPlaceCarried and CarriedLimit require a cursor stack. A mismatched ID or a local ghost menu returns nil and "menu_changed" or "ghost".
- `OnMenuStateChanged:Connect(function(before, after) end)` (event): compares MenuId, StateId and Carried each tick without fetching Slots.
- `SetCrafterSlot(station, slot, enabled)`: SetCrafterSlot(station, slot, enabled) enables or disables an empty slot (1-9) in a Crafter from GetStation(). Returns true for one packet or false with a reason such as menu_changed, world_changed, occupied or unchanged.
- `GetBundle(slot)`: GetBundle(slot) reads a one-based menu slot. Returns a bundle with Slot, MenuId, StateId, PlayerSlot (boolean), optional PlayerSlotIndex, Items (up to 64 stacks), SelectableCount and Selected (1-based, 0 for none). Returns nil outside a world, or nil with not_bundle, invalid_slot or ghost. Truncated marks additional items.
- `SelectBundleItem(bundle, index)`: SelectBundleItem(bundle, index) selects an entry from GetBundle(), 1 to SelectableCount, or 0 to clear. Returns true for one packet or false with a reason such as item_changed, state_changed, menu_changed or unchanged.
- `GetStation()`: GetStation() returns a snapshot with Type, MenuId and visible station data, or nil when no supported menu is open. Furnace: Progress, FuelRemaining, Lit. BrewingStand: Ticks, TotalTicks, Fuel. Smithing: RecipeError. Anvil: Cost. Stonecutter and Loom: Choices, Selected (0 for none). Beacon: Levels, Payment, Primary, Secondary. CartographyTable has Map, Additional and Result stacks. Crafter has Powered, Grid, Disabled (slots 1-9) and Result. Lectern: Page, PageCount, Text, Title, Author. Input and Result stacks are included where available.
- `ChooseStationOption(station, index)`: ChooseStationOption(station, index) selects a one-based entry in a Loom or Stonecutter snapshot from GetStation(). Returns true when sent or false and a reason if the menu changed or the selection failed.
- `RenameAnvilItem(station, name)`: RenameAnvilItem(station, name) submits a plain name to the Anvil from GetStation(). Returns true or false and a reason.
- `SetBeaconEffects(station, primary, secondary?)`: SetBeaconEffects(station, primary, secondary?) submits effect IDs or Enums using the open Beacon's payment. Pass a snapshot from GetStation(). Returns true when sent, or false and a reason.
- `SetLecternPage(station, page)`: SetLecternPage(station, page) requests a one-based page of the Lectern from GetStation(). Returns true or false and a reason.
- `OnContainerChanged:Connect(function(before, after) end)` (event): compares open menu snapshots every tick. Closed menus are nil.
- `OnStationChanged:Connect(function(before, after) end)` (event): compares GetStation() every four ticks, including opening and closing (nil).

### Services.ItemService

- `GetItems()`: Returns the items.
- `WriteBook(pages, title?)`: writes the book and quill in your hand ({"page 1", "page 2", ...}, up to 100 pages of 1024 characters). With a title (up to 32 characters) the book is signed. Returns the number of pages.
- `GetItem(slot)`: Read one inventory slot. Empty slots and missing worlds return nil. GetItems instead includes entries with Empty = true.
- `GetHeldItem()`: Read the selected hotbar slot. Check for nil when the hand is empty or outside a world.
- `FindItem(query)`: Finds item (nil when there is none).
- `FindItems(query)`: Finds items (nil when there is none).
- `CountItem(query)`: Count item.
- `HasItem(query)`: true when it has item.
- `SelectSlot(slot)`: Select hotbar slot 1 to 9.
- `GetSelectedSlot()`: Selected hotbar slot from 1 to 9, or nil outside a world. Raw packet fields use 0 to 8.
- `SelectItem(query?)`: Puts the item in the hand: selects it on the hotbar, or swaps it from the backpack into the current slot.
- `Interact(query, hand?)`: Packets, not mouse clicks: these work with a menu open too. q (optional) first puts that item in the hand. Interact = use (the targeted entity, then the targeted block, then the item: cast the rod, throw, place). Returns local "entity", "block", "item", "busy" or "none" (false when q was not found).
- `UseItem(item?, hand?)`: only the item itself (never the block or entity in front of you).
- `Hit(query?)`: Hit = attack the targeted entity, start breaking the targeted block, or swing. Returns "entity", "block" or "none".
- `InteractStart(query, hand?)`: InteractStart: starts using the item (eat, drink, draw a bow, charge a trident, block with a shield) and keeps using it until InteractStop, even with a menu open.
- `InteractStop()`: Interact stop.
- `Swing(hand?)`: Swing.
- `UseOffhand()`: Use offhand.
- `StopUsing()`: Stops using.
- `IsUsing()`: Returns a boolean and elapsed use ticks, or false and 0 outside a world.
- `GetAttackCharge()`: Returns the attack charge.
- `GetCooldown(slot?)`: Returns the cooldown.
- `DropItem(all?)`: Drop item.
- `SwapHands()`: Swap hands.
- `GetMiningSpeed(item or slot, block)`: how fast that item breaks the block (1 = hand). Second value: whether it drops.
- `CanHarvest(item or slot, block)`: true when breaking the block with that item drops it.
- `OnItemAmountChange:Connect(function(old, new, item) end)` (event): fires when the total count for a stack key changes.
- `OnUsingChanged:Connect(function(before, after, ticksBefore, ticksAfter) end)` (event): reports the start or end of sustained item use. Sampled each tick. Stopping use does not tell you whether it completed or was cancelled.
- `GetItemData(slot?)`: {Id, Count, Name, Lore, Enchantments = {{Id, Level}}, Damage, MaxDamage, Unbreakable, Glint, Components = {["minecraft:x"] = "value"}, Give = "/give syntax"}. slot: 1-41, default the held item.
- `EditItem(slot?, changes)`: EditItem(changes) or EditItem(slot, changes): changes Name, Lore, Enchantments ({Sharpness = 5} or {{Id = "sharpness", Level = 5}}), StoredEnchantments (books), Count, Damage, Unbreakable, Glint (true / false / "default"), Id (another item, keeping the data), Components ({["minecraft:max_stack_size"] = "64"}). Returns "creative" or "singleplayer" (where it was applied).
- `GiveItem(give, slot?)`: GiveItem('diamond_sword[enchantments={sharpness:5}] 1', slot?): an item from /give syntax (needs creative or singleplayer).
- `GetEnchantmentList()`: every enchantment id ("minecraft:sharpness", ...).
- `CanEditItems()`: true, "creative" / "singleplayer", or false and why.
- `GetNbt(item?, asTable?)`: the item's NBT (item = slot number or item object; nothing = the held item). GetNbt() -> '{count:1,id:"minecraft:diamond_sword",components:{...}}'; GetNbt(1, true) -> a table.
- `GetNbtTable(item?)`: the same as GetNbt(item, true).
- `SetNbt(item, nbt)`: replaces the item in that slot (text or table, like GetNbt gives). Creative mode only. Returns true, or false and why. Example: change the name with components = {["minecraft:custom_name"] = "Hi"}.
- `ToSnbt(table)`: a table as SNBT text. IsValidNbt(text): true when it is a valid item (id, count), else false, error.
- `IsValidNbt(text)`: true when it is valid nbt.
- `GetDurability(slot?)`: left, max, percent of the item in a slot (the held item when nil).
- `GetUseState()`: GetUseState() returns Hand ("Main" or "Off"), RemainingTicks and CooldownGroup for the item in use. When idle only RemainingTicks = 0 is present. Returns nil outside a world.
- `OnUseStateChanged:Connect(function(before, after) end)` (event): compares GetUseState() every tick including remaining time.
- `GetMapData(slot?)`: GetMapData(slot?) reads a player slot (1-41, default main hand). Returns Id, Scale, Locked, Revision, Colors, Palette and Decorations. For x,y from 0 to 127 use Palette[Colors[1 + x + y*128] + 1] for unsigned ARGB. Up to 256 decorations have Type, Sprite, signed X and Y in half pixels from center, Rotation (0-15), optional Name. Truncated marks extra decorations. Returns nil outside a world or nil with "not_map" or "unavailable".
- `GetMapChangedSignal(slot?)`: GetMapChangedSignal(slot?) watches a player slot (default main hand) every 10 ticks, only while connected. Fires (before, after) with Id, Scale, Locked and Revision for pixels and decorations, or nil for unavailable maps.
- `GetActiveCooldowns(offset?, limit?)`: GetActiveCooldowns(offset?, limit?) returns active CooldownGroup, DurationTicks, RemainingTicks and Fraction (0-1) for each group, including those absent from inventory, and nextOffset. Limit 1-256 (default 256). Start at 0, stop at nil. Third result scan_limit marks 65536 scanned entries. Returns nil outside a world.
- `GetComponents(slot)`: GetComponents(slot) returns effective component values by ID and a list of unavailable IDs. Accepts a player Item or slot 1-41. Returns nil for an empty slot or outside a world.
- `CompareSlots(a, b)`: CompareSlots(a, b) returns three booleans: same item type, same type and components, same stack including count. Use player Items or slots 1-41. Returns nil outside a world.
- `GetCooldownChangedSignal(slot)`: GetCooldownChangedSignal(slot) returns a Signal for one player slot (1-41). Receives before, after fractions (0-1) each tick the value changes, including when a different stack replaces the item.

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
- `OnMenuOpen:Connect(function() end)` (event): the Luancher scripts panel opened.
- `OnConsoleOpen:Connect(function() end)` (event): the F9 console opened.
- `OnConsoleLog:Connect(function(message, type, source) end)` (event): receives a console line, its type ("print", "warn" or "error") and script name. Output and errors from the handler stay visible without triggering more log events, even after a wait.
- `MLua` (functions below)
- `MLua.Run(code, ...)`: Run Lua source and return its results. Syntax and runtime errors reach the caller. Use pcall to catch them.
- `MLua.Load(code)`: MLua.Load(code): compiles the code to a function without running it (nil, error on a syntax error).
- `MLua.Version` (string): Engine version.

### Services.MinecraftSettings

- `Set(name, value)`: Sets the .
- `Get(name)`: Returns the value.
- `List()`: List.
- `VideoSettings` (functions below): Settings in Enum.VideoSettings.
- `VideoSettings.Get(setting)`: Read a value from Enum.VideoSettings.
- `VideoSettings.Set(setting, value)`: Change a value from Enum.VideoSettings.
- `VideoSettings.get(setting)`: Alias of Get.
- `VideoSettings.set(setting, value)`: Alias of Set.
- `AudioSettings` (functions below): Settings in Enum.AudioSettings.
- `AudioSettings.Get(setting)`: Read a value from Enum.AudioSettings.
- `AudioSettings.Set(setting, value)`: Change a value from Enum.AudioSettings.
- `AudioSettings.get(setting)`: Alias of Get.
- `AudioSettings.set(setting, value)`: Alias of Set.
- `ControlSettings` (functions below): Settings in Enum.ControlSettings.
- `ControlSettings.Get(setting)`: Read a value from Enum.ControlSettings.
- `ControlSettings.Set(setting, value)`: Change a value from Enum.ControlSettings.
- `ControlSettings.get(setting)`: Alias of Get.
- `ControlSettings.set(setting, value)`: Alias of Set.
- `ChatSettings` (functions below): Settings in Enum.ChatSettings.
- `ChatSettings.Get(setting)`: Read a value from Enum.ChatSettings.
- `ChatSettings.Set(setting, value)`: Change a value from Enum.ChatSettings.
- `ChatSettings.get(setting)`: Alias of Get.
- `ChatSettings.set(setting, value)`: Alias of Set.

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

### Services.ModelService

ModelService loads client-only 3D models from scripts/workspace. Clear releases imports and attachments.

- `Load(path)`: Load(path) returns a Model from a relative .obj (optional .mtl and PNG) or .glb path, e.g. "models/hat.glb". Invalid files raise a Lua error. Use pcall(Services.ModelService.Load, path) to display it in a UI.
- `LoadAsync(path)`: LoadAsync(path) returns a Model or raises the import error. File parsing runs in the background. Call from a script, spawn or a signal callback. Yields while pending. Older builds fall back to Load. Waits at most 1200 ticks. A load started in a world discards its result after death or world change. Menu imports can finish after joining.

### Services.NotificationService

- `Notify(optionsOrTitle, text?, duration?, color?)`: Show a local notification. Pass a table with Title, Text, Duration (seconds, default 4) and Color or pass those arguments in order.
- `Narrate(text)`: Narrate(text) queues up to 512 characters with the system narrator. Returns false if disabled or blank.

### Services.PacketService

- `Send(descriptor, ...)`: Send a named preset from InventoryPackets, MovementPackets or ActionPackets. Send, Resend and Process share 40 calls per tick.
- `GetFieldTypes(nameOrClass, direction?)`: Map field names to Java types. Specify "in" or "out" for shared packet IDs.
- `Resend(packet, changes?)`: send an outgoing packet or handle an incoming one locally. Changes are optional. Requires an active play connection. Packets exclusive to other protocol phases are rejected.
- `Create(nameOrClass, fields?, direction?)`: build a packet without sending it. Example: Create("set_carried_item", {slot = 0}, "out"). Use "in" or "out" to select a direction for shared ids. Text components accept strings or {Json = json}. Create("custom_payload", {payload={Channel="minecraft:brand", brand="Luancher"}}, "out") builds an outgoing brand payload. Use "in" for the incoming direction. Entity movement delta accepts {xa=1, ya=0, za=0} or {steps={{xa=1, ya=0, za=0, ticks=1}}} in protocol units. Registry keys and holders accept "registry|id". Use decimal strings for long integers outside Lua's exact range. NBT fields accept {Snbt = text}. For "bundle" use {packets = {{Class = "ClientboundSetHealthPacket", Fields = {health = 15}}}}. Raw hotbar slots start at zero. Use named fields and at least one movement step.
- `PacketSent:Connect(function(info) end)` (event): Observe outgoing traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.
- `PacketReceived:Connect(function(info) end)` (event): Observe incoming traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.
- `InventoryPackets` (functions below): Named presets for PacketService.Send.
- `InventoryPackets.InventoryClose` (table): Close the open container (optional: id). Name = container_close, PacketId = container_close.
- `InventoryPackets.OpenInventory` (table): Tells the server the inventory was opened. Name = open_inventory, PacketId = player_command.
- `InventoryPackets.SetHeldSlot` (table): Change the held slot (1-9). Name = set_carried_item, PacketId = set_carried_item.
- `InventoryPackets.SwapOffhand` (table): Swap hands. Name = swap_offhand, PacketId = player_action.
- `InventoryPackets.DropItem` (table): Drop 1 item from the hand. Name = drop_item, PacketId = player_action.
- `InventoryPackets.DropStack` (table): Drop the whole stack from the hand. Name = drop_all_items, PacketId = player_action.
- `InventoryPackets.SelectTrade` (table): Select a trade offer (1..n). Name = select_trade, PacketId = select_trade.
- `MovementPackets` (functions below): Named presets for PacketService.Send.
- `MovementPackets.OnGround` (table): On-ground state (true/false). Name = on_ground, PacketId = move_player_status_only.
- `MovementPackets.Position` (table): Position x, y, z [, onGround]. Name = position, PacketId = move_player_pos.
- `MovementPackets.Rotation` (table): Rotation yaw, pitch [, onGround]. Name = rotation, PacketId = move_player_rot.
- `MovementPackets.StartSprint` (table): Start sprinting. Name = start_sprinting, PacketId = player_command.
- `MovementPackets.StopSprint` (table): Stop sprinting. Name = stop_sprinting, PacketId = player_command.
- `MovementPackets.StartElytra` (table): Open the elytra. Name = start_fall_flying, PacketId = player_command.
- `ActionPackets` (functions below): Named presets for PacketService.Send.
- `ActionPackets.Respawn` (table): Respawn after death. Name = respawn, PacketId = client_command.
- `ActionPackets.RequestStats` (table): Request statistics. Name = request_stats, PacketId = client_command.
- `ActionPackets.ReleaseUseItem` (table): Release the used item. Name = release_use_item, PacketId = player_action.
- `ActionPackets.StopSleeping` (table): Leave the bed. Name = stop_sleeping, PacketId = player_command.

### Services.PlayerService

- `LookAt(target, seconds?, speed?)`: the player (head, body, walking) turns to target, the camera does not move. Same as CameraService.SilentLookAt. ClearLook() ends it.
- `ClearLook()`: Clears look.
- `SetSpeed(multiplier)`: Sets the speed.
- `GetSpeed()`: Returns the speed.
- `ResetSpeed()`: Resets speed.
- `SetFly(on)`: true / number turns it on, false / nil turns it off
- `IsFlying()`: true when it is flying.
- `SetFlySpeed(multiplier)`: Sets the fly speed.
- `SetNoFall(on)`: true / number turns it on, false / nil turns it off
- `SetCriticals(on)`: SetCriticals(true): every attack packet you send (clicks, KillAura, Entity:Attack) is preceded by two tiny position packets, so the server counts the hit as a critical while you stand on the ground.
- `SetAutoSprint(on)`: true / number turns it on, false / nil turns it off
- `SetFastPlace(on)`: SetFastPlace(true): holding right click places blocks / uses items every tick, without the normal 4-tick wait.
- `SetKnockback(horizontal?, vertical?)`: scales the knockback the server gives you (hits, explosions). 0, 0 = none, nil = normal.
- `SetNoSlow(on)`: SetNoSlow(true): eating, bows, shields, soul sand, honey, cobwebs and berry bushes do not slow you down.
- `SetSlippy(friction?)`: SetSlippy(0.98): every block is that slippery (ice 0.98, blue ice 0.989, normal 0.6). nil = normal.
- `GetVehicle()`: what you ride {Id, Type, Position, Velocity, OnGround, Yaw}, or nil.
- `SetVehicleVelocity(velocity or x, y, z)`: SetVehicleVelocity(Vector3): moves what you ride (boats, horses, pigs, minecarts). Returns false when you ride nothing.
- `SetJesus(on)`: SetJesus(true): walk on water and lava (sneak to go in).
- `SetTimer(multiplier?)`: SetTimer(2): the game ticks for you faster (2 = twice as fast, 0.5 = slower). nil or 1 = normal.
- `SetStepHeight(height?)`: Sets the step height.
- `SetJumpPower(power?)`: Sets the jump power.
- `SetGravity(gravity?)`: Sets the gravity.
- `SetReach(distance?)`: Sets the reach.
- `SetSafeFallDistance(distance?)`: Sets the safe fall distance.
- `GetMods()`: Returns the mods.
- `ResetAll()`: Resets all.
- `Info()`: Info.
- `GetName()`: Read the local player name.
- `GetPosition()`: Position in blocks or nil outside a world. Use GetBlockPosition for whole coordinates.
- `GetBlockPosition()`: Floors each coordinate. Returns nil outside a world. Subtract 1 from Y for the block below.
- `GetVelocity()`: Movement vector or nil outside a world. Refresh after waiting.
- `SetVelocity(pos or x, y, z)`: Sets the velocity.
- `AddVelocity(pos or x, y, z)`: Adds velocity.
- `Jump(force?)`: Jump.
- `Sprint(on)`: Sprint.
- `Sneak(on)`: Sneak.
- `Walk(direction, seconds?)`: Walk.
- `StopMoving()`: Stops moving.
- `GetHealth()`: Returns the health.
- `GetMaxHealth()`: Returns the max health.
- `GetHunger()`: Returns the hunger.
- `GetSaturation()`: Returns the saturation.
- `GetArmor()`: Returns the armor.
- `GetXP()`: Experience level and progress toward the next level, or nil outside a world.
- `GetGamemode()`: Returns the gamemode.
- `IsOnGround()`: true when it is on ground.
- `IsInAir()`: In the air: not on the ground, not swimming, not climbing, not flying.
- `GetFallDistance()`: Returns the fall distance.
- `IsInWater()`: true when it is in water.
- `IsInLava()`: true when it is in lava.
- `IsClimbing()`: true when it is climbing.
- `IsSwimming()`: true when it is swimming.
- `CritPossible(minCharge?)`: CritPossible(): a hit right now would be a critical hit (the same checks as Minecraft): falling, not on the ground, not climbing, not in water, not blind, not riding, not sprinting, attack charged > 90%.
- `GetCritState()`: the raw data a crit decision needs, so code can do its own math: {Fall, VelocityY, OnGround, InWater, InLava, Climbing, InWeb, Levitation, Flying, Gliding, Riding, Blind, Sprinting, Charge, JumpDown}
- `MacePossible()`: holding a mace and falling far enough for a smash attack (more than 1.5 blocks, not on elytra).
- `HasEffect(effect)`: true when it has effect.
- `AddClientEffect(effect, seconds?, level?)`: Adds client effect.
- `RemoveClientEffect(effect)`: Removes client effect.
- `Respawn()`: Respawn.
- `RunCommand(cmd)`: Run command.
- `InGame()`: In game.
- `SetSpeedMode(mode, value?)`: SetSpeedMode(Enum.SpeedMode.Velocity, 2): Attribute, Velocity, CFrame, Effect or Strafe. nil turns it off.
- `SetFlyMode(mode, value?)`: SetFlyMode(Enum.FlyMode.CFrame, 1): Creative, Velocity, CFrame, Glide or Jetpack. nil turns it off.
- `GetMovementModes()`: Returns the movement modes.
- `ResetMovement()`: Resets movement.
- `OnHealthChanged:Connect(function(before, after, maxBefore, maxAfter) end)` (event): reports healing, damage or maximum health changes every five ticks.
- `OnAbsorptionChanged:Connect(function(before, after) end)` (event): compares absorption points every five ticks.
- `OnArmorChanged:Connect(function(before, after) end)` (event): compares armor points every five ticks.
- `OnHungerChanged:Connect(function(before, after) end)` (event): compares food levels every five ticks.
- `OnSaturationChanged:Connect(function(before, after) end)` (event): compares food saturation every five ticks.
- `OnXPChanged:Connect(function(levelBefore, levelAfter, progressBefore, progressAfter) end)` (event): compares level and bar fraction every five ticks.
- `OnGamemodeChanged:Connect(function(before, after) end)` (event): compares game mode names every five ticks.
- `OnMovementChanged:Connect(function(before, after) end)` (event): compares movement flags each tick. Both tables include OnGround, InWater, InLava, InWeb, Climbing, Riding, Flying, Gliding and Sprinting. Coordinate changes alone do not trigger it.
- `GetHealthStats()`: PlayerService: health stats in one call, plus a few shortcuts.
- `GetAbsorption()`: Returns the absorption.
- `GetFood()`: Returns the food.
- `IsHungry(below?)`: true when it is hungry.
- `GetEffects()`: GetEffects() returns the same effect list as EffectService.GetEffects(), empty outside a world.
- `GetTarget()`: what you look at: the entity under the crosshair, else the block, else nil.
- `GetTargetEntity()`: The entity under the crosshair, or nil if no entity is targeted.
- `GetTargetBlock()`: Returns the target block.
- `Click(button?)`: a real mouse click: "Left" (default; attack or start mining), "Right" (use / place), "Middle" (pick block).
- `IsMouseButtonDown(button?)`: see UserInputService.IsMouseButtonDown.
- `LeftClick()`: Left click.
- `RightClick()`: Right click.
- `MiddleClick()`: Middle click.
- `Attack(entity?)`: Attack(entity?) requests an attack. With an entity it returns no values. With no argument it returns whether the client found a crosshair target. Neither form confirms damage.
- `Interact(entity?)`: Interact(entity?) returns the local consumed flag and, for an explicit entity, the result name too. Without an argument it targets the entity or block under the crosshair. It does not wait for the server.
- `UseItem()`: uses the held item (eat, throw, shoot...), like a right click into the air.
- `OnClick:Connect(function(target, event) end)` (event): Alias of EventService.OnClick.
- `OnInteract:Connect(function(block, event) end)` (event): Alias of EventService.OnInteract.
- `OnInteractEntity:Connect(function(entity, event) end)` (event): Alias of EventService.OnInteractEntity.
- `OnAttack:Connect(function(entity, event) end)` (event): Alias of EventService.OnAttack.
- `OnBreak:Connect(function(block, event) end)` (event): Alias of EventService.OnBreak.
- `OnPlace:Connect(function(block, event) end)` (event): Alias of EventService.OnPlace.
- `OnUseItem:Connect(function(item, event) end)` (event): Alias of EventService.OnUseItem.
- `OnJump:Connect(function(position, event) end)` (event): Alias of EventService.OnJump.
- `OnDrop:Connect(function(item, event) end)` (event): Alias of EventService.OnDrop.
- `OnSlotChange:Connect(function(slot, event) end)` (event): Alias of EventService.OnSlotChange.
- `OnSwapHands:Connect(function(item, event) end)` (event): Alias of EventService.OnSwapHands.
- `OnDamage:Connect(function(amount, event) end)` (event): Alias of EventService.OnDamage.
- `OnDeath:Connect(function(message, event) end)` (event): Alias of EventService.OnDeath.
- `OnRespawn:Connect(function(position, event) end)` (event): Alias of EventService.OnRespawn.
- `OnSneak:Connect(function(on, event) end)` (event): Alias of EventService.OnSneak.
- `OnSprint:Connect(function(on, event) end)` (event): Alias of EventService.OnSprint.
- `OnVelocity:Connect(function(velocity, event) end)` (event): Alias of EventService.OnVelocity.
- `OnTeleport:Connect(function(position, event) end)` (event): Alias of EventService.OnTeleport.
- `GetAdvancements(offset?, limit?)`: GetAdvancements(offset?, limit?) returns a page of client-known advancements and nextOffset, or nil outside a world. Rows contain Id, Done, Progress (0-1) and optional Parent, Title and Hidden. Start at 0, stop at nil. Limit 1-128 (default 128). Third result "scan_limit" marks a capped scan at 65536 entries.
- `GetAdvancement(id)`: GetAdvancement(id) adds Description when available, Requirements (all groups, any name per group) and Criteria keyed by name with Done and optional ObtainedAt (Unix milliseconds). Truncated marks the 128-entry or 256-character name cap. Returns nil outside a world or nil, "unknown_advancement" if the server has not shared this ID.
- `GetAdvancementChangedSignal(id)`: GetAdvancementChangedSignal(id) returns a signal firing (before, after) every 20 ticks on changes to this advancement. Snapshots contain Id, Done, Progress and a criterion Revision, or nil for a missing advancement.
- `OnAdvancementsChanged:Connect(function(changes) end)` (event): reports Added, Updated (progress replaced) and Removed advancement IDs every 10 ticks. Truncated marks more than 256 changes or a scan beyond 65536 rows. Use GetAdvancement(id) for criteria.

### Services.Players

- `GetPlayers()`: Returns the players.
- `GetPlayer(name)`: Returns the player.
- `GetNearestPlayer(radius?)`: Returns the nearest player.
- `PlayerAdded:Connect(function(player) end)` (event)
- `PlayerRemoving:Connect(function(player) end)` (event)
- `GetOnlinePlayers(offset?, limit?)`: GetOnlinePlayers(offset?, limit?) returns client-known profiles and nextOffset, including players outside entity range. Entries have UUID, Name, Listed, Gamemode, Ping and Order. Start at 0, stop at nil. Limit defaults to 256, maximum 1024. Returns nil outside a world. Third result "scan_limit" indicates a capped scan at 65536 entries.
- `OnRosterChanged:Connect(function(before, after) end)` (event): samples membership, listed status and gamemode every 20 ticks. Snapshots contain Count and Revision, with Truncated beyond 65536 profiles. Ping changes alone are ignored.
- `LocalPlayer` (LocalPlayer): Live player data. Use PlayerService for actions.

### Services.RenderService

- `SetFullbright(on)`: Sets the fullbright.
- `SetItemPhysics(on)`: SetItemPhysics(true): items on the ground lie flat and stop bobbing and spinning.
- `GetBlocks(block, limit?, fromCamera?)`: GetBlocks(block or {blocks}, limit?, fromCamera?): those blocks in every loaded chunk (all the game can draw, the whole render distance), nearest to the camera first (also in freecam). fromCamera = false: nearest to the player first. for _, b in ipairs(Services.RenderService.GetBlocks({"diamond_ore", "deepslate_diamond_ore"})) do b:Highlight() end
- `GetEntities(limit?, fromCamera?)`: every entity your game knows and can draw (not only near you), nearest first.
- `SetNoRender(what, on?)`: SetNoRender("Fire", true) or SetNoRender({Fire = true, Pumpkin = true, ...}): hides screen effects. Parts: Fire, Water (overlays), Totem (animation), Pumpkin (also powder snow), Vignette, Portal, Nausea.
- `Highlight(obj, color)`: Highlight.
- `Unhighlight(obj)`: Unhighlight.
- `ClearHighlights()`: Clears highlights.
- `SetFov(degrees)`: Sets the fov.
- `SetPerspective(perspective)`: Sets the perspective.
- `SetXray(on?, opts?)`: SetXray(true, {blocks = {Enum.Blocks.Diamond_Ore, ...}, transparency = 1}): every other block becomes see-through (keeps its texture and collision at transparency below 1). SetXray(false) turns it off.
- `IsXray()`: true when it is xray.
- `DrawLine(from, to, properties?)`: DrawLine(from, to): a 3D line drawn every frame (follows moving entities without lag). from / to: Vector3, an entity, a block, or "camera" (the tracer start). Returns a drawing: line.Color = Color3.new(1, 0, 0)  line.Transparency = 0.3  line.Thickness = 2  line.Visible = false line.From = ... / line.To = ...  line:Remove()
- `DrawBox(target, properties?)`: a box around an entity or a block, or at a Vector3 with props.Size. Box fields: Color, Transparency, FillTransparency (1 = no fill), Thickness, Visible, AlwaysOnTop, Size, MaxDistance.
- `ClearDrawings()`: Clears drawings.
- `GetDrawingCount()`: Returns the drawing count.
- `SetLogo(on)`: Sets the logo.
- `IsLogoShown()`: true when it is logo shown.
- `SetThemeColor(color)`: SetThemeColor(Color3 or "#RRGGBB"): the Luancher theme colour in game (menus, logo, notifications, new Lua UI). The launcher calls it by itself when you pick another theme. Saved: it stays after a restart.
- `GetThemeColor()`: the theme colour as a Color3 (use it to give your own UI the launcher's colour).
- `SpawnParticle(id, pos, velocity?, opts?)`: SpawnParticle(id, pos, velocity?, opts?) returns a local particle as a LocalEffect or nil and a reason. Velocity defaults to zero with each axis in [-16, 16]. Options include Color and TargetColor (Color3 or RGB), Scale (0.01-4) and Block (ID, Block or Enum). Use TargetColor for dust_color_transition and Block for block particles. Use effect:Remove() or Clear to remove it early.
- `GetDisplayInfo()`: GetDisplayInfo() returns Width, Height, UiWidth, UiHeight, GuiScale, Language, Resources and Packs, even in menus.
- `GetTextLayout(text, width?)`: GetTextLayout(text, width?) wraps up to 4096 characters using the game font. Returns Width, Height, LineHeight and parallel arrays Lines and Widths. The optional width is in UI pixels.
- `OnDisplayChanged:Connect(function(before, after) end)` (event): compares display, language and resource data every ten ticks, even in menus.
- `OnParticles:Connect(function(batch, skipped) end)` (event): receives up to 128 local spawns (Id, X, Y, Z, DX, DY, DZ) per tick and the overflow count.

### Services.RunService

- `Delay(seconds, fn, ...)`: Schedule fn with the remaining arguments after the given seconds.
- `Spawn(fn, ...)`: Start fn in another Lua thread with the remaining arguments.
- `Wait(seconds?)`: Yield the current Lua thread for the requested seconds.
- `GetTick()`: Returns the tick.
- `IsInGame()`: Check whether the player is in a world before reading game state.
- `Heartbeat:Connect(function(dt, tick) end)` (event): Every game tick. dt is 0.05 seconds and tick is the tick counter.
- `Stepped:Connect(function(dt, tick) end)` (event): Alias of RunService.Heartbeat.
- `RenderStepped:Connect(function(dt, tick) end)` (event): Alias of RunService.Heartbeat. Fires on ticks, independent of frame rate.
- `WorldJoined:Connect(function() end)` (event): Fires when the local player enters a world.
- `WorldLeft:Connect(function() end)` (event)
- `GetDroppedEventCount()`: GetDroppedEventCount() returns the number of events lost to this execution's full event queue.
- `GetScriptProfile()`: GetScriptProfile() returns Name, Execution, Status, Enabled, MemoryKiB, EventsDropped and Callbacks even in menus. With profiling enabled (Shift+F5), callback rows have Callback, Resumes, TotalMs, MeanMs and MaxMs. Timings include nested calls and exclude waits and debugger pauses. Memory covers this Lua state.
- `OnFrame:Connect(function(deltaSeconds) end)` (event): fires on each completed client frame, including menus. Keep callbacks short. RenderStepped remains a Heartbeat alias and fires once per tick.
- `ResourcesReloaded:Connect(function(generation) end)` (event): fires after each successful resource load with its increasing generation number.
- `HudFrames:Connect(function(count, partialTick) end)` (event): reports HUD draws since the last tick and the most recent partial tick, once per active tick.

### Services.ScoreboardService

- `GetObjectives()`: {Name, DisplayName, Criteria, RenderType, Slots = {"sidebar", "list", ...}} for every objective.
- `GetObjective(name)`: Returns the objective.
- `GetDisplayed(slot)`: the objective name shown in "sidebar", "list" (Tab) or "below_name", or nil.
- `GetScores(objective)`: GetScores(objective) returns {Owner, Text, Score, ScoreText, Hidden} entries, highest first, or nil if unavailable.
- `GetScore(player, objective)`: the number, or nil. player = a name or an entity.
- `GetTeams()`: {Name, DisplayName, Prefix, Suffix, Color, Players = {names}} for every team.
- `GetTeam(player)`: the team of a player (a name or an entity), or nil.
- `IsTeammate(player)`: true when the player is in your team.
- `OnTeamsChanged:Connect(function(before, after) end)` (event): compares visible scoreboard teams and their members every five ticks.
- `OnObjectivesChanged:Connect(function(before, after) end)` (event): compares scoreboard objectives and their display slots every five ticks.
- `GetScoresChangedSignal(objective)`: GetScoresChangedSignal(objective) returns a Signal for the named objective's GetScores() array. Receives the previous and current entries on changes, sampled every five ticks.

### Services.ServerService

- `Respawned:Connect(function(info) end)` (event): Respawned:Connect(function(info) ... end): after an incoming respawn is applied. info.PreviousDimension and info.Dimension are ids. DimensionChanged distinguishes a dimension switch.
- `ConnectionChanged:Connect(function(info) end)` (event): ConnectionChanged:Connect(function(info) ... end): Kind is Phase, Transfer or Disconnected. ConnectionId groups events for one connection. Phase is the protocol id. Transfers include Host and Port. Disconnected includes the final Reason. Server-list pings use the status phase. Events arrive on a later tick. Up to 64 transitions are buffered per script before dispatch. The oldest is discarded on overflow.
- `GetConnectionInfo()`: Connected, Memory, Phase (offline without a play connection), Accepting, AverageReceived and AverageSent (smoothed packets per second).
- `Ping(address)`: wait up to ten seconds for a Minecraft server-list reply without joining. One pending query per script. Returns Success, Ping (ms), Protocol, Version, Motd, Online and MaxPlayers (-1 if hidden), or Success=false and Error.
- `GetInfo()`: {Address, Name, Singleplayer, Connected, Ping, Players, Brand, LastAddress}
- `GetAddress()`: Returns the address.
- `GetPing()`: Returns the ping.
- `IsSingleplayer()`: true when it is singleplayer.
- `GetPlayers()`: the tab list {Name, UUID, Ping, Gamemode, DisplayName}, also players far away.
- `IsOnline(name)`: true when it is online.
- `Disconnect()`: queue leaving the current world and return false if already out of game.
- `Connect(address)`: request a server connection from the menu and return true when queued.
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
- `OnChange:Connect(function(sidebar) end)` (event)

### Services.SoundService

- `Play(sound, volume?, pitch?)`: Plays it.
- `PlayClick()`: Plays click.
- `PlayLevelUp()`: Plays level up.
- `PlayAt(sound, pos, volume?, pitch?, loop?)`: PlayAt(sound, pos, volume?=1, pitch?=1, loop?=false) returns a local positional LocalEffect or nil and a reason. Volume is 0 to 4, pitch is 0.5 to 2. Call effect:Remove() to stop playback early. Clear stops owned effects.
- `PlayOn(sound, entity, volume?, pitch?, loop?)`: PlayOn(sound, entity, volume?=1, pitch?=1, loop?=false) follows an Entity, LocalPlayer or numeric entity ID. Volume is 0 to 4, pitch is 0.5 to 2. Returns a LocalEffect or nil with no_world, no_entity, unknown_sound or not_started.
- `OnEnded:Connect(function(handle, reason) end)` (event): fires for this execution's PlayAt and PlayOn sounds. Compare handle to effect.Handle. Reason is finished, removed, entity_removed or world_changed.
- `OnSound:Connect(function(data) end)` (event): receives Id, Category, Volume, Pitch, Relative, Loop, X, Y, Z and Distance for local playback.

### Services.StorageService

- `Set(key, value?)`: Sets the .
- `Get(key, default?)`: Returns the value.
- `Delete(key)`: Delete.
- `Keys()`: Keys.

### Services.SwarmService

- `Send(text, channel?)`: to every other game. channel (default "main") lets several swarms run apart.
- `GetId()`: this game's id in the swarm (changes every start).
- `OnMessage:Connect(function(text, sender, channel) end)` (event)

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
- `OnTitle:Connect(function(title, subtitle) end)` (event)

### Services.TweenService

- `Create(object, info, goals)`: Prepare a transition to a table of target properties. Supply seconds or an info table with Time. Call :Play() to begin.

### Services.UserInputService

- `IsKeyDown(key)`: true while the key is down, pressed by you or held by a script. key = Enum.KeyCode.W, "w", "space"...
- `IsMouseButtonDown(button?)`: true while that mouse button is down: pressed by you or held by a script (Press / Hold / Click). button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1 (default 1).
- `IsMouseButtonPressed(button?)`: like IsMouseButtonDown, but only your real mouse (scripts holding a button do not count).
- `IsLeftMouseDown()`: the same as IsMouseButtonDown(1).
- `IsRightMouseDown()`: the same as IsMouseButtonDown(2).
- `IsMiddleMouseDown()`: the same as IsMouseButtonDown(3).
- `GetMouseLocation()`: Returns a single table with X and Y in Lua UI pixels.
- `GetScreenSize()`: {X, Y}, the screen size in Lua UI pixels.
- `GetOpenScreen()`: the name of the open window ("InventoryScreen", "ChatScreen", "lua" for a Lua menu...) or nil.
- `CloseScreen()`: closes whatever window is open (chest, menu, chat). Minecraft keys (and simulated clicks) only act with no window open, unless SetMenuInput(true).
- `Click(input)`: a simulated tap, like a real key or mouse press: Minecraft key bindings react (attack, use, inventory...) and so do Luancher binds and IsKeyDown. input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g".
- `Press(input, seconds?)`: presses and lets go by itself after seconds (default one tap). Does not wait.
- `Hold(input)`: holds the key or button down until Release(input) or the end of the script.
- `Release(input)`: lets go of a held key or button.
- `ReleaseAll()`: lets go of everything this script holds.
- `SetMenuInput(on)`: SetMenuInput(true): every Minecraft key binding keeps working while a window is open (inventory, chests, chat, the Escape menu on a server), for simulated keys and buttons (Hold, Press, Click) and for PlayerService / ActionService movement: walking, jumping, sneaking, sprinting, attack and mining, use and place, drop, hotbar keys, swap hands. Your own clicks and typing still go to the window. Ends with the script; SetMenuInput(false) turns it off.
- `IsMenuInput()`: true while a script has SetMenuInput on.
- `SetMissDelay(on)`: SetMissDelay(false): a left click that hits nothing (air, too far) no longer blocks attacking and mining for half a second, so holding attack while the crosshair crosses gaps keeps mining at once. Ends with the script; SetMissDelay(true) brings the normal delay back. IsMissDelay(): false while a script has it off.
- `IsMissDelay()`: true when it is miss delay.
- `InputBegan:Connect(function(input) end)` (event)
- `InputEnded:Connect(function(input) end)` (event)

### Services.VersionService

VersionService: which Minecraft version and client brand servers see. Clear restores the real values.

- `SetVersion(name, protocol?, pingOnly?)`: SetVersion("1.21.1", protocol?, pingOnly?): servers see this version. The protocol number is looked up from the name (GetVersionList); give it for other versions. pingOnly = true changes only the server list ping, joining uses the real version. SetVersion(nil) puts back the real version. A server without ViaVersion refuses a version it does not run; a server with ViaVersion sends that version's packets, which this game cannot read for other versions, so joining with a fake version mostly fails.
- `GetVersion()`: {Name, Protocol, RealName, RealProtocol, Spoofed, PingOnly, Brand}
- `GetRealVersion()`: the running game version name and its protocol number.
- `SetBrand(brand?)`: SetBrand("vanilla"): the client brand servers see (normally "fabric"). SetBrand(nil) puts back the real one.
- `GetBrand()`: the brand servers see now.
- `GetProtocol(name)`: GetProtocol("1.20.1"): the protocol number of a version (763), or nil.
- `GetVersionList()`: {["1.8.9"] = 47, ...} every version with a known protocol number.
- `ResetVersion()`: Reset(): the real version and brand again. ResetVersion(): the real version again (the brand stays). Reset(): the real version and the real brand.
- `Reset()`: Resets it.

### Services.VillagerService

- `FindVillagers(radius?, profession?)`: Finds villagers (nil when there is none).
- `GetNearest(radius?, profession?)`: Returns the nearest.
- `IsTrading()`: true when it is trading.
- `GetTrades()`: {Input = {{Enum.Items.Carrot, 22}, {Enum.Items.Air, 0}}, Output = {Enum.Items.Emerald, 1}, IsLocked = false, Price, BasePrice, PriceChange (+ = price up, - = price down), IsDiscounted, IsMarkedUp, Demand, SpecialPriceDiff, Uses, MaxUses, UsesLeft, Xp}
- `GetOffers()`: Returns the offers.
- `FindTrade(query)`: Finds trade (nil when there is none).
- `Trade(index or item, times)`: Trade(index or item, times) returns the number of local result clicks, not a server purchase count.
- `Close(opts)`: Closes it.

### Services.WaypointService

- `Add(name, positionOrX?, y?, z?)`: Add("base", pos?) - pos defaults to where you stand.
- `Remove(name)`: Removes it.
- `Get(name)`: Returns the value.
- `GetAll()`: list of {Name, Position, Distance} for this save or server and dimension, nearest first.
- `GetLegacy()`: GetLegacy() returns old shared singleplayer points for the current dimension in GetAll format. Empty outside singleplayer. Copy a chosen point with Add(name, position). The old data stays intact.
- `Show(name, color)`: Show(name, color) / Hide(name): highlights the waypoint block.
- `Hide(name)`: Hides it.

### Services.WorldService

WorldService: time, weather, dimension, biome and light.

- `GetInfo()`: GetInfo() returns nil outside a world, otherwise one snapshot of Time, Day, Dimension, Biome, Light, IsRaining, IsThundering, PlayerCount (loaded players), FPS, Singleplayer and Server.
- `GetExplosionDamage(pos, power?, entity?)`: the damage an explosion at pos does to the entity (default: you), worked out like the server: distance, blocks in the way, difficulty, armor, protection and resistance. power: end crystal 6 (default), respawn anchor and bed 5, TNT 4, creeper 3. For CrystalAura: place where it hurts the target, not you.
- `GetTime()`: Daytime in ticks. Sunrise is 0, noon 6000 and midnight 18000.
- `GetDay()`: Returns the day.
- `IsDay()`: true when it is day.
- `IsNight()`: true when it is night.
- `IsRaining()`: true when it is raining.
- `IsThundering()`: true when it is thundering.
- `GetDimension()`: Dimension ID, for example minecraft:overworld.
- `GetBiome(pos or x, y, z)`: Biome at the given position. Omit all arguments to use your current position.
- `GetLight(pos or x, y, z)`: Total, block and sky light, then biome. Omit all arguments for your position.
- `CanMobsSpawn(pos or x, y, z)`: CanMobsSpawn(pos): block light 0 (mobs spawn in the dark since 1.18).
- `OnDimensionChanged:Connect(function(before, after) end)` (event): gives both dimension IDs when the client changes dimension in one session.
- `OnBiomeChanged:Connect(function(before, after) end)` (event): gives the previous and current biome IDs at your position.
- `OnWeatherChanged:Connect(function(wasRaining, raining, wasThundering, thundering) end)` (event): reports a change in either flag.
- `OnDayChanged:Connect(function(before, after) end)` (event): gives both day numbers, including time skips.
- `IsChunkLoaded(x, z)`: IsChunkLoaded(x, z) returns true if the column at these block coordinates is loaded, false outside a world.
- `GetColumn(x, z)`: GetColumn(x, z) takes block coordinates. Returns ChunkX, ChunkZ and available SurfaceY, MotionY, MotionNoLeavesY (highest matching block, inclusive), or nil if the column is not loaded.
- `GetBounds()`: GetBounds() returns inclusive MinY and MaxY, SeaLevel, dimension properties and Border, or nil outside a world.
- `GetBlockCollisions(min, max)`: GetBlockCollisions(min, max) returns overlapping block boxes with Vector3 Min and Max, or nil and a reason. Each side may span up to 8 blocks. An empty list means no collision. Missing terrain returns nil, "unloaded".
- `ClipAxis(min, max, axis, distance)`: ClipAxis(min, max, axis, distance) returns signed travel allowed by blocks along X, Y or Z, or nil and a reason. Use a box up to 8 blocks per side and a distance from -16 to 16. The player does not move.
- `Trace(origin, direction, options?)`: Trace(origin, direction, options?) returns a hit with Kind (Block, Fluid, Entity or Unloaded), Position, Distance and optional Face and BlockPosition, or nil and "miss" or "no_world". Direction length sets range (0, 256]. Shape = Outline/Collision/Visual, Fluid = None/Source/Any/Water, Entities = Pickable/None/Living/All. First is default.
- `GetLoadedChunks(offset?, limit?)`: GetLoadedChunks(offset?, limit?) returns a page of {ChunkX, ChunkZ} and nextOffset without loading terrain, or nil outside a world. Start at 0, stop at nil. Limit defaults to 256, maximum 1024. Use ChunkChanged for subsequent loads and unloads. Scans only the client cache (up to 65536 positions).
- `GetChunkSections(chunkX, chunkZ)`: GetChunkSections(chunkX, chunkZ) takes integer chunk coordinates from GetLoadedChunks, not block coordinates. Returns up to 256 sections from bottom to top. Each has SectionY, inclusive MinY and MaxY, OnlyAir, HasFluid, RandomBlockTicks, RandomFluidTicks and sorted Biomes IDs. Tick flags describe eligible content, not actual updates. Returns nil with "no_world", "unloaded" or "section_limit". Never loads terrain.
- `GetEntityCollisions(min, max, mover?)`: GetEntityCollisions(min, max, mover?) returns up to 128 entity boxes that can block the mover (default local player). Each row has Id, UUID, Type and world-space Vector3 Min and Max. Each query side must span more than 0 and at most 8 blocks. Pushable mobs need not block movement. Returns nil with "no_world", "unloaded", "unavailable" for a missing mover or "collision_limit". No terrain is loaded.
- `GetSimulationDistance()`: GetSimulationDistance() returns the server simulation distance in chunks, or nil outside a world.
- `OnSimulationDistanceChanged:Connect(function(before, after) end)` (event): compares the server simulation distance every 20 ticks.
- `GetHeights(x, z, width, depth)`: GetHeights(x, z, width, depth) reads a rectangle from its minimum block coordinates. Each side is 1-32 blocks. Returns a list ordered by Z then X. Each row has X, Z, Loaded and available SurfaceY, MotionY, MotionNoLeavesY as in GetColumn(). Missing terrain has Loaded=false. Never loads terrain. Returns nil outside a world.
- `GetRespawnPoint()`: GetRespawnPoint() returns the client world's default spawn with Dimension, Position, X, Y, Z, Yaw and Pitch. A personal bed or anchor and the actual next spawn location can differ. Returns nil when unavailable.
- `GetTickState()`: GetTickState() returns TickRate, Frozen, RunsNormally and StepsRemaining, or nil outside a world. RunsNormally is the client's current simulation decision. It can be true during a step while Frozen is true.
- `GetTickRate()`: GetTickRate() returns the server's configured ticks per second, or nil outside a world. This is not a measured TPS.
- `OnRespawnPointChanged:Connect(function(before, after) end)` (event): compares the client world's default spawn every ten ticks.
- `OnTickStateChanged:Connect(function(before, after) end)` (event): compares GetTickState each client tick, including individual steps.
- `OnTickRateChanged:Connect(function(before, after) end)` (event): compares the configured tick rate every ten ticks while subscribed.
- `GetRegistries(offset?, limit?)`: GetRegistries(offset?, limit?) returns client registry IDs and nextOffset, or nil outside a world. Offset starts at zero. Pages hold 1-256 IDs and the third result is "scan_limit" at 65536 rows.
- `GetRegistryEntries(registry, offset?, limit?)`: GetRegistryEntries(registry, offset?, limit?) returns up to 256 entry IDs and nextOffset. Returns nil outside a world or nil, "unknown_registry". The third result is "scan_limit" at 65536 rows.
- `GetRegistryTags(registry, offset?, limit?)`: GetRegistryTags(registry, offset?, limit?) returns up to 256 tag IDs without # and nextOffset. Returns nil outside a world or nil, "unknown_registry". The third result is "scan_limit" at 65536 rows.
- `GetRegistryTagMembers(registry, tag, offset?, limit?)`: GetRegistryTagMembers(registry, tag, offset?, limit?) returns up to 256 entry IDs and nextOffset. A leading # is optional. Returns nil outside a world or nil and unknown_registry or unknown_tag. The third result is "scan_limit" at 65536 rows.
- `GetTags(kind, id)`: GetTags(kind, id) returns sorted tag IDs for a Block, Item, Fluid or Entity ID, object or Enum. Returns nil and "unknown_id" or "no_world" when unavailable. Example: GetTags("Item", "minecraft:oak_log").
- `GetTagMembers(kind, tag)`: GetTagMembers(kind, tag) returns sorted Block, Item, Fluid or Entity IDs, or nil and "unknown_tag" or "no_world". The leading # is optional. Example: GetTagMembers("Block", "#minecraft:logs").
- `OnBorderChanged:Connect(function(before, after) end)` (event): compares GetBounds().Border every five ticks, including movement and resizing.
- `GetPrecipitationChangedSignal(pos)`: GetPrecipitationChangedSignal(pos) returns a Signal for Rain, Thunder and Precipitation changes at a fixed block. Receives before and after snapshots every five ticks when changed. An unloaded block gives nil.
- `GetWeatherAt(pos)`: GetWeatherAt(pos) returns local Precipitation, BiomePrecipitation, BaseTemperature, Rain and Thunder, Grass/Foliage/Water RGB integers, Sky/Fog/WaterFog RGB tables, SunAngle, MoonAngle, Clock, OverworldClock and GameTime. Returns nil outside the world or for an unloaded block.
- `LevelChanged:Connect(function(event) end)` (event): receives Dimension on entering a new client level, even in the same dimension.
- `ChunkChanged:Connect(function(event) end)` (event): receives Dimension, ChunkX, ChunkZ (chunk coordinates) and Loaded on chunk load or unload.

## Objects: fields and methods

Objects you get from services (a block, an entity, a face, an item...). Fields are read as `obj.Field`, methods are called as `obj:Method()`.

### Attachment

- `attachment:Set(opts)`: Update Offset, Rotation, Scale, Color, Transparency or HideInFirstPerson on this attachment.
- `attachment:Remove()`: Detach this instance while keeping the model loaded. Safe to repeat.

### BillboardMethods

- `billboard.Text` (string)
- `billboard.Color` (Color3)
- `billboard.Background` (Color3)
- `billboard.BackgroundTransparency` (number)
- `billboard.Offset` (number)
- `billboard.MaxDistance` (number)
- `billboard.TextScale` (number)
- `billboard.Box` (boolean)
- `billboard.Health` (boolean)
- `billboard.Distance` (boolean)
- `billboard.Tracer` (boolean)
- `billboard.Name` (boolean)
- `billboard.Visible` (boolean)
- `billboard:SetTarget(target, y?, z?)`: Follow an entity or ID, block, Vector3 or x, y, z coordinates.
- `billboard:Remove()`: Remove the billboard.
- `billboard:Destroy()`: Alias of Remove.

### Bind

- `bind.Key` (string)
- `bind.Name` (string)
- `bind.BindType` (string)
- `bind.KeyCode` (Enum.KeyCode)
- `bind.Enabled` (boolean)
- `bind.Active` (boolean)
- `bind.Presses` (number)
- `bind:Delete()`: bind:Delete(): removes it. bind:SetEnabled(on): pauses it (an active Hold / Toggle bind ends).
- `bind:SetEnabled(on)`: Turn the bind on or off without removing it.
- `bind:IsActive()`: bind:IsActive(): true while a Hold bind is held or a Toggle bind is on.
- `bind:SetActive(on)`: bind:SetActive(on): switches a Toggle bind by code (runs bindstart / bindend).
- `bind:Trigger()`: bind:Trigger(): runs bindstart now, as if the key was pressed.
- `bind:SetKey(key)`: bind:SetKey(key): moves the bind to another key or mouse button.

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
- `block.Y` (number)
- `block.Z` (number)
- `block.SkyLight` (number)
- `block.BlockLight` (number)
- `block.LightEmission` (number)
- `block.Friction` (number)
- `block.SpeedFactor` (number)
- `block.FullBlock` (boolean)
- `block.Liquid` (boolean)
- `block.Replaceable` (boolean)
- `block.CanSeeSky` (boolean)
- `block.Powered` (boolean)
- `block.Fluid` (string)
- `block.BlockEntity` (string?)
- `block.CollisionBox` (table?)
- `block:ResetTransparency()`: Make the block look normal again after SetTransparency.
- `block:Delete()`: Hide the block on your screen and walk through it. The server keeps it. Undo with UnDelete.
- `block:UnDelete()`: Bring back a block hidden with Delete.
- `block:Refresh()`: Read the block again at the same coordinates and return this object.
- `block:Highlight(color)`: Draw an outline around the block until Unhighlight. Color is optional.
- `block:Unhighlight()`: Remove the outline.
- `block:Interact()`: Right-click the block, e.g. open a chest or press a button.
- `block:GetBreakTime()`: block:GetBreakTime(): seconds to mine it with the held item (nil = can't be mined).
- `block:PacketMine(extraTicks?)`: block:PacketMine(extraTicks?) sends START, then STOP only for slower blocks. A change of tool or target aborts the pending dig. Returns true if the client observes air within two ticks of the last packet. A fast generator can replace the block before this is visible. Call again on a fresh block to send a new START.
- `block:PacketMineStart()`: block:PacketMineStart() sends a single START immediately. Repeat START for every new one-hit block. If you just changed hotbar slots, waitTicks(1) first so the server knows which item you hold.
- `block:PacketMineStop()`: Send the packet that finishes digging this block.
- `block:PacketMineAbort()`: Send the packet that cancels digging this block.
- `block:Place(options?)`: block:Place(options?): places the held block here. Against a neighbouring block, or right in the air when there is none (airplace). options: {Face = "up" | "down" | "north" | "south" | "east" | "west", Offhand = true, Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach.
- `block:Break(timeout?)`: Break(timeout?) returns whether the client sees air after mining for at most timeout seconds (default 10). The client can predict removal before the server replies. Changing the tool or target aborts the attempt.
- `block:DistanceTo(o)`: Distance in blocks to a position, block or entity.
- `block:GetNeighbor(face)`: Adjacent block in the given direction, for example "north".
- `block:GetNeighbors()`: Map with keys up, down, north, south, east and west.
- `block:Above()`: The block above this one.
- `block:Below()`: The block below this one.
- `block:Undelete()`: Alias of UnDelete.

### BossBar

- `bossBar.Name` (string)
- `bossBar.Color` (string)
- `bossBar.Overlay` (string)
- `bossBar.Progress` (number)
- `bossBar:Remove()`: Remove this local bar.
- `bossBar:Destroy()`: Alias of Remove.

### Camera

- `camera.Position` (Vector3)
- `camera.LookVector` (Vector3)
- `camera.Yaw` (number)
- `camera.Pitch` (number)
- `camera.FieldOfView` (number)
- `camera.Perspective` (Enum.Perspective)

### Color3

- `color.R` (number)
- `color.G` (number)
- `color.B` (number)
- `Color3.new(r, g, b)`: Color from red, green and blue, each 0 to 1.
- `Color3.fromRGB(r, g, b)`: Color from red, green and blue, each 0 to 255.
- `Color3.fromHex(hex)`: Color from text such as "#3DDC84".
- `Color3.fromInt(n)`: Color from a number such as 0x3DDC84.
- `Color3.fromHSV(h, s, v)`: Color from hue, saturation and value, each 0 to 1.
- `color:Lerp(o, t)`: A color between this one and another. 0 is this one, 1 the other.
- `color:ToHex()`: The color as text such as "#3DDC84".

### Connection

- `connection.Connected` (boolean)
- `connection:Disconnect()`: Stop listening. Calling this again is safe.

### Dialog

- `dialog.Id` (number): its number; DialogService.Get().LocalId is the same while it is open.
- `dialog.ButtonClicked` (event): (label, values) when one of its buttons is pressed; values = {key = value} of the inputs.
- `dialog.Closed` (event): fires once when it closes (button, Esc, another screen, dialog:Close()).
- `dialog:IsOpen()`: dialog:IsOpen(): true while your dialog is on screen.
- `dialog:Close()`: dialog:Close(): closes it (no button runs).

### Drawing

- `drawing.Color` (Color3)
- `drawing.Transparency` (number)
- `drawing.FillTransparency` (number)
- `drawing.Thickness` (number)
- `drawing.MaxDistance` (number)
- `drawing.Size` (Vector3)
- `drawing.Visible` (boolean)
- `drawing.AlwaysOnTop` (boolean)
- `drawing.From` (Vector3, Block, Entity or string)
- `drawing.To` (Vector3, Block, Entity or string)
- `drawing.Target` (Vector3, Block, Entity or string)
- `drawing:Remove()`: Remove this 3D drawing.
- `drawing:Destroy()`: Alias of Remove.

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
- `entity.X` (number)
- `entity.Y` (number)
- `entity.Z` (number)
- `entity.MaxHealth` (number)
- `entity.HealthPercent` (number)
- `entity.Absorption` (number)
- `entity.HorizontalDistance` (number)
- `entity.Pitch` (number)
- `entity.HeadYaw` (number)
- `entity.BodyYaw` (number)
- `entity.Speed` (number)
- `entity.ArmorValue` (number)
- `entity.EyeHeight` (number)
- `entity.FireTicks` (number)
- `entity.FallDistance` (number)
- `entity.Age` (number)
- `entity.HurtTime` (number)
- `entity.DeathTime` (number)
- `entity.ClassName` (string)
- `entity.DisplayName` (string)
- `entity.CustomName` (string?)
- `entity.Team` (string?)
- `entity.Profession` (string?)
- `entity.SkinModel` (string?)
- `entity.Gamemode` (string?)
- `entity.TabName` (string?)
- `entity.Level` (number?)
- `entity.Vehicle` (number?)
- `entity.OwnerId` (number?)
- `entity.HeldSlot` (number?)
- `entity.ItemAge` (number?)
- `entity.XP` (number?)
- `entity.Ghost` (boolean?)
- `entity.IsBaby` (boolean?)
- `entity.UsingItem` (boolean?)
- `entity.Blocking` (boolean?)
- `entity.Aggressive` (boolean?)
- `entity.Leashed` (boolean?)
- `entity.Persistent` (boolean?)
- `entity.Sitting` (boolean?)
- `entity.OwnedByMe` (boolean?)
- `entity.IsFriend` (boolean?)
- `entity.MyProjectile` (boolean?)
- `entity.PickupDelay` (boolean?)
- `entity.Passengers` (table?)
- `entity.MainHand` (table?)
- `entity.OffHand` (table?)
- `entity.IsLocalPlayer` (boolean)
- `entity.Sprinting` (boolean)
- `entity.Sneaking` (boolean)
- `entity.Swimming` (boolean)
- `entity.InWater` (boolean)
- `entity.InLava` (boolean)
- `entity.OnFire` (boolean)
- `entity.Invisible` (boolean)
- `entity.Glowing` (boolean)
- `entity.Riding` (boolean)
- `entity.Sleeping` (boolean)
- `entity.FallFlying` (boolean)
- `entity.Climbing` (boolean)
- `entity.Silent` (boolean)
- `entity.NoGravity` (boolean)
- `entity.HitboxModified` (boolean)
- `entity.LookVector` (Vector3)
- `entity.BoundingBox` (table)
- `entity:Refresh()`: Refresh this entity in place. False means it could no longer be found.
- `entity:ResetData(dataType)`: ResetData(dataType): undo what code changed on this entity (Enum.DataType.Hitbox, "Glow", "Highlight", "Billboard", "All").
- `entity:IsAlive()`: IsAlive() returns false for a dead or unloaded entity.
- `entity:Attack()`: Hit the entity with the held item.
- `entity:Interact()`: Right-click the entity, e.g. trade with a villager.
- `entity:LookAt(speed)`: Turn your view toward the entity.
- `entity:Highlight(color)`: Draw an outline around the entity until Unhighlight. Color is optional.
- `entity:Unhighlight()`: Remove the outline.
- `entity:Glow(on, color?)`: entity:Glow(on, color?): the glow outline, seen through walls. With a color (Color3) the outline has that color (Chams).
- `entity:GetExplosionDamage(pos, power)`: entity:GetExplosionDamage(pos, power): damage an explosion at pos would do to this entity (see WorldService).
- `entity:DistanceTo(o)`: Distance in blocks to a position, block or entity.
- `entity:PredictPosition(seconds?)`: entity:PredictPosition(seconds): where the entity will be if it keeps its velocity (for aiming at moving targets).
- `entity:IsLookingAt(target?, maxAngle?)`: entity:IsLookingAt(target?, maxAngle?): true when the entity looks at target (a position, block or entity; you by default) within maxAngle degrees (default 15).

### Event

- `event.Cancelable` (boolean)
- `event.Cancelled` (boolean)
- `event.Name` (string)
- `event.Value` (string)
- `event.EnumType` (string)
- `event.Time` (number)
- `event.Id` (number?)
- `event.Amount` (number?)
- `event.Health` (number?)
- `event.OldHealth` (number?)
- `event.Slot` (number?)
- `event.From` (number?)
- `event.ContainerId` (number?)
- `event.Type` (Enum.Events or string)
- `event.Data` (any)
- `event.Entity` (Entity?)
- `event.Block` (Block?)
- `event.Against` (Block?)
- `event.Position` (Vector3?)
- `event.Velocity` (Vector3?)
- `event.Item` (Item?)
- `event.Target` (Entity, Block or nil)
- `event.Inventory` (table?)
- `event.Message` (string?)
- `event.Sender` (string?)
- `event.Hand` (string?)
- `event.Face` (string?)
- `event.Action` (string?)
- `event.Screen` (string?)
- `event.Title` (string?)
- `event.Button` (string or number)
- `event.On` (boolean?)
- `event.All` (boolean?)
- `event.ByServer` (boolean?)
- `event:Cancel()`: event:Cancel() / event:UnCancel() / event:IsCancelled(): the same as the EventService functions.
- `event:UnCancel()`: Undo a cancellation. A delayed call may replay an action while its stored data is available.
- `event:IsCancelled()`: Read the cancellation state for this dispatch.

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
- `face.Y` (number)
- `face.Z` (number)
- `face.ScreenX` (number)
- `face.ScreenY` (number)
- `face.Position` (Vector3)
- `face:LookAt(speed?)`: face:LookAt(speed?): turns the camera to the face's AimPoint (speed as CameraService.LookAt).
- `face:SilentLookAt(seconds?, speed?)`: face:SilentLookAt(seconds?, speed?): the player (not the camera) turns to the AimPoint, see CameraService.SilentLookAt.

### GhostInventory

- `ghostInventory.Id` (number)
- `ghostInventory.Rows` (number)
- `ghostInventory.Slots` (table)
- `ghostInventory.SlotClicked` (Signal): event (slot, button, mode)
- `ghostInventory.PlayerSlotClicked` (Signal): event (slot, button, mode)
- `ghostInventory.Closed` (Signal)
- `ghostInventory:Close()`: Close the local menu.
- `ghostInventory:IsOpen()`: True while the local menu is on screen.

### Hitbox

- `hitbox.Size` (Vector3)
- `hitbox.Offset` (Vector3)
- `hitbox.Position` (Vector3)
- `hitbox.Visible` (boolean)
- `hitbox.IsModified` (boolean)
- `hitbox.Color` (Color3)
- `hitbox.Transparency` (number)
- `hitbox.Rotation` (number)
- `hitbox.LineWidth` (number)
- `hitbox:Reset()`: Restore the original box.
- `hitbox:ResetSize()`: Restore the original dimensions.
- `hitbox:SetSize(size)`: Set dimensions with a Vector3.
- `hitbox:Show(color?)`: Show the box locally.
- `hitbox:Hide()`: Hide the box.

### HttpRequest

- `httpRequest.Status` (string): Pending, Completed, Failed or Cancelled.
- `httpRequest:Cancel()`: Discard a pending request. True on successful cancellation.
- `httpRequest:Poll()`: Response or nil while pending.
- `httpRequest:Await()`: Yield until completion or cancellation.

### HttpResponse

- `httpResponse.Success` (boolean)
- `httpResponse.StatusCode` (number)
- `httpResponse.StatusMessage` (string)
- `httpResponse.Body` (string)
- `httpResponse.Headers` (table)
- `httpResponse.Encoding` (string?): utf-8 or base64.
- `httpResponse.ByteLength` (number): Raw response size in bytes.
- `httpResponse.Cancelled` (boolean?): True on cancellation.
- `httpResponse:ReadBytes(first?, count?)`: Binary responses only. Raw string starting at byte 1 by default, up to 65536 bytes per call.

### Inst

- `element.RememberPosition` (boolean or string): Set this on a Frame or ScrollingFrame after Position. Dragging saves its position under a per-script key. Use a string key, true for the current Name or false to disable saving.
- `element.Tooltip` (string): Plain text shown when the pointer rests on this UI element. Use an empty string to hide it.
- `element.AlwaysOnTop` (boolean)
- `element.ClearTextOnFocus` (boolean)
- `element.Image` (string)
- `element.ScaleType` (string)
- `element.ImageColor` (Color3)
- `element.ImageTransparency` (number)
- `element.MouseButton2Down` (Signal): event (x, y)
- `element.MouseButton2Up` (Signal)
- `element.CanvasHeight` (number): ScrollingFrame content height in pixels. Zero uses measured children.
- `element.TabIndex` (number): Integer Tab order, lowest first. Zero is the default. Negative values skip Tab navigation.
- `element.SelectionStart` (number): TextBox anchor. One-based Unicode code point position.
- `element.CursorPosition` (number): TextBox caret. One-based Unicode code point position. Read both ends with GetSelection().
- `element.Name` (string)
- `element.ClassName` (string): LocalGui, MinecraftGui, WorldGui, Frame, TextButton...
- `element.Parent` (Inst?): a gui, an element, game.UserInterface or nil
- `element.Size` (UDim2)
- `element.Position` (UDim2)
- `element.AnchorPoint` (Vector2)
- `element.BackgroundColor` (Color3)
- `element.BackgroundTransparency` (number): 0-1
- `element.Transparency` (number): 0-1 (same as BackgroundTransparency)
- `element.BorderSize` (number)
- `element.BorderColor` (Color3)
- `element.Visible` (boolean)
- `element.Draggable` (boolean)
- `element.Active` (boolean)
- `element.ClipsDescendants` (boolean)
- `element.ZIndex` (number)
- `element.LayoutOrder` (number)
- `element.Style` (string): "Minecraft", "Local" or "" (like the parent)
- `element.Text` (string)
- `element.TextColor` (Color3)
- `element.TextSize` (number)
- `element.TextTransparency` (number): 0-1
- `element.TextXAlignment` (Enum.TextXAlignment)
- `element.TextYAlignment` (Enum.TextYAlignment)
- `element.TextWrapped` (boolean)
- `element.PlaceholderText` (string)
- `element.AccentColor` (Color3)
- `element.AutoButtonColor` (boolean)
- `element.Value` (number or boolean): Slider number, Toggle / Checkbox boolean
- `element.Min` (number): Slider
- `element.Max` (number): Slider
- `element.Step` (number): Slider
- `element.Options` (string[]): Dropdown: list of strings
- `element.Selected` (string): Dropdown: chosen option
- `element.Item` (string): ItemIcon: item id
- `element.CanvasPosition` (number): ScrollingFrame scroll
- `element.ShowOn` (Enum.ShowOn or table): gui: Enum.ShowOn or a table of several
- `element.Enabled` (boolean): gui: boolean
- `element.DisplayOrder` (number): gui: number
- `element.Adornee` (Block, Entity or Vector3): WorldGui: entity, block, Vector3 or nil
- `element.StudsOffset` (Vector3): WorldGui: height above the target
- `element.MaxDistance` (number): WorldGui: blocks
- `element.CornerRadius` (UDim): Corner: UDim
- `element.Color` (Color3): Stroke: Color3
- `element.Thickness` (number): Stroke: number
- `element.StartColor` (Color3): Gradient: Color3
- `element.EndColor` (Color3): Gradient: Color3
- `element.StartTransparency` (number): Gradient: 0-1
- `element.EndTransparency` (number): Gradient: 0-1
- `element.Rotation` (number): Gradient: degrees
- `element.Padding` (UDim): ListLayout: UDim
- `element.FillDirection` (Enum.FillDirection): ListLayout: Enum.FillDirection
- `element.PaddingLeft` (UDim): Padding: UDim
- `element.PaddingTop` (UDim): Padding: UDim
- `element.PaddingRight` (UDim): Padding: UDim
- `element.PaddingBottom` (UDim): Padding: UDim
- `element.AbsolutePosition` (Vector2): Vector2 on screen
- `element.AbsoluteSize` (Vector2): Vector2 on screen
- `element.MouseButton1Click` (Signal): event
- `element.MouseButton2Click` (Signal): event
- `element.Activated` (Signal): event () Fires when the user activates the button.
- `element.MouseButton1Down` (Signal): event (x, y)
- `element.MouseButton1Up` (Signal): event
- `element.MouseEnter` (Signal): event
- `element.MouseLeave` (Signal): event
- `element.Focused` (Signal): event
- `element.FocusLost` (Signal): event (enterPressed)
- `element.Toggled` (Signal): event (value) Fires with the new boolean when the switch changes.
- `element.ValueChanged` (Signal): event (value)
- `element.SelectionChanged` (Signal): event (option, index)
- `element.DragEnded` (Signal): event
- `element.Changed` (Signal): event (propertyName)
- `element.Destroying` (Signal): event
- `element.Scrolled` (Signal): event (position)
- `element:Destroy()`: Destroy the instance and its descendants. Use IsDestroyed before accessing a stale reference.
- `element:GetChildren()`: List of the direct children.
- `element:GetDescendants()`: List of all children, their children and so on.
- `element:FindFirstChild(name, recursive?)`: First child with this Name, or nil. Pass true to search deeper.
- `element:FindFirstChildOfClass(cls)`: First child of this class, or nil.
- `element:WaitForChild(name, timeout?)`: Wait until a child with this Name exists and return it. Returns nil after the timeout.
- `element:ClearAllChildren()`: Destroy every child.
- `element:IsA(cls)`: IsA("Frame"), IsA("Gui") (LocalGui / MinecraftGui / WorldGui), IsA("Element") (anything drawn inside a gui), IsA("Modifier") (Corner, Stroke, Gradient, Padding), IsA("Instance") (everything).
- `element:GetProperties()`: GetProperties(): every property and its value (a copy).
- `element:GetFullName()`: Path of names from the root, separated by dots.
- `element:GetPropertyChangedSignal(prop)`: Get a Signal for one property. Read its new value from the instance in the callback.
- `element:GetVisibleRows(rowHeight, count, overscan?)`: GetVisibleRows(rowHeight, count, overscan?) returns the inclusive one-based range of fixed-height rows in a ScrollingFrame, or 1, 0 before layout or when empty. Set CanvasHeight to rowHeight * count.
- `element:IsFocused()`: IsFocused() returns true if this control has keyboard focus.
- `element:GetSelection()`: GetSelection() returns anchor, cursor and selected text. Positions start at 1 and count Unicode code points.
- `element:SelectText(anchor, cursor?)`: SelectText(anchor, cursor?) selects up to but excluding cursor. A single position collapses the selection.
- `element:CaptureFocus()`: CaptureFocus() gives an interactive control keyboard focus.
- `element:ReleaseFocus()`: ReleaseFocus() releases this control's keyboard focus.
- `element:IsDestroyed()`: True after Destroy.
- `element:Clone()`: Copy the element with its children. Set Parent to show it.
- `element:Remove()`: Alias of Destroy.

### Item

- `item.Slot` (number): 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand. Menu items use 1-based menu slots instead.
- `item.MenuId` (number or nil): ID of the menu that supplied this item, including empty slots.
- `item.PlayerSlot` (boolean or nil): true for a menu slot backed by the player inventory. Use InventoryService.GetPlayerSlot(Slot) for its player index.
- `item.Id` (string): "minecraft:diamond_sword".
- `item.Name` (string): the name shown (a custom name when it has one; HasCustomName).
- `item.Count` (number): how many in the stack; MaxStack is the most a stack holds.
- `item.Empty` (boolean): true for an empty slot.
- `item.Key` (string): the same for items with the same id and data (name, lore, enchantments); durability does not count.
- `item.Durability` (number): uses left; MaxDurability, Damage, DurabilityPercent, Unbreakable.
- `item.ToolType` (string): "pickaxe", "axe", "shovel", "hoe", "sword" or "none"; Kind is a wider kind ("bow", "food"...).
- `item.Enchantments` (table): Maps enchantment IDs to levels. Use EnchantService.GetEnchantments for a list.
- `item.Lore` (list of string): its lore lines.
- `item.Food` (table or nil): {Nutrition, Saturation, CanAlwaysEat} for food.
- `item.AttackDamage` (number): also AttackSpeed.
- `item.EquipSlot` (string): armour: "Head", "Chest", "Legs", "Feet"; ArmorValue, ArmorToughness.
- `item.IsBlock` (boolean): true for blocks you can place; BlockId is the block.
- `item.Effects` (list): potions and tipped arrows: {Id, Level, Duration}.
- `item.Contents` (list): shulker boxes and bundles: the stacks inside.
- `item.Cooldown` (number): 0-1, the item cooldown (ender pearls, shields...).
- `item.Components` (table): every data component as text; CustomData is the custom_data tag.
- `item.MaxStack` (number)
- `item.MaxDurability` (number)
- `item.Damage` (number)
- `item.DurabilityPercent` (number)
- `item.AttackSpeed` (number)
- `item.RepairCost` (number)
- `item.ArmorValue` (number)
- `item.ArmorToughness` (number)
- `item.UseTicks` (number)
- `item.ChargeTicks` (number)
- `item.HasCustomName` (boolean)
- `item.Unbreakable` (boolean)
- `item.Glint` (boolean)
- `item.Enchantable` (boolean)
- `item.Stackable` (boolean)
- `item.Charged` (boolean)
- `item.Kind` (string)
- `item.BlockId` (string)
- `item.ToolTier` (string)
- `item.Rarity` (string)
- `item.CustomData` (string?)
- `item:IsDamageable()`: Durability: item.Durability (uses left), item.MaxDurability, item.Damage and item.DurabilityPercent are fields. item:GetDurability() -> left, max, percent (nil for items that do not wear out or are unbreakable). item:IsDamageable(), item:IsLowDurability(percent?) (default 10 %).
- `item:GetDurability()`: Uses left, the maximum and percent left. Nil for items that do not wear out.
- `item:IsLowDurability(percent?)`: True at or under this percent of durability (10 by default).
- `item:Drop(all?)`: Drop(all?) throws one item or the whole stack from its slot. Returns whether the click was sent.
- `item:Equip(hotbar)`: Put the item in your hand.
- `item:MoveTo(slot, count)`: Move the item to another slot.
- `item:CountAll()`: How many of this item you carry in total.
- `item:IsArmor()`: True for armor.
- `item:IsFood()`: True for food.
- `item:IsTool()`: True for tools.
- `item:IsWeapon()`: True for weapons.
- `item:Select()`: puts it in your hand (hotbar slot, or swaps it into the hotbar). Returns true when it is held.
- `item:Interact()`: selects it and uses it (right click).
- `item:Hit()`: selects it and attacks with it (left click).
- `item:InteractStart()`: selects it and starts holding use (bow, food, shield).
- `item:InteractStop()`: lets go of use.
- `item:Refresh()`: the item in its slot now.

### JavaObject

- `object:Call(name, ...)`: Java proxy returned by ModService.
- `object:Get(field)`: Java proxy returned by ModService.
- `object:Set(field, value)`: Java proxy returned by ModService.
- `object:GetClassName()`: Java proxy returned by ModService.
- `object:ToString()`: Java proxy returned by ModService.
- `object:IsClass()`: Java proxy returned by ModService.
- `object:GetMembers()`: Java proxy returned by ModService.
- `object:ToTable()`: Java proxy returned by ModService.
- `object:Release()`: Java proxy returned by ModService.

### LocalEffect

- `localEffect.Handle` (number): this sound or particle's ID. Stays available after Remove for OnEnded comparisons.
- `localEffect:Remove()`: Remove() stops this local sound or particle. Returns false if it has already ended or been removed.

### LocalPlayer

- `player.Name` (string)
- `player.Gamemode` (string)
- `player.Position` (Vector3)
- `player.Velocity` (Vector3)
- `player.Id` (number)
- `player.Health` (number)
- `player.MaxHealth` (number)
- `player.Food` (number)
- `player.Hunger` (number)
- `player.Saturation` (number)
- `player.Level` (number)
- `player.Armor` (number)
- `player.Yaw` (number)
- `player.Pitch` (number)
- `player.SelectedSlot` (number)
- `player.OnGround` (boolean)
- `player.Flying` (boolean)
- `player.Sprinting` (boolean)
- `player.Sneaking` (boolean)

### Model

- `model.Name` (string): the name of the loaded model.
- `model.VertexCount` (number): number of vertices in the mesh.
- `model.TriangleCount` (number): number of triangles in the mesh.
- `model.Size` (Vector3): width, height and depth before scaling or rotation.
- `model.BoundsMin` (Vector3): minimum coordinates of the loaded triangles in model space.
- `model.BoundsMax` (Vector3): maximum coordinates of the loaded triangles in model space.
- `model:AttachTo(entity, part, opts?)`: AttachTo(entity, part, opts?) returns a local Attachment. Use Services.Players.LocalPlayer or another entity and Enum.BodyPart.Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back. Options are Offset (Vector3 in blocks), Rotation (Vector3 in degrees), Scale (0.000001 to 1024), Color (Color3), Transparency (0-1) and HideInFirstPerson (default true). FitEquipment adds room for worn gear. HideWhenSleeping hides the model during sleep. Both default to false. The living target must support render layers. The attachment follows its UUID across respawns and portals. Positive Y is up, positive Z is forward. Each Offset component must be between -1024 and 1024 blocks.
- `model:GetAnimationProgress()`: GetAnimationProgress() returns Name, Time and Duration in seconds, Progress (0 to 1), Loop, Speed, Playing and Finished. Returns nil in the rest pose, including after StopAnimation().
- `model:GetAnimationEndedSignal()`: GetAnimationEndedSignal() returns a Signal that fires with the clip name on natural completion. Connect before PlayAnimation. Pausing and stopping do not fire it. Loops only end for zero-duration clips. Wait returns no values on stop, death or world change. Unload disconnects the signal.
- `model:GetAnimations()`: GetAnimations() returns a list of {Name, Duration} clips in seconds, empty for a static model.
- `model:PlayAnimation(name, loop?, speed?)`: PlayAnimation(name, loop?, speed?) restarts a GLB clip on every attachment of this model. Returns nothing. Loop defaults to true. Speed defaults to 1, with 0 for pause and 16 for the maximum speed.
- `model:SetAnimationSpeed(speed)`: SetAnimationSpeed(speed) changes playback without restarting the current clip. Use 0 to pause or 1 to resume. Accepts 0 to 16. Returns nothing.
- `model:StopAnimation()`: StopAnimation() restores the rest pose on every attachment of this model. Returns nothing.
- `model:Unload()`: Detach all instances and release the model. Safe to repeat.

### Packet

- `packet.Id` (number)
- `packet.Class` (string)
- `packet.Name` (string)
- `packet.Direction` (string): Incoming or Outgoing.
- `packet.Fields` (table)
- `packet:Get(field)`: Read one field of the packet by name.
- `packet:Set(field, value)`: Change one field before the packet goes on.
- `packet:Cancel()`: packet:Cancel(): the packet is dropped (not sent / not handled by the game). A held packet is thrown away.
- `packet:IsCancelled()`: True when a hook stopped this packet.
- `packet:ToString()`: The packet as readable text with all its fields.
- `packet:Hold()`: packet:Hold(): stop the packet and keep it until packet:Send(). Call it inside the hook. Put packets in a table to send them together later. Clear, a disconnect or changing servers forgets them unsent.
- `packet:Send()`: packet:Send(): let a held packet go now, with changes made by Set before Hold. Works once. Returns false if it is already gone.
- `packet:Delay(seconds)`: packet:Delay(seconds): stop the packet and send it by itself after this time. Call it inside the hook.

### PacketHook

- `hook.Id` (number)
- `hook.Count` (number)
- `hook.Cancelled` (number)
- `hook.Direction` (string)
- `hook.Filter` (string)
- `hook.Enabled` (boolean)
- `hook:Unhook()`: Remove the hook. Clear does this for you.
- `hook:SetEnabled(on)`: Pause the hook with false, resume it with true.

### PacketInfo

- `info.Name` (string)
- `info.Direction` (string): in or out.
- `info.Blocked` (boolean)
- `info.Modified` (boolean)
- `info.Id` (number?): Available during capture. Check IsKept before use.

### PacketRecord

- `packet.Id` (number)
- `packet.Time` (number)
- `packet.Direction` (string): Incoming or Outgoing.
- `packet.Name` (string)
- `packet.Class` (string)
- `packet.Blocked` (boolean)
- `packet.Modified` (boolean)

### RaycastResult

- `hit.Position` (Vector3)
- `hit.Distance` (number)
- `hit.Face` (string?)
- `hit.Entity` (Entity?)
- `hit.Block` (Block?)
- `hit.Hit` (Block or Entity)

### Rule

- `rule.Id` (number)
- `rule.Source` (string)
- `rule:Remove()`: rule:Remove(): the item looks normal again.
- `rule:Destroy()`: Alias of Remove.

### SavedScreen

- `savedScreen.Id` (number)
- `savedScreen.ContainerId` (number)
- `savedScreen.Title` (string)
- `savedScreen:Restore()`: saved:Restore(): show the window again without asking the server. Returns false after changing worlds or dying. The server does not reopen it. If the server closed the container meanwhile, clicks in it do nothing there.
- `savedScreen:Discard()`: saved:Discard(): forget the window. One script can keep 16.

### Signal

- `Signal.new(onFirstConnect?)`: Create a local signal. The optional initializer runs on the first connection.
- `signal:Connect(fn)`: Register fn and return a Connection. Call Connection:Disconnect to release it.
- `signal:Once(fn)`: Disconnect immediately before the first callback. Returns a Connection.
- `signal:Wait(timeout?)`: Yield until the next event and return its arguments. Timeout is in seconds.
- `signal:Fire(...)`: Notify all current connections with the supplied arguments.
- `signal:DisconnectAll()`: Remove all listeners from this signal. The signal can be used again.
- `signal:HasConnections()`: True while at least one callback is connected.

### Tween

- `tween.Completed` (Signal): event (state)
- `tween:Play()`: Start the transition.
- `tween:Cancel()`: Stop the transition where it is.
- `tween:Pause()`: Alias of Cancel.

### UDim

- `uDim.Scale` (number)
- `uDim.Offset` (number)
- `UDim.new(scale, offset)`: One size: a part of the parent (0 to 1) plus pixels.

### UDim2

- `uDim2.X` (UDim)
- `uDim2.Y` (UDim)
- `uDim2.Width` (UDim)
- `uDim2.Height` (UDim)
- `UDim2.new(xs, xo, ys, yo)`: Width and height, each a part of the parent (0 to 1) plus pixels.
- `UDim2.fromOffset(x, y)`: Size or position in pixels.
- `UDim2.fromScale(x, y)`: Size or position as parts of the parent, 0 to 1.
- `uDim2:Lerp(o, t)`: A value between this one and another. 0 is this one, 1 the other.

### Vector2

- `vector.X` (number)
- `vector.Y` (number)
- `vector.Magnitude` (number)
- `Vector2.new(x, y)`: Build a 2D vector from X and Y.
- `vector:Lerp(o, t)`: A point between this one and another. 0 is this one, 1 the other.

### Vector3

- `vector.X` (number)
- `vector.Y` (number)
- `vector.Z` (number)
- `vector.Magnitude` (number)
- `vector.Unit` (Vector3)
- `Vector3.new(x, y, z)`: Build a 3D vector from X, Y and Z coordinates.
- `vector:Dot(o)`: Dot product with another vector.
- `vector:Cross(o)`: Cross product with another vector.
- `vector:Lerp(o, t)`: A point between this one and another. 0 is this one, 1 the other.
- `vector:DistanceTo(o)`: Measure straight-line distance to another Vector3.
- `vector:Floor()`: The same vector with whole numbers, rounded down.

### math

- `math.clamp(x, lo, hi)`: math.clamp(x, min, max), math.round(x) (halves away from zero), math.sign(x) (-1, 0 or 1), math.lerp(a, b, t).
- `math.round(x)`: Round to the nearest whole number.
- `math.sign(x)`: -1, 0 or 1 for a negative number, zero or a positive number.
- `math.lerp(a, b, t)`: A number between a and b. 0 gives a, 1 gives b.

### string

- `string.split(s, sep?, maxsplit?)`: string.split(s, sep?, maxsplit?) returns parts between literal separators (default ","). "a,,b" gives {"a", "", "b"}. A nonnegative maxsplit leaves the remaining text in the last part.
- `string.trim(s)`: Remove spaces at both ends.
- `string.startswith(s, prefix)`: True when the text begins with this.
- `string.endswith(s, suffix)`: True when the text ends with this.
- `string.contains(s, text)`: string.contains(s, text): plain find, no patterns.
- `string.removeformat(s)`: Remove Minecraft color codes.
- `string.getnumber(s, index?)`: First number in the text, or nil. Pass index for a later one.
- `string.getnumbers(s)`: string.getnumbers(s): every number in the text, in order.
- `string.removetextnbt(s)`: Alias of removeformat.

### table

- `table.find(t, value, init?)`: table.find(t, value, init?): index of value in the list part, or nil.
- `table.clear(t)`: table.clear(t): removes every key.
- `table.clone(t)`: table.clone(t): a shallow copy (same metatable).
- `table.deepclone(t)`: table.deepclone(t): a copy with nested tables copied too.
- `table.create(n, value?)`: table.create(n, value?): a list of n copies of value.
- `table.pack(...)`: table.pack(...) stores the exact argument count in n, including trailing nils.
- `table.keys(t)`: table.keys(t), table.values(t), table.count(t) (all keys, not just the list part).
- `table.values(t)`: List of all values.
- `table.count(t)`: Number of entries, with any kind of key.
- `table.map(t, fn)`: table.map(t, fn), table.filter(t, fn): new lists; fn(value, index).
- `table.filter(t, fn)`: List of the values for which fn returns true.
- `table.reverse(t)`: table.reverse(t): a new list in reverse order.

## Enums

`Enum.Items`, `Enum.Blocks`, `Enum.Entities`, `Enum.Effects` and `Enum.Sounds` contain every registry entry of the game (`Enum.Items.Diamond_Sword`, `Enum.Blocks.Deepslate_Diamond_Ore`). Strings like `"minecraft:diamond_sword"` or `"diamond_sword"` are accepted everywhere an enum item is.

- `Enum.KeyCode`
- `Enum.Perspective`
- `Enum.BodyPart`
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

## Packet names

Every packet of Minecraft 26.3. `Enum.Packet.Attack` and `"attack"` mean the same.

- "out": accept_code_of_conduct accept_teleportation attack block_entity_tag_query bundle_item_selected change_difficulty change_game_mode chat chat_ack chat_command chat_command_signed chat_session_update chunk_batch_received client_command client_information client_tick_end command_suggestion configuration_acknowledged container_button_click container_click container_close container_slot_state_changed cookie_response custom_click_action custom_payload custom_query_answer debug_subscription_request edit_book entity_tag_query finish_configuration hello intention interact jigsaw_generate keep_alive key lock_difficulty login_acknowledged move_player_pos move_player_pos_rot move_player_rot move_player_status_only move_vehicle paddle_boat pick_item_from_block pick_item_from_entity ping_request place_recipe player_abilities player_action player_command player_input player_loaded pong punch recipe_book_change_settings recipe_book_seen_recipe rename_item resource_pack seen_advancements select_known_packs select_trade set_beacon set_carried_item set_command_block set_command_minecart set_creative_mode_slot set_game_rule set_jigsaw_block set_structure_block set_test_block sign_update spectator_action status_request teleport_to_entity test_instance_block_action use_item use_item_on
- "in": add_entity add_transient_block animate award_stats block_changed_ack block_destruction block_entity_data block_event block_update boss_event bundle bundle_delimiter change_difficulty chunk_batch_finished chunk_batch_start chunks_biomes clear_dialog clear_titles code_of_conduct command_suggestions commands container_close container_set_content container_set_data container_set_slot cookie_request cooldown custom_chat_completions custom_payload custom_query custom_report_details damage_event debug/block_value debug/chunk_value debug/entity_value debug/event debug_sample delete_chat disconnect disguised_chat entity_event entity_position_sync explode finish_configuration forget_level_chunk game_event game_rule_values game_test_highlight_pos hello hurt_animation initialize_border keep_alive level_chunk_with_light level_event level_particles light_update login login_compression login_disconnect login_finished low_disk_space_warning map_item_data merchant_offers mount_screen_open move_entity_pos move_entity_pos_rot move_entity_rot move_minecart_along_track move_vehicle open_book open_screen open_sign_editor ping place_ghost_recipe player_abilities player_chat player_combat_end player_combat_enter player_combat_kill player_info_remove player_info_update player_look_at player_position player_rotation pong_response post_effects projectile_power recipe_book_add recipe_book_remove recipe_book_settings registry_data remove_entities remove_mob_effect reset_chat reset_score resource_pack_pop resource_pack_push respawn rotate_head section_blocks_update select_advancements_tab select_known_packs server_data server_links set_action_bar_text set_border_center set_border_lerp_size set_border_size set_border_warning_delay set_border_warning_distance set_camera set_chunk_cache_center set_chunk_cache_radius set_cursor_item set_default_spawn_position set_display_objective set_entity_data set_entity_link set_entity_motion set_equipment set_experience set_health set_held_slot set_objective set_passengers set_player_inventory set_player_team set_score set_simulation_distance set_subtitle_text set_time set_title_text set_titles_animation show_dialog sound sound_entity start_configuration status_response stop_sound store_cookie swing_animation system_chat tab_list tag_query take_item_entity teleport_entity test_instance_block_status ticking_state ticking_step transfer update_advancements update_attributes update_enabled_features update_mob_effect update_recipes update_tags waypoint

