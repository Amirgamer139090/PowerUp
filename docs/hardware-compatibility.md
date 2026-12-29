# Ultimate Computer System — Stage 2: Hardware Compatibility

## Scope

Stage 2 adds a deterministic, data-driven compatibility engine for proposed hardware
configurations. It consumes the immutable Stage 1 `HardwareModel`, `HardwareModelKey`,
`HardwareModelRegistry`, and `HardwareComponentInstance` types; it does not create a second
hardware model or registry.

This stage is primarily JDK-only under `dev.powerup.hardware`. It does **not** implement Stage 3
manufacturing, Stage 4 custom engineering, computer assembly UI, laptop/server/microcontroller
product implementations, peripheral UIs, or hardware-backed runtime enforcement. The language
runtime, PBC formats, scheduler, and NeoForge device behavior are unchanged. Stage 3 has not
started.

## Architecture

The engine has three layers:

1. **Immutable model and instance inputs** — Stage 1 technical specifications and manufactured
   component identities remain authoritative.
2. **Typed proposed-configuration values** — `HardwareConfiguration` contains
   `HardwareConfigurationComponent` entries with roles, slot/mount assignments, interface ports,
   power ports, and optional normal/peak demand overrides. `HardwareConfigurationConnection`,
   `HardwarePowerConnection`, and `HardwarePlatformContext` describe proposed links and platform
   context. These are configuration values, not persistent hardware-model definitions.
3. **Independent rules** — `PhysicalCompatibilityRule`, `ElectricalCompatibilityRule`,
   `InterfaceCompatibilityRule`, `FirmwareCompatibilityRule`, and
   `ConfigurationCompatibilityRule` each produce a `HardwareCompatibilityRuleOutcome`.
   `HardwareCompatibilityEngine` merges outcomes into a `HardwareCompatibilityResult`.

`HardwareCompatibilityRule` is the extension API. A custom rule supplies a unique ID, one
`HardwareCompatibilityDimension`, and a bounded, read-only `evaluate` method. Rules receive the
registry and either a pair or a configuration through `HardwareCompatibilityRuleInput`; they do
not receive host filesystem, network, process, or arbitrary Java-object capabilities. The engine
sorts rules by ID and sorts result diagnostics and negotiations before returning them.

## Result and status model

`HardwareCompatibilityResult` contains an overall status, a status for each evaluated dimension,
structured diagnostics, and interface negotiations. A diagnostic contains a stable upper-case
code, a human-readable message, affected model/instance references, and typed evidence values.
Machine callers must use codes, not message text.

| Status | Meaning |
| --- | --- |
| `COMPATIBLE` | All evaluated requirements are known and satisfied. |
| `COMPATIBLE_WITH_LIMITATIONS` | A valid link or configuration operates with a reduced generation, bandwidth, lane count, or similar limitation. |
| `INSUFFICIENT_INFORMATION` | Required metadata is missing or unknown; no zero/unlimited assumption is made. |
| `REQUIRES_FIRMWARE_OR_CONFIGURATION` | A known requirement can be satisfied by an update or configuration change. |
| `INCOMPATIBLE` | A known requirement is violated or the proposed configuration is structurally invalid. |

Severity is combined deterministically: `INCOMPATIBLE` dominates, then
`REQUIRES_FIRMWARE_OR_CONFIGURATION`, then `INSUFFICIENT_INFORMATION`, then
`COMPATIBLE_WITH_LIMITATIONS`, then `COMPATIBLE`. Dimensions are `PHYSICAL`, `ELECTRICAL`,
`INTERFACE_PROTOCOL`, `FIRMWARE_PLATFORM`, and, for whole configurations, `CONFIGURATION`.
A missing rule for an expected dimension produces `NO_COMPATIBILITY_RULE` and
`INSUFFICIENT_INFORMATION`, never a fabricated success.

Examples of stable diagnostic codes include:

