# Stage 8 — Runtime Integration & Validation

Stage 8 binds the existing Power Up! language runtime to validated Stage 7 computer instances. It is the final stage of the eight-stage Ultimate Computer System roadmap. It does not create Stage 9, a second VM, a new bytecode format, an operating-system GUI, or hardware-family runtime forks.

## Execution architecture

The execution path remains:

```text
source -> lexer/parser -> AST -> compiler -> PBC -> verifier -> scheduler -> VM -> device host API
```

`HardwareExecutionProfile` implements the existing `RuntimeHardwareProfile` contract. `HardwareRuntime` owns a canonical `ComputerRuntime`, `Scheduler`, `VmExecutionSession`, `ProgramRepository`, `ComputerFileSystem`, and package/module loaders. `HardwareDeviceAdapter` implements the existing device adapter interfaces; it does not introduce a parallel security or compatibility engine.

The pre-Stage 8 audit found these gaps, now addressed with narrow extensions:

- `ComputerRuntime` tracked one primary program even though `Scheduler` supported multiple tasks.
- Scheduler cycles had no capped per-tick overload and no public guest-memory usage accessor.
- `SourceProgramManager` accepted only the older concrete hardware profile.
- No runtime snapshot associated a Stage 7 `DesktopComputer` with an execution profile.

The extensions preserve the existing single-program API and PBC format. Additional programs use `ComputerRuntime.startProgram`; the original `start` path still creates a fresh scheduler for the primary program.

## Hardware execution profile

`HardwareExecutionProfile.from(computer, platforms)` assesses the computer and derives an immutable snapshot from its platform, component instances, model metadata, connections, readiness, and validation result. The SHA-256 fingerprint covers computer identity, platform, assembly/readiness state, component/model identities and condition, and data/power connections. A changed fingerprint suspends execution before a new profile can be used.

The snapshot contains typed CPU, memory, storage, GPU, network, power, and thermal records plus bounded diagnostics. Missing metadata is not replaced with invented capabilities. Invalid or insufficient profiles cannot start or resume programs.

Logical limits are deliberately smaller than some physical fixture capacities:

| Quantity | Limit / derivation |
|---|---|
| Guest RAM | At most 268,435,456 bytes |
| Runtime overhead | `min(262144, max(4096, logicalRam / 16))` bytes |
| Available guest RAM | `max(1, logicalRam - overhead)` bytes |
| Aggregate storage | At most 16,777,216 bytes |
| Per-device storage | `min(physicalCapacity, 16777216)` bytes |
| Tasks | At most 64 |
| Instructions per tick | At most 100,000 |
| Diagnostics / storage records | Bounded by the profile and existing storage profiles |

CPU throughput uses installed `HardwareProcessingPerformance` data. If throughput is absent, the game-level estimate is `baseClockMegahertz * cores / 1000` MIPS. This is an illustrative one-instruction-per-cycle assumption, not cycle-accurate simulation.

## CPU scheduling and backpressure

For aggregate throughput `T` MIPS:

```text
instructionsPerTick = clamp(floor(T * 1000 / 20), 1, 100000)
quantum = clamp(instructionsPerTick, 1, 100)
instructionBudget = max(100000, instructionsPerTick * 1000)
```

The existing round-robin scheduler slices work within these limits. Multiple programs share one computer budget and one scheduler; duplicate active program IDs are rejected. Terminal tasks release their device contexts, and completing a primary task promotes another active task deterministically.

Thermal and storage backpressure can reduce the next tick's budget, with a minimum of one instruction. Cancellation, suspension, guest exceptions, and cooperative scheduling remain in the canonical runtime. No unmanaged host threads are created.

## RAM accounting and GC

Guest memory uses the existing `ResourceAccounting` and `ManagedHeap`, not the JVM heap size. `VmExecutionSession.memoryUsageBytes`, `Scheduler.taskMemoryUsageBytes`, `Scheduler.memoryUsageBytes`, and `ComputerRuntime.memoryUsageBytes` expose read-only logical usage. Allocation limits are enforced before growth; existing GC and object-release paths remain canonical.

