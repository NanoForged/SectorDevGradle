package io.github.nanoforged.sdg.userdev;

import java.util.List;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;
import org.gradle.process.CommandLineArgumentProvider;

public abstract class MixinCompilerArguments implements CommandLineArgumentProvider {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getMappings();
    @OutputFile public abstract RegularFileProperty getRefmap();
    @OutputFile public abstract RegularFileProperty getAdditionalMappings();
    @Override public Iterable<String> asArguments() {
        getRefmap().get().getAsFile().getParentFile().mkdirs();
        return List.of("-AreobfSrgFile=" + getMappings().get().getAsFile().getAbsolutePath(),
                "-AoutRefMapFile=" + getRefmap().get().getAsFile().getAbsolutePath(),
                "-AoutSrgFile=" + getAdditionalMappings().get().getAsFile().getAbsolutePath(),
                "-AdefaultObfuscationEnv=searge");
    }
}
