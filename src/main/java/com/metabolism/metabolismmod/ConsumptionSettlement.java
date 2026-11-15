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
        Award award = preview(previousXp, previousCount, baseXp, portion, floorRatio, decayScale, amplitude, scale);
        CompoundTag candidate = current.copy();
        candidate.putDouble("total_growth_xp", award.nextXp());
        candidate.getCompound("lifetime_consumption_counts").putLong(key, previousCount + 1L);
        return new Pending(candidate, award.xp(), previousCount + 1L, award.oldBonus(), award.newBonus());
    }
    /** Persisted health prerequisites shared with read-only eligibility checks. */
    public static double healthBase(CompoundTag data) {
        if (!data.contains("health_data_version", Tag.TAG_INT) || data.getInt("health_data_version") != 1
                || !data.contains("health_initialized", Tag.TAG_BYTE) || !data.getBoolean("health_initialized")
                || !data.contains("initial_max_health", Tag.TAG_DOUBLE) || !data.contains("admin_health_adjustment", Tag.TAG_DOUBLE))
            throw new IllegalArgumentException("Invalid health state");
        double initial = data.getDouble("initial_max_health"), adjustment = data.getDouble("admin_health_adjustment"), base = initial + adjustment;
        if (!Double.isFinite(initial) || initial < 1 || initial > 1024 || !Double.isFinite(adjustment)
                || !Double.isFinite(base) || base < 1 || base > 1024) throw new IllegalArgumentException("Invalid base health");
        return base;
    }

    public record Award(double xp, double nextXp, double oldBonus, double newBonus) {}

    /** Numeric checks shared by display and candidate settlement, without NBT allocation. */
    public static Award preview(double previousXp, long previousCount, double baseXp, double portion,
                                double floorRatio, double decayScale, double amplitude, double scale) {
        if (previousCount < 0 || previousCount == Long.MAX_VALUE || !Double.isFinite(baseXp) || baseXp <= 0
                || !Double.isFinite(portion) || portion <= 0 || portion > 1)
            throw new IllegalArgumentException("Invalid or exhausted consumption");
        double oldBonus = GrowthCurve.calculateAppliedBonus(previousXp, amplitude, scale);
        double xp = baseXp * portion * GrowthCurve.calculateMultiplier(previousCount, floorRatio, decayScale);
        double nextXp = previousXp + xp;
        if (!Double.isFinite(xp) || xp <= 0 || !Double.isFinite(nextXp) || nextXp <= previousXp)
            throw new IllegalArgumentException("Growth XP award cannot be represented without overflow or loss");
        return new Award(xp, nextXp, oldBonus, GrowthCurve.calculateAppliedBonus(nextXp, amplitude, scale));
    }
}
