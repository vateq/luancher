package dev.luancher.mod;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.BundleDelimiterPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import party.iroiro.luajava.lua51.Lua51;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Executors;

import static dev.luancher.mod.PacketChecks.*;

/** Seeded Lua-compatible field fixtures. Runs last because some codecs need a live registry. */
final class PacketFuzz {
    private final Random random = new Random(0x263515L);

    private Object sample(Class<?> type, int depth) {
        if (type == boolean.class) return random.nextBoolean();
        if (type == double.class || type == float.class) return (random.nextInt(64) - 32) / 4.0;
        if (type.isPrimitive()) return random.nextInt(8);
        if (type == String.class) return "test" + random.nextInt(100);
        if (type == UUID.class) return new UUID(random.nextLong(), random.nextLong()).toString();
        if (type == Optional.class || type == OptionalInt.class) return Map.of("Present", false);
        if (type == BitSet.class || type.isArray() || Collection.class.isAssignableFrom(type)
                || type == Iterable.class || Map.class.isAssignableFrom(type)) return List.of();
        if (type.isEnum()) {
            var names = Arrays.stream(type.getDeclaredFields()).filter(Field::isEnumConstant).map(Field::getName).toList();
            return names.isEmpty() ? null : names.get(random.nextInt(names.size()));
        }
        return switch (type.getSimpleName()) {
            case "BlockPos", "Vec3", "Vec3i", "SectionPos" -> Map.of("X", random.nextInt(30), "Y", 64, "Z", -random.nextInt(30));
            case "PositionAndRotation" -> Map.of("position", Map.of("X", 0, "Y", 64, "Z", 1), "xRot", 2, "yRot", 3);
            case "PositionPath" -> Map.of("endPosition", Map.of("X", 0, "Y", 64, "Z", 1));
            case "BlockHitResult" -> Map.of("location", Map.of("X", 0.5, "Y", 64, "Z", 0.5),
                "blockPos", Map.of("X", 0, "Y", 63, "Z", 0), "direction", "UP");
            case "VecDelta" -> Map.of("xa", random.nextInt(300), "ya", 0, "za", -2);
            case "Identifier" -> "minecraft:test";
            case "ResourceKey" -> "minecraft:dimension|minecraft:overworld";
            case "Instant" -> "2026-01-01T00:00:00Z";
            case "Component" -> "Hello " + random.nextInt(50);
            case "ItemStack" -> "empty";
            case "EntityType" -> "pig";
            case "BlockEntityType" -> "chest";
            case "Block" -> "stone";
            case "MenuType" -> "generic_9x1";
            case "BlockState" -> random.nextBoolean() ? "stone" : "oak_log[axis=x]";
            case "Tag", "CompoundTag" -> Map.of("Snbt", "{test:1b}");
            default -> type.isRecord() && depth < 4 ? fields(type, depth + 1) : null;
        };
    }

    private Map<String, Object> fields(Class<?> type, int depth) {
        var result = new LinkedHashMap<String, Object>();
        for (var field : PacketSpy.allFields(type)) {
            Object value = field.getName().equals("lines") && type.getSimpleName().equals("ServerboundSignUpdatePacket")
                ? List.of("test", "", "", "") : sample(field.getType(), depth);
            if (field.getName().equals("fullSignature")) value = null;
            if (value != null) result.put(field.getName(), value);
        }
        return result;
    }

    // A reference carries the actual registry key, without building a world or dereferencing its value.
    private static <T> ResourceKey<T> key(String registry, String id) {
        return ResourceKey.create(ResourceKey.createRegistryKey(Identifier.parse(registry)), Identifier.parse(id));
    }

    private static <T> Holder<T> reference(String registry, String id) {
        return Holder.Reference.createStandAlone(new HolderOwner<>() {}, key(registry, id));
    }

    private java.security.PublicKey testKey;

