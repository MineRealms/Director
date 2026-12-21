package director.clock;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class FrameClockTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void matrix(int fps) {
        FrameClock f = new FrameClock(fps);
        int ticks = 0, previous = 0;
        f.endTick(); // Capture can start midway through a vanilla tick.
        check(!f.available());
        int frames = Math.max(3600, fps * 1800);
        for (int i=0; i<frames; i++) {
            check(f.frame()==i);
            int target = 1 + (int)Math.floor(i * 20.0 / fps);
            check(Math.abs(f.partial() - (i * 20.0 / fps - target + 1)) < 1e-6);
            while (ticks<target) {
                check(!f.ready() && !f.beginTick());
                f.request();
                f.request();
                check(f.consume()==0);
                check(f.beginTick() && !f.beginTick());
                // Simulate hiding the screen while a tick is in flight.
                f.endTick();
                check(!f.beginTick() && f.available());
                ticks += f.consume();
                check(f.consume()==0);
            }
            check(f.ready() && ticks==target);
            // A duplicated render or menu while the frame is ready is harmless.
            for (int k=0;k<3;k++) {
                f.request();
                check(!f.beginTick() && f.consume()==0);
            }
            if (i>0) {
                if (fps>=20) check(ticks-previous<=1);
                if (fps==1) check(ticks-previous==20);
            }
            previous=ticks;
            f.submitted();
        }
        check(f.consumed() == f.completed() && f.completed() == 1 + (frames-1)*20/fps);
    }

    private static void threaded(int fps) throws Exception {
        FrameClock c=new FrameClock(fps);
        AtomicBoolean run=new AtomicBoolean(true);
        AtomicInteger advanced=new AtomicInteger();
        Thread server=new Thread(() -> {
            while (run.get()) {
                if (c.beginTick()) {
                    advanced.incrementAndGet();
                    c.endTick();
                } else Thread.onSpinWait();
            }
        });
        server.start();
        try {
            long end=System.nanoTime()+5_000_000_000L;
            for (int i=0;i<3600;i++) {
                while (!c.ready()) {
                    c.request();
                    c.consume();
                    check(System.nanoTime()<end);
                }
                check(advanced.get()==1+i*20/fps);
                c.submitted();
            }
        } finally {
            run.set(false);
            server.join(1000);
            check(!server.isAlive());
        }
    }

    public static void main(String[] args) throws Exception {
        for(int fps=1;fps<=60;fps++) matrix(fps);
        for(int fps:new int[]{1,7,20,24,30,59,60}) threaded(fps);
        try { new FrameClock(60).submitted(); throw new AssertionError(); }
        catch (IllegalStateException expected) {}
        for(int value:new int[]{0,-1,61}){
            try { new FrameClock(value); throw new AssertionError(); }
            catch (IllegalArgumentException expected) {}
        }
        System.out.println("FrameClock: full-length exports at 1-60 fps and 7 two-thread runs passed");
    }
}
