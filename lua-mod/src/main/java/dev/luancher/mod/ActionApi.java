package dev.luancher.mod;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.mc;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.player;

/** Natives for PlayerService crit checks, ActionService.Pathfind, AutoTool and EnchantService. */
final class ActionApi {
    private ActionApi() {}

    static volatile String lastServer = "";
    /** The Lua VM, Clear and startTick all run on the client thread. */
    private record Pending(LuaScript owner, Runnable action) {}
    private static Pending pending;

    private static void schedule(LuaScript owner, Runnable action) {
        if (ClientFeature.ACTIONS.disabled()) throw new IllegalStateException("Game actions are disabled until Clear. See F9.");
        if (pending != null) throw new IllegalStateException(
            "Another game action is pending. Wait until the next client tick before requesting another one.");
        pending = new Pending(owner, action);
    }

    static void cancel(LuaScript owner) {
        if (pending != null && (owner == null || pending.owner == owner)) pending = null;
    }

    private static void requireMenu() {
        if (mc().level != null) throw new IllegalStateException("Leave the world first (ServerService.Disconnect)");
    }

    static void init() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(ActionApi::startTick);
    }

    static void startTick(net.minecraft.client.Minecraft mc) {
        ClientFeature.CAMERA_MOVEMENT.accept(mc, CameraMods::tick);
        ClientFeature.ACTIONS.accept(mc, ActionApi::runPending);
    }

    private static void runPending(net.minecraft.client.Minecraft mc) {
        var server = mc.getCurrentServer();
        if (server != null) lastServer = server.ip;
        Pending request = pending;
        if (request != null) {
            pending = null;
            request.action.run();
        }
    }

    static void register(Map<String, LuaApi.Native> n) {
        // Everything vanilla Player.canCriticalAttack and MaceItem.canSmashAttack look at, plus what "smart" crits need.
        n.put("critState", (sc, l) -> {
            LocalPlayer p = player();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fall", p.fallDistance);
            m.put("onGround", p.onGround());
            m.put("climbing", p.onClimbable());
            m.put("inWater", p.isInWater());
            m.put("inLava", p.isInLava());
            m.put("blind", p.hasEffect(MobEffects.BLINDNESS));
            m.put("levitation", p.hasEffect(MobEffects.LEVITATION));
            m.put("slowFalling", p.hasEffect(MobEffects.SLOW_FALLING));
            m.put("passenger", p.isPassenger());
            m.put("sprinting", p.isSprinting());
            m.put("flying", p.getAbilities().flying);
            m.put("gliding", p.isFallFlying());
            m.put("charge", (double) p.getAttackStrengthScale(0.5f));
            m.put("vy", p.getDeltaMovement().y);
            m.put("inWeb", p.level().getBlockState(p.blockPosition()).is(Blocks.COBWEB));
            m.put("jumpDown", mc().options.keyJump.isDown());
            m.put("holdingMace", p.getMainHandItem().getItem() instanceof MaceItem);
            m.put("mace", MaceItem.canSmashAttack(p));
            return of(m);
        });

        // pathfind(x, y, z, maxNodes) -> {path = {{x,y,z}...}, reached = bool, nodes = n}
        n.put("pathfind", (sc, l) -> {
            LocalPlayer p = player();
            BlockPos goal = BlockPos.containing(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            int max = l.isNoneOrNil(4) ? 20000 : (int) Math.max(100, Math.min(200000, l.toNumber(4)));
            return of(pathfind(p.level(), p.blockPosition(), goal, max));
        });

        // miningSpeed(slot, x, y, z) -> speed, canHarvest (the item in that slot against that block).
        n.put("miningSpeed", (sc, l) -> {
            LocalPlayer p = player();
            int slot = (int) l.toNumber(1);
            ItemStack s = slot == 41 ? p.getOffhandItem() : p.getInventory().getItem(Math.max(0, Math.min(40, slot - 1)));
            BlockState state = p.level().getBlockState(BlockPos.containing(l.toNumber(2), l.toNumber(3), l.toNumber(4)));
            return of((double) s.getDestroySpeed(state), !state.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(state));
        });

        // ------------------------------------------------------------ server
        n.put("serverInfo", (sc, l) -> {
            var mc = mc();
            Map<String, Object> m = new LinkedHashMap<>();
            var sd = mc.getCurrentServer();
            m.put("address", sd == null ? "" : sd.ip);
            m.put("name", sd == null ? "" : sd.name);
            m.put("singleplayer", mc.hasSingleplayerServer());
            m.put("connected", mc.getConnection() != null);
            if (sd != null) lastServer = sd.ip;
            m.put("last", lastServer);
            var c = mc.getConnection();
            if (c != null && mc.player != null) {
                var me = c.getPlayerInfo(mc.player.getUUID());
                m.put("ping", me == null ? -1 : me.getLatency());
                m.put("players", c.getOnlinePlayers().size());
                m.put("brand", c.serverBrand() == null ? "" : c.serverBrand());
            }
            return of(m);
        });
        n.put("tabList", (sc, l) -> {
            var c = mc().getConnection();
            List<Object> out = new ArrayList<>();
            if (c == null) return of(out);
            for (var pi : c.getOnlinePlayers()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", pi.getProfile().name());
                m.put("uuid", pi.getProfile().id().toString());
                m.put("ping", pi.getLatency());
                m.put("gamemode", pi.getGameMode() == null ? "" : pi.getGameMode().getName());
                m.put("display", pi.getTabListDisplayName() == null ? pi.getProfile().name() : pi.getTabListDisplayName().getString());
                out.add(m);
            }
            return of(out);
        });
        n.put("serverDisconnect", (sc, l) -> {
            var level = mc().level;
            if (level == null) return of(false);
            schedule(sc, () -> {
                if (mc().level != level) throw new IllegalStateException("The world changed before disconnect");
                mc().disconnectWithProgressScreen();
            });
            return of(true);
        });
        n.put("serverConnect", (sc, l) -> {
            String addr = LuaApi.str(l, 1).trim();
            if (addr.isEmpty()) throw new IllegalArgumentException("Give a server address");
            requireMenu();
            schedule(sc, () -> {
                requireMenu();
                var mc = mc();
                net.minecraft.client.gui.screens.Screen parent = mc.gui.screen() == null ? new net.minecraft.client.gui.screens.TitleScreen() : mc.gui.screen();
                net.minecraft.client.gui.screens.ConnectScreen.startConnecting(parent, mc,
                        net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(addr),
                        new net.minecraft.client.multiplayer.ServerData(addr, addr, net.minecraft.client.multiplayer.ServerData.Type.OTHER), false, null);
            });
            lastServer = addr;
            return of(true);
        });

        // worldList(): the singleplayer world folders (saves/<folder>/level.dat)
        n.put("worldList", (sc, l) -> {
            List<Object> out = new ArrayList<>();
            var saves = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("saves");
            try (var dirs = java.nio.file.Files.list(saves)) {
                dirs.filter(d -> java.nio.file.Files.exists(d.resolve("level.dat"))).map(d -> d.getFileName().toString()).sorted().forEach(out::add);
            } catch (Exception ignored) {}
            return of(out);
        });
        // worldOpen(folder): opens a singleplayer world from the menu (next tick)
        n.put("worldOpen", (sc, l) -> {
            String name = LuaApi.str(l, 1);
            if (mc().level != null) throw new IllegalStateException("Leave the world first (GameService.Leave)");
            if (name.isBlank() || name.contains("/") || name.contains("\\") || name.contains(":") || name.equals(".") || name.equals(".."))
                throw new IllegalArgumentException("Expected a single folder name from GameService.GetWorlds()");
            if (!java.nio.file.Files.exists(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("saves").resolve(name).resolve("level.dat")))
                throw new IllegalArgumentException("No world folder '" + name + "' (see GameService.GetWorlds())");
            schedule(sc, () -> {
                requireMenu();
                mc().createWorldOpenFlows().openWorld(name, () -> mc().gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen()));
            });
            return of(true);
        });
        // gameQuit(): closes Minecraft like the Quit Game button
        n.put("gameQuit", (sc, l) -> { schedule(sc, () -> mc().stop()); return of(true); });

        n.put("screenClose", (sc, l) -> {
            var mc = mc();
            if (mc.gui.screen() == null) return of(false);
            if (mc.player != null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) mc.player.closeContainer();
            else mc.gui.setScreen(null);
            return of(true);
        });

        // ------------------------------------------------------------ camera
        n.put("camFreecam", (sc, l) -> {
            player();
            CameraMods.setFreecam(sc, l.toBoolean(1), l.isNoneOrNil(2) ? CameraMods.freecamSpeed : Math.max(0.05, Math.min(10, l.toNumber(2))));
            if (!l.isNoneOrNil(3)) CameraMods.freecamRotate = l.toBoolean(3);
            if (!l.isNoneOrNil(4)) CameraMods.freecamScroll = Math.max(0, Math.min(2, l.toNumber(4)));
            if (!l.isNoneOrNil(5)) CameraMods.freecamToggleOnDamage = l.toBoolean(5);
            if (!l.isNoneOrNil(6)) CameraMods.freecamToggleOnDeath = l.toBoolean(6);
            return NONE;
        });
        n.put("camFreecamPos", (sc, l) -> { CameraMods.beginView(sc); CameraMods.setFreecamPosition(l.toNumber(1), l.toNumber(2), l.toNumber(3)); if (!l.isNoneOrNil(4)) CameraMods.yaw = (float) l.toNumber(4); if (!l.isNoneOrNil(5)) CameraMods.pitch = (float) Math.max(-90, Math.min(90, l.toNumber(5))); return NONE; });
        n.put("camFreelook", (sc, l) -> { player(); CameraMods.setFreelook(sc, l.toBoolean(1)); return NONE; });
        n.put("camZoom", (sc, l) -> { CameraMods.setZoom(sc, Math.max(0.1, Math.min(50, l.toNumber(1)))); return NONE; });
        n.put("camDistance", (sc, l) -> {
            CameraMods.setDistance(sc, l.isNoneOrNil(1) ? -1 : Math.max(0, Math.min(64, l.toNumber(1))), l.toBoolean(2));
            return NONE;
        });
        n.put("camNoHurt", (sc, l) -> { CameraMods.setNoHurt(sc, l.toBoolean(1)); return NONE; });
        n.put("camNoBob", (sc, l) -> { CameraMods.setNoBob(sc, l.toBoolean(1)); return NONE; });
        n.put("camState", (sc, l) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("freecam", CameraMods.freecam);
            m.put("freelook", CameraMods.freelook);
            m.put("freecamSpeed", CameraMods.freecamSpeed);
            if (CameraMods.freecam) { m.put("fx", CameraMods.x); m.put("fy", CameraMods.y); m.put("fz", CameraMods.z); }
            m.put("zoom", CameraMods.zoom);
            m.put("distance", CameraMods.distance);
            m.put("clip", CameraMods.clip);
            m.put("noHurtCam", CameraMods.noHurtCam);
            m.put("noBob", CameraMods.noBob);
            var cam = mc().gameRenderer.mainCamera();
            if (cam.isInitialized()) {
                m.put("x", cam.position().x); m.put("y", cam.position().y); m.put("z", cam.position().z);
                m.put("yaw", (double) cam.yRot()); m.put("pitch", (double) cam.xRot());
            }
            return of(m);
        });
        n.put("worldToScreen", (sc, l) -> {
            double[] r = CameraMods.worldToScreen(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            return r == null ? NIL : of(r[0], r[1], r[2] > 0);
        });

        // ------------------------------------------------------------ world
        n.put("lightAt", (sc, l) -> {
            var lv = mc().level;
            if (lv == null) throw new IllegalStateException("Not in a world");
            BlockPos bp = BlockPos.containing(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            return of(lv.getMaxLocalRawBrightness(bp), lv.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, bp),
                    lv.getBrightness(net.minecraft.world.level.LightLayer.SKY, bp),
                    lv.getBiome(bp).unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
        });

        // ------------------------------------------------------------ enchanting table
        n.put("enchantOptions", (sc, l) -> {
            LocalPlayer p = player();
            if (!(p.containerMenu instanceof EnchantmentMenu menu)) throw new IllegalStateException("The enchanting table is not open");
            List<Object> out = new ArrayList<>();
            var reg = p.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).asHolderIdMap();
            for (int i = 0; i < 3; i++) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("option", i + 1);
                o.put("cost", menu.costs[i]);
                o.put("lapis", i + 1);
                Holder<Enchantment> h = menu.enchantClue[i] < 0 ? null : reg.byId(menu.enchantClue[i]);
                o.put("hint", h == null ? "" : h.unwrapKey().map(k -> k.identifier().toString()).orElse(""));
                o.put("hintName", h == null ? "" : h.value().description().getString());
                o.put("hintLevel", menu.levelClue[i]);
                o.put("available", menu.costs[i] > 0 && (p.getAbilities().instabuild
                        || (p.experienceLevel >= menu.costs[i] && menu.getGoldCount() >= i + 1)));
                out.add(o);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("options", out);
            m.put("lapisCount", menu.getGoldCount());
            m.put("item", menu.getSlot(0).getItem().isEmpty() ? "" : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(menu.getSlot(0).getItem().getItem()).toString());
            return of(m);
        });
        n.put("enchantClick", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            if (!(p.containerMenu instanceof EnchantmentMenu menu)) throw new IllegalStateException("The enchanting table is not open");
            int i = (int) l.toNumber(1) - 1;
            if (i < 0 || i > 2) throw new IllegalArgumentException("Option 1, 2 or 3");
            if (!menu.clickMenuButton(p, i)) return of(false);
            mc().gameMode.handleInventoryButtonClick(menu.containerId, i);
            return of(true);
        });
    }

    // ------------------------------------------------------------------ A* over block positions

    private record Node(BlockPos pos, double g, double f, Node parent) {}

    private static boolean dangerous(BlockState s) {
        return s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.FIRE) || s.is(Blocks.SOUL_FIRE) || s.is(Blocks.MAGMA_BLOCK)
                || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.COBWEB)
                || s.is(Blocks.CAMPFIRE) || s.is(Blocks.SOUL_CAMPFIRE) || s.is(Blocks.WITHER_ROSE);
    }

    private static boolean passable(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (dangerous(s)) return false;
        return s.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean water(Level level, BlockPos pos) {
        return level.getBlockState(pos).getFluidState().is(FluidTags.WATER);
    }

    /** Somewhere the player can stand: feet and head free, something solid (or water) to stand on. */
    private static boolean standable(Level level, BlockPos feet) {
        if (!level.isLoaded(feet)) return false;
        if (!passable(level, feet) || !passable(level, feet.above())) return false;
        if (water(level, feet)) return true;
        BlockPos below = feet.below();
        BlockState b = level.getBlockState(below);
        if (dangerous(b)) return false;
        return !b.getCollisionShape(level, below).isEmpty();
    }

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    static Map<String, Object> pathfind(Level level, BlockPos start, BlockPos goal, int maxNodes) {
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
        Map<Long, Double> best = new HashMap<>();
        Node first = new Node(start, 0, h(start, goal), null);
        open.add(first);
        best.put(start.asLong(), 0.0);
        Node closest = first;
        double closestH = h(start, goal);
        int visited = 0;
        Node found = null;
        while (!open.isEmpty() && visited < maxNodes) {
            Node cur = open.poll();
            if (cur.g > best.getOrDefault(cur.pos.asLong(), Double.MAX_VALUE) + 1e-9) continue;
            visited++;
            double hh = h(cur.pos, goal);
            if (hh < closestH) { closestH = hh; closest = cur; }
            if (cur.pos.equals(goal)) { found = cur; break; }
            for (int[] d : DIRS) {
                boolean diag = d[0] != 0 && d[1] != 0;
                if (diag && !(passable(level, cur.pos.offset(d[0], 0, 0)) && passable(level, cur.pos.offset(d[0], 1, 0))
                        && passable(level, cur.pos.offset(0, 0, d[1])) && passable(level, cur.pos.offset(0, 1, d[1])))) continue;
                double step = diag ? 1.4142 : 1.0;
                BlockPos flat = cur.pos.offset(d[0], 0, d[1]);
                if (standable(level, flat)) { push(open, best, cur, flat, step, goal); continue; }
                // Step up one block: needs room above our head.
                BlockPos up = flat.above();
                if (!diag && passable(level, cur.pos.above(2)) && standable(level, up)) { push(open, best, cur, up, step + 0.6, goal); continue; }
                // Drop down up to 3 blocks if the column is free.
                if (passable(level, flat) && passable(level, flat.above())) {
                    for (int drop = 1; drop <= 3; drop++) {
                        BlockPos down = flat.below(drop);
                        if (!passable(level, down)) break;
                        if (standable(level, down)) { push(open, best, cur, down, step + 0.2 * drop, goal); break; }
                    }
                }
            }
            // Swim or climb straight up in water.
            if (water(level, cur.pos) && standable(level, cur.pos.above())) push(open, best, cur, cur.pos.above(), 1.2, goal);
        }
        Node end = found != null ? found : closest;
        List<Object> path = new ArrayList<>();
        for (Node x = end; x != null; x = x.parent) {
            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("x", x.pos.getX()); pt.put("y", x.pos.getY()); pt.put("z", x.pos.getZ());
            path.add(0, pt);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("path", path);
        m.put("reached", found != null);
        m.put("nodes", visited);
        return m;
    }

    private static void push(PriorityQueue<Node> open, Map<Long, Double> best, Node cur, BlockPos next, double cost, BlockPos goal) {
        double g = cur.g + cost;
        long k = next.asLong();
        if (g >= best.getOrDefault(k, Double.MAX_VALUE)) return;
        best.put(k, g);
        open.add(new Node(next, g, g + h(next, goal) * 1.05, cur));
    }

    private static double h(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX(), dy = a.getY() - b.getY(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
