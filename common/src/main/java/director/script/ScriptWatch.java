package director.script;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_DELETE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY;
import static java.nio.file.StandardWatchEventKinds.OVERFLOW;

public final class ScriptWatch implements AutoCloseable {
    public enum Source { JSON, KUBEJS }
    private static final long QUIET_NANOS = TimeUnit.MILLISECONDS.toNanos(300);

    private final Path folder;
    private final Source source;
    private final WatchService service;
    private final WatchKey parentKey;
    private final Thread worker;
    private final AtomicReference<Map<Path, String>> ready = new AtomicReference<>();
    private Set<WatchKey> folderKeys = new HashSet<>();
    private Map<Path, String> delivered;
    private volatile IOException failure;
    private volatile boolean closed;

    public ScriptWatch(Path folder) throws IOException {
        this(folder, Source.KUBEJS);
    }

    public ScriptWatch(Path folder, Source source) throws IOException {
        this.source = java.util.Objects.requireNonNull(source);
        Path absolute = folder.toAbsolutePath().normalize();
        Path parent = absolute.getParent().toRealPath();
        this.folder = parent.resolve(absolute.getFileName());
        service = parent.getFileSystem().newWatchService();
        try {
            parentKey = register(parent);
            delivered = snapshot();
        } catch (IOException | RuntimeException e) {
            try {
                service.close();
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
        worker = new Thread(this::watch, "Director watch " + source);
        worker.setDaemon(true);
        worker.start();
    }

    public Source source() { return source; }

    public boolean poll() {
        if (closed) {
            return false;
        }
        if (failure != null) {
            throw new UncheckedIOException(failure);
        }
        var current = ready.getAndSet(null);
        if (current == null || current.equals(delivered)) {
            return false;
        }
        delivered = current;
        return true;
    }

    @Override
    public void close() throws IOException {
        closed = true;
        try {
            service.close();
        } finally {
            worker.interrupt();
        }
    }

    private void watch() {
        try {
            while (!closed) {
                if (!readEvents(service.take())) {
                    continue;
                }
                ready.set(null);
                long lastChange = System.nanoTime();
                while (!closed) {
                    long remaining = QUIET_NANOS - (System.nanoTime() - lastChange);
                    var key = service.poll(Math.max(0, remaining), TimeUnit.NANOSECONDS);
                    if (key != null) {
                        if (readEvents(key)) {
                            lastChange = System.nanoTime();
                        }
                        continue;
                    }
                    try {
                        var current = snapshot();
                        boolean changed = false;
                        while ((key = service.poll()) != null) {
                            changed |= readEvents(key);
                        }
                        if (!changed) {
                            ready.set(current);
                            break;
                        }
                    } catch (NoSuchFileException ignored) {
                        // A save can move files while the tree is being read.
                    }
                    lastChange = System.nanoTime();
                }
            }
        } catch (InterruptedException | ClosedWatchServiceException ignored) {
            // Closing the watch wakes the worker.
        } catch (IOException e) {
            failure = e;
        }
    }

    private boolean readEvents(WatchKey key) throws IOException {
        boolean relevant = false;
        for (var event : key.pollEvents()) {
            if (key == parentKey) {
                relevant |= event.kind() == OVERFLOW || folder.getFileName().equals(event.context());
            } else {
                relevant |= folderKeys.contains(key);
            }
        }
        if (!key.reset() && key == parentKey) {
            throw new IOException("The parent of the Director watch folder is no longer available");
        }
        return relevant;
    }

    private Map<Path, String> snapshot() throws IOException {
        var nextKeys = new HashSet<WatchKey>();
        var files = new HashMap<Path, String>();
        String suffix = source == Source.JSON ? ".json" : ".js";
        if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
                    // JSON shots are direct children only, matching ShotFiles.read().
                    if (source == Source.JSON && !directory.equals(folder)) return FileVisitResult.SKIP_SUBTREE;
                    if (!directory.equals(directory.toRealPath())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    var key = register(directory);
                    folderKeys.add(key);
                    nextKeys.add(key);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (attrs.isRegularFile() && file.getFileName().toString().endsWith(suffix)) {
                        files.put(folder.relativize(file), hash(file));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        for (var previous : folderKeys) {
            if (!nextKeys.contains(previous)) {
                previous.cancel();
            }
        }
        folderKeys = nextKeys;
        return files;
    }

    private WatchKey register(Path directory) throws IOException {
        return directory.register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE);
    }

    private static String hash(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
