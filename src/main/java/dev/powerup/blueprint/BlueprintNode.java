package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record BlueprintNode(BlueprintIdentifier id, String nodeType, BlueprintVersion nodeTypeVersion,
                            BlueprintPosition position, BlueprintMetadata metadata, List<BlueprintPin> pins) {
    public BlueprintNode {
        Objects.requireNonNull(pins, "pins");
        List<BlueprintPin> copy = new ArrayList<>(pins.size());
        for (BlueprintPin pin : pins) {
            copy.add(Objects.requireNonNull(pin, "pins"));
        }
        copy.sort(Comparator.comparing((BlueprintPin pin) -> pin.id() == null ? null : pin.id().value(),
                Comparator.nullsFirst(String::compareTo)));
        pins = List.copyOf(copy);
    }
}
