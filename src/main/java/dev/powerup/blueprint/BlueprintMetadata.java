package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BlueprintMetadata(Map<String, String> entries) {
    public BlueprintMetadata {
        Objects.requireNonNull(entries, "entries");
        List<Map.Entry<String, String>> sorted = new ArrayList<>(entries.entrySet());
        sorted.sort(Comparator.comparing((Map.Entry<String, String> entry) -> entry.getKey(),
                Comparator.nullsFirst(String::compareTo)));
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : sorted) {
            copy.put(entry.getKey(), entry.getValue());
        }
        entries = Collections.unmodifiableMap(copy);
    }

    public static BlueprintMetadata empty() {
        return new BlueprintMetadata(Map.of());
    }

    public int size() {
        return entries.size();
    }
}
