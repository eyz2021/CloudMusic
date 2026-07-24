package com.cloudmusic.mod;

import com.cloudmusic.mod.ncm.NCMPlayer;
import com.cloudmusic.mod.ncm.dto.Music;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;

/** HUD overlay at bottom-left showing current song cover, name, and progress. */
public class MusicInfoOverlay {

    public static final int BASE_WIDTH  = 200;
    public static final int BASE_HEIGHT = 60;
    private static final int COVER_SIZE  = 48;

    // Cover image cache
    private long lastCoverId = -1;
    private long lastPlayingId = -1;
    private DynamicTexture coverTexture;
    private BufferedImage pendingCover;

    // --- Normal render (game HUD) ---

    public void render(int screenWidth, int screenHeight) {
        NCMPlayer player = NCMPlayer.getInstance();

        if (!Config.overlayVisible) return;
        if (player.currentlyPlaying == null && player.profile == null) return;

        // Compute position from config
        float scale = Config.overlayScale;
        int panelW = (int)(BASE_WIDTH * scale);
        int panelH = (int)(BASE_HEIGHT * scale);
        int panelX = (int)(Config.overlayPosX * (screenWidth - panelW));
        int panelY = (int)(Config.overlayPosY * (screenHeight - panelH));

        drawContent(panelX, panelY, panelW, panelH, scale, player, false);
    }

    // --- Preview render (edit mode, draws border externally) ---

    public void renderPreview(int px, int py, int pw, int ph, float scale) {
        NCMPlayer player = NCMPlayer.getInstance();
        drawContent(px, py, pw, ph, scale, player, true);
    }

    // ====================== Internal ======================

    private void drawContent(int px, int py, int pw, int ph, float scale,
                             NCMPlayer player, boolean preview) {
        FontRenderer fr = Minecraft.getMinecraft().fontRendererObj;
        Music song = player.currentlyPlaying;

        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);

        // Background
        Gui.drawRect(px, py, px + pw, py + ph, 0xCC_1E1E1E);

        if (song != null) {
            int scaledCover = (int)(COVER_SIZE * scale);
            int coverX = px + (int)(6 * scale);
            int coverY = py + (int)(6 * scale);

            // --- Cover image ---
            if (coverTexture != null) {
                GlStateManager.bindTexture(coverTexture.getGlTextureId());
                GlStateManager.color(1, 1, 1, 1);
                Gui.drawModalRectWithCustomSizedTexture(coverX, coverY, 0, 0,
                        scaledCover, scaledCover, scaledCover, scaledCover);
            } else {
                Gui.drawRect(coverX, coverY, coverX + scaledCover, coverY + scaledCover, 0xFF_333333);
                if (pendingCover == null) startCoverDownload(song);
            }

            // Reset cover when song changes (only in normal mode to avoid duplicate triggers)
            if (!preview && lastCoverId != song.id) {
                coverTexture = null;
                pendingCover = null;
                lastCoverId = song.id;
            }

            // Toast on song change
            if (!preview && lastPlayingId != song.id) {
                lastPlayingId = song.id;
                if (Config.showToast) {
                    String toastText = song.name + " - " + song.getArtistsName();
                    if (CloudMusic.proxy instanceof ClientProxy) {
                        ((ClientProxy) CloudMusic.proxy).showToast(toastText);
                    }
                }
            }

            // Transfer downloaded image to GL texture
            if (pendingCover != null) {
                coverTexture = new DynamicTexture(pendingCover);
                pendingCover = null;
            }

            // --- Song info ---
            int textX = coverX + scaledCover + (int)(8 * scale);
            int panelRight = px + pw;
            int textW = panelRight - textX - (int)(8 * scale);

            // Scale text proportionally — trim width must account for the scale factor
            int trimW = (scale != 1.0f) ? (int)(textW / scale) : textW;
            drawScaledString(fr, song.name, textX, py + (int)(7 * scale), scale, 0xFFFFFF, trimW);
            drawScaledString(fr, song.getArtistsName(), textX, py + (int)(22 * scale), scale, 0x888888, trimW);

            // --- Progress bar ---
            int progY = py + ph - (int)(14 * scale);
            int progLeft = textX;
            int progRight = panelRight - (int)(6 * scale);
            int progW = progRight - progLeft;
            int progH = Math.max(2, (int)(3 * scale));

            Gui.drawRect(progLeft, progY, progRight, progY + progH, 0x44_FFFFFF);

            float cur = player.audioPlayer.getCurrentTimeMillis();
            float tot = player.audioPlayer.getTotalTimeMillis();
            float pct = (tot > 0) ? Math.min(1, Math.max(0, cur / tot)) : 0;
            int fillW = (int)(progW * pct);
            Gui.drawRect(progLeft, progY, progLeft + fillW, progY + progH, 0xFF_55AA55);

            String curStr = formatTime(cur);
            String totStr = formatTime(tot);
            drawScaledString(fr, curStr, progLeft + 2 - (int)(4 * scale), progY - (int)(10 * scale), scale, 0x55FF55, 0);
            // Right-align total time: need to account for scaled width
            int totW = (int)(fr.getStringWidth(totStr) * scale);
            drawScaledString(fr, totStr, progRight - totW - (int)(1 * scale), progY - (int)(10 * scale), scale, 0x888888, 0);

        } else if (player.profile != null) {
            String label = player.selectedPlaylist != null ? player.selectedPlaylist.name : "CloudMusic";
            drawScaledString(fr, label, px + 6, py + 10, scale, 0x888888, pw - 12);
            String sub = player.currentSongs.size() + " 首歌曲";
            drawScaledString(fr, sub, px + 6, py + 28, scale, 0x555555, pw - 12);
        }

        GlStateManager.disableBlend();
    }

    // ====================== Scaled text helper ======================

    /** Draw text scaled around its draw point. maxWidth=0 means no trimming. */
    private static void drawScaledString(FontRenderer fr, String text, int x, int y,
                                          float scale, int color, int maxWidth) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, 0);
        GlStateManager.scale(scale, scale, 1);
        String display = (maxWidth > 0) ? fr.trimStringToWidth(text, maxWidth) : text;
        fr.drawString(display, 0, 0, color);
        GlStateManager.popMatrix();
    }

    // ====================== Cover download ======================

    private void startCoverDownload(Music song) {
        if (song == null || song.album == null || song.album.picUrl == null) return;
        final long id = song.id;
        new Thread(() -> {
            BufferedImage img = ImageCache.get(song.getCoverUrl(256));
            if (img != null) pendingCover = img;
        }, "Cover-DL-" + id).start();
    }

    private static String formatTime(float millis) {
        int sec = (int)(millis / 1000);
        return String.format("%d:%02d", sec / 60, sec % 60);
    }
}
