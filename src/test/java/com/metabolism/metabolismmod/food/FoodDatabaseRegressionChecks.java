package com.metabolism.metabolismmod.food;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.io.InputStreamReader;
import java.io.Reader;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Semantic regression cases; invoked by the project's offline regressionCheck task. */
public final class FoodDatabaseRegressionChecks {
    private FoodDatabaseRegressionChecks() {}

    public static void run() {
        tagSlotsAndPortions();
        preferredAndSeedAnchors();
        overridePriorityAndUncertainty();
        missingAndCyclicInputs();
        farmersDelightShapes();
        persistenceAndValidation();
        bundledVanillaCoverage();
    }

    private static void tagSlotsAndPortions() {
        FoodDatabase.Builder builder = builder("""
                {"format_version":1,
                 "ingredients":{"test:cheap":{"score":1,"weight":1},
                                "test:batch_a":{"score":96,"weight":1},
                                "test:batch_b":{"score":64,"weight":1}},
                 "tag_defaults":{"test:vegetable":{"score":10,"weight":1}}}
                """);
        route(builder, "test:tag_meal", "test:tag_meal", 2, "[{\"tag\":\"test:vegetable\"}]");
        route(builder, "test:batch_a", "test:meal", 8, "[{\"item\":\"test:batch_a\"}]");
        route(builder, "test:batch_b", "test:meal", 4, "[{\"item\":\"test:batch_b\"}]");
        FoodDatabase.Build result = builder.build(3.0);
        near(profile(result, "test:tag_meal").points(), 5.0, "Tag slot uses its configured value and divides batch output");
        near(profile(result, "test:tag_meal").growthXp(), 15.0, "XP scale applies exactly once");
        near(profile(result, "test:meal").points(), 12.0, "Compare per-item 96/8 against 64/4, not batch total");
        FoodDatabase.Builder same = builder("""
                {"format_version":1,"ingredients":{"test:cheap":{"score":0.01,"weight":1}},
                 "tag_defaults":{"test:vegetable":{"score":10,"weight":1}}}
                """);
        route(same, "test:tag_meal", "test:tag_meal", 2, "[{\"tag\":\"test:vegetable\"}]");
        near(profile(same.build(3), "test:tag_meal").points(), 5.0, "Concrete ingredient prices do not alter Tag defaults");
    }

    private static void preferredAndSeedAnchors() {
        FoodDatabase.Builder builder = builder("""
                {"format_version":1,
                 "ingredients":{"test:raw":{"score":4,"weight":1},"test:cheap":{"score":1,"weight":1}},
                 "preferred_recipes":{"test:meal":["test:expensive"]},
                 "tag_defaults":{"test:meal_tag":{"item":"test:meal"}}}
                """);
        route(builder, "test:expensive", "test:meal", 1, "[{\"item\":\"test:raw\"}]");
        route(builder, "test:cheap", "test:meal", 1, "[{\"item\":\"test:cheap\"}]");
        route(builder, "test:reverse", "test:raw", 10, "[{\"item\":\"test:cheap\"}]");
        route(builder, "test:alias", "test:other", 1, "[{\"tag\":\"test:meal_tag\"}]");
        FoodDatabase.Build result = builder.build(1);
        near(profile(result, "test:meal").points(), 4, "Preferred recipe is a deliberate exception to minima");
        near(profile(result, "test:raw").points(), 4, "Seeds cannot be reduced by reverse recipes");
        near(profile(result, "test:other").points(), 4, "Tag alias uses the current representative profile");
        check(!result.issues().isEmpty(), "A conflicting cheaper route must remain visible in audit");
    }

    private static void missingAndCyclicInputs() {
        FoodDatabase.Builder missing = builder("{\"format_version\":1}");
        route(missing, "test:a", "test:a", 1, "[{\"item\":\"test:b\"}]");
        route(missing, "test:b", "test:b", 1, "[{\"item\":\"test:a\"}]");
        FoodDatabase.Build result = missing.build(1);
        check(result.profiles().isEmpty() && result.unresolved() == 2, "Unanchored cycles must not become zero-score food");
        FoodDatabase.Builder amplifying = builder("""
                {"format_version":1,"ingredients":{"test:raw":{"score":1,"weight":1}}}
                """);
        route(amplifying, "test:start", "test:a", 1, "[{\"item\":\"test:raw\"}]");
        route(amplifying, "test:ab", "test:b", 2, "[{\"item\":\"test:a\"}]");
        route(amplifying, "test:ba", "test:a", 2, "[{\"item\":\"test:b\"}]");
        rejects(() -> amplifying.build(1), "Amplifying cycle must reject publication");
    }

