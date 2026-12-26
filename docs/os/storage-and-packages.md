# Storage, packages, installation, and lazy loading

> **Status: existing storage foundations with OS-1 firmware storage implemented; other OS layout and
> metadata remain proposed.** No partition system, mount manager, OS release format, or new package
> database is implemented by this specification.
>
> **Authoritative contracts:** ADR-F (multi-boot/storage), ADR-J (lazy loading/memory) in
> [decisions.md](decisions.md); contracts C-06/C-10 in [contracts.md](contracts.md).

## 1. Existing storage contracts to reuse

| Existing API | Actual behavior relevant to the OS |
| --- | --- |
| `StorageBackend` | Bounded `read`, `write`, `atomicReplace`, `delete`, `exists`, `metadata`, `quota`, `list`, and `recover` operations. |
| `StorageIdentifier` | Existing namespaces are only `program`, `data`, and `checkpoint`; paths and segments are bounded and validated. |
| `StorageProfile` | Bounds record/checkpoint/metadata/read/write sizes, quota bytes, list pages, and record counts. Defaults include 1 MiB records and 16 MiB quota. |
| `ComputerFileSystem` | Computer-owned virtual directories/files, reserved `/system`, `/programs`, `/data`, `/config`, `/logs`, program records, quotas and generation-checked writes. |
| `VirtualPath` | Normalized absolute virtual paths, maximum 160 characters and 68 UTF-8 bytes per segment; guest paths have stricter canonical confinement. |
| `ProgramRepository` | Stores, replaces, lists and loads verified PBC program records. |
| `StorageDeviceRouter` | Routes program/checkpoint records to the boot device and selected `/data/<componentUUID>/...` paths to other devices; tracks modeled I/O and availability. |
| `BoundedStorageBackend` | Decorates a backend with per-device profile/quota checks. |
| `PackageManager`, `PackageArchiveCodec`, `PackageManifest` | Existing offline package database, deterministic `PUPK` archives, semantic versions, dependencies, lockfiles and transactional installation. |
| `PackageModuleLoader`, `StorageModuleLoader` | Lazy module loading through the existing VM import pipeline. |
| `CheckpointStore`, `VmCheckpointCodec`, `SchedulerCheckpoint` | Stable checkpoint records with safe-point and compatibility validation. |

The current storage system does not provide raw block devices, partition tables, mount namespaces,
or arbitrary filesystem permissions. Those must be represented as bounded logical metadata and policy
over the existing backends, not as a second storage engine.

## 2. Proposed storage layout

The following layout is **proposed**. Paths under `/system/os` and `/system/packages` are existing;
all other OS-specific paths are future contracts and must fit the existing path/identifier bounds or
use bounded encoded identifiers.

| Region | Proposed records / paths | Owner and access |
| --- | --- | --- |
| Motherboard firmware region | **Implemented in OS-1:** dedicated backend with `data/firmware/active.bin`, `data/firmware/images/<imageId>.bin`, and `data/firmware/candidates/<imageId>.bin` | Firmware host/recovery metadata only; separate from ordinary OS disk and not exposed through guest `/data`. |
| Boot volume | `/system/boot/catalog.bin`, `/system/boot/loader.pbc`, recovery bootloader records | Bootloader/firmware read; owner-authorized installation; no arbitrary OS writes. |
| Legacy M26 OS slot area | `/system/os/active.bin`, `/system/os/slot0.bin`, `/system/os/slot1.bin`, optional `/system/os/*.pkg` | Existing M26 compatibility; preserved during migration. |
| OS volume per installation | `/os/<osId>/kernel.pbc`, `/os/<osId>/loader.pbc`, `/os/<osId>/drivers/...`, `/os/<osId>/services/...`, `/os/<osId>/apps/...` | Access controlled by boot entry, OS identity and volume policy. |
| Shared data volume | `/data/shared/...` and explicitly approved per-OS subvolumes | Read-only, read/write, or denied per OS; never assumed compatible across filesystems. |
| User programs/data | Existing `/programs`, `/data`, `/config`, `/logs` | Existing VFS and per-program confinement remain authoritative. |
| Package database | Existing `/system/packages/database.bin` | Existing `PackageManager`; OS release metadata must reuse or version this identity model rather than create a parallel database. |
| Checkpoints | Existing `checkpoint/...` records | Stable supported checkpoint state only; no live JVM/VM object graph shortcut. |

### Volume records

A proposed `VolumeRecord` contains:

```text
volumeId, kind, computerId, deviceComponentId (optional),
filesystemVersion, capacityBytes, quotaBytes, mountPath,
readOnly, bootable, ownerPolicy, sequence, contentHash
```

