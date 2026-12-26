# Layered architecture and runtime contracts

> **Status: proposed architecture with OS-1 firmware storage implemented.** Existing classes named in the
> “Existing reuse” sections are present in the source tree. OS-1 implements only the firmware storage
> and image-management layer; firmware execution and the other OS layers remain proposed contracts,
> not classes that currently exist.
>
> **Authoritative decisions:** ADR-A through ADR-L in [decisions.md](decisions.md).
> **Authoritative contracts:** [contracts.md](contracts.md).

## 1. Architecture overview

The OS ecosystem is a set of guest execution domains and policy services above the existing
Power Up! runtime. It is not a Java operating system and not a second runtime.

[Layered architecture diagram](diagrams/layered-architecture.md)

```text
NeoForge server / SavedData / ownership and server thread
        |
        v
Canonical host runtime: ComputerRuntime + Scheduler + VirtualMachine + VmExecutionSession
        |
        +---- RuntimeHardwareProfile / HardwareExecutionProfile
        +---- DeviceExecutionContext / CapabilityProfile / DeviceBindingRegistry
        +---- StorageBackend / ComputerFileSystem / ProgramRepository / PackageManager
        |
        v
Proposed guest boot and OS domains (all Power Up! PBC)
  restricted firmware -> bootloader -> OS loader -> kernel -> services/drivers -> applications
        |
        +---- proposed narrow host syscall/capability bridge
        +---- existing VFS, storage router, hardware platform and peripheral discovery
```

The firmware, bootloader, kernel, drivers, services, and applications are **proposed guest
programs**. The host only supplies the execution environment and hard enforcement. In particular,
the host must not implement hardware discovery, POST decisions, boot-entry selection, process
policy, or driver policy in Java and then call that a guest OS.

## 2. Layers and responsibilities

| Layer | Responsibility | Status | Dependencies |
| --- | --- | --- | --- |
| Server and persistence host | Server lifecycle, ownership, saved data, logical server-thread mutations | **Existing** | NeoForge, `HardwareServerRuntime`, `HardwareSavedData`, `DesktopSavedData` |
| Canonical runtime | Verified PBC execution, cooperative scheduling, cancellation, GC, checkpoints | **Existing** | `ComputerRuntime`, `Scheduler`, `VirtualMachine`, `VmExecutionSession` |
| Hardware and platform model | Immutable models/instances, compatibility, platform readiness, ports and peripherals | **Existing** | `HardwareModelRegistry`, `HardwareCompatibilityEngine`, `DevicePlatformService`, `PeripheralConnectionService` |
| Execution profile | Immutable CPU/RAM/storage/GPU/network/power/thermal snapshot and fingerprint | **Existing** | `RuntimeHardwareProfile`, `HardwareExecutionProfile` |
| Firmware storage and images | Motherboard-bound dedicated records, verified images, installation metadata, and atomic selection | **Implemented in OS-1 (storage only)** | `dev.powerup.hardware.firmware`, `StorageBackend`, hardware identities |
| Firmware environment | Restricted execution domain for PIOS/custom firmware and recovery | **Proposed** | Canonical runtime plus a firmware-specific profile and firmware storage binding |
| Boot manager | POST handoff, boot catalog, entry selection, loader invocation, recovery transitions | **Proposed** | Firmware environment, boot volume, `DesktopPostService`, storage catalog |
| Kernel | Process, memory, filesystem, device, permission, IPC, power and service policy | **Proposed** | Bootloader, canonical scheduler/VM, host syscall bridge |
| Driver manager and drivers | Discovery, validation, lifecycle, capability binding, isolation and replacement | **Proposed** | Kernel device manager, hardware model/port metadata, driver packages |
| User environment | Shell, services, applications, optional display server/window manager | **Proposed** | Kernel services; GUI additionally requires future display/input/rendering support |
| Storage and packages | Persistent firmware, boot, OS, driver, service, application, data and checkpoint records | **Existing foundations; OS layout proposed** | `StorageBackend`, `ComputerFileSystem`, `StorageDeviceRouter`, `PackageManager` |

The dependency direction is intentional:

```text
host runtime <--- firmware <--- bootloader <--- kernel <--- services/drivers <--- applications
      |             |             |           |             |                    |
      +-------------+-------------+-----------+-------------+--------------------+
                    shared hardware/profile/storage contracts
```

A lower layer may expose a narrow contract to a higher layer. A higher layer must not import or
mutate a lower layer's private state. The kernel may request host services through a syscall
contract; it must not call Java host internals directly. The host may start a guest entry point but
must not execute arbitrary guest code outside the canonical scheduler.

