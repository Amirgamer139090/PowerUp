# Ultimate Computer System — Stage 3: Standard Manufacturing System

## Scope

Stage 3 turns an already registered hardware model into a unique, persistent hardware component
instance through a validated manufacturing job. It reuses the Stage 1 model registry, instance
identity, manufacturing metadata, condition state, item, and data component. It also reuses the
Stage 2 compatibility types; it does not create another hardware registry, compatibility engine,
item identity system, persistence format, VM, or language runtime.

This stage does **not** implement custom engineering, player-authored models, free-form specification
editing, computer assembly, compatibility UI, factory automation/logistics, peripherals, laptop or
server platforms, blueprint integration, or hardware-backed runtime enforcement. Stage 4 has not
started.

## Concepts remain separate

| Concept | Responsibility |
| --- | --- |
| `HardwareModel` | Immutable technical design and specifications. |
| `HardwareModelKey` | Exact model identifier and revision. |
| `HardwareComponentInstance` | One manufactured object with UUID, name, owner, provenance, and condition. |
| `ManufacturingDefinition` | Immutable recipe/plan: target model, inputs, station capability, technology, duration, and output-name policy. |
| `ManufacturingCatalog` | Deterministic definition registration and lookup, separate from the model registry. |
| `ManufacturingJob` | One execution with identity, ownership, resource snapshot, progress, lifecycle, diagnostics, and optional output. |
| `ManufacturingStation` | Capability/capacity/energy provider and lifecycle callbacks. |

A definition never contains a player's custom name. A job never mutates its definition or model.
Two jobs for one model receive different instance UUIDs and may receive different names while all
technical specifications remain identical.

## Catalog and built-in examples

`ManufacturingCatalog` validates the target model at registration, rejects duplicate definition keys,
and bounds definitions and revisions. `BUILT_IN`, `DATAPACK`, and `EXTERNAL` origins are distinct;
built-ins must use `registerBuiltIn`, while other origins use `registerExternal`. Unknown, obsolete,
and unsupported model references are rejected instead of producing hardware.

The initial built-in catalog intentionally contains two illustrative definitions, not a product
catalog:

- `PU-MFG-CPU-08C-35` revision 1 → `PU-CPU-08C-35` revision 1; 4 iron ingots, 2 redstone, 2 gold
  ingots, 500 RF, `precision_assembly`, technology 1, 200 ticks.
- `PU-MFG-DDR5-16GB-5600` revision 1 → `PU-DDR5-16GB-5600` revision 1; 2 iron ingots, 4 redstone,
  4 gold ingots, 200 RF, `precision_assembly`, technology 1, 120 ticks.

These cover processing and memory categories. Additional categories use the same typed definition
API and an appropriate registered model; they do not require new Java model classes. No external
datapack loader is included in Stage 3.

## Jobs and lifecycle

`ManufacturingService` provides host-neutral operations for submission, start, progress, completion,
cancellation, failure, output claiming, restore, and explicit interrupted-resource reconciliation.
The normal lifecycle is:

```text
QUEUED → RUNNING → COMPLETED
   │          │
   └── CANCELLED / FAILED
```

A caller-supplied job UUID makes submission idempotent. Reusing that UUID for the same request
returns the existing job; reusing it for a conflicting request is rejected. Completion is idempotent,
and a completed job retains its exact output instance. The service-level output claim is idempotent;
the NeoForge host additionally returns an item stack only on the first host claim.

All definition, model, station, capability, technology, energy-unit, name, capacity, and resource
checks happen before reservation. Active jobs hold a reservation. Completion commits it; cancellation
and failure roll it back. Failed and cancelled jobs have no output. Resource quantities and energy
amounts use bounded integer arithmetic, not floating-point accounting. RF, EU, and JOULE are distinct
units; no implicit conversion is performed.

`ManufacturingResourceProvider` lets a host supply the transaction appropriate to the owner and
station without putting Minecraft inventory types in the core. The default provider uses the
station's `ManufacturingResourceTransaction`.

## Naming and provenance

Names belong to instances, never models. `ManufacturingNaming` rejects malformed surrogate input,
applies NFC normalization, and then applies the Stage 1 rules: 1–64 Unicode code points, at most 256
UTF-8 bytes, no blank names, control characters, or leading/trailing whitespace. Duplicate names are
allowed and are never identity keys. `DEFAULT_NAME`, `OPTIONAL_CUSTOM_NAME`, and `REQUIRED_CUSTOM_NAME`
output policies are enforced before resources are reserved.

Manufactured instances retain the exact model key and receive:

- a fresh instance UUID;
- the validated instance name;
- optional owner UUID;
- manufacturer and a bounded SHA-256-based manufacturing batch ID derived from definition,
  revision, and job ID;
- optional manufactured-by UUID; and
- the model's initial condition limit.

## Stations and host transactions

A station declares a stable ID, capabilities, technology level, concurrent-job capacity, supported
energy units, and a resource transaction. The registry rejects duplicate IDs and invalid station
metadata. Unsupported capabilities, insufficient technology, unsupported energy units, unavailable
stations, and full stations produce stable service errors. Station callbacks are notifications;
callback failures become bounded diagnostics rather than corrupting a committed transaction.

