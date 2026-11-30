package com.unseencompanion.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.unseencompanion.CompanionConfig;
import com.unseencompanion.CompanionData;
import com.unseencompanion.CompanionManager;
import com.unseencompanion.CompanionTools;
import com.unseencompanion.ItemUtil;
import com.unseencompanion.Offers;
import com.unseencompanion.UnseenCompanion;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.players.PlayerList;
import net.minecraftforge.common.util.FakePlayerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(UnseenCompanion.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CompanionGameTests {

    private static JsonObject args(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v instanceof Number n) o.addProperty((String) kv[i], n);
            else if (v instanceof JsonArray a) o.add((String) kv[i], a);
            else o.addProperty((String) kv[i], String.valueOf(v));
        }
        return o;
    }

    private static JsonArray strings(String... s) {
        JsonArray a = new JsonArray();
        for (String x : s) a.add(x);
        return a;
    }

    private static JsonObject amount(String item, int n) {
        return args("item", item, "count", n);
    }

    private static JsonArray arr(JsonObject... o) {
        JsonArray a = new JsonArray();
        for (JsonObject x : o) a.add(x);
        return a;
    }

    private static String call(GameTestHelper h, CompanionTools t, String name, JsonObject a) {
        String out = t.execute(name, a);
        UnseenCompanion.LOGGER.info("[TEST] {} {} =>\n{}", name, a, out);
        return out;
    }

    private static void check(GameTestHelper h, boolean cond, String what, String output) {
        h.assertTrue(cond, what + " | output was: " + output);
    }

    private static int count(ServerPlayer p, net.minecraft.world.item.Item item) {
        return ItemUtil.countInInventory(p, ItemUtil.exactly(item));
    }

    private static int players = 0;

    /** Forge's FakePlayer has a no-op connection; register it so the companion can find it like a real player. */
    @SuppressWarnings("unchecked")
    private static void joinPlayerList(ServerPlayer p) {
        PlayerList list = p.server.getPlayerList();
        try {
            for (Field f : PlayerList.class.getDeclaredFields()) {
                if (java.util.List.class.isAssignableFrom(f.getType()) && f.getGenericType() instanceof ParameterizedType lt
                        && lt.getActualTypeArguments()[0] == ServerPlayer.class
                        && !java.util.Collections.unmodifiableList(new java.util.ArrayList<>()).getClass().isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    java.util.List<ServerPlayer> backing = (java.util.List<ServerPlayer>) f.get(list);
                    try {
                        if (!backing.contains(p)) backing.add(p);
                    } catch (UnsupportedOperationException ignored) {
                        // that was the read-only view
                    }
                }
                if (Map.class.isAssignableFrom(f.getType()) && f.getGenericType() instanceof ParameterizedType pt
                        && pt.getActualTypeArguments()[1] == ServerPlayer.class) {
                    f.setAccessible(true);
                    ((Map<UUID, ServerPlayer>) f.get(list)).put(p.getUUID(), p);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static ServerPlayer setupPlayer(GameTestHelper h) {
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "Tester" + (++players)));
        joinPlayerList(p);
        BlockPos at = h.absolutePos(new BlockPos(1, 1, 1));
        p.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0f, 0f);
        p.getInventory().clearContent();
        return p;
    }

    @GameTest(template = "empty", batch = "tools", timeoutTicks = 200)
    public static void toolsAndOffers(GameTestHelper h) {
        CompanionManager m = CompanionManager.get();
        h.assertTrue(m != null, "CompanionManager should be running on the game test server");
        CompanionData d = m.data();
        d.stash.clear();
        d.hoard.clear();
        d.offer = null;
        d.lastGiftGameTime = Long.MIN_VALUE / 2;
        d.lastLightningGameTime = Long.MIN_VALUE / 2;
        ServerPlayer p = setupPlayer(h);
        CompanionTools t = new CompanionTools(m, p.getUUID());

        // inventory & containers
        p.getInventory().add(new ItemStack(Items.DIAMOND, 10));
        ItemStack pick = new ItemStack(Items.IRON_PICKAXE);
        pick.setDamageValue(100);
        p.getInventory().add(pick);
        h.setBlock(new BlockPos(3, 1, 1), Blocks.CHEST);
        ((ChestBlockEntity) h.getBlockEntity(new BlockPos(3, 1, 1))).setItem(0, new ItemStack(Items.OAK_LOG, 5));
        h.setBlock(new BlockPos(1, 1, 5), Blocks.BARREL);
        ((BarrelBlockEntity) h.getBlockEntity(new BlockPos(1, 1, 5))).setItem(4, new ItemStack(Items.DIAMOND, 3));

        String o;
        o = call(h, t, "search_storage", args("query", "oak logs"));
        check(h, o.contains("5x Oak Log") && o.contains("Chest"), "storage search finds chest logs", o);
        o = call(h, t, "search_storage", args("query", "diamond"));
        check(h, o.contains("3x Diamond") && o.contains("Barrel") && o.contains("south"), "storage search finds barrel diamonds, with direction", o);
        o = call(h, t, "search_storage", args("query", "netherite"));
        check(h, o.startsWith("No 'netherite'"), "storage search reports misses", o);

        o = call(h, t, "get_inventory", args("query", "diamonds"));
        check(h, o.contains("total 10"), "inventory query counts diamonds", o);
        o = call(h, t, "get_inventory", args("query", "pickaxe"));
        check(h, o.contains("durability 150/250"), "inventory shows durability", o);
        o = call(h, t, "get_inventory", new JsonObject());
        check(h, o.contains("Free slots: 34/36"), "inventory summary", o);
        o = call(h, t, "get_equipment", new JsonObject());
        check(h, o.contains("head: empty"), "equipment listing", o);
        o = call(h, t, "assess_progress", new JsonObject());
        check(h, o.contains("10 Diamond") && o.contains("pickaxe iron"), "progress assessment", o);
        o = call(h, t, "get_status", new JsonObject());
        check(h, o.contains("Health") && o.contains("biome"), "status", o);

        // stash
        o = call(h, t, "take_from_player", args("item", "diamond", "count", 3, "reason", "test"));
        check(h, count(p, Items.DIAMOND) == 7 && ItemUtil.countInList(d.stash, ItemUtil.exactly(Items.DIAMOND)) == 3, "take 3 diamonds", o);
        o = call(h, t, "return_from_stash", args("item", "diamond", "count", 2));
        check(h, count(p, Items.DIAMOND) == 9 && ItemUtil.countInList(d.stash, ItemUtil.exactly(Items.DIAMOND)) == 1, "return 2 diamonds", o);

        // look at the chest (east, slightly down) and take from it
        p.setYRot(-90f);
        p.setYHeadRot(-90f);
        p.setXRot(29f);
        o = call(h, t, "take_from_container", args("item", "oak_log", "count", 2));
        check(h, o.startsWith("Took 2x Oak Log"), "take from looked-at chest", o);
        p.setYRot(0f);
        p.setYHeadRot(0f);
        p.setXRot(0f);

        // places
        o = call(h, t, "mark_place", args("name", "Test Room", "radius", 10));
        check(h, o.startsWith("Marked") || o.startsWith("Moved"), "mark place", o);
        o = call(h, t, "get_location", new JsonObject());
        check(h, o.contains("Inside the marked place 'Test Room'"), "location knows the room", o);
        o = call(h, t, "directions_to", args("target", "test room"));
        check(h, o.contains("'Test Room'"), "directions to place", o);
        o = call(h, t, "directions_to", args("target", "ancient_city"));
        check(h, o.startsWith("No marked place"), "directions to unknown", o);

        // memory & persona
        o = call(h, t, "remember", args("note", "The player calls diamonds 'shinies'."));
        check(h, d.notes.contains("The player calls diamonds 'shinies'."), "remember", o);
        o = call(h, t, "forget", args("number", d.notes.size()));
        check(h, o.startsWith("Forgot"), "forget", o);
        int rel = d.relationship;
        o = call(h, t, "adjust_relationship", args("delta", 50, "reason", "test"));
        check(h, d.relationship == Math.min(100, rel + 15), "relationship clamps delta to 15", o);
        call(h, t, "set_persona_mode", args("mode", "neutral"));
        check(h, d.neutralMode, "neutral mode", "");
        call(h, t, "set_persona_mode", args("mode", "character"));
        check(h, !d.neutralMode, "character mode", "");

        // builds: blocked, unparseable, then a real one
        o = call(h, t, "propose_build", args("description", "evil", "commands", strings("setblock ~2 ~ ~2 minecraft:gold_block", "op Steve"), "price", new JsonArray()));
        check(h, o.contains("blocked command 'op'") && d.offer == null, "blocked commands rejected", o);
        o = call(h, t, "propose_build", args("description", "sneaky", "commands", strings("execute as @s run gamemode creative"), "price", new JsonArray()));
        check(h, o.contains("blocked command 'gamemode'") && d.offer == null, "blocked command after execute-run rejected", o);
        o = call(h, t, "propose_build", args("description", "typo", "commands", strings("setblok ~ ~ ~ stone"), "price", new JsonArray()));
        check(h, o.contains("doesn't parse") && d.offer == null, "unparseable command rejected", o);
        o = call(h, t, "propose_build", args("description", "a gold block and a glass pillar",
                "commands", strings("/setblock ~2 ~ ~2 minecraft:gold_block", "fill ~4 ~ ~4 ~4 ~1 ~4 minecraft:glass"),
                "price", arr(amount("diamonds", 2))));
        check(h, d.offer != null && o.contains("price: 2x Diamond"), "build offer saved", o);
        int id = d.offer.id;
        o = call(h, t, "revise_offer", args("price", arr(amount("minecraft:diamond", 4))));
        check(h, d.offer.version == 2 && o.contains("4x Diamond"), "price revised", o);
        h.assertTrue(Offers.accept(m, p, id, 1) == null && d.offer != null, "stale offer version must be refused");
        h.assertTrue(h.getBlockState(new BlockPos(3, 1, 3)).isAir(), "nothing built before acceptance");
        String ev = Offers.accept(m, p, id, 2);
        UnseenCompanion.LOGGER.info("[TEST] accept build => {}", ev);
        h.assertTrue(ev != null && ev.contains("2/2 commands succeeded"), "build accepted and ran: " + ev);
        h.assertBlockPresent(Blocks.GOLD_BLOCK, new BlockPos(3, 1, 3));
        h.assertBlockPresent(Blocks.GLASS, new BlockPos(5, 2, 5));
        h.assertTrue(count(p, Items.DIAMOND) == 5, "4 diamonds paid, has " + count(p, Items.DIAMOND));
        h.assertTrue(ItemUtil.countInList(d.hoard, ItemUtil.exactly(Items.DIAMOND)) == 4, "payment went to hoard");
        h.assertTrue(d.offer == null, "offer cleared");

        // unaffordable build is refused without taking anything
        call(h, t, "propose_build", args("description", "pricey", "commands", strings("setblock ~ ~3 ~ minecraft:stone"), "price", arr(amount("minecraft:netherite_ingot", 9))));
        h.assertTrue(Offers.accept(m, p, d.offer.id, d.offer.version) == null && count(p, Items.DIAMOND) == 5, "unaffordable offer refused");
        call(h, t, "cancel_offer", new JsonObject());

        // trades
        o = call(h, t, "propose_trade", args("description", "impossible", "steps", arr(args("from", "companion", "item", "netherite_ingot", "count", 1))));
        check(h, o.contains("can't offer what you don't own") && d.offer == null, "companion can't trade what it lacks", o);
        p.getInventory().add(new ItemStack(Items.IRON_INGOT, 4));
        o = call(h, t, "propose_trade", args("description", "iron for diamonds", "steps",
                arr(args("from", "player", "item", "iron_ingot", "count", 4), args("from", "companion", "item", "diamond", "count", 2))));
        check(h, d.offer != null, "trade saved", o);
        ev = Offers.accept(m, p, d.offer.id, d.offer.version);
        UnseenCompanion.LOGGER.info("[TEST] accept trade => {}", ev);
        h.assertTrue(ev != null && count(p, Items.IRON_INGOT) == 0 && count(p, Items.DIAMOND) == 7, "trade executed: " + ev);
        h.assertTrue(ItemUtil.countInList(d.hoard, ItemUtil.exactly(Items.IRON_INGOT)) == 4, "trade iron in hoard");

        // gifts
        o = call(h, t, "give_gift", args("item", "diamond", "count", 1));
        check(h, o.startsWith("Error") && count(p, Items.DIAMOND) == 7, "gift outside allow-list refused", o);
        o = call(h, t, "give_gift", args("item", "cookies", "count", 99));
        check(h, count(p, Items.COOKIE) == CompanionConfig.MAX_GIFT_COUNT.get(), "gift capped", o);
        o = call(h, t, "give_gift", args("item", "minecraft:cookie", "count", 1));
        check(h, o.startsWith("Gift cooldown"), "gift cooldown", o);

        // definitions & prompt build without blowing up
        JsonArray defs = CompanionTools.definitions();
        UnseenCompanion.LOGGER.info("[TEST] {} tool definitions", defs.size());
        h.assertTrue(defs.size() >= 20, "tool definitions present");

        // lightning last (it hurts)
        o = call(h, t, "strike_lightning", args("reason", "test"));
        check(h, o.startsWith("Lightning struck"), "lightning", o);
        o = call(h, t, "strike_lightning", args("reason", "again"));
        check(h, o.contains("cooldown"), "lightning cooldown", o);
        h.assertTrue(!h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.LightningBolt.class, new AABB(p.blockPosition()).inflate(4)).isEmpty(), "bolt spawned");
        p.discard();
        h.succeed();
    }

    /** Full loop against the local mock API: chat -> model calls get_inventory -> tool runs -> model replies. */
    @GameTest(template = "empty", batch = "model_inventory", timeoutTicks = 600)
    public static void modelLoopInventory(GameTestHelper h) {
        CompanionManager m = CompanionManager.get();
        CompanionData d = m.data();
        ServerPlayer p = setupPlayer(h);
        p.getInventory().add(new ItemStack(Items.DIAMOND, 6));
        int before = d.history.size();
        m.onLogin(p);
        m.onChat(p, "TEST_INVENTORY how many diamonds do I have?");
        h.succeedWhen(() -> {
            boolean found = false;
            for (int i = before; i < d.history.size(); i++) {
                var e = d.history.get(i);
                if (e.role().equals("assistant") && e.text().contains("TOOLRESULT") && e.text().contains("total 6")) found = true;
            }
            h.assertTrue(found, "waiting for the model reply that used the inventory tool");
        });
    }

    /** Full loop: model proposes a build through the tool, the player accepts, blocks appear. */
    @GameTest(template = "empty", batch = "model_build", timeoutTicks = 600)
    public static void modelLoopBuild(GameTestHelper h) {
        CompanionManager m = CompanionManager.get();
        CompanionData d = m.data();
        d.offer = null;
        ServerPlayer p = setupPlayer(h);
        p.getInventory().add(new ItemStack(Items.DIAMOND, 3));
        m.onChat(p, "TEST_BUILD build me an emerald block please");
        boolean[] accepted = {false};
        h.succeedWhen(() -> {
            if (!accepted[0]) {
                h.assertTrue(d.offer != null, "waiting for the model to save an offer");
                String ev = Offers.accept(m, p, d.offer.id, d.offer.version);
                h.assertTrue(ev != null, "accept failed");
                accepted[0] = true;
            }
            h.assertBlockPresent(Blocks.EMERALD_BLOCK, new BlockPos(4, 1, 1));
            h.assertTrue(count(p, Items.DIAMOND) == 2, "paid 1 diamond");
        });
    }
}
