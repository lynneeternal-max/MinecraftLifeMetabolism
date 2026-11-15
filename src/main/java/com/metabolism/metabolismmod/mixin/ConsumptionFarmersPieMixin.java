package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional Farmer's Delight 1.3.4 integration, with no compile-time FD dependency. */
@Pseudo
@Mixin(targets = "vectorwing.farmersdelight.common.block.PieBlock", remap = false)
public abstract class ConsumptionFarmersPieMixin {
    @Shadow(remap = false)
    public abstract ItemStack getPieSliceItem();

    @ModifyArg(method = "consumeBite", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0,
            remap = false)
    private boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Inject(method = "consumeBite", at = @At("RETURN"), remap = false)
    private void mlmetabolism$settleEatenBite(Level level, BlockPos pos, BlockState state,
            Player player, CallbackInfoReturnable<InteractionResult> callback) {
        if (callback.getReturnValue() != InteractionResult.SUCCESS
                || !(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        // The verified PieBlock uses this slice for hunger/effects. Knife cutting
        // and feast serving use different methods and never reach this hook.
        ItemStack slice = getPieSliceItem();
        if (!slice.isEmpty()) {
            MetabolismMod.settleConsumption(serverPlayer,
                    BuiltInRegistries.ITEM.getKey(slice.getItem()), 1.0);
        }
    }
}
