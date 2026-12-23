# Power Up! Language v2 — Specification Hub

> **Status:** L0 architecture audit, L1–L2 implementation, and L2.5/L2.6 PBC
> v2 design and technical review. This directory contains the Language v2
> design contract, derived from a source-level audit of the current
> implementation (branch `vibe/feat/parser-ast-225498`). L1 (collections) and
> L2 (lambda/first-class functions/closures) are implemented and tested.
> **L2.5/L2.6 are design-only milestones: the PBC v2 specification is a
> reviewed recommendation, not implemented, and awaits explicit owner
> approval.**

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
| [functions.md](functions.md) | Function semantics (L2): lambda expressions, first-class/higher-order functions, closures, composition — plus the deferred advanced argument binding and the proposed PBC v2 migration. |
| [language-design.md](language-design.md) | Language goals, non-goals, syntax philosophy, type semantics, scope, functions, object model direction, collections, exceptions, modules, concurrency, memory, security, compatibility. |
| [grammar-roadmap.md](grammar-roadmap.md) | Current grammar subset vs. target grammar, and the order in which grammar features should land. |
| [runtime-architecture.md](runtime-architecture.md) | Audited VM/runtime architecture: value model, frames, closures, exceptions, GC, scheduler, and evolution guidance. |
| [bytecode-evolution.md](bytecode-evolution.md) | PBC v1.0 audit and the PBC v2 direction (versioning, opcode evolution, source maps, verification, migration). |
| [pbc-v2-design.md](pbc-v2-design.md) | **L2.5/L2.6 DESIGN ONLY:** reviewed PBC v2 recommendation — exact container/section rules, signature and CALL_V2 schemas, opcode necessity, default/GC semantics, version matrix, checkpoint rules, verifier invariants, and remaining risks. Not implemented; awaits owner approval. |
| [security-model.md](security-model.md) | Audited sandbox, capability, and resource model; boundaries that must be preserved. |
| [migration-strategy.md](migration-strategy.md) | How language v2 features migrate onto PBC v1.0 / v2 without breaking existing programs. |
| [roadmap.md](roadmap.md) | Dependency-aware milestone plan (L1–L15, incl. L2.5/L2.6 PBC v2 design and review) with scope, dependencies, gates, and acceptance criteria. |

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
