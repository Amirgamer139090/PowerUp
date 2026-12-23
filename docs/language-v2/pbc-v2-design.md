# Language v2 — PBC v2 Architecture & Migration Design

> **Status: DESIGN ONLY (L2.5).** This document specifies a proposed PBC v2
> format. **Nothing here is implemented.** PBC v1.0 (`0x0100`) is frozen and
> remains permanently supported. No opcode, header field, section layout, or
> runtime behavior is changed by this milestone. Owner approval is required
> before any implementation begins.

All claims about the current implementation cite actual source files. All
proposals are labeled **PROPOSED** and require owner approval.

---

## 1. Design goals

1. **Backward compatibility.** PBC v1.0 (`formatVersion = 0x0100`) remains
   readable and executable forever. Existing saves, installed programs, OS
   packages, and checkpoints keep working without modification.
2. **Explicit version identification.** Every module carries a format version
   that is read **before** any version-specific decoding. A v2 decoder must
   never interpret v1 bytes using v2 layouts, and vice versa.
3. **Fail-safe rejection.** Unsupported or malformed versions fail with a
   clear verification error; they never partially execute.
4. **No silent redefinition.** No v1 opcode is renumbered or redefined, and no
   reserved v1 field (`reserved16`, `reserved32a`, `reserved32b`, function
   record `reserved`/`reserved2`) acquires a new meaning.
5. **Advanced function signatures.** Represent default parameters,
   keyword-only parameters, `*args`, `**kwargs`, and combined signatures —
   the exact features PBC v1.0 cannot express (see §2).
6. **Single argument-binding mechanism.** One centralized guest argument
   binder serves all guest-defined functions. Host-provided device APIs keep
   explicit, safe adapters and never weaken guest validation.
7. **Determinism and resource bounds.** All new structures are compact,
   bounded, and validated against existing limits (`maxParameters`,
   `maxCallArguments`, `maxConstants`, `maxNames`, file/section size caps).
8. **Preserve the container infrastructure.** Reuse the existing magic,
   32-byte header, 20-byte section directory entries, per-section CRC32, and
   integrity footer. Do not invent a competing container format without
   demonstrated need.
9. **Verifier-first security.** Every new operand, signature, and call form is
   validated before execution. Malformed bytecode fails verification; it never
   bypasses runtime validation or sandbox restrictions.

---

## 2. Current v1 limitations

Verified against source (not documentation):

### 2.1 Function records cannot store defaults or variadic markers

`PbcModule.Function` (`runtime/pbc/PbcModule.java`) and its decoder
(`PbcDecoder.java` `functions()`, lines 251–316) define a **60-byte fixed
portion** followed by variable-length slot arrays:

```text
u16 flags, u16 parentFunctionId, u16 parameterCount, u16 reserved,
u32 nameIndex, u32 codeOffset, u32 codeLength,
u32 localCount, u32 cellCount, u32 freeCount, u32 globalCount, u32 builtinCount,
u32 maxStack, u32 recursionLimit, u32 resourceFlags,
u32 exceptionStart, u16 exceptionCount, u16 reserved2,
then: localSlots[localCount], cellSlots[cellCount], freeVariables[freeCount],
      globalSlots[globalCount], builtinSlots[builtinCount]   (globals/builtins only if flags==1)
```

- There is **no field to store a default value** per parameter.
- `reserved` (u16) and `reserved2` (u16) are validated to be **zero**; they
  may not acquire new meanings.
- `LocalSlot` (`u32 nameIndex, u16 flags`) uses flag bit0 = parameter,
  bit1 = cell; **bits 2–15 are undefined**. Using them would reinterpret an
  existing field — rejected.
- There is **no variadic marker** for `*args` / `**kwargs`.

### 2.2 CALL conveys no parameter names

`CALL` = opcode `0x61`, operand **U16 = argument count only**
(`PbcOpcode.java`). The operand carries **no keyword names**, so the VM cannot
match `f(host="x")` to a parameter by name. The VM requires
`argumentCount == parameterCount` for guest functions.

### 2.3 Version handling is single-version today

- `PbcDecoder.java` reads `formatVersion` early and rejects
  `formatVersion != 0x0100 || languageVersion != 0x0100` with
  `VERSION_UNSUPPORTED` (header parse, ~line 57).
