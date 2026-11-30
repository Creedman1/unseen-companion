package com.unseencompanion;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

public final class ItemUtil {
    private ItemUtil() {}

    public static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    public static String id(ItemStack stack) {
        return id(stack.getItem());
    }

    private static String norm(String s) {
        return s.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
    }

    /** The word itself plus every plausible singular form ("cookies" -> cookie, "berries" -> berry, "torches" -> torch). */
    private static List<String> forms(String s) {
        List<String> out = new ArrayList<>();
        out.add(s);
        if (s.endsWith("ies") && s.length() > 4) out.add(s.substring(0, s.length() - 3) + "y");
        if (s.endsWith("es") && s.length() > 3) out.add(s.substring(0, s.length() - 2));
        if (s.endsWith("s") && !s.endsWith("ss") && s.length() > 2) out.add(s.substring(0, s.length() - 1));
        return out;
    }

    /** Loose match: "diamonds", "Oak Log", "minecraft:oak_log", "pickaxe" all work. */
    public static Predicate<ItemStack> matcher(String query) {
        String raw = query.trim().toLowerCase(Locale.ROOT);
        String q = norm(raw);
        List<String> qForms = forms(q);
        List<String> rawForms = forms(raw);
        boolean exact = q.contains(":");
        return stack -> {
            if (stack.isEmpty()) return false;
            String id = id(stack);
            if (exact) return id.equals(q);
            String path = id.substring(id.indexOf(':') + 1);
            for (String f : qForms) if (path.contains(f)) return true;
            String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
            for (String f : rawForms) if (name.contains(f)) return true;
            return false;
        };
    }

