package dev.luancher.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Pose;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.ModelApi.Attachment;
import static dev.luancher.mod.ModelApi.Part;

/** Uses the animated parts after vanilla setupAnim, including crouch, swim, mounts and baby transforms. */
final class ModelRenderer extends RenderLayer<LivingEntityRenderState, EntityModel<LivingEntityRenderState>> {
    private record Display(Attachment attachment, ModelRig.Frame frame) {}
    private static final RenderStateDataKey<List<Display>> PARTS = RenderStateDataKey.create();
    private static final RenderStateDataKey<List<LivingEntityRenderState>> EXTRA = RenderStateDataKey.create();

    private ModelRenderer(RenderLayerParent<LivingEntityRenderState, EntityModel<LivingEntityRenderState>> parent) {
        super(parent);
    }

    @SuppressWarnings({"rawtypes", "unchecked"}) // Fabric supplies a different concrete state/model pair for each species.
    static void init() {
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) ->
            ClientFeature.MODEL_LAYER.run(() -> helper.register(new ModelRenderer((RenderLayerParent) renderer))));
        LevelExtractionEvents.END_EXTRACTION.register(context -> ClientFeature.MODELS.accept(context, ModelRenderer::extract));
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (ClientFeature.MODELS.disabled()) return;
            try {
                if (!ModelApi.active()) return;
                var level = context.levelState();
                var states = ((FabricRenderState) level).getData(EXTRA);
                if (states == null) return;
                var camera = level.cameraRenderState;
                var dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
                for (var state : states) {
                    PoseStack pose = new PoseStack();
                    pose.last().set(context.poseStack().last());
                    dispatcher.submit(state, camera, state.x - camera.pos.x, state.y - camera.pos.y, state.z - camera.pos.z,
                        pose, new PoseCollector(context.submitNodeCollector()));
                }
            } catch (Throwable failure) { ClientFeature.MODELS.fail(failure); }
        });
    }

    /** Only our layer forwards geometry. The hidden camera entity and other layers are never drawn a second time. */
    private static final class PoseCollector extends SubmitNodeStorage {
        final SubmitNodeCollector output;
        PoseCollector(SubmitNodeCollector output) { this.output = output; }
    }

    private static void extract(LevelExtractionContext context) {
        if (!ModelApi.active()) return;
        var mc = Minecraft.getInstance();
        var level = context.levelState();
        var camera = level.cameraRenderState;
        long now = System.nanoTime();
        Map<Integer, List<Display>> pending = new java.util.LinkedHashMap<>();
        for (Attachment a : ModelApi.attachments()) {
            if (a.options().a() <= 0) continue;
            // A respawn or chunk reload can give the same UUID a different numeric ID.
            var entity = context.level().getEntity(a.uuid());
            if (!(entity instanceof LivingEntity) || entity.isRemoved()) continue;
            if (!ModelPlacement.visible(a.options(), entity.getPose() == Pose.SLEEPING,
                    entity == mc.getCameraEntity() && camera.isFirstPerson)) continue;
            if (entity.distanceToSqr(camera.pos) > 256 * 256) continue;
            pending.computeIfAbsent(entity.getId(), key -> new ArrayList<>()).add(new Display(a, a.asset().pose(now)));
        }
        if (pending.isEmpty()) return;

        // Visible avatars have an id in the vanilla render state, so their normal pass can draw everything.
        for (var state : level.entityRenderStates) {
            if (!(state instanceof AvatarRenderState avatar)) continue;
            var list = pending.remove(avatar.id);
            if (list != null) ((FabricRenderState) state).setData(PARTS, list);
        }
        if (pending.isEmpty()) return;

        // Other species have no id in their render state. Extract exactly one pose per target instead of
        // guessing which of several mobs in the same position owns an attachment.
        var dispatcher = mc.getEntityRenderDispatcher();
        float partial = context.deltaTracker().getGameTimeDeltaPartialTick(false);
        var extra = new ArrayList<LivingEntityRenderState>();
        pending.forEach((id, list) -> {
            var entity = context.level().getEntity(id);
            if (!(entity instanceof LivingEntity) || !(dispatcher.getRenderer(entity) instanceof LivingEntityRenderer)) return;
            if (dispatcher.extractEntity(entity, partial) instanceof LivingEntityRenderState state) {
                ((FabricRenderState) state).setData(PARTS, list);
                extra.add(state);
            }
        });
        if (!extra.isEmpty()) ((FabricRenderState) level).setData(EXTRA, extra);
    }

    @Override
    public void submit(PoseStack pose, SubmitNodeCollector collector, int light, LivingEntityRenderState state,
                       float yaw, float pitch) {
        if (ClientFeature.MODELS.disabled()) return;
        try { if (ModelApi.active()) drawAttachments(pose, collector, light, state); }
        catch (Throwable failure) { ClientFeature.MODELS.fail(failure); }
    }

    private void drawAttachments(PoseStack pose, SubmitNodeCollector collector, int light, LivingEntityRenderState state) {
        List<Display> list = ((FabricRenderState) state).getData(PARTS);
        if (list == null) return;
        var output = collector instanceof PoseCollector isolated ? isolated.output : collector;
        Anchors anchors = new Anchors();
        // A modded model can fail inside visit before popping its stack. Never borrow vanilla's stack.
        PoseStack local = new PoseStack();
        local.last().set(pose.last());
        getParentModel().root().visit(local, anchors);
        boolean helmet = false, chest = false, wings = false;
        if (state instanceof HumanoidRenderState human) {
            helmet = !human.headEquipment.isEmpty();
            chest = !human.chestEquipment.isEmpty();
            wings = chest && human.chestEquipment.has(DataComponents.GLIDER);
        }
        // SubmitNodeCollection copies the final pose at submission. Reset one scratch stack for each attachment.
        for (Display display : list) {
            var a = display.attachment();
            if (a.asset().unloaded) continue;
            PoseStack.Pose anchor = anchors.poses[a.part().ordinal()];
            local.last().set(anchor == null ? pose.last() : anchor);
            if (anchor == null) {
                // A custom rig without a named part still follows the body and interpolated view angles.
                float height = switch (a.part()) {
                    case Head -> state.eyeHeight;
                    case RightLeg, LeftLeg -> state.boundingBoxHeight * 0.22f;
                    case RightHand, LeftHand -> state.boundingBoxHeight * 0.44f;
                    default -> state.boundingBoxHeight * 0.5f;
                };
                float side = switch (a.part()) {
                    case RightHand -> -0.35f;
                    case LeftHand -> 0.35f;
                    case RightLeg -> -0.12f;
                    case LeftLeg -> 0.12f;
                    default -> 0;
                };
                local.translate(side, 1.501f - height / Math.max(0.001f, state.scale), a.part() == Part.Back ? 0.15f : 0);
                if (a.part() == Part.Head) {
                    local.rotateDegrees(Axis.YP, state.yRot);
                    local.rotateDegrees(Axis.XP, state.xRot);
                }
            }
            var opts = a.options();
            ModelPlacement.apply(local, a.part(), opts, helmet, chest, wings);
            int tint = ModelMesh.Material.of(-1, opts.r(), opts.g(), opts.b(), opts.a()).argb();
            a.asset().mesh.batches.forEach((material, batch) -> {
                int color = ARGB.multiply(tint, material.argb());
                if (color >>> 24 == 0) return;
                var texture = a.asset().texture(material.image() + 1);
                if (texture == null) return;
                var frame = display.frame();
                boolean blend = a.asset().mesh.translucent(material, color);
                var pass = blend ? output.order(ModelPlacement.transparentOrder(local.last().pose(), batch.center)) : output;
                var type = blend ? RenderTypes.entityTranslucent(texture) : RenderTypes.entityCutout(texture);
                pass.submitCustomGeometry(local, type, (transform, vertices) -> {
                    if (a.asset().unloaded || ClientFeature.MODELS.disabled()) return;
                    try {
                        if (frame == null || batch.bindings == null) draw(transform, vertices, batch.data, color, light);
                        else drawAnimated(transform, vertices, batch, frame, color, light);
                    } catch (Throwable failure) { ClientFeature.MODELS.fail(failure); }
                });
            });
        }
    }

    static final class Anchors implements ModelPart.Visitor {
        final PoseStack.Pose[] poses = new PoseStack.Pose[Part.values().length];

        @Override
        public void visit(PoseStack.Pose pose, String path, int index, ModelPart.Cube cube) {
            if (index != 0) return;
            Part part = Part.limb(path);
            // A separately animated hand takes precedence over its parent's generic arm endpoint.
            if (part == null || (poses[part.ordinal()] != null && !path.endsWith("_hand"))) return;
            float x = (cube.minX + cube.maxX) / 32f, y = (cube.minY + cube.maxY) / 32f;
            float z = (cube.minZ + cube.maxZ) / 32f;
            if (part == Part.Body) {
                var back = pose.copy();
                back.translate(x, y, cube.maxZ / 16f);
                poses[Part.Back.ordinal()] = back;
            }
            if ((part == Part.RightHand || part == Part.LeftHand) && !path.endsWith("_hand"))
                y = Math.max(y, (cube.maxY - 2) / 16f);
            var anchor = pose.copy();
            anchor.translate(x, y, z);
            poses[part.ordinal()] = anchor;
        }
    }

    static void drawAnimated(PoseStack.Pose pose, VertexConsumer out, ModelMesh.Batch batch, ModelRig.Frame frame,
                             int color, int light) {
        synchronized (batch) {
            float[] positions = batch.deform(frame);
            for (int base = 0; base < batch.bindings.length; base += 3) {
                if (Float.isNaN(positions[base * 6])) continue;
                // The fourth corner repeats the last vertex of each triangle.
                for (int v = 0; v < 4; v++) {
                    int vertex = base + Math.min(v, 2), p = vertex * 6, uv = vertex * ModelMesh.STRIDE + 3;
                    out.addVertex(pose, positions[p], positions[p+1], positions[p+2]).setColor(color)
                        .setUv(batch.data[uv], batch.data[uv+1]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                        .setNormal(pose, positions[p+3], positions[p+4], positions[p+5]);
                }
            }
        }
    }

    static void draw(PoseStack.Pose pose, VertexConsumer out, float[] data, int color, int light) {
        // Entity pipelines use quads. Repeating the final vertex leaves exactly one non-degenerate triangle.
        for (int base = 0; base < data.length; base += 3 * ModelMesh.STRIDE) {
            for (int i = 0; i < 4; i++) {
                int p = base + Math.min(i, 2) * ModelMesh.STRIDE;
                out.addVertex(pose, data[p], data[p+1], data[p+2]).setColor(color)
                    .setUv(data[p+3], data[p+4]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(pose, data[p+5], data[p+6], data[p+7]);
            }
        }
    }
}
