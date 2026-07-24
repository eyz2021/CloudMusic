package com.cloudmusic.mod;

import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.*;

/**
 * Mod configuration + persistent cookie storage.
 */
public class Config {

    private static final Logger LOG = LogManager.getLogger(Config.class);
    private static final File COOKIE_FILE = new File("cloudmusic.cookie");

    public static String COOKIE = "";
    public static boolean LOGGED_IN;

    // ===== GUI scale =====
    public static int    guiScalePercent = 100;
    public static float  guiScale = 1.0f;
    public static final int GUI_SCALE_PCT_MIN = 50;
    public static final int GUI_SCALE_PCT_MAX = 200;

    // ===== Overlay position & size (persisted) =====
    public static float overlayPosX = 0.0f;     // fraction of screen width (0=left)
    public static float overlayPosY = 1.0f;     // fraction of screen height (1=bottom)
    public static float overlayScale = 1.0f;    // size multiplier (0.5 .. 2.0)
    public static final float OVERLAY_SCALE_MIN = 0.5f;
    public static final float OVERLAY_SCALE_MAX = 2.0f;

    // ===== Lyrics widget position & size =====
    public static float lyricsPosX = 0.0f;     // default centered
    public static float lyricsPosY = 0.1f;     // near top
    public static float lyricsScale = 1.0f;

    private static Configuration forgeConfig;

    public static void initConfig(FMLPreInitializationEvent event) {
        forgeConfig = new Configuration(event.getSuggestedConfigurationFile());
        syncConfig();
    }

    public static void syncConfig() {
        forgeConfig.load();

        // Fix corrupted config
        if (forgeConfig.getCategory("general").containsKey("guiScalePercent")) {
            Property existing = forgeConfig.getCategory("general").get("guiScalePercent");
            if (existing != null && existing.getString().isEmpty()) {
                forgeConfig.getCategory("general").remove("guiScalePercent");
            }
        }

        Property prop = forgeConfig.get("general", "guiScalePercent", 100,
                "GUI scale in percent (50 = half, 100 = normal, 200 = double).",
                50, 200);

        try {
            guiScalePercent = prop.getInt();
        } catch (Exception e) {
            guiScalePercent = 100;
            prop.set(100);
        }
        guiScale = guiScalePercent / 100.0f;

        // Overlay position & size
        overlayPosX = (float) forgeConfig.get("general", "overlayPosX", 0.0,
                "Overlay X position as fraction of screen width (0=left, 1=right).", 0.0, 1.0).getDouble();
        overlayPosY = (float) forgeConfig.get("general", "overlayPosY", 1.0,
                "Overlay Y position as fraction of screen height (0=top, 1=bottom).", 0.0, 1.0).getDouble();
        overlayScale = (float) forgeConfig.get("general", "overlayScale", 1.0,
                "Overlay scale multiplier (0.5=half, 1.0=normal, 2.0=double).",
                OVERLAY_SCALE_MIN, OVERLAY_SCALE_MAX).getDouble();

        lyricsPosX = (float) forgeConfig.get("general", "lyricsPosX", 0.0,
                "Lyrics X position fraction (0=left, 1=right).", 0.0, 1.0).getDouble();
        lyricsPosY = (float) forgeConfig.get("general", "lyricsPosY", 0.1,
                "Lyrics Y position fraction (0=top, 1=bottom).", 0.0, 1.0).getDouble();
        lyricsScale = (float) forgeConfig.get("general", "lyricsScale", 1.0,
                "Lyrics scale (0.5..2.0).", 0.5, 2.0).getDouble();

        overlayVisible = forgeConfig.get("general", "overlayVisible", true,
                "Show the music info overlay.").getBoolean();
        lyricsVisible = forgeConfig.get("general", "lyricsVisible", true,
                "Show the desktop lyrics widget.").getBoolean();

        showToast = forgeConfig.get("general", "showToast", true,
                "Show toast notification on song change.").getBoolean();

        lyricsShadow = forgeConfig.get("general", "lyricsShadow", true,
                "Draw a shadow behind lyrics text.").getBoolean();

        lyricsBold = forgeConfig.get("general", "lyricsBold", true,
                "Use bold font for desktop lyrics.").getBoolean();

        lyricsCurrentColor = parseHexColor(forgeConfig.get("general", "lyricsCurrentColor",
                "66CCFF", "Current lyric line color (hex RRGGBB).").getString(), 0x66CCFF);

        lyricsNextColor = parseHexColor(forgeConfig.get("general", "lyricsNextColor",
                "44FFFFFF", "Next lyric line color (hex AARRGGBB).").getString(), 0x44FFFFFF);

        if (forgeConfig.hasChanged()) forgeConfig.save();
    }

