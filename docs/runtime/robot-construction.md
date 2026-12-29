# Robot construction and modular hardware

> **Status (M30/M31):** the M30 construction/deployment contracts and the M31 programming layer are implemented at the JDK-only contract and NeoForge compilation level. M31 reuses the existing Power Up! runtime; no second runtime or wireless networking is included. Actual block translation and live Minecraft assembly, placement, pickup, programming, chunk lifecycle, and energy transfer still require in-game verification. See [Robot programming and deterministic behavior](robot-programming.md).

## Architecture

M30 adds a platform-independent `dev.powerup.runtime.robot` model and a NeoForge block/item adapter. The world representation is a `powerup:robot` block with a `powerup:robot` item; it is not an entity. M31 adds bounded program execution and logical movement/behavior controllers, but actual block translation remains deferred as documented in [Robot programming and deterministic behavior](robot-programming.md).

- `RobotModuleRegistry` contains data-driven chassis and module definitions.
- `RobotCompatibilityValidator` is the single compatibility decision point for slots, tiers, duplicates, missing parts, weight, tool slots, and energy capacity.
- `RobotAssembly` owns the bounded assembly state machine and reserves components until completion, cancellation, or refund.
- `RobotHardware` and `RobotHardwareSnapshot` own stable identity, installed modules, energy, durability, and hardware version.
- `RobotHardwareSnapshotCodec` and `RobotAssemblySnapshotCodec` provide bounded, versioned, CRC-checked persistence without live Java or Minecraft objects.
- `RobotDeploymentRegistry` prevents duplicate identities and tracks reserved, loaded, and unloaded deployments.
- `RobotHardwareDeviceAdapter` is the controlled device interface. It exposes identity, hardware, energy, durability, availability, program control, and bounded movement/behavior operations through existing safe device values; item insertion and unrestricted world access remain unsupported.

The implementation reuses `MachineEnergy`, `EnergyStore`, NeoForge `SimpleEnergyHandler`, and the existing capability/event patterns. It does not add another VM, compiler, scheduler, inventory system, or energy system.

## Registry IDs

Blocks and block items:

- `powerup:robot_assembly_station`
- `powerup:robot` (block and robot item)

Component items:

- `powerup:basic_chassis`, `powerup:advanced_chassis`
- `powerup:basic_processor`, `powerup:advanced_processor`
- `powerup:basic_battery`, `powerup:advanced_battery`
- `powerup:basic_motor`, `powerup:advanced_motor`
- `powerup:generic_tool_module`, `powerup:advanced_tool_module`

The robot hardware data component is `powerup:robot_hardware`. It contains a bounded Base64 hardware snapshot and is validated again on reading; arbitrary component data is not trusted.

## Modules and compatibility

| Definition | Tier | Weight | Slots/capability | Energy or execution |
| --- | ---: | ---: | --- | --- |
| `basic_chassis` | 1 | 4 | 4 module slots, 0 tool slots | 20 weight, 100 durability, 5,000 FE max |
| `advanced_chassis` | 2 | 8 | 6 module slots, 2 tool slots | 40 weight, 250 durability, 20,000 FE max |
| `basic_processor` | 1 | 2 | processor, `ROBOT` | 1,000 execution limit |
| `advanced_processor` | 2 | 4 | processor, `ROBOT` | 4,000 execution limit |
| `basic_battery` | 1 | 3 | energy, `ENERGY` | 2,000 FE, 500 FE/t input/output |
| `advanced_battery` | 2 | 6 | energy, `ENERGY` | 10,000 FE, 2,000 FE/t input/output |
| `basic_motor` | 1 | 2 | movement definition | M31 bounded logical movement; block translation deferred |
| `advanced_motor` | 2 | 4 | movement definition | M31 bounded logical movement; block translation deferred |
| `generic_tool_module` | 1 | 1 | tool attachment definition | no functional tool |
| `advanced_tool_module` | 2 | 2 | tool attachment definition | no functional tool |

A complete robot requires one chassis, one processor, one energy module, and one motor. Duplicate categories, unknown modules, incompatible tiers, excess slots/weight/capacity, and invalid tool counts are rejected before components are consumed. Basic chassis accepts tier-1 hardware; advanced chassis accepts tier-1 or tier-2 hardware within its limits.

## Assembly workflow

The assembly station is server-authoritative and uses chat/status messages rather than a graphical container screen:

1. Right-click with a chassis or component item to insert one item. The station reports validation errors and does not consume an invalid component.
2. Right-click with an empty hand to start assembly. A complete configuration requires the station to contain at least 10 FE; assembly consumes 10 FE per tick for 20 ticks.
3. Right-click with an empty hand while `PAUSED` resumes with the same robot identity. If energy is insufficient, progress is preserved.
4. Sneak-right-click with an empty hand cancels and returns all reserved components.
5. Sneak-right-click with a component item removes that installed component and returns it.
6. When `COMPLETE`, right-click with an empty hand claims the robot item once. The station then returns to `EMPTY`.
7. Right-click with an empty hand at other times reports state, progress, energy, components, and diagnostic information.

The station has a 10,000 FE buffer and 1,000 FE maximum input/output. It must be charged through the existing FE capability before assembly. Breaking the station returns its reserved components; cancellation and completion claiming are single-transition operations to prevent duplication.

## Deployment, persistence, and recovery

- Robot identity is generated by the server as `robot-<UUID>` and persisted in the hardware snapshot.
- The robot item carries the versioned hardware snapshot. Placement reserves the identity before placing the block, restores the block entity afterward, and rolls back on failure.
- A deployed robot exposes its FE capability only while loaded, valid, operational, and equipped with an energy module. Invalid snapshots do not expose capabilities.
- Empty-hand interaction picks up a loaded robot with its identity, modules, energy, and durability intact. Breaking a robot drops its robot item through the same guarded path.
- `RobotDeploymentSavedData` stores the persistent deployment index in the overworld data storage. Unloaded robots remain represented as unloaded, so a duplicate item cannot be deployed while the original chunk is unloaded or after a restart. Corrupt indexes fail closed for new deployments.
- Hardware and assembly snapshots have magic/version fields, bounded strings and records, CRC32 integrity checks, and revalidation against the module registry. `ASSEMBLING` restores as `PAUSED`; no live VM, adapter, block entity, or Minecraft object is serialized.
- Chunk unload and server shutdown remove loaded availability without deleting the persistent identity. Transient reservations and transient runtime state are not persisted.

## Security and compatibility

No host filesystem, process, network, reflection, or arbitrary Java access is exposed. Robot capabilities come only from installed module definitions; the host capability system remains authoritative. Existing computers, `.pys` source programs, `.pbc` artifacts, Blueprints, OS packages, wired networking, M22/M28 energy blocks, and M29 machines continue to use their existing implementations. M31 registers bounded logical movement and program/behavior control; functional tools and actual block translation remain deferred.

## In-game verification procedure

1. Place `powerup:robot_assembly_station` and charge it with the existing energy cable/battery system.
2. Insert `basic_chassis`, `basic_processor`, `basic_battery`, and `basic_motor` by right-clicking with each item.
3. Right-click empty-handed to start; wait 20 ticks with at least 10 FE available.
4. Right-click empty-handed to claim `powerup:robot`; place it and verify its identity/energy status.
5. Pick it up empty-handed, place it again, and verify that identity and hardware are preserved and duplicate placement is rejected.
6. Test cancellation, invalid tier combinations, chunk unload/reload, and save/restart. These live interactions have not been verified in this environment.
