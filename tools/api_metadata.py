"""Public names hidden behind Lua factories, metatables and event aliases."""
import re
import string


def enum_members(source):
    members = {}
    for kind, body in re.findall(r'staticEnum\("(\w+)",\s*\{(.*?)\}\)', source, re.S):
        members[kind] = dict(re.findall(r'\{\s*"(\w+)",\s*"([^"]*)"', body))
    keys = {k: k.lower() for k in string.ascii_uppercase}
    digits = re.search(r'local digits = \{(.*?)\}', source)
    for i, name in enumerate(re.findall(r'"(\w+)"', digits[1])):
        keys[name] = str(i)
        keys['Keypad' + name] = 'keypad.' + str(i)
    keys.update({'F%d' % n: 'f%d' % n for n in range(1, 13)})
    keys.update(re.findall(r'\{\s*"(\w+)",\s*"([^"]*)"', source.split('ipairs({', 1)[1].split('}) do keys', 1)[0]))
    members['KeyCode'] = keys
    return members


# The callback's parameters, not the parameters of Connect.
CALLBACKS = {
    'Heartbeat': 'dt, tick', 'Stepped': 'dt, tick', 'RenderStepped': 'dt, tick',
    'PacketSent': 'info', 'PacketReceived': 'info', 'MessageReceived': 'text, sender, message',
    'OnItemAmountChange': 'oldCount, newCount, item', 'OnEffectAdded': 'effect', 'OnEffectRemoved': 'effect',
    'OnEffectChanged': 'effect, old', 'InputBegan': 'input', 'InputEnded': 'input',
    'PlayerAdded': 'player', 'PlayerRemoving': 'player', 'OnTitle': 'title, subtitle',
    'OnChange': 'sidebar', 'OnAdded': 'bar', 'OnRemoved': 'bar', 'OnChanged': 'bar, old',
    'OnOpened': 'dialog', 'OnMenuChange': 'id, old', 'OnConsoleLog': 'text, level, source',
    'OnResourcePackRequest': 'url, required, id', 'OnResourcePackAcceptSuccess': 'url, id',
    'ActionBarService.OnMessage': 'text', 'SwarmService.OnMessage': 'text, sender, channel',
    'EntityService.OnTarget': 'entity', 'Blocks.OnTarget': 'block',
    **dict.fromkeys('WorldJoined WorldLeft Locked OnClosed OnBite OnCatch OnGameJoin OnGameLeave OnConsoleOpen OnMenuOpen'.split(), ''),
}

# Display names for terse parameters and defaults hidden by native calls.
# Match individual source arguments, never substitute an entire signature.
ARG_LABELS = {
    'HttpService.JSONEncode': {'v': 'value'},
    'HttpService.JSONDecode': {'s': 'text'},
    'HttpService.GenerateGUID': {'braces': 'braces?'},
    'HttpService.UrlEncode': {'s': 'text'},
    'PlayerService.SetSpeed': {'mult': 'multiplier'},
    'PlayerService.SetFlySpeed': {'mult': 'multiplier'},
    'PlayerService.SetGravity': {'g?': 'gravity?'},
    'PlayerService.SetReach': {'r?': 'distance?'},
    'PlayerService.SetStepHeight': {'h?': 'height?'},
    'PlayerService.SetJumpPower': {'p?': 'power?'},
    'PlayerService.SetSafeFallDistance': {'d?': 'distance?'},
    'CameraService.SetFieldOfView': {'f': 'degrees'},
    'CameraService.SetPerspective': {'p': 'perspective'},
    'RenderService.SetPerspective': {'p': 'perspective'},
    'CameraService.SetZoom': {'z?': 'zoom?'},
    'RenderService.SetFov': {'f': 'degrees'},
    'FileService.SaveConfig': {'t': 'settings'},
    'FileService.LoadConfig': {'defaults': 'defaults?'},
    'DiscordPresenceService.SetPresence': {'o': 'options'},
    'StorageService.Get': {'default': 'default?'},
    'GhostService.SpawnBlock': {'opts?': 'optionsOrPositionOrX', 'b': 'yOrBlock?', 'c': 'z?'},
    'GhostService.SpawnItem': {'opts?': 'optionsOrSlot', 'item': 'item?'},
    'BindService.DeleteBind': {'x?': 'bindOrNameOrKey'},
    'BillboardMethods:SetTarget': {'a': 'y?', 'b': 'z?'},
    'RenderService.DrawLine': {'props': 'properties?'},
    'RenderService.DrawBox': {'props': 'properties?'},
    'CameraService.SetDistance': {'d': 'distance', 'clip': 'clip?'},
    'RenderService.SetThemeColor': {'c': 'color'},
    'EntityService.GetEntities': {'a': 'optionsOrRadius?', 'filter': 'filter?'},
    'PlayerService.SetSpeedMode': {'mode?': 'mode'},
    'PlayerService.SetFlyMode': {'mode?': 'mode'},
    'PlayerService.IsHungry': {'below': 'below?'},
    'PlayerService.Jump': {'force': 'force?'},
    'PlayerService.SetSlippy': {'f?': 'friction?'},
    'PlayerService.SetTimer': {'t?': 'multiplier?'},
    'ItemService.UseItem': {'query': 'item?', 'hand': 'hand?'},
    'ItemService.GiveItem': {'slot': 'slot?'},
    'ItemService.DropItem': {'all': 'all?'},
    'PlayerService.SetKnockback': {'h': 'horizontal?', 'v': 'vertical?'},
    'PlayerService.SetVehicleVelocity': {'pos or x': 'velocity or x'},
    'PlayerService.Walk': {'direction?': 'direction'},
    'Entity:PredictPosition': {'seconds': 'seconds?'},
    'RenderService.GetBlocks': {'block?': 'block', 'limit': 'limit?'},
    'VillagerService.GetNearest': {'radius': 'radius?', 'profession': 'profession?'},
    'CameraService.LookAt': {'speed': 'speed?'},
    'ActionService.Pathfind': {'opts?': 'options?'},
    'EventService.IsCancelled': {'ev': 'event'},
    'InstanceService.Create': {'class': 'className'},
    'TweenService.Create': {'obj?': 'object'},
    'ChatService.CreateCommand': {'name?': 'name', 'callback?': 'callback'},
    'CameraService.SetFreecam': {'on?': 'on', 'opts': 'options?'},
    'InventoryService.Close': {'options': 'options?'},
    'InventoryService.CloseInventory': {'opts': 'options?'},
    'InventoryService.Click': {'mode': 'mode?'},
    'InventoryService.SwapSlots': {'a': 'slotA', 'b': 'slotB'},
    'InventoryService.InventoryMove': {'x': 'from', 'y': 'to'},
    'WaypointService.Add': {'a?': 'positionOrX?', 'b': 'y?', 'c': 'z?'},
    'VersionService.SetVersion': {'name?': 'name', 'protocol': 'protocol?', 'pingOnly': 'pingOnly?'},
    'NotificationService.Notify': {'opts?': 'optionsOrTitle'},
    'HudService.SetText': {'color': 'color?'},
    'EnchantService.GetEnchantments': {'query': 'itemOrSlot?'},
    'EnchantService.IsEnchanted': {'query': 'itemOrSlot?'},
    'BossBarService.Create': {'o?': 'options'},
    'RunService.Wait': {'seconds': 'seconds?'},
    'FileService.ReadJSON': {'default': 'default?'},
    'Block:Break': {'timeout': 'timeout?'},
    'Inst:WaitForChild': {'timeout': 'timeout?'},
    'Inst:FindFirstChild': {'recursive': 'recursive?'},
    'Item:Drop': {'all': 'all?'},
    'Item:IsLowDurability': {'percent': 'percent?'},
    'string.getnumber': {'index': 'index?'},
}


