package io.github.nanoforged.sdg.archive;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class FossicCatalog {
    public static final String DEFAULT_URL = "https://api.fossic.org/games";
    public record Release(long attachmentId, String releaseVersion, String platform, String url, long size) {}
    private FossicCatalog() {}

    public static Release select(String json, String version, String platform) {
        List<Release> candidates = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(json).getAsJsonArray()) {
            var game = element.getAsJsonObject();
            var meta = game.getAsJsonObject("thread_meta");
            if (meta == null || !meta.has("uid") || meta.get("uid").getAsInt() != 3) continue;
            if (!game.has("game_releases") || !game.get("game_releases").isJsonArray()) continue;
            for (var releaseElement : game.getAsJsonArray("game_releases")) {
                var r = releaseElement.getAsJsonObject();
                if (!r.get("is_full_game").getAsBoolean()
                        || !text(r, "language").equals("en") || !text(r, "package_type").equals("zip")
                        || !text(r, "release_version").equals(version)
                        || !(text(r, "platform").equals(platform) || text(r, "platform").equals("universal"))
                        || text(r, "download_url").isEmpty()) continue;
                candidates.add(new Release(r.get("attachment_id").getAsLong(), version,
                        text(r, "platform"), text(r, "download_url"),
                        r.has("file_size") && !r.get("file_size").isJsonNull() ? r.get("file_size").getAsLong() : -1));
            }
        }
        return candidates.stream().max(Comparator
                .comparing((Release r) -> r.platform().equals(platform))
                .thenComparingLong(Release::attachmentId))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No authoritative (uid=3) en ZIP for release " + version + " / " + platform
                                + ". Use an exact API release_version or provide a local game directory."));
    }
    private static String text(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }
}
