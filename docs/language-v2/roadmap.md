# Language v2 — Implementation Roadmap

> **Status:** L0 plan with implementation history through L2.8, L3.0 generator
> design, L3.1 frontend/verifier foundation, the Stage 3 generator runtime
> foundation, and the source-to-VM V2 compiler path for generator-containing
> modules. **No dates are estimated.** Ordinary source remains PBC v1.0; verified
> V2 fixtures and source tests execute lazy generators, suspension, iteration,
> close, GC, scheduler integration, and limits. Compiler-wide V2 emission for
> other features, cross-module loading, and V2 checkpoint restore remain gated
> follow-up work. The Stage 3 final acceptance audit is **CONDITIONALLY ACCEPTED**
> after targeted hardening; the remaining limitations are explicitly non-blocking
> for this stage and are documented in [generators.md](generators.md). Stage 4
> OOP and advanced function source binding are implemented for their approved
> subsets; deferred capabilities remain listed in [oop.md](oop.md).

---

## 1. Design principles for the roadmap

- **Front end and runtime land together.** A grammar feature is not "done"
  until its parser, AST, compiler lowering, VM opcode/runtime support, and
  tests all exist.
- **One pipeline.** Blueprint and textual source share the AST → PBC → VM path.
- **PBC v1.0 frozen.** New features target v2; v1.0 stays readable.
- **Security first.** Every milestone re-checks the capability and resource
  boundaries.
- **Collections before classes.** The runtime value model for collections
  already exists; closing that gap unblocks the most programs and is a
  prerequisite for objects.

---

## 2. Milestone dependency graph

```text
L1 Control Flow & Collections (foundation)
  ├─ L2 Advanced Functions, Closures, Recursion
  │     └─ L2.5 PBC v2 Architecture & Migration Design (docs only)
  │           └─ L2.6 PBC v2 Design Review & Final Decisions (docs only)
  │                 └─ L2.7 PBC v2 Runtime Foundation (Phase A)
  │                       └─ L2.8 Independent PBC V2 Audit & Hardening
  │                             ├─ (compiler migration and remaining runtime gates)
  │                             └─ L3.0 Generator Architecture & Design (docs only)
  │                                   └─ L3.1–L3.6 Generator implementation
  ├─ L10 Virtual File I/O & Serialization (storage APIs)
  └─ L12 Debugging & Diagnostics (source maps)
        └─ L3.1–L3.6 Generator implementation (after L3.0)
              └─ L9 Async/Await & Concurrency
                    └─ L4 Object-Oriented Programming
                          └─ L5 Modules & Imports
                                └─ L11 Package Manager
                                      └─ L7 Standard Library
                                            └─ L6 Type Annotations & Analysis
                                                  └─ L8 Advanced Features
                                                        └─ L13 IDE Integration
                                                              └─ L14 Standalone Runtime & CLI
                                                                    └─ L15 Compatibility, Benchmarking, Final Validation
```

> Some edges are soft (e.g. L7 stdlib can grow incrementally). The graph shows
> the **critical path**; independent tracks (debugging, file I/O) can proceed in
> parallel once their foundations exist. **L2.5/L2.6 are documentation-only
> design and review milestones**; L2.7 implements their approved Phase A runtime
> foundation, L2.8 independently audits and hardens it, and L3.0 records the
> generator architecture design. Later PBC-v2 features (L3.1–L3.6, L4, L9,
> compiler migration, module loading, and checkpoint extension) remain gated on
> their own milestones and owner approvals.

---

## 3. Milestones

### L1 — Control Flow and Collections (foundation) — **COMPLETE**
- **Scope (delivered):** Implemented the collection opcodes in the VM
  (`BUILD_LIST`, `BUILD_DICT`, `GET_ITEM`, `SET_ITEM`); added list/dict literal,
  subscript read, and subscript write syntax; iteration over lists and dicts
  works via the existing `GET_ITER`/`FOR_ITER`. See
  [collections.md](collections.md) for the implemented semantics.
