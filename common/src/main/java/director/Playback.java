package director;

import director.timeline.Shot;
import director.timeline.Overlay;
import director.editor.EditProject;
import director.editor.ProjectFiles;
import java.util.*;

/** Single owner, monotonic clock. Editing a take does not reset its playhead. */
public final class Playback {
    private Map<String, Shot> library = Map.of();
    private Map<String, Shot> sources = Map.of();
    private final Deque<EditProject> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private EditProject project;
    private ProjectFiles.Saved baseline;
    private Shot active;
    private double cursor;
    private double rate = 1;
    private boolean paused, looping, crossedEdit;
    private long previous;
    private long revision;

    public Shot active() { return active; }
    public double time() { return cursor; }
    public double speed() { return rate; }
    public boolean paused() { return paused; }
    public boolean looping() { return looping; }
    public boolean crossedEdit() { return active != null && crossedEdit; }
    public long revision() { return revision; }
    public Set<String> ids() { return library.keySet(); }
    public Shot find(String id) { return library.get(id); }
    public Set<String> sources() { return sources.keySet(); }
    public EditProject project() { return project; }
    public boolean dirtyProject() {
        return project != null && (baseline == null ? !project.clips().isEmpty() || project.muteMask()!=0
                : !project.equals(baseline.project()));
    }

    private static Map<String,Shot> assemble(Map<String,Shot> inputs, EditProject candidate) {
        if (candidate == null) return inputs;
        Shot edit = candidate.compile(inputs);
        if (edit == null) return inputs;
        var next = new TreeMap<>(inputs);
        next.put(edit.id(),edit);
        return Collections.unmodifiableMap(next);
    }

    private void install(EditProject next, Map<String,Shot> compiled) {
        if (active != null && project != null && active.id().equals(project.id())) {
            if (next == null || !compiled.containsKey(next.id()))
                throw new IllegalStateException("当前工程正在播放，请先停止");
            active = compiled.get(next.id());
            cursor = Math.min(cursor,active.duration());
        }
        library = compiled;
        project = next;
        revision++;
    }

    public void openEdit(EditProject next, ProjectFiles.Saved file) {
        install(next,assemble(sources,next));
        undo.clear();
        redo.clear();
        baseline = file;
    }

    public void edit(EditProject next) {
        if (project==null || !project.name().equals(next.name())) throw new IllegalStateException("请先打开工程");
        if (project.equals(next)) return;
        EditProject old=project;
        install(next,assemble(sources,next));
        if (undo.size()==100) undo.removeLast();
        undo.push(old);
        redo.clear();
    }

    public void history(boolean forward) {
        var from=forward ? redo : undo;
        var to=forward ? undo : redo;
        if (from.isEmpty()) throw new IllegalStateException(forward ? "无法重做" : "无法撤销");
        EditProject old=project;
        install(from.peek(),assemble(sources,from.peek()));
        to.push(old);
        from.pop();
    }

    public void saveProject(ProjectFiles files, String name) throws java.io.IOException {
        if (project==null) throw new IllegalStateException("请先打开工程");
        EditProject next=project.rename(name);
        var compiled=assemble(sources,next);
        var saved=files.save(next,baseline);
        if (!project.name().equals(name)) {
            install(next,compiled);
            undo.clear();
            redo.clear();
        }
        baseline=saved;
    }

    public void publish(Collection<String> documents, long now) {
        publish(documents,now,List.of());
    }

    public void publish(Collection<String> documents, long now, List<Overlay.Attachment> overlays) {
        var next = new TreeMap<String, Shot>();
        for (var json : documents) {
            var shot = Shot.parse(json,overlays);
            if (next.putIfAbsent(shot.id(), shot) != null)
                throw new IllegalArgumentException("镜头编号重复  " + shot.id());
        }
        for (var cue : overlays) if (!next.containsKey(cue.shot()))
            throw new IllegalArgumentException("标注引用未知镜头  "+cue.shot());
        if (next.isEmpty()) throw new IllegalArgumentException("未找到镜头");
        var inputs = Collections.unmodifiableMap(next);
        var compiled = assemble(inputs,project);
        if (active != null) {
            var replacement = compiled.get(active.id());
            if (replacement == null || replacement.duration() < cursor)
                throw new IllegalStateException("当前镜头被删除或缩短，请停止预览后重载");
            active = replacement;
        }
        library = compiled;
        sources = inputs;
        revision++;
        previous = now;
    }

    public void start(String id, long now) {
        var shot = find(id);
        if (shot == null) throw new IllegalArgumentException("未知镜头  " + id);
        active = shot;
        cursor = 0;
        crossedEdit = true;
        paused = false;
        previous = now;
    }

    public void stop() { active = null; paused = false; cursor = 0; }
    public void clear() {
        stop();
        library = sources = Map.of();
        baseline = null;
        project = null;
        undo.clear();
        redo.clear();
        revision = 0;
    }
    public void loop(boolean value) { looping = value; }
    public void speed(double value) {
        if (!(value >= 0.05 && value <= 8)) throw new IllegalArgumentException("倍速范围 0.05 到 8");
        rate = value;
    }

    public void seek(double seconds, long now) {
        requireActive();
        if (!Double.isFinite(seconds)) throw new IllegalArgumentException("无效时间");
        position(Math.max(0, Math.min(active.duration(), seconds)));
        previous = now;
    }

    private void position(double time) {
        // A fixed-step clock can prepare a frame more than once while waiting
        // for its server tick. Retain that frame's flag until the cursor moves.
        if (time != cursor) crossedEdit = active.crossesCut(cursor,time);
        cursor = time;
    }

    public void pause(boolean value, long now) {
        requireActive();
        paused = value;
        previous = now;
    }

    public void resetClock(long now) { previous = now; }

    private void requireActive() {
        if (active == null) throw new IllegalStateException("请先预览一个镜头");
    }

    /** Returns false after the last frame has been sampled once. */
    public boolean advance(long now, boolean suspended) {
        if (active == null) return false;
        double dt = Math.max(0, now - previous) * 1e-9;
        previous = now;
        if (paused || suspended) return true;
        double duration = active.duration();
        if (!looping && cursor >= duration) return false;
        double next = cursor + dt * rate;
        position(looping ? next % duration : Math.min(next, duration));
        if (looping && next >= duration) crossedEdit = true;
        return true;
    }
}
