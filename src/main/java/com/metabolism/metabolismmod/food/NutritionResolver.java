package com.metabolism.metabolismmod.food;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.metabolism.metabolismmod.food.FoodProfile.Nutrition;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

/** Shares recipe shapes with growth, never growth scores, multipliers or preferred routes. */
public final class NutritionResolver {
    public record Entry(Nutrition value, String source, String recipe) {
        CompoundTag save() {
            CompoundTag tag = value.save();
            tag.putString("source", source);
            tag.putString("recipe", recipe);
            return tag;
        }
        static Entry load(CompoundTag tag) {
            if (tag.getString("source").isBlank()) throw new IllegalArgumentException("Missing nutrition source");
            return new Entry(Nutrition.load(tag), tag.getString("source"), tag.getString("recipe"));
        }
    }
    record Result(Map<ResourceLocation, Entry> entries, List<String> issues) {}
    private final Map<String, Entry> manual = new TreeMap<>();
    private final Map<String, Nutrition> tags = new TreeMap<>();
    private final Map<String, String> tagItems = new TreeMap<>();
    private final Map<String, String> preferred = new TreeMap<>();
    private final Map<String, FoodDatabase.Route> conversions = new TreeMap<>();
    private final Set<String> excluded = new HashSet<>();
    private final Set<String> excludedByproducts = new HashSet<>();
    private final Map<String, List<String>> itemTags = new TreeMap<>();
    private final Set<String> foodTargets = new TreeSet<>();
    private int remainingResolutions;
    private String selection = "first_resolvable";
    private final FoodDatabase.Builder allocationPolicy = new FoodDatabase.Builder();

    private static final class SearchLimitExceeded extends RuntimeException {
        SearchLimitExceeded(String message) { super(message); }
    }

    private void spendWork() {
        if (--remainingResolutions < 0) throw new SearchLimitExceeded("work limit reached");
    }

    void registerItem(String item, List<String> tagIds, boolean food) {
        itemTags.put(item, tagIds.stream().sorted(Comparator.comparingInt(String::length).reversed()
                .thenComparing(Comparator.naturalOrder())).toList());
        if (food) foodTargets.add(item);
    }

    void read(JsonObject root, String source) {
        if (!root.has("format_version") || root.get("format_version").getAsInt() != 1)
            throw new IllegalArgumentException(source + ": expected nutrition format_version 1");
        JsonObject policies = new JsonObject();
        policies.addProperty("format_version", 1);
        for (String key : List.of("chance_output_policy", "preserve_fixed_outputs", "brewery_batch_portions", "bakery_normal_output_baseline", "excluded_recipes"))
            if (root.has(key)) policies.add(key, root.get(key));
        allocationPolicy.readConfig(policies, source);
        if (root.has("recipe_selection")) {
            selection = root.get("recipe_selection").getAsString();
            if (!Set.of("first_resolvable", "require_equal").contains(selection))
                throw new IllegalArgumentException("Unknown nutrition recipe_selection");
        }
        if (root.has("items")) for (var item : root.getAsJsonObject("items").entrySet()) {
            JsonObject input = item.getValue().getAsJsonObject();
            manual.put(id(item.getKey()), new Entry(value(input), "manual:" + source
                    + (input.has("source") ? ";" + input.get("source").getAsString() : ""), ""));
        }
        if (root.has("tags")) for (var item : root.getAsJsonObject("tags").entrySet()) {
            String tag = id(item.getKey());
            JsonObject input = item.getValue().getAsJsonObject();
            if (input.has("item")) {
                tagItems.put(tag, id(input.get("item").getAsString()));
                tags.remove(tag);
            } else {
                tags.put(tag, value(input));
                tagItems.remove(tag);
            }
        }
        if (root.has("preferred_recipes")) for (var item : root.getAsJsonObject("preferred_recipes").entrySet())
            preferred.put(id(item.getKey()), id(item.getValue().getAsString()));
        if (root.has("excluded_items")) for (JsonElement item : root.getAsJsonArray("excluded_items"))
            excluded.add(id(item.getAsString()));
        if (root.has("excluded_byproducts")) for (JsonElement item : root.getAsJsonArray("excluded_byproducts"))
            excludedByproducts.add(id(item.getAsString()));
        if (root.has("conversions")) {
            FoodDatabase.Builder parser = new FoodDatabase.Builder();
            for (JsonElement element : root.getAsJsonArray("conversions")) {
                JsonObject recipe = element.getAsJsonObject();
                parser.readRecipe(id(recipe.get("id").getAsString()), recipe, true);
            }
            conversions.putAll(parser.routes);
        }
    }