| Code | Meaning |
| --- | --- |
| `SOCKET_MISMATCH`, `SLOT_MISMATCH`, `FORM_FACTOR_MISMATCH` | Physical requirement mismatch. |
| `PHYSICAL_METADATA_MISSING`, `CLEARANCE_UNKNOWN` | Physical metadata is insufficient. |
| `INSUFFICIENT_CLEARANCE` | Component dimensions exceed the assigned clearance. |
| `VOLTAGE_MISMATCH`, `VOLTAGE_OUT_OF_TOLERANCE`, `VOLTAGE_TOLERANCE_UNKNOWN` | Voltage is outside a known range, outside tolerance, or cannot be judged. |
| `POWER_CONNECTOR_MISMATCH`, `POWER_CAPABILITY_MISSING` | Power connector or required capability is unavailable. |
| `INSUFFICIENT_POWER_CAPACITY`, `POWER_CONNECTION_OVERLOAD`, `RAIL_OVERLOAD` | Aggregate, connection, or rail demand exceeds capacity. |
| `POWER_DEMAND_UNKNOWN`, `POWER_SOURCE_CAPACITY_UNKNOWN`, `RAIL_CAPACITY_UNKNOWN` | Power information is insufficient. |
| `INTERFACE_TYPE_MISMATCH`, `CONNECTOR_MISMATCH`, `PROTOCOL_MISMATCH` | Interface negotiation cannot proceed. |
| `PROTOCOL_REQUIREMENT_MISSING`, `PROTOCOL_REQUIREMENT_INVALID` | A declared protocol requirement is absent or malformed. |
| `INTERFACE_CAPABILITY_MISSING`, `BANDWIDTH_UNKNOWN`, `LANE_COUNT_UNKNOWN`, `LANE_COUNT_INSUFFICIENT` | Interface capability or negotiation metadata is missing/insufficient. |
| `FIRMWARE_UPDATE_REQUIRED`, `FIRMWARE_CAPABILITY_MISSING`, `FIRMWARE_VERSION_UNSUPPORTED` | Firmware version/capability outcome. |
| `PLATFORM_MISMATCH`, `MEMORY_TECHNOLOGY_UNSUPPORTED`, `BOOT_DEVICE_UNSUPPORTED`, `SECURE_BOOT_UNSUPPORTED` | Platform requirement mismatch. |
| `EXCLUSIVE_SLOT_CONFLICT`, `SLOT_OVERCOMMITMENT`, `MISSING_REQUIRED_COMPONENT`, `DUPLICATE_CONNECTION_ENDPOINT` | Whole-configuration structural failure. |
| `MODEL_UNKNOWN`, `MODEL_UNSUPPORTED_REVISION`, `MODEL_OBSOLETE` | Model reference cannot be used safely. |
| `TOO_MANY_COMPONENTS`, `TOO_MANY_CONNECTIONS`, `DIAGNOSTIC_LIMIT_EXCEEDED`, `NEGOTIATION_LIMIT_EXCEEDED` | Explicit evaluation/resource bound reached. |

## Pairwise evaluation

```java
HardwareCompatibilityEngine engine = new HardwareCompatibilityEngine(registry);
HardwareCompatibilityResult result = engine.evaluatePair(cpuInstance, motherboardInstance);
HardwareCompatibilityResult withPlatform = engine.evaluatePair(cpuInstance, motherboardInstance, platform);
```

Pairwise evaluation covers physical, electrical, interface/protocol, and firmware/platform
dimensions. It does not imply whole-configuration validity: slots, aggregate power, required
roles, and connection conflicts require `evaluateConfiguration`.

Unknown or unsupported model references produce `MODEL_UNKNOWN`, `MODEL_UNSUPPORTED_REVISION`, or
`MODEL_OBSOLETE` with an insufficient/incompatible result. Obsolete models remain inspectable but
are not treated as operational. Evaluation uses the registry's current exact model key and
revision; there is no stale cross-evaluation cache.

