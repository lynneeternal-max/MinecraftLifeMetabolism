package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.book.FoodInfoNetwork;
import com.metabolism.metabolismmod.food.FoodBookCatalog;
import com.metabolism.metabolismmod.nutrition.DailyNutrition;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import java.util.*;

/** Server-thread state. Cached NBT is privately owned; readers only receive immutable values or copies. */
@EventBusSubscriber(modid = MetabolismMod.MODID)
public final class PlayerState {
    private static final Map<ServerPlayer, PlayerState> STATES = new WeakHashMap<>();
    private CompoundTag saved = new CompoundTag();
    private Map<String, Long> growthCounts = Map.of(), bookCounts = Map.of(), discoveries = Map.of(), frequencies = Map.of();
    private Set<String> discoveredIds = Set.of();
    private boolean countsValid;
    private int historyCapacity;
    private DailyView dailyView;
    private long dailyViewTime = Long.MIN_VALUE;
    private DailyNutrition.Rules dailyViewRules;
    private record DailyView(com.metabolism.metabolismmod.nutrition.Nutrition value, long unknown) {}
    private List<String> history = List.of();
    private boolean growthValid, discoveryValid, historyValid, nutritionValid;
    private int checkedAt;
    private String context = "";
    private long growthVersion, discoveryVersion, historyVersion, nutritionVersion, rewardVersion, previewVersion, revision;
    private final String session = UUID.randomUUID().toString();
    private static long countParses, historyParses, cacheHits, invalidations;
    private PlayerState() {}

    public record Versions(long growth, long discovery, long history, long nutrition, long reward, long preview, long revision) {}
    public Versions versions() { return new Versions(growthVersion, discoveryVersion, historyVersion, nutritionVersion, rewardVersion, previewVersion, revision); }
    public String session() { return session; }
    public Map<String, Long> discoveries() { if (!discoveryValid) throw new IllegalArgumentException("Invalid discoveries"); return discoveries; }
    public Set<String> discoveredIds() { discoveries(); return discoveredIds; }
    public void checkDiscoveryAward(String id) { discoveries(); Math.incrementExact(bookCounts.getOrDefault(id, growthCounts.getOrDefault(id, 0L))); }
    public long growthCount(String id) { requireGrowth(); return growthCounts.getOrDefault(id, 0L); }
    public long discoveryCount(String id) { return discoveries().getOrDefault(id, 0L); }
    public long repetitions(String id) { if (!historyValid) throw new IllegalArgumentException("Invalid fatigue history"); return frequencies.getOrDefault(id, 0L); }
    public void checkHealthBonus(double bonus) {
        requireGrowth();
        double managed = ConsumptionSettlement.healthBase(saved) + bonus;
        if (!Double.isFinite(managed) || managed < 1) throw new IllegalArgumentException("Invalid managed health");
    }
    public double xp() { requireGrowth(); return saved.getDouble("total_growth_xp"); }
    public void checkNutritionAward(com.metabolism.metabolismmod.nutrition.Nutrition addition, double portion, long now, DailyNutrition.Rules rules) {
        if (!nutritionValid) throw new IllegalArgumentException("Invalid nutrition");
        if (dailyView == null || now != dailyViewTime || !rules.equals(dailyViewRules)) {
            CompoundTag advanced = DailyNutrition.advance(saved.getCompound("daily_nutrition"), now, rules);
            dailyView = new DailyView(com.metabolism.metabolismmod.nutrition.Nutrition.load(advanced), advanced.getLong("unknown_consumptions"));
            dailyViewTime = now; dailyViewRules = rules;
        }
        if (addition == null) Math.incrementExact(dailyView.unknown());
        else dailyView.value().plus(addition.times(portion));
    }
    public CompoundTag daily() { if (!nutritionValid) throw new IllegalArgumentException("Invalid daily nutrition"); return saved.getCompound("daily_nutrition").copy(); }
    private void requireGrowth() { if (!growthValid) throw new IllegalArgumentException("Invalid growth data"); }

    public static PlayerState get(ServerPlayer player) {
        PlayerState state = STATES.get(player);
        if (state == null) {
            state = new PlayerState();
            state.refresh(player);
            STATES.put(player, state);
        } else {
            // External writers have no notification contract. Recheck values at a bounded interval.
            if (player.tickCount - state.checkedAt >= 40 || !state.context.equals(context(player))) {
                if (state.refresh(player)) FoodInfoNetwork.invalidate(player);
            } else cacheHits++;
        }
        return state;
    }

