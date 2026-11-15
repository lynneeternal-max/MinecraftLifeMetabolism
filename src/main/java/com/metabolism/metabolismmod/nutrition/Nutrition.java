package com.metabolism.metabolismmod.nutrition;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import java.util.List;

/** Immutable nutrition; absence is distinct from ZERO. */
public record Nutrition(double carbohydrates, double protein, double fat, double vitamins, double otherKcal) {
    public static final Nutrition ZERO = new Nutrition(0, 0, 0, 0, 0);
    public Nutrition {
        for (double value : new double[]{carbohydrates, protein, fat, vitamins, otherKcal}) {
            if (!Double.isFinite(value) || value < 0.0) throw new IllegalArgumentException("Invalid nutrition");
        }
        if (!Double.isFinite(NutritionRules.energy(carbohydrates, protein, fat) + otherKcal))
            throw new IllegalArgumentException("Nutrition energy overflow");
    }
    public double macroKcal() { return NutritionRules.energy(carbohydrates, protein, fat); }
    public Nutrition plus(Nutrition value) {
        return new Nutrition(carbohydrates + value.carbohydrates, protein + value.protein,
                fat + value.fat, vitamins + value.vitamins, otherKcal + value.otherKcal);
    }
    public Nutrition times(double portion) {
        if (!Double.isFinite(portion) || portion < 0) throw new IllegalArgumentException("Invalid nutrition portion");
        return new Nutrition(carbohydrates * portion, protein * portion, fat * portion,
                vitamins * portion, otherKcal * portion);
    }
    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("carbohydrates_g", carbohydrates);
        tag.putDouble("protein_g", protein);
        tag.putDouble("fat_g", fat);
        tag.putDouble("vitamins", vitamins);
        tag.putDouble("other_kcal", otherKcal);
        return tag;
    }
    public static Nutrition load(CompoundTag tag) {
        for (String field : List.of("carbohydrates_g", "protein_g", "fat_g", "vitamins", "other_kcal")) {
            if (!tag.contains(field, Tag.TAG_DOUBLE)) throw new IllegalArgumentException("Missing nutrition " + field);
        }
        return new Nutrition(tag.getDouble("carbohydrates_g"), tag.getDouble("protein_g"),
                tag.getDouble("fat_g"), tag.getDouble("vitamins"), tag.getDouble("other_kcal"));
    }
}
