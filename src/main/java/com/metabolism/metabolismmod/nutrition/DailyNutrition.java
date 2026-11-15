package com.metabolism.metabolismmod.nutrition;

import com.metabolism.metabolismmod.food.FoodProfile.Nutrition;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Pure daily accounting on overworld dayTime, including sleep/command jumps. Inputs are never mutated. */
public final class DailyNutrition {
    private DailyNutrition() {}

    public record Rules(long dayLength, long offset, double minimumKcal, double vitaminTarget,
                        boolean includeOtherKcal, long rewardDuration) {
        public Rules {
            if (dayLength <= 0 || offset < 0 || offset >= dayLength || rewardDuration <= 0
                    || !Double.isFinite(minimumKcal) || minimumKcal <= 0
                    || !Double.isFinite(vitaminTarget) || vitaminTarget <= 0)
                throw new IllegalArgumentException("Invalid daily nutrition rules");
        }
        public long day(long tick) {
            if (tick < 0) throw new IllegalArgumentException("Negative daylight time");
            return Math.floorDiv(tick - offset, dayLength);
        }
    }

    public static CompoundTag initial() {
        CompoundTag tag = Nutrition.ZERO.save();
        // Version 1 stored gameTime deadlines. They must never be reinterpreted as dayTime.
        tag.putInt("format_version", 2);
        tag.putBoolean("day_initialized", false);
        tag.putLong("game_day", -1);
        tag.putLong("last_day_time", -1);
        tag.putLong("reward_until_tick", 0);
        tag.putLong("unknown_consumptions", 0);
        return tag;
    }

    public static void validate(CompoundTag tag) {
        Nutrition value = Nutrition.load(tag);
        if (!Double.isFinite(value.macroKcal() + value.otherKcal())
                || !tag.contains("format_version", Tag.TAG_INT) || tag.getInt("format_version") != 2
                || !tag.contains("day_initialized", Tag.TAG_BYTE)
                || !tag.contains("game_day", Tag.TAG_LONG) || tag.getLong("game_day") < -1
                || !tag.contains("last_day_time", Tag.TAG_LONG) || tag.getLong("last_day_time") < -1
                || !tag.contains("reward_until_tick", Tag.TAG_LONG) || tag.getLong("reward_until_tick") < 0
                || !tag.contains("unknown_consumptions", Tag.TAG_LONG) || tag.getLong("unknown_consumptions") < 0)
            throw new IllegalArgumentException("Missing, invalid or unsupported daily nutrition data; no migration performed");
        if (!tag.getBoolean("day_initialized") && (!value.equals(Nutrition.ZERO)
                || tag.getLong("game_day") != -1 || tag.getLong("last_day_time") != -1
                || tag.getLong("reward_until_tick") != 0 || tag.getLong("unknown_consumptions") != 0))
            throw new IllegalArgumentException("Unbound nutrition data is not empty");
        if (tag.getBoolean("day_initialized") && tag.getLong("last_day_time") < 0)
            throw new IllegalArgumentException("Bound nutrition data has no daylight timestamp");
    }

    public static boolean balanced(Nutrition value, Rules rules) {
        double kcal = value.macroKcal();
        if (!Double.isFinite(kcal) || kcal <= 0 || !atLeast(value.vitamins(), rules.vitaminTarget())
                || !atLeast(kcal + (rules.includeOtherKcal() ? value.otherKcal() : 0), rules.minimumKcal())) return false;
        return within(4 * value.carbohydrates() / kcal, .50, .65)
                && within(4 * value.protein() / kcal, .10, .35)
                && within(9 * value.fat() / kcal, .20, .35);
    }

    private static boolean within(double value, double low, double high) {
        return value >= low - 1e-12 && value <= high + 1e-12;
    }

    private static boolean atLeast(double value, double minimum) {
        return value >= minimum || minimum - value <= 16 * Math.ulp(minimum);
    }

    public static CompoundTag advance(CompoundTag current, long tick, Rules rules) {
        validate(current);
        long today = rules.day(tick);
        if (current.getBoolean("day_initialized")
                && rules.day(current.getLong("last_day_time")) != current.getLong("game_day"))
            throw new IllegalArgumentException("Nutrition calendar changed or saved day is invalid; no migration performed");
        CompoundTag next = current.copy();
        if (!current.getBoolean("day_initialized")) {
            next.putBoolean("day_initialized", true);
            next.putLong("game_day", today);
        } else if (tick < current.getLong("last_day_time")) {
            // /time set can rewind even within the same day. Keep only the unclosed intake;
            // rebind it without paying a reward or reviving an old deadline in the new timeline.
            next.putLong("game_day", today);
            next.putLong("reward_until_tick", 0);
        } else if (today > current.getLong("game_day")) {
            long oldDay = current.getLong("game_day");
            long expiry = current.getLong("reward_until_tick");
            if (current.getLong("unknown_consumptions") == 0 && balanced(Nutrition.load(current), rules)) {
                long boundary = Math.addExact(Math.multiplyExact(Math.addExact(oldDay, 1), rules.dayLength()), rules.offset());
                expiry = Math.max(expiry, Math.addExact(boundary, rules.rewardDuration()));
            }
            next = initial();
            next.putBoolean("day_initialized", true);
            next.putLong("game_day", today);
            next.putLong("reward_until_tick", expiry > tick ? expiry : 0);
        }
        next.putLong("last_day_time", tick);
        if (next.getLong("reward_until_tick") <= tick) next.putLong("reward_until_tick", 0);
        return next;
    }

    /** Null means unknown, not zero. Incomplete days cannot earn a reward from partial totals. */
    public static CompoundTag consume(CompoundTag current, Nutrition value, double portion, long tick, Rules rules) {
        if (!Double.isFinite(portion) || portion <= 0 || portion > 1)
            throw new IllegalArgumentException("Invalid consumed portion");
        CompoundTag next = advance(current, tick, rules);
        if (value == null) {
            next.putLong("unknown_consumptions", Math.incrementExact(next.getLong("unknown_consumptions")));
        } else {
            Nutrition total = Nutrition.load(next).plus(value.times(portion));
            next.merge(total.save());
        }
        validate(next);
        return next;
    }
}
