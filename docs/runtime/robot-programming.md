# Robot programming and deterministic behavior

> **Status (M31.3):** implemented at the JDK-only runtime contract, the NeoForge compilation level, and the live server level. Robot programs use the existing Power Up! compiler, PBC codec/verifier, `ComputerRuntime`, scheduler, Stack VM, capability bridge, and device API. No second interpreter, VM, compiler, scheduler, or robot-only source repository is introduced. Physical block translation is implemented through a deferred, server-authoritative block relocation and is verified by the server integration test (`POWERUP_ROBOT_IT`) on a real NeoForge server; the complete in-game player workflow still requires manual verification.

## 1. Architecture and program assignment

`RobotProgramController` owns one existing `ComputerRuntime` per robot. `RuntimeHardwareProfile` lets that runtime use robot hardware limits without weakening the ordinary `ComputerHardwareProfile` contract. The robot adapter remains the only device exposed to the robot's own runtime. A robot therefore has at most one active program task, and program execution is isolated between robot instances.

The normal assignment workflow reuses the computer's existing source and program infrastructure:

1. Edit and save a `.pys` file in the computer source editor, then compile it. The existing source workflow publishes a verified `.pbc` artifact in the computer's `ProgramRepository`.
2. Open the computer terminal as its owner and use the shell robot commands. Only robots in the six adjacent block positions are visible to this service.
3. Assign an existing compiled program by ID. The service loads that program from the computer repository, selects `main` when present (otherwise the module entrypoint), verifies/canonicalizes the PBC, checks its declared requirements against the robot adapter, and stores a defensive compiled snapshot with the robot.
4. Start, pause, resume, stop, or inspect the assignment through the same owner-checked shell service.

The first successful assignment claims an unowned robot. Subsequent assignment and control operations require the stored owner UUID. Assigning a replacement stops the old task before installing the new assignment; invalid assignments are rejected before replacing a valid assignment. Assigning also stops any active deterministic behavior plan.

The assignment contains the program reference, canonical encoded PBC, and fingerprint. It is persisted in robot block-entity NBT and, when the robot is picked up, in the robot item's bounded data components. Source files remain in the computer VFS; M31 does not duplicate them into a robot repository. The assignment limit is 1,048,576 PBC bytes, with a 1,048,576 + 1,024 byte record and 1,400,000 Base64 characters. Execution metadata has a 600-byte record and 800-character Base64 limit.

### Shell commands

```text
robot list
robot assign <robotId> <programId>
robot start <robotId>
robot pause <robotId>
robot resume <robotId>
robot stop <robotId>
robot status <robotId>
```

The terminal network layer supplies the authenticated player UUID only after its existing session, distance, computer identity, and editor-owner checks. A missing owner, another player's robot, an unknown adjacent robot, or an unavailable program is rejected by the server.

Ownership is established when a robot is placed: placing a robot item that carries no `powerup:robot_owner` component claims it for the placing player, while an item that carries an owner keeps that owner across pickup and redeployment. `robot list` shows adjacent loaded robots owned by the requester plus unclaimed robots, so an unowned robot can be discovered and claimed by the first successful `robot assign` or by picking it up. Robots owned by another player are hidden from `robot list` and reject interaction, status, control, assignment, and pickup.

## 2. Guest API

All calls use the existing `DeviceExecutionContext` argument, payload, quota, API-version, state, and capability checks. Guest values are safe runtime values, never Java or Minecraft objects. Errors use the existing device-result/guest-exception mechanism and include stable codes such as `DEVICE_PERMISSION_DENIED`, `DEVICE_NOT_ASSIGNED`, `DEVICE_QUOTA_EXCEEDED`, `INSUFFICIENT_ENERGY`, `COLLISION`, and `WORLD_MOVEMENT_UNAVAILABLE`.

### Self operations on a robot runtime

