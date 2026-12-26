# Architecture Decision Records (ADRs)

> **Status: OS-0 contract freeze with OS-1 implementation note.** Each decision below is either
> `ACCEPTED` (frozen architecture contract) or `DEFERRED` (blocked on an explicit prerequisite). ADR-B
> storage and image management are implemented in OS-1; firmware execution and all later OS layers
> remain proposed. No decision beyond the explicitly approved OS-1 scope authorizes implementation.

## Decision index

| ID | Title | Status |
| --- | --- | --- |
| ADR-A | Execution and Trust Architecture | ACCEPTED |
| ADR-B | Firmware Storage and Identity | ACCEPTED |
| ADR-C | PIOS and Restricted Firmware Execution | ACCEPTED |
| ADR-D | Independent Recovery Architecture | ACCEPTED |
| ADR-E | Boot Chain and State Machine | ACCEPTED |
| ADR-F | Multi-Boot and Storage | ACCEPTED |
| ADR-G | Kernel, Processes, and Scheduler | ACCEPTED (priority scheduling sub-decision DEFERRED) |
| ADR-H | Driver Architecture | DEFERRED |
| ADR-I | Permissions and Capabilities | ACCEPTED |
| ADR-J | Lazy Loading and Memory | ACCEPTED |
| ADR-K | Platform Compatibility | ACCEPTED |
| ADR-L | GUI Boundary | ACCEPTED |

---

## ADR-A: Execution and Trust Architecture

- **Status:** ACCEPTED
- **Problem:** The OS ecosystem must reuse the canonical Power Up! execution pipeline without
  creating a second VM, compiler, bytecode format, or scheduler. Guest-level policy (kernel, drivers,
  firmware) must be precisely separated from host-enforced security.
- **Alternatives considered:**
  1. A Java-implemented OS kernel with guest programs as plugins (rejected: violates the product
     vision that the default OS is written in Power Up!).
  2. A second lightweight VM for firmware/boot stages (rejected: violates the single-canonical-VM
     invariant and duplicates resource accounting).
  3. Guest code performing its own capability checks without host mediation (rejected: guest code is
     untrusted and cannot enforce its own sandbox).
- **Selected decision:** Exactly one canonical `Lexer`/`Parser`/`Validator`/`NameResolver` →
  `Compiler`/`SourceCompiler` → `PbcModule`/`PbcCodec`/`PbcVerifier` → `Scheduler`/`VirtualMachine`/
  `VmExecutionSession` pipeline serves all guest components. PIOS, custom firmware, bootloaders,
  kernels, drivers, services, and applications are all Power Up! guest programs admitted through the
  same pipeline. Java/NeoForge is trusted host infrastructure only. Resource limits, ownership,
  storage confinement, and hardware access enforcement remain host-controlled via
  `DeviceExecutionContext`, `CapabilityProfile`, `ComputerFileSystem`, `HardwareRuntimeManager`, and
  per-server SavedData. Firmware execution reuses the canonical runtime through a narrowed immutable
  profile implementing the existing `RuntimeHardwareProfile` contract.
- **Technical justification:** The existing codebase already implements this pipeline end-to-end
  (Stage 8 `HardwareRuntime` owns a canonical `ComputerRuntime`). Narrowing profiles is a configuration
  concern, not a new execution engine. Host enforcement is already server-authoritative and
  per-computer isolated.
- **Security implications:** Host is the sole root of trust. No guest component can grant itself a
  capability, bypass storage confinement, or access another computer's state. Guest policy (OS
  permissions) is advisory relative to host enforcement; an OS permission can never override a host
  capability check.
- **Compatibility implications:** No change to existing PBC v1/v2 formats, `Capability` enum values,
  `DeviceModules.MODULES`, or M26 `OsPackage` format 1. All existing Stage 1–8 behavior is preserved.
- **Persistence and migration implications:** No migration required. Existing persisted records
  (hardware instances, programs, packages, M26 OS slots, checkpoints) remain readable. Future OS
  records use their own versioned codecs over existing storage infrastructure.
- **Required future tests:** Real source-to-VM tests proving firmware, bootloader, kernel, driver, and
  application PBC all execute through the canonical pipeline; cross-computer isolation tests; stale
  profile rejection tests; host-exception vs guest-exception distinguishability tests.
- **Implementation boundary:** This ADR freezes architecture only. It does not implement PIOS,
  firmware profiles, bootloaders, kernels, drivers, or any OS component. It does not modify the VM,
  scheduler, compiler, or PBC format.

---

## ADR-B: Firmware Storage and Identity

- **Status:** ACCEPTED
- **Problem:** Firmware must be stored separately from the ordinary OS disk, bound to the motherboard,
  with distinct identities for primary (PIOS), custom, and recovery images. The current hardware
  taxonomy has no firmware-storage subtype in `HardwareSubtype`, and `StorageIdentifier` accepts only
  `program`, `data`, and `checkpoint` namespaces.
- **Alternatives considered:**
  1. A new `firmware` storage namespace in `StorageIdentifier` (rejected: requires storage codec
     migration and breaks existing namespace validation).
  2. A new `HardwareSubtype.FIRMWARE_STORAGE` hardware component (rejected: would require hardware
     model, registry, manufacturing, and codec changes; duplicates platform metadata).
  3. Storing firmware on the boot HDD/SSD alongside OS volumes (rejected: firmware must survive OS
     disk corruption and cannot be controlled by a potentially malicious OS).
  4. A dedicated motherboard-bound `StorageBackend` instance using dedicated `data/firmware/...` record
     keys in the existing `data` namespace (selected and implemented in OS-1: requires no storage codec
     change, no hardware subtype change, and keeps firmware physically/logically separate via a dedicated
     backend).
