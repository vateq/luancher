package dev.luancher.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import party.iroiro.luajava.Lua;

import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.luancher.mod.LuaApi.*;
import static dev.luancher.mod.ModelMesh.require;

/** The native ModelService boundary. Handles and textures belong to one execution. */
final class ModelApi {
    private ModelApi() {}

    private static final Map<Integer, Asset> MODELS = new LinkedHashMap<>();
    private static final Map<Integer, Attachment> ATTACHED = new LinkedHashMap<>();
    private static final BitSet TEXTURE_SLOTS = new BitSet();
    private static int nextId = 1;
    private static final Map<Integer, Asset> END_LISTENERS = new LinkedHashMap<>();

    static void tick() {
        if (!END_LISTENERS.isEmpty()) tick(System.nanoTime());
    }

    static void tick(long now) {
        for (var entry : END_LISTENERS.entrySet()) {
            var asset = entry.getValue();
            String clip = asset.player.takeEnd(now);
            if (clip != null) asset.owner.queue("modelanimationend", entry.getKey(), clip);
        }
    }

    record Options(float ox, float oy, float oz, float rx, float ry, float rz, float scale,
                   float r, float g, float b, float a, boolean hideInFirstPerson, boolean fitEquipment, boolean hideWhenSleeping) {
        static final Options DEFAULT = new Options(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, true, false, false);

        Options update(Lua l, int table) {
            if (l.isNoneOrNil(table)) return this;
            require(l.isTable(table), "Expected a model options table");
            return new Options(
                value(l, table, "ox", ox, -1024, 1024), value(l, table, "oy", oy, -1024, 1024), value(l, table, "oz", oz, -1024, 1024),
                value(l, table, "rx", rx, -1e9f, 1e9f), value(l, table, "ry", ry, -1e9f, 1e9f), value(l, table, "rz", rz, -1e9f, 1e9f),
                value(l, table, "scale", scale, 0.000001f, 1024),
                value(l, table, "r", r, 0, 1), value(l, table, "g", g, 0, 1),
                value(l, table, "b", b, 0, 1), value(l, table, "a", a, 0, 1),
                flag(l, table, "hideInFirstPerson", hideInFirstPerson), flag(l, table, "fitEquipment", fitEquipment),
                flag(l, table, "hideWhenSleeping", hideWhenSleeping));
        }

        private static boolean flag(Lua l, int table, String key, boolean old) {
            l.push(key);
            l.rawGet(table);
            try {
                if (l.isNoneOrNil(-1)) return old;
                require(l.isBoolean(-1), key + " must be a boolean");
                return l.toBoolean(-1);
            } finally { l.pop(1); }
        }

        private static float value(Lua l, int table, String key, float old, float min, float max) {
            l.push(key);
            l.rawGet(table);
            try {
                if (l.isNoneOrNil(-1)) return old;
                float value = (float) l.toNumber(-1);
                if (!l.isNumber(-1) || !(value >= min && value <= max))
                    throw new IllegalArgumentException(key + " must be a number from " + min + " to " + max);
                return value;
            } finally { l.pop(1); }
        }
    }

    record Texture(int slot, Identifier id) {}
    enum Part {
        Head, Body, RightHand, LeftHand, RightLeg, LeftLeg, Back;

        static Part parse(String name) {
            try { return valueOf(name); }
            catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Expected Head, Body, RightHand, LeftHand, RightLeg, LeftLeg or Back");
            }
        }

