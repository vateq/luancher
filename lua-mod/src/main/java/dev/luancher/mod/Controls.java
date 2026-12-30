package dev.luancher.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/** Simulated key presses and camera movement requested by scripts. Runs on the client tick. */
public final class Controls {
    private Controls() {}

    private static final class Hold {
        final LuaScript owner;
        final KeyMapping key;
        int ticksLeft;

        Hold(LuaScript owner, KeyMapping key, int ticksLeft) {
            this.owner = owner;
            this.key = key;
            this.ticksLeft = ticksLeft;
        }
    }

    private static final Map<String, Hold> HELD = new HashMap<>();

    /** UserInputService.SetMenuInput(true): the script's keys and buttons keep acting while a window is open. */
    private static LuaScript menuInput;

    static void setMenuInput(LuaScript owner, boolean on) {
        if (on) menuInput = owner;
        else if (menuInput == owner) menuInput = null;
    }

    public static boolean menuInput() { return menuInput != null; }

    /** UserInputService.SetMissDelay(false): no 10 tick attack block after a click that hit nothing. */
    private static LuaScript noMissDelay;

    static void setNoMissDelay(LuaScript owner, boolean on) {
        if (on) noMissDelay = owner;
        else if (noMissDelay == owner) noMissDelay = null;
    }

    public static boolean noMissDelay() { return noMissDelay != null; }

    /** True while MenuInputMixin runs the key bindings with a window open. */
    public static boolean inMenuKeys;

    private static final class CameraMove {
        LuaScript owner;
        float targetYaw, targetPitch, speed;
        float lastYaw, lastPitch;
        // human mode
        boolean human;
        double startYaw, startPitch, dYaw, dPitch, duration, curve, seed, humanSpeed;
        long startNs;
        boolean overshot;          // the first move aims a little past the target; a short second move corrects it
        double remYaw, remPitch;   // mouse-step rounding remainder
        long lastNs;
    }

    /** Continuous aim at an entity (CameraService.Track). Spring motion, like a hand following a target. */
    private static final class Track {
        LuaScript owner;
        int entity;
        double speed = 1, velYaw, velPitch, seed, remYaw, remPitch;
        float lastYaw, lastPitch;
        long lastNs;
        boolean human = true;
    }

    private static volatile Track track;
    private static CameraMove camera;

    private record Shot(float yaw, float pitch, CameraMove move, Track follow) {}
    private static final LocalLayers<Shot> shots = new LocalLayers<>();
    private static java.lang.ref.WeakReference<LocalPlayer> subject = new java.lang.ref.WeakReference<>(null);
    private static Shot original;
    private static float lastYaw, lastPitch;

    private static boolean unchanged(LocalPlayer p) {
        return p != null && subject.refersTo(p) && lastYaw == p.getYRot() && lastPitch == p.getXRot();
    }

    private static void beginShot(LuaScript owner, LocalPlayer p) {
        if (!unchanged(p)) forgetCamera();
        lastYaw = p.getYRot();
        lastPitch = p.getXRot();
        if (shots.empty()) {
            subject = new java.lang.ref.WeakReference<>(p);
            original = new Shot(lastYaw, lastPitch, null, null);
        }
        shots.update(new Shot(lastYaw, lastPitch, camera, track));
        shots.put(owner, new Shot(lastYaw, lastPitch, null, null));
    }

    static void forgetCamera() {
        original = null;
        subject.clear();
        shots.clear();
        cancelCamera();
    }

    static void endShot(LuaScript owner, boolean success) {
        if (shots.empty()) return;
        var p = Minecraft.getInstance().player;
        if (!unchanged(p)) { forgetCamera(); return; }
        shots.update(new Shot(lastYaw, lastPitch, camera, track));
        if (success) {
            Shot shot = shots.by(owner);
            if (shot != null && shot.move != null) shot.move.owner = null;
            if (shot != null && shot.follow != null) shot.follow.owner = null;
        }
        if (!shots.end(owner, success)) return;
        Shot previous = shots.get(original);
        p.yRotO = lastYaw = previous.yaw;
        p.xRotO = lastPitch = previous.pitch;
        p.setYRot(lastYaw);
        p.setXRot(lastPitch);
        camera = previous.move;
        track = previous.follow;
        if (shots.empty()) forgetCamera();
    }

