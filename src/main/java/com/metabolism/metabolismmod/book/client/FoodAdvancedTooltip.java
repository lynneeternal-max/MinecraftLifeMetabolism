package com.metabolism.metabolismmod.book.client;

import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.book.FoodInfoNetwork;
import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** F3+H only. Actual item components identify a cached, server-computed preview. */
@EventBusSubscriber(modid = MetabolismMod.MODID, value = Dist.CLIENT)
public final class FoodAdvancedTooltip {
    private static final long REFRESH_NANOS = 2_000_000_000L;
    private static final long RETRY_NANOS = 3_000_000_000L;
    private static final long THROTTLE_NANOS = 250_000_000L;
    private static final Map<Integer, StackKey> PENDING = new HashMap<>();
    private static final Map<StackKey, Cached> CACHE = new LinkedHashMap<>(128, .75F, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<StackKey, Cached> eldest) {
            if (size() <= 128) return false;
            PENDING.remove(eldest.getValue().requestId);
            return true;
        }
    };
    private static Object connection;
    private static int sequence;
    private static long lastRequest;

    private FoodAdvancedTooltip() {}

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        // Startup search trees use a null player; neither they nor normal tooltips cause traffic.
        if (!event.getFlags().isAdvanced() || event.getEntity() == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.options.advancedItemTooltips || minecraft.level == null || minecraft.getConnection() == null) return;
        if (connection != minecraft.getConnection()) reset(minecraft.getConnection());
        ItemStack stack = event.getItemStack();
        if (!candidate(stack, event.getEntity())) return;

        long now = System.nanoTime();
        PENDING.entrySet().removeIf(entry -> {
            Cached pending = CACHE.get(entry.getValue());
            if (pending == null) return true;
            if (now - pending.requestedAt < RETRY_NANOS) return false;
            pending.requestId = 0; return true;
        });
        StackKey key = new StackKey(stack);
        Cached cached = CACHE.computeIfAbsent(key, ignored -> new Cached());
        boolean expired = cached.data == null || now - cached.receivedAt >= REFRESH_NANOS;
        boolean retry = cached.requestId == 0 || now - cached.requestedAt >= RETRY_NANOS;
        if (!cached.unavailable && expired && retry && (lastRequest == 0 || now - lastRequest >= THROTTLE_NANOS)) {
            PENDING.remove(cached.requestId);
            int requestId = nextId();
            cached.requestId = requestId;
            cached.requestedAt = now;
            lastRequest = now;
            PENDING.put(requestId, key);
            // The network helper bounds the encoded components before sending.
            if (!FoodInfoNetwork.request(requestId, key.stack, minecraft.level.registryAccess())) {
                PENDING.remove(requestId);
                cached.requestId = 0;
                cached.unavailable = true;
            }
        }
        if (cached.unavailable) FoodInfoText.unavailable(event.getToolTip());
        else if (cached.data == null) FoodInfoText.loading(event.getToolTip());
        else FoodInfoText.appendSummary(event.getToolTip(), cached.data);
    }

    public static void receive(FoodInfoNetwork.Snapshot response) {
        Minecraft minecraft = Minecraft.getInstance();
        if (connection == null || connection != minecraft.getConnection()) return;
        StackKey key = PENDING.remove(response.requestId());
        if (key == null) return;
        Cached cached = CACHE.get(key);
        if (cached == null || cached.requestId != response.requestId()) return;
        cached.data = response.data().copy();
        cached.receivedAt = System.nanoTime();
        cached.requestId = 0;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { reset(null); }

    @SubscribeEvent
    public static void clonePlayer(ClientPlayerNetworkEvent.Clone event) { reset(null); }

    public static void invalidate() { CACHE.clear(); PENDING.clear(); lastRequest = 0; }

    private static void reset(Object currentConnection) {
        CACHE.clear();
        PENDING.clear();
        FoodInfoNetwork.resetClient();
        connection = currentConnection;
        lastRequest = 0;
        // Do not recycle request IDs when switching worlds: late replies cannot match new entries.
    }

    private static int nextId() {
        if (++sequence <= 0) sequence = 1;
        return sequence;
    }

    private static boolean candidate(ItemStack stack, Player player) {
        if (stack.isEmpty()) return false;
        try {
            if (ThirstCompatibility.isWaterskin(stack)) return ThirstCompatibility.servings(stack) > 0;
            return ConsumptionAdapters.isCandidate(stack) || stack.getFoodProperties(player) != null;
        } catch (RuntimeException contextDependent) {
            // A third-party item needing extra context must not crash another item's tooltip.
            return false;
        }
    }

    private static final class Cached {
        private CompoundTag data;
        private int requestId;
        private long requestedAt;
        private long receivedAt;
        private boolean unavailable;
    }

    /** Count is irrelevant to one-serving previews; potion contents and remaining damage are not. */
    private static final class StackKey {
        private final ItemStack stack;
        private final int hash;
        private StackKey(ItemStack original) {
            stack = original.copyWithCount(1);
            hash = ItemStack.hashItemAndComponents(stack);
        }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            return other instanceof StackKey key && ItemStack.isSameItemSameComponents(stack, key.stack);
        }
    }
}
