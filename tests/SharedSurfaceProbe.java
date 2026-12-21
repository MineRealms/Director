package director.capture;

import java.nio.ByteBuffer;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL32C.*;
import org.lwjgl.opengl.GL;

/** Test the exact GL handoff on ordinary textures without needing an Apple or AMD driver. */
public final class SharedSurfaceProbe {
    public static void main(String[] args) throws Exception {
        if(!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
        glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT,GLFW_TRUE);
        long window=glfwCreateWindow(64,64,"Shared surface probe",0,0);
        try {
            if(window==0) throw new AssertionError("Cannot create OpenGL context");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            for(int target:new int[]{GL_TEXTURE_2D,GL_TEXTURE_RECTANGLE})
                for(int scale:new int[]{1,2}) verify(target,scale);
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void verify(int target,int scale) throws Exception {
        int src=glGenTextures(), dst=glGenTextures(), read=glGenFramebuffers(), draw=glGenFramebuffers();
        try(var transfer=new SharedSurface(16*scale,8*scale,scale,target==GL_TEXTURE_RECTANGLE)) {
            var data=ByteBuffer.allocateDirect(16*8*scale*scale*4);
            for(int y=0;y<8*scale;y++) for(int x=0;x<16*scale;x++) {
                data.put((byte)(x/scale*10)).put((byte)(y/scale*30)).put((byte)97).put((byte)255);
            }
            glBindTexture(GL_TEXTURE_2D,src);
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,16*scale,8*scale,0,GL_RGBA,GL_UNSIGNED_BYTE,data.flip());
            glBindTexture(target,dst);
            glTexImage2D(target,0,GL_RGBA8,16,8,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
            glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);
            glEnable(GL_SCISSOR_TEST);
            glScissor(0,0,1,1);
            glEnable(GL_FRAMEBUFFER_SRGB);
            transfer.transfer(0,dst);
            transfer.transfer(src,dst);
            if(glGetInteger(GL_READ_FRAMEBUFFER_BINDING)!=read || glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)!=draw
                    || !glIsEnabled(GL_SCISSOR_TEST) || !glIsEnabled(GL_FRAMEBUFFER_SRGB))
                throw new AssertionError("OpenGL state leak");
            var result=ByteBuffer.allocateDirect(16*8*4);
            glGetTexImage(target,0,GL_RGBA,GL_UNSIGNED_BYTE,result);
            for(int y=0;y<8;y++) for(int x=0;x<16;x++)
                if((result.get()&255)!=x*10 || (result.get()&255)!=(7-y)*30
                        || result.get()!=97 || (result.get()&255)!=255) throw new AssertionError("Pixel "+x+","+y);
            if(glGetError()!=GL_NO_ERROR) throw new AssertionError("GL error");
            System.out.println("Shared GL "+target+" at "+scale+"x per axis: pixels and state passed");
        } finally {
            glDeleteFramebuffers(read);
            glDeleteFramebuffers(draw);
            glDeleteTextures(src);
            glDeleteTextures(dst);
        }
    }
}
