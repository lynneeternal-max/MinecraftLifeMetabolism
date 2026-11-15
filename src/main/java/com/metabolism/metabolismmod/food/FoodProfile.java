package com.metabolism.metabolismmod.food;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** An immutable, complete-item growth result. Missing nutrition is not zero nutrition. */
public record FoodProfile(double score, double weight, double growthXp, String source,
                          String status, String nutritionStatus, String recipeId,
                          double multiplier, List<String> dependencies, List<String> issues,
                          Optional<Nutrition> nutrition, Optional<AutomaticCandidate> automaticCandidate) {
    public FoodProfile {
        requirePositive(score, "score");
        requirePositive(weight, "weight");
        requirePositive(score * weight, "points");
        requirePositive(growthXp, "growth XP");
        requirePositive(multiplier, "multiplier");
        if (!status.equals("resolved") && !status.equals("provisional")) {
            throw new IllegalArgumentException("A numeric food profile must be resolved or provisional");
        }
        if (!nutritionStatus.equals("resolved") && !nutritionStatus.equals("unresolved")) {
            throw new IllegalArgumentException("Invalid nutrition status");
        }
        if (source == null || source.isBlank()) throw new IllegalArgumentException("Profile source is required");
        if (nutrition.isPresent() != nutritionStatus.equals("resolved")) {
            throw new IllegalArgumentException("Nutrition status and values disagree");
        }
        dependencies = List.copyOf(dependencies);
        issues = List.copyOf(issues);
    }

    public double points() { return score * weight; }

    static void requirePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive");
        }
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("score", score);
        tag.putDouble("weight", weight);
        tag.putDouble("points", points());
        tag.putDouble("growth_xp", growthXp);
        tag.putString("source", source);
        tag.putString("status", status);
        tag.putString("nutrition_status", nutritionStatus);
        // Detailed independent source/recipe lives in the same SavedData nutrition_profiles table.
        tag.putString("nutrition_source", nutrition.isPresent() ? "nutrition_profiles" : "not_calculated");
        tag.putString("unit", "one_complete_item");
        tag.putString("recipe", recipeId);
        tag.putDouble("multiplier", multiplier);
        tag.put("dependencies", strings(dependencies));
        tag.put("issues", strings(issues));
        nutrition.ifPresent(value -> tag.put("nutrition", value.save()));
        automaticCandidate.ifPresent(value -> {
            CompoundTag candidate = new CompoundTag();
            candidate.putDouble("score", value.score());
            candidate.putDouble("weight", value.weight());
            candidate.putString("source", value.source());
            tag.put("automatic_candidate", candidate);
        });
        return tag;
    }

    static FoodProfile load(CompoundTag tag) {
        for (String field : List.of("score", "weight", "points", "growth_xp", "multiplier")) {
            if (!tag.contains(field, Tag.TAG_DOUBLE)) throw new IllegalArgumentException("Missing Double " + field);
        }
        double calculated = tag.getDouble("score") * tag.getDouble("weight");
        if (Double.compare(calculated, tag.getDouble("points")) != 0) {
            throw new IllegalArgumentException("Stored points disagree with score * weight");
        }
        Optional<AutomaticCandidate> automatic = Optional.empty();
        if (tag.contains("automatic_candidate", Tag.TAG_COMPOUND)) {
            CompoundTag candidate = tag.getCompound("automatic_candidate");
            automatic = Optional.of(new AutomaticCandidate(candidate.getDouble("score"),
                    candidate.getDouble("weight"), candidate.getString("source")));
        }
        return new FoodProfile(tag.getDouble("score"), tag.getDouble("weight"), tag.getDouble("growth_xp"),
                tag.getString("source"), tag.getString("status"), tag.getString("nutrition_status"),
                tag.getString("recipe"), tag.getDouble("multiplier"), readStrings(tag, "dependencies"),
                readStrings(tag, "issues"), tag.contains("nutrition", Tag.TAG_COMPOUND)
                ? Optional.of(Nutrition.load(tag.getCompound("nutrition"))) : Optional.empty(), automatic);
    }

    static ListTag strings(List<String> values) {
        ListTag tags = new ListTag();
        values.forEach(value -> tags.add(StringTag.valueOf(value)));
        return tags;
    }

    static List<String> readStrings(CompoundTag tag, String name) {
        ListTag values = tag.getList(name, Tag.TAG_STRING);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) result.add(values.getString(i));
        return List.copyOf(result);
    }

    public record AutomaticCandidate(double score, double weight, String source) {
        public AutomaticCandidate {
            requirePositive(score, "automatic score");
            requirePositive(weight, "automatic weight");
            requirePositive(score * weight, "automatic points");
        }
    }

    public record Nutrition(double carbohydrates, double protein, double fat, double vitamins, double otherKcal) {
        public static final Nutrition ZERO = new Nutrition(0, 0, 0, 0, 0);
        public Nutrition {
            for (double value : new double[]{carbohydrates, protein, fat, vitamins, otherKcal}) {
                if (!Double.isFinite(value) || value < 0.0) throw new IllegalArgumentException("Invalid nutrition");
            }
            if (!Double.isFinite(4 * carbohydrates + 4 * protein + 9 * fat + otherKcal))
                throw new IllegalArgumentException("Nutrition energy overflow");
        }
        public double macroKcal() { return 4 * carbohydrates + 4 * protein + 9 * fat; }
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
}
