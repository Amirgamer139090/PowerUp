# Power Up! Language v2 — Specification Hub

> **Status:** L0 audit, L1–L2 implementation, L2.5/L2.6 design review, L2.7
> Phase A PBC v2 runtime foundation, L2.8 independent audit/hardening, L3.0
> generator architecture/design, L3.1 frontend/verifier foundation, and the Stage
> 3 generator runtime and source-to-VM path. The Stage 4 OOP design package is
> documentation only; no OOP implementation has started. Ordinary source emits
> PBC v1.0; generator-containing source modules emit explicitly selected PBC v2. Verified
> V2 modules support signatures, defaults, variadics, `CALL_V2`, lazy generator
> objects, suspension/resumption, iteration, `close`, GC ownership, scheduler
> integration, and resource limits; cross-module loader execution, V2 checkpoint
> restore, and compiler-wide V2 emission for other features remain limited as
> documented in [pbc-v2-design.md](pbc-v2-design.md) §16,
> [pbc-v2-audit.md](pbc-v2-audit.md), and [generators.md](generators.md).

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
| [functions.md](functions.md) | Function semantics (L2) and the L2.7 V2 runtime binder: lambda/first-class functions/closures, plus defaults, keywords, variadics, compatibility limits, and deferred source compiler work. |
| [generators.md](generators.md) | Generator architecture, frontend/verifier foundation, Stage 3 runtime, and source-to-VM V2 path: lazy lifecycle, suspension, iteration, close, GC/resources, scheduler integration, and exact remaining checkpoint/cross-module/static-proof gates. |
| [oop.md](oop.md) | **Stage 4 DESIGN ONLY:** OOP language semantics, grammar/AST, object model, lookup/binding, inheritance, constructors, and interactions. |
| [oop-runtime.md](oop-runtime.md) | **Stage 4 DESIGN ONLY:** proposed VM/class frames, GC roots/accounting, scheduler/checkpoint boundaries, and security invariants. |
| [oop-pbc-v2.md](oop-pbc-v2.md) | **Stage 4 DESIGN ONLY:** proposed V2 language minor, class metadata section, opcode candidates, verifier rules, and compatibility. |
| [oop-test-matrix.md](oop-test-matrix.md) | **Stage 4 DESIGN ONLY:** adversarial test matrix, implementation phases, and acceptance criteria. |
| [language-design.md](language-design.md) | Language goals, non-goals, syntax philosophy, type semantics, scope, functions, object model direction, collections, exceptions, modules, concurrency, memory, security, compatibility. |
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
