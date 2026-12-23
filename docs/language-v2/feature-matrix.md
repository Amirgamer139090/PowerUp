# Language v2 — Evidence-Based Feature Matrix

> **Status:** architecture audit updated through the Stage 3 generator runtime
> foundation and source-to-VM V2 compiler path for generator-containing modules.
> The Stage 4 OOP package is **SPECIFICATION ONLY** and has no production source
> implementation.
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

- **Assignment (identifier targets only).** `Parser.parseIdentifierStatement()`
  accepts `name = expr`; any other assignment target (attribute, subscript,
  tuple) is rejected (`"Only plain identifier assignment is supported."`,
  `"Assignment targets must be identifiers."`). Augmented assignment
  (`+=`, `-=`, …) and walrus (`:=`) are lexed but rejected
  (`Parser.isAssignmentOperator`).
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

### 2.5 Functions — **PARTIAL (positional source + V2 runtime binding)**

- `def name(params):` with **positional parameters only**; `return [expr]`.
  Functions are first-class values (`MAKE_FUNCTION` → `VmClosure`) and callable
  (`CALL`) — verified by dedicated tests.
- **Lambda expressions** (`lambda params: expr`) are **implemented (L2)**:
  desugared into a synthetic `FunctionDefinition` and compiled through the
  existing function pipeline. See [functions.md](functions.md).
- **V2 runtime binding (L2.7):** verified V2 modules support default parameter
  values, keyword arguments, `*args`, and `**kwargs` through dense signatures,
  `CALL_V2`, closure default arrays, and the centralized binder. The normal
  compiler still emits PBC v1.0 and does not lower the advanced source syntax;
  therefore the source-level feature remains **PARTIAL**, not IMPLEMENTED.
  See [functions.md](functions.md) §6, [pbc-v2-design.md](pbc-v2-design.md) §16,
  and [pbc-v2-audit.md](pbc-v2-audit.md).
- **Evidence:** `language/Parser.java` (`parseFunctionDefinition`,
  `parseLambda`), `language/ast/Ast.java` (`FunctionDefinition`,
  `LambdaExpression`), `compiler/CompilerEngine.java`,
  `runtime/vm/VmExecutionContext.java` (`call`, `invokeClosure`),
  `runtime/vm/VmArgumentBinder.java`, `runtime/vm/VmClosure.java`,
  `FunctionSemanticsTest.java`, `PbcV2RuntimeTest.java`.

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

### 2.12 Classes (constructors, methods, attributes) — **SPECIFICATION ONLY**

- `class` is lexed but rejected by the parser. There is no `ClassDefinition`
  AST node, no object value kind, no method dispatch, and no attribute
  storage on user objects. `LOAD_ATTR` only resolves module/device attributes.
- The Stage 4 language/runtime/PBC design is documented in [oop.md](oop.md),
  [oop-runtime.md](oop-runtime.md), and [oop-pbc-v2.md](oop-pbc-v2.md). It is
  not implemented and no OOP tests exist yet.
- **Evidence:** `language/TokenType.java` (`CLASS`), `language/Parser.java`
  (`parseStatement` rejects `CLASS`), `runtime/ValueKind.java`.

### 2.13 Inheritance — **SPECIFICATION ONLY**

- No implementation of any kind. The proposed single-inheritance MRO and
  multiple-inheritance deferral are design-only; see [oop.md](oop.md) §6.4.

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
  through the full source-to-VM path, but compiler-wide V2 output for other
  features, V2 checkpoint restoration, cross-module execution, and static proof
  of every non-`None` generator return remain pending. See
  [generators.md](generators.md).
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

### 2.17 Type annotations — **MISSING**

- `->` is lexed (`ARROW`) but there is no annotation syntax, no type checker,
  and no static analysis stage. The language is dynamically typed today.
- **Evidence:** `language/TokenType.java` (`ARROW`), `language/Parser.java`.

### 2.18 Generics — **MISSING**

- No implementation.

### 2.19 Pattern matching — **MISSING**

- No `match` statement or structural pattern syntax.

### 2.20 Async / await — **MISSING (language) / PARTIAL (host scheduler)**

- `async`/`await` are rejected as soft keywords (`Parser.rejectUnsupportedSoftKeyword`).
  There is no language-level async/await.
- **However**, the **host-driven cooperative scheduler is implemented**
  (`runtime/scheduler/Scheduler.java`): tasks, ready queue, wait/cancel,
  per-quantum instruction budgets, and checkpoint/restore. The VM supports
  incremental execution (`runSlice`) and cooperative `YIELD` for verified PBC.
  So the *concurrency substrate* exists; the *language surface* does not.
- **Evidence:** `language/Parser.java`, `runtime/scheduler/Scheduler.java`,
  `runtime/vm/VmExecutionSession.java`.

### 2.21 File I/O — **PARTIAL (capability-mediated, no `open()`)**

- A virtual filesystem and storage backend exist (`runtime/storage/`,
  `ComputerStorageBackend`), and the `powerup.storage` device API exposes
  `read`/`write`/`delete`/`list` through the capability layer. But there is no
  `open()` builtin and no file-I/O syntax; all storage access is mediated by
  the `powerup.storage.*` device functions and gated by the `STORAGE`
  capability.
