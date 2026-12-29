# Language v2 — PBC v2 Architecture & Migration Design

> **Status: architecture approved (L2.5/L2.6); Phase A runtime foundation
> implemented in L2.7, independently audited/hardened in L2.8, and extended by
> the Stage 3 generator runtime and source-to-VM path.** This document remains the
> authoritative format and semantics specification. L2.7 implements verified V2
> decoding, verification, and execution for function signatures, defaults,
> variadics, and `CALL_V2`; L2.8 records adversarial findings and fixes. Ordinary
> source emits PBC v1.0, while generator-containing source modules use the
> explicitly versioned V2 path. Cross-module loader execution and V2 checkpoint
> restore remain limited as described in §16. Stage 4 also implements advanced
> function and OOP source paths; ordinary source emits PBC v1.0, while modules
> requiring those features use explicitly selected V2. PBC v1.0
> (`formatVersion = 0x0100`) is frozen and remains permanently supported.
>
> The authoritative v1 contract is
> [docs/runtime/bytecode-specification.md](../runtime/bytecode-specification.md).
> This document supersedes the L2.5 proposals where source review found a
> conflict. The L2.6 architecture was approved for Phase A; later compiler,
> module-loader, and checkpoint extensions still require their own milestones.
> L3.1 reserves V2-only `YIELD_VALUE = 0x92` and implements its verified frontend
> metadata; the Stage 3 runtime executes that opcode in verified V2 fixtures and
> source-compiled generator modules without enabling compiler-wide V2 output.

> **Stage 4 implementation:** [oop-pbc-v2.md](oop-pbc-v2.md) records the
> owner-approved OOP semantic minor and metadata/opcode allocation. It extends
> the format rules below only for the explicit OOP language version; existing
> V1/V2 meanings and persisted data remain unchanged.

---

## 1. Final recommended format

The reviewed recommendation is deliberately conservative:

1. **Reuse the existing container.** Keep the `PBC0` magic, 32-byte header,
   20-byte section directory entries, contiguous payloads, per-section CRC32,
   and `PBCF` footer. Select the binary layout with `formatVersion`; do not
   create a competing container.
2. **Preserve v1 byte-for-byte.** A v1 reader retains its current exact v1.0
   behavior. A v2-capable reader explicitly supports both `0x0100` and
   `0x0200`, and dispatches before interpreting any version-specific payload.
3. **Do not reuse sections 7 or 8.** They are already the optional source-map
   and debug-metadata sections in the v1 contract. New v2 metadata uses known
   high section IDs instead:
   - `0x0100`: function signature descriptors;
   - `0x0101`: call descriptors for `CALL_V2`.
4. **Do not add `MAKE_FUNCTION_V2`.** The existing `MAKE_FUNCTION` operand is
   already a function ID, and both the verifier and VM can resolve that ID. In
   v2, its stack effect is determined by the target function's signature
   descriptor. This avoids a new opcode while preserving the v1 behavior when
   the default count is zero.
5. **Add one new opcode, `CALL_V2` (`0x63`).** The existing `CALL` operand is
   only an argument count and cannot carry keyword names, expansion flags, or
   a descriptor reference. A dedicated fixed-length instruction is the
   smallest explicit representation that does not overload `CALL`.
6. **Use independent format and language versions.** `formatVersion` selects
   binary decoding; `languageVersion` selects guest-language semantics. The
   compiler producer version remains informational and is not a layout or
   trust boundary.
7. **Use one centralized guest argument binder.** Host built-ins and device
   functions retain explicit adapters; they never weaken guest validation.
8. **Keep checkpoints independent.** Checkpoint compatibility is determined by
   the checkpoint format version, exact canonical module identity, and execution
   profile — not by silently treating a PBC version as a checkpoint version.

The L2.6 review found that the then-current runtime could not implement the
owner-directed default semantics safely: `VmClosure` lacked default-value
storage, invocation required exact positional arity, and checkpoint closure
records did not contain defaults. L2.7 added the runtime prerequisites and
refused unsupported checkpoints; L2.8 hardened failure cleanup. The resolved
semantics and remaining persistence boundary are specified in §6.4 and §11.

---

## 2. Source audit and opcode necessity

### 2.1 Verified v1 facts

| Finding | Source evidence |
|---|---|
| The header contains separate `formatVersion` and `languageVersion` u16 fields at offsets 4 and 6. | `runtime/pbc/PbcDecoder.java` header read, lines 54–65; `runtime/pbc/PbcVerifier.java` lines 124–128. |
| The current decoder and verifier reject every version other than `0x0100`. | `PbcDecoder.java` lines 64–65; `PbcVerifier.java` lines 124–128. |
| `MAKE_FUNCTION` is `0x60` with a U16 **function ID** operand. | `runtime/pbc/PbcOpcode.java`; `docs/runtime/bytecode-specification.md` §11.8. |
| The verifier already resolves the function ID and checks lexical ownership. | `PbcVerifier.java` `validateInstructionReferences`, `MAKE_FUNCTION` case, lines 1223–1229. |
| The VM already resolves the same ID through `moduleView.function(functionId)`. | `VmExecutionContext.makeClosure`; `VmModuleView.function(int id)`. |
| The current verifier and compiler both hard-code `MAKE_FUNCTION` as a `+1` stack operation and `CALL` as `argumentCount + 1` inputs. | `PbcVerifier.instructionResultHeight`; `compiler/InstructionEmitter.stackResult`. |
| `CALL` is `0x61` with a U16 argument count; the VM receives only that count. | `PbcOpcode.java`; `VmExecutionContext.call(frame, argumentCount)`. |
| Sections 7 and 8 are source-map/debug optional sections, not free metadata space. | `docs/runtime/bytecode-specification.md` §5.2–§5.3; `PbcVerifier.validateFeatures` lines 1450–1456; `PbcCodecTest.optionalSectionsSurviveRoundTrip`. |
| The current encoder/decoder treat every section ID `>= 7` as an opaque optional section with zero element count. | `PbcEncoder.payloads` lines 105–125; `PbcDecoder.validateSectionCount` lines 190–201. |
| Closures currently contain only function ID, name, identity, and capture environment. | `runtime/vm/VmClosure.java`; `VmCheckpointGraph` `CLOSURE` node; `VmCheckpointRestorer.allocateClosuresAndBuiltins`. |
| Checkpoints hash the canonical encoded PBC module and execution profile. | `VmCheckpointCodec.encode` and `decode`; `moduleHash`/`profileHash` checks. |

