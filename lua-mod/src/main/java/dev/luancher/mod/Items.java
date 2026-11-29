package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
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

    static void register(Map<String, LuaApi.Native> n) {
        // itemInteract(hand, itemOnly) -> "entity" | "block" | "item" | "none" | "busy"
        n.put("itemInteract", (sc, l) -> of(interact(hand(l, 1), l.toBoolean(2))));
        n.put("itemHit", (sc, l) -> of(hit()));
        n.put("itemInteractStart", (sc, l) -> {
            String r = interact(hand(l, 1), l.toBoolean(2));
            holding = LuaApi.player().isUsingItem();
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
