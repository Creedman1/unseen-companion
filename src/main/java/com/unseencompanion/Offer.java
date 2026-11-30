package com.unseencompanion;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;

/**
 * A pending deal the player can accept or decline: either a build (saved command plan + price)
 * or a trade (ordered item transfers). The model can create and revise these; only the player can accept.
 */
public final class Offer {
    public enum Type { BUILD, TRADE }

    /** A quantity of one exact item, by registry id. */
    public record ItemAmount(String itemId, int count) {}

    /** One step of a trade. fromPlayer=true: the player hands it over; false: the companion hands it over. */
    public record TradeStep(boolean fromPlayer, String itemId, int count) {}

    public int id;
    public int version = 1;
    public Type type;
    public String description = "";
    public final List<String> commands = new ArrayList<>();
    public final List<ItemAmount> price = new ArrayList<>();
    public final List<TradeStep> steps = new ArrayList<>();
    // Where and how the command plan is anchored (the player's position/rotation when it was proposed).
    public String dimension = "minecraft:overworld";
    public double x, y, z;
    public float xRot, yRot;
    public long expiresAtGameTime;

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("id", id);
        t.putInt("version", version);
        t.putString("type", type.name());
        t.putString("desc", description);
        ListTag c = new ListTag();
        for (String s : commands) c.add(StringTag.valueOf(s));
        t.put("commands", c);
        ListTag p = new ListTag();
        for (ItemAmount a : price) {
            CompoundTag e = new CompoundTag();
            e.putString("item", a.itemId());
            e.putInt("count", a.count());
            p.add(e);
        }
        t.put("price", p);
        ListTag st = new ListTag();
        for (TradeStep s : steps) {
            CompoundTag e = new CompoundTag();
            e.putBoolean("fromPlayer", s.fromPlayer());
            e.putString("item", s.itemId());
            e.putInt("count", s.count());
            st.add(e);
        }
        t.put("steps", st);
        t.putString("dim", dimension);
        t.putDouble("x", x); t.putDouble("y", y); t.putDouble("z", z);
        t.putFloat("xRot", xRot); t.putFloat("yRot", yRot);
        t.putLong("expires", expiresAtGameTime);
        return t;
    }

    public static Offer load(CompoundTag t) {
        Offer o = new Offer();
        o.id = t.getInt("id");
        o.version = t.getInt("version");
        try {
            o.type = Type.valueOf(t.getString("type"));
        } catch (IllegalArgumentException e) {
            o.type = Type.BUILD;
        }
        o.description = t.getString("desc");
        for (Tag x : t.getList("commands", Tag.TAG_STRING)) o.commands.add(x.getAsString());
        for (Tag x : t.getList("price", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            o.price.add(new ItemAmount(e.getString("item"), e.getInt("count")));
        }
        for (Tag x : t.getList("steps", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            o.steps.add(new TradeStep(e.getBoolean("fromPlayer"), e.getString("item"), e.getInt("count")));
        }
        o.dimension = t.getString("dim");
        o.x = t.getDouble("x"); o.y = t.getDouble("y"); o.z = t.getDouble("z");
        o.xRot = t.getFloat("xRot"); o.yRot = t.getFloat("yRot");
        o.expiresAtGameTime = t.getLong("expires");
        return o;
    }
}
