package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.MetabolismMod;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Preview requests carry a stack, never player progress or proposed rewards. No gameplay mutation. */
public final class FoodTooltipNetwork {
    public static Consumer<Snapshot> CLIENT_RECEIVER = ignored -> {};
    private static final Map<ServerPlayer, Integer> LAST_REQUEST = new WeakHashMap<>();
    private FoodTooltipNetwork() {}

    public record Request(int requestId, ItemStack stack) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_tooltip_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::requestId, ItemStack.STREAM_CODEC, Request::stack, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Snapshot(int requestId, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, "food_tooltip_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Snapshot::requestId, ByteBufCodecs.COMPOUND_TAG, Snapshot::data, Snapshot::new);
        @Override public Type<Snapshot> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Request.CODEC, (request, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || request.stack().isEmpty()) return;
            Integer last = LAST_REQUEST.get(player);
            if (last != null && player.tickCount - last < 3) return;
            LAST_REQUEST.put(player, player.tickCount);
            // Recipe viewers can preview foods outside the inventory; only the caller's counts are used.
            PacketDistributor.sendToPlayer(player, new Snapshot(request.requestId(),
                    FoodTooltipData.preview(player, request.stack().copyWithCount(1))));
        });
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (snapshot, context) -> CLIENT_RECEIVER.accept(snapshot));
    }

    /** Refuse oversized/custom unencodable stacks rather than disconnecting while rendering a tooltip. */
    public static boolean request(int requestId, ItemStack stack, RegistryAccess registries) {
        if (stack.isEmpty()) return false;
        Request request = new Request(requestId, stack.copyWithCount(1));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            Request.CODEC.encode(buffer, request);
            if (buffer.readableBytes() > 24 * 1024) return false;
        } catch (RuntimeException invalid) {
            return false;
        } finally {
            buffer.release();
        }
        PacketDistributor.sendToServer(request);
        return true;
    }
}
