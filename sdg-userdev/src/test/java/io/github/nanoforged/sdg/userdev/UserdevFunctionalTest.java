package io.github.nanoforged.sdg.userdev;

import java.net.URLClassLoader;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.tools.ToolProvider;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class UserdevFunctionalTest {
    @TempDir Path root;
    void write(String name, String text) throws Exception {
        var path = root.resolve(name); Files.createDirectories(path.getParent()); Files.writeString(path, text);
    }
    GradleRunner runner(String... arguments) {
        var args = new ArrayList<>(List.of(arguments)); args.addAll(List.of("--offline", "--stacktrace", "--max-workers=1"));
        return GradleRunner.create().withPluginClasspath().withProjectDir(root.toFile()).withArguments(args);
    }
    void fixtures() throws Exception {
        write("settings.gradle", "rootProject.name = 'testmod'");
        write("mappings.tiny", "tiny\t2\t0\tobf\tnamed\nc\ta/A\texample/Target\n\tm\t()I\ta\tanswer\n");
        compileJar("named", "example/Target.java", "package example; public class Target { public int answer() { return 42; } }", null);
        compileJar("obf", "a/A.java", "package a; public class A { public int a() { return 42; } }", null);
        compileJar("mod", "example/Mod.java",
                "package example; public class Mod { public static int value(example.Target t) { return t.answer(); } }", root.resolve("named.jar"));
    }
    void compileJar(String name, String sourcePath, String source, Path cp) throws Exception {
        write(name + "/src/" + sourcePath, source);
        var classes = root.resolve(name + "/classes"); Files.createDirectories(classes);
        var args = new ArrayList<>(List.of("--release", "17", "-d", classes.toString()));
        if (cp != null) args.addAll(List.of("-classpath", cp.toString()));
        args.add(root.resolve(name + "/src/" + sourcePath).toString());
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        try (var zip = new ZipOutputStream(Files.newOutputStream(root.resolve(name + ".jar")));
             var paths = Files.walk(classes)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\nExample-Attribute: retained\nStarsector-Namespace: named\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
            for (var path : paths.filter(Files::isRegularFile).toList()) {
                zip.putNextEntry(new ZipEntry(classes.relativize(path).toString().replace('\\', '/')));
                Files.copy(path, zip); zip.closeEntry();
            }
        }
    }
    @Test void explicitReobfChangesDescriptorsAndCallsAndKeepsManifest() throws Exception {
        fixtures();
        write("build.gradle", """
                import io.github.nanoforged.sdg.userdev.RemapJar
                plugins { id 'io.github.nanoforged.sdg.userdev' }
                tasks.register('remapTest', RemapJar) {
                    inputFile = layout.projectDirectory.file('mod.jar')
                    mappings = layout.projectDirectory.file('mappings.tiny')
                    classpath.from('named.jar')
                    fromNamespace = 'named'; toNamespace = 'obf'
                    staticMixinRemapping = true; annotationProcessorUsed = false
                    outputFile = layout.buildDirectory.file('mod-obf.jar')
                }
                """);
        runner("remapTest", "--configuration-cache").build();
        Path output = root.resolve("build/mod-obf.jar");
        try (var zip = new ZipFile(output.toFile()); var in = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF"))) {
            var attributes = new Manifest(in).getMainAttributes();
            assertEquals("obf", attributes.getValue("Starsector-Namespace"));
            assertEquals("retained", attributes.getValue("Example-Attribute"));
        }
        try (var loader = new URLClassLoader(new java.net.URL[]{output.toUri().toURL(), root.resolve("obf.jar").toUri().toURL()}, null)) {
            var target = loader.loadClass("a.A");
            assertEquals(42, loader.loadClass("example.Mod").getMethod("value", target).invoke(null, target.getConstructor().newInstance()));
        }
        assertTrue(runner("remapTest", "--configuration-cache").build().getOutput().contains("Reusing configuration cache."));
        write("build.gradle", Files.readString(root.resolve("build.gradle")).replace("annotationProcessorUsed = false", "annotationProcessorUsed = true"));
        assertTrue(runner("remapTest").buildAndFail().getOutput().contains("cannot be enabled together"));
    }
    @Test void mixinMappingsAreDirectionalAndDescriptorAware() throws Exception {
        fixtures();
        write("build.gradle", """
                import io.github.nanoforged.sdg.userdev.WriteMixinMappings
                plugins { id 'io.github.nanoforged.sdg.userdev' }
                tasks.register('mixinMappings', WriteMixinMappings) {
                    mappings = layout.projectDirectory.file('mappings.tiny')
                    fromNamespace = 'named'; toNamespace = 'obf'
                    outputFile = layout.buildDirectory.file('mixin.srg')
                }
                """);
        runner("mixinMappings").build();
        String output = Files.readString(root.resolve("build/mixin.srg"));
        assertTrue(output.contains("CL: example/Target a/A"));
        assertTrue(output.contains("MD: example/Target/answer ()I a/A/a ()I"));
    }
    @Test void annotationProcessorProducesAndPackagesRefmapWithReobfuscatedShadow() throws Exception {
        fixtures();
        String processorClasspath = System.getProperty("sdg.test.mixinClasspath");
        assertNotNull(processorClasspath);
        Path processorRepository = root.resolve("processor-libs");
        Files.createDirectories(processorRepository);
        for (String entry : processorClasspath.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            Path artifact = Path.of(entry);
            Files.copy(artifact, processorRepository.resolve(artifact.getFileName()));
        }
        write("build.gradle", """
                plugins {
                    id 'java'
                    id 'io.github.nanoforged.sdg.userdev'
                }
                version = '1.0'
                repositories { flatDir { dirs 'processor-libs' } }
                configurations.starsectorCompileDependencies.dependencies.clear()
                dependencies {
                    compileOnly files('named.jar')
                    compileOnly fileTree('processor-libs')
                    annotationProcessor fileTree('processor-libs')
                }
                userdev {
                    developmentNamespace = 'named'
                    productionNamespace = 'obf'
                    mappings = layout.projectDirectory.file('mappings.tiny')
                    mixin {
                        main {
                            useAnnotationProcessor = true
                            refmap = 'example.refmap.json'
                            configs.add('example.mixins.json')
                        }
                    }
                }
                """);
        write("src/main/java/example/TargetMixin.java", """
                package example;
                import org.spongepowered.asm.mixin.Mixin;
                import org.spongepowered.asm.mixin.Shadow;
                import org.spongepowered.asm.mixin.injection.At;
                import org.spongepowered.asm.mixin.injection.Inject;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
                @Mixin(Target.class)
                public abstract class TargetMixin {
                    @Shadow public abstract int answer();
                    @Inject(method = "answer()I", at = @At("HEAD"))
                    private void beforeAnswer(CallbackInfoReturnable<Integer> callback) {}
                }
                """);
        write("src/main/resources/example.mixins.json", """
                {"required":true,"package":"example","refmap":"example.refmap.json","mixins":["TargetMixin"]}
                """);
        runner("reobfJar", "--configuration-cache").build();
        try (var zip = new ZipFile(root.resolve("build/libs/testmod-1.0-obf.jar").toFile())) {
            try (var stream = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF"))) {
                assertEquals("example.mixins.json", new Manifest(stream).getMainAttributes().getValue("MixinConfigs"));
            }
            var entry = zip.getEntry("example.refmap.json");
            assertNotNull(entry);
            String refmap;
            try (var stream = zip.getInputStream(entry)) {
                refmap = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            assertTrue(refmap.contains("La/A;a()I"), refmap);
            try (var stream = zip.getInputStream(zip.getEntry("example/TargetMixin.class"))) {
                var node = new org.objectweb.asm.tree.ClassNode();
                new org.objectweb.asm.ClassReader(stream).accept(node, 0);
                assertTrue(node.methods.stream().anyMatch(method -> method.name.equals("a") && method.desc.equals("()I")));
            }
        }
        assertTrue(runner("reobfJar", "--configuration-cache").build().getOutput().contains("Reusing configuration cache."));
    }
}
