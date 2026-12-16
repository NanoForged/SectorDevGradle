package io.github.nanoforged.sdg.nanoforge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NanoForgeUserdevFunctionalTest {
    @TempDir Path root;

    private GradleRunner runner(String... tasks) {
        var arguments = new java.util.ArrayList<>(List.of(tasks));
        arguments.addAll(List.of("--offline", "--configuration-cache", "--stacktrace", "--max-workers=1"));
        return GradleRunner.create().withPluginClasspath().withProjectDir(root.toFile()).withArguments(arguments);
    }

    @Test void helpDoesNotResolveThePlatformOrGame() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'isolated'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg.nanoforge' }
                starsector.nanoforge.artifact = 'unavailable.example:platform:never-published'
                """);
        assertTrue(runner("help").build().getOutput().contains("BUILD SUCCESSFUL"));
        assertFalse(Files.exists(root.resolve(".gradle/starsector")));
    }

    @Test void configurationCacheTracksPlatformContractChanges() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'isolated'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg.nanoforge' }
                dependencies { nanoForgeUserdev files('platform.zip') }
                tasks.register('inspectPlatform') {
                    def runtime = starsector.runtimeArtifact
                    inputs.property('runtimeArtifact', runtime)
                    doLast { println("RUNTIME=" + inputs.properties.runtimeArtifact) }
                }
                """);
        profile("first");
        assertTrue(runner("inspectPlatform").build().getOutput().contains("RUNTIME=example:runtime:first"));
        assertTrue(runner("inspectPlatform").build().getOutput().contains("Reusing configuration cache."));
        profile("second");
        var changed = runner("inspectPlatform").build().getOutput();
        assertTrue(changed.contains("RUNTIME=example:runtime:second"), changed);
    }

    private void profile(String revision) throws Exception {
        profile(revision, 2);
    }

    @Test void rejectsTheRemovedUserdevContract() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'old-profile'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg.nanoforge' }
                dependencies { nanoForgeUserdev files('platform.zip') }
                tasks.register('inspectPlatform') {
                    inputs.property('runtime', starsector.runtimeArtifact)
                    doLast { println(inputs.properties.runtime) }
                }
                """);
        profile("old", 1);
        assertTrue(runner("inspectPlatform").buildAndFail().getOutput().contains("Unsupported NanoForge userdev spec; expected 2"));
    }

    private void profile(String revision, int spec) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(root.resolve("platform.zip")))) {
            zip.putNextEntry(new ZipEntry("config.json"));
            zip.write(("""
                    {
                      "spec": %d,
                      "game": {"version": "fixture", "platform": "windows", "language": "en", "variant": "base"},
                      "recipeArtifact": "example:recipe:1@zip", "runtimeArtifact": "example:runtime:%s", "namespace": "named",
                      "runs": {"game": {"mainClass": "example.Main", "javaVersion": 17, "jvmArgs": [], "systemProperties": {}}},
                      "i18n": {"enabled": false, "runtimeLibraries": []}
                    }
                    """).formatted(spec, revision).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }
}
