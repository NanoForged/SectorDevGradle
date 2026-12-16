package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.archive.FossicCatalog;
import io.github.nanoforged.sdg.archive.GameArchive;
import io.github.nanoforged.sdg.archive.GameArchive.Scope;
import io.github.nanoforged.sdg.archive.HttpRangeChannel;
import io.github.nanoforged.sdg.internal.GameLayout;
import io.github.nanoforged.sdg.internal.Json;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Properties;
import javax.inject.Inject;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.gradle.StartParameter;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Game archives are local development inputs, not redistributable build cache artifacts")
public abstract class AcquireGame extends DefaultTask {
    @Input public abstract Property<String> getVersion();
    @Input public abstract Property<String> getPlatform();
    @Input public abstract Property<String> getCatalogUrl();
    @Internal public abstract Property<Boolean> getRuntime();
    @Input public abstract Property<Scope> getScope();
    @Internal public abstract Property<Boolean> getOffline();
    @Internal public abstract Property<Boolean> getRefreshDependencies();
    @Internal public abstract DirectoryProperty getLocalGameDirectory();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getLocalGameFiles();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();
    @Inject protected abstract FileSystemOperations getFileSystem();
    @Inject protected abstract StartParameter getStartParameter();

    public AcquireGame() {
        getRuntime().convention(false);
        getScope().convention(getRuntime().map(runtime -> runtime ? Scope.RUNTIME : Scope.API));
        getOutputs().upToDateWhen(task -> !((AcquireGame) task).refreshRequested());
        getLocalGameFiles().from(getLocalGameDirectory().zip(getScope(), (directory, scope) -> {
            Path root = directory.getAsFile().toPath().toAbsolutePath().normalize();
            Path content = GameLayout.locate(root).contentDirectory();
            var contentDirectory = root.equals(content) ? directory : directory.dir(root.relativize(content).toString());
            return java.util.List.of(contentDirectory.getAsFileTree().matching(spec -> {
                spec.exclude("mods/**", "saves/**", "screenshots/**", "logs/**");
                if (scope == Scope.JARS) spec.include("*.jar").exclude("*-sources.jar");
                if (scope == Scope.API) spec.include("starfarer.api.jar", "starfarer.api.zip", "starfarer.api-sources.jar");
            }));
        }).orElse(java.util.List.of()));
    }

    // Read invocation flags from the live service. Capturing them during plugin
    // application would preserve the previous flags in the configuration cache.
    private boolean offline() { return getOffline().getOrElse(getStartParameter().isOffline()); }
    private boolean refreshRequested() {
        return getRefreshDependencies().getOrElse(getStartParameter().isRefreshDependencies());
    }

    @TaskAction public void acquire() throws Exception {
        Path output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        Scope scope = getScope().get();
        if (getLocalGameDirectory().isPresent()) {
            getFileSystem().sync(spec -> {
                spec.from(getLocalGameFiles());
                spec.setIncludeEmptyDirs(false);
                spec.into(output);
            });
            Path zip = output.resolve("starfarer.api.zip");
            if (Files.isRegularFile(zip)) Files.move(zip, output.resolve("starfarer.api-sources.jar"), StandardCopyOption.REPLACE_EXISTING);
            if (scope == Scope.API && !Files.isRegularFile(output.resolve("starfarer.api-sources.jar")))
                throw new GradleException("Official API sources are missing in localGameDirectory");
            return;
        }
        Path runtime = output.resolveSibling("runtime");
        boolean allowRuntime = scope != Scope.RUNTIME && Files.isRegularFile(runtime.resolve(".sdg-release.json"))
                && sameSource(runtime, readMetadata(runtime));
        Path source = offline() && allowRuntime && !Files.isRegularFile(output.resolve(".fossic-catalog.json"))
                ? runtime : output;
        var catalogue = selectRelease(source);
        var release = catalogue.release();
        Path provenance = output.resolve(".sdg-release.json");
        if (matches(provenance, release) && GameArchive.isComplete(output)) {
            catalogue.save(output);
            getLogger().info("Using verified cached Starsector {}", release.releaseVersion());
            return;
        }
        if (allowRuntime && matches(runtime.resolve(".sdg-release.json"), release)
                && GameArchive.copyFromRuntime(runtime, output, scope)) {
            Json.write(provenance, release);
            catalogue.save(output);
            getLogger().info("Reused {} files from Starsector {} runtime", scope, release.releaseVersion());
            return;
        }
        if (offline()) throw new GradleException("Incomplete game cache in --offline mode. Run " + getName() + " online.");
        int blockSize = switch (scope) {
            case API -> 256 * 1024;
            case JARS -> 1024 * 1024;
            case RUNTIME -> 4 * 1024 * 1024;
        };
        try (var channel = new HttpRangeChannel(URI.create(release.url()), blockSize);
             var zip = ZipFile.builder().setSeekableByteChannel(channel).setIgnoreLocalFileHeader(true).get()) {
            if (release.size() > 0 && channel.size() != release.size())
                throw new IOException("Fossic archive size does not match its release metadata");
            GameArchive.extract(zip, output, scope);
            Json.write(provenance, release);
            catalogue.save(output);
            getLogger().lifecycle("Starsector {} / {}: read {} bytes of {} via HTTP Range",
                    release.releaseVersion(), release.platform(), channel.transferredBytes(), channel.size());
        }
    }