    // Some native field types are readable on captured packets but not constructible from Lua.
    private Packet<?> nativeSample(Class<?> type, Map<String, Object> values) throws java.security.NoSuchAlgorithmException {
        var nativeFields = new LinkedHashMap<>(values);
        switch (type.getSimpleName()) {
            case "ClientboundExplodePacket" -> {
                return new net.minecraft.network.protocol.game.ClientboundExplodePacket(
                    net.minecraft.world.phys.Vec3.ZERO, 1, random.nextInt(8), Optional.empty(),
                    net.minecraft.core.particles.ParticleTypes.EXPLOSION, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                    net.minecraft.util.random.WeightedList.of(), false);
            }
            case "ClientboundLoginPacket", "ClientboundRespawnPacket" -> {
                ResourceKey<net.minecraft.world.level.Level> dimension = key("dimension", "overworld");
                var spawn = new net.minecraft.network.protocol.game.CommonPlayerSpawnInfo(reference("dimension_type", "overworld"),
                    dimension, random.nextLong(), net.minecraft.world.level.GameType.SURVIVAL, Optional.empty(),
                    false, false, Optional.empty(), 0, 64);
                if (type.getSimpleName().equals("ClientboundRespawnPacket"))
                    return new net.minecraft.network.protocol.game.ClientboundRespawnPacket(spawn, (byte) random.nextInt(4));
                return new net.minecraft.network.protocol.game.ClientboundLoginPacket(random.nextInt(8), false,
                    java.util.Set.of(dimension), 1, 8, 8, false, false, false, spawn, false, false);
            }
            case "ClientboundShowDialogPacket" -> {
                return new net.minecraft.network.protocol.common.ClientboundShowDialogPacket(reference("dialog", "test"));
            }
            case "ClientboundRemoveMobEffectPacket" -> {
                return new net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket(random.nextInt(8),
                    reference("mob_effect", "speed"));
            }
            case "ClientboundDamageEventPacket" -> {
                return new net.minecraft.network.protocol.game.ClientboundDamageEventPacket(random.nextInt(8),
                    reference("damage_type", "generic"), -1, -1, Optional.empty());
            }
            case "ClientboundDisguisedChatPacket", "ClientboundPlayerChatPacket" -> {
                var binding = new net.minecraft.network.chat.ChatType.Bound(reference("chat_type", "chat"),
                    Component.literal("test"), Optional.empty());
                var text = "sample" + random.nextInt(8);
                if (type.getSimpleName().equals("ClientboundDisguisedChatPacket"))
                    return new net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket(Component.literal(text), binding);
                var body = new net.minecraft.network.chat.SignedMessageBody.Packed(text, java.time.Instant.EPOCH, 0,
                    net.minecraft.network.chat.LastSeenMessages.Packed.EMPTY);
                return new net.minecraft.network.protocol.game.ClientboundPlayerChatPacket(0, new UUID(0, 1), 0,
                    Optional.empty(), body, Optional.empty(), net.minecraft.network.chat.FilterMask.PASS_THROUGH, binding);
            }
            case "ServerboundChatSessionUpdatePacket" -> {
                if (testKey == null) testKey = java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
                var key = new net.minecraft.world.entity.player.ProfilePublicKey.Data(java.time.Instant.EPOCH, testKey, new byte[0]);
                var session = new net.minecraft.network.chat.RemoteChatSession.Data(new UUID(random.nextLong(), random.nextLong()), key);
                return new net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket(session);
            }
            case "ClientboundTrackedWaypointPacket" -> {
                return net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket.removeWaypoint(
                    new UUID(random.nextLong(), random.nextLong()));
            }
            case "ClientboundPlaceGhostRecipePacket" -> {
                var empty = net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE;
                var recipe = new net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay(List.of(empty), empty, empty);
                return new net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket(random.nextInt(8), recipe);
            }
            case "ClientboundDebugEntityValuePacket", "ClientboundDebugBlockValuePacket",
                 "ClientboundDebugChunkValuePacket", "ClientboundDebugEventPacket" -> {
                var debug = new net.minecraft.util.debug.DebugSubscription<>(net.minecraft.network.codec.ByteBufCodecs.VAR_INT);
                if (type.getSimpleName().equals("ClientboundDebugEventPacket"))
                    nativeFields.put("event", debug.packEvent(random.nextInt(8)));
                else nativeFields.put("update", debug.packUpdate(random.nextInt(8)));
            }
            case "ClientboundUpdateMobEffectPacket" -> {
                var effect = new net.minecraft.world.effect.MobEffectInstance(reference("mob_effect", "speed"), 100);
                return new net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket(random.nextInt(8), effect, false);
            }
            case "ClientboundLevelChunkWithLightPacket" -> {
                var data = net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData.class;
                var light = net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData.class;
                return new net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket(
                    random.nextInt(8), 0, PacketSpy.rebuild(null, data, fields(data, 0)),
                    PacketSpy.rebuild(null, light, fields(light, 0)));
            }
            case "ClientboundSoundEntityPacket", "ClientboundSoundPacket" -> {
                var sound = net.minecraft.sounds.SoundEvent.createVariableRangeEvent(Identifier.parse("test:sample"));
                if (type.getSimpleName().equals("ClientboundSoundEntityPacket")) {
                    // The public constructor requires a live entity. Decode a direct sound and entity id instead.
                    var bytes = io.netty.buffer.Unpooled.buffer();
                    try {
                        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(bytes, net.minecraft.core.RegistryAccess.EMPTY);
                        net.minecraft.sounds.SoundEvent.STREAM_CODEC.encode(buf, Holder.direct(sound));
                        buf.writeVarInt(net.minecraft.sounds.SoundSource.MASTER.ordinal()).writeVarInt(random.nextInt(8));
                        buf.writeFloat(1).writeFloat(1).writeLong(random.nextLong());
                        return net.minecraft.network.protocol.game.ClientboundSoundEntityPacket.STREAM_CODEC.decode(buf);
                    } finally { bytes.release(); }
                }
                return new net.minecraft.network.protocol.game.ClientboundSoundPacket(Holder.direct(sound),
                    net.minecraft.sounds.SoundSource.MASTER, 1, 2, 3, 1, 1, random.nextLong());
            }
            case "ClientboundLevelParticlesPacket" -> {
                return new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(
                    net.minecraft.core.particles.ParticleTypes.FLAME, false, false, 1, 2, 3, 0, 0, 0, 1, random.nextInt(8));
            }
            case "ClientboundBossEventPacket" -> {
                return net.minecraft.network.protocol.game.ClientboundBossEventPacket.createRemovePacket(
                    new UUID(random.nextLong(), random.nextLong()));
            }
            case "ClientboundCustomPayloadPacket", "ServerboundCustomPayloadPacket" ->
                nativeFields.put("payload", new net.minecraft.network.protocol.common.custom.BrandPayload("test"));
            case "ClientboundCustomQueryPacket" -> nativeFields.put("payload",
                new net.minecraft.network.protocol.login.custom.DiscardedQueryPayload(Identifier.parse("test:sample")));
            case "ClientboundGameEventPacket" -> nativeFields.put("event",
                net.minecraft.network.protocol.game.ClientboundGameEventPacket.NO_RESPAWN_BLOCK_AVAILABLE);
            case "ClientboundRecipeBookSettingsPacket" -> nativeFields.put("bookSettings", new net.minecraft.stats.RecipeBookSettings());
            case "ClientboundAwardStatsPacket" -> nativeFields.put("stats", new it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap<>());
            case "ServerboundContainerClickPacket" -> {
                return new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(1, random.nextInt(8),
                    (short) 4, (byte) 0, net.minecraft.world.inventory.ContainerInput.PICKUP,
                    new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), net.minecraft.network.HashedStack.EMPTY);
            }
            case "ClientboundMerchantOffersPacket" -> {
                return new net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket(random.nextInt(8),
                    new net.minecraft.world.item.trading.MerchantOffers(), 1, 0, true, false);
            }
            case "ClientboundLoginFinishedPacket" -> {
                var id = new UUID(random.nextLong(), random.nextLong());
                return new net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket(
                    new com.mojang.authlib.GameProfile(id, "sample"), id);
            }
            default -> { return null; }
        }
        return PacketSpy.rebuild(null, type, nativeFields);
    }

    // Only the transport is replaced for Resend. The real endpoint must also reject the replay offline.
    private static void luaChecks(Lua51 lua, Packet<?> packet, Map<String, Object> values) {
        long id = PacketSpy.keep(packet, packet.type().flow() == PacketFlow.SERVERBOUND, owner, 0, 0);
        lua.push(id);
        lua.setGlobal("fixture");
        LuaApi.pushValue(lua, values);
        lua.setGlobal("sample");
        lua.run("""
            dispatch("tick")
            local p = ps.GetInfo(fixture)
            local read = ps.GetFields(p)
            assert(type(read) == "table" and type(ps.GetFields(p,true)) == "table")
            local copy = ps.Modify(p)
            assert(copy.Id ~= p.Id and copy.Class == p.Class and copy.Direction == p.Direction)
            if sample then
              local made = ps.Create(p.Class, sample, p.Direction)
              assert(made.Class == p.Class and made.Direction == p.Direction)
            end
            for key, v in pairs(read) do
              local value = ps.GetField(p, key)
              -- GetFields shares a budget across siblings. GetField starts a fresh view at the selected key.
              local cloned = ps.GetField(copy, key)
              assert(type(value) == type(cloned), p.Class.."."..key)
              if type(value) ~= "table" then assert(value == cloned, p.Class.."."..key) end
              if type(v) ~= "table" and v ~= "<truncated>" then assert(v == value, p.Class.."."..key) end
            end
            local changes = sample or {}
            local key, original
            for name, f in pairs(ps.GetFieldSchema(p.Class, p.Direction)) do
              if (f.Type == "int" or f.Type == "long" or f.Type == "float") and type(read[name]) == "number" then
                key, original = name, read[name]
                changes = {[key] = original + 1}
                break
              end
            end
            -- Movement variants share inherited fields. Only the ground flag is sent by every variant.
            if p.Class:find("ServerboundMovePlayerPacket", 1, true) then
              key, original = nil, read.onGround
              changes = {onGround = not original}
            end
            local edited = ps.Modify(copy, changes)
            if type(original) == "boolean" then
              assert(ps.GetField(edited, "onGround") ~= original and ps.GetField(p, "onGround") == original)
            end
            if key then
              assert(ps.GetField(edited, key) == original + 1 and ps.GetField(p, key) == original, p.Class.."."..key)
            end
            assert(edited.Id ~= copy.Id and edited.Class == p.Class)
            assert(not pcall(ps.Modify, p, {missingFieldForTest = 1}))
            ps.Resend(edited)
            assert(lastReplay == edited.Id)
            local ok, err = bridge.spySend(edited.Id)
            assert(not ok and (err:find("play packet") or err:find("Not connected to a server", 1, true)), tostring(err))
            """);
    }

    private static Packet<?> route(Packet<?> packet, boolean out) {
        return out ? PacketHooks.onOutgoing(packet) : PacketHooks.onIncoming(packet, null);
    }

    @SuppressWarnings("unchecked")
    void run(Lua51 lua) throws Exception {
        var f = Class.forName(PacketSpy.class.getName() + "$Catalog").getDeclaredField("PACKETS");
        f.setAccessible(true);
        var catalog = (Map<Class<?>, PacketType<?>>) f.get(null);
        check(catalog.size() == 235, "26.3 packet catalog changed");
        List<Class<?>> classes = new ArrayList<>(catalog.keySet());
        Collections.shuffle(classes, random);
        List<Packet<? super ClientGamePacketListener>> children = new ArrayList<>();
        int count = 0, cases = 0, codecs = 0;
        lua.run("ps.ClearCapture();ps.StartCapture()");
        try (var thread = Executors.newSingleThreadExecutor()) {
            Map<String, List<String>> unavailable = new LinkedHashMap<>();
            for (var type : classes) {
                boolean built = false;
                String reason = "";
                for (int attempt = 0; attempt < 3; attempt++) {
                    var values = fields(type, 0);
                    Packet<?> packet;
                    try {
                        Packet<?> nativePacket = nativeSample(type, values);
                        packet = nativePacket != null ? nativePacket : PacketSpy.rebuild(null, type, values);
                        if (nativePacket != null) values = null;
                    } catch (IllegalArgumentException | LinkageError e) {
                        reason = e.toString();
                        continue;
                    }
                    built = true;
                    cases++;
                    String name = PacketHooks.name(packet);
                    boolean out = packet.type().flow() == PacketFlow.SERVERBOUND;
                    check(packet.type().equals(catalog.get(type)), "wrong packet type " + type);
                    try {
                        check(thread.submit(() -> route(packet, out)).get() == packet, "observation changed " + name);
                        lua.push(PacketSpy.className(type));
                        lua.setGlobal("expectedClass");
                        lua.run("local p=ps.GetPackets{limit=1}[1];assert(p and p.Class==expectedClass and not p.Blocked,expectedClass)");
                        PacketHooks.rule(owner, out, name, true);
                        try {
                            check(thread.submit(() -> route(packet, out)).get() == null, "failed to block " + name);
                            lua.run("local p=ps.GetPackets{limit=1}[1];assert(p.Class==expectedClass and p.Blocked and p.Reason=='Block')");
                        } finally {
                            PacketHooks.rule(owner, out, name, false);
                        }
                        luaChecks(lua, packet, values);
                        try {
                            if (PacketSpy.validateEdit(packet) >= 0) {
                                lua.run("assert(ps.GetEncodedSize(lastReplay) >= 0)");
                                codecs++;
                            }
                        } catch (RuntimeException | LinkageError e) {
                            if (!(e instanceof LinkageError) && !(e instanceof IllegalStateException
                                    && e.getMessage().contains("No active registry"))) throw e;
                        }
                        if (!out && PacketHookApi.canHook(packet, name) && !(packet instanceof ClientboundBundlePacket)
                                && !(packet instanceof BundleDelimiterPacket<?>) && type.getPackageName().endsWith(".game"))
                            children.add((Packet<? super ClientGamePacketListener>) packet);
                    } catch (Throwable ex) {
                        throw new AssertionError("packet " + type.getSimpleName() + " case " + attempt, ex);
                    }
                }
                if (built) count++;
                else {
                    check(reason.contains("Missing ") || reason.contains("NoClassDefFoundError")
                        || reason.contains("ExceptionInInitializerError"), "unexpected failure for " + type + ": " + reason);
                    String dependency = reason.contains("Missing ") ? reason.substring(reason.indexOf("Missing "))
                        : reason.replace("java.lang.NoClassDefFoundError: Could not initialize class ", "");
                    unavailable.computeIfAbsent(dependency, key -> new ArrayList<>()).add(PacketSpy.className(type));
                }
            }
            unavailable.forEach((why, names) -> System.out.println("Unavailable offline (" + why + "): " + names));
            Collections.shuffle(children, random);
            for (int start = 0; start < children.size();) {
                int end = Math.min(children.size(), start + 1 + random.nextInt(12));
                var group = children.subList(start, end);
                var bundle = new ClientboundBundlePacket(group);
                check(thread.submit(() -> route(bundle, false)).get() == bundle, "bundle observation");
                var wrapped = (ClientboundBundlePacket) PacketHooks.handleIncoming(bundle, 0, 0);
                int i = 0;
                for (var item : wrapped.subPackets()) {
                    var child = (PacketHookApi.Incoming) item;
                    check(child.packet() == group.get(i++) && child.index() == i && child.parent() > 0, "bundle order");
                    check(PacketHooks.handleIncoming(child.packet(), child.parent(), i) == child.packet(), "bundle child");
                }
                check(i == group.size(), "incomplete bundle");
                start = end;
            }
        } finally {
            PacketHooks.releaseListeners(owner);
            PacketSpy.releaseOwnedBy(owner);
            PacketSpy.clear();
        }
        check(count == catalog.size() && children.size() >= 300 && codecs >= 525 && cases == count * 3, "fixture coverage");
        System.out.printf("PASS random packet fixtures %d/%d classes, %d cases, %d codec writes, %d bundled children%n",
            count, catalog.size(), cases, codecs, children.size());
    }
}
