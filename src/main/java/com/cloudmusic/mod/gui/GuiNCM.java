package com.cloudmusic.mod.gui;

import com.cloudmusic.mod.Config;
import com.cloudmusic.mod.ImageCache;
import com.cloudmusic.mod.api.CloudMusicAPI;
import com.cloudmusic.mod.api.LoginStatus;
import com.cloudmusic.mod.api.CloudMusicAPI.LoginResult;
import com.cloudmusic.mod.ncm.NCMPlayer;
import com.cloudmusic.mod.ncm.QRCodeGenerator;
import com.cloudmusic.mod.ncm.dto.Music;
import com.cloudmusic.mod.ncm.dto.PlayList;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.*;
/**

 * Main NetEase Cloud Music player — login QR integrated directly.
 * Layout follows the reference NCMScreen pattern.
 */
public class GuiNCM extends GuiScreen {

    private static final Logger LOG = LogManager.getLogger(GuiNCM.class);

    private final NCMPlayer player = NCMPlayer.getInstance();

    // Animation
    private float alpha;
    private boolean closing;
    private boolean firstOpen = true;

    // Layout geometry
    private int panelX, panelY, panelW, panelH;
    private int sidebarW, contentX, contentW, contentH;
    private int barY, barH;

    // Scroll
    private int playlistScrollOffset, songScrollOffset, homeScrollOffset;

    // Scrollbar drag state
    private boolean draggingScrollbar;
    private int dragTarget, dragStartY, dragStartOffset, dragTotalH, dragVisibleH;

    // Volume slider drag
    private boolean draggingVolume;

    // Progress bar drag
    private boolean draggingProgress;

    // ======= Login state =======
    private boolean loginActive;
    private String loginUnikey;
    private DynamicTexture loginQrTexture;
    private BufferedImage pendingQrImage;
    private String loginStatusText = "";
    private int loginPollTick;
    private LoginStatus loginPollStatus = LoginStatus.WAITING;
    private boolean loginPolling;

    // Context menu (user area)
    private boolean contextMenuOpen;
    private int contextMenuX, contextMenuY;

    // Context menu (song right-click → reload)
    private boolean songCtxOpen;
    private int songCtxX, songCtxY;
    private Music songCtxTarget;

    // Home page (daily recommendations)
    private boolean homeActive = true;
    private boolean homeLoading;
    private List<Music> homeSongs;

    // Search
    private String searchQuery = "";
    private boolean searchFocused;

    // Avatar (profile)
    private BufferedImage pendingAvatarImage;
    private DynamicTexture avatarTexture;

    private static final int QR_SIZE = 120;