    private static boolean matches(Path provenance, FossicCatalog.Release release) throws IOException {
        return Files.isRegularFile(provenance)
                && release.equals(Json.GSON.fromJson(Json.read(provenance), FossicCatalog.Release.class));
    }

    private static Properties readMetadata(Path output) throws IOException {
        Path metadata = output.resolve(".fossic-catalog.properties");
        var state = new Properties();
        if (Files.isRegularFile(metadata)) {
            try (var in = Files.newInputStream(metadata)) { state.load(in); }
        }
        return state;
    }

    private boolean sameSource(Path output, Properties state) {
        String url = getCatalogUrl().get();
        // Older SDG caches did not record their source. Preserve offline use of
        // the default catalogue; custom sources must establish their own identity.
        return url.equals(state.getProperty("url"))
                || !Files.exists(output.resolve(".fossic-catalog.properties")) && url.equals(FossicCatalog.DEFAULT_URL);
    }

    private Catalogue selectRelease(Path output) throws Exception {
        Path catalogue = output.resolve(".fossic-catalog.json");
        String url = getCatalogUrl().get();
        var state = readMetadata(output);
        boolean cached = sameSource(output, state) && Files.isRegularFile(catalogue);
        if (offline()) {
            if (!cached) throw new GradleException("No cached Fossic catalogue for " + url
                    + "; run " + getName() + " once online");
            String body = Files.readString(catalogue);
            boolean copy = !output.equals(getOutputDirectory().get().getAsFile().toPath());
            state.setProperty("url", url);
            return new Catalogue(FossicCatalog.select(body, getVersion().get(), getPlatform().get()), copy ? body : null, state);
        }
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60));
        if (cached) {
            if (state.containsKey("etag")) request.header("If-None-Match", state.getProperty("etag"));
            if (state.containsKey("lastModified")) request.header("If-Modified-Since", state.getProperty("lastModified"));
        }
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30)).build();
        var response = client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 304 && cached)
            return new Catalogue(FossicCatalog.select(Files.readString(catalogue), getVersion().get(), getPlatform().get()), null, state);
        if (response.statusCode() != 200) throw new IOException("Fossic catalogue returned HTTP " + response.statusCode());
        // Validate before replacing a usable cache with an error page or an
        // unrelated catalogue returned by a newly configured endpoint.
        var release = FossicCatalog.select(response.body(), getVersion().get(), getPlatform().get());
        state.clear();
        state.setProperty("url", url);
        response.headers().firstValue("ETag").ifPresent(value -> state.setProperty("etag", value));
        response.headers().firstValue("Last-Modified").ifPresent(value -> state.setProperty("lastModified", value));
        return new Catalogue(release, response.body(), state);
    }

    private record Catalogue(FossicCatalog.Release release, String body, Properties state) {
        void save(Path output) throws IOException {
            if (body == null) return;
            Files.writeString(output.resolve(".fossic-catalog.json"), body);
            try (var out = Files.newOutputStream(output.resolve(".fossic-catalog.properties"))) {
                state.store(out, "Fossic catalogue source and validators");
            }
        }
    }
}
