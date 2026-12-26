package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

/**
 * Validates the survival recipe data: every creative-tab device and robot
 * module has a crafting recipe, recipe JSON is well formed, shapeless recipes
 * do not conflict with each other, and every recipe has an unlock advancement.
 */
class PowerUpRecipeTest {
    private static final List<String> RECIPE_NAMES = List.of("computer", "coal_generator", "solar_panel",
            "wind_turbine", "hydroelectric_generator", "battery", "energy_cable", "transformer", "network_cable",
            "programmable_processor", "programmable_sorter", "programmable_fabricator", "robot_assembly_station",
            "basic_chassis", "advanced_chassis", "basic_processor", "advanced_processor", "basic_battery",
            "advanced_battery", "basic_motor", "advanced_motor", "generic_tool_module", "advanced_tool_module",
            "basic_sensor_module", "advanced_sensor_module", "basic_wireless_module", "advanced_wireless_module");

    @Test
    void everyCreativeTabEntryHasAValidRecipe() {
        Set<String> tabIds = new HashSet<>();
        for (Identifier id : PowerUpCreativeTab.entryIds()) {
            tabIds.add(id.toString());
        }
        for (String name : RECIPE_NAMES) {
            JsonObject recipe = readJson("/data/powerup/recipe/" + name + ".json");
            String type = recipe.get("type").getAsString();
            assertTrue(type.equals("minecraft:crafting_shaped") || type.equals("minecraft:crafting_shapeless"),
                    "unexpected recipe type for " + name + ": " + type);
            JsonObject result = recipe.getAsJsonObject("result");
            assertEquals("powerup:" + name, result.get("id").getAsString(), "recipe result mismatch for " + name);
            assertTrue(result.get("count").getAsInt() >= 1, "recipe count must be positive for " + name);
            assertTrue(tabIds.contains("powerup:" + name), "recipe result is not a creative tab entry: " + name);
            if (type.equals("minecraft:crafting_shaped")) {
                validateShaped(name, recipe);
            } else {
                validateShapeless(name, recipe);
            }
            validateUnlockAdvancement(name);
        }
    }

    @Test
    void shapelessRecipesDoNotConflict() {
        Map<List<String>, String> seen = new HashMap<>();
        for (String name : RECIPE_NAMES) {
            JsonObject recipe = readJson("/data/powerup/recipe/" + name + ".json");
            if (!"minecraft:crafting_shapeless".equals(recipe.get("type").getAsString())) {
                continue;
            }
            List<String> ingredients = new ArrayList<>();
            for (var element : recipe.getAsJsonArray("ingredients")) {
                ingredients.add(ingredientId(element));
            }
            List<String> sorted = new ArrayList<>(ingredients);
            sorted.sort(null);
            String previous = seen.put(sorted, name);
            assertTrue(previous == null,
                    "shapeless recipe conflict between " + previous + " and " + name + ": " + sorted);
        }
    }

    @Test
    void everyCreativeTabEntryIsCoveredByRecipes() {
        Set<String> recipeResults = new TreeSet<>();
        for (String name : RECIPE_NAMES) {
            recipeResults.add("powerup:" + name);
        }
        for (Identifier id : PowerUpCreativeTab.entryIds()) {
            assertTrue(recipeResults.contains(id.toString()),
                    "creative tab entry has no survival recipe: " + id);
        }
    }

    private static void validateShaped(String name, JsonObject recipe) {
        JsonArray pattern = recipe.getAsJsonArray("pattern");
        assertTrue(pattern.size() >= 1 && pattern.size() <= 3, "invalid pattern height for " + name);
        int width = pattern.get(0).getAsString().length();
        JsonObject key = recipe.getAsJsonObject("key");
        Set<String> used = new HashSet<>();
        for (var element : pattern) {
            String row = element.getAsString();
            assertEquals(width, row.length(), "pattern rows must be rectangular for " + name);
            for (int index = 0; index < row.length(); index++) {
                char symbol = row.charAt(index);
                if (symbol == ' ') {
                    continue;
                }
                used.add(String.valueOf(symbol));
                assertTrue(key.has(String.valueOf(symbol)),
                        "pattern symbol missing from key for " + name + ": " + symbol);
            }
        }
        for (String symbol : key.keySet()) {
            assertTrue(used.contains(symbol), "key symbol unused in pattern for " + name + ": " + symbol);
        }
    }

    private static void validateShapeless(String name, JsonObject recipe) {
        JsonArray ingredients = recipe.getAsJsonArray("ingredients");
        assertTrue(ingredients.size() >= 1 && ingredients.size() <= 9,
                "shapeless ingredient count out of range for " + name);
        for (var element : ingredients) {
            ingredientId(element);
        }
    }

    private static String ingredientId(com.google.gson.JsonElement element) {
        if (element.isJsonPrimitive()) {
            return element.getAsString();
        }
        JsonObject object = element.getAsJsonObject();
        if (object.has("item")) {
            return object.get("item").getAsString();
        }
        if (object.has("tag")) {
            return object.get("tag").getAsString();
        }
        fail("unsupported ingredient form: " + element);
        return "";
    }

    private static void validateUnlockAdvancement(String name) {
        JsonObject advancement = readJson("/data/powerup/advancement/recipes/" + name + ".json");
        assertEquals("minecraft:recipes/root", advancement.get("parent").getAsString(),
                "advancement parent mismatch for " + name);
        JsonObject rewards = advancement.getAsJsonObject("rewards");
        JsonArray recipes = rewards.getAsJsonArray("recipes");
        assertEquals(1, recipes.size(), "advancement must unlock exactly one recipe for " + name);
        assertEquals("powerup:" + name, recipes.get(0).getAsString(),
                "advancement reward mismatch for " + name);
        JsonObject criteria = advancement.getAsJsonObject("criteria");
        assertTrue(criteria.size() >= 1, "advancement needs at least one criterion for " + name);
    }

    private static JsonObject readJson(String resource) {
        try (InputStream stream = PowerUpRecipeTest.class.getResourceAsStream(resource)) {
            if (stream == null) {
                fail("missing resource " + resource);
            }
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception error) {
            fail("invalid JSON in " + resource + ": " + error);
            return null;
        }
    }
}
