# Language v2 — Stage 4 OOP Validation and Implementation Matrix

> **STATUS: IMPLEMENTED WITH DOCUMENTED VALIDATION GATES.** The Stage 4 source
> implementation is covered by `OopStage4Test` and the existing JDK-only suite:
> construction, inheritance/`super`, properties, static methods, closures,
> generators, equality, defaults/keywords/variadics, guest failures, malformed
> ownership metadata, V1/V2 round-trips, checkpoint refusal, cyclic GC, and
> adversarial recursion/visibility/resource-limit cases (`OopStage4AdversarialTest`).
> Full build/CI results are reported with the final delivery; external
> infrastructure failures are not represented as source test failures.

---

## 1. Validation principles

- Prove behavior from real source programs, not only hand-built helper calls.
- Keep V1 golden fixtures byte-for-byte unchanged and run them on every runtime
  change.
- Test malformed PBC before execution, including version confusion, invalid
  section/table references, stack underflow, invalid control flow, and invalid
  class/member ownership.
- Exercise positive, negative, boundary, resource-limit, GC, exception, and
  determinism cases for every feature.
- Use bounded randomized/stress tests; never add flaky or unbounded tests.
- Do not mark a feature IMPLEMENTED until source-level integration tests prove
  it. Documentation alone remains SPECIFICATION ONLY.
- Keep checkpoint restoration, cross-module execution, multiple inheritance,
  dynamic attributes, custom iteration, and other deferred features outside the
  initial acceptance claims unless separately approved.

---

## 2. Test matrix

### A. Frontend, AST, and resolver

| ID | Coverage | Required assertions |
|---|---|---|
| F01 | Class declarations | Empty/non-empty bodies, optional single base, nested function-scope classes, accurate source locations. |
| F02 | Fields and class attributes | `field` declarations, public/protected/private modifiers, class-attribute initializers, invalid duplicate declarations. |
| F03 | Methods and static methods | Explicit `self`, static methods without `self`, invalid/missing/received `self`, invalid member ordering. |
| F04 | Properties | Getter, setter, getter-only property, duplicate getter/setter, invalid accessor signatures, property/generator rejection. |
| F05 | Attribute assignment | `obj.field = value`, class-attribute assignment, invalid targets, undeclared/read-only targets, receiver-before-value evaluation. |
| F06 | `super` syntax | Direct `super()`, captured proxy, invalid bare `super`, arguments, static/nested direct use, source locations. |
| F07 | Inheritance syntax | Single base accepted; multiple bases, forward/cyclic definitions, invalid base expressions rejected deterministically. |
| F08 | Soft keywords | `field`, `static`, `property`, visibility words remain ordinary identifiers outside class bodies; modifier words are reserved as member names. |
| F09 | Existing grammar regression | Non-OOP source parses and resolves exactly as before; decorators and other deferred syntax remain rejected. |
| F10 | Resolver/capture | Class-member scope, method outer-scope lookup, nested closure capture of `self` and explicit proxies, no generator-status leakage. |

### B. Object model, lookup, and inheritance

| ID | Coverage | Required assertions |
|---|---|---|
| O01 | Instantiation | Fieldless and field-bearing classes, implicit/explicit constructors, argument binding, distinct class-definition executions. |
| O02 | Fields | Read/write initialized fields, uninitialized read error, undeclared write error, aliasing and reference identity. |
| O03 | Class attributes | Evaluation once per class execution, inheritance/shadowing, shared mutable values, class assignment and visibility. |
| O04 | Methods | Instance dispatch, static access through class/instance, overriding, first-class bound methods in collections/arguments/returns. |
| O05 | Properties | Getter result, setter mutation, getter-only assignment error, setter non-`None` error, exception propagation. |
| O06 | Visibility | Public/protected/private positive and negative cases, subclass/private-name isolation, deterministic `PermissionError` versus `AttributeError`. |
| O07 | MRO | Multi-level single inheritance, override order, base/class-attribute lookup, deep-chain boundary, exact base identity. |
| O08 | `super` | Base method/constructor invocation, skipped override, captured proxy in closures, invalid proxy writes/calls/private access. |
| O09 | Equality/identity | Default identity, `__eq__`, non-Boolean result, exceptions, reentrant equality guard, bound-method structural equality versus identity. |
| O10 | Invalid graphs | Self/indirect inheritance cycles, duplicate field layout, excessive depth, malformed class/member references rejected before execution. |

### C. Constructors and exceptions

