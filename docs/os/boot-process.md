# Boot process, bootloader, and multi-boot

> **Status: OS-3 partially implemented.** The boot catalog domain and strict codec, generation-checked
> catalog persistence over the existing `StorageBackend`, the real Power Up! guest bootloader
> (`bootloader.pu`) executed through the canonical runtime with a restricted profile, deterministic
> guest selection policy, the validated boot handoff contract, and the OS-3 portion of the boot state
> machine are implemented (see §9). The OS loader, kernel, services, user environment, full volume
> catalog (OS-5), and recovery firmware execution remain proposed and are not implemented. The existing
> M26 `OsBootloader` and `ComputerOperatingSystem` remain the legacy single-active-OS contract, with an
> explicit read-only coexistence adapter.
>
> **Authoritative contracts:** ADR-E (boot chain), ADR-F (multi-boot/storage) in [decisions.md](decisions.md);
> contracts C-05/C-06 in [contracts.md](contracts.md).

## 1. Boot lifecycle

The intended lifecycle is:

```text
Power On
  -> restricted firmware / PIOS initialization
  -> POST and hardware diagnostics
  -> boot-device discovery
  -> bootloader and boot-entry selection
  -> OS loader
  -> kernel initialization
  -> system services and drivers
  -> user environment (initially headless)
```

[Boot sequence diagram](diagrams/boot-sequence.md)

Each stage has a narrow execution profile and an explicit handoff. A stage does not inherit another
stage's live frames or capabilities. The host verifies every PBC module before scheduling it.

| Stage | Loaded into logical RAM | Remains on persistent storage | Host responsibility |
| --- | --- | --- | --- |
| Firmware initialization | Small firmware runtime/profile and diagnostics | PIOS/custom/recovery images and firmware config remain in firmware region | Validate profile, schedule firmware, enforce API/storage limits |
| POST | Bounded discovery results and diagnostics | Hardware models/instances and platform definitions remain canonical | Revalidate hardware; do not manufacture or modify components |
| Boot-device discovery | Bounded boot-device and boot-catalog metadata | Boot volume, OS volumes, and data volumes remain persistent | Route reads through existing storage backends |
| Bootloader | Minimal bootloader module and selected entry metadata | Bootloader and OS images remain on boot/OS volumes | Verify bootloader, enforce entry selection and recovery policy |
| OS loader | Minimum loader and kernel image required for initialization | Kernel, drivers, services and applications remain on OS volume | Load/verify only required modules; no eager loading of the whole OS |
| Kernel initialization | Kernel module, initial process/task records and bounded kernel heap | Kernel source/PBC and persistent service configuration remain on storage | Enforce kernel resource/profile and syscall boundaries |
| Services/drivers | Activated services and initialized drivers only | Inactive packages and data remain on storage | Activate by policy; isolate driver failures |
| User environment | Launched application and its bounded working set | Application files, libraries, and user data remain on storage | Launch through canonical runtime; GUI is a later isolated layer |

“Loaded into RAM” means logical VM/managed-heap usage subject to the existing accounting. It does
not mean that all inactive files are automatically disk-backed or that live objects are swapped to
disk.

## 2. Boot state machine

The proposed boot state machine is independent of, but mapped to, the existing lifecycle states.
It must not replace `ComputerLifecycleState`, `ComputerRuntimeState`, `HardwareExecutionState`, or
M26 `OsState`.

