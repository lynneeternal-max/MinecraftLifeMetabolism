package com.metabolism.metabolismmod.book;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Book-only successful consumption counts; these never drive XP or its lifetime decay. */
public final class FoodBookDiscovery {
    private static final String BOOK_COUNTS = "book_consumption_counts";
    private static final String GROWTH_COUNTS = "lifetime_consumption_counts";

    private FoodBookDiscovery() {}

    /**
     * Returns an independent merged view without writing, migrating or repairing saved data.
     * Existing growth records remain evidence of past consumption before book tracking existed.
     */
    public static CompoundTag counts(CompoundTag data) {
        CompoundTag growth = table(data, GROWTH_COUNTS, false);
        CompoundTag book = table(data, BOOK_COUNTS, true);
        CompoundTag combined = growth.copy();
        for (String id : book.getAllKeys()) {
            combined.putLong(id, Math.max(combined.getLong(id), book.getLong(id)));
        }
        return combined;
    }

    /**
     * Call only after a verified successful consumption, while preparing its atomic settlement.
     * Reads consumption-before values from current and writes only the candidate pending tag.
     * A newly observed ID starts from its known growth count, but an existing book count wins.
     */
    public static void record(CompoundTag current, CompoundTag pending, ResourceLocation id) {
        if (id == null) throw new IllegalArgumentException("Missing consumed food identity");
        CompoundTag growth = table(current, GROWTH_COUNTS, false);
        CompoundTag book = table(current, BOOK_COUNTS, true);
        String key = id.toString();
        long previous = book.contains(key, Tag.TAG_LONG) ? book.getLong(key) : growth.getLong(key);
        long next = Math.incrementExact(previous);
        CompoundTag updated = book.copy();
        updated.putLong(key, next);
        pending.put(BOOK_COUNTS, updated);
    }

    private static CompoundTag table(CompoundTag data, String name, boolean optional) {
        if (!data.contains(name)) {
            if (optional) return new CompoundTag();
            throw new IllegalArgumentException("Missing " + name);
        }
        if (!data.contains(name, Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid " + name);
        CompoundTag values = data.getCompound(name);
        for (String key : values.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null || !id.toString().equals(key) || !values.contains(key, Tag.TAG_LONG)
                    || values.getLong(key) < 0) {
                throw new IllegalArgumentException("Invalid consumption count in " + name + ": " + key);
            }
        }
        return values;
    }
}