| ID | Coverage | Required assertions |
|---|---|---|
| C01 | Successful construction | `None` return, all fields initialized, `READY` state, normal return to caller. |
| C02 | Constructor failure | Exception before/after field writes, `finally` execution, original guest exception, failed object not returned. |
| C03 | Escaped `self` | Store `self` globally/list/dict before failure; later access is rejected and GC can eventually reclaim it. |
| C04 | Invalid returns | Non-`None` return, uninitialized fields after return, implicit constructor with required fields, deterministic errors. |
| C05 | Binding failures | Missing/duplicate/unknown/excess arguments, invalid expansions, allocation failure before/after instance rooting; no stale roots. |
| C06 | Property/method exceptions | Getter/setter/method exceptions, nested `try/finally`, pending return/jump/exception preservation. |
| C07 | Recursion/depth | Recursive constructors/methods, call-depth and recursion-limit failures, deterministic cleanup. |

### D. Functions, closures, and generators

| ID | Coverage | Required assertions |
|---|---|---|
| G01 | Method arguments | Positional, keyword, mixed, defaults, explicit `None`, `*args`, `**kwargs` through the centralized binder. |
| G02 | Higher-order use | Bound methods/static methods passed as values, returned, stored in lists/dicts, invoked by ordinary functions. |
| G03 | Closure capture | Methods capturing outer locals, nested closures capturing `self`, shared captured cells, proxy capture, GC retention. |
| G04 | Generator methods | Lazy creation, bound receiver at call time, yield/resume/completion/close, nested generators, `finally` across suspension. |
| G05 | Generator failures | Constructor/method failure while a generator exists, reentrant resume, exhausted/failed/closed states, no stale driver/root. |
| G06 | Scheduler | Method/generator execution shares instruction budgets and quantum pauses; scheduler `YIELD` remains independent. |
| G07 | Resource limits | 64 suspended generators/64 nested drivers, maximum arguments/fields/depth, deterministic pre-allocation failures. |

### E. PBC, verifier, and compatibility

| ID | Coverage | Required assertions |
|---|---|---|
| P01 | Version dispatch | V1, existing V2 language versions, proposed OOP minor, unsupported versions/combinations, no payload interpretation before dispatch. |
| P02 | Section handling | Conditional typed `0x0102` for OOP, absent/opaque section when no OOP instruction is present, old opaque `0x0102` behavior under old V2, duplicate/unknown mandatory sections, bad flags/counts/offsets/lengths/CRCs. |
| P03 | Class records | Invalid base IDs, forward/cyclic references, duplicate class functions, bad member ranges, invalid names/visibility/kinds/reserved fields. |
| P04 | Layout/signatures | Invalid slot indexes/counts, flattened overflow, deep inheritance, bad `self`/property/constructor signatures, excessive counts. |
| P05 | Opcode validation | Every new opcode accepted only in the approved profile; V1/old-V2 rejection, operand truncation, invalid name/member/class indexes. |
| P06 | Stack/control flow | Exact stack effects, default-count underflow/overflow, class-frame return contract, invalid jumps/exception regions/yield states. |
| P07 | V1 golden corpus | Existing V1 bytes, verification, execution, serialization, and checkpoints remain identical. |
| P08 | V2 regression corpus | Existing signatures, `CALL_V2`, defaults, generators, and scheduler behavior remain unchanged. |
| P09 | Cross-version calls | Same-context V1/V2 adapters, defining-module identity, invalid V1-as-method installation, foreign-module rejection. |
| P10 | Differential/stress | Bounded random valid class graphs/calls and malformed records/descriptors; maximum supported counts; repeated deterministic failures. |

### F. GC, persistence, security, and integration

| ID | Coverage | Required assertions |
|---|---|---|
| R01 | Cyclic graphs | Instance ↔ class, collection ↔ instance, closure ↔ cell, bound method ↔ receiver, generator ↔ suspended frame cycles collected safely. |
| R02 | Root retention | Fields, class attributes, defaults, captures, proxies, and suspended frames retain reachable objects during GC. |
| R03 | Failed allocation/construction | Partial class/instance/bound method/proxy registration is rolled back; exact logical bytes are restored. |
| R04 | Abandonment | Abandoned objects/generators use resource-only cleanup; no guest `finally` or constructor/property code runs from GC. |
| R05 | Checkpoint refusal | OOP/V2/suspended states are rejected before encoding/mutation; V1 checkpoint behavior remains unchanged. |
| S01 | Host boundary | No reflection, Java object escape, host filesystem/process/network, or unrestricted callable through any OOP operation. |
| S02 | Capability boundary | Public/private/protected methods cannot grant device capabilities; denied device calls remain deterministic guest errors. |
| S03 | Malformed bytecode | Crafted class frames, fake owner flags, raw slot writes, invalid property calls, and stack corruption cannot bypass verification. |
| I01 | Source integration | Construct a nested object graph, iterate/consume generator methods, mutate fields/properties, and verify final results through the full pipeline. |
| I02 | Blueprint integration | Blueprint-generated canonical AST lowers to the same PBC/VM behavior; no second object runtime. |
| I03 | Robot/device integration | Robot controller objects use explicit capability-gated device calls; gameplay behavior is unchanged. |
| I04 | Determinism | Repeated runs produce identical lookup, error precedence, allocation failures, equality, and GC-visible results. |

