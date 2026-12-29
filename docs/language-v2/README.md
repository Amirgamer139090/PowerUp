# Power Up! Language v2 — Specification Hub

> **Status:** L0 audit, L1–L2 implementation, L2.5/L2.6 design review, L2.7
> Phase A PBC v2 runtime foundation, L2.8 independent audit/hardening, L3.0
> generator architecture/design, L3.1 frontend/verifier foundation, and the Stage
> 3 generator runtime/source-to-VM path, the Stage 4 OOP and advanced-function
> source implementations, and the Stage 5 module system. Stage 9 adds the cooperative guest async runtime (`async def`, `await`, `spawn`, and `cancel`) with bounded scheduling, suspension, cancellation, GC integration, and V2 `AWAIT` bytecode. Ordinary source emits
> PBC v1.0; generator, advanced-function, OOP, and import-containing source
> modules emit explicitly selected PBC v2 when required. Verified V2 modules
> support signatures, defaults, variadics, `CALL_V2`, lazy generator objects,
> managed OOP values, suspension/resumption, iteration, `close`, GC ownership,
> scheduler integration, resource limits, user-defined modules with
> import/export declarations, re-exports, cross-module inheritance, and
> cross-module execution, and an optional type system with static analysis
> and runtime enforcement. V2 checkpoint restore with loaded modules and
> unrelated compiler-wide V2 migration remain limited as documented in
> [pbc-v2-design.md](pbc-v2-design.md) §16, [pbc-v2-audit.md](pbc-v2-audit.md),
> [generators.md](generators.md), [oop-pbc-v2.md](oop-pbc-v2.md),
> [modules.md](modules.md), and [types.md](types.md).

---

## Purpose

Power Up! is evolving from a Python-like Minecraft scripting DSL into an
independent, general-purpose programming language and computing platform. This
hub records the audited current state, the target language identity, the
bytecode and runtime evolution strategy, the security model, the migration
path, and the dependency-aware implementation roadmap.

Every document here is **evidence-based**: claims about what is implemented
cite actual source files and tests, not design documents.

---

## Documents

| Document | Contents |
|---|---|
| [feature-matrix.md](feature-matrix.md) | Evidence-based classification of every language feature (IMPLEMENTED / PARTIAL / SPECIFICATION ONLY / MISSING). |
| [collections.md](collections.md) | Implemented list/dict semantics (L1): construction, indexing, mutation, iteration, errors, limits, and known limitations. |
| [functions.md](functions.md) | Function semantics and the implemented V2 source/runtime binder: lambdas, closures, defaults, keywords, positional-only/keyword-only markers, variadics, expansion, compatibility limits. |
| [generators.md](generators.md) | Generator architecture, frontend/verifier foundation, Stage 3 runtime, and source-to-VM V2 path: lazy lifecycle, suspension, iteration, close, GC/resources, scheduler integration, and exact remaining checkpoint/cross-module/static-proof gates. |
| [Async runtime](../runtime/async-specification.md) | Stage 9 cooperative guest async semantics, task lifecycle, scheduling, cancellation, resources, host integration, and V2 bytecode extension. |
| [oop.md](oop.md) | Stage 4 OOP language semantics and implemented approved subset: grammar/AST, object model, lookup/binding, single inheritance, constructors, and interactions. |
| [oop-runtime.md](oop-runtime.md) | Implemented VM/class frames, managed object values, GC roots/accounting, scheduler/checkpoint boundaries, and security invariants. |
| [oop-pbc-v2.md](oop-pbc-v2.md) | Implemented V2 OOP language minor, class metadata section, opcode allocations, verifier rules, and compatibility. |
| [oop-test-matrix.md](oop-test-matrix.md) | Stage 4 adversarial test matrix, implementation evidence, acceptance criteria, and remaining validation gates. |
| [modules.md](modules.md) | Stage 5 module system: import/export syntax, PBC module requirements and export metadata, module loader/registry, per-module execution state, cross-module execution, initialization semantics, security model, and deferred limitations. |
| [types.md](types.md) | Stage 6 type system: optional type annotations, type expression grammar, type descriptor model, static analysis, runtime enforcement, PBC type metadata, and deferred capabilities. |
| [language-design.md](language-design.md) | Language goals, non-goals, syntax philosophy, type semantics, scope, functions, implemented object model, collections, exceptions, modules, concurrency, memory, security, compatibility. |
| [grammar-roadmap.md](grammar-roadmap.md) | Current grammar subset vs. target grammar, and the order in which grammar features should land. |
| [runtime-architecture.md](runtime-architecture.md) | Audited VM/runtime architecture: value model, frames, closures, exceptions, GC, scheduler, and evolution guidance. |
| [bytecode-evolution.md](bytecode-evolution.md) | PBC v1.0 audit and the PBC v2 direction (versioning, opcode evolution, source maps, verification, migration). |
| [pbc-v2-design.md](pbc-v2-design.md) | Approved PBC v2 architecture and L2.7 Phase A implementation status — exact container/section rules, signature and CALL_V2 schemas, default/GC semantics, compatibility, verifier invariants, and explicit limitations. |
| [pbc-v2-audit.md](pbc-v2-audit.md) | L2.8 independent adversarial audit — confirmed defects and fixes, verifier/VM/GC/checkpoint evidence, cross-module boundary, and future loader state contract. |
| [security-model.md](security-model.md) | Audited sandbox, capability, and resource model; boundaries that must be preserved. |
| [migration-strategy.md](migration-strategy.md) | How language v2 features migrate onto PBC v1.0 / v2 without breaking existing programs. |
| [roadmap.md](roadmap.md) | Dependency-aware milestone plan (L1–L15, including L2.5/L2.6 design, L2.7 Phase A runtime foundation, L3.0 generator design, L3.1 frontend/verifier foundation, and the Stage 3 runtime/source-to-VM path) with scope, dependencies, gates, and acceptance criteria. |

