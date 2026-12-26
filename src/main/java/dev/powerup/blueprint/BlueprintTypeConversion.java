package dev.powerup.blueprint;

public record BlueprintTypeConversion(String sourceType, String targetType, boolean lossy) {
    public BlueprintTypeConversion {
        if (!BlueprintTypeIdentifier.isValid(sourceType, 256)
                || !BlueprintTypeIdentifier.isValid(targetType, 256)) {
            throw new IllegalArgumentException("Conversion types must be valid type identifiers");
        }
        if (sourceType.equals(targetType)) {
            throw new IllegalArgumentException("A conversion must change the type identifier");
        }
    }
}
