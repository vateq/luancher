"""Lessons shared by the handbook, Docs and VS Code. Each exercise changes one fragment."""


def lessons(examples):
    result = []

    def step(title, text, key, expected, task, original, answer, code=None):
        code = examples[key] if code is None else code
        if original == answer or code.count(original) != 1:
            raise ValueError(f'Exercise in {title} must have one unambiguous edit')
        result.append(dict(title=title, key=key, text=text, result=expected, example=code,
                           task=task, original=original, answer=answer))

    step('What is a script?',
         'A script is a list of instructions. Lua reads them from top to bottom. In Docs, choose Execute. Each print shows the text between quotes. Press F9 in the game to read it. Use Clear before the next example.',
         'hello', 'You see Hello! then Ready. After your edit the second line says Hello, Alex! Keep both quotes around the greeting.',
         'Greet Alex on the second line.', 'print("Ready")', 'print("Hello, Alex!")',
         'print("Hello!")\nprint("Ready")')

    step('Give a value a name',
         'Here local gives a number a name. The = sign saves the number on the right under the name on the left. Line two adds 3 to score.',
         'score', 'You see Score 5. After your edit, expect Score 10. Quotes around score turn it into text.',
         'Start at 2 and finish at 10.', 'score = score + 3', 'score = score + 8',
         'local score = 2\nscore = score + 3\nprint("Score", score)')

    step('Make a choice',
         'Here if asks whether path equals "" (empty text). If yes, Lua runs the line after then. If no, it runs the line after else. end finishes the choice.',
         'choice', 'You see Choose a file. After your edit you see hat.glb. Use == to compare, = to save.',
         'Set path to "hat.glb".', 'local path = ""', 'local path = "hat.glb"',
         'local path = ""\nif path == "" then\n  print("Choose a file")\nelse\n  print(path)\nend')

    step('Reuse an instruction',
         'A function is a set of instructions you can reuse. Here greet takes a name. The last line runs it. Two dots join the words.',
         'function', 'You see Hello Alex, then Hello Sam on the next run. One dot cannot join text.',
         'Greet Sam on the last line.', 'greet("Alex")', 'greet("Sam")',
         'local function greet(name)\n  print("Hello " .. name)\nend\ngreet("Alex")')

    step('Read your position',
         'Services groups the tools Luancher makes available. Dots choose a service and a function. Empty parentheses call that function with no arguments. Its result is a snapshot, a value measured now. Outside a world it is nil, meaning no value. An if skips its first branch for nil or false.',
         'PlayerService.GetPosition', 'The three coordinates locate you in blocks. Y measures height. Execute again after moving to read a fresh position.',
         'Show only your height.', 'print(pos)', 'print(pos.Y)')

    step('Measure a distance',
         'Vector3.new makes a point from three numbers. Subtract two points to get a displacement. X, Y and Z are coordinates in blocks. Reading .Magnitude gives the length. A colon calls a method on a value, such as a:DistanceTo(b).',
         'Vector3.new', 'Both distance calculations give 5. The difference is 3 blocks along X and 4 along Y.',
         'Keep the first point and make the distance exactly 3.', 'Vector3.new(4, 6, 3)', 'Vector3.new(4, 2, 3)')

    step('Inspect the ground',
         'GetBlockPosition gives whole coordinates. A block is a snapshot with fields such as Name. Subtract one from Y to inspect the space under your feet. A line starting with -- is a comment. The and operator skips the lookup if p is missing. The word not reverses a test. Here return exits the script early.',
         'PlayerService.GetBlockPosition', 'Stand on a full stone block. You should see your coordinates and the block name. The format method puts integers into %d and text into %s.',
         'Inspect the space at your feet instead.', 'p.Y - 1', 'p.Y')

    step('Listen for an event',
         'A callback is a function you give to another function to run later. An event announces something that happened. Connect registers a listener. The unnamed function receives hp and event as arguments. FireEvent sends data to it. The listener is disconnected afterwards so another run will not print twice.',
         'EventService.FireEvent', 'You see low health and 4. This custom event leaves your actual health unchanged.',
         'Send 7 as the health value.', 'CreateEvent("LowHealth", 4)', 'CreateEvent("LowHealth", 7)')

    step('Stop a packet',
         'A packet is a message between the game and server. hookfunction calls your function before a matching packet goes on. Enum.Packet.Attack is the message sent when you hit something. packet:Cancel() stops it. Without it the packet goes on as usual. The hook works for ten seconds here, then Unhook removes it.',
         'Packet:Cancel', 'Hit a mob in singleplayer. It takes no damage for ten seconds.',
         'Send each hit half a second later instead.', 'packet:Cancel()', 'packet:Delay(0.5)')

    step('Build a button',
         'The local name create is a shortcut for the function that builds screen elements. A screen element belongs to its parent. LocalGui is the invisible root. Pass it as the second argument to put a TextButton inside it. UDim2.fromOffset takes horizontal and vertical pixels, measured right and down. Unlock frees your cursor. Activated calls your function on each click. It remembers count between clicks.',
         'Inst.Activated', 'The cursor is free. Click twice to see Count: 2. Clear removes the button and ends the run.',
         'Count in steps of five.', 'count = count + 1', 'count = count + 5')

    step('Make a settings window',
         'A Frame groups controls. Here a TextLabel displays one coordinate measured when you run the script. Its Visible field decides whether it appears. Its children use positions relative to its top left. A Toggle is an on/off switch. LoadConfig reads a settings table or uses your default on the first run. Toggled supplies the new boolean, true for on and false for off. SaveConfig writes the table to scripts/workspace/docs-window.json.',
         'settings-window', 'Flip the switch to hide or show your starting height. Clear, then execute again. The saved value survives because Clear removes the window but keeps files.',
         'Show your starting X coordinate instead of your height.', 'pos.Y', 'pos.X',
         'local create = Services.InstanceService.Create\nlocal files = Services.FileService\n'
         'local config = files.LoadConfig("docs-window", {show = true})\n'
         'local gui = create("LocalGui")\nlocal window = create("Frame", gui)\n'
         'window.Size = UDim2.fromOffset(210, 76)\nwindow.Position = UDim2.fromOffset(20, 20)\n'
         'local toggle = create("Toggle", window)\ntoggle.Size = UDim2.fromOffset(180, 24)\n'
         'toggle.Position = UDim2.fromOffset(12, 12)\ntoggle.Text = "Show coordinate"\ntoggle.Value = config.show == true\n'
         'local label = create("TextLabel", window)\nlabel.Size = toggle.Size\nlabel.Position = UDim2.fromOffset(12, 40)\n'
         'local pos = Services.PlayerService.GetBlockPosition()\nif pos then label.Text = "Start " .. pos.Y end\n'
         'label.Visible = toggle.Value\ntoggle.Toggled:Connect(function(on)\n  label.Visible = on\n'
         '  config.show = on\n  files.SaveConfig("docs-window", config)\n'
         '  print("Saved setting", on)\nend)\nServices.CursorService.Unlock()')

    step('Read a file name',
         'A TextBox stores what you type in its Text field. Read that field inside the callback to get the latest value. The variable create is a short name for the service function.',
         'textbox', 'Edit the file name and click Check path. The message shows the new text. This step does not read the file yet.',
         'Start with the path models/cap.obj.', 'path.Text = "hat.glb"', 'path.Text = "models/cap.obj"',
         'local create = Services.InstanceService.Create\nlocal gui = create("LocalGui")\n'
         'local path = create("TextBox", gui)\npath.Size = UDim2.fromOffset(180, 22)\n'
         'path.Position = UDim2.fromOffset(16, 16)\npath.Text = "hat.glb"\n'
         'local button = create("TextButton", gui)\nbutton.Size = path.Size\n'
         'button.Position = UDim2.fromOffset(16, 42)\nbutton.Text = "Check path"\n'
         'button.Activated:Connect(function() print("File", path.Text) end)\nServices.CursorService.Unlock()')

    step('Load a model safely',
         'Put hat.glb in scripts/workspace, or use the path of your own model from that folder. pcall runs a function and catches errors. Assign both returned values to names separated by a comma. The first is true on success. The second is the model or an error message. warn displays a warning. A triangle is one face of the mesh.',
         'load', 'A valid file prints a name and a triangle count. A missing file shows a warning. Unload releases the loaded model.',
         'For a valid file print its vertex count instead.', 'model.TriangleCount', 'model.VertexCount',
         'local path = "hat.glb"\nlocal ok, model = pcall(Services.ModelService.Load, path)\n'
         'if not ok then warn(tostring(model)) return end\nprint(model.Name, model.TriangleCount)\nmodel:Unload()')

    step('Fit a model on your head',
         'Reuse the path from the previous step. An attachment links a loaded model to a body part. LocalPlayer means you. Enum.BodyPart.Head selects the head from a fixed list. Offset moves the attachment in blocks. A higher Y raises it. Scale changes its size. The number 0.5 means half size.',
         'head-fit', 'Use third person. The hat follows your head for six seconds. Remove detaches it. Unload frees its data. If a helmet overlaps the hat, try adding 1/16 to the height.',
         'Lift the hat by one more model pixel.', '0.25', '0.25 + 1/16',
         'if not Services.PlayerService.InGame() then print("Join a world first") return end\n'
         'local ok, model = pcall(Services.ModelService.Load, "hat.glb")\n'
         'if not ok then warn(tostring(model)) return end\n'
         'local hat = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {\n'
         '  Offset = Vector3.new(0, 0.25, 0), Scale = 0.5\n})\n'
         'print("Wearing", model.Name)\nwait(6)\nhat:Remove()\nmodel:Unload()')

    step('Wear a local model',
         'Combine the text box, button and file loader. Paste your relative path in the box. AttachTo puts the model on the local player. The options table sets its position, rotation and size. The variable worn remembers the attachment. Setting it to nil forgets it. Color3.new uses red, green and blue values from 0 to 1. Zero Transparency is solid. Set updates only the options supplied.',
         'ModelService.Load', 'Click Wear on head and switch to third person. Only you see the model. Remove hat detaches and unloads it. A bad path lets you correct the name and retry.',
         'Make the worn hat half the original size by changing the final Set call.', 'worn:Set({ Scale = 0.9 })', 'worn:Set({ Scale = 0.5 })')
    return result


