# OS Security Model

> **Status: OS-0 contract freeze with OS-2 restricted firmware execution, OS-3 boot catalog, OS-4
> kernel foundation, and OS-5 logical volumes and release packages implemented (with documented
> limitations).** This document is the authoritative security model for the proposed OS ecosystem. It
> defines the threat model, authority hierarchy, isolation guarantees, and failure containment over
> existing host controls. No OS permission manager, OS-6 driver binding authorization (ADR-H), or new
> host capability is implemented. Source references verified against the OS-5 implementation baseline.

## 1. Threat model

| Threat | Attacker / failure | Required containment | Authority |
| --- | --- | --- | --- |
| Malicious custom firmware | Player-authored firmware attempts host access, arbitrary storage, or boot manipulation | Restricted firmware profile (`FirmwareExecutionProfile`, ADR-C), verified PBC, default-deny API, independent recovery (ADR-D) | Host |
| Malicious bootloader/kernel | Guest code attempts privilege elevation, scheduler bypass, cross-process/computer access | Same canonical VM/scheduler and host capability/resource enforcement (ADR-A); kernel panic recovery (ADR-E) | Host |
| Malicious driver | Driver crashes, spoofs events/capabilities, exhausts resources, accesses unauthorized devices | Driver manifest validation, explicit host grants, quarantine, dependency isolation (ADR-H — binding deferred) | Host |
| Malicious package | Corrupt archive, path traversal, dependency confusion, invalid PBC or hash | Strict codecs, bounded resolver, path confinement, verification before execution, transactional install (ADR-F) | Host |
| Client spoofing | Client supplies owner, computer, model, compatibility, package, or active-descriptor claims | Server-derived identity/ownership; server-authoritative mutations (`HardwareRuntimeManager`, `DevicePlatformService.requireOwner`) | Host |
| Cross-computer access | Process attempts another computer's memory, files, devices, or runtime context | Per-computer runtime/storage/ownership isolation; no general cross-computer interface exists → default deny | Host |
| Resource exhaustion | Infinite loop, allocation storm, IPC flood, storage full, driver event flood | Existing instruction/RAM/task/storage/device quotas; bounded diagnostics; cancellation | Host |
| Corrupt persistence | CRC/hash mismatch, invalid UTF-8, unsupported version, trailing data, unresolved reference | Defensive decoding; invalid-state diagnostics; no silent empty valid record | Host |
| Stale execution profile | Hardware changes while code is running or checkpoint is restored | Profile fingerprint invalidation; suspension; revalidation; stale-checkpoint rejection | Host |
| Host failure | Java/NeoForge adapter or persistence failure | Host failures distinguishable from guest errors; committed data preserved; safe shutdown | Host |
| Recovery escape | Recovery mechanism itself becomes a host escape | Recovery code is guest PBC with narrow APIs; emergency reflash is owner/server-authorized and data-preserving (ADR-D) | Host |

## 2. Existing host security controls (verified)

These controls are present in the audited source and remain authoritative:

- `DeviceExecutionContext` checks device assignment, API version, operation definition, argument
  types/counts, capability grants, device state, payload, and operation quotas.
- `CapabilityProfile` represents global and per-device grants; naming a capability in a module or
  manifest does not grant it.
- `DeviceBindingRegistry` and `DeviceOperationDefinition` define the canonical operation surface;
  unknown operations are rejected. `DeviceBindingRegistry.standard()` registers only
  `DeviceApis.operations()`.
- `Capability` enum values are exactly: `SYSTEM`, `TIME`, `ENERGY`, `MACHINE`, `SENSOR`, `ROBOT`,
  `NETWORK`, `STORAGE`.
- `DeviceModules.MODULES` contains exactly: `powerup.system`, `powerup.time`, `powerup.energy`,
  `powerup.machine`, `powerup.sensor`, `powerup.robot`, `powerup.network`, `powerup.storage`,
  `powerup.file`, `powerup.package`.
