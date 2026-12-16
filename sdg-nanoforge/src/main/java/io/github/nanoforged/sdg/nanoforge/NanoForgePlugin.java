package io.github.nanoforged.sdg.nanoforge;

import io.github.nanoforged.sdg.StarsectorExtension;
import io.github.nanoforged.sdg.StarsectorPlugin;
import io.github.nanoforged.sdg.userdev.UserdevPlugin;
import io.github.nanoforged.sdg.tasks.SynthesizeGame;
import org.gradle.api.*;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.Jar;

public class NanoForgePlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getPluginManager().apply(UserdevPlugin.class);
        project.getPluginManager().apply("java-library");
        var starsector = project.getExtensions().getByType(StarsectorExtension.class);
        starsector.getMappings().getEnabled().convention(true);
        starsector.getNanoforge().getEnabled().convention(true);
        configureUserdev(project, starsector);
        var extension = project.getExtensions().create("coremod", CoreModExtension.class);
        extension.getJarFile().convention(project.getTasks().named("jar", Jar.class).flatMap(Jar::getArchiveFile));
        var compile = project.getConfigurations().getByName("starsectorCompileDependencies");
        var loader = StarsectorPlugin.resolvable(project, "nanoForgeCompile");
        loader.getAttributes().attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                project.getObjects().named(org.gradle.api.attributes.Usage.class, org.gradle.api.attributes.Usage.JAVA_RUNTIME));
        loader.defaultDependencies(deps -> deps.add(project.getDependencies().create(
                starsector.getNanoforge().getArtifact().get())));
        project.getDependencies().add(compile.getName(), project.files(loader));
        var mixins = StarsectorPlugin.resolvable(project, "nanoForgeMixins");
        mixins.setTransitive(false);
        mixins.defaultDependencies(deps -> deps.add(project.getDependencies().create(
                starsector.getNanoforge().getArtifact().get() + ":mixins")));
        starsector.getRuns().configureEach(run -> {
            run.getCoreMods().from(extension.getJarFile());
            run.getSystemProperties().put("nanoforge.mixins", mixins.getElements().map(files -> {
                if (files.size() != 1) throw new GradleException("Expected exactly one NanoForge mixins JAR");
                return files.iterator().next().getAsFile().getAbsolutePath();
            }));
        });
    }

    private static void configureUserdev(Project project, StarsectorExtension starsector) {
        var nanoForge = starsector.getNanoforge();
        nanoForge.getUserdevArtifact().convention(project.getProviders().gradleProperty("sdgNanoForgeUserdevArtifact")
                .orElse(nanoForge.getArtifact().map(coordinate -> coordinate + ":userdev@zip")));
        var configuration = StarsectorPlugin.resolvable(project, "nanoForgeUserdev");
        configuration.setTransitive(false);
        configuration.defaultDependencies(deps -> deps.add(project.getDependencies().create(nanoForge.getUserdevArtifact().get())));
        var archiveFile = configuration.getElements().map(files -> {
            if (files.size() != 1) throw new GradleException("Expected one NanoForge userdev ZIP");
            return files.iterator().next().getAsFile();
        });
        var archive = project.getLayout().file(archiveFile);
        var profile = project.getProviders().of(NanoForgeUserdev.class, spec -> spec.getParameters().getArchive().set(archiveFile));
        var prepare = project.getTasks().register("prepareNanoForgeUserdev", PrepareNanoForgeUserdev.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP);
            task.getArchive().set(archive);
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("starsector/nanoforge-userdev"));
        });
        starsector.getVersion().convention(profile.map(NanoForgeUserdev.Profile::gameVersion));
        starsector.getMappings().getRecipeArtifact().convention(project.getProviders().gradleProperty("sdgRecipeArtifact")
                .orElse(profile.map(NanoForgeUserdev.Profile::recipeArtifact)));
        starsector.getRuntimeArtifact().convention(project.getProviders().gradleProperty("sdgRuntimeArtifact")
                .orElse(profile.map(NanoForgeUserdev.Profile::runtimeArtifact)));
        var i18n = starsector.getI18n();
        i18n.getEnabled().convention(profile.map(NanoForgeUserdev.Profile::i18nEnabled));
        i18n.getToolArtifact().convention(project.getProviders().gradleProperty("sdgI18nToolArtifact")
                .orElse(profile.map(NanoForgeUserdev.Profile::i18nToolArtifact))
                .orElse("io.github.nanoforged:i18nhook-tools:0.1.0-SNAPSHOT"));
        i18n.getRuntimeSourcesArtifact().convention(project.getProviders().gradleProperty("sdgI18nRuntimeSourcesArtifact")
                .orElse(profile.map(NanoForgeUserdev.Profile::i18nRuntimeSourcesArtifact))
                .orElse("io.github.nanoforged:i18nhook-runtime:0.1.0-SNAPSHOT:sources"));
        i18n.getRuntimeLibraries().convention(profile.map(NanoForgeUserdev.Profile::i18nRuntimeLibraries));
        i18n.getProjectDirectory().convention(profile.flatMap(value -> value.i18nEnabled()
                ? prepare.flatMap(task -> task.getOutputDirectory().dir("i18n"))
                : project.getLayout().getProjectDirectory().dir(starsector.getVersion().zip(starsector.getPlatform(),
                        (version, platform) -> "i18n/" + version + "/" + platform)))
                .orElse(project.getLayout().getProjectDirectory().dir(starsector.getVersion().zip(starsector.getPlatform(),
                        (version, platform) -> "i18n/" + version + "/" + platform))));
        project.getTasks().withType(SynthesizeGame.class).configureEach(task -> {
            task.getRequiredPlatform().set(profile.map(NanoForgeUserdev.Profile::platform));
            task.getRequiredVersion().set(profile.map(NanoForgeUserdev.Profile::gameVersion));
        });
        starsector.getRuns().configureEach(run -> {
            run.getMainClass().convention(profile.map(NanoForgeUserdev.Profile::mainClass));
            run.getJavaVersion().convention(profile.map(NanoForgeUserdev.Profile::javaVersion));
            run.getJvmArgs().convention(profile.map(NanoForgeUserdev.Profile::jvmArgs));
            run.getSystemProperties().putAll(profile.map(NanoForgeUserdev.Profile::systemProperties));
        });
    }
}
