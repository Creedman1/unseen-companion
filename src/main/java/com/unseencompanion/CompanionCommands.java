package com.unseencompanion;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;

/** /companion ... : deterministic controls that don't need the model. */
public final class CompanionCommands {
    private CompanionCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("companion")
                .then(Commands.literal("accept")
                        .executes(c -> accept(c, -1, -1))
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .executes(c -> accept(c, IntegerArgumentType.getInteger(c, "id"), -1))
                                .then(Commands.argument("version", IntegerArgumentType.integer(0))
                                        .executes(c -> accept(c, IntegerArgumentType.getInteger(c, "id"), IntegerArgumentType.getInteger(c, "version"))))))
                .then(Commands.literal("decline")
                        .executes(c -> decline(c, -1))
                        .then(Commands.argument("id", IntegerArgumentType.integer(0))
                                .executes(c -> decline(c, IntegerArgumentType.getInteger(c, "id")))))
                .then(Commands.literal("offer").executes(CompanionCommands::offer))
                .then(Commands.literal("places").executes(CompanionCommands::places))
                .then(Commands.literal("mark").then(Commands.argument("name", StringArgumentType.greedyString()).executes(CompanionCommands::mark)))
                .then(Commands.literal("unmark").then(Commands.argument("name", StringArgumentType.greedyString()).executes(CompanionCommands::unmark)))
                .then(Commands.literal("stash").executes(CompanionCommands::stash))
                .then(Commands.literal("status").executes(CompanionCommands::status))
                .then(Commands.literal("neutral").executes(c -> mode(c, true)))
                .then(Commands.literal("character").executes(c -> mode(c, false)))
                .then(Commands.literal("forget").executes(CompanionCommands::forgetHistory))
        );
    }

    private static CompanionManager mgr(CommandContext<CommandSourceStack> c) {
        CompanionManager m = CompanionManager.get();
        if (m == null) c.getSource().sendFailure(Component.literal("Unseen Companion only lives in single-player worlds."));
        return m;
    }

    private static void say(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg).withStyle(ChatFormatting.GRAY), false);
    }

    private static int accept(CommandContext<CommandSourceStack> c, int id, int version) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        ServerPlayer p = c.getSource().getPlayerOrException();
        String event = Offers.accept(m, p, id, version);
        m.reactToOffer(p, event);
        return event == null ? 0 : 1;
    }

    private static int decline(CommandContext<CommandSourceStack> c, int id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        ServerPlayer p = c.getSource().getPlayerOrException();
        String event = Offers.decline(m, p, id);
        m.reactToOffer(p, event);
        return event == null ? 0 : 1;
    }

    private static int offer(CommandContext<CommandSourceStack> c) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        if (d.offer == null) { say(c, "No open offer."); return 0; }
        c.getSource().sendSuccess(() -> Offers.card(d, d.offer, m.server.overworld().getGameTime()), false);
        return 1;
    }

    private static int places(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (d.places.isEmpty()) { say(c, "No places marked. Use /companion mark <name> or ask in chat."); return 0; }
        BlockPos pos = p.blockPosition();
        String dim = CompanionTools.dim(p.serverLevel());
        for (CompanionData.Place pl : d.places.values()) {
            String where = pl.dimension().equals(dim) ? Geo.relative(pos, new BlockPos(pl.x(), pl.y(), pl.z())) : "in " + pl.dimension();
            say(c, "• " + pl.name() + " " + Geo.pos(pl.x(), pl.y(), pl.z()) + " — " + where);
        }
        return d.places.size();
    }

    private static int mark(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        ServerPlayer p = c.getSource().getPlayerOrException();
        String name = StringArgumentType.getString(c, "name").trim();
        if (name.length() > 48) name = name.substring(0, 48);
        BlockPos pos = p.blockPosition();
        CompanionData d = m.data();
        d.places.put(name.toLowerCase(Locale.ROOT), new CompanionData.Place(name, CompanionTools.dim(p.serverLevel()),
                pos.getX(), pos.getY(), pos.getZ(), CompanionConfig.DEFAULT_PLACE_RADIUS.get(), ""));
        d.setDirty();
        say(c, "Marked '" + name + "' at " + Geo.pos(pos) + ".");
        return 1;
    }

    private static int unmark(CommandContext<CommandSourceStack> c) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        CompanionData.Place pl = d.findPlace(StringArgumentType.getString(c, "name"));
        if (pl == null) { say(c, "No such place."); return 0; }
        d.places.remove(pl.name().toLowerCase(Locale.ROOT));
        d.setDirty();
        say(c, "Forgot '" + pl.name() + "'.");
        return 1;
    }

    private static int stash(CommandContext<CommandSourceStack> c) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        say(c, d.name + "'s stash (yours, returnable): " + ItemUtil.summarize(d.stash));
        say(c, d.name + "'s hoard (payments & offerings): " + ItemUtil.summarize(d.hoard));
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        say(c, "Companion: " + d.name + " — " + d.temperament);
        say(c, "Relationship: " + d.relationship + "/100 (" + d.relationshipLabel() + "), mode: " + (d.neutralMode ? "neutral" : "character"));
        say(c, "Model: " + CompanionConfig.MODEL.get() + ", reasoning: " + CompanionConfig.REASONING_EFFORT.get()
                + ", API key: " + (CompanionConfig.apiKey().isEmpty() ? "MISSING" : "set"));
        say(c, "Notes: " + d.notes.size() + ", places: " + d.places.size() + ", structures: " + d.structures.size()
                + ", history: " + d.history.size() + " messages, open offer: " + (d.offer == null ? "none" : "#" + d.offer.id));
        return 1;
    }

    private static int mode(CommandContext<CommandSourceStack> c, boolean neutral) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        d.neutralMode = neutral;
        d.setDirty();
        say(c, d.name + " is now in " + (neutral ? "neutral" : "character") + " mode.");
        return 1;
    }

    private static int forgetHistory(CommandContext<CommandSourceStack> c) {
        CompanionManager m = mgr(c);
        if (m == null) return 0;
        CompanionData d = m.data();
        d.history.clear();
        d.setDirty();
        say(c, "Conversation history cleared. (Notes, places and relationship are kept.)");
        return 1;
    }
}