---

## Audited pipeline (current, implemented)

```text
source text
  → Lexer            (language/Lexer.java)          IMPLEMENTED
  → Parser → AST     (language/Parser.java)         IMPLEMENTED (subset)
  → Validator        (language/Validator.java)      IMPLEMENTED
  → NameResolver     (language/NameResolver.java)   IMPLEMENTED
  → Compiler → PBC   (compiler/CompilerEngine.java) IMPLEMENTED (subset)
  → PBC Verifier     (runtime/pbc/PbcVerifier.java) IMPLEMENTED
  → PBC Codec        (runtime/pbc/PbcCodec.java)    IMPLEMENTED
  → Stack VM         (runtime/vm/)                  IMPLEMENTED (subset)
  → Scheduler        (runtime/scheduler/)           IMPLEMENTED
  → Device bridge    (runtime/device/)              IMPLEMENTED (capability-gated)
  → NeoForge host    (integration/neoforge/)        IMPLEMENTED
```

Stage 4 OOP and advanced function source forms use the approved V2 path when
required; ordinary programs remain V1. User modules, cross-module execution,
multiple inheritance/C3, dynamic attributes, and OOP checkpoint restoration are
still deferred and fail or remain unavailable explicitly.

The **Blueprint** visual frontend compiles graphs into the **same** `Ast.Program`
(`blueprint/BlueprintAstGenerator.java`) and therefore shares this pipeline —
it is not a second language.

---

## Guiding principles for v2

1. **One language, one pipeline.** Blueprint and textual source compile to the
   same canonical AST → PBC. Do not fork the pipeline.
2. **Preserve the custom stack VM and deterministic execution.** The VM is a
   sound foundation; evolve it, don't replace it.
3. **PBC v1.0 remains readable.** New features target PBC v2; v1.0 is frozen.
4. **Capability-based, default-deny security.** The language never gains
   unrestricted host access; capabilities are explicit and audited.
5. **Platform-independent core.** The language/runtime core is JDK-only and
   host-agnostic; Minecraft and standalone execution are separate host adapters.
6. **Document, don't pretend.** Where a decision is not settled, the documents
   record alternatives and a recommendation rather than asserting certainty.
