package dev.luancher.mod;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import party.iroiro.luajava.Lua;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.mc;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;
import static dev.luancher.mod.LuaApi.str;

/**
 * Natives behind the Lua `Services` table. The Lua side (services.lua) wraps these into Roblox-style objects.
 * Anything marked "client only" never sends a packet.
 */
final class ServicesApi {
    private ServicesApi() {}

    static final List<Notification> NOTIFICATIONS = new ArrayList<>();

    record Notification(String title, String text, int color, long until, long start, int execution) {}

    private record SavedScreen(LuaScript owner, AbstractContainerScreen<?> screen, AbstractContainerMenu menu, Object level) {}
    private static final Map<Long, SavedScreen> SAVED = new java.util.HashMap<>();
    private static long savedId;

    /** Saved windows hold the old player and world. */
    static void forgetScreens() { SAVED.clear(); }

    static void register(Map<String, LuaApi.Native> n) {
        n.put("resource", (sc, l) -> of(resource(str(l, 1))));

        // ------------------------------------------------------------ registries / Enum
        n.put("registryHas", (sc, l) -> {
            Identifier id = id(str(l, 2));
            boolean has = switch (str(l, 1)) {
                case "item" -> BuiltInRegistries.ITEM.containsKey(id);
                case "block" -> BuiltInRegistries.BLOCK.containsKey(id);
                case "entity" -> BuiltInRegistries.ENTITY_TYPE.containsKey(id);
                case "effect" -> BuiltInRegistries.MOB_EFFECT.containsKey(id);
                case "sound" -> BuiltInRegistries.SOUND_EVENT.containsKey(id);
                default -> false;
            };
            return has ? of(id.toString()) : NIL;
        });
        n.put("registryList", (sc, l) -> {
            var keys = switch (str(l, 1)) {
                case "item" -> BuiltInRegistries.ITEM.keySet();
                case "block" -> BuiltInRegistries.BLOCK.keySet();
                case "entity" -> BuiltInRegistries.ENTITY_TYPE.keySet();
                case "effect" -> BuiltInRegistries.MOB_EFFECT.keySet();
                case "sound" -> BuiltInRegistries.SOUND_EVENT.keySet();
                default -> java.util.Set.<Identifier>of();
            };
            List<String> out = new ArrayList<>();
            keys.forEach(k -> out.add(k.toString()));
            out.sort(null);
            return of(out);
        });

        // ------------------------------------------------------------ CursorService / UserInputService
        n.put("cursorUnlock", (sc, l) -> { LuaUiScreen.open(sc); return NONE; });
        n.put("cursorLock", (sc, l) -> { LuaUiScreen.close(); return NONE; });
        n.put("cursorLocked", (sc, l) -> of(mc().mouseHandler.isMouseGrabbed()));
        n.put("mousePosition", (sc, l) -> {
            double[] m = UiApi.mouse();
            return of(m[0], m[1]);
        });
        n.put("mouseDown", (sc, l) -> {
            int b = (int) l.toNumber(1);
            var mh = mc().mouseHandler;
            if (b >= 4) return of(MouseButtons.isDown(b));
            return of(b == 2 ? mh.isRightPressed() : b == 3 ? mh.isMiddlePressed() : mh.isLeftPressed());
        });
        n.put("screenSize", (sc, l) -> {
            double[] s = UiApi.viewport();
            return of(s[0], s[1]);
        });
        n.put("watchAllKeys", (sc, l) -> { sc.watchAll(l.toBoolean(1)); return NONE; });
        n.put("screenOpen", (sc, l) -> {
            var s = mc().gui.screen();
            if (s == null) return NIL;
            return of(s instanceof LuaUiScreen ? "lua" : s.getClass().getSimpleName());
        });

        // ------------------------------------------------------------ MinecraftSettings
        n.put("settingGet", (sc, l) -> {
            String name = str(l, 1);
            if (name.equalsIgnoreCase("Perspective")) return of(mc().options.getCameraType().name());
            OptionInstance<?> o = option(name);
            Object v = o.get();
            return of(v instanceof Enum<?> e ? e.name() : v);
        });
        n.put("settingSet", (sc, l) -> {
            String name = str(l, 1);
            Options opts = mc().options;
            if (name.equalsIgnoreCase("Perspective")) {
                opts.setCameraType(CameraType.valueOf(str(l, 2).toUpperCase(Locale.ROOT)));
                return NONE;
            }
            setOption(option(name), l, 2);
            opts.save();
            return NONE;
        });
        n.put("settingList", (sc, l) -> {
            List<String> names = new ArrayList<>(OPTIONS.keySet());
            names.add("Perspective");
            return of(names);
        });

        // ------------------------------------------------------------ PlayerService
        n.put("playerSet", (sc, l) -> {
            String key = str(l, 1);
            double value = l.isBoolean(2) ? (l.toBoolean(2) ? 1 : 0) : l.toNumber(2);
            if (!Double.isFinite(value) || !Float.isFinite((float) value))
                throw new IllegalArgumentException(key + " must be a finite number in the game range");
            PlayerMods.set(sc, key, value);
            return NONE;
        });
        n.put("playerClear", (sc, l) -> { PlayerMods.clear(str(l, 1)); return NONE; });
        n.put("playerGet", (sc, l) -> {
            Double v = PlayerMods.get(str(l, 1));
            return v == null ? NIL : of(v);
        });
        n.put("playerMods", (sc, l) -> of(PlayerMods.describe()));
        n.put("playerInfo", (sc, l) -> of(playerInfo(player())));
        n.put("playerVelocity", (sc, l) -> {
            LocalPlayer p = player();
            Vec3 v = new Vec3(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            p.setDeltaMovement(l.toBoolean(4) ? p.getDeltaMovement().add(v) : v);
            return NONE;
        });
        n.put("playerJump", (sc, l) -> {
            LocalPlayer p = player();
            if (!p.onGround() && !l.toBoolean(1)) return of(false);
            p.jumpFromGround();
            return of(true);
        });
        n.put("playerSprint", (sc, l) -> { player().setSprinting(l.toBoolean(1)); return NONE; });
        n.put("playerEffects", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            for (MobEffectInstance e : player().getActiveEffects()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", e.getEffect().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                m.put("level", e.getAmplifier() + 1);
                m.put("seconds", e.getDuration() / 20.0);
                out.add(m);
            }
            return of(out);
        });
        n.put("playerEffectClient", (sc, l) -> {
            Holder<MobEffect> effect = BuiltInRegistries.MOB_EFFECT.get(id(str(l, 1)))
                .orElseThrow(() -> new IllegalArgumentException("Unknown effect: " + str(l, 1)));
            LocalPlayer p = player();
            double seconds = l.toNumber(2);
            ClientPotions.set(sc, p, effect, seconds <= 0 ? null
                : new MobEffectInstance(effect, (int) (seconds * 20), Math.max(0, (int) l.toNumber(3) - 1), false, false, true));
            return NONE;
        });
        n.put("playerRespawn", (sc, l) -> {
            send(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
            return NONE;
        });
        n.put("playerCommand", (sc, l) -> {
            String cmd = str(l, 1);
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            if (!ScriptManager.allowChat(sc)) throw new IllegalStateException("Too fast: at most 1 command per second");
            player().connection.sendCommand(cmd);
            return NONE;
        });

        // ------------------------------------------------------------ ItemService
        n.put("invItems", (sc, l) -> {
            LocalPlayer p = player();
            List<Object> out = new ArrayList<>();
            for (int i = 0; i < 41; i++) {
                Map<String, Object> m = itemFull(p, p.getInventory().getItem(i));
                if (m != null) m.put("slot", i + 1);
                out.add(m == null ? Map.of("slot", i + 1, "id", "minecraft:air", "count", 0, "empty", true) : m);
            }
            return of(out);
        });
        n.put("invItem", (sc, l) -> {
            LocalPlayer p = player();
            int slot = slotIndex((int) l.toNumber(1));
            Map<String, Object> m = itemFull(p, p.getInventory().getItem(slot));
            if (m != null) m.put("slot", slot + 1);
            return m == null ? NIL : of(m);
        });
        n.put("releaseUse", (sc, l) -> {
            LocalPlayer p = player();
            if (p.isUsingItem()) mc().gameMode.releaseUsingItem(p);
            return NONE;
        });
        n.put("useOffhand", (sc, l) -> of(LuaApi.result(mc().gameMode.useItem(LuaApi.actionPlayer(), InteractionHand.OFF_HAND))));
        n.put("usingItem", (sc, l) -> {
            LocalPlayer p = player();
            return of(p.isUsingItem(), (double) p.getTicksUsingItem());
        });
        n.put("attackCharge", (sc, l) -> of((double) player().getAttackStrengthScale(0f)));
        n.put("itemCooldown", (sc, l) -> {
            LocalPlayer p = player();
            ItemStack s = p.getInventory().getItem(slotIndex((int) l.toNumber(1)));
            return of((double) p.getCooldowns().getCooldownPercent(s, 0f));
        });
        n.put("swapToHotbar", (sc, l) -> {
            LocalPlayer p = player();
            int inv = slotIndex((int) l.toNumber(1));
            int hotbar = (int) l.toNumber(2) - 1;
            if (hotbar < 0 || hotbar > 8) throw new IllegalArgumentException("The hotbar slot must be 1-9");
            if (p.containerMenu != p.inventoryMenu) throw new IllegalStateException("Close the open container first");
            mc().gameMode.handleContainerInput(p.inventoryMenu.containerId, menuSlot(inv), hotbar, ContainerInput.SWAP, p);
            return NONE;
        });
        n.put("dropSelected", (sc, l) -> { mc().gameMode.dropItem(LuaApi.actionPlayer(), l.toBoolean(1)); return NONE; });
        n.put("swapHands", (sc, l) -> {
            send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
            return NONE;
        });

        // ------------------------------------------------------------ InventoryService
        n.put("invOpen", (sc, l) -> {
            LocalPlayer p = player();
            mc().gui.setScreen(new InventoryScreen(p));
            return NONE;
        });
        n.put("invClose", (sc, l) -> {
            LocalPlayer p = player();
            boolean noPackets = l.toBoolean(1);
            if (noPackets) {
                // The server still thinks the container is open; only the client forgets it.
                p.clientSideCloseContainer();
            } else {
                p.closeContainer();
            }
            if (mc().gui.screen() instanceof AbstractContainerScreen<?>) mc().gui.setScreen(null);
            return NONE;
        });
        // invSaveScreen() remembers the open container window. invRestoreScreen(id) shows it again without asking the server.
        n.put("invSaveScreen", (sc, l) -> {
            LocalPlayer p = player();
            if (!(mc().gui.screen() instanceof AbstractContainerScreen<?> screen)) return NONE;
            SAVED.values().removeIf(s -> s.level != mc().level);
            if (SAVED.values().stream().filter(s -> s.owner == sc).count() >= 16)
                throw new IllegalStateException("SaveScreen: this script already saved 16 windows. Discard one first.");
            SAVED.put(++savedId, new SavedScreen(sc, screen, p.containerMenu, mc().level));
            return of((double) savedId, (double) p.containerMenu.containerId, screen.getTitle().getString());
        });
        n.put("invRestoreScreen", (sc, l) -> {
            LocalPlayer p = player();
            SavedScreen s = SAVED.get((long) l.toNumber(1));
            // Slots of a window from another world point at a player that no longer exists.
            if (s == null || s.owner != sc || s.level != mc().level || !p.isAlive()) return of(false);
            p.containerMenu = s.menu;
            mc().gui.setScreen(s.screen);
            return of(true);
        });
        n.put("invDiscardScreen", (sc, l) -> {
            SavedScreen s = SAVED.get((long) l.toNumber(1));
            if (s != null && s.owner == sc) SAVED.remove((long) l.toNumber(1));
            return NONE;
        });
        n.put("invIsOpen", (sc, l) -> of(mc().gui.screen() instanceof AbstractContainerScreen<?>));
        n.put("containerInfo", (sc, l) -> {
            LocalPlayer p = player();
            AbstractContainerMenu menu = p.containerMenu;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", menu.containerId);
            m.put("slots", menu.slots.size());
            m.put("isPlayerInventory", menu == p.inventoryMenu);
            m.put("ghost", mc().gui.screen() instanceof GhostInventoryScreen);
            String type = "inventory";
            try { if (menu != p.inventoryMenu) type = BuiltInRegistries.MENU.getKey(menu.getType()).toString(); } catch (Throwable ignored) { }
            m.put("type", type);
            m.put("title", mc().gui.screen() == null ? "" : mc().gui.screen().getTitle().getString());
            return of(m);
        });
        n.put("containerItems", (sc, l) -> {
            LocalPlayer p = player();
            List<Object> out = new ArrayList<>();
            AbstractContainerMenu menu = p.containerMenu;
            for (int i = 0; i < menu.slots.size(); i++) {
                var slot = menu.slots.get(i);
                Map<String, Object> m = itemFull(p, slot.getItem());
                if (m == null) m = new LinkedHashMap<>(Map.of("id", "minecraft:air", "count", 0, "empty", true));
                m.put("slot", i + 1);
                m.put("playerSlot", slot.container == p.getInventory());
                out.add(m);
            }
            return of(out);
        });
        n.put("containerClick", (sc, l) -> {
            LocalPlayer p = player();
            AbstractContainerMenu menu = p.containerMenu;
            int slot = (int) l.toNumber(1) - 1;
            if (slot < -1 || slot >= menu.slots.size()) throw new IllegalArgumentException("There is no slot " + (slot + 1));
            ContainerInput input = ContainerInput.valueOf(str(l, 3).toUpperCase(Locale.ROOT));
            if (mc().gui.screen() instanceof GhostInventoryScreen) return of(false);
            mc().gameMode.handleContainerInput(menu.containerId, slot < 0 ? -999 : slot, (int) l.toNumber(2), input, p);
            return of(true);
        });

        // ------------------------------------------------------------ PacketService
        n.put("packetSend", (sc, l) -> { send(packet(str(l, 1), l)); return NONE; });

        // ------------------------------------------------------------ Blocks / workspace
        n.put("blockGet", (sc, l) -> of(blockMap(pos(l, 1))));
        n.put("blocksInRadius", (sc, l) -> {
            String filter = l.isNoneOrNil(2) ? "" : str(l, 2);
            int limit = l.isNoneOrNil(3) ? 4096 : (int) l.toNumber(3);
            LocalPlayer p = player();
            // With block kinds given ("a;b;c"): a fast scan of the loaded chunks (sections without them are skipped),
            // as far as the client has chunks (the whole render distance).
            if (!filter.isEmpty()) return of(findBlocks(p.position().add(0, p.getEyeHeight() * 0.5, 0), filter,
                Math.min(loadedRange(), Math.max(0, l.toNumber(1))), limit));
            double r = Math.min(24, Math.max(0, l.toNumber(1)));
            Vec3 c = p.position().add(0, p.getEyeHeight() * 0.5, 0);
            List<BlockPos> found = new ArrayList<>();
            int ri = (int) Math.ceil(r);
            BlockPos base = BlockPos.containing(c);
            for (int x = -ri; x <= ri; x++) for (int y = -ri; y <= ri; y++) for (int z = -ri; z <= ri; z++) {
                BlockPos bp = base.offset(x, y, z);
                if (Vec3.atCenterOf(bp).distanceTo(c) > r) continue;
                BlockState st = WorldEdits.realState(bp);
                if (WorldEdits.deleted(bp)) continue;
                if (st.isAir()) continue;
                if (!filter.isEmpty() && !BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString().equals(filter)) continue;
                found.add(bp);
            }
            found.sort(Comparator.comparingDouble(bp -> Vec3.atCenterOf(bp).distanceToSqr(c)));
            List<Object> out = new ArrayList<>();
            for (int i = 0; i < Math.min(limit, found.size()); i++) out.add(blockMap(found.get(i)));
            return of(out);
        });
        // renderBlocks(filter, limit?, fromCamera?): blocks of these kinds in every loaded chunk (everything the game can
        // render), nearest to the camera (or the player) first.
        n.put("renderBlocks", (sc, l) -> {
            LocalPlayer p = player();
            String filter = str(l, 1);
            int limit = l.isNoneOrNil(2) ? 4096 : (int) l.toNumber(2);
            Vec3 c = (l.isNoneOrNil(3) || l.toBoolean(3)) ? renderCenter(p) : p.position();
            return of(findBlocks(c, filter, loadedRange() * 2, limit));
        });
        // renderEntities(limit?, fromCamera?): every entity the client knows (all it can render), nearest first.
        n.put("renderEntities", (sc, l) -> {
            LocalPlayer p = player();
            int limit = l.isNoneOrNil(1) ? 4096 : (int) l.toNumber(1);
            Vec3 c = (l.isNoneOrNil(2) || l.toBoolean(2)) ? renderCenter(p) : p.position();
            List<Entity> list = new ArrayList<>();
            for (Entity e : mc().level.entitiesForRendering()) if (e != p && e.isAlive()) list.add(e);
            list.sort(Comparator.comparingDouble(e -> e.position().distanceToSqr(c)));
            List<Object> out = new ArrayList<>();
            for (int i = 0; i < Math.min(limit, list.size()); i++) out.add(entityMap(list.get(i), p));
            return of(out);
        });
        n.put("blockTarget", (sc, l) -> {
            if (mc().hitResult instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) return of(blockMap(b.getBlockPos()));
            return NIL;
        });
        n.put("blockSetTransparency", (sc, l) -> { WorldEdits.setTransparency(sc, pos(l, 1), l.toNumber(4)); return NONE; });
        n.put("blockResetAllTransparency", (sc, l) -> {
            WorldEdits.resetTransparency(sc);
            return NONE;
        });
        n.put("blockDelete", (sc, l) -> of(WorldEdits.delete(sc, pos(l, 1))));
        n.put("blockUndelete", (sc, l) -> of(WorldEdits.undelete(sc, pos(l, 1))));
        n.put("nilInstances", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            WorldEdits.checkDeleted();
            WorldEdits.DELETED.forEach((k, st) -> {
                BlockPos bp = BlockPos.of(k);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("x", bp.getX()); m.put("y", bp.getY()); m.put("z", bp.getZ());
                m.put("id", BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString());
                m.put("name", st.getBlock().getName().getString());
                out.add(m);
            });
            return of(out);
        });
        n.put("blockHighlight", (sc, l) -> {
            BlockPos bp = pos(l, 1);
            int color = (int) l.toNumber(4);
            WorldEdits.highlight(sc, WorldEdits.BLOCK_HIGHLIGHTS, bp.asLong(), color);
            return NONE;
        });
        n.put("clearHighlights", (sc, l) -> { WorldEdits.clearHighlights(sc); return NONE; });
        n.put("blockBreakStep", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            BlockPos bp = pos(l, 1);
            if (WorldEdits.realState(bp).isAir()) return of(true);
            Direction face = faceTowards(p, bp);
            if (!canClick(p, bp)) return of(false);
            if (l.toBoolean(4)) {
                syncMiningTool();
                mc().gameMode.startDestroyBlock(bp, face);
            } else mc().gameMode.continueDestroyBlock(bp, face);
            p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
            return of(mc().level.getBlockState(bp).isAir());
        });
        // blockPacketMine(x, y, z, action, face?): sends only the mining packet (start / stop / abort) for that block.
        // START alone breaks instant blocks. STOP is only for a server with a remembered target.
        n.put("blockPacketMine", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            BlockPos bp = pos(l, 1);
            String action = LuaApi.str(l, 4);
            Direction face = l.isNoneOrNil(5) ? faceTowards(p, bp) : Direction.byName(LuaApi.str(l, 5).toLowerCase(java.util.Locale.ROOT));
            if (face == null) face = Direction.UP;
            var a = switch (action) {
                case "start" -> net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
                case "stop" -> net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;
                case "abort" -> net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;
                default -> throw new IllegalArgumentException("PacketMine: action is start, stop or abort");
            };
            if (!action.equals("abort")) syncMiningTool();
            p.connection.send(new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(a, bp, face));
            if (!action.equals("abort")) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
            return NONE;
        });
        // blockBreakTicks(x, y, z): how many ticks mining this block takes with the held item (vanilla formula).
        n.put("blockBreakTicks", (sc, l) -> {
            LocalPlayer p = player();
            BlockPos bp = pos(l, 1);
            var st = WorldEdits.realState(bp);
            if (st.isAir()) return of(0d);
            if (p.hasInfiniteMaterials()) return of(1d);
            float perTick = st.getDestroyProgress(p, mc().level, bp);
            if (!(perTick > 0)) return of(-1d);
            if (perTick >= 1) return of(1d);
            // ServerGameMode multiplies progress in float precision. Rounding a
            // double reciprocal up adds a spurious tick for e.g. 0.04f * 25.
            double ticks = Math.ceil(1d / perTick);
            return of(perTick * (float) (ticks - 1) >= 1 ? ticks - 1 : ticks);
        });
        n.put("blockStopBreak", (sc, l) -> { if (mc().gameMode != null) mc().gameMode.stopDestroyBlock(); return NONE; });
        // blockPlace(x, y, z, face?, offhand?, airplace?, swing?): places the held block at x, y, z.
        // Against a neighbouring block when there is one; otherwise (airplace, the default) right in the air:
        // the click goes to the empty spot itself, which the game fills because air can be replaced.
        n.put("blockPlace", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            BlockPos bp = pos(l, 1);
            Direction want = l.isNoneOrNil(4) ? null : Direction.byName(LuaApi.str(l, 4).toLowerCase(java.util.Locale.ROOT));
            InteractionHand hand = !l.isNoneOrNil(5) && l.toBoolean(5) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            boolean air = l.isNoneOrNil(6) || l.toBoolean(6);
            boolean swing = l.isNoneOrNil(7) || l.toBoolean(7);
            if (mc().level.isOutsideBuildHeight(bp)) return of(false, "Outside the build height");
            if (!WorldEdits.realState(bp).canBeReplaced()) return of(false, "There is already a block there");
            double range = PlayerMods.serverRange(p, Attributes.BLOCK_INTERACTION_RANGE) + 1;
            Vec3 eye = p.getEyePosition();
            boolean tooFar = false;
            BlockHitResult hitResult = null;
            for (Direction d : Direction.values()) {
                if (want != null && d != want.getOpposite()) continue;
                BlockPos against = bp.relative(d);
                if (mc().level.isOutsideBuildHeight(against) || WorldEdits.realState(against).canBeReplaced()) continue;
                if (new AABB(against).distanceToSqr(eye) >= range * range) {
                    tooFar = true;
                    continue;
                }
                Direction face = d.getOpposite();
                Vec3 hit = Vec3.atCenterOf(against).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
                hitResult = new BlockHitResult(hit, face, against, false);
                break;
            }
            if (hitResult == null) {
                if (!air) return of(false, tooFar ? "No support block in reach" : "No block next to it to place against");
                if (new AABB(bp).distanceToSqr(eye) >= range * range) return of(false, "Block is out of reach");
                Direction face = want != null ? want : faceTowards(p, bp);
                hitResult = new BlockHitResult(Vec3.atCenterOf(bp), face, bp, false);
            }
            var r = mc().gameMode.useItemOn(p, hand, hitResult);
            if (r.consumesAction() && swing) p.swing(hand, (hand == InteractionHand.MAIN_HAND ? p.getMainHandItem() : p.getOffhandItem()).getInteractAnimation(), false);
            return LuaApi.result(r);
        });
        n.put("blockInteract", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            BlockPos bp = pos(l, 1);
            if (!canClick(p, bp)) return of(false, "Block is out of reach");
            Direction face = faceTowards(p, bp);
            Vec3 hit = Vec3.atCenterOf(bp).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            var r = mc().gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, bp, false));
            if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
            return LuaApi.result(r);
        });
        n.put("raycast", (sc, l) -> {
            LocalPlayer p = player();
            Vec3 from, dir;
            double dist;
            if (l.isNoneOrNil(2)) {
                from = p.getEyePosition();
                dir = p.getViewVector(1f);
                dist = l.isNoneOrNil(1) ? 20 : l.toNumber(1);
            } else {
                from = new Vec3(l.toNumber(1), l.toNumber(2), l.toNumber(3));
                dir = new Vec3(l.toNumber(4), l.toNumber(5), l.toNumber(6)).normalize();
                dist = l.isNoneOrNil(7) ? 20 : l.toNumber(7);
            }
            dist = Math.min(256, dist);
            Vec3 to = from.add(dir.scale(dist));
            BlockHitResult hit = mc().level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            Entity best = null;
            double bestD = hit.getType() == HitResult.Type.MISS ? dist : hit.getLocation().distanceTo(from);
            AABB area = new AABB(from, to).inflate(1);
            for (Entity e : mc().level.getEntities(p, area, e -> e.isPickable() && !e.isSpectator())) {
                var clip = e.getBoundingBox().inflate(e.getPickRadius()).clip(from, to);
                if (clip.isPresent() && clip.get().distanceTo(from) < bestD) { best = e; bestD = clip.get().distanceTo(from); }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            if (best != null) {
                m.put("type", "entity");
                m.put("entity", entityMap(best, p));
            } else if (hit.getType() == HitResult.Type.BLOCK) {
                m.put("type", "block");
                m.put("block", blockMap(hit.getBlockPos()));
                m.put("face", hit.getDirection().getSerializedName());
            } else return NIL;
            Vec3 at = from.add(dir.scale(bestD));
            m.put("x", at.x); m.put("y", at.y); m.put("z", at.z);
            m.put("distance", bestD);
            return of(m);
        });
        n.put("worldInfo", (sc, l) -> {
            ClientLevel lv = mc().level;
            if (lv == null) throw new IllegalStateException("Not in a world");
            Map<String, Object> m = new LinkedHashMap<>();
            long t = lv.getDefaultClockTime();
            m.put("time", (double) (t % 24000));
            m.put("day", (double) (t / 24000));
            m.put("raining", lv.isRaining());
            m.put("thundering", lv.isThundering());
            m.put("dimension", lv.dimension().identifier().toString());
            LocalPlayer p = mc().player;
            if (p != null) {
                m.put("biome", lv.getBiome(p.blockPosition()).unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                m.put("light", lv.getMaxLocalRawBrightness(p.blockPosition()));
            }
            m.put("fps", mc().getFps());
            m.put("singleplayer", mc().hasSingleplayerServer());
            var server = mc().getCurrentServer();
            m.put("server", server == null ? "" : server.ip);
            m.put("playerCount", lv.players().size());
            return of(m);
        });

        // ------------------------------------------------------------ EntityService / Players
        n.put("entities", (sc, l) -> {
            LocalPlayer p = player();
            double r = Math.min(loadedRange(), l.isNoneOrNil(1) ? 32 : l.toNumber(1));
            String filter = l.isNoneOrNil(2) ? "" : str(l, 2);
            boolean playersOnly = filter.equals("players");
            boolean livingOnly = filter.equals("living");
            String typeId = (filter.isEmpty() || playersOnly || livingOnly) ? "" : id(filter).toString();
            List<Entity> list = new ArrayList<>();
            for (Entity e : mc().level.entitiesForRendering()) {
                if (e == p || !e.isAlive() || e.distanceTo(p) > r) continue;
                if (playersOnly && !(e instanceof Player)) continue;
                if (livingOnly && !(e instanceof LivingEntity)) continue;
                if (!typeId.isEmpty() && !BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(typeId)) continue;
                list.add(e);
            }
            list.sort(Comparator.comparingDouble(e -> e.distanceToSqr(p)));
            List<Object> out = new ArrayList<>();
            for (Entity e : list) out.add(entityMap(e, p));
            return of(out);
        });
        n.put("players", (sc, l) -> {
            LocalPlayer p = player();
            List<Object> out = new ArrayList<>();
            for (Player other : mc().level.players()) out.add(entityMap(other, p));
            return of(out);
        });
        n.put("entityGet", (sc, l) -> {
            Entity e = mc().level == null ? null : mc().level.getEntity((int) l.toNumber(1));
            return e == null ? NIL : of(entityMap(e, player()));
        });
        n.put("entityAttack", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            Entity e = entity(l, 1);
            // Vanilla disconnects clients for these targets, even in single player.
            if (e == p || e instanceof net.minecraft.world.entity.item.ItemEntity
                    || e instanceof net.minecraft.world.entity.ExperienceOrb
                    || e instanceof net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow && !arrow.isAttackable())
                throw new IllegalArgumentException("The server does not allow attacking this entity");
            var hand = p.getMainHandItem();
            // The component on a weapon can specify its own minimum, maximum
            // and hitbox margin. Only the default range comes from SetReach.
            if (hand.has(net.minecraft.core.component.DataComponents.ATTACK_RANGE)) {
                if (!p.isWithinAttackRange(hand, e.getBoundingBox(), 3)) return NONE;
            } else {
                double reach = (float) PlayerMods.serverRange(p, Attributes.ENTITY_INTERACTION_RANGE) + 3d;
                if (e.getBoundingBox().distanceToSqr(p.getEyePosition()) > reach * reach) return NONE;
            }
            mc().gameMode.attack(p, e);
            p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
            return NONE;
        });
        n.put("entityInteract", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            Entity e = entity(l, 1);
            double reach = PlayerMods.serverRange(p, Attributes.ENTITY_INTERACTION_RANGE) + 3;
            if (e.getBoundingBox().distanceToSqr(p.getEyePosition()) >= reach * reach)
                return of(false, "Entity is out of reach");
            return LuaApi.result(mc().gameMode.interact(p, e, new EntityHitResult(e), InteractionHand.MAIN_HAND));
        });
        n.put("entityHighlight", (sc, l) -> {
            Entity e = entity(l, 1);
            int color = (int) l.toNumber(2);
            WorldEdits.highlight(sc, WorldEdits.ENTITY_HIGHLIGHTS, e.getId(), color);
            return NONE;
        });

        // ------------------------------------------------------------ VillagerService
        n.put("villagers", (sc, l) -> {
            LocalPlayer p = player();
            double r = Math.min(64, l.isNoneOrNil(1) ? 16 : l.toNumber(1));
            List<AbstractVillager> list = new ArrayList<>();
            for (Entity e : mc().level.entitiesForRendering()) {
                if (e instanceof AbstractVillager v && v.isAlive() && v.distanceTo(p) <= r) list.add(v);
            }
            list.sort(Comparator.comparingDouble(e -> e.distanceToSqr(p)));
            List<Object> out = new ArrayList<>();
            for (AbstractVillager v : list) {
                Map<String, Object> m = entityMap(v, p);
                if (v instanceof Villager vil) {
                    try {
                        m.put("profession", vil.getVillagerData().profession().unwrapKey().map(k -> k.identifier().getPath()).orElse("none"));
                        m.put("level", vil.getVillagerData().level());
                    } catch (Throwable ignored) { }
                } else m.put("profession", "wandering_trader");
                out.add(m);
            }
            return of(out);
        });
        n.put("tradesOpen", (sc, l) -> of(player().containerMenu instanceof MerchantMenu));
        n.put("trades", (sc, l) -> {
            if (!(player().containerMenu instanceof MerchantMenu menu)) throw new IllegalStateException("The trading window is not open");
            List<Object> out = new ArrayList<>();
            int i = 0;
            for (MerchantOffer offer : menu.getOffers()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("index", ++i);
                m.put("costA", stackMini(offer.getCostA()));
                m.put("costB", stackMini(offer.getCostB()));
                m.put("result", stackMini(offer.getResult()));
                m.put("uses", offer.getUses());
                m.put("maxUses", offer.getMaxUses());
                m.put("outOfStock", offer.isOutOfStock());
                out.add(m);
            }
            return of(out);
        });
        n.put("tradeSelect", (sc, l) -> {
            LocalPlayer p = player();
            if (!(p.containerMenu instanceof MerchantMenu menu)) throw new IllegalStateException("The trading window is not open");
            int index = (int) l.toNumber(1) - 1;
            if (index < 0 || index >= menu.getOffers().size()) throw new IllegalArgumentException("There is no offer " + (index + 1));
            menu.setSelectionHint(index);
            menu.tryMoveItems(index);
            send(new ServerboundSelectTradePacket(index));
            return NONE;
        });
        n.put("tradeTake", (sc, l) -> {
            LocalPlayer p = player();
            if (!(p.containerMenu instanceof MerchantMenu menu)) throw new IllegalStateException("The trading window is not open");
            boolean ready = !menu.getSlot(2).getItem().isEmpty();
            if (ready) mc().gameMode.handleContainerInput(menu.containerId, 2, 0, ContainerInput.QUICK_MOVE, p);
            return of(ready);
        });

        // ------------------------------------------------------------ GhostService (client only, no packets)
        n.put("ghostItem", (sc, l) -> {
            LocalPlayer p = player();
            int slot = slotIndex((int) l.toNumber(1));
            ItemStack stack = stack(str(l, 2), l.isNoneOrNil(3) ? 1 : (int) l.toNumber(3));
            if (!l.isNoneOrNil(4) && !str(l, 4).isEmpty()) stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(str(l, 4)));
            Ghost.showItem(sc, p, slot, stack);
            return NONE;
        });
        n.put("ghostBlock", (sc, l) -> {
            Block b = BuiltInRegistries.BLOCK.getOptional(id(str(l, 4)))
                .orElseThrow(() -> new IllegalArgumentException("Unknown block: " + str(l, 4)));
            WorldEdits.ghostBlock(sc, pos(l, 1), b.defaultBlockState());
            return NONE;
        });
        n.put("ghostEntity", (sc, l) -> {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(id(str(l, 1)))
                .orElseThrow(() -> new IllegalArgumentException("Unknown entity: " + str(l, 1)));
            Entity e = type.create(mc().level, EntitySpawnReason.COMMAND);
            if (e == null) throw new IllegalArgumentException("Could not create the entity " + str(l, 1));
            e.snapTo(l.toNumber(2), l.toNumber(3), l.toNumber(4), (float) (l.isNoneOrNil(6) ? 0 : l.toNumber(6)), 0f);
            if (!l.isNoneOrNil(5) && !str(l, 5).isEmpty()) {
                e.setCustomName(Component.literal(str(l, 5)));
                e.setCustomNameVisible(true);
            }
            e.setNoGravity(true);
            e.setSilent(true);
            return of((double) WorldEdits.ghostEntity(sc, e));
        });
        n.put("ghostEntityMove", (sc, l) -> {
            Entity e = entity(l, 1);
            WorldEdits.moveGhost(sc, e, l.toNumber(2), l.toNumber(3), l.toNumber(4));
            return NONE;
        });
        n.put("ghostEntityRemove", (sc, l) -> {
            int id = (int) l.toNumber(1);
            WorldEdits.destroyGhost(sc, id);
            return NONE;
        });
        n.put("ghostInventory", (sc, l) -> {
            Map<Integer, ItemStack> items = new HashMap<>();
            String spec = str(l, 3);
            for (String part : spec.split(";")) {
                if (part.isBlank()) continue;
                String[] kv = part.split("=", 2);
                String[] idCount = kv[1].split("\\*", 3);
                ItemStack s = stack(idCount[0], idCount.length > 1 ? Integer.parseInt(idCount[1]) : 1);
                if (idCount.length > 2 && !idCount[2].isEmpty()) s.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(idCount[2]));
                items.put(Integer.parseInt(kv[0]) - 1, s);
            }
            GhostInventoryScreen g = GhostInventoryScreen.open(sc, (int) l.toNumber(1), str(l, 2), items);
            return of((double) g.ghostId);
        });
        n.put("ghostInventorySet", (sc, l) -> {
            GhostInventoryScreen g = GhostInventoryScreen.current((int) l.toNumber(1));
            if (g == null) return of(false);
            int slot = (int) l.toNumber(2) - 1;
            if (slot < 0 || slot >= g.container.getContainerSize()) return of(false);
            ItemStack s = stack(str(l, 3), l.isNoneOrNil(4) ? 1 : (int) l.toNumber(4));
            if (!l.isNoneOrNil(5) && !str(l, 5).isEmpty()) s.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(str(l, 5)));
            g.container.setItem(slot, s);
            return of(true);
        });
        n.put("ghostInventoryClose", (sc, l) -> {
            if (GhostInventoryScreen.current((int) l.toNumber(1)) != null) mc().gui.setScreen(null);
            return NONE;
        });
        n.put("ghostClear", (sc, l) -> { Ghost.reset(null); clearGhosts(); return NONE; });

        // ------------------------------------------------------------ Render / Sound / Notifications
        n.put("fullbright", (sc, l) -> {
            ClientPotions.fullbright(sc, l.toBoolean(1));
            return NONE;
        });
        n.put("playSound", (sc, l) -> {
            SoundEvent ev = BuiltInRegistries.SOUND_EVENT.getOptional(id(str(l, 1)))
                .orElseThrow(() -> new IllegalArgumentException("Unknown sound: " + str(l, 1)));
            float volume = l.isNoneOrNil(2) ? 1f : (float) l.toNumber(2);
            float pitch = l.isNoneOrNil(3) ? 1f : (float) l.toNumber(3);
            LocalEffects.playUi(sc, SimpleSoundInstance.forUI(ev, pitch, volume));
            return NONE;
        });
        n.put("notify", (sc, l) -> {
            long now = System.currentTimeMillis();
            double seconds = l.isNoneOrNil(3) ? 4 : Math.max(0.5, Math.min(30, l.toNumber(3)));
            synchronized (NOTIFICATIONS) {
                if (NOTIFICATIONS.size() >= 6) NOTIFICATIONS.remove(0);
                NOTIFICATIONS.add(new Notification(str(l, 1), str(l, 2), l.isNoneOrNil(4) ? (Ui.ACCENT & 0xFFFFFF) : (int) l.toNumber(4),
                    now + (long) (seconds * 1000), now, sc.execution));
            }
            return NONE;
        });
        n.put("cameraInfo", (sc, l) -> {
            Entity cam = mc().getCameraEntity();
            if (cam == null) return NIL;
            Map<String, Object> m = new LinkedHashMap<>();
            Vec3 eye = cam.getEyePosition();
            m.put("x", eye.x); m.put("y", eye.y); m.put("z", eye.z);
            m.put("yaw", (double) cam.getYRot()); m.put("pitch", (double) cam.getXRot());
            Vec3 look = cam.getViewVector(1f);
            m.put("lx", look.x); m.put("ly", look.y); m.put("lz", look.z);
            m.put("perspective", mc().options.getCameraType().name());
            m.put("fov", mc().options.fov().get());
            return of(m);
        });

        // ------------------------------------------------------------ StorageService
        n.put("storageGet", (sc, l) -> {
            String v = Storage.get(sc.name, str(l, 1));
            return v == null ? NIL : of(v);
        });
        n.put("storageSet", (sc, l) -> {
            Storage.set(sc.name, str(l, 1), l.isNoneOrNil(2) ? null : str(l, 2));
            return NONE;
        });
        n.put("storageKeys", (sc, l) -> of(Storage.keys(sc.name)));
    }

    // ------------------------------------------------------------------ lifecycle

    static void tick(Minecraft mc) {
        Ghost.checkInventory(mc.player);
        ClientFeature.PLAYER.accept(mc, PlayerMods::tick);
        ClientFeature.PACKET_DRAIN.run(PacketHooks::drain);
        ClientFeature.POTIONS.accept(mc.player, ClientPotions::tick);
        long now = System.currentTimeMillis();
        synchronized (NOTIFICATIONS) { NOTIFICATIONS.removeIf(n -> n.until() < now); }
    }

    /** Removes what a script's code created: UI, listeners, commands, drawings, downloads. Game changes stay. */
    static void releaseCode(LuaScript s) {
        if (s.status() != LuaScript.Status.FINISHED) {
            synchronized (NOTIFICATIONS) { NOTIFICATIONS.removeIf(n -> n.execution == s.execution); }
            if (mc().gui.screen() instanceof GhostInventoryScreen g && g.owner == s) mc().gui.setScreen(null);
        }
        PacketHooks.releaseListeners(s);
        PacketSpy.releaseOwnedBy(s);
        PacketSpy.releaseHeld(s);
        SAVED.values().removeIf(w -> s == null || w.owner == s);
        PacketHookApi.releaseOwnedBy(s);
        Events.releaseOwnedBy(s);
        LuancherApi.releaseOwnedBy(s);
        Textures.releaseOwnedBy(s);
        DiscordRpc.releaseOwnedBy(s);
        UiApi.removeOwnedBy(s);
        ExtraApi.releaseCode(s);
        Render3D.releaseOwnedBy(s);
        DialogsApi.releaseOwnedBy(s);
        if (mc().gui.screen() instanceof LuaUiScreen ui && ui.owner == s) LuaUiScreen.close();
    }

    /** Whether the script still owns something that keeps it alive (see LuaScript.busy). */
    static boolean ownsResources(LuaScript s) {
        return UiApi.owns(s) || ScriptGui.owns(s) || Billboards.owns(s) || Render3D.owns(s) || ExtraApi.ownsCommands(s)
            || NetApi.owns(s) || PacketHooks.LISTENERS.contains(s) || PacketSpy.owns(s) || PacketHookApi.owns(s) || Events.owns(s) || Textures.owns(s) || DiscordRpc.owns(s) || DialogsApi.owns(s);
    }

    /** "Reset game": undoes every change scripts made to the game (movement, hitboxes, x-ray, camera, ghosts, packet blocks...). */
    static void resetGame() {
        ClientFeature.PLAYER.cleanup(() -> PlayerMods.releaseOwnedBy(null));
        ClientFeature.PACKET_DRAIN.cleanup(PacketHooks::clearBlocks);
        ClientFeature.PACKET_DRAIN.cleanup(PacketHooks::resetMoves);
        ClientFeature.SERVICES.cleanup(ExtraApi::resetGame);
        ClientFeature.VERSION.cleanup(VersionSpoof::reset);
        ClientFeature.HUD.cleanup(HudApi::resetGame);
        ClientFeature.ENTITIES.cleanup(EntityData::resetAll);
        ClientFeature.WORLD.cleanup(WorldEdits::restoreAll);
        ClientFeature.WORLD.cleanup(ServicesApi::clearGhosts);
        ClientFeature.ITEMS.cleanup(Items::stopHolding);
        ClientFeature.KEYS.cleanup(Controls::releaseAll);
        ClientFeature.CAMERA.cleanup(Controls::cancelCamera);
        ClientFeature.POTIONS.cleanup(() -> ClientPotions.end(null, false));
        LuaLog.info("Luancher", "Game reset completed");
    }

    static void clearGhosts() {
        Ghost.resetItems(null);
        WorldEdits.clearGhosts();
        if (mc().gui.screen() instanceof GhostInventoryScreen) mc().gui.setScreen(null);
    }

    static void onLeave() {
        ClientFeature.PLAYER.cleanup(PlayerMods::detach);
        Ghost.forgetItems();
        WorldEdits.forget();
        XRay.forget();
        Hitboxes.resetAll();
        ClientPotions.forget();
        PacketHooks.reset();
    }

    // ------------------------------------------------------------------ helpers

    static String resource(String name) {
        if (!name.matches("[a-z_]+")) throw new IllegalArgumentException("Bad resource name");
        try (InputStream in = ServicesApi.class.getResourceAsStream("/assets/luancher/lua/" + name + ".lua")) {
            if (in == null) throw new IllegalArgumentException("Missing resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e.getMessage());
        }
    }

    /** "Diamond Sword", "diamond_sword" and "minecraft:diamond_sword" all mean the same id. */
    static Identifier id(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        if (!s.contains(":")) s = "minecraft:" + s;
        Identifier id = Identifier.tryParse(s);
        if (id == null) throw new IllegalArgumentException("Bad id: " + raw);
        return id;
    }

    static ItemStack stack(String rawId, int count) {
        Identifier id = id(rawId);
        if (id.getPath().equals("air")) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElseThrow(() -> new IllegalArgumentException("Unknown item: " + rawId));
        return new ItemStack(item, Math.max(1, Math.min(99, count)));
    }

    /** Lua slots: 1-9 hotbar, 10-36 backpack, 37-40 armor (feet, legs, chest, head), 41 off hand. */
    static int slotIndex(int luaSlot) {
        if (luaSlot < 1 || luaSlot > 41) throw new IllegalArgumentException("The slot must be 1-41 (1-9 hotbar, 10-36 inventory, 37-40 armor, 41 offhand)");
        return luaSlot - 1;
    }

    /** Inventory index to InventoryMenu slot number. */
    /** How far the client has chunks: the render distance (at least 128 blocks). */
    static double loadedRange() {
        return Math.max(128, (mc().options.getEffectiveRenderDistance() + 1) * 16 * 1.42);
    }

    /** The camera position (freecam included), or the player's eyes before the first frame. */
    static Vec3 renderCenter(LocalPlayer p) {
        var cam = mc().gameRenderer.mainCamera();
        return cam.isInitialized() ? cam.position() : p.getEyePosition();
    }

    static List<Object> findBlocks(Vec3 c, String filter, double r, int limit) {
        java.util.Set<Block> want = new java.util.HashSet<>();
        for (String f : filter.split(";")) {
            if (f.isBlank()) continue;
            Block b = BuiltInRegistries.BLOCK.getValue(id(f.trim()));
            if (b == net.minecraft.world.level.block.Blocks.AIR && !f.contains("air")) throw new IllegalArgumentException("Unknown block: " + f.trim());
            want.add(b);
        }
        var level = mc().level;
        int ri = (int) Math.ceil(r);
        BlockPos base = BlockPos.containing(c);
        double r2 = r * r;
        List<BlockPos> found = new ArrayList<>();
        for (int cx = (base.getX() - ri) >> 4; cx <= (base.getX() + ri) >> 4; cx++) {
            for (int cz = (base.getZ() - ri) >> 4; cz <= (base.getZ() + ri) >> 4; cz++) {
                var chunk = level.getChunkSource().getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
                if (chunk == null) continue;
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    var sec = sections[i];
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(st -> want.contains(st.getBlock()))) continue;
                    int sy = chunk.getSectionYFromSectionIndex(i) << 4;
                    if (sy + 15 < base.getY() - ri || sy > base.getY() + ri) continue;
                    for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                        if (!want.contains(sec.getBlockState(x, y, z).getBlock())) continue;
                        BlockPos bp = new BlockPos((cx << 4) + x, sy + y, (cz << 4) + z);
                        if (Vec3.atCenterOf(bp).distanceToSqr(c) > r2) continue;
                        if (WorldEdits.deleted(bp)) continue;
                        found.add(bp);
                    }
                }
            }
        }
        found.sort(Comparator.comparingDouble(bp -> Vec3.atCenterOf(bp).distanceToSqr(c)));
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, found.size()); i++) out.add(blockMap(found.get(i)));
        return out;
    }

    static int menuSlot(int inv) {
        if (inv < 9) return 36 + inv;
        if (inv < 36) return inv;
        if (inv < 40) return 8 - (inv - 36);
        return 45;
    }

    static BlockPos pos(Lua l, int i) {
        return BlockPos.containing(l.toNumber(i), l.toNumber(i + 1), l.toNumber(i + 2));
    }

    static Entity entity(Lua l, int i) {
        Entity e = mc().level == null ? null : mc().level.getEntity((int) l.toNumber(i));
        if (e == null) throw new IllegalArgumentException("The entity does not exist (gone or too far away)");
        return e;
    }

    // The server checks the clicked block's unit box, not the hit point or the placement target.
    private static boolean canClick(LocalPlayer p, BlockPos pos) {
        if (mc().level.isOutsideBuildHeight(pos)) return false;
        double range = PlayerMods.serverRange(p, Attributes.BLOCK_INTERACTION_RANGE) + 1;
        return new AABB(pos).distanceToSqr(p.getEyePosition()) < range * range;
    }

    // startDestroyBlock does not sync the selected slot. Use the same private
    // vanilla operation as continueDestroyBlock, never gameMode.tick() (network IO).
    private static java.lang.invoke.MethodHandle syncSlot;
    private static void syncMiningTool() {
        var mode = mc().gameMode;
        try {
            if (syncSlot == null) {
                var type = net.minecraft.client.multiplayer.MultiPlayerGameMode.class;
                syncSlot = java.lang.invoke.MethodHandles.privateLookupIn(type, java.lang.invoke.MethodHandles.lookup())
                    .findVirtual(type, "ensureHasSentCarriedItem", java.lang.invoke.MethodType.methodType(void.class));
            }
            syncSlot.invokeExact(mode);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Could not synchronize the mining tool", failure);
        }
    }

    private static Direction faceTowards(LocalPlayer p, BlockPos bp) {
        Vec3 d = p.getEyePosition().subtract(Vec3.atCenterOf(bp));
        return Direction.getApproximateNearest(d.x, d.y, d.z);
    }

    private static void send(Packet<?> packet) {
        player().connection.send(packet);
    }

    static Map<String, Object> blockMap(BlockPos bp) {
        BlockState st = WorldEdits.realState(bp);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", bp.getX()); m.put("y", bp.getY()); m.put("z", bp.getZ());
        m.put("id", BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString());
        m.put("name", st.getBlock().getName().getString());
        m.put("air", st.isAir());
        m.put("transparency", WorldEdits.transparency(bp));
        m.put("deleted", WorldEdits.deleted(bp));
        m.put("hardness", (double) st.getDestroySpeed(mc().level, bp));
        m.put("tool", toolFor(st));
        m.put("requiresTool", st.requiresCorrectToolForDrops());
        m.put("toolTier", tierFor(st));
        try { EntityData.addBlockFields(bp, st, m); } catch (Throwable ignored) {}
        return m;
    }

    /** The tool kind that mines a block fastest: pickaxe, axe, shovel, hoe, shears, sword or none. */
    static String toolFor(BlockState st) {
        if (st.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE)) return "pickaxe";
        if (st.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_AXE)) return "axe";
        if (st.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_SHOVEL)) return "shovel";
        if (st.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_HOE)) return "hoe";
        if (st.is(net.minecraft.tags.BlockTags.LEAVES) || st.is(net.minecraft.tags.BlockTags.WOOL)
                || st.is(net.minecraft.world.level.block.Blocks.COBWEB) || st.is(net.minecraft.world.level.block.Blocks.VINE)) return "shears";
        if (st.is(net.minecraft.tags.BlockTags.SWORD_EFFICIENT) || st.is(net.minecraft.tags.BlockTags.SWORD_INSTANTLY_MINES)) return "sword";
        return "none";
    }

    /** Lowest tool material that still drops the block: any, wood, stone, copper, iron, diamond, netherite. */
    static String tierFor(BlockState st) {
        if (!st.requiresCorrectToolForDrops()) return "any";
        if (!st.is(net.minecraft.tags.BlockTags.INCORRECT_FOR_WOODEN_TOOL)) return "wood";
        if (!st.is(net.minecraft.tags.BlockTags.INCORRECT_FOR_STONE_TOOL)) return "stone";
        if (!st.is(net.minecraft.tags.BlockTags.INCORRECT_FOR_COPPER_TOOL)) return "copper";
        if (!st.is(net.minecraft.tags.BlockTags.INCORRECT_FOR_IRON_TOOL)) return "iron";
        if (!st.is(net.minecraft.tags.BlockTags.INCORRECT_FOR_DIAMOND_TOOL)) return "diamond";
        return "netherite";
    }

    static Map<String, Object> entityMap(Entity e, LocalPlayer p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("entityId", e.getId());
        m.put("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
        m.put("name", e.getName().getString());
        m.put("x", e.getX()); m.put("y", e.getY()); m.put("z", e.getZ());
        m.put("eyeY", e.getEyeY());
        m.put("yaw", (double) e.getYRot()); m.put("pitch", (double) e.getXRot());
        m.put("distance", (double) e.distanceTo(p));
        m.put("isPlayer", e instanceof Player);
        m.put("ghost", e.getId() < 0);
        m.put("alive", e.isAlive());
        m.put("uuid", e.getUUID().toString());
        m.put("typeName", typeName(e));
        if (e instanceof LivingEntity le) {
            m.put("health", (double) le.getHealth());
            m.put("maxHealth", (double) le.getMaxHealth());
            m.put("armor", le.getArmorValue());
        }
        try { EntityData.addEntityFields(e, m); } catch (Throwable ignored) {}
        return m;
    }

    /** Entity.TypeName: Player, Monster, Animal (every other mob, villagers too), Item, Projectile, Vehicle, Other. */
    static String typeName(Entity e) {
        if (e instanceof Player) return "Player";
        if (e instanceof net.minecraft.world.entity.monster.Enemy) return "Monster";
        if (e instanceof net.minecraft.world.entity.Mob || e instanceof net.minecraft.world.entity.AgeableMob) return "Animal";
        if (e instanceof net.minecraft.world.entity.item.ItemEntity) return "Item";
        if (e instanceof net.minecraft.world.entity.ExperienceOrb) return "Experience";
        if (e instanceof net.minecraft.world.entity.projectile.Projectile) return "Projectile";
        if (e instanceof net.minecraft.world.entity.vehicle.VehicleEntity) return "Vehicle";
        return "Other";
    }

    static Map<String, Object> playerInfo(LocalPlayer p) {
        Map<String, Object> m = entityMap(p, p);
        m.put("food", p.getFoodData().getFoodLevel());
        m.put("saturation", (double) p.getFoodData().getSaturationLevel());
        m.put("xpLevel", p.experienceLevel);
        m.put("xpProgress", (double) p.experienceProgress);
        m.put("absorption", (double) p.getAbsorptionAmount());
        m.put("onGround", p.onGround());
        m.put("sprinting", p.isSprinting());
        m.put("sneaking", p.isShiftKeyDown());
        m.put("flying", p.getAbilities().flying);
        m.put("swimming", p.isSwimming());
        m.put("inWater", p.isInWater());
        m.put("fallDistance", p.fallDistance);
        Vec3 v = p.getDeltaMovement();
        m.put("vx", v.x); m.put("vy", v.y); m.put("vz", v.z);
        m.put("gamemode", mc().gameMode == null ? "?" : mc().gameMode.getPlayerMode().getName());
        m.put("selectedSlot", p.getInventory().getSelectedSlot() + 1);
        m.put("usingItem", p.isUsingItem());
        return m;
    }

    private static Map<String, Object> stackMini(ItemStack s) {
        if (s == null || s.isEmpty()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        m.put("count", s.getCount());
        m.put("name", s.getHoverName().getString());
        return m;
    }

    /** Item description plus the "kind" ItemService uses to decide how to use it. */
    static Map<String, Object> itemFull(LocalPlayer p, ItemStack s) {
        Map<String, Object> m = LuaApi.item(s);
        if (m == null) return null;
        m.put("kind", kind(s));
        var ench = s.getEnchantments();
        if (!ench.isEmpty()) {
            Map<String, Object> e = new LinkedHashMap<>();
            for (var entry : ench.entrySet()) {
                e.put(entry.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("?"), entry.getIntValue());
            }
            m.put("enchantments", e);
        }
        m.put("useTicks", s.getUseDuration(p));
        m.put("stackable", s.isStackable());
        if (s.getItem() instanceof net.minecraft.world.item.CrossbowItem) {
            m.put("charged", net.minecraft.world.item.CrossbowItem.isCharged(s));
            m.put("chargeTicks", net.minecraft.world.item.CrossbowItem.getChargeDuration(s, p));
        }
        try { EntityData.addItemFields(s, m); } catch (Throwable ignored) {}
        return m;
    }

    static String kind(ItemStack s) {
        String path = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        switch (path) {
            case "bow": return "bow";
            case "crossbow": return "crossbow";
            case "trident": return "trident";
            case "fishing_rod": return "rod";
            case "shield": return "shield";
            case "ender_pearl", "snowball", "egg", "splash_potion", "lingering_potion", "experience_bottle", "wind_charge", "ender_eye", "firework_rocket":
                return "throwable";
            default: break;
        }
        if (path.endsWith("_spear")) return "spear";
        if (s.has(net.minecraft.core.component.DataComponents.FOOD)) return "food";
        ItemUseAnimation anim = s.getUseAnimation();
        if (anim == ItemUseAnimation.DRINK) return "drink";
        if (anim == ItemUseAnimation.EAT) return "food";
        if (path.endsWith("_sword") || path.equals("mace")) return "melee";
        if (path.endsWith("_axe")) return "axe";
        if (path.endsWith("_pickaxe") || path.endsWith("_shovel") || path.endsWith("_hoe") || path.equals("shears")) return "tool";
        if (s.getItem() instanceof net.minecraft.world.item.BlockItem) return "block";
        return "other";
    }

    // ------------------------------------------------------------------ settings

    private static final Map<String, Function<Options, OptionInstance<?>>> OPTIONS = new LinkedHashMap<>();
    static {
        OPTIONS.put("MaxFps", Options::framerateLimit);
        OPTIONS.put("RenderDistance", Options::renderDistance);
        OPTIONS.put("SimulationDistance", Options::simulationDistance);
        OPTIONS.put("Fov", Options::fov);
        OPTIONS.put("Brightness", Options::gamma);
        OPTIONS.put("GuiScale", Options::guiScale);
        OPTIONS.put("VSync", Options::enableVsync);
        OPTIONS.put("Fullscreen", Options::fullscreen);
        OPTIONS.put("ViewBobbing", Options::bobView);
        OPTIONS.put("Particles", Options::particles);
        OPTIONS.put("Clouds", Options::cloudStatus);
        OPTIONS.put("EntityShadows", Options::entityShadows);
        OPTIONS.put("EntityDistance", Options::entityDistanceScaling);
        OPTIONS.put("AmbientOcclusion", Options::ambientOcclusion);
        OPTIONS.put("BiomeBlend", Options::biomeBlendRadius);
        OPTIONS.put("Mipmaps", Options::mipmapLevels);
        OPTIONS.put("FovEffects", Options::fovEffectScale);
        OPTIONS.put("DistortionEffects", Options::screenEffectScale);
        OPTIONS.put("Sensitivity", Options::sensitivity);
        OPTIONS.put("InvertMouseY", Options::invertMouseY);
        OPTIONS.put("AutoJump", Options::autoJump);
        OPTIONS.put("ToggleSprint", Options::toggleSprint);
        OPTIONS.put("ToggleCrouch", Options::toggleCrouch);
        OPTIONS.put("ChatScale", Options::chatScale);
        OPTIONS.put("ChatOpacity", Options::chatOpacity);
        OPTIONS.put("ChatWidth", Options::chatWidth);
        OPTIONS.put("MasterVolume", o -> o.getSoundSourceOptionInstance(SoundSource.MASTER));
        OPTIONS.put("MusicVolume", o -> o.getSoundSourceOptionInstance(SoundSource.MUSIC));
        OPTIONS.put("BlocksVolume", o -> o.getSoundSourceOptionInstance(SoundSource.BLOCKS));
        OPTIONS.put("HostileVolume", o -> o.getSoundSourceOptionInstance(SoundSource.HOSTILE));
        OPTIONS.put("PlayersVolume", o -> o.getSoundSourceOptionInstance(SoundSource.PLAYERS));
        OPTIONS.put("AmbientVolume", o -> o.getSoundSourceOptionInstance(SoundSource.AMBIENT));
        OPTIONS.put("WeatherVolume", o -> o.getSoundSourceOptionInstance(SoundSource.WEATHER));
    }

    private static OptionInstance<?> option(String name) {
        for (var e : OPTIONS.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) return e.getValue().apply(mc().options);
        }
        throw new IllegalArgumentException("Unknown option: " + name + ". Available: " + String.join(", ", OPTIONS.keySet()) + ", Perspective");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void setOption(OptionInstance o, Lua l, int i) {
        Object cur = o.get();
        Object value;
        if (cur instanceof Boolean) value = l.toBoolean(i);
        else if (cur instanceof Integer) value = (int) Math.round(l.toNumber(i));
        else if (cur instanceof Double) value = l.toNumber(i);
        else if (cur instanceof Enum<?> en) {
            String want = str(l, i);
            Object found = null;
            for (Object c : en.getDeclaringClass().getEnumConstants()) {
                if (((Enum<?>) c).name().equalsIgnoreCase(want)) found = c;
            }
            if (found == null) throw new IllegalArgumentException("Bad value: " + want);
            value = found;
        } else throw new IllegalArgumentException("This option cannot be changed from a script");
        o.set(value);
        if (!o.get().equals(value)) throw new IllegalArgumentException("Minecraft rejected the value " + value + " (out of range?)");
    }

    // ------------------------------------------------------------------ packets

    private static Packet<?> packet(String name, Lua l) {
        LocalPlayer p = player();
        return switch (name) {
            case "container_close" -> new ServerboundContainerClosePacket(l.isNoneOrNil(2) ? p.containerMenu.containerId : (int) l.toNumber(2));
            case "open_inventory" -> new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.OPEN_INVENTORY);
            case "set_carried_item" -> new ServerboundSetCarriedItemPacket((int) l.toNumber(2) - 1);
            case "swap_offhand" -> new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN);
            case "drop_item" -> new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN);
            case "drop_all_items" -> new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN);
            case "release_use_item" -> new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN);
            case "select_trade" -> new ServerboundSelectTradePacket((int) l.toNumber(2) - 1);
            case "on_ground" -> new ServerboundMovePlayerPacket.StatusOnly(l.isNoneOrNil(2) || l.toBoolean(2), p.horizontalCollision);
            case "position" -> new ServerboundMovePlayerPacket.Pos(l.toNumber(2), l.toNumber(3), l.toNumber(4), l.isNoneOrNil(5) ? p.onGround() : l.toBoolean(5), p.horizontalCollision);
            case "rotation" -> new ServerboundMovePlayerPacket.Rot((float) l.toNumber(2), (float) l.toNumber(3), l.isNoneOrNil(4) ? p.onGround() : l.toBoolean(4), p.horizontalCollision);
            case "start_sprinting" -> new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_SPRINTING);
            case "stop_sprinting" -> new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING);
            case "start_fall_flying" -> new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING);
            case "stop_sleeping" -> new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.STOP_SLEEPING);
            case "respawn" -> new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN);
            case "request_stats" -> new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.REQUEST_STATS);
            default -> throw new IllegalArgumentException("Unknown packet: " + name);
        };
    }
}