- **Selected decision:** Firmware storage is a **dedicated `StorageBackend` instance bound to the
  motherboard component instance ID**, using dedicated `data/firmware/...` record paths in the existing
  `data` namespace. The OS-1 binding contains the computer UUID and motherboard component instance UUID;
  platform and model metadata are evaluated separately during compatibility checks. `FirmwareImageId`
  is the stable bounded image identity and is distinct from its semantic image version. OS-1 implements
  `data/firmware/active.bin`, `data/firmware/images/<imageId>.bin`, and
  `data/firmware/candidates/<imageId>.bin` with default bounds of 8 MiB total capacity, 1 MiB per image
  role, 64 KiB active metadata, four custom images, two primary images including history, and eight
  total images. Atomic replacement uses the existing generation-checked `atomicReplace` pattern with
  the active-state record as the single commit point. When the motherboard is replaced, a new binding
  and region are created; previous region records are retained diagnostically but not automatically
  trusted for the new hardware. If firmware storage becomes unavailable, loading fails closed without
  touching OS volumes.
- **Technical justification:** A dedicated backend over the existing `data` namespace requires zero
  changes to `StorageIdentifier`, `StorageProfile`, or existing codecs. The motherboard component
  instance ID provides a stable hardware binding without inventing a new hardware subtype. The active
  descriptor pattern matches the existing M26 `OsPackageStore` atomic replacement model.
- **Security implications:** Firmware region is not exposed through the guest `/data` API. Custom
  firmware cannot overwrite the primary PIOS or recovery slot. The host/server authorizes all
  firmware installation. CRC/hash detects corruption but is not authentication; a future distribution
  signature scheme is a separate decision.
- **Compatibility implications:** No change to `StorageIdentifier` namespaces, `StorageProfile`
  defaults, or existing hardware subtypes. The `data/firmware/...` record keys are implemented in a
  dedicated backend, not VFS paths visible to guest programs.
- **Persistence and migration implications:** New firmware records use a versioned codec with strict
  UTF-8, CRC, bounded lengths, duplicate rejection, and trailing-data rejection. No migration of
  existing records is required. A future typed hardware-metadata extension (firmware capacity/endurance
  in platform definitions) is optional and backward-compatible.
- **Required future tests:** Firmware region round-trip; motherboard replacement rebinding; storage
  unavailability behavior; corrupt/oversized/trailing-data image rejection; atomic update preserving
  previous active descriptor; primary/custom/recovery slot isolation.
- **Implementation boundary:** OS-1 implements the dedicated firmware region, image identity/content
  codecs, installation and selection metadata, atomic updates, recovery protection, and persistence.
  It does not implement firmware execution, PIOS, bootloaders, kernels, drivers, or recovery execution.
  A future typed hardware-metadata extension for firmware capacity remains optional.

---

## ADR-C: PIOS and Restricted Firmware Execution

- **Status:** ACCEPTED
- **Problem:** PIOS must be a real Power Up! program running in a restricted environment, not a
  Java-only substitute. Custom firmware must be installable with realistic limitations. The execution
  profile, allowed operations, and failure behavior must be precisely defined.
- **Alternatives considered:**
  1. Java-implemented BIOS with guest firmware as optional extension (rejected: violates product vision).
  2. Full-privilege firmware running as an ordinary program (rejected: firmware needs narrower limits
     and default-deny API access).
  3. A separate firmware VM/runtime (rejected: violates ADR-A single-canonical-VM invariant).
- **Selected decision:** PIOS is the default motherboard firmware, delivered as Power Up! source/PBC
  running through the canonical pipeline with a narrowed immutable profile implementing the existing
  `RuntimeHardwareProfile` contract. The firmware profile derives from the current validated
  `HardwareExecutionProfile` and narrows: RAM ≤ `min(available guest RAM, 4,194,304 bytes)`,
  instructions/tick ≤ 100,000 (existing Stage 8 ceiling), one active boot-stage task, bounded
  storage/device work, and at most 64 capability IDs. Host API access is **default-deny**: only
  explicitly declared firmware capabilities are granted through `DeviceExecutionContext`/
  `CapabilityProfile`. Allowed operations (all **proposed**, not existing `DeviceModules` entries):
  `powerup.firmware.info()`, `hardware()`, `post()`, `bootEntries()`, `boot(entryId)`, `recover()`,
  `configRead(key)`, `configWrite(key, value)`. Forbidden operations: arbitrary filesystem access,
  OS data paths, host process execution, Java reflection, network/host filesystem, Minecraft internals,
  another computer's records. Custom firmware installation follows the ADR-B transaction: validate
  manifest + PBC + platform compatibility, stage in inactive slot, read-back verify, atomically commit
  active descriptor. Timeout uses logical ticks; invalid image, incompatible hardware, or firmware
  failure enters the ADR-D recovery path. Upgrade replaces the custom slot atomically; rollback
  restores the previous active descriptor. The default PIOS must eventually ship as a real Power Up!
  program resource; no such resource exists today.
- **Technical justification:** Reusing `RuntimeHardwareProfile` for a narrowed firmware profile requires
  no new profile type. Default-deny capability checks already exist in `DeviceExecutionContext`.
  Logical-tick timeouts match the existing scheduler's logical time model.
- **Security implications:** Firmware is untrusted guest code. It cannot bypass host security
  boundaries, access the ordinary OS disk, or self-grant capabilities. POST and hardware discovery
  return structured metadata with explicit unknown markers; missing metadata is never treated as
  compatible.
- **Compatibility implications:** No change to existing `DeviceModules.MODULES`, `Capability` enum, or
  PBC formats. Proposed `powerup.firmware.*` operations require a future host binding extension (see
  ADR-H dependency). Existing M26 `OsBootloader` states remain unchanged.
- **Persistence and migration implications:** Firmware configuration uses a bounded typed schema
  (≤ 4,096 bytes) in the firmware region. No migration of existing records. Firmware images use the
  ADR-B versioned codec.
