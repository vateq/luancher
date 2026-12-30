# Changes since 0.6.0

This is a guide to the changes in 0.7.0. The launcher no longer installs example scripts. Scripts already in an instance stay there. To try the Lua examples, choose a Fabric 26.3 instance and start in singleplayer.

## Updating a 0.6.0 script

These comparisons use the same scripts in two offline Lua runtimes. Results can vary with other mods or servers.

| Area | In 0.6.0 | Now | What to change |
| --- | --- | --- | --- |
| Hook edits | `p:Set(field, nil)` removed a pending edit. | Unchanged. | Keep that call to undo an edit. |
| Singleplayer waypoints | Saves shared points. | Points belong to one save and dimension. A previous name can be missing. Multiplayer is unchanged. | Review `GetLegacy()`, then `Add(p.Name, p.Position)` only for points belonging to this save. |
| Reading without a world | `pcall` could fail on GetContainer or GetBlock. | It can return `true, nil`. | Check `if ok and result then` or guard with `Services.RunService.IsInGame()`. |
| Waiting on a signal | Two rapid events could leave the last result. A zero timeout could still wait. | The first result wins. `Wait(0)` returns immediately. | Use Connect for every event. A timeout still returns zero values. |
| Subscribing during Fire | A new listener could receive the event already in progress. | It starts on the next Fire. | Connect before firing. |
| Return counts | Wait, Delay, pcall and xpcall could drop trailing nil values. | They keep them. | Count with `select("#", ...)`. |
| Module aliases | `require("counter")` and `require("counter.lua")` could load twice. | Both share state. | Create separate state explicitly if needed. |
| string.split | The third argument could be ignored. | It limits splits. Splitting `"a/b/c"` at `"/"` with 1 leaves `"b/c"` intact. | Omit the limit to get all parts. |
| Duplicate stacks | FindItem could pick the first matching stack. | Passing the stack from slot 2 keeps slot 2 in the tested case. | Pass the stack to target that slot, an item ID to search by type. |
| Shield | UseItem could choose the main hand for an offhand shield. | It uses the offhand shield. | Remove any workaround that swaps hands first. |
| Day boundary | At 12520, `game.World.IsDay` could disagree with WorldService. | Both reported true. | Use the service directly. Remove a separate boundary correction. |
| Destroyed UI | A destroyed control could retain Parent. | Parent becomes nil. | Save a needed parent reference before Destroy. |
| HTTP booleans | A false Body could disappear and a false JSON response could become text. | Both preserve false. | Test for nil explicitly. |
| PostAsync | Sending could insert Content-Type into your headers table. | The supplied type is still sent. Your table stays unchanged. | Pass the type on every call. |
| JSON numbers | Some fractions lost precision. | Encoded digits can differ. | Compare decoded numbers with a suitable tolerance. |
| Key bindings | A script with only an active binding could report idle. | The binding keeps the run active. | Unbind when finished or use Clear. |

### After updating the installed libraries

| Library call | In 0.6.0 | Now | What to change |
| --- | --- | --- | --- |
| Timers.Repeat | A count of zero could run once. | Zero runs. | Use 1 for one call. |
| Profiler.Wrap | Trailing nil results could disappear. | The result count is preserved. | Forward all results. |
| Build.Run | An occupied position could count as placed. | A different block counts as skipped. | Check Skipped before reporting success. |
| Keys.Toggle | Active could disagree with the toggle. | Active tracks the new state. | Read Active after toggling. |
| Inv.SortContainer | A virtual window could receive sort clicks. | Virtual windows are skipped. Chests still work. | Open the actual container first. |
| Run.Stop | Stopping during a wait could leave Heartbeat connected. | The listener disconnects. | Start a new run to resume. |
| Macro.Record | Time outside the world could count. | Only in-world ticks count. | Use a separate clock for time spent in menus. |

## Starting or moving an instance

- Import a supported Modrinth `.mrpack` as a new instance. Browse Modrinth and check installed Fabric mods for available updates. Review dependencies before updating.
- Close the game and use **Settings → Instance backup → Export folder** to keep a copy of saves, mods, scripts, settings and other game data. Restore a completed export into a separate instance. Review imported mods and `autorun` scripts before first launch.
- Check **Console** for recent crash reports. Use the instance folders to find screenshots, worlds and logs. A failed launch offers a retry for the affected instance.

## Learning and fixing scripts

- **Docs** now includes a guided course, editable recipes, a searchable reference and **What can go wrong?**. Paste an error with the file and line number. Try a change in the example editor and check the returned output. Favorites, recent pages and Back help you revisit a topic.
- Use the [standalone handbook](LUANCHER-FULL.md) when you need the API, field types, enum names, examples and common errors in one file.
- **Lua AI** uses a free provider by default and needs no API key. Check **Settings → Lua AI** before sending a request. The provider receives the handbook and conversation. Turn off console sharing there if the log contains private data.
- In the game editor use Ctrl+F to search, Ctrl+H to replace all literal matches, Ctrl+G to jump to a line and F8 to visit the current error. Shift+F5 profiles a run. F7 sends its timing summary to F9. The launcher also has script version history, breakpoints and a profile view.

## Making a menu or wearing a model

- Put a GLB or OBJ in `scripts/workspace`. Keep any referenced MTL and PNG files with it. Use the relative path, then try [wearing a hat](guide.md#local-3d-models). Models can follow body parts, play GLB clips, allow room for equipment and hide during sleep. Other players do not see these local attachments.
- Build a menu with the **panels** library or display a graph with **charts**. Add hover text, set Tab order, save a draggable frame's position and select a range of text in a TextBox. See the [rename panel](guide.md#make-a-keyboard-friendly-rename-panel).
- Follow an entity with a local sound, react when playback ends and set colors or block data for local particles.

## Reading the world and acting on it

- Inspect loaded entities, equipment, maps, advancements, stations and recipe displays without requesting every result at once. Follow the returned offset until nil, including after an empty page.
- Use a fresh snapshot to change a Crafter slot, select a bundle item, set a recipe filter or pick a targeted block or entity in Creative. If the menu or world changes, [read the new context](guide.md#act-on-a-fresh-snapshot) before trying again.
- Explore the command tree locally. A request for suggestions can share its input with the server. Watch signed chat deletions and changes to recipe displays or advancement progress.
- Singleplayer waypoints are now separated by save and dimension. [Review legacy points](guide.md#keep-waypoints-per-save) before copying them into a particular world.

## Packets, files and HTTP

- Use the global `hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)` to cancel an attack before it goes out. Test in a private world.
- HTTP requests support cancellation and binary responses. Cancellation cannot reverse a request a remote service has already accepted. Cookie headers are rejected.
- File operations check workspace paths and file size limits. Use relative paths inside `scripts/workspace`. Keep credentials out of shared files.

**Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers.** Use singleplayer or obtain permission. Clear restores reversible game changes. Sent packets, files and messages can outlive a run.

## Working in VS Code

Use the Luancher palette commands to open a lesson or recipe, choose an instance, open a script in the launcher or start the selected game. Completion understands returned records, callback arguments and option keys. Hover a function for the signature, description and example. Conditional breakpoints support simple tests such as `count >= 5`.

Existing scripts still use Execute and Clear. The `scripts/autorun` folder runs once at game startup. The separate VS Code run-on-save setting remains off by default.
