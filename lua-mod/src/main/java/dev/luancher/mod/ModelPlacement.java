package dev.luancher.mod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import static dev.luancher.mod.ModelApi.Part;

/** Apply model-space offsets to a copy of the already animated and scaled vanilla anchor. */
final class ModelPlacement {
    private ModelPlacement() {}

    static boolean visible(ModelApi.Options opts, boolean sleeping, boolean firstPerson) {
        return !(sleeping && opts.hideWhenSleeping() || firstPerson && opts.hideInFirstPerson());
    }

    static void apply(PoseStack pose, Part part, ModelApi.Options opts, boolean helmet, boolean chest, boolean wings) {
        // Equipment clearance is optional, in model pixels. It inherits the same crouch/swim/baby transforms.
        if (opts.fitEquipment()) {
            if (part == Part.Head && helmet) pose.translate(0, -1 / 16f, 0);
            if (part == Part.Back && chest) pose.translate(0, 0, (wings ? 3 : 1) / 16f);
        }
        pose.scale(1, -1, -1);
        pose.translate(opts.ox(), opts.oy(), opts.oz());
        pose.rotateDegrees(Axis.ZP, opts.rz());
        pose.rotateDegrees(Axis.YP, opts.ry());
        pose.rotateDegrees(Axis.XP, opts.rx());
        pose.scale(opts.scale(), opts.scale(), opts.scale());
    }

    /** Opaque geometry uses order zero. Limit extra render buckets even with thousands of batches. */
    static int transparentOrder(Matrix4fc pose, Vector3f center) {
        float distance = pose.transformPosition(center, new Vector3f()).length();
        return 1 + (int) (63 * (8 / (8 + distance)));
    }
}
