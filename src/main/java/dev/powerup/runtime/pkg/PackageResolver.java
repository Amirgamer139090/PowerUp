package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class PackageResolver {
    public record Requirement(PackageId id, VersionConstraint constraint) {
        public Requirement {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(constraint, "constraint");
        }
    }

    private final PackageLimits limits;

    public PackageResolver(PackageLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public List<PackageCandidate> resolve(PackageId root, VersionConstraint constraint,
                                          List<PackageCandidate> candidates) {
        return resolve(List.of(new Requirement(root, constraint)), candidates);
    }

    public List<PackageCandidate> resolve(List<Requirement> roots, List<PackageCandidate> candidates) {
        Objects.requireNonNull(roots, "roots");
        Objects.requireNonNull(candidates, "candidates");
        if (candidates.size() > limits.maxCandidates()) {
            throw new PackageException("PACKAGE_CANDIDATE_LIMIT", "Package candidate budget exceeded");
        }
        Map<PackageId, List<PackageCandidate>> grouped = group(candidates);
        State state = new State(grouped);
        if (!solve(roots, 0, state)) {
            List<PackageDiagnostic> diagnostics = new ArrayList<>();
            if (state.missing != null) {
                diagnostics.add(new PackageDiagnostic("PACKAGE_DEPENDENCY_MISSING", state.missing));
            }
            if (state.conflict != null) {
                diagnostics.add(new PackageDiagnostic("PACKAGE_VERSION_CONFLICT", state.conflict));
            }
            if (diagnostics.isEmpty()) {
                diagnostics.add(new PackageDiagnostic("PACKAGE_RESOLUTION_FAILED", "Dependencies could not be resolved"));
            }
            throw new PackageException(diagnostics);
        }
        return List.copyOf(state.selected.values());
    }

    private Map<PackageId, List<PackageCandidate>> group(List<PackageCandidate> candidates) {
        Map<PackageId, List<PackageCandidate>> grouped = new TreeMap<>();
        for (PackageCandidate candidate : candidates) {
            Objects.requireNonNull(candidate, "candidate");
            PackageArchive archive = candidate.archive();
            validateArchive(archive);
            grouped.computeIfAbsent(archive.manifest().id(), ignored -> new ArrayList<>()).add(candidate);
        }
        for (Map.Entry<PackageId, List<PackageCandidate>> entry : grouped.entrySet()) {
            List<PackageCandidate> values = entry.getValue();
            values.sort(Comparator.comparing((PackageCandidate candidate) -> candidate.archive().manifest().version())
                    .reversed().thenComparing(candidate -> candidate.archive().hash())
                    .thenComparing(PackageCandidate::source));
            for (int index = 1; index < values.size(); index++) {
                PackageCandidate previous = values.get(index - 1);
                PackageCandidate current = values.get(index);
                if (previous.archive().manifest().version().equals(current.archive().manifest().version())) {
                    if (!previous.archive().hash().equals(current.archive().hash())) {
                        throw new PackageException("PACKAGE_AMBIGUOUS_CANDIDATE",
                                "Multiple archives have the same package ID and version");
                    }
                    values.remove(index);
                    index--;
                }
            }
            if (values.size() > limits.maxCandidates()) {
                throw new PackageException("PACKAGE_CANDIDATE_LIMIT", "Package candidate budget exceeded");
            }
        }
        return grouped;
    }

    private void validateArchive(PackageArchive archive) {
        if (archive.entries().size() > limits.maxFiles() || archive.manifest().dependencies().size() > limits.maxDependencies()
                || archive.manifest().exports().size() > limits.maxExports()) {
            throw new PackageException("PACKAGE_LIMIT_EXCEEDED", "Package metadata exceeds resolver limits");
        }
        PackageArchiveCodec.encode(archive, limits);
    }

    private boolean solve(List<Requirement> requirements, int depth, State state) {
        charge(state);
        if (depth > limits.maxDependencyDepth()) {
            throw new PackageException("PACKAGE_DEPENDENCY_DEPTH", "Package dependency graph exceeds its depth limit");
        }
        if (requirements.isEmpty()) {
            return true;
        }
        Requirement requirement = requirements.getFirst();
        List<Requirement> remaining = requirements.subList(1, requirements.size());
        if (state.visiting.contains(requirement.id())) {
            throw new PackageException("PACKAGE_DEPENDENCY_CYCLE",
                    "Dependency cycle involves " + requirement.id().value());
        }
        PackageCandidate selected = state.selected.get(requirement.id());
        if (selected != null) {
            if (!requirement.constraint().matches(selected.archive().manifest().version())) {
                state.conflict = "Selected " + requirement.id().value() + " does not satisfy "
                        + requirement.constraint();
                return false;
            }
            return solve(remaining, depth, state);
        }
        List<PackageCandidate> candidates = state.candidates.get(requirement.id());
        if (candidates == null || candidates.isEmpty()) {
            state.missing = "Missing dependency " + requirement.id().value() + " (" + requirement.constraint() + ")";
            return false;
        }
        boolean matched = false;
        for (PackageCandidate candidate : candidates) {
            charge(state);
            if (!requirement.constraint().matches(candidate.archive().manifest().version())) {
                continue;
            }
            matched = true;
            Map<PackageId, PackageCandidate> selectedBefore = new LinkedHashMap<>(state.selected);
            java.util.Set<PackageId> visitingBefore = new java.util.HashSet<>(state.visiting);
            state.selected.put(requirement.id(), candidate);
            state.visiting.add(requirement.id());
            List<Requirement> dependencies = new ArrayList<>();
            for (PackageDependency dependency : candidate.archive().manifest().dependencies()) {
                dependencies.add(new Requirement(dependency.id(), dependency.constraint()));
            }
            boolean resolved = solve(dependencies, depth + 1, state);
            if (resolved) {
                state.visiting.remove(requirement.id());
                if (solve(remaining, depth, state)) {
                    return true;
                }
            }
            state.selected.clear();
            state.selected.putAll(selectedBefore);
            state.visiting.clear();
            state.visiting.addAll(visitingBefore);
        }
        if (matched) {
            state.conflict = "No candidate satisfies dependencies of " + requirement.id().value();
        }
        return false;
    }

    private void charge(State state) {
        state.work++;
        if (state.work > limits.maxResolverWork()) {
            throw new PackageException("PACKAGE_RESOLVER_LIMIT", "Package resolver work budget exceeded");
        }
    }

    private static final class State {
        private final Map<PackageId, List<PackageCandidate>> candidates;
        private final Map<PackageId, PackageCandidate> selected = new LinkedHashMap<>();
        private final java.util.Set<PackageId> visiting = new java.util.HashSet<>();
        private long work;
        private String missing;
        private String conflict;

        private State(Map<PackageId, List<PackageCandidate>> candidates) {
            this.candidates = candidates;
        }
    }
}
