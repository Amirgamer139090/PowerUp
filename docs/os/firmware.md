# Firmware architecture: PIOS and custom firmware

> **Status: proposed.** PIOS, custom firmware, firmware storage records, firmware execution profiles,
> and firmware guest APIs are not implemented. The host runtime, hardware platform, compatibility,
> storage, and Stage 8 profile foundations named below are existing.
>
> **Authoritative contracts:** ADR-B (firmware storage), ADR-C (firmware execution), ADR-D (recovery)
> in [decisions.md](decisions.md); contract C-02/C-03/C-04 in [contracts.md](contracts.md).

## 1. Firmware responsibilities

PIOS is the default motherboard firmware. It must be a real Power Up! program running in a restricted
firmware environment, not a Java implementation of BIOS behavior.

| Responsibility | Required behavior | Existing foundation to reuse |
| --- | --- | --- |
| Firmware initialization | Establish a bounded execution profile, logical clock, diagnostic buffer, and firmware storage view. | `RuntimeHardwareProfile`, `SchedulerProfile`, `VmExecutionProfile`, `DeviceQuota` |
| Hardware discovery | Enumerate the current computer's platform, installed component instances, models, ports and readiness without inventing missing metadata. | `DevicePlatformService`, `DesktopComputer`, `HardwareModelRegistry`, `DesktopHostPorts`, `DevicePlatformHostPorts` |
| POST | Assess required components, power, storage, firmware/platform requirements and structural completeness. | `DesktopPostService`, `DesktopValidationResult`, `HardwareCompatibilityEngine` |
| CPU/RAM/storage/firmware-device checks | Report known, unknown, incompatible and unavailable states distinctly. | `HardwareExecutionProfile` snapshots and `HardwareProfileIssue` |
| Hardware diagnostics | Produce bounded, deterministic diagnostic codes and references to affected components/slots. | `DesktopDiagnostic`, `HardwareProfileIssue`, `HardwareCompatibilityDiagnostic` |
| Boot-device discovery | Identify boot-capable storage from platform slot metadata and the current storage profile. | `DesktopPlatformDefinition.bootSlots()`, `HardwareExecutionProfile.StorageSnapshot.bootDevice`, `StorageDeviceRouter` |
| Boot-entry selection | Read the proposed boot catalog and select default, priority, manual, or recovery entry. | Existing storage records; catalog format is **proposed** |
| Bootloader invocation | Start the selected bootloader through the canonical scheduler/VM with a narrow handoff profile. | `ComputerRuntime`, `Scheduler`, `VmExecutionSession` |
| Firmware configuration | Persist bounded settings in the firmware region, never in an OS-controlled data volume. | Existing `StorageBackend` records; settings schema is **proposed** |
| Firmware update and recovery | Validate and atomically install a candidate, preserve the previous image, and provide an independent recovery path. | Existing generation-checked storage and checksum patterns; firmware format is **proposed** |

The existing M26 `OsBootloader` state machine is a useful compatibility reference for bounded boot
transitions, but it is not PIOS and does not perform this hardware initialization or guest firmware
execution.

## 2. Firmware execution environment

### 2.1 One runtime, narrower profiles

The firmware environment uses the existing canonical `ComputerRuntime`, `Scheduler`,
`VirtualMachine`, and `VmExecutionSession`. It uses a firmware-specific immutable profile implementing
the existing `RuntimeHardwareProfile` contract. This is not a second VM or scheduler implementation.

At most one boot-stage execution context is active for a computer at a time. A transition from
firmware to bootloader to kernel must stop or suspend the previous context and release its device
contexts before the next stage starts. Firmware and OS execution must not run as competing
schedulers.

The firmware profile must be derived from the current validated hardware profile and then narrowed:

- architecture and platform requirements must match the current `HardwareExecutionProfile`;
- firmware RAM, instruction, task, storage, device-work, and diagnostic limits are explicit and
  smaller than or equal to the computer profile;
- only explicitly declared firmware capabilities are granted;
- ordinary OS data paths and host APIs are not exposed by default;
- a hardware profile change invalidates the firmware context just as it invalidates Stage 8 execution.

### 2.2 Restricted guest API

The following is a **proposed** module surface, not an existing `DeviceModules` entry:

| Proposed operation | Contract |
| --- | --- |
| `powerup.firmware.info()` | Return bounded firmware identity, profile fingerprint, state, and capability list. |
| `powerup.firmware.hardware()` | Return discovered platform/component/port metadata with explicit unknown markers. |
| `powerup.firmware.post()` | Request a deterministic POST assessment and return structured status/diagnostics. |
| `powerup.firmware.bootEntries()` | Return bounded boot-entry metadata from the firmware-visible boot catalog. |
| `powerup.firmware.boot(entryId)` | Request a validated boot entry; the host schedules the bootloader transition. |
| `powerup.firmware.recover()` | Request the independent recovery path; never trust a corrupt active image. |
| `powerup.firmware.configRead(key)` / `configWrite(key, value)` | Access only the bounded firmware configuration schema and quota. |

Every operation requires a host-enforced firmware capability and must be subject to existing
`DeviceExecutionContext` argument, state, quota, and API-version checks. Firmware cannot call
`powerup.file` to read arbitrary OS data, access another computer, execute a host process, use Java
reflection, or open a network/host filesystem connection.

## 3. Firmware storage model

### 3.1 Physical/logical binding

The current hardware taxonomy has no dedicated firmware-storage subtype. The recommended design is
therefore a **logical firmware region bound to the motherboard/platform instance**, backed by a
dedicated `StorageBackend` instance. It is not the boot HDD/SSD used for OS volumes.

The binding must include:

- computer ID and motherboard/platform component instance ID;
- platform key and model revision;
- region capacity and quota;
- record format version;
- primary/custom/recovery slot identities;
- active descriptor and candidate generation;
- integrity hash and optional future signature metadata.

A future hardware model may expose this region through typed platform metadata or a typed firmware
storage specification. That is a future hardware-model extension, not a second hardware registry.
If a distinct `firmware` storage namespace is desired, it requires a separate storage-format
compatibility review. The recommended initial record layout uses proposed `data/firmware/...` paths
in the existing `data` namespace in the dedicated backend so `StorageIdentifier` remains compatible.

### 3.2 Proposed record layout

| Record | Purpose | Access rule |
| --- | --- | --- |
| `data/firmware/active.bin` | Active firmware descriptor: slot, revision, sequence, hash | Host/firmware recovery only; generation-checked atomic replacement. |
| `data/firmware/slot-primary.bin` | Default PIOS image | Read-only to ordinary guest code. |
| `data/firmware/slot-custom.bin` | Candidate or active custom firmware | Install/update only after complete validation. |
| `data/firmware/slot-recovery.bin` | Independent recovery firmware | Protected from custom firmware writes. |
| `data/firmware/config.bin` | Bounded firmware settings | Schema-validated; no arbitrary executable content. |
| `data/firmware/history.bin` | Bounded update/recovery metadata | Optional; never required to boot if corrupt. |

These paths are **proposed**, not existing VFS paths. They are storage identifiers in a separate
backend, not files exposed through the ordinary guest `/data` API.

### 3.3 Image format and integrity

A proposed firmware image contains a typed manifest and a verified PBC entry point. The manifest
includes:

- format version and `FirmwareId`/revision;
- display name and semantic version;
- target platform key and architecture requirements;
- minimum/maximum Power Up! API version;
- required and optional hardware/firmware capabilities;
- entry point (`main`, another valid function, or `<module>`);
- resource limits and storage quota;
- content SHA-256 and optional future distribution-signature reference.

The decoder must use strict UTF-8, bounded lengths/counts, explicit enum/value validation, duplicate
rejection, CRC/integrity checks, unsupported-version rejection, and trailing-data rejection. Guest
PBC is executable only after the existing compiler/verifier/admission checks. No Java native
serialization, reflection-based construction, arbitrary class loading, host executable content, or
live object references are permitted.

## 4. Installation, update, and validation

A firmware update is a transaction with one commit point:

1. Load the candidate from a bounded input record or host-authorized package source.
2. Decode its manifest and verify all sizes, identities, versions, capabilities, and dependencies.
3. Compile or decode its PBC and verify it against the firmware execution profile.
4. Check target platform compatibility and required capabilities. Unknown metadata produces
   `INSUFFICIENT_INFORMATION`, not automatic acceptance.
5. Write the candidate to the inactive firmware slot with a new sequence and existing revision/quota
   checks.