### 2.2 Why `MAKE_FUNCTION_V2` is not necessary

The existing opcode already carries the exact key needed for signature lookup:

- `PbcInstruction` records both the containing `functionId` and the instruction
  `operand`. For `MAKE_FUNCTION`, the operand is the target function ID.
- `PbcVerifier.validateInstructionReferences` already checks that the target is
  a valid non-module function lexically owned by the current function. Once v2
  signature records are decoded and validated, the verifier can use the same
  target ID to obtain the target's default count `D`.
- `PbcVerifier.instructionResultHeight` is an instance method with access to the
  decoded function table and instruction operand. It can therefore compute a
  v2 stack effect of `height - D + 1`; it does not need a new opcode merely to
  perform lookup.
- `VmExecutionContext.makeClosure` already receives that function ID and calls
  `moduleView.function(functionId)`. A v2 implementation can obtain the same
  signature record there and attach the evaluated defaults to the new closure.
- For a v1 module, or a v2 signature record with no defaults, `D = 0`; the
  resulting rule is exactly the current `[] -> [closure]` behavior.

There is one real implementation requirement: the compiler's
`InstructionEmitter.stackResult` currently has no signature table and its
`Instruction` record does not carry the containing function ID. The compiler
must supply the same signature-aware stack-effect resolver used by the
verifier, and `CompilerEngine` must emit default expressions before
`MAKE_FUNCTION`. That is a coordinated compiler/verifier/VM change, not a
format reason to add `MAKE_FUNCTION_V2`.

If owner review rejects context-dependent stack effects for an existing opcode,
the fallback is a separately approved `MAKE_FUNCTION_V2`; it is **not** the
recommended final format.

### 2.3 Why `CALL_V2` is necessary

`CALL` cannot represent the required call forms with its current operand:

- Its U16 operand is only a count; there is no place for keyword-name indices.
- There is no representation for `*args` list expansion or `**kwargs` dict
  expansion.
- `VmExecutionContext.call` receives only `argumentCount`, so the current VM
  has no call-site descriptor identity.

Overloading the existing operand as a descriptor index, or adding an implicit
call-site-offset side channel, would change the meaning of an existing opcode
or make verification depend on implicit context. A new fixed-length opcode with
an explicit U32 descriptor index preserves `CALL` for ordinary positional calls
and makes every new stack effect and reference verifiable. Opcode `0x63` is the
first free ID after `RETURN` (`0x62`).

### 2.4 Why sections 7 and 8 are not reused

The v1 specification assigns section 7 to source maps and section 8 to debug
metadata. The verifier derives `FEATURE_SOURCE_MAP` (`0x10`) and
`FEATURE_DEBUG_INFO` (`0x20`) from their presence, and codec tests require
their opaque payloads to round-trip. Reusing either ID for signatures or call
descriptors would conflict with those existing semantics and feature flags.
The new high IDs are claimed only for `formatVersion = 0x0200`; v1 files with
unknown optional high sections retain their existing opaque meaning.

---

### 2.5 Generator opcode reservation (L3.1)

The collision audit found `0x92` unused. L3.1 reserves `YIELD_VALUE = 0x92` only
for `formatVersion = 0x0200` and `languageVersion = 0x0200`, with no operand and
stack effect `[value] -> []`. V1 decoding rejects it as unknown/reserved;
scheduler `YIELD = 0x90` and `HALT = 0x91` are unchanged. Generator function IDs
are derived from each non-module function's own verified instructions and returned
in `PbcVerificationResult`; no caller-controlled generator flag or reserved field
is introduced. Feature bit `0x08` remains scheduler-only. Verified V2 fixtures
and source-compiled generator modules execute `YIELD_VALUE`; ordinary source
continues to emit V1.

## 3. Container, header, and version dispatch

### 3.1 Common container (unchanged)

```text
32-byte fixed header
20-byte section directory entries, sorted by ascending section ID
section payloads, contiguous in directory order
8-byte footer: u32 FOOTER_MAGIC ("PBCF") + u32 whole-file CRC32
```

All multibyte integers remain big-endian. Offset, length, count, and allocation
arithmetic must use checked wide arithmetic. The footer CRC covers every byte
from offset 0 through the footer magic, inclusive; each directory CRC covers
only its section payload. CRC-32 remains corruption detection, not
authentication.

### 3.2 Exact header rules

| Offset | Field | v1.0 rule | v2 proposal |
|---:|---|---|---|
| 0 | `magic` u32 | `0x50424330` | unchanged |
| 4 | `formatVersion` u16 | `0x0100` | `0x0200`; selects binary layout |
| 6 | `languageVersion` u16 | `0x0100` | independent semantic version; see §10 |
| 8 | `compilerVersion` u16 | nonzero packed producer version | unchanged meaning; producer only |
| 10 | `reserved16` u16 | zero | **zero; never reused** |
| 12 | `featureFlags` u32 | known low bits only | known low bits only; **high bits remain zero** |
| 16 | `headerSize` u32 | `32 + 20 * sectionCount` | same formula |
| 20 | `sectionCount` u16 | at least 6, within profile limit | at least 8, within profile limit |
| 22 | `directoryEntrySize` u16 | 20 | 20 |
| 24 | `reserved32a` u32 | zero | **zero; never reused** |
| 28 | `reserved32b` u32 | zero | **zero; never reused** |

The existing feature bits keep their v1 meanings:
`0x01` exceptions, `0x02` modules, `0x04` closures, `0x08` yield, `0x10`
source map, and `0x20` debug info. Their values are recomputed from module
metadata exactly as in v1. **No new high feature bit is assigned in the initial
v2 design.** Advanced signatures and calls are identified by the format
version, known section IDs, and opcodes; this avoids giving reserved v1 bits a
new meaning. Function `resourceFlags` likewise retain their existing low-bit
meaning.

### 3.3 Required dispatch algorithm

A v2-capable loader must use this order:

1. Bound the input and read `magic`; reject a bad magic.
2. Read `formatVersion` and select the binary decoder family:
   `0x0100` → v1 layout, `0x0200` → v2 layout, anything else →
   `PBC_VERSION_UNSUPPORTED`.