    static KeyMapping mapping(String action) {
        Options o = Minecraft.getInstance().options;
        return switch (action.toLowerCase(Locale.ROOT)) {
            case "forward", "w" -> o.keyUp;
            case "back", "s" -> o.keyDown;
            case "left", "a" -> o.keyLeft;
            case "right", "d" -> o.keyRight;
            case "jump", "space" -> o.keyJump;
            case "sneak", "shift" -> o.keyShift;
            case "sprint" -> o.keySprint;
            case "attack", "mine" -> o.keyAttack;
            case "use" -> o.keyUse;
            case "drop" -> o.keyDrop;
            case "inventory" -> o.keyInventory;
            case "swap", "offhand" -> o.keySwapOffhand;
            case "pick" -> o.keyPickItem;
            default -> throw new IllegalArgumentException("Unknown action: " + action
                + ". Available: forward, back, left, right, jump, sneak, sprint, attack, use, drop, inventory, swap, pick");
        };
    }

    /** Presses for `ticks` ticks (one click for the press itself). */
    static void press(LuaScript owner, String action, int ticks) {
        KeyMapping key = mapping(action);
        KeyMapping.click(InputConstants.getKey(key.saveString()));
        key.setDown(true);
        HELD.put(action.toLowerCase(Locale.ROOT), new Hold(owner, key, Math.max(1, Math.min(ticks, 20 * 60))));
    }

    static void hold(LuaScript owner, String action, boolean down) {
        KeyMapping key = mapping(action);
        String id = action.toLowerCase(Locale.ROOT);
        if (down) {
            if (!HELD.containsKey(id)) KeyMapping.click(InputConstants.getKey(key.saveString()));
            key.setDown(true);
            HELD.put(id, new Hold(owner, key, -1));
        } else if (HELD.remove(id) != null) {
            key.setDown(false);
        }
    }

    static void releaseOwnedBy(LuaScript owner) {
        Iterator<Map.Entry<String, Hold>> it = HELD.entrySet().iterator();
        while (it.hasNext()) {
            Hold h = it.next().getValue();
            if (owner == null || h.owner == owner) {
                h.key.setDown(false);
                it.remove();
            }
        }
        endShot(owner, false);
        if (owner == null || menuInput == owner) menuInput = null;
        if (owner == null || noMissDelay == owner) noMissDelay = null;
        if (owner != null) releaseSimulated(owner);
    }

    static void releaseAll() { releaseOwnedBy(null); releaseSimulated(null); }

    // ---------------------------------------------------------------- simulated keys and mouse buttons

    private record Sim(LuaScript owner, int[] ticksLeft) {}

    /** Keys and mouse buttons held by UserInputService.Press/Hold, by key code (-1/-2/-3 = mouse buttons). */
    private static final Map<Integer, Sim> SIMULATED = new HashMap<>();

    private static InputConstants.Key inputKey(int code) {
        if (code == -1) return InputConstants.getKey("key.mouse.left");
        if (code == -2) return InputConstants.getKey("key.mouse.right");
        if (code == -3) return InputConstants.getKey("key.mouse.middle");
        if (code < -3) return InputConstants.getKey("key.mouse." + (-code));
        return InputConstants.Type.KEYBOARD.getOrCreate(code);
    }

    /**
     * Presses (ticks > 0: for that many ticks, ticks < 0: until released) or releases a key or mouse button the way
     * a real press would: every Minecraft key binding on it reacts, and Luancher binds and IsKeyDown see it.
     */
    static void simulate(LuaScript owner, int code, boolean down, int ticks) {
        InputConstants.Key key = inputKey(code);
        if (down) {
            if (!SIMULATED.containsKey(code)) KeyMapping.click(key);
            KeyMapping.set(key, true);
            // +1: the first countdown runs at the end of the same tick, before binds and InputBegan could see the key.
            SIMULATED.put(code, new Sim(owner, new int[]{ticks < 0 ? ticks : ticks + 1}));
        } else if (SIMULATED.remove(code) != null) {
            KeyMapping.set(key, false);
        }
    }

    static boolean simulatedDown(int code) { return SIMULATED.containsKey(code); }

    /** True while a script holds this key binding (ActionService / PlayerService hold, or a simulated key on it). */
    static boolean scriptHolds(KeyMapping k) {
        for (Hold h : HELD.values()) if (h.key == k) return true;
        InputConstants.Key bound = InputConstants.getKey(k.saveString());
        for (Integer code : SIMULATED.keySet()) if (inputKey(code).equals(bound)) return true;
        return false;
    }

