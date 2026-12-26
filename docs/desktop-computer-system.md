# Ultimate Computer System — Stage 5: Desktop Computer System

## Scope

Stage 5 adds a persistent, server-authoritative desktop assembly domain to the existing Power Up!
hardware system. It reuses the Stage 1 model/instance registry and codecs, the Stage 2 compatibility
engine, and the Stage 3/4 manufacturing and engineering foundations. It does not create another
hardware registry, compatibility engine, manufacturing system, VM, or language runtime.

The initial catalog contains one illustrative ATX desktop platform and deterministic fixture models.
It is intended to prove the assembly and validation architecture, not to provide a complete computer-
building game or a transistor-level simulation.

**Stage 6 has not started.** Peripherals, laptop/server/microcontroller platforms, hardware-backed
Power Up! runtime enforcement, a graphical computer interface, OS boot/execution, networking, factory
automation, and Blueprint visual programming are outside this stage.

## Identity and domain model

| Concept | Representation |
| --- | --- |
| Desktop platform definition | `DesktopPlatformDefinition`: an immutable typed slot/connector/platform description. |
| Desktop computer | `DesktopComputer`: a unique UUID, optional owner, platform reference, installed components, connections, assembly state, and readiness state. |
| Installed component | `DesktopComponentAssignment` + `DesktopInstalledComponent`: a typed slot/position and the existing `HardwareComponentInstance`. |
| Data connection | `HardwareConfigurationConnection` with explicit component/port endpoints. |
| Power connection | `HardwarePowerConnection` with explicit source/load endpoints and an optional rail. |
| Validation | `DesktopValidationResult`: overall and per-dimension statuses, stable diagnostics, and negotiations. |
| POST/readiness | `DesktopPostResult`: `READY`, `INCOMPLETE`, `INSUFFICIENT_INFORMATION`, `FIRMWARE_REQUIRED`, or `BLOCKED`. |

A component instance is never converted into a model or cloned when installed. Two computers can use
instances of the same model while retaining different instance UUIDs and custom names. A desktop UUID
is independent of its platform key, component UUIDs, and connection IDs.

## Platform and slot model

`DesktopPlatformDefinition` contains bounded, typed `DesktopSlotDefinition` entries. Slot keys are
`(DesktopSlotType, index)` values rather than arbitrary strings. The initial ATX platform defines:

- required case and motherboard positions;
- a required AM5 CPU position;
- two DDR5 memory positions, the first required and the second optional;
- a required NVMe boot position and an optional SATA boot position;
- an optional PCIe expansion position with lane and clearance requirements;
- a required PSU position with voltage, connector, and capacity limits;
- a required AM5 cooling position; and
- an x86-64 firmware/platform context with explicit firmware capabilities, memory technology, boot
  protocols, and secure-boot metadata.

Slots carry typed roles, capacities, exclusive flags, sockets, mounting requirements, clearances,
memory technologies, protocols, required capabilities, lane requirements, supported form factors,
and optional electrical requirements. The initial platform also names its fixture motherboard and
case model keys; other platforms may leave those optional references empty for generic slot-based
definitions. Missing metadata remains missing; it is not replaced with zero, unlimited capacity, or
an assumed compatible value.

## Assembly operations and atomicity

`DesktopAssemblyService` provides host-neutral operations for creating a computer, installing,
removing, replacing, connecting/disconnecting data and power, inspecting, validating, and assessing
POST/readiness. Operations build an immutable candidate and validate it before returning a new state.
A failed operation throws `DesktopException` and leaves the original value unchanged.

The service rejects:

- duplicate component identities and occupied exclusive slots;
- components installed in the wrong role or an unknown slot;
- unresolved, obsolete, or non-operational component models;
- incompatible physical, electrical, interface, firmware, or structural candidates; and
- duplicate connection IDs, endpoints, self-connections, and multiple power connections to one load.

Incomplete drafts are allowed so components can be installed incrementally. Missing required slots
and missing power/data connections are reported as `INCOMPLETE`, not mislabeled as a hardware
incompatibility. Removing a component from a `READY` computer requires the explicit
`removeForMaintenance`/`replaceForMaintenance` transition; associated connections are removed atomically
with the component.

## Compatibility evaluation

`DesktopAssemblyValidator` converts the desktop state to the existing `HardwareConfiguration` and
delegates physical, electrical, interface/protocol, firmware/platform, and configuration checks to
`HardwareCompatibilityEngine`. Desktop-specific checks add typed slot role/form-factor, memory,
protocol/capability/lane, clearance, electrical-slot, structural-completeness, boot-device, and POST
rules.

Statuses are deliberately distinct:

- `COMPATIBLE` and `COMPATIBLE_WITH_LIMITATIONS`;
- `INCOMPLETE` for an assembly that is not structurally or electrically complete yet;
- `INSUFFICIENT_INFORMATION` when required metadata or model/platform references are unavailable;
- `REQUIRES_FIRMWARE_OR_CONFIGURATION` for a firmware update/configuration requirement;
- `OPERATIONALLY_BLOCKED` and `INCOMPATIBLE` for blocked or invalid combinations.

