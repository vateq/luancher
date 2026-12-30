package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import party.iroiro.luajava.Lua;
import net.minecraft.world.phys.EntityHitResult;

import java.util.Map;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * ItemService.Interact / Hit / InteractStart / InteractStop as packets (through the game mode, like the game does
 * for a real click), so they also work with a menu open and never depend on the mouse.
 */
public final class Items {
    private Items() {}

    private static volatile boolean holding;

    /** True while InteractStart holds an item in use: the game must not stop using it because the key is up. */
    public static boolean holding() { return holding; }

    static void tick(Minecraft mc) {
        if (holding && (mc.player == null || !mc.player.isUsingItem())) holding = false;
    }

    static void forget() { holding = false; }

    static void stopHolding() {
        if (!holding) return;
        holding = false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.gameMode != null && mc.player.isUsingItem()) mc.gameMode.releaseUsingItem(mc.player);
    }

    private static InteractionHand hand(party.iroiro.luajava.Lua l, int i) {
        return !l.isNoneOrNil(i) && str(l, i).toLowerCase().startsWith("off") ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    static void swing(LocalPlayer p, InteractionHand h) {
        var st = p.getItemInHand(h);
        p.swing(h, st.getAttackAnimation(), false);
    }

    /** Right click: the targeted entity, then the targeted block, then the item itself. Returns what was used. */
    static String interact(InteractionHand hand, boolean itemOnly) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = LuaApi.actionPlayer();
        if (p.isUsingItem()) return "busy";
        HitResult hit = mc.hitResult;
        if (!itemOnly) {
            Entity e = EntityData.target();
            if (e != null && !(e instanceof ItemEntity) && !(e instanceof ExperienceOrb)) {
                EntityHitResult eh = new EntityHitResult(e, e.getBoundingBox().getCenter());
                InteractionResult r = mc.gameMode.interact(p, e, eh, hand);
                if (r.consumesAction()) { swing(p, hand); return "entity"; }
            } else if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
                InteractionResult r = mc.gameMode.useItemOn(p, hand, b);
                if (r.consumesAction()) { swing(p, hand); return "block"; }
            }
        }
        if (p.getItemInHand(hand).isEmpty()) return "none";
        InteractionResult r = mc.gameMode.useItem(p, hand);
        if (r.consumesAction()) {
            if (r instanceof InteractionResult.Success s && s.shouldSwing()) swing(p, hand);
            return "item";
        }
        return "none";
    }

    /** Left click: attack the targeted entity, start breaking the targeted block, or swing. */
    static String hit() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = LuaApi.actionPlayer();
        Entity e = EntityData.target();
        // The server kicks for attacking items, XP orbs and arrows.
        if (e != null && !(e instanceof ItemEntity) && !(e instanceof ExperienceOrb) && !(e instanceof AbstractArrow)) {
            mc.gameMode.attack(p, e);
            swing(p, InteractionHand.MAIN_HAND);
            return "entity";
        }
        HitResult hit = mc.hitResult;
        if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK && !mc.level.getBlockState(b.getBlockPos()).isAir()) {
            mc.gameMode.startDestroyBlock(b.getBlockPos(), b.getDirection());
            swing(p, InteractionHand.MAIN_HAND);
            return "block";
        }
        p.resetAttackStrengthTicker();
        swing(p, InteractionHand.MAIN_HAND);
        return "none";
    }

    static BlockHitResult blockHit(BlockPos pos, String name, double x, double y, double z) {
        Direction face = switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "top", "up" -> Direction.UP;
            case "bottom", "down" -> Direction.DOWN;
            case "north", "front" -> Direction.NORTH;
            case "south", "back" -> Direction.SOUTH;
            case "west", "left" -> Direction.WEST;
            case "east", "right" -> Direction.EAST;
            default -> throw new IllegalArgumentException("Expected up, down, north, south, east or west");
        };
        // Slabs and other partial shapes may have a face inside the block.
        if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1 && z >= 0 && z <= 1))
            throw new IllegalArgumentException("Expected local hit coordinates between 0 and 1");
        Vec3 point = new Vec3(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
        return new BlockHitResult(point, face, pos, false);
    }

    private static Object[] interactAt(Lua l) {
        var pos = WorldData.position(l);
        if (!l.isNumber(5) || !l.isNumber(6) || !l.isNumber(7))
            throw new IllegalArgumentException("Expected a local hit position");
        var hit = blockHit(pos, str(l, 4), l.toNumber(5), l.toNumber(6), l.toNumber(7));
        if ((!l.isNoneOrNil(8) && !l.isBoolean(8)) || (!l.isNoneOrNil(9) && !l.isBoolean(9)))
            throw new IllegalArgumentException("Offhand and Swing must be booleans");
        var hand = l.toBoolean(8) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var player = LuaApi.actionPlayer();
        var mc = Minecraft.getInstance();
        if (!WorldData.available(mc.level, pos)) return of(false, "unloaded");
        if (!mc.level.getWorldBorder().isWithinBounds(pos)) return of(false, "border");
        if (!player.isWithinBlockInteractionRange(pos, 0)) return of(false, "out_of_reach");
        if (player.isUsingItem()) return of(false, "busy");
        if (mc.level.getBlockState(pos).isAir()) return of(false, "air");
        var result = mc.gameMode.useItemOn(player, hand, hit);
        if ((l.isNoneOrNil(9) || l.toBoolean(9)) && result instanceof InteractionResult.Success success && success.shouldSwing())
            player.swing(hand, player.getItemInHand(hand).getInteractAnimation(), false);
        return LuaApi.result(result);
    }

    static void register(Map<String, LuaApi.Native> n) {
        // blockInteractAt(x, y, z, face, localX, localY, localZ, offhand?, swing?) returns consumed and a result string.
        n.put("blockInteractAt", (sc, l) -> interactAt(l));
        // itemInteract(hand, itemOnly) -> "entity" | "block" | "item" | "none" | "busy"
        n.put("itemInteract", (sc, l) -> of(interact(hand(l, 1), l.toBoolean(2))));
        n.put("itemHit", (sc, l) -> of(hit()));
        n.put("itemInteractStart", (sc, l) -> {
            String r = interact(hand(l, 1), l.toBoolean(2));
            if (!r.equals("busy")) holding = LuaApi.player().isUsingItem();
            return of(r, holding);
        });
        n.put("itemInteractStop", (sc, l) -> { stopHolding(); return NONE; });
        n.put("itemSwing", (sc, l) -> {
            InteractionHand h = hand(l, 1);
            swing(LuaApi.player(), h);
            return NONE;
        });
    }
}
