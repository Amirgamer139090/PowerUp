# Language v2 — Migration Strategy

> **Status:** compatibility plan with L2.7 Phase A, L2.8 audit status, L3.0
> generator design, L3.1 frontend/verifier foundation, and the Stage 3 runtime and
> source-to-VM path. **PBC v1.0 remains readable.** V2 runtime foundations,
> verified `YIELD_VALUE` metadata, verified-V2 generator execution, and V2 source
> compilation for generator-containing, advanced-function, and OOP modules are
> implemented; ordinary source remains V1. Unrelated compiler-wide V2 emission
> and persisted V2 checkpoint migration remain future work. No user data is
> silently rewritten. See [generators.md](generators.md) and the implemented
> [oop-pbc-v2.md](oop-pbc-v2.md) profile.

---

## 1. Compatibility principles

1. **Backward readable.** Any PBC v1.0 module must still load, verify, and
   execute on a v2-capable VM.
2. **Forward additive.** New features compile to PBC v2 (`0x0200`); v2 adds
   sections/opcodes without altering v1.0.
3. **Source superset.** Language v2 is a superset of today's grammar; programs
   valid today remain valid and mean the same thing.
4. **Explicit conversion.** v1.0 → v2 conversion is a tool step, never silent.

---

## 2. Layering the migration

```text
Language v2 source
  → (same) Lexer → Parser → AST → Validator → NameResolver
  → Compiler (emits PBC v2 when new features are used, else v1.0)
  → PBC Verifier (v1.0 or v2 profile)
  → VM (reads v1.0 and v2)
  → Scheduler / devices (unchanged contracts)
```

- The **front end is shared**. Blueprint and textual source both produce the
  same `Ast.Program`; new AST nodes lower to new opcodes.
- The **VM is version-tolerant**: it dispatches on the module's `formatVersion`
  and supports both opcode sets.

---

## 3. Per-feature migration notes

| Feature | Target PBC | Migration note |
|---|---|---|
| Collections (list/dict/subscript/slice) | v1.0 opcodes already reserved | **VM fix, not format change.** Implement `BUILD_LIST`…`BUILD_SLICE`; existing v1.0 decoders that never emitted them are unaffected. |
| `is` / `in` / bitwise | `IS`/`IS_NOT` exist; bitwise need new opcodes | `IS`/`IS_NOT` execute today; bitwise opcodes are v2 additions. |
| Function defaults / keyword args | v1.0 `CALL` operand is arg count | Extend calling convention (v2): encode keyword/default metadata in function record. |
| `global` / `nonlocal` | v1.0 store categories | Resolver marks scope; compiler emits `STORE_GLOBAL`/`STORE_CELL` appropriately. No format change. |
| Modules (`import`) | `IMPORT_MODULE` (reserved) + `ModuleRequirement` | Implement loader + allow-list; capability declaration in module requirements. |
| Classes / objects | **Stage 4 implemented:** V2 language minor `0x0201`, class metadata section `0x0102`, and OOP opcodes | Managed object values and source-to-VM OOP are implemented for the approved subset; see [oop-pbc-v2.md](oop-pbc-v2.md). Existing `LOAD_ATTR` is unchanged. |
| Generators (`yield`) | V2 `YIELD_VALUE = 0x92`; scheduler `YIELD` unchanged | **Frontend/verifier, runtime, and source-to-VM path implemented.** V1 rejects the opcode; generator-containing source modules compile to V2 and execute, while ordinary source remains V1. Persisted checkpoint migration remains gated. See [generators.md](generators.md) §7. |
| Type annotations | none (compile-time only) | No bytecode impact; optional checker runs pre-compile. |
| `async`/`await` | v2 async opcodes | Built on generators + scheduler tasks. |
| Source maps | v2 optional section | Additive; absent maps are valid. |

---

## 4. Version selection rules

- The compiler emits **v1.0** for programs using only the current supported
  subset (maximal compatibility).
- The compiler emits **v2** for an explicitly enabled V2 feature path. Generator,
  advanced-function, and OOP source paths are implemented; async, source maps,
  and other future features remain gated by their own milestones.
- A **mixed** program (v1.0 constructs + one enabled v2 construct) must compile
  to v2; the v2 format must still represent all v1.0 constructs it uses.
- The implemented OOP `languageVersion = 0x0201` profile is enabled only for
  OOP modules. It does not reinterpret existing V2 opaque sections or silently
  rewrite persisted data; older readers reject the unsupported minor.
- Tools may **convert** a v1.0 module to v2 explicitly (re-emit header + added
  sections); conversion never changes program semantics.

---

## 5. Testing the migration

- **Golden PBC v1.0 tests** must keep passing unchanged (codec round-trip,
  verifier, VM execution of v1.0 modules).
- **Differential tests:** the same source compiled to v1.0 (where possible) and
  v2 must produce equivalent VM results.
- **Compatibility tests:** load a corpus of v1.0 modules on the v2 VM and
  assert identical behavior.
- **Negative tests:** v2-only opcodes in a v1.0 module are rejected; unknown
  versions/sections are rejected.

---

## 6. What L0 does **not** do

- Does not modify PBC v1.0.
- Does not switch the default compiler output to v2.
- Does not break any existing encoded module or checkpoint.
