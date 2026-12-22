# Replaceable computer operating system

> **Status (M26):** implemented as a JDK-only OS contract with deterministic boot, package validation, atomic slot replacement, recovery, system services, and server-side shell integration. It uses the existing Power Up! PBC verifier, `ComputerRuntime`, scheduler, VM, VFS, and capability model. No live Minecraft GUI session has been verified.

## 1. Architecture and boundaries

The OS layer is in `dev.powerup.runtime.computer.os` and has no Minecraft or NeoForge dependencies:

- `OsBootloader` owns the deterministic OS state machine.
- `OsManifest`, `OsVersion`, `OsPackage`, and `OsPackageCodec` define the versioned package model and canonical encoding.
- `OsPackageValidator` checks API compatibility, hardware capabilities, PBC verification, and the declared entry point.
- `OsBuiltinPackageProvider` loads the single fixed built-in resource with exact-ID, size, hash, and identity checks.
- `OsPackageStore` owns bounded package slots and the active-slot descriptor in the existing VFS.
- `OsInstallationManager` implements validation, install, upgrade, uninstall, query, inspection, and recovery.
- `OsSystemServices` exposes bounded information, file/program/storage status, controlled application launching, and stop/restart requests.
- `ComputerOperatingSystem` coordinates these components per computer and integrates them with `ComputerLifecycle` without replacing its states or scheduler.

The existing terminal, source editor, Blueprint editor, compiler, PBC v1.0, VM, and device capability checks remain in use. The OS does not contain an interpreter, compiler, VM, scheduler, or second program repository.

## 2. Boot and recovery states

The OS states are `NO_OS`, `BOOTLOADER`, `BOOTING`, `READY`, `RECOVERY`, and `BOOT_ERROR`.

A powered activation starts at `BOOTLOADER`; successive ticks move through `BOOTING` and perform one validation attempt. A valid package initializes system services and enters `READY`. A missing package enters `RECOVERY`; invalid metadata, a corrupt package, incompatibility, or service initialization failure enters `BOOT_ERROR` or `RECOVERY` with a stable diagnostic. `RECOVERY` and `BOOT_ERROR` do not automatically retry, preventing boot loops. `reboot`, installation, upgrade, and recovery explicitly request a new bounded attempt.

Power loss deactivates services and returns the OS to `NO_OS`/offline. Chunk reload does not restore live OS services or VM frames. The existing computer lifecycle continues to use `OFF`, `BOOTING`, `READY`, `RUNNING`, `WAITING`, and `ERROR`; OS states are additional state, not a replacement for program execution states.

## 3. Package and manifest format

A package contains:

- package format version `1`;
- OS ID using the existing bounded program-ID character rules;
- display name;
- semantic OS version `major.minor.patch` with bounded numeric components;
- minimum Power Up! API version (`1.0` is the current supported API);
- entry point (`main`, another valid function name, or `<module>`);
- required capability IDs; and
- a nonempty, bounded PBC entry-point module.

The canonical binary content has strict lengths, counts, UTF-8 decoding, trailing-data rejection, deterministic capability ordering, and a maximum content size of 140,000 bytes. The entry point is at most 131,072 bytes. A SHA-256 digest is computed over the canonical content and stored with each slot. There is no signing-key or certificate infrastructure.

Installation and boot reject incompatible API requirements, unavailable required capabilities, invalid PBC, missing entry points, corrupt hashes, malformed records, and excessive sizes. Required capabilities are requirements checked against the computer's hardware profile; they are never converted into grants. Runtime execution continues to use only the hardware's existing capabilities.

## 4. VFS layout and atomic replacement

OS data is separate from user data under `/system/os`:

- `active.bin` — versioned active-slot descriptor;
- `slot0.bin` and `slot1.bin` — bounded package records containing sequence, canonical content, and SHA-256 digest;
- `/system/os/*.pkg` — optional input package files accepted by the shell installer.

The directory is created lazily on the first OS write. It is not a permanent hidden VFS directory, so an older user file at `/system/os` is not silently reinterpreted; installation instead fails safely and preserves that file. `/data`, `/config`, `/logs`, `/programs`, source files, Blueprint graphs, and other user records are not formatted or removed by OS operations.

Installation or upgrade performs these steps:

1. Validate the complete candidate before writing anything.
2. Require an idle computer and, for upgrade, a valid currently active OS.
3. Write the candidate to the inactive slot with a new sequence and the existing revision/quota checks.
4. Atomically replace `active.bin` with a descriptor for that slot using the VFS generation check.

The active descriptor is the commit point. A candidate validation, slot-write, quota, or descriptor-write failure leaves the previously active descriptor and working OS intact. An orphaned candidate slot is never trusted without a valid active descriptor. A successful upgrade leaves the previous active slot available as the recovery image. Uninstall atomically deactivates the active descriptor and retains the bounded inactive slots for explicit recovery; it does not delete user data.

