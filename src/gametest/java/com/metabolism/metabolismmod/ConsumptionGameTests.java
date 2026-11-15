package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.food.FoodDatabase;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Integration tests run only by the dedicated GameTest source set/server. */
@GameTestHolder(MetabolismMod.MODID)
@PrefixGameTestTemplate(false)
public final class ConsumptionGameTests {
    private static final ResourceLocation APPLE = ResourceLocation.withDefaultNamespace("apple");
    private static final ResourceLocation CAKE = ResourceLocation.withDefaultNamespace("cake");
    private static final double EPSILON = 0.00001;

    @GameTest(template = "empty", batch = "mlmetabolism_consumption")
    public static void finishedFoodSettlesOnceAndInterruptedUseDoesNot(GameTestHelper helper) {
        try (Session session = Session.open(helper)) {
            RecordingPlayer player = session.player;
            double baseXp = baseXp(helper, APPLE);
            finishApple(helper, player);
            helper.assertTrue(count(player, APPLE) == 1L, "One actual Finish must record one apple");
            near(helper, xp(player), baseXp, "First apple XP");

            finishApple(helper, player);
            helper.assertTrue(count(player, APPLE) == 2L, "Second actual Finish must record exactly two apples");
            near(helper, xp(player), baseXp * (1.0 + multiplier(1L)), "Second apple uses saved lifetime count");

            CompoundTag beforeInterruptedUse = data(player).copy();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
            player.getMainHandItem().use(player.serverLevel(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem(), "Real apple use should begin at full hunger");
            player.releaseUsingItem();
            helper.assertTrue(data(player).equals(beforeInterruptedUse), "Releasing before Finish must not settle");
            helper.assertTrue(ConsumptionAdapters.resolveFinishedItem(ItemStack.EMPTY, player) == null,
                    "An empty stack is not a food consumption");
            helper.assertTrue(ConsumptionAdapters.resolveFinishedItem(new ItemStack(Items.STICK), player) == null,
                    "A non-food stack is not a food consumption");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "mlmetabolism_consumption")
    public static void fullHungerCakeAndCandleCakeUseTheActualMixin(GameTestHelper helper) {
        try (Session session = Session.open(helper)) {
            RecordingPlayer player = session.player;
            BlockPos cakePos = new BlockPos(2, 1, 2);
            helper.setBlock(cakePos.below(), Blocks.STONE);
            helper.setBlock(cakePos, Blocks.CAKE);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            double expectedXp = 0.0;
            double wholeCakeXp = baseXp(helper, CAKE);
            for (int bite = 0; bite < 7; bite++) {
                player.getFoodData().setFoodLevel(20);
                helper.useBlock(cakePos, player);
                expectedXp += wholeCakeXp / 7.0 * multiplier(bite);
                helper.assertTrue(count(player, CAKE) == bite + 1L, "Cake must settle once per actual bite");
                near(helper, xp(player), expectedXp, "Cake portions and lifetime decay");
                if (bite < 6) helper.assertBlockProperty(cakePos, CakeBlock.BITES, bite + 1);
            }
            helper.assertBlockPresent(Blocks.AIR, cakePos);

            helper.setBlock(cakePos, Blocks.CAKE);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CANDLE));
            helper.useBlock(cakePos, player);
            helper.assertTrue(helper.getBlockState(cakePos).getBlock() instanceof CandleCakeBlock,
                    "The interaction must actually attach the candle");
            helper.assertTrue(count(player, CAKE) == 7L, "Attaching a candle is not eating");
            near(helper, xp(player), expectedXp, "Candle attachment grants no XP");

            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.getFoodData().setFoodLevel(20);
            helper.useBlock(cakePos, player);
            helper.assertBlockProperty(cakePos, CakeBlock.BITES, 1);
            helper.assertTrue(count(player, CAKE) == 8L, "Candle cake must share the cake path without a second award");
            near(helper, xp(player), expectedXp + wholeCakeXp / 7.0 * multiplier(7L), "Candle cake portion");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "mlmetabolism_consumption")
    public static void deathCloneAndDiskRelogPreserveGrowth(GameTestHelper helper) {
        GameProfile profile;
        CompoundTag expected;
        float expectedMaximum;
        try (Session session = Session.open(helper)) {
            finishApple(helper, session.player);
            finishApple(helper, session.player);
            profile = session.player.getGameProfile();
            expected = data(session.player).copy();
            expectedMaximum = session.player.getMaxHealth();

            // This invokes ServerPlayer.restoreFrom, NeoForge Clone, and Respawn.
            ServerPlayer respawned = session.server.getPlayerList().respawn(
                    session.player, false, Entity.RemovalReason.KILLED);
            // The normal ClientCommand handler assigns the returned entity too.
            respawned.connection.player = respawned;
            helper.assertTrue(data(respawned).equals(expected), "Death clone must preserve the entire mod tag");
            near(helper, respawned.getMaxHealth(), expectedMaximum, "Respawn must restore transient growth attributes");
        } // PlayerList.remove saves the actual player .dat before the next login.

        try (Session relogged = Session.open(helper, profile)) {
            helper.assertTrue(data(relogged.player).equals(expected), "Actual .dat save/load must retain XP and counts");
            near(helper, relogged.player.getMaxHealth(), expectedMaximum, "Login must restore transient growth attributes");
            helper.assertTrue(relogged.player.growthMessages == 0, "Login must not replay a growth notification");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "mlmetabolism_consumption")
    public static void milestoneDoesNotHealOrOverwriteExternalModifiersAndFailureIsAtomic(GameTestHelper helper) {
        try (Session session = Session.open(helper)) {
            RecordingPlayer player = session.player;
            double baseXp = baseXp(helper, APPLE);
            double firstHeartXp = ServerConfig.getGrowthK() * Math.expm1(2.0 / ServerConfig.getGrowthA());
            double setupXp = firstHeartXp - baseXp / 4.0;
            helper.assertTrue(setupXp > 0.0, "Test config must permit positioning just below the first heart");
            helper.assertTrue(MetabolismMod.addGrowthXp(player, setupXp), "Prepare a player just below one growth heart");

            ResourceLocation externalId = ResourceLocation.fromNamespaceAndPath("gametest", "external_health");
            var maximum = player.getAttribute(Attributes.MAX_HEALTH);
            helper.assertTrue(maximum != null, "Player must have MAX_HEALTH");
            maximum.addOrUpdateTransientModifier(new AttributeModifier(externalId, 4.0, AttributeModifier.Operation.ADD_VALUE));
            player.setHealth(2.0F);
            finishApple(helper, player);
            near(helper, player.getHealth(), 2.0, "Growing maximum health must not heal current health");
            helper.assertTrue(maximum.getModifier(externalId) != null, "Other mods' modifier must remain");
            near(helper, maximum.getModifier(externalId).amount(), 4.0, "Other mods' modifier amount must remain");
            int expectedMessages = ServerConfig.growthNotifications() ? 1 : 0;
            helper.assertTrue(player.growthMessages == expectedMessages, "Crossing a whole heart sends exactly one configured notification");

            data(player).getCompound("lifetime_consumption_counts").putLong(APPLE.toString(), Long.MAX_VALUE);
            CompoundTag rejectedData = data(player).copy();
            float maximumBeforeFailure = player.getMaxHealth();
            helper.assertFalse(MetabolismMod.settleConsumption(player, APPLE, 1.0), "An exhausted lifetime count must reject settlement");
            helper.assertTrue(data(player).equals(rejectedData), "Rejected settlement must not partially commit XP/counts");
            near(helper, player.getMaxHealth(), maximumBeforeFailure, "Rejected settlement must not change attributes");
            helper.assertTrue(player.growthMessages == expectedMessages, "Rejected settlement must not notify");
        }
        helper.succeed();
    }

    private static void finishApple(GameTestHelper helper, RecordingPlayer player) {
        player.getFoodData().setFoodLevel(20);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
        player.getMainHandItem().use(player.serverLevel(), player, InteractionHand.MAIN_HAND);
        helper.assertTrue(player.isUsingItem(), "Full-hunger apple use must actually start");
        // Runs the real item finish and EventHooks.onItemUseFinish, without waiting 32 ticks.
        player.finishUse();
        helper.assertTrue(player.getMainHandItem().isEmpty(), "The actual apple must be consumed");
    }

    private static double baseXp(GameTestHelper helper, ResourceLocation id) {
        var profile = FoodDatabase.find(helper.getLevel().getServer(), id);
        helper.assertTrue(profile.isPresent(), "Startup must publish a food profile for " + id);
        return profile.orElseThrow().growthXp();
    }

    private static CompoundTag data(ServerPlayer player) {
        return player.getPersistentData().getCompound(MetabolismMod.MODID);
    }

    private static double xp(ServerPlayer player) { return data(player).getDouble("total_growth_xp"); }
    private static long count(ServerPlayer player, ResourceLocation id) {
        return data(player).getCompound("lifetime_consumption_counts").getLong(id.toString());
    }
    private static double multiplier(long previous) {
        return GrowthCurve.calculateMultiplier(previous, ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale());
    }
    private static void near(GameTestHelper helper, double actual, double expected, String message) {
        helper.assertTrue(Double.isFinite(actual) && Math.abs(actual - expected) <= EPSILON * Math.max(1.0, Math.abs(expected)),
                message + ": expected " + expected + ", got " + actual);
    }

    private static final class RecordingPlayer extends ServerPlayer {
        private int growthMessages;

        private RecordingPlayer(MinecraftServer server, ServerLevel level, CommonListenerCookie cookie) {
            super(server, level, cookie.gameProfile(), cookie.clientInformation());
        }

        private void finishUse() { completeUsingItem(); }

        @Override
        public void displayClientMessage(Component message, boolean actionBar) {
            if (actionBar && message.getContents() instanceof TranslatableContents translated
                    && translated.getKey().equals("message.mlmetabolism.growth_heart")) growthMessages++;
            super.displayClientMessage(message, actionBar);
        }
    }

    /** Matches the vanilla helper's network setup, but keeps real Survival behavior. */
    private static final class Session implements AutoCloseable {
        private final MinecraftServer server;
        private final RecordingPlayer player;
        private final EmbeddedChannel channel;

        private Session(MinecraftServer server, RecordingPlayer player, EmbeddedChannel channel) {
            this.server = server;
            this.player = player;
            this.channel = channel;
        }

        private static Session open(GameTestHelper helper) {
            UUID id = UUID.randomUUID();
            return open(helper, new GameProfile(id, "mlm_" + id.toString().substring(0, 8)));
        }

        private static Session open(GameTestHelper helper, GameProfile profile) {
            MinecraftServer server = helper.getLevel().getServer();
            CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
            RecordingPlayer player = new RecordingPlayer(server, helper.getLevel(), cookie);
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            EmbeddedChannel channel = new EmbeddedChannel(connection);
            server.getPlayerList().placeNewPlayer(connection, player, cookie);
            player.setGameMode(GameType.SURVIVAL);
            Session session = new Session(server, player, channel);
            if (player.isCreative() || player.isSpectator() || !data(player).getBoolean("health_initialized")) {
                session.close();
                throw new IllegalStateException("Real login must initialize a Survival test player");
            }
            return session;
        }

        @Override
        public void close() {
            // Respawn replaces the entity, so look up the current instance by UUID.
            ServerPlayer current = server.getPlayerList().getPlayer(player.getUUID());
            if (current != null) server.getPlayerList().remove(current);
            channel.finishAndReleaseAll();
        }
    }
}