## Physical compatibility

The physical rule evaluates typed socket, mounting/slot, and form-factor requirements in both
directions where the component categories are related. It covers:

- CPU, GPU/microcontroller, and cooler socket requirements against motherboards.
- RAM form factor and DIMM/SO-DIMM mounting against motherboard slots.
- Storage, expansion-card, cooler/fan/radiator mounting and case/backplane assignments.
- Motherboard/case form-factor requirements.
- GPU, storage, expansion, and cooling clearance against configured case/mount clearances.
- Laptop-integrated restrictions and server-backplane storage relationships.

A matching socket or connector is only one input. If dimensions, mounting information, or
clearance are absent, the result is `INSUFFICIENT_INFORMATION` with a specific diagnostic. A
case/GPU pair without clearance metadata is not silently accepted. Configured clearances use
millimeter `HardwareClearance` values and are checked against the immutable physical dimensions.

## Electrical and power compatibility

Electrical checks cover required/supplied voltage, known maximum voltage ranges, optional
percent tolerances, connectors, required power capabilities, aggregate demand, peak demand,
power-source output, platform power limits, individual power connections, and named rails.
PSU, battery, and power-controller roles can provide power; active loads include processing,
memory, storage, cooling, expansion, controller, and peripheral roles.

All threshold arithmetic uses `BigDecimal`, including tolerance multiplication and aggregate sums.
The engine rejects arithmetic beyond its explicit power safety bound with `NUMERIC_LIMIT_EXCEEDED`.
It does not use floating-point equality for critical capacity decisions.

Stage 1 stores power consumption as a primitive double, so zero cannot always distinguish “off”
from “unknown.” The configuration API therefore provides optional `powerDemandWatts` and
`peakPowerDemandWatts` overrides. For active loads, an not explicitly overridden zero is reported as
`POWER_DEMAND_UNKNOWN`. Only explicit passive roles (`CASE`, PSU, battery, and power controller)
may treat an not explicitly overridden zero as zero additional demand. Positive non-active demand is retained
as known demand. Unknown peak demand produces `PEAK_DEMAND_UNKNOWN` rather than being treated as
equal to normal demand without evidence.

A missing source capacity, connection capacity, rail capacity, voltage, tolerance, or demand is
reported explicitly. Aggregate capacity and per-rail capacity are independent checks; passing one
does not hide a failure in the other. Power connections also check rail identity and required
load capabilities.

## Interface and protocol negotiation

The interface rule checks type, connector, protocol, version/generation, direction, capabilities,
bandwidth, and optional lane counts. Connector fit alone never implies protocol compatibility.
Declared `PROTOCOL` requirements are checked in addition to endpoint specifications, so matching
specs cannot bypass an unmet requirement.

The deterministic negotiation table currently provides backward/forward generation negotiation
for PCIe, NVMe, and USB protocol families. Other protocols require an exact compatible protocol;
DDR4/DDR5, HDMI/DisplayPort, and unrelated bus protocols are not assumed compatible. A reduced
mode produces `COMPATIBLE_WITH_LIMITATIONS` and a `HardwareCompatibilityNegotiation` containing
the selected protocol, version, bandwidth, lanes, direction, and negotiated capabilities.

Bandwidth is the minimum of the two reported limits. If either limit is missing, the result is
`BANDWIDTH_UNKNOWN`. Lane counts are optional configuration metadata: when both are present the
minimum is negotiated; when a required or reported lane count is missing, the result is
`LANE_COUNT_UNKNOWN`; when the negotiated count is below a requirement, it is
`LANE_COUNT_INSUFFICIENT`. Direct pair capability sets are treated conservatively as required
capabilities; configured ports can declare explicit `requiredCapabilities` and `requiredLanes`.

This is a game-level compatibility model, not an implementation of physical electrical signaling
or a complete protocol stack.

## Firmware and platform compatibility

