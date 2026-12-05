package dev.luancher.mod.mixin;

import com.mojang.authlib.services.ProfileResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.concurrent.CompletableFuture;

/** Lets AccountService change the offline account name in the main menu. */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Mutable
    @Accessor("user")
    void luancher$setUser(User user);

    @Mutable
    @Accessor("profileFuture")
    void luancher$setProfileFuture(CompletableFuture<ProfileResult> future);

    /** PlayerService.SetFastPlace: the 4-tick wait between right clicks while holding use. */
    @Accessor("rightClickDelay")
    void luancher$setRightClickDelay(int ticks);

    /** EventService: a cancelled click runs again (UnCancelEvent). */
    @Invoker("startAttack") boolean luancher$startAttack();
    @Invoker("startUseItem") void luancher$startUseItem();
    @Invoker("pickBlockOrEntity") void luancher$pickBlockOrEntity();

    /** UserInputService.SetMenuInput: the key bindings are handled while a window is open (MenuInputMixin). */
    @Accessor("missTime") void luancher$setMissTime(int ticks);
    @Invoker("handleKeybinds") void luancher$handleKeybinds();
}
