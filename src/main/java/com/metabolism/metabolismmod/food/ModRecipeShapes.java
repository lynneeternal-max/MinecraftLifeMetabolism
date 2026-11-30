package com.metabolism.metabolismmod.food;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

import java.io.Reader;
import java.util.Map;
import java.util.Set;

/** Verified recipe shapes from the pack's 1.21.1 serializers; never an ingredient-price heuristic. */
final class ModRecipeShapes {
    private ModRecipeShapes() {}

    /** These supported recipe families produce cooking ingredients even without FOOD.
     * Generic Minecraft/Create/Aether recipes still use the food dependency graph. */
    static boolean isCulinaryProduction(JsonObject recipe) {
        ResourceLocation type = ResourceLocation.parse(recipe.get("type").getAsString());
        return SIMPLE.contains(type.toString()) && Set.of("farm_and_charm", "bakery", "meadow",
                "vinery", "dungeonsdelight", "eternal_starlight_delight").contains(type.getNamespace());
    }

    static final Set<String> SIMPLE = Set.of(
            "minecraft:crafting_shaped", "minecraft:crafting_shapeless", "minecraft:smelting",
            "minecraft:blasting", "minecraft:smoking", "minecraft:campfire_cooking",
            "farmersdelight:cooking", "farmersdelight:cutting", "dungeonsdelight:monster_cooking",
            "farm_and_charm:pot_cooking", "farm_and_charm:stove", "farm_and_charm:roaster",
            "farm_and_charm:mincer", "farm_and_charm:drying", "farm_and_charm:crafting_bowl",
            "farm_and_charm:cutting_board", "farm_and_charm:cutting_board_assembly",
            "bakery:jam_cooking", "meadow:cheese", "meadow:cooking",
            "vinery:apple_mashing", "vinery:apple_fermenting", "vinery:wine_fermentation",
            "aether:enchanting", "aether:freezing", "deep_aether:combining",
            "deep_aether:poison_recipe", "eternal_starlight:drying",
            "create:mechanical_crafting", "create:mixing", "create:milling", "create:crushing",
            "create:compacting", "create:filling", "create:emptying", "create:pressing",
            "create:cutting", "create:haunting", "create:splashing", "mlmetabolism:content_conversion",
            "eternal_starlight_delight:crinoa_dough", "occultism:spirit_fire", "undergarden:infuser_conversion");

    /** The same conversion snapshot is replayed by the independent nutrition resolver. */
    static void addRuntimeConversions(MinecraftServer server, FoodDatabase.Builder builder) throws Exception {
        builder.optionalConversion("farmersdelight/serving", () -> addServingConversions(server, builder));
        builder.optionalConversion("letsdo/serving", () -> addLetsDoServingConversions(builder));
        builder.optionalConversion("minersdelight/cooking", () -> addMinersCookingConversions(server, builder));
        builder.optionalConversion("farm_and_charm/tea", () -> addTeaJugConversions(builder));
        builder.optionalConversion("trailandtales_delight", () -> addTrailConversions(builder));
        builder.optionalConversion("bakery", () -> addBakeryConversions(builder));
        builder.optionalConversion("meadow/liquids", () -> addMeadowConversions(server, builder));
        builder.optionalConversion("vinery", () -> addVineryConversions(builder));
    }

