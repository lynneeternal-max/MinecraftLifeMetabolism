package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.GrowthCurve;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.ServerConfig;
import com.metabolism.metabolismmod.TimeFatigue;
import com.metabolism.metabolismmod.food.FoodBookCatalog;
import com.metabolism.metabolismmod.food.FoodDatabase;
import com.metabolism.metabolismmod.food.FoodProfile;
import com.metabolism.metabolismmod.nutrition.DailyNutrition;
import com.metabolism.metabolismmod.nutrition.NutritionRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

/** Bounded, read-only view. Opening the book never initializes/migrates player records. */
public final class FoodBookData {
    public static final int PAGE_SIZE = 40;
    private FoodBookData() {}

    public static CompoundTag snapshot(ServerPlayer player, int requestedPage) {
        CompoundTag result = new CompoundTag();
        result.putInt("page", 0);
        result.putInt("pages", 1);
        result.putBoolean("database_ready", FoodBookCatalog.ready(player));
        try {
            CompoundTag data = player.getPersistentData().getCompound(MetabolismMod.MODID);
            validate(data);
            CompoundTag counts = FoodBookDiscovery.counts(data);
            var foods = FoodBookCatalog.discover(player, counts);
            int pages = 1 + Math.max(1, (foods.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, pages - 1));
            result.putInt("page", page);
            result.putInt("pages", pages);
            result.putInt("total_foods", foods.size());
            result.putInt("discovered", (int) foods.stream().filter(id -> counts.getLong(id.toString()) > 0).count());
            nutrition(player, data, result);
            growth(player, data, result);
            ListTag entries = new ListTag();
            if (page > 0) {
                int start = (page - 1) * PAGE_SIZE;
                for (int index = start; index < Math.min(start + PAGE_SIZE, foods.size()); index++)
                    entries.add(food(player, data, counts, foods.get(index)));
            }
            result.put("foods", entries);
            result.putBoolean("valid", true);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            result.putBoolean("valid", false);
            result.putString("error", "screen.mlmetabolism.food_book.invalid_data");
        }
        return result;
    }

