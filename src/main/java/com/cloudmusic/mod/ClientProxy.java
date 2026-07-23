package com.cloudmusic.mod;

import com.cloudmusic.mod.gui.GuiNCM;
import com.cloudmusic.mod.gui.GuiOverlayEditor;
import com.cloudmusic.mod.ncm.NCMPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

/**
 * Client-side proxy — HUD overlay, keybindings, and screen management.
 */
public class ClientProxy extends CommonProxy {

    // Keybindings
    private static final KeyBinding KEY_OPEN_NCM = new KeyBinding(
            "key.cloudmusic.open", Keyboard.KEY_N, "key.categories.cloudmusic");
    private static final KeyBinding KEY_EDIT_OVERLAY = new KeyBinding(
            "key.cloudmusic.editOverlay", Keyboard.KEY_RCONTROL, "key.categories.cloudmusic");

    // Overlay edit mode — toggled by RCtrl
    public static boolean editOverlayMode;

    private final MusicInfoOverlay musicInfoOverlay = new MusicInfoOverlay();
    private final LyricsWidget lyricsWidget = new LyricsWidget();
    private final MusicToast musicToast = new MusicToast();

    @Override
    public void preInit(FMLPreInitializationEvent event) {
        super.preInit(event);
    }

    @Override
    public void init(FMLInitializationEvent event) {
        super.init(event);
        ClientRegistry.registerKeyBinding(KEY_OPEN_NCM);
        ClientRegistry.registerKeyBinding(KEY_EDIT_OVERLAY);
        MinecraftForge.EVENT_BUS.register(this);
    }

    // ---- HUD Render ----

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.gameSettings.showDebugInfo) return;

        int sw = event.resolution.getScaledWidth();
        int sh = event.resolution.getScaledHeight();

        musicInfoOverlay.render(sw, sh);
        lyricsWidget.render(sw, sh);
        musicToast.render(sw, sh);
    }

    // ---- Tick ----

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;

        Minecraft mc = Minecraft.getMinecraft();

        // Auto-advance for sequential play mode
        NCMPlayer.getInstance().checkAutoNext();

        // Open main NCM screen (login embedded)
        if (KEY_OPEN_NCM.isPressed() && mc.currentScreen == null) {
            mc.displayGuiScreen(new GuiNCM());
        }

        // Toggle overlay edit mode
        if (KEY_EDIT_OVERLAY.isPressed()) {
            if (editOverlayMode) {
                editOverlayMode = false;
            } else if (mc.currentScreen == null) {
                editOverlayMode = true;
                mc.displayGuiScreen(new GuiOverlayEditor(musicInfoOverlay));
            }
        }
    }

    // ---- Music toast access ----

    public void showToast(String songInfo) {
        musicToast.push(songInfo);
    }
}
