package com.metabolism.metabolismmod.food;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exports the complete registry, including unclassified candidates; never claims a coverage percentage. */
public final class CompatibilityExport {
    private CompatibilityExport() {}

    public static Path write(MinecraftServer server) throws IOException {
        if (!server.isSameThread()) throw new IllegalStateException("Export requires the server thread");
        JsonObject root = new JsonObject();
        root.addProperty("format_version", 1);
        root.addProperty("scope", "all_registered_items; candidates require path and content verification");
        root.addProperty("consumption_verified", false);
        JsonArray mods = new JsonArray();
        net.neoforged.fml.ModList.get().getMods().forEach(mod -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", mod.getModId());
            entry.addProperty("version", mod.getVersion().toString());
            mods.add(entry);
        });
        root.add("loaded_mods", mods);
        JsonArray items = new JsonArray();
        var profiles = FoodDatabase.all(server);
        for (Item item : BuiltInRegistries.ITEM) {
            var id = BuiltInRegistries.ITEM.getKey(item);
            var stack = item.getDefaultInstance();
            JsonObject row = new JsonObject();
            row.addProperty("id", id.toString());
            row.addProperty("class", item.getClass().getName());
            row.addProperty("enabled", item.isEnabled(server.getWorldData().enabledFeatures()));
            boolean knownConsumable = com.metabolism.metabolismmod.ConsumptionAdapters.isKnownConsumable(stack);
            row.addProperty("known_consumable_type", knownConsumable);
            row.addProperty("plain_water_zero_rewards", com.metabolism.metabolismmod.compat.ThirstCompatibility.isPlainWater(stack));
            row.addProperty("default_food", stack.has(DataComponents.FOOD));
            try {
                UseAnim animation = stack.getUseAnimation();
                row.addProperty("use_animation", animation.name());
                row.addProperty("food_or_drink_candidate", stack.has(DataComponents.FOOD)
                        || animation == UseAnim.EAT || animation == UseAnim.DRINK);
            } catch (RuntimeException exception) {
                row.addProperty("candidate_inspection_error", exception.toString());
            }
            if (item instanceof BlockItem block) row.addProperty("block_class", block.getBlock().getClass().getName());
            JsonArray tags = new JsonArray();
            stack.getTags().map(tag -> tag.location().toString()).sorted().forEach(tags::add);
            row.add("tags", tags);
            row.addProperty("default_max_damage", stack.getMaxDamage());
            boolean waterskin = com.metabolism.metabolismmod.compat.ThirstCompatibility.isWaterskin(stack);
            boolean ignored = FoodDatabase.isIgnoredConsumable(server, id) || row.get("plain_water_zero_rewards").getAsBoolean();
            String classification = !item.isEnabled(server.getWorldData().enabledFeatures()) ? "disabled"
                    : java.util.Set.of("mlmetabolism:example_item", "dungeonsdelight:logo_item").contains(id.toString()) ? "placeholder"
                    : waterskin ? "water_container"
                    : java.util.Set.of("create:sand_paper", "create:red_sand_paper", "minecraft:splash_potion", "minecraft:lingering_potion", "netherexp:grenade_antidote").contains(id.toString()) ? "non_food"
                    : row.get("plain_water_zero_rewards").getAsBoolean() ? "plain_water"
                    : ignored ? "nonfood_zero_rewards"
                    : knownConsumable ? "known_consumable_type"
                    : row.has("food_or_drink_candidate") && row.get("food_or_drink_candidate").getAsBoolean() ? "needs_content_or_path_review" : "not_candidate";
            row.addProperty("candidate_classification", classification);
            row.addProperty("classified_food_candidate", classification.equals("known_consumable_type") || classification.equals("needs_content_or_path_review"));
            row.addProperty("metabolism_ignored", ignored);
            row.addProperty("item_consumption_identity", waterskin ? "minecraft:potion (water contents)" : id.toString());
            if (ignored) {
                row.addProperty("portion_evidence", "explicit nonfood: bypasses settlement, consumption records and time fatigue; no portion needed");
            } else if (waterskin) {
                row.addProperty("item_portion", 1.0);
                row.addProperty("portion_evidence", "one bottle-sized serving removed from waterskin contents");
            } else if (com.metabolism.metabolismmod.ConsumptionAdapters.hasType(item,
                    "net.yirmiri.dungeonsdelight.common.item.food_type.BiteableItem")) {
                if (stack.getMaxDamage() > 0) row.addProperty("item_portion", 1.0 / stack.getMaxDamage());
                row.addProperty("portion_evidence", stack.getMaxDamage() > 0
                        ? "one durability point per successful bite; complete unit is maximum durability"
                        : "unresolved: no positive maximum durability; disabled integrations remain in registry");
            } else if (knownConsumable) {
                row.addProperty("item_portion", 1.0);
                row.addProperty("portion_evidence", "ordinary item finish only; block and dynamic-content paths require their own adapters");
            } else {
                row.addProperty("portion_evidence", "not a verified consumable; no portion assigned");
            }
            row.addProperty("complete_unit", ignored ? "not_applicable_nonfood" : waterskin ? "one_bottle_sized_water_serving" : "one_complete_item");
            var profile = FoodDatabase.find(server, id);
            boolean excludedGrowth = FoodDatabase.isGrowthExcluded(server, id);
            row.addProperty("growth_profile_present", profile.isPresent());
            row.addProperty("growth_status", profile.map(FoodProfile::status).orElse(excludedGrowth ? "excluded_zero" : "unresolved"));
            if (excludedGrowth) row.addProperty("base_xp", 0.0);
            profile.ifPresent(value -> {
                row.addProperty("score", value.score());
                row.addProperty("weight", value.weight());
                row.addProperty("points", value.points());
                row.addProperty("base_xp", value.growthXp());
                row.addProperty("growth_source", value.source());
                row.addProperty("growth_recipe", value.recipeId());
                JsonArray growthIssues = new JsonArray();
                value.issues().forEach(growthIssues::add);
                row.add("growth_issues", growthIssues);
                JsonArray dependencies = new JsonArray();
                value.dependencies().forEach(dependencies::add);
                row.add("dependencies", dependencies);
                java.util.Set<String> defaults = new java.util.TreeSet<>();
                collectGrowthDefaults(id, profiles, new java.util.HashSet<>(), defaults);
                JsonArray defaultInputs = new JsonArray();
                defaults.forEach(defaultInputs::add);
                row.add("growth_default_inputs", defaultInputs);
            });
            var nutrition = FoodDatabase.findNutrition(server, id);
            row.addProperty("nutrition_status", nutrition.isPresent() ? "resolved" : "unresolved");
            nutrition.ifPresent(entry -> {
                var value = entry.value();
                JsonObject nutrients = new JsonObject();
                nutrients.addProperty("carbohydrates_g", value.carbohydrates());
                nutrients.addProperty("protein_g", value.protein());
                nutrients.addProperty("fat_g", value.fat());
                nutrients.addProperty("vitamins", value.vitamins());
                nutrients.addProperty("other_kcal", value.otherKcal());
                row.add("nutrition", nutrients);
                row.addProperty("nutrition_source", entry.source());
                row.addProperty("nutrition_recipe", entry.recipe());
                row.addProperty("direct_category_nutrition_default", entry.source().contains("category_default:"));
            });
            items.add(row);
        }
        root.add("items", items);
        JsonArray paths = new JsonArray();
        for (String path : java.util.List.of(
                "item Finish: matching Start token + actual count/container/durability/content loss; interrupted or repeated Finish ignored",
                "minecraft cake/candle cake: minecraft:cake, 1/7 per actual state decrease, instant",
                "Farmer's Delight PieBlock descendants: actual slice ID, one slice per actual state decrease, instant",
                "Bakery PieBlock: actual slice ID, one removed quarter, instant; cutting/pickup excluded",
                "Candlelight table glass: actual table drink ID, successful direct finish, original 40 ticks scaled once; cup is not food",
                "Foundation FoodBlock: whole item, 1/maxBites per state decrease, instant",
                "Foundation IngredientEffectFoodBlock: whole item, 1/(maxBites+1) per state decrease, instant",
                "Plain-water contents: bypass all metabolism settlement; original hydration/effects/containers retained",
                "Explicit nonfood with excluded growth and known zero nutrition: no metabolism settlement, fatigue or consumption/discovery records",
                "Meadow wheels, FD servings, Display Delight: transfer is not consumption; account only when actual served item is eaten")) paths.add(path);
        root.add("adapter_rules", paths);
        JsonArray issues = new JsonArray();
        FoodDatabase.audit(server).forEach(issues::add);
        root.add("audit", issues);
        JsonArray recipes = new JsonArray();
        var ops = net.minecraft.resources.RegistryOps.create(com.mojang.serialization.JsonOps.INSTANCE, server.registryAccess());
        server.getRecipeManager().getRecipes().stream().sorted(java.util.Comparator.comparing(recipe -> recipe.id().toString()))
                .forEach(recipe -> {
                    JsonObject row = new JsonObject();
                    row.addProperty("id", recipe.id().toString());
                    try {
                        row.add("recipe", net.minecraft.world.item.crafting.Recipe.CODEC.encodeStart(ops, recipe.value()).getOrThrow());
                    } catch (RuntimeException exception) { row.addProperty("encoding_error", exception.toString()); }
                    recipes.add(row);
                });
        root.add("loaded_recipes", recipes);
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("mlmetabolism-exports");
        Files.createDirectories(directory);
        Path output = Files.createTempFile(directory, "compatibility-", ".json");
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
        return output.toAbsolutePath().normalize();
    }

    private static void collectGrowthDefaults(net.minecraft.resources.ResourceLocation id,
            java.util.Map<net.minecraft.resources.ResourceLocation, FoodProfile> profiles,
            java.util.Set<net.minecraft.resources.ResourceLocation> visited, java.util.Set<String> defaults) {
        if (!visited.add(id)) return;
        FoodProfile profile = profiles.get(id);
        if (profile == null) return;
        if (profile.source().contains("approved_default:")) defaults.add(id.toString());
        for (String dependency : profile.dependencies())
            collectGrowthDefaults(net.minecraft.resources.ResourceLocation.parse(dependency), profiles, visited, defaults);
    }
}
