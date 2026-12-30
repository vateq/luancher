package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.gizmos.GizmoCollector;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import party.iroiro.luajava.lua51.Lua51;

import java.util.*;

/** Headless 26.3 checks. No game loop, network, disk worlds, mouse or keyboard. */
public final class MovementChecks {
    private static Minecraft mc;
    private static TestPlayer p;
    private static World level;
    private static Mode game;
    private static LuaScript a, b;
    private static final Map<String, LuaApi.Native> api = new HashMap<>();
    private static final List<String> failures = new ArrayList<>();
    private static final List<String> actions = new ArrayList<>();

    private static void check(boolean ok, String name) {
        if (!ok) {
            System.out.println("FAIL " + name);
            failures.add(name);
        }
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return type.cast(((sun.misc.Unsafe) f.get(null)).allocateInstance(type));
    }

    private static void field(Class<?> type, Object obj, String name, Object value) {
        try {
            var f = type.getDeclaredField(name);
            f.setAccessible(true);
            f.set(obj, value);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    // Only the in-memory right click timer is exercised. No input backend is created.
    private static final class Client extends Minecraft implements dev.luancher.mod.mixin.MinecraftAccessor {
        Client() { super(null); }
        int delay;
        public void luancher$setRightClickDelay(int t) { delay = t; }
        public void luancher$setUser(net.minecraft.client.User u) { throw new AssertionError(); }
        public void luancher$setProfileFuture(java.util.concurrent.CompletableFuture<com.mojang.authlib.services.ProfileResult> f) { throw new AssertionError(); }
        public void luancher$setMissTime(int n) { throw new AssertionError(); }
        public void luancher$handleKeybinds() { throw new AssertionError(); }
        public boolean luancher$startAttack() { throw new AssertionError(); }
        public void luancher$startUseItem() { throw new AssertionError(); }
        public void luancher$pickBlockOrEntity() { throw new AssertionError(); }
        @Override public boolean isSameThread() { return true; }
    }

    private static final class World extends ClientLevel {
        World() { super(null, null, null, null, 0, 0, null, false, 0L, 0); }
        Map<BlockPos, BlockState> blocks;
        @Override public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        Entity other;
        @Override public Entity getEntity(int id) { return id == -2 ? other : p; }
        @Override public int getMaxY() { return 319; }
        @Override public int getMinY() { return -64; }
        @Override public Entity getEntity(UUID id) { return p; }
    }

    private static final class Connection extends ClientPacketListener {
        Connection() { super(null, null, null); }
        @Override public void send(Packet<?> packet) {
            if (packet instanceof ServerboundSetCarriedItemPacket slot) actions.add("slot" + slot.getSlot());
            else if (packet instanceof ServerboundPlayerActionPacket mine) actions.add(mine.getAction().name());
            else throw new AssertionError(packet);
        }
    }

    private static final class Mode extends MultiPlayerGameMode {
        BlockHitResult clicked;
        Mode(Connection connection) { super(mc, connection); }
        @Override public InteractionResult useItemOn(LocalPlayer player, InteractionHand hand, BlockHitResult hit) {
            clicked = hit;
            return InteractionResult.PASS;
        }
        @Override public InteractionResult interact(net.minecraft.world.entity.player.Player player, Entity target,
                net.minecraft.world.phys.EntityHitResult hit, InteractionHand hand) {
            actions.add("use");
            return InteractionResult.PASS;
        }
        @Override public boolean startDestroyBlock(BlockPos pos, Direction face) {
            actions.add("start");
            return true;
        }
        @Override public void attack(net.minecraft.world.entity.player.Player player, Entity target) { actions.add("attack"); }
    }

    private static final class Slots extends Inventory {
        int selected;
        Slots() { super(null, null); }
        @Override public int getSelectedSlot() { return selected; }
        @Override public ItemStack getSelectedItem() { return ItemStack.EMPTY; }
    }

    private static final class TestPlayer extends LocalPlayer {
        TestPlayer() { super(null, null, null, null, null, null, false, null, null); }
        Abilities abilities;
        Map<Holder<Attribute>, AttributeInstance> attributes;
        MobEffectInstance effect;
        boolean creative, ground, sneaking;
        String state;
        @Override public boolean onGround() { return ground; }
        @Override public boolean isAlive() { return !"dead".equals(state); }
        @Override public boolean isDeadOrDying() { return !isAlive(); }
        @Override public boolean isPassenger() { return "boat".equals(state); }
        @Override public boolean isSleeping() { return "bed".equals(state); }
        @Override public boolean isInWater() { return "water".equals(state); }
        @Override public boolean isEyeInFluid(TagKey<Fluid> tag) { return isInWater(); }
        @Override public boolean isInLava() { return "lava".equals(state); }
        @Override public boolean isFallFlying() { return "elytra".equals(state); }
        @Override public boolean onClimbable() { return "ladder".equals(state); }
        @Override public boolean isShiftKeyDown() { return sneaking; }
        @Override public boolean isCreative() { return creative; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean hasInfiniteMaterials() { return creative; }
        @Override public Abilities getAbilities() { return abilities; }
        @Override public AttributeInstance getAttribute(Holder<Attribute> key) {
            return attributes.computeIfAbsent(key, k -> new AttributeInstance(k, ignored -> {}));
        }
        @Override public double getAttributeValue(Holder<Attribute> key) { return getAttribute(key).getValue(); }
        @Override public boolean hasEffect(Holder<MobEffect> key) { return getEffect(key) != null; }
        @Override public MobEffectInstance getEffect(Holder<MobEffect> key) {
            return effect != null && effect.getEffect().equals(key) ? effect : null;
        }
        @Override public boolean addEffect(MobEffectInstance next, Entity source) {
            if (getEffect(next.getEffect()) != null) return effect.update(next);
            effect = next;
            return true;
        }
        @Override public void forceAddEffect(MobEffectInstance next, Entity source) { effect = next; }
        @Override public boolean removeEffect(Holder<MobEffect> key) {
            if (!hasEffect(key)) return false;
            effect = null;
            return true;
        }
        @Override public void setPos(double x, double y, double z) {
            field(Entity.class, this, "position", new Vec3(x, y, z));
            setBoundingBox(new AABB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3));
        }
        // A wall starts at z=1. The player's half width is 0.3.
        @Override public void move(MoverType type, Vec3 d) {
            setPos(getX() + d.x, getY() + d.y, Math.min(.7, getZ() + d.z));
        }
        @Override public ItemStack getMainHandItem() { return ItemStack.EMPTY; }
        @Override public boolean swing(InteractionHand h, SwingAnimation anim, boolean send) { return true; }
        @Override public boolean hasCorrectToolForDrops(BlockState state) { return true; }
    }

    private static TestPlayer player(Connection connection) throws Exception {
        var player = allocate(TestPlayer.class);
        field(Entity.class, player, "level", level);
        field(Entity.class, player, "eyeHeight", 1.5f);
        field(LocalPlayer.class, player, "connection", connection);
        field(net.minecraft.world.entity.player.Player.class, player, "inventory", allocate(Slots.class));
        player.attributes = new HashMap<>();
        player.abilities = new Abilities();
        player.input = new ClientInput() {
            @Override public Vec2 getMoveVector() { return new Vec2(0, 1); }
        };
        player.ground = true;
        player.setId(42);
        player.setPos(.5, 0, .5);
        player.setDeltaMovement(Vec3.ZERO);
        return player;
    }

    private static Object[] call(String key, Object... args) {
        try (Lua51 lua = new Lua51()) {
            for (var arg : args) LuaApi.pushValue(lua, arg);
            return api.get(key).call(a, lua);
        }
    }

    private static void cleanup() {
        Movement.releaseOwnedBy(null);
        PlayerMods.releaseOwnedBy(null);
    }

    private static void overrides() throws Exception {
        p.creative = p.abilities.mayfly = true;
        p.abilities.setFlyingSpeed(.083f);
        Movement.setFly(a, "Creative", 2);
        Movement.clearFly();
        check(!p.abilities.flying && p.abilities.mayfly && p.abilities.getFlyingSpeed() == .083f, "creative flight baseline");
        p.creative = p.abilities.flying = p.abilities.mayfly = false;
        Movement.setFly(a, "Creative", 3);
        p.abilities.flying = false;
        p.abilities.mayfly = true;
        p.abilities.setFlyingSpeed(.117f);
        PlayerMods.abilityUpdates++;
        Movement.clearFly();
        check(p.abilities.mayfly && !p.abilities.flying && p.abilities.getFlyingSpeed() == .117f, "new server abilities");
        p.abilities.mayfly = false;
        Movement.setFly(a, "Creative", 1);
        p.abilities.flying = p.abilities.mayfly = false;
        PlayerMods.abilityUpdates++;
        PlayerMods.tick(mc);
        check(p.abilities.mayfly && !p.abilities.flying, "a server update left fly switched on but dead");
        Movement.clearFly();
        check(!p.abilities.mayfly && !p.abilities.flying, "turning fly off kept the permission");
        Movement.setFly(a, "Creative", 1);
        p.abilities.flying = false; // Landing toggles just flying, unlike handlePlayerAbilities.
        Movement.clearFly();
        check(!p.abilities.mayfly && !p.abilities.flying, "landing left permission enabled");
        p.abilities.mayfly = false;
        Movement.setFly(a, "Creative", 1);
        PlayerMods.abilityUpdates++;
        Movement.clearFly();
        check(p.abilities.flying && p.abilities.mayfly && p.abilities.getFlyingSpeed() == .05f, "identical packet wins");
        p.abilities.flying = p.abilities.mayfly = false;
        Movement.setFly(a, "Creative", 2);
        p.creative = true;
        net.minecraft.world.level.GameType.CREATIVE.updatePlayerAbilities(p.abilities);
        Movement.clearFly();
        check(p.abilities.mayfly && !p.abilities.flying, "mode change retained local flight");
        p.creative = false;
        net.minecraft.world.level.GameType.SURVIVAL.updatePlayerAbilities(p.abilities);
        var step = p.getAttribute(Attributes.STEP_HEIGHT);
        PlayerMods.set(a, "step", 2);
        check(step.getValue() == 2, "step applies");
        step.setBaseValue(.74);
        step.removeModifiers();
        PlayerMods.clear("step");
        check(step.getValue() == .74, "server updated step");
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        double original = speed.getBaseValue();
        Movement.setSpeed(a, "Attribute", 2);
        PlayerMods.set(b, "speed", 3);
        Movement.releaseOwnedBy(a);
        check(Math.abs(speed.getValue() - 3 * original) < 1e-6, "older script cleared newer speed");
        cleanup();
        check(speed.getValue() == original, "speed baseline");
        p.effect = new MobEffectInstance(MobEffects.SPEED, 120, 0);
        MobEffects.SPEED.value().createModifiers(0, (key, mod) -> p.getAttribute(key).addTransientModifier(mod));
        Movement.setSpeed(a, "Effect", 3);
        PlayerMods.tick(mc);
        check(p.effect.getAmplifier() == 2, "apply speed effect");
        check(Math.abs(speed.getValue() - 1.6 * original) < 1e-6, "Speed III must affect movement, replacing Speed I");
        p.tickCount += 7;
        Movement.clearSpeed();
        check(p.effect != null && p.effect.getAmplifier() == 0 && p.effect.getDuration() == 113, "previous speed duration");
        check(Math.abs(speed.getValue() - 1.2 * original) < 1e-6, "server Speed I restored");
        speed.removeModifiers();
        p.effect = null;
        Movement.setSpeed(a, "Effect", 2);
        PlayerMods.tick(mc);
        var fresh = new MobEffectInstance(MobEffects.SPEED, 99, 4);
        check(Math.abs(speed.getValue() - 1.4 * original) < 1e-6, "Speed II without prior effect");
        speed.removeModifiers();
        MobEffects.SPEED.value().createModifiers(4, (key, mod) -> p.getAttribute(key).addTransientModifier(mod));
        p.forceAddEffect(fresh, null);
        PlayerMods.tick(mc);
        Movement.clearSpeed();
        check(p.effect == fresh && p.effect.getAmplifier() == 4, "replacement effect");
        check(Math.abs(speed.getValue() - 2 * original) < 1e-6, "replacement attribute");
        Movement.setSpeed(a, "Effect", 2);
        PlayerMods.tick(mc);
        check(p.effect == fresh && Math.abs(speed.getValue() - 2 * original) < 1e-6, "local effect weakened stronger potion");
        Movement.clearSpeed();
        speed.removeModifiers();
        p.effect = null;
        Movement.setFly(a, "Creative", 3);
        PlayerMods.set(a, "step", 3);
        var next = player((Connection) p.connection);
        next.abilities.setFlyingSpeed(.13f);
        next.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(.9);
        mc.player = next;
        PlayerMods.tick(mc);
        cleanup();
        check(!next.abilities.flying && !next.abilities.mayfly && next.abilities.getFlyingSpeed() == .13f
                && next.getAttributeValue(Attributes.STEP_HEIGHT) == .9, "respawn inherited stale values");
        p = next;
        PlayerMods.set(b, "noSlow", 1);
        // ClientPacketListener.handleRespawn with KEEP_ATTRIBUTES calls
        // AttributeMap.assignAllValues, which copies transient modifiers too.
        Movement.setSpeed(a, "Effect", 3);
        PlayerMods.set(a, "step", 2);
        PlayerMods.tick(mc);
        next = player((Connection) p.connection);
        next.getAttribute(Attributes.STEP_HEIGHT).replaceFrom(p.getAttribute(Attributes.STEP_HEIGHT));
        next.getAttribute(Attributes.MOVEMENT_SPEED).replaceFrom(p.getAttribute(Attributes.MOVEMENT_SPEED));
        mc.player = next;
        PlayerMods.tick(mc);
        check(PlayerMods.isOn("noSlow"), "dimension reset unrelated script options");
        cleanup();
        check(next.getAttributeValue(Attributes.STEP_HEIGHT) == .9 && next.getAttributeValue(Attributes.MOVEMENT_SPEED) == original,
            "dimension copied local movement and step modifiers");
        p = next;
        Movement.setSpeed(a, "Velocity", 2);
        Movement.setFly(a, "Glide", 1);
        PlayerMods.set(b, "noSlow", 1);
        mc.player = null;
        PlayerMods.tick(mc);
        check(!PlayerMods.isOn("noSlow"), "options survived disconnect");
        check(Movement.speedMode.isEmpty() && Movement.flyMode.isEmpty(), "movement survived disconnect");
        mc.player = p;
        cleanup();
    }

    // Ordinary 26.3 survival player, default game rules, no teleport or exemptions.
    private static boolean accepted(Vec3 sinceTick, double velocitySqr, int packet, boolean elytra, double unresolvedZ) {
        return sinceTick.lengthSqr() - velocitySqr <= (elytra ? 300 : 100) * (packet > 5 ? 1 : packet)
            && unresolvedZ * unresolvedZ <= .0625;
    }

    private static void motion() {
        check(accepted(new Vec3(0, 0, 10), 0, 1, false, .25) && !accepted(new Vec3(0, 0, 10.1), 0, 6, false, 0)
            && accepted(new Vec3(0, 0, 11), 0, 2, false, 0) && accepted(new Vec3(0, 0, 17), 0, 1, true, 0), "move thresholds");
        for (boolean fly : new boolean[]{true, false}) {
            for (String mode : fly ? List.of("Velocity", "CFrame", "Glide", "Jetpack") : List.of("Velocity", "CFrame", "Strafe")) {
                if (fly) Movement.setFly(a, mode, 8);
                else Movement.setSpeed(a, mode, 8);
                p.ground = false;
                p.setPos(.5, 0, .5);
                p.setDeltaMovement(0, -1, 0);
                PlayerMods.tick(mc);
                check(accepted(p.position().subtract(.5, 0, .5), 0, 1, false, Math.max(0, p.getZ() - .7)), mode + " through wall fly=" + fly);
                for (String state : List.of("boat", "elytra", "water", "lava", "bed", "ladder", "dead")) {
                    p.state = state;
                    p.setPos(.5, 0, .5);
                    p.setDeltaMovement(0, -1, 0);
                    PlayerMods.tick(mc);
                    check(p.getZ() == .5 && p.getDeltaMovement().equals(new Vec3(0, -1, 0)), mode + " overwrote " + state + " fly=" + fly);
                }
                p.state = null;
                cleanup();
            }
        }
        p.ground = true;
        p.setDeltaMovement(.1, -.4, .2);
        Movement.setFly(a, "Velocity", 2);
        PlayerMods.tick(mc);
        Movement.clearFly();
        check(p.getDeltaMovement().equals(new Vec3(.1, -.4, .2)), "unconsumed flight velocity");
        Movement.setSpeed(a, "Velocity", 2);
        PlayerMods.tick(mc);
        p.setDeltaMovement(.7, .8, .9);
        Movement.clearSpeed();
        check(p.getDeltaMovement().equals(new Vec3(.7, .8, .9)), "server velocity survived clear");
        Movement.setFly(a, "Velocity", 32);
        PlayerMods.tick(mc);
        check(accepted(p.getDeltaMovement(), 0, 1, false, 0), "unbounded flight displacement");
        cleanup();
        p.ground = false;
        p.input.makeJump();
        for (String mode : List.of("Jetpack", "Velocity", "CFrame")) {
            p.setDeltaMovement(Vec3.ZERO);
            p.setPos(.5, 0, .5);
            Movement.setFly(a, mode, 1);
            PlayerMods.tick(mc);
            check(p.getY() + p.getDeltaMovement().y > 0, mode + " jump in midair");
            cleanup();
        }
        p.ground = true;
        p.input.keyPresses = net.minecraft.world.entity.player.Input.EMPTY;
        boolean invalid = false;
        try { Movement.setFly(a, "Velocity", Double.NaN); } catch (IllegalArgumentException ex) { invalid = true; }
        check(invalid, "NaN flight");
        cleanup();
        invalid = false;
        try { PlayerMods.set(a, "slippy", 0); } catch (IllegalArgumentException ex) { invalid = true; }
        check(invalid, "zero friction");
        cleanup();
    }

    /** 26.3 server view of ordinary airborne moves. Only the last accepted
     * move changes the floating flag. A server tick with no move keeps it. */
    private static final class Airborne {
        int count;
        boolean floating;
        void accept(double dy, boolean exempt, boolean support) {
            floating = dy >= -.03125 && !support && !exempt;
        }
        boolean tick(double gravity, boolean ridingOrAsleepOrDead) {
            if (ridingOrAsleepOrDead) floating = false;
            count = floating ? count + 1 : 0;
            return count > (gravity < 1e-5f ? Integer.MAX_VALUE : Math.ceil(80 * Math.max(1, .08 / gravity)));
        }
    }

    private static void floating() {
        var air = new Airborne();
        Movement.setFly(a, "Velocity", 1);
        p.ground = false;
        PlayerMods.tick(mc);
        air.accept(p.getDeltaMovement().y, false, false);
        for (int i = 0; i < 80; i++) check(!air.tick(.08, false), "early floating timeout");
        air.accept(-.1, false, false);
        air.accept(.1, false, false);
        check(air.tick(.08, false), "last coalesced move controls floating");
        check(!air.tick(.08, true) && air.count == 0, "passenger reset");
        air.accept(0, true, false);
        check(!air.tick(.08, false) && air.count == 0, "flight permission");
        air.accept(0, false, true);
        check(!air.tick(.08, false) && air.count == 0, "block support");
        air.accept(-.03125, false, false);
        for (int i = 0; i < 160; i++) check(!air.tick(.04, false), "low gravity grace");
        check(air.tick(.04, false), "low gravity timeout");
        cleanup();
        p.ground = true;
    }

    /** One non-origin cell on a vanilla server. A new block may appear there
     * immediately. Progress is recomputed with the current tool at STOP. */
    private static final class Mining {
        int selected, broken, start;
        boolean remembered, delayed;
        float progress() { return selected == 2 ? 1f : selected == 3 ? .1f : .04f; }
        void receive(String action, int tick) {
            if (action.startsWith("slot")) selected = Integer.parseInt(action.substring(4));
            else if (action.equals("START_DESTROY_BLOCK") || action.equals("start")) {
                start = tick;
                if (progress() >= 1) broken++;
                else remembered = true;
            } else if (action.equals("STOP_DESTROY_BLOCK") && remembered) {
                if (progress() * (tick - start + 1) >= .7f) broken++;
                else delayed = true;
            }
        }
        void tick(int tick) {
            if (delayed && progress() * (tick - start + 1) >= 1) {
                delayed = false;
                broken++;
            }
        }
    }

    private static double ticks(BlockPos target) {
        return ((Number) call("blockBreakTicks", target.getX(), target.getY(), target.getZ())[0]).doubleValue();
    }

    private static void blocks() {
        p.setPos(.5, 0, .5);
        var target = new BlockPos(0, -4, 0);
        // Eye at 1.5. The down neighbour starts exactly 5.5 blocks away.
        level.blocks.put(target.below(), Blocks.STONE.defaultBlockState());
        level.blocks.put(target.above(), Blocks.STONE.defaultBlockState());
        check(!p.isWithinBlockInteractionRange(target.below(), 1) && p.isWithinBlockInteractionRange(target.above(), 1), "26.3 click boundary");
        PlayerMods.set(a, "blockReach", 18);
        call("blockPlace", 0, -4, 0);
        check(game.clicked != null && game.clicked.getBlockPos().equals(target.above()), "placement chose rejected support");
        level.blocks.remove(target.above());
        game.clicked = null;
        call("blockPlace", 0, -4, 0);
        check(game.clicked != null && game.clicked.getBlockPos().equals(target), "in-range air place");
        game.clicked = null;
        call("blockPlace", 0, -4, 0, null, false, false);
        check(game.clicked == null, "unreachable support without air place");
        game.clicked = null;
        check(!Boolean.TRUE.equals(call("blockPlace", 0, -9, 0)[0]) && game.clicked == null, "out-of-range air place");
        game.clicked = null;
        call("blockInteract", 0, -5, 0);
        check(game.clicked == null, "interact at exact limit");
        cleanup();
        var slots = (Slots) p.getInventory();
        slots.selected = 2;
        level.blocks.put(target, Blocks.TORCH.defaultBlockState());
        check(ticks(target) == 1, "instant block takes START tick");
        call("blockBreakStep", 0, -4, 0, true);
        var server = new Mining();
        actions.forEach(action -> server.receive(action, 0));
        check(server.broken == 1 && !server.remembered, "instant tool at START");
        check(actions.equals(List.of("slot2", "start")), "selected tool before first hit " + actions);
        actions.clear();
        // An instant block can respawn before the second START. No remembered target for STOP.
        for (int i = 0; i < 2; i++) call("blockPacketMine", 0, -4, 0, "start");
        server.receive("STOP_DESTROY_BLOCK", 1);
        check(server.broken == 1, "STOP without a remembered target");
        actions.forEach(action -> server.receive(action, 3));
        check(server.broken == 3, "coalesced instant starts on respawn");
        check(actions.equals(List.of("START_DESTROY_BLOCK", "START_DESTROY_BLOCK")), "repeated instant starts " + actions);
        actions.clear();
        level.blocks.put(target, Blocks.STONE.defaultBlockState());
        check(ticks(target) == 45, "stone time");
        p.effect = new MobEffectInstance(MobEffects.HASTE, 120, 0);
        check(ticks(target) == 38, "haste time");
        p.state = "water";
        check(ticks(target) == 188, "submerged haste time");
        p.effect = null;
        p.state = null;
        p.creative = true;
        check(ticks(target) == 1, "creative block takes START tick");
        p.creative = false;
        p.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(1.8);
        check(ticks(target) == 25, "float mining threshold");
        p.getAttribute(Attributes.BLOCK_BREAK_SPEED).setBaseValue(1);
        level.blocks.put(target, Blocks.BEDROCK.defaultBlockState());
        check(ticks(target) == -1, "unbreakable");
        level.blocks.put(target, Blocks.STONE.defaultBlockState());
        slots.selected = 3;
        call("blockPacketMine", 0, -4, 0, "start");
        slots.selected = 0;
        call("blockPacketMine", 0, -4, 0, "stop");
        for (String action : actions) server.receive(action, server.remembered ? 9 : 3);
        check(server.delayed && server.broken == 3, "a slower tool at STOP changes progress");
        server.tick(26);
        check(server.broken == 3, "server waits for full delayed progress");
        server.tick(27);
        check(server.broken == 4, "delayed break with the new tool");
        call("blockPacketMine", 0, -4, 0, "abort");
        check(actions.equals(List.of("slot3", "START_DESTROY_BLOCK", "slot0", "STOP_DESTROY_BLOCK", "ABORT_DESTROY_BLOCK")),
            "current tool on start and stop " + actions);
        actions.clear();
        try { call("entityAttack", 1); } catch (IllegalArgumentException ex) { /* expected */ }
        check(actions.isEmpty(), "server disconnects for self attack");
        level.blocks.clear();
    }

    private static void reach() throws Exception {
        var other = player((Connection) p.connection);
        level.other = other;
        p.setPos(.5, 0, .5);
        var target = new AABB(6.5, 0, 0, 7.5, 2, 1);
        check(p.isWithinAttackRange(ItemStack.EMPTY, target, 3) && !p.isWithinEntityInteractionRange(target, 3),
            "attack is inclusive but interact is strict");
        PlayerMods.set(a, "entityReach", 12);
        actions.clear();
        other.setBoundingBox(target);
        call("entityAttack", -2);
        call("entityInteract", -2);
        check(actions.equals(List.of("attack")), "entity reach boundary " + actions);
        actions.clear();
        other.setBoundingBox(target.move(.001, 0, 0));
        call("entityAttack", -2);
        check(actions.isEmpty(), "predicted impossible attack");
        actions.clear();
        other.setBoundingBox(target.move(-.001, 0, 0));
        call("entityAttack", -2);
        call("entityInteract", -2);
        check(actions.equals(List.of("attack", "use")), "reachable entity " + actions);
        cleanup();
        actions.clear();
        level.other = null;
        p.setPos(.5, 319, .5);
        game.clicked = null;
        call("blockPlace", 0, 320, 0);
        check(game.clicked == null, "placement above build height");
        p.setPos(.5, 0, .5);
    }

    // Invoke the scalar handler of the mixin if present. Knot checks the injection
    // target separately. Without the injection the game reads the original value.
    private static Number transform(Object mixin, String name, Class<?> type, Number value) throws Exception {
        try {
            var f = mixin.getClass().getSuperclass().getDeclaredMethod(name, type);
            f.setAccessible(true);
            return (Number) f.invoke(mixin, value);
        } catch (NoSuchMethodException unchanged) { return value; }
    }

    private static void modifiers() throws Exception {
        var slow = new dev.luancher.mod.mixin.NoSlowMixin() {};
        var timer = new dev.luancher.mod.mixin.TimerMixin() {};
        PlayerMods.set(a, "noSlow", 1);
        check(transform(slow, "luancher$itemSpeed", float.class, .2f).floatValue() == 1, "using item still slows movement");
        check(transform(slow, "luancher$itemSpeed", float.class, 1.25f).floatValue() == 1.25f, "faster item retained");
        var client = (Client) mc;
        client.delay = 4;
        PlayerMods.set(a, "fastPlace", 1);
        PlayerMods.tick(mc);
        check(transform(timer, "luancher$placeDelay", int.class, client.delay).intValue() == 0, "holding use");
        cleanup();
        check(transform(timer, "luancher$placeDelay", int.class, client.delay).intValue() == 4, "fast place erased vanilla timer");
        check(transform(slow, "luancher$itemSpeed", float.class, .2f).floatValue() == .2f, "original item speed");
        boolean invalid = false;
        try { PlayerMods.set(a, "slippy", 1e-10); } catch (IllegalArgumentException ex) { invalid = true; }
        check(invalid, "modified friction rounded to zero");
        cleanup();
    }

    private static final class Context extends net.minecraft.world.phys.shapes.EntityCollisionContext {
        Context() { super(false, false, p.getY(), ItemStack.EMPTY, false, p); }
    }

    private static void mixins() throws Exception {
        var velocity = new dev.luancher.mod.mixin.VelocityMixin() {};
        var motion = velocity.getClass().getSuperclass().getDeclaredMethod("luancher$motion",
            net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket.class, org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class);
        motion.setAccessible(true);
        var impulse = new Vec3(.8, .4, -.2);
        var packet = new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p.getId(), impulse);
        PlayerMods.set(a, "knockbackH", .5);
        PlayerMods.set(a, "knockbackV", 0);
        p.lerpMotion(impulse);
        motion.invoke(velocity, packet, null);
        check(p.getDeltaMovement().equals(new Vec3(.4, 0, -.1)), "absolute entity motion");
        cleanup();
        p.lerpMotion(impulse);
        motion.invoke(velocity, packet, null);
        check(p.getDeltaMovement().equals(impulse), "original knockback");
        var slip = new dev.luancher.mod.mixin.SlippyMixin() {};
        PlayerMods.set(a, "slippy", .98);
        check(transform(slip, "luancher$slippy", float.class, .6f).floatValue() == .98f, "slipperiness");
        cleanup();
        check(transform(slip, "luancher$slippy", float.class, .6f).floatValue() == .6f, "original friction");
        var liquid = new dev.luancher.mod.mixin.JesusMixin() {};
        var shape = liquid.getClass().getSuperclass().getDeclaredMethod("luancher$jesus", BlockState.class,
            net.minecraft.world.level.BlockGetter.class, BlockPos.class, net.minecraft.world.phys.shapes.CollisionContext.class,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable.class);
        shape.setAccessible(true);
        PlayerMods.set(a, "jesus", 1);
        for (var state : List.of("surface", "water", "lava", "sneak", "boat", "elytra", "dead", "off")) {
            p.state = state;
            p.sneaking = state.equals("sneak");
            if (state.equals("off")) cleanup();
            var decision = new org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Object>("shape", true);
            shape.invoke(liquid, Blocks.WATER.defaultBlockState(), level, new BlockPos(0, -1, 0), new Context(), decision);
            check(decision.isCancelled() == state.equals("surface"), "liquid collision " + state);
        }
        p.state = null;
        p.sneaking = false;
    }

    private static int drawn;
    private static final net.minecraft.gizmos.Gizmo[] submitted = new net.minecraft.gizmos.Gizmo[2048];
    private static void cost(String name, Runnable work) {
        var mem = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        var id = Thread.currentThread().threadId();
        for (int i = 0; i < 200; i++) work.run();
        long[] ns = new long[9], bytes = new long[9];
        for (int sample = 0; sample < ns.length; sample++) {
            long before = mem.getThreadAllocatedBytes(id), start = System.nanoTime();
            for (int i = 0; i < 100; i++) work.run();
            ns[sample] = (System.nanoTime() - start) / 100;
            bytes[sample] = (mem.getThreadAllocatedBytes(id) - before) / 100;
        }
        Arrays.sort(ns);
        Arrays.sort(bytes);
        System.out.println("COST " + name + " " + ns[4] + " ns " + bytes[4] + " B");
    }

    private static void visuals() {
        p.xo = p.getX();
        p.yo = p.getY();
        p.zo = p.getZ();
        Long[] keys = new Long[1000];
        for (int i = 0; i < keys.length; i++) keys[i] = BlockPos.asLong(i, 2, 0);
        for (int i = 0; i < 200; i++) {
            WorldEdits.highlight(a, WorldEdits.ENTITY_HIGHLIGHTS, i, 0x112233);
            var tag = new Billboards.Tag(i, a);
            tag.entity = new DrawingTarget(new UUID(0, i), 0);
            tag.tracer = true;
            Billboards.TAGS.put(i, tag);
        }
        cost("1000 refresh/tick", () -> {
            for (long key : keys) WorldEdits.highlight(a, WorldEdits.BLOCK_HIGHLIGHTS, key, 0x123456);
        });
        try (var ignored = Gizmos.withCollector(g -> { submitted[drawn++ & 2047] = g; return GizmoCollector.IGNORED; })) {
            cost("1000 blocks + 200 ESP/frame", () -> WorldEdits.drawGizmos(.5f));
            cost("200 billboard tracers/frame", () -> Billboards.drawTracers(mc, .5f, Vec3.ZERO));
            check(drawn == 1400 * 1100, "missing draws " + drawn);
        }
        WorldEdits.clearHighlights(a);
        check(WorldEdits.BLOCK_HIGHLIGHTS.isEmpty() && WorldEdits.ENTITY_HIGHLIGHTS.isEmpty(), "hidden own highlights retained");
        WorldEdits.highlight(a, WorldEdits.BLOCK_HIGHLIGHTS, 1L, 3);
        WorldEdits.highlight(b, WorldEdits.BLOCK_HIGHLIGHTS, 1L, -1);
        WorldEdits.end(b, false);
        check(WorldEdits.BLOCK_HIGHLIGHTS.get(1L).lastEntry().getValue() == 3, "rollback restored highlight");
        WorldEdits.forget();
        Billboards.releaseOwnedBy(null);
    }

    public static void main(String[] args) throws Exception {
        var out = System.out;
        var err = System.err;
        try {
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } finally { System.setOut(out); System.setErr(err); }
        mc = allocate(Client.class);
        field(Minecraft.class, null, "instance", mc);
        level = allocate(World.class);
        level.blocks = new HashMap<>();
        mc.level = level;
        var connection = allocate(Connection.class);
        mc.player = p = player(connection);
        mc.gameMode = game = new Mode(connection);
        a = new LuaScript("movement.lua", null, false);
        b = new LuaScript("other.lua", null, false);
        ServicesApi.register(api);
        overrides();
        motion();
        floating();
        blocks();
        visuals();
        reach();
        modifiers();
        mixins();
        if (!failures.isEmpty()) throw new AssertionError(failures.size() + " movement failures");
        System.out.println("PASS Movement, block actions and highlights");
    }
}
