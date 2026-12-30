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
