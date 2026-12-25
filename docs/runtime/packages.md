# Package management (Stage 11)

> **Status:** implemented in the platform-independent runtime core and connected to the existing computer VFS, storage backend, module loader, VM, and capability-checked device bridge. Stage 11 uses local/offline sources only. HTTP clients, remote registries, network downloads, PBC opcode changes, and PBC section/version changes are intentionally excluded.

## 1. Architecture

`dev.powerup.runtime.pkg` contains the package model, deterministic codecs, semantic-version and constraint handling, bounded resolver, lockfile/database formats, offline sources, and `PackageManager`. The manager does not create a second runtime, module loader, VM, or storage backend.

The installed state is one checksummed `PUPD` database record at the reserved virtual path `/system/packages/database.bin`. The record contains a deterministic lockfile and every installed archive. `ComputerFileSystem.writeRevised` publishes a completely encoded new database with the existing generation check and atomic storage protocol. Readers see either the previous complete database or the new complete database, never a partially installed package.

`PackageModuleLoader` decorates the existing `VmModuleLoader`. It reads only the committed database, delegates unknown and protected names to the existing loader, and uses the existing lexer/parser/compiler or PBC decoder when an import is requested. Installation never executes package code.

## 2. Package archive and manifest

### 2.1 Deterministic archive

`PackageArchiveCodec` writes a version-1 `PUPK` binary archive:

1. Magic, format version, flags, manifest byte length, and entry count.
2. A strict UTF-8 JSON manifest.
3. Entries sorted by relative path. Each entry contains path length, content length, path bytes, content bytes, and the SHA-256 hash of the content.
4. A SHA-256 footer over every preceding archive byte.

The archive hash stored in a lockfile is SHA-256 of the complete archive, including its footer. Encoding is deterministic for the same manifest and entries. Decoding rejects truncation, trailing data, duplicate paths, invalid hashes, unsupported versions, malformed UTF-8, excessive sizes, and inconsistent metadata.

Entry paths are relative and canonical. Absolute paths, empty or repeated segments, `.` and `..`, backslashes, drive/UNC forms, colons, control characters, and unpaired Unicode surrogates are rejected. There is no host-filesystem extraction or path resolution.

### 2.2 Manifest

The JSON manifest has exactly these fields; unknown or missing fields are rejected:

| Field | Meaning |
| --- | --- |
| `format` | Package format version, currently `1`. |
| `id` | Canonical package identifier. |
| `name` | Display name. |
| `version` | Semantic version. |
| `description`, `maintainer` | Bounded metadata strings. |
| `entry` | Exported entry module name. |
| `runtime` | Required API major/minor and inclusive Power Up! version range. |
| `dependencies` | Package ID and version constraint records. |
| `exports` | Module names exposed by the package. |
| `files` | Relative entry path to lowercase SHA-256 hash. |

A module named `example.tools` maps to exactly one of `example/tools.pu` or `example/tools.pbc`. Supplying both is ambiguous and rejected. The entry module must be exported, and every exported module must have a corresponding entry. Standard-library and `powerup` names are protected. Duplicate dependencies, exports, IDs, and ambiguous candidates are rejected.

## 3. Versions and dependency resolution

`SemanticVersion` implements SemVer 2.0 precedence, including prerelease identifiers; build metadata is retained but does not affect precedence. Numeric identifiers have strict leading-zero rules.

Constraints support:

- Exact versions: `1.2.3`, `=1.2.3`.
- Comparisons and bounded ranges: `>=1.0.0 <2.0.0`, including comma-separated terms.
- Compatible ranges: `^1.2.3` and `~1.2.3`.
- Wildcards: `1.x`, `1.2.x`, and `*`.
- Exclusion: `!=1.2.3`.

The resolver uses deterministic backtracking. Candidates are ordered by descending semantic version, then archive hash and source identity. It supports transitive dependencies and diamond graphs, selects one installed version per package, and reports missing dependencies, version conflicts, dependency cycles, ambiguous candidates, and runtime incompatibility with structured diagnostics. Resolver work, graph depth, candidate count, dependency count, and package count are bounded.