3. Read `languageVersion` and the remaining fixed header fields, and select
   the semantic verifier/profile using the selected binary family's rules. In
   particular, never parse the section directory with v2 rules for a v1 file or
   vice versa. An unsupported language version or unsupported
   format/language combination fails before section payload interpretation or
   execution.
4. Validate the directory, bounds, CRCs, and footer; decode all required
   sections and instructions; run complete structural, metadata, reference,
   feature, and control-flow verification.
5. Only after successful verification may a VM module view or execution session
   be created.

The current decoder reads the fixed header before its version check; the future
implementation must preserve the essential invariant that **no version-specific
section or instruction bytes are interpreted before dispatch**.

---

## 4. Exact section and decoding rules

### 4.1 V1 rules remain unchanged

For `formatVersion = 0x0100`:

- Sections 1–6 are mandatory, flags `1`, with their existing record layouts and
  limits.
- Sections 7–8 are optional, flags `2`, element count zero, with opaque payloads.
- IDs `0x0000` and `0x0009`–`0x00FF` are invalid.
- Unknown IDs `>= 0x0100` are optional, flags `2`, element count zero, with
  opaque payloads; they do not acquire execution semantics.
- Unknown mandatory sections, unknown opcodes, nonzero reserved fields, and
  unsupported versions are rejected. Unknown opcodes are never skipped because
  their length and stack effect are unknown.

### 4.2 V2 section directory

For `formatVersion = 0x0200`, the following rules apply:

| Section ID | Flags | Element count | Payload meaning |
|---:|---:|---|---|
| `0x0001`–`0x0006` | `1` (mandatory) | existing v1 meanings | Existing constant, name, function, module, exception, and instruction sections. Function records remain byte-identical to v1. The instruction stream may contain the v2 `CALL_V2` opcode. |
| `0x0007`–`0x0008` | `2` (optional) | `0` | Existing opaque source-map/debug payloads; unchanged meanings and feature bits. |
| `0x0009`–`0x00FF` | — | — | Invalid. |
| `0x0100` | `1` (mandatory) | exactly the function count from section 3 | Dense function signature records, in function-ID order; schema in §5. |
| `0x0101` | `1` (mandatory) | number of call descriptor records, bounded by `maxInstructions` | Dense call descriptors; schema in §7. May be empty when there are no `CALL_V2` instructions. |
| `>= 0x0102` | `2` (optional) | `0` | Unknown opaque extension payloads; no execution semantics. Unknown mandatory high sections are rejected. |

Every required section must occur exactly once. The directory remains strictly
ordered, payloads remain contiguous, and the final payload must end at the
footer. The profile's existing section, file, section-size, and optional-
extension limits still apply. The two new known mandatory sections are not
unknown optional extensions and are not counted as such. Their flags and counts
are interpreted only for `0x0200`; a v1 file containing the same numeric IDs
retains the v1 opaque optional-section rules and is never reinterpreted.

**Why mandatory known sections?** Signature and call descriptors determine
stack effects and argument binding. A loader must not be allowed to ignore them
as opaque metadata and then execute with different semantics. Empty call
descriptor payloads keep modules that do not use `CALL_V2` valid without making
the metadata optional.

### 4.3 Decode and validation requirements

- Decode section 3 with the existing v1 function-record layout. Do not append
  fields to function records or reuse their reserved fields.
- Decode sections `0x0100` and `0x0101` into typed v2 records. The current
  `optionalSectionPayloads` opaque map is not sufficient for execution metadata;
  the future module model must retain these records explicitly.
- Validate each section's declared count and containing length before allocating
  its records. After decoding, require exact payload consumption with no
  trailing bytes and recompute the expected section length.
- Decode instructions with fixed opcode/operand widths. `CALL_V2` has a U32
  operand and therefore a five-byte instruction encoding; there are no
  variable-length instructions.
- Run all applicable v1 metadata, reference, exception, feature, CFG,
  stack-height, and `max_stack` checks (using the selected version's container
  rules) in addition to the v2 checks. Any failure rejects the whole module
  before execution.

---

## 5. Exact function signature schema

### 5.1 Section `0x0100` record layout

The section contains one record per function, in dense function-ID order. Its
`elementCount` must equal section 3's function count. Each record is:

```text
u16 signature_flags;
    bit 0 (0x0001) EXTENDED_SIGNATURE
    bits 1–15 reserved, must be zero
u16 declared_parameter_count;   // N: all logical parameters
u16 positional_parameter_count; // P: must equal function.parameterCount
u16 reserved;                   // zero
if (signature_flags & EXTENDED_SIGNATURE) != 0:
    u16 parameter_flags[N];
```

Thus a record is 8 bytes when not extended, or `8 + 2 * N` bytes when extended.
There is no padding and no trailing payload.

A **non-extended** record describes a legacy v1-style signature: `N = P`, all
parameters are positional-only, there are no defaults, no variadic parameters,
and no keyword-only parameters. It has no parameter-flags array. Function 0
(the module function) must be non-extended with `N = P = 0`.

An **extended** record contains exactly `N` flags, one per declared parameter.
Declared parameters occupy the first `N` local slots in declaration order, and
parameter index `i` maps to local slot `i`. The first `P` slots are the v1
positional parameter slots and retain the `PARAMETER` flag. Slots `P` through
`N-1` are keyword-only or variadic-keyword slots and remain non-parameter
local slots under the existing v1 flag rule; no reserved flag bit is reused.
The existing function-record `parameterCount`
therefore keeps its v1 meaning: it is the number of leading **positional**
parameter slots, including a variadic positional parameter. The signature
record supplies the additional total declared count `N`; it does not redefine
the function record or spend reserved local-slot flag bits.

### 5.2 Parameter flag bits

| Bit | Name | Meaning |
|---:|---|---|
| `0x0001` | `POSITIONAL_ONLY` | May receive positional arguments only; cannot be passed by keyword. |
| `0x0002` | `HAS_DEFAULT` | Has a runtime-evaluated default value stored on each created closure. |
| `0x0004` | `VARIADIC_POSITIONAL` | Collects remaining positional arguments into a guest list. |
| `0x0008` | `VARIADIC_KEYWORD` | Collects remaining keyword arguments into a guest dictionary. |
| `0x0010` | `KEYWORD_ONLY` | Must be supplied by keyword; cannot receive a positional argument. |
| `0xFFE0` | reserved | Must be zero. |

