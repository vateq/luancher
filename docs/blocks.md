# Block scripts (ScratchCode)

ScratchCode lets you write Luancher scripts by snapping blocks together, like in Scratch. A block script is a normal Lua
file (`name.blocks.lua`), so it runs like every other script and you can switch it to Lua or Python at any time.

This page is a step-by-step guide. The full API reference is in [LUA-API.md](LUA-API.md), and the short overview of both
addons is in [guide.md](guide.md#4b-addons-scratchcode-blocks-and-pycode-python).

## 1. Turn it on

1. In the launcher, open your instance and go to the **Addons** tab.
2. Turn on **ScratchCode**. The setting is saved in `<instance>/config/luancher-addons.json` (`{"scratchcode": true}`).
3. You don't need to restart. The game reads the setting when it changes.

## 2. Where you can write blocks

| Where | How |
|---|---|
| Launcher, **Scripts** tab | **New block script** (the puzzle button), or open a `.blocks.lua` file |
| In game | Right Shift opens the script panel. **+ File** with a name ending in `.blocks.lua`, or click a block file in the tree |
| Any script | The **mBlock** button (top right of the editor, in the launcher and in game) translates the open Lua or Python script to blocks |

The block editor looks the same in the launcher and in game. On the left are the categories, in the middle the blocks
of the chosen category, and on the right the canvas.

## 3. Using the editor

* **Drag** a block from the middle column onto the canvas. Drop it under another block to snap it there.
* **Click a field** (a number, a text, a dropdown) to change it.
* **Right click** a block for more options: duplicate, delete, and help.
* **Del** removes the selected block, and **Ctrl+Z** undoes.
* **Scroll** to move around the canvas, and use the **−** / **+** buttons to zoom.
* **Tidy** lines up the scripts on the canvas.
* **Lua** shows the Lua code the blocks make. It is a good way to learn Lua.
* **Save** (Ctrl+S) writes the file. **▶ Run** (F5) saves and runs it.

## 4. The block categories

| Category | What is in it |
|---|---|
| **Events** | *when the script starts*, *every tick*, *every N seconds*, *when [key] is pressed / held / toggled*, *when I type the chat command /name* (with *command words*), *when a chat message arrives* (with *chat message*), *when a player joins / leaves* (with *that player*), *when I take damage / die / respawn / jump / attack* |
| **Actions** | print, show me (a chat line only you see), say in chat, wait, forever, title |
| **Player** | jump, fly / sneak / sprint / no fall damage / auto sprint / criticals on or off, walk speed, click, use the held item, attack, hold hotbar slot, run a command |
| **Camera & ESP** | look at (silently or with the camera), stop looking, highlight in a colour, remove highlights, zoom |
| **Game values** | health, hunger, armor, XP, position, *on the ground / in water / flying / can land a critical*, *key is held down*, *I hold a sword / axe / food / nothing*, the nearest player / mob / monster / animal, the entity I look at, all players, *name / health / distance / X / Y / Z of* an entity, *exists* |
| **All services** | one block for every function of every service (`Services.X.Y`), so blocks can do everything Lua can |
| **Lua code** | a line of Lua, or a Lua value, for anything without a block |
| **Logic, Loops, Math, Text, Lists, Variables, Functions** | the usual programming blocks |

## 5. Your first block script

Goal: press **R** to show the name of the nearest player.

1. From **Events**, drag *when [R] is pressed* onto the canvas.
2. From **Logic**, put an *if* inside it.
3. From **Game values**, put *the nearest player within 6 blocks* into an *exists* block, and put that into the *if*.
4. From **Actions**, put *show me* inside the *if*.
5. From **Text**, put *create text with* into *show me*. Type `Nearest player: ` in the first field. Put
   *name of (the nearest player within 6 blocks)* into the second field.
6. Click **▶ Run** and press R in game.

The **Lua** button shows what the blocks became:

```lua
Services.BindService.CreateBind({
  bind = Enum.KeyCode.R,
  bindtype = Enum.BindType.Press,
  bindstart = function()
    if (Services.Players.GetNearestPlayer(6) ~= nil) then
      Services.ChatService.Show(tostring('Nearest player: ' .. Services.Players.GetNearestPlayer(6).Name))
    end
  end,
})
```

## 6. More examples

**Auto jump while walking.** Use *every tick*, then *if* (*I am on the ground* and *key [W] is held down*), then *jump*.

**Low health warning.** Use *every 1 seconds*, then *if* (*my health* < 6), then *title* "Low health!".

**A toggle.** Make a variable `on`. In *when [G] is pressed*, *set on to* (*not on*), then *show me* (*on*). In
*every tick*, *if on*, do the action.

**A chat command.** Use *when I type the chat command /hello*, then *say in chat* (*create text with* "Hi " and
*command words* item 1).

## 7. Switching languages

The **mBlock / mLua / mPy** buttons translate the open script. This works in the launcher and in the game's script
panel.

* `aura.lua` becomes `aura.blocks.lua`, and back. In the launcher, the old file goes to the Recycle Bin and **Undo**
  brings it back. In game, the old file is kept in `scripts/.old`.
* Code that has no block stays as a grey **Lua code** block, so nothing is lost.
* If the target file already exists, the launcher asks first. In game, click the button a second time to confirm.

## 8. How the file is stored

A block script is plain Lua. The blocks are saved in a comment at the end of the file:

```lua
-- when the script starts
Services.RunService.Spawn(function()
  Services.ChatService.Show(tostring('My block script is running!'))
end)

--[==[SCRATCHCODE
{"blocks": ...}
]==]
```

Don't edit the comment by hand. If you edit the Lua part in a text editor, the blocks no longer match. Use **mLua** to
make it a normal Lua script instead.

## 9. Tips

* Put *forever* only inside *when the script starts*, or use *every N seconds* instead.
* Check *exists* before you use *the nearest player*. When nobody is near, the value is empty.
* Use **Variables** to share state between two events.
* There is no "continue" block, because Lua 5.1 has none. Use an *if* instead.
* **Reset** (the End key) stops all scripts and undoes what they changed in the game.
