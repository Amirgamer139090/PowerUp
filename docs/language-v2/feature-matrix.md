# Language v2 — Evidence-Based Feature Matrix

> **Status:** L0 architecture audit. This matrix classifies every language feature by
> inspecting actual source code and tests — never by reading design documents alone.
> Audit base: commit `a96c102` on branch `vibe/feat/parser-ast-225498`.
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

### 2.5 Functions — **PARTIAL**

- `def name(params):` with **positional parameters only**; `return [expr]`.
  No default values, no keyword arguments, no `*args`/`**kwargs`, no
  positional-only markers, no trailing commas (`Parser.parseFunctionDefinition`,
  `parseArguments` reject variadic and keyword arguments).
- Functions are first-class values (`MAKE_FUNCTION` → `VmClosure`) and are
  callable (`CALL`).
- **Evidence:** `language/Parser.java`, `runtime/vm/VmExecutionContext.java`
  (`call`, `invokeClosure`), `runtime/vm/VmClosure.java`.

### 2.6 Recursion — **IMPLEMENTED**

- Recursion works with two independent guards: a per-function declared
  `recursionLimit` and a global call-depth limit (`VmExecutionProfile.maxCallDepth`
  default 64). Violations raise `RecursionError` / `CALL_DEPTH_EXCEEDED`
  (`VmExecutionContext.invokeClosure`).
- **Evidence:** `runtime/vm/VmExecutionContext.java`, `runtime/vm/VmExecutionProfile.java`.

### 2.7 Collections (list, tuple, dict, set) — **PARTIAL (runtime only; unreachable from source)**

- **Runtime value model is present:** `ListValue`, `DictValue`, `RangeValue`,
  and iterator types (`ListIterator`, `DictIterator`, `StringIterator`,
  `RangeIterator`) are fully implemented with identity, equality (cycle-safe),
  and resource accounting (`runtime/Values.java`, `runtime/ValueRuntime.java`).
  Builtins `len`, `iter`, `next`, `range` operate on them
  (`runtime/vm/VmBuiltins.java`).
- **But the language cannot reach them:** the parser rejects list/dict literals
  (`"List and dictionary literals are not supported."`) and has no subscript or
  slice syntax. The PBC v1.0 collection opcodes — `BUILD_LIST`, `BUILD_DICT`,
  `GET_ITEM`, `SET_ITEM`, `APPEND_LIST`, `REMOVE_ITEM`, `GET_SLICE`,
  `BUILD_SLICE` — are **defined in `PbcOpcode` but never implemented** in the
  VM `execute()` switch (they fall through to `UNSUPPORTED_OPCODE`) and never
  emitted by the compiler. Tuples and sets have no runtime value kind at all
  (`ValueKind` = NONE, BOOL, INT, FLOAT, STRING, LIST, DICT, RANGE, ITERATOR,
  REFERENCE).
- **Net effect:** collections exist as a runtime foundation and are exercised
  by host-side tests, but **no user program can construct or index one**.
- **Evidence:** `runtime/ListValue.java`, `runtime/DictValue.java`,
  `runtime/ValueKind.java`, `runtime/pbc/PbcOpcode.java`,
  `runtime/vm/VmExecutionContext.java` (`execute()`), `language/Parser.java`
  (`parsePrimary`).

### 2.8 Iteration (iterator / iterable protocols) — **PARTIAL**

- `for … in` works over natively iterable values (range, string, and — via
  host — list/dict) using the `GET_ITER`/`FOR_ITER` opcodes and the
  `IteratorValue` protocol (`runtime/IteratorValue.java`, `IterableValue.java`).
- No user-defined `__iter__`/`__next__`, no iterable protocol for user objects
  (there are no user objects yet).
- **Evidence:** `runtime/IteratorValue.java`, `runtime/IterableValue.java`,
  `runtime/vm/VmExecutionContext.java` (`GET_ITER`, `FOR_ITER`).

### 2.9 Slicing — **MISSING**

- `GET_SLICE`/`BUILD_SLICE` opcodes are defined in PBC v1.0 but not implemented
  in the VM and not producible by the parser. No slice syntax exists.
- **Evidence:** `runtime/pbc/PbcOpcode.java`, `runtime/vm/VmExecutionContext.java`,
  `language/Parser.java`.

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

### 2.12 Classes (constructors, methods, attributes) — **MISSING**

- `class` is lexed but rejected by the parser. There is no `ClassDefinition`
  AST node, no object value kind, no method dispatch, and no attribute
  storage on user objects. `LOAD_ATTR` only resolves module/device attributes.
- **Evidence:** `language/TokenType.java` (`CLASS`), `language/Parser.java`
  (`parseStatement` rejects `CLASS`), `runtime/ValueKind.java`.

### 2.13 Inheritance — **MISSING**

- No implementation of any kind.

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

### 2.15 Generators (yield and resumable execution) — **MISSING (language) / PARTIAL (opcode)**

- `yield` is lexed but rejected by the parser; there is no generator AST or
  function flag. The `YIELD` opcode exists in PBC v1.0 and the VM can suspend
  on it **only** in scheduler-controlled sessions (`schedulerControlled`), but
  no source-level path reaches it.
- **Evidence:** `language/Parser.java` (`YIELD` rejected), `runtime/pbc/PbcOpcode.java`
  (`YIELD`), `runtime/vm/VmExecutionContext.java` (`YIELD`).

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

- **Builtins:** `int`, `iter`, `len`, `next`, `range`, `print`, plus exception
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
partial on one axis and missing on another (e.g. collections have a runtime but
no syntax; generators have an opcode but no language surface) are listed once
under their dominant status, with the split noted.

| Classification | Count | Features |
|---|---|---|
| IMPLEMENTED | 6 | Conditions; Loops; Recursion; Exceptions (supported subset); Closures; Serialization (format level) |
| PARTIAL | 10 | Variables/constants; Expressions; Functions; Collections (runtime only, no syntax); Iteration; Modules (device namespace only); Async/await (host scheduler only); File I/O (capability-mediated); Standard library; Debugging |
| SPECIFICATION ONLY | 1 | User module system (format records exist; no loader) |
| MISSING | 9 | Slicing; Classes; Inheritance; Generators (language surface); Decorators; Type annotations; Generics; Pattern matching; Async/await (language surface) |

> The per-feature notes in §2 are authoritative; where a feature spans two
> classifications, both are stated in its row.

---

## 4. Critical structural findings

1. **Collection opcodes are dead code in the VM.** `BUILD_LIST`, `BUILD_DICT`,
   `GET_ITEM`, `SET_ITEM`, `APPEND_LIST`, `REMOVE_ITEM`, `GET_SLICE`,
   `BUILD_SLICE` are defined in PBC v1.0 but never executed. The runtime value
   model for collections is real and tested, but unreachable from source. This
   is the single largest gap between the bytecode spec and the language.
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
