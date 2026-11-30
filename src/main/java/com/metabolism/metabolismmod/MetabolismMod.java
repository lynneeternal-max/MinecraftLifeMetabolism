package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.food.FoodDatabase;
import net.minecraft.ChatFormatting;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;

import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.nbt.Tag;

import net.minecraft.commands.Commands;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.component.DataComponents;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import com.metabolism.metabolismmod.nutrition.DailyNutrition;
import com.metabolism.metabolismmod.nutrition.NutritionRuntime;
import net.minecraft.world.item.ItemStack;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

// The value here should match an entry in the META-INF/neoforge.mods.toml file
@Mod(MetabolismMod.MODID)
public class MetabolismMod {
    // Define mod id in a common place for everything to reference
    public static final String MODID = "mlmetabolism";
    // Directly reference a slf4j logger
    public static final Logger LOGGER = LogUtils.getLogger();

    //Custom scripts
    private final Set<UUID> loadedPlayerIds = new HashSet<>();
    private final java.util.Map<ServerPlayer, ItemStack> activeConsumptions = new java.util.WeakHashMap<>();
    private static final ResourceLocation HEALTH_MODIFIER_ID =
            ResourceLocation.fromNamespaceAndPath(MODID, "metabolism_health");
    private static final ResourceLocation GROWTH_MODIFIER_ID =
            ResourceLocation.fromNamespaceAndPath(MODID, "metabolism_growth");

    private enum LifetimeConsumptionIssueType {
        MISSING_TABLE,
        INVALID_TABLE_TYPE,
        INVALID_ITEM_ID,
        INVALID_COUNT_TYPE,
        NEGATIVE_COUNT
    }

    /** Stores diagnostic snapshots, not mutable references to the player's NBT. */
    private record LifetimeConsumptionIssue(String key, LifetimeConsumptionIssueType type,
                                            int actualTagType, String actualValue) {
    }

    // The constructor for the mod class is the first code that is run when your mod is loaded.
    // FML will recognize some parameter types like IEventBus or ModContainer and pass them in automatically.
    public MetabolismMod(IEventBus modEventBus, ModContainer modContainer) {
        com.metabolism.metabolismmod.book.FoodBookItems.register(modEventBus);
        modEventBus.addListener(EventPriority.LOWEST, this::onModifyDefaultComponents);

        // Register ourselves for server and other game events we are interested in.
        // Note that this is necessary if and only if we want *this* class (MetabolismMod) to respond directly to events.
        // Do not add this line if there are no @SubscribeEvent-annotated functions in this class, like onServerStarting() below.
        NeoForge.EVENT_BUS.register(this);

        // Register our mod's ModConfigSpec so that FML can create and load the config file for us
        modContainer.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
    }

