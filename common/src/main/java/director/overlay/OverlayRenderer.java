package director.overlay;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import director.camera.internal.CameraState;
import director.timeline.Overlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.*;
import java.util.function.Supplier;

/** Client/render thread only. A filmed screen never becomes Minecraft.screen. */
public final class OverlayRenderer {
    public record Canvas(int width, int height, int scale) {
        int pixels() { return width*height*scale*scale; }
    }
    private static Canvas current;
    private static boolean initializingInventory;
    public static Canvas canvas() { return current!=null && RenderSystem.isOnRenderThread() ? current : null; }
    public static boolean initializingInventory() { return initializingInventory && canvas()!=null; }

    private static final int BUDGET = 12*1024*1024;
    private final Map<Canvas,TextureTarget> pool = new LinkedHashMap<>(8,.75f,true);
    private final Map<Overlay,Screen> screens = new IdentityHashMap<>();
    private final Map<String,TextureTarget> grabs = new LinkedHashMap<>();
    private Map<String,Supplier<?>> factories = Map.of();
    private String pending;

    public void reload(Map<String,Supplier<?>> guis) {
        release();
        factories = guis;
    }

    public void release() {
        screens.clear();
        pool.values().forEach(TextureTarget::destroyBuffers);
        pool.clear();
    }

    public void clearGrabs() {
        pending = null;
        grabs.values().forEach(TextureTarget::destroyBuffers);
        grabs.clear();
    }

    public Set<String> names() {
        var names = new TreeSet<>(factories.keySet());
        names.add("inventory");
        names.addAll(grabs.keySet());
        return names;
    }

    public Screen create(Minecraft mc, String name) {
        if ("inventory".equals(name)) return new InventoryScreen(mc.player);
        Supplier<?> factory = factories.get(name);
        if (factory==null) throw new IllegalArgumentException("GUI 未注册  "+name);
        if (!(factory.get() instanceof Screen screen) || screen==mc.screen)
            throw new IllegalArgumentException("GUI 工厂必须返回新的 Screen  "+name);
        return screen;
    }

    public void arm(String id) {
        if (!id.matches("[a-z0-9_-]{1,64}")) throw new IllegalArgumentException("抓取名称请使用小写字母、数字、_ 或 -");
        pending = "grab:"+id;
    }

    /** Repaint the already initialized menu once. Never reinitialize, close or retain it. */
    public String grab(Minecraft mc) {
        Screen screen = mc.screen;
        if (pending==null || screen==null || screen instanceof ChatScreen || mc.getOverlay()!=null) return null;
        String name = pending;
        pending = null;
        if (screen.width<1 || screen.height<1 || screen.width>4096 || screen.height>4096)
            throw new IllegalStateException("请先提高游戏 GUI 缩放再抓取");
        var size = size(screen.width,screen.height,(int)Math.ceil(mc.getWindow().getGuiScale()));
        long used = grabs.entrySet().stream().filter(e -> !e.getKey().equals(name))
                .mapToLong(e -> (long)e.getValue().width*e.getValue().height).sum();
        if (used+size.pixels()>BUDGET || (grabs.size()>=8 && !grabs.containsKey(name)))
            throw new IllegalStateException("抓取缓存已满，请先 /director gui clear");
        var state = new State();
        TextureTarget target = null;
        try {
            target = allocate(size);
            paint(mc,target,size,screen,null);
            TextureTarget old = grabs.put(name,target);
            target = null;
            if (old!=null) old.destroyBuffers();
            return name;
        } finally {
            if (target!=null) target.destroyBuffers();
            state.restore(mc);
        }
    }

    public void render(Minecraft mc, List<Overlay.Frame> frames, Vec3 origin) {
        var camera = CameraState.recorded();
        if (frames.isEmpty() || camera==null) {
            screens.clear();
            return;
        }
        if (frames.size()>64) throw new IllegalArgumentException("同时显示的叠加层超过 64 个");
        var main = mc.getMainRenderTarget();
        var pos = camera.position();
        var state = new State();
        try {
            var visible = Collections.newSetFromMap(new IdentityHashMap<Overlay,Boolean>());
            long pixels = 0;
            for (var frame : frames) {
                Overlay cue = frame.layer();
                Matrix4f matrix = Projection.matrix(frame,main.width,main.height,pos.x,pos.y,pos.z,
                        camera.yaw(),camera.pitch(),camera.roll(),camera.fov(),origin.x,origin.y,origin.z);
                if (!matrix.testAab(-.5f,-.5f,0,.5f,.5f,0)) continue;
                boolean grabbed = cue.gui()!=null && cue.gui().startsWith("grab:");
                if (grabbed) {
                    TextureTarget grab = grabs.get(cue.gui());
                    if (grab==null) throw new IllegalStateException("请先 /director gui grab "+cue.gui().substring(5));
                    // A live menu may come from a different window aspect. Fit it without stretching text.
                    float ratio = (float)grab.width/grab.height*cue.height()/cue.width();
                    Matrix4f fit = new Matrix4f(matrix).scale(Math.min(1,ratio),Math.min(1,1/ratio),1);
                    composite(mc,grab,fit,frame.alpha());
                    if (cue.draw().isEmpty()) continue;
                }
                int auto = Math.max(2,(int)Math.ceil(main.height/540.0));
                Canvas size = size(cue.width(),cue.height(),cue.resolution()==0 ? auto : cue.resolution());
                pixels += size.pixels();
                if (pixels>4L*BUDGET) throw new IllegalStateException("叠加层过多，请降低 resolution 或缩小 canvas");
                TextureTarget target = scratch(size);
                visible.add(cue);
                paint(mc,target,size,null,frame);
                composite(mc,target,matrix,frame.alpha());
            }
            screens.keySet().retainAll(visible);
        } finally {
            state.restore(mc);
        }
    }

