package com.cloudmusic.mod.ncm;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.stream.Collectors;

/**
 * HTTP request layer that encrypts and sends requests directly to NetEase Cloud Music API.
 */
public class RequestUtil {

    private static final Gson GSON = new Gson(); // GsonBuilder.setLenient() not in MC's Gson 2.2.4
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String DOMAIN = "https://music.163.com";
    private static final String API_DOMAIN = "https://interfacepc.music.163.com";

    // ---- public API ----

    public static RequestAnswer createRequest(String uri, Object data, String crypto, String cookie) {
        try {
            Map<String, String> headers = new HashMap<>();
            Map<String, String> cookieMap = cookieToMap(cookie);

            fillDefaultCookies(cookieMap, uri);
            headers.put("Cookie", cookieMapToString(cookieMap));

            String url;
            String postData;

            if ("weapi".equals(crypto)) {
                // --- weapi ---
                headers.put("Referer", DOMAIN);
                headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36 Edg/138.0.0.0");

                Map<String, Object> weapiData = (data instanceof Map) ? new HashMap<>((Map<String, Object>) data) : new HashMap<>();
                weapiData.put("csrf_token", cookieMap.getOrDefault("__csrf", ""));

                String[] encrypted = CryptoUtil.weapi(weapiData);
                url = DOMAIN + "/weapi/" + uri.substring(5);

                postData = "params=" + urlEncode(encrypted[0]) + "&encSecKey=" + urlEncode(encrypted[1]);

            } else {
                // --- eapi ---
                Map<String, String> header = buildEapiCookieHeader(cookieMap);
                headers.put("Cookie", cookieMapToString(header));
                headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 Chrome/91.0.4472.164 NeteaseMusicDesktop/3.0.18.203152");

                Map<String, Object> eapiData = (data instanceof Map) ? new HashMap<>((Map<String, Object>) data) : new HashMap<>();
                eapiData.put("header", header);

                String params = CryptoUtil.eapi(uri, eapiData);
                url = API_DOMAIN + "/eapi/" + uri.substring(5);
                postData = "params=" + urlEncode(params);
            }

            // --- execute HTTP request ---
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }

            byte[] body = postData.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
                os.flush();
            }

            int status = conn.getResponseCode();
            InputStream is = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String responseBody = readAll(is);
            is.close();

            // Parse cookies from response
            List<String> setCookies = conn.getHeaderFields().get("Set-Cookie");
            String[] cookies = (setCookies != null) ? setCookies.toArray(new String[0]) : new String[0];

            conn.disconnect();

