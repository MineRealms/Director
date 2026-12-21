package director.capture;

import java.io.IOException;

final class AmfBridge {
    private AmfBridge() {}
    static native long open(int width, int height, int fps) throws IOException;
    static native int begin(long session) throws IOException;
    static native byte[] submit(long session, int frame) throws IOException;
    static native byte[] finish(long session) throws IOException;
    static native void destroy(long session);
}
