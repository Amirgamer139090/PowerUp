# Kernel architecture, processes, memory, and system calls

> **Status: OS-4 foundation implemented with documented limitations.** A real Power Up! guest kernel,
> a minimal versioned host-mediated Kernel ABI, a canonical-scheduler process model, and generation-checked
> kernel metadata persistence are implemented (see §OS-4 below). Kernel syscall API beyond the fixed ABI
> operation set, OS permissions, IPC service, service management, and kernel-level power/service management
> are not implemented. The canonical VM, scheduler, memory accounting, runtime lifecycle, storage, and
> hardware profile are existing foundations.
>
> **Authoritative contracts:** ADR-G (kernel/processes/scheduler), ADR-I (permissions),
> ADR-J (lazy loading/memory) in [decisions.md](decisions.md); contract C-07 in [contracts.md](contracts.md).

## OS-4 implemented foundation (current)

Implemented in `dev.powerup.runtime.computer.kernel` with tests in
`src/test/java/dev/powerup/runtime/computer/kernel/KernelExecutionTest.java`:

- **Real guest kernel** — `src/main/resources/dev/powerup/os/kernel/kernel.pu`, compiled through the
  canonical `SourceCompiler` pipeline by `KernelProvisioner` into an integrity-checked `KernelImage`
  (SHA-256 content identity, canonical PBC decode + verification at provisioning). `KernelImage` carries
  only the authoritative PBC bytes and metadata — it has **no independently supplied `PbcModule` input**.
  The authoritative execution invariant is: **the exact module executed by the canonical scheduler is the
  module produced by decoding and verifying the exact PBC bytes whose hash was validated**.
  `KernelCoordinator.start` decodes and verifies `image.pbcBytes()` at the startup boundary, checks the
  `kernel_main` entry point against that decoded module, and registers that same decoded module with the
  `Scheduler` — no caller-provided module object participates in startup, and the byte array is
  defensively copied on construction and on every accessor call.
  The guest validates its startup context (ABI version, hardware fingerprint match, owner identity),
  reports `ready`/`panic` through the host bridge, and runs a bounded request/event loop: when no
  request is queued, `next_request` performs a canonical scheduler logical wait (`Scheduler.waitFor`),
  so the kernel never monopolizes a tick.
- **Kernel ABI v1** (`KernelAbi`, ABI id `powerup.kernel.abi`) — ten fixed host-authorized operations
  under the `powerup.kernel` bridge module: `next_request`, `respond`, `spawn`, `state`, `cancel`,
  `memory_usage`, `memory_collect`, `ready`, `panic`, `diagnostics`. Every call validates ABI version,
  argument shape, and bounds; unknown operations/versions are rejected with stable error codes.
  Business rejections (unknown process, spawn denial) are returned as negative ABI error codes so the
  guest can apply policy without a guest exception. The ABI never grants capabilities and never touches
  the device binding registry (ADR-H remains deferred). Stable error codes include
  `ERR_MEMORY_LIMIT_EXCEEDED` (-5) and `ERR_INSTRUCTION_LIMIT_EXCEEDED` (-11), which independently
  classify memory-budget and instruction-budget violations; the guest kernel maps negative `spawn`
  results back to the matching policy-denial reason.
- **Restricted profile** (`KernelExecutionProfile`) — immutable, default-deny, canonical constructor
  enforces the `SYSTEM`/`TIME`-only allowlist and hard bounds (memory ≤ 64 MiB, tasks ≤ 64,
  instructions/tick ≤ 100,000, total ≤ 10,000,000; computer RAM cap 268,435,456 bytes). No capability
  inheritance from firmware/bootloader; no self-grant path exists.
- **Process model** (`ProcessManager`, `ProcessId`, `ProcessRecord`, `ProcessState`) — `ProcessId` is
  exactly the canonical scheduler task ID of the process root (allocated only by the `Scheduler`).
  Creation is atomic: module/entry-point/PBC/profile/budget/ownership validation precedes canonical
  registration; the record is published only on success. Lifecycle `CREATED`/`STARTING`/`RUNNABLE`/
  `TERMINATING`/`TERMINATED`/`FAILED` maps to canonical task states; reconciliation preserves terminal
  results and releases terminal task records. **Suspend/resume is explicitly unsupported** in OS-4
  (no safe canonical resume contract); `SUSPENDED` is representable but never simulated.
  Process tasks run in the same scheduler with a default-deny bridge (no host operations).
