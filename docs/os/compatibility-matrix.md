# OS Platform Compatibility Matrix

> **Status: OS-0 contract freeze.** This document defines the platform capability and resource profiles
> for OS compatibility evaluation (ADR-K). All platform metadata sources are existing Stage 7 APIs.
> No OS release manifest or compatibility evaluation service is implemented. Source references verified
> against baseline commit `3fa655ebfb8c677c691146c9a9ec78d2100c2d6884ef35bd4966924914adbc4e`.

## 1. Evaluation model

An OS release declares **minimum** and **optional** requirements. The host evaluates them against the
current platform definition and installed hardware through existing APIs:

- `DevicePlatformService` / `DevicePlatformMetadata` — platform family, integrated/replaceable
  components, pins, ports, ownership.
- `DesktopPlatformDefinition` / `DesktopComputer` / `DesktopAssemblyService` / `DesktopPostService` —
  desktop slots, assembly, POST/readiness.
- `HardwareExecutionProfile` — immutable CPU/RAM/storage/GPU/network/power/thermal snapshot with
  SHA-256 fingerprint.
- `HardwareCompatibilityEngine` / `HardwareConfiguration` / `HardwareCompatibilityResult` — physical,
  electrical, interface, firmware, configuration validation.
- `PeripheralConnectionService` / `HostPort` / `HostEndpoint` — peripheral connectivity.

**Outcome semantics (frozen):**

| Condition | Outcome |
| --- | --- |
| Required metadata missing or unresolved | `INSUFFICIENT_INFORMATION` |
| Known requirement violated | `INCOMPATIBLE` |
| Platform operationally blocked (power/thermal/readiness) | `OPERATIONALLY_BLOCKED` |
| Optional capability absent | Reported as unavailable; never fabricated |
| All requirements met | Compatible |

Unknown is never treated as compatible. A manifest cannot grant capabilities by declaring them;
requirements are checked against actual hardware metadata.

## 2. Platform family matrix

| Capability / resource | Desktop | Laptop | Server | Microcontroller | Embedded |
| --- | --- | --- | --- | --- | --- |
| **Platform family key** | `DESKTOP` | `LAPTOP` | `SERVER` | `MICROCONTROLLER` | `EMBEDDED` |
| **Metadata source** | `DesktopPlatformDefinition`, `DesktopComputer` | `DevicePlatformMetadata` (laptop chassis/integrated) | `DevicePlatformMetadata` (server chassis/backplane) | `DevicePlatformMetadata` (MCU board) | `DevicePlatformMetadata` (embedded profile) |
| **CPU model** | Replaceable `HardwareSubtype.CPU` instances | Integrated + optional discrete GPU arrangements | One or more CPU sockets | MCU/CPU specification on board | SoC/constrained CPU |
| **RAM** | Replaceable DIMM slots; cap 268,435,456 bytes logical | Soldered or replaceable; battery-aware budget | DIMM banks; multi-channel aggregation | Constrained on-board RAM | Constrained on-board RAM |
| **Storage** | HDD/SATA SSD/NVMe SSD replaceable; boot device routing | Integrated + replaceable storage | Storage bays; multiple devices | On-board flash | On-board flash |
| **GPU / VRAM** | Replaceable GPU; VRAM metadata | Integrated GPU; optional discrete | Optional GPU | None assumed | Specialized or none |
| **Network** | Replaceable network card | Integrated Wi-Fi/Bluetooth + Ethernet | Multiple network interfaces | Optional radio | Specialized interfaces |
| **Power** | PSU; aggregate power validation | Battery + charging input + PSU | Redundant/multiple PSU | Board power input | Board power input |
| **Thermal** | Air/liquid cooling; platform thermal limits | Chassis thermal limits; cooling capability | Cooling capacity aggregation | Constrained thermal budget | Constrained thermal budget |
| **Ports / pins** | `DesktopHostPorts`; USB/display/audio/Ethernet | Integrated + external host ports | PCIe slots; network; storage | Typed GPIO/UART/I2C/SPI/CAN/ADC/PWM pins | Specialized typed pins/ports |
| **Peripherals** | Full Stage 6 peripheral support | Integrated display/keyboard/trackpad + external | Headless; network/storage peripherals | Minimal; typed pin connections | Specialized devices |
| **Readiness** | `DesktopPostService` POST states | Platform readiness + battery state | Platform readiness + PSU/thermal | Firmware/platform readiness | Profile readiness |
| **OS execution** | General-purpose headless; GUI only with future display/input | Battery/charging constraints; power profiles | Long-running services; multi-program scheduling | Small bounded workloads; no desktop assumptions | Declared device requirements; bounded control services |

## 3. Minimum OS requirement declarations (proposed manifest fields)

An OS release manifest (proposed, versioned extension of existing `PackageManifest`) declares:

| Field group | Fields | Evaluation |
| --- | --- | --- |
| Platform | `families` (subset of the five), `architecture` | Family key must match current platform; architecture must match CPU model |
| Memory | `minimumRamBytes`, `maximumRamBytes` | Compared against `HardwareExecutionProfile.MemorySnapshot` |
| Storage | `minimumStorageBytes` | Compared against storage snapshot and boot device capacity |
| Firmware | `requiredFirmwareCapabilities` | Checked against platform firmware capability metadata |
| Devices | `requiredDeviceCapabilities`, `optionalDeviceCapabilities` | Checked against installed component/port metadata; optional absent = reported unavailable |
| Resources | `maxRamBytes`, `maxInstructionsPerTick`, `maxTasks`, `maxStorageBytes` | Must be within current profile ceilings (RAM ≤ 268,435,456; instructions/tick ≤ 100,000; tasks ≤ 64) |

## 4. Family-specific constraints

### Desktop
- General-purpose headless execution is the baseline.
- GUI requires future display/input/rendering capabilities (ADR-L); not assumed.
- Replaceable components mean the profile can change; fingerprint invalidation applies (ADR-E).

### Laptop
- Battery state and charging input are explicit requirements for battery-powered operation.
- Integrated display/keyboard/trackpad are platform components, not duplicate external peripherals.
- Thermal limits and cooling capability constrain sustained workloads.
- Sleep/power profiles are future policy, not current behavior.

### Server
- Single-socket and multi-socket configurations are supported; aggregate CPU/memory/storage/PSU/
  cooling is validated deterministically.
- Long-running services and local multi-program scheduling are the primary use.
- No clustering or distributed execution.

### Microcontroller
- Constrained CPU/RAM/flash budgets; small bounded workloads only.
- Typed GPIO and serial interfaces (UART/I2C/SPI/CAN/ADC/PWM) have direction and electrical
  constraints; not every pin is a generic port.
- A full desktop OS configuration is **never** assumed compatible; desktop-only requirements produce
  `INCOMPATIBLE`.
- Firmware/platform architecture requirements must match the board metadata.

### Embedded
- Reuses the microcontroller platform core where appropriate; no parallel registry or runtime.
- Typed platform profiles declare specialized integrated devices and ports.
- Missing metadata produces `INSUFFICIENT_INFORMATION`, never assumed support.

## 5. Compatibility result record (proposed)

```text
CompatibilityResult:
  outcome: COMPATIBLE | INCOMPATIBLE | INSUFFICIENT_INFORMATION | OPERATIONALLY_BLOCKED
  platformFamily: PlatformFamily
  profileFingerprint: SHA-256 (existing HardwareExecutionProfile fingerprint)
  unmetRequirements: bounded list of { requirementId, expected, actual, code }
  unknownMetadata: bounded list of { field, reason }
  diagnostics: bounded list of stable codes (≤ 64)
```

The result is derived at validation time; it is not persisted as authoritative state. Unresolved
platform references are retained diagnostically.

## 6. Existing numeric ceilings (verified)

| Constant | Value | Source |
| --- | --- | --- |
| `HardwareExecutionProfile.MAX_LOGICAL_RAM_BYTES` | 268,435,456 | `HardwareExecutionProfile.java:63` |
| `HardwareExecutionProfile.MAX_LOGICAL_STORAGE_BYTES` | 16,777,216 | `HardwareExecutionProfile.java:64` |
| `HardwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK` | 100,000 | `HardwareExecutionProfile.java:65` |
| `HardwareExecutionProfile.MAX_TASKS` | 64 | `HardwareExecutionProfile.java:66` |
| `VmExecutionProfile` default `maxMemoryBytes` | 4,194,304 | `VmExecutionProfile.java:32` |
| `StorageProfile` default `maxRecordBytes` | 1,048,576 | `StorageProfile.java:14` |
| `StorageProfile` default quota | 16,777,216 | `StorageProfile.java:15` |
| `VirtualPath.MAX_PATH_CHARS` | 160 | `VirtualPath.java:9` |
| `VirtualPath.MAX_SEGMENT_BYTES` | 68 | `VirtualPath.java:10` |
| `OsPackage.MAX_ENTRYPOINT_BYTES` | 131,072 | `OsPackage.java` |

## 7. Required compatibility tests

- Each of the five platform families with a valid OS configuration produces `COMPATIBLE`.
- Each family with a known violated requirement produces `INCOMPATIBLE` with precise diagnostics.
- Missing/unresolved metadata produces `INSUFFICIENT_INFORMATION`, never `COMPATIBLE`.
- Microcontroller rejects desktop-only requirements (RAM, GPU, display) as `INCOMPATIBLE`.
- Laptop battery/charging requirements are evaluated against actual battery/charger state.
- Server multi-socket aggregation produces correct capacity results.
- All families execute through the same canonical VM and scheduler.
- Profile fingerprint change invalidates prior compatibility results.
