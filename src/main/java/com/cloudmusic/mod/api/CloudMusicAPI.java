package com.cloudmusic.mod.api;

import com.cloudmusic.mod.Config;
import com.cloudmusic.mod.ncm.RequestUtil;
import com.cloudmusic.mod.ncm.RequestUtil.RequestAnswer;
import com.cloudmusic.mod.ncm.dto.Music;
import com.cloudmusic.mod.ncm.dto.PlayList;
import com.cloudmusic.mod.ncm.dto.User;
import com.google.gson.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;

/**
 * Direct NetEase Cloud Music API calls — no proxy needed.
 */
public class CloudMusicAPI {

    private static final Logger LOG = LogManager.getLogger(CloudMusicAPI.class);
    private static final Gson GSON = new Gson();

    // ==================== Login ====================

    public static String getUnikey() {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("type", 3);
            RequestAnswer ans = RequestUtil.createRequest("/api/login/qrcode/unikey", data, "eapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("unikey")) return json.get("unikey").getAsString();
                if (json.has("data") && json.getAsJsonObject("data").has("unikey"))
                    return json.getAsJsonObject("data").get("unikey").getAsString();
            }
            LOG.error("getUnikey failed: status=" + ans.getStatus());
        } catch (Exception e) { LOG.error("getUnikey error", e); }
        return null;
    }

    public static LoginResult checkLogin(String key) {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("key", key);
            data.put("type", 3);
            RequestAnswer ans = RequestUtil.createRequest("/api/login/qrcode/client/login", data, "eapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                int code = json.has("code") ? json.get("code").getAsInt() : -1;
                LoginStatus status = LoginStatus.fromCode(code);
                if (status == LoginStatus.SUCCESS) {
                    String cookie = extractCookie(ans.getCookies());
                    if (cookie.isEmpty() && json.has("cookie")) cookie = json.get("cookie").getAsString();
                    Config.COOKIE = cookie;
                    Config.LOGGED_IN = true;
                    Config.saveCookie();
                    LOG.info("Login success, cookie saved");
                    return new LoginResult(status, cookie);
                }
                return new LoginResult(status, null);
            }
        } catch (Exception e) { LOG.error("checkLogin error", e); }
        return new LoginResult(LoginStatus.ERROR, null);
    }

    private static String extractCookie(String[] cookies) {
        if (cookies == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String c : cookies) {
            String val = c.split(";")[0];
            if (val.contains("MUSIC_U") || val.contains("__csrf")) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(val);
            }
        }
        return sb.toString();
    }

    // ==================== User & Playlists ====================

    /** Get user account + profile. Returns null on network error OR expired cookie. */
    public static User loginStatus() {
        try {
            RequestAnswer ans = RequestUtil.createRequest("/api/w/nuser/account/get", new HashMap<>(), "weapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("profile"))
                    return GSON.fromJson(json.getAsJsonObject("profile"), User.class);
                // Status 200 but no profile — cookie is truly expired
                if (json.has("code")) {
                    int code = json.get("code").getAsInt();
                    if (code == 301 || code == 401 || code == 403) {
                        LOG.warn("Cookie expired (API code {})", code);
                        Config.logout();
                    }
                }
            }
            // Non-200: network error — don't touch the cookie
        } catch (Exception e) { LOG.error("loginStatus error", e); }
        return null;
    }

    /** Get user's playlists. */
    public static List<PlayList> userPlaylist(long uid, int limit, int offset) {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("uid", uid);
            data.put("limit", limit);
            data.put("offset", offset);
            data.put("includeVideo", true);
            RequestAnswer ans = RequestUtil.createRequest("/api/user/playlist", data, "weapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                JsonArray arr = json.getAsJsonArray("playlist");
                List<PlayList> list = new ArrayList<>();
                for (JsonElement e : arr) {
                    JsonObject obj = e.getAsJsonObject();
                    // Normalize field names
                    if (obj.has("picUrl") && !obj.has("coverImgUrl"))
                        obj.addProperty("coverImgUrl", obj.get("picUrl").getAsString());
                    if (obj.has("playcount") && !obj.has("playCount"))
                        obj.addProperty("playCount", obj.get("playcount").getAsLong());
                    list.add(GSON.fromJson(obj, PlayList.class));
                }
                return list;
            }
        } catch (Exception e) { LOG.error("userPlaylist error", e); }
        return Collections.emptyList();
    }

    /** Callback for lazy-loaded songs — each batch is reported incrementally. */
    public interface SongBatchCallback {
        void onBatch(List<Music> batch);
        void onDone(int total);
        void onError(String msg);
    }

    /** Get songs in a playlist. Batches song detail requests to avoid timeouts. */
    public static List<Music> playlistTrackAll(long playlistId) {
        List<Music> allSongs = new ArrayList<>();
        playlistTrackAllLazy(playlistId, new SongBatchCallback() {
            public void onBatch(List<Music> batch) { allSongs.addAll(batch); }
            public void onDone(int total) {}
            public void onError(String msg) {}
        });
        return allSongs;
    }

    /**
     * Lazy-load songs: fetches track IDs first, then batches song details,
     * calling onBatch for each batch so the UI can display songs incrementally.
     */
    public static void playlistTrackAllLazy(long playlistId, SongBatchCallback cb) {
        try {
            // Step 1: get track IDs
            Map<String, Object> data = new HashMap<>();
            data.put("id", playlistId);
            data.put("n", 100000);
            data.put("s", 8);
            RequestAnswer ans = RequestUtil.createRequest("/api/v6/playlist/detail", data, "eapi", Config.COOKIE);
            if (ans.getStatus() != 200) { cb.onError("Failed to get playlist"); return; }

            JsonObject json = ans.toJsonObject();
            if (!json.has("playlist") || json.get("playlist").isJsonNull()) {
                cb.onError("Playlist missing"); return;
            }
            JsonObject pl = json.getAsJsonObject("playlist");
            JsonArray trackIds = pl.getAsJsonArray("trackIds");
            if (trackIds == null || trackIds.size() == 0) { cb.onDone(0); return; }

            List<Long> ids = new ArrayList<>();
            for (JsonElement e : trackIds)
                ids.add(e.getAsJsonObject().get("id").getAsLong());

            // Step 2: batch song details
            int batchSize = 100, total = 0;
            for (int start = 0; start < ids.size(); start += batchSize) {
                int end = Math.min(start + batchSize, ids.size());
                List<Long> batch = ids.subList(start, end);

                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < batch.size(); i++) {
                    if (i > 0) sb.append(",");
                    sb.append("{\"id\":").append(batch.get(i)).append("}");
                }
                Map<String, Object> detailData = new HashMap<>();
                detailData.put("c", "[" + sb + "]");
                RequestAnswer detailAns = RequestUtil.createRequest("/api/v3/song/detail", detailData, "weapi", Config.COOKIE);
                if (detailAns.getStatus() == 200) {
                    JsonObject detailJson = detailAns.toJsonObject();
                    JsonArray songs = detailJson.getAsJsonArray("songs");
                    if (songs != null) {
                        List<Music> batchList = new ArrayList<>();
                        for (JsonElement e : songs)
                            batchList.add(GSON.fromJson(e.getAsJsonObject(), Music.class));
                        cb.onBatch(batchList);
                        total += batchList.size();
                    }
                }
            }
            cb.onDone(total);
        } catch (Exception e) { LOG.error("playlistTrackAll error", e); cb.onError(e.getMessage()); }
    }

    /** Get liked song IDs. */
    public static List<Long> likeList(long uid) {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("uid", uid);
            RequestAnswer ans = RequestUtil.createRequest("/api/song/like/get", data, "weapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonArray ids = ans.toJsonObject().getAsJsonArray("ids");
                List<Long> list = new ArrayList<>();
                for (JsonElement e : ids) list.add(e.getAsLong());
                return list;
            }
        } catch (Exception e) { LOG.error("likeList error", e); }
        return Collections.emptyList();
    }

    /** Holds play URL and content type (mp3/flac). */
    public static class SongUrlInfo {
        public final String url;
        public final String type; // "mp3" or "flac"
        public SongUrlInfo(String url, String type) { this.url = url; this.type = type; }
    }

    /** Get play URL + type. */
    public static SongUrlInfo songUrl(long id) {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("ids", "[" + id + "]");
            data.put("level", "standard");
            data.put("encodeType", "mp3");
            RequestAnswer ans = RequestUtil.createRequest("/api/song/enhance/player/url/v1", data, "eapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("data")) {
                    JsonArray arr = json.getAsJsonArray("data");
                    if (arr != null && arr.size() > 0) {
                        JsonObject song = arr.get(0).getAsJsonObject();
                        if (song.has("url") && !song.get("url").isJsonNull()) {
                            String url = song.get("url").getAsString();
                            String type = song.has("type") ? song.get("type").getAsString().toLowerCase() : "mp3";
                            if (type.isEmpty()) type = "mp3";
                            if (url != null && !url.isEmpty()) return new SongUrlInfo(url, type);
                        }
                    }
                }
            }
            LOG.warn("songUrl: no URL for id=" + id + " status=" + ans.getStatus());
        } catch (Exception e) { LOG.error("songUrl error", e); }
        return null;
    }

    // ==================== Lyrics ====================

    /** Fetch lyrics for a song. Returns parsed lines or empty list. */
    public static List<com.cloudmusic.mod.LyricLine> getLyrics(long songId) {
        List<com.cloudmusic.mod.LyricLine> result = new ArrayList<>();
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("id", songId);
            data.put("lv", -1);
            data.put("tv", -1);
            RequestAnswer ans = RequestUtil.createRequest("/api/song/lyric", data, "eapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("lrc")) {
                    JsonObject lrc = json.getAsJsonObject("lrc");
                    if (lrc.has("lyric")) {
                        parseLrc(lrc.get("lyric").getAsString(), result);
                    }
                }
            }
        } catch (Exception e) { LOG.error("getLyrics error", e); }
        return result;
    }

    /** Parse standard LRC format: [mm:ss.xx]text, handles \r\n and multi-tag lines. */
    private static void parseLrc(String lrc, List<com.cloudmusic.mod.LyricLine> out) {
        // Match: one or more [mm:ss.xx] tags followed by text (may contain parentheses)
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "((?:\\[\\d{2}:\\d{2}\\.\\d{2,3}\\])+)(.*)");
        java.util.regex.Pattern timeP = java.util.regex.Pattern.compile(
                "\\[(\\d{2}):(\\d{2})\\.(\\d{2,3})\\]");
        for (String line : lrc.split("\\r?\\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            java.util.regex.Matcher m = p.matcher(line);
            if (!m.matches()) continue;
            String text = m.group(2).trim();
            if (text.isEmpty()) continue;
            java.util.regex.Matcher tm = timeP.matcher(m.group(1));
            while (tm.find()) {
                long min = Long.parseLong(tm.group(1));
                long sec = Long.parseLong(tm.group(2));
                String msStr = tm.group(3);
                long ms = Long.parseLong(msStr);
                if (msStr.length() == 2) ms *= 10;
                out.add(new com.cloudmusic.mod.LyricLine(min * 60000 + sec * 1000 + ms, text));
            }
        }
    }

    // ==================== Home page (recommendations) ====================

    /** Daily recommended songs ("漫游"). */
    public static List<Music> recommendSongs() {
        List<Music> result = new ArrayList<>();
        try {
            RequestAnswer ans = RequestUtil.createRequest("/api/v3/discovery/recommend/songs",
                    null, "weapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("data")) {
                    JsonObject data = json.getAsJsonObject("data");
                    if (data.has("dailySongs")) {
                        JsonArray arr = data.getAsJsonArray("dailySongs");
                        for (JsonElement e : arr)
                            result.add(GSON.fromJson(e.getAsJsonObject(), Music.class));
                    }
                }
            }
        } catch (Exception e) { LOG.error("recommendSongs error", e); }
        return result;
    }

    /** Daily recommended playlists. */
    public static List<PlayList> recommendResource() {
        List<PlayList> result = new ArrayList<>();
        try {
            RequestAnswer ans = RequestUtil.createRequest("/api/v1/discovery/recommend/resource",
                    null, "weapi", Config.COOKIE);
            if (ans.getStatus() == 200) {
                JsonObject json = ans.toJsonObject();
                if (json.has("recommend")) {
                    JsonArray arr = json.getAsJsonArray("recommend");
                    for (JsonElement e : arr)
                        result.add(GSON.fromJson(e.getAsJsonObject(), PlayList.class));
                }
            }
        } catch (Exception e) { LOG.error("recommendResource error", e); }
        return result;
    }

    // ==================== Like / unlike ====================

    /** Like or unlike a song. Async fire-and-forget. */
    public static void likeSong(long id, boolean like) {
        new Thread(() -> {
            try {
                Map<String, Object> data = new HashMap<>();
                data.put("alg", "itembased");
                data.put("trackId", id);
                data.put("like", like);
                data.put("time", 3);
                RequestUtil.createRequest("/api/radio/like", data, "weapi", Config.COOKIE);
            } catch (Exception ignored) {}
        }, "Like-" + id).start();
    }

    // ==================== result type ====================

    public static class LoginResult {
        public final LoginStatus status;
        public final String cookie;
        public LoginResult(LoginStatus status, String cookie) { this.status = status; this.cookie = cookie; }
    }
}
