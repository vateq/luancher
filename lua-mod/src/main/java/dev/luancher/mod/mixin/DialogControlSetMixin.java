package dev.luancher.mod.mixin;

import dev.luancher.mod.ClientFeature;
import dev.luancher.mod.DialogsApi;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.dialog.DialogControlSet;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.action.Action;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;

/** DialogService: remembers the buttons and inputs a dialog screen builds, so scripts can use them. */
@Mixin(DialogControlSet.class)
public abstract class DialogControlSetMixin {
    @Shadow @Final private DialogScreen<?> screen;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void luancher$init(DialogScreen<?> s, CallbackInfo ci) {
        if (ClientFeature.DIALOGS.disabled()) return;
        try {
            DialogsApi.onControlSet(s, (DialogControlSet) (Object) this);
        } catch (Throwable failure) { ClientFeature.DIALOGS.fail(failure); }
    }

    @Inject(method = "createActionButton", at = @At("HEAD"))
    private void luancher$button(ActionButton b, CallbackInfoReturnable<Button.Builder> cir) {
        if (ClientFeature.DIALOGS.disabled()) return;
        try {
            DialogsApi.onButton(screen, b);
        } catch (Throwable failure) { ClientFeature.DIALOGS.fail(failure); }
    }

    @Inject(method = "lambda$addInput$0", at = @At("HEAD"))
    private void luancher$input(String key, Consumer<LayoutElement> add, LayoutElement e, Action.ValueGetter g, CallbackInfo ci) {
        if (ClientFeature.DIALOGS.disabled()) return;
        try {
            DialogsApi.onInput(screen, key, e, g);
        } catch (Throwable failure) { ClientFeature.DIALOGS.fail(failure); }
    }
}
