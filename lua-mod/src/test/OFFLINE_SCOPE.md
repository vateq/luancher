# Offline coverage for Minecraft 26.3

Run `powershell -NoProfile -ExecutionPolicy Bypass -File ..\build.ps1 -I src/test/offline.gradle offlineChecks` at the worktree root. The test VMs run sequentially and never start a client, game provider or launcher.

## What the fixtures model

`DoubleChecks` reads the original client JAR separately from the directory of compiled fixtures. It resolves public field and method descriptors, including inherited members, visibility, static access and return types. Anonymous implementations are checked against the real parent interfaces. Fixture-only constructors, observation fields, record boilerplate and methods supplied by mixins are excluded. The latter are checked by Knot. It also checks 18 behavioral assumptions against the original instructions, including effect updates and inventory bounds. Signature checks cannot prove behavioral equivalence. These are the boundaries used in the tests.

| Fixtures, including nested types | Behavior and limits |
| --- | --- |
| Minecraft, IntegratedServer, Gui, Screen | One client thread, queued worker jobs, local-server flag and publication state. A screen change is a test failure. No real menu, connection, server or platform. |
| Window, InputConstants, KeyMapping, TextInputManager, Options | Fixed dimensions and render distance, in-memory bindings and text input ownership. No SDL. Unimplemented option reads fail explicitly. |
| Font, GuiGraphicsExtractor, GameRenderer, Camera, TextureManager | Deterministic glyph widths, a real JOML stack, draw counts and clip depth, fixed camera and projection, release tracking. No font atlas, graphics context or upload. |
| Hud, BossHealthOverlay, Objective, Scoreboard | Title lifetimes, boss map, named objectives, display slots and score writes. No synchronization packets or score formatting. |
| Level, ClientLevel, Block, Blocks, BlockState | Overworld height range, canonical state identity, unchanged and refused writes, per-position edits, loaded IDs, UUIDs and players. No chunk generation, lighting, neighbor updates or prediction queue. Prediction branches are checked in transformed bytecode. |
| Entity, LivingEntity, Player, AbstractClientPlayer, LocalPlayer, MultiPlayerGameMode | Coordinates, finite rotations, removal, ownership and current/previous mode. No collision solver, ability changes, menus or network. |
| Inventory, Item, ItemStack | Nine hotbar positions, 36 main slots including the hotbar, seven equipment slots, item identity, count and canonical empty copies. No data component patches. |
| MobEffect, MobEffectInstance, MobEffects, Attribute, Attributes | Visible effect data, ordinary in-place merges and authoritative replacements. Registry keys stand in for registered values. No effect blending, hidden effect ticks, or attribute calculations. |
| Particle, SingleQuadParticle, ParticleTypes, BlockParticleOption, ParticleEngine | Removal, color and scale, typed options and installation marker. No codecs, registry bootstrap or particle simulation. |
| SoundManager | Tracks started instances and explicit stops. No audio device, channel latency, delayed playback or natural playback clock. |

`SelfTestChecks` also verifies failure reporting. In the menu JVM real registry reads and a transformed Minecraft instance are unavailable. A green report on those probes would be misleading. The in-game report is a separate manual check.

## Injection review

`mixinChecks` transforms the vanilla classes. `fabricHookChecks` repeats this in a fresh VM after loading the local Fabric API configurations for the client, excluding plugin-gated configurations. Read the direct-call order in the build log as bytecode order. A prior cancellation can skip all later handlers. A handler at HEAD observes an attempt and does not guarantee completion. Names below omit the Mixin suffix.

| Hooks | Thread, order and cost |
| --- | --- |
| BlockSync | Client. Only the direct write branch after Level.setBlock invalidates an edit. A deferred server state waits for the return of syncBlockState, including equal states. Fast empty-map check. |
| Timer, MenuInput | Client tick. Both timer returns use the computed vanilla interval. Menu keys run at the end of the tick, with a scoped flag around key handling. No timer clock or per-tick task queue. |
| Title, VersionText, Brand, Handshake | Title and brand override only when set. Version text modifies a returned expression. Frame duration comes from the existing clock, dispatching only subscribed states. Reload notification at successful completion. Handshake is an encoder-thread argument change, no Lua execution. |
| Connection, Velocity | Send wraps the original method. Receive wraps dispatch after the vanilla message check. Protocol and close notifications run on connection threads. Entity motion and explosion read player data only after the client-thread check. Connection handlers are maintained separately. |
| EventChat, EventGameMode, EventMinecraft, EventScreen, EventPlayer, EventJump, EventSlot, MouseButton | Client input. Cancellable actions at entry, mouse notification only. Local container close is marked solely around the inner call. Shared jump and slot code checks the client thread. Costs depend on active listeners. |
| Camera, GameRendererBob, EntityTurn, KeyboardInput, FreecamPick, FreecamScroll | Client frame and input. Rotation wraps the original call, position follows alignment, zoom modifies distance and FOV. Picking does extra tracing only in freecam. |
| Slippy, EntitySlow, NoSlow, Jesus, EntityBox, EntityGlowColor, PlayerName, PlayerTabOverlay | Shared entity and block code. Client thread or client entity checks gate overrides. Return modifiers preserve vanilla results when inactive. Box and glow use concurrent lookup tables. |
| SectionCompiler, ModelBlockRenderer | Chunk workers. Wrappers can skip block, fluid, block entity and occlusion work. Face override runs at entry. No Lua calls. Read concurrent data and shared settings only. |
| LevelRenderer, ParticleEngine, ItemPhysics, TextureGui, TextureModel | Client extraction and submission. Empty gizmo and particle listener sets skip collection. Transform or replace items only when requested. A GUI replacement cancels drawing only after success. |
| Hud, NoRender, NoRenderScreen, GameModeRelease, DialogControlSet | Client. Per-layer visibility flags at entry. Observe both mode setters, item release and dialog controls. Dialog observations occur only during creation. |
| Accessors and invokers | Minecraft, ContainerScreen, ClientInput, Entity, Hud, BossOverlay, LerpingBoss, ChatComponent, ConfirmScreen, PackConfirmScreen, DialogScreen, Checkbox, Slider and ParsedTemplate add no periodic work. |

In the tested API-first run, Fabric hooks precede chat, command, attack start and continue, protocol and disconnect hooks. Luancher precedes mouse processing and game-mode attack, use and destruction hooks. Screen and tick have calls on both sides. A renderer replacing section compilation may bypass visibility hooks. A changed render queue may affect transparency and a physics replacement may bypass collision checks. These are integration risks, not test results for third-party render or physics mods.
