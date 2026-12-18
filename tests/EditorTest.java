package director;

import director.editor.EditProject;
import director.editor.EditProject.Clip;
import director.editor.ProjectFiles;
import director.timeline.Shot;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class EditorTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void near(double actual,double expected) {
        if (!(Math.abs(actual-expected)<1e-7)) throw new AssertionError(actual+" != "+expected);
    }
    @FunctionalInterface interface Case { void run() throws IOException; }
    private static void fails(Case act) {
        try { act.run(); throw new AssertionError("unexpected success"); }
        catch (IOException | IllegalArgumentException | IllegalStateException expected) {}
    }

    private static String source(String id,int origin,int yaw) {
        return """
            {"id":"%s","curve":"linear","keys":[
               {"t":0,"position":[%d,0,0],"yaw":%d,"pitch":0,"roll":%d,"fov":60},
               {"t":10,"position":[%d,0,0],"yaw":%d,"pitch":0,"roll":%d,"fov":70}]}
            """.formatted(id,origin,yaw,yaw,origin+10,yaw,yaw);
    }

    public static void main(String[] args) throws Exception {
        String a=source("wide",0,175), b=source("close",100,-175);
        var inputs=Map.of("wide",Shot.parse(a),"close",Shot.parse(b));
        Clip wide=new Clip("wide",1,0,0,10,10,0,0,0);
        Clip close=new Clip("close",2,2,1,5,4,0,.5,.5);
        var p=EditProject.empty("film").add(wide).add(close);
        var timeline=p.compile(inputs);
        near(timeline.duration(),10);
        near(timeline.sample(2).x(),2);
        near(timeline.sample(2.25).x(),51.75);
        near(Math.abs(timeline.sample(2.25).yaw()),180);
        near(Math.abs(timeline.sample(2.25).roll()),180);
        near(timeline.sample(2.5).x(),101.5);
        near(timeline.sample(6).x(),6);
        near(timeline.sample(5.75).x(),55.25);
        near(timeline.sample(-5).x(),0);
        near(timeline.sample(29).x(),10);
        near(timeline.sample(4).x(),103);
        near(p.toggle(2).compile(inputs).sample(4).x(),4);
        check(p.toggle(2).toggle(1).compile(inputs)==null);
        // Scrub against non-adjacent coverage, gaps, decimal edit points and freezes.
        var gaps=EditProject.empty("gaps")
                .add(new Clip("wide",1,1,1,2,1,0,0,0))
                .add(new Clip("close",1,4,6,6,1,0,0,0)).compile(inputs);
        near(gaps.sample(0).x(),1);
        near(gaps.sample(2.99).x(),2);
        near(gaps.sample(4).x(),106);
        near(gaps.sample(4.85).x(),106);
        var exact=EditProject.empty("exact")
                .add(new Clip("wide",1,0,0,.3,.1+.2,0,0,0))
                .add(new Clip("close",1,.1+.2,1,2,1,0,0,0)).compile(inputs);
        near(exact.sample(.29999).x(),.29999);
        near(exact.sample(.3).x(),101);
        for (double ramp : new double[]{-1,-.9,0,.5,1}) {
            for (boolean reverse : new boolean[]{true,false}) {
                Clip c=wide.speed(3.4,ramp);
                if (reverse) c=c.reverse();
                var split=EditProject.empty("cut").add(c).split(0,1.31).compile(inputs);
                for (int i=0;i<=340;i++) {
                    double t=i/100d;
                    near(split.sample(t).x(),c.source(t));
                    near(c.reverse().source(3.4-t),c.source(t));
                }
            }
        }
        fails(() -> p.split(1,2.1));
        fails(() -> p.add(close));
        fails(() -> p.add(close.move(5,42)));
        fails(() -> p.add(close.speed(-1,0)));
        fails(() -> p.add(close.speed(3,1.2)));
        fails(() -> p.add(close.move(3,Double.NaN)));
        fails(() -> p.add(close.blend(4,2)));
        fails(() -> EditProject.empty("../escape"));
        fails(() -> ProjectFiles.parse("{\"name\":\"x\",\"name\":\"y\",\"clips\":[]}"));
        fails(() -> ProjectFiles.parse("{\"name\":\"x\",\"clips\":[],\"exec\":true}"));
        fails(() -> ProjectFiles.parse("{\"name\":\"x\",\"clips\":[{}]}"));
        check(ProjectFiles.parse(ProjectFiles.encode(p)).equals(p));
        check(ProjectFiles.parse("{\"name\":\"x\",\"clips\":[{\"shot\":\"wide\",\"at\":0,\"out\":10,\"length\":10}]}")
                .equals(EditProject.empty("x").add(wide)));

        var player=new Playback();
        player.publish(List.of(a,b),0);
        player.openEdit(p,null);
        check(player.sources().size()==2 && player.ids().size()==3);
        player.start("edit_film",0);
        check(player.crossedEdit());
        player.seek(1.9,50);
        check(!player.crossedEdit());
        player.seek(2,55);
        check(player.crossedEdit());
        player.seek(2,60);
        check(player.crossedEdit());
        player.seek(4,100);
        check(!player.crossedEdit());
        near(player.active().sample(player.time()).x(),103);
        player.edit(p.toggle(2));
        near(player.active().sample(player.time()).x(),4);
        player.history(false);
        near(player.active().sample(player.time()).x(),103);
        player.history(true);
        near(player.active().sample(player.time()).x(),4);
        player.history(false);
        Shot before=player.active();
        long revision=player.revision();
        fails(() -> player.publish(List.of(a),200));
        fails(() -> player.publish(List.of(a,b,source("edit_film",8,0)),200));
        fails(() -> player.publish(List.of(a,b.replace("\"t\":10","\"t\":3")),200));
        check(before==player.active() && player.time()==4 && player.revision()==revision);
        player.publish(List.of(a,source("close",200,-175)),200);
        near(player.active().sample(player.time()).x(),203);
        // A file created by another process must never be silently replaced.
        Path tmp=Files.createTempDirectory("director-edit-");
        Path dir=tmp.resolve("config/director/projects");
        try {
            var files=new ProjectFiles(tmp);
            player.saveProject(files,"film");
            check(!player.dirtyProject());
            check(files.list().equals(List.of("film")));
            check(files.open("film").project().equals(p));
            fails(() -> files.save(p,null));
            player.edit(p.toggle(2));
            player.saveProject(files,"film");
            check(files.open("film").project().equals(p.toggle(2)));
            Files.writeString(dir.resolve("film.json"),"externally modified");
            fails(() -> player.saveProject(files,"film"));
            check(Files.readString(dir.resolve("film.json")).equals("externally modified"));
            player.saveProject(files,"fork");
            check(player.active().id().equals("edit_fork") && files.list().size()==2);
            player.clear();
            check(player.project()==null && player.ids().isEmpty());
        } finally {
            Files.deleteIfExists(dir.resolve("film.json"));
            Files.deleteIfExists(dir.resolve("fork.json"));
            Files.deleteIfExists(dir);
            Files.deleteIfExists(tmp.resolve("config/director"));
            Files.deleteIfExists(tmp.resolve("config"));
            Files.deleteIfExists(tmp);
        }
        System.out.println("Director editor passed");
    }
}
