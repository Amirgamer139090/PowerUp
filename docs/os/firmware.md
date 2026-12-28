# Firmware storage and image management

> **Status: OS-1 storage and OS-2 restricted firmware execution implemented.** Motherboard-bound
> firmware storage, immutable image envelopes, installation metadata, integrity checks, atomic
> selection, recovery protection, server-side persistence, restricted firmware execution profiles,
> PIOS guest program, and host-controlled firmware lifecycle are implemented. Bootloaders, kernels,
> drivers, GUI, and recovery execution remain proposed and are not implemented.

## 1. Implemented storage contract

The JDK-only implementation is under `dev.powerup.hardware.firmware`. It reuses the existing
`StorageBackend`, `StorageIdentifier`, `StorageProfile`, hardware component identities, and desktop
platform metadata. It does not add a firmware namespace, a hardware subtype, a second storage engine,
or a guest filesystem API.

A `FirmwareStorageBinding` contains exactly one computer UUID and one motherboard component instance
UUID. `FirmwareMotherboards` requires exactly one motherboard assignment and server-derived ownership.
A motherboard replacement creates a new binding and a new dedicated region; the previous region is
retained for diagnosis and is never automatically trusted for the replacement board. A missing or
ambiguous motherboard identity is rejected. A backend containing records outside the dedicated
firmware region is rejected rather than reused as ordinary storage.

Each region has an explicit `FirmwareLimits` capacity. The default limits are:

| Limit | Default |
| --- | ---: |
| Total region capacity | 8,388,608 bytes |
| Primary image content | 1,048,576 bytes |
| Custom image content | 1,048,576 bytes |
| Recovery image content | 1,048,576 bytes |
| Active-state metadata | 65,536 bytes |
| Custom images | 4 |
| Primary images, including history | 2 |
| Total installed images | 8 |
| Storage records | 64 |
| Image metadata allowance | 32,768 bytes |
| Diagnostics | 64 |

Sizes are checked before writes and before allocation of content buffers. The backend profile is
derived from these limits with record-overhead headroom. Capacity accounting includes active-state,
image, candidate, and storage-record overhead.

## 2. Dedicated layout

A region uses a dedicated `StorageBackend` instance. Its records are:

| Record | Purpose |
| --- | --- |
| `data/firmware/active.bin` | Versioned active-state record: binding, installations, selection, and pending update |
| `data/firmware/images/<imageId>.bin` | Immutable verified image envelope and content |
| `data/firmware/candidates/<imageId>.bin` | Staged image content during an update |

These are identifiers in the dedicated backend, not paths in `ComputerFileSystem` or the guest `/data`
API. Ordinary HDD/SSD routing is not used. No guest operation can enumerate or read these records.

## 3. Immutable images and mutable installation state

`FirmwareImage` contains an immutable `FirmwareImageMetadata` and defensive content bytes. Metadata
includes:

- stable `FirmwareImageId`;
- `FirmwareFamily` (`PIOS`, `CUSTOM`, or `RECOVERY`);
- semantic image version and format version;
- `FirmwareImageRole` (`PRIMARY`, `CUSTOM`, or `RECOVERY`);
- typed compatibility requirements;
- SHA-256 content hash, content size, and integrity status.

`FirmwareImageInstallation` separately stores the image ID, role, monotonically increasing sequence,
server-derived installer UUID, and optional bounded display name. Display names are never identity
keys. `FirmwareStorageState` stores installations, active-primary and recovery references, and at most
one pending update. Image content is never used as a mutable selection record.

`FirmwareImageCodec` writes a self-contained, versioned envelope with bounded lengths, strict UTF-8,
SHA-256, and a CRC footer. `FirmwareStorageCodec` writes the active-state record with the same
defensive decoding rules. Both reject unknown versions, invalid enums and identifiers, duplicate
identities, truncation, oversized input, and trailing data. CRC and SHA-256 detect corruption; they are
not digital signatures or proof of authorship.

## 4. Compatibility and integrity

`FirmwareCompatibility` evaluates requirements against the actual installed motherboard and resolved
platform definition. It supports exact motherboard model, exact platform, platform family, minimum
platform firmware version, and required `HardwareFirmwareCapability` values. Missing motherboard or
platform metadata produces `INSUFFICIENT_INFORMATION`; a known mismatch produces `INCOMPATIBLE`.
Unknown capabilities are never assumed to be present.

Image content is verified on insertion and again when loaded. A missing, corrupt, identity-mismatched,
or unreadable image is isolated as `CORRUPT` in inspection and cannot be selected or read as valid
firmware. If the active-state record itself is corrupt or unsupported, loading fails closed instead of
creating an empty valid region.

## 5. Atomic installation and selection

An installation uses a persisted two-phase transaction:

1. Validate identity, role, size, compatibility, capacity, and installation limits.
2. Atomically write a pending active-state record without changing the active image reference.
3. Write and read back the candidate image envelope and verify its identity and SHA-256.
4. Write the final image record and remove the candidate record.
5. Atomically replace the active-state record with the installation and any requested selection.

A failed write restores the previous active-state generation when possible. If rollback is interrupted,
the pending record remains and reload reconciliation deterministically aborts the candidate without
changing the previously active image. Reconciliation is idempotent and removes only unreferenced
candidate/content records. Invalid records are never promoted to valid firmware.

`selectPrimary` changes only the active-primary reference in one atomic state replacement. Previous
valid primary images remain installed as history. Recovery images are write-once in OS-1: ordinary
updates cannot replace or remove recovery data, and a second recovery installation is rejected with
`RECOVERY_PROTECTED`. Recovery content survives primary and custom updates.

## 6. Host API and NeoForge persistence

Host-side operations cover inspection, listing, metadata/content reads, validation, primary/custom/
recovery installation, primary selection, inactive custom removal, recovery status, and reconciliation.
Every operation checks the requester, computer binding, motherboard identity, ownership, capacity, and
recovery protections. There is no guest API and no arbitrary host filesystem API.

`FirmwareServerRuntime` keeps state per `MinecraftServer`, resolves computers through
`DesktopServerRuntime`, and persists through the new `powerup_firmware_storage` SavedData type. Each
record contains the computer/motherboard/owner identities and the existing defensive
`ComputerStorageBackend` serialization. Existing Stage 1–8 SavedData types and codecs are unchanged.
The backend serialization format is reused; no live VM, scheduler, world, player, or registry object is
serialized.

## 7. OS-2: Restricted firmware execution

OS-2 introduces a restricted firmware execution environment. Firmware (PIOS or custom) executes as
a real Power Up! guest program through the canonical pipeline:

```text
Power Up! source
  -> Lexer / Parser / Validator / NameResolver
  -> Compiler / SourceCompiler
  -> PbcModule / PbcCodec / PbcVerifier / PbcVerificationProfile
  -> Scheduler / SchedulerProfile / TaskSnapshot
  -> VirtualMachine / VmExecutionSession / VmExecutionProfile
  -> FirmwareExecutionProfile (restricted RuntimeHardwareProfile)
```

### 7.1 FirmwareExecutionProfile

`FirmwareExecutionProfile` (in `dev.powerup.hardware.firmware`) implements `RuntimeHardwareProfile`
and narrows the Stage 8 hardware execution/resource model for firmware:

| Resource | Bound |
| --- | --- |
| RAM | 4,194,304 bytes (4 MiB) |
| Instructions/tick | ≤ 100,000 (Stage 8 ceiling) |
| Total instructions | 1,000,000 per boot session |
| Tasks | 1 (single boot-stage task) |
| Capabilities | `SYSTEM`, `TIME` only — enforced in canonical constructor |
| Device quota | 64 operations, 4 KiB payload, 0 messages, 0 storage bytes |

**Security boundary:** The canonical record constructor rejects any capability outside the
firmware allowlist `{SYSTEM, TIME}`. No construction path can create a profile with
unauthorized capabilities. The profile is fully immutable — collections are defensively
copied with `Set.copyOf` and accessors return immutable sets.

### 7.2 PIOS guest program

PIOS is a real Power Up! program stored as a source resource at
`src/main/resources/dev/powerup/firmware/pios.pu`. It is compiled through the canonical
`SourceCompiler` pipeline and stored as a `FirmwareImage` via `PiosProvisioner`.

**Entry point:** `firmware_main(platform_family, architecture, firmware_version, memory_bytes, cpu_cores, has_storage, has_power)`

**Input:** Seven scalar arguments provided by the host, derived from actual
`DesktopComputer` hardware state:
- `platform_family`: string (e.g. `"DESKTOP"`, `"LAPTOP"`, `"SERVER"`, `"MICROCONTROLLER"`, `"EMBEDDED"`)
- `architecture`: string (e.g. `"X86_64"`, `"AARCH64"`)
- `firmware_version`: integer (platform firmware version, 0 if unknown)
- `memory_bytes`: integer (total installed RAM capacity, 0 if unknown)
- `cpu_cores`: integer (total CPU cores, 0 if unknown)
- `has_storage`: boolean (whether a storage device is installed)
- `has_power`: boolean (whether a power source is installed)

**Output:** integer status code:
- `0` = `READY`
- `1` = `INCOMPATIBLE`
- `2` = `INSUFFICIENT_INFORMATION`
- `3` = `ERROR`