| Operation | Result |
| --- | --- |
| `powerup.robot.status()` | Dictionary with identity/hardware information, `executionState`, `program`, `programFingerprint`, pose, direction, stopped state, and cooldown when movement is attached. |
| `powerup.robot.hardware()` | Dictionary with `id`, `chassis`, `modules`, `hardwareVersion`, `energy`, `energyCapacity`, `durability`, `maxDurability`, `operational`, and `capabilities`. |
| `powerup.robot.inventory()` | Dictionary containing the chassis, installed modules by category, and a bounded tool-module list. |
| `powerup.robot.orientation()` | Direction string (`NORTH`, `SOUTH`, `EAST`, or `WEST`), or `NONE` without a movement controller. |
| `powerup.robot.setOrientation(direction)` | Resulting direction string; only an adjacent left/right turn is accepted. |
| `powerup.robot.turnLeft()` / `turnRight()` | Resulting direction string. |
| `powerup.robot.move(dx, dy, dz)` | List `[x, y, z]` after a successful bounded step. |
| `powerup.robot.start()` / `stop()` / `pause()` / `resume()` | Diagnostic string such as `RUNNING`, `STOPPED`, `PAUSED`, or an error code. `start()` starts an assigned program, or starts movement when no program is assigned. |
| `powerup.robot.lastOperation()` | Dictionary with the last movement `code`, `diagnostic`, `energyUsed`, pose, and direction. |
| `powerup.robot.behaviorStart(actions, repetitions)` | Behavior diagnostic string. Actions are bounded strings such as `FORWARD`, `TURN_LEFT`, and `STOP`. |
| `powerup.robot.behaviorStop()` | Behavior diagnostic string. |
| `powerup.robot.behaviorStatus()` | Dictionary with `running`, `actionIndex`, `completedRepetitions`, and `diagnostic`. |

The existing `powerup.energy.state()` and scheduler-supported `powerup.time` operations remain available when the robot hardware/profile grants them. Robot hardware status also exposes battery energy and capacity directly.

### Target-aware operations

A calling device can use the following operations when its runtime profile explicitly grants `ROBOT`, the calling device is available, and the target is assigned to that calling device (or is the calling device itself):

```text
powerup.robot.statusFor(robotId) -> dict
powerup.robot.hardwareFor(robotId) -> dict
powerup.robot.energyFor(robotId) -> [stored, capacity, maxOutput]
powerup.robot.orientationFor(robotId) -> string
powerup.robot.setOrientationFor(robotId, direction) -> string
powerup.robot.turnLeftFor(robotId) -> string
powerup.robot.turnRightFor(robotId) -> string
powerup.robot.moveFor(robotId, dx, dy, dz) -> [x, y, z]
powerup.robot.startFor(robotId) -> string
powerup.robot.stopFor(robotId) -> string
powerup.robot.pauseFor(robotId) -> string
powerup.robot.resumeFor(robotId) -> string
powerup.robot.lastOperationFor(robotId) -> dict
```

The ordinary `ComputerHardwareProfile` deliberately remains unchanged and does **not** grant `ROBOT`; its existing validation test still rejects that capability. Robot programs receive robot capabilities through `RuntimeHardwareProfile`. The owner-checked shell is the standard computer-to-robot control path in M31. Targeted computer-to-robot guest calls require a separate runtime profile that explicitly grants `ROBOT`; no such grant is silently added to normal computer profiles.

## 3. Movement contract and physical world integration

`RobotMovementController` is the platform-independent movement boundary. `RobotMovementWorld` supplies loaded/collision checks and `RobotMovementSink` performs an authorized translation. The controller validates the current and target positions, motor presence, operational state, stopped state, cooldown, and energy before every operation.

