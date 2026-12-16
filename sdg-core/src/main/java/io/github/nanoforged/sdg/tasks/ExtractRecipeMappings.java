package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.archive.GameArchive;
import io.github.nanoforged.sdg.internal.Json;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class ExtractRecipeMappings extends DefaultTask {
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getRecipe();
    @OutputFile public abstract RegularFileProperty getOutputFile();
    @TaskAction public void extract() throws Exception {
        var recipe = getRecipe().getSingleFile();
        var output = getOutputFile().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        if (recipe.isDirectory()) {
            String name = Json.read(recipe.toPath().resolve("config.json")).getAsJsonObject()
                    .getAsJsonObject("data").get("mappings").getAsString();
            Files.copy(GameArchive.safeResolve(recipe.toPath(), name), output, StandardCopyOption.REPLACE_EXISTING);
        } else try (var zip = new java.util.zip.ZipFile(recipe)) {
            com.google.gson.JsonObject config;
            try (var reader = new java.io.InputStreamReader(zip.getInputStream(zip.getEntry("config.json")),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                config = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            }
            String name = config.getAsJsonObject("data").get("mappings").getAsString();
            try (var in = zip.getInputStream(zip.getEntry(name))) { Files.copy(in, output, StandardCopyOption.REPLACE_EXISTING); }
        }
    }
}
