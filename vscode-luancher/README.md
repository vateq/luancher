# Luancher Lua for VS Code

Write Luancher scripts in VS Code and run them in Minecraft: in mLua, mPy or with blocks.

## Writing your first script

Open an mLua file. Use **F5** to Execute, **Ctrl+Enter** for a selection and **Clear** to stop the open script and restore its reversible changes. Saving runs a script only when **Luancher: Toggle run on save** is enabled (`luancher.runOnSave`, off by default). Click the Run on save indicator to turn it off. This is separate from `scripts/autorun/`, which runs scripts once at game startup.

```lua
local events = Services.EventService
events.OnDamage:Connect(function(amount, event)
  print("Lost", amount, "Remaining", event.Health)
end)
```

- In Lua, use completion inside an options table such as `hat:AttachTo(player, Enum.BodyPart.Head, {`. After inserting a key, enter its value. Hover the method to see every option.
- Read `local menu = Services.InventoryService.GetMenuState()`, check for nil, then type `menu.Carried.` to see stack fields. The smaller `OnMenuStateChanged` snapshots omit Slots.
- Complete an event to insert its callback, then hover to see the signature, example and link to the full Markdown handbook.
- Use the lightbulb to correct misspelled service names, functions and static enum members. Dynamic registries may contain modded entries. Lua syntax checks use the 5.1 parser.
- Press Ctrl+Shift+P and choose **Luancher: Open Lua lesson** or **Luancher: Open Lua recipe**. Search titles or instructions. The same examples as Docs open in an unsaved mLua tab. Each lesson includes a result, a task and its solution in comments. Opening a tab never executes the example.
- To create a named file in an instance, choose **Luancher: New script from a template**. Review paths and server rules before running.
- Try completing `page.` after `local page = Services.PacketService.GetPage()` or `job:` after `local job = Services.HttpService.Request({Url = "https://example.com/"})`.
- Try `lwebhook` for HttpService, `lcapture` for a read-only packet sample and `lhat` to attach a model from scripts/workspace.

Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain explicit permission.

## Packet hooks

Type `hookfunction` and select its completion. Choose a name after `Enum.Packet.` and type `packet:` for methods. In a private world, run this script and walk while turning. Watch F9, then Clear.

```lua
local hook = hookfunction(Enum.Packet.Move_Player_Pos, function(packet)
  print(packet.Name, packet:Get("y"))
end)
wait(5)
hook:Unhook()
```

A filter matches part of a packet ID. `Move_Player_Pos` also catches `Move_Player_Pos_Rot`. Two hooks can edit the same packet twice. For an exact match, put `if packet.Name ~= "move_player_pos" then return end` inside the callback. Keep waits outside it.

VS Code flags misspelled names, missing arguments and overlapping literal filters in the same block. It cannot predict registrations made by other scripts or computed names. For a service function such as `Services.ChatService.Send`, `hookfunction` returns the original function instead of a packet hook.

## Which game receives my code?

With automatic selection a file under an instance's `scripts` folder runs in that instance. Start it first. An unsaved lesson, recipe or file elsewhere uses the selected running game when available, otherwise the first running instance found. **F5** sends these examples directly to the game console. **Ctrl+Enter** sends a selection or the current line.

If two games share a scripts folder, use **Luancher: Choose instance**, choose **Use for Execute and Clear**, then select the game process. Choose again if that game closes.

For file diagnostics, save the script under that instance's `scripts` folder and use Execute. Open **Problems** (Ctrl+Shift+M) for errors reported by the game. On a bridge with execution status, this also shows later callback failures, the last error line when available and the error count. A callback can fail while the script keeps running. Editing or rerunning the file clears the old marker. Console snippets do not have a file execution ID.

Use **Luancher: Choose instance** to target one specific game. Setting `luancher.instanceDir` also redirects Clear and Run on save, including files from other instances. Choose **Automatic selection** in that same menu to remove the override. If an edit fails, correct the file permissions and retry before executing.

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
  launcher and in the game. Drag blocks from the categories, **Tidy up**, **Show Lua**, **Execute**, **Open as text**.
  Undo, Ctrl+S and the unsaved dot work like in a text file. Right click a Lua script, **Convert this script to blocks**.
* **Debugger**: click left of a line number for a breakpoint, press **Ctrl+F5** (or Run and Debug, "Run in
  Minecraft"). When the script stops, VS Code shows the line, the variables (locals, upvalues, globals) and the call
  stack. Variables are available for the paused frame only. Step Over and Step Into both request the next line.
  Step Out resumes execution. Stop runs Clear for the debugged script by default. Set `resetOnStop` to false
  to clear the breakpoints without clearing the game.
  To pause only when a local value matches, right-click the gutter and choose **Add Conditional Breakpoint**.
  Try `count >= 5` or `not done`. Use a single variable and a scalar literal. Calls and table lookups are unsupported.
  A rejected condition marks the set for that script unverified. Correct it before running again.
* **CodeLens** Execute / Debug / Clear above every script (`luancher.codeLens`).
* **Colour picker** on `Color3.fromRGB`, `Color3.new` and `Color3.fromHex`, with a colour square in front of each one.
* **Go to definition** on `require("name")` (opens `libraries/name.lua` or `.mlua`) and on your own functions and locals.
* **Outline** and breadcrumbs: functions, modules, services, chat commands, key binds, events and every-tick loops.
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
* The system folders `libraries` and `workspace`, and the new libraries (`hudstats`, `timers`, `waypoints`,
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
  script, the title buttons make a **new script**, run **one line of Lua**, **clear** and refresh.
* **Examples in hovers and completions**: every function of the API shows a short, runnable example.
* **API checks**: `Services.PlayerSrvice` or `Services.PlayerService.Jupm` is underlined, with suggestions
  ("did you mean PlayerService?"). Lua diagnostics also understand local aliases like `local p = Services.PacketService` and suggest `GetPackets` for `p.GetPakets()`. Turn it off with the setting `luancher.diagnostics`.
* **Snippets**: `lscript`, `lconnect`, `lcancel`, `lbind`, `lloop`, `lwindow`, `lhook`, `lhitbox`, `lcapture`, `lhat`, `lmlua`.
* The whole new API: `Services.Luancher` (MLua.Run, menu opening, console events), `GameService.Title` /
  `GameService.Window`, `TextureService`, `DiscordPresenceService`, item NBT,
  `Enum.Packet`, `Enum.InventoryClickType` and more.

## Everything else

* **Execute** and **Clear** buttons in the status bar (bottom left), next to the connection status.
* **Completions, hovers and parameter hints** for the whole Luancher API: `Services.*`, `Enum.*`, the `game` tree,
  UI objects from `Services.InstanceService.Create`, entities, blocks and items. Variables are followed:
  after `local ps = Services.PlayerService`, `ps.` completes the PlayerService; after `local b = Create("TextButton")`,
  `b.` completes UI properties and events; `for _, e in game.Entities:GetChildren()` makes `e.` an entity.
* **F5** (or Execute, or ▶ in the editor title) runs the current file in the game. A file inside an instance's
  `scripts` folder is run as that script; any other `.lua` file runs in the game's console.
* **Ctrl+Enter** runs the selected lines.
* **Luancher: Clear** stops the open script and undoes what it changed in the game. End in game stops every script.
* The **Luancher** output panel shows the game's Lua log live.
* **Luancher: Open the Luancher guide** and **Luancher: Open API reference** open the full documentation.

The game must be running from the Luancher launcher (a Minecraft 26.3 instance). The extension talks to it only on
`127.0.0.1`, with the secret token the game writes to `<instance>/luancher-bridge.json`.
