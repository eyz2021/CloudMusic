package com.cloudmusic.mod;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.Mod.EventHandler;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

@Mod(modid = CloudMusic.MODID, version = CloudMusic.VERSION,
     guiFactory = "com.cloudmusic.mod.gui.ModGuiFactory")
public class CloudMusic {

    public static final String MODID = "cn.eyz2021.cloudmusic";
    public static final String VERSION = "1.0";

    @SidedProxy(
            clientSide = "com.cloudmusic.mod.ClientProxy",
            serverSide = "com.cloudmusic.mod.CommonProxy"
    )
    public static CommonProxy proxy;

    @EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        proxy.preInit(event);
    }

    @EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init(event);
    }
}