`HardwarePlatformContext` can describe a platform ID, optional architecture and firmware version,
optional firmware capabilities, memory technologies, boot protocols, and secure-boot requirements
and support. `HardwareFirmwareCapability` uses stable typed identifiers and integer versions.
`PLATFORM_FIRMWARE` and `SECURE_BOOT` are predefined capability identifiers; other features such
as CPU features, BIOS/UEFI support, controllers, or buses can use their own stable identifiers.

Compatibility requirements support minimum and maximum versions; maximum version `0` retains the
Stage 1 unbounded convention. A too-old capability produces
`REQUIRES_FIRMWARE_OR_CONFIGURATION` with `FIRMWARE_UPDATE_REQUIRED`. A missing capability,
unsupported architecture, memory technology, boot protocol, or secure-boot configuration produces
an incompatible result. Missing platform metadata produces an insufficient-information result.
Non-boot protocol requirements are handled by interface negotiation, not incorrectly treated as
boot-device requirements.

## Whole-configuration validation

`HardwareConfiguration` supports:

- Component roles and required roles.
- Slot/mount assignments with capacity, exclusivity, socket, mounting types, and clearance.
- Interface and power port profiles and endpoint references.
- Data/cooling/firmware connections and separate power connections.
- Optional platform context and normal/peak demand overrides.

Whole-configuration checks include duplicate component instances, non-operational components,
duplicate port IDs, exclusive-slot conflicts, slot overcommitment and inconsistent capacities,
missing required roles, missing endpoints, self-connections, duplicate connection IDs/endpoints,
multiple power connections to one load port, invalid demand metadata, and lane/capability
inconsistencies. The electrical and firmware rules then evaluate the complete proposed system,
so individually valid parts can still produce a global incompatibility.

An empty configuration is `INSUFFICIENT_INFORMATION` with `CONFIGURATION_EMPTY`; it is not
reported as a valid system.

## Determinism, bounds, and persistence

Defaults are bounded by `HardwareCompatibilityLimits`:

- 64 components and 128 total connections per evaluation.
- 64 rules, 256 diagnostics, and 128 negotiations per result.
- Configuration records also have defensive structural bounds for components, connections,
  slots, and ports.

The engine performs direct evaluation with a per-evaluation immutable resolution snapshot, not a
global or stale cache. Each component is resolved once per evaluation and shared by the rules;
model revision changes are visible on the next call. Registry lookup and rule execution are
bounded by the registry and configuration limits. Diagnostics and negotiations are deterministically sorted and truncated
with explicit limit diagnostics.

Stage 1's version-1 model and instance codecs are unchanged. Stage 2 adds only backward-compatible
enum constants for additional form factors, mounting types, connectors, and protocols
(including wireless, Bluetooth, GPIO, serial, and audio protocols). Existing enum names and codec
versioning are preserved, so old records need no migration and new records remain deterministic.
No PBC or language-runtime serialization was changed.

## Validation and known limitations

The focused `HardwareCompatibilityTest` suite contains 34 tests covering physical, electrical,
interface, firmware, whole-configuration, security/limit, determinism, revision, malformed-input,
and Stage 1 codec regression cases. The complete JDK-only regression suite passes **1,491/1,491 tests** with no skips or failures.

Known limitations:

- No transistor-level electrical hazard simulation, complete protocol electrical specification,
  or formal compatibility proof is provided.
- No cache is used; very large custom rule sets remain bounded by configuration but are not
  performance-tuned.
- No datapack loader, player-created model editor, manufacturing recipe, assembly UI, complete
  hardware catalog, peripheral implementation, or runtime resource enforcement is included.
- Missing metadata intentionally yields insufficient-information outcomes rather than guesses.
- NeoForge integration evidence must come from CI; a blocked local NeoForm artifact pipeline is
  not reported as a successful build.

Future stages can consume these typed requirements for compatibility-driven manufacturing,
validated custom models, device composition, and canonical runtime profile mapping without
redesigning the model/instance split.