## 4. Offline sources and installation

Hosts provide `PackageSource` implementations:

- `LocalPackageSource` is an immutable in-memory offline collection.
- `VfsPackageSource` reads bounded `.pkg` files from a caller-selected `/data` or `/packages` virtual directory. It does not use host paths.

Installation validates the archive, manifest, hashes, runtime compatibility, dependency graph, export ownership, and storage budget before publication. The complete new database is staged in memory and then published through the existing VFS generation-checked write. No package code is compiled or executed by the installer.

Handled write/verification failures trigger storage recovery and compensation to the previous database bytes when possible. A process crash can leave temporary/backup records; `recover()` reconciles them using the existing storage protocol. Crash recovery may roll forward to a valid complete new database or restore the previous complete database, but never exposes a partial one.

Upgrades replace the single installed version. Removal is rejected while another installed package depends on the target. Installation never writes program repository records or unrelated VFS files.

## 5. Lockfiles

`PackageLockfileCodec` reads and writes deterministic JSON lockfiles containing:

- Lockfile format and source identity.
- Runtime compatibility information.
- Exact package versions and archive hashes.
- Per-package source, format, runtime, exports, and exact dependency edges.

`PackageManager.lockfile()` and `lockfileBytes()` expose the current deterministic lockfile to host code. `installLocked` requires every exact archive, version, hash, source-compatible graph edge, and runtime requirement to be available; missing or modified content is rejected. `install`/`update` with an explicit constraint performs a deliberate dependency update and generates a new lockfile. Strict decoding rejects duplicate packages, missing graph nodes, cycles, unknown fields, invalid hashes, and incompatible metadata.

## 6. Module loading and guest API

Installed exports are available through the existing import pipeline. Package/package and package/delegate collisions are errors rather than silently ambiguous imports. Protected standard-library names always retain their existing behavior. New imports after removal or upgrade use the current committed database; already initialized VM module states are not partially reconstructed.

The read-only guest module is `powerup.package`:

| Operation | Result |
| --- | --- |
| `list()` | Sorted list of installed package IDs. |
| `inspect(id)` | Package metadata dictionary, including exact version, hash, dependencies, exports, and source identity. |
| `verify(id)` | Dictionary with `valid`, package identity/hash, or a safe error code. |

These operations require the existing `Capability.STORAGE` grant and remain subject to device operation quotas. There are no guest `install`, `remove`, `update`, or source-configuration operations. Host code alone can mutate packages through `PackageManager`. Guest values contain no host paths, Java objects, archives, or unrestricted storage handles.

## 7. Default resource limits

| Limit | Default |
| --- | ---: |
| Archive bytes | 1,048,576 |
| Individual file bytes | 262,144 |
| Manifest bytes | 65,536 |
| Files per archive | 128 |
| Dependencies per package | 32 |
| Dependency graph depth | 16 |
| Resolver work | 10,000 |
| Candidates | 256 |
| Lockfile bytes | 262,144 |
| Staged package bytes | 2,097,152 |
| Installed database bytes | 1,048,576 |
| Installed packages | 128 |
| Exports per package | 64 |
| Manifest text bytes/chars | 1,024 |

The existing `StorageProfile` and backend quota independently apply and may be lower. All external input is bounded before allocation or decoding.

## 8. Known limitations

- No HTTP, remote registry, network download, or asynchronous package I/O is implemented in Stage 11.
- Side-by-side versions of one package ID are not supported.
- Guest code cannot install, remove, update, or configure sources.
- The single database record is also bounded by the computer's existing storage profile; large package sets require a host-provided larger profile.
- Source and PBC validity is checked when an import is loaded; installation validates archive structure and integrity without executing code.
- Live Minecraft client/server package installation and interaction require a separate gameplay verification run.
