# Luancher Lua for VS Code

Write Luancher Lua scripts in VS Code and run them in Minecraft.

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