    Result build(FoodDatabase.Builder growth) {
        // The existing nested manual values remain readable, but independent nutrition inputs win.
        growth.nutrition.forEach((item, value) -> manual.putIfAbsent(item, new Entry(value, "manual:growth_input", "")));
        Map<String, List<FoodDatabase.Route>> routes = new TreeMap<>();
        Map<String, FoodDatabase.Route> all = new TreeMap<>();
        FoodDatabase.Builder parser = new FoodDatabase.Builder();
        parser.excluded.addAll(excluded);
        parser.excludedByproducts.addAll(excludedByproducts);
        parser.expectedChanceOutputs = allocationPolicy.expectedChanceOutputs;
        parser.preserveFixedOutputs = allocationPolicy.preserveFixedOutputs;
        parser.breweryBatchPortions = allocationPolicy.breweryBatchPortions;
        parser.bakeryNormalOutputs = allocationPolicy.bakeryNormalOutputs;
        parser.fixedOutputItems.addAll(manual.keySet());
        parser.excludedRecipes.putAll(allocationPolicy.excludedRecipes);
        Set<String> issues = new TreeSet<>();
        growth.recipeInputs.forEach((id, json) -> {
            try {
                parser.readRecipe(id, json, false);
            } catch (RuntimeException unsupported) {
                Set<String> outputs = new TreeSet<>();
                FoodDatabase.collectOutputs(FoodDatabase.recipeResult(json), outputs);
                ModRecipeShapes.collectBlockOutputs(json, outputs);
                for (String output : outputs) {
                    if (growth.targets.contains(output) || foodTargets.contains(output))
                        issues.add(output + ": unsupported nutrition recipe " + id + ": " + unsupported.getMessage());
                }
            }
        });
        all.putAll(parser.routes);
        issues.addAll(parser.conversionNotes);
        all.putAll(conversions);
        all.values().forEach(route -> routes.computeIfAbsent(route.output(), unused -> new ArrayList<>()).add(route));
        Map<ResourceLocation, Entry> entries = new TreeMap<>();
        Set<String> targets = new TreeSet<>(growth.targets);
        targets.addAll(foodTargets);
        targets.addAll(manual.keySet());
        targets.addAll(excluded); // Publish explicit nonfood zeroes so runtime exclusion never looks like missing data.
        for (String target : targets) {
            remainingResolutions = 20000;
            Entry entry;
            try {
                entry = resolve(target, routes, new LinkedHashSet<>(), issues);
            } catch (SearchLimitExceeded exhausted) {
                issues.add(target + ": nutrition graph " + exhausted.getMessage() + "; provide a manual profile or preferred recipe");
                entry = null;
            }
            if (entry != null) entries.put(ResourceLocation.parse(target), entry);
            else issues.add(target + ": unresolved nutrition (missing input, ambiguous recipes, or cycle)");
        }
        parser.allocationNotes.forEach((recipe, note) -> {
            FoodDatabase.Route route = parser.routes.get(recipe);
            if (route != null) issues.add(route.output() + ": nutrition allocation " + recipe + ": " + note);
        });
        return new Result(Map.copyOf(entries), List.copyOf(issues));
    }

