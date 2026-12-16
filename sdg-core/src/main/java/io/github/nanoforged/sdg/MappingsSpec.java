package io.github.nanoforged.sdg;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;

public abstract class MappingsSpec {
    public abstract Property<Boolean> getEnabled();
    public abstract Property<String> getRecipeArtifact();
    public abstract DirectoryProperty getRecipeDirectory();
    public abstract RegularFileProperty getFile();
}