- **Required future tests:** PIOS source compiles through the real pipeline and reaches bootloader
  handoff; custom firmware with valid/invalid platform requirements; default-deny API enforcement;
  timeout behavior; corrupt image rejection; upgrade atomicity; rollback; hardware change invalidation.
- **Implementation boundary:** This ADR freezes the firmware execution model and API surface. It does
  not implement PIOS, the firmware profile, the `powerup.firmware.*` bindings, or firmware installation.
  A pinned default-PIOS game resource and server-side installation path are future prerequisites.

---

## ADR-D: Independent Recovery Architecture

- **Status:** ACCEPTED
- **Problem:** Recovery must remain usable when active firmware is corrupted, a custom firmware update
  is interrupted, boot catalog metadata is corrupted, an OS installation is incomplete, kernel startup
  fails, or main storage is missing/damaged. Recovery must not depend on executing damaged firmware or
  the OS.
- **Alternatives considered:**
  1. Recovery through the installed OS (rejected: OS may be corrupt or uninstalled).
  2. Recovery through the active custom firmware (rejected: firmware may be the corrupted component).
  3. A Java-only recovery OS (rejected: violates product vision that the OS ecosystem is Power Up!).
  4. Two independent levels: verified recovery firmware image + host-authorized emergency reflash
     (selected: recovery firmware runs in the restricted environment without trusting active firmware;
     emergency reflash is owner/server-authorized host infrastructure, not a guest OS).
- **Selected decision:** Recovery uses two independent levels. **Level 1 — recovery firmware:** a
  separately stored, verified recovery image in the ADR-B dedicated image region with role `RECOVERY`
  executes in the restricted firmware environment (execution is proposed, not implemented). It can inspect
  firmware metadata, restore a known-good primary/custom image, or select default PIOS. It never requires
  the broken custom firmware or installed OS to execute.
  **Level 2 — host-authorized emergency reflash:** if firmware metadata or all firmware images are
  corrupt, the server owner can restore a future pinned default-PIOS resource through a proposed
  server-side installation path reusing existing SavedData patterns. This is emergency host
  infrastructure, not a Java recovery OS and not a normal boot path. Recovery preserves user data and
  OS volumes; it never formats `/data`, `/programs`, `/system/packages`, or OS volumes. Recovery
  images are player-replaceable only through owner/server-authorized installation in the future
  architecture; OS-1 currently treats recovery images as write-once and rejects replacement.
  Integrity uses SHA-256 content hashes; authenticity beyond hash is a future signature decision. Automatic recovery attempts are bounded (proposed: at most 3 per power cycle)
  before requiring explicit host/owner intervention.
- **Technical justification:** The recovery firmware image is just another PBC module admitted through
  the canonical verifier, executed with the same restricted profile as ADR-C. The emergency reflash
  path reuses existing server-authoritative SavedData patterns and requires no new runtime.
- **Security implications:** Recovery code is guest PBC with narrow APIs; it cannot become a host
  escape. Emergency reflash is owner/server-authorized and data-preserving. Recovery metadata corruption
  does not cause silent fallback to a valid empty state.
- **Compatibility implications:** No change to existing boot states or M26 recovery behavior. The
  proposed recovery states map to existing `RECOVERY`/`BOOT_ERROR`/`FAULT` conventions.
- **Persistence and migration implications:** Recovery images and metadata use ADR-B versioned codecs.
  Recovery never deletes committed user data. Interrupted updates leave temporary/backup records that
  recovery reconciles using existing storage protocols.
- **Required future tests:** Recovery with corrupted active firmware; interrupted update recovery;
  corrupted boot catalog recovery; incomplete OS installation recovery; kernel startup failure recovery;
  missing/damaged main storage behavior; bounded retry; owner-authorized emergency reflash; user data
  preservation across all recovery paths.
- **Implementation boundary:** This ADR freezes the recovery architecture and trust model. It does not
  implement recovery firmware, emergency reflash, or any recovery code. OS-1 implements only verified
  recovery image storage and write-once protection. A pinned default-PIOS resource and server-side
  installation path are future prerequisites for Level 2.

---

## ADR-E: Boot Chain and State Machine

- **Status:** ACCEPTED
- **Problem:** The boot lifecycle from power-on to OS-ready must have explicit states, transitions,
  ownership, timeouts, and failure destinations. The relationship between the existing M26
  `ComputerOperatingSystem`/`OsBootloader` host-side contract and the future guest bootloader must be
  clarified. M26 package format and `/system/os` compatibility must be preserved.
- **Alternatives considered:**
  1. Replacing M26 states with a new boot state machine (rejected: breaks M26 compatibility).
  2. Having the host implement boot policy in Java (rejected: violates ADR-A; boot must be guest code).
  3. A proposed boot state machine mapped to existing lifecycle states, with M26 as a legacy adapter
     (selected: preserves M26 while defining the future guest boot chain).
- **Selected decision:** The boot chain is: host computer startup → firmware initialization → POST and
  hardware discovery → firmware-to-bootloader handoff → boot catalog resolution → OS loader → kernel
  initialization → driver and service startup → OS ready. The proposed boot states are `POWER_OFF`,
  `FIRMWARE_LOAD`, `POST`, `BOOT_DEVICE_SCAN`, `BOOTLOADER`, `OS_LOADER`, `KERNEL_INIT`, `SERVICES`,
  `USER_ENV`, `RECOVERY`, and `FAULT`. Each state has an explicit entry condition, normal transition,
  and failure/recovery transition. Transition ownership: the host owns power-on/off and profile
  validation; firmware owns POST/discovery/handoff; bootloader owns catalog resolution and entry
  selection; OS loader owns kernel loading; kernel owns service/driver startup. Timeouts use logical
  ticks with bounded automatic retries. Failure diagnostics (`POST_FAILED`, `NO_BOOT_DEVICE`,
  `BOOTLOADER_ERROR`, `OS_LOADER_ERROR`, `KERNEL_PANIC`) enter `RECOVERY` when a valid recovery entry
  exists, otherwise `FAULT`. **M26 relationship:** the existing `ComputerOperatingSystem`/`OsBootloader`
  states (`NO_OS`, `BOOTLOADER`, `BOOTING`, `READY`, `RECOVERY`, `BOOT_ERROR`) remain the legacy
  single-active-OS contract and are mapped to the proposed states as an adapter. M26 `OsPackage`
  format 1 and `/system/os` slot records remain readable; new multi-boot catalog metadata uses a
  separate generation-checked record, not a silent reinterpretation of old slots.
