package io.github.nanoforged.sdg.userdev;

import javax.inject.Inject;
import org.gradle.api.Named;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

public abstract class MixinSpec implements Named {
    private final String name;
    @Inject public MixinSpec(String name) { this.name = name; }
    @Override public String getName() { return name; }
    public abstract Property<Boolean> getUseAnnotationProcessor();
    public abstract Property<String> getRefmap();
    public abstract ListProperty<String> getConfigs();
}
