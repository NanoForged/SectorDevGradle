package io.github.nanoforged.sdg.tasks;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class CombineApiSources extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getClasses();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getSources();
    @OutputFile public abstract RegularFileProperty getOutputFile();
    @TaskAction public void combine() throws Exception {
        var output = getOutputFile().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        Set<String> names = new HashSet<>();
        try (var out = new ZipOutputStream(Files.newOutputStream(output))) {
            for (var input : new java.io.File[]{getClasses().get().getAsFile(), getSources().get().getAsFile()}) {
                try (var zip = new ZipFile(input)) {
                    var entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        var entry = entries.nextElement();
                        String name = entry.getName();
                        if (name.startsWith("src/")) name = name.substring(4);
                        if (entry.isDirectory() || !names.add(name)) continue;
                        var copy = new ZipEntry(name); copy.setTime(0);
                        out.putNextEntry(copy);
                        try (var in = zip.getInputStream(entry)) { in.transferTo(out); }
                        out.closeEntry();
                    }
                }
            }
        }
    }
}
