# Language v2 — Stage 4 PBC V2 Evolution Proposal

> **STATUS: DESIGN ONLY — NOT IMPLEMENTED AND NOT YET AN APPROVED FORMAT
> ALLOCATION.** This document proposes an additive OOP semantic profile inside
> the existing PBC V2 container. It does not modify the encoder, decoder,
> verifier, opcode registry, compiler, or persisted data. Owner approval is
> required before any ID is implemented. The approved L2.6/L2.7 architecture and
> Stage 3 behavior remain the baseline; see [pbc-v2-design.md](pbc-v2-design.md).
>
> The central compatibility constraint is that current V2 rules treat section
> IDs `>= 0x0102` as optional opaque extensions. The proposal therefore does
> **not** silently assign `0x0102` a new meaning in existing V2 files. It uses an
> explicitly supported OOP `languageVersion` minor and rejects that version in
> older readers before any section payload is interpreted.

---

## 1. Design goals

1. Preserve PBC v1.0 byte-for-byte and preserve all existing V2 meanings.
2. Reuse the existing `PBC0` container, header, section directory, CRC32, and
   footer; do not create a competing container.
3. Keep `formatVersion` (binary layout) independent from `languageVersion`
   (guest semantics).
4. Represent class layout, inheritance, method ownership, properties, and class
   frame operations with bounded, verifiable metadata.
5. Reuse `MAKE_FUNCTION`, `CALL`, `CALL_V2`, the centralized binder, closure
   defaults, frames, exceptions, and GC wherever their semantics are sufficient.
6. Do not overload module/device `LOAD_ATTR` or reinterpret reserved fields,
   sections 7/8, feature bits, or unknown opaque sections.
7. Reject malformed metadata and unsupported version combinations before any
   execution.

---

## 2. Current V2 compatibility findings

The approved V2 design currently specifies:

| Section | Current V2 meaning |
|---|---|
| `0x0001`–`0x0006` | Existing mandatory constant/name/function/module/exception/instruction sections. |
| `0x0007`–`0x0008` | Optional source-map/debug payloads; meanings and feature bits unchanged. |
| `0x0100` | Mandatory dense function signature records. |
| `0x0101` | Mandatory dense call descriptors for `CALL_V2`. |
| `>= 0x0102` | Optional opaque extension payloads, flags `2`, element count `0`; no execution semantics. |

Existing opcode assignments include `MAKE_FUNCTION = 0x60`, `CALL = 0x61`,
`RETURN = 0x62`, `CALL_V2 = 0x63`, `SETUP_EXCEPT = 0x70`,
`IMPORT_MODULE = 0x80`, `LOAD_ATTR = 0x81`, scheduler `YIELD = 0x90`,
`HALT = 0x91`, and generator `YIELD_VALUE = 0x92`.

Consequences:

- Assigning a new mandatory meaning to `0x0102` under the existing
  `languageVersion = 0x0200` would reinterpret bytes that a current reader may
  legally hold as opaque data. That is not compatible.
- Existing `LOAD_ATTR = 0x81` resolves module/device attributes. Object attribute
  operations need separate instructions rather than a receiver-type overload.
- Existing function records and signature records do not contain owner-class or
  class-frame state. OOP metadata must be separate and verified; reserved
  function fields and local-slot bits must not acquire new meanings.
- `MAKE_FUNCTION` already resolves a function ID and signature-derived defaults.
  It is sufficient for ordinary functions and should not be replaced by
  `MAKE_FUNCTION_V2`.

---

## 3. Proposed version policy

### 3.1 OOP language minor

The recommended additive profile is:

```text
formatVersion   = 0x0200   // existing V2 binary container
languageVersion = 0x0201   // V2 semantics + the explicitly specified OOP profile
```

`0x0201` is packed as major `2`, minor `1`, using the existing
`(major << 8) | minor` rule. It is a **proposed semantic minor**, not a new
container major. The compiler producer version remains informational and is not
a trust or layout selector.

