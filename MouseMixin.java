package minelink.mixin;

import minelink.MineLink;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MouseHandler.class)
public class MouseMixin {
    /** Lets mining keep working while the PC's own mouse is not captured. */
    @Inject(method = "isMouseGrabbed", at = @At("HEAD"), cancellable = true)
    private void minelink$grabbed(CallbackInfoReturnable<Boolean> cir) {
        if (MineLink.remoteActive() && net.minecraft.client.Minecraft.getInstance().gui.screen() == null) cir.setReturnValue(true);
    }
}