- **Deferred from L1:** slicing (PBC v1.0 list-slice contract is "planned"),
  list growth/removal (`APPEND_LIST`/`REMOVE_ITEM` not source-reachable),
  tuples, and sets.
- **Dependencies:** none (built on the audited base).
- **Expected modules (changed):** `runtime/vm/VmExecutionContext.java`,
  `language/ast/Ast.java`, `language/Parser.java`, `language/NameResolver.java`,
  `language/Validator.java`, `compiler/CompilerEngine.java`.
- **Test strategy (delivered):** 82 new tests across parser, compiler/verifier,
  and VM/integration — construction, access/mutation, iteration, error
  propagation, resource limits, GC, and a full-pipeline integration test.
  All 737 JDK-only tests pass.
- **Compatibility:** PBC v1.0 (opcodes already reserved); no format change;
  existing v1.0 programs unaffected.
- **Security:** collection size/memory budgets enforced; hard failures on
  exhaustion; no host-memory escape.
- **Acceptance (met):** `x = [1,2,3]; y = x[0]; x[1] = 9` compiles and runs;
  dict insert/lookup/replace works; iteration and guest exceptions verified.

### L2 — Advanced Functions, Closures, Lambda (implemented; advanced source binding completed in Stage 4)
- **Delivered (L2):** lambda expressions implemented (v1.0-compatible, via
  synthetic `FunctionDefinition`); first-class functions, higher-order
  functions, closures, recursion, and composition verified with dedicated tests
  and documented semantics (including the hoisting / no-`nonlocal` scoping
  rule). See [functions.md](functions.md).
- **L2.7 runtime and Stage 4 source delivery:** verified V2 modules support
  default parameter values, keyword arguments, `*args`, and `**kwargs`; Stage 4
  also lowers those forms and call expansions from source. Modules using only
  the original subset remain V1; see [functions.md](functions.md) §6 and
  [pbc-v2-design.md](pbc-v2-design.md) §16.
- **Dependencies:** L1.
- **Test strategy (delivered):** 37 new tests (lambda parser + function
  semantics: first-class, higher-order, lambda, closures, composition, GC).
  All 774 JDK-only tests pass.
- **Compatibility:** PBC v1.0 unchanged; no format or opcode changes.
- **Acceptance:** `lambda x: x * 2` compiles and runs, captures lexically, and
  nests; first-class/higher-order/closure semantics are verified. Advanced
  argument binding is implemented in verified V2 runtime fixtures and lowered
  from source for the documented subset.

### L2.5 — PBC v2 Architecture & Migration Design — **COMPLETE (design only)**
- **Scope:** documentation-only specification of a backward-compatible PBC v2
  (`0x0200`): header/versioning and dispatch, function signature layout
  (defaults, keyword-only, `*args`, `**kwargs`), default-evaluation semantics,
  `CALL_V2` encoding, verifier and security requirements, runtime/compiler
  change architecture, compatibility guarantees, migration strategy, and test
  strategy. **No executable code, opcode, or format is changed.**
- **Dependencies:** L2 (confirmed the exact v1.0 incompatibilities).
- **Deliverable:** [pbc-v2-design.md](pbc-v2-design.md) plus updates to
  `bytecode-evolution.md`, `functions.md`, and `README.md`.
- **Compatibility:** PBC v1.0 unchanged and permanently supported. This milestone
  was design-only; L2.7 subsequently implemented its approved Phase A runtime
  foundation.
- **Acceptance:** the design doc covers all required sections and every
  proposal is evidence-based against the v1.0 source. **Implementation of PBC
  v2 is gated on owner approval.** L2.6 reviewed and resolved the initial
  open questions; see the decisions and remaining risks in the design doc.