The OOP profile includes all previously supported V2 function, call, and
generator semantics plus the class/member section and OOP instructions below.
It does not change scheduler `YIELD`, generator `YIELD_VALUE`, existing opcode
meanings, or V1 behavior.

The typed class section is conditional, not a new mandatory section for every
module: it is required only when an OOP instruction references class metadata.
Modules without OOP instructions retain the existing section layout. If owner
review determines that the new instruction block or conditional metadata cannot
be introduced as a compatible semantic minor, the fallback is a separately
approved new format major (for example `0x0300`) with an explicit migration
specification. The IDs in this document must not be implemented as a silent
fallback.

### 3.2 Compatibility matrix

| `formatVersion` | `languageVersion` | Required result |
|---|---|---|
| `0x0100` | `0x0100` | Existing V1 layout and semantics; all OOP metadata/opcodes rejected. |
| `0x0200` | `0x0100` | Existing V2 container with legacy language restrictions; OOP rejected. |
| `0x0200` | `0x0200` | Existing approved V2 signatures/calls/generators; `0x0102` remains an opaque optional section under current rules; OOP opcodes rejected. |
| `0x0200` | `0x0201` | **Proposed:** full prior V2 semantics plus the OOP instruction block and conditional typed section `0x0102` when OOP metadata is used. |
| Any other combination | Any | Reject before version-specific payload interpretation or execution. |

A reader that does not know `0x0201` rejects it as an unsupported language
version. It never guesses that the payload is opaque or executes a subset. A
reader that knows `0x0201` must support both the new profile and every older
listed combination; it must not reinterpret older `0x0200` opaque sections.

No new high feature bit is assigned. OOP is identified by the explicit
format/language pair and the known section/instruction set. Existing low feature
bits and reserved header fields retain their meanings and remain zero where
required.

---

## 4. Proposed section `0x0102` — class metadata

### 4.1 Directory rules

For `formatVersion = 0x0200` and `languageVersion = 0x0201`:

- section `0x0102` is **conditional**. If any of the seven OOP instructions is
  present, the section is mandatory, flags `1`, exactly once, and its directory
  `elementCount` is the class-record count `C`;
- if no OOP instruction is present, the section may be absent, or may retain the
  existing optional opaque form (flags `2`, element count `0`). A flags-`1`
  typed section is also permitted and is fully validated, including an empty
  `C = M = 0` payload;
- when the typed section is present, its payload contains `C` class records and
  `M` member records in the layout below; `C` may be zero only when `M` is zero;
- sections `0x0100` and `0x0101` retain their existing mandatory meanings;
- sections `>= 0x0103` remain optional opaque extensions with flags `2` and
  element count `0` unless a later approved specification says otherwise;
- unknown mandatory sections, duplicate sections, invalid flags/counts, invalid
  offsets/lengths, trailing payload bytes, and arithmetic overflow are rejected.
  In particular, an OOP instruction with a missing or opaque `0x0102` section is
  rejected before instruction execution.

This conditional rule avoids changing the mandatory section layout of existing
modules. For `languageVersion = 0x0200`, section `0x0102` retains its current
optional opaque meaning and OOP instructions are rejected. For V1, all existing
high-section rules remain unchanged.

### 4.2 Payload layout

All integers are unsigned 32-bit big-endian values. There is no padding and no
trailing data.

```text
u32 classCount;             // C; must equal directory elementCount
u32 memberCount;            // M
u32 reserved;               // zero

classRecord[classCount];    // dense class ID order
memberRecord[memberCount];  // declaration order, grouped by class
```

Each class record is 32 bytes:

