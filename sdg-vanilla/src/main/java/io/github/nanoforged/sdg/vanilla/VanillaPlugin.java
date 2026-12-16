package io.github.nanoforged.sdg.vanilla;

import io.github.nanoforged.sdg.StarsectorExtension;
import io.github.nanoforged.sdg.StarsectorPlugin;
import io.github.nanoforged.sdg.internal.GameLayout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.gradle.api.*;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.bundling.Zip;

public class VanillaPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getPluginManager().apply(StarsectorPlugin.class);
        project.getPluginManager().apply("base");
        var starsector = project.getExtensions().getByType(StarsectorExtension.class);
        var resources = project.copySpec();
        resources.from(project.getLayout().getProjectDirectory().dir("assets"));
        var extension = project.getExtensions().create("vanilla", VanillaExtension.class, resources);
        extension.getId().convention(project.getName());
        extension.getName().convention(project.getName());
        extension.getAuthor().convention("");
        extension.getVersion().convention(project.provider(() -> project.getVersion().toString()));
        extension.getDescription().convention("");
        extension.getGameVersion().convention(starsector.getVersion());
        extension.getTotalConversion().convention(false);
        extension.getDependencies().convention(List.of());
        extension.getExtraMetadata().convention(Map.of());
        extension.getDeploymentDirectory().convention(project.getLayout().dir(
                starsector.getLocalGameDirectory().zip(extension.getId(), (directory, id) ->
                        GameLayout.locate(directory.getAsFile().toPath()).modsDirectory().resolve(id).toFile())));
        var included = project.getConfigurations().create("included", c -> {
            c.setCanBeConsumed(false); c.setCanBeResolved(true);
            c.setDescription("Libraries distributed and loaded inside this mod");
        });
        project.getPluginManager().withPlugin("java", unused -> {
            extension.getJarFile().convention(project.getTasks().named("jar", Jar.class).flatMap(Jar::getArchiveFile));
            project.getConfigurations().getByName("compileOnly").extendsFrom(included);
        });
        var metadata = project.getTasks().register("generateModInfo", GenerateModInfo.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP);
            task.getJarFile().set(extension.getJarFile()); task.getLibraries().from(included);
            task.getDependencies().set(extension.getDependencies());
            task.getMetadata().set(project.provider(() -> {
                var data = new LinkedHashMap<String, Object>();
                data.put("id", extension.getId().get()); data.put("name", extension.getName().get());
                data.put("author", extension.getAuthor().get()); data.put("version", extension.getVersion().get());
                data.put("description", extension.getDescription().get()); data.put("gameVersion", extension.getGameVersion().get());
                data.put("totalConversion", extension.getTotalConversion().get());
                if (extension.getModPlugin().isPresent()) data.put("modPlugin", extension.getModPlugin().get());
                for (var field : extension.getExtraMetadata().get().entrySet()) {
                    if (data.containsKey(field.getKey()) || field.getKey().equals("jars") || field.getKey().equals("dependencies"))
                        throw new GradleException("Use the typed vanilla property for reserved metadata field: " + field.getKey());
                    data.put(field.getKey(), field.getValue());
                }
                return data;
            }));
            task.getOutputFile().set(project.getLayout().getBuildDirectory().file("generated/starsector/mod_info.json"));
        });
        var stage = project.getTasks().register("stageMod", Sync.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP); task.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
            task.from(metadata.flatMap(GenerateModInfo::getOutputFile));
            task.from(extension.getJarFile().map(file -> List.of(file)).orElse(List.of()), spec -> {
                spec.into("jars"); spec.rename(name -> extension.getId().get() + ".jar");
            });
            task.from(included, spec -> spec.into("libs"));
            task.with(resources);
            task.into(project.getLayout().getBuildDirectory().dir(extension.getId().map(id -> "staging/" + id)));
        });
        project.getTasks().register("toGame", Sync.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP); task.from(stage); task.into(extension.getDeploymentDirectory());
            task.doFirst(unused -> {
                if (!extension.getDeploymentDirectory().isPresent())
                    throw new GradleException("Set vanilla.deploymentDirectory or starsector.localGameDirectory for toGame");
            });
        });
        var release = project.getTasks().register("releaseZip", Zip.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP); task.from(stage, spec -> spec.into(extension.getId()));
            task.getArchiveFileName().set(extension.getId().zip(extension.getVersion(), (id, version) -> id + "-" + version + ".zip"));
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("dist"));
            task.setPreserveFileTimestamps(false); task.setReproducibleFileOrder(true);
        });
        project.getTasks().named("assemble").configure(task -> task.dependsOn(release));
        starsector.getRuns().configureEach(run -> run.getMods().from(stage));
    }
}