Logical accounting is not a claim about exact physical JVM memory consumption. Task stacks, suspended tasks, generators, modules, and retained objects remain subject to the same per-computer accounting. Failed allocations do not intentionally commit partial guest state.

## Storage, routing, and disk-first boundaries

`StorageDeviceRouter` is a `StorageBackend` decorator, not a new persistence framework. `BoundedStorageBackend` checks record and projected quota limits before writes. Existing atomic replacement, generation checks, VFS confinement, quotas, and checkpoint open-handle restrictions are preserved.

Routing rules:

- Program and checkpoint records use the boot storage device.
- A data guest path `/data/<componentUUID>/...` selects that component's device.
- Other data uses the boot device.
- Both canonical `v1` VFS identifiers and legacy segmented VFS identifiers are decoded before routing.
- An unavailable device rejects operations without deleting its committed records.

For a read/write of `B` bytes at `R` MB/s, modeled cost is:

```text
latencyNanoseconds + ceil(B * 1000000000 / (R * 1048576))
```

Decimal arithmetic is used for this calculation. Prior-tick modeled I/O cost produces bounded next-tick backpressure, capped at 90 percent. This is deterministic logical I/O accounting, not wall-clock storage timing.

Persistent source, PBC, package, guest data, and checkpoints remain in storage. Active objects and execution state remain under RAM accounting. Arbitrary live JVM objects, open file handles, and unsupported execution state are not serialized. Power loss makes storage unavailable without destroying committed records; atomic writes remain the recovery boundary.

## Power and thermal model

Power and thermal calculations use `BigDecimal` at precision-sensitive boundaries. The model uses 20 game ticks per second:

- Battery charge changes by `(chargeWatts - demandWatts) / 20` Wh per executed tick, clamped to battery capacity.
- A depleted battery stops execution safely. Direct charger operation at zero charge requires a connected charger whose maximum charge power covers demand.
- Thermal workload is `baseHeatWatts + demandWatts * utilization`, where utilization comes from the previous scheduler cycle.
- Throttle percent is `ceil((workload - coolingCapacity) * 100 / workload)` when workload exceeds cooling, bounded to 1–100 percent; otherwise zero.
- Legacy desktop platforms without thermal metadata report `THERMAL_METADATA_UNKNOWN` and do not claim thermal throttling.

These are deterministic game-level rules, not electrical or thermal physics.

## Platform families

| Family | Execution support | Important limits |
|---|---|---|
| Desktop | General-purpose canonical VM execution | Replaceable hardware; legacy thermal metadata may be unknown |
| Laptop | Battery, charging, integrated components, thermal limits | Battery state is host-authoritative; no rendering/input delivery |
| Server | Single/multiple sockets, memory, storage, PSU and cooling aggregation | Local execution only; no clustering or distributed execution |
| Microcontroller | Constrained CPU/RAM/flash budgets | No desktop assumptions or unsupported peripheral drivers |
| Embedded | Shared constrained platform model | Capability rejection for missing hardware metadata |

GPU metadata is exposed only when existing model data provides it. The current fixtures do not provide meaningful VRAM metadata, so no GPU acceleration is claimed. Network packet I/O is not implemented; only known presence/capability status is exposed.

## Guest-facing API

The hardware adapter extends the existing modules rather than adding a large parallel API.

| Module / function | Result and behavior |
|---|---|
| `powerup.system.info()` | Dictionary with computer/platform identity, profile fingerprint and validity, runtime state, CPU, RAM usage/capacity, storage devices and I/O cost, GPU/network metadata, power, thermal, and capabilities |
| `powerup.system.capabilities()` | List of granted capability IDs |
| `powerup.system.program()` | Active primary program ID, or an empty string |
| `powerup.system.diagnostics()` | Bounded diagnostic string with state, profile, and issue codes |
| `powerup.time.logicalTime()` | Integer scheduler logical time |
| `powerup.time.ticksToMillis(int)` | Integer milliseconds; negative/overflow arguments return catchable errors |
| `powerup.energy.state()` | Hardware-specific list `[capacityWatts, demandWatts, batteryChargeWh, available]`; this is not a joule-denominated energy store |
| `powerup.energy.extract/insert/transfer(...)` | Rejected with `HARDWARE_POWER_READ_ONLY` |
| `powerup.network.connected()` | Boolean known network presence and power availability |
| `powerup.network.wirelessAvailable()` | Boolean known wireless presence and power availability |
| Other network operations | Rejected with `HARDWARE_NETWORK_UNSUPPORTED`; no packet routing is simulated |
| `powerup.storage.*` and `powerup.file.*` | Existing `StorageDeviceSupport` and `DeviceFileSession` behavior, path confinement, quotas, handle limits, and errors |

