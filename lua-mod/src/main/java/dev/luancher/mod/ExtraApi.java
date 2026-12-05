package dev.luancher.mod;

import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.mc;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;
import static dev.luancher.mod.LuaApi.str;

/** Natives for hitboxes, X-ray, inventory moves, speed/fly modes, fishing, chat commands, trades, ghost and account. */
final class ExtraApi {
    private ExtraApi() {}

    /** Client chat commands made with ChatService.CreateCommand: lowercase name -> owning script. */
    static final Map<String, LuaScript> COMMANDS = new ConcurrentHashMap<>();

    static void init() {
        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> {
            String trimmed = command.trim();
            int sp = trimmed.indexOf(' ');
            String name = (sp < 0 ? trimmed : trimmed.substring(0, sp)).toLowerCase(Locale.ROOT);
            LuaScript owner = COMMANDS.get(name);
            if ((name.equals("run") || name.equals("lua")) && (owner == null || !owner.isRunning())) {
                LuancherApi.runFromChat(sp < 0 ? "" : trimmed.substring(sp + 1));
                return false;
            }
            if (owner == null || !owner.isRunning()) return true;
            owner.queue("chatcmd", name, sp < 0 ? "" : trimmed.substring(sp + 1).trim());
            return false;
        });
    }

    static void releaseCode(LuaScript s) {
        COMMANDS.values().removeIf(o -> s == null || o == s);
        Billboards.releaseOwnedBy(s);
        NetApi.releaseOwnedBy(s);
    }

    static boolean ownsCommands(LuaScript s) { return COMMANDS.containsValue(s); }

    static void resetGame() {
        CameraMods.releaseOwnedBy(null);
        XRay.releaseOwnedBy(null);
        XRay.resetAll();
        Movement.releaseOwnedBy(null);
    }

    /** Player slot (1-41) to its index in the open menu (the inventory when nothing is open). */
    static int menuIndex(LocalPlayer p, int luaSlot) {
        int inv = ServicesApi.slotIndex(luaSlot);
        var slots = p.containerMenu.slots;
        for (int i = 0; i < slots.size(); i++) {
            var s = slots.get(i);
            if (s.container == p.getInventory() && s.getContainerSlot() == inv) return i;
        }
        throw new IllegalStateException("Slot " + luaSlot + " is not shown in the open window");
    }

    static void register(Map<String, LuaApi.Native> n) {
        // ------------------------------------------------------------ hitboxes
        n.put("hitboxSet", (sc, l) -> {
            Hitboxes.set((int) l.toNumber(1), l.toNumber(2), l.toNumber(3), l.toNumber(4));
            return NONE;
        });
        n.put("hitboxReset", (sc, l) -> { Hitboxes.reset((int) l.toNumber(1)); return NONE; });
        n.put("hitboxGet", (sc, l) -> {
            Entity e = ServicesApi.entity(l, 1);
            AABB b = e.getBoundingBox();
            return of(b.getXsize(), b.getYsize(), b.getZsize(), Hitboxes.modified(e.getId()));
        });
        // hitboxOffset(id, x, y, z): moves the box. hitboxStyle(id, key, value): color / transparency / rotation / width.
        n.put("hitboxOffset", (sc, l) -> {
            Hitboxes.offset((int) l.toNumber(1), l.toNumber(2), l.toNumber(3), l.toNumber(4));
            return NONE;
        });
        n.put("hitboxStyle", (sc, l) -> {
            int id = (int) l.toNumber(1);
            Hitboxes.Style st = Hitboxes.style(id);
            String key = str(l, 2);
            double v = l.toNumber(3);
            switch (key) {
                case "color" -> { st.color = (int) v; if (Hitboxes.VISIBLE.containsKey(id)) Hitboxes.VISIBLE.put(id, (int) v); }
                case "transparency" -> st.transparency = Math.max(0, Math.min(1, v));
                case "rotation" -> st.rotation = v;
                case "width" -> st.width = (float) Math.max(0.5, Math.min(10, v));
                default -> throw new IllegalArgumentException("Hitbox: unknown style " + key);
            }
            return NONE;
        });
        n.put("hitboxInfo", (sc, l) -> {
            Entity e = ServicesApi.entity(l, 1);
            int id = e.getId();
            AABB b = e.getBoundingBox();
            Hitboxes.Offset o = Hitboxes.OFFSETS.get(id);
            Hitboxes.Style st = Hitboxes.STYLES.get(id);
            Map<String, Object> m = new java.util.HashMap<>();
            m.put("sx", b.getXsize()); m.put("sy", b.getYsize()); m.put("sz", b.getZsize());
            m.put("cx", (b.minX + b.maxX) / 2); m.put("cy", (b.minY + b.maxY) / 2); m.put("cz", (b.minZ + b.maxZ) / 2);
            m.put("ox", o == null ? 0.0 : o.x()); m.put("oy", o == null ? 0.0 : o.y()); m.put("oz", o == null ? 0.0 : o.z());
            m.put("visible", Hitboxes.VISIBLE.containsKey(id));
            m.put("modified", Hitboxes.modified(id));
            m.put("color", (double) (st == null ? Hitboxes.VISIBLE.getOrDefault(id, 0xFFD34D) : st.color));
            m.put("transparency", st == null ? 1.0 : st.transparency);
            m.put("rotation", st == null ? 0.0 : st.rotation);
            m.put("width", st == null ? 1.5 : (double) st.width);
            return of(m);
        });
        n.put("hitboxShow", (sc, l) -> {
            int id = (int) l.toNumber(1);
            int color = (int) l.toNumber(2);
            if (color < 0) Hitboxes.VISIBLE.remove(id); else Hitboxes.VISIBLE.put(id, color);
            return NONE;
        });

        // ------------------------------------------------------------ X-ray
        n.put("xraySet", (sc, l) -> {
            List<String> keep = l.isNoneOrNil(2) ? List.of() : Arrays.stream(str(l, 2).split(";")).filter(s -> !s.isBlank()).toList();
            XRay.setXray(sc, l.toBoolean(1), keep, l.isNoneOrNil(3) ? 1 : l.toNumber(3));
            return NONE;
        });
        n.put("xrayOn", (sc, l) -> of(XRay.xray));

        // ------------------------------------------------------------ inventory
        n.put("invMove", (sc, l) -> {
            LocalPlayer p = player();
            int from = ServicesApi.slotIndex((int) l.toNumber(1));
            int to = ServicesApi.slotIndex((int) l.toNumber(2));
            if (from == to) return of(true);
            if (p.containerMenu != p.inventoryMenu) throw new IllegalStateException("Close the open container (chest etc.) first");
            var gm = mc().gameMode;
            int menu = p.inventoryMenu.containerId;
            if (to < 9) {
                gm.handleContainerInput(menu, ServicesApi.menuSlot(from), to, ContainerInput.SWAP, p);
            } else if (from < 9) {
                gm.handleContainerInput(menu, ServicesApi.menuSlot(to), from, ContainerInput.SWAP, p);
            } else if (to == 40) {
                gm.handleContainerInput(menu, ServicesApi.menuSlot(from), 40, ContainerInput.SWAP, p);
            } else if (from == 40) {
                gm.handleContainerInput(menu, ServicesApi.menuSlot(to), 40, ContainerInput.SWAP, p);
            } else {
                gm.handleContainerInput(menu, ServicesApi.menuSlot(from), 0, ContainerInput.PICKUP, p);
                gm.handleContainerInput(menu, ServicesApi.menuSlot(to), 0, ContainerInput.PICKUP, p);
                if (!p.inventoryMenu.getCarried().isEmpty()) gm.handleContainerInput(menu, ServicesApi.menuSlot(from), 0, ContainerInput.PICKUP, p);
            }
            return of(true);
        });

        // Player slot (Lua numbering 1-41) -> slot number in the open container (chest, furnace...), or nil.
        n.put("containerPlayerSlot", (sc, l) -> {
            LocalPlayer p = player();
            int inv = ServicesApi.slotIndex((int) l.toNumber(1));
            var slots = p.containerMenu.slots;
            for (int i = 0; i < slots.size(); i++) {
                var s = slots.get(i);
                if (s.container == p.getInventory() && s.getContainerSlot() == inv) return of(i + 1);
            }
            return NIL;
        });

        // invMove(from, to, count?): moves items between player slots (1-41) with inventory clicks (packets).
        // Works with no menu open and with a container open (if both slots are shown). Returns how many moved.
        n.put("invMove", (sc, l) -> {
            LocalPlayer p = player();
            var menu = p.containerMenu;
            int from = menuIndex(p, (int) l.toNumber(1)), to = menuIndex(p, (int) l.toNumber(2));
            if (from == to) return of(0);
            if (!menu.getCarried().isEmpty()) throw new IllegalStateException("The mouse is holding an item; put it down first");
            var src = menu.slots.get(from).getItem().copy();
            if (src.isEmpty()) return of(0);
            int total = src.getCount();
            int want = l.isNoneOrNil(3) ? total : Math.max(0, Math.min(total, (int) l.toNumber(3)));
            if (want == 0) return of(0);
            var gm = net.minecraft.client.Minecraft.getInstance().gameMode;
            int id = menu.containerId;
            gm.handleContainerInput(id, from, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, p);   // whole stack on the cursor
            if (want == total) gm.handleContainerInput(id, to, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
            else for (int i = 0; i < want; i++) gm.handleContainerInput(id, to, 1, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
            // the rest (or the item that was in the target slot) goes back to the first slot
            if (!menu.getCarried().isEmpty()) gm.handleContainerInput(id, from, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, p);
            int left = menu.slots.get(from).getItem().getCount();
            boolean sameKind = net.minecraft.world.item.ItemStack.isSameItemSameComponents(menu.slots.get(from).getItem(), src);
            return of(sameKind ? Math.max(0, total - left) : total);
        });
        // invOffhand(slot): swaps a player slot with the offhand (like pressing F over it in the inventory).
        // An empty slot takes the offhand item out; an item goes into the offhand.
        n.put("invOffhand", (sc, l) -> {
            LocalPlayer p = player();
            int slot = menuIndex(p, (int) l.toNumber(1));
            net.minecraft.client.Minecraft.getInstance().gameMode.handleContainerInput(p.containerMenu.containerId, slot, 40,
                net.minecraft.world.inventory.ContainerInput.SWAP, p);
            return NONE;
        });

        // ------------------------------------------------------------ simulated input
        n.put("simInput", (sc, l) -> {
            int code = LuaApi.keyCode(str(l, 1));
            String mode = str(l, 2);
            int ticks = l.isNoneOrNil(3) ? 1 : (int) Math.max(1, Math.min(20 * 600, l.toNumber(3)));
            switch (mode) {
                case "click" -> Controls.simulate(sc, code, true, ticks);
                case "down" -> Controls.simulate(sc, code, true, -1);
                case "up" -> Controls.simulate(sc, code, false, 0);
                default -> throw new IllegalArgumentException("mode: click, down, up");
            }
            return NONE;
        });
        n.put("simReleaseAll", (sc, l) -> { Controls.releaseSimulated(sc); return NONE; });
        n.put("simMenuInput", (sc, l) -> {
            if (l.isNoneOrNil(1)) return of(Controls.menuInput());
            Controls.setMenuInput(sc, l.toBoolean(1));
            return NONE;
        });
        n.put("simMissDelay", (sc, l) -> {
            if (l.isNoneOrNil(1)) return of(!Controls.noMissDelay());
            Controls.setNoMissDelay(sc, !l.toBoolean(1));
            return NONE;
        });

        // ------------------------------------------------------------ speed / fly modes
        n.put("speedMode", (sc, l) -> {
            if (l.isNoneOrNil(1) || str(l, 1).isEmpty()) Movement.clearSpeed();
            else Movement.setSpeed(sc, str(l, 1), l.isNoneOrNil(2) ? 2 : l.toNumber(2));
            return NONE;
        });
        n.put("flyMode", (sc, l) -> {
            if (l.isNoneOrNil(1) || str(l, 1).isEmpty()) Movement.clearFly();
            else Movement.setFly(sc, str(l, 1), l.isNoneOrNil(2) ? 1 : l.toNumber(2));
            return NONE;
        });
        n.put("movementModes", (sc, l) -> of(Movement.speedMode, Movement.speedValue, Movement.flyMode, Movement.flyValue));

        // ------------------------------------------------------------ fishing
        n.put("fishState", (sc, l) -> {
            LocalPlayer p = mc().player;
            if (p == null || p.fishing == null) return NIL;
            FishingHook h = p.fishing;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("x", h.getX()); m.put("y", h.getY()); m.put("z", h.getZ());
            m.put("inWater", h.isInWater());
            m.put("biting", biting(h));
            m.put("onGround", h.onGround());
            m.put("hooked", h.getHookedIn() != null);
            m.put("vy", h.getDeltaMovement().y);
            return of(m);
        });

        // ------------------------------------------------------------ chat commands
        n.put("chatCommand", (sc, l) -> {
            String name = str(l, 1).toLowerCase(Locale.ROOT).replaceFirst("^/", "");
            if (!name.matches("[a-z0-9_\\-.]{1,32}")) throw new IllegalArgumentException("Command name: letters, digits, _ - . (max 32)");
            if (l.toBoolean(2)) {
                LuaScript other = COMMANDS.get(name);
                if (other != null && other != sc && other.isRunning()) throw new IllegalStateException("The command /" + name + " already belongs to script " + other.name);
                COMMANDS.put(name, sc);
            } else if (COMMANDS.get(name) == sc) COMMANDS.remove(name);
            return NONE;
        });

        // ------------------------------------------------------------ villager trades with prices
        n.put("tradesFull", (sc, l) -> {
            if (!(player().containerMenu instanceof MerchantMenu menu)) throw new IllegalStateException("The trading window is not open");
            List<Object> out = new ArrayList<>();
            int i = 0;
            for (MerchantOffer o : menu.getOffers()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("index", ++i);
                m.put("aId", id(o.getCostA())); m.put("aCount", o.getCostA().getCount());
                m.put("aBase", o.getBaseCostA().getCount());
                m.put("bId", id(o.getCostB())); m.put("bCount", o.getCostB().getCount());
                m.put("rId", id(o.getResult())); m.put("rCount", o.getResult().getCount());
                m.put("rName", o.getResult().isEmpty() ? "" : o.getResult().getHoverName().getString());
                m.put("locked", o.isOutOfStock());
                m.put("uses", o.getUses());
                m.put("maxUses", o.getMaxUses());
                m.put("specialPriceDiff", o.getSpecialPriceDiff());
                m.put("demand", o.getDemand());
                m.put("priceMultiplier", (double) o.getPriceMultiplier());
                m.put("xp", o.getXp());
                out.add(m);
            }
            return of(out);
        });

        // ------------------------------------------------------------ ghost gamemode / name
        n.put("ghostGamemode", (sc, l) -> {
            if (mc().gameMode == null || mc().player == null) throw new IllegalStateException("Join a world first");
            GameType t = GameType.byName(str(l, 1).toLowerCase(Locale.ROOT), null);
            if (t == null) throw new IllegalArgumentException("Modes: survival, creative, adventure, spectator");
            mc().gameMode.setLocalMode(t);
            return NONE;
        });
        n.put("ghostName", (sc, l) -> {
            Ghost.name = l.isNoneOrNil(1) || str(l, 1).isEmpty() ? null : str(l, 1);
            return NONE;
        });

        // ------------------------------------------------------------ AccountService
        n.put("accountInfo", (sc, l) -> {
            User u = mc().getUser();
            return of(u.getName(), u.getProfileId().toString(), offline(u));
        });
        n.put("accountSetName", (sc, l) -> {
            Minecraft mc = mc();
            if (mc.level != null || mc.player != null) throw new IllegalStateException("AccountService only works in the main menu (outside a world)");
            User u = mc.getUser();
            if (!offline(u)) throw new IllegalStateException("The name can only be changed on an offline account");
            String name = str(l, 1);
            if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new IllegalArgumentException("Name: 3-16 characters, letters, digits or _");
            UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
            var acc = (dev.luancher.mod.mixin.MinecraftAccessor) mc;
            acc.luancher$setUser(new User(name, id, u.getAccessToken(), Optional.empty(), Optional.empty()));
            acc.luancher$setProfileFuture(CompletableFuture.completedFuture(null));
            return NONE;
        });
    }

    private static boolean offline(User u) {
        String t = u.getAccessToken();
        return t == null || t.length() < 20;
    }

    private static String id(ItemStack s) {
        return s == null || s.isEmpty() ? "minecraft:air" : BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    private static java.lang.reflect.Field bitingField;

    static boolean biting(FishingHook h) {
        try {
            if (bitingField == null) {
                bitingField = FishingHook.class.getDeclaredField("biting");
                bitingField.setAccessible(true);
            }
            return bitingField.getBoolean(h);
        } catch (Exception e) {
            return false;
        }
    }
}
