package com.metabolism.metabolismmod.compat;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Optional bridge to the verified public APIs in ThirstWasTaken2 1.10.1. */
public final class ThirstCompatibility {
    private ThirstCompatibility() {}

    private record Api(Method plainWater, Method restoresThirst, Method waterskin, Method servings,
                       Method drinkItem) {}

    private static final class OptionalApi {
        private static final Api INSTANCE = load();

        private static Api load() {
            try {
                Class<?> purity = Class.forName("com.thirstwastaken2.purity.WaterPurity");
                Class<?> api = Class.forName("com.thirstwastaken2.api.ThirstApi");
                Class<?> waterskin = Class.forName("com.thirstwastaken2.item.WaterskinItem");
                Class<?> manager = Class.forName("com.thirstwastaken2.data.ThirstManager");
                return new Api(purity.getMethod("isPlainWaterDrink", ItemStack.class),
                        api.getMethod("restoresThirst", ItemStack.class),
                        waterskin.getMethod("is", ItemStack.class),
                        waterskin.getMethod("servings", ItemStack.class),
                        manager.getMethod("drinkItem", Player.class, ItemStack.class));
            } catch (ClassNotFoundException absent) {
                var mods = net.neoforged.fml.ModList.get();
                if (mods != null && mods.isLoaded("thirstwastaken2")) {
                    throw new IllegalStateException("Loaded ThirstWasTaken2 is missing a required consumption API", absent);
                }
                return null;
            } catch (ReflectiveOperationException incompatibleVersion) {
                throw new IllegalStateException("Unsupported ThirstWasTaken2 consumption API", incompatibleVersion);
            }
        }
    }

    /** Tests contents, not merely a shared bottle/container item ID. */
    public static boolean isPlainWater(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.is(Items.POTION)) {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            return contents != null && contents.is(Potions.WATER) && contents.customEffects().isEmpty();
        }
        Api api = OptionalApi.INSTANCE;
        return api != null && (boolean) invoke(api.plainWater(), stack);
    }

    public static boolean restoresThirst(ItemStack stack) {
        Api api = OptionalApi.INSTANCE;
        return !stack.isEmpty() && api != null && (boolean) invoke(api.restoresThirst(), stack);
    }

    /**
     * For verified direct Item.finishUsingItem callers ONLY (Candlelight table).
     * Ordinary ItemStack.finishUsingItem already invokes this in Thirst's mixin.
     * Delegating preserves Thirst's purity effects and cancellable drink event.
     */
    public static void drinkDirect(Player player, ItemStack consumed) {
        Api api = OptionalApi.INSTANCE;
        if (api != null && !player.level().isClientSide() && !consumed.isEmpty()) {
            invoke(api.drinkItem(), player, consumed);
        }
    }

    public static boolean isWaterskin(ItemStack stack) {
        Api api = OptionalApi.INSTANCE;
        return !stack.isEmpty() && api != null && (boolean) invoke(api.waterskin(), stack);
    }

    /** Remaining bottle-sized water servings; zero for empty or unrelated items. */
    public static int servings(ItemStack stack) {
        return isWaterskin(stack) ? (int) invoke(OptionalApi.INSTANCE.servings(), stack) : 0;
    }

    /**
     * A reusable waterskin is a tool, not the consumption identity. Its verified
     * fill operation adds one serving per water bottle and finish removes one.
     * This snapshot is used only for metabolism; the original stack retains all
     * Thirst purity, salt, container, and remaining-content behavior.
     */
    public static ItemStack consumedContent(ItemStack before) {
        if (!isWaterskin(before)) return before;
        if (servings(before) <= 0) return ItemStack.EMPTY;
        ItemStack water = new ItemStack(Items.POTION);
        water.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.WATER));
        return water;
    }

    private static Object invoke(Method method, Object... arguments) {
        try {
            return method.invoke(null, arguments);
        } catch (IllegalAccessException | InvocationTargetException failure) {
            throw new IllegalStateException("ThirstWasTaken2 content lookup failed: " + method.getName(), failure);
        }
    }
}
