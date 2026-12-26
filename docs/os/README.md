# Power Up! operating-system ecosystem architecture

> **Status: architecture specification with OS-1 firmware storage implemented.** The document set
> describes the future programmable firmware, bootloader, kernel, driver, service, and application
> ecosystem. OS-1 implements motherboard-bound firmware storage and image management only. PIOS,
> firmware execution, a bootloader, a kernel, drivers, an operating system, a GUI, and recovery
> execution are not implemented. No guest firmware API or new runtime is included.
>
> **Architecture baseline audited:** `3fa655ebfb8c677c691146c9a9ec78d2100c2d6884ef35bd4966924914adbc4e`
> on `vibe/feat/parser-ast-225498`; OS-1 storage is implemented on the same branch.

## 1. Purpose and scope

Power Up! already has one language, one canonical PBC codec/verifier pipeline, one VM, and one
cooperative scheduler implementation. The proposed ecosystem must make those facilities usable as a
programmable computer platform without creating a second execution engine.

The intended future product is:

- PIOS, the default motherboard firmware, written as a Power Up! program in a restricted firmware
  environment.
- Player-authored firmware, bootloaders, kernels, drivers, services, shells, and applications, also
  written in Power Up! and admitted through the existing compiler/PBC/verifier pipeline.
- Multiple operating systems and boot entries on one computer, with deterministic selection,
  recovery, and transactional installation.
- A default reference OS that is itself a Power Up! program, rather than a Java-only guest OS.
- A headless initial OS. Graphical display, window, input, and rendering services are a separate
  future layer.

Java and NeoForge remain the host infrastructure. They provide scheduling, verification, bounded
resource accounting, storage, ownership checks, and server persistence. They do not become an
alternative guest operating-system execution environment.

This specification is deliberately **not** a claim that those future components exist. Existing
M26 functionality is a replaceable OS package/boot contract with a small PBC entry point; it is not
a complete firmware/kernel/driver operating system. See
[the existing OS contract](../runtime/operating-system.md).

## 2. Status vocabulary

| Label | Meaning |
| --- | --- |
| **Existing** | Present in the audited source tree and covered by an existing API or documented contract. |
| **Existing, limited** | Present, but it does not provide the complete capability described by the future product vision. |
| **Proposed** | A future contract or design decision. It is not implemented and must not be read as current behavior. |
| **Decision required** | The current code cannot determine the best design; alternatives and a recommendation are recorded. |

All API signatures in the proposed documents are illustrative contracts, not claims that the current
parser, module registry, or host adapter accepts them.

## 3. Terminology

| Term | Meaning in this specification |
| --- | --- |
| Host | Java/NeoForge infrastructure that owns servers, storage, hardware validation, and the canonical runtime. |
| Firmware / PIOS | Early boot code that initializes and assesses hardware, discovers boot devices, and transfers control to a bootloader. |
| Bootloader | Code that reads a boot catalog, selects an entry, and loads the smallest necessary OS loader/kernel components. |
| OS loader | The transition between bootloader and kernel initialization; it does not own a second VM. |
| Kernel | Power Up! code providing process, memory, filesystem, device, permission, IPC, power, and service policy on top of the canonical runtime. |
| Driver | A versioned Power Up! module with a typed lifecycle and explicit hardware/capability requirements. |
| Process | A guest execution identity with one or more canonical scheduler/VM tasks and resource limits. |
| Task | The existing scheduler/VM execution unit. An OS process identifier must map to canonical task identity rather than create a parallel scheduler. |
| Hardware execution profile | An immutable snapshot such as the existing `HardwareExecutionProfile`, implementing `RuntimeHardwareProfile`. |
| Volume | A bounded logical storage region routed through existing `StorageBackend` infrastructure; not a raw block device. |
| Boot entry | A typed record identifying an OS version, volume, loader/kernel entry points, priority, and recovery metadata. |
| Capability | A host-enforced right to invoke a device operation. Existing `Capability` is an enum; proposed OS-level capability IDs must not silently extend it. |
| Permission | An OS policy decision such as volume read/write or process control. It cannot grant a host capability by itself. |
| Recovery | A bounded path that restores firmware, boot metadata, or an OS without trusting a corrupt active record. |