- `PbcVerifier.java` (lines 124–128) independently rejects
  `formatVersion != 0x0100` and `languageVersion != 0x0100`.
- `CompilerEngine.java` (line 1085) always emits
  `formatVersion=0x0100, languageVersion=0x0100, compilerVersion=0x0100`,
  `reserved16=0`, `reserved32a=0`, `reserved32b=0`, and exactly 6 sections.

This is the correct fail-safe behavior for v1 and is the **dispatch point** a
v2 decoder would extend.

### 2.4 Header reserved fields and section-ID rules constrain reuse

- Header is 32 bytes: `u32 magic, u16 formatVersion, u16 languageVersion,
  u16 compilerVersion, u16 reserved16, u32 featureFlags, u32 headerSize,
  u16 sectionCount, u16 directoryEntrySize(=20), u32 reserved32a, u32
  reserved32b`. `reserved16`, `reserved32a`, `reserved32b` must be zero.
- Section directory entry is 20 bytes: `u16 id, u16 flags, u32 offset,
  u32 length, u32 elementCount, u32 crc32`.
- v1 section-ID rules (decoder): IDs **1–6** mandatory (flags=1); IDs **7–8**
  optional (flags=2, count=0); IDs **9–255 invalid**; IDs **≥ 0x0100** optional
  extension (flags=2, count=0). New v2 sections therefore need **v2-defined
  ID rules**, which is safe only because version dispatch happens first (§4).

### 2.5 Persistence landscape (version assumptions to preserve)

| Store | Mechanism | Version assumption |
|---|---|---|
| PBC program files | Header `formatVersion` | Read by `PbcDecoder`, validated by `PbcVerifier` |
| Checkpoints | `VmCheckpointCodec` magic `VMCKPT1\0` + own `VERSION` | **Independent** of PBC version; references a `PbcModule` object |
| OS packages | Manifest `ApiVersion` + embedded entrypoint PBC | `OsPackageValidator` decodes entrypoint via `PbcCodec`; manifest API version is separate |
| Minecraft saves / program repository | Raw PBC bytes or source | PBC bytes carry their own header version |

**Compatibility risk:** a v2 PBC file stored in a save or package is rejected
by a v1-only decoder (`VERSION_UNSUPPORTED`) — this is **fail-safe** and
acceptable. A checkpoint written under v2 execution may contain runtime state
a v1 runtime cannot restore; the checkpoint codec's own version field
rejects it safely. No automatic rewrite of user data is permitted.

### 2.6 Opcode space

v1 opcodes in use: `0x01–0x05`, `0x10–0x17`, `0x20–0x33`, `0x40–0x47`,
`0x50–0x52`, `0x60` (`MAKE_FUNCTION`), `0x61` (`CALL`), `0x62` (`RETURN`),
`0x70–0x73`, `0x80–0x81`, `0x90–0x91`. **Free space** includes `0x63–0x6F`,
`0x74–0x7F`, `0x82–0x8F`, `0x92+`. v2 allocates new opcodes only from free
space; existing IDs and operand widths never change.

---

## 3. Proposed v2 format

**PROPOSED.** The v2 format is the **same container** as v1.0 with an explicit
new format version and v2-defined layouts for the sections that need
extension. Version dispatch (below) guarantees v1 bytes are never read with
v2 layouts.

| Element | v1.0 | v2 (PROPOSED) |
|---|---|---|
| Magic | `0x50424330` ("PBC0") | **unchanged** |
| Header size | 32 bytes | **unchanged layout** |
| `formatVersion` | `0x0100` | `0x0200` |
| `languageVersion` | `0x0100` | `0x0200` |
| `reserved16/32a/32b` | must be 0 | **must remain 0** (rule) |
| Section directory entry | 20 bytes | **unchanged** |
| Footer | `"PBCF"` + CRC32 | **unchanged** |
| Sections 1–6 | constants, names, functions, requirements, exceptions, code | same IDs; **v2 layouts** where extended |
| Section 7 | optional, count=0 | **PROPOSED: signature descriptors** |
| Section 8 | optional, count=0 | **PROPOSED: call descriptors** |
| `MAKE_FUNCTION` | `0x60` (U16 functionId) | unchanged |
| `CALL` | `0x61` (U16 argCount) | unchanged (positional-only calls) |
| `MAKE_FUNCTION_V2` | — | **PROPOSED `0x63`** (U16 functionId) |
| `CALL_V2` | — | **PROPOSED `0x64`** (U32 callDescriptorIndex) |

