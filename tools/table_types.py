"""Shared snapshot fields and option keys. These describe Lua tables, never extra service declarations."""

import result_types


def fields(**groups):
    return {name: kind for kind, names in groups.items() for name in names.split()}


def shape(*groups):
    return {name: kind for kind, names in groups for name in names.split()}


STACK = shape(('boolean', 'Empty'), ('number', 'Count'), ('number?', 'Damage ComponentHash'), ('string?', 'Id'))
RECIPE = shape(('number', 'Id'), ('boolean', 'Highlighted'), ('number?', 'Group Count'),
               ('string', 'Type Category'), ('string?', 'Result Name'))
PROGRESS = shape(('string', 'Id'), ('number', 'Progress'), ('boolean', 'Done'))
MAP = shape(('number', 'Id Scale Revision'), ('boolean', 'Locked'))
SUGGESTIONS = fields(number='Count Selected FirstVisible Revision')
MENU = fields(number='MenuId StateId', StackSnapshot='Carried')
ENTITY = fields(number='Id', string='UUID Type')
ADVANCEMENT = {**PROGRESS, **shape(('string?', 'Title Parent'), ('boolean?', 'Hidden'))}

DAMAGE = shape(('string', 'Source'), ('number', 'EntityId'), ('number?', 'CauseId DirectId'), ('Vector3?', 'Position'))
RECORDS = {
    'AttributeValue': fields(number='Base Value'),
    'AttributeRow': {**ENTITY, 'Attributes': 'table<string, AttributeValue>', 'Truncated': 'boolean?'},
    'EffectRow': {**ENTITY, 'Effects': 'EffectInfo[]', 'Truncated': 'boolean?'},
    'EffectInfo': fields(string='Id Name Category', number='Level Amplifier Duration Ticks',
                         boolean='Infinite Ambient Visible Beneficial', Color3='Color'),
    'RespawnPoint': fields(string='Dimension', Vector3='Position', number='X Y Z Yaw Pitch'),
    'TickState': fields(number='TickRate StepsRemaining', boolean='Frozen RunsNormally'),
    'DamageSource': {**DAMAGE, 'DamageType': 'string?'},
    'HurtNotice': {**DAMAGE, 'DamageType': 'string', 'Truncated': 'boolean'},
    'PickupNotice': fields(string='Source', number='ItemEntityId CollectorId Count', boolean='Truncated'),
    'BlockUpdates': shape(('string', 'Source'), ('number', 'Tick'), ('boolean', 'Truncated'), ('Vector3[]', 'Positions')),
    'AnimationClip': fields(string='Name', number='Duration'),
    'AnimationProgress': fields(string='Name', number='Time Duration Progress Speed', boolean='Loop Playing Finished'),

    'CommandNode': shape(('string', 'Name Kind'), ('boolean', 'Executable'), ('number', 'Children'),
                         ('string?', 'Redirect ArgumentType'), ('string[]?', 'Examples')),
    'CommandResult': shape(('number', 'Count First Revision'), ('Suggestion[]', 'Items'), ('boolean?', 'Truncated')),
    'DeletedLine': fields(string='Id Text', number='AddedTick'),
    'RecipeChanges': shape(('number[]', 'Added Updated Removed'), ('boolean', 'Truncated')),
    'AdvancementChanges': shape(('string[]', 'Added Updated Removed'), ('boolean', 'Truncated')),
    'ScriptProfile': shape(('string', 'Name Status'), ('number', 'Execution MemoryKiB EventsDropped'), ('boolean', 'Enabled'),
                           ('CallbackStats[]', 'Callbacks')),
    'CallbackStats': fields(string='Callback', number='Resumes TotalMs MeanMs MaxMs'),
    'EntityState': shape(('string', 'UUID Pose'), ('string?', 'Vehicle'), ('number', 'Id'), ('boolean', 'Alive'),
                         ('string[]', 'Passengers'), ('number?', 'Health Absorption'), ('table?', 'Equipment Effects')),
    'ContainerInfo': fields(number='Id SlotCount', string='Type Title', boolean='IsPlayerInventory Ghost'),
    'SignEditor': shape(('Vector3', 'Position'), ('string', 'Side'), ('number', 'MaxWidth'), ('string[]', 'Lines')),
    'MovementFlags': fields(boolean='OnGround InWater InLava InWeb Climbing Riding Flying Gliding Sprinting'),
    'WorldBorder': fields(number='MinX MaxX MinZ MaxZ CenterX CenterZ Size TargetSize WarningBlocks', string='Status'),
    'WorldBounds': fields(number='MinY MaxY SeaLevel LogicalHeight CoordinateScale AmbientLight', WorldBorder='Border',
                          string='Dimension', boolean='HasSkyLight HasCeiling HasFixedTime'),
    'SignSide': shape(('string[]', 'Lines'), ('string', 'Color'), ('boolean', 'Glowing')),
    'BlockEntityData': shape(('string', 'Type'), ('SignSide?', 'Front Back'), ('boolean?', 'Waxed HasBook Shaking'),
                             ('number?', 'Page PageCount Ticks'), ('table[]?', 'Patterns'),
                             ('string?', 'BaseColor Title Author Text Owner NoteSound Direction')),
    'Precipitation': fields(number='Rain Thunder', string='Precipitation'),
    'Weather': fields(number='Rain Thunder BaseTemperature Grass Foliage Water SunAngle MoonAngle Clock OverworldClock GameTime',
                      string='Precipitation BiomePrecipitation', RGB='Sky Fog WaterFog'),
    'RGB': fields(number='R G B'),
    'DisplayInfo': shape(('number', 'Width Height UiWidth UiHeight GuiScale Resources'), ('string', 'Language'),
                         ('string[]', 'Packs')),
    'TextLayout': shape(('number', 'Width Height LineHeight'), ('number[]', 'Widths'), ('string[]', 'Lines')),
    'CameraMatrices': shape(('Vector3', 'Position'), ('number[]', 'Rotation ViewProjection')),
    'ScoreRow': fields(string='Owner Text ScoreText', number='Score', boolean='Hidden'),
    'TeamRow': shape(('string', 'Name DisplayName Prefix Suffix Color'), ('string[]', 'Players')),
    'ObjectiveRow': shape(('string', 'Name DisplayName Criteria RenderType'), ('string[]', 'Slots')),
    'SoundData': fields(string='Id Category', number='Volume Pitch X Y Z Distance', boolean='Relative Loop'),
    'ParticleData': fields(string='Id', number='X Y Z DX DY DZ'),
    'LevelChange': fields(string='Dimension'),
    'ChunkChange': fields(string='Dimension', number='ChunkX ChunkZ', boolean='Loaded'),
    'EntityChange': fields(string='Dimension UUID Type', number='Id X Y Z', boolean='Loaded'),
    'BlockEntityChange': fields(string='Dimension Type', number='X Y Z', boolean='Loaded'),
    'StackSnapshot': STACK,
    'MenuSlot': {**STACK, **shape(('number', 'Slot MaxCount'), ('boolean', 'Active CanTake PlayerSlot'),
                                 ('number?', 'PlayerSlotIndex CarriedLimit'), ('boolean?', 'CanPlaceCarried'))},
    'MenuChange': MENU,
    'MenuState': {**MENU, 'Slots': 'MenuSlot[]'},
    'Bundle': {**STACK, **shape(('number', 'Slot MenuId StateId SelectableCount Selected'),
                               ('boolean', 'PlayerSlot'), ('number?', 'PlayerSlotIndex'),
                               ('StackSnapshot[]', 'Items'), ('boolean?', 'Truncated'))},
    # WorkstationApi uses itemData for a filled slot. Cartography and Crafter
    # can also return an empty stack or the lighter ClientReads.stack format.
    'StationItem': shape(('number', 'Count'), ('string?', 'Id Name'), ('boolean?', 'Empty'),
                         ('number?', 'Damage ComponentHash MaxDurability Durability'), ('table?', 'Enchantments')),
    'Station': shape(('string', 'Type'), ('number', 'MenuId'),
                     ('number?', 'Progress FuelRemaining Fuel TotalFuel Ticks TotalTicks Cost Selected Levels Page PageCount'),
                     ('boolean?', 'Lit RecipeError Payment Powered'), ('string?', 'Primary Secondary Text Title Author'),
                     ('table?', 'Choices'), ('StationItem?', 'Input Result'), ('StackSnapshot?', 'Map Additional'), ('StackSnapshot[]?', 'Grid'), ('boolean[]?', 'Disabled')),
    'ItemUse': shape(('number', 'RemainingTicks'), ('string?', 'Hand CooldownGroup')),
    'Cooldown': fields(string='CooldownGroup', number='DurationTicks RemainingTicks Fraction'),
    'RecipeDisplay': RECIPE,
    'RecipeDetails': {**RECIPE, **shape(('number?', 'Width Height Duration Experience'), ('boolean?', 'Truncated'),
                                      ('string?', 'Station'), ('string[][]?', 'Ingredients'))},
    'BookState': fields(number='Count Revision', BookSettings='Settings'),
    'BookSettings': fields(BookFilter='CRAFTING FURNACE BLAST_FURNACE SMOKER'),
    'BookFilter': fields(boolean='Open Filtering'),
    'RecipeGrid': shape(('number', 'Id'), ('boolean', 'Shaped'), ('boolean?', 'Truncated'), ('number?', 'Width Height'), ('GridCell[]', 'Slots')),
    'GridCell': shape(('number', 'Slot'), ('boolean', 'Empty'), ('number?', 'Row Column'), ('string[]', 'Choices')),
    'EntityIndexRow': ENTITY,
    'EquipmentRow': {**ENTITY, 'Equipment': 'table'},
    'LoadedChunk': fields(number='ChunkX ChunkZ'),
    'HeightColumn': shape(('number', 'X Z'), ('boolean', 'Loaded'), ('number?', 'SurfaceY MotionY MotionNoLeavesY')),
    'PlayerProfile': fields(string='UUID Name Gamemode', number='Ping Order', boolean='Listed'),
    'Roster': shape(('number', 'Count Revision'), ('boolean?', 'Truncated')),
    'Advancement': ADVANCEMENT,
    'AdvancementDetails': {**ADVANCEMENT, **shape(('string?', 'Description'), ('string[][]', 'Requirements'),
                                               ('table', 'Criteria'), ('boolean?', 'Truncated'))},
    'AdvancementChange': {**PROGRESS, 'Revision': 'number'},
    'MapChange': MAP,
    'MapData': {**MAP, **shape(('number[]', 'Colors Palette'), ('MapIcon[]', 'Decorations'), ('boolean?', 'Truncated'))},
    'MapIcon': shape(('string', 'Sprite'), ('string?', 'Name Type'), ('number', 'X Y Rotation')),
    'PopupChange': SUGGESTIONS,
    'Suggestions': {**SUGGESTIONS, 'First': 'number', 'Truncated': 'boolean?', 'Items': 'Suggestion[]'},
    'Suggestion': shape(('string', 'Text'), ('string?', 'Tooltip'), ('number', 'Start End')),
    'Waypoint': fields(string='Name', Vector3='Position', number='Distance'),
    'ConnectionInfo': fields(number='ConnectionId AverageReceived AverageSent', string='Phase', boolean='Connected Memory Accepting'),
}

