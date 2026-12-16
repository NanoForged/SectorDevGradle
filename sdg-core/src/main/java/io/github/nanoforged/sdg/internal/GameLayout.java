package io.github.nanoforged.sdg.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.gradle.api.GradleException;

/** The API JAR identifies game content independently of the host operating system. */
public record GameLayout(Path contentDirectory, Path modsDirectory) {
    public static final String RUN_CONTENT_DIRECTORY = "game";

    public static GameLayout locate(Path location) {
        Path root = location.toAbsolutePath().normalize();
        var candidates = new ArrayList<>(List.of(root, root.resolve("starsector-core"),
                root.resolve("Contents/Resources/Java")));
        if (Files.isDirectory(root)) {
            try (var children = Files.list(root)) {
                children.filter(Files::isDirectory)
                        .filter(path -> path.getFileName().toString().endsWith(".app"))
                        .sorted().forEach(path -> candidates.add(path.resolve("Contents/Resources/Java")));
            } catch (IOException e) {
                throw new GradleException("Cannot inspect local game directory: " + root, e);
            }
        }
        var contents = candidates.stream().distinct()
                .filter(path -> Files.isRegularFile(path.resolve("starfarer.api.jar"))).toList();
        if (contents.size() != 1) throw new GradleException(
                "localGameDirectory must identify exactly one game containing starfarer.api.jar "
                        + "(content directory, Windows installation, or macOS app): " + root);
        Path content = contents.get(0);
        Path data = content;
        if (content.endsWith("Contents/Resources/Java")
                && content.getNameCount() > 3
                && content.getParent().getParent().getParent().getFileName().toString().endsWith(".app")) {
            data = content.getParent().getParent().getParent();
            // Current authoritative launchers use .app/mods. Older local
            // installations may already keep their mods alongside the JARs.
            if (!Files.isDirectory(data.resolve("mods")) && Files.isDirectory(content.resolve("mods")))
                data = content;
        } else if (content.getFileName() != null
                && content.getFileName().toString().equalsIgnoreCase("starsector-core")) {
            data = content.getParent();
        }
        return new GameLayout(content, data.resolve("mods"));
    }

    public static Path nativeDirectory(Path content, String platform) {
        var names = switch (platform) {
            case "macos" -> List.of("macosx", "macos", "osx");
            case "linux" -> List.of("linux", "linux64");
            default -> List.of(platform);
        };
        return names.stream().map(name -> content.resolve("native").resolve(name))
                .filter(Files::isDirectory).findFirst()
                .orElse(content.resolve("native").resolve(names.get(0)));
    }
}
