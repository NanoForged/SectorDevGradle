package io.github.nanoforged.sdg.nanoforge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import org.gradle.api.GradleException;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ValueSource;
import org.gradle.api.provider.ValueSourceParameters;

/** Reads the versioned platform contract, without resolving artifacts during plugin application. */
public abstract class NanoForgeUserdev implements ValueSource<NanoForgeUserdev.Profile, NanoForgeUserdev.Parameters> {
    public interface Parameters extends ValueSourceParameters {
        Property<java.io.File> getArchive();
    }

    public record Profile(String gameVersion, String platform, String recipeArtifact, String runtimeArtifact,
                          String namespace, String mainClass, int javaVersion,
                          List<String> jvmArgs, Map<String, String> systemProperties,
                          boolean i18nEnabled, String i18nToolArtifact, String i18nRuntimeSourcesArtifact,
                          List<String> i18nRuntimeLibraries) implements Serializable {}

    @Override public Profile obtain() {
        var file = getParameters().getArchive().get();
        try (var zip = new ZipFile(file)) {
            var entry = zip.getEntry("config.json");
            if (entry == null) throw new GradleException("NanoForge userdev bundle lacks config.json: " + file);
            JsonObject config;
            try (var reader = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                config = JsonParser.parseReader(reader).getAsJsonObject();
            }
            if (config.get("spec").getAsInt() != 2) throw new GradleException("Unsupported NanoForge userdev spec; expected 2");
            var game = config.getAsJsonObject("game");
            if (!text(game, "language").equals("en") || !text(game, "variant").equals("base"))
                throw new GradleException("NanoForge userdev currently requires en base");
            String namespace = text(config, "namespace");
            if (!namespace.equals("named")) throw new GradleException("NanoForge userdev currently requires the named namespace");
            var run = config.getAsJsonObject("runs").getAsJsonObject("game");
            var props = new LinkedHashMap<String, String>();
            run.getAsJsonObject("systemProperties").entrySet().forEach(e -> props.put(e.getKey(), e.getValue().getAsString()));
            var hook = config.getAsJsonObject("i18n");
            boolean enabled = hook.get("enabled").getAsBoolean();
            if (enabled && (zip.getEntry("i18n/project.json") == null
                    || zip.stream().noneMatch(e -> e.getName().startsWith("i18n/sources/") && e.getName().endsWith(".json"))))
                throw new GradleException("I18nHook-enabled userdev bundle lacks its extracted project");
            return new Profile(text(game, "version"), text(game, "platform"), text(config, "recipeArtifact"),
                    text(config, "runtimeArtifact"), namespace,
                    text(run, "mainClass"), run.get("javaVersion").getAsInt(), strings(run, "jvmArgs"),
                    Map.copyOf(props), enabled, enabled ? text(hook, "toolArtifact") : null,
                    enabled ? text(hook, "runtimeSourcesArtifact") : null, strings(hook, "runtimeLibraries"));
        } catch (GradleException error) {
            throw error;
        } catch (Exception error) {
            throw new GradleException("Cannot read NanoForge userdev bundle " + file, error);
        }
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || value.getAsString().isBlank())
            throw new GradleException("Missing NanoForge userdev field " + key);
        return value.getAsString();
    }

    private static List<String> strings(JsonObject object, String key) {
        return object.getAsJsonArray(key).asList().stream().map(value -> value.getAsString()).toList();
    }
}
