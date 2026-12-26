# Future OS developer guide

> **Status: proposed developer experience.** The directory layouts, OS manifests, commands prefixed
> with `os`, and guest APIs in this document are design examples only. They are not implemented tools
> or accepted package formats. Existing language/tooling commands are identified separately.

## 1. Reuse the existing toolchain

The future build pipeline must use the canonical front end and runtime:

```text
Power Up! source
  -> Lexer / Parser / Validator / NameResolver
  -> Compiler / SourceCompiler
  -> PbcModule / PbcVerifier / PbcCodec
  -> package and hardware-profile validation
  -> canonical Scheduler / VirtualMachine / VmExecutionSession
  -> existing host device and storage APIs
```

Existing host-side commands that can be reused now include:

```bash
./gradlew powerupTools -PtoolArgs="version"
./gradlew powerupTools -PtoolArgs="check path/to/program.pu"
./gradlew powerupTools -PtoolArgs="check-json path/to/program.pu"
./gradlew powerupTools -PtoolArgs="format path/to/program.pu"
./gradlew languageServer
```

The LSP and DAP implementations in `dev.powerup.tooling` can provide language diagnostics and
VM-debugger integration. They do not execute guest code for static diagnostics and do not provide an
OS project manager today. The standalone JAR can execute ordinary Power Up! programs, but it is not a
firmware, kernel, or Minecraft server environment.

Relevant existing APIs for a future build tool are:

- `SourceCompiler.compile(source, programId, executionProfile)` for source-to-verified-PBC validation;
- `PbcCodec.encode/decode` and `PbcVerifier.verify` for module admission;
- `PackageArchiveCodec`, `PackageManifest`, `PackageManager`, and `PackageModuleLoader` for package
  identity, dependencies and lazy imports;
- `HardwareExecutionProfile` / `RuntimeHardwareProfile` for target resource and capability validation;
- `ComputerFileSystem`, `StorageBackend`, and `ProgramRepository` for confined test fixtures.

## 2. Proposed OS project layout

A future OS project could use the following layout. These are documentation examples, not files that
currently exist in the repository.

```text
example-os/
  os-manifest.json              # proposed build-input manifest; not current PackageManifest v1
  README.md
  firmware/
    pios.pu                     # proposed default/custom firmware source
    recovery.pu
  boot/
    bootloader.pu
    catalog.json                # proposed boot catalog build input
  kernel/
    kernel.pu
    process.pu
    memory.pu
    filesystem.pu
    devices.pu
    ipc.pu
  drivers/
    standard/
      storage.pu
    custom/
      example-device.pu
  services/
    shell.pu
    package-manager.pu
    security.pu
  applications/
    hello.pu
  tests/
    boot-test.pu
    driver-test.pu
```

A firmware-only, kernel-only, driver-only, or application-only project can use a subset of this
layout. Each release manifest declares its `releaseKind`; a project does not gain privileges by
containing files with special names.

## 3. Proposed manifest example

The following JSON is an **illustrative build input**, not an accepted current manifest. The
recommended future format is a versioned extension of the existing package model with strict typed
decoding; JSON is not the canonical hardware specification or a substitute for PBC verification.

```json
{
  "format": 2,
  "release": {
    "id": "example.kernel",
    "kind": "KERNEL",
    "version": "0.1.0",
    "entry": "example.kernel",
    "api": { "minimum": "1.0", "maximum": "1.x" }
  },
  "platform": {
    "families": ["DESKTOP", "LAPTOP", "SERVER", "MICROCONTROLLER", "EMBEDDED"],
    "architecture": "x86-64",
    "minimumRamBytes": 4194304,
    "minimumStorageBytes": 1048576,
    "requiredCapabilities": ["system", "time", "storage"]
  },
  "resources": {
    "maxRamBytes": 4194304,
    "maxInstructionsPerTick": 100000,
    "maxTasks": 8,
    "maxStorageBytes": 1048576
  },
  "dependencies": [],
  "exports": ["example.kernel"],
  "files": {
    "kernel/kernel.pu": "<sha256>"
  }
}
```

The angle-bracket hash is illustrative only. A real build would compute deterministic SHA-256 hashes
and reject missing, duplicate, ambiguous, or invalid entries. The example's platform/capability values
are proposed and do not imply that every listed family supports every feature.

## 4. Illustrative Power Up! component APIs

All snippets below are **proposed pseudocode/contracts**, not claims that the current language or
host registry accepts these modules or signatures. Typed signatures are shown in contract notation;
the actual future language binding must use supported guest values and explicit capability checks.

### 4.1 Firmware

```text
# PROPOSED
powerup.firmware.info() -> dictionary
powerup.firmware.hardware() -> dictionary
powerup.firmware.post() -> dictionary
powerup.firmware.bootEntries() -> list
powerup.firmware.boot(entryId: string) -> dictionary
powerup.firmware.recover() -> dictionary
```

Example PIOS-shaped pseudocode:

```text
def main():
    hardware = powerup.firmware.hardware()
    assessment = powerup.firmware.post()
    if assessment["status"] == "READY":
        entries = powerup.firmware.bootEntries()
        powerup.firmware.boot(entries[0]["bootEntryId"])
    else:
        powerup.firmware.recover()
```

This example is intentionally illustrative; it is not a shipped PIOS implementation.

### 4.2 Kernel

```text
# PROPOSED
powerup.kernel.process.spawn(moduleId: string, entryPoint: string, limits: dictionary) -> int
powerup.kernel.process.state(processId: int) -> dictionary
powerup.kernel.process.cancel(processId: int) -> dictionary
powerup.kernel.memory.usage(processId: int) -> dictionary
powerup.kernel.memory.collect() -> dictionary
powerup.kernel.fs.mount(volumeId: string, mountPath: string, policy: dictionary) -> dictionary
powerup.kernel.ipc.send(receiver: int, type: string, payload: dictionary) -> dictionary
powerup.kernel.device.list() -> list
powerup.kernel.power.state() -> dictionary
```

A custom kernel would implement process and service policy in Power Up!, while the host enforces the
actual scheduler, memory, capability, ownership and storage boundaries.

### 4.3 Driver

```text
# PROPOSED driver lifecycle contract notation
initialize(context: DriverContext) -> DriverStatus
discover(context: DriverContext) -> list<DriverEvent>
start(context: DriverContext) -> DriverStatus
handleEvent(context: DriverContext, event: DriverEvent) -> DriverStatus
stop(context: DriverContext) -> DriverStatus
unload(context: DriverContext) -> DriverStatus
```

`DriverContext`, `DriverEvent`, and `DriverStatus` are proposed typed records, not current Java or
guest classes. A driver manifest declares target model/platform requirements, required/requested
capabilities, dependencies, entry point, and resource limits.

### 4.4 Application

Applications use the existing guest style where possible:

```text
# Existing-style host API call; the proposed OS service API is not implemented.
def main():
    info = powerup.system.info()
    print(info["computerId"])
```

A future OS application may additionally request a bounded OS service through a proposed capability-
checked API. It must not assume display, keyboard, mouse, audio, or network functionality that the
current hardware/runtime does not provide.

## 5. Proposed build and installation workflow

The following commands are **proposed**, not existing CLI commands:

```text
os new <project> --kind <FIRMWARE|BOOTLOADER|KERNEL|DRIVER|SERVICE|APPLICATION|OS>
os check <project>
os build <project> --target <platform-key>
os package <project> --output <package-path>
os validate <package-path> --computer <computer-id>
os install <package-path> --computer <computer-id>
os update <package-path> --computer <computer-id>
os remove <release-id> --computer <computer-id>
os boot-status <computer-id>
os recover <computer-id>
```

A future implementation should perform these phases:

1. Parse and validate the proposed manifest and project layout.
2. Compile every source module through the canonical front end.
3. Verify PBC and module exports/dependencies.
4. Evaluate target platform and hardware requirements without inventing missing capabilities.
5. Compute deterministic package content hashes and resource limits.
6. Validate the complete package before installation.
7. Stage an inactive slot/volume and atomically publish the active/catalog descriptor.
8. Boot or reload through the bounded recovery-aware lifecycle.

Distribution and sharing can initially use local/VFS package sources, matching the existing offline
package model. Remote registries, network downloads, and guest package mutation remain outside the
current implemented package contract and require separate future design.

## 6. Diagnostics and debugging

Existing tools provide source diagnostics and debugger attachment through LSP/DAP. A future OS
implementation should add bounded, stable diagnostic records rather than exposing host exceptions:

```text
component, componentId, stage, code, severity, message,
processId/serviceId/driverId (where applicable), profileFingerprint, logicalTick
```

Diagnostics must be bounded, deterministically ordered, and free of secrets, private source, other
owners' data, host paths, and arbitrary JVM details. Debugging a running OS must use the existing
scheduler/VM debugger contracts and must not create an unmanaged host thread.

## 7. Versioning and compatibility

Maintain independent version axes for:

- Power Up! language/API;
- PBC format and verification profile;
- package manifest and OS release manifest;
- firmware image and firmware configuration;
- boot catalog and boot entries;
- driver manifest and driver API;
- volume/catalog records;
- runtime snapshots and NeoForge SavedData.

Old records must remain readable through explicit version adapters or documented migrations. A new
OS release must declare its minimum API and hardware requirements and must not silently change the
identity of an already installed/booted image.

## 8. Required future developer-tool tests

- Example firmware, kernel, driver, service and application projects compile through the real
  toolchain and produce deterministic packages.
- Invalid manifests, unknown fields, unsafe paths, missing hashes and dependency cycles are rejected.
- Target platform validation accepts compatible fixtures and rejects missing/unsupported capabilities.
- Installation/update/recovery works through the real storage and boot contracts.
- LSP/DAP diagnostics remain bounded and do not expose host or cross-owner information.
- Existing CLI, standalone, language, hardware and Stage 8 regression tests remain intact.