            Object parsed = tryParse(responseBody);
            return new RequestAnswer(status, parsed, cookies);

        } catch (Exception e) {
            e.printStackTrace();
            Map<String, Object> err = new HashMap<>();
            err.put("code", 502);
            err.put("msg", e.getMessage());
            return new RequestAnswer(502, err, new String[0]);
        }
    }

    // ---- cookie helpers ----

    private static void fillDefaultCookies(Map<String, String> cookie, String uri) {
        cookie.putIfAbsent("__remember_me", "true");
        cookie.putIfAbsent("_ntes_nuid", randomHex(32));
        cookie.putIfAbsent("_ntes_nnid", randomHex(32) + "," + System.currentTimeMillis());
        cookie.putIfAbsent("WNMCID", randomStr(6) + "." + System.currentTimeMillis() + ".01.0");
        cookie.putIfAbsent("WEVNSM", "1.0.0");
        cookie.putIfAbsent("osver", "Microsoft-Windows-11-Professional-build-26100-64bit");
        cookie.putIfAbsent("deviceId", randomHex(26).toUpperCase());
        cookie.putIfAbsent("os", "pc");
        cookie.putIfAbsent("channel", "netease");
        cookie.putIfAbsent("appver", "3.1.12.204072");
        if (!uri.contains("login")) cookie.put("NMTID", randomHex(16));
    }

    private static Map<String, String> buildEapiCookieHeader(Map<String, String> cookie) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("osver", cookie.getOrDefault("osver", ""));
        h.put("deviceId", cookie.getOrDefault("deviceId", ""));
        h.put("os", cookie.getOrDefault("os", "pc"));
        h.put("appver", cookie.getOrDefault("appver", ""));
        h.put("versioncode", "140");
        h.put("mobilename", "");
        h.put("buildver", String.valueOf(System.currentTimeMillis()).substring(0, 10));
        h.put("resolution", "1920x1080");
        h.put("__csrf", cookie.getOrDefault("__csrf", ""));
        h.put("channel", cookie.getOrDefault("channel", ""));
        h.put("requestId", System.currentTimeMillis() + "_" + String.format("%04d", RANDOM.nextInt(10000)));
        if (cookie.containsKey("MUSIC_U")) h.put("MUSIC_U", cookie.get("MUSIC_U"));
        if (cookie.containsKey("MUSIC_A")) h.put("MUSIC_A", cookie.get("MUSIC_A"));
        return h;
    }

    private static Map<String, String> cookieToMap(String cookieStr) {
        Map<String, String> map = new LinkedHashMap<>();
        if (cookieStr != null && !cookieStr.isEmpty()) {
            for (String pair : cookieStr.split(";\\s*")) {
                String[] kv = pair.split("=", 2);
                if (kv.length == 2) map.put(kv[0].trim(), kv[1].trim());
            }
        }
        return map;
    }

    private static String cookieMapToString(Map<String, String> map) {
        return map.entrySet().stream()
                .map(e -> urlEncode(e.getKey()) + "=" + urlEncode(e.getValue()))
                .collect(Collectors.joining("; "));
    }

    // ---- util ----

    private static String urlEncode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String randomHex(int len) {
        byte[] b = new byte[len];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte v : b) sb.append(String.format("%02x", v & 0xFF));
        return sb.toString().substring(0, len);
    }

    private static String randomStr(int len) {
        String chars = "abcdefghijklmnopqrstuvwxyz";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        return sb.toString();
    }

    private static Object tryParse(String s) {
        if (s == null || s.isEmpty()) return s;
        // Try lenient first — NetEase sometimes returns non-strict JSON
        try (JsonReader reader = new JsonReader(new StringReader(s))) {
            reader.setLenient(true);
            return GSON.fromJson(reader, Object.class);
        } catch (Exception e) {
            return s;
        }
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    // ---- result type ----

    public static class RequestAnswer {
        private final int status;
        private final Object body;
        private final String[] cookies;

        public RequestAnswer(int status, Object body, String[] cookies) {
            this.status = status;
            this.body = body;
            this.cookies = cookies;
        }

        public int getStatus() { return status; }
        public Object getBody() { return body; }
        public String[] getCookies() { return cookies; }

        public String getBodyString() {
            return body instanceof String ? (String) body : GSON.toJson(body);
        }

        public JsonObject toJsonObject() {
            if (body instanceof JsonObject) return (JsonObject) body;
            try {
                // body is a parsed object (e.g. LinkedTreeMap) → convert via Gson
                JsonElement el = GSON.toJsonTree(body);
                if (el.isJsonObject()) return el.getAsJsonObject();
                // body is a raw string → parse leniently
                String s = getBodyString();
                try (JsonReader reader = new JsonReader(new StringReader(s))) {
                    reader.setLenient(true);
                    return GSON.fromJson(reader, JsonObject.class);
                }
            } catch (Exception e) {
                // Last resort: try as raw string lenient parse
                String s = getBodyString();
                try (JsonReader reader = new JsonReader(new StringReader(s))) {
                    reader.setLenient(true);
                    return GSON.fromJson(reader, JsonObject.class);
                } catch (Exception e2) {
                    throw new RuntimeException("Cannot parse as JSON: " + getBodyString(), e2);
                }
            }
        }

        public String toString() { return getBodyString(); }
    }
}
