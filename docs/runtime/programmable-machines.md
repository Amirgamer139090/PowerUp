# Programmable machines

> **Status (M29):** implemented at the platform-independent runtime and NeoForge integration-contract level. The machine model, persistence codec, capability-checked guest API, Blueprint lowering, block registration, resources, and JDK tests are implemented. No Minecraft server launch or live in-game verification has been performed in this environment.

## 1. Architecture and boundaries

M29 adds `dev.powerup.runtime.machine` for platform-independent machine logic and `dev.powerup.integration.neoforge` for block entities, registration, energy capabilities, interaction, and persistence. It reuses the existing Power Up! lexer, parser, AST compiler, PBC verifier, VM, scheduler, `ComputerRuntime`, device registry, capability profiles, and energy handlers. It does not add another VM, interpreter, compiler, scheduler, or host-access mechanism.

The main components are:

- `ProgrammableMachine` — authoritative lifecycle, inventories, recipes, energy use, processing, sorting, configuration, and recovery.
- `MachineInventory`, `MachineItem`, `MachineRecipe`, and `MachineRecipeRegistry` — bounded item and recipe models.
- `MachineEnergy` and `EnergyStoreMachineEnergy` — the existing FE-compatible energy-store abstraction.
- `MachineStateCodec` — bounded, versioned, CRC-checked persistence records.
- `ProgrammableMachineDeviceAdapter` — the `powerup.machine` and `powerup.energy` guest-facing adapter.
- `ProgrammableMachineBlockEntity` and `ProgrammableMachineBlock` — server ticking, player interaction, NeoForge energy capability, NBT persistence, and client synchronization.
- `MachineBlocks` and `MachineCapabilities` — registry and capability registration.

## 2. Blocks and registry IDs

| Machine | Registry ID | Behavior |
| --- | --- | --- |
| Programmable Processor | `powerup:programmable_processor` | Executes a selected input-to-output recipe. |
| Programmable Sorter | `powerup:programmable_sorter` | Routes input items to two output inventories or holds them. |
| Programmable Fabricator | `powerup:programmable_fabricator` | Executes the registered multi-material fabrication recipes. |

Each block has a block item, blockstate, block/item models, English language entries, and a loot table. The block entity has a stable `machine-<UUID>` identity persisted in its state record.

## 3. Lifecycle and processing

Machine states are `OFF`, `IDLE`, `RUNNING`, `PAUSED`, `STOPPED`, `FAILED`, and `REMOVED`.

For processing machines:

1. Starting validates the selected recipe, exact inputs, output space, and available energy.
2. Inputs are reserved atomically before processing starts.
3. Each processing step consumes the recipe's bounded energy cost. Speed is 1–4 steps per server tick.
4. Outputs are inserted only after all processing steps complete and output space is revalidated.
5. Insufficient energy or a full output pauses the operation while retaining reserved inputs and progress.
6. Stop/cancel refunds reserved inputs when space is available. Interrupted snapshots recover as `PAUSED`; they never resume a live VM task automatically.

For sorters, at most eight individual items are routed per server tick at one energy unit per item. `hold` leaves an item in the input inventory. Invalid destinations and full destinations apply backpressure without losing items. Routing and inventory transitions use rollback on unexpected partial failure.

## 4. Recipes and limits

The initial deterministic registry contains:

| Recipe | Inputs | Outputs | Duration | Energy/tick |
| --- | --- | --- | --- | --- |
| `stone_to_cobblestone` | `minecraft:stone` ×1 | `minecraft:cobblestone` ×1 | 4 ticks | 2 |
| `iron_to_nuggets` | `minecraft:iron_ingot` ×1 | `minecraft:iron_nugget` ×9 | 6 ticks | 3 |
| `fabricate_torch` | `minecraft:coal` ×1 + `minecraft:stick` ×1 | `minecraft:torch` ×4 | 5 ticks | 2 |

The default processing recipe is `stone_to_cobblestone`. Default inventories have eight slots and a maximum of 64 items per item type. Default energy storage is 10,000 FE with 1,000 FE maximum input and output per operation. Global bounds include 16 inventory slots, 1,000,000 items per entry, 64 recipes, eight recipe items, 100,000 processing ticks, 10,000 energy per tick, four processing steps per tick, 64 configuration entries, and a 16,384-byte persisted state record.

## 5. Guest API