## 4. Implemented foundations versus proposed OS capabilities

| Area | Audited implementation | Future OS relationship |
| --- | --- | --- |
| Language and compiler | `Lexer`, `Parser`, `Validator`, `NameResolver`, `Compiler`, `SourceCompiler` | Reuse for all guest components; no second compiler. |
| PBC and verification | `PbcModule`, `PbcCodec`, `PbcVerifier`, `PbcVerificationProfile`, `PbcModuleRegistration` | Reuse for firmware, bootloader, kernel, drivers, services, and applications. |
| VM and scheduler | `VirtualMachine`, `VmExecutionSession`, `Scheduler`, `SchedulerProfile`, `TaskSnapshot` | Reuse the same execution engine and resource model. |
| Computer runtime | `ComputerRuntime`, `ComputerLifecycle`, `ComputerProgramReference`, `SourceProgramManager` | Reuse program installation, lifecycle, task tracking, and checkpoints. |
| Hardware models | `HardwareModel`, `HardwareModelKey`, `HardwareModelRegistry`, `HardwareComponentInstance` | Reuse canonical model and instance identity; no second hardware registry. |
| Compatibility | `HardwareCompatibilityEngine`, `HardwareConfiguration`, `HardwareCompatibilityResult` | Reuse physical, electrical, interface, firmware, and configuration validation. |
| Manufacturing and engineering | `ManufacturingService`, `ManufacturingCatalog`, `EngineeringDesignService`, `EngineeringRegistrationService`, `EngineeringModelConverter` | Reuse manufacturing and custom-model registration; OS installation does not manufacture hardware. |
| Desktop and device platforms | `DesktopComputer`, `DesktopPlatformDefinition`, `DesktopAssemblyService`, `DevicePlatformService`, `DevicePlatformMetadata` | Derive platform capabilities and readiness; do not invent missing hardware. |
| Peripherals | `PeripheralConnectionService`, `PeripheralEndpoint`, `HostEndpoint`, `HostPort`, `DesktopHostPorts`, `DevicePlatformHostPorts` | Use discovered ports/capabilities for future drivers; no rendering or input delivery is currently implemented. |
| Stage 8 runtime | `HardwareExecutionProfile`, `HardwareRuntime`, `HardwareRuntimeManager`, `HardwareDeviceAdapter` | Derive and invalidate execution profiles; retain per-computer isolation and server authority. |
| Storage and VFS | `StorageBackend`, `StorageIdentifier`, `ComputerFileSystem`, `VirtualPath`, `ProgramRepository`, `StorageDeviceRouter`, `BoundedStorageBackend` | Reuse bounded records, quotas, atomic replacement, routing, and recovery. |
| Packages and modules | `PackageManager`, `PackageArchiveCodec`, `PackageManifest`, `PackageModuleLoader`, `StorageModuleLoader` | Reuse package identity, dependency resolution, and lazy module loading; OS metadata needs a versioned extension. |
| Checkpoints and persistence | `CheckpointStore`, `VmCheckpointCodec`, `SchedulerCheckpoint`, `HardwareRuntimeStateCodec`, `HardwareSavedData`, `DesktopSavedData` | Persist stable records only; never serialize live JVM/VM objects as a shortcut. |
| M26 replaceable OS | `ComputerOperatingSystem`, `OsBootloader`, `OsInstallationManager`, `OsPackageStore`, `OsPackageValidator`, `OsSystemServices` | Preserve legacy package slots and boot behavior while designing the larger ecosystem. |
| Firmware storage and images | **Implemented in OS-1:** `dev.powerup.hardware.firmware`, dedicated motherboard-bound backends, verified image envelopes, atomic state, and per-server persistence | Storage only; no firmware execution or guest API. |
| PIOS and custom firmware | **Proposed** | Requires firmware execution profiles, a pinned PIOS resource, and recovery execution design. |
| Multi-boot bootloader and catalog | **Proposed** | The existing `OsBootloader` is a host-side single-active-OS state machine, not a multi-boot guest bootloader. |
| Kernel and OS process model | **Proposed** | Existing scheduler tasks are reusable identities, but OS processes, permissions, IPC, and kernel services are not present. |
| Standard/custom/advanced drivers | **Proposed** | Current device bindings are fixed canonical operations; dynamic driver bindings require a reviewed host extension. |
| Default reference OS and GUI | **Proposed** | No complete guest OS or graphical display/input/rendering stack exists. |

