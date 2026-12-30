package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** EventService: attack, break, place / interact, use item, drop and inventory clicks, before they happen. */
@Mixin(MultiPlayerGameMode.class)
public abstract class EventGameModeMixin {
    private static MultiPlayerGameMode gm() { return Minecraft.getInstance().gameMode; }

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void luancher$attack(Player player, Entity target, CallbackInfo ci) {
        if (ClientFeature.INTERACT.disabled()) return;
        try {
            if (!Events.active()) return;
            if (Events.fire("attack", true, () -> gm().attack(player, target), Events.data("entity", (double) target.getId()))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.INTERACT.fail(failure); }
    }

    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void luancher$startBreak(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (ClientFeature.BREAK.disabled()) return;
        try {
            if (Events.onBreak(pos, face)) cir.setReturnValue(false);
        } catch (Throwable failure) { ClientFeature.BREAK.fail(failure); }
    }

    @Inject(method = "continueDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void luancher$continueBreak(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (ClientFeature.BREAK.disabled()) return;
        try {
            if (Events.onBreak(pos, face)) cir.setReturnValue(false);
        } catch (Throwable failure) { ClientFeature.BREAK.fail(failure); }
    }

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void luancher$useOn(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        if (ClientFeature.INTERACT.disabled()) return;
        try {
            if (!Events.active()) return;
            BlockPos pos = hit.getBlockPos();
            boolean place = player.getItemInHand(hand).getItem() instanceof BlockItem;
            var d = place ? Events.block(pos.relative(hit.getDirection()), "ax", (double) pos.getX(), "ay", (double) pos.getY(), "az", (double) pos.getZ())
                          : Events.block(pos);
            d.put("face", hit.getDirection().getName());
            d.put("hand", hand == InteractionHand.MAIN_HAND ? "main" : "off");
            if (Events.fire(place ? "place" : "interact", true, () -> gm().useItemOn(player, hand, hit), d)) cir.setReturnValue(InteractionResult.FAIL);
        } catch (Throwable failure) { ClientFeature.INTERACT.fail(failure); }
    }

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true)
    private void luancher$interact(Player player, Entity target, EntityHitResult hit, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (ClientFeature.INTERACT.disabled()) return;
        try {
            if (!Events.active()) return;
            if (Events.fire("interact_entity", true, () -> gm().interact(player, target, hit, hand),
                    Events.data("entity", (double) target.getId(), "hand", hand == InteractionHand.MAIN_HAND ? "main" : "off")))
                cir.setReturnValue(InteractionResult.FAIL);
        } catch (Throwable failure) { ClientFeature.INTERACT.fail(failure); }
    }

    @Inject(method = "useItem", at = @At("HEAD"), cancellable = true)
    private void luancher$useItem(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (ClientFeature.INTERACT.disabled()) return;
        try {
            if (!Events.active() || player.getItemInHand(hand).isEmpty()) return;
            if (Events.fire("use_item", true, () -> gm().useItem(player, hand), Events.data("slot", Events.slotOf(hand))))
                cir.setReturnValue(InteractionResult.FAIL);
        } catch (Throwable failure) { ClientFeature.INTERACT.fail(failure); }
    }

    @Inject(method = "dropItem", at = @At("HEAD"), cancellable = true)
    private void luancher$drop(LocalPlayer player, boolean all, CallbackInfo ci) {
        if (ClientFeature.INVENTORY.disabled()) return;
        try {
            if (!Events.active() || player.getInventory().getSelectedItem().isEmpty()) return;
            if (Events.fire("drop", true, () -> gm().dropItem(player, all), Events.data("slot", Events.slotOf(InteractionHand.MAIN_HAND), "all", all))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.INVENTORY.fail(failure); }
    }

    @Inject(method = "handleContainerInput", at = @At("HEAD"), cancellable = true)
    private void luancher$click(int containerId, int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (ClientFeature.INTERACT.disabled()) return;
        try {
            if (!Events.active()) return;
            if (Events.fire("inventory_click", true, () -> gm().handleContainerInput(containerId, slot, button, input, player),
                    Events.data("slot", (double) (slot + 1), "button", (double) (button + 1), "action", input.name().toLowerCase(), "containerId", (double) containerId)))
                ci.cancel();
        } catch (Throwable failure) { ClientFeature.INTERACT.fail(failure); }
    }
}
