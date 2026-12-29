# Power Up! exception model

> **Status:** implemented for the compiler-supported language-v1 exception subset. The parser, immutable AST, name resolver, PBC exception table, verifier, compiler, bounded VM, and scheduler sessions support typed and bare handlers, named handler bindings, `else`, `finally`, expression `raise`, incremental suspension, and non-ordinary cancellation. Bare `raise`, custom exception classes, exception groups, chained-exception syntax, and arbitrary dynamic exception types are not supported. Checkpoint persistence is implemented for stable suspension states; host-side device capability contexts and device checkpoints are implemented, while guest device binding, real device adapters, and NeoForge persistence adapters remain deferred. Managed-heap collection preserves pending exception and `finally` roots at VM safe points and across scheduler suspension.

## 1. Exception categories

`Exception` is the root of ordinary catchable program exceptions. The implemented closed hierarchy is:

```text
Exception
├── RuntimeError
├── TypeError
├── ValueError
├── NameError
│   └── UnboundLocalError
├── ZeroDivisionError
├── OverflowError
├── IndexError
├── KeyError
├── ImportError
├── PermissionError
├── MemoryError
├── RecursionError
└── StopIteration
```

`BaseException` and `CancelledError` are non-ordinary control categories. They are not constructible guest values and ordinary handlers cannot catch them. Hard instruction-budget, hard memory-budget, operand-stack, call-depth, and security-enforcement signals also use non-catchable control paths. A checked guest `MemoryError` or `RecursionError` can be raised explicitly, but exceeding a hard enforcement limit cannot be suppressed by `except`, `finally`, or `return`.

| Category | Controlled use |
| --- | --- |
| `RuntimeError` | Invalid iterator state or another controlled runtime invariant violation. |
| `TypeError` | Unsupported operand or argument types; incorrect call arity; invalid `raise` values. |
| `ValueError` | Invalid values, such as a zero slice step or invalid non-finite `//`/`%` operation. |
| `NameError` | A name has no visible binding. |
| `UnboundLocalError` | A local binding is read before initialization. |
| `ZeroDivisionError` | Division or modulo with a zero divisor. |
| `OverflowError` | Signed 64-bit integer overflow or an unrepresentable checked conversion. |
| `IndexError` | Sequence index outside its valid range. |
| `KeyError` | Missing dictionary key. |
| `ImportError` | Unknown, unavailable, or incompatible module request. |
| `PermissionError` | A known operation or module requires a capability that was not granted. The M15 host-side device binding reports permission denial as a non-catchable security result; this guest exception category is reserved for a future guest import path. |
| `MemoryError` | A checked, language-level allocation refusal. Hard budget exhaustion is separate. |
| `RecursionError` | The configured language-level recursion declaration was reached. |
| `StopIteration` | Iterator exhaustion when it escapes an iterator operation. |
| `CancelledError` | Internal non-ordinary scheduler cancellation control flow; raised by the VM only for session/scheduler cancellation, never constructible by guest code. |

## 2. Implemented syntax and values

The supported forms are:

```text
try:
    risky_operation()
except ValueError:
    recover()
except ValueError as error:
    handle(error)
else:
    success()
finally:
    cleanup()

raise ValueError("Invalid input")
```

A bare `except` catches ordinary `Exception` values only. A typed handler matches its exact class or a subclass according to the hierarchy above. Handlers are examined in source order, and the first match runs. `else` runs only when the protected body completes normally; `finally` runs on normal and ordinary exceptional exits and on return or loop control leaving the protected region.

Exception constructor names are deterministic built-ins. They accept zero arguments or one string message argument and produce a `GuestExceptionValue` with stable type, message, and object identity. Its optional context is runtime unwinding metadata attached without replacing the exception object. Programs cannot construct arbitrary Java exception objects or inject host reflection, class loading, filesystem, process, or network capabilities.

Bare `raise` is rejected by the parser because this milestone does not define an active-exception lifetime for it. `raise expression` requires a guest exception value; any other value produces a catchable `TypeError`.

## 3. Unwinding and handlers

When an ordinary exception is raised or a controlled runtime failure occurs:

1. The current frame's operand stack is normalized to the protected region's entry height; an `EXCEPT` handler receives one exception value.
2. Nonmatching handlers are unwound, and required `finally` suites run as frames are exited.
3. The nearest frame with a matching handler is selected in call-stack order.
4. If no handler matches, the exception continues unwinding through callers.
5. If it reaches module top level unhandled, execution returns `FAILED` with the exception category and message in a structured `VmDiagnostic`.

A handled exception does not resume the interrupted instruction. Execution resumes at the handler with the exception value bound by `as`, or discarded for an unbound handler. Exception propagation uses explicit VM frames and bounded region metadata, not Java recursion or Java stack traces.

## 4. `finally` behavior

A `finally` suite runs on:

- normal completion of the protected suite;
- an ordinary exception;
- `return`, `break`, or `continue` leaving the protected suite;
- nested combinations of those exits.

Pending exception, return, and jump actions are frame exception metadata, not hidden operand-stack values. If the suite completes normally, the pending action resumes. If it raises an ordinary exception, the new exception replaces the pending ordinary exception and the previous exception is retained as diagnostic context when available, including across active call frames, without replacing the new exception object's identity. A `return`, `break`, or `continue` in `finally` supersedes the pending action and unwinds any exited cleanup regions; a `return` completes the function with that value and discards a pending ordinary exception. None of these ordinary control transfers can suppress a hard enforcement signal.

Cleanup uses the same bounded instruction and logical-memory budgets as the rest of execution. Scheduler-controlled sessions preserve pending exception, return, jump, and `finally` state across quantum exhaustion and `YIELD`, including a `YIELD` inside a cleanup suite. Cancellation runs required cleanup but is non-ordinary: handlers cannot catch it, and `return`, loop control, jumps, `HALT`, or a cleanup exception cannot suppress it. The legacy synchronous VM does not expose cancellation.

## 5. Hard failures and host isolation

Only whitelisted language failures are converted into guest exceptions. Instruction-budget, hard memory-budget, operand-stack, call-depth, unsupported-feature, verification, and unexpected Java implementation failures remain non-catchable. In particular, the VM does not catch every `Throwable`, expose Java stack traces, or allow guest code to catch arbitrary Java implementation defects.

The scheduler cancellation protocol is implemented for incremental sessions: cancellation is requested by the host, delivered at a safe point, and terminated as `CANCELLED` with `CANCELLED_ERROR` after bounded unwinding. Unexpected Java implementation failures remain host-side `INTERNAL_ERROR` results and are never dispatched as guest exceptions. Hard failures terminate the affected execution request or task rather than becoming catchable guest exceptions.

## 6. Recovery and diagnostics

An unhandled program exception produces a controlled program failure with the exception category, message, and available function/bytecode location. It does not expose Java internals to guest code. Checkpoint recovery is governed by the [storage specification](storage-specification.md). Device checkpoint creation rejects pending operations; real in-flight device-operation recovery remains deferred because no real device side-effect adapter is implemented.
