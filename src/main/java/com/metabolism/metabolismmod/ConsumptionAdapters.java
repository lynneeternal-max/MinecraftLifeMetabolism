package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.BlockItem;
import com.metabolism.metabolismmod.food.FoodDatabase;
import java.util.Set;

/** Maps verified, completed consumption paths to the shared food database. */
public final class ConsumptionAdapters {
    private static final String BITEABLE_ITEM =
            "net.yirmiri.dungeonsdelight.common.item.food_type.BiteableItem";
    private static final Set<String> VERIFIED_DRINK_TYPES = Set.of(
            "vectorwing.farmersdelight.common.item.DrinkableItem",
            "net.satisfy.foundation.food.PlaceableDrinkItem",
            "net.satisfy.vinery.core.item.GrapejuiceBottleItem",
            "com.github.ysbbbbbb.kaleidoscopecookery.item.TeacupItem",
            "com.github.ysbbbbbb.kaleidoscopetavern.item.DrinkBlockItem",
            "com.github.ysbbbbbb.kaleidoscopetavern.item.CocktailBlockItem");
    private static final Set<ResourceLocation> DRINKS_WITHOUT_FOOD = Set.of(
            ResourceLocation.withDefaultNamespace("milk_bucket"),
            ResourceLocation.withDefaultNamespace("ominous_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "milk_bottle"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "hot_cocoa"),
            ResourceLocation.fromNamespaceAndPath("farmersdelight", "melon_juice"));

    private ConsumptionAdapters() {
    }

    /** Cheap common-side filter; a server response still decides whether the item is applicable. */
    public static boolean isCandidate(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return stack.is(Items.CAKE) || stack.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book/include"))) || ConsumptionAdapters.isKnownConsumable(stack)
                || ThirstCompatibility.isWaterskin(stack) || (stack.getItem() instanceof BlockItem block && (hasType(block.getBlock(), "vectorwing.farmersdelight.common.block.PieBlock") || hasType(block.getBlock(), "net.satisfy.bakery.core.block.PieBlock")) )
                || stack.getUseAnimation() == net.minecraft.world.item.UseAnim.EAT || stack.getUseAnimation() == net.minecraft.world.item.UseAnim.DRINK;
    }

    public enum AdapterType { ITEM, INSTANT_BLOCK, MULTI_BITE, CONTENT_CONTAINER, PIE_SLICE }
    public enum CachePolicy { SHORT_LIVED, CONTEXT_DEPENDENT }
    public record Description(ResourceLocation itemId, String completeUnit, double portion, double remainingPortion,
                              int servings, AdapterType type, boolean plainWater, boolean ignored,
                              boolean requiresComponents, boolean playerDependent, CachePolicy cachePolicy,
                              ResourceLocation timeId, boolean timeExempt) {}
    public static boolean modeAllows(ServerPlayer player) {
        return !player.isSpectator() && (!player.isCreative() || ServerConfig.countCreativeConsumption());
    }
    public static boolean eligible(ServerPlayer player, ResourceLocation id, boolean water) {
        return modeAllows(player) && !water && !FoodDatabase.isIgnoredConsumable(player.server, id);
    }
    public static Description describe(ServerPlayer player, ItemStack original) {
        if (original.isEmpty()) throw new IllegalArgumentException("Empty consumption");
        boolean container = ThirstCompatibility.isWaterskin(original);
        boolean pie = original.getItem() instanceof BlockItem block
                && (hasType(block.getBlock(), "vectorwing.farmersdelight.common.block.PieBlock")
                    || hasType(block.getBlock(), "net.satisfy.bakery.core.block.PieBlock"));
        ItemStack content = com.metabolism.metabolismmod.compat.GrillingCompatibility.selected(original, player);
        if (container) content = ThirstCompatibility.consumedContent(original);
        else if (pie) {
            try { content = ((ItemStack)((BlockItem)original.getItem()).getBlock().getClass()
                    .getMethod("getPieSliceItem").invoke(((BlockItem)original.getItem()).getBlock())).copy(); }
            catch (ReflectiveOperationException failure) { throw new IllegalArgumentException("Cannot resolve pie serving", failure); }
        }
        if (content.isEmpty()) throw new IllegalArgumentException("Empty content");
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(content.getItem());
        double portion = content.is(Items.CAKE) ? 1.0 / 7 : 1, remaining = 1;
        int servings = container ? ThirstCompatibility.servings(original) : 1;
        AdapterType type = container ? AdapterType.CONTENT_CONTAINER : pie ? AdapterType.PIE_SLICE
                : content.is(Items.CAKE) ? AdapterType.INSTANT_BLOCK : AdapterType.ITEM;
        if (hasType(content.getItem(), BITEABLE_ITEM)) {
            int capacity = content.getMaxDamage(), bites = capacity - content.getDamageValue();
            if (capacity <= 0 || bites <= 0) throw new IllegalArgumentException("No remaining bites");
            portion = 1.0 / capacity; remaining = (double)bites / capacity; servings = bites;
            type = AdapterType.MULTI_BITE;
        }
        if (servings <= 0) throw new IllegalArgumentException("No remaining servings");
        int dishServings = com.metabolism.metabolismmod.compat.AddedFoodCompatibility.servings(content);
        if (dishServings > 0 && !content.has(DataComponents.FOOD)) {
            portion = 1.0 / dishServings; servings = dishServings; type = AdapterType.INSTANT_BLOCK;
        }
        boolean water = ThirstCompatibility.isPlainWater(content);
        boolean ignored = FoodDatabase.isIgnoredConsumable(player.server, id);
        ItemStack timed = container ? content : original;
        return new Description(id, container ? "one_bottle_sized_serving" : "one_complete_item", portion, remaining, servings, type, water, ignored,
                container || com.metabolism.metabolismmod.compat.GrillingCompatibility.plate(original) || content.is(Items.POTION) || com.metabolism.metabolismmod.compat.AddedFoodCompatibility.hasFilling(content), true, CachePolicy.SHORT_LIVED,
                BuiltInRegistries.ITEM.getKey(timed.getItem()),
                pie || (dishServings > 0 && !content.has(DataComponents.FOOD)) || content.is(Items.CAKE) || TimeFatigue.exempt(timed) || !modeAllows(player) || ignored || water);
    }

    public record FinishedConsumption(ResourceLocation itemId, double portion) {}

    /** Runtime inventory discovery uses verified identities, never a drink animation heuristic. */
    public static boolean isKnownConsumable(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return stack.has(DataComponents.FOOD) || com.metabolism.metabolismmod.compat.AddedFoodCompatibility.servings(stack) > 0 || DRINKS_WITHOUT_FOOD.contains(id)
                || ThirstCompatibility.restoresThirst(stack) || ThirstCompatibility.isPlainWater(stack)
                || VERIFIED_DRINK_TYPES.stream().anyMatch(type -> hasType(stack.getItem(), type));
    }

    /** Only confirmed content loss is a survival consumption. Component changes alone
     * (wine age, effects, purity, etc.) do not prove anything was eaten. */
    @Nullable
    public static FinishedConsumption resolveFinishedConsumption(ItemStack before, ItemStack result,
                                                                  ServerPlayer player) {
        if (com.metabolism.metabolismmod.compat.GrillingCompatibility.nativeSettlement(before)) return null;
        if (ThirstCompatibility.isWaterskin(before)) {
            int remaining = ThirstCompatibility.servings(before);
            boolean consumed = remaining > 0
                    && remaining - ThirstCompatibility.servings(result) == 1;
            if (!consumed && !(player.getAbilities().instabuild && remaining > 0)) return null;
            ItemStack content = ThirstCompatibility.consumedContent(before);
            return content.isEmpty() ? null : confirmedDescription(before, player);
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
                    ? confirmedDescription(before, player) : null;
        }
        boolean consumed = result.isEmpty() || !ItemStack.isSameItem(before, result)
                || result.getCount() < before.getCount();
        return consumed || creative ? confirmedDescription(before, player) : null;
    }

    private static FinishedConsumption confirmedDescription(ItemStack before, ServerPlayer player) {
        Description description = describe(player, before);
        // A whole dish eaten from inventory consumes the entire stack item, unlike placed bites.
        double portion = com.metabolism.metabolismmod.compat.AddedFoodCompatibility.servings(before) > 0
                ? 1 : description.portion();
        return new FinishedConsumption(description.itemId(), portion);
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
