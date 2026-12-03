package dev.luancher.mod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static dev.luancher.mod.LuaApi.mc;

/** More fields for entity, item and block objects. Every field is read on its own: one failing field never hides the rest. */
final class MoreData {
    private MoreData() {}

    private static void put(Map<String, Object> m, String key, Supplier<Object> value) {
        try {
            Object v = value.get();
            if (v != null) m.put(key, v);
        } catch (Throwable ignored) {}
    }

    private static Double attr(LivingEntity le, Holder<Attribute> a) {
        return le.getAttributes().hasAttribute(a) ? le.getAttributeValue(a) : null;
    }

    // ------------------------------------------------------------------ entities

    static void entity(Entity e, Map<String, Object> m) {
        var p = mc().player;
        put(m, "Speed", () -> e.getDeltaMovement().horizontalDistance() * 20.0);
        put(m, "IsLocalPlayer", () -> p != null && e.getId() == p.getId());
        put(m, "Riding", e::isPassenger);
        put(m, "Hostile", () -> e instanceof net.minecraft.world.entity.monster.Enemy);
        if (p != null && e != p) {
            put(m, "HorizontalDistance", () -> Math.sqrt(Math.pow(e.getX() - p.getX(), 2) + Math.pow(e.getZ() - p.getZ(), 2)));
            put(m, "CanSee", () -> p.hasLineOfSight(e));
        }
        if (e instanceof LivingEntity le) {
            put(m, "HealthPercent", () -> le.getMaxHealth() <= 0 ? 0.0 : (double) (le.getHealth() / le.getMaxHealth() * 100f));
            put(m, "FallFlying", le::isFallFlying);
            put(m, "Sleeping", le::isSleeping);
            put(m, "Climbing", le::onClimbable);
            Map<String, Object> at = new LinkedHashMap<>();
            put(at, "MaxHealth", () -> attr(le, Attributes.MAX_HEALTH));
            put(at, "MovementSpeed", () -> attr(le, Attributes.MOVEMENT_SPEED));
            put(at, "AttackDamage", () -> attr(le, Attributes.ATTACK_DAMAGE));
            put(at, "AttackSpeed", () -> attr(le, Attributes.ATTACK_SPEED));
            put(at, "Armor", () -> attr(le, Attributes.ARMOR));
            put(at, "ArmorToughness", () -> attr(le, Attributes.ARMOR_TOUGHNESS));
            put(at, "KnockbackResistance", () -> attr(le, Attributes.KNOCKBACK_RESISTANCE));
            put(at, "Scale", () -> attr(le, Attributes.SCALE));
            put(at, "StepHeight", () -> attr(le, Attributes.STEP_HEIGHT));
            put(at, "JumpStrength", () -> attr(le, Attributes.JUMP_STRENGTH));
            put(at, "Gravity", () -> attr(le, Attributes.GRAVITY));
            put(at, "BlockReach", () -> attr(le, Attributes.BLOCK_INTERACTION_RANGE));
            put(at, "EntityReach", () -> attr(le, Attributes.ENTITY_INTERACTION_RANGE));
            m.put("Attributes", at);
        }
        if (e instanceof Mob mob) {
            put(m, "Aggressive", mob::isAggressive);
            put(m, "Leashed", mob::isLeashed);
            put(m, "Persistent", mob::isPersistenceRequired);
        }
        if (e instanceof net.minecraft.world.entity.TamableAnimal t) {
            put(m, "Tamed", t::isTame);
            put(m, "Sitting", t::isOrderedToSit);
            put(m, "OwnedByMe", () -> p != null && t.isOwnedBy(p));
        }
        if (e instanceof Player pl) {
            var info = mc().getConnection() == null ? null : mc().getConnection().getPlayerInfo(pl.getUUID());
            if (info != null) {
                put(m, "Ping", info::getLatency);
                put(m, "TabName", () -> info.getTabListDisplayName() == null ? pl.getName().getString() : info.getTabListDisplayName().getString());
                put(m, "SkinModel", () -> info.getSkin().model().name().toLowerCase());
            }
            put(m, "IsFriend", () -> p != null && pl != p && p.getTeam() != null && p.getTeam().isAlliedTo(pl.getTeam()));
            put(m, "HeldSlot", () -> pl.getInventory().getSelectedSlot() + 1);
        }
        if (e instanceof Projectile pr) {
            put(m, "OwnerId", () -> pr.getOwner() == null ? null : (double) pr.getOwner().getId());
            put(m, "OwnerName", () -> pr.getOwner() == null ? null : pr.getOwner().getName().getString());
            put(m, "MyProjectile", () -> p != null && pr.getOwner() == p);
        }
        if (e instanceof net.minecraft.world.entity.item.ItemEntity ie) {
            put(m, "PickupDelay", () -> ie.hasPickUpDelay());
        }
    }

    // ------------------------------------------------------------------ items

    static Map<String, Object> shortItem(ItemStack s) { return EntityData.itemData(s); }

