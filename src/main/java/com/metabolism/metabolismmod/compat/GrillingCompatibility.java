package com.metabolism.metabolismmod.compat;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.LivingEntity;

/** Grilling 1.1.1: animation bites commit one whole skewer; plates select one skewer. */
public final class GrillingCompatibility {
    private GrillingCompatibility() {}
    public static boolean plate(ItemStack stack) {
        return ConsumptionAdapters.hasType(stack.getItem(), "cn.breezeth.kaleidoscope_grilling.skewer.SkewerPlateItem");
    }
    public static boolean nativeSettlement(ItemStack stack) {
        return plate(stack) || ConsumptionAdapters.hasType(stack.getItem(), "cn.breezeth.kaleidoscope_grilling.skewer.SkewerItem");
    }
    public static ItemStack selected(ItemStack stack, LivingEntity eater) {
        if (!plate(stack)) return stack;
        try {
            var method = stack.getItem().getClass().getDeclaredMethod("highestNutrition", ItemStack.class, LivingEntity.class);
            method.setAccessible(true);
            return (ItemStack)method.invoke(null, stack, eater);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot select Grilling plate serving", failure);
        }
    }
}
