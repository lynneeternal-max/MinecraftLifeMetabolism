package com.metabolism.metabolismmod.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Removes only the full-thirst gates; Thirst still owns all effects and bounds. */
@Pseudo
@Mixin(targets = "com.thirstwastaken2.data.ThirstManager", remap = false)
public abstract class ConsumptionThirstManagerMixin {
    @Inject(method = "canDrinkWater(Lnet/minecraft/world/entity/player/Player;)Z",
            at = @At("RETURN"), cancellable = true, remap = false)
    private static void mlmetabolism$allowFullThirst(Player player,
            CallbackInfoReturnable<Boolean> callback) {
        callback.setReturnValue(true);
    }

    @Inject(method = "canDrinkWater(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("RETURN"), cancellable = true, remap = false)
    private static void mlmetabolism$allowFullThirstContents(Player player, ItemStack stack,
            CallbackInfoReturnable<Boolean> callback) {
        callback.setReturnValue(true);
    }

    // The hand-water lookup has its own thirst < 20 test. All other checks
    // (crouching, empty hands, actual water, enabled system) remain intact.
    @ModifyConstant(method = "handDrinkingWater", constant = @Constant(intValue = 20), remap = false)
    private static int mlmetabolism$allowFullThirstHandWater(int original) {
        return Integer.MAX_VALUE;
    }

}
