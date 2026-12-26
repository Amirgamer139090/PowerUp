# Language v2 — PBC V2 Independent Audit & Hardening
# Language v2 — PBC v2 Independent Audit

> **Status:** L2.8 independent audit and hardening of the L2.7 Phase A runtime.
> This is not a feature-expansion milestone. PBC v1.0 remains supported, V2
> checkpoint restoration remains unsupported, and no module loader is introduced
> by this audit. The normal-compiler and no-L3 statements describe the L2.8
> baseline; Stage 3 later added the generator runtime and generator-specific V2
> source-to-VM path documented in [generators.md](generators.md). Stage 4 later
> implemented advanced function source lowering and the approved OOP V2 profile;
> those later changes do not alter this audit's historical findings.

---

## 1. Audit scope and evidence

The audit inspected the L2.7 diff and the actual decoder, encoder, verifier,
VM invocation, argument binder, closure/frame, GC, and checkpoint paths. It did
not treat the existing test suite as proof of correctness. New tests exercise
malformed containers and metadata, valid and invalid calls, resource boundaries,
GC suspension points, checkpoint refusal, and foreign-module identity.

The principal implementation files are:

- `runtime/pbc/PbcDecoder.java`, `PbcEncoder.java`, `PbcModule.java`,
  `PbcInstructionDecoder.java`, `PbcOpcode.java`, and `PbcVerifier.java`.
- `runtime/vm/VmExecutionContext.java`, `VmArgumentBinder.java`,
  `VmCallArguments.java`, `VmClosure.java`, `VmFrame.java`, `VmModuleView.java`,
  and `OperandStack.java`.
- `runtime/vm/VmCheckpointCodec.java`, `VmCheckpointGraph.java`, and
  `VmCheckpointRestorer.java`.

## 2. Confirmed defects and fixes

| Finding | Evidence and impact | L2.8 resolution |
|---|---|---|
| Partial capture-chain cleanup | `VmExecutionContext.filterEnvironment` allocated parent environments recursively. If a later environment or the closure allocation failed, earlier parents could remain registered until a later GC. Source-level memory-boundary probes reproduced unreachable environments after failed nested closure construction, including a failure after multiple parent allocations. | Every recursive allocation now has an ownership cleanup path. A failure unregisters and releases the current environment and the entire already-created parent chain before propagating the error. `FunctionSemanticsTest.failedNestedCaptureConstructionReleasesPartialEnvironments` and `failedDeepCaptureConstructionReleasesEntireEnvironmentChain` verify accounting and heap ownership immediately after shallow and deep failures. |
| Normalized call-limit precedence | `CALL_V2` copied and inspected keyword-expansion entries before checking the total normalized argument count. A crafted call could therefore report a non-string key error even when the already-known normalized count exceeded the execution limit. | Expansion types and sizes are inspected first, the complete normalized count is checked before collection copies or key validation, and only then are values copied. `PbcV2RuntimeTest.normalizedArgumentLimitPrecedesKeywordExpansionKeyValidation` proves deterministic `ARGUMENT_LIMIT_EXCEEDED` behavior. |
| Legacy adapter diagnostic precedence | The legacy adapter checked keywords before positional arity, contrary to the documented resource → positional arity → keyword → missing-parameter precedence. | `VmArgumentBinder.bindLegacy` now checks positional arity first. `PbcV2RuntimeTest.legacyAdapterReportsArityBeforeKeywordConvention` covers the combined-error case. Successful legacy calls are unchanged. |

No malformed-bytecode route to VM execution was confirmed in the audited paths.
The decoder returns verification failures without a callable `moduleOrThrow()`, and
`VirtualMachine` verifies a module again before creating an execution context.

## 3. Audited subsystems

### Decoder and verifier

- Explicit `0x0100`/`0x0200` format dispatch and independent language-version
  checks are applied before version-specific payload interpretation.
- Required sections, strict directory ordering, duplicate IDs, contiguous
  bounds, truncation, overflow, reserved fields, CRCs, and unknown mandatory
  sections are validated.
- V2 signature counts, flags, parameter ordering, defaults, variadics,
  keyword-only parameters, local-slot mapping, and name references are checked
  even for unreferenced records.
- Call descriptors are checked for flags, counts, reserved bits, name indices,
  duplicate explicit names, descriptor bounds, and exact stack effects.
- `MAKE_FUNCTION` and `CALL_V2` use the same validated metadata for verification
  and execution. Invalid metadata disables control-flow verification and the
  module cannot execute.

### VM and argument binding

- Positional, keyword, mixed, positional-only, keyword-only, default, `*args`,
  and `**kwargs` paths use the centralized binder.
- Fixed and expanded arguments retain deterministic order. Duplicate direct or
  expanded keywords, duplicate positional/keyword assignment, unknown names,
  missing parameters, excess positional values, and invalid expansion types are
  rejected.
- Missing arguments and explicit `None` remain distinct. Mutable defaults are
  shared deliberately.
