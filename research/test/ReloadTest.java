package test;

import director.ShotBank;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

public final class ReloadTest {
    private static void check(boolean result) {
        if (!result) throw new AssertionError();
    }
    private static BooleanSupplier script(ShotBank bank, String source) {
        return () -> { Engine.evaluate(bank, source); return true; };
    }
    private static void reject(ShotBank bank, String name, BooleanSupplier load) {
        var before = bank.snapshot();
        try {
            bank.reload(load);
            throw new AssertionError("Accepted: " + name);
        } catch (RuntimeException expected) {
            check(bank.snapshot() == before && bank.time() == 6);
            System.out.println("Rollback OK: " + name);
        }
    }
    public static void main(String[] args) throws Exception {
        String js = Files.readString(Path.of(args[0]));
        var bank = new ShotBank();
        bank.reload(script(bank, js));
        bank.seek("orbit", 6);
        var pinned = bank.snapshot();
        var original = pinned.shots().get("orbit");
        check(original.duration() == 12 && original.keys().size() == 9);
        check(Math.abs(original.keys().get(4).position().x() - 32 / Math.sqrt(2)) < 1e-6);
        check(Math.abs(original.keys().get(8).position().z() - 32) < 1e-6);
        bank.reload(script(bank, js.replace("radius = 32", "radius = 48")));
        check(bank.time() == 6 && bank.snapshot().version() == 2);
        check(bank.snapshot().shots().get("orbit").keys().get(0).position().x() == 48);
        check(original.keys().get(0).position().x() == 32);
        reject(bank, "syntax", script(bank, js + "\n const invalid = ;"));
        reject(bank, "exception after submit", script(bank, js + "\nthrow Error('bad take')"));
        reject(bank, "duplicate", script(bank, js + "\n;" + js));
        reject(bank, "time order", script(bank, js.replace("i * 1.5", "0")));
        reject(bank, "invalid FOV", script(bank, js.replace("62 - i * 2", "181")));
        reject(bank, "active shot deleted", script(bank, js.replace("'orbit'", "'other'")));
        reject(bank, "shot too short", script(bank, js.replace("i * 1.5", "i * 0.1")));
        reject(bank, "empty", () -> true);
        reject(bank, "host reported errors", () -> { Engine.evaluate(bank, js); return false; });
        var stale = bank.binding();
        bank.reload(() -> {
            stale.submit("invalid old callback");
            Engine.evaluate(bank, js);
            return true;
        });
        check(bank.snapshot().version() == 3 && bank.time() == 6);
        check(bank.snapshot().shots().get("orbit").equals(original));
        System.out.println("PASS: 12s, 9 keys, radius 32 -> 48 -> 32, cursor 6s, pinned v1, recovered v3");
    }
}