    private static void addMeadowConversions(MinecraftServer server, FoodDatabase.Builder builder) throws Exception {
        String directory = "meadow/cooking_liquid/";
        for (var entry : server.getResourceManager().listResources("meadow/cooking_liquid",
                id -> id.getPath().endsWith(".json")).entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            ResourceLocation id = entry.getKey();
            String liquid = id.getNamespace() + ":" + id.getPath().substring(directory.length(), id.getPath().length() - 5);
            try (Reader reader = entry.getValue().openAsReader()) {
                JsonObject definition = JsonParser.parseReader(reader).getAsJsonObject();
                int index = 0;
                for (JsonElement fill : definition.getAsJsonArray("fill")) {
                    JsonObject input = fill.getAsJsonObject();
                    // A shared potion ID is not a water identity. Its bucket mapping is unambiguous.
                    if (input.has("potion") || !input.has("item")) continue;
                    JsonObject ingredient = new JsonObject();
                    ingredient.add("item", input.get("item"));
                    addConversion(builder, "mlmetabolism:compat/meadow/" + id.getNamespace() + "/"
                            + id.getPath().substring(directory.length(), id.getPath().length() - 5) + "/" + index++,
                            node("meadow_liquid", liquid), input.get("amount").getAsDouble(), ingredient);
                }
            }
        }
    }

    private static void addVineryConversions(FoodDatabase.Builder builder) throws Exception {
        Class<?> platform;
        try {
            platform = Class.forName("net.satisfy.vinery.platform.PlatformHelper");
        } catch (ClassNotFoundException absent) {
            return;
        }
        addVineryPressingConversions(builder);
        // FermentationBarrelBlockEntity.tick uses max(1, getMaxFluidIncrease()) per consumed juice bottle.
        int perBottle = Math.max(1, ((Number) platform.getMethod("getMaxFluidIncrease").invoke(null)).intValue());
        Class<?> tags = Class.forName("net.satisfy.vinery.core.registry.TagRegistry");
        for (var entry : new java.util.TreeMap<>(Map.of("white_general", "WHITE_GRAPEJUICE", "red_general", "RED_GRAPEJUICE",
                "white_savanna", "WHITE_SAVANNA_GRAPEJUICE", "red_savanna", "RED_SAVANNA_GRAPEJUICE",
                "white_taiga", "WHITE_TAIGA_GRAPEJUICE", "red_taiga", "RED_TAIGA_GRAPEJUICE",
                "white_jungle", "WHITE_JUNGLE_GRAPEJUICE", "red_jungle", "RED_JUNGLE_GRAPEJUICE")).entrySet()) {
            TagKey<?> tag = (TagKey<?>) tags.getField(entry.getValue()).get(null);
            JsonObject ingredient = new JsonObject();
            ingredient.addProperty("tag", tag.location().toString());
            addConversion(builder, "mlmetabolism:compat/vinery/" + entry.getKey(),
                    node("vinery_juice", "vinery:" + entry.getKey()), perBottle, ingredient);
        }
        Object supplier = Class.forName("net.satisfy.vinery.core.registry.ObjectRegistry").getField("APPLE_JUICE").get(null);
        Item apple = (Item) ((java.util.function.Supplier<?>) supplier).get();
        JsonObject ingredient = new JsonObject();
        ingredient.addProperty("item", BuiltInRegistries.ITEM.getKey(apple).toString());
        addConversion(builder, "mlmetabolism:compat/vinery/apple", node("vinery_juice", "vinery:apple"), perBottle, ingredient);
    }