- **Technical justification:** The proposed state machine covers all stages with explicit ownership
  while mapping cleanly onto existing `ComputerLifecycleState`, `ComputerRuntimeState`,
  `HardwareExecutionState`, and M26 `OsState` conventions. No existing state is replaced.
- **Security implications:** Each boot stage executes with a narrowed profile; capabilities do not
  transfer between stages implicitly. A bootloader cannot grant itself OS or host privileges. Failed
  stages preserve committed data.
- **Compatibility implications:** M26 package format 1 and `/system/os` paths are preserved. Existing
  `ComputerLifecycleState` values are unchanged. The proposed boot states are additional metadata,
  not replacements.
- **Persistence and migration implications:** Boot state records persist stable IDs, stage, attempt
  number, profile fingerprint, and diagnostic codes — never live VM frames. M26 slot records require
  no migration; a future catalog record coexists with them.
- **Required future tests:** Full boot sequence through real source-to-VM; each failure transition;
  timeout behavior; bounded retries; M26 regression (install/boot/recovery); hardware change during
  boot; power loss during boot; server reload during boot.
- **Implementation boundary:** This ADR freezes the boot chain, states, and M26 mapping. It does not
  implement a bootloader, boot catalog, OS loader, or boot state machine. M26 behavior remains as
  currently implemented.

---

## ADR-F: Multi-Boot and Storage

- **Status:** ACCEPTED
- **Problem:** A computer must support multiple OS installations with a boot catalog, logical volumes,
  and transactional installation, while reusing existing `StorageBackend`, `ComputerFileSystem`,
  `ProgramRepository`, and package infrastructure. Partition tables, mount tables, and arbitrary
  filesystem access do not currently exist and must not be assumed.
- **Alternatives considered:**
  1. Raw block devices and partition tables (rejected: not supported by existing storage; would be a
     second storage engine).
  2. A separate OS package database (rejected: duplicates `PackageManager` identity/dependency/
     transaction responsibilities).
  3. A proposed logical volume catalog over existing backends with a backward-compatible package
     manifest extension (selected: volume metadata is policy over existing `StorageBackend` instances;
     OS release metadata extends the existing package model).
- **Selected decision:** Multiple OS installations coexist on independent logical volumes. A proposed
  `VolumeCatalog` (bounded, generation-checked, deterministically ordered) maps `VolumeId` values to
  existing storage backends/routes via proposed `VolumeRecord` entries (volumeId, kind, computerId,
  optional deviceComponentId, filesystemVersion, capacityBytes, quotaBytes, mountPath, readOnly,
  bootable, ownerPolicy, sequence, contentHash). The boot catalog is a proposed versioned record with
  bounded entries (proposed: ≤ 32 entries, ≤ 65,536 bytes) supporting default/priority/manual/timeout/
  recovery selection. OS installation identity (`osId` + version + content hash) is distinct from
  display name. OS release/package identity reuses the existing `PackageId`/`SemanticVersion`/archive
  hash model through a backward-compatible versioned manifest extension. Volume-to-physical-storage
  mapping decorates `StorageDeviceRouter` without replacing it. Missing/unavailable devices reject
  operations without deleting committed data. Installation/update/rollback/removal are atomic
  transactions with a single active/catalog descriptor as commit point. **Compatibility:** reuses
  `StorageBackend`, `ComputerFileSystem`, `ProgramRepository`, `StorageDeviceRouter`, `PackageManager`,
  `PackageArchiveCodec`, `PackageManifest`. Does not assume partition tables, mount tables, or
  arbitrary filesystem permissions — those are proposed policy layers.
- **Technical justification:** Logical volumes over existing backends require no storage engine change.
  The volume catalog is bounded metadata with generation-checked atomic writes, matching existing
  persistence patterns. Package manifest extension preserves one identity/dependency graph.
- **Security implications:** Volume records do not grant access by themselves; the kernel/security
  manager and host storage boundary enforce policy. Shared data volumes have explicit per-OS access
  policies (read-only/read-write/denied). An OS is not assumed to understand another OS's filesystem.
- **Compatibility implications:** Existing `StorageIdentifier` namespaces, `StorageProfile` defaults,
  `/system/os` M26 slots, and `/system/packages` database are preserved. Proposed volume/catalog
  records use new versioned codecs; no migration of existing records.
- **Persistence and migration implications:** Volume and boot catalog records use strict UTF-8, CRC,
  bounded counts, duplicate rejection, and trailing-data rejection. M26 `OsPackage` v1 remains
  decodable; a future migration adapter may convert legacy images after full validation without
  silently rewriting old slots.
- **Required future tests:** Multi-entry catalog selection (default/priority/manual/timeout/recovery);
  volume round-trip and routing; missing/unavailable device behavior; interrupted install/update
  atomicity; multi-OS coexistence with shared-data policies; M26 regression; corrupt catalog rejection.
- **Implementation boundary:** This ADR freezes the multi-boot and volume model. It does not implement
  a volume catalog, boot catalog, partition system, or mount manager. Those are future OS-3/OS-5
  deliverables.

---

## ADR-G: Kernel, Processes, and Scheduler

