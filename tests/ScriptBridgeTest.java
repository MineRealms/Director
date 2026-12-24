package director.script;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class ScriptBridgeTest {
    public static void main(String[] args) throws Exception {
        submissions();
        actors();
        overlays();
        watch();
        watchData();
        System.out.println("Director script submissions, KubeJS and JSON watches passed");
    }

    private static void submissions() {
        var transaction = new ScriptSubmissions();
        var initial = transaction.binding();
        var result = transaction.reload(() -> {
            initial.submit("ignored");
            transaction.binding().submit("{\"id\":\"first\"}");
            transaction.binding().submit("{\"id\":\"second\"}");
        }, () -> null);
        require(result.equals(List.of("{\"id\":\"first\"}", "{\"id\":\"second\"}")), "submission order");

        var old = new ScriptSubmissions.Binding[1];
        fails("broken shot", () -> transaction.reload(() -> {
            old[0] = transaction.binding();
            old[0].submit("{}");
        }, () -> "broken shot"));

        fails("JSON string", () -> transaction.reload(() -> {
            try {
                transaction.binding().submit(null);
            } catch (IllegalArgumentException ignored) {
                // The script can catch the binding error, but the batch still fails.
            }
        }, () -> null));

        fails("already running", () -> transaction.reload(() ->
                transaction.reload(() -> {}, () -> null), () -> null));

        result = transaction.reload(() -> {
            old[0].submit("ignored");
            transaction.binding().submit("{\"id\":\"recovered\"}");
        }, () -> null);
        require(result.equals(List.of("{\"id\":\"recovered\"}")), "clean recovery with stale binding");
    }

    private static void overlays() {
        var opened = new java.util.ArrayList<String>();
        var scripts = new ScriptSubmissions(opened::add);
        var initial = scripts.binding();
        var published = scripts.collect(() -> {
            initial.registerGui("old",Object::new);
            initial.overlay("old",2,"{}");
            var current = scripts.binding();
            current.registerGui("demo",() -> "new screen");
            current.overlay("take",1,"{}");
            fails("客户端事件",() -> current.openGui("demo"));
        },() -> null);
        require(opened.isEmpty() && published.guis().size()==1 && published.overlays().size()==1,"stale GUI binding");
        require(published.guis().get("demo").get().equals("new screen"),"GUI factory");
        require(published.overlays().get(0).shot().equals("take"),"keyframe annotation");
        initial.openGui("demo");
        require(opened.equals(List.of("demo")),"open from a client event");
        fails("重复",() -> scripts.collect(() -> {
            scripts.binding().registerGui("demo",Object::new);
            scripts.binding().registerGui("demo",Object::new);
        },() -> null));
    }

    private static void actors() {
        var scripts=new ScriptSubmissions();
        var stale=scripts.binding();
        var mutable=new ActorScript[1];
        var saved=scripts.collect(()->{
            stale.scene("stale").player("extra","Guest",0,64,0);
            var scene=scripts.binding().scene("shop");
            mutable[0]=scene;
            scene.player("worker","Steve",0,64,0).slot(0,"minecraft:stick",1)
                    .walkNear(3,64,0,3).switchAt(4,1).rightClick(3,64,0).face("other");
            scene.nearestMob("other","minecraft:villager",0,64,1,16).waitTicks(5);
        },()->null);
        mutable[0].enableInteractions().player("late","Late",0,64,0);
        var scene=saved.scenes().get("shop");
        require(saved.scenes().size()==1 && saved.shots().isEmpty(),"actor-only reload or stale callback");
        require(!scene.interactions() && scene.roles().size()==2,"live script mutated frozen actors");
        require(scene.roles().get(0).switches().get(4)==1,"timed hand switch");
        var enabled=scripts.collect(()->scripts.binding().scene("real").enableInteractions()
                .player("tech","Alex",1,2,3).rightClick(2,2,3),()->null);
        require(enabled.scenes().get("real").interactions() && !scene.interactions(),"per-scene opt-in");
        fails("KubeJS client",()->scripts.collect(()->scripts.binding().scene("bad").enableInteractions(),()->"bad JS"));
        reject(()->scripts.collect(()->scripts.binding().scene("bad").player("x","Test",0,0,0).face("lost"),()->null));
        reject(()->scripts.collect(()->scripts.binding().scene("bad").mob("mob",2).rightClick(0,0,0),()->null));
        reject(()->scripts.binding().scene("bad").player("x","Test",Double.NaN,0,0));
        reject(()->scripts.binding().scene("bad").player("x","Test",0,0,0).select(9));
        reject(()->scripts.binding().scene("bad").player("x","Test",0,0,0).switchAt(2,0).switchAt(2,1));
    }

    private static void reject(Runnable command) {
        try { command.run(); throw new AssertionError("Invalid actor declaration accepted"); }
        catch(IllegalArgumentException expected) {}
    }

    private static void watch() throws Exception {
        var parent = Files.createTempDirectory("director-script-watch");
        try (var watch = new ScriptWatch(parent.resolve("director"))) {
            var folder = Files.createDirectories(parent.resolve("director/nested"));
            Files.writeString(parent.resolve("other.js"), "ignored");
            Files.writeString(folder.resolve("readme.txt"), "ignored");
            expectQuiet(watch::poll);
            var file = folder.resolve("shot.js");
            Files.writeString(file, "first");
            Thread.sleep(90);
            Files.writeString(file, "second");
            require(!watch.poll(), "save burst waits for quiet");
            await(watch::poll);
            expectQuiet(watch::poll);

            Files.writeString(file, "second");
            expectQuiet(watch::poll);

            var replacement = Files.writeString(folder.resolve("temporary"), "third");
            Files.move(replacement, file, StandardCopyOption.REPLACE_EXISTING);
            await(watch::poll);
            expectQuiet(watch::poll);

            Files.delete(file);
            await(watch::poll);
            expectQuiet(watch::poll);
        } finally {
            try (var paths = Files.walk(parent)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void watchData() throws Exception {
        var root = Files.createTempDirectory("director-data-watch");
        var shots = Files.createDirectory(root.resolve("shots"));
        try (var watch = new ScriptWatch(shots, ScriptWatch.Source.JSON)) {
            Files.writeString(shots.resolve("other.js"), "ignored");
            Files.writeString(Files.createDirectory(shots.resolve("nested")).resolve("shot.json"), "ignored");
            expectQuiet(watch::poll);
            var file = Files.writeString(shots.resolve("shot.json"), "first");
            await(watch::poll);
            Files.move(Files.writeString(shots.resolve("saving.tmp"), "second"), file,
                    StandardCopyOption.REPLACE_EXISTING);
            await(watch::poll);
            Files.writeString(file, "second");
            expectQuiet(watch::poll);
            Files.delete(file);
            await(watch::poll);
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void await(BooleanSupplier poll) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (poll.getAsBoolean()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("No script change detected");
    }

    private static void expectQuiet(BooleanSupplier poll) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(600);
        while (System.nanoTime() < deadline) {
            require(!poll.getAsBoolean(), "unexpected script change");
            Thread.sleep(20);
        }
    }

    private static void fails(String message, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            require(expected.getMessage().contains(message), "wrong error: " + expected);
            return;
        }
        throw new AssertionError("Expected failure: " + message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