- Directions are `NORTH`, `SOUTH`, `EAST`, and `WEST`.
- A move is exactly one horizontal block, either forward or backward relative to the current orientation. Vertical movement, diagonal movement, and arbitrary teleportation are rejected.
- Forward/backward cost **5 FE** and have a **5-tick** cooldown. Left/right turns cost **1 FE** and have a **2-tick** cooldown. At most one translation is in flight per robot; further movement requests during the cooldown or while a translation is pending return `MOVEMENT_COOLDOWN`.
- Insufficient energy, an unloaded world, a collision, an unavailable sink, or a rejected sink operation produces a safe failure. Energy is refunded if a sink rejects or throws after extraction; insufficient-energy and unload failures stop further movement safely. A rejected physical translation reverts the logical pose so logical and physical state never diverge.
- Manual movement is rejected while a behavior plan is active. Starting a program is rejected while that plan is active.

### Physical translation (M31.3)

The NeoForge block entity supplies `LevelMovementWorld` for loaded/solid checks and `LevelMovementSink` for the physical translation. Movement is **deferred to a safe point**: `request` validates, charges energy, sets the cooldown, and queues at most one pending translation; `RobotBlockEntity.serverTick` applies the pending translation through the sink only after the program and behavior ticks have returned, when no robot runtime is on the stack. The sink then relocates the robot **block and its block entity** on the authoritative server:

1. The destination is re-validated: same dimension, already-loaded target chunk (chunks are never force-loaded), world border and build height, a replaceable or air target block, and no block entity at the target. Solid blocks, other robots, and obstructing block entities reject the move. Entities are not blocked, matching vanilla block-movement semantics.
2. All state is captured: hardware snapshot (identity, chassis, modules, battery charge, durability), owner, program assignment, pose, cooldown, last movement result, and behavior plan. A running or paused program is checkpointed through the existing `ComputerRuntime.checkpoint`/`DeviceCheckpointManager` pipeline; if a live execution cannot be checkpointed, the move is rejected instead of silently losing execution.
3. The origin block is removed without dropping an item, the robot block is placed at the target, and the new block entity is restored with the captured state. The live execution is restored into the new runtime (`RESTORED` diagnostic) and continues after the move call; a failed restore degrades to a stopped program with `INTERRUPTED_EXECUTION` instead of corrupting state. The deployment registry entry keeps the same robot identity across the move.
4. The new block entity persists its own NBT at the new position, the facing blockstate property is synchronized, and clients receive the updated block entity data. A best-effort rollback restores the robot at its origin if the relocation cannot be completed after the origin block was removed.

Turns update the logical pose immediately and are synchronized to the physical blockstate `facing` property and the persisted pose; they never relocate the block. `powerup.robot.move`, the targeted `moveFor` operations, the Blueprint movement nodes, and behavior plans all use this same physical path, so failures are visible to the running program through the device result and `powerup.robot.lastOperation()`.

## 4. Deterministic behavior

`RobotBehaviorPlan` accepts 1–16 actions and 1–16 repetitions (at most 256 planned actions). `RobotBehaviorController` executes at most one movement action per robot tick through the same movement controller, so cooldowns, collision checks, energy costs, and cancellation rules are shared rather than duplicated. A failed non-cooldown action stops the plan with its diagnostic. Programs and behavior plans cannot be active concurrently on the same robot.

This is a bounded deterministic action layer, not machine learning or a second programming runtime. Pathfinding, environmental sensing, combat, mining, neural networks, external APIs, and unbounded loops are not implemented.

## 5. Blueprint integration

The following nodes are registered in the existing Blueprint catalog and lower through the existing AST/compiler/PBC/VM pipeline:

- `powerup:device/robot/status`
- `powerup:device/robot/hardware`
- `powerup:device/robot/energy`
- `powerup:device/robot/lastOperation`
- `powerup:device/robot/start`
- `powerup:device/robot/stop`
- `powerup:device/robot/pause`
- `powerup:device/robot/resume`
- `powerup:device/robot/move`
- `powerup:device/robot/turnLeft`
- `powerup:device/robot/turnRight`

