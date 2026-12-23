# Language v2 — Bytecode Evolution (PBC v1.0 → v2)

> **Status:** L0 audit + L2.5 design. **PBC v1.0 is frozen and remains
> readable.** This document audits v1.0 and summarizes the v2 direction; the
> full PBC v2 architecture and migration specification is in
> [pbc-v2-design.md](pbc-v2-design.md) (**DESIGN ONLY — not implemented**).
> No v1.0 opcode or layout is modified.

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

**Critical audit finding:** the collection opcodes and `IMPORT_MODULE` are
**defined but not implemented** in the VM `execute()` switch; `YIELD` requires a
scheduler-controlled session. The verifier admits them, but execution rejects
them as `UNSUPPORTED_OPCODE`/`UNSUPPORTED_FEATURE`.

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
> [pbc-v2-design.md](pbc-v2-design.md) (**DESIGN ONLY**). This section
> summarizes the direction; the design doc is authoritative.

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
  - Objects: `LOAD_ATTR`/`STORE_ATTR` (extend `LOAD_ATTR`), `BUILD_CLASS`,
    `LOAD_METHOD`, `CALL_METHOD`.
  - Generators: `YIELD` (generalize beyond scheduler-only), `GET_ITER` on
    generators.
  - Modules: implement `IMPORT_MODULE` with allow-list.
  - New: `BUILD_TUPLE`, `BUILD_SET`, `MATCH_*` (pattern matching), async opcodes.
  - **Function signatures & calls (proposed, pending approval):** dense signature
    descriptors in new section `0x0100`; the existing `MAKE_FUNCTION` is reused
    with a signature-derived stack effect (no `MAKE_FUNCTION_V2`). Keyword and
    expansion calls use `CALL_V2` (`0x63`) with call descriptors in new section
    `0x0101`. Sections 7–8 remain source-map/debug metadata. See
    [pbc-v2-design.md](pbc-v2-design.md) §2 and §5–§8 for the exact layouts and
    opcode necessity analysis, and [functions.md](functions.md) §3 for the v1.0
    incompatibility.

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
  - object/attribute opcode stack-effect rules;
  - generator suspension-point validity;
  - source-map offset bounds (if present);
  - module-requirement capability declaration checks.
- Verification remains a **pure function** of (module, profile) and stays
  cached.

### 2.7 Migration strategy

- **v1.0 modules** continue to load and execute unchanged on a v2-capable VM
  (backward compatibility).
- **New features** compile to v2 modules.
- **Conversion** v1.0 → v2 is an explicit tool step (re-emit with v2 header and
  any added sections); it is not automatic.
- See [migration-strategy.md](migration-strategy.md).

---

## 3. Explicit non-goals for L0

- Do **not** modify PBC v1.0 opcode definitions or layout.
- Do **not** change the compiler to emit v2 during L0.
- Do **not** break existing PBC v1.0 round-trips (codec tests must keep passing).
