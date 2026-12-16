package io.github.nanoforged.sdg.nanoforge;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;

public abstract class CoreModExtension {
    public abstract RegularFileProperty getJarFile();
    public void artifact(TaskProvider<? extends AbstractArchiveTask> task) { getJarFile().set(task.flatMap(AbstractArchiveTask::getArchiveFile)); }
}
