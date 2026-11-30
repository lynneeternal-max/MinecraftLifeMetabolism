package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

/** Argo 2026.11.15: stages 0..lastStage are edible; harvest-only branches never call eat. */
@Pseudo
@Mixin(targets = {"com.flavor_immersed_daily_argo.block.MultiStageFoodBlock",
        "com.flavor_immersed_daily_argo.block.EntityFoodDishBlock"}, remap = false)
public abstract class ConsumptionArgoDishMixin {
    @Shadow(remap = false) @Final private int lastStage;

    @Redirect(method = "useWithoutItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/food/FoodData;eat(IF)V"), remap = false)
    private void mlmetabolism$eat(FoodData food, int hunger, float saturation,
            BlockState original, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        food.eat(hunger, saturation);
        // Native code updates/removes the stage before eating. A rejected update is not consumption.
        if (lastStage >= 0 && level.getBlockState(pos) != original && player instanceof ServerPlayer server)
            MetabolismMod.settleConsumption(server,
                    BuiltInRegistries.ITEM.getKey(((Block)(Object)this).asItem()), 1.0 / (lastStage + 1));
    }
}