| Proposed state | Entry condition | Normal transition | Failure/recovery transition |
| --- | --- | --- | --- |
| `POWER_OFF` | No operational power or explicit shutdown | `FIRMWARE_LOAD` when power is available | Remain off; preserve storage |
| `FIRMWARE_LOAD` | Power available and firmware profile valid | `POST` | `FIRMWARE_RECOVERY` on invalid/corrupt firmware |
| `POST` | Firmware initialized | `BOOT_DEVICE_SCAN` when POST passes | `POST_FAILED` or `FIRMWARE_RECOVERY` on blocked/insufficient hardware |
| `BOOT_DEVICE_SCAN` | POST passed | `BOOTLOADER` when a boot device/catalog is available | `NO_BOOT_DEVICE` or `BOOT_ERROR` |
| `BOOTLOADER` | Bootloader image verified | `OS_LOADER` after entry selection | `BOOTLOADER_ERROR` -> recovery entry |
| `OS_LOADER` | Entry selected and compatible | `KERNEL_INIT` | `BOOT_ERROR` -> recovery entry |
| `KERNEL_INIT` | Kernel image verified and profile valid | `SERVICES` | `KERNEL_PANIC` -> recovery boot |
| `SERVICES` | Required services/drivers initialized | `USER_ENV` when activation policy completes | Degrade optional services; critical failure -> recovery |
| `USER_ENV` | Initial user environment ready | Running/waiting according to canonical runtime | Power/thermal/hardware failure -> safe stop or recovery |
| `RECOVERY` | Explicit recovery entry or failed-boot policy | Restore/select a known-good entry | `RECOVERY_ERROR` if no valid recovery exists |
| `FAULT` | Unrecoverable host/profile/storage state | Explicit host intervention only | Preserve diagnostics and committed data |

Every state record contains a boot attempt number, stage, selected entry ID, profile fingerprint,
and bounded diagnostic code. Automatic retries are bounded. A failed state does not silently retry
forever. Labels such as `FIRMWARE_RECOVERY`, `POST_FAILED`, `NO_BOOT_DEVICE`, `BOOTLOADER_ERROR`,
`OS_LOADER_ERROR`, and `KERNEL_PANIC` are failure diagnostics: they enter `RECOVERY` when a valid
recovery entry exists, otherwise `FAULT`; they are not additional normal boot stages.

### Mapping to existing states

| Existing state | OS boot mapping |
| --- | --- |
| `ComputerLifecycleState.OFF`, `ComputerRuntimeState.UNAVAILABLE` | `POWER_OFF` / unavailable host runtime |
| `ComputerLifecycleState.BOOTING` | Firmware/bootloader/OS-loader/kernel initialization stages |
| `ComputerLifecycleState.READY` | Boot complete but no active user program; not necessarily `USER_ENV` |
| `ComputerLifecycleState.RUNNING`, `WAITING` | Canonical program execution after OS readiness |
| `ComputerLifecycleState.ERROR`, `ComputerRuntimeState.FAULTED` | `FAULT`, `KERNEL_PANIC`, or stage-specific boot error |
| M26 `NO_OS`, `BOOTLOADER`, `BOOTING`, `READY`, `RECOVERY`, `BOOT_ERROR` | Legacy adapter states retained for existing M26 packages |

## 3. Bootloader contract

The bootloader is a Power Up! program with a restricted boot profile. It must not contain a second
VM, scheduler, compiler, or hardware registry.

### Responsibilities

- Read and validate the boot catalog from the boot volume.
- Enumerate bootable volumes and verify OS/loader/kernel identities, versions, hashes, and hardware
  requirements.
- Select an entry by explicit manual request, default entry, deterministic priority, or recovery
  policy.
- Honor a logical-tick boot timeout; timeout selects the default or recovery entry deterministically.
- Load only the minimum OS loader/kernel components into the next stage's profile.
- Handle failed boots, recovery entries, and safe fallback without deleting user data.
- Refuse to execute an entry whose required capabilities are not present in the current hardware
  profile.

### Boot catalog record

The catalog is a **proposed** versioned record with bounded entries. Each entry contains:

| Field | Meaning |
| --- | --- |
| `bootEntryId` | Stable `BootEntryId`; unique within the computer. |
| `osId`, `osVersion` | OS identity and semantic version. |
| `volumeId` | Logical volume containing the OS loader/kernel. |
| `loaderEntry`, `kernelEntry` | Verified PBC entry-point identifiers. |
| `priority` | Bounded integer; larger values are preferred only when no manual/default override applies. |
| `default` | Exactly one valid default entry, or an explicit no-default policy. |
| `timeoutTicks` | Bounded logical timeout; zero means no timeout only if explicitly allowed. |
| `requiredCapabilities` | Hardware capabilities required by the OS; requirements do not grant capabilities. |
| `platformRequirements` | Platform family, architecture, minimum RAM/storage and firmware requirements. |
| `recovery` | Whether this is a recovery entry and which fallback it permits. |
| `sequence`, `hash` | Monotonic catalog generation and content integrity hash. |

