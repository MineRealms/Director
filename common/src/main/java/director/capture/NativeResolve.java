package director.capture;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Four samples per pixel on hosts without CUDA/GL interop. Output stays bottom-up for FFmpeg. */
final class NativeResolve {
    private static final int MAX = (1 << 18) - 1;
    private static final ByteBuffer TABLES = tables();
    private final ByteBuffer result;
    private final int width, height;

    NativeResolve(int width, int height) throws IOException {
        if (width < 2 || height < 2 || width > 8192 || height > 4320 || (width | height) % 2 != 0)
            throw new IOException("4× SSAA 需要偶数画幅，渲染尺寸上限 8192 × 4320");
        NativeLibraries.load("director_resolve");
        this.width = width;
        this.height = height;
        result = ByteBuffer.allocateDirect(width * height);
    }

    private static ByteBuffer tables() {
        // Match yuv.comp's SDR power curve. Quantize only after averaging linear intensities.
        var buffer = ByteBuffer.allocateDirect(1024 + MAX + 1).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 256; i++) buffer.putInt((int)Math.round(Math.pow(i / 255.0, 2.2) * MAX));
        for (int i = 0; i <= MAX; i++) buffer.put((byte)Math.round(Math.pow(i / (double)MAX, 1 / 2.2) * 255));
        return buffer.flip();
    }

    void copy(ByteBuffer rgba, byte[] output) throws IOException {
        if (output.length != width * height || !half(rgba, result, TABLES, width, height))
            throw new IOException("4× SSAA 画面缓冲区不匹配");
        result.get(0, output);
    }

    private static native boolean half(ByteBuffer source, ByteBuffer result, ByteBuffer tables, int width, int height);
}