In an extended record, a parameter with no flags is an ordinary
positional-or-keyword parameter. `POSITIONAL_ONLY` and `KEYWORD_ONLY` are
mutually exclusive. Variadic parameters cannot have defaults.

### 5.3 Ordering and validity rules

The verifier must enforce all of the following:

1. `N` and `P` are within `maxParameters`, `P` equals the function record's
   `parameterCount`, `N >= P`, and `N <= localCount`. The flags array length is
   exactly `N`. Declared parameters occupy the first `N` local slots; existing
   local-name uniqueness and the v1 parameter-flag ordering checks remain in
   force.
2. The first `P` parameters are the positional parameter slots. None of them
   may have `KEYWORD_ONLY` or `VARIADIC_KEYWORD`. Parameters at indices `P`
   through `N-1` must be `KEYWORD_ONLY`, except that a final
   `VARIADIC_KEYWORD` may occupy index `N-1`.
3. At most one `VARIADIC_POSITIONAL` and at most one `VARIADIC_KEYWORD` are
   allowed. If `VARIADIC_KEYWORD` is present, `N > P`, it is the last parameter
   at index `N-1`, and it cannot have `POSITIONAL_ONLY`, `HAS_DEFAULT`,
   `VARIADIC_POSITIONAL`, or `KEYWORD_ONLY`.
4. `VARIADIC_POSITIONAL`, if present, must be the last parameter in the
   positional prefix (index `P-1`). It cannot have `POSITIONAL_ONLY`,
   `HAS_DEFAULT`, or `KEYWORD_ONLY`, and no ordinary positional parameter may
   follow it. This also makes a bare `*` representable as the first
   `KEYWORD_ONLY` parameter at index `P` without a variadic positional slot.
5. Within the positional prefix, once an ordinary positional parameter has a
   default, every later ordinary positional parameter must also have a default.
   The variadic positional parameter is exempt and must be last as described
   above. Required keyword-only parameters may follow defaulted parameters.
6. `HAS_DEFAULT` is invalid on either variadic parameter. The default count `D`
   is the number of `HAS_DEFAULT` flags in parameter order.
7. `POSITIONAL_ONLY` and `KEYWORD_ONLY` are mutually exclusive. A parameter
   after the positional prefix cannot be `POSITIONAL_ONLY` or
   `VARIADIC_POSITIONAL`.

These rules support required, defaulted, positional-only, keyword-only,
`*args`, `**kwargs`, and combined signatures, including:

```text
def configure(host, port=25565, *args, secure=False, **kwargs)
def configure(name, *, enabled=True)
```

### 5.4 Signature validation before execution

Signature records are validated before control-flow/stack verification. The
verifier rejects malformed counts, reserved bits, invalid ordering, duplicate
parameter names through the existing local-slot checks, invalid function
mapping, and any inconsistent default count. If signature metadata is invalid,
the module is not executed and no stack effect is inferred from it.

---

## 6. `MAKE_FUNCTION` and default evaluation semantics

### 6.1 Reused opcode and exact stack contract

`MAKE_FUNCTION` remains opcode `0x60` with a U16 function ID. For a v2 target
signature with `D` defaulted parameters, its stack contract is:

```text
input:  [..., S, d0, d1, ..., d(D-1)]
output: [..., S, closure]
```

Here `S` is the pre-existing operand stack, and the `D` default values are the
top `D` values in parameter declaration order (`d0` is deepest among the
defaults, `d(D-1)` is top). If the input height is `H`, verification requires
`H >= D` and computes the result height as `H - D + 1`. For `D = 0`, this is the
unchanged v1 `+1` operation.

The VM resolves the target signature by the existing function ID, captures the
current lexical environment as it does today, attaches a dense `D`-entry default
array to the new closure, and pushes the closure. The array is ordered by the
defaulted parameters' declaration order: entry `j` belongs to the `j`-th
parameter with `HAS_DEFAULT`, skipping non-defaulted parameters. There is no
sentinel value in this array. The verifier computes the same `D` from the
validated target signature. The compiler must use the same resolver when
calculating `max_stack`.

### 6.2 Definition-time evaluation and compiler lowering

For a definition such as:

```python
def f(first, second=expression_one, third=expression_two):
    ...
```

the compiler emits the default expressions **in the enclosing function**, in
parameter declaration order, immediately before `MAKE_FUNCTION f`:

1. Evaluate `expression_one`.
2. Evaluate `expression_two`.
3. Execute `MAKE_FUNCTION f`, which consumes the two values and creates the
   closure with defaults `[expression_one_value, expression_two_value]`.

The nested function's body does not re-evaluate defaults on calls. Default
expressions are evaluated in the definition site's lexical environment and may
capture enclosing bindings normally. Initial v2 default expressions are
synchronous and non-yielding; asynchronous/suspended default evaluation is
deferred to a later milestone with an explicit checkpoint design.

If default evaluation raises, the definition fails before the closure is
created or bound. There is no partially initialized function object.

### 6.3 Missing values, null, and mutable defaults

- A parameter omitted by a call receives its closure's stored default value.
- An explicitly supplied `None` is an assigned value and does **not** trigger
  the default. Missing and explicit null are always distinguishable.
- Defaults are evaluated once per function definition execution, not once per
  call and not at module load unless the definition executes then.
- The resulting values are stored on the closure and shared by all calls of
  that closure. **Mutable defaults are shared**: if a default is a list or
  dict, every call that omits the parameter receives the same value identity.
  The binder does not clone it. This is intentional, documented semantics, not
  an accidental Python-style side effect.
- Different executions of the same definition site create different closures
  and therefore evaluate and retain separate default values.
- Each closure's default array length must equal its signature's `D`; the binder
  maps parameters to entries by default ordinal, never by treating a guest
  `None` or any other value as a missing-default marker.

### 6.4 GC and persistence

L2.7 added dense closure default storage and included every default in GC
reference traversal and logical allocation accounting. `VmExecutionContext`
uses the centralized binder and the extended frame-binding path for all
declared parameter slots. L2.8 verified cyclic defaults and hardened cleanup so
that a failed nested capture cannot leave a partially allocated parent
environment registered. While default values remain on the operand stack they
are roots; the closure is registered before the temporary stack values are
replaced, and failed construction releases partial ownership.

