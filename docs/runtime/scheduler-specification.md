# Power Up! cooperative scheduler specification

> **Status:** the JDK-only cooperative scheduler, incremental VM sessions, versioned checkpoint/restore for ready and waiting tasks, host-side device execution contexts, bounded NeoForge computer tick integration, and the guest cooperative async runtime are implemented for verified PBC modules. The scheduler is host-driven and deterministic; the runtime uses no Java threads, executors, wall clock, or real device adapters. The M20 Blueprint editor compiles on the server and installs stopped programs without adding tick-time disk I/O. Source-level `yield`, event waits, priorities, asynchronous device operations, guest device bindings, and asynchronous persistence adapters remain deferred. See [the guest async specification](async-specification.md).

## 1. Execution model

A scheduler owns multiple independent tasks. Each task owns a verified `VmExecutionSession`, its VM frames and operand stacks, its globals and closures, its managed heap, and its own `VmExecutionProfile`. Tasks never share mutable execution state. The host advances the scheduler explicitly with `advanceCycle()`; the scheduler does not run continuously in the background.

The legacy `VirtualMachine.execute` and `executeFunction` APIs remain synchronous bounded requests. `VirtualMachine.createSession` verifies the module once and returns a resumable session. A session executes bounded slices with `runSlice(maxInstructions)`, preserving its instruction pointer, frames, stacks, locals, cells, iterators, pending returns, pending exceptions, and pending `finally` actions between slices. It is not serialized or restarted.

```java
VmSessionCreationResult created = VirtualMachine.createSession(module, vmProfile, "run", List.of());
VmExecutionSession session = created.sessionOrThrow();
VmExecutionSlice slice = session.runSlice(100);
```

A slice has status `RUNNING`, `YIELDED`, `COMPLETED`, `FAILED`, or `CANCELLED`, an executed-instruction count, and a terminal result when applicable. A terminated session cannot be reused. `release()` releases its active context after termination; terminal results remain available for inspection.

## 2. Task states

| State | Meaning |
| --- | --- |
| `READY` | Eligible for a dispatch slice. Quantum exhaustion and voluntary `YIELD` leave the task ready with its session retained. |
| `RUNNING` | Selected by the scheduler and currently consuming its dispatch slice. |
| `WAITING` | Blocked on a host-supplied logical deadline; consumes no instruction quantum. |
| `COMPLETED` | Finished normally; terminal state. |
| `FAILED` | Verification, guest failure, resource failure, unsupported execution, or internal failure; terminal state. |
| `CANCELLED` | Cancellation unwinding completed; terminal state. |

Host scheduler tasks have no separate `SUSPENDED` or `PERSISTED` state: suspension is a retained `READY` session after a quantum or `YIELD`, and a waiting task remains `WAITING`. Guest async tasks have their own explicit `CREATED`, `RUNNABLE`, `RUNNING`, `SUSPENDED`, `COMPLETED`, `FAILED`, and `CANCELLED` states inside one VM session; these are distinct from the host states above. Checkpoint records preserve host state externally and restoration publishes it as `READY` or `WAITING` only after validation. Async V2 guest state is not represented by the existing V1 checkpoint format.

## 3. State transitions

| From | To | Cause |
| --- | --- | --- |
| New task | `READY` | Session creation and verification succeeded. |
| New task | `FAILED` | Verification or session creation failed; diagnostics are retained. |
| `READY` | `RUNNING` | The scheduler selects the task. |
| `RUNNING` | `READY` | The instruction quantum expires or the task executes `YIELD`. |
| `RUNNING` | `COMPLETED`, `FAILED`, or `CANCELLED` | Terminal VM slice result. |
| `READY` | `WAITING` | The host calls `waitFor` or `waitUntil` with a valid deadline. |
| `WAITING` | `READY` | The deadline is reached, or cancellation makes the task eligible for cleanup. |
| Any non-terminal state | cancellation requested | The host calls `cancel`; the task reaches `CANCELLED` after bounded cleanup. |
| Terminal state | removed | The host calls `removeTask`; the task cannot resume. |