- Normalized argument and collection limits are checked before guest variadic
  collections are allocated. The 64-argument boundary is accepted and 65 is
  rejected in the deterministic sweep.
- Legacy `CALL` and `CALL_V2` adapters retain their separate conventions. Host
  built-ins and device functions reject nonempty keyword calls; an empty keyword
  expansion is equivalent to no keywords. Device bridge invocation is not
  attempted for an unsupported keyword convention.
- Recursion, call-depth, operand-stack, instruction, memory, and collection
  limits remain active. Failed calls do not expose host exceptions as guest
  values.

### GC and closures

- Closure defaults participate in reference traversal and logical allocation
  accounting. Defaults referencing lists, dictionaries, and cyclic guest object
  graphs remain reachable.
- The cyclic-default test removes the original global reference before forcing
  GC and verifies that the closure default preserves the cycle and identity.
- Suspension-point tests collect garbage before function invocation and after
  closure creation, then verify the default result.
- Failed nested capture construction now leaves no partially registered parent
  chain or unbalanced logical allocation, including failures after multiple
  recursive parent allocations.

### Checkpoints

- V1 checkpoint version 1 remains on the existing path and is covered by the
  existing checkpoint suite.
- V2 checkpoint encoding is refused with `CHECKPOINT_NOT_ELIGIBLE`; V2 restore is
  rejected before checkpoint graph decoding.
- Refusal does not advance, close, or otherwise mutate the running session. A
  regression resumes the same V2 session successfully after refusal.
- No V2 closure default, defining-module identity, or suspended-frame state is
  silently omitted. V2 checkpoint restoration is intentionally not implemented
  in L2.8.

## 4. Cross-module execution boundary

| Execution path | Current behavior |
|---|---|
| `IMPORT_MODULE` | Rejected with `MODULE_IMPORT_UNAVAILABLE`; no module loader is present. |
| A closure whose defining `VmModuleView` differs from the executing context | Rejected by `VmExecutionContext.invokeClosure` with `MODULE_IMPORT_UNAVAILABLE`. The caller's format version is never substituted for the defining module's identity. |
| Legacy `CALL` in a V2 container to an extended-signature closure in that same container | Supported through the centralized binder, including defaults and positional arguments. |
| `CALL_V2` in a V2 container to a non-extended closure in that same container | Supported only with exact positional arity and no keywords. |
| V2 container with `languageVersion = 0x0100` | Supported only with non-extended signatures and no `CALL_V2`, as specified by the compatibility matrix. |
| Actual V1-module → V2-module or V2-module → V1-module invocation | Requires a foreign module and is rejected until a safe loader exists. The same-container adapter tests are not evidence of cross-module loader support. |
| Host built-in or device function called with keywords | Rejected by the explicit host adapter. Empty keyword expansion is accepted as an empty keyword set. |

A future module loader must preserve and isolate all of the following per-module
state rather than reusing the caller's module view:

- Canonical module identity and its independent format/language versions.
- Verified signature and call-descriptor tables, function records, instruction
  ranges, names, constants, globals, and built-in bindings.
- Module globals and initialization state, capture environments and cells,
  closures, dense default arrays, and object identities.
- Frames, operand stacks, locals, instruction pointers, exception regions,
  pending `finally` actions, and requested-function state.
- Active recursion counts, call-stack ownership, scheduler/yield state, device
  wait state, and the defining module associated with every frame.
- GC roots and logical resource accounting for every module, without allowing a
  foreign closure to escape into an unrestricted host callable.

Cross-version calls must then pass through the centralized binder and the
legacy/host adapters. A loader must not infer a callable's signature from the
caller, partially execute a foreign frame, or silently rewrite persisted module
data.

## 5. Adversarial and stress coverage

The test suite includes:

- A deterministic sweep of 32 valid signature shapes with canonical encode and
  decode round-trips.
- Forty-two deterministic malformed metadata/instruction cases covering
  reserved bits, invalid counts, invalid references, duplicate keywords, and
  stack-effect mismatches.
- Duplicate section IDs, overlapping offsets, invalid lengths, truncation,
  unsupported format/language versions, and V1 opcode isolation.
- A deterministic 32-case valid expanded-call sweep with nested list/dict
  values and full guest-value comparisons.
- Exact 64-argument acceptance and 65-argument rejection.
- Built-in/device keyword rejection, foreign-closure rejection, cyclic defaults,
  repeated GC suspension points, and checkpoint refusal/resume behavior.

Tests use fixed seeds and bounded iteration counts; no unbounded fuzz loop or
flaky timing assumption is introduced.

## 6. Remaining limitations and non-goals

- At the L2.8 baseline the normal source compiler did not emit V2 or lower
  advanced argument syntax. Stage 4 subsequently implemented that source path
  for the documented subset; unrelated compiler-wide V2 migration remains deferred.
- Foreign-module loading and execution remain unavailable.
- V2 checkpoint restoration remains unavailable; V2 sessions are refused rather
  than partially serialized.
- No L3 generators, classes, modules, packages, compiler-wide V2 migration,
  release, tag, or merge is authorized by this audit.