- **Status:** ACCEPTED (priority scheduling sub-decision: DEFERRED)
- **Problem:** The kernel must provide process management, memory policy, and scheduling integration
  on top of the canonical scheduler without creating a second scheduler. Process identity must map to
  canonical task identity. Priority scheduling requirements must be resolved without breaking the
  cooperative model.
- **Alternatives considered:**
  1. A guest-implemented priority scheduler (rejected: cannot guarantee fairness or hard resource
     bounds; violates ADR-A).
  2. A second task allocator for processes (rejected: duplicates scheduler identity).
  3. Process ID = canonical scheduler task ID, round-robin scheduling, advisory priorities only
     (selected: reuses existing scheduler identity and fairness model; priority preemption deferred
     pending a canonical scheduler extension).
- **Selected decision:** The kernel is a Power Up! guest program providing process/memory/filesystem/
  device/permission/IPC/power/service policy. **Process identity:** `ProcessId` is a positive `long`
  equal to the canonical scheduler task ID of the process root, allocated by the existing `Scheduler`
  and never reused within a boot. A process may contain existing guest async tasks inside its root
  `VmExecutionSession`; those remain under the same VM and memory accounting. A process with multiple
  independent root scheduler tasks requires a future canonical runtime contract mapping a process to a
  bounded set of task IDs. **Lifecycle:** `CREATED` → `STARTING` → `RUNNABLE` ↔ `SUSPENDED` →
  `TERMINATING` → `TERMINATED` / `FAILED`, with atomic creation and cleanup. **Resource accounting:**
  logical RAM ownership remains with the host's `ResourceAccounting`/`ManagedHeap`;
  `HardwareExecutionProfile.MemorySnapshot` caps guest RAM at 268,435,456 bytes. Suspended tasks remain
  accounted while retained. **Scheduling:** existing cooperative round-robin with logical waits and
  bounded cycles; no priority preemption. **Priority sub-decision (DEFERRED):** a future priority field
  may be advisory in manifests, but hard priority scheduling requires a separately reviewed canonical
  `Scheduler` extension defining ordering, starvation prevention, and resource accounting. **IPC:**
  bounded typed envelopes with host-validated sender/receiver identity. **Kernel crash:** stop kernel
  context at a safe boundary, preserve diagnostics, request recovery boot; no live VM serialization.
  **Persistence:** only stable process metadata (IDs, states, program references) is persisted; live
  frames, stacks, and open handles are never persisted.
- **Technical justification:** Mapping process ID to scheduler task ID reuses the existing identity
  allocator (`nextTaskId` in `Scheduler`). Round-robin with budgets already provides fairness and
  backpressure. Deferring priority avoids changing scheduler semantics without implementation
  evidence.
- **Security implications:** The kernel is privileged only relative to other guest components; it
  remains untrusted relative to the host. It cannot bypass host sandbox, create a second scheduler,
  or access another computer's processes. Process isolation is enforced by the host through task
  ownership and capability checks.
- **Compatibility implications:** No change to `Scheduler`, `SchedulerProfile`, `TaskSnapshot`,
  `TaskStatus`, or VM semantics. Existing round-robin behavior is preserved. A future priority
  extension would be a canonical scheduler change requiring its own compatibility review.
- **Persistence and migration implications:** Process records persist stable IDs and metadata only.
  No live execution state is serialized. Existing checkpoint formats (`VmCheckpointCodec`,
  `SchedulerCheckpoint`) remain authoritative for supported state.
- **Required future tests:** Process creation/termination/cancellation atomicity; multi-task process
  mapping (when defined); per-process memory limits and GC; suspended-task retention; IPC isolation;
  kernel crash recovery; round-robin fairness under load; priority advisory-only behavior.
- **Implementation boundary:** This ADR freezes the kernel/process/scheduler contract. It does not
  implement a kernel, process manager, IPC system, or scheduler extension. The priority scheduling
  sub-decision is DEFERRED pending a canonical scheduler extension design.

---

## ADR-H: Driver Architecture

- **Status:** DEFERRED
- **Prerequisite:** Design and review of a versioned, host-authorized device binding extension that
  preserves `DeviceOperationDefinition` validation while allowing custom driver operations. The
  current `DeviceBindingRegistry.standard()` registers only `DeviceApis.operations()` and rejects
  unknown operations; `DeviceOperationDefinition` uses the fixed `Capability` enum and
  `DeviceModules.MODULES`. A binding extension design must resolve: operation versioning, capability
  mapping for new typed capabilities, adapter implementation ownership, and backward compatibility
  with existing bindings.
- **Problem:** The three official driver classes (Standard, Custom, Advanced) and their lifecycle must
  be preserved, but the authorization mechanism for new typed device bindings cannot be frozen while
  the host binding registry rejects unknown operations.
- **Alternatives considered:**
  1. Drivers invoke only existing fixed operations (rejected: makes custom drivers for custom hardware
     models impossible).
  2. A parallel driver registry (rejected: violates no-duplicate-systems rule).
  3. Freeze the three-class architecture and lifecycle now; defer the binding authorization mechanism
     (selected: the class model, manifest, and lifecycle are implementable as architecture; the binding
     extension requires host design work).
