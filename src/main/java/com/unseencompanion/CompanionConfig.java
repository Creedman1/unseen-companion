package com.unseencompanion;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

/** Everything lives in config/unseencompanion-common.toml. */
public final class CompanionConfig {
    public enum ReplyLength { SHORT, MEDIUM, LONG }
    public enum AddressMode { ALL_MESSAGES, NAME_MENTIONED }

    public static final ForgeConfigSpec SPEC;

    // --- API ---
    public static final ForgeConfigSpec.ConfigValue<String> API_KEY;
    public static final ForgeConfigSpec.ConfigValue<String> API_BASE_URL;
    public static final ForgeConfigSpec.ConfigValue<String> MODEL;
    public static final ForgeConfigSpec.ConfigValue<String> REASONING_EFFORT;
    public static final ForgeConfigSpec.EnumValue<ReplyLength> REPLY_LENGTH;
    public static final ForgeConfigSpec.IntValue MAX_OUTPUT_TOKENS;
    public static final ForgeConfigSpec.IntValue REQUEST_TIMEOUT_SECONDS;
    public static final ForgeConfigSpec.IntValue MAX_TOOL_ROUNDS;
    public static final ForgeConfigSpec.IntValue HISTORY_SIZE;

    // --- Chat ---
    public static final ForgeConfigSpec.EnumValue<AddressMode> ADDRESS_MODE;
    public static final ForgeConfigSpec.BooleanValue FAKE_JOIN_MESSAGE;

    // --- World actions ---
    public static final ForgeConfigSpec.BooleanValue WORLD_ACTIONS;
    public static final ForgeConfigSpec.BooleanValue ALLOW_LIGHTNING;
    public static final ForgeConfigSpec.BooleanValue LIGHTNING_DAMAGES;
    public static final ForgeConfigSpec.IntValue LIGHTNING_COOLDOWN_SECONDS;
    public static final ForgeConfigSpec.BooleanValue ALLOW_TAKE_ITEMS;
    public static final ForgeConfigSpec.IntValue MAX_TAKE_COUNT;
    public static final ForgeConfigSpec.BooleanValue ALLOW_GIFTS;
    public static final ForgeConfigSpec.IntValue GIFT_COOLDOWN_MINUTES;
    public static final ForgeConfigSpec.IntValue MAX_GIFT_COUNT;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> GIFT_ITEMS;
    public static final ForgeConfigSpec.BooleanValue ALLOW_TRADES;

    // --- Builds / commands ---
    public static final ForgeConfigSpec.BooleanValue ALLOW_COMMANDS;
    public static final ForgeConfigSpec.IntValue COMMAND_PERMISSION_LEVEL;
    public static final ForgeConfigSpec.IntValue MAX_COMMANDS_PER_PLAN;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> BLOCKED_COMMANDS;
    public static final ForgeConfigSpec.IntValue OFFER_TIMEOUT_SECONDS;

    // --- Proactive ---
    public static final ForgeConfigSpec.BooleanValue PROACTIVE;
    public static final ForgeConfigSpec.IntValue PROACTIVE_MIN_MINUTES;
    public static final ForgeConfigSpec.IntValue PROACTIVE_MAX_MINUTES;
    public static final ForgeConfigSpec.BooleanValue GREET_ON_JOIN;
    public static final ForgeConfigSpec.BooleanValue COMMENT_ON_STRUCTURES;
    public static final ForgeConfigSpec.BooleanValue REACT_TO_DEATH;
    public static final ForgeConfigSpec.BooleanValue REACT_TO_OFFERS;

    // --- Awareness ---
    public static final ForgeConfigSpec.IntValue STORAGE_SEARCH_RADIUS;
    public static final ForgeConfigSpec.IntValue DEFAULT_PLACE_RADIUS;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();

        b.comment("OpenAI connection").push("api");
        API_KEY = b.comment("Your OpenAI API key (sk-...). If left empty, the OPENAI_API_KEY environment variable is used.")
                .define("apiKey", "");
        API_BASE_URL = b.comment("Base URL of the OpenAI API. Only change this if you know why.")
                .define("baseUrl", "https://api.openai.com/v1");
        MODEL = b.comment("Model name sent to the Responses API, e.g. gpt-5-mini, gpt-5, gpt-4.1-mini.")
                .define("model", "gpt-5-mini");
        REASONING_EFFORT = b.comment("Reasoning effort for reasoning models: none, minimal, low, medium, high (whatever your model supports).",
                        "Use 'off' to not send any reasoning settings (needed for non-reasoning models like gpt-4.1).",
                        "If the API rejects the setting, the mod logs a warning and retries without it.")
                .define("reasoningEffort", "low");
        REPLY_LENGTH = b.comment("How chatty the companion is: SHORT, MEDIUM or LONG.")
                .defineEnum("replyLength", ReplyLength.SHORT);
        MAX_OUTPUT_TOKENS = b.comment("Hard cap on output tokens per API call. Reasoning tokens count against this, so don't set it too low.")
                .defineInRange("maxOutputTokens", 3000, 256, 32000);
        REQUEST_TIMEOUT_SECONDS = b.comment("HTTP timeout per API call, in seconds.")
                .defineInRange("requestTimeoutSeconds", 90, 10, 600);
        MAX_TOOL_ROUNDS = b.comment("Maximum rounds of tool use (inventory lookups, actions, ...) per reply.")
                .defineInRange("maxToolRounds", 6, 1, 20);
        HISTORY_SIZE = b.comment("How many recent chat messages (both sides) are sent as conversation history.")
                .defineInRange("historySize", 24, 0, 200);
        b.pop();