Invalid waits, waits on terminal tasks, cancellation while a cycle is running, and reuse of a terminated session are rejected deterministically. Terminal task snapshots remain inspectable until removal.

## 4. Bounded round-robin scheduling

Ready tasks are kept in a deterministic FIFO queue. Each dispatch gives a task at most `instructionsPerQuantum` instructions and then moves it to the tail of the ready queue. A task that yields is also requeued at the tail. This prevents one task from monopolizing a cycle and gives deterministic round-robin order.

Each `advanceCycle()` has independent limits from `SchedulerProfile`:

- `maxTasks`: active tasks;
- `maxReadyTasks` and `maxWaitingTasks`: queue and waiting capacities;
- `maxTaskRecords`: retained terminal and active task records;
- `instructionsPerQuantum`: maximum instructions in one task dispatch;
- `maxInstructionsPerCycle`: total guest instructions in one cycle;
- `maxSchedulerWorkPerCycle`: bounded dispatch and instruction work;
- `maxSchedulerMemoryBytes`: scheduler-owned metadata budget;
- `maxLogicalTime`: logical-time bound.

The scheduler charges 128 logical bytes for each retained task record. Counter, task-ID, deadline, and budget arithmetic is checked for overflow. Invalid profiles and exhausted limits produce controlled host-side errors rather than unbounded work.

```java
Scheduler scheduler = new Scheduler(SchedulerProfile.defaults());
TaskSnapshot task = scheduler.register(module, vmProfile, "run", List.of());
SchedulerCycleResult cycle = scheduler.advanceCycle();
```

`SchedulerCycleResult` reports logical time, instructions executed, scheduler work, and whether either cycle budget was exhausted. `SchedulerStatistics` exposes registered/active/ready/waiting counts, totals, and scheduler metadata usage.

## 5. Yield, waiting, and cancellation

`YIELD` is implemented only in scheduler-controlled sessions. It has no operand and no stack effect; the next slice resumes at the following instruction. The legacy synchronous VM returns `UNSUPPORTED_FEATURE` with `SCHEDULER_UNAVAILABLE` for `YIELD`, because it has no scheduler to resume the session. The current source grammar does not expose a `yield` statement; tests use verified in-memory PBC fixtures for this opcode.

The host can wait a ready task for a logical duration or absolute deadline:

```java
scheduler.waitFor(task.taskId(), 2);
scheduler.waitUntil(task.taskId(), 10);
```

Logical time advances once per scheduler cycle. A task cannot run before its deadline. Eligible waiters are queued in deadline order and then task-ID order. There is no busy-wait, wall-clock dependency, guest wait built-in, event queue, sleep syntax, or asynchronous device completion in this milestone.

Cancellation is requested through `cancel(taskId)` and is delivered at the next VM safe point. `CancelledError` is an internal, non-ordinary control exception, not a constructible ordinary guest exception. Required `finally` cleanup may execute under the existing instruction and memory budgets. Ordinary `except` handlers, `return`, `break`, `continue`, jumps, `HALT`, or an exception raised by cleanup cannot suppress cancellation. A cancelled task executes no further ordinary continuation after cancellation and finishes as `CANCELLED` with a structured `CANCELLED_ERROR` diagnostic.

## 5A. Guest async tasks

A VM session may also contain guest tasks created by `async def` and scheduled with `spawn`. They share that session's module state and managed heap, but each has an independent frame stack and explicit guest lifecycle. The guest runtime uses a bounded FIFO runnable queue, quantum dispatch, event-driven waiter wakeup, dependency-cycle detection, cancellation, and GC roots. It does not create a host scheduler task or Java thread per guest task. The host still advances progress only through `runSlice` or `Scheduler.advanceCycle()`.

Guest task limits and semantics are defined in [the async specification](async-specification.md). Host scheduler admission limits apply to registered sessions; guest task limits apply inside each session and are configured by `VmExecutionProfile`.

## 6. Admission, memory, and isolation

