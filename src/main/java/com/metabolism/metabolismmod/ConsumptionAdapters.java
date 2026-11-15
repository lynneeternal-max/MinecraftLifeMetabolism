package com.metabolism.metabolismmod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Set;

/** Maps verified, completed consumption paths to the shared food database. */
public final class ConsumptionAdapters {
    private static final Set<ResourceLocation> DRINKS_WITHOUT_FOOD = Set.of(
            ResourceLocation.withDefaultNamespace("milk_bucket"),
            ResourceLocation.withDefaultNamespace("ominous_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "milk_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "hot_cocoa"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "melon_juice"));

    private ConsumptionAdapters() {
    }

    /**
     * Takes Finish#getItem(), the snapshot from before consumption, rather than the
     * resulting bowl/bottle. The caller owns settlement and Creative-mode policy.
     * FOOD is queried with the player so NeoForge item overrides are respected.
     */
    @Nullable
    public static ResourceLocation resolveFinishedItem(ItemStack stack, ServerPlayer player) {
        if (stack.isEmpty()) {
            return null;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return stack.getFoodProperties(player) != null || DRINKS_WITHOUT_FOOD.contains(itemId)
                ? itemId : null;
    }
}
