# Luancher Lua for VS Code

Write Luancher scripts in VS Code and run them in Minecraft: in mLua, mPy or with blocks.

## New in 2.1

* **Connects to the launcher by itself.** While Luancher runs, the status bar shows its selected instance (a rocket,
  or a running mark while the game plays). Click it to **Play**, open the instance's scripts folder, show the open
  script in the launcher or pick another instance. Pressing **F5** while the game is closed offers **Play** right away.
  Commands: **Luancher: Play**, **Show this script in the launcher**, **Show the launcher window**. Set
  `luancher.dataDir` if your Luancher data is not in `%APPDATA%\Luancher`.
* **Suggestions everywhere, by themselves.** The list opens after `.` and `:` and when you start a name, in mLua, mPy,
  mBlock, `.lua` and the `.py` files of an instance, even when `editor.quickSuggestionsDelay` is slow
  (`luancher.autoSuggest`). New in the list: Lua and Python keywords, `string.` / `table.` / `math.` / `os.` /
  `coroutine.`, the locals, functions and parameters of the open file, `string` methods after `:`, library names in
  `require("…")` and the members of every object for a variable whose kind is not known (`for _, x in …`).
* Extensions in any case: `.mlua`, `.mLua`, `.MLUA`, `.mpy`, `.mPy`, `.mblock`, `.mBlock`, `.block`.
* Two games on one instance: the extension also finds `luancher-bridge-<pid>.json`.

## New in 2.0

* **Languages mLua, mPy and mBlock** (`.mlua`, `.mpy`, `.mblock` / `.block`), each with its own file icon. A `.lua` or
  `.py` file that uses the Luancher API (`Services.`, `Enum.`, `Color3.new`, a Luancher library) or lives in an
  instance's `scripts` folder opens as mLua / mPy by itself (setting `luancher.detectLanguage`). The language badge in
  the status bar and the editor's right click menu switch between mLua and plain Lua / Python.
* **Block editor**: `.mblock`, `.block` and `.blocks.lua` files open as blocks, the same ScratchCode blocks as in the
  launcher and in the game. Drag blocks from the categories, **Tidy up**, **Show Lua**, **Run**, **Open as text**.
  Undo, Ctrl+S and the unsaved dot work like in a text file. Right click a Lua script, **Convert this script to blocks**.
