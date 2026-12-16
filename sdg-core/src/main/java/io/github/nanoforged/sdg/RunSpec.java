package io.github.nanoforged.sdg;

import javax.inject.Inject;
import org.gradle.api.Named;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

public abstract class RunSpec implements Named {
    private final String name;
    @Inject public RunSpec(String name) { this.name = name; }
    @Override public String getName() { return name; }
    public abstract DirectoryProperty getDirectory();
    public abstract Property<String> getMainClass();
    public abstract Property<Integer> getJavaVersion();
    public abstract Property<Boolean> getVerifyBytecode();
    public abstract ListProperty<String> getJvmArgs();
    public abstract ListProperty<String> getArgs();
    public abstract MapProperty<String, String> getSystemProperties();
    public abstract MapProperty<String, String> getEnvironment();
    public abstract ConfigurableFileCollection getMods();
    public abstract ConfigurableFileCollection getCoreMods();
    public abstract ConfigurableFileCollection getClasspath();
}