`VmCheckpointGraph` and `VmCheckpointRestorer` still implement only checkpoint
version 1's V1 closure representation. PBC stores signature metadata and default
**expressions in code**, not evaluated default values. Active closure defaults
are runtime state and must be handled by the checkpoint rules in §11. Until a
compatible checkpoint representation exists, a V2 session is refused with
`CHECKPOINT_NOT_ELIGIBLE` rather than silently dropping defaults or module
identity.

---

## 7. Exact `CALL_V2` descriptor and stack layout

### 7.1 Opcode and section `0x0101` schema

`CALL_V2` is opcode `0x63` with a U32 operand. The operand is a zero-based index
into the dense call descriptor section. The mandatory section's `elementCount`
is the number of descriptor records and may be zero only when the module has no
`CALL_V2` instructions. The initial compiler emits descriptors in first-use
order; the format permits any dense ordering because every record and reference
is independently validated.

Each descriptor record is:

```text
u16 flags;
    bit 0 (0x0001) EXPAND_POSITIONAL
    bit 1 (0x0002) EXPAND_KEYWORD
    bits 2–15 reserved, must be zero
u16 positional_count;       // F: fixed positional arguments
u16 keyword_count;          // K
u16 reserved;               // zero
u32 keyword_name_indices[K]; // explicit keyword names in stack order
```

The record size is `8 + 4 * K` bytes. `F` and `K` are bounded by
`maxCallArguments` (and `K` by `maxParameters`). The fixed argument-slot total

```text
A = F + K + (EXPAND_POSITIONAL ? 1 : 0) + (EXPAND_KEYWORD ? 1 : 0)
```

must not exceed `maxCallArguments`. Every keyword name index must be a valid
name-table index, not `NO_NAME`; duplicate explicit keyword names in one
descriptor are invalid. The section count is bounded by `maxInstructions`, the
existing ceiling on the number of possible call sites, and every `CALL_V2`
operand must be strictly less than `elementCount`. Every descriptor record is
validated even if it is not referenced; unreferenced records cannot affect
execution but remain subject to the same bounds and size limits.

### 7.2 Exact stack layout and effect

Values are shown bottom-to-top. The descriptor describes:

```text
[callable,
 p0, ..., p(F-1),
 (listExpansion if EXPAND_POSITIONAL),
 k0, ..., k(K-1),
 (dictExpansion if EXPAND_KEYWORD)]
```

`ki` is the value for `keyword_name_indices[i]`. The expansion list, when
present, is one list value; the expansion dictionary, when present, is one dict
value. They are not variable-length instruction operands.

For input height `H`, verification requires `H >= A + 1` and computes:

```text
result height = H - A
```

The instruction consumes the callable and all `A` argument/expansion slots and
pushes one result. This is the same net stack shape as `CALL`, but `A` and the
expansion positions come from a validated descriptor rather than only a count.

### 7.3 Evaluation order and runtime normalization

The source grammar and compiler must use this deterministic order:

1. Evaluate the callable.
2. Evaluate fixed positional expressions and any `*args` expression from left
   to right.
3. Evaluate explicit keyword values from left to right.
4. Evaluate the final `**kwargs` expression, if present.

Positional or starred positional arguments after an explicit keyword argument
are rejected by the initial grammar; `**kwargs` must be last. The compiler must
not reorder side-effecting expressions to fit a different stack layout.

At runtime the VM:

1. Removes the callable and all descriptor argument/expansion slots as one
   bounded group, preserving their bottom-to-top order. It then reads fixed
   positional values, the optional list expansion, explicit keyword values, and
   the optional dictionary expansion in descriptor order.
2. Requires the expansion values to be a guest list and guest dict. It checks
   both expansion sizes and the complete normalized argument count before
   copying collection elements or validating expanded keyword keys. Thus an
   already-detectable resource-limit failure cannot be hidden by a later key
   type error, and no values are truncated.
3. Produces a normalized ordered call containing fixed positional values followed
   by flattened positional values, and explicit keywords followed by dictionary
   entries. Explicit keyword order and dictionary insertion order are preserved
   for deterministic diagnostics and binding.
4. Invokes the centralized binder or the appropriate versioned host/legacy
   adapter described in §8. Wrong expansion types, duplicate keyword assignments,
   and invalid keys produce controlled guest failures.

### 7.4 Verification and errors

Before execution, the verifier checks descriptor index bounds, all counts and
reserved bits, name indices and duplicates, the exact stack effect, control-flow
joins, and `max_stack`. Malformed
descriptors, invalid expansion stack shapes, and stack underflow fail
verification. Unknown keyword names, duplicate positional/keyword assignment,
missing required parameters, and wrong runtime expansion types are guest
calling-convention errors (`TypeError`-class), not host exceptions. Resource
limit violations retain the existing hard/resource error behavior.

---

## 8. Central argument binder and cross-version adapters

### 8.1 Guest argument-binding algorithm

All guest-defined v2 functions use one binder. Given normalized positional
values and ordered keyword entries:

1. Bind fixed positional-capable parameters in declaration order. If there is
   no `VARIADIC_POSITIONAL`, too many positional values are a guest `TypeError`.
2. If `VARIADIC_POSITIONAL` exists, collect all remaining positional values into
   a new guest list (possibly empty) and bind it to that parameter.
3. Resolve each keyword name against declared parameters. Ordinary parameters
   accept keywords unless `POSITIONAL_ONLY`; keyword-only parameters accept
   keywords; variadic parameters do not accept a keyword named after themselves.
   A keyword for a positional-only or otherwise non-keyword parameter is either
   collected by `**kwargs` or rejected as unknown, according to whether that
   variadic keyword parameter exists.
4. Reject a keyword that duplicates an already positional assignment, duplicate
   keyword assignments, unknown keywords without `**kwargs`, and missing
   required parameters with guest `TypeError` diagnostics.
5. Collect all unmatched keyword entries into a new guest dict for
   `VARIADIC_KEYWORD`, preserving deterministic order. Without that parameter,
   any unmatched entry is an unknown-keyword error.
6. For every unassigned non-variadic parameter with `HAS_DEFAULT`, bind the
   closure's dense default array entry at that parameter's default ordinal (the
   number of `HAS_DEFAULT` parameters before it in declaration order). Explicit
   `None` counts as assigned. If an unassigned parameter has no default, raise
   missing-required-argument `TypeError`.
7. Bind the resulting values to local slots in parameter index order. The first
   `P` slots use the existing positional parameter/cell path; the remaining
   declared slots require the v2 frame-binding path, including cell-backed
   initialization, because the current `bindParameter` method only accepts slots
   below the function record's positional `parameterCount`. Variadic parameters
   receive their list or dict even when empty.

