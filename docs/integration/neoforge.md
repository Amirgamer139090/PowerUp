# NeoForge integration

> **Status (M16/M20/M22):** implemented and verified by JUnit tests at the contract level. The computer block, coal generator, energy cable, battery, block entities, registration, energy handlers, storage backend, tick scheduler, and Blueprint editor payloads/screen compile against Minecraft Java Edition 1.21.11 / NeoForge 21.11.48. No Minecraft server launch or in-game/GameTest verification has been performed in this environment; see [Known limitations](#known-limitations-and-deferred-work).

## 1. Layer boundaries

Three layers are kept separate:

- **Layer A — platform-independent runtime.** `dev.powerup.language`, `dev.powerup.compiler`, `dev.powerup.runtime.*` (including the new `dev.powerup.runtime.computer` package) use only JDK APIs. They do not import Minecraft or NeoForge classes. `ComputerHardwareProfile`, `ComputerHardwareProfileCodec`, `ComputerProgramReference`, `ComputerRuntimeState`, `ComputerRuntimeResult`, and `ComputerRuntime` implement hardware profiles and computer session management without any platform dependency.
- **Layer B — NeoForge integration.** `dev.powerup.integration.neoforge` owns block/item/block-entity registration, block-entity persistence, the server tick hook, device registration, the energy capability, the computer host device adapter, and Blueprint editor sessions/payloads. `dev.powerup.integration.neoforge.client` owns only the client screen and client payload handler. All Minecraft/NeoForge imports are confined to these integration packages.
- **Layer C — in-game devices.** The `powerup:computer` block and its block entity are the first physical device. Guest programs never receive Java or Minecraft objects; every interaction passes through the M15 device API, capability checks, quotas, and `DeviceExecutionContext`.

## 2. Registration and the computer block

`ComputerBlocks` uses NeoForge `RegisterEvent` with `@EventBusSubscriber` to register:

- the `powerup:computer` block (`ComputerBlock`, a `BaseEntityBlock`),
- its block item,
- the computer `BlockEntityType`.

Assets and data included: blockstate, block/item models, English names, and a block loot table that drops the computer item.

`ComputerServerRuntime` registers the block entity's energy capability through `Capabilities.Energy.BLOCK` and subscribes to `ServerTickEvent.Post`, `ServerStoppingEvent`, and `ServerStoppedEvent`.

## 3. Device identity and lifecycle

- A computer receives a stable ID `computer-<UUID>` when the block entity is created. The ID is persisted in block-entity NBT (`PowerUpDeviceId`); coordinates are never used as identity.
- `onLoad` (server side) activates the runtime and registers the block entity in `ComputerServerRuntime`. Duplicate registration with the same device ID is rejected and the device is marked unavailable with diagnostic `DUPLICATE_DEVICE_ID`.
- `onChunkUnloaded` unregisters the computer and deactivates its runtime (`CHUNK_UNLOADED`). The block entity and its persisted state are retained; unloading is not destruction.
- `setRemoved` unregisters the computer and permanently removes its device (`REMOVED`). Stale adapters and execution contexts can no longer operate.
- Server stopping/stopped events unregister all computers of that server and stop running tasks. The per-server registry is then dropped, so unloaded worlds are not retained indefinitely.
- Capability caches are invalidated with the block entity's NeoForge `invalidateCapabilities()` on load, unload, removal, and shutdown so stale energy capabilities cannot be used.

## 4. Computer hardware model

`ComputerHardwareProfile` is a bounded, validated immutable record:

- `cpuInstructionBudget` — guest instruction budget mapped to `VmExecutionProfile` (not a claim of real hardware timing);
- `ramCapacityBytes` — mapped to the VM heap profile and device payload limits;
- `storageCapacityBytes` — mapped to `StorageProfile`, `DeviceResourceProfile`, and `DeviceQuota`;
- `maxActiveTasks` and `schedulerQuantumInstructions` / `maxInstructionsPerTick` — mapped to `SchedulerProfile`;
- `energyCapacity` and `maxEnergyTransfer` — bounded by `Integer.MAX_VALUE` and used by the energy handler;
- `supportedCapabilities` — a subset of `system`, `time`, `energy`, and `storage`.

Invalid or excessive values are rejected with `IllegalArgumentException`. `ComputerHardwareProfileCodec` provides bounded, versioned, CRC-checked serialization for NBT storage. Hardware profiles reuse the existing runtime resource and scheduler profiles; no second accounting system was introduced. M16 runs one installed PBC program and one scheduler task per computer with entrypoint `main`.

## 5. Program installation and execution

A program is installed as a validated `ComputerProgramReference` (program ID + entrypoint) plus a verified `PbcModule`. The module is stored through the existing `ProgramRepository` in the computer's storage backend. `ComputerRuntime` owns program installation, start/stop, per-tick execution, the per-task `DeviceExecutionContext`, the device registry, and checkpoint delegation.

World load restores the program reference and stored module but does **not** automatically resume tasks. Starting requires an installed program, an available device, and power. Checkpoint save/restore is explicit through `saveCheckpoint()` / `restoreCheckpoint()` and reuses the M14/M15 checkpoint contracts; a server restart never blindly resumes a partially executed task.

The M20 Blueprint Compile action uses the same installation path after the server runs the M19 graph compiler, existing AST compiler, and `PbcVerifier`. It installs a stopped program; saving a draft or compiling never auto-starts execution.

## 6. Server tick and scheduler integration

- Execution happens only in `ServerTickEvent.Post` on the server thread. There are no client-side executions, background threads, or executors.
- `ComputerTickSchedule` selects at most **four** computer scheduler cycles per server tick, round-robin by sorted device ID, so no single computer monopolizes the tick.
- Each selected computer performs exactly one `Scheduler.advanceCycle()` bounded by its own `SchedulerProfile` quantum and per-tick instruction budget. The integration never calls an unbounded VM execution method.
- Logical time advances through the existing scheduler contract; one scheduler cycle corresponds to one host tick for that computer. Minecraft wall-clock time is not used by the runtime.
- Failures are isolated per computer: a runtime exception during a computer's tick stops that computer and records `SERVER_FAILURE` without affecting others.
- No disk I/O occurs in the tick path. Storage is an in-memory backend persisted through block-entity NBT at normal chunk save time; checkpoint writes are explicit host actions, not tick work.

## 7. Energy model

- `ComputerEnergyHandler` extends NeoForge's `SimpleEnergyHandler` and is exposed through the transactional `Capabilities.Energy.BLOCK` capability (`Transaction.openRoot`), using checked capacity/transfer arithmetic. Negative energy and capacity overflow are impossible by construction.
- Energy persists across world saves in block-entity NBT and is validated on load (`0 <= energy <= capacity`); invalid values mark persistence invalid instead of being trusted.
- The energy capability is only exposed while the device is loaded and the hardware profile grants the `energy` capability.
- One energy unit is consumed per computer scheduler cycle. When energy reaches zero, the computer stops with diagnostic `INSUFFICIENT_ENERGY`; it does not continue executing without power. Energy is only extracted when a running computer is actually selected to tick, so save/load and chunk transitions do not duplicate consumption.
- `ComputerBlockEntity.insertEnergy` / `extractEnergy` enforce the hardware transfer limit and use checked arithmetic.

### M22 energy blocks

The following blocks were added in M22 and use the same NeoForge energy capability:

- **Coal Generator** (`powerup:coal_generator`): burns vanilla fuel items to produce energy at 8 energy/tick into a 1,000-energy internal buffer. Exposes energy output via `Capabilities.Energy.BLOCK`. Right-click with fuel to insert; right-click empty-handed for status.
- **Energy Cable** (`powerup:energy_cable`): 100 FE buffer with 10 FE per-operation transfer. On each server tick, performs at most one atomic pull and one atomic push, preventing source/destination backflow and relaying energy through cable chains.
- **Battery** (`powerup:battery`): 1,000 FE capacity with 100 FE per-operation input/output. Right-click for server-authoritative status. Exposes energy input and output via `Capabilities.Energy.BLOCK` and synchronizes stored energy to clients through block-entity update packets.

All three blocks persist their energy state through block-entity NBT and use the NeoForge `Transaction` API for atomic transfers. See [the energy system documentation](../energy-system.md) for full details.

## 8. Persistence and recovery

Block-entity NBT persists: stable device ID, hardware profile (base64 + CRC codec), device lifecycle state, energy, installed program reference, device-owned storage, and the Blueprint editor owner UUID. Blueprint graphs use separate bounded `BPG1` records in the existing computer storage backend under `data/blueprint/<graphId>`. It never serializes adapters, schedulers, VM sessions, editor sessions, or other live host objects.

`ComputerStorageBackend` implements the existing `StorageBackend` contract in memory with generations, per-record and whole-store CRCs, quotas, pagination, and bounded serialization (`PCDS`, version 1). It is serialized into NBT with a size budget; malformed, outdated, or corrupted data is rejected safely and marks the computer unavailable rather than trusting permissions or state. Program and checkpoint records reuse the M14 `ProgramRepository` / `CheckpointStore` formats; the storage format is not duplicated.

Recovery rules:

- Tasks are only restored through explicit checkpoint restore after M14/M15 validation of program ownership, device identity, capabilities, API version, compatibility, and quotas.
- If a task cannot be restored safely it stays stopped and a structured diagnostic is reported.
- No host filesystem is used by the integration; the JDK `FileStorageBackend` is not placed on the Minecraft tick path.

## 9. Interaction and client/server responsibilities

- Right-click a computer on the server to start it, or to stop it while running.
- Sneak-right-click reports state (device ID, runtime state, energy/capacity, hardware limits, installed program, and diagnostic) and opens the M20 Blueprint editor.
- The first player to open the editor becomes its persistent owner. The owner can edit, save, reset, and explicitly compile; other players receive read-only snapshots. Denied operations produce player feedback with the denial code.
- The editor uses bounded custom request/sync payloads, not a container menu. Every request is checked against the active server session, computer identity, position, distance, owner, and storage generation. The server independently validates and compiles graphs; no client-provided PBC, capability grants, or runtime references are accepted.
- See [the Blueprint editor guide](../blueprint-editor.md) for the screen, wire, persistence, and security contracts.

## 10. Security guarantees

- The runtime remains JDK-only; NeoForge types never cross into Layer A.
- Guest code receives only filtered safe values through capability-checked device contexts with per-task quotas.
- Energy, storage, and program operations enforce hardware and storage limits with checked arithmetic.
- Stale adapters/contexts are rejected after removal, unload, or shutdown; duplicate device IDs are rejected.
- Serialized state is bounded, CRC-checked, and revalidated; live host objects are never persisted or exposed.
- Blueprint request/sync payloads are size-bounded, server sessions are revision-checked, and graph compilation/persistence is server-authoritative.
- No guest import syntax, `LOAD_ATTR` binding, real network transport, host filesystem access, reflection, or arbitrary Java execution was added.

## 11. Testing

JUnit tests (no Minecraft launch required):

- `ComputerRuntimeTest` — hardware profile validation/conversions, codec round trips and corruption, program install/start/stop/tick, stale context rejection, and checkpoint delegation.
- `ComputerStorageBackendTest` — storage round trips, generations, quotas, corruption, and listing.
- `ComputerEnergyHandlerTest` — energy transactions, capacity limits, and zero-energy behavior.
- `ComputerTickScheduleTest` — per-tick bound and round-robin fairness.
- `BlueprintEditorTest`, `BlueprintEditorServiceTest`, and `BlueprintEditorProtocolTest` — editor snapshots, drafts, `BPG1` persistence, generations, corruption, server-side compilation/PBC verification, payload round trips, and bounds.

The test source set inherits the main output and NeoForge configurations so integration contracts can be tested without launching the game. No actual client/server UI or GameTest run has been performed.

## 12. Known limitations and deferred work

Implemented: computer block/item/block entity, persistent identity and state, hardware profiles, transactional energy, bounded round-robin server-tick scheduling, in-memory/NBT storage, explicit checkpoints, and server-authoritative start/stop/status interaction.

Deferred or unverified:

- No actual Minecraft server launch or GameTest was run; in-game behavior is unverified.
- Guest import syntax and VM `LOAD_ATTR` device binding are not implemented, so guest programs cannot yet call device operations.
- One program and one task per computer; no terminal or visual OS. The M20 Blueprint screen is implemented but has not been verified in a running game.
- Blueprint graphs use a 16,000-byte network/persistence payload limit and a persistent single-owner/read-only model; there is no owner-transfer UI or general ACL.
- Storage is in-memory plus NBT; there is no asynchronous or background disk persistence.
- No real network transport, robots, machines, sensors, or energy networks.
- Hardware profiles are guest execution budgets, not physical hardware simulation.

## 13. Adding future device types

1. Add a JDK-only contract in `dev.powerup.runtime.device` (or a new runtime subpackage) if the device needs new operations.
2. Implement the host adapter in `dev.powerup.integration.neoforge`, exposing only safe values through `DeviceExecutionContext`.
3. Register the block/block entity and capabilities in the integration package and connect lifecycle to `ComputerServerRuntime`-style registration.
4. Persist only stable IDs, validated state, and bounded data; never live adapters or tasks.
5. Add contract tests for lifecycle, limits, corruption, and stale-reference rejection.
