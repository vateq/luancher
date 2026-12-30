package net.minecraft.world.entity.ai.attributes;

import net.minecraft.core.Holder;

/** Distinct identities for the lazily loaded player attributes, without the global registry. */
public class Attributes {
    public static final Holder<Attribute> MOVEMENT_SPEED = Holder.direct(new Attribute()), STEP_HEIGHT = Holder.direct(new Attribute()),
        JUMP_STRENGTH = Holder.direct(new Attribute()), GRAVITY = Holder.direct(new Attribute()), BLOCK_INTERACTION_RANGE = Holder.direct(new Attribute()),
        ENTITY_INTERACTION_RANGE = Holder.direct(new Attribute()), SAFE_FALL_DISTANCE = Holder.direct(new Attribute());
}
