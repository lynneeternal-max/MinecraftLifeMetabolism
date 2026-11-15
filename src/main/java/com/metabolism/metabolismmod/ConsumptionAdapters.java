package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Set;

/** Maps verified, completed consumption paths to the shared food database. */
public final class ConsumptionAdapters {
    private static final String BITEABLE_ITEM =
            "net.yirmiri.dungeonsdelight.common.item.food_type.BiteableItem";
    private static final Set<String> VERIFIED_DRINK_TYPES = Set.of(
            "vectorwing.farmersdelight.common.item.DrinkableItem",
            "net.satisfy.foundation.food.PlaceableDrinkItem",
            "net.satisfy.vinery.core.item.GrapejuiceBottleItem");
    private static final Set<ResourceLocation> DRINKS_WITHOUT_FOOD = Set.of(
            ResourceLocation.withDefaultNamespace("milk_bucket"),
            ResourceLocation.withDefaultNamespace("ominous_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "milk_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "hot_cocoa"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "melon_juice"));

    private ConsumptionAdapters() {
    }

    public record FinishedConsumption(ResourceLocation itemId, double portion) {}

    /** Runtime inventory discovery uses verified identities, never a drink animation heuristic. */
    public static boolean isKnownConsumable(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return stack.has(DataComponents.FOOD) || DRINKS_WITHOUT_FOOD.contains(id)
                || ThirstCompatibility.restoresThirst(stack) || ThirstCompatibility.isPlainWater(stack)
                || VERIFIED_DRINK_TYPES.stream().anyMatch(type -> hasType(stack.getItem(), type));
    }

    /** Only confirmed content loss is a survival consumption. Component changes alone
     * (wine age, effects, purity, etc.) do not prove anything was eaten. */
    @Nullable
    public static FinishedConsumption resolveFinishedConsumption(ItemStack before, ItemStack result,
                                                                  ServerPlayer player) {
        if (ThirstCompatibility.isWaterskin(before)) {
            int remaining = ThirstCompatibility.servings(before);
            boolean consumed = remaining > 0
                    && remaining - ThirstCompatibility.servings(result) == 1;
            if (!consumed && !(player.getAbilities().instabuild && remaining > 0)) return null;
            ItemStack content = ThirstCompatibility.consumedContent(before);
            return content.isEmpty() ? null : new FinishedConsumption(
                    BuiltInRegistries.ITEM.getKey(content.getItem()), 1.0);
        }
        ResourceLocation id = resolveFinishedItem(before, player);
        if (id == null) {
            return null;
        }
        boolean creative = player.getAbilities().instabuild;
        if (hasType(before.getItem(), BITEABLE_ITEM)) {
            int capacity = before.getMaxDamage();
            int remaining = capacity - before.getDamageValue();
            if (capacity <= 0 || remaining <= 0) {
                return null;
            }
            // BiteableItem calls hurtAndBreak(1). SippableItem inherits that method.
            // A final bite may break one item in a stack and reset the next one's damage.
            boolean oneBite = ItemStack.isSameItem(before, result)
                    && before.getCount() == result.getCount()
                    && result.getDamageValue() == before.getDamageValue() + 1;
            boolean finalBite = remaining == 1 && (result.isEmpty()
                    || !ItemStack.isSameItem(before, result)
                    || result.getCount() == before.getCount() - 1);
            return creative || oneBite || finalBite
                    ? new FinishedConsumption(id, 1.0 / capacity) : null;
        }
        boolean consumed = result.isEmpty() || !ItemStack.isSameItem(before, result)
                || result.getCount() < before.getCount();
        return consumed || creative ? new FinishedConsumption(id, 1.0) : null;
    }

    /** Match verified implementation inheritance without making optional mods dependencies. */
    public static boolean hasType(Object instance, String className) {
        for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals(className)) {
                return true;
            }
        }
        return false;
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
                || ThirstCompatibility.restoresThirst(stack) || ThirstCompatibility.isPlainWater(stack)
                || VERIFIED_DRINK_TYPES.stream().anyMatch(type -> hasType(stack.getItem(), type))
                ? itemId : null;
    }
}
