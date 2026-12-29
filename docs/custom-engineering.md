# Ultimate Computer System — Stage 4: Custom Engineering

## Scope

Stage 4 adds a constrained, server-authoritative custom engineering path for the existing Power Up!
hardware system. A player can save an immutable design revision, validate it against a technology
profile, estimate its manufacturing cost, register the resulting immutable hardware model, and then
explicitly register a Stage 3 manufacturing definition for that model.

This stage does **not** implement desktop assembly, peripheral gameplay, laptop/server/microcontroller
platforms, hardware-backed runtime enforcement, a manufacturing GUI or workstation block, factory
automation, Blueprint visual programming, a second hardware registry, a second compatibility engine,
or a second VM/language runtime. Stage 5 has not started.

## Identity and ownership boundaries

The existing concepts remain distinct:

| Concept | Stage 4 representation |
| --- | --- |
| `EngineeringDesign` | Editable design data converted into an immutable value object. |
| `EngineeringDesignRevision` | An immutable design snapshot plus its constraint-profile ID. |
| `EngineeringConstraintProfile` | Data-driven technology and feasibility limits. |
| `EngineeringValidationResult` | Overall and per-dimension statuses with deterministic diagnostics. |
| `EngineeringValidationRule` | An independently testable validation rule. |
| `EngineeringCostEstimate` | A pure estimate using Stage 3 resource request types. |
| `EngineeringSubmission` | A revision, its validation result, cost estimate, and submitter identity. |
| `HardwareModel` | The existing immutable technical model, with `CUSTOM` origin. |
| `HardwareModelRegistry` | The existing canonical model registry; no parallel registry is created. |
| `ManufacturingDefinition` / `ManufacturingCatalog` | The existing Stage 3 plan and catalog. |
| `HardwareComponentInstance` | A separately manufactured UUID instance; design editing never changes it. |

A design ID and revision identify a design snapshot. Conversion to a model uses `CUSTOM-<designId>`
and the same revision. A manufacturing definition uses `ENG-MFG-<designId>` and the same revision.
These identifiers are stable across persistence and reloads. A design's display name, description,
owner, state, and required manufacturing capabilities are metadata; they are not technical model
specifications. A manufactured instance still receives its own UUID and player-controlled name through
Stage 3.

## Typed designs and profiles

`EngineeringDesign` stores snapshots of the existing `HardwarePhysicalSpec`, `HardwareElectricalSpec`,
`HardwareInterfaceSpec`, and category-specific performance objects. It does not accept an arbitrary
JSON map or a second set of CPU/RAM/storage specifications. Collections are defensively copied and
exposed as immutable values. Category, subtype, performance kind, text, Unicode, collection, and
structural checks are performed before a design can be built.

The initial built-in profiles are:

- `PU-ENG-TIER1`: technology tier 1, supporting CPU, RAM, NVMe SSD, and SATA SSD designs.
- `PU-ENG-TIER2`: technology tier 2, with higher processing, memory, storage, power, interface, and
  firmware limits.

Profiles contain allow-listed typed limits such as maximum cores, clocks, cache, capacity, frequency,
power, voltage, dimensions, thermal watts, interface generation, firmware range, and cost limits.
`EngineeringQuantity` uses nonnegative bounded decimal values with explicit units; it rejects negative,
non-finite, excessive-precision, and out-of-range values. Limit keys and quantities must have matching
units. Profiles are immutable after registration, and duplicate profile IDs are rejected.

The profiles are illustrative game-level engineering constraints, not transistor-level or scientifically
exact simulations. Additional profiles can be registered programmatically by a host, but the NeoForge
server currently uses the built-in profiles and does not expose player profile authoring.

## Validation engine

`EngineeringValidationEngine` runs a bounded list of independent rules. The standard rules cover:

1. parameter/schema and technology support;
2. physical dimensions, form factors, sockets, and mounting metadata;
3. voltage, power, connectors, and electrical metadata;
4. interface protocols, generations, and capabilities;
5. firmware/platform requirements;
6. category-specific performance and technology limits;
7. thermal limits;
8. bounded resource/material cost feasibility; and
9. cross-parameter consistency, including memory/storage protocols, sockets, connectors, and voltage
   tolerance.

Results contain an overall status and a status for every dimension:

- `COMPATIBLE`;
- `COMPATIBLE_WITH_LIMITATIONS`;
- `INCOMPATIBLE`;
- `REQUIRES_FIRMWARE_OR_CONFIGURATION`; and
- `INSUFFICIENT_INFORMATION`.

Missing voltage, socket, firmware, interface, latency, or other required metadata produces an
insufficient-information result rather than being treated as zero or unlimited. Values outside a
profile produce incompatibility diagnostics. Registration requires a compatible result with no error
diagnostics; insufficient-information and firmware/configuration-required designs are not registered.

Diagnostics have stable uppercase codes, severity, dimension, parameter, expected/actual values, and a
human-readable message. Examples include `POWER_EXCEEDS_PROFILE`, `VOLTAGE_EXCEEDS_PROFILE`,
`DIMENSION_EXCEEDS_PROFILE`, `UNSUPPORTED_PROTOCOL`, `MEMORY_PROTOCOL_MISMATCH`,
`MISSING_FIRMWARE_INFORMATION`, `FIRMWARE_UNSUPPORTED`, `THERMAL_LIMIT_EXCEEDED`, and
`AMBIGUOUS_MANUFACTURING_CAPABILITY`. Diagnostic
ordering is deterministic. Machine callers must use codes rather than message text.