The catalog is stored as a generation-checked record in the boot volume. Proposed initial bounds are
32 entries, 65,536 catalog bytes, 64 capabilities per entry, and 256 diagnostics. These are design
limits, not existing constants.

## 4. Multi-boot and coexistence

Multiple operating systems are independent installations on separate logical volumes. They share
only explicitly permitted data volumes and boot metadata.

- Each OS has its own `osId`, version, volume, loader/kernel entries, drivers, services, and recovery
  image.
- Boot entries reference exact OS versions and content hashes. Updating an OS creates a new candidate
  generation; it does not silently change the identity of an already booted kernel.
- A shared data volume has an explicit access policy for each OS: read-only, read/write, or denied.
  An OS is not assumed to understand another OS's filesystem or private files.
- OS removal requires an idle computer, no active processes using the volume, and an explicit shared
  data policy. It atomically removes the boot entry while retaining a recovery image where available.
- OS update follows the storage/package transaction in [storage-and-packages.md](storage-and-packages.md).
  The old active descriptor remains the commit/recovery boundary until the new one is published.
- Bootloader and firmware updates are separate transactions. An OS update must not silently overwrite
  firmware or another OS's boot entry.

## 5. Failure transitions

| Failure | Immediate result | Recovery behavior |
| --- | --- | --- |
| Firmware corruption/invalid PBC | `FIRMWARE_RECOVERY` | Run independent recovery firmware or use host-authorized default reflash. |
| Failed POST | `POST_FAILED` | Report stable hardware diagnostics; do not boot an incompatible OS. |
| Missing boot device/catalog | `NO_BOOT_DEVICE` | Enter recovery or wait for explicit device installation; never fabricate a boot entry. |
| Invalid bootloader | `BOOTLOADER_ERROR` | Select verified recovery bootloader; preserve OS volumes. |
| Incompatible OS entry | `BOOT_ERROR` with compatibility code | Mark entry failed for this boot and select recovery/default. |
| Corrupt OS loader/kernel | `OS_LOADER_ERROR` / `KERNEL_PANIC` | Restore previous valid OS image or recovery entry. |
| Boot loop | Bounded attempt limit reached | Stop automatic retries and enter explicit recovery. |
| Power loss during boot | Safe stop at the current stage | No partial catalog/descriptor is trusted; resume at firmware on next power. |
| Hardware replacement while booting | Profile invalidation | Stop/suspend boot stage, revalidate, and require a fresh boot. |

## 6. Proposed boot APIs

These are **proposed**, not existing guest operations:

| Operation | Contract |
| --- | --- |
| `powerup.boot.catalog()` | Return bounded, validated boot-entry metadata. |
| `powerup.boot.select(entryId)` | Request manual selection after validating the entry and current profile. |
| `powerup.boot.default()` | Return the current default entry or an explicit empty result. |
| `powerup.boot.recovery()` | Request the recovery entry without executing a corrupt active OS. |
| `powerup.boot.status()` | Return boot stage, attempt, selected entry, profile fingerprint and diagnostic code. |

All operations are host-mediated and subject to firmware/bootloader capabilities. A bootloader cannot
use these APIs to grant itself OS or host privileges.

## 7. Bootloader component contract

| Contract element | Specification |
| --- | --- |
| Purpose | Deterministically select and load an OS or recovery entry using Power Up! code. |
| Responsibilities | Catalog validation, discovery, selection, compatibility checks, minimal loading, failure fallback. |
| Dependencies | Firmware environment, boot/OS volumes, hardware profile, canonical runtime. |
| Public interfaces | Proposed boot catalog and `powerup.boot` contract; legacy M26 states remain compatible. |
| Data ownership | Boot catalog/loader belong to boot volume; OS volumes and user data remain separately owned. |
| Resource limits | Section 3 entry/catalog bounds plus firmware/boot profile limits. |
| Failure behavior | Bounded failure states, recovery selection, no deletion of user data or infinite retry. |
| Security implications | No self-granted capabilities, cross-volume writes, or host access. |
| Test requirements | Multi-boot ordering, manual/default/timeout selection, corrupt catalog/images, recovery, interrupted update and hardware changes. |

## 8. Implemented OS-3 boot catalog and guest bootloader

