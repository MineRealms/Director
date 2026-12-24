package director.camera.mixin;

import director.overlay.OverlayRenderer;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Minecraft.class, remap=false)
abstract class OverlayClientMixin {
    @Inject(method={"setScreen","m_91152_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$blockScreenRedirect(CallbackInfo ci) {
        if (OverlayRenderer.canvas()!=null)
            throw new IllegalStateException("离屏界面尝试打开游戏菜单，请使用 /director gui grab 抓取");
    }
}
