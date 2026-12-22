# NeoForge integration

> **Status (M16/M20/M22/M23/M24/M25/M26/M26.1/M27/M28/M29/M30/M31):** implemented and verified by JUnit tests at the contract level. The computer block, coal generator, energy cable, network cable, battery, renewable generators, transformer, programmable machines, robot assembly/deployment/programming blocks, block entities, registration, energy handlers, storage backend, tick scheduler, computer lifecycle/terminal, virtual filesystem/shell, native source editor, replaceable OS layer, built-in OS package distribution, wired networking, and Blueprint editor payloads/screens compile against Minecraft Java Edition 1.21.11 / NeoForge 21.11.48. No Minecraft server launch or in-game/GameTest verification has been performed in this environment; see [Known limitations](#known-limitations-and-deferred-work).

## 1. Layer boundaries

Three layers are kept separate:

- **Layer A — platform-independent runtime.** `dev.powerup.language`, `dev.powerup.compiler`, `dev.powerup.runtime.*` (including the `dev.powerup.runtime.computer`, `dev.powerup.runtime.network`, `dev.powerup.runtime.energy`, `dev.powerup.runtime.machine`, and `dev.powerup.runtime.robot` packages) use only JDK APIs. They do not import Minecraft or NeoForge classes. `ComputerHardwareProfile`, `ComputerHardwareProfileCodec`, `ComputerProgramReference`, `ComputerRuntimeState`, `ComputerRuntimeResult`, `ComputerRuntime`, `ComputerLifecycle`, `ComputerLifecycleState`, `ComputerOutputBuffer`, `dev.powerup.runtime.computer.os`, and the M28 energy model implement hardware profiles, computer session management, the public lifecycle, bounded terminal output, the replaceable OS layer, and deterministic energy calculations/planning without any platform dependency.
- **Layer B — NeoForge integration.** `dev.powerup.integration.neoforge` owns block/item/block-entity registration, block-entity persistence, the server tick hook, device registration, the energy capability and M28 renewable/transformer/M29 machine/M31 robot adapters, the computer host device adapter, wired cable registration/topology hooks, robot programming/deployment lifecycle hooks, and Blueprint editor sessions/payloads. `dev.powerup.integration.neoforge.client` owns only the client screen and client payload handler. All Minecraft/NeoForge imports are confined to these integration packages.
- **Layer C — in-game devices.** The `powerup:computer` block and its block entity are the first physical device. Guest programs never receive Java or Minecraft objects; every interaction passes through the M15 device API, capability checks, quotas, and `DeviceExecutionContext`.

## 2. Registration and the computer block

`ComputerBlocks` uses NeoForge `RegisterEvent` with `@EventBusSubscriber` to register:

- the `powerup:computer` block (`ComputerBlock`, a `BaseEntityBlock`),
- its block item,
- the computer `BlockEntityType`.

Assets and data included: blockstate, block/item models, English names, and a block loot table that drops the computer item.

`ComputerServerRuntime` registers the block entity's energy capability through `Capabilities.Energy.BLOCK` and subscribes to `ServerTickEvent.Post`, `ServerStoppingEvent`, and `ServerStoppedEvent`.

`NetworkBlocks` separately registers the `powerup:network_cable` block, block item, and block entity type with its blockstate, models, English names, and loot table. Network cables do not use the energy capability or energy cable registration.

`MachineBlocks` separately registers `powerup:programmable_processor`, `powerup:programmable_sorter`, and `powerup:programmable_fabricator` with block items, block entity types, blockstates, models, English names, and loot tables. `MachineCapabilities` exposes their bounded energy handlers through `Capabilities.Energy.BLOCK`; item automation is not currently exposed.

## 3. Device identity and lifecycle

- A computer receives a stable ID `computer-<UUID>` when the block entity is created. The ID is persisted in block-entity NBT (`PowerUpDeviceId`); coordinates are never used as identity.
- The public, server-authoritative lifecycle states are `OFF`, `BOOTING`, `READY`, `RUNNING`, `WAITING`, and `ERROR`. `ComputerLifecycle` is a JDK-only facade over the existing `ComputerRuntime`; the older low-level `ComputerRuntimeState` values remain for compatibility with existing runtime callers.
- `OFF` means unpowered or explicitly stopped. `READY` means loaded and powered but not executing. Run/Restart enters `BOOTING` for exactly one server tick; the next tick starts the installed program through the existing scheduler. Boot consumes no additional energy beyond normal execution cycles.
- `RUNNING` means a scheduler task is active. A task in a logical device wait maps to `WAITING` while its scheduler remains alive. Power loss cancels and releases the task and enters power-suspended `WAITING`; restoring power returns to `READY` and requires an explicit Run/Restart, never an unsafe frame resume. `ERROR` contains guest-safe diagnostics and also releases failed task resources.
- Invalid transitions are rejected without changing the graph or scheduler. Stopping releases scheduler/runtime resources. Runtime and host failures become `ERROR` rather than crashing Minecraft.
- `onLoad` activates the runtime and registers the block entity in `ComputerServerRuntime`. Duplicate registration with the same device ID is rejected and the device is marked unavailable with diagnostic `DUPLICATE_DEVICE_ID`.
- `onChunkUnloaded` records interrupted execution, unregisters the computer and its wired node, and deactivates its runtime (`CHUNK_UNLOADED`). The block entity and its persisted state are retained; unloading is not destruction. Network cable block entities likewise unregister on chunk unload.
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
- `supportedCapabilities` — a subset of `system`, `time`, `energy`, `machine`, `storage`, and `network`; profiles without `network` or `machine` remain default-deny for those domains.

Invalid or excessive values are rejected with `IllegalArgumentException`. `ComputerHardwareProfileCodec` provides bounded, versioned, CRC-checked serialization for NBT storage. Hardware profiles reuse the existing runtime resource and scheduler profiles; no second accounting system was introduced. The ordinary computer profile intentionally does not grant `ROBOT`; M31 robots use the separate `RuntimeHardwareProfile`/`RobotHardwareProfile` path so this existing computer contract is not weakened. M16 runs one installed PBC program and one scheduler task per computer with entrypoint `main`.

## 5. Program installation and execution

A program is installed as a validated `ComputerProgramReference` (program ID + entrypoint) plus a verified `PbcModule`. The module is stored through the existing `ProgramRepository` in the computer's storage backend. `ComputerRuntime` owns program installation, start/stop, per-tick execution, the per-task `DeviceExecutionContext`, the device registry, and checkpoint delegation.

Named functions use their declared entrypoint (normally `main`). Module-level PBC, including Blueprint output, uses the explicit `<module>` host entrypoint and the VM's existing function-0 execution path. `ComputerProgramReference.forModule` selects the correct form from the verified module; PBC v1.0 and the language specification are unchanged.

World load restores the program reference and stored module but does **not** automatically resume tasks. Starting requires an installed program, an available device, and power. Checkpoint save/restore is explicit through `saveCheckpoint()` / `restoreCheckpoint()` and reuses the M14/M15 checkpoint contracts; a server restart never blindly resumes a partially executed task.

The M20 Blueprint Compile action uses the same installation path after the server runs the M19 graph compiler, existing AST compiler, and `PbcVerifier`. It installs a stopped program; saving a draft or compiling never auto-starts execution. The M23 terminal lists compiled programs from the same repository, validates the selected program revision and editor ownership on the server, and runs the selected module through `ComputerRuntime` and the existing VM. Blueprint and directly compiled programs therefore share one execution path.

M31 robot assignment loads an existing compiled program from that same repository through the owner-checked adjacent-robot shell service. `RobotProgramController` wraps a separate existing `ComputerRuntime` for the robot, with robot hardware profiles and one active task; it does not create another VM or scheduler implementation. Assignment snapshots are verified/canonical PBC and are persisted with the robot, while source remains in the computer VFS. See [the robot programming contract](../runtime/robot-programming.md).

## 6. Server tick and scheduler integration

- Execution happens only in `ServerTickEvent.Post` on the server thread. There are no client-side executions, background threads, or executors.
- `ComputerTickSchedule` selects at most **four** computer scheduler cycles per server tick, round-robin by sorted device ID, so no single computer monopolizes the tick.
- Each selected computer performs exactly one `Scheduler.advanceCycle()` bounded by its own `SchedulerProfile` quantum and per-tick instruction budget. The integration never calls an unbounded VM execution method.
- Logical time advances through the existing scheduler contract; one scheduler cycle corresponds to one host tick for that computer. Minecraft wall-clock time is not used by the runtime.
- Device waits request the VM's existing yield at the next instruction boundary. The scheduler leaves the task in `WAITING` instead of requeueing it during the same cycle, including when a quantum is large enough to finish the remaining program.
- Failures are isolated per computer: a runtime exception during a computer's tick stops that computer and records `SERVER_FAILURE` without affecting others.
- No disk I/O occurs in the tick path. Storage is an in-memory backend persisted through block-entity NBT at normal chunk save time; checkpoint writes are explicit host actions, not tick work.
- M27 refreshes availability only for already-registered computers and advances wired packet TTLs. Cable topology is rebuilt on registration/removal/availability changes, not by a full-world scan each tick.
- M31 robot block tickers advance only their own bounded robot `ComputerRuntime` and behavior/movement controllers. Each robot has a processor-derived instruction budget and one active task; chunk unload/removal deactivates it. Actual block translation is not performed by the current NeoForge sink (see the robot programming contract).

## 7. Energy model

- `ComputerEnergyHandler` extends NeoForge's `SimpleEnergyHandler` and is exposed through the transactional `Capabilities.Energy.BLOCK` capability (`Transaction.openRoot`), using checked capacity/transfer arithmetic. Negative energy and capacity overflow are impossible by construction.
- Energy persists across world saves in block-entity NBT and is validated on load (`0 <= energy <= capacity`); invalid values mark persistence invalid instead of being trusted.
- The energy capability is only exposed while the device is loaded and the hardware profile grants the `energy` capability.
- One energy unit is consumed per active computer scheduler cycle. Boot and idle power-state transitions consume no energy. When energy reaches zero during execution, the computer suspends with diagnostic `INSUFFICIENT_ENERGY`, releases its scheduler, and does not continue executing without power. Energy is only extracted when a running computer is actually selected to tick, so save/load and chunk transitions do not duplicate consumption.
- `ComputerBlockEntity.insertEnergy` / `extractEnergy` enforce the hardware transfer limit and use checked arithmetic. A computer with insufficient power cannot start or continue a task; after power returns, the player must explicitly Run or Restart.

### M22/M28 energy blocks

The original blocks remain compatible and use the same NeoForge energy capability:

- **Coal Generator** (`powerup:coal_generator`): burns vanilla fuel items to produce energy at 8 FE/tick into a 1,000 FE internal buffer. Exposes energy output via `Capabilities.Energy.BLOCK`. Right-click with fuel to insert; right-click empty-handed for status.
- **Energy Cable** (`powerup:energy_cable`): 100 FE buffer with 10 FE per-operation transfer. Ordinary cables retain the M22 atomic pull/push behavior with round-robin sharing and same-tick backflow suppression.
- **Battery** (`powerup:battery`): 1,000 FE capacity with 100 FE per-operation input/output. Right-click for server-authoritative status. Exposes energy input and output via `Capabilities.Energy.BLOCK` and synchronizes stored energy to clients through block-entity update packets.

M28 adds:

- **Solar Panel** (`powerup:solar_panel`): 500 FE buffer, up to 4 FE/tick, with daylight, sky, and rain factors.
- **Wind Turbine** (`powerup:wind_turbine`): 750 FE buffer, up to 8 FE/tick, with bounded environmental wind, exposure, and deterministic gusts.
- **Hydroelectric Generator** (`powerup:hydroelectric_generator`): 1,000 FE buffer, up to 12 FE/tick, requiring adjacent loaded water and positive flow.
- **Transformer** (`powerup:transformer`): 200 FE buffer, 20 FE per operation, and planner tiers 1 and 2. It transfers 1 FE to 1 FE and does not convert units.

Renewable generators sample only loaded nearby positions and expose output-only capabilities. Transformer-connected sections use the bounded JDK `EnergyNetwork` planner, while actual moves still use NeoForge transactions. Cables, transformers, and renewable generators provide right-click local diagnostics for stored energy, rates, state, and overloads. See [the energy system documentation](../energy-system.md) for formulas, constants, planning bounds, and limitations.

All energy blocks persist their authoritative buffers through block-entity NBT. Renewable generators additionally persist a CRC-checked `RenewableState` record with stored energy, generation tick, and last generation; malformed state disables the capability safely.

## 8. Persistence and recovery

Block-entity NBT persists: stable device ID, hardware profile (base64 + CRC codec), device lifecycle state, energy, installed program reference, device-owned storage, and the Blueprint editor owner UUID. M28 renewable generators also persist their bounded CRC-checked renewable state; transient energy planner state is never serialized. Optional M23 keys `PowerUpLifecycleState` and `PowerUpExecutionInterrupted` record recovery metadata only; they never restore a live task. The optional M26 `PowerUpOsApplication` boolean distinguishes an OS application reference from a user `ProgramRepository` reference during reload; old saves default it to false. Blueprint graphs use separate bounded `BPG1` records in the existing computer storage backend under `data/blueprint/<graphId>`. M29 machine block entities persist bounded CRC-checked state in `PowerUpMachineState` with `PowerUpMachinePersistenceValid`; running operations recover as paused and never resume a live task automatically. It never serializes adapters, schedulers, VM sessions, editor sessions, terminal output buffers, wired packet queues, machine live objects, or other live host objects. Wired topology is reconstructed from loaded block entities; stable computer identity is the only network identity persisted. M31 robot block entities additionally persist bounded `PowerUpRobotProgram`, `PowerUpRobotProgramState`, and `PowerUpRobotOwner` records; robot items carry `powerup:robot_program` and `powerup:robot_owner`. Running/paused robot state restores as interrupted/stopped, never as a live VM session, and client update tags omit those program/owner payloads.

`ComputerStorageBackend` implements the existing `StorageBackend` contract in memory with generations, per-record and whole-store CRCs, quotas, pagination, and bounded serialization (`PCDS`, version 1). It is serialized into NBT with a size budget; malformed, outdated, or corrupted data is rejected safely and marks the computer unavailable rather than trusting permissions or state. Program and checkpoint records reuse the M14 `ProgramRepository` / `CheckpointStore` formats; the storage format is not duplicated. M24 `ComputerFileSystem` stores ordinary virtual records below `data/vfs/` and maps `/programs/*.pbc` to the same verified program records. M26 OS package slots and active metadata use the same VFS below `/system/os`, with atomic generation-checked replacement and no live OS or VM objects serialized; see [the virtual filesystem contract](../runtime/virtual-filesystem.md) and [the OS contract](../runtime/operating-system.md).

Recovery rules:

- Tasks are only restored through explicit checkpoint restore after M14/M15 validation of program ownership, device identity, capabilities, API version, compatibility, and quotas. A restore without power is suspended and cannot execute.
- World/chunk reload always restores the installed program and selected reference into `READY` or `OFF`; a previously active task produces `INTERRUPTED_EXECUTION` output and is not resumed automatically.
- If a task cannot be restored safely it stays stopped and a structured diagnostic is reported.
- Terminal output is an in-memory bounded buffer (64 entries, 512 characters per entry, 8,192 total characters); it is not persisted and is not allowed to grow without limit. Terminal sync sends at most the latest 32 lines, with bounded strings and program lists.
- No host filesystem is used by the integration; the JDK `FileStorageBackend` is not placed on the Minecraft tick path.

## 9. Interaction and client/server responsibilities

- Right-click a computer to open the M23 dark terminal. It shows identity, lifecycle state, energy/capacity, CPU/RAM/storage budgets, selected program, saved programs, output, and diagnostics. Run, Stop, Restart, Refresh, program selection, and Blueprint controls only send requests; the screen contains no authoritative execution logic.
- Sneak-right-click reports state and opens the M20 Blueprint editor. The terminal's Blueprint control uses the same editor path.
- The first player to open the terminal or editor becomes its persistent owner. The owner can select a saved program, edit, save, reset, and explicitly compile; other players receive read-only program-selection controls. Nearby players retain the existing Run/Stop/Restart interaction behavior.
- Terminal requests use bounded `computer_terminal_request` / `computer_terminal_sync` payloads. Every request is checked on the server for computer identity, loaded state, position, distance, action, program revision, and ownership where required. No client-provided PBC, capability grants, VM objects, or execution state is accepted.
- M24 shell commands use separate bounded `computer_shell_request` / `computer_shell_sync` payloads, leaving the M23 terminal wire formats unchanged. Shell requests additionally require an active terminal session and editor ownership; the server holds the working directory and validates every virtual path, quota, and mutation.
- M25 adds a source mode to the same terminal with `.pys` files under `/programs`, bounded editing/highlighting, staged diagnostics, revision-checked saves, and verified `.pbc` publication. Its separate `computer_source_request` / `computer_source_sync` payloads preserve the existing terminal and shell protocols. See [the source editor contract](../runtime/source-editor.md).
- M26 adds the JDK-only replaceable OS layer beside the existing lifecycle. Its boot/recovery states and OS package slots are persisted through the existing computer storage under `/system/os`; the server-side shell exposes `os info`, `os status`, `os inspect`, install/upgrade, recovery, reboot, shutdown, restart, and controlled launch commands. OS applications use the same `ComputerRuntime`, scheduler, VM, and capability checks. See [the OS contract](../runtime/operating-system.md).
- M26.1 adds the fixed built-in package `builtin:powerup-basic`, loaded only from the mod-JAR resource `/data/powerup/os/powerup-basic.pkg` with bounded reads and a pinned SHA-256. Use `os install builtin:powerup-basic` in the server-side shell; expected output is `installed=powerup-basic version=1.0.0`. The sample has no required device capabilities and its `main` returns `0` when launched with `os launch`. Unknown built-in IDs and arbitrary resource/host paths are rejected; path-based package commands remain unchanged.
- M27 adds the dedicated `powerup:network_cable` block and server-authoritative wired topology. The shell exposes `net status`, `net address`, `net scan`, and `net pending`; guest programs use `powerup.network.address`, `connected`, `scan`, `send`, `receive`, and `pending` through the existing capability-checked device bridge. See [the wired-network contract](../runtime/wired-network.md) for addresses, packet limits, and in-game test steps.
- M28 adds right-click energy diagnostics for cables, transformers, and renewable generators. These diagnostics are server-authoritative local status messages; they do not expose host objects or permit client-side energy changes.
- M29 adds adjacent programmable machines. Right-click with an item inserts into the input inventory; right-click empty-handed shows identity/state/energy/progress; sneak-right-click extracts bounded input/output stacks. Computers discover attached machines through six-direction adjacency, and guest programs use targeted `powerup.machine` operations or legacy single-machine delegation through the existing capability-checked VM bridge. Blueprint machine read and execution-flow nodes use the same API. See [the programmable-machine contract](../runtime/programmable-machines.md).
- M30 adds `powerup:robot_assembly_station` and the modular `powerup:robot` block/item. The station uses server-authoritative component insertion, validation messages, 20-tick/10 FE assembly, cancellation refunds, and single-claim completion. Robot snapshots are revalidated on item read and block-entity load; a world-scoped saved deployment index prevents duplicate identities across unloaded chunks and restarts. Energy capabilities are exposed only for valid loaded robots with an energy module. See [the robot construction contract](../runtime/robot-construction.md) for controls, registry IDs, limits, and live-test steps.
- M31 adds owner-checked adjacent-robot shell commands (`robot list assign start stop pause resume status`), persistent program assignment/control, the `powerup.robot` guest API, bounded movement/behavior controllers, and 11 Blueprint robot nodes. The current NeoForge movement sink is intentionally null: turns update logical pose, while forward/backward translation returns `WORLD_MOVEMENT_UNAVAILABLE` until an entity or atomic block-relocation integration is added. See [the robot programming contract](../runtime/robot-programming.md) for exact APIs, costs, persistence, and live-test steps.
- The terminal refreshes status every ten client ticks. Output contains lifecycle diagnostics, primitive return values, and bounded `print()` lines, including empty lines. The M24 command input, bounded history, scrollback, working directory, and storage usage are presentation only.
- The editor uses bounded custom request/sync payloads, not a container menu. Every editor request is checked against the active server session, computer identity, position, distance, owner, and storage generation. The server independently validates and compiles graphs; no client-provided PBC, capability grants, or runtime references are accepted.
- See [the Blueprint editor guide](../blueprint-editor.md) for the screen, wire, persistence, and security contracts.

## 10. Security guarantees

- The runtime remains JDK-only; NeoForge types never cross into Layer A.
- Guest code receives only filtered safe values through capability-checked device contexts with per-task quotas.
- Energy, storage, and program operations enforce hardware and storage limits with checked arithmetic.
- Stale adapters/contexts are rejected after removal, unload, or shutdown; duplicate device IDs are rejected.
- Serialized state is bounded, CRC-checked, and revalidated; live host objects are never persisted or exposed. Robot assignments additionally require canonical PBC, fingerprint, capability, and owner validation.
- Blueprint request/sync payloads are size-bounded, server sessions are revision-checked, and graph compilation/persistence is server-authoritative.
- No guest import syntax, host filesystem access, reflection, arbitrary Java execution, Internet access, sockets, DNS, HTTP, or wireless networking was added. Wired networking remains behind the existing `LOAD_ATTR`/capability bridge and server-authoritative topology.

## 11. Testing

JUnit tests (no Minecraft launch required):

- `ComputerRuntimeTest` — hardware profile validation/conversions, codec round trips and corruption, program install/start/stop/tick, stale context rejection, and checkpoint delegation.
- `ComputerLifecycleTest` — OFF/BOOTING/READY/RUNNING/WAITING/ERROR transitions, boot, power loss, restart, scheduler cleanup, bounded output, recovery, real device waits, and Blueprint-to-VM execution.
- `ComputerTerminalProtocolTest` — bounded legacy terminal and shell request/sync codec round trips and invalid payload rejection.
- `ComputerFileSystemTest` — virtual path normalization/traversal rejection, CRUD, copy/rename, quotas, isolation, PBC program records, and PCDS reload.
- `ComputerShellTest` — quoted paths, supported commands, malformed/chaining rejection, and output bounds.
- `SourceEditorDocumentTest`, `SourceHighlighterTest`, and `SourceCompilerTest` — Unicode editing/undo, lexer-backed highlighting, incomplete input, staged diagnostics, and verified compilation.
- `SourceProgramManagerTest`, `SourceRuntimeIntegrationTest`, and `SourceEditorProtocolTest` — source CRUD/persistence, stale revisions, failed-compile preservation, hardware limits, real-VM execution, and payload bounds.
- `OsPackageCodecTest` and `ComputerOperatingSystemTest` — OS package integrity, boot/recovery, atomic replacement and descriptor failure, quotas, isolation, persistence, shell commands, real VM launch, and existing source-program compatibility.
- `OsBuiltinPackageProviderTest` and the built-in workflow tests — fixed-resource lookup, deterministic regeneration, unknown-ID rejection, integrity/bounds failures, compatibility validation, path-based compatibility, built-in install/upgrade/isolation, and server-side shell launch.
- `WiredNetworkManagerTest` — cable topology, discovery, partitions/reconnection, typed packets, ordering, TTL, backpressure, validation, isolation, identity, capability denial, and restart behavior.
- `WiredNetworkRuntimeIntegrationTest` and `ComputerNetworkShellTest` — real compiler/scheduler/VM network calls, bidirectional computer messaging, all public network operations, capability denial, and bounded shell diagnostics.
- `ComputerStorageBackendTest` — storage round trips, generations, quotas, corruption, and listing.
- `ComputerEnergyHandlerTest` — energy transactions, capacity limits, and zero-energy behavior.
- `RenewableGeneratorTypeTest`, `EnergyNetworkTest`, `EnergyStoreAdvancedTest`, and `RenewableGeneratorStateCodecTest` — renewable formulas, conservation, bounded planning, transformer compatibility, overloads, and corruption handling.
- `AdvancedEnergyTransferTest`, `EnergyCableTransferTest`, and `RenewableGeneratorStateNbtTest` — M22 compatibility, shared distribution, transformer transfer, backflow expiration, and the NBT persistence representation.
- `ComputerTickScheduleTest` — per-tick bound and round-robin fairness.
- `BlueprintEditorTest`, `BlueprintEditorServiceTest`, and `BlueprintEditorProtocolTest` — editor snapshots, drafts, `BPG1` persistence, generations, corruption, server-side compilation/PBC verification, payload round trips, and bounds.
- `ProgrammableMachineTest`, `MachineStateCodecTest`, `MachineDeviceApiTest`, and `BlueprintMachineTest` — machine recipes/lifecycle, atomic inventories and energy, sorter backpressure, persistence recovery, targeted authorization, real-VM source calls, Blueprint lowering, and Blueprint execution through `ComputerRuntime`.
- `RobotCompatibilityValidatorTest`, `RobotAssemblyTest`, `RobotHardwareTest`, `RobotDeploymentRegistryTest`, and `RobotHardwareDeviceAdapterTest` — module compatibility, assembly recovery/refunds, snapshot corruption, persistent duplicate prevention, energy limits, durability, and controlled robot adapter behavior.
- `RobotProgramControllerTest`, `RobotMovementControllerTest`, `RobotBehaviorControllerTest`, `RobotProgramStateCodecTest`, `RobotDeviceApiTest`, `RobotShellTest`, and `BlueprintRobotTest` — verified assignment snapshots, real-VM robot execution, pause/resume and isolation, movement/collision/energy/cooldown fallback, bounded behavior, target/capability/ownership checks, state recovery, shell commands, and Blueprint lowering/execution.

The test source set inherits the main output and NeoForge configurations so integration contracts can be tested without launching the game. No actual client/server UI or GameTest run has been performed.

## 12. Known limitations and deferred work

Implemented: computer block/item/block entity, persistent identity and state, hardware profiles, transactional energy, M28 renewable generators/transformer/local diagnostics, bounded round-robin server-tick scheduling, in-memory/NBT storage, explicit checkpoints, the M23 lifecycle/terminal, saved-program selection, shared direct/Blueprint execution, server-authoritative run/stop/status interaction, the M24 isolated virtual filesystem/shell, the M25 native source editor, the M26 replaceable OS boot/package/install/recovery layer, the M27 wired cable/network API contract, the M29 programmable-machine framework/blocks/guest API/Blueprint integration, the M30 robot assembly/modular hardware/deployment contracts, and the M31 robot programming/controlled movement/behavior/Blueprint contracts.

Deferred or unverified:

- No actual Minecraft server launch or GameTest was run; in-game terminal/shell/source-editor/OS rendering, packet delivery, filesystem interaction, clipboard behavior, OS installation/recovery, wired cable placement/removal/chunk lifecycle, renewable generation, transformer transfer, energy diagnostics, computer interaction, robot assembly/deployment/pickup/programming, and robot chunk lifecycle are unverified.
- Existing guest device calls remain subject to the language/PBC contracts and capability checks; M23 does not add a new device API or weaken those checks.
- One selected program and one scheduler task per computer; M26 provides a minimal replaceable OS layer, not a complete desktop OS or graphical application manager. The M25 source editor requires saved source before compile/run and does not include drag selection or horizontal scrolling. Terminal output shows lifecycle diagnostics, primitive return values, and bounded `print()` output.
- Blueprint graphs use a 16,000-byte network/persistence payload limit and a persistent single-owner/read-only model; there is no owner-transfer UI or general ACL.
- Storage is in-memory plus NBT; there is no asynchronous or background disk persistence.
- Wired networking is implemented at the contract level but has no live Minecraft verification; Internet and wireless networking, advanced robot AI/navigation/sensing, and functional tools remain unimplemented. M31 provides bounded logical robot movement/behavior and program execution, but the NeoForge block has no translation sink, so forward/backward block movement returns `WORLD_MOVEMENT_UNAVAILABLE`; ordinary `ComputerHardwareProfile` instances still do not grant `ROBOT` (use the owner-checked shell or an explicitly robot-capable runtime profile for targeted guest calls). M29 machine item automation/hopper capabilities are not exposed yet, and machine placement, interaction, energy transfer, persistence recovery, and client synchronization require live verification. M28 energy distribution is local/adjacency-based rather than a global grid, and transformer tier 2 is reserved because current ordinary energy blocks use tier 1. The M26 `OS_NOT_READY` result before asynchronous boot completes is intentional and covered by a regression test; live OS launch still requires verification after `READY`.
- Hardware profiles are guest execution budgets, not physical hardware simulation.

## 13. Adding future device types

1. Add a JDK-only contract in `dev.powerup.runtime.device` (or a new runtime subpackage) if the device needs new operations.
2. Implement the host adapter in `dev.powerup.integration.neoforge`, exposing only safe values through `DeviceExecutionContext`.
3. Register the block/block entity and capabilities in the integration package and connect lifecycle to `ComputerServerRuntime`-style registration.
4. Persist only stable IDs, validated state, and bounded data; never live adapters or tasks.
5. Add contract tests for lifecycle, limits, corruption, and stale-reference rejection.
