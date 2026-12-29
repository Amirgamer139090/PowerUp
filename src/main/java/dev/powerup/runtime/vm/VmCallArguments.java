package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.List;
import java.util.Objects;

final class VmCallArguments {
    record Keyword(String name, Value value) {
        Keyword {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
        }
    }

    private final List<Value> positional;
    private final List<Keyword> keywords;

    private VmCallArguments(List<Value> positional, List<Keyword> keywords) {
        this.positional = List.copyOf(Objects.requireNonNull(positional, "positional"));
        this.keywords = List.copyOf(Objects.requireNonNull(keywords, "keywords"));
    }

    static VmCallArguments positional(List<Value> positional) {
        return new VmCallArguments(positional, List.of());
    }

    static VmCallArguments of(List<Value> positional, List<Keyword> keywords) {
        return new VmCallArguments(positional, keywords);
    }

    List<Value> positional() {
        return positional;
    }

    List<Keyword> keywords() {
        return keywords;
    }

    long totalCount() {
        return (long) positional.size() + keywords.size();
    }
}
