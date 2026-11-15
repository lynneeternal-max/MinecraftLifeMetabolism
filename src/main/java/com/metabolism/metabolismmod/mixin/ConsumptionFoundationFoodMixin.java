package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Foundation 1.0.9 has two different maxBites conventions; preserve each one. */
@Pseudo
@Mixin(targets = {"net.satisfy.foundation.food.FoodBlock",
        "net.satisfy.foundation.food.IngredientEffectFoodBlock"}, remap = false)
public abstract class ConsumptionFoundationFoodMixin {
    @Shadow(remap = false) @Final private int maxBites;
    @Shadow(remap = false) public static IntegerProperty BITES;

    // FoodBlock already permits full hunger; only IngredientEffectFoodBlock has this call.
    @ModifyArg(method = "tryEat", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;canEat(Z)Z"), index = 0,
            require = 0, remap = false)
    private boolean mlmetabolism$allowFullHunger(boolean original) {
        return true;
    }

    @Unique
    private int mlmetabolism$capacity() {
        // FoodBlock removes at bites == maxBites - 1; IngredientEffect removes at == maxBites.
        return maxBites + (ConsumptionAdapters.hasType(this,
                "net.satisfy.foundation.food.IngredientEffectFoodBlock") ? 1 : 0);
    }

    @Unique
    private void mlmetabolism$settle(Player player) {
        int capacity = mlmetabolism$capacity();
        if (capacity > 0 && player instanceof ServerPlayer serverPlayer) {
            MetabolismMod.settleConsumption(serverPlayer,
                    BuiltInRegistries.ITEM.getKey(((Block) (Object) this).asItem()), 1.0 / capacity);
        }
    }

    @Redirect(method = "tryEat", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/LevelAccessor;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"), remap = false)
    private boolean mlmetabolism$consumePart(LevelAccessor level, BlockPos pos, BlockState next, int flags,
            LevelAccessor methodLevel, BlockPos methodPos, BlockState original, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.setBlock(pos, next, flags);
        if (changed && before == original && next.is(before.getBlock())
                && next.getValue(BITES) == before.getValue(BITES) + 1
                && level.getBlockState(pos) == next) {
            mlmetabolism$settle(player);
        }
        return changed;
    }

    @Redirect(method = "tryEat", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/LevelAccessor;destroyBlock(Lnet/minecraft/core/BlockPos;Z)Z"), remap = false)
    private boolean mlmetabolism$consumeLastPart(LevelAccessor level, BlockPos pos, boolean drop,
            LevelAccessor methodLevel, BlockPos methodPos, BlockState original, Player player) {
        BlockState before = level.getBlockState(pos);
        boolean changed = level.destroyBlock(pos, drop);
        if (changed && before == original && before.getValue(BITES) == mlmetabolism$capacity() - 1
                && !level.getBlockState(pos).is(before.getBlock())) {
            mlmetabolism$settle(player);
        }
        return changed;
    }
}