Error precedence is deterministic: resource/limit failures are reported first;
then positional arity errors; then keyword entries in normalized call order for
duplicate or unknown keywords; then missing required parameters in declaration
order. No diagnostic depends on hash iteration order.

The binder never invokes host code and never exposes a host callable as a guest
function. Host built-ins and device functions remain behind explicit adapters
with their own validated calling conventions and capability checks.

### 8.2 Cross-version invocation

A callable must retain its **defining module's format version** (or an
equivalent verified signature kind). L2.7 stores the defining `VmModuleView` on
each closure and frame. The caller's version is never used to interpret a
callee's signature. Same-container legacy/V2 adapter paths are supported, but
invocation of a closure whose defining view differs from the executing context
is rejected with `MODULE_IMPORT_UNAVAILABLE` until a safe loader exists. See
[pbc-v2-audit.md](pbc-v2-audit.md) §4 for the exact boundary and future loader
state requirements.

| Caller → callee | Required adapter behavior |
|---|---|
| v1 → v1 | Existing exact positional arity behavior. |
| v1 → v2 | The v1 `CALL` supplies only positional values. Pack them with an empty keyword map and invoke the v2 binder. Defaults may apply; unsatisfied required keyword-only parameters produce guest `TypeError`. |
| v2 → v2 | Use the centralized binder with the callee's signature. |
| v2 → v1 | Normalize the call, then use a legacy adapter. It accepts only an empty final keyword map; positional values, including any flattened `*args`, must exactly match the v1 parameter count. Nonempty keyword entries, including a nonempty `**kwargs` expansion, produce guest `TypeError`; an empty expansion is equivalent to no keywords. It does not synthesize defaults or variadic values. |
| any → host built-in/device function | Use the host adapter. Positional-only host APIs reject keyword calls unless they explicitly declare and validate a keyword convention. Capability checks remain mandatory. |

Both v1 and v2 modules may be loaded by one v2-capable runtime. A v1-only
runtime rejects a v2 container at the format-version check. Cross-version module
imports must preserve the defining module identity and use these adapters; no
raw host object or unrestricted callable crosses the boundary.

---

## 9. Runtime, compiler, GC, and persistence architecture

L2.6 identified the following implementation requirements. L2.7 implemented
the decoder, verifier, VM, closure, and binder foundations; L2.8 audited and
hardened them. The Stage 3 source-to-VM path implemented generator-specific V2
compilation; compiler migration for other features, foreign-module loading, and
checkpoint V2 remain future work:

| Component | Required future work |
|---|---|
| `PbcDecoder` / `PbcEncoder` | **L2.7 implemented; L2.8 audited:** explicit format/language dispatch, typed v2 sections, fixed `CALL_V2` decoding, canonical encoding, and complete bounds/CRC validation. |
| `PbcVerifier` | **L2.7 implemented; L2.8 audited:** v2 headers/sections/signatures/descriptors, signature-derived stack effects, and retained v1 checks. |
| `CompilerEngine` / `InstructionEmitter` | **Generator path implemented:** emit verified V2 for generator-containing modules and lower `yield` to `YIELD_VALUE`; ordinary output remains v1. Advanced argument/default Phase B migration remains future work. |
| `VmModuleView` / `VirtualMachine` | **L2.7 implemented:** typed v2 metadata and defining-module identity; reused `MAKE_FUNCTION` and `CALL_V2`; centralized binder/adapters. Foreign-module loading remains future work. |
| `VmClosure` / frame binding | **L2.7 implemented; L2.8 hardened:** default values and defining-module identity, GC retention, all parameter categories, and failure-safe capture cleanup. |
| Host/device adapters | **Current boundary:** explicit positional/keyword conventions and capability checks; never bypass guest validation. |
| Checkpoint model | **V1 preserved; V2 future work:** add a separately versioned representation for closure defaults and new runtime state, or continue refusing unsupported sessions. |

No host filesystem, process, reflection, arbitrary Java object, or unrestricted
network capability is introduced. Bytecode and checkpoints never grant device
capabilities.

---

## 10. Version compatibility and minor versions

### 10.1 Independent format/language matrix

The initial supported combinations are:

| `formatVersion` | `languageVersion` | V1-only reader | V2-capable reader |
|---:|---:|---|---|
| `0x0100` | `0x0100` | Supported; exact existing v1 behavior | Supported legacy module |
| `0x0100` | `0x0200` | Rejected | Rejected initially: new language semantics require the v2 container |
| `0x0100` | any other value | Rejected | Rejected |
| `0x0200` | `0x0100` | Rejected at format dispatch | Supported only with non-extended signatures and no `CALL_V2`; binary container is still v2 |
| `0x0200` | `0x0200` | Rejected at format dispatch | Supported full v2 semantics |
| `0x0200` | any other value | Rejected | Rejected as unsupported language version/combination |
| any other format | any language | Rejected | Rejected before version-specific decoding |

This matrix keeps the axes independent without guessing. A v2 container can
carry language 1.0 semantics for a legacy subset, but its binary format is still
v2 and a v1-only reader rejects it. A future version may explicitly allow
additional combinations when every required feature is representable.

### 10.2 Minor versions and unsupported features

- Versions remain packed `(major << 8) | minor`. Unknown majors are always
  rejected. A reader accepts a minor version only when it explicitly declares
  support for that version or a compatible range; it never silently treats an
  unknown minor as the latest known version.
- Within one major, a minor version may add only explicitly specified compatible
  features. Changes to mandatory layout, existing operand meanings, or required
  execution semantics require a new major version. The signature-derived
  `MAKE_FUNCTION` rule is part of the new `0x0200` major; v1 retains its original
  fixed `+1` rule.
- A known format/language version does not imply that every feature is
  implemented. If a module uses an unsupported opcode, known section, signature
  flag, call form, or language feature, loading/verification fails with a
  controlled unsupported-feature diagnostic before execution. It is not
  silently downgraded or partially executed.
- Unknown optional opaque sections may be ignored only under the explicit
  section rules above. Unknown mandatory sections and unknown opcodes are
  rejected. Signature and call descriptor sections can never be ignored when
  they are required for verification or execution.
