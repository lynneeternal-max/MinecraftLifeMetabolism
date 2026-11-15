package com.metabolism.metabolismmod.food;

import com.google.gson.*;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import com.metabolism.metabolismmod.food.FoodDatabase.Input;
import com.metabolism.metabolismmod.food.FoodDatabase.Route;
import static com.metabolism.metabolismmod.food.FoodDatabase.recipeResult;

/** Shared structural parsing; each solver owns its independent allocation policy. */
final class RecipeParser {
    final AllocationPolicy policy = new AllocationPolicy();
    final Map<String, Route> routes = new TreeMap<>();
    final Map<String, String> allocationNotes = new TreeMap<>();
    final Set<String> conversionNotes = new TreeSet<>();
    void readRecipe(String recipeId, JsonObject json, boolean manual) {
        // These EMI recipes have matches() == false and describe native interactions.
        // Their display quantities must not compete with the verified native routes.
        if (!manual && Set.of("emi_letsdo_compat:cake_cut", "emi_letsdo_compat:fondue_use")
                .contains(json.get("type").getAsString())) return;
        if (!manual && policy.excludedRecipes.containsKey(recipeId)) {
            conversionNotes.add(recipeId + ": excluded scoring route: " + policy.excludedRecipes.get(recipeId));
            return;
        }
        if (!manual) {
            String originalType = json.get("type").getAsString();
            json = ModRecipeShapes.normalize(json, policy.breweryBatchPortions, policy.bakeryNormalOutputs);
            if (originalType.equals("brewery:brewing")) allocationNotes.put(recipeId,
                    "approved Brewery batch baseline=" + policy.breweryBatchPortions + "; actual bonus outputs retain the same per-item profile");
            if (originalType.equals("bakery:blank_cake_interaction")) allocationNotes.put(recipeId,
                    "approved normal Bakery yield; PERFECT_JAM extra serving retains the same per-item profile");
        }
        String type = manual ? "manual" : json.get("type").getAsString();
        JsonElement result = recipeResult(json);
        if (result == null) throw new IllegalArgumentException("No fixed output");
        if (result.isJsonArray() || (result.isJsonObject() && result.getAsJsonObject().has("chance"))) {
            Map<String, Double> quantities = new TreeMap<>();
            List<JsonElement> outputs = result.isJsonArray() ? result.getAsJsonArray().asList() : List.of(result);
            boolean probabilistic = false;
            for (JsonElement element : outputs) {
                JsonObject output = element.getAsJsonObject();
                String item = outputItem(output);
                if (policy.excluded.contains(item) || policy.excludedByproducts.contains(item)) continue;
                double chance = number(output, "chance", 1);
                if (!Double.isFinite(chance) || chance < 0 || chance > 1) throw new IllegalArgumentException("Invalid output chance");
                if (chance == 0) continue;
                if (chance != 1 && !policy.expectedChanceOutputs) throw new IllegalArgumentException("Chance food output requires explicit allocation");
                probabilistic |= chance != 1;
                JsonObject stack = output.has("item") && output.get("item").isJsonObject() ? output.getAsJsonObject("item") : output;
                double quantity = stack.has("amount") ? stack.get("amount").getAsDouble() / 1000 : number(stack, "count", 1);
                FoodProfile.requirePositive(quantity, "output count");
                quantities.merge(item, quantity * chance, Double::sum);
            }
            if (quantities.size() > 1 && policy.preserveFixedOutputs) {
                Set<String> retained = new TreeSet<>(quantities.keySet());
                retained.removeIf(item -> !policy.fixedOutputItems.contains(item));
                retained.forEach(quantities::remove);
                if (!retained.isEmpty()) allocationNotes.put(recipeId,
                        "fixed output baselines retained: " + retained + "; input budget used only to fill missing outputs; not a conservation claim for fixed outputs");
            }
            if (quantities.isEmpty()) return;
            if (quantities.size() != 1) throw new IllegalArgumentException("Multiple outputs require explicit allocation");
            var chosen = quantities.entrySet().iterator().next();
            JsonObject combined = new JsonObject();
            combined.addProperty("id", chosen.getKey());
            combined.addProperty("count", chosen.getValue());
            result = combined;
            if (probabilistic) allocationNotes.merge(recipeId, "expected output count=" + chosen.getValue(), (a, b) -> a + "; " + b);
        }
        if (result.isJsonObject() && result.getAsJsonObject().has("item")
                && result.getAsJsonObject().get("item").isJsonObject()) result = result.getAsJsonObject().get("item");
        String output = result.isJsonPrimitive() ? id(result.getAsString()) : outputItem(result.getAsJsonObject());
        if (policy.excluded.contains(output)) return;
        double count = result.isJsonObject() && result.getAsJsonObject().has("amount")
                ? result.getAsJsonObject().get("amount").getAsDouble() / 1000.0
                : result.isJsonObject() && result.getAsJsonObject().has("count")
                ? result.getAsJsonObject().get("count").getAsDouble() : number(json, "count", 1.0);
        FoodProfile.requirePositive(count, "output count");
        double multiplier = manual ? number(json, "multiplier", number(json, "factor", 1.0))
                : policy.recipeMultipliers.getOrDefault(recipeId, policy.recipeMultipliers.getOrDefault(type, 1.0));
        if (!Double.isFinite(multiplier) || multiplier < 1.0) throw new IllegalArgumentException("Invalid recipe multiplier");
        List<Input> inputs = new ArrayList<>();
        if (json.has("pattern")) {
            JsonObject keys = json.getAsJsonObject("key");
            for (JsonElement row : json.getAsJsonArray("pattern")) for (char key : row.getAsString().toCharArray()) {
                if (key != ' ') inputs.add(input(keys.get(Character.toString(key))));
            }
        } else if (json.has("ingredients")) {
            for (JsonElement ingredient : json.getAsJsonArray("ingredients")) inputs.add(input(ingredient));
        } else if (json.has("ingredient")) inputs.add(input(json.get("ingredient")));
        else throw new IllegalArgumentException("No readable ingredients");
        if (Set.of("farmersdelight:cooking", "dungeonsdelight:monster_cooking",
                "farm_and_charm:pot_cooking", "farm_and_charm:roaster").contains(type)
                && json.has("container")) {
            JsonObject container = json.getAsJsonObject("container");
            String containerId = outputItem(container);
            if ((!container.has("consume") || container.get("consume").getAsBoolean()) && !policy.excluded.contains(containerId))
                inputs.add(new Input(containerId, "", List.of(), number(container, "count", 1.0)));
        }
        if (inputs.isEmpty()) throw new IllegalArgumentException("Empty ingredient budget");
        routes.put(recipeId, new Route(recipeId, output, count, multiplier, List.copyOf(inputs), manual));
    }