    /** Caller validates the candidate and applies attributes first. Failure before this point publishes nothing. */
    public static void commit(Player player, CompoundTag candidate) {
        player.getPersistentData().put(MetabolismMod.MODID, candidate);
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        boolean changed = true;
        try {
            PlayerState state = STATES.get(serverPlayer);
            if (state != null) changed = state.refresh(serverPlayer);
        } catch (RuntimeException failure) {
            STATES.remove(serverPlayer);
            MetabolismMod.LOGGER.warn("Discarding derived player cache after successful commit", failure);
        }
        if (changed) FoodInfoNetwork.invalidate(serverPlayer);
    }

    private boolean refresh(ServerPlayer player) {
        return refreshData(player.getPersistentData().getCompound(MetabolismMod.MODID), player.tickCount,
                context(player), ServerConfig.historyCapacity());
    }

    private boolean refreshData(CompoundTag next, int tick, String newContext, int capacity) {
        boolean initial = revision == 0;
        boolean countsChanged = initial || !Objects.equals(saved.get("lifetime_consumption_counts"), next.get("lifetime_consumption_counts"));
        boolean growthChanged = countsChanged || !Objects.equals(saved.get("total_growth_xp"), next.get("total_growth_xp"))
                || !Objects.equals(saved.get("initial_max_health"), next.get("initial_max_health"))
                || !Objects.equals(saved.get("admin_health_adjustment"), next.get("admin_health_adjustment"))
                || !Objects.equals(saved.get("health_data_version"), next.get("health_data_version"))
                || !Objects.equals(saved.get("health_initialized"), next.get("health_initialized"))
                || !Objects.equals(saved.get("consumption_data_version"), next.get("consumption_data_version"));
        boolean bookChanged = countsChanged || !Objects.equals(saved.get("book_consumption_counts"), next.get("book_consumption_counts"));
        boolean fatigueChanged = initial || historyCapacity != capacity || !Objects.equals(saved.get("food_history"), next.get("food_history"));
        CompoundTag previousDaily = saved.getCompound("daily_nutrition"), nextDaily = next.getCompound("daily_nutrition");
        boolean dailyChanged = initial || !previousDaily.equals(nextDaily);
        boolean meaningfulDaily = dailyChanged && !intake(previousDaily).equals(intake(nextDaily));
        boolean rewardChanged = initial || previousDaily.getLong("reward_until_tick") != nextDaily.getLong("reward_until_tick");
        boolean changed = initial || growthChanged || bookChanged || fatigueChanged || meaningfulDaily || rewardChanged || !context.equals(newContext)
                || !Objects.equals(saved.get("admin_health_adjustment"), next.get("admin_health_adjustment"));
        if (countsChanged) {
            countsValid = false;
            try {
                if (!next.contains("lifetime_consumption_counts", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Missing counts");
                growthCounts = table(next.getCompound("lifetime_consumption_counts")); countsValid = true;
            } catch (RuntimeException invalid) { growthCounts = Map.of(); }
            countParses++;
        }
        if (growthChanged) {
            growthValid = false;
            try {
                if (!next.getBoolean("health_initialized") || !next.contains("total_growth_xp", Tag.TAG_DOUBLE)
                        || !Double.isFinite(next.getDouble("total_growth_xp")) || next.getDouble("total_growth_xp") < 0
                        || !next.contains("consumption_data_version", Tag.TAG_INT) || next.getInt("consumption_data_version") != 1
                        || !countsValid) throw new IllegalArgumentException("Invalid growth state");
                ConsumptionSettlement.healthBase(next);
                growthValid = true;
            } catch (RuntimeException invalid) { /* Preserve independently valid counts. */ }
            growthVersion++;
        }
        if (bookChanged) {
            discoveryValid = false;
            try {
                if (!countsValid || next.contains("book_consumption_counts") && !next.contains("book_consumption_counts", Tag.TAG_COMPOUND))
                    throw new IllegalArgumentException("Invalid discoveries");
                bookCounts = table(next.getCompound("book_consumption_counts"));
                Map<String, Long> merged = new HashMap<>(growthCounts);
                bookCounts.forEach((id, n) -> merged.merge(id, n, Math::max));
                discoveries = Map.copyOf(merged);
                Set<String> ids = new HashSet<>();
                discoveries.forEach((id, n) -> { if (n > 0) ids.add(id); });
                discoveredIds = Set.copyOf(ids); discoveryValid = true;
            } catch (RuntimeException invalid) { discoveries = Map.of(); bookCounts = Map.of(); discoveredIds = Set.of(); }
            discoveryVersion++;
        }
        if (fatigueChanged) {
            historyValid = false;
            try {
                List<String> complete = TimeFatigue.history(next);
                List<String> updated = List.copyOf(complete.subList(Math.max(0, complete.size() - capacity), complete.size()));
                // Update both inserted and evicted identities; consumers see an immutable frequency table.
                Map<String, Long> updatedFrequencies = new HashMap<>(frequencies);
                int overlap = Math.min(history.size(), updated.size());
                while (overlap > 0 && !history.subList(history.size() - overlap, history.size()).equals(updated.subList(0, overlap))) overlap--;
                for (String id : history.subList(0, history.size() - overlap))
                    updatedFrequencies.computeIfPresent(id, (key, n) -> n == 1 ? null : n - 1);
                for (String id : updated.subList(overlap, updated.size())) updatedFrequencies.merge(id, 1L, Long::sum);
                history = updated; frequencies = Map.copyOf(updatedFrequencies); historyValid = true;
            } catch (RuntimeException invalid) { history = List.of(); frequencies = Map.of(); }
            historyCapacity = capacity;
            historyParses++; historyVersion++;
        }
        if (dailyChanged) {
            dailyView = null;
            nutritionValid = false;
            try { DailyNutrition.validate(nextDaily); nutritionValid = true; } catch (RuntimeException invalid) { /* domain-local error */ }
            if (meaningfulDaily) nutritionVersion++;
        }
        if (rewardChanged) rewardVersion++;
        if (initial || growthChanged || bookChanged || fatigueChanged || meaningfulDaily || !context.equals(newContext)) previewVersion++;
        saved = next.copy(); checkedAt = tick; context = newContext;
        if (changed) { revision++; invalidations++; }
        return changed;
    }

    private static CompoundTag intake(CompoundTag daily) {
        CompoundTag copy = daily.copy(); copy.remove("last_day_time"); copy.remove("reward_until_tick"); return copy;
    }
    private static Map<String, Long> table(CompoundTag tag) {
        Map<String, Long> values = new HashMap<>();
        for (String id : tag.getAllKeys()) {
            var parsed = net.minecraft.resources.ResourceLocation.tryParse(id);
            if (parsed == null || !parsed.toString().equals(id) || !tag.contains(id, Tag.TAG_LONG) || tag.getLong(id) < 0)
                throw new IllegalArgumentException("Invalid count");
            values.put(id, tag.getLong(id));
        }
        return Map.copyOf(values);
    }
    private static String context(ServerPlayer p) {
        return p.isCreative() + ":" + p.isSpectator() + ":" + p.level().dimension().location() + ":"
                + ServerConfig.countCreativeConsumption() + ":" + ServerConfig.getGrowthFloorRatio() + ":" + ServerConfig.getGrowthDecayScale()
                + ":" + ServerConfig.timeMultipliers() + ":" + ServerConfig.timeFatigueBlacklist() + ":" + ServerConfig.historyCapacity()
                + ":" + ServerConfig.balancedDietEnabled() + ":" + ServerConfig.nutritionRules()
                + ":" + ServerConfig.hasteAmplifier() + ":" + ServerConfig.speedAmplifier() + ":" + ServerConfig.resistanceAmplifier();
    }
    public static String diagnostics() { return "countParses=" + countParses + ", historyParses=" + historyParses + ", stateHits=" + cacheHits + ", invalidations=" + invalidations; }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity()); }
    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone e) { clear(e.getOriginal()); clear(e.getEntity()); }
    private static void clear(Player player) {
        if (player instanceof ServerPlayer p) {
            STATES.remove(p); FoodInfoNetwork.clear(p); FoodBookCatalog.clear(p);
            com.metabolism.metabolismmod.book.FoodInfoService.clear(p);
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) {
        STATES.clear(); ServerConfig.endSession(); FoodInfoNetwork.clearAll(); FoodBookCatalog.clearAll();
        com.metabolism.metabolismmod.book.FoodInfoService.clearAll();
    }
}
