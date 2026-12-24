package director.editor;

import director.timeline.Shot;
import director.timeline.Overlay;
import director.timeline.Shot.Sample;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Non-destructive camera edit. All times are seconds. Track 1 is the base, 4 the
 * highest priority. A gap holds the last exposed endpoint. Seeking is stateless.
 */
public record EditProject(String name, List<Clip> clips, int muteMask) {
    public static final int TRACKS = 4, MAX_CLIPS = 1024;
    public static final double LIMIT = 86400, MIN_LENGTH = .001;
    private static final double EPS = 1e-9;

    public EditProject {
        validateName(name);
        clips = List.copyOf(clips);
        check(clips.size() <= MAX_CLIPS, "每个工程最多 1024 段");
        check(muteMask >= 0 && muteMask < (1 << TRACKS), "无效轨道");
        double[] end = new double[TRACKS + 1];
        for (Clip clip : clips.stream().sorted(Comparator.comparingDouble(Clip::at)).toList()) {
            check(clip.at + EPS >= end[clip.track], "同轨片段重叠，请换轨或移动片段");
            end[clip.track] = clip.end();
        }
    }

    public static void validateName(String name) {
        check(name != null && name.matches("[a-z0-9_-]{1,48}"), "工程名请用 1 至 48 个小写字母、数字、下划线或短横线");
    }

    public static EditProject empty(String name) { return new EditProject(name, List.of(), 0); }
    public String id() { return "edit_" + name; }
    public boolean muted(int track) { return (muteMask & bit(track)) != 0; }

