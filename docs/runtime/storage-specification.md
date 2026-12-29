# Power Up! persistent storage and checkpoints

> **Status:** implemented as a JDK-only persistence subsystem for verified PBC v1.0 modules, bounded persistent values, VM/scheduler/device checkpoint records, host-side device storage bindings, the M20 `BPG1` Blueprint graph format, the M24 computer virtual filesystem, the Stage 10 synchronous `powerup.file` text API, and the Stage 11 checksummed package database and lockfiles. The file backend is a synchronous host/test backend rooted at a caller-controlled directory. NeoForge computer storage uses bounded in-memory/NBT persistence; asynchronous tick-budgeted I/O, binary guest buffers, real device side-effect recovery, and disk swapping remain deferred. See [the virtual filesystem and shell contract](virtual-filesystem.md).

## 1. Disk-first principles

- Source programs and compiled bytecode are persistent artifacts; loading is explicit and lazy.
- Active execution state occupies RAM. The runtime does not retain every stored program in memory and does not swap active VM objects to disk.
- Storage identifiers are namespaced and normalized at the storage boundary. Guest code never receives host paths or Java filesystem APIs.
- Reads, writes, listings, graph decoding, and checkpoint restoration have explicit byte, object, record, and work limits.
- Stored records are untrusted input. Decoding and checksum validation do not replace PBC verification or checkpoint graph validation.
- CRC-32 detects accidental corruption; it is not authentication or protection against malicious modification.

## 2. Implemented artifacts and formats

| Artifact | Implementation |
| --- | --- |
| PBC v1.0 | `PbcCodec`, `PbcEncoder`, and `PbcDecoder` provide deterministic big-endian encoding, strict UTF-8, section/offset/count checks, CRC-32 validation, optional-section retention, and verifier integration. |
| Storage records | `FileStorageBackend` writes versioned `PKSR` records with `PKSE` footers, payload CRCs, generations, quotas, and bounded metadata/listing. |
| Program repository | `ProgramRepository` stores verified modules, lazily loads and re-verifies them, atomically replaces generations, deletes records, and lists bounded pages. |
| Persistent guest data | `PersistentDataCodec` implements the versioned `PDG1` graph format for None, booleans, integers, floats, strings, lists, dictionaries, and ranges. Dense reference IDs preserve sharing and cycles. |
| VM checkpoints | `VmCheckpointCodec` implements the versioned `VMCKPT1` envelope and an explicit graph of values, frames, cells, capture environments, closures, built-ins, iterators, exception regions, and pending state. |
| Scheduler checkpoints | `SchedulerCheckpoint` implements the versioned `VMSCHCK1` envelope with task ID, READY/WAITING state, deadline, instruction count, scheduler logical time, and the VM payload. |
| Device checkpoints | `DeviceCheckpointCodec` and `DeviceCheckpointManager` implement versioned `DVCKPT1` records with stable IDs, capability IDs, usage counters, and opaque scheduler checkpoint bytes. |
| Checkpoint storage | `CheckpointStore` stores opaque VM, scheduler, and device checkpoint records in the `checkpoint` namespace with size limits and restore delegation. |
| Blueprint graphs | `BlueprintGraphCodec` implements the separate deterministic, bounded `BPG1` graph format with CRC checks and strict/editing validation paths; `BlueprintGraphRepository` stores records at `data/blueprint/<graphId>` with generation checks. |
| Computer virtual filesystem | `ComputerFileSystem`, `VirtualPath`, and `VirtualEntry` implement isolated virtual directories/files over existing storage records; `/programs/*.pbc` reuse verified `ProgramRepository` records. New flat `v1` records coexist with legacy hierarchical records. |
| Package database and lockfiles | Stage 11 `PackageManager` stores one checksummed `PUPD` database at `/system/packages/database.bin`, containing deterministic lockfile and archive records. |
| Guest file API | `powerup.file` provides task-owned opaque handles, UTF-8 text read/write/seek/tell/flush/close, and confined directory/metadata operations through `StorageDeviceAdapter`. |
| Native source files | M25 `.pys` files use the same VFS records and revision-checked writes; verified `.pbc` artifacts continue to use `ProgramRepository`. |
| Replaceable OS images | M26 stores bounded SHA-256-checked package slots and an atomically replaced active descriptor below `/system/os`, separately from user data; see [the OS contract](operating-system.md). |

New VFS records use a flat `v1` + Base64URL encoding of the complete virtual path when representable within the existing storage identifier bounds. This prevents nested directory records from colliding with host directories in `FileStorageBackend`. Legacy hierarchical records remain readable, listable, and updatable; updates reuse the existing record ID, and duplicate old/new representations are rejected as corrupt. `FileStorageBackend` also rejects symbolic-link path components and symlink entries during scans so a pre-positioned link cannot escape its storage root.

The Stage 10 guest API maps each program's `/data` root to `data/programs/<programId>`. It checks projected per-program subtree usage against the adapter's device storage profile, while the backend independently enforces the whole-computer quota. Writes use the existing generation-checked atomic replacement protocol. The API is synchronous UTF-8 text only; it does not change PBC or checkpoint formats.

No Java native serialization, reflection-based object-graph traversal, arbitrary class loading, or Java class-name restoration instructions are used.

## 3. Persistent value graphs

`PDG1` uses explicit type tags, checked lengths, dense reference IDs, and a CRC-protected payload. Lists and dictionaries are reconstructed without recursive Java serialization; self-references, mutual references, shared children, and cycles are supported within the configured object and byte limits. Dictionary keys retain the runtime's allowed key types. Frames, operand stacks, cells, closures, iterators, host objects, and other VM-internal objects are not ordinary persistent guest data.

