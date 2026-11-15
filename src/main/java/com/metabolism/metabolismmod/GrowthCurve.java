package com.metabolism.metabolismmod;

/** Pure growth calculation, independent of player attributes and external modifiers. */
public final class GrowthCurve {
    private GrowthCurve() {
    }

    /**
     * Calculates the candidate lifetime consumption multiplier without changing player data.
     *
     * @param previousCount successful consumptions of this item before the current one
     * @param floorRatio positive minimum multiplier, strictly less than one
     * @param decayScale positive decay scale; larger values make decay slower
     * @return the multiplier to apply to this consumption's base growth XP
     * @throws IllegalArgumentException if any argument is outside its valid range
     */
    public static double calculateMultiplier(long previousCount, double floorRatio, double decayScale) {
        if (previousCount < 0L
                || !Double.isFinite(floorRatio) || floorRatio <= 0.0 || floorRatio >= 1.0
                || !Double.isFinite(decayScale) || decayScale <= 0.0) {
            throw new IllegalArgumentException("Consumption count must be non-negative; floor ratio must be finite and between zero and one; decay scale must be finite and positive");
        }

        double denominator = 1.0 + previousCount / decayScale;
        // Divide twice to avoid overflowing the squared denominator and losing a representable reward.
        return floorRatio + (1.0 - floorRatio) / denominator / denominator;
    }

    /** Only completed hearts contribute to MAX_HEALTH; fractional progress remains in saved XP. */
    public static double calculateAppliedBonus(double totalGrowthXp, double amplitude, double scale) {
        return 2.0 * Math.floor(calculateBonus(totalGrowthXp, amplitude, scale) / 2.0);
    }

    /** Inverse whole-heart threshold; infinity denotes an unreachable finite-XP milestone. */
    public static double threshold(double hearts, double amplitude, double scale) {
        calculateBonus(0, amplitude, scale);
        if (!Double.isFinite(hearts) || hearts < 0) throw new IllegalArgumentException("Invalid heart count");
        double exponent = 2 * (hearts / amplitude);
        double direct = scale * Math.expm1(exponent);
        return Double.isFinite(direct) ? direct
                : Math.exp(Math.log(scale) + exponent + Math.log1p(-Math.exp(-exponent)));
    }

    /** Continuous curve value, before applying the whole-heart threshold. */
    public static double calculateBonus(double totalGrowthXp, double amplitude, double scale) {
        if (!Double.isFinite(totalGrowthXp) || totalGrowthXp < 0.0
                || !Double.isFinite(amplitude) || amplitude <= 0.0
                || !Double.isFinite(scale) || scale <= 0.0) {
            throw new IllegalArgumentException("Growth XP must be finite and non-negative; A and K must be finite and positive");
        }

        double ratio = totalGrowthXp / scale;
        // Avoid overflowing G / K when its logarithm is still representable.
        double logarithm = Double.isFinite(ratio)
                ? Math.log1p(ratio)
                : Math.log(totalGrowthXp) - Math.log(scale);
        double bonus = amplitude * logarithm;
        if (!Double.isFinite(bonus)) {
            throw new ArithmeticException("Growth health bonus exceeds the numeric range");
        }
        return bonus;
    }
}
