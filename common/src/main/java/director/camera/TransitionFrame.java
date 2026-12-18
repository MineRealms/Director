package director.camera;

import org.lwjgl.opengl.GL30;

/**
 * Opt-in render-thread guard for a live camera changing levels or seeking a take.
 * Pin the last finished colour buffer, then present it after hidden warmup frames.
 * Does not keep a ClientLevel, touch the capture clock, or read pixels to the CPU.
 */
public final class TransitionFrame implements AutoCloseable {
    private int fbo, color, width, height;
    private long expires;
    public void pin(int source, int w, int h) {
        close();
        if (source <= 0 || w <= 0 || h <= 0) return;
        int draw = GL30.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int buffer = GL30.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        try {
            width=w; height=h;
            fbo=GL30.glGenFramebuffers();
            color=GL30.glGenRenderbuffers();
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,color);
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER,GL30.GL_RGBA8,w,h);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,fbo);
            GL30.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL30.GL_RENDERBUFFER,color);
            if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER)!=GL30.GL_FRAMEBUFFER_COMPLETE) {
                close();
                throw new IllegalStateException("Director transition framebuffer incomplete");
            }
            copy(source,fbo);
            expires=System.nanoTime()+30_000_000_000L;
        } finally {
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,buffer);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
        }
    }
    public boolean present(int target,int w,int h) {
        if (fbo==0) return false;
        if (target<=0 || width!=w || height!=h || System.nanoTime()>expires) {
            close();
            return false;
        }
        copy(fbo,target);
        return true;
    }
    private void copy(int from,int to) {
        int read=GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw=GL30.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor=GL30.glIsEnabled(GL30.GL_SCISSOR_TEST);
        try {
            if (scissor) GL30.glDisable(GL30.GL_SCISSOR_TEST);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,from);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,to);
            GL30.glBlitFramebuffer(0,0,width,height,0,0,width,height,GL30.GL_COLOR_BUFFER_BIT,GL30.GL_NEAREST);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            if (scissor) GL30.glEnable(GL30.GL_SCISSOR_TEST);
        }
    }
    @Override public void close() {
        if (fbo!=0) GL30.glDeleteFramebuffers(fbo);
        if (color!=0) GL30.glDeleteRenderbuffers(color);
        fbo=color=0;
    }
}