The engine limits rules to 64, diagnostics to 64, and design collections to their declared bounds. A
custom rule must itself be deterministic and bounded; the engine does not run background threads,
recursion, network access, or arbitrary host APIs. Rule evaluation never mutates a design, model, or
instance.

## Cost estimates

`EngineeringCostEstimator` calculates a deterministic `EngineeringCostEstimate` using the existing
`ManufacturingResourceRequest`, `ManufacturingMaterial`, and `ManufacturingEnergy` types. The initial
formulas use existing vanilla material IDs (`minecraft:iron_ingot`, `minecraft:gold_ingot`, and
`minecraft:redstone`) and RF. They are intentionally simple game-level estimates based on category,
capacity, clock, throughput, and power values.

Estimation uses bounded decimal/integer arithmetic and rejects estimates beyond profile cost limits or
Stage 3 quantity limits. Estimation and validation do **not** reserve, consume, or refund anything and
do not manufacture an instance. An estimate is not proof that a station or player can afford the design;
Stage 3 performs the actual resource transaction.

## Submission and registration

The normal host-neutral flow is:

```text
EngineeringDesignRevision
  → EngineeringValidationEngine.validate(...)
  → EngineeringCostEstimator.estimate(...)
  → EngineeringSubmission
  → EngineeringRegistrationService.registerModel(...)
  → EngineeringRegistrationService.registerManufacturingDefinition(...)
  → Stage 3 ManufacturingService
```

`EngineeringRegistrationService` revalidates the revision and recomputes the estimate before registration.
It requires the design owner and submitter to match the authenticated requester. It checks model-key
collisions, the prospective manufacturing-definition key, and both registry capacities before the model
registration operation. A design may declare at most one required station capability because a Stage 3
definition has one required-capability field; multiple capabilities are rejected as ambiguous. Invalid designs never reach
the registry.

Model and manufacturing-definition registration are deliberately separate operations. The model step
does not hide a non-atomic two-registry transaction. The definition step requires the exact registered
model, checks definition collisions and catalog capacity, and then registers an `EXTERNAL` Stage 3
definition using the estimate as its resource request. No component instance is produced by either
registration step.

The NeoForge adapter marks a stored design `REGISTERED` after model registration. On startup it
revalidates every persisted `REGISTERED` revision and reconstructs missing model/definition entries in
the existing shared registries. Conflicting entries or designs that no longer validate invalidate the
engineering runtime instead of bypassing validation.

## Persistence and security

`EngineeringDesignCodec` and `EngineeringDesignRevisionCodec` provide version-1 binary and Base64
records. The canonical typed specification payload is reused through `HardwareModelCodec`; engineering
metadata is wrapped with bounded fields. Records use strict UTF-8, CRC checksums, explicit versions,
defensive lengths/counts, canonical Base64 checks, and trailing-data rejection. There is no Java native
serialization, reflection-based construction, arbitrary class loading, executable content, or live
world/player/inventory/station/registry reference in a record.

Limits include 32,768 bytes per record, 44,000 Base64 characters, 128 designs, 32 revisions per design,
and 256 stored revisions. Malformed records are rejected; invalid saved data invalidates the runtime
and refuses further operations rather than silently becoming an empty valid design. Existing Stage 1
model and instance codecs are unchanged.

## NeoForge server API

`EngineeringServerRuntime` is a per-server adapter using the existing manufacturing runtime's shared
`HardwareModelRegistry` and `ManufacturingCatalog`. Important entry points include:

- `saveRevision(...)` / `saveRevision(ServerPlayer, ...)`;
- `submit(...)` and `validate(...)`;
- `estimate(...)`;
- `registerModel(...)`; and
- `registerManufacturingDefinition(...)`.

Player overloads derive the server and owner UUID from `ServerPlayer`; client-supplied ownership,
validation, resource balances, and registration claims are not trusted. There is no engineering GUI,
workstation block, new item identity, or client-authoritative manufacturing path in this stage.

## Bounds and validation evidence

The focused `CustomEngineeringTest` suite covers immutable/defensive designs, profile and quantity
validation, deterministic CPU/RAM/NVMe/tier-2 validation, physical/electrical/interface/firmware/
thermal/cross-parameter failures, missing-information behavior, exact non-consuming estimates,
ownership and collision checks, real Stage 3 manufacturing of independent named instances, codec
round-trips and malformed input, ownership-aware storage, rule bounds, and reload reconstruction.
The complete JDK-only regression suite also covers the existing language/runtime, Stage 1, Stage 2,
and Stage 3 behavior.

## Known limitations and future extension points

- Built-in profiles and cost formulas are intentionally small and illustrative.
- Custom engineering supports the typed categories supported by the selected profile; it is not an
  unrestricted specification editor.
- There is no datapack/profile loader, engineering GUI, workstation block, or automatic player-output
  routing in Stage 4.
- Model and definition registration are explicit separate steps; hosts must persist the design state
  through the supplied adapter to obtain reload reconstruction.
- Stage 2 can consume the resulting typed models for compatibility checks; Stage 3 can manufacture
  them; Stages 5–8 remain unimplemented.
