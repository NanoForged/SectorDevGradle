package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.internal.GameLayout;
import java.util.List;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Starts an interactive game process")
public abstract class RunGame extends JavaExec {
    @Internal public abstract DirectoryProperty getRunDirectory();
    @Input public abstract Property<String> getPlatform();
    @Input public abstract Property<Boolean> getNanoForge();
    @Input public abstract Property<Boolean> getVerifyBytecode();
    @Input public abstract ListProperty<String> getGameJvmArgs();
    @Input public abstract ListProperty<String> getGameArgs();
    @Input public abstract MapProperty<String, String> getGameProperties();
    @Input public abstract MapProperty<String, String> getGameEnvironment();

    @Override @TaskAction public void exec() {
        var root = getRunDirectory().get().getAsFile();
        var core = new java.io.File(root, GameLayout.RUN_CONTENT_DIRECTORY);
        setWorkingDir(core);
        systemProperty("java.library.path", GameLayout.nativeDirectory(core.toPath(), getPlatform().get()).toString());
        if (getPlatform().get().equals("linux")) systemProperty("com.fs.starfarer.settings.linux", "true");
        if (getPlatform().get().equals("macos")) systemProperty("com.fs.starfarer.settings.osx", "true");
        for (String name : List.of("saves", "screenshots", "logs", "mods"))
            systemProperty("com.fs.starfarer.settings.paths." + name, new java.io.File(root, name).getAbsolutePath());
        if (getNanoForge().get()) {
            systemProperty("java.system.class.loader", "com.gtnewhorizons.retrofuturabootstrap.RfbSystemClassLoader");
            // The game has already been synthesized in named. Do not remap it for a second time.
            systemProperty("flux.remapping", "false");
            systemProperty("nanoforge.runtimeNamespace", "named");
        }
        systemProperties(getGameProperties().get());
        environment(getGameEnvironment().get());
        jvmArgs(getGameJvmArgs().get());
        // Explicitly override flags from a custom argument file or platform template.
        jvmArgs(getVerifyBytecode().get() ? "-Xverify:all" : "-noverify");
        setArgs(getGameArgs().get());
        super.exec();
    }
}
