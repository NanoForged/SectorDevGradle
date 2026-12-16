package io.github.nanoforged.sdg.vanilla;

import java.util.Map;
import javax.inject.Inject;
import org.gradle.api.Action;
import org.gradle.api.file.CopySpec;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;

public abstract class VanillaExtension {
    private final CopySpec resources;
    @Inject public VanillaExtension(CopySpec resources) { this.resources = resources; }
    public abstract Property<String> getId();
    public abstract Property<String> getName();
    public abstract Property<String> getAuthor();
    public abstract Property<String> getVersion();
    public abstract Property<String> getDescription();
    public abstract Property<String> getGameVersion();
    public abstract Property<String> getModPlugin();
    public abstract Property<Boolean> getTotalConversion();
    public abstract ListProperty<Map<String, String>> getDependencies();
    public abstract MapProperty<String, Object> getExtraMetadata();
    public abstract RegularFileProperty getJarFile();
    public abstract DirectoryProperty getDeploymentDirectory();
    public CopySpec getResources() { return resources; }
    public void resources(Action<? super CopySpec> action) { action.execute(resources); }
    public void artifact(TaskProvider<? extends AbstractArchiveTask> task) { getJarFile().set(task.flatMap(AbstractArchiveTask::getArchiveFile)); }
    public void dependency(String id) { getDependencies().add(Map.of("id", id)); }
    public void dependency(String id, String version) { getDependencies().add(Map.of("id", id, "version", version)); }
}