# Extra guidance for fields introduced with client notices, page reads and GLB playback.
# Keep the raw type map independent so clients can use it without parsing hover text.
_ENTITY_HELP = dict(Id='Numeric entity ID in this world.', UUID='Use this ID to match entities across pages.',
                    Type='Entity type registry ID.', Truncated='True if this entity has more data than the scan can return.')
_HIT_HELP = dict(EntityId='Entity that was hurt.', CauseId='Attacker, if known.', DirectId='Direct cause, such as a projectile.',
                 Position='Position supplied with the damage, when present.', DamageType='Damage registry ID.')
_NOTICE_HELP = dict(Source='Incoming, before any later packet edits.', Truncated='Some notices exceeded the per-tick limit.')
_CLIP_HELP = dict(Name='GLB clip name accepted by PlayAnimation.', Duration='Clip length in seconds.')
_POSITION_HELP = {axis: axis + ' coordinate.' for axis in 'XYZ'}
_LEVEL_HELP = dict(Dimension='Dimension registry ID.')
_LOAD_HELP = dict(_LEVEL_HELP, Loaded='True on load, false on unload.')
FIELD_HELP = {
    'LevelChange': _LEVEL_HELP,
    'ChunkChange': dict(_LOAD_HELP, ChunkX='Chunk X coordinate.', ChunkZ='Chunk Z coordinate.'),
    'EntityChange': dict(_LOAD_HELP, **_POSITION_HELP, UUID='Persistent entity ID.', Type='Entity type ID.',
                         Id='Numeric ID in this world.'),
    'BlockEntityChange': dict(_LOAD_HELP, **_POSITION_HELP, Type='Block entity type ID.'),
    'SoundData': dict(_POSITION_HELP, Id='Sound event ID.', Category='Sound source category.',
                      Volume='Volume at the source.', Pitch='Playback pitch.', Relative='Position is relative to the listener.',
                      Loop='True for repeating playback.', Distance='Range reported by the sound engine.'),
    'ParticleData': dict(_POSITION_HELP, Id='Particle registry ID.',
                         **{'D' + axis: axis + ' motion parameter at spawn.' for axis in 'XYZ'}),
    'DisplayInfo': dict(Width='Framebuffer width in pixels.', Height='Framebuffer height in pixels.',
                        UiWidth='Usable screen width in UI units.', UiHeight='Usable screen height in UI units.',
                        GuiScale='Game GUI scale.', Language='Selected language code.',
                        Resources='Identity of the loaded language resources. Compare for equality.',
                        Packs='Selected resource pack IDs.'),
    'AttributeRow': dict(_ENTITY_HELP, Attributes='Look up a registry ID such as minecraft:max_health.'),
    'AttributeValue': dict(Base='Value before modifiers.', Value='Current value with modifiers.'),
    'EffectRow': dict(_ENTITY_HELP, Effects='Active effects known to this client.'),
    'EffectInfo': dict(Id='Effect registry ID.', Name='Localized effect name.', Category='Lowercase effect category.',
                       Level='One-based level.', Amplifier='Level minus one.', Duration='Seconds left, or -1 for infinite.',
                       Ticks='Remaining game ticks.', Infinite='True for an unlimited duration.', Ambient='Ambient effect flag.',
                       Visible='Whether particles are visible.', Beneficial='Whether the game considers the effect beneficial.',
                       Color='Display color as a Color3.'),
    'RespawnPoint': dict(Dimension='Dimension ID.', Position='Default spawn block for the world, independent of beds.',
                         X='Block X.', Y='Block height.', Z='Block Z.', Yaw='Facing in degrees.', Pitch='Tilt in degrees.'),
    'TickState': dict(TickRate='Target ticks per second.', StepsRemaining='Scheduled steps left while frozen.',
                      Frozen='Simulation freeze flag.', RunsNormally='Can be true for a step even when Frozen is true.'),
    'DamageSource': dict(_HIT_HELP, Source='Client, possibly predicted.'),
    'HurtNotice': {**_HIT_HELP, **_NOTICE_HELP},
    'PickupNotice': dict(_NOTICE_HELP, ItemEntityId='Collected entity, including XP orbs.',
                         CollectorId='Entity that picked it up.', Count='Amount in the incoming notice.'),
    'BlockUpdates': dict(_NOTICE_HELP, Tick='Client tick when the batch was delivered.',
                         Positions='Block coordinates in packet order, including repeats. Re-read each changed block.'),
    'AnimationClip': _CLIP_HELP,
    'AnimationProgress': dict(_CLIP_HELP, Time='Current time in seconds.', Progress='Fraction from 0 to 1.',
                              Speed='Playback multiplier. Zero pauses playback.', Loop='True for a repeating clip.',
                              Playing='Whether time is advancing.', Finished='True after natural completion.'),
}

