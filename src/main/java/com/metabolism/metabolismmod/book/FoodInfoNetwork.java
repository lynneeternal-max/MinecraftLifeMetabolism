package com.metabolism.metabolismmod.book;

import com.metabolism.metabolismmod.*;
import com.metabolism.metabolismmod.food.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.util.*;
import java.util.function.Consumer;

/** Shared protocol/version envelope, with independent page/stack validation and rate limits. */
@EventBusSubscriber(modid = MetabolismMod.MODID)
public final class FoodInfoNetwork {
    public static final int PAGE = 0, STACK = 1;
    public static Consumer<CompoundTag> PAGE_RECEIVER = ignored -> {};
    public static Consumer<Snapshot> STACK_RECEIVER = ignored -> {};
    public static Runnable CLIENT_INVALIDATED = () -> {};
    private static final Map<ServerPlayer, Integer> PAGE_REQUESTS = new WeakHashMap<>(), STACK_REQUESTS = new WeakHashMap<>();
    private static final Set<ServerPlayer> DIRTY = Collections.newSetFromMap(new WeakHashMap<>());
    private static Version clientVersion = Version.EMPTY;
    private static int pageSequence, pendingPage;
    private FoodInfoNetwork() {}
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(MetabolismMod.MODID, name));
    }
    public record Version(String session, long player, String database, long tags) {
        static final Version EMPTY = new Version("", 0, "", 0);
        static final StreamCodec<RegistryFriendlyByteBuf, Version> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Version::session, ByteBufCodecs.VAR_LONG, Version::player,
                ByteBufCodecs.STRING_UTF8, Version::database, ByteBufCodecs.VAR_LONG, Version::tags, Version::new);
    }
    public record PageRequest(int requestId, Version version, int page) implements CustomPacketPayload {
        public static final Type<PageRequest> TYPE = FoodInfoNetwork.type("food_page_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, PageRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, PageRequest::requestId, Version.CODEC, PageRequest::version,
                ByteBufCodecs.VAR_INT, PageRequest::page, PageRequest::new);
        @Override public Type<PageRequest> type() { return TYPE; }
    }
    public record StackRequest(int requestId, Version version, ItemStack stack) implements CustomPacketPayload {
        public static final Type<StackRequest> TYPE = FoodInfoNetwork.type("food_stack_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, StackRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, StackRequest::requestId, Version.CODEC, StackRequest::version,
                ItemStack.STREAM_CODEC, StackRequest::stack, StackRequest::new);
        @Override public Type<StackRequest> type() { return TYPE; }
    }
    public record Snapshot(int query, int requestId, Version version, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = FoodInfoNetwork.type("food_info_snapshot");
        public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Snapshot::query, ByteBufCodecs.VAR_INT, Snapshot::requestId,
                Version.CODEC, Snapshot::version, ByteBufCodecs.COMPOUND_TAG, Snapshot::data, Snapshot::new);
        @Override public Type<Snapshot> type() { return TYPE; }
    }
    public record Invalidated(Version version) implements CustomPacketPayload {
        public static final Type<Invalidated> TYPE = FoodInfoNetwork.type("food_info_invalidated");
        public static final StreamCodec<RegistryFriendlyByteBuf, Invalidated> CODEC = StreamCodec.composite(
                Version.CODEC, Invalidated::version, Invalidated::new);
        @Override public Type<Invalidated> type() { return TYPE; }
    }

    private static Version version(ServerPlayer p) {
        PlayerState s = PlayerState.get(p);
        return new Version(s.session(), s.versions().revision(), FoodDatabase.version(p.server), FoodBookCatalog.tagVersion());
    }
    private static boolean accepts(ServerPlayer p, Version requested) {
        if (requested.session().length() > 64 || requested.database().length() > 64) return false;
        Version current = version(p);
        if (requested.session().isEmpty() || current.equals(requested)) return true;
        PacketDistributor.sendToPlayer(p, new Invalidated(current)); return false;
    }
    private static boolean rate(Map<ServerPlayer, Integer> limits, ServerPlayer p, int ticks) {
        Integer last = limits.get(p);
        if (last != null && p.tickCount - last < ticks) return false;
        limits.put(p, p.tickCount); return true;
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        // Version 3 also requires the synchronized consumption-animation entity data layout.
        var registrar = event.registrar("3");
        registrar.playToServer(PageRequest.TYPE, PageRequest.CODEC, (request, context) -> {
            if (!(context.player() instanceof ServerPlayer p) || request.requestId() <= 0 || request.page() < 0
                    || request.page() > 100000 || !p.getInventory().contains(stack -> stack.is(FoodBookItems.BOOK.get()))
                    || !rate(PAGE_REQUESTS, p, 2) || !accepts(p, request.version())) return;
            sendPage(p, request.page(), request.requestId(), false);
        });
        registrar.playToServer(StackRequest.TYPE, StackRequest.CODEC, (request, context) -> {
            if (!(context.player() instanceof ServerPlayer p) || request.requestId() <= 0 || request.stack().isEmpty()
                    || !rate(STACK_REQUESTS, p, 3) || !bounded(request, p.registryAccess()) || !accepts(p, request.version())) return;
            CompoundTag data = FoodInfoService.preview(p, request.stack().copyWithCount(1)).encode();
            PacketDistributor.sendToPlayer(p, new Snapshot(STACK, request.requestId(), version(p), data));
        });
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (response, context) -> {
            if (!clientVersion.session().isEmpty() && !clientVersion.equals(response.version())) return;
            if (response.query() == PAGE) {
                if (!response.data().getBoolean("open") && response.requestId() != pendingPage) return;
                pendingPage = 0; clientVersion = response.version(); PAGE_RECEIVER.accept(response.data());
            } else if (response.query() == STACK) {
                clientVersion = response.version(); STACK_RECEIVER.accept(response);
            }
        });
        registrar.playToClient(Invalidated.TYPE, Invalidated.CODEC, (notice, context) -> {
            if (clientVersion.equals(notice.version())) return;
            clientVersion = notice.version(); pendingPage = 0; CLIENT_INVALIDATED.run();
        });
    }
    public static void requestPage(int page) {
        if (++pageSequence <= 0) pageSequence = 1;
        pendingPage = pageSequence;
        PacketDistributor.sendToServer(new PageRequest(pendingPage, clientVersion, page));
    }
    public static void closePage() { pendingPage = 0; }
    public static void resetClient() { clientVersion = Version.EMPTY; pendingPage = 0; }
    public static void open(ServerPlayer p) { sendPage(p, 0, 0, true); }
    private static void sendPage(ServerPlayer p, int page, int requestId, boolean open) {
        CompoundTag data = FoodInfoService.page(p, page); data.putBoolean("open", open);
        Version current = version(p);
        // The version announcement precedes even an unsolicited item-use open.
        PacketDistributor.sendToPlayer(p, new Invalidated(current));
        PacketDistributor.sendToPlayer(p, new Snapshot(PAGE, requestId, current, data));
    }
    private static boolean bounded(StackRequest request, RegistryAccess registries) {
        if (request.version().session().length() > 64 || request.version().database().length() > 64) return false;
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try { StackRequest.CODEC.encode(buffer, request); return buffer.readableBytes() <= 24 * 1024; }
        catch (RuntimeException invalid) { return false; }
        finally { buffer.release(); }
    }
    public static boolean request(int requestId, ItemStack stack, RegistryAccess registries) {
        if (stack.isEmpty()) return false;
        StackRequest request = new StackRequest(requestId, clientVersion, stack.copyWithCount(1));
        if (!bounded(request, registries)) return false;
        PacketDistributor.sendToServer(request); return true;
    }
    public static void invalidate(ServerPlayer p) { DIRTY.add(p); }
    public static void invalidateAll(MinecraftServer server) { DIRTY.addAll(server.getPlayerList().getPlayers()); }
    public static void clear(ServerPlayer p) { PAGE_REQUESTS.remove(p); STACK_REQUESTS.remove(p); DIRTY.remove(p); }
    public static void clearAll() { PAGE_REQUESTS.clear(); STACK_REQUESTS.clear(); DIRTY.clear(); }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) invalidate(p);
    }
    @SubscribeEvent public static void flush(ServerTickEvent.Post e) {
        // Lightweight context checks also catch mode/dimension changes without waiting for a UI query.
        for (ServerPlayer p : e.getServer().getPlayerList().getPlayers()) if (p.tickCount % 20 == 0) PlayerState.get(p);
        List<ServerPlayer> pending = List.copyOf(DIRTY);
        DIRTY.clear();
        for (ServerPlayer p : pending) PacketDistributor.sendToPlayer(p, new Invalidated(version(p)));
    }
}
