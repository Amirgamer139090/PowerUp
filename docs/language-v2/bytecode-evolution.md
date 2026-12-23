# Language v2 — Bytecode Evolution (PBC v1.0 → v2)

> **Status:** L0 audit + approved L2.5/L2.6 design + L2.7 Phase A runtime
> foundation + L2.8 independent audit/hardening + L3.0 generator design + L3.1
> frontend/verifier foundation + the Stage 3 generator runtime and source-to-VM
> path. **PBC v1.0 is frozen and remains readable.** V2 `YIELD_VALUE = 0x92`
> decoding, stack verification, derived generator metadata, verified-V2 execution,
> and V2 source compilation for generator-containing modules are implemented;
> ordinary source remains V1. Compiler-wide V2 emission for other features, V2
> checkpoint restoration, and cross-module execution remain gated. The full
> architecture and implementation boundary are in [pbc-v2-design.md](pbc-v2-design.md),
> [pbc-v2-audit.md](pbc-v2-audit.md), and [generators.md](generators.md). The
> Stage 4 OOP PBC proposal is **design only**; see [oop-pbc-v2.md](oop-pbc-v2.md).

---

## 1. PBC v1.0 audit

### 1.1 Format identity

- Versions are packed `(major << 8) | minor`; **v1.0 = `0x0100`**.
- Header fields: `formatVersion`, `languageVersion`, `compilerVersion`,
  `featureFlags`, section directory, reserved fields.
- All multibyte integers are **big-endian**, fixed-width (`u8/u16/u32/u64/i32/i64`).

### 1.2 Module layout (`PbcModule`)

Six sections: **constants**, **names**, **functions**, (reserved),
**exception records**, **instruction stream**. Plus optional extension sections.
- **Constants:** kind-tagged (none/bool/int/float/string), canonically sorted,
  deduplicated (`CompilerTables`).
- **Names:** UTF-8 string table, canonically sorted.
- **Functions:** flags, parent id, parameter count, code offset/length,
  local/cell/free/global/builtin slot tables, `maxStack`, `recursionLimit`,
  resource flags, exception range.
- **Exception records:** function id, kind (except/finally), protected range,
  handler, cleanup, exception name.
- **Integrity:** per-section CRC32; the codec (`PbcCodec`) encodes/decodes
  deterministically.

### 1.3 Opcode set (`PbcOpcode`)

Stack ops (`LOAD_CONST`, `LOAD_NONE`, `POP`, `DUP`, `ROT`); variable ops
(`LOAD/STORE_LOCAL/CELL/FREE/GLOBAL/BUILTIN`); arithmetic/comparison
(`ADD…POW`, `NEGATE`, `COMPARE_*`, `IS`, `IS_NOT`, `NOT`); control flow
(`JUMP_IF_FALSE/TRUE`, `JUMP`); collections (`BUILD_LIST`, `BUILD_DICT`,
`GET_ITEM`, `SET_ITEM`, `APPEND_LIST`, `REMOVE_ITEM`, `GET_SLICE`,
`BUILD_SLICE`); iteration (`GET_ITER`, `ITER_NEXT`, `FOR_ITER`); functions
(`MAKE_FUNCTION`, `CALL`, `RETURN`); exceptions (`SETUP_EXCEPT`,
`SETUP_FINALLY`, `RAISE`, `END_FINALLY`); modules/attrs (`IMPORT_MODULE`,
`LOAD_ATTR`); `YIELD`, `HALT`.

**Audit finding:** the L0 collection opcodes were dead code and were implemented
in L1. `IMPORT_MODULE` remains unavailable, and scheduler `YIELD` requires a
scheduler-controlled session. V2 `YIELD_VALUE` now has a verified-V2 runtime
implementation. The verifier admits supported instructions, but execution still
rejects unavailable operations as `UNSUPPORTED_OPCODE`/`UNSUPPORTED_FEATURE`.

### 1.4 Verification (`PbcVerifier`)

- Validates header/sections, constants/names, function metadata, capture
  relationships, module requirements, exception records, instruction
  references, control flow (stack heights, jump targets), and feature flags.