    static void releaseSimulated(LuaScript owner) {
        Iterator<Map.Entry<Integer, Sim>> it = SIMULATED.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Sim> e = it.next();
            if (owner == null || e.getValue().owner() == owner) {
                KeyMapping.set(inputKey(e.getKey()), false);
                it.remove();
            }
        }
    }

    private static void tickSimulated() {
        Iterator<Map.Entry<Integer, Sim>> it = SIMULATED.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Sim> e = it.next();
            int[] left = e.getValue().ticksLeft();
            if (left[0] < 0) { KeyMapping.set(inputKey(e.getKey()), true); continue; }
            if (--left[0] <= 0) { KeyMapping.set(inputKey(e.getKey()), false); it.remove(); }
            else KeyMapping.set(inputKey(e.getKey()), true);
        }
    }

    static int heldCount() { return HELD.size(); }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        // Scripts never act while a menu (other than our own) has focus; keys are released then.
        boolean blocked = mc.player == null || (menuInput == null && mc.gui.screen() != null && !(mc.gui.screen() instanceof ScriptsScreen) && !(mc.gui.screen() instanceof LuaUiScreen));
        Iterator<Map.Entry<String, Hold>> it = HELD.entrySet().iterator();
        while (it.hasNext()) {
            Hold h = it.next().getValue();
            if (blocked) { h.key.setDown(false); it.remove(); continue; }
            if (h.ticksLeft < 0) { h.key.setDown(true); continue; }
            if (h.ticksLeft <= 1) { h.key.setDown(false); it.remove(); }
            else { h.key.setDown(true); h.ticksLeft--; }
        }
        tickSimulated();
    }


    // ---------------------------------------------------------------- camera

    static void setRotation(LuaScript owner, float yaw, float pitch, float speed) {
        setRotation(owner, yaw, pitch, speed, false);
    }

    /**
     * Turns the player. speed <= 0: at once. Linear: speed degrees per tick, spread over frames.
     * Human: speed is a multiplier (1 = normal); the move follows a minimum-jerk curve with a slightly curved path,
     * small hand tremor, rounding to real mouse steps and sometimes a small overshoot that is corrected.
     */
    static void setRotation(LuaScript owner, float yaw, float pitch, float speed, boolean human) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        pitch = Mth.clamp(pitch, -90f, 90f);
        beginShot(owner, p);
        track = null;
        if (human && speed > 0) {
            CameraMove m = new CameraMove();
            m.owner = owner;
            m.human = true;
            m.humanSpeed = speed;
            m.targetYaw = yaw;
            m.targetPitch = pitch;
            m.lastYaw = p.getYRot();
            m.lastPitch = p.getXRot();
            m.seed = Math.random() * 1000;
            startHuman(m, p.getYRot(), p.getXRot(), true);
            camera = m;
            return;
        }
        if (speed <= 0) {
            p.setYRot(yaw);
            p.setXRot(pitch);
            p.yRotO = lastYaw = yaw;
            p.xRotO = lastPitch = pitch;
            camera = null;
            return;
        }
        CameraMove m = new CameraMove();
        m.owner = owner;
        m.targetYaw = yaw;
        m.targetPitch = pitch;
        m.speed = Math.min(speed, 180f);
        m.lastYaw = p.getYRot();
        m.lastPitch = p.getXRot();
        camera = m;
    }

    static float[] anglesTo(double x, double y, double z) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        double dx = x - p.getX();
        double dy = y - p.getEyeY();
        double dz = z - p.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, flat));
        return new float[]{yaw, pitch};
    }

    static boolean cameraMoving() { return camera != null || track != null; }

    static void cancelCamera(LuaScript owner) {
        var p = Minecraft.getInstance().player;
        if (p != null && cameraMoving()) beginShot(owner, p);
        cancelCamera();
    }

    static void cancelCamera() { camera = null; track = null; }

    private static void startHuman(CameraMove m, double fromYaw, double fromPitch, boolean allowOvershoot) {
        double dy = Mth.wrapDegrees(m.targetYaw - fromYaw), dp = m.targetPitch - fromPitch;
        double dist = Math.sqrt(dy * dy + dp * dp);
        // Big moves sometimes overshoot by 2-6 % and get corrected, like a real flick.
        m.overshot = false;
        if (allowOvershoot && dist > 25 && Math.random() < 0.45) {
            double k = 1.02 + Math.random() * 0.04;
            dy *= k;
            dp = Mth.clamp(fromPitch + dp * k, -90, 90) - fromPitch;
            m.overshot = true;
        }
        m.startYaw = fromYaw;
        m.startPitch = fromPitch;
        m.dYaw = dy;
        m.dPitch = dp;
        // Fitts-like time: longer for bigger turns, with some randomness.
        double base = 0.10 + 0.10 * (Math.log(1 + dist / 4) / Math.log(2));
        m.duration = Math.max(0.05, base / Math.max(0.1, m.humanSpeed) * (0.85 + Math.random() * 0.3));
        m.curve = (Math.random() * 2 - 1) * 0.08;
        m.startNs = System.nanoTime();
        m.lastNs = m.startNs;
        m.remYaw = 0;
        m.remPitch = 0;
    }

    /** Minimum-jerk position profile 0..1. */
    private static double minJerk(double t) {
        return t * t * t * (10 - 15 * t + 6 * t * t);
    }

    /** Smallest rotation step a real mouse makes at the current sensitivity. */
    private static double mouseStep() {
        double s = Minecraft.getInstance().options.sensitivity().get() * 0.6 + 0.2;
        return s * s * s * 8.0 * 0.15;
    }

    private static void turnTo(LocalPlayer p, double yaw, double pitch) {
        float dy = (float) (yaw - p.getYRot()), dp = (float) (Mth.clamp(pitch, -90, 90) - p.getXRot());
        p.setYRot(p.getYRot() + dy);
        p.setXRot(p.getXRot() + dp);
        p.yRotO += dy;
        p.xRotO += dp;
        lastYaw = p.getYRot();
        lastPitch = p.getXRot();
    }

    /** Called every rendered frame (before the camera is placed), so rotations are smooth at any FPS. */
    static void frame() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (camera == null && track == null) return;
        if (p == null || !subject.refersTo(p)) { forgetCamera(); return; }
        long now = System.nanoTime();
        Track tr = track;
        if (tr != null) { frameTrack(p, tr, now); return; }
        CameraMove m = camera;
        if (m == null) return;
        // The player moved the mouse: manual control always wins.
        if (Math.abs(Mth.wrapDegrees(p.getYRot() - m.lastYaw)) > 0.5f || Math.abs(p.getXRot() - m.lastPitch) > 0.5f) {
            camera = null;
            if (m.owner != null) m.owner.queue("camera", "cancelled");
            return;
        }
        double dt = Math.min(0.1, (now - m.lastNs) / 1e9);
        m.lastNs = now;
        if (!m.human) {
            float step = (float) (m.speed * 20 * dt);
            float dyaw = Mth.wrapDegrees(m.targetYaw - p.getYRot());
            float dpitch = m.targetPitch - p.getXRot();
            turnTo(p, p.getYRot() + Mth.clamp(dyaw, -step, step), p.getXRot() + Mth.clamp(dpitch, -step, step));
            m.lastYaw = p.getYRot();
            m.lastPitch = p.getXRot();
            if (Math.abs(dyaw) <= step && Math.abs(dpitch) <= step) {
                camera = null;
                if (m.owner != null) m.owner.queue("camera", "done");
            }
            return;
        }
        double t = Math.min(1, (now - m.startNs) / 1e9 / m.duration);
        double s = minJerk(t);
        double dist = Math.sqrt(m.dYaw * m.dYaw + m.dPitch * m.dPitch);
        double px = dist > 1e-6 ? -m.dPitch / dist : 0, py = dist > 1e-6 ? m.dYaw / dist : 0;
        double bend = Math.sin(Math.PI * s) * m.curve * dist;
        double secs = now / 1e9;
        double tremor = Math.sin(Math.PI * s) * 0.12;
        double nx = tremor * (Math.sin(secs * 9.1 + m.seed) * 0.6 + Math.sin(secs * 23.7 + m.seed * 2) * 0.4);
        double ny = tremor * (Math.sin(secs * 8.3 + m.seed * 3) * 0.6 + Math.sin(secs * 19.9 + m.seed) * 0.4);
        double wantYaw = m.startYaw + m.dYaw * s + px * bend + nx;
        double wantPitch = m.startPitch + m.dPitch * s + py * bend + ny;
        if (t >= 1) { wantYaw = m.startYaw + m.dYaw; wantPitch = m.startPitch + m.dPitch; }
        // Move in whole mouse steps, carrying the rest over to the next frame.
        double step = mouseStep();
        double ry = Mth.wrapDegrees(wantYaw - p.getYRot()) + m.remYaw, rp = (wantPitch - p.getXRot()) + m.remPitch;
        double qy = t >= 1 ? ry : Math.round(ry / step) * step, qp = t >= 1 ? rp : Math.round(rp / step) * step;
        m.remYaw = t >= 1 ? 0 : ry - qy;
        m.remPitch = t >= 1 ? 0 : rp - qp;
        turnTo(p, p.getYRot() + qy, p.getXRot() + qp);
        m.lastYaw = p.getYRot();
        m.lastPitch = p.getXRot();
        if (t >= 1) {
            if (m.overshot) {
                // short correction back to the real target
                double save = m.humanSpeed;
                m.humanSpeed = save * 1.6;
                startHuman(m, p.getYRot(), p.getXRot(), false);
                m.humanSpeed = save;
                return;
            }
            camera = null;
            if (m.owner != null) m.owner.queue("camera", "done");
        }
    }

    static void startTrack(LuaScript owner, int entity, double speed, boolean human) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) throw new IllegalStateException("The player is not in a world");
        beginShot(owner, p);
        Track t = new Track();
        t.owner = owner;
        t.entity = entity;
        t.speed = Math.max(0.1, speed);
        t.human = human;
        t.seed = Math.random() * 1000;
        t.lastYaw = p.getYRot();
        t.lastPitch = p.getXRot();
        t.lastNs = System.nanoTime();
        camera = null;
        track = t;
    }

    static void stopTrack(LuaScript owner) {
        Track t = track;
        if (t != null && (owner == null || t.owner == owner)) track = null;
    }

    static boolean tracking() { return track != null; }

    private static void frameTrack(LocalPlayer p, Track tr, long now) {
        if (Math.abs(Mth.wrapDegrees(p.getYRot() - tr.lastYaw)) > 0.5f || Math.abs(p.getXRot() - tr.lastPitch) > 0.5f) {
            track = null;
            if (tr.owner != null) tr.owner.queue("camera", "cancelled");
            return;
        }
        var level = Minecraft.getInstance().level;
        var e = level == null ? null : level.getEntity(tr.entity);
        if (e == null || e.isRemoved()) {
            track = null;
            if (tr.owner != null) tr.owner.queue("camera", "lost");
            return;
        }
        double dt = Math.min(0.05, (now - tr.lastNs) / 1e9);
        tr.lastNs = now;
        float pt = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var pos = e.getPosition(pt);
        // aim at the upper body, a bit below the eyes
        float[] a = anglesTo(pos.x, pos.y + e.getBbHeight() * 0.75, pos.z);
        double ey = Mth.wrapDegrees(a[0] - p.getYRot()), ep = a[1] - p.getXRot();
        if (!tr.human) {
            double k = Math.min(1, dt * 20 * tr.speed * 0.5);
            turnTo(p, p.getYRot() + ey * k, p.getXRot() + ep * k);
        } else {
            // critically damped spring: smooth start and stop, no robotic constant speed
            double w = 14 * tr.speed;
            tr.velYaw += (w * w * ey - 2 * w * tr.velYaw) * dt;
            tr.velPitch += (w * w * ep - 2 * w * tr.velPitch) * dt;
            double secs = now / 1e9;
            double tremor = 0.05 + Math.min(0.15, Math.abs(tr.velYaw) / 2000);
            double ny = tremor * Math.sin(secs * 11.3 + tr.seed), np = tremor * Math.sin(secs * 9.7 + tr.seed * 2);
            double step = mouseStep();
            double ry = tr.velYaw * dt + ny * dt * 10 + tr.remYaw, rp = tr.velPitch * dt + np * dt * 10 + tr.remPitch;
            double qy = Math.round(ry / step) * step, qp = Math.round(rp / step) * step;
            tr.remYaw = ry - qy;
            tr.remPitch = rp - qp;
            turnTo(p, p.getYRot() + qy, p.getXRot() + qp);
        }
        tr.lastYaw = p.getYRot();
        tr.lastPitch = p.getXRot();
    }
}
