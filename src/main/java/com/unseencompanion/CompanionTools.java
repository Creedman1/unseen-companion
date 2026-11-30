package com.unseencompanion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.advancements.Advancement;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The model's hands and eyes. {@link #definitions()} builds the JSON tool list (respecting config);
 * {@link #execute} runs a call. execute() must be called on the server thread.
 */
public final class CompanionTools {
    private final CompanionManager mgr;
    private final java.util.UUID playerId;
    /** Set when an offer was created or revised during this turn, so the offer card gets shown after the reply. */
    public boolean offerChanged = false;

    public CompanionTools(CompanionManager mgr, java.util.UUID playerId) {
        this.mgr = mgr;
        this.playerId = playerId;
    }

    // =================================================================== schema helpers

    private static JsonObject schema(String type, String desc) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        if (desc != null) o.addProperty("description", desc);
        return o;
    }

    private static JsonObject str(String desc) { return schema("string", desc); }
    private static JsonObject integer(String desc) { return schema("integer", desc); }

    private static JsonObject enumStr(String desc, String... values) {
        JsonObject o = str(desc);
        JsonArray a = new JsonArray();
        for (String v : values) a.add(v);
        o.add("enum", a);
        return o;
    }

    private static JsonObject array(JsonObject items, String desc) {
        JsonObject o = schema("array", desc);
        o.add("items", items);
        return o;
    }

    private static JsonObject object(Object... propsThenRequired) {
        JsonObject o = schema("object", null);
        JsonObject props = new JsonObject();
        JsonArray required = new JsonArray();
        int i = 0;
        for (; i + 1 < propsThenRequired.length && propsThenRequired[i + 1] instanceof JsonObject; i += 2)
            props.add((String) propsThenRequired[i], (JsonObject) propsThenRequired[i + 1]);
        for (; i < propsThenRequired.length; i++) required.add((String) propsThenRequired[i]);
        o.add("properties", props);
        o.add("required", required);
        return o;
    }

    private static void tool(JsonArray out, String name, String desc, JsonObject params) {
        JsonObject t = new JsonObject();
        t.addProperty("type", "function");
        t.addProperty("name", name);
        t.addProperty("description", desc);
        t.add("parameters", params);
        t.addProperty("strict", false);
        out.add(t);
    }

    private static JsonObject itemAmount() {
        return object("item", str("Item id like minecraft:diamond (preferred) or plain name."),
                "count", integer("How many."), "item", "count");
    }

    public static JsonArray definitions() {
        JsonArray t = new JsonArray();
        // ---- information
        tool(t, "get_status", "Player vitals and surroundings: health, hunger, XP, game mode, effects, position, dimension, biome, time, weather.", object());
        tool(t, "get_inventory", "Read the player's inventory. With a query, lists only matching stacks (slot, count, durability, enchantments). Without one, a compact summary of totals. Only use what's needed to answer.",
                object("query", str("Optional item filter, e.g. 'pickaxe', 'diamond', 'minecraft:oak_log'.")));
        tool(t, "get_equipment", "Armor, main hand and offhand items with durability and enchantments.", object());
        tool(t, "assess_progress", "Summarise the player's gear tier, valuables on hand, key advancements and play time. Use before setting a price.", object());
        tool(t, "search_storage", "Search loaded chests and barrels near the player for an item. Returns container positions and counts.",
                object("query", str("Item to look for."), "radius", integer("Optional search radius in blocks (capped by config)."), "query"));
        // ---- places
        tool(t, "get_location", "Where the player is: coordinates, biome, which marked place/room they're in, nearby places, and any structure they're inside.", object());
        tool(t, "mark_place", "Remember the player's current position under a name (e.g. 'Kitchen', 'Mine entrance'). Overwrites a place with the same name.",
                object("name", str("Name for the place."), "radius", integer("Optional size in blocks that counts as 'in' this place."),
                        "note", str("Optional short note."), "name"));
        tool(t, "remove_place", "Forget a marked place.", object("name", str("Place name."), "name"));
        tool(t, "list_places", "List all remembered places with coordinates and distance.", object());
        tool(t, "directions_to", "Directions from the player to a remembered place or a recorded structure (e.g. 'village', 'minecraft:desert_pyramid').",
                object("target", str("Place name or structure type."), "target"));
        tool(t, "list_known_structures", "Structures the player has walked into so far (approximate centres).", object());
        // ---- memory & persona
        tool(t, "remember", "Save a running joke, nickname, grudge, promise, preference or fact about the player for future conversations.",
                object("note", str("One short sentence."), "note"));
        tool(t, "forget", "Delete a saved note by its number (from the notes list in your context).",
                object("number", integer("Note number, starting at 1."), "number"));
        tool(t, "adjust_relationship", "Shift how you feel about the player (-100..100 scale). Small steps; big events only for big swings.",
                object("delta", integer("Change, between -15 and 15."), "reason", str("Why."), "delta", "reason"));
        tool(t, "set_persona_mode", "Switch between your usual character and a neutral, straightforward assistant voice. Use when the player asks you to drop the act / be neutral, or to come back.",
                object("mode", enumStr("character or neutral", "character", "neutral"), "mode"));

        // ---- world actions
        if (CompanionConfig.actions()) {
            if (CompanionConfig.ALLOW_LIGHTNING.get())
                tool(t, "strike_lightning", "Strike the player with lightning" + (CompanionConfig.LIGHTNING_DAMAGES.get() ? " (it hurts)" : " (cosmetic)") + ". Has a cooldown. Use rarely and for a reason.",
                        object("reason", str("Why they deserve it."), "reason"));
            if (CompanionConfig.ALLOW_TAKE_ITEMS.get()) {
                tool(t, "take_from_player", "Take items from the player's inventory (not armor) into your stash. They can be returned later.",
                        object("item", str("Item to take."), "count", integer("How many (capped by config)."), "reason", str("Why."), "item", "count", "reason"));
                tool(t, "take_from_container", "Take items from the chest/barrel/container the player is currently looking at, into your stash.",
                        object("item", str("Item to take."), "count", integer("How many (capped by config)."), "item", "count"));
                tool(t, "return_from_stash", "Give items from your stash (things you took) back to the player.",
                        object("item", str("Item to return, or 'all'."), "count", integer("How many; ignored for 'all'."), "item"));
            }
            if (CompanionConfig.ALLOW_GIFTS.get())
                tool(t, "give_gift", "Conjure a small gift for the player. Only these items: " + String.join(", ", CompanionConfig.GIFT_ITEMS.get())
                                + ". Max " + CompanionConfig.MAX_GIFT_COUNT.get() + ". Long cooldown; gifts should feel rare.",
                        object("item", str("Item id from the allowed list."), "count", integer("How many."), "item", "count"));
            tool(t, "view_stash", "See what's in your stash (taken from the player, returnable) and your hoard (payments and offerings, yours).", object());
        }

        // ---- offers
        if (CompanionConfig.ALLOW_COMMANDS.get()) {
            tool(t, "propose_build", "Save a build/world-edit as a plan of Minecraft 1.20.1 commands plus an item price. Nothing runs until the player accepts. "
                            + "Relative coordinates (~ and ^) are anchored to the player's current position and facing. Replaces any existing offer.",
                    object("description", str("Short description of what will be built."),
                            "commands", array(str("A command without the leading slash."), "The commands, in order. Max " + CompanionConfig.MAX_COMMANDS_PER_PLAN.get() + "."),
                            "price", array(itemAmount(), "What the player must pay. Empty array = free."),
                            "description", "commands", "price"));
        }
        if (CompanionConfig.ALLOW_COMMANDS.get() || (CompanionConfig.actions() && CompanionConfig.ALLOW_TRADES.get())) {
            tool(t, "revise_offer", "Change the price of the current build offer (lower it, raise it, or set it to an empty array to waive it). Or change the steps of the current trade.",
                    object("price", array(itemAmount(), "New price for a build offer."),
                            "steps", array(tradeStep(), "New steps for a trade offer.")));
            tool(t, "cancel_offer", "Withdraw the current offer.", object());
        }
        if (CompanionConfig.actions() && CompanionConfig.ALLOW_TRADES.get()) {
            tool(t, "propose_trade", "Propose a short item exchange (1-6 steps, executed in order once accepted). Your side can only come from your stash and hoard. Replaces any existing offer.",
                    object("description", str("Short description."), "steps", array(tradeStep(), "Ordered steps."), "description", "steps"));
        }
        return t;
    }

    private static JsonObject tradeStep() {
        return object("from", enumStr("Who hands the item over.", "player", "companion"),
                "item", str("Item id."), "count", integer("How many."), "from", "item", "count");
    }

    // =================================================================== dispatch

    public String execute(String name, JsonObject a) {
        ServerPlayer p = mgr.server.getPlayerList().getPlayer(playerId);
        if (p == null) return "Error: the player is not online.";
        CompanionData d = mgr.data();
        try {
            return switch (name) {
                case "get_status" -> status(p);
                case "get_inventory" -> inventory(p, s(a, "query"));
                case "get_equipment" -> equipment(p);
                case "assess_progress" -> progress(p, d);
                case "search_storage" -> searchStorage(p, s(a, "query"), i(a, "radius", CompanionConfig.STORAGE_SEARCH_RADIUS.get()));
                case "get_location" -> location(p, d);
                case "mark_place" -> markPlace(p, d, s(a, "name"), i(a, "radius", CompanionConfig.DEFAULT_PLACE_RADIUS.get()), s(a, "note"));
                case "remove_place" -> removePlace(d, s(a, "name"));
                case "list_places" -> listPlaces(p, d);
                case "directions_to" -> directions(p, d, s(a, "target"));
                case "list_known_structures" -> listStructures(p, d);
                case "remember" -> remember(d, s(a, "note"));
                case "forget" -> forget(d, i(a, "number", -1));
                case "adjust_relationship" -> relationship(d, i(a, "delta", 0), s(a, "reason"));
                case "set_persona_mode" -> persona(d, s(a, "mode"));
                case "strike_lightning" -> lightning(p, d, s(a, "reason"));
                case "take_from_player" -> takeFromPlayer(p, d, s(a, "item"), i(a, "count", 1), s(a, "reason"));
                case "take_from_container" -> takeFromContainer(p, d, s(a, "item"), i(a, "count", 1));
                case "return_from_stash" -> returnFromStash(p, d, s(a, "item"), i(a, "count", 1));
                case "give_gift" -> gift(p, d, s(a, "item"), i(a, "count", 1));
                case "view_stash" -> "Stash (returnable): " + ItemUtil.summarize(d.stash) + ". Hoard (yours): " + ItemUtil.summarize(d.hoard) + ".";
                case "propose_build" -> proposeBuild(p, d, a);
                case "revise_offer" -> reviseOffer(p, d, a);
                case "cancel_offer" -> cancelOffer(d);
                case "propose_trade" -> proposeTrade(p, d, a);
                default -> "Error: unknown tool " + name;
            };
        } catch (Exception e) {
            UnseenCompanion.LOGGER.error("[UnseenCompanion] Tool {} failed", name, e);
            return "Error while running " + name + ": " + e;
        }
    }

    private static String s(JsonObject a, String k) {
        return a.has(k) && !a.get(k).isJsonNull() ? a.get(k).getAsString().trim() : "";
    }

    private static int i(JsonObject a, String k, int def) {
        try {
            return a.has(k) && !a.get(k).isJsonNull() ? a.get(k).getAsInt() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private boolean gate(boolean enabled) {
        return CompanionConfig.actions() && enabled;
    }

    // =================================================================== information

    static String timeOfDay(ServerLevel level) {
        long t = level.getDayTime();
        long day = t / 24000L + 1;
        int tod = (int) (t % 24000L);
        int hours = (tod / 1000 + 6) % 24;
        int minutes = (tod % 1000) * 60 / 1000;
        String phase = tod < 450 ? "dawn" : tod < 6000 ? "morning" : tod < 11500 ? "afternoon" : tod < 13000 ? "sunset"
                : tod < 23000 ? "night" : "dawn";
        return String.format(Locale.ROOT, "day %d, %02d:%02d (%s)", day, hours, minutes, phase);
    }

    static String weather(ServerLevel level) {
        return level.isThundering() ? "thunderstorm" : level.isRaining() ? "rain" : "clear";
    }

    static String biome(ServerLevel level, BlockPos pos) {
        return level.getBiome(pos).unwrapKey().map(k -> k.location().toString()).orElse("unknown");
    }

    static String dim(ServerLevel level) {
        return level.dimension().location().toString();
    }

    private String status(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        BlockPos pos = p.blockPosition();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "Health %.1f/%.1f, food %d/20, saturation %.1f, XP level %d, armor points %d, air %d/%d. ",
                p.getHealth(), p.getMaxHealth(), p.getFoodData().getFoodLevel(), p.getFoodData().getSaturationLevel(),
                p.experienceLevel, p.getArmorValue(), p.getAirSupply(), p.getMaxAirSupply()));
        sb.append("Game mode ").append(p.gameMode.getGameModeForPlayer().getName())
                .append(", difficulty ").append(level.getDifficulty().getKey()).append(". ");
        sb.append("In ").append(dim(level)).append(" at ").append(Geo.pos(pos)).append(", biome ").append(biome(level, pos))
                .append(", facing ").append(p.getDirection().getName()).append(". ");
        sb.append("Time: ").append(timeOfDay(level)).append(", weather ").append(weather(level)).append(". ");
        sb.append("Light level here ").append(level.getMaxLocalRawBrightness(pos))
                .append(level.canSeeSky(pos) ? ", open sky." : ", no sky visible.");
        if (p.isOnFire()) sb.append(" ON FIRE.");
        if (p.isInWater()) sb.append(" In water.");
        if (p.isSleeping()) sb.append(" Sleeping.");
        if (!p.getActiveEffects().isEmpty()) {
            List<String> effects = new ArrayList<>();
            for (MobEffectInstance e : p.getActiveEffects())
                effects.add(e.getEffect().getDisplayName().getString() + " " + (e.getAmplifier() + 1)
                        + (e.isInfiniteDuration() ? "" : " (" + e.getDuration() / 20 + "s)"));
            sb.append(" Effects: ").append(String.join(", ", effects)).append(".");
        }
        return sb.toString();
    }

    private String inventory(ServerPlayer p, String query) {
        var inv = p.getInventory();
        if (!query.isEmpty()) {
            Predicate<ItemStack> m = ItemUtil.matcher(query);
            List<String> lines = new ArrayList<>();
            int total = 0;
            for (int slot = 0; slot < inv.items.size(); slot++) {
                ItemStack st = inv.items.get(slot);
                if (!m.test(st)) continue;
                total += st.getCount();
                lines.add((slot < 9 ? "hotbar " + (slot + 1) : "inventory slot " + slot) + (slot == inv.selected ? " (held)" : "") + ": " + ItemUtil.describe(st));
            }
            if (m.test(inv.offhand.get(0))) {
                total += inv.offhand.get(0).getCount();
                lines.add("offhand: " + ItemUtil.describe(inv.offhand.get(0)));
            }
            for (int k = 0; k < inv.armor.size(); k++)
                if (m.test(inv.armor.get(k))) lines.add("worn armor: " + ItemUtil.describe(inv.armor.get(k)));
            if (lines.isEmpty()) return "No items matching '" + query + "' in the player's inventory.";
            return "Matches for '" + query + "' (total " + total + " not counting armor):\n" + String.join("\n", lines);
        }
        Map<String, Integer> totals = new TreeMap<>();
        List<String> special = new ArrayList<>();
        int free = 0;
        for (ItemStack st : inv.items) {
            if (st.isEmpty()) { free++; continue; }
            if (st.isDamageableItem() || st.isEnchanted() || st.hasCustomHoverName()) special.add(ItemUtil.describe(st));
            else totals.merge(st.getHoverName().getString(), st.getCount(), Integer::sum);
        }
        if (!inv.offhand.get(0).isEmpty()) special.add("offhand: " + ItemUtil.describe(inv.offhand.get(0)));
        StringBuilder sb = new StringBuilder("Held: ").append(inv.getSelected().isEmpty() ? "nothing" : ItemUtil.describe(inv.getSelected()))
                .append(". Free slots: ").append(free).append("/36.\n");
        if (!totals.isEmpty()) {
            List<String> parts = new ArrayList<>();
            totals.forEach((k, v) -> parts.add(v + " " + k));
            sb.append("Stackables: ").append(String.join(", ", parts)).append(".\n");
        }
        if (!special.isEmpty()) sb.append("Tools/gear: ").append(String.join("; ", special)).append(".");
        return sb.toString();
    }

    private String equipment(ServerPlayer p) {
        StringBuilder sb = new StringBuilder();
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
            ItemStack st = p.getItemBySlot(slot);
            sb.append(slot.getName()).append(": ").append(st.isEmpty() ? "empty" : ItemUtil.describe(st)).append("\n");
        }
        return sb.toString().trim();
    }

    private static final String[][] KEY_ADVANCEMENTS = {
            {"minecraft:story/smelt_iron", "smelted iron"},
            {"minecraft:story/mine_diamond", "found diamonds"},
            {"minecraft:story/enchant_item", "enchanted an item"},
            {"minecraft:story/enter_the_nether", "entered the Nether"},
            {"minecraft:nether/find_fortress", "found a Nether fortress"},
            {"minecraft:nether/obtain_blaze_rod", "got blaze rods"},
            {"minecraft:nether/obtain_ancient_debris", "found ancient debris"},
            {"minecraft:story/follow_ender_eye", "found a stronghold"},
            {"minecraft:story/enter_the_end", "entered the End"},
            {"minecraft:end/kill_dragon", "killed the Ender Dragon"},
            {"minecraft:end/elytra", "got an elytra"},
            {"minecraft:nether/summon_wither", "summoned the Wither"},
            {"minecraft:adventure/totem_of_undying", "used a totem of undying"},
    };

    private static final String[] VALUABLES = {
            "minecraft:diamond", "minecraft:diamond_block", "minecraft:netherite_ingot", "minecraft:netherite_scrap",
            "minecraft:ancient_debris", "minecraft:emerald", "minecraft:emerald_block", "minecraft:gold_ingot",
            "minecraft:gold_block", "minecraft:iron_ingot", "minecraft:iron_block", "minecraft:lapis_lazuli",
            "minecraft:redstone", "minecraft:enchanted_golden_apple", "minecraft:golden_apple", "minecraft:totem_of_undying",
            "minecraft:ender_pearl", "minecraft:blaze_rod", "minecraft:nether_star", "minecraft:elytra",
            "minecraft:experience_bottle", "minecraft:enchanted_book", "minecraft:shulker_shell", "minecraft:coal", "minecraft:cooked_beef", "minecraft:bread"
    };

    private String progress(ServerPlayer p, CompanionData d) {
        StringBuilder sb = new StringBuilder();
        List<String> armor = new ArrayList<>();
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = p.getItemBySlot(slot);
            armor.add(st.isEmpty() ? "none" : st.getHoverName().getString() + (st.isEnchanted() ? " (enchanted)" : ""));
        }
        sb.append("Armor: ").append(String.join(", ", armor)).append(". ");
        Map<String, String> best = new LinkedHashMap<>();
        Map<String, Integer> bestLevel = new LinkedHashMap<>();
        List<ItemStack> all = new ArrayList<>(p.getInventory().items);
        all.addAll(p.getInventory().offhand);
        for (ItemStack st : all) {
            if (!(st.getItem() instanceof TieredItem ti)) continue;
            String path = ItemUtil.id(st);
            String kind = path.contains("pickaxe") ? "pickaxe" : path.contains("sword") ? "sword" : path.contains("_axe") ? "axe"
                    : path.contains("shovel") ? "shovel" : path.contains("hoe") ? "hoe" : null;
            if (kind == null) continue;
            int lvl = ti.getTier().getLevel() * 10 + (ti.getTier() == Tiers.NETHERITE ? 5 : 0) + (st.isEnchanted() ? 1 : 0);
            if (lvl >= bestLevel.getOrDefault(kind, -1)) {
                bestLevel.put(kind, lvl);
                String tier = ti.getTier() instanceof Tiers tt ? tt.name().toLowerCase(Locale.ROOT) : "modded";
                best.put(kind, tier + (st.isEnchanted() ? " (enchanted)" : ""));
            }
        }
        if (best.isEmpty()) sb.append("Tools: none. ");
        else {
            List<String> parts = new ArrayList<>();
            best.forEach((k, v) -> parts.add(k + " " + v));
            sb.append("Best tools: ").append(String.join(", ", parts)).append(". ");
        }
        List<String> vals = new ArrayList<>();
        for (String id : VALUABLES) {
            Item item = ItemUtil.byId(id);
            if (item == null) continue;
            int n = ItemUtil.countInInventory(p, ItemUtil.exactly(item));
            if (n > 0) vals.add(n + " " + ItemUtil.nameOf(id));
        }
        sb.append("On hand: ").append(vals.isEmpty() ? "nothing notable" : String.join(", ", vals)).append(". ");
        List<String> done = new ArrayList<>();
        for (String[] adv : KEY_ADVANCEMENTS) {
            Advancement a = mgr.server.getAdvancements().getAdvancement(ResourceLocation.tryParse(adv[0]));
            if (a != null && p.getAdvancements().getOrStartProgress(a).isDone()) done.add(adv[1]);
        }
        sb.append("Milestones: ").append(done.isEmpty() ? "none yet" : String.join(", ", done)).append(". ");
        sb.append("XP level ").append(p.experienceLevel).append(". World age ")
                .append(p.serverLevel().getGameTime() / 24000L).append(" days. Structures discovered: ").append(d.structures.size()).append(".");
        return sb.toString();
    }

    private String searchStorage(ServerPlayer p, String query, int radius) {
        if (query.isEmpty()) return "Error: give an item to search for.";
        int r = Math.max(4, Math.min(radius, CompanionConfig.STORAGE_SEARCH_RADIUS.get()));
        ServerLevel level = p.serverLevel();
        BlockPos c = p.blockPosition();
        Predicate<ItemStack> m = ItemUtil.matcher(query);
        record Hit(BlockPos pos, String container, List<String> items, int total, double dist) {}
        List<Hit> hits = new ArrayList<>();
        int scanned = 0, unlooted = 0;
        for (int cx = (c.getX() - r) >> 4; cx <= (c.getX() + r) >> 4; cx++) {
            for (int cz = (c.getZ() - r) >> 4; cz <= (c.getZ() + r) >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof ChestBlockEntity) && !(be instanceof BarrelBlockEntity)) continue;
                    BlockPos bp = be.getBlockPos();
                    double dist = Math.sqrt(c.distSqr(bp));
                    if (dist > r) continue;
                    scanned++;
                    // Read from NBT so we never trigger loot generation in unopened dungeon chests.
                    CompoundTag tag = be.saveWithoutMetadata();
                    if (tag.contains("LootTable")) { unlooted++; continue; }
                    Map<String, Integer> found = new LinkedHashMap<>();
                    int total = 0;
                    for (Tag it : tag.getList("Items", Tag.TAG_COMPOUND)) {
                        ItemStack st = ItemStack.of((CompoundTag) it);
                        if (!m.test(st)) continue;
                        found.merge(st.getHoverName().getString(), st.getCount(), Integer::sum);
                        total += st.getCount();
                    }
                    if (total == 0) continue;
                    List<String> items = new ArrayList<>();
                    found.forEach((k, v) -> items.add(v + "x " + k));
                    String cname = be.getBlockState().getBlock().getName().getString();
                    if (tag.contains("CustomName")) {
                        try {
                            var custom = net.minecraft.network.chat.Component.Serializer.fromJson(tag.getString("CustomName"));
                            if (custom != null) cname += " named '" + custom.getString() + "'";
                        } catch (Exception ignored) {
                        }
                    }
                    hits.add(new Hit(bp, cname, items, total, dist));
                }
            }
        }
        if (hits.isEmpty()) {
            return "No '" + query + "' found in " + scanned + " loaded chests/barrels within " + r + " blocks"
                    + (unlooted > 0 ? " (" + unlooted + " unopened loot containers skipped)" : "") + ".";
        }
        hits.sort(Comparator.comparingDouble(Hit::dist));
        CompanionData d = mgr.data();
        StringBuilder sb = new StringBuilder("Found '" + query + "' in " + hits.size() + " of " + scanned + " containers within " + r + " blocks:\n");
        int total = 0;
        for (int k = 0; k < hits.size(); k++) {
            Hit h = hits.get(k);
            total += h.total();
            if (k >= 12) continue;
            sb.append("- ").append(h.container()).append(" at ").append(Geo.pos(h.pos())).append(", ")
                    .append(Geo.relative(c, h.pos()));
            String in = placeAt(d, dim(level), h.pos());
            if (in != null) sb.append(", in '").append(in).append("'");
            sb.append(": ").append(String.join(", ", h.items())).append("\n");
        }
        if (hits.size() > 12) sb.append("...and ").append(hits.size() - 12).append(" more containers.\n");
        sb.append("Total: ").append(total).append(".");
        return sb.toString();
    }

    // =================================================================== places

    static String placeAt(CompanionData d, String dim, BlockPos pos) {
        CompanionData.Place best = null;
        double bestD = Double.MAX_VALUE;
        for (CompanionData.Place pl : d.places.values()) {
            if (!pl.dimension().equals(dim)) continue;
            double ds = Geo.distSq(pos, pl.x(), pl.y(), pl.z());
            if (ds <= (double) pl.radius() * pl.radius() && ds < bestD) {
                best = pl;
                bestD = ds;
            }
        }
        return best == null ? null : best.name();
    }

    private String location(ServerPlayer p, CompanionData d) {
        ServerLevel level = p.serverLevel();
        BlockPos pos = p.blockPosition();
        String dim = dim(level);
        StringBuilder sb = new StringBuilder();
        sb.append("At ").append(Geo.pos(pos)).append(" in ").append(dim).append(", biome ").append(biome(level, pos))
                .append(", facing ").append(p.getDirection().getName()).append(". ");
        boolean sky = level.canSeeSky(pos);
        sb.append(sky ? "Outdoors. " : pos.getY() < 50 ? "Underground. " : "Under a roof or cover. ");
        String in = placeAt(d, dim, pos);
        sb.append(in != null ? "Inside the marked place '" + in + "'. " : "Not inside any marked place. ");
        List<String> structs = StructureTracker.structuresAt(level, pos);
        if (!structs.isEmpty()) sb.append("Inside structure(s): ").append(String.join(", ", structs)).append(". ");
        List<CompanionData.Place> near = new ArrayList<>();
        for (CompanionData.Place pl : d.places.values()) if (pl.dimension().equals(dim)) near.add(pl);
        near.sort(Comparator.comparingDouble(pl -> Geo.distSq(pos, pl.x(), pl.y(), pl.z())));
        if (!near.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (int k = 0; k < Math.min(4, near.size()); k++) {
                var pl = near.get(k);
                parts.add("'" + pl.name() + "' " + Geo.relative(pos, new BlockPos(pl.x(), pl.y(), pl.z())));
            }
            sb.append("Nearest marked places: ").append(String.join("; ", parts)).append(".");
        }
        return sb.toString();
    }

    private String markPlace(ServerPlayer p, CompanionData d, String name, int radius, String note) {
        if (name.isEmpty()) return "Error: a place needs a name.";
        if (name.length() > 48) name = name.substring(0, 48);
        BlockPos pos = p.blockPosition();
        radius = Math.max(1, Math.min(radius, 512));
        CompanionData.Place pl = new CompanionData.Place(name, dim(p.serverLevel()), pos.getX(), pos.getY(), pos.getZ(), radius, note);
        boolean existed = d.places.put(name.toLowerCase(Locale.ROOT), pl) != null;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Marked place '{}' at {} in {}", name, Geo.pos(pos), pl.dimension());
        return (existed ? "Moved" : "Marked") + " '" + name + "' at " + Geo.pos(pos) + " in " + pl.dimension() + " (radius " + radius + ").";
    }

    private String removePlace(CompanionData d, String name) {
        CompanionData.Place pl = d.findPlace(name);
        if (pl == null) return "No place called '" + name + "'.";
        d.places.remove(pl.name().toLowerCase(Locale.ROOT));
        d.setDirty();
        return "Forgot '" + pl.name() + "'.";
    }

    private String listPlaces(ServerPlayer p, CompanionData d) {
        if (d.places.isEmpty()) return "No places marked yet.";
        BlockPos pos = p.blockPosition();
        String dim = dim(p.serverLevel());
        StringBuilder sb = new StringBuilder();
        for (CompanionData.Place pl : d.places.values()) {
            sb.append("- '").append(pl.name()).append("' ").append(Geo.pos(pl.x(), pl.y(), pl.z())).append(" ").append(pl.dimension());
            if (pl.dimension().equals(dim)) sb.append(", ").append(Geo.relative(pos, new BlockPos(pl.x(), pl.y(), pl.z())));
            if (!pl.note().isEmpty()) sb.append(" — ").append(pl.note());
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    private String directions(ServerPlayer p, CompanionData d, String target) {
        if (target.isEmpty()) return "Error: directions to what?";
        BlockPos pos = p.blockPosition();
        String dim = dim(p.serverLevel());
        CompanionData.Place pl = d.findPlace(target);
        String label;
        String tdim;
        BlockPos to;
        if (pl != null) {
            label = "'" + pl.name() + "'";
            tdim = pl.dimension();
            to = new BlockPos(pl.x(), pl.y(), pl.z());
        } else {
            String q = target.toLowerCase(Locale.ROOT).replace(' ', '_');
            CompanionData.KnownStructure best = null;
            double bestD = Double.MAX_VALUE;
            for (CompanionData.KnownStructure ks : d.structures) {
                if (!ks.id().contains(q)) continue;
                double ds = ks.dimension().equals(dim) ? Geo.distSq(pos, ks.x(), ks.y(), ks.z()) : 1e18;
                if (ds < bestD) { best = ks; bestD = ds; }
            }
            if (best == null) return "No marked place or recorded structure matches '" + target + "'. Known places: "
                    + (d.places.isEmpty() ? "none" : String.join(", ", d.places.values().stream().map(CompanionData.Place::name).toList())) + ".";
            label = "the " + best.id() + " (approximate centre)";
            tdim = best.dimension();
            to = new BlockPos(best.x(), best.y(), best.z());
        }
        if (!tdim.equals(dim)) return label + " is in " + tdim + " at " + Geo.pos(to) + "; the player is in " + dim + ".";
        return label + " is at " + Geo.pos(to) + ": " + Geo.relative(pos, to) + " from the player, "
                + Geo.bodyRelative(p.getYRot(), pos, to) + " relative to where they're facing (" + p.getDirection().getName() + ").";
    }

    private String listStructures(ServerPlayer p, CompanionData d) {
        if (d.structures.isEmpty()) return "No structures recorded yet. They're recorded when the player walks into one.";
        BlockPos pos = p.blockPosition();
        String dim = dim(p.serverLevel());
        List<CompanionData.KnownStructure> list = new ArrayList<>(d.structures);
        list.sort(Comparator.comparingDouble(ks -> ks.dimension().equals(dim) ? Geo.distSq(pos, ks.x(), ks.y(), ks.z()) : 1e18));
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < Math.min(25, list.size()); k++) {
            var ks = list.get(k);
            sb.append("- ").append(ks.id()).append(" near ").append(Geo.pos(ks.x(), ks.y(), ks.z()));
            if (ks.dimension().equals(dim)) sb.append(", ").append(Geo.relative(pos, new BlockPos(ks.x(), ks.y(), ks.z())));
            else sb.append(" in ").append(ks.dimension());
            sb.append("\n");
        }
        if (list.size() > 25) sb.append("...and ").append(list.size() - 25).append(" more.");
        return sb.toString().trim();
    }

    // =================================================================== memory & persona

    private String remember(CompanionData d, String note) {
        if (note.isEmpty()) return "Error: empty note.";
        if (note.length() > 200) note = note.substring(0, 200);
        d.addNote(note);
        return "Saved as note " + d.notes.size() + ".";
    }

    private String forget(CompanionData d, int number) {
        if (number < 1 || number > d.notes.size()) return "Error: no note number " + number + ".";
        String removed = d.notes.remove(number - 1);
        d.setDirty();
        return "Forgot: " + removed;
    }

    private String relationship(CompanionData d, int delta, String reason) {
        delta = Math.max(-15, Math.min(15, delta));
        d.adjustRelationship(delta);
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Relationship {}{} ({}) -> {}", delta >= 0 ? "+" : "", delta, reason, d.relationship);
        return "Relationship now " + d.relationship + " (" + d.relationshipLabel() + ").";
    }

    private String persona(CompanionData d, String mode) {
        boolean neutral = mode.equalsIgnoreCase("neutral");
        d.neutralMode = neutral;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Persona mode -> {}", neutral ? "neutral" : "character");
        return neutral ? "Neutral mode on. Answer plainly from now on, until asked to resume." : "Character mode restored. Welcome back.";
    }

    // =================================================================== world actions

    private String lightning(ServerPlayer p, CompanionData d, String reason) {
        if (!gate(CompanionConfig.ALLOW_LIGHTNING.get())) return "Error: lightning is disabled in the config.";
        ServerLevel level = p.serverLevel();
        long now = mgr.server.overworld().getGameTime();
        long cd = CompanionConfig.LIGHTNING_COOLDOWN_SECONDS.get() * 20L;
        if (now - d.lastLightningGameTime < cd)
            return "Lightning is on cooldown for another " + (cd - (now - d.lastLightningGameTime)) / 20 + " seconds. It did NOT happen.";
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) return "Error: couldn't create lightning.";
        bolt.moveTo(Vec3.atBottomCenterOf(p.blockPosition()));
        bolt.setVisualOnly(!CompanionConfig.LIGHTNING_DAMAGES.get());
        level.addFreshEntity(bolt);
        d.lastLightningGameTime = now;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] ACTION lightning on {} ({})", p.getGameProfile().getName(), reason);
        return "Lightning struck the player" + (CompanionConfig.LIGHTNING_DAMAGES.get() ? "." : " (cosmetic only).");
    }

    private String takeFromPlayer(ServerPlayer p, CompanionData d, String item, int count, String reason) {
        if (!gate(CompanionConfig.ALLOW_TAKE_ITEMS.get())) return "Error: taking items is disabled in the config.";
        if (item.isEmpty()) return "Error: take what?";
        count = Math.max(1, Math.min(count, CompanionConfig.MAX_TAKE_COUNT.get()));
        List<ItemStack> taken = ItemUtil.removeFromInventory(p, ItemUtil.matcher(item), count);
        if (taken.isEmpty()) return "The player has no '" + item + "' (armor is off-limits). Nothing taken.";
        for (ItemStack st : taken) ItemUtil.addToList(d.stash, st);
        d.setDirty();
        String what = ItemUtil.summarize(taken);
        UnseenCompanion.LOGGER.info("[UnseenCompanion] ACTION took from {}: {} ({})", p.getGameProfile().getName(), what, reason);
        return "Took " + what + " from the player into your stash.";
    }

    private String takeFromContainer(ServerPlayer p, CompanionData d, String item, int count) {
        if (!gate(CompanionConfig.ALLOW_TAKE_ITEMS.get())) return "Error: taking items is disabled in the config.";
        HitResult hit = p.pick(6.0D, 1.0F, false);
        if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK)
            return "The player isn't looking at any block. Nothing taken.";
        ServerLevel level = p.serverLevel();
        BlockPos pos = bhr.getBlockPos();
        BlockState state = level.getBlockState(pos);
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof RandomizableContainerBlockEntity rc) rc.unpackLootTable(p);
        Container container = null;
        if (state.getBlock() instanceof ChestBlock chest) container = ChestBlock.getContainer(chest, state, level, pos, true);
        if (container == null && be instanceof Container c) container = c;
        if (container == null) return "The player is looking at " + state.getBlock().getName().getString() + ", which isn't a container.";
        count = Math.max(1, Math.min(count, CompanionConfig.MAX_TAKE_COUNT.get()));
        Predicate<ItemStack> m = ItemUtil.matcher(item);
        List<ItemStack> taken = new ArrayList<>();
        int remaining = count;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack st = container.getItem(slot);
            if (!m.test(st)) continue;
            ItemStack got = container.removeItem(slot, Math.min(remaining, st.getCount()));
            remaining -= got.getCount();
            taken.add(got);
        }
        container.setChanged();
        if (taken.isEmpty()) return "No '" + item + "' in the " + state.getBlock().getName().getString() + " at " + Geo.pos(pos) + ". Nothing taken.";
        for (ItemStack st : taken) ItemUtil.addToList(d.stash, st);
        d.setDirty();
        String what = ItemUtil.summarize(taken);
        UnseenCompanion.LOGGER.info("[UnseenCompanion] ACTION took from container at {}: {}", Geo.pos(pos), what);
        return "Took " + what + " from the " + state.getBlock().getName().getString() + " at " + Geo.pos(pos) + " into your stash.";
    }

    private String returnFromStash(ServerPlayer p, CompanionData d, String item, int count) {
        if (!gate(CompanionConfig.ALLOW_TAKE_ITEMS.get())) return "Error: the stash is disabled in the config.";
        if (d.stash.isEmpty()) return "Your stash is empty.";
        List<ItemStack> out;
        if (item.equalsIgnoreCase("all") || item.isEmpty()) {
            out = new ArrayList<>(d.stash);
            d.stash.clear();
        } else {
            out = ItemUtil.takeFromList(d.stash, ItemUtil.matcher(item), Math.max(1, count));
        }
        if (out.isEmpty()) return "No '" + item + "' in your stash. Stash holds: " + ItemUtil.summarize(d.stash) + ".";
        for (ItemStack st : out) ItemUtil.give(p, st);
        d.setDirty();
        String what = ItemUtil.summarize(out);
        UnseenCompanion.LOGGER.info("[UnseenCompanion] ACTION returned from stash: {}", what);
        return "Returned " + what + " to the player.";
    }

    private String gift(ServerPlayer p, CompanionData d, String itemQuery, int count) {
        if (!gate(CompanionConfig.ALLOW_GIFTS.get())) return "Error: gifts are disabled in the config.";
        Item item = ItemUtil.resolve(itemQuery);
        if (item == null || !CompanionConfig.GIFT_ITEMS.get().contains(ItemUtil.id(item)))
            return "Error: you can only gift: " + String.join(", ", CompanionConfig.GIFT_ITEMS.get()) + ". Nothing given.";
        long now = mgr.server.overworld().getGameTime();
        long cd = CompanionConfig.GIFT_COOLDOWN_MINUTES.get() * 1200L;
        if (now - d.lastGiftGameTime < cd)
            return "Gift cooldown: " + (cd - (now - d.lastGiftGameTime)) / 1200 + " more minutes. Nothing given.";
        count = Math.max(1, Math.min(count, CompanionConfig.MAX_GIFT_COUNT.get()));
        ItemUtil.give(p, item, count);
        d.lastGiftGameTime = now;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] ACTION gift: {}x {}", count, ItemUtil.id(item));
        return "Gave the player " + count + "x " + ItemUtil.nameOf(ItemUtil.id(item)) + ".";
    }

    // =================================================================== offers

    private static String parsePrice(JsonElement el, List<Offer.ItemAmount> out) {
        if (el == null || !el.isJsonArray()) return null;
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (JsonElement e : el.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String q = s(o, "item");
            int n = i(o, "count", 1);
            Item item = ItemUtil.resolve(q);
            if (item == null) return "Unknown item '" + q + "'. Use exact ids like minecraft:diamond.";
            if (n < 1 || n > 2304) return "Bad count " + n + " for " + q + ".";
            merged.merge(ItemUtil.id(item), n, Integer::sum);
        }
        merged.forEach((k, v) -> out.add(new Offer.ItemAmount(k, v)));
        return null;
    }

    private String parseSteps(JsonElement el, List<Offer.TradeStep> out) {
        if (el == null || !el.isJsonArray() || el.getAsJsonArray().isEmpty()) return "A trade needs at least one step.";
        if (el.getAsJsonArray().size() > 6) return "Too many steps (max 6).";
        for (JsonElement e : el.getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            String from = s(o, "from");
            Item item = ItemUtil.resolve(s(o, "item"));
            int n = i(o, "count", 1);
            if (item == null) return "Unknown item '" + s(o, "item") + "'.";
            if (n < 1 || n > 2304) return "Bad count " + n + ".";
            out.add(new Offer.TradeStep(!from.equalsIgnoreCase("companion"), ItemUtil.id(item), n));
        }
        return null;
    }

    static String describePrice(List<Offer.ItemAmount> price) {
        if (price.isEmpty()) return "free";
        List<String> parts = new ArrayList<>();
        for (Offer.ItemAmount a : price) parts.add(a.count() + "x " + ItemUtil.nameOf(a.itemId()));
        return String.join(", ", parts);
    }

    static String describeSteps(List<Offer.TradeStep> steps) {
        List<String> parts = new ArrayList<>();
        int k = 1;
        for (Offer.TradeStep st : steps)
            parts.add((k++) + ". " + (st.fromPlayer() ? "you give " : "companion gives ") + st.count() + "x " + ItemUtil.nameOf(st.itemId()));
        return String.join("; ", parts);
    }

    private String priceAffordability(ServerPlayer p, List<Offer.ItemAmount> price) {
        List<String> missing = new ArrayList<>();
        for (Offer.ItemAmount a : price) {
            Item item = ItemUtil.byId(a.itemId());
            int have = item == null ? 0 : ItemUtil.countInInventory(p, ItemUtil.exactly(item));
            if (have < a.count()) missing.add(a.itemId() + " (has " + have + "/" + a.count() + ")");
        }
        return missing.isEmpty() ? "The player can currently afford it." : "The player currently can NOT afford: " + String.join(", ", missing) + ".";
    }

    private String proposeBuild(ServerPlayer p, CompanionData d, JsonObject a) {
        if (!CompanionConfig.ALLOW_COMMANDS.get()) return "Error: command plans are disabled in the config.";
        List<String> commands = new ArrayList<>();
        if (a.has("commands") && a.get("commands").isJsonArray())
            for (JsonElement e : a.getAsJsonArray("commands")) {
                String c = e.getAsString().trim();
                while (c.startsWith("/")) c = c.substring(1);
                if (!c.isEmpty()) commands.add(c);
            }
        if (commands.isEmpty()) return "Error: a build needs at least one command.";
        if (commands.size() > CompanionConfig.MAX_COMMANDS_PER_PLAN.get())
            return "Error: too many commands (" + commands.size() + " > " + CompanionConfig.MAX_COMMANDS_PER_PLAN.get() + "). Use fill more.";
        List<Offer.ItemAmount> price = new ArrayList<>();
        String err = parsePrice(a.get("price"), price);
        if (err != null) return "Error: " + err;

        Offer o = new Offer();
        o.type = Offer.Type.BUILD;
        o.description = s(a, "description");
        o.commands.addAll(commands);
        o.price.addAll(price);
        o.dimension = dim(p.serverLevel());
        o.x = p.getX(); o.y = p.getY(); o.z = p.getZ();
        o.xRot = p.getXRot(); o.yRot = p.getYRot();

        List<String> problems = CommandPlans.validate(mgr.server, o, p);
        if (!problems.isEmpty()) {
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Rejected build plan '{}': {}", o.description, problems);
            return "Plan NOT saved; fix these and propose again:\n" + String.join("\n", problems);
        }
        o.id = d.nextOfferId++;
        o.expiresAtGameTime = mgr.server.overworld().getGameTime() + CompanionConfig.OFFER_TIMEOUT_SECONDS.get() * 20L;
        d.offer = o;
        d.setDirty();
        offerChanged = true;
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Saved build plan #{} '{}' anchored at ({}, {}, {}) in {}, price: {}, commands:\n  {}",
                o.id, o.description, String.format(Locale.ROOT, "%.1f", o.x), String.format(Locale.ROOT, "%.1f", o.y),
                String.format(Locale.ROOT, "%.1f", o.z), o.dimension, describePrice(price), String.join("\n  ", commands));
        return "Build offer #" + o.id + " saved (" + commands.size() + " commands, price: " + describePrice(price) + "). "
                + priceAffordability(p, price) + " The player will see Accept/Decline buttons after your reply. "
                + "Nothing has been built yet — don't claim it has.";
    }

    private String reviseOffer(ServerPlayer p, CompanionData d, JsonObject a) {
        Offer o = d.offer;
        if (o == null) return "There's no open offer to revise.";
        if (o.type == Offer.Type.BUILD) {
            List<Offer.ItemAmount> price = new ArrayList<>();
            if (!a.has("price")) return "Error: give the new price (empty array to waive).";
            String err = parsePrice(a.get("price"), price);
            if (err != null) return "Error: " + err;
            String old = describePrice(o.price);
            o.price.clear();
            o.price.addAll(price);
            o.version++;
            o.expiresAtGameTime = mgr.server.overworld().getGameTime() + CompanionConfig.OFFER_TIMEOUT_SECONDS.get() * 20L;
            d.setDirty();
            offerChanged = true;
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Revised offer #{} v{}: price {} -> {}", o.id, o.version, old, describePrice(price));
            return "Offer #" + o.id + " revised: price now " + describePrice(price) + " (was " + old + "). " + priceAffordability(p, price);
        }
        List<Offer.TradeStep> steps = new ArrayList<>();
        String err = parseSteps(a.get("steps"), steps);
        if (err != null) return "Error: " + err;
        String own = companionCanCover(d, steps);
        if (own != null) return "Error: " + own;
        o.steps.clear();
        o.steps.addAll(steps);
        o.version++;
        o.expiresAtGameTime = mgr.server.overworld().getGameTime() + CompanionConfig.OFFER_TIMEOUT_SECONDS.get() * 20L;
        d.setDirty();
        offerChanged = true;
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Revised trade #{} v{}: {}", o.id, o.version, describeSteps(steps));
        return "Trade #" + o.id + " revised: " + describeSteps(steps);
    }

    private String cancelOffer(CompanionData d) {
        if (d.offer == null) return "No open offer.";
        int id = d.offer.id;
        d.offer = null;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Offer #{} withdrawn by companion", id);
        return "Offer #" + id + " withdrawn.";
    }

    private static String companionCanCover(CompanionData d, List<Offer.TradeStep> steps) {
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Offer.TradeStep st : steps) if (!st.fromPlayer()) need.merge(st.itemId(), st.count(), Integer::sum);
        List<String> missing = new ArrayList<>();
        need.forEach((id, n) -> {
            Item item = ItemUtil.byId(id);
            int have = item == null ? 0 : ItemUtil.countInList(d.stash, ItemUtil.exactly(item)) + ItemUtil.countInList(d.hoard, ItemUtil.exactly(item));
            if (have < n) missing.add(id + " (you have " + have + "/" + n + ")");
        });
        return missing.isEmpty() ? null : "you can't offer what you don't own: " + String.join(", ", missing)
                + ". Your stash: " + ItemUtil.summarize(d.stash) + "; hoard: " + ItemUtil.summarize(d.hoard) + ".";
    }

    private String proposeTrade(ServerPlayer p, CompanionData d, JsonObject a) {
        if (!gate(CompanionConfig.ALLOW_TRADES.get())) return "Error: trades are disabled in the config.";
        List<Offer.TradeStep> steps = new ArrayList<>();
        String err = parseSteps(a.get("steps"), steps);
        if (err != null) return "Error: " + err;
        String own = companionCanCover(d, steps);
        if (own != null) return "Error: " + own;
        Offer o = new Offer();
        o.type = Offer.Type.TRADE;
        o.id = d.nextOfferId++;
        o.description = s(a, "description");
        o.steps.addAll(steps);
        o.dimension = dim(p.serverLevel());
        o.expiresAtGameTime = mgr.server.overworld().getGameTime() + CompanionConfig.OFFER_TIMEOUT_SECONDS.get() * 20L;
        d.offer = o;
        d.setDirty();
        offerChanged = true;
        List<Offer.ItemAmount> playerSide = new ArrayList<>();
        for (Offer.TradeStep st : steps) if (st.fromPlayer()) playerSide.add(new Offer.ItemAmount(st.itemId(), st.count()));
        UnseenCompanion.LOGGER.info("[UnseenCompanion] Saved trade #{} '{}': {}", o.id, o.description, describeSteps(steps));
        return "Trade offer #" + o.id + " saved: " + describeSteps(steps) + ". " + priceAffordability(p, playerSide)
                + " The player will see Accept/Decline buttons after your reply.";
    }
}