PAGES = {
    'EntityService.GetAttributeIndex': 'AttributeRow', 'EntityService.GetEffectIndex': 'EffectRow',
    'ChatService.GetCommandChildren': 'CommandNode',
    **{'WorldService.' + name: 'string' for name in ('GetRegistries', 'GetRegistryEntries', 'GetRegistryTags', 'GetRegistryTagMembers')},
    'EntityService.GetEntityIndex': 'EntityIndexRow', 'EntityService.GetEquipmentIndex': 'EquipmentRow',
    'WorldService.GetLoadedChunks': 'LoadedChunk', 'Players.GetOnlinePlayers': 'PlayerProfile',
    'CraftingService.GetRecipeBook': 'RecipeDisplay', 'PlayerService.GetAdvancements': 'Advancement',
    'ItemService.GetActiveCooldowns': 'Cooldown',
}
PAYLOADS = {
    'EntityService.OnHurtPacket': ['HurtNotice'], 'EntityService.OnItemPickup': ['PickupNotice'],
    'Blocks.OnBlockUpdates': ['BlockUpdates'], 'RunService.OnFrame': ['number'], 'RunService.ResourcesReloaded': ['number'],
    'EffectService.OnEffectAdded': ['EffectInfo'], 'EffectService.OnEffectRemoved': ['EffectInfo'],
    'EffectService.OnEffectChanged': ['EffectInfo', 'EffectInfo'],
    'ChatService.OnMessageDeleted': ['DeletedLine'], 'CraftingService.OnRecipesChanged': ['RecipeChanges'],
    'PlayerService.OnAdvancementsChanged': ['AdvancementChanges'], 'SoundService.OnEnded': ['number', 'string'],
    'InventoryService.OnSlotChanged': ['number', 'Item', 'Item'],
    'InventoryService.OnContainerSlotChanged': ['number', 'Item', 'Item', 'number'],
    'ItemService.OnUsingChanged': ['boolean', 'boolean', 'number', 'number'],
    'PlayerService.OnHealthChanged': ['number'] * 4,
    'SoundService.OnSound': ['SoundData'], 'RenderService.OnParticles': ['ParticleData[]', 'number'],
    'RunService.HudFrames': ['number', 'number'], 'WorldService.LevelChanged': ['LevelChange'],
    'WorldService.ChunkChanged': ['ChunkChange'], 'EntityService.EntityChanged': ['EntityChange'],
    'Blocks.BlockEntityChanged': ['BlockEntityChange'],
}
CHANGES = {
    'WorldService.OnTickStateChanged': 'TickState?', 'WorldService.OnRespawnPointChanged': 'RespawnPoint?',
    'InventoryService.OnSelectedSlotChanged': 'number', 'InventoryService.OnContainerChanged': 'ContainerInfo?',
    'Blocks.OnSignEditorChanged': 'SignEditor?', 'WorldService.OnBorderChanged': 'WorldBorder',
    'PlayerService.OnMovementChanged': 'MovementFlags', 'PlayerService.OnGamemodeChanged': 'string',
    'WorldService.OnDimensionChanged': 'string', 'WorldService.OnBiomeChanged': 'string', 'WorldService.OnDayChanged': 'number',
    **{'PlayerService.On' + stat + 'Changed': 'number' for stat in ['Absorption', 'Armor', 'Hunger', 'Saturation']},
    'Blocks.GetBlockChangedSignal': 'Block',
    'EntityService.GetStateChangedSignal': 'EntityState?', 'Blocks.GetBlockEntityChangedSignal': 'BlockEntityData?',
    'ItemService.GetCooldownChangedSignal': 'number', 'WorldService.GetPrecipitationChangedSignal': 'Precipitation?',
    'RenderService.OnDisplayChanged': 'DisplayInfo', 'ScoreboardService.GetScoresChangedSignal': 'ScoreRow[]?',
    'ScoreboardService.OnTeamsChanged': 'TeamRow[]', 'ScoreboardService.OnObjectivesChanged': 'ObjectiveRow[]',
    'InventoryService.OnMenuStateChanged': 'MenuChange?', 'InventoryService.OnStationChanged': 'Station?',
    'CraftingService.OnRecipeBookChanged': 'BookState?', 'Players.OnRosterChanged': 'Roster',
    'ChatService.OnCommandSuggestionsChanged': 'PopupChange?', 'ItemService.OnUseStateChanged': 'ItemUse',
    'WorldService.OnSimulationDistanceChanged': 'number', 'WorldService.OnTickRateChanged': 'number',
    'PlayerService.GetAdvancementChangedSignal': 'AdvancementChange?', 'ItemService.GetMapChangedSignal': 'MapChange?',
}
RETURNS = {
    **result_types.RETURNS,
    'WorldService.GetTickState': 'TickState?', 'WorldService.GetRespawnPoint': 'RespawnPoint?',
    'EntityService.GetLastDamageSource': 'DamageSource?',
    'EffectService.GetEffects': 'EffectInfo[]', 'EffectService.GetEffect': 'EffectInfo?',
    'Model:GetAnimationProgress': 'AnimationProgress?', 'Model:GetAnimationEndedSignal': 'Signal',
    'Model:GetAnimations': 'AnimationClip[]',
    **dict.fromkeys(('Inst:SelectText Inst:CaptureFocus Inst:ReleaseFocus Model:PlayAnimation '
                     'Model:StopAnimation Model:SetAnimationSpeed').split(), 'void'),
    'ChatService.RequestCommandSuggestions': 'CommandResult?, reason?', 'RunService.GetScriptProfile': 'ScriptProfile',
    'SoundService.PlayAt': 'LocalEffect?, reason?', 'SoundService.PlayOn': 'LocalEffect?, reason?',
    'RenderService.SpawnParticle': 'LocalEffect?, reason?', 'Inst:GetSelection': 'number, number, string',
    'Inst:IsFocused': 'boolean',
    'Blocks.GetSignEditor': 'SignEditor?', 'InventoryService.GetContainer': 'ContainerInfo?',
    'WorldService.GetBounds': 'WorldBounds?',
    'EntityService.GetState': 'EntityState?', 'Blocks.GetBlockEntity': 'BlockEntityData?, reason?',
    'WorldService.GetWeatherAt': 'Weather?', 'CameraService.GetMatrices': 'CameraMatrices?',
    'RenderService.GetDisplayInfo': 'DisplayInfo', 'RenderService.GetTextLayout': 'TextLayout',
    'ScoreboardService.GetScores': 'ScoreRow[]?', 'ScoreboardService.GetObjectives': 'ObjectiveRow[]',
    'ScoreboardService.GetTeams': 'TeamRow[]',
    **dict.fromkeys(('InventoryService.ChooseStationOption InventoryService.RenameAnvilItem '
                     'InventoryService.SetBeaconEffects InventoryService.SetLecternPage').split(), 'boolean, reason?'),
    **{key: row + '[]?, nextOffset?, reason?' for key, row in PAGES.items()},
    **dict.fromkeys(('InventoryService.SetCrafterSlot InventoryService.SelectBundleItem '
                     'CraftingService.SetRecipeBookSettings Blocks.PickBlock EntityService.PickEntity').split(), 'boolean, reason?'),
    **dict.fromkeys(('ItemService.GetMapChangedSignal PlayerService.GetAdvancementChangedSignal '
                     'WorldService.GetPrecipitationChangedSignal ScoreboardService.GetScoresChangedSignal '
                     'Blocks.GetBlockEntityChangedSignal').split(), 'Signal'),
    'InventoryService.GetMenuState': 'MenuState?, reason?', 'InventoryService.GetBundle': 'Bundle?, reason?',
    'InventoryService.GetStation': 'Station?', 'ItemService.GetUseState': 'ItemUse?',
    'CraftingService.GetRecipeDetails': 'RecipeDetails?, reason?', 'CraftingService.GetRecipeGrid': 'RecipeGrid?, reason?',
    'CraftingService.GetRecipeBookState': 'BookState?', 'PlayerService.GetAdvancement': 'AdvancementDetails?, reason?',
    'ItemService.GetMapData': 'MapData?, reason?', 'ChatService.GetCommandSuggestions': 'Suggestions?',
    'WorldService.GetHeights': 'HeightColumn[]?', 'WorldService.GetTickRate': 'number?',
    'WorldService.GetSimulationDistance': 'number?', 'WaypointService.GetLegacy': 'Waypoint[]',
    'WaypointService.GetAll': 'Waypoint[]', 'ServerService.GetConnectionInfo': 'ConnectionInfo',
    'UserInputService.GetOpenScreen': 'string?', 'CameraService.ScreenRay': 'Vector3?, Vector3?',
}

