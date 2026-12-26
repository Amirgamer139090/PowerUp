# Security, isolation, capabilities, and failure containment

> **Status: proposed OS security policy over existing host controls.** No OS permission manager,
> advanced-driver permission system, or new host capability is implemented by this document.
>
> **Authoritative contracts:** ADR-I (permissions/capabilities), ADR-D (recovery) in
> [decisions.md](decisions.md); the authoritative security model is [security-model.md](security-model.md).

## 1. Threat model

| Threat | Attacker / failure | Required containment |
| --- | --- | --- |
| Malicious custom firmware | Player-authored firmware attempts host access, arbitrary storage, or boot manipulation | Restricted firmware profile, verified PBC, narrow API, independent recovery, no OS-data access |
| Malicious bootloader/kernel | Guest code attempts to elevate privileges, bypass scheduler, access other processes/computers | Same canonical VM/scheduler and host capability/resource enforcement; kernel panic/recovery |
| Malicious driver | Driver crashes, spoofs events/capabilities, exhausts resources or accesses unauthorized devices | Driver manifest validation, explicit grants, quarantine, dependency isolation and safe unload |
| Malicious package | Corrupt archive, path traversal, dependency confusion, invalid PBC or hash | Strict codecs, bounded resolver, path confinement, verification before execution, transactional install |
| Client spoofing | Client supplies owner, computer, model, compatibility, package or active-descriptor claims | Server-derived identity/ownership and server-authoritative mutations |
| Cross-computer access | Process attempts another computer's memory, files, devices or runtime context | Per-computer runtime/storage/ownership isolation; explicit permitted interface only |
| Resource exhaustion | Infinite loop, allocation storm, IPC flood, storage full or driver event flood | Existing instruction/RAM/task/storage/device quotas, bounded diagnostics and cancellation |
| Corrupt persistence | CRC/hash mismatch, invalid UTF-8, unsupported version, trailing data or unresolved reference | Defensive decoding, invalid-state diagnostics, no silent empty valid record |
| Stale execution profile | Hardware changes while code is running or a checkpoint is restored | Profile fingerprint invalidation, suspension, revalidation and stale-checkpoint rejection |
| Host failure | Java/NeoForge adapter or persistence failure | Keep host failures distinguishable from guest errors; preserve committed data and safe shutdown |

## 2. Existing security controls

The OS design must preserve these actual controls:

- `DeviceExecutionContext` checks device assignment, API version, operation definition, argument
  types/counts, capability grants, device state, payload and operation quotas.
- `CapabilityProfile` represents global and per-device grants; it does not grant capabilities merely
  because a module or manifest names them.
- `DeviceBindingRegistry` and `DeviceOperationDefinition` define the canonical operation surface.
  Unknown operations are rejected by the current registry.
- `ComputerFileSystem` and `VirtualPath` provide normalized virtual paths and confined guest `/data`
  access. The guest file API maps a program's data root to its own `/data/programs/<programId>`
  subtree.
- `HardwareRuntimeManager` and `DevicePlatformService.requireOwner` enforce server-side ownership.
- `HardwareExecutionProfile` fingerprints hardware configuration and blocks stale execution/restore.
- `HardwareRuntimeStateCodec`, `DesktopComputerCodec`, hardware/peripheral codecs, and SavedData
  integrations provide bounded defensive persistence.
- `ProgramRepository`, `PackageManager`, and checkpoint restore revalidate PBC/module compatibility.
- The VM uses logical `ResourceAccounting`/`ManagedHeap`, not unrestricted JVM heap access.

CRC and SHA-256 integrity checks detect accidental corruption. They are not signatures or proofs of
author identity. No signing-key/certificate infrastructure currently exists.

## 3. Capability and permission separation

Three different concepts must remain distinct:

| Concept | Authority | Example |
| --- | --- | --- |
| Hardware capability | Describes what a model/platform/port can do | USB storage, HDMI video, GPIO, firmware secure boot |
| Host capability grant | Authorizes a guest task to invoke a host operation | Existing `Capability.STORAGE`, `Capability.SYSTEM`, per-device grants |
| OS permission | Guest policy for processes/services/volumes | Read-only shared volume, process signal permission, service control |

A hardware capability is not automatically a host grant. An OS permission is not automatically a host
grant. A driver manifest can request capabilities, but only the host can produce the effective grant
set after validating the hardware and caller.

The proposed `CapabilityId` mapping must be versioned and deterministic. Existing `Capability` values
retain their current meaning. New string capabilities require a reviewed host binding and adapter;
they cannot be added only to a package manifest.

## 4. Isolation matrix

