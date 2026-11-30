package com.unseencompanion;

import com.google.gson.JsonArray;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runtime brain for one running (integrated) server: queues turns to the AI worker thread,
 * delivers replies, and drives proactive behaviour from the server tick.
 */
public final class CompanionManager {
    @Nullable private static volatile CompanionManager instance;

    public final MinecraftServer server;
    private final ExecutorService worker;
    private final OpenAIClient client = new OpenAIClient();
    private final AtomicInteger pending = new AtomicInteger();
    private final Random random = new Random();
    private final Set<UUID> greeted = new HashSet<>();
    private volatile boolean stopped = false;
    private long nextProactiveTick = -1;
    private long lastStructureCommentTick = -100000;
    private long lastErrorShownMs = 0;

    private CompanionManager(MinecraftServer server) {
        this.server = server;
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "UnseenCompanion-AI");
            t.setDaemon(true);
            return t;
        });
    }

    public static void start(MinecraftServer server) {
        stop();
        instance = new CompanionManager(server);
        CompanionData d = instance.data();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Active for this world: companion '{}', model={}, reasoning={}, apiKey={}",
                d.name, CompanionConfig.MODEL.get(), CompanionConfig.REASONING_EFFORT.get(),
                CompanionConfig.apiKey().isEmpty() ? "MISSING" : "set");
    }

    public static void stop() {
        CompanionManager m = instance;
        instance = null;
        if (m != null) {
            m.stopped = true;
            m.worker.shutdownNow();
        }
    }

    @Nullable
    public static CompanionManager get() {
        return instance;
    }

    public CompanionData data() {
        return CompanionData.get(server);
    }

    // ================================================================= output

    public void broadcast(Component c) {
        server.getPlayerList().broadcastSystemMessage(c, false);
    }

    private Component speech(CompanionData d, String text) {
        MutableComponent c = Component.literal("<" + d.name + "> ")
                .withStyle(d.neutralMode ? ChatFormatting.GRAY : ChatFormatting.LIGHT_PURPLE);
        c.append(Component.literal(text).withStyle(d.neutralMode ? ChatFormatting.WHITE : ChatFormatting.WHITE));
        return c;
    }

    static String clean(String text) {
        String t = text.replace("§", "").replace("**", "").replace("__", "").replace("`", "");
        t = t.replaceAll("(?m)^\\s*#+\\s*", "").replaceAll("(?m)^\\s*[-*]\\s+", "• ").trim();
        if (t.length() > 2000) t = t.substring(0, 2000) + "…";
        return t;
    }

    private void showError(@Nullable ServerPlayer p, String msg) {
        long now = System.currentTimeMillis();
        if (p == null || now - lastErrorShownMs < 20000) return;
        lastErrorShownMs = now;
        p.sendSystemMessage(Component.literal("[Unseen Companion] " + msg).withStyle(ChatFormatting.RED));
    }

    // ================================================================= turns

    /**
     * Sends a turn to the model. Must be called on the server thread.
     * @param text         the player's words, or an [EVENT] description
     * @param skipIfBusy   ambient chatter (check-ins, structure comments) is dropped while a reply is in flight;
     *                     chat, deaths and offer reactions are queued instead
     * @param allowSilence the reply "[silence]" is swallowed
     */
    public void submit(ServerPlayer player, String text, boolean skipIfBusy, boolean allowSilence) {
        if (stopped) return;
        if (CompanionConfig.apiKey().isEmpty()) {
            if (!text.startsWith("[EVENT]")) showError(player, "No OpenAI API key set. Put it in config/unseencompanion-common.toml (api.apiKey) and rejoin the world.");
            return;
        }
        if (skipIfBusy && pending.get() > 0) return;
        CompanionData d = data();
        String instructions = Prompts.instructions(this, player, d);
        JsonArray input = Prompts.history(d);
        input.add(Prompts.message("user", text));
        d.addHistory("user", text);
        JsonArray tools = CompanionTools.definitions();
        CompanionTools exec = new CompanionTools(this, player.getUUID());
        UUID uuid = player.getUUID();

        pending.incrementAndGet();
        try {
            worker.submit(() -> {
                try {
                    OpenAIClient.Result r = client.run(instructions, input, tools, (name, args) -> onServer(() -> exec.execute(name, args)));
                    server.execute(() -> deliver(uuid, r, exec, allowSilence));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } catch (OpenAIClient.ApiException e) {
                    UnseenCompanion.LOGGER.warn("[UnseenCompanion] API error: {}", e.getMessage());
                    String hint = e.status == 401 ? " Check api.apiKey in config/unseencompanion-common.toml."
                            : e.status == 404 ? " Check that api.model (" + CompanionConfig.MODEL.get() + ") exists for your account."
                            : e.status == 429 ? " Rate limited or out of credits." : "";
                    if (!stopped) server.execute(() -> showError(server.getPlayerList().getPlayer(uuid), "Couldn't reach the companion: " + e.getMessage() + hint));
                } catch (Throwable t) {
                    UnseenCompanion.LOGGER.error("[UnseenCompanion] Turn failed", t);
                    if (!stopped) server.execute(() -> showError(server.getPlayerList().getPlayer(uuid), "Something went wrong: " + t.getMessage() + " (see logs/latest.log)"));
                } finally {
                    pending.decrementAndGet();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            pending.decrementAndGet();
        }
    }

    /** Runs a tool on the server thread and waits for it (called from the AI worker). */
    private String onServer(java.util.function.Supplier<String> task) throws Exception {
        if (stopped) return "Error: the world is closing.";
        CompletableFuture<String> f = server.submit(task);
        return f.get(30, TimeUnit.SECONDS);
    }

    private void deliver(UUID uuid, OpenAIClient.Result r, CompanionTools exec, boolean allowSilence) {
        if (stopped) return;
        CompanionData d = data();
        String text = clean(r.text());
        boolean silent = text.isEmpty() || text.toLowerCase(Locale.ROOT).replace(".", "").trim().equals("[silence]");
        if (silent) {
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Companion stayed silent");
        } else {
            d.addHistory("assistant", text);
            broadcast(speech(d, text));
        }
        if (exec.offerChanged) Offers.announce(this, d);
    }

    // ================================================================= event hooks (server thread)

    public void onChat(ServerPlayer player, String message) {
        String msg = message.trim();
        if (msg.isEmpty()) return;
        CompanionData d = data();
        if (CompanionConfig.ADDRESS_MODE.get() == CompanionConfig.AddressMode.NAME_MENTIONED
                && !msg.toLowerCase(Locale.ROOT).contains(d.name.toLowerCase(Locale.ROOT))) return;
        scheduleProactive();
        submit(player, msg, false, false);
    }

    public void onLogin(ServerPlayer player) {
        if (!greeted.add(player.getUUID())) return;
        CompanionData d = data();
        if (CompanionConfig.FAKE_JOIN_MESSAGE.get())
            player.sendSystemMessage(Component.translatable("multiplayer.player.joined", d.name).withStyle(ChatFormatting.YELLOW));
        if (CompanionConfig.apiKey().isEmpty()) {
            player.sendSystemMessage(Component.literal("[Unseen Companion] " + d.name + " is here but mute: set api.apiKey in config/unseencompanion-common.toml, then rejoin.")
                    .withStyle(ChatFormatting.GOLD));
            return;
        }
        scheduleProactive();
        if (!CompanionConfig.GREET_ON_JOIN.get()) return;
        if (!d.introduced) {
            d.introduced = true;
            d.setDirty();
            submit(player, "[EVENT] You have just come into existence in this world, attached to " + player.getGameProfile().getName()
                    + ". Introduce yourself by name in one or two lines, in character. Hint that you can be talked to in chat.", false, false);
        } else {
            submit(player, "[EVENT] " + player.getGameProfile().getName() + " has just entered the world again after being away. Greet them (or don't, if you're sulking).", false, true);
        }
    }

    public void onDeath(ServerPlayer player, DamageSource source) {
        if (!CompanionConfig.REACT_TO_DEATH.get()) return;
        String msg = source.getLocalizedDeathMessage(player).getString();
        submit(player, "[EVENT] The player just died: \"" + msg + "\" at " + Geo.pos(player.blockPosition()) + " in "
                + CompanionTools.dim(player.serverLevel()) + ". React.", false, false);
    }

    public void reactToOffer(ServerPlayer player, @Nullable String event) {
        if (event == null) return;
        if (CompanionConfig.REACT_TO_OFFERS.get()) submit(player, "[EVENT] " + event, false, false);
        else data().addHistory("user", "[EVENT] " + event);
    }

    // ================================================================= ticking

    private void scheduleProactive() {
        int min = CompanionConfig.PROACTIVE_MIN_MINUTES.get();
        int max = Math.max(min, CompanionConfig.PROACTIVE_MAX_MINUTES.get());
        nextProactiveTick = server.getTickCount() + (long) (min + random.nextInt(max - min + 1)) * 1200L;
    }

    public void tick() {
        if (stopped) return;
        int t = server.getTickCount();
        if (t % 20 != 0) return;
        Offers.tickExpiry(this);
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        CompanionData d = data();

        for (ServerPlayer p : players) {
            List<String> fresh = StructureTracker.scan(d, p);
            if (!fresh.isEmpty() && CompanionConfig.PROACTIVE.get() && CompanionConfig.COMMENT_ON_STRUCTURES.get()
                    && !d.neutralMode && t - lastStructureCommentTick > 1200) {
                lastStructureCommentTick = t;
                submit(p, "[EVENT] The player just walked into a structure you hadn't noticed before: " + String.join(", ", fresh)
                        + ". You've recorded it. Comment briefly if it's interesting (a joke, a warning, a demand for loot), or stay silent.", true, true);
            }
        }

        if (!CompanionConfig.PROACTIVE.get() || d.neutralMode || CompanionConfig.apiKey().isEmpty()) return;
        if (nextProactiveTick < 0) scheduleProactive();
        if (t >= nextProactiveTick) {
            scheduleProactive();
            ServerPlayer p = players.get(random.nextInt(players.size()));
            int roll = random.nextInt(100);
            String flavour = roll < 25 ? "Consider demanding an offering (you could propose a one-sided trade, if trades are enabled)."
                    : roll < 55 ? "Consider checking on what the player is up to (use a tool if curious) and commenting."
                    : "Consider bringing up a running joke, a grudge, or something from your notes.";
            submit(p, "[EVENT] A while has passed without you saying anything. You may speak up unprompted. " + flavour
                    + " Keep it short. If you have nothing worth saying, reply [silence].", true, true);
        }
    }
}