    private static void addVineryPressingConversions(FoodDatabase.Builder builder) throws ReflectiveOperationException {
        Class<?> pot = Class.forName("net.satisfy.vinery.core.block.GrapevinePotBlock");
        int grapesPerBottle = pot.getField("GRAPES_PER_BOTTLE").getInt(null);
        FoodProfile.requirePositive(grapesPerBottle, "Vinery grapes per bottle");
        Class<?> registry = Class.forName("net.satisfy.vinery.core.registry.GrapeTypeRegistry");
        Class<?> grapeType = Class.forName("net.satisfy.vinery.core.wine.GrapeType");
        Object none = registry.getField("NONE").get(null);
        var getId = grapeType.getMethod("getId");
        var getFruit = grapeType.getMethod("getFruit");
        var getBottle = grapeType.getMethod("getBottle");
        record Pressing(Item fruit, Item bottle) {}
        Map<String, Pressing> conversions = new java.util.TreeMap<>();
        for (Object type : (Set<?>) registry.getField("GRAPE_TYPE_TYPES").get(null)) {
            if (type.equals(none)) continue;
            Item fruit = (Item) getFruit.invoke(type);
            Item bottle = (Item) getBottle.invoke(type);
            if (fruit.getDefaultInstance().isEmpty() || bottle.getDefaultInstance().isEmpty()) continue;
            if (BuiltInRegistries.ITEM.getResourceKey(fruit).isEmpty() || BuiltInRegistries.ITEM.getResourceKey(bottle).isEmpty())
                throw new IllegalArgumentException("Unregistered item in Vinery grape type " + getId.invoke(type));
            String route = ResourceLocation.parse("mlmetabolism:compat/vinery/press/" + getId.invoke(type)).toString();
            if (conversions.putIfAbsent(route, new Pressing(fruit, bottle)) != null)
                throw new IllegalArgumentException("Duplicate Vinery pressing route " + route);
        }
        for (var entry : conversions.entrySet()) {
            // GrapevinePotBlock.addGrape consumes one fruit per STORAGE unit;
            // takeJuice removes GRAPES_PER_BOTTLE units and returns one getBottle().
            // The empty wine bottle is a container, and stamping is not consumption.
            JsonObject ingredient = counted(BuiltInRegistries.ITEM.getKey(entry.getValue().fruit()).toString(), grapesPerBottle);
            addConversion(builder, entry.getKey(), BuiltInRegistries.ITEM.getKey(entry.getValue().bottle()).toString(), 1, ingredient);
        }
    }