    private static void overridePriorityAndUncertainty() {
        FoodDatabase.Builder overrides = builder("""
                {"format_version":1,"ingredients":{"test:raw":{"score":1,"weight":1}},
                 "overrides":{"test:raw":{"score":3,"weight":2}}}
                """);
        FoodProfile overridden = profile(overrides.build(1), "test:raw");
        near(overridden.points(), 6, "Final manual override takes precedence over a seed");
        check(overridden.source().startsWith("manual_override:"), "Override provenance must be explicit");

        FoodDatabase.Builder uncertainty = builder("""
                {"format_version":1,"ingredients":{"test:raw":{"score":1,"weight":1}}}
                """);
        route(uncertainty, "test:known", "test:middle", 1, "[{\"item\":\"test:raw\"}]");
        route(uncertainty, "test:unknown", "test:middle", 1, "[{\"item\":\"test:missing\"}]");
        route(uncertainty, "test:finish", "test:meal", 1, "[{\"item\":\"test:middle\"}]");
        FoodProfile meal = profile(uncertainty.build(1), "test:meal");
        check(meal.status().equals("provisional"), "Unknown competing route must affect downstream confidence");
        check(meal.issues().stream().anyMatch(issue -> issue.contains("test:middle")), "Inspection explains which dependency is provisional");
    }

    private static void farmersDelightShapes() {
        FoodDatabase.Builder builder = builder("""
                {"format_version":1,"ingredients":{"minecraft:chicken":{"score":2,"weight":1},
                 "minecraft:pumpkin":{"score":1,"weight":1}},
                 "excluded_items":["minecraft:bowl"],"excluded_byproducts":["minecraft:bone_meal"],
                 "tag_defaults":{"c:foods/vegetable":{"score":1,"weight":1},
                                 "c:foods/raw_meat":{"score":2,"weight":1}}}
                """);
        builder.readRecipe("test:cut", json("""
                {"type":"farmersdelight:cutting","ingredients":[{"item":"minecraft:chicken"}],
                 "result":[{"item":{"id":"test:chicken_cut","count":2}},
                           {"item":{"id":"minecraft:bone_meal","count":1}}]}
                """), false);
        builder.readRecipe("test:cook", json("""
                {"type":"farmersdelight:cooking","ingredients":[
                 {"type":"neoforge:difference","base":{"tag":"c:foods/vegetable"},"subtracted":{"item":"minecraft:melon_slice"}},
                 {"type":"neoforge:compound","children":[{"tag":"c:foods/vegetable"},{"tag":"c:foods/raw_meat"}]}],
                 "container":{"id":"minecraft:pumpkin","count":1},"result":{"id":"test:stuffed","count":1}}
                """), false);
        builder.targets.add("test:chicken_cut");
        builder.targets.add("test:stuffed");
        FoodDatabase.Build result = builder.build(1);
        near(profile(result, "test:chicken_cut").points(), 1, "Nested cutting stacks divide food budget and ignore bone byproduct");
        near(profile(result, "test:stuffed").points(), 3, "Difference preserves default, compound takes minimum, edible container contributes");
    }

    private static void persistenceAndValidation() {
        FoodDatabase.Builder builder = builder("""
                {"format_version":1,"overrides":{"test:meal":{"score":2,"weight":0.5,"growth_xp":7}}}
                """);
        FoodProfile original = profile(builder.build(100), "test:meal");
        FoodProfile copy = FoodProfile.load(original.save());
        check(original.equals(copy), "Profile NBT round-trip retains all metadata");
        near(copy.growthXp(), 7, "Manual XP is not multiplied by score or global XP scale");
        check(copy.nutrition().isEmpty() && copy.nutritionStatus().equals("unresolved"), "Unknown nutrition stays absent");
        CompoundTag invalid = original.save();
        invalid.remove("score");
        rejects(() -> FoodProfile.load(invalid), "Missing score must not silently load as zero");
        rejects(() -> new FoodDatabase.Values(Double.MAX_VALUE, 2), "Overflowing score budget must be rejected");
        rejects(() -> builder("{\"format_version\":1,\"ingredients\":{\"test:a\":{\"score\":0,\"weight\":1}}}"), "Zero seed rejected");
    }

