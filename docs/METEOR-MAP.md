# Meteor Client → Luancher Lua: module map

This map shows which Meteor Client modules can be written in Luancher Lua, and which API to use for each.

It is based on Meteor's public module list and on how those modules behave. No Meteor source code was used.

Legend:

- **✓** can be written today.
- **~** can be written partially, or as a simpler version.
- **✗** the API is missing something it needs.

All examples use `Services.X`. Many of these are already in the bundled `modmenu.lua` (Insert or `/menu` in game).

## Combat

| Module | State | How in Luancher |
|---|---|---|
| KillAura | ✓ | `EntityService.GetEntities({range=4, typenames={"Monster","Player"}})`, `e:Attack()`. Packet crits with `PlayerService.SetCriticals(true)`, or time hits with `PlayerService.GetCritState()` and `ItemService.GetAttackCharge()`. See the modmenu KillAura and `auto_attack.lua` |
| Criticals | ✓ | `PlayerService.SetCriticals(true)`: packet crits on every attack (no jump). Or jump and hit while `PlayerService.CritPossible()` |
| AimAssist | ✓ | `CameraService.Track(e, speed, true)` or the `humancam` addon |
| Hitboxes | ✓ | `e.Hitbox.Size = Vector3.new(...)` changes the real bounding box (visible with F3+B); undo with `EntityService.ResetData("All", Enum.DataType.Hitbox)` |
| AutoWeapon | ✓ | `ItemService.FindItems(Enum.ItemKind.Melee)`, pick by damage or enchantments (`EnchantService.GetLevel(it, "sharpness")`), then `SelectItem` |
| AutoTotem / Offhand | ✓ | `InventoryService.InventoryMove({slot, 41})`; `ItemService.OnItemAmountChange` fires when the totem is used |
| AutoArmor | ✓ | `ItemService.FindItems(...)`, `InventoryService.EquipItem` |
| BowAimbot / BowSpam / Quiver | ✓ | `ItemService.InteractStart()`, wait, `InteractStop()`, aim with `CameraService.LookAt` |
| AutoLog | ✓ | `PlayerService.GetHealth()` and `ServerService.Disconnect()` |
| Surround / SelfTrap / AutoTrap / HoleFiller | ~ | `Block:Place()` with the chosen block. Works, but there is no fast packet "place without rotating" |
| CrystalAura / AnchorAura / BedAura | ~ | Place with `Block:Place()`, hit the crystal with `e:Attack()`. The API has no explosion damage calculation |
| Velocity (anti-knockback) | ~ | `PacketService.Block("set_entity_motion", Incoming)` cancels all knockback; it can't be scaled by a percentage |
| AutoCity / AutoAnvil / Burrow | ~ | Mining and placing work. There is no "hole" map or damage calculation |

## Player

| Module | State | How in Luancher |
|---|---|---|
| AutoEat | ✓ | `ItemService.InteractStart(Enum.ItemKind.Food)` until `OnItemAmountChange`, then `InteractStop()`. See `auto_eat.lua` |
| AutoFish | ✓ | `FishService.OnBite`, `OnCatch` and `ItemService.Interact()`. See `autofish.lua` |
| AutoTool | ✓ | `Block.Tool`, `ItemService.GetMiningSpeed(item, block)` and `item:Select()`. See `auto_tool.lua` |
| AutoReplenish | ✓ | `ItemService.OnItemAmountChange` and `InventoryService.InventoryMove` |
| MLG / water bucket | ✓ | See `auto_waterskill.lua` |
| AutoGap | ✓ | `PlayerService.GetHealth()`, `InteractStart("golden_apple")` |
| EXPThrower / AutoMend | ✓ | `ItemService.Interact("experience_bottle")` while looking down (`CameraService.SetRotation(yaw, 90)`) |
| ChestSwap | ✓ | `InventoryService.InventoryMove({elytra, 38})` |
| Reach | ✓ | `PlayerService.SetReach(r)` |
| FastUse | ~ | `ItemService.Interact()` every tick. The use cooldown can't be removed |
| SpeedMine / PacketMine / InstantRebreak | ~ | `Block:Break()` mines normally. No packet mining |
| NameProtect | ✓ | `GhostService.SetName` |
| FakePlayer | ✓ | `GhostService.SpawnEntity` (client-side only) |
| XCarry | ✗ | Needs the inventory close to not be sent. Partly possible with `PacketService.Block("container_close")` |
| AntiHunger, NoRotate, PotionSpoof | ~ | `PacketService.Block` on the right packets |

## Movement

