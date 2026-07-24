package com.cloudmusic.mod;

import com.cloudmusic.mod.api.CloudMusicAPI;
import com.cloudmusic.mod.ncm.NCMPlayer;
import com.cloudmusic.mod.ncm.dto.Music;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;

import java.util.List;

/**
 * Desktop lyrics overlay. Displays the current lyric line based on playback time.
 * Position and size are editable via right-Ctrl (same editor as MusicInfoOverlay).
 */
public class LyricsWidget {

    public static final int BASE_WIDTH  = 400;
    public static final int BASE_HEIGHT = 30;

    private long lastSongId = -1;
    private List<LyricLine> lyrics;
    private int currentIndex = -1;
    private boolean loading;

    /** Called from GuiOverlayEditor to preview */
    public void renderPreview(int px, int py, int pw, int ph, float scale) {}

    public void render(int screenWidth, int screenHeight) {
        NCMPlayer player = NCMPlayer.getInstance();
        if (!Config.lyricsVisible) return;
        Music song = player.currentlyPlaying;
        if (song == null) return;

        // Load lyrics when song changes
        if (song.id != lastSongId) {
            lastSongId = song.id;
            lyrics = null;
            currentIndex = -1;
            startLoadLyrics(song);
        }

        // Compute position from config
        float scale = Config.lyricsScale;
        int pw = (int)(BASE_WIDTH * scale);
        int ph = (int)(BASE_HEIGHT * scale);
        // Default: centered near top
        int px = (int)(Config.lyricsPosX * (screenWidth - pw));
        int py = (int)(Config.lyricsPosY * (screenHeight - ph));

        if (lyrics == null || lyrics.isEmpty()) return;

        FontRenderer fr = Minecraft.getMinecraft().fontRendererObj;
        float cur = player.audioPlayer.getCurrentTimeMillis();

        // Find current lyric line
        int idx = -1;
        for (int i = 0; i < lyrics.size(); i++) {
            if (lyrics.get(i).timestamp <= cur) idx = i;
            else break;
        }
        if (idx != currentIndex) currentIndex = idx;
        if (idx < 0 || idx >= lyrics.size()) return;

        String text = lyrics.get(idx).text;
        String nextText = (idx + 1 < lyrics.size()) ? lyrics.get(idx + 1).text : "";

        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);

        // Current line (larger, primary color)
        int textW = fr.getStringWidth(text);
        int textX = px + (pw - (int)(textW * scale)) / 2;
        int curY = py + (int)(4 * scale);
        if (Config.lyricsShadow) {
            drawScaledString(fr, text, textX + 1, curY + 1,
                    scale, 0x66000000, pw);
        }
        drawScaledString(fr, text, textX, curY, scale, Config.lyricsCurrentColor, pw);

        // Next line preview (smaller, dimmer)
        if (!nextText.isEmpty()) {
            int nextX = px + (pw - (int)(fr.getStringWidth(nextText) * scale * 0.8f)) / 2;
            int nextY = py + ph - (int)(12 * scale);
            if (Config.lyricsShadow) {
                drawScaledString(fr, nextText, nextX + 1, nextY + 1,
                        scale * 0.8f, 0x44000000, pw);
            }
            drawScaledString(fr, nextText, nextX, nextY, scale * 0.8f, Config.lyricsNextColor, pw);
        }

        GlStateManager.disableBlend();
    }

    private void startLoadLyrics(Music song) {
        if (loading) return;
        loading = true;
        new Thread(() -> {
            lyrics = CloudMusicAPI.getLyrics(song.id);
            loading = false;
        }, "Lyrics-DL-" + song.id).start();
    }

    private static void drawScaledString(FontRenderer fr, String text, int x, int y,
                                          float scale, int color, int maxWidth) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0);
        GlStateManager.scale(scale, scale, 1);
        String display = (maxWidth > 0) ? fr.trimStringToWidth(text, (int)(maxWidth / scale)) : text;
        fr.drawString(Config.lyricsBold ? "§l" + display : display, 0, 0, color);
        GlStateManager.popMatrix();
    }
}
