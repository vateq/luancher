# Luancher Lua handbook

Minecraft 26.3 · Fabric · Lua 5.1.5

[First script](#learn-by-doing) · [Recipes](#quick-recipes) · [Patterns](#working-with-the-engine) · [Services](#services) · [Objects](#objects) · [Enums](#enums) · [Libraries](#libraries) · [Common errors](#common-errors) · [Troubleshooting](#troubleshooting)

## Engine rules

- In Scripts create `first.mlua` or `first.lua`. Join a Lua-enabled world and choose **Execute**. F9 or Console shows output and line numbers. Right Shift opens Scripts.
- `scripts/autorun/` runs once at startup. Wait for `Services.RunService.WorldJoined:Once(fn)` before reading the player. Clear ends these runs. VS Code `luancher.runOnSave` is separate and opt-in.
- Execute starts a run. Changes survive normal completion. An uncaught main error rolls back that run. Callback and spawn errors log and end just that call. F9 and Docs use shared console tasks. Catch errors with pcall. Clear restores reversible changes. End stops all runs. Messages, server actions and files persist. Use `Services.FileService` within `scripts/workspace`.
- Read world data through `Services.X`, compute decisions in Lua and use service actions or packets. Leave reusable logic in libraries. Do not emulate mouse or keyboard input. Legacy input bindings are included for compatibility.
- Case matters. Call `Services.PlayerService.GetPosition()`, read `block.Name`, call `block:Refresh()`. Local aliases are fine. No `game:GetService`, `Instance.new`, `task`, `goto`, `//` or `+=`.
- Outside a world `PlayerService.GetPosition()` returns nil, `EntityService.GetEntities()` an empty list and `ItemService.IsUsing()` false, 0. Check `Services.RunService.IsInGame()` before acting.
- Lists usually start at 1. Check nil targets. Refresh snapshots after waits. Yield in loops with `wait(seconds)` or `waitTicks(n)`. Budget 100 ms per resume, 64 MiB per script.
- Use documented names and Lua 5.1. Supply complete scripts. Explain required files, libraries, permissions and cleanup.

> **Server rules** — Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain explicit permission. Treat Java, other mods and unreviewed scripts as trusted code only after review.

## Quick recipes

Run one recipe at a time. Use Clear between experiments.

### Menu with two toggles

Turn on Show options to reveal a second switch. Enable it to print your position. Clear closes the menu.

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local function row(label, y)
  local toggle = create("Toggle", gui)
  toggle.Text = label
  toggle.Position = UDim2.fromOffset(16, y)
  toggle.Size = UDim2.fromOffset(170, 24)
  toggle.Toggled:Connect(function(on) print(label, on) end)
  return toggle
end
local details = row("Show options", 16)
local extra = row("Show coordinates", 44)
extra.Visible = details.Value
details.Toggled:Connect(function(on) extra.Visible = on end)
extra.Toggled:Connect(function(on)
  if on then print(Services.PlayerService.GetPosition()) end
end)
Services.CursorService.Unlock()
```

### Save a setting

Flip the switch, Clear and execute again. The saved value survives in scripts/workspace/docs-menu.json.

```lua
local files = Services.FileService
local settings = files.LoadConfig("docs-menu", { enabled = true })
local gui = Services.InstanceService.Create("LocalGui")
local toggle = Services.InstanceService.Create("Toggle", gui)
toggle.Text = "Remember this switch"
toggle.Size = UDim2.fromOffset(190, 24)
toggle.Value = settings.enabled == true
toggle.Toggled:Connect(function(on)
  settings.enabled = on
  files.SaveConfig("docs-menu", settings)
  print("Saved", on)
end)
Services.CursorService.Unlock()
```

### Coordinate HUD

Walk a few blocks. One label refreshes on Heartbeat until Clear.

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local label = create("TextLabel", gui)
label.Position = UDim2.fromOffset(12, 12)
label.Size = UDim2.fromOffset(220, 22)
local run = Services.RunService
run.Heartbeat:Connect(function()
  if not run.IsInGame() then label.Text = "Waiting for a world" return end
  local p = Services.PlayerService.GetBlockPosition()
  label.Text = string.format("X %d   Y %d   Z %d", p.X, p.Y, p.Z)
end)
```

### Watch a hotbar slot

Change the stack in player slot 1. The first snapshot is silent. The callback prints both states, including empty slots.

```lua
local inventory = Services.InventoryService
local function describe(item)
  if item.Empty then return "empty" end
  return item.Name .. " x" .. item.Count
end
inventory.OnSlotChanged:Connect(function(slot, before, after)
  if slot == 1 then print(describe(before), "->", describe(after)) end
end)
```

### React to chat

Count incoming lines containing hello, ignoring case. Printing locally avoids sending replies back into chat.

```lua
local seen = 0
Services.ChatService.MessageReceived:Connect(function(text)
  if string.find(string.lower(text), "hello", 1, true) then
    seen = seen + 1
    print("Greetings", seen, text)
  end
end)
```

### Cancel an attack

Try a normal hit in a private world. You can still see the local swing. Clear restores normal attacks.

```lua
-- Stop your hits. Clear removes the hook. Test in singleplayer.
hookfunction(Enum.Packet.Attack, function(packet)
  packet:Cancel()
end)
```

### Delay a swing with Send and Cancel buttons

Swing at empty air. Choose Send or Cancel. Use Clear to remove the buttons and discard a pending punch.

```lua
-- Singleplayer. Swing at empty air. Send releases the swing, Cancel discards it.
-- An attack is a separate packet. A released punch resets the server attack cooldown.
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local held
local function button(text, x, release)
  local b = create("TextButton", gui)
  b.Text = text
  b.Size = UDim2.fromOffset(84, 26)
  b.Position = UDim2.fromOffset(x, 16)
  b.MouseButton1Click:Connect(function()
    if not held then return end
    local p = held
    held = nil
    if release then print("Sent", p:Send()) else p:Cancel() print("Discarded") end
    Services.CursorService.Lock()
  end)
end
button("Send", 12, true)
button("Cancel", 102, false)
hookfunction(Enum.Packet.Punch, function(p)
  if held then p:Cancel() return end
  held = p:Hold()
  Services.RunService.Delay(0.05, function()
    if held then Services.CursorService.Unlock() end
  end)
end)
```

### Toggle a hook with a key

In a private world, G switches attack blocking off and on. F9 shows the current state.

```lua
-- Press G to pause and resume the hook.
local hook = hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)
Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function()
  hook:SetEnabled(not hook.Enabled)
  print("Stopping hits:", hook.Enabled, "stopped so far:", hook.Cancelled)
end })
```

### Highlight the target

Aim at a nearby entity before Execute. Its outline lasts three seconds.

```lua
local e = Services.EntityService.GetTarget()
if not e then print("Aim at an entity") return end
e:Highlight(Color3.fromRGB(255, 200, 0))
wait(3)
if e:Refresh() then e:Unhighlight() end
```

### Build and send a packet

In a private world, this selects the first hotbar slot with a packet built from its fields.

```lua
-- Build any packet from its fields, then send it. Slots start at 0 here. Test in a private world.
local packets = Services.PacketService
local packet = packets.Create("set_carried_item", { slot = 0 }, "out")
print(packet.Name, packet.Direction)
packets.Resend(packet)
Services.ItemService.SelectSlot(1) -- raw slot 0 is hotbar slot 1
```

### Animate a hat

Replace hat.glb with the path of your model in scripts/workspace. Switch to third person. The first clip plays, pauses and resets before cleanup.

```lua
-- Use an animated GLB and switch to third person.
local ok, model = pcall(Services.ModelService.Load, "hat.glb")
if not ok then warn(tostring(model)) return end
local ready, clips = pcall(function() return model:GetAnimations() end)
if not ready then warn(tostring(clips)) model:Unload() return end
local clip = clips[1]
if not clip then print("Static model") model:Unload() return end
local hat = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {})
print(clip.Name, clip.Duration)
model:PlayAnimation(clip.Name, true, 1)
wait(2)
model:SetAnimationSpeed(0)
wait(1)
model:StopAnimation()
wait(1)
hat:Remove()
model:Unload()
```

### Cancel a slow download

Start a binary GET to example.com. After two seconds cancel it if still pending. On success inspect up to 16 raw bytes.

```lua
local http = Services.HttpService
local request = http.Request({Url = "https://example.com/", Binary = true})
print("Initial state", request.Status)
local response = request:Poll()
if not response then
  wait(2)
  if not request:Poll() then request:Cancel() end
  response = request:Await()
end
if response.Cancelled then print("Cancelled") return end
if not response.Success then warn(response.StatusMessage) return end
local first = response:ReadBytes(1, 16)
print(response.Encoding, response.ByteLength, "Preview length", #first)
```

### Check an HTTP response

This sends one GET to example.com. On success it prints up to 80 characters. Check the status on failure. Never paste secrets into a shared script.

```lua
-- GET by default. Change the URL and method only for your own endpoint.
local http = Services.HttpService
local ok, r = pcall(http.RequestAsync, {
  Url = "https://example.com/", Method = "GET", Headers = { Accept = "text/html" }
})
if not ok then warn(tostring(r)) return end
if r.Success then print(r.Body:sub(1, 80)) else warn(r.StatusCode, r.StatusMessage) end
```

## Enums

Use `Enum.Type.Member`. Items have Name, Value and EnumType. Use `:GetEnumItems()` to list entries and `:FromValue(value)` on static enums or Enum.Packet. Registry contents depend on the running game.

- `Enum.KeyCode` — A=a, B=b, C=c, D=d, E=e, F=f, G=g, H=h, I=i, J=j, K=k, L=l, M=m, N=n, O=o, P=p, Q=q, R=r, S=s, T=t, U=u, V=v, W=w, X=x, Y=y, Z=z, Zero=0, KeypadZero=keypad.0, One=1, KeypadOne=keypad.1, Two=2, KeypadTwo=keypad.2, Three=3, KeypadThree=keypad.3, Four=4, KeypadFour=keypad.4, Five=5, KeypadFive=keypad.5, Six=6, KeypadSix=keypad.6, Seven=7, KeypadSeven=keypad.7, Eight=8, KeypadEight=keypad.8, Nine=9, KeypadNine=keypad.9, F1=f1, F2=f2, F3=f3, F4=f4, F5=f5, F6=f6, F7=f7, F8=f8, F9=f9, F10=f10, F11=f11, F12=f12, Space=space, Return=enter, Enter=enter, Tab=tab, Backspace=backspace, Escape=escape, LeftShift=left.shift, RightShift=right.shift, LeftControl=left.control, RightControl=right.control, LeftAlt=left.alt, RightAlt=right.alt, Up=up, Down=down, Left=left, Right=right, Insert=insert, Delete=delete, Home=home, End=end, PageUp=page.up, PageDown=page.down, CapsLock=caps.lock, Backquote=grave.accent, Minus=minus, Equals=equal, LeftBracket=left.bracket, RightBracket=right.bracket, BackSlash=backslash, Semicolon=semicolon, Quote=apostrophe, Comma=comma, Period=period, Slash=slash, MouseButton1=mouse1, MouseButton2=mouse2, MouseButton3=mouse3, MouseButton4=mouse4, MouseButton5=mouse5
- `Enum.Perspective` — FirstPerson=FIRST_PERSON, ThirdPersonBack=THIRD_PERSON_BACK, ThirdPersonFront=THIRD_PERSON_FRONT
- `Enum.BodyPart` — Head, Body, RightHand, LeftHand, RightLeg, LeftLeg, Back
- `Enum.Events` — Attack=attack, Break=break, Place=place, Interact=interact, InteractEntity=interact_entity, UseItem=use_item, Click=click, InventoryOpen=inventory_open, InventoryClose=inventory_close, InventoryClick=inventory_click, ScreenOpen=screen_open, Chat=chat, Command=command, ChatMessage=chat_message, Drop=drop, SlotChange=slot_change, SwapHands=swap_hands, Jump=jump, Sneak=sneak, Sprint=sprint, Damage=damage, Velocity=velocity, Explosion=explosion, Teleport=teleport, Death=death, Respawn=respawn
- `Enum.BindType` — Hold=hold, Toggle=toggle, Press=press, DoubleTap=double
- `Enum.UserInputType` — Keyboard=keyboard, MouseButton1=mouse1, MouseButton2=mouse2, MouseButton3=mouse3, MouseButton4=mouse4, MouseButton5=mouse5
- `Enum.VideoSettings` — MaxFps, RenderDistance, SimulationDistance, Fov, Brightness, GuiScale, VSync, Fullscreen, ViewBobbing, Particles, Clouds, EntityShadows, EntityDistance, AmbientOcclusion, BiomeBlend, Mipmaps, FovEffects, DistortionEffects, Perspective
- `Enum.AudioSettings` — Master=MasterVolume, Music=MusicVolume, Blocks=BlocksVolume, Hostile=HostileVolume, Players=PlayersVolume, Ambient=AmbientVolume, Weather=WeatherVolume
- `Enum.ControlSettings` — Sensitivity, InvertMouseY, AutoJump, ToggleSprint, ToggleCrouch
- `Enum.ChatSettings` — Scale=ChatScale, Opacity=ChatOpacity, Width=ChatWidth
- `Enum.Particles` — All=ALL, Decreased=DECREASED, Minimal=MINIMAL
- `Enum.Clouds` — Off=OFF, Fast=FAST, Fancy=FANCY
- `Enum.ClickType` — Pickup=pickup, QuickMove=quick_move, Swap=swap, Clone=clone, Throw=throw, QuickCraft=quick_craft, PickupAll=pickup_all
- `Enum.ItemKind` — Bow=bow, Crossbow=crossbow, Trident=trident, Spear=spear, FishingRod=rod, Throwable=throwable, Food=food, Drink=drink, Melee=melee, Axe=axe, Tool=tool, Shield=shield, Block=block, Other=other
- `Enum.EasingStyle` — Linear, Quad, Cubic, Quart, Sine, Exponential, Back, Bounce, Elastic
- `Enum.EasingDirection` — In, Out, InOut
- `Enum.TextXAlignment` — Left=left, Center=center, Right=right
- `Enum.TextYAlignment` — Top=top, Center=center, Bottom=bottom
- `Enum.FillDirection` — Vertical=vertical, Horizontal=horizontal
- `Enum.DataType` — Hitbox=hitbox, Glow=glow, Highlight=highlight, Billboard=billboard, All=all
- `Enum.Packet` — Live protocol registry. Inspect PacketId, Class, Type (in, out, both) and Phase.
- `Enum.PacketDirection` — Outgoing=out, Incoming=in
- `Enum.ShowOn` — Game=game, MainMenu=mainmenu, Multiplayer=multiplayer, Everywhere=everywhere, Hud=hud, Inventory=inventory, Chat=chat, Pause=pause
- `Enum.SpeedMode` — Attribute=attribute, Velocity=velocity, CFrame=cframe, Effect=effect, Strafe=strafe
- `Enum.FlyMode` — Creative=creative, Velocity=velocity, CFrame=cframe, Glide=glide, Jetpack=jetpack
- `Enum.Gamemode` — Survival=survival, Creative=creative, Adventure=adventure, Spectator=spectator
- `Enum.EntityType` — Player, Monster, Animal, Item, Experience, Projectile, Vehicle, Other
- `Enum.Items` — See the registry index below. Use the live list for modded content.
- `Enum.Blocks` — See the registry index below. Use the live list for modded content.
- `Enum.Entities` — See the registry index below. Use the live list for modded content.
- `Enum.InventoryClickType` — M1=pickup:0, M2=pickup:1, ShiftM1=quick_move:0, ShiftM2=quick_move:1, Middle=clone:2, Drop=throw:0, DropAll=throw:1, DoubleClick=pickup_all:0, Key1=swap:0, Key2=swap:1, Key3=swap:2, Key4=swap:3, Key5=swap:4, Key6=swap:5, Key7=swap:6, Key8=swap:7, Key9=swap:8, Offhand=swap:40
- `Enum.Effects` — See the registry index below. Use the live list for modded content.
- `Enum.Sounds` — Live sound registry. Enumerate at runtime or pass an ID such as minecraft:ui.button.click to SoundService.Play.

```lua
for _, entry in ipairs(Enum.Packet:GetEnumItems()) do
  if entry.Type == "out" then print(entry.Name, entry.PacketId) break end
end
```

### Packet names

All packets of Minecraft 26.3. `attack` is the hit that deals damage, `punch` only the arm swing. Never guess a name.

- "out": accept_code_of_conduct accept_teleportation attack block_entity_tag_query bundle_item_selected change_difficulty change_game_mode chat chat_ack chat_command chat_command_signed chat_session_update chunk_batch_received client_command client_information client_tick_end command_suggestion configuration_acknowledged container_button_click container_click container_close container_slot_state_changed cookie_response custom_click_action custom_payload custom_query_answer debug_subscription_request edit_book entity_tag_query finish_configuration hello intention interact jigsaw_generate keep_alive key lock_difficulty login_acknowledged move_player_pos move_player_pos_rot move_player_rot move_player_status_only move_vehicle paddle_boat pick_item_from_block pick_item_from_entity ping_request place_recipe player_abilities player_action player_command player_input player_loaded pong punch recipe_book_change_settings recipe_book_seen_recipe rename_item resource_pack seen_advancements select_known_packs select_trade set_beacon set_carried_item set_command_block set_command_minecart set_creative_mode_slot set_game_rule set_jigsaw_block set_structure_block set_test_block sign_update spectator_action status_request teleport_to_entity test_instance_block_action use_item use_item_on
- "in": add_entity add_transient_block animate award_stats block_changed_ack block_destruction block_entity_data block_event block_update boss_event bundle bundle_delimiter change_difficulty chunk_batch_finished chunk_batch_start chunks_biomes clear_dialog clear_titles code_of_conduct command_suggestions commands container_close container_set_content container_set_data container_set_slot cookie_request cooldown custom_chat_completions custom_payload custom_query custom_report_details damage_event debug/block_value debug/chunk_value debug/entity_value debug/event debug_sample delete_chat disconnect disguised_chat entity_event entity_position_sync explode finish_configuration forget_level_chunk game_event game_rule_values game_test_highlight_pos hello hurt_animation initialize_border keep_alive level_chunk_with_light level_event level_particles light_update login login_compression login_disconnect login_finished low_disk_space_warning map_item_data merchant_offers mount_screen_open move_entity_pos move_entity_pos_rot move_entity_rot move_minecart_along_track move_vehicle open_book open_screen open_sign_editor ping place_ghost_recipe player_abilities player_chat player_combat_end player_combat_enter player_combat_kill player_info_remove player_info_update player_look_at player_position player_rotation pong_response post_effects projectile_power recipe_book_add recipe_book_remove recipe_book_settings registry_data remove_entities remove_mob_effect reset_chat reset_score resource_pack_pop resource_pack_push respawn rotate_head section_blocks_update select_advancements_tab select_known_packs server_data server_links set_action_bar_text set_border_center set_border_lerp_size set_border_size set_border_warning_delay set_border_warning_distance set_camera set_chunk_cache_center set_chunk_cache_radius set_cursor_item set_default_spawn_position set_display_objective set_entity_data set_entity_link set_entity_motion set_equipment set_experience set_health set_held_slot set_objective set_passengers set_player_inventory set_player_team set_score set_simulation_distance set_subtitle_text set_time set_title_text set_titles_animation show_dialog sound sound_entity start_configuration status_response stop_sound store_cookie swing_animation system_chat tab_list tag_query take_item_entity teleport_entity test_instance_block_status ticking_state ticking_step transfer update_advancements update_attributes update_enabled_features update_mob_effect update_recipes update_tags waypoint

### Registry index

Bundled Minecraft 26.3 names. Append one name to the prefix, for example `Enum.Items.Diamond_Sword`. The lowercase form with namespace is `minecraft:diamond_sword`. In this index only, choose one alternative per brace group. `Oak_{Door,Sign}` lists Oak_Door and Oak_Sign. Omit braces in enum names.

#### Enum.Items and Enum.Blocks

```text
Acacia_Sign Air Allium Amethyst_Block Amethyst_Cluster Ancient_Debris Andesite Anvil Azalea
Azure_Bluet Bamboo Bamboo_Block Bamboo_Mosaic Bamboo_Sign Banner Barrel Barrier Basalt Beacon Bed
Bedrock Bee_Nest Beehive Bell Big_Dripleaf Birch_Sign Blackstone Blast_Furnace Blue_Ice Blue_Orchid
Bone_Block Bookshelf Brewing_Stand Bricks Budding_Amethyst Bush Cactus Cactus_Flower Cake Calcite
Calibrated_Sculk_Sensor Campfire Candle Carpet Carved_Pumpkin Cauldron Cherry_Sign Chest Chipped_Anvil
Chiseled_Bookshelf Chiseled_Copper Chiseled_Quartz_Block Chorus_Flower Chorus_Plant Cinnabar Clay
Coal_Block Coarse_Dirt Cobblestone Cobweb Command_Block Comparator Composter Concrete Concrete_Powder
Conduit Copper_Block Copper_{Bulb,Golem_Statue,Grate} Cornflower Cracked_Deepslate_Tiles Crafter
Creaking_Heart Crimson_Sign Crying_Obsidian Cut_Copper Damaged_Anvil Dandelion Dark_Oak_Sign
Dark_Prismarine Daylight_Detector Decorated_Pot Deepslate Deepslate_Tiles Diamond_Block Diorite Dirt
Dirt_Path Dispenser Dragon_Egg Dried_Ghast Dried_Kelp_Block Dripstone_Block Dropper Dyed_Candle
Dyed_Shulker_Box Emerald_Block End_Portal_Frame End_Rod Farmland Fern Flower_Pot Flowering_Azalea
Frogspawn Furnace Glass Glass_Pane Glow_Lichen Glowstone Gold_Block Golden_Dandelion Granite
Grass_Block Gravel Grindstone Hay_Block Heavy_Core Honey_Block Honeycomb_Block Hopper Ice Iron_Block
Jigsaw Jukebox Jungle_Sign Kelp Ladder Lantern Lapis_Block Large_Fern Leaf_Litter Lectern Lever Light
Lightning_Rod Lilac Lily_Of_The_Valley Lily_Pad Lodestone Loom Magma_Block Mangrove_Propagule
Mangrove_Sign Melon Moss_Block Moss_Carpet Mud Mycelium Nether_Sprouts Nether_Wart Netherite_Block
Netherrack Note_Block Oak_Sign Observer Obsidian Oxeye_Daisy Packed_Ice Packed_Mud Pale_Oak_Sign
Pale_{Hanging_Moss,Moss_Block,Moss_Carpet} Peony Pink_Petals Piston Pitcher_Plant Podzol
Pointed_Dripstone Polished_Andesite Polished_Basalt Polished_Diorite Polished_Granite Poplar_Sign
Poppy Prismarine Pumpkin Purpur_Block Purpur_Pillar Quartz_Block Quartz_Pillar Rail Raw_Copper_Block
Raw_Gold_Block Raw_Iron_Block Red_Shrub Redstone_Block Redstone_Lamp Repeater Resin_Block Resin_Clump
Respawn_Anchor Rooted_Dirt Sand Sandstone Scaffolding Sculk Sculk_Sensor
Sculk_{Catalyst,Shrieker,Vein} Sea_Pickle Seagrass Short_Grass Shroomlight Shulker_Box Skeleton_Skull
Slime_Block Small_Dripleaf Smoker Smooth_Basalt Smooth_Quartz Sniffer_Egg Snow Snow_Block
Soul_Campfire Soul_Soil Spawner Sponge Spore_Blossom Spruce_Sign Stained_Glass Stained_Glass_Pane
Sticky_Piston Stone Stonecutter Straw_Bed Stripped_Bamboo_Block Structure_Block Structure_Void
Sugar_Cane Sulfur Sulfur_Spike Sunflower Suspicious_Gravel Tall_Grass Target Terracotta Test_Block
Test_Instance_Block Tinted_Glass Tnt Torch Torchflower Trial_Spawner Tripwire_Hook Tuff Turtle_Egg
Twisting_Vines Vault Vine Warped_Sign Weeping_Vines Wet_Sponge Wheat Wildflowers Wither_Rose
Wither_Skeleton_Skull Wool
{Acacia,Andesite,Bamboo_Mosaic,Bamboo,Birch,Blackstone,Brick,Cherry,Cinnabar_Brick,Cinnabar,
Cobbled_Deepslate,Cobblestone,Concrete,Crimson,Cut_Copper,Cut_Red_Sandstone,Dark_Oak,Dark_Prismarine,
Deepslate_Brick,Deepslate_Tile,Diorite,End_Stone_Brick,Granite,Jungle,Mangrove,Mossy_Cobblestone,
Mossy_Stone_Brick,Mud_Brick,Nether_Brick,Oak,Pale_Oak,Petrified_Oak,Polished_Andesite,
Polished_Blackstone_Brick,Polished_Blackstone,Polished_Cinnabar,Polished_Deepslate,Polished_Diorite,
Polished_Granite,Polished_Sulfur,Polished_Tuff,Poplar,Prismarine_Brick,Prismarine,Purpur,Quartz,
Red_Nether_Brick,Red_Sandstone,Resin_Brick,Sandstone,Smooth_Quartz,Smooth_Red_Sandstone,
Smooth_Sandstone,Smooth_Stone,Spruce,Stone_Brick,Stone,Sulfur_Brick,Sulfur,Tuff_Brick,Tuff,Warped,
Wool}_Slab
{Acacia,Andesite,Bamboo_Mosaic,Bamboo,Birch,Blackstone,Brick,Cherry,Cinnabar_Brick,Cinnabar,
Cobbled_Deepslate,Cobblestone,Concrete,Crimson,Cut_Copper,Dark_Oak,Dark_Prismarine,Deepslate_Brick,
Deepslate_Tile,Diorite,End_Stone_Brick,Granite,Jungle,Mangrove,Mossy_Cobblestone,Mossy_Stone_Brick,
Mud_Brick,Nether_Brick,Oak,Pale_Oak,Polished_Andesite,Polished_Blackstone_Brick,Polished_Blackstone,
Polished_Cinnabar,Polished_Deepslate,Polished_Diorite,Polished_Granite,Polished_Sulfur,Polished_Tuff,
Poplar,Prismarine_Brick,Prismarine,Purpur,Quartz,Red_Nether_Brick,Red_Sandstone,Resin_Brick,Sandstone,
Smooth_Quartz,Smooth_Red_Sandstone,Smooth_Sandstone,Spruce,Stone_Brick,Stone,Sulfur_Brick,Sulfur,
Tuff_Brick,Tuff,Warped,Wool}_Stairs
{Acacia,Azalea,Birch,Cherry,Dark_Oak,Flowering_Azalea,Jungle,Mangrove,Oak,Orange_Poplar,Pale_Oak,
Red_Poplar,Spruce,Yellow_Poplar}_Leaves
{Acacia,Bamboo,Birch,Cherry,Copper,Crimson,Dark_Oak,Iron,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce,
Warped}_{Door,Trapdoor}
{Acacia,Bamboo,Birch,Cherry,Crimson,Dark_Oak,Heavy_Weighted,Jungle,Light_Weighted,Mangrove,Oak,
Pale_Oak,Polished_Blackstone,Poplar,Spruce,Stone,Warped}_Pressure_Plate
{Acacia,Bamboo,Birch,Cherry,Crimson,Dark_Oak,Jungle,Mangrove,Nether_Brick,Oak,Pale_Oak,Poplar,Spruce,
Warped}_Fence
{Acacia,Bamboo,Birch,Cherry,Crimson,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Polished_Blackstone,Poplar,
Spruce,Stone,Warped}_Button
{Acacia,Bamboo,Birch,Cherry,Crimson,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce,
Warped}_{Fence_Gate,Hanging_Sign,Planks,Shelf}
{Acacia,Birch,Cherry,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce,Stripped_Acacia,
Stripped_Birch,Stripped_Cherry,Stripped_Dark_Oak,Stripped_Jungle,Stripped_Mangrove,Stripped_Oak,
Stripped_Pale_Oak,Stripped_Poplar,Stripped_Spruce}_{Log,Wood}
{Acacia,Birch,Cherry,Dark_Oak,Jungle,Oak,Pale_Oak,Poplar,Spruce}_Sapling
{Activator,Detector,Powered}_Rail
{Andesite,Blackstone,Brick,Cinnabar_Brick,Cinnabar,Cobbled_Deepslate,Cobblestone,Deepslate_Brick,
Deepslate_Tile,Diorite,End_Stone_Brick,Granite,Mossy_Cobblestone,Mossy_Stone_Brick,Mud_Brick,
Nether_Brick,Polished_Blackstone_Brick,Polished_Blackstone,Polished_Cinnabar,Polished_Deepslate,
Polished_Sulfur,Polished_Tuff,Prismarine,Red_Nether_Brick,Red_Sandstone,Resin_Brick,Sandstone,
Stone_Brick,Sulfur_Brick,Sulfur,Tuff_Brick,Tuff}_Wall
{Brain,Bubble,Dead_Brain,Dead_Bubble,Dead_Fire,Dead_Horn,Dead_Tube,Fire,Horn,Tube}_{Coral,Coral_Block,
Coral_Fan} {Brown,Red,Shelf}_Mushroom {Brown,Red}_Mushroom_Block
{Cartography,Crafting,Enchanting,Fletching,Smithing}_Table {Chain,Repeating}_Command_Block
{Chiseled,Cobbled,Infested,Polished,Reinforced}_Deepslate {Chiseled,Polished,Potent}_Sulfur
{Chiseled,Polished}_{Cinnabar,Tuff}
{Chiseled_Nether,Chiseled_Resin,Chiseled_Stone,Chiseled_Tuff,Cinnabar,Cracked_Deepslate,
Cracked_Nether,Cracked_Polished_Blackstone,Cracked_Stone,Deepslate,End_Stone,Infested_Chiseled_Stone,
Infested_Cracked_Stone,Infested_Mossy_Stone,Infested_Stone,Mossy_Stone,Mud,Nether,Polished_Blackstone,
Prismarine,Quartz,Red_Nether,Resin,Stone,Sulfur,Tuff}_Bricks
{Chiseled_Polished,Gilded,Polished}_Blackstone
{Chiseled_Red,Chiseled,Cut_Red,Cut,Red,Smooth_Red,Smooth}_Sandstone {Closed,Open}_Eyeblossom
{Coal,Copper,Deepslate_Coal,Deepslate_Copper,Deepslate_Diamond,Deepslate_Emerald,Deepslate_Gold,
Deepslate_Iron,Deepslate_Lapis,Deepslate_Redstone,Diamond,Emerald,Gold,Iron,Lapis,Nether_Gold,
Nether_Quartz,Redstone}_Ore {Copper,Ender,Trapped}_Chest {Copper,Iron}_{Bars,Chain}
{Copper,Jack_O,Sea,Soul}_Lantern {Copper,Redstone,Soul}_Torch
{Creeper,Dragon,Piglin,Player,Zombie}_Head {Crimson,Hanging,Mangrove,Muddy_Mangrove,Warped}_Roots
{Crimson,Mushroom,Stripped_Crimson,Stripped_Warped,Warped}_Stem
{Crimson,Stripped_Crimson,Stripped_Warped,Warped}_Hyphae {Crimson,Warped}_{Fungus,Nylium}
{Dead,Firefly,Rose}_Bush {Dyed,Glazed}_Terracotta {End,Infested,Smooth}_Stone
{Infested,Mossy}_Cobblestone {Large,Medium,Small}_Amethyst_Bud {Nether,Warped}_Wart_Block
{Ochre,Pearlescent,Verdant}_Froglight {Orange,Pink,Red,White}_Tulip {Red,Soul,Suspicious}_Sand
```

#### Enum.Entities

```text
Acacia_Boat Allay Area_Effect_Cloud Armadillo Armor_Stand Arrow Axolotl Bamboo_Chest_Raft Bamboo_Raft
Bat Bee Birch_Boat Blaze Bogged Breeze Breeze_Wind_Charge Camel Camel_Husk Cat Cave_Spider Cherry_Boat
Chicken Cod Cow Creaking Creeper Cushion Dark_Oak_Boat Dolphin Donkey Dragon_Fireball Drowned Egg
Elder_Guardian End_Crystal Ender_Dragon Ender_Pearl Enderman Endermite Evoker Evoker_Fangs
Experience_{Bottle,Orb} Eye_Of_Ender Falling_Block Fireball Firework_Rocket Fishing_Bobber Fox Frog
Ghast Giant Glow_Item_Frame Glow_Squid Goat Guardian Happy_Ghast Hoglin Horse Husk Illusioner
Interaction Item Item_Frame Jungle_Boat Leash_Knot Lightning_Bolt Lingering_Potion Llama Llama_Spit
Magma_Cube Mangrove_Boat Mannequin Marker Minecart Mooshroom Mule Nautilus Oak_Boat Ocelot
Ominous_Item_Spawner Painting Pale_Oak_Boat Panda Parched Parrot Phantom Pig Piglin Piglin_Brute
Pillager Player Polar_Bear Poplar_Boat Pufferfish Rabbit Ravager Salmon Sheep Shulker Shulker_Bullet
Silverfish Skeleton Skeleton_Horse Slime Small_Fireball Sniffer Snowball Spectral_Arrow Spider
Splash_Potion Spruce_Boat Squid Stray Strider Sulfur_Cube Tadpole Tnt Trader_Llama Trident
Tropical_Fish Turtle Vex Villager Vindicator Wandering_Trader Warden Wind_Charge Witch Wither
Wither_Skeleton Wither_Skull Wolf Zoglin Zombie Zombie_Horse Zombie_Nautilus Zombie_Villager
Zombified_Piglin {Acacia,Birch,Cherry,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce}_Chest_Boat
{Block,Item,Text}_Display {Chest,Command_Block,Furnace,Hopper,Spawner,Tnt}_Minecart
{Copper,Iron,Snow}_Golem
```

#### Enum.Items

```text
Acacia_Boat Apple Armadillo_Scute Armor_Stand Arrow Baked_Potato Bamboo_Chest_Raft Bamboo_Raft Beef
Beetroot Beetroot_Soup Birch_Boat Blaze_Powder Blaze_Rod Blue_Egg Bone Bone_Meal Book Bow Bowl Bread
Breeze_Rod Brick Brown_Egg Brush Bucket Bundle Carrot Charcoal Cherry_Boat Chicken Chorus_Fruit
Clay_Ball Clock Coal Cocoa_Beans Cod Compass Cooked_Chicken
Cooked_{Beef,Cod,Mutton,Porkchop,Rabbit,Salmon} Cookie Crossbow Cushion Cut_Standstone_Slab
Dark_Oak_Boat Diamond Disc_Fragment_5 Dragon_Breath Dried_Kelp Dry_Short_Grass Dry_Tall_Grass Dye
Dyed_Bundle Egg Elytra Emerald Enchanted_Golden_Apple End_Crystal Ender_Eye Ender_Pearl Feather
Fermented_Spider_Eye Fire_Charge Firework_Rocket Firework_Star Fishing_Rod Flint Flint_And_Steel
Ghast_Tear Glistering_Melon_Slice Glow_Berries Glow_Ink_Sac Glow_Item_Frame Glowstone_Dust Goat_Horn
Golden_Apple Golden_Carrot Gunpowder Harness Heart_Of_The_Sea Honeycomb Ink_Sac Item_Frame Jungle_Boat
Lapis_Lazuli Lead Leather Lingering_Potion Mace Magma_Cream Mangrove_Boat Map Melon_Slice Minecart
Music_Disc_5
Music_Disc_{11,13,Blocks,Bounce,Cat,Chirp,Creator,Creator_Music_Box,Far,Lava_Chicken,Mall,Mellohi,
Otherside,Pigstep,Precipice,Relic,Stal,Strad,Tears,Wait,Ward} Mutton Name_Tag Nautilus_Shell
Nether_Brick Nether_Star Netherite_{Scrap,Upgrade_Smithing_Template} Oak_Boat Ominous_Trial_Key
Painting Pale_Oak_Boat Paper Phantom_Membrane Pitcher_Pod Poisonous_Potato Poplar_Boat
Popped_Chorus_Fruit Porkchop Potato Potion Prismarine_Crystals Pufferfish Pumpkin_Pie Quartz Rabbit
Rabbit_Foot Rabbit_Hide Raw_Copper Raw_Gold Raw_Iron Recovery_Compass Redstone Resin_Brick
Rotten_Flesh Saddle Salmon Shears Shield Shulker_Shell Slime_Ball Snowball Spectral_Arrow Spider_Eye
Splash_Potion Spruce_Boat Spyglass Stick String Sugar Sweet_Berries Tipped_Arrow Totem_Of_Undying
Trial_Key Trident Tropical_Fish Turtle_Scute Wind_Charge
{Abandoned_Camp,Buried_Ancient_City,Buried_Mineshaft,Buried_Treasure,Buried_Trial_Chambers,
Desert_Pyramid,Desert_Village,Filled,Jungle_Pyramid,Ocean_Monument,Plains_Village,Savanna_Village,
Snowy_Village,Swamp_Hut,Taiga_Village,Warm_Ocean_Ruins,Woodland_Mansion}_Map
{Acacia,Birch,Cherry,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce}_Chest_Boat
{Allay,Armadillo,Axolotl,Bat,Bee,Blaze,Bogged,Breeze,Camel_Husk,Camel,Cat,Cave_Spider,Chicken,Cod,
Copper_Golem,Cow,Creaking,Creeper,Dolphin,Donkey,Drowned,Elder_Guardian,Ender_Dragon,Enderman,
Endermite,Evoker,Fox,Frog,Ghast,Glow_Squid,Goat,Guardian,Happy_Ghast,Hoglin,Horse,Husk,Iron_Golem,
Llama,Magma_Cube,Mooshroom,Mule,Nautilus,Ocelot,Panda,Parched,Parrot,Phantom,Pig,Piglin_Brute,Piglin,
Pillager,Polar_Bear,Pufferfish,Rabbit,Ravager,Salmon,Sheep,Shulker,Silverfish,Skeleton_Horse,Skeleton,
Slime,Sniffer,Snow_Golem,Spider,Squid,Stray,Strider,Sulfur_Cube,Tadpole,Trader_Llama,Tropical_Fish,
Turtle,Vex,Villager,Vindicator,Wandering_Trader,Warden,Witch,Wither_Skeleton,Wither,Wolf,Zoglin,
Zombie_Horse,Zombie_Nautilus,Zombie,Zombie_Villager,Zombified_Piglin}_Spawn_Egg
{Amethyst,Echo,Prismarine}_Shard
{Angler,Archer,Arms_Up,Blade,Brewer,Burn,Danger,Explorer,Flow,Friend,Guster,Heart,Heartbreak,Howl,
Miner,Mourner,Plenty,Prize,Scrape,Sheaf,Shelter,Skull,Snort}_Pottery_Sherd
{Axolotl,Cod,Lava,Milk,Powder_Snow,Pufferfish,Salmon,Sulfur_Cube,Tadpole,Tropical_Fish,Water}_Bucket
{Beetroot,Melon,Pumpkin,Torchflower,Wheat}_Seeds
{Bolt,Coast,Dune,Eye,Flow,Host,Raiser,Rib,Sentry,Shaper,Silence,Snout,Spire,Tide,Vex,Ward,Wayfinder,
Wild}_Armor_Trim_Smithing_Template
{Bordure_Indented,Creeper,Field_Masoned,Flow,Flower,Globe,Guster,Mojang,Piglin,Skull}_Banner_Pattern
{Carrot_On_A,Debug,Warped_Fungus_On_A}_Stick
{Chainmail,Copper,Diamond,Golden,Iron,Leather,Netherite,Turtle}_Helmet
{Chainmail,Copper,Diamond,Golden,Iron,Leather,Netherite}_{Boots,Chestplate,Leggings}
{Chest,Command_Block,Furnace,Hopper,Tnt}_Minecart
{Copper,Diamond,Golden,Iron,Netherite,Stone,Wooden}_{Axe,Hoe,Pickaxe,Shovel,Spear,Sword}
{Copper,Gold,Iron,Netherite}_Ingot {Copper,Gold,Iron}_Nugget
{Copper_Horse,Copper_Nautilus,Diamond_Horse,Diamond_Nautilus,Golden_Horse,Golden_Nautilus,Iron_Horse,
Iron_Nautilus,Leather_Horse,Netherite_Horse,Netherite_Nautilus,Wolf}_Armor
{Enchanted,Knowledge,Writable,Written}_Book {Experience,Glass,Honey,Ominous}_Bottle
{Mushroom,Rabbit,Suspicious}_Stew
```

#### Enum.Blocks

```text
Bamboo_Sapling Beetroots Bubble_Column Candle_Cake Carrots Cave_Air Cave_Vines Cocoa
Cut_Sandstone_Slab Dyed_Candle_Cake End_Gateway End_Portal Fire Frosted_Ice Kelp_Plant Lava
Moving_Piston Nether_Portal Piston_Head Pitcher_Crop Potatoes Potted_Azalea Potted_Dandelion
Potted_Oak_Sapling
Potted_{Acacia_Sapling,Allium,Azure_Bluet,Bamboo,Birch_Sapling,Blue_Orchid,Brown_Mushroom,Cactus,
Cherry_Sapling,Closed_Eyeblossom,Cornflower,Crimson_Fungus,Crimson_Roots,Dark_Oak_Sapling,Dead_Bush,
Fern,Flowering_Azalea,Golden_Dandelion,Jungle_Sapling,Lily_Of_The_Valley,Mangrove_Propagule,
Open_Eyeblossom,Orange_Tulip,Oxeye_Daisy,Pale_Oak_Sapling,Pink_Tulip,Poplar_Sapling,Poppy,
Red_Mushroom,Red_Tulip,Spruce_Sapling,Torchflower,Warped_Fungus,Warped_Roots,White_Tulip,Wither_Rose}
Powder_Snow Redstone_Wire Soul_Fire Sweet_Berry_Bush Tall_Seagrass Torchflower_Crop Tripwire Void_Air
Wall_Banner Wall_Torch Water
{Acacia,Bamboo,Birch,Cherry,Crimson,Dark_Oak,Jungle,Mangrove,Oak,Pale_Oak,Poplar,Spruce,
Warped}_{Wall_Hanging_Sign,Wall_Sign}
{Attached_Melon,Attached_Pumpkin,Big_Dripleaf,Melon,Pumpkin}_Stem
{Brain,Bubble,Dead_Brain,Dead_Bubble,Dead_Fire,Dead_Horn,Dead_Tube,Fire,Horn,Tube}_Coral_Wall_Fan
{Cave,Twisting,Weeping}_Vines_Plant {Copper,Redstone,Soul}_Wall_Torch
{Creeper,Dragon,Piglin,Player,Zombie}_Wall_Head {Lava,Powder_Snow,Water}_Cauldron
{Short,Tall}_Dry_Grass {Skeleton,Wither_Skeleton}_Wall_Skull
```

#### Enum.Effects

```text
Absorption Blindness Breath_Of_The_Nautilus Conduit_Power Darkness Dolphins_Grace Fire_Resistance
Glowing Haste Health_Boost Hero_Of_The_Village Hunger Infested Instant_Damage Instant_Health
Invisibility Jump_Boost Levitation Luck Mining_Fatigue Nausea Night_Vision Oozing Poison Regeneration
Resistance Saturation Slow_Falling Slowness Speed Strength Unluck Water_Breathing Weakness Weaving
Wind_Charged Wither {Bad,Raid,Trial}_Omen
```

## Learn by doing

Run one step, check the result, try the edit and Clear.

### 1. What is a script?

A script is a list of instructions. Lua reads them from top to bottom. In Docs, choose Execute. Each print shows the text between quotes. Press F9 in the game to read it. Use Clear before the next example.

```lua
print("Hello!")
print("Ready")
```

You see Hello! then Ready. After your edit the second line says Hello, Alex! Keep both quotes around the greeting.

**Try** Greet Alex on the second line.

`print("Ready")` → `print("Hello, Alex!")`

### 2. Give a value a name

Here local gives a number a name. The = sign saves the number on the right under the name on the left. Line two adds 3 to score.

```lua
local score = 2
score = score + 3
print("Score", score)
```

You see Score 5. After your edit, expect Score 10. Quotes around score turn it into text.

**Try** Start at 2 and finish at 10.

`score = score + 3` → `score = score + 8`

### 3. Make a choice

Here if asks whether path equals "" (empty text). If yes, Lua runs the line after then. If no, it runs the line after else. end finishes the choice.

```lua
local path = ""
if path == "" then
  print("Choose a file")
else
  print(path)
end
```

You see Choose a file. After your edit you see hat.glb. Use == to compare, = to save.

**Try** Set path to "hat.glb".

`local path = ""` → `local path = "hat.glb"`

### 4. Reuse an instruction

A function is a set of instructions you can reuse. Here greet takes a name. The last line runs it. Two dots join the words.

```lua
local function greet(name)
  print("Hello " .. name)
end
greet("Alex")
```

You see Hello Alex, then Hello Sam on the next run. One dot cannot join text.

**Try** Greet Sam on the last line.

`greet("Alex")` → `greet("Sam")`

### 5. Read your position

Dots choose a service and function. () calls it. The result is a snapshot in blocks. Y is height. Outside a world nil means no value.

```lua
local pos = Services.PlayerService.GetPosition()
if pos then print(pos) else print("Join a world first") end
```

**Try** Show only your height.

`print(pos)` → `print(pos.Y)`

### 6. Measure a distance

Subtract points to get a displacement. A colon calls a method. Both lengths are 5 blocks for a change of 3 along X and 4 along Y.

```lua
local a = Vector3.new(1, 2, 3)
local b = Vector3.new(4, 6, 3)
print(a + b, (b - a).Magnitude, a:DistanceTo(b))
```

**Try** Keep the first point and make the distance exactly 3.

`Vector3.new(4, 6, 3)` → `Vector3.new(4, 2, 3)`

### 7. Inspect the ground

Stand on stone. Y minus one finds the block underfoot. Missing p skips the lookup. return exits early. %d prints integers and %s text.

```lua
-- The block you stand in (whole numbers) and the block under your feet.
local p = Services.PlayerService.GetBlockPosition()
local below = p and Services.Blocks.GetBlock(p.X, p.Y - 1, p.Z)
if not below then print("No block data") return end
print(("You stand at %d %d %d on %s"):format(p.X, p.Y, p.Z, below.Name))
```

**Try** Inspect the space at your feet instead.

`p.Y - 1` → `p.Y`

### 8. Listen for an event

Connect registers a callback. FireEvent passes it data. Expect low health and 4. Real health stays unchanged. Disconnect prevents duplicate prints.

```lua
local E = Services.EventService
local listener = E.Connect("LowHealth", function(hp, event) print("low health:", hp) end)
E.FireEvent(E.CreateEvent("LowHealth", 4))
listener:Disconnect()
```

**Try** Send 7 as the health value.

`CreateEvent("LowHealth", 4)` → `CreateEvent("LowHealth", 7)`

### 9. Stop a packet

Hit a mob in singleplayer. The hook stops the hit, so it takes no damage. Without Cancel the packet goes on. Unhook removes the hook after ten seconds.

```lua
-- Stop your hits for ten seconds. The mob takes no damage. Test in singleplayer.
local hook = hookfunction(Enum.Packet.Attack, function(packet)
  packet:Cancel()
end)
wait(10)
hook:Unhook()
```

**Try** Send each hit half a second later instead.

`packet:Cancel()` → `packet:Delay(0.5)`

### 10. Build a button

Put a button under LocalGui. Pixel offsets go right and down. Unlock frees the cursor. Activated remembers count. Click twice for Count: 2. Clear removes it.

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local button = create("TextButton", gui)
button.Size = UDim2.fromOffset(150, 24)
button.Position = UDim2.fromOffset(20, 20)
button.Text = "Count: 0"
local count = 0
button.Activated:Connect(function()
  count = count + 1
  button.Text = "Count: " .. count
  print(count)
end)
Services.CursorService.Unlock()
```

**Try** Count in steps of five.

`count = count + 1` → `count = count + 5`

### 11. Make a settings window

Toggle the label showing your starting height. Toggled supplies true or false. SaveConfig writes scripts/workspace/docs-window.json. The file survives Clear.

```lua
local create = Services.InstanceService.Create
local files = Services.FileService
local config = files.LoadConfig("docs-window", {show = true})
local gui = create("LocalGui")
local window = create("Frame", gui)
window.Size = UDim2.fromOffset(210, 76)
window.Position = UDim2.fromOffset(20, 20)
local toggle = create("Toggle", window)
toggle.Size = UDim2.fromOffset(180, 24)
toggle.Position = UDim2.fromOffset(12, 12)
toggle.Text = "Show coordinate"
toggle.Value = config.show == true
local label = create("TextLabel", window)
label.Size = toggle.Size
label.Position = UDim2.fromOffset(12, 40)
local pos = Services.PlayerService.GetBlockPosition()
if pos then label.Text = "Start " .. pos.Y end
label.Visible = toggle.Value
toggle.Toggled:Connect(function(on)
  label.Visible = on
  config.show = on
  files.SaveConfig("docs-window", config)
  print("Saved setting", on)
end)
Services.CursorService.Unlock()
```

**Try** Show your starting X coordinate instead of your height.

`pos.Y` → `pos.X`

### 12. Read a file name

Edit the TextBox and click Check path. The callback reads the latest Text. This only displays the path.

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local path = create("TextBox", gui)
path.Size = UDim2.fromOffset(180, 22)
path.Position = UDim2.fromOffset(16, 16)
path.Text = "hat.glb"
local button = create("TextButton", gui)
button.Size = path.Size
button.Position = UDim2.fromOffset(16, 42)
button.Text = "Check path"
button.Activated:Connect(function() print("File", path.Text) end)
Services.CursorService.Unlock()
```

**Try** Start with the path models/cap.obj.

`path.Text = "hat.glb"` → `path.Text = "models/cap.obj"`

### 13. Load a model safely

Put hat.glb in scripts/workspace, or use the path of your own model from that folder. pcall gives true and a model or false and an error. Expect a triangle count or warning.

```lua
local path = "hat.glb"
local ok, model = pcall(Services.ModelService.Load, path)
if not ok then warn(tostring(model)) return end
print(model.Name, model.TriangleCount)
model:Unload()
```

**Try** For a valid file print its vertex count instead.

`model.TriangleCount` → `model.VertexCount`

### 14. Fit a model on your head

Reuse the path in third person. The hat follows your head for six seconds. Raise Y by 1/16 for helmet clearance. Remove detaches it. Unload frees its data.

```lua
if not Services.PlayerService.InGame() then print("Join a world first") return end
local ok, model = pcall(Services.ModelService.Load, "hat.glb")
if not ok then warn(tostring(model)) return end
local hat = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {
  Offset = Vector3.new(0, 0.25, 0), Scale = 0.5
})
print("Wearing", model.Name)
wait(6)
hat:Remove()
model:Unload()
```

**Try** Lift the hat by one more model pixel.

`0.25` → `0.25 + 1/16`

### 15. Wear a local model

Paste the path. Click Wear on head in third person. Only you see it. Correct a bad path and retry. Set changes supplied options. Remove hat detaches and unloads.

```lua
-- Put hat.glb or hat.obj in scripts/workspace. Use third person to see the result.
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local path = create("TextBox", gui)
path.Position = UDim2.fromOffset(16, 16)
path.Size = UDim2.fromOffset(180, 22)
path.Text = "hat.glb"
local button = create("TextButton", gui)
button.Position = UDim2.fromOffset(16, 42)
button.Size = path.Size
button.Text = "Wear on head"
local model, worn
button.Activated:Connect(function()
  if worn then
    worn:Remove()
    model:Unload()
    model, worn = nil, nil
    button.Text = "Wear on head"
    return
  end
  local ok, err = pcall(function()
    model = Services.ModelService.Load(path.Text)
    worn = model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {
      Offset = Vector3.new(0, 0.25, 0), Rotation = Vector3.new(0, 0, 0),
      Scale = 1, Color = Color3.new(1, 1, 1), Transparency = 0,
      HideInFirstPerson = true, FitEquipment = true, HideWhenSleeping = true
    })
  end)
  if not ok then
    if model then model:Unload() model = nil end
    button.Text = "Check file and retry"
    warn(tostring(err))
    return
  end
  print(model.Name, model.Size, model.VertexCount, model.TriangleCount)
  worn:Set({ Scale = 0.9 })
  button.Text = "Remove hat"
end)
Services.CursorService.Unlock()
```

**Try** Make the worn hat half the original size by changing the final Set call.

`worn:Set({ Scale = 0.9 })` → `worn:Set({ Scale = 0.5 })`

## Runtime and game tree

The game tree provides live read access. Prefer service methods for actions.

- `pcall(fn, ...)` Run a protected call and return true plus results or false plus the error.
- `wait(seconds)` pauses this thread
- `waitTicks(ticks)` 20 ticks = 1 second
- `ticks()` game ticks since the run started
- `spawn(fn, ...)` runs fn in a new thread
- `print(...)` Write values to the console.
- `warn(...)`
- `require(moduleName)` loads a Lua module from scripts/libraries or scripts
- `loadstring(code, chunkName?)`
- `on(eventName, fn)` low-level event: tick, chat, join, leave, target
- `once(eventName, fn)`
- `hookfunction(packet, fn, direction?)` fn(packet) runs before the packet goes on: packet:Cancel(), packet:Delay(seconds), packet:Hold(). Or (function, fn): replace a Services function, returns the old one
- `hookmetamethod(object, "__index", fn)` replaces a metamethod of this kind of object, returns the old one
- `getnamecallmethod()` name of the called method inside a "__namecall" hook
- `script.name` this script's file name
- `game.GetChildren()` Entities, Players, Blocks, Inventory, World, Camera, LocalPlayer, UserInterface
- `game.IsInGame()` false in the menus
- `game.Entities` every loaded entity
- `game.Entities.GetChildren(radius?)` entities, nearest first (64 blocks)
- `game.Entities.FindFirstChild(name)` entity by name
- `game.Entities.GetPlayers()`
- `game.Entities.GetNearest(radius, filter)`
- `game.Entities.GetTarget()` entity under the crosshair
- `game.Entities.GetEntity(id)`
- `game.Entities.Target` entity under the crosshair
- `game.Entities.LocalPlayer` you
- `game.Players` players in the world
- `game.Players.GetChildren()`
- `game.Players.GetPlayer(name)`
- `game.Players.LocalPlayer` you
- `game.Blocks` blocks
- `game.Blocks.GetChildren(radius?)` non-air blocks around you (4 blocks, max 128)
- `game.Blocks.GetBlock(x, y, z)` or (Vector3)
- `game.Blocks.FindBlocks(block, radius, limit)`
- `game.Blocks.FindNearest(block, radius)`
- `game.Blocks.GetDeleted()` blocks removed with block:Delete()
- `game.Blocks.Target` block under the crosshair
- `game.Inventory` your items
- `game.Inventory.GetChildren()` item stacks
- `game.World` the world
- `game.World.Raycast(origin, direction)` or () = what you look at: .Block / .Entity, .Position, .Distance
- `game.World.GetInfo()`
- `game.World.Time` time of day in ticks
- `game.World.ClockTime` hour 0-24
- `game.World.Day` day number
- `game.World.IsDay` true during the day
- `game.World.IsRaining` is it raining
- `game.World.IsThundering` is there a storm
- `game.World.Dimension` dimension id
- `game.World.Biome` biome id
- `game.World.Fps` FPS
- `game.World.Server` server address
- `game.World.IsSingleplayer` singleplayer world
- `game.World.PlayerCount` players online
- `game.World.Light` light level
- `game.Camera` the camera
- `game.Camera.Position` Vector3
- `game.Camera.LookVector` where the camera looks
- `game.Camera.Yaw` degrees
- `game.Camera.Pitch` degrees
- `game.Camera.FieldOfView` settable
- `game.Camera.Perspective` settable, Enum.Perspective
- `game.LocalPlayer` you
- `game.LocalPlayer.Name` your name
- `game.LocalPlayer.Position` Vector3
- `game.LocalPlayer.Health` number
- `game.LocalPlayer.Food` number
- `game.LocalPlayer.Id` entity id
- `game.UserInterface` this script's guis
- `game.UserInterface.GetChildren()` LocalGui / MinecraftGui / WorldGui objects
- `game.UserInterface.ClearAllChildren()`

## Libraries

Install a library under Addons → Libraries. Each require returns a module table. Colon methods below belong to objects made by that module.

### tools

Packet spy and game explorer windows in one line

```lua
local Tools = require("tools")
local spy = Tools.packetspy.load({Width = 540, Height = 290})
print("Spy open", spy.IsOpen)
Tools.packetspy.Load()
```

- `Tools.packetspy.load(opts?)` Open or reveal the local packet inspector. Returns the tool with IsOpen. Keep recordings private.
- `Tools.packetspy.Load(opts?)` Alias of load. Open the packet inspector with optional window dimensions.
- `Tools.explorer.load(opts?)` Open the game tree explorer. Pass Key to change the visibility shortcut.
- `Tools.explorer.Load(opts?)` Alias of load. Reuse an existing explorer window.
- `Tools.nbt.load(opts?)` Inspect local NBT data in a tool window. Returns the tool handle.
- `Tools.nbt.Load(opts?)` Alias of load. Show the NBT viewer again.
- `Tools.entities.load(opts?)` Open a list of loaded entities. The tool exposes IsOpen.
- `Tools.entities.Load(opts?)` Alias of load. Reveal an existing entity window.
- `Tools.events.load(opts?)` Watch events in a local window. Returns the tool handle.
- `Tools.events.Load(opts?)` Alias of load. Reveal the event monitor.

### pathing

Baritone-like walking, following and mining

```lua
local Pathing = require("pathing")
local p = Services.PlayerService.GetPosition()
if not p then return end
Pathing.SetOptions({sprint = false, retries = 2})
if not Pathing.IsBusy() then print("Reached", Pathing.Goto(p, 1)) end
```

- `Pathing.SetOptions(o)` Merge route settings such as sprint, turnSpeed and retries.
- `Pathing.IsBusy()` Return whether route navigation is active.
- `Pathing.Stop()` Request cancellation of the current route or follow operation.
- `Pathing.Goto(a, b?, c?, range?)` Walk to a Vector3 or block with an optional range, or supply x, y, z and range. Yields and returns success.
- `Pathing.GotoBlock(id, radius?)` Find the closest matching block and approach it. Returns false if none is nearby.
- `Pathing.Mine(id, count?, radius?)` Find and mine nearby blocks of one kind. Returns the number mined. Only use where permitted.
- `Pathing.Follow(who, distance?)` Follow an entity or a player name, keeping the given distance in blocks. Default 3.
- `Pathing.RegisterCommands()` Register local navigation commands including /goto, /follow, /mine and /stop.

### humancam

Camera moves that look like a person, not a robot

```lua
local HumanCam = require("humancam")
local target = Services.Blocks.GetTargetBlock()
if not target then print("Aim at a block first") return end
HumanCam.SetProfile("calm")
HumanCam.LookAt(target)
print("Looking at", target.Name)
```

- `HumanCam.SetProfile(name)` Select calm, normal or fast camera movement.
- `HumanCam.LookAt(target, waitForIt?)` Aim the camera at a point, block or entity. Pass false to continue immediately.
- `HumanCam.Glance(target, seconds?)` Look at the target, wait, then turn back near the original rotation.
- `HumanCam.Follow(entity)` Track an entity with the selected camera profile.
- `HumanCam.Stop()` Cancel tracking and the current camera motion.
- `HumanCam.LookAround(seconds?)` Pan around the current view for about the requested duration, default 3 seconds.
- `HumanCam.Enable()` Enable smoothing for camera rotations issued by this script.
- `HumanCam.Disable()` Turn off the script's camera smoothing.

### esplib

Lag-free boxes, tracers and name tags for entities and blocks

```lua
local ESP = require("esplib")
local overlay = ESP.new({MaxDistance = 16})
overlay:Start()
wait(1)
print("Tracked", overlay:Count())
overlay:Stop()
```

- `Item:Remove()` Remove this entity's drawings and label.
- `ESP.Add(e, opts?)` -> Item Highlight one entity locally. Returns an Item with Remove and Destroy.
- `ESP.new(opts?)` -> ESP Create a stopped entity overlay with its own options.
- `ESP:Set(key, value)` Change one option by name and rebuild the overlay.
- `ESP:Rebuild()` Clear old markers and rescan if the overlay is running.
- `ESP:Refresh()` Scan once and reconcile entity markers with the current world.
- `ESP:Start()` -> ESP Begin periodic updates and return the overlay.
- `ESP:Stop()` Disconnect updates and remove this overlay's markers.
- `ESP:Count()` Return the number of tracked entities.
- `ESP.AddBlock(b, opts?)` -> BlockItem Highlight a single Block. Returns a removable BlockItem.
- `ESP.Blocks(opts)` -> BlockESP Create a stopped BlockESP overlay. Supply a nonempty Blocks list.
- `BlockESP:Refresh()` Reconcile block markers with one new scan.
- `BlockESP:GetBlocks()` Return the blocks currently tracked by this overlay.
- `Item:Destroy()` Alias of Remove. Safe to repeat.
- `BlockItem:Remove()` Remove the local block marker.
- `BlockItem:Destroy()` Alias of Remove for a block marker.
- `BlockESP:Set(key, value)` Update one block overlay option and rebuild its markers.
- `BlockESP:Rebuild()` Remove stale markers and rescan if running.
- `BlockESP:Start()` -> BlockESP Begin periodic block scans and return the overlay.
- `BlockESP:Stop()` Stop updates and clear all tracked block markers.
- `BlockESP:Count()` Return the current marker count.

### timers

Every, After, Repeat, Cooldown and Debounce in one line

```lua
local Timers = require("timers")
local timer = Timers.Every(0.5, function(n, t)
  print("Update", n)
  if n == 3 then t:Cancel() end
end)
print("Running", timer:IsActive())
```

- `Timer:Cancel()` Disconnect this timer. Calling Cancel again is safe.
- `Timer:IsActive()` Return true until cancelled or finished.
- `Timers.Every(seconds, fn, opts?)` -> Timer Call fn(count, timer) repeatedly at a seconds interval. InGameOnly skips menu callbacks.
- `Timers.After(seconds, fn, opts?)` -> Timer Schedule fn once after the delay in seconds. Returns a Timer.
- `Timers.Repeat(times, seconds, fn, opts?)` -> Timer Run fn a fixed number of times, separated by seconds. Returns a Timer.
- `Timers.Cooldown(seconds, fn)` Return a wrapper that runs at most once per interval and reports whether it ran.
- `Timers.Debounce(seconds, fn)` Return a wrapper that waits for a quiet interval and uses the last arguments.
- `Timers.Stopwatch()` -> stopwatch Return an independent elapsed-time counter.
- `Timers.Format(s)` Format seconds as m:ss.ss below an hour, otherwise h:mm:ss.
- `stopwatch:Elapsed()` Read seconds since creation or the last reset.
- `stopwatch:Reset()` Restart this counter without creating another one.

### hudstats

FPS, CPS, ping, coordinates and more on the HUD

```lua
local Hud = require("hudstats")
Hud.AddItem("rate", function() return "Clicks " .. Hud.GetCPS() end)
Hud.Show({"fps", "rate"}, {X = 8, Y = 40})
wait(5)
Hud.Hide()
```

- `Hud.GetCPS()` Return left clicks counted over the last second.
- `Hud.AddItem(name, fn)` Add a named HUD line. The callback supplies its text.
- `Hud.Hide()` Remove the lines and stop updating this HUD.
- `Hud.Show(items?, opts?)` Display the named lines with optional X, Y, Color and Spacing.

### waypoints

Waypoints through walls, a death point and a HUD compass

```lua
local WP = require("waypoints")
WP.ShowAll({Beam = false})
local points = WP.GetAll()
print("Waypoints", #points)
for _, w in ipairs(points) do print(w.Name, w.Position, w.Distance) end
wait(5)
WP.HideAll()
```

- `WP.Add(name, pos?)` Save a named location for this dimension. Defaults to your current position. Returns the point.
- `WP.Remove(name)` Remove the named location and its markers.
- `WP.Get(name)` Read a named location or nil.
- `WP.GetAll()` List {Name, Position, Distance} for this dimension, closest first.
- `WP.HideAll()` Remove labels and beams and disconnect refresh callbacks.
- `WP.ShowAll(opts?)` Show labels and optional beams, refreshing on dimension changes.
- `WP.TrackDeaths()` Save your next death location as death and show it on the map.
- `WP.Compass(name, x?, y?)` Show a HUD arrow to a named point. Pass nil to hide it.
- `WP.RegisterCommands()` Register /wp for waypoint management in chat.

### inventory

Auto refill, durability warnings and chest sorting

```lua
local Inv = require("inventory")
local watch = Inv.DurabilityWarning({Percent = 15, Sound = false})
print("Watching for equipment below 15 percent")
```

- `Inv.AutoRefill(opts?)` -> watch Refill low hotbar stacks from inventory. Below is a count and Every is in ticks. Returns a watcher.
- `Inv.DurabilityWarning(opts?)` -> watch Warn once per item at Percent remaining. Sound can be disabled. Returns a watcher.
- `Inv.SortContainer()` Sort the open chest, barrel or shulker box and return the swap count.
- `Inv.SortInventory()` Sort backpack slots 10 to 36 and return the swap count. Leaves the hotbar and armor alone.
- `Inv.SortKey(key?)` Bind sorting to a key. Reusing the key replaces its old sorting shortcut. Sorts the open chest when available and your backpack otherwise.
- `watch:Stop()` Disconnect this refill or warning watcher.

### quickkeys

Toggle sneak, auto sprint, zoom and on/off keys

```lua
local Keys = require("quickkeys")
local flag = Keys.Toggle(Enum.KeyCode.G, function(on) print("Details", on) end, "Details")
print("G toggles details")
```

- `Keys.Toggle(key, fn, name?)` Return a Bind that alternates fn(true) and fn(false). A name enables notifications.
- `Keys.ToggleSneak(key?)` Return a sneak toggle binding. Default LeftControl.
- `Keys.ToggleSprint(key?)` Return a sprint toggle binding. Default V.
- `Keys.AutoSprint(on?)` Monitor forward movement and hunger. Pass false to disconnect automatic sprinting.
- `Keys.Zoom(key?, amount?)` Return a hold binding that zooms while held and restores zoom on release.
- `Keys.Fullbright(key?)` Return a local lighting toggle binding. Default B.

### speedrun

A HUD timer with splits and your best time

```lua
local Run = require("speedrun")
Run.Start({Now = true})
wait(2)
print("Practice", Run.Format(Run.GetTime()))
Run.Reset()
```

- `Run.Format(s)` Format an elapsed time in seconds.
- `Run.GetTime()` Read elapsed seconds, or zero before the attempt starts.
- `Run.Start(opts?)` Reset the timer and start on movement. Use Now for an immediate start.
- `Run.Split(name?)` Record a named checkpoint on a running timer. The HUD shows the latest 30 splits and the final report includes all of them.
- `Run.Stop()` Finish the attempt, report splits and save a personal best if faster.
- `Run.Reset()` Remove the timer and discard the current attempt.
- `Run.AutoSplits()` Enable automatic milestone checks for the timer.

### profiler

Find the slow part of your script

```lua
local Profiler = require("profiler")
Profiler.Begin("sum")
local total = 0
for i = 1, 100 do total = total + i end
Profiler.End("sum")
print(total, Profiler.Get()[1].Total)
```

- `Profiler.Begin(name)` Start a named time measurement.
- `Profiler.End(name)` Finish the matching measurement and update its statistics.
- `Profiler.Measure(name, fn, ...)` Run fn with the remaining arguments, record its duration and forward its results.
- `Profiler.Wrap(name, fn)` Return a timed wrapper around fn. Each call updates the named entry.
- `Profiler.Get()` Return Name, Calls, Total, Average and Max in descending total seconds.
- `Profiler.Report()` Print a console summary sorted by total duration.
- `Profiler.Reset()` Clear recorded measurements and open intervals.
- `Profiler.HideHud()` Disconnect profiler refreshes and clear its HUD lines.
- `Profiler.ShowOnHud(x?, y?, lines?)` Show 1-32 measurements at a screen position, default five entries.

### build

Build structures from the blocks in your inventory

```lua
local Build = require("build")
local pad = Build.Floor(5, 5, "stone")
local side = Build.Shift(Build.Walls(5, 5, 3, "glass"), Vector3.new(0, 1, 0))
local room = Build.Merge(pad, side)
for id, n in pairs(Build.Materials(room)) do print(id, n) end
```

- `Build.Box(from, to, block, opts?)` Return an inclusive box plan from two corners. Hollow keeps the shell. Open keeps only walls.
- `Build.Floor(w, l, block)` Return a flat plan at local Y zero.
- `Build.Walls(w, l, h, block)` Return a wall plan with width, length and height, open above and below.
- `Build.Line(from, to, block)` Return the straight line between two offsets, including diagonal lines.
- `Build.Cylinder(r, h, block, opts?)` Return a vertical cylinder plan with radius r and height h. Hollow keeps its wall.
- `Build.Sphere(r, block, opts?)` Return a ball centered on the origin. Hollow makes a shell.
- `Build.Merge(...)` Combine plans. At shared positions the later plan wins.
- `Build.Shift(list, off)` Return a copy translated by a Vector3 offset.
- `Build.Rotate(list, q?)` Rotate a plan about Y by q quarter turns. Default one turn.
- `Build.Copy(from, to, opts?)` Read a loaded region into offsets from the lower corner. Set Air to include empty cells.
- `Build.Save(name, list)` Store a named plan between runs.
- `Build.Load(name)` Read a saved plan or nil.
- `Build.Delete(name)` Delete a named plan from storage.
- `Build.List()` Return the saved plan names.
- `Build.Materials(list)` Count required blocks by ID.
- `Build.Missing(list)` Return a map of shortages by item ID, or nil if all materials are available.
- `Build.Run(origin, list, opts?)` Place a plan and wait. Returns success and progress, or false and a busy message. Walk needs pathing.
- `Build.Start(origin, list, opts?)` Spawn a background build. Inspect its status on a later tick.
- `Build.Stop()` Request cancellation of this library's active build.
- `Build.IsBusy()` Return true during placement.
- `Build.GetProgress()` Read the latest Placed, Skipped, Total and Missing counters.
- `Build.Preview(origin, list, seconds?, color?)` Highlight target positions temporarily and return the number shown.
- `Build.RegisterCommands()` Register /build commands for planning, copying, placing and stopping builds.

### macro

Record keys, clicks and looking around, then play it back

```lua
local Macro = require("macro")
local empty = {Events = {}, Ticks = 0}
print("Empty recording finished", Macro.Play(empty))
```

- `Macro.Ignore(...)` Exclude the supplied keys from future recordings.
- `Macro.Record(opts?)` Start a local recording. Disable Look and Slot to omit those changes. Avoid recording private input.
- `Macro.IsRecording()` Return whether a recording is active.
- `Macro.StopRecording()` Finish recording and return Events and Ticks, or nil if idle.
- `Macro.Length(m)` Convert the recording's tick length to seconds.
- `Macro.Play(m, opts?)` Wait for a recording or saved name to finish. Returns false if busy or cancelled.
- `Macro.Start(m, opts?)` Play a recording in a background task.
- `Macro.Stop()` Request cancellation of playback.
- `Macro.IsPlaying()` Return whether playback is active.
- `Macro.Save(name, m)` Persist a recording by name.
- `Macro.Load(name)` Return a recording by name or nil.
- `Macro.Delete(name)` Remove one saved recording.
- `Macro.List()` Return the names of saved recordings.
- `Macro.Bind(recordKey, playKey, name?, playOpts?)` Bind two distinct controls for recording and playback. Reusing the same pair replaces its old shortcuts. Enabled shortcut keys are excluded from recordings until moved or deleted.

### stats

Session and all-time stats: mined, placed, kills, distance

```lua
local Stats = require("stats")
local c = Stats.OnChange:Connect(function(name, n) print(name, n) end)
Stats.Add("Practice", 2)
print("Session", Stats.Get().Practice)
c:Disconnect()
```

- `Stats.Add(name, amount?)` Increment a session and lifetime counter by amount, default one.
- `Stats.Get()` Return a snapshot of session counters.
- `Stats.GetTotal()` Return a snapshot of lifetime counters.
- `Stats.Reset()` Reset session counters without erasing saved totals.
- `Stats.ResetTotal()` Delete lifetime counters from storage. This cannot be undone by Clear.
- `Stats.Format(s)` Format elapsed seconds as hours, minutes and seconds.
- `Stats.Start()` Subscribe to gameplay events and start tracking statistics.
- `Stats.ShowSidebar(opts?)` Show live session counters in a local sidebar.
- `Stats.HideSidebar()` Disconnect the sidebar and restore the previous display.
- `Stats.OnChange:Connect(fn)` Listen for a name and its session value. Returns a connection.
- `Stats.Save()` Write lifetime counters to storage immediately.

### panels

Create draggable tabbed windows and searchable lists with a fixed number of rows.

```lua
local Panels = require("panels")
local win = Panels.Window("Height")
local tab = win:Tab("Player")
local label = Panels.Place(tab, "TextLabel", 4, 4, 180, 20, "Waiting")
win:CloseButton()
win:Every(10, function(tick)
  local p = Services.PlayerService.GetBlockPosition()
  label.Text = p and ("Height " .. p.Y) or "No world"
end)
Services.CursorService.Unlock()
```

- `Panels.Place(parent, kind, x, y, width, height, text?)` Create and return a control at a pixel position with a fixed size and optional text.
- `Panels.Window(title, width?, height?)` -> Window Create a draggable Window. Default 280 by 220 pixels, minimum 120 by 80.
- `Window:On(signal, callback)` Connect a signal until the window closes. Returns the connection.
- `Window:BindCursor(key)` Bind a cursor toggle for this window. Replaces the previous binding.
- `Window:Destroy()` Close the window and disconnect its listeners.
- `Window:Every(intervalTicks, callback)` Run callback(tick) on the next Heartbeat and every intervalTicks after that. Use a positive integer. Skips overlap. Returns a connection. After a wait check win.Closed.
- `Window:Button(parent, label, x, y, width, callback)` Create an 18-pixel high button and connect callback. Returns the button.
- `Window:CloseButton()` Add one X button and return it, reusing it on later calls. Closing disconnects this window's listeners.
- `Window:Select(name)` Show a tab by name and highlight its button.
- `Window:Tab(name)` Create a named tab and return its content frame.
- `Window:Search(parent, strings, callback, x?, y?, width?, rows?)` -> view Create a paged list. The callback receives the selected text and original index. Returns a view.
- `view:SetItems(items, keepPage?)` Refresh search results from a new list of strings without rebuilding the window. Pass true to stay on the current page.

### charts

Plot a rolling history of non-negative samples in a fixed number of bars.

```lua
local Charts = require("charts")
local gui = Services.InstanceService.Create("LocalGui")
local chart = Charts.Bars(gui, 8, 8, 240, 64, 16)
for i = 1, 16 do chart:Push(i * i) end
wait(3)
chart:Reset()
chart:Push(1)
```

- `Charts.Bars(parent, x, y, width, height, capacity?, maximum?)` -> chart Return a rolling chart with 1 to 128 bars. Omit maximum for automatic scaling.
- `chart:Push(value)` Plot a finite nonnegative sample, reusing the existing bars.
- `chart:Reset()` Clear the chart history and bar heights.

## Working with the engine

### Editing and assistance

In game use Ctrl+F to search, F3/Shift+F3 to navigate, Ctrl+H to replace all literal matches, Ctrl+G for a line and F8 for the error. F5 or Ctrl+Enter executes, Shift+F5 profiles, F7 shows timings. In the launcher debugger F8 continues.
Lua AI is free by default, no key needed. The provider gets the handbook, chat, attachments and, by default, the full console. Remove secrets. Review code, mods, backups and autorun files before use.

### Events and timing

Use `signal:Connect(fn)` for repeats, `:Once(fn)` once, `:Wait(seconds)` to wait. Disconnect your listener. Only use DisconnectAll on your own signals. Heartbeat runs about 20 times/s.
EventService runs the specific handler before OnAnyEvent. The second argument is an Event. Check Cancelable and call `event:Cancel()` before yielding. Sneak and Sprint are observations. Cancellation cannot reverse server damage. UnCancel may replay a stored action until it expires. Built-in events can cause real actions. Use custom names for local events.

### Packets

- Use the global hookfunction to look at, stop, delay or change packets: `hookfunction(Enum.Packet.Attack, function(packet) packet:Cancel() end)`. The packet goes on by itself when the function does nothing.
- Inside: `packet:Cancel()`, `packet:Delay(seconds)`, `packet:Hold()` then `packet:Send()` later, `packet:Get(field)`, `packet:Set(field, value)`, `packet.Fields`, `packet.Name`. Never wait inside. Delay and Hold only work before the function returns.
- The result has `:Unhook()` and `:SetEnabled(boolean)`. Clear removes all hooks. "*" catches every packet. Pass "out" or "in" as the third argument for names that exist in both directions.
- Send with `Services.PacketService.Send(preset, ...)`, or `Resend(Create(name, fields, "out"))`. GetFieldTypes(name, "out") lists fields. Limit 40 per script per tick. PacketSent and PacketReceived only watch.
- `hookfunction(Services.X.Y, fn)` replaces a function and returns the old one. `hookmetamethod(object, "__index", fn)` does it for a metamethod. With "__namecall", getnamecallmethod() gives the method name.

### HTTP and JSON

Services.HttpService supports HTTP(S) without automatic cookies. RequestAsync accepts Url, Method (GET by default, HEAD, POST, PUT, PATCH or DELETE), optional Headers and Body. Tables become JSON. Get, Post and RequestAsync wait for HttpResponse. Success means 2xx, status 0 signals a transport error and header keys are lowercase. Use pcall for invalid requests. Request returns immediately. Poll returns nil while pending. Await waits. Successful Cancel gives Cancelled=true, StatusCode=0 and cannot undo remote effects. Binary=true enables ReadBytes on a base64 response. HttpGetAsync uses a callback. Avoid network calls in synchronous hooks and keep webhook URLs out of logs.

### UI layout

Use `Services.InstanceService.Create("LocalGui")` for a root, MinecraftGui for game styling or WorldGui with Adornee. Parent controls to a root or Frame. UDim2 combines parent fractions and pixels. AnchorPoint aligns the child. ShowOn takes Enum.ShowOn or a list. Free the cursor for interaction.

- Frame and ScrollingFrame support dragging. Set RememberPosition after Position. ListLayout orders children by LayoutOrder.
- Use TextButton.Activated, TextBox.FocusLost(enterPressed), Toggle.Toggled(boolean), Slider.ValueChanged(value) or Dropdown.SelectionChanged(option,index). Options is a string list.
- ImageLabel and ImageButton use ScaleType (Fit, Crop, Stretch). ItemIcon takes Item. Parent Corner, Stroke, Gradient or Padding to the styled element.
- Watch a named property with GetPropertyChangedSignal. Play tweens with :Play(). Disconnect external listeners before destroying their UI root.

### Models

Models are files the user puts in scripts/workspace. Load a workspace-relative GLB or OBJ with MTL and PNG (16 MiB total). Use pcall with ModelService.Load or LoadAsync. Attach to Services.Players.LocalPlayer with Enum.BodyPart. Offset uses blocks, Rotation degrees, Scale a number, Color a Color3, Transparency 0–1. HideInFirstPerson defaults true, FitEquipment and HideWhenSleeping false. GLB clips affect all attachments. Remove detaches one. Unload removes all. Clear releases both.

### Reading the reference

Use the service heading for short names. Under `Services.PacketService`, `Create(...)` means `Services.PacketService.Create(...)`. A qualified `PlayerService.GetPosition()` needs just `Services.`. Lowercase receivers are objects. Read `object.Field`. Names before `:` share a type. `?` means optional or possibly nil, `...` variable arguments, `void` no return values, `T[]` a list and `table<string, T>` a map keyed by strings. Coordinates can take a position or x, y, z where indicated.

## How the server sees it

In a private vanilla 26.3 world, run one example at a time. Watch F9, then Clear. A hook sees a packet before delivery. A name matches a fragment. `Move_Player_Pos` also catches `Move_Player_Pos_Rot`. Registering both can run your change twice. Check `p.Name` inside one hook for an exact match.

### Flight counts server ticks

A tick is one game step, usually 1/20 second. With normal gravity and flight disallowed, unsupported hovering can disconnect you after more than 80 server ticks. A drop of exactly 0.03125 blocks still counts as hovering. Support, flight permission and effects also matter. Jump and compare heights. These are client steps, not the server counter.

```lua
local last
hookfunction(Enum.Packet.Move_Player_Pos, function(p)
  local y = p:Get("y")
  if last then print("Vertical step", y - last) end
  last = y
end)
```

### Landing includes the last drop

Walk down a step. The server adds downward travel before checking the ground flag. By default, on a normal block, four blocks cost one health point. Claiming a landing mid-fall can apply damage immediately. A rotation can carry that flag too.

```lua
local last
hookfunction("move_player", function(p)
  local ground = p:Get("onGround")
  if ground ~= last then print("Ground flag", ground) end
  last = ground
end, "out")
```

### Mining starts with START

Mine dirt, then break a flower. START can break a block immediately. Otherwise the server tracks the position and progress. STOP for that position finishes at 70% progress or can schedule a later break. A new instant break needs a fresh START. Stay in reach. Other actions such as dropping an item also use this packet.

```lua
hookfunction(Enum.Packet.Player_Action, function(p)
  print("Dig action", p:Get("action"), p:Get("sequence"))
end)
```

### Lag can group client ticks

Several client steps can arrive in one server tick. A drop followed by a rise can leave the flight check seeing only the rise. Two positions before a client tick ends can disconnect you. Never hold or cancel tick markers. This counts the first three markers sent, not server ticks.

```lua
local n = 0
hookfunction(Enum.Packet.Client_Tick_End, function()
  n = n + 1
  if n <= 3 then print("Client tick", n) end
end)
```

### Prediction can be wrong

Place a block. Your game may draw it before the server decides. An acknowledgement covers actions through a sequence number. It does not prove success. Read the block again after updates. A delayed hit can miss if the target moves. A delayed chest click is ignored after that menu closes.

```lua
hookfunction(Enum.Packet.Block_Changed_Ack, function(p)
  print("Processed through", p:Get("sequence"))
end)
```

## Services

### Services.AccountService

The current account. SetName requires an offline account in the main menu.

- `GetName()->string`
- `GetUUID()->string`
- `IsOffline()->boolean`
- `IsMicrosoft()->boolean`
- `GetAccountType()->string`
- `GetInfo()->table`
- `SetName(name)->void` SetName("Player1"): the next world or server you join uses this name.

### Services.ActionBarService

- `GetText()->string` the action bar text shown now ("" when none).
- `IsShowing()->boolean`
- `Show(text)->void` shows text there (client side, about 3 seconds).
- `SetVisible(on)->void`
- `IsVisible()->boolean`
- `OnMessage:Connect(function(text) end)->Connection`

### Services.ActionService

- `MoveForward(seconds)->void` walks for that long. Without seconds it keeps walking until StopMoving().
- `SprintForward(seconds)->void`
- `MoveBackward(seconds)->void`
- `MoveLeft(seconds)->void`
- `MoveRight(seconds)->void`
- `StartMoving(dir)->void` StartMoving("forward"/"backward"/"left"/"right") holds a direction; StopMoving(dir) lets go (no dir = everything).
- `StopMoving(dir?)->void`
- `Jump()->void`
- `StartJump()->void` Hold jump (seconds, or until StopJump) e.g. for swimming up.
- `StopJump()->void`
- `Sneak(on)->void`
- `Sprint(on)->void`
- `IsMoving()->boolean`
- `Press(input, seconds?)->void` Simulated buttons, like a real press: input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g". Minecraft key bindings react (attack, use, walking, inventory...), and so do binds and IsKeyDown. Press(input, seconds?): presses and lets go by itself (default one tap). Does not wait.
- `Hold(input, seconds?)->void` holds the button down until Release(input); with seconds it lets go by itself after that.
- `Release(input)->void` lets go of a held button. ReleaseAll(): lets go of every button this script holds.
- `ReleaseAll()->void`
- `IsMouseButtonDown(button?)->boolean` true while that mouse button is down (yours or held by a script); button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1. IsKeyDown(key): the same for a key.
- `IsKeyDown(key)->boolean`
- `IsAttacking()->boolean` IsAttacking(), IsUsing(): true while attack (left) / use (right) is held, by you or by a script.
- `IsUsing()->boolean`
- `Pathfind(pos or x, y, z, options?)` Pathfind(x, y, z): the way there as a list of block positions in order (Vector3, feet level, the first is where you stand). Second value: true when the goal was reached, false = the path goes as close as it could get. Walks, steps up 1 block, drops up to 3, swims; avoids lava, fire, cactus, cobweb and magma. Only uses loaded chunks. opts.maxNodes (default 20000) limits how hard it searches. Returns an empty list and false outside a world.
- `Try(action, ...)->ActionResult` runs one action with its usual arguments. Names are Attack or Interact (optional entity), ItemInteract (item?, hand?), BlockInteract, Break or PacketMine (Block first), MoveItem, Trade, FastCraft and SlotCraft. Returns Status, Reason, Error, Results (original values with n), Sent and Blocked counts. Use PacketService.StartCapture() before Try for packet evidence. NotSent means no action packet, Sent means at least one passed outgoing hooks, Unknown means evidence was incomplete. A sent request can still fail. Try never changes capture settings.
- `GetActionStatus(result)->string, string` checks a Try result without waiting. Returns status and reason. Keep capture running. Confirmed means a server acknowledgement matched the exact positive sequence of the last unmodified request. Only the latest 64 unmodified, unblocked replies still in capture are checked. A missing ack leaves Sent. This confirms processing, never damage, a block change, a trade or an inventory count. Unsequenced actions stay Sent.

### Services.BillboardService

- `Add(target, opts)->BillboardMethods` Add(target, {Text, Color, Box, Health, Distance, Tracer, Name, ...}) -> billboard. target: an entity, a block, a Vector3 point, or an entity id.
- `AddEntity(entity, opts)->BillboardMethods`
- `AddBlock(x, y, z, opts)->BillboardMethods` or AddBlock(block or Vector3, opts): label above the block; Box = outline of the block.
- `AddPoint(pos, opts)->BillboardMethods`
- `Clear()->void`
- `Count()->number`

### Services.BindService

- `CreateBind(options)->Bind` CreateBind({bind, bindtype?, bindstart?, bindend?, whileactive?, modifiers?, cooldown?, window?, name?}): bind = key or mouse button (MouseButton1-5); bindtype = Enum.BindType.Press / Hold / Toggle / DoubleTap; modifiers = {Enum.KeyCode.LeftControl}; cooldown = seconds between triggers; window = seconds between the two taps of DoubleTap (0.3). bindend gets how long a Hold bind was held. Returns the bind.
- `DeleteBind(bindOrNameOrKey)->void` DeleteBind(bind, name or key): removes binds.
- `ClearBinds()->void`
- `GetBind(name?)`
- `GetBinds()->Bind[]` every bind of this script.
- `IsBound(key)->boolean` true when a bind of this script uses that key.
- `WaitForKey(timeout?)` waits for the next key or mouse button you press and returns its Enum.KeyCode (or the key name); nil after timeout seconds. Handy for "press a key to set the bind".
- `Binds : Bind[]` Live binds for this script. Use GetBinds for a snapshot.

### Services.Blocks

- `GetBlock(pos or x, y, z)->Block?` Read a Block at a Vector3 or at three coordinates. Air is also a block.
- `GetBlockChangedSignal(pos, intervalTicks?)->Signal` returns a Signal for a Vector3 or block position. Connect(function(before, after) ... end) gets two Block snapshots when ID, state, fluid, redstone power or sign text changes. Samples every tick by default. Keep the position loaded. A dimension switch resets the baseline. `before, after : Block`
- `PlaceBlock(pos, options?)` places the held block at pos, also in the air. Same options as block:Place().
- `GetTargetBlock()->Block?` Block under the crosshair. Check for nil before reading fields.
- `GetBlocksInRadius(radius, filter?, limit?)->Block[]` filter is one block or a list of blocks.
- `FindBlocks(block, radius?, limit?)->Block[]` FindBlocks(block or {blocks}, radius?, limit?): those blocks, nearest first. As far as the render distance (loaded chunks), fast: parts of chunks without them are skipped.
- `FindNearest(block, radius?)->Block?` Finds nearest (nil when there is none).
- `ResetAllTransparency()->void`
- `GetDeleted()` the blocks deleted with block:Delete() (client side), so they can be restored with :UnDelete().
- `RestoreAll()->void`
- `ClearHighlights()->void`
- `OnTarget:Connect(function(block) end)->Connection` The block under the crosshair changed. Receives a Block or nil.
- `GetTarget()->Block?` the block under the crosshair (same as GetTargetBlock), or nil.
- `GetBoxes(pos, kind?)->BlockBox[]?` world-space boxes with Vector3 Min and Max, or nil if unloaded. Choose Collision (default), Outline, Support, Visual, Interaction or Fluid. Empty lists mean no shape.
- `GetFluid(pos)->FluidState?` Id, Empty, Source, Amount, Height and optional Flow (Vector3), or nil if unloaded.
- `GetSignals(pos)->BlockPower?` Signal and Direct power by side (up, down, north, south, east, west), or nil if unloaded.
- `WatchBlock(pos, callback)->Connection` a connection. Receives callback(before, after) on native state changes each tick. Snapshots have Id and State, or are nil for unknown terrain. Tracks the current dimension. Up to 64 per script. Use GetBlockChangedSignal for sign text and redstone power. Call connection:Disconnect() to release this watch.
- `InteractAt(pos, face, point, options?)->consumed, result` uses a block at a local Vector3 point (0-1 per axis). Face is up/down/north/south/east/west. Offhand and Swing are optional booleans. Returns consumed, result. This sends a game interaction. The server decides the outcome.
- `PickBlock(block, includeData?)->boolean, reason?` requests the current target's item in Creative. Pass GetTargetBlock() or OnTarget's Block. includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
- `OnBlockUpdates:Connect(function(batch) end)->Connection` reports single and section block update positions together on the next client Tick. Positions holds up to 512 Vector3 values in packet order, including repeats. Truncated marks overflow. Source="Incoming" excludes client predictions and full chunk loads. A later hook can change or cancel an update. Uses HookService while subscribed. Read the current block separately to see what the client applied. Callback `(BlockUpdates)`
- `GetBlockEntity(pos)->BlockEntityData?, reason?` Type and visible sign, banner, lectern, head or bell data at a block. Sign Front and Back include Lines, Color and Glowing. Returns nil and "none", "unloaded" or "no_world" if absent.
- `GetBlockEntityChangedSignal(pos)->Signal` a Signal for GetBlockEntity snapshots at a fixed block. Receives before and after every two ticks when data changes, including nil on unload or removal. `before, after : BlockEntityData?`
- `GetSignEditor()->SignEditor?` Position, Side, four Lines and MaxWidth for the active sign editor, or nil.
- `SubmitSign(editor, lines?)->boolean, reason?` submits four plain strings to the matching open editor and closes it. Defaults to editor.Lines from GetSignEditor(). Returns true when sent or false and a reason.
- `OnSignEditorChanged:Connect(function(before, after) end)->Connection` compares GetSignEditor() every two ticks, including opening and closing (nil). `before, after : SignEditor?`
- `BlockEntityChanged:Connect(function(event) end)->Connection` receives Dimension, Type, X, Y, Z and Loaded for block entities such as signs. Callback `(BlockEntityChange)`

### Services.BossBarService

- `GetBossBars()` {Id, Name, Progress (0-1), Color, Overlay, DarkenScreen, PlayMusic, CreateFog, Local} for every bar shown.
- `Find(text)` the first bar whose name contains text, or nil.
- `Create(options)->BossBar` Create({Name, Progress, Color, Overlay}): your own bar (client side). Change bar.Name / Progress / Color / Overlay, bar:Remove(). Color: "pink", "blue", "red", "green", "yellow", "purple", "white". Overlay: "progress", "notched_6", "notched_10", "notched_12", "notched_20".
- `SetVisible(on)->void`
- `IsVisible()->boolean`
- `OnAdded:Connect(function(bar) end)->Connection`
- `OnRemoved:Connect(function(bar) end)->Connection`
- `OnChanged:Connect(function(bar, old) end)->Connection` name, progress or color changed.

### Services.CameraService

- `CameraService.SilentLookAt(target, seconds?, speed?)->void` the player turns to target (head, body, walking with W, hits, item use) while the camera stays where you look; in F5 you see the head turn. target = entity (followed while it moves), block, Vector3 or x, y, z. speed = degrees per tick (default 25, 0 = instant). Lasts until ClearSilentLook(), the next SilentLookAt, the given seconds, or the end of the script.
- `CameraService.SilentRotation(yaw, pitch, seconds?, speed?)->void` like SilentLookAt, with angles.
- `CameraService.ClearSilentLook()->void` the player looks where the camera looks again.
- `CameraService.IsSilentTurning()->boolean` true while the player is still turning to the silent target.
- `CameraService.IsSilentLooking()->boolean`
- `CameraService.LookAt(target, speed?)` target = Vector3, block, entity or x, y, z.
- `CameraService.SetRotation(yaw, pitch, speed)->void`
- `CameraService.SetHumanize(on)->void` Human-like aim: SetHumanize(true) makes every LookAt / SetRotation of this script move like a hand on a mouse.
- `CameraService.IsHumanized()->boolean`
- `CameraService.Track(entity, speed?, human?)->void` keep aiming at a moving entity (spring motion) until StopTracking() or the player moves the mouse. speed 1 = normal.
- `CameraService.StopTracking()->void`
- `CameraService.IsTracking()->boolean`
- `CameraService.WaitForRotation(timeout)->boolean` false on timeout, death or world change, true when the rotation finishes.
- `CameraService.GetRotation()->number?, number?` yaw, pitch of the player (pitch 90 = straight down).
- `CameraService.Cancel()->void`
- `CameraService.IsMoving()->boolean`
- `CameraService.SetPerspective(perspective)->void`
- `CameraService.SetFieldOfView(degrees)->void`
- `CameraService.GetInfo()->table`
- `CameraService.SetFreecam(on, options?)->void` Freecam: the camera flies on its own (WASD, space/shift, sprint = faster), the player stays where it is. The crosshair targets from the camera, so you can break, place, use and hit what the camera looks at (the server still needs it to be in reach of the player). SetFreecam(true, 1.5) or SetFreecam(true, {Speed = 1, Rotate = true, ScrollSpeed = 0.25, ToggleOnDamage = false, ToggleOnDeath = true}). Rotate: the player turns to what the camera targets. ScrollSpeed: how much the mouse wheel changes the speed (0 = the wheel picks hotbar slots as usual).
- `CameraService.IsFreecam()->boolean`
- `CameraService.GetFreecamSpeed()->number`
- `CameraService.SetFreecamPosition(pos, yaw?, pitch?)->void` moves the free camera there, and turns it (freecam must be on).
- `CameraService.SetFreelook(on)->void` Freelook: look around (also in third person) without turning the player.
- `CameraService.SetZoom(zoom?)->void` Zoom: 1 = normal, 4 = four times closer. Does not touch the FOV setting.
- `CameraService.SetDistance(distance, clip?)->void` SetDistance(8): third-person camera distance (nil = normal, 4). clip = true: goes through walls.
- `CameraService.SetNoHurtCam(on)->void`
- `CameraService.SetViewBobbing(on)->void`
- `CameraService.GetState()` {Freecam, Freelook, Zoom, Distance, Clip, NoHurtCam, NoBob, Position, Yaw, Pitch} (the real camera).
- `CameraService.GetPosition()->Vector3?`
- `CameraService.WorldToScreen(pos or x, y, z)` WorldToScreen(pos): where a world point is on the screen in Lua UI pixels: x, y, onScreen. nil when behind you.
- `CameraService.ResetAll()->void`
- `CameraService.GetMatrices()->CameraMatrices?` Position and column-major Rotation and ViewProjection arrays, or nil without a camera.
- `CameraService.ScreenRay(uiX, uiY)->Vector3?, Vector3?` world origin and unit direction as two Vector3 values, or nil without a ray.
- `CurrentCamera : Camera` Live camera properties.

### Services.ChatService

- `Send(text)->void` Send text to chat. A leading slash executes a command. Limit messages to one per second.
- `CreateCommand(name, callback, description?)` CreateCommand("heal", function(args, raw) ... end, "description"): typing /heal runs the function instead of sending it.
- `DeleteCommand(name)->boolean`
- `ClearCommands()->void` Removes only the commands this script created.
- `GetCommands()->table[]`
- `Show(...)->void`
- `ActionBar(...)->void`
- `RunCommand(cmd)->void`
- `GetMessages(count?)` GetMessages(100): the last 100 chat messages, oldest first (messages[#messages] is the newest). Each one: {Text, Source, Age, Interactions}. messages[1].Interactions[1].Click() clicks its first clickable part.
- `MessageReceived:Connect(function(text, sender, message) end)->Connection` Fires on incoming chat with text, sender and the original message.
- `IsChatting()->boolean` the chat (T or /) is open.
- `GetChatText()->string?` the text typed in the open chat box, or nil when the chat is closed.
- `GetCommandChildren(path?, offset?, limit?)->CommandNode[]?, nextOffset?, reason?` child nodes, or nil, "unknown_path". Start at "" and append node Names separated by spaces, including argument names instead of values. Each node has Name, Kind (Literal or Argument), Executable, Children, optional Redirect ("" for root), Examples and optional ArgumentType for arguments. Paths allow 32 nodes. Pages hold 1-128 nodes. Outside a world returns nil.
- `RequestCommandSuggestions(command, timeoutTicks?)->CommandResult?, reason?` completes a /command without running it. The server may see the input. Waits up to 100 ticks (1-100, at most 5 seconds) for Count and Items as in GetCommandSuggestions(), without a selection. Returns nil and no_world, chat_open, busy, world_changed, cancelled or timeout when unavailable.
- `GetCommandSuggestions()->Suggestions?` reads the visible chat popup without sending requests. Returns nil when hidden or outside a world. Count, Selected, FirstVisible and First describe the full list (one-based). Items starts at First and holds up to 128 suggestions with Text (up to 1024 characters), optional Tooltip (512), Start and End (zero-based UTF-16, end exclusive). FirstVisible tracks scrolling. First can differ so Items[Selected - First + 1] includes the selection even when it is off screen. Truncated marks extra entries.
- `OnCommandSuggestionsChanged:Connect(function(before, after) end)->Connection` compares Count, Selected, FirstVisible and popup Revision every two ticks. A hidden popup is nil. Read GetCommandSuggestions() for the actual entries. `before, after : PopupChange?`
- `OnMessageDeleted:Connect(function(message) end)->Connection` fires when a signed chat line becomes a deletion marker (checked every two ticks). Id is the Base64 signature, Text is the original line (up to 1024 characters), AddedTick is its HUD tick. Only the newest 1000 lines are tracked. Clearing or trimming chat does not count as deletion. Callback `(DeletedLine)`

### Services.ClipboardService

ClipboardService: the system clipboard.

- `Set(text)->void` copies text to the clipboard.
- `Get()->string` the text in the clipboard ("" when none).

### Services.CraftingService

- `GetGrid()` {Type = "inventory" or "crafting_table", Width, Height, Grid = {item ids, "" = empty}, Result = item} or nil when another window (chest...) is open.
- `IsTableOpen()->boolean`
- `GetRecipes(item?, craftableOnly?)` recipes from your recipe book that fit the open grid: {Id, Result, Name, Count, Craftable, Shapeless, NeedsTable}. No item = all of them.
- `CanCraft(item)->boolean, boolean` true when you have the items for it and it fits the open grid. Second value: needs a crafting table.
- `FastCraft(item, count?)` crafts with the recipe book, like clicking the recipe there. count = how many items you want (default: one craft), or "all". Returns the local inventory increase. The server may correct it.
- `SlotCraft(slots, take?)` puts items into the grid yourself. slots = {[1] = "oak_planks", [4] = "oak_planks"}; grid slots are numbered left to right, top to bottom (1-4 in the inventory, 1-9 in a crafting table), nil = empty. Takes the result unless take is false. Returns the result item (or nil when nothing matches the pattern).
- `PlaceRecipe(recipeOrId, all?)->boolean` only puts the items of a recipe into the grid (the recipe book click).
- `Take(all?)->number` takes the result into the inventory (all = shift-click, as many as the grid allows). Returns the count.
- `Clear()->boolean` every item in the grid back into the inventory.
- `GetRecipeBook(offset?, limit?)->RecipeDisplay[]?, nextOffset?, reason?` a page of known recipe displays. Limit defaults to 128, maximum 128. Rows include Id, Type, Category, Highlighted, optional Group and the first available Result item ID, Name and Count. Display IDs belong to the current session.
- `GetRecipeDetails(id)->RecipeDetails?, reason?` a known display with optional Station, Width, Height, Duration (ticks), Experience and Ingredients (one list of item ID alternatives per input, not a grid). Missing Ingredients means unavailable. Truncated marks more than 32 inputs or 64 alternatives. Returns nil outside a world or nil, "unknown_recipe".
- `GetRecipeBookState()->BookState?` Count, Revision and Settings keyed by book type (Open, Filtering), or nil outside a world.
- `OnRecipeBookChanged:Connect(function(before, after) end)->Connection` compares book rebuilds and settings every 10 ticks. Highlight changes alone are ignored. `before, after : BookState?`
- `SetRecipeBookSettings(state, kind, open, filtering)->boolean, reason?` uses a GetRecipeBookState() snapshot and two booleans. Kind is CRAFTING, FURNACE, BLAST_FURNACE or SMOKER. Filtering means only craftable recipes. Returns true for one packet or false with a reason such as menu_changed, world_changed, state_changed or unchanged.
- `GetRecipeGrid(id)->RecipeGrid?, reason?` a crafting display with Id, Shaped and Slots in display order. Shaped grids include Width and Height. Slots have Slot, Empty, Choices (item IDs), and one-based Row and Column for shaped grids. Up to 32 slots and 64 choices each. Truncated marks extra choices. Returns nil outside a world, or nil with unknown_recipe, not_crafting or grid_limit. Use the display Id from GetRecipeBook().
- `OnRecipesChanged:Connect(function(changes) end)->Connection` reports Added, Updated and Removed display IDs after book rebuilds, checked every 10 ticks. Truncated marks more than 256 changes or a scan beyond 65536 rows. For settings use OnRecipeBookChanged. Callback `(RecipeChanges)`

### Services.CursorService

- `Unlock()->void` Free the mouse cursor so the user can click a menu.
- `Lock()->void`
- `IsLocked()->boolean`
- `IsUnlocked()->boolean`
- `Toggle()->void`
- `GetPosition()->x, y` Returns two numbers, x and y. GetMouseLocation on UserInputService returns a table.
- `Locked:Connect(function() end)->Connection`

### Services.DialogService

- `IsOpen()->boolean` true while a dialog window is on screen.
- `Get()` the open dialog, or nil. {Type ("notice", "confirmation", "multi_action", "dialog_list", "server_links"), Title, ExternalTitle, Text (all body text), Body = {{Type = "text"|"item", Text, Item, Count, Name}}, Inputs = {{Key, Type ("text"|"boolean"|"option"|"slider"), Label, Value (now), Checked, Options = {{Id, Label}}, Min, Max, Step}}, Buttons = {{Index, Label, Tooltip, Action ("run_command", "open_url", "dynamic/custom"...), Command, Url, CustomId}}, CanEscape, Pause, Local (shown by a script)}.
- `GetTitle()->string` GetTitle(), GetText(): the title and the body text of the open dialog ("" when none).
- `GetText()->string`
- `GetButtons()` the labels of its buttons, in order.
- `Click(button)->void` presses a button by its number (1 = first) or label (exact, then any part, any case). It runs what the button runs: the server's command, its custom action with the inputs' values...
- `SetInput(key, value)->void` fills an input: text, true/false for a checkbox, an option's id, label or number, a number for a slider. GetInput(key): its value now, as the server would get it.
- `GetInput(key)`
- `Close(quiet?)->void` closes the dialog like Esc (its cancel action runs, if it has one). Close(true): just closes it.
- `WaitFor(title?, timeout?)` waits for a dialog (whose title contains title), returns it or nil after timeout seconds.
- `Show(options)->Dialog` dialog: your own dialog (client side, the server sees nothing). options: {Title, Body (text or a list of texts and {Item, Count, Text}), Inputs = {{Key, Type = "text"|"boolean"|"option"|"slider", Label, Default, Options (for option), Min, Max, Step (for slider), MaxLength, Lines (for text)}}, Buttons = {"OK", {Label, Tooltip, Callback = function(values) end}}, Columns, CanEscape (true), KeepOpen, Width}. values = {key = value} of the inputs. dialog.ButtonClicked(label, values), dialog.Closed(), dialog:Close(). Show(json): a dialog in the game's own format (the JSON of /dialog show), as a string or a table.
- `OnOpened:Connect(function(dialog) end)->Connection` a dialog window opened (dialog as Get() returns it). OnClosed(): it closed.
- `OnClosed:Connect(function() end)->Connection`

### Services.DiscordPresenceService

- `Start(applicationId)->boolean` connects to the Discord app. Errors when Discord is not running.
- `SetPresence(options)->void` SetPresence({Details, State, LargeImage, LargeText, SmallImage, SmallText, StartTime = true or a unix time, EndTime, Buttons = {{Label, Url}} (max 2), Party = {1, 4}})
- `Clear()->void` removes the status (still connected). Stop(): disconnects.
- `Stop()->void`
- `IsConnected()->boolean`
- `GetStatus()` "connected", "connecting", "Discord is not running", "error: ..."; and the Discord user name.

### Services.EffectService

- `GetEffects()->EffectInfo[]` list of {Id, Name, Level, Amplifier, Duration (seconds, -1 = infinite), Ticks, Infinite, Ambient, Visible, Category ("beneficial" / "harmful" / "neutral"), Beneficial, Color}
- `GetEffect(effect)->EffectInfo?`
- `HasEffect(effect)->boolean`
- `GetLevel(effect)->number`
- `GetDuration(effect)->number`
- `AddClientEffect(effect, seconds?, level?)->void` Client-side only: only you see it, the server does not know about it.
- `RemoveClientEffect(effect)->void`
- `OnEffectAdded:Connect(function(effect) end)->Connection`  Callback `(EffectInfo)`
- `OnEffectRemoved:Connect(function(effect) end)->Connection`  Callback `(EffectInfo)`
- `OnEffectChanged:Connect(function(effect, old) end)->Connection`  Callback `(EffectInfo, EffectInfo)`

### Services.EnchantService

- `GetEnchantments(itemOrSlot?)->table[]` GetEnchantments(item or slot or nil = held): list of {Id = "sharpness", Level = 5}.
- `GetLevel(query, ench)->number`
- `HasEnchantment(query, ench)->boolean`
- `IsEnchanted(itemOrSlot?)->boolean`
- `IsTableOpen()` Enchanting table (it must be open). GetOptions(): 3 options {Option, Cost, Lapis, Hint, HintName, HintLevel, Available}.
- `GetOptions()`
- `Enchant(option)` Enchant(1/2/3): presses that option like clicking it. Returns false when it cannot be bought.

### Services.EntityService

- `GetEntities(optionsOrRadius?, filter?)->Entity[]` GetEntities(32) or GetEntities({range = 128, ignorenames = {"Player1234"}, ignoretypenames = {"Item"}, typenames = {"Monster"}, types = {Enum.Entities.Zombie}, ignoretypes = {...}})
- `GetLiving(radius?)->Entity[]`
- `GetNearest(radius?, filter?)->Entity?` Nearest match within 32 blocks by default. Filter by "living" (default), "players", an entity ID or Enum.Entities member.
- `GetEntity(id)->Entity?` Read a loaded entity by its numeric Id. It may have despawned.
- `EntityInteract(entity)->boolean, string` right-click interaction sent straight to the server, without aiming the camera or pressing a mouse button. Returns the local consumed flag and result name. Neither confirms a server response.
- `Attack(entity)->void` takes an Entity or its Id. Returns no values. Use ActionService.Try for packet evidence. The server decides the damage (your weapon, charge, criticals); watch the cooldown with ItemService.GetAttackCharge().
- `GetTarget()->Entity?` the entity under the crosshair (mobs, players, items on the ground, XP orbs...), or nil.
- `ResetData(selector, dataType)` undo what code changed. Returns how many entities were reset. EntityService.ResetData(entity, Enum.DataType.Hitbox)   ResetData("Monster", "Glow")   ResetData("All")
- `OnTarget:Connect(function(entity) end)->Connection`
- `GetEntityByUUID(uuid)->Entity?` a fresh Entity for this UUID in the current level, or nil if it is out of range.
- `GetDetails(entity)->table?` takes an Entity or numeric ID and returns Id, UUID, Variants, pose, air, freezing, owners and equipment, or nil.
- `GetAttributes(entity)->table?` takes an Entity or ID. Returns synchronized attributes by ID with Base, Value and Modifiers, or nil for missing or non-living entities.
- `GetEntityIndex(offset?, limit?)->EntityIndexRow[]?, nextOffset?, reason?` a page of loaded entities {Id, UUID, Type}. Limit defaults to 256, maximum 1024. Entries may move between pages. Use UUID for identity and EntityChanged for arrivals and departures.
- `PickEntity(entity, includeData?)->boolean, reason?` requests the current target's item in Creative. Pass GetTarget() or OnTarget's Entity. includeData defaults to false. Returns true for one packet or false with a reason such as target_changed or not_creative.
- `GetLastDamageSource(entity, maxAgeTicks?)->DamageSource?` the client's last known source within 0-1200 ticks (default 40). Includes Source="Client", EntityId and optional DamageType, CauseId (attacker), DirectId (e.g. arrow) and Position. Local damage may be predicted. Returns nil outside a world, for missing entities or if no recent source is known.
- `GetAttributeIndex(offset?, limit?)->AttributeRow[]?, nextOffset?, reason?` Id, UUID, Type and Attributes keyed by ID with Base and Value. Scans 1-32 loaded entities (default 32), returning visible living rows. Truncated marks more than 64 attributes or 1024 registry candidates. Use GetAttributes for modifiers. Client values may include local changes.
- `GetAttributeModifierIndex(offset?, limit?)->ModifierRow[]?, nextOffset?, reason?` visible living entities with Id, UUID, Type and Modifiers. Each modifier has Attribute, Id, Amount and Operation. Only client-known, synchronized attributes are included. Scans 1-32 loaded entities (default 32) from offset 0. Follow nextOffset even on empty pages until nil. Truncated marks incomplete rows (64 modifiers or 1024 attributes). Third result "scan_limit" at 65536. Use GetAttributeIndex for the corresponding base and computed values.
- `GetEffectIndex(offset?, limit?)->EffectRow[]?, nextOffset?, reason?` Id, UUID, Type and Effects as in EffectService.GetEffects(). Scans 1-32 loaded entities (default 32), returning visible living rows. Only client-known effects are included. Truncated marks more than 64 per entity.
- `GetEquipmentIndex(offset?, limit?)->EquipmentRow[]?, nextOffset?, reason?` a page of loaded living entities visible to the player. Scans 1-128 entities (default 128), excluding invisible entities without testing walls. Each row has Id, UUID, Type and Equipment keyed like GetState().
- `OnHurtPacket:Connect(function(event) end)->Connection` reports incoming damage notices at the next client tick. EntityId is the victim. DamageType, optional CauseId (attacker), DirectId (e.g. arrow) and Position come from the packet. Source="Incoming" describes a server notice before any later hook edits. It does not confirm health loss. Truncated marks more than 256 notices in a tick. Uses HookService while subscribed. Callback `(HurtNotice)`
- `OnItemPickup:Connect(function(event) end)->Connection` reports incoming pickup notices at the next tick with ItemEntityId, CollectorId and Count. Source="Incoming" describes the pickup packet, including XP orbs. Read inventory separately to verify a slot change. Truncated marks more than 256 notices in a tick. Uses HookService while subscribed. Callback `(PickupNotice)`
- `GetVariants(entity)->table?` accepts an Entity or numeric ID and returns variant components by ID, or nil if unloaded. The available keys depend on the type of entity. Each value is a registry ID or a variant name.
- `GetState(entityOrUUID)->EntityState?` Id, UUID, Pose, Alive, Vehicle and Passengers (UUIDs), or nil if unloaded. Living entities also include Health, Absorption, Effects (levels) and Equipment (Id, Count, Damage, ComponentHash).
- `GetStateChangedSignal(entityOrUUID, intervalTicks?)->Signal` a Signal for changes to GetState, every 5 ticks by default. Connect(function(before, after) ... end). Either snapshot may be nil when the entity enters or leaves range. LocalPlayer can be observed from the main menu. Its UUID is resolved again in each new session. `before, after : EntityState?`
- `EntityChanged:Connect(function(event) end)->Connection` receives Dimension, Id, UUID, Type, X, Y, Z and Loaded. Unloading does not imply death. Callback `(EntityChange)`

### Services.EventService

- `EventService.CancelEvent(event)->boolean` stops the action. Call it in the handler, before it waits. False when the event cannot be cancelled (Sneak, Sprint) or already happened.
- `EventService.UnCancelEvent(event)->boolean` in the handler it takes the cancel back. Later (after wait) it lets the cancelled action happen now: the attack hits, the block starts breaking, the menu opens or closes, the message is sent... Returns true when the action ran. The last 256 cancelled events can be let through.
- `EventService.IsCancelled(event)->boolean` True if the Event is currently cancelled.
- `EventService.CreateEvent(type, fields?)->Event` an event of Enum.Events.X (or your own name) that you fire with FireEvent. fields: {Entity = e, Block = b, Message = "hi", ...}. Firing an Enum.Events event that nobody cancels also does the action (Attack hits the entity, Chat sends the message, Jump jumps...).
- `EventService.FireEvent(event)->boolean` runs this script's handlers (OnX and OnAnyEvent); when nobody cancels, a game event does its action. Returns true when it went through.
- `EventService.Connect(type, fn)->Connection` fn(data, event) for that event type (Enum.Events.X or your own name).
- `EventService.GetEventTypes()` every Enum.Events item.
- `EventService.OnAnyEvent:Connect(function(data, event) end)->Connection` every event (also the ones you make). print(event, event == Enum.Events.Break)
- `EventService.OnAttack:Connect(function(entity, event) end)->Connection` you hit an entity (left click or code from another script). Cancel = no hit.
- `EventService.OnBreak:Connect(function(block, event) end)->Connection` you start breaking a block (once per block while you hold). Cancel = it is not mined.
- `EventService.OnPlace:Connect(function(block, event) end)->Connection` right click on a block while holding a block. block = where it would go, event.Against = the clicked block.
- `EventService.OnInteract:Connect(function(block, event) end)->Connection` right click on a block (chest, door, lever...) without a block in hand.
- `EventService.OnInteractEntity:Connect(function(entity, event) end)->Connection` right click on an entity (villager, boat, horse...).
- `EventService.OnUseItem:Connect(function(item, event) end)->Connection` right click with an item in the air (eat, throw, draw a bow...).
- `EventService.OnClick:Connect(function(target, event) end)->Connection` a mouse click in the world, before attack / break / use. target = Entity, Block or nil; event.Button = "Left" / "Right" / "Middle". Cancelling a left click also stops holding it.
- `EventService.OnInventoryOpen:Connect(function(inventory, event) end)->Connection` a menu with slots opens. inventory = {Title, Type ("inventory", "creative", "generic_9x3", "furnace"...), Size, ContainerId, IsPlayerInventory}.
- `EventService.OnInventoryClose:Connect(function(inventory, event) end)->Connection` the menu closes (ESC / E, the server or code). Cancel = it stays open.
- `EventService.OnInventoryClick:Connect(function(slot, event) end)->Connection` a slot click in a menu. event.Button, event.Action ("pickup", "quick_move", "swap", "throw"...).
- `EventService.OnScreenOpen:Connect(function(screen, event) end)->Connection` any other screen opens (Chat, Pause, Death...). screen = its name.
- `EventService.OnChat:Connect(function(message, event) end)->Connection` a chat message you send. Cancel = it is not sent.
- `EventService.OnCommand:Connect(function(command, event) end)->Connection` a /command you send (without the "/").
- `EventService.OnChatMessage:Connect(function(message, event) end)->Connection` a chat message from the server or a player (event.Sender). Cancel = hidden.
- `EventService.OnDrop:Connect(function(item, event) end)->Connection` you drop the held item (Q). event.All = the whole stack.
- `EventService.OnSlotChange:Connect(function(slot, event) end)->Connection` the selected hotbar slot changes (1-9). event.From = the old slot.
- `EventService.OnSwapHands:Connect(function(item, event) end)->Connection` F swaps the hands.
- `EventService.OnJump:Connect(function(position, event) end)->Connection` you jump. Cancel = no jump.
- `EventService.OnSneak:Connect(function(on, event) end)->Connection` you start (true) or stop (false) sneaking. Cannot be cancelled.
- `EventService.OnSprint:Connect(function(on, event) end)->Connection` you start or stop sprinting. Cannot be cancelled.
- `EventService.OnDamage:Connect(function(amount, event) end)->Connection` your health goes down. event.Health = the new health. Cancelling only skips the health packet (the server still hurt you).
- `EventService.OnVelocity:Connect(function(velocity, event) end)->Connection` the server pushes you (knockback). Cancel = no knockback.
- `EventService.OnExplosion:Connect(function(position, event) end)->Connection` an explosion; event.Velocity = its push on you. Cancel = no push.
- `EventService.OnTeleport:Connect(function(position, event) end)->Connection` the server moves you (teleport, rubber band).
- `EventService.OnDeath:Connect(function(message, event) end)->Connection` you died. Cancel = no death screen.
- `EventService.OnRespawn:Connect(function(position, event) end)->Connection` you press Respawn.

### Services.FileService

Paths under scripts/workspace. Read or write up to 16 MiB of UTF-8 per file including existing bytes on append. Recursive listings reach 16 levels.

- `ReadFile(path)->string?` Read a path relative to scripts/workspace. Returns nil if missing.
- `WriteFile(path, text)->void` Replace the file contents in scripts/workspace. Clear does not undo writes.
- `AppendFile(path, text)->void` Append text as supplied, including any newline you want to add.
- `Exists(path)->boolean`
- `IsFolder(path)->boolean`
- `ListFiles(folder?, recursive?)->table[]` {Name, Path, IsFolder, Size, Modified}
- `MakeFolder(path)->void`
- `Delete(path?)`
- `Move(from?, to?)->void`
- `ReadJSON(path, default?)->any` the decoded value, or default when the file is missing or broken.
- `WriteJSON(path, value)->void`
- `LoadConfig(name, defaults?)->table` workspace/name.json, with every missing key taken from defaults.
- `SaveConfig(name, settings)->void` Write settings to name.json under scripts/workspace.
- `GetFolder()->string`

### Services.FishService

- `GetHook()` nil without a cast rod, otherwise {Position, InWater, Biting, Hooked}.
- `IsBiting()->boolean`
- `OnBite:Connect(function() end)->Connection`
- `OnCatch:Connect(function() end)->Connection`

### Services.GameService

- `GameService.IsInGame()->boolean`
- `GameService.IsInMenu(id?)->boolean` a menu is open (any, or that one). In game with no menu open this is false.
- `GameService.CurrentMenuId()->string`
- `GameService.CurrentMenuName()->string`
- `GameService.CurrentMenuTitle()->string` the title the menu shows (e.g. a chest's custom name).
- `GameService.CurrentMenuClass()->string`
- `GameService.GetMenuName(id)->string`
- `GameService.GetMenuIds()` {main_menu = "Main menu", ...}: every id with a fixed name.
- `GameService.GetServer()` {InGame, Singleplayer, Address, Name, Dimension, Players}
- `GameService.ResetGame()->void` Restore reversible game changes. Clear also ends running code.
- `GameService.CloseMenu()->boolean` closes the open menu (pause, chest, inventory...). Returns true if one was open.
- `GameService.AcceptResourcePack(download?)` AcceptResourcePack(): clicks "Yes" on the server's resource pack question (the game downloads and loads it). AcceptResourcePack(false): tells the server the pack was accepted and loaded, without downloading it. Returns true when there was a pack to accept.
- `GameService.GetResourcePackRequests()` packs the server asked for that got no answer yet: {{Url, Hash, Required, Id}, ...}
- `GameService.OnMenuChange:Connect(function(id, old) end)->Connection`
- `GameService.OnResourcePackRequest:Connect(function(url, required, id) end)->Connection` OnResourcePackRequest:Connect(function(url, required, id) end): the server asks to use a resource pack.
- `GameService.OnResourcePackAcceptSuccess:Connect(function(url, id) end)->Connection` OnResourcePackAcceptSuccess:Connect(function(url, id) end): the client told the server the pack loaded fine.
- `GameService.OnGameJoin:Connect(function() end)->Connection`
- `GameService.OnGameLeave:Connect(function() end)->Connection`
- `GameService.Leave()` GameService: joining and leaving worlds and servers. Leave(): leaves the world or server (to the main menu). Returns false when you are not in one.
- `GameService.Connect(ip, port?)` joins a server ("play.example.com", 25565 or "play.example.com:25565"). Leaves the current world first. Returns true when the connection started.
- `GameService.Reconnect()` leaves and joins the last server again.
- `GameService.GetWorlds()` the singleplayer world folder names. JoinWorld(folder): opens one (leaves the current world first).
- `GameService.JoinWorld(name)`
- `GameService.GetAddress()` the server address ("" in singleplayer). IsSingleplayer(): true in your own world.
- `GameService.IsSingleplayer()->boolean`
- `GameService.Quit()->boolean` closes Minecraft like the Quit Game button.
- `GameService.GetDisconnectReason()` the visible disconnect screen's reason (up to 4096 characters), otherwise nil. To observe disconnects as they happen, connect to ServerService.ConnectionChanged and read info.Reason.
- `Title : table`
- `GameService.Title.Get()->string` the window title now, e.g. "Minecraft* 26.3 - Multiplayer (3rd-party Server)".
- `GameService.Title.Set(text)->void` a new window title (until Title.Reset() or a restart).
- `GameService.Title.Reset()->void` Minecraft's own title again.
- `Window : table`
- `GameService.Window.GetSize()->WindowSize` GetSize() -> {Width, Height} (also X, Y); GetPixelSize() -> the drawing size in pixels.
- `GameService.Window.GetPixelSize()->WindowSize`
- `GameService.Window.SetSize(width, height)->boolean` SetSize(width, height) or SetSize({X = w, Y = h}): at least 320 x 240.
- `GameService.Window.GetPosition()->WindowPoint` GetPosition() -> {X, Y} (the top left corner). SetPosition(x, y) or SetPosition({X = x, Y = y}).
- `GameService.Window.SetPosition(x, y)->boolean` SetPosition(x, y) or SetPosition({X = x, Y = y}): moves the window.
- `GameService.Window.Maximize()->boolean` Maximize(), Minimize(), Restore(): like the window buttons.
- `GameService.Window.Minimize()->boolean`
- `GameService.Window.Restore()->boolean`
- `GameService.Window.Focus()->boolean` Focus(): brings the window to the front.
- `GameService.Window.IsFocused()->boolean`
- `GameService.Window.IsFullscreen()->boolean` IsFullscreen(): true in fullscreen (F11).
- `GameService.Window.SetFullscreen(on?)->boolean` SetFullscreen(on?): no argument = on.
- `GameService.Window.GetInfo()` GetInfo() -> {X, Y, Width, Height, PixelWidth, PixelHeight, Fullscreen, Focused}

### Services.GhostService

- `SpawnItem(optionsOrSlot, item?, count?, name?)->void` Pass {slot, item, count, name} or slot and item with optional count and name.
- `SpawnBlock(optionsOrPositionOrX, yOrBlock?, z?, block?)->void` Pass {position, block}, a position and block, or x, y, z, block.
- `SpawnEntity(opts)`
- `SpawnInventory(options?)->GhostInventory` SpawnInventory({slots = {[1] = Enum.Items.Diamond, [9] = "Diamond Sword"}, title = "Shop", rows = 3})
- `Clear()->void`
- `SetGamemode(mode)->void` SetGamemode(Enum.Gamemode.Creative): only your client switches (creative inventory, flying); the server keeps the real one.
- `SetName(name?)->void` SetName("Steve"): your name as only you see it (above your head in F5, Tab list).
- `ResetName()->void`

### Services.HttpService

HTTP(S) without cookies. Per script, 16 pending requests. Each body up to 8 MiB, request headers 64 KiB as UTF-8 JSON. Connect in 10 s, 20 s total including at most 4 redirects.

- `HttpGet(url)->string` Wait for a GET and return its body. Non-2xx responses raise an error.
- `GetAsync(url)->string` Same as HttpGet. This waits for the response.
- `Get(url)->HttpResponse` Wait for a GET. Check Success before reading Body.
- `Request(options)->HttpRequest` Request({Url, Method?, Body?, Headers?, Binary?}): return immediately with Status, Cancel(), Poll() and Await(). Cancel affects only this request. Invalid input raises a Lua error. Clear cancels all requests owned by the script. Up to 16 pending per script. Each request has a 20 s total timeout, 64 KiB of request headers and 8 MiB per body. Local URLs work when specified directly. Cross-origin redirects only forward bodyless GET or HEAD without custom headers. Redirects to another local origin and HTTPS downgrades fail. HTTP tasks belong to the script across server changes.
- `RequestAsync(options)->HttpResponse` Wait for a request with Url, Method, optional Headers and Body. Tables are JSON encoded. Set Binary = true for a base64 Body and ReadBytes.
- `PostAsync(url, data, contentType?, headers?)->string` Wait for a POST and return the response body. Non-2xx responses raise an error.
- `Post(url, data, headers?)->HttpResponse` Send text or a table as JSON. Check Success and StatusCode.
- `PostJson(url, table)->any` Send JSON. Decode the reply, return nil for an empty body or the raw body on decode failure. Errors on non-2xx.
- `SendWebhook(url, message)->success, errorMessage?` Send Discord text or a payload table. Check both returned values and keep the URL private.
- `HttpGetJson(url)->any` Decode the GET response. HTTP or JSON errors raise a Lua error.
- `HttpGetAsync(url, callback?)->void` Start a background GET. The callback receives (success, bodyOrError).
- `JSONEncode(value)->string` Encode a Lua value as JSON text.
- `JSONDecode(text)->any` Parse JSON text. Invalid text can raise an error. JSON null becomes nil.
- `UrlEncode(text)->string` Percent-encode a URL component such as one query value.
- `GenerateGUID(braces?)->string` Generate a random identifier. Pass false to omit the default braces.

### Services.HudService

- `SetText(id, text, x?, y?, color?)->void`
- `Remove(id)->void`
- `Clear()->void`

### Services.InstanceService

- `Create(className, parent?)->Inst` Create an Inst. Start with LocalGui, MinecraftGui or WorldGui, then pass the parent to create each child.
- `GetClasses()->string[]` the class names Create accepts.
- `IsInstance(v)->boolean` true for objects made by Create.

### Services.InventoryService

- `InventoryService.Open()->void`
- `InventoryService.Close(options?)->void` Close({nopackets = true}) closes only on the client; the server still thinks the container is open.
- `InventoryService.CloseInventory(options?)->void`
- `InventoryService.IsOpen()->boolean`
- `InventoryService.SaveScreen()->SavedScreen?` remember the open chest, inventory or other container window. Returns a SavedScreen or nil. saved:Restore() shows it again later, even after Close({nopackets = true}). Works until you change worlds or press Clear.
- `InventoryService.GetContainer()->ContainerInfo?` the active menu, or nil outside a world.
- `InventoryService.GetItems()->Item[]`
- `InventoryService.GetContainerItem(slot)->Item?` returns the menu Item at a 1-based slot, including Empty, PlayerSlot and MenuId. Returns nil outside a world. Use ItemService.GetItem for player slot numbers.
- `InventoryService.GetPlayerSlot(menuSlot)->number?` returns the player slot (1-41) for a 1-based menu slot, even if empty. Returns nil for non-player slots, ghost inventories or outside a world. Inverse of GetContainerSlot.
- `InventoryService.GetContainerItems()->Item[]`
- `InventoryService.Find(query)->number?, Item?` Finds  (nil when there is none).
- `InventoryService.Click(slot, button?, mode?)->boolean`
- `InventoryService.ClickSlot(slot, button?, shift?)->boolean` ClickSlot(slot, Enum.UserInputType.MouseButton1 / 2, shift): clicks a slot of the open chest, furnace, etc. like the mouse. Slot numbers are the yellow ones from the debug option (1 = first slot of the container).
- `InventoryService.ShiftClickSlot(slot)->boolean`
- `InventoryService.GetContainerSlot(playerSlot)->number?` Player slot (1-9 hotbar, 10-36 backpack, ...) -> its number in the open container, so you can click your own items too. GetContainerSlot(playerSlot) returns the menu index for player slot 1-41, or nil if unavailable or outside a world.
- `InventoryService.ClickPlayerSlot(playerSlot, button, shift)->boolean`
- `InventoryService.QuickMove(slot)->boolean`
- `InventoryService.Drop(slot, all?)->boolean`
- `InventoryService.Swap(slot, hotbar?)->boolean`
- `InventoryService.Move(from, to)->void`
- `InventoryService.MoveToHotbar(slot, hotbar?)->void` Player inventory helper: swaps a backpack slot (10-36) into a hotbar slot (1-9).
- `InventoryService.MoveItem(from, to, count)->number` Player slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet..head), 41 offhand. These work with no menu open (inventory clicks are packets) and with a chest open. An item object works as a slot too. MoveItem(from, to, count?): moves the stack (or count items) to another slot; a different item there swaps places. Returns the local moved count. A click can be corrected by the server later.
- `InventoryService.SwapSlots(slotA, slotB)` two slots trade places.
- `InventoryService.ToOffhand(slot or item)->void` puts that item in the offhand (the offhand item goes to its slot).
- `InventoryService.FromOffhand(slot?)->void` takes the offhand item out into that slot (default: the first empty backpack or hotbar slot).
- `InventoryService.CountItem(query)->number`
- `InventoryService.GetInventory()->Item[]` every non-empty slot as {Name, Id, Slot, Count, IsDurable, Durability, MaxDurability, Unbreakable}. Durability is -1 for items that do not wear out and for unbreakable ones.
- `InventoryService.InventoryMove(from, to)->number` InventoryMove({from, to}) or InventoryMove(from, to): moves between player slots without opening the inventory.
- `InventoryService.SelectSlot(slot)->void`
- `InventoryService.GetSelectedSlot()->number?`
- `InventoryService.EquipItem(query, hotbarSlot)->number?` finds an item, moves it to the hotbar if needed and selects it.
- `InventoryService.OnSlotChanged:Connect(function(slot, before, after) end)->Connection` compares player slots 1-41 each tick. Both Items include Empty. Detects moves, stack data, counts and damage changes. The first snapshot is silent. Callback `(number, Item, Item)`
- `InventoryService.OnContainerSlotChanged:Connect(function(slot, before, after, menuId) end)->Connection` compares an open real menu every two ticks. Slots start at 1. Both Items include Empty and PlayerSlot. A new menu starts with a silent snapshot. Callback `(number, Item, Item, number)`
- `InventoryService.OnSelectedSlotChanged:Connect(function(before, after) end)->Connection` compares selected hotbar indices (1-9) each tick, even for empty slots. `before, after : number`
- `InventoryService.SlotClick(slot, clickType?)->boolean` clicks a slot of the open menu (chest, furnace, your inventory...). clickType: Enum.InventoryClickType.M1 (default), M2, ShiftM1, ShiftM2, Middle, Drop, DropAll, DoubleClick, Key1-Key9 (swap with that hotbar slot), Offhand; or its name as a string ("ShiftM1"). slot -1 = outside the window.
- `InventoryService.GetFreeSlots()->number[]` the empty slot numbers of the hotbar and backpack (1-36).
- `InventoryService.GetFreeSlotCount()->number`
- `InventoryService.IsFull()->boolean` no empty slot in the hotbar and backpack.
- `InventoryService.GetHotbar()->Item[]` items of slots 1-9 (empty slots are items with Empty = true).
- `InventoryService.GetBackpack()->Item[]` items of slots 10-36.
- `InventoryService.GetArmor()->WornArmor` {Head, Chest, Legs, Feet}; a missing piece is nil.
- `InventoryService.GetOffhand()->Item?`
- `InventoryService.FindAll(query)->Item[]` every stack that matches (same queries as ItemService.FindItem).
- `InventoryService.GetSummary()` {[Key] = {Id, Name, Count}} with every kind of item you carry and its total count.
- `InventoryService.GetDamagedItems(percent?)->Item[]` every item at or under percent durability (default 100 = any wear), the most worn first. Armor and the offhand count too.
- `InventoryService.GetMenuState(menuId?)->MenuState?, reason?` MenuId, StateId, Carried and up to 512 one-based Slots, or nil outside a world. Each slot has Slot, Active, CanTake, MaxCount and stack fields Empty, Id, Count, Damage, ComponentHash. PlayerSlot is a boolean as in GetContainerItems(). PlayerSlotIndex is 1-41 when applicable. CanPlaceCarried and CarriedLimit require a cursor stack. A mismatched ID or a local ghost menu returns nil and "menu_changed" or "ghost".
- `InventoryService.OnMenuStateChanged:Connect(function(before, after) end)->Connection` compares MenuId, StateId and Carried each tick without fetching Slots. `before, after : MenuChange?`
- `InventoryService.SetCrafterSlot(station, slot, enabled)->boolean, reason?` enables or disables an empty slot (1-9) in a Crafter from GetStation(). Returns true for one packet or false with a reason such as menu_changed, world_changed, occupied or unchanged.
- `InventoryService.GetBundle(slot)->Bundle?, reason?` reads a one-based menu slot. Returns a bundle with Slot, MenuId, StateId, PlayerSlot (boolean), optional PlayerSlotIndex, Items (up to 64 stacks), SelectableCount and Selected (1-based, 0 for none). Returns nil outside a world, or nil with not_bundle, invalid_slot or ghost. Truncated marks additional items.
- `InventoryService.SelectBundleItem(bundle, index)->boolean, reason?` selects an entry from GetBundle(), 1 to SelectableCount, or 0 to clear. Returns true for one packet or false with a reason such as item_changed, state_changed, menu_changed or unchanged.
- `InventoryService.GetStation()->Station?` a snapshot with Type, MenuId and visible station data, or nil when no supported menu is open. Furnace: Progress, FuelRemaining, Lit. BrewingStand: Ticks, TotalTicks, Fuel. Smithing: RecipeError. Anvil: Cost. Stonecutter and Loom: Choices, Selected (0 for none). Beacon: Levels, Payment, Primary, Secondary. CartographyTable has Map, Additional and Result stacks. Crafter has Powered, Grid, Disabled (slots 1-9) and Result. Lectern: Page, PageCount, Text, Title, Author. Input and Result stacks are included where available.
- `InventoryService.ChooseStationOption(station, index)->boolean, reason?` selects a one-based entry in a Loom or Stonecutter snapshot from GetStation(). Returns true when sent or false and a reason if the menu changed or the selection failed.
- `InventoryService.RenameAnvilItem(station, name)->boolean, reason?` submits a plain name to the Anvil from GetStation(). Returns true or false and a reason.
- `InventoryService.SetBeaconEffects(station, primary, secondary?)->boolean, reason?` submits effect IDs or Enums using the open Beacon's payment. Pass a snapshot from GetStation(). Returns true when sent, or false and a reason.
- `InventoryService.SetLecternPage(station, page)->boolean, reason?` requests a one-based page of the Lectern from GetStation(). Returns true or false and a reason.
- `InventoryService.OnContainerChanged:Connect(function(before, after) end)->Connection` compares open menu snapshots every tick. Closed menus are nil. `before, after : ContainerInfo?`
- `InventoryService.OnStationChanged:Connect(function(before, after) end)->Connection` compares GetStation() every four ticks, including opening and closing (nil). `before, after : Station?`

### Services.ItemService

- `ItemService.GetItems()->Item[]`
- `ItemService.WriteBook(pages, title?)` writes the book and quill in your hand ({"page 1", "page 2", ...}, up to 100 pages of 1024 characters). With a title (up to 32 characters) the book is signed. Returns the number of pages.
- `ItemService.GetItem(slot)->Item?` Read one inventory slot. Empty slots and missing worlds return nil. GetItems instead includes entries with Empty = true.
- `ItemService.GetHeldItem()->Item?` Read the selected hotbar slot. Check for nil when the hand is empty or outside a world.
- `ItemService.FindItem(query)->Item?` Finds item (nil when there is none).
- `ItemService.FindItems(query)->Item[]` Finds items (nil when there is none).
- `ItemService.CountItem(query)->number`
- `ItemService.HasItem(query)->boolean`
- `ItemService.SelectSlot(slot)->void` Select hotbar slot 1 to 9.
- `ItemService.GetSelectedSlot()->number?` Selected hotbar slot from 1 to 9, or nil outside a world. Raw packet fields use 0 to 8.
- `ItemService.SelectItem(query?)->Item?` Puts the item in the hand: selects it on the hotbar, or swaps it from the backpack into the current slot.
- `ItemService.Interact(query, hand?)` Packets, not mouse clicks: these work with a menu open too. q (optional) first puts that item in the hand. Interact = use (the targeted entity, then the targeted block, then the item: cast the rod, throw, place). Returns local "entity", "block", "item", "busy" or "none" (false when q was not found).
- `ItemService.UseItem(item?, hand?)` only the item itself (never the block or entity in front of you).
- `ItemService.Hit(query?)` Hit = attack the targeted entity, start breaking the targeted block, or swing. Returns "entity", "block" or "none".
- `ItemService.InteractStart(query, hand?)` InteractStart: starts using the item (eat, drink, draw a bow, charge a trident, block with a shield) and keeps using it until InteractStop, even with a menu open.
- `ItemService.InteractStop()->void`
- `ItemService.Swing(hand?)->void`
- `ItemService.UseOffhand()`
- `ItemService.StopUsing()->void`
- `ItemService.IsUsing()->boolean, ticks` Returns a boolean and elapsed use ticks, or false and 0 outside a world.
- `ItemService.GetAttackCharge()->number?`
- `ItemService.GetCooldown(slot?)->number?`
- `ItemService.DropItem(all?)->void`
- `ItemService.SwapHands()->void`
- `ItemService.GetMiningSpeed(item or slot, block)->number?, boolean?` how fast that item breaks the block (1 = hand). Second value: whether it drops.
- `ItemService.CanHarvest(item or slot, block)->boolean?` true when breaking the block with that item drops it.
- `ItemService.OnItemAmountChange:Connect(function(old, new, item) end)->Connection` fires when the total count for a stack key changes.
- `ItemService.OnUsingChanged:Connect(function(before, after, ticksBefore, ticksAfter) end)->Connection` reports the start or end of sustained item use. Sampled each tick. Stopping use does not tell you whether it completed or was cancelled. Callback `(boolean, boolean, number, number)`
- `ItemService.GetItemData(slot?)` {Id, Count, Name, Lore, Enchantments = {{Id, Level}}, Damage, MaxDamage, Unbreakable, Glint, Components = {["minecraft:x"] = "value"}, Give = "/give syntax"}. slot: 1-41, default the held item.
- `ItemService.EditItem(slot?, changes)` EditItem(changes) or EditItem(slot, changes): changes Name, Lore, Enchantments ({Sharpness = 5} or {{Id = "sharpness", Level = 5}}), StoredEnchantments (books), Count, Damage, Unbreakable, Glint (true / false / "default"), Id (another item, keeping the data), Components ({["minecraft:max_stack_size"] = "64"}). Returns "creative" or "singleplayer" (where it was applied).
- `ItemService.GiveItem(give, slot?)` GiveItem('diamond_sword[enchantments={sharpness:5}] 1', slot?): an item from /give syntax (needs creative or singleplayer).
- `ItemService.GetEnchantmentList()` every enchantment id ("minecraft:sharpness", ...).
- `ItemService.CanEditItems()` true, "creative" / "singleplayer", or false and why.
- `ItemService.GetNbt(item?, asTable?)` the item's NBT (item = slot number or item object; nothing = the held item). GetNbt() -> '{count:1,id:"minecraft:diamond_sword",components:{...}}'; GetNbt(1, true) -> a table.
- `ItemService.GetNbtTable(item?)` the same as GetNbt(item, true).
- `ItemService.SetNbt(item, nbt)` replaces the item in that slot (text or table, like GetNbt gives). Creative mode only. Returns true, or false and why. Example: change the name with components = {["minecraft:custom_name"] = "Hi"}.
- `ItemService.ToSnbt(table)` a table as SNBT text. IsValidNbt(text): true when it is a valid item (id, count), else false, error.
- `ItemService.IsValidNbt(text)`
- `ItemService.GetDurability(slot?)->left, max, percent or nil` left, max, percent of the item in a slot (the held item when nil).
- `ItemService.GetUseState()->ItemUse?` Hand ("Main" or "Off"), RemainingTicks and CooldownGroup for the item in use. When idle only RemainingTicks = 0 is present. Returns nil outside a world.
- `ItemService.OnUseStateChanged:Connect(function(before, after) end)->Connection` compares GetUseState() every tick including remaining time. `before, after : ItemUse`
- `ItemService.GetMapData(slot?)->MapData?, reason?` reads a player slot (1-41, default main hand). Returns Id, Scale, Locked, Revision, Colors, Palette and Decorations. For x,y from 0 to 127 use Palette[Colors[1 + x + y*128] + 1] for unsigned ARGB. Up to 256 decorations have Type, Sprite, signed X and Y in half pixels from center, Rotation (0-15), optional Name. Truncated marks extra decorations. Returns nil outside a world or nil with "not_map" or "unavailable".
- `ItemService.GetMapChangedSignal(slot?)->Signal` watches a player slot (default main hand) every 10 ticks, only while connected. Fires (before, after) with Id, Scale, Locked and Revision for pixels and decorations, or nil for unavailable maps. `before, after : MapChange?`
- `ItemService.GetActiveCooldowns(offset?, limit?)->Cooldown[]?, nextOffset?, reason?` active CooldownGroup, DurationTicks, RemainingTicks and Fraction (0-1) for each group, including those absent from inventory,. Limit 1-256 (default 256).
- `ItemService.GetComponents(slot)->table?, string[]?` effective component values by ID and a list of unavailable IDs. Accepts a player Item or slot 1-41. Returns nil for an empty slot or outside a world.
- `ItemService.CompareSlots(a, b)->boolean?, boolean?, boolean?` three booleans: same item type, same type and components, same stack including count. Use player Items or slots 1-41. Returns nil outside a world.
- `ItemService.GetCooldownChangedSignal(slot)->Signal` a Signal for one player slot (1-41). Receives before, after fractions (0-1) each tick the value changes, including when a different stack replaces the item. `before, after : number`

### Services.JavaService

- `ExecuteJavaCode(code, ...)` compiles (once) and runs the code now. Extra arguments arrive in args[0], args[1]...
- `Compile(code)` returns a Lua function that runs the compiled code: local f = Compile(src); f(1, 2)
- `IsAvailable()->boolean` false when the game runs on a Java without a compiler.

### Services.Luancher

- `DisableMenuOpening()->boolean` the Luancher keys (F9 console, scripts panel) and the game's keys open no menus, for example while your UI has a text box. Your own code can still open menus. Turns on again when the script ends.
- `EnableMenuOpening()->boolean`
- `IsMenuOpeningEnabled()->boolean` false while any script turned menu opening off.
- `ShowLogsInChat(on?)->boolean` every console line (print, warn, errors) is also shown in the chat. No argument = on.
- `IsShowingLogsInChat()->boolean`
- `GetVersion()->string` the MLua engine version, same as Luancher.MLua.Version.
- `OnMenuOpen:Connect(function() end)->Connection` the Luancher scripts panel opened.
- `OnConsoleOpen:Connect(function() end)->Connection` the F9 console opened.
- `OnConsoleLog:Connect(function(message, type, source) end)->Connection` receives a console line, its type ("print", "warn" or "error") and script name. Output and errors from the handler stay visible without triggering more log events, even after a wait.
- `MLua : table`
- `Luancher.MLua.Run(code, ...)` Run Lua source and return its results. Syntax and runtime errors reach the caller. Use pcall to catch them.
- `Luancher.MLua.Load(code)` compiles the code to a function without running it (nil, error on a syntax error).
- `MLua.Version : string` Engine version.

### Services.MinecraftSettings

- `Set(name, value)->void`
- `Get(name)`
- `List()`
- `VideoSettings : table` Settings in Enum.VideoSettings.
- `MinecraftSettings.VideoSettings.Get(setting)` Read a value from Enum.VideoSettings.
- `MinecraftSettings.VideoSettings.Set(setting, value)` Change a value from Enum.VideoSettings.
- `MinecraftSettings.VideoSettings.get(setting)` Alias of Get.
- `MinecraftSettings.VideoSettings.set(setting, value)` Alias of Set.
- `AudioSettings : table` Settings in Enum.AudioSettings.
- `MinecraftSettings.AudioSettings.Get(setting)` Read a value from Enum.AudioSettings.
- `MinecraftSettings.AudioSettings.Set(setting, value)` Change a value from Enum.AudioSettings.
- `MinecraftSettings.AudioSettings.get(setting)` Alias of Get.
- `MinecraftSettings.AudioSettings.set(setting, value)` Alias of Set.
- `ControlSettings : table` Settings in Enum.ControlSettings.
- `MinecraftSettings.ControlSettings.Get(setting)` Read a value from Enum.ControlSettings.
- `MinecraftSettings.ControlSettings.Set(setting, value)` Change a value from Enum.ControlSettings.
- `MinecraftSettings.ControlSettings.get(setting)` Alias of Get.
- `MinecraftSettings.ControlSettings.set(setting, value)` Alias of Set.
- `ChatSettings : table` Settings in Enum.ChatSettings.
- `MinecraftSettings.ChatSettings.Get(setting)` Read a value from Enum.ChatSettings.
- `MinecraftSettings.ChatSettings.Set(setting, value)` Change a value from Enum.ChatSettings.
- `MinecraftSettings.ChatSettings.get(setting)` Alias of Get.
- `MinecraftSettings.ChatSettings.set(setting, value)` Alias of Set.

### Services.ModService

- `GetMods()` every mod in this instance (Fabric, Minecraft and Java count too): {Id, Name, Version, Description, Authors}.
- `GetMod(id)`
- `IsLoaded(id)`
- `GetClass(name)` GetClass("full.class.Name"): the class, to call static methods (Cls:method()) and read static fields (Cls:Get("X")).
- `Call(cls, method, ...)` Call("full.class.Name", "staticMethod", args...): calls a static method.
- `New(cls, ...)` New("full.class.Name", args...): makes a new object.
- `Get(cls, field)` Get / Set a static field: Get("full.class.Name", "FIELD").
- `Set(cls, field, value)->void`
- `GetEntrypoints(key?)` GetEntrypoints("client"): the objects mods registered for a Fabric entrypoint ("main", "client", "modmenu"...): {Mod = "modid", Object = proxy}.

### Services.ModelService

ModelService loads client-only 3D models from scripts/workspace. Clear releases imports and attachments.

- `Load(path)->Model` a Model from a relative .obj (optional .mtl and PNG) or .glb path, e.g. "models/hat.glb". Invalid files raise a Lua error. Use pcall(Services.ModelService.Load, path) to display it in a UI.
- `LoadAsync(path)->Model` a Model or raises the import error. File parsing runs in the background. Call from a script, spawn or a signal callback. Yields while pending. Older builds fall back to Load. Waits at most 1200 ticks. A load started in a world discards its result after death or world change. Menu imports can finish after joining.

### Services.NotificationService

- `Notify(optionsOrTitle, text?, duration?, color?)->void` Show a local notification. Pass a table with Title, Text, Duration (seconds, default 4) and Color or pass those arguments in order.
- `Narrate(text)` queues up to 512 characters with the system narrator. Returns false if disabled or blank.

### Services.PacketService

- `Send(descriptor, ...)` Send a named preset from InventoryPackets, MovementPackets or ActionPackets. Send, Resend and Process share 40 calls per tick.
- `GetFieldTypes(nameOrClass, direction?)->table` Map field names to Java types. Specify "in" or "out" for shared packet IDs.
- `Resend(packet, changes?)` send an outgoing packet or handle an incoming one locally. Changes are optional. Requires an active play connection. Packets exclusive to other protocol phases are rejected.
- `Create(nameOrClass, fields?, direction?)->PacketRecord` build a packet without sending it. Example: Create("set_carried_item", {slot = 0}, "out"). Use "in" or "out" to select a direction for shared ids. Text components accept strings or {Json = json}. Create("custom_payload", {payload={Channel="minecraft:brand", brand="Luancher"}}, "out") builds an outgoing brand payload. Use "in" for the incoming direction. Entity movement delta accepts {xa=1, ya=0, za=0} or {steps={{xa=1, ya=0, za=0, ticks=1}}} in protocol units. Registry keys and holders accept "registry|id". Use decimal strings for long integers outside Lua's exact range. NBT fields accept {Snbt = text}. For "bundle" use {packets = {{Class = "ClientboundSetHealthPacket", Fields = {health = 15}}}}. Raw hotbar slots start at zero. Use named fields and at least one movement step.
- `PacketSent:Connect(function(info) end)->Connection` Observe outgoing traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.
- `PacketReceived:Connect(function(info) end)->Connection` Observe incoming traffic. PacketInfo includes Blocked, Modified and Bundled. Id is available during capture.
- `InventoryPackets : table` Named presets for PacketService.Send.
- `InventoryPackets.InventoryClose : table` Close the open container (optional: id). Name = container_close, PacketId = container_close.
- `InventoryPackets.OpenInventory : table` Tells the server the inventory was opened. Name = open_inventory, PacketId = player_command.
- `InventoryPackets.SetHeldSlot : table` Change the held slot (1-9). Name = set_carried_item, PacketId = set_carried_item.
- `InventoryPackets.SwapOffhand : table` Swap hands. Name = swap_offhand, PacketId = player_action.
- `InventoryPackets.DropItem : table` Drop 1 item from the hand. Name = drop_item, PacketId = player_action.
- `InventoryPackets.DropStack : table` Drop the whole stack from the hand. Name = drop_all_items, PacketId = player_action.
- `InventoryPackets.SelectTrade : table` Select a trade offer (1..n). Name = select_trade, PacketId = select_trade.
- `MovementPackets : table` Named presets for PacketService.Send.
- `MovementPackets.OnGround : table` On-ground state (true/false). Name = on_ground, PacketId = move_player_status_only.
- `MovementPackets.Position : table` Position x, y, z [, onGround]. Name = position, PacketId = move_player_pos.
- `MovementPackets.Rotation : table` Rotation yaw, pitch [, onGround]. Name = rotation, PacketId = move_player_rot.
- `MovementPackets.StartSprint : table` Start sprinting. Name = start_sprinting, PacketId = player_command.
- `MovementPackets.StopSprint : table` Stop sprinting. Name = stop_sprinting, PacketId = player_command.
- `MovementPackets.StartElytra : table` Open the elytra. Name = start_fall_flying, PacketId = player_command.
- `ActionPackets : table` Named presets for PacketService.Send.
- `ActionPackets.Respawn : table` Respawn after death. Name = respawn, PacketId = client_command.
- `ActionPackets.RequestStats : table` Request statistics. Name = request_stats, PacketId = client_command.
- `ActionPackets.ReleaseUseItem : table` Release the used item. Name = release_use_item, PacketId = player_action.
- `ActionPackets.StopSleeping : table` Leave the bed. Name = stop_sleeping, PacketId = player_command.

### Services.PlayerService

- `PlayerService.LookAt(target, seconds?, speed?)` the player (head, body, walking) turns to target, the camera does not move. Same as CameraService.SilentLookAt. ClearLook() ends it.
- `PlayerService.ClearLook()->void`
- `PlayerService.SetSpeed(multiplier)->void`
- `PlayerService.GetSpeed()->number`
- `PlayerService.ResetSpeed()->void`
- `PlayerService.SetFly(on)` true / number turns it on, false / nil turns it off
- `PlayerService.IsFlying()->boolean?`
- `PlayerService.SetFlySpeed(multiplier)->void`
- `PlayerService.SetNoFall(on)` true / number turns it on, false / nil turns it off
- `PlayerService.SetCriticals(on)` SetCriticals(true): every attack packet you send (clicks, KillAura, Entity:Attack) is preceded by two tiny position packets, so the server counts the hit as a critical while you stand on the ground.
- `PlayerService.SetAutoSprint(on)` true / number turns it on, false / nil turns it off
- `PlayerService.SetFastPlace(on)` SetFastPlace(true): holding right click places blocks / uses items every tick, without the normal 4-tick wait.
- `PlayerService.SetKnockback(horizontal?, vertical?)->void` scales the knockback the server gives you (hits, explosions). 0, 0 = none, nil = normal.
- `PlayerService.SetNoSlow(on)` SetNoSlow(true): eating, bows, shields, soul sand, honey, cobwebs and berry bushes do not slow you down.
- `PlayerService.SetSlippy(friction?)->void` SetSlippy(0.98): every block is that slippery (ice 0.98, blue ice 0.989, normal 0.6). nil = normal.
- `PlayerService.GetVehicle()` what you ride {Id, Type, Position, Velocity, OnGround, Yaw}, or nil.
- `PlayerService.SetVehicleVelocity(velocity or x, y, z)->boolean` SetVehicleVelocity(Vector3): moves what you ride (boats, horses, pigs, minecarts). Returns false when you ride nothing.
- `PlayerService.SetJesus(on)` SetJesus(true): walk on water and lava (sneak to go in).
- `PlayerService.SetTimer(multiplier?)->void` SetTimer(2): the game ticks for you faster (2 = twice as fast, 0.5 = slower). nil or 1 = normal.
- `PlayerService.SetStepHeight(height?)->void`
- `PlayerService.SetJumpPower(power?)->void`
- `PlayerService.SetGravity(gravity?)->void`
- `PlayerService.SetReach(distance?)->void`
- `PlayerService.SetSafeFallDistance(distance?)->void`
- `PlayerService.GetMods()`
- `PlayerService.ResetAll()->void`
- `PlayerService.Info()->table?`
- `PlayerService.GetName()->string?` Read the local player name.
- `PlayerService.GetPosition()->Vector3?` Position in blocks or nil outside a world. Use GetBlockPosition for whole coordinates.
- `PlayerService.GetBlockPosition()->Vector3?` Floors each coordinate. Returns nil outside a world. Subtract 1 from Y for the block below.
- `PlayerService.GetVelocity()->Vector3?` Movement vector or nil outside a world. Refresh after waiting.
- `PlayerService.SetVelocity(pos or x, y, z)->void`
- `PlayerService.AddVelocity(pos or x, y, z)->void`
- `PlayerService.Jump(force?)->boolean`
- `PlayerService.Sprint(on)->void`
- `PlayerService.Sneak(on)->void`
- `PlayerService.Walk(direction, seconds?)->void`
- `PlayerService.StopMoving()->void`
- `PlayerService.GetHealth()->number?`
- `PlayerService.GetMaxHealth()->number?`
- `PlayerService.GetHunger()->number?`
- `PlayerService.GetSaturation()->number?`
- `PlayerService.GetArmor()->number?`
- `PlayerService.GetXP()->level?, progress?` Experience level and progress toward the next level, or nil outside a world.
- `PlayerService.GetGamemode()->string?`
- `PlayerService.IsOnGround()->boolean?`
- `PlayerService.IsInAir()->boolean?` In the air: not on the ground, not swimming, not climbing, not flying.
- `PlayerService.GetFallDistance()->number?`
- `PlayerService.IsInWater()->boolean?`
- `PlayerService.IsInLava()->boolean?`
- `PlayerService.IsClimbing()->boolean?`
- `PlayerService.IsSwimming()->boolean?`
- `PlayerService.CritPossible(minCharge?)->boolean?` CritPossible(): a hit right now would be a critical hit (the same checks as Minecraft): falling, not on the ground, not climbing, not in water, not blind, not riding, not sprinting, attack charged > 90%.
- `PlayerService.GetCritState()` the raw data a crit decision needs, so code can do its own math: {Fall, VelocityY, OnGround, InWater, InLava, Climbing, InWeb, Levitation, Flying, Gliding, Riding, Blind, Sprinting, Charge, JumpDown}
- `PlayerService.MacePossible()->boolean?` holding a mace and falling far enough for a smash attack (more than 1.5 blocks, not on elytra).
- `PlayerService.HasEffect(effect)->boolean, number?, number?`
- `PlayerService.AddClientEffect(effect, seconds?, level?)->void`
- `PlayerService.RemoveClientEffect(effect)->void`
- `PlayerService.Respawn()->void`
- `PlayerService.RunCommand(cmd)->void`
- `PlayerService.InGame()->boolean`
- `PlayerService.SetSpeedMode(mode, value?)->void` SetSpeedMode(Enum.SpeedMode.Velocity, 2): Attribute, Velocity, CFrame, Effect or Strafe. nil turns it off.
- `PlayerService.SetFlyMode(mode, value?)->void` SetFlyMode(Enum.FlyMode.CFrame, 1): Creative, Velocity, CFrame, Glide or Jetpack. nil turns it off.
- `PlayerService.GetMovementModes()->MovementModes`
- `PlayerService.ResetMovement()->void`
- `PlayerService.OnHealthChanged:Connect(function(before, after, maxBefore, maxAfter) end)->Connection` reports healing, damage or maximum health changes every five ticks. Callback `(number, number, number, number)`
- `PlayerService.OnAbsorptionChanged:Connect(function(before, after) end)->Connection` compares absorption points every five ticks. `before, after : number`
- `PlayerService.OnArmorChanged:Connect(function(before, after) end)->Connection` compares armor points every five ticks. `before, after : number`
- `PlayerService.OnHungerChanged:Connect(function(before, after) end)->Connection` compares food levels every five ticks. `before, after : number`
- `PlayerService.OnSaturationChanged:Connect(function(before, after) end)->Connection` compares food saturation every five ticks. `before, after : number`
- `PlayerService.OnXPChanged:Connect(function(levelBefore, levelAfter, progressBefore, progressAfter) end)->Connection` compares level and bar fraction every five ticks.
- `PlayerService.OnGamemodeChanged:Connect(function(before, after) end)->Connection` compares game mode names every five ticks. `before, after : string`
- `PlayerService.OnMovementChanged:Connect(function(before, after) end)->Connection` compares movement flags each tick. Both tables include OnGround, InWater, InLava, InWeb, Climbing, Riding, Flying, Gliding and Sprinting. Coordinate changes alone do not trigger it. `before, after : MovementFlags`
- `PlayerService.GetHealthStats()->HealthStats?` PlayerService: health stats in one call, plus a few shortcuts.
- `PlayerService.GetAbsorption()->number?`
- `PlayerService.GetFood()->number?`
- `PlayerService.IsHungry(below?)->boolean?`
- `PlayerService.GetEffects()->EffectInfo[]` the same effect list as EffectService.GetEffects(), empty outside a world.
- `PlayerService.GetTarget()->Entity or Block or nil` what you look at: the entity under the crosshair, else the block, else nil.
- `PlayerService.GetTargetEntity()->Entity?` The entity under the crosshair, or nil if no entity is targeted.
- `PlayerService.GetTargetBlock()->Block?`
- `PlayerService.Click(button?)->boolean` a real mouse click: "Left" (default; attack or start mining), "Right" (use / place), "Middle" (pick block).
- `PlayerService.IsMouseButtonDown(button?)->boolean` see UserInputService.IsMouseButtonDown.
- `PlayerService.LeftClick()->boolean`
- `PlayerService.RightClick()->boolean`
- `PlayerService.MiddleClick()->boolean`
- `PlayerService.Attack(entity?)` requests an attack. With an entity it returns no values. With no argument it returns whether the client found a crosshair target. Neither form confirms damage.
- `PlayerService.Interact(entity?)->boolean, string` the local consumed flag and, for an explicit entity, the result name too. Without an argument it targets the entity or block under the crosshair. It does not wait for the server.
- `PlayerService.UseItem()->boolean, string` uses the held item (eat, throw, shoot...), like a right click into the air.
- `PlayerService.OnClick:Connect(function(target, event) end)->Connection` Alias of EventService.OnClick.
- `PlayerService.OnInteract:Connect(function(block, event) end)->Connection` Alias of EventService.OnInteract.
- `PlayerService.OnInteractEntity:Connect(function(entity, event) end)->Connection` Alias of EventService.OnInteractEntity.
- `PlayerService.OnAttack:Connect(function(entity, event) end)->Connection` Alias of EventService.OnAttack.
- `PlayerService.OnBreak:Connect(function(block, event) end)->Connection` Alias of EventService.OnBreak.
- `PlayerService.OnPlace:Connect(function(block, event) end)->Connection` Alias of EventService.OnPlace.
- `PlayerService.OnUseItem:Connect(function(item, event) end)->Connection` Alias of EventService.OnUseItem.
- `PlayerService.OnJump:Connect(function(position, event) end)->Connection` Alias of EventService.OnJump.
- `PlayerService.OnDrop:Connect(function(item, event) end)->Connection` Alias of EventService.OnDrop.
- `PlayerService.OnSlotChange:Connect(function(slot, event) end)->Connection` Alias of EventService.OnSlotChange.
- `PlayerService.OnSwapHands:Connect(function(item, event) end)->Connection` Alias of EventService.OnSwapHands.
- `PlayerService.OnDamage:Connect(function(amount, event) end)->Connection` Alias of EventService.OnDamage.
- `PlayerService.OnDeath:Connect(function(message, event) end)->Connection` Alias of EventService.OnDeath.
- `PlayerService.OnRespawn:Connect(function(position, event) end)->Connection` Alias of EventService.OnRespawn.
- `PlayerService.OnSneak:Connect(function(on, event) end)->Connection` Alias of EventService.OnSneak.
- `PlayerService.OnSprint:Connect(function(on, event) end)->Connection` Alias of EventService.OnSprint.
- `PlayerService.OnVelocity:Connect(function(velocity, event) end)->Connection` Alias of EventService.OnVelocity.
- `PlayerService.OnTeleport:Connect(function(position, event) end)->Connection` Alias of EventService.OnTeleport.
- `PlayerService.GetAdvancements(offset?, limit?)->Advancement[]?, nextOffset?, reason?` a page of client-known advancements. Rows contain Id, Done, Progress (0-1) and optional Parent, Title and Hidden. Limit 1-128 (default 128).
- `PlayerService.GetAdvancement(id)->AdvancementDetails?, reason?` adds Description when available, Requirements (all groups, any name per group) and Criteria keyed by name with Done and optional ObtainedAt (Unix milliseconds). Truncated marks the 128-entry or 256-character name cap. Returns nil outside a world or nil, "unknown_advancement" if the server has not shared this ID.
- `PlayerService.GetAdvancementChangedSignal(id)->Signal` a signal firing (before, after) every 20 ticks on changes to this advancement. Snapshots contain Id, Done, Progress and a criterion Revision, or nil for a missing advancement. `before, after : AdvancementChange?`
- `PlayerService.OnAdvancementsChanged:Connect(function(changes) end)->Connection` reports Added, Updated (progress replaced) and Removed advancement IDs every 10 ticks. Truncated marks more than 256 changes or a scan beyond 65536 rows. Use GetAdvancement(id) for criteria. Callback `(AdvancementChanges)`

### Services.Players

- `GetPlayers()->Entity[]`
- `GetPlayer(name)->Entity?`
- `GetNearestPlayer(radius?)->Entity?`
- `PlayerAdded:Connect(function(player) end)->Connection`
- `PlayerRemoving:Connect(function(player) end)->Connection`
- `GetOnlinePlayers(offset?, limit?)->PlayerProfile[]?, nextOffset?, reason?` client-known profiles, including players outside entity range. Entries have UUID, Name, Listed, Gamemode, Ping and Order. Limit defaults to 256, maximum 1024.
- `OnRosterChanged:Connect(function(before, after) end)->Connection` samples membership, listed status and gamemode every 20 ticks. Snapshots contain Count and Revision, with Truncated beyond 65536 profiles. Ping changes alone are ignored. `before, after : Roster`
- `LocalPlayer : LocalPlayer` Live player data. Use PlayerService for actions.

### Services.RenderService

- `SetFullbright(on)->void`
- `SetItemPhysics(on)->void` SetItemPhysics(true): items on the ground lie flat and stop bobbing and spinning.
- `GetBlocks(block, limit?, fromCamera?)` GetBlocks(block or {blocks}, limit?, fromCamera?): those blocks in every loaded chunk (all the game can draw, the whole render distance), nearest to the camera first (also in freecam). fromCamera = false: nearest to the player first. for _, b in ipairs(Services.RenderService.GetBlocks({"diamond_ore", "deepslate_diamond_ore"})) do b:Highlight() end
- `GetEntities(limit?, fromCamera?)` every entity your game knows and can draw (not only near you), nearest first.
- `SetNoRender(what, on?)->void` SetNoRender("Fire", true) or SetNoRender({Fire = true, Pumpkin = true, ...}): hides screen effects. Parts: Fire, Water (overlays), Totem (animation), Pumpkin (also powder snow), Vignette, Portal, Nausea.
- `Highlight(obj, color)->void`
- `Unhighlight(obj)->void`
- `ClearHighlights()->void`
- `SetFov(degrees)->void`
- `SetPerspective(perspective)->void`
- `SetXray(on?, opts?)->void` SetXray(true, {blocks = {Enum.Blocks.Diamond_Ore, ...}, transparency = 1}): every other block becomes see-through (keeps its texture and collision at transparency below 1). SetXray(false) turns it off.
- `IsXray()->boolean`
- `DrawLine(from, to, properties?)->Drawing` DrawLine(from, to): a 3D line drawn every frame (follows moving entities without lag). from / to: Vector3, an entity, a block, or "camera" (the tracer start). Returns a drawing: line.Color = Color3.new(1, 0, 0)  line.Transparency = 0.3  line.Thickness = 2  line.Visible = false line.From = ... / line.To = ...  line:Remove()
- `DrawBox(target, properties?)->Drawing` a box around an entity or a block, or at a Vector3 with props.Size. Box fields: Color, Transparency, FillTransparency (1 = no fill), Thickness, Visible, AlwaysOnTop, Size, MaxDistance.
- `ClearDrawings()->void`
- `GetDrawingCount()->number`
- `SetLogo(on)->void`
- `IsLogoShown()->boolean`
- `SetThemeColor(color)->void` SetThemeColor(Color3 or "#RRGGBB"): the Luancher theme colour in game (menus, logo, notifications, new Lua UI). The launcher calls it by itself when you pick another theme. Saved: it stays after a restart.
- `GetThemeColor()->Color3` the theme colour as a Color3 (use it to give your own UI the launcher's colour).
- `SpawnParticle(id, pos, velocity?, opts?)->LocalEffect?, reason?` a local particle as a LocalEffect or nil and a reason. Velocity defaults to zero with each axis in [-16, 16]. Options include Color and TargetColor (Color3 or RGB), Scale (0.01-4) and Block (ID, Block or Enum). Use TargetColor for dust_color_transition and Block for block particles. Use effect:Remove() or Clear to remove it early.
- `GetDisplayInfo()->DisplayInfo` Width, Height, UiWidth, UiHeight, GuiScale, Language, Resources and Packs, even in menus.
- `GetTextLayout(text, width?)->TextLayout` wraps up to 4096 characters using the game font. Returns Width, Height, LineHeight and parallel arrays Lines and Widths. The optional width is in UI pixels.
- `OnDisplayChanged:Connect(function(before, after) end)->Connection` compares display, language and resource data every ten ticks, even in menus. `before, after : DisplayInfo`
- `OnParticles:Connect(function(batch, skipped) end)->Connection` receives up to 128 local spawns (Id, X, Y, Z, DX, DY, DZ) per tick and the overflow count. Callback `(ParticleData[], number)`

### Services.RunService

- `Delay(seconds, fn, ...)->void` Schedule fn with the remaining arguments after the given seconds.
- `Spawn(fn, ...)->void` Start fn in another Lua thread with the remaining arguments.
- `Wait(seconds?)` Yield the current Lua thread for the requested seconds.
- `GetTick()->number`
- `IsInGame()->boolean` Check whether the player is in a world before reading game state.
- `Heartbeat:Connect(function(dt, tick) end)->Connection` Every game tick. dt is 0.05 seconds and tick is the tick counter.
- `Stepped:Connect(function(dt, tick) end)->Connection` Alias of RunService.Heartbeat.
- `RenderStepped:Connect(function(dt, tick) end)->Connection` Alias of RunService.Heartbeat. Fires on ticks, independent of frame rate.
- `WorldJoined:Connect(function() end)->Connection` Fires when the local player enters a world.
- `WorldLeft:Connect(function() end)->Connection`
- `GetDroppedEventCount()->number` the number of events lost to this execution's full event queue.
- `GetScriptProfile()->ScriptProfile` Name, Execution, Status, Enabled, MemoryKiB, EventsDropped and Callbacks even in menus. With profiling enabled (Shift+F5), callback rows have Callback, Resumes, TotalMs, MeanMs and MaxMs. Timings include nested calls and exclude waits and debugger pauses. Memory covers this Lua state.
- `OnFrame:Connect(function(deltaSeconds) end)->Connection` fires on each completed client frame, including menus. Keep callbacks short. RenderStepped remains a Heartbeat alias and fires once per tick. Callback `(number)`
- `ResourcesReloaded:Connect(function(generation) end)->Connection` fires after each successful resource load with its increasing generation number. Callback `(number)`
- `HudFrames:Connect(function(count, partialTick) end)->Connection` reports HUD draws since the last tick and the most recent partial tick, once per active tick. Callback `(number, number)`

### Services.ScoreboardService

- `GetObjectives()->ObjectiveRow[]` {Name, DisplayName, Criteria, RenderType, Slots = {"sidebar", "list", ...}} for every objective.
- `GetObjective(name)`
- `GetDisplayed(slot)` the objective name shown in "sidebar", "list" (Tab) or "below_name", or nil.
- `GetScores(objective)->ScoreRow[]?` {Owner, Text, Score, ScoreText, Hidden} entries, highest first, or nil if unavailable.
- `GetScore(player, objective)` the number, or nil. player = a name or an entity.
- `GetTeams()->TeamRow[]` {Name, DisplayName, Prefix, Suffix, Color, Players = {names}} for every team.
- `GetTeam(player)` the team of a player (a name or an entity), or nil.
- `IsTeammate(player)->boolean` true when the player is in your team.
- `OnTeamsChanged:Connect(function(before, after) end)->Connection` compares visible scoreboard teams and their members every five ticks. `before, after : TeamRow[]`
- `OnObjectivesChanged:Connect(function(before, after) end)->Connection` compares scoreboard objectives and their display slots every five ticks. `before, after : ObjectiveRow[]`
- `GetScoresChangedSignal(objective)->Signal` a Signal for the named objective's GetScores() array. Receives the previous and current entries on changes, sampled every five ticks. `before, after : ScoreRow[]?`

### Services.ServerService

- `Respawned:Connect(function(info) end)->Connection` after an incoming respawn is applied. info.PreviousDimension and info.Dimension are ids. DimensionChanged distinguishes a dimension switch.
- `ConnectionChanged:Connect(function(info) end)->Connection` Kind is Phase, Transfer or Disconnected. ConnectionId groups events for one connection. Phase is the protocol id. Transfers include Host and Port. Disconnected includes the final Reason. Server-list pings use the status phase. Events arrive on a later tick. Up to 64 transitions are buffered per script before dispatch. The oldest is discarded on overflow.
- `GetConnectionInfo()->ConnectionInfo` Connected, Memory, Phase (offline without a play connection), Accepting, AverageReceived and AverageSent (smoothed packets per second).
- `Ping(address)->table` wait up to ten seconds for a Minecraft server-list reply without joining. One pending query per script. Returns Success, Ping (ms), Protocol, Version, Motd, Online and MaxPlayers (-1 if hidden), or Success=false and Error.
- `GetInfo()->table` {Address, Name, Singleplayer, Connected, Ping, Players, Brand, LastAddress}
- `GetAddress()->string?`
- `GetPing()->number`
- `IsSingleplayer()->boolean`
- `GetPlayers()` the tab list {Name, UUID, Ping, Gamemode, DisplayName}, also players far away.
- `IsOnline(name)->boolean`
- `Disconnect()` queue leaving the current world and return false if already out of game.
- `Connect(address)` request a server connection from the menu and return true when queued.
- `Reconnect()` joins the last server again (after Disconnect or a kick).

### Services.SidebarService

- `Get()` the sidebar as shown: {Title, Objective, Local, Lines = {{Text, Score, ScoreText, Owner}, ...}, Text = {line strings}} top line first, or nil when there is no sidebar.
- `GetTitle()->string?`
- `GetLines()->string[]` the line texts, top first ({} when there is no sidebar).
- `Find(text)->string?, number?` the first line containing text (plain find), or nil.
- `Set(title, lines)->void` shows your own sidebar (client side, only you see it). lines = list of strings, top first, max 15.
- `Clear()->void` removes your own sidebar and brings back the server's one.
- `SetVisible(on)->void`
- `IsVisible()->boolean`
- `OnChange:Connect(function(sidebar) end)->Connection`

### Services.SoundService

- `Play(sound, volume?, pitch?)->void`
- `PlayClick()->void`
- `PlayLevelUp()->void`
- `PlayAt(sound, pos, volume?, pitch?, loop?)->LocalEffect?, reason?` PlayAt(sound, pos, volume?=1, pitch?=1, loop?=false) returns a local positional LocalEffect or nil and a reason. Volume is 0 to 4, pitch is 0.5 to 2. Call effect:Remove() to stop playback early. Clear stops owned effects.
- `PlayOn(sound, entity, volume?, pitch?, loop?)->LocalEffect?, reason?` PlayOn(sound, entity, volume?=1, pitch?=1, loop?=false) follows an Entity, LocalPlayer or numeric entity ID. Volume is 0 to 4, pitch is 0.5 to 2. Returns a LocalEffect or nil with no_world, no_entity, unknown_sound or not_started.
- `OnEnded:Connect(function(handle, reason) end)->Connection` fires for this execution's PlayAt and PlayOn sounds. Compare handle to effect.Handle. Reason is finished, removed, entity_removed or world_changed. Callback `(number, string)`
- `OnSound:Connect(function(data) end)->Connection` receives Id, Category, Volume, Pitch, Relative, Loop, X, Y, Z and Distance for local playback. Callback `(SoundData)`

### Services.StorageService

- `Set(key, value?)->void`
- `Get(key, default?)->any`
- `Delete(key)->void`
- `Keys()->string[]`

### Services.SwarmService

- `Send(text, channel?)->void` to every other game. channel (default "main") lets several swarms run apart.
- `GetId()->string` this game's id in the swarm (changes every start).
- `OnMessage:Connect(function(text, sender, channel) end)->Connection`

### Services.TextureService

- `SetTexture(item, look)->Rule` look = another item (Enum.Items.X or an id) or a picture (file "x.png" or a URL). Returns a rule: rule:Remove().
- `SetItemTexture(item, otherItem)->Rule` the item looks like the other item everywhere.
- `SetItemImage(item, png)` a PNG picture (file in the textures folder, a full path, or an http(s) URL).
- `GetImageStatus(png)->string` "loading", "ready" or the error. WaitForImage(png, timeout?) waits until it is loaded.
- `WaitForImage(png, timeout?)->boolean, string`
- `Remove(rule?)->boolean` Remove(rule), Clear(): this script's rules (they also end with the script).
- `Clear()->void`
- `Count()->number`
- `GetFolder()->string` the textures folder of this instance (made if missing).

### Services.TitleService

- `GetTitle()->string` GetTitle(), GetSubtitle(): what is shown now ("" when nothing).
- `GetSubtitle()->string`
- `IsShowing()->boolean`
- `GetTimes()->number, number, number` fadeIn, stay, fadeOut in seconds.
- `Show(title, subtitle?, stay?, fadeIn?, fadeOut?)->void` client side, times in seconds (3, 0.5, 1 by default).
- `Clear()->void`
- `SetVisible(on)->void`
- `IsVisible()->boolean`
- `OnTitle:Connect(function(title, subtitle) end)->Connection`

### Services.TweenService

- `Create(object, info, goals)->Tween` Prepare a transition to a table of target properties. Supply seconds or an info table with Time. Call :Play() to begin.

### Services.UserInputService

- `IsKeyDown(key)->boolean` true while the key is down, pressed by you or held by a script. key = Enum.KeyCode.W, "w", "space"...
- `IsMouseButtonDown(button?)` true while that mouse button is down: pressed by you or held by a script (Press / Hold / Click). button = 1-5, "Left" / "Right" / "Middle" or Enum.UserInputType.MouseButton1 (default 1).
- `IsMouseButtonPressed(button?)->boolean` like IsMouseButtonDown, but only your real mouse (scripts holding a button do not count).
- `IsLeftMouseDown()->boolean` the same as IsMouseButtonDown(1).
- `IsRightMouseDown()->boolean` the same as IsMouseButtonDown(2).
- `IsMiddleMouseDown()->boolean` the same as IsMouseButtonDown(3).
- `GetMouseLocation()->{X: number, Y: number}` Returns a single table with X and Y in Lua UI pixels.
- `GetScreenSize()->ScreenSize` {X, Y}, the screen size in Lua UI pixels.
- `GetOpenScreen()->string?` the name of the open window ("InventoryScreen", "ChatScreen", "lua" for a Lua menu...) or nil.
- `CloseScreen()->boolean` closes whatever window is open (chest, menu, chat). Minecraft keys (and simulated clicks) only act with no window open, unless SetMenuInput(true).
- `Click(input)->void` a simulated tap, like a real key or mouse press: Minecraft key bindings react (attack, use, inventory...) and so do Luancher binds and IsKeyDown. input = Enum.UserInputType.MouseButton1/2/3, Enum.KeyCode.X or "g".
- `Press(input, seconds?)->void` presses and lets go by itself after seconds (default one tap). Does not wait.
- `Hold(input)->void` holds the key or button down until Release(input) or the end of the script.
- `Release(input)->void` lets go of a held key or button.
- `ReleaseAll()->void` lets go of everything this script holds.
- `SetMenuInput(on)->void` SetMenuInput(true): every Minecraft key binding keeps working while a window is open (inventory, chests, chat, the Escape menu on a server), for simulated keys and buttons (Hold, Press, Click) and for PlayerService / ActionService movement: walking, jumping, sneaking, sprinting, attack and mining, use and place, drop, hotbar keys, swap hands. Your own clicks and typing still go to the window. Ends with the script; SetMenuInput(false) turns it off.
- `IsMenuInput()->boolean` true while a script has SetMenuInput on.
- `SetMissDelay(on)->void` SetMissDelay(false): a left click that hits nothing (air, too far) no longer blocks attacking and mining for half a second, so holding attack while the crosshair crosses gaps keeps mining at once. Ends with the script; SetMissDelay(true) brings the normal delay back. IsMissDelay(): false while a script has it off.
- `IsMissDelay()->boolean`
- `InputBegan:Connect(function(input) end)->Connection`
- `InputEnded:Connect(function(input) end)->Connection`

### Services.VersionService

VersionService: which Minecraft version and client brand servers see. Clear restores the real values.

- `SetVersion(name, protocol?, pingOnly?)->void` SetVersion("1.21.1", protocol?, pingOnly?): servers see this version. The protocol number is looked up from the name (GetVersionList); give it for other versions. pingOnly = true changes only the server list ping, joining uses the real version. SetVersion(nil) puts back the real version. A server without ViaVersion refuses a version it does not run; a server with ViaVersion sends that version's packets, which this game cannot read for other versions, so joining with a fake version mostly fails.
- `GetVersion()` {Name, Protocol, RealName, RealProtocol, Spoofed, PingOnly, Brand}
- `GetRealVersion()->string, number` the running game version name and its protocol number.
- `SetBrand(brand?)->void` SetBrand("vanilla"): the client brand servers see (normally "fabric"). SetBrand(nil) puts back the real one.
- `GetBrand()->string` the brand servers see now.
- `GetProtocol(name)->number?` GetProtocol("1.20.1"): the protocol number of a version (763), or nil.
- `GetVersionList()` {["1.8.9"] = 47, ...} every version with a known protocol number.
- `ResetVersion()->void` Reset(): the real version and brand again. ResetVersion(): the real version again (the brand stays). Reset(): the real version and the real brand.
- `Reset()->void`

### Services.VillagerService

- `FindVillagers(radius?, profession?)` Finds villagers (nil when there is none).
- `GetNearest(radius?, profession?)->Entity?`
- `IsTrading()->boolean`
- `GetTrades()` {Input = {{Enum.Items.Carrot, 22}, {Enum.Items.Air, 0}}, Output = {Enum.Items.Emerald, 1}, IsLocked = false, Price, BasePrice, PriceChange (+ = price up, - = price down), IsDiscounted, IsMarkedUp, Demand, SpecialPriceDiff, Uses, MaxUses, UsesLeft, Xp}
- `GetOffers()`
- `FindTrade(query)` Finds trade (nil when there is none).
- `Trade(index or item, times)` the number of local result clicks, not a server purchase count.
- `Close(opts)->void`

### Services.WaypointService

- `Add(name, positionOrX?, y?, z?)->Vector3` Add("base", pos?) - pos defaults to where you stand.
- `Remove(name)->void`
- `Get(name)->Vector3?`
- `GetAll()->Waypoint[]` list of {Name, Position, Distance} for this save or server and dimension, nearest first.
- `GetLegacy()->Waypoint[]` old shared singleplayer points for the current dimension in GetAll format. Empty outside singleplayer. Copy a chosen point with Add(name, position). The old data stays intact.
- `Show(name, color)->Vector3?` / Hide(name): highlights the waypoint block.
- `Hide(name)->void`

### Services.WorldService

WorldService: time, weather, dimension, biome and light.

- `WorldService.GetInfo()->WorldInfo?` nil outside a world, otherwise one snapshot of Time, Day, Dimension, Biome, Light, IsRaining, IsThundering, PlayerCount (loaded players), FPS, Singleplayer and Server.
- `WorldService.GetExplosionDamage(pos, power?, entity?)->number?` the damage an explosion at pos does to the entity (default: you), worked out like the server: distance, blocks in the way, difficulty, armor, protection and resistance. power: end crystal 6 (default), respawn anchor and bed 5, TNT 4, creeper 3. For CrystalAura: place where it hurts the target, not you.
- `WorldService.GetTime()->number?` Daytime in ticks. Sunrise is 0, noon 6000 and midnight 18000.
- `WorldService.GetDay()->number?`
- `WorldService.IsDay()->boolean?`
- `WorldService.IsNight()->boolean?`
- `WorldService.IsRaining()->boolean?`
- `WorldService.IsThundering()->boolean?`
- `WorldService.GetDimension()->string?` Dimension ID, for example minecraft:overworld.
- `WorldService.GetBiome(pos or x, y, z)->string?` Biome at the given position. Omit all arguments to use your current position.
- `WorldService.GetLight(pos or x, y, z)->total?, blockLight?, skyLight?, biome?` Total, block and sky light, then biome. Omit all arguments for your position.
- `WorldService.CanMobsSpawn(pos or x, y, z)->boolean?` CanMobsSpawn(pos): block light 0 (mobs spawn in the dark since 1.18).
- `WorldService.OnDimensionChanged:Connect(function(before, after) end)->Connection` gives both dimension IDs when the client changes dimension in one session. `before, after : string`
- `WorldService.OnBiomeChanged:Connect(function(before, after) end)->Connection` gives the previous and current biome IDs at your position. `before, after : string`
- `WorldService.OnWeatherChanged:Connect(function(wasRaining, raining, wasThundering, thundering) end)->Connection` reports a change in either flag.
- `WorldService.OnDayChanged:Connect(function(before, after) end)->Connection` gives both day numbers, including time skips. `before, after : number`
- `WorldService.IsChunkLoaded(x, z)->boolean` true if the column at these block coordinates is loaded, false outside a world.
- `WorldService.GetColumn(x, z)->table?` takes block coordinates. Returns ChunkX, ChunkZ and available SurfaceY, MotionY, MotionNoLeavesY (highest matching block, inclusive), or nil if the column is not loaded.
- `WorldService.GetBounds()->WorldBounds?` inclusive MinY and MaxY, SeaLevel, dimension properties and Border, or nil outside a world.
- `WorldService.GetBlockCollisions(min, max)->BlockBox[]?, reason?` overlapping block boxes with Vector3 Min and Max, or nil and a reason. Each side may span up to 8 blocks. An empty list means no collision. Missing terrain returns nil, "unloaded".
- `WorldService.ClipAxis(min, max, axis, distance)->number?, reason?` signed travel allowed by blocks along X, Y or Z, or nil and a reason. Use a box up to 8 blocks per side and a distance from -16 to 16. The player does not move.
- `WorldService.Trace(origin, direction, options?)->TraceHit?, reason?` a hit with Kind (Block, Fluid, Entity or Unloaded), Position, Distance and optional Face and BlockPosition, or nil and "miss" or "no_world". Direction length sets range (0, 256]. Shape = Outline/Collision/Visual, Fluid = None/Source/Any/Water, Entities = Pickable/None/Living/All. First is default.
- `WorldService.GetLoadedChunks(offset?, limit?)->LoadedChunk[]?, nextOffset?, reason?` a page of {ChunkX, ChunkZ} without loading terrain. Limit defaults to 256, maximum 1024. Use ChunkChanged for subsequent loads and unloads. Scans only the client cache (up to 65536 positions).
- `WorldService.GetChunkSections(chunkX, chunkZ)->ChunkSection[]?, reason?` takes integer chunk coordinates from GetLoadedChunks, not block coordinates. Returns up to 256 sections from bottom to top. Each has SectionY, inclusive MinY and MaxY, OnlyAir, HasFluid, RandomBlockTicks, RandomFluidTicks and sorted Biomes IDs. Tick flags describe eligible content, not actual updates. Returns nil with "no_world", "unloaded" or "section_limit". Never loads terrain.
- `WorldService.GetEntityCollisions(min, max, mover?)->EntityBox[]?, reason?` up to 128 entity boxes that can block the mover (default local player). Each row has Id, UUID, Type and world-space Vector3 Min and Max. Each query side must span more than 0 and at most 8 blocks. Pushable mobs need not block movement. Returns nil with "no_world", "unloaded", "unavailable" for a missing mover or "collision_limit". No terrain is loaded.
- `WorldService.GetSimulationDistance()->number?` the server simulation distance in chunks, or nil outside a world.
- `WorldService.OnSimulationDistanceChanged:Connect(function(before, after) end)->Connection` compares the server simulation distance every 20 ticks. `before, after : number`
- `WorldService.GetHeights(x, z, width, depth)->HeightColumn[]?` reads a rectangle from its minimum block coordinates. Each side is 1-32 blocks. Returns a list ordered by Z then X. Each row has X, Z, Loaded and available SurfaceY, MotionY, MotionNoLeavesY as in GetColumn(). Missing terrain has Loaded=false. Never loads terrain. Returns nil outside a world.
- `WorldService.GetRespawnPoint()->RespawnPoint?` the client world's default spawn with Dimension, Position, X, Y, Z, Yaw and Pitch. A personal bed or anchor and the actual next spawn location can differ. Returns nil when unavailable.
- `WorldService.GetTickState()->TickState?` TickRate, Frozen, RunsNormally and StepsRemaining, or nil outside a world. RunsNormally is the client's current simulation decision. It can be true during a step while Frozen is true.
- `WorldService.GetTickRate()->number?` the server's configured ticks per second, or nil outside a world. This is not a measured TPS.
- `WorldService.OnRespawnPointChanged:Connect(function(before, after) end)->Connection` compares the client world's default spawn every ten ticks. `before, after : RespawnPoint?`
- `WorldService.OnTickStateChanged:Connect(function(before, after) end)->Connection` compares GetTickState each client tick, including individual steps. `before, after : TickState?`
- `WorldService.OnTickRateChanged:Connect(function(before, after) end)->Connection` compares the configured tick rate every ten ticks while subscribed. `before, after : number`
- `WorldService.GetRegistries(offset?, limit?)->string[]?, nextOffset?, reason?` client registry IDs. Offset starts at zero. Pages hold 1-256 IDs and the third result is "scan_limit" at 65536 rows.
- `WorldService.GetRegistryEntries(registry, offset?, limit?)->string[]?, nextOffset?, reason?` up to 256 entry IDs. Returns nil outside a world or nil, "unknown_registry".
- `WorldService.GetRegistryTags(registry, offset?, limit?)->string[]?, nextOffset?, reason?` up to 256 tag IDs without #. Returns nil outside a world or nil, "unknown_registry".
- `WorldService.GetRegistryTagMembers(registry, tag, offset?, limit?)->string[]?, nextOffset?, reason?` up to 256 entry IDs. A leading # is optional. Returns nil outside a world or nil and unknown_registry or unknown_tag.
- `WorldService.GetTags(kind, id)->string[]?, reason?` sorted tag IDs for a Block, Item, Fluid or Entity ID, object or Enum. Returns nil and "unknown_id" or "no_world" when unavailable. Example: GetTags("Item", "minecraft:oak_log").
- `WorldService.GetTagMembers(kind, tag)->string[]?, reason?` sorted Block, Item, Fluid or Entity IDs, or nil and "unknown_tag" or "no_world". The leading # is optional. Example: GetTagMembers("Block", "#minecraft:logs").
- `WorldService.OnBorderChanged:Connect(function(before, after) end)->Connection` compares GetBounds().Border every five ticks, including movement and resizing. `before, after : WorldBorder`
- `WorldService.GetPrecipitationChangedSignal(pos)->Signal` a Signal for Rain, Thunder and Precipitation changes at a fixed block. Receives before and after snapshots every five ticks when changed. An unloaded block gives nil. `before, after : Precipitation?`
- `WorldService.GetWeatherAt(pos)->Weather?` local Precipitation, BiomePrecipitation, BaseTemperature, Rain and Thunder, Grass/Foliage/Water RGB integers, Sky/Fog/WaterFog RGB tables, SunAngle, MoonAngle, Clock, OverworldClock and GameTime. Returns nil outside the world or for an unloaded block.
- `WorldService.LevelChanged:Connect(function(event) end)->Connection` receives Dimension on entering a new client level, even in the same dimension. Callback `(LevelChange)`
- `WorldService.ChunkChanged:Connect(function(event) end)->Connection` receives Dimension, ChunkX, ChunkZ (chunk coordinates) and Loaded on chunk load or unload. Callback `(ChunkChange)`

## Objects

### Attachment

- `attachment:Set(opts)->void` Update Offset, Rotation, Scale, Color, Transparency or HideInFirstPerson on this attachment.
- `attachment:Remove()->void` Detach this instance while keeping the model loaded. Safe to repeat.

### BillboardMethods

- `billboardMethods:SetTarget(target, y?, z?)->void` Follow an entity or ID, block, Vector3 or x, y, z coordinates.
- `billboardMethods:Remove()->void` Remove the billboard.
- `billboardMethods:Destroy()` Alias of Remove.
- `Text : string`
- `Color, Background : Color3`
- `BackgroundTransparency, Offset, MaxDistance, TextScale : number`
- `Box, Health, Distance, Tracer, Name, Visible : boolean`

### Bind

- `bind:Delete()->void` removes it. bind:SetEnabled(on): pauses it (an active Hold / Toggle bind ends).
- `bind:SetEnabled(on)->void` Turn the bind on or off without removing it.
- `bind:IsActive()->boolean` true while a Hold bind is held or a Toggle bind is on.
- `bind:SetActive(on)->void` switches a Toggle bind by code (runs bindstart / bindend).
- `bind:Trigger()->void` runs bindstart now, as if the key was pressed.
- `bind:SetKey(key)->void` moves the bind to another key or mouse button.
- `Key, Name, BindType : string`
- `KeyCode : Enum.KeyCode`
- `Enabled, Active : boolean`
- `Presses : number`

### Block

- `X : number` block coordinates (also .Y and .Z, whole numbers).
- `Position : Vector3` the block corner (X, Y, Z). The center is Position + Vector3.new(0.5, 0.5, 0.5).
- `Id : string` "minecraft:stone".
- `Name : string` the name shown in game ("Stone").
- `Air : boolean` true for air.
- `Hardness : number` how long it takes to mine (-1 = unbreakable).
- `Tool : string` the tool that mines it fastest ("pickaxe", "axe", "shovel", "hoe" or "none").
- `ToolTier : string` the lowest tier that drops it ("wood", "stone", "iron", "diamond").
- `RequiresTool : boolean` true when it drops nothing without the right tool.
- `Transparency : number` 0-1, settable: makes the block see-through on your screen only.
- `Deleted : boolean` true after block:Delete() (hidden on your client).
- `Faces : list of Face` the 6 sides: Top, Bottom, North, South, East, West. Loop: for i, face in block.Faces do ... end
- `VisibleFaces : list of Face` only the faces your eyes can see, the most visible first.
- `BestFace : Face or nil` the most visible face (nearest on a tie); nil when you cannot see the block.
- `IsVisible : boolean` true when your eyes see any part of the block (blocks in the way hide it).
- `State : table` block state properties ({facing = "north", half = "top"...}).
- `Solid : boolean` true for solid blocks. Also FullBlock, Liquid, Fluid, Replaceable.
- `Light : number` light level here; also SkyLight, BlockLight, LightEmission, CanSeeSky.
- `Exposed : boolean` true when at least one side touches air.
- `Biome : string` the biome id at the block.
- `RedstonePower : number` redstone power it gets (0-15); Powered = power above 0.
- `Item : string` the item id of the block.
- `DropsWithHeldItem : boolean` true when the held item makes it drop.
- `BlastResistance : number` explosion resistance. Also Friction, SpeedFactor.
- `Collision : boolean` true when it has a collision box; CollisionBox gives its size.
- `HasBlockEntity : boolean` chests, furnaces, signs...; BlockEntity holds its data.
- `SignText : table or nil` signs: {Front = {4 lines}, Back = {4 lines}}.
- `block:ResetTransparency()->void` Make the block look normal again after SetTransparency.
- `block:Delete()` Hide the block on your screen and walk through it. The server keeps it. Undo with UnDelete.
- `block:UnDelete()` Bring back a block hidden with Delete.
- `block:Refresh()->Block` Read the block again at the same coordinates and return this object.
- `block:Highlight(color)->void` Draw an outline around the block until Unhighlight. Color is optional.
- `block:Unhighlight()->void` Remove the outline.
- `block:Interact()->boolean, string` Right-click the block, e.g. open a chest or press a button.
- `block:GetBreakTime()->number?` seconds to mine it with the held item (nil = can't be mined).
- `block:PacketMine(extraTicks?)` block:PacketMine(extraTicks?) sends START, then STOP only for slower blocks. A change of tool or target aborts the pending dig. Returns true if the client observes air within two ticks of the last packet. A fast generator can replace the block before this is visible. Call again on a fresh block to send a new START.
- `block:PacketMineStart()->void` block:PacketMineStart() sends a single START immediately. Repeat START for every new one-hit block. If you just changed hotbar slots, waitTicks(1) first so the server knows which item you hold.
- `block:PacketMineStop()->void` Send the packet that finishes digging this block.
- `block:PacketMineAbort()->void` Send the packet that cancels digging this block.
- `block:Place(options?)->boolean, string` places the held block here. Against a neighbouring block, or right in the air when there is none (airplace). options: {Face = "up" | "down" | "north" | "south" | "east" | "west", Offhand = true, Airplace = false (only against a block), Swing = false (no hand swing)}. The server still checks the reach.
- `block:Break(timeout?)` whether the client sees air after mining for at most timeout seconds (default 10). The client can predict removal before the server replies. Changing the tool or target aborts the attempt.
- `block:DistanceTo(o)->number` Distance in blocks to a position, block or entity.
- `block:GetNeighbor(face)->Block` Adjacent block in the given direction, for example "north".
- `block:GetNeighbors()->table` Map with keys up, down, north, south, east and west.
- `block:Above()->Block` The block above this one.
- `block:Below()->Block` The block below this one.
- `block:Undelete()` Alias of UnDelete.
- `Y, Z, SkyLight, BlockLight, LightEmission, Friction, SpeedFactor : number`
- `FullBlock, Liquid, Replaceable, CanSeeSky, Powered : boolean`
- `Fluid : string`
- `BlockEntity : string?`
- `CollisionBox : table?`

### BossBar

- `bossBar:Remove()` Remove this local bar.
- `bossBar:Destroy()` Alias of Remove.
- `Name, Color, Overlay : string`
- `Progress : number`

### Camera

- `Position, LookVector : Vector3`
- `Yaw, Pitch, FieldOfView : number`
- `Perspective : Enum.Perspective`

### Color3

- `Color3.new(r, g, b)->Color3` Color from red, green and blue, each 0 to 1.
- `Color3.fromRGB(r, g, b)->Color3` Color from red, green and blue, each 0 to 255.
- `Color3.fromHex(hex)->Color3` Color from text such as "#3DDC84".
- `Color3.fromInt(n)->Color3` Color from a number such as 0x3DDC84.
- `Color3.fromHSV(h, s, v)->Color3` Color from hue, saturation and value, each 0 to 1.
- `color3:Lerp(o, t)->Color3` A color between this one and another. 0 is this one, 1 the other.
- `color3:ToHex()->string` The color as text such as "#3DDC84".
- `R, G, B : number`

### Connection

- `connection:Disconnect()` Stop listening. Calling this again is safe.
- `Connected : boolean`

### Dialog

- `Id : number` its number; DialogService.Get().LocalId is the same while it is open.
- `ButtonClicked : event` (label, values) when one of its buttons is pressed; values = {key = value} of the inputs.
- `Closed : event` fires once when it closes (button, Esc, another screen, dialog:Close()).
- `dialog:IsOpen()->boolean` true while your dialog is on screen.
- `dialog:Close()` closes it (no button runs).

### Drawing

- `drawing:Remove()` Remove this 3D drawing.
- `drawing:Destroy()` Alias of Remove.
- `Color : Color3`
- `Transparency, FillTransparency, Thickness, MaxDistance : number`
- `Size : Vector3`
- `Visible, AlwaysOnTop : boolean`
- `From, To, Target : Vector3, Block, Entity or string`

### Entity

- `Id : number` the entity id in this world.
- `Name : string` its name ("Zombie", a player name, a custom name).
- `Type : string` "minecraft:zombie".
- `TypeName : string` "Player", "Monster", "Animal", "Villager", "Item", "Experience", "Projectile", "Vehicle" or "Other".
- `Position : Vector3` feet position (also .X, .Y, .Z).
- `EyePosition : Vector3` eye position.
- `Health : number` health (also MaxHealth, HealthPercent, Absorption).
- `Distance : number` distance from you; HorizontalDistance ignores height.
- `IsPlayer : boolean` true for players; IsLocalPlayer for you.
- `Yaw : number` where it looks (also Pitch, HeadYaw, BodyYaw, LookVector).
- `Alive : boolean` false once it died or was removed.
- `UUID : string` its UUID.
- `Hitbox : Hitbox` its box on your client: Size, Offset, Visible, Color... (see the guide, Hitboxes).
- `Faces : list of Face` the 6 sides of its box. Loop: for i, face in entity.Faces do ... end
- `VisibleFaces : list of Face` only the sides your eyes can see (blocks in the way hide them), the most visible first.
- `BestFace : Face or nil` the most visible side; nil when a wall hides the whole entity.
- `IsVisible : boolean` true when your eyes see any part of it.
- `CanSee : boolean` true when it can see you (the game's line of sight check).
- `Size : Vector3` box size; BoundingBox has Min and Max.
- `Velocity : Vector3` movement per tick; Speed is its length in blocks per second.
- `OnGround : boolean` also Sprinting, Sneaking, Swimming, InWater, InLava, OnFire, Invisible, Glowing, Riding, Sleeping, FallFlying, Climbing.
- `Hostile : boolean` true for monsters that attack you; Aggressive, Leashed, Persistent for mobs.
- `Armor : table` {Head, Chest, Legs, Feet} items; also ArmorValue, MainHand, OffHand.
- `Effects : list` {Id, Level, Duration} of its potion effects.
- `Attributes : table` MaxHealth, MovementSpeed, AttackDamage, Armor, ArmorToughness, KnockbackResistance, Scale, EntityReach.
- `Ping : number` players: latency in ms; also TabName, SkinModel, IsFriend, HeldSlot, Gamemode.
- `Tamed : boolean` wolves, cats, parrots; also Sitting, OwnedByMe.
- `OwnerName : string` projectiles: who shot it; OwnerId, MyProjectile.
- `Item : table` an item on the ground: {Id, Name, Count...}; ItemAge, PickupDelay. XP orbs have XP.
- `entity:Refresh()->boolean` Refresh this entity in place. False means it could no longer be found.
- `entity:ResetData(dataType)` undo what code changed on this entity (Enum.DataType.Hitbox, "Glow", "Highlight", "Billboard", "All").
- `entity:IsAlive()->boolean` false for a dead or unloaded entity.
- `entity:Attack()->void` Hit the entity with the held item.
- `entity:Interact()->boolean, string` Right-click the entity, e.g. trade with a villager.
- `entity:LookAt(speed)` Turn your view toward the entity.
- `entity:Highlight(color)->void` Draw an outline around the entity until Unhighlight. Color is optional.
- `entity:Unhighlight()->void` Remove the outline.
- `entity:Glow(on, color?)->void` the glow outline, seen through walls. With a color (Color3) the outline has that color (Chams).
- `entity:GetExplosionDamage(pos, power)->number` damage an explosion at pos would do to this entity (see WorldService).
- `entity:DistanceTo(o)->number` Distance in blocks to a position, block or entity.
- `entity:PredictPosition(seconds?)->Vector3` entity:PredictPosition(seconds): where the entity will be if it keeps its velocity (for aiming at moving targets).
- `entity:IsLookingAt(target?, maxAngle?)->boolean` true when the entity looks at target (a position, block or entity; you by default) within maxAngle degrees (default 15).
- `X, Y, Z, MaxHealth, HealthPercent, Absorption, HorizontalDistance, Pitch, HeadYaw : number`
- `BodyYaw, Speed, ArmorValue, EyeHeight, FireTicks, FallDistance, Age, HurtTime : number`
- `DeathTime : number`
- `ClassName, DisplayName : string`
- `CustomName, Team, Profession, SkinModel, Gamemode, TabName : string?`
- `Level, Vehicle, OwnerId, HeldSlot, ItemAge, XP : number?`
- `Ghost, IsBaby, UsingItem, Blocking, Aggressive, Leashed, Persistent, Sitting : boolean?`
- `OwnedByMe, IsFriend, MyProjectile, PickupDelay : boolean?`
- `Passengers, MainHand, OffHand : table?`
- `IsLocalPlayer, Sprinting, Sneaking, Swimming, InWater, InLava, OnFire, Invisible : boolean`
- `Glowing, Riding, Sleeping, FallFlying, Climbing, Silent, NoGravity, HitboxModified : boolean`
- `LookVector : Vector3`
- `BoundingBox : table`

### Event

- `event:Cancel()->boolean` event:Cancel() / event:UnCancel() / event:IsCancelled(): the same as the EventService functions.
- `event:UnCancel()->boolean` Undo a cancellation. A delayed call may replay an action while its stored data is available.
- `event:IsCancelled()->boolean` Read the cancellation state for this dispatch.
- `Cancelable, Cancelled : boolean`
- `Name, Value, EnumType : string`
- `Time : number`
- `Id, Amount, Health, OldHealth, Slot, From, ContainerId : number?`
- `Type : Enum.Events or string`
- `Data : any`
- `Entity : Entity?`
- `Block, Against : Block?`
- `Position, Velocity : Vector3?`
- `Item : Item?`
- `Target : Entity, Block or nil`
- `Inventory : table?`
- `Message, Sender, Hand, Face, Action, Screen, Title : string?`
- `Button : string or number`
- `On, All, ByServer : boolean?`

### Face

- `Name : string` "Top", "Bottom", "North", "South", "East" or "West".
- `Direction : string` "up", "down", "north", "south", "east" or "west" (as block:Place's Face).
- `Normal : Vector3` the direction the face points to, e.g. (0, 1, 0) for Top.
- `Center : Vector3` the middle of the face (also .Position).
- `Size : Vector3` its size, 0 across the face: Top of a full block = (1, 0, 1), of a slab too.
- `Area : number` width x height in blocks.
- `IsVisible : boolean` your eyes see part of it: rays to 9 points on it, blocks in the way hide it.
- `VisibleAmount : number` 0-1, how much of it you see (the part of the 9 points that are seen).
- `IsFacingYou : boolean` it points towards your eyes (a face pointing away can never be seen).
- `IsExposed : boolean` no full block is glued to it (false = it can never be seen).
- `IsOnScreen : boolean` its aim point is inside the screen; ScreenX and ScreenY give where.
- `Distance : number` from your eyes to its aim point.
- `InReach : boolean` its visible part is within your reach (blocks: mining reach; entities: attack reach).
- `AimPoint : Vector3` a point on its visible part (the center when nothing is visible).
- `X : number` X, Y, Z = AimPoint, so CameraService.LookAt(face) aims at the part you can see.
- `Block : Block or nil` the block it belongs to (nil for an entity face).
- `Entity : Entity or nil` the entity it belongs to (nil for a block face).
- `face:LookAt(speed?)` turns the camera to the face's AimPoint (speed as CameraService.LookAt).
- `face:SilentLookAt(seconds?, speed?)` the player (not the camera) turns to the AimPoint, see CameraService.SilentLookAt.
- `Y, Z, ScreenX, ScreenY : number`
- `Position : Vector3`

### GhostInventory

- `SlotClicked : Signal` event (slot, button, mode)
- `PlayerSlotClicked : Signal` event (slot, button, mode)
- `ghostInventory:Close()->void` Close the local menu.
- `ghostInventory:IsOpen()->boolean` True while the local menu is on screen.
- `Id, Rows : number`
- `Slots : table`
- `Closed : Signal`

### Hitbox

- `hitbox:Reset()` Restore the original box.
- `hitbox:ResetSize()` Restore the original dimensions.
- `hitbox:SetSize(size)` Set dimensions with a Vector3.
- `hitbox:Show(color?)` Show the box locally.
- `hitbox:Hide()` Hide the box.
- `Size, Offset, Position : Vector3`
- `Visible, IsModified : boolean`
- `Color : Color3`
- `Transparency, Rotation, LineWidth : number`

### HttpRequest

- `Status : string` Pending, Completed, Failed or Cancelled.
- `httpRequest:Cancel()->boolean` Discard a pending request. True on successful cancellation.
- `httpRequest:Poll()->HttpResponse?` Response or nil while pending.
- `httpRequest:Await()->HttpResponse` Yield until completion or cancellation.

### HttpResponse

- `Encoding : string?` utf-8 or base64.
- `ByteLength : number` Raw response size in bytes.
- `Cancelled : boolean?` True on cancellation.
- `httpResponse:ReadBytes(first?, count?)->string` Binary responses only. Raw string starting at byte 1 by default, up to 65536 bytes per call.
- `Success : boolean`
- `StatusCode : number`
- `StatusMessage, Body : string`
- `Headers : table`

### Inst

- `RememberPosition : boolean or string` Set this on a Frame or ScrollingFrame after Position. Dragging saves its position under a per-script key. Use a string key, true for the current Name or false to disable saving.
- `Tooltip : string` Plain text shown when the pointer rests on this UI element. Use an empty string to hide it.
- `MouseButton2Down : Signal` event (x, y)
- `CanvasHeight : number` ScrollingFrame content height in pixels. Zero uses measured children.
- `TabIndex : number` Integer Tab order, lowest first. Zero is the default. Negative values skip Tab navigation.
- `SelectionStart : number` TextBox anchor. One-based Unicode code point position.
- `CursorPosition : number` TextBox caret. One-based Unicode code point position. Read both ends with GetSelection().
- `ClassName : string` LocalGui, MinecraftGui, WorldGui, Frame, TextButton...
- `Parent : Inst?` a gui, an element, game.UserInterface or nil
- `BackgroundTransparency : number` 0-1
- `Transparency : number` 0-1 (same as BackgroundTransparency)
- `Style : string` "Minecraft", "Local" or "" (like the parent)
- `TextTransparency : number` 0-1
- `Value : number or boolean` Slider number, Toggle / Checkbox boolean
- `Min : number` Slider
- `Max : number` Slider
- `Step : number` Slider
- `Options : string[]` Dropdown: list of strings
- `Selected : string` Dropdown: chosen option
- `Item : string` ItemIcon: item id
- `CanvasPosition : number` ScrollingFrame scroll
- `ShowOn : Enum.ShowOn or table` gui: Enum.ShowOn or a table of several
- `Enabled : boolean` gui: boolean
- `DisplayOrder : number` gui: number
- `Adornee : Block, Entity or Vector3` WorldGui: entity, block, Vector3 or nil
- `StudsOffset : Vector3` WorldGui: height above the target
- `MaxDistance : number` WorldGui: blocks
- `CornerRadius : UDim` Corner: UDim
- `Color : Color3` Stroke: Color3
- `Thickness : number` Stroke: number
- `StartColor : Color3` Gradient: Color3
- `EndColor : Color3` Gradient: Color3
- `StartTransparency : number` Gradient: 0-1
- `EndTransparency : number` Gradient: 0-1
- `Rotation : number` Gradient: degrees
- `Padding : UDim` ListLayout: UDim
- `FillDirection : Enum.FillDirection` ListLayout: Enum.FillDirection
- `PaddingLeft : UDim` Padding: UDim
- `PaddingTop : UDim` Padding: UDim
- `PaddingRight : UDim` Padding: UDim
- `PaddingBottom : UDim` Padding: UDim
- `AbsolutePosition : Vector2` Vector2 on screen
- `AbsoluteSize : Vector2` Vector2 on screen
- `Activated : Signal` event () Fires when the user activates the button.
- `MouseButton1Down : Signal` event (x, y)
- `FocusLost : Signal` event (enterPressed)
- `Toggled : Signal` event (value) Fires with the new boolean when the switch changes.
- `ValueChanged : Signal` event (value)
- `SelectionChanged : Signal` event (option, index)
- `Changed : Signal` event (propertyName)
- `Scrolled : Signal` event (position)
- `inst:Destroy()->void` Destroy the instance and its descendants. Use IsDestroyed before accessing a stale reference.
- `inst:GetChildren()->Inst[]` List of the direct children.
- `inst:GetDescendants()->Inst[]` List of all children, their children and so on.
- `inst:FindFirstChild(name, recursive?)->Inst?` First child with this Name, or nil. Pass true to search deeper.
- `inst:FindFirstChildOfClass(cls)->Inst?` First child of this class, or nil.
- `inst:WaitForChild(name, timeout?)->Inst?` Wait until a child with this Name exists and return it. Returns nil after the timeout.
- `inst:ClearAllChildren()->void` Destroy every child.
- `inst:IsA(cls)->boolean` IsA("Frame"), IsA("Gui") (LocalGui / MinecraftGui / WorldGui), IsA("Element") (anything drawn inside a gui), IsA("Modifier") (Corner, Stroke, Gradient, Padding), IsA("Instance") (everything).
- `inst:GetProperties()->table` every property and its value (a copy).
- `inst:GetFullName()->string` Path of names from the root, separated by dots.
- `inst:GetPropertyChangedSignal(prop)->Signal` Get a Signal for one property. Read its new value from the instance in the callback.
- `inst:GetVisibleRows(rowHeight, count, overscan?)->first, last` the inclusive one-based range of fixed-height rows in a ScrollingFrame, or 1, 0 before layout or when empty. Set CanvasHeight to rowHeight * count.
- `inst:IsFocused()->boolean` true if this control has keyboard focus.
- `inst:GetSelection()->number, number, string` anchor, cursor and selected text. Positions start at 1 and count Unicode code points.
- `inst:SelectText(anchor, cursor?)->void` selects up to but excluding cursor. A single position collapses the selection.
- `inst:CaptureFocus()->void` gives an interactive control keyboard focus.
- `inst:ReleaseFocus()->void` releases this control's keyboard focus.
- `inst:IsDestroyed()->boolean` True after Destroy.
- `inst:Clone()->Inst` Copy the element with its children. Set Parent to show it.
- `inst:Remove()` Alias of Destroy.
- `AlwaysOnTop, ClearTextOnFocus, Visible, Draggable, Active, ClipsDescendants : boolean`
- `TextWrapped, AutoButtonColor : boolean`
- `Image, ScaleType, Name, Text, PlaceholderText : string`
- `ImageColor, BackgroundColor, BorderColor, TextColor, AccentColor : Color3`
- `ImageTransparency, BorderSize, ZIndex, LayoutOrder, TextSize : number`
- `MouseButton2Up, MouseButton1Click, MouseButton2Click, MouseButton1Up, MouseEnter : Signal`
- `MouseLeave, Focused, DragEnded, Destroying : Signal`
- `Size, Position : UDim2`
- `AnchorPoint : Vector2`
- `TextXAlignment : Enum.TextXAlignment`
- `TextYAlignment : Enum.TextYAlignment`

### Item

- `Slot : number` 1-9 hotbar, 10-36 backpack, 37 feet, 38 legs, 39 chest, 40 head, 41 offhand. Menu items use 1-based menu slots instead.
- `MenuId : number or nil` ID of the menu that supplied this item, including empty slots.
- `PlayerSlot : boolean or nil` true for a menu slot backed by the player inventory. Use InventoryService.GetPlayerSlot(Slot) for its player index.
- `Id : string` "minecraft:diamond_sword".
- `Name : string` the name shown (a custom name when it has one; HasCustomName).
- `Count : number` how many in the stack; MaxStack is the most a stack holds.
- `Empty : boolean` true for an empty slot.
- `Key : string` the same for items with the same id and data (name, lore, enchantments); durability does not count.
- `Durability : number` uses left; MaxDurability, Damage, DurabilityPercent, Unbreakable.
- `ToolType : string` "pickaxe", "axe", "shovel", "hoe", "sword" or "none"; Kind is a wider kind ("bow", "food"...).
- `Enchantments : table` Maps enchantment IDs to levels. Use EnchantService.GetEnchantments for a list.
- `Lore : list of string` its lore lines.
- `Food : table or nil` {Nutrition, Saturation, CanAlwaysEat} for food.
- `AttackDamage : number` also AttackSpeed.
- `EquipSlot : string` armour: "Head", "Chest", "Legs", "Feet"; ArmorValue, ArmorToughness.
- `IsBlock : boolean` true for blocks you can place; BlockId is the block.
- `Effects : list` potions and tipped arrows: {Id, Level, Duration}.
- `Contents : list` shulker boxes and bundles: the stacks inside.
- `Cooldown : number` 0-1, the item cooldown (ender pearls, shields...).
- `Components : table` every data component as text; CustomData is the custom_data tag.
- `item:IsDamageable()->boolean` Durability: item.Durability (uses left), item.MaxDurability, item.Damage and item.DurabilityPercent are fields. item:GetDurability() -> left, max, percent (nil for items that do not wear out or are unbreakable). item:IsDamageable(), item:IsLowDurability(percent?) (default 10 %).
- `item:GetDurability()->left, max, percent or nil` Uses left, the maximum and percent left. Nil for items that do not wear out.
- `item:IsLowDurability(percent?)->boolean` True at or under this percent of durability (10 by default).
- `item:Drop(all?)` throws one item or the whole stack from its slot. Returns whether the click was sent.
- `item:Equip(hotbar)` Put the item in your hand.
- `item:MoveTo(slot, count)` Move the item to another slot.
- `item:CountAll()->number` How many of this item you carry in total.
- `item:IsArmor()->boolean` True for armor.
- `item:IsFood()->boolean` True for food.
- `item:IsTool()->boolean` True for tools.
- `item:IsWeapon()->boolean` True for weapons.
- `item:Select()` puts it in your hand (hotbar slot, or swaps it into the hotbar). Returns true when it is held.
- `item:Interact()` selects it and uses it (right click).
- `item:Hit()` selects it and attacks with it (left click).
- `item:InteractStart()` selects it and starts holding use (bow, food, shield).
- `item:InteractStop()` lets go of use.
- `item:Refresh()->Item` the item in its slot now.
- `MaxStack, MaxDurability, Damage, DurabilityPercent, AttackSpeed, RepairCost : number`
- `ArmorValue, ArmorToughness, UseTicks, ChargeTicks : number`
- `HasCustomName, Unbreakable, Glint, Enchantable, Stackable, Charged : boolean`
- `Kind, BlockId, ToolTier, Rarity : string`
- `CustomData : string?`

### JavaObject

Java proxy returned by ModService.

- `javaObject:Call(name, ...)`
- `javaObject:Get(field)`
- `javaObject:Set(field, value)`
- `javaObject:GetClassName()`
- `javaObject:ToString()`
- `javaObject:IsClass()`
- `javaObject:GetMembers()`
- `javaObject:ToTable()`
- `javaObject:Release()`

### LocalEffect

- `Handle : number` this sound or particle's ID. Stays available after Remove for OnEnded comparisons.
- `localEffect:Remove()` stops this local sound or particle. Returns false if it has already ended or been removed.

### LocalPlayer

- `Name, Gamemode : string`
- `Position, Velocity : Vector3`
- `Id, Health, MaxHealth, Food, Hunger, Saturation, Level, Armor, Yaw, Pitch : number`
- `SelectedSlot : number`
- `OnGround, Flying, Sprinting, Sneaking : boolean`

### Model

- `Name : string` the name of the loaded model.
- `VertexCount : number` number of vertices in the mesh.
- `TriangleCount : number` number of triangles in the mesh.
- `Size : Vector3` width, height and depth before scaling or rotation.
- `BoundsMin : Vector3` minimum coordinates of the loaded triangles in model space.
- `BoundsMax : Vector3` maximum coordinates of the loaded triangles in model space.
- `model:AttachTo(entity, part, opts?)->Attachment` a local Attachment. Use Services.Players.LocalPlayer or another entity and Enum.BodyPart.Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back. Options are Offset (Vector3 in blocks), Rotation (Vector3 in degrees), Scale (0.000001 to 1024), Color (Color3), Transparency (0-1) and HideInFirstPerson (default true). FitEquipment adds room for worn gear. HideWhenSleeping hides the model during sleep. Both default to false. The living target must support render layers. The attachment follows its UUID across respawns and portals. Positive Y is up, positive Z is forward. Each Offset component must be between -1024 and 1024 blocks.
- `model:GetAnimationProgress()->AnimationProgress?` Name, Time and Duration in seconds, Progress (0 to 1), Loop, Speed, Playing and Finished. Returns nil in the rest pose, including after StopAnimation().
- `model:GetAnimationEndedSignal()->Signal` a Signal that fires with the clip name on natural completion. Connect before PlayAnimation. Pausing and stopping do not fire it. Loops only end for zero-duration clips. Wait returns no values on stop, death or world change. Unload disconnects the signal.
- `model:GetAnimations()->AnimationClip[]` a list of {Name, Duration} clips in seconds, empty for a static model.
- `model:PlayAnimation(name, loop?, speed?)->void` restarts a GLB clip on every attachment of this model. Returns nothing. Loop defaults to true. Speed defaults to 1, with 0 for pause and 16 for the maximum speed.
- `model:SetAnimationSpeed(speed)->void` changes playback without restarting the current clip. Use 0 to pause or 1 to resume. Accepts 0 to 16. Returns nothing.
- `model:StopAnimation()->void` restores the rest pose on every attachment of this model. Returns nothing.
- `model:Unload()->void` Detach all instances and release the model. Safe to repeat.

### Packet

- `Direction : string` Incoming or Outgoing.
- `packet:Get(field)->any?` Read one field of the packet by name.
- `packet:Set(field, value)` Change one field before the packet goes on.
- `packet:Cancel()` the packet is dropped (not sent / not handled by the game). A held packet is thrown away.
- `packet:IsCancelled()->boolean` True when a hook stopped this packet.
- `packet:ToString()->string` The packet as readable text with all its fields.
- `packet:Hold()->Packet` stop the packet and keep it until packet:Send(). Call it inside the hook. Put packets in a table to send them together later. Clear, a disconnect or changing servers forgets them unsent.
- `packet:Send()->boolean` let a held packet go now, with changes made by Set before Hold. Works once. Returns false if it is already gone.
- `packet:Delay(seconds)->Packet` stop the packet and send it by itself after this time. Call it inside the hook.
- `Id : number`
- `Class, Name : string`
- `Fields : table`

### PacketHook

- `packetHook:Unhook()` Remove the hook. Clear does this for you.
- `packetHook:SetEnabled(on)` Pause the hook with false, resume it with true.
- `Id, Count, Cancelled : number`
- `Direction, Filter : string`
- `Enabled : boolean`

### PacketInfo

- `Direction : string` in or out.
- `Id : number?` Available during capture. Check IsKept before use.
- `Name : string`
- `Blocked, Modified : boolean`

### PacketRecord

- `Direction : string` Incoming or Outgoing.
- `Id, Time : number`
- `Name, Class : string`
- `Blocked, Modified : boolean`

### RaycastResult

- `Position : Vector3`
- `Distance : number`
- `Face : string?`
- `Entity : Entity?`
- `Block : Block?`
- `Hit : Block or Entity`

### Rule

- `rule:Remove()->boolean` the item looks normal again.
- `rule:Destroy()` Alias of Remove.
- `Id : number`
- `Source : string`

### SavedScreen

- `savedScreen:Restore()->boolean` show the window again without asking the server. Returns false after changing worlds or dying. The server does not reopen it. If the server closed the container meanwhile, clicks in it do nothing there.
- `savedScreen:Discard()->void` forget the window. One script can keep 16.
- `Id, ContainerId : number`
- `Title : string`

### Signal

- `Signal.new(onFirstConnect?)->Signal` Create a local signal. The optional initializer runs on the first connection.
- `signal:Connect(fn)->Connection` Register fn and return a Connection. Call Connection:Disconnect to release it.
- `signal:Once(fn)->Connection` Disconnect immediately before the first callback. Returns a Connection.
- `signal:Wait(timeout?)->... or nil` Yield until the next event and return its arguments. Timeout is in seconds.
- `signal:Fire(...)->void` Notify all current connections with the supplied arguments.
- `signal:DisconnectAll()->void` Remove all listeners from this signal. The signal can be used again.
- `signal:HasConnections()->boolean` True while at least one callback is connected.

### Tween

- `Completed : Signal` event (state)
- `tween:Play()->void` Start the transition.
- `tween:Cancel()->void` Stop the transition where it is.
- `tween:Pause()` Alias of Cancel.

### UDim

- `UDim.new(scale, offset)->UDim` One size: a part of the parent (0 to 1) plus pixels.
- `Scale, Offset : number`

### UDim2

- `UDim2.new(xs, xo, ys, yo)->UDim2` Width and height, each a part of the parent (0 to 1) plus pixels.
- `UDim2.fromOffset(x, y)->UDim2` Size or position in pixels.
- `UDim2.fromScale(x, y)->UDim2` Size or position as parts of the parent, 0 to 1.
- `uDim2:Lerp(o, t)->UDim2` A value between this one and another. 0 is this one, 1 the other.
- `X, Y, Width, Height : UDim`

### Vector2

- `Vector2.new(x, y)->Vector2` Build a 2D vector from X and Y.
- `vector2:Lerp(o, t)->Vector2` A point between this one and another. 0 is this one, 1 the other.
- `X, Y, Magnitude : number`

### Vector3

- `Vector3.new(x, y, z)->Vector3` Build a 3D vector from X, Y and Z coordinates.
- `vector3:Dot(o)->number` Dot product with another vector.
- `vector3:Cross(o)->Vector3` Cross product with another vector.
- `vector3:Lerp(o, t)->Vector3` A point between this one and another. 0 is this one, 1 the other.
- `vector3:DistanceTo(o)->number` Measure straight-line distance to another Vector3.
- `vector3:Floor()->Vector3` The same vector with whole numbers, rounded down.
- `X, Y, Z, Magnitude : number`
- `Unit : Vector3`

### math

- `math.clamp(x, lo, hi)->number` math.clamp(x, min, max), math.round(x) (halves away from zero), math.sign(x) (-1, 0 or 1), math.lerp(a, b, t).
- `math.round(x)->number` Round to the nearest whole number.
- `math.sign(x)->number` -1, 0 or 1 for a negative number, zero or a positive number.
- `math.lerp(a, b, t)->number` A number between a and b. 0 gives a, 1 gives b.

### string

- `string.split(s, sep?, maxsplit?)->string[]` string.split(s, sep?, maxsplit?) returns parts between literal separators (default ","). "a,,b" gives {"a", "", "b"}. A nonnegative maxsplit leaves the remaining text in the last part.
- `string.trim(s)->string` Remove spaces at both ends.
- `string.startswith(s, prefix)->boolean` True when the text begins with this.
- `string.endswith(s, suffix)->boolean` True when the text ends with this.
- `string.contains(s, text)->boolean` plain find, no patterns.
- `string.removeformat(s)->string` Remove Minecraft color codes.
- `string.getnumber(s, index?)->number?` First number in the text, or nil. Pass index for a later one.
- `string.getnumbers(s)->number[]` every number in the text, in order.
- `string.removetextnbt(s)->string` Alias of removeformat.

### table

- `table.find(t, value, init?)->number?` index of value in the list part, or nil.
- `table.clear(t)->void` removes every key.
- `table.clone(t)->table` a shallow copy (same metatable).
- `table.deepclone(t)->table` a copy with nested tables copied too.
- `table.create(n, value?)->table` a list of n copies of value.
- `table.pack(...)->table` table.pack(...) stores the exact argument count in n, including trailing nils.
- `table.keys(t)->table` table.keys(t), table.values(t), table.count(t) (all keys, not just the list part).
- `table.values(t)->table` List of all values.
- `table.count(t)->number` Number of entries, with any kind of key.
- `table.map(t, fn)->table` table.map(t, fn), table.filter(t, fn): new lists; fn(value, index).
- `table.filter(t, fn)->table` List of the values for which fn returns true.
- `table.reverse(t)->table` a new list in reverse order.

## Returned tables

These names describe ordinary tables. A question mark means the value can be nil. Use the original snapshot for actions. A copy loses context. After a menu, world, stack or target change, read again and check the new target before acting. For (offset?, limit?) reads, start at 0 and use nextOffset until nil, even after an empty page. Outside a world the page is nil. A third result scan_limit marks the 65536-entry scan cap.

- `AttributeValue` Base, Value: number
- `AttributeRow` Id: number / UUID, Type: string / Attributes: table<string, AttributeValue> / Truncated: boolean?
- `EffectRow` Id: number / UUID, Type: string / Effects: EffectInfo[] / Truncated: boolean?
- `EffectInfo` Id, Name, Category: string / Level, Amplifier, Duration, Ticks: number / Infinite, Ambient, Visible, Beneficial: boolean / Color: Color3
- `RespawnPoint` Dimension: string / Position: Vector3 / X, Y, Z, Yaw, Pitch: number
- `TickState` TickRate, StepsRemaining: number / Frozen, RunsNormally: boolean
- `DamageSource` Source: string / EntityId: number / CauseId, DirectId: number? / Position: Vector3? / DamageType: string?
- `HurtNotice` Source, DamageType: string / EntityId: number / CauseId, DirectId: number? / Position: Vector3? / Truncated: boolean
- `PickupNotice` Source: string / ItemEntityId, CollectorId, Count: number / Truncated: boolean
- `BlockUpdates` Source: string / Tick: number / Truncated: boolean / Positions: Vector3[]
- `AnimationClip` Name: string / Duration: number
- `AnimationProgress` Name: string / Time, Duration, Progress, Speed: number / Loop, Playing, Finished: boolean
- `CommandNode` Name, Kind: string / Executable: boolean / Children: number / Redirect, ArgumentType: string? / Examples: string[]?
- `CommandResult` Count, First, Revision: number / Items: Suggestion[] / Truncated: boolean?
- `DeletedLine` Id, Text: string / AddedTick: number
- `RecipeChanges` Added, Updated, Removed: number[] / Truncated: boolean
- `AdvancementChanges` Added, Updated, Removed: string[] / Truncated: boolean
- `ScriptProfile` Name, Status: string / Execution, MemoryKiB, EventsDropped: number / Enabled: boolean / Callbacks: CallbackStats[]
- `CallbackStats` Callback: string / Resumes, TotalMs, MeanMs, MaxMs: number
- `EntityState` UUID, Pose: string / Vehicle: string? / Id: number / Alive: boolean / Passengers: string[] / Health, Absorption: number? / Equipment, Effects: table?
- `ContainerInfo` Id, SlotCount: number / Type, Title: string / IsPlayerInventory, Ghost: boolean
- `SignEditor` Position: Vector3 / Side: string / MaxWidth: number / Lines: string[]
- `MovementFlags` OnGround, InWater, InLava, InWeb, Climbing, Riding, Flying, Gliding, Sprinting: boolean
- `WorldBorder` MinX, MaxX, MinZ, MaxZ, CenterX, CenterZ, Size, TargetSize, WarningBlocks: number / Status: string
- `WorldBounds` MinY, MaxY, SeaLevel, LogicalHeight, CoordinateScale, AmbientLight: number / Border: WorldBorder / Dimension: string / HasSkyLight, HasCeiling, HasFixedTime: boolean
- `SignSide` Lines: string[] / Color: string / Glowing: boolean
- `BlockEntityData` Type: string / Front, Back: SignSide? / Waxed, HasBook, Shaking: boolean? / Page, PageCount, Ticks: number? / Patterns: table[]? / BaseColor, Title, Author, Text, Owner, NoteSound, Direction: string?
- `Precipitation` Rain, Thunder: number / Precipitation: string
- `Weather` Rain, Thunder, BaseTemperature, Grass, Foliage, Water, SunAngle, MoonAngle, Clock, OverworldClock, GameTime: number / Precipitation, BiomePrecipitation: string / Sky, Fog, WaterFog: RGB
- `RGB` R, G, B: number
- `DisplayInfo` Width, Height, UiWidth, UiHeight, GuiScale, Resources: number / Language: string / Packs: string[]
- `TextLayout` Width, Height, LineHeight: number / Widths: number[] / Lines: string[]
- `CameraMatrices` Position: Vector3 / Rotation, ViewProjection: number[]
- `ScoreRow` Owner, Text, ScoreText: string / Score: number / Hidden: boolean
- `TeamRow` Name, DisplayName, Prefix, Suffix, Color: string / Players: string[]
- `ObjectiveRow` Name, DisplayName, Criteria, RenderType: string / Slots: string[]
- `SoundData` Id, Category: string / Volume, Pitch, X, Y, Z, Distance: number / Relative, Loop: boolean
- `ParticleData` Id: string / X, Y, Z, DX, DY, DZ: number
- `LevelChange` Dimension: string
- `ChunkChange` Dimension: string / ChunkX, ChunkZ: number / Loaded: boolean
- `EntityChange` Dimension, UUID, Type: string / Id, X, Y, Z: number / Loaded: boolean
- `BlockEntityChange` Dimension, Type: string / X, Y, Z: number / Loaded: boolean
- `StackSnapshot` Empty: boolean / Count: number / Damage, ComponentHash: number? / Id: string?
- `MenuSlot` Empty, Active, CanTake, PlayerSlot: boolean / Count, Slot, MaxCount: number / Damage, ComponentHash, PlayerSlotIndex, CarriedLimit: number? / Id: string? / CanPlaceCarried: boolean?
- `MenuChange` MenuId, StateId: number / Carried: StackSnapshot
- `MenuState` MenuId, StateId: number / Carried: StackSnapshot / Slots: MenuSlot[]
- `Bundle` Empty, PlayerSlot: boolean / Count, Slot, MenuId, StateId, SelectableCount, Selected: number / Damage, ComponentHash, PlayerSlotIndex: number? / Id: string? / Items: StackSnapshot[] / Truncated: boolean?
- `StationItem` Count: number / Id, Name: string? / Empty: boolean? / Damage, ComponentHash, MaxDurability, Durability: number? / Enchantments: table?
- `Station` Type: string / MenuId: number / Progress, FuelRemaining, Fuel, TotalFuel, Ticks, TotalTicks, Cost, Selected, Levels, Page, PageCount: number? / Lit, RecipeError, Payment, Powered: boolean? / Primary, Secondary, Text, Title, Author: string? / Choices: table? / Input, Result: StationItem? / Map, Additional: StackSnapshot? / Grid: StackSnapshot[]? / Disabled: boolean[]?
- `ItemUse` RemainingTicks: number / Hand, CooldownGroup: string?
- `Cooldown` CooldownGroup: string / DurationTicks, RemainingTicks, Fraction: number
- `RecipeDisplay` Id: number / Highlighted: boolean / Group, Count: number? / Type, Category: string / Result, Name: string?
- `RecipeDetails` Id: number / Highlighted: boolean / Group, Count, Width, Height, Duration, Experience: number? / Type, Category: string / Result, Name, Station: string? / Truncated: boolean? / Ingredients: string[][]?
- `BookState` Count, Revision: number / Settings: BookSettings
- `BookSettings` CRAFTING, FURNACE, BLAST_FURNACE, SMOKER: BookFilter
- `BookFilter` Open, Filtering: boolean
- `RecipeGrid` Id: number / Shaped: boolean / Truncated: boolean? / Width, Height: number? / Slots: GridCell[]
- `GridCell` Slot: number / Empty: boolean / Row, Column: number? / Choices: string[]
- `EntityIndexRow` Id: number / UUID, Type: string
- `EquipmentRow` Id: number / UUID, Type: string / Equipment: table
- `LoadedChunk` ChunkX, ChunkZ: number
- `HeightColumn` X, Z: number / Loaded: boolean / SurfaceY, MotionY, MotionNoLeavesY: number?
- `PlayerProfile` UUID, Name, Gamemode: string / Ping, Order: number / Listed: boolean
- `Roster` Count, Revision: number / Truncated: boolean?
- `Advancement` Id: string / Progress: number / Done: boolean / Title, Parent: string? / Hidden: boolean?
- `AdvancementDetails` Id: string / Progress: number / Done: boolean / Title, Parent, Description: string? / Hidden, Truncated: boolean? / Requirements: string[][] / Criteria: table
- `AdvancementChange` Id: string / Progress, Revision: number / Done: boolean
- `MapChange` Id, Scale, Revision: number / Locked: boolean
- `MapData` Id, Scale, Revision: number / Locked: boolean / Colors, Palette: number[] / Decorations: MapIcon[] / Truncated: boolean?
- `MapIcon` Sprite: string / Name, Type: string? / X, Y, Rotation: number
- `PopupChange` Count, Selected, FirstVisible, Revision: number
- `Suggestions` Count, Selected, FirstVisible, Revision, First: number / Truncated: boolean? / Items: Suggestion[]
- `Suggestion` Text: string / Tooltip: string? / Start, End: number
- `Waypoint` Name: string / Position: Vector3 / Distance: number
- `ConnectionInfo` ConnectionId, AverageReceived, AverageSent: number / Phase: string / Connected, Memory, Accepting: boolean
- `ActionResult` Action, Status, Reason: string / Error, BlockReason: string? / Results: ActionValues? / Attempted, Incomplete, Modified: boolean? / Sent, Blocked: number / PacketId, Generation, Sequence: number?
- `ActionValues` n: number
- `BlockBox` Min, Max: Vector3 / MinX, MinY, MinZ, MaxX, MaxY, MaxZ: number
- `FluidState` Id: string / Empty, Source: boolean / Amount, Height: number / Flow: Vector3? / FlowX, FlowY, FlowZ: number?
- `BlockPower` up, down, north, south, west, east: SidePower
- `SidePower` Signal, Direct: number
- `ModifierRow` Id: number / UUID, Type: string / Modifiers: AttributeModifier[] / Truncated: boolean?
- `AttributeModifier` Attribute, Id, Operation: string / Amount: number
- `WindowSize` Width, Height, X, Y: number
- `WindowPoint` X, Y: number
- `WornArmor` Head, Chest, Legs, Feet: Item?
- `MovementModes` Speed, Fly: string / SpeedValue, FlyValue: number
- `HealthStats` Health, MaxHealth, Absorption, Hunger, Saturation, Armor, XPLevel, XPProgress: number
- `ScreenSize` X, Y: number
- `WorldInfo` Time, Day, Light, PlayerCount, FPS: number / Dimension, Biome, Server: string / IsRaining, IsThundering, Singleplayer: boolean
- `TraceHit` Kind: string / Distance, X, Y, Z: number / Position: Vector3 / BlockPosition: Vector3? / BlockX, BlockY, BlockZ, Id: number? / Type, Face, UUID: string? / Inside: boolean?
- `ChunkSection` SectionY, MinY, MaxY: number / OnlyAir, HasFluid, RandomBlockTicks, RandomFluidTicks: boolean / Biomes: string[]
- `EntityBox` Id, MinX, MinY, MinZ, MaxX, MaxY, MaxZ: number / UUID, Type: string / Min, Max: Vector3

## Example index

Run each block separately. Docs has every member example. Review commented actions before enabling them.

### ActionBarService examples

```lua
local bar = Services.ActionBarService
bar.OnMessage:Once(function(text) print("Message", text) end)
local visible = bar.IsVisible()
bar.SetVisible(true)
bar.Show("Ready")
waitTicks(2)
print(bar.IsShowing(), bar.GetText())
bar.SetVisible(visible)
```

### ActionService examples

```lua
-- Observe real input and use an item action directly, without emulating keys.
Services.UserInputService.InputBegan:Once(function(input)
  print("Input", input.Name)
  if input.KeyCode == Enum.KeyCode.G then Services.ItemService.Swing() end
end)
```

```lua
-- Use a block you can interact with in your own world. Keep an existing capture running.
local action, packets = Services.ActionService, Services.PacketService
local block = Services.Blocks.GetTargetBlock()
if not block then return end
local started = not packets.GetCaptureInfo().Recording
if started then packets.StartCapture() end
local result = action.Try("BlockInteract", block)
if result.Sequence then waitTicks(10) end
local status, reason = action.GetActionStatus(result)
if started then packets.StopCapture() end
print(status, reason, result.Error or "")
-- Confirmed means the server processed the sequence. Check the actual block or menu separately.
```

### BindService examples

```lua
-- Press: once per press. Hold: start / end. Toggle: on / off. DoubleTap: two quick presses.
-- Mouse buttons work too: Enum.UserInputType.MouseButton1 ... MouseButton5 (side buttons).
Services.BindService.CreateBind({
  bind = Enum.UserInputType.MouseButton4,
  bindtype = Enum.BindType.Hold,
  bindstart = function() print("side button down") end,
  whileactive = function() end,                       -- every tick while held
  bindend = function(bind, seconds) print("held for", seconds) end,
})
Services.BindService.CreateBind({ bind = Enum.KeyCode.F, bindtype = Enum.BindType.DoubleTap,
  bindstart = function() print("double tap F") end })
Services.BindService.CreateBind({ bind = Enum.KeyCode.R, modifiers = { Enum.KeyCode.LeftControl }, cooldown = 1,
  bindstart = function() print("Ctrl + R (max once per second)") end })
```

```lua
Services.BindService.CreateBind({ bind = Enum.KeyCode.G, name = "test", bindstart = function() print("G") end })
Services.BindService.DeleteBind("test")   -- by name, key (Enum.KeyCode.G) or the bind itself
```

```lua
local binds = Services.BindService
binds.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })
wait(5)
binds.ClearBinds()
```

```lua
if not Services.BindService.IsBound(Enum.KeyCode.G) then
  Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })
end
```

### Blocks examples

```lua
local block = Services.Blocks.GetTargetBlock()
if not block then print("Aim at a loaded block first") return end
local changed = Services.Blocks.GetBlockChangedSignal(block.Position, 2)
changed:Once(function(before, after) print(before.Name, after.Name) end)
```

```lua
local blocks = Services.Blocks
local b = blocks.GetTarget()
if b then
  b.Transparency = 0.5
  b:Highlight(Color3.fromRGB(255, 170, 0))
  wait(2)
  blocks.ClearHighlights()
  blocks.ResetAllTransparency()
end
```

```lua
local blocks = Services.Blocks
for _, b in ipairs(blocks.GetDeleted()) do print("Hidden", b.Position) end
-- Uncomment to bring all locally hidden blocks back.
-- blocks.RestoreAll()
```

```lua
local blocks = Services.Blocks
local block = blocks.GetTargetBlock()
if not block then print("Aim at a block first") return end
for _, box in ipairs(blocks.GetBoxes(block.Position, "Outline") or {}) do
  print(box.Min, box.Max)
end
local fluid = blocks.GetFluid(block.Position)
if fluid then print(fluid.Id, fluid.Empty, fluid.Height) end
local power = blocks.GetSignals(block.Position)
if not power then print("Missing neighbors") return end
for side, value in pairs(power) do print(side, value.Signal, value.Direct) end
```

```lua
local block = Services.Blocks.GetTargetBlock()
if not block then print("Aim at a block first") return end
local watch = Services.Blocks.WatchBlock(block.Position, function(before, after)
  print(before and before.Id, after and after.Id)
end)
wait(10)
watch:Disconnect()
```

```lua
-- Preview a point on the top face. Enable only in a private test world.
local block = Services.Blocks.GetTargetBlock()
if not block then print("Aim at a block first") return end
local point = Vector3.new(0.5, 1, 0.5)
print(block.Name, block.Position + point)
local apply = false
if apply then print(Services.Blocks.InteractAt(block.Position, "up", point, {Swing = false})) end
```

```lua
-- Look at a block in Creative before executing.
local blocks = Services.Blocks
local target = blocks.GetTargetBlock()
if target then print(blocks.PickBlock(target)) end
```

```lua
Services.Blocks.OnBlockUpdates:Connect(function(batch)
  print(batch.Tick, #batch.Positions, batch.Truncated)
  local block = Services.Blocks.GetBlock(batch.Positions[1])
  if block then print("Current client block", block.Id) end
end)
```

```lua
-- Look at a chest, furnace or sign, then run this.
local block = Services.Blocks.GetTarget()
if not block then return end
Services.Blocks.GetBlockEntityChangedSignal(block.Position):Connect(function(before, after)
  print("Block data changed", before ~= nil, after ~= nil)
end)
```

```lua
local blocks = Services.Blocks
local editor = blocks.GetSignEditor()
if not editor then print("Open a sign editor first") return end
print(editor.Position, editor.Side, editor.Lines[1])
local apply = false
if apply then print(blocks.SubmitSign(editor, {"Line one", "", "", ""})) end
```

```lua
local blocks = Services.Blocks
local function preview(editor)
  if not editor then print("Sign editor closed") return end
  print(editor.Side, editor.MaxWidth, editor.Lines[1])
end
preview(blocks.GetSignEditor())
blocks.OnSignEditorChanged:Connect(function(_, current)
  preview(current)
end)
```

### BossBarService examples

```lua
local bars = Services.BossBarService
local visible = bars.IsVisible()
bars.SetVisible(true)
local demo = bars.Create({ Name = "Docs demo", Progress = 0.5 })
print(#bars.GetBossBars(), bars.Find("Docs demo"))
wait(2)
demo:Remove()
bars.SetVisible(visible)
```

```lua
local bar = Services.BossBarService.Create({ Name = "Loading", Progress = 0 })
for i = 1, 10 do bar.Progress = i / 10 wait(0.2) end
bar:Remove()
```

```lua
local bars = Services.BossBarService
bars.OnAdded:Connect(function(bar) print("New", bar.Name) end)
bars.OnChanged:Connect(function(bar, old) print(old.Progress, bar.Progress) end)
bars.OnRemoved:Connect(function(bar) print("Gone", bar.Name) end)
```

### CameraService examples

```lua
local c = Services.CameraService
local old = c.IsHumanized()
local mob = Services.EntityService.GetNearest(12)
if mob then
  c.SetHumanize(true)
  c.Track(mob)
  wait(1)
  print(c.IsTracking(), c.IsMoving())
  c.StopTracking()
  c.Cancel()
  c.SetHumanize(old)
end
```

```lua
local c = Services.CameraService
if c.IsFreecam() then
  print("Speed", c.GetFreecamSpeed())
  c.SetFreecamPosition(c.GetPosition() + Vector3.new(0, 1, 0))
else
  print("Freecam is off")
end
```

```lua
-- Hold Left Alt to look around without turning.
Services.BindService.CreateBind({ bind = Enum.KeyCode.LeftAlt, bindtype = Enum.BindType.Hold,
  bindstart = function() Services.CameraService.SetFreelook(true) end,
  bindend = function() Services.CameraService.SetFreelook(false) end })
```

```lua
-- Hold C to zoom in 4 times.
Services.BindService.CreateBind({ bind = Enum.KeyCode.C, bindtype = Enum.BindType.Hold,
  bindstart = function() Services.CameraService.SetZoom(4) end,
  bindend = function() Services.CameraService.SetZoom(1) end })
```

### ChatService examples

```lua
-- Only send after choosing the destination and message.
local message = "Hello!"
print("Preview", message)
-- Services.ChatService.Send(message)
```

```lua
Services.ChatService.CreateCommand("hi", function(args) print("hi", args) end, "says hi")
-- now type .hi in chat
```

```lua
Services.ChatService.CreateCommand("temp", function() print("temp") end)
wait(10)
Services.ChatService.DeleteCommand("temp")
```

```lua
local chat = Services.ChatService
chat.CreateCommand("note", function(args) chat.ActionBar(table.concat(args, " ")) end)
print("Commands", chat.GetCommands(), "Typing", chat.GetChatText() ~= nil)
-- Try /note hello. chat.ClearCommands() removes all commands in this script.
```

```lua
-- Commands can affect a server. Enable only in your own test world.
local confirm = false
if confirm and Services.GameService.IsSingleplayer() then
  Services.ChatService.RunCommand("time query daytime")
  -- Equivalent call: Services.PlayerService.RunCommand("time query daytime")
else
  print("Day", Services.WorldService.GetDay())
end
```

```lua
-- The last 20 chat lines, oldest first. Messages with links or commands can be clicked.
for _, m in ipairs(Services.ChatService.GetMessages(20)) do
  print(m.Source, m.Text)
  if m.Interactions[1] then print("  clickable:", m.Interactions[1].Action, m.Interactions[1].Value) end
end
```

```lua
Services.ChatService.MessageReceived:Connect(function(text)
  if text:find("!where", 1, true) then
    local p = Services.PlayerService.GetBlockPosition()
    if p then print("Meet at", p.X, p.Y, p.Z) end
  end
end)
```

```lua
local nodes, cursor = Services.ChatService.GetCommandChildren("help", 0, 32)
for _, node in ipairs(nodes or {}) do
  print(node.Name, node.Kind, node.ArgumentType, node.Children)
end
```

```lua
-- This can send the input to the server for completion. It does not execute the command.
local result, reason = Services.ChatService.RequestCommandSuggestions("/he", 40)
if result then
  for _, suggestion in ipairs(result.Items) do print(suggestion.Text) end
else
  print(reason)
end
```

```lua
local chat = Services.ChatService
chat.OnCommandSuggestionsChanged:Connect(function()
  local popup = chat.GetCommandSuggestions()
  if not popup then return end
  local choice = popup.Items[popup.Selected - popup.First + 1]
  if choice then print(choice.Text, choice.Start, choice.End) end
end)
```

### ClipboardService examples

```lua
-- Opt in to replacing your clipboard with coordinates.
local copy = false
local text = tostring(Services.PlayerService.GetPosition())
print(text)
if copy then
  Services.ClipboardService.Set(text)
  print("Copied", Services.ClipboardService.Get() == text)
end
```

### CraftingService examples

```lua
local crafting = Services.CraftingService
if crafting.IsTableOpen() then
  print("Grid", crafting.GetGrid())
  -- To take the output once and return the ingredients, uncomment:
  -- crafting.Take(false)
  -- crafting.Clear()
else
  print("Open a crafting table first")
end
```

```lua
-- Every recipe that makes sticks (true = only the ones you can craft now).
for _, r in ipairs(Services.CraftingService.GetRecipes(Enum.Items.Stick)) do print(r.Name, r.Count) end
```

```lua
local book = Services.CraftingService
local page = book.GetRecipeBook(0, 32)
if not page or not page[1] then return end
local recipe = book.GetRecipeDetails(page[1].Id)
if not recipe then return end
print(recipe.Name, recipe.Station)
for _, choices in ipairs(recipe.Ingredients or {}) do print(table.concat(choices, " or ")) end
```

```lua
local book = Services.CraftingService
local state = book.GetRecipeBookState()
if state then print(state.Count, state.Settings.CRAFTING.Open) end
book.OnRecipeBookChanged:Connect(function(_, now)
  if now then print("Known displays", now.Count) end
end)
```

```lua
local book = Services.CraftingService
local state = book.GetRecipeBookState()
if state then
  local crafting = state.Settings.CRAFTING
  print(book.SetRecipeBookSettings(state, "CRAFTING", crafting.Open, not crafting.Filtering))
end
```

```lua
local book = Services.CraftingService
for _, entry in ipairs(book.GetRecipeBook(0, 16) or {}) do
  local grid = book.GetRecipeGrid(entry.Id)
  if grid and grid.Shaped then
    print(entry.Name, grid.Width, grid.Height)
    for _, cell in ipairs(grid.Slots) do
      print(cell.Row, cell.Column, cell.Empty and "-" or table.concat(cell.Choices, " or "))
    end
    break
  end
end
```

```lua
Services.CraftingService.OnRecipesChanged:Connect(function(changes)
  print("Recipes added", #changes.Added, "removed", #changes.Removed)
  if changes.Truncated then print("Read the recipe book again") end
end)
```

### CursorService examples

```lua
local cursor = Services.CursorService
print("Locked", cursor.IsLocked(), "Free", cursor.IsUnlocked())
cursor.Locked:Once(function() print("Cursor returned to the game") end)
cursor.Unlock()
wait(2)
print(cursor.GetPosition())
if cursor.IsUnlocked() then cursor.Lock() end
-- cursor.Toggle() switches between these states.
```

### DialogService examples

```lua
local d = Services.DialogService
local box = d.Show({ Title = "Field notes", Body = "Look at the log", Buttons = { "OK" } })
if d.WaitFor("Field notes", 1) and box:IsOpen() then
  print(d.GetTitle(), d.GetText(), d.GetButtons())
  print(d.IsOpen(), d.Get().LocalId)
  wait(3)
  box:Close()
end
```

```lua
local d = Services.DialogService
local box = d.Show({ Title = "Draft", Inputs = { { Key = "note", Type = "text", Label = "Note" } },
  Buttons = { "Save" } })
waitTicks(2)
if box:IsOpen() then
  d.SetInput("note", "Home")
  print(d.GetInput("note"))
  -- Only act on your own dialog. Use d.Close(true) to dismiss instead.
  d.Click("Save")
end
```

```lua
local d = Services.DialogService
d.OnOpened:Once(function(info) print("Opened", info.Title) end)
d.OnClosed:Once(function() print("Closed") end)
local box = d.Show({ Title = "Pick a color", Buttons = { "Gold", "Blue" } })
print("Local id", box.Id)
box.ButtonClicked:Once(function(label, values) print(label) end)
box.Closed:Once(function() print("Done") end)
```

### DiscordPresenceService examples

```lua
-- Needs the Discord app and your application id from discord.com/developers/applications.
local D = Services.DiscordPresenceService
local appId = nil   -- "123456789012345678"
if appId then
  D.Start(appId)
  D.SetPresence({ Details = "Playing with Luancher", LargeImage = "luancher", StartTime = true })
else
  print(D.GetStatus())
end
```

### EffectService examples

```lua
local effects = Services.EffectService
local kind = Enum.Effects.Night_Vision
print(effects.GetEffect(kind), effects.GetLevel(kind), effects.GetDuration(kind))
if not effects.GetEffect(kind) then
  effects.AddClientEffect(kind, 10, 1)
  wait(2)
  effects.RemoveClientEffect(kind)
end
```

```lua
Services.EffectService.OnEffectAdded:Connect(function(e)
  if not e.Beneficial then Services.ActionBarService.Show("§cBad effect: " .. e.Name) end
end)
```

```lua
local effects = Services.EffectService
effects.OnEffectChanged:Connect(function(effect, old) print(effect.Id, old.Level, effect.Level) end)
effects.OnEffectRemoved:Connect(function(effect) print("Expired", effect.Id) end)
```

### EntityService examples

```lua
local best
for _, e in ipairs(Services.EntityService.GetLiving(12)) do
  if not best or e.Distance < best.Distance then best = e end
end
print("Closest living target", best and best.Name or "none nearby")
```

```lua
-- Keep an entity's id and read it again later.
local target = Services.EntityService.GetTarget()
if target then
  local id = target.Id
  wait(2)
  local again = Services.EntityService.GetEntity(id)
  print(again and ("still here, " .. math.floor(again.Distance) .. " blocks") or "gone")
end
```

```lua
local entities = Services.EntityService
local near = entities.GetNearest(12)
if not near then print("No nearby living entity") return end
local entity = entities.GetEntityByUUID(near.UUID)
if not entity then return end
local details = entities.GetDetails(entity)
if details then print(entity.Name, details.Pose, details.Air, details.MaxAir) end
for id, attribute in pairs(entities.GetAttributes(entity) or {}) do
  print(id, attribute.Base, attribute.Value)
end
```

```lua
local offset, cows = 0, {}
repeat
  local rows, nextOffset = Services.EntityService.GetEntityIndex(offset, 128)
  if not rows then return end
  for _, row in ipairs(rows) do
    if row.Type == "minecraft:cow" then cows[row.UUID] = row.Id end
  end
  offset = nextOffset
  if offset then waitTicks(1) end
until not offset
local uuid, id = next(cows)
if uuid then print("Loaded cow", uuid, id) end
```

```lua
-- Look at an entity in Creative before executing.
local entities = Services.EntityService
local target = entities.GetTarget()
if target then print(entities.PickEntity(target, false)) end
```

```lua
local rows, cursor = Services.EntityService.GetAttributeIndex(0, 16)
for _, row in ipairs(rows or {}) do
  local health = row.Attributes["minecraft:max_health"]
  if health then print(row.UUID, health.Base, health.Value) end
end
```

```lua
local rows, cursor = Services.EntityService.GetAttributeModifierIndex(0, 16)
for _, entity in ipairs(rows or {}) do
  for _, modifier in ipairs(entity.Modifiers) do
    print(entity.UUID, modifier.Attribute, modifier.Id, modifier.Amount, modifier.Operation)
  end
end
if cursor ~= nil then print("Next offset", cursor) end
```

```lua
local rows = Services.EntityService.GetEffectIndex(0, 16)
for _, row in ipairs(rows or {}) do
  for _, effect in ipairs(row.Effects) do print(row.Id, effect.Id, effect.Level) end
end
```

```lua
local offset = 0
repeat
  local rows, nextOffset = Services.EntityService.GetEquipmentIndex(offset, 32)
  if not rows then return end
  for _, row in ipairs(rows) do
    local helmet = row.Equipment.head
    if helmet then print(row.UUID, helmet.Id) end
  end
  offset = nextOffset
  if offset then waitTicks(1) end
until not offset
```

```lua
local entities = Services.EntityService
local mob = entities.GetNearest(12)
if not mob then print("No nearby mob") return end
local state = entities.GetState(mob)
if state then print(state.Pose, state.Alive) end
for id, value in pairs(entities.GetVariants(mob) or {}) do print(id, value) end
entities.GetStateChangedSignal(mob.UUID, 5):Once(function(before, after)
  print("Pose", before and before.Pose, after and after.Pose)
end)
```

### EventService examples

```lua
-- Cancel in the handler, before it waits.
Services.EventService.OnJump:Connect(function(position, event)
  Services.EventService.CancelEvent(event)   -- no jumping
end)
```

```lua
-- Change a decision while a custom event is still being dispatched.
local events = Services.EventService
local conn = events.Connect("Preview", function(value, event)
  if events.CancelEvent(event) then
    print("Cancelled", event:IsCancelled())
    events.UnCancelEvent(event)
  end
end)
print("Allowed", events.FireEvent(events.CreateEvent("Preview", 7)))
conn:Disconnect()
```

```lua
-- Your own event type (any name) with data.
local ev = Services.EventService.CreateEvent("LowHealth", 4)
print(ev, ev.Data)
-- A game event: when fired and not cancelled it does the action (here: sends the message).
local chat = Services.EventService.CreateEvent(Enum.Events.Chat, { Message = "Hello from an event" })
print(chat == Enum.Events.Chat)
```

```lua
-- The same as OnX, by type: Enum.Events.X or your own event name.
Services.EventService.Connect(Enum.Events.Drop, function(item, event)
  if item and item.Name:find("Sword") then event:Cancel() print("not the sword!") end
end)
```

```lua
local found = false
for _, t in ipairs(Services.EventService.GetEventTypes()) do
  if t.Name == "Jump" then found = true break end
end
print(found and "Jump events available" or "No Jump event")
```

```lua
-- Log just the next event. Try jumping.
Services.EventService.OnAnyEvent:Once(function(data, event)
  print(event.Type, event.Name, event.Value, event.EnumType, event.Id, event.Time)
  print(data, event.Data, event.Cancelable, event.Cancelled)
end)
```

```lua
-- No hitting players named "Friend".
Services.EventService.OnAttack:Connect(function(entity, event)
  if entity and entity.Name == "Friend" then Services.EventService.CancelEvent(event) end
end)
```

```lua
-- Never break diamond ore by mistake.
Services.EventService.OnBreak:Connect(function(block, event)
  if block and block.Id == "minecraft:diamond_ore" then event:Cancel() print("careful!") end
end)
```

```lua
Services.EventService.OnInteractEntity:Connect(function(entity, event)
  if entity then print("Interacted with", entity.Name) end
end)
```

```lua
Services.EventService.OnUseItem:Connect(function(item, event)
  if item then print("Used", item.Name, item.Count) end
end)
```

```lua
-- Keep chests open for 2 more seconds after you close them.
Services.EventService.OnInventoryClose:Connect(function(inventory, event)
  if inventory.IsPlayerInventory then return end
  Services.EventService.CancelEvent(event)
  wait(2)
  Services.EventService.UnCancelEvent(event)   -- now it closes
end)
```

```lua
-- Fix a typo before the message goes out: cancel it and send another one.
Services.EventService.OnChat:Connect(function(message, event)
  if message:find("teh") then
    event:Cancel()
    Services.ChatService.Send((message:gsub("teh", "the")))
  end
end)
```

```lua
-- Only print the command name. Arguments can be private.
Services.EventService.OnCommand:Connect(function(command, event)
  print(command:match("^%S+"))
end)
```

```lua
-- Hide server ads.
Services.EventService.OnChatMessage:Connect(function(message, event)
  if message:lower():find("discord.gg") then event:Cancel() end
end)
```

```lua
Services.EventService.OnDrop:Connect(function(item, event)
  if item then print(item.Name, event.All and "stack" or "one") end
end)
```

### FileService examples

```lua
local f = Services.FileService
local a, b = "docs-sample.txt", "docs-read.txt"
if f.Exists(a) or f.Exists(b) then
  print("Choose two unused file names")
else
  f.WriteFile(a, "Home ")
  f.AppendFile(a, tostring(Services.PlayerService.GetPosition()))
  f.Move(a, b)
  print(f.ReadFile(b))
  f.Delete(b)
end
```

```lua
local f = Services.FileService
print(f.GetFolder())
if not f.Exists("notes") then f.MakeFolder("notes") end
if f.IsFolder("notes") then
  for _, entry in ipairs(f.ListFiles("notes")) do print(entry.Name, entry.Size) end
end
```

```lua
local files = Services.FileService
local prefs = files.LoadConfig("docs-prefs", { color = "gold" })
print("Color", prefs.color)
if not files.Exists("docs-prefs.json") then files.SaveConfig("docs-prefs", prefs) end
if not files.Exists("docs-point.json") then files.WriteJSON("docs-point.json", { x = 10 }) end
print(files.ReadJSON("docs-point.json", {}))
```

### FishService examples

```lua
local fish = Services.FishService
print("Biting now", fish.IsBiting())
fish.OnCatch:Once(function() print("Caught something") end)
```

```lua
Services.FishService.OnBite:Connect(function()
  Services.ItemService.Interact()   -- reel in
  wait(0.7)
  Services.ItemService.Interact()   -- cast again
end)
```

### GameService examples

```lua
local g = Services.GameService
print("Pending packs", #g.GetResourcePackRequests())
g.OnResourcePackRequest:Connect(function(url, required, id)
  print("Requested", id, "required", required)
  -- After checking the source, g.AcceptResourcePack() accepts the request.
end)
g.OnResourcePackAcceptSuccess:Connect(function(url, id) print("Loaded", id) end)
```

```lua
Services.GameService.OnGameJoin:Connect(function() wait(2) Services.ChatService.Show("Welcome back!") end)
```

```lua
Services.RunService.WorldLeft:Once(function() print("Left the world") end)
print(Services.GameService.OnGameLeave:HasConnections())
```

```lua
-- Leave the world or server for a moment, then come back (singleplayer: the same world).
print(Services.GameService.IsSingleplayer(), Services.GameService.GetWorlds())
```

```lua
-- Join a server (leaves the current world first). Change the address to your server.
local addr = nil   -- "play.example.com"
if addr then Services.GameService.Connect(addr, 25565) else print(Services.GameService.GetAddress()) end
```

```lua
print("Current server", Services.GameService.GetAddress())
-- Uncomment to leave and join the last server again.
-- Services.GameService.Reconnect()
```

```lua
-- Close Minecraft (commented out so the example does not close your game).
-- Services.GameService.Quit()
print("Quit() closes the game")
```

```lua
local reason = Services.GameService.GetDisconnectReason()
if reason then print(reason) end
Services.ServerService.ConnectionChanged:Connect(function(info)
  if info.Kind == "Disconnected" then print(info.Reason) end
end)
```

```lua
local window = Services.GameService.Window
print("Focused", window.IsFocused(), "Fullscreen", window.IsFullscreen())
-- Choose one operation if needed:
-- window.Maximize()
-- window.Minimize()
-- window.Restore()
-- window.Focus()
-- window.SetFullscreen(false)
```

### GhostService examples

```lua
-- A zombie only you see, 3 blocks away.
local p = Services.PlayerService.GetPosition() + Vector3.new(3, 0, 0)
local z = Services.GhostService.SpawnEntity({ entity = Enum.Entities.Zombie, position = p, name = "Ghost" })
wait(3)
z:Destroy()
```

```lua
local inv = Services.GhostService.SpawnInventory({ Title = "Demo", Rows = 1 })
print(inv.Id, inv.Rows, inv.Slots)
inv.SlotClicked:Connect(function(slot) print("Preview slot", slot) end)
inv.PlayerSlotClicked:Connect(function(slot) print("Player slot", slot) end)
inv.Closed:Once(function() print("Preview closed") end)
wait(5)
if inv:IsOpen() then inv:Close() end
```

```lua
local ghost = Services.GhostService
print("Actual mode", Services.PlayerService.GetGamemode())
ghost.SetName("Builder")
wait(3)
ghost.ResetName()
-- ghost.SetGamemode(Enum.Gamemode.Creative) changes the local view only.
-- ghost.Clear() removes all previews.
```

### HttpService examples

```lua
local http = Services.HttpService
local ok, text = pcall(http.HttpGet, "https://example.com/")
if ok then print(text:sub(1, 80)) else warn(tostring(text)) end
-- http.GetAsync(url) also waits for the response.
```

```lua
local r = Services.HttpService.Get("https://example.com/")
print(r.StatusCode, r.StatusMessage, r.Headers["content-type"])
if r.Success then print(#r.Body, "bytes") else warn(r.StatusMessage) end
```

```lua
-- Set your own test URL. Choose one helper for a single request.
local http, url = Services.HttpService, ""
local payload = { title = "Blue hat", scale = 1 }
if url == "" then print("Payload preview", http.JSONEncode(payload)) return end
local ok, r = pcall(http.Post, url, payload)
if not ok then warn(tostring(r)) return end
print(r.Success, r.StatusCode, r.Body)
-- For text use pcall(http.PostAsync, url, payload).
-- For a JSON response use pcall(http.PostJson, url, payload).
```

```lua
-- Supply your own webhook privately. Never publish its URL.
local url = ""
if url == "" then print("Webhook disabled") return end
local ok, sent, err = pcall(Services.HttpService.SendWebhook, url, { content = "Test from Luancher" })
if not ok then warn(tostring(sent)) elseif not sent then warn(err) else print("Delivered") end
```

```lua
-- Replace the empty URL with an endpoint returning {"title":"Blue hat"}.
local http, url = Services.HttpService, ""
local ok, data
if url == "" then
  ok, data = pcall(http.JSONDecode, '{"title":"Blue hat"}')
else
  ok, data = pcall(http.HttpGetJson, url)
end
if ok and type(data) == "table" then print(data.title) else warn(tostring(data)) end
```

```lua
Services.HttpService.HttpGetAsync("https://example.com/", function(ok, text)
  if ok then print("Received", #text, "bytes") else warn(text) end
end)
print("Request started")
```

```lua
local http = Services.HttpService
local text = http.JSONEncode({ id = http.GenerateGUID(false), title = "Blue hat" })
local ok, item = pcall(http.JSONDecode, text)
if ok then print(item.id, "?title=" .. http.UrlEncode(item.title)) else warn(tostring(item)) end
```

### HudService examples

```lua
-- A timer in the corner, updated every second.
local started = os.clock()
Services.RunService.Spawn(function()
  while true do
    Services.HudService.SetText("timer", ("%.0f s"):format(os.clock() - started), 4, 4, Color3.fromRGB(255, 255, 255))
    wait(1)
  end
end)
```

### InstanceService examples

```lua
local gui = Services.InstanceService.Create("LocalGui")
local button = Services.InstanceService.Create("TextButton", gui)
button.Size = UDim2.fromOffset(160, 30)
button.Position = UDim2.fromOffset(20, 20)
button.Text = "Click me"
button.MouseButton1Click:Connect(function() print("clicked") gui:Destroy() end)
```

### InventoryService examples

```lua
local inv = Services.InventoryService
if not inv.IsOpen() then
  inv.Open()
  waitTicks(2)
  print(inv.GetContainer().Title)
  inv.Close() -- inv.CloseInventory() is an alias.
end
```

```lua
-- Open a chest. After 3 seconds it closes only in your game and comes back 2 seconds later.
wait(3)
local inventory = Services.InventoryService
local saved = inventory.SaveScreen()
if not saved then print("Open a chest first") return end
print(saved.Title, saved.ContainerId, saved.Id)
inventory.Close({ nopackets = true })
wait(2)
if not saved:Restore() then print("The window is gone") end
saved:Discard()
```

```lua
-- Print what the open chest holds.
if Services.InventoryService.IsOpen() then
  for _, it in ipairs(Services.InventoryService.GetContainerItems()) do
    if not it.Empty then print(it.Slot, it.Count, it.Name) end
  end
end
```

```lua
local inv = Services.InventoryService
if inv.IsOpen() then print("Open container", inv.GetContainer().Title) end
-- Choose one in a disposable test inventory:
-- inv.ClickSlot(1, Enum.UserInputType.MouseButton1, false)
-- inv.Swap(10, 1)
-- inv.Drop(1, false)
```

```lua
-- Take everything out of the open chest.
if Services.InventoryService.GetContainer() then
  for _, it in ipairs(Services.InventoryService.GetContainerItems()) do
    if not it.Empty then Services.InventoryService.ShiftClickSlot(it.Slot) wait(0.05) end
  end
end
```

```lua
local biggest
for _, item in ipairs(Services.InventoryService.GetInventory()) do
  if not biggest or item.Count > biggest.Count then biggest = item end
end
if biggest then print("Largest stack", biggest.Name, biggest.Count) else print("No items") end
```

```lua
local inv = Services.InventoryService
local old = inv.GetSelectedSlot()
for _, item in ipairs(inv.GetHotbar()) do
  if not item.Empty then
    inv.SelectSlot(item.Slot)
    print("Selected", item.Name)
    wait(1)
    inv.SelectSlot(old)
    break
  end
end
```

```lua
local armor = Services.InventoryService.GetArmor()
for _, part in ipairs({ "Head", "Chest", "Legs", "Feet" }) do
  local it = armor[part]
  print(part, it and (it.Name .. " " .. math.floor(it.DurabilityPercent or 100) .. "%") or "none")
end
```

```lua
local report = {}
for _, item in pairs(Services.InventoryService.GetSummary()) do
  table.insert(report, item.Name .. " total " .. item.Count)
end
table.sort(report)
print(#report > 0 and table.concat(report, ", ") or "No items")
```

```lua
local inv = Services.InventoryService
local menu = inv.GetMenuState()
if menu then print(menu.MenuId, menu.StateId, #menu.Slots) end
inv.OnMenuStateChanged:Connect(function(_, now)
  if now then print("On cursor", now.Carried.Id, now.Carried.Count) end
end)
```

```lua
local inventory = Services.InventoryService
local station = inventory.GetStation()
if station and station.Type == "Crafter" and station.Grid[1].Empty then
  -- Enable the first slot if disabled, or disable it if enabled.
  print(inventory.SetCrafterSlot(station, 1, station.Disabled[1]))
end
```

```lua
local inventory = Services.InventoryService
local slot = inventory.GetContainerSlot(1) -- first hotbar slot in this menu
if not slot then return end
local bundle = inventory.GetBundle(slot)
if bundle and bundle.SelectableCount > 0 then
  print(bundle.Items[1].Id, inventory.SelectBundleItem(bundle, 1))
end
```

```lua
-- Observe the open station. Only enable changes in your own test world.
local inventory = Services.InventoryService
local station = inventory.GetStation()
if not station then print("Open a workstation first") return end
print(station.Type, station.MenuId)
local apply = false
if not apply then return end
if station.Type == "Anvil" then
  print(inventory.RenameAnvilItem(station, "Sample"))
elseif station.Type == "Lectern" and station.PageCount > 0 then
  print(inventory.SetLecternPage(station, 1))
elseif station.Type == "Beacon" then
  -- Submitting this consumes a payment.
  print(inventory.SetBeaconEffects(station, "minecraft:speed"))
elseif station.Choices and #station.Choices > 0 then
  print(inventory.ChooseStationOption(station, 1))
end
```

### ItemService examples

```lua
-- Every non-empty stack you carry, with slot numbers.
for _, it in ipairs(Services.ItemService.GetItems()) do
  if not it.Empty then print(it.Slot, it.Count .. "x", it.Name) end
end
```

```lua
-- Use a spare book and quill. Writing replaces existing pages.
local items = Services.ItemService
local held = items.GetHeldItem()
local writePages = false
if held and held.Id == "minecraft:writable_book" and writePages then
  print("Pages", items.WriteBook({ "Hello!", "Page two" }))
else
  print("Hold a spare book and quill, then set writePages to true")
end
```

```lua
local best
for _, it in ipairs(Services.ItemService.FindItems("stone")) do
  if not best or it.Count > best.Count then best = it end
end
if best then print("Best stone stack", best.Slot, best.Count) else print("No stone found") end
```

```lua
local arrows = Services.ItemService.CountItem(Enum.Items.Arrow)
print("Arrows needed for 32", math.max(0, 32 - arrows))
```

```lua
local missing = {}
for _, id in ipairs({"stone", "torch"}) do
  if not Services.ItemService.HasItem(id) then table.insert(missing, id) end
end
print(#missing == 0 and "Ready to build" or "Missing supplies", table.concat(missing, ", "))
```

```lua
for slot = 1, 9 do Services.ItemService.SelectSlot(slot) wait(0.2) end   -- scroll through the hotbar
```

```lua
local items = Services.ItemService
print("Held item cooldown", items.GetCooldown())
items.Swing("main")
-- A swing is visual. items.Hit() or items.GetHeldItem():Hit() acts on the target.
```

```lua
-- Aim at a nearby mob. Wait for a full charge, then try one attack.
for i = 1, 60 do
  local t = Services.EntityService.GetTarget()
  if t and (t.Health or 0) > 0 and t.Distance <= 3 and Services.ItemService.GetAttackCharge() >= 1 then
    t:Attack()
    print("Attempted a charged hit")
    return
  end
  waitTicks(1)
end
print("No charged hit")
```

```lua
-- In a test world, set confirm to true to drop one item.
local confirm = false
if confirm then Services.ItemService.DropItem(false) end
```

```lua
Services.ItemService.OnItemAmountChange:Connect(function(old, new, item)
  if new < old and item.Id == "minecraft:totem_of_undying" then Services.ChatService.Show("§6A totem was used!") end
end)
```

```lua
-- In singleplayer, select a spare slot. Clear cannot undo inventory edits.
local items = Services.ItemService
local apply = false
if apply and Services.GameService.IsSingleplayer() and items.CanEditItems() then
  if not items.GetHeldItem() then
    items.GiveItem("minecraft:stick 1")
  else
    items.EditItem({ Name = "&6Wand", Lore = { "Practice item" }, Glint = true })
  end
else
  print("Editing available", items.CanEditItems(), "Held slot", items.GetSelectedSlot())
end
```

```lua
-- Creative mode: rename the item in slot 1.
local t = Services.ItemService.GetNbt(1, true)
if t then
  t.components = t.components or {}
  t.components["minecraft:custom_name"] = "Renamed by MLua"
  print(Services.ItemService.SetNbt(1, t))   -- true, or false and why (not in creative)
end
```

```lua
local held = Services.ItemService.GetHeldItem()
if held and held:IsDamageable() then
  local left, max, percent = held:GetDurability()
  print(left, max, percent, held:IsLowDurability(20))
  print(Services.ItemService.GetDurability(held.Slot))
else
  print("Hold a tool or weapon")
end
```

```lua
local items = Services.ItemService
local use = items.GetUseState()
if use then print(use.Hand or "idle", use.RemainingTicks) end
items.OnUseStateChanged:Connect(function(_, now)
  if now and now.Hand then print(now.CooldownGroup, now.RemainingTicks) end
end)
```

```lua
local items = Services.ItemService
local function sample()
  local map = items.GetMapData()
  if not map then return end
  local center = map.Colors[1 + 64 + 64 * 128]
  print("Center ARGB", map.Palette[center + 1], "Markers", #map.Decorations)
end
sample()
items.GetMapChangedSignal():Connect(sample)
```

```lua
local items = Services.ItemService
local sameType, sameData, sameStack = items.CompareSlots(1, 2)
print("Same type, components, stack", sameType, sameData, sameStack)
local data, missing = items.GetComponents(1)
if data then
  print("Unavailable", #missing)
  for id, value in pairs(data) do print(id, value) end
end
```

```lua
Services.ItemService.GetCooldownChangedSignal(1):Once(function(before, after)
  print("First slot cooldown", before, after)
end)
```

### Luancher examples

```lua
-- No menus from keys while you type in your own text box.
Services.Luancher.DisableMenuOpening()
print(Services.Luancher.IsMenuOpeningEnabled())   -- false
wait(1)
Services.Luancher.EnableMenuOpening()
```

```lua
local engine = Services.Luancher
print(engine.GetVersion(), engine.MLua.Version)
print("Menus", engine.IsMenuOpeningEnabled(), "Chat logs", engine.IsShowingLogsInChat())
-- After closing a custom editor, restore menus with engine.EnableMenuOpening().
```

```lua
Services.Luancher.OnMenuOpen:Once(function() print("Scripts panel opened") end)
Services.Luancher.OnConsoleOpen:Once(function() print("Console opened") end)
```

```lua
-- See every console line (print, warn, error) of every script.
local c = Services.Luancher.OnConsoleLog:Connect(function(message, type, source)
  if type == "warn" then print("a warning from " .. source .. ": " .. message) end
end)
warn("something looks odd")
wait(0.5)
c:Disconnect()
```

```lua
-- Run Lua code from a string; it returns what the code returns.
local a, b = Services.Luancher.MLua.Run([[print("hi from MLua"); return 10, ...]], 5)
print(a, b)   -- 10 5
local ok, err = pcall(Services.Luancher.MLua.Run, "x = = 1")
print(ok, err)
```

### MinecraftSettings examples

```lua
local settings = Services.MinecraftSettings
local function inspect(group, key)
  local current = group.Get(key)
  print(key.Name, current)
  -- group.Set(key, current) writes this value back.
end
inspect(settings.VideoSettings, Enum.VideoSettings.Fov)
inspect(settings.AudioSettings, Enum.AudioSettings.Master)
inspect(settings.ChatSettings, Enum.ChatSettings.Scale)
inspect(settings.ControlSettings, Enum.ControlSettings.Sensitivity)
```

### ModelService examples

```lua
-- Place hat.glb in scripts/workspace. LoadAsync yields while the file is read.
local model = Services.ModelService.LoadAsync("hat.glb")
print(model.Name, model.BoundsMin, model.BoundsMax)
model:Unload()
```

### PacketService examples

```lua
-- Select hotbar slot 3 with a packet.
local packets = Services.PacketService
packets.Send(packets.InventoryPackets.SetHeldSlot, 3)
Services.ItemService.SelectSlot(3) -- also update the local hotbar
```

```lua
-- Which fields does this packet have?
for name, kind in pairs(Services.PacketService.GetFieldTypes("player_action", "out")) do
  print(name, kind)
end
```

```lua
-- Only watch. To change or stop a packet use hookfunction.
local count = 0
local connection = Services.PacketService.PacketSent:Connect(function(packet) count = count + 1 end)
wait(2)
connection:Disconnect()
print("Sent in two seconds:", count)
```

```lua
-- A rotation updates server yaw. Your camera stays put. Keep the ground flag.
local packets = Services.PacketService
if Services.RunService.IsInGame() then
  packets.Send(packets.MovementPackets.Rotation, 90, 0, Services.PlayerService.IsOnGround())
  print("Requested yaw 90")
end
```

### PlayerService examples

```lua
local p = Services.PlayerService
print("Speed", p.GetSpeed(), "Flying", p.IsFlying())
print(p.GetMovementModes(), p.GetMods())
-- To restore defaults, use p.ResetSpeed() or p.ResetMovement().
```

```lua
-- Singleplayer only. Server rules may forbid this. Do not rely on it for a safe landing.
Services.PlayerService.SetNoFall(true)  -- Clear turns it off
```

```lua
-- Restore movement defaults after a singleplayer test.
local p = Services.PlayerService
if Services.GameService.IsSingleplayer() then
  p.SetKnockback(nil)
  p.SetNoSlow(false)
  p.SetJesus(false)
  p.SetGravity(nil)
  p.SetReach(nil)
  p.SetSafeFallDistance(nil)
  print(p.GetMods())
end
```

```lua
-- Boat fly: hold space to go up while riding a boat or a horse.
Services.RunService.Heartbeat:Connect(function()
  if Services.PlayerService.GetVehicle() and Services.UserInputService.IsKeyDown(Enum.KeyCode.Space) then
    Services.PlayerService.SetVehicleVelocity(Vector3.new(0, 0.4, 0))
  end
end)
```

```lua
-- Undo every movement change of this script (speed, fly, no fall, step, jump, gravity, reach...).
Services.PlayerService.ResetAll()
```

```lua
-- Try a small hop on level ground in a private world.
local p = Services.PlayerService
if Services.RunService.IsInGame() and p.IsOnGround() then p.SetVelocity(0, 0.35, 0) end
```

```lua
-- Warn when you get hungry (checks every second).
Services.RunService.Spawn(function()
  local warned = false
  while true do
    local hunger = Services.PlayerService.GetHunger()
    if hunger and hunger <= 6 and not warned then Services.ActionBarService.Show("§6Eat something! Hunger: " .. hunger) end
    warned = hunger and hunger <= 6
    wait(1)
  end
end)
```

```lua
-- Count how many ticks you were in the air during each jump.
local air = 0
Services.RunService.Heartbeat:Connect(function()
  if Services.PlayerService.IsOnGround() then
    if air > 0 then print("in the air for", air, "ticks") air = 0 end
  else
    air = air + 1
  end
end)
```

```lua
-- Aim at a nearby mob and jump without sprinting. Try one hit on the way down.
for i = 1, 100 do
  local t = Services.EntityService.GetTarget()
  if t and (t.Health or 0) > 0 and t.Distance <= 3 and Services.PlayerService.CritPossible() then
    t:Attack()
    print("Attempted a critical hit")
    return
  end
  waitTicks(1)
end
print("No suitable target or jump")
```

```lua
-- Estimate the attack conditions locally. The server still checks the hit.
local s = Services.PlayerService.GetCritState()
if not s then print("Join a world first") return end
local crit = not s.Sprinting and s.Fall > 0 and not s.OnGround and not s.InWater and not s.Climbing and not s.Riding and not s.Blind and s.Charge > 0.9
print("crit now:", crit, "fall:", s.Fall, "charge:", s.Charge)
```

```lua
local p = Services.PlayerService
local kind = Enum.Effects.Night_Vision
print(p.GetEffects())
if not p.HasEffect(kind) then
  p.AddClientEffect(kind, 10, 1)
  wait(2)
  p.RemoveClientEffect(kind)
end
```

```lua
local player = Services.PlayerService
player.OnHealthChanged:Connect(function(before, after, maxBefore, maxAfter)
  print("Health", after - before, "Maximum", maxBefore, maxAfter)
end)
player.OnAbsorptionChanged:Connect(function(old, new) print("Absorption", old, new) end)
player.OnArmorChanged:Connect(function(old, new) print("Armor", old, new) end)
```

```lua
local player = Services.PlayerService
player.OnHungerChanged:Connect(function(old, new) print("Food", old, new) end)
player.OnSaturationChanged:Connect(function(old, new) print("Saturation", old, new) end)
```

```lua
Services.PlayerService.OnGamemodeChanged:Connect(function(old, new) print(old, new) end)
Services.PlayerService.OnXPChanged:Connect(function(oldLevel, level, oldProgress, progress)
  print("Level", oldLevel, level, "Progress", oldProgress, progress)
end)
```

```lua
-- Aim at a nearby mob in singleplayer. The server decides damage.
local target = Services.EntityService.GetTarget()
if target and (target.Health or 0) > 0 and target.Distance <= 3 then
  Services.PlayerService.Attack(target)
  print("Tried to hit", target.Name)
else
  print("Aim at a living target within three blocks")
end
```

```lua
local jumps = 0
Services.PlayerService.OnJump:Connect(function() jumps = jumps + 1 Services.ActionBarService.Show("Jumps: " .. jumps) end)
```

```lua
Services.PlayerService.OnDeath:Connect(function(message)
  local p = Services.PlayerService.GetBlockPosition()
  Services.WaypointService.Add("death", Vector3.new(p.X, p.Y, p.Z))
  Services.ChatService.Show(("§cYou died at %d %d %d (waypoint 'death')"):format(p.X, p.Y, p.Z))
end)
```

```lua
local player = Services.PlayerService
local page = player.GetAdvancements()
if not page or not page[1] then return end
local id = page[1].Id
local function show()
  local data = player.GetAdvancement(id)
  if not data then return end
  for name, state in pairs(data.Criteria) do print(name, state.Done, state.ObtainedAt) end
end
show()
player.GetAdvancementChangedSignal(id):Connect(show)
```

```lua
Services.PlayerService.OnAdvancementsChanged:Connect(function(changes)
  for _, id in ipairs(changes.Updated) do
    local entry = Services.PlayerService.GetAdvancement(id)
    if entry then print(id, entry.Progress) end
  end
end)
```

### Players examples

```lua
-- Everyone near you, nearest first, with their health.
local list = {}
for _, p in ipairs(Services.Players.GetPlayers()) do list[#list + 1] = p end
table.sort(list, function(a, b) return a.Distance < b.Distance end)
for _, p in ipairs(list) do
  print(("%-16s %5.1fm  %4.1f HP"):format(p.Name, p.Distance, p.Health or 0))
end
```

```lua
Services.Players.PlayerAdded:Connect(function(player)
  Services.NotificationService.Notify("Player nearby", player.Name .. " came into view", 3)
end)
```

```lua
local players = Services.Players
local function show()
  for _, p in ipairs(players.GetOnlinePlayers(0, 64) or {}) do print(p.Name, p.Listed, p.Ping) end
end
show()
players.OnRosterChanged:Connect(show)
```

### RenderService examples

```lua
-- No fire overlay, no pumpkin overlay and no nausea wobble.
Services.RenderService.SetNoRender({ Fire = true, Pumpkin = true, Nausea = true })
wait(10)
Services.RenderService.SetNoRender({ Fire = false, Pumpkin = false, Nausea = false })
```

```lua
local r = Services.RenderService
local b = Services.Blocks.GetTargetBlock()
if b then
  r.Highlight(b, Color3.fromRGB(90, 210, 255))
  wait(2)
  r.ClearHighlights()
end
-- r.ClearDrawings() also clears 3D drawings created by this script.
```

```lua
-- A flame that rises above your head. Only you see it.
if not Services.PlayerService.InGame() then return end
local above = Services.PlayerService.GetPosition() + Vector3.new(0, 2.2, 0)
local render = Services.RenderService
render.SpawnParticle("minecraft:flame", above, Vector3.new(0, 0.05, 0))
render.SpawnParticle("dust_color_transition", above, nil, {
  Color = Color3.fromRGB(0, 200, 255), TargetColor = 0xFF8800, Scale = 1.5
})
render.SpawnParticle("block", above, nil, {Block = "minecraft:oak_planks"})
```

### RunService examples

```lua
Services.RunService.Delay(1, function()
  local pos = Services.PlayerService.GetBlockPosition()
  print("Height after one second", pos and pos.Y or "outside world")
end)
```

```lua
Services.RunService.Spawn(function()
  for i = 3, 1, -1 do Services.ActionBarService.Show(tostring(i)) wait(1) end
  Services.ActionBarService.Show("Go!")
end)
print("the countdown runs next to this line")
```

```lua
local run = Services.RunService
if run.IsInGame() then
  local start = run.GetTick()
  run.Wait(0.5)
  print("Elapsed ticks", run.GetTick() - start)
else
  print("Join a world first")
end
```

```lua
local n = 0
local c = Services.RunService.Heartbeat:Connect(function() n = n + 1 end)
wait(1)
c:Disconnect()
print(n, "ticks in one second")
```

```lua
-- Both names refer to the tick signal.
local run = Services.RunService
print(run.Stepped == run.RenderStepped)
run.Stepped:Once(function(dt, tick) print("Tick", tick, "step", dt) end)
```

```lua
-- scripts/autorun/welcome.mlua
local run = Services.RunService
local function welcome()
  print("Welcome", Services.PlayerService.GetName())
end
if run.IsInGame() then welcome() else run.WorldJoined:Once(welcome) end
```

```lua
-- Use Shift+F5 to collect callback timings.
local profile = Services.RunService.GetScriptProfile()
print(profile.Name, profile.Status, profile.MemoryKiB, profile.EventsDropped)
for _, row in ipairs(profile.Callbacks) do
  print(row.Callback, row.Resumes, row.TotalMs, row.MaxMs)
end
```

### ScoreboardService examples

```lua
local goal = Services.ScoreboardService.GetObjectives()[1]
if not goal then return end
Services.ScoreboardService.GetScoresChangedSignal(goal.Name):Connect(function(_, scores)
  print("Scores changed", #scores)
end)
```

### ServerService examples

```lua
local address = "" -- Use a Minecraft server you administer.
if address == "" then print("Set a server address first") return end
local reply = Services.ServerService.Ping(address)
if reply.Success then print(reply.Ping, reply.Online, reply.Version) else warn(reply.Error) end
```

```lua
local server = Services.ServerService
print(server.GetInfo(), server.GetAddress(), server.IsSingleplayer())
print(#server.GetPlayers(), server.IsOnline(Services.PlayerService.GetName()))
-- server.Disconnect() leaves the world. server.Reconnect() joins the last server.
```

### SidebarService examples

```lua
local sidebar = Services.SidebarService
print(sidebar.GetTitle(), sidebar.IsVisible())
sidebar.OnChange:Once(function(data) print(data) end)
-- sidebar.SetVisible(false) hides the sidebar. Pass true to restore it.
```

```lua
local coins
for _, line in ipairs(Services.SidebarService.GetLines()) do
  if line:find("Coins", 1, true) then coins = string.getnumber(line) break end
end
print("Balance", coins or "no Coins line")
```

### SoundService examples

```lua
-- Loop a sound where you stand for two seconds. Only you hear it.
if not Services.PlayerService.InGame() then return end
local bell = Services.SoundService.PlayAt("minecraft:block.note_block.bell", Services.PlayerService.GetPosition(), 0.4, 1, true)
wait(2)
if bell then bell:Remove() end
```

```lua
local sounds = Services.SoundService
local sound, why = sounds.PlayOn("entity.player.levelup", Services.Players.LocalPlayer, 0.5)
if not sound then warn(why) return end
local connection
connection = sounds.OnEnded:Connect(function(handle, reason)
  if handle == sound.Handle then
    print("Playback ended", reason)
    connection:Disconnect()
  end
end)
```

### StorageService examples

```lua
-- Remove only the temporary key created here.
local S = Services.StorageService
if S.Get("docs_demo") == nil then
  S.Set("docs_demo", 1)
  S.Delete("docs_demo")
end
```

```lua
local count = 0
for _, key in ipairs(Services.StorageService.Keys()) do
  if key:sub(1, 7) == "layout." then count = count + 1 end
end
print("Saved layouts", count)
```

### SwarmService examples

```lua
local swarm = Services.SwarmService
print("This game", swarm.GetId())
swarm.OnMessage:Connect(function(text, sender, channel)
  if channel == "docs" then print(sender, text) end
end)
-- In another local instance, run Services.SwarmService.Send("Hello", "docs").
```

### TextureService examples

```lua
local texture = Services.TextureService
print("Folder", texture.GetFolder())
local rule = texture.SetTexture(Enum.Items.Stick, Enum.Items.Bone)
print("Active rules", texture.Count())
wait(2)
texture.Remove(rule)
-- texture.Clear() removes every rule from the script.
```

### TitleService examples

```lua
local title = Services.TitleService
local visible = title.IsVisible()
title.SetVisible(true)
title.OnTitle:Once(function(text, sub) print(text, sub) end)
title.Show("Home", "Saved")
waitTicks(2)
print(title.GetSubtitle(), title.IsShowing(), title.GetTimes())
title.SetVisible(visible)
```

```lua
Services.TitleService.Show("Hello", "for one second")
wait(1)
Services.TitleService.Clear()
```

### UserInputService examples

```lua
local u = Services.UserInputService
print(u.IsLeftMouseDown(), u.IsRightMouseDown(), u.IsMiddleMouseDown())
print("Side button", u.IsMouseButtonDown(4))
u.InputEnded:Once(function(input) print("Released", input.Name) end)
```

```lua
local u = Services.UserInputService
local screen = u.GetScreenSize()
print(screen.X, screen.Y, u.GetOpenScreen())
print("Menu input", u.IsMenuInput(), "Miss delay", u.IsMissDelay())
-- u.CloseScreen() closes the current screen.
-- Restore settings with u.SetMenuInput(false) and u.SetMissDelay(true).
```

### WaypointService examples

```lua
local points = Services.WaypointService
if not points.Get("docs-demo") then
  points.Add("docs-demo")
  print(points.Get("docs-demo"))
  points.Show("docs-demo")
  wait(2)
  points.Hide("docs-demo")
  points.Remove("docs-demo")
end
```

```lua
local points = Services.WaypointService
for _, old in ipairs(points.GetLegacy()) do
  print("Shared point", old.Name, old.Position)
  -- After checking which save it belongs to, use points.Add(old.Name, old.Position).
end
```

```lua
Services.WaypointService.Add("spawn", Vector3.new(0, 64, 0))
Services.WaypointService.Show("spawn", Color3.fromRGB(255, 200, 60))
```

### WorldService examples

```lua
-- Count the spots around you where mobs can spawn.
local p, dark = Services.PlayerService.GetBlockPosition(), 0
for x = -4, 4 do
  for z = -4, 4 do
    if Services.WorldService.CanMobsSpawn(Vector3.new(p.X + x, p.Y, p.Z + z)) then dark = dark + 1 end
  end
end
print(dark, "dark spots around you")
```

```lua
local world = Services.WorldService
world.OnDimensionChanged:Connect(function(old, new) print("Dimension", old, new) end)
world.OnBiomeChanged:Connect(function(old, new) print("Biome", old, new) end)
```

```lua
local world = Services.WorldService
world.OnDayChanged:Connect(function(old, new) print("Day", old, new) end)
world.OnWeatherChanged:Connect(function(wetBefore, wet, thunderBefore, thunder)
  if wetBefore ~= wet then print("Rain", wet) end
  if thunderBefore ~= thunder then print("Thunder", thunder) end
end)
```

```lua
local world = Services.WorldService
local bounds = world.GetBounds()
if not bounds then print("Join a world first") return end
print("Height range", bounds.MinY, bounds.MaxY, bounds.SeaLevel)
local p = Services.PlayerService.GetBlockPosition()
if world.IsChunkLoaded(p.X, p.Z) then
  local column = world.GetColumn(p.X, p.Z)
  if column then print(column.ChunkX, column.ChunkZ, column.SurfaceY) end
end
```

```lua
-- Measure a small box without moving the player.
local world = Services.WorldService
local p = Services.PlayerService.GetPosition()
if not p then print("Join a world first") return end
local low, high = p - Vector3.new(0.25, 0, 0.25), p + Vector3.new(0.25, 1, 0.25)
local boxes, reason = world.GetBlockCollisions(low, high)
if not boxes then print(reason) return end
local allowed, errorMessage = world.ClipAxis(low, high, "X", 2)
if not allowed then print(errorMessage) return end
print("Overlaps", #boxes, "Allowed travel", allowed)
```

```lua
-- Cast straight down for up to eight blocks, including fluid surfaces.
local p = Services.PlayerService.GetPosition()
if not p then print("Join a world first") return end
local origin = p + Vector3.new(0, 1, 0)
local hit, reason = Services.WorldService.Trace(origin, Vector3.new(0, -8, 0), {
  Fluid = "Any", Entities = "None"
})
if hit then print(hit.Kind, hit.Distance, hit.Position) else print(reason) end
```

```lua
local pos = Services.PlayerService.GetBlockPosition()
if not pos then return end
local sections, reason = Services.WorldService.GetChunkSections(math.floor(pos.X / 16), math.floor(pos.Z / 16))
if not sections then print(reason) return end
for _, section in ipairs(sections) do
  print(section.MinY, section.MaxY, section.HasFluid, table.concat(section.Biomes, ", "))
end
```

```lua
local world = Services.WorldService
print("Simulation distance", world.GetSimulationDistance())
world.OnSimulationDistanceChanged:Connect(function(before, after)
  print("Chunks", before, after)
end)
```

```lua
local pos = Services.PlayerService.GetBlockPosition()
if not pos then return end
local area = Services.WorldService.GetHeights(pos.X - 1, pos.Z - 1, 3, 3)
for _, column in ipairs(area or {}) do
  if column.Loaded then print(column.X, column.Z, column.SurfaceY) end
end
```

```lua
local world = Services.WorldService
local point = world.GetRespawnPoint()
if point then print(point.Dimension, point.Position) end
world.OnRespawnPointChanged:Connect(function(before, after)
  if after then print("World spawn changed", after.Position) end
end)
```

```lua
local world = Services.WorldService
local state = world.GetTickState()
if state then print(state.Frozen, state.StepsRemaining) end
world.OnTickStateChanged:Connect(function(before, after)
  if after then print(after.TickRate, after.Frozen, after.RunsNormally) end
end)
```

```lua
local world = Services.WorldService
print("Configured tick rate", world.GetTickRate())
world.OnTickRateChanged:Connect(function(before, after)
  print("Tick rate changed", before, after)
end)
```

```lua
local ids, cursor = Services.WorldService.GetRegistries(0, 32)
for _, id in ipairs(ids or {}) do print(id) end
```

```lua
local biomes, cursor = Services.WorldService.GetRegistryEntries("minecraft:worldgen/biome", 0, 64)
for _, biome in ipairs(biomes or {}) do print(biome) end
```

```lua
local tags = Services.WorldService.GetRegistryTags("minecraft:item", 0, 16)
for _, tag in ipairs(tags or {}) do print("#" .. tag) end
```

```lua
local logs = Services.WorldService.GetRegistryTagMembers("minecraft:block", "#minecraft:logs")
for _, id in ipairs(logs or {}) do print(id) end
```

```lua
if not Services.PlayerService.InGame() then return end
local here = Services.PlayerService.GetPosition()
local weather = Services.WorldService.GetWeatherAt(here)
if weather then print(weather.Precipitation, weather.Rain) end
Services.WorldService.GetPrecipitationChangedSignal(here):Connect(function(_, now)
  if now then print("Weather here: " .. now.Precipitation) end
end)
```

### Bind examples

```lua
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })
wait(10)
b:Delete()
```

```lua
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("G") end })
b:SetEnabled(false)   -- paused
wait(5)
b:SetEnabled(true)
```

```lua
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindtype = Enum.BindType.Toggle })
Services.RunService.Heartbeat:Connect(function() if b:IsActive() then print("G is on") end end)
```

```lua
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindtype = Enum.BindType.Toggle,
  bindstart = function() print("on") end, bindend = function() print("off") end })
b:SetActive(true)
```

```lua
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("started") end })
b:Trigger()
```

```lua
-- Let the user choose the key of a bind.
local b = Services.BindService.CreateBind({ bind = Enum.KeyCode.G, bindstart = function() print("pressed") end })
print("Press a new key...")
local key = Services.BindService.WaitForKey(10)
if key then b:SetKey(key) print("Bound to", key) end
```

### Block examples

```lua
local block = Services.Blocks.GetTargetBlock()
if block then
  print(block.Name, block:GetBreakTime() or "Unbreakable")
  block:Highlight(Color3.fromRGB(90, 200, 150))
  block.Transparency = 0.4
  wait(2)
  block:ResetTransparency()
  block:Unhighlight()
end
```

```lua
-- Singleplayer only. Aim at a spare dirt block within reach. Clear cannot undo mining.
if not Services.GameService.IsSingleplayer() then print("Use a test world") return end
local b = Services.Blocks.GetTargetBlock()
if not b or b.Id ~= "minecraft:dirt" then print("Aim at dirt") return end
-- PacketMine starts even an instant break. STOP alone cannot start a new block.
print(b:PacketMine() and "Saw air" or "Check again after the server replies")
```

```lua
-- Aim at a spare block within reach in a private world. Clear cannot undo a break.
local b = Services.Blocks.GetTargetBlock()
if not b then print("Aim at a block") return end
-- Client prediction can be corrected by the server.
print(b:Break(5) and "Saw air" or "Still present or timed out")
```

### Connection examples

```lua
local jumps = Services.EventService.OnJump
local first = jumps:Once(function(position) print("First jump", position) end)
print("Listening", jumps:HasConnections())
wait(5)
if first.Connected then
  first:Disconnect()
  print("No jump in five seconds")
end
```

### Drawing examples

```lua
local mob = Services.EntityService.GetNearest(20)
if mob then
  local drawing = Services.RenderService.DrawBox(mob, { Thickness = 2 })
  drawing.Color = Color3.fromRGB(140, 230, 160)
  wait(2)
  drawing:Remove() -- drawing:Destroy() also works.
end
```

### Entity examples

```lua
local mob = Services.EntityService.GetNearest(20)
if mob then
  print(mob.Name, mob:PredictPosition(0.5), "Looking at me", mob:IsLookingAt())
  mob:Highlight(Color3.fromRGB(130, 180, 255))
  wait(1)
  if mob:IsAlive() then mob:Unhighlight() end
end
```

```lua
-- The glowing outline, on your screen only.
for _, e in ipairs(Services.EntityService.GetLiving(32)) do e:Glow(true) end
```

### Event examples

```lua
-- Open your inventory and click a slot. Only the matching fields are populated.
local conn = Services.EventService.OnAnyEvent:Connect(function(_, e)
  if e.Inventory then print(e.Inventory.Title, e.Inventory.Size, e.ByServer) end
  if e.Slot then print(e.Slot, e.From, e.Button, e.Action, e.All, e.ContainerId) end
  if e.Screen then print(e.Screen, e.Title) end
end)
wait(5)
conn:Disconnect()
```

```lua
-- Interact with a block, entity or item. Fields depend on what was hit.
Services.EventService.OnAnyEvent:Once(function(_, e)
  print(e.Name, e.Target, e.Entity, e.Block, e.Item)
  print(e.Position, e.Against, e.Face, e.Hand)
end)
```

```lua
Services.EventService.OnDrop:Connect(function(item, event)
  event:Cancel()   -- the same as EventService.CancelEvent(event)
end)
```

```lua
Services.EventService.OnAttack:Connect(function(entity, event)
  event:Cancel()
  wait(0.2)
  event:UnCancel()   -- hit 0.2 s later
end)
```

```lua
Services.EventService.OnAnyEvent:Connect(function(data, event)
  if event:IsCancelled() then print(event, "was cancelled") end
end)
```

### Hitbox examples

```lua
local mob = Services.EntityService.GetNearest(16)
if mob then
  local box = mob.Hitbox
  print("Local box", box.Size)
  box:Show(Color3.fromRGB(90, 200, 255))
  wait(2)
  box:Hide()
  -- box:SetSize(Vector3.new(1, 2, 1)) changes the local size.
  -- box:ResetSize() restores size. box:Reset() restores all properties.
end
```

### Inst examples

```lua
local create = Services.InstanceService.Create
local panel = create("Frame", create("LocalGui"))
panel.Position = UDim2.fromOffset(10, 10)
panel.Size = UDim2.fromOffset(130, 42)
panel.Draggable = true
panel.RememberPosition = "notes"
panel.Tooltip = "Drag to move. Execute again to restore the position."
```

```lua
local create = Services.InstanceService.Create
local root = create("LocalGui")
local panel = create("Frame", root)
panel.Size = UDim2.fromOffset(240, 108)
panel.Position = UDim2.fromOffset(20, 20)
panel.Draggable = true
panel.RememberPosition = "rename-panel"
local box = create("TextBox", panel)
box.Size = UDim2.fromOffset(216, 26)
box.Position = UDim2.fromOffset(12, 28)
box.Text = "Blue hat"
box.ClearTextOnFocus = false
box.Tooltip = "Select the color word"
box.TabIndex = 1
local button = create("TextButton", panel)
button.Size = box.Size
button.Position = UDim2.fromOffset(12, 64)
button.Text = "Select color"
button.TabIndex = 2
button.Activated:Connect(function()
  box:CaptureFocus()
  box:SelectText(1, 5)
  local _, _, text = box:GetSelection()
  print(box.SelectionStart, box.CursorPosition, text)
end)
Services.CursorService.Unlock()
```

```lua
local block = Services.Blocks.GetTargetBlock()
if block then
  local gui = Services.InstanceService.Create("WorldGui")
  gui.Adornee = block
  gui.StudsOffset = Vector3.new(0, 1, 0)
  gui.MaxDistance, gui.AlwaysOnTop = 16, false
  Services.InstanceService.Create("TextLabel", gui).Text = block.Name
end
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local box = create("TextBox", gui)
box.Position = UDim2.fromOffset(14, 14)
box.Size = UDim2.fromOffset(180, 28)
box.TextColor = Color3.new(1, 1, 1)
box.TextSize, box.TextTransparency, box.TextWrapped = 10, 0, true
box.TextXAlignment = Enum.TextXAlignment.Left
box.TextYAlignment = Enum.TextYAlignment.Center
box.PlaceholderText = "Enter a waypoint name"
box.ClearTextOnFocus = false
box.Focused:Connect(function() print("Editing") end)
box.Changed:Connect(function(key) if key == "Text" then print(#box.Text) end end)
box.FocusLost:Connect(function(enter) print("Name", box.Text, "Enter", enter) end)
box.Destroying:Once(function() print("Editor closed") end)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local logo = create("ImageLabel", gui)
logo.Size = UDim2.fromOffset(36, 36)
logo.Image = "luancher:logo"
logo.ScaleType = "Fit"
logo.ImageTransparency = 0.15
logo.ImageColor = Color3.fromRGB(220, 240, 255)
local icon = create("ItemIcon", gui)
icon.Position = UDim2.fromOffset(42, 4)
icon.Item = "minecraft:diamond"
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local b = create("TextButton", gui)
b.Text = "Drag or click"
b.Position = UDim2.fromOffset(20, 20)
b.Draggable, b.AutoButtonColor = true, true
b.MouseEnter:Connect(function() b.Text = "Inside" end)
b.MouseLeave:Connect(function() b.Text = "Outside" end)
b.MouseButton1Down:Connect(function(x, y) print("Left down", x, y) end)
b.MouseButton1Up:Connect(function() print("Left up") end)
b.MouseButton2Down:Connect(function(x, y) print("Right down", x, y) end)
b.MouseButton2Up:Connect(function() print("Right up") end)
b.MouseButton1Click:Connect(function() print("Left click") end)
b.MouseButton2Click:Connect(function() print("Right click") end)
b.DragEnded:Connect(function() print(b.Position) end)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local list = create("ScrollingFrame", gui)
list.Size = UDim2.fromOffset(180, 90)
list.CanvasHeight = 20 * 100
waitTicks(2)
local first, last = list:GetVisibleRows(20, 100, 1)
print("Visible rows with one extra", first, last)
gui:Destroy()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local panel = create("Frame", gui)
panel.Name = "Notes"
panel.AnchorPoint = Vector2.new(0.5, 0.5)
panel.Position = UDim2.fromScale(0.5, 0.5)
panel.Size = UDim2.fromOffset(180, 90)
panel.BackgroundColor = Color3.fromHex("#263245")
panel.BackgroundTransparency = 0.1
panel.BorderColor = Color3.fromHex("#7DD3FC")
panel.BorderSize = 1
panel.Draggable, panel.Active, panel.ClipsDescendants = true, true, true
panel.ZIndex, panel.LayoutOrder, panel.Visible = 2, 1, true
print(panel.Name, panel.Parent.ClassName, panel.Style, panel.Transparency)
waitTicks(2)
print(panel.AbsolutePosition, panel.AbsoluteSize)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local toggle = create("Toggle", gui)
toggle.Text = "Show range"
local slider = create("Slider", gui)
slider.Position = UDim2.fromOffset(0, 22)
slider.Text = "Range"
slider.Min, slider.Max, slider.Step = 1, 32, 1
slider.Value = 8
slider.AccentColor = Color3.fromRGB(90, 210, 255)
slider.Visible = toggle.Value
toggle.Toggled:Connect(function(on) slider.Visible = on end)
slider.ValueChanged:Connect(function(n) print("Range", n) end)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local menu = create("Dropdown", gui)
menu.Options = { "Home", "Farm", "Mine" }
menu.Selected = "Home"
menu.SelectionChanged:Connect(function(value, index) print(index, value) end)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local list = create("ScrollingFrame", gui)
list.Size = UDim2.fromOffset(130, 90)
list.CanvasPosition = 0
local layout = create("ListLayout", list)
layout.Padding = UDim.new(0, 3)
layout.FillDirection = Enum.FillDirection.Vertical
for i = 1, 12 do
  local label = create("TextLabel", list)
  label.Text = "Row " .. i
  label.LayoutOrder = i
end
list.Scrolled:Connect(function(pos) print("Scroll", pos) end)
Services.CursorService.Unlock()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local card = create("Frame", gui)
card.Position = UDim2.fromOffset(12, 12)
create("Corner", card).CornerRadius = UDim.new(0, 6)
local stroke = create("Stroke", card)
stroke.Color, stroke.Thickness = Color3.new(1, 1, 1), 1
local gradient = create("Gradient", card)
gradient.StartColor = Color3.fromHex("#224466")
gradient.EndColor = Color3.fromHex("#182030")
gradient.StartTransparency, gradient.EndTransparency, gradient.Rotation = 0, 0.1, 90
local pad = create("Padding", card)
pad.PaddingLeft, pad.PaddingTop = UDim.new(0, 5), UDim.new(0, 5)
pad.PaddingRight, pad.PaddingBottom = pad.PaddingLeft, pad.PaddingTop
create("TextLabel", card).Text = "Notes"
```

```lua
local gui = Services.InstanceService.Create("LocalGui")
for i = 1, 3 do Services.InstanceService.Create("Frame", gui).Name = "Item" .. i end
for _, c in ipairs(gui:GetChildren()) do print(c.Name) end
gui:Destroy()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
local label = create("TextLabel", create("Frame", gui))
label.Text = "Inventory"
for _, child in ipairs(gui:GetDescendants()) do print(child:GetFullName()) end
print(label:GetProperties())
gui:ClearAllChildren()
print("Label removed", label:IsDestroyed())
gui:Destroy()
```

```lua
local create = Services.InstanceService.Create
local gui = create("LocalGui")
Services.RunService.Delay(0.2, function() create("Frame", gui).Name = "Menu" end)
local menu = gui:WaitForChild("Menu", 2)
print(menu and menu.Name or "Timed out")
gui:Destroy()
```

```lua
local gui = Services.InstanceService.Create("LocalGui")
local box = Services.InstanceService.Create("TextBox", gui)
box.Size = UDim2.fromOffset(200, 30)
box:GetPropertyChangedSignal("Text"):Connect(function() print("text:", box.Text) end)
```

```lua
local gui = Services.InstanceService.Create("LocalGui")
local box = Services.InstanceService.Create("TextBox", gui)
box.Text = "Blue hat"
box.ClearTextOnFocus = false
box:CaptureFocus()
box:SelectText(1, 5)
local anchor, cursor, selected = box:GetSelection()
print(box:IsFocused(), anchor, cursor, selected) -- true, 1, 5, Blue
gui:Destroy()
```

```lua
local gui = Services.InstanceService.Create("LocalGui")
local box = Services.InstanceService.Create("TextBox", gui)
box.PlaceholderText = "Type here"
box.FocusLost:Once(function() print(box.Text) end)
box:CaptureFocus()
wait(5)
box:ReleaseFocus()
gui:Destroy()
```

### Item examples

```lua
local sticks = Services.ItemService.FindItem(Enum.Items.Stick)
if sticks then
  print("Sticks in slot", sticks.Slot)
  sticks:Select()
  -- In a test inventory, try sticks:Equip(3), sticks:MoveTo(4, 1) or sticks:Drop(false).
end
```

```lua
local item = Services.ItemService.GetHeldItem()
if item then
  print(item.Name, item:CountAll())
  print(item:IsArmor(), item:IsFood(), item:IsTool(), item:IsWeapon())
  wait(1)
  local current = item:Refresh()
  print("Slot now holds", current and current.Name or "nothing")
else print("Hold an item first") end
```

### Model examples

```lua
-- Put an animated hat.glb in scripts/workspace. Play its first clip once.
local ok, model = pcall(Services.ModelService.LoadAsync, "hat.glb")
if not ok then warn(tostring(model)) return end
local clips = model:GetAnimations()
if #clips == 0 then print("Static model") model:Unload() return end
if Services.RunService.IsInGame() then
  model:AttachTo(Services.Players.LocalPlayer, Enum.BodyPart.Head, {})
end
model:GetAnimationEndedSignal():Once(function(name)
  local state = model:GetAnimationProgress()
  if state then print(name, state.Time, state.Progress) end
  model:Unload()
end)
model:PlayAnimation(clips[1].Name, false)
```

### Packet examples

```lua
-- Print your health when the server changes it.
hookfunction(Enum.Packet.Set_Health, function(packet)
  print(packet.Name, packet.Direction, packet:Get("health"))
end)
```

```lua
-- Show everything inside the next slot click.
local hook
hook = hookfunction(Enum.Packet.Container_Click, function(packet)
  print(packet:ToString())
  for name, value in pairs(packet.Fields) do print(name, value) end
  hook:Unhook()
end)
```

```lua
-- In a test world stand still and turn. Round the yaw sent to the server to 15 degrees.
-- Your view stays smooth. Clear removes the hook.
hookfunction(Enum.Packet.Move_Player_Rot, function(packet)
  local yaw = packet:Get("yRot")
  local rounded = math.floor(yaw / 15 + 0.5) * 15
  packet:Set("yRot", rounded)
  print("Sent yaw", rounded)
end)
```

```lua
hookfunction(Enum.Packet.Punch, function(packet)
  packet:Cancel()
  print("stopped", packet:IsCancelled())
end)
```

```lua
-- Swing at empty air. Only the punch waits. A separate attack would still go out now.
hookfunction(Enum.Packet.Punch, function(packet)
  packet:Delay(0.5)
  print("Swing held for half a second")
end)
```

### Signal examples

```lua
local changed = Signal.new()
changed:Connect(function(value) print("changed to", value) end)
changed:Fire(42)
```

```lua
local added, total = Signal.new(), 0
local listener = added:Connect(function(amount) total = total + amount end)
added:Fire(3)
listener:Disconnect()
added:Fire(10)
print("Cart", total)
```

```lua
local ready = Signal.new()
Services.RunService.Delay(0.25, function() ready:Fire("Loaded") end)
print(ready:Wait(2) or "Timed out")
```

```lua
local notice = Signal.new()
notice:Connect(function() print("Old listener") end)
notice:DisconnectAll()
print("Listening", notice:HasConnections())
notice:Once(function(text) print(text) end)
notice:Fire("One new listener")
```

### Tween examples

```lua
local gui = Services.InstanceService.Create("LocalGui")
local f = Services.InstanceService.Create("Frame", gui)
local t = Services.TweenService.Create(f, { Time = 2 }, { Position = UDim2.fromOffset(180, 0) })
t.Completed:Once(function(state) print(state) end)
t:Play()
wait(1)
t:Cancel()
gui:Destroy()
```

### table examples

```lua
local total = 0
for _, item in ipairs(table.values(Services.InventoryService.GetSummary())) do total = total + item.Count end
print("Items packed", total)
```

```lua
local even = table.filter({ 1, 2, 3, 4 }, function(n) return n % 2 == 0 end)
local doubled = table.map(even, function(n) return 2 * n end)
print(table.concat(table.reverse(doubled), ", "))
```

## Troubleshooting

| Symptom | Check or fix |
|---|---|
| No game | Match Fabric 26.3 instance and account. Join a world. |
| Syntax | Use `["until"]` for reserved keys, `..` for text and `x = x + 1` to increment. |
| Duplicate messages | Disconnect, use Once or Clear between runs. |
| Hook does nothing | Check the packet name and direction. A wrong name shows a warning in the console. |
| Inactive GUI | Check Parent, Visible, Enabled, ShowOn, bounds and cursor. |
| Invisible model | Check path, scale and transparency. Try third person. Reattach after changing worlds. |
| Missing module | Install under Addons → Libraries or scripts/libraries. Omit the extension in require. |
| After Clear | Files, messages and accepted actions persist. Test in private worlds. |

### Common errors

Open **Docs → What can go wrong?** or paste a console message into the Reference search. Start with the first error in the console. Match the message after the file and line number. Some entries show the stable part of a longer message. Lowercase codes are returned as the second result on refusal. Check the value passed on that line, fix one cause and run again. In the in-game editor F8 visits the error in the current file.

| Engine message or fragment | Meaning | Fix |
|---|---|---|
| `Connect: expected a function` | The signal received a result or nil. | Pass `button.Activated:Connect(refresh)`. Writing `refresh()` calls it immediately. |
| `spawn: expected a function` | The worker was called before scheduling. | Use `spawn(function() wait(1) print("Ready") end)`. |
| `expected Enum.Events.X or a name for your own event` | The event key is empty or has the wrong type. | Use a member of Enum.Events or a nonempty string such as `"LowHealth"` for a custom event. |
| `GetBlock: expected a Vector3 or x, y, z` | One or more coordinates are missing or non-numeric. | Pass `Services.PlayerService.GetBlockPosition()` or three numbers. |
| `Create: unknown class` | This UI class name is unavailable. | Use exact case, e.g. `Services.InstanceService.Create("TextLabel", gui)`. |
| `Parent: expected a UI object, game.UserInterface or nil` | Parent received a name or an invalid object. | Create a LocalGui and pass the returned object as the parent. |
| `AnchorPoint: expected Vector2.new(x, y)` | The alignment point has the wrong type. | Use `Vector2.new(0.5, 0.5)` for the center. Size and Position take UDim2. |
| `Options: expected a list of strings` | The dropdown options are not a table. | Use `picker.Options = {"Head", "Body"}`. |
| `was destroyed (Destroy)` | A callback still uses a deleted control. | Disconnect its update listener before Destroy and create a fresh control next time. |
| `requires itself (circular require)` | A module imports itself, possibly through another module. | Move shared functions into an independent third module. |
| `The script ran too long in one tick` | Work exceeded the time or memory budget. | Yield with `waitTicks(1)` in long loops and bound stored lists. |
| `Hooks must be quick and cannot wait().` | A synchronous hook exceeded its budget. | Copy only the needed values and process them later outside the hook. |
| `PacketService: limit 40 packets per tick` | Send and Resend used the shared allowance. | Remove duplicate listeners and stop repeated sends. |
| `GetField: give a field name` | The name is empty or missing. | Inspect GetFieldTypes for the direction, then pass the exact key as a string. |
| `Http: expected a URL string` | The URL argument is missing or has the wrong type. | Pass the URL string to Get. For RequestAsync use a table with a Url field. |
| `JSONDecode: expected a string` | A whole response or an already decoded value was passed. | Check response.Success and decode response.Body once. HttpGetJson already decodes it. |
| `ModelService.Load: use a relative path inside scripts/workspace` | The path is absolute or escapes the workspace. | Keep the models/ prefix and omit the workspace root. |
| `ModelService.Load: expected an .obj or .glb file` | The selected asset is not a supported model. | Select the OBJ itself with its MTL and PNG nearby, or use GLB. |
| `Model.AttachTo: join a world first` | The player is unavailable in the menu. | Check IsInGame and wait for RunService.WorldJoined if needed. |
| `Model.AttachTo: model has been unloaded` | Unload released the model. | Load it again before attaching. Remove only the attachment when reusing the model. |
| `Attachment.Set: attachment has been removed` | Set received a stale attachment. | Call AttachTo again and store its new return value. |
| `Model.PlayAnimation: expected a clip name from GetAnimations()` | A clip name is missing or empty. | Check that the clips list is nonempty, then pass `clips[1].Name`. |
| `Signal.Wait: cannot wait in a synchronous hook` | A packet hook must finish before the game can continue. | Decide immediately and defer other work to a regular event. |
| `PacketService: expected a packet from GetPackets or Create, or its Id` | Resend got something else. | Pass the packet returned by `Services.PacketService.Create`. |
| `Http: too many requests at once` | This script has 16 pending requests. | Await pending work or call `job:Cancel()` on requests you no longer need. |
| `Http: cookie headers are not supported` | A request included a cookie header. | Remove that header. Choose an endpoint that does not require cookies. |
| `Http: the body is larger than 8 MiB` | The request body is over the byte limit. | Send a smaller payload. Measure encoded bytes before submitting. |
| `Http: request headers exceed 64 KiB` | The UTF-8 header JSON is too large. | Remove unnecessary headers. Keep data in the body. |
| `Expected a relative path inside scripts/workspace` | A path escapes the workspace. | Use a relative name such as `settings/hud.json`. |
| `FileService: the resulting file would exceed 16 MiB (UTF-8)` | The new contents, including previously appended text, exceed the per-file limit. | Start a new file before the next write. |
| `ModelService: unknown option` | A model option is misspelled or unavailable in this build. | Check `Model:AttachTo` for the exact keys and case. Use Offset for manual clearance. |
| `Model and related files exceed 16 MiB` | Combined geometry, materials and images are too large. | Reduce mesh complexity or downsize textures before importing again. |
| `expected an offset from 0 to 65535` | A page starts outside the scan range. | Begin at 0 and use the returned nextOffset until nil. |
| `expected a limit from 1 to` | The requested page is empty or too large. | Omit limit to use the service default. GetRecipeBook accepts at most 128. |
| `SetCrafterSlot: expected a Crafter snapshot from GetStation()` | The open station has the wrong type or no supported menu exists. | Open a Crafter, call `Services.InventoryService.GetStation()` and check Type. |
| `SelectBundleItem: expected an index from 1 to SelectableCount, or 0 to clear` | The selected bundle entry is unavailable. | Refresh with `Services.InventoryService.GetBundle(slot)` and check SelectableCount. |
| `SetRecipeBookSettings: unknown book type` | The requested kind has no settings. | Check `state.Settings.CRAFTING` or use FURNACE, BLAST_FURNACE or SMOKER. |
| `PickBlock: expected the block from GetTargetBlock() or OnTarget` | A coordinate lookup lacks the crosshair context. | Aim at the block and read `Services.Blocks.GetTargetBlock()` immediately before picking. |
| `menu_changed` | The action returned false because the current menu no longer matches the original one. | Read a new snapshot and confirm the intended slot before acting. |
| `world_changed` | The saved context belongs to a different world. | Discard targets on world change. Read again after joining. |
| `target_changed` | The crosshair moved or the target changed identity. | Read the target again. Avoid caching it across waits. |
| `state_changed` | The menu revision, slot state or recipe filter changed. | Recheck the new state and skip any action that is no longer needed. |
| `item_changed` | The bundle or its selected stack changed. | Read the slot and selection again before making a new choice. |
| `RequestCommandSuggestions: expected a single /command up to 256 characters` | The prefix is missing, too long or contains a control character. | Start with / and send one short line. Never include a secret. |
| `ReadBytes expects signed bytes` | The packet field is not a signed byte array. | Check its type, then try `chunkData.buffer` on a captured chunk. |
| `Measure needs live packets from GetPackets or GetPage` | A summary or file record lacks live IDs, classes or directions. | Measure a fresh page's Packets before exporting it. |
| `Expected a unit quaternion` | A rotation has the wrong length. | Supply X, Y, Z and W with a sum of squares of 1. Identity is `{X=0,Y=0,Z=0,W=1}`. |
| `SpawnParticle: expected Scale from 0.01 to 4` | The scale is outside the supported range. | Try `{Scale=1}` as the fourth argument. |
| `TabIndex: expected an integer` | The focus order is fractional or outside the supported range. | Use 0 for default order or -1 to skip the control. |
| `GetSelection: expected a TextBox` | Another control has keyboard focus or the wrong receiver was used. | Store the TextBox itself and call `box:GetSelection()` on it. |
| `Expected a variable, not flag, or a scalar comparison such as count >= 5` | The conditional breakpoint uses unsupported syntax. | Compare one local variable with a literal. For a table field, first assign it to a local. |