# The same scripts appear in the searchable cookbook and the relevant API entries.
RECIPES = [
    ('Recipe.ToggleMenu', 'Menu with two toggles', 'Turn on Show options to reveal a second switch. Enable it to print your position. Clear closes the menu.'),
    ('Recipe.Settings', 'Save a setting', 'Flip the switch, Clear and execute again. The saved value survives in scripts/workspace/docs-menu.json.'),
    ('Recipe.Hud', 'Coordinate HUD', 'Walk a few blocks. One label refreshes on Heartbeat until Clear.'),
    ('InventoryService.OnSlotChanged', 'Watch a hotbar slot', 'Change the stack in player slot 1. The first snapshot is silent. The callback prints both states, including empty slots.'),
    ('Recipe.Chat', 'React to chat', 'Count incoming lines containing hello, ignoring case. Printing locally avoids sending replies back into chat.'),
    ('Global.hookfunction', 'Cancel an attack', 'Try a normal hit in a private world. You can still see the local swing. Clear restores normal attacks.'),
    ('Packet:Hold', 'Delay a swing with Send and Cancel buttons', 'Swing at empty air. Choose Send or Cancel. Use Clear to remove the buttons and discard a pending punch.'),
    ('PacketHook:SetEnabled', 'Toggle a hook with a key', 'In a private world, G switches attack blocking off and on. F9 shows the current state.'),
    ('Entity:Highlight', 'Highlight the target', 'Aim at a nearby entity before Execute. Its outline lasts three seconds.'),
    ('PacketService.Create', 'Build and send a packet', 'In a private world, this selects the first hotbar slot with a packet built from its fields.'),
    ('Model:PlayAnimation', 'Animate a hat', 'Replace hat.glb with the path of your model in scripts/workspace. Switch to third person. The first clip plays, pauses and resets before cleanup.'),
    ('HttpService.Request', 'Cancel a slow download', 'Start a binary GET to example.com. After two seconds cancel it if still pending. On success inspect up to 16 raw bytes.'),
    ('HttpService.RequestAsync', 'Check an HTTP response', 'This sends one GET to example.com. On success it prints up to 80 characters. Check the status on failure. Never paste secrets into a shared script.'),
]
