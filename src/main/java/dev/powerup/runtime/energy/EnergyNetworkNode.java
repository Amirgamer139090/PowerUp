package dev.powerup.runtime.energy;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class EnergyNetworkNode {
    public enum Role {
        GENERATOR,
        CABLE,
        BATTERY,
        CONSUMER,
        TRANSFORMER
    }

    private final String id;
    private final EnergyStore store;
    private final Role role;
    private final Set<Integer> voltageTiers;
    private long generationRate;
    private long consumptionRate;
    private long generatedLastTick;
    private long consumedLastTick;
    private long transferredInLastTick;
    private long transferredOutLastTick;
    private long outputRemaining;
    private long inputRemaining;
    private boolean overloaded;

    public EnergyNetworkNode(String id, EnergyStore store, Role role, int voltageTier) {
        this(id, store, role, Set.of(voltageTier));
    }

    private EnergyNetworkNode(String id, EnergyStore store, Role role, Set<Integer> voltageTiers) {
        this.id = validateId(id);
        this.store = Objects.requireNonNull(store, "store");
        this.role = Objects.requireNonNull(role, "role");
        if (voltageTiers == null || voltageTiers.isEmpty() || voltageTiers.size() > 4) {
            throw new IllegalArgumentException("A node requires one to four voltage tiers");
        }
        TreeSet<Integer> tiers = new TreeSet<>();
        for (int tier : voltageTiers) {
            if (tier <= 0 || tier > 1_024) {
                throw new IllegalArgumentException("Voltage tiers must be between 1 and 1024");
            }
            tiers.add(tier);
        }
        if (role != Role.TRANSFORMER && tiers.size() != 1) {
            throw new IllegalArgumentException("Only transformers may bridge multiple voltage tiers");
        }
        if (role == Role.TRANSFORMER && tiers.size() < 2) {
            throw new IllegalArgumentException("A transformer requires at least two voltage tiers");
        }
        this.voltageTiers = Collections.unmodifiableSet(tiers);
    }

    public static EnergyNetworkNode transformer(String id, EnergyStore store, Set<Integer> voltageTiers) {
        return new EnergyNetworkNode(id, store, Role.TRANSFORMER, voltageTiers);
    }

    private static String validateId(String id) {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > 64) {
            throw new IllegalArgumentException("Node ID must contain 1 to 64 characters");
        }
        return id;
    }

    public String id() {
        return id;
    }

    public EnergyStore store() {
        return store;
    }

    public Role role() {
        return role;
    }

    public Set<Integer> voltageTiers() {
        return voltageTiers;
    }

    public long generationRate() {
        return generationRate;
    }

    public void generationRate(long generationRate) {
        if (generationRate < 0 || generationRate > store.getCapacity()) {
            throw new IllegalArgumentException("Generation rate must be between zero and node capacity");
        }
        this.generationRate = generationRate;
    }

    public long consumptionRate() {
        return consumptionRate;
    }

    public void consumptionRate(long consumptionRate) {
        if (consumptionRate < 0 || consumptionRate > store.getCapacity()) {
            throw new IllegalArgumentException("Consumption rate must be between zero and node capacity");
        }
        this.consumptionRate = consumptionRate;
    }

    public boolean compatibleWith(EnergyNetworkNode other) {
        if (other == null) {
            return false;
        }
        for (int tier : voltageTiers) {
            if (other.voltageTiers.contains(tier)) {
                return true;
            }
        }
        return false;
    }

    public boolean canSource() {
        return role != Role.CONSUMER;
    }

    public boolean canSink() {
        return role != Role.GENERATOR;
    }

    public long generatedLastTick() {
        return generatedLastTick;
    }

    public long consumedLastTick() {
        return consumedLastTick;
    }

    public long transferredInLastTick() {
        return transferredInLastTick;
    }

    public long transferredOutLastTick() {
        return transferredOutLastTick;
    }

    public boolean overloaded() {
        return overloaded;
    }

    void resetTick() {
        generatedLastTick = 0;
        consumedLastTick = 0;
        transferredInLastTick = 0;
        transferredOutLastTick = 0;
        outputRemaining = store.getMaxOutput();
        inputRemaining = store.getMaxInput();
        overloaded = false;
    }

    long generate() {
        generatedLastTick = store.generate(generationRate);
        if (generationRate > 0 && generatedLastTick < generationRate && store.isFull()) {
            overloaded = true;
        }
        return generatedLastTick;
    }

    long consume() {
        consumedLastTick = store.consume(consumptionRate);
        return consumedLastTick;
    }

    long outputRemaining() {
        return outputRemaining;
    }

    void outputRemaining(long value) {
        outputRemaining = value;
    }

    long inputRemaining() {
        return inputRemaining;
    }

    void inputRemaining(long value) {
        inputRemaining = value;
    }

    void recordTransferIn(long amount) {
        transferredInLastTick += amount;
    }

    void recordTransferOut(long amount) {
        transferredOutLastTick += amount;
    }

    void markOverloaded() {
        overloaded = true;
    }
}
