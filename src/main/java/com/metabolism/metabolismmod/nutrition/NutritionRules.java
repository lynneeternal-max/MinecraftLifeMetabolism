package com.metabolism.metabolismmod.nutrition;

/** One definition shared by accounting, advice and the server-authored display state. */
public final class NutritionRules {
    private NutritionRules() {}
    public enum Macro {
        CARBOHYDRATES(4, .50, .65, .575), PROTEIN(4, .10, .35, .175), FAT(9, .20, .35, .25);
        public final double kcalPerGram, low, high, interior;
        Macro(double kcalPerGram, double low, double high, double interior) {
            this.kcalPerGram = kcalPerGram; this.low = low; this.high = high; this.interior = interior;
        }
        public boolean within(double ratio) { return ratio >= low - 1e-12 && ratio <= high + 1e-12; }
    }
    public static double energy(double carbs, double protein, double fat) {
        return Macro.CARBOHYDRATES.kcalPerGram * carbs + Macro.PROTEIN.kcalPerGram * protein + Macro.FAT.kcalPerGram * fat;
    }
    public static boolean balanced(Nutrition value, DailyNutrition.Rules rules) {
        double kcal = value.macroKcal();
        return kcal > 0 && Double.isFinite(kcal) && atLeast(value.vitamins(), rules.vitaminTarget())
                && atLeast(kcal + (rules.includeOtherKcal() ? value.otherKcal() : 0), rules.minimumKcal())
                && Macro.CARBOHYDRATES.within(Macro.CARBOHYDRATES.kcalPerGram * value.carbohydrates() / kcal)
                && Macro.PROTEIN.within(Macro.PROTEIN.kcalPerGram * value.protein() / kcal)
                && Macro.FAT.within(Macro.FAT.kcalPerGram * value.fat() / kcal);
    }
    private static boolean atLeast(double value, double minimum) {
        return value >= minimum || minimum - value <= 16 * Math.ulp(minimum);
    }
}