## 3. Existing reuse audit

The following APIs were inspected in the source tree, not inferred from a previous report.

| Existing API | Actual role and constraint relevant to the OS design |
| --- | --- |
| `dev.powerup.language.Lexer`, `Parser`, `Validator`, `NameResolver` | Front-end stages for source programs. |
| `dev.powerup.compiler.Compiler`, `dev.powerup.runtime.computer.SourceCompiler` | AST-to-PBC compilation; `SourceCompiler` also performs verification and encode/decode round-trip checks. |
| `dev.powerup.runtime.pbc.PbcModule`, `PbcCodec`, `PbcVerifier`, `PbcVerificationProfile`, `PbcModuleRegistration` | Canonical PBC representation, codec, verifier, limits, builtins, capabilities and module registrations. PBC v1 and v2 are existing format axes; the OS must not invent another bytecode format. |
| `dev.powerup.runtime.vm.VirtualMachine`, `VmExecutionSession`, `VmExecutionProfile` | Session creation/restoration, incremental slices, logical memory accounting and GC. |
| `dev.powerup.runtime.scheduler.Scheduler`, `SchedulerProfile`, `TaskSnapshot`, `TaskStatus` | Canonical round-robin tasks, logical waits, cancellation, bounded cycles and checkpoint restoration. There is no existing priority scheduler API. |
| `dev.powerup.runtime.computer.ComputerRuntime` | Owns a canonical scheduler, device contexts, program references, active programs, checkpoints and lifecycle results. `startProgram` supports additional programs; `tick(boolean, long)` accepts a capped budget. |
| `dev.powerup.runtime.computer.RuntimeHardwareProfile` | Existing profile contract: `supportedCapabilities`, `toVmExecutionProfile`, `toSchedulerProfile`, `toDeviceQuota`. |
| `dev.powerup.hardware.runtime.HardwareExecutionProfile` | Existing immutable Stage 8 snapshot implementing `RuntimeHardwareProfile`; derives CPU, memory, storage, GPU, network, power and thermal data and a SHA-256 fingerprint. |
| `dev.powerup.hardware.runtime.HardwareRuntime` | Owns a canonical `ComputerRuntime`, `ComputerFileSystem`, `ProgramRepository`, `PackageManager`, `StorageDeviceRouter`, module loaders and hardware adapter. |
| `dev.powerup.hardware.runtime.HardwareRuntimeManager` | Per-manager computer map with server-side owner checks; no static mutable runtime state in the manager itself. |
| `dev.powerup.hardware.HardwareModel`, `HardwareModelKey`, `HardwareModelRegistry`, `HardwareComponentInstance` | Canonical immutable model/revision and UUID instance identities. Custom engineering converts designs through `EngineeringModelConverter`; it does not create a competing model type. |
| `dev.powerup.hardware.HardwareCompatibilityEngine`, `HardwareConfiguration`, `HardwareCompatibilityResult` | Existing physical/electrical/interface/firmware/configuration validation and unknown-data outcomes. |
| `dev.powerup.hardware.desktop.DesktopComputer`, `DesktopPlatformDefinition`, `DesktopAssemblyService`, `DesktopPostService` | Canonical computer instance, platform slots, assembly and POST/readiness state. |
| `dev.powerup.hardware.platform.DevicePlatformService`, `DevicePlatformMetadata`, `DevicePlatformHostPorts` | Platform families, integrated/replaceable components, pins, ports and ownership checks. |
| `dev.powerup.hardware.peripheral.PeripheralConnectionService`, `HostPort`, `HostEndpoint`, `DesktopHostPorts` | Existing peripheral connection validation and host-port derivation. It does not provide rendering or input events. |
| `dev.powerup.runtime.storage.StorageBackend`, `StorageIdentifier`, `StorageProfile`, `ComputerFileSystem`, `VirtualPath`, `ProgramRepository` | Existing bounded persistent records, VFS paths, quotas, program loading and generation-checked replacement. |
| `dev.powerup.hardware.runtime.StorageDeviceRouter`, `BoundedStorageBackend` | Existing device routing, per-device quotas and modeled I/O/backpressure. Current routing is boot device for program/checkpoint records and `/data/<componentUUID>/...` for selected data. |
| `dev.powerup.runtime.pkg.PackageManager`, `PackageArchiveCodec`, `PackageManifest`, `PackageModuleLoader` | Existing offline package database, deterministic archives, dependency resolution, lockfiles and lazy imports. |
| `dev.powerup.runtime.storage.CheckpointStore`, `VmCheckpointCodec`, `SchedulerCheckpoint` | Existing stable checkpoint records and safe-point validation. Open handles and unsupported live state are not persisted. |
| `dev.powerup.runtime.computer.os.*` | Existing M26 OS package/boot contract: `ComputerOperatingSystem`, `OsBootloader`, `OsInstallationManager`, `OsPackageStore`, `OsPackageValidator`, `OsManifest`, `OsPackageCodec`, `OsSystemServices`. |
| `dev.powerup.integration.neoforge.HardwareServerRuntime`, `HardwareSavedData`, `DesktopServerRuntime`, `DesktopSavedData` | Per-server runtime and defensive saved-data integration. |

