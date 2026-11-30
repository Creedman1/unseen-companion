package com.unseencompanion;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Everything the companion knows about one world. Stored in data/unseencompanion.dat of the world save.
 * Only touch this from the server thread.
 */
public final class CompanionData extends SavedData {
    private static final String FILE = "unseencompanion";
    public static final int MAX_NOTES = 40;

    private static final String[] NAMES = {
            "Mothwick", "Grimsby", "Nettle", "Sorrel", "Pickle", "Murk", "Bramble", "Quill",
            "Fennick", "Old Wick", "Tansy", "Crumb", "Hob", "Sable", "Gloam", "Thistle", "Morrow", "Pell"
    };
    private static final String[] TEMPERAMENTS = {
            "smug and theatrical; quietly convinced it is the true owner of this world and the player is a tenant",
            "petty and grudge-keeping; keeps a meticulous mental ledger of every slight, real or imagined",
            "deadpan and sardonic; aggressively unimpressed by everything the player does",
            "greedy and transactional; sees every request as a business opportunity and every chest as a potential tip jar",
            "needy and dramatic; delighted by attention, wounded by being ignored, prone to sulking",
            "gleefully chaotic; finds the player's misfortunes hilarious and occasionally helps them along"
    };

    public String name = "Mothwick";
    public String temperament = TEMPERAMENTS[0];
    public int relationship = 0;
    public boolean neutralMode = false;
    public boolean introduced = false;
    public long lastGiftGameTime = Long.MIN_VALUE / 2;
    public long lastLightningGameTime = Long.MIN_VALUE / 2;
    public int nextOfferId = 1;

    public final List<String> notes = new ArrayList<>();
    public final List<HistoryEntry> history = new ArrayList<>();
    public final Map<String, Place> places = new LinkedHashMap<>();
    public final List<KnownStructure> structures = new ArrayList<>();
    /** Items the companion took from the player. Recoverable. */
    public final List<ItemStack> stash = new ArrayList<>();
    /** Payments and offerings. The companion's own property. */
    public final List<ItemStack> hoard = new ArrayList<>();
    @Nullable public Offer offer;

    public record HistoryEntry(String role, String text) {}

