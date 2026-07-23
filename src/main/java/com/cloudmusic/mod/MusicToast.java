package com.cloudmusic.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;

/**
 * Now-playing toast notification — slides in from the left with a music note icon.
 * Simplified from the reference MusicToast.
 */
public class MusicToast {

    private String text;
    private boolean forward;
    private double offset = -240;
    private long waitStart = -1L;
    private long startTime;

    public void push(String songInfo) {
        this.text = songInfo;
        this.forward = true;
        this.waitStart = -1L;
        this.offset = -200;
        this.startTime = System.currentTimeMillis();
    }

    public void render(int screenWidth, int screenHeight) {
        if (text == null) return;
        if (!forward && offset <= -210) {
            text = null;
            return;
        }

        // Animation
        double speed = 4.0;
        double target = forward ? 0 : -200;
        if (Math.abs(offset - target) < 1) {
            offset = target;
        } else if (offset < target) {
            offset += speed;
        } else {
            offset -= speed;
        }

        // Auto-dismiss after 5s
        if (forward && offset >= -1 && waitStart == -1L) {
            waitStart = System.currentTimeMillis();
        }
        if (waitStart > 0 && System.currentTimeMillis() - waitStart > 5000L) {
            forward = false;
        }

        FontRenderer fr = Minecraft.getMinecraft().fontRendererObj;
        double toastWidth = 180, toastHeight = 24;
        double x = offset;
        double y = 1;

        // Background
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        Gui.drawRect((int) x, (int) y, (int) (x + toastWidth), (int) (y + toastHeight), 0xCC_1E1E1E);

        // White bar on left edge
        Gui.drawRect((int) x, (int) y, (int) x + 3, (int) (y + toastHeight), 0xFF_55FF55);

        // Music note indicator
        GlStateManager.enableTexture2D();
        fr.drawString("♪", (int) x + 10, (int) y + 6, 0x55FF55);

        // Song text
        String display = fr.trimStringToWidth(text, (int) toastWidth - 28);
        fr.drawString(display, (int) x + 24, (int) y + 6, 0xFFFFFF);

        GlStateManager.disableBlend();
    }

    public boolean isActive() {
        return text != null;
    }
}
