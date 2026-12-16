package io.github.nanoforged.sdg.archive;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveTest {
    @TempDir Path temp;
    @Test void selectsOnlyAuthoritativeExactEnglishZip() {
        String release = """
                {"is_full_game":true,"release_version":"0.98a-RC8","game_version":"0.98",
                 "language":"en","platform":"windows","package_type":"zip","attachment_id":115260,
                 "download_url":"https://example.invalid/game.zip","file_size":42}
                """;
        String catalogue = "[{\"thread_meta\":{\"uid\":3},\"game_releases\":null},"
                + "{\"thread_meta\":{\"uid\":3}},"
                + "{\"thread_meta\":{\"uid\":8},\"game_releases\":[" + release.replace("115260", "999999") + "]},"
                + "{\"thread_meta\":{\"uid\":3},\"game_releases\":[" + release + "]}]";
        assertEquals(115260, FossicCatalog.select(catalogue, "0.98a-RC8", "windows").attachmentId());
        var variants = catalogue.replace("[" + release + "]", "[" + release + ","
                + release.replace("115260", "115261") + ","
                + release.replace("windows", "universal").replace("115260", "115262") + "]");
        assertEquals(115261, FossicCatalog.select(variants, "0.98a-RC8", "windows").attachmentId());
        assertEquals(115262, FossicCatalog.select(variants, "0.98a-RC8", "linux").attachmentId());
        assertThrows(IllegalArgumentException.class, () -> FossicCatalog.select(catalogue, "0.98", "windows"));
        assertThrows(IllegalArgumentException.class, () -> FossicCatalog.select(catalogue, "0.98a-RC8", "linux"));
        assertThrows(IllegalArgumentException.class, () -> FossicCatalog.select(
                catalogue.replace("\"en\"", "\"zh-Hans\""), "0.98a-RC8", "windows"));
    }
    @Test void rejectsEscapingArchivePaths() {
        for (String path : new String[]{"../x", "/outside", "C:/x", "foo\\bar", "."})
            assertThrows(java.io.IOException.class, () -> GameArchive.safeResolve(temp, path));
        assertEquals(temp.resolve("data/x.json"), assertDoesNotThrow(() -> GameArchive.safeResolve(temp, "data/x.json")));
    }
    @Test void jarScopeSelectsOnlyRootBinariesAcrossPlatforms() throws Exception {
        for (String prefix : List.of("game/starsector-core/", "starsector/", "game.app/Contents/Resources/Java/")) {
            var archive = temp.resolve("game.zip");
            try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                for (String name : List.of("starfarer.api.jar", "starfarer_obf.jar", "library.jar",
                        "starfarer.api.zip", "library-sources.jar", "mods/example.jar", "data/folder/extra.jar")) {
                    zip.putNextEntry(new ZipEntry(prefix + name));
                    zip.write(1);
                    zip.closeEntry();
                }
            }
            Path output = Files.createTempDirectory(temp, "jars-");
            try (var zip = org.apache.commons.compress.archivers.zip.ZipFile.builder().setPath(archive).get()) {
                GameArchive.extract(zip, output, GameArchive.Scope.JARS);
            }
            try (var files = Files.list(output)) {
                assertEquals(List.of(".sdg-files.properties", "library.jar", "starfarer.api.jar", "starfarer_obf.jar"),
                        files.map(file -> file.getFileName().toString()).sorted().toList());
            }
        }
    }

    @Test void rangeReadsAndSeeksWithoutFetchingWholeArchive() throws Exception {
        byte[] data = new byte[4 * 1024 * 1024];
        new java.util.Random(42).nextBytes(data);
        var etag = new AtomicReference<>("\"one\"");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/game", exchange -> {
            String[] parts = exchange.getRequestHeaders().getFirst("Range").substring(6).split("-");
            int from = Integer.parseInt(parts[0]), to = Integer.parseInt(parts[1]);
            exchange.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + to + "/" + data.length);
            exchange.getResponseHeaders().add("ETag", etag.get());
            exchange.sendResponseHeaders(206, to - from + 1);
            try (var out = exchange.getResponseBody()) { out.write(data, from, to - from + 1); }
        });
        server.start();
        try (var channel = new HttpRangeChannel(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/game"))) {
            channel.position(data.length - 10);
            var buffer = ByteBuffer.allocate(10); assertEquals(10, channel.read(buffer));
            assertArrayEquals(Arrays.copyOfRange(data, data.length - 10, data.length), buffer.array());
            assertEquals(-1, channel.read(ByteBuffer.allocate(1)));
            assertEquals(0, channel.read(ByteBuffer.allocate(0)));
            channel.position(65530); buffer = ByteBuffer.allocate(20); channel.read(buffer);
            assertArrayEquals(Arrays.copyOfRange(data, 65530, 65550), buffer.array());
            assertTrue(channel.transferredBytes() < 1024 * 1024);
            etag.set("\"two\"");
            channel.position(1048576);
            assertThrows(java.io.IOException.class, () -> channel.read(ByteBuffer.allocate(1)));
        } finally { server.stop(0); }
    }
    @Test void refusesServersIgnoringRange() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 1);
            try (var out = exchange.getResponseBody()) { out.write(0); }
        });
        server.start();
        try { assertThrows(java.io.IOException.class, () -> new HttpRangeChannel(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()))); }
        finally { server.stop(0); }
    }

    @Test void platformArchivesShareContentExtractionAndRefreshRemovesOnlyOldManagedFiles() throws Exception {
        for (String prefix : new String[]{"Starsector/starsector-core/", "starsector/",
                "Starsector.app/Contents/Resources/Java/"}) {
            Path first = temp.resolve("first.zip"), second = temp.resolve("second.zip");
            for (Path archive : new Path[]{first, second}) {
                try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                    for (String name : new String[]{"starfarer.api.jar", "starfarer.api.zip",
                            archive.equals(first) ? "retired.jar" : "replacement.jar"}) {
                        zip.putNextEntry(new ZipEntry(prefix + name));
                        zip.write(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)); zip.closeEntry();
                    }
                }
            }
            Path output = Files.createTempDirectory(temp, "game-");
            try (var zip = org.apache.commons.compress.archivers.zip.ZipFile.builder().setPath(first).get()) {
                GameArchive.extract(zip, output, true);
            }
            Files.writeString(output.resolve("user-note.txt"), "keep");
            try (var zip = org.apache.commons.compress.archivers.zip.ZipFile.builder().setPath(second).get()) {
                GameArchive.extract(zip, output, true);
            }
            assertFalse(Files.exists(output.resolve("retired.jar")), prefix);
            assertTrue(Files.isRegularFile(output.resolve("replacement.jar")), prefix);
            assertTrue(Files.isRegularFile(output.resolve("starfarer.api-sources.jar")), prefix);
            assertEquals("keep", Files.readString(output.resolve("user-note.txt")));
            assertTrue(GameArchive.isComplete(output));
        }
    }
}