```text
u32 nameIndex;              // valid names-table entry; class name
u32 baseClassId;            // earlier class ID, or NO_CLASS = 0xFFFFFFFF
u32 classFunctionId;        // unique synthetic class-body function ID
u32 firstMemberIndex;       // first memberRecord index for this class
u32 memberCount;            // contiguous member range for this class
u32 fieldCount;             // instance fields declared by this class
u32 classAttributeCount;    // class attributes declared by this class
u32 reserved;               // zero
```

Each member record is 24 bytes:

```text
u32 nameIndex;              // valid names-table entry; member name
u32 visibility;             // 0 public, 1 protected, 2 private
u32 kind;                   // see below
u32 functionId;             // method function, or NO_FUNCTION = 0xFFFFFFFF
u32 slotIndex;              // field/class-attribute slot, or NO_SLOT = 0xFFFFFFFF
u32 reserved;               // zero
```

Member kinds are:

| Value | Kind | `functionId` | `slotIndex` |
|---:|---|---|---|
| `0` | Instance field | `NO_FUNCTION` | Contiguous index among fields declared by this class. |
| `1` | Class attribute | `NO_FUNCTION` | Contiguous index among class attributes declared by this class. |
| `2` | Instance method | Valid class-owned function ID | `NO_SLOT`. |
| `3` | Static method | Valid class-owned function ID | `NO_SLOT`. |
| `4` | Property getter | Valid class-owned function ID | `NO_SLOT`. |
| `5` | Property setter | Valid class-owned function ID | `NO_SLOT`. |

`NO_CLASS`, `NO_FUNCTION`, and `NO_SLOT` are all `0xFFFFFFFF`; their meanings
are determined by the field, not by reusing a reserved function/local flag.

### 4.3 Structural validation

Before instruction verification, the verifier must enforce:

- `C <= maxFunctions`; `M <= maxInstructions`; the complete payload fits the
  section/file limits; all count/offset additions use checked wide arithmetic.
- Class records are dense and unique by class ID. Each `classFunctionId` is a
  valid, unique, non-module function with the required parent/depth relationship
  and `parameterCount = 0`.
- `baseClassId` is `NO_CLASS` or an earlier class ID. Self, forward, and cyclic
  definition references are rejected. Runtime base identity is checked again
  when the class definition executes.
- Each class's `firstMemberIndex + memberCount` is in bounds and does not overlap
  another class's range. Member order is deterministic declaration order.
- Names are valid names-table entries. Duplicate member names are rejected
  except one getter and one setter with the same name and visibility.
- Visibility and kind values are in range; reserved fields are zero; function
  and slot sentinels match the member kind.
- Method/property function IDs are direct class-owned functions. Instance
  methods, `__init__`, and property accessors have the required explicit `self`
  signature; static methods do not. Constructor/property generator restrictions
  and special-method signatures are checked.
- Field and class-attribute slot indices are contiguous and within their
  declared counts. The flattened inherited-plus-local field count is within
  `maxSlots`; inheritance depth is within `maxFunctionParentDepth`.
- Public/protected instance-field names are unique across the MRO. Private names
  are class-scoped and may be redeclared by a subclass.
- A class with flattened fields has an `__init__` in its MRO. Property
  getter/setter pairs have the exact signatures in [oop.md](oop.md).
- The synthetic class function is restricted to the declared class-body subset,
  has no generator yield or source return expression, and satisfies the
  class-frame instruction/return contract below.

The section's canonical encoding must be deterministic so it is included in the
existing canonical module hash. No class metadata is stored only in an opaque
payload when the VM needs to interpret it.

---

## 5. Proposed OOP opcode block

### 5.1 Collision audit and allocation

The following IDs are currently free in the audited opcode registry and form a
contiguous block after `CALL_V2 = 0x63` and before `SETUP_EXCEPT = 0x70`:

| Proposed opcode | ID | Operand | Valid profile |
|---|---:|---|---|
| `BUILD_CLASS` | `0x64` | U32 class ID | V2 / language `0x0201` only |
| `LOAD_CLASS` | `0x65` | None | V2 / language `0x0201` only |
| `MAKE_METHOD` | `0x66` | U32 member ID | V2 / language `0x0201` only |
| `STORE_CLASS_MEMBER` | `0x67` | U32 member ID | V2 / language `0x0201` only |
| `LOAD_SUPER` | `0x68` | None | V2 / language `0x0201` only |
| `LOAD_OBJECT_ATTR` | `0x69` | U32 name-table index | V2 / language `0x0201` only |
| `STORE_OBJECT_ATTR` | `0x6A` | U32 name-table index | V2 / language `0x0201` only |

These are **candidate allocations**, not implemented opcodes. The collision
audit must be repeated before implementation. V1 and language `0x0200` reject
all seven IDs. Existing IDs, including `LOAD_ATTR = 0x81`, scheduler
`YIELD = 0x90`, `HALT = 0x91`, and `YIELD_VALUE = 0x92`, are unchanged.

### 5.2 Why these instructions are necessary

- `BUILD_CLASS` and the class-frame operations are needed to create a class with
  a verified, frame-owned construction context. A guest-supplied class flag or
  hidden mutable local would be easier to forge and would make failed class
  initialization unsafe.
- `MAKE_METHOD` is needed because an ordinary function ID does not identify the
  runtime class object created by a particular class-definition execution. The
  method closure must retain that exact owner class for `super` and visibility.
  This does not require or imply `MAKE_FUNCTION_V2`; ordinary `MAKE_FUNCTION`
  and signature-derived defaults remain unchanged.
- `LOAD_OBJECT_ATTR`/`STORE_OBJECT_ATTR` are separate from module/device
  `LOAD_ATTR`, avoiding incompatible overload of an existing opcode.
- Dynamic object access uses a name-table index so virtual overriding and MRO
  lookup work for receivers whose exact class is not known to the verifier.
  Class-body initialization uses verified member IDs instead, preventing a
  caller from storing into an arbitrary inherited/private member.
- `LOAD_SUPER` is needed to create a receiver/owner-class proxy without exposing
  a callable host object or trusting a caller-supplied super class.
- No `LOAD_METHOD` or `CALL_METHOD` is proposed. Attribute lookup returns a
  first-class bound method and existing `CALL`/`CALL_V2` invoke it through the
  centralized binder.

### 5.3 Exact stack contracts

In the following rules, `D` is the number of defaults in the target method's
validated signature. All instructions have fixed width: U32 operands occupy four
bytes; no-operand instructions occupy one byte.

| Instruction | Stack effect | Additional verification/runtime contract |
|---|---|---|
| `BUILD_CLASS classId` | `[..., base] -> [...]` | Current frame is the matching synthetic class function. `base` is `None` only for `NO_CLASS`; otherwise it must be a `READY` class object whose defining module and class-definition ID match `baseClassId`. The exact base object is retained, so repeated class-definition executions remain distinct. Initializes the frame's class context; no guest code runs. |
| `LOAD_CLASS` | `[] -> [class]` | Current class frame has a non-null class object. Returns that exact object. |
| `MAKE_METHOD memberId` | `[..., d0, ..., d(D-1)] -> [..., closure]` | Current class frame and member ID match. Target is a method/static/property member. Defaults are in declaration order and are stored on the new closure. The closure retains the exact current class object and outer capture environment. |
| `STORE_CLASS_MEMBER memberId` | `[..., value] -> [...]` | Current class frame and member ID match. Class attributes accept any value; methods/property accessors require the matching closure owned by this class. Field declarations have no store instruction. |
| `LOAD_SUPER` | `[] -> [proxy]` | Current function is a direct instance method/property/`__init__` with explicit `self` at slot 0. Creates a proxy for that receiver and exact owner class. Rejected in static, ordinary, and nested functions. |
| `LOAD_OBJECT_ATTR nameIndex` | `[receiver] -> [value]` | Name index is valid. Receiver is an object, class, or super proxy at runtime; full MRO/visibility/property lookup is performed by the VM. Property calls require verified stack headroom and atomic cleanup. |
| `STORE_OBJECT_ATTR nameIndex` | `[receiver, value] -> []` | Name index is valid. Receiver is evaluated before value. Field/class-attribute/property-setter rules are enforced by the VM; super proxies and read-only members reject writes. |