- `ComputerFileSystem` and `VirtualPath` provide normalized virtual paths and confined guest `/data`
  access. The guest file API maps a program's data root to its own `/data/programs/<programId>` subtree.
  `VirtualPath` bounds: 160 characters max, 68 UTF-8 bytes per segment.
- `StorageIdentifier` accepts only `program`, `data`, and `checkpoint` namespaces.
- `HardwareRuntimeManager` and `DevicePlatformService.requireOwner` enforce server-side ownership.
- `HardwareExecutionProfile` fingerprints hardware configuration and blocks stale execution/restore.
  Logical RAM cap: 268,435,456 bytes. Instructions/tick cap: 100,000. Task cap: 64.
- `HardwareRuntimeStateCodec`, `DesktopComputerCodec`, hardware/peripheral codecs, and SavedData
  integrations provide bounded defensive persistence with CRC, strict UTF-8, and trailing-data rejection.
- `ProgramRepository`, `PackageManager`, and checkpoint restore revalidate PBC/module compatibility.
- The VM uses logical `ResourceAccounting`/`ManagedHeap`, not unrestricted JVM heap access.
  Default VM memory ceiling: 4,194,304 bytes.
- **`FirmwareExecutionProfile` (OS-2):** restricted firmware execution profile implementing
  `RuntimeHardwareProfile`. Default-deny capabilities (`SYSTEM`, `TIME` only). Bounded memory
  (4 MiB), bounded instructions (100,000/tick, 1,000,000/session), single task, zero storage quota,
  zero message quota. Immutable after creation — guests cannot self-escalate.
- **`FirmwareExecutionCoordinator` (OS-2):** host-side firmware lifecycle manager. Prevents duplicate
  concurrent sessions per computer. Host remains root of trust — guest assertions are never
  authoritative. All host bridges validate the current execution context.

CRC and SHA-256 integrity checks detect accidental corruption. They are **not** signatures or proofs
of author identity. No signing-key or certificate infrastructure currently exists.

## 3. Authority hierarchy

Three distinct concepts must remain separated (ADR-I):

| Concept | Authority | Enforcement | Example |
| --- | --- | --- | --- |
| Hardware capability | Describes what a model/platform/port can do | Hardware metadata validation | USB storage, HDMI video, GPIO |
| Host capability grant | Authorizes a guest task to invoke a host operation | `DeviceExecutionContext` + `CapabilityProfile` (hard) | `Capability.STORAGE`, per-device grants |
| OS permission | Guest policy for processes/services/volumes | Kernel security policy + host mediation (advisory) | Read-only shared volume, process signal |

**Authority hierarchy (highest to lowest):**

```text
Host capabilities (hard, server-enforced)
  └── OS permissions (guest policy, cannot expand host grants)
        └── Principal assertions (identity claims, never self-granted)
```

**Invariants:**
- An OS permission can restrict but never expand a host capability grant.
- A hardware capability is not automatically a host grant.
- A driver or OS manifest can request capabilities but only the host produces effective grants.
- Deny-by-default: unknown scopes, capabilities, and operations are denied.

## 4. Principals

| Principal | Identity source | Authority | Cannot do |
| --- | --- | --- | --- |
| User | Server-derived owner UUID | Owner-authorized OS permissions | Override host sandbox; access another owner's computer |
| Administrator | Separately server-authorized role | OS administration within host limits | Override host capability checks or ownership |
| Process | Canonical scheduler task ID (`ProcessId`) | Own bounded permission set | Access other processes' private memory |
| Service | Stable `ServiceId` | Activation policy + declared permissions | Self-grant capabilities |
| Driver | Stable `DriverId` | Device/capability permissions per class | Self-elevate; bypass sandbox |

A proposed `PermissionRecord` contains: `PermissionId`, principal, scope (`VOLUME`, `PATH`, `DEVICE`,
`SERVICE`, `PROCESS`), action (`READ`, `WRITE`, `EXECUTE`, `CONTROL`, `SIGNAL`), and allow/deny
decision. Records are bounded and deterministic; unknown scopes default to deny.

