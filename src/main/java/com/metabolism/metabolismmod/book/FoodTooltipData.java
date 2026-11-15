package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.GrowthCurve;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.ServerConfig;
import com.metabolism.metabolismmod.TimeFatigue;
import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import com.metabolism.metabolismmod.food.FoodBookCatalog;
import com.metabolism.metabolismmod.food.FoodDatabase;
import com.metabolism.metabolismmod.food.FoodProfile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;

/** Server-side preview of the hovered stack's next serving, independent of book discovery locks. */
public final class FoodTooltipData {
    private static final String BITEABLE = "net.yirmiri.dungeonsdelight.common.item.food_type.BiteableItem";
    private static final String FD_PIE = "vectorwing.farmersdelight.common.block.PieBlock";
    private static final String BAKERY_PIE = "net.satisfy.bakery.core.block.PieBlock";
    private static final TagKey<Item> INCLUDE = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book/include"));
    private FoodTooltipData() {}

    /** Cheap common-side filter; a server response still decides whether the item is applicable. */
    public static boolean isCandidate(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return stack.is(Items.CAKE) || stack.is(INCLUDE) || ConsumptionAdapters.isKnownConsumable(stack)
                || ThirstCompatibility.isWaterskin(stack) || isPie(stack)
                || stack.getUseAnimation() == UseAnim.EAT || stack.getUseAnimation() == UseAnim.DRINK;
    }

    public static CompoundTag preview(ServerPlayer player, ItemStack hovered) {
        CompoundTag result = new CompoundTag();
        result.putBoolean("valid", true);
        result.putBoolean("database_ready", FoodBookCatalog.ready(player));
        try {
            if (!isCandidate(hovered) && hovered.getFoodProperties(player) == null) return result;
            boolean waterskin = ThirstCompatibility.isWaterskin(hovered);
            boolean pie = isPie(hovered);
            ItemStack stack = waterskin ? ThirstCompatibility.consumedContent(hovered)
                    : pie ? pieSlice(hovered) : hovered;
            if (stack.isEmpty()) return result;
            result.putBoolean("applicable", true);
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            result.putString("consumption_id", id.toString());
            result.putBoolean("mapped_serving", waterskin || pie);
            if (waterskin) result.putInt("servings", ThirstCompatibility.servings(hovered));
            double portion = stack.is(Items.CAKE) ? 1.0 / 7 : 1;
            double remaining = 1;
            if (ConsumptionAdapters.hasType(stack.getItem(), BITEABLE)) {
                int capacity = stack.getMaxDamage();
                int bites = capacity - stack.getDamageValue();
                if (capacity <= 0 || bites <= 0) {
                    result.putBoolean("applicable", false);
                    return result;
                }
                portion = 1.0 / capacity;
                remaining = (double) bites / capacity;
            }
            result.putDouble("portion", portion);
            result.putDouble("remaining_portion", remaining);
            CompoundTag data = player.getPersistentData().getCompound(MetabolismMod.MODID);
            if (!data.getBoolean("health_initialized") || !data.contains("total_growth_xp", Tag.TAG_DOUBLE)
                    || !Double.isFinite(data.getDouble("total_growth_xp")) || data.getDouble("total_growth_xp") < 0)
                throw new IllegalArgumentException("Missing or invalid player growth state");
            result.putLong("count", FoodBookDiscovery.counts(data).getLong(id.toString()));
            long previous = data.getCompound("lifetime_consumption_counts").getLong(id.toString());
            double multiplier = GrowthCurve.calculateMultiplier(previous, ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale());
            boolean eligible = !player.isSpectator() && (!player.isCreative() || ServerConfig.countCreativeConsumption());
            result.putBoolean("eligible", eligible);
            result.putDouble("lifetime_multiplier", multiplier);
            var profile = FoodDatabase.find(player.server, id);
            boolean water = ThirstCompatibility.isPlainWater(stack);
            boolean excludedGrowth = FoodDatabase.isGrowthExcluded(player.server, id);
            result.putBoolean("growth_known", water || excludedGrowth || profile.isPresent());
            if (water) {
                // Exact same content branch as MetabolismMod.settleConsumption, not a bottle-ID guess.
                result.putDouble("base_xp", 0);
                result.putDouble("next_xp", 0);
                result.put("nutrition", FoodProfile.Nutrition.ZERO.save());
            } else {
                if (excludedGrowth) {
                    result.putDouble("base_xp", 0);
                    result.putDouble("next_xp", 0);
                    result.putString("status", "excluded_zero");
                }
                if (profile.isPresent()) {
                    result.putDouble("base_xp", profile.get().growthXp());
                    result.putDouble("next_xp", eligible ? profile.get().growthXp() * portion * multiplier : 0);
                    result.putString("status", profile.get().status());
                }
                FoodDatabase.findNutrition(player.server, id).ifPresent(n -> result.put("nutrition", n.value().save()));
            }
            ItemStack timedStack = waterskin ? stack : hovered;
            boolean exempt = pie || stack.is(Items.CAKE) || TimeFatigue.exempt(timedStack) || !eligible
                    || FoodDatabase.isIgnoredConsumable(player.server, id);
            result.putBoolean("time_exempt", exempt);
            // Match onItemUseStarted: reusable containers use their actual consumed content.
            ResourceLocation timeId = BuiltInRegistries.ITEM.getKey(timedStack.getItem());
            long repetitions = TimeFatigue.history(data).stream().filter(timeId.toString()::equals).count();
            var multipliers = ServerConfig.timeMultipliers();
            result.putDouble("time_multiplier", exempt ? 1 : multipliers.get((int) Math.min(repetitions, multipliers.size() - 1L)).doubleValue());
        } catch (RuntimeException invalid) {
            // A preview failure must not prevent the rest of an item's tooltip or mutate player state.
            result.putBoolean("applicable", true);
            result.putBoolean("valid", false);
        }
        return result;
    }

    private static boolean isPie(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block
                && (ConsumptionAdapters.hasType(block.getBlock(), FD_PIE) || ConsumptionAdapters.hasType(block.getBlock(), BAKERY_PIE));
    }

    private static ItemStack pieSlice(ItemStack stack) {
        try {
            var block = ((BlockItem) stack.getItem()).getBlock();
            return ((ItemStack) block.getClass().getMethod("getPieSliceItem").invoke(block)).copy();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Cannot resolve the verified pie serving", failure);
        }
    }
}
