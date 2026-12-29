# Power Up! guest async runtime specification

> **Status:** implemented for verified PBC V2 modules. Async execution is cooperative and runs inside the existing compiler → PBC → verifier → VM pipeline. It does not create Java threads, executors, background workers, or preemptive parallel execution.

## 1. Language surface

```python
async def worker():
    return 42

task = spawn(worker())
result = await task
```

`async def` declares an async function. Calling it creates a lazy `VmTask` in `CREATED` state; the function body does not execute yet. `spawn(task)` moves a created task to `RUNNABLE` and returns the same task value. Awaiting a created task also schedules it, so `await worker()` is valid.

```python
async def main():
    first = spawn(worker())
    second = spawn(worker())
    a = await first
    b = await second
    return a + b
```

The built-ins are:

- `spawn(task)`: schedule a created task and return it. Scheduling an already runnable or terminal task is idempotent. spawning a suspended task is an error.
- `cancel(task)`: request cancellation and return `None`. Cancellation of a terminal task is a no-op.

`await expression` requires a task from the current VM execution context. Other values produce `TypeError`. Await is accepted in async functions and at module level. Module level is an implicit root async context; this is an intentional difference from Python, which requires an enclosing async function. Await inside a synchronous function or lambda is rejected with `AWAIT_OUTSIDE_ASYNC`. Async functions cannot also be generator functions (`ASYNC_YIELD_UNSUPPORTED`).

Host requests through `VirtualMachine.executeFunction` and scheduler sessions wait for an async requested function and return its guest result, not its task object.

## 2. Task lifecycle and scheduling

Guest tasks have these explicit states:

| State | Meaning |
| --- | --- |
| `CREATED` | Lazy async call; no frame is executing. |
| `RUNNABLE` | Registered in the bounded FIFO runnable queue. |
| `RUNNING` | Currently owns the VM call stack. |
| `SUSPENDED` | Waiting for another task; frames and operand stacks are retained but detached. |
| `COMPLETED` | Returned normally; result is available to awaiters. |
| `FAILED` | Unhandled guest exception; failure is available to awaiters. |
| `CANCELLED` | Cancellation unwinding completed. |

The scheduler uses deterministic FIFO dispatch. A running guest task yields the CPU after `instructionsPerQuantum` instructions (default 32), unless it is in an active generator driver or exception transition. Await, completion, failure, and cancellation also cause dispatch. A suspended task is resumed by completion/failure notification, not by polling or busy-waiting. Multiple tasks may wait for the same task.

A root owner represents module execution and host-requested function execution. It is not counted as a guest task. Root and guest owners save and restore their complete frame stacks when control changes. Each guest task retains its instruction pointers, operand stacks, locals, cells, closures, exception regions, pending `finally` actions, instruction counters, and await dependency.

Dependency cycles and deadlocks produce a guest `RuntimeError` instead of hanging the host. Cancelling a task does not implicitly cancel the task it was awaiting. Host session cancellation cancels the other guest tasks and delivers cancellation through the normal VM safe-point/finally machinery.

## 3. Results, failures, and cancellation

- Awaiting `COMPLETED` returns the stored result, including when the task finished before the await.
- Awaiting `FAILED` re-enters the awaiter's normal guest exception dispatch, so `try/except/finally` works across suspension.
- Awaiting `CANCELLED` delivers the non-ordinary `CancelledError` control exception. Ordinary `except Exception` handlers do not catch it.
- A task that fails without an awaiter does not by itself fail the host session. The failure remains attached to the task value.
- Cancellation of a created task prevents its body from starting. Cancellation of a runnable or running task is delivered at the next safe point. Cancellation of a suspended task wakes it with `CancelledError`.
- `finally` suites may themselves suspend and resume. Cancellation during `finally` follows the existing pending-exception rules and cannot be suppressed by an ordinary handler.

## 4. Resource and memory contract

`VmExecutionProfile` retains its original seven-argument constructor. Its extended constructor additionally configures:

| Setting | Default | Meaning |
| --- | ---: | --- |
| `maxTasks` | 64 | Maximum registered guest tasks, including lazy created tasks until collection. |
| `maxSuspendedTasks` | 64 | Maximum suspended guest tasks. |
| `maxRunnableTasks` | 65 | Bounded runnable queue capacity, including the root owner. |
| `maxTaskWaiters` | 64 | Maximum waiters on one task. |
| `maxInstructionsPerTask` | 100,000 | Per-task instruction budget; exhaustion fails that task with `RuntimeError`. |
| `instructionsPerQuantum` | 32 | Maximum instructions before cooperative dispatch. |

The existing session-wide `maxInstructions`, call-depth, operand-stack, logical-memory, collection, and argument limits remain in force. `VmExecutionSession.runSlice(maxInstructions)` is the host-controlled scheduler work boundary. The host `SchedulerProfile` cycle instruction/work budgets remain independent and bound each host dispatch.

Task objects and their frames are registered with the existing managed heap and logical accounting. Active, runnable, and suspended tasks are GC roots. The root owner's saved frames and pending references are traced explicitly. Terminal tasks are removed from scheduler roots; their results/failures remain traceable while guest code retains the task value, and otherwise they can be collected. No unbounded host-side task queue or Java thread is created.

## 5. Host integration

The concurrency core is JDK-only and independent of Minecraft/NeoForge. A host drives it with bounded slices:

```java
VmExecutionSession session = VirtualMachine.createSession(module, profile).sessionOrThrow();
VmExecutionSlice slice = session.runSlice(100);
session.cancelTask(taskValue);       // cancel one guest task
session.cancelGuestTasks();         // cancel all guest tasks
session.requestCancellation();      // cancel the host session and other guest tasks
session.collectGarbage();           // between bounded slices
```

`guestTaskCount()` exposes the current non-created guest task count. `globalsSnapshot()` can be used to inspect task values. The existing `dev.powerup.runtime.scheduler.Scheduler` can drive these sessions through its normal `advanceCycle()` budgets; its host task states remain separate from guest task states.

Async V2 modules are not checkpointable through the existing V1 checkpoint representation. No asynchronous file, network, device, or persistence operation is implied by this specification. Stage 10 adds a separate synchronous, bounded `powerup.file` text API; it does not make file I/O asynchronous or checkpointable while handles are open.

## 6. PBC extension

Async requires PBC V2 language semantics. V1 modules and V1 decoding are unchanged.

- Function flags use bit `0x2` (`IS_ASYNC`) for a non-module async function. Bit `0x1` remains `IS_MODULE`.
- `AWAIT` is opcode `0x93`, with no operands. Its static stack effect is `[task] -> [result]` (net height unchanged). It is rejected by V1 decoding and by verification in a non-async function. Module-level `AWAIT` is allowed as the root async context.
- Async functions cannot contain `YIELD_VALUE`; the verifier rejects that malformed combination.
- The existing function encoder/decoder writes and reads the flags field; no new PBC section or format version was introduced for Stage 9.

See [the bytecode specification](bytecode-specification.md) for the binary layout and [the scheduler specification](scheduler-specification.md) for the host-side scheduling boundary.
