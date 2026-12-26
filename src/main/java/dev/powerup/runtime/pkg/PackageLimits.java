package dev.powerup.runtime.pkg;

public record PackageLimits(long maxArchiveBytes, long maxFileBytes, long maxManifestBytes, int maxFiles,
                            int maxDependencies, int maxDependencyDepth, long maxResolverWork, int maxCandidates,
                            long maxLockfileBytes, long maxStagingBytes, long maxInstalledBytes, int maxPackages,
                            int maxExports, int maxTextBytes) {
    public PackageLimits {
        if (maxArchiveBytes <= 0 || maxFileBytes <= 0 || maxManifestBytes <= 0 || maxFiles <= 0
                || maxDependencies < 0 || maxDependencyDepth <= 0 || maxResolverWork <= 0 || maxCandidates <= 0
                || maxLockfileBytes <= 0 || maxStagingBytes <= 0 || maxInstalledBytes <= 0 || maxPackages <= 0
                || maxExports <= 0 || maxTextBytes <= 0) {
            throw new IllegalArgumentException("Invalid package limits");
        }
    }

    public static PackageLimits defaults() {
        return new PackageLimits(1_048_576, 262_144, 65_536, 128, 32, 16, 10_000, 256,
                262_144, 2_097_152, 1_048_576, 128, 64, 1_024);
    }
}
