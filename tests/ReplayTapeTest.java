package director.replay;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** No game runtime required. Exercises the actual playback file container. */
public final class ReplayTapeTest {
    private static byte[] payload(int tick){
        int length=tick%Tape.PERIOD==0?1_000_000:1024;
        byte[] result=new byte[length];
        new Random(tick).nextBytes(result);
        for(int i=0;i<length;i+=16)Arrays.fill(result,i,Math.min(length,i+11),(byte)0);
        return result;
    }
    private static void expectBad(Path file)throws Exception{
        try(var in=new Tape.Reader(file)){
            for(int tick=0;tick<in.count();tick++)in.read(tick);
        }catch(IOException expected){return;}
        throw new AssertionError("Accepted malformed tape");
    }
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("director-tape-test-");
        try{
            Path tape=root.resolve("launch.drp");
            try(var out=new Tape.Writer(tape)){
                // This fixture feeds hundreds of ticks much faster than a 20 TPS client.
                // Wait only on explicit backpressure, never on disk/codec failures.
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                for(int i=0;i<460;i++){
                    byte[] data=payload(i);
                    while(true){
                        try{out.submit(data,i%Tape.PERIOD==0);break;}
                        catch(Tape.QueueFull full){
                            if(System.nanoTime()>=deadline)throw full;
                            TimeUnit.MILLISECONDS.sleep(5);
                        }
                    }
                }
                if(Files.exists(tape))throw new AssertionError("Published before close");
            }
            try(var in=new Tape.Reader(tape)){
                if(in.count()!=460)throw new AssertionError();
                for(int i:new int[]{0,1,201,90,359,459,404,200,199,0}){
                    int base=in.base(i);
                    if(base!=i-i%Tape.PERIOD)throw new AssertionError("Bad keyframe");
                    for(int k=base;k<=i;k++){
                        var frame=in.read(k);
                        if(frame.tick()!=k||frame.snapshot()!=(k==base)||!Arrays.equals(frame.bytes(),payload(k)))
                            throw new AssertionError("Seek failed "+k);
                    }
                }
            }
            try(var out=new Tape.Writer(tape)){
                throw new AssertionError("Overwrote existing tape");
            }catch(IOException expected){}
            byte[] valid=Files.readAllBytes(tape);
            Path bad=root.resolve("bad.drp");
            for(int off:new int[]{0,18,22,30,valid.length-2}){
                byte[] bytes=valid.clone();bytes[off]^=1;
                Files.write(bad,bytes);expectBad(bad);
            }
            Files.write(bad,Arrays.copyOf(valid,valid.length-50));expectBad(bad);
            Files.write(root.resolve(".local-key"),new byte[32]);expectBad(tape);
            System.out.println("460 ticks, 3 checkpoints, random seek, tamper, local key, truncation and no-overwrite tests passed");
        }finally{
            try(var children=Files.list(root)){for(Path child:children.toList())Files.delete(child);}
            Files.delete(root);
        }
    }
}
