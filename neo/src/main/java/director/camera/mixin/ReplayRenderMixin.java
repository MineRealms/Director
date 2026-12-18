package director.camera.mixin;

import director.replay.ReplayEngine;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=GameRenderer.class,remap=false)
abstract class ReplayRenderMixin {
    @Inject(method={"renderLevel"},at=@At("HEAD"),remap=false)
    private void director$enterReplay(CallbackInfo ci){ReplayEngine.beforeRender();}
    @Inject(method={"renderLevel"},at=@At("RETURN"),remap=false)
    private void director$leaveReplay(CallbackInfo ci){ReplayEngine.afterRender();}
}