They use the same targeted `powerup.robot` operations as source programs. There is no Blueprint-only robot execution engine. A visual behavior-plan editor is not included; behavior plans are available through the bounded guest API.

## 6. Persistence, lifecycle, and recovery

Robot NBT adds `PowerUpRobotProgram`, `PowerUpRobotProgramState`, `PowerUpRobotOwner`, and `PowerUpRobotPose`; robot items add `powerup:robot_program`, `powerup:robot_owner`, and `powerup:robot_direction`. The pose codec is a versioned, bounded text record (`RobotMovementPoseCodec`); on load the decoded position is validated against the block entity's own block position (self-healing) while the decoded facing is preserved, and the robot item's direction component restores orientation across pickup and redeployment. Assignment and state codecs use bounded records, CRC checks, strict UTF-8/canonical encoding, PBC decode verification, canonical re-encoding, and fingerprint checks. Client block-entity update tags remove program, execution-state, and owner payloads; the pose is synchronized with them and with the `facing` blockstate property.

Chunk unload and server shutdown deactivate the program runtime, stop behavior, and mark movement unavailable. Removal stops execution and releases the robot runtime. Duplicate robot identities remain rejected by the existing deployment registry. Saved `RUNNING` or `PAUSED` state is treated as `INTERRUPTED_EXECUTION` and restores as stopped; no VM frame, scheduler session, adapter, or other live host object is serialized. An explicit start is required after reload.

## 7. Security boundaries

The runtime robot package has no Minecraft/NeoForge dependency and exposes no host filesystem, process, network, reflection, arbitrary Java, or world-object access. Hardware capabilities remain authoritative; OS/package or item metadata cannot grant them. Program assignment does not bypass PBC verification or the device capability bridge. All network-facing robot control remains server-authoritative and owner/capability checked.

## 8. Verification and in-game procedure

JDK-only tests cover assignment codec/corruption, real VM execution, pause/resume, independent robot execution, energy failure, movement collision/cooldown/sink fallback, bounded behavior, guest target/capability checks, shell ownership, state codec recovery, and Blueprint lowering/execution. Existing M27–M30 regression tests remain in the complete suite.

A practical live test (not performed in this environment) is:

1. Assemble and place a robot next to a computer, and charge it through the existing FE system.
2. In the computer source editor create `/programs/robot_demo.pys` with:

   ```text
   def main():
       powerup.robot.turnRight()
       return 0
   ```

   Save and compile it so program ID `robot_demo` exists in the computer repository.
3. In the computer shell run `robot list`; expected output contains the adjacent robot ID.
4. Run `robot assign <robotId> robot_demo`; expected output is `assigned=<robotId> program=robot_demo`.
5. Run `robot start <robotId>`; expected diagnostic is `RUNNING`. Run `robot status <robotId>` and verify the program ID/fingerprint and state. Use `robot pause <robotId>`, `robot resume <robotId>`, and `robot stop <robotId>` to verify `PAUSED`, `RUNNING`, and `STOPPED`.
6. Try the assignment/control commands as another player and verify `ROBOT_OWNERSHIP_REQUIRED` or `TERMINAL_UNAUTHORIZED`.
7. Test pickup/deployment and chunk reload; the assignment and owner should survive, while execution must remain stopped until explicitly restarted.
8. Test a program containing `powerup.robot.move(0, -1, 0)` from the initial north-facing pose. The expected current NeoForge result is `WORLD_MOVEMENT_UNAVAILABLE`, documenting the deferred block-translation integration rather than successful movement.

Still requiring live verification: terminal/shell packet delivery, ownership enforcement in-game, assignment persistence through actual save/reload, robot ticker scheduling, FE transfer, Blueprint palette/canvas behavior, and the movement fallback diagnostics. Entity translation, advanced navigation/sensing/combat/mining, wireless networking, and full language expansion remain deferred to later milestones (M32/M33/M34 and beyond).
