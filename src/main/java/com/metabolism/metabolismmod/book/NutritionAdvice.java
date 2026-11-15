package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.food.FoodProfile.Nutrition;
import com.metabolism.metabolismmod.nutrition.DailyNutrition;

/** Read-only advice for one complete day's totals. Never changes nutrition or reward eligibility. */
public final class NutritionAdvice {
    private static final double[] LOW = {.50, .10, .20};
    private static final double[] HIGH = {.65, .35, .35};
    private static final double[] KCAL_PER_GRAM = {4, 4, 9};
    private static final double[] INTERIOR = {.575, .175, .25};

    private NutritionAdvice() {}

    /**
     * addition is one simultaneous supplementation plan, not three independent deficits.
     * Values are rounded UP to tenths of grams/points and checked against the actual daily rules.
     * minimumKcalDeficit excludes extra calories necessary to repair an unbalanced macro ratio.
     * An unknown consumption prevents today's reward even after following the plan.
     */
    public record Advice(Nutrition addition, double minimumKcalDeficit,
                         boolean balancedNow, boolean blockedByUnknown) {
        public boolean rewardEligibleNow() { return balancedNow && !blockedByUnknown; }
    }

    public static Advice calculate(Nutrition current, DailyNutrition.Rules rules, long unknownConsumptions) {
        if (unknownConsumptions < 0) throw new IllegalArgumentException("Negative unknown consumption count");
        double countedKcal = current.macroKcal() + (rules.includeOtherKcal() ? current.otherKcal() : 0);
        double deficit = Math.max(0, rules.minimumKcal() - countedKcal);
        boolean balanced = DailyNutrition.balanced(current, rules);
        if (balanced) return new Advice(Nutrition.ZERO, deficit, true, unknownConsumptions > 0);

        double[] existing = {4 * current.carbohydrates(), 4 * current.protein(), 9 * current.fat()};
        // If other_kcal already covers the calorie requirement, a positive macro total is still
        // mandatory. One kcal gives a practical starting point for the tenths-of-grams plan.
        double total = Math.max(1, rules.minimumKcal() - (rules.includeOtherKcal() ? current.otherKcal() : 0));
        for (int i = 0; i < 3; i++) total = Math.max(total, existing[i] / HIGH[i]);

        // At fixed total T, feasibility is sum(max(existing_i, LOW_i*T)) <= T,
        // plus existing_i <= HIGH_i*T. Enumerating the eight terms of that maximum
        // yields the smallest feasible T directly, without an iterative LP solver.
        for (int mask = 0; mask < 8; mask++) {
            double fixed = 0;
            double remainingFraction = 1;
            for (int i = 0; i < 3; i++) {
                if ((mask & (1 << i)) != 0) fixed += existing[i];
                else remainingFraction -= LOW[i];
            }
            total = Math.max(total, fixed / remainingFraction);
        }
        if (!Double.isFinite(total)) throw new ArithmeticException("Nutrition advice exceeds the numeric range");

        double[] target = new double[3];
        double remaining = total;
        for (int i = 0; i < 3; i++) {
            target[i] = Math.max(existing[i], LOW[i] * total);
            remaining -= target[i];
        }
        for (int i = 0; i < 3 && remaining > 0; i++) {
            double extra = Math.min(remaining, Math.max(0, HIGH[i] * total - target[i]));
            target[i] += extra;
            remaining -= extra;
        }

        double vitaminAddition = roundUp(Math.max(0, rules.vitaminTarget() - current.vitamins()));
        // Rounding an exact boundary solution independently can violate another macro's ratio.
        // Add a tiny strictly-interior blend only when necessary, then check the rounded plan
        // with the same predicate that actually grants the reward.
        double margin = Math.max(1, 32 * Math.ulp(total));
        for (int attempt = 0; attempt < 8; attempt++) {
            double buffer = attempt == 0 ? 0 : Math.scalb(margin, attempt - 1);
            double[] grams = new double[3];
            for (int i = 0; i < 3; i++) {
                grams[i] = roundUp((Math.max(0, target[i] - existing[i]) + buffer * INTERIOR[i]) / KCAL_PER_GRAM[i]);
            }
            Nutrition addition = new Nutrition(grams[0], grams[1], grams[2], vitaminAddition, 0);
            if (DailyNutrition.balanced(current.plus(addition), rules)) {
                return new Advice(addition, deficit, false, unknownConsumptions > 0);
            }
        }
        throw new ArithmeticException("Cannot represent a balanced nutrition supplementation plan");
    }

    private static double roundUp(double value) {
        // Large doubles already have a spacing wider than the displayed tenth; avoid overflow.
        return value >= 1e15 ? value : Math.ceil(value * 10) / 10;
    }
}
