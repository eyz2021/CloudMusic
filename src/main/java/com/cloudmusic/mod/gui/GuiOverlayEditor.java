package com.cloudmusic.mod.gui;

import com.cloudmusic.mod.*;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;

/**
 * Edit mode for overlay panels (MusicInfoOverlay + LyricsWidget).
 * Drag to move, scroll to resize. Auto-saves on change.
 */
public class GuiOverlayEditor extends GuiScreen {

    private static final int SNAP_THRESHOLD = 20; // px — snap-to-center range

    private final MusicInfoOverlay overlay;
    private boolean draggingOverlay, draggingLyrics;
    private int dragOffX, dragOffY;
    private boolean showSnapGuide; // true when snapped to center during drag

    public GuiOverlayEditor(MusicInfoOverlay overlay) {
        this.overlay = overlay;
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        ClientProxy.editOverlayMode = false;
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();

        FontRenderer fr = fontRendererObj;
        int sw = width, sh = height;

        boolean lmb = Mouse.isButtonDown(0);
        int dWheel = Mouse.getDWheel();

        // ==== MusicInfoOverlay ====
        float ovScale = Config.overlayScale;
        int ovW = (int)(MusicInfoOverlay.BASE_WIDTH * ovScale);
        int ovH = (int)(MusicInfoOverlay.BASE_HEIGHT * ovScale);
        int ovX = (int)(Config.overlayPosX * (sw - ovW));
        int ovY = (int)(Config.overlayPosY * (sh - ovH));

        handleDrag(lmb, dWheel, mouseX, mouseY, ovX, ovY, ovW, ovH, true);

        overlay.renderPreview(ovX, ovY, ovW, ovH, ovScale);
        drawDashedBorder(ovX, ovY, ovW, ovH, 0xFF_55AA55);

        // ==== Lyrics Widget ====
        float lrScale = Config.lyricsScale;
        int lrW = (int)(LyricsWidget.BASE_WIDTH * lrScale);
        int lrH = (int)(LyricsWidget.BASE_HEIGHT * lrScale);
        int lrX = (int)(Config.lyricsPosX * (sw - lrW));
        int lrY = (int)(Config.lyricsPosY * (sh - lrH));

        handleDrag(lmb, dWheel, mouseX, mouseY, lrX, lrY, lrW, lrH, false);

        drawDashedBorder(lrX, lrY, lrW, lrH, 0xFF_FFAA00);
        drawCenteredString(fr, "歌词区域", lrX + lrW / 2, lrY + lrH / 2 - 5, 0x88FFFFFF);

        // ==== Bottom bar ====
        int barY = sh - 28;
        Gui.drawRect(0, barY, sw, sh, 0xCC_111111);

        // Reset button
        int resetW = 60, resetH = 20;
        int resetX = sw / 2 - resetW / 2;
        boolean hoverReset = mouseX >= resetX && mouseX <= resetX + resetW
                && mouseY >= barY + 4 && mouseY <= barY + 4 + resetH;
        Gui.drawRect(resetX, barY + 4, resetX + resetW, barY + 4 + resetH,
                hoverReset ? 0xFF_888888 : 0xFF_555555);
        drawCenteredString(fr, "重置", resetX + resetW / 2, barY + 9, 0xFFFFFF);

        // Toggle: overlay visible
        int togW = 14, togH = 14, togGap = 6;
        int tog1X = resetX + resetW + 16;
        boolean hoverTog1 = mouseX >= tog1X && mouseX <= tog1X + togW && mouseY >= barY + 6 && mouseY <= barY + 6 + togH;
        drawRect(tog1X, barY + 6, tog1X + togW, barY + 6 + togH, Config.overlayVisible ? 0xFF_55AA55 : 0xFF_555555);
        drawString(fr, "信息栏", tog1X + togW + 4, barY + 8, Config.overlayVisible ? 0x55FF55 : 0x888888);

        // Toggle: lyrics visible
        int tog2X = tog1X + togW + 4 + fr.getStringWidth("信息栏") + 16;
        boolean hoverTog2 = mouseX >= tog2X && mouseX <= tog2X + togW && mouseY >= barY + 6 && mouseY <= barY + 6 + togH;
        drawRect(tog2X, barY + 6, tog2X + togW, barY + 6 + togH, Config.lyricsVisible ? 0xFF_55AA55 : 0xFF_555555);
        drawString(fr, "歌词", tog2X + togW + 4, barY + 8, Config.lyricsVisible ? 0x55FF55 : 0x888888);

        String info = "信息栏: " + pct(Config.overlayPosX, Config.overlayPosY, Config.overlayScale)
                + "  歌词: " + pct(Config.lyricsPosX, Config.lyricsPosY, Config.lyricsScale)
                + "  |  拖拽移动 | 滚轮缩放 | ESC 退出 | 自动保存";
        drawString(fr, info, sw / 2 - fr.getStringWidth(info) / 2, barY - 12, 0xAAAAAA);

        // Snap-to-center guide lines
        if (showSnapGuide) {
            int cx = sw / 2, cy = sh / 2;
            // Horizontal line
            Gui.drawRect(0, cy, sw, cy + 1, 0x66_FFFF00);
            // Vertical line
            Gui.drawRect(cx, 0, cx + 1, sh, 0x66_FFFF00);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private void handleDrag(boolean lmb, int dWheel, int mx, int my,
                             int px, int py, int pw, int ph, boolean isOverlay) {
        if (lmb && isInside(mx, my, px, py, pw, ph)) {
            if (!draggingOverlay && !draggingLyrics) {
                if (isOverlay) draggingOverlay = true; else draggingLyrics = true;
                dragOffX = mx - px;
                dragOffY = my - py;
            }
        }
        if (!lmb) {
            if ((isOverlay && draggingOverlay) || (!isOverlay && draggingLyrics))
                Config.saveOverlayConfig();
            if (isOverlay) draggingOverlay = false; else draggingLyrics = false;
            showSnapGuide = false;
        }
        boolean active = isOverlay ? draggingOverlay : draggingLyrics;
        if (active) {
            int nx = mx - dragOffX, ny = my - dragOffY;
            int maxX = width - pw, maxY = height - ph;
            nx = Math.max(0, Math.min(maxX, nx));
            ny = Math.max(0, Math.min(maxY, ny));
            // Snap to center
            int centerX = (width - pw) / 2;
            int centerY = (height - ph) / 2;
            boolean snapX = Math.abs(nx - centerX) < SNAP_THRESHOLD;
            boolean snapY = Math.abs(ny - centerY) < SNAP_THRESHOLD;
            showSnapGuide = snapX || snapY;
            if (snapX) nx = centerX;
            if (snapY) ny = centerY;

            if (isOverlay) {
                Config.overlayPosX = (maxX > 0) ? (float) nx / maxX : 0;
                Config.overlayPosY = (maxY > 0) ? (float) ny / maxY : 0;
            } else {
                Config.lyricsPosX = (maxX > 0) ? (float) nx / maxX : 0;
                Config.lyricsPosY = (maxY > 0) ? (float) ny / maxY : 0;
            }
        }
        if (dWheel != 0 && isInside(mx, my, px, py, pw, ph)) {
            float delta = dWheel > 0 ? 0.05f : -0.05f;
            if (isOverlay) {
                Config.overlayScale = clamp(Config.overlayScale + delta);
            } else {
                Config.lyricsScale = clamp(Config.lyricsScale + delta);
            }
            Config.saveOverlayConfig();
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        if (button != 0) return;
        int barY = height - 28, resetW = 60;
        int resetX = width / 2 - resetW / 2;
        if (mouseX >= resetX && mouseX <= resetX + resetW && mouseY >= barY + 4 && mouseY <= barY + 4 + 20) {
            Config.overlayPosX = 0; Config.overlayPosY = 1; Config.overlayScale = 1;
            Config.lyricsPosX = 0; Config.lyricsPosY = 0.1f; Config.lyricsScale = 1;
            Config.saveOverlayConfig();
        }
        // Toggle buttons
        int togW = 14, togH = 14;
        int tog1X = resetX + resetW + 16;
        if (mouseX >= tog1X && mouseX <= tog1X + togW && mouseY >= barY + 6 && mouseY <= barY + 6 + togH) {
            Config.overlayVisible = !Config.overlayVisible;
            Config.saveOverlayConfig();
        }
        int tog2X = tog1X + togW + 4 + fontRendererObj.getStringWidth("信息栏") + 16;
        if (mouseX >= tog2X && mouseX <= tog2X + togW && mouseY >= barY + 6 && mouseY <= barY + 6 + togH) {
            Config.lyricsVisible = !Config.lyricsVisible;
            Config.saveOverlayConfig();
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE || keyCode == Keyboard.KEY_RCONTROL) {
            mc.displayGuiScreen(null);
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    private static boolean isInside(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static void drawDashedBorder(int x, int y, int w, int h, int color) {
        int seg = 6, gap = 4;
        for (int i = x; i < x + w; i += seg + gap)
            Gui.drawRect(i, y, Math.min(i + seg, x + w), y + 1, color);
        for (int i = x; i < x + w; i += seg + gap)
            Gui.drawRect(i, y + h - 1, Math.min(i + seg, x + w), y + h, color);
        for (int i = y; i < y + h; i += seg + gap)
            Gui.drawRect(x, i, x + 1, Math.min(i + seg, y + h), color);
        for (int i = y; i < y + h; i += seg + gap)
            Gui.drawRect(x + w - 1, i, x + w, Math.min(i + seg, y + h), color);
    }

    private static float clamp(float v) {
        return Math.max(0.5f, Math.min(2.0f, v));
    }

    private static String pct(float x, float y, float s) {
        return (int)(x * 100) + "%, " + (int)(y * 100) + "%, " + (int)(s * 100) + "%";
    }
}
