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