- **Cached** by module identity + profile (bounded, 64 entries).
- Runs at compile time (admission) and at VM session creation.

### 1.5 Versioning & compatibility rules (v1.0)

- A reader supports the **exact** format version; unknown versions are rejected,
  never guessed.
- Unknown mandatory sections, unknown mandatory feature bits, unknown opcodes,
  and nonzero reserved fields are rejected.
- Optional extension sections provide **additive** compatibility only within the
  same format version.

---

## 2. PBC v2 design

> The complete PBC v2 format, versioning, signature layout, CALL encoding,
> verifier, compatibility, and migration specification is in
> [pbc-v2-design.md](pbc-v2-design.md). This section summarizes the approved
> direction and L2.7 implementation status; the design doc is authoritative.

### 2.1 Goals

- Keep v1.0 readable; introduce v2 (`0x0200`) for new features.
- Add explicit version identification and a migration path.
- Support new opcodes (collections, attributes, objects, generators) without
  breaking v1.0 decoders.
- Add **module metadata** and **source maps**.
- Strengthen **verification** requirements.

### 2.2 Versioning scheme

| Axis | v1.0 | v2 proposal |
|---|---|---|
| PBC format | `0x0100` | `0x0200`; selects binary layout |
| Language | `0x0100` | Independent semantic axis; a v2 container may carry `0x0100` or `0x0200` under the compatibility matrix |
| Compiler | `0x0100` | Producer identifier only; not a layout or trust selector |
| Checkpoint | independent | Independent checkpoint version plus exact module/profile identity |

- A v2 reader must **not** read v1.0-only layouts as v2; format version selects
  the layout. A **tool** may convert v1.0 → v2 explicitly.
- Minor-version compatibility is default-deny: a reader accepts only explicitly
  supported versions/ranges and never silently accepts unknown majors or
  unsupported features. See [pbc-v2-design.md](pbc-v2-design.md) §10.

### 2.3 Opcode evolution

- **Append-only within a version.** New opcodes get new IDs; existing IDs and
  operand widths never change in v1.0.
- **Implement-before-emit rule:** an opcode is added to the compiler only when
  the VM implements it. This fixes the v1.0 dead-opcode problem.
- **Candidate v2 opcodes:**
  - Collections: implement existing `BUILD_LIST`…`BUILD_SLICE` (IDs reserved in
    v1.0; implementing them is a VM fix, not a format change).
  - Objects: **Stage 4 DESIGN ONLY.** [oop-pbc-v2.md](oop-pbc-v2.md) proposes a
    separate OOP instruction block and class metadata section under an explicit
    V2 language minor. Existing `LOAD_ATTR` remains module/device-specific;
    no `LOAD_METHOD`/`CALL_METHOD` or OOP opcode is implemented.
  - Generators: scheduler `YIELD` remains unchanged; the frontend/verifier
    reserves and verifies V2-only `YIELD_VALUE = 0x92` with `[value] -> []`.
    V1 rejects it. Source-compiled generator modules and verified V2 fixtures
    execute lazy generator creation, suspension/resumption, `GET_ITER`/`FOR_ITER`,
    `next`, and `close`; ordinary source remains V1. See
    [generators.md](generators.md) §7.
  - Modules: implement `IMPORT_MODULE` with allow-list.
  - New: `BUILD_TUPLE`, `BUILD_SET`, `MATCH_*` (pattern matching), async opcodes.
  - **Function signatures & calls (L2.7 runtime implemented):** dense signature
    descriptors in section `0x0100`; the existing `MAKE_FUNCTION` is reused
    with a signature-derived stack effect (no `MAKE_FUNCTION_V2`). Keyword and
    expansion calls use `CALL_V2` (`0x63`) with call descriptors in section
    `0x0101`. Sections 7–8 remain source-map/debug metadata. See
    [pbc-v2-design.md](pbc-v2-design.md) §2 and §5–§8 for the exact layouts and
    [functions.md](functions.md) §6 for implemented semantics and limitations.

