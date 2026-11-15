package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.*;
import com.metabolism.metabolismmod.food.*;
import com.metabolism.metabolismmod.nutrition.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.*;

/** Query orchestration only; domain arithmetic belongs to the consumption/nutrition/growth services. */
public final class FoodInfoService {
    public static final int PAGE_SIZE = 40;
    private static final Map<ServerPlayer, Cache> CACHE = new WeakHashMap<>();
    private static long adviceComputations, previewHits, previewComputations, milestoneComputations;
    private FoodInfoService() {}
    private record AdviceKey(long day, Nutrition total, long unknown, DailyNutrition.Rules rules) {
        AdviceKey {
            // Advice depends on intake targets; reward leases and calendar mechanics are separate.
            rules = new DailyNutrition.Rules(1, 0, rules.minimumKcal(), rules.vitaminTarget(), rules.includeOtherKcal(), 1);
        }
    }
    private record AdviceResult(boolean available, Nutrition addition) {}
    private record Milestone(double xp, double a, double k, long hearts, double previous, double next) {}
    private static final class Cache {
        AdviceResult advice(AdviceKey key) {
            if (!key.equals(adviceKey)) {
                adviceComputations++;
                try { advice = new AdviceResult(true, NutritionAdvice.calculate(key.total(), key.rules(), key.unknown()).addition()); }
                catch (RuntimeException invalid) {
                    advice = new AdviceResult(false, Nutrition.ZERO);
                    com.mojang.logging.LogUtils.getLogger().warn("Nutrition advice unavailable: {}", invalid.getMessage());
                }
                adviceKey = key;
            }
            return advice;
        }
        AdviceKey adviceKey;
        AdviceResult advice;
        Milestone milestone;
        final Map<PreviewKey, Preview> previews = new LinkedHashMap<>(128, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<PreviewKey, Preview> entry) { return size() > 128; }
        };
    }
    private static final class PreviewKey {
        private final ItemStack stack;
        private final int hash;
        PreviewKey(ItemStack stack) { this.stack = stack.copyWithCount(1); hash = ItemStack.hashItemAndComponents(this.stack); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) { return other instanceof PreviewKey k && ItemStack.isSameItemSameComponents(stack, k.stack); }
    }
    private record Preview(String session, long revision, String database, long tags, long day, int tick, FoodPreview data) {}
    public record Growth(boolean known, double baseXp, double nextXp, double multiplier, String status) {}
    public record FoodPreview(boolean applicable, boolean valid, boolean databaseReady,
                              ConsumptionAdapters.Description consumption, long count, boolean modeEligible,
                              Growth growth, Optional<Nutrition> nutrition, double timeMultiplier) {
        public CompoundTag encode() {
            CompoundTag result = new CompoundTag();
            result.putBoolean("applicable", applicable); result.putBoolean("valid", valid);
            result.putBoolean("database_ready", databaseReady);
            if (!valid || !applicable) return result;
            var d = consumption;
            result.putString("consumption_id", d.itemId().toString());
            result.putString("adapter_type", d.type().name()); result.putString("complete_unit", d.completeUnit());
            result.putBoolean("mapped_serving", d.type() == ConsumptionAdapters.AdapterType.CONTENT_CONTAINER
                    || d.type() == ConsumptionAdapters.AdapterType.PIE_SLICE);
            result.putDouble("portion", d.portion()); result.putDouble("remaining_portion", d.remainingPortion());
            if (d.type() == ConsumptionAdapters.AdapterType.CONTENT_CONTAINER) result.putInt("servings", d.servings());
            result.putLong("count", count); result.putDouble("lifetime_multiplier", growth.multiplier());
            result.putBoolean("eligible", modeEligible);
            result.putBoolean("consumption_eligible", modeEligible && !d.ignored() && !d.plainWater());
            result.putBoolean("growth_known", growth.known());
            if (growth.known()) {
                result.putDouble("base_xp", growth.baseXp()); result.putDouble("next_xp", growth.nextXp());
                result.putString("status", growth.status());
            }
            nutrition.ifPresent(value -> { result.put("nutrition", value.save()); result.putDouble("nutrition_kcal", value.macroKcal()); });
            result.putBoolean("time_exempt", d.timeExempt()); result.putDouble("time_multiplier", timeMultiplier);
            return result;
        }
    }
    private static Cache cache(ServerPlayer player) { return CACHE.computeIfAbsent(player, ignored -> new Cache()); }
    public static void clear(ServerPlayer p) { CACHE.remove(p); }
    public static void clearAll() { CACHE.clear(); }
    public static String diagnostics() { return PlayerState.diagnostics() + ", sorts=" + FoodBookCatalog.sorts()
            + ", advice=" + adviceComputations + ", milestones=" + milestoneComputations + ", previewHits=" + previewHits + ", previews=" + previewComputations; }

    public static CompoundTag page(ServerPlayer player, int requestedPage) {
        CompoundTag result = new CompoundTag();
        result.putInt("page", Math.max(0, requestedPage)); result.putInt("pages", Math.max(2, requestedPage + 1));
        result.putBoolean("database_ready", FoodBookCatalog.ready(player));
        try {
            PlayerState state = PlayerState.get(player);
            // Nutrition remains usable even if another domain is corrupt.
            FoodBookCatalog.View catalog;
            try { catalog = FoodBookCatalog.discover(player, state.discoveredIds()); }
            catch (RuntimeException invalidDiscovery) {
                if (requestedPage != 0) throw invalidDiscovery;
                catalog = new FoodBookCatalog.View(List.of(), 0);
            }
            List<ResourceLocation> foods = catalog.ids();
            result.putInt("discovered", catalog.discovered());
            int pages = 1 + Math.max(1, (foods.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(requestedPage, pages - 1));
            result.putInt("page", page); result.putInt("pages", pages); result.putInt("total_foods", foods.size());
            if (page == 0) nutrition(player, state, result);
            else {
                growth(player, state, result);
                ListTag entries = new ListTag();
                int start = (page - 1) * PAGE_SIZE;
                for (int i = start; i < Math.min(start + PAGE_SIZE, foods.size()); i++) {
                    ResourceLocation id = foods.get(i);
                    CompoundTag entry = new CompoundTag();
                    entry.putString("id", id.toString());
                    long count = state.discoveryCount(id.toString());
                    entry.putBoolean("unlocked", count > 0);
                    if (count > 0) {
                        ItemStack stack = BuiltInRegistries.ITEM.get(id).getDefaultInstance();
                        boolean dependent = stack.is(net.minecraft.world.item.Items.POTION)
                                || com.metabolism.metabolismmod.compat.ThirstCompatibility.isWaterskin(stack);
                        if (!dependent) entry.merge(preview(player, stack, state).encode());
                        entry.putBoolean("content_dependent", dependent);
                        entry.putLong("count", count);
                        entry.putBoolean("catalog_preview", true);
                    }
                    entries.add(entry); // Locked entries contain identity and lock only.
                }
                result.put("foods", entries);
            }
            result.putBoolean("valid", true);
        } catch (RuntimeException invalid) {
            result.putBoolean("valid", false);
            result.putString("error", "screen.mlmetabolism.food_book.invalid_data");
        }
        return result;
    }

    private static void nutrition(ServerPlayer player, PlayerState state, CompoundTag result) {
        var rules = ServerConfig.nutritionRules();
        long now = NutritionRuntime.clock(player);
        CompoundTag daily = DailyNutrition.advance(state.daily(), now, rules);
        Nutrition value = Nutrition.load(daily);
        result.put("daily", daily);
        result.putDouble("macro_kcal", value.macroKcal());
        result.putDouble("counted_kcal", value.macroKcal() + (rules.includeOtherKcal() ? value.otherKcal() : 0));
        result.putDouble("minimum_kcal", rules.minimumKcal());
        result.putDouble("vitamin_target", rules.vitaminTarget());
        result.putBoolean("include_other_kcal", rules.includeOtherKcal());
        result.putBoolean("rewards_enabled", ServerConfig.balancedDietEnabled());
        result.putBoolean("reward_eligible", !player.isCreative() && !player.isSpectator());
        result.putBoolean("intake_balanced", NutritionRules.balanced(value, rules));
        result.putBoolean("record_complete", daily.getLong("unknown_consumptions") == 0);
        result.putBoolean("reward_active", daily.getLong("reward_until_tick") > now);
        double[] grams = {value.carbohydrates(), value.protein(), value.fat()};
        int index = 0;
        for (var macro : NutritionRules.Macro.values()) {
            CompoundTag range = new CompoundTag();
            double ratio = value.macroKcal() > 0 ? grams[index++] * macro.kcalPerGram / value.macroKcal() : 0;
            range.putDouble("ratio", ratio); range.putDouble("low", macro.low); range.putDouble("high", macro.high);
            range.putBoolean("within", macro.within(ratio));
            result.put(macro.name().toLowerCase(Locale.ROOT) + "_range", range);
        }
        Cache cache = cache(player);
        AdviceKey key = new AdviceKey(daily.getLong("game_day"), value, daily.getLong("unknown_consumptions"), rules);
        AdviceResult advice = cache.advice(key);
        CompoundTag suggestion = advice.addition().save();
        suggestion.putDouble("additional_kcal", advice.addition().macroKcal());
        suggestion.putBoolean("feasible", advice.available());
        result.put("advice", suggestion);
        result.putInt("haste_level", ServerConfig.hasteAmplifier() + 1);
        result.putInt("speed_level", ServerConfig.speedAmplifier() + 1);
        result.putInt("resistance_level", ServerConfig.resistanceAmplifier() + 1);
    }

    private static void growth(ServerPlayer player, PlayerState state, CompoundTag result) {
        double xp = state.xp(), a = ServerConfig.getGrowthA(), k = ServerConfig.getGrowthK();
        Cache cache = cache(player);
        Milestone m = cache.milestone;
        if (m == null || m.xp() != xp || m.a() != a || m.k() != k) {
            double hearts = GrowthCurve.calculateAppliedBonus(xp, a, k) / 2;
            m = new Milestone(xp, a, k, (long)hearts, GrowthCurve.threshold(hearts, a, k), GrowthCurve.threshold(hearts + 1, a, k));
            cache.milestone = m; milestoneComputations++;
        }
        result.putDouble("growth_xp", xp); result.putLong("hearts", m.hearts());
        result.putDouble("previous_heart_xp", m.previous()); result.putDouble("next_heart_xp", m.next());
        result.putDouble("health", player.getHealth()); result.putDouble("max_health", player.getMaxHealth());
    }

    public static FoodPreview preview(ServerPlayer player, ItemStack hovered) {
        return preview(player, hovered, PlayerState.get(player));
    }
    private static FoodPreview preview(ServerPlayer player, ItemStack hovered, PlayerState state) {
        Cache cache = cache(player);
        PreviewKey key = new PreviewKey(hovered);
        String database = FoodDatabase.version(player.server);
        long tags = FoodBookCatalog.tagVersion(), day = ServerConfig.nutritionRules().day(NutritionRuntime.clock(player));
        Preview previous = cache.previews.get(key);
        if (previous != null && previous.session().equals(state.session()) && previous.revision() == state.versions().preview()
                && previous.database().equals(database) && previous.tags() == tags && previous.day() == day
                && player.tickCount - previous.tick() < 40) {
            previewHits++; return previous.data();
        }
        previewComputations++;
        FoodPreview result = calculatePreview(player, hovered, state);
        cache.previews.put(key, new Preview(state.session(), state.versions().preview(), database, tags, day, player.tickCount, result));
        return result;
    }

    private static FoodPreview calculatePreview(ServerPlayer player, ItemStack hovered, PlayerState state) {
        boolean ready = FoodBookCatalog.ready(player);
        try {
            if (!ConsumptionAdapters.isCandidate(hovered) && hovered.getFoodProperties(player) == null)
                return new FoodPreview(false, true, ready, null, 0, false, null, Optional.empty(), 1);
            var d = ConsumptionAdapters.describe(player, hovered);
            var id = d.itemId();
            long count = state.discoveryCount(id.toString()), growthCount = state.growthCount(id.toString());
            double multiplier = GrowthCurve.calculateMultiplier(growthCount, ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale());
            boolean eligible = ConsumptionAdapters.eligible(player, id, d.plainWater());
            var profile = FoodDatabase.find(player.server, id);
            boolean zero = d.plainWater() || FoodDatabase.isGrowthExcluded(player.server, id);
            double base = zero ? 0 : profile.map(FoodProfile::growthXp).orElse(0.0);
            double award = eligible && profile.isPresent() && !zero ? ConsumptionSettlement.preview(state.xp(), growthCount, base,
                    d.portion(), ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale(),
                    ServerConfig.getGrowthA(), ServerConfig.getGrowthK()).xp() : 0;
            Growth growth = new Growth(zero || profile.isPresent(), base, award, multiplier,
                    zero ? "excluded_zero" : profile.map(FoodProfile::status).orElse("unresolved"));
            Nutrition nutrition = d.plainWater() ? Nutrition.ZERO
                    : FoodDatabase.findNutrition(player.server, id).map(NutritionResolver.Entry::value).orElse(null);
            if (eligible) {
                state.checkHealthBonus(GrowthCurve.calculateAppliedBonus(state.xp() + award, ServerConfig.getGrowthA(), ServerConfig.getGrowthK()));
                state.checkDiscoveryAward(id.toString());
                state.checkNutritionAward(nutrition, d.portion(), NutritionRuntime.clock(player), ServerConfig.nutritionRules());
            }
            double fatigue = d.timeExempt() ? 1 : TimeFatigue.multiplier(state.repetitions(d.timeId().toString()), ServerConfig.timeMultipliers());
            return new FoodPreview(true, true, ready, d, count, ConsumptionAdapters.modeAllows(player), growth,
                    nutrition == null ? Optional.empty() : Optional.of(nutrition.times(d.portion())), fatigue);
        } catch (RuntimeException invalid) {
            return new FoodPreview(true, false, ready, null, 0, false, null, Optional.empty(), 1);
        }
    }
}