    private static String outputItem(JsonObject json) {
        JsonElement name = json.has("id") ? json.get("id") : json.get("item");
        if (name == null) throw new IllegalArgumentException("Missing output item ID");
        if (name.isJsonObject()) return outputItem(name.getAsJsonObject());
        return json.has("amount") ? ModRecipeShapes.node("fluid", name.getAsString()) : id(name.getAsString());
    }
    private static String id(String value) {
        ResourceLocation parsed = ResourceLocation.parse(value);
        if (!parsed.toString().equals(value)) throw new IllegalArgumentException("Expected namespaced ID: " + value);
        return value;
    }
    private static double number(JsonObject json, String field, double fallback) {
        return json.has(field) ? json.get(field).getAsDouble() : fallback;
    }
    private static Input input(JsonElement element) {
        if (element == null || element.isJsonNull()) throw new IllegalArgumentException("Missing ingredient");
        if (element.isJsonArray()) {
            List<Input> alternatives = new ArrayList<>();
            element.getAsJsonArray().forEach(value -> alternatives.add(input(value)));
            if (alternatives.isEmpty()) throw new IllegalArgumentException("Empty ingredient alternatives");
            return new Input("", "", List.copyOf(alternatives), 1.0);
        }
        JsonObject json = element.getAsJsonObject();
        if (json.has("type")) {
            String type = json.get("type").getAsString();
            if (json.has("amount") && Set.of("neoforge:single", "neoforge:tag").contains(type)) {
                double units = json.get("amount").getAsDouble() / 1000.0;
                FoodProfile.requirePositive(units, "fluid amount in buckets (1000 mB)");
                if (type.equals("neoforge:single")) return new Input(
                        ModRecipeShapes.node("fluid", json.get("fluid").getAsString()), "", List.of(), units);
                return new Input("", ModRecipeShapes.node("fluid_tag", json.get("tag").getAsString()), List.of(), units);
            }
            // A Tag slot keeps its configured value even when its accepted members exclude melon, etc.
            if (type.equals("neoforge:difference")) return input(json.get("base"));
            if (type.equals("neoforge:compound")) return input(json.get("children"));
            throw new IllegalArgumentException("Unsupported custom ingredient " + type);
        }
        double count = number(json, "count", 1.0);
        FoodProfile.requirePositive(count, "ingredient count");
        if (json.has("alternatives")) {
            Input alternatives = input(json.get("alternatives"));
            return new Input("", "", alternatives.alternatives(), count);
        }
        if (json.has("item")) return new Input(id(json.get("item").getAsString()), "", List.of(), count);
        if (json.has("tag")) return new Input("", id(json.get("tag").getAsString()), List.of(), count);
        throw new IllegalArgumentException("Unsupported ingredient: " + json);
    }

    static final class AllocationPolicy {
        final Set<String> excluded = new HashSet<>(), excludedByproducts = new HashSet<>(), fixedOutputItems = new HashSet<>();
        final Map<String, String> excludedRecipes = new TreeMap<>();
        final Map<String, Double> recipeMultipliers = new TreeMap<>();
        boolean expectedChanceOutputs, preserveFixedOutputs, bakeryNormalOutputs;
        double breweryBatchPortions;
        void read(JsonObject root) {
            if (root.has("chance_output_policy")) {
                String policy = root.get("chance_output_policy").getAsString();
                if (!Set.of("reject", "expected").contains(policy)) throw new IllegalArgumentException("Invalid chance output policy");
                expectedChanceOutputs = policy.equals("expected");
            }
            if (root.has("preserve_fixed_outputs")) preserveFixedOutputs = root.get("preserve_fixed_outputs").getAsBoolean();
            if (root.has("bakery_normal_output_baseline")) bakeryNormalOutputs = root.get("bakery_normal_output_baseline").getAsBoolean();
            if (root.has("brewery_batch_portions")) {
                breweryBatchPortions = root.get("brewery_batch_portions").getAsDouble();
                FoodProfile.requirePositive(breweryBatchPortions, "Brewery baseline portions");
            }
            if (root.has("excluded_recipes")) for (var entry : root.getAsJsonObject("excluded_recipes").entrySet()) {
                String reason = entry.getValue().getAsString();
                if (reason.isBlank()) throw new IllegalArgumentException("Recipe exclusion needs a reason: " + entry.getKey());
                excludedRecipes.put(id(entry.getKey()), reason);
            }
        }
    }
}
