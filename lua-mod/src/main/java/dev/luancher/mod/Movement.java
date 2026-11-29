package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Speed and fly modes from PlayerService.SetSpeedMode / SetFlyMode. Everything is client-side movement
 * prediction; servers with an anti-cheat may pull you back.
 *
 * Speed modes: Attribute (movement speed attribute), Velocity (sets horizontal velocity while you walk),
 * CFrame (moves your position a bit further every tick), Effect (fake Speed effect), Strafe (full control in the air).
 * Fly modes: Creative (creative-style flying), Velocity (velocity from WASD, jump and sneak), CFrame (position steps,
 * no velocity), Glide (slow falling), Jetpack (jump pushes you up).
 */
final class Movement {
    private Movement() {}

    static String speedMode = "";
    static double speedValue = 1;
    static LuaScript speedOwner;
    static String flyMode = "";
    static double flyValue = 1;
    static LuaScript flyOwner;
    private static boolean effectApplied;

    private static final double WALK = 0.2873;

    static void setSpeed(LuaScript owner, String mode, double value) {
        clearSpeed();
        speedMode = mode.toLowerCase(java.util.Locale.ROOT);
        speedValue = value;
        speedOwner = owner;
        if (speedMode.equals("attribute")) PlayerMods.set(owner, "speed", value);
    }

    static void clearSpeed() {
        if (speedMode.equals("attribute")) PlayerMods.clear("speed");
        if (effectApplied) {
            LocalPlayer p = Minecraft.getInstance().player;
            if (p != null) p.removeEffect(speedEffect());
            effectApplied = false;
        }
        speedMode = "";
        speedOwner = null;
    }

    static void setFly(LuaScript owner, String mode, double value) {
        clearFly();
        flyMode = mode.toLowerCase(java.util.Locale.ROOT);
        flyValue = value;
        flyOwner = owner;
        if (flyMode.equals("creative")) {
            PlayerMods.set(owner, "fly", 1);
            PlayerMods.set(owner, "flySpeed", value);
        }
    }

    static void clearFly() {
        if (flyMode.equals("creative")) {
            PlayerMods.clear("fly");
            PlayerMods.clear("flySpeed");
        }
        flyMode = "";
        flyOwner = null;
    }

    static void releaseOwnedBy(LuaScript s) {
        if (s == null || speedOwner == s) clearSpeed();
        if (s == null || flyOwner == s) clearFly();
    }

    private static Holder<MobEffect> speedEffect() {
        return BuiltInRegistries.MOB_EFFECT.get(Identifier.withDefaultNamespace("speed")).orElseThrow();
    }

    /** Horizontal direction of the movement keys in world space (length 0 or 1). */
    private static Vec3 inputDir(LocalPlayer p) {
        Vec2 mv = p.input.getMoveVector();
        double strafe = mv.x, forward = mv.y;
        double len = Math.sqrt(strafe * strafe + forward * forward);
        if (len < 1e-4) return Vec3.ZERO;
        strafe /= len;
        forward /= len;
        double yaw = Math.toRadians(p.getYRot());
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        return new Vec3(strafe * cos - forward * sin, 0, forward * cos + strafe * sin);
    }

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) {
            speedMode = "";
            flyMode = "";
            effectApplied = false;
            return;
        }
        boolean flying = !flyMode.isEmpty() && !flyMode.equals("creative");
        if (!speedMode.isEmpty() && !flying) speedTick(p);
        if (!flyMode.isEmpty()) flyTick(p);
    }

    private static void speedTick(LocalPlayer p) {
        Vec3 dir = inputDir(p);
        Vec3 v = p.getDeltaMovement();
        switch (speedMode) {
            case "velocity" -> {
                if (dir != Vec3.ZERO) p.setDeltaMovement(dir.x * WALK * speedValue, v.y, dir.z * WALK * speedValue);
            }
            case "cframe" -> {
                if (dir != Vec3.ZERO && !p.horizontalCollision) {
                    double step = 0.1 * (speedValue - 1);
                    p.setPos(p.getX() + dir.x * step, p.getY(), p.getZ() + dir.z * step);
                }
            }
            case "effect" -> {
                MobEffectInstance cur = p.getEffect(speedEffect());
                int amp = Math.max(0, (int) Math.round(speedValue) - 1);
                if (cur == null || cur.getDuration() < 40 || cur.getAmplifier() != amp) {
                    p.addEffect(new MobEffectInstance(speedEffect(), 200, amp, false, false, true));
                    effectApplied = true;
                }
            }
            case "strafe" -> {
                if (dir != Vec3.ZERO) {
                    double speed = Math.max(Math.sqrt(v.x * v.x + v.z * v.z), p.onGround() ? 0 : WALK * speedValue * 0.9);
                    if (p.onGround()) speed = Math.max(speed, WALK * speedValue * 0.75);
                    p.setDeltaMovement(dir.x * speed, v.y, dir.z * speed);
                } else if (!p.onGround()) {
                    p.setDeltaMovement(v.x * 0.9, v.y, v.z * 0.9);
                }
            }
            default -> { }
        }
    }

    private static void flyTick(LocalPlayer p) {
        Vec3 dir = inputDir(p);
        boolean up = p.input.keyPresses.jump(), down = p.input.keyPresses.shift();
        double vy = up ? 1 : down ? -1 : 0;
        Vec3 v = p.getDeltaMovement();
        switch (flyMode) {
            case "velocity" -> {
                double s = 0.5 * flyValue;
                p.setDeltaMovement(dir.x * s, vy * s, dir.z * s);
                p.resetFallDistance();
            }
            case "cframe" -> {
                double s = 0.5 * flyValue;
                p.setDeltaMovement(0, 0, 0);
                if (dir != Vec3.ZERO || vy != 0) p.setPos(p.getX() + dir.x * s, p.getY() + vy * s, p.getZ() + dir.z * s);
                p.resetFallDistance();
            }
            case "glide" -> {
                double fall = -0.05 * flyValue;
                if (v.y < fall && !p.onGround()) p.setDeltaMovement(v.x, fall, v.z);
                p.resetFallDistance();
            }
            case "jetpack" -> {
                if (up) p.setDeltaMovement(v.x, Math.min(0.6 * flyValue, v.y + 0.12 * flyValue), v.z);
                if (up) p.resetFallDistance();
            }
            default -> { }
        }
    }
}