* **Debugger**: click left of a line number for a breakpoint, press **Ctrl+F5** (or Run and Debug, "Run in
  Minecraft"). When the script stops, VS Code shows the line, the variables (locals, upvalues, globals) and the call
  stack; Continue, Step Over / Into and Stop work. Stop also ends the script and undoes its changes (`resetOnStop`).
* **CodeLens** Run / Debug / Reset above every script (`luancher.codeLens`).
* **Colour picker** on `Color3.fromRGB`, `Color3.new` and `Color3.fromHex`, with a colour square in front of each one.
* **Go to definition** on `require("name")` (opens `libraries/name.lua` or `.mlua`) and on your own functions and locals.
* **Outline** and breadcrumbs: functions, modules, services, chat commands, key binds, events and every-tick loops.
* **Run on save** (`luancher.runOnSave`, or **Luancher: Toggle run on save**; the status bar shows when it is on).
* **New script from a template**: empty, every tick, toggle with a key, chat command, GUI window (with an image),
  events, session stats, macro, builder, library module, Python and block scripts. The name box warns when it is taken.
* **More snippets**: `ltick`, `lcommand`, `ltoggle`, `lwindow`, `limage`, `lnearest`, `lfind`, `lrequire`, `lmodule`,
  `ldurability`, `lnotify`, `lspawn`, and Python ones for mPy.
* MLua 1.0.9: `ImageLabel` / `ImageButton` (pictures in your GUI, also `"luancher:logo"`), durability helpers on items
  (`IsDamageable`, `GetDurability`, `IsLowDurability`, `ItemService.GetDurability`, `InventoryService.GetDamagedItems`)
  and the libraries `build`, `macro` and `stats`.

## New in 1.3

* MLua 1.0.8: `AccountService.GetInfo`, `IsMicrosoft` and `GetAccountType`, and new windows in the tools
  library (`Tools.nbt`, `Tools.entities`, `Tools.events`). Breakpoints live in the launcher's Scripts tab.
* MLua 1.0.7: much more data on entities (attributes, ping, owner of projectiles, `PredictPosition`, `IsLookingAt`),
  items (armour, potion effects, shulker contents, cooldown, `IsArmor`, `Equip`, `Drop`), blocks (biome, light,
  sign text, redstone, `GetNeighbor`) and new `InventoryService` helpers (`GetFreeSlots`, `IsFull`, `GetArmor`,
  `GetSummary`, `FindAll`).
* The new API of MLua 1.0.6: `VersionService` (the version and brand servers see: `SetVersion`, `GetVersion`,
  `SetBrand`, `GetVersionList`, `ResetVersion`, `Reset`) and `RenderService.SetThemeColor` / `GetThemeColor`.

## New in 1.2

* The new API of MLua 1.0.5: `ModService` (call the Java code of other mods), `FileService` (files and configs in
  `scripts/workspace`), `ItemService.GetItemData` / `EditItem` / `GiveItem` (item editor), `RenderService.SetLogo`.
* The system folders `autorun`, `libraries` and `workspace`, and the new libraries (`hudstats`, `timers`, `waypoints`,
  `inventory`, `quickkeys`, `speedrun`, `profiler`) in the guide.

## New in 1.1

* **Python scripts** (PyCode): `.py` files in an instance's `scripts` folder get the same completions, hovers and
  parameter hints as Lua. **F5** runs the file in game, and **Ctrl+Enter** runs the selection (translated to Lua first).
* **Translate**: right-click in the editor, or use the command palette, for **Luancher: Translate this script to
  Python** / **to Lua**. The new file (`name.py` / `name.lua`) opens beside the old one.
* The new API of MLua 1.0.4: `RenderService.GetBlocks` / `GetEntities`, `WorldService.GetExplosionDamage`,
  `PlayerService.SetSlippy` / `GetVehicle` / `SetVehicleVelocity`, `ItemService.WriteBook`, `SwarmService`, freecam options and more.

## New in 1.0

* **Luancher scripts** view in the Explorer: every script of the running instance, green while it runs. ▶ runs a
  script, the title buttons make a **new script**, run **one line of Lua**, **reset** and refresh.
* **Examples in hovers and completions**: every function of the API shows a short, runnable example.
* **API checks**: `Services.PlayerSrvice` or `Services.PlayerService.Jupm` is underlined, with suggestions
  ("did you mean PlayerService?"). Turn it off with the setting `luancher.diagnostics`.
* **Snippets**: `lscript`, `lconnect`, `lcancel`, `lbind`, `lloop`, `lwindow`, `lhook`, `lhitbox`, `lwebhook`, `lmlua`.
* The whole new API: `Services.Luancher` (MLua.Run, menu opening, console events), `GameService.Title` /
  `GameService.Window`, `TextureService`, `DiscordPresenceService`, `HttpService` POST and webhooks, item NBT,
  `Enum.Packet`, `Enum.InventoryClickType` and more.

## Everything else

* **Execute** and **Reset** buttons in the status bar (bottom left), next to the connection status.
* **Completions, hovers and parameter hints** for the whole Luancher API: `Services.*`, `Enum.*`, the `game` tree,
  UI objects from `Services.InstanceService.Create`, entities, blocks and items. Variables are followed:
  after `local ps = Services.PlayerService`, `ps.` completes the PlayerService; after `local b = Create("TextButton")`,
  `b.` completes UI properties and events; `for _, e in game.Entities:GetChildren()` makes `e.` an entity.
* **F5** (or Execute, or ▶ in the editor title) runs the current file in the game. A file inside an instance's
  `scripts` folder is run as that script; any other `.lua` file runs in the game's console.
* **Ctrl+Enter** runs the selected lines.
* **Luancher: Reset** ends all running code and undoes what it changed in the game, like End in game.
* The **Luancher** output panel shows the game's Lua log live.
* **Luancher: Open the Luancher guide** and **Luancher: Open API reference** open the full documentation.

The game must be running from the Luancher launcher (a Minecraft 26.3 instance). The extension talks to it only on
`127.0.0.1`, with the secret token the game writes to `<instance>/luancher-bridge.json`.
