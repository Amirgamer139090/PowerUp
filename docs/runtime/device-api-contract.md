# Power Up! device API and capability contract

> **Status:** the platform-independent device model, capability checks, host adapter interfaces, fixed operation bindings, deterministic test adapter, scheduler integration, storage and read-only package integration, device checkpoint/restore, and guest-language device access are implemented in `dev.powerup.runtime.device` and `dev.powerup.runtime.vm`. Guest programs can access device APIs through the `powerup` builtin module namespace (for example, `powerup.energy.state()`). The computer block entity adapter exposes the M27 wired network transport and M29 programmable-machine attachment/delegation; other world, robot, sensor, and communication-device adapters remain deferred.

## 1. Execution and trust boundary

The implemented host-side path is:

```text
DeviceExecutionContext (one scheduler task and its assigned device/attachments)
    -> DeviceBindingRegistry (versioned operation definitions)
    -> fixed DeviceOperationDispatcher
    -> explicit host DeviceAdapter interface
    -> future NeoForge/device integration boundary
```

The scheduler task owns the actual `VmExecutionSession` and its VM context. `DeviceExecutionContext` is a capability wrapper around that task; it does not create a second VM or share another task's session. Device adapters are host-side objects and are never inserted into the guest value model. Guest values crossing a binding are restricted to safe runtime values; host references, closures, iterators, and arbitrary Java objects are rejected, including values nested in lists and dictionaries.

The current language exposes device APIs through the `powerup` builtin module namespace. Guest programs write attribute-access expressions such as `powerup.energy.state()` or `powerup.system.info()`. The compiler emits `LOAD_BUILTIN` for `powerup` followed by `LOAD_ATTR` chains and `CALL`. The VM resolves these through the configured `VmDeviceBridge`, which delegates to the `DeviceExecutionContext` for the executing scheduler task. No `import` statement syntax is required; the `powerup` namespace is always available as a builtin. Importing a module never grants a capability that the device profile does not already grant — every operation is checked against the executing computer's `CapabilityProfile` at call time.

## 2. Device identity and lifecycle

A `DeviceMetadata` value contains:

- stable `DeviceId` and `ProgramId` values with bounded identifier syntax;
- device type, display name, API version, operational state, supported capabilities, and resource profile;
- no Java object identity, block position, host path, or adapter reference.

`DeviceRegistry` provides deterministic lookup and registration. Duplicate identifiers are rejected, including identifiers retained in `REMOVED` state. Removal invalidates the adapter reference; unavailable and removed devices cannot be invoked. Registry metadata and adapter metadata must agree on identity, type, API version, and exposed capabilities. Device state and capability changes are checked again for every operation, so a retained host context cannot bypass revocation.

API versions use explicit major/minor values. The standard bindings use `1.0`; a device or module version mismatch produces `DEVICE_API_VERSION_MISMATCH` rather than guessing compatibility.

## 3. Capability security

Capabilities are `system`, `time`, `energy`, `machine`, `sensor`, `robot`, `network`, and `storage`.

- `CapabilityProfile.empty()` grants nothing.
- A program grant is required in addition to the device exposing the capability.
- Optional per-device grants further restrict a program's global grants.
- Every operation declares its required capability. Device exposure alone never grants access.
- `DeviceExecutionContext` has no guest grant operation. Host revocation changes the current profile or registry metadata, and the next operation is checked against the new state.
- Each scheduler task has its own context, profile, device assignment, quota, and usage counters. Permissions and device references are not shared implicitly between tasks.

`DeviceOperationResult` carries a status and structured `DeviceError`. Invalid arguments may be catchable guest errors. Permission denial, resource exhaustion, unavailable devices, unsupported operations, adapter/internal failures, and checkpoint violations are normalized as non-catchable security or host failures. Unexpected Java `Error` types are not converted into guest exceptions.

## 4. Standard operation catalog

All standard definitions use API version `1.0`. Arguments are positional and validated before adapter invocation. Costs are deterministic logical device-work units; they are separate from VM instruction budgets. `DeviceBindingRegistry` rejects unknown or relabeled definitions: a binding must exactly match the canonical operation's capability, version, signature, cost, and execution policy.