- **Host coordination** (`KernelCoordinator`) — strong OS-3 handoff revalidation before kernel start
  (current catalog, authoritative binding, hardware fingerprint, content re-read with hash recompute,
  canonical PBC decode/verify, entry-point identity), kernel image integrity verification, bounded
  request queue (≤ 32) and response log (≤ 64), bounded per-tick scheduler cycles, deferred GC at
  scheduler-safe boundaries, idempotent termination, and shutdown that drains cancellations through
  bounded cycles. Terminal kernel results are preserved; stale operations cannot overwrite newer state.
- **Persistence** (`KernelRecordCodec`, `KernelProcessStore`) — strict versioned `KPR1` codec (strict
  UTF-8, SHA-256 + CRC32 integrity, truncation/trailing-data/duplicate/unknown-tag rejection,
  ≤ 65,536 bytes) and generation-checked atomic persistence over the existing `StorageBackend`
  (`data/kernel/state.bin`) with read-back validation. Only stable metadata is persisted — never live
  frames, stacks, closures, VM objects, scheduler instances, or Java references.
- **Boot integration** — `BootState`/`BootStateMachine` now include `KERNEL_INIT` (from `OS_LOADER`);
  `kernelReady` records readiness without claiming OS readiness; `kernelFailed` enters `RECOVERY`/`FAULT`
  with bounded retries. M26 behavior is unchanged.

Known OS-4 limitations: per-process memory accounting is computer-level (the scheduler's shared
`ResourceAccounting`); independent per-process hard memory enforcement beyond the VM profile budget is
not claimed. The kernel task has a bounded total instruction budget (10,000,000) after which the host
records a kernel failure. No OS loader execution, services, drivers, IPC service, shell, GUI, or
priority scheduling is implemented. OS-5 volume routing and OS-6 drivers remain deferred.

## 1. Kernel purpose and trust boundary

The kernel is a Power Up! program loaded by the bootloader. It provides operating-system policy on
top of the canonical runtime. It is not a Java kernel and does not replace the VM or scheduler.

| Layer | Owner | Responsibilities | Must not do |
| --- | --- | --- | --- |
| Host runtime | Java/NeoForge host | Verify PBC, schedule VM slices, enforce hard resource/capability/ownership limits, persist stable state | Implement guest process policy or execute guest code outside the canonical scheduler |
| Kernel | Power Up! guest code | Process/memory/filesystem/device/permission/IPC/service/power policy | Bypass host sandbox, directly access JVM/Minecraft, or create a second scheduler |
| User space | Power Up! services/applications | Applications, shell, libraries and optional GUI processes | Access other processes' private memory or unauthorized devices/files |
| Hardware abstraction | Existing hardware/platform/peripheral services plus proposed drivers | Discover models, instances, ports, capabilities and readiness | Invent missing hardware or silently convert unknown metadata into support |

The kernel is privileged only relative to other guest components. It remains untrusted relative to
the host. A custom kernel must pass the same PBC verification, profile, capability, memory, storage,
and server-authority checks as any other guest program.

## 2. Kernel responsibilities and contracts

