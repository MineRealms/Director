package director.camera.mixin;

import com.mojang.blaze3d.platform.Window;
import director.overlay.OverlayRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla scissor rectangles and GUI helpers read the window, not Screen.width.
 * Official names on NeoForge and development clients, SRG aliases on Forge. */
@Mixin(value=Window.class, remap=false)
abstract class OverlayWindowMixin {
    @Inject(method={"getGuiScaledWidth", "m_85445_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$getGuiScaledWidth(CallbackInfoReturnable<Integer> cir) {
        var size = OverlayRenderer.canvas();
        if (size!=null) cir.setReturnValue(size.width());
    }

    @Inject(method={"getGuiScaledHeight", "m_85446_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$getGuiScaledHeight(CallbackInfoReturnable<Integer> cir) {
        var size = OverlayRenderer.canvas();
        if (size!=null) cir.setReturnValue(size.height());
    }

    @Inject(method={"getGuiScale", "m_85449_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$getGuiScale(CallbackInfoReturnable<Double> cir) {
        var size = OverlayRenderer.canvas();
        if (size!=null) cir.setReturnValue((double)size.scale());
    }

    @Inject(method={"getWidth", "m_85441_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$getWidth(CallbackInfoReturnable<Integer> cir) {
        var size = OverlayRenderer.canvas();
        if (size!=null) cir.setReturnValue(size.width()*size.scale());
    }

    @Inject(method={"getHeight", "m_85442_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$getHeight(CallbackInfoReturnable<Integer> cir) {
        var size = OverlayRenderer.canvas();
        if (size!=null) cir.setReturnValue(size.height()*size.scale());
    }
}
