package com.metabolism.metabolismmod.mixin;

import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "net.satisfy.candlelight.core.block.entity.TableSetBlockEntity", remap = false)
public interface CandlelightTableAccessor {
    @Invoker(value = "getDrink", remap = false)
    ItemStack mlmetabolism$getDrink(boolean wineGlass);
}
