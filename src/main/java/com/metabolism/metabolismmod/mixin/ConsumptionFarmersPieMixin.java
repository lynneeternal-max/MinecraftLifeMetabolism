package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Optional Farmer's Delight 1.3.4 integration, with no compile-time FD dependency. */
@Pseudo
@Mixin(targets = "vectorwing.farmersdelight.common.block.PieBlock", remap = false)
public abstract class ConsumptionFarmersPieMixin {
    @Shadow(remap = false)
    public abstract ItemStack getPieSliceItem();

    @Shadow(remap = false)
    public abstract int getMaxBites();

    @Shadow(remap = false)
    public static IntegerProperty BITES;

    @ModifyArg(method = "consumeBite", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0,
            remap = false)
    private boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Redirect(method = "consumeBite", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"), remap = false)
    private boolean mlmetabolism$settleEatenBite(Level level, BlockPos pos, BlockState next, int flags,
            Level methodLevel, BlockPos methodPos, BlockState source, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.setBlock(pos, next, flags);
        if (changed && before == source && next.is(source.getBlock())
                && next.getValue(BITES) == source.getValue(BITES) + 1 && level.getBlockState(pos) == next) {
            mlmetabolism$settleSlice(player);
        }
        return changed;
    }

    @Redirect(method = "consumeBite", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"), remap = false)
    private boolean mlmetabolism$settleLastBite(Level level, BlockPos pos, boolean moving,
            Level methodLevel, BlockPos methodPos, BlockState source, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.removeBlock(pos, moving);
        if (changed && before == source && source.getValue(BITES) == getMaxBites() - 1
                && !level.getBlockState(pos).is(source.getBlock())) {
            mlmetabolism$settleSlice(player);
        }
        return changed;
    }

    private void mlmetabolism$settleSlice(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        // The verified PieBlock uses this slice for hunger/effects. Knife cutting
        // and feast serving use different methods and never reach this hook.
        ItemStack slice = getPieSliceItem();
        if (!slice.isEmpty()) {
            MetabolismMod.settleConsumption(serverPlayer,
                    BuiltInRegistries.ITEM.getKey(slice.getItem()), 1.0);
        }
    }
}
