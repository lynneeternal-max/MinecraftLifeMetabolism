package com.metabolism.metabolismmod.book.client;

import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.book.FoodInfoNetwork;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/** Kept behind the client-only subscriber so a dedicated server never loads Screen or Minecraft. */
@EventBusSubscriber(modid = MetabolismMod.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class FoodBookClient {
    private FoodBookClient() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        FoodInfoNetwork.PAGE_RECEIVER = FoodBookScreen::receive;
        FoodInfoNetwork.STACK_RECEIVER = FoodAdvancedTooltip::receive;
        FoodInfoNetwork.CLIENT_INVALIDATED = () -> { FoodAdvancedTooltip.invalidate(); FoodBookScreen.invalidate(); };
    }
}
