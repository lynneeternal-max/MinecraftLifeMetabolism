package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Bakery 2.1.11: only consumeBite owns a meal; cutting and candles never do. */
@Pseudo
@Mixin(targets = "net.satisfy.bakery.core.block.PieBlock", remap = false)
public abstract class ConsumptionBakeryPieMixin {
    @Shadow(remap = false)
    public abstract ItemStack getPieSliceItem();

    @Shadow(remap = false)
    private static int pieces(BlockGetter level, BlockPos pos, BlockState state) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    private Vec3 removeQuarter(Level level, BlockPos pos, BlockState state, BlockHitResult hit) {
        throw new AssertionError();
    }

    @ModifyArg(method = "consumeBite", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0,
            remap = false)
    private boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Redirect(method = "consumeBite", at = @At(value = "INVOKE", target =
            "Lnet/satisfy/bakery/core/block/PieBlock;removeQuarter(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/phys/Vec3;"), remap = false)
    private Vec3 mlmetabolism$consumeQuarter(@Coerce Object owner, Level level, BlockPos pos,
            BlockState state, BlockHitResult hit, Level methodLevel, BlockPos methodPos,
            BlockState methodState, Player player, BlockHitResult methodHit) {
        int before = pieces(level, pos, level.getBlockState(pos));
        Vec3 result = removeQuarter(level, pos, state, hit);
        BlockState afterState = level.getBlockState(pos);
        int after = afterState.is(state.getBlock()) ? pieces(level, pos, afterState) : 0;
        if (result != null && (after & before) == after
                && Integer.bitCount(before) - Integer.bitCount(after) == 1
                && player instanceof ServerPlayer serverPlayer) {
            ItemStack slice = getPieSliceItem();
            if (!slice.isEmpty()) {
                MetabolismMod.settleConsumption(serverPlayer,
                        BuiltInRegistries.ITEM.getKey(slice.getItem()), 1.0);
            }
        }
        return result;
    }
}
