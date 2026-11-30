package com.unseencompanion;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Validates and executes saved command plans. Server thread only. */
public final class CommandPlans {
    private CommandPlans() {}

    /** Collects command feedback so it can be logged instead of spamming chat. */
    static final class Capture implements CommandSource {
        final List<String> lines = new ArrayList<>();

        @Override public void sendSystemMessage(Component component) { lines.add(component.getString()); }
        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }
    }

    public record RunResult(int succeeded, int total, List<String> failures) {}

    @Nullable
    static ServerLevel level(MinecraftServer server, String dim) {
        ResourceLocation rl = ResourceLocation.tryParse(dim);
        if (rl == null) return null;
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, rl);
        return server.getLevel(key);
    }

    static CommandSourceStack source(MinecraftServer server, ServerLevel level, Offer o, ServerPlayer player, CommandSource out, String name) {
        return new CommandSourceStack(out, new Vec3(o.x, o.y, o.z), new Vec2(o.xRot, o.yRot), level,
                CompanionConfig.COMMAND_PERMISSION_LEVEL.get(), name, Component.literal(name), server, player);
    }

    /** Returns the blocked root command name used anywhere in the command (including after "execute ... run"), or null. */
    @Nullable
    static String blockedCommand(String cmd) {
        List<? extends String> blocked = CompanionConfig.BLOCKED_COMMANDS.get();
        String[] tokens = cmd.trim().split("\\s+");
        for (int i = 0; i < tokens.length; i++) {
            if (i == 0 || tokens[i - 1].equalsIgnoreCase("run")) {
                String root = tokens[i].toLowerCase(Locale.ROOT);
                if (root.startsWith("/")) root = root.substring(1);
                if (root.startsWith("minecraft:")) root = root.substring("minecraft:".length());
                for (String b : blocked) if (b.equalsIgnoreCase(root)) return root;
            }
        }
        return null;
    }

    public static List<String> validate(MinecraftServer server, Offer o, ServerPlayer player) {
        List<String> problems = new ArrayList<>();
        ServerLevel level = level(server, o.dimension);
        if (level == null) {
            problems.add("Unknown dimension " + o.dimension);
            return problems;
        }
        CommandSourceStack src = source(server, level, o, player, new Capture(), "validator");
        for (int i = 0; i < o.commands.size(); i++) {
            String cmd = o.commands.get(i);
            String blocked = blockedCommand(cmd);
            if (blocked != null) {
                problems.add("#" + (i + 1) + " uses blocked command '" + blocked + "': " + cmd);
                continue;
            }
            ParseResults<CommandSourceStack> parse = server.getCommands().getDispatcher().parse(cmd, src);
            CommandSyntaxException ex = Commands.getParseException(parse);
            if (ex != null) problems.add("#" + (i + 1) + " doesn't parse (" + ex.getMessage() + "): " + cmd);
        }
        return problems;
    }

    public static RunResult run(MinecraftServer server, ServerLevel level, Offer o, ServerPlayer player, String companionName) {
        int ok = 0;
        List<String> failures = new ArrayList<>();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Executing build plan #{} '{}' ({} commands, permission level {})",
                o.id, o.description, o.commands.size(), CompanionConfig.COMMAND_PERMISSION_LEVEL.get());
        for (int i = 0; i < o.commands.size(); i++) {
            String cmd = o.commands.get(i);
            if (blockedCommand(cmd) != null) { // config may have changed since the plan was saved
                failures.add("#" + (i + 1) + " blocked");
                UnseenCompanion.LOGGER.warn("[UnseenCompanion]   #{} BLOCKED: {}", i + 1, cmd);
                continue;
            }
            Capture cap = new Capture();
            boolean[] success = {false};
            CommandSourceStack src = source(server, level, o, player, cap, companionName)
                    .withCallback((ctx, succ, result) -> { if (succ) success[0] = true; });
            int result = server.getCommands().performPrefixedCommand(src, cmd);
            if (result > 0) success[0] = true;
            String feedback = String.join(" | ", cap.lines);
            if (success[0]) ok++;
            else failures.add("#" + (i + 1) + " " + cmd + (feedback.isEmpty() ? "" : " -> " + feedback));
            UnseenCompanion.LOGGER.info("[UnseenCompanion]   #{} {} {} -> result {}{}", i + 1, success[0] ? "OK  " : "FAIL", cmd, result,
                    feedback.isEmpty() ? "" : " (" + feedback + ")");
        }
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Build plan #{} finished: {}/{} commands succeeded", o.id, ok, o.commands.size());
        return new RunResult(ok, o.commands.size(), failures);
    }
}
