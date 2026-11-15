package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.TimeFatigue;
import com.metabolism.metabolismmod.compat.ThirstCompatibility;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Candlelight 2.1.15 completes during onUseTick, without a normal Finish event. */
@Pseudo
@Mixin(targets = "net.satisfy.candlelight.core.item.WineGlassItem", remap = false)
public abstract class ConsumptionCandlelightGlassMixin {
    @Shadow(remap = false)
    private static BlockPos tablePos(ItemStack stack) {
        throw new AssertionError();
    }

    @Inject(method = "getUseDuration", at = @At("RETURN"), cancellable = true, remap = false)
    private void mlmetabolism$allowLongConfiguredDuration(ItemStack glass, LivingEntity entity,
                                                         CallbackInfoReturnable<Integer> callback) {
        if (callback.getReturnValue() == 72000 && entity instanceof ServerPlayer player
                && player.level().getBlockEntity(tablePos(glass)) instanceof CandlelightTableAccessor table) {
            ItemStack drink = table.mlmetabolism$getDrink(true);
            if (!drink.isEmpty()) {
                // Keep the borrowed-glass sentinel for normal settings, but do not
                // finish the tool before an unusually large configured drink time.
                callback.setReturnValue(Math.max(72000, mlmetabolism$duration(player, drink, 40)));
            }
        }
    }

    private static int mlmetabolism$duration(ServerPlayer player, ItemStack drink, int original) {
        try {
            return TimeFatigue.duration(player, ThirstCompatibility.consumedContent(drink), original);
        } catch (IllegalArgumentException invalidPlayerHistory) {
            // Settlement independently rejects invalid state. Keep third-party
            // consumption functional without changing or clearing persisted data.
            return original;
        }
    }

    @ModifyConstant(method = "onUseTick", constant = @Constant(intValue = 40), remap = false)
    private int mlmetabolism$actualDrinkDuration(int original, Level level, LivingEntity entity,
                                                ItemStack glass, int ticksRemaining) {
        if (entity instanceof ServerPlayer player
                && level.getBlockEntity(tablePos(glass)) instanceof CandlelightTableAccessor table) {
            ItemStack drink = table.mlmetabolism$getDrink(true);
            if (!drink.isEmpty()) {
                return mlmetabolism$duration(player, drink, original);
            }
        }
        return original;
    }

    @Redirect(method = "drinkFromTable", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/item/Item;finishUsingItem(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"), remap = false)
    private static ItemStack mlmetabolism$finishActualDrink(Item item, ItemStack stack,
                                                           Level level, LivingEntity entity) {
        ItemStack before = stack.copy();
        ItemStack result = item.finishUsingItem(stack, level, entity);
        if (entity instanceof ServerPlayer player) {
            var consumption = ConsumptionAdapters.resolveFinishedConsumption(before, result, player);
            if (consumption != null) {
                // This direct Item call bypasses Thirst's ItemStack wrapper. Bridge only
                // here, after content loss; normal Finish must never call this twice.
                ThirstCompatibility.drinkDirect(player, before);
                MetabolismMod.settleItemConsumption(player, ThirstCompatibility.consumedContent(before),
                        consumption.itemId(), consumption.portion());
            }
        }
        return result;
    }
}
