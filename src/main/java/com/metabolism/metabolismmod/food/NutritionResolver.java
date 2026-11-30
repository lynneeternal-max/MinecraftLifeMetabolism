package com.metabolism.metabolismmod.food;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.metabolism.metabolismmod.nutrition.Nutrition;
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
    private final Set<String> manualOnlyNamespaces = new TreeSet<>();
    private final Map<String, String> pendingManual = new TreeMap<>();
    private int remainingResolutions;
    private final Map<String, Optional<Entry>> memo = new HashMap<>();
    private Map<String, Integer> safeDepths = Map.of();
    private String selection = "first_resolvable";
    private final RecipeParser parser = new RecipeParser();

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
        parser.policy.read(policies);
        if (root.has("manual_only_namespaces")) for (JsonElement namespace : root.getAsJsonArray("manual_only_namespaces"))
            manualOnlyNamespaces.add(ResourceLocation.fromNamespaceAndPath(namespace.getAsString(), "validation").getNamespace());
        if (root.has("pending_items")) for (var item : root.getAsJsonObject("pending_items").entrySet())
            pendingManual.put(id(item.getKey()), item.getValue().getAsString());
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
            RecipeParser conversionParser = new RecipeParser();
            for (JsonElement element : root.getAsJsonArray("conversions")) {
                JsonObject recipe = element.getAsJsonObject();
                conversionParser.readRecipe(id(recipe.get("id").getAsString()), recipe, true);
            }
            conversions.putAll(conversionParser.routes);
        }
    }

    Result build(FoodDatabase.Builder growth) {
        // The existing nested manual values remain readable, but independent nutrition inputs win.
        growth.nutrition.forEach((item, value) -> manual.putIfAbsent(item, new Entry(value, "manual:growth_input", "")));
        Map<String, List<FoodDatabase.Route>> routes = new TreeMap<>();
        Map<String, FoodDatabase.Route> all = new TreeMap<>();
        parser.policy.excluded.addAll(excluded);
        parser.policy.excludedByproducts.addAll(excludedByproducts);
        parser.policy.fixedOutputItems.addAll(manual.keySet());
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
        memo.clear();
        safeDepths = acyclicDepths(routes, targets);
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
        Integer depth = safeDepths.get(item);
        if (depth != null && path.size() + depth <= 64 && memo.containsKey(item)) {
            spendWork(); return memo.get(item).orElse(null);
        }
        Entry result = resolveUncached(item, routes, path, issues);
        // Every possible route/tag/alternative is acyclic; failures are safe to memoize too.
        // Cyclic regions and their ancestors retain path-sensitive recursion.
        if (depth != null && path.size() + depth <= 64) memo.put(item, Optional.ofNullable(result));
        return result;
    }

    private Map<String, Integer> acyclicDepths(Map<String, List<FoodDatabase.Route>> routes, Set<String> targets) {
        Map<String, Set<String>> dependencies = new HashMap<>();
        for (String item : targets) dependencies.put(item, new HashSet<>());
        routes.forEach((item, choices) -> {
            Set<String> deps = dependencies.computeIfAbsent(item, ignored -> new HashSet<>());
            if (!manual.containsKey(item) && !excluded.contains(item))
                for (var route : choices) if (!preferred.containsKey(item) || preferred.get(item).equals(route.id()))
                    for (var input : route.inputs()) dependencies(input, deps);
        });
        itemTags.forEach((item, list) -> {
            if (!manual.containsKey(item) && !excluded.contains(item) && !preferred.containsKey(item))
                for (String tag : list) if (tagItems.containsKey(tag))
                    dependencies.computeIfAbsent(item, ignored -> new HashSet<>()).add(tagItems.get(tag));
        });
        Set<String> leaves = new HashSet<>();
        dependencies.values().forEach(leaves::addAll);
        leaves.forEach(item -> dependencies.computeIfAbsent(item, ignored -> new HashSet<>()));
        dependencies.forEach((item, deps) -> { if (manual.containsKey(item) || excluded.contains(item)) deps.clear(); });
        Map<String, Integer> result = new HashMap<>();
        boolean changed;
        do {
            changed = false;
            for (var entry : dependencies.entrySet()) {
                if (!result.containsKey(entry.getKey()) && result.keySet().containsAll(entry.getValue())) {
                    int depth = 1;
                    for (String dependency : entry.getValue()) depth = Math.max(depth, 1 + result.get(dependency));
                    result.put(entry.getKey(), depth); changed = true;
                }
            }
        } while (changed);
        return Map.copyOf(result);
    }

    private void dependencies(FoodDatabase.Input input, Set<String> result) {
        if (!input.item().isEmpty()) result.add(input.item());
        if (tagItems.containsKey(input.tag())) result.add(tagItems.get(input.tag()));
        input.alternatives().forEach(alternative -> dependencies(alternative, result));
    }

    private Entry resolveUncached(String item, Map<String, List<FoodDatabase.Route>> routes, Set<String> path, Set<String> issues) {
        // Abort the whole target, including any earlier candidate. Otherwise require_equal
        // could publish a value without checking a later conflicting recipe.
        spendWork();
        if (manual.containsKey(item)) return manual.get(item);
        if (excluded.contains(item)) return new Entry(Nutrition.ZERO, "excluded", "");
        if (manualOnlyNamespaces.contains(ResourceLocation.parse(item).getNamespace())) {
            issues.add(item + ": awaiting explicit manual nutrition profile; "
                    + pendingManual.getOrDefault(item, "new item not yet classified")
                    + "; automatic recipes and tag defaults disabled");
            return null;
        }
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