def parameter_labels(key, params):
    labels = ARG_LABELS.get(key)
    if not labels:
        return params
    return ', '.join(labels.get(name, name) for name in params.split(', '))


DESCRIPTIONS = {
    'Block:ResetTransparency': 'Make the block look normal again after SetTransparency.',
    'Block:Delete': 'Hide the block on your screen and walk through it. The server keeps it. Undo with UnDelete.',
    'Block:UnDelete': 'Bring back a block hidden with Delete.',
    'Block:Highlight': 'Draw an outline around the block until Unhighlight. Color is optional.',
    'Block:Unhighlight': 'Remove the outline.',
    'Block:Interact': 'Right-click the block, e.g. open a chest or press a button.',
    'Block:PacketMineStop': 'Send the packet that finishes digging this block.',
    'Block:PacketMineAbort': 'Send the packet that cancels digging this block.',
    'Block:DistanceTo': 'Distance in blocks to a position, block or entity.',
    'Block:Above': 'The block above this one.',
    'Block:Below': 'The block below this one.',
    'BillboardMethods:Remove': 'Remove the billboard.',
    'Bind:SetEnabled': 'Turn the bind on or off without removing it.',
    'Color3.new': 'Color from red, green and blue, each 0 to 1.',
    'Color3.fromRGB': 'Color from red, green and blue, each 0 to 255.',
    'Color3.fromHex': 'Color from text such as "#3DDC84".',
    'Color3.fromInt': 'Color from a number such as 0x3DDC84.',
    'Color3.fromHSV': 'Color from hue, saturation and value, each 0 to 1.',
    'Color3:Lerp': 'A color between this one and another. 0 is this one, 1 the other.',
    'Color3:ToHex': 'The color as text such as "#3DDC84".',
    'Entity:Attack': 'Hit the entity with the held item.',
    'Entity:Interact': 'Right-click the entity, e.g. trade with a villager.',
    'Entity:LookAt': 'Turn your view toward the entity.',
    'Entity:Highlight': 'Draw an outline around the entity until Unhighlight. Color is optional.',
    'Entity:Unhighlight': 'Remove the outline.',
    'Entity:DistanceTo': 'Distance in blocks to a position, block or entity.',
    'GhostInventory:Close': 'Close the local menu.',
    'GhostInventory:IsOpen': 'True while the local menu is on screen.',
    'Packet:Get': 'Read one field of the packet by name.',
    'Packet:Set': 'Change one field before the packet goes on.',
    'Packet:IsCancelled': 'True when a hook stopped this packet.',
    'Packet:ToString': 'The packet as readable text with all its fields.',
    'PacketHook:Unhook': 'Remove the hook. Clear does this for you.',
    'PacketHook:SetEnabled': 'Pause the hook with false, resume it with true.',
    'Inst:GetChildren': 'List of the direct children.',
    'Inst:GetDescendants': 'List of all children, their children and so on.',
    'Inst:FindFirstChild': 'First child with this Name, or nil. Pass true to search deeper.',
    'Inst:FindFirstChildOfClass': 'First child of this class, or nil.',
    'Inst:WaitForChild': 'Wait until a child with this Name exists and return it. Returns nil after the timeout.',
    'Inst:ClearAllChildren': 'Destroy every child.',
    'Inst:GetFullName': 'Path of names from the root, separated by dots.',
    'Inst:IsDestroyed': 'True after Destroy.',
    'Inst:Clone': 'Copy the element with its children. Set Parent to show it.',
    'Item:GetDurability': 'Uses left, the maximum and percent left. Nil for items that do not wear out.',
    'Item:IsLowDurability': 'True at or under this percent of durability (10 by default).',
    'Item:Equip': 'Put the item in your hand.',
    'Item:MoveTo': 'Move the item to another slot.',
    'Item:CountAll': 'How many of this item you carry in total.',
    'Item:IsArmor': 'True for armor.',
    'Item:IsFood': 'True for food.',
    'Item:IsTool': 'True for tools.',
    'Item:IsWeapon': 'True for weapons.',
    'Tween:Play': 'Start the transition.',
    'Tween:Cancel': 'Stop the transition where it is.',
    'UDim.new': 'One size: a part of the parent (0 to 1) plus pixels.',
    'UDim2.new': 'Width and height, each a part of the parent (0 to 1) plus pixels.',
    'UDim2.fromOffset': 'Size or position in pixels.',
    'UDim2.fromScale': 'Size or position as parts of the parent, 0 to 1.',
    'UDim2:Lerp': 'A value between this one and another. 0 is this one, 1 the other.',
    'Vector2.new': 'Build a 2D vector from X and Y.',
    'Vector2:Lerp': 'A point between this one and another. 0 is this one, 1 the other.',
    'Vector3:Dot': 'Dot product with another vector.',
    'Vector3:Cross': 'Cross product with another vector.',
    'Vector3:Lerp': 'A point between this one and another. 0 is this one, 1 the other.',
    'Vector3:Floor': 'The same vector with whole numbers, rounded down.',
    'math.round': 'Round to the nearest whole number.',
    'math.sign': '-1, 0 or 1 for a negative number, zero or a positive number.',
    'math.lerp': 'A number between a and b. 0 gives a, 1 gives b.',
    'string.trim': 'Remove spaces at both ends.',
    'string.startswith': 'True when the text begins with this.',
    'string.endswith': 'True when the text ends with this.',
    'string.removeformat': 'Remove Minecraft color codes.',
    'string.getnumber': 'First number in the text, or nil. Pass index for a later one.',
    'table.values': 'List of all values.',
    'table.count': 'Number of entries, with any kind of key.',
    'table.filter': 'List of the values for which fn returns true.',
    'Luancher.MLua.Run': 'Run Lua source and return its results. Syntax and runtime errors reach the caller. Use pcall to catch them.',
    'Inst.Activated': 'event () Fires when the user activates the button.',
    'Inst.Toggled': 'event (value) Fires with the new boolean when the switch changes.',
    'ChatService.MessageReceived': 'Fires on incoming chat with text, sender and the original message.',
    'CursorService.Unlock': 'Free the mouse cursor so the user can click a menu.',
    'PlayerService.GetName': 'Read the local player name.',
    'RunService.IsInGame': 'Check whether the player is in a world before reading game state.',
    'RunService.WorldJoined': 'Fires when the local player enters a world.',
    'Vector3.new': 'Build a 3D vector from X, Y and Z coordinates.',
    'Vector3:DistanceTo': 'Measure straight-line distance to another Vector3.',
    'HttpService.HttpGet': 'Wait for a GET and return its body. Non-2xx responses raise an error.',
    'HttpService.GetAsync': 'Same as HttpGet. This waits for the response.',
    'HttpService.Get': 'Wait for a GET. Check Success before reading Body.',
    'HttpService.Post': 'Send text or a table as JSON. Check Success and StatusCode.',
    'HttpService.PostAsync': 'Wait for a POST and return the response body. Non-2xx responses raise an error.',
    'HttpService.PostJson': 'Send JSON. Decode the reply, return nil for an empty body or the raw body on decode failure. Errors on non-2xx.',
    'HttpService.HttpGetJson': 'Decode the GET response. HTTP or JSON errors raise a Lua error.',
    'HttpService.HttpGetAsync': 'Start a background GET. The callback receives (success, bodyOrError).',
    'HttpService.RequestAsync': 'Wait for a request with Url, Method, optional Headers and Body. Tables are JSON encoded.',
    'HttpService.SendWebhook': 'Send Discord text or a payload table. Check both returned values and keep the URL private.',
    'HttpService.JSONEncode': 'Encode a Lua value as JSON text.',
    'HttpService.JSONDecode': 'Parse JSON text. Invalid text can raise an error. JSON null becomes nil.',
    'HttpService.UrlEncode': 'Percent-encode a URL component such as one query value.',
    'HttpService.GenerateGUID': 'Generate a random identifier. Pass false to omit the default braces.',
    'PlayerService.GetPosition': 'Position in blocks or nil outside a world. Use GetBlockPosition for whole coordinates.',
    'PlayerService.GetBlockPosition': 'Floors each coordinate. Returns nil outside a world. Subtract 1 from Y for the block below.',
    'PlayerService.GetXP': 'Experience level and progress toward the next level, or nil outside a world.',
    'PlayerService.GetVelocity': 'Movement vector or nil outside a world. Refresh after waiting.',
    'PlayerService.GetTargetEntity': 'The entity under the crosshair, or nil if no entity is targeted.',
    'EntityService.GetNearest': 'Nearest match within 32 blocks by default. Filter by "living" (default), "players", an entity ID or Enum.Entities member.',
    'EntityService.GetEntity': 'Read a loaded entity by its numeric Id. It may have despawned.',
    'Blocks.GetBlock': 'Read a Block at a Vector3 or at three coordinates. Air is also a block.',
    'Blocks.GetTargetBlock': 'Block under the crosshair. Check for nil before reading fields.',
    'Block:Refresh': 'Read the block again at the same coordinates and return this object.',
    'Block:GetNeighbors': 'Map with keys up, down, north, south, east and west.',
    'Block:GetNeighbor': 'Adjacent block in the given direction, for example "north".',
    'Entity:Refresh': 'Refresh this entity in place. False means it could no longer be found.',
    'ItemService.GetItem': 'Read one inventory slot. Empty slots and missing worlds return nil. GetItems instead includes entries with Empty = true.',
    'ItemService.GetHeldItem': 'Read the selected hotbar slot. Check for nil when the hand is empty or outside a world.',
    'ItemService.GetSelectedSlot': 'Selected hotbar slot from 1 to 9, or nil outside a world. Raw packet fields use 0 to 8.',
    'ItemService.IsUsing': 'Returns a boolean and elapsed use ticks, or false and 0 outside a world.',
    'ItemService.SelectSlot': 'Select hotbar slot 1 to 9.',
    'UserInputService.GetMouseLocation': 'Returns a single table with X and Y in Lua UI pixels.',
    'CursorService.GetPosition': 'Returns two numbers, x and y. GetMouseLocation on UserInputService returns a table.',
    'WorldService.GetTime': 'Daytime in ticks. Sunrise is 0, noon 6000 and midnight 18000.',
    'WorldService.GetBiome': 'Biome at the given position. Omit all arguments to use your current position.',
    'WorldService.GetLight': 'Total, block and sky light, then biome. Omit all arguments for your position.',
    'WorldService.GetDimension': 'Dimension ID, for example minecraft:overworld.',
    'FileService.ReadFile': 'Read a path relative to scripts/workspace. Returns nil if missing.',
    'FileService.WriteFile': 'Replace the file contents in scripts/workspace. Clear does not undo writes.',
    'FileService.AppendFile': 'Append text as supplied, including any newline you want to add.',
    'FileService.SaveConfig': 'Write settings to name.json under scripts/workspace.',
    'RunService.Delay': 'Schedule fn with the remaining arguments after the given seconds.',
    'RunService.Spawn': 'Start fn in another Lua thread with the remaining arguments.',
    'RunService.Wait': 'Yield the current Lua thread for the requested seconds.',
    'NotificationService.Notify': 'Show a local notification. Pass a table with Title, Text, Duration (seconds, default 4) and Color or pass those arguments in order.',
    'TweenService.Create': 'Prepare a transition to a table of target properties. Supply seconds or an info table with Time. Call :Play() to begin.',
    'Inst:GetPropertyChangedSignal': 'Get a Signal for one property. Read its new value from the instance in the callback.',
    'Inst:Destroy': 'Destroy the instance and its descendants. Use IsDestroyed before accessing a stale reference.',
    'Event:UnCancel': 'Undo a cancellation. A delayed call may replay an action while its stored data is available.',
    'Event:IsCancelled': 'Read the cancellation state for this dispatch.',
    'ChatService.Send': 'Send text to chat. A leading slash executes a command. Limit messages to one per second.',
    'GameService.ResetGame': 'Restore reversible game changes. Clear also ends running code.',
    'PacketService.GetBlocks': 'Active rules across scripts with Name, Direction, Mine (boolean) and Owners (count).',
    'PacketService.SetEventFilter': 'Limit future packet signals by ID substring and direction ("in" or "out") before queuing. No arguments resets the filter. Capture and hooks are independent.',
    'PacketService.GetEventStats': 'Per script: Listening, Delivered, Queued, Pending, Dropped, QueueDropped, ScriptDropped and Busy (skipped hooks). Totals last until Clear.',
    'PacketService.IsKept': 'Whether capture, storage or a live hook still holds this ID.',
    'PacketService.GetInfo': 'Stored summary. Expired IDs raise an error.',
    'PacketService.GetPacketTypes': 'Vanilla Name, Class, Group (package) and Direction. Match an ID or class substring without capturing.',
    'PacketService.GetProtocolPackets': 'Name, Direction, Phase and numeric WireId. Phase defaults to play. Also accepts handshake, status, login and configuration.',
    'PacketService.GetFieldSchema': 'Fields keyed by name with Type, GenericType, Optional, Nullable and, where applicable, ElementType and EnumValues.',
    'PacketService.ExportFields': 'Reconstructible fields for Create, including SNBT, decimal strings for large longs and bundle children {Class, Fields}. Unsupported values raise an error.',
    'ServerService.GetConnectionInfo': 'Connected, Memory, Phase (offline without a play connection), Accepting, AverageReceived and AverageSent (smoothed packets per second).',
    'PacketService.GetFields': 'Pass true for a scalar and Vector3 preview. The full view can still truncate large lists.',
    'PacketService.Send': 'Send a named preset from InventoryPackets, MovementPackets or ActionPackets. Send, Resend and Process share 40 calls per tick.',
    'PacketService.Block': 'Drop matching packet IDs in the selected Enum.PacketDirection (outgoing by default). Pair with Unblock.',
    'PacketService.Unblock': 'Restore delivery for the same packet ID and direction used with Block.',
    'PacketService.GetPackets': 'Latest matches in oldest-first order. Filter by name, direction ("out" or "in"), since (exclusive), Until (inclusive), limit and blocked (true or false).',
    'PacketService.StartCapture': 'Start recording and return the current ID. Pass it as since to exclude earlier records.',
    'PacketService.StopCapture': 'End recording and keep captured records available for inspection.',
    'PacketService.ClearCapture': 'Discard shared packet history for all scripts. Do not reuse cleared IDs.',
    'PacketService.StopListening': 'Pause packet signals for this script until a new connection is made.',
    'PacketService.GetFieldTypes': 'Map field names to Java types. Specify "in" or "out" for shared packet IDs.',
    'PacketService.ToString': 'Return a readable description of one stored packet.',
    'PacketService.PacketSent': 'Observe outgoing traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.',
    'PacketService.PacketReceived': 'Observe incoming traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.',
    'EventService.IsCancelled': 'True if the Event is currently cancelled.',
    'RunService.Heartbeat': 'Every game tick. dt is 0.05 seconds and tick is the tick counter.',
    'RunService.RenderStepped': 'Alias of RunService.Heartbeat. Fires on ticks, independent of frame rate.',
    'RunService.Stepped': 'Alias of RunService.Heartbeat.',
    'Blocks.OnTarget': 'The block under the crosshair changed. Receives a Block or nil.',
    'InstanceService.Create': 'Create an Inst. Start with LocalGui, MinecraftGui or WorldGui, then pass the parent to create each child.',
    'Attachment:Set': 'Update Offset, Rotation, Scale, Color, Transparency or HideInFirstPerson on this attachment.',
    'Signal:Connect': 'Register fn and return a Connection. Call Connection:Disconnect to release it.',
    'Signal:Once': 'Disconnect immediately before the first callback. Returns a Connection.',
    'Signal:Wait': 'Yield until the next event and return its arguments. Timeout is in seconds.',
    'Signal:Fire': 'Notify all current connections with the supplied arguments.',
    'Signal:DisconnectAll': 'Remove all listeners from this signal. The signal can be used again.',
    'GhostService.SpawnBlock': 'Pass {position, block}, a position and block, or x, y, z, block.',
    'GhostService.SpawnItem': 'Pass {slot, item, count, name} or slot and item with optional count and name.',
    'BillboardMethods:SetTarget': 'Follow an entity or ID, block, Vector3 or x, y, z coordinates.',
    'Model:Unload': 'Detach all instances and release the model. Safe to repeat.',
    'Attachment:Remove': 'Detach this instance while keeping the model loaded. Safe to repeat.',
    'Signal:HasConnections': 'True while at least one callback is connected.',
    'Signal.new': 'Create a local signal. The optional initializer runs on the first connection.',
}