Recovery inspects both slots and the active descriptor without throwing on malformed data. It selects a valid compatible slot, preferring the current valid slot or the highest-sequence valid recovery slot, and atomically restores the descriptor before rebooting. If no valid image exists, recovery returns `OS_NO_RECOVERY` without changing user files.

## 5. Services and shell integration

The existing server-authoritative shell accepts these additional commands while retaining all previous commands:

- `os info`, `os version`, `os status`, and `os inspect`;
- `os files`, `os programs`, and `os storage`;
- `os validate <path>`, `os install <path>`, and `os upgrade <path>`;
- `os validate builtin:powerup-basic`, `os install builtin:powerup-basic`, and `os upgrade builtin:powerup-basic`;
- `os uninstall` and `os recover`;
- `os reboot`, `os shutdown`, `os restart`, and `os launch`.

Package input paths must be normalized direct children of `/system/os` with a `.pkg` suffix. Shell requests retain the existing terminal-session, ownership, distance, payload, path-traversal, and server-thread checks. OS installation and execution are never performed by the client.

### Built-in package distribution

M26.1 includes one deterministic built-in package, `builtin:powerup-basic`, backed by the fixed mod-JAR resource `/data/powerup/os/powerup-basic.pkg`. The resource is 396 bytes and has SHA-256 `54dfdcdaa2b725132b4a16150235f40cc0e8e70ea0b4823d2abd514aa92e71cc`. It was generated once with the existing lexer, parser, compiler, and PBC encoder; the runtime provider does not invoke a compiler or interpreter. It contains OS ID `powerup-basic`, display name `Power Up! Basic OS`, version `1.0.0`, API minimum `1.0`, entry point `main`, and no required device capabilities. Its entry point returns `0` and does not use `print()`.

`OsBuiltinPackageProvider` accepts only the exact identifier `builtin:powerup-basic`. Unknown identifiers, traversal-like identifiers, missing resources, oversized resources, hash mismatches, decoding failures, and identity mismatches are rejected before installation. Reads are capped by the existing package content limit. The provider verifies the pinned hash and decodes through `OsPackageCodec`; installation and validation then use the existing `OsPackageValidator` and `OsInstallationManager`. No client-supplied package bytes, arbitrary resource paths, or host filesystem paths are accepted by this mechanism. Existing `/system/os/*.pkg` path-based validate, install, and upgrade commands remain available.

The player-facing installation command is:

```text
os install builtin:powerup-basic
```

Expected shell output is `installed=powerup-basic version=1.0.0`. After `os reboot`, the OS reaches `READY`; `os launch` returns `launch=OK`, and the existing VM emits `return=0`. These are contract-level expectations, not a claim of live Minecraft verification.

Installation and upgrade intentionally restart the bounded boot process. Calling `os launch` before the bootloader and system services reach `READY` returns `OS_NOT_READY`; this is an explicit asynchronous-boot result, not a request to bypass boot. After the normal ticks, `os status` reports `READY`, and launch succeeds. A regression test covers both the early result and the post-boot launch. Live Minecraft verification of this timing remains pending.

`os launch` decodes the installed package's verified PBC and installs it through `ComputerRuntime` with the declared entry point. It then uses the existing lifecycle and scheduler. Launching an OS application uses the existing single selected-program runtime slot; it does not delete or overwrite the user's stored `.pys`, `.pbc`, or Blueprint records. An optional backward-compatible `PowerUpOsApplication` NBT marker distinguishes an OS application reference from a user repository reference during reload; OS application revisions come from the validated package slot rather than the user repository. Stop, restart, and shutdown requests use the existing lifecycle and release scheduler resources safely.

## 6. Security and compatibility

- All OS mutation is server-authoritative and isolated by the computer's VFS/storage backend.
- No host filesystem, process execution, arbitrary network access, Java reflection, or direct Java host access is exposed.
- Package capabilities do not bypass the default-deny device capability system.
- VFS quotas and record limits apply to OS slots and descriptors.
- Corrupt OS records produce bounded diagnostics and recovery states rather than crashing Minecraft.
- Existing direct-language, source-editor, Blueprint, shell, persistence, and VM paths remain compatible.

## 7. Verification and limitations

JDK-only tests cover codec/hash validation, deterministic built-in resource regeneration, built-in lookup and unknown-ID rejection, corrupt/missing/oversized resources, compatibility validation, missing and valid boot, invalid and incompatible packages, atomic upgrade failure, descriptor-write failure, recovery, quotas, uninstall, isolation, persistence, path handling, path-based and built-in shell commands, real VM application launch, and existing source-program execution after OS installation.

Still requiring live Minecraft testing: block-entity tick integration, terminal packet delivery, GUI status presentation, world/chunk reload, and the complete in-game OS installation/recovery workflow. No complete desktop OS or graphical OS application manager is included in M26.
