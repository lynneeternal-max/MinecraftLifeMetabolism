package com.metabolism.metabolismmod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Prepares one consumption without modifying the live player's data. */
public final class ConsumptionSettlement {
    private ConsumptionSettlement() {}

    /** Bonus values are the applied whole-heart HP, shared by attributes and notifications. */
    public record Pending(CompoundTag data, double awardedXp, long lifetimeCount,
                          double oldBonus, double newBonus) {
        public double completedHearts() {
            return (newBonus - oldBonus) / 2.0;
        }
    }

    public static Pending prepare(CompoundTag current, ResourceLocation itemId, double baseXp,
                                  double portion, double floorRatio, double decayScale,
                                  double amplitude, double scale) {
        if (itemId == null || !Double.isFinite(baseXp) || baseXp <= 0.0
                || !Double.isFinite(portion) || portion <= 0.0 || portion > 1.0) {
            throw new IllegalArgumentException("Invalid consumption identity, XP or portion");
        }
        if (!current.contains("consumption_data_version", Tag.TAG_INT)
                || current.getInt("consumption_data_version") != 1
                || !current.contains("total_growth_xp", Tag.TAG_DOUBLE)
                || !current.contains("lifetime_consumption_counts", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Missing or unsupported consumption data; no migration performed");
        }
        CompoundTag counts = current.getCompound("lifetime_consumption_counts");
        String key = itemId.toString();
        if (counts.contains(key) && !counts.contains(key, Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Lifetime count is not a Long: " + key);
        }
        long previousCount = counts.getLong(key);
        if (previousCount < 0L || previousCount == Long.MAX_VALUE) {
            throw new IllegalArgumentException("Lifetime count is negative or exhausted: " + key);
        }
        double previousXp = current.getDouble("total_growth_xp");
        double oldBonus = GrowthCurve.calculateAppliedBonus(previousXp, amplitude, scale);
        double awardedXp = baseXp * portion
                * GrowthCurve.calculateMultiplier(previousCount, floorRatio, decayScale);
        double nextXp = previousXp + awardedXp;
        if (!Double.isFinite(awardedXp) || awardedXp <= 0.0
                || !Double.isFinite(nextXp) || nextXp <= previousXp) {
            throw new IllegalArgumentException("Growth XP award cannot be represented without overflow or loss");
        }
        double newBonus = GrowthCurve.calculateAppliedBonus(nextXp, amplitude, scale);
        CompoundTag candidate = current.copy();
        candidate.putDouble("total_growth_xp", nextXp);
        candidate.getCompound("lifetime_consumption_counts").putLong(key, previousCount + 1L);
        return new Pending(candidate, awardedXp, previousCount + 1L, oldBonus, newBonus);
    }
}