- Device profiles may impose lower resource limits or deny capabilities. Those
  failures remain controlled load/admission/call errors as defined by the
  existing security model; bytecode never grants a capability.

---

## 11. Checkpoint compatibility and migration rules

### 11.1 Current source constraints

`VmCheckpointCodec` currently uses its own `VMCKPT1` magic and `VERSION = 1`.
It hashes the canonical encoded PBC module and the execution profile and
rejects a mismatch with `CHECKPOINT_COMPATIBILITY`. Its closure graph node
contains only function ID and capture environment. The restorer validates
function IDs, instruction positions, frames, and exception regions against the
supplied module.

Therefore:

- The checkpoint format version is independent of the PBC format version.
  The profile hash must cover every execution-affecting profile setting; adding
  a setting without updating that identity must make old checkpoints
  incompatible rather than silently restoring them.
- Every v2 signature and call descriptor must be included in canonical PBC
  encoding and therefore in the module hash. Identity is the canonical encoded
  module, not merely its source text or a noncanonical container spelling.
  Omitting descriptors from the encoding would make changed signatures
  invisible to checkpoint compatibility checks.
- A changed function signature, parameter order/count, local-slot mapping, code
  range, instruction offset, or exception layout is **not** restorable into an
  existing suspended session. The exact module/profile identity check must
  reject it; frames must never be rebound to a different signature.

### 11.2 Required compatibility rules

| Situation | Required result |
|---|---|
| Supported checkpoint version, exact same canonical module bytes, same execution profile | Restore using that checkpoint version's schema. |
| Checkpoint module hash or profile hash differs | Reject with `CHECKPOINT_COMPATIBILITY`; no partial restore. |
| Function signature/code/metadata changed relative to the checkpoint | Reject, even if some function IDs or offsets happen to match. |
| Unknown or unsupported checkpoint version | Reject safely before graph interpretation or execution. |
| V1 checkpoint for an identical v1 module | Remains supported by v1 runtimes and by v2 runtimes that explicitly support checkpoint version 1. |
| V2 checkpoint for an identical v2 module | Requires a checkpoint implementation that explicitly supports the new checkpoint version and all v2 runtime state. |
| Default-bearing closure in an existing v1 checkpoint schema | Not representable. Refuse checkpointing or require the separately versioned checkpoint extension; never omit defaults. |
| Suspended frame with changed signature/module identity | Reject; never resume with rebound parameters or a different code layout. |

A future checkpoint v2 must preserve each closure's dense default array (with
the signature identity needed to interpret its ordinals), its object identity
and cycles, capture environments, frames, operand stacks, exception regions,
and suspension state. Until that exists, sessions containing such closures are not
checkpoint eligible. Existing v1 checkpoint bytes are never rewritten or
silently converted. Any future migration is an explicit, validated tool step
with owner approval.

---

## 12. Security and verifier invariants

1. **Version isolation:** format dispatch occurs before version-specific section
   or instruction decoding; v1 and v2 bytes are never interpreted with each
   other's layouts.
2. **Reserved data stays reserved:** header reserved fields, function reserved
   fields, local-slot reserved bits, and all new reserved flag bits must be zero.
   No reserved v1 field or feature bit is repurposed.
3. **Complete pre-execution verification:** header, directory, CRCs, sections,
   signatures, call descriptors, references, features, control flow, stack
   heights, and `max_stack` are validated before a session executes. Failure is
   atomic; there is no partial execution.
4. **Static stack effects:** `MAKE_FUNCTION` derives `D` from the validated
   target signature; `CALL_V2` derives its exact stack effect from its validated
   descriptor. Compiler and verifier use the same rules.
5. **No validation bypass:** runtime argument binding always performs keyword,
   duplicate, missing-parameter, variadic, and type checks. Hand-crafted
   bytecode cannot omit them through a sentinel or flag.
6. **Bounded decoding:** counts and lengths are checked against profile limits
   and containing sections before allocation; arithmetic is overflow-checked;
   malformed/truncated input is rejected.
7. **Determinism:** canonical table/section ordering, left-to-right evaluation,
   ordered keyword processing, and deterministic diagnostics are required.
8. **Resource safety:** existing instruction, stack, call-depth, parameter,
   argument, collection, memory, and file limits apply. Expansion cannot bypass
   argument or memory limits.
9. **GC/checkpoint completeness:** closure defaults and all referenced values
   remain reachable and accounted for. Unsupported runtime state is never
   silently omitted from a checkpoint.
10. **Capability separation:** host APIs remain explicit adapters with
    capability checks. No host filesystem, process, reflection, arbitrary Java
    object, or unrestricted network access is exposed.

---

## 13. Migration strategy

1. **L2.5/L2.6 (current):** documentation and review only. Owner reviews the
   final recommendation and open implementation risks.
2. **Phase A, only after approval:** implement versioned v2 decoding,
   verification, typed metadata, reused `MAKE_FUNCTION` semantics, and
   `CALL_V2`, while keeping v1 modules readable and unchanged.
3. **Phase B:** the compiler emits v2 only when v2-only language features are
   used; it continues to emit v1.0 for the existing subset. Default and keyword
   semantics require the runtime closure/binder changes described above.
4. **Phase C:** an optional explicit v1→v2 conversion tool may re-emit modules
   with the v2 header and required sections. Conversion is never automatic and
   never rewrites persisted user data silently.
5. **Checkpoints:** retain existing v1 checkpoint support. Add any v2 runtime
   state through a separate checkpoint version; refuse unsupported sessions
   rather than losing state.

---

## 14. Test strategy for the future implementation

No new executable tests are added in this documentation-only milestone. The
future implementation must include at least:

- Golden v1 byte-for-byte compatibility tests and v2 header/section golden
  tests; unsupported versions, version confusion, truncation, bad CRCs, and
  malformed directory cases.
- Signature schema tests for every parameter category, ordering violations,
  duplicate names, count mismatches, reserved bits, and excessive counts.
- `MAKE_FUNCTION` stack-effect tests with zero and multiple defaults, compiler/
  verifier `max_stack` agreement, underflow, and exceptional control flow.
- `CALL_V2` tests for positional, named, mixed, `*args`, `**kwargs`, combined
  calls, wrong expansion types, duplicate/unknown/missing arguments, descriptor
  bounds, and stack effects.
- Define-time default order, shared mutable identity, explicit `None` versus
  missing values, exceptions during default evaluation, GC retention/cycles,
  and checkpoint persistence of defaults.