- **Selected decision (architecture frozen, binding deferred):** The three driver classes are preserved:
  **Standard Driver** (game-shipped, host-pinned identity/hash), **Custom Driver** (player-written
  through standard Power Up! API, owner/server authorization), **Advanced Driver** (broader hardware
  access under explicit host-granted permissions and strict sandboxing). A driver manifest must never
  grant its own permissions; `grantedCapabilities` is a host-authoritative result. Proposed manifest
  fields: `driverId`, semantic `version`, `apiVersion`, `driverClass`, target `HardwareModelKey`/platform
  requirements, `entryPoint`, `requiredCapabilities`, `requestedCapabilities`, `dependencies`,
  `resourceLimits`, `contentHash`. Proposed lifecycle: `INSTALLED` → `VALIDATING` → `READY` → `LOADING`
  → `INITIALIZING` → `INITIALIZED` → `RUNNING` ↔ `STOPPED` → `UNLOADING` → `UNLOADED`, with
  `FAILED`/`QUARANTINED` for containment. Atomic replacement uses an inactive package generation and
  active-descriptor commit. Driver crash isolation quarantines the driver and stops dependents without
  requiring full restart for non-critical failures. Hardware removal triggers revalidation and safe
  suspension. **Forbidden:** arbitrary Java reflection, native code execution, filesystem escape,
  unrestricted host access. Custom hardware models expose capabilities through existing Stage 4
  engineering registration (`EngineeringModelConverter` → `HardwareModel` with `CUSTOM` origin) and
  metadata, but a new guest operation additionally requires an authorized host binding — which is the
  deferred part of this ADR.
- **Technical justification:** The class model, manifest structure, and lifecycle state machine are
  well-defined and consistent with existing package/storage patterns. The binding authorization
  mechanism cannot be responsibly frozen because the current host registry has no extension point for
  custom operations, and designing that extension requires host architecture decisions (versioning,
  capability mapping, adapter ownership) beyond documentation scope.
- **Security implications:** Advanced drivers require separate explicit host permission. No driver can
  self-elevate, bypass the sandbox, or access unauthorized devices. Quarantine contains malicious
  drivers. The deferred binding design must preserve these guarantees.
- **Compatibility implications:** Existing `DeviceBindingRegistry`, `DeviceOperationDefinition`,
  `Capability` enum, and `DeviceModules.MODULES` remain unchanged. A future binding extension must be
  backward-compatible with existing operation definitions. Driver manifests are new records; no
  migration of existing data.
- **Persistence and migration implications:** Driver packages use the existing package identity model
  (`PackageId`, `SemanticVersion`, archive hash) with a versioned driver manifest extension. No
  migration of existing packages. Loaded driver state is bounded and not persisted as live objects.
- **Required future tests (after binding prerequisite is resolved):** Lifecycle atomicity; manifest/PBC
  validation; capability spoofing rejection; custom model capability discovery; device removal during
  active driver; crash quarantine and recovery; unload safety; dependency resolution; M26 and Stage 1–8
  regression.
- **Implementation boundary:** This ADR preserves the three-class driver architecture and lifecycle as
  frozen contracts, but the dynamic binding authorization mechanism is **DEFERRED**. No driver
  implementation, manifest codec, or binding extension is authorized by this ADR. OS-6 (Driver system)
  cannot start until the binding prerequisite is resolved.

---

## ADR-I: Permissions and Capabilities

- **Status:** ACCEPTED
- **Problem:** Host capabilities, OS-level permissions, user/administrator principals, service
  principals, driver principals, filesystem permissions, and process ownership must have a clear
  authority hierarchy with deny-by-default behavior. An OS permission must never bypass a host
  capability check.
- **Alternatives considered:**
  1. OS permissions as the sole enforcement layer (rejected: guest policy cannot enforce its own
     sandbox; host must remain root of trust).
  2. Host capabilities as the sole layer with no OS policy (rejected: cannot support multi-user OS
     concepts like volume permissions and process control).
  3. Layered model: host capabilities (hard enforcement) + OS permissions (guest policy) + principals
     (identity), with deny-by-default (selected: preserves host authority while enabling OS policy).
- **Selected decision:** The authority hierarchy is: **host capabilities** (hard, server-enforced,
  existing `Capability` enum + `CapabilityProfile` + `DeviceExecutionContext`) > **OS permissions**
  (guest policy, proposed `PermissionId` records) > **principal assertions** (identity claims, never
  self-granted). Principals: **User** (server-derived owner UUID), **Administrator** (separately
  server-authorized role, cannot override host sandbox), **Process** (canonical `ProcessId`), **Service**
  (stable `ServiceId`), **Driver** (stable `DriverId`). Filesystem permissions are OS-level policy over
  existing `ComputerFileSystem`/`VirtualPath` confinement. Process ownership maps to canonical task
  identity. **Deny-by-default:** unknown scopes, unknown capabilities, and unlisted operations are
  denied. **Grant lifecycle:** grants are created by host/server authorization (never by manifests),
  persisted as stable records with integrity checks, revocable by the owner/server, audited through
  bounded diagnostics, and invalidated when hardware changes (profile fingerprint change triggers
  revalidation). An OS permission can restrict but never expand host capabilities.
- **Technical justification:** The existing `DeviceExecutionContext`/`CapabilityProfile` model already
  implements host-enforced capability checks. Layering OS permissions on top as guest policy preserves
  this boundary. Server-derived ownership (`HardwareRuntimeManager.requireOwner`,
  `DevicePlatformService.requireOwner`) provides the principal identity anchor.
- **Security implications:** A custom kernel, driver, or OS cannot elevate itself. Cross-computer and
  cross-owner access is denied by default. Manifest-declared capabilities are requests, not grants.
  Audit diagnostics are bounded and free of secrets or cross-owner information.
- **Compatibility implications:** Existing `Capability` enum values and `CapabilityProfile` semantics
  are unchanged. Proposed `PermissionId` and principal records are new guest policy objects; they do
  not alter host capability checks. No migration of existing data.
- **Persistence and migration implications:** Permission records are bounded, versioned, integrity-
  checked stable records. Grants are invalidated on hardware change (profile fingerprint mismatch).
  Revocation takes effect on next capability check. No live principal objects are persisted.
- **Required future tests:** Capability spoofing rejection; OS permission cannot bypass host check;
  cross-process/computer/owner isolation; grant creation/persistence/revocation/audit; hardware-change
  invalidation; administrator role cannot override host sandbox; default-deny for unknown operations.
- **Implementation boundary:** This ADR freezes the authority hierarchy and permission model. It does
  not implement a permission manager, principal system, or grant persistence. Those are future kernel/
  security service deliverables.