| Responsibility | Kernel contract | Host-enforced boundary |
| --- | --- | --- |
| Process management | Create, identify, suspend, resume, terminate, inspect and clean up processes. | Canonical scheduler task allocation, cancellation, task limits and device-context cleanup. |
| Task scheduling integration | Request execution and logical waits; implement OS service activation policy. | Existing `Scheduler` round-robin slices, budgets, logical time and fairness. No guest-created scheduler. |
| Memory management | Track process budgets, request usage, coordinate GC and handle allocation pressure. | `ResourceAccounting`/`ManagedHeap`, `VmExecutionProfile.maxMemoryBytes`, GC and per-computer RAM limits. |
| Storage/filesystem management | Mount volumes, route paths, enforce OS volume policy and provide filesystem services. | Existing `StorageBackend`, `ComputerFileSystem`, `VirtualPath`, quotas, confinement and atomic writes. |
| Driver management | Discover devices, load drivers, initialize/start/stop/unload and isolate failures. | Hardware model/port metadata, authorized binding extension, driver resource limits and failure quarantine. |
| Device discovery | Enumerate platform components, ports and peripheral connections. | `DevicePlatformService`, `DesktopHostPorts`, `DevicePlatformHostPorts`, `PeripheralConnectionService`; unknown remains unknown. |
| Permission enforcement | Maintain OS process/service/driver permission records and evaluate requests. | Host `CapabilityProfile`, `DeviceExecutionContext`, server ownership and default-deny checks. |
| IPC and system services | Send bounded messages between authorized processes/services. | Bounded payload/queue/work limits, sender/receiver identity and capability checks. |
| Error handling | Report guest errors, contain process/driver failures and request recovery for kernel panic. | Distinguish guest exceptions from host failures; stop only affected execution where safe. |
| Power management | Request power state and proposed sleep/shutdown/restart policy; respond to battery/thermal events. | Existing `HardwareRuntime` power/battery/thermal state and safe stop behavior; sleep is not implemented. |
| Shutdown and restart | Quiesce services, close handles, persist stable metadata and request a fresh boot. | Canonical runtime stop/deactivate and defensive SavedData lifecycle. |
| Hardware reconfiguration | Suspend affected processes and request profile revalidation after hardware changes. | Existing `HardwareExecutionProfile` fingerprint and `HardwareRuntime` suspension/rebuild behavior. |

## 3. Process and task model

### 3.1 Identity

The recommended initial mapping is:

- `ProcessId` is a positive `long` equal to the canonical scheduler task ID of the process root.
- The ID is allocated by the existing scheduler and is never reused within a boot.
- A process may contain existing guest async tasks inside its root `VmExecutionSession`; those tasks
  remain under the same VM and memory accounting.
- A more complex process with multiple independent root scheduler tasks requires a future canonical
  runtime contract mapping a process to a bounded set of task IDs. It must not create a second task
  allocator or scheduler.
- Persistent records use stable program/service/driver identities. Live frames, stacks, open handles,
  and JVM object references are never persisted as a process shortcut.

### 3.2 Lifecycle

| State | Meaning | Allowed transitions |
| --- | --- | --- |
| `CREATED` | Process metadata allocated, no executable task yet | `STARTING` or `TERMINATED` |
| `STARTING` | PBC verified and canonical task being registered | `RUNNABLE` or `FAILED` |
| `RUNNABLE` | Canonical task is ready/running/waiting under scheduler control | `SUSPENDED`, `TERMINATING`, `TERMINATED`, `FAILED` |
| `SUSPENDED` | Execution is stopped at a safe boundary; no live state is serialized | `RUNNABLE` after revalidation or `TERMINATED` |
| `TERMINATING` | Cancellation/cleanup requested | `TERMINATED` after resource release |
| `TERMINATED` | Task and device contexts released; stable metadata may remain | No execution; optional persistent inspection |
| `FAILED` | Guest or host failure contained | `TERMINATED` or recovery transition |

A failed operation must not leave a partially created process. Process creation validates the module,
entry point, profile, capabilities, memory budget, and task capacity before publishing the process
record.

### 3.3 Scheduling and priorities

The existing scheduler is cooperative round-robin with logical waits and bounded cycles. It does not
currently expose priority preemption. The recommended initial kernel therefore uses:

- canonical round-robin scheduling;
- per-process instruction and memory budgets;
- deterministic logical waits and cancellation;
- no claim of priority-based preemption.

A future priority field may be added to an OS manifest, but it is only advisory until a separately
reviewed canonical scheduler extension defines ordering, starvation prevention, and resource
accounting. Guest code must not emulate hard priorities by creating unmanaged threads or bypassing
the scheduler.

## 4. Memory model

The kernel's memory manager is a policy interface, not a second allocator.

