# Language v2 — Module System (Stage 5)

> **Status:** Implemented and tested. User-defined modules with import/export
> declarations, re-exports, a module loader/registry, per-module execution
> state, and cross-module execution of functions, closures, classes, objects,
> generators, and inheritance. Cross-module inheritance (class base references
> across module boundaries) is implemented via PBC `ClassRecord.reserved`
> encoding — see §3.3.

---

## 1. Overview

The Stage 5 module system adds user-defined modules to the Power Up! language.
A module is a self-contained compilation unit with its own global namespace,
constants, and initialization semantics. Modules communicate through explicit
import and export declarations.

The module system integrates with the existing language, Stack VM, PBC V2,
OOP runtime, closures, generators, GC, scheduler, and capability sandbox
without introducing a second compiler, VM, object runtime, or scripting
language.

---

## 2. Language Syntax

### 2.1 Import declarations

```
import module.name
import module.name as alias
import module.sub.name
import a, b, c
```

- `import module.name` binds the module's namespace under the first path
  segment (`module`).
- `import module.name as alias` binds the namespace under `alias`.
- Dotted paths (`module.sub.name`) are supported.
- Multiple modules can be imported in one statement.

### 2.2 From-import declarations

```
from module.name import symbol
from module.name import symbol as alias
from module.name import s1, s2, s3
```

- `from module.name import symbol` imports a single exported symbol.
- `from module.name import symbol as alias` imports with a local alias.
- Multiple symbols can be imported in one statement.
- Wildcard imports (`from module import *`) are parsed but rejected at
  compilation time (deferred).

### 2.3 Export declarations

```
export name
export name1, name2, name3
```

- `export name` marks a module-level binding as publicly visible.
- Names not listed in any `export` declaration are **private** to the module.
- Export declarations are metadata-only; they emit no runtime code.

### 2.4 Rules

- Import and export statements are only allowed at module level (not inside
  functions or classes).
- Imported names occupy module-level global slots, like any other binding.
- Name collisions: a duplicate binding at module level is a resolution error
  (consistent with existing assignment/function/class redeclaration rules).
- Import ordering: module requirements are sorted canonically by name in the
  PBC output for deterministic bytecode.

---

## 3. PBC Format Changes

### 3.1 Module requirements

The existing `ModuleRequirement` section (section 4) is now populated by the
compiler. Each requirement record contains:

| Field | Meaning |
|-------|---------|
| `nameIndex` | Index into the names table (the dotted module name) |
| `apiMajor`/`apiMinor` | API version (1.0 for user modules) |
| `capabilityCount` | Number of capabilities (0 for user modules) |
| `flags` | `REQUIREMENT_USER_MODULE` (0x0001) marks user modules |
| `reserved` | Must be 0 |
| `capabilityNameIndexes` | Empty for user modules |

The `IMPORT_MODULE` opcode (0x80) takes a U16 operand: the index into the
module requirements list.

### 3.2 Export metadata

Exports are encoded as a flag on `GlobalSlot` records:

| Flag bit | Meaning |
|----------|---------|
| bit 0 (0x1) | `declared` — the global can be stored to |
| bit 1 (0x2) | `exported` — the global is publicly visible |

This is backward compatible: V1 modules never set bit 1, and the verifier
accepts flags 0–3.

### 3.3 Cross-module inheritance encoding

Cross-module inheritance is encoded in `ClassRecord` using the `reserved`
field (previously always 0):

| `reserved` | `baseClassId` | Meaning |
|------------|---------------|---------|
| 0 | `NO_CLASS` (0xFFFFFFFF) | No base class |
| 0 | local class index | Local base class (existing behavior) |
| > 0 | module requirement index | Cross-module base. The base class name is at names-table index `reserved - 1`, and the defining module is at module-requirements index `baseClassId`. |

**Validation rules:**
- `reserved` must be in `[0, names.size()]`. Negative values are invalid.
- `reserved == 0`: local base. `baseClassId` must be `NO_CLASS` or a valid
  local class index `< classId`.
- `reserved > 0`: cross-module base. `baseClassId` must be a valid module
  requirement index, and `reserved - 1` must be a valid name index.
- Invalid combinations are rejected by the PBC verifier.

This is byte-for-byte compatible: existing modules always have `reserved = 0`.