### L2.6 — PBC v2 Design Review & Final Architecture Decisions — **COMPLETE (design only)**
- **Scope:** source-level review of the L2.5 proposal; exact container and
  section rules, signature and CALL_V2 schemas, opcode necessity, independent
  format/language versions, cross-version adapters, default/GC semantics, and
  checkpoint compatibility. **No executable code or format is changed.**
- **Dependencies:** L2.5.
- **Deliverable:** reviewed [pbc-v2-design.md](pbc-v2-design.md) and updated
  cross-references in `bytecode-evolution.md`, `functions.md`, and `README.md`.
- **Key decisions:** preserve sections 7–8; use high sections `0x0100`/`0x0101`;
  reuse `MAKE_FUNCTION` (no `MAKE_FUNCTION_V2`); retain `CALL_V2` only for the
  demonstrated keyword/expansion need; preserve positional `parameterCount`;
  use independent language versions and exact checkpoint identity.
- **Compatibility:** PBC v1.0 remains byte-for-byte supported. This milestone
  was design-only; L2.7 subsequently implemented the approved Phase A foundation.
- **Acceptance:** all nine L2.6 investigations are answered with source
  evidence, and remaining implementation risks are explicit. L3 has not started.

### L2.7 — PBC v2 Runtime Foundation — **PHASE A IMPLEMENTED WITH LIMITATIONS**
- **Scope (delivered):** explicit V1/V2 format dispatch; V2 sections `0x0100`
  and `0x0101`; signature and call-descriptor validation; reused `MAKE_FUNCTION`;
  `CALL_V2`; centralized guest argument binding; closure defaults and GC roots;
  legacy/host adapters; explicit V2 checkpoint refusal.
- **Dependencies:** approved L2.6 architecture and L2 function runtime.
- **Deliverable:** production PBC/VM changes plus V2 fixture and verifier/VM
  tests. At the L2.7 baseline the normal compiler remained on PBC v1.0 and
  test-only builders constructed V2 modules; the later Stage 3 generator path is
  documented below.
- **Compatibility:** V1 golden fixtures and the existing regression suite pass;
  V1 checkpoint version 1 is unchanged. No release or merge is performed.
- **Limitations:** foreign-module invocation is rejected until a safe module
  loader and per-module state design exists. V2 checkpoint encode/restore is
  refused with `CHECKPOINT_NOT_ELIGIBLE`. Advanced source syntax now lowers to
  V2 for the containing module; unrelated compiler-wide V2 migration remains
  deferred.
- **Acceptance:** verified V2 modules execute defaults, keywords, variadics,
  expansions, and combined signatures through decode → verify → VM; malformed
  metadata and resource-limit cases are rejected safely. L3 has not started.

### L2.8 — Independent PBC V2 Audit & Adversarial Validation — **COMPLETE WITH LIMITATIONS**
- **Scope (delivered):** independent source review and adversarial testing of
  V2 decoding, verification, calls, closures, GC, checkpoints, and module
  identity. Fixed partial capture-chain cleanup, normalized-call-limit
  precedence, and legacy-adapter diagnostic precedence without changing
  successful language semantics.
- **Dependencies:** L2.7 Phase A and the approved L2.6 architecture.
- **Deliverable:** [pbc-v2-audit.md](pbc-v2-audit.md), focused adversarial
  tests, and aligned runtime/security documentation. No module loader, V2
  checkpoint restoration, compiler-wide V2 emission, or L3 feature was added.
- **Compatibility:** V1 golden round-trips and the existing V1 checkpoint/test
  paths remain intact; PBC v1.0 opcodes and layouts are unchanged.
- **Limitations:** foreign-module invocation and V2 checkpoint restoration
  remain explicitly unavailable as documented in the audit.
- **Acceptance:** malformed inputs fail before execution, valid bounded call and
  signature sweeps pass, GC/checkpoint regressions pass, and the complete
  verification/CI results are reported with the delivery. L3 has not started.