| Module | State | How in Luancher |
|---|---|---|
| Speed | ✓ | `PlayerService.SetSpeedMode(Enum.SpeedMode.Strafe, 1.5)` and other modes |
| Flight | ✓ | `PlayerService.SetFlyMode(Enum.FlyMode.Velocity, 1)` |
| NoFall | ✓ | `PlayerService.SetNoFall(true)`: edits outgoing move packets, so it works with every fly mode |
| Step | ✓ | `PlayerService.SetStepHeight(1)` |
| HighJump / LongJump | ✓ | `SetJumpPower`, `AddVelocity` |
| Sprint | ✓ | `SetAutoSprint(true)` or `ActionService.Sprint(true)` |
| AutoWalk | ✓ | `ActionService.MoveForward()` (held until `StopMoving`) |
| AutoJump / Parkour | ✓ | `PlayerService.IsOnGround()` and `ActionService.Jump()` at an edge (`Blocks.GetBlock` below the feet) |
| SafeWalk | ✓ | Check the block ahead and `ActionService.Sneak(true)` |
| AntiVoid | ✓ | `PlayerService.GetPosition().Y` and `SetVelocity` |
| AntiAFK | ✓ | `ActionService.MoveLeft(0.5)`, `CameraService.SetRotation` every minute |
| Spider / FastClimb | ✓ | Wall next to you (`Blocks.GetBlock`) and `SetVelocity` upwards |
| Jesus | ~ | `SetVelocity` over water. No real "walk on water" collision |
| ElytraFly / ElytraBoost | ✓ | `PacketService.MovementPackets.StartElytra` and `SetVelocity` along `LookVector` |
| Scaffold | ✓ | Block below the feet: `Block:Place()` with a block selected (`ItemService.SelectItem(Enum.ItemKind.Block)`) |
| Blink | ✓ | `PacketService.Block("move_player_pos", Outgoing)`, later `Unblock` |
| Baritone-style pathing | ✓ | The `pathing` addon: `Goto`, `GotoBlock`, `Mine`, `Follow`, `/goto` `/mine` `/follow` `/stop` |
| NoSlow / Slippy / EntityControl / BoatFly | ✗ | Need changes to Minecraft's movement code |
| Timer | ✗ | No game tick speed-up |
| ClickTP | ~ | `require("pathing").Goto(Workspace.Raycast().Position)` walks there instead of teleporting |

## Render

| Module | State | How in Luancher |
|---|---|---|
| Xray | ✓ | `RenderService.SetXray(true)` and `Block.Transparency`. See `xray.lua` |
| Fullbright | ✓ | `RenderService.SetFullbright(true)` |
| ESP (entities) | ✓ | The `esplib` addon (boxes, tracers, names, health), `e:Glow(true)`, `e:Highlight(color)`, or `BillboardService.AddEntity` |
| BlockESP (Search) / StorageESP | ✓ | `Blocks.FindBlocks("chest", 64)` with `RenderService.Highlight(block, color)` or `BillboardService.AddBlock` |
| Hitbox outline | ✓ | `e.Hitbox.Visible = true` |
| Zoom | ✓ | `CameraService.SetZoom(4)` in a Hold bind |
| CameraTweaks / NoHurtCam | ✓ | `CameraService.SetDistance(d, true)`, `SetNoHurtCam`, `SetViewBobbing(false)` |
| Nametags / HUD | ✓ | `BillboardService` (text above entities and blocks), or Lua UI placed with `CameraService.WorldToScreen` |
| Tracers / Breadcrumbs / Trajectories / Trail | ✓ | `RenderService.DrawLine("camera", entity)` follows the entity every frame; `DrawBox`; the `esplib` addon |
| Freecam / FreeLook | ✓ | `CameraService.SetFreecam`, `SetFreelook` |
| NoRender, Chams, WallHack, ItemPhysics | ✗ | Need changes to Minecraft's rendering |
| LogoutSpots | ✓ | `RunService` + `EntityService.GetPlayers()` (remember where a player vanished) and `BillboardService.AddPoint` |

## World

| Module | State | How in Luancher |
|---|---|---|
| VeinMiner | ✓ | See `vein_miner.lua`: find connected blocks, pick your own tool, `Block:Break()` |
| Nuker / Excavator | ✓ | `Blocks.GetBlocksInRadius(4)` and `Block:Break()`. Excavator adds `require("pathing").Goto` |
| InfinityMiner / HighwayBuilder | ✓ | See `tunnel_miner.lua` (1x2 tunnel, auto tool, stops at lava) |
| AutoBreed / AutoShearer / AutoNametag / AutoMount | ✓ | `EntityService.GetEntities({typenames={"Animal"}})`, `SelectItem(...)`, `EntityService.EntityInteract(e)` |
| AutoSmelter / AutoBrewer | ✓ | With the furnace open: `InventoryService.ClickSlot` and `ShiftClickSlot` |
| EChestFarmer | ✓ | `Block:Place()` and `Block:Break()` with your own tool picking |
| AirPlace | ~ | `Block:Place()` needs a neighbouring block |
| StashFinder | ✓ | `Blocks.FindBlocks("chest")` while walking, saved with `StorageService` |
| SpawnProofer / LiquidFiller | ✓ | Scan blocks and `Block:Place()` |
| Collisions, NoGhostBlocks | ✗ | The API has nothing for these |

## Misc

| Module | State | How in Luancher |
|---|---|---|
| AutoRespawn | ✓ | `PlayerService.Respawn()` when `GetHealth() <= 0` |
| AutoReconnect | ✓ | `RunService.WorldLeft` and `ServerService.Reconnect()` |
| Spam / MessageAura / Notifier | ✓ | `ChatService.Send`, `ChatService.MessageReceived`, `NotificationService.Notify` |
| BetterChat (commands) | ✓ | `ChatService.CreateCommand` |
| InventoryTweaks | ✓ | `InventoryService.ClickSlot`, `InventoryMove` |
| Account manager | ✓ | `AccountService.SetName` and UI on the multiplayer screen (`ShowOn`). See `account_menu.lua` |
| PacketCanceller | ✓ | `PacketService.Block`, `PacketService.Modify` |
| PacketLogger | ✓ | `PacketService.StartCapture()`, `GetFields`, `Resend`, `HookService.HookPacket` (see, change or drop packets); the `packetspy.lua` script (K) |
| Swarm, Notebot, BookBot, DiscordPresence | ✗ | Out of the API's scope |

## Biggest gaps (later)

1. **Timer** (faster ticks): unlocks Timer and a faster Scaffold.
2. **Packet mining** (PacketMine / SpeedMine).
3. **Explosion damage** (for CrystalAura).