**Runtime identity enforcement:** At runtime, `buildClass()` verifies that
the candidate base class exactly matches the encoded identity:
1. The module at the encoded requirement index is loaded and `INITIALIZED`.
2. The class with the encoded name is exported by that module.
3. The candidate base class IS the exact class object exported by that
   module under that name (identity comparison, not display name).
4. The candidate class's own name matches the encoded name.

Mismatches produce guest-facing `TYPE_ERROR`, `IMPORT_ERROR`, or
`ATTRIBUTE_ERROR`. Re-exports work correctly: the encoded identity refers
to the immediate source module, and the runtime resolves the class through
that module's export table, which may contain a re-exported class from a
different defining module.

### 3.3 Compatibility

- **PBC V1:** Fully supported. Modules without imports compile to V1 as
  before. Modules with imports compile to V2 (since `IMPORT_MODULE` requires
  the module requirements section, which exists in both V1 and V2).
- **PBC V2:** Fully supported. Generator and OOP behavior is unchanged.
- **Stage 4 OOP:** Unchanged. OOP modules use `languageVersion = 0x0201`.

---

## 4. Runtime Architecture

### 4.1 Module registry

The VM execution context maintains a registry of loaded modules:

```
Map<VmModuleView, VmModuleState> moduleStates
```

Each `VmModuleState` holds:
- The module's `VmModuleView` (decoded PBC)
- Per-module `globals[]` array
- Per-module `constants[]` array and `constantLoaded[]` flags
- Per-module `requiredCaptures` map (for closure capture analysis)
- Initialization state: `UNINITIALIZED`, `INITIALIZING`, `INITIALIZED`, `FAILED`
- The module's `VmModuleValue` (the object exposed to importers)
- The module's frame and capture environment

### 4.2 Module loader

The `VmModuleLoader` interface abstracts module discovery:

```java
public interface VmModuleLoader {
    PbcModule loadModule(String moduleName);
    List<String> resolveModuleName(String requestingModule, String importedName);
}
```

Implementations:
- **`MapModuleLoader`** (test): in-memory map of name → PBC module.
- **`StorageModuleLoader`** (production): loads from a `StorageBackend`,
  mapping dotted names to virtual paths under `program/modules/`.

### 4.3 Import execution

When `IMPORT_MODULE` executes:

1. The module requirement index is validated.
2. The module name is resolved from the names table.
3. The module registry is checked for an existing entry.
4. If not found, the loader loads and verifies the module's PBC.
5. A `VmModuleState` is created with per-module globals/constants.
6. If already `INITIALIZED`, the module value is pushed immediately.
7. If `INITIALIZING`, a circular import error is raised.
8. Otherwise, the module's frame is pushed onto the call stack. The normal
   execution loop runs the module's top-level code.
9. When the module frame executes `HALT`, it is popped, the module state is
   marked `INITIALIZED`, and the module value is pushed onto the caller's
   stack.

### 4.4 Cross-module execution

- **Global/constant access** is frame-aware: `LOAD_GLOBAL`, `STORE_GLOBAL`,
  `LOAD_CONST`, and `LOAD_BUILTIN` resolve against the frame's defining
  module, not the caller's.
- **Cross-module calls**: `invokeClosure` no longer rejects closures whose
  defining module differs from the context's primary module. The frame is
  created with the closure's defining module view, so globals resolve
  correctly.
- **Module attribute access**: `LOAD_ATTR` on a `VmModuleValue` that
  represents a user module resolves the named exported global. Private
  (non-exported) names raise `ATTRIBUTE_ERROR`.
- **Cross-module classes/objects**: `LOAD_OBJECT_ATTR`, `STORE_OBJECT_ATTR`,
  `buildClass`, `makeMethod`, `storeClassMember`, and `invokeConstructor`
  all use the frame's (or class's) module view, enabling cross-module
  object usage.
- **Cross-module generators**: generators preserve their defining module
  view across suspension and resumption. The per-module frame and capture
  environment are retained.
- **Cross-module closures**: closures carry their defining module view.
  Capture environments are computed per-module using the defining module's
  `requiredCaptures` map.

### 4.5 GC integration

Module states are GC roots. The `collectRoots` method includes all
registered module states' globals, constants, environments, frames, and
module values. Live objects referencing module state keep the module alive.

---

## 5. Security Model

### 5.1 No host filesystem access