| Module | Capability | Operations and signatures |
| --- | --- | --- |
| `powerup.system` | `system` | `info()`, `capabilities()`, `program()`, `diagnostics()` |
| `powerup.time` | `time` | `logicalTime()`, `wait(durationTicks)`, `ticksToMillis(ticks)` |
| `powerup.energy` | `energy` | `state()`, `extract(amount)`, `insert(amount)`, `transfer(targetDeviceId, amount)` |
| `powerup.machine` | `machine` | Legacy `state()`, `start()`, `stop()`, `progress()`, `configure(key, value)`; targeted `identity(machineId)`, `inputs(machineId)`, `outputs(machineId)`, `energy(machineId)`, `stateFor(machineId)`, `startFor(machineId)`, `stopFor(machineId)`, `progressFor(machineId)`, `configureFor(machineId, key, value)` |
| `powerup.sensor` | `sensor` | `read()` |
| `powerup.robot` | `robot` | `move(dx, dy, dz)`, `orientation()`, `setOrientation(value)`, `inventory()`, `addItem(item, count)`, `status()` |
| `powerup.network` | `network` | `send(address, message)`, `receive()`, `address()`, `scan()`, `pending()`, `connected()`; legacy test adapters retain `send(targetDeviceId, payload)` |
| `powerup.storage` | `storage` | `read(key)`, `write(key, value)`, `delete(key)`, `list(prefix)` |
| `powerup.file` | `storage` | `open(path, mode)`, `read(handle, size)`, `write(handle, text)`, `close(handle)`, `flush(handle)`, `seek(handle, position)`, `tell(handle)`, `exists(path)`, `list(path)`, `mkdir(path)`, `remove(path)`, `removeDirectory(path)`, `rename(source, destination)`, `stat(path)` |
| `powerup.package` | `storage` | Read-only `list()`, `inspect(id)`, `verify(id)` |

The host interfaces are `SystemDeviceAdapter`, `TimeDeviceAdapter`, `EnergyDeviceAdapter`, `MachineDeviceAdapter`, `SensorDeviceAdapter`, `RobotDeviceAdapter`, `NetworkDeviceAdapter`, `StorageDeviceAdapter`, and `PackageDeviceAdapter`. Their default methods return `UNSUPPORTED`; an adapter implements only the domains it actually supports. `DeviceOperationDispatcher` uses a fixed module/function switch, not reflection or arbitrary method lookup.

### Domain rules

- **System:** returns only device/program metadata and controlled diagnostics. Host environment variables, paths, processes, JVM internals, and arbitrary machine information are forbidden.
- **Time:** uses scheduler logical time only. `wait` delegates to `Scheduler.waitFor` and returns the absolute logical deadline. It does not use wall-clock time or block a thread. `ticksToMillis` uses the deterministic conversion of 50 milliseconds per logical tick with checked arithmetic.
- **Energy:** uses signed 64-bit integer energy units. Amounts must be non-negative; extraction/insertion, capacity, and per-transfer limits use exact checked arithmetic. `transfer(targetDeviceId, amount)` checks both source and destination transfer/capacity limits and applies the test adapter's debit and credit together; an invalid transfer changes neither endpoint. The destination must be a distinct registered, available device with a compatible API version, an energy adapter, and an energy grant for the calling program.
- **Machine:** exposes bounded lifecycle, identity, inventory, energy, progress, and configuration operations. Targeted calls resolve an assigned adjacent machine and recheck the source grant, target grant, assignment, API version, and availability. Legacy no-argument calls on a computer delegate only when exactly one machine is attached. The adapter does not expose Java or unrestricted Minecraft objects. See [the programmable-machine contract](programmable-machines.md).
- **Sensor:** returns sensor identity (`sensorId`, `sensorType`), category, numeric value, validity, and sequence metadata. Sampling rate and sequence limits are deterministic. It does not inspect arbitrary world state.
- **Robot:** uses abstract integer coordinates, orientation, and inventory limits. `status()` returns the device ID, current coordinates, orientation, and last action category. It performs no collision, movement, or world manipulation.
- **Network:** legacy test adapters use logical device endpoints and bounded text payloads. Computer adapters use scoped wired addresses, explicit text/integer/boolean payloads, bounded outbound/inbox queues, deterministic sequence delivery, TTL, discovery, and partition handling through `WiredNetworkManager`. The legacy `NetworkBus` remains a deterministic in-memory test transport. Neither transport is TCP, UDP, DNS, Internet access, or arbitrary host networking. See [the wired-network contract](wired-network.md).
- **Storage:** keys are resolved below the calling program's own `data/<programId>/...` namespace. Guest-supplied absolute paths, traversal, other namespaces, and other programs' keys are rejected. Reads/writes use `PersistentDataCodec`; replacements use the M14 generation-checked atomic storage protocol.
- **File:** `powerup.file` provides synchronous UTF-8 text handles and confined directory/metadata operations. Guest `/data` maps to the calling program's `data/programs/<programId>` subtree. Paths must be canonical absolute virtual paths; host paths, traversal, drive/UNC forms, alternate separators, and control characters are rejected. Handles are task-local opaque integers, with at most 16 open per task. Modes are `r`, `w`, `a`, `r+`, `w+`, and `a+`; positions are Unicode code points. Writes use generation-checked atomic replacement and report `FILE_CONFLICT` on concurrent modification. See [the virtual filesystem contract](virtual-filesystem.md).
- **Package:** `powerup.package` exposes only bounded read-only package metadata and verification results. It requires `Capability.STORAGE`, has no install/remove/update operations, and never exposes host paths or package archives to guest code. See [the package contract](packages.md).

