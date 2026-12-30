"""Public return values verified against Lua bodies and the native handlers they call.

Group aliases by result and owner. Keep the actual dot or colon in every key.
An empty Lua return list is distinct from an explicit nil.
"""
LUA_PROCEDURES = """
void AccountService .SetName
void ActionBarService .SetVisible .Show
void ActionService .Hold .Jump .MoveBackward .MoveForward .MoveLeft .MoveRight .Press .Release .ReleaseAll .Sneak .Sprint .SprintForward .StartJump .StartMoving .StopJump .StopMoving
void Attachment :Remove :Set
void BillboardMethods :Remove :SetTarget
void BillboardService .Clear
void Bind :Delete :SetActive :SetEnabled :SetKey :Trigger
void BindService .ClearBinds .DeleteBind
void Block :Highlight :PacketMineAbort :PacketMineStart :PacketMineStop :ResetTransparency :Unhighlight
void Blocks .ClearHighlights .ResetAllTransparency .RestoreAll
void BossBarService .SetVisible
void CameraService .Cancel .ClearSilentLook .ResetAll .SetDistance .SetFieldOfView .SetFreecam .SetFreecamPosition .SetFreelook .SetHumanize .SetNoHurtCam .SetPerspective .SetRotation .SetViewBobbing .SetZoom .SilentLookAt .SilentRotation .StopTracking .Track
void ChatService .ActionBar .ClearCommands .RunCommand .Send .Show
void ClipboardService .Set
void CursorService .Lock .Toggle .Unlock
void DialogService .Click .Close .SetInput
void DiscordPresenceService .Clear .SetPresence .Stop
void EffectService .AddClientEffect .RemoveClientEffect
void Entity :Glow :Highlight :Unhighlight
void FileService .AppendFile .MakeFolder .Move .SaveConfig .WriteFile .WriteJSON
void GameService .ResetGame .Title.Reset .Title.Set
void GhostInventory :Close
void GhostService .Clear .ResetName .SetGamemode .SetName .SpawnBlock .SpawnItem
void HttpService .HttpGetAsync
void HudService .Clear .Remove .SetText
void Inst :ClearAllChildren :Destroy
void InventoryService .Close .CloseInventory .FromOffhand .Move .MoveToHotbar .Open .SelectSlot .ToOffhand
void ItemService .DropItem .InteractStop .SelectSlot .StopUsing .SwapHands .Swing
void MinecraftSettings .Set
void ModService .Set
void Model :Unload
void NotificationService .Notify
void PlayerService .AddClientEffect .AddVelocity .ClearLook .RemoveClientEffect .ResetAll .ResetMovement .ResetSpeed .Respawn .RunCommand .SetFlyMode .SetFlySpeed .SetGravity .SetJumpPower .SetKnockback .SetReach .SetSafeFallDistance .SetSlippy .SetSpeed .SetSpeedMode .SetStepHeight .SetTimer .SetVelocity .Sneak .Sprint .StopMoving .Walk
void RenderService .ClearDrawings .ClearHighlights .Highlight .SetFov .SetFullbright .SetItemPhysics .SetLogo .SetNoRender .SetPerspective .SetThemeColor .SetXray .Unhighlight
void RunService .Delay .Spawn
void SidebarService .Clear .Set .SetVisible
void Signal :DisconnectAll :Fire
void SoundService .Play .PlayClick .PlayLevelUp
void StorageService .Delete .Set
void SwarmService .Send
void TextureService .Clear
void TitleService .Clear .SetVisible .Show
void Tween :Cancel :Play
void UserInputService .Click .Hold .Press .Release .ReleaseAll .SetMenuInput .SetMissDelay
void VersionService .Reset .ResetVersion .SetBrand .SetVersion
void VillagerService .Close
void WaypointService .Hide .Remove
void table .clear
"""