| Concept | Contract |
| --- | --- |
| Computer RAM | Existing `HardwareExecutionProfile.MemorySnapshot.logicalCapacityBytes` and `availableBytes`; capped at 268,435,456 bytes. |
| Runtime overhead | Existing derived overhead, separately accounted from available guest memory. |
| Process budget | A bounded per-process limit no greater than the remaining computer budget. |
| Runtime objects | Existing `ResourceAccounting`/`ManagedHeap` and VM object lifecycle; kernel cannot allocate arbitrary Java objects on behalf of guest code. |
| GC | Existing mark-and-sweep and safe-point collection; kernel may request collection through a host syscall. |
| Suspended tasks | Remain accounted while retained by the canonical scheduler/VM; suspension does not make their memory free. |
| Failed allocation | Deterministic `MemoryError`/process failure; no intentional partial guest state commit. |
| Reporting | Read-only logical usage through existing runtime inspection and proposed bounded kernel APIs. |

The kernel must not use JVM total heap size as guest RAM, must not expose another computer's usage,
and must not claim that logical accounting equals exact physical JVM memory consumption.

## 5. Filesystem, devices, IPC, and services

### Filesystem services

The kernel implements mount and namespace policy over existing VFS/storage records. It must preserve:

- canonical `VirtualPath` normalization and host-independent paths;
- per-computer backend isolation;
- per-program `/data` confinement for the existing guest file API;
- storage quotas, record limits, generation checks and atomic replacement;
- explicit volume read/write/read-only policies and no assumption that all OS filesystems are readable.

A proposed `VolumeManager` maps `VolumeId` values to existing storage backends/routes. It is metadata
and policy, not a new physical storage engine. See [storage-and-packages.md](storage-and-packages.md).

### Device services

Device discovery uses the existing hardware model/instance and platform/peripheral APIs. Drivers are
loaded only for discovered, compatible devices. A driver manifest cannot create a port, grant a
capability, or make an unknown device operational.

### IPC and services

IPC messages have a proposed typed envelope:

```text
MessageId, sender ProcessId/ServiceId, receiver ProcessId/ServiceId,
message type, payload bytes, sequence, capability requirements, deadline ticks
```

Queues, payload sizes, message counts, and work are bounded. The host validates sender/receiver
identity and permissions. A service has a stable `ServiceId`, activation policy (`ON_BOOT`,
`ON_DEMAND`, `MANUAL`), dependency list, resource limits, and a lifecycle. Services are guest
programs, not Java singletons.

### Principals and permission scopes

The proposed OS permission model uses explicit principal types rather than trusting a guest-supplied
user string:

| Principal | Identity and authority |
| --- | --- |
| User | Server-derived owner UUID; may receive owner-authorized OS permissions, never host capabilities by assertion. |
| Administrator | A separately server-authorized role for OS administration; it cannot override host sandbox, ownership, or resource limits. |
| Process | Canonical `ProcessId` with its own bounded permission set. |
| Service | Stable `ServiceId` with activation, dependency, and permission declarations. |
| Driver | Stable `DriverId` with device/capability permissions and advanced-driver restrictions. |

A proposed `PermissionRecord` contains a `PermissionId`, principal, scope (`VOLUME`, `PATH`,
`DEVICE`, `SERVICE`, or `PROCESS`), action (`READ`, `WRITE`, `EXECUTE`, `CONTROL`, or `SIGNAL`),
and an allow/deny decision. Records are bounded and deterministic; unknown scopes default to deny.
Filesystem permission checks are host-mediated and preserve the existing per-program `/data`
confinement. An administrator or kernel cannot use a permission record to grant a host capability
that the host has not authorized.

## 6. Proposed kernel syscall surface

The following is a small **proposed** API, not an existing module or implemented signature set.
All operations are host-mediated and capability-checked.