### L3.0 — Generator Architecture & Design — **COMPLETE (design only)**
- **Scope (delivered):** generator grammar, lazy semantics, six-state lifecycle,
  iterator protocol, private frame suspension, exceptions/cleanup, PBC V2
  integration, GC/resource model, scheduling, checkpoints, tests, and staged
  implementation plan in [generators.md](generators.md).
- **Dependencies:** L2 functions/closures, L2.7 V2 runtime foundation, L2.8
  adversarial audit, and the existing cooperative scheduler substrate.
- **Compatibility:** PBC v1.0 and existing programs remain unchanged. Generator
  execution targeted an explicitly approved PBC V2 path; at the L3.0 design
  baseline normal compiler output remained V1.
- **Acceptance:** documentation validated and pushed. **At the L3.0 design
  baseline no generator source, opcode, compiler, VM, module-loader, or checkpoint
  implementation had started.**

### L3.1–L3.6 — Generator implementation stages — **L3.1 COMPLETE; L3.2–L3.4 RUNTIME FOUNDATION IMPLEMENTED; L3.5 SOURCE-TO-VM PATH IMPLEMENTED; L3.6 PLANNED**

| Stage | Scope and dependencies | Expected modules and required specifications | Test strategy, compatibility, and acceptance |
|---|---|---|---|
| **L3.1 Frontend and verifier foundation — COMPLETE** | Depends on L3.0 and the audited V2 opcode allocation. Implements yield AST/parser/static generator analysis, V2-only `YIELD_VALUE` decoding, derived generator IDs, and stack/control-flow verification. | `language/ast/Ast.java`, `GeneratorAnalysis.java`, `Parser.java`, `Validator.java`, `NameResolver.java`, `CompilerEngine.java`, PBC opcode/verifier/result; focused frontend and malformed-PBC tests. | Frontend/verifier tests and the full JDK-only suite pass; V1 golden compatibility retained. Generator-containing modules compile to verified V2; ordinary modules remain V1. |
| **L3.2 Generator value and lifecycle — RUNTIME FOUNDATION IMPLEMENTED** | Depends on L3.1. Adds lazy generator values, centralized call adaptation, `next`/`close`, and the six-state machine. | `runtime/IteratorValue.java`, `VmGenerator.java`, `VmGeneratorRuntime.java`, `VmBuiltins.java`, `VmExecutionContext.java`; `generators.md` §§2–4. | Lazy call, first/repeated yield, completion/return, close, and reentrancy tests pass through verified V2 VM fixtures and source-to-VM integration tests. V1 behavior unchanged. |
| **L3.3 Suspension, exceptions, and GC — RUNTIME FOUNDATION IMPLEMENTED** | Depends on L3.2. Adds private frame-stack detach/attach, pending-finally preservation, and resource-only abandoned-generator teardown. | `VmFrame.java`, `OperandStack.java`, `VmExceptionRegion.java`, `ManagedHeap.java`, generator ownership; `generators.md` §§5–8. | Suspension/finally/close tests, GC cycles and abandonment tests, and heap accounting checks pass. Persistent resume-map validation remains future work. |
| **L3.4 Nested execution and resource limits — RUNTIME FOUNDATION IMPLEMENTED** | Depends on L3.3. Adds nested/recursive resume chains, suspended count/depth limits, scheduler integration, and shared instruction budgets. | `VmExecutionContext.java`, `runtime/scheduler/`, execution profiles; `generators.md` §9. | Budget, recursion, nested-depth, scheduler, resource-exhaustion, and source-integration tests pass. Existing task and capability boundaries remain intact. |
| **L3.5 Explicit V2 compiler path — SOURCE-TO-VM PATH IMPLEMENTED** | Depends on L3.4 and the approved generator runtime. Generator-containing modules select versioned V2 compilation without automatic migration of existing data. | `CompilerEngine.java`, `InstructionEmitter.java`, PBC encoder/decoder, verifier; `generators.md` §§7 and 10 and `bytecode-evolution.md`. | V1 golden compatibility and V2 source → AST → PBC → verifier → VM integration tests pass. Ordinary source remains V1; checkpoint and cross-module gates remain separate. |
| **L3.6 Checkpoint extension, if requested** | Separate owner approval and checkpoint design; not implied by PBC V2. Define generator-aware checkpoint versioning and restoration. | `VmCheckpointCodec.java`, `VmCheckpointGraph.java`, `VmCheckpointRestorer.java`, scheduler checkpoints; `generators.md` §10. | Exact module/profile identity, malformed-state rejection, no partial mutation, V1 checkpoint compatibility. No restoration before this gate. |

