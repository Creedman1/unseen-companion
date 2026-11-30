package com.unseencompanion;

import com.mojang.logging.LogUtils;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import org.slf4j.Logger;

@Mod(UnseenCompanion.MOD_ID)
public final class UnseenCompanion {
    public static final String MOD_ID = "unseencompanion";
    public static final Logger LOGGER = LogUtils.getLogger();

    public UnseenCompanion() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, CompanionConfig.SPEC);
        MinecraftForge.EVENT_BUS.register(new CompanionEvents());
    }
}
