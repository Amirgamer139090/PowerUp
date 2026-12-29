# Sensor and automation programming

> **Status (M32):** implemented at the JDK-only runtime contract, the NeoForge platform boundary, and the live server level. Sensors use the existing Power Up! compiler, PBC codec/verifier, `ComputerRuntime`, scheduler, Stack VM, capability bridge, device API registry, and Blueprint pipeline. No second interpreter, VM, compiler, scheduler, or automation runtime is introduced. World observation is server-authoritative through the `SensorWorld` platform boundary (`LevelSensorWorld` on NeoForge); the runtime core never references Minecraft classes. Sensor behavior is verified by unit tests and by the server integration test (`POWERUP_ROBOT_IT`) on a real NeoForge server, including spawned entities and a compiled program that turns based on a live block reading. The complete in-game player workflow still requires manual verification.

## 1. Architecture

The sensor subsystem has three layers:

1. **Runtime core** (`dev.powerup.runtime.sensor`) — platform-independent, JDK-only. `SensorWorld` is the world-observation boundary; `SensorSupport` centralizes argument validation, range limits, loaded-chunk checks, change detection, and result shaping; `SensorDeviceSupport` implements the `powerup.sensor` device operations shared by every device adapter.
2. **Device adapters** — `RobotHardwareDeviceAdapter` (robot pose and hardware), `ProgrammableMachineDeviceAdapter` (machine position and energy), and `ComputerDeviceAdapter` (computer position and energy) implement `SensorDeviceAdapter` and delegate to `SensorDeviceSupport`.
3. **NeoForge boundary** (`dev.powerup.integration.neoforge.LevelSensorWorld`) — resolves the server level from the source block entity at call time, reads real blocks, entities, robots, machines, biomes, time, and weather. It never force-loads chunks and returns only bounded primitive readings.

All sensor operations are self-targeted: a program running on a device can only observe from that device's own position. There are no remote/targeted sensor variants, so one device cannot spy on another device's surroundings.

## 2. Sensor hardware

| Module | Tier | Capability | Notes |
| --- | --- | --- | --- |
| `basic_sensor_module` | 1 | `sensor` | Basic ranges (see limits). Requires a chassis with tool slots. |
| `advanced_sensor_module` | 2 | `sensor` | Advanced ranges and environment readings. |

Sensor modules are `TOOL`-category modules installed at the robot assembly station. The `basic_chassis` has no tool slots, so sensor-equipped robots require the `advanced_chassis` (two tool slots). Both sensor items appear in the Power Up! creative tab and persist through hardware snapshots, pickup, and redeployment like every other module. Robots derive their sensor tier from the highest-tier installed sensor module; a robot without a sensor module reports `SENSOR_UNAVAILABLE`. Computers and programmable machines have a fixed tier-2 sensor profile.

## 3. Guest API

All calls use the existing device execution context, argument, payload, quota, API-version, state, and `Capability.SENSOR` checks. Guest values are safe runtime values, never Java or Minecraft objects. Errors use stable codes such as `SENSOR_UNAVAILABLE`, `SENSOR_RANGE_LIMIT`, `SENSOR_RADIUS_LIMIT`, `SENSOR_POSITION_INVALID`, `SENSOR_CHUNK_UNLOADED`, and `SENSOR_TIER_REQUIRED`.

### Structured readings

| Operation | Result |
| --- | --- |
| `powerup.sensor.read()` | Dictionary snapshot: `available`, `position`, primary `block`, optional `energy`, and `environment` at tier 2. |
| `powerup.sensor.available()` | Boolean: whether the device position chunk is loaded and observable. |
| `powerup.sensor.block(dx, dy, dz)` | Dictionary: `id`, `solid`, `replaceable`, `occupied`, and the relative offset. |
| `powerup.sensor.scan(radius)` | List of block dictionaries with a `changed` flag against the previous scan snapshot. |
| `powerup.sensor.entities(radius)` | List of dictionaries: `category` (`player`, `animal`, `monster`, `robot`, `machine`, `other`), relative offset, and `distance`. |
| `powerup.sensor.distance(dx, dy, dz)` | Integer Chebyshev distance to a relative offset. |
| `powerup.sensor.energy()` | Dictionary: `stored`, `capacity`, `percent`, and `low`. |
| `powerup.sensor.environment()` | Dictionary: `biome`, `biomeTemperature`, `dayTime`, `day`, `raining`, `thundering`, `skyVisible`. |
| `powerup.sensor.robotState()` | Robot dictionary: `operational`, `direction`, `position`, `capabilities`, `energy`, `durability`, `movementAvailable`, `obstacleAhead`, `program`, `programState`, `behaviorRunning`. |

