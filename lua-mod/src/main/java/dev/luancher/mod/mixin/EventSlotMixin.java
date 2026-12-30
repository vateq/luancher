package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.Events;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** EventService.OnSlotChange: the selected hotbar slot changes (scroll, number keys, code). */
@Mixin(Inventory.class)
public abstract class EventSlotMixin {
    @Inject(method = "setSelectedSlot", at = @At("HEAD"), cancellable = true)
    private void luancher$slot(int slot, CallbackInfo ci) {
        if (ClientFeature.SLOT.disabled()) return;
        try {
            if (!ClientFeature.onClientThread()) return;
            Inventory self = (Inventory) (Object) this;
            var p = Minecraft.getInstance().player;
            if (p == null || self != p.getInventory() || slot == self.getSelectedSlot() || !Events.active()) return;
            if (Events.fire("slot_change", true, () -> self.setSelectedSlot(slot),
                    Events.data("slot", (double) (slot + 1), "from", (double) (self.getSelectedSlot() + 1)))) ci.cancel();
        } catch (Throwable failure) { ClientFeature.SLOT.fail(failure); }
    }
}
