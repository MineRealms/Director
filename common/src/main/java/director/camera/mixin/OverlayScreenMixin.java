package director.camera.mixin;

import director.overlay.OverlayRenderer;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Screen.class, remap=false)
abstract class OverlayScreenMixin {
    // 1.21 containers override renderBackground, then call the vanilla translucent gradient directly.
    @Inject(method={"renderBackground", "m_280273_", "renderTransparentBackground", "renderBlurredBackground"},
            at=@At("HEAD"), cancellable=true, remap=false)
    private void director$transparentBackdrop(CallbackInfo ci) {
        if (OverlayRenderer.canvas()!=null) ci.cancel();
    }
}