### Important limitations found during the audit

- `DeviceBindingRegistry.standard()` registers only `DeviceApis.operations()`. Its validator rejects
  unknown operations, and `DeviceOperationDefinition` currently uses the fixed `Capability` enum and
  `DeviceModules.MODULES`. Custom driver operations therefore need a future, explicitly authorized
  binding extension; they cannot be assumed to work by adding a manifest alone.
- `Capability` currently contains `SYSTEM`, `TIME`, `ENERGY`, `MACHINE`, `SENSOR`, `ROBOT`, `NETWORK`,
  and `STORAGE`. `HardwareFirmwareCapability` and `PlatformCapability` provide other typed metadata,
  but they are not automatically guest grants.
- `StorageIdentifier` accepts only `program`, `data`, and `checkpoint` namespaces. A firmware
  namespace cannot be invented in a record without a compatibility decision. OS-1 uses a dedicated
  firmware backend with implemented `data/firmware/...` record keys in the existing `data`
  namespace, not the ordinary OS disk.
- `StorageDeviceRouter` does not implement a mount table, partition table, OS volume catalog, or
  arbitrary filesystem permissions. Those are proposed metadata/policy layers over existing backends.
- `Scheduler` provides round-robin execution and logical waiting, not priority preemption. OS
  priority behavior must be designed as a canonical scheduler extension or explicitly deferred.
- `ComputerFileSystem` provides per-program guest `/data` confinement, but no POSIX-style user,
  group, mount, or cross-volume permission model.
- `ComputerOperatingSystem`/`OsBootloader` implements `NO_OS`, `BOOTLOADER`, `BOOTING`, `READY`,
  `RECOVERY`, and `BOOT_ERROR` for the M26 package contract. It does not execute a complete guest
  kernel or multi-boot catalog.
- `HardwareSubtype` still has no firmware-storage subtype. OS-1 implements the approved logical
  motherboard-bound region instead of adding a hardware subtype; no dedicated firmware execution
  profile, dynamic driver lifecycle, or display rendering/input delivery implementation exists.

## 4. Identity, versioning, and ownership

### 4.1 Existing identities to preserve

| Identity | Existing representation | OS rule |
| --- | --- | --- |
| Computer | `DesktopComputer.id` (`UUID`) | All runtime, storage, ownership and profile records reference this exact ID. |
| Platform | `DesktopPlatformKey` | Resolve through `DesktopPlatformCatalog`; do not duplicate platform definitions. |
| Model | `HardwareModelKey` (`modelId`, integer revision) | Drivers and OS manifests reference exact model keys/revisions where required. |
| Component instance | `HardwareComponentInstance.id` (`UUID`) | Installed or peripheral components retain their own identity; never clone into a model. |
| Program | `ProgramId` and `ComputerProgramReference` | Guest OS modules use the existing program/module identity rules where applicable. |
| Scheduler task | positive `long` task ID | The initial process mapping uses this canonical identity; no second task allocator. |
| Hardware profile | SHA-256 `fingerprint` | Any relevant hardware change invalidates execution and requires revalidation. |
| Package | existing `PackageId`, `SemanticVersion`, archive hash | Reuse package identity and dependency semantics. |

### 4.2 OS identities

The following are typed identifiers. `FirmwareImageId` is implemented by OS-1; the remaining entries
are proposed conceptual identifiers, not existing Java records:

| Proposed identifier | Recommended form and bound | Purpose |
| --- | --- | --- |
| `FirmwareImageId` | Implemented bounded identifier; semantic image version is separate | Distinguishes PIOS, custom firmware, and recovery images without using display names as keys. |
| `BootEntryId` | Same bounded identifier syntax | Stable key in the boot catalog; never use display text as identity. |
| `VolumeId` | UUID or bounded identifier with a separate device component UUID | Logical storage region; device identity remains separate. |
| `DriverId` | Bounded identifier plus semantic version and content hash | Driver package and loaded instance identity. |
| `ServiceId` | Bounded identifier plus semantic version | System service identity and activation policy. |
| `ProcessId` | Positive `long`, initially the canonical scheduler task ID | Guest-visible opaque process handle; never reused within a boot. |
| `CapabilityId` | Versioned stable string, with an explicit mapping to existing `Capability` where applicable | Hardware/driver capability discovery; manifest text alone never grants it. |
| `PermissionId` | Bounded identifier scoped to a volume, service, or device | OS policy object; host enforcement remains mandatory. |

All proposed identifiers need deterministic ordering, strict length/character validation, duplicate
rejection, and bounded collections. Display names are metadata, never keys.

### 4.3 Independent version axes

Do not conflate language, PBC, package, firmware, boot catalog, driver, and runtime snapshot
versions. The proposed versioning rules are:

- Existing PBC v1/v2 decoding and verification remain unchanged.
- Existing M26 `OsPackage` format `1` and `/system/os` slot records remain readable. New OS release
  metadata must use a backward-compatible versioned extension or an explicitly designed migration;
  it must not silently reinterpret old slots.
- Proposed firmware records, boot catalogs, driver manifests, volume catalogs, and OS release
  manifests each have their own format version and strict decoder.
- A runtime snapshot stores stable IDs, profile fingerprints, state, and program IDs, not live
  scheduler, VM, registry, player, or world objects.

## 5. Runtime integration contracts

### 5.1 Profile derivation and invalidation

`HardwareExecutionProfile.from(...)` is the existing derivation point. A future OS profile provider
must:

1. Obtain the current `DesktopComputer` through `DevicePlatformService` and assess/validate it.
2. Require a valid readiness state and compatible validation result before execution.
3. Derive CPU, memory, storage, GPU, network, power, and thermal snapshots without inventing missing
   metadata.
4. Compute the existing profile fingerprint over computer/platform identity, readiness/assembly
   state, component/model identity and condition, and data/power connections.
5. Revalidate on hardware changes. A changed fingerprint suspends execution; a stale checkpoint or
   restored profile cannot grant resources.

Firmware and boot stages may use narrower immutable profiles implementing the same
`RuntimeHardwareProfile` contract. They must use the same `VmExecutionProfile`, `SchedulerProfile`,
and `DeviceQuota` conversion rules, with smaller explicit limits. They must not create a second VM
or scheduler implementation.

### 5.2 CPU and task execution

The existing Stage 8 model derives a per-tick instruction budget from CPU throughput, caps it at
100,000 instructions per tick, and uses the canonical scheduler's round-robin slices. The OS design
must preserve:

- one shared computer budget for active guest programs;
- cooperative cancellation, suspension, waiting, and exception propagation;
- deterministic terminal-task handling and device-context cleanup;
- no unmanaged host threads or guest-controlled monopolization of the server tick;
- stable diagnostics for budget exhaustion and resource exhaustion.

A kernel process is not a new scheduler. The recommended initial mapping is one process root to one
canonical scheduler task, with existing guest async tasks remaining inside that VM session. A more
complex process/thread mapping requires a separately reviewed canonical runtime contract.

### 5.3 RAM and GC

Existing accounting is authoritative:

- `HardwareExecutionProfile.MemorySnapshot` caps logical guest RAM at 268,435,456 bytes and derives
  runtime overhead and available bytes.
- `VmExecutionProfile.maxMemoryBytes`, `ResourceAccounting`/`ManagedHeap`, and
  `VmExecutionSession.memoryUsageBytes` enforce/account guest allocations.
- `Scheduler.memoryUsageBytes` and `ComputerRuntime.memoryUsageBytes` expose aggregate logical use.

The kernel may implement memory policies and request usage information through a proposed syscall
bridge. It may not use `Runtime.totalMemory()`, JVM heap inspection, or direct host allocation as a
substitute for guest RAM accounting. Failed allocations must not leave partially committed guest
state. Logical accounting is not a claim of exact physical JVM memory consumption.

### 5.4 Storage, modules, and checkpoints

Existing storage rules remain the persistence boundary:

- `StorageBackend` provides bounded read/write/delete/list/metadata/quota/recover operations.
- `ComputerFileSystem` provides normalized virtual paths, reserved directories, program records,
  quotas, and generation-checked writes.
- `ProgramRepository` decodes and verifies PBC before publishing/loading programs.
- `PackageModuleLoader` lazily loads installed package modules through the existing import pipeline.
- `StorageDeviceRouter` and `BoundedStorageBackend` provide device selection, per-device quotas,
  modeled I/O cost, and bounded backpressure.
