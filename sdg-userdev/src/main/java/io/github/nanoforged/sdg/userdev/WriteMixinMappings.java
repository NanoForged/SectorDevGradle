package io.github.nanoforged.sdg.userdev;

import java.nio.file.Files;
import java.util.ArrayList;
import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.tree.MemoryMappingTree;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class WriteMixinMappings extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getMappings();
    @Input public abstract Property<String> getFromNamespace();
    @Input public abstract Property<String> getToNamespace();
    @OutputFile public abstract RegularFileProperty getOutputFile();
    @TaskAction public void write() throws Exception {
        var tree = new MemoryMappingTree();
        MappingReader.read(getMappings().get().getAsFile().toPath(), tree);
        int from = tree.getNamespaceId(getFromNamespace().get()), to = tree.getNamespaceId(getToNamespace().get());
        if (from == -2 || to == -2) throw new GradleException("Mixin mapping namespaces are missing");
        var lines = new ArrayList<String>();
        for (var c : tree.getClasses()) {
            if (c.getName(from) == null || c.getName(to) == null) continue;
            lines.add("CL: " + c.getName(from) + " " + c.getName(to));
            for (var f : c.getFields()) if (f.getName(from) != null && f.getName(to) != null)
                lines.add("FD: " + c.getName(from) + "/" + f.getName(from) + " " + c.getName(to) + "/" + f.getName(to));
            for (var m : c.getMethods()) if (m.getName(from) != null && m.getName(to) != null)
                lines.add("MD: " + c.getName(from) + "/" + m.getName(from) + " " + m.getDesc(from)
                        + " " + c.getName(to) + "/" + m.getName(to) + " " + m.getDesc(to));
        }
        var output = getOutputFile().get().getAsFile().toPath();
        Files.createDirectories(output.getParent()); Files.write(output, lines);
    }
}
