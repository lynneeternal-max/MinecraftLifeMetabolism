package com.metabolism.metabolismmod.compat;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.food.FoodDatabase;
import com.metabolism.metabolismmod.food.FoodProfile;
import com.metabolism.metabolismmod.nutrition.Nutrition;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import java.util.Optional;

/** Verified FID/Argo 2026.11.14-15 item contents and whole-dish units. */
public final class AddedFoodCompatibility {
    private AddedFoodCompatibility() {}
    public static int servings(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem item)) return 0;
        Object block = item.getBlock();
        if (ConsumptionAdapters.hasType(block,"com.flavor_immersed_daily.block.block.food.MultiStageInteractiveBlock")) return 2;
        if (ConsumptionAdapters.hasType(block,"com.flavor_immersed_daily.block.block.food.CookedWholeSheepBlock")) return 9;
        for (Class<?> type = block.getClass(); type != null; type = type.getSuperclass()) {
            if (!java.util.Set.of("com.flavor_immersed_daily_argo.block.MultiStageFoodBlock",
                    "com.flavor_immersed_daily_argo.block.EntityFoodDishBlock").contains(type.getName())) continue;
            try {
                if (type.getSimpleName().equals("MultiStageFoodBlock")) {
                    var harvest = type.getDeclaredField("harvestItem"); harvest.setAccessible(true);
                    if (harvest.get(block) != null) return 0; // Taking an item is not eating it.
                }
                var field = type.getDeclaredField("lastStage"); field.setAccessible(true);
                return Math.addExact(field.getInt(block),1);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot inspect Argo dish capacity",e); }
        }
        return 0;
    }
    public static boolean hasFilling(ItemStack stack) {
        return ConsumptionAdapters.hasType(stack.getItem(),"com.flavor_immersed_daily.item.FillingFoodItem");
    }
    public static ItemStack filling(ItemStack stack) {
        if (!hasFilling(stack)) return ItemStack.EMPTY;
        String name = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("filling");
        ResourceLocation id = ResourceLocation.tryParse(name);
        if (id == null) return ItemStack.EMPTY;
        ItemStack filling = BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
        return filling.has(DataComponents.FOOD) ? filling : ItemStack.EMPTY;
    }
    public static Optional<FoodProfile> growth(MinecraftServer server, ResourceLocation id, ItemStack stack) {
        var base = FoodDatabase.find(server,id);
        ItemStack filling = filling(stack);
        if (filling.isEmpty()) return base;
        if (FoodDatabase.isIgnoredConsumable(server, BuiltInRegistries.ITEM.getKey(filling.getItem()))) return base;
        var extra = FoodDatabase.find(server,BuiltInRegistries.ITEM.getKey(filling.getItem()));
        if (base.isEmpty() || extra.isEmpty()) return Optional.empty();
        var p = base.get();
        return Optional.of(new FoodProfile(p.score(),p.weight(),p.growthXp()+extra.get().growthXp(),
                p.source()+";actual_filling="+BuiltInRegistries.ITEM.getKey(filling.getItem()),
                p.status().equals("resolved") && extra.get().status().equals("resolved") ? "resolved" : "provisional",
                p.recipeId(),p.multiplier(),p.dependencies(),p.issues(),p.automaticCandidate()));
    }
    public static Optional<Nutrition> nutrition(MinecraftServer server, ResourceLocation id, ItemStack stack) {
        var base = FoodDatabase.findNutrition(server,id).map(e->e.value());
        ItemStack filling = filling(stack);
        if (filling.isEmpty()) return base;
        var extra = FoodDatabase.findNutrition(server,BuiltInRegistries.ITEM.getKey(filling.getItem())).map(e->e.value());
        return base.isPresent() && extra.isPresent() ? Optional.of(base.get().plus(extra.get())) : Optional.empty();
    }
}