    /** Resolve a query to one specific item, preferring exact ids/paths. Returns null if nothing sensible matches. */
    @Nullable
    public static Item resolve(String query) {
        if (query == null || query.isBlank()) return null;
        String q = norm(query);
        List<String> qForms = forms(q);
        for (String f : qForms) {
            ResourceLocation rl = ResourceLocation.tryParse(f.contains(":") ? f : "minecraft:" + f);
            if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) return BuiltInRegistries.ITEM.get(rl);
        }
        if (q.contains(":")) return null;
        // exact path match in any namespace, then display-name match
        for (Item item : BuiltInRegistries.ITEM) {
            String path = BuiltInRegistries.ITEM.getKey(item).getPath();
            if (qForms.contains(path)) return item;
        }
        List<String> rawForms = forms(query.trim().toLowerCase(Locale.ROOT));
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) continue;
            String name = new ItemStack(item).getHoverName().getString().toLowerCase(Locale.ROOT);
            if (rawForms.contains(name)) return item;
        }
        return null;
    }

    public static String describe(ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        sb.append(stack.getCount()).append("x ").append(stack.getHoverName().getString());
        if (stack.hasCustomHoverName()) sb.append(" (renamed ").append(stack.getItem().getDescription().getString()).append(")");
        sb.append(" [").append(id(stack)).append("]");
        if (stack.isDamageableItem()) {
            int max = stack.getMaxDamage();
            int left = max - stack.getDamageValue();
            sb.append(", durability ").append(left).append("/").append(max)
                    .append(" (").append(Math.round(100.0 * left / max)).append("%)");
        }
        Map<Enchantment, Integer> ench = EnchantmentHelper.getEnchantments(stack);
        if (!ench.isEmpty()) {
            List<String> names = new ArrayList<>();
            ench.forEach((e, lvl) -> names.add(e.getFullname(lvl).getString()));
            sb.append(", enchanted: ").append(String.join(", ", names));
        }
        return sb.toString();
    }

    public static String nameOf(String itemId) {
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return itemId;
        return new ItemStack(BuiltInRegistries.ITEM.get(rl)).getHoverName().getString();
    }

    @Nullable
    public static Item byId(String itemId) {
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return null;
        return BuiltInRegistries.ITEM.get(rl);
    }

    // ------------------------------------------------------------ player inventory (main + offhand, never armor)

    private static List<NonNullList<ItemStack>> takeable(ServerPlayer p) {
        return List.of(p.getInventory().items, p.getInventory().offhand);
    }

    public static int countInInventory(ServerPlayer p, Predicate<ItemStack> m) {
        int n = 0;
        for (NonNullList<ItemStack> list : takeable(p)) for (ItemStack s : list) if (m.test(s)) n += s.getCount();
        return n;
    }

    /** Removes up to amount matching items, preferring plain (un-enchanted, unnamed) stacks. */
    public static List<ItemStack> removeFromInventory(ServerPlayer p, Predicate<ItemStack> m, int amount) {
        List<ItemStack> out = new ArrayList<>();
        int remaining = amount;
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (NonNullList<ItemStack> list : takeable(p)) {
                for (ItemStack s : list) {
                    if (remaining <= 0) break;
                    if (!m.test(s)) continue;
                    boolean fancy = s.hasTag();
                    if (pass == 0 && fancy) continue;
                    if (pass == 1 && !fancy) continue;
                    int take = Math.min(remaining, s.getCount());
                    out.add(s.split(take));
                    remaining -= take;
                }
            }
        }
        p.getInventory().setChanged();
        p.containerMenu.broadcastChanges();
        return out;
    }

    public static void give(ServerPlayer p, ItemStack stack) {
        ItemStack copy = stack.copy();
        if (!p.getInventory().add(copy) || !copy.isEmpty()) {
            if (!copy.isEmpty()) p.drop(copy, false);
        }
        p.containerMenu.broadcastChanges();
    }

    /** Gives count of an item, split into proper stack sizes. */
    public static void give(ServerPlayer p, Item item, int count) {
        int max = new ItemStack(item).getMaxStackSize();
        while (count > 0) {
            int n = Math.min(max, count);
            give(p, new ItemStack(item, n));
            count -= n;
        }
    }

    // ------------------------------------------------------------ companion-owned lists (stash / hoard)

    public static void addToList(List<ItemStack> list, ItemStack stack) {
        ItemStack s = stack.copy();
        for (ItemStack existing : list) {
            if (s.isEmpty()) break;
            if (ItemStack.isSameItemSameTags(existing, s) && existing.getCount() < existing.getMaxStackSize()) {
                int move = Math.min(s.getCount(), existing.getMaxStackSize() - existing.getCount());
                existing.grow(move);
                s.shrink(move);
            }
        }
        while (!s.isEmpty()) list.add(s.split(Math.min(s.getCount(), s.getMaxStackSize())));
    }

    public static int countInList(List<ItemStack> list, Predicate<ItemStack> m) {
        int n = 0;
        for (ItemStack s : list) if (m.test(s)) n += s.getCount();
        return n;
    }

    public static List<ItemStack> takeFromList(List<ItemStack> list, Predicate<ItemStack> m, int amount) {
        List<ItemStack> out = new ArrayList<>();
        int remaining = amount;
        for (ItemStack s : list) {
            if (remaining <= 0) break;
            if (!m.test(s)) continue;
            int take = Math.min(remaining, s.getCount());
            out.add(s.split(take));
            remaining -= take;
        }
        list.removeIf(ItemStack::isEmpty);
        return out;
    }

    public static String summarize(List<ItemStack> stacks) {
        if (stacks.isEmpty()) return "nothing";
        Map<String, Integer> merged = new java.util.LinkedHashMap<>();
        for (ItemStack s : stacks) if (!s.isEmpty()) merged.merge(s.getHoverName().getString(), s.getCount(), Integer::sum);
        if (merged.isEmpty()) return "nothing";
        List<String> parts = new ArrayList<>();
        merged.forEach((name, n) -> parts.add(n + "x " + name));
        return String.join(", ", parts);
    }

    public static Predicate<ItemStack> exactly(Item item) {
        return s -> !s.isEmpty() && s.is(item);
    }
}
