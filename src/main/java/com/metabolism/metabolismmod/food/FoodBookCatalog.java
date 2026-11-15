package com.metabolism.metabolismmod.food;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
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
    public record View(List<ResourceLocation> ids, int discovered) { public View { ids = List.copyOf(ids); } }
    private record Cached(String buildId, long tags, String context, int tick, java.util.Set<ResourceLocation> base, java.util.Set<String> members, View view) {}
    private static long tagVersion, sorts;
    public static long tagVersion() { return tagVersion; }
    public static long sorts() { return sorts; }
    public static void clear(ServerPlayer p) { CACHE.remove(p); }
    public static void clearAll() { CACHE.clear(); }
    private static final Map<ServerPlayer, Cached> CACHE = new WeakHashMap<>();

    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) { tagVersion++; CACHE.clear(); com.metabolism.metabolismmod.book.FoodInfoNetwork.invalidateAll(event.getPlayerList().getServer()); }
    }

    public static boolean ready(ServerPlayer player) { return FoodDatabaseSavedData.get(player.server).ready(); }

    public static View discover(ServerPlayer player, java.util.Set<String> members) {
        String buildId = FoodDatabaseSavedData.get(player.server).buildId();
        Cached cached = CACHE.get(player);
        String context = player.isCreative() + ":" + player.isSpectator() + ":" + player.level().dimension().location();
        if (cached == null || !cached.buildId().equals(buildId) || cached.tags() != tagVersion
                || !cached.context().equals(context) || player.tickCount - cached.tick() >= 40) {
            java.util.Set<ResourceLocation> scanned = scan(player);
            if (cached != null && scanned.equals(cached.base()) && cached.members().equals(members)
                    && cached.buildId().equals(buildId) && cached.tags() == tagVersion && cached.context().equals(context)) {
                CACHE.put(player, new Cached(buildId, tagVersion, context, player.tickCount, scanned, cached.members(), cached.view()));
                return cached.view();
            }
            cached = new Cached(buildId, tagVersion, context, player.tickCount, scanned, java.util.Set.of(), new View(List.of(), 0));
        } else if (cached.members().equals(members)) return cached.view();
        TreeSet<ResourceLocation> result = new TreeSet<>(cached.base());
        // Actual consumption is stronger evidence than a default-stack heuristic.
        for (String key : members) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)
                    && !BuiltInRegistries.ITEM.get(id).getDefaultInstance().is(EXCLUDE)) result.add(id);
        }
        List<ResourceLocation> ids = List.copyOf(result);
        CACHE.put(player, new Cached(buildId, tagVersion, context, cached.tick(), cached.base(), java.util.Set.copyOf(members), new View(ids, (int)ids.stream().filter(id -> members.contains(id.toString())).count())));
        sorts++;
        return CACHE.get(player).view();
    }

    private static java.util.Set<ResourceLocation> scan(ServerPlayer player) {
        java.util.Set<ResourceLocation> result = new java.util.HashSet<>();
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
        return java.util.Set.copyOf(result);
    }
}
