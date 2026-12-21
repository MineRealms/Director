package director.capture;

import java.nio.file.*;
import java.util.Locale;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

/** Standalone capture benchmark: same moving scene for all backends, no Minecraft world. */
public final class CaptureBenchmark {
    private static final String VERTEX = """
        #version 330 core
        out vec2 uv;
        void main(){
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            uv = p;
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 330 core
        in vec2 uv;
        out vec4 color;
        uniform float t;
        float noise(vec2 cell) {
            return fract(sin(dot(cell,vec2(12.9898,78.233))) * 43758.5453);
        }
        void main() {
            vec2 p = vec2(uv.x*16.0/9.0,uv.y);
            vec3 c = mix(vec3(1,.48,.26),vec3(.08,.14,.37),p.y);
            c += .5*smoothstep(.087,.09,.18-length(p-vec2(1.34-.03*t,.72)));
            for(int i=1;i<=3;i++) {
                float layer=float(i);
                vec2 q=vec2(p.x+t*.055*layer,p.y)*vec2(15.-layer*3.,46.);
                float roof=9.+floor(noise(vec2(floor(q.x),layer))*22.)-2.*layer;
                if(q.y>=roof) continue;
                c=vec3(.08,.12,.20)+vec3(.26,.16,.13)*(3.-layer)*.5;
                vec2 win=vec2(q.x*8.,q.y);
                if(all(lessThan(abs(fract(win)-.5),vec2(.26,.30))) && noise(floor(win))>.48)
                    c=mix(c,vec3(1.,.79,.44),.45+.35*noise(floor(win)+2.));
            }
            color=vec4(c,1);
        }
        """;

    private static int shader(int type,String source) {
        int id=glCreateShader(type);
        glShaderSource(id,source);
        glCompileShader(id);
        if(glGetShaderi(id,GL_COMPILE_STATUS)==0) throw new AssertionError(glGetShaderInfoLog(id));
        return id;
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createDirectories(Path.of(args[0]));
        if(!glfwInit()) throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        long window=glfwCreateWindow(64,64,"Director benchmark",0,0);
        if(window==0) throw new AssertionError("No OpenGL context");
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER)+" / "+glGetString(GL_VERSION));
            int program=glCreateProgram();
            glAttachShader(program,shader(GL_VERTEX_SHADER,VERTEX));
            glAttachShader(program,shader(GL_FRAGMENT_SHADER,FRAGMENT));
            glLinkProgram(program);
            if(glGetProgrami(program,GL_LINK_STATUS)==0) throw new AssertionError(glGetProgramInfoLog(program));
            int time=glGetUniformLocation(program,"t");
            glBindVertexArray(glGenVertexArrays());
            glBindFramebuffer(GL_FRAMEBUFFER,glGenFramebuffers());
            int tex=glGenTextures();
            glBindTexture(GL_TEXTURE_2D,tex);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            String[] modes={"gpu","nvenc","cpu"};
            for(int h:new int[]{1080,2160}) {
                int w=h*16/9;
                glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
                if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE) throw new AssertionError("FBO");
                glViewport(0,0,w,h);
                // One warm-up per mode, then rotate the order for three timed rounds.
                for(int round=0;round<=3;round++) for(int m=0;m<modes.length;m++) {
                    String mode=modes[(m+round)%modes.length];
                    Path path=root.resolve(h+"-"+mode+"-"+round+".mp4");
                    int count=round==0?30:180;
                    glFinish();
                    long start=System.nanoTime();
                    String encoder;
                    try(var recorder=new MovieRecorder(path,w,h,60,mode)) {
                        encoder=recorder.encoder();
                        for(int i=0;i<count;i++) {
                            glUseProgram(program);
                            glUniform1f(time,i/60f);
                            glDrawArrays(GL_TRIANGLES,0,3);
                            recorder.capture(tex,w,h);
                        }
                        recorder.finish();
                    }
                    double elapsed=(System.nanoTime()-start)*1e-9;
                    if(glGetError()!=GL_NO_ERROR) throw new AssertionError("OpenGL error");
                    String row=String.format(Locale.ROOT,"%s %s %d %.6f %.2f%n",
                            path.getFileName(),encoder,count,elapsed,count/elapsed);
                    Files.writeString(root.resolve("results.txt"),row,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    System.out.print(row);
                }
            }
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