`ManufacturingResourceLedger` implements prechecked reservation, commit, rollback, refund, snapshots,
and restore. Refunds are bounds-checked before any balance is changed. Zero-valued energy units are
retained in snapshots so “supported but empty” remains different from “unsupported.”

The NeoForge adapter supplies `PlayerInventoryResourceTransaction` for owned jobs. It prechecks all
materials and energy, consumes exact unmodified vanilla item stacks, and compensates materials and
energy on failure or cancellation. Componentized item stacks are deliberately not accepted as
materials, avoiding silent loss of names, enchantments, or other metadata during a plain-item refund.
Ownerless host jobs use the station ledger. Energy is an abstract station resource in this stage,
not a new power-generation or rail simulation.

## Persistence and recovery

`ManufacturingJobCodec` and `ManufacturingResourceLedgerCodec` provide version-1, CRC-checked binary
and Base64 records with strict UTF-8, bounded strings/collections, trailing-data checks, and defensive
length/count validation. A job's output is embedded using the existing Stage 1
`HardwareComponentInstanceCodec`; the Stage 1 instance format is not changed. Saved data stores a
bounded resource record and bounded job records, never live player, world, inventory, station, or
reservation objects.

On reload:

- completed jobs restore their exact output and claimed state without creating another instance;
- terminal failed/cancelled jobs restore without output;
- active jobs become `FAILED` with `RECOVERY_REQUIRED` and an `INTERRUPTED_JOB_RECOVERY_REQUIRED`
  diagnostic—never silently resumed with a stale live reservation; and
- duplicate job IDs or duplicate output instance IDs are rejected.

The host must explicitly reconcile an interrupted job's resources with
`reconcileInterrupted`, either through the configured provider or an explicitly supplied transaction.
Reconciliation is one-time and refunds the recorded request. If the owner is offline, the NeoForge
provider rejects reconciliation until the owner is available; the core API also accepts an explicit
host transaction. Invalid persisted data invalidates the manufacturing runtime and refuses further
operations rather than overwriting it with empty state.

## NeoForge server API

`ManufacturingServerRuntime` is a per-server, server-authoritative adapter. It uses
`server.getTickCount()` for job time, starts queued jobs and advances active jobs on server ticks, and
persists through `ManufacturingSavedData`.

Important entry points include:

- `submit(...)` / `submit(ServerPlayer, ...)` for definition selection and job submission;
- `start`, `advance`, `cancel`, `fail`, `job`, and `jobs` for lifecycle control;
- `claimOutput` for a one-time `ItemStack` claim;
- `giveOutput` for owner-checked delivery to a player inventory;
- `manufactureNow` for a minimal immediate server-side demonstration; and
- `reconcileInterrupted` for explicit recovery after reload.

The player overload derives ownership from the `ServerPlayer`; it does not trust a client-supplied
owner. `giveOutput` rejects delivery to a different owner. Output stacks reuse
`powerup:hardware_component` and `powerup:hardware_component_instance`, and display the instance custom
name plus model ID/revision. There is no manufacturing GUI or station block in Stage 3; a future UI
must call this server API rather than trusting client resource or completion claims.

## Bounds and validation

The manufacturing limits include 128 definitions, 32 revisions per definition, 64 stations, 1,024
jobs, 16 materials per request, 16 diagnostics per job, 64 resource snapshot entries, bounded durations
and tick advances, bounded absolute tick values, 8,192-byte binary records, and 11,000 Base64 characters. Job listing is deterministic
by creation tick and job UUID. No background threads or unbounded caches are introduced.

Focused tests cover catalog and model resolution, duplicate rejection, typed resource validation,
atomic reservation/refund, naming and Unicode, lifecycle and idempotency, unique instances, immutable
model specifications, ownership/provenance, station rejection, output policies, codecs and malformed
input, restore/recovery, provider routing, deterministic repetition, and Stage 1 instance-codec
compatibility. Existing Stage 1 and Stage 2 suites remain part of the regression run.

## Known limitations and future extension points

- The built-in catalog is illustrative and currently has CPU and RAM definitions only.
- There is no manufacturing GUI, station block, recipe-book integration, or automatic player-output
  routing beyond the server API.
- External definitions can be registered programmatically, but datapack/external loading is deferred.
- Active-job recovery requires explicit host reconciliation; automatic durable resumption is not
  claimed.
- Host crash atomicity between a persisted output claim and physical item delivery is not a distributed
  transaction. The host persists the claim before returning/delivering the stack to avoid duplicate
  outputs; an interrupted delivery may require owner-assisted recovery rather than automatic retry.
- Player inventory materials are limited to unmodified vanilla item stacks; componentized stacks are
  rejected safely.
- Stage 4 can add validated custom-model registration; Stages 5–7 can compose manufactured instances;
  Stage 8 can connect hardware limits to the existing runtime. None of those stages is implemented here.