**Design note — why not a new container?** The existing header already
carries a `formatVersion` field that is read before any section parsing, and
the section directory supports arbitrary IDs. Reusing the container preserves
CRC integrity, bounds checking, and limits with zero new infrastructure. A
new container was considered and **rejected** as unnecessary complexity
(§14, decision O-2).

---

## 4. Header and versioning

### 4.1 Can the existing header accommodate v2?

**Yes — PROPOSED.** The 32-byte header layout is **identical** for v1 and v2.
Every field keeps its position, width, and meaning. Only the **value** of
`formatVersion` changes (`0x0100` → `0x0200`), and `languageVersion` advances
to `0x0200` to signal new language features. The reserved fields
(`reserved16`, `reserved32a`, `reserved32b`) **remain zero** — they do not
acquire new meanings.

| Header field (offset) | v1.0 | v2 (PROPOSED) | Rule |
|---|---|---|---|
| `magic` (0, u32) | `0x50424330` | `0x50424330` | unchanged |
| `formatVersion` (4, u16) | `0x0100` | `0x0200` | **version selector** |
| `languageVersion` (6, u16) | `0x0100` | `0x0200` | signals language features |
| `compilerVersion` (8, u16) | `0x0100` | > 0x0100 | informational |
| `reserved16` (10, u16) | 0 | **0** | never reused |
| `featureFlags` (12, u32) | bits 0–5 | bits 0–5 + new v2 bits (6+) | v2 bits only in v2 files |
| `headerSize` (16, u32) | `32 + 20*sectionCount` | same formula | unchanged |
| `sectionCount` (20, u16) | 6 (+ optionals) | 6–8 | v2 may add sections 7–8 |
| `directoryEntrySize` (22, u16) | 20 | 20 | unchanged |
| `reserved32a` (24, u32) | 0 | **0** | never reused |
| `reserved32b` (28, u32) | 0 | **0** | never reused |

### 4.2 Version detection and dispatch

**PROPOSED dispatch rule:** the decoder reads `magic` and `formatVersion`
first, then dispatches **before** reading `languageVersion` semantics or any
section directory entry:

```text
read magic            → must equal 0x50424330, else MAGIC_INVALID
read formatVersion    → 0x0100 : v1 decoder
                        0x0200 : v2 decoder
                        other  : VERSION_UNSUPPORTED (fail-safe)
only then parse the remainder of the header and the section directory
    using the selected version's rules
```

- A **v1-only** decoder (current code) rejects `0x0200` at the existing
  `formatVersion != 0x0100` check — no code change needed for fail-safe
  behavior.
- A **v2-capable** decoder accepts both `0x0100` (v1 layout) and `0x0200`
  (v2 layout). It never applies v2 layouts to a `0x0100` file or vice versa.
- **Minor versions:** `0x0201`, `0x0202`, … are compatible additions within
  v2 only if the v2 spec explicitly declares them backward-compatible.
  Unknown **majors** (`0x03xx`) are always rejected.

### 4.3 Section-ID rules for v2

Because dispatch happens at the header, the v1 section-ID restrictions
(IDs 9–255 invalid; ≥0x0100 must be optional/count=0) apply **only to v1
files**. The v2 spec defines its own rules for `formatVersion = 0x0200`:

- Sections **1–6** keep their IDs and purposes; layouts may be extended for
  v2 (e.g., function records in section 3 remain byte-identical to v1 — see
  §5; new opcodes may appear in section 6).
- Section **7** — **PROPOSED:** signature descriptors (see §5).
- Section **8** — **PROPOSED:** call descriptors (see §7).
- This redefinition of IDs 7–8 for v2 files is safe: a v1 decoder rejects the
  file at the `formatVersion` check **before** reading any section entry.

---

## 5. Function signature layout

**PROPOSED.** v2 keeps the section-3 function records **byte-identical to
v1** (same 60-byte fixed portion + slot arrays). Extended signature metadata
lives in a **new section 7 — signature descriptors** — indexed by function.
This keeps the v1 function parser unchanged and cleanly separates signature
metadata from code metadata.

