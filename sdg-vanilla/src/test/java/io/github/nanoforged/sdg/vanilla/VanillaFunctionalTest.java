package io.github.nanoforged.sdg.vanilla;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.tools.ToolProvider;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class VanillaFunctionalTest {
    @TempDir Path root;
    void write(String name, String text) throws Exception {
        var file = root.resolve(name); Files.createDirectories(file.getParent()); Files.writeString(file, text);
    }
    GradleRunner runner(String... arguments) {
        var args = new ArrayList<>(List.of(arguments)); args.addAll(List.of("--stacktrace", "--offline", "--max-workers=1"));
        return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withArguments(args);
    }
    void settings() throws Exception { write("settings.gradle", "rootProject.name = 'example'"); }
    @Test void resourceOnlyModPackagesWithoutJavaOrGameAcquisitionAndReusesConfigurationCache() throws Exception {
        settings();
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                version = '1.2'
                starsector { version = '0.98a-RC8' }
                vanilla {
                    name = 'Example'; author = 'Author'
                    dependency('other_mod', '2.0')
                    extraMetadata.put('custom', [enabled: true])
                }
                """);
        write("assets/data/config/settings.json", "{\"example\":true}");
        var result = runner("releaseZip", "--configuration-cache").build();
        assertNull(result.task(":compileJava")); assertNull(result.task(":acquireStarsectorApi"));
        String metadata = Files.readString(root.resolve("build/staging/example/mod_info.json"));
        assertTrue(metadata.contains("\"version\": \"1.2\""));
        assertTrue(metadata.contains("\"jars\": []")); assertTrue(metadata.contains("other_mod"));
        try (var zip = new ZipFile(root.resolve("build/dist/example-1.2.zip").toFile())) {
            assertNotNull(zip.getEntry("example/mod_info.json"));
            assertNotNull(zip.getEntry("example/data/config/settings.json"));
        }
        assertTrue(runner("releaseZip", "--configuration-cache").build().getOutput().contains("Reusing configuration cache."));
    }
    @Test void customArtifactAndIncludedLibrariesAgreeWithDistributionMetadata() throws Exception {
        settings(); fakeGame();
        write("build.gradle", """
                plugins { id 'java'; id 'io.github.nanoforged.sdg.vanilla' }
                version = '1'
                starsector { version = '0.98a-RC8'; localGameDirectory = layout.projectDirectory.dir('game') }
                tasks.register('customJar', Jar) {
                    from sourceSets.main.output
                    exclude '**/Hidden.class'
                    archiveClassifier = 'custom'
                    manifest { attributes 'Custom-Attribute': 'preserved' }
                }
                vanilla {
                    modPlugin = 'example.Mod'
                    artifact(tasks.named('customJar'))
                    resources { from('extra') { into 'graphics' } }
                }
                dependencies { included files('library.jar') }
                """);
        write("src/main/java/example/Mod.java", "package example; public class Mod {}");
        write("src/main/java/example/Hidden.java", "package example; public class Hidden {}");
        write("extra/image.txt", "asset"); emptyZip(root.resolve("library.jar"));
        runner("releaseZip").build();
        var stage = root.resolve("build/staging/example");
        assertTrue(Files.readString(stage.resolve("mod_info.json")).contains("libs/library.jar"));
        assertTrue(Files.exists(stage.resolve("libs/library.jar")));
        assertTrue(Files.exists(stage.resolve("graphics/image.txt")));
        try (var jar = new ZipFile(stage.resolve("jars/example.jar").toFile())) {
            assertNotNull(jar.getEntry("example/Mod.class")); assertNull(jar.getEntry("example/Hidden.class"));
        }
    }
    @Test void runUsesPackagedModsWithoutLeakingSourceSetClassesAndPreservesSaves() throws Exception {
        settings(); fakeGame();
        write("build.gradle", """
                plugins { id 'java'; id 'io.github.nanoforged.sdg.vanilla' }
                starsector { version = '0.98a-RC8'; localGameDirectory = layout.projectDirectory.dir('game') }
                tasks.named('jar') { exclude '**/Hidden.class' }
                vanilla { modPlugin = 'example.Mod' }
                """);
        write("src/main/java/example/Mod.java", "package example; public class Mod {}");
        write("src/main/java/example/Hidden.java", "package example; public class Hidden {}");
        write("run/saves/preserved.txt", "save");
        runner("runGame", "generateStarsectorRuns", "--configuration-cache").build();
        assertEquals("save", Files.readString(root.resolve("run/saves/preserved.txt")));
        assertEquals("isolated", Files.readString(root.resolve("run/logs/test-launch.txt")));
        assertTrue(Files.exists(root.resolve(".run/runGame.run.xml")));
        assertTrue(Files.exists(root.resolve(".vscode/sdg.code-workspace")));
        assertTrue(runner("runGame", "generateStarsectorRuns", "--configuration-cache").build()
                .getOutput().contains("Reusing configuration cache."));
    }
    @Test void replacingCoreModVersionRemovesOnlyUnmodifiedManagedJars() throws Exception {
        settings(); fakeGame();
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                starsector {
                    version = '0.98a-RC8'
                    localGameDirectory = layout.projectDirectory.dir('game')
                    runs.game.coreMods.from(providers.gradleProperty('coremodFile').map { file(it) })
                }
                """);
        write("example-1.jar", "version one");
        write("example-2.jar", "version two");
        write("run/mods/coremods/unrelated.jar", "installed by user");
        runner("prepareRunGame", "-PcoremodFile=example-1.jar", "--configuration-cache").build();
        assertTrue(Files.exists(root.resolve("run/mods/coremods/example-1.jar")));
        runner("prepareRunGame", "-PcoremodFile=example-2.jar", "--configuration-cache").build();
        assertFalse(Files.exists(root.resolve("run/mods/coremods/example-1.jar")));
        assertEquals("version two", Files.readString(root.resolve("run/mods/coremods/example-2.jar")));
        assertEquals("installed by user", Files.readString(root.resolve("run/mods/coremods/unrelated.jar")));
        write("run/mods/coremods/example-2.jar", "replaced by user");
        runner("prepareRunGame", "-PcoremodFile=example-1.jar", "--configuration-cache").build();
        assertEquals("replaced by user", Files.readString(root.resolve("run/mods/coremods/example-2.jar")));
        assertTrue(runner("prepareRunGame", "-PcoremodFile=example-1.jar", "--configuration-cache").build()
                .getOutput().contains("Reusing configuration cache."));
    }
    @Test void renamedAndRemovedModsAreDisabledAndUnmodifiedDirectoriesAreCleaned() throws Exception {
        settings(); fakeGame();
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                starsector { version = '0.98a-RC8'; localGameDirectory = file('game') }
                vanilla.id = providers.gradleProperty('modId').get()
                tasks.named('prepareRunGame') {
                    if (providers.gradleProperty('removeMod').isPresent()) mods.setFrom([])
                }
                """);
        write("assets/data/feature.txt", "mod feature");
        write("run/mods/user_mod/mod_info.json", "{\"id\":\"user_mod\"}");
        write("run/mods/enabled_mods.json", "{\"enabledMods\":[\"user_mod\"]}");
        write("run/saves/preserved.txt", "save");
        runner("prepareRunGame", "-PmodId=old_id", "--configuration-cache").build();
        runner("prepareRunGame", "-PmodId=new_id", "--configuration-cache").build();
        assertFalse(Files.exists(root.resolve("run/mods/old_id")));
        assertTrue(Files.exists(root.resolve("run/mods/new_id/mod_info.json")));
        String enabled = Files.readString(root.resolve("run/mods/enabled_mods.json"));
        assertFalse(enabled.contains("old_id")); assertTrue(enabled.contains("new_id")); assertTrue(enabled.contains("user_mod"));
        assertTrue(runner("prepareRunGame", "-PmodId=new_id", "--configuration-cache").build()
                .getOutput().contains("Reusing configuration cache."));
        runner("prepareRunGame", "-PmodId=new_id", "-PremoveMod", "--configuration-cache").build();
        assertFalse(Files.exists(root.resolve("run/mods/new_id")));
        assertFalse(Files.readString(root.resolve("run/mods/enabled_mods.json")).contains("new_id"));
        assertTrue(Files.exists(root.resolve("run/mods/user_mod/mod_info.json")));
        assertEquals("save", Files.readString(root.resolve("run/saves/preserved.txt")));
    }
    @Test void removedModWithUserEditsIsPreservedAndUnsafeStateCannotDeleteOtherDirectories() throws Exception {
        settings(); fakeGame();
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                starsector { version = '0.98a-RC8'; localGameDirectory = file('game') }
                vanilla.id = providers.gradleProperty('modId').get()
                """);
        write("assets/data/feature.txt", "original");
        runner("prepareRunGame", "-PmodId=old_id").build();
        write("run/mods/old_id/data/feature.txt", "user edit");
        write("run/mods/old_id/user.txt", "user file");
        runner("prepareRunGame", "-PmodId=new_id").build();
        assertEquals("user edit", Files.readString(root.resolve("run/mods/old_id/data/feature.txt")));
        assertEquals("user file", Files.readString(root.resolve("run/mods/old_id/user.txt")));
        assertTrue(Files.exists(root.resolve("run/mods/old_id/mod_info.json")));
        assertFalse(Files.readString(root.resolve("run/mods/enabled_mods.json")).contains("old_id"));
        write("run/outside/keep.txt", "untouched");
        write("run/.sdg-mods.json", "{\"../outside\":\"invalid\"}");
        assertTrue(runner("prepareRunGame", "-PmodId=new_id").buildAndFail().getOutput()
                .contains("Invalid or reserved run mod id"));
        assertEquals("untouched", Files.readString(root.resolve("run/outside/keep.txt")));
    }
    @Test void deploymentAndAcquisitionSupportWindowsLinuxAndMacLayouts() throws Exception {
        settings();
        for (String core : List.of("windows/starsector-core", "linux", "mac/Starsector.app/Contents/Resources/Java")) {
            emptyZipWithParents(root.resolve(core + "/starfarer.api.jar"));
            emptyZip(root.resolve(core + "/starfarer.api.zip"));
        }
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                version = '1'
                starsector {
                    version = '0.98a-RC8'
                    platform = providers.gradleProperty('gamePlatform').get()
                    localGameDirectory = file(providers.gradleProperty('gameDir').get())
                }
                vanilla {
                    id = 'layout_test'
                    if (providers.gradleProperty('deployment').isPresent())
                        deploymentDirectory = file(providers.gradleProperty('deployment').get())
                }
                """);
        write("assets/data/feature.txt", "asset");
        for (String location : List.of("windows", "windows/starsector-core", "linux", "mac",
                "mac/Starsector.app", "mac/Starsector.app/Contents/Resources/Java")) {
            String platform = location.startsWith("windows") ? "windows" : location.equals("linux") ? "linux" : "macos";
            runner("toGame", "acquireStarsectorApi", "-PgameDir=" + location,
                    "-PgamePlatform=" + platform, "--configuration-cache").build();
            String mods = location.startsWith("windows") ? "windows/mods" : location.equals("linux") ? "linux/mods"
                    : "mac/Starsector.app/mods";
            assertTrue(Files.exists(root.resolve(mods + "/layout_test/mod_info.json")), location);
            assertFalse(Files.exists(root.resolve("windows/starsector-core/mods")), location);
            assertFalse(Files.exists(root.resolve("mac/Starsector.app/Contents/Resources/Java/mods")), location);
            assertTrue(Files.isRegularFile(root.resolve(".gradle/starsector/0.98a-RC8/"
                    + platform + "/api/starfarer.api-sources.jar")));
        }
        assertTrue(runner("toGame", "acquireStarsectorApi", "-PgameDir=mac/Starsector.app/Contents/Resources/Java",
                "-PgamePlatform=macos", "--configuration-cache").build()
                .getOutput().contains("Reusing configuration cache."));
        runner("toGame", "-PgameDir=does-not-exist", "-PgamePlatform=linux", "-Pdeployment=custom-mod").build();
        assertTrue(Files.exists(root.resolve("custom-mod/mod_info.json")));
    }
    @Test void runUsesPlatformNativePathsAndFlagsFromAnIndependentContentDirectory() throws Exception {
        settings(); fakeGame();
        for (String layout : List.of("linux", "mac/Starsector.app/Contents/Resources/Java")) {
            Path content = root.resolve(layout); Files.createDirectories(content);
            for (String name : List.of("starfarer.api.jar", "starfarer.api.zip", "starfarer_obf.jar"))
                Files.copy(root.resolve("game/starsector-core/" + name), content.resolve(name));
            Files.createDirectories(content.resolve(layout.equals("linux") ? "native/linux" : "native/macosx"));
            write(layout + "/saves/user.txt", "local save");
            write(layout + "/mods/user/mod_info.json", "{\"id\":\"user\"}");
        }
        write("run/starsector-core/old.jar", "old Windows workspace");
        write("build.gradle", """
                plugins { id 'io.github.nanoforged.sdg.vanilla' }
                starsector {
                    version = '0.98a-RC8'
                    platform = providers.gradleProperty('gamePlatform').get()
                    localGameDirectory = file(providers.gradleProperty('gameDir').get())
                }
                """);
        for (String platform : List.of("linux", "macos")) {
            String layout = platform.equals("linux") ? "linux" : "mac/Starsector.app";
            runner("runGame", "-PgamePlatform=" + platform, "-PgameDir=" + layout, "--configuration-cache").build();
            var properties = new java.util.Properties();
            try (var in = Files.newInputStream(root.resolve("run/logs/layout.properties"))) { properties.load(in); }
            assertEquals(root.resolve("run/game").toRealPath(), Path.of(properties.getProperty("user.dir")).toRealPath());
            assertEquals(root.resolve("run/game/native/" + (platform.equals("linux") ? "linux" : "macosx")),
                    Path.of(properties.getProperty("java.library.path")));
            assertEquals("true", properties.getProperty("com.fs.starfarer.settings."
                    + (platform.equals("linux") ? "linux" : "osx")));
            assertFalse(properties.getProperty("java.class.path").contains("starsector-core"));
            assertFalse(Files.exists(root.resolve("run/game/saves/user.txt")));
            assertFalse(Files.exists(root.resolve("run/game/mods/user")));
            assertTrue(Files.exists(root.resolve("run/starsector-core/old.jar")));
        }
        assertTrue(runner("runGame", "-PgamePlatform=macos", "-PgameDir=mac/Starsector.app", "--configuration-cache")
                .build().getOutput().contains("Reusing configuration cache."));
    }
    private static void emptyZipWithParents(Path path) throws Exception {
        Files.createDirectories(path.getParent()); emptyZip(path);
    }
    void fakeGame() throws Exception {
        var core = root.resolve("game/starsector-core"); Files.createDirectories(core);
        emptyZip(core.resolve("starfarer.api.jar")); emptyZip(core.resolve("starfarer.api.zip"));
        write("launcher/com/fs/starfarer/StarfarerLauncher.java", """
                package com.fs.starfarer;
                public class StarfarerLauncher {
                    public static void main(String[] args) throws Exception {
                        try {
                            Class.forName("example.Hidden");
                            throw new AssertionError("Mod classes leaked onto the system classpath");
                        } catch (ClassNotFoundException expected) {}
                        java.nio.file.Files.writeString(java.nio.file.Path.of(
                            System.getProperty("com.fs.starfarer.settings.paths.logs"), "test-launch.txt"), "isolated");
                        try (var out = java.nio.file.Files.newOutputStream(java.nio.file.Path.of(
                                System.getProperty("com.fs.starfarer.settings.paths.logs"), "layout.properties"))) {
                            System.getProperties().store(out, "Launch layout");
                        }
                    }
                }
                """);
        Path classes = root.resolve("launcher/classes"); Files.createDirectories(classes);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "--release", "17",
                "-d", classes.toString(), root.resolve("launcher/com/fs/starfarer/StarfarerLauncher.java").toString()));
        try (var out = new ZipOutputStream(Files.newOutputStream(core.resolve("starfarer_obf.jar")));
             var paths = Files.walk(classes)) {
            for (var file : paths.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(classes.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, out); out.closeEntry();
            }
        }
    }
    static void emptyZip(Path file) throws Exception { try (var out = new ZipOutputStream(Files.newOutputStream(file))) {} }
}
