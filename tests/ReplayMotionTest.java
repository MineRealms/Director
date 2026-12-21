package director.replay;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Exercise the real tape index and checkpoint identity rules without starting Minecraft. */
public final class ReplayMotionTest {
    private enum Type { PLAYER, STAND }

    private static void checkBase(Tape.Reader tape,int goal,int expected) throws Exception {
        int base=ReplayMotion.seekBase(tape,goal);
        if(base!=expected || !tape.read(base).snapshot())
            throw new AssertionError("Seeking to "+goal+" started at "+base+", expected "+expected);
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("director-motion-");
        Path file=root.resolve("motion.drp");
        try {
            try(var writer=new Tape.Writer(file)){
                // Extra snapshots are legal. Keep the fixture smaller than the writer queue.
                for(int tick=0;tick<=9;tick++)
                    writer.submit(new byte[]{1},tick==0 || tick==3 || tick==7 || tick==9);
            }
            try(var tape=new Tape.Reader(file)){
                checkBase(tape,0,0);
                checkBase(tape,2,0);
                checkBase(tape,3,0); // 3.5 needs the endpoint from 2
                checkBase(tape,4,3);
                checkBase(tape,7,3);
                checkBase(tape,8,7);
                checkBase(tape,9,9); // final frame is held at partial tick 1
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(root.resolve(".local-key"));
            Files.delete(root);
        }

        var id=UUID.randomUUID();
        var pose=new ReplayMotion<>(8,id,Type.PLAYER,199,1,2,3,179,-10,174,162);
        if(!pose.continues(8,UUID.fromString(id.toString()),Type.PLAYER,200)
                || !pose.continues(8,id,Type.PLAYER,199))
            throw new AssertionError("Moving or frozen actor lost its previous pose");
        if(pose.continues(8,UUID.randomUUID(),Type.PLAYER,200)
                || pose.continues(9,id,Type.PLAYER,200)
                || pose.continues(8,id,Type.STAND,200)
                || pose.continues(8,id,Type.PLAYER,0))
            throw new AssertionError("Replaced actor inherited stale motion");
        System.out.println("Replay: checkpoint seek boundaries, held frame and actor identity passed");
    }
}
