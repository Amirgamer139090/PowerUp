# Power Up! execution semantics

> **Status:** a bounded, deterministic, JVM-independent VM is implemented for verified PBC modules in the compiler-supported subset, including guest exception dispatch, `finally`, safe-point managed-heap collection, incremental execution sessions, host-driven cooperative scheduling, versioned checkpoint/restore, and host-side device capability contexts. Legacy synchronous execution remains available; guest device imports/`LOAD_ATTR` binding and NeoForge integration remain deferred.

## 0. Implemented VM API and execution model

```java
VmExecutionResult result = VirtualMachine.execute(module, profile);
VmExecutionResult returned = VirtualMachine.executeFunction(module, "fact", List.of(value), profile);
```

Both entry points call `PbcVerifier.verify(module, profile.verificationProfile())` exactly once before creating an execution context. Invalid modules produce `VERIFICATION_FAILED` with the original PBC diagnostic codes and no execution. `execute` returns `None` after module `HALT`; `executeFunction` returns the named global closure's return value. The result also contains an immutable snapshot of initialized module globals, statuses for resource/unsupported outcomes, and structured diagnostics. Execution contexts are request-scoped and cannot be reused after termination.

For incremental execution, use `VirtualMachine.createSession(module, profile)` or `createSession(module, profile, functionName, arguments)`. It performs the same single verification and returns `VmSessionCreationResult`; failure contains diagnostics and no session. `VmExecutionSession.runSlice(maxInstructions)` returns an immutable `VmExecutionSlice` with `RUNNING`, `YIELDED`, `COMPLETED`, `FAILED`, or `CANCELLED` status and the number of instructions executed in that slice. The session retains its exact VM state between slices, supports `requestCancellation()`, `collectGarbage()`, terminal-result inspection, and idempotent `release()` after termination. A terminated session cannot be run again.

Verified V2 async modules add cooperative guest tasks through `async def`, `await`, `spawn`, and `cancel`. A session can inspect `guestTaskCount()`, cancel one task with `cancelTask(value)`, or cancel all guest tasks with `cancelGuestTasks()`. Guest suspension preserves complete frames and pending exception/finally state; host-driven slices and scheduler cycles remain the only execution drivers. See [the async specification](async-specification.md).

For persistence, `VmExecutionSession.checkpoint(VmCheckpointProfile)` encodes a stable non-terminal suspension point as a `VMCKPT1` record. `VirtualMachine.restoreSession(module, profile, bytes, checkpointProfile)` verifies the module, checks module/profile compatibility and integrity, validates the complete graph and resource limits, and returns a new session only after successful restoration. Ready and waiting scheduler tasks use the corresponding `Scheduler.checkpoint` and `Scheduler.restoreCheckpoint` APIs. Terminal, running, cancelled, and mid-transition states are not checkpointable.

The interpreter uses an explicit operand stack and call-frame stack in a loop, not Java recursion for guest calls. Parameters and locals are initialized per frame. Closures share captured `VmCell` objects for late binding and retain only cells required by their capture subtree and the parent links needed for free-variable forwarding. The built-ins `int`, `iter`, `len`, `next`, `range`, and `print` use the existing value and iterator implementations.

`print` accepts zero or more arguments, separates them with one space, and returns `None`. Strings, integers, floats, booleans, `None`, and the other existing runtime value kinds use the shared runtime display format. Output is sent to the optional host `VmOutput` callback as one line of at most 512 UTF-16 code units, truncated without splitting a Unicode code point. A missing callback or a callback returning `false` produces `OUTPUT_UNAVAILABLE`. The computer lifecycle connects this callback to its existing bounded `ComputerOutputBuffer`; it does not create a second output system.

`VmExecutionProfile` bounds executed instructions (one unit per instruction), guest call depth excluding the module root, operand-stack entries, logical allocation bytes, collection elements, and call arguments. Its extended async settings also bound guest tasks, suspended tasks, runnable queue entries, waiters, per-task instructions, and cooperative quantum size; the original constructor retains the default async limits. Resource exhaustion produces a deterministic non-success status. The VM registers its managed allocations and runs bounded mark-and-sweep collection only before instructions, using the centralized root provider for frames, stacks, globals, constants, cells, closures, iterators, and pending exception/finally state. Logical accounting is not exact JVM heap usage; collection reclaims guest-managed ownership, not JVM heap memory directly. `LOAD_ATTR` remains denied because no guest device binding is implemented; host-side device contexts are a separate explicit integration boundary. Implemented exception opcodes dispatch guest exceptions. In a scheduler-controlled session, `YIELD` suspends at the next instruction; in the legacy synchronous VM it fails with `SCHEDULER_UNAVAILABLE`. Imports and other unavailable instructions fail explicitly rather than executing as no-ops.

## 1. Expression and call evaluation

Expressions are evaluated deterministically from left to right unless a rule explicitly short-circuits. `and` and `or` use the operand-returning rules in the [value model](value-model.md). Integer arithmetic is checked for signed 64-bit overflow. Finite division, floor division, and remainder use exact rational intermediates before Binary64 rounding; feasible integral powers use the same bounded exact representation, while non-integral and non-finite powers use the JDK Binary64 `Math.pow` boundary.

For a function call, evaluation order is:

1. Evaluate the callee expression.
2. If the callee is an attribute access, evaluate its object and resolve the attribute through the capability layer. The current VM has no guest device binding and returns `UNSUPPORTED_FEATURE` for `LOAD_ATTR` instead of resolving it. Host-side device calls use `DeviceExecutionContext`, not this opcode.
3. Evaluate positional arguments from left to right.
4. Check the callable and bind arguments.
5. Enter the call frame and execute the body.

