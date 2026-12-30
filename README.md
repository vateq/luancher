# Luancher

Luancher is a Windows launcher for Minecraft Java Edition. An **instance** is a separate game folder with its own worlds, mods and scripts. You can play without writing code.

To try scripting, create a **Fabric 26.3** instance with Lua enabled. The mod runs Lua 5.1.5 inside the game. A short script can read your position, display a menu or react to an event. [Try the first example](#first-five-minutes) in a singleplayer world.

[Download a release](https://github.com/vateq/luancher/releases/latest) · [Changes since 0.6.0](docs/changes-next.md) · [Start scripting](docs/guide.md) · [Single-file handbook](docs/LUANCHER-FULL.md)

This guide describes the source tree. Check your release notes for the features in your download.

## Download

Get the newest build from [Releases](https://github.com/vateq/luancher/releases/latest):

| File | What it is |
|---|---|
| `Luancher-Setup-<version>.exe` | Installer (Start menu and desktop shortcuts, uninstaller) |
| `Luancher-Portable-<version>.exe` | The same launcher as one file, no install |
| `luancher-lua-<version>.vsix` | The VS Code extension |
| `luancher-lua-<version>.jar` | The Fabric 26.3 mod alone (the launcher installs it for you) |

Windows may warn that the app is from an unknown publisher, because the builds are not code-signed.

## First five minutes

1. Open the installer or portable executable. Choose an offline nickname for a local world or sign in with Microsoft for authenticated play. Server access depends on your account and the server's rules.
2. Create a **Fabric 26.3** instance and press **Play**. The first launch may need to download game files, a Java runtime and Fabric dependencies.
3. Enter a singleplayer world. In **Scripts**, create `height.mlua`. Paste the following script, save it and choose **Execute**.

```lua
local pos = Services.PlayerService.GetBlockPosition()
if not pos then print("Join a world first") return end
print("Height", pos.Y)
```

4. Read the result in **Console** or press **F9** in game. Move to a different height and execute again. **Right Shift** opens the game script panel. **Clear** stops the open script, **End** stops every script.

For more practice, open **Docs** and choose **Learn**. Each Execute starts a new run. Try the [camera example](docs/guide.md#what-happens-after-execute) to see what stays after a run, how a failed callback differs from a main script error and what **Clear** restores.

**Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers.** Test in singleplayer or obtain explicit permission. Review downloaded scripts, mods and backups before running them.

## Choose a task

| I want to… | Where to start |
|---|---|
| Learn Lua | Open **Docs → Learn**. Each step includes an example, an exercise and a solution. In **Recipes**, edit an example before executing it. |
| Fix a script | Paste the error from F9 into **Docs → What can go wrong?**. Search by API name or task in English or Polish. Follow related links and use Back to return. |
| Inspect a world | Read data with `Services.X`, calculate in Lua and use service actions for packets. Check for nil outside a world. |
| Wear a local model | Put a GLB, or an OBJ with its MTL and PNG files, in `scripts/workspace/models/`. Load it with `ModelService`, see [local 3D models](docs/guide.md#local-3d-models). The attachment is visible locally. |
| Cancel or delay packets | `hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)`. Use `packet:Delay(0.5)` to send it later. |
| Debug a slow script | Use a breakpoint in Scripts or profile the file. In the game editor use **Shift+F5** for a timed run and **F7** for its summary in F9. |
| Manage instances | Use **Import instance** for supported Modrinth `.mrpack` files. In **Mods**, browse Modrinth or check installed Fabric mods for updates. |
| Move a world | Close the game and use **Settings → Instance backup → Export folder**. Restore into a new instance. Check which scripts and mods it contains before playing. |

## Script files and libraries

| Location inside the instance | Purpose |
|---|---|
| `scripts/*.mlua` or `*.lua` | Lua files. Choose a file to Execute. |
| `scripts/autorun/` | Runs its scripts once when Minecraft starts. A world might not be open yet. Use `Services.RunService.WorldJoined:Once(fn)` when needed. |
| `scripts/libraries/` | Reusable modules. Install **panels** under **Addons → Libraries** before calling `require("panels")`. |
| `scripts/workspace/` | FileService data, settings and model assets. Use relative paths such as `models/hat.glb`. |

Use [ScratchCode](docs/blocks.md) for block scripts (`.mblock`, `.block`) or [PyCode](docs/python.md) for the supported Python subset (`.mpy`, `.py`). Both use the Lua engine. Review translated code before running it.

[Guide and examples](docs/guide.md) · [Generated API](docs/LUA-API.md) · [Combined Markdown](docs/LUANCHER-FULL.md) · [Module map](docs/METEOR-MAP.md)

## Lua AI and data sharing

Lua AI works at once with a free AI, without a key. You can choose another provider in Settings. The selected provider receives the handbook, the conversation and the full console on each request (Settings → Lua AI turns the console off). It runs code in the game only when your own message asks for it. When you name an open source mod, the launcher can fetch its public files from GitHub and pass them to the provider. Review **Open script** and **Last console error** attachments and remove secrets. Provider context limits and charges may apply. Check generated code before inserting, saving or running it.

Scripts can use `Services.HttpService` to read and send HTTP data without cookies. Java integration and other installed mods can access capabilities beyond ordinary Lua helpers. Only run code you trust.

## VS Code

Install the VSIX from the corresponding release using **Extensions → Install from VSIX**. Open an instance's scripts folder. Start with **Luancher** commands in the palette for lessons, recipes and script templates. Press **F5** to execute a file, **Ctrl+Enter** for a selection or current line, and **Ctrl+F5** to debug a saved Lua script. Run on save is optional and disabled by default.

The extension connects to local launcher and game bridges on `127.0.0.1`. Keep their token files private. See the [extension guide](vscode-luancher/README.md) for language detection, completions, diagnostics and the debugger.

## Where data lives

The default data folder is `%APPDATA%\Luancher`. Shared game assets, versions, libraries and Java live alongside `instances`. Each instance has its own saves, mods, scripts, settings and logs. Backups can contain private user files. They exclude launcher credentials, local AI chats and bridge descriptors.

## Project layout

| Folder | Contents |
|---|---|
| `launcher-app` | Electron main process, interface, libraries and documentation |
| `lua-mod` | Fabric 26.3 client mod and Lua runtime |
| `vscode-luancher` | VS Code extension |
| `docs` and `tools` | Guides, generators, offline checks and release tooling |

## Building

Requires Node.js 22+, JDK 25, Python 3 and [Gradle 9.9.0](https://gradle.org/releases/) unpacked to `tools\gradle-9.9.0`.

```powershell
Set-Location lua-mod
..\tools\gradle-9.9.0\bin\gradle build
Copy-Item build\libs\luancher-lua-0.7.0.jar ..\launcher-app\resources\mods\
Set-Location ..
python tools\gen_api.py
Set-Location launcher-app
npm install
npm start            # development mode
npm run dist         # builds dist\Luancher.exe (portable)
npm run dist:all     # portable + installer (dist\Luancher-Setup-<version>.exe)
Set-Location ..
python tools\make-vsix.py   # packs the VS Code extension into extensions\
```

## Offline development checks

Regenerate documentation with `python -B tools/gen_full.py`. This leaves the mod's completion asset alone. The regular `tools/gen_api.py` build regenerates it too.

| Command | What it checks |
|---|---|
| `python -B tools/test_gen_api.py` | Source parsing, returned tables and [diagnostic strings](tools/check_messages.py) |
| `node tools/check_examples.js` | Lua syntax, public declarations, library signatures, examples, fields and handbook size |
| `node tools/check_ai.js --self-test` | [40 offline tasks](tools/ai-eval.md) against saved examples and the rendered handbook |
| `node tools/test_docs.js` | Docs navigation, editing and mocked execution. Requires jsdom on the Node module path. |
| `node tools/test_vscode.js` | Extension commands, editor features and completion performance on a large file |
| `powershell -NoProfile -ExecutionPolicy Bypass -File tools/test_lua_docs.ps1` | Lessons, exercises and workflows from Execute through Clear in isolated Lua states. Requires JDK 25 and cached LuaJava jars. |

Some checks in `tools/tests` and `lua-mod/src/test` also run example scripts in versions that are not published here, so they fail in a fresh clone. These checks use simulated clients and local fixtures. Game rendering, input behavior and live provider responses still need separate testing.

## License

[MIT](LICENSE). Minecraft is a trademark of Mojang AB. Luancher is independent of Mojang and Microsoft.