# Argument positions are one-based. Descriptions double as hover help and option completion details.
OPTION_TABLES = {
    'TraceOptions': {
        'Shape': 'String. Outline (default), Collision or Visual.',
        'Fluid': 'String. None (default), Source, Any or Water.',
        'Entities': 'String. Pickable (default), None, Living or All.',
    },
    'ParticleOptions': {
        'Color': 'Color3 or an RGB integer for dust.',
        'TargetColor': 'Color3 or RGB destination for dust_color_transition.',
        'Scale': 'Dust scale from 0.01 to 4.',
        'Block': 'Block ID, Block or Enum for block particles.',
    },
    'Appearance': {
        'FitEquipment': 'Boolean. Allow extra room for a helmet or back equipment. Defaults to false.',
        'HideWhenSleeping': 'Boolean. Hide this attachment while sleeping. Defaults to false.',
        'Offset': 'Vector3 in blocks relative to the anchor. Positive Y raises the model.',
        'Rotation': 'Vector3 in degrees around X, Y and Z.',
        'Scale': 'Number from 0.000001 to 1024. Default 1.',
        'Color': 'Color3 tint. White preserves the original colors.',
        'Transparency': 'Number from 0 (opaque) to 1 (invisible).',
        'HideInFirstPerson': 'Boolean. Defaults to true for the local player.',
    },
    'HttpOptions': {
        'Url': 'Required HTTP or HTTPS URL string.',
        'Method': 'HTTP verb as a string. Defaults to GET.',
        'Headers': 'Table of request headers. No cookies.',
        'Body': 'Request data. Maximum 8 MiB after encoding.',
        'Binary': 'Boolean. Set true for a base64 response and ReadBytes.',
    },
}
OPTIONS = {
    'WorldService.Trace': (3, 'TraceOptions'),
    'RenderService.SpawnParticle': (4, 'ParticleOptions'),
    'Model:AttachTo': (3, 'Appearance'), 'Attachment:Set': (1, 'Appearance'),
    'HttpService.Request': (1, 'HttpOptions'), 'HttpService.RequestAsync': (1, 'HttpOptions'),
}