| Proposed operation | Result / purpose |
| --- | --- |
| `powerup.kernel.process.spawn(moduleId, entryPoint, limits)` | Return a new `ProcessId` or a stable error; host registers the canonical task. |
| `powerup.kernel.process.state(processId)` | Return bounded lifecycle/state/diagnostic metadata. |
| `powerup.kernel.process.cancel(processId)` | Request cooperative cancellation and cleanup. |
| `powerup.kernel.memory.usage(processId)` | Return logical used/limit bytes for an authorized process. |
| `powerup.kernel.memory.collect()` | Request GC at a scheduler-safe boundary. |
| `powerup.kernel.fs.mount(volumeId, mountPath, policy)` | Request a volume mount; host validates backend, path and permissions. |
| `powerup.kernel.fs.status(volumeId)` | Return bounded capacity/quota/read-only state. |
| `powerup.kernel.ipc.send(receiver, type, payload)` | Send a bounded message after sender/receiver permission checks. |
| `powerup.kernel.device.list()` | Return discovered device/port metadata with unknown markers. |
| `powerup.kernel.driver.load(driverId)` | Request driver loading through the driver manager; no self-granted capabilities. |
| `powerup.kernel.power.state()` | Return existing power/battery/thermal state. |
| `powerup.kernel.power.shutdown()` / `restart()` | Request a safe lifecycle transition after service quiescence. |
| `powerup.kernel.diagnostics()` | Return a bounded diagnostic string with stable codes. |

Errors use stable codes such as `PROCESS_NOT_FOUND`, `PROCESS_LIMIT_EXCEEDED`,
`MEMORY_LIMIT_EXCEEDED`, `PERMISSION_DENIED`, `VOLUME_UNAVAILABLE`, `DRIVER_INVALID`,
`CAPABILITY_NOT_GRANTED`, `POWER_UNAVAILABLE`, and `HARDWARE_CHANGED`. Hard host enforcement failures
remain distinct from catchable guest errors.

## 7. Kernel failure and recovery

- **Process failure:** cancel only the affected process when safe, release its task/device contexts,
  and preserve other processes.
- **Driver failure:** quarantine the driver and notify dependent services; see
  [drivers.md](drivers.md).
- **Kernel panic:** stop the kernel execution context at a safe boundary, preserve stable diagnostics,
  and request recovery boot. Do not serialize the live VM to force a resume.
- **Out of memory:** fail the requesting allocation/process according to its policy; GC and later
  allocation must remain possible after released objects are reclaimed.
- **Power/thermal event:** use the existing safe stop/throttle behavior and persist only committed
  stable records.
- **Hardware replacement:** suspend execution, invalidate the profile, and require explicit
  revalidation/resume. A running program must not retain stale capabilities.

## 8. Kernel component contract

| Contract element | Specification |
| --- | --- |
| Purpose | Provide a programmable OS kernel on the canonical Power Up! runtime. |
| Responsibilities | Processes, scheduling integration, memory policy, filesystem/devices, drivers, permissions, IPC, services, power and recovery. |
| Dependencies | Bootloader, canonical VM/scheduler, `OsHostBridge`, volume/package and driver services. |
| Public interfaces | Proposed `powerup.kernel` syscall surface and kernel module/lifecycle contracts. |
| Data ownership | Stable kernel metadata is persistent; live process state belongs to canonical VM/RAM and is not serialized as a shortcut. |
| Resource limits | Existing computer/task/RAM/storage limits plus bounded per-process and IPC limits. |
| Failure behavior | Isolate process/driver failures; kernel panic enters recovery without live-object serialization. |
| Security implications | Kernel is guest-untrusted; host capabilities and server ownership cannot be bypassed. |
| Test requirements | Real source-to-VM kernel tests, process/memory/GC, IPC/permission isolation, crash/power/hardware recovery and platform families. |

## 9. Required future tests

- Kernel source compiles and executes through the actual lexer/parser/compiler/PBC/verifier/scheduler/
  VM path.
- Process creation, duplicate identity, cancellation, suspension, termination, and cleanup are
  deterministic and atomic.
- Per-process and per-computer memory limits, GC reclamation, suspended-task retention and allocation
  failure are enforced without JVM heap substitution.
- Filesystem mounts preserve path confinement, quotas, atomic writes and volume permissions.
- IPC and device requests cannot cross process, computer, owner, or capability boundaries.
- Kernel crash, driver crash, power loss, thermal shutdown and hardware replacement recover without
  live JVM/VM serialization.
- Desktop, laptop, server, microcontroller and embedded profiles produce explicit capability and
  resource outcomes using the same runtime.