The following is implemented in `dev.powerup.runtime.computer.boot` and verified by deterministic tests.
Everything else in this document remains proposed.

### 8.1 Boot catalog domain and codec

- `BootEntryId` — stable bounded identity (strict `[A-Za-z0-9][A-Za-z0-9._-]{0,63}` charset).
- `BootEntry` — immutable entry definition with OS identity/version, logical volume reference, loader and
  kernel entry-point identifiers, bounded priority (0–1,000,000), default designation, bounded logical
  timeout (0–1,000,000 ticks), required platform families/architectures, minimum RAM/storage, required
  capability identifiers (≤ 64, known values only), recovery designation and fallback policy, SHA-256
  content hash, and revision. All collections are defensively copied; unknown platform/capability
  identifiers and out-of-range values are rejected at the canonical constructor.
- `BootCatalog` — immutable generation-checked catalog: ≤ 32 entries with unique ids, at most one default
  (explicit no-default is representable), deterministic catalog order preserved.
- `BootCatalogCodec` — strict versioned binary format (`BTC1`, version 1) with bounded lengths, strict
  UTF-8, sorted sets for deterministic encoding, SHA-256 + CRC32 integrity trailer, and rejection of
  unsupported versions, invalid flags/enums, duplicate identifiers, truncation, trailing data, invalid
  UTF-8, and records larger than 65,536 bytes. A corrupt record never decodes into an empty valid catalog.
- Bounds: 32 entries, 65,536 encoded bytes, 64 capabilities per entry, 256 retained diagnostics.

### 8.2 Persistence and atomicity

- `BootVolumeBinding` — the smallest explicit boot-volume binding (computer + owner); the dedicated
  `StorageBackend` is host-provided. No physical volume or path identity is fabricated; OS-5 owns the
  full volume catalog.
- `BootCatalogStorage` / `BootCatalogManager` — the catalog is one generation-checked record at
  `data/boot/catalog.bin`. Updates use `StorageBackend.atomicReplace` with the expected generation plus
  read-back decode validation. A failed or conflicting update preserves the previous committed catalog;
  an interrupted update never publishes a partial record. Catalog domain generation equals the storage
  record generation. Missing and corrupt loads are explicit results, never an empty valid catalog.

### 8.3 Guest bootloader and selection policy

- `bootloader.pu` (`src/main/resources/dev/powerup/boot/bootloader.pu`) is a real Power Up! guest program
  compiled through the canonical `SourceCompiler` pipeline and provisioned as an integrity-checked
  `BootloaderImage` by `BootloaderProvisioner`.
- The host validates every catalog entry (content availability and SHA-256 integrity, loader PBC decode
  and verification, loader entry-point identity, platform family, architecture, RAM/storage requirements,
  required capability availability, and explicit unknown-metadata handling) and passes a bounded,
  validated candidate list to the guest as a JSON scalar argument.
- The **guest performs the selection policy** (ADR-E precedence): (1) explicit valid manual selection when
  authorized, available, and not timed out; (2) explicit recovery selection when recovery policy requires
  it; (3) valid configured default entry; (4) deterministic priority selection with ties broken by the
  smallest entry id; (5) explicit no-boot-entry refusal. A manual selection that times out (logical ticks,
  never wall-clock) falls through to the deterministic policy. Invalid manual candidates are never
  selected. The guest returns the selected entry id or a negative refusal code; the host strictly
  validates the result, revalidates the entry, and only then produces a `BootHandoff`.
- `BootloaderExecutionProfile` — restricted, immutable, default-deny profile (`SYSTEM` and `TIME` only,
  enforced in the canonical constructor) with 4 MiB RAM, 100,000 instructions/tick, 1,000,000 instructions
  per session, exactly one task, and zero storage/message quota.
- `BootCoordinator` — host-controlled lifecycle (start/tick/terminate/shutdown/inspect) using the proven
  OS-2 per-computer synchronization strategy: one per-computer monitor, terminal-state preservation,
  cancellation finalized through the normal bounded scheduler path (cancellation-pending fallback, no
  invented result), and stale-session write prevention. Startup returns a registered/pending state and
  never falsely reports a successful boot.

### 8.4 Handoff and state machine

