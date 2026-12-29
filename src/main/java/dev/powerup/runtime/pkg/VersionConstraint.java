package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class VersionConstraint {
    public record Predicate(String operator, SemanticVersion version) {
        public Predicate {
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(version, "version");
        }
    }

    private final List<Predicate> predicates;

    private VersionConstraint(List<Predicate> predicates) {
        this.predicates = List.copyOf(predicates);
    }

    public static VersionConstraint any() {
        return new VersionConstraint(List.of());
    }

    public static VersionConstraint exact(SemanticVersion version) {
        return new VersionConstraint(List.of(new Predicate("=", Objects.requireNonNull(version))));
    }

    public static VersionConstraint parse(String input) {
        Objects.requireNonNull(input, "input");
        String value = input.trim();
        if (value.isEmpty() || value.length() > 512) {
            throw new IllegalArgumentException("Invalid version constraint");
        }
        if (value.equals("*") || value.equalsIgnoreCase("x")) {
            return any();
        }
        String[] terms = value.split("[,\\s]+");
        List<Predicate> predicates = new ArrayList<>();
        for (String term : terms) {
            if (term.isEmpty()) {
                continue;
            }
            predicates.addAll(parseTerm(term));
        }
        if (predicates.isEmpty()) {
            return any();
        }
        return new VersionConstraint(predicates);
    }

    private static List<Predicate> parseTerm(String term) {
        String operator = "=";
        String version = term;
        for (String candidate : List.of(">=", "<=", "!=", "==", ">", "<", "=", "^", "~")) {
            if (term.startsWith(candidate)) {
                operator = candidate.equals("==") ? "=" : candidate;
                version = term.substring(candidate.length());
                break;
            }
        }
        if (version.isEmpty()) {
            throw new IllegalArgumentException("Version constraint is missing a version");
        }
        if (operator.equals("=") && version.contains("x") || operator.equals("=") && version.contains("X")
                || operator.equals("=") && version.contains("*")) {
            return wildcard(version);
        }
        SemanticVersion parsed = SemanticVersion.parse(version);
        return switch (operator) {
            case "=", "!=", ">", ">=", "<", "<=" -> List.of(new Predicate(operator, parsed));
            case "^" -> caret(parsed);
            case "~" -> List.of(new Predicate(">=", parsed),
                    new Predicate("<", new SemanticVersion(parsed.major(), parsed.minor() + 1, 0)));
            default -> throw new IllegalArgumentException("Unsupported version constraint");
        };
    }

    private static List<Predicate> wildcard(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length < 1 || parts.length > 3) {
            throw new IllegalArgumentException("Invalid wildcard version constraint");
        }
        int specified = 0;
        for (String part : parts) {
            if (part.equals("*") || part.equalsIgnoreCase("x")) {
                break;
            }
            if (part.isEmpty()) {
                throw new IllegalArgumentException("Invalid wildcard version constraint");
            }
            specified++;
        }
        if (specified == 0) {
            return List.of();
        }
        if (specified < parts.length) {
            for (int index = specified; index < parts.length; index++) {
                if (!parts[index].equals("*") && !parts[index].equalsIgnoreCase("x")) {
                    throw new IllegalArgumentException("Wildcard must be the final version component");
                }
            }
        }
        long major = specified > 0 ? SemanticVersion.parse(parts[0] + ".0.0").major() : 0;
        long minor = specified > 1 ? SemanticVersion.parse("0." + parts[1] + ".0").minor() : 0;
        long patch = specified > 2 ? SemanticVersion.parse("0.0." + parts[2]).patch() : 0;
        SemanticVersion lower = new SemanticVersion(major, minor, patch);
        if (specified == 1) {
            return List.of(new Predicate(">=", lower), new Predicate("<", new SemanticVersion(major + 1, 0, 0)));
        }
        if (specified == 2) {
            return List.of(new Predicate(">=", lower), new Predicate("<", new SemanticVersion(major, minor + 1, 0)));
        }
        return List.of(new Predicate("=", lower));
    }

    private static List<Predicate> caret(SemanticVersion version) {
        SemanticVersion upper;
        if (version.major() > 0) {
            upper = new SemanticVersion(version.major() + 1, 0, 0);
        } else if (version.minor() > 0) {
            upper = new SemanticVersion(0, version.minor() + 1, 0);
        } else {
            upper = new SemanticVersion(0, 0, version.patch() + 1);
        }
        return List.of(new Predicate(">=", version), new Predicate("<", upper));
    }

    public boolean matches(SemanticVersion version) {
        Objects.requireNonNull(version, "version");
        for (Predicate predicate : predicates) {
            int comparison = version.compareTo(predicate.version());
            boolean matches = switch (predicate.operator()) {
                case "=" -> comparison == 0;
                case "!=" -> comparison != 0;
                case ">" -> comparison > 0;
                case ">=" -> comparison >= 0;
                case "<" -> comparison < 0;
                case "<=" -> comparison <= 0;
                default -> throw new IllegalStateException("Unknown version operator");
            };
            if (!matches) {
                return false;
            }
        }
        return true;
    }

    public List<Predicate> predicates() {
        return predicates;
    }

    @Override
    public String toString() {
        if (predicates.isEmpty()) {
            return "*";
        }
        return String.join(" ", predicates.stream().map(predicate -> predicate.operator() + predicate.version().toString()).toList());
    }
}