    static void item(ItemStack s, Map<String, Object> m) {
        put(m, "DurabilityPercent", () -> s.isDamageableItem() ? (double) (s.getMaxDamage() - s.getDamageValue()) * 100.0 / s.getMaxDamage() : null);
        put(m, "Unbreakable", () -> s.has(DataComponents.UNBREAKABLE));
        put(m, "Glint", s::hasFoil);
        put(m, "Enchantable", s::isEnchantable);
        put(m, "RepairCost", () -> s.getOrDefault(DataComponents.REPAIR_COST, 0));
        put(m, "IsBlock", () -> s.getItem() instanceof BlockItem);
        put(m, "BlockId", () -> s.getItem() instanceof BlockItem bi ? BuiltInRegistries.BLOCK.getKey(bi.getBlock()).toString() : null);
        put(m, "CustomData", () -> {
            var cd = s.get(DataComponents.CUSTOM_DATA);
            return cd == null ? null : cd.copyTag().toString();
        });
        // armour: slot, armor points and toughness it gives when worn
        var eq = s.get(DataComponents.EQUIPPABLE);
        if (eq != null) {
            EquipmentSlot slot = eq.slot();
            put(m, "EquipSlot", () -> switch (slot) {
                case HEAD -> "Head"; case CHEST -> "Chest"; case LEGS -> "Legs"; case FEET -> "Feet";
                case OFFHAND -> "OffHand"; case MAINHAND -> "MainHand"; default -> slot.getName();
            });
            ItemAttributeModifiers mods = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            put(m, "ArmorValue", () -> mods.compute(Attributes.ARMOR, 0.0, slot));
            put(m, "ArmorToughness", () -> mods.compute(Attributes.ARMOR_TOUGHNESS, 0.0, slot));
        }
        // potions, tipped arrows, suspicious stew
        put(m, "Effects", () -> {
            var pc = s.get(DataComponents.POTION_CONTENTS);
            if (pc == null) return null;
            List<Object> out = new ArrayList<>();
            for (var fx : pc.getAllEffects()) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("Id", fx.getEffect().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                f.put("Level", fx.getAmplifier() + 1);
                f.put("Duration", fx.isInfiniteDuration() ? -1.0 : fx.getDuration() / 20.0);
                out.add(f);
            }
            return out;
        });
        // shulker boxes and bundles: what is inside
        put(m, "Contents", () -> {
            List<Object> out = new ArrayList<>();
            var cont = s.get(DataComponents.CONTAINER);
            if (cont != null) cont.nonEmptyItemCopyStream().forEach(it -> out.add(shortItem(it)));
            var bundle = s.get(DataComponents.BUNDLE_CONTENTS);
            if (bundle != null) bundle.itemCopies().forEach(it -> out.add(shortItem(it)));
            return cont == null && bundle == null ? null : out;
        });
        var p = mc().player;
        if (p != null) put(m, "Cooldown", () -> (double) p.getCooldowns().getCooldownPercent(s, 0f));
    }

    // ------------------------------------------------------------------ blocks

    static void block(BlockPos bp, BlockState st, Map<String, Object> m) {
        var level = mc().level;
        if (level == null) return;
        put(m, "Biome", () -> level.getBiome(bp).unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
        put(m, "SkyLight", () -> level.getBrightness(LightLayer.SKY, bp.above()));
        put(m, "BlockLight", () -> level.getBrightness(LightLayer.BLOCK, bp.above()));
        put(m, "CanSeeSky", () -> level.canSeeSky(bp.above()));
        put(m, "RedstonePower", () -> level.getBestNeighborSignal(bp));
        put(m, "Powered", () -> level.hasNeighborSignal(bp));
        put(m, "Exposed", () -> {
            for (Direction d : Direction.values()) {
                BlockState n = level.getBlockState(bp.relative(d));
                if (!n.isSolidRender()) return true;
            }
            return false;
        });
        put(m, "Item", () -> {
            var it = st.getBlock().asItem();
            return it == net.minecraft.world.item.Items.AIR ? null : BuiltInRegistries.ITEM.getKey(it).toString();
        });
        var p = mc().player;
        if (p != null) put(m, "DropsWithHeldItem", () -> !st.requiresCorrectToolForDrops() || p.hasCorrectToolForDrops(st));
        put(m, "SignText", () -> {
            if (!(level.getBlockEntity(bp) instanceof SignBlockEntity sign)) return null;
            Map<String, Object> t = new LinkedHashMap<>();
            List<Object> front = new ArrayList<>(), back = new ArrayList<>();
            for (var c : sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT).getMessages(false)) front.add(c.getString());
            for (var c : sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.BACK).getMessages(false)) back.add(c.getString());
            t.put("Front", front);
            t.put("Back", back);
            return t;
        });
        put(m, "BlockEntity", () -> {
            var be = level.getBlockEntity(bp);
            return be == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()).toString();
        });
    }
}