Unsupported values and inconsistent graphs are rejected with structured storage diagnostics. Encoding is deterministic for the same graph and limits.

## 4. Blueprint graph records

`BPG1` is independent of PBC v1.0 and does not alter its header, instructions, verifier, or codec. It deterministically encodes graph identity/version, metadata, sorted nodes/pins/connections, positions, and bounded UTF-8 values with header, payload, and footer CRC-32 checks. The default record/network budget is 16,000 bytes; node, connection, pin, metadata, string, and position limits are enforced before publication.

The repository uses the existing storage generations for optimistic concurrency. Strict decoding is used for compilation. The explicit editing decoder permits only `BLUEPRINT_REQUIRED_INPUT_MISSING` diagnostics so incomplete drafts can be saved and reloaded; unknown types, malformed references, invalid directions/types, duplicate IDs, and other structural or cardinality errors remain rejected. Compile requests always use strict validation and the M19/existing compiler/PBC verifier.

Computer block entities persist these records through `ComputerStorageBackend` and bounded `PCDS` NBT serialization. A graph save marks the block entity dirty. Corrupt or unsupported records produce structured open/reload diagnostics and are never executed. No host filesystem or asynchronous disk operation is introduced on the Minecraft tick path.

## 5. Checkpoint safe points and compatibility

A VM checkpoint is available only for a scheduler-controlled, non-terminal session at a stable suspension boundary. Quantum-exhausted and voluntarily yielded sessions are eligible when no cancellation or exception transition is in progress. `RUNNING`, terminal, cancelled, cancellation-in-progress, and mid-transition states are rejected.

The checkpoint graph preserves the current function and instruction position, call-frame order, locals and initialization flags, operand stacks, cells, capture environments, closures, built-in cache, active iterators and modification counters, globals, constants, pending returns, pending exceptions, exception origins, and pending `finally` actions. Object identity and sharing are preserved through explicit graph references; numeric identities are allocated by the new runtime rather than restored as host object identities.

`VMCKPT1` contains a SHA-256 hash of the canonical PBC encoding and a SHA-256 hash of the execution-profile description. Restoration verifies and canonically encodes the supplied module, checks both hashes, validates every graph reference and frame/region relationship, rechecks resource limits, and only then publishes a session. A failed restore creates no executable partial session.

Scheduler records additionally preserve task identity, READY or WAITING state, logical deadline, instruction count, and scheduler logical time. Restoration into a non-fresh scheduler requires the same logical-time base. A fresh scheduler adopts the checkpoint time. Duplicate task IDs, capacity exhaustion, invalid deadlines, incompatible modules/profiles, and corrupt records are rejected before task publication.

Device checkpoint records preserve stable program/device IDs, effective capability identifiers, API version, scheduler time, and device usage counters; they never contain live adapters or Java references. Device storage calls use program-owned `data/<programId>/...` keys and the same persistent-data and atomic-write validation. Restore re-resolves devices and rechecks current permissions, availability, ownership, API compatibility, and quotas. Pending device operations are rejected.

## 6. Atomic writes and recovery

`FileStorageBackend` uses this protocol for replacement:

1. Validate the identifier, generation, quota, and complete payload.
2. Write a new temporary record and force its file channel.
3. Read and validate the temporary record before publication.
4. Move the previous valid record to a backup when replacing.
5. Publish the fully written temporary record with a file move where supported.
6. Remove the backup after successful publication; explicit `recover()` validates and reconciles backups and temporary records after an interrupted operation.

A valid newer generation can be recovered from a temporary or backup record; invalid or stale artifacts are discarded deterministically. A failed replacement restores the previous valid record when possible. The Stage 11 package database uses the same protocol as one generation-checked record. A complete new database is encoded and verified before publication; handled failures compensate to the previous bytes where possible, and crash recovery reconciles temporary/backup records without exposing partial package state. See [the package contract](packages.md).

The backend does not run recovery in a background thread and does not claim durability beyond the host filesystem behavior tested by the unit tests.

## 7. Quotas, bounds, and deferred work

`StorageProfile` bounds record/checkpoint/metadata/read/write sizes, quota bytes, list pages, and record counts. `VmCheckpointProfile` independently bounds checkpoint bytes, graph objects, and graph work. `DeviceQuota` separately bounds per-task device operations, work, payloads, messages, and storage transferred bytes. Identifier validation rejects traversal, reserved namespaces, invalid segments, and oversized names.

The NeoForge computer integration implements `ComputerStorageBackend` (`dev.powerup.integration.neoforge`), an in-memory `StorageBackend` with generations, per-record and whole-store CRCs, quotas, pagination, and bounded versioned serialization (`PCDS`, version 1). Computer block entities persist programs, device data, checkpoints, and `BPG1` Blueprint graphs through this backend in block-entity NBT with size budgets; malformed or corrupted data is rejected instead of trusted. No host filesystem is used on the Minecraft tick path.

The following remain deferred: background storage threads or executors, asynchronous host callbacks and asynchronous file I/O, binary guest buffers, real device/robot/network adapters, persistent device-operation records, automatic disk swapping, and cross-program capability grants. Host-side device contracts and the deterministic test adapter are implemented. The synchronous file backend is suitable for deterministic tests and host-driven use, not a claim of non-blocking Minecraft integration.
