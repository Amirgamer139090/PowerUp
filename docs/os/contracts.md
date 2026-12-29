# OS Architecture Contracts

> **Status: OS-0 contracts frozen; OS-1 firmware storage and OS-2 restricted firmware execution implemented where marked.** This document is
> the single authoritative definition for each major OS contract. Other documents link here rather than
> duplicating specifications. Source references were verified against the audited source tree. Proposed
> APIs and records are illustrative, not implemented; OS-1 storage and OS-2 execution APIs are identified explicitly.

## Contract index

| Contract | Authoritative definition | Status |
| --- | --- | --- |
| Execution pipeline | ADR-A in [decisions.md](decisions.md#adr-a-execution-and-trust-architecture) | ACCEPTED |
| Firmware storage | ADR-B + [firmware.md](firmware.md) §1–6 | IMPLEMENTED (OS-1 storage) |
| Firmware execution | ADR-C + [firmware.md](firmware.md) §7 | IMPLEMENTED (OS-2 restricted execution) |
| Recovery | ADR-D in [decisions.md](decisions.md#adr-d-independent-recovery-architecture) | ACCEPTED |
| Boot chain | ADR-E + [boot-process.md](boot-process.md) §2 | ACCEPTED |
| Multi-boot and volumes | ADR-F + [storage-and-packages.md](storage-and-packages.md) §2 | ACCEPTED |
| Kernel and processes | ADR-G + [kernel.md](kernel.md) §3 | ACCEPTED |
| Drivers | ADR-H + [drivers.md](drivers.md) | DEFERRED (binding) |
| Permissions and capabilities | ADR-I + [security-model.md](security-model.md) | ACCEPTED |
| Lazy loading and memory | ADR-J + [storage-and-packages.md](storage-and-packages.md) §6 | ACCEPTED |
| Platform compatibility | ADR-K + [compatibility-matrix.md](compatibility-matrix.md) | ACCEPTED |
| GUI boundary | ADR-L + [architecture.md](architecture.md) §10 | ACCEPTED |

---

## C-01: Execution pipeline contract

**Authority:** ADR-A. **Status:** ACCEPTED.

Every guest component (firmware, bootloader, kernel, driver, service, application) executes through:

```text
Power Up! source
  -> Lexer / Parser / Validator / NameResolver
  -> Compiler / SourceCompiler
  -> PbcModule / PbcCodec / PbcVerifier / PbcVerificationProfile
  -> Scheduler / SchedulerProfile / TaskSnapshot
  -> VirtualMachine / VmExecutionSession / VmExecutionProfile
  -> DeviceExecutionContext / CapabilityProfile / DeviceBindingRegistry
  -> StorageBackend / ComputerFileSystem / ProgramRepository
```

**Invariants:**
- Exactly one compiler, PBC format, verifier, scheduler, and VM.
- PBC v1/v2 formats are unchanged; no new bytecode format.
- Host enforcement (capabilities, resources, ownership, storage confinement) is always active.
- No guest component can execute outside the canonical scheduler.

**Existing APIs:** `Lexer`, `Parser`, `Validator`, `NameResolver`, `Compiler`, `SourceCompiler`,
`PbcModule`, `PbcCodec`, `PbcVerifier`, `Scheduler`, `VirtualMachine`, `VmExecutionSession`,
`DeviceExecutionContext`, `CapabilityProfile`.

**Proposed extensions:** Narrowed profiles implementing `RuntimeHardwareProfile` for firmware/boot
stages. No new profile type is required.

---

## C-02: Firmware storage contract

**Authority:** ADR-B. **Status:** IMPLEMENTED for OS-1 storage and image management; firmware execution
remains proposed. **Detail:** [firmware.md](firmware.md).

Firmware storage is a dedicated `StorageBackend` instance bound to exactly one computer and motherboard
component instance through `FirmwareStorageBinding`. The implementation is in
`dev.powerup.hardware.firmware`; it does not change `StorageIdentifier` namespaces or guest VFS.

**Implemented record paths:**
| Path | Purpose |
| --- | --- |
| `data/firmware/active.bin` | Versioned active-state, installation, selection, and pending-update record |
| `data/firmware/images/<imageId>.bin` | Immutable verified image envelope and content |
| `data/firmware/candidates/<imageId>.bin` | Staged content during an atomic update |

**Implemented default bounds:** total capacity 8,388,608 bytes; primary/custom/recovery content
1,048,576 bytes each; active metadata 65,536 bytes; four custom images; two primary images including
history; eight total images; 64 storage records; 32,768-byte image metadata allowance; 64 diagnostics.

**Invariants:**
- Firmware records are not exposed through guest `/data` or ordinary HDD/SSD routing.
- Image content and immutable technical metadata are separate from mutable installation and selection
  metadata; display names are never identity keys.
- Active-state replacement is the atomic selection/commit point; pending candidates are reconciled on
  reload without changing the previous active image.
- Recovery images are write-once in OS-1 and are protected from ordinary updates.
- Motherboard replacement creates a new binding; old regions are diagnostic only.

**Implemented APIs:** `FirmwareStorage`, `FirmwareStorageManager`, `FirmwareImage`,
`FirmwareImageMetadata`, `FirmwareImageInstallation`, `FirmwareImageCodec`, `FirmwareStorageCodec`,
`FirmwareCompatibility`, and the host operations in `FirmwareServerRuntime`.

**Persistence:** the new `powerup_firmware_storage` SavedData type reuses `ComputerStorageBackend`
serialization. Existing Stage 1–8 SavedData formats are unchanged. Firmware execution, PIOS, recovery
execution, and emergency reflash remain proposed.

---

## C-03: Firmware execution contract

**Authority:** ADR-C in [decisions.md](decisions.md#adr-c-pios-and-restricted-firmware-execution). **Status:** IMPLEMENTED (OS-2). **Detail:** [firmware.md](firmware.md) §7.

PIOS and custom firmware execute as Power Up! PBC through the canonical runtime with a narrowed
immutable profile implementing `RuntimeHardwareProfile`.

**Implemented profile bounds (`FirmwareExecutionProfile`):**
| Resource | Bound |
| --- | --- |
| RAM | 4,194,304 bytes (4 MiB) |
| Instructions/tick | ≤ 100,000 (existing Stage 8 ceiling) |
| Total instructions | 1,000,000 per boot session |
| Tasks | 1 active boot-stage task |
| Capabilities | Default: `SYSTEM`, `TIME` only (default-deny, ≤ 64) |
| Diagnostics | ≤ 64 entries |
| Device quota | 64 operations, 4 KiB payload, 0 messages, 0 storage bytes |

**Implemented guest API (default-deny, host-mediated):**
PIOS receives seven scalar arguments (platform_family, architecture, firmware_version,
memory_bytes, cpu_cores, has_storage, has_power) derived from actual `DesktopComputer`
hardware state. It returns an integer status code (0=READY, 1=INCOMPATIBLE,
2=INSUFFICIENT_INFORMATION, 3=ERROR). No dict/list literals or method calls are used
because the language subset does not support them. No generic unrestricted host bridge exists.

**Forbidden:** arbitrary filesystem, OS data paths, host process, Java reflection, network/host
filesystem, Minecraft internals, another computer's records.

**Invariants:**
- At most one boot-stage execution context active per computer at a time.
- Stage transitions stop/suspend the previous context and release device contexts.
- Hardware profile change invalidates the firmware context.
- PIOS ships as a real Power Up! program resource (`src/main/resources/dev/powerup/firmware/pios.pu`).

**Implemented APIs:** `FirmwareExecutionProfile`, `FirmwareExecutionCoordinator`,
`FirmwareStartupResult`, `FirmwareStartupStatus`, `PiosProvisioner`.

---

## C-04: Recovery contract

**Authority:** ADR-D in [decisions.md](decisions.md#adr-d-independent-recovery-architecture). **Status:** ACCEPTED; OS-1 implements recovery image storage only, while recovery execution and emergency reflash remain proposed. **Detail:** [firmware.md](firmware.md) §5 and §7.

Two independent recovery levels are proposed:

1. **Recovery firmware (proposed execution):** a verified image in the dedicated firmware region,
   stored under `data/firmware/images/<imageId>.bin` with role `RECOVERY`. A future restricted firmware
   environment would execute it without trusting active firmware or OS and could restore known-good
   images or select PIOS. OS-1 does not execute this image.
2. **Host-authorized emergency reflash (proposed):** the server owner restores a future pinned
   default-PIOS resource through a proposed server-side installation path. Host infrastructure, not a
   guest OS.

The execution and recovery invariants below are proposed; OS-1 implements only verified recovery
storage, recovery-region protection, and deterministic persistence.

**Invariants:**
- Recovery never requires broken firmware or installed OS to execute.
- Recovery preserves user data and OS volumes; never formats `/data`, `/programs`, `/system/packages`.
- Recovery images are player-replaceable only through owner/server authorization.
- Automatic recovery attempts bounded (≤ 3 per power cycle) before explicit host intervention.
- SHA-256 provides integrity, not authentication; signature scheme is a future decision.

**Failure matrix:**
| Failure | Recovery path |
| --- | --- |
| Corrupted active firmware | Recovery firmware (Level 1) |
| Interrupted firmware update | Previous active descriptor intact; retry or Level 1 |
| Corrupted boot catalog | Recovery firmware restores catalog from known-good source |
| Incomplete OS installation | Recovery boot entry or previous OS generation |
| Kernel startup failure | Recovery boot entry |
| Missing/damaged main storage | Level 1 recovery firmware + Level 2 reflash if needed |

---

## C-05: Boot chain contract

**Authority:** ADR-E. **Status:** ACCEPTED. **Detail:** [boot-process.md](boot-process.md) §2.

**Boot stages:** host startup → firmware init → POST/discovery → firmware-to-bootloader handoff →
boot catalog resolution → OS loader → kernel init → driver/service startup → OS ready.

**Proposed states:** `POWER_OFF`, `FIRMWARE_LOAD`, `POST`, `BOOT_DEVICE_SCAN`, `BOOTLOADER`,
`OS_LOADER`, `KERNEL_INIT`, `SERVICES`, `USER_ENV`, `RECOVERY`, `FAULT`.

**Transition ownership:**
| Stage | Owner |
| --- | --- |
| Power on/off | Host |
| Firmware init, POST, discovery, handoff | Firmware (guest) |
| Boot catalog resolution, entry selection | Bootloader (guest) |
| OS loader, kernel loading | OS loader (guest) |
| Kernel init, service/driver startup | Kernel (guest) |
| Profile validation, resource enforcement | Host |

**M26 mapping:** existing `OsState` values (`NO_OS`, `BOOTLOADER`, `BOOTING`, `READY`, `RECOVERY`,
`BOOT_ERROR`) remain the legacy single-active-OS contract, mapped to proposed states as an adapter.
M26 `OsPackage` format 1 and `/system/os` slots are preserved without migration.

**Invariants:**
- Each stage executes with a narrowed profile; capabilities do not transfer implicitly.
- Timeouts use logical ticks; automatic retries are bounded.
- Failure diagnostics enter `RECOVERY` (valid recovery entry) or `FAULT` (none).
- Boot state records persist stable IDs and diagnostics, never live VM frames.

---

## C-06: Multi-boot and volume contract

**Authority:** ADR-F. **Status:** ACCEPTED. **Detail:** [storage-and-packages.md](storage-and-packages.md) §2.

**Proposed `VolumeRecord`:** volumeId, kind, computerId, optional deviceComponentId, filesystemVersion,
capacityBytes, quotaBytes, mountPath, readOnly, bootable, ownerPolicy, sequence, contentHash.

**Proposed `VolumeCatalog`:** bounded, deterministically ordered volume records with generation/sequence/
hash, stored in boot/system volume with revision-checked atomic writes.

**Boot catalog (proposed):** ≤ 32 entries, ≤ 65,536 bytes. Entry fields: bootEntryId, osId, osVersion,
volumeId, loaderEntry, kernelEntry, priority, default flag, timeoutTicks, requiredCapabilities,
platformRequirements, recovery flag, sequence, hash.

**Selection policy:** explicit manual request > default entry > deterministic priority > recovery.
Timeout selects default or recovery deterministically.

**Invariants:**
- Volume records do not grant access by themselves; kernel/security + host enforce policy.
- Shared data volumes have explicit per-OS access policies (read-only/read-write/denied).
- OS installation identity (osId + version + content hash) is distinct from display name.
- Installation/update/rollback/removal are atomic transactions with a single commit descriptor.
- No partition tables, mount tables, or arbitrary filesystem access are assumed.

**Existing APIs reused:** `StorageBackend`, `ComputerFileSystem`, `StorageDeviceRouter`,
`ProgramRepository`, `PackageManager`, `PackageArchiveCodec`, `PackageManifest`.

**OS-5 implementation note:** C-06 is implemented with documented limitations in
`dev.powerup.runtime.computer.volume` and `dev.powerup.runtime.computer.release` (see
[storage-and-packages.md](storage-and-packages.md) §10): logical volumes over existing
`StorageBackend` instances with the strict `VLC1` catalog codec and generation-checked persistence
(`data/volumes/catalog.bin`); the mount/access contract with authorization, path confinement,
read-only enforcement, and stale-generation rejection; OS release packages reusing the existing
`PackageId`/`SemanticVersion`/archive-entry model with the strict `PUPR` codec and host-side
validation against the hardware profile and `KernelAbi.ABI_VERSION`; and the staged installation
protocol with atomic COMMITTED-record commit, rollback, upgrade preservation, and `reconcile()`
recovery (`data/volumes/installations.bin`, strict `INS1` codec). Storage layout uses the `data`
namespace because `StorageIdentifier` does not permit `/os/...` or `/system/...` paths.

---

## C-07: Kernel and process contract

**Authority:** ADR-G. **Status:** ACCEPTED. **Detail:** [kernel.md](kernel.md) §3.

**Process identity:** `ProcessId` = positive `long` equal to canonical scheduler task ID of process
root, allocated by existing `Scheduler`, never reused within a boot. A process may contain guest async
tasks inside its root `VmExecutionSession`. Multi-root processes require a future canonical runtime
contract.

**Process lifecycle:** `CREATED` → `STARTING` → `RUNNABLE` ↔ `SUSPENDED` → `TERMINATING` →
`TERMINATED` / `FAILED`. Creation is atomic; failed creation leaves no partial record.

**Scheduling:** existing cooperative round-robin with logical waits and bounded cycles. No priority
preemption. Priority fields are advisory only until a canonical scheduler extension is designed
(**DEFERRED sub-decision**).

**Memory:** host `ResourceAccounting`/`ManagedHeap` remains authoritative. Guest RAM cap:
268,435,456 bytes (`HardwareExecutionProfile.MAX_LOGICAL_RAM_BYTES`). Suspended tasks remain
accounted. JVM heap is never substituted for guest RAM.

**IPC:** bounded typed envelopes (MessageId, sender, receiver, type, payload bytes, sequence,
capability requirements, deadline ticks). Host validates sender/receiver identity and permissions.

**Kernel crash:** stop kernel context at safe boundary, preserve diagnostics, request recovery boot.
No live VM serialization.

**Persistence:** only stable process metadata (IDs, states, program references). Live frames, stacks,
open handles are never persisted.

**OS-4 implementation note:** C-07 is implemented with documented limitations in
`dev.powerup.runtime.computer.kernel` (see [kernel.md](kernel.md) §OS-4): `ProcessId` equals the
canonical scheduler task ID; atomic creation; terminal-state-preserving reconciliation; suspend/resume
explicitly unsupported; a fixed versioned Kernel ABI v1 (`powerup.kernel.abi`); a default-deny
`SYSTEM`/`TIME` kernel profile; and generation-checked `KPR1` metadata persistence over the existing
`StorageBackend`. Memory enforcement remains computer-level via the shared canonical accounting.

**OS-4 execution invariant:** `KernelImage` carries only authoritative PBC bytes (no independently
trusted `PbcModule` input). The module registered with the canonical scheduler is exactly the module
produced by decoding and verifying those bytes at the `KernelCoordinator.start` boundary, after the
SHA-256 content-hash check and the `kernel_main` entry-point check on the same decoded module. Memory
and instruction budget violations are reported with distinct stable ABI error codes
(`ERR_MEMORY_LIMIT_EXCEEDED` -5, `ERR_INSTRUCTION_LIMIT_EXCEEDED` -11).

---

## C-08: Driver contract

**Authority:** ADR-H. **Status:** DEFERRED (binding authorization mechanism).
**Detail:** [drivers.md](drivers.md).

**Three driver classes (frozen):**
| Class | Origin | Trust model |
| --- | --- | --- |
| Standard | Game-shipped | Host-pinned identity/hash; ordinary capabilities only |
| Custom | Player-written | Owner/server authorization; declared capabilities; no self-grant |
| Advanced | Player/mod-authored | Separate advanced permission; stricter restrictions; host review |

**Proposed manifest fields:** driverId, version, apiVersion, driverClass, target HardwareModelKey/
platform, entryPoint, requiredCapabilities, requestedCapabilities, dependencies, resourceLimits,
contentHash. `grantedCapabilities` is host-authoritative; a manifest never grants its own permissions.

**Proposed lifecycle:** `INSTALLED` → `VALIDATING` → `READY` → `LOADING` → `INITIALIZING` →
`INITIALIZED` → `RUNNING` ↔ `STOPPED` → `UNLOADING` → `UNLOADED`, with `FAILED`/`QUARANTINED`.

**Deferred:** the host-authorized binding extension for custom driver operations. Current
`DeviceBindingRegistry.standard()` registers only `DeviceApis.operations()` and rejects unknown
operations; `DeviceOperationDefinition` uses fixed `Capability` enum and `DeviceModules.MODULES`.

**Forbidden:** Java reflection, native code, filesystem escape, unrestricted host access.

---

## C-09: Permission and capability contract

**Authority:** ADR-I. **Status:** ACCEPTED. **Detail:** [security-model.md](security-model.md).

**Authority hierarchy (highest to lowest):**
1. **Host capabilities** — hard, server-enforced (`Capability` enum, `CapabilityProfile`,
   `DeviceExecutionContext`).
2. **OS permissions** — guest policy (`PermissionId` records, proposed).
3. **Principal assertions** — identity claims, never self-granted.

**Principals:** User (server-derived owner UUID), Administrator (server-authorized role, cannot
override host), Process (`ProcessId`), Service (`ServiceId`), Driver (`DriverId`).

**Deny-by-default:** unknown scopes, capabilities, and operations are denied.

**Grant lifecycle:** created by host/server authorization → persisted as stable integrity-checked
records → revocable by owner/server → audited via bounded diagnostics → invalidated on hardware
change (profile fingerprint mismatch).

**Invariants:**
- An OS permission can restrict but never expand host capabilities.
- A manifest can request but never grant capabilities.
- Cross-computer and cross-owner access is denied by default.

---

## C-10: Lazy loading and memory contract

**Authority:** ADR-J. **Status:** ACCEPTED. **Detail:** [storage-and-packages.md](storage-and-packages.md) §6.

**Six distinct states:**
| State | Storage | RAM |
| --- | --- | --- |
| Persistent | Source/PBC/package bytes on storage | No guest objects |
| Installed-but-unloaded | Package installed | Module not loaded |
| Loaded | Bytes on storage | Module metadata/code in VM, RAM-accounted |
| Active | Bytes on storage | Executing process/service/driver |
| Runtime cache | — | Bounded, RAM-accounted |
| Temporary buffer | — | Operation-scoped, bounded |

**Module lifecycle:** `PERSISTENT` → `VALIDATING` → `LOADING` → `RESOLVED` → `INITIALIZED` → `ACTIVE`
→ `UNLOADING` → `UNLOADED` / `FAILED`.

**Invariants:**
- Unloading only at safe scheduler/module boundaries with no active references.
- Persistent bytes remain unchanged after unload.
- Runtime caches cannot hide memory from `ResourceAccounting`/`ManagedHeap`.
- Active frames, stacks, closures, generators remain in logical RAM; never swapped to disk.
- JVM heap usage is never treated as simulated computer RAM.
- No live JVM/VM object serialization.

---

## C-11: Platform compatibility contract

**Authority:** ADR-K. **Status:** ACCEPTED. **Detail:** [compatibility-matrix.md](compatibility-matrix.md).

An OS release declares minimum and optional requirements (platform family, architecture, minimum
RAM/storage, firmware capabilities, device capabilities). The host evaluates requirements against
existing `DevicePlatformService`, `DevicePlatformMetadata`, and `HardwareExecutionProfile` metadata.

**Outcome semantics:**
| Condition | Outcome |
| --- | --- |
| Required metadata missing | `INSUFFICIENT_INFORMATION` |
| Known requirement violated | `INCOMPATIBLE` or `OPERATIONALLY_BLOCKED` |
| Optional capability absent | Reported as unavailable, never fabricated |
| All requirements met | Compatible |

**Invariants:**
- All five families (Desktop, Laptop, Server, Microcontroller, Embedded) use the same canonical VM.
- A microcontroller is never assumed to run a full desktop OS configuration.
- Requirements are checked against actual hardware; manifests cannot grant capabilities.

---

## C-12: GUI boundary contract

**Authority:** ADR-L. **Status:** ACCEPTED. **Detail:** [architecture.md](architecture.md) §10.

The initial OS target is **headless**. GUI is a separate future layer (`GUI-1`) with explicit
boundaries: display discovery, input devices, rendering, window management, graphics resource limits.
GUI is not a dependency of the headless OS.

**Invariants:**
- No display rendering, input delivery, or graphics API exists today; all GUI APIs are proposed.
- GUI processes are isolated with separate resource limits.
- GUI failure falls back to headless shell/recovery.
- No live Minecraft client objects are serialized; no unmanaged host threads.
- GUI-1 requires separate explicit approval.

---

## Cross-contract consistency rules

1. Each major contract has exactly one authoritative definition (this document + linked ADR/detail).
2. Other documents link to these contracts rather than duplicating specifications.
3. Proposed APIs and records are always labeled **proposed**; existing APIs are named exactly.
4. `ACCEPTED` decisions are frozen; `DEFERRED` decisions list their exact prerequisite.
5. No contract authorizes implementation; implementation requires a separate approved mission.
