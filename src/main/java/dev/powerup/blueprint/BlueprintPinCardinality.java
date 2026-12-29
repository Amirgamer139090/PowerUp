package dev.powerup.blueprint;

public enum BlueprintPinCardinality {
    ZERO_OR_ONE(0, 1),
    ONE(1, 1),
    MANY(0, Integer.MAX_VALUE),
    NONE(0, 0);

    private final int minimum;
    private final int maximum;

    BlueprintPinCardinality(int minimum, int maximum) {
        this.minimum = minimum;
        this.maximum = maximum;
    }

    public int minimum() {
        return minimum;
    }

    public int maximum() {
        return maximum;
    }
}
