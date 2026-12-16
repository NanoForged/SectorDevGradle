package io.github.nanoforged.sdg.nanoforge;

import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ArchiveOperations;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;

/** Materializes only the platform's immutable Hook baseline in the build directory. */
@CacheableTask
public abstract class PrepareNanoForgeUserdev extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getArchive();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();
    @Inject protected abstract ArchiveOperations getArchives();
    @Inject protected abstract FileSystemOperations getFiles();

    @TaskAction public void prepare() {
        getFiles().sync(spec -> {
            spec.from(getArchives().zipTree(getArchive()), copy -> copy.include("config.json", "i18n/project.json", "i18n/sources/**"));
            spec.into(getOutputDirectory());
        });
    }
}
