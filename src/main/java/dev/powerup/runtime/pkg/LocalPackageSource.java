package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class LocalPackageSource implements PackageSource {
    private final String id;
    private final List<PackageArchive> archives;

    public LocalPackageSource(String id, List<PackageArchive> archives) {
        this.id = validateId(id);
        Objects.requireNonNull(archives, "archives");
        List<PackageArchive> copy = new ArrayList<>(archives);
        copy.sort(Comparator.comparing((PackageArchive archive) -> archive.manifest().id())
                .thenComparing(archive -> archive.manifest().version())
                .thenComparing(PackageArchive::hash));
        for (int index = 0; index < copy.size(); index++) {
            if (index > 0) {
                PackageArchive previous = copy.get(index - 1);
                PackageArchive current = copy.get(index);
                if (previous.manifest().id().equals(current.manifest().id())
                        && previous.manifest().version().equals(current.manifest().version())) {
                    throw new IllegalArgumentException("Ambiguous local package candidates");
                }
            }
        }
        this.archives = List.copyOf(copy);
    }

    public static LocalPackageSource of(String id, List<PackageArchive> archives) {
        return new LocalPackageSource(id, archives);
    }

    public static LocalPackageSource empty() {
        return new LocalPackageSource("local", List.of());
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public List<PackageArchive> list() {
        return archives;
    }

    private static String validateId(String id) {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > 256) {
            throw new IllegalArgumentException("Invalid package source identity");
        }
        for (int index = 0; index < id.length(); index++) {
            if (Character.isISOControl(id.charAt(index))) {
                throw new IllegalArgumentException("Invalid package source identity");
            }
        }
        return id;
    }
}
