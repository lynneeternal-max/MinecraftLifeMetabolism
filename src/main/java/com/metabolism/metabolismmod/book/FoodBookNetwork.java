package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Only page numbers travel upstream. All player values and previews are server-owned. */
public final class FoodBookNetwork {
    public static Consumer<CompoundTag> CLIENT_RECEIVER = ignored -> {};
    private static final Map<ServerPlayer, Integer> LAST_REQUEST = new WeakHashMap<>();
    private FoodBookNetwork() {}

    public record Request(int page) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::page, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Snapshot(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_book_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.COMPOUND_TAG, Snapshot::data, Snapshot::new);
        @Override public Type<Snapshot> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Request.CODEC, (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.page() < 0
                    || !player.getInventory().contains(stack -> stack.is( FoodBookItems.BOOK.get()))) return;
            Integer previous = LAST_REQUEST.get(player);
            if (previous != null && player.tickCount - previous < 2) return;
            LAST_REQUEST.put(player, player.tickCount);
            send(player, request.page(), false);
        });
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC,
                (snapshot, context) -> CLIENT_RECEIVER.accept(snapshot.data()));
    }

    public static void requestPage(int page) { PacketDistributor.sendToServer(new Request(page)); }
    public static void open(ServerPlayer player) { send(player, 0, true); }

    private static void send(ServerPlayer player, int page, boolean open) {
        CompoundTag data = FoodBookData.snapshot(player, page);
        data.putBoolean("open", open);
        PacketDistributor.sendToPlayer(player, new Snapshot(data));
    }
}