### 5.1 Section 7 — signature descriptors (PROPOSED)

- **Presence:** optional. If **absent**, every function uses a plain v1-style
  signature (positional parameters only, no defaults, no variadics).
- **Cardinality (when present):** `elementCount == functionCount` (section 3
  `elementCount`). Entry *i* describes function *i*. **Dense** layout chosen
  for O(1) lookup and simple verification; at `maxFunctions = 1024` the
  overhead is ≤ 2 KB (a plain function entry is just a flags word).
- **Entry format:**

```text
u16 signatureFlags
    bit0 (0x0001) HAS_EXTENDED_SIGNATURE
    bits 1–15 reserved, must be 0
if HAS_EXTENDED_SIGNATURE:
    per parameter p in 0..parameterCount-1 (parameterCount from the function record):
        u16 paramFlags
            bit0 (0x0001) POSITIONAL_ONLY   — cannot be passed by keyword
            bit1 (0x0002) HAS_DEFAULT       — a default value exists
            bit2 (0x0004) VARIADIC_POSITIONAL — *args collector
            bit3 (0x0008) VARIADIC_KEYWORD    — **kwargs collector
            bit4 (0x0010) KEYWORD_ALLOWED   — may be passed by keyword
        (default VALUES are not stored here — see §6)
```

- **Parameter names** come from the existing function record's `localSlots`:
  the first `parameterCount` slots with the parameter flag (bit0) are the
  parameters, in order. The signature section adds only the per-parameter
  **flags**; it does not duplicate names.

### 5.2 Parameter ordering constraints (PROPOSED)

1. At most **one** `VARIADIC_POSITIONAL` (`*args`) parameter.
2. At most **one** `VARIADIC_KEYWORD` (`**kwargs`) parameter.
3. A parameter **without** a default cannot follow a parameter **with** a
   default within the positional parameter list (defaults are trailing) —
   this keeps default binding deterministic and matches user expectations.
4. `VARIADIC_POSITIONAL`, if present, follows all fixed positional
   parameters; `VARIADIC_KEYWORD` is last.
5. Keyword-only parameters (parameters after `*args` that are not variadic)
   are expressed as: `VARIADIC_POSITIONAL` present + subsequent parameters
   with `KEYWORD_ALLOWED` and not `POSITIONAL_ONLY`.
6. `POSITIONAL_ONLY` and `KEYWORD_ALLOWED` are mutually exclusive per
   parameter (a parameter is either positional-only or keyword-capable).
7. `parameterCount ≤ maxParameters` (64). `VARIADIC_KEYWORD` collects into a
   dictionary bounded by `maxCollectionItems`.

### 5.3 Combined signature example

```python
def configure(host, port=25565, *args, secure=False, **kwargs): ...
```

maps to: `parameterCount = 5` (`host`, `port`, `args`, `secure`, `kwargs`);
signature flags per parameter:

| Param | Flags |
|---|---|
| `host` | `KEYWORD_ALLOWED` |
| `port` | `KEYWORD_ALLOWED \| HAS_DEFAULT` |
| `args` | `VARIADIC_POSITIONAL` |
| `secure` | `KEYWORD_ALLOWED \| HAS_DEFAULT` (keyword-only, after `*args`) |
| `kwargs` | `VARIADIC_KEYWORD` |

### 5.4 Invalid signature rejection (verifier)

The verifier rejects: duplicate parameter names; more than one variadic of
each kind; a non-default parameter after a default parameter; flags outside
the defined bits; `signatureFlags` reserved bits set; `elementCount` mismatch
with the function count; `parameterCount` exceeding `maxParameters`.

---

## 6. Default-value semantics

### 6.1 The decision

**PROPOSED (recommended): evaluate defaults once, at function definition
time** (define-time evaluation), matching Python semantics.

| Option | Evaluation time | Trade-off |
|---|---|---|
| **1. Define-time (RECOMMENDED)** | Once, when the `def` statement executes | Matches Python; supports arbitrary expressions (including closure captures); deterministic; defaults stored on the function object and shared across calls |
| 2. Per-invocation | On every call | Most dynamic but slow; re-evaluates side-effecting expressions repeatedly; surprising for mutable defaults; complex bytecode |
| 3. Constant-only | Compile time | Simplest to verify and persist, but forbids expressions and closure captures in defaults — too restrictive for a general-purpose language |

