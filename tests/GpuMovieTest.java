package director.capture;
import java.nio.file.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL43C.*;
import org.lwjgl.opengl.GL;
public final class GpuMovieTest {
    public static void main(String[] args)throws Exception{
        if(!glfwInit())throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long win=glfwCreateWindow(64,64,"Director GPU probe",0,0);
        try{
            glfwMakeContextCurrent(win);GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER));
            int w=Integer.parseInt(args[1]),h=Integer.parseInt(args[2]),n=Integer.parseInt(args[3]);
            GpuMovie.supersample=Integer.parseInt(args[4]);
            int texture=glGenTextures();
            glBindTexture(GL_TEXTURE_2D,texture);
            glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA16F,w,h);
            int fb=glGenFramebuffers();glBindFramebuffer(GL_FRAMEBUFFER,fb);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
            if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new AssertionError();
            for(boolean hdr:new boolean[]{false,true}){
                Path movie=Path.of(args[0],hdr?"hdr.mp4":"gpu.mp4");
                try(GpuMovie capture=new GpuMovie(movie,w,h,30,hdr)){
                    glEnable(GL_SCISSOR_TEST);
                    for(int i=0;i<n;i++){
                        glScissor(0,0,w,h);glClearColor(0,0,1,1);glClear(GL_COLOR_BUFFER_BIT);
                        glScissor(0,h/2,w,h/2);glClearColor(1,0,0,1);glClear(GL_COLOR_BUFFER_BIT);
                        glScissor(i*w/n,0,w/12,h);glClearColor(0,1,0,1);glClear(GL_COLOR_BUFFER_BIT);
                        if(hdr){
                            glScissor(w/2,h*3/4,w/4,h/4);glClearColor(1,1,1,1);glClear(GL_COLOR_BUFFER_BIT);
                            glScissor(w*3/4,h*3/4,w/4,h/4);glClearColor(4,4,4,1);glClear(GL_COLOR_BUFFER_BIT);
                        }
                        capture.capture(texture);
                        int err=glGetError();if(err!=0)throw new AssertionError("GL "+err);
                    }
                    capture.finish();
                    System.out.println(Files.readString(Path.of(movie+".stats")));
                }
            }
            try(GpuMovie cancelled=new GpuMovie(Path.of(args[0],"cancelled.mp4"),w,h,30,false)){
                cancelled.capture(texture);
            }
            if(Files.exists(Path.of(args[0],"cancelled.mp4")))throw new AssertionError("Published cancelled capture");
        }finally{glfwDestroyWindow(win);glfwTerminate();}
    }
}
