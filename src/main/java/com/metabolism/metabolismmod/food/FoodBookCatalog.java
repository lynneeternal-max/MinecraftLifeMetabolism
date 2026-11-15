package com.metabolism.metabolismmod.food;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;

import java.util.List;
import java.util.TreeSet;
import java.util.Map;
import java.util.WeakHashMap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;

/** Registry discovery, including unresolved foods. Recipe ingredients are not automatically foods. */
@EventBusSubscriber(modid = MetabolismMod.MODID)
public final class FoodBookCatalog {
    private FoodBookCatalog() {}
    private static final TagKey<net.minecraft.world.item.Item> INCLUDE = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book/include"));
    private static final TagKey<net.minecraft.world.item.Item> EXCLUDE = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book/exclude"));
    private record Cached(String buildId, int tick, List<ResourceLocation> ids) {}
    private static final Map<ServerPlayer, Cached> CACHE = new WeakHashMap<>();

    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) CACHE.clear();
    }

    public static boolean ready(ServerPlayer player) { return FoodDatabaseSavedData.get(player.server).ready(); }

    public static List<ResourceLocation> discover(ServerPlayer player, CompoundTag counts) {
        String buildId = FoodDatabaseSavedData.get(player.server).buildId();
        Cached cached = CACHE.get(player);
        if (cached == null || !cached.buildId().equals(buildId) || player.tickCount - cached.tick() >= 1200) {
            cached = new Cached(buildId, player.tickCount, scan(player));
            CACHE.put(player, cached);
        }
        TreeSet<ResourceLocation> result = new TreeSet<>(cached.ids());
        // Actual consumption is stronger evidence than a default-stack heuristic.
        for (String key : counts.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)
                    && !BuiltInRegistries.ITEM.get(id).getDefaultInstance().is(EXCLUDE)) result.add(id);
        }
        return List.copyOf(result);
    }

    private static List<ResourceLocation> scan(ServerPlayer player) {
        TreeSet<ResourceLocation> result = new TreeSet<>();
        for (var item : BuiltInRegistries.ITEM) {
            var stack = item.getDefaultInstance();
            if (stack.isEmpty() || stack.is(EXCLUDE)) continue;
            if (ThirstCompatibility.isWaterskin(stack) && !stack.is(INCLUDE)) continue;
            boolean food = item == Items.CAKE || stack.is(INCLUDE)
                    || ConsumptionAdapters.resolveFinishedItem(stack, player) != null;
            // Some drink mods only override the use animation, not FOOD/default components.
            try {
                food |= stack.getUseAnimation() == UseAnim.EAT || stack.getUseAnimation() == UseAnim.DRINK;
            } catch (RuntimeException ignored) {
                // Context-dependent animation must not make the entire book unusable.
            }
            if (food) result.add(BuiltInRegistries.ITEM.getKey(item));
        }
        return List.copyOf(result);
    }
}
