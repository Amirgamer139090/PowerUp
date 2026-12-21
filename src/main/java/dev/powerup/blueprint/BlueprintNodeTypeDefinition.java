package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record BlueprintNodeTypeDefinition(BlueprintTypeIdentifier typeId, BlueprintVersion version,
                                          String displayName, String description, BlueprintNodeCategory category,
                                          BlueprintNodeBehavior behavior, List<BlueprintPinDefinition> inputPins,
                                          List<BlueprintPinDefinition> outputPins,
                                          BlueprintMetadata configurationSchema, BlueprintMetadata metadata) {
    private static final int MAX_DISPLAY_NAME = 128;
    private static final int MAX_DESCRIPTION = 1_024;
    private static final int MAX_SCHEMA_ENTRIES = 64;
    private static final int MAX_METADATA_ENTRIES = 64;

    public BlueprintNodeTypeDefinition {
        Objects.requireNonNull(typeId, "typeId");
        if (!typeId.isValid() || !typeId.isNamespaced()) {
            throw new IllegalArgumentException("Node type identifiers must be valid and namespaced");
        }
        Objects.requireNonNull(version, "version");
        if (!version.isValid()) {
            throw new IllegalArgumentException("Invalid node definition version");
        }
        requireText(displayName, MAX_DISPLAY_NAME, "displayName");
        requireText(description, MAX_DESCRIPTION, "description");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(behavior, "behavior");
        inputPins = immutablePins(inputPins, "inputPins");
        outputPins = immutablePins(outputPins, "outputPins");
        Set<String> pinIds = new HashSet<>();
        for (BlueprintPinDefinition pin : inputPins) {
            if (!pinIds.add(pin.id().value())) {
                throw new IllegalArgumentException("Duplicate pin definition identifier");
            }
        }
        for (BlueprintPinDefinition pin : outputPins) {
            if (!pinIds.add(pin.id().value())) {
                throw new IllegalArgumentException("Duplicate pin definition identifier");
            }
        }
        Objects.requireNonNull(configurationSchema, "configurationSchema");
        Objects.requireNonNull(metadata, "metadata");
        validateSchema(configurationSchema);
        validateMetadata(metadata);
    }

    public List<BlueprintPinDefinition> pins() {
        List<BlueprintPinDefinition> all = new ArrayList<>(inputPins.size() + outputPins.size());
        all.addAll(inputPins);
        all.addAll(outputPins);
        all.sort(Comparator.comparing(pin -> pin.id().value()));
        return List.copyOf(all);
    }

    public Optional<BlueprintPinDefinition> pin(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return pins().stream().filter(pin -> pin.id().value().equals(id)).findFirst();
    }

    private static List<BlueprintPinDefinition> immutablePins(List<BlueprintPinDefinition> pins, String name) {
        Objects.requireNonNull(pins, name);
        List<BlueprintPinDefinition> copy = new ArrayList<>(pins.size());
        for (BlueprintPinDefinition pin : pins) {
            copy.add(Objects.requireNonNull(pin, name));
        }
        copy.sort(Comparator.comparing(pin -> pin.id().value()));
        return List.copyOf(copy);
    }

    private static void validateSchema(BlueprintMetadata schema) {
        if (schema.entries().size() > MAX_SCHEMA_ENTRIES) {
            throw new IllegalArgumentException("Too many configuration schema entries");
        }
        for (var entry : schema.entries().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || key.isBlank() || key.length() > 256 || containsControl(key)
                    || !BlueprintTypeIdentifier.isValid(value, 256)) {
                throw new IllegalArgumentException("Invalid configuration schema entry");
            }
        }
    }

    private static void validateMetadata(BlueprintMetadata metadata) {
        if (metadata.entries().size() > MAX_METADATA_ENTRIES) {
            throw new IllegalArgumentException("Too many node definition metadata entries");
        }
        for (var entry : metadata.entries().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || key.isBlank() || key.length() > 256 || value == null || value.length() > 4_096
                    || containsControl(key) || containsControl(value)) {
                throw new IllegalArgumentException("Invalid node definition metadata entry");
            }
        }
    }

    private static void requireText(String value, int maximum, String name) {
        if (value == null || value.isBlank() || value.length() > maximum || containsControl(value)) {
            throw new IllegalArgumentException("Invalid " + name);
        }
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
