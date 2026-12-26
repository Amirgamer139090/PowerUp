# Boot process, bootloader, and multi-boot

> **Status: proposed.** The complete guest bootloader, multi-boot catalog, OS loader, and boot state
> machine described here are not implemented. The existing M26 `OsBootloader` and `ComputerOperatingSystem`
> remain the legacy single-active-OS contract.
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

## 8. Required future tests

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