    private Entry resolve(String item, Map<String, List<FoodDatabase.Route>> routes, Set<String> path, Set<String> issues) {
        // Abort the whole target, including any earlier candidate. Otherwise require_equal
        // could publish a value without checking a later conflicting recipe.
        spendWork();
        if (manual.containsKey(item)) return manual.get(item);
        if (excluded.contains(item)) return new Entry(Nutrition.ZERO, "excluded", "");
        if (path.contains(item)) return null;
        if (path.size() >= 64) throw new SearchLimitExceeded("depth limit reached");
        path.add(item);
        try {
            Entry selected = null;
            for (FoodDatabase.Route route : routes.getOrDefault(item, List.of())) {
                if (preferred.containsKey(item) && !preferred.get(item).equals(route.id())) continue;
                Nutrition total = Nutrition.ZERO;
                for (FoodDatabase.Input input : route.inputs()) {
                    Nutrition part = resolve(input, routes, path, issues);
                    if (part == null) { total = null; break; }
                    total = total.plus(part);
                }
                if (total == null) continue;
                Nutrition candidate = total.times(1.0 / route.count());
                if (selected == null) selected = new Entry(candidate,
                        (route.manual() ? "conversion:" : "recipe:") + route.id(), route.id());
                else if (!same(selected.value(), candidate)) {
                    issues.add(item + ": nutrition recipes differ; policy=" + selection + ", first=" + selected.recipe());
                    if (selection.equals("require_equal")) return null;
                }
            }
            if (selected == null && !preferred.containsKey(item)) {
                for (String tag : itemTags.getOrDefault(item, List.of())) {
                    Nutrition fallback = tags.get(tag);
                    if (fallback == null && tagItems.containsKey(tag)) {
                        Entry representative = resolve(tagItems.get(tag), routes, path, issues);
                        if (representative != null) fallback = representative.value();
                    }
                    if (fallback != null) return new Entry(fallback, "tag:" + tag, "");
                }
            }
            return selected;
        } finally { path.remove(item); }
    }

    private Nutrition resolve(FoodDatabase.Input input, Map<String, List<FoodDatabase.Route>> routes,
                              Set<String> path, Set<String> issues) {
        spendWork();
        Nutrition value = null;
        if (!input.alternatives().isEmpty()) {
            // Use the first complete alternative in recipe order; never mix dimensions from different items.
            for (FoodDatabase.Input alternative : input.alternatives()) {
                value = resolve(alternative, routes, path, issues);
                if (value != null) break;
            }
        } else if (!input.tag().isEmpty()) {
            value = tags.get(input.tag());
            if (value == null && tagItems.containsKey(input.tag())) {
                Entry entry = resolve(tagItems.get(input.tag()), routes, path, issues);
                if (entry != null) value = entry.value();
            }
        } else {
            Entry entry = resolve(input.item(), routes, path, issues);
            if (entry != null) value = entry.value();
        }
        return value == null ? null : value.times(input.count());
    }

    private static boolean same(Nutrition a, Nutrition b) {
        return Math.abs(a.carbohydrates() - b.carbohydrates()) < 1e-9
                && Math.abs(a.protein() - b.protein()) < 1e-9 && Math.abs(a.fat() - b.fat()) < 1e-9
                && Math.abs(a.vitamins() - b.vitamins()) < 1e-9 && Math.abs(a.otherKcal() - b.otherKcal()) < 1e-9;
    }
    private static String id(String text) { return ResourceLocation.parse(text).toString(); }
    private static Nutrition value(JsonObject json) {
        Nutrition value = new Nutrition(json.get("carbohydrates_g").getAsDouble(), json.get("protein_g").getAsDouble(),
                json.get("fat_g").getAsDouble(), json.get("vitamins").getAsDouble(),
                json.has("other_kcal") ? json.get("other_kcal").getAsDouble() : 0);
        if (!Double.isFinite(value.macroKcal() + value.otherKcal())) throw new IllegalArgumentException("Nutrition energy overflow");
        return value;
    }
}
