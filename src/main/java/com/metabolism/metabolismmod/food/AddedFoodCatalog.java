package com.metabolism.metabolismmod.food;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.metabolism.metabolismmod.ConsumptionAdapters;
import com.metabolism.metabolismmod.MetabolismMod;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.util.Comparator;

/** Inventory for authoring explicit profiles, independent of recipe inference and database success. */
final class AddedFoodCatalog {
    private AddedFoodCatalog() {}

    static void export(MinecraftServer server, boolean databaseSuccess) {
        try {
            JsonArray items = new JsonArray();
            for (var id : BuiltInRegistries.ITEM.keySet().stream().sorted(Comparator.comparing(Object::toString)).toList()) {
                if (!java.util.Set.of("flavor_immersed_daily", "flavor_immersed_daily_argo", "arsdelight").contains(id.getNamespace())) continue;
                try {
                    var item = BuiltInRegistries.ITEM.get(id);
                    var stack = item.getDefaultInstance();
                    boolean food = stack.has(DataComponents.FOOD);
                    boolean known = ConsumptionAdapters.isKnownConsumable(stack);
                    boolean drink = stack.getUseAnimation() == net.minecraft.world.item.UseAnim.DRINK;
                    boolean candidate = food || known || drink || ConsumptionAdapters.isCandidate(stack);
                    if (!candidate) continue;
                    JsonObject entry = new JsonObject();
                    entry.addProperty("id", id.toString());
                    entry.addProperty("translation_key", item.getDescriptionId());
                    entry.addProperty("item_class", item.getClass().getName());
                    entry.addProperty("dish_servings", com.metabolism.metabolismmod.compat.AddedFoodCompatibility.servings(stack));
                    if (item instanceof net.minecraft.world.item.BlockItem block)
                        entry.addProperty("block_class", block.getBlock().getClass().getName());
                    entry.addProperty("food_component", food);
                    entry.addProperty("known_consumable", known);
                    entry.addProperty("drink_animation", drink);
                    entry.addProperty("status", food || known ? "registered_consumable" : "candidate_needs_verification");
                    entry.addProperty("portion_status", "whole_inventory_item; placed_servings_reported_separately");
                    var nutrition = FoodDatabase.findNutrition(server, id);
                    entry.addProperty("nutrition_status", nutrition.isPresent() ? "configured" : "pending");
                    if (nutrition.isPresent()) {
                        var profile = nutrition.get();
                        entry.addProperty("nutrition_source", profile.source());
                        entry.add("nutrition", new com.google.gson.Gson().toJsonTree(profile.value()));
                    }
                    entry.addProperty("growth_status", FoodDatabase.find(server, id).map(FoodProfile::status).orElse("unresolved"));
                    FoodDatabase.find(server, id).ifPresent(profile -> {
                        entry.addProperty("growth_score", profile.score());
                        entry.addProperty("growth_weight", profile.weight());
                        entry.addProperty("growth_xp", profile.growthXp());
                        entry.addProperty("growth_source", profile.source());
                    });
                    JsonArray tags = new JsonArray();
                    stack.getTags().map(tag -> tag.location().toString()).sorted().forEach(tags::add);
                    entry.add("tags", tags);
                    items.add(entry);
                } catch (RuntimeException | LinkageError failure) {
                    MetabolismMod.LOGGER.warn("Cannot inspect added food item {}", id, failure);
                }
            }
            JsonObject catalog = new JsonObject();
            catalog.addProperty("description", "Registered candidates only. No nutrition values are inferred; not a completed coverage report.");
            catalog.addProperty("database_build_success", databaseSuccess);
            catalog.addProperty("database_version", FoodDatabase.version(server));
            catalog.addProperty("consumption_verified_in_game", false);
            catalog.add("items", items);
            var path = server.getWorldPath(LevelResource.ROOT).resolve("mlmetabolism-exports/added-foods.json");
            Files.createDirectories(path.getParent());
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().create().toJson(catalog));
            MetabolismMod.LOGGER.info("Kaleidoscope food catalog: {} candidates exported to {}", items.size(), path);
        } catch (Exception | LinkageError failure) {
            MetabolismMod.LOGGER.warn("Kaleidoscope food catalog export failed; database remains available", failure);
        }
    }
}

