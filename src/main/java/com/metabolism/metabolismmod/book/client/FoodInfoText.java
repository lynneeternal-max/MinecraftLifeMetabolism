package com.metabolism.metabolismmod.book.client;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Locale;

/** Formats only server-authored values; ordinary item tooltips never call this helper. */
public final class FoodInfoText {
    private FoodInfoText() {}

    public static void loading(List<Component> lines) {
        lines.add(text("loading").withStyle(ChatFormatting.DARK_GRAY));
    }

    public static void unavailable(List<Component> lines) {
        lines.add(text("unavailable").withStyle(ChatFormatting.DARK_GRAY));
    }

    /** Inventory preview: the next serving only. Historical and diagnostic details belong in the book. */
    public static void appendSummary(List<Component> lines, CompoundTag data) {
        if (!ready(lines, data)) return;
        if (data.getBoolean("growth_known")) {
            lines.add(text("next_growth", number(data.getDouble("next_xp"))).withStyle(ChatFormatting.GREEN));
        } else {
            lines.add(text("growth_unknown").withStyle(ChatFormatting.GOLD));
        }
        if (!data.getBoolean("eligible")) lines.add(text("mode_ineligible_short").withStyle(ChatFormatting.GOLD));
        if (data.contains("nutrition", Tag.TAG_COMPOUND)) {
            CompoundTag nutrition = data.getCompound("nutrition");
            lines.add(text("macros_short", number(nutrition.getDouble("carbohydrates_g")),
                    number(nutrition.getDouble("protein_g")), number(nutrition.getDouble("fat_g")))
                    .withStyle(ChatFormatting.GRAY));
            lines.add(text("vitamins_energy_short", number(nutrition.getDouble("vitamins")),
                    number(data.getDouble("nutrition_kcal") + nutrition.getDouble("other_kcal")))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            lines.add(text("nutrition_unknown").withStyle(ChatFormatting.GOLD));
        }
    }

    private static boolean ready(List<Component> lines, CompoundTag data) {
        if (!data.getBoolean("applicable")) return false;
        if (!data.getBoolean("valid")) {
            lines.add(text("invalid").withStyle(ChatFormatting.RED));
            return false;
        }
        if (!data.getBoolean("database_ready")) {
            lines.add(book("database_loading").withStyle(ChatFormatting.GRAY));
            return false;
        }
        return true;
    }

    public static void appendDetails(List<Component> lines, CompoundTag data) {
        if (!ready(lines, data)) return;
        lines.add(text("title").withStyle(ChatFormatting.GOLD));
        lines.add(text("history", data.getLong("count"), number(data.getDouble("lifetime_multiplier") * 100)).withStyle(ChatFormatting.GRAY));
        if (data.getBoolean("growth_known")) {
            lines.add(text("growth", number(data.getDouble("base_xp")), number(data.getDouble("next_xp"))).withStyle(ChatFormatting.GREEN));
            if (data.getString("status").equals("provisional"))
                lines.add(book("provisional").withStyle(ChatFormatting.GOLD));
        } else {
            lines.add(book("growth_unknown").withStyle(ChatFormatting.GOLD));
        }
        if (!data.getBoolean("eligible")) lines.add(text("mode_ineligible").withStyle(ChatFormatting.GOLD));
        if (data.getBoolean("mapped_serving")) {
            ResourceLocation id = ResourceLocation.tryParse(data.getString("consumption_id"));
            Component name = id != null && BuiltInRegistries.ITEM.containsKey(id)
                    ? BuiltInRegistries.ITEM.get(id).getDefaultInstance().getHoverName()
                    : Component.literal(data.getString("consumption_id"));
            lines.add(text("mapped_serving", name).withStyle(ChatFormatting.GRAY));
        }
        double portion = data.getDouble("portion");
        lines.add(book("portion", number(portion)).withStyle(ChatFormatting.GRAY));
        if (data.contains("servings", Tag.TAG_INT)) {
            lines.add(text("servings", data.getInt("servings")).withStyle(ChatFormatting.GRAY));
        } else if (data.contains("remaining_portion", Tag.TAG_DOUBLE) && data.getDouble("remaining_portion") < 1) {
            lines.add(text("remaining", number(data.getDouble("remaining_portion"))).withStyle(ChatFormatting.GRAY));
        }
        lines.add(book(data.getBoolean("time_exempt") ? "time_exempt" : "time_multiplier",
                number(data.getDouble("time_multiplier"))).withStyle(ChatFormatting.GRAY));
        if (data.contains("nutrition", Tag.TAG_COMPOUND)) {
            CompoundTag nutrition = data.getCompound("nutrition");
            double carbs = nutrition.getDouble("carbohydrates_g");
            double protein = nutrition.getDouble("protein_g");
            double fat = nutrition.getDouble("fat_g");
            // Compact rows keep the advanced tooltip readable alongside third-party effects.
            lines.add(text("macros", number(carbs), number(protein), number(fat)).withStyle(ChatFormatting.GRAY));
            lines.add(text("vitamins_energy", number(nutrition.getDouble("vitamins")),
                    number(data.getDouble("nutrition_kcal"))).withStyle(ChatFormatting.GRAY));
            lines.add(book("tooltip_other", number(nutrition.getDouble("other_kcal"))).withStyle(ChatFormatting.GRAY));
        } else {
            lines.add(book("nutrition_unknown").withStyle(ChatFormatting.GOLD));
        }
    }

    private static MutableComponent text(String key, Object... args) {
        return Component.translatable("tooltip.mlmetabolism.food." + key, args);
    }

    private static MutableComponent book(String key, Object... args) {
        return Component.translatable("screen.mlmetabolism.food_book." + key, args);
    }

    private static String number(double value) {
        if (!Double.isFinite(value)) return "—";
        return value > 0 && value < .01 ? String.format(Locale.ROOT, "%.3g", value)
                : String.format(Locale.ROOT, "%.2f", value);
    }
}
