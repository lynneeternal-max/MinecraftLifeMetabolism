package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** CakeBlock.eat is also called by candle cakes; hook that shared consumption once. */
@Mixin(CakeBlock.class)
public abstract class ConsumptionCakeMixin {
    @ModifyArg(method = "eat", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0)
    private static boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Inject(method = "eat", at = @At("RETURN"))
    private static void mlmetabolism$settleEatenBite(LevelAccessor level, BlockPos pos,
            BlockState state, Player player, CallbackInfoReturnable<InteractionResult> callback) {
        if (callback.getReturnValue() == InteractionResult.SUCCESS
                && player instanceof ServerPlayer serverPlayer) {
            MetabolismMod.settleConsumption(serverPlayer,
                    ResourceLocation.withDefaultNamespace("cake"), 1.0 / 7.0);
        }
    }
}