    private static void validate(CompoundTag data) {
        if (!data.getBoolean("health_initialized") || !data.contains("total_growth_xp", Tag.TAG_DOUBLE)
                || !Double.isFinite(data.getDouble("total_growth_xp")) || data.getDouble("total_growth_xp") < 0
                || !data.contains("lifetime_consumption_counts", Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Invalid player data");
        DailyNutrition.validate(data.getCompound("daily_nutrition"));
        TimeFatigue.history(data);
    }

    private static void nutrition(ServerPlayer player, CompoundTag data, CompoundTag result) {
        var rules = ServerConfig.nutritionRules();
        CompoundTag daily = DailyNutrition.advance(data.getCompound("daily_nutrition"), NutritionRuntime.clock(player), rules);
        var value = FoodProfile.Nutrition.load(daily);
        result.put("daily", daily);
        result.putDouble("minimum_kcal", rules.minimumKcal());
        result.putDouble("vitamin_target", rules.vitaminTarget());
        result.putBoolean("include_other_kcal", rules.includeOtherKcal());
        result.putBoolean("rewards_enabled", ServerConfig.balancedDietEnabled());
        result.putBoolean("reward_eligible", ServerConfig.balancedDietEnabled() && !player.isCreative() && !player.isSpectator());
        result.putBoolean("balanced", daily.getLong("unknown_consumptions") == 0 && DailyNutrition.balanced(value, rules));
        var advice = NutritionAdvice.calculate(value, rules, daily.getLong("unknown_consumptions"));
        CompoundTag suggestion = advice.addition().save();
        suggestion.putDouble("additional_kcal", advice.addition().macroKcal());
        suggestion.putDouble("minimum_kcal_deficit", advice.minimumKcalDeficit());
        suggestion.putBoolean("feasible", true);
        result.put("advice", suggestion);
        result.putInt("haste_level", ServerConfig.hasteAmplifier() + 1);
        result.putInt("speed_level", ServerConfig.speedAmplifier() + 1);
        result.putInt("resistance_level", ServerConfig.resistanceAmplifier() + 1);
    }

    private static void growth(ServerPlayer player, CompoundTag data, CompoundTag result) {
        double xp = data.getDouble("total_growth_xp");
        double hearts = GrowthCurve.calculateAppliedBonus(xp, ServerConfig.getGrowthA(), ServerConfig.getGrowthK()) / 2;
        result.putDouble("growth_xp", xp);
        result.putLong("hearts", (long) hearts);
        result.putDouble("previous_heart_xp", threshold(hearts));
        result.putDouble("next_heart_xp", threshold(hearts + 1));
        result.putDouble("max_health", player.getMaxHealth());
        result.putDouble("health", player.getHealth());
    }

    private static double threshold(double hearts) {
        double exponent = 2 * hearts / ServerConfig.getGrowthA();
        double direct = ServerConfig.getGrowthK() * Math.expm1(exponent);
        if (Double.isFinite(direct)) return direct;
        // A tiny K can keep the final threshold finite even when expm1 overflows first.
        return Math.exp(Math.log(ServerConfig.getGrowthK()) + exponent + Math.log1p(-Math.exp(-exponent)));
    }

    private static CompoundTag food(ServerPlayer player, CompoundTag data, CompoundTag counts, ResourceLocation id) {
        CompoundTag entry = new CompoundTag();
        entry.putString("id", id.toString());
        long count = counts.getLong(id.toString());
        entry.putBoolean("unlocked", count > 0);
        // Locked entries carry no details to accidentally reveal through client tooltips.
        if (count == 0) return entry;
        entry.putLong("count", count);
        var stack = BuiltInRegistries.ITEM.get(id).getDefaultInstance();
        double portion = stack.is(Items.CAKE) ? 1.0 / 7 : 1.0;
        if (ConsumptionAdapters.hasType(stack.getItem(), "net.yirmiri.dungeonsdelight.common.item.food_type.BiteableItem")
                && stack.getMaxDamage() > 0) portion = 1.0 / stack.getMaxDamage();
        long growthCount = data.getCompound("lifetime_consumption_counts").getLong(id.toString());
        double multiplier = GrowthCurve.calculateMultiplier(growthCount, ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale());
        entry.putDouble("portion", portion);
        entry.putDouble("lifetime_multiplier", multiplier);
        boolean contentDependent = stack.is(Items.POTION);
        entry.putBoolean("content_dependent", contentDependent);
        var profile = FoodDatabase.find(player.server, id);
        boolean excludedGrowth = FoodDatabase.isGrowthExcluded(player.server, id);
        entry.putBoolean("growth_known", !contentDependent && (excludedGrowth || profile.isPresent()));
        if (!contentDependent && excludedGrowth) {
            entry.putDouble("base_xp", 0);
            entry.putDouble("next_xp", 0);
            entry.putString("status", "excluded_zero");
        }
        if (!contentDependent && profile.isPresent()) {
            entry.putDouble("base_xp", profile.get().growthXp());
            entry.putDouble("next_xp", profile.get().growthXp() * portion * multiplier);
            entry.putString("status", profile.get().status());
        }
        if (!contentDependent)
            FoodDatabase.findNutrition(player.server, id).ifPresent(nutrition -> entry.put("nutrition", nutrition.value().save()));
        boolean exempt = stack.is(Items.CAKE) || TimeFatigue.exempt(stack) || player.isSpectator()
                || FoodDatabase.isIgnoredConsumable(player.server, id)
                || (player.isCreative() && !ServerConfig.countCreativeConsumption());
        entry.putBoolean("time_exempt", exempt);
        long recent = TimeFatigue.history(data).stream().filter(id.toString()::equals).count();
        var multipliers = ServerConfig.timeMultipliers();
        entry.putDouble("time_multiplier", exempt ? 1 : multipliers.get((int) Math.min(recent, multipliers.size() - 1L)).doubleValue());
        // This is an ID-based catalogue; custom contents/age/serving states are not inventory stacks.
        entry.putBoolean("catalog_preview", true);
        return entry;
    }
}
