package director;

import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

public final class PlaybackTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        var p = new Playback();
        String src = Files.readString(Path.of(args[0]));
        p.publish(List.of(src),0);
        p.start("reveal",0);
        check(p.advance(1_000_000_000L,false) && p.time()==1);
        p.advance(3_000_000_000L,true);
        check(p.time()==1);
        p.pause(true,4_000_000_000L);
        p.seek(6,5_000_000_000L);
        var original = p.active();
        for (var docs : List.of(List.of(src,src), List.of(src.replace("reveal","different")), List.of("bad"),
                List.of(src.replace("\"t\": 10", "\"t\": 0")))) {
            try {
                p.publish(docs,10_000_000_000L);
                throw new AssertionError("bad reload");
            } catch (IllegalArgumentException | IllegalStateException expected) {
                check(p.active()==original && p.time()==6 && p.revision()==1 && p.paused());
            }
        }
        p.publish(List.of(src.replace("58","48")),12_000_000_000L);
        check(p.active()!=original && p.time()==6 && p.revision()==2 && p.paused());
        p.loop(true);
        p.speed(2);
        p.pause(false,13_000_000_000L);
        p.advance(16_000_000_000L,false);
        check(p.time()==2);
        p.loop(false);
        check(p.advance(21_000_000_000L,false) && p.time()==10);
        check(!p.advance(22_000_000_000L,false));
        p.clear(); check(p.active()==null && p.ids().isEmpty());
        System.out.println("Director playback passed");
    }
}
