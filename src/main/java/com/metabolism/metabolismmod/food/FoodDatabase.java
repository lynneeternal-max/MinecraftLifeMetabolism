package com.metabolism.metabolismmod.food;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.ServerConfig;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/** Rebuilds one immutable database from a coherent server recipe/config snapshot. */
public final class FoodDatabase {
    private FoodDatabase() {}

    public record ReloadResult(boolean success, int resolved, int provisional, int unresolved, List<String> issues) {
        public ReloadResult { issues = List.copyOf(issues); }
    }

    public static ReloadResult onServerStarted(MinecraftServer server) { return reload(server); }

    public static Optional<FoodProfile> find(MinecraftServer server, ResourceLocation id) {
        return Optional.ofNullable(FoodDatabaseSavedData.get(server).profiles().get(id));
    }

    public static Map<ResourceLocation, FoodProfile> all(MinecraftServer server) {
        return FoodDatabaseSavedData.get(server).profiles();
    }

    public static List<String> audit(MinecraftServer server) {
        return FoodDatabaseSavedData.get(server).issues();
    }

    public static ReloadResult reload(MinecraftServer server) {
        if (!server.isSameThread()) return new ReloadResult(false, 0, 0, 0, List.of("Rebuild must run on the server thread"));
        FoodDatabaseSavedData saved = FoodDatabaseSavedData.get(server);
        try {
            Builder builder = new Builder();
            var resources = server.getResourceManager().listResources("growth",
                    id -> id.getNamespace().equals(MetabolismMod.MODID) && id.getPath().endsWith(".json"));
            if (resources.isEmpty()) throw new IllegalArgumentException("No data/mlmetabolism/growth/*.json inputs found");
            for (var entry : resources.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                try (Reader reader = entry.getValue().openAsReader()) {
                    JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                    builder.readConfig(json, entry.getKey() + "@" + entry.getValue().sourcePackId());
                }
            }
            for (Item item : BuiltInRegistries.ITEM) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
                if ((id.getNamespace().equals("minecraft") || id.getNamespace().equals("farmersdelight"))
                        && item.components().has(DataComponents.FOOD)) builder.targets.add(id.toString());
            }
            var ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
            for (RecipeHolder<?> holder : server.getRecipeManager().getRecipes().stream()
                    .sorted(Comparator.comparing(value -> value.id().toString())).toList()) {
                String id = holder.id().toString();
                if (builder.manualRecipes.containsKey(id)) continue;
                ItemStack output = holder.value().getResultItem(server.registryAccess());
                String outputId = output.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
                Set<String> outputIds = new TreeSet<>();
                if (!outputId.isEmpty()) outputIds.add(outputId);
                try {
                    JsonObject json = Recipe.CODEC.encodeStart(ops, holder.value()).getOrThrow().getAsJsonObject();
                    collectOutputs(json.has("result") ? json.get("result") : json.get("output"), outputIds);
                    builder.fingerprintInput.append(id).append(json);
                    builder.readRecipe(id, json, false);
                } catch (RuntimeException exception) {
                    if (!outputIds.isEmpty()) builder.unsupported.put(id,
                            new MissingRecipe(Set.copyOf(outputIds), id + ": " + exception.getMessage()));
                }
            }
            builder.addManualRecipes();
            // Explicit baselines may use virtual intermediates (e.g. egg dough without FD installed).
            // They remain calculation nodes, but absent mod items are not reported as supported foods.
            builder.targets.removeIf(item -> !BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(item)));
            builder.fingerprintInput.append(builder.targets);
            double xpScale = ServerConfig.getXpPerScoreUnit();
            Build result = builder.build(xpScale);
            Map<ResourceLocation, FoodProfile> registeredProfiles = new TreeMap<>();
            result.profiles().forEach((id, profile) -> {
                if (BuiltInRegistries.ITEM.containsKey(id)) registeredProfiles.put(id, profile);
            });
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((builder.fingerprintInput.toString() + xpScale).getBytes(StandardCharsets.UTF_8)));
            saved.publish(registeredProfiles, result.issues(), UUID.randomUUID().toString(), fingerprint, result.unresolved());
            int provisional = (int) registeredProfiles.values().stream().filter(p -> p.status().equals("provisional")).count();
            int resolved = registeredProfiles.size() - provisional;
            MetabolismMod.LOGGER.info("Food database published: {} resolved, {} provisional, {} unresolved; {} audit issues",
                    resolved, provisional, result.unresolved(), result.issues().size());
            return new ReloadResult(true, resolved, provisional, result.unresolved(), result.issues());
        } catch (Exception exception) {
            MetabolismMod.LOGGER.error("Food database rebuild failed; previous active snapshot preserved", exception);
            return new ReloadResult(false, 0, 0, saved.unresolved(), List.of(exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage()));
        }
    }

    static void collectOutputs(JsonElement result, Set<String> outputs) {
        if (result == null || result.isJsonNull()) return;
        if (result.isJsonArray()) {
            result.getAsJsonArray().forEach(element -> collectOutputs(element, outputs));
        } else if (result.isJsonPrimitive()) {
            outputs.add(ResourceLocation.parse(result.getAsString()).toString());
        } else {
            JsonObject object = result.getAsJsonObject();
            if (object.has("id")) outputs.add(ResourceLocation.parse(object.get("id").getAsString()).toString());
            else if (object.has("item")) collectOutputs(object.get("item"), outputs);
        }
    }

    record Values(double score, double weight) {
        Values {
            FoodProfile.requirePositive(score, "score");
            FoodProfile.requirePositive(weight, "weight");
            FoodProfile.requirePositive(score * weight, "points");
        }
        double points() { return score * weight; }
    }
    record Candidate(Values values, String source, String recipe, double multiplier, List<String> dependencies) {}
    record Budget(double points, double weight) {}
    record Input(String item, String tag, List<Input> alternatives, double count) {}
    record Route(String id, String output, double count, double multiplier, List<Input> inputs, boolean manual) {}
    record MissingRecipe(Set<String> outputs, String issue) {}
    record Build(Map<ResourceLocation, FoodProfile> profiles, List<String> issues, int unresolved) {}

    /** Package visibility permits regression tests without a running game server. */
    static final class Builder {
        final Map<String, Values> seeds = new TreeMap<>();
        final Map<String, Values> overrides = new TreeMap<>();
        final Map<String, Values> tagDefaults = new TreeMap<>();
        final Map<String, String> tagAliases = new TreeMap<>();
        final Map<String, Double> recipeMultipliers = new TreeMap<>();
        final Map<String, Set<String>> preferred = new TreeMap<>();
        final Map<String, Double> xpOverrides = new TreeMap<>();
        final Map<String, String> inputSources = new TreeMap<>();
        final Map<String, FoodProfile.Nutrition> nutrition = new TreeMap<>();
        final Map<String, JsonObject> manualRecipes = new TreeMap<>();
        final Map<String, MissingRecipe> unsupported = new TreeMap<>();
        final Map<String, Route> routes = new TreeMap<>();
        final Set<String> excluded = new HashSet<>();
        final Set<String> excludedByproducts = new HashSet<>();
        final Set<String> targets = new TreeSet<>();
        final StringBuilder fingerprintInput = new StringBuilder();

        void readConfig(JsonObject root, String source) {
            if (!root.has("format_version") || root.get("format_version").getAsInt() != 1)
                throw new IllegalArgumentException(source + ": expected format_version 1");
            fingerprintInput.append(source).append(root);
            readValues(root, "ingredients", seeds, source);
            readValues(root, "overrides", overrides, source);
            if (root.has("required_items")) for (JsonElement element : root.getAsJsonArray("required_items"))
                targets.add(id(element.getAsString()));
            if (root.has("consumption_mappings")) for (var entry : root.getAsJsonObject("consumption_mappings").entrySet()) {
                JsonObject mapping = entry.getValue().getAsJsonObject();
                if (mapping.has("item")) targets.add(id(mapping.get("item").getAsString()));
            }
            if (root.has("excluded_items")) for (JsonElement element : root.getAsJsonArray("excluded_items"))
                excluded.add(id(element.getAsString()));
            if (root.has("excluded_byproducts")) for (JsonElement element : root.getAsJsonArray("excluded_byproducts"))
                excludedByproducts.add(id(element.getAsString()));
            if (root.has("tag_defaults")) for (var entry : root.getAsJsonObject("tag_defaults").entrySet()) {
                String key = id(entry.getKey());
                JsonObject value = entry.getValue().getAsJsonObject();
                if (value.has("item")) {
                    tagAliases.put(key, id(value.get("item").getAsString()));
                    tagDefaults.remove(key);
                } else {
                    tagDefaults.put(key, values(value));
                    tagAliases.remove(key);
                }
            }
            if (root.has("recipe_multipliers")) for (var entry : root.getAsJsonObject("recipe_multipliers").entrySet()) {
                double factor = entry.getValue().getAsDouble();
                if (!Double.isFinite(factor) || factor < 1.0) throw new IllegalArgumentException("Invalid multiplier " + entry.getKey());
                recipeMultipliers.put(id(entry.getKey()), factor);
            }
            if (root.has("preferred_recipes")) for (var entry : root.getAsJsonObject("preferred_recipes").entrySet()) {
                Set<String> ids = new TreeSet<>();
                if (entry.getValue().isJsonArray()) {
                    for (JsonElement recipe : entry.getValue().getAsJsonArray()) ids.add(id(recipe.getAsString()));
                } else ids.add(id(entry.getValue().getAsString()));
                if (ids.isEmpty()) throw new IllegalArgumentException("Empty preferred recipe list for " + entry.getKey());
                preferred.put(id(entry.getKey()), Set.copyOf(ids));
            }
            for (String field : List.of("baseline_recipes", "recipes")) {
                if (root.has(field)) for (JsonElement element : root.getAsJsonArray(field)) {
                    JsonObject recipe = element.getAsJsonObject();
                    manualRecipes.put(id(recipe.get("id").getAsString()), recipe);
                }
            }
        }

        private void readValues(JsonObject root, String field, Map<String, Values> destination, String source) {
            if (!root.has(field)) return;
            for (var entry : root.getAsJsonObject(field).entrySet()) {
                String item = id(entry.getKey());
                JsonObject json = entry.getValue().getAsJsonObject();
                destination.put(item, values(json));
                inputSources.put(item, source + (json.has("source") ? ";" + json.get("source").getAsString() : ""));
                targets.add(item);
                if (json.has("growth_xp")) {
                    double xp = json.get("growth_xp").getAsDouble();
                    FoodProfile.requirePositive(xp, "manual growth XP");
                    xpOverrides.put(item, xp);
                }
                if (json.has("nutrition")) {
                    JsonObject n = json.getAsJsonObject("nutrition");
                    nutrition.put(item, new FoodProfile.Nutrition(n.get("carbohydrates_g").getAsDouble(),
                            n.get("protein_g").getAsDouble(), n.get("fat_g").getAsDouble(),
                            n.get("vitamins").getAsDouble(), n.has("other_kcal") ? n.get("other_kcal").getAsDouble() : 0.0));
                }
            }
        }

        void addManualRecipes() {
            for (var entry : manualRecipes.entrySet()) {
                readRecipe(entry.getKey(), entry.getValue(), true);
                unsupported.remove(entry.getKey());
            }
        }

        void readRecipe(String recipeId, JsonObject json, boolean manual) {
            String type = manual ? "manual" : json.get("type").getAsString();
            Set<String> supported = Set.of("minecraft:crafting_shaped", "minecraft:crafting_shapeless",
                    "minecraft:smelting", "minecraft:blasting", "minecraft:smoking", "minecraft:campfire_cooking",
                    "farmersdelight:cooking", "farmersdelight:cutting");
            if (!manual && !supported.contains(type)) throw new IllegalArgumentException("Unsupported recipe type " + type);
            JsonElement result = json.has("result") ? json.get("result") : json.get("output");
            if (result == null) throw new IllegalArgumentException("No fixed output");
            if (result.isJsonArray()) {
                JsonElement chosen = null;
                for (JsonElement element : result.getAsJsonArray()) {
                    JsonObject output = element.getAsJsonObject();
                    String item = outputItem(output);
                    if (excluded.contains(item) || excludedByproducts.contains(item)) continue;
                    if (output.has("chance") && output.get("chance").getAsDouble() != 1.0)
                        throw new IllegalArgumentException("Chance food output requires explicit allocation");
                    if (chosen != null) throw new IllegalArgumentException("Multiple outputs require explicit allocation");
                    chosen = element;
                }
                if (chosen == null) return;
                result = chosen;
            }
            if (result.isJsonObject() && result.getAsJsonObject().has("item")
                    && result.getAsJsonObject().get("item").isJsonObject()) result = result.getAsJsonObject().get("item");
            String output = result.isJsonPrimitive() ? id(result.getAsString()) : outputItem(result.getAsJsonObject());
            if (excluded.contains(output)) return;
            double count = result.isJsonObject() && result.getAsJsonObject().has("count")
                    ? result.getAsJsonObject().get("count").getAsDouble() : number(json, "count", 1.0);
            FoodProfile.requirePositive(count, "output count");
            double multiplier = manual ? number(json, "multiplier", number(json, "factor", 1.0))
                    : recipeMultipliers.getOrDefault(recipeId, recipeMultipliers.getOrDefault(type, 1.0));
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
            if (type.equals("farmersdelight:cooking") && json.has("container")) {
                JsonObject container = json.getAsJsonObject("container");
                String containerId = outputItem(container);
                if (!excluded.contains(containerId)) inputs.add(new Input(containerId, "", List.of(), number(container, "count", 1.0)));
            }
            if (inputs.isEmpty()) throw new IllegalArgumentException("Empty ingredient budget");
            routes.put(recipeId, new Route(recipeId, output, count, multiplier, List.copyOf(inputs), manual));
            if (manual) targets.add(output);
        }

        Build build(double xpScale) {
            FoodProfile.requirePositive(xpScale, "XP scale");
            Map<String, Candidate> selected = new TreeMap<>();
            seeds.forEach((item, value) -> selected.put(item, new Candidate(value, "manual_ingredient:" + inputSources.get(item), "", 1.0, List.of())));
            overrides.forEach((item, value) -> selected.put(item, new Candidate(value, "manual_override:" + inputSources.get(item), "", 1.0, List.of())));
            Set<String> fixed = new HashSet<>(selected.keySet());
            Set<String> relevant = new HashSet<>(targets);
            relevant.addAll(fixed);
            boolean expanded;
            do {
                int before = relevant.size();
                for (Route route : routes.values()) if (relevant.contains(route.output()))
                    for (Input input : route.inputs()) collectDependencies(input, relevant);
                expanded = relevant.size() != before;
            } while (expanded);
            List<Route> activeRoutes = routes.values().stream().filter(route -> relevant.contains(route.output())).toList();
            Map<String, Candidate> automatic = new HashMap<>();
            int nodeCount = relevant.size() + 1;
            boolean changed = false;
            for (int pass = 0; pass <= nodeCount; pass++) {
                changed = false;
                for (Route route : activeRoutes) {
                    Candidate candidate = evaluate(route, selected);
                    if (candidate == null) continue;
                    if (better(candidate, automatic.get(route.output()))) automatic.put(route.output(), candidate);
                    if (fixed.contains(route.output())) continue;
                    Set<String> choices = preferred.get(route.output());
                    if (choices != null && !choices.contains(route.id())) continue;
                    if (better(candidate, selected.get(route.output()))) {
                        selected.put(route.output(), candidate);
                        changed = true;
                    }
                }
                if (!changed) break;
            }
            if (changed) throw new IllegalArgumentException("Recipe scores do not converge: a quantity-amplifying cycle must be fixed or pinned to an explicit baseline");

            Map<String, List<String>> itemIssues = new TreeMap<>();
            for (var entry : unsupported.entrySet()) {
                MissingRecipe missing = entry.getValue();
                for (String output : missing.outputs()) {
                    Set<String> choices = preferred.get(output);
                    if (relevant.contains(output) && (choices == null || choices.contains(entry.getKey())))
                        addIssue(itemIssues, output, missing.issue());
                }
            }
            for (Route route : activeRoutes) {
                Set<String> choices = preferred.get(route.output());
                if ((choices == null || choices.contains(route.id())) && evaluate(route, selected) == null)
                    addIssue(itemIssues, route.output(), route.id() + ": unresolved ingredient or tag default");
            }
            for (var entry : preferred.entrySet()) for (String recipe : entry.getValue()) {
                Route route = routes.get(recipe);
                if (route == null || !route.output().equals(entry.getKey()))
                    addIssue(itemIssues, entry.getKey(), "Preferred recipe is absent or has a different output: " + recipe);
            }
            // Missing candidate information propagates to downstream minima, independently of numeric relaxation.
            Set<String> provisional = new HashSet<>(itemIssues.keySet());
            provisional.removeAll(fixed);
            for (int i = 0; i < nodeCount; i++) {
                boolean updated = false;
                for (var entry : selected.entrySet()) {
                    if (fixed.contains(entry.getKey())) continue;
                    if (entry.getValue().dependencies().stream().anyMatch(provisional::contains))
                        updated |= provisional.add(entry.getKey());
                }
                if (!updated) break;
            }
            for (var entry : selected.entrySet()) {
                if (fixed.contains(entry.getKey())) continue;
                for (String dependency : entry.getValue().dependencies()) if (provisional.contains(dependency))
                    addIssue(itemIssues, entry.getKey(), "Depends on provisional growth data: " + dependency);
            }

            List<String> audit = new ArrayList<>();
            Map<ResourceLocation, FoodProfile> profiles = new TreeMap<>();
            for (var entry : selected.entrySet()) {
                String item = entry.getKey();
                Candidate candidate = entry.getValue();
                Values values = candidate.values();
                double xp = xpOverrides.getOrDefault(item, values.points() * xpScale);
                FoodProfile.requirePositive(xp, "XP for " + item);
                Optional<FoodProfile.Nutrition> nutrients = Optional.ofNullable(nutrition.get(item));
                Candidate auto = automatic.get(item);
                profiles.put(ResourceLocation.parse(item), new FoodProfile(values.score(), values.weight(), xp,
                        candidate.source() + (xpOverrides.containsKey(item) ? ";manual_growth_xp" : ""),
                        provisional.contains(item) ? "provisional" : "resolved", nutrients.isPresent() ? "resolved" : "unresolved",
                        candidate.recipe(), candidate.multiplier(), candidate.dependencies(),
                        itemIssues.getOrDefault(item, List.of()), nutrients, auto == null ? Optional.empty()
                        : Optional.of(new FoodProfile.AutomaticCandidate(auto.values().score(), auto.values().weight(), auto.source()))));
            }
            int unresolved = 0;
            for (String item : targets) {
                if (excluded.contains(item)) continue;
                if (!selected.containsKey(item)) {
                    unresolved++;
                    audit.add(item + ": unresolved growth profile (missing seed/tag/default route or unanchored cycle)");
                }
                for (String issue : itemIssues.getOrDefault(item, List.of())) audit.add(item + ": " + issue);
            }
            // Validate every known route against fixed output profiles; report explicit overrides instead of undoing them.
            for (Route route : activeRoutes) {
                Candidate budget = evaluate(route, selected);
                Candidate output = selected.get(route.output());
                if (budget != null && output != null && output.values().points() > budget.values().points() * (1.0 + 1.0e-10))
                    audit.add(route.id() + ": fixed output points exceed this route's budget; retained configured baseline/override");
            }
            return new Build(Map.copyOf(profiles), List.copyOf(audit), unresolved);
        }

        private void collectDependencies(Input input, Set<String> items) {
            if (!input.item().isEmpty() && !excluded.contains(input.item())) items.add(input.item());
            String alias = tagAliases.get(input.tag());
            if (alias != null) items.add(alias);
            input.alternatives().forEach(alternative -> collectDependencies(alternative, items));
        }

        private Candidate evaluate(Route route, Map<String, Candidate> selected) {
            double points = 0.0;
            double weight = 0.0;
            Set<String> dependencies = new LinkedHashSet<>();
            for (Input input : route.inputs()) {
                Budget value = resolve(input, selected, dependencies);
                if (value == null) return null;
                points += value.points();
                weight += value.weight();
            }
            if (weight == 0.0) return null;
            double score = points / weight * route.multiplier();
            double outputWeight = weight / route.count();
            Values values = new Values(score, outputWeight);
            boolean pinned = preferred.getOrDefault(route.output(), Set.of()).contains(route.id());
            return new Candidate(values, (pinned ? "preferred_recipe:" : route.manual() ? "manual_recipe:" : "recipe:") + route.id(),
                    route.id(), route.multiplier(), List.copyOf(dependencies));
        }

        private Budget resolve(Input input, Map<String, Candidate> selected, Set<String> dependencies) {
            if (!input.alternatives().isEmpty()) {
                Budget best = null;
                Set<String> bestDependencies = Set.of();
                // Unknown alternatives make the candidate incomplete, never assume their cost is zero.
                for (Input alternative : input.alternatives()) {
                    Set<String> candidateDependencies = new LinkedHashSet<>();
                    Budget value = resolve(alternative, selected, candidateDependencies);
                    if (value == null) return null;
                    if (best == null || value.points() < best.points()) { best = value; bestDependencies = candidateDependencies; }
                }
                dependencies.addAll(bestDependencies);
                return new Budget(best.points() * input.count(), best.weight() * input.count());
            }
            Values value;
            if (!input.tag().isEmpty()) {
                value = tagDefaults.get(input.tag());
                if (value == null) {
                    String alias = tagAliases.get(input.tag());
                    Candidate candidate = alias == null ? null : selected.get(alias);
                    if (candidate == null) return null;
                    dependencies.add(alias);
                    value = candidate.values();
                }
            } else {
                if (excluded.contains(input.item())) return new Budget(0.0, 0.0);
                Candidate candidate = selected.get(input.item());
                if (candidate == null) return null;
                dependencies.add(input.item());
                value = candidate.values();
            }
            return new Budget(value.points() * input.count(), value.weight() * input.count());
        }

        private static boolean better(Candidate candidate, Candidate current) {
            if (current == null) return true;
            int comparison = Double.compare(candidate.values().points(), current.values().points());
            return comparison < 0 || (comparison == 0 && candidate.recipe().compareTo(current.recipe()) < 0);
        }

        private static void addIssue(Map<String, List<String>> issues, String item, String issue) {
            issues.computeIfAbsent(item, ignored -> new ArrayList<>()).add(issue);
        }

        private static Values values(JsonObject json) { return new Values(json.get("score").getAsDouble(), json.get("weight").getAsDouble()); }
        private static String outputItem(JsonObject json) {
            JsonElement name = json.has("id") ? json.get("id") : json.get("item");
            if (name == null) throw new IllegalArgumentException("Missing output item ID");
            if (name.isJsonObject()) return outputItem(name.getAsJsonObject());
            return id(name.getAsString());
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
    }
}
