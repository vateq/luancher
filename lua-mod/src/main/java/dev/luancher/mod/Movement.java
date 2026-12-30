package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Speed and fly modes from PlayerService.SetSpeedMode / SetFlyMode. Everything is client-side movement
 * prediction. Server permissions, collision and movement checks still apply.
 *
 * Speed modes: Attribute (movement speed attribute), Velocity (sets horizontal velocity while you walk),
 * CFrame (moves your position a bit further every tick), Effect (local Speed effect), Strafe (full control in the air).
 * Fly modes: Creative (creative-style flying), Velocity (velocity from WASD, jump and sneak), CFrame (position steps,
 * no velocity), Glide (slow falling), Jetpack (jump pushes you up).
 */
final class Movement {
    private Movement() {}

    static String speedMode = "";
    static double speedValue = 1;
    private static int speedOwner = -1;
    static String flyMode = "";
    static double flyValue = 1;
    private static int flyOwner = -1;
    private static LocalPlayer effectPlayer;
    private static MobEffectInstance previous, applied;
    private static int effectTick;
    private static AttributeModifier speedBonus;
    private static LocalPlayer velocityPlayer;
    private static Vec3 before, written;
    private static boolean flyVelocity;

    private static final double WALK = 0.2873;

    private static void validate(double value) {
        if (!Float.isFinite((float) value)) throw new IllegalArgumentException("Movement multiplier must be finite");
        PlayerMods.bind(LuaApi.player());
    }

    static void setSpeed(LuaScript owner, String mode, double value) {
        validate(value);
        clearSpeed();
        speedMode = mode.toLowerCase(java.util.Locale.ROOT);
        speedValue = value;
        speedOwner = owner.execution;
        if (speedMode.equals("attribute")) PlayerMods.set(owner, "speed", value);
    }

    static void clearSpeed() {
        if (speedMode.equals("attribute")) PlayerMods.clearOwned("speed", speedOwner);
        restoreVelocity(false);
        var p = effectPlayer;
        if (p != null && speedBonus != null) {
            PlayerMods.removeLocal(p, Attributes.MOVEMENT_SPEED, speedBonus);
            speedBonus = null;
        }
        if (p != null && p.getEffect(MobEffects.SPEED) == applied) {
            agePrevious(p);
            if (previous != null) p.forceAddEffect(previous, null);
            else p.removeEffect(MobEffects.SPEED);
        }
        effectPlayer = null;
        previous = applied = null;
        speedMode = "";
        speedOwner = -1;
    }

    static void setFly(LuaScript owner, String mode, double value) {
        validate(value);
        clearFly();
        flyMode = mode.toLowerCase(java.util.Locale.ROOT);
        flyValue = value;
        flyOwner = owner.execution;
        if (flyMode.equals("creative")) {
            PlayerMods.set(owner, "fly", 1);
            PlayerMods.set(owner, "flySpeed", value);
        }
    }

    static void clearFly() {
        if (flyMode.equals("creative")) {
            PlayerMods.clearOwned("fly", flyOwner);
            PlayerMods.clearOwned("flySpeed", flyOwner);
        }
        restoreVelocity(true);
        flyMode = "";
        flyOwner = -1;
    }

    static void releaseOwnedBy(LuaScript s) {
        if (s == null || speedOwner == s.execution) clearSpeed();
        if (s == null || flyOwner == s.execution) clearFly();
    }

    // Vanilla addEffect merges into the old instance. Keep it separate, advancing its
    // duration and any hidden weaker effect just as the client would each player tick.
    private static void agePrevious(LocalPlayer p) {
        int elapsed = p.tickCount - effectTick;
        effectTick = p.tickCount;
        while (previous != null && elapsed-- > 0) {
            previous.tickClient();
            if (previous.getDuration() == 0) previous = null;
        }
    }

