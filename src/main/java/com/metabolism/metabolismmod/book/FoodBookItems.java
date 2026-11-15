package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class FoodBookItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MetabolismMod.MODID);
    public static final DeferredItem<FoodBookItem> BOOK = ITEMS.register("food_book",
            () -> new FoodBookItem(new Item.Properties().stacksTo(1)));

    private FoodBookItems() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        bus.addListener(FoodInfoNetwork::register);
        bus.addListener((net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) event.accept(BOOK);
        });
    }

    /** Called only inside the existing, verified NEW_CANDIDATE initialization branch. */
    public static void giveStarterBook(ServerPlayer player) {
        CompoundTag data = player.getPersistentData().getCompound(MetabolismMod.MODID);
        if (!data.getBoolean("health_initialized") || data.getBoolean("food_book_received")) return;
        ItemStack book = new ItemStack(BOOK.get());
        if (!player.getInventory().add(book)) {
            // Another starter-kit mod may already have filled the inventory.
            var dropped = player.drop(book, false);
            if (dropped == null) return;
            dropped.setTarget(player.getUUID());
            dropped.setNoPickUpDelay();
        }
        CompoundTag candidate = data.copy();
        candidate.putBoolean("food_book_received", true);
        com.metabolism.metabolismmod.PlayerState.commit(player, candidate);
    }
}