### 2.4 Module metadata

- v1.0 `ModuleRequirement` (name, api major/minor, capabilities, flags) is the
  seed. v2 extends it with: module version, explicit capability list,
  source-hash for integrity, and dependency ordering.

### 2.5 Source maps

- v1.0 reserves optional opaque section 7 for source maps and section 8 for
  debug metadata, with zero element counts and the corresponding feature bits.
  The v2 proposal preserves those IDs and meanings; it does not use them for
  signatures or call descriptors. Any future source-map payload format must be
  separately specified and validated.

### 2.6 Verification requirements (v2)

- Same structural + control-flow verification as v1.0, plus:
  - signature descriptor counts, parameter mapping, flags, ordering, and
    signature-derived `MAKE_FUNCTION` stack effects;
  - call descriptor bounds, name references, expansion flags, and exact
    `CALL_V2` stack effects;
  - proposed object/attribute opcode stack-effect and class-metadata rules
    (Stage 4 design only; see [oop-pbc-v2.md](oop-pbc-v2.md) §7);
  - generator opcode/version and module-boundary checks, post-yield stack heights,
    and terminal/control-flow validation; the runtime preserves verified exception
    regions at suspension. Full static suspended-cleanup-edge, persistent
    resume-map, and non-`None` return proofs remain future verifier work;
  - source-map offset bounds (if present);
  - module-requirement capability declaration checks.
- Verification remains a **pure function** of (module, profile) and stays
  cached.

### 2.7 Migration strategy

- **v1.0 modules** continue to load and execute unchanged on a v2-capable VM
  (backward compatibility).
- **Newly enabled V2 features** compile to v2 modules only after their explicit
  compiler path is approved; generator-containing source now uses its implemented
  V2 path, while other features remain gated.
- **Conversion** v1.0 → v2 is an explicit tool step (re-emit with v2 header and
  any added sections); it is not automatic.
- The Stage 4 OOP version/section/opcode proposal is not approved or implemented;
  see [oop-pbc-v2.md](oop-pbc-v2.md) for its compatibility matrix and owner gates.
- See [migration-strategy.md](migration-strategy.md).

---

## 3. L2.7 implementation boundary

- V1 decoding, verification, execution, golden fixtures, and optional opaque
  sections remain supported.
- V2 sections `0x0100` and `0x0101`, signature validation, reused
  `MAKE_FUNCTION`, `CALL_V2`, centralized binding, closure defaults, and GC
  retention are implemented and tested with V2 fixtures.
- Compiler-wide V2 emission for non-generator features is not enabled; the
  generator-containing source path is explicitly versioned. V2 checkpoint restore
  is rejected; V2 sessions cannot be checkpointed under checkpoint version 1.
  Foreign-module calls remain explicitly unavailable until a safe module loader
  exists.
- L2.8 added adversarial container, signature, descriptor, call, GC, and
  checkpoint coverage and fixed the confirmed cleanup and diagnostic-precedence
  defects documented in [pbc-v2-audit.md](pbc-v2-audit.md).
- L3.0 recorded the generator architecture. L3.1 implemented the yield frontend
  and V2 verifier foundation: `YIELD_VALUE = 0x92` is V2-only, generator IDs are
  derived from verified instructions, malformed stack/control flow is rejected,
  and V1 behavior is unchanged. The Stage 3 runtime implemented lazy generator
  objects, suspension/resumption, iteration, close, exception/`finally`
  preservation, GC ownership, scheduler integration, and resource limits. The
  source-to-VM path now compiles generator-containing modules to V2 and executes
  them through decode → verify → VM; ordinary source remains V1. Checkpoint
  restoration, cross-module execution, and compiler-wide V2 emission for other
  features remain gated. See [generators.md](generators.md) §7.

## 4. Explicit non-goals for L0

- Do **not** modify PBC v1.0 opcode definitions or layout.
- Do **not** change the compiler to emit v2 during L0.
- Do **not** break existing PBC v1.0 round-trips (codec tests must keep passing).
