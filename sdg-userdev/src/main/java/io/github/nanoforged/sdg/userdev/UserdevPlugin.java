package io.github.nanoforged.sdg.userdev;

import io.github.nanoforged.sdg.StarsectorExtension;
import io.github.nanoforged.sdg.StarsectorPlugin;
import java.util.List;
import org.gradle.api.*;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.compile.JavaCompile;

public class UserdevPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getPluginManager().apply(StarsectorPlugin.class);
        var starsector = project.getExtensions().getByType(StarsectorExtension.class);
        var extension = project.getExtensions().create("userdev", UserdevExtension.class);
        extension.getDevelopmentNamespace().convention(starsector.getMappings().getEnabled().map(mapped -> mapped ? "named" : "obf"));
        extension.getProductionNamespace().convention(extension.getDevelopmentNamespace());
        extension.getMixinVersion().convention("0.17.4+mixin.0.8.7");
        extension.getMappings().convention(starsector.getMappings().getFile());
        starsector.getAccessTransformers().from(extension.getAccessTransformers());
        extension.getMixin().configureEach(spec -> {
            spec.getUseAnnotationProcessor().convention(false);
            spec.getRefmap().convention(project.getName() + "." + spec.getName() + ".refmap.json");
            spec.getConfigs().convention(List.of());
        });
        project.getPluginManager().withPlugin("java", unused -> {
            var javaModel = project.getExtensions().getByType(JavaPluginExtension.class);
            var jar = project.getTasks().named("jar", Jar.class);
            var remap = project.getTasks().register("reobfJar", RemapJar.class, task -> {
                task.setGroup(StarsectorPlugin.GROUP);
                task.getInputFile().convention(jar.flatMap(Jar::getArchiveFile));
                task.getMappings().convention(extension.getMappings());
                task.getFromNamespace().convention(extension.getDevelopmentNamespace());
                task.getToNamespace().convention("obf");
                task.getAnnotationProcessorUsed().convention(project.provider(() -> extension.getMixin().stream()
                        .anyMatch(m -> m.getUseAnnotationProcessor().get())));
                task.getStaticMixinRemapping().convention(task.getAnnotationProcessorUsed().map(ap -> !ap));
                task.getClasspath().from(javaModel.getSourceSets().named("main").map(s -> s.getCompileClasspath()));
                task.getOutputFile().convention(project.getLayout().getBuildDirectory().file(
                        project.provider(() -> "libs/" + project.getName() + "-" + project.getVersion() + "-obf.jar")));
            });
            jar.configure(task -> {
                var mixinConfigs = project.provider(() -> extension.getMixin().stream()
                        .flatMap(spec -> spec.getConfigs().get().stream()).distinct().toList());
                task.getInputs().property("starsectorNamespace", extension.getDevelopmentNamespace());
                task.getInputs().property("mixinConfigs", mixinConfigs);
                task.getManifest().attributes(java.util.Map.of("Starsector-Namespace", extension.getDevelopmentNamespace()));
                task.getManifest().attributes(java.util.Map.of("Starsector-Access-Transformer-Namespace", extension.getDevelopmentNamespace()));
                task.from(extension.getAccessTransformers(), copy -> copy.into("META-INF/starsector/access-transformers"));
            });
            project.afterEvaluate(p -> {
                var mixinConfigs = extension.getMixin().stream()
                        .flatMap(spec -> spec.getConfigs().get().stream()).distinct().toList();
                if (!mixinConfigs.isEmpty())
                    jar.configure(task -> task.getManifest().attributes(java.util.Map.of("MixinConfigs", String.join(",", mixinConfigs))));
                if (!extension.getAccessTransformers().isEmpty() && !starsector.getMappings().getEnabled().get())
                    throw new GradleException("Workspace AT requires mappings and a source-recompilation recipe");
                for (var spec : extension.getMixin()) {
                    var sourceSet = javaModel.getSourceSets().findByName(spec.getName());
                    if (sourceSet == null) throw new GradleException("Unknown Mixin SourceSet: " + spec.getName());
                    if (!spec.getUseAnnotationProcessor().get()) continue;
                    if (!extension.getMappings().isPresent()) throw new GradleException("Mixin AP requires userdev.mappings");
                    var mappings = project.getTasks().register("write" + capitalize(spec.getName()) + "MixinMappings", WriteMixinMappings.class, task -> {
                        task.getMappings().set(extension.getMappings());
                        task.getFromNamespace().set(extension.getDevelopmentNamespace());
                        task.getToNamespace().set(extension.getProductionNamespace());
                        task.getOutputFile().set(project.getLayout().getBuildDirectory().file("mixin/" + spec.getName() + "/input.srg"));
                    });
                    project.getDependencies().add(sourceSet.getAnnotationProcessorConfigurationName(),
                            "net.fabricmc:sponge-mixin:" + extension.getMixinVersion().get());
                    var args = project.getObjects().newInstance(MixinCompilerArguments.class);
                    var refmap = project.getLayout().getBuildDirectory().file("mixin/" + spec.getName() + "/" + spec.getRefmap().get());
                    var additionalMappings = project.getLayout().getBuildDirectory().file("mixin/" + spec.getName() + "/extra.srg");
                    args.getMappings().set(mappings.flatMap(WriteMixinMappings::getOutputFile));
                    args.getRefmap().set(refmap);
                    args.getAdditionalMappings().set(additionalMappings);
                    var compile = project.getTasks().named(sourceSet.getCompileJavaTaskName(), JavaCompile.class);
                    compile.configure(task -> { task.dependsOn(mappings); task.getOptions().getCompilerArgumentProviders().add(args); });
                    jar.configure(task -> { task.dependsOn(compile); task.from(refmap); });
                    remap.configure(task -> { task.dependsOn(compile); task.getAdditionalMappings().from(additionalMappings); });
                }
            });
        });
    }
    private static String capitalize(String text) { return Character.toUpperCase(text.charAt(0)) + text.substring(1); }
}
