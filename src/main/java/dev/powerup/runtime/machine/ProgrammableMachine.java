package dev.powerup.runtime.machine;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.MachineState;
import dev.powerup.runtime.energy.EnergyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ProgrammableMachine {
    private final DeviceId id;
    private final MachineKind kind;
    private final MachineInventory input;
    private final MachineInventory output;
    private final List<MachineInventory> destinations;
    private final MachineEnergy energy;
    private final MachineRecipeRegistry recipes;
    private MachineState state = MachineState.IDLE;
    private String selectedRecipe;
    private int speed = 1;
    private final TreeMap<String, String> rules = new TreeMap<>();
    private String defaultDestination;
    private MachineOperation operation;
    private int lastProgress;
    private String diagnostic = "READY";

    public ProgrammableMachine(DeviceId id, MachineKind kind, MachineInventory input, MachineInventory output,
                               List<MachineInventory> destinations, MachineEnergy energy,
                               MachineRecipeRegistry recipes) {
        this.id = Objects.requireNonNull(id, "id");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.input = Objects.requireNonNull(input, "input").copy();
        this.destinations = copyInventories(Objects.requireNonNull(destinations, "destinations"));
        this.energy = Objects.requireNonNull(energy, "energy");
        this.recipes = Objects.requireNonNull(recipes, "recipes");
        if (kind == MachineKind.SORTER) {
            if (output != null || destinations.size() != 2) {
                throw new IllegalArgumentException("A sorter requires two output destinations");
            }
            this.output = null;
            defaultDestination = "output-0";
            selectedRecipe = "";
        } else {
            if (output == null || !destinations.isEmpty()) {
                throw new IllegalArgumentException("A processing machine requires one output inventory");
            }
            this.output = output.copy();
            defaultDestination = "hold";
            selectedRecipe = defaultRecipe(recipes);
        }
    }

    public static ProgrammableMachine create(DeviceId id, MachineKind kind) {
        return create(id, kind, defaultEnergy());
    }

    public static ProgrammableMachine create(DeviceId id, MachineKind kind, MachineEnergy energy) {
        Objects.requireNonNull(energy, "energy");
        MachineInventory input = new MachineInventory(8, 64);
        if (kind == MachineKind.SORTER) {
            return new ProgrammableMachine(id, kind, input, null,
                    List.of(new MachineInventory(8, 64), new MachineInventory(8, 64)), energy,
                    MachineRecipeRegistry.withVanillaRecipes());
        }
        return new ProgrammableMachine(id, kind, input, new MachineInventory(8, 64), List.of(), energy,
                MachineRecipeRegistry.withVanillaRecipes());
    }

    private static String defaultRecipe(MachineRecipeRegistry recipes) {
        if (recipes.find("stone_to_cobblestone").isPresent()) {
            return "stone_to_cobblestone";
        }
        return recipes.recipes().isEmpty() ? "" : recipes.recipes().getFirst().id();
    }

    private static MachineEnergy defaultEnergy() {
        return new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 0));
    }

    public DeviceId id() {
        return id;
    }

    public MachineKind kind() {
        return kind;
    }

    public MachineState state() {
        return state;
    }

    public MachineInventory input() {
        return input;
    }

    public MachineInventory output() {
        return output;
    }

    public List<MachineInventory> destinations() {
        return destinations;
    }

    public MachineEnergy energy() {
        return energy;
    }

    public MachineRecipeRegistry recipes() {
        return recipes;
    }

    public String selectedRecipe() {
        return selectedRecipe;
    }

    public int speed() {
        return speed;
    }

    public Map<String, String> rules() {
        return Map.copyOf(rules);
    }

    public String defaultDestination() {
        return defaultDestination;
    }

    public MachineOperation operation() {
        return operation;
    }

    public int lastProgress() {
        return lastProgress;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public boolean isRemoved() {
        return state == MachineState.REMOVED;
    }

    public int progressPercent() {
        if (operation == null) {
            return lastProgress;
        }
        return (int) (operation.progress() * 100 / operation.durationTicks());
    }

    public long insertInput(String itemId, long count) {
        if (operation != null || state == MachineState.REMOVED) {
            return 0;
        }
        return input.insert(itemId, count);
    }

    public long extractOutput(String itemId, long count) {
        if (output == null) {
            return 0;
        }
        return output.extract(itemId, count);
    }

    public long extractDestination(int index, String itemId, long count) {
        if (index < 0 || index >= destinations.size()) {
            return 0;
        }
        return destinations.get(index).extract(itemId, count);
    }

    public MachineResult start() {
        if (state == MachineState.REMOVED || state == MachineState.OFF) {
            return fail("MACHINE_UNAVAILABLE");
        }
        if (kind == MachineKind.SORTER) {
            return startSorter();
        }
        if (operation != null) {
            return resumeProcessing();
        }
        if (state == MachineState.RUNNING) {
            return MachineResult.ok();
        }
        if (state == MachineState.FAILED) {
            return fail("MACHINE_FAILED");
        }
        if (selectedRecipe.isEmpty()) {
            return fail("NO_RECIPE");
        }
        MachineRecipe recipe = recipes.find(selectedRecipe).orElse(null);
        if (recipe == null) {
            return fail("RECIPE_NOT_FOUND");
        }
        if (!canExtractAll(input, recipe.inputs())) {
            return fail("INPUT_MISSING");
        }
        if (!canInsertAll(output, recipe.outputs())) {
            return fail("OUTPUT_FULL");
        }
        if (energy.stored() < recipe.energyPerTick() || energy.maxOutput() < recipe.energyPerTick()) {
            return fail("INSUFFICIENT_ENERGY");
        }
        if (!reserveInputs(recipe.inputs())) {
            return fail("INPUT_MISSING");
        }
        operation = new MachineOperation(recipe.id(), recipe.inputs(), recipe.outputs(), recipe.durationTicks(),
                recipe.energyPerTick(), 0);
        lastProgress = 0;
        state = MachineState.RUNNING;
        diagnostic = "PROCESSING";
        return MachineResult.ok();
    }

    private MachineResult startSorter() {
        if (state == MachineState.FAILED) {
            return fail("MACHINE_FAILED");
        }
        if (state == MachineState.RUNNING) {
            return MachineResult.ok();
        }
        if (energy.stored() < MachineLimits.SORTER_ENERGY_PER_ITEM || energy.maxOutput() < 1) {
            state = MachineState.PAUSED;
            return fail("INSUFFICIENT_ENERGY");
        }
        state = MachineState.RUNNING;
        diagnostic = "ROUTING";
        return MachineResult.ok();
    }

    private MachineResult resumeProcessing() {
        if (state == MachineState.FAILED || state == MachineState.REMOVED) {
            return fail("MACHINE_FAILED");
        }
        if (!canInsertAll(output, operation.outputs())) {
            state = MachineState.PAUSED;
            return fail("OUTPUT_FULL");
        }
        if (energy.stored() < operation.energyPerTick() || energy.maxOutput() < operation.energyPerTick()) {
            state = MachineState.PAUSED;
            return fail("INSUFFICIENT_ENERGY");
        }
        state = MachineState.RUNNING;
        diagnostic = "PROCESSING";
        return MachineResult.ok();
    }

    public MachineResult stop() {
        if (state == MachineState.REMOVED) {
            return fail("MACHINE_UNAVAILABLE");
        }
        if (operation != null) {
            if (!refundReservedInputs()) {
                state = MachineState.FAILED;
                diagnostic = "RECOVERY_REQUIRED";
                return fail("RECOVERY_REQUIRED");
            }
            operation = null;
            lastProgress = 0;
        }
        state = MachineState.STOPPED;
        diagnostic = "STOPPED";
        return MachineResult.ok();
    }

    public MachineTickResult tick() {
        if (state != MachineState.RUNNING || state == MachineState.REMOVED) {
            return MachineTickResult.noOp(state, diagnostic);
        }
        return kind == MachineKind.SORTER ? tickSorter() : tickProcessing();
    }

    private MachineTickResult tickProcessing() {
        long energyUsed = 0;
        int steps = 0;
        boolean completed = false;
        while (steps < speed && operation != null && state == MachineState.RUNNING) {
            MachineOperation current = operation;
            if (!canInsertAll(output, current.outputs())) {
                state = MachineState.PAUSED;
                diagnostic = "OUTPUT_FULL";
                break;
            }
            if (energy.stored() < current.energyPerTick() || energy.maxOutput() < current.energyPerTick()) {
                state = MachineState.PAUSED;
                diagnostic = "INSUFFICIENT_ENERGY";
                break;
            }
            long extracted = energy.extract(current.energyPerTick());
            if (extracted != current.energyPerTick()) {
                refundEnergy(extracted);
                state = MachineState.PAUSED;
                diagnostic = "ENERGY_LIMIT";
                break;
            }
            energyUsed += extracted;
            MachineOperation advanced = current.advance();
            operation = advanced;
            steps++;
            lastProgress = (int) (advanced.progress() * 100 / advanced.durationTicks());
            if (advanced.progress() >= advanced.durationTicks()) {
                if (!insertOutputs(advanced.outputs())) {
                    operation = current;
                    lastProgress = (int) (current.progress() * 100 / current.durationTicks());
                    refundEnergy(extracted);
                    energyUsed -= extracted;
                    state = MachineState.PAUSED;
                    diagnostic = "OUTPUT_FULL";
                    break;
                }
                operation = null;
                state = MachineState.IDLE;
                diagnostic = "COMPLETED";
                lastProgress = 100;
                completed = true;
            } else {
                diagnostic = "PROCESSING";
                if (energy.stored() < advanced.energyPerTick() || energy.maxOutput() < advanced.energyPerTick()) {
                    state = MachineState.PAUSED;
                    diagnostic = "INSUFFICIENT_ENERGY";
                    break;
                }
            }
        }
        return new MachineTickResult(state, energyUsed, 0, completed, diagnostic);
    }

    private MachineTickResult tickSorter() {
        long energyUsed = 0;
        int moved = 0;
        boolean blocked = false;
        String resultDiagnostic = "ROUTING";
        if (energy.stored() < MachineLimits.SORTER_ENERGY_PER_ITEM) {
            state = MachineState.PAUSED;
            diagnostic = "INSUFFICIENT_ENERGY";
            return new MachineTickResult(state, 0, 0, false, diagnostic);
        }
        routing:
        for (Map.Entry<String, Long> entry : input.contents().entrySet()) {
            String itemId = entry.getKey();
            String destinationId = rules.getOrDefault(itemId, defaultDestination);
            for (long offset = 0; offset < entry.getValue() && moved < MachineLimits.MAX_SORTER_ITEMS_PER_TICK; offset++) {
                if (destinationId.equals("hold")) {
                    break;
                }
                int destinationIndex = destinationIndex(destinationId);
                if (destinationIndex < 0) {
                    blocked = true;
                    resultDiagnostic = "DESTINATION_UNAVAILABLE";
                    break;
                }
                MachineInventory destination = destinations.get(destinationIndex);
                if (!destination.canInsert(itemId, 1)) {
                    blocked = true;
                    resultDiagnostic = "OUTPUT_FULL";
                    break;
                }
                if (energy.stored() < MachineLimits.SORTER_ENERGY_PER_ITEM || energy.maxOutput() < 1) {
                    state = MachineState.PAUSED;
                    resultDiagnostic = "INSUFFICIENT_ENERGY";
                    break routing;
                }
                long extracted = energy.extract(MachineLimits.SORTER_ENERGY_PER_ITEM);
                if (extracted != MachineLimits.SORTER_ENERGY_PER_ITEM) {
                    refundEnergy(extracted);
                    state = MachineState.PAUSED;
                    resultDiagnostic = "INSUFFICIENT_ENERGY";
                    break routing;
                }
                MachineItem item = MachineItem.of(itemId, 1);
                if (!removeAll(input, List.of(item))) {
                    refundEnergy(extracted);
                    state = MachineState.FAILED;
                    resultDiagnostic = "ROUTING_FAILED";
                    break routing;
                }
                if (!insertAll(destination, List.of(item))) {
                    if (!input.insertExact(item.itemId(), item.count())) {
                        throw new IllegalStateException("Could not restore sorter input after routing failure");
                    }
                    refundEnergy(extracted);
                    state = MachineState.FAILED;
                    resultDiagnostic = "ROUTING_FAILED";
                    break routing;
                }
                energyUsed += extracted;
                moved++;
            }
            if (moved >= MachineLimits.MAX_SORTER_ITEMS_PER_TICK) {
                break;
            }
        }
        if (state != MachineState.FAILED) {
            if (resultDiagnostic.equals("INSUFFICIENT_ENERGY")) {
                state = MachineState.PAUSED;
            } else if (moved == 0 && blocked) {
                state = MachineState.PAUSED;
            } else {
                state = MachineState.RUNNING;
            }
            diagnostic = resultDiagnostic;
        } else {
            diagnostic = resultDiagnostic;
        }
        return new MachineTickResult(state, energyUsed, moved, false, diagnostic);
    }

    public MachineResult configure(String key, String value) {
        if (key == null || value == null || key.isEmpty() || key.length() > 64
                || value.length() > MachineLimits.MAX_CONFIG_VALUE_LENGTH) {
            return fail("CONFIG_INVALID");
        }
        if (state == MachineState.REMOVED) {
            return fail("MACHINE_UNAVAILABLE");
        }
        switch (key) {
            case "recipe" -> {
                if (kind == MachineKind.SORTER || operation != null || recipes.find(value).isEmpty()) {
                    return fail("CONFIG_INVALID");
                }
                selectedRecipe = value;
            }
            case "speed" -> {
                if (kind == MachineKind.SORTER || operation != null) {
                    return fail("MACHINE_BUSY");
                }
                final int parsed;
                try {
                    parsed = Integer.parseInt(value);
                } catch (NumberFormatException error) {
                    return fail("CONFIG_INVALID");
                }
                if (parsed < 1 || parsed > MachineLimits.MAX_SPEED) {
                    return fail("CONFIG_INVALID");
                }
                speed = parsed;
            }
            case "default" -> {
                if (kind != MachineKind.SORTER || destinationIndex(value) < 0 && !value.equals("hold")) {
                    return fail("CONFIG_INVALID");
                }
                defaultDestination = value;
            }
            case "route" -> {
                if (kind != MachineKind.SORTER || operation != null) {
                    return fail("CONFIG_INVALID");
                }
                int separator = value.lastIndexOf('=');
                if (separator <= 0 || separator == value.length() - 1) {
                    return fail("CONFIG_INVALID");
                }
                String itemId = value.substring(0, separator);
                String destination = value.substring(separator + 1);
                try {
                    MachineItem.requireItemId(itemId);
                } catch (IllegalArgumentException error) {
                    return fail("CONFIG_INVALID");
                }
                if (destinationIndex(destination) < 0 && !destination.equals("hold")
                        || rules.size() >= MachineLimits.MAX_CONFIG_ENTRIES && !rules.containsKey(itemId)) {
                    return fail("CONFIG_INVALID");
                }
                rules.put(itemId, destination);
            }
            case "clear" -> {
                if (kind != MachineKind.SORTER) {
                    return fail("CONFIG_INVALID");
                }
                try {
                    MachineItem.requireItemId(value);
                } catch (IllegalArgumentException error) {
                    return fail("CONFIG_INVALID");
                }
                rules.remove(value);
            }
            default -> {
                return fail("CONFIG_INVALID");
            }
        }
        diagnostic = "CONFIGURED";
        return MachineResult.ok();
    }

    public MachineData snapshot() {
        return new MachineData(id.value(), kind, state == MachineState.RUNNING ? MachineState.PAUSED : state,
                energy.stored(), energy.capacity(), energy.maxInput(), energy.maxOutput(), input.copy(), output == null
                ? null : output.copy(), copyInventories(destinations), selectedRecipe, speed, rules, defaultDestination,
                operation, lastProgress, diagnostic);
    }

    public static ProgrammableMachine restore(MachineData data, MachineRecipeRegistry recipes) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(recipes, "recipes");
        MachineEnergy energy = new EnergyStoreMachineEnergy(new EnergyStore(data.energyCapacity(), data.maxEnergyInput(),
                data.maxEnergyOutput(), data.energyStored()));
        return restore(data, recipes, energy);
    }

    public static ProgrammableMachine restore(MachineData data, MachineRecipeRegistry recipes, MachineEnergy energy) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(recipes, "recipes");
        Objects.requireNonNull(energy, "energy");
        if (energy.stored() != data.energyStored() || energy.capacity() != data.energyCapacity()
                || energy.maxInput() != data.maxEnergyInput() || energy.maxOutput() != data.maxEnergyOutput()) {
            throw new IllegalArgumentException("Machine energy state does not match its snapshot");
        }
        ProgrammableMachine machine = new ProgrammableMachine(DeviceId.of(data.id()), data.kind(), data.input().copy(),
                data.output() == null ? null : data.output().copy(), copyInventories(data.destinations()), energy, recipes);
        machine.state = data.state() == MachineState.RUNNING ? MachineState.PAUSED : data.state();
        machine.selectedRecipe = data.selectedRecipe();
        machine.speed = data.speed();
        machine.rules.putAll(data.rules());
        machine.defaultDestination = data.defaultDestination();
        machine.operation = data.operation();
        machine.lastProgress = data.lastProgress();
        machine.diagnostic = data.diagnostic();
        machine.validateRestored();
        return machine;
    }

    public boolean remove() {
        if (state == MachineState.REMOVED) {
            return true;
        }
        if (operation != null && !refundReservedInputs()) {
            state = MachineState.FAILED;
            diagnostic = "RECOVERY_REQUIRED";
            return false;
        }
        operation = null;
        state = MachineState.REMOVED;
        diagnostic = "REMOVED";
        return true;
    }

    private void validateRestored() {
        if (state == MachineState.REMOVED || state == MachineState.OFF) {
            throw new IllegalArgumentException("Invalid restored machine state");
        }
        if (kind == MachineKind.SORTER) {
            if (!selectedRecipe.isEmpty() || destinationIndex(defaultDestination) < 0 && !defaultDestination.equals("hold")) {
                throw new IllegalArgumentException("Invalid sorter configuration");
            }
            for (Map.Entry<String, String> rule : rules.entrySet()) {
                MachineItem.requireItemId(rule.getKey());
                if (destinationIndex(rule.getValue()) < 0 && !rule.getValue().equals("hold")) {
                    throw new IllegalArgumentException("Invalid sorter route");
                }
            }
            if (operation != null) {
                throw new IllegalArgumentException("A sorter cannot have a processing operation");
            }
            return;
        }
        if (selectedRecipe.isEmpty() || recipes.find(selectedRecipe).isEmpty()) {
            throw new IllegalArgumentException("Invalid selected recipe");
        }
        if (operation != null) {
            MachineRecipe recipe = recipes.find(operation.recipeId()).orElseThrow();
            if (!recipe.inputs().equals(operation.reservedInputs()) || !recipe.outputs().equals(operation.outputs())
                    || recipe.durationTicks() != operation.durationTicks()
                    || recipe.energyPerTick() != operation.energyPerTick()
                    || state != MachineState.PAUSED && state != MachineState.STOPPED && state != MachineState.FAILED) {
                throw new IllegalArgumentException("Invalid restored processing operation");
            }
            if (!canInsertAll(input, operation.reservedInputs())) {
                state = MachineState.FAILED;
                diagnostic = "RECOVERY_REQUIRED";
            }
        }
    }

    private boolean reserveInputs(List<MachineItem> items) {
        return removeAll(input, items);
    }

    private boolean refundReservedInputs() {
        if (operation == null) {
            return true;
        }
        return insertAll(input, operation.reservedInputs());
    }

    private boolean insertOutputs(List<MachineItem> items) {
        return insertAll(output, items);
    }

    private void refundEnergy(long amount) {
        if (amount <= 0) {
            return;
        }
        energy.setStored(energy.stored() + amount);
    }

    private MachineResult fail(String code) {
        diagnostic = code;
        return MachineResult.failure(code, code);
    }

    private int destinationIndex(String destination) {
        if (destination.startsWith("output-")) {
            try {
                int index = Integer.parseInt(destination.substring("output-".length()));
                return index >= 0 && index < destinations.size() ? index : -1;
            } catch (NumberFormatException error) {
                return -1;
            }
        }
        return -1;
    }

    private static boolean canExtractAll(MachineInventory inventory, List<MachineItem> items) {
        try {
            MachineInventory copy = inventory.copy();
            for (MachineItem item : mergedItems(items)) {
                if (!copy.removeExact(item.itemId(), item.count())) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static boolean canInsertAll(MachineInventory inventory, List<MachineItem> items) {
        if (inventory == null) {
            return false;
        }
        try {
            MachineInventory copy = inventory.copy();
            for (MachineItem item : mergedItems(items)) {
                if (!copy.insertExact(item.itemId(), item.count())) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static boolean removeAll(MachineInventory inventory, List<MachineItem> items) {
        if (!canExtractAll(inventory, items)) {
            return false;
        }
        List<MachineItem> removed = new ArrayList<>();
        try {
            for (MachineItem item : mergedItems(items)) {
                if (!inventory.removeExact(item.itemId(), item.count())) {
                    rollbackRemoval(inventory, removed);
                    return false;
                }
                removed.add(item);
            }
            return true;
        } catch (RuntimeException error) {
            rollbackRemoval(inventory, removed);
            return false;
        }
    }

    private static boolean insertAll(MachineInventory inventory, List<MachineItem> items) {
        if (!canInsertAll(inventory, items)) {
            return false;
        }
        List<MachineItem> inserted = new ArrayList<>();
        try {
            for (MachineItem item : mergedItems(items)) {
                if (!inventory.insertExact(item.itemId(), item.count())) {
                    rollbackInsertion(inventory, inserted);
                    return false;
                }
                inserted.add(item);
            }
            return true;
        } catch (RuntimeException error) {
            rollbackInsertion(inventory, inserted);
            return false;
        }
    }

    private static List<MachineItem> mergedItems(List<MachineItem> items) {
        TreeMap<String, Long> merged = new TreeMap<>();
        for (MachineItem item : items) {
            long count = merged.getOrDefault(item.itemId(), 0L) + item.count();
            if (count > MachineLimits.MAX_ITEM_COUNT) {
                throw new IllegalArgumentException("Merged machine item count is too large");
            }
            merged.put(item.itemId(), count);
        }
        List<MachineItem> result = new ArrayList<>(merged.size());
        for (Map.Entry<String, Long> entry : merged.entrySet()) {
            result.add(MachineItem.of(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(result);
    }

    private static void rollbackRemoval(MachineInventory inventory, List<MachineItem> removed) {
        for (int index = removed.size() - 1; index >= 0; index--) {
            MachineItem item = removed.get(index);
            if (!inventory.insertExact(item.itemId(), item.count())) {
                throw new IllegalStateException("Could not roll back machine input removal");
            }
        }
    }

    private static void rollbackInsertion(MachineInventory inventory, List<MachineItem> inserted) {
        for (int index = inserted.size() - 1; index >= 0; index--) {
            MachineItem item = inserted.get(index);
            if (!inventory.removeExact(item.itemId(), item.count())) {
                throw new IllegalStateException("Could not roll back machine output insertion");
            }
        }
    }

    private static List<MachineInventory> copyInventories(List<MachineInventory> inventories) {
        List<MachineInventory> copy = new ArrayList<>(inventories.size());
        for (MachineInventory inventory : inventories) {
            copy.add(inventory.copy());
        }
        return List.copyOf(copy);
    }
}
