package io.github.nanoforged.sdg.tasks;

import com.thoughtworks.xstream.XStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.tools.ToolProvider;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class XStreamLaunchFunctionalTest {
    @TempDir Path root;

    @Test void java17RunsInitializeAndRoundTripTheGameSerializerWithCachedConfiguration() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'serializer-launch'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg' }
                starsector {
                    version = '0.98a-RC8'
                    localGameDirectory = layout.projectDirectory.dir('game')
                    runs.game.verifyBytecode = true
                    runs.game.jvmArgs = runs.game.jvmArgs.get() + [
                        '-XX:+UnlockDiagnosticVMOptions',
                        '-XX:-BytecodeVerificationLocal', '-XX:-BytecodeVerificationRemote'
                    ]
                }
                """);
        var game = root.resolve("game");
        Files.createDirectories(game);
        try (var zip = new ZipOutputStream(Files.newOutputStream(game.resolve("starfarer.api.jar")))) {}
        var xstream = Path.of(XStream.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Files.copy(xstream, game.resolve("xstream-1.4.10.jar"));
        var source = root.resolve("source/com/fs/starfarer/StarfarerLauncher.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package com.fs.starfarer;
                import com.thoughtworks.xstream.XStream;
                import com.thoughtworks.xstream.io.xml.StaxDriver;
                import java.awt.font.TextAttribute;
                import java.text.AttributedCharacterIterator;
                import java.util.Comparator;
                import java.util.TreeMap;
                public class StarfarerLauncher {
                    public static void main(String[] args) {
                        if (Runtime.version().feature() != 17) throw new AssertionError("Expected Java 17");
                        var vm = java.lang.management.ManagementFactory.getPlatformMXBean(
                            com.sun.management.HotSpotDiagnosticMXBean.class);
                        for (String flag : new String[]{"BytecodeVerificationLocal", "BytecodeVerificationRemote"}) {
                            if (!Boolean.parseBoolean(vm.getVMOption(flag).getValue()))
                                throw new AssertionError("verifyBytecode=true did not override " + flag);
                        }
                        XStream stream = new XStream(new StaxDriver());
                        TreeMap<String, Integer> original = new TreeMap<>(Comparator.reverseOrder());
                        original.put("first", 1);
                        original.put("second", 2);
                        TreeMap<?, ?> loaded = (TreeMap<?, ?>) stream.fromXML(stream.toXML(original));
                        if (!original.equals(loaded) || !"second".equals(loaded.firstKey()))
                            throw new AssertionError("TreeMap comparator was lost");
                        if (stream.fromXML(stream.toXML(TextAttribute.WEIGHT)) != TextAttribute.WEIGHT)
                            throw new AssertionError("TextAttribute singleton was lost");
                        var language = AttributedCharacterIterator.Attribute.LANGUAGE;
                        if (stream.fromXML(stream.toXML(language)) != language)
                            throw new AssertionError("Text attribute singleton was lost");
                        System.out.println("SERIALIZER_ROUND_TRIP_OK");
                    }
                }
                """);
        var classes = root.resolve("classes");
        Files.createDirectories(classes);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-cp", xstream.toString(), "-d", classes.toString(), source.toString()));
        try (var zip = new ZipOutputStream(Files.newOutputStream(game.resolve("starfarer_obf.jar")))) {
            zip.putNextEntry(new ZipEntry("com/fs/starfarer/StarfarerLauncher.class"));
            Files.copy(classes.resolve("com/fs/starfarer/StarfarerLauncher.class"), zip);
            zip.closeEntry();
        }
        var first = runner().build().getOutput();
        assertTrue(first.contains("SERIALIZER_ROUND_TRIP_OK"), first);
        assertFalse(first.contains("Unknown module:"), first);
        assertFalse(first.contains("not in java."), first);
        var cached = runner().build().getOutput();
        assertTrue(cached.contains("Reusing configuration cache."), cached);
        assertTrue(cached.contains("SERIALIZER_ROUND_TRIP_OK"), cached);
    }

    private GradleRunner runner() {
        return GradleRunner.create().withPluginClasspath().withProjectDir(root.toFile()).withArguments(List.of(
                "runGame", "--offline", "--configuration-cache", "--stacktrace", "--max-workers=1"));
    }
}
