package director.overlay;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;

final class OverlayPlatform {
    private OverlayPlatform() {}

    static void push() {
        var stack = RenderSystem.getModelViewStack();
        stack.pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
    }

    static void pop() {
        RenderSystem.getModelViewStack().popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    static void quad() {
        var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        b.addVertex(-0.5f,-0.5f,0).setUv(0,0);
        b.addVertex(0.5f,-0.5f,0).setUv(1,0);
        b.addVertex(0.5f,0.5f,0).setUv(1,1);
        b.addVertex(-0.5f,0.5f,0).setUv(0,1);
        BufferUploader.drawWithShader(b.buildOrThrow());
    }
}