All calls remain subject to `DeviceExecutionContext` capability, program, device-state, argument, payload, and quota checks. Guest code cannot inspect another computer or mutate host ownership, hardware, power, network, or JVM state.

## Lifecycle, ownership, and persistence

`HardwareRuntimeManager` is per server/world and has no static mutable runtime state. Ownership is checked against the server-side `DesktopComputer` record. NeoForge entry points synchronize mutations on the server runtime; client-supplied ownership or compatibility claims are not trusted.

Lifecycle operations are start, additional-program start, stop, pause, suspend, resume, tick, inspect, checkpoint, restore, deactivate, activate, and remove. Hardware changes stop execution and require explicit revalidation/resume. Restored running/suspended snapshots are reloaded from verified storage but remain suspended until host resume. A stale profile fingerprint blocks automatic execution.

`HardwareRuntimeStateCodec` provides versioned, CRC-protected records with strict UTF-8, bounded strings/collections, duplicate-ID rejection, unsupported-version rejection, and trailing-data rejection. `HardwareSavedData` stores only these stable snapshots and serialized `ComputerStorageBackend` records. Existing `DesktopSavedData` remains the computer/component persistence mechanism. No live scheduler, VM, registry, player, or world object is persisted.

## Reproducible Stage 8 experiments

`Stage8HardwareBenchmarkTest` runs the real source-to-VM pipeline and writes `build/reports/powerup-benchmarks/stage8-hardware-benchmarks.txt`. The reported run produced:

| Experiment | Measurement |
|---|---|
| Low CPU, 1 core / 500 MHz | 157 ticks, 3,913 instructions, 25 instructions/tick |
| High CPU, 2 cores / 2000 MHz | 20 ticks, 3,913 instructions, 200 instructions/tick |
| Server profile | 3 ticks, 268,435,456 RAM bytes, 16,777,216 storage bytes |
| MCU profile | 1,957 ticks, 262,144 RAM bytes, 1,048,576 storage bytes |
| Two-program contention | 10 ticks, 2 active tasks, 14,000 instructions |
| Storage, 10 MB/s, 4096 bytes | 390,635 modeled ns |
| Storage, 1000 MB/s, 4096 bytes | 3,917 modeled ns |

These are deterministic game-level measurements from the stated fixtures. They are not cycle-accurate CPU results, physical JVM benchmarks, or comparative claims against ComputerCraft/OpenComputers.

## Validation and known limitations

- Focused Stage 8 tests: **16 passed, 0 failed, 0 skipped**. They cover ordinary desktop and all Stage 7 families, source execution, guest API dispatch, multiple programs, duplicate starts, hardware invalidation, invalid profiles, MCU limits, storage limits/routing/performance, battery depletion, ownership/server isolation, codec corruption, and stale checkpoints.
- Complete host-side regression suite: **1,597 passed, 0 failed, 0 skipped**, run separately from NeoForge integration tests.
- The standalone JAR builds and executes (`Hello from standalone Power Up!`). `HardwareSavedData` and `HardwareServerRuntime` also compile separately against the named joined Minecraft intermediate jar and cached NeoForge dependencies. The full NeoForge Gradle build stops at the known `:createMinecraftArtifacts` Vineflower `NodeExecutionException` before Java compilation; it is not reported as a successful build, and the full NeoForge integration suite was not run.
- No live Minecraft server test, real GPU acceleration, network packet routing, OS boot, GUI, peripheral driver, transistor simulation, or distributed execution is implemented.
- Stage 8 is complete as a focused runtime-integration foundation. No Stage 9 has started.
