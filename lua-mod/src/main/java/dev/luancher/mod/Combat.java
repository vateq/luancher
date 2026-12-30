package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundEditBookPacket;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.of;

/** Explosion damage (for crystal / anchor / bed auras), vehicles (BoatFly), books (BookBot) and glow colors (Chams). */
public final class Combat {
    private Combat() {}

    /** Entity id -> glow outline color (RGB) set by Entity:Glow(true, color). Read by EntityGlowColorMixin. */
    public static final Map<Integer, Integer> GLOW_COLORS = new ConcurrentHashMap<>();

    /** The integrated server can have the same entity IDs. Only the current client level gets overrides. */
    public static boolean localGlow(Entity entity) {
        return !EntityData.GLOWING.isEmpty() && entity.level().isClientSide() && entity.level() == mc().level
            && matchesGlow(entity.getId(), entity.getUUID());
    }

    static boolean matchesGlow(int id, java.util.UUID uuid) {
        return uuid.equals(EntityData.GLOWING.get(id));
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    /**
     * The damage an explosion of this power at this point does to the entity, the way the server works it out:
     * distance and how much of the entity the blast sees, difficulty, armor and toughness, protection enchantments
     * and the resistance effect. Absorption hearts are not taken off.
     */
    static double explosionDamage(Vec3 center, float power, Entity e) {
        double radius = power * 2.0;
        double dist = Math.sqrt(e.distanceToSqr(center)) / radius;
        if (dist > 1.0) return 0;
        double seen = ServerExplosion.getSeenPercent(center, e);
        double impact = (1.0 - dist) * seen;
        float dmg = (float) ((impact * impact + impact) / 2.0 * 7.0 * radius + 1.0);
        if (!(e instanceof LivingEntity le)) return dmg;
        if (le instanceof Player) {
            Difficulty d = le.level().getDifficulty();
            if (d == Difficulty.PEACEFUL) dmg = 0;
            else if (d == Difficulty.EASY) dmg = Math.min(dmg / 2f + 1f, dmg);
            else if (d == Difficulty.HARD) dmg = dmg * 1.5f;
        }
        var source = le.level().damageSources().explosion(null, null);
        dmg = CombatRules.getDamageAfterAbsorb(le, dmg, source, le.getArmorValue(), (float) le.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
        int prot = 0;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (!slot.isArmor()) continue;
            ItemStack s = le.getItemBySlot(slot);
            if (s.isEmpty()) continue;
            for (var en : s.getEnchantments().entrySet()) {
                String id = en.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("");
                if (id.equals("protection")) prot += en.getIntValue();
                else if (id.equals("blast_protection")) prot += 2 * en.getIntValue();
            }
        }
        if (prot > 0) dmg = CombatRules.getDamageAfterMagicAbsorb(dmg, Math.min(20, prot));
        var res = le.getEffect(MobEffects.RESISTANCE);
        if (res != null) dmg = Math.max(0, dmg * (1f - 0.2f * (res.getAmplifier() + 1)));
        return Math.max(0, dmg);
    }

    static void register(Map<String, LuaApi.Native> n) {
        // explosionDamage(x, y, z, power, entityId?): damage to that entity (default: you). Crystal 6, anchor / bed 5, TNT 4.
        n.put("explosionDamage", (sc, l) -> {
            LocalPlayer p = mc().player;
            if (p == null) throw new IllegalStateException("Not in a world");
            Vec3 c = new Vec3(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            float power = (float) l.toNumber(4);
            Entity e = l.isNoneOrNil(5) ? p : mc().level.getEntity((int) l.toNumber(5));
            if (e == null) return NIL;
            return of(explosionDamage(c, power, e));
        });

        // vehicle(): {id, type, x, y, z, vx, vy, vz, onGround} of what you ride, or nil.
        n.put("vehicle", (sc, l) -> {
            LocalPlayer p = mc().player;
            Entity v = p == null ? null : p.getVehicle();
            if (v == null) return NIL;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", v.getId());
            m.put("type", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).toString());
            Vec3 d = v.getDeltaMovement();
            m.put("x", v.getX()); m.put("y", v.getY()); m.put("z", v.getZ());
            m.put("vx", d.x); m.put("vy", d.y); m.put("vz", d.z);
            m.put("onGround", v.onGround());
            m.put("yaw", (double) v.getYRot());
            return of(m);
        });
        // vehicleVelocity(x, y, z): sets the movement of what you ride (your client moves boats, horses, pigs...).
        n.put("vehicleVelocity", (sc, l) -> {
            LocalPlayer p = mc().player;
            Entity v = p == null ? null : p.getVehicle();
            if (v == null) return of(false);
            v.setDeltaMovement(l.toNumber(1), l.toNumber(2), l.toNumber(3));
            return of(true);
        });

        // bookWrite(pagesJoined, title?): writes the book and quill in your hand. With a title the book is signed.
        n.put("bookWrite", (sc, l) -> {
            LocalPlayer p = LuaApi.actionPlayer();
            int slot;
            if (p.getMainHandItem().is(Items.WRITABLE_BOOK)) slot = p.getInventory().getSelectedSlot();
            else if (p.getOffhandItem().is(Items.WRITABLE_BOOK)) slot = 40;
            else throw new IllegalStateException("WriteBook: hold a book and quill");
            List<String> pages = new ArrayList<>();
            // pages come joined with the character 1 (Lua: table.concat(pages, string.char(1)))
            for (String page : LuaApi.str(l, 1).split(String.valueOf((char) 1), -1)) {
                pages.add(page.length() > 1024 ? page.substring(0, 1024) : page);
                if (pages.size() >= 100) break;
            }
            Optional<String> title = l.isNoneOrNil(2) ? Optional.empty() : Optional.of(LuaApi.str(l, 2));
            if (title.isPresent() && title.get().length() > 32) title = Optional.of(title.get().substring(0, 32));
            p.connection.send(new ServerboundEditBookPacket(slot, pages, title));
            return of(pages.size());
        });

        // entityGlowColor(id, rgb or -1): the color of the glow outline (Entity:Glow(true, color)).
        n.put("entityGlowColor", (sc, l) -> {
            int id = (int) l.toNumber(1);
            int c = (int) l.toNumber(2);
            EntityData.glowColor(sc, id, c);
            return NONE;
        });
    }
}