- Cross-version caller/callee and host-adapter tests, plus checkpoint tests for
  exact module/profile identity, changed signatures, suspended frames, and
  unsupported checkpoint versions.
- Decoder/verifier fuzzing for both format versions, including crafted
  signatures and call descriptors.

---

## 15. Owner decisions and remaining risks

### Resolved by this review (recommended final decisions)

- **D1:** Reuse the existing container and explicit `formatVersion` dispatch;
  preserve v1 bytes and behavior.
- **D2:** Keep sections 7–8 as source-map/debug metadata. Use known high
  sections `0x0100` (signatures) and `0x0101` (calls), with exact v2 rules.
- **D3:** Do **not** add `MAKE_FUNCTION_V2`. Reuse `MAKE_FUNCTION` with a
  signature-derived stack effect; the existing function ID is sufficient for
  lookup.
- **D4:** Add only `CALL_V2` (`0x63`, U32 descriptor index) for keyword and
  expansion calls; its necessity is demonstrated by the existing CALL operand
  and VM call path. L3.1 separately reserves the generator-only `YIELD_VALUE`
  (`0x92`); the Stage 3 runtime and source-to-VM path enable its verified-V2
  execution for generator-containing modules without enabling compiler-wide
  output.
- **D5:** Use dense signature records with an extended/non-extended flag,
  separate declared and positional parameter counts, and per-parameter flags;
  preserve the existing function record's positional `parameterCount` meaning
  and the local-slot flag semantics.
- **D6:** Use define-time, left-to-right default evaluation with values stored
  on closures and shared mutable defaults. Explicit `None` differs from a
  missing argument. The current runtime's missing closure/checkpoint support is
  documented as a prerequisite, not hidden by another semantic.
- **D7:** Make `formatVersion` and `languageVersion` independent and adopt the
  compatibility matrix in §10. `compilerVersion` remains producer metadata.
- **D8:** Use default-deny minor-version handling: unknown versions and
  unsupported features fail safely; only explicitly compatible additions are
  accepted.
- **D9:** Use one centralized guest binder and explicit legacy/host adapters;
  callables carry their defining module version.
- **D10:** Keep checkpoint versioning independent, require exact module/profile
  identity, reject changed signatures, and refuse unsupported runtime state.

### Remaining implementation risks / approval points

- Reusing `MAKE_FUNCTION` with a signature-dependent stack effect requires a
  coordinated compiler, verifier, and VM change. If that contextual opcode
  semantics is not approved, a new function-creation opcode requires a separate
  owner decision; it is not silently introduced here.
- The L2.6 runtime lacked closure default storage, defining-module identity,
  and checkpoint representation for defaults. L2.7 adds the first two and
  refuses unsupported checkpoint state instead of omitting it.
- Cross-version module calls require a module loader. L2.7 preserves callable
  identity and rejects foreign-module invocation explicitly rather than
  executing with the caller's module state.
- The new high section IDs claim currently opaque extension IDs only for v2.
  Owner approval is required for that allocation; sections 7–8 must not be
  repurposed.
- Initial default expressions are synchronous/non-yielding. Suspended default
  evaluation remains deferred rather than being given ambiguous semantics.

**L2.7 authorized the backward-compatible Phase A runtime foundation. L3.1
authorized the generator frontend/verifier foundation, and the Stage 3 milestones
authorized the verified-V2 generator runtime and source-to-VM path. Compiler-wide
V2 emission for other features, checkpoint restoration, cross-module execution,
releases, and merges remain unauthorized.**

---

## 16. L2.7/L2.8/L3.1 and Stage 3 implementation status and audit boundary

The following behavior is implemented and covered by JDK-only tests:

- Explicit `0x0100`/`0x0200` format dispatch, mandatory V2 sections
  `0x0100`/`0x0101`, bounded signature and call-descriptor decoding, canonical
  encoding, CRC checks, and safe rejection of malformed versions and sections.
- Dense signature validation, including parameter ordering, defaults,
  keyword-only parameters, variadics, reserved bits, local-slot mapping, and
  V1-language restrictions.
- Reused `MAKE_FUNCTION` with signature-derived stack effects and dense
  per-closure default arrays. Defaults are evaluated by the enclosing code
  before the opcode, left-to-right, retained by GC, and shared when mutable.
- `CALL_V2` (`0x63`) with exact descriptor stack effects, ordered keyword and
  expansion normalization, a centralized guest binder, deterministic guest
  errors, legacy/host adapters, and pre-allocation argument limits.
- V1 golden fixtures and the existing PBC/VM regression suite remain valid.
  Ordinary source remains V1; generator-containing, advanced-function, and OOP
  source use their implemented V2 paths, and test-only builders construct
  additional V2 fixtures.
- L3.1 implements V2-only `YIELD_VALUE = 0x92` decoding, `[value] -> []`
  verification, module/version rejection, and verified generator-function IDs.
  The Stage 3 runtime executes lazy generator creation, suspension, resumption,
  iteration, close, exception/`finally` handling, GC ownership, and resource
  limits for verified V2 fixtures and source-compiled generator modules. The
  source-to-VM path emits V2 for generator-containing modules; compiler-wide V2
  emission for other features remains unavailable.

Explicit limitations:

- A closure retains its defining `VmModuleView`, but the current single-module
  execution context rejects invocation of a foreign module's closure with
  `MODULE_IMPORT_UNAVAILABLE`. A safe cross-module loader and per-module
  initialization/state design remain future work; no caller-version inference
  or partial foreign-frame execution is permitted.
- Checkpoint version 1 remains unchanged for V1. V2 sessions are refused with
  `CHECKPOINT_NOT_ELIGIBLE`, and V2 restore is rejected before graph
  interpretation. No default or module identity is silently omitted.
- Source grammar/compiler support for advanced argument syntax and OOP is
  implemented for the approved Stage 4 subset; unrelated compiler-wide V2
  emission remains deferred. The generator-specific source path is also
  implemented. Generator/OOP checkpoint restoration remains outside the
  implemented runtime foundation; the runtime rejects unsupported suspended
  state rather than omitting it.
- L2.8 confirmed and fixed partial capture-cleanup, normalized-call-limit
  precedence, and legacy-adapter diagnostic-precedence defects. See
  [pbc-v2-audit.md](pbc-v2-audit.md) for evidence and the complete adversarial
  test matrix.