## 5. Architectural invariants

1. **One canonical execution path.** Every guest component follows
   `source -> AST -> compiler -> PBC -> verifier -> scheduler -> VM -> host API`.
2. **Host is the root of trust.** Firmware, bootloader, kernel, drivers, and applications remain
   subject to host verification, capability checks, resource limits, ownership checks, and storage
   confinement.
3. **No guest-authored host escape.** A manifest, kernel, driver, or custom hardware model cannot
   grant itself a capability that the host has not authorized.
4. **Identity separation.** Computer, platform, model, component instance, profile, program, task,
   volume, boot entry, driver, service, and process identities remain distinct.
5. **Unknown is not compatible.** Missing hardware or firmware metadata produces an explicit
   insufficient-information or unsupported-capability result, never an assumed success.
6. **Bounded and deterministic.** Execution, diagnostics, records, collections, memory, storage,
   and recovery attempts have explicit bounds. Time-based boot behavior uses logical ticks.
7. **Persistent data is not live execution state.** Inactive source, PBC, packages, and data remain
   in storage. Active objects and frames remain under the existing logical RAM accounting.
8. **Recovery is independent of the active OS.** A broken firmware or OS image must not make the
   computer permanently unusable.

## 6. Documentation map

### OS-0 contract freeze (authoritative)

- [Architecture Decision Records (ADRs A–L)](decisions.md)
- [Authoritative contracts](contracts.md)
- [Security model](security-model.md)
- [Platform compatibility matrix](compatibility-matrix.md)
- [Implementation readiness](implementation-readiness.md)

### Architecture specification

- [Layered architecture and runtime contracts](architecture.md)
- [Firmware storage and proposed PIOS execution](firmware.md)
- [Boot process and multi-boot](boot-process.md)
- [Kernel, processes, memory, and system calls](kernel.md)
- [Driver architecture](drivers.md)
- [Storage, packages, installation, and lazy loading](storage-and-packages.md)
- [Security, isolation, and failure containment](security.md)
- [Future developer guide](developer-guide.md)
- [Dependency-aware implementation roadmap](roadmap.md)
- [Architecture diagrams](diagrams/layered-architecture.md)

The diagrams are:

- [Layered architecture](diagrams/layered-architecture.md)
- [Boot sequence](diagrams/boot-sequence.md)
- [Firmware recovery](diagrams/firmware-recovery.md)
- [Driver lifecycle](diagrams/driver-lifecycle.md)
- [OS installation and multi-boot](diagrams/os-installation-multiboot.md)
- [Process and capability boundaries](diagrams/process-capability-boundaries.md)

## 7. Explicit non-goals for this documentation mission

Do not implement or infer implementation of BIOS/PIOS, a bootloader, a kernel, any driver, an OS,
a GUI, a new VM/compiler/PBC format, a parallel scheduler, a new hardware registry, a new storage
engine, Minecraft blocks/items, or a new language roadmap stage. Do not merge or close PR #2, change
its base, or mark it ready for review.