---

## ADR-J: Lazy Loading and Memory

- **Status:** ACCEPTED
- **Problem:** The architecture must distinguish persistent files/packages on storage, installed but
  unloaded modules, loaded modules, active processes and execution frames, runtime caches, and temporary
  buffers. Loading, unloading, eviction, and resource exhaustion behavior must be defined while
  preserving Stage 8 logical RAM accounting. JVM heap usage must never be treated as simulated computer
  RAM.
- **Alternatives considered:**
  1. Eager loading of all OS components into RAM (rejected: violates bounded memory model; inactive
     data should remain on storage).
  2. Automatic swapping of live objects to disk (rejected: not equivalent to memory management; would
     require serializing live JVM/VM objects, which is forbidden).
  3. Explicit module states with storage/RAM boundaries and host-authoritative accounting (selected:
     matches existing `PackageModuleLoader` lazy import model and `ResourceAccounting`/`ManagedHeap`).
- **Selected decision:** Six distinct states are frozen: **persistent** (source/PBC/package bytes on
  storage, no guest objects), **installed-but-unloaded** (package installed, module not loaded),
  **loaded** (module metadata/code in canonical VM/module loader, RAM-accounted), **active** (module
  used by executing process/service/driver), **runtime cache** (bounded, RAM-accounted, cannot hide
  memory from accounting), and **temporary buffer** (bounded, operation-scoped). Loading follows the
  existing `PackageModuleLoader`/`StorageModuleLoader` lazy import pipeline. Unloading occurs only at
  safe scheduler/module boundaries with no active references; persistent bytes remain unchanged. The
  module lifecycle is `PERSISTENT` → `VALIDATING` → `LOADING` → `RESOLVED` → `INITIALIZED` → `ACTIVE` →
  `UNLOADING` → `UNLOADED` / `FAILED`. **Memory:** Stage 8 logical RAM accounting remains authoritative
  (`ResourceAccounting`/`ManagedHeap`, `VmExecutionProfile.maxMemoryBytes`,
  `HardwareExecutionProfile.MemorySnapshot` cap of 268,435,456 bytes). JVM heap usage is never
  substituted for guest RAM. Active frames, stacks, closures, generators, and retained objects remain
  in logical RAM; they are never automatically swapped to disk. Runtime caches are bounded and
  RAM-accounted. Resource exhaustion produces deterministic `MemoryError`/process failure with no
  partially committed guest state; GC reclaims released objects.
- **Technical justification:** The existing module loader already implements lazy loading through the
  import pipeline. The existing `ResourceAccounting`/`ManagedHeap` already provides logical memory
  accounting with GC. The proposed module states are a policy layer over these existing mechanisms.
- **Security implications:** A module cache cannot hide memory from accounting. Unloading cannot
  occur beneath active references. Persistent storage is not used as a swap target for live objects.
  Cross-computer memory isolation is preserved.
- **Compatibility implications:** No change to `PackageModuleLoader`, `StorageModuleLoader`,
  `ResourceAccounting`, `ManagedHeap`, `VmExecutionProfile`, or checkpoint formats. The module states
  are metadata/policy, not runtime changes.
- **Persistence and migration implications:** Only stable module/package identities and states are
  persisted. Live module objects, frames, and caches are never serialized. Existing checkpoint
  contracts remain authoritative for supported state.
- **Required future tests:** Lazy loading demonstrates inactive files remain on storage while active
  objects stay within RAM budget; module unload at safe boundaries; cache bounds and eviction;
  memory exhaustion and GC recovery; no live-object serialization; per-computer memory isolation.
- **Implementation boundary:** This ADR freezes the lazy-loading and memory model. It does not implement
  a module manager, cache, or memory policy service. Those are future kernel deliverables.

---

## ADR-K: Platform Compatibility

- **Status:** ACCEPTED
- **Problem:** The OS ecosystem must support Desktop, Laptop, Server, Microcontroller, and Embedded
  platform families with explicit minimum and optional capability/resource profiles. A microcontroller
  must not be assumed to run a full desktop OS configuration. Unknown metadata must produce explicit
  insufficient-information outcomes.
- **Alternatives considered:**
  1. One universal OS profile for all platforms (rejected: ignores platform constraints; MCU cannot
     run desktop workloads).
  2. Separate OS distributions per platform (rejected: duplicates development; violates single-runtime
     principle).
  3. Declared capability/resource profiles evaluated by the host against existing platform metadata
     (selected: reuses `DevicePlatformService`, `DevicePlatformMetadata`, `HardwareExecutionProfile`,
     and compatibility engine).
- **Selected decision:** Each platform family has an explicit capability and resource profile derived
  from existing metadata. An OS release declares minimum and optional requirements (platform family,
  architecture, minimum RAM/storage, firmware capabilities, device capabilities). The host evaluates
  requirements against the current `DesktopPlatformDefinition`, `DevicePlatformMetadata`,
  `DevicePlatformService` validation, and `HardwareExecutionProfile`. **Desktop:** general-purpose
  headless execution; replaceable components; GUI only when future display/input/rendering capabilities
  exist. **Laptop:** battery/charging constraints; integrated and replaceable components; thermal
  limits; sleep/power profiles are future policy. **Server:** single/multi-socket; memory banks;
  storage aggregation; long-running services; no clustering. **Microcontroller:** constrained
  CPU/RAM/flash; typed GPIO/UART/I2C/SPI/CAN/ADC/PWM pins; small bounded workloads; no desktop
  assumptions. **Embedded:** shared constrained model with specialized integrated devices; declared
  device requirements. **Outcome semantics:** missing required metadata → `INSUFFICIENT_INFORMATION`;
  known requirement violated → `INCOMPATIBLE` or `OPERATIONALLY_BLOCKED`; optional capabilities are
  discovered and reported, never fabricated. All families use the same canonical VM and scheduler.