RETURNS = {
    **dict.fromkeys(('HttpService.HttpGet HttpService.GetAsync HttpService.PostAsync HttpService.JSONEncode '
                     'HttpService.UrlEncode HttpService.GenerateGUID').split(), 'string'),
    **dict.fromkeys('HttpService.Post HttpService.Get HttpService.RequestAsync'.split(), 'HttpResponse'),
    **dict.fromkeys('HttpService.HttpGetJson HttpService.PostJson HttpService.JSONDecode'.split(), 'any'),
    'HttpService.SendWebhook': 'success, errorMessage?', 'HttpService.Request': 'HttpRequest',
    'HttpRequest:Cancel': 'boolean', 'HttpRequest:Poll': 'HttpResponse?', 'HttpRequest:Await': 'HttpResponse',
    'HttpResponse:ReadBytes': 'string',
    'CursorService.GetPosition': 'x, y', 'UserInputService.GetMouseLocation': '{X: number, Y: number}',
    'PlayerService.GetXP': 'level?, progress?', 'WorldService.GetLight': 'total?, blockLight?, skyLight?, biome?',
    'PlayerService.GetHealthStats': 'table?', 'PlayerService.GetTarget': 'Entity or Block or nil',
    'ItemService.IsUsing': 'boolean, ticks',
    'FileService.ReadFile': 'string?', 'FileService.ReadJSON': 'any', 'StorageService.Get': 'any',
    'CameraService.GetPosition': 'Vector3?', 'WaypointService.Get': 'Vector3?', 'WaypointService.Show': 'Vector3?',
    'ItemService.FindItems': 'Item[]', 'ItemService.SelectItem': 'Item?', 'InventoryService.GetItems': 'Item[]',
    'BindService.GetBinds': 'Bind[]', 'ServerService.GetAddress': 'string?', 'EffectService.GetEffect': 'table?',
    **dict.fromkeys(('PlayerService.GetHealth PlayerService.GetMaxHealth PlayerService.GetHunger PlayerService.GetFood '
                     'PlayerService.GetAbsorption PlayerService.GetSaturation PlayerService.GetArmor PlayerService.GetFallDistance '
                     'WorldService.GetTime WorldService.GetDay ItemService.GetAttackCharge '
                     'ItemService.GetSelectedSlot InventoryService.GetSelectedSlot').split(), 'number?'),
    **dict.fromkeys(('RunService.GetTick ServerService.GetPing InventoryService.GetFreeSlotCount '
                     'ItemService.CountItem InventoryService.CountItem EffectService.GetLevel '
                     'EffectService.GetDuration EnchantService.GetLevel').split(), 'number'),
    **dict.fromkeys('FileService.GetFolder AccountService.GetName AccountService.GetUUID AccountService.GetAccountType'.split(), 'string'),
    **dict.fromkeys('PlayerService.GetName PlayerService.GetGamemode WorldService.GetDimension WorldService.GetBiome'.split(), 'string?'),
    **dict.fromkeys(('FileService.Exists FileService.IsFolder PlayerService.InGame RunService.IsInGame GameService.IsInGame '
                     'GameService.IsSingleplayer AccountService.IsOffline AccountService.IsMicrosoft ItemService.HasItem '
                     'InstanceService.IsInstance EffectService.HasEffect EnchantService.IsEnchanted EnchantService.HasEnchantment '
                     'CursorService.IsLocked CursorService.IsUnlocked').split(), 'boolean'),
    **dict.fromkeys(('PlayerService.IsOnGround PlayerService.IsInAir PlayerService.IsInWater PlayerService.IsInLava '
                     'PlayerService.IsSwimming PlayerService.IsClimbing PlayerService.IsHungry WorldService.IsDay '
                     'WorldService.IsNight WorldService.IsRaining WorldService.IsThundering').split(), 'boolean?'),
    **dict.fromkeys(('CameraService.GetInfo ServerService.GetInfo AccountService.GetInfo FileService.LoadConfig').split(), 'table'),
    **dict.fromkeys(('FileService.ListFiles PlayerService.GetEffects EffectService.GetEffects EnchantService.GetEnchantments '
                     'ChatService.GetCommands WaypointService.GetAll').split(), 'table[]'),
    'Blocks.GetBlockEntity': 'table?, reason?', 'Blocks.GetSignEditor': 'table?',
    'EntityService.GetVariants': 'table?', 'EntityService.GetState': 'table?',
    'EntityService.GetStateChangedSignal': 'Signal', 'InventoryService.GetStation': 'table?',
    **dict.fromkeys(('InventoryService.ChooseStationOption InventoryService.RenameAnvilItem '
                     'InventoryService.SetBeaconEffects InventoryService.SetLecternPage Blocks.SubmitSign').split(), 'boolean, reason?'),
    'ItemService.GetComponents': 'table?, string[]?', 'ItemService.CompareSlots': 'boolean?, boolean?, boolean?',
    'ItemService.GetCooldownChangedSignal': 'Signal', 'ServerService.Ping': 'table',
    'WorldService.GetTags': 'string[]?, reason?', 'WorldService.GetTagMembers': 'string[]?, reason?',
    'Inst:GetVisibleRows': 'first, last',
    'PacketService.GetEncodedSize': 'number', 'Model:GetAnimations': 'table[]',
    'PacketService.GetPage': 'PacketPage', 'PacketService.GetChanges': 'table',
    'PacketService.ReplaySeries': 'ReplayHandle', 'ReplayHandle:Cancel': 'boolean',
    'PacketService.GetCaptureInfo': 'CaptureInfo', 'PacketService.GetEventStats': 'table',
    'PacketService.GetField': 'any?, total?', 'PacketService.GetFieldSchema': 'table', 'PacketService.GetBlocks': 'table[]',
    'PacketService.GetPacketTypes': 'table[]', 'PacketService.GetProtocolPackets': 'table[]',
    'PacketService.ExportFields': 'table', 'PacketService.GetInfo': 'PacketRecord', 'PacketService.IsKept': 'boolean',
    'WorldService.IsChunkLoaded': 'boolean', 'WorldService.GetColumn': 'table?', 'WorldService.GetBounds': 'table?',
    'WorldService.GetBlockCollisions': 'table[]?, reason?', 'WorldService.ClipAxis': 'number?, reason?',
    'WorldService.Trace': 'table?, reason?', 'Blocks.GetBoxes': 'table[]?', 'Blocks.GetFluid': 'table?',
    'Blocks.GetSignals': 'table?', 'Blocks.WatchBlock': 'Connection', 'Blocks.InteractAt': 'consumed, result',
    'EntityService.GetEntityByUUID': 'Entity?', 'EntityService.GetDetails': 'table?', 'EntityService.GetAttributes': 'table?',
    'Blocks.GetBlockChangedSignal': 'Signal', 'WorldService.GetInfo': 'table?',
    'InventoryService.GetPlayerSlot': 'number?', 'InventoryService.GetContainerItem': 'Item?',
    'ModelService.LoadAsync': 'Model', 'ServerService.GetConnectionInfo': 'table',
    'PacketService.StartCapture': 'number', 'PacketService.GetKnownPackets': 'string[]',
    'HookService.GetHooks': 'PacketHook[]', 'Packet:Get': 'any?', 'Packet:ToString': 'string',
    'Packet:Hold': 'Packet', 'Packet:Delay': 'Packet', 'Packet:Send': 'boolean', 'SavedScreen:Discard': 'void',
    'InventoryService.SaveScreen': 'SavedScreen?', 'SavedScreen:Restore': 'boolean',
    'Block:GetBreakTime': 'number?', 'Block:GetNeighbors': 'table', 'Entity:PredictPosition': 'Vector3',
    'Inst:FindFirstChildOfClass': 'Inst?', 'Inst:GetProperties': 'table', 'Inst:GetFullName': 'string',
    'Inst:GetChildren': 'Inst[]', 'Inst:GetDescendants': 'Inst[]', 'Item:Refresh': 'Item',
    'Item:GetDurability': 'left, max, percent or nil', 'ItemService.GetDurability': 'left, max, percent or nil',
    'InventoryService.GetDamagedItems': 'Item[]', 'Signal:Wait': '... or nil',
    'Color3:ToHex': 'string', 'UDim.new': 'UDim', 'table.find': 'number?', 'string.getnumber': 'number?',
    'string.getnumbers': 'number[]', 'string.split': 'string[]',
    **dict.fromkeys('Block:Refresh Block:GetNeighbor Block:Above Block:Below'.split(), 'Block'),
    **dict.fromkeys('Color3.new Color3.fromRGB Color3.fromHex Color3.fromHSV Color3.fromInt Color3:Lerp'.split(), 'Color3'),
    **dict.fromkeys('UDim2.new UDim2.fromOffset UDim2.fromScale UDim2:Lerp'.split(), 'UDim2'),
    **dict.fromkeys('Vector2.new Vector2:Lerp'.split(), 'Vector2'),
    **dict.fromkeys('Vector3.new Vector3:Cross Vector3:Lerp Vector3:Floor'.split(), 'Vector3'),
    **dict.fromkeys(('math.sign math.round math.lerp math.clamp Vector3:Dot Vector3:DistanceTo Block:DistanceTo '
                     'Entity:DistanceTo Entity:GetExplosionDamage Item:CountAll table.count').split(), 'number'),
    **dict.fromkeys(('Entity:IsAlive Entity:IsLookingAt Entity:Refresh Event:Cancel Event:UnCancel Event:IsCancelled '
                     'Bind:IsActive Inst:IsDestroyed Inst:IsA Dialog:IsOpen GhostInventory:IsOpen Signal:HasConnections '
                     'Item:IsDamageable Item:IsLowDurability Item:IsArmor Item:IsFood Item:IsTool Item:IsWeapon '
                     'string.startswith string.endswith string.contains Packet:IsCancelled').split(), 'boolean'),
    **dict.fromkeys('string.trim string.removeformat string.removetextnbt'.split(), 'string'),
    **dict.fromkeys(('table.clone table.deepclone table.create table.pack table.keys table.values '
                     'table.map table.filter table.reverse').split(), 'table'),
    'RenderService.DrawLine': 'Drawing', 'RenderService.DrawBox': 'Drawing',
    'BillboardService.Add': 'BillboardMethods', 'BillboardService.AddEntity': 'BillboardMethods',
    'BillboardService.AddPoint': 'BillboardMethods', 'BillboardService.AddBlock': 'BillboardMethods',
    'EntityService.GetEntities': 'Entity[]', 'EntityService.GetLiving': 'Entity[]', 'VillagerService.GetNearest': 'Entity?',
    'TextureService.SetTexture': 'Rule', 'TextureService.SetItemTexture': 'Rule',
    'ModelService.Load': 'Model', 'Model:AttachTo': 'Attachment', 'InstanceService.Create': 'Inst',
    'TweenService.Create': 'Tween', 'BossBarService.Create': 'BossBar', 'DialogService.Show': 'Dialog',
    'GhostService.SpawnInventory': 'GhostInventory', 'BindService.CreateBind': 'Bind',
    'HookService.HookPacket': 'PacketHook', 'EventService.CreateEvent': 'Event',
    'EventService.Connect': 'Connection', 'EventService.FireEvent': 'boolean',
    'EventService.IsCancelled': 'boolean', 'EventService.CancelEvent': 'boolean', 'EventService.UnCancelEvent': 'boolean',
    'Signal:Connect': 'Connection', 'Signal:Once': 'Connection', 'Signal.new': 'Signal',
    'Inst:GetPropertyChangedSignal': 'Signal', 'Inst:Clone': 'Inst', 'Inst:WaitForChild': 'Inst?', 'Inst:FindFirstChild': 'Inst?',
    'PacketService.Create': 'PacketRecord', 'PacketService.Modify': 'PacketRecord', 'PacketService.GetPackets': 'PacketRecord[]',
    'PacketService.GetFields': 'table', 'PacketService.GetFieldTypes': 'table', 'PacketService.ToString': 'string',
    'PlayerService.Info': 'table?', 'PacketService.ToCode': 'string', 'PlayerService.GetPosition': 'Vector3?', 'PlayerService.GetVelocity': 'Vector3?',
    'PlayerService.GetBlockPosition': 'Vector3?', 'Blocks.GetBlock': 'Block?', 'Blocks.GetTargetBlock': 'Block?',
    'Blocks.GetTarget': 'Block?', 'Blocks.FindNearest': 'Block?', 'Blocks.FindBlocks': 'Block[]',
    'EntityService.GetNearest': 'Entity?', 'EntityService.GetTarget': 'Entity?', 'EntityService.GetEntity': 'Entity?',
    'Players.GetNearestPlayer': 'Entity?', 'Players.GetPlayer': 'Entity?', 'Players.GetPlayers': 'Entity[]',
    'ItemService.GetItem': 'Item?', 'ItemService.GetHeldItem': 'Item?', 'ItemService.FindItem': 'Item?',
    'ItemService.GetItems': 'Item[]', 'PlayerService.GetTargetEntity': 'Entity?', 'PlayerService.GetTargetBlock': 'Block?',
}

