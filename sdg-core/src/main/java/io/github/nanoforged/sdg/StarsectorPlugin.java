package io.github.nanoforged.sdg;

import io.github.nanoforged.sdg.tasks.*;
import io.github.nanoforged.sdg.internal.GameLayout;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import org.gradle.api.*;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaToolchainService;

public class StarsectorPlugin implements Plugin<Project> {
    public static final String GROUP = "starsector";
    // Module access used by the RC8 launcher and Starsector-Mod-Template/args.txt.
    // --add-opens takes package names; Buffer.UNSAFE and awt.Rectangle are not packages.
    public static final List<String> DEFAULT_GAME_JVM_ARGS = List.of(
            "-Xms512m", "-Xmx2g", "-Xss4m",
            "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
            "--add-opens=java.base/java.nio=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
            "--add-opens=java.base/java.util.concurrent.locks=ALL-UNNAMED",
            "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
            "--add-opens=java.base/java.lang.ref=ALL-UNNAMED",
            "--add-opens=java.base/java.text=ALL-UNNAMED",
            "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
            "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
            "--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED",
            "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
            "--add-exports=java.base/sun.nio.ch=ALL-UNNAMED");
    @Override public void apply(Project project) {
        project.getPluginManager().apply("jvm-toolchains");
        project.getPluginManager().apply(StarsectorGamePlugin.class);
        var game = project.getExtensions().getByType(StarsectorGameExtension.class);
        var extension = project.getExtensions().create("starsector", StarsectorExtension.class, game);
        extension.getRuntimeVersion().convention("0.1.0-SNAPSHOT");
        extension.getRuntimeArtifact().convention(project.getProviders().gradleProperty("sdgRuntimeArtifact")
                .orElse(extension.getRuntimeVersion().map(version -> "io.github.nanoforged:nanoform-runtime:" + version)));
        var i18n = extension.getI18n();
        Provider<Boolean> mapped = extension.getMappings().getEnabled().map(enabled -> {
            if (!enabled && i18n.getEnabled().get())
                throw new GradleException("I18nHook installation requires starsector.mappings.enabled=true and a source-recompilation recipe");
            return enabled;
        });
        i18n.getToolArtifact().convention(project.getProviders().gradleProperty("sdgI18nToolArtifact")
                .orElse("io.github.nanoforged:i18nhook-tools:0.1.0-SNAPSHOT"));
        i18n.getRuntimeSourcesArtifact().convention(project.getProviders().gradleProperty("sdgI18nRuntimeSourcesArtifact")
                .orElse("io.github.nanoforged:i18nhook-runtime:0.1.0-SNAPSHOT:sources"));
        i18n.getProjectDirectory().convention(project.getLayout().getProjectDirectory().dir(
                extension.getVersion().zip(extension.getPlatform(), (version, platform) -> "i18n/" + version + "/" + platform)));
        extension.getNanoforge().getArtifact().convention(project.getProviders().gradleProperty("sdgNanoForgeArtifact")
                .orElse(extension.getNanoforge().getVersion().map(version -> "io.github.nanoforged.nanoforge:NanoForge:" + version)));
        extension.getMappings().getRecipeArtifact().convention(project.getProviders().gradleProperty("sdgRecipeArtifact")
                .orElse(extension.getVersion().zip(extension.getPlatform(),
                        (version, platform) -> "io.github.nanoforged:starsector-nanoform:" + version + "-" + platform + "-0.1.0-SNAPSHOT@zip")));
        var apiWithSources = project.getTasks().named("prepareStarsectorApi", CombineApiSources.class);
        var recipes = resolvable(project, "starsectorRecipe");
        recipes.setTransitive(false);
        recipes.defaultDependencies(deps -> deps.add(project.getDependencies().create(extension.getMappings().getRecipeArtifact().get())));
        var recipeFiles = project.files(project.provider(() -> extension.getMappings().getRecipeDirectory().isPresent()
                ? extension.getMappings().getRecipeDirectory() : recipes));
        var mappings = project.getTasks().register("extractStarsectorMappings", ExtractRecipeMappings.class, task -> {
            task.getRecipe().from(recipeFiles);
            task.getOutputFile().set(project.getLayout().getBuildDirectory().file("starsector/mappings.tiny"));
        });
        extension.getMappings().getFile().convention(mappings.flatMap(ExtractRecipeMappings::getOutputFile));
        var engine = resolvable(project, "starsectorRuntime");
        var i18nTools = resolvable(project, "starsectorI18nTools");
        i18nTools.setTransitive(false);
        i18nTools.defaultDependencies(deps -> deps.add(project.getDependencies().create(i18n.getToolArtifact().get())));
        var i18nSources = resolvable(project, "starsectorI18nSources");
        i18nSources.setTransitive(false);
        i18nSources.defaultDependencies(deps -> deps.add(project.getDependencies().create(i18n.getRuntimeSourcesArtifact().get())));
        var i18nLibraries = resolvable(project, "starsectorI18nLibraries");
        i18nLibraries.defaultDependencies(deps -> i18n.getRuntimeLibraries().get().forEach(
                coordinate -> deps.add(project.getDependencies().create(coordinate))));
        var optionalI18nLibraries = project.files(i18n.getEnabled().map(enabled -> enabled ? i18nLibraries : List.of()));
        engine.defaultDependencies(deps -> deps.add(project.getDependencies().create(extension.getRuntimeArtifact().get())));
        var orderedTransforms = new java.util.ArrayList<BytecodeTransformSpec>();
        extension.getTransforms().all(transform -> {
            orderedTransforms.add(transform);
            String transformName = transform.getName();
            var transformer = resolvable(project, "starsectorTransform_" + transformName);
            transformer.setTransitive(false);
            transformer.defaultDependencies(deps -> deps.add(project.getDependencies().create(transform.getToolArtifact().get())));
            transform.getTool().convention(project.getLayout().file(transformer.getElements().map(files -> {
                if (files.size() != 1) throw new GradleException("Expected one tool JAR for transform " + transformName);
                return files.iterator().next().getAsFile();
            })));
        });
        // Hook installation is one ordinary transform plus a separate runtime-source injection.
        var hook = extension.getTransforms().create("i18nHook");
        hook.getEnabled().convention(i18n.getEnabled());
        hook.getToolArtifact().convention(i18n.getToolArtifact());
        hook.getArguments().convention(List.of("instrument", "--input", "{input}", "--project", "{project}",
                "--output", "{output}", "--strip-signatures"));
        hook.getPathVariables().put("project", i18n.getProjectDirectory().getLocationOnly().map(dir -> dir.getAsFile().getAbsolutePath()));
        hook.getData().from(i18n.getProjectDirectory().file("project.json"), i18n.getProjectDirectory().dir("sources"));
        var tools = resolvable(project, "starsectorRuntimeTools");
        project.getDependencies().getAttributesSchema().attribute(org.gradle.api.attributes.Bundling.BUNDLING_ATTRIBUTE,
                strategy -> strategy.getDisambiguationRules().add(io.github.nanoforged.sdg.internal.ToolBundlingDisambiguation.class));
        tools.getAttributes().attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                project.getObjects().named(org.gradle.api.attributes.Usage.class, org.gradle.api.attributes.Usage.JAVA_RUNTIME));
        var gameLibraries = resolvable(project, "starsectorGameLibraries");
        gameLibraries.getAttributes().attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                project.getObjects().named(org.gradle.api.attributes.Usage.class, org.gradle.api.attributes.Usage.JAVA_RUNTIME));
        gameLibraries.defaultDependencies(deps -> deps.add(recipeVariant(project, extension, "-dependencies")));
        tools.defaultDependencies(deps -> deps.add(recipeVariant(project, extension, "-tools")));
        var toolchains = project.getExtensions().getByType(JavaToolchainService.class);
        Action<SynthesizeGame> configureSynthesis = task -> {
            task.setGroup(GROUP);
            task.getVersion().set(extension.getVersion());
            task.getPlatform().set(extension.getPlatform());
            task.getNamedOnly().convention(false);
            var activeTransforms = project.provider(() -> task.getNamedOnly().get() ? List.<BytecodeTransformSpec>of()
                    : orderedTransforms.stream().filter(transform -> transform.getEnabled().get()).toList());
            task.getTransforms().set(activeTransforms.map(specs -> specs.stream().map(BytecodeTransformSpec::descriptor).toList()));
            task.getTransformTools().from(activeTransforms.map(specs -> specs.stream().map(BytecodeTransformSpec::getTool).toList()));
            task.getTransformData().from(activeTransforms.map(specs -> specs.stream().map(BytecodeTransformSpec::getData).toList()));
            task.getRuntimeClasspath().from(project.provider(() -> extension.getRuntimeClasspath().isEmpty()
                    ? engine : extension.getRuntimeClasspath()));
            task.getRecipe().from(recipeFiles);
            task.getToolFiles().from(tools);
            task.getGameLibraries().from(gameLibraries, optionalI18nLibraries);
            task.getToolManifest().set(tools.getIncoming().getArtifacts().getResolvedArtifacts()
                    .zip(gameLibraries.getIncoming().getArtifacts().getResolvedArtifacts(),
                            (artifacts, libraries) -> java.util.stream.Stream.concat(artifacts.stream(), libraries.stream()).toList())
                    .map(artifacts -> {
                var result = new LinkedHashMap<String, String>();
                for (var artifact : artifacts) {
                    if (artifact.getId().getComponentIdentifier() instanceof ModuleComponentIdentifier id) {
                        String prefix = id.getModule() + "-" + id.getVersion();
                        String filename = artifact.getFile().getName();
                        String classifier = filename.substring(prefix.length(), filename.lastIndexOf('.'));
                        result.put(id.getGroup() + ":" + id.getModule() + ":" + id.getVersion()
                                + (classifier.isEmpty() ? "" : ":" + classifier.substring(1)), artifact.getFile().getAbsolutePath());
                    }
                }
                return result;
            }));
            task.getGameDirectory().set(game.getJarDirectory());
            task.getAccessTransformers().from(extension.getAccessTransformers());
            task.getInjectedSources().from(extension.getInjectedSources());
            task.getInjectedSources().from(i18n.getEnabled().map(enabled -> enabled ? i18nSources : List.of()));
            task.getMappings().set(extension.getMappings().getFile());
            task.getJavaLauncher().set(toolchains.launcherFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.of(21))));
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("starsector/synthesized"));
            task.getCacheDirectory().set(extension.getCacheDirectory().dir("nanoform"));
        };
        var synthesis = project.getTasks().register("synthesizeStarsector", SynthesizeGame.class, configureSynthesis);
        var named = project.getTasks().register("prepareStarsectorNamed", SynthesizeGame.class, task -> {
            configureSynthesis.execute(task);
            task.setDescription("Produce the clean named JAR used to create an I18nHook project.");
            task.getNamedOnly().set(true);
            task.getInjectedSources().setFrom();
            task.getAccessTransformers().setFrom();
            task.getGameLibraries().setFrom(gameLibraries);
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("starsector/named"));
        });
        project.getTasks().register("extractStarsectorI18n", ExtractI18nProject.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Create a translation project from this recipe's clean named JAR; refuses to overwrite an existing project.");
            task.getInputJar().set(named.flatMap(t -> t.getOutputDirectory().file("starsector-named.jar")));
            task.getToolFiles().from(i18nTools);
            task.getNamespace().set(i18n.getNamespace());
            task.getProjectDirectory().set(i18n.getProjectDirectory());
            task.getJavaLauncher().set(toolchains.launcherFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.of(17))));
        });
        var compile = project.getConfigurations().create("starsectorCompileDependencies", c -> {
            c.setCanBeResolved(false); c.setCanBeConsumed(false);
        });
        ConfigurableFileCollection compileFiles = project.files(apiWithSources.flatMap(CombineApiSources::getOutputFile));
        compileFiles.from(project.provider(() -> mapped.get()
                ? project.files(synthesis.flatMap(t -> t.getOutputDirectory().file("starsector-with-sources.jar"))) : project.files()));
        compileFiles.from(project.provider(() -> mapped.get() ? gameLibraries : project.files()));
        compileFiles.from(project.provider(() -> mapped.get() ? optionalI18nLibraries : List.of()));
        compileFiles.from(mapped.map(enabled -> enabled ? game.getLibraries() : List.of()));
        project.getDependencies().add(compile.getName(), compileFiles);
        project.getPluginManager().withPlugin("java", unused -> {
            var java = project.getExtensions().getByType(JavaPluginExtension.class);
            java.getToolchain().getLanguageVersion().convention(JavaLanguageVersion.of(17));
            java.getSourceSets().configureEach(sourceSet ->
                    project.getConfigurations().getByName(sourceSet.getCompileOnlyConfigurationName()).extendsFrom(compile));
        });
        var launch = resolvable(project, "starsectorLaunch");
        launch.defaultDependencies(deps -> {
            if (extension.getNanoforge().getEnabled().get())
                deps.add(project.getDependencies().create(extension.getNanoforge().getArtifact().get()));
        });
        var ide = project.getTasks().register("generateStarsectorRuns", GenerateIdeRuns.class, task -> {
            task.setGroup(GROUP); task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
            task.getRunTasks().convention(List.of());
        });
        extension.getRuns().all(run -> {
            String suffix = Character.toUpperCase(run.getName().charAt(0)) + run.getName().substring(1);
            String taskName = "run" + suffix;
            run.getDirectory().convention(project.getLayout().getProjectDirectory().dir(run.getName().equals("game") ? "run" : "run/" + run.getName()));
            run.getJavaVersion().convention(17);
            run.getVerifyBytecode().convention(extension.getMappings().getEnabled());
            run.getMainClass().convention(extension.getNanoforge().getEnabled().map(enabled -> enabled
                    ? "io.github.nanoforged.nanoforge.NanoForgeBootstrap" : "com.fs.starfarer.StarfarerLauncher"));
            run.getJvmArgs().convention(DEFAULT_GAME_JVM_ARGS);
            run.getArgs().convention(List.of()); run.getSystemProperties().convention(java.util.Map.of());
            run.getEnvironment().convention(java.util.Map.of());
            var prepare = project.getTasks().register("prepareRun" + suffix, PrepareRun.class, task -> {
                task.setGroup(GROUP);
                task.getRunDirectory().set(run.getDirectory());
                task.getGameDirectory().set(game.getRuntimeDirectory());
                task.getMods().from(run.getMods()); task.getCoreMods().from(run.getCoreMods());
                task.getMapped().set(mapped);
                task.getSynthesizedGame().set(mapped.flatMap(enabled -> enabled
                        ? synthesis.flatMap(t -> t.getOutputDirectory().file("starsector-game.jar"))
                        : project.getObjects().fileProperty()));
            });
            project.getTasks().register(taskName, RunGame.class, task -> {
                task.setGroup(GROUP); task.dependsOn(prepare);
                task.getMainClass().set(run.getMainClass());
                task.getJavaLauncher().set(toolchains.launcherFor(spec -> spec.getLanguageVersion().set(run.getJavaVersion().map(JavaLanguageVersion::of))));
                task.getRunDirectory().set(run.getDirectory()); task.getPlatform().set(extension.getPlatform());
                task.getNanoForge().set(extension.getNanoforge().getEnabled());
                task.getVerifyBytecode().set(run.getVerifyBytecode());
                task.getGameJvmArgs().set(run.getJvmArgs()); task.getGameArgs().set(run.getArgs());
                task.getGameProperties().set(run.getSystemProperties()); task.getGameEnvironment().set(run.getEnvironment());
                task.classpath(run.getDirectory().map(dir -> dir.dir(GameLayout.RUN_CONTENT_DIRECTORY).getAsFileTree().matching(p -> p.include("*.jar").exclude("*-sources.jar"))),
                        launch, run.getClasspath(), project.provider(() -> extension.getMappings().getEnabled().get() ? gameLibraries : project.files()),
                        optionalI18nLibraries);
            });
            ide.configure(task -> task.getRunTasks().add(taskName));
        });
        extension.getRuns().create("game");
    }
    public static Configuration resolvable(Project project, String name) {
        return project.getConfigurations().create(name, config -> { config.setCanBeResolved(true); config.setCanBeConsumed(false); });
    }
    private static org.gradle.api.artifacts.Dependency recipeVariant(Project project, StarsectorExtension extension, String suffix) {
        String coordinate = extension.getMappings().getRecipeArtifact().get().split("@", 2)[0];
        var dependency = (org.gradle.api.artifacts.ExternalModuleDependency) project.getDependencies().create(coordinate);
        dependency.capabilities(capabilities -> capabilities.requireCapability(dependency.getGroup() + ":" + dependency.getName() + suffix));
        return dependency;
    }
}
