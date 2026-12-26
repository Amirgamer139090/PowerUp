# Ultimate Computer System — Stage 1: Hardware Foundation

## Scope

Stage 1 establishes the data-driven foundation for the Ultimate Computer System. It does **not**
implement Stage 2 compatibility evaluation, Stage 3 manufacturing recipes, Stage 4 custom
engineering, desktop/laptop/server assembly, peripherals, device platforms, or runtime integration.
The original 15-stage language roadmap and its runtime are unchanged.

The core is JDK-only under `dev.powerup.hardware`. Minecraft/NeoForge code is confined to the
existing integration layer. The mod ID remains `powerup`, the package namespace remains
`dev.powerup`, and the existing `authors="TheAGX"` metadata is unchanged.

## Model versus manufactured instance

| Hardware model | Hardware component instance |
| --- | --- |
| Immutable technical design and specifications | One manufactured object with a UUID identity |
| Stable model ID plus integer revision | Exact model key and revision reference |
| Category, subtype, provenance, origin, and obsolete status | Optional player custom name and owner |
| Physical, electrical, interface, compatibility, performance, and technology definitions | Manufacturing metadata and separate condition state |
| No player custom name or mutable runtime state | Names and condition never alter the model |

`HardwareModel` is an immutable record with defensive collection copies and semantic validation.
`HardwareComponentInstance` is an immutable snapshot with replace-on-write methods such as
`withCustomName`, `withOwner`, and `withCondition`. Two instances created from one model therefore
have identical technical specifications while retaining different UUIDs, names, owners, and
condition values.

Custom names contain 1–64 Unicode code points and at most 256 UTF-8 bytes. Blank names, control
characters, and leading/trailing whitespace are rejected. A missing name is represented by
`Optional.empty()`, not by using the name as an identifier. Instance identity is a UUID; names are
never unique keys.

## Taxonomy and typed specifications

The registry supports these category families and subtypes without forcing one common performance
record onto every component:

- **Processing:** CPU, GPU, microcontroller.
- **Memory:** RAM, VRAM, specialized memory.
- **Storage:** HDD, SATA SSD, NVMe SSD, future storage.
- **Power:** PSU, battery, power controller.
- **Cooling:** air cooler, case fan, liquid cooler, radiator/pump.
- **Connectivity and expansion:** network card, audio card, expansion card, controller.
- **Platform:** motherboard, case/chassis, laptop chassis and integrated components, server
  chassis/backplane.
- **Peripherals:** monitor, keyboard, mouse, headset, microphone, camera, speakers, printer.

`HardwarePhysicalSpec` uses explicit millimeter/gram units, form factor, mounting and socket
requirements, and a condition limit. `HardwareElectricalSpec` uses volts, watts, amps, power
connectors, and optional upper limits. `HardwareInterfaceSpec` combines interface, connector,
protocol, generation/version, optional megabit/second bandwidth, direction, and capabilities.
`HardwareCompatibilityRequirement` records socket, slot, form-factor, voltage, power-connector,
protocol, firmware, and platform requirements with bounded version ranges.

Performance is a sealed, category-appropriate hierarchy:

- `HardwareProcessingPerformance`: cores, threads, clocks, cache, optional latency/throughput.
- `HardwareMemoryPerformance`: capacity, transfers/second, optional latency, memory technology.
- `HardwareStoragePerformance`: capacity, sequential read/write rates, optional latency, generation.
- `HardwarePowerPerformance`: optional watt-hours, output watts, chemistry.
- `HardwareCoolingPerformance`: optional airflow, noise, pump flow, radiator length.
- `HardwareConnectivityPerformance`: optional network rate/range, audio channels, connection limit.
- `HardwarePeripheralPerformance`: pixel dimensions, optional refresh/response/sensor/print metrics,
  channels.
- `HardwarePlatformPerformance`: expansion slots, drive bays, memory slots, memory/power limits.

All numeric fields are typed and finite; invalid ranges and category/performance mismatches produce
field-specific or stable diagnostic errors. No untyped specification map is used.

## Registry and revisions

`HardwareModelRegistry` stores models in deterministic key order and provides:

- `register`, `registerBuiltIn`, and `registerExternal` registration channels.
- Exact `find(modelId, revision)` and deterministic `findLatest`/`findLatestActive` lookup.
- `resolve` with `RESOLVED`, `UNKNOWN_MODEL`, `UNSUPPORTED_REVISION`, or `OBSOLETE_REVISION`.
- Duplicate key rejection, a 256-model bound, and at most 32 revisions per model ID.
- `BUILT_IN`, `DATAPACK`, and `CUSTOM` origin separation. Player-facing custom-model registration is
  deliberately not exposed in Stage 1; the external channel is the extension point for Stage 4.

`HardwareModels` contains only two illustrative built-in definitions, `PU-CPU-08C-35` and
`PU-DDR5-16GB-5600`, to test the architecture and item adapter. They are not a complete product
catalog and do not require future CPUs, GPUs, storage, or peripherals to become Java classes.

## Persistence and defensive parsing

`HardwareModelCodec` and `HardwareComponentInstanceCodec` provide version-1, CRC-checked binary
records and Base64 helpers. They use strict UTF-8, bounded strings/collections, deterministic field
ordering, trailing-data checks, and no Java object deserialization.

- Model records are limited to 16,384 bytes and 22,000 Base64 characters; at most 64 interfaces,
  compatibility requirements, and technologies are accepted.
- Instance records are limited to 4,096 bytes and 5,500 Base64 characters.
- Model serialization includes the complete immutable definition. Instance serialization includes
  UUID, model key/revision, optional custom name/owner, manufacturing metadata, and condition; it
  does not duplicate the model specification.
- Decoding an instance re-resolves its model key against the supplied registry. Unknown and unsupported
  references retain the instance data with an explicit status and an empty model reference. Obsolete
  references remain inspectable but are not operational and cannot be manufactured anew.
- Unsupported versions, malformed UTF-8, invalid enums, duplicate records, CRC mismatches, trailing
  bytes, and oversized inputs are rejected rather than silently discarded.

The registry itself is not a world-save database. Built-ins are registered deterministically at
startup; external model definitions can use the model codec and `registerExternal` when the future
datapack/external-definition loader is implemented.

## Minimal Minecraft integration

`powerup:hardware_component` is a non-stackable demonstration item. Its
`powerup:hardware_component_instance` data component stores the bounded Base64 instance record using
the same persistent/network-synchronized string component pattern as existing robot data.

`HardwareItems` provides host-side `createStack`, `createDemonstrationStack`, and `readInstance`
methods. The read method accepts a registry for future external models. The item is intentionally
**not** added to the creative tab and has no recipe: the existing creative-tab contract requires every
entry to have a survival recipe, and manufacturing is outside Stage 1. There is no rename UI,
manufacturing station, assembly system, or compatibility evaluator yet.

## Future-stage extension points

- **Stage 2:** consume physical, electrical, interface/protocol, compatibility, and firmware fields.
- **Stage 3:** use registry-backed model keys and instance factories for validated manufacturing.
- **Stage 4:** validate and register `CUSTOM`/`DATAPACK` definitions through the external channel.
- **Stages 5–7:** compose instance model references into platforms and peripherals without changing
  the model/instance split.
- **Stage 8:** map validated hardware limits to the existing canonical runtime profiles; no second
  runtime or language implementation is introduced.

## Validation and limitations

The focused hardware suite contains 11 tests covering registration, revisions, duplicate rejection,
typed validation, origin separation, independent instances/names/state, all performance codec
variants, persistence, unknown/obsolete references, taxonomy, and malformed/oversized input. The
complete JDK-only regression run passes **1,457/1,457 tests**. Standalone Gradle compilation and
standalone JAR execution pass.

The local NeoForge `test` task is blocked before Java compilation by `:createMinecraftArtifacts`
during Vineflower decompile (`NodeExecutionException: Node action for decompile failed`). This is an
external NeoForm infrastructure failure, not a passing NeoForge build; GitHub CI must provide the
NeoForge compilation and integration evidence.

Stage 1 does not provide a complete hardware catalog, datapack loader, player model editor, rename
UI, manufacturing recipes, compatibility solver, computer assembly, peripheral implementation,
device platform, or hardware-backed runtime limits.