---

## 3. Required adversarial cases

The implementation must include at least these focused negative tests:

1. OOP opcode in V1 and in existing V2 `0x0200`; unknown language minor; V1/V2
   version-confusion bytes.
2. Section `0x0102` with wrong flags/count, duplicate section, trailing bytes,
   truncated class/member records, overflowing `firstMemberIndex + memberCount`,
   invalid name/function/slot references, and nonzero reserved fields.
3. Class-definition self/forward/indirect cycles, excessive inheritance depth,
   mismatched runtime base identity, and a subclass with ambiguous field layout.
4. A synthetic class function that returns a different object, invokes a
   class-frame opcode in the wrong function, or uses a member ID owned by another
   class.
5. A method with missing/misordered `self`, a static method with `self`, an
   invalid property pair, a generator constructor/property accessor, or invalid
   `__eq__` signature.
6. `LOAD_SUPER` in an ordinary/static/nested function, a forged super class, a
   proxy call/write/private read, and a nested direct `super()` attempt.
7. Property getter/setter stack corruption, setter non-`None` result, exceptions
   in `finally`, failed calls with non-empty caller stacks, and repeated calls
   after failure.
8. Constructor escape before failure, uninitialized fields after return,
   non-`None` constructor result, allocation failure at each transaction step,
   and escaped failed class/instance use.
9. Cyclic equality, recursive `__eq__`, deep method recursion, maximum argument
   expansion, maximum fields/classes/depth, and repeated create/call/GC cycles.
10. Checkpoint attempts containing OOP values or suspended generator frames;
    foreign-module class/method calls; Blueprint and device capability attempts
    that try to bypass the canonical pipeline.

---

## 4. Implementation phases after design approval

These are named phases within **Stage 4**, not additional roadmap stages or
decimal milestones.

### Frontend foundation

- Add immutable class/field/method/property/attribute-assignment/super AST nodes.
- Implement the approved grammar, source locations, class scope, resolver, and
  validator diagnostics.
- Preserve non-OOP parsing and resolution; add frontend golden tests.

### Object runtime foundation

- Add managed class/instance/bound-method/super-proxy values and reference
  sources.
- Implement fixed layouts, lifecycle states, lookup/visibility, centralized
  receiver binding, equality, and failure cleanup.
- Add GC/root/accounting and constructor/class-initialization transaction tests.

### PBC and verifier foundation

- Only after owner approval, implement the selected version/section/opcode
  allocation and canonical codec support.
- Validate class/member metadata, class frames, signatures, stack effects,
  control flow, and malformed-input rejection before execution.
- Keep V1 and existing V2 golden fixtures unchanged.

### Compiler and VM integration

- Lower the approved AST to the explicitly versioned OOP path; ordinary programs
  retain V1 output.
- Integrate class-frame creation, method calls, properties, constructors,
  generators, exceptions, scheduler budgets, and device adapters.
- Add real source and Blueprint integration tests, not only PBC fixtures.

### Hardening and acceptance

- Run the complete adversarial matrix, full JDK-only suite, integration tests,
  documentation checks, build attempts, and CI.
- Re-audit malformed metadata, GC roots, failure atomicity, cross-version calls,
  and checkpoint refusal.
- Mark language features IMPLEMENTED only after all acceptance tests pass. Keep
  deferred features and open owner decisions explicit.

---

## 5. Stage 4 acceptance criteria

Stage 4 is complete only when:

- real source programs can define classes, instantiate them, initialize fields,
  invoke methods/static methods/properties, use single inheritance and `super`,
  and pass bound methods as values;
- closures, generators, exceptions, GC, scheduler budgets, and capabilities work
  through the same runtime without regression;
- the selected PBC profile verifies all metadata and rejects malformed bytecode
  before execution;
- V1 golden fixtures and existing V2 behavior remain compatible;
- the full required test/build/CI results are reported honestly;
- checkpoint restoration, cross-module execution, multiple inheritance, dynamic
  attributes, custom iteration, and other deferred features remain explicitly
  documented rather than silently claimed.

The focused source-to-VM tests now satisfy the functional rows above. The
feature matrix classifies classes and single inheritance as **IMPLEMENTED** for
the approved subset. Multiple inheritance/C3, dynamic attributes, custom
iteration, user-module loading, cross-module execution, and OOP checkpoint
restoration remain **DEFERRED/UNSUPPORTED**, not implied by this matrix. Full
Gradle and CI results must be reported separately from the JDK-only tests.