    // GL scissor helpers — account for our custom GUI scale on top of MC scale
    private void scissorOn(int x, int y, int w, int h) {
        int mcScale = new net.minecraft.client.gui.ScaledResolution(mc).getScaleFactor();
        float s = Config.guiScale;
        float ox = width * (1 - s) / 2f;
        float oy = height * (1 - s) / 2f;
        int sx = (int)((x * s + ox) * mcScale);
        int sy = (int)(mc.displayHeight - (y * s + oy + h * s) * mcScale);
        int sw = (int)(w * s * mcScale);
        int sh = (int)(h * s * mcScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(sx, sy, sw, sh);
    }
    private void scissorOff() {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    // Scroll animation — per-playlist timers
    private long lastHoveredPlaylistId = -1;
    private int hoverElapsedTicks;

    // Track hovered playlist for scroll reset
    private long hoveredPlaylistId = -1;

    // Song name auto-scroll while playing
    private int songNameScrollTicks;

    // Cover cache: playlist id → texture
    private final Map<Long, BufferedImage> pendingCovers = Collections.synchronizedMap(new HashMap<>());
    private final Map<Long, DynamicTexture> coverTextures = new HashMap<>();
    private final Set<Long> coverLoading = Collections.synchronizedSet(new HashSet<>());

    private void loadPlaylistCover(PlayList pl) {
        if (!coverLoading.add(pl.id)) return; // already loading
        new Thread(() -> {
            try {
                BufferedImage img = ImageCache.get(pl.coverUrl + "?param=50y50");
                if (img != null) pendingCovers.put(pl.id, img);
            } catch (Exception ignored) {
            } finally {
                coverLoading.remove(pl.id);
            }
        }, "Cover-" + pl.id).start();
    }

    @Override
    public void initGui() {
        alpha = 0f;
        closing = false;
        Keyboard.enableRepeatEvents(true);

        if (firstOpen) {
            if (Config.LOGGED_IN && player.profile == null) {
                player.loadUserData();
            } else if (!Config.LOGGED_IN) {
                autoLoginFromClipboard(); // try cookie from clipboard first
            }
            firstOpen = false;
        } else if (!Config.LOGGED_IN && !loginActive) {
            startEmbeddedLogin();
        }
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        loginUnikey = null; // stop polling
    }

    // ====================== Embedded Login ======================

    /** Try reading clipboard for a MUSIC_U cookie on first open. Falls back to QR on failure. */
    private void autoLoginFromClipboard() {
        loginActive = true;
        loginStatusText = "正在从剪贴板读取...";
        loginPollTick = 0;
        loginPolling = false;

        new Thread(() -> {
            try {
                String clip = (String) java.awt.Toolkit.getDefaultToolkit()
                        .getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                if (clip == null || clip.trim().isEmpty()) {
                    startEmbeddedLogin(); // clipboard empty → show QR
                    return;
                }
                String musicU = clip.trim();
                loginStatusText = "正在验证...";
                Config.COOKIE = "MUSIC_U=" + musicU + "; __csrf=a";
                Config.LOGGED_IN = true;
                player.profile = CloudMusicAPI.loginStatus();
                if (player.profile != null) {
                    Config.saveCookie();
                    loginActive = false;
                    player.loadUserData();
                    LOG.info("Auto-login from clipboard succeeded");
                } else {
                    Config.COOKIE = "";
                    Config.LOGGED_IN = false;
                    startEmbeddedLogin(); // invalid token → show QR
                }
            } catch (Exception e) {
                startEmbeddedLogin(); // clipboard read failed → show QR
            }
        }, "NCM-AutoLogin").start();
    }

    private void startEmbeddedLogin() {
        loginActive = true;
        loginStatusText = "正在获取二维码...";
        loginPollTick = 0;
        loginPolling = false;

        new Thread(() -> {
            try {
                loginUnikey = CloudMusicAPI.getUnikey();
                if (loginUnikey == null) {
                    loginStatusText = "获取登录密钥失败";
                    return;
                }
                // Generate QR image (safe on bg thread) — use 3x for high DPI
                int genSize = Math.min(panelW, panelH) / 3;
                if (genSize < 80) genSize = 80;
                if (genSize > 160) genSize = 160;
                String qrUrl = "https://music.163.com/login?codekey=" + loginUnikey;
                pendingQrImage = QRCodeGenerator.generate(qrUrl, genSize * 3);
                loginStatusText = LoginStatus.WAITING.getMessage();
                loginPolling = true;
            } catch (Exception e) {
                LOG.error("Embedded login QR error", e);
                loginStatusText = "二维码生成失败: " + e.getMessage();
            }
        }, "NCM-QR-Gen").start();
    }

    private void pollLogin() {
        if (!loginPolling || loginUnikey == null) return;
        loginPolling = false; // prevent overlap

        new Thread(() -> {
            try {
                LoginResult result = CloudMusicAPI.checkLogin(loginUnikey);
                if (loginUnikey == null) return; // screen closed

                loginPollStatus = result.status;
                loginStatusText = result.status.getMessage();

                if (result.status == LoginStatus.SUCCESS) {
                    // Attempt to load user data
                    player.loadUserData();
                    loginActive = false;
                    loginUnikey = null;
                } else if (result.status == LoginStatus.SCANNED) {
                    // Try to extract nickname from the check response
                    loginPolling = true;
                } else if (result.status == LoginStatus.EXPIRED) {
                    // Re-generate
                    loginStatusText = "二维码已过期，重新获取...";
                    loginUnikey = null;
                    startEmbeddedLogin();
                } else {
                    loginPolling = true;
                }
            } catch (Exception e) {
                LOG.error("Login poll error", e);
                loginPolling = true; // keep trying
            }
        }, "NCM-QR-Poll").start();
    }

    // ====================== Update ======================

    @Override
    public void updateScreen() {
        super.updateScreen();

        if (closing) {
            alpha -= 0.1f;
            if (alpha <= 0.02f) mc.displayGuiScreen(null);
        } else {
            alpha = Math.min(1f, alpha + 0.1f);
        }
        // Track hover changes for scroll reset + 1s delay
        if (hoveredPlaylistId != lastHoveredPlaylistId) {
            lastHoveredPlaylistId = hoveredPlaylistId;
            hoverElapsedTicks = 0;
        } else if (hoveredPlaylistId >= 0) {
            hoverElapsedTicks++;
        }

        // Song name auto-scroll while playing
        if (player.audioPlayer.isPlaying()) {
            songNameScrollTicks++;
        } else if (player.audioPlayer.isPausing()) {
            // hold position while paused
        } else {
            songNameScrollTicks = 0; // reset when stopped
        }

        // Create QR texture on main thread (OpenGL-safe)
        if (pendingQrImage != null) {
            loginQrTexture = new DynamicTexture(pendingQrImage);
            pendingQrImage = null;
        }

        // Process pending playlist covers
        synchronized (pendingCovers) {
            if (!pendingCovers.isEmpty()) {
                Iterator<Map.Entry<Long, BufferedImage>> it = pendingCovers.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<Long, BufferedImage> entry = it.next();
                    coverTextures.put(entry.getKey(), new DynamicTexture(entry.getValue()));
                    it.remove();
                }
            }
        }

        // Poll login status
        if (loginPolling) {
            loginPollTick++;
            if (loginPollTick % 60 == 0) { // every 3 seconds
                pollLogin();
            }
        }

        // Login just completed → kick off user data load
        if (!loginActive && Config.LOGGED_IN && player.profile == null && !player.loading) {
            player.loadUserData();
        }

    }

    // ====================== Render ======================

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();

        // Apply GUI scale from config
        float scale = Config.guiScale;
        GlStateManager.pushMatrix();
        GlStateManager.translate(width * (1 - scale) / 2f, height * (1 - scale) / 2f, 0);
        GlStateManager.scale(scale, scale, 1f);

        // Scale mouse coords back for hit testing
        int scaledMouseX = (int) ((mouseX - width * (1 - scale) / 2f) / scale);
        int scaledMouseY = (int) ((mouseY - height * (1 - scale) / 2f) / scale);

        computeLayout();

        // --- main panel ---
        drawRect(panelX, panelY, panelX + panelW, panelY + panelH, 0xCC_1E1E1E);

        if (loginActive) {
            // Bottom bar behind the overlay so it doesn't cover "使用 Token 登录" link
            renderBottomBar(scaledMouseX, scaledMouseY);
            renderLoginOverlay(scaledMouseX, scaledMouseY);
        } else {
            // Clip sidebar to its area
            scissorOn(panelX + 1, panelY + 1, sidebarW - 2, barY - panelY - 1);
            renderSidebar(scaledMouseX, scaledMouseY);
            scissorOff();

            // Clip content to its area
            scissorOn(contentX, panelY + 1, contentW, barY - panelY - 1);
            renderContent(scaledMouseX, scaledMouseY);
            scissorOff();

            renderBottomBar(scaledMouseX, scaledMouseY);
        }

        // Context menu on very top (after bottom bar)
        if (contextMenuOpen) {
            int mw = 80, mh = 16;
            int mx = contextMenuX, my = contextMenuY;
            drawRect(mx, my, mx + mw, my + mh, 0xEE_333333);
            drawRect(mx, my, mx + mw, my + 1, 0x88_888888);
            drawRect(mx, my + mh - 1, mx + mw, my + mh, 0x88_888888);
            this.drawCenteredString(fontRendererObj, "退出登录", mx + mw / 2, my + 3, 0xFF5555);
        }

        // Song context menu (reload)
        if (songCtxOpen) {
            int mw = 80, mh = 16;
            int mx = songCtxX, my = songCtxY;
            drawRect(mx, my, mx + mw, my + mh, 0xEE_333333);
            drawRect(mx, my, mx + mw, my + 1, 0x88_888888);
            drawRect(mx, my + mh - 1, mx + mw, my + mh, 0x88_888888);
            this.drawCenteredString(fontRendererObj, "重新加载", mx + mw / 2, my + 3, 0x55FF55);
        }

        GlStateManager.popMatrix();

        // Pass original mouse coords for vanilla super rendering
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private void computeLayout() {
        panelX = 10; panelY = 10;
        panelW = this.width - 20; panelH = this.height - 20;
        sidebarW = panelW / 4;
        contentX = panelX + sidebarW + 2;
        contentW = panelW - sidebarW - 4;
        barH = (player.currentlyPlaying != null) ? 40 : 28;
        barY = panelY + panelH - barH;
        contentH = panelH - barH - 4;
    }

    // --- Login Overlay ---

    private void renderLoginOverlay(int mouseX, int mouseY) {
        int cx = panelX + panelW / 2;
        int cy = panelY + panelH / 2;

        int qrSize = Math.min(panelW, panelH) / 4;
        if (qrSize < 80)  qrSize = 80;
        if (qrSize > 160) qrSize = 160;

        int btnH = 22, pad = 12, gap = 10;
        int overlayW = qrSize + pad * 2;
        int overlayH = pad + qrSize + gap + btnH + pad;

        // Background — just enough to frame QR + button
        drawRect(cx - overlayW / 2, cy - overlayH / 2,
                cx + overlayW / 2, cy + overlayH / 2, 0xDD_232323);

        int y = cy - overlayH / 2 + pad;

        // --- QR code ---
        if (loginQrTexture != null) {
            int b = 4; // thin white border
            drawRect(cx - (qrSize + b) / 2, y - b / 2,
                    cx + (qrSize + b) / 2, y + qrSize + b + b / 2, 0xFF_FFFFFF);
            GlStateManager.bindTexture(loginQrTexture.getGlTextureId());
            GlStateManager.color(1, 1, 1, 1);
            drawModalRectWithCustomSizedTexture(
                    cx - qrSize / 2, y + b / 2, 0, 0, qrSize, qrSize, qrSize, qrSize);
        } else {
            drawRect(cx - qrSize / 2, y, cx + qrSize / 2, y + qrSize, 0xFF_333333);
            this.drawCenteredString(fontRendererObj, "加载中...", cx, y + qrSize / 2 - 5, 0xFF_AAAAAA);
        }

        // --- Cookie login button ---
        int btnW = qrSize, btnX = cx - btnW / 2, btnY = cy + overlayH / 2 - pad - btnH;
        boolean hover = mouseX >= btnX && mouseX <= btnX + btnW && mouseY >= btnY && mouseY <= btnY + btnH;
        drawRect(btnX, btnY, btnX + btnW, btnY + btnH, hover ? 0xFF_4A4A4A : 0xFF_333333);
        this.drawCenteredString(fontRendererObj, "Cookie 登录", cx, btnY + 5,
                hover ? 0x55FF55 : 0xAAAAAA);
    }

    // --- Home Page ---

    private void renderHomePage(int mouseX, int mouseY) {
        // Lazy load
        if (!homeLoading && homeSongs == null) {
            homeLoading = true;
            new Thread(() -> {
                homeSongs = CloudMusicAPI.recommendSongs();
                homeLoading = false;
            }, "Home-Loader").start();
        }

        int pad = 14, gap = 10;
        // 3 cards per row, fill available width
        int cardW = ((contentW - pad * 2) - gap * 2) / 3;
        int cardH = cardW + 20; // square cover + text
        int cols = 3;
        int songRows = (homeSongs != null && !homeSongs.isEmpty())
                ? (homeSongs.size() + cols - 1) / cols : 0;
        int titleH = 18;
        int totalH = titleH + songRows * (cardH + gap);
        int visibleH = barY - panelY;
        int maxScroll = Math.max(0, totalH - visibleH + pad);
        if (homeScrollOffset > maxScroll) homeScrollOffset = maxScroll;
        if (homeScrollOffset < 0) homeScrollOffset = 0;

        // Clip
        scissorOn(contentX, panelY, contentW, visibleH);

        int curX = contentX + pad;
        int curY = panelY + pad - homeScrollOffset;

        // Title
        fontRendererObj.drawString("§l每日推荐", contentX + pad, curY, 0xFFFFFF);
        curY += titleH;

        if (homeSongs == null) {
            fontRendererObj.drawString("加载中...", contentX + pad, curY, 0x888888);
            scissorOff();
            return;
        }

        if (!homeSongs.isEmpty()) {
            for (Music song : homeSongs) {
                if (curX + cardW > contentX + contentW - pad) {
                    curX = contentX + pad;
                    curY += cardH + gap;
                }
                // Skip off-screen cards
                if (curY + cardH < panelY || curY > barY) { curX += cardW + gap; continue; }
                boolean hovered = mouseX >= curX && mouseX <= curX + cardW && mouseY >= curY && mouseY <= curY + cardH;
                drawRect(curX, curY, curX + cardW, curY + cardH, hovered ? 0xFF_3A3A3A : 0xFF_2A2A2A);

                DynamicTexture tex = coverTextures.get(song.id);
                if (tex != null) {
                    GlStateManager.bindTexture(tex.getGlTextureId());
                    GlStateManager.color(1, 1, 1, 1);
                    drawModalRectWithCustomSizedTexture(curX + 4, curY + 4, 0, 0,
                            cardW - 8, cardW - 8, cardW - 8, cardW - 8);
                } else {
                    drawRect(curX + 4, curY + 4, curX + cardW - 4, curY + cardW - 4, 0xFF_444444);
                    loadHomeCover(song);
                }

                String name = fontRendererObj.trimStringToWidth(song.name, cardW - 16);
                fontRendererObj.drawString(name, curX + 6, curY + cardW + 2, 0xCCCCCC);
                String artist = fontRendererObj.trimStringToWidth(song.getArtistsName(), cardW - 16);
                fontRendererObj.drawString(artist, curX + 6, curY + cardW + 12, 0x888888);

                // Like heart — top-left corner of cover, scaled to fill 50x50
                int heartX = curX + 4, heartY = curY + 4, heartS = 20;
                boolean hoverHeart = mouseX >= heartX && mouseX <= heartX + heartS && mouseY >= heartY && mouseY <= heartY + heartS;
                boolean liked = player.likedSongIds.contains(song.id);
                int heartColor = liked ? 0xFF_FF4444 : (hoverHeart ? 0xFF_996666 : 0x66_444444);
                GlStateManager.pushMatrix();
                GlStateManager.translate(heartX + heartS / 2, heartY + heartS / 2, 0);
                float hScale = heartS / 8f;
                GlStateManager.scale(hScale, hScale, 1);
                fontRendererObj.drawString("♥", -4, -4, heartColor);
                GlStateManager.popMatrix();

                curX += cardW + gap;
            }
        }

        if (maxScroll > 0) {
            drawScrollbar(contentX + contentW - 4, panelY, visibleH,
                    homeScrollOffset, totalH, visibleH, 2, mouseX, mouseY);
        }

        scissorOff();
    }

    private void loadHomeCover(Music song) {
        if (coverLoading.contains(song.id)) return;
        coverLoading.add(song.id);
        new Thread(() -> {
            try {
                BufferedImage img = ImageCache.get(song.getCoverUrl(128));
                if (img != null) pendingCovers.put(song.id, img);
            } catch (Exception ignored) {} finally {
                coverLoading.remove(song.id);
            }
        }, "HomeCov-" + song.id).start();
    }


    // --- Sidebar ---

    private void renderSidebar(int mouseX, int mouseY) {
        drawRect(panelX + 1, panelY + 1, panelX + sidebarW - 1, barY, 0xFF_232323);

        // Build flat render list: header entries (null PlayList) + items
        List<PlayList> liked_entry = null;
        List<PlayList> myList = new ArrayList<>();
        List<PlayList> collectedList = new ArrayList<>();
        for (PlayList pl : player.playLists) {
            if ("我喜欢的音乐".equals(pl.name)) liked_entry = Collections.singletonList(pl);
            else if (pl.subscribed) collectedList.add(pl);
            else myList.add(pl);
        }

        // SectionEntry: either a title string (section header), PlayList item, or "HOME" marker
        List<Object> entries = new ArrayList<>();
        entries.add("每日推荐");
        if (liked_entry != null) {
            entries.addAll(liked_entry);
        }
        if (!myList.isEmpty()) {
            entries.add("我的歌单");
            entries.addAll(myList);
        }
        if (!collectedList.isEmpty()) {
            entries.add("收藏歌单");
            entries.addAll(collectedList);
        }

        // Layout: cover size 24×24, padding 4
        //   section top padding:  8
        //   header row height:   20
        //   item  row height:    28  (cover 24 + 4 padding)
        //   header→item gap:      2
        int coverSize = 24, coverPad = 4;
        int topPad = 4, headerH = 20, itemH = coverSize + 4, innerGap = 2;
        // Visible area stops exactly at the bottom bar
        int visibleHeight = (barY - panelY);
        int startY = panelY + 4;

        // Compute pixel position for each entry
        int cursor = startY;
        List<Integer> entryY = new ArrayList<>();
        List<Integer> entryH = new ArrayList<>();
        for (Object e : entries) {
            if (e instanceof String) {
                cursor += topPad;
                entryY.add(cursor);
                entryH.add(headerH);
                cursor += headerH + innerGap;
            } else {
                entryY.add(cursor);
                entryH.add(itemH);
                cursor += itemH;
            }
        }
        int totalContentHeight = cursor - startY;
        int maxScroll = Math.max(0, totalContentHeight - visibleHeight);
        if (playlistScrollOffset > maxScroll) playlistScrollOffset = maxScroll;
        if (playlistScrollOffset < 0) playlistScrollOffset = 0;

        // Reset hovered playlist for this frame — will be set during rendering
        long frameHoveredId = -1;

        // Render
        for (int i = 0; i < entries.size(); i++) {
            int y = entryY.get(i) - playlistScrollOffset;
            int h = entryH.get(i);
            Object e = entries.get(i);

            if (y + h < panelY || y > panelY + panelH) continue;

            if (e instanceof String) {
                String str = (String) e;
                if (str.startsWith("每日推荐")) {
                    // Home entry — clickable
                    boolean hovered = mouseX >= panelX + 1 && mouseX <= panelX + sidebarW - 1 && mouseY >= y && mouseY < y + h;
                    boolean selected = homeActive;
                    if (hovered || selected) {
                        drawRect(panelX + 1, y, panelX + sidebarW - 1, y + h,
                                selected ? 0x44_55AA55 : 0x33_FFFFFF);
                    }
                    int nameColor = selected ? 0x55FF55 : (hovered ? 0xFFFFFF : 0xCCCCCC);
                    fontRendererObj.drawString(str, panelX + 10, y + 6, nameColor);
                } else {
                    // Section header
                    fontRendererObj.drawString("§l" + str, panelX + 8, y + 3, 0x999999);
                    // Divider line BELOW the title
                    drawRect(panelX + 8, y + headerH - 2, panelX + sidebarW - 10, y + headerH - 1, 0x22_FFFFFF);
                }
            } else {
                PlayList pl = (PlayList) e;
                boolean hovered = mouseX >= panelX + 1 && mouseX <= panelX + sidebarW - 1 && mouseY >= y && mouseY < y + h;
                if (hovered) frameHoveredId = pl.id;
                boolean selected = (player.selectedPlaylist == pl);
                boolean isLoading = (player.loadingPlaylistId == pl.id);
                boolean isLiked = "我喜欢的音乐".equals(pl.name);

                if (hovered || selected) {
                    drawRect(panelX + 1, y, panelX + sidebarW - 1, y + h,
                            selected ? 0x44_55AA55 : 0x33_FFFFFF);
                }

                // Cover image
                int coverX = panelX + 6;
                int coverY = y + 2;
                DynamicTexture coverTex = coverTextures.get(pl.id);
                if (coverTex != null) {
                    GlStateManager.bindTexture(coverTex.getGlTextureId());
                    GlStateManager.color(1, 1, 1, 1);
                    drawModalRectWithCustomSizedTexture(coverX, coverY, 0, 0,
                            coverSize, coverSize, coverSize, coverSize);
                } else {
                    // Placeholder square
                    int bgColor = isLiked ? 0xFF_553333 : 0xFF_333333;
                    drawRect(coverX, coverY, coverX + coverSize, coverY + coverSize, bgColor);
                    // Trigger async download
                    if (pl.coverUrl != null && !pl.coverUrl.isEmpty()) {
                        loadPlaylistCover(pl);
                    }
                }

                // Text (indented past cover), scroll long names on hover
                int textX = coverX + coverSize + 6;
                int availableWidth = sidebarW - (textX - panelX) - 6;
                String icon = isLiked ? "♥ " : "";
                int nameColor = selected ? 0x55FF55 : (isLoading ? 0xFFAA00 : (hovered ? 0xFFFFFF : 0xAAAAAA));
                if (isLiked && !selected) nameColor = 0xFF_FF6666;
                String fullName = icon + pl.name;
                int fullWidth = fontRendererObj.getStringWidth(fullName);

                boolean needsScroll = (hovered && fullWidth > availableWidth - 24 && hoverElapsedTicks > 20);
                int clipRight = panelX + sidebarW - 6;

                if (needsScroll) {
                    // Scroll left on hover: pause → scroll → pause → loop
                    int overflow = fullWidth - (availableWidth - 24);
                    int pause = 50;    // ticks paused at start/end
                    int scroll = 100;  // ticks for the scroll phase
                    int total = pause + scroll + pause; // one loop cycle
                    int phase = (hoverElapsedTicks - 20) % total; // offset by delay

                    int offset;
                    if (phase < pause) {
                        offset = 0; // pause at start
                    } else if (phase < pause + scroll) {
                        offset = overflow * (phase - pause) / scroll; // scroll left
                    } else {
                        offset = overflow; // pause at end
                    }

                    // Clip scrolling text to available width
                    scissorOn(textX, y, availableWidth - 28, h);
                    fontRendererObj.drawString(fullName, textX - offset, y + 6, nameColor);
                    scissorOff();
                } else {
                    String displayName = fontRendererObj.trimStringToWidth(fullName, availableWidth - 24);
                    fontRendererObj.drawString(displayName, textX, y + 6, nameColor);
                }
                String count = String.valueOf(pl.trackCount);
                fontRendererObj.drawString(count, panelX + sidebarW - fontRendererObj.getStringWidth(count) - 4,
                        y + 6, 0x555555);
            }
        }

        if (totalContentHeight > visibleHeight) {
            drawScrollbar(panelX + sidebarW - 3, panelY + 4, visibleHeight,
                    playlistScrollOffset, totalContentHeight, visibleHeight, 0, mouseX, mouseY);
        }

        hoveredPlaylistId = frameHoveredId;

        // InputFix: poll keyboard for CJK IME characters
        if (searchFocused) {
            while (Keyboard.next()) {
                char c = Keyboard.getEventCharacter();
                int k = Keyboard.getEventKey();
                if (!Keyboard.getEventKeyState() && !(k == 0 && Character.isDefined(c)))
                    continue;
                boolean ctrl = Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
                if (ctrl && k == Keyboard.KEY_V) {
                    try {
                        String clip = (String) java.awt.Toolkit.getDefaultToolkit()
                                .getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                        if (clip != null) searchQuery += clip;
                    } catch (Exception ignored) {}
                    songScrollOffset = 0;
                    continue;
                }
                if (k == Keyboard.KEY_BACK || k == Keyboard.KEY_DELETE) {
                    if (!searchQuery.isEmpty()) searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                } else if (k == Keyboard.KEY_RETURN || k == Keyboard.KEY_ESCAPE) {
                    searchFocused = false;
                } else if (c >= ' ' && c != 127) {
                    searchQuery += c;
                }
                songScrollOffset = 0;
            }
        }
    }

    // --- Content ---

    private void renderContent(int mouseX, int mouseY) {
        drawRect(contentX, panelY + 1, contentX + contentW, panelY + contentH, 0xFF_1C1C1C);

        // Snapshot to avoid ConcurrentModificationException from lazy loader
        List<Music> songs = new ArrayList<>(player.currentSongs);

        // Home page
        if (homeActive) {
            renderHomePage(mouseX, mouseY);
            return;
        }

        long loadingPid = player.loadingPlaylistId;
        boolean isLoadingThis = loadingPid >= 0
                && player.selectedPlaylist != null
                && loadingPid == player.selectedPlaylist.id
                && !player.selectedPlaylist.songsLoaded;

        int searchH = 20;
        int searchY = panelY + 4;
        int searchBoxW = contentW - 8;
        boolean hasSearchBar = !songs.isEmpty();

        // --- Filter songs ---
        List<Music> filteredSongs = songs;
        if (!searchQuery.isEmpty() && !songs.isEmpty()) {
            String q = searchQuery.toLowerCase();
            filteredSongs = new ArrayList<>();
            for (Music m : songs) {
                if (m.name.toLowerCase().contains(q)
                        || m.getArtistsName().toLowerCase().contains(q)) {
                    filteredSongs.add(m);
                }
            }
        }

        // --- Empty state ---
        if (songs.isEmpty() && !isLoadingThis) {
            if (player.profile == null) {
                this.drawCenteredString(fontRendererObj, "请扫码登录",
                        contentX + contentW / 2, panelY + panelH / 2, 0x888888);
            } else {
                this.drawCenteredString(fontRendererObj, "点击左侧歌单加载歌曲",
                        contentX + contentW / 2, panelY + panelH / 2, 0x888888);
            }
            return;
        }

        if (isLoadingThis) {
            this.drawCenteredString(fontRendererObj, "◎ " + player.statusMessage,
                    contentX + contentW / 2, panelY + panelH / 2, 0xFFAA00);
        }

        if (songs.isEmpty()) return;

        // --- Song list ---
        int listStartY = searchY + (hasSearchBar ? searchH + 6 : 0);
        int listHeight = (panelY + contentH) - listStartY;
        int visibleSongs = listHeight / 20;
        int maxScroll = Math.max(0, filteredSongs.size() - visibleSongs);
        if (songScrollOffset > maxScroll) songScrollOffset = maxScroll;
        if (songScrollOffset < 0) songScrollOffset = 0;

        for (int i = 0; i < filteredSongs.size(); i++) {
            int y = listStartY + i * 20 - songScrollOffset * 20;
            if (y < panelY || y > panelY + contentH) continue;

            Music m = filteredSongs.get(i);
            boolean hovered = mouseX >= contentX && mouseX <= contentX + contentW && mouseY >= y && mouseY < y + 20;
            boolean isPlaying = (player.currentlyPlaying != null && player.currentlyPlaying.id == m.id);

            if (isPlaying) {
                drawRect(contentX, y, contentX + contentW, y + 20, 0x44_55AA55);
            } else if (hovered) {
                drawRect(contentX, y, contentX + contentW, y + 20, 0x33_FFFFFF);
            }

            String prefix = isPlaying ? "▶ " : "";
            fontRendererObj.drawString(prefix + (i + 1) + ".", contentX + 6, y + 4, isPlaying ? 0x55FF55 : 0x666666);
            String title = fontRendererObj.trimStringToWidth(m.name, contentW - 130);
            fontRendererObj.drawString(title, contentX + 36, y + 4, isPlaying ? 0x55FF55 : (hovered ? 0xFFFFFF : 0xCCCCCC));
            String artist = fontRendererObj.trimStringToWidth(m.getArtistsName(), 100);
            fontRendererObj.drawString(artist, contentX + contentW - fontRendererObj.getStringWidth(artist) - 40, y + 4, 0x777777);
            fontRendererObj.drawString(m.getDurationString(), contentX + contentW - 36, y + 4, 0x555555);
        }

        if (filteredSongs.size() > visibleSongs) {
            drawScrollbar(contentX + contentW - 4, listStartY, listHeight,
                    songScrollOffset, filteredSongs.size(), visibleSongs, 1, mouseX, mouseY);
        }

        // --- Search box (drawn on top so songs don't cover it) ---
        if (hasSearchBar) {
            drawRect(contentX + 4, searchY, contentX + 4 + searchBoxW, searchY + searchH, 0xFF_2A2A2A);
            if (searchFocused) {
                drawRect(contentX + 4, searchY - 1, contentX + 4 + searchBoxW, searchY + searchH + 1, 0xFF_55AA55);
            }
            int textColor = searchQuery.isEmpty() ? 0x666666 : 0xFFFFFF;
            fontRendererObj.drawString(searchQuery, contentX + 10, searchY + 5, textColor);
            if (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0) {
                int cursorX = contentX + 10 + fontRendererObj.getStringWidth(searchQuery);
                fontRendererObj.drawString("_", cursorX, searchY + 4, 0x55FF55);
            }
        }
    }

    // --- Bottom Bar ---

    private void renderBottomBar(int mouseX, int mouseY) {
        drawRect(panelX + 1, barY, panelX + panelW - 1, panelY + panelH - 1, 0xFF_2A2A2A);

        int avatarSize = barH - 8;
        int avatarX = panelX + 6;
        int avatarY = barY + 4;

        if (Config.LOGGED_IN && player.profile != null) {
            // Download avatar if not yet done
            if (avatarTexture == null && pendingAvatarImage == null && player.profile.avatarUrl != null) {
                new Thread(() -> {
                    try {
                        URL url = new URL(player.profile.avatarUrl);
                        URLConnection conn = url.openConnection();
                        conn.setConnectTimeout(5000); conn.setReadTimeout(5000);
                        conn.setRequestProperty("User-Agent", "CloudMusic-Mod/1.0");
                        InputStream is = conn.getInputStream();
                        pendingAvatarImage = ImageIO.read(is);
                        is.close();
                    } catch (IOException ignored) {}
                }, "NCM-Avatar-DL").start();
            }

            // Create avatar texture on main thread
            if (pendingAvatarImage != null) {
                avatarTexture = new DynamicTexture(pendingAvatarImage);
                pendingAvatarImage = null;
            }

            // Render avatar
            if (avatarTexture != null) {
                GlStateManager.bindTexture(avatarTexture.getGlTextureId());
                GlStateManager.color(1, 1, 1, 1);
                drawModalRectWithCustomSizedTexture(avatarX, avatarY, 0, 0,
                        avatarSize, avatarSize, avatarSize, avatarSize);
            } else {
                // Placeholder: colored circle with initial
                drawRect(avatarX, avatarY, avatarX + avatarSize, avatarY + avatarSize, 0xFF_55AA55);
                String initial = player.profile.name.substring(0, 1);
                fontRendererObj.drawString(initial, avatarX + avatarSize / 2 - 4, avatarY + 5, 0xFFFFFF);
            }

            // Username next to avatar
            int nameX = avatarX + avatarSize + 6;
            fontRendererObj.drawString(player.profile.name, nameX, barY + 6, 0x55FF55);
            String subText = player.playLists.size() + " 个歌单";
            fontRendererObj.drawString(subText, nameX, barY + 16, 0x6B6B6B);

        } else if (player.loading) {
            fontRendererObj.drawString("☁ " + player.statusMessage, panelX + 6, barY + 7, 0xFFAA00);
        } else if (loginActive) {
            fontRendererObj.drawString("请扫码登录", panelX + 6, barY + 7, 0x55FFFF);
        } else {
            fontRendererObj.drawString("未登录", panelX + 6, barY + 7, 0x6B6B6B);
        }

        // --- Playback controls (centered area) ---
        if (Config.LOGGED_IN && !player.currentSongs.isEmpty()) {
            int ctrlX = panelX + panelW / 3; // start of control area
            int ctrlY = barY + 6;

            // << Prev
            boolean prevHov = mouseX >= ctrlX - 2 && mouseX <= ctrlX + 14 && mouseY >= barY && mouseY <= barY + barH;
            fontRendererObj.drawString("<<", ctrlX, ctrlY, prevHov ? 0xFFFFFF : 0x888888);
            ctrlX += 16;

            // Play/Pause
            boolean playHov = mouseX >= ctrlX - 2 && mouseX <= ctrlX + 12 && mouseY >= barY && mouseY <= barY + barH;
            String icon = player.audioPlayer.isPlaying() ? "||" : ">";
            fontRendererObj.drawString(icon, ctrlX, ctrlY, playHov ? 0x55FF55 : 0xAAAAAA);
            ctrlX += 16;

            // >> Next
            boolean nextHov = mouseX >= ctrlX - 2 && mouseX <= ctrlX + 14 && mouseY >= barY && mouseY <= barY + barH;
            fontRendererObj.drawString(">>", ctrlX, ctrlY, nextHov ? 0xFFFFFF : 0x888888);
            ctrlX += 18;

            // Play mode button
            boolean modeHov = mouseX >= ctrlX - 2 && mouseX <= ctrlX + 10 && mouseY >= barY && mouseY <= barY + barH;
            int modeColor = player.audioPlayer.playMode != 1 ? 0x55FF55 : (modeHov ? 0xAAAAAA : 0x555555);
            fontRendererObj.drawString(player.getPlayModeIcon(), ctrlX, ctrlY + 1, modeColor);
            ctrlX += 16;

            // Song name (top row) — auto-scroll if too long while playing
            if (player.currentlyPlaying != null) {
                int maxW = panelW - ctrlX - 120;
                String info = player.currentlyPlaying.name + " - " + player.currentlyPlaying.getArtistsName();
                int fullWidth = fontRendererObj.getStringWidth(info);

                if (fullWidth > maxW && player.audioPlayer.isPlaying()) {
                    // Auto-scroll: pause → scroll → pause → loop
                    int overflow = fullWidth - maxW + 20; // extra margin so end is readable
                    int pause = 50;    // ticks paused at start/end (~2.5s at 20tps)
                    int scroll = 120;  // ticks for the scroll phase
                    int total = pause + scroll + pause;
                    int phase = songNameScrollTicks % total;

                    int textOffset;
                    if (phase < pause) {
                        textOffset = 0;               // pause at start
                    } else if (phase < pause + scroll) {
                        textOffset = overflow * (phase - pause) / scroll; // scroll left
                    } else {
                        textOffset = overflow;         // pause at end
                    }

                    scissorOn(ctrlX, ctrlY, maxW, 12);
                    fontRendererObj.drawString(info, ctrlX - textOffset, ctrlY, 0xCCCCCC);
                    scissorOff();
                } else {
                    fontRendererObj.drawString(fontRendererObj.trimStringToWidth(info, maxW), ctrlX, ctrlY, 0xCCCCCC);
                }
            }

            // Progress bar (bottom row of bar, only when song loaded)
            if (player.currentlyPlaying != null) {
                int progY = barY + barH - 14 + (int)(3 * Config.guiScale);
                int progLeft = panelX + panelW / 3;
                int progW = 180;
                int progRight = progLeft + progW;

                float cur = player.audioPlayer.getCurrentTimeMillis();
                float tot = player.audioPlayer.getTotalTimeMillis();
                float pct = tot > 0 ? Math.min(1, Math.max(0, cur / tot)) : 0;

                drawRect(progLeft, progY, progRight, progY + 3, 0x44_FFFFFF);
                int fillW = (int)(progW * pct);
                boolean hoverProg = mouseX >= progLeft && mouseX <= progRight && mouseY >= progY - 2 && mouseY <= progY + 5;
                int fillColor = (hoverProg || draggingProgress) ? 0xFF_55AA55 : 0xCC_55AA55;
                drawRect(progLeft, progY, progLeft + fillW, progY + 3, fillColor);

                String curStr = formatTime(cur);
                String totStr = formatTime(tot);
                fontRendererObj.drawString(curStr, progLeft + 2, progY - 8, 0x888888);
                fontRendererObj.drawString(totStr, progRight - fontRendererObj.getStringWidth(totStr), progY - 8, 0x888888);
            }
        }

        // --- Volume slider (far right, vertical) ---
        if (Config.LOGGED_IN && !player.currentSongs.isEmpty()) {
            int trackX = panelX + panelW - 30;
            int trackTop = barY + 4;
            int trackH = barH - 8;

            // Track background
            boolean hoverTrack = mouseX >= trackX - 2 && mouseX <= trackX + 5 && mouseY >= trackTop && mouseY <= trackTop + trackH;
            drawRect(trackX, trackTop, trackX + 2, trackTop + trackH, hoverTrack || draggingVolume ? 0x44_FFFFFF : 0x22_FFFFFF);

            // Filled portion (from bottom up)
            int fillH = (int)(trackH * player.volume);
            int fillY = trackTop + trackH - fillH;
            int fillColor = (draggingVolume || hoverTrack) ? 0xFF_55AA55 : 0x88_55AA55;
            drawRect(trackX, fillY, trackX + 2, trackTop + trackH, fillColor);

            // Volume % text
            String volText = (int)(player.volume * 100) + "%";
            fontRendererObj.drawString(volText, trackX - fontRendererObj.getStringWidth(volText) - 4, barY + 7, hoverTrack ? 0x55FF55 : 0x888888);
        }
    }

    // --- Scrollbar ---

    private void drawScrollbar(int x, int y, int height, int offset, int total, int visible, int target,
                               int mouseX, int mouseY) {
        float ratio = (float) visible / total;
        int thumbH = Math.max(8, (int) (height * ratio));
        int trackH = height - thumbH;
        float pos = total > visible ? (float) offset / (total - visible) : 0;
        int thumbY = y + (int) (pos * trackH);
        boolean hovering = mouseX >= x - 2 && mouseX <= x + 4 && mouseY >= y && mouseY <= y + height;
        drawRect(x, y, x + 2, y + height, hovering ? 0x44_FFFFFF : 0x22_FFFFFF);
        boolean dragging = draggingScrollbar && dragTarget == target;
        int thumbColor = dragging ? 0xFF_CCCCCC : (hovering ? 0xCC_AAAAAA : 0x88_888888);
        drawRect(x, thumbY, x + 2, thumbY + thumbH, thumbColor);

        // Store both scrollbars' layout for drag detection
        if (target == 0) {
            _sbX0 = x; _sbY0 = y; _sbH0 = height; _sbThumbY0 = thumbY; _sbThumbH0 = thumbH;
            _sbTotal0 = total; _sbVisible0 = visible;
        } else if (target == 1) {
            _sbX1 = x; _sbY1 = y; _sbH1 = height; _sbThumbY1 = thumbY; _sbThumbH1 = thumbH;
            _sbTotal1 = total; _sbVisible1 = visible;
        } else {
            _sbX2 = x; _sbY2 = y; _sbH2 = height; _sbThumbY2 = thumbY; _sbThumbH2 = thumbH;
            _sbTotal2 = total; _sbVisible2 = visible;
        }
    }
    private int _sbX0, _sbY0, _sbH0, _sbThumbY0, _sbThumbH0, _sbTotal0, _sbVisible0;
    private int _sbX1, _sbY1, _sbH1, _sbThumbY1, _sbThumbH1, _sbTotal1, _sbVisible1;
    private int _sbX2, _sbY2, _sbH2, _sbThumbY2, _sbThumbH2, _sbTotal2, _sbVisible2;

    // ====================== Input ======================

    /** Scale raw mouse coords back to layout space */
    private int scaleMouseX(int raw) {
        float s = Config.guiScale;
        return (int) ((raw - width * (1 - s) / 2f) / s);
    }
    private int scaleMouseY(int raw) {
        float s = Config.guiScale;
        return (int) ((raw - height * (1 - s) / 2f) / s);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        mouseX = scaleMouseX(mouseX);
        mouseY = scaleMouseY(mouseY);

        // If context menu is open, check its hit area
        if (contextMenuOpen) {
            contextMenuOpen = false;
            int mw = 80, mh = 16;
            if (mouseX >= contextMenuX && mouseX <= contextMenuX + mw
                    && mouseY >= contextMenuY && mouseY <= contextMenuY + mh) {
                Config.logout();
                player.profile = null;
                player.playLists.clear();
                player.selectedPlaylist = null;
                player.currentSongs.clear();
                playlistScrollOffset = 0;
                songScrollOffset = 0;
                startEmbeddedLogin();
                return;
            }
            return;
        }

        // Song context menu (reload)
        if (songCtxOpen) {
            songCtxOpen = false;
            int mw = 80, mh = 16;
            if (mouseX >= songCtxX && mouseX <= songCtxX + mw
                    && mouseY >= songCtxY && mouseY <= songCtxY + mh && songCtxTarget != null) {
                reloadSong(songCtxTarget);
                return;
            }
            return;
        }

        // Right-click on bottom bar user area → show context menu
        if (mouseButton == 1 && player.profile != null && !loginActive) {
            int avatarSize = barH - 8;
            int avatarX = panelX + 6;
            int nameX = avatarX + avatarSize + 6;
            int nameW = fontRendererObj.getStringWidth(player.profile.name);
            if (mouseX >= avatarX && mouseX <= nameX + nameW && mouseY >= barY && mouseY <= barY + barH) {
                contextMenuOpen = true;
                contextMenuX = mouseX;
                contextMenuY = mouseY;
                return;
            }
            // Right-click song in content → reload menu
            if (mouseX >= contentX && mouseX <= contentX + contentW && mouseY < barY
                    && !player.currentSongs.isEmpty()) {
                Music target = findSongAt(mouseX, mouseY);
                if (target != null) {
                    songCtxOpen = true; songCtxX = mouseX; songCtxY = mouseY;
                    songCtxTarget = target;
                    return;
                }
            }
        }

        if (mouseButton != 0) return;

        // Login overlay clicks (MUST come before the loginActive guard below)
        if (loginActive) {
            int cx = panelX + panelW / 2, cy = panelY + panelH / 2;

            int qrSize = Math.min(panelW, panelH) / 4;
            if (qrSize < 80) qrSize = 80;
            if (qrSize > 160) qrSize = 160;

            int btnH = 22, pad = 12, gap = 10;
            int overlayH = pad + qrSize + gap + btnH + pad;
            int btnW = qrSize, btnX = cx - btnW / 2;
            int btnY = cy + overlayH / 2 - pad - btnH;

            if (mouseX >= btnX && mouseX <= btnX + btnW && mouseY >= btnY && mouseY <= btnY + btnH) {
                submitToken(); return;
            }
            return; // Block all other clicks during login
        }

        // Progress bar click → seek (below play button)
        if (!player.currentSongs.isEmpty() && player.currentlyPlaying != null) {
            int progY = barY + barH - 14 + (int)(3 * Config.guiScale);
            int progLeft = panelX + panelW / 3;
            int progRight = progLeft + 180;
            if (mouseY >= progY - 2 && mouseY <= progY + 10 && mouseX >= progLeft && mouseX <= progRight) {
                float pct = (float)(mouseX - progLeft) / (progRight - progLeft);
                player.seekTo(pct);
                draggingProgress = true;
                return;
            }
        }

        // Search box click → toggle focus
        if (mouseX >= contentX + 4 && mouseX <= contentX + contentW - 4 && mouseY >= panelY + 4 && mouseY <= panelY + 24) {
            searchFocused = !searchFocused;
            if (!searchFocused) { searchQuery = ""; }
            return;
        }
        // Click elsewhere → unfocus search
        searchFocused = false;

        // Click on scrollbar thumb or track → start drag
        if (hitScrollbar(mouseX, mouseY, 0)) { draggingScrollbar = true; dragTarget = 0; dragStartY = mouseY; dragStartOffset = playlistScrollOffset; return; }
        if (hitScrollbar(mouseX, mouseY, 1)) { draggingScrollbar = true; dragTarget = 1; dragStartY = mouseY; dragStartOffset = songScrollOffset; return; }
        if (hitScrollbar(mouseX, mouseY, 2)) { draggingScrollbar = true; dragTarget = 2; dragStartY = mouseY; dragStartOffset = homeScrollOffset; return; }

        if (mouseX >= panelX + 1 && mouseX <= panelX + sidebarW - 1 && mouseY < barY) {
            int topPad = 4, headerH = 20, itemH = 28, innerGap = 2;
            int cursor = panelY + 4;

            // Replicate the same flat list as renderSidebar
            List<PlayList> liked_entry = null;
            List<PlayList> myList = new ArrayList<>();
            List<PlayList> collectedList = new ArrayList<>();
            for (PlayList pl : player.playLists) {
                if ("我喜欢的音乐".equals(pl.name)) liked_entry = Collections.singletonList(pl);
                else if (pl.subscribed) collectedList.add(pl);
                else myList.add(pl);
            }
            List<Object> entries = new ArrayList<>();
            entries.add("每日推荐");
            if (liked_entry != null) entries.addAll(liked_entry);
            if (!myList.isEmpty()) { entries.add("我的歌单"); entries.addAll(myList); }
            if (!collectedList.isEmpty()) { entries.add("收藏歌单"); entries.addAll(collectedList); }

            for (Object e : entries) {
                if (e instanceof String) cursor += topPad;
                int y = cursor - playlistScrollOffset;
                int h = (e instanceof String) ? headerH : itemH;
                cursor += (e instanceof String) ? headerH + innerGap : itemH;

                if (e instanceof PlayList && mouseY >= y && mouseY < y + h) {
                    player.loadPlaylistSongs((PlayList) e);
                    homeActive = false;
                    songScrollOffset = 0;
                    searchQuery = "";
                    searchFocused = false;
                    return;
                }
                if (e instanceof String && ((String) e).startsWith("每日推荐") && mouseY >= y && mouseY < y + h) {
                    homeActive = true;
                    songScrollOffset = 0;
                    searchQuery = "";
                    searchFocused = false;
                    return;
                }
            }
        }

        // Bottom bar controls — must be checked BEFORE content area
        if (mouseY >= barY && Config.LOGGED_IN && !player.currentSongs.isEmpty()) {
            int ctrlX = panelX + panelW / 3;
            // << Prev
            if (mouseX >= ctrlX - 2 && mouseX <= ctrlX + 14) { player.prevSong(); return; }
            ctrlX += 16;
            // Play/Pause (circular, r=9)
            if (mouseX >= ctrlX - 3 && mouseX <= ctrlX + 13) { player.togglePlayPause(); return; }
            ctrlX += 16;
            // >> Next
            if (mouseX >= ctrlX - 2 && mouseX <= ctrlX + 14) { player.nextSong(); return; }
            ctrlX += 18;
            // Play mode cycle
            if (mouseX >= ctrlX - 2 && mouseX <= ctrlX + 10) { player.cyclePlayMode(); return; }

            // Volume slider — start drag or click to jump
            int trackX = panelX + panelW - 30;
            int trackTop = barY + 4;
            int trackH = barH - 8;
            if (mouseX >= trackX - 4 && mouseX <= trackX + 6 && mouseY >= trackTop && mouseY <= trackTop + trackH) {
                draggingVolume = true;
                float vol = 1.0f - (float)(mouseY - trackTop) / trackH;
                player.setVolume(vol);
                return;
            }
        }

        // Home page: click song/playlist card
        if (homeActive && mouseX >= contentX && mouseX <= contentX + contentW && mouseY < barY) {
            int pad = 14, gap = 10;
            int cardW = ((contentW - pad * 2) - gap * 2) / 3;
            int cardH = cardW + 20;
            // Check daily songs
            if (homeSongs != null) {
                int cx = contentX + pad;
                int cy = panelY + pad + 18 - homeScrollOffset;
                for (Music song : homeSongs) {
                    if (cx + cardW > contentX + contentW - pad) { cx = contentX + pad; cy += cardH + gap; }
                    if (mouseX >= cx && mouseX <= cx + cardW && mouseY >= cy && mouseY <= cy + cardH) {
                        // Heart area (top-right corner)
                        int heartX = cx + 4, heartY = cy + 4, heartW = 20, heartH = 20;
                        if (mouseX >= heartX && mouseX <= heartX + heartW && mouseY >= heartY && mouseY <= heartY + heartH) {
                            boolean liked = !player.likedSongIds.contains(song.id);
                            if (liked) player.likedSongIds.add(song.id);
                            else player.likedSongIds.remove(song.id);
                            CloudMusicAPI.likeSong(song.id, liked);
                            return;
                        }
                        player.currentSongs = homeSongs;
                        player.playSong(homeSongs.indexOf(song));
                        return;
                    }
                    cx += cardW + gap;
                }
            }
        }

        // Content area: click song to play (skip if home is active)
        if (!homeActive && mouseX >= contentX && mouseX <= contentX + contentW && mouseY < barY && !player.currentSongs.isEmpty()) {
            List<Music> filter;
            if (!searchQuery.isEmpty()) {
                String q = searchQuery.toLowerCase();
                filter = new ArrayList<>();
                List<Music> snapshot = new ArrayList<>(player.currentSongs);
                for (Music m : snapshot) {
                    if (m.name.toLowerCase().contains(q) || m.getArtistsName().toLowerCase().contains(q))
                        filter.add(m);
                }
            } else {
                filter = player.currentSongs;
            }
            int searchH = 20;
            int searchY = panelY + 4;
            boolean hasSearchBar = !player.currentSongs.isEmpty();
            int listStartY = searchY + (hasSearchBar ? searchH + 6 : 0);
            for (int i = 0; i < filter.size(); i++) {
                int y = listStartY + i * 20 - songScrollOffset * 20;
                if (mouseY >= y && mouseY < y + 20) {
                    Music song = filter.get(i);
                    int origIdx = player.currentSongs.indexOf(song);
                    if (origIdx >= 0) player.playSong(origIdx);
                    return;
                }
            }
        }

        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    /** Find which song the mouse is over in the content area. */
    /** Delete cached file and re-download + replay the given song. */
    private void reloadSong(Music song) {
        if (song == null) return;
        // Delete cached audio files for this song
        for (String ext : new String[]{"mp3", "flac", "MP3", "FLAC"}) {
            new File("MusicCache", song.id + "." + ext).delete();
        }
        // Find and replay
        int idx = player.currentSongs.indexOf(song);
        if (idx >= 0) player.playSong(idx);
    }

    private Music findSongAt(int mx, int my) {
        if (player.currentSongs.isEmpty()) return null;
        int searchH = 20, searchY = panelY + 4;
        boolean hasSearchBar = !player.currentSongs.isEmpty();
        int listStartY = searchY + (hasSearchBar ? searchH + 6 : 0);
        List<Music> filter = new ArrayList<>(player.currentSongs);
        if (!searchQuery.isEmpty()) {
            String q = searchQuery.toLowerCase();
            filter.removeIf(m -> !m.name.toLowerCase().contains(q)
                    && !m.getArtistsName().toLowerCase().contains(q));
        }
        for (int i = 0; i < filter.size(); i++) {
            int y = listStartY + i * 20 - songScrollOffset * 20;
            if (my >= y && my < y + 20) return filter.get(i);
        }
        return null;
    }

    private boolean hitScrollbar(int mx, int my, int target) {
        int x, y, h;
        if (target == 0)      { x = _sbX0; y = _sbY0; h = _sbH0; }
        else if (target == 1) { x = _sbX1; y = _sbY1; h = _sbH1; }
        else                  { x = _sbX2; y = _sbY2; h = _sbH2; }
        return mx >= x && mx <= x + 4 && my >= y && my <= y + h;
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        mouseX = scaleMouseX(mouseX);
        mouseY = scaleMouseY(mouseY);

        if (draggingProgress) {
            int progLeft = panelX + panelW / 3;
            int progRight = progLeft + 180;
            float pct = (float)(mouseX - progLeft) / (progRight - progLeft);
            player.seekTo(pct);
            return;
        }

        if (draggingVolume) {
            int trackTop = barY + 4;
            int trackH = barH - 8;
            float vol = 1.0f - (float)(mouseY - trackTop) / trackH;
            player.setVolume(vol);
            return;
        }

        if (!draggingScrollbar) return;
        int sbY, sbH, sbTh, total, vis;
        if (dragTarget == 0) {
            sbY = _sbY0; sbH = _sbH0; sbTh = _sbThumbH0; total = _sbTotal0; vis = _sbVisible0;
        } else if (dragTarget == 1) {
            sbY = _sbY1; sbH = _sbH1; sbTh = _sbThumbH1; total = _sbTotal1; vis = _sbVisible1;
        } else {
            sbY = _sbY2; sbH = _sbH2; sbTh = _sbThumbH2; total = _sbTotal2; vis = _sbVisible2;
        }
        if (total <= vis) return;

        int trackH = sbH - sbTh;
        float dy = mouseY - dragStartY;
        float offsetPerPixel = (float)(total - vis) / trackH;
        int newOffset = dragStartOffset + (int)(dy * offsetPerPixel);
        if (newOffset < 0) newOffset = 0;
        if (newOffset > total - vis) newOffset = total - vis;

        if (dragTarget == 0) playlistScrollOffset = newOffset;
        else if (dragTarget == 1) songScrollOffset = newOffset;
        else homeScrollOffset = newOffset;
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        draggingScrollbar = false;
        draggingVolume = false;
        draggingProgress = false;
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int dWheel = Mouse.getDWheel();
        if (dWheel == 0) return;
        int rawX = Mouse.getEventX() * this.width / this.mc.displayWidth;
        int rawY = this.height - Mouse.getEventY() * this.height / this.mc.displayHeight - 1;
        int mouseX = scaleMouseX(rawX);
        int mouseY = scaleMouseY(rawY);
        if (mouseX <= panelX + sidebarW) playlistScrollOffset -= Integer.signum(dWheel) * 20;
        else if (homeActive) homeScrollOffset -= Integer.signum(dWheel) * 20;
        else songScrollOffset -= Integer.signum(dWheel) * 6;
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (searchFocused) { searchFocused = false; searchQuery = ""; return; }
            closing = true; return;
        }
        if (searchFocused) return; // handled by inputfix polling
        super.keyTyped(typedChar, keyCode);
    }

    private void submitToken() {
        loginStatusText = "正在从剪贴板读取...";
        new Thread(() -> {
            try {
                String clip = (String) java.awt.Toolkit.getDefaultToolkit()
                        .getSystemClipboard().getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                if (clip == null || clip.trim().isEmpty()) {
                    loginStatusText = "剪贴板为空，请先复制 MUSIC_U";
                    return;
                }
                String musicU = clip.trim();
                loginStatusText = "正在验证...";
                Config.COOKIE = "MUSIC_U=" + musicU + "; __csrf=a";
                Config.LOGGED_IN = true;
                player.profile = CloudMusicAPI.loginStatus();
                if (player.profile != null) {
                    Config.saveCookie();
                    loginActive = false;
                    player.loadUserData();
                } else {
                    Config.COOKIE = "";
                    Config.LOGGED_IN = false;
                    loginStatusText = "Token 无效，请检查剪贴板内容";
                }
            } catch (Exception e) {
                loginStatusText = "读取剪贴板失败";
            }
        }, "Token-Login").start();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    private static String formatTime(float millis) {
        int sec = (int)(millis / 1000);
        return String.format("%d:%02d", sec / 60, sec % 60);
    }

    /** Cheap filled circle using stacked rects. */
    private void drawCircle(int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int dx = (int) Math.sqrt(r * r - dy * dy);
            if (dx > 0) drawRect(cx - dx, cy + dy, cx + dx, cy + dy + 1, color);
        }
    }
}
