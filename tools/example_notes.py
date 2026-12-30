"""Short setup instructions travel with a copied example, including shared samples."""
from collections import defaultdict
import re

# Include aliases and optional branches. A preview with a disabled send still deserves a warning.
ACTIONS = {
    'Blocks': 'InteractAt PlaceBlock SubmitSign PickBlock',
    'Block': 'Break Place Interact PacketMine PacketMineAbort PacketMineStart PacketMineStop',
    'Item': 'Drop Equip Hit Interact InteractStart InteractStop MoveTo Select',
    'Entity': 'Attack Interact',
    'EntityService': 'Attack EntityInteract PickEntity',
    'ChatService': 'Send RunCommand RequestCommandSuggestions',
    'ItemService': 'WriteBook SelectSlot SelectItem Interact UseItem Hit InteractStart InteractStop Swing '
                   'UseOffhand StopUsing DropItem SwapHands EditItem GiveItem SetNbt',
    'InventoryService': 'Close CloseInventory Click ClickSlot ShiftClickSlot ClickPlayerSlot QuickMove Drop Swap '
                        'Move MoveToHotbar MoveItem SwapSlots ToOffhand FromOffhand InventoryMove SelectSlot '
                        'EquipItem SlotClick SetCrafterSlot SelectBundleItem ChooseStationOption RenameAnvilItem '
                        'SetBeaconEffects SetLecternPage',
    'PlayerService': 'Attack Interact UseItem Jump Sprint Sneak Walk Click LeftClick MiddleClick RightClick '
                     'Respawn RunCommand SetVehicleVelocity SetVelocity AddVelocity SetFly SetSpeed SetSpeedMode SetFlyMode',
    'CraftingService': 'Clear FastCraft PlaceRecipe SlotCraft Take SetRecipeBookSettings',
    'ActionService': 'Try MoveForward SprintForward MoveBackward MoveLeft MoveRight StartMoving Jump StartJump '
                     'Sneak Sprint Press Hold',
    'DialogService': 'Click',
    'GameService': 'AcceptResourcePack Connect Leave Reconnect',
    'EnchantService': 'Enchant',
    'ServerService': 'Connect Disconnect Reconnect Ping',
    'VillagerService': 'Trade Close',
    'UserInputService': 'Press Click Hold CloseScreen',
}
ACTION_KEYS = {owner + '.' + name for owner, names in ACTIONS.items() for name in names.split()}
SERVER = 'Server action possible. Use a private test world.'
WORLD = set(('PlayerService WorldService Blocks EntityService ItemService CameraService InventoryService VillagerService '
             'Block Entity Hitbox Face Item ChatService CraftingService EnchantService EffectService FishService '
             'WaypointService ActionService BillboardService BillboardMethods LocalPlayer Players World').split())
# Avoid guessing a target from a display label. Use the actual calls and literals in the sample.
TARGETS = (
    (r'GetNearest\(\d+, Enum.Entities.Villager', 'Stand within reach of a villager.'),
    (r'GetNearest\((\d+)', 'Stand within {} blocks of a living entity.'),
    (r'FindNearest\(Enum.Blocks.Chest, (\d+)', 'Stand within {} blocks of a chest.'),
    (r'\b(?:GetTargetBlock|GetTarget|Raycast)\(', 'Aim at a nearby block.'),
    (r'GetHeldItem\(|GetDurability\(', 'Hold an item in your main hand.'),
    (r'GetMapData\(', 'Hold a filled map.'),
    (r'GetRecipeBook\(', 'Use a world with unlocked recipes.'),
    (r'GetBundle\(', 'Have a bundle with items in your inventory.'),
    (r'GetContainerItems\(|GetContainerSlot\(|GetContainer\(', 'Open a container such as a chest.'),
    (r'GetCommandSuggestions\(', 'Type a command in chat to open suggestions.'),
    (r'GetObjectives\(\)\[1\]', 'Use a world with a scoreboard objective.'),
    (r'IsFreecam\(\)', 'Enable freecam first to see the active branch.'),
    (r'HasEffect\("poison"', 'The message appears only while poisoned.'),
)
SPECIAL = {
    'ActionBarService.Show': 'Look just above the hotbar in a world.',
    'BossBarService.Create': 'Watch the progress bar at the top of the game.',
    'BossBar.Destroy': 'The bar disappears after two seconds.',
    'HudService.Remove': 'Join a world and watch the temporary HUD text.',
    'HudService.Clear': 'Join a world to see the HUD before it clears.',
    'NotificationService.Notify': 'Watch for the notification after Execute.',
    'RenderService.SetFullbright': 'Stand somewhere dark to see the lighting change.',
    'RenderService.SetPerspective': 'Join a world to see the camera change.',
    'RenderService.SetXray': 'Use a private test world. Many servers forbid x-ray.',
    'SoundService.PlayClick': 'Listen for a single click with game sounds enabled.',
    'SoundService.PlayLevelUp': 'Listen for the level-up sound.',
    'TitleService.Show': 'Join a world to see the title at the center of the screen.',
    'TitleService.Clear': 'Join a world. The title clears after one second.',
    'TweenService.Create': 'Watch the UI move after Execute.',
    'Inst.RememberPosition': 'Drag the panel. Clear and execute again to check its position.',
    'Inst.Image': 'Look for the image on the new panel.',
    'Inst.ShowOn': 'Open the screen named below to see the control.',
    'Inst.CornerRadius': 'Inspect the corners of the new control.',
    'Inst.Clone': 'Look for the copy of the control.',
    'MinecraftSettings.Set': 'Changes game options. Note your old settings before running.',
    'DiscordPresenceService.Clear': 'Connect Discord first. This clears your activity.',
    'Rule.Remove': 'Look at a stick in your inventory during the two-second preview.',
    'BillboardService.AddPoint': 'Look toward the marker at 0, 80, 0.',
    'WaypointService.Add': 'Uses the waypoint name in the example. Choose a free name first.',
    'GameService.OnGameJoin': 'Execute before entering the world, then join a game.',
    'ItemService.SwapHands': 'Hold an item and watch the offhand slot.',
    'EntityService.Attack': 'Use a disposable target. The nearest entity can take damage.',
    'RenderService.OnDisplayChanged': 'Resize the game after executing to see the new dimensions.',
    'WorldService.LevelChanged': 'Enter another dimension to trigger the event.',
    'WorldService.ChunkChanged': 'Move until a chunk loads or unloads.',
    'InventoryService.GetStation': 'Open a station such as a lectern with a book.',
    'VillagerService.GetOffers': 'Open a villager trade window.',
    'EnchantService.GetOptions': 'Open an enchanting table and insert an item.',
    'FishService.GetHook': 'Cast a fishing rod before running.',
}
ACTION_CALL = re.compile(r'[.:](?:' + '|'.join(sorted({k.split('.')[1] for k in ACTION_KEYS}
    - set('Clear Close Move Set Click Press Hold Select Try Take Block Drop Leave Send Connect Disconnect'.split()))) + r')\s*\(')