# Additional properties read via __index, native snapshots or tables constructed outside service().
FIELDS = {
    'HttpResponse': {'boolean': 'Success', 'number': 'StatusCode', 'string': 'StatusMessage Body', 'table': 'Headers'},
    'Drawing': {'Color3': 'Color', 'number': 'Transparency FillTransparency Thickness MaxDistance', 'Vector3': 'Size',
                'boolean': 'Visible AlwaysOnTop', 'Vector3, Block, Entity or string': 'From To Target'},
    'BillboardMethods': {'string': 'Text', 'Color3': 'Color Background', 'number': 'BackgroundTransparency Offset MaxDistance TextScale',
                         'boolean': 'Box Health Distance Tracer Name Visible'},
    'Bind': {'string': 'Key Name BindType', 'Enum.KeyCode': 'KeyCode', 'boolean': 'Enabled Active', 'number': 'Presses'},
    'Rule': {'number': 'Id', 'string': 'Source'},
    'RaycastResult': {'Vector3': 'Position', 'number': 'Distance', 'string?': 'Face', 'Entity?': 'Entity',
                      'Block?': 'Block', 'Block or Entity': 'Hit'},
    'Connection': {'boolean': 'Connected'}, 'Tween': {'Signal': 'Completed'},
    'Vector3': {'number': 'X Y Z Magnitude', 'Vector3': 'Unit'}, 'Vector2': {'number': 'X Y Magnitude'},
    'UDim': {'number': 'Scale Offset'}, 'UDim2': {'UDim': 'X Y Width Height'}, 'Color3': {'number': 'R G B'},
    'Event': {'boolean': 'Cancelable Cancelled', 'string': 'Name Value EnumType', 'number': 'Time', 'number?': 'Id Amount Health OldHealth Slot From ContainerId',
              'Enum.Events or string': 'Type', 'any': 'Data', 'Entity?': 'Entity', 'Block?': 'Block Against',
              'Vector3?': 'Position Velocity', 'Item?': 'Item', 'Entity, Block or nil': 'Target', 'table?': 'Inventory',
              'string?': 'Message Sender Hand Face Action Screen Title', 'string or number': 'Button',
              'boolean?': 'On All ByServer'},
    'CaptureInfo': {'number': 'Count Total Oldest Sequence Readers Session Generation', 'boolean': 'Recording'},
    'PacketRecord': {'number': 'Id Time', 'string': 'Direction Name Class', 'boolean': 'Blocked Modified Bundled'},
    'PacketInfo': {'string': 'Name Direction', 'boolean': 'Blocked Modified Bundled'},
    'Packet': {'number': 'Id', 'string': 'Class Name Direction', 'table': 'Fields', 'boolean': 'Bundled'},
    'SavedScreen': {'number': 'Id ContainerId', 'string': 'Title'},
    'PacketHook': {'number': 'Id Count Cancelled', 'string': 'Direction Filter', 'boolean': 'Enabled'},
    'Block': {'number': 'Y Z SkyLight BlockLight LightEmission Friction SpeedFactor',
              'boolean': 'FullBlock Liquid Replaceable CanSeeSky Powered', 'string': 'Fluid', 'string?': 'BlockEntity', 'table?': 'CollisionBox'},
    'Face': {'number': 'Y Z ScreenX ScreenY', 'Vector3': 'Position'},
    'Entity': {'number': 'X Y Z MaxHealth HealthPercent Absorption HorizontalDistance Pitch HeadYaw BodyYaw Speed ArmorValue EyeHeight FireTicks FallDistance Age HurtTime DeathTime',
               'string': 'ClassName DisplayName', 'string?': 'CustomName Team Profession SkinModel Gamemode TabName',
               'number?': 'Level Vehicle OwnerId HeldSlot ItemAge XP',
               'boolean?': 'Ghost IsBaby UsingItem Blocking Aggressive Leashed Persistent Sitting OwnedByMe IsFriend MyProjectile PickupDelay',
               'table?': 'Passengers MainHand OffHand',
               'boolean': 'IsLocalPlayer Sprinting Sneaking Swimming InWater InLava OnFire Invisible Glowing Riding Sleeping FallFlying Climbing Silent NoGravity HitboxModified',
               'Vector3': 'LookVector', 'table': 'BoundingBox'},
    'Item': {'number': 'MaxStack MaxDurability Damage DurabilityPercent AttackSpeed RepairCost ArmorValue ArmorToughness UseTicks ChargeTicks',
             'boolean': 'HasCustomName Unbreakable Glint Enchantable Stackable Charged', 'string': 'Kind BlockId ToolTier Rarity', 'string?': 'CustomData'},
    'Hitbox': {'Vector3': 'Size Offset Position', 'boolean': 'Visible IsModified', 'Color3': 'Color',
               'number': 'Transparency Rotation LineWidth'},
    'Camera': {'Vector3': 'Position LookVector', 'number': 'Yaw Pitch FieldOfView', 'Enum.Perspective': 'Perspective'},
    'LocalPlayer': {'string': 'Name Gamemode', 'Vector3': 'Position Velocity',
                    'number': 'Id Health MaxHealth Food Hunger Saturation Level Armor Yaw Pitch SelectedSlot',
                    'boolean': 'OnGround Flying Sprinting Sneaking'},
    'GhostInventory': {'number': 'Id Rows', 'table': 'Slots', 'Signal': 'SlotClicked PlayerSlotClicked Closed'},
    'BossBar': {'string': 'Name Color Overlay', 'number': 'Progress'},
    'Inst': {'boolean': 'AlwaysOnTop ClearTextOnFocus', 'string': 'Image ScaleType', 'Color3': 'ImageColor',
             'number': 'ImageTransparency', 'Signal': 'MouseButton2Down MouseButton2Up'},
}


