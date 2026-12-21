package director.capture;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Match the JVM ABI, including an x86-64 JVM running under translation. */
final class NativeLibraries {
    private static final Set<String> loaded = new HashSet<>();
    private NativeLibraries() {}

    static String platform(String system, String cpu) throws IOException {
        String os = system.toLowerCase(Locale.ROOT);
        String arch = switch (cpu.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64", "x64" -> "x86_64";
            case "arm64", "aarch64" -> "aarch64";
            default -> throw new IOException("Unsupported JVM architecture: " + cpu);
        };
        if (os.startsWith("mac") || os.startsWith("darwin")) return "macos-" + arch;
        if (os.startsWith("windows")) return "windows-" + arch;
        if (os.startsWith("linux")) return "linux-" + arch;
        throw new IOException("Unsupported operating system: " + system);
    }

    static synchronized void load(String library) throws IOException {
        if (loaded.contains(library)) return;
        String platform = platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        String name = System.mapLibraryName(library);
        String key = "/director/native/" + platform + "/" + name;
        try (var stream = NativeLibraries.class.getResourceAsStream(key)) {
            if (stream == null) throw new IOException("Missing " + key);
            var dir = Files.createTempDirectory("director-");
            dir.toFile().deleteOnExit();
            var file = dir.resolve(name);
            Files.copy(stream, file);
            file.toFile().deleteOnExit();
            System.load(file.toAbsolutePath().toString());
            loaded.add(library);
        } catch (LinkageError e) {
            throw new IOException("Cannot load " + key, e);
        }
    }
}
