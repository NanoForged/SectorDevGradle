package io.github.nanoforged.sdg.tasks;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class AcquireGameFunctionalTest {
    @TempDir Path root;

    private GradleRunner runner(String... arguments) {
        return runner(true, arguments);
    }

    private GradleRunner runner(boolean offline, String... arguments) {
        return runTask("acquireStarsectorApi", offline, arguments);
    }

    private GradleRunner runTask(String task, boolean offline, String... arguments) {
        var args = new ArrayList<>(List.of(task,
                "--configuration-cache", "--stacktrace", "--max-workers=1"));
        if (offline) args.add("--offline");
        args.addAll(List.of(arguments));
        return GradleRunner.create().withPluginClasspath().withProjectDir(root.toFile()).withArguments(args);
    }

    private void project() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'acquire-test'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg' }
                starsector {
                    version = 'test'
                    platform = 'windows'
                    if (providers.gradleProperty('catalog').isPresent())
                        catalogUrl = providers.gradleProperty('catalog').get()
                }
                tasks.named('acquireStarsectorApi') {
                    // Dependency resolution stays offline; only the test's loopback server is used.
                    if (providers.gradleProperty('online').isPresent()) offline = false
                }
                """);
    }

    private Path output(String name) { return root.resolve(".gradle/starsector/test/windows/api/" + name); }

    @Test void gamePluginSuppliesOnlyBinaryJarsWithoutApplyingModConventions() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'original-jars'");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'java'; id 'io.github.nanoforged.sdg.game' }
                starsectorGame { version = 'test'; platform = 'windows' }
                assert tasks.findByName('runGame') == null
                assert tasks.findByName('synthesizeStarsector') == null
                assert configurations.compileOnly.allDependencies.empty
                tasks.register('copyInputs', Sync) {
                    from(starsectorGame.apiJar) { into 'api' }
                    from(starsectorGame.obfuscatedJars) { into 'obf' }
                    from(starsectorGame.libraries) { into 'libs' }
                    into(layout.buildDirectory.dir('inputs'))
                }
                """);
        Path local = Files.createDirectories(root.resolve("game/starsector-core"));
        for (String name : List.of("starfarer.api.jar", "game_obf.jar", "library.jar", "library-sources.jar",
                "data/other.jar", "mods/example.jar", "graphics/sprite.png")) {
            Files.createDirectories(local.resolve(name).getParent());
            Files.writeString(local.resolve(name), name);
        }
        var result = runTask("copyInputs", true, "-PstarsectorLocalGame=game").build();
        assertEquals(TaskOutcome.SUCCESS, result.task(":acquireStarsectorJars").getOutcome());
        assertNull(result.task(":acquireStarsectorRuntime"));
        assertNull(result.task(":acquireStarsectorApi"));
        var inputs = root.resolve("build/inputs");
        for (String path : List.of("api/starfarer.api.jar", "obf/game_obf.jar", "libs/library.jar"))
            assertTrue(Files.isRegularFile(inputs.resolve(path)), path);
        try (var files = Files.walk(output("../jars").normalize())) {
            assertEquals(3, files.filter(Files::isRegularFile).count());
        }
        Files.writeString(local.resolve("graphics/sprite.png"), "new graphic");
        var cached = runTask("copyInputs", true, "-PstarsectorLocalGame=game").build();
        assertTrue(cached.getOutput().contains("Reusing configuration cache."));
        assertEquals(TaskOutcome.UP_TO_DATE, cached.task(":acquireStarsectorJars").getOutcome());
    }

    @Test void oldRuntimeCanSupplyJarsOfflineOnlyForTheMatchingCatalogue() throws Exception {
        project();
        try (var server = new Server()) {
            String source = "-Pcatalog=" + server.url("/a");
            runTask("acquireStarsectorRuntime", false, source).build();
            int requests = server.requests.get();
            runTask("acquireStarsectorJars", true, "-Pcatalog=" + server.url("/b")).buildAndFail();
            runTask("acquireStarsectorJars", true, source).build();
            Path jars = output("../jars").normalize();
            assertEquals("A", Files.readString(jars.resolve("starfarer.api.jar")));
            assertTrue(Files.isRegularFile(jars.resolve("starfarer_obf.jar")));
            assertFalse(Files.exists(jars.resolve("starfarer.api-sources.jar")));
            assertFalse(Files.exists(jars.resolve("data")));
            assertEquals(requests, server.requests.get());
        }
    }

    @Test void failedArchiveRefreshKeepsThePreviousCatalogueAndFilesUsableOffline() throws Exception {
        project();
        try (var server = new Server()) {
            String source = "-Pcatalog=" + server.url("/a");
            runner("-Ponline", source).build();
            server.current.set("broken");
            var failure = runner("-Ponline", source, "--refresh-dependencies").buildAndFail();
            assertTrue(failure.getOutput().contains("Official API sources are missing"));
            runner(source, "--rerun-tasks").build();
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
            assertEquals(List.of("none", "\"A\""), server.validators);
        }
    }

    @Test void aCombinedLaunchReadsTheArchiveOnceAndRejectsAMismatchedRuntime() throws Exception {
        project();
        try (var server = new Server()) {
            String source = "-Pcatalog=" + server.url("/a");
            runner(false, source, "acquireStarsectorJars", "acquireStarsectorRuntime").build();
            // The small fixture fits in one block, plus the initial one-byte size probe.
            assertEquals(2, server.downloads.get());
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
            assertEquals("A", Files.readString(output("../jars").normalize().resolve("starfarer.api.jar")));
            server.current.set("B");
            runTask("acquireStarsectorJars", false, source, "--refresh-dependencies").build();
            assertEquals("B", Files.readString(output("../jars").normalize().resolve("starfarer.api.jar")));
            assertEquals(4, server.downloads.get());
        }
    }

    @Test void changingSourceDoesNotReuseItsCatalogueOrValidatorsAndOfflineRemainsIsolated() throws Exception {
        project();
        try (var server = new Server()) {
            runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
            runner("-Ponline", "-Pcatalog=" + server.url("/b")).build();
            assertEquals("B", Files.readString(output("starfarer.api.jar")));
            assertTrue(server.validators.stream().allMatch(value -> value.equals("none")), server.validators.toString());
            int requests = server.requests.get();
            runner("-Pcatalog=" + server.url("/b"), "--rerun-tasks").build();
            assertEquals(requests, server.requests.get());
            assertTrue(runner("-Pcatalog=" + server.url("/a")).buildAndFail().getOutput()
                    .contains("No cached Fossic catalogue for"));
            assertEquals(requests, server.requests.get());
        }
    }

    @Test void refreshRevalidatesAndNormalBuildsReuseConfigurationCache() throws Exception {
        project();
        try (var server = new Server()) {
            var args = new String[]{"-Ponline", "-Pcatalog=" + server.url("/a"), "--refresh-dependencies"};
            runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            server.current.set("B");
            var refreshed = runner(args).build();
            assertEquals(TaskOutcome.SUCCESS, refreshed.task(":acquireStarsectorApi").getOutcome());
            assertEquals("B", Files.readString(output("starfarer.api.jar")));
            assertEquals(List.of("none", "\"A\""), server.validators);
            int downloads = server.downloads.get();
            var unchanged = runner(args).build();
            assertEquals(TaskOutcome.SUCCESS, unchanged.task(":acquireStarsectorApi").getOutcome());
            assertEquals(downloads, server.downloads.get(), "HTTP 304 must reuse verified game files");
            assertEquals(List.of("none", "\"A\"", "\"B\""), server.validators);
            runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            int requests = server.requests.get();
            var normal = runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            assertTrue(normal.getOutput().contains("Reusing configuration cache."), normal.getOutput());
            assertEquals(TaskOutcome.UP_TO_DATE, normal.task(":acquireStarsectorApi").getOutcome());
            assertEquals(requests, server.requests.get(), "A normal unchanged build should not access the network");
        }
    }

    @Test void invalidRefreshDoesNotPoisonTheUsableOfflineCache() throws Exception {
        project();
        try (var server = new Server()) {
            runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            String catalogue = Files.readString(output(".fossic-catalog.json"));
            String metadata = Files.readString(output(".fossic-catalog.properties"));
            server.current.set("invalid");
            runner("-Ponline", "-Pcatalog=" + server.url("/a"), "--refresh-dependencies").buildAndFail();
            assertEquals(catalogue, Files.readString(output(".fossic-catalog.json")));
            assertEquals(metadata, Files.readString(output(".fossic-catalog.properties")));
            runner("-Pcatalog=" + server.url("/a"), "--rerun-tasks").build();
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
        }
    }

    @Test void legacyDefaultCatalogueRemainsUsableOffline() throws Exception {
        project();
        try (var server = new Server()) {
            runner("-Ponline", "-Pcatalog=" + server.url("/a")).build();
            Files.delete(output(".fossic-catalog.properties"));
            int requests = server.requests.get();
            runner("--rerun-tasks").build();
            assertEquals(requests, server.requests.get());
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
        }
    }

    @Test void offlineFlagUsesTheCurrentInvocationWhenConfigurationCacheIsReused() throws Exception {
        project();
        try (var server = new Server()) {
            var args = new String[]{"-Pcatalog=" + server.url("/a"), "--rerun-tasks"};
            runner(false, args).build();
            int requests = server.requests.get();
            server.current.set("B");
            runner(true, args).build();
            var offline = runner(true, args).build();
            assertTrue(offline.getOutput().contains("Reusing configuration cache."), offline.getOutput());
            assertEquals(requests, server.requests.get());
            assertEquals("A", Files.readString(output("starfarer.api.jar")));
            var online = runner(false, args).build();
            assertTrue(online.getOutput().contains("Reusing configuration cache."), online.getOutput());
            assertEquals("B", Files.readString(output("starfarer.api.jar")));
        }
    }

    private static final class Server implements AutoCloseable {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final AtomicReference<String> current = new AtomicReference<>("A");
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger downloads = new AtomicInteger();
        final List<String> validators = new CopyOnWriteArrayList<>();
        final byte[] a = archive("A"), b = archive("B"), broken = archive("broken");

        Server() throws Exception {
            server.createContext("/", this::handle);
            server.start();
        }

        String url(String path) { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }

        private void handle(HttpExchange exchange) throws java.io.IOException {
            requests.incrementAndGet();
            try (exchange) {
                if (exchange.getRequestURI().getPath().startsWith("/game-")) {
                    downloads.incrementAndGet();
                    byte[] data = payload(exchange.getRequestURI().getPath().substring("/game-".length()));
                    String[] bounds = exchange.getRequestHeaders().getFirst("Range").substring(6).split("-");
                    int start = Integer.parseInt(bounds[0]), end = Integer.parseInt(bounds[1]);
                    exchange.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
                    exchange.getResponseHeaders().set("ETag", "\"archive\"");
                    exchange.sendResponseHeaders(206, end - start + 1);
                    exchange.getResponseBody().write(data, start, end - start + 1);
                    return;
                }
                String value = exchange.getRequestURI().getPath().equals("/b") ? "B" : current.get();
                String validator = exchange.getRequestHeaders().getFirst("If-None-Match");
                validators.add(validator == null ? "none" : validator);
                if (("\"" + value + "\"").equals(validator)) {
                    exchange.sendResponseHeaders(304, -1);
                    return;
                }
                String body = value.equals("invalid") ? "{}" : """
                        [{"thread_meta":{"uid":3},"game_releases":[{
                         "is_full_game":true,"language":"en","package_type":"zip",
                         "release_version":"test","platform":"windows","attachment_id":%s,
                         "download_url":"%s","file_size":%s}]}]
                        """.formatted(value.equals("A") || exchange.getRequestURI().getPath().equals("/b") ? 1 : 2,
                                url("/game-" + value), payload(value).length);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("ETag", "\"" + value + "\"");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }

        @Override public void close() { server.stop(0); }

        private byte[] payload(String version) {
            return switch (version) {
                case "A" -> a;
                case "broken" -> broken;
                default -> b;
            };
        }

        private static byte[] archive(String value) throws Exception {
            var bytes = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("game/starfarer.api.jar"));
                zip.write(value.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                if (!value.equals("broken")) {
                    zip.putNextEntry(new ZipEntry("game/starfarer.api.zip"));
                    zip.write("sources".getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                }
                for (String path : List.of("starfarer_obf.jar", "library.jar", "data/extra.jar")) {
                    zip.putNextEntry(new ZipEntry("game/" + path));
                    zip.write(path.getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            return bytes.toByteArray();
        }
    }
}