**Why define-time:** the language is Python-like and general-purpose; users
expect `def f(x=compute()):` to work and to evaluate `compute()` once. It
handles closure captures naturally (defaults evaluate in the enclosing
scope). Per-invocation evaluation is rejected (performance + surprising
semantics); constant-only is rejected (too restrictive).

### 6.2 Bytecode mechanism (PROPOSED)

At a `def` statement with defaults, the compiler emits, in the enclosing
scope:

1. Code evaluating each default expression **left to right**, leaving the
   values on the stack (count = number of `HAS_DEFAULT` parameters).
2. `MAKE_FUNCTION_V2` (new opcode `0x63`, operand U16 functionId). The VM:
   - reads the function's signature descriptor (section 7),
   - pops exactly `D` values (`D` = count of `HAS_DEFAULT` parameters),
   - creates the function object and **attaches the default values** to it.

The stack effect of `MAKE_FUNCTION_V2` is **static**: `D` is a compile-time
constant derived from the signature descriptor, so the verifier can validate
the stack height precisely. (This is why a **new opcode** is required rather
than overloading `MAKE_FUNCTION` `0x60`, whose stack effect is fixed.)

### 6.3 Semantics (PROPOSED)

- Defaults are evaluated **once** at definition time, **left to right**, in
  the enclosing lexical scope (closures captured normally).
- The resulting values are stored on the **function object** and **shared
  across all calls**. **Mutable defaults are shared** (Python's well-known
  gotcha), and this is **explicitly documented** as language semantics — not
  accidental.
- **Missing vs. explicit null:** a parameter not supplied by the call receives
  its default; a parameter explicitly supplied `None` receives `None`. The two
  are always distinguishable (the language has a `None` value, `LOAD_NONE`).
- **Errors during default evaluation** (e.g., the default expression raises)
  propagate at **definition time** as normal guest exceptions; the function
  object is not created.
- **Serialization/persistence:** default values are **runtime state** on the
  function object, not PBC constants. A checkpoint that captures a function
  object must serialize its defaults under the **checkpoint codec's own
  version** (`VmCheckpointCodec`), independent of the PBC format version.
  A PBC file alone does not fully describe a function's defaults until the
  `def` statement executes — this is an accepted, documented property.
- **GC/memory:** default values are reachable from the function object and
  accounted under the existing logical memory model.

---

## 7. CALL encoding

### 7.1 Forms to support

```python
connect("localhost", 25565)          # plain positional      → CALL (0x61), unchanged
connect("localhost", port=25566)     # mixed positional+keyword → CALL_V2
connect(host="localhost")            # keyword only           → CALL_V2
connect(*arguments)                  # expanded positional    → CALL_V2 (EXPAND_POSITIONAL)
connect(host="localhost", **options) # expanded keyword       → CALL_V2 (EXPAND_KEYWORD)
```

### 7.2 Dedicated CALL_V2 vs. extended CALL — decision

**PROPOSED: a dedicated new opcode `CALL_V2` (`0x64`).** Extending the
existing `CALL` (`0x61`) was **rejected**: its operand is a fixed-width U16
count, and changing the operand width or meaning would alter instruction
decoding for every `CALL` and complicate jump-offset computation — even under
version dispatch. A new opcode leaves `CALL` fully intact and gives a clean
version boundary.

### 7.3 Section 8 — call descriptors (PROPOSED)

- **Presence:** optional; present only when `CALL_V2` is used.
- **Entry format** (indexed by the `CALL_V2` U32 operand):

```text
u16 flags
    bit0 (0x0001) EXPAND_POSITIONAL — the slot after the fixed positional
                                           args is a list to expand
    bit1 (0x0002) EXPAND_KEYWORD    — the last slot is a dict to expand
    bits 2–15 reserved, must be 0
u16 positionalCount   — number of fixed positional args (excluding expansion)
u16 keywordCount      — number of named keyword args
u32 keywordNameIndices[keywordCount]  — each an index into the names section
```

