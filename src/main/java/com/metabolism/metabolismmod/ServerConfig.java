package com.metabolism.metabolismmod;

import net.neoforged.neoforge.common.ModConfigSpec;

public class ServerConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    private static final ModConfigSpec.IntValue HISTORY_CAPACITY = BUILDER
            .defineInRange("repetition.history_capacity", 8, 1, 256);
    private static final ModConfigSpec.ConfigValue<java.util.List<? extends Double>> TIME_MULTIPLIERS = BUILDER
            .comment("Use-time multipliers indexed by recent same-ID count. The last entry covers all higher counts.")
            .defineList("repetition.time_multipliers", java.util.List.of(1.0, 1.18, 1.36, 1.54, 1.72, 1.90, 2.08, 2.25, 2.25),
                    () -> 2.25, value -> value instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 1);
    private static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> TIME_BLACKLIST = BUILDER
            .comment("Time-only exemptions: item IDs, item[potion=namespace:potion], or @plain_water (verified vanilla/Thirst water content). Water does not alter the history.")
            .defineListAllowEmpty("repetition.time_fatigue_blacklist", java.util.List.of("@plain_water"),
                    () -> "minecraft:potion[potion=minecraft:water]", TimeFatigue::validRule);

    private static final ModConfigSpec.DoubleValue INITIAL_MAX_HEALTH =
            BUILDER.defineInRange("health.initial_max_health", 6.0, 1.0, 1024.0);
    private static final ModConfigSpec.DoubleValue GROWTH_A = BUILDER
            .comment("Growth health amplitude A. After a world restart, existing XP is recalculated with this value.")
            .worldRestart()
            .defineInRange("health.growth_a", 5.0, Double.MIN_VALUE, Double.MAX_VALUE);
    private static final ModConfigSpec.DoubleValue GROWTH_K = BUILDER
            .comment("Growth XP scale K. After a world restart, existing XP is recalculated with this value.")
            .worldRestart()
            .defineInRange("health.growth_k", 300.0, Double.MIN_VALUE, Double.MAX_VALUE);
    private static final ModConfigSpec.DoubleValue GROWTH_FLOOR_RATIO = BUILDER
            .comment("Lifetime growth multiplier floor rho; must be strictly between zero and one.",
                    "Initial test default, not final balance. Changes affect future consumption only.")
            .defineInRange("growth_decay.floor_ratio", 0.10, Double.MIN_VALUE, Math.nextDown(1.0));
    private static final ModConfigSpec.DoubleValue GROWTH_DECAY_SCALE = BUILDER
            .comment("Lifetime growth decay scale tau; must be finite and positive. Larger values slow decay.",
                    "Initial test default, not final balance. Changes do not reset XP or consumption counts.")
            .defineInRange("growth_decay.decay_scale", 2.0, Double.MIN_VALUE, Double.MAX_VALUE);
    private static final ModConfigSpec.DoubleValue XP_PER_SCORE_UNIT = BUILDER
            .comment("Base growth XP per food score point. Rebuild the food database with /mlmetabolism reload after editing.",
                    "Only future consumption changes; saved player XP and lifetime counts are preserved.")
            .defineInRange("growth_scoring.xp_per_score_unit", 10.0, Double.MIN_VALUE, Double.MAX_VALUE);
    private static final ModConfigSpec.BooleanValue COUNT_CREATIVE_CONSUMPTION = BUILDER
            .comment("Whether successful consumption in Creative grants growth XP and advances lifetime counts.")
            .define("consumption.count_creative_consumption", false);
    private static final ModConfigSpec.BooleanValue GROWTH_NOTIFICATIONS = BUILDER
            .comment("Show an action-bar notification when consumption completes another 2 HP of growth.")
            .define("notifications.growth_milestones", true);
    private static final ModConfigSpec.BooleanValue GROWTH_SOUND = BUILDER
            .comment("Play the level-up sound to the player when a growth heart is completed.")
            .define("notifications.growth_sound", true);
    private static final ModConfigSpec.IntValue NUTRITION_DAY_LENGTH = BUILDER
            .comment("Nutrition day in overworld dayTime ticks. Default 24000 matches /time query day and Typewriter Daycounter; sleep and time commands advance this calendar. Use a new test world when changing the calendar.")
            .worldRestart().defineInRange("nutrition.day_length", 24000, 20, Integer.MAX_VALUE);
    private static final ModConfigSpec.IntValue NUTRITION_DAY_OFFSET = BUILDER
            .comment("Daylight settlement offset, reduced modulo day_length. Default 0 settles at dawn. Non-default calendars may differ from the day counter. Use a new test world when changing the calendar.")
            .worldRestart().defineInRange("nutrition.day_offset", 0, 0, Integer.MAX_VALUE);
    private static final ModConfigSpec.DoubleValue MINIMUM_KCAL = BUILDER
            .comment("Initial gameplay balance value, not a real-world dietary recommendation.")
            .defineInRange("nutrition.minimum_daily_kcal", 1200.0, 1.0, 1.0e12);
    private static final ModConfigSpec.DoubleValue VITAMIN_TARGET = BUILDER
            .defineInRange("nutrition.daily_vitamin_target", 10.0, 0.01, 1.0e12);
    private static final ModConfigSpec.BooleanValue INCLUDE_OTHER_KCAL = BUILDER
            .define("nutrition.include_other_kcal_in_minimum", false);
    private static final ModConfigSpec.BooleanValue BALANCED_ENABLED = BUILDER.define("balanced_diet.enabled", true);
    private static final ModConfigSpec.IntValue REWARD_DURATION = BUILDER
            .comment("Reward lifetime measured in daylight ticks from the qualified day's ending boundary; sleep and time commands also advance its expiry.")
            .defineInRange("balanced_diet.effect_duration", 24000, 1, Integer.MAX_VALUE);
    private static final ModConfigSpec.IntValue HASTE_LEVEL = BUILDER.defineInRange("balanced_diet.haste_amplifier", 1, 0, 10);
    private static final ModConfigSpec.IntValue SPEED_LEVEL = BUILDER.defineInRange("balanced_diet.speed_amplifier", 0, 0, 10);
    private static final ModConfigSpec.IntValue RESISTANCE_LEVEL = BUILDER.defineInRange("balanced_diet.resistance_amplifier", 1, 0, 10);
    public static final ModConfigSpec SPEC = BUILDER.build();

    private record SessionRules(double growthA, double growthK, int dayLength, int dayOffset) {}
    private static SessionRules sessionRules;
    public static void beginSession() {
        sessionRules = new SessionRules(GROWTH_A.get(), GROWTH_K.get(), NUTRITION_DAY_LENGTH.get(),
                NUTRITION_DAY_OFFSET.get() % NUTRITION_DAY_LENGTH.get());
    }
    public static void endSession() { sessionRules = null; }

    public static int historyCapacity() { return HISTORY_CAPACITY.get(); }
    public static java.util.List<? extends Number> timeMultipliers() { return TIME_MULTIPLIERS.get(); }
    public static java.util.List<? extends String> timeFatigueBlacklist() { return TIME_BLACKLIST.get(); }

    public static com.metabolism.metabolismmod.nutrition.DailyNutrition.Rules nutritionRules() {
        return new com.metabolism.metabolismmod.nutrition.DailyNutrition.Rules(sessionRules == null ? NUTRITION_DAY_LENGTH.get() : sessionRules.dayLength(),
                sessionRules == null ? NUTRITION_DAY_OFFSET.get() % NUTRITION_DAY_LENGTH.get() : sessionRules.dayOffset(), MINIMUM_KCAL.get(), VITAMIN_TARGET.get(),
                INCLUDE_OTHER_KCAL.get(), REWARD_DURATION.get());
    }
    public static boolean balancedDietEnabled() { return BALANCED_ENABLED.get(); }
    public static int hasteAmplifier() { return HASTE_LEVEL.get(); }
    public static int speedAmplifier() { return SPEED_LEVEL.get(); }
    public static int resistanceAmplifier() { return RESISTANCE_LEVEL.get(); }

    public static double getInitialMaxHealth() {
        return INITIAL_MAX_HEALTH.get();
    }

    public static double getGrowthA() {
        return sessionRules == null ? GROWTH_A.get() : sessionRules.growthA();
    }

    public static double getGrowthK() {
        return sessionRules == null ? GROWTH_K.get() : sessionRules.growthK();
    }

    public static double getGrowthFloorRatio() {
        return GROWTH_FLOOR_RATIO.get();
    }

    public static double getGrowthDecayScale() {
        return GROWTH_DECAY_SCALE.get();
    }

    public static double getXpPerScoreUnit() {
        return XP_PER_SCORE_UNIT.get();
    }

    public static boolean countCreativeConsumption() {
        return COUNT_CREATIVE_CONSUMPTION.get();
    }

    public static boolean growthNotifications() {
        return GROWTH_NOTIFICATIONS.get();
    }

    public static boolean growthSound() {
        return GROWTH_SOUND.get();
    }

}