## 5. Grant lifecycle

| Phase | Actor | Mechanism |
| --- | --- | --- |
| Create | Host/server | Owner/server authorization; never manifest-declared |
| Persist | Host | Stable bounded records with integrity checks (CRC/SHA-256) |
| Evaluate | Host | `DeviceExecutionContext` capability check on every operation |
| Audit | Host | Bounded deterministic diagnostics; no secrets or cross-owner data |
| Revoke | Owner/server | Removal of grant record; effective on next check |
| Invalidate | Host | Hardware profile fingerprint change triggers revalidation; stale grants cannot be used |

## 6. Isolation matrix

| Resource | Process A | Process B / another OS | Another computer / owner | Host |
| --- | --- | --- | --- | --- |
| Guest memory | Own accounted objects only | Denied without explicit IPC | Denied | Host owns runtime; no JVM object exposure |
| Program/module state | Own authorized modules | Denied private state; shared exports require validation | Denied | Host owns canonical module loader |
| Storage | Confined authorized volume/path | Shared only by explicit volume policy | Denied | Host owns backends and quotas |
| Devices/ports | Only assigned and granted endpoints | Denied unless explicitly shared | Denied | Host derives ports and validates connections |
| IPC | Bounded authorized messages | Only authorized receiver/type | Denied | Host checks identity, payload, quotas |
| Process control | Own processes where permitted | Denied by default | Denied | Host performs cancellation/cleanup |
| Firmware/boot metadata | Narrow read/approved update only | Other OS cannot overwrite | Owner-only server installation | Host protects active descriptors and recovery |
| Server/world state | No direct access | No direct access | No direct access | NeoForge server thread and SavedData only |

No process may access another computer's memory, storage, devices, or private execution context
without an explicit permitted interface. The current architecture has no such general cross-computer
interface, so the default is denial.

## 7. Failure containment

| Failure | Containment | Persistent-state guarantee | Authority |
| --- | --- | --- | --- |
| Invalid firmware | Enter independent recovery (ADR-D); do not execute corrupt PBC | Previous active descriptor and candidate remain distinguishable | Host + recovery firmware |
| Failed POST | Do not boot an incompatible OS | Hardware records and user data unchanged | Host |
| Invalid bootloader/OS image | Select verified recovery entry (ADR-E) | Previous valid image remains available | Host + bootloader |
| Kernel crash | Stop kernel context at safe boundary; request recovery boot | No live VM serialization; committed storage intact | Host + kernel policy |
| Driver crash | Quarantine driver; stop/degrade dependents (ADR-H) | No partial driver state becomes active; atomic storage writes | Host + driver manager |
| Out of memory | Fail requesting allocation/process; GC may reclaim later | No intentional partial guest state; other computers unaffected | Host VM |
| Storage full | Reject write with quota/error; apply backpressure | Previous committed record remains; no silent deletion | Host storage |
| Failed update/install | Keep previous active descriptor | Temporary/backup records reconciled on recovery | Host storage |
| Power loss/thermal shutdown | Safe stop; storage unavailable state | Atomic writes and committed records preserved | Host runtime |
| Battery depletion/charging failure | Stop or throttle per existing power model | Battery state persisted as stable metadata; committed storage preserved | Host runtime |
| Hardware replacement | Suspend and revalidate profile | Stale profile/checkpoint cannot grant resources | Host profile |
| Server shutdown/unload | Deactivate runtimes; persist stable snapshots | Live frames not serialized; restored programs suspended until explicit resume | Host SavedData |

Host implementation bugs remain distinguishable from guest errors. Host exceptions are never silently
converted into ordinary guest exceptions.

## 8. Persistence and server authority

All future OS records must use bounded, versioned, defensive codecs with:

- strict UTF-8 and explicit schema/version handling;
- CRC or equivalent integrity validation and bounded record/collection sizes;
- duplicate identity/endpoint rejection and invalid enum/identifier rejection;
- trailing-data rejection and defensive decoding;
- no Java native serialization, reflection-based construction, arbitrary class loading, executable
  host content, or live world/player/inventory/registry references;