    private static Canvas size(int width,int height,int desired) {
        int scale = Math.min(4,Math.max(1,desired));
        while (scale>1 && ((long)width*height*scale*scale>8388608 || Math.max(width,height)*scale>4096)) scale--;
        return new Canvas(width,height,scale);
    }

    private static TextureTarget allocate(Canvas size) {
        var target = new TextureTarget(size.width*size.scale,size.height*size.scale,true,Minecraft.ON_OSX);
        target.setFilterMode(GL11.GL_LINEAR);
        target.setClearColor(0,0,0,0);
        return target;
    }

    private TextureTarget scratch(Canvas size) {
        TextureTarget found = pool.get(size);
        if (found!=null) return found;
        int used = pool.keySet().stream().mapToInt(Canvas::pixels).sum();
        var it = pool.entrySet().iterator();
        while (it.hasNext() && (used+size.pixels()>BUDGET || pool.size()>=8)) {
            var oldest = it.next();
            used -= oldest.getKey().pixels();
            oldest.getValue().destroyBuffers();
            it.remove();
        }
        var target = allocate(size);
        pool.put(size,target);
        return target;
    }

    private void paint(Minecraft mc,TextureTarget target,Canvas size,Screen source,Overlay.Frame frame) {
        RenderSystem.disableScissor();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1,1,1,1);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0,size.width,size.height,0,1000,21000),
                VertexSorting.ORTHOGRAPHIC_Z);
        OverlayPlatform.push();
        current = size;
        try {
            RenderSystem.getModelViewStack().translate(0,0,-11000);
            RenderSystem.applyModelViewMatrix();
            var buffers = mc.renderBuffers().bufferSource();
            if (frame!=null && frame.layer().gui()!=null && !frame.layer().gui().startsWith("grab:")) {
                source = screens.computeIfAbsent(frame.layer(),cue -> {
                    var screen = create(mc,cue.gui());
                    initializingInventory = screen instanceof InventoryScreen;
                    try { screen.init(mc,size.width,size.height); }
                    finally { initializingInventory = false; }
                    return screen;
                });
            }
            if (source!=null) {
                var graphics = new GuiGraphics(mc,buffers);
                // InventoryScreen uses the pointer to aim the player model. Look straight ahead.
                if (source instanceof InventoryScreen)
                    source.render(graphics,size.width/2-37,size.height/2-8,0);
                else source.render(graphics,-10000,-10000,0);
                graphics.flush();
            }
            if (frame!=null && !frame.layer().draw().isEmpty()) {
                // Containers use a wide Z range. Marks must always appear in front of their GUI.
                target.bindWrite(true);
                RenderSystem.disableScissor();
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT,Minecraft.ON_OSX);
                RenderSystem.setShaderColor(1,1,1,1);
                RenderSystem.defaultBlendFunc();
                var graphics = new GuiGraphics(mc,buffers);
                Annotations.paint(graphics,mc.font,frame);
                graphics.flush();
            }
        } finally {
            current = null;
            OverlayPlatform.pop();
        }
    }

    private static void composite(Minecraft mc, TextureTarget target, Matrix4f projection, double alpha) {
        mc.getMainRenderTarget().bindWrite(true);
        RenderSystem.disableScissor();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        // The transparent target already contains premultiplied RGB.
        RenderSystem.blendFuncSeparate(GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
        RenderSystem.setProjectionMatrix(projection,VertexSorting.DISTANCE_TO_ORIGIN);
        RenderSystem.setShader(net.minecraft.client.renderer.GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0,target.getColorTextureId());
        float a = (float)alpha;
        RenderSystem.setShaderColor(a,a,a,a);
        OverlayPlatform.quad();
    }

    private static final class State {
        private final float[] color = RenderSystem.getShaderColor().clone();
        private final int texture = RenderSystem.getShaderTexture(0);
        private final int[] scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST) ? new int[4] : null;
        private final int srcRgb = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_RGB);
        private final int dstRgb = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_RGB);
        private final int srcAlpha = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_ALPHA);
        private final int dstAlpha = GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_ALPHA);
        private final net.minecraft.client.renderer.ShaderInstance shader = RenderSystem.getShader();
        private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST), cull = GL11.glIsEnabled(GL11.GL_CULL_FACE),
                blend = GL11.glIsEnabled(GL11.GL_BLEND), mask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);

        State() {
            if (scissor!=null) GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,scissor);
            RenderSystem.backupProjectionMatrix();
            OverlayPlatform.push();
        }

        void restore(Minecraft mc) {
            mc.getMainRenderTarget().bindWrite(true);
            OverlayPlatform.pop();
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderTexture(0,texture);
            RenderSystem.setShaderColor(color[0],color[1],color[2],color[3]);
            if (scissor!=null) RenderSystem.enableScissor(scissor[0],scissor[1],scissor[2],scissor[3]);
            else RenderSystem.disableScissor();
            RenderSystem.depthMask(mask);
            RenderSystem.blendFuncSeparate(srcRgb,dstRgb,srcAlpha,dstAlpha);
            if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
            if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
        }
    }
}