All operations use `Capability.MACHINE`, API version `1.0`, and the existing `DeviceExecutionContext`/`DeviceVmBridge` path. Read operations cost 1 and are checkpointable; mutating operations cost 2 and are not checkpointable.

Targeted operations take a leading machine ID string:

```text
identity(machineId) -> DICT
inputs(machineId) -> DICT
outputs(machineId) -> DICT
energy(machineId) -> LIST
stateFor(machineId) -> STRING
startFor(machineId) -> STRING
stopFor(machineId) -> STRING
progressFor(machineId) -> INT
configureFor(machineId, key, value) -> BOOL
```

Legacy no-argument operations remain available for compatibility:

```text
state() -> STRING
start() -> STRING
stop() -> STRING
progress() -> INT
configure(key, value) -> BOOL
```

A computer discovers attached machines only through its six adjacent block positions. Legacy calls delegate only when exactly one machine is attached; zero or multiple attached machines produce `MACHINE_NOT_ATTACHED`. Targeted calls require the target to be assigned to the calling computer, the calling device and target to be available, and both sides to satisfy the machine capability checks. The computer adapter cannot be used as a targeted machine endpoint.

Configuration keys are `recipe` and `speed` for processing machines, and `default`, `route` (`itemId=destination`), `clear` (`itemId`), and `hold` behavior for sorters. The host capability system remains authoritative; package or guest-provided permissions are never trusted.

## 6. Blueprint integration

Blueprint data nodes expose `identity`, `inputs`, `outputs`, `energy`, `state`, and `progress` through the same targeted API. `start`, `stop`, and `configure` are execution-flow nodes with data inputs and an execution output. They lower to actual `Ast.ExpressionStatement` device calls, so side effects cannot be eliminated as unused pure data expressions. Blueprint and source programs therefore execute the same machine adapter and VM path.

Device definitions keep module/function metadata in the node metadata field and preserve declared input-pin order for positional arguments.

## 7. Persistence and recovery

`MachineStateCodec` uses magic `0x504D3147`, format version 1, bounded UTF-8 strings, collection limits, and a CRC32 footer. The block entity stores the Base64 record in `PowerUpMachineState` and a validity flag in `PowerUpMachinePersistenceValid`. Running snapshots are saved as paused operations. Corrupt, trailing, duplicate, oversized, incompatible, or invalid state is rejected instead of being trusted.

The block entity persists identity, energy, inventories, configuration, progress, and operational state. It does not persist adapters, schedulers, VM sessions, or live Java objects. Client synchronization occurs at a bounded 20-tick interval. Removal drops bounded inventory contents; sneak-use extracts bounded input/output stacks. No item automation capability is exposed yet, so hoppers do not insert or extract machine inventories.

## 8. Security boundaries

- No host filesystem, process, arbitrary network, reflection, Java object, or unrestricted Minecraft access is exposed.
- No second runtime or interpreter is introduced.
- Operations are server-authoritative and checked against hardware/program grants, target assignment, device state, API version, quotas, and adapter capabilities.
- Inventory, recipe, configuration, energy, processing, and persistence operations are bounded.
- Existing `.pys`, `.pbc`, Blueprint, OS, energy, and wired-network behavior remains on the existing runtime paths.

## 9. Tests and verification

JDK tests cover processor/fabricator recipes, reservation and refund, energy pauses, output-full behavior, sorter routing and backpressure, inventory limits, codec corruption and bounds, snapshot recovery, independent and concurrent machines, targeted authorization, real-VM source calls, Blueprint lowering, and Blueprint execution through `ComputerRuntime`.

The complete Gradle suite and clean build must be run for the final M29 verification. Live Minecraft placement, right-click interaction, energy cables, chunk unload, and client synchronization still require in-game testing.

## 10. In-game test procedure

1. Place a computer and a programmable processor adjacent to one another.
2. Right-click the processor with stone to insert it; right-click empty-handed for status.
3. Open the computer terminal and run a source program using `powerup.machine.startFor("<machine-id>")` and `powerup.machine.stateFor("<machine-id>")`, or use the Blueprint machine nodes.
4. Supply energy through the existing energy cable/network and observe processing progress and output.
5. Sneak-right-click the machine to retrieve bounded input/output stacks. Break it to verify contents drop.
6. Repeat with a sorter and fabricator, then test chunk unload/reload and save/reload recovery.

The exact machine ID is shown by the machine status message and `powerup.machine.identity(machineId)` requires the ID string; use the ID displayed by the block entity status until a discovery/API improvement is added.