    private static void addServingConversions(MinecraftServer server, FoodDatabase.Builder builder) throws Exception {
        Class<?> feast;
        Class<?> pie;
        try {
            feast = Class.forName("vectorwing.farmersdelight.common.block.FeastBlock");
            pie = Class.forName("vectorwing.farmersdelight.common.block.PieBlock");
        } catch (ClassNotFoundException absent) {
            return;
        }
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!feast.isInstance(block) && !pie.isInstance(block)) continue;
            // FD pumpkin pie and ESD shadow-snail pie expose debug BlockItems, but
            // their native pick-block override identifies the real placeable pie.
            ItemStack whole = pie.isInstance(block)
                    ? block.getCloneItemStack(server.overworld(), net.minecraft.core.BlockPos.ZERO, block.defaultBlockState())
                    : block.asItem().getDefaultInstance();
            if (whole.isEmpty()) continue;
            ResourceLocation wholeId = BuiltInRegistries.ITEM.getKey(whole.getItem());
            String routeId = "mlmetabolism:compat/serving/" + wholeId.getNamespace() + "/" + wholeId.getPath();
            Map<String, Integer> portions = new java.util.TreeMap<>();
            if (feast.isInstance(block)) {
                int maximum = ((Number) feast.getMethod("getMaxServings").invoke(block)).intValue();
                IntegerProperty property = (IntegerProperty) feast.getMethod("getServingsProperty").invoke(block);
                for (int remaining = 1; remaining <= maximum; remaining++) {
                    BlockState state = block.defaultBlockState().setValue(property, remaining);
                    ItemStack serving = (ItemStack) feast.getMethod("getServingItem", BlockState.class).invoke(block, state);
                    if (serving.isEmpty()) throw new IllegalArgumentException("Missing serving from " + wholeId);
                    portions.merge(BuiltInRegistries.ITEM.getKey(serving.getItem()).toString(), serving.getCount(), Integer::sum);
                }
            } else {
                int maximum = ((Number) pie.getMethod("getMaxBites").invoke(block)).intValue();
                ItemStack serving = (ItemStack) pie.getMethod("getPieSliceItem").invoke(block);
                if (!serving.isEmpty()) portions.put(BuiltInRegistries.ITEM.getKey(serving.getItem()).toString(),
                        Math.multiplyExact(maximum, serving.getCount()));
            }
            if (portions.size() != 1) {
                if (isIdentityRepacking(builder, wholeId.toString(), portions)) {
                    String note = routeId + ": verified identity repacking; servings retain individual profiles: " + portions;
                    builder.conversionNotes.add(note);
                    builder.fingerprintInput.append(note);
                    continue;
                }
                builder.unsupported.put(routeId, new FoodDatabase.MissingRecipe(Set.copyOf(portions.keySet()),
                        routeId + ": heterogeneous servings need explicit allocation; no identical-serving assumption"));
                continue;
            }
            var portion = portions.entrySet().iterator().next();
            JsonObject ingredient = new JsonObject();
            ingredient.addProperty("item", wholeId.toString());
            addConversion(builder, routeId, portion.getKey(), portion.getValue(), ingredient);
        }
    }

    /** A mixed platter can preserve each item only when EVERY assembly route
     * contains exactly those servings. New/changed recipes retain uncertainty. */
    static boolean isIdentityRepacking(FoodDatabase.Builder builder, String whole, Map<String, Integer> portions) {
        if (portions.size() < 2 || builder.seeds.containsKey(whole) || builder.overrides.containsKey(whole)
                || builder.manualRecipes.values().stream().anyMatch(json -> {
                    Set<String> outputs = new java.util.HashSet<>();
                    FoodDatabase.collectOutputs(FoodDatabase.recipeResult(json), outputs);
                    return outputs.contains(whole);
                }) || builder.unsupported.values().stream().anyMatch(missing -> missing.outputs().contains(whole))) return false;
        boolean found = false;
        for (FoodDatabase.Route route : builder.routes.values()) {
            if (!route.output().equals(whole)) continue;
            if (route.multiplier() != 1) return false;
            Map<String, Double> inputs = new java.util.TreeMap<>();
            for (FoodDatabase.Input input : route.inputs()) {
                if (!input.tag().isEmpty() || !input.alternatives().isEmpty()) return false;
                if (!builder.excluded.contains(input.item())) inputs.merge(input.item(), input.count() / route.count(), Double::sum);
            }
            if (!inputs.keySet().equals(portions.keySet())) return false;
            for (var portion : portions.entrySet()) if (Math.abs(inputs.get(portion.getKey()) - portion.getValue()) > 1e-9) return false;
            found = true;
        }
        return found;
    }

    private static Class<?> optionalClass(String name) {
        try { return Class.forName(name); }
        catch (ClassNotFoundException absent) { return null; }
    }

    /** Erase the unknown input type only for enumeration; never match or assemble these recipes. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static java.util.List<net.minecraft.world.item.crafting.RecipeHolder<?>> recipesOfType(
            MinecraftServer server, net.minecraft.world.item.crafting.RecipeType<?> type) {
        return (java.util.List) server.getRecipeManager().getAllRecipesFor((net.minecraft.world.item.crafting.RecipeType) type);
    }

    private static void addMinersCookingConversions(MinecraftServer server, FoodDatabase.Builder builder) throws Exception {
        var cooking = BuiltInRegistries.RECIPE_TYPE.getOptional(ResourceLocation.parse("farmersdelight:cooking"));
        if (cooking.isEmpty()) return;
        Class<?> conversions = optionalClass("com.sammy.minersdelight.content.data.CupConversionDataMap");
        if (conversions == null) return;
        var getCup = conversions.getMethod("getCupVariant", ItemStack.class);
        var ops = net.minecraft.resources.RegistryOps.create(com.mojang.serialization.JsonOps.INSTANCE, server.registryAccess());
        for (var holder : recipesOfType(server, cooking.get()).stream()
                .sorted(java.util.Comparator.comparing(value -> value.id().toString())).toList()) {
            builder.optionalConversion("minersdelight/cooking/" + holder.id(), () -> {
                // CopperPotBlockEntity has four ingredient slots. Its processCooking
                // converts the assembled result through the effective DataMap, then grow(1).
                if (holder.value().getIngredients().size() > 4) return;
                ItemStack original = holder.value().getResultItem(server.registryAccess());
                var cup = (java.util.Optional<?>) getCup.invoke(null, original);
                if (cup.isEmpty()) return;
                ItemStack output = (ItemStack) cup.get();
                if (output.isEmpty() || !com.metabolism.metabolismmod.ConsumptionAdapters.isKnownConsumable(output)) return;
                JsonObject recipe = net.minecraft.world.item.crafting.Recipe.CODEC.encodeStart(ops, holder.value()).getOrThrow().getAsJsonObject();
                JsonObject result = new JsonObject();
                result.addProperty("id", BuiltInRegistries.ITEM.getKey(output.getItem()).toString());
                result.addProperty("count", Math.addExact(output.getCount(), 1));
                recipe.add("result", result);
                JsonObject container = new JsonObject();
                container.addProperty("id", "minersdelight:copper_cup");
                recipe.add("container", container);
                String id = "mlmetabolism:compat/miners_cooking/" + holder.id().getNamespace() + "/" + holder.id().getPath();
                builder.readRecipe(id, recipe, false);
                builder.fingerprintInput.append(id).append(recipe);
                });
        }
    }

    private static void addTeaJugConversions(FoodDatabase.Builder builder) throws Exception {
        Class<?> jug = optionalClass("net.satisfy.farm_and_charm.core.block.TeaJugBlock");
        if (jug == null) return;
        var getTea = jug.getDeclaredMethod("getTeaItem", BlockState.class);
        getTea.setAccessible(true);
        IntegerProperty fill = (IntegerProperty) jug.getField("FILL").get(null);
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!jug.isInstance(block)) continue;
            Item tea = (Item) getTea.invoke(block, block.defaultBlockState());
            ItemStack whole = block.asItem().getDefaultInstance();
            if (whole.isEmpty() || tea.getDefaultInstance().isEmpty()) continue;
            String wholeId = BuiltInRegistries.ITEM.getKey(whole.getItem()).toString();
            addConversion(builder, "mlmetabolism:compat/tea_jug/" + wholeId.replace(':', '/'),
                    BuiltInRegistries.ITEM.getKey(tea).toString(), block.defaultBlockState().getValue(fill), counted(wholeId, 1));
        }
    }

    private static void addTrailConversions(FoodDatabase.Builder builder) throws Exception {
        Class<?> iceBucket = optionalClass("show.tatd.mod.block.ice_cream.IceBucketBlock");
        if (iceBucket == null) return;
        // These random ticks change maturation time, not yield: one placed block becomes one block.
        for (var pair : Map.of("curd_block", "cheese_wheel", "cherry_curd_block", "cherry_cheese_wheel",
                "raw_bamboo_tube_rice", "bamboo_tube_rice_block").entrySet()) {
            String input = "trailandtales_delight:" + pair.getKey();
            String output = "trailandtales_delight:" + pair.getValue();
            if (BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(input))
                    && BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(output)))
                addConversion(builder, "mlmetabolism:compat/trail/mature/" + pair.getKey(), output, 1, counted(input, 1));
        }
        var mixItem = iceBucket.getDeclaredMethod("getIceCreamMixItem", int.class);
        var frozenBlock = iceBucket.getDeclaredMethod("getIceCreamBucketBlock", int.class);
        mixItem.setAccessible(true);
        frozenBlock.setAccessible(true);
        IntegerProperty types = (IntegerProperty) iceBucket.getField("ICE_CREAM_TYPE").get(null);
        for (Block bucket : BuiltInRegistries.BLOCK) {
            if (!iceBucket.isInstance(bucket)) continue;
            for (int type : types.getPossibleValues()) {
                if (type == 0) continue;
                Item input = (Item) mixItem.invoke(bucket, type);
                Block output = (Block) frozenBlock.invoke(bucket, type);
                if (input.getDefaultInstance().isEmpty() || output.asItem().getDefaultInstance().isEmpty())
                    throw new IllegalArgumentException("Missing Trail ice cream type " + type);
                // useItemOn consumes one mix and returns its bowl; randomTick freezes the whole bucket.
                String outputId = BuiltInRegistries.ITEM.getKey(output.asItem()).toString();
                addConversion(builder, "mlmetabolism:compat/trail/freeze/" + outputId.replace(':', '/'),
                        outputId, 1, counted(BuiltInRegistries.ITEM.getKey(input).toString(), 1));
            }
        }
    }

    private static void addBakeryConversions(FoodDatabase.Builder builder) throws Exception {
        Class<?> cupcake = optionalClass("net.satisfy.bakery.core.block.CupcakeBlock");
        Class<?> cookie = optionalClass("net.satisfy.bakery.core.block.CookieBlock");
        if (cupcake == null || cookie == null) return;
        // BakerStationBlock consumes exactly one dough when placing each base stage.
        for (var pair : Map.of("cake", "cake_dough", "dough", "sweet_dough").entrySet())
            addConversion(builder, "mlmetabolism:compat/bakery/base/" + pair.getKey(),
                    node("bakery_stage", "bakery:" + pair.getKey()), 1, counted("bakery:" + pair.getValue(), 1));
        for (Block block : BuiltInRegistries.BLOCK) {
            Class<?> type = cupcake.isInstance(block) ? cupcake : cookie.isInstance(block) ? cookie : null;
            if (type == null) continue;
            ItemStack serving = (ItemStack) type.getMethod("serving", BlockState.class).invoke(null, block.defaultBlockState());
            if (serving.isEmpty()) continue;
            String id = BuiltInRegistries.BLOCK.getKey(block).toString();
            // Both useItemOn implementations drop exactly four items and remove the block.
            addConversion(builder, "mlmetabolism:compat/bakery/serving/" + id.replace(':', '/'),
                    BuiltInRegistries.ITEM.getKey(serving.getItem()).toString(), 4, counted(bakeryBlockNode(block), 1));
        }
    }

    private static String bakeryBlockNode(Block block) {
        return block.asItem().getDefaultInstance().isEmpty()
                ? node("bakery_block", BuiltInRegistries.BLOCK.getKey(block).toString())
                : BuiltInRegistries.ITEM.getKey(block.asItem()).toString();
    }

    private static void addLetsDoServingConversions(FoodDatabase.Builder builder) throws Exception {
        Class<?> bakery = optionalClass("net.satisfy.bakery.core.block.PieBlock");
        Class<?> meadow = optionalClass("net.satisfy.meadow.core.block.CheeseWheelBlock");
        java.lang.reflect.Field cheeseSlice = meadow == null ? null : meadow.getDeclaredField("slice");
        if (cheeseSlice != null) cheeseSlice.setAccessible(true);
        for (Block block : BuiltInRegistries.BLOCK) {
            ItemStack serving;
            int count;
            if (bakery != null && bakery.isInstance(block)) {
                serving = (ItemStack) bakery.getMethod("getPieSliceItem").invoke(block);
                count = ((Number) bakery.getMethod("getMaxCuts").invoke(block)).intValue();
            } else if (meadow != null && block.getClass() == meadow) {
                // CheeseWheelBlock.tryEat drops one slice at CUTS 0, 1, 2, and 3. It does not feed the player.
                serving = ((Item) ((java.util.function.Supplier<?>) cheeseSlice.get(block)).get()).getDefaultInstance();
                count = 4;
            } else continue;
            ItemStack whole = block.asItem().getDefaultInstance();
            if (whole.isEmpty() || serving.isEmpty()) continue;
            ResourceLocation wholeId = BuiltInRegistries.ITEM.getKey(whole.getItem());
            JsonObject input = new JsonObject();
            input.addProperty("item", wholeId.toString());
            addConversion(builder, "mlmetabolism:compat/serving/" + wholeId.getNamespace() + "/" + wholeId.getPath(),
                    BuiltInRegistries.ITEM.getKey(serving.getItem()).toString(), Math.multiplyExact(count, serving.getCount()), input);
        }
    }

    private static void addConversion(FoodDatabase.Builder builder, String id, String output, double count, JsonObject ingredient) {
        FoodProfile.requirePositive(count, "native liquid fill amount");
        JsonObject recipe = new JsonObject();
        recipe.addProperty("type", "mlmetabolism:content_conversion");
        recipe.add("ingredient", ingredient);
        JsonObject result = new JsonObject();
        result.addProperty("id", output);
        result.addProperty("count", count);
        recipe.add("result", result);
        builder.readRecipe(id, recipe, false);
        // Whole dishes and cooking intermediates need queryable nutrition too, even if
        // their item form has no FOOD component and consumption happens through a block.
        builder.targets.add(output);
        if (ingredient.has("item")) builder.targets.add(ingredient.get("item").getAsString());
        builder.fingerprintInput.append(id).append(recipe);
    }

    static String node(String kind, String id) {
        ResourceLocation resource = ResourceLocation.parse(id);
        return "mlmetabolism:" + kind + "/" + resource.getNamespace() + "/" + resource.getPath();
    }

    static void collectBlockOutputs(JsonObject recipe, Set<String> outputs) {
        JsonElement result = recipe.get("result");
        if (result == null || !result.isJsonObject() || !result.getAsJsonObject().has("set_block")) return;
        ResourceLocation blockId = ResourceLocation.parse(result.getAsJsonObject().get("set_block").getAsString());
        BuiltInRegistries.BLOCK.getOptional(blockId).ifPresent(block -> {
            ItemStack stack = block.asItem().getDefaultInstance();
            if (!stack.isEmpty()) outputs.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        });
    }


    static JsonObject normalize(JsonObject source, double breweryBatchPortions, boolean bakeryNormalOutputs) {
        String type = ResourceLocation.parse(source.get("type").getAsString()).toString();
        if (type.equals("brewery:brewing")) {
            if (!(breweryBatchPortions > 0)) throw new IllegalArgumentException("Brewery output portions depend on brewing events/material; explicit baseline required");
            JsonObject baseline = source.deepCopy();
            baseline.addProperty("type", "mlmetabolism:content_conversion");
            baseline.getAsJsonObject("result").addProperty("count", breweryBatchPortions);
            return baseline;
        }
        if (type.equals("bakery:blank_cake_interaction")) {
            if (!bakeryNormalOutputs) throw new IllegalArgumentException("Bakery normal-yield baseline requires approval");
            JsonObject result = source.getAsJsonObject("result");
            String stage = source.get("stage").getAsString().toLowerCase(java.util.Locale.ROOT);
            if (!Set.of("cake", "dough", "flat", "cupcake", "cookie").contains(stage))
                throw new IllegalArgumentException("Unsupported Bakery input stage " + stage);
            if (result.has("give_item") && !result.get("give_item").getAsString().equals("bakery:jar"))
                throw new IllegalArgumentException("Additional Bakery byproduct requires explicit allocation");
            JsonObject recipe = new JsonObject();
            recipe.addProperty("type", "mlmetabolism:content_conversion");
            recipe.add("ingredient", counted(node("bakery_stage", "bakery:" + stage), 1));
            // Absent consume_one defaults false in the real serializer: knives and rolling pins are tools.
            if (result.has("consume_one") && result.get("consume_one").getAsBoolean()) append(recipe, source.get("ingredient"));
            String output;
            if (result.has("set_block")) output = bakeryBlockNode(BuiltInRegistries.BLOCK.getOptional(
                    ResourceLocation.parse(result.get("set_block").getAsString())).orElseThrow());
            else if (result.has("set_stage")) {
                String next = result.get("set_stage").getAsString().toLowerCase(java.util.Locale.ROOT);
                if (!Set.of("cake", "dough", "flat", "cupcake", "cookie").contains(next))
                    throw new IllegalArgumentException("Unsupported Bakery output stage " + next);
                output = node("bakery_stage", "bakery:" + next);
            } else throw new IllegalArgumentException("No fixed Bakery output stage or block");
            JsonObject normal = new JsonObject();
            normal.addProperty("id", output);
            normal.addProperty("count", 1);
            recipe.add("result", normal);
            return recipe;
        }
        if (!SIMPLE.contains(type)) throw new IllegalArgumentException("Unsupported recipe type " + type);
        JsonObject json = source.deepCopy();
        json.addProperty("type", type);
        if (type.equals("occultism:spirit_fire")) {
            // SpiritFireRecipe.assemble replaces result count with the consumed stack count.
            // Thus one ingredient always transforms into one item, regardless of the display count.
            json.getAsJsonObject("result").addProperty("count", 1);
        }
        if (type.equals("undergarden:infuser_conversion")) {
            String slot = json.get("slot_type").getAsString();
            if (!Set.of("utherium", "rogdorium").contains(slot))
                throw new IllegalArgumentException("Unverified infuser material slot " + slot);
            // InfuserBlockEntity.infuse consumes one food and one mineral charge, and emits
            // assemble()'s fixed stack. The mineral is a non-food processing expenditure.
        }
        if (type.equals("eternal_starlight_delight:crinoa_dough")) {
            // CrinoaDoughRecipe matches one crinoa, returns one dough, and returns every water bucket unchanged.
            json.add("ingredient", counted("eternal_starlight:crinoa", 1));
            JsonObject result = new JsonObject();
            result.addProperty("id", "eternal_starlight_delight:crinoa_dough");
            result.addProperty("count", 1);
            json.add("result", result);
        }
        if (json.has("results")) json.add("result", json.get("results"));
        if (json.has("input")) json.add("ingredient", json.get("input"));
        if (type.equals("meadow:cheese")) append(json, json.get("bucket"));
        if (type.equals("farm_and_charm:cutting_board_assembly") && json.has("finisher"))
            append(json, json.get("finisher"));
        // Meadow's cooking-liquid units and Vinery's barrel units are NOT millibuckets.
        // Their separate virtual nodes can only resolve through explicit, independently configured conversions.
        if (type.equals("meadow:cooking") && json.has("liquid")) {
            JsonObject liquid = json.getAsJsonObject("liquid");
            append(json, counted(node("meadow_liquid", liquid.get("id").getAsString()),
                    liquid.has("amount") ? liquid.get("amount").getAsDouble() : 1.0));
        }
        if (type.equals("vinery:wine_fermentation")) {
            JsonObject juice = json.getAsJsonObject("juice");
            if (juice == null) throw new IllegalArgumentException("Missing fermentation juice input");
            append(json, counted(node("vinery_juice", "vinery:" + juice.get("type").getAsString()),
                    juice.get("amount").getAsDouble()));
        }
        return json;
    }

    private static JsonObject counted(String item, double count) {
        FoodProfile.requirePositive(count, "liquid units");
        JsonObject input = new JsonObject();
        input.addProperty("item", item);
        input.addProperty("count", count);
        return input;
    }

    private static void append(JsonObject json, JsonElement ingredient) {
        if (ingredient == null) throw new IllegalArgumentException("Missing additional recipe ingredient");
        if (!json.has("ingredients")) {
            JsonArray inputs = new JsonArray();
            if (json.has("ingredient")) inputs.add(json.remove("ingredient"));
            json.add("ingredients", inputs);
        }
        json.getAsJsonArray("ingredients").add(ingredient);
    }
}