        static Part limb(String path) {
            return switch (path.substring(path.lastIndexOf('/') + 1)) {
                case "head" -> Head;
                case "body", "torso" -> Body;
                case "right_arm", "right_front_leg", "right_hand" -> RightHand;
                case "left_arm", "left_front_leg", "left_hand" -> LeftHand;
                case "right_leg", "right_hind_leg", "right_back_leg" -> RightLeg;
                case "left_leg", "left_hind_leg", "left_back_leg" -> LeftLeg;
                default -> null;
            };
        }
    }

    record Attachment(Asset asset, UUID uuid, Part part, Options options) {}

    private static volatile boolean active;
    static boolean active() { return active; }

    static final class Asset {
        LuaScript owner;
        final String source;
        final ModelMesh mesh;
        final List<Texture> textures = new ArrayList<>();
        volatile boolean unloaded;
        final ModelRig.Player player = new ModelRig.Player();

        ModelRig.Frame pose(long now) {
            if (mesh.rig == null) return null;
            try { return player.sample(mesh.rig, now); }
            catch (IllegalArgumentException ex) {
                stopAnimation();
                LuaLog.warn(source, "Model animation stopped: " + ex.getMessage());
                return null;
            }
        }

        Asset(LuaScript owner, ModelMesh mesh) {
            this.owner = owner;
            this.source = owner.name;
            this.mesh = mesh;
        }

        private void upload(ModelMesh.Image source) {
            int w = source == null ? 1 : source.width(), h = source == null ? 1 : source.height();
            int slot = TEXTURE_SLOTS.nextClearBit(0);
            // RenderTypes caches by identifier. Reuse a bounded set across repeated Load / Unload.
            Identifier id = Identifier.fromNamespaceAndPath("luancher", "model/" + slot);
            NativeImage pixels = new NativeImage(w, h, false);
            DynamicTexture texture = null;
            try {
                if (source == null) pixels.setPixel(0, 0, -1);
                else pixels.getPixelBytes().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(source.abgr());
                texture = new DynamicTexture(() -> "Luancher model " + slot, pixels);
                mc().getTextureManager().register(id, texture);
                TEXTURE_SLOTS.set(slot);
                textures.add(new Texture(slot, id));
            } catch (RuntimeException | Error failure) {
                if (texture != null) texture.close(); else pixels.close();
                throw failure;
            }
        }

        void stopAnimation() {
            player.stop();
            if (mesh.rig != null) mesh.batches.values().forEach(ModelMesh.Batch::discardPose);
        }

        synchronized Identifier texture(int index) {
            return unloaded ? null : textures.get(index).id();
        }

        synchronized void close() {
            unloaded = true;
            END_LISTENERS.values().remove(this);
            stopAnimation();
            ATTACHED.values().removeIf(a -> a.asset == this);
            active = !ATTACHED.isEmpty();
            for (Texture texture : textures) {
                try { mc().getTextureManager().release(texture.id); }
                catch (RuntimeException e) { LuaLog.warn(source, "Could not release model texture: " + e); }
                finally { TEXTURE_SLOTS.clear(texture.slot); }
            }
            textures.clear();
        }
    }

    private static Object[] publish(LuaScript owner, String path, ModelMesh mesh) {
        int triangles = mesh.triangles, pixels = mesh.pixels;
        int rigCost = rigSize(mesh);
        for (Asset asset : MODELS.values()) {
            triangles += asset.mesh.triangles;
            pixels += asset.mesh.pixels;
            rigCost += rigSize(asset.mesh);
        }
        require(rigCost <= 8192, "Too many animated nodes and joints (client limit 8192)");
        require(triangles <= 131072, "Loaded models exceed 131072 triangles. Unload unused models first");
        require(pixels <= 8_388_608, "Loaded textures exceed 8388608 pixels. Unload unused models first");
        Asset asset = new Asset(owner, mesh);
        try {
            asset.upload(null); // white for material-only surfaces
            for (ModelMesh.Image image : mesh.images) asset.upload(image);
            mesh.images.clear();
            int id = nextId++;
            MODELS.put(id, asset);
            return of(Map.of("id", id, "name", Path.of(path.replace('\\', '/')).getFileName().toString(),
                "vertices", mesh.vertices, "triangles", mesh.triangles,
                "minX", mesh.min.x, "minY", mesh.min.y, "minZ", mesh.min.z,
                "maxX", mesh.max.x, "maxY", mesh.max.y, "maxZ", mesh.max.z));
        } catch (RuntimeException | Error failure) {
            asset.close();
            throw failure;
        }
    }

    static IllegalArgumentException failure(Throwable e) {
        String detail = e.getMessage();
        if (e instanceof NullPointerException || detail == null) detail = "missing or malformed model data";
        if (e instanceof java.nio.file.NoSuchFileException) detail = "file not found: " + detail;
        return new IllegalArgumentException("ModelService.Load: " + detail.substring(0, Math.min(detail.length(), 512)), e);
    }

    private static Object[] load(LuaScript owner, String path, ModelMesh ready) {
        require(MODELS.size() < 32, "Too many models (limit 32). Unload unused models first");
        require(!owner.checkBudget(), "Model loading exceeded the current script time budget");
        long start = System.nanoTime();
        try {
            return publish(owner, path, ready != null ? ready : ModelMesh.load(ScriptManager.workspaceDir(), path));
        } catch (IOException | RuntimeException e) {
            throw failure(e);
        } finally {
            owner.accountModelLoad(System.nanoTime() - start);
        }
    }

    private static int rigSize(ModelMesh mesh) {
        return mesh.rig == null ? 0 : mesh.rig.nodes.length + mesh.rig.joints.length;
    }

    private static Asset owned(LuaScript owner, Lua l) {
        double id = l.toNumber(1);
        Asset asset = MODELS.get((int) id);
        require(l.isNumber(1) && id == (int) id && asset != null && asset.owner == owner, "This model was unloaded");
        return asset;
    }

    static void register(Map<String, LuaApi.Native> n) {
        // modelAnimations(id) returns a list of {Name, Duration} in seconds. Static assets have an empty list.
        n.put("modelAnimations", (sc, l) -> {
            var rig = owned(sc, l).mesh.rig;
            return of(rig == null ? List.of() : rig.animations());
        });
        // modelPlay(id, name, loop?, speed?) restarts a clip on every attachment of this model. Returns nothing.
        n.put("modelPlay", (sc, l) -> {
            var asset = owned(sc, l);
            var rig = asset.mesh.rig;
            require(rig != null, "This model has no playable GLB animations");
            String name = str(l, 2);
            var clip = rig.clips.stream().filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown model animation: " + name));
            require(l.isNoneOrNil(3) || l.isBoolean(3), "Expected a boolean loop flag");
            require(l.isNoneOrNil(4) || l.isNumber(4), "Expected a numeric animation speed");
            asset.player.play(clip, l.isNoneOrNil(3) || l.toBoolean(3),
                l.isNoneOrNil(4) ? 1 : (float) l.toNumber(4), System.nanoTime());
            return NONE;
        });
        // modelAnimationProgress(id) returns clip timing and playback flags, or nil in the rest pose.
        n.put("modelAnimationProgress", (sc, l) -> of(owned(sc, l).player.progress(System.nanoTime())));
        // modelAnimationListen(id, enabled) toggles modelanimationend(id, name) on natural completion.
        n.put("modelAnimationListen", (sc, l) -> {
            Asset asset = owned(sc, l);
            if (!l.isBoolean(2)) throw new IllegalArgumentException("Expected a boolean listener flag");
            int id = (int) l.toNumber(1);
            if (!l.toBoolean(2)) END_LISTENERS.remove(id);
            else if (END_LISTENERS.putIfAbsent(id, asset) == null)
                asset.player.takeEnd(System.nanoTime()); // Do not replay an old completion.
            return NONE;
        });
        // modelSpeed(id, speed) changes playback from 0 (paused) to 16 without restarting. Returns nothing.
        n.put("modelSpeed", (sc, l) -> {
            require(l.isNumber(2), "Expected a numeric animation speed");
            owned(sc, l).player.speed((float) l.toNumber(2), System.nanoTime());
            return NONE;
        });
        // modelStop(id) returns the model to its rest pose and releases the current frame. Returns nothing.
        n.put("modelStop", (sc, l) -> {
            owned(sc, l).stopAnimation();
            return NONE;
        });
        n.put("modelLoad", (sc, l) -> load(sc, str(l, 1), null));
        // modelLoadAsync(path) starts a bounded background import and returns an execution-local job ID.
        n.put("modelLoadAsync", (sc, l) -> of(ModelImports.start(sc, ScriptManager.workspaceDir(), str(l, 1))));
        // modelLoadPoll(job) returns nil while pending, then the modelLoad table or a Lua error, once.
        n.put("modelLoadPoll", (sc, l) -> {
            double job = l.toNumber(1);
            require(l.isNumber(1) && job == (int) job, "Expected an integer model import ID");
            var result = ModelImports.poll(sc, (int) job);
            return result == null ? NIL : load(sc, result.path(), result.mesh());
        });
        n.put("modelAttach", (sc, l) -> {
            Asset asset = owned(sc, l);
            require(mc().level != null, "Join a world before attaching a model");
            var target = mc().level.getEntity((int) l.toNumber(2));
            require(target instanceof LivingEntity && !target.isRemoved(), "Expected a player or living entity in this world");
            require(mc().getEntityRenderDispatcher().getRenderer(target) instanceof net.minecraft.client.renderer.entity.LivingEntityRenderer,
                "This entity uses a special renderer without attachable body parts");
            Part part = Part.parse(str(l, 3));
            int triangles = asset.mesh.triangles;
            for (Attachment a : ATTACHED.values()) triangles += a.asset.mesh.triangles;
            checkAttachments(ATTACHED.size() + 1, triangles);
            Options options = Options.DEFAULT.update(l, 4);
            int handle = nextId++;
            ATTACHED.put(handle, new Attachment(asset, target.getUUID(), part, options));
            active = true;
            return of(handle);
        });
        n.put("modelUpdate", (sc, l) -> {
            int handle = (int) l.toNumber(1);
            Attachment a = ATTACHED.get(handle);
            require(a != null && a.asset.owner == sc, "This attachment was removed");
            ATTACHED.put(handle, new Attachment(a.asset, a.uuid, a.part, a.options.update(l, 2)));
            return NONE;
        });
        n.put("modelDetach", (sc, l) -> {
            int handle = (int) l.toNumber(1);
            Attachment a = ATTACHED.get(handle);
            if (a != null && a.asset.owner == sc) ATTACHED.remove(handle);
            active = !ATTACHED.isEmpty();
            return NONE;
        });
        n.put("modelUnload", (sc, l) -> {
            int id = (int) l.toNumber(1);
            Asset asset = MODELS.get(id);
            if (asset != null && asset.owner == sc) MODELS.remove(id).close();
            return NONE;
        });
    }

    static void checkAttachments(int count, int triangles) {
        require(count <= 128, "Attachment limit reached (128). Remove an attachment first");
        require(triangles <= 131072, "Attachments exceed 131072 triangles. Each attached copy counts separately");
    }

    static boolean owns(LuaScript owner) {
        for (Attachment attachment : ATTACHED.values()) if (attachment.asset.owner == owner) return true;
        return false;
    }

    static void release(LuaScript owner) { end(owner, false); }

    static void end(LuaScript owner, boolean success) {
        ModelImports.release(owner);
        MODELS.values().removeIf(asset -> {
            if (asset.owner != owner) return false;
            if (success && ATTACHED.values().stream().anyMatch(a -> a.asset == asset)) {
                END_LISTENERS.values().remove(asset);
                asset.owner = null;
                return false;
            }
            asset.close();
            return true;
        });
    }

    static void detachAll() {
        ATTACHED.clear();
        active = false;
        release(null);
    }

    static java.util.Collection<Attachment> attachments() { return ATTACHED.values(); }
}