    public record Place(String name, String dimension, int x, int y, int z, int radius, String note) {
        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("name", name); t.putString("dim", dimension);
            t.putInt("x", x); t.putInt("y", y); t.putInt("z", z);
            t.putInt("r", radius); t.putString("note", note);
            return t;
        }
        static Place load(CompoundTag t) {
            return new Place(t.getString("name"), t.getString("dim"), t.getInt("x"), t.getInt("y"), t.getInt("z"),
                    t.getInt("r"), t.getString("note"));
        }
    }

    public record KnownStructure(String id, String dimension, int x, int y, int z, long chunkKey, long firstSeen) {
        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("id", id); t.putString("dim", dimension);
            t.putInt("x", x); t.putInt("y", y); t.putInt("z", z);
            t.putLong("chunk", chunkKey); t.putLong("seen", firstSeen);
            return t;
        }
        static KnownStructure load(CompoundTag t) {
            return new KnownStructure(t.getString("id"), t.getString("dim"), t.getInt("x"), t.getInt("y"), t.getInt("z"),
                    t.getLong("chunk"), t.getLong("seen"));
        }
    }

    public static CompanionData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(CompanionData::load, CompanionData::create, FILE);
    }

    private static CompanionData create() {
        CompanionData d = new CompanionData();
        Random r = new Random();
        d.name = NAMES[r.nextInt(NAMES.length)];
        d.temperament = TEMPERAMENTS[r.nextInt(TEMPERAMENTS.length)];
        d.relationship = r.nextInt(21) - 10;
        d.setDirty();
        UnseenCompanion.LOGGER.info("[UnseenCompanion] New companion for this world: {} ({})", d.name, d.temperament);
        return d;
    }

    // ---------------------------------------------------------------- helpers

    public void addHistory(String role, String text) {
        history.add(new HistoryEntry(role, text));
        int cap = Math.max(CompanionConfig.HISTORY_SIZE.get(), 0) + 20;
        while (history.size() > cap) history.remove(0);
        setDirty();
    }

    public void addNote(String note) {
        notes.add(note);
        while (notes.size() > MAX_NOTES) notes.remove(0);
        setDirty();
    }

    public void adjustRelationship(int delta) {
        relationship = Math.max(-100, Math.min(100, relationship + delta));
        setDirty();
    }

    public String relationshipLabel() {
        if (relationship <= -60) return "despises the player";
        if (relationship <= -20) return "dislikes the player";
        if (relationship < 20) return "tolerates the player";
        if (relationship < 60) return "is fond of the player (would never admit it)";
        return "is devoted to the player (would rather die than admit it)";
    }

    @Nullable
    public Place findPlace(String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        Place exact = places.get(q);
        if (exact != null) return exact;
        for (Place p : places.values()) if (p.name().toLowerCase(Locale.ROOT).contains(q)) return p;
        return null;
    }

    public boolean knowsStructure(String id, long chunkKey) {
        for (KnownStructure s : structures) if (s.chunkKey() == chunkKey && s.id().equals(id)) return true;
        return false;
    }

    // ---------------------------------------------------------------- NBT

    public static CompanionData load(CompoundTag tag) {
        CompanionData d = new CompanionData();
        d.name = tag.getString("name");
        d.temperament = tag.getString("temperament");
        d.relationship = tag.getInt("relationship");
        d.neutralMode = tag.getBoolean("neutral");
        d.introduced = tag.getBoolean("introduced");
        if (tag.contains("lastGift")) d.lastGiftGameTime = tag.getLong("lastGift");
        if (tag.contains("lastLightning")) d.lastLightningGameTime = tag.getLong("lastLightning");
        d.nextOfferId = Math.max(1, tag.getInt("nextOfferId"));
        for (Tag t : tag.getList("notes", Tag.TAG_STRING)) d.notes.add(t.getAsString());
        for (Tag t : tag.getList("history", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            d.history.add(new HistoryEntry(c.getString("role"), c.getString("text")));
        }
        for (Tag t : tag.getList("places", Tag.TAG_COMPOUND)) {
            Place p = Place.load((CompoundTag) t);
            d.places.put(p.name().toLowerCase(Locale.ROOT), p);
        }
        for (Tag t : tag.getList("structures", Tag.TAG_COMPOUND)) d.structures.add(KnownStructure.load((CompoundTag) t));
        loadItems(tag.getList("stash", Tag.TAG_COMPOUND), d.stash);
        loadItems(tag.getList("hoard", Tag.TAG_COMPOUND), d.hoard);
        if (tag.contains("offer")) d.offer = Offer.load(tag.getCompound("offer"));
        if (d.name.isEmpty()) d.name = NAMES[0];
        if (d.temperament.isEmpty()) d.temperament = TEMPERAMENTS[0];
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putString("name", name);
        tag.putString("temperament", temperament);
        tag.putInt("relationship", relationship);
        tag.putBoolean("neutral", neutralMode);
        tag.putBoolean("introduced", introduced);
        tag.putLong("lastGift", lastGiftGameTime);
        tag.putLong("lastLightning", lastLightningGameTime);
        tag.putInt("nextOfferId", nextOfferId);
        ListTag n = new ListTag();
        for (String s : notes) n.add(StringTag.valueOf(s));
        tag.put("notes", n);
        ListTag h = new ListTag();
        for (HistoryEntry e : history) {
            CompoundTag c = new CompoundTag();
            c.putString("role", e.role());
            c.putString("text", e.text());
            h.add(c);
        }
        tag.put("history", h);
        ListTag p = new ListTag();
        for (Place pl : places.values()) p.add(pl.save());
        tag.put("places", p);
        ListTag s = new ListTag();
        for (KnownStructure ks : structures) s.add(ks.save());
        tag.put("structures", s);
        tag.put("stash", saveItems(stash));
        tag.put("hoard", saveItems(hoard));
        if (offer != null) tag.put("offer", offer.save());
        return tag;
    }

    static ListTag saveItems(List<ItemStack> items) {
        ListTag l = new ListTag();
        for (ItemStack st : items) if (!st.isEmpty()) l.add(st.save(new CompoundTag()));
        return l;
    }

    static void loadItems(ListTag l, List<ItemStack> into) {
        for (Tag t : l) {
            ItemStack st = ItemStack.of((CompoundTag) t);
            if (!st.isEmpty()) into.add(st);
        }
    }
}