Generator expressions, `yield from`, send/throw channels, custom guest iterable
objects, and cross-module generator execution remain later, separately specified
features. The L3.5 source-to-VM path is implemented for generator-containing
modules; L3.6 checkpoint extension has not started. The L3.2–L3.4 runtime
foundation is implemented for verified V2 fixtures and source-compiled generator
modules. Checkpoint restoration, cross-module execution, and stronger static
proofs remain future hardening work; the first two are outside Stage 3 acceptance,
and the runtime fails closed where a complete static proof is unavailable. Each
implementation stage must include positive, negative,
boundary, resource-limit, security, and determinism tests; no stage is complete
on syntax alone.

### L4 — Object-Oriented Programming — **IMPLEMENTED FOR THE APPROVED SUBSET**
- **Scope:** `class`, `__init__`, declared fields, class attributes,
  methods/static methods/properties, explicit read-only `self`, single-
  inheritance linear MRO, restricted `super` proxies, managed object values,
  and the approved PBC V2 OOP metadata/opcodes are implemented. Multiple
  inheritance/C3 and dynamic attributes are deferred. See [oop.md](oop.md).
- **Dependencies:** L1 collections, L3 generators/iteration, and the approved
  PBC/runtime design. L5 modules remain separate; cross-module OOP is not
  implemented or assumed.
- **Implementation:** `runtime/` object values, `runtime/vm/` class frames and
  attribute dispatch, `language/ast/Ast.java` OOP nodes, and the versioned PBC
  path in [oop-pbc-v2.md](oop-pbc-v2.md) are present.
- **Validation:** [oop-test-matrix.md](oop-test-matrix.md) and `OopStage4Test`
  cover construction, lookup, MRO, closures, generators, GC, malformed PBC,
  compatibility, and guest security failures. Full Gradle/CI results are
  reported separately; the known external Vineflower infrastructure failure is
  not counted as a source test result.
- **Compatibility:** ordinary PBC v1.0 output remains byte-for-byte unchanged;
  OOP uses `languageVersion = 0x0201` and section `0x0102` only for OOP modules.
- **Deferred:** user-module loading, cross-module OOP, multiple inheritance/C3,
  dynamic attributes, and OOP object-graph checkpoint restoration. V2
  checkpoint attempts fail explicitly with `CHECKPOINT_NOT_ELIGIBLE`.

### L5 — Modules and Imports — **IMPLEMENTED (Stage 5)**
- **Scope (delivered):** `import`/`from`/`export` declarations, module
  loader/registry (`VmModuleLoader`, `MapModuleLoader`,
  `StorageModuleLoader`), per-module execution state (`VmModuleState`),
  `IMPORT_MODULE` implementation, cross-module execution of functions,
  closures, classes, objects, and generators, export metadata via
  `GlobalSlot` flags, and `ModuleRequirement` population with the
  `REQUIREMENT_USER_MODULE` flag.
