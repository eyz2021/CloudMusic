package com.cloudmusic.mod;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Disk-backed image cache. Images are downloaded once and saved to ImageCache/,
 * keyed by SHA-256 of the URL. Subsequent requests load from disk instantly.
 */
public class ImageCache {

    private static final Logger LOG = LogManager.getLogger(ImageCache.class);
    private static final File CACHE_DIR = new File("ImageCache");

    /** Return the cached image for a URL, downloading if not yet cached. */
    public static BufferedImage get(String urlStr) {
        if (urlStr == null || urlStr.isEmpty()) return null;

        File cacheFile = cacheFileFor(urlStr);
        // Try disk cache first
        if (cacheFile.exists()) {
            try {
                BufferedImage cached = ImageIO.read(cacheFile);
                if (cached != null) return cached;
            } catch (Exception ignored) {
                // Corrupted PNG (IndexOutOfBoundsException etc.) — delete and re-download
            }
            cacheFile.delete();
        }
        // Download and cache
        BufferedImage img = download(urlStr);
        if (img != null) {
            saveToDisk(img, cacheFile);
        }
        return img;
    }

    private static BufferedImage download(String urlStr) {
        try {
            URLConnection conn = new URL(urlStr).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent", "CloudMusic-Mod/1.0");
            InputStream is = conn.getInputStream();
            BufferedImage img = ImageIO.read(is);
            is.close();
            return img;
        } catch (Exception e) {
            LOG.debug("Image download failed: {}", urlStr);
            return null;
        }
    }

    private static void saveToDisk(BufferedImage img, File dest) {
        if (!CACHE_DIR.exists()) CACHE_DIR.mkdirs();
        // Atomic write: write to temp file then rename — prevents partial files on crash
        File tmp = new File(dest.getAbsolutePath() + ".tmp");
        try {
            ImageIO.write(img, "png", tmp);
            if (tmp.exists() && tmp.length() > 0) {
                dest.delete();
                tmp.renameTo(dest);
            }
        } catch (Exception ignored) {
            tmp.delete();
        }
    }

    private static File cacheFileFor(String url) {
        String hash = sha256(url);
        return new File(CACHE_DIR, hash + ".png");
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