## 5. Runtime quotas and failures

`DeviceQuota` bounds operations, total work, cumulative argument and successful-result payload bytes, messages, and storage transferred bytes in both directions. File reads and writes additionally charge their requested/input text size to work and storage-transfer accounting; package metadata operations also charge their argument/result payloads to storage-transfer accounting. File and directory growth is checked against the adapter's per-program storage profile and the backend's whole-computer quota. `DeviceUsage` is an immutable snapshot of the current context's counters. Operation cost and argument payload are checked before adapter invocation; result safety and result size are checked before a result is returned, and the result is then charged to the cumulative quota. Counter arithmetic is checked for overflow. Charges are not rolled back when an adapter fails, because the operation may already have had side effects.

A missing device/adapter returns `DEVICE_UNAVAILABLE`; an adapter that does not implement the requested domain returns `UNSUPPORTED`; an adapter runtime failure returns `ADAPTER_FAILURE` without exposing host exception text or objects. Reentrant device calls are rejected. Asynchronous operations, threads, executors, busy-waiting, and indefinite blocking are not implemented.

## 6. Device checkpoints and storage

`DeviceCheckpointManager` wraps the existing scheduler checkpoint bytes in a versioned `DVCKPT1` record. The record contains only:

- scheduler task ID, program ID, device ID, and API version;
- effective capability identifiers and scheduler logical time;
- device usage counters and the opaque scheduler checkpoint payload.

It does not serialize a live adapter, Java reference, host path, or pending host operation. `CheckpointStore` can store and restore these records through the bounded `checkpoint` namespace.

Checkpoint creation is rejected during a device invocation, with any pending operation, or while any `powerup.file` handle is open. Open handles are task-local host state and are never serialized. Task termination, session release, storage-capability revocation, and computer-runtime shutdown close them. Restoration validates the envelope and CRCs, expected program ownership, the nested scheduler checkpoint's task identity and logical time, current device availability and API version, current effective permissions, and current quotas before restoring the scheduler task. The device and adapter are resolved again from the registry; stale permissions or device references are not trusted. A fresh scheduler adopts the recorded logical time through the existing scheduler restore rules, while a non-fresh scheduler must have a compatible time base. Failed validation leaves the target scheduler unchanged.

## 7. Implemented versus deferred

Implemented:

- immutable device/capability models and registry;
- default-deny operation-time authorization and revocation;
- fixed host-side operation bindings and structured results;
- deterministic test adapter and in-memory network bus;
- scheduler-time waits, per-task quotas, storage ownership, and device checkpoint/restore;
- guest-language device access through the `powerup` builtin module namespace, with `LOAD_ATTR` resolution and `CALL` dispatch through the `VmDeviceBridge`;
- the NeoForge computer adapter (`dev.powerup.integration.neoforge.ComputerDeviceAdapter`), which exposes the `system`, `time`, `energy`, `storage`, synchronous `powerup.file`, wired `network`, and legacy attached `machine` domains of a real computer block entity through capability-checked host contexts, plus bounded server-tick execution of the owning scheduler task;
- deterministic wired topology, scoped addresses, bounded typed packets, TTL/backpressure, discovery, and real-VM network integration;
- bounded processor, sorter, and fabricator machines with persistent recovery, targeted machine authorization, and shared source/Blueprint VM execution;
- adversarial tests for permissions, numeric values, host references, quotas, corruption, and restore transactions.

Deferred:

- `import` statement syntax (the `powerup` builtin namespace replaces the need for imports in v1);
- real robot, energy-network, sensor, storage-device, wireless, and non-wired communication-device implementations; item automation for machine inventories is also deferred;
- binary file buffers and asynchronous file I/O; the Stage 10 `powerup.file` API is synchronous UTF-8 text only;
- world access beyond the computer block entity, host filesystem/network access, threads, executors, asynchronous event queues, and device side-effect recovery.
