package com.metabolism.metabolismmod;

import net.neoforged.neoforge.common.ModConfigSpec;

public class ServerConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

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
    public static final ModConfigSpec SPEC = BUILDER.build();

    public static double getInitialMaxHealth() {
        return INITIAL_MAX_HEALTH.get();
    }

    public static double getGrowthA() {
        return GROWTH_A.get();
    }

    public static double getGrowthK() {
        return GROWTH_K.get();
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