        b.comment("Chat behaviour").push("chat");
        ADDRESS_MODE = b.comment("ALL_MESSAGES: every chat message goes to the companion. NAME_MENTIONED: only messages containing its name.")
                .defineEnum("addressMode", AddressMode.ALL_MESSAGES);
        FAKE_JOIN_MESSAGE = b.comment("Show a yellow '<name> joined the game' line when you enter the world.")
                .define("fakeJoinMessage", true);
        b.pop();

        b.comment("Things the companion may do to your world. Set worldActions=false to disable all of them at once.").push("actions");
        WORLD_ACTIONS = b.define("worldActions", true);
        ALLOW_LIGHTNING = b.comment("May strike you with lightning.").define("allowLightning", true);
        LIGHTNING_DAMAGES = b.comment("If false, lightning is purely cosmetic.").define("lightningDamages", true);
        LIGHTNING_COOLDOWN_SECONDS = b.defineInRange("lightningCooldownSeconds", 300, 0, 86400);
        ALLOW_TAKE_ITEMS = b.comment("May take items from your inventory or from the container you're looking at. Taken items go to a recoverable stash.")
                .define("allowTakeItems", true);
        MAX_TAKE_COUNT = b.defineInRange("maxTakeCount", 16, 1, 64);
        ALLOW_GIFTS = b.comment("May occasionally give you a small gift from the giftItems list.").define("allowGifts", true);
        GIFT_COOLDOWN_MINUTES = b.comment("In-game minutes (real minutes while unpaused) between gifts.")
                .defineInRange("giftCooldownMinutes", 40, 0, 10000);
        MAX_GIFT_COUNT = b.defineInRange("maxGiftCount", 3, 1, 64);
        GIFT_ITEMS = b.comment("Items the companion is allowed to conjure as gifts.")
                .defineList("giftItems", List.of(
                        "minecraft:cookie", "minecraft:apple", "minecraft:bread", "minecraft:torch",
                        "minecraft:iron_nugget", "minecraft:gold_nugget", "minecraft:emerald",
                        "minecraft:poppy", "minecraft:dandelion", "minecraft:sweet_berries",
                        "minecraft:experience_bottle", "minecraft:name_tag", "minecraft:pumpkin_pie"),
                        o -> o instanceof String);
        ALLOW_TRADES = b.comment("May propose item trades (you must accept them).").define("allowTrades", true);
        b.pop();

        b.comment("Requested builds: the companion writes a command plan and names a price; nothing runs until you accept.").push("builds");
        ALLOW_COMMANDS = b.comment("Allow the companion to propose command plans at all.").define("allowCommands", true);
        COMMAND_PERMISSION_LEVEL = b.comment("Permission level the saved commands run with (2 = setblock/fill/summon).")
                .defineInRange("commandPermissionLevel", 2, 0, 4);
        MAX_COMMANDS_PER_PLAN = b.defineInRange("maxCommandsPerPlan", 64, 1, 1000);
        BLOCKED_COMMANDS = b.comment("Commands (root names) the companion may never include in a plan, including after 'execute ... run'.")
                .defineList("blockedCommands", List.of(
                        "op", "deop", "ban", "ban-ip", "pardon", "pardon-ip", "kick", "whitelist", "stop",
                        "save-all", "save-off", "save-on", "publish", "reload", "debug", "perf", "jfr",
                        "datapack", "gamerule", "gamemode", "defaultgamemode", "difficulty", "give", "item",
                        "enchant", "xp", "experience", "loot", "forceload", "worldborder", "setworldspawn", "companion"),
                        o -> o instanceof String);
        OFFER_TIMEOUT_SECONDS = b.comment("How long (in unpaused game seconds) a build or trade offer stays open.")
                .defineInRange("offerTimeoutSeconds", 300, 10, 86400);
        b.pop();

        b.comment("Unprompted messages").push("proactive");
        PROACTIVE = b.comment("Allow occasional unprompted check-ins, offering requests and structure comments.")
                .define("enabled", true);
        PROACTIVE_MIN_MINUTES = b.defineInRange("minIntervalMinutes", 10, 1, 1440);
        PROACTIVE_MAX_MINUTES = b.defineInRange("maxIntervalMinutes", 25, 1, 1440);
        GREET_ON_JOIN = b.comment("Say something when you enter the world.").define("greetOnJoin", true);
        COMMENT_ON_STRUCTURES = b.comment("Comment when you walk into a structure it hasn't noticed before (requires enabled=true).")
                .define("commentOnStructures", true);
        REACT_TO_DEATH = b.comment("React when you die. Not affected by enabled=false.").define("reactToDeath", true);
        REACT_TO_OFFERS = b.comment("React when you accept/decline an offer. Not affected by enabled=false.").define("reactToOffers", true);
        b.pop();

        b.comment("Awareness").push("awareness");
        STORAGE_SEARCH_RADIUS = b.comment("Radius (blocks) for searching loaded chests and barrels.")
                .defineInRange("storageSearchRadius", 48, 4, 256);
        DEFAULT_PLACE_RADIUS = b.comment("Default radius (blocks) of a marked place, used for 'what room am I in'.")
                .defineInRange("defaultPlaceRadius", 8, 1, 512);
        b.pop();

        SPEC = b.build();
    }

    public static String apiKey() {
        String k = API_KEY.get().trim();
        if (k.isEmpty()) {
            String env = System.getenv("OPENAI_API_KEY");
            if (env != null) k = env.trim();
        }
        return k;
    }

    public static boolean actions() { return WORLD_ACTIONS.get(); }

    private CompanionConfig() {}
}