For `MAKE_METHOD`, if the input height is `H`, verification requires `H >= D`
and computes `H - D + 1`, exactly as for signature-aware `MAKE_FUNCTION`.
`BUILD_CLASS`, `LOAD_CLASS`, `LOAD_SUPER`, and the attribute instructions have
the fixed effects shown above; no result is inferred from an unverified class
flag.

A bound-method or class-object call retains the existing call-site shape:
`[callable, explicitArg0, ...]` → `[result]`. The receiver stored in the callable
is inserted by the VM/binder and is not an additional caller-stack item.
Property getter/setter internals use ordinary frames; the verifier requires enough
caller stack headroom and the VM restores the exact stack on every exit path.

---

## 6. Compiler lowering proposal

The normal compiler continues to emit V1 for programs that do not use OOP. An
OOP-containing program selects the explicitly approved `0x0200`/`0x0201` path;
there is no silent compiler-wide V2 migration.

A class definition is lowered to a synthetic class function plus the class
record. A simplified declaration example:

```text
# class C(Base):
#     field x
#     a = initializer
#     def m(self, p=default): ...

evaluate Base                         # or LOAD_NONE for no base
BUILD_CLASS classId                   # initializes the class frame

aExpression                           # class attribute initializer; no receiver operand
STORE_CLASS_MEMBER classAttrA

defaultExpression                     # method defaults; class context is in the frame
MAKE_METHOD methodM
STORE_CLASS_MEMBER methodM

LOAD_CLASS                            # return the exact class object
RETURN                                # synthetic class-function return
```

`field x` contributes only to the verified class layout; it has no class-body
runtime store. Class attributes and method defaults execute in source order,
left-to-right. The class name is bound in the enclosing scope only after the
synthetic class function returns successfully.

Ordinary source lowering is:

```text
receiverExpression
LOAD_OBJECT_ATTR nameIndex            # read or bound method
callArguments
CALL or CALL_V2                       # existing call instruction
```

Attribute assignment evaluates the receiver first and the value second:

```text
receiverExpression
valueExpression
STORE_OBJECT_ATTR nameIndex
```

A direct super read starts with `LOAD_SUPER`, followed by the same object
attribute instruction. No compiler fallback may emit V1 when it encounters an
OOP construct; it must produce a precise unsupported/version diagnostic instead.

---

## 7. Verifier and security invariants

The OOP verifier extends, rather than replaces, the existing V2 verifier:

1. **Version isolation.** Select the binary decoder by `formatVersion`, then the
   semantic profile by the exact supported `languageVersion` combination. Never
   interpret V1 bytes with V2 rules or vice versa.
2. **Section completeness.** For language `0x0201`, require a typed section
   `0x0102` whenever an OOP instruction references class metadata; preserve the
   optional opaque form when no OOP instruction is present. Validate flags,
   counts, offsets, lengths, CRCs, ordering, exact payload consumption, and all
   existing sections. Older language versions retain their opaque-section
   behavior.
3. **Metadata before instructions.** Validate every class/member record before
   deriving class layout, method ownership, stack effects, or executing code.
4. **Acyclic bounded inheritance.** Reject self/forward/cyclic base IDs, invalid
   base function ownership, excessive depth, duplicate field layout, and
   overflowing flattened counts.
5. **Verified class frames.** Class-frame opcodes are legal only in the matching
   synthetic class function. Method member IDs and class IDs are bounds- and
   ownership-checked; no caller-controlled owner flag is accepted.
