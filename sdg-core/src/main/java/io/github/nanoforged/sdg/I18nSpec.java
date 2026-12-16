package io.github.nanoforged.sdg;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/** Optional source-injected I18nHook installation in a mapped game workspace. */
public abstract class I18nSpec {
    public abstract Property<Boolean> getEnabled();
    public abstract Property<String> getToolArtifact();
    public abstract Property<String> getRuntimeSourcesArtifact();
    public abstract ListProperty<String> getRuntimeLibraries();
    public abstract Property<String> getNamespace();
    public abstract DirectoryProperty getProjectDirectory();
}
