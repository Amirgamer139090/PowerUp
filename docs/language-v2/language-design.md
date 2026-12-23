# Language v2 — Language Design

> **Status:** L0 design contract. Based on the source audit in
> [feature-matrix.md](feature-matrix.md). The Stage 4 OOP design is recorded in
> [oop.md](oop.md) and is **documentation only**, not implemented. Where a
> decision is not yet settled, alternatives and a recommendation are recorded
> instead of a false certainty.

---

## 1. Language goals

Power Up! v2 should be a **general-purpose, dynamically-typed-by-default
language** that can compete with ComputerCraft/OpenComputers while offering a
more complete language, runtime, and toolchain. Goals:

- **General purpose.** Not bound to Minecraft; usable for scripting, automation,
  and standalone tools via host adapters.
- **Multi-paradigm.** Support procedural, object-oriented, and functional
  programming with coherent semantics.
- **Progressive typing.** Dynamic by default; optional type annotations and an
  optional static checker.
- **Safe by default.** Deterministic, resource-bounded, capability-based
  execution — especially inside Minecraft.
- **Extensible.** A real module/package system and standard library.
- **Toolable.** Source locations, diagnostics, and (later) debugging/IDE support.

## 2. Non-goals

- Not a clone of Python or C#. We borrow syntax familiarity but define our own
  semantics where they differ.
- Not a systems language. No manual memory management, no unsafe pointers.
- Not a replacement for the host JVM. The language core runs on a custom VM;
  the JVM is only the host platform for the Minecraft adapter.
- No gameplay changes. The language must not alter Minecraft behavior.

## 3. Syntax philosophy

- **Indentation-sensitive**, Python-like block structure (already the case).
- **Expression-oriented** where it simplifies semantics; statements where control
  flow demands it.
- **Consistent operator set.** The lexer already recognizes a full Python-like
  operator set; v2 should either implement them with clear semantics or remove
  the unused ones from the grammar to avoid dead tokens.
- **Explicit over implicit** for mutability and scope (see §5).

## 4. Type semantics

- **Dynamic by default.** Values carry runtime types (`ValueKind`); operations
  dispatch on value kind. This matches the current value model.
- **Optional annotations.** v2 adds optional type annotations (parameter and
  return) that are **checked optionally**, not enforced by default. The parser
  already lexes `->`; annotation syntax is the next grammar step.
- **No generics in v1 of the type system.** Record alternatives (structural
  vs. nominal) in the roadmap; do not design generics before the base type
  system and classes exist.
- **Numeric model.** Integers are signed 64-bit (`IntValue`); floats are
  IEEE-754 double (`FloatValue`). Overflow raises `OverflowError` (already
  implemented via `Math.*Exact`). v2 should document whether to add arbitrary
  precision integers later (recommend: defer).

## 5. Scope and name lookup

- **Lexical scoping** with four levels: local → enclosing function → module
  global → builtin. Already implemented by `NameResolver` (`ScopeKind`).
- **Closures capture lexically** (implemented). v2 keeps this.
- **Assignment semantics.** Today only plain identifier assignment is allowed.
  v2 should define: local vs. global assignment rules, `global`/`nonlocal`
  declarations (tokens exist; semantics to be defined), and augmented
  assignment desugaring.
- **No block scope** for `if`/`while`/`for` bodies today (declarations hoist to
  the enclosing function/module — see `NameResolver.collectDeclarations`).
  v2 must decide and document whether to introduce block scope (recommend:
  keep function/module scope to match current resolver and avoid breaking
  closure capture).

## 6. Function semantics

- **Positional `def` and first-class functions** are implemented and verified:
  functions are values (`VmClosure`), usable in variables, collections,
  arguments, and return positions; higher-order functions and composition work
  through the existing `MAKE_FUNCTION`/`CALL` opcodes.
- **Lambda expressions** are implemented (L2): `lambda params: expr` desugars
  into a synthetic `FunctionDefinition` and compiles through the existing
  function pipeline. Parameters are plain positional identifiers; the body is a
  single expression. See [functions.md](functions.md).
- **Closures** capture lexically; the enclosing function may mutate a captured
  variable (all closures observe it); each call gets an independent cell.
  Assignments inside a nested function hoist a local that shadows the enclosing
  variable (no `nonlocal`; read-then-write raises `UnboundLocalError`).
- **V2 runtime binding (L2.7):** verified V2 modules support default parameter
  values, keyword arguments, `*args`, and `**kwargs` through dense signatures,
  `CALL_V2`, and the centralized binder. The normal compiler still emits v1.0
  for this advanced argument syntax and does not lower it; see
  [functions.md](functions.md) §6 for semantics and limitations.

## 7. Object model direction

- **Current state:** no classes. `class` is lexed but rejected; there is no
  object value kind.
- **Stage 4 proposal (DESIGN ONLY):** [oop.md](oop.md) specifies a nominal,
  class-based model with `__init__`, declared instance fields, class attributes,
  methods/static methods/properties, explicit read-only `self`, single
  inheritance with a linear MRO, and restricted `super` proxies. Multiple
  inheritance/C3 and dynamic attributes are deferred.
