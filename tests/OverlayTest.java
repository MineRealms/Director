package director.timeline;

import director.Playback;
import director.editor.EditProject;
import director.editor.EditProject.Clip;
import director.overlay.Projection;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class OverlayTest {
    private static final String CUE = """
        {"duration":2,"fadeIn":0.2,"fadeOut":0.5,"ease":"linear",
         "motion":[{"t":1,"scale":2,"offset":[12,-6],"rotation":[90,0,0]}],
         "draw":[{"type":"text","text":"甲🚀乙","at":[0,0],"reveal":1.5}]}""";
    private static final String SHOT = """
        {"id":"a","keys":[
            {"t":0,"position":[0,0,0],"yaw":0,"pitch":0,"fov":60},
            {"overlays":[%s],"t":1,"position":[1,0,0],"yaw":0,"pitch":0,"fov":60},
            {"t":4,"position":[4,0,0],"yaw":0,"pitch":0,"fov":60}]}""";

    public static void main(String[] args) throws Exception {
        try (var data = OverlayTest.class.getResourceAsStream("/assets/director/shots/overlay_demo.json")) {
            Shot demo = Shot.parse(new String(Objects.requireNonNull(data).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            require(demo.overlays(0).size()==1 && demo.overlays(3.5).size()==3);
            require(demo.overlays(3.5).get(0).layer().gui().equals("inventory"));
        }
        Shot shot = Shot.parse(SHOT.formatted(CUE));
        require(shot.overlays(.99).isEmpty() && shot.overlays(3).isEmpty());
        near(shot.overlays(1.1).get(0).alpha(),.5);
        near(shot.overlays(2.75).get(0).alpha(),.5);
        var mid = shot.overlays(1.5).get(0);
        near(mid.pose().offset().x(),6);
        near(mid.pose().scale(),1.5);
        near(mid.pose().rotation().x(),45);
        require(mid.layer().draw().get(0).visibleText(1).equals("甲🚀"));
        require(shot.overlays(1.5).get(0).equals(mid));
        for (String bad : List.of("{}", "{\"gui\":\"x\",\"gui\":\"y\"}",
                "{\"gui\":\"x\",\"canvas\":[2000,50]}","{\"gui\":\"x\",\"resolution\":1.5}",
                "{\"space\":\"anchor\",\"gui\":\"x\"}","{\"gui\":\"x\",\"opacity\":1e999}",
                "{\"gui\":\"x\",\"motion\":[{\"t\":1},{\"t\":0}]}",
                "{\"gui\":\"x\",\"fadeOut\":1}","{\"gui\":\"x\",\"foo\":1}",
                "{\"draw\":[{\"type\":\"line\",\"from\":[0,0]}]}"))
            fails(() -> Shot.parse(SHOT.formatted(bad)));

        Playback playback = new Playback();
        var sources = List.of(SHOT.formatted(CUE));
        playback.publish(sources,0,List.of(new Overlay.Attachment("a",0,"{\"gui\":\"inventory\"}")));
        playback.start("a",0);
        var version = playback.active();
        require(version.overlays(1.5).size()==2);
        for (var extra : List.of(new Overlay.Attachment("missing",0,CUE),new Overlay.Attachment("a",3,CUE),
                new Overlay.Attachment("a",1,"{}"))) {
            fails(() -> playback.publish(sources,1,List.of(extra)));
            require(playback.active()==version && playback.revision()==1);
        }
        Clip base = new Clip("a",1,0,0,4,4,0,0,0);
        var reverse = EditProject.empty("film").add(base.reverse()).compile(Map.of("a",shot));
        require(reverse.overlays(2.5).get(0).equals(mid));
        var blend = EditProject.empty("film").add(base).add(new Clip("a",2,1,1,4,3,0,1,0))
                .compile(Map.of("a",shot)).overlays(1.5);
        require(blend.size()==2);
        near(blend.get(0).alpha(),.5);
        near(blend.get(1).alpha(),.5);
        projection();
        System.out.println("Overlay timing, validation, script rollback, reverse, blend and projection passed");
    }

    private static void projection() {
        var screen = frame("");
        var a = matrix(screen,1920,1080,0,0,60);
        var b = matrix(screen,3840,2160,0,0,60);
        near(a.transformProject(.5f,.5f,0,new Vector3f()).x,1);
        near(b.transformProject(.5f,.5f,0,new Vector3f()).y,1);
        near(matrix(screen,2560,1080,0,0,60).transformProject(.5f,0,0,new Vector3f()).x,.75);
        var tilted = matrix(frame(",\"rotation\":[40,0,0]"),1920,1080,0,0,60);
        require(Math.abs(tilted.m03())>0);
        var world = frame(",\"space\":\"world\",\"at\":[29999990.25,0,5],\"billboard\":true");
        var c = matrix(world,1920,1080,29999990,0,60);
        var d = matrix(world,1920,1080,29999990,0,40);
        near(c.transformProject(0,0,0,new Vector3f()).x,-.25/5/Math.tan(Math.PI/6)*9/16);
        require(d.m00()>c.m00() && c.testAab(-.5f,-.5f,0,.5f,.5f,0));
        require(!matrix(world,1920,1080,29999990,180,60).testAab(-.5f,-.5f,0,.5f,.5f,0));
    }

    private static Overlay.Frame frame(String extra) {
        return Shot.parse(SHOT.formatted("{\"gui\":\"inventory\""+extra+"}")).overlays(1).get(0);
    }
    private static Matrix4f matrix(Overlay.Frame frame,int w,int h,double x,float yaw,float fov) {
        return Projection.matrix(frame,w,h,x,0,0,yaw,0,0,fov,0,0,0);
    }
    private static void near(double a,double b) {
        if (!(Math.abs(a-b)<1e-5)) throw new AssertionError(a+" != "+b);
    }
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void fails(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid overlay was accepted");
    }
}