6. Read back and validate the candidate slot and hash.
7. Atomically replace `active.bin` with the candidate descriptor. This descriptor is the commit point.
8. Reboot through the bounded boot state machine. A failure before step 7 leaves the previous active
   descriptor and image intact.

A custom firmware package cannot overwrite the primary PIOS or recovery slot. The owner/server must
authorize installation; a client-supplied hash, owner, platform claim, or active descriptor is not
trusted.

## 5. Failure and independent recovery

A broken custom firmware must not permanently destroy the computer. The recommended recovery stack
has two independent levels:

1. **Recovery firmware:** a separately stored, verified recovery image that can inspect firmware
   metadata, restore a known-good custom/primary image, or select the default PIOS. It does not require
   the installed OS or the broken custom firmware to execute normally.
2. **Host-authorized emergency reflash:** if firmware metadata or all firmware images are corrupt, the
   server owner can restore a future pinned default-PIOS resource through a proposed server-side
   installation path that reuses existing server/SavedData patterns. No such firmware resource or
   installation path currently exists. This is emergency host infrastructure, not a Java recovery OS
   and not a normal boot path.

Recovery must preserve user data and OS volumes. It may invalidate the active firmware descriptor,
but it must not format `/data`, `/programs`, `/system/packages`, or OS volumes. Repeated failed boot
attempts are bounded and produce a stable recovery diagnostic rather than a boot loop.

[Firmware recovery diagram](diagrams/firmware-recovery.md)

## 6. Firmware resource bounds

The following are **proposed initial defaults**, not current constants. They reuse existing ceilings
where possible and must be reconciled with the actual hardware profile before implementation.

| Resource | Proposed bound |
| --- | --- |
| Firmware image | At most 1,048,576 bytes, matching the existing default `StorageProfile.maxRecordBytes` ceiling; smaller platform quotas may apply. |
| Firmware slots | Primary, custom, and recovery; at most one candidate update in flight. |
| Firmware RAM | `min(current available guest RAM, 4,194,304 bytes)`; the existing default VM memory ceiling is 4 MiB. |
| Firmware execution | At most 100,000 instructions per tick and one active boot-stage task; existing Stage 8 ceilings. |
| Firmware capabilities | At most 64 bounded capability IDs; unknown capabilities are not granted. |
| Firmware configuration | At most 4,096 bytes and a fixed typed key set. |
| Boot entries visible to firmware | At most 32 entries and 65,536 bytes of catalog metadata. |
| Diagnostics | At most 64 entries; stable codes, bounded messages, no host exception details. |
| Recovery attempts | At most 3 automatic attempts per power cycle, then require explicit host/owner recovery. |

## 7. Firmware component contract

| Contract element | Specification |
| --- | --- |
| Purpose | Provide a restricted, recoverable guest firmware environment and default PIOS. |
| Responsibilities | Initialization, discovery, POST, diagnostics, boot discovery/selection, configuration, update and recovery. |
| Dependencies | Canonical runtime/profile, hardware platform and compatibility services, dedicated firmware backend. |
| Public interfaces | Proposed `powerup.firmware` operations and versioned firmware image/configuration codecs. |
| Data ownership | Firmware region is motherboard-bound and separate from OS volumes; host owns authoritative recovery metadata. |
| Resource limits | Section 6 bounds plus existing VM/scheduler/device/storage limits. |
| Failure behavior | Invalid/corrupt firmware enters recovery; emergency default reflash remains available. |
| Security implications | Default-deny firmware capabilities; no host filesystem/process/network/JVM access or OS-data bypass. |
| Test requirements | Valid PIOS boot, custom firmware, unknown hardware, corrupt images, update atomicity, recovery and malicious API tests. |

## 8. Required future tests

- PIOS source compiles through the real pipeline and reaches the bootloader handoff in a test host.
- Custom firmware with valid and invalid platform/capability requirements is accepted/rejected
  deterministically.
- Firmware cannot read ordinary OS data, another computer's records, host paths, processes, network,
  reflection, or Minecraft internals.
- Primary/custom/recovery slot corruption, unsupported versions, invalid UTF-8, oversized records,
  trailing data, CRC/hash mismatch and duplicate identities are rejected without silent fallback to a
  valid empty image.
- Interrupted update preserves the previous active descriptor; recovery restores a known-good image.
- Repeated boot failures are bounded and produce deterministic diagnostics.
- Hardware replacement invalidates the firmware profile and requires revalidation.