- **Runtime/PBC:** [oop-runtime.md](oop-runtime.md) and
  [oop-pbc-v2.md](oop-pbc-v2.md) preserve the stack VM, centralized binder,
  managed GC, capability layer, and V1 compatibility. Existing `LOAD_ATTR`
  remains module/device-specific; new OOP operations are proposals only.
- **Recommendation:** review and approve the design before implementation; do
  not mark classes or inheritance implemented from documentation alone.

## 8. Collection semantics

- **Current state (after L1):** lists and dictionaries are **implemented and
  reachable from source** — literals, index/key reads (`GET_ITEM`), and
  index/key writes (`SET_ITEM`) compile to PBC v1.0 and execute in the VM. See
  [collections.md](collections.md) for the full implemented semantics.
- **Implemented semantics:**
  - Lists: left-to-right construction, integer indices with negative-index
    support, out-of-range → `IndexError`, non-integer index → `TypeError`,
    index replacement (no growth), reference aliasing.
  - Dicts: insertion-ordered, keys limited to int/str/bool/None (else
    `TypeError`), missing key → `KeyError`, insert (structural) vs. replace
    (non-structural), duplicate literal keys keep first position / last value.
  - Iteration over both via `GET_ITER`/`FOR_ITER`; fail-fast invalidation on
    structural dict mutation; `StopIteration` on exhaustion.
- **Deferred:** slicing (PBC v1.0 list-slice contract is "planned"), list
  growth/removal (`APPEND_LIST`/`REMOVE_ITEM` not source-reachable), string
  indexing, tuples, and sets.
- **Key principle:** the runtime value model already had the types; L1 closed
  the frontend and opcode gaps rather than redesigning the value model.

## 9. Exception semantics

- **Current state:** full try/except/else/finally with a hierarchical exception
  model (`GuestExceptionType`) and non-catchable control exceptions
  (`CancelledError`). This is a strong foundation.
- **Direction:**
  - Keep the hierarchy; add user-defined exception classes once classes exist.
  - Define bare `raise` (re-raise active exception) semantics.
  - Document `finally` interaction with `return`/`break`/`continue` (the PBC
    v1.0 region model already handles pending return/jump — preserve it).
  - Do not add exception groups in the initial exception milestone.

## 10. Module system direction

- **Current state:** no `import` statement; device namespaces reachable via the
  `powerup` builtin and capability-checked `LOAD_ATTR`. PBC has
  `ModuleRequirement` records but no user-module loader.
- **Direction:**
  - Add `import`/`from … import …` syntax and a module loader/registry.
  - Modules are named, versioned (major/minor), and declare capabilities they
    require (`ModuleRequirement.capabilityNameIndexes`).
  - Import is **allow-listed** by the device profile; unlisted modules raise
    `ImportError`/`PermissionError`.
  - Package manager (L11) builds on this module registry.

## 11. Concurrency model

- **Current state:** host-driven cooperative scheduler (`Scheduler`) with
  tasks, ready queue, wait/cancel, instruction budgets, and checkpointing. The
  VM supports incremental `runSlice` and cooperative `YIELD`; source-compiled
  generator modules and verified V2 fixtures execute synchronous generator
  suspension with shared budgets.
- **Direction:**
  - Keep **cooperative, deterministic** scheduling. No preemptive threads in
    the guest.
  - Add language-level `async`/`await` (or `spawn`/`join`) only after generators
    and the scheduler surface stabilize; map them onto the existing task model.
  - `yield`/generators use resumable frames in the verified-V2 runtime and the
    source-to-VM V2 path; checkpoint/cross-module support and stronger static
    proofs remain separately gated.

## 12. Memory and resource model

- **Current state:** `ResourceAccounting` tracks logical bytes per object;
  `ManagedHeap` performs mark-and-sweep GC with work limits; the VM enforces
  instruction, memory, collection, call-depth, and recursion budgets.
- **Direction:**
  - Keep the logical-memory model (it is device-appropriate and deterministic).
  - Distinguish **active RAM** (live VM objects) from **persistent storage**
    (files, packages, saved data) — storage is quota-managed separately.
  - Document GC pauses as bounded by `maxMarkWork`; never block the host tick.

## 13. Security boundaries

- **Default-deny, capability-based.** The guest cannot access the host
  filesystem, processes, arbitrary network, Java reflection, or arbitrary Java
  objects. Host capabilities are granted only through explicit, audited
  adapters (`runtime/device/`).
- See [security-model.md](security-model.md) for the full audited model.

## 14. Compatibility guarantees

- **PBC v1.0 remains readable forever.** New features target PBC v2
  ([bytecode-evolution.md](bytecode-evolution.md)).
- **Source compatibility.** Language v2 is a superset of the current grammar;
  programs valid today remain valid. New syntax never reinterprets existing
  valid programs.
- **Semantic stability.** Where v2 changes a semantics (e.g. block scope), the
  change is opt-in or versioned, never silent.
