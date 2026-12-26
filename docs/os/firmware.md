# Firmware storage and image management

> **Status: OS-1 storage foundation implemented.** Motherboard-bound firmware storage, immutable image
> envelopes, installation metadata, integrity checks, atomic selection, recovery protection, and
> server-side persistence are implemented. PIOS, custom firmware execution, firmware VM profiles,
> bootloaders, kernels, drivers, GUI, and recovery execution remain proposed and are not implemented.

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

## 7. Explicit limitations

- No PIOS resource or firmware execution exists.
- No firmware execution profile, bootloader, multi-boot catalog, kernel, driver, or GUI exists.
- Recovery storage is implemented; recovery execution and emergency reflash are not implemented.
- Recovery images are write-once in this milestone.
- Primary image history is bounded to two installations; OS-1 does not provide primary-image removal,
  so further primary installations are rejected at that limit.
- NeoForge persistence uses the existing `ComputerStorageBackend` serializer; other backend
  implementations must provide an equivalent bounded serialization contract before being used by the
  server adapter.
- The full NeoForge Gradle build remains subject to the known `:createMinecraftArtifacts` Vineflower /
  NeoForm infrastructure failure; it is not a Java compilation result.
