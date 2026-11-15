package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Undergarden Delight 2.0.2: all twelve generated procedures have the same two branches.
 * setBlock ordinal 0 cuts a physical slice; ordinal 1 actually feeds the player.
 * Each family has exactly four states, all mapped to its registered slice item. */
@Pseudo
@Mixin(targets = {
        "net.mcreator.undergardendelight.procedures.BlisterberryPieOnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.BlisterberryPie1OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.BlisterberryPie2OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.BlisterberryPie3OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.DroopfruitPieOnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.DroopfruitPie1OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.DroopfruitPie2OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.DroopfruitPie3OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.GloomgourdPieOnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.GloomgourdPie1OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.GloomgourdPie2OnBlockRightClickedProcedure",
        "net.mcreator.undergardendelight.procedures.GloomgourdPie3OnBlockRightClickedProcedure"
}, remap = false)
public abstract class ConsumptionUndergardenPieMixin {
    @ModifyConstant(method = "execute", constant = @Constant(intValue = 20), remap = false)
    private static int mlmetabolism$allowFullHunger(int original) {
        return Integer.MAX_VALUE;
    }

    @Redirect(method = "execute", at = @At(value = "INVOKE", ordinal = 1, target =
            "Lnet/minecraft/world/level/LevelAccessor;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"), remap = false)
    private static boolean mlmetabolism$consumeSlice(LevelAccessor level, BlockPos pos, BlockState next, int flags,
            LevelAccessor methodLevel, double x, double y, double z, Entity entity) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.setBlock(pos, next, flags);
        if (changed && level.getBlockState(pos) == next && entity instanceof ServerPlayer player) {
            ResourceLocation slice = mlmetabolism$sliceForTransition(before, next);
            if (slice != null && BuiltInRegistries.ITEM.containsKey(slice)) {
                MetabolismMod.settleConsumption(player, slice, 1.0);
            }
        }
        return changed;
    }

    @Unique
    private static ResourceLocation mlmetabolism$sliceForTransition(BlockState before, BlockState after) {
        ResourceLocation previousId = BuiltInRegistries.BLOCK.getKey(before.getBlock());
        ResourceLocation nextId = BuiltInRegistries.BLOCK.getKey(after.getBlock());
        // These exact IDs were verified against ModBlocks, ModItems and the cutting branches.
        for (String family : new String[]{"blisterberry", "droopfruit", "gloomgourd"}) {
            for (int stage = 0; stage < 4; stage++) {
                String path = family + "_pie" + (stage == 0 ? "" : "_" + stage);
                if (!previousId.equals(ResourceLocation.fromNamespaceAndPath("undergardendelight", path))) continue;
                ResourceLocation expected = stage == 3 ? ResourceLocation.withDefaultNamespace("air")
                        : ResourceLocation.fromNamespaceAndPath("undergardendelight", family + "_pie_" + (stage + 1));
                return expected.equals(nextId)
                        ? ResourceLocation.fromNamespaceAndPath("undergardendelight", family + "_pie_slice") : null;
            }
        }
        return null;
    }

    @Redirect(method = "execute", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/food/FoodData;setFoodLevel(I)V"), remap = false)
    private static void mlmetabolism$boundHunger(FoodData data, int value) {
        data.setFoodLevel(Math.min(20, value));
    }

    @Redirect(method = "execute", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/food/FoodData;setSaturation(F)V"), remap = false)
    private static void mlmetabolism$boundSaturation(FoodData data, float value) {
        data.setSaturation(Math.min(data.getFoodLevel(), value));
    }
}