    /** Pure JSON coverage check, not a Recipe.CODEC or in-game integration test. */
    private static void bundledVanillaCoverage() {
        // Verified against the 41 .food(Foods.*) registrations in Minecraft 1.21.1 Items.java.
        // Cake and milk are additional supported consumption paths without an item FOOD component.
        List<String> names = List.of("apple", "mushroom_stew", "bread", "porkchop", "cooked_porkchop",
                "golden_apple", "enchanted_golden_apple", "cod", "salmon", "tropical_fish", "pufferfish",
                "cooked_cod", "cooked_salmon", "cookie", "melon_slice", "dried_kelp", "beef", "cooked_beef",
                "chicken", "cooked_chicken", "rotten_flesh", "spider_eye", "carrot", "potato", "baked_potato",
                "poisonous_potato", "golden_carrot", "pumpkin_pie", "rabbit", "cooked_rabbit", "rabbit_stew",
                "mutton", "cooked_mutton", "chorus_fruit", "beetroot", "beetroot_soup", "suspicious_stew",
                "sweet_berries", "glow_berries", "honey_bottle", "ominous_bottle", "cake", "milk_bucket");
        FoodDatabase.Builder builder = new FoodDatabase.Builder();
        String defaults = "/data/mlmetabolism/growth/defaults.json";
        try {
            var input = FoodDatabaseRegressionChecks.class.getResourceAsStream(defaults);
            if (input == null) throw new AssertionError("Missing bundled growth input " + defaults);
            try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                builder.readConfig(JsonParser.parseReader(reader).getAsJsonObject(), "bundled_defaults");
            }
            Path jarPath;
            String configuredJar = System.getProperty("mlmetabolism.vanillaRecipeJar");
            if (configuredJar != null && !configuredJar.isBlank()) jarPath = Path.of(configuredJar);
            else {
                URL cake = FoodDatabaseRegressionChecks.class.getResource("/data/minecraft/recipe/cake.json");
                if (cake == null || !(cake.openConnection() instanceof JarURLConnection connection))
                    throw new AssertionError("Set mlmetabolism.vanillaRecipeJar to the existing Minecraft client-extra.jar");
                jarPath = Path.of(connection.getJarFileURL().toURI());
            }
            int recipesRead = 0;
            try (ZipFile jar = new ZipFile(jarPath.toFile())) {
                List<? extends ZipEntry> entries = jar.stream().filter(entry -> !entry.isDirectory()
                        && entry.getName().startsWith("data/minecraft/recipe/") && entry.getName().endsWith(".json"))
                        .sorted(java.util.Comparator.comparing(ZipEntry::getName)).toList();
                check(!entries.isEmpty(), "Vanilla resource jar must contain recipes");
                for (ZipEntry entry : entries) {
                    String recipeId = "minecraft:" + entry.getName().substring("data/minecraft/recipe/".length(), entry.getName().length() - 5);
                    JsonObject recipe;
                    try (Reader reader = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
                        recipe = JsonParser.parseReader(reader).getAsJsonObject();
                    }
                    Set<String> outputs = new TreeSet<>();
                    FoodDatabase.collectOutputs(recipe.get("result"), outputs);
                    try {
                        builder.readRecipe(recipeId, recipe, false);
                    } catch (IllegalArgumentException expectedUnsupported) {
                        if (!outputs.isEmpty()) builder.unsupported.put(recipeId,
                                new FoodDatabase.MissingRecipe(Set.copyOf(outputs), recipeId + ": " + expectedUnsupported.getMessage()));
                    }
                    recipesRead++;
                }
            }
            builder.addManualRecipes();
            // Virtual FD nodes remain available to explicit baselines, but are not counted as vanilla coverage.
            builder.targets.clear();
            names.forEach(name -> builder.targets.add("minecraft:" + name));
            FoodDatabase.Build built = builder.build(1.0);
            List<String> missing = new ArrayList<>();
            for (String name : names) {
                FoodProfile value = built.profiles().get(ResourceLocation.withDefaultNamespace(name));
                if (value == null) missing.add(name);
                else check(Double.isFinite(value.growthXp()) && value.growthXp() > 0,
                        "Vanilla food has an invalid growth award: " + name);
            }
            check(missing.isEmpty(), "Missing vanilla food profiles: " + missing + "; audit: " + built.issues());
            check(built.unresolved() == 0, "Every vanilla target should be resolved to a numeric profile");
            System.out.println("Bundled vanilla JSON coverage: " + names.size() + "/" + names.size()
                    + " consumption IDs have profiles across " + recipesRead
                    + " recipe JSON files; virtual FD nodes excluded from this count (no server started).");
        } catch (Exception exception) {
            throw new AssertionError("Unable to verify bundled vanilla food data", exception);
        }
    }

    private static FoodDatabase.Builder builder(String config) {
        FoodDatabase.Builder builder = new FoodDatabase.Builder();
        builder.readConfig(json(config), "regression");
        builder.addManualRecipes();
        return builder;
    }
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private static void route(FoodDatabase.Builder builder, String id, String output, int count, String inputs) {
        builder.readRecipe(id, json("{\"result\":{\"item\":\"" + output + "\",\"count\":" + count + "},\"ingredients\":" + inputs + "}"), true);
    }
    private static FoodProfile profile(FoodDatabase.Build build, String id) {
        FoodProfile profile = build.profiles().get(ResourceLocation.parse(id));
        if (profile == null) throw new AssertionError("Missing profile " + id + ": " + build.issues());
        return profile;
    }
    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) <= 1.0e-10 * Math.max(1, Math.abs(expected)), message + ": " + actual + " != " + expected);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static void rejects(Runnable action, String message) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(message);
    }
}
