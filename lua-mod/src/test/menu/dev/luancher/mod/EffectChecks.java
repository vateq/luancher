package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.*;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;

final class EffectChecks {
    static void run(Path file) throws Exception {
        var dust = (DustParticleOptions) LocalEffects.options(ParticleTypes.DUST, 0xff0000, -1, 2, null);
        check(dust.getScale() == 2 && dust.getColor().x == 1, "dust color and size");
        var transition = (DustColorTransitionOptions) LocalEffects.options(ParticleTypes.DUST_COLOR_TRANSITION, 255, 0xff0000, 3, null);
        check(transition.getToColor().x == 1 && transition.getFromColor().z == 1, "color transition");
        var state = new BlockState(false);
        var block = (BlockParticleOption) LocalEffects.options(ParticleTypes.FALLING_DUST, -1, -1, 1, state);
        check(block.getState() == state, "block state");
        var colored = (ColorParticleOption) LocalEffects.options(ParticleTypes.FLASH, 0x00ff00, -1, 1, null);
        check(colored.getGreen() == 1 && colored.getAlpha() == 1, "particle alpha");
        check(LocalEffects.options(ParticleTypes.BLOCK, -1, -1, 1, null) == null, "missing block");
        var quad = new SingleQuadParticle();
        check(LocalEffects.apply(quad, 0xff00ff, 2) && quad.quad == 2 && quad.size == .4f && quad.r == 1 && quad.g == 0 && quad.b == 1, "quad");
        var plain = new Particle();
        check(!LocalEffects.apply(plain, 1, 1) && !plain.isAlive(), "unsupported color");
        Files.writeString(file, "");
        var sc = new LuaScript("sound.lua", file, false);
        check(sc.start(), "Lua start");
        var events = LuaScript.class.getDeclaredField("events");
        events.setAccessible(true);
        var queue = (ArrayDeque<?>) events.get(sc);
        var event = SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace("test"));
        var entity = new Entity();
        var sound = new LocalEffects.FollowingSound(event, entity, 1, 1, true);
        int id = LocalEffects.add(new LocalEffects.Effect(sc, sound, null));
        entity.x = 7;
        sound.tick();
        check(sound.isLooping() && sound.getX() == 7, "sound follows target");
        entity.removed = true;
        LocalEffects.tick();
        LocalEffects.tick();
        ended(queue, id, "entity_removed");
        var next = new LocalEffects.FollowingSound(event, new Entity(), 1, 1, false);
        id = LocalEffects.add(new LocalEffects.Effect(sc, next, null));
        Minecraft.getInstance().getSoundManager().stop(next);
        LocalEffects.tick();
        ended(queue, id, "finished");
        var third = new LocalEffects.FollowingSound(event, new Entity(), 1, 1, true);
        id = LocalEffects.add(new LocalEffects.Effect(sc, third, null));
        var n = new HashMap<String, LuaApi.Native>();
        LocalEffects.register(n);
        sc.lua.push(true);
        n.get("soundListen").call(sc, sc.lua);
        sc.lua.pop(1);
        var manager = Minecraft.getInstance().getSoundManager();
        manager.listener.onPlaySound(null, null, 0);
        check(ClientFeature.SOUND_EVENTS.disabled() && !ClientFeature.EFFECTS.disabled(), "sound failure escaped or stopped playback");
        manager.listener.onPlaySound(next, null, 1);
        check(queue.isEmpty(), "disabled listener still active");
        sc.lua.push(false);
        n.get("soundListen").call(sc, sc.lua);
        sc.lua.pop(1);
        check(manager.listener == null, "failed listener retained");
        sc.lua.push((double) id);
        check(n.get("effectRemove").call(sc, sc.lua)[0].equals(true), "remove");
        sc.lua.pop(1);
        ended(queue, id, "removed");
        id = LocalEffects.add(new LocalEffects.Effect(sc, third, null));
        LocalEffects.release(null);
        ended(queue, id, "world_changed");
        sc.kill(null);
        ScriptManager.clear();
        check(!ClientFeature.SOUND_EVENTS.disabled(), "sound listener failed to reset");
        Files.writeString(file, "error('effect failure')");
        var failed = new LuaScript("effect.lua", file, false);
        check(failed.start(), "failed script start");
        var smoke = new Particle();
        var loop = new LocalEffects.FollowingSound(event, new Entity(), 1, 1, true);
        LocalEffects.add(new LocalEffects.Effect(failed, null, smoke));
        LocalEffects.add(new LocalEffects.Effect(failed, loop, null));
        for (int i = 0; i < 10; i++) failed.tick();
        check(failed.status() == LuaScript.Status.ERROR && !smoke.isAlive() &&
            Minecraft.getInstance().getSoundManager().stopped == loop && !LocalEffects.owns(failed), "error cleanup");
        System.out.println("Effects passed: colors, blocks, scale, entity tracking and four sound endings");
    }

    private static void ended(ArrayDeque<?> queue, int id, String reason) {
        check(queue.size() == 1, "expected exactly one event");
        var args = (Object[]) queue.remove();
        check(args[0].equals("localsoundend") && args[1].equals(id) && args[2].equals(reason), reason);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