If callee or argument evaluation raises an exception, the call is not entered and later arguments are not evaluated. Argument side effects already performed are not rolled back.

The current grammar supports positional arguments only. Keyword arguments, variadic arguments, defaults, and trailing commas remain unsupported. A call with the wrong number of positional arguments produces a `TypeError` diagnostic; arguments are evaluated before that arity check. Parameter values are bound in declaration order and initialized before the first body statement.

## 2. Call frames and returns

Each active function invocation has a VM call frame containing conceptual state for:

- the function and its module;
- local bindings and any captured cells;
- the operand stack;
- the current instruction position;
- exception-handling context;
- per-program resource accounting.

The call stack is a runtime-managed structure, not an unbounded Java method-call stack. Frame and object limits are enforced by the [memory management](memory-management.md) contract.

A function returns the value of its `return` expression. A bare `return` and falling off the end of a function both produce `None`. Return unwinds the current VM frame before control passes to the caller; an enclosing `finally` first runs and preserves the pending return. The validator rejects top-level `return`.

A language-level recursion declaration produces a catchable `RECURSION_ERROR` guest exception. Exceeding the VM's hard call-frame, instruction, operand-stack, or managed-memory limit produces its distinct non-catchable resource status. Ordinary runtime failures can be handled by guest handlers as described in the [exception model](exception-model.md).

## 3. Statements and control flow

The implemented execution rules for the compiler-supported AST are:

- assignment evaluates its value before updating the resolved binding;
- `if`/`elif`/`else` evaluate conditions in order and execute the first true branch;
- `while` reevaluates its condition before each iteration;
- `for` obtains an iterator and assigns each produced value to its target before executing the body;
- list and dictionary comprehensions evaluate the outermost iterable in the enclosing scope, then evaluate clauses and filters left to right in an isolated synthetic function scope; result growth uses the ordinary collection instructions and resource limits;
- `break` exits the nearest valid loop in the current function/program context;
- `continue` starts the next iteration of that loop;
- `pass` has no effect;
- `try`/`except`/`else`/`finally` and `raise` follow the [exception model](exception-model.md);
- `and`, `or`, and `not` follow the value-model rules.

The validator checks return/break/continue context, the resolver supplies bindings, and the VM executes the resulting verified instructions. Loop iteration and mutation behavior are defined in the [value model](value-model.md).

## 4. Implemented guest exceptions and cleanup

The VM implements the ordinary-exception hierarchy, source-ordered handler matching, named handler bindings, nested-call propagation, stack normalization, and `try`/`except`/`else`/`raise`/`finally` in the [exception model](exception-model.md). `SETUP_EXCEPT`, `SETUP_FINALLY`, `RAISE`, and `END_FINALLY` use the verified PBC exception table; pending cleanup actions are frame metadata.

Hard resource-enforcement failures and scheduler cancellation remain separate non-catchable paths; no ordinary guest handler can suppress them. Scheduler-controlled sessions implement cancellation-driven unwinding, including required `finally` cleanup, while the legacy synchronous request API does not expose cancellation.

## 5. Cooperative execution

The legacy VM executes synchronously within one bounded request on the calling thread; exhaustion terminates that request with `INSTRUCTION_LIMIT_EXCEEDED`. Scheduler-controlled sessions instead execute bounded slices and can be advanced by `dev.powerup.runtime.scheduler.Scheduler`. The scheduler uses a deterministic FIFO ready queue, per-task instruction quanta, per-cycle instruction/work budgets, and logical deadlines. It runs only when the host calls `advanceCycle()` and uses no Java threads or background workers.

A session preserves its instruction pointer, call frames, operand stack, locals, closures, cells, active iterators, pending returns, pending exceptions, and pending `finally` actions across quantum exhaustion and `YIELD`. The host can place a ready task in `WAITING` with `waitFor` or `waitUntil`; logical time advances once per cycle and waiters wake in deadline/task-ID order. `cancel` requests non-ordinary `CancelledError` unwinding at a safe point. Required cleanup runs, but cancellation cannot be suppressed by ordinary handlers or control transfers. Each task has an isolated session and managed heap.

The scheduler API, task lifecycle, admission limits, cancellation rules, and checkpoint/restore rules are defined in the [scheduler specification](scheduler-specification.md), with guest async semantics in [the async specification](async-specification.md). Source-level `yield`, sleep, event queues, asynchronous device waits, priorities, real device-operation persistence, and Minecraft tick integration remain deferred. VM, scheduler, and device checkpoints occur only at stable safe points; async V2 guest state is not represented by the existing V1 checkpoint format. The JDK file backend performs explicit host-driven storage operations and does not write from the VM instruction loop.

## 6. Host-side device execution

`DeviceExecutionContext` associates one scheduler task, program identity, assigned device, capability profile, binding registry, and quota. It does not expose a second VM session or permit cross-task permission sharing. Calls are authorized at operation time and return structured `DeviceOperationResult` values; invalid arguments may be catchable, while security, resource, adapter, and internal failures are non-catchable. Device operations use logical scheduler time and do not block threads. The host-side binding does not change PBC or enable guest imports.

Device checkpoints wrap scheduler checkpoint bytes with stable IDs, effective capabilities, API version, and usage counters. Restore revalidates ownership, devices, permissions, compatibility, and quotas before publishing the task. See the [device API contract](device-api-contract.md).

## 7. Determinism boundary

Given the same initial state, inputs, capability results, and scheduler decisions, execution order is deterministic. The runtime does not promise deterministic Minecraft world outcomes when external Minecraft events, other mods, wall-clock time, or asynchronous host services influence execution. Those influences must be represented as explicit events or capability results rather than hidden host behavior.
