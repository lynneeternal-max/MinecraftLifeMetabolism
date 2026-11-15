package com.metabolism.metabolismmod.food;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** An immutable, complete-item growth result. Nutrition belongs exclusively to the independent nutrition table. */
public record FoodProfile(double score, double weight, double growthXp, String source,
                          String status, String recipeId,
                          double multiplier, List<String> dependencies, List<String> issues,
                          Optional<AutomaticCandidate> automaticCandidate) {
    public FoodProfile {
        requirePositive(score, "score");
        requirePositive(weight, "weight");
        requirePositive(score * weight, "points");
        requirePositive(growthXp, "growth XP");
        requirePositive(multiplier, "multiplier");
        if (!status.equals("resolved") && !status.equals("provisional")) {
            throw new IllegalArgumentException("A numeric food profile must be resolved or provisional");
        }
        if (source == null || source.isBlank()) throw new IllegalArgumentException("Profile source is required");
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
        tag.putString("unit", "one_complete_item");
        tag.putString("recipe", recipeId);
        tag.putDouble("multiplier", multiplier);
        tag.put("dependencies", strings(dependencies));
        tag.put("issues", strings(issues));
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
                tag.getString("source"), tag.getString("status"),
                tag.getString("recipe"), tag.getDouble("multiplier"), readStrings(tag, "dependencies"),
                readStrings(tag, "issues"), automatic);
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

}
