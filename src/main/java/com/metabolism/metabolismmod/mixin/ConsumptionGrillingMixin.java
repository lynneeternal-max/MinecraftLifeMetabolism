package com.metabolism.metabolismmod.mixin;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets="cn.breezeth.kaleidoscope_grilling.skewer.SkewerItem", remap=false)
public abstract class ConsumptionGrillingMixin {
    @Redirect(method="finishFoodAndEffect", at=@At(value="INVOKE",
            target="Lnet/minecraft/world/entity/LivingEntity;eat(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"), remap=false)
    private ItemStack mlmetabolism$commit(LivingEntity eater, Level level, ItemStack stack) {
        ItemStack before = stack.copyWithCount(1);
        ItemStack result = eater.eat(level, stack);
        if (eater instanceof ServerPlayer player)
            MetabolismMod.settleItemConsumption(player, before, BuiltInRegistries.ITEM.getKey(before.getItem()), 1);
        return result;
    }
}