- `CheckpointStore`, `VmCheckpointCodec`, and `SchedulerCheckpoint` preserve only supported stable
  checkpoint state at scheduler-controlled safe points.

A future volume/mount layer must decorate or route these existing backends, not replace them. A
storage failure must reject the operation without deleting committed records. Inactive files stay
on persistent storage; active objects remain in RAM. No arbitrary live JVM object serialization or
automatic swapping of VM frames is permitted.

### 5.5 Server authority and persistence

`HardwareRuntimeManager` and the NeoForge `HardwareServerRuntime` provide per-server ownership and
lifecycle integration. `HardwareSavedData` and `DesktopSavedData` persist bounded stable records.
The OS design must retain:

- server-derived owner identity;
- no client-supplied owner, compatibility, package, driver, or hardware claims;
- per-server/world isolation and logical-server-thread mutations;
- strict UTF-8, CRC/integrity checks, bounded records/collections, duplicate rejection,
  unsupported-version rejection, trailing-data rejection, and defensive decoding;
- unresolved references retained as diagnosable invalid state rather than silently deleted.

CRC detects accidental corruption; it is not authentication. SHA-256 provides integrity checking,
not a signing-key or certificate infrastructure. Any future distribution signature scheme is a
separate proposed security decision.

## 6. Major component contracts

Each contract below states purpose, responsibilities, dependencies, public interfaces, data
ownership, resource limits, failure behavior, security implications, and test requirements. “Proposed”
interfaces are design targets only.

### 6.1 Host runtime adapter

| Contract element | Specification |
| --- | --- |
| Purpose | Bind guest boot/OS code to the canonical runtime without becoming a guest OS. |
| Responsibilities | Verify/admit PBC, create/schedule sessions, enforce profiles/capabilities/quotas, persist stable state, isolate servers. |
| Dependencies | `ComputerRuntime`, `Scheduler`, `VirtualMachine`, `HardwareExecutionProfile`, storage and NeoForge integration. |
| Public interfaces | Existing runtime/profile/storage APIs plus a **proposed narrow `OsHostBridge`** for kernel syscalls. |
| Data ownership | Host owns live sessions, server state, hardware records, and persistent backends; guest owns only guest values. |
| Resource limits | Existing profile limits: at most 64 tasks, 100,000 instructions/tick, bounded RAM/storage and device work. |
| Failure behavior | Stop/suspend affected execution, preserve committed storage, return stable diagnostics; never convert host bugs into ordinary guest success. |
| Security implications | Host is the root of trust; no guest reflection, process, arbitrary filesystem/network, or JVM access. |
| Test requirements | Real source-to-VM tests, cross-computer isolation, stale profile rejection, checkpoint recovery, server-world isolation. |

### 6.2 Firmware environment and PIOS

| Contract element | Specification |
| --- | --- |
| Purpose | Initialize/assess hardware and transfer control to a bootloader; support custom firmware and recovery. |
| Responsibilities | Discovery, POST/diagnostics, boot-device discovery, entry selection, firmware configuration/update/recovery. |
| Dependencies | Canonical runtime, `DevicePlatformService`, `DesktopPostService`, firmware storage backend, hardware profile. |
| Public interfaces | **Proposed** restricted `powerup.firmware` operations and firmware storage records; PIOS itself is guest PBC. |
| Data ownership | Firmware images and metadata belong to the motherboard-bound firmware region, not the OS data volume. |
| Resource limits | Proposed small firmware profile: bounded image size, RAM, instructions/tick, capabilities, diagnostics and recovery attempts. |
| Failure behavior | Invalid firmware enters recovery; independent recovery image or host-authorized default reflash restores service. |
| Security implications | Firmware is untrusted guest code with a narrow API; it cannot bypass host security or access the ordinary OS disk directly. |
| Test requirements | Corrupt/oversized images, unknown hardware, failed POST, boot loops, recovery, update atomicity, malicious API calls. |

### 6.3 Boot manager and bootloader

| Contract element | Specification |
| --- | --- |
| Purpose | Select and load a boot entry, including multiple OS installations and recovery entries. |
| Responsibilities | Catalog validation, priority/default/timeout/manual selection, compatibility checks, loader invocation, failed-boot fallback. |
| Dependencies | Firmware environment, boot volume, `OsPackageStore` legacy records, storage backend, hardware profile. |
| Public interfaces | **Proposed** boot catalog and `powerup.boot` host contract; existing `OsBootloader` remains the legacy state adapter. |
| Data ownership | Boot catalog and bootloader images belong to the boot volume; OS volumes remain independent. |
| Resource limits | Bounded entries, catalog bytes, loader size, boot attempts, timeout ticks and diagnostics. |
| Failure behavior | Mark failed entry, prevent loops, select recovery/default deterministically, preserve user data. |
| Security implications | Bootloader cannot grant capabilities or rewrite another OS volume without explicit policy. |
| Test requirements | Multi-entry ordering, default/manual selection, invalid catalog, missing/corrupt loader, recovery and interrupted updates. |

