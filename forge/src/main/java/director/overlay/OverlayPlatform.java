package director.overlay;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;

final class OverlayPlatform {
    private OverlayPlatform() {}

    static void push() {
        var stack = RenderSystem.getModelViewStack();
        stack.pushPose();
        stack.setIdentity();
        RenderSystem.applyModelViewMatrix();
    }

    static void pop() {
        RenderSystem.getModelViewStack().popPose();
        RenderSystem.applyModelViewMatrix();
    }

    static void quad() {
        var b = Tesselator.getInstance().getBuilder();
        b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        b.vertex(-0.5f,-0.5f,0).uv(0,0).endVertex();
        b.vertex(0.5f,-0.5f,0).uv(1,0).endVertex();
        b.vertex(0.5f,0.5f,0).uv(1,1).endVertex();
        b.vertex(-0.5f,0.5f,0).uv(0,1).endVertex();
        BufferUploader.drawWithShader(b.end());
    }
}
