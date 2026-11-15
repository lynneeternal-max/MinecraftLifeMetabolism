package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.ConsumptionAnimation;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ItemInHandRenderer.class)
public abstract class ConsumptionHandAnimationMixin {
    @Redirect(method = "applyEatTransform", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getUseDuration(Lnet/minecraft/world/entity/LivingEntity;)I"))
    private int mlmetabolism$animationDuration(ItemStack stack, LivingEntity entity) {
        return ConsumptionAnimation.duration(stack, entity);
    }
}
