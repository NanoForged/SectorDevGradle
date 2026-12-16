package io.github.nanoforged.sdg.userdev;

import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.tree.MemoryMappingTree;
import net.fabricmc.tinyremapper.*;
import net.fabricmc.tinyremapper.extension.mixin.MixinExtension;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class RemapJar extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getInputFile();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getMappings();
    @Classpath public abstract ConfigurableFileCollection getClasspath();
    @InputFiles @PathSensitive(PathSensitivity.NONE) public abstract ConfigurableFileCollection getAdditionalMappings();
    @Input public abstract Property<String> getFromNamespace();
    @Input public abstract Property<String> getToNamespace();
    @Input public abstract Property<Boolean> getStaticMixinRemapping();
    @Input public abstract Property<Boolean> getAnnotationProcessorUsed();
    @OutputFile public abstract RegularFileProperty getOutputFile();

    @TaskAction public void remap() throws Exception {
        if (getStaticMixinRemapping().get() && getAnnotationProcessorUsed().get())
            throw new GradleException("Mixin AP/refmap and static Mixin remapping cannot be enabled together");
        var input = getInputFile().get().getAsFile().toPath();
        var output = getOutputFile().get().getAsFile().toPath();
        if (input.toAbsolutePath().equals(output.toAbsolutePath())) throw new GradleException("Remap output must differ from input");
        Files.createDirectories(output.getParent());
        var temporary = Files.createTempFile(output.getParent(), ".sdg-remap-", ".jar");
        Files.delete(temporary); // ZipFS creates the archive; an existing empty file is not a ZIP.
        var builder = TinyRemapper.newRemapper().withMappings(TinyUtils.createTinyMappingProvider(
                getMappings().get().getAsFile().toPath(), getFromNamespace().get(), getToNamespace().get()));
        if (getStaticMixinRemapping().get()) builder.extension(new MixinExtension());
        for (var extra : getAdditionalMappings()) {
            var tree = new MemoryMappingTree(); MappingReader.read(extra.toPath(), tree);
            builder.withMappings(consumer -> {
                for (var c : tree.getClasses()) {
                    String dst = c.getDstName(0); if (dst == null) continue;
                    consumer.acceptClass(c.getSrcName(), dst);
                    for (var m : c.getMethods()) if (m.getDstName(0) != null)
                        consumer.acceptMethod(new IMappingProvider.Member(c.getSrcName(), m.getSrcName(), m.getSrcDesc()), m.getDstName(0));
                    for (var f : c.getFields()) if (f.getDstName(0) != null)
                        consumer.acceptField(new IMappingProvider.Member(c.getSrcName(), f.getSrcName(), f.getSrcDesc()), f.getDstName(0));
                }
            });
        }
        var remapper = builder.build();
        try {
            try (var consumer = new OutputConsumerPath.Builder(temporary).build()) {
                consumer.addNonClassFiles(input, NonClassCopyMode.FIX_META_INF, remapper);
                remapper.readClassPath(getClasspath().getFiles().stream().map(java.io.File::toPath).toArray(java.nio.file.Path[]::new));
                remapper.readInputs(input); remapper.apply(consumer);
            }
            try (var zip = new ZipFile(temporary.toFile()); var out = new ZipOutputStream(Files.newOutputStream(output))) {
                Manifest manifest;
                var original = zip.getEntry("META-INF/MANIFEST.MF");
                if (original != null) try (var in = zip.getInputStream(original)) { manifest = new Manifest(in); }
                else { manifest = new Manifest(); manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0"); }
                manifest.getMainAttributes().putValue("Starsector-Namespace", getToNamespace().get());
                var entry = new ZipEntry("META-INF/MANIFEST.MF"); entry.setTime(0); out.putNextEntry(entry);
                manifest.write(out); out.closeEntry();
                var entries = zip.stream().filter(e -> !e.isDirectory() && !e.getName().equals("META-INF/MANIFEST.MF"))
                        .sorted(java.util.Comparator.comparing(ZipEntry::getName)).toList();
                for (var e : entries) {
                    var copy = new ZipEntry(e.getName()); copy.setTime(0); out.putNextEntry(copy);
                    try (var in = zip.getInputStream(e)) { in.transferTo(out); } out.closeEntry();
                }
            }
        } finally { remapper.finish(); Files.deleteIfExists(temporary); }
    }
}
