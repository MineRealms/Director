package director.capture;

import java.io.IOException;
import static org.lwjgl.opengl.GL32C.*;

/** Transfer the scene into a locked encoder texture without mapping it in host memory. */
final class SharedSurface implements AutoCloseable {
    private final int inputWidth, inputHeight, width, height, target;
    private final int read, draw;

    SharedSurface(int w, int h, int scale, boolean rectangle) throws IOException {
        inputWidth=w;
        inputHeight=h;
        width=w/scale;
        height=h/scale;
        target=rectangle?GL_TEXTURE_RECTANGLE:GL_TEXTURE_2D;
        read=glGenFramebuffers();
        draw=glGenFramebuffers();
        if(read==0 || draw==0) {
            close();
            throw new IOException("Cannot allocate shared texture framebuffers");
        }
    }

    // A zero source checks attachment compatibility before opening the output.
    void transfer(int source, int destination) throws IOException {
        if(destination==0) throw new IOException("Native encoder returned no shared texture");
        int previousRead=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int previousDraw=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor=glIsEnabled(GL_SCISSOR_TEST);
        boolean srgb=glIsEnabled(GL_FRAMEBUFFER_SRGB);
        try {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,target,destination,0);
            glDrawBuffer(GL_COLOR_ATTACHMENT0);
            if(glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new IOException("Shared encoder texture is not renderable");
            if(source==0) return;
            glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
            glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,source,0);
            glReadBuffer(GL_COLOR_ATTACHMENT0);
            if(glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new IOException("Invalid scene color texture");
            if(scissor) glDisable(GL_SCISSOR_TEST);
            if(srgb) glDisable(GL_FRAMEBUFFER_SRGB);
            glBlitFramebuffer(0,inputHeight,inputWidth,0,0,0,width,height,
                    GL_COLOR_BUFFER_BIT,inputWidth==width?GL_NEAREST:GL_LINEAR);
            // End GL access before the native bridge signals the next API.
            glFinish();
            int error=glGetError();
            if(error!=GL_NO_ERROR) throw new IOException("Shared texture blit: GL 0x"+Integer.toHexString(error));
        } finally {
            // Never retain an attachment across an API handoff or texture destruction.
            if(source!=0) {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
                glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
            }
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,target,0,0);
            glBindFramebuffer(GL_READ_FRAMEBUFFER,previousRead);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,previousDraw);
            if(scissor) glEnable(GL_SCISSOR_TEST);
            if(srgb) glEnable(GL_FRAMEBUFFER_SRGB);
        }
    }

    @Override public void close() {
        glDeleteFramebuffers(read);
        glDeleteFramebuffers(draw);
    }
}
