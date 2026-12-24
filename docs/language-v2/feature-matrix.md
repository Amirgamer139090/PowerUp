# Language v2 — Evidence-Based Feature Matrix

> **Status:** architecture audit updated through the Stage 4 OOP source
> implementation. Classes and single inheritance are implemented for the
> approved subset; advanced function source binding now selects V2 per module.
> Deferred module, checkpoint, multiple-inheritance, and dynamic-attribute
> capabilities remain explicitly classified below.
> This matrix classifies every language feature by inspecting actual source code
> and tests — never by reading design documents alone.
> Original audit base: commit `a96c102` on branch `vibe/feat/parser-ast-225498`.
>
> **Classification labels:**
> - **IMPLEMENTED** — verified in actual source **and** covered by tests.
> - **PARTIAL** — exists but has important limitations (see notes).
> - **SPECIFICATION ONLY** — documented but not implemented in source.
> - **MISSING** — no implementation found.
> - **UNKNOWN** — evidence insufficient.

---

## 1. How to read this matrix

Each row cites the concrete source files, classes, and methods that prove the
classification. A feature is **not** marked IMPLEMENTED merely because a design
document mentions it. Where the runtime supports a feature but the language
front end cannot reach it (or vice versa), the feature is **PARTIAL** and the
gap is called out explicitly.

---

## 2. Feature matrix

### 2.1 Variables and constants — **PARTIAL**

- **Assignment.** Identifier, attribute, and subscript assignment targets are
  implemented. Attribute writes use verified OOP metadata when classes are in
  the module; augmented assignment (`+=`, `-=`, …) and walrus (`:=`) remain
  rejected (`Parser.isAssignmentOperator`).
- **Mutability.** Variables are mutable; there is no `const`/`let` distinction
  and no `del` (lexed, rejected by parser).
- **Scope.** Full lexical scope model via `NameResolver` (`ScopeKind.BUILTIN`,
  `MODULE`, `FUNCTION`) with `Symbol`, `Scope`, `BindingReference`,
  `AccessCategory` (LOCAL/CELL/FREE/GLOBAL/BUILTIN).
- **Evidence:** `language/Parser.java`, `language/NameResolver.java`,
  `language/Scope.java`, `language/Symbol.java`.

### 2.2 Expressions — **PARTIAL**

- **Implemented operators:** arithmetic `+ - * / // % **`; comparison
  `== != < <= > >=`; logic `and or not`; unary `-` and `not`.
  Precedence is Python-like: `or` → `and` → `not` → comparison → additive →
  multiplicative → unary → exponentiation → postfix (`Parser.parseOr` …
  `parseExponentiation`).
