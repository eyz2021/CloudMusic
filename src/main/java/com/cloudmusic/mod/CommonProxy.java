package com.cloudmusic.mod;

import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

/**
 * Server-side proxy — does nothing for now.
 */
public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {
        Config.initConfig(event);
        Config.loadCookie();
    }

    public void init(FMLInitializationEvent event) {
    }
}
