package io.github.nanoforged.sdg;

import io.github.nanoforged.sdg.internal.Json;
import java.io.File;
import java.util.LinkedHashMap;
import javax.inject.Inject;
import org.gradle.api.Named;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

/** An ordered, optional executable-JAR transform of the decompiler's bytecode input. */
public abstract class BytecodeTransformSpec implements Named {
    private final String name;
    @Inject public BytecodeTransformSpec(String name) {
        if (!name.matches("[A-Za-z][A-Za-z0-9]{0,22}")) throw new IllegalArgumentException("Invalid transform name: " + name);
        this.name = name;
        getEnabled().convention(true);
        getArguments().convention(java.util.List.of());
        getPathVariables().convention(java.util.Map.of());
    }
    @Override public String getName() { return name; }
    public abstract Property<Boolean> getEnabled();
    public abstract Property<String> getToolArtifact();
    public abstract RegularFileProperty getTool();
    public abstract ListProperty<String> getArguments();
    public abstract MapProperty<String, String> getPathVariables();
    public abstract ConfigurableFileCollection getData();

    public String descriptor() {
        var config = new LinkedHashMap<String, Object>();
        config.put("id", name);
        config.put("tool", getTool().getLocationOnly().get().getAsFile().getAbsolutePath());
        config.put("args", getArguments().get());
        config.put("pathVariables", new java.util.TreeMap<>(getPathVariables().get()));
        config.put("inputs", getData().getFiles().stream().map(File::getAbsolutePath).toList());
        return Json.GSON.toJson(config);
    }
}
