package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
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

    /** Client-only overlay. Never write the synchronized glow flag or the server's tag. */
    static final Map<Integer, java.util.UUID> GLOWING = new ConcurrentHashMap<>();
    // Only the client thread updates ownership. The mixins read the concurrent maps above and in Combat.
    private record Glow(java.util.UUID uuid, int color, boolean enabled) {}
    private static final Map<Integer, LinkedHashMap<LuaScript, Glow>> GLOW_OWNERS = new LinkedHashMap<>();

    static void glow(LuaScript owner, int id, java.util.UUID uuid, boolean enabled) {
        var old = GLOW_OWNERS.get(id);
        if (old != null && !uuid.equals(old.lastEntry().getValue().uuid)) removeGlow(id);
        if (!enabled && !GLOW_OWNERS.containsKey(id)) return;
        var entries = GLOW_OWNERS.computeIfAbsent(id, ignored -> new LinkedHashMap<>());
        var change = new Glow(uuid, -1, enabled);
        entries.putLast(owner, change);
        showGlow(id, change);
    }

    static void glowColor(LuaScript owner, int id, int color) {
        var entries = GLOW_OWNERS.get(id);
        var old = entries == null ? null : entries.get(owner);
        if (old == null || !old.enabled) return;
        var change = new Glow(old.uuid, color, true);
        entries.put(owner, change);
        if (entries.lastEntry().getKey() == owner) showGlow(id, change);
    }

    private static void showGlow(int id, Glow glow) {
        if (glow == null || !glow.enabled) GLOWING.remove(id);
        else GLOWING.put(id, glow.uuid);
        if (glow == null || glow.color < 0) Combat.GLOW_COLORS.remove(id);
        else Combat.GLOW_COLORS.put(id, glow.color & 0xFFFFFF);
    }

    static boolean ownsGlow(LuaScript owner) {
        for (var entries : GLOW_OWNERS.values()) if (entries.containsKey(owner)) return true;
        return false;
    }

    static void finishGlow(LuaScript owner) {
        GLOW_OWNERS.values().removeIf(entries -> {
            LuaScript.preserve(entries, owner);
            if (entries.get(null) != null && !entries.get(null).enabled) entries.remove(null);
            return entries.isEmpty();
        });
    }

    static void releaseGlow(LuaScript owner) {
        GLOW_OWNERS.entrySet().removeIf(entry -> {
            var entries = entry.getValue();
            if (entries.remove(owner) == null) return false;
            showGlow(entry.getKey(), entries.isEmpty() ? null : entries.lastEntry().getValue());
            return entries.isEmpty();
        });
    }

    private static void removeGlow(int id) {
        GLOW_OWNERS.remove(id);
        GLOWING.remove(id);
        Combat.GLOW_COLORS.remove(id);
    }

    private static int targetId = -1;
    private static long targetTick = -1;
    private static boolean targetFound;

    static void forget() {
        targetTick = -1;
        targetFound = false;
        GLOW_OWNERS.clear();
        GLOWING.clear();
        Combat.GLOW_COLORS.clear();
    }

    /** Runtime IDs may be reused as soon as the client stops tracking an entity. */
    static void unloaded(int id) {
        removeGlow(id);
        WorldEdits.ENTITY_HIGHLIGHTS.remove(id);
        Hitboxes.reset(id);
        if (targetFound && targetId == id) {
            targetFound = false;
            targetTick = -1;
        }
    }

    static void register(Map<String, LuaApi.Native> n) {
        // entityDetails(entityId) returns species variants, pose, air, freezing, owners and equipment, or nil if unloaded.
        n.put("entityDetails", (sc, l) -> {
            Entity entity = currentEntity(l);
            return entity == null ? NIL : of(details(entity));
        });
        // entityState(uuid) returns a small snapshot for observing pose, mounts, health, gear and effects, or nil.
        n.put("entityState", (sc, l) -> {
            var uuid = WorldData.uuid(str(l, 1));
            Entity e = mc().level == null ? null : mc().level.getEntity(uuid);
            return e == null || e.isRemoved() ? NIL : of(observed(e));
        });
        // entityAttributes(entityId) returns client-syncable living attributes by registry ID, or nil.
        n.put("entityAttributes", (sc, l) -> {
            Entity entity = currentEntity(l);
            return entity instanceof LivingEntity living ? of(attributes(living)) : NIL;
        });
        n.put("entityTarget", (sc, l) -> {
            Entity e = target();
            return e == null ? NIL : of(ServicesApi.entityMap(e, LuaApi.player()));
        });
        n.put("entityGlow", (sc, l) -> {
            Entity e = ServicesApi.entity(l, 1);
            glow(sc, e.getId(), e.getUUID(), l.toBoolean(2));
            return NONE;
        });
        // entityReset(selectorKind, selector, dataType): kind = id, uuid, type, typename, all; dataType = hitbox, glow, highlight, billboard, all
        n.put("entityReset", (sc, l) -> of((double) reset(sc, str(l, 1), str(l, 2), str(l, 3).toLowerCase(Locale.ROOT))));
    }

    private static Entity currentEntity(party.iroiro.luajava.Lua l) {
        double id = l.toNumber(1);
        if (!l.isNumber(1) || id != (int) id) throw new IllegalArgumentException("Expected an integer entity ID");
        var level = mc().level;
        Entity entity = level == null ? null : level.getEntity((int) id);
        return entity == null || entity.isRemoved() ? null : entity;
    }

    private static Map<String, Object> observed(Entity e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("Id", e.getId());
        out.put("UUID", e.getUUID().toString());
        out.put("Pose", e.getPose().getSerializedName());
        out.put("Alive", e.isAlive());
        if (e.getVehicle() != null) out.put("Vehicle", e.getVehicle().getUUID().toString());
        out.put("Passengers", e.getPassengers().stream().map(p -> p.getUUID().toString()).toList());
        if (e instanceof LivingEntity living) {
            out.put("Health", living.getHealth());
            out.put("Absorption", living.getAbsorptionAmount());
            Map<String, Object> gear = new LinkedHashMap<>(), effects = new LinkedHashMap<>();
            for (var slot : EquipmentSlot.values()) {
                var item = living.getItemBySlot(slot);
                if (!item.isEmpty()) gear.put(slot.getName(), Map.of("Id", BuiltInRegistries.ITEM.getKey(item.getItem()).toString(),
                    "Count", item.getCount(), "Damage", item.getDamageValue(), "ComponentHash", ItemStack.hashItemAndComponents(item)));
            }
            for (var effect : living.getActiveEffects()) effect.getEffect().unwrapKey().ifPresent(key ->
                effects.put(key.identifier().toString(), effect.getAmplifier() + 1));
            out.put("Equipment", gear);
            out.put("Effects", effects);
        }
        return out;
    }

    private static Map<String, Object> variants(Entity entity) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var type : Variants.TYPES) {
            Object value = entity.get(type);
            if (value == null) continue;
            String name = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type).toString();
            if (value instanceof Holder<?> holder)
                holder.unwrapKey().ifPresent(k -> out.put(name, k.identifier().toString()));
            else if (value instanceof net.minecraft.util.StringRepresentable s) out.put(name, s.getSerializedName());
            else if (value instanceof Enum<?> v) out.put(name, v.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static final class Variants {
        static final List<net.minecraft.core.component.DataComponentType<?>> TYPES = List.of(
            DataComponents.VILLAGER_VARIANT, DataComponents.WOLF_VARIANT, DataComponents.WOLF_SOUND_VARIANT,
            DataComponents.WOLF_COLLAR, DataComponents.FOX_VARIANT, DataComponents.SALMON_SIZE,
            DataComponents.PARROT_VARIANT, DataComponents.TROPICAL_FISH_PATTERN, DataComponents.TROPICAL_FISH_BASE_COLOR,
            DataComponents.TROPICAL_FISH_PATTERN_COLOR, DataComponents.MOOSHROOM_VARIANT, DataComponents.RABBIT_VARIANT,
            DataComponents.PIG_VARIANT, DataComponents.PIG_SOUND_VARIANT, DataComponents.COW_VARIANT, DataComponents.COW_SOUND_VARIANT,
            DataComponents.CHICKEN_VARIANT, DataComponents.CHICKEN_SOUND_VARIANT, DataComponents.ZOMBIE_NAUTILUS_VARIANT,
            DataComponents.FROG_VARIANT, DataComponents.HORSE_VARIANT, DataComponents.PAINTING_VARIANT, DataComponents.LLAMA_VARIANT,
            DataComponents.AXOLOTL_VARIANT, DataComponents.CAT_VARIANT, DataComponents.CAT_SOUND_VARIANT,
            DataComponents.CAT_COLLAR, DataComponents.SHEEP_COLOR, DataComponents.SHULKER_COLOR);
    }

    private static Map<String, Object> details(Entity entity) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("UUID", entity.getUUID().toString());
        out.put("Pose", entity.getPose().getSerializedName());
        out.put("Variants", variants(entity));
        out.put("Air", entity.getAirSupply());
        out.put("MaxAir", entity.getMaxAirSupply());
        out.put("FrozenTicks", entity.getTicksFrozen());
        out.put("FreezeThreshold", entity.getTicksRequiredToFreeze());
        out.put("FullyFrozen", entity.isFullyFrozen());
        out.put("InPowderSnow", entity.isInPowderSnow);
        out.put("InWaterOrRain", entity.isInWaterOrRain());
        out.put("Crawling", entity.isVisuallyCrawling());
        out.put("Crouching", entity.isCrouching());
        if (entity instanceof net.minecraft.world.entity.TamableAnimal animal && animal.getOwnerReference() != null)
            out.put("OwnerUUID", animal.getOwnerReference().getUUID().toString());
        if (entity instanceof net.minecraft.world.entity.Leashable leash) {
            Entity holder = leash.getLeashHolder();
            if (holder != null) out.put("LeashHolderUUID", holder.getUUID().toString());
        }
        if (entity instanceof LivingEntity living) {
            putItem(out, "Body", living.getItemBySlot(EquipmentSlot.BODY));
            putItem(out, "Saddle", living.getItemBySlot(EquipmentSlot.SADDLE));
        }
        return out;
    }

    private static Map<String, Object> attributes(LivingEntity entity) {
        var attributes = entity.getAttributes();
        Map<String, Object> out = new LinkedHashMap<>();
        // getInstance creates mutable instances for default values. Only look at instances that exist already.
        var existing = new java.util.HashMap<Holder<Attribute>, AttributeInstance>();
        for (var instance : attributes.getSyncableAttributes()) existing.put(instance.getAttribute(), instance);
        int modifierCount = 0;
        for (var holder : BuiltInRegistries.ATTRIBUTE.asHolderIdMap()) {
            if (!holder.value().isClientSyncable() || !attributes.hasAttribute(holder)) continue;
            var instance = existing.get(holder);
            List<Object> modifiers = new ArrayList<>();
            if (instance != null) for (var modifier : instance.getModifiers()) {
                if (++modifierCount > 2048) throw new IllegalArgumentException("Too many attribute modifiers (limit 2048)");
                modifiers.add(Map.of("Id", modifier.id().toString(), "Amount", modifier.amount(),
                    "Operation", modifier.operation().name()));
            }
            String name = BuiltInRegistries.ATTRIBUTE.getKey(holder.value()).toString();
            out.put(name, Map.of("Base", attributes.getBaseValue(holder),
                "Value", attributes.getValue(holder), "Modifiers", modifiers));
        }
        return out;
    }

    // ------------------------------------------------------------------ target

    static void tick(Minecraft mc) {
        targetTick = -1;
        if (mc.level == null && (!GLOWING.isEmpty() || !Combat.GLOW_COLORS.isEmpty())) forget();
    }

    /** The entity under the crosshair within entity reach and before any block. Items and XP orbs count too. */
    static Entity target() {
        Minecraft mc = mc();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return null;
        long now = mc.level.getGameTime();
        if (now == targetTick) return targetFound ? mc.level.getEntity(targetId) : null;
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
        targetFound = best != null;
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
    static int reset(LuaScript owner, String kind, String sel, String type) {
        Minecraft mc = mc();
        if (mc.level == null) return 0;
        Set<Integer> ids = new java.util.HashSet<>();
        ids.addAll(Hitboxes.SIZES.keySet());
        ids.addAll(Hitboxes.OFFSETS.keySet());
        ids.addAll(Hitboxes.VISIBLE.keySet());
        ids.addAll(GLOWING.keySet());
        ids.addAll(Combat.GLOW_COLORS.keySet());
        ids.addAll(WorldEdits.ENTITY_HIGHLIGHTS.keySet());
        for (Billboards.Tag t : Billboards.TAGS.values()) {
            var target = t.entity == null ? null : t.entity.resolve(mc.level);
            if (target != null) ids.add(target.getId());
        }
        int n = 0;
        for (int id : ids) {
            Entity e = mc.level.getEntity(id);
            if (e == null || !matches(e, kind, sel)) continue;
            boolean all = type.equals("all");
            if (all || type.equals("hitbox")) Hitboxes.reset(owner, id);
            if (all || type.equals("glow")) glow(owner, id, e.getUUID(), false);
            if (all || type.equals("highlight")) WorldEdits.highlight(owner, WorldEdits.ENTITY_HIGHLIGHTS, id, -1);
            if (all || type.equals("billboard")) Billboards.TAGS.values().removeIf(t -> t.entity != null && t.entity.resolve(mc.level) == e);
            n++;
        }
        return n;
    }

    /** "Reset game" for entities. */
    static void resetAll() {
        Hitboxes.resetAll();
        GLOW_OWNERS.clear();
        GLOWING.clear();
        Combat.GLOW_COLORS.clear();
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