- **Limitations:** unary `+` is parsed but **rejected by the compiler**
  (`CompilerEngine.emitExpression`: *"Unary plus cannot be represented
  faithfully by the PBC v1.0 instruction set"*). Bitwise `& | ^ ~ << >>`,
  identity `is`/`is not`, membership `in`, chained comparisons, conditional
  expressions, and f-strings are all rejected by the parser.
- **Evidence:** `language/Parser.java` (`parseComparison`, `parseUnary`),
  `compiler/CompilerEngine.java` (`emitExpression`).

### 2.3 Conditions (if / elif / else) — **IMPLEMENTED**

- Parsed (`Parser.parseIf` with `ElifBranch`), validated, resolved, and compiled
  to `JUMP_IF_FALSE`/`JUMP` (`CompilerEngine.emitIf`). Covered by parser,
  compiler, and VM tests.
- **Evidence:** `language/Parser.java`, `compiler/CompilerEngine.java`,
  `runtime/vm/VmExecutionContext.java` (`JUMP_IF_FALSE`).

### 2.4 Loops (while, for, break, continue) — **IMPLEMENTED**

- `while` and `for … in` parsed (`Parser.parseWhile`, `parseFor`), compiled
  (`CompilerEngine.emitWhile`, `emitFor`) using `GET_ITER`/`FOR_ITER` for
  iteration and `JUMP` for back-edges. `break`/`continue` validated
  (`Validator`) and compiled with loop-context labels.
- **Evidence:** `language/Parser.java`, `compiler/CompilerEngine.java`,
  `language/Validator.java`.

### 2.5 Functions — **IMPLEMENTED (approved source and binding subset)**

- `def name(params):`, first-class functions, lambdas, closures, and recursion
  are implemented. The source compiler supports defaults, named arguments,
  `/`, bare `*`, `*args`, `**kwargs`, and list/dict call expansion.
- Advanced source forms select PBC V2 for the containing module through dense
  signatures, `CALL_V2`, closure default arrays, and the centralized binder.
  Ordinary programs remain V1; see [functions.md](functions.md) §6 for exact
  evaluation order and restrictions.
- **Evidence:** `language/Parser.java`, `language/ast/Ast.java`,
  `compiler/CompilerEngine.java`, `runtime/vm/VmArgumentBinder.java`,
  `runtime/vm/VmClosure.java`, `FunctionSemanticsTest.java`,
  `PbcV2RuntimeTest.java`, and `OopStage4Test.java`.

### 2.6 Recursion — **IMPLEMENTED**

- Recursion works with two independent guards: a per-function declared
  `recursionLimit` and a global call-depth limit (`VmExecutionProfile.maxCallDepth`
  default 64). Violations raise `RecursionError` / `CALL_DEPTH_EXCEEDED`
  (`VmExecutionContext.invokeClosure`).
- **Evidence:** `runtime/vm/VmExecutionContext.java`, `runtime/vm/VmExecutionProfile.java`.

### 2.7 Collections (list, dict) — **IMPLEMENTED (list + dict)**

- **Lists and dictionaries are now reachable from source** (L1). List/dict
  literals, index/key reads (`GET_ITEM`), and index/key writes (`SET_ITEM`)
  compile to PBC v1.0 and execute in the VM. See [collections.md](collections.md).
- **Runtime value model:** `ListValue`, `DictValue`, `RangeValue`, and iterator
  types are implemented with identity, cycle-safe equality, and resource
  accounting.
- **Negative indices** are supported for lists; **out-of-range** raises
  `IndexError`; **missing dict keys** raise `KeyError`; **invalid key types**
  raise `TypeError` (keys limited to int/str/bool/None).
- **Mutation and aliasing** are by reference; dict insertion is structural
  (invalidates iterators), replacement is not.
- **Still missing:** tuples and sets have no runtime value kind; list
  growth/removal (`APPEND_LIST`/`REMOVE_ITEM`) is not yet source-reachable.
- **Evidence:** `language/ast/Ast.java` (`ListLiteral`, `DictLiteral`,
  `Subscript`, `SubscriptAssignment`), `language/Parser.java`,
  `compiler/CompilerEngine.java`, `runtime/vm/VmExecutionContext.java`
  (`BUILD_LIST`, `BUILD_DICT`, `GET_ITEM`, `SET_ITEM`), `runtime/ListValue.java`,
  `runtime/DictValue.java`, `src/test/.../CollectionVmTest.java`.

### 2.8 Iteration (iterator / iterable protocols) — **IMPLEMENTED (list + dict); PARTIAL for generators**

- `for … in` works over lists (elements in index order) and dictionaries (keys
  in insertion order) via the existing `GET_ITER`/`FOR_ITER` opcodes and the
  `IteratorValue` protocol. Nested and repeated iteration work; `break`/
  `continue` behave normally; exhaustion raises `StopIteration`.
- Source-compiled generator modules and verified V2 fixtures support
  `iter(generator)`, `next(generator)`, `close(generator)`, and `for` consumption
  with deterministic exhaustion. Ordinary source modules remain V1.
- **Fail-fast invalidation:** structural dict insertion during iteration raises
  `RuntimeError`; non-structural list replacement does not invalidate.
- No user-defined `__iter__`/`__next__` (no user objects yet).
- **Evidence:** `runtime/IteratorValue.java`, `runtime/ListIterator.java`,
  `runtime/DictIterator.java`, `runtime/vm/VmGenerator.java`,
  `runtime/vm/VmExecutionContext.java` (`GET_ITER`, `FOR_ITER`),
  `CollectionVmTest.java`, and `GeneratorRuntimeTest.java` iteration tests.

### 2.9 Slicing — **MISSING (deferred)**

- `GET_SLICE`/`BUILD_SLICE` opcodes are defined in PBC v1.0, but the spec marks
  the *list-slice contract* as **"planned"** — its semantics are not finalized.
  Per the L1 rule against inventing ambiguous opcode semantics, slicing is
  **deferred** to a later milestone. See [collections.md](collections.md) §8 and
  [bytecode-evolution.md](bytecode-evolution.md).
- **Evidence:** `runtime/pbc/PbcOpcode.java`, `docs/runtime/bytecode-specification.md`
  (GET_SLICE: "planned list-slice contract").

### 2.10 Exceptions — **IMPLEMENTED (supported subset)**

- `try/except/else/finally`, typed handlers, `except Type as name`, bare
  `except`, and expression `raise` are fully supported end-to-end
  (`Parser.parseTry`, `parseRaise`; `CompilerEngine.emitTry` builds
  `SETUP_EXCEPT`/`SETUP_FINALLY` exception tables; the VM dispatches via
  `VmExceptionRegion`).
- A full exception hierarchy exists (`GuestExceptionType`: BaseException →
  Exception → {RuntimeError, TypeError, ValueError, NameError →
  UnboundLocalError, ZeroDivisionError, OverflowError, IndexError, KeyError,
  ImportError, PermissionError, MemoryError, RecursionError, StopIteration};
  plus non-catchable `CancelledError`). `matches()` implements subclass
  matching.
- **Limitations:** bare `raise` is rejected; no user-defined exception classes;
  no exception groups; `finally` semantics follow the PBC v1.0 region model.
- **Evidence:** `runtime/GuestExceptionType.java`, `runtime/GuestExceptionValue.java`,
  `runtime/vm/VmExceptionRegion.java`, `runtime/vm/VmExecutionContext.java`
  (`dispatchException`, `raise`, `endFinally`).

### 2.11 Modules (import and namespace behavior) — **PARTIAL / SPECIFICATION ONLY for user modules**

- **No `import`/`from` statement.** The lexer produces `IMPORT`/`FROM`/`AS`
  tokens but the parser rejects them.
- **Device namespaces are reachable without import:** the `powerup` builtin
  yields a `VmModuleValue`; `LOAD_ATTR` resolves `powerup.<submodule>` and
  `powerup.<module>.<function>` through the capability-checked device bridge
  (`VmExecutionContext.loadBuiltin`, `LOAD_ATTR`). `IMPORT_MODULE` opcode
  exists but throws `MODULE_IMPORT_UNAVAILABLE`.
- **User module system:** specification only. The PBC format has
  `ModuleRequirement` records and `PbcModuleRegistration`, but there is no
  loader/registry for user modules.
- **Evidence:** `language/Parser.java`, `runtime/vm/VmModuleValue.java`,
  `runtime/device/DeviceVmBridge.java`, `runtime/pbc/PbcModule.java`
  (`ModuleRequirement`).

### 2.12 Classes (constructors, methods, attributes) — **IMPLEMENTED (approved subset)**

- Class declarations, declared fields, class attributes, instance/static
  methods, properties, explicit read-only `self`, construction, and guest
  attribute access are implemented through the canonical AST → PBC V2 → VM
  pipeline. Multiple inheritance, dynamic attributes, and OOP checkpoint
  restoration remain deferred.
- **Evidence:** `language/ast/Ast.java`, `runtime/vm/VmClassValue.java`,
  `VmObjectValue.java`, `VmBoundMethodValue.java`, `VmSuperProxyValue.java`,
  `OopStage4Test.java`; see [oop.md](oop.md).

### 2.13 Inheritance — **IMPLEMENTED (single inheritance only)**

- Deterministic linear MRO, overriding, polymorphic dispatch, constructor
  chaining, and restricted `super()` proxies are implemented. Multiple
  inheritance/C3 and cross-module inheritance remain deferred; see
  [oop.md](oop.md) §6.4.

### 2.14 Closures (lexical capture) — **IMPLEMENTED**

- The `NameResolver` performs full free-variable/capture analysis
  (`registerCapture`, `freeVariables`, `capturedSymbols`). The compiler emits
  `LOAD_CELL`/`STORE_CELL`/`LOAD_FREE` and records `CellSlot`/`FreeVariable`
  metadata. The VM implements `VmClosure`, `VmCell`, and `VmCaptureEnvironment`
  with depth-based capture-chain resolution (`VmFrame.loadFree`).
- Nested functions capture enclosing locals correctly; captured variables become
  heap cells.
- **Evidence:** `language/NameResolver.java`, `compiler/CompilerEngine.java`
  (`buildFreeMetadata`, `buildLocalMetadata`), `runtime/vm/VmClosure.java`,
  `runtime/vm/VmCell.java`, `runtime/vm/VmCaptureEnvironment.java`.

### 2.15 Generators (yield and resumable execution) — **PARTIAL (source-to-VM implemented; checkpoint/cross-module/static proofs pending)**

- The frontend implements statement `yield` / `yield expression`, immutable
  `YieldStatement` nodes with source locations, and per-function generator
  classification through `GeneratorAnalysis`. Nested function bodies are excluded
  from the enclosing function's classification; module and lambda yield are rejected.
- V2-only `YIELD_VALUE = 0x92` is decoded and verified with `[value] -> []` stack
  semantics. `PbcVerificationResult` exposes generator function IDs derived from
  each function's own verified instructions. V1 decoding rejects `0x92`; scheduler
  `YIELD = 0x90` is unchanged.
- Source-compiled generator modules and verified V2 fixtures execute lazy
  generator objects with `CREATED`, `RUNNING`, `SUSPENDED`, `COMPLETED`, `FAILED`,
  and `CLOSED` states. `next`, `iter`, and `close` are implemented; `hasNext()` is
  non-speculative. Private frames preserve instruction pointers, operand stacks,
  locals, captures, exception regions, and pending `finally` actions across yields.
- The runtime enforces 64 suspended generators and 64 nested generator drivers,
  shares the instruction budget across yields, integrates with scheduler pauses,
  and performs resource-only GC cleanup without running guest `finally` code.
- **Limitations:** generator-containing source modules compile to V2 and execute
  through the full source-to-VM path. Advanced function and OOP source paths are
  also implemented; unrelated compiler-wide V2 output, V2 checkpoint restoration,
  cross-module execution, and static proof of every non-`None` generator return
  remain pending. See [generators.md](generators.md).
- **Evidence:** `language/ast/Ast.java`, `language/ast/GeneratorAnalysis.java`,
  `language/Parser.java`, `language/Validator.java`, `language/NameResolver.java`,
  `runtime/pbc/PbcOpcode.java`, `runtime/pbc/PbcVerifier.java`,
  `runtime/vm/VmGenerator.java`, `runtime/vm/VmGeneratorRuntime.java`,
  `runtime/vm/VmExecutionContext.java`, `GeneratorFrontendTest.java`,
  `PbcGeneratorVerifierTest.java`, `GeneratorRuntimeTest.java`, and
  `GeneratorSourceIntegrationTest.java`.

### 2.16 Decorators — **MISSING**

- `@` is lexed (`AT`) but rejected by the parser; no decorator AST or semantics.
- **Evidence:** `language/TokenType.java` (`AT`), `language/Parser.java`.

### 2.17 Type annotations — **IMPLEMENTED (Stage 6)**

- Optional type annotations: parameters, return types, variable declarations
- Static type checker connected to the compilation path (`CompilerEngine`)
- Runtime enforcement at function boundaries (params, returns) and for
  module-level annotated globals
- Union types (`A | B`), nullable types (`T | None`), collections
  (`list[T]`, `dict[K, V]`), class references
- PBC optional sections: `SECTION_TYPES` (0x0103) for function types,
  `SECTION_GLOBAL_TYPES` (0x0104) for global variable types
- Dynamic-by-default: unannotated code has no runtime overhead
- **Evidence:** `language/types/TypeChecker.java`, `language/types/TypeDescriptor.java`,
  `runtime/pbc/TypeMetadata.java`, `runtime/pbc/GlobalTypeMetadata.java`,
  `runtime/vm/VmExecutionContext.java` (validateArgumentTypes, validateReturnType,
  storeGlobal type check)

### 2.18 Generics — **MISSING**

- No implementation.

### 2.19 Pattern matching — **MISSING**

- No `match` statement or structural pattern syntax.

### 2.20 Async / await — **IMPLEMENTED (cooperative V2 runtime)**

- `async def`, `await`, `spawn(task)`, and `cancel(task)` are implemented through
  the AST/parser, validator, name resolver, compiler, PBC V2 verifier, and VM.
  Async calls are lazy until spawned or awaited; tasks support suspension,
  resumption, results, failure propagation, multiple waiters, cancellation,
  dependency-cycle detection, and bounded cooperative dispatch.
- The runtime preserves frames, operand stacks, closures, exception regions,
  and pending `finally` actions. It enforces task/queue/waiter limits, per-task
  instruction budgets, existing memory limits, and GC tracing. Host sessions
  expose bounded slices and task cancellation. Execution is not preemptive or
  parallel, and async V2 checkpoint persistence remains unsupported.
- **Evidence:** `language/Parser.java`, `runtime/vm/VmAsyncRuntime.java`,
  `runtime/vm/VmTask.java`, `runtime/vm/VmExecutionSession.java`, and
  `AsyncRuntimeTest.java`. See [the async specification](../runtime/async-specification.md).

### 2.21 File I/O — **IMPLEMENTED (synchronous confined text API)**

- The `powerup.file` device namespace provides `open`, `read`, `write`, `close`,
  `flush`, `seek`, `tell`, directory, and metadata operations through the
  existing capability-checked `powerup` builtin pipeline. Modes `r`, `w`, `a`,
  `r+`, `w+`, and `a+` support UTF-8 text with code-point positions and
  task-owned opaque handles. Paths are confined to each program's virtual
  `/data` subtree; host paths and traversal are rejected.
- Writes use generation-checked atomic storage replacement. Handle, work,
  memory, operation, per-program, and whole-backend quotas are bounded.
  Open handles block checkpoints and are released on task/session shutdown.
- This is synchronous text I/O only. Binary buffers and asynchronous file I/O
  remain deferred; there is no new language syntax, opcode, or PBC section.
- **Evidence:** `runtime/device/DeviceApis.java` (`powerup.file.*`),
  `runtime/device/DeviceFileSession.java`,
  `runtime/device/StorageDeviceAdapter.java`, `runtime/storage/`, and
  `GuestFileApiTest.java`. See [the virtual filesystem contract](../runtime/virtual-filesystem.md).

### 2.22 Serialization (safe persistence) — **IMPLEMENTED (format level)**

- PBC binary codec (encode/decode with CRC32, canonical ordering)
  (`runtime/pbc/PbcCodec.java`, `PbcEncoder.java`, `PbcDecoder.java`).
- VM and scheduler checkpoint persistence (`VmCheckpointCodec`,
  `SchedulerCheckpoint`) and OS package codec (`OsPackageCodec`) are
  implemented and versioned. Deserialization is validated (malformed input is
  rejected by the verifier/codec).
- **Evidence:** `runtime/pbc/PbcCodec.java`, `runtime/vm/VmCheckpointCodec.java`,
  `runtime/scheduler/SchedulerCheckpoint.java`, `runtime/computer/os/OsPackageCodec.java`.

### 2.23 Standard library — **PARTIAL (Stage 7 native stdlib implemented)**

- **Builtins:** `int`, `iter`, `len`, `next`, `close`, `range`, `print`, plus exception
  constructors (`Exception`, `RuntimeError`, `TypeError`, …)
  (`runtime/vm/VmBuiltin.java` `SUPPORTED`, `VmBuiltins.java`).
- **Native standard library (Stage 7):** 7 modules implemented as native
  providers and registered in the production default registry
  (`NativeRegistries.createDefault()`):
  - `math` — constants (pi, e, tau) and functions (sqrt, floor, ceil, trunc,
    abs, fabs, pow, exp, log, log10, sin, cos, tan, asin, acos, atan, atan2,
    degrees, radians, isfinite, isnan, isinf, gcd, lcm, factorial)
  - `string` — upper, lower, capitalize, title, strip, lstrip, rstrip,
    startswith, endswith, find, rfind, count, replace, split, join,
    isalpha, isdigit, isalnum, isspace, center, ljust, rjust
  - `json` — loads, dumps (bounded parser/serializer, max depth 64,
    max input 1M chars, work-budget consumption during parse/serialize)
  - `random` — seed, random, randint, randrange, choice, choices, shuffle
    (in-place mutation), sample, uniform (deterministic PRNG, overflow-safe
    range arithmetic via BigInteger + unbiased nextLong(bound))
  - `statistics` — mean, median, median_low, median_high, mode, multimode,
    variance, pvariance, stdev, pstdev
  - `itertools` — count (unbounded), cycle (guest ListValue cache with
    GC reference tracking), repeat, chain, islice, enumerate, zip_longest
    (lazy native iterators with GC-traced references; positional fillvalue
    convention: last non-iterable arg with ≥2 args is the fillvalue)
  - `collections` — counter (as DictValue, with counter_get for zero-on-missing),
    deque operations (append, appendleft, pop, popleft, clear, extend, extendleft)
- **Deferred (architectural blockers):**
  - `itertools.takewhile`/`dropwhile` — require synchronous guest predicate
    invocation from native iterator next(); the VM has no nested execution
    loop (re-entering step() during a native call would violate the
    GC-between-instructions guarantee). Evidence: VmExecutionContext.step()
    → ITER_NEXT opcode → iterator.next() → needs invokeClosure() which
    pushes frames via the main loop. Smallest future change: synchronous
    call API in NativeCallContext, or guest-source generator implementation.
  - `collections.defaultdict` — same blocker (factory callable semantics)
  - `deque` maxlen — ListValue has no per-instance metadata
- **Device API modules:** `powerup.system`, `powerup.time`, `powerup.energy`,
  `powerup.machine`, `powerup.sensor`, `powerup.robot`, `powerup.network`,
  `powerup.storage` and synchronous `powerup.file` (capability-gated) —
  `runtime/device/DeviceApis.java`.
- **OS package manager:** `OsPackageStore`, `OsInstallationManager`,
  `OsBuiltinPackageProvider` provide a minimal package store
  (`runtime/computer/os/`).
- **Evidence:** `runtime/vm/VmBuiltins.java`, `runtime/vm/*ModuleProvider.java`,
  `runtime/vm/NativeRegistries.java`, `runtime/vm/NativeIteratorValue.java`,
  `runtime/device/DeviceApis.java`, `StandardLibraryTest.java`,
  `NativeMemoryGcIntegrationTest.java`.

### 2.24 Debugging (source maps and execution inspection) — **PARTIAL**

- **Source locations everywhere:** every `Token` and AST `Node` carries a
  `SourceLocation` (offset/line/column); every diagnostics stage reports
  line/column/offset (`SourceCompiler` aggregates per-stage diagnostics).
- **VM diagnostics** carry `functionId` + bytecode `offset`
  (`VmDiagnostic`), and exception origins are tracked (`VmExceptionOrigin`).
- **Missing:** PBC v1.0 has **no source-map section**, no debugger, no
  breakpoint/step API, and no execution-inspection surface beyond
  `globalsSnapshot()`.
- **Evidence:** `language/SourceLocation.java`, `runtime/computer/SourceCompiler.java`,
  `runtime/vm/VmDiagnostic.java`, `runtime/pbc/PbcModule.java` (no source-map section).

---

## 3. Summary counts

Features are counted by their **dominant** classification; split capabilities
are noted in the per-feature rows. *Updated through the Stage 4 OOP source
implementation and advanced function source binding.*

| Classification | Count | Features |
|---|---|---|
| IMPLEMENTED | 12 | Conditions; Loops; Functions (approved subset); Recursion; Exceptions (supported subset); Closures; Classes (approved subset); Single inheritance; Collections (list + dict); Serialization (format level); Type annotations (Stage 6); Async/await (cooperative V2 runtime) |
| PARTIAL | 8 | Variables/constants; Expressions; Iteration (generators remain partial); Modules (device namespace only); File I/O; Standard library; Debugging; Generators |
| SPECIFICATION ONLY | 1 | User module system (format records exist; no loader) |
| MISSING | 4 | Slicing; Decorators; Generics; Pattern matching |

> The per-feature notes in §2 are authoritative. Classes and single inheritance
> are implemented only for the approved Stage 4 subset; deferred capabilities
> are not implied by the counts.

---

## 4. Structural findings

1. **Collection opcodes were dead code — now resolved (L1).** `BUILD_LIST`,
   `BUILD_DICT`, `GET_ITEM`, and `SET_ITEM` are defined in PBC v1.0 and are now
   **implemented in the VM and emitted by the compiler**, making lists and
   dictionaries reachable from source. `APPEND_LIST`, `REMOVE_ITEM`,
   `GET_SLICE`, and `BUILD_SLICE` remain defined-but-unimplemented (deferred;
   see [collections.md](collections.md) §8).
2. **The parser is a deliberately small subset.** Classes, lambdas, generators,
   and advanced function binding are implemented; many other tokens (imports,
   global/nonlocal, assert, del, with, decorators, and annotations) remain
   rejected. The token set is ahead of the grammar.
3. **The pipeline is linear and single.** Lexer → Parser → AST → Validator →
   NameResolver → Compiler → PBC → Verifier → VM → Scheduler. There is no
   semantic-analysis, type-analysis, IR, or optimization stage yet — and none
   should be added as a competing pipeline.
4. **Blueprint already funnels into the same AST.** `BlueprintAstGenerator`
   produces an `Ast.Program`, so the visual frontend shares the canonical
   pipeline rather than defining a second language.
5. **Security is capability-based and default-deny**, with 8 device capabilities
   and explicit resource budgets — a sound foundation to preserve.