- `BootHandoff` — typed handoff contract (selected entry id, OS identity/version, volume binding, loader
  and kernel entry-point identities, catalog generation, hardware fingerprint, verified content identity)
  with host revalidation. OS-3 validates the handoff but does not implement the OS loader or kernel.
  OS-4 adds a strong revalidation overload `revalidate(catalog, hardware, currentBinding, contentSource)`
  that re-reads the selected executable content through the host-provided content source, recomputes and
  verifies the SHA-256 content hash against both the handoff and the current catalog entry, decodes and
  verifies the PBC again with the canonical verifier, verifies the requested loader entry-point identity,
  and compares the current authoritative volume binding — rejecting stale generations, changed content,
  changed bindings, missing content, corrupt PBC, invalid entry points, and changed hardware fingerprints
  with bounded diagnostics. The legacy two-argument `revalidate` remains for OS-3 compatibility.
- `BootStateMachine` / `BootState` — the implemented portion of the frozen state machine: `POWER_OFF`,
  `FIRMWARE_LOAD`, `POST`, `BOOT_DEVICE_SCAN`, `BOOTLOADER`, `OS_LOADER`, `KERNEL_INIT` (OS-4),
  `RECOVERY`, `FAULT`, with bounded automatic retries (`BootSelectionPolicy`, default 3 attempts).
  `KERNEL_INIT` is entered from `OS_LOADER` only after strong handoff revalidation and kernel image
  verification; `kernelReady` records kernel initialization success while the machine remains in
  `KERNEL_INIT` (OS-4 does not claim OS readiness); `kernelFailed` enters `RECOVERY`/`FAULT` with bounded
  retries. `SERVICES` and `USER_ENV` are later milestones. The OS-2 firmware runner remains the firmware
  execution authority.

### 8.5 M26 compatibility

- M26 `ComputerOperatingSystem`/`OsBootloader`/`OsState`, package format 1, and `/system/os` records are
  unchanged. `M26BootCatalogAdapter` derives a read-only, metadata-level single-entry catalog view of the
  installed M26 package as an explicit coexistence boundary; it never migrates or reinterprets M26 records
  and produces no executable handoff (M26 has one implicit entrypoint and no kernel split).

### 8.6 Known OS-3 limitations

- Loader/kernel content resolution is host-provided (`BootContentSource`); OS-5 volume routing will supply
  it in production. Without resolvable content, entries are explicitly invalid (`MISSING_OS_IMAGE`).
- Recovery firmware execution and emergency reflash are not implemented; OS-1 recovery firmware remains
  write-once and untouched.
- No OS loader execution, drivers, services, user environment, GUI, or networking is implemented.

### 8.7 OS-4 kernel handoff (implemented)

- `KernelCoordinator.start` accepts the OS-3 handoff only after the strong revalidation in §8.4 passes,
  verifies the kernel image identity (SHA-256 of the PBC bytes must equal the declared content hash and
  the expected hash), decodes and verifies the kernel PBC with the canonical verifier, and checks the
  `kernel_main` entry point before canonical scheduler registration. Any failure prevents kernel task
  registration (`HANDOFF_REVALIDATION_FAILED`, `KERNEL_IMAGE_INTEGRITY`, `KERNEL_PBC_INVALID`,
  `KERNEL_ENTRY_POINT_INVALID`).
- Kernel startup reaches `KERNEL_INIT`, never a false OS-ready state. Kernel panic/failure preserves
  stable diagnostics and produces an explicit recovery/fault outcome. See [kernel.md](kernel.md) §OS-4
  for the ABI, process model, profile, and persistence contracts.

## 9. Required future tests

- A valid multi-entry catalog selects the expected default, priority, manual, timeout, and recovery
  entries deterministically.
- Missing, duplicate, corrupt, trailing, oversized, invalid-UTF-8 and unsupported-version catalog
  records are rejected without becoming an empty valid catalog.
- Incompatible OS requirements produce explicit diagnostics and never execute the entry.
- Failed bootloader/kernel images select recovery and preserve all committed user data.
- Interrupted OS installation leaves either the old or new complete catalog, never a partial entry.
- Power loss, thermal shutdown, hardware replacement and server reload produce safe boot states and
  stale-profile rejection.
- Existing M26 `powerup-basic` installation/boot/recovery behavior remains covered by regression
  tests.
