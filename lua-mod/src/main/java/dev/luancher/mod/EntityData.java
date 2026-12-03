package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.mc;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * Entity data for EntityService: the crosshair entity (items and XP orbs included, unlike Minecraft's own pick),
 * the extra fields every entity object carries, item and block details, and ResetData for changes made by code.
 */
final class EntityData {
    private EntityData() {}

    /** Entities made to glow by Entity:Glow(); re-applied every tick because the server resends the flag. */
    static final Set<Integer> GLOWING = ConcurrentHashMap.newKeySet();
    private static int targetId = -1;
    private static long targetTick = -1;

    static void register(Map<String, LuaApi.Native> n) {
        n.put("entityTarget", (sc, l) -> {
            Entity e = target();
            return e == null ? NIL : of(ServicesApi.entityMap(e, LuaApi.player()));
        });
        n.put("entityGlow", (sc, l) -> {
            Entity e = ServicesApi.entity(l, 1);
            boolean on = l.toBoolean(2);
            if (on) GLOWING.add(e.getId()); else GLOWING.remove(e.getId());
            e.setGlowingTag(on);
            return NONE;
        });
        // entityReset(selectorKind, selector, dataType): kind = id, uuid, type, typename, all; dataType = hitbox, glow, highlight, billboard, all
        n.put("entityReset", (sc, l) -> of((double) reset(str(l, 1), str(l, 2), str(l, 3).toLowerCase(Locale.ROOT))));
    }

    // ------------------------------------------------------------------ target

    static void tick(Minecraft mc) {
        if (mc.level == null) { GLOWING.clear(); return; }
        for (int id : GLOWING) {
            Entity e = mc.level.getEntity(id);
            if (e == null) GLOWING.remove(id);
            else if (!e.hasGlowingTag()) e.setGlowingTag(true);
        }
    }

    /** The entity under the crosshair within entity reach and before any block. Items and XP orbs count too. */
    static Entity target() {
        Minecraft mc = mc();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return null;
        long now = mc.level.getGameTime();
        if (now == targetTick) return targetId < 0 ? null : mc.level.getEntity(targetId);
        targetTick = now;
        targetId = -1;
        Entity cam = mc.getCameraEntity() == null ? p : mc.getCameraEntity();
        Vec3 from = cam.getEyePosition();
        Vec3 dir = cam.getViewVector(1f);
        double reach = p.entityInteractionRange();
        HitResult hr = mc.hitResult;
        if (hr instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) reach = Math.min(reach, b.getLocation().distanceTo(from));
        Vec3 to = from.add(dir.scale(reach));
        Entity best = null;
        double bestD = reach * reach;
        for (Entity e : mc.level.getEntities(p, new AABB(from, to).inflate(1.5), e -> !e.isSpectator() && e != cam)) {
            double pad = Math.max(e.getPickRadius(), (e instanceof ItemEntity || e instanceof ExperienceOrb) ? 0.15 : 0);
            AABB box = e.getBoundingBox().inflate(pad);
            if (box.contains(from)) { best = e; bestD = 0; break; }
            Optional<Vec3> clip = box.clip(from, to);
            if (clip.isPresent()) {
                double d = from.distanceToSqr(clip.get());
                if (d < bestD) { best = e; bestD = d; }
            }
        }
        if (best != null) targetId = best.getId();
        return best;
    }

    static String targetKey() {
        Entity e = target();
        return e == null ? "" : "e" + e.getId();
    }

    static Object targetId() {
        Entity e = target();
        return e == null ? null : (double) e.getId();
    }

    // ------------------------------------------------------------------ ResetData

    private static boolean matches(Entity e, String kind, String sel) {
        return switch (kind) {
            case "id" -> String.valueOf(e.getId()).equals(sel);
            case "uuid" -> e.getUUID().toString().equalsIgnoreCase(sel);
            case "type" -> {
                String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                String s = sel.toLowerCase(Locale.ROOT).replace(' ', '_');
                yield id.equals(s) || id.equals("minecraft:" + s);
            }
            case "typename" -> ServicesApi.typeName(e).equalsIgnoreCase(sel);
            default -> true; // all
        };
    }

    /** Undoes code changes on matching entities. Returns how many entities were reset. */
    static int reset(String kind, String sel, String type) {
        Minecraft mc = mc();
        if (mc.level == null) return 0;
        Set<Integer> ids = new java.util.HashSet<>();
        ids.addAll(Hitboxes.SIZES.keySet());
        ids.addAll(Hitboxes.OFFSETS.keySet());
        ids.addAll(Hitboxes.VISIBLE.keySet());
        ids.addAll(GLOWING);
        ids.addAll(WorldEdits.ENTITY_HIGHLIGHTS.keySet());
        for (Billboards.Tag t : Billboards.TAGS.values()) if (t.entity >= 0) ids.add(t.entity);
        int n = 0;
        for (int id : ids) {
            Entity e = mc.level.getEntity(id);
            if (e == null || !matches(e, kind, sel)) continue;
            boolean all = type.equals("all");
            if (all || type.equals("hitbox")) Hitboxes.reset(id);
            if (all || type.equals("glow")) { if (GLOWING.remove(id)) e.setGlowingTag(false); }
            if (all || type.equals("highlight")) WorldEdits.ENTITY_HIGHLIGHTS.remove(id);
            if (all || type.equals("billboard")) Billboards.TAGS.values().removeIf(t -> t.entity == id);
            n++;
        }
        return n;
    }

    /** "Reset game" for entities. */
    static void resetAll() {
        Hitboxes.resetAll();
        Minecraft mc = mc();
        if (mc.level != null) for (int id : GLOWING) { Entity e = mc.level.getEntity(id); if (e != null) e.setGlowingTag(false); }
        GLOWING.clear();
        WorldEdits.ENTITY_HIGHLIGHTS.clear();
    }

    // ------------------------------------------------------------------ data tables

    static Map<String, Object> vec(double x, double y, double z) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("X", x); m.put("Y", y); m.put("Z", z);
        return m;
    }

    /** Extra fields of an entity object (keys are the Lua field names). */
    static void addEntityFields(Entity e, Map<String, Object> m) {
        AABB box = e.getBoundingBox();
        m.put("Size", vec(box.getXsize(), box.getYsize(), box.getZsize()));
        Map<String, Object> bb = new LinkedHashMap<>();
        bb.put("Min", vec(box.minX, box.minY, box.minZ));
        bb.put("Max", vec(box.maxX, box.maxY, box.maxZ));
        m.put("BoundingBox", bb);
        Vec3 v = e.getDeltaMovement();
        m.put("Velocity", vec(v.x, v.y, v.z));
        Vec3 look = e.getViewVector(1f);
        m.put("LookVector", vec(look.x, look.y, look.z));
        m.put("EyeHeight", (double) e.getEyeHeight());
        m.put("OnGround", e.onGround());
        m.put("Sprinting", e.isSprinting());
        m.put("Sneaking", e.isCrouching());
        m.put("Swimming", e.isSwimming());
        m.put("InWater", e.isInWater());
        m.put("InLava", e.isInLava());
        m.put("OnFire", e.isOnFire());
        m.put("FireTicks", e.getRemainingFireTicks());
        m.put("Invisible", e.isInvisible());
        m.put("Glowing", e.isCurrentlyGlowing());
        m.put("Silent", e.isSilent());
        m.put("NoGravity", e.isNoGravity());
        m.put("FallDistance", e.fallDistance);
        m.put("Age", e.tickCount);
        m.put("DisplayName", e.getDisplayName().getString());
        if (e.getCustomName() != null) m.put("CustomName", e.getCustomName().getString());
        if (e.getTeam() != null) m.put("Team", e.getTeam().getName());
        if (e.getVehicle() != null) m.put("Vehicle", (double) e.getVehicle().getId());
        List<Object> passengers = new ArrayList<>();
        for (Entity pass : e.getPassengers()) passengers.add((double) pass.getId());
        m.put("Passengers", passengers);
        m.put("HitboxModified", Hitboxes.modified(e.getId()));
        if (e instanceof LivingEntity le) {
            m.put("ArmorValue", le.getArmorValue());
            m.put("Absorption", (double) le.getAbsorptionAmount());
            m.put("HurtTime", le.hurtTime);
            m.put("DeathTime", le.deathTime);
            m.put("HeadYaw", (double) le.getYHeadRot());
            m.put("BodyYaw", (double) le.yBodyRot);
            m.put("IsBaby", le.isBaby());
            m.put("UsingItem", le.isUsingItem());
            m.put("Blocking", le.isBlocking());
            Map<String, Object> armor = new LinkedHashMap<>();
            putItem(armor, "Head", le.getItemBySlot(EquipmentSlot.HEAD));
            putItem(armor, "Chest", le.getItemBySlot(EquipmentSlot.CHEST));
            putItem(armor, "Legs", le.getItemBySlot(EquipmentSlot.LEGS));
            putItem(armor, "Feet", le.getItemBySlot(EquipmentSlot.FEET));
            m.put("Armor", armor);
            putItem(m, "MainHand", le.getMainHandItem());
            putItem(m, "OffHand", le.getOffhandItem());
            List<Object> effects = new ArrayList<>();
            for (MobEffectInstance fx : le.getActiveEffects()) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("Id", fx.getEffect().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                f.put("Level", fx.getAmplifier() + 1);
                f.put("Duration", fx.isInfiniteDuration() ? -1.0 : fx.getDuration() / 20.0);
                effects.add(f);
            }
            m.put("Effects", effects);
        }
        if (e instanceof Player pl) m.put("Gamemode", gamemodeOf(pl));
        if (e instanceof ItemEntity ie) {
            putItem(m, "Item", ie.getItem());
            m.put("ItemAge", ie.getAge());
        }
        if (e instanceof ExperienceOrb orb) m.put("XP", orb.getValue());
        MoreData.entity(e, m);
    }

    private static String gamemodeOf(Player pl) {
        var info = mc().getConnection() == null ? null : mc().getConnection().getPlayerInfo(pl.getUUID());
        return info == null || info.getGameMode() == null ? "?" : info.getGameMode().getName();
    }

    private static void putItem(Map<String, Object> m, String key, ItemStack s) {
        Map<String, Object> d = itemData(s);
        if (d != null) m.put(key, d);
    }

    /** A short item table for entity equipment: {Id, Name, Count, Durability, MaxDurability, Enchantments}. */
    static Map<String, Object> itemData(ItemStack s) {
        if (s == null || s.isEmpty()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        m.put("Name", s.getHoverName().getString());
        m.put("Count", s.getCount());
        if (s.isDamageableItem()) {
            m.put("MaxDurability", s.getMaxDamage());
            m.put("Durability", s.getMaxDamage() - s.getDamageValue());
        }
        Map<String, Object> ench = new LinkedHashMap<>();
        for (var en : s.getEnchantments().entrySet()) ench.put(en.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("?"), en.getIntValue());
        m.put("Enchantments", ench);
        return m;
    }

    /**
     * Same Key = the same kind of item: same id and same data (name, lore, enchantments, custom data...).
     * Durability is left out, so a used tool keeps its Key.
     */
    static String itemKey(ItemStack s) {
        var patch = s.getComponentsPatch().forget(t -> t == DataComponents.DAMAGE);
        int h = patch.isEmpty() ? 0 : patch.hashCode();
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
        return h == 0 ? id : id + "#" + Integer.toHexString(h);
    }

    /** Extra item fields for ItemService items (keys are the Lua field names). */
    static void addItemFields(ItemStack s, Map<String, Object> m) {
        m.put("Key", itemKey(s));
        m.put("Rarity", s.getRarity().name().toLowerCase(Locale.ROOT));
        m.put("MaxStack", s.getOrDefault(DataComponents.MAX_STACK_SIZE, 1));
        m.put("HasCustomName", s.has(DataComponents.CUSTOM_NAME));
        var food = s.get(DataComponents.FOOD);
        if (food != null) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("Nutrition", food.nutrition());
            f.put("Saturation", (double) food.saturation());
            f.put("CanAlwaysEat", food.canAlwaysEat());
            m.put("Food", f);
        }
        var lore = s.get(DataComponents.LORE);
        if (lore != null) {
            List<Object> lines = new ArrayList<>();
            lore.lines().forEach(c -> lines.add(c.getString()));
            m.put("Lore", lines);
        }
        ItemAttributeModifiers mods = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        if (!mods.modifiers().isEmpty()) {
            m.put("AttackDamage", mods.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND));
            m.put("AttackSpeed", mods.compute(Attributes.ATTACK_SPEED, 4.0, EquipmentSlot.MAINHAND));
        }
        List<Object> comps = new ArrayList<>();
        for (var c : s.getComponents()) {
            var key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(c.type());
            if (key != null) comps.add(key.getPath());
        }
        m.put("Components", comps);
        MoreData.item(s, m);
    }

    /** Extra block fields for Blocks (keys are the Lua field names). */
    static void addBlockFields(BlockPos bp, BlockState st, Map<String, Object> m) {
        Map<String, Object> props = new LinkedHashMap<>();
        st.getValues().forEach(v -> props.put(v.property().getName(), v.valueName()));
        m.put("State", props);
        m.put("Solid", st.isSolid());
        m.put("FullBlock", st.isSolidRender());
        m.put("Liquid", st.liquid());
        m.put("Fluid", st.getFluidState().isEmpty() ? "none" : BuiltInRegistries.FLUID.getKey(st.getFluidState().getType()).toString());
        m.put("Replaceable", st.canBeReplaced());
        m.put("LightEmission", st.getLightEmission());
        m.put("BlastResistance", (double) st.getBlock().getExplosionResistance());
        m.put("Friction", (double) st.getBlock().getFriction());
        m.put("SpeedFactor", (double) st.getBlock().getSpeedFactor());
        m.put("HasBlockEntity", st.hasBlockEntity());
        var level = mc().level;
        if (level != null) {
            m.put("Light", level.getMaxLocalRawBrightness(bp.above()));
            var shape = st.getCollisionShape(level, bp);
            m.put("Collision", !shape.isEmpty());
            if (!shape.isEmpty()) {
                AABB b = shape.bounds();
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("Min", vec(bp.getX() + b.minX, bp.getY() + b.minY, bp.getZ() + b.minZ));
                c.put("Max", vec(bp.getX() + b.maxX, bp.getY() + b.maxY, bp.getZ() + b.maxZ));
                m.put("CollisionBox", c);
            }
        }
        MoreData.block(bp, st, m);
    }
}
