package com.unseencompanion;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

public final class CompanionEvents {
    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent e) {
        if (e.getServer().isDedicatedServer()) {
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Dedicated server detected; the companion only lives in single-player worlds. Staying dormant.");
            return;
        }
        CompanionManager.start(e.getServer());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent e) {
        CompanionManager.stop();
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent e) {
        CompanionCommands.register(e.getDispatcher());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onChat(ServerChatEvent e) {
        CompanionManager m = CompanionManager.get();
        if (m != null && !e.isCanceled()) m.onChat(e.getPlayer(), e.getRawText());
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        CompanionManager m = CompanionManager.get();
        if (m != null && e.getEntity() instanceof ServerPlayer p) m.onLogin(p);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDeath(LivingDeathEvent e) {
        CompanionManager m = CompanionManager.get();
        if (m != null && !e.isCanceled() && e.getEntity() instanceof ServerPlayer p) m.onDeath(p, e.getSource());
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        CompanionManager m = CompanionManager.get();
        if (m != null) m.tick();
    }
}