def enrich(services, methods, fields, source, head, ui_source=''):
    def add(owner, kind, key, params, desc):
        items = services[owner]['items']
        if not any(item[1] == key for item in items):
            items.append((kind, key, params, desc))

    add('BindService', 'field', 'Binds', 'Bind[]', 'Live binds for this script. Use GetBinds for a snapshot.')
    add('Players', 'field', 'LocalPlayer', 'LocalPlayer', 'Live player data. Use PlayerService for actions.')
    add('CameraService', 'field', 'CurrentCamera', 'Camera', 'Live camera properties.')
    add('Luancher', 'field', 'MLua.Version', 'string', 'Engine version.')
    for group, body in re.findall(r'PacketService\.(\w+) = \{(.*?)\n\}', source, re.S):
        add('PacketService', 'table', group, '', 'Named presets for PacketService.Send.')
        for name, action, packet_id, desc in re.findall(r'(\w+) = packet\("([^"]+)", "([^"]+)", "([^"]+)"\)', body):
            add('PacketService', 'field', group + '.' + name, 'table', f'{desc}. Name = {action}, PacketId = {packet_id}.')
    for group in re.findall(r'MinecraftSettings\.(\w+) = settingsGroup\(\)', source):
        add('MinecraftSettings', 'table', group, '', 'Settings in Enum.' + group + '.')
        add('MinecraftSettings', 'fn', group + '.Get', 'setting', 'Read a value from Enum.' + group + '.')
        add('MinecraftSettings', 'fn', group + '.Set', 'setting, value', 'Change a value from Enum.' + group + '.')
        add('MinecraftSettings', 'fn', group + '.get', 'setting', 'Alias of Get.')
        add('MinecraftSettings', 'fn', group + '.set', 'setting, value', 'Alias of Set.')

    # ItemService keeps a lookup map. EnchantService converts it to a list.
    fields.setdefault('Item', []).append(('Enchantments', 'table', 'Maps enchantment IDs to levels. Use EnchantService.GetEnchantments for a list.'))
    for cls, entries in FIELDS.items():
        for typ, names in entries.items():
            for name in names.split():
                if not any(f[0] == name for f in fields.setdefault(cls, [])):
                    fields[cls].append((name, typ, ''))
    if 'function I.httpOptions(' in source and 'Request = function(opts)' in source:
        fields['HttpRequest'] = [('Status', 'string', 'Pending, Completed, Failed or Cancelled.')]
        fields['HttpResponse'].extend([('Encoding', 'string?', 'utf-8 or base64.'),
                                       ('ByteLength', 'number', 'Raw response size in bytes.'),
                                       ('Cancelled', 'boolean?', 'True on cancellation.')])
        # Request handles are local tables. Read the actual method declarations.
        descriptions = {'Poll': 'Response or nil while pending.', 'Await': 'Yield until completion or cancellation.',
                        'Cancel': 'Discard a pending request. True on successful cancellation.'}
        methods['HttpRequest'] = [(name, args, ':', descriptions.get(name, ''))
                                  for name, args in re.findall(r'function handle:(\w+)\(([^)]*)\)', source)]
        for public, local in re.findall(r'response\.(\w+) = (\w+)\b', source):
            fn = re.search(r'local function ' + re.escape(local) + r'\(\w+,\s*([^)]*)\)', source)
            if fn and public == 'ReadBytes':
                params = ', '.join(p.strip() + '?' for p in fn[1].split(','))
                methods.setdefault('HttpResponse', []).append((public, params, ':',
                    'Binary responses only. Raw string starting at byte 1 by default, up to 65536 bytes per call.'))
    if any(fn == 'GetVisibleRows' for fn, *_ in methods.get('Inst', [])):
        if not any(fn == 'CanvasHeight' for fn, *_ in fields['Inst']):
            fields['Inst'].append(('CanvasHeight', 'number', 'ScrollingFrame content height in pixels. Zero uses measured children.'))
    if re.search(r'-- GetCaptureInfo\(\).*?\bTime\b', source) and 'GetCaptureInfo = function(' in source:
        fields['CaptureInfo'].append(('Time', 'number', 'Seconds on the same clock as PacketRecord.Time.'))
    for field, typ, description in (
        ('Tooltip', 'string', 'Plain hover text on positioned controls. At most 1024 characters.'),
        ('TabIndex', 'number', 'Integer Tab order, lowest first. Zero is the default. Negative values skip Tab navigation.'),
        ('RememberPosition', 'boolean or string', 'Frame or ScrollingFrame. Set after Position. A string names a per-script storage key. True uses Name. Drag to save.'),
        ('SelectionStart', 'number', 'TextBox anchor. One-based Unicode code point position.'),
        ('CursorPosition', 'number', 'TextBox caret. One-based Unicode code point position. Read both ends with GetSelection().'),
    ):
        # Prefer an explicit @field from Lua over a UI-derived fallback.
        if not any(row[0] == field for row in fields.get('Inst', ())) and re.search(
                r'\bd\.' + field + r'\s*=|\bk == "' + field + r'"', ui_source):
            fields.setdefault('Inst', []).append((field, typ, description))
    if 'GetPage = function(' in source:
        fields['CaptureInfo'].extend([('Budget', 'number', 'Size in small packet units.'),
                                      ('Cursor', 'table', 'Opaque cursor for GetPage.')])
        fields['PacketPage'] = [('Packets', 'PacketRecord[]', 'Oldest first.'), ('Cursor', 'table', 'Pass to GetPage.'),
                                ('Missed', 'number', 'Records lost before this page.'),
                                ('HasMore', 'boolean', ''), ('Reset', 'boolean', 'Generation changed.')]
    for cls in ('PacketInfo', 'PacketRecord', 'Packet'):
        direction = 'in or out.' if cls == 'PacketInfo' else 'Incoming or Outgoing.'
        fields[cls] = [(name, typ, direction if name == 'Direction' else text) for name, typ, text in fields[cls]]
    if 'native.packetNext()' in source:
        fields['Packet'].extend([('BundleId', 'number?', 'Captured envelope.'),
                                        ('BundleIndex', 'number?', 'Child index starting at 1.')])
        fields['PacketInfo'].append(('Id', 'number?', 'Available during capture. Check IsKept before use.'))
        for cls in ('PacketInfo', 'PacketRecord'):
            fields[cls].extend([('BundleId', 'number?', ''), ('BundleIndex', 'number?', ''),
                                ('Reason', 'string?', ''), ('Script', 'string?', ''), ('HookId', 'number?', '')])
    if 'ReplaySeries = function(' in source:
        fields['ReplayHandle'] = [('Status', 'string', 'Pending, Running, Completed, Failed or Cancelled.'),
                                  ('Completed', 'number', ''), ('Total', 'number', ''), ('Error', 'string?', '')]
        replay = source.split('ReplaySeries = function(', 1)[1].split('\n  end,', 1)[0]
        methods['ReplayHandle'] = [(name, args, ':', 'Stop future replays. True if still active.' if name == 'Cancel' else '')
                                   for name, args in re.findall(r'function h:(\w+)\(([^)]*)\)', replay)]
    for row in head.splitlines():
        m = re.match(r'Inst\.(\w+)\|(.+)', row)
        if m and not any(f[0] == m[1] for f in fields['Inst']):
            desc = m[2]
            typ = next((t for t in ('Signal', 'UDim2', 'UDim', 'Vector2', 'Color3', 'string', 'boolean', 'number')
                        if (t in desc or (t == 'Signal' and desc.startswith('event')))), '')
            if desc.startswith('Enum.'):
                typ = desc
            if desc.startswith('0-1'):
                typ = 'number'
            typ = {'ClassName': 'string', 'Parent': 'Inst?', 'Value': 'number or boolean', 'Min': 'number', 'Max': 'number',
                   'Step': 'number', 'Options': 'string[]', 'Selected': 'string', 'Item': 'string', 'CanvasPosition': 'number',
                   'ShowOn': 'Enum.ShowOn or table', 'Adornee': 'Block, Entity or Vector3', 'StudsOffset': 'Vector3',
                   'MaxDistance': 'number', 'Style': 'string', 'StartTransparency': 'number', 'EndTransparency': 'number',
                   'Rotation': 'number', 'FillDirection': 'Enum.FillDirection'}.get(m[1], typ)
            fields['Inst'].append((m[1], typ, desc if desc != typ else ''))

    extra = {
        'Connection': [('Disconnect', '', 'Stop listening. Calling this again is safe.')],
        'Hitbox': [('Reset', '', 'Restore the original box.'), ('ResetSize', '', 'Restore the original dimensions.'),
                   ('SetSize', 'size', 'Set dimensions with a Vector3.'), ('Show', 'color?', 'Show the box locally.'), ('Hide', '', 'Hide the box.')],
        'BossBar': [('Remove', '', 'Remove this local bar.'), ('Destroy', '', 'Alias of Remove.')],
        'Drawing': [('Remove', '', 'Remove this 3D drawing.'), ('Destroy', '', 'Alias of Remove.')],
        'Rule': [('Destroy', '', 'Alias of Remove.')],
        'BillboardMethods': [('Destroy', '', 'Alias of Remove.')],
        'JavaObject': [(name, params.lstrip(', '), 'Java proxy returned by ModService.')
                       for name, params in re.findall(r'JavaMethods\.(\w+) = function\(self([^)]*)\)', source)],
    }
    for cls, items in extra.items():
        for fn, args, desc in items:
            if not any(m[0] == fn for m in methods.setdefault(cls, [])):
                methods[cls].append((fn, args, ':', desc))

    services['HttpService']['about'] = ('HTTP(S) without cookies. Per script, 16 pending requests. Each body up to 8 MiB, '
                                       'request headers 64 KiB as UTF-8 JSON. Connect in 10 s, 20 s total including at most 4 redirects.')
    services['FileService']['about'] = ('Paths under scripts/workspace. Read or write up to 16 MiB of UTF-8 per file '
                                       'including existing bytes on append. Recursive listings reach 16 levels.')
    services['AccountService']['about'] = 'The current account. SetName requires an offline account in the main menu.'
    for svc in services.values():
        svc['about'] = re.sub(r'^-+\s*', '', svc['about'])
    for cls, alias, original in [('Block', 'Undelete', 'UnDelete'), ('Inst', 'Remove', 'Destroy'),
                                 ('Tween', 'Pause', 'Cancel'), ('string', 'removetextnbt', 'removeformat')]:
        for fn, args, sep, desc in methods.get(cls, []):
            if fn == original:
                methods[cls].append((alias, args, sep, 'Alias of ' + original + '.'))
                break
    signal_args = {'MouseButton2Down': 'x, y', 'Completed': 'state', 'SlotClicked': 'slot, button, mode',
                   'PlayerSlotClicked': 'slot, button, mode'}
    for cls, items in fields.items():
        fields[cls] = [(name, typ, 'event (' + signal_args[name] + ')' if typ == 'Signal' and name in signal_args else DESCRIPTIONS.get(cls + '.' + name, desc))
                       for name, typ, desc in {item[0]: item for item in items}.values()]
    events = {}
    for name in ['EventService', *[s for s in services if s != 'EventService']]:
        normalized = []
        for kind, fn, params, desc in services[name]['items']:
            key = name + '.' + fn
            if kind == 'event':
                sig = re.match(r'^' + re.escape(fn) + r'\(([^)]*)\)(?:\s*:\s*|\s+)(.*)', desc)
                callback = re.match(r'^' + re.escape(fn) + r':Connect\(function\(([^)]*)\)', desc)
                params = callback[1] if callback else CALLBACKS.get(key, CALLBACKS.get(fn, '...'))
                if sig:
                    params, desc = sig.groups()
                if name == 'EventService':
                    events[fn] = params
                if name == 'PlayerService' and fn in events:
                    params, desc = events[fn], 'Alias of EventService.' + fn + '.'
            desc = re.sub(r'Enum.BossBar(?:Color|Overlay) or ', '', desc)
            if kind == 'fn':
                params = re.sub(r'\bq\b', 'query', params)
            desc = DESCRIPTIONS.get(key, desc)
            if key == 'PacketService.Modify':
                desc += (' Edit blockState by ID. For recipes and commands preserve entries length with {} for unchanged rows. '
                         'Use entries[i].contents.craftingRequirements = {{Json=\'"minecraft:dirt"\'}} for ingredients, '
                         'or entries[i] = {stub={argumentType={min=2}}} on a compatible numeric argument. '
                         'Patch supports block states, items, rotations, registry keys and exported particle, profile or villager JSON.')
            if key == 'PacketService.GetCaptureInfo':
                desc += ' Recording applies to this script.'
            if key == 'PacketService.Create':
                desc += ' Raw hotbar slots start at zero. Use named fields and at least one movement step.'
            if key in ('PacketService.GetField', 'PacketService.Modify'):
                desc += (' Read packedItems.N.value with true for numeric vector or quaternion components. '
                         'Patch uses existing metadata IDs. Pass Vector3 or {X, Y, Z} for vectors and a unit {X, Y, Z, W} for rotations.')
            if key == 'HttpService.RequestAsync' and 'function I.httpOptions(' in source:
                desc += ' Set Binary = true for a base64 Body and ReadBytes.'
            if key == 'PacketService.StartCapture' and 'StartCapture = function(options)' in source:
                desc += ' Optional {Budget = 20000} sets a view of 1 to 20000 units. Heavy packets cost more.'
            if key == 'PacketService.GetPackets':
                desc += ' Optional modified and bundled booleans apply before the limit.'
            normalized.append((kind, fn, parameter_labels(key, params), desc))
        services[name]['items'] = normalized
    for cls, items in methods.items():
        unique = {}
        for fn, params, sep, desc in items:
            key = cls + sep + fn
            unique[key] = (fn, parameter_labels(key, params), sep, DESCRIPTIONS.get(key, desc))
        methods[cls] = list(unique.values())
