package io.github.nanoforged.sdg.tasks;

import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.process.ExecOperations;
import org.gradle.work.DisableCachingByDefault;

/** Creates an editable translation project; the extractor refuses to overwrite one. */
@DisableCachingByDefault(because = "Creates a user-owned translation project")
public abstract class ExtractI18nProject extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getInputJar();
    @Classpath public abstract ConfigurableFileCollection getToolFiles();
    @Input public abstract Property<String> getNamespace();
    @Internal public abstract DirectoryProperty getProjectDirectory();
    @Nested public abstract Property<JavaLauncher> getJavaLauncher();
    @Inject protected abstract ExecOperations getExec();

    @TaskAction public void extract() {
        getExec().javaexec(exec -> {
            exec.setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
            exec.getMainClass().set("-jar");
            exec.args(getToolFiles().getSingleFile().getAbsolutePath(), "extract",
                    "--input", getInputJar().get().getAsFile().getAbsolutePath(),
                    "--project", getProjectDirectory().get().getAsFile().getAbsolutePath(),
                    "--namespace", getNamespace().get());
        }).assertNormalExitValue();
    }
}
