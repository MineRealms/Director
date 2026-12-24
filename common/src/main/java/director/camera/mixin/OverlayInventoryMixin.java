package director.camera.mixin;

import director.overlay.OverlayRenderer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=MultiPlayerGameMode.class, remap=false)
abstract class OverlayInventoryMixin {
    // InventoryScreen.init would otherwise replace the real menu with CreativeModeInventoryScreen.
    @Inject(method={"hasInfiniteItems","m_105290_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$preventCreativeRedirect(CallbackInfoReturnable<Boolean> cir) {
        if (OverlayRenderer.initializingInventory()) cir.setReturnValue(false);
    }
}