The language core does not depend on Minecraft or NeoForge APIs. Module
discovery goes through the `VmModuleLoader` abstraction. The
`StorageModuleLoader` uses the existing `StorageBackend` with
`StorageIdentifier` validation (namespace allowlist, segment pattern,
path traversal prevention).

### 5.2 Capability sandbox

User modules are marked with `REQUIREMENT_USER_MODULE` in their module
requirement records. The PBC verifier skips the capability registry check
for user modules but rejects any capability declarations on them. Device
modules (e.g. `powerup.*`) continue to require capability registration.

### 5.3 Deterministic errors

All module loading failures produce guest-facing errors:
- Missing module → `IMPORT_ERROR`
- Circular import → `IMPORT_ERROR` (circular import detected)
- Missing exported symbol → `ATTRIBUTE_ERROR`
- Private symbol access → `ATTRIBUTE_ERROR`
- Failed initialization → `IMPORT_ERROR`
- Unregistered closure module → `REFERENCE_INVALID`

No host exceptions escape to guest code.

### 5.4 Resource limits

- Module requirements bounded by `limits.maxModules()`.
- Instruction budget shared across all modules (imported module execution
  counts against the same `maxInstructions` budget).
- Call depth, memory, and collection limits apply uniformly.

---

## 6. Initialization Semantics

- **Exactly-once**: Each module's top-level code executes exactly once per
  VM session. Repeated imports return the cached module value.
- **Circular detection**: If module A imports B and B imports A, the second
  import raises `IMPORT_ERROR` (circular import detected).
- **Partial initialization**: A module in `INITIALIZING` state cannot be
  accessed by other modules. Attempts raise `IMPORT_ERROR`.
- **Failure handling**: If module initialization fails, the state is marked
  `FAILED` and subsequent imports raise `IMPORT_ERROR` with the original
  failure reason.
- **Bounded loading**: Module count is bounded by `maxModules()`. Loading
  depth is bounded by the call-stack depth limit.

---

## 7. Test Coverage

**`ModuleStage5Test`** (14 tests):
- Simple import + cross-module function call
- From-import (named symbol)
- Aliased import (`import X as Y`)
- From-import aliased (`from X import Y as Z`)
- Private symbol access rejection
- Missing module error
- Cross-module class instantiation and method calls
- Cross-module closure capture
- Repeated import (cache)
- Circular import detection
- Missing exported symbol
- Deep import chains (3+ levels)
- Cross-module generators

**`ReExportStage5Test`** (8 tests):
- Simple re-export of functions
- Aliased re-export
- Multi-hop re-export chains (A→B→C→main)
- Re-export of classes
- Private symbol re-export rejection
- Missing symbol re-export rejection
- Circular re-export detection
- Module initialization exactly once

**`CrossModuleInheritanceTest`** (6 tests):
- Cross-module inheritance and polymorphic dispatch
- Cross-module `super()` and constructor chaining
- Multi-level inheritance spanning multiple modules (A→B→C)
- Cross-module properties and visibility
- Invalid base class produces guest error
- Cross-module static methods and bound methods

**`PbcHardeningTest`** (9 tests):
- Valid cross-module base reference accepted
- Negative `ClassRecord.reserved` rejected by verifier
- Invalid module requirement index rejected
- Invalid class-name index rejected
- Local-base record with nonzero reserved rejected
- Re-exported base class with valid identity accepted
- Runtime base from wrong module rejected (identity mismatch)
- Runtime base with wrong class name rejected (identity mismatch)
- PBC V1 records remain accepted

Plus parser tests for import/from/export syntax.

---

## 8. Deferred Limitations

1. **Wildcard imports**: `from module import *` is parsed but rejected at
   compilation time.
2. **Module unloading/replacement**: Modules are loaded once per VM session
   and never unloaded. Live objects keep module state alive via GC roots.
   Hot-reload is deferred.
3. **Package manager**: Package installation and resolution UI are deferred
   (L11 in the roadmap).
4. **V2 checkpoint restore with modules**: Checkpoint restoration for
   sessions that have loaded imported modules is not yet supported. The
   checkpoint format does not yet serialize the module registry.
5. **Static MRO verification across modules**: The PBC verifier cannot
   statically compute the full MRO for cross-module inheritance (the base
   class is in another module). MRO is computed at runtime instead. This is
   a safe design choice — runtime verification ensures correctness.
