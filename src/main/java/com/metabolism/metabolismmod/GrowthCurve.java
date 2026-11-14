package com.metabolism.metabolismmod;

/** Pure growth calculation, independent of player attributes and external modifiers. */
public final class GrowthCurve {
    private GrowthCurve() {
    }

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
