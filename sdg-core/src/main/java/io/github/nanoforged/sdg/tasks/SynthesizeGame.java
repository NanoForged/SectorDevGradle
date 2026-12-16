package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.internal.Json;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.*;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.process.ExecOperations;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "NanoFormRuntime owns content-addressed node caching")
public abstract class SynthesizeGame extends DefaultTask {
    @Input public abstract Property<String> getVersion();
    @Input public abstract Property<String> getPlatform();
    @Input @Optional public abstract Property<String> getRequiredVersion();
    @Input @Optional public abstract Property<String> getRequiredPlatform();
    @Input public abstract Property<Boolean> getNamedOnly();
    @Input public abstract ListProperty<String> getTransforms();
    @Classpath public abstract ConfigurableFileCollection getTransformTools();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getTransformData();
    @Classpath public abstract ConfigurableFileCollection getRuntimeClasspath();
    @Classpath public abstract ConfigurableFileCollection getToolFiles();
    @Classpath public abstract ConfigurableFileCollection getGameLibraries();
    @Input public abstract MapProperty<String, String> getToolManifest();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getRecipe();
    @Internal public abstract DirectoryProperty getGameDirectory();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getGameJars() {
        return getGameDirectory().getAsFileTree().matching(files -> files.include("*.jar").exclude("*-sources.jar"));
    }
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getAccessTransformers();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE) public abstract ConfigurableFileCollection getInjectedSources();
    @InputFile @Optional @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getMappings();
    @Nested public abstract Property<JavaLauncher> getJavaLauncher();
    @Internal public abstract DirectoryProperty getCacheDirectory();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();
    @Inject protected abstract ExecOperations getExec();

    @TaskAction public void synthesize() throws Exception {
        if (getRequiredVersion().isPresent() && !getRequiredVersion().get().equals(getVersion().get()))
            throw new GradleException("This NanoForge userdev bundle targets game " + getRequiredVersion().get()
                    + ", but starsector.version is " + getVersion().get() + ". Select a matching platform release.");
        if (getRequiredPlatform().isPresent() && !getRequiredPlatform().get().equals(getPlatform().get()))
            throw new GradleException("This NanoForge userdev bundle targets " + getRequiredPlatform().get()
                    + ", but starsector.platform is " + getPlatform().get() + ". Select a matching platform release.");
        if (getRecipe().getFiles().size() != 1) throw new GradleException("Set exactly one matching NanoForm recipe");
        File recipe = getRecipe().getSingleFile();
        com.google.gson.JsonObject config;
        if (recipe.isDirectory()) config = Json.read(recipe.toPath().resolve("config.json")).getAsJsonObject();
        else try (var zip = new java.util.zip.ZipFile(recipe)) {
            var entry = zip.getEntry("config.json");
            if (entry == null) throw new GradleException("Recipe ZIP must contain config.json at its root");
            try (var reader = new java.io.InputStreamReader(zip.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8)) {
                config = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
        if (!config.get("version").getAsString().equals(getVersion().get()))
            throw new GradleException("Recipe version does not match starsector.version");
        Path output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        var manifest = new Properties();
        manifest.putAll(getToolManifest().get());
        Path manifestFile = output.resolve("tools.properties");
        try (var stream = Files.newOutputStream(manifestFile)) { manifest.store(stream, "Gradle-resolved recipe tools"); }
        List<String> args = new ArrayList<>(List.of("--home-dir", getCacheDirectory().get().getAsFile().getAbsolutePath(),
                "--artifact-manifest", manifestFile.toString(), "run", "--recipe", recipe.getAbsolutePath()));
        Path core = getGameDirectory().get().getAsFile().toPath();
        for (String[] input : new String[][]{{"starfarer_obf", "starfarer_obf.jar"}, {"starfarer_api", "starfarer.api.jar"},
                {"fs_common_obf", "fs.common_obf.jar"}, {"fs_sound_obf", "fs.sound_obf.jar"}})
            args.add("--input-jar=" + input[0] + "=" + core.resolve(input[1]).toAbsolutePath());
        var libraries = new java.util.LinkedHashSet<String>();
        getGameJars().getFiles().stream().filter(file -> !file.getName().endsWith("_obf.jar"))
                .map(File::getAbsolutePath).sorted().forEach(libraries::add);
        getGameLibraries().forEach(file -> libraries.add(file.getAbsolutePath()));
        args.addAll(List.of("--compile-classpath", String.join(File.pathSeparator, libraries)));
        if (getMappings().isPresent()) args.add("--recipe-data=mappings=" + getMappings().get().getAsFile().getAbsolutePath());
        if (getNamedOnly().get()) {
            args.add("--write-result=namedJar:" + output.resolve("starsector-named.jar").toAbsolutePath());
        } else {
            var workspace = new com.google.gson.JsonObject();
            workspace.addProperty("spec", 1);
            var transforms = new com.google.gson.JsonArray();
            getTransforms().get().forEach(json -> transforms.add(com.google.gson.JsonParser.parseString(json)));
            workspace.add("transforms", transforms);
            workspace.add("injectedSources", Json.GSON.toJsonTree(getInjectedSources().getFiles().stream()
                    .map(File::getAbsolutePath).toList()));
            workspace.add("accessTransformers", Json.GSON.toJsonTree(getAccessTransformers().getFiles().stream()
                    .map(File::getAbsolutePath).toList()));
            Path workspaceFile = output.resolve("workspace.json");
            Json.write(workspaceFile, workspace);
            args.addAll(List.of("--workspace", workspaceFile.toString()));
            args.add("--write-result=gameJar:" + output.resolve("starsector-game.jar").toAbsolutePath());
            args.add("--write-result=sources:" + output.resolve("starsector-sources.jar").toAbsolutePath());
            args.add("--write-result=gameJarWithSources:" + output.resolve("starsector-with-sources.jar").toAbsolutePath());
        }
        getExec().javaexec(exec -> {
            exec.setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
            exec.classpath(getRuntimeClasspath());
            exec.getMainClass().set("net.neoforged.neoform.runtime.cli.Main");
            exec.args(args);
        }).assertNormalExitValue();
    }
}
