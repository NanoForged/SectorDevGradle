package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.internal.Json;
import io.github.nanoforged.sdg.internal.GameLayout;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.*;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Updates a user-owned run directory while preserving saves and other mods")
public abstract class PrepareRun extends DefaultTask {
    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE) public abstract DirectoryProperty getGameDirectory();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getMods();
    @InputFiles @PathSensitive(PathSensitivity.NAME_ONLY) public abstract ConfigurableFileCollection getCoreMods();
    @InputFile @Optional @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getSynthesizedGame();
    @Input public abstract Property<Boolean> getMapped();
    @Internal public abstract DirectoryProperty getRunDirectory();
    @Inject protected abstract FileSystemOperations getFileSystem();

    @TaskAction public void prepare() throws Exception {
        var root = getRunDirectory().get().getAsFile().toPath().toAbsolutePath().normalize();
        var core = root.resolve(GameLayout.RUN_CONTENT_DIRECTORY);
        Files.createDirectories(root);
        getFileSystem().sync(spec -> {
            spec.from(getGameDirectory()); spec.into(core);
            spec.exclude("*.zip", "*-sources.jar", ".fossic-*", ".sdg-*");
            spec.exclude("mods/**", "saves/**", "screenshots/**", "logs/**");
            if (getMapped().get()) spec.exclude("*_obf.jar");
            if (getSynthesizedGame().isPresent()) spec.from(getSynthesizedGame());
        });
        for (String dir : List.of("mods", "saves", "screenshots", "logs")) Files.createDirectories(root.resolve(dir));
        var enabled = new LinkedHashSet<String>();
        var enabledFile = root.resolve("mods/enabled_mods.json");
        if (Files.isRegularFile(enabledFile)) {
            var json = Json.read(enabledFile).getAsJsonObject();
            if (json.has("enabledMods")) json.getAsJsonArray("enabledMods").forEach(e -> enabled.add(e.getAsString()));
        }
        var stagedMods = new LinkedHashMap<String, File>();
        for (File mod : getMods()) {
            var metadata = Json.read(mod.toPath().resolve("mod_info.json")).getAsJsonObject();
            String id = metadata.get("id").getAsString();
            validateModId(id);
            if (stagedMods.putIfAbsent(id, mod) != null) throw new GradleException("Duplicate run mod id: " + id);
        }
        var modsDirectory = root.resolve("mods");
        var managedModsFile = root.resolve(".sdg-mods.json");
        if (Files.isRegularFile(managedModsFile)) {
            for (var entry : Json.read(managedModsFile).getAsJsonObject().entrySet()) {
                String id = entry.getKey();
                validateModId(id);
                if (stagedMods.containsKey(id)) continue;
                enabled.remove(id);
                var previous = modsDirectory.resolve(id).normalize();
                if (!previous.getParent().equals(modsDirectory))
                    throw new GradleException("Managed Mod is outside run directory: " + id);
                if (entry.getValue().getAsString().equals(directoryHash(previous))) {
                    // Check the resolved target before a recursive delete. A
                    // user-created junction must not redirect cleanup elsewhere.
                    var resolved = previous.toRealPath();
                    if (!resolved.startsWith(root.toRealPath())
                            || !resolved.getParent().equals(modsDirectory.toRealPath()))
                        throw new GradleException("Managed Mod resolves outside run directory: " + id);
                    getFileSystem().delete(spec -> spec.delete(resolved));
                }
            }
        }
        var managedMods = new LinkedHashMap<String, String>();
        for (var entry : stagedMods.entrySet()) {
            String id = entry.getKey();
            var destination = modsDirectory.resolve(id);
            getFileSystem().sync(spec -> { spec.from(entry.getValue()); spec.into(destination); });
            enabled.add(id);
            String digest = directoryHash(destination);
            if (digest != null) managedMods.put(id, digest);
        }
        Json.write(enabledFile, Map.of("enabledMods", new ArrayList<>(enabled)));
        Json.write(managedModsFile, managedMods);
        var coremodFiles = new LinkedHashMap<String, File>();
        for (File mod : getCoreMods()) {
            if (coremodFiles.putIfAbsent(mod.getName(), mod) != null)
                throw new GradleException("Duplicate CoreMod file: " + mod.getName());
        }
        var managedFile = root.resolve(".sdg-coremods.json");
        var coremodDirectory = root.resolve("mods/coremods").toAbsolutePath().normalize();
        if (Files.isRegularFile(managedFile)) {
            for (var entry : Json.read(managedFile).getAsJsonObject().entrySet()) {
                String name = entry.getKey();
                if (name.contains("/") || name.contains("\\") || name.contains(":")
                        || name.equals(".") || name.equals(".."))
                    throw new GradleException("Invalid managed CoreMod filename: " + name);
                var previous = coremodDirectory.resolve(name).normalize();
                if (!previous.getParent().equals(coremodDirectory))
                    throw new GradleException("Managed CoreMod is outside run directory: " + name);
                if (!coremodFiles.containsKey(name) && Files.isRegularFile(previous)
                        && sha256(previous).equals(entry.getValue().getAsString()))
                    Files.delete(previous);
            }
        }
        var managed = new LinkedHashMap<String, String>();
        for (File mod : coremodFiles.values()) {
            getFileSystem().copy(spec -> { spec.from(mod); spec.into(root.resolve("mods/coremods")); });
            managed.put(mod.getName(), sha256(mod.toPath()));
        }
        Json.write(managedFile, managed);
    }

    private static void validateModId(String id) {
        if (!id.matches("[A-Za-z0-9_.-]+") || id.equals(".") || id.equals("..")
                || id.equalsIgnoreCase("coremods") || id.equalsIgnoreCase("enabled_mods.json"))
            throw new GradleException("Invalid or reserved run mod id: " + id);
    }

    /** Extra files, edits and links relinquish ownership of the old directory. */
    private static String directoryHash(Path directory) throws Exception {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return null;
        Path realDirectory = directory.getParent().toRealPath().resolve(directory.getFileName());
        if (!directory.toRealPath().equals(realDirectory)) return null;
        var digest = MessageDigest.getInstance("SHA-256");
        try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted().toList()) {
                if (Files.isSymbolicLink(path)) return null;
                if (!path.toRealPath().equals(realDirectory.resolve(directory.relativize(path)))) return null;
                String name = directory.relativize(path).toString().replace('\\', '/');
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    digest.update(("D\0" + name + "\0").getBytes(StandardCharsets.UTF_8));
                } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    digest.update(("F\0" + name + "\0" + sha256(path) + "\0").getBytes(StandardCharsets.UTF_8));
                } else return null;
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String sha256(Path path) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = new byte[65536];
            int count;
            while ((count = in.read(bytes)) != -1) digest.update(bytes, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