# services.lua and ui.lua, with native result paths in LuaApi.result,
# ActionApi, ServicesApi, PlayerMods, Movement, Items, WorldData,
# UiApi and the window, texture and game handlers.
RESULTS = """
boolean ActionService .IsAttacking .IsKeyDown .IsMouseButtonDown .IsMoving .IsUsing
boolean ActionBarService .IsShowing .IsVisible
string ActionBarService .GetText
number BillboardService .Count
boolean BindService .IsBound
Block[] Blocks .GetBlocksInRadius
boolean BossBarService .IsVisible
number CameraService .GetFreecamSpeed
number?,number? CameraService .GetRotation
boolean CameraService .IsFreecam .IsHumanized .IsMoving .IsSilentLooking .IsSilentTurning .IsTracking .WaitForRotation
boolean ChatService .DeleteCommand .IsChatting
string? ChatService .GetChatText
string ClipboardService .Get
boolean,boolean CraftingService .CanCraft
boolean CraftingService .IsTableOpen .Clear .PlaceRecipe
number CraftingService .Take
string DialogService .GetText .GetTitle
boolean DialogService .IsOpen
boolean DiscordPresenceService .IsConnected .Start
void EntityService .Attack
boolean,string EntityService .EntityInteract
boolean FishService .IsBiting
boolean GameService .IsInMenu .CloseMenu .Quit .Window.Focus .Window.IsFocused .Window.IsFullscreen .Window.Maximize .Window.Minimize .Window.Restore .Window.SetFullscreen .Window.SetPosition .Window.SetSize
string GameService .CurrentMenuClass .CurrentMenuId .CurrentMenuName .CurrentMenuTitle .GetMenuName .Title.Get
string[] InstanceService .GetClasses
boolean InventoryService .Click .ClickPlayerSlot .ClickSlot .Drop .IsFull .IsOpen .QuickMove .ShiftClickSlot .SlotClick .Swap
number? InventoryService .EquipItem .GetContainerSlot
number?,Item? InventoryService .Find
Item[] InventoryService .FindAll .GetHotbar .GetBackpack .GetContainerItems .GetInventory
Item? InventoryService .GetOffhand
number[] InventoryService .GetFreeSlots
number InventoryService .MoveItem .InventoryMove
number? ItemService .GetCooldown
number?,boolean? ItemService .GetMiningSpeed
boolean? ItemService .CanHarvest
boolean JavaService .IsAvailable
boolean Luancher .DisableMenuOpening .EnableMenuOpening .IsMenuOpeningEnabled .IsShowingLogsInChat .ShowLogsInChat
string Luancher .GetVersion
boolean PlayerService .Click .IsMouseButtonDown .Jump .LeftClick .MiddleClick .RightClick .SetVehicleVelocity
boolean? PlayerService .CritPossible .MacePossible .IsFlying
EffectInfo[] PlayerService .GetEffects
number PlayerService .GetSpeed
boolean,number?,number? PlayerService .HasEffect
boolean,string PlayerService .Interact .UseItem
number RenderService .GetDrawingCount
Color3 RenderService .GetThemeColor
boolean RenderService .IsLogoShown .IsXray
number RunService .GetDroppedEventCount
boolean ScoreboardService .IsTeammate
boolean ServerService .IsOnline .IsSingleplayer
boolean SidebarService .IsVisible
string? SidebarService .GetTitle
string?,number? SidebarService .Find
string[] SidebarService .GetLines
string[] StorageService .Keys
string SwarmService .GetId
number TextureService .Count
string TextureService .GetFolder .GetImageStatus
boolean TextureService .Remove
boolean,string TextureService .WaitForImage
string TitleService .GetSubtitle .GetTitle
boolean TitleService .IsVisible .IsShowing
number,number,number TitleService .GetTimes
boolean UserInputService .IsKeyDown .IsLeftMouseDown .IsMenuInput .IsMiddleMouseDown .IsMissDelay .IsMouseButtonPressed .IsRightMouseDown .CloseScreen
string VersionService .GetBrand
number? VersionService .GetProtocol
string,number VersionService .GetRealVersion
boolean VillagerService .IsTrading
Vector3 WaypointService .Add
boolean? WorldService .CanMobsSpawn
number? WorldService .GetExplosionDamage
void Entity :Attack
boolean,string Entity :Interact
boolean,string Block :Interact :Place
boolean Rule :Remove
"""


def parse(groups):
    results = {}
    for line in groups.strip().splitlines():
        if not line.strip():
            continue
        kind, owner, *members = line.split()
        for member in members:
            key = owner + member
            if key in results:
                raise ValueError(f'Duplicate result contract for {key}')
            results[key] = kind.replace(',', ', ')
    return results


RETURNS = parse(LUA_PROCEDURES + RESULTS)