| Resource | Process A | Process B / another OS | Another computer / owner | Host |
| --- | --- | --- | --- | --- |
| Guest memory | Own accounted objects only | Denied without explicit IPC | Denied | Host owns runtime but does not expose JVM objects to guest |
| Program/module state | Own authorized modules | Denied private state; shared exports require validation | Denied | Host owns canonical module loader |
| Storage | Confined authorized volume/path | Shared only by explicit volume policy | Denied | Host owns backends and quotas |
| Devices/ports | Only assigned and granted endpoints | Denied unless explicitly shared | Denied | Host derives ports and validates connections |
| IPC | Bounded authorized messages | Only authorized receiver/type | Denied | Host checks identity, payload and quotas |
| Process control | Own processes where permitted | Denied by default | Denied | Host performs cancellation/cleanup |
| Firmware/boot metadata | Narrow read/approved update only | Other OS cannot overwrite | Owner-only server installation | Host protects active descriptors and recovery |
| Server/world state | No direct access | No direct access | No direct access | NeoForge server thread and SavedData only |

No process may access another computer's memory, storage, devices, or private execution context
without an explicit permitted interface. The current architecture has no such general cross-computer
interface, so the default is denial.

## 5. Security manager contract

The proposed security manager is guest policy supported by host enforcement.

| Contract element | Specification |
| --- | --- |
| Purpose | Enforce default-deny capabilities, OS permissions, isolation and failure containment. |
| Responsibilities | Identity/ownership checks, capability mapping, volume/process/service permissions, diagnostics and quarantine decisions. |
| Dependencies | `DeviceExecutionContext`, `CapabilityProfile`, `DeviceBindingRegistry`, server ownership, kernel security policy. |
| Public interfaces | Existing host checks plus proposed `PermissionId`, security decisions and bounded diagnostics. |
| Data ownership | Host owns authoritative grants and owner identity; guest receives only bounded decisions/results. |
| Resource limits | Bounded grants, permissions, IPC messages, process records and diagnostics. |
| Failure behavior | Deny by default, contain malicious components, preserve recovery and avoid leaking host details. |
| Security implications | Custom kernel/driver cannot elevate itself; cross-computer and cross-owner access is denied. |
| Test requirements | Capability spoofing, path traversal, cross-process/computer access, malicious packages and server authority. |

## 6. Failure containment

| Failure | Containment | Persistent-state guarantee |
| --- | --- | --- |
| Invalid firmware | Enter independent recovery; do not execute corrupt PBC | Firmware candidate and previous active descriptor remain distinguishable |
| Failed POST | Do not boot an incompatible OS | Hardware records and user data unchanged |
| Invalid bootloader/OS image | Select verified recovery entry | Previous valid image remains available |
| Kernel crash | Stop kernel context at safe boundary and request recovery | No live VM serialization; committed storage remains intact |
| Driver crash | Quarantine driver and stop/degrade dependents | No partial driver state becomes active; storage writes remain atomic |
| Out of memory | Fail requesting allocation/process; GC may reclaim later | No intentional partial guest state; other computers unaffected |
| Storage full | Reject write with quota/error and apply backpressure | Previous committed record remains; no silent deletion |
| Failed update/install | Keep previous active descriptor | Temporary/backup records reconciled on recovery |
| Power loss/thermal shutdown | Safe stop and storage unavailable state | Atomic writes and committed records preserved |
| Battery depletion or charging failure | Stop or throttle according to the existing hardware power model; require a connected adequate charger before direct operation at zero charge | Battery state is persisted as stable metadata; committed storage is preserved |
| Hardware replacement | Suspend and revalidate profile | Stale profile/checkpoint cannot grant resources |
| Server shutdown/unload | Deactivate runtimes and persist stable snapshots | Live frames are not serialized as a shortcut; restored programs remain suspended until explicit resume |

## 7. Persistence and server-authority requirements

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

## 8. Required future security tests

- Malicious firmware/kernel/driver packages cannot invoke host filesystem, process, network,
  reflection, Minecraft internals, or another computer's APIs.
- Manifest-declared capabilities do not become grants without host authorization.
- Cross-process, cross-OS, cross-computer and cross-owner access is rejected.
- Path traversal, invalid paths, duplicate endpoints, corrupt packages and dependency confusion are
  rejected before execution or publication.
- Resource exhaustion produces bounded deterministic errors and safe cancellation.
- Corrupt persistence never becomes a valid empty OS, firmware image, driver, or computer record.
- Hardware changes and stale checkpoints cannot retain or regain capabilities.
- Server shutdown/reload preserves committed data and requires explicit safe resume.