- **Dependencies:** L1, L3, L4. Informs L11.
- **Implementation:** `language/ast/Ast.java` (import/export nodes),
  `language/Parser.java`, `language/NameResolver.java`,
  `language/Validator.java`, `compiler/CompilerEngine.java`,
  `runtime/pbc/PbcModule.java` (requirement flag),
  `runtime/pbc/PbcVerifier.java` (user-module flag handling),
  `runtime/vm/VmModuleState.java`, `runtime/vm/VmModuleLoader.java`,
  `runtime/vm/StorageModuleLoader.java`, `runtime/vm/VmExecutionContext.java`
  (module registry, frame-aware global/constant access, IMPORT_MODULE,
  cross-module calls), `runtime/vm/VirtualMachine.java` (loader parameter).
- **Test strategy (delivered):** 14 module system tests in
  `ModuleStage5Test` plus parser tests, covering imports, from-imports,
  aliases, exports, private symbol rejection, circular imports, missing
  modules, missing symbols, deep import chains, cross-module classes,
  closures, and generators. All 930 JDK-only tests pass (3 pre-existing
  OS-resource tests require the full Gradle resource classpath).
- **Compatibility:** PBC v1.0 unchanged for modules without imports;
  modules with imports use V2. PBC v2 generator and Stage 4 OOP behavior
  unchanged. Export metadata uses `GlobalSlot` flag bit 1 (backward
  compatible).
- **Acceptance (met):** `import math` + `math.add(1,2)` works across
  modules; `from math import add` works; private symbols raise
  `ATTRIBUTE_ERROR`; circular imports raise `IMPORT_ERROR`; missing
  modules raise `IMPORT_ERROR`; cross-module closures and generators
  preserve defining-module identity; cross-module inheritance works
  (`class Dog(Animal)` where `Animal` is imported from another module);
  re-exports work (`from A import foo` + `export foo` in B, then
  `from B import foo` in C).
- **Deferred:** wildcard imports, module unloading/hot-reload, V2
  checkpoint restore with loaded modules, package manager (L11).
  See [modules.md](modules.md) §8.

### L6 — Type Annotations and Type Analysis — **IMPLEMENTED (Stage 6)**
- **Scope (delivered):** Optional type annotations (`param: Type`,
  `-> Type`, `name: Type = value`), type expression grammar (primitives,
  unions, nullable, collections, class references), immutable type
  descriptor model (`TypeDescriptor`), type resolver (`TypeResolver`),
  conservative static checker (`TypeChecker`) connected to the compilation
  path, PBC type metadata sections (`SECTION_TYPES` for functions,
  `SECTION_GLOBAL_TYPES` for globals), and runtime enforcement at function
  boundaries (parameter and return checks) and for module-level annotated
  global variables.
- **Dependencies:** L4/L5. Informs L7 stdlib typing.
- **Implementation:** `language/types/TypeDescriptor.java`,
  `language/types/TypeResolver.java`, `language/types/TypeChecker.java`,
  `language/ast/Ast.java` (TypeExpr, annotation fields),
  `language/Parser.java` (annotation parsing),
  `runtime/pbc/TypeMetadata.java` (function type codec),
  `runtime/pbc/GlobalTypeMetadata.java` (global variable type codec),
  `runtime/pbc/PbcModule.java` (SECTION_TYPES, SECTION_GLOBAL_TYPES),
  `compiler/CompilerEngine.java` (type collection/emission, static checker
  integration),
  `runtime/vm/VmExecutionContext.java` (runtime enforcement).
- **Test strategy (delivered):** 63 new tests across parser (9),
  static checker (23), compiler integration (7), PBC metadata (8),
  and runtime enforcement (16). Full suite: 1016/1019 passing
  (3 pre-existing OS resource failures that pass in CI).
- **Compatibility:** V1 output byte-for-byte identical (type sections only
  for modules with annotations). Modules without annotations have no
  type metadata. Unknown types preserve dynamic behavior. ClassRef
  encoding fails on missing names rather than emitting unresolved
  sentinels.
