package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/** CakeBlock.eat is also called by candle cakes; hook that shared consumption once. */
@Mixin(CakeBlock.class)
public abstract class ConsumptionCakeMixin {
    @ModifyArg(method = "eat", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0)
    private static boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Redirect(method = "eat", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/LevelAccessor;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private static boolean mlmetabolism$settleEatenBite(LevelAccessor level, BlockPos pos,
            BlockState next, int flags, LevelAccessor methodLevel, BlockPos methodPos,
            BlockState source, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean sourceMatches = before == source
                || before.getBlock() instanceof CandleCakeBlock && source.getValue(CakeBlock.BITES) == 0;
        boolean changed = level.setBlock(pos, next, flags);
        if (changed && sourceMatches && next.getValue(CakeBlock.BITES) == source.getValue(CakeBlock.BITES) + 1
                && level.getBlockState(pos) == next
                && player instanceof ServerPlayer serverPlayer) {
            MetabolismMod.settleConsumption(serverPlayer,
                    ResourceLocation.withDefaultNamespace("cake"), 1.0 / 7.0);
        }
        return changed;
    }

    @Redirect(method = "eat", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/LevelAccessor;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private static boolean mlmetabolism$settleLastBite(LevelAccessor level, BlockPos pos, boolean moving,
            LevelAccessor methodLevel, BlockPos methodPos, BlockState source, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.removeBlock(pos, moving);
        if (changed && before == source && source.getValue(CakeBlock.BITES) == 6
                && !level.getBlockState(pos).is(source.getBlock())
                && player instanceof ServerPlayer serverPlayer) {
            MetabolismMod.settleConsumption(serverPlayer,
                    ResourceLocation.withDefaultNamespace("cake"), 1.0 / 7.0);
        }
        return changed;
    }
}