- unresolved model/platform/device references retained diagnostically rather than silently deleted.

NeoForge mutations remain server-authoritative. Client-provided owner UUIDs, compatibility results,
package/driver identities, resource counts, and registration claims are never trusted. State is
per server/world; no mutable global OS state is shared between independent servers.

## 9. Required security tests

- Malicious firmware/kernel/driver packages cannot invoke host filesystem, process, network,
  reflection, Minecraft internals, or another computer's APIs.
- Manifest-declared capabilities do not become grants without host authorization.
- Cross-process, cross-OS, cross-computer, and cross-owner access is rejected.
- Path traversal, invalid paths, duplicate endpoints, corrupt packages, and dependency confusion are
  rejected before execution or publication.
- Resource exhaustion produces bounded deterministic errors and safe cancellation.
- Corrupt persistence never becomes a valid empty OS, firmware image, driver, or computer record.
- Hardware changes and stale checkpoints cannot retain or regain capabilities.
- Grant creation, persistence, revocation, audit, and hardware-change invalidation work correctly.
- Administrator role cannot override host sandbox or ownership.
- Server shutdown/reload preserves committed data and requires explicit safe resume.

## 10. Relationship to other documents

- Authority hierarchy and grant lifecycle: [decisions.md](decisions.md#adr-i-permissions-and-capabilities) (ADR-I)
- Threat containment per component: [contracts.md](contracts.md)
- Isolation matrix detail: [security.md](security.md)
- Driver security (deferred binding): [decisions.md](decisions.md#adr-h-driver-architecture) (ADR-H)
- Recovery trust model: [decisions.md](decisions.md#adr-d-independent-recovery-architecture) (ADR-D)

## OS-5 security boundaries (implemented)

The OS-5 volume and release-package subsystems enforce the following host-authoritative controls
(see [storage-and-packages.md](storage-and-packages.md) §10 and the OS-5 test suites):

- **Volume access:** `VolumeAccessController` enforces computer identity and owner authorization on
  every mount/read/write/delete; cross-computer and cross-owner access is denied. Paths are confined
  by canonical `StorageIdentifier` validation (no traversal, absolute paths, or namespace escape).
  Read-only mounts and read-only volumes reject all writes. Mounts become stale after any volume
  catalog generation change and grant no access after unmount, invalidation, or volume removal.
- **Capacity:** volume capacity/quota is validated against the backing `StorageBackend` quota and
  enforced before writes; integer-overflow-safe accounting rejects overflow.
- **Package validation:** `OsReleaseValidator` re-checks every package-declared claim against the
  host hardware profile and `KernelAbi.ABI_VERSION` — platform/architecture compatibility, ABI
  version, capability subset (package metadata never grants host capabilities), and minimum hardware
  requirements. Every `.pbc` entry is decoded and verified through the canonical `PbcCodec`/
  `PbcVerifier`, including the `kernel_main` entry point. Duplicate, invalid, or traversal entry paths
  are rejected by the reused `PackageArchive.Entry` validation.
- **Installation trust boundary:** installation records only ever carry host-derived computer/owner
  identity; package-declared owner, volume, or compatibility claims are never trusted without
  host-side validation. The staged protocol publishes only COMMITTED records; incomplete, failed, or
  removed installations produce no boot metadata (`OsBootCatalogAdapter` skips them).
- **Persistence integrity:** volume and installation catalogs use strict versioned codecs (`VLC1`,
  `INS1`) with SHA-256 + CRC32, strict UTF-8, truncation/trailing-data/duplicate/unknown-version
  rejection, and generation-checked atomic writes with read-back validation. Missing or corrupt
  records are explicit and never decode as valid empty state.
- **Integrity is not authenticity:** SHA-256 content hashes establish content integrity only; no
  publisher signature or trust mechanism is claimed or implemented.
