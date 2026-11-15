package com.metabolism.metabolismmod.nutrition;

import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.ServerConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

public final class NutritionRuntime {
    private NutritionRuntime() {}

    /** Same daylight calendar as /time query day, shared by players in every dimension. */
    public static long clock(ServerPlayer player) { return player.server.overworld().getDayTime(); }

    public static void tick(ServerPlayer player) {
        CompoundTag root = player.getPersistentData().getCompound(MetabolismMod.MODID);
        if (!root.contains("daily_nutrition", Tag.TAG_COMPOUND)) return;
        long now = clock(player);
        CompoundTag daily;
        try {
            daily = DailyNutrition.advance(root.getCompound("daily_nutrition"), now, ServerConfig.nutritionRules());
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            // No migration or silent zeroing. /mlmetabolism nutrition reports the problem.
            return;
        }
        if (!daily.equals(root.getCompound("daily_nutrition"))) {
            CompoundTag candidate = root.copy();
            candidate.put("daily_nutrition", daily);
            com.metabolism.metabolismmod.PlayerState.commit(player, candidate);
        }
        long remaining = daily.getLong("reward_until_tick") - now;
        if (remaining <= 0 || !ServerConfig.balancedDietEnabled() || player.isSpectator() || player.isCreative()) return;
        // Effect durations use entity ticks, while eligibility uses daylight ticks.
        // A frozen clock with <20 daylight ticks left must still bridge the next refresh.
        int duration = 40;
        // Short leases naturally expire. Never remove another mod's/potion's instance of these effects.
        player.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, duration, ServerConfig.hasteAmplifier(), true, false));
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, duration, ServerConfig.speedAmplifier(), true, false));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, duration, ServerConfig.resistanceAmplifier(), true, false));
    }

    public static Component describe(ServerPlayer player) {
        CompoundTag daily = DailyNutrition.advance(player.getPersistentData().getCompound(MetabolismMod.MODID)
                .getCompound("daily_nutrition"), clock(player), ServerConfig.nutritionRules());
        var value = com.metabolism.metabolismmod.nutrition.Nutrition.load(daily);
        double kcal = value.macroKcal();
        return Component.translatable("message.mlmetabolism.nutrition", daily.getLong("game_day"),
                String.format(java.util.Locale.ROOT, "%.1f", kcal),
                String.format(java.util.Locale.ROOT, "%.1f", kcal > 0 ? 100 * NutritionRules.Macro.CARBOHYDRATES.kcalPerGram * value.carbohydrates() / kcal : 0),
                String.format(java.util.Locale.ROOT, "%.1f", kcal > 0 ? 100 * NutritionRules.Macro.PROTEIN.kcalPerGram * value.protein() / kcal : 0),
                String.format(java.util.Locale.ROOT, "%.1f", kcal > 0 ? 100 * NutritionRules.Macro.FAT.kcalPerGram * value.fat() / kcal : 0),
                String.format(java.util.Locale.ROOT, "%.1f", value.vitamins()), daily.getLong("unknown_consumptions"),
                Math.max(0, daily.getLong("reward_until_tick") - clock(player)));
    }
}