### 6.4 Kernel and process manager

| Contract element | Specification |
| --- | --- |
| Purpose | Provide OS policy on top of the canonical VM/scheduler using Power Up! code. |
| Responsibilities | Processes/tasks, memory policy, filesystem/mount policy, drivers, permissions, IPC, services, power and reconfiguration handling. |
| Dependencies | Bootloader, canonical scheduler/VM, `OsHostBridge`, volume/package services, driver manager. |
| Public interfaces | **Proposed** small `powerup.kernel` syscall surface and kernel module contracts. |
| Data ownership | Kernel metadata is persistent stable state; live process frames remain in canonical VM/RAM accounting. |
| Resource limits | Existing computer/task/RAM/storage ceilings plus per-process limits; no unbounded IPC or process creation. |
| Failure behavior | Isolate failed process/driver, request recovery for kernel panic, never serialize live state as a workaround. |
| Security implications | Kernel is privileged only within guest policy; it remains untrusted relative to the host. |
| Test requirements | Process lifecycle, allocation failure/GC, IPC isolation, permission denial, kernel crash, hardware replacement. |

### 6.5 Driver manager and drivers

| Contract element | Specification |
| --- | --- |
| Purpose | Install, validate, load, initialize, run, stop, replace and unload standard/custom/advanced drivers. |
| Responsibilities | Device discovery, version/dependency checks, capability binding, lifecycle transitions, failure isolation. |
| Dependencies | Kernel device manager, hardware model/port metadata, existing device binding/extension point, driver packages. |
| Public interfaces | **Proposed** `DriverManifest`, `DriverContext`, `DriverEvent`, and driver lifecycle functions. |
| Data ownership | Driver packages are persistent records; loaded driver state is bounded guest/host-adapter state with explicit ownership. |
| Resource limits | Bounded drivers, dependencies, events, memory/instruction/storage budgets and diagnostics. |
| Failure behavior | Quarantine failed driver, stop dependents, retry or use standard fallback without necessarily rebooting. |
| Security implications | Advanced drivers require explicit host permission; no arbitrary host access or self-granted capabilities. |
| Test requirements | Lifecycle atomicity, version/dependency conflicts, malicious drivers, device removal, crash recovery and unload safety. |

### 6.6 Volume, storage and package manager

| Contract element | Specification |
| --- | --- |
| Purpose | Store firmware, boot entries, OS images, drivers, services, applications, data and checkpoints with transactional installation. |
| Responsibilities | Volume catalog, routing, quotas, package metadata/dependencies, atomic publication, lazy loading and recovery. |
| Dependencies | Existing `StorageBackend`, `ComputerFileSystem`, `StorageDeviceRouter`, `PackageManager`, `ProgramRepository`. |
| Public interfaces | Existing storage/package APIs plus **proposed** typed volume and OS release metadata codecs. |
| Data ownership | Each volume/backend has a stable computer/device/volume identity; user data is separate from firmware and boot metadata. |
| Resource limits | Existing storage profile/quota and package limits; proposed bounded volume/catalog/package counts. |
| Failure behavior | Preserve previous committed generation, reconcile temporary/backup records, report unavailable/full/corrupt storage. |
| Security implications | Path confinement, per-volume permissions and no cross-computer access; hashes are not signatures. |
| Test requirements | Round trips, corruption/trailing data, quota/full, interrupted install/update, multi-volume routing and lazy-load memory accounting. |

### 6.7 Security and permission manager

| Contract element | Specification |
| --- | --- |
| Purpose | Enforce default-deny host capabilities and OS-level permissions across processes and services. |
| Responsibilities | Identity/ownership checks, capability mapping, volume/process/service permissions, failure containment. |
| Dependencies | `DeviceExecutionContext`, `CapabilityProfile`, `DeviceBindingRegistry`, server ownership, kernel security policy. |
| Public interfaces | Existing capability checks plus **proposed** `PermissionId` and security diagnostics. |
| Data ownership | Host owns authoritative grants and owner identity; guest receives only bounded decision results. |
| Resource limits | Bounded grants, permissions, IPC messages, diagnostics and inspection results. |
| Failure behavior | Deny by default, quarantine malicious components, preserve recovery path and audit-safe diagnostics. |
| Security implications | A custom kernel or driver cannot elevate itself; cross-computer and cross-owner access is denied. |
| Test requirements | Capability spoofing, path traversal, cross-process/computer access, malicious packages, server authority. |