    // You can use SubscribeEvent and let the Event Bus discover methods to call
    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        // Do something when the server starts
        loadedPlayerIds.clear();
        ServerConfig.beginSession();
        // Read once at world startup so worldRestart values remain stable throughout the session.
        LOGGER.info("Growth curve parameters: A={}, K={}", ServerConfig.getGrowthA(), ServerConfig.getGrowthK());
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        logDatabaseResult(FoodDatabase.onServerStarted(event.getServer()));
    }

    @SubscribeEvent
    public void onDatapackSync(OnDatapackSyncEvent event) {
        // The global sync follows server recipe replacement and tag binding. A joining
        // player must not trigger a world-wide rebuild.
        if (event.getPlayer() == null) {
            logDatabaseResult(FoodDatabase.reload(event.getPlayerList().getServer()));
        }
    }

    private static void logDatabaseResult(FoodDatabase.ReloadResult result) {
        LOGGER.info("Food database: success={}, resolved={}, provisional={}, unresolved={}",
                result.success(), result.resolved(), result.provisional(), result.unresolved());
        result.issues().stream().limit(20).forEach(issue -> LOGGER.warn("Food database: {}", issue));
    }

    @SubscribeEvent
    public void onPlayerDataLoaded(PlayerEvent.LoadFromFile event) {
        LOGGER.info("Player data loaded: {}", event.getEntity().getUUID());
        loadedPlayerIds.add(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        LOGGER.info("Player logged in: {}", event.getEntity().getUUID());
        MinecraftServer server = event.getEntity().getServer();
        if (server == null) {
            return;
        }
        boolean loadedThisLogin = loadedPlayerIds.remove(event.getEntity().getUUID());
        Path playerDirectory = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path playerFile = playerDirectory.resolve(event.getEntity().getUUID() + ".dat");
        Path backupFile = playerDirectory.resolve(event.getEntity().getUUID() + ".dat_old");

        PlayerIdentityStatus identityStatus;
        if(loadedThisLogin) {
            identityStatus = PlayerIdentityStatus.EXISTED;
        }
        else if(Files.notExists(playerFile) && Files.notExists(backupFile)) {
            identityStatus = PlayerIdentityStatus.NEW_CANDIDATE;
        }
        else {
            identityStatus = PlayerIdentityStatus.UNKNOWN;
        }

        CompoundTag playerTag = event.getEntity().getPersistentData();
        CompoundTag metabolismTag = playerTag.getCompound(MODID);
        boolean hasModKey = playerTag.contains(MODID);
        boolean hasModCompound = playerTag.contains(MODID, Tag.TAG_COMPOUND);
        boolean initialized = metabolismTag.getBoolean("health_initialized");

        // Logs
        LOGGER.info("Before initialization: player={}, hasModKey={}, hasModCompound={}, health_initialized={}"
                , event.getEntity().getUUID(), hasModKey, hasModCompound, initialized);

        if(identityStatus == PlayerIdentityStatus.NEW_CANDIDATE && !hasModKey) {
            double initialMaxHealth = ServerConfig.getInitialMaxHealth();
            if(!Double.isFinite(initialMaxHealth) || initialMaxHealth < 1.0 || initialMaxHealth > 1024.0){
                return;
            }
            CompoundTag newMetabolismTag = createNewMetabolismTag(initialMaxHealth);
            if (!applyManagedHealth(event.getEntity(), newMetabolismTag)) return;
            PlayerState.commit(event.getEntity(), newMetabolismTag);
            if (event.getEntity() instanceof ServerPlayer newPlayer) {
                com.metabolism.metabolismmod.book.FoodBookItems.giveStarterBook(newPlayer);
            }
        }

        metabolismTag = playerTag.getCompound(MODID);
        if(isValidHealthData(metabolismTag)){
            applyManagedHealth(event.getEntity(), metabolismTag);
        }
        if (playerTag.contains(MODID, Tag.TAG_COMPOUND)) {
            List<LifetimeConsumptionIssue> issues = validateLifetimeConsumptionTable(metabolismTag);
            handleLifetimeConsumptionIssues(event.getEntity().getUUID(), issues);
        }
    }

    @SubscribeEvent
    public void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) activeConsumptions.remove(player);
        loadedPlayerIds.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public void onServerStopped(net.neoforged.neoforge.event.server.ServerStoppedEvent event) {
        activeConsumptions.clear();
        loadedPlayerIds.clear();
    }

    @SubscribeEvent
    public void onPlayerClone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer original) activeConsumptions.remove(original);
        CompoundTag oldPlayerTag = event.getOriginal().getPersistentData();
        CompoundTag newPlayerTag = event.getEntity().getPersistentData();
        if(oldPlayerTag.contains(MODID, Tag.TAG_COMPOUND)) {
            CompoundTag oldMetabolismTag = oldPlayerTag.getCompound(MODID);
            PlayerState.commit(event.getEntity(), oldMetabolismTag.copy());
        }
    }

    @SubscribeEvent
    public void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        CompoundTag playerTag = event.getEntity().getPersistentData();
        CompoundTag metabolismTag = playerTag.getCompound(MODID);
        if(isValidHealthData(metabolismTag)){
            applyManagedHealth(event.getEntity(), metabolismTag);
        }
    }

    @SubscribeEvent
    public void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        CompoundTag metabolismTag = event.getEntity().getPersistentData().getCompound(MODID);
        if (isValidHealthData(metabolismTag)) {
            applyManagedHealth(event.getEntity(), metabolismTag);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onItemUseStarted(LivingEntityUseItemEvent.Start event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getDuration() <= 0) return;
        if (FoodDatabase.isIgnoredConsumable(player.server, BuiltInRegistries.ITEM.getKey(event.getItem().getItem()))
                || com.metabolism.metabolismmod.compat.ThirstCompatibility.isPlainWater(event.getItem())) {
            activeConsumptions.remove(player);
            return;
        }
        activeConsumptions.put(player, event.getItem().copy());
        if (ConsumptionAdapters.resolveFinishedItem(event.getItem(), player) == null) return;
        try {
            event.setDuration(TimeFatigue.duration(player,
                    com.metabolism.metabolismmod.compat.ThirstCompatibility.consumedContent(event.getItem()), event.getDuration()));
        } catch (IllegalArgumentException invalid) {
            LOGGER.warn("Time fatigue unavailable for {}: {}", player.getUUID(), invalid.getMessage());
        }
    }

    @SubscribeEvent
    public void onItemUseStopped(LivingEntityUseItemEvent.Stop event) {
        if (event.getEntity() instanceof ServerPlayer player) activeConsumptions.remove(player);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onItemUseFinished(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack started = activeConsumptions.remove(player);
        if (started == null || !ItemStack.isSameItemSameComponents(started, event.getItem())) return;
        var consumption = ConsumptionAdapters.resolveFinishedConsumption(event.getItem(), event.getResultStack(), player);
        if (consumption != null)
            settleItemConsumption(player, com.metabolism.metabolismmod.compat.ThirstCompatibility.consumedContent(event.getItem()),
                    consumption.itemId(), consumption.portion());
    }

    /** Called only after an adapter confirms one successful server-side consumption. */
    public static boolean settleConsumption(ServerPlayer player, ResourceLocation itemId, double portion) {
        return settleConsumption(player, itemId, portion, null, false);
    }

    /** Continuous item paths supply the actual content snapshot, not a cup or returned container. */
    public static boolean settleItemConsumption(ServerPlayer player, ItemStack consumed, ResourceLocation itemId, double portion) {
        return settleConsumption(player, itemId, portion, consumed, true);
    }

    public static boolean settleInstantConsumption(ServerPlayer player, ItemStack consumed, ResourceLocation itemId, double portion) {
        return settleConsumption(player, itemId, portion, consumed, false);
    }

    private static boolean settleConsumption(ServerPlayer player, ResourceLocation itemId, double portion, ItemStack consumed, boolean timed) {
        if (itemId == null || !player.server.isSameThread() || !ConsumptionAdapters.modeAllows(player)) {
            return false;
        }
        if (!ConsumptionAdapters.eligible(player, itemId, consumed != null
                && com.metabolism.metabolismmod.compat.ThirstCompatibility.isPlainWater(consumed))) return false;
        var profile = consumed == null ? FoodDatabase.find(player.server, itemId)
                : com.metabolism.metabolismmod.compat.AddedFoodCompatibility.growth(player.server, itemId, consumed);
        CompoundTag playerTag = player.getPersistentData();
        if (!playerTag.contains(MODID, Tag.TAG_COMPOUND)) {
            return false;
        }
        CompoundTag current = playerTag.getCompound(MODID);
        if (!isValidHealthData(current)) {
            return false;
        }
        ConsumptionSettlement.Pending pending;
        try {
            if (profile.isPresent()) pending = ConsumptionSettlement.prepare(current, itemId, profile.get().growthXp(), portion,
                    ServerConfig.getGrowthFloorRatio(), ServerConfig.getGrowthDecayScale(), ServerConfig.getGrowthA(), ServerConfig.getGrowthK());
            else {
                double oldBonus = calculateGrowthBonus(current);
                pending = new ConsumptionSettlement.Pending(current.copy(), 0, 0, oldBonus, oldBonus);
            }
            var consumedNutrition = consumed == null
                    ? FoodDatabase.findNutrition(player.server, itemId).map(entry -> entry.value()).orElse(null)
                    : com.metabolism.metabolismmod.compat.AddedFoodCompatibility.nutrition(player.server, itemId, consumed).orElse(null);
            pending.data().put("daily_nutrition", DailyNutrition.consume(current.getCompound("daily_nutrition"),
                    consumedNutrition, portion,
                    NutritionRuntime.clock(player), ServerConfig.nutritionRules()));
            if (timed && consumed != null && !TimeFatigue.exempt(consumed))
                pending.data().put("food_history", TimeFatigue.append(current, itemId, ServerConfig.historyCapacity()));
            com.metabolism.metabolismmod.book.FoodBookDiscovery.record(current, pending.data(), itemId);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            LOGGER.warn("Consumption rejected for {} / {}: {}", player.getUUID(), itemId, exception.getMessage());
            return false;
        }
        if (!isValidHealthData(pending.data()) || !applyManagedHealth(player, pending.data(), pending.newBonus())) {
            return false;
        }
        // One replacement commits XP and lifetime counts together. No retained references
        // to the old consumption table are written after this point.
        PlayerState.commit(player, pending.data());
        LOGGER.debug("Consumption settled: player={}, item={}, xp={}, count={}",
                player.getUUID(), itemId, pending.awardedXp(), pending.lifetimeCount());
        if (pending.completedHearts() > 0.0) {
            if (ServerConfig.growthNotifications()) {
                player.displayClientMessage(Component.translatable("message.mlmetabolism.growth_heart")
                        .withStyle(ChatFormatting.DARK_GREEN), true);
            }
            if (ServerConfig.growthSound()) {
                player.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6F, 1.1F);
            }
        }
        return true;
    }

    @SubscribeEvent
    public void onNutritionTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 20 == 0)
            NutritionRuntime.tick(player);
    }

    private void onModifyDefaultComponents(ModifyDefaultComponentsEvent event) {
        for (Item item : BuiltInRegistries.ITEM) {
            FoodProperties food = item.components().get(DataComponents.FOOD);
            if (food == null || food.canAlwaysEat()) {
                continue;
            }

            FoodProperties updatedFood = new FoodProperties(
                    food.nutrition(),
                    food.saturation(),
                    true,
                    food.eatSeconds(),
                    food.usingConvertsTo(),
                    food.effects());
            event.modify(item, builder -> builder.set(DataComponents.FOOD, updatedFood));
        }
    }

    @SubscribeEvent
    public void onRegisterEvent(RegisterCommandsEvent event) {
        var root = Commands.literal("mlmetabolism");
        root.then(Commands.literal("nutrition").executes(context -> {
            try {
                context.getSource().sendSuccess(() -> NutritionRuntime.describe(context.getSource().getPlayer()), false);
                return 1;
            } catch (IllegalArgumentException | ArithmeticException | NullPointerException invalid) {
                context.getSource().sendFailure(Component.translatable("message.mlmetabolism.nutrition_invalid"));
                return 0;
            }
        }).requires(source -> source.getEntity() instanceof ServerPlayer));
        root.then(Commands.literal("reload").requires(source -> source.hasPermission(2)).executes(context -> {
            var result = FoodDatabase.reload(context.getSource().getServer());
            logDatabaseResult(result);
            if (!result.success()) {
                context.getSource().sendFailure(Component.literal("Food database rebuild failed; previous snapshot retained. "
                        + String.join("; ", result.issues().stream().limit(3).toList())));
                return 0;
            }
            context.getSource().sendSuccess(() -> Component.literal("Food database rebuilt: "
                    + result.resolved() + " resolved, " + result.provisional() + " provisional, "
                    + result.unresolved() + " unresolved. Player growth was preserved."), false);
            return 1;
        }));
        event.getDispatcher().register(root);
    }

    private CompoundTag createNewMetabolismTag(double initialMaxHealth) {
        CompoundTag newMetabolismTag = new CompoundTag();
        newMetabolismTag.putInt("health_data_version", 1);
        newMetabolismTag.putDouble("initial_max_health", initialMaxHealth);
        newMetabolismTag.putBoolean("health_initialized", true);
        newMetabolismTag.putDouble("admin_health_adjustment", 0.0);

        newMetabolismTag.putDouble("total_growth_xp", 0.0);
        newMetabolismTag.putInt("consumption_data_version", 1);
        newMetabolismTag.put("lifetime_consumption_counts", new CompoundTag());
        newMetabolismTag.put("food_history", new ListTag());
        newMetabolismTag.put("daily_nutrition", DailyNutrition.initial());

        return newMetabolismTag;
    }

    private static double calculateBaseHealth(CompoundTag metabolismTag) {
        return metabolismTag.getDouble("initial_max_health") + metabolismTag.getDouble("admin_health_adjustment");
    }

    private static double calculateGrowthBonus(CompoundTag metabolismTag) {
        return GrowthCurve.calculateAppliedBonus(metabolismTag.getDouble("total_growth_xp"),
                ServerConfig.getGrowthA(), ServerConfig.getGrowthK());
    }

    private static double calculateManagedHealth(CompoundTag metabolismTag) {
        return calculateBaseHealth(metabolismTag) + calculateGrowthBonus(metabolismTag);
    }

    private static boolean applyManagedHealth(Player player, CompoundTag metabolismTag) {
        return applyManagedHealth(player, metabolismTag, calculateGrowthBonus(metabolismTag));
    }

    private static boolean applyManagedHealth(Player player, CompoundTag metabolismTag, double growthBonus) {
        AttributeInstance maxHealth = player.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth == null) {
            LOGGER.error("{}: Max health attribute is null!", MODID);
            return false;
        }
        double baseHealth = calculateBaseHealth(metabolismTag);
        AttributeModifier healthModifier = new AttributeModifier(
                HEALTH_MODIFIER_ID,
                baseHealth - 20.0,
                AttributeModifier.Operation.ADD_VALUE
        );
        AttributeModifier growthModifier = new AttributeModifier(
                GROWTH_MODIFIER_ID,
                growthBonus,
                AttributeModifier.Operation.ADD_VALUE
        );
        // Sub-heart XP gains must not rewrite unchanged attributes. Missing modifiers
        // still get restored after login/respawn using the same whole-heart calculation.
        if (!healthModifier.equals(maxHealth.getModifier(HEALTH_MODIFIER_ID))) {
            maxHealth.addOrUpdateTransientModifier(healthModifier);
        }
        if (!growthModifier.equals(maxHealth.getModifier(GROWTH_MODIFIER_ID))) {
            maxHealth.addOrUpdateTransientModifier(growthModifier);
        }

        boolean isCurrentHealthHigher = (player.getHealth() > player.getMaxHealth());
        if(isCurrentHealthHigher) {
            player.setHealth(player.getMaxHealth());
        }
        return true;
    }

    private static boolean isValidHealthData(CompoundTag metabolismTag) {
        if(!metabolismTag.contains("health_data_version", Tag.TAG_INT) ||
            !metabolismTag.contains("initial_max_health", Tag.TAG_DOUBLE) ||
            !metabolismTag.contains("health_initialized", Tag.TAG_BYTE) ||
            !metabolismTag.contains("admin_health_adjustment", Tag.TAG_DOUBLE) ||
            !metabolismTag.contains("total_growth_xp", Tag.TAG_DOUBLE)) {
            return false;
        }
        double initialHealth = metabolismTag.getDouble("initial_max_health");
        if(!isValidBaseHealthNumber(initialHealth)) {
            LOGGER.warn("Invalid initial health: {}", initialHealth);
            return false;
        }
        double adminAdjustment = metabolismTag.getDouble("admin_health_adjustment");
        if (!Double.isFinite(adminAdjustment)) {
            LOGGER.warn("Invalid admin health adjustment: {}", adminAdjustment);
            return false;
        }
        if (!isValidBaseHealthNumber(calculateBaseHealth(metabolismTag))) {
            return false;
        }
        double managedHealth;
        try {
            managedHealth = calculateManagedHealth(metabolismTag);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            LOGGER.warn("Invalid growth data: {}", exception.getMessage());
            return false;
        }
        if (!Double.isFinite(managedHealth) || managedHealth < 1.0) {
            LOGGER.warn("Invalid managed health: {}", managedHealth);
            return false;
        }
        return (metabolismTag.getInt("health_data_version") == 1 &&
                metabolismTag.getBoolean("health_initialized"));
    }

    private static boolean isValidBaseHealthNumber(double value)
    {
        return (Double.isFinite(value) && value >= 1.0 && value <= 1024.0);
    }

    /** Collects all detectable issues without logging or changing the saved data. */
    private static List<LifetimeConsumptionIssue> validateLifetimeConsumptionTable(CompoundTag metabolismTag) {
        List<LifetimeConsumptionIssue> issues = new ArrayList<>();
        if (!metabolismTag.contains("lifetime_consumption_counts")) {
            issues.add(new LifetimeConsumptionIssue("lifetime_consumption_counts",
                    LifetimeConsumptionIssueType.MISSING_TABLE, Tag.TAG_END, "<missing>"));
            return List.copyOf(issues);
        }
        if (!metabolismTag.contains("lifetime_consumption_counts", Tag.TAG_COMPOUND)) {
            issues.add(new LifetimeConsumptionIssue("lifetime_consumption_counts",
                    LifetimeConsumptionIssueType.INVALID_TABLE_TYPE,
                    metabolismTag.getTagType("lifetime_consumption_counts"),
                    String.valueOf(metabolismTag.get("lifetime_consumption_counts"))));
            return List.copyOf(issues);
        }
        CompoundTag consumptionTag = metabolismTag.getCompound("lifetime_consumption_counts");
        for (String itemIdText : consumptionTag.getAllKeys()) {
            ResourceLocation itemId = ResourceLocation.tryParse(itemIdText);
            if (itemId == null || itemId.getPath().isEmpty() || !itemId.toString().equals(itemIdText)) {
                issues.add(new LifetimeConsumptionIssue(itemIdText, LifetimeConsumptionIssueType.INVALID_ITEM_ID,
                        consumptionTag.getTagType(itemIdText), String.valueOf(consumptionTag.get(itemIdText))));
            }
            if (!consumptionTag.contains(itemIdText, Tag.TAG_LONG)) {
                issues.add(new LifetimeConsumptionIssue(itemIdText, LifetimeConsumptionIssueType.INVALID_COUNT_TYPE,
                        consumptionTag.getTagType(itemIdText), String.valueOf(consumptionTag.get(itemIdText))));
                continue;
            }
            long count = consumptionTag.getLong(itemIdText);
            if (!isValidLifetimeConsumptionCount(count)) {
                issues.add(new LifetimeConsumptionIssue(itemIdText, LifetimeConsumptionIssueType.NEGATIVE_COUNT,
                        Tag.TAG_LONG, Long.toString(count)));
            }
        }
        return List.copyOf(issues);
    }

    /** Reports issues with player context. Repair or migration requires a separate policy. */
    private static void handleLifetimeConsumptionIssues(UUID playerId, List<LifetimeConsumptionIssue> issues) {
        for (LifetimeConsumptionIssue issue : issues) {
            switch (issue.type()) {
                case MISSING_TABLE -> LOGGER.warn("Player {}: {} is missing. Existing data has been preserved.",
                        playerId, issue.key());
                case INVALID_TABLE_TYPE -> LOGGER.warn("Player {}: {} must be a Compound tag; found NBT type {}, value {}. Existing data has been preserved.",
                        playerId, issue.key(), issue.actualTagType(), issue.actualValue());
                case INVALID_ITEM_ID -> LOGGER.warn("Player {}: invalid lifetime consumption item ID '{}'; expected namespace:path. Saved value {} has been preserved.",
                        playerId, issue.key(), issue.actualValue());
                case INVALID_COUNT_TYPE -> LOGGER.warn("Player {}: lifetime consumption count for '{}' must be a Long tag; found NBT type {}, value {}. Existing data has been preserved.",
                        playerId, issue.key(), issue.actualTagType(), issue.actualValue());
                case NEGATIVE_COUNT -> LOGGER.warn("Player {}: lifetime consumption count for '{}' is negative: {}. Existing data has been preserved.",
                        playerId, issue.key(), issue.actualValue());
            }
        }
    }

    /** Validates a count value, independently of NBT lookup or first-consumption handling. */
    private static boolean isValidLifetimeConsumptionCount(long count) {
        return count >= 0L;
    }
}