    public static void saveConfig() {
        // Re-read all values from the forge config (may have been changed by GUI)
        Property prop = forgeConfig.get("general", "guiScalePercent", 100);
        try {
            guiScalePercent = prop.getInt();
        } catch (Exception e) {
            guiScalePercent = 100;
            prop.set(100);
        }
        guiScale = guiScalePercent / 100.0f;

        overlayVisible = forgeConfig.get("general", "overlayVisible", true).getBoolean();
        lyricsVisible = forgeConfig.get("general", "lyricsVisible", true).getBoolean();
        showToast = forgeConfig.get("general", "showToast", true).getBoolean();
        lyricsShadow = forgeConfig.get("general", "lyricsShadow", true).getBoolean();
        lyricsBold = forgeConfig.get("general", "lyricsBold", true).getBoolean();
        lyricsCurrentColor = parseHexColor(forgeConfig.get("general", "lyricsCurrentColor", "66CCFF").getString(), 0x66CCFF);
        lyricsNextColor = parseHexColor(forgeConfig.get("general", "lyricsNextColor", "44FFFFFF").getString(), 0x44FFFFFF);

        forgeConfig.save();
    }

    /** Persist overlay position & size changes immediately. */
    public static void saveOverlayConfig() {
        forgeConfig.get("general", "overlayPosX", 0.0).set((double) overlayPosX);
        forgeConfig.get("general", "overlayPosY", 1.0).set((double) overlayPosY);
        forgeConfig.get("general", "overlayScale", 1.0).set((double) overlayScale);
        forgeConfig.get("general", "lyricsPosX", 0.0).set((double) lyricsPosX);
        forgeConfig.get("general", "lyricsPosY", 0.1).set((double) lyricsPosY);
        forgeConfig.get("general", "lyricsScale", 1.0).set((double) lyricsScale);
        forgeConfig.get("general", "overlayVisible", true).set(overlayVisible);
        forgeConfig.get("general", "lyricsVisible", true).set(lyricsVisible);
        forgeConfig.save();
    }

    public static Configuration getForgeConfig() {
        return forgeConfig;
    }

    // ===== Visibility =====
    public static boolean overlayVisible = true;
    public static boolean lyricsVisible = true;

    // ===== Toast / notification =====
    public static boolean showToast = true;

    // ===== Lyrics display =====
    public static boolean lyricsShadow = true;
    public static boolean lyricsBold   = true;
    public static int lyricsCurrentColor = 0x66CCFF;  // light-blue (current line)
    public static int lyricsNextColor    = 0x44FFFFFF; // white-transparent (next line)

    private static int parseHexColor(String hex, int fallback) {
        try {
            if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
            return (int) Long.parseLong(hex.trim(), 16);
        } catch (Exception e) {
            return fallback;
        }
    }

    // ===== Cookie =====

    public static void saveCookie() {
        if (COOKIE.isEmpty()) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(COOKIE_FILE), java.nio.charset.StandardCharsets.UTF_8)) {
            w.write(COOKIE);
        } catch (IOException e) {
            LOG.error("Failed to save cookie", e);
        }
    }

    public static boolean loadCookie() {
        if (!COOKIE_FILE.exists()) return false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(COOKIE_FILE), java.nio.charset.StandardCharsets.UTF_8))) {
            COOKIE = r.readLine();
            if (COOKIE != null && !COOKIE.isEmpty()) {
                LOGGED_IN = true;
                return true;
            }
        } catch (IOException e) {
            LOG.error("Failed to load cookie", e);
        }
        return false;
    }

    public static void logout() {
        COOKIE = "";
        LOGGED_IN = false;
        if (COOKIE_FILE.exists()) COOKIE_FILE.delete();
    }
}
