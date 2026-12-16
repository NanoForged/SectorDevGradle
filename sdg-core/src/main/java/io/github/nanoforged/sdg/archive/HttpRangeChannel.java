package io.github.nanoforged.sdg.archive;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Read-only ZIP backing store. Never accepts an unbounded HTTP 200 response. */
public final class HttpRangeChannel implements SeekableByteChannel {
    private final int blockSize;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private final HttpClient client;
    private final URI uri;
    private final long size;
    private final String validator;
    private static final int CACHE_BYTES = 8 * 1024 * 1024;
    private final Map<Long, byte[]> blocks = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, byte[]> entry) {
            return size() > Math.max(1, CACHE_BYTES / blockSize);
        }
    };
    private long position;
    private boolean open = true;
    private long transferred;

    public HttpRangeChannel(URI uri) throws IOException {
        this(uri, 256 * 1024);
    }
    public HttpRangeChannel(URI uri, int blockSize) throws IOException {
        if (blockSize <= 0) throw new IllegalArgumentException("Invalid block size");
        this.blockSize = blockSize;
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30)).build();
        this.uri = uri;
        var response = request(0, 0, null);
        try (var body = response.body()) {
            size = range(response, 0, 0);
            validator = response.headers().firstValue("ETag").filter(s -> !s.startsWith("W/"))
                    .orElseGet(() -> response.headers().firstValue("Last-Modified").orElse(null));
            if (body.readNBytes(2).length != 1) throw new IOException("Invalid Range probe body");
            transferred++;
        }
    }
    public long transferredBytes() { return transferred; }
    private HttpResponse<java.io.InputStream> request(long from, long to, String ifRange) throws IOException {
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2))
                .header("Accept-Encoding", "identity").header("Range", "bytes=" + from + "-" + to);
        if (ifRange != null) builder.header("If-Range", ifRange);
        try { return client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofInputStream()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }
    private static long range(HttpResponse<?> response, long from, long to) throws IOException {
        if (response.statusCode() != 206) throw new IOException(
                "Game archive requires HTTP Range (206), received " + response.statusCode() + " from " + response.uri());
        var match = CONTENT_RANGE.matcher(response.headers().firstValue("Content-Range").orElse(""));
        if (!match.matches() || Long.parseLong(match.group(1)) != from || Long.parseLong(match.group(2)) != to)
            throw new IOException("Invalid Content-Range from " + response.uri());
        long total = Long.parseLong(match.group(3));
        if (total <= to) throw new IOException("Invalid Content-Range size from " + response.uri());
        return total;
    }
    private byte[] block(long start) throws IOException {
        var cached = blocks.get(start);
        if (cached != null) return cached;
        long end = Math.min(size - 1, start + blockSize - 1);
        var response = request(start, end, validator);
        try (var body = response.body()) {
            if (range(response, start, end) != size) throw new IOException("Archive changed while reading");
            var current = response.headers().firstValue("ETag").filter(s -> !s.startsWith("W/"))
                    .orElseGet(() -> response.headers().firstValue("Last-Modified").orElse(null));
            if (validator != null && current != null && !validator.equals(current))
                throw new IOException("Archive validator changed while reading");
            var bytes = body.readNBytes((int) (end - start + 2));
            if (bytes.length != end - start + 1) throw new IOException("Truncated Range response");
            transferred += bytes.length;
            blocks.put(start, bytes);
            return bytes;
        }
    }
    private void checkOpen() throws ClosedChannelException { if (!open) throw new ClosedChannelException(); }
    @Override public int read(ByteBuffer dst) throws IOException {
        checkOpen();
        if (!dst.hasRemaining()) return 0;
        if (position >= size) return -1;
        int count = 0;
        while (dst.hasRemaining() && position < size) {
            long start = position / blockSize * blockSize;
            byte[] bytes = block(start);
            int offset = (int) (position - start);
            int n = Math.min(dst.remaining(), bytes.length - offset);
            dst.put(bytes, offset, n); position += n; count += n;
        }
        return count;
    }
    @Override public int write(ByteBuffer src) { throw new NonWritableChannelException(); }
    @Override public long position() throws IOException { checkOpen(); return position; }
    @Override public SeekableByteChannel position(long value) throws IOException {
        checkOpen(); if (value < 0) throw new IllegalArgumentException("Negative position"); position = value; return this;
    }
    @Override public long size() throws IOException { checkOpen(); return size; }
    @Override public SeekableByteChannel truncate(long value) { throw new NonWritableChannelException(); }
    @Override public boolean isOpen() { return open; }
    @Override public void close() { open = false; blocks.clear(); }
}
