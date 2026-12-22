# Gameplay guide

> **Status (M34):** every creative-tab device now has a survival crafting recipe with a matching recipe-unlock advancement, and the complete automation scenarios are verified on a real NeoForge server by the server integration test (`POWERUP_ROBOT_IT`). Device ticking is server-authoritative: every device block entity with server logic registers a block entity ticker (`ComputerBlock`, `RobotBlock`, `ProgrammableMachineBlock`, generators, cables, transformer, and assembly station). The complete in-game player workflow (terminal screens, assembly station GUI, machine configuration screens) still requires manual verification in a running client; see [Known limitations](#known-limitations).

## 1. First-time player progression

Every Power Up! device is craftable in survival. Recipe unlocks are granted through the standard recipe-book advancements (`data/powerup/advancement/recipes/`), so crafting a ingredient reveals its recipe.

### Stage 1 — Early energy

| Device | Recipe |
| --- | --- |
| Coal generator | coal + iron ingots (shaped) |
| Energy cable ×2 | copper ingot + iron ingot (shapeless) |
| Battery | copper ingots + redstone (shaped) |

Place a coal generator, connect it to a battery with energy cables, and charge the battery. Generators, cables, batteries, and transformers exchange energy through the existing FE capability and the Power Up! distribution rules (see [Energy system](energy-system.md)).

### Stage 2 — Computer and wired networking

| Device | Recipe |
| --- | --- |
| Computer | iron + copper + redstone (shaped) |
| Network cable ×2 | iron ingot + redstone (shapeless) |

Place a computer and right-click it to open the terminal. The computer boots its operating system, and you can write, save, and run Power Up! programs. Connect computers with network cables for wired messaging (`powerup.network`).

### Stage 3 — Programmable machines

| Device | Recipe |
| --- | --- |
| Programmable processor | redstone + gold ingot + diamond (shaped) |
| Programmable sorter | string + gold ingot + diamond (shaped) |
| Programmable fabricator | quartz + gold ingot + diamond (shaped) |

Machines run the same verified PBC programs as computers through the existing scheduler. The processor and fabricator execute machine recipes (for example `fabricate_torch`: 1 coal + 1 stick → 4 torches); the sorter routes input items to two output destinations by configurable rules.

### Stage 4 — Robots

| Device | Recipe |
| --- | --- |
| Robot assembly station | iron + copper + redstone (shaped) |
| Basic chassis | iron + copper (shaped) |
| Basic processor / battery / motor | redstone + copper + iron (shapeless tiers) |
| Generic tool module | iron + copper + redstone (shapeless) |

Build a robot at the assembly station: insert a chassis, a processor, a battery, and a motor, then start the assembly. The completed robot can be claimed and placed in the world. Robots are owned by the player who built them; only the owner can assign and control programs.

### Stage 5 — Sensors and wireless

| Device | Recipe |
| --- | --- |
| Basic sensor module | gold + redstone + copper (shapeless) |
| Basic wireless module | gold + copper + iron (shapeless) |
| Advanced chassis / processor / battery / motor / sensor / wireless / tool | diamond- and gold-based tiers (shapeless or shaped) |

Install sensor modules for world observation (`powerup.sensor`) and wireless modules for long-range messaging (`powerup.network` wireless transport). Advanced tiers double the sensor range and wireless range (32 → 128 blocks).

## 2. Device interaction

- **Computer** — right-click to open the terminal; the OS boots automatically when the computer has energy. Programs are stored in the computer's virtual filesystem and run through the server scheduler.
- **Programmable machines** — insert input items, configure the recipe or sorter routes, provide energy, and start processing. Sorter routes use `itemId=output-N` rules with `hold` as the default destination.
- **Robot assembly station** — insert chassis and modules, start assembly, and claim the finished robot.
- **Robot** — placed robots act on their assigned program. Movement is physical: robots relocate their block entity in the world, respect collision, and consume battery energy per action.

All state-changing operations are validated server-side; clients cannot bypass ownership or capability checks.

## 3. Automation examples

These examples mirror the scenarios verified by the server integration test.

### 3.1 Robot obstacle avoidance

A robot moves forward, waits for the movement to settle, and turns left when a solid block is detected ahead:

```python
def main():
    powerup.robot.move(0, 0, -1)
    powerup.time.wait(6)
    if powerup.sensor.blockSolid(0, 0, -1):
        powerup.robot.turnLeft()
    return 0
```

The robot needs a motor and a sensor module (basic or advanced).

### 3.2 Energy monitor computer

A computer watches its own battery and warns a wireless robot when charge is low:

```python
def main():
    if powerup.sensor.energyPercent() < 90:
        powerup.network.send("wireless:robot-123", "LOW_ENERGY")
    return 0
```

Replace `robot-123` with the robot's wireless address (shown by `powerup.network.wirelessScan()`). Both devices must be in the same dimension, on the same wireless channel, and within range.

### 3.3 Wireless robot control

A computer sends a movement command; the robot moves only when a message is waiting:

```python
def main():
    if powerup.network.pending() > 0:
        powerup.robot.move(0, 0, -1)
    return 0
```

The computer sends `powerup.network.send("wireless:robot-123", "GO")`. Robot movement directions follow the robot's current orientation: a delta must match the facing direction (forward) or its opposite (backward).

### 3.4 Automated sorting

A programmable sorter routes stone to its first output and dirt to its second output, holding everything else:

1. Configure route `minecraft:stone=output-0`.
2. Configure route `minecraft:dirt=output-1`.
3. Configure default destination `hold`.
4. Insert stone and dirt into the input and provide energy.

### 3.5 Energy-gated fabrication

A programmable fabricator checks energy before processing. With insufficient energy it pauses with the `INSUFFICIENT_ENERGY` diagnostic and produces nothing; after recharge it resumes and completes the recipe:

1. Configure recipe `fabricate_torch`.
2. Insert 1 coal and 1 stick.
3. Start with partial energy and observe the pause, then recharge and resume.

## 4. Known limitations

- **No dedicated GUIs yet**: the computer terminal and Blueprint editor exist at the contract/compilation level; programmable machines, the assembly station, and energy devices have no dedicated screen. Configuration currently happens through the device APIs and integration tests. Manual in-game UI verification is still required.
- **No GameTest framework**: world-dependent behavior is verified by the env-gated server integration harness (`POWERUP_ROBOT_IT`) on a real NeoForge server, not by in-game GameTests.
- **Programmable machines have no radios**: wireless communication is available on computers and robots; machines participate through wired networks only.
- **Robot movement is one horizontal block per action** and must follow or reverse the robot's current orientation; diagonal and vertical movement are rejected.
- **No cross-dimension wireless links** and no forced chunk loading: sensors and wireless discovery only observe loaded chunks.
- Visual presentation improvements (status indicators, connection feedback) are deferred; the Vanilla+ style is preserved as-is.