6. **Method signatures.** Validate explicit `self`, static-method restrictions,
   property pairs, constructor/`__eq__` signatures, defaults, variadics, local
   slots, and generator restrictions using the existing signature rules.
7. **Stack and control flow.** Check every new stack effect, default count,
   property-call headroom, class-function return contract, exception region,
   branch target, and generator suspension/resume state. Malformed bytecode is
   rejected before execution, not partially run.
8. **Dynamic lookup safety.** Object attribute opcodes carry validated names,
   not raw slots. Runtime MRO/visibility/state checks are mandatory even when
   the verifier cannot know the receiver's exact class.
9. **Centralized calls.** Bound methods and class objects use the existing call
   instructions and centralized binder. Host/device adapters do not inherit
   guest keyword behavior or bypass capability checks.
10. **Bounded resource use.** Decode and allocate only after count, size, depth,
    stack, memory, and overflow checks. No malformed input can cause an
    unbounded allocation or host exception leakage.
11. **No sandbox weakening.** OOP values are managed guest values. No Java
    reflection, raw host object, filesystem/process/network access, or
    unrestricted callable is exposed.

---

## 8. Cross-version calls, modules, and migration

### 8.1 Same-context adapters

A V1 instruction stream never contains OOP metadata or OOP opcodes. A V1 caller
may receive an existing V2 callable as a value and invoke it only through the
already approved same-context legacy/V2 adapter and centralized binder. This
does not give V1 new syntax or weaken its verifier.

A V2 OOP method implementation must be a class-owned function in the verified
OOP module. A V1 function cannot be installed as a method merely by supplying a
member ID. V2 callers may use existing adapters for ordinary V1 functions, but
class/bound-method/super values retain their defining module and owner identity.
The caller's current language version never determines a callable's version.

Foreign-module class, closure, bound-method, or super-proxy invocation remains
rejected with the existing module error until a safe module loader exists.
Cross-module inheritance is likewise rejected. A future loader must preserve
module-qualified class/member identity, exact base/MRO objects, closure
environments/defaults, visibility context, and capabilities.

### 8.2 Persisted data and conversion

- Existing V1 modules and checkpoints are never rewritten.
- Existing V2 `0x0200` modules retain their current interpretation, including
  opaque high sections.
- New OOP modules use the explicitly approved `0x0201` profile only after owner
  approval and implementation.
- V1 → V2/OOP conversion is an explicit, validated tool step, never an automatic
  load or save operation. It must preserve semantics and produce a new canonical
  module identity.
- Unsupported versions/features fail closed; there is no silent downgrade or
  partial execution.

### 8.3 Checkpoints

OOP-containing execution states are not checkpoint eligible under the current
checkpoint contract. This includes class frames, class/instance values, bound
methods, super proxies, and generator states that retain them. Refusal occurs
before encoding or mutation. A future checkpoint version must serialize the
complete object graph and exact module/class/layout identity; it must never
silently omit defaults, fields, captures, or suspended frames. See
[oop-runtime.md](oop-runtime.md) §8.

---

## 9. Owner approval points

Before implementation, the owner must explicitly approve or revise:

1. `languageVersion = 0x0201` as an additive V2 semantic minor, or the alternative
   new-format-major migration.
2. Conditional typed section `0x0102` and its exact class/member schema.
3. Candidate opcode IDs `0x64`–`0x6A` and their version restrictions.
4. The class-frame instruction model and the decision not to overload
   `LOAD_ATTR` or add `MAKE_FUNCTION_V2`/`LOAD_METHOD`/`CALL_METHOD`.
5. Single inheritance only, declared-only fields, visibility rules, explicit
   read-only `self`, direct-method `super()` with capturable proxies, and the
   restricted initial class-body subset.
6. Object equality/bound-method equality and the proposed resource limits.
7. Continued checkpoint refusal and cross-module rejection until their separate
   designs are approved.

Until those decisions are approved, this document is a design artifact only and
no opcode or format allocation is considered implemented.
