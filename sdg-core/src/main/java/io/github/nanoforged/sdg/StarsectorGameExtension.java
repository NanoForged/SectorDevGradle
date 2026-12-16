package io.github.nanoforged.sdg;

import io.github.nanoforged.sdg.tasks.AcquireGame;
import javax.inject.Inject;
import org.gradle.api.file.Directory;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileTree;
import org.gradle.api.file.RegularFile;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;

/** Original game inputs. Each file provider carries its acquisition task dependency. */
public abstract class StarsectorGameExtension {
    private final Provider<Directory> jarDirectory;
    private final Provider<Directory> runtimeDirectory;
    private final FileTree jars;

    @Inject
    public StarsectorGameExtension(TaskProvider<AcquireGame> jarTask, TaskProvider<AcquireGame> runtimeTask,
                                   ObjectFactory objects) {
        jarDirectory = jarTask.flatMap(AcquireGame::getOutputDirectory);
        runtimeDirectory = runtimeTask.flatMap(AcquireGame::getOutputDirectory);
        jars = objects.fileCollection().from(jarDirectory).getAsFileTree()
                .matching(patterns -> patterns.include("*.jar").exclude("*-sources.jar"));
    }

    public abstract Property<String> getVersion();
    public abstract Property<String> getPlatform();
    public abstract Property<String> getCatalogUrl();
    public abstract DirectoryProperty getLocalGameDirectory();
    public abstract DirectoryProperty getCacheDirectory();

    public Provider<Directory> getJarDirectory() { return jarDirectory; }
    public Provider<Directory> getRuntimeDirectory() { return runtimeDirectory; }
    public FileTree getJars() { return jars; }
    public Provider<RegularFile> getApiJar() { return jarDirectory.map(dir -> dir.file("starfarer.api.jar")); }
    public FileTree getObfuscatedJars() { return jars.matching(patterns -> patterns.include("*_obf.jar")); }
    public FileTree getLibraries() {
        return jars.matching(patterns -> patterns.exclude("*_obf.jar", "starfarer.api.jar"));
    }
}