A proposed `VolumeCatalog` contains a bounded, deterministically ordered set of volume records and a
generation/sequence/hash. It is stored in the boot/system volume and updated with existing
revision-checked atomic writes. A volume record does not grant access by itself; the kernel/security
manager and host storage boundary enforce policy.

## 3. Routing and multi-device behavior

The existing `StorageDeviceRouter` is the starting point for device selection. A future volume router
may decorate it with a volume-to-device mapping, but must preserve:

- program and checkpoint records on the boot device unless an explicit compatible policy says otherwise;
- `/data/<componentUUID>/...` routing for the selected component;
- per-device capacity and quota checks;
- deterministic listing and error ordering;
- unavailable-device behavior that rejects operations without deleting committed records;
- modeled I/O cost and bounded next-tick backpressure.

Multiple storage devices have explicit selection/routing semantics. A device becoming unavailable
must not silently lose committed data or cause a different device to be treated as the same volume.

## 4. Package and OS release metadata

### 4.1 Existing formats remain authoritative

- Stage 11 uses deterministic `PUPK` archives, a strict version-1 `PackageManifest`, semantic-version
  dependency resolution, lockfiles, and one checksummed `PUPD` database at
  `/system/packages/database.bin`.
- M26 uses `OsPackage`/`OsPackageCodec` format `1`, with a bounded entry-point PBC, required
  capabilities, and SHA-256 slot records under `/system/os`.
- Existing package installation does not execute package code. Imports compile/decode and verify on
  demand through `PackageModuleLoader`.

### 4.2 Recommended OS release extension

The recommended design is a **backward-compatible versioned package manifest extension** for OS,
firmware, bootloader, kernel, driver, service, and application releases. It preserves one package
identity and dependency graph instead of creating a second package database.

A proposed OS release manifest contains:

| Field group | Fields |
| --- | --- |
| Release identity | `releaseId`, semantic version, `releaseKind` (`FIRMWARE`, `BOOTLOADER`, `KERNEL`, `DRIVER`, `SERVICE`, `APPLICATION`, `OS`), content hash and optional signature reference. |
| Compatibility | Minimum/maximum Power Up! API, PBC format requirements, target platform families, architecture, model/platform requirements. |
| Hardware | Required capabilities, optional capabilities, minimum/maximum RAM/storage, firmware capabilities and device requirements. |
| Code | Entry modules/functions, exported modules, dependency constraints, source/PBC integrity hashes. |
| Resources | Maximum RAM, instructions/tick, storage, tasks, events/messages, diagnostics and installation quota. |
| Lifecycle | Driver/service activation policy, dependencies, recovery image reference and update policy. |

The extension must have an explicit format version and strict unknown-field handling. Version 1
package manifests and M26 OS packages remain decodable. A future migration may convert a legacy M26
image into a new release record only after full validation; it must not silently rewrite the old slot.

A separate OS package database was considered and rejected because it would duplicate package IDs,
dependency resolution, lockfiles, and transactional installation. If a separate envelope is ultimately
chosen for technical reasons, it must still delegate identity/dependency/transaction policy to the
existing `PackageManager` and document the migration.

## 5. Installation and update transactions

The common installation algorithm for firmware, boot entries, OS releases, drivers, services and
applications is:

1. **Admit:** decode and validate the complete candidate, including manifest, hashes, paths, PBC,
   dependencies, hardware requirements, capabilities and resource limits.
2. **Authorize:** derive owner and permissions on the server; never trust client-supplied ownership,
   active descriptors, capability grants, or hardware claims.
3. **Plan:** resolve dependencies and select inactive slots/volumes with sufficient quota. Detect
   identity collisions and ambiguous exports before writing.
4. **Stage:** write the candidate to an inactive slot/volume with a new sequence and expected
   revisions. Do not modify the active descriptor or user data.
5. **Verify:** read back and decode/verify the staged candidate and all required metadata.
6. **Commit:** atomically replace the single active/catalog descriptor. This is the commit point.
7. **Activate/recover:** reboot or reload through the bounded lifecycle. A failure before commit leaves
   the previous active descriptor and working installation intact.

An interrupted installation can leave temporary/backup records, but recovery reconciles them using the
existing storage protocol. It never exposes a partially written active record. A failed update does
not delete the previous OS, driver, firmware, or user data.

[OS installation and multi-boot diagram](diagrams/os-installation-multiboot.md)

## 6. Lazy loading and memory boundaries

### 6.1 Module states

A proposed module lifecycle is:

```text
PERSISTENT -> VALIDATING -> LOADING -> RESOLVED -> INITIALIZED -> ACTIVE
                      |          |           |             |
                      +----------+-----------+-------------+-> FAILED
ACTIVE -> UNLOADING -> UNLOADED (only at a safe boundary with no active references)
```

| State | Storage and RAM behavior |
| --- | --- |
| `PERSISTENT` | Source/PBC/package bytes remain in storage; no guest objects are loaded. |
| `VALIDATING` | Bounded bytes are read and decoded/verified; no execution. |
| `LOADING` | Required module metadata/code is loaded into the canonical VM/module loader; usage is RAM-accounted. |
| `RESOLVED` | Verified module is available for import; dependencies are resolved deterministically. |
| `INITIALIZED` | Module top-level initialization has run in the canonical VM; retained objects remain RAM-accounted. |
| `ACTIVE` | Module is used by an executing process/service/driver; it cannot be unloaded underneath it. |
| `UNLOADING` | Stop new references and wait for safe scheduler/module boundaries. |
| `UNLOADED` | Release only module state that the existing runtime permits; persistent bytes remain unchanged. |
| `FAILED` | Keep persistent candidate for diagnosis/recovery; never execute a partial module. |

### 6.2 Stage-specific loading

- **Firmware:** executes from its dedicated firmware environment and storage region; it does not load
  the ordinary OS kernel.
- **Bootloader:** loads only the catalog and minimum selected loader/kernel components.
- **Kernel:** loads during OS startup; inactive drivers/services/applications remain on the OS volume.
- **Drivers:** load when required or when their device is initialized, subject to dependency and
  capability validation.
- **Services:** start according to `ON_BOOT`, `ON_DEMAND`, or `MANUAL` activation policy.
- **Applications/libraries:** load when launched or imported; inactive files remain persistent.

### 6.3 Explicit non-claims

The current runtime does not automatically swap arbitrary live objects to disk. Active frames,
stacks, closures, generators, modules, and retained objects remain subject to logical RAM accounting.
A module cache is bounded and cannot hide memory from `ResourceAccounting`/`ManagedHeap`. Open file
handles and unsupported execution state are not checkpointed. Storage failure must not silently turn
an active object into persistent state or destroy committed records.

## 7. Multi-OS data and recovery policies

- Each OS volume has an independent installation generation and boot entry.
- Shared data is mounted only with an explicit per-OS policy. Read-only sharing is the default for
  unfamiliar filesystems.
- OS removal requires no active users of the volume and an explicit decision about shared data and
  recovery images.
- Recovery images are separate bounded records and are not silently deleted by an OS update.
- Checkpoint restore revalidates module hashes, hardware profile fingerprints, capabilities, quotas,
  and device availability before publishing a session.

## 8. Storage/package component contract

| Contract element | Specification |
| --- | --- |
| Purpose | Persist and transactionally install firmware, boot, OS, driver, service, application, data and checkpoint records. |
| Responsibilities | Volume routing/catalog, package metadata/dependencies, atomic publication, lazy loading, quotas and recovery. |
| Dependencies | Existing `StorageBackend`, `ComputerFileSystem`, `StorageDeviceRouter`, `ProgramRepository`, `PackageManager`, checkpoint codecs. |
| Public interfaces | Existing storage/package APIs plus proposed typed volume, boot catalog and OS release metadata codecs. |
| Data ownership | Each record has a stable computer/device/volume/package identity; firmware and user data are separate. |
| Resource limits | Existing storage/package/profile bounds plus proposed bounded volumes, catalogs, entries and lazy-load caches. |
| Failure behavior | Preserve previous committed generation, recover temporary/backup records, report full/unavailable/corrupt storage. |
| Security implications | Path confinement, per-volume permissions, no cross-computer access; CRC/hash is not a signature. |
| Test requirements | Round trips, malformed records, quota/full, interrupted install/update, multi-volume routing, lazy-load RAM accounting and recovery. |

## 9. Required future tests

- Firmware, boot, OS, driver, service, application, shared-data and checkpoint records round-trip
  deterministically and remain isolated by computer/device/volume.
- Invalid UTF-8, unsupported versions, duplicate identities, CRC/hash mismatch, oversized inputs,
  truncation and trailing data are rejected without silent empty-state conversion.
- Installation/update failures before and after staging preserve the previous active descriptor and
  committed data.
- Storage full, unavailable device, power loss during write and restart recover without silent data
  loss or partial active records.
- Lazy loading demonstrates that inactive files remain on storage while active objects remain within
  the actual RAM budget; no live-object swapping is claimed.
- Multiple OS volumes coexist with explicit shared-data policies and independent boot entries.
- Existing Stage 1–8 storage, package, VFS, checkpoint, hardware and runtime regression tests pass.