- **Acceptance (met):** Annotations parse; static checker flags definite
  type errors through the normal compilation path; runtime enforcement
  produces guest-facing TYPE_ERROR for function params, returns, and
  global variables; unions and nullable types work; int→float widening
  supported; ClassRef identity is stable and verified.
- **Deferred:** typed instance fields, method override checking,
  cross-module type identity, generic type variables, type narrowing,
  generator yield/return type distinction. See [types.md](types.md) §9.

### L7 — Standard Library
- **Scope:** general stdlib modules (math, string methods, collections API,
  etc.) on top of the module system.
- **Dependencies:** L5 (modules), L1 (collections).
- **Expected modules:** stdlib sources/packages, `OsBuiltinPackageProvider`.
- **Test strategy:** stdlib conformance tests.
- **Acceptance:** common stdlib modules importable and functional.

### L8 — Advanced Language Features
- **Scope:** lambdas, decorators, `with`, `assert`, `del`, pattern matching,
  remaining operators.
- **Dependencies:** L4 (classes for decorators/`with`), L6.
- **Acceptance:** each feature has parser+compiler+VM+tests.

### L9 — Async/Await and Concurrency Evolution — **DONE (Stage 9)**
- **Scope:** language-level `async def`/`await` with `spawn`/`cancel`, implemented
  as a cooperative guest task runtime in the V2 compiler-to-VM pipeline.
- **Dependencies:** L3 suspension infrastructure and the bounded VM session model.
- **Test strategy:** end-to-end compiler/PBC/VM tests, scheduler fairness,
  cancellation, dependency cycles, resource limits, and GC.
- **Acceptance:** async tasks schedule cooperatively and cancel cleanly. See
  [the async specification](../runtime/async-specification.md).

### L10 — Virtual File I/O and Serialization
- **Scope:** `open()`-style file API over the virtual filesystem, gated by the
  `STORAGE` capability; safe serialization helpers.
- **Dependencies:** L1; capability layer (present).
- **Test strategy:** VFS tests, quota tests, serialization round-trips.
- **Acceptance:** programs can read/write files within quota and capability.

### L11 — Package Manager
- **Scope:** install/resolve packages into the module registry (builds on the
  OS package store).
- **Dependencies:** L5 (modules), L7 (stdlib packages).
- **Acceptance:** install and import a package by name/version.

### L12 — Debugging, Diagnostics, and Developer Tools
- **Scope:** PBC v2 source maps, stack traces with source locations,
  execution inspection.
- **Dependencies:** L1; can run parallel after L1.
- **Expected modules:** PBC v2 source-map section, diagnostic formatting.
- **Acceptance:** runtime errors report file/line; source maps present in v2.

### L13 — IDE Integration
- **Scope:** language server hooks (completion, diagnostics) over the shared
  front end.
- **Dependencies:** L6 (types), L12 (diagnostics).

### L14 — Standalone Runtime and CLI
- **Scope:** a host adapter + CLI to run Power Up! outside Minecraft over the
  same language/runtime core.
- **Dependencies:** L5 (modules), L10 (file I/O), L12.
- **Acceptance:** `powerup run program.pu` executes a program on a host JVM.

### L15 — Compatibility, Benchmarking, and Final Validation
- **Scope:** full compatibility suite (v1.0/v2), benchmarks, security
  re-audit, final validation.
- **Dependencies:** all above.
- **Acceptance:** all milestones green; v1.0 readable; security invariants hold.

---

## 4. Cross-cutting requirements (every milestone)

- **Tests:** positive, negative, boundary, and resource-limit tests for every
  new feature.
- **Security:** re-verify capability gating and resource budgets.
- **Compatibility:** PBC v1.0 round-trip and VM tests must keep passing.
- **Documentation:** update the relevant spec section when semantics change.

## 5. Out of scope for L0

- Starting any milestone above.
- Modifying PBC v1.0, the AST, the VM behavior, or gameplay.
- Publishing a release or merging PR #2.