The language subset at this stage does not support dict/list literals or method calls,
so PIOS uses scalar arguments and integer return codes. When a session's scheduler task
reaches a terminal state, the coordinator converts it into a host-side
`FirmwareStartupStatus`: task `COMPLETED` maps the guest code (`0` → `READY`,
`1` → `INCOMPATIBLE`, any other code → `FAILED`); task `FAILED` maps to `TIMEOUT` for
`INSTRUCTION_LIMIT_EXCEEDED`/`MEMORY_LIMIT_EXCEEDED` and `FAILED` otherwise; task
`CANCELLED` maps to `TERMINATED`. The raw `VmExecutionResult` is retained in the session
state so the host can inspect the exact guest output.

PIOS responsibilities (minimal for OS-2):
1. Initialize firmware startup
2. Validate platform family, architecture, firmware version
3. Validate minimum hardware requirements (memory, CPU, storage, power)
4. Detect and report hardware or compatibility problems via return code
5. Enter a stable firmware-ready state

PIOS does NOT implement: bootloader, kernel, OS process manager, driver system, or GUI.

### 7.3 Host-controlled firmware lifecycle

`FirmwareExecutionCoordinator` (in `dev.powerup.hardware.firmware`) manages the firmware
lifecycle on the host side through the canonical Scheduler. The lifecycle is **non-blocking**:

**Startup (`startFirmware`):**
1. Atomically reserve the session slot via `ConcurrentHashMap.putIfAbsent`
2. Resolve the computer and motherboard via `FirmwareStorageManager`
3. Resolve the active OS-1 firmware installation via `FirmwareStorageInspection`
4. Verify motherboard binding, integrity, format version, compatibility
5. Construct a restricted `FirmwareExecutionProfile` (allowlist enforced in constructor)
6. Build a platform-neutral `FirmwareHardwareContext` from actual hardware
7. Create a canonical `Scheduler` with the restricted `SchedulerProfile`
8. Register the firmware session via `Scheduler.register()`
9. Atomically replace the placeholder with the real session
10. Return `REGISTERED` status immediately — does NOT execute to completion

**Tick advancement (`tickFirmware`):**
- Called from the NeoForge `ServerTickEvent.Post` handler
- Each active session executes one bounded scheduler cycle per tick (at most 100,000
  instructions per cycle, within the 1,000,000-instruction session budget)
- When a task reaches a terminal state, the session is removed from the active registry
  and its final `FirmwareSessionState` is recorded
- Never runs an unbounded loop on the server thread

**Termination (`terminateFirmware`):**
- Works after `startFirmware` has returned
- A task that has already reached a terminal scheduler state keeps its **actual
  result**: termination never overwrites a completed (`READY`/`INCOMPATIBLE`) or
  failed (`FAILED`/`TIMEOUT`) state with a fabricated `TERMINATED`
- For a non-terminal task, cancellation is requested through the canonical
  `Scheduler.cancel` and the normal scheduler cycle path is driven (bounded) so the
  VM observes the cancellation and reaches a real `CANCELLED` state, which maps to
  `TERMINATED`. If cancellation is still not observed within a bounded number of
  cycles, the session remains active as cancellation-pending and the next tick
  finalizes it — no terminal result is invented
- Repeated termination is safe and deterministic: the second call reports no active
  session and leaves the published final state unchanged

**Shutdown (`shutdown`):**
- Called on server stopping/stopped events
- Resolves every active session with the same terminal-state preservation rules as
  termination: already-terminal results are preserved, active tasks are cancelled
  and finalized through the normal scheduler path

**Synchronization strategy:** every lifecycle operation for a computer (session
registration, tick advancement, termination, shutdown, state inspection, and
final-state publication) holds exactly one lock — a per-computer monitor. No
operation acquires a second lock, so deadlock is impossible and unrelated computers
never block each other. Session removal from the active registry and final-state
publication happen inside the same monitor, so a stale session operation can never
overwrite a newer session's final state for the same computer. Scheduler/VM
instructions run only while holding the session's own per-computer monitor, never a
global lock. Non-terminal task records are never force-removed (the scheduler only
permits removal of terminal tasks); the per-session scheduler is discarded with the
session.

**Session inspection (`getSessionState`):**
- Returns the current `FirmwareSessionState` with status, result, and instruction count
- A registered-but-not-yet-advanced session reports `REGISTERED`; once instructions have
  executed it reports `EXECUTING`
- After a session completes, fails, or is terminated, its final state remains inspectable
  through a bounded last-state registry (one entry per computer); starting a new session
  for the same computer clears the stale final state

The host remains the root of trust. Guest assertions are never authoritative.

### 7.4 Platform-neutral hardware discovery

`FirmwareHardwareContext` (in `dev.powerup.hardware.firmware`) is a platform-neutral
record capturing the scalar values PIOS needs:

| Field | Source |
| --- | --- |
| `platformFamily` | `DesktopPlatformDefinition.family().name()` |
| `architecture` | `HardwarePlatformContext.architecture()` |
| `firmwareVersion` | `HardwarePlatformContext.firmwareVersion()` |
| `memoryBytes` | Sum of `HardwareMemoryPerformance.capacityBytes()` from MEMORY components |
| `cpuCores` | Sum of `HardwareProcessingPerformance.cores()` from CPU components |
| `hasStorage` | Presence of STORAGE component with `HardwareStoragePerformance` |
| `hasPower` | Presence of PSU or BATTERY component |
| `supported` | Whether an authoritative adapter exists |

Unknown values are represented explicitly (`"UNKNOWN"`, `0`, `false`). The
`unsupported()` factory returns an explicit unsupported context for platform types
without an authoritative adapter.

All five OS-0 platform families — Desktop, Laptop, Server, Microcontroller, and Embedded —
are currently represented by `DesktopPlatformDefinition` values whose
`DevicePlatformMetadata` carries the family, so the single desktop-computer adapter
above already supplies real family/architecture/firmware values for each of them
(`DesktopPlatformDefinition.family()` reads the family from the platform metadata).
No platform masquerades as a different family: the reported `platformFamily` is the
authoritative family from the platform definition. New computer types without an
authoritative adapter must return `FirmwareHardwareContext.unsupported()` (or an
explicit insufficient-information result) rather than being routed through the desktop
adapter; PIOS itself never changes when a new adapter is added.

### 7.5 Startup states

`FirmwareStartupStatus` enum:
- `NOT_STARTED` — firmware has not been started
- `VALIDATING` — firmware image is being validated (session slot reserved, not yet registered)
- `REGISTERED` — session registered with the scheduler, not yet advanced by a tick
- `EXECUTING` — firmware has executed instructions through the scheduler
- `READY` — firmware completed successfully (guest reported ready)
- `INCOMPATIBLE` — firmware incompatible with hardware
- `FAILED` — firmware execution failed or guest reported an error/insufficient information
- `TERMINATED` — explicitly terminated by host
- `TIMEOUT` — exceeded instruction/memory budget
- `NO_FIRMWARE` — no active firmware installed

A startup request that only registers a session reports `REGISTERED`, never `READY`;
`READY` is only produced from a terminal scheduler task whose guest result reports success.

### 7.5 Provisioning

`PiosProvisioner.provisionIfNeeded()` provisions the default PIOS image:
- Idempotent — does nothing if a valid primary image exists
- Server-authoritative — only the host can provision
- Safe across reloads — uses OS-1 firmware storage rules
- Never overwrites custom firmware images
- Never overwrites the Recovery image
- Never modifies motherboard-bound firmware semantics

### 7.6 Failure handling

Firmware failures are host-controlled and never permanently brick the computer:
- Missing active firmware → `NO_FIRMWARE` status
- Corrupt firmware content → `FIRMWARE_CORRUPT` status
- Integrity mismatch → detected during storage inspection
- Unsupported format → rejected during image validation
- Invalid PBC → `INVALID_PBC` status
- Verifier rejection → `SESSION_CREATION_FAILED` status
- Incompatible motherboard → `INCOMPATIBLE` status
- Instruction/memory exhaustion → `TIMEOUT` status
- Runtime exception → `FAILED` status with diagnostics
- Explicit termination → `TERMINATED` status

Recovery firmware availability is independent from normal firmware execution. Recovery execution
and emergency reflashing are NOT implemented in OS-2.

### 7.7 Security boundaries

Firmware guests are default-deny and cannot:
- Grant themselves capabilities
- Expand their execution profile
- Access arbitrary host paths
- Access another computer's firmware
- Access another motherboard's storage
- Escape their execution budget
- Invoke arbitrary Java APIs
- Use reflection
- Spawn host processes
- Access unrestricted networking
- Read player data without permission

All host bridges validate the current execution context. Authorization is enforced at the
host boundary, not relying only on guest-side validation.

## 8. Explicit limitations

- Firmware execution (OS-2) is implemented for PIOS and custom primary firmware images.
- Recovery storage is implemented; recovery execution and emergency reflash are not implemented.
- Recovery images are write-once in this milestone.
- Primary image history is bounded to two installations; OS-1 does not provide primary-image removal,
  so further primary installations are rejected at that limit.
- No bootloader, multi-boot catalog, kernel, driver framework, or GUI exists.
- NeoForge persistence uses the existing `ComputerStorageBackend` serializer; other backend
  implementations must provide an equivalent bounded serialization contract before being used by the
  server adapter.
- The full NeoForge Gradle build remains subject to the known `:createMinecraftArtifacts` Vineflower /
  NeoForm infrastructure failure; it is not a Java compilation result.
