package com.unseencompanion;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Accepting, declining, displaying and expiring offers. Deterministic: the model never accepts on the player's behalf. */
public final class Offers {
    private Offers() {}

    private static MutableComponent button(String label, ChatFormatting color, String command, String hover) {
        return Component.literal("[" + label + "]").withStyle(Style.EMPTY.withColor(color).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    public static Component card(CompanionData d, Offer o, long now) {
        long secs = Math.max(0, (o.expiresAtGameTime - now) / 20);
        MutableComponent c = Component.literal("").withStyle(ChatFormatting.GRAY);
        String kind = o.type == Offer.Type.BUILD ? "Build" : "Trade";
        c.append(Component.literal("» " + d.name + "'s offer #" + o.id + (o.version > 1 ? " (revised)" : "") + " — " + kind + ": ")
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        c.append(Component.literal(o.description.isEmpty() ? "(no description)" : o.description).withStyle(ChatFormatting.WHITE));
        if (o.type == Offer.Type.BUILD) {
            StringBuilder hover = new StringBuilder("Saved commands:");
            for (int i = 0; i < o.commands.size(); i++) {
                if (i >= 15) { hover.append("\n...and ").append(o.commands.size() - 15).append(" more (see logs/latest.log)"); break; }
                String cmd = o.commands.get(i);
                hover.append("\n/").append(cmd.length() > 90 ? cmd.substring(0, 90) + "..." : cmd);
            }
            c.append(Component.literal(" (" + o.commands.size() + " commands)").withStyle(Style.EMPTY.withColor(ChatFormatting.DARK_GRAY)
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover.toString())))));
            c.append(Component.literal("\n   Price: ").withStyle(ChatFormatting.GRAY));
            c.append(Component.literal(CompanionTools.describePrice(o.price)).withStyle(ChatFormatting.GOLD));
        } else {
            c.append(Component.literal("\n   Steps: ").withStyle(ChatFormatting.GRAY));
            c.append(Component.literal(CompanionTools.describeSteps(o.steps)).withStyle(ChatFormatting.GOLD));
        }
        c.append(Component.literal(String.format("\n   Expires in %d:%02d  ", secs / 60, secs % 60)).withStyle(ChatFormatting.DARK_GRAY));
        c.append(button("Accept", ChatFormatting.GREEN, "/companion accept " + o.id + " " + o.version, "Pay and proceed"));
        c.append(Component.literal(" "));
        c.append(button("Decline", ChatFormatting.RED, "/companion decline " + o.id, "Walk away"));
        return c;
    }

    public static void announce(CompanionManager m, CompanionData d) {
        if (d.offer == null) return;
        m.broadcast(card(d, d.offer, m.server.overworld().getGameTime()));
    }

    private static void fail(ServerPlayer p, String msg) {
        p.sendSystemMessage(Component.literal(msg).withStyle(ChatFormatting.RED));
    }

    /** @return a description of what happened (for the companion to react to), or null if nothing changed. */
    @Nullable
    public static String accept(CompanionManager m, ServerPlayer p, int id, int version) {
        CompanionData d = m.data();
        Offer o = d.offer;
        long now = m.server.overworld().getGameTime();
        if (o == null) { fail(p, "There's no open offer."); return null; }
        if (id >= 0 && id != o.id) { fail(p, "Offer #" + id + " is no longer open. The current offer is #" + o.id + "."); return null; }
        if (version >= 0 && version != o.version) {
            fail(p, "The terms of offer #" + o.id + " have changed since that button was posted. Here's the current offer:");
            p.sendSystemMessage(card(d, o, now));
            return null;
        }
        if (now > o.expiresAtGameTime) {
            d.offer = null;
            d.setDirty();
            fail(p, "Offer #" + o.id + " has expired.");
            return null;
        }
        return o.type == Offer.Type.BUILD ? acceptBuild(m, d, o, p) : acceptTrade(m, d, o, p);
    }

    private static List<String> missingFromPlayer(ServerPlayer p, Map<String, Integer> need) {
        List<String> missing = new ArrayList<>();
        need.forEach((id, n) -> {
            Item item = ItemUtil.byId(id);
            int have = item == null ? 0 : ItemUtil.countInInventory(p, ItemUtil.exactly(item));
            if (have < n) missing.add((n - have) + " more " + ItemUtil.nameOf(id));
        });
        return missing;
    }

