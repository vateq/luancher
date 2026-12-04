# Meteor Client → Luancher Lua: module map

This map shows which Meteor Client modules can be written in Luancher Lua, and which API to use for each.

It is based on Meteor's public module list and on how those modules behave. No Meteor source code was used.

Legend:

- **✓** can be written today.
- **~** can be written partially, or as a simpler version.
- **✗** the API is missing something it needs.

All examples use `Services.X`. The example script `modmenu.lua` is a Meteor-style client written in Lua: 74 modules in Combat, Player, Movement, Render, World and Misc, with a click GUI of columns (Insert or `/menu`): one column per category plus a Settings column, key binds set by pressing a key, `/toggle Name`, and an animated list of active modules. `meteor.lua` has the same modules in one window (Right Control or `/meteor`): categories, a search box and the chosen module's settings side by side. Run one of the two.

![modmenu.lua](screenshots/modmenu.png)

![meteor.lua](screenshots/meteor.png) Modules marked **(addon)** come from popular Meteor addons.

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
| CrystalAura / AnchorAura | ✓ | `WorldService.GetExplosionDamage(pos, 6, target)` / `entity:GetExplosionDamage(pos, 6)` (distance, blocks in the way, difficulty, armor, protection, resistance), `Blocks.PlaceBlock` with crystals, `e:Attack()`. See modmenu CrystalAura and AnchorAura |
| BedAura | ✓ | Same as AnchorAura with power 5 and a bed (`Blocks.PlaceBlock`, `block:Interact()`) |
| Velocity (anti-knockback) | ✓ | `PlayerService.SetKnockback(h, v)`: 0 = none, 0.5 = half, nil = normal. Works for hits and explosions |
| AutoCity / AutoAnvil / Burrow | ✓ | `block:PacketMine()`, `Blocks.PlaceBlock`, explosion damage for picking targets |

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
| PacketMine | ✓ | `block:PacketMine()` sends start and stop mining packets; you can look away meanwhile. `block:GetBreakTime()` |
| SpeedMine / InstantRebreak | ~ | `block:PacketMineStart()` / `PacketMineStop()` by hand. The server still checks the mining time |
| NameProtect | ✓ | `GhostService.SetName` |
| FakePlayer | ✓ | `GhostService.SpawnEntity` (client-side only) |
| XCarry | ✓ | `PacketService.Block("container_close", Enum.PacketDirection.Outgoing)`: the server keeps the crafting grid items |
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
| Jesus | ✓ | `PlayerService.SetJesus(true)`: water and lava are solid under you (sneak to go in) |
| ElytraFly / ElytraBoost | ✓ | `PacketService.MovementPackets.StartElytra` and `SetVelocity` along `LookVector` |
| Scaffold | ✓ | Block below the feet: `Block:Place()` with a block selected (`ItemService.SelectItem(Enum.ItemKind.Block)`) |
| Blink | ✓ | `PacketService.Block("move_player_pos", Outgoing)`, later `Unblock` |
| Baritone-style pathing | ✓ | The `pathing` addon: `Goto`, `GotoBlock`, `Mine`, `Follow`, `/goto` `/mine` `/follow` `/stop` |
| NoSlow | ✓ | `PlayerService.SetNoSlow(true)`: eating, bows, shields, soul sand, honey, cobwebs and berry bushes |
| Timer | ✓ | `PlayerService.SetTimer(2)`: your game ticks faster |
| Slippy | ✓ | `PlayerService.SetSlippy(0.98)` |
| BoatFly / EntitySpeed | ✓ | `PlayerService.GetVehicle()`, `SetVehicleVelocity(v)` (boats, horses, pigs, minecarts) |
| EntityControl | ✗ | Riding without a saddle needs server-side changes |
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
| Freecam / FreeLook | ✓ | `CameraService.SetFreecam(true, {Speed, Rotate, ScrollSpeed, ToggleOnDamage, ToggleOnDeath})`: you break, place and hit what the camera looks at (like Meteor). `SetFreecamPosition`, `SetFreelook` |
| NoRender | ✓ | `RenderService.SetNoRender({Fire=true, Water=true, Totem=true, Pumpkin=true, Vignette=true, Portal=true, Nausea=true})` |
| ItemPhysics | ✓ | `RenderService.SetItemPhysics(true)` |
| Chams | ~ | `entity:Glow(true, Color3)`: colored outlines through walls (not filled models) |
| WallHack | ✓ | `RenderService.SetXray(true, {transparency = 0.5})` |
| Far ESP | ✓ | `RenderService.GetBlocks(blocks)` and `RenderService.GetEntities()`: everything the game has loaded, nearest to the camera (also in freecam) |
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
| AirPlace | ✓ | `Blocks.PlaceBlock(pos)` or `block:Place({Airplace = true})` places in the air, with no neighbour |
| StashFinder | ✓ | `Blocks.FindBlocks("chest")` while walking, saved with `StorageService` |
| SpawnProofer / LiquidFiller | ✓ | Scan blocks (`block.State.level == "0"` is a source) and `Blocks.PlaceBlock()` |
| AutoFarm (addon) | ✓ | `block.State.age` (a string, e.g. `"7"`), `block:Break()`, then plant with `Blocks.PlaceBlock` |
| ChestStealer (addon) | ✓ | `InventoryService.GetContainerItems()` and `ShiftClickSlot` |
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
| AutoAcceptPack | ✓ | `GameService.OnResourcePackRequest` and `GameService.AcceptResourcePack()` |
| Swarm | ✓ | `SwarmService.Send(text)` and `SwarmService.OnMessage`: messages between all games started from this Luancher |
| Notebot | ✓ | `Blocks.FindBlocks("note_block")`, `block:Interact()` tunes, `block:PacketMineStart()` + `PacketMineAbort()` plays |
| BookBot | ✓ | `ItemService.WriteBook(pages, title?)` |
| DiscordPresence | ✓ | `DiscordPresenceService.SetPresence` |

## Biggest gaps (later)

1. **Filled-model Chams** (Chams are outlines for now).
2. **EntityControl** (riding without a saddle).
3. **Collisions / NoGhostBlocks**.
