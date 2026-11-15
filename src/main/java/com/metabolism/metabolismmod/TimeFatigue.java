package com.metabolism.metabolismmod;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;

import java.util.ArrayList;
import java.util.List;

/** The ordered successful-use history affects duration only, never growth or nutrition. */
public final class TimeFatigue {
    private TimeFatigue() {}

    public static List<String> history(CompoundTag data) {
        if (!(data.get("food_history") instanceof ListTag list)
                || (!list.isEmpty() && list.getElementType() != Tag.TAG_STRING))
            throw new IllegalArgumentException("Missing or invalid food_history; no migration performed");
        List<String> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            String id = list.getString(i);
            ResourceLocation parsed = ResourceLocation.tryParse(id);
            if (parsed == null || !parsed.toString().equals(id))
                throw new IllegalArgumentException("Invalid food_history ID: " + id);
            result.add(id);
        }
        return List.copyOf(result);
    }

    public static ListTag append(CompoundTag data, ResourceLocation id, int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("History capacity must be positive");
        List<String> values = new ArrayList<>(history(data));
        values.add(id.toString());
        ListTag result = new ListTag();
        values.subList(Math.max(0, values.size() - capacity), values.size())
                .forEach(value -> result.add(StringTag.valueOf(value)));
        return result;
    }

    public static int duration(int original, long repetitions, List<? extends Number> multipliers) {
        if (original <= 0 || repetitions < 0 || multipliers.isEmpty())
            throw new IllegalArgumentException("Invalid duration, repetition count or multiplier table");
        // The last configured multiplier also covers larger configured capacities.
        double multiplier = multiplier(repetitions, multipliers);
        double result = Math.ceil(original * multiplier);
        if (!Double.isFinite(multiplier) || multiplier < 1 || !Double.isFinite(result) || result > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Time fatigue duration cannot be represented");
        return (int) result;
    }

    public static double multiplier(long repetitions, List<? extends Number> multipliers) {
        if (repetitions < 0 || multipliers.isEmpty()) throw new IllegalArgumentException("Invalid fatigue inputs");
        double result = multipliers.get((int)Math.min(repetitions, multipliers.size() - 1L)).doubleValue();
        if (!Double.isFinite(result) || result < 1) throw new IllegalArgumentException("Invalid fatigue multiplier");
        return result;
    }

    public static int duration(ServerPlayer player, ItemStack consumed, int original) {
        if (original <= 0 || exempt(consumed) || player.isSpectator()
                || (player.isCreative() && !ServerConfig.countCreativeConsumption())) return original;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(consumed.getItem());
        long repetitions = PlayerState.get(player).repetitions(id.toString());
        return duration(original, repetitions, ServerConfig.timeMultipliers());
    }

    /** Syntax: namespace:item or namespace:item[potion=namespace:potion]. */
    public static boolean validRule(Object input) {
        if (!(input instanceof String rule)) return false;
        if (rule.equals("@plain_water")) return true;
        int bracket = rule.indexOf('[');
        if (bracket < 0) return ResourceLocation.tryParse(rule) != null;
        return rule.endsWith("]") && ResourceLocation.tryParse(rule.substring(0, bracket)) != null
                && rule.substring(bracket).startsWith("[potion=")
                && ResourceLocation.tryParse(rule.substring(bracket + 8, rule.length() - 1)) != null;
    }

    public static boolean matches(ItemStack stack, String rule) {
        if (stack.isEmpty() || !validRule(rule)) return false;
        if (rule.equals("@plain_water"))
            return com.metabolism.metabolismmod.compat.ThirstCompatibility.isPlainWater(stack);
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        int bracket = rule.indexOf('[');
        if (bracket < 0) return id.equals(ResourceLocation.parse(rule).toString());
        if (!id.equals(ResourceLocation.parse(rule.substring(0, bracket)).toString())) return false;
        ResourceLocation potionId = ResourceLocation.parse(rule.substring(bracket + 8, rule.length() - 1));
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        return contents != null && contents.customEffects().isEmpty()
                && contents.potion().flatMap(holder -> holder.unwrapKey())
                .map(key -> key.location().equals(potionId)).orElse(false);
    }

    public static boolean exempt(ItemStack consumed) {
        return ServerConfig.timeFatigueBlacklist().stream().anyMatch(rule -> matches(consumed, rule));
    }
}