- **Evidence:** `runtime/device/DeviceApis.java` (`powerup.storage.*`),
  `runtime/device/StorageDeviceAdapter.java`, `runtime/storage/`.

### 2.22 Serialization (safe persistence) — **IMPLEMENTED (format level)**

- PBC binary codec (encode/decode with CRC32, canonical ordering)
  (`runtime/pbc/PbcCodec.java`, `PbcEncoder.java`, `PbcDecoder.java`).
- VM and scheduler checkpoint persistence (`VmCheckpointCodec`,
  `SchedulerCheckpoint`) and OS package codec (`OsPackageCodec`) are
  implemented and versioned. Deserialization is validated (malformed input is
  rejected by the verifier/codec).
- **Evidence:** `runtime/pbc/PbcCodec.java`, `runtime/vm/VmCheckpointCodec.java`,
  `runtime/scheduler/SchedulerCheckpoint.java`, `runtime/computer/os/OsPackageCodec.java`.

### 2.23 Standard library — **PARTIAL**

- **Builtins:** `int`, `iter`, `len`, `next`, `close`, `range`, `print`, plus exception
  constructors (`Exception`, `RuntimeError`, `TypeError`, …)
  (`runtime/vm/VmBuiltin.java` `SUPPORTED`, `VmBuiltins.java`).
- **Device API modules:** `powerup.system`, `powerup.time`, `powerup.energy`,
  `powerup.machine`, `powerup.sensor`, `powerup.robot`, `powerup.network`,
  `powerup.storage` (~80 operations, capability-gated) —
  `runtime/device/DeviceApis.java`.
- **OS package manager:** `OsPackageStore`, `OsInstallationManager`,
  `OsBuiltinPackageProvider` provide a minimal package store
  (`runtime/computer/os/`).
- **Missing:** a general standard library (math, string methods, collections
  API, os/process, etc.). String has no method surface; lists/dicts have no
  methods.
- **Evidence:** `runtime/vm/VmBuiltins.java`, `runtime/device/DeviceApis.java`,
  `runtime/computer/os/`.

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

Features are counted by their **strongest** classification; features that are
partial on one axis and missing on another are listed once under their dominant
status, with the split noted. *Updated through the Stage 3 source-to-VM generator path and the Stage 4 OOP design package. The Functions row remains PARTIAL because advanced V2 source syntax is not compiler-emitted, generators are PARTIAL because checkpoints, cross-module execution, and stronger static proofs remain gated, and Classes/Inheritance are SPECIFICATION ONLY because Stage 4 has no production implementation.*

| Classification | Count | Features |
|---|---|---|
| IMPLEMENTED | 9 | Conditions; Loops; Recursion; Exceptions (supported subset); Closures; Serialization (format level); **Collections (list + dict)**; **Iteration (list + dict)**; (Variables/scope — see §2.1) |
| PARTIAL | 9 | Variables/constants; Expressions; Functions; Modules (device namespace only); Async/await (host scheduler only); File I/O (capability-mediated); Standard library; Debugging; Generators (source-to-VM implemented; checkpoint/cross-module/static proofs pending) |
| SPECIFICATION ONLY | 3 | User module system (format records exist; no loader); Classes (Stage 4 design only); Inheritance (Stage 4 design only) |
| MISSING | 6 | Slicing (deferred); Decorators; Type annotations; Generics; Pattern matching; Async/await (language surface) |

> The per-feature notes in §2 are authoritative; where a feature spans two
> classifications, both are stated in its row. Stage 4 OOP remains SPECIFICATION
> ONLY until source-level implementation and integration tests exist.

---

## 4. Structural findings

1. **Collection opcodes were dead code — now resolved (L1).** `BUILD_LIST`,
   `BUILD_DICT`, `GET_ITEM`, and `SET_ITEM` are defined in PBC v1.0 and are now
   **implemented in the VM and emitted by the compiler**, making lists and
   dictionaries reachable from source. `APPEND_LIST`, `REMOVE_ITEM`,
   `GET_SLICE`, and `BUILD_SLICE` remain defined-but-unimplemented (deferred;
   see [collections.md](collections.md) §8).
2. **The parser is a deliberately small subset.** Many tokens exist in the lexer
   (class, import, lambda, yield, global, nonlocal, assert, del, with, @, ->)
   but the parser rejects them. The token set is ahead of the grammar.
3. **The pipeline is linear and single.** Lexer → Parser → AST → Validator →
   NameResolver → Compiler → PBC → Verifier → VM → Scheduler. There is no
   semantic-analysis, type-analysis, IR, or optimization stage yet — and none
   should be added as a competing pipeline.
4. **Blueprint already funnels into the same AST.** `BlueprintAstGenerator`
   produces an `Ast.Program`, so the visual frontend shares the canonical
   pipeline rather than defining a second language.
5. **Security is capability-based and default-deny**, with 8 device capabilities
   and explicit resource budgets — a sound foundation to preserve.
