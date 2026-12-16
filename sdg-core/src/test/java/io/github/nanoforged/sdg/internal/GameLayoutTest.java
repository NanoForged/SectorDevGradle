package io.github.nanoforged.sdg.internal;

import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GameLayoutTest {
    @TempDir Path root;

    private Path content(String relative) throws Exception {
        Path content = root.resolve(relative);
        Files.createDirectories(content);
        Files.writeString(content.resolve("starfarer.api.jar"), "api");
        return content;
    }

    @Test void windowsInstallationAndContentDirectoryHaveTheSameModsDirectory() throws Exception {
        Path core = content("windows/starsector-core");
        Path mods = root.resolve("windows/mods");
        assertEquals(new GameLayout(core, mods), GameLayout.locate(root.resolve("windows")));
        assertEquals(new GameLayout(core, mods), GameLayout.locate(core));
    }

    @Test void flatLinuxDirectoryNeedsNoWindowsSubdirectory() throws Exception {
        Path core = content("linux");
        assertEquals(new GameLayout(core, core.resolve("mods")), GameLayout.locate(core));
    }

    @Test void macAppParentAppAndJavaDirectoryResolveToTheSameContent() throws Exception {
        Path core = content("mac/Starsector.app/Contents/Resources/Java");
        var expected = new GameLayout(core, root.resolve("mac/Starsector.app/mods"));
        assertEquals(expected, GameLayout.locate(root.resolve("mac")));
        assertEquals(expected, GameLayout.locate(root.resolve("mac/Starsector.app")));
        assertEquals(expected, GameLayout.locate(core));
    }

    @Test void missingAndAmbiguousInstallationsFailBeforeDeployment() throws Exception {
        assertThrows(GradleException.class, () -> GameLayout.locate(root));
        content("One.app/Contents/Resources/Java");
        content("Two.app/Contents/Resources/Java");
        assertThrows(GradleException.class, () -> GameLayout.locate(root));
    }

    @Test void existingLegacyMacModsDirectoryIsRecognized() throws Exception {
        Path core = content("legacy/Starsector.app/Contents/Resources/Java");
        Files.createDirectories(core.resolve("mods"));
        assertEquals(core.resolve("mods"), GameLayout.locate(core).modsDirectory());
        Path appMods = root.resolve("legacy/Starsector.app/mods");
        Files.createDirectories(appMods);
        assertEquals(appMods, GameLayout.locate(core).modsDirectory());
    }

    @Test void nativeDirectoryUsesExistingPlatformNames() throws Exception {
        Path content = content("natives");
        for (String name : new String[]{"windows", "linux", "macosx"})
            Files.createDirectories(content.resolve("native/" + name));
        assertEquals(content.resolve("native/windows"), GameLayout.nativeDirectory(content, "windows"));
        assertEquals(content.resolve("native/linux"), GameLayout.nativeDirectory(content, "linux"));
        assertEquals(content.resolve("native/macosx"), GameLayout.nativeDirectory(content, "macos"));
    }
}