Registration verifies the module through `VirtualMachine.createSession` before a task can execute. Invalid modules produce a failed task snapshot with the original diagnostics and no active session. Each task has an independent VM profile and managed heap; one task's ordinary failure does not terminate another task.

`collectGarbage()` is allowed between scheduler cycles. It collects each active task session using that session's centralized VM root provider. Ready, running, and waiting sessions retain their frames, operand stacks, globals, closures, cells, iterators, pending returns, and pending exceptions as roots. Terminal sessions release their active context; their immutable result snapshots remain available until `removeTask`.

The scheduler does not implement cache eviction, disk swapping, device memory pressure, or cross-task global memory budgets. Checkpoint records use the separate bounded storage subsystem; those remain separate runtime/device responsibilities.

## 7. Checkpoint and restore

`scheduler.checkpoint(taskId, checkpointProfile)` returns a versioned `VMSCHCK1` record for an active `READY` or `WAITING` task. The record contains the task ID, state, deadline, instruction count, scheduler logical time, and a `VMCKPT1` VM suspension payload. `Scheduler.restoreCheckpoint(...)` validates the envelope, module/profile compatibility, capacity, duplicate IDs, and logical-time base before publishing a restored task. A fresh scheduler adopts the recorded logical time; a non-fresh scheduler must have the same time base. Failed restoration leaves the scheduler unchanged.

Only stable, non-terminal VM suspension points are checkpointable. `RUNNING`, terminal, cancelled, cancellation-in-progress, and mid-transition states are rejected. Restored tasks resume at the saved instruction rather than restarting the program. `CheckpointStore` can persist these records through the bounded `checkpoint` storage namespace.

`DeviceExecutionContext` binds one scheduler task to one assigned device and one capability profile. Device calls use scheduler logical time and per-task quotas; `powerup.time.wait` delegates to the existing logical wait mechanism. `DeviceCheckpointManager` wraps scheduler checkpoint bytes with stable device/program IDs, effective capability IDs, API version, and usage counters. Restoration re-resolves the device and revalidates permissions and quotas before publishing the task. Pending device operations and unavailable/revoked devices are rejected. Real device-operation recovery and asynchronous storage remain deferred.

The NeoForge computer integration drives the scheduler from `ServerTickEvent.Post` on the server thread only. `ComputerServerRuntime` selects at most four computers per server tick using deterministic round-robin order by sorted device ID (`ComputerTickSchedule`), and each selected computer performs exactly one bounded `Scheduler.advanceCycle()` under its own `SchedulerProfile` quantum and per-tick instruction budget. One selected cycle corresponds to one host server tick for that computer; logical time remains scheduler-owned. Failures are isolated per computer, chunk unload deactivates without destroying state, removal and server shutdown stop tasks and unregister devices, and no unbounded VM execution method, background thread, executor, or disk I/O is used in the tick path. See [the NeoForge integration guide](../integration/neoforge.md).

M20 Blueprint Save/Compile requests are separate host interactions, not scheduler cycles. Compile runs the bounded graph/AST/PBC pipeline on the server, then `ComputerRuntime.installProgram` suspends any previous task and leaves the computer stopped. Saving or compiling does not advance the scheduler or auto-start a task; normal start remains an explicit computer interaction.

## 8. Deferred target contracts

The following remain planned and must not be inferred from the implemented scheduler:

- source-level `yield`, sleep, event waits, and asynchronous device operations;
- priority/weighted scheduling and aging;
- host-side suspension states beyond READY/WAITING, shutdown recovery, and disk swapping (guest async SUSPENDED is implemented separately);
- Java threads, executors, and background workers;
- robot, networking, real device persistence APIs, guest device bindings, and non-computer real device capability adapters.

## 9. Determinism boundary

For identical modules, arguments, profiles, host calls, and scheduler decisions, task order, instruction counts, logical deadlines, diagnostics, and results are deterministic. External Minecraft events, wall-clock time, other mods, and asynchronous host services are outside this JDK-only scheduler and must be represented as explicit future events or capability results.