- **Technical justification:** The existing Stage 7 platform system (`DevicePlatformService`,
  `DevicePlatformMetadata`, platform families) and Stage 8 `HardwareExecutionProfile` already provide
  the metadata and validation outcomes needed. Declaring requirements in a manifest and evaluating
  them against hardware is a policy layer, not a new compatibility engine.
- **Security implications:** An OS manifest cannot grant capabilities by declaring them; requirements
  are checked against actual hardware. Unknown capabilities are not granted. Cross-platform execution
  uses the same host-enforced sandbox.
- **Compatibility implications:** No change to platform definitions, `DevicePlatformService`, or
  `HardwareExecutionProfile`. OS release manifests reference existing platform keys and capability
  metadata. No migration of existing platform data.
- **Persistence and migration implications:** Platform compatibility results are derived at validation
  time, not persisted as authoritative state. Unresolved platform references are retained
  diagnostically. Existing platform persistence formats are unchanged.
- **Required future tests:** Each platform family with valid and invalid OS configurations; unknown/
  unresolved metadata produces `INSUFFICIENT_INFORMATION`; MCU rejects desktop-only requirements;
  laptop battery/charging constraints; server multi-socket aggregation; same-runtime execution across
  all families.
- **Implementation boundary:** This ADR freezes the platform compatibility model. It does not implement
  OS release manifests, compatibility evaluation services, or platform-specific OS images. Those are
  future OS-5/OS-8 deliverables.

---

## ADR-L: GUI Boundary

- **Status:** ACCEPTED
- **Problem:** The initial OS target must be headless. The future GUI subsystem boundary (display
  discovery, input devices, rendering, window management, graphics resource limits) must be defined
  without making GUI a dependency of the initial OS. Current runtime has no display rendering or input
  delivery implementation.
- **Alternatives considered:**
  1. GUI as a core OS dependency (rejected: no display/input/rendering implementation exists; would
     fabricate functionality).
  2. No GUI design at all (rejected: product vision includes a desktop environment eventually).
  3. Headless initial OS with GUI as a separate later layer with explicit boundaries (selected:
     matches current implementation reality and product vision).
- **Selected decision:** The initial OS target is **headless**. GUI is a separate future layer (`GUI-1`
  in the roadmap) with explicit boundaries: **display discovery** (via existing `DisplaySpecification`,
  `HostPort`, peripheral connection metadata — discovery inputs only, no rendering), **input devices**
  (future keyboard/mouse event delivery through authorized drivers), **rendering** (bounded draw
  operations and frame deadlines to isolated GUI processes; no shader engine or framebuffer renderer
  is claimed), **window management** (window identities, stacking, lifecycle, focus — bounded metadata),
  and **graphics resource limits** (bounded windows, frames, events, framebuffer bytes, input queues).
  GUI must not be a dependency for the headless OS. A GUI failure falls back to headless shell/recovery.
  No live Minecraft client objects are serialized; rendering/input work must not create unmanaged host
  threads or block the server tick.
- **Technical justification:** Existing peripheral/display metadata provides discovery inputs without
  implementing rendering. Keeping GUI separate preserves the headless-first roadmap and avoids
  claiming functionality that does not exist. The scheduler and server tick remain the execution
  boundary for any future GUI work.
- **Security implications:** GUI processes are isolated with separate memory, capability, event-queue,
  and storage limits. Input/rendering capabilities require explicit host grants. A GUI crash cannot
  corrupt committed OS or user data.
- **Compatibility implications:** No change to existing display/peripheral hardware models or runtime.
  No guest GUI API exists today; all GUI APIs are proposed. Headless operation is fully supported by
  existing terminal/shell contracts.
- **Persistence and migration implications:** No GUI state is persisted as live objects. Future
  window/framebuffer records would use bounded versioned codecs. No migration required.
- **Required future tests (after GUI-1 approval):** Display discovery with missing/unknown hardware;
  input routing to authorized processes; window lifecycle atomicity; graphics resource limits;
  headless fallback on GUI failure; no server-tick monopolization; cross-computer display isolation.
- **Implementation boundary:** This ADR freezes the GUI boundary as a separate future layer. It does
  not implement any GUI component, display server, window manager, input system, or rendering API.
  GUI-1 requires separate explicit approval.

---

## Cross-decision dependencies

| Decision | Depends on | Blocks |
| --- | --- | --- |
| ADR-A | — | All other ADRs |
| ADR-B | ADR-A | ADR-C, ADR-D, ADR-E, ADR-F |
| ADR-C | ADR-A, ADR-B | ADR-D, ADR-E |
| ADR-D | ADR-A, ADR-B, ADR-C | ADR-E |
| ADR-E | ADR-A, ADR-C, ADR-D | ADR-F, ADR-G |
| ADR-F | ADR-A, ADR-E | ADR-G, ADR-H, ADR-J |
| ADR-G | ADR-A, ADR-E, ADR-F | ADR-H, ADR-I, ADR-J |
| ADR-H | ADR-A, ADR-G (**DEFERRED: binding extension design**) | OS-6 implementation |
| ADR-I | ADR-A, ADR-G | ADR-H, ADR-J |
| ADR-J | ADR-A, ADR-G | ADR-H |
| ADR-K | ADR-A | ADR-F, ADR-E |
| ADR-L | ADR-A, ADR-G | GUI-1 (separate approval) |

## Readiness summary

- **ACCEPTED (11):** ADR-A, ADR-B, ADR-C, ADR-D, ADR-E, ADR-F, ADR-G, ADR-I, ADR-J, ADR-K, ADR-L
- **DEFERRED (1):** ADR-H — prerequisite: versioned, host-authorized device binding extension design
- **Sub-decision DEFERRED (1):** ADR-G priority scheduling — prerequisite: canonical scheduler extension
  design with ordering, starvation prevention, and resource accounting
