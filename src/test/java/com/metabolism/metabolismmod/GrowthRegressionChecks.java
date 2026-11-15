package com.metabolism.metabolismmod;

import com.metabolism.metabolismmod.food.FoodDatabaseRegressionChecks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/** Runs with the project's existing Minecraft classpath; no extra test dependency. */
public final class GrowthRegressionChecks {
    private static final ResourceLocation APPLE = ResourceLocation.withDefaultNamespace("apple");

    public static void main(String[] args) throws Exception {
        firstAndRepeatedFood();
        partialConsumptionAndIdentity();
        invalidDataDoesNotCommit();
        savedDataRoundTrip();
        FoodDatabaseRegressionChecks.run();
        System.out.println("All growth and food database regression checks passed.");
    }

    private static CompoundTag fresh() {
        CompoundTag data = new CompoundTag();
        data.putInt("health_data_version", 1);
        data.putBoolean("health_initialized", true);
        data.putDouble("initial_max_health", 6.0);
        data.putDouble("admin_health_adjustment", 4.0);
        data.putInt("consumption_data_version", 1);
        data.putDouble("total_growth_xp", 0.0);
        data.put("lifetime_consumption_counts", new CompoundTag());
        return data;
    }

    private static ConsumptionSettlement.Pending eat(CompoundTag data, ResourceLocation id, double xp, double portion) {
        return ConsumptionSettlement.prepare(data, id, xp, portion, 0.1, 2.0, 5.0, 300.0);
    }

    private static void firstAndRepeatedFood() {
        CompoundTag original = fresh();
        var first = eat(original, APPLE, 100.0, 1.0);
        close(original.getDouble("total_growth_xp"), 0.0, "preparation mutated live XP");
        check(original.getCompound("lifetime_consumption_counts").isEmpty(), "preparation mutated live counts");
        close(first.awardedXp(), 100.0, "first reward");
        close(first.completedHearts(), 0.0, "partial heart must not notify");
        var second = eat(first.data(), APPLE, 100.0, 1.0);
        close(second.awardedXp(), 50.0, "repeat multiplier uses the previous count");
        close(second.data().getDouble("total_growth_xp"), 150.0, "cumulative XP");
        check(second.lifetimeCount() == 2L, "exactly one count per consumption");
        close(second.completedHearts(), 1.0, "crossing 2 growth HP notifies once");
        close(second.data().getDouble("admin_health_adjustment"), 4.0, "admin adjustment preserved");
        var third = eat(second.data(), APPLE, 100.0, 1.0);
        close(third.completedHearts(), 0.0, "same completed heart must not notify twice");
        var several = eat(fresh(), APPLE, 3000.0, 1.0);
        check(several.completedHearts() > 1.0, "large award must report multiple hearts together");
    }

    private static void partialConsumptionAndIdentity() {
        ResourceLocation cake = ResourceLocation.withDefaultNamespace("cake");
        var first = eat(fresh(), cake, 70.0, 1.0 / 7.0);
        var second = eat(first.data(), cake, 70.0, 1.0 / 7.0);
        close(first.awardedXp(), 10.0, "cake fraction applied once");
        close(second.awardedXp(), 5.0, "cake lifetime count is per bite");
        var apple = eat(second.data(), APPLE, 10.0, 1.0);
        close(apple.awardedXp(), 10.0, "different food has its own lifetime history");
        check(apple.data().getCompound("lifetime_consumption_counts").getLong(cake.toString()) == 2L,
                "other food count preserved");
    }

    private static void invalidDataDoesNotCommit() {
        CompoundTag badType = fresh();
        badType.getCompound("lifetime_consumption_counts").putInt(APPLE.toString(), 3);
        rejectsUnchanged(badType, 10.0, 1.0);
        CompoundTag unsupported = fresh();
        unsupported.putInt("consumption_data_version", 2);
        rejectsUnchanged(unsupported, 10.0, 1.0);
        CompoundTag exhausted = fresh();
        exhausted.getCompound("lifetime_consumption_counts").putLong(APPLE.toString(), Long.MAX_VALUE);
        rejectsUnchanged(exhausted, 10.0, 1.0);
        CompoundTag tinyAward = fresh();
        tinyAward.putDouble("total_growth_xp", 1.0e100);
        rejectsUnchanged(tinyAward, 1.0, 1.0);
        rejectsUnchanged(fresh(), Double.NaN, 1.0);
        rejectsUnchanged(fresh(), 1.0, 0.0);
        rejectsUnchanged(fresh(), 1.0, 1.1);
    }

    private static void savedDataRoundTrip() throws Exception {
        var first = eat(fresh(), APPLE, 100.0, 1.0);
        CompoundTag entity = new CompoundTag();
        CompoundTag persistent = new CompoundTag();
        persistent.put(MetabolismMod.MODID, first.data());
        entity.put("NeoForgeData", persistent);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(entity, bytes);
        CompoundTag restored = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap())
                .getCompound("NeoForgeData").getCompound(MetabolismMod.MODID);
        var afterLogin = eat(restored, APPLE, 100.0, 1.0);
        close(afterLogin.awardedXp(), 50.0, "save/load must not reset the first-food bonus");
        close(afterLogin.completedHearts(), 1.0, "milestone continues from saved XP");
        CompoundTag cloned = restored.copy();
        cloned.getCompound("lifetime_consumption_counts").putLong(APPLE.toString(), 9L);
        check(restored.getCompound("lifetime_consumption_counts").getLong(APPLE.toString()) == 1L,
                "clone data must be independent");
    }

    private static void rejectsUnchanged(CompoundTag input, double xp, double portion) {
        CompoundTag snapshot = input.copy();
        try {
            eat(input, APPLE, xp, portion);
            throw new AssertionError("Invalid consumption was accepted");
        } catch (IllegalArgumentException | ArithmeticException expected) {
            check(input.equals(snapshot), "rejected consumption changed persisted data");
        }
    }

    private static void close(double actual, double expected, String message) {
        check(Math.abs(actual - expected) <= 1.0e-10, message + ": " + actual + " != " + expected);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