### 7.4 Stack layout and static stack effect (PROPOSED)

At `CALL_V2`, the stack (topmost last) is:

```text
[callable]
[positional arg 0 … positional arg positionalCount-1]
[expansion list]        ← only if EXPAND_POSITIONAL (exactly one slot)
[keyword value 0 … keyword value keywordCount-1]
[expansion dict]        ← only if EXPAND_KEYWORD (exactly one slot)
```

Total slots consumed =
`1 (callable) + positionalCount + (EXPAND_POSITIONAL ? 1 : 0)
           + keywordCount + (EXPAND_KEYWORD ? 1 : 0)`.

Because the descriptor fully determines this count, the stack effect is
**static and verifiable** — the dynamic expansion (list/dict unpacking) happens
**inside** the call machinery at runtime, not as variable stack effects.

### 7.5 Runtime behavior (PROPOSED)

1. Pop all slots per the descriptor.
2. If `EXPAND_POSITIONAL`: the expansion slot **must be a list**; its elements
   are appended to the positional arguments (bounded by `maxCallArguments`).
3. If `EXPAND_KEYWORD`: the expansion slot **must be a dict**; its entries are
   merged into the keyword arguments (bounded by `maxCollectionItems`).
4. Bind arguments to the callee's parameters via the **single centralized
   argument binder** (§9), detecting: unknown keyword names, duplicate
   assignments (positional + keyword for the same parameter), missing
   required parameters, and too many positional arguments.
5. Violations raise **guest exceptions** (`TypeError`-class); they never leak
   host exceptions.

### 7.6 Evaluation order and limits (PROPOSED)

- Arguments are evaluated **left to right** at the call site, before the call
  instruction executes (standard stack-machine order).
- Limits: `positionalCount + keywordCount + expansions ≤ maxCallArguments`
  (64); keyword name indices must be within the names section; descriptor
  index must be within section 8; all reserved flag bits must be zero.

---

## 8. Verifier requirements

**PROPOSED.** The v2 verifier = all v1 checks **plus**:

### 8.1 Header and version
- `formatVersion == 0x0200` (for v2 files); `languageVersion` within the
  accepted v2 range; `reserved16/reserved32a/reserved32b == 0`;
  `directoryEntrySize == 20`; `headerSize == 32 + 20*sectionCount`.
- Section directory valid under **v2** ID rules; per-section CRC32 valid;
  footer CRC32 valid.

### 8.2 Signature descriptors (section 7)
- If present: `elementCount == functionCount`; `signatureFlags` reserved bits
  zero; per-parameter `paramFlags` within defined bits; ordering constraints
  (§5.2); `parameterCount ≤ maxParameters`.

### 8.3 Call descriptors (section 8)
- `CALL_V2` operand < section 8 `elementCount`; descriptor flags reserved bits
  zero; `keywordNameIndices` within names-section bounds; argument totals
  within `maxCallArguments`.

### 8.4 Instruction stack effects
- `MAKE_FUNCTION_V2`: stack height at the instruction equals the function's
  default count `D` (from section 7) plus the normal creation baseline; pops
  `D`, pushes 1.
- `CALL_V2`: stack effect computed from the descriptor (§7.4) matches the
  verifier's tracked stack height.
- All v1 control-flow, jump-target, exception-region, and slot-reference
  checks still apply.

### 8.5 Defenses against malformed bytecode
- **Truncated records/extension blocks:** length and count fields are bounds-
  checked against the section length before reading.
- **Integer overflow:** all count/offset arithmetic uses checked (wide)
  arithmetic; overflow → verification failure.
- **Invalid string/name references:** every name index is bounds-checked
  against the names section.
- **Oversized allocations during decode:** section `elementCount` and lengths
  are validated against profile limits **before** allocating.
- **Crafted bypass attempts:** there is no sentinel or flag that skips argument
  validation — binding always runs the centralized binder (§9). A hand-crafted
  module cannot omit keyword/duplicate/missing checks.
- **Failure atomicity:** any verification failure rejects the **whole** module;
  no partial execution.

---

## 9. Runtime architecture

**PROPOSED future changes (not implemented in L2.5):**

