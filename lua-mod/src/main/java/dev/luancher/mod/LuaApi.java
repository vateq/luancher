package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import party.iroiro.luajava.JFunction;
import party.iroiro.luajava.Lua;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Native functions handed to the prelude. Each returns (true, values...) or (false, message). */
final class LuaApi {
    private LuaApi() {}

    @FunctionalInterface
    interface Native {
        Object[] call(LuaScript s, Lua L);
    }

    static final Object[] NONE = new Object[0];
    /** A single explicit nil, so `print(target.get())` shows "nil" instead of an empty line. */
    static final Object[] NIL = new Object[]{null};

    static void pushNatives(LuaScript s, Lua L) {
        Map<String, Native> n = new LinkedHashMap<>();

        n.put("log", (sc, l) -> {
            String level = str(l, 1);
            String text = str(l, 2);
            boolean quiet = l.getTop() >= 3 && l.toBoolean(3);
            if (quiet) LuaLog.QUIET.set(true);
            try {
                if (level.equals("ERROR")) {
                    boolean main = l.getTop() == 4 && l.toBoolean(4) && !sc.console;
                    sc.reported(text, main, l.getTop() == 3);
                    // Unwind dispatch now. Otherwise the scheduler runs other tasks and Heartbeat
                    // after the main failure and can overwrite the original error in the same tick.
                    if (main) throw new IllegalStateException("Script body failed");
                    return NONE;
                }
                LuaLog.add(switch (level) {
                    case "WARN" -> LuaLog.Level.WARN;
                    default -> LuaLog.Level.INFO;
                }, sc.name, text);
            } finally { if (quiet) LuaLog.QUIET.set(false); }
            return NONE;
        });

        // ---------------------------------------------------------------- player
        // scriptProfile() returns this execution's Lua memory and opt-in per-callback timings.
        n.put("scriptProfile", (sc, l) -> of(ScriptDiagnostics.snapshot(sc, l)));
        // eventsDropped() returns the number of events rejected by this execution's full queue.
        n.put("eventsDropped", (sc, l) -> of(sc.eventsDropped()));
        n.put("inGame", (sc, l) -> of(GameState.inGame()));
        n.put("playerName", (sc, l) -> mc().player == null ? NONE : of(mc().player.getName().getString()));
        n.put("playerPosition", (sc, l) -> {
            LocalPlayer p = mc().player;
            return p == null ? NONE : of(p.getX(), p.getY(), p.getZ());
        });
        n.put("playerRotation", (sc, l) -> {
            LocalPlayer p = mc().player;
            return p == null ? NONE : of((double) p.getYRot(), (double) p.getXRot());
        });
        n.put("playerHealth", (sc, l) -> {
            LocalPlayer p = mc().player;
            return p == null ? NONE : of((double) p.getHealth(), (double) p.getMaxHealth());
        });
        n.put("playerFood", (sc, l) -> {
            LocalPlayer p = mc().player;
            return p == null ? NONE : of((double) p.getFoodData().getFoodLevel());
        });
        n.put("playerOnGround", (sc, l) -> mc().player == null ? NONE : of(mc().player.onGround()));
        n.put("selectedSlot", (sc, l) -> mc().player == null ? NONE : of((double) mc().player.getInventory().getSelectedSlot() + 1));
        n.put("setSelectedSlot", (sc, l) -> {
            LocalPlayer p = player();
            int slot = (int) l.toNumber(1);
            if (slot < 1 || slot > 9) throw new IllegalArgumentException("The slot must be 1 to 9");
            p.getInventory().setSelectedSlot(slot - 1);
            return NONE;
        });
        n.put("heldItem", (sc, l) -> mc().player == null ? NIL : of(item(mc().player.getMainHandItem())));
        n.put("inventoryItem", (sc, l) -> {
            LocalPlayer p = player();
            int slot = (int) l.toNumber(1);
            if (slot < 1 || slot > p.getInventory().getContainerSize()) throw new IllegalArgumentException("Invalid slot");
            return of(item(p.getInventory().getItem(slot - 1)));
        });

        // ---------------------------------------------------------------- world
        n.put("blockAt", (sc, l) -> {
            if (mc().level == null) return NONE;
            BlockPos pos = BlockPos.containing(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            return of(BuiltInRegistries.BLOCK.getKey(mc().level.getBlockState(pos).getBlock()).toString());
        });
        n.put("worldTime", (sc, l) -> mc().level == null ? NONE : of((double) mc().level.getDefaultClockTime()));
        n.put("dimension", (sc, l) -> mc().level == null ? NONE : of(mc().level.dimension().identifier().toString()));
        n.put("target", (sc, l) -> {
            Map<String, Object> t = target();
            return t == null ? NIL : of(t);
        });

        // ---------------------------------------------------------------- input
        n.put("isKeyDown", (sc, l) -> of(ScriptManager.isDown(mc(), keyCode(str(l, 1)))));
        // watchKey(key, enabled?) adds one bind, or releases one with false. No return value.
        n.put("watchKey", (sc, l) -> {
            sc.watchKey(keyCode(str(l, 1)), l.isNoneOrNil(2) || l.toBoolean(2));
            return NONE;
        });
        n.put("press", (sc, l) -> { player(); Controls.press(sc, str(l, 1), (int) l.toNumber(2)); return NONE; });
        n.put("hold", (sc, l) -> { player(); Controls.hold(sc, str(l, 1), l.toBoolean(2)); return NONE; });
        n.put("releaseAll", (sc, l) -> { Controls.releaseOwnedBy(sc); return NONE; });

        // ---------------------------------------------------------------- actions
        n.put("useItem", (sc, l) -> {
            LocalPlayer p = actionPlayer();
            InteractionResult r = mc().gameMode.useItem(p, InteractionHand.MAIN_HAND);
            return result(r);
        });
        n.put("attack", (sc, l) -> {
            LocalPlayer p = actionPlayer();
            if (mc().hitResult instanceof EntityHitResult hit) {
                mc().gameMode.attack(p, hit.getEntity());
                p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
                return of(true, "entity");
            }
            return of(false, "No entity under the crosshair");
        });
        n.put("interact", (sc, l) -> {
            LocalPlayer p = actionPlayer();
            HitResult hit = mc().hitResult;
            if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
                InteractionResult r = mc().gameMode.useItemOn(p, InteractionHand.MAIN_HAND, block);
                if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
                return result(r);
            }
            if (hit instanceof EntityHitResult entity) {
                return result(mc().gameMode.interact(p, entity.getEntity(), entity, InteractionHand.MAIN_HAND));
            }
            return of(false, "Nothing under the crosshair");
        });

        // ---------------------------------------------------------------- camera
        n.put("lookAt", (sc, l) -> {
            float[] a = Controls.anglesTo(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            Controls.setRotation(sc, a[0], a[1], (float) l.toNumber(4));
            return NONE;
        });
        n.put("setRotation", (sc, l) -> {
            Controls.setRotation(sc, (float) l.toNumber(1), (float) l.toNumber(2), (float) l.toNumber(3));
            return NONE;
        });
        // rotateEx(yaw, pitch, speed, human)
        n.put("rotateEx", (sc, l) -> {
            Controls.setRotation(sc, (float) l.toNumber(1), (float) l.toNumber(2), (float) l.toNumber(3), l.toBoolean(4));
            return NONE;
        });
        n.put("anglesTo", (sc, l) -> {
            float[] a = Controls.anglesTo(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            return of((double) a[0], (double) a[1]);
        });
        n.put("camTrack", (sc, l) -> {
            if (l.isNoneOrNil(1)) Controls.stopTrack(sc);
            else Controls.startTrack(sc, (int) l.toNumber(1), l.isNoneOrNil(2) ? 1 : l.toNumber(2), l.isNoneOrNil(3) || l.toBoolean(3));
            return NONE;
        });
        // silentLook(mode, a, b, c, seconds, speed): the player turns, the camera stays. mode "angles" (yaw, pitch),
        // "point" (x, y, z), "entity" (id) or nil to stop.
        n.put("silentLook", (sc, l) -> {
            if (l.isNoneOrNil(1)) { SilentLook.stop(sc); return NONE; }
            String mode = l.toString(1);
            double secs = l.isNoneOrNil(5) ? 0 : l.toNumber(5), speed = l.isNoneOrNil(6) ? 25 : l.toNumber(6);
            switch (mode) {
                case "angles" -> SilentLook.start(sc, 0, l.toNumber(2), l.toNumber(3), 0, -1, secs, speed);
                case "point" -> SilentLook.start(sc, 1, l.toNumber(2), l.toNumber(3), l.toNumber(4), -1, secs, speed);
                default -> SilentLook.start(sc, 2, 0, 0, 0, (int) l.toNumber(2), secs, speed);
            }
            return NONE;
        });
        n.put("silentLooking", (sc, l) -> of(SilentLook.active()));
        n.put("silentTurning", (sc, l) -> of(SilentLook.turning()));
        n.put("camTracking", (sc, l) -> of(Controls.tracking()));
        n.put("cancelCamera", (sc, l) -> { Controls.cancelCamera(sc); return NONE; });
        n.put("cameraMoving", (sc, l) -> of(Controls.cameraMoving()));

        // ---------------------------------------------------------------- chat & hud
        n.put("chatShow", (sc, l) -> {
            player().sendSystemMessage(Component.literal("§a[" + sc.name + "]§r " + str(l, 1)));
            return NONE;
        });
        n.put("actionbar", (sc, l) -> { player().sendOverlayMessage(Component.literal(str(l, 1))); return NONE; });
        n.put("chatSend", (sc, l) -> {
            LocalPlayer p = player();
            String text = str(l, 1).trim();
            if (text.isEmpty()) return NONE;
            if (!ScriptManager.allowChat(sc)) throw new IllegalStateException("Too often: chat.send can be called once per second");
            if (text.length() > 256) text = text.substring(0, 256);
            if (text.startsWith("/")) p.connection.sendCommand(text.substring(1));
            else p.connection.sendChat(text);
            return NONE;
        });
        n.put("hudText", (sc, l) -> {
            if (sc.hud.size() >= 32 && !sc.hud.containsKey(str(l, 1))) throw new IllegalStateException("Too many HUD texts (limit 32)");
            sc.hud.put(str(l, 1), new LuaScript.HudText(str(l, 2), (int) l.toNumber(3), (int) l.toNumber(4), (int) l.toNumber(5)));
            return NONE;
        });
        n.put("hudRemove", (sc, l) -> { sc.hud.remove(str(l, 1)); return NONE; });
        n.put("hudClear", (sc, l) -> { sc.hud.clear(); return NONE; });

        // ---------------------------------------------------------------- gui
        n.put("guiWindow", (sc, l) -> of((double) ScriptGui.createWindow(sc, str(l, 1), (int) l.toNumber(2), (int) l.toNumber(3), (int) l.toNumber(4))));
        n.put("guiWidget", (sc, l) -> of((double) ScriptGui.addWidget(sc, (int) l.toNumber(1), str(l, 2), str(l, 3),
            l.toNumber(4), l.toNumber(5), l.toNumber(6), l.toBoolean(7))));
        n.put("guiSet", (sc, l) -> {
            Object v = switch (l.type(3)) {
                case BOOLEAN -> l.toBoolean(3);
                case NUMBER -> l.toNumber(3);
                default -> str(l, 3);
            };
            ScriptGui.set(sc, (int) l.toNumber(1), str(l, 2), v);
            return NONE;
        });
        n.put("guiGet", (sc, l) -> of(ScriptGui.value(ScriptGui.widget(sc, (int) l.toNumber(1)))));
        n.put("guiWindowSet", (sc, l) -> {
            Object v = l.type(3) == Lua.LuaType.BOOLEAN ? (Object) l.toBoolean(3) : str(l, 3);
            ScriptGui.setWindow(sc, (int) l.toNumber(1), str(l, 2), v);
            return NONE;
        });
        n.put("guiDestroy", (sc, l) -> { ScriptGui.destroy(sc, (int) l.toNumber(1)); return NONE; });
        n.put("guiOpen", (sc, l) -> { ScriptsScreen.open(); return NONE; });
        n.put("guiIsOpen", (sc, l) -> of(mc().gui.screen() instanceof ScriptsScreen));

        ServicesApi.register(n);
        ExtraApi.register(n);
        ActionApi.register(n);
        Billboards.register(n);
        Render3D.register(n);
        ModelApi.register(n);
        WorldData.register(n);
        ClientReads.register(n);
        BookReads.register(n);
        InterfaceReads.register(n);
        SnapshotReads.register(n);
        RecipeLayout.register(n);
        MenuActions.register(n);
        CommandReads.register(n);
        ChangeReads.register(n);
        LivingReads.register(n);
        AreaReads.register(n);
        CatalogReads.register(n);
        BlockEntityApi.register(n);
        RegistryData.register(n);
        WorkstationApi.register(n);
        ClientViewApi.register(n);
        LocalEffects.register(n);
        ParticleEvents.register(n);
        WorldEvents.register(n);
        EntityData.register(n);
        GameState.register(n);
        ChatMessages.register(n);
        Swarm.register(n);
        Combat.register(n);
        ModsApi.register(n);
        ItemEditor.register(n);
        FilesApi.register(n);
        VersionSpoof.register(n);
        Debugger.register(n);
        PacketSpy.register(n);
        PacketHookApi.register(n);
        Events.register(n);
        LuancherApi.register(n);
        NbtApi.register(n);
        Textures.register(n);
        DiscordRpc.register(n);
        JavaExec.register(n);
        HudApi.register(n);
        CraftingApi.register(n);
        Items.register(n);
        NetApi.register(n);
        UiApi.register(n);
        DialogsApi.register(n);
        FacesApi.register(n);
        L.newTable();
        for (Map.Entry<String, Native> e : n.entrySet()) {
            Native fn = e.getValue();
            L.push((JFunction) l -> {
                int base = l.getTop();
                try {
                    if (s.isClosing()) throw new IllegalStateException("Execution was cleared");
                    Object[] result = fn.call(s, l);
                    l.push(true);
                    for (Object o : result) pushValue(l, o);
                    return result.length + 1;
                } catch (Throwable t) {
                    l.setTop(base);
                    l.push(false);
                    String msg = t.getMessage();
                    l.push(msg == null || msg.isBlank() ? t.getClass().getSimpleName() : msg);
                    return 2;
                }
            });
            L.setField(-2, e.getKey());
        }
        // Raw natives used by the instruction hook (no ok-flag).
        L.push((JFunction) l -> { l.push(s.checkBudget()); return 1; });
        L.setField(-2, "over");
        L.push((JFunction) l -> { l.push((long) LuaScript.MEMORY_LIMIT_KB); return 1; });
        L.setField(-2, "memoryLimitKb");
    }

    // ------------------------------------------------------------------ helpers

    static void pushValue(Lua L, Object o) {
        pushValue(L, o, 0);
    }

    private static void pushValue(Lua L, Object o, int depth) {
        if (depth > 128) throw new IllegalArgumentException("Data is nested too deeply to return to Lua (limit 128)");
        if (depth > 0 && depth % 16 == 0) L.checkStack(20);
        if (o == null) L.pushNil();
        else if (o instanceof Boolean b) L.push(b);
        else if (o instanceof Integer i) L.push((long) i);
        else if (o instanceof Long v) L.push(v);
        else if (o instanceof Number num) L.push(num.doubleValue());
        else if (o instanceof String str) L.push(str);
        else if (o instanceof Map<?, ?> map) {
            L.newTable();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                pushValue(L, e.getValue(), depth + 1);
                L.setField(-2, String.valueOf(e.getKey()));
            }
        } else if (o instanceof List<?> list) {
            L.createTable(list.size(), 0);
            for (int i = 0; i < list.size(); i++) {
                pushValue(L, list.get(i), depth + 1);
                L.rawSetI(-2, i + 1);
            }
        } else L.push(String.valueOf(o));
    }

    static Object[] of(Object... values) { return values; }

    static String str(Lua l, int i) {
        String s = l.toString(i);
        return s == null ? "" : s;
    }

    static Minecraft mc() { return Minecraft.getInstance(); }

    static LocalPlayer player() {
        LocalPlayer p = mc().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        return p;
    }

    /** Player for actions. Actions are packets, so they also work while a menu is open. */
    static LocalPlayer actionPlayer() {
        LocalPlayer p = player();
        if (mc().level == null || mc().gameMode == null) throw new IllegalStateException("No world or game mode");
        return p;
    }

    static Object[] result(InteractionResult r) {
        String name = r.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        return of(r.consumesAction(), name.isEmpty() ? r.toString() : name);
    }

    static Map<String, Object> item(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        m.put("count", stack.getCount());
        m.put("name", stack.getHoverName().getString());
        if (stack.isDamageableItem()) {
            m.put("damage", stack.getDamageValue());
            m.put("maxDamage", stack.getMaxDamage());
        }
        if (stack.has(net.minecraft.core.component.DataComponents.UNBREAKABLE)) m.put("unbreakable", true);
        if (stack.has(net.minecraft.core.component.DataComponents.MAX_DAMAGE)) m.put("durable", true);
        return m;
    }

    static Map<String, Object> target() {
        Minecraft mc = mc();
        HitResult hit = mc.hitResult;
        if (mc.player == null || hit == null || hit.getType() == HitResult.Type.MISS) return null;
        Map<String, Object> t = new LinkedHashMap<>();
        double distance = mc.player.getEyePosition().distanceTo(hit.getLocation());
        t.put("distance", distance);
        if (hit instanceof BlockHitResult b) {
            BlockPos pos = b.getBlockPos();
            t.put("type", "block");
            t.put("x", pos.getX());
            t.put("y", pos.getY());
            t.put("z", pos.getZ());
            t.put("face", b.getDirection().getSerializedName());
            t.put("id", mc.level == null ? "?" : BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(pos).getBlock()).toString());
        } else if (hit instanceof EntityHitResult e) {
            Entity entity = e.getEntity();
            t.put("type", "entity");
            t.put("id", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
            t.put("name", entity.getName().getString());
            t.put("entityId", entity.getId());
            t.put("x", entity.getX());
            t.put("y", entity.getY());
            t.put("z", entity.getZ());
        }
        return t;
    }

    static String blockTargetKey() {
        HitResult hit = mc().hitResult;
        if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) return "b" + b.getBlockPos().asLong();
        return "";
    }

    static int keyCode(String name) {
        String key = name.toLowerCase(Locale.ROOT).trim();
        if (key.equals("mouse1")) return -1;
        if (key.equals("mouse2")) return -2;
        if (key.equals("mouse3")) return -3;
        if (key.matches("mouse[4-8]")) return -(key.charAt(5) - '0');
        if (!key.startsWith("key.")) key = "key.keyboard." + key;
        InputConstants.Key k = InputConstants.getKey(key);
        if (k == null || k.getValue() < 0) throw new IllegalArgumentException("Unknown key: " + name);
        return k.getValue();
    }
}
