package com.cloudmusic.mod.gui;

import com.cloudmusic.mod.Config;
import com.cloudmusic.mod.CloudMusic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.common.config.ConfigElement;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.fml.client.IModGuiFactory;
import net.minecraftforge.fml.client.config.GuiConfig;
import net.minecraftforge.fml.client.config.IConfigElement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class ModGuiFactory implements IModGuiFactory {

    @Override
    public void initialize(Minecraft minecraftInstance) {}

    @Override
    public Class<? extends GuiScreen> mainConfigGuiClass() {
        return ConfigGui.class;
    }

    @Override
    public Set<RuntimeOptionCategoryElement> runtimeGuiCategories() {
        return Collections.emptySet();
    }

    @Override
    public RuntimeOptionGuiHandler getHandlerFor(RuntimeOptionCategoryElement element) {
        return null;
    }

    public static class ConfigGui extends GuiConfig {
        public ConfigGui(GuiScreen parent) {
            super(parent, getConfigElements(), CloudMusic.MODID, false, false, "CloudMusic Settings");
        }

        private static List<IConfigElement> getConfigElements() {
            List<IConfigElement> list = new ArrayList<>();
            Configuration cfg = Config.getForgeConfig();

            list.add(new ConfigElement(cfg.get("general", "guiScalePercent", 100,
                    "GUI scale in percent (50-200).")));

            list.add(new ConfigElement(cfg.get("general", "showToast", true,
                    "Show toast notification on song change.")));

            list.add(new ConfigElement(cfg.get("general", "lyricsShadow", true,
                    "Draw shadow behind lyrics text.")));

            list.add(new ConfigElement(cfg.get("general", "lyricsBold", true,
                    "Use bold font for desktop lyrics.")));

            list.add(new ConfigElement(cfg.get("general", "lyricsCurrentColor", "55FF55",
                    "Current lyric line color (hex RRGGBB, e.g. 55FF55 for green).")));

            list.add(new ConfigElement(cfg.get("general", "lyricsNextColor", "44FFFFFF",
                    "Next lyric line color (hex AARRGGBB, e.g. 44FFFFFF for white-transparent).")));

            return list;
        }

        @Override
        public void onGuiClosed() {
            Config.saveConfig();
            super.onGuiClosed();
        }
    }
}
