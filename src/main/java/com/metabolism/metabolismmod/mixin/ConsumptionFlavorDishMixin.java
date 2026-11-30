package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** FID 2026.11.14: two edible stages then cleanup; whole sheep has nine then cleanup. */
@Pseudo
@Mixin(targets = {"com.flavor_immersed_daily.block.block.food.MultiStageInteractiveBlock",
        "com.flavor_immersed_daily.block.block.food.CookedWholeSheepBlock"}, remap = false)
public abstract class ConsumptionFlavorDishMixin {
    @Unique private final ThreadLocal<Boolean> mlmetabolism$changed = ThreadLocal.withInitial(() -> false);
    @Inject(method = "useWithoutItem", at = @At("HEAD"), remap = false)
    private void mlmetabolism$begin(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit, CallbackInfoReturnable<InteractionResult> ci) {
        mlmetabolism$changed.set(false);
    }
    @Redirect(method = "useWithoutItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"), remap = false)
    private boolean mlmetabolism$change(Level level, BlockPos pos, BlockState next, int flags) {
        BlockState before = level.getBlockState(pos);
        boolean result = level.setBlock(pos,next,flags);
        mlmetabolism$changed.set(result && before != next && level.getBlockState(pos) == next);
        return result;
    }
    @Redirect(method = "useWithoutItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/entity/player/Player;eat(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"), remap = false)
    private ItemStack mlmetabolism$eat(Player player, Level level, ItemStack portion) {
        ItemStack before = portion.copy();
        ItemStack result = player.eat(level, portion);
        if (mlmetabolism$changed.get() && player instanceof ServerPlayer server) {
            int capacity = ConsumptionAdapters.hasType(this,
                    "com.flavor_immersed_daily.block.block.food.CookedWholeSheepBlock") ? 9 : 2;
            MetabolismMod.settleInstantConsumption(server, before,
                    BuiltInRegistries.ITEM.getKey(before.getItem()), 1.0 / capacity);
        }
        return result;
    }
}