### 6.8 Display server and user environment (future GUI layer)

| Contract element | Specification |
| --- | --- |
| Purpose | Provide optional graphical display, window, input and application isolation after a headless OS exists. |
| Responsibilities | Display server, window lifecycle, input routing, rendering API, terminal integration and GUI process isolation. |
| Dependencies | Kernel services, future display/input/rendering drivers, existing peripheral capabilities. |
| Public interfaces | **Proposed** display/input/rendering contracts; no current guest GUI API is claimed. |
| Data ownership | Framebuffers/events are bounded guest/host-adapter data; no live Minecraft client objects are serialized. |
| Resource limits | Bounded windows, frames, events, framebuffer bytes, input queues and diagnostics. |
| Failure behavior | Disable GUI and retain headless shell/recovery; never block the server tick with rendering. |
| Security implications | GUI processes are isolated; input/rendering capabilities require explicit grants. |
| Test requirements | Capability negotiation, window lifecycle, malicious input, display removal, headless fallback and server isolation. |

## 7. Decisions and trade-offs

The frozen Architecture Decision Records for this specification are in
[decisions.md](decisions.md) (ADR-A through ADR-L). The authoritative contract definitions are in
[contracts.md](contracts.md). The summary table below is informative; the ADRs are authoritative.

| Decision | ADR | Status | Recommended direction | Alternatives and reason |
| --- | --- | --- | --- | --- |
| Firmware storage binding | ADR-B | ACCEPTED | Dedicated motherboard-bound `StorageBackend` using implemented `data/firmware/...` record keys in the existing `data` namespace and a separate profile. | A new `firmware` namespace would be clearer but requires a storage codec/migration change; raw block partitioning is not supported by current code. |
| OS package metadata | ADR-F | ACCEPTED | Extend the existing package envelope with a backward-compatible versioned OS manifest, retaining one package identity/dependency graph. | A separate OS package database would duplicate dependency and installation responsibilities. Legacy M26 `OsPackage` v1 must remain supported through an adapter/migration. |
| Dynamic drivers | ADR-H | **DEFERRED** | Extend the existing device binding/capability bridge with versioned, authorized driver operations. **Prerequisite: binding extension design.** | A parallel driver registry would violate the no-duplicate-systems rule; leaving bindings fixed makes custom drivers impossible. |
| Process mapping | ADR-G | ACCEPTED | Use canonical scheduler task IDs as initial process IDs and existing guest async tasks for threads. | A new process/thread scheduler would be a parallel scheduler; richer process models require a canonical runtime extension. |
| Priorities | ADR-G (sub) | DEFERRED | Start with existing round-robin budgets; defer priority preemption or review a canonical scheduler extension. | Simulating priority in guest code cannot guarantee fairness or hard resource bounds. |
| Recovery | ADR-D | ACCEPTED | Independent recovery firmware/image plus a host-authorized emergency default reflash path. | Relying only on the active OS or broken custom firmware cannot recover; a Java-only recovery OS would violate the product vision. |
| GUI | ADR-L | ACCEPTED | Keep the first OS headless and design GUI as a later isolated layer. | Assuming current display/input support would fabricate functionality that does not exist. |

These decisions are expanded in [the roadmap](roadmap.md). No decision in this document authorizes
implementation.

## 8. Default reference OS composition

The future default reference OS is a proposed Power Up! release, initially identified as
`powerup-reference-os` version `0.1.0`. This identifier is **proposed** and is distinct from the
existing M26 `builtin:powerup-basic` package. PIOS is firmware, not a component of the OS kernel.

