package io.github.nanoforged.sdg.vanilla;

import io.github.nanoforged.sdg.internal.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class GenerateModInfo extends DefaultTask {
    @Input public abstract MapProperty<String, Object> getMetadata();
    @Input public abstract ListProperty<Map<String, String>> getDependencies();
    @InputFile @Optional @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getJarFile();
    @InputFiles @PathSensitive(PathSensitivity.NAME_ONLY) public abstract ConfigurableFileCollection getLibraries();
    @OutputFile public abstract RegularFileProperty getOutputFile();

    @TaskAction public void generate() throws Exception {
        var metadata = new LinkedHashMap<>(getMetadata().get());
        String id = String.valueOf(metadata.get("id"));
        if (!id.matches("[A-Za-z0-9_.-]+") || id.equals(".") || id.equals(".."))
            throw new GradleException("vanilla.id must be a safe mod directory name: " + id);
        if (!getJarFile().isPresent() && metadata.containsKey("modPlugin"))
            throw new GradleException("vanilla.modPlugin requires a JAR artifact; apply java or select vanilla.artifact(...)");
        var jars = new ArrayList<String>();
        if (getJarFile().isPresent()) jars.add("jars/" + id + ".jar");
        var libraryNames = new LinkedHashSet<String>();
        for (var file : getLibraries().getFiles().stream().sorted(java.util.Comparator.comparing(java.io.File::getName)).toList()) {
            if (!file.getName().endsWith(".jar")) throw new GradleException("included expects JAR files: " + file);
            if (!libraryNames.add(file.getName())) throw new GradleException("Included library filename collision: " + file.getName());
            jars.add("libs/" + file.getName());
        }
        metadata.put("jars", jars);
        metadata.put("dependencies", getDependencies().get());
        Json.write(getOutputFile().get().getAsFile().toPath(), metadata);
    }
}
