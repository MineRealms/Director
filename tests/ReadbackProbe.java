package director.capture;

import java.nio.ByteBuffer;
import java.nio.file.*;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11C.*;

/** Run manually with LWJGL 3 and FFmpeg: ReadbackProbe <new dir> <cpu|amf|vaapi|videotoolbox>. */
public final class ReadbackProbe {
    public static void main(String[] args) throws Exception {
        var root=Files.createDirectories(Path.of(args[0]));
        if(!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
        glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT,GLFW_TRUE);
        long window=glfwCreateWindow(64,64,"Director readback",0,0);
        if(window==0) throw new AssertionError("OpenGL 3.2");
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER));
            int tex=glGenTextures();
            glBindTexture(GL_TEXTURE_2D,tex);
            int w=640,h=360;
            ByteBuffer rgba=ByteBuffer.allocateDirect(w*h*4);
            GpuMovie.supersample=2;
            for(boolean sync:new boolean[]{false,true}) {
                System.setProperty("director.syncRead",Boolean.toString(sync));
                Path out=root.resolve(sync?"sync.mp4":"pbo.mp4");
                try(var recorder=new MovieRecorder(out,w,h,30,args[1])) {
                    if(!recorder.encoder().equals(args[1])) throw new AssertionError(recorder.encoder());
                    for(int frame=0;frame<12;frame++) {
                        rgba.clear();
                        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
                            boolean green=x/48==frame;
                            rgba.putInt(green?0x00ff00ff:y<h/2?0x0000ffff:0xff0000ff);
                        }
                        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,rgba.flip());
                        recorder.capture(tex,w,h);
                    }
                    recorder.finish();
                }
                if(glGetError()!=GL_NO_ERROR) throw new AssertionError("GL error");
                var proc=new ProcessBuilder("ffmpeg","-v","error","-i",out.toString(),
                        "-pix_fmt","rgb24","-f","rawvideo","-").redirectError(ProcessBuilder.Redirect.INHERIT).start();
                byte[] frames=proc.getInputStream().readAllBytes();
                int stride=320*180*3;
                if(proc.waitFor()!=0 || frames.length!=12*stride) throw new AssertionError("Wrong video dimensions/count");
                for(int i=0;i<12;i++){
                    int base=i*stride;
                    if((frames[base+(i*24+12)*3+1]&255)<175 || (frames[base+300*3]&255)<175
                            || (frames[base+(179*320+300)*3+2]&255)<175)
                        throw new AssertionError("Wrong color, orientation or frame order at "+i);
                }
                System.out.println(out+" 4x SSAA: 12 frames, orientation and moving stripe passed");
            }
            glDeleteTextures(tex);
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