| Component | Required change |
|---|---|
| `PbcDecoder` | Add version dispatch on `formatVersion` (§4.2); parse v2 sections 7–8 and v2 layouts only for `0x0200` |
| `PbcEncoder` | Emit `0x0200` header + sections 7–8 + new opcodes when v2 features are used; keep emitting `0x0100` for the existing subset |
| `PbcVerifier` | Add v2 checks (§8); keep all v1 checks |
| `VirtualMachine` | Execute `MAKE_FUNCTION_V2` (`0x63`) and `CALL_V2` (`0x64`); function objects store signature + default values |
| **Argument binder** | **Single centralized guest binder** handling required/optional/positional/keyword/`*args`/`**kwargs`, duplicates, unknown keywords, missing params |
| Built-in / host APIs | Keep **explicit adapters** with their own calling conventions; they never weaken guest validation |
| Function object (runtime) | Holds parameter descriptors + evaluated default values; reachable from GC |
| `VmCheckpointCodec` | Own version bump if v2 runtime state (defaults, new frame data) must be checkpointed |

**Separation guarantee:** host-provided device APIs remain behind explicit,
capability-gated adapters. Guest argument binding never routes through host
callables, and no host callable can be invoked as a guest function.

---

## 10. Compatibility guarantees

1. **v1.0 modules** (`formatVersion = 0x0100`) load and execute **unchanged**
   on a v2-capable runtime. Their meaning is identical to today.
2. **v2 modules** (`formatVersion = 0x0200`) are **rejected** by v1-only
   decoders with `VERSION_UNSUPPORTED` — fail-safe, no partial execution.
3. **Coexistence:** a v2-capable installation can load **both** v1 and v2
   modules in the same runtime.
4. **Cross-version calls:**
   - v1 → v2: a v1 `CALL` (positional only) can invoke a v2 function; the
     binder maps positional args to the v2 function's positional parameters.
     If the v2 function **requires** keyword/variadic binding that a positional
     call cannot satisfy, the call fails with a guest `TypeError`.
   - v2 → v1: `CALL_V2` with only positional args can call a v1 function; keyword
     calls to a v1 function fail with a guest `TypeError` (v1 functions have no
     keyword parameters).
5. **Checkpoints:** `VmCheckpointCodec` has its **own version**. A checkpoint
   written under v2 execution that a v1 runtime cannot restore is rejected by
   the checkpoint version check — fail-safe. Checkpoints reference `PbcModule`
   objects; the PBC format version is independent of the checkpoint version.
6. **OS packages:** the manifest `ApiVersion` is separate from the PBC
   `formatVersion`. A package with a v2 entrypoint PBC requires a v2-capable
   runtime; older runtimes reject it at decode time.
7. **No silent rewrite:** existing user data (saves, packages, checkpoints) is
   **never** automatically rewritten. Migration is an explicit, optional tool
   step (§11).

---

## 11. Migration strategy

1. **L2.5 (now):** design only. No implementation. Owner review of this
   document.
2. **Phase A (requires approval):** implement the v2 **decoder + verifier +
   VM opcodes** (`MAKE_FUNCTION_V2`, `CALL_V2`, sections 7–8) in a
   backward-compatible way — v1 modules keep working throughout.
3. **Phase B:** compiler emits **v2 only when v2-only features are used**
   (defaults/kwargs/variadic); it continues to emit **v1.0** for the existing
   subset. This keeps existing programs byte-identical.
4. **Phase C (optional tool):** an explicit `pbc v1→v2` conversion tool
   re-emits a v1 module with a `0x0200` header and any added sections. For
   modules using only the existing subset, conversion is essentially a header
   version bump (content layouts are unchanged). Conversion is **never**
   automatic.
5. **Existing saves/packages/checkpoints:** no action required; v1 files keep
   working. New v2 programs simply require a v2-capable runtime.

---

## 12. Security considerations

- **Version confusion:** dispatch happens at the header **before** any
  version-specific parsing; a v2 decoder never reads v1 bytes with v2 layouts
  and vice versa (§4.2). Cross-version interpretation is structurally
  impossible.
- **Reserved fields:** `reserved16`, `reserved32a`, `reserved32b`, function
  `reserved`/`reserved2`, and all reserved flag bits **must be zero** and are
  rejected otherwise. None acquire new meanings.