### Scalar readings

The language subset does not yet support dictionary subscription or attribute access on values, so structured results cannot be inspected field-by-field inside guest programs. The scalar operations expose the automation-critical readings directly:

| Operation | Result |
| --- | --- |
| `powerup.sensor.blockId(dx, dy, dz)` | Block identifier string, for example `"minecraft:stone"`. |
| `powerup.sensor.blockSolid(dx, dy, dz)` | Boolean: true when the relative position is occupied by a solid, non-replaceable block. |
| `powerup.sensor.entityCount(radius)` | Integer count of nearby entities, robots, and machines. |
| `powerup.sensor.energyPercent()` | Integer battery/state-of-charge percentage. |
| `powerup.sensor.energyLow()` | Boolean: true below the 20% low-energy threshold. |
| `powerup.sensor.isDay()` | Boolean day/night state (tier 2). |
| `powerup.sensor.isRaining()` | Boolean weather state (tier 2). |

`biomeTemperature` is the biome's climate temperature, not a physical ambient-temperature measurement; Minecraft exposes no per-position air temperature.

## 4. Limits

| Limit | Basic (tier 1) | Advanced (tier 2) |
| --- | --- | --- |
| Max block offset | 2 | 4 |
| Max scan radius | 2 | 4 |
| Max scan results | 32 | 64 |
| Max entity radius | 4 | 8 |
| Max entity results | 8 | 16 |
| Max distance offset | 64 (both tiers) | 64 |

Additional rules:

- Scans and entity queries skip unloaded positions; they never force-load chunks. A query centered in an unloaded chunk fails with `SENSOR_CHUNK_UNLOADED`.
- Entity detection also reports nearby robots and programmable machines as `robot`/`machine` block categories within the same bounded radius.
- Results are sorted by distance and bounded; scans report only occupied blocks and flag blocks whose id changed since the previous scan.
- World positions are validated against the Minecraft build-height and horizontal bounds.

## 5. Security and performance

- Every operation requires the `sensor` capability on the executing device; devices without sensor hardware return `SENSOR_UNAVAILABLE`.
- World access is server-authoritative and resolves the level at call time; client-side or stale-level access fails closed.
- No force-loading, no distant or unloaded chunk access, no player-private data, and no Java/Minecraft object exposure.
- Queries are bounded in radius, offsets, and result counts, with per-call device costs (1–3) charged through the existing device quota system.
- Entity observation iterates the server's live entity index with a distance predicate; results are bounded and sorted. Block scans are bounded cubes around the device.

## 6. Blueprint nodes

The builtin node registry adds sensor nodes under the device category, all lowering to the same `powerup.sensor` device calls through the existing graph-to-AST pipeline:

- `powerup:device/sensor/read`, `available`, `block`, `scan`, `entities`, `distance`, `energy`, `environment`, `robotState`
- `powerup:device/sensor/blockId`, `blockSolid`, `entityCount`, `energyPercent`, `energyLow`, `isDay`, `isRaining`

Conditional automation reuses the existing `powerup:control/branch` node; wait-for-condition patterns reuse the existing scheduler wait operations. No second Blueprint runtime is involved.

## 7. Example programs

### Obstacle-avoidance robot

```python
def main():
    if powerup.sensor.blockSolid(0, 0, -1):
        powerup.robot.turnLeft()
    powerup.robot.move(0, 0, -1)
    return 0
```

The robot reads the block ahead through its sensor module and turns left when a solid block obstructs the forward path before moving.

### Low-energy response

```python
def main():
    if powerup.sensor.energyLow():
        return "LOW_ENERGY"
    if powerup.sensor.energyPercent() < 50:
        powerup.robot.move(0, 0, -1)
    return 0
```

The robot checks its battery before acting and reports a low-energy state instead of moving when the charge is critical.

### Entity proximity watch

```python
def main():
    count = powerup.sensor.entityCount(4)
    if count > 0:
        powerup.robot.turnRight()
    if powerup.sensor.isDay() and not powerup.sensor.isRaining():
        powerup.robot.move(0, 0, -1)
    return count
```

The robot reacts to nearby entities and only moves in clear daytime weather, combining entity, environment, and movement capabilities in one program.