Diagnostics use stable uppercase codes, dimension, status/severity, optional slot and component UUID,
and typed values. Examples include `SOCKET_MISMATCH`, `MEMORY_TYPE_MISMATCH`,
`INSUFFICIENT_POWER_CAPACITY`, `POWER_CONNECTION_MISSING`, `PROTOCOL_MISMATCH`,
`INTERFACE_TYPE_MISMATCH`, `INSUFFICIENT_CLEARANCE`, `FIRMWARE_UPDATE_REQUIRED`,
`PLATFORM_MISMATCH`, `REQUIRED_SLOT_EMPTY`, and `BOOT_DEVICE_NOT_CONNECTED`. Message text is for
people; callers should use codes. Evaluation and diagnostic ordering are deterministic and bounded.

The valid fixture uses a PSU-to-motherboard 12 V power connection. The game-level model treats the
motherboard as the power-delivery hub for installed components; it does not claim to simulate individual
voltage regulators or direct 12 V connections to 1.2 V CPUs/1.1 V RAM. Aggregate demand and capacity
still use the existing exact decimal power checks.

## POST and readiness

`DesktopPostService` assesses structural completeness, required boot storage and its data connection,
power-source connectivity, component condition, compatibility diagnostics, and firmware/platform
requirements. A physically assembled computer can therefore be `INCOMPLETE`, `BLOCKED`, or
`INSUFFICIENT_INFORMATION` rather than `READY`. POST does not boot an OS or execute guest instructions.

## Persistence and recovery

`DesktopComputerCodec` provides version-1 binary and canonical Base64 records with:

- CRC protection and strict UTF-8 decoding;
- bounded record, string, component, port, connection, and collection sizes;
- explicit enum and identifier validation;
- nested use of the existing Stage 1 `HardwareComponentInstanceCodec`;
- deterministic ordering and trailing-data rejection; and
- no Java native serialization, reflection, arbitrary class loading, executable content, or live
  world/player/inventory/station references.

The platform key is resolved through `DesktopPlatformCatalog` after reload. Component model references
are resolved through the existing `HardwareModelRegistry`; unknown or obsolete references remain in the
computer as diagnosable invalid/unresolved state instead of being silently deleted. Corrupt saved data
is rejected and invalidates the server runtime rather than becoming an empty valid computer.

Current bounds include 32 computers, 32 components per computer, 64 data connections, 64 power
connections, 64 ports per component, 256 diagnostics, 65,536 bytes per record, and 87,500 Base64
characters. A record that exceeds its bound is rejected rather than truncated silently.

## NeoForge server integration

`DesktopSavedData` stores bounded Base64 records through the normal server `SavedData` lifecycle.
`DesktopServerRuntime` keeps a per-server runtime/store, reuses
`ManufacturingServerRuntime.modelRegistry(server)`, registers the deterministic desktop fixture models,
and exposes server-side create/install/remove/replace/connect/validate/POST methods.

Player overloads derive the server and owner UUID from `ServerPlayer`. The minimal held-item path reads
the existing `powerup:hardware_component` instance data component, validates ownership and compatibility
on the server, and consumes the item only after a successful installation. Client-provided ownership,
compatibility results, resource claims, and component identity claims are never trusted. There is no
new item identity or duplicate persistence system.

## Initial fixtures and examples

`DesktopFixtureModels` supplies illustrative ATX motherboard/case, 650 W and 100 W PSUs, NVMe storage,
an AM5 cooler, a PCIe expansion card, and CPU/RAM variants for socket, memory, clearance, firmware, and
platform tests. `DesktopPlatforms.ATX_KEY` is `PU-DESKTOP-ATX-01` revision 1. These are game-level
fixtures, not hardcoded product definitions or scientifically exact hardware specifications.

A valid fixture contains the ATX case and motherboard, AM5 CPU, DDR5 RAM, 650 W PSU, NVMe boot device,
and AM5 cooler, with an NVMe-to-motherboard data connection and PSU-to-motherboard power connection.
It validates as `COMPATIBLE` and assesses as `READY`.

## Validation evidence and reproducibility

The focused `DesktopComputerSystemTest` suite (24 tests) covers valid and incomplete assemblies,
socket/memory/power/interface/clearance/firmware/platform failures, exclusive slots, atomic failures,
replacement and maintenance removal, ownership, instance naming, deterministic codecs, malformed input,
and unresolved reload references. The complete JDK-only regression suite (1,550 tests) covers the
existing language/runtime and Stage 1–4 behavior.

Run the normal project checks with Java 21:

```bash
./gradlew test
./gradlew standaloneJar
java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar --version
```

The focused suite can also be run with the JUnit console launcher against the compiled main and test
classes. NeoForge adapter compilation and the full Gradle build are reported separately; a blocked
Minecraft artifact-generation step is not a successful build.

## Known limitations and extension points

- Only one illustrative ATX platform and a small fixture catalog are included.
- There is no desktop GUI, workstation block, monitor/keyboard UI, or automatic item routing beyond
  the minimal held-item server method.
- PCIe lane metadata is reported as unknown when a component does not provide it; it is not invented.
- Power delivery is a deterministic game-level model, not a circuit or transistor simulation.
- Custom platform datapack loading and player-authored platforms are future extension work.
- Stage 6 can add peripherals and connections; Stage 7 can add other device platforms; Stage 8 can
  connect these hardware limits to the existing Power Up! runtime. No such implementation is included
  in Stage 5.