| Proposed component | Power Up! responsibility | Activation/dependency |
| --- | --- | --- |
| Kernel | Boot handoff, process/memory/filesystem/device/permission/IPC/power policy | Loaded by the bootloader after OS loader validation |
| Process manager | Process creation, identity, lifecycle, cancellation and cleanup | Kernel startup; uses canonical scheduler task identities |
| Memory manager interface | Per-process budgets, usage reporting and GC requests | Kernel startup; host `ResourceAccounting`/`ManagedHeap` remains authoritative |
| Filesystem services | Volume mounts, paths, quotas and filesystem operations | Kernel startup; existing VFS/storage backends remain authoritative |
| Device manager | Hardware/port discovery and device lifecycle | Kernel startup; existing platform/peripheral services provide metadata |
| Driver manager | Driver installation, validation, loading, lifecycle and quarantine | Device manager; authorized driver bindings are a prerequisite |
| Service manager | Service identities, dependencies and activation policies | Kernel startup; services are guest programs |
| Shell | Headless terminal commands and diagnostics | Service/application; uses existing bounded output and host shell contracts where applicable |
| Package manager | OS release metadata, dependencies, installation, update and removal | Service; reuses existing package identity/storage/transaction contracts |
| Security manager | Process/service/driver permissions and isolation diagnostics | Kernel startup; host capability and ownership checks remain authoritative |
| Optional GUI stack | Display server, window manager, input and rendering services | Separate later milestone; never required for the headless reference OS |

Every component is supplied as Power Up! source/PBC and admitted through the canonical toolchain.
The host supplies only the bootstrap, verification, scheduling, resource enforcement and persistence
needed to run those components. The existing `powerup-basic` package remains a compatibility fixture,
not a claim that this reference OS already exists.

## 9. Hardware platform and OS compatibility profiles

A proposed OS release declares minimum and optional requirements. The host evaluates them against
the current `DesktopPlatformDefinition`, `DevicePlatformMetadata`, `DevicePlatformService` validation,
and `HardwareExecutionProfile`; it does not infer support from an OS manifest alone.

| Platform family | Discovery and execution characteristics | OS compatibility expectations |
| --- | --- | --- |
| `DESKTOP` | Replaceable CPU/RAM/storage/GPU/network/cooling components; existing assembly and POST validation | General-purpose headless execution first; GUI only when future display/input/rendering capabilities exist |
| `LAPTOP` | Integrated display/input components, replaceable memory/storage, battery/charging and thermal metadata | Battery and charging requirements are explicit; sleep/power profiles are future policy, not current behavior |
| `SERVER` | Single/multiple CPU sockets, memory banks, storage, PSU/cooling aggregation | Long-running services and local multi-program scheduling; no clustering or distributed execution |
| `MICROCONTROLLER` | Constrained CPU/RAM/flash and typed GPIO/UART/I2C/SPI/CAN/ADC/PWM pins | Small bounded workloads and explicit unsupported-operation diagnostics; no desktop assumptions |
| `EMBEDDED` | Shared constrained platform model with specialized integrated devices and ports | Declared device requirements and bounded control services; missing metadata remains unknown |

An OS manifest may require a platform family, architecture, minimum RAM/storage, firmware capabilities,
or device capabilities. Optional capabilities are discovered and reported, never fabricated. If a
required value is missing, validation returns `INSUFFICIENT_INFORMATION`; if a known requirement is
violated, it returns `INCOMPATIBLE` or `OPERATIONALLY_BLOCKED` as appropriate. All families use the
same canonical VM and scheduler.

## 10. Future GUI architecture

The initial OS is headless. The following is a **proposed future GUI layer**, not an assertion that
rendering, keyboard/mouse event delivery, audio playback, webcam capture, or device drivers exist.
Existing `DisplaySpecification`, `HostCapabilities`, `HostPort`, and peripheral connection metadata
can supply future discovery inputs only.

| Proposed component | Responsibility and contract |
| --- | --- |
| Display server | Owns bounded display targets, framebuffer/resource quotas, and display-driver connections; rejects missing or unknown display capabilities. |
| Window manager | Owns window identities, stacking, lifecycle, focus and bounded window metadata; no live Minecraft client object serialization. |
| Input system | Routes bounded keyboard/mouse/other input events to focused authorized processes after future input drivers exist. |
| Window lifecycle | Create, map, move, resize, minimize, close and destroy windows atomically with deterministic diagnostics. |
| Rendering API | Exposes bounded draw operations and frame deadlines to isolated GUI processes; no shader engine or actual renderer is claimed now. |
| Desktop environment | Composes shell, windows, services and applications without becoming a second OS or scheduler. |
| Terminal/shell integration | Connects the existing bounded terminal/output contracts to headless and future GUI sessions without trusting client input. |
| Display/input driver contracts | Use the proposed driver lifecycle and explicit display/input capabilities; unsupported devices produce explicit diagnostics. |
| GUI process isolation | GUI processes have separate memory, capability, event-queue and storage limits; a GUI crash falls back to headless recovery. |

GUI work remains bounded by the existing scheduler and server tick. Rendering or input work must not
create unmanaged host threads, and a display failure must not corrupt committed OS or user data.