    private static int bit(int track) {
        check(track >= 1 && track <= TRACKS, "轨道范围 1 至 4");
        return 1 << (track - 1);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    /** ramp = 0 is constant speed. Integrating a linear speed ramp gives
     * source proportion u + ramp*(u²-u), with exact endpoints even in reverse. */
    public record Clip(String shot, int track, double at, double in, double out, double length,
                       double ramp, double fadeIn, double fadeOut) {
        public Clip {
            check(shot != null && shot.matches("[a-z0-9_-]{1,64}"), "无效镜头名");
            bit(track);
            check(at >= 0 && length >= MIN_LENGTH && at + length <= LIMIT, "片段长度至少 0.001 秒，工程最长 24 小时");
            check(in >= 0 && out >= 0 && Double.isFinite(in) && Double.isFinite(out), "素材时间无效");
            check(ramp >= -1 && ramp <= 1, "速度曲线范围 −1 到 1");
            check(fadeIn >= 0 && fadeOut >= 0 && fadeIn + fadeOut <= length + EPS, "进出过渡不能超过片段长度");
        }
        public double end() { return at + length; }
        public double source(double time) {
            double u = Math.max(0, Math.min(1, (time - at) / length));
            if (u <= 0) return in;
            if (u >= 1) return out;
            return in + (out - in) * (u + ramp * u * (u - 1));
        }
        public Clip move(int lane, double time) { return new Clip(shot,lane,time,in,out,length,ramp,fadeIn,fadeOut); }
        public Clip speed(double duration, double curve) {
            double k = duration / length;
            return new Clip(shot,track,at,in,out,duration,curve,fadeIn*k,fadeOut*k);
        }
        public Clip blend(double enter, double exit) { return new Clip(shot,track,at,in,out,length,ramp,enter,exit); }
        public Clip reverse() { return new Clip(shot,track,at,out,in,length,-ramp,fadeIn,fadeOut); }

        /** Preserve the source timing, including instantaneous speed, on both sides of a cut. */
        public Clip crop(double from, double to) {
            check(from >= at && to <= end() && from < to, "裁剪点超出片段");
            check((from == at || from >= at + fadeIn) && (to == end() || to <= end() - fadeOut),
                    "切点落在过渡内，请先缩短过渡");
            double u = (from - at) / length, v = (to - at) / length;
            double r = ramp * (v - u) / (1 + ramp * (u + v - 1));
            return new Clip(shot,track,from,source(from),source(to),to-from,Math.max(-1,Math.min(1,r)),
                    from == at ? fadeIn : 0, to == end() ? fadeOut : 0);
        }
        double weight(double time) {
            double w = 1;
            if (fadeIn > 0) w = Math.min(w,(time - at)/fadeIn);
            if (fadeOut > 0) w = Math.min(w,(end() - time)/fadeOut);
            return w <= 0 ? 0 : w*w*(3-2*w);
        }
    }

    public double duration() {
        return clips.stream().mapToDouble(Clip::end).max().orElse(0);
    }
    public EditProject toggle(int track) { return new EditProject(name,clips,muteMask ^ bit(track)); }
    public EditProject rename(String next) { return new EditProject(next,clips,muteMask); }
    public EditProject add(Clip clip) {
        var list = new ArrayList<>(clips);
        list.add(clip);
        return new EditProject(name,list,muteMask);
    }
    public EditProject change(int index, UnaryOperator<Clip> edit) {
        var list = new ArrayList<>(clips);
        Clip clip = edit.apply(list.get(index));
        if (clip == null) list.remove(index);
        else list.set(index,clip);
        return new EditProject(name,list,muteMask);
    }
    public EditProject split(int index, double time) {
        var list = new ArrayList<>(clips);
        Clip old = list.get(index);
        list.set(index, old.crop(old.at,time));
        list.add(index+1, old.crop(time,old.end()));
        return new EditProject(name,list,muteMask);
    }

    /** Compile the visible intervals once. Each frame uses binary search and at
     * most one source sample per track, independent of the number of cuts. */
    public Shot compile(Map<String,Shot> sources) {
        check(!sources.containsKey(id()), "镜头库已有同名镜头  " + id());
        var markers = new TreeSet<Double>();
        markers.add(0d);
        markers.add(duration());
        var start = new TreeMap<Double,List<Layer>>();
        for (Clip c : clips) {
            Shot shot = sources.get(c.shot);
            check(shot != null, "找不到原始镜头  " + c.shot);
            check(c.in <= shot.duration()+EPS && c.out <= shot.duration()+EPS, "素材时间超出镜头  " + c.shot);
            if (muted(c.track)) continue;
            markers.add(c.at);
            markers.add(c.end());
            start.computeIfAbsent(c.at,t -> new ArrayList<>()).add(new Layer(c,shot));
        }
        if (start.isEmpty()) return null;
        double[] t = markers.stream().mapToDouble(Double::doubleValue).toArray();
        Layer[] lanes = new Layer[TRACKS];
        Segment[] spans = new Segment[t.length-1];
        Segment previous = null;
        for (int i=0; i<spans.length; i++) {
            double begin = t[i];
            for (int lane=0;lane<TRACKS;lane++)
                if (lanes[lane]!=null && lanes[lane].clip.end() <= begin) lanes[lane]=null;
            for (Layer layer : start.getOrDefault(begin,List.of())) lanes[layer.clip.track-1] = layer;
            Layer[] visible = Arrays.stream(lanes).filter(Objects::nonNull).toArray(Layer[]::new);
            if (visible.length > 0) previous = new Segment(begin,t[i+1],visible);
            spans[i]=previous;
        }
        // Before the first cut, hold its entry. In later gaps, hold the previous exit.
        for (int i=spans.length-2;i>=0 && spans[0]==null;i--) if (spans[i]==null) spans[i]=spans[i+1];
        java.util.function.DoubleFunction<Segment> segment = time -> {
            int index=Arrays.binarySearch(t,time);
            if (index < 0) index=-index-2;
            // Align decimal JSON edit points with the matching output frame (0.1 + 0.2).
            if (index+1 < t.length && t[index+1]-time < EPS) index++;
            return spans[Math.min(index,spans.length-1)];
        };
        return Shot.composition(id(),t,time -> segment.apply(time).sample(time),
                time -> segment.apply(time).overlays(time));
    }

    private record Layer(Clip clip, Shot shot) {}
    private record Segment(double start, double end, Layer[] layers) {
        List<Overlay.Frame> overlays(double time) {
            double t = Math.max(start,Math.min(end,time));
            var frames = new ArrayList<Overlay.Frame>();
            collect(layers.length-1,t,1,frames);
            return List.copyOf(frames);
        }
        // Same track priority, clip ramps, holds and transitions as the camera.
        private void collect(int i,double t,double weight,List<Overlay.Frame> frames) {
            Layer layer = layers[i];
            double mix = i==0 ? 1 : layer.clip.weight(t);
            if (mix<1) collect(i-1,t,weight*(1-mix),frames);
            if (mix>0) for (var frame : layer.shot.overlays(layer.clip.source(t)))
                frames.add(frame.weighted(weight*mix));
        }
        Sample sample(double time) {
            double t = Math.max(start,Math.min(end,time));
            int base = layers.length-1;
            while (base > 0 && layers[base].clip.weight(t) < 1) base--;
            Sample p = sample(layers[base],t);
            for (int i=base+1; i<layers.length; i++) {
                double w = layers[i].clip.weight(t);
                if (w > 0) p = mix(p,sample(layers[i],t),w);
            }
            return p;
        }
        private static Sample sample(Layer layer, double t) { return layer.shot.sample(layer.clip.source(t)); }
    }

    private static double mix(double a, double b, double w) { return a+(b-a)*w; }
    private static double angle(double a, double b, double w) {
        double d = b-a;
        return Math.IEEEremainder(a+(d-360*Math.floor((d+180)/360))*w,360);
    }
    private static Sample mix(Sample a, Sample b, double w) {
        return new Sample(mix(a.x(),b.x(),w),mix(a.y(),b.y(),w),mix(a.z(),b.z(),w),
                angle(a.yaw(),b.yaw(),w),mix(a.pitch(),b.pitch(),w),angle(a.roll(),b.roll(),w),
                mix(a.fov(),b.fov(),w));
    }
}
