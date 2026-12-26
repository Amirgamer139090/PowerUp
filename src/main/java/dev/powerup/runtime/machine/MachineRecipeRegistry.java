package dev.powerup.runtime.machine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class MachineRecipeRegistry {
    private final TreeMap<String, MachineRecipe> recipes = new TreeMap<>();

    public static MachineRecipeRegistry withVanillaRecipes() {
        MachineRecipeRegistry registry = new MachineRecipeRegistry();
        registry.register(new MachineRecipe("stone_to_cobblestone",
                List.of(MachineItem.of("minecraft:stone", 1)),
                List.of(MachineItem.of("minecraft:cobblestone", 1)), 4, 2));
        registry.register(new MachineRecipe("iron_to_nuggets",
                List.of(MachineItem.of("minecraft:iron_ingot", 1)),
                List.of(MachineItem.of("minecraft:iron_nugget", 9)), 6, 3));
        registry.register(new MachineRecipe("fabricate_torch",
                List.of(MachineItem.of("minecraft:coal", 1), MachineItem.of("minecraft:stick", 1)),
                List.of(MachineItem.of("minecraft:torch", 4)), 5, 2));
        return registry;
    }

    public void register(MachineRecipe recipe) {
        Objects.requireNonNull(recipe, "recipe");
        if (recipes.size() >= MachineLimits.MAX_RECIPES && !recipes.containsKey(recipe.id())) {
            throw new IllegalArgumentException("Machine recipe registry is full");
        }
        if (recipes.putIfAbsent(recipe.id(), recipe) != null) {
            throw new IllegalArgumentException("Duplicate machine recipe: " + recipe.id());
        }
    }

    public Optional<MachineRecipe> find(String id) {
        return Optional.ofNullable(recipes.get(id));
    }

    public List<MachineRecipe> recipes() {
        return List.copyOf(new ArrayList<>(recipes.values()));
    }

    public int size() {
        return recipes.size();
    }

    public MachineRecipeRegistry copy() {
        MachineRecipeRegistry copy = new MachineRecipeRegistry();
        for (Map.Entry<String, MachineRecipe> entry : recipes.entrySet()) {
            copy.recipes.put(entry.getKey(), entry.getValue());
        }
        return copy;
    }
}