    @Nullable
    private static String acceptBuild(CompanionManager m, CompanionData d, Offer o, ServerPlayer p) {
        if (!CompanionConfig.ALLOW_COMMANDS.get()) { fail(p, "Command plans are disabled in the config."); return null; }
        ServerLevel level = CommandPlans.level(m.server, o.dimension);
        if (level == null) { fail(p, "The plan's dimension (" + o.dimension + ") doesn't exist."); return null; }
        if (!p.serverLevel().dimension().equals(level.dimension()) || p.distanceToSqr(o.x, o.y, o.z) > 160 * 160) {
            fail(p, String.format("Go back near where you asked for this (%.0f, %.0f, %.0f in %s) before accepting.", o.x, o.y, o.z, o.dimension));
            return null;
        }
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Offer.ItemAmount a : o.price) need.merge(a.itemId(), a.count(), Integer::sum);
        List<String> missing = missingFromPlayer(p, need);
        if (!missing.isEmpty()) {
            fail(p, "You can't afford offer #" + o.id + ": you need " + String.join(", ", missing) + ". Nothing was taken.");
            return null;
        }
        List<ItemStack> paid = new ArrayList<>();
        for (Offer.ItemAmount a : o.price) {
            Item item = ItemUtil.byId(a.itemId());
            if (item == null) continue;
            for (ItemStack st : ItemUtil.removeFromInventory(p, ItemUtil.exactly(item), a.count())) {
                paid.add(st.copy());
                ItemUtil.addToList(d.hoard, st);
            }
        }
        d.offer = null;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Player accepted build #{} v{}; collected payment: {}", o.id, o.version, ItemUtil.summarize(paid));
        CommandPlans.RunResult rr = CommandPlans.run(m.server, level, o, p, d.name);
        ChatFormatting color = rr.succeeded() == rr.total() ? ChatFormatting.GREEN : rr.succeeded() == 0 ? ChatFormatting.RED : ChatFormatting.YELLOW;
        p.sendSystemMessage(Component.literal("Offer #" + o.id + " accepted. Paid: " + (paid.isEmpty() ? "nothing" : ItemUtil.summarize(paid))
                + ". Commands: " + rr.succeeded() + "/" + rr.total() + " succeeded" + (rr.failures().isEmpty() ? "." : " (details in logs/latest.log).")).withStyle(color));
        String failures = rr.failures().isEmpty() ? "" : " Failed: " + String.join("; ", rr.failures().subList(0, Math.min(4, rr.failures().size())));
        return "The player ACCEPTED build offer #" + o.id + " (" + o.description + "). Payment collected into your hoard: "
                + (paid.isEmpty() ? "nothing (it was free)" : ItemUtil.summarize(paid)) + ". "
                + rr.succeeded() + "/" + rr.total() + " commands succeeded." + failures;
    }

    @Nullable
    private static String acceptTrade(CompanionManager m, CompanionData d, Offer o, ServerPlayer p) {
        if (!CompanionConfig.actions() || !CompanionConfig.ALLOW_TRADES.get()) { fail(p, "Trades are disabled in the config."); return null; }
        Map<String, Integer> playerNeed = new LinkedHashMap<>();
        Map<String, Integer> companionNeed = new LinkedHashMap<>();
        for (Offer.TradeStep st : o.steps) (st.fromPlayer() ? playerNeed : companionNeed).merge(st.itemId(), st.count(), Integer::sum);
        List<String> missing = missingFromPlayer(p, playerNeed);
        if (!missing.isEmpty()) {
            fail(p, "You can't complete trade #" + o.id + ": you need " + String.join(", ", missing) + ". Nothing was moved.");
            return null;
        }
        List<String> theirs = new ArrayList<>();
        companionNeed.forEach((id, n) -> {
            Item item = ItemUtil.byId(id);
            int have = item == null ? 0 : ItemUtil.countInList(d.stash, ItemUtil.exactly(item)) + ItemUtil.countInList(d.hoard, ItemUtil.exactly(item));
            if (have < n) theirs.add(ItemUtil.nameOf(id));
        });
        if (!theirs.isEmpty()) {
            fail(p, d.name + " no longer has " + String.join(", ", theirs) + " to trade. Nothing was moved.");
            d.offer = null;
            d.setDirty();
            return "Trade #" + o.id + " collapsed because you no longer had " + String.join(", ", theirs) + ".";
        }
        List<String> log = new ArrayList<>();
        for (Offer.TradeStep st : o.steps) {
            Item item = ItemUtil.byId(st.itemId());
            if (item == null) continue;
            if (st.fromPlayer()) {
                List<ItemStack> got = ItemUtil.removeFromInventory(p, ItemUtil.exactly(item), st.count());
                for (ItemStack s : got) ItemUtil.addToList(d.hoard, s);
                log.add("player gave " + ItemUtil.summarize(got));
            } else {
                List<ItemStack> out = new ArrayList<>(ItemUtil.takeFromList(d.stash, ItemUtil.exactly(item), st.count()));
                int got = out.stream().mapToInt(ItemStack::getCount).sum();
                if (got < st.count()) out.addAll(ItemUtil.takeFromList(d.hoard, ItemUtil.exactly(item), st.count() - got));
                for (ItemStack s : out) ItemUtil.give(p, s);
                log.add("companion gave " + ItemUtil.summarize(out));
            }
        }
        d.offer = null;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Player accepted trade #{} v{}: {}", o.id, o.version, String.join("; ", log));
        p.sendSystemMessage(Component.literal("Trade #" + o.id + " complete: " + String.join("; ", log) + ".").withStyle(ChatFormatting.GREEN));
        return "The player ACCEPTED trade #" + o.id + " (" + o.description + "): " + String.join("; ", log) + ".";
    }

    @Nullable
    public static String decline(CompanionManager m, ServerPlayer p, int id) {
        CompanionData d = m.data();
        Offer o = d.offer;
        if (o == null || (id >= 0 && id != o.id)) { fail(p, "That offer isn't open."); return null; }
        d.offer = null;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Player declined offer #{}", o.id);
        p.sendSystemMessage(Component.literal("You declined offer #" + o.id + ".").withStyle(ChatFormatting.GRAY));
        return "The player DECLINED your offer #" + o.id + " (" + o.description + ").";
    }

    public static void tickExpiry(CompanionManager m) {
        CompanionData d = m.data();
        if (d.offer != null && m.server.overworld().getGameTime() > d.offer.expiresAtGameTime) {
            int id = d.offer.id;
            d.offer = null;
            d.setDirty();
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Offer #{} expired", id);
            m.broadcast(Component.literal(d.name + "'s offer #" + id + " expired.").withStyle(ChatFormatting.DARK_GRAY));
            d.addHistory("user", "[EVENT] Your offer #" + id + " expired without an answer.");
        }
    }
}
