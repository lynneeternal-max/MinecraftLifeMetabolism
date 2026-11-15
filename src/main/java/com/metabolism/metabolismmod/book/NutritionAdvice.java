package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.nutrition.Nutrition;
import com.metabolism.metabolismmod.nutrition.DailyNutrition;

/** Read-only advice for one complete day's totals. Never changes nutrition or reward eligibility. */
public final class NutritionAdvice {
    private static final com.metabolism.metabolismmod.nutrition.NutritionRules.Macro[] MACROS = com.metabolism.metabolismmod.nutrition.NutritionRules.Macro.values();

    private NutritionAdvice() {}

    /**
     * addition is one simultaneous supplementation plan, not three independent deficits.
     * Values are rounded UP to tenths of grams/points and checked against the actual daily rules.
     * An unknown consumption prevents today's reward even after following the plan.
     */
    public record Advice(Nutrition addition) {}

    public static Advice calculate(Nutrition current, DailyNutrition.Rules rules, long unknownConsumptions) {
        if (unknownConsumptions < 0) throw new IllegalArgumentException("Negative unknown consumption count");
        boolean balanced = com.metabolism.metabolismmod.nutrition.NutritionRules.balanced(current, rules);
        if (balanced) return new Advice(Nutrition.ZERO);

        double[] existing = {MACROS[0].kcalPerGram * current.carbohydrates(), MACROS[1].kcalPerGram * current.protein(), MACROS[2].kcalPerGram * current.fat()};
        // If other_kcal already covers the calorie requirement, a positive macro total is still
        // mandatory. One kcal gives a practical starting point for the tenths-of-grams plan.
        double total = Math.max(1, rules.minimumKcal() - (rules.includeOtherKcal() ? current.otherKcal() : 0));
        for (int i = 0; i < 3; i++) total = Math.max(total, existing[i] / MACROS[i].high);

        // At fixed total T, feasibility is sum(max(existing_i, LOW_i*T)) <= T,
        // plus existing_i <= HIGH_i*T. Enumerating the eight terms of that maximum
        // yields the smallest feasible T directly, without an iterative LP solver.
        for (int mask = 0; mask < 8; mask++) {
            double fixed = 0;
            double remainingFraction = 1;
            for (int i = 0; i < 3; i++) {
                if ((mask & (1 << i)) != 0) fixed += existing[i];
                else remainingFraction -= MACROS[i].low;
            }
            total = Math.max(total, fixed / remainingFraction);
        }
        if (!Double.isFinite(total)) throw new ArithmeticException("Nutrition advice exceeds the numeric range");

        double[] target = new double[3];
        double remaining = total;
        for (int i = 0; i < 3; i++) {
            target[i] = Math.max(existing[i], MACROS[i].low * total);
            remaining -= target[i];
        }
        for (int i = 0; i < 3 && remaining > 0; i++) {
            double extra = Math.min(remaining, Math.max(0, MACROS[i].high * total - target[i]));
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
                grams[i] = roundUp((Math.max(0, target[i] - existing[i]) + buffer * MACROS[i].interior) / MACROS[i].kcalPerGram);
            }
            Nutrition addition = new Nutrition(grams[0], grams[1], grams[2], vitaminAddition, 0);
            if (com.metabolism.metabolismmod.nutrition.NutritionRules.balanced(current.plus(addition), rules)) {
                return new Advice(addition);
            }
        }
        throw new ArithmeticException("Cannot represent a balanced nutrition supplementation plan");
    }

    private static double roundUp(double value) {
        // Large doubles already have a spacing wider than the displayed tenth; avoid overflow.
        return value >= 1e15 ? value : Math.ceil(value * 10) / 10;
    }
}
