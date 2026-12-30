package dev.luancher.mod;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

/** Game-thread bookkeeping for MultiPlayerGameMode.startPrediction, which closes AFTER send returns. */
final class PacketPredictions {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("Luancher/PacketService");
    private static final Set<Integer> cancelled = new HashSet<>();

    private PacketPredictions() {}

    // ServerGamePacketListenerImpl only acknowledges these three player actions and the two use packets.
    private static boolean dig(ServerboundPlayerActionPacket p) {
        return switch (p.getAction()) {
            case START_DESTROY_BLOCK, ABORT_DESTROY_BLOCK, STOP_DESTROY_BLOCK -> true;
            default -> false;
        };
    }

    private static int sequence(Packet<?> p) {
        if (p instanceof ServerboundPlayerActionPacket a && dig(a)) return a.getSequence();
        if (p instanceof ServerboundUseItemOnPacket use) return use.sequence();
        if (p instanceof ServerboundUseItemPacket use) return use.sequence();
        return 0;
    }

    static void validate(Packet<?> before, Packet<?> after) {
        if (after instanceof ServerboundPlayerActionPacket a && !dig(a)) return;
        if (sequence(after) != sequence(before))
            throw new IllegalArgumentException("The block prediction sequence belongs to the client");
    }

    // The server executes even a repeated number. Its cumulative ACK would only retire the old
    // prediction. Give a replay its own number, never a future user-supplied ACK. A replay inside
    // another prediction has no local changes of its own: use vanilla's unpredicted sequence (0).
    static Packet<?> replay(Packet<?> packet) {
        if (sequence(packet) == 0) return packet;
        var level = Minecraft.getInstance().level;
        if (level == null) throw new IllegalStateException("Cannot replay a block action outside a world");
        int fresh = 0;
        try {
            var handler = Access.handler(level);
            if (!handler.isPredicting()) {
                try (var prediction = handler.startPredicting()) { fresh = prediction.currentSequence(); }
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Cannot obtain a block prediction sequence", e);
        }
        if (packet instanceof ServerboundPlayerActionPacket a)
            return new ServerboundPlayerActionPacket(a.getAction(), a.getPos(), a.getDirection(), fresh);
        if (packet instanceof ServerboundUseItemOnPacket use)
            return new ServerboundUseItemOnPacket(use.hand(), use.hitResult(), fresh);
        var use = (ServerboundUseItemPacket) packet;
        return new ServerboundUseItemPacket(use.hand(), fresh, use.yRot(), use.xRot());
    }

    static void dropped(Packet<?> original, Packet<?> result) {
        int seq = sequence(original);
        if (seq <= 0 || seq == sequence(result)) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        try {
            var handler = Access.handler(level);
            if (handler.isPredicting() && seq == handler.currentSequence()) cancelled.add(seq);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LOG.warn("Cannot inspect cancelled block prediction {}", seq, e);
        }
    }

    static void forget() { cancelled.clear(); }

    // Vanilla endPredictionsUpTo would also undo earlier, still in-flight actions. Only retire entries
    // that still carry the cancelled number. Never move the player back to the original click location.
    static void rollback() {
        if (cancelled.isEmpty()) return;
        try {
            var level = Minecraft.getInstance().level;
            if (level == null) return;
            var handler = Access.handler(level);
            var states = (Long2ObjectOpenHashMap<?>) Access.STATES.get(handler);
            var it = states.long2ObjectEntrySet().fastIterator();
            while (it.hasNext()) {
                var entry = it.next();
                var value = entry.getValue();
                if (!cancelled.contains(Access.SEQUENCE.getInt(value))) continue;
                var pos = BlockPos.of(entry.getLongKey());
                var state = (BlockState) Access.BLOCK.get(value);
                it.remove();
                level.syncBlockState(pos, state, null);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LOG.warn("Cannot roll back cancelled block predictions {}", cancelled, e);
        } finally { forget(); }
    }

    // There is no public per-sequence cancellation in 26.3. Resolve the deobfuscated fields once,
    // only when a script actually drops or replays a predicted action.
    private static final class Access {
        private static final Field HANDLER = field(ClientLevel.class, "blockStatePredictionHandler");
        private static final Field STATES = field(BlockStatePredictionHandler.class, "serverVerifiedStates");
        private static final Class<?> STATE = STATES.getGenericType() instanceof java.lang.reflect.ParameterizedType type
            ? (Class<?>) type.getActualTypeArguments()[0] : Object.class;
        private static final Field SEQUENCE = field(STATE, "sequence");
        private static final Field BLOCK = field(STATE, "blockState");

        private static Field field(Class<?> owner, String name) {
            try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }

        static BlockStatePredictionHandler handler(ClientLevel level) throws IllegalAccessException {
            return (BlockStatePredictionHandler) HANDLER.get(level);
        }
    }
}
