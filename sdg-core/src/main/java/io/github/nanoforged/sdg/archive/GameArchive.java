package io.github.nanoforged.sdg.archive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Properties;
import java.util.zip.CRC32;
import org.apache.commons.compress.archivers.zip.ZipFile;

public final class GameArchive {
    public enum Scope {
        API, JARS, RUNTIME;

        public boolean includes(String path) {
            return switch (this) {
                case API -> path.equals("starfarer.api.jar") || isSource(path);
                case JARS -> !path.contains("/") && path.endsWith(".jar") && !path.endsWith("-sources.jar");
                case RUNTIME -> true;
            };
        }
    }

    private GameArchive() {}

    private static boolean isSource(String path) {
        return path.equals("starfarer.api.zip") || path.equals("starfarer.api-sources.jar");
    }

    public static void extract(ZipFile zip, Path destination, boolean runtime) throws IOException {
        extract(zip, destination, runtime ? Scope.RUNTIME : Scope.API);
    }

    public static void extract(ZipFile zip, Path destination, Scope scope) throws IOException {
        var entries = Collections.list(zip.getEntriesInPhysicalOrder());
        var apiEntries = entries.stream().filter(e -> e.getName().endsWith("/starfarer.api.jar")
                || e.getName().equals("starfarer.api.jar")).toList();
        if (apiEntries.size() != 1) throw new IOException("Expected exactly one starfarer.api.jar in game ZIP");
        String apiName = apiEntries.get(0).getName();
        String prefix = apiName.substring(0, apiName.length() - "starfarer.api.jar".length());
        var manifest = new Properties();
        var staged = new LinkedHashMap<Path, Path>();
        try {
            for (var entry : entries) {
                if (entry.isDirectory() || !entry.getName().startsWith(prefix)) continue;
                String relative = entry.getName().substring(prefix.length());
                if (!scope.includes(relative)) continue;
                if (entry.isUnixSymlink()) throw new IOException("Symlink is not supported: " + entry.getName());
                String name = isSource(relative) ? "starfarer.api-sources.jar" : relative;
                Path target = safeResolve(destination, name);
                String key = destination.toAbsolutePath().normalize().relativize(target).toString().replace('\\', '/');
                if (manifest.setProperty(key, entry.getSize() + ":" + entry.getCrc()) != null)
                    throw new IOException("Duplicate game file in ZIP: " + key);
                Files.createDirectories(target.getParent());
                if (Files.isRegularFile(target) && Files.size(target) == entry.getSize()
                        && crc(target) == entry.getCrc()) continue;
                Path temporary = Files.createTempFile(target.getParent(), ".sdg-", ".part");
                staged.put(target, temporary);
                try (var in = zip.getInputStream(entry)) { Files.copy(in, temporary, StandardCopyOption.REPLACE_EXISTING); }
                if (Files.size(temporary) != entry.getSize() || crc(temporary) != entry.getCrc())
                    throw new IOException("ZIP size/CRC mismatch: " + entry.getName());
            }
            if (scope == Scope.API && !manifest.containsKey("starfarer.api-sources.jar"))
                throw new IOException("Official API sources are missing from the selected archive");
            // A failed Range read or corrupt ZIP must leave the previous working files usable.
            for (var file : staged.entrySet()) {
                Files.move(file.getValue(), file.getKey(), StandardCopyOption.REPLACE_EXISTING);
            }
            updateManifest(destination, manifest);
        } finally {
            for (Path temporary : staged.values()) Files.deleteIfExists(temporary);
        }
    }

    private static void updateManifest(Path destination, Properties manifest) throws IOException {
        Path manifestFile = destination.resolve(".sdg-files.properties");
        var previous = new Properties();
        if (Files.isRegularFile(manifestFile)) {
            try (var in = Files.newInputStream(manifestFile)) { previous.load(in); }
        }
        // A revised archive may remove a runtime JAR. Leaving it behind would
        // still put the previous code on the game's wildcard classpath.
        Path realRoot = destination.toRealPath();
        for (String name : previous.stringPropertyNames()) {
            if (manifest.containsKey(name)) continue;
            Path stale = safeResolve(destination, name);
            if (!Files.exists(stale, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isRegularFile(stale, LinkOption.NOFOLLOW_LINKS)
                    || !stale.toRealPath().startsWith(realRoot))
                throw new IOException("Cannot remove stale game entry outside cache: " + name);
            Files.delete(stale);
        }
        try (var out = Files.newOutputStream(manifestFile)) {
            manifest.store(out, "Extracted game entries: size:CRC32");
        }
    }

    /** Verify only the selected entries, even when the full runtime contains thousands of resources. */
    public static boolean copyFromRuntime(Path runtime, Path destination, Scope scope) throws IOException {
        Path index = runtime.resolve(".sdg-files.properties");
        if (!Files.isRegularFile(index)) return false;
        var manifest = new Properties();
        try (var in = Files.newInputStream(index)) { manifest.load(in); }
        manifest.keySet().removeIf(name -> !scope.includes(name.toString()));
        if (scope == Scope.API && !manifest.containsKey("starfarer.api-sources.jar")) return false;
        if (!isComplete(runtime, manifest)) return false;
        for (String entry : manifest.stringPropertyNames()) {
            Files.copy(safeResolve(runtime, entry), safeResolve(destination, entry), StandardCopyOption.REPLACE_EXISTING);
        }
        updateManifest(destination, manifest);
        return true;
    }

    public static boolean isComplete(Path directory) throws IOException {
        Path path = directory.resolve(".sdg-files.properties");
        if (!Files.isRegularFile(path)) return false;
        var manifest = new Properties();
        try (var in = Files.newInputStream(path)) { manifest.load(in); }
        return isComplete(directory, manifest);
    }

    private static boolean isComplete(Path directory, Properties manifest) throws IOException {
        if (!manifest.containsKey("starfarer.api.jar")) return false;
        for (String name : manifest.stringPropertyNames()) {
            var file = safeResolve(directory, name);
            if (!Files.isRegularFile(file)
                    || !manifest.getProperty(name).equals(Files.size(file) + ":" + crc(file))) return false;
        }
        return true;
    }
    public static Path safeResolve(Path directory, String name) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        if (name.contains("\\") || name.contains(":")) throw new IOException("Invalid archive path: " + name);
        Path target = root.resolve(name).normalize();
        if (!target.startsWith(root) || target.equals(root)) throw new IOException("ZIP entry escapes destination: " + name);
        return target;
    }
    private static long crc(Path file) throws IOException {
        var crc = new CRC32();
        try (var in = Files.newInputStream(file)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) != -1) crc.update(b, 0, n); }
        return crc.getValue();
    }
}
