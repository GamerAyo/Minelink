package minelink.mixin;

import minelink.MineLink;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class RenderMixin {
    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private void minelink$frame(CallbackInfo ci) {
        MineLink.afterRender();
    }
}