# Client queries and action results. Publish schemas only when their declarations are present.
# Each value pairs a field type with the text shown in Docs and VS Code.
_IDENTITY = {k: (v, _ENTITY_HELP[k]) for k, v in ENTITY.items()}
_BOX = {
    'Min': ('Vector3', 'Lower corner in world coordinates.'),
    'Max': ('Vector3', 'Upper corner in world coordinates.'),
    **{side + axis: ('number', ('Minimum' if side == 'Min' else 'Maximum') + ' ' + axis + ' in blocks.')
       for side in ('Min', 'Max') for axis in 'XYZ'},
}
SCAN_FIELDS = {
    'HealthStats': {field: ('number', text) for field, text in {
        'Health': 'Current health points.', 'MaxHealth': 'Maximum health points.',
        'Absorption': 'Temporary extra health.', 'Hunger': 'Food level.', 'Saturation': 'Food saturation.',
        'Armor': 'Armor points.', 'XPLevel': 'Experience level.', 'XPProgress': 'Fraction toward the next level.',
    }.items()},
    'MovementModes': {
        'Speed': ('string', 'Speed mode, empty when disabled.'), 'SpeedValue': ('number', 'Speed setting.'),
        'Fly': ('string', 'Flight mode, empty when disabled.'), 'FlyValue': ('number', 'Flight setting.'),
    },
    'WornArmor': {slot: ('Item?', slot + ' stack, absent for an empty slot.') for slot in ('Head', 'Chest', 'Legs', 'Feet')},
    'WorldInfo': {
        'Time': ('number', 'Time of day in ticks.'), 'Day': ('number', 'World day.'),
        'Dimension': ('string', 'Dimension ID.'), 'Biome': ('string', 'Local biome ID.'),
        'Light': ('number', 'Light at the player.'), 'IsRaining': ('boolean', 'Rain flag.'),
        'IsThundering': ('boolean', 'Thunder flag.'), 'PlayerCount': ('number', 'Client player count.'),
        'FPS': ('number', 'Frames per second.'), 'Singleplayer': ('boolean', 'Local game.'),
        'Server': ('string', 'Server address, empty without a remote server.'),
    },
    'WindowPoint': {'X': ('number', 'Horizontal position.'), 'Y': ('number', 'Vertical position.')},
    'WindowSize': {'Width': ('number', 'Horizontal size.'), 'Height': ('number', 'Vertical size.'),
                   'X': ('number', 'Same as Width.'), 'Y': ('number', 'Same as Height.')},
    'ScreenSize': {'X': ('number', 'Screen width.'), 'Y': ('number', 'Screen height.')},
    'BlockBox': _BOX,
    'ActionResult': {
        'Action': ('string', 'Requested action name.'),
        'Status': ('string', 'NotSent, Unknown, Sent or Confirmed. Check actual game state separately.'),
        'Reason': ('string', 'Local or packet evidence for the current status.'),
        'Error': ('string?', 'Caught Lua error.'),
        'Results': ('ActionValues?', 'Original results at numeric indices, including nil slots.'),
        'Attempted': ('boolean?', 'True when the native action was reached.'),
        'Incomplete': ('boolean?', 'Packet evidence may be incomplete.'),
        'Sent': ('number', 'Matching outgoing packets that passed hooks.'),
        'Blocked': ('number', 'Matching blocked packets.'),
        'BlockReason': ('string?', 'Last matching block reason.'),
        'Modified': ('boolean?', 'A matching outgoing packet was edited.'),
        'PacketId': ('number?', 'Last matching outgoing packet ID.'),
        'Generation': ('number?', 'Capture generation for that packet.'),
        'Sequence': ('number?', 'Positive sequence of the last matching unmodified request.'),
    },
    'ActionValues': {'n': ('number', 'Number of original return values. Use unpack(values, 1, values.n).')},
    'BlockPower': {side: ('SidePower', 'Power from the ' + side + ' neighbor.')
                   for side in ('up', 'down', 'north', 'south', 'west', 'east')},
    'SidePower': {'Signal': ('number', 'Redstone signal from this side.'),
                  'Direct': ('number', 'Direct power from this side.')},
    'FluidState': {
        'Id': ('string', 'Fluid registry ID.'), 'Empty': ('boolean', 'True when there is no fluid.'),
        'Source': ('boolean', 'True for a source block.'), 'Amount': ('number', 'Fluid amount.'),
        'Height': ('number', 'Surface height in blocks above the bottom face.'),
        'Flow': ('Vector3?', 'Flow direction when adjacent terrain is known.'),
        **{'Flow' + axis: ('number?', axis + ' component of Flow.') for axis in 'XYZ'},
    },
    'TraceHit': {
        'Kind': ('string', 'Block, Fluid, Entity or Unloaded.'),
        'Distance': ('number', 'Distance from the origin in blocks.'),
        'Position': ('Vector3', 'Exact hit point.'), 'BlockPosition': ('Vector3?', 'Block coordinates, if present.'),
        **{axis: ('number', axis + ' coordinate of the hit.') for axis in 'XYZ'},
        **{'Block' + axis: ('number?', axis + ' coordinate of BlockPosition.') for axis in 'XYZ'},
        'Type': ('string?', 'Registry ID of the hit object.'),
        'Face': ('string?', 'Lowercase face name.'), 'Inside': ('boolean?', 'Whether the ray started inside the shape.'),
        'Id': ('number?', 'Entity ID in this world.'), 'UUID': ('string?', 'Entity UUID.'),
    },
    'EntityBox': {**_IDENTITY, **_BOX},
    'ChunkSection': {
        'SectionY': ('number', 'Vertical section coordinate.'),
        'MinY': ('number', 'First block Y.'), 'MaxY': ('number', 'Last block Y, inclusive.'),
        'OnlyAir': ('boolean', 'True if the section contains only air.'),
        'HasFluid': ('boolean', 'True if fluid is present.'),
        'RandomBlockTicks': ('boolean', 'Contains blocks eligible for random ticks.'),
        'RandomFluidTicks': ('boolean', 'Contains fluids eligible for random ticks.'),
        'Biomes': ('string[]', 'Sorted biome IDs in this section.'),
    },
    'ModifierRow': {**_IDENTITY,
                    'Modifiers': ('AttributeModifier[]', 'Client-known modifiers on synchronized attributes.'),
                    'Truncated': ('boolean?', 'Hit the modifier or attribute scan limit.')},
    'AttributeModifier': {
        'Attribute': ('string', 'Attribute registry ID.'), 'Id': ('string', 'Modifier ID.'),
        'Operation': ('string', 'How the modifier affects the attribute.'),
        'Amount': ('number', 'Numeric operand for this operation.'),
    },
}
SCAN_RESULTS = {
    'PlayerService.GetHealthStats': 'HealthStats?', 'PlayerService.GetMovementModes': 'MovementModes',
    'InventoryService.GetArmor': 'WornArmor', 'WorldService.GetInfo': 'WorldInfo?',
    'GameService.Window.GetPosition': 'WindowPoint', 'GameService.Window.GetSize': 'WindowSize',
    'GameService.Window.GetPixelSize': 'WindowSize', 'UserInputService.GetScreenSize': 'ScreenSize',
    'ActionService.Try': 'ActionResult', 'ActionService.GetActionStatus': 'string, string',
    'WorldService.GetBlockCollisions': 'BlockBox[]?, reason?',
    'Blocks.GetBoxes': 'BlockBox[]?', 'Blocks.GetSignals': 'BlockPower?', 'Blocks.GetFluid': 'FluidState?',
    'WorldService.Trace': 'TraceHit?, reason?',
    'WorldService.GetEntityCollisions': 'EntityBox[]?, reason?',
    'WorldService.GetChunkSections': 'ChunkSection[]?, reason?',
    'EntityService.GetAttributeModifierIndex': 'ModifierRow[]?, nextOffset?, reason?',
}


def enrich(api):
    api['records'] = RECORDS.copy()
    api['recordHelp'] = FIELD_HELP.copy()

    def add_scan(signature):
        name = signature.split(',')[0].rstrip('[]?')
        if name in api['records'] or name not in SCAN_FIELDS:
            return
        definitions = SCAN_FIELDS[name]
        api['records'][name] = {field: typ for field, (typ, _) in definitions.items()}
        api['recordHelp'][name] = {field: doc for field, (_, doc) in definitions.items()}
        for typ in api['records'][name].values():
            add_scan(typ)

    api['optionTables'] = OPTION_TABLES
    for group in api['services'] + api['classes']:
        for item in group['items']:
            key = group['name'] + item.get('sep', '.') + item['name']
            if key in SCAN_RESULTS:
                item['type'] = SCAN_RESULTS[key]
                add_scan(item['type'])
            if key in RETURNS:
                item['type'] = RETURNS[key]
            if key in PAYLOADS:
                item['payloadTypes'] = PAYLOADS[key]
            if key in CHANGES:
                item['changeType'] = CHANGES[key]
            if key in OPTIONS:
                item['optionsAt'], item['optionsType'] = OPTIONS[key]
