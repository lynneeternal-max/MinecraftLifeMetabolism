package com.metabolism.metabolismmod;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** The active use's actual duration, separate from the item's default duration. */
public interface ConsumptionAnimation {
    int mlmetabolism$useDuration();

    static int duration(ItemStack stack, LivingEntity entity) {
        int duration = ((ConsumptionAnimation) entity).mlmetabolism$useDuration();
        return duration > 0 && entity.isUsingItem() && ItemStack.isSameItemSameComponents(stack, entity.getUseItem())
                ? duration : stack.getUseDuration(entity);
    }
}