- **No validation bypass:** argument binding always runs the centralized
  binder; there is no sentinel/flag path that skips keyword, duplicate, or
  missing-parameter checks (§8.5). The L2 sentinel-default workaround remains
  rejected.
- **Bounds and overflow:** all descriptor indices, name indices, counts, and
  offsets are bounds-checked; arithmetic is overflow-checked; allocations are
  capped by profile limits **before** allocation (§8.5).
- **Resource limits:** `maxParameters` (64), `maxCallArguments` (64),
  `maxCollectionItems`, `maxConstants` (4096), `maxNames` (4096), file/section
  size caps all apply to v2 structures. Expansion of `*args`/`**kwargs` is
  bounded.
- **Sandbox preserved:** no host filesystem, process, network, reflection, or
  arbitrary Java object access is introduced. Host capabilities remain
  behind explicit, capability-gated adapters (§9).
- **Guest errors:** normal calling-convention failures raise **guest
  exceptions**; malformed bytecode fails **verification** before execution.
  Neither leaks host exceptions.

---

## 13. Test strategy

**PROPOSED test plan (to be implemented with Phase A):**

### 13.1 Version handling
- Valid v1 decode (regression: existing fixture corpus must pass unchanged).
- Valid v2 decode.
- Unsupported versions (`0x0300`, `0x0000`) → `VERSION_UNSUPPORTED`.
- Corrupted magic, truncated header, truncated section directory, truncated
  records.
- **Version confusion:** feed v2 bytes to a v1 decoder and v1 bytes to a v2
  decoder — both must fail safely, never misinterpret.

### 13.2 Signature validation
- Required / default / keyword-only / `*args` / `**kwargs` / combined
  signatures decode and verify.
- Invalid ordering (non-default after default), duplicate parameter names,
  multiple variadics of one kind, excessive parameter counts,
  reserved-flag-bit violations, `elementCount` mismatch.

### 13.3 Call encoding
- Positional (`CALL`), named, mixed, `*values` expansion, `**options`
  expansion, and all combinations.
- Duplicate assignment, unknown keyword, missing required parameter, too many
  positional args → guest exceptions.
- Invalid descriptor index, invalid name index, reserved flag bits.

### 13.4 Security
- Malformed bytecode, integer overflow in counts/offsets, excessive
  allocation attempts, invalid string indexes, invalid control-flow targets,
  resource exhaustion — all rejected at verification.

### 13.5 Compatibility
- Existing v1 fixture corpus passes on the v2-capable runtime.
- Cross-version calls (v1→v2, v2→v1) behave per §10.
- Checkpoint version rejection for incompatible state.

### 13.6 Fuzzing (future)
- Fuzz targets for the **decoder** and **verifier** over both v1 and v2
  inputs: random byte mutations, truncated inputs, and structured malformed
  signatures/descriptors. Any crash, hang, or acceptance of malformed input
  is a failure.

---

## 14. Open architectural decisions

The following require **owner approval** before implementation:

- **O-1. Default evaluation semantics.** Define-time (recommended, §6) vs.
  constant-only vs. per-invocation. Affects language fidelity, bytecode
  complexity, and persistence of function objects.
- **O-2. Container reuse vs. new container.** This design reuses the existing
  header + section directory (§3). A new versioned container was considered
  and rejected as unnecessary; confirm agreement.
- **O-3. Section-ID redefinition for v2.** v2 redefines section IDs 7–8 for
  `formatVersion = 0x0200` (safe due to header dispatch, §4.3). Confirm this
  is acceptable vs. allocating a fresh ID range.
- **O-4. `languageVersion` for v2 files.** Proposed `0x0200`; confirm vs.
  keeping `0x0100` when only the format (not the language subset) changes.
- **O-5. Signature storage.** Dense per-function section (recommended, §5.1)
  vs. sparse (only functions with extended signatures) vs. in-place function
  record extension.
- **O-6. Checkpoint versioning.** Whether/when `VmCheckpointCodec` needs a
  new version for v2 runtime state (function defaults, new frame data).
- **O-7. Minor-version policy.** Which `0x02xx` minor versions a reader
  accepts, and the rules for declaring a minor version compatible.

**No implementation of PBC v2 begins until these are resolved and the owner
approves.** L3 has not started.
