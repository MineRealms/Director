package director.capture;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import director.camera.internal.CameraState;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import java.io.IOException;
import static net.minecraft.commands.Commands.*;

/** Keep the physical window intact. Only the framebuffer is supersized. */
public final class CaptureSize {
    private static int targetW,targetH,aa=1;
    private static float focus=8,aperture,shutter;
    private static boolean recording,resized;
    private static CameraState.Sample previous;
    private static Matrix4f previousVP;
    private CaptureSize(){}
    private static int update(Runnable action){
        if(!recording)action.run();
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal(recording?"请先结束录制":
            "Director  "+(targetW==0?"窗口":targetW+"×"+targetH)+"   SSAA ×"+(aa*aa)+"   焦距 "+focus+" m   模糊半径 "+aperture+" px   快门 "+shutter+"°"));
        return recording?0:1;
    }
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root){
        var cmd=literal("optics").executes(c->update(()->{}));
        cmd.then(literal("reset").executes(c->update(()->{targetW=targetH=0;aa=1;aperture=shutter=0;focus=8;})));
        for(int y:new int[]{0,720,1080,1440,2160}){
            cmd.then(literal(y==0?"window":y==2160?"4k":y+"p")
                .executes(c->update(()->{targetH=y;targetW=y*16/9;})));
        }
        cmd.then(literal("ssaa").then(literal("4x").executes(c->update(()->aa=2)))
            .then(literal("off").executes(c->update(()->aa=1))));
        cmd.then(literal("focus").then(argument("distance",FloatArgumentType.floatArg(.05f,10000))
            .then(argument("radius",FloatArgumentType.floatArg(0,32)).executes(c->update(()->{
                focus=FloatArgumentType.getFloat(c,"distance");aperture=FloatArgumentType.getFloat(c,"radius");})))));
        cmd.then(literal("shutter").then(argument("degrees",FloatArgumentType.floatArg(0,360))
            .executes(c->update(()->shutter=FloatArgumentType.getFloat(c,"degrees")))));
        root.then(cmd);
    }
    public static void begin(Minecraft mc,String mode)throws IOException{
        if(recording)throw new IOException("Already capturing");
        int w=(targetW==0?mc.getMainRenderTarget().width:targetW)*aa;
        int h=(targetH==0?mc.getMainRenderTarget().height:targetH)*aa;
        int limit=GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        if(w>limit||h>limit||w>8192||h>4320||w<2||h<2)throw new IOException("录制尺寸超过显卡或 8192 × 4320 限制");
        if(aa>1 && mode.equals("png"))
            throw new IOException("4× SSAA 仅支持视频，导出 PNG 前请用 /director optics ssaa off");
        if((shutter>0||aperture>0)&&!mode.equals("gpu")&&!mode.equals("auto")&&!mode.equals("hdr"))
            throw new IOException("请用 movie gpu 或 hdr 录制，或先 /director optics reset");
        recording=true;
        GpuMovie.supersample=aa;GpuMovie.focus=focus;GpuMovie.aperture=aperture;GpuMovie.shutter=shutter/360;
        if(w!=mc.getMainRenderTarget().width||h!=mc.getMainRenderTarget().height){
            resized=true;
            mc.getWindow().setWidth(w);mc.getWindow().setHeight(h);mc.resizeDisplay();
        }
    }
    public static void frame(Minecraft mc){
        if(aperture<=0 && shutter<=0)return;
        GpuMovie.depth=mc.getMainRenderTarget().getDepthTextureId();
        GpuMovie.farPlane=Math.max(2,mc.gameRenderer.getDepthFar());
        var s=CameraState.recorded();
        GpuMovie.motion=null;
        if(s==null){previous=null;return;}
        float aspect=(float)mc.getMainRenderTarget().width/mc.getMainRenderTarget().height;
        // Camera-relative transforms avoid precision loss near the world border.
        Matrix4f vp=new Matrix4f().perspective((float)Math.toRadians(s.fov()),aspect,.05f,GpuMovie.farPlane)
            .rotateZ((float)Math.toRadians(s.roll())).rotateX((float)Math.toRadians(s.pitch()))
            .rotateY((float)Math.toRadians(s.yaw()+180));
        if(previous!=null && previous.level()==s.level() && !director.Studio.crossedEdit()){
            var offset=s.position().subtract(previous.position());
            double angle=Math.IEEEremainder(s.yaw()-previous.yaw(),360);
            if(offset.lengthSqr()<64 && Math.abs(angle)<24 && Math.abs(s.pitch()-previous.pitch())<24
                    && Math.abs(previous.fov()-s.fov())<15 && Math.abs(Math.IEEEremainder(s.roll()-previous.roll(),360))<24)
                GpuMovie.motion=previousVP.translate((float)offset.x,(float)offset.y,(float)offset.z)
                    .mul(new Matrix4f(vp).invert()).get(new float[16]);
        }
        previous=s;previousVP=vp;
    }
    public static void restore(Minecraft mc){
        previous=null;previousVP=null;GpuMovie.motion=null;GpuMovie.depth=0;GpuMovie.supersample=1;
        GpuMovie.shutter=GpuMovie.aperture=0;recording=false;
        if(!resized)return;
        resized=false;
        int[] w={0},h={0};var window=mc.getWindow();
        GLFW.glfwGetFramebufferSize(window.getWindow(),w,h);
        window.setWidth(Math.max(1,w[0]));window.setHeight(Math.max(1,h[0]));mc.resizeDisplay();
    }
}
