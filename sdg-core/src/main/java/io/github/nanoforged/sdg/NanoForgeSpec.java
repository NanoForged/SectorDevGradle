package io.github.nanoforged.sdg;

import org.gradle.api.provider.Property;

public abstract class NanoForgeSpec {
    public abstract Property<Boolean> getEnabled();
    public abstract Property<String> getVersion();
    public abstract Property<String> getArtifact();
    public abstract Property<String> getUserdevArtifact();
}
