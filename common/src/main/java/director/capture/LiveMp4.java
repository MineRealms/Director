package director.capture;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Retime Director's own single-track, non-reordered FFmpeg output in place. The media data
 * precedes moov, so replacing its final index doesn't move any samples, even for large files.
 */
public final class LiveMp4 {
    private LiveMp4() {}

    public static void retime(Path path, long[] timesUs) throws IOException {
        int frames = timesUs.length - 1;
        if (frames < 1 || frames > 999_999 || timesUs[0] != 0 || timesUs[frames] > 3_600_000_001L)
            throw new IOException("实时帧时间表无效");
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            long start = locateIndex(file);
            byte[] data = new byte[(int)(file.length() - start)];
            file.seek(start);
            file.readFully(data);
            var index = ByteBuffer.wrap(data);
            int track = child(index, 0, "trak");
            int media = child(index, track, "mdia");
            int info = child(index, media, "minf");
            int table = child(index, info, "stbl");
            int timing = child(index, table, "stts");
            int sizes = child(index, table, "stsz");
            if (index.getInt(sizes) < 20 || index.getInt(sizes + 16) != frames)
                throw new IOException("MP4 编码帧数与时间表不一致");
            long duration = timesUs[frames];
            setDuration(index, child(index, 0, "mvhd"), duration, false);
            setDuration(index, child(index, track, "tkhd"), duration, true);
            setDuration(index, child(index, media, "mdhd"), duration, false);

            // stts is a list of (sample_count, sample_delta) runs. Use absolute microsecond
            // boundaries so sub-frame rounding cannot accumulate across a long take.
            int oldEnd = timing + index.getInt(timing);
            int newSize = 16 + frames * 8;
            int growth = newSize - index.getInt(timing);
            for (int parent : new int[]{0, track, media, info, table})
                index.putInt(parent, index.getInt(parent) + growth);
            var replacement = ByteBuffer.allocate(newSize);
            replacement.putInt(newSize).putInt(index.getInt(timing + 4)).putInt(0).putInt(frames);
            for (int i = 0; i < frames; i++) {
                if (timesUs[i + 1] <= timesUs[i]) throw new IOException("实时帧时间必须递增");
                replacement.putInt(1).putInt((int)(timesUs[i + 1] - timesUs[i]));
            }
            file.seek(start);
            file.write(data, 0, timing);
            file.write(replacement.array());
            file.write(data, oldEnd, data.length - oldEnd);
            file.setLength(file.getFilePointer());
        }
    }

    private static long locateIndex(RandomAccessFile file) throws IOException {
        long length = file.length();
        boolean media = false;
        for (long offset = 0; offset <= length - 8;) {
            file.seek(offset);
            long size = Integer.toUnsignedLong(file.readInt());
            int type = file.readInt();
            if (size == 1) size = file.readLong(); // extended mdat over 4 GiB
            if (size < 8 || size > length - offset) break;
            if (type == 0x6d646174) media = true; // mdat
            if (type == 0x6d6f6f76) { // moov
                if (media && size == length - offset && size <= (32 << 20)) return offset;
                break;
            }
            offset += size;
        }
        throw new IOException("实时 MP4 缺少尾部索引");
    }

    private static int child(ByteBuffer index, int parent, String name) throws IOException {
        int end = parent + index.getInt(parent);
        int found = -1;
        for (int pos = parent + 8; pos < end;) {
            if (end - pos < 8) throw new IOException("MP4 索引被截断");
            int length = index.getInt(pos);
            if (length < 8 || length > end - pos) throw new IOException("MP4 索引长度无效");
            String type = new String(index.array(), pos + 4, 4, StandardCharsets.US_ASCII);
            if (type.equals("ctts") || type.equals("edts") || type.equals("mvex"))
                throw new IOException("实时录制不支持重排、剪辑或分片索引：" + type);
            if (type.equals(name)) {
                if (found >= 0) throw new IOException("重复的 MP4 索引：" + name);
                found = pos;
            }
            pos += length;
        }
        if (found < 0) throw new IOException("缺少 MP4 索引：" + name);
        return found;
    }

    private static void setDuration(ByteBuffer index, int pos, long us, boolean track) throws IOException {
        int size = index.getInt(pos);
        if (size < 12) throw new IOException("MP4 时间头被截断");
        int version = index.get(pos + 8);
        int offset = (track ? 28 : 24) + version * 8;
        if ((version != 0 && version != 1) || size < offset + (version == 0 ? 4 : 8)
                || (!track && index.getInt(pos + offset - 4) != 1_000_000))
            throw new IOException("实时 MP4 时间基无效");
        if (version == 0) index.putInt(pos + offset, (int)us);
        else index.putLong(pos + offset, us);
    }
}