SEND_CALL = re.compile(r'[.:](?:Send|Resend|Click|SlotClick|MoveItem|Try)\s*\(')


def server_action(code, keys):
    body = re.sub(r'--[^\n]*', '', code)
    return bool(keys & ACTION_KEYS or ACTION_CALL.search(body) or SEND_CALL.search(body))


def hint(code, names):
    keys = {k.replace(':', '.') for k in names}
    owners = {key.split('.')[0] for key in keys}
    notes = []
    sends = server_action(code, keys)
    if sends:
        notes.append(SERVER)
    libs = sorted(set(re.findall(r'\brequire\(["\x27]([\w.-]+)', code)))
    if libs:
        notes.append('Install ' + ', '.join(libs) + ' under Addons → Libraries.')
    if re.search(r'\b(?:HttpGet\w*|Post(?:Async|Json)?|Request(?:Async)?|GetAsync|SendWebhook)\(', code) or 'https://' in code:
        notes.append('HTTP uses the network. Check the URL and data first.')
    if re.search(r'\.Load\(["\x27][^"\x27]+\.(?:glb|obj)', code):
        notes.append('Put the model at the path shown under scripts/workspace.')
    if 'FileService' in code:
        if re.search(r'WriteFile|WriteJSON|SaveConfig|AppendFile|Delete\(|Move\(', code):
            notes.append('Writes in scripts/workspace. Use spare file names.')
        elif 'LoadConfig' not in code:
            notes.append('File paths start in scripts/workspace.')
    if 'JavaService' in code:
        notes.append('Requires Java support. Review the code before executing.')
    if 'BindService' in code and 'GetBinds()[1]' in code:
        notes.append('Create a key binding first.')
    for pattern, text in TARGETS:
        match = re.search(pattern, code)
        if match:
            notes.append(text.format(*match.groups()))
            break
    specific = next((msg for name, msg in SPECIAL.items() if name in keys), None)
    if specific:
        notes.append(specific)
    elif ':Connect(' in code or ':Once(' in code:
        if re.search(r'Services\.\w+\.\w+:(?:Connect|Once)\(', code):
            names = re.findall(r'Services\.\w+\.(\w+):(?:Connect|Once)\(', code)
            notes.append('Wait for ' + names[0] + ' after Execute. Clear disconnects the listener.')
    if not sends and not re.search(r'OnGameJoin|WorldJoined|WorldLeft|WorldLoaded', code) and (
            owners & WORLD or re.search(r'\b(?:GetPosition|GetBlockPosition|GetNearest|GetHeldItem|GetTargetBlock)\(', code)):
        if not re.search(r'Join a world|in a world|singleplayer|in your world', code + ' ' + ' '.join(notes), re.I):
            notes.insert(0, 'Join a world first.')
    if not notes and not re.search(r'--|\b(?:print|warn)\s*\(', code):
        notes.append('Watch the game for the result. This example does not print to F9.')
    return ' '.join(dict.fromkeys(notes))


def annotate(api):
    # Identical snippets must stay identical across every member sharing them.
    by_code = defaultdict(list)
    for group in api['services'] + api['classes']:
        for m in group['items']:
            key = group['name'] + m.get('sep', '.') + m['name']
            by_code[m['example']].append((key, m))
    for lib in api['libraries']:
        for m in [lib, *lib['items']]:
            by_code[m['example']].append((m['name'], m))
    for code, members in by_code.items():
        note = hint(code, [key for key, _ in members])
        if note:
            for _, item in members:
                item['example'] = '-- ' + note + '\n' + code
                item['hasSetup'] = True