    private static void effect(LocalPlayer p) {
        var current = p.getEffect(MobEffects.SPEED);
        int amp = Math.clamp(Math.round(speedValue), 1, MobEffectInstance.MAX_AMPLIFIER + 1) - 1;
        if (applied != null) {
            // ClientPacketListener installs a new object (or removes ours). Server wins.
            if (current != applied) { clearSpeed(); return; }
            agePrevious(p);
            if (current.getDuration() >= 40) return;
        } else {
            if (current != null && current.getAmplifier() >= amp) return;
            effectPlayer = p;
            previous = current;
            effectTick = p.tickCount;
        }
        applied = new MobEffectInstance(MobEffects.SPEED, 200, amp, false, false, true);
        p.forceAddEffect(applied, null);
        // Vanilla installs effect modifiers only on the server. Apply only the
        // missing multiplier, leaving an existing synchronized potion intact.
        if (p.getEffect(MobEffects.SPEED) != applied) { clearSpeed(); return; }
        MobEffects.SPEED.value().createModifiers(amp, (key, bonus) -> {
            if (!key.equals(Attributes.MOVEMENT_SPEED)) return;
            var speed = p.getAttribute(key);
            if (speed == null) return;
            var server = speed.getModifier(bonus.id());
            double amount = server == null ? 0 : server.amount();
            double extra = (1 + bonus.amount()) / (1 + amount) - 1;
            if (!Double.isFinite(extra)) return;
            speedBonus = new AttributeModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("luancher", "speed_effect"),
                extra, bonus.operation());
            speed.addOrUpdateTransientModifier(speedBonus);
        });
    }

    // Limit only the displacement we generate. Normal survival movement is checked
    // against 100 squared blocks even for a single packet, including diagonal flight.
    private static Vec3 step(double x, double y, double z) {
        double squared = x * x + y * y + z * z;
        double scale = squared > 100 ? 9.999999 / Math.sqrt(squared) : 1;
        return new Vec3(x * scale, y * scale, z * scale);
    }

    private static void velocity(LocalPlayer p, boolean flight, double x, double y, double z) {
        velocityPlayer = p;
        flyVelocity = flight;
        before = p.getDeltaMovement();
        written = step(x, y, z);
        p.setDeltaMovement(written);
    }

    private static void restoreVelocity(boolean flight) {
        if (velocityPlayer == null || flyVelocity != flight) return;
        // Don't rewind a tick of physics or overwrite a later server impulse.
        if (velocityPlayer.getDeltaMovement() == written) velocityPlayer.setDeltaMovement(before);
        velocityPlayer = null;
        written = before = null;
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
        if (p == null || (speedMode.isEmpty() && flyMode.isEmpty())) return;
        if (!p.isAlive()) { releaseOwnedBy(null); return; }
        if (speedMode.equals("effect")) effect(p);
        if (p.isPassenger() || p.isSleeping() || p.isFallFlying() || p.isInWater() || p.isInLava() || p.onClimbable()) return;
        boolean flying = !flyMode.isEmpty() && !flyMode.equals("creative");
        if (flying) flyTick(p);
        else if (!speedMode.isEmpty() && !speedMode.equals("attribute") && !speedMode.equals("effect")) speedTick(p);
    }

    private static void speedTick(LocalPlayer p) {
        Vec3 dir = inputDir(p);
        Vec3 v = p.getDeltaMovement();
        switch (speedMode) {
            case "velocity" -> {
                if (dir != Vec3.ZERO) velocity(p, false, dir.x * WALK * speedValue, v.y, dir.z * WALK * speedValue);
            }
            case "cframe" -> {
                if (dir != Vec3.ZERO) {
                    double distance = 0.1 * (speedValue - 1);
                    p.move(MoverType.SELF, step(dir.x * distance, 0, dir.z * distance));
                }
            }
            case "strafe" -> {
                if (dir != Vec3.ZERO) {
                    double speed = Math.max(Math.sqrt(v.x * v.x + v.z * v.z), p.onGround() ? 0 : WALK * speedValue * 0.9);
                    if (p.onGround()) speed = Math.max(speed, WALK * speedValue * 0.75);
                    velocity(p, false, dir.x * speed, v.y, dir.z * speed);
                } else if (!p.onGround()) {
                    velocity(p, false, v.x * 0.9, v.y, v.z * 0.9);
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
                velocity(p, true, dir.x * s, vy * s, dir.z * s);
                p.resetFallDistance();
            }
            case "cframe" -> {
                double s = 0.5 * flyValue;
                velocity(p, true, 0, 0, 0);
                if (dir != Vec3.ZERO || vy != 0) p.move(MoverType.SELF, step(dir.x * s, vy * s, dir.z * s));
                p.resetFallDistance();
            }
            case "glide" -> {
                double fall = -0.05 * flyValue;
                if (v.y < fall && !p.onGround()) velocity(p, true, v.x, fall, v.z);
                p.resetFallDistance();
            }
            case "jetpack" -> {
                if (up) velocity(p, true, v.x, Math.min(0.6 * flyValue, v.y + 0.12 * flyValue), v.z);
                if (up) p.resetFallDistance();
            }
            default -> { }
        }
    }
}
