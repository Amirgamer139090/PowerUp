# Power Up! bytecode specification

> **Status:** PBC format v1.0 is specified here, including its binary layout, opcode assignments, metadata, resource limits, and conceptual examples. The JDK-only supported-subset AST-to-PBC compiler, canonical PBC encoder/decoder with integrity checks, decoded-module verifier, bounded VM, incremental sessions, host-driven cooperative scheduler, and checkpoint persistence are implemented and tested. The verifier still accepts an already-decoded module; file decoding never bypasses verification. **Specified** means a format or verification rule is defined; it does not imply that every opcode or runtime subsystem is implemented.

This is the single authoritative PBC specification. The [value model](value-model.md), [name-resolution contract](name-resolution.md), [execution semantics](execution-semantics.md), [exception model](exception-model.md), [memory management](memory-management.md), [storage specification](storage-specification.md), [device API contract](device-api-contract.md), and [security model](security-model.md) remain authoritative for their respective runtime contracts.

## 1. Goals and scope

Power Up! Bytecode (PBC) is designed to be:

- platform-independent and independent of JVM object serialization;
- versioned independently for the PBC format, language semantics, compiler producer, module APIs, and checkpoints;
- deterministically encoded, with canonical table ordering and no hash-order-dependent output;
- compact enough for constrained programmable devices while remaining straightforward to verify;
- bounded in file size, section size, table counts, instruction count, stack depth, call depth, collections, and exception nesting;
- independently verifiable before execution, including when the file came from untrusted in-game storage;
- suitable for persistent disk storage and future execution on different devices;
- unable to grant capabilities by itself. The device profile and capability layer remain authoritative.

PBC v1.0 is a stack-based instruction format. The format itself does not require a particular compiler, encoder/decoder implementation, verifier implementation, or VM. This repository includes a JDK-only compiler for the currently supported AST subset, a canonical PBC codec, a decoded-module verifier, a bounded VM for the supported instruction subset, incremental execution sessions, a host-driven cooperative scheduler, and bounded checkpoint persistence. The instruction names and numbers in this document are the specified v1 format, not a claim that every opcode or runtime subsystem is implemented.

## 2. Versioning and compatibility

Versions are unsigned 16-bit values packed as `(major << 8) | minor`. Thus version 1.0 is `0x0100`. The value `0x0000` is invalid for a produced file.

| Version axis | PBC v1.0 value | Compatibility rule |
| --- | --- | --- |
| PBC format | `0x0100` | A reader must support the exact format version. It must not guess a layout for an unknown version. |
| Language | `0x0100` | The verifier supports language 1.0 semantics. Another language version is rejected unless the reader explicitly declares support for it. |
| Compiler producer | `0x0100` initially | This identifies the producer, not a trust or security boundary. A nonzero packed value is syntactically valid; caches and device policy use the exact value. |
| Module/API | Per module record | Module major/minor versions are checked against the device registry at import and call time. |
| Checkpoint | Independent | Checkpoints have their own format version and are not PBC files. |

The compiler producer version identifies this implementation's output and is not a trust or security boundary. A future compatible format revision must explicitly define which minor versions a reader accepts. Optional sections can provide additive compatibility only within the same PBC format version; they do not make an unknown format version readable.

Unknown mandatory sections, unknown mandatory feature bits, unknown opcodes, nonzero reserved fields, and unsupported versions are rejected. Unknown optional extension sections are handled only by the rules in [Section directory](#5-file-layout-and-section-directory). An unknown opcode can never be skipped safely because its stack effect and length are unknown.

## 3. Primitive encoding

All multibyte integers are **big-endian**. PBC v1.0 does not use variable-length integers.

| Encoding | Meaning |
| --- | --- |
| `u8` | Unsigned 8-bit integer. |
| `u16` | Unsigned 16-bit integer, big-endian. |
| `u32` | Unsigned 32-bit integer, big-endian. |
| `u64` | Unsigned 64-bit integer, big-endian. |
| `i32` | Signed 32-bit two's-complement integer, big-endian; used for relative jump displacements. |
| `i64` | Signed 64-bit two's-complement integer, big-endian; used for integer constants. |

Offsets and lengths are `u32`, but all offset arithmetic is performed in an unsigned 64-bit or wider checked domain before allocation or reading. A wrapped `offset + length`, a count beyond a limit, or a length beyond the containing section is invalid. No variable-length integer, varint, zigzag encoding, or implementation-defined integer representation is permitted.

Strings and names use UTF-8 with explicit byte lengths. The byte sequence must be valid UTF-8 and represent Unicode scalar values without unpaired surrogates. No Unicode normalization is performed. Constant strings may contain U+0000; names, module names, capability names, and built-in names may not contain U+0000. String indexing and equality remain code-point based as defined by the [value model](value-model.md); UTF-8 byte positions are not language indexes.

The sentinel values are context-specific:

- `0xFFFFFFFF` means `NO_NAME` for name fields, `NO_EXCEPTION_RECORD` for a function's `exception_start`, or `NO_OFFSET` for an exception record's `cleanup_offset`, only where explicitly allowed below.
- `0xFFFF` means no parent function only in the module function's `parent_function_id` field.
- All other reserved fields and reserved enum values must be zero or otherwise rejected as specified.

## 4. Central limits

The following are the PBC v1.0 format ceilings. They are centralized here so a device profile can select lower limits without changing the binary format. A profile may lower a runtime or loading limit, but may not raise a format ceiling. Counts and lengths are validated before their corresponding allocation.

| Resource | PBC v1.0 ceiling | Reason and enforcement |
| --- | ---: | --- |
| Total file size | 1,048,576 bytes (1 MiB) | Bounds input storage and loader work on constrained devices. |
| Any section payload | 262,144 bytes (256 KiB) | Bounds each section allocation and decode region. |
| Directory entries / sections | 32 | Bounds the fixed header/directory and loader metadata. |
| Unknown optional extension sections | 16 | Bounds skipped extension metadata; known optional sections are separate. |
| Constant-pool entries | 4,096 | Bounds constant table allocation and verification. |
| Name-table entries | 4,096 | Bounds name table allocation and lookup metadata. |
| String constant UTF-8 payload | 16,384 bytes | Bounds each immutable string constant before allocation. |
| Name, module, or capability name UTF-8 payload | 256 bytes | Bounds identifiers and registry keys. |
| Function records | 1,024 | Bounds function metadata and code-range verification. |
| Instructions | 32,768 | Bounds opcode decoding and static control-flow analysis. |
| Function code range | 262,144 bytes | Also constrained by the instruction-section size. |
| Function parameters | 64 | Bounds positional argument metadata and call binding. |
| Local, cell, free, global, or built-in slots per function | 1,024 each | Bounds frame/capture metadata and operand indexes. |
| Operand stack depth | 256 values | Bounds each verified frame stack and runtime stack checks. |
| Call depth | 64 frames | Bounds runtime call-stack and recursion resource use. |
| Collection construction items | 1,024 items or pairs | Bounds `BUILD_LIST`, `BUILD_DICT`, and related allocation checks. |
| Call arguments | 64 | Bounds `CALL` operand stack and argument metadata. |
| Exception records | 1,024 total | Bounds exception-table allocation and verification. |
| Exception-handler nesting | 32 active regions | Bounds exceptional control-flow analysis and unwinding. |
| Function parent depth | 64 | Bounds closure/free-variable descriptor chains. |
| Required modules | 64 | Bounds module requirement records and import metadata. |
| Capabilities per module | 64 | Bounds module requirement records; capabilities are not granted by PBC. |
| Function recursion declaration | 64 active calls | Non-module function metadata; runtime may impose a lower program/device limit. |

The instruction count is the number of opcodes, not the number of bytes. The instruction-stream byte length is independently bounded by the section limit. These are ceilings, not a promise that every combination of maxima fits in a file; the file and section limits apply simultaneously. Runtime instruction, memory, storage, and device budgets remain separate and may be lower.

## 5. File layout and section directory

### 5.1 Overall layout

A PBC file has the following canonical layout, with no padding between structures:

```text
fixed header (32 bytes)
section directory (20 bytes per entry)
section payloads, contiguous in directory order
8-byte integrity footer
```

The directory is sorted by ascending `section_id`. Section payloads occur in that same directory order, beginning immediately after the header/directory. There are no gaps, alignment bytes, or trailing bytes before the footer. Empty sections have length zero and may have the same offset as the following section; nonzero sections may not overlap.

The footer offset is `file_size - 8`. The final section payload must end exactly at the footer offset. The header size is `32 + 20 * section_count`, and the directory must occupy exactly that many bytes.

### 5.2 Fixed header

All fields are big-endian.

| Header offset | Size | Field | Required value or meaning |
| ---: | ---: | --- | --- |
| 0 | 4 | `magic` | Bytes `50 42 43 00` (ASCII `PBC` followed by a zero byte). |
| 4 | 2 | `format_version` | Currently `0x0100`. |
| 6 | 2 | `language_version` | Currently `0x0100`, or another explicitly supported language version. |
| 8 | 2 | `compiler_version` | Nonzero packed producer version; initially `0x0100`. |
| 10 | 2 | `reserved` | Zero. |
| 12 | 4 | `feature_flags` | Known feature bits only; see below. |
| 16 | 4 | `header_size` | Exactly `32 + 20 * section_count`. |
| 20 | 2 | `section_count` | Number of directory entries, including optional sections. |
| 22 | 2 | `directory_entry_size` | Exactly `20`. |
| 24 | 4 | `reserved` | Zero. |
| 28 | 4 | `reserved` | Zero. |

Feature flag bits are:

| Bit | Name | Meaning and verification |
| ---: | --- | --- |
| `0x0001` | `FEATURE_EXCEPTIONS` | Exception records or exception instructions are required. The low feature bits are recomputed from function and section metadata. |
| `0x0002` | `FEATURE_MODULES` | Module requirements or module/attribute instructions are required. |
| `0x0004` | `FEATURE_CLOSURES` | Function creation or cell/free capture metadata is required. |
| `0x0008` | `FEATURE_YIELD` | At least one `YIELD` instruction is present. |
| `0x0010` | `FEATURE_SOURCE_MAP` | The optional source-map section is present exactly when this bit is set. |
| `0x0020` | `FEATURE_DEBUG_INFO` | The optional debug section is present exactly when this bit is set. |

All other feature bits are reserved and must be zero. The low four bits are computed exactly as follows:

- `FEATURE_EXCEPTIONS` is set if the exception table is nonempty or any exception instruction is present.
- `FEATURE_MODULES` is set if module requirements are nonempty or any `IMPORT_MODULE`/`LOAD_ATTR` instruction is present.
- `FEATURE_CLOSURES` is set if any `MAKE_FUNCTION` is present or any function has cell/free capture metadata.
- `FEATURE_YIELD` is set if any `YIELD` instruction is present.

The two optional-section bits exactly reflect the presence of their corresponding sections. Unknown optional extension sections do not set a known feature bit and have no execution semantics.

### 5.3 Directory entry

Each 20-byte directory entry has this layout, relative to the entry start:

| Offset | Size | Field | Meaning |
| ---: | ---: | --- | --- |
| 0 | 2 | `section_id` | Section identifier; entries are sorted by this value. |
| 2 | 2 | `flags` | Exactly one of `MANDATORY = 0x0001` or `OPTIONAL = 0x0002`; all other bits are zero. |
| 4 | 4 | `offset` | Absolute byte offset from the start of the file. |
| 8 | 4 | `length` | Section payload length in bytes. |
| 12 | 4 | `element_count` | Record/instruction count as defined for the section; zero for opaque optional sections. |
| 16 | 4 | `crc32` | CRC-32 of the exact section payload bytes. |

The standard section identifiers are:

| ID | Section | Flag | `element_count` |
| ---: | --- | --- | --- |
| `0x0001` | Constant pool | Mandatory | Number of constant records. |
| `0x0002` | Name table | Mandatory | Number of name records. |
| `0x0003` | Function table | Mandatory | Number of function records. |
| `0x0004` | Module requirements | Mandatory | Number of module records; zero is allowed. |
| `0x0005` | Exception table | Mandatory | Number of exception records; zero is allowed. |
| `0x0006` | Instruction stream | Mandatory | Number of decoded instructions, not bytes. |
| `0x0007` | Source map | Optional | Zero; opaque extension payload in v1.0. |
| `0x0008` | Debug metadata | Optional | Zero; opaque extension payload in v1.0. |
| `0x0107` | Unpack patterns | Optional | Zero; recursive descriptor payload defined in §11.6.1. |

Every standard mandatory section must occur exactly once. The source-map and debug sections may occur only with `OPTIONAL` flags and zero `element_count`; their payloads are ignored by the v1 verifier and VM. Section ID `0x0000`, IDs `0x0009` through `0x00FF`, and all reserved flags are invalid.

An unknown section with ID `0x0100` or greater is accepted only when it has `OPTIONAL` flags, `element_count = 0`, valid bounds, and a valid section CRC. Its payload is opaque and ignored for verification and execution. The known `0x0107` unpack-pattern section is decoded and verified instead of treated as opaque. An unknown mandatory section, an unknown standard/reserved ID, a duplicate section ID, or an unknown optional section with a nonzero count is rejected. This rule permits additive extension sections without allowing unknown mandatory behavior.

### 5.4 Integrity footer

The final eight bytes are:

| Footer offset | Size | Field | Required value |
| ---: | ---: | --- | --- |
| `file_size - 8` | 4 | `footer_magic` | Bytes `50 42 43 46` (`PBCF`). |
| `file_size - 4` | 4 | `file_crc32` | CRC-32 of every byte from file offset 0 through the footer magic, inclusive. The checksum field itself is excluded. |

CRC-32 is the reflected IEEE CRC-32/ISO-HDLC algorithm: polynomial `0xEDB88320`, initial value `0xFFFFFFFF`, and final XOR `0xFFFFFFFF`. Each directory `crc32` covers only that section's payload bytes. The footer CRC covers the header, directory, all section payloads, and the footer magic. A reader validates lengths and bounds before allocating section payloads, then validates the footer and section CRCs before verification or execution.

CRC-32 detects accidental corruption only. It does **not** authenticate a file, establish a trusted origin, or protect against a malicious writer who recomputes checksums. A future signature or trusted-origin mechanism must be a separately versioned format feature with its own coverage, key registry, and verification rules; it must not be conflated with CRC-32.

## 6. Constant pool

The constant-pool section contains `element_count` records with no padding or trailing bytes. Each record starts with a `u8 kind`:

| Kind | Value | Payload after `kind` |
| ---: | --- | --- |
| `0x00` | `None` | No payload. |
| `0x01` | Boolean | One `u8`: `0` for `False`, `1` for `True`; all other values are invalid. |
| `0x02` | Signed 64-bit integer | One `i64`, big-endian, two's complement. |
| `0x03` | Binary64 float | One `u64` containing the exact IEEE 754 raw bits, big-endian. |
| `0x04` | Unicode string | One `u32` UTF-8 byte length followed by that many bytes. |

All other kind values are reserved and invalid. A string constant is limited to 16,384 UTF-8 bytes and must satisfy the string encoding rules. Float constants preserve the exact raw bit pattern, including signed zero and NaN payloads. Constant-pool deduplication uses the complete encoded record bytes, not language equality. Consequently, `+0.0` and `-0.0`, or different NaN payloads, can be distinct pool entries even though language equality has its own rules.

For deterministic encoding, constant records are deduplicated by exact encoded bytes and sorted lexicographically by those complete encoded bytes using unsigned byte comparison. A prefix sorts before a longer record. Pool indexes are dense after sorting and are `u32` operands. This ordering is an encoding rule, not numeric ordering and not an equality rule.

The pool contains only immutable constants. Lists, dictionaries, functions, closures, iterators, module handles, slice descriptors, and arbitrary Java objects are never embedded as shared mutable constants. Mutable collections are created by `BUILD_LIST` and `BUILD_DICT`; functions are created by `MAKE_FUNCTION`.

`None` is a valid pool kind for independently produced valid files. A canonical compiler emits `LOAD_NONE` for a source `None` literal rather than spending a constant-pool index; the verifier accepts either representation because they have the same value semantics.

## 7. Name table

Each name record is a `u32` UTF-8 byte length followed by the name bytes. Names are nonempty, contain no U+0000, are limited to 256 UTF-8 bytes, and satisfy the UTF-8 rules. Names are deduplicated by exact UTF-8 byte sequence and sorted lexicographically by unsigned UTF-8 bytes. Indexes are dense after sorting and are `u32` operands.

The table can contain source identifiers, function names, attribute names, module names, capability names, built-in names, and exception-class names. Its presence does not make any of those names valid in every context:

- module names must exactly match the device allow-list and module registry;
- built-in names must exactly match the active built-in registry;
- exception class names must belong to the closed language exception hierarchy;
- attribute names are resolved only through the capability layer;
- `NO_NAME` (`0xFFFFFFFF`) is reserved for fields that explicitly permit it and is not a valid table index.

The name table is not a persistent form of `NameResolver` scope or symbol IDs. It supplies stable text for diagnostics, deduplication, and registry checks; PBC-local slot and function IDs provide execution identity.

## 8. Function table and scope metadata

### 8.1 Function record layout

The function table contains function records in dense function-ID order. Function ID 0 is the module function. Other functions follow in deterministic depth-first lexical order: a parent precedes its nested functions, and siblings retain source order. Function IDs are PBC-local and are **not** resolver scope IDs, symbol IDs, or persistent source identities.

Each function record starts with a fixed 60-byte header:

| Relative offset | Size | Field | Meaning |
| ---: | ---: | --- | --- |
| 0 | 2 | `flags` | Bit 0 is `IS_MODULE`; bit 1 is `IS_ASYNC` for non-module V2 async functions; all other bits are zero. |
| 2 | 2 | `parent_function_id` | Lexical parent function ID; `0xFFFF` only for function 0. |
| 4 | 2 | `parameter_count` | Number of leading positional parameter slots. |
| 6 | 2 | `reserved` | Zero. |
| 8 | 4 | `name_index` | Function name; `NO_NAME` only for the module function. |
| 12 | 4 | `code_offset` | Byte offset from the instruction-stream payload start. |
| 16 | 4 | `code_length` | Byte length of this function's instruction range. |
| 20 | 4 | `local_count` | Number of local slot descriptors. |
| 24 | 4 | `cell_count` | Number of cell slot descriptors. |
| 28 | 4 | `free_count` | Number of free-variable descriptors. |
| 32 | 4 | `global_count` | Number of module global descriptors; zero for non-module functions. |
| 36 | 4 | `builtin_count` | Number of module built-in descriptors; zero for non-module functions. |
| 40 | 4 | `max_stack` | Exact verified maximum operand-stack depth. |
| 44 | 4 | `recursion_limit` | Zero for module; 1 through 64 for other functions. |
| 48 | 4 | `resource_flags` | Low feature bits used by this function; high bits zero. |
| 52 | 4 | `exception_start` | First global exception-record index, or `NO_EXCEPTION_RECORD` when count is zero. |
| 56 | 2 | `exception_count` | Number of contiguous exception records belonging to this function. |
| 58 | 2 | `reserved` | Zero. |

The fixed header is followed immediately by these arrays, in this order, with no padding:

1. `local_count` local descriptors, 6 bytes each: `u32 name_index`, `u16 flags`.
2. `cell_count` cell descriptors, 4 bytes each: `u16 local_slot`, `u16 reserved = 0`.
3. `free_count` free descriptors, 8 bytes each: `u32 name_index`, `u16 depth`, `u16 cell_slot`.
4. For the module function only, `global_count` global descriptors, 6 bytes each: `u32 name_index`, `u16 flags`.
5. For the module function only, `builtin_count` built-in descriptors, 6 bytes each: `u32 name_index`, `u16 flags = 0`.

Thus a record length is:

```text
60 + 6 * local_count + 4 * cell_count + 8 * free_count
     + (module ? 6 * global_count + 6 * builtin_count : 0)
```

The function-table section is the concatenation of these variable-length records in function-ID order. Its length must be consumed exactly. Counts are checked against the central limits before their arrays are read or allocated.

### 8.2 Function and code-range invariants

- Function 0 has `IS_MODULE`, `parent_function_id = 0xFFFF`, no parameters, no local/cell/free slots, `recursion_limit = 0`, and `name_index = NO_NAME`.
- Every other function has a valid parent ID smaller than its own ID, a valid non-`NO_NAME` name, and a recursion declaration from 1 through 64. Parent links are acyclic and represent lexical nesting only.
- The module function's local, cell, and free counts are zero. Non-module functions have zero global and built-in counts.
- `code_offset` and `code_length` are absolute byte offsets in the instruction-stream payload. Code ranges are nonempty, contiguous, non-overlapping, and ordered by function ID: the first starts at 0, each next starts at the previous range end, and the last ends at the instruction-section length.
- Every code-range endpoint is an instruction boundary. The instruction stream is partitioned completely by function ranges; there are no unowned bytes.
- `max_stack` is not trusted. The verifier computes the maximum stack depth over all normal and exceptional control-flow paths and requires exact equality, with a ceiling of 256.
- `resource_flags` uses `FEATURE_EXCEPTIONS`, `FEATURE_MODULES`, `FEATURE_CLOSURES`, and `FEATURE_YIELD` from the header. It is set exactly when the function contains the corresponding instructions or capture/exception metadata. The header's low bits are computed from the whole file using Section 5.2 and must be consistent with these function flags and the module/exception tables.
- `exception_start` and `exception_count` select a contiguous range in the exception table. A zero count requires `NO_EXCEPTION_RECORD`; a nonzero count requires a valid range whose records all name this function.

### 8.3 Local, cell, free, global, and built-in descriptors

Local descriptor flags are:

- bit 0 `PARAMETER`: the slot is a positional parameter;
- bit 1 `CELL_BACKED`: the slot has a corresponding cell descriptor;
- all other bits are reserved and zero.

The first `parameter_count` local descriptors are parameters in declaration order and have the parameter flag. Other local bindings follow in deterministic first-declaration source order. Local names are unique within a function. A cell-backed local must be accessed with `LOAD_CELL`/`STORE_CELL`; an uncaptured local must be accessed with `LOAD_LOCAL`/`STORE_LOCAL`.

Each cell descriptor maps a cell slot to a local slot. Cell slot indexes are dense array indexes. Every cell-backed local has exactly one cell descriptor, every cell descriptor references a cell-backed local, and the mapping is one-to-one. Cell slots are ordered by local slot index. `STORE_CELL` updates the shared cell and is therefore visible to closures through late binding.

A free descriptor contains:

- `name_index`: the captured binding's name, used for validation and diagnostics;
- `depth`: the number of lexical parent hops from the referencing function to the declaring function, starting at 1 for the immediate parent;
- `cell_slot`: the cell slot index in the **declaring** function's function record.

The verifier walks `parent_function_id` links exactly `depth` times, checks that the declaring function exists, checks its cell-slot range, and requires the declaring cell's local name to match `name_index`. For a descriptor with `depth > 1`, every intermediate function on that chain must have a corresponding free descriptor for the same declaring binding with a smaller depth, so its capture environment retains the required parent link without copying the complete environment. Missing forwarding metadata is invalid. Free descriptor names are unique within a function. There is no `STORE_FREE`: version 1 does not support `nonlocal`, and captured variables are written by their declaring function through `STORE_CELL`.

Global descriptors exist only in the module function and include both declared module bindings and synthetic unresolved globals. Global slot indexes are dense and assigned by ascending name-table index. Global descriptor bit 0 `DECLARED` distinguishes a real module binding from a synthetic unresolved name. `LOAD_GLOBAL` may read either form; an undeclared or uninitialized synthetic binding raises `NameError` at runtime. `STORE_GLOBAL` requires a declared slot. Global names are unique.

Built-in descriptors also exist only in the module function. Built-in slot indexes are dense and assigned by ascending name-table index. Every built-in descriptor name must exactly match the active built-in registry during verification/loading. `LOAD_BUILTIN` uses the resulting PBC-local built-in slot, not a resolver symbol ID. A missing registry entry is a load/validation failure; bytecode does not invent built-ins.

This mapping preserves the resolver's `LOCAL`, `CELL`, `FREE`, `GLOBAL`, and `BUILTIN` categories without serializing its transient IDs. Attribute names are not variable references and are encoded only through `LOAD_ATTR`.

## 9. Module requirements

The module-requirements section contains module records sorted by module name UTF-8 bytes and then API version. Module indexes are dense and are the `u16 module_slot` operands of `IMPORT_MODULE`.

Each module record has a fixed 16-byte header followed by capability name indexes:

| Relative offset | Size | Field | Meaning |
| ---: | ---: | --- | --- |
| 0 | 4 | `name_index` | Stable namespaced module name in the name table. |
| 4 | 2 | `api_major` | Nonzero module/API major version; `0xFFFF` is invalid. |
| 6 | 2 | `api_minor` | Module/API minor version; `0xFFFF` is invalid. |
| 8 | 2 | `capability_count` | Number of required capability names. |
| 10 | 2 | `flags` | Reserved; zero. |
| 12 | 4 | `reserved` | Zero. |
| 16 | 4 each | `capability_name_index` | Required capability names, sorted by name-table index and deduplicated. |

A record length is `16 + 4 * capability_count`. Module and capability names are unique in their respective scopes. Module names must exactly match the conceptual allow-list in the [device API contract](device-api-contract.md), and versions must match the active registry. Empty module requirements are valid when the program has no module dependencies.

A module requirement is a declaration of a dependency, not a grant. The loader and capability layer check the device profile, module version, and required capabilities at import and again at API call time. Unknown, unavailable, incompatible, or unauthorized modules produce the controlled import/permission behavior in that contract. PBC never contains a raw adapter, Java object, host handle, or unrestricted import path.

## 10. Exception table

Each exception record is exactly 28 bytes:

| Relative offset | Size | Field | Meaning |
| ---: | ---: | --- | --- |
| 0 | 2 | `function_id` | Function owning the protected region. |
| 2 | 2 | `kind` | `0` for `EXCEPT`, `1` for `FINALLY`; other values invalid. |
| 4 | 4 | `protected_start` | Absolute instruction-stream byte offset of the region start. |
| 8 | 4 | `protected_length` | Nonzero region length in bytes. |
| 12 | 4 | `handler_offset` | Absolute instruction-stream byte offset of the handler/finally suite. |
| 16 | 4 | `cleanup_offset` | Continuation after a `FINALLY` suite, or `NO_OFFSET` for `EXCEPT`. |
| 20 | 4 | `exception_name_index` | Exception class name, or `NO_NAME` for catch-all/`FINALLY`. |
| 24 | 4 | `reserved` | Zero. |

For an `EXCEPT` record, `handler_offset` is required, `cleanup_offset = NO_OFFSET`, and `exception_name_index` is either `NO_NAME` for an ordinary-`Exception` catch-all or a valid closed-hierarchy exception class name. For a `FINALLY` record, `exception_name_index = NO_NAME`, `handler_offset` starts the cleanup suite, and `cleanup_offset` is the required continuation after that suite.

For an `EXCEPT` record, normal completion of the protected range falls through to the range end; the handler is entered only for an ordinary exception. For a `FINALLY` record, normal completion at the range end enters `handler_offset` with no pending exception, and a normally completed `END_FINALLY` continues at `cleanup_offset`. On an exceptional, return, loop-control, or cancellation exit, the pending action is saved in the frame's exception context and `END_FINALLY` resumes it according to the exception model. The protected region's normal-exit stack height must equal its setup entry height.

All offsets must be instruction boundaries in the same function. The protected range must be nonempty and contained in that function's code range. Handler and cleanup targets must be instruction boundaries outside their own protected range. Regions in one function must be disjoint or properly nested; partial overlaps are invalid. Records are sorted by function ID, protected start, kind, and handler offset, and each function's records are contiguous as referenced by its function record.

`SETUP_EXCEPT` and `SETUP_FINALLY` reference a global exception-record index. The opcode kind, record kind, function, and `protected_start` must agree with the instruction's own offset. At most 32 regions may be active at one instruction. Exception class names cannot cause arbitrary class loading or host access.

On an `EXCEPT` handler entry, the operand stack is normalized to the protected region's entry height plus one exception value. On a `FINALLY` entry, the operand stack is normalized to the protected region's entry height; pending exception, return, loop, or cancellation state is held in the frame's exception context, not hidden in operand-stack values. `END_FINALLY` completes the innermost finally context and resumes the pending action according to the [exception model](exception-model.md). The verifier checks these stack-normalization rules rather than trusting handler metadata.

## 11. Instruction stream and opcode encoding

The instruction-stream payload is a sequence of instructions with no padding:

```text
u8 opcode
fixed-size operands in big-endian order, if any
```

The directory's `element_count` is the exact number of decoded instructions. Decoding must consume the section exactly. Every opcode has a fixed length determined by its opcode and operand table; there are no variable-length instructions or varints. Function code ranges and exception offsets must land on decoded instruction boundaries.

Unless a row below says otherwise, normal control falls through to the next instruction in the same function. A jump displacement is a signed `i32` relative to the **next instruction's byte offset**:

```text
target = next_instruction_offset + displacement
```

The addition is checked in a signed 64-bit or wider domain. The target must be an instruction boundary inside the current function's code range. Jumps into operand bytes, outside the function, or into another function are invalid. There are no `BREAK` or `CONTINUE` opcodes; the compiler lowers them to verified `JUMP` instructions after the contextual validator has checked their language context.

Opcode assignments are finalized for PBC v1.0. `0x00` and every unassigned value are reserved invalid opcodes. Assigned groups are:

| Range | Group |
| --- | --- |
| `0x01`–`0x05` | Constants and stack |
| `0x10`–`0x17` | Variables |
| `0x20`–`0x2F` | Arithmetic and comparison |
| `0x30`–`0x33` | Logic and jumps |
| `0x40`–`0x48` | Collections, slices, and unpacking |
| `0x50`–`0x52` | Iteration |
| `0x60`–`0x62` | Functions |
| `0x70`–`0x73` | Exceptions |
| `0x80`–`0x81` | Modules and attributes |
| `0x90`–`0x91` | Runtime scheduling and termination |

A future opcode assignment requires a new PBC format version or an explicitly versioned extension with verifier support. Existing v1 files never treat reserved opcodes as optional instructions.

### 11.1 Cost categories

Every instruction consumes at least one instruction-budget unit. The following categories add deterministic resource accounting; they are categories, not hidden host costs:

| Category | Meaning |
| --- | --- |
| `LOW` | Fixed low-cost stack, name, or control operation. |
| `CONST` | Constant-pool load and any bounded immutable-value materialization. |
| `STACK` | Operand-stack duplication, rotation, or stack-depth accounting. |
| `ARITH` | Checked numeric operation and result accounting. |
| `COMPARE` | Value/identity comparison and any bounded recursive-equality work. |
| `COLLECTION` | Collection construction, access, mutation, or slice operation. |
| `ITER` | Iterator creation, advancement, and fail-fast checks. |
| `ALLOC` | Managed closure, slice, or other reference-value allocation. |
| `CALL` | Call-frame creation, argument binding, return, or callee budget. |
| `EXCEPTION` | Exception-region, unwinding, or cleanup accounting. |
| `MODULE` | Module registry, capability, attribute, or adapter accounting. |
| `SCHEDULER` | Cooperative scheduling or termination accounting. |

The tables below list ordinary language-level exceptions. Invalid bytecode is rejected by the verifier rather than deferred to a runtime exception. Every instruction can additionally encounter the non-catchable hard instruction, memory, security, or cancellation paths defined by the [exception model](exception-model.md).

### 11.2 Constants and stack

Stack notation lists values from bottom to top; the rightmost value is the top.

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x01` | `LOAD_CONST u32 constant_index` | `[] -> [value]` | Loads a validated immutable constant; `MemoryError` for checked materialization refusal. | `CONST` | No |
| `0x02` | `LOAD_NONE` | `[] -> [None]` | Pushes the singleton; no ordinary exception. | `LOW` | No |
| `0x03` | `POP` | `[value] -> []` | Discards the top value; no ordinary exception. | `LOW` | No |
| `0x04` | `DUP` | `[value] -> [value, value]` | Duplicates the reference, not a deep copy; `MemoryError` for checked stack growth refusal. | `STACK` | No |
| `0x05` | `ROT u16 depth` | `[..., x1, ..., xn] -> [..., xn, x1, ..., x(n-1)]` | Rotates the top `depth` values right; verifier requires `2 <= depth <= current stack height`; no ordinary exception after verification. | `STACK` | No |

For example, `ROT 3` changes `[..., a, b, c]` to `[..., c, a, b]`. The stack height is unchanged.

### 11.3 Variables

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x10` | `LOAD_LOCAL u16 local_slot` | `[] -> [value]` | Reads an uncaptured local; `UnboundLocalError` if uninitialized. | `LOW` | No |
| `0x11` | `STORE_LOCAL u16 local_slot` | `[value] -> []` | Initializes or updates an uncaptured local; no ordinary exception after slot verification. | `LOW` | No |
| `0x12` | `LOAD_CELL u16 cell_slot` | `[] -> [value]` | Reads a current-function captured cell; `UnboundLocalError` if uninitialized. | `LOW` | No |
| `0x13` | `STORE_CELL u16 cell_slot` | `[value] -> []` | Writes a current-function captured cell, visible through late binding; no ordinary exception after slot verification. | `LOW` | No |
| `0x14` | `LOAD_FREE u16 free_index` | `[] -> [value]` | Reads a captured cell through the descriptor chain; `UnboundLocalError` for an uninitialized cell or `RuntimeError` for an invalid capture chain. | `LOW` | No |
| `0x15` | `LOAD_GLOBAL u16 global_slot` | `[] -> [value]` | Reads a module slot; `NameError` for an undeclared or uninitialized synthetic global. | `LOW` | No |
| `0x16` | `STORE_GLOBAL u16 global_slot` | `[value] -> []` | Writes a declared module slot; `NameError` if the binding is unavailable. | `LOW` | No |
| `0x17` | `LOAD_BUILTIN u16 builtin_slot` | `[] -> [value]` | Reads an explicitly registered built-in; `NameError` if the runtime registry no longer provides it. | `LOW` | No |

There is deliberately no `STORE_FREE` opcode because `nonlocal` is outside language v1.

### 11.4 Arithmetic and comparison

Binary arithmetic and comparison operands are ordered `[left, right]`, with the right operand on top. Unless a row says otherwise, normal control falls through.

| Opcode | Instruction | Stack inputs -> outputs | Ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x20` | `ADD` | `[left, right] -> [result]` | `TypeError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x21` | `SUB` | `[left, right] -> [result]` | `TypeError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x22` | `MUL` | `[left, right] -> [result]` | `TypeError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x23` | `DIV` | `[left, right] -> [float]` | `TypeError`, `ZeroDivisionError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x24` | `FLOOR_DIV` | `[left, right] -> [int or float]` | `TypeError`, `ZeroDivisionError`, `OverflowError`, `ValueError`, `MemoryError`. | `ARITH` | No |
| `0x25` | `MOD` | `[left, right] -> [int or float]` | `TypeError`, `ZeroDivisionError`, `OverflowError`, `ValueError`, `MemoryError`. | `ARITH` | No |
| `0x26` | `POW` | `[left, right] -> [result]` | `TypeError`, `ValueError`, `ZeroDivisionError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x27` | `NEGATE` | `[value] -> [result]` | `TypeError`, `OverflowError`, `MemoryError`. | `ARITH` | No |
| `0x28` | `COMPARE_EQ` | `[left, right] -> [bool]` | `ValueError` for cyclic structural equality; `MemoryError` for bounded equality work. | `COMPARE` | No |
| `0x29` | `COMPARE_NE` | `[left, right] -> [bool]` | `ValueError` for cyclic structural equality; `MemoryError` for bounded equality work. | `COMPARE` | No |
| `0x2A` | `COMPARE_LT` | `[left, right] -> [bool]` | `TypeError` for unsupported ordering, `ValueError` for invalid values, `MemoryError` for bounded work. | `COMPARE` | No |
| `0x2B` | `COMPARE_LE` | `[left, right] -> [bool]` | `TypeError` for unsupported ordering, `ValueError` for invalid values, `MemoryError` for bounded work. | `COMPARE` | No |
| `0x2C` | `COMPARE_GT` | `[left, right] -> [bool]` | `TypeError` for unsupported ordering, `ValueError` for invalid values, `MemoryError` for bounded work. | `COMPARE` | No |
| `0x2D` | `COMPARE_GE` | `[left, right] -> [bool]` | `TypeError` for unsupported ordering, `ValueError` for invalid values, `MemoryError` for bounded work. | `COMPARE` | No |
| `0x2E` | `IS` | `[left, right] -> [bool]` | Identity comparison; no recursive collection equality or ordinary exception. | `COMPARE` | No |
| `0x2F` | `IS_NOT` | `[left, right] -> [bool]` | Negated identity comparison; no recursive collection equality or ordinary exception. | `COMPARE` | No |

Numeric behavior, including exact int/float equality, checked overflow, division-by-zero rules, NaN, and boolean distinction, is defined by the [value model](value-model.md). Ordering comparisons involving NaN return `False` as specified there; they do not implicitly raise `ValueError`. `COMPARE_EQ`/`NE` use value equality; `IS`/`IS_NOT` use identity and never invoke recursive collection equality.

### 11.5 Logic and jumps

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x30` | `NOT` | `[value] -> [bool]` | Applies language truthiness and always returns bool; no ordinary exception. | `LOW` | No |
| `0x31` | `JUMP_IF_FALSE i32 displacement` | `[condition] -> []` | Pops the condition. False jumps to the validated target; true falls through. No ordinary exception. | `LOW` | No |
| `0x32` | `JUMP_IF_TRUE i32 displacement` | `[condition] -> []` | Pops the condition. True jumps to the validated target; false falls through. No ordinary exception. | `LOW` | No |
| `0x33` | `JUMP i32 displacement` | `[] -> []` | Unconditional jump to the validated target; no ordinary exception. | `LOW` | No |

The conditional jumps pop their condition on both paths. To implement operand-returning `and` and `or`, a compiler can duplicate the left operand, use a conditional jump on the duplicate, and discard or retain the original according to the selected path. The verifier checks the resulting stack heights at every join.

### 11.6 Collections and slices

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x40` | `BUILD_LIST u16 count` | `[e1, ..., en] -> [list]` | Creates a new mutable list in element order; `MemoryError` for construction limits. | `COLLECTION` | No |
| `0x41` | `BUILD_DICT u16 count` | `[k1, v1, ..., kn, vn] -> [dict]` | Creates a new insertion-ordered dictionary from key/value pairs; `TypeError` for an invalid key or `MemoryError` for limits. | `COLLECTION` | No |
| `0x42` | `GET_ITEM` | `[container, key] -> [value]` | `TypeError`, `IndexError`, or `KeyError` according to the value model. | `COLLECTION` | No |
| `0x43` | `SET_ITEM` | `[container, key, value] -> []` | Replaces a list element or sets a dictionary key; `TypeError`, `IndexError`, `OverflowError`, or `MemoryError`. Dictionary insertion is structural; replacement is not. | `COLLECTION` | No |
| `0x44` | `APPEND_LIST` | `[list, value] -> []` | Appends structurally; `MemoryError` or `OverflowError`. | `COLLECTION` | No |
| `0x45` | `REMOVE_ITEM` | `[container, key] -> [old_value]` | Removes a list element or dictionary key structurally; `TypeError`, `IndexError`, `KeyError`, or `OverflowError`. | `COLLECTION` | No |
| `0x46` | `GET_SLICE` | `[container, slice] -> [result]` | Applies code-point string slicing or the planned list-slice contract; `TypeError`, `ValueError`, or `MemoryError`. | `COLLECTION` | No |
| `0x47` | `BUILD_SLICE` | `[start, stop, step] -> [slice]` | Builds a transient slice descriptor; `None` means an omitted bound/step. `TypeError`, `ValueError` for a zero step, or `MemoryError`. | `ALLOC` | No |

`BUILD_LIST` and `BUILD_DICT` evaluate their inputs from left to right. A zero count is valid. Dictionary duplicate keys retain the first insertion position and the last value, matching `DictValue` replacement behavior. List construction starts with modification counter zero; dictionary construction counts distinct key insertions, not replacements.

`SET_ITEM` does not add a list element; list growth uses `APPEND_LIST`, and removal uses `REMOVE_ITEM`. Structural changes increment the collection modification counter and invalidate live iterators on their next operation. Non-structural replacement does not increment the counter.

List and dictionary comprehensions require no new opcode or PBC section. The compiler lowers each comprehension to a synthetic function using the existing `MAKE_FUNCTION`/`CALL`, `GET_ITER`/`FOR_ITER`, `APPEND_LIST` (list results), and `SET_ITEM` (dictionary results) instructions. The outermost iterable is evaluated by the caller; subsequent clauses execute in the synthetic function. Consequently, comprehension result growth and iteration use the existing verifier stack analysis, VM resource accounting, and GC roots. `APPEND_LIST` has the verified stack effect `[list, value] -> []` and is implemented by the VM.

A slice descriptor is a planned transient runtime reference value, not a persistent constant or an arbitrary Java object. Its start, stop, and step must each be an `int` or `None`; any other type raises `TypeError`. `None` means omitted, and an omitted step defaults to 1. The current value model does not yet expose a slice `ValueKind`, so slice execution requires a later value-model and VM implementation. String slicing semantics are already defined by the value-model foundation; list slicing remains planned there.

### 11.6.1 Unpacking and recursive patterns

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x48` | `UNPACK_SEQUENCE u32 pattern` | `[rhs] -> [target or leaf values]` | For flat patterns, low 16 bits are the target count and high 16 bits are the starred index or `0xFFFF`. For nested patterns, high 16 bits are the reserved `0xFFFE` marker and low 16 bits are the pattern index. Nested extraction publishes all leaf values only after every nested extraction succeeds. Invalid operands are rejected by the verifier. | `ITER` | No |

The optional `0x0107` section has `element_count = 0` and the following payload:

```text
u32 version = 1
u32 pattern_count
repeat pattern_count times:
    u16 element_count             # nonzero
    u16 reserved = 0
    repeat element_count times:
        u8 kind                   # 0 = name, 1 = nested pattern
        u8 flags                  # bit 0 = starred name; all other bits zero
        u16 reserved = 0
        u32 name_index            # NO_INDEX for nested elements
        u32 pattern_index         # NO_INDEX for name elements
```

Name indexes refer to the mandatory name table. Nested indexes refer to entries in this table. The verifier rejects invalid references, multiple stars in one sequence, starred nested elements, cycles, multiple parents, excessive depth, and leaf counts exceeding the operand-stack or collection limits. A nested `UNPACK_SEQUENCE` consumes one RHS and produces exactly the referenced pattern's leaf count. The `0xFFFE` marker cannot collide with a valid flat starred index because flat target counts and starred indexes are bounded by the operand-stack limit.

Extraction is atomic with respect to assignment stores: nested arity/type failures prevent every resulting `STORE`. Iterator advancement charges the execution instruction budget. Starred captures grow a managed list and retain only the bounded post-star tail, so collection and logical-memory limits apply during consumption rather than after an unbounded temporary list is built.

### 11.7 Iteration

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x50` | `GET_ITER` | `[iterable] -> [iterator]` | Obtains the value-model iterator; an iterator argument returns itself. `TypeError` or `MemoryError`. | `ITER` | No |
| `0x51` | `ITER_NEXT` | `[iterator] -> [value]` | Produces the next value; exhaustion raises `StopIteration`. Also `RuntimeError` for fail-fast invalidation, `TypeError`, or `MemoryError`. | `ITER` | No |
| `0x52` | `FOR_ITER i32 displacement` | Success: `[iterator] -> [iterator, value]`; exhaustion: `[iterator] -> []` | On success, falls through with value on top. On `StopIteration`, pops the iterator and jumps to the validated loop-exit target. Other exceptions, including fail-fast `RuntimeError`, propagate. | `ITER` | No |

`FOR_ITER` consumes only `StopIteration` as normal loop termination. It does not convert structural-mutation failures, hard failures, or cancellation into an empty loop. The verifier models both successor stack heights: success adds one value, while exhaustion removes the iterator and reaches the jump target.

### 11.8 Functions

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x60` | `MAKE_FUNCTION u16 function_id` | `[] -> [closure]` | Creates a function/closure value for a valid non-module function and captures the current capture environment; `MemoryError`. | `ALLOC` | No |
| `0x61` | `CALL u16 argument_count` | `[callable, arg1, ..., argN] -> [result]` | Evaluates/binds the already-pushed callable and arguments in order; `TypeError`, `PermissionError`, `RecursionError`, `MemoryError`, or an exception from the callee. | `CALL` | Yes, when the callee yields |
| `0x62` | `RETURN` | `[value] -> []` | Returns from a non-module function and unwinds its frame. No direct ordinary exception; required finally cleanup may raise an ordinary exception or yield later. | `CALL` | No direct yield |

`CALL` arguments are pushed from left to right after the callable. The argument count is checked against the stack and central limit; dynamic callable arity is checked at runtime against the function metadata. A call frame preserves the operand stack, resolved bindings, capture environment, instruction position, and exception context. `RETURN` requires a value on the stack; bare and implicit returns are compiled as `LOAD_NONE` followed by `RETURN`.

### 11.9 Modules and attributes

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x80` | `IMPORT_MODULE u16 module_slot` | `[] -> [module_handle]` | Resolves a declared module dependency through the registry and capability layer; `ImportError`, `PermissionError`, or `MemoryError`. | `MODULE` | Yes, during an asynchronous module load |
| `0x81` | `LOAD_ATTR u32 name_index` | `[object] -> [attribute_handle]` | Resolves an attribute through the capability layer without exposing a host object; `TypeError`, `PermissionError`, `ImportError`, or `MemoryError`. | `MODULE` | No |

`IMPORT_MODULE` and `LOAD_ATTR` declare module/attribute requirements but do not grant capabilities. Capability checks are repeated at call time. A module handle or attribute handle is a runtime reference value scoped to its security domain and cannot be serialized as a Java object.

### 11.10 Exceptions

| Opcode | Instruction and operands | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x70` | `SETUP_EXCEPT u32 exception_record_index` | `[] -> []` | Enters the matching protected `EXCEPT` region; no direct ordinary exception. | `EXCEPTION` | No |
| `0x71` | `SETUP_FINALLY u32 exception_record_index` | `[] -> []` | Enters the matching protected `FINALLY` region; no direct ordinary exception. | `EXCEPTION` | No |
| `0x72` | `RAISE` | `[exception] -> []` | Raises an ordinary exception and unwinds according to the exception table; `TypeError` if the value is not an ordinary exception. Required cleanup may raise another ordinary exception or yield later. Hard/cancellation signals cannot be raised. | `EXCEPTION` | No direct yield |
| `0x73` | `END_FINALLY` | `[] -> []` | Completes the innermost finally context and resumes the pending action; a pending ordinary exception may continue to propagate, and resumed cleanup may raise an ordinary exception or yield later. | `EXCEPTION` | No direct yield |

Exception contexts and pending return/exception/loop state are frame metadata, not hidden operand-stack values. `RETURN`, `RAISE`, and `END_FINALLY` do not directly yield, but a required cleanup suite can contain `YIELD`; the scheduler preserves the pending action at that safe point.

### 11.11 Runtime scheduling and termination

| Opcode | Instruction | Stack inputs -> outputs | Control flow and ordinary exceptions | Cost | Yield? |
| --- | --- | --- | --- | --- | --- |
| `0x90` | `YIELD` | `[] -> []` | Advances to the next instruction and returns control to the scheduler; resumes at that instruction. Cancellation and hard budget signals are control outcomes. | `SCHEDULER` | Yes |
| `0x91` | `HALT` | `[] -> []` | Module function only; successful program termination with stack height zero. No ordinary exception. | `SCHEDULER` | No |

`YIELD` requires `FEATURE_YIELD`. It is a checkpoint safe point only when no device operation has an ambiguous in-flight side effect. `HALT` is the module function's successful terminal instruction; module top-level `RETURN` is invalid.

### 11.12 V2 async extension

PBC V2 adds the non-module function flag `IS_ASYNC = 0x2` and opcode `AWAIT = 0x93` with no operands. `AWAIT` has static stack inputs `[task]` and outputs `[result]`, so its net stack height is unchanged. It may appear in an async function or in the module root async context; it is invalid in a synchronous function. V1 decoding rejects `0x93`, and async flags require V2 language semantics. Async functions cannot contain `YIELD_VALUE`. The flags field uses the existing function-record codec; no new section or PBC format version was added. See [the async specification](async-specification.md) for suspension and runtime semantics.

## 12. Control flow, frames, and closures

### 12.1 Function entry, return, and termination

Every function starts with operand-stack height zero. A non-module function must have a verified path to `RETURN` with exactly one return value on the stack, or terminate through an uncaught `RAISE`; the return instruction consumes its value and exits the frame. A module function must have a verified path to `HALT` with stack height zero, or terminate through an uncaught `RAISE`. Reachable fall-off at the end of a function code range is invalid. Bare and implicit returns use `LOAD_NONE; RETURN`.

The canonical compiler eliminates unreachable instructions. The v1 verifier rejects unreachable instructions so every decoded instruction has a defined stack height and resource classification. All paths must end in a valid return, halt, or uncaught raise; no path may fall through the function boundary.

### 12.2 Control-flow graph and stack verification

The verifier constructs a per-function control-flow graph whose nodes are decoded instruction boundaries. It includes:

- ordinary fallthrough edges;
- both outcomes of `JUMP_IF_FALSE`, `JUMP_IF_TRUE`, and `FOR_ITER`;
- the target edge of `JUMP`;
- no normal fallthrough after `RETURN`, `RAISE`, or `HALT`;
- resume fallthrough after `YIELD`;
- normal protected-range exits, including the `FINALLY` edge from the range end to `handler_offset`;
- exceptional edges from instructions in protected ranges to their validated handlers and finally continuations, plus `END_FINALLY` edges to `cleanup_offset` or the saved pending action.

The verifier propagates abstract operand-stack heights from function entry height zero. It rejects stack underflow, inconsistent heights at joins, invalid `ROT` depths, and any computed maximum different from `max_stack`. `FOR_ITER` has different success and exhaustion heights as described above. Exception edges normalize the operand stack to the region's defined handler entry height; they do not preserve arbitrary intermediate operand values.

A direct jump must target an instruction boundary in the same function. A jump into an operand, a truncated operand, an invalid function reference, or a cross-function jump is rejected. The verifier does not infer safety from a compiler's claim that a target is valid.

### 12.3 Capture environments and late binding

A function invocation has ordinary frame slots for uncaptured locals and cell objects for its cell slots. Its **capture environment** contains only the cells and parent capture links needed by nested closures; it does not contain the complete local frame or uncaptured variables. The module capture environment has no local cells; module globals are accessed through global slots.

A closure value contains a PBC function ID and a reference to its defining capture environment. `MAKE_FUNCTION` captures the current environment rather than copying it. `LOAD_CELL` and `STORE_CELL` access cells belonging to the current invocation. `LOAD_FREE` follows the descriptor's parent depth to the declaring function's cell slot and reads that shared cell.

This provides late binding: if the declaring function later executes `STORE_CELL`, every closure reading the same cell observes the new value. A closure retains only the captured cells and required ancestor capture links after its defining function returns. It does not retain a complete enclosing environment or uncaptured locals. The managed heap includes these capture graphs in its VM roots and accounts for their reclamation under the [memory management](memory-management.md) contract.

The verifier checks function parent links, free-descriptor depth, declaring cell-slot ranges, and name consistency. The runtime checks that a capture chain and cell exist and that a cell is initialized; an invalid chain produces `RuntimeError`, and an uninitialized read produces `UnboundLocalError`. No resolver symbol ID is stored in a closure or PBC file.

### 12.4 Exception and import constraints

Exception regions must be properly nested or disjoint, with valid handler and cleanup boundaries and bounded nesting. Ordinary handlers cannot catch hard enforcement or cancellation signals. `finally` cleanup follows the [exception model](exception-model.md), including pending return/exception behavior and bounded cleanup resources.

Imports are restricted to module requirements that pass the device registry and capability profile. `LOAD_ATTR` cannot turn a module handle into a raw host object. A bytecode module reference never overrides default-deny capabilities, and capability revocation is checked again at call time.

## 13. Bytecode verifier contract

The implemented verifier is a separate admission stage that runs before compiler success and before every public VM execution. It must not trust compiler-generated metadata blindly. It produces deterministic diagnostics and rejects the complete decoded module before execution; it does not execute a partially verified prefix. Binary file loading remains a separate future stage.

### 13.1 Loading and structural verification

1. Validate the input file size, magic, format/language versions, fixed header, directory size, footer magic, and footer CRC using bounded reads.
2. Validate `header_size`, section count, directory entry size, every section offset/length, canonical ordering, non-overlap, final footer boundary, and section CRCs. Perform checked offset arithmetic before allocation.
3. Reject corrupt or truncated files with a controlled load diagnostic. Do not allocate an attacker-declared section, constant, string, function, or instruction array before its count and containing bounds are known to be valid.
4. Decode every standard section exactly, enforcing all central limits, reserved values, UTF-8 rules, record lengths, and dense indexes.
5. Decode every instruction and operand. Reject invalid or reserved opcodes, truncated operands, trailing bytes, invalid instruction counts, and code ranges that do not partition the stream on instruction boundaries.

### 13.2 Metadata and reference verification

The verifier checks, at minimum:

- constant, name, function, module, capability, and exception-record references are in range and have the required type;
- function parent links, code ranges, parameter counts, local/cell mappings, free depths and forwarding chains, global declarations, and built-in registry entries are consistent;
- local, cell, free, global, and built-in instruction indexes are valid for the current function and have the required access category;
- module names and versions match the active allow-list/registry and required capabilities are explicit;
- exception names belong to the closed language hierarchy and exception records reference the correct function and instruction boundaries.

Resolver scope IDs and symbol IDs are not accepted as persistent PBC identifiers. The compiler must translate resolver metadata into the PBC-local function, slot, and descriptor model defined above.

### 13.3 Control-flow and stack verification

The verifier rejects:

- stack underflow or inconsistent stack heights at any join;
- a computed stack maximum exceeding the limit or differing from `max_stack`;
- invalid jump targets, jumps into operand bytes, cross-function jumps, or invalid function references;
- invalid local, cell, free, global, or built-in indexes;
- unreachable instructions in the canonical v1 format;
- reachable fall-off at a function boundary, module `RETURN`, or non-module `HALT`;
- invalid `FOR_ITER` successor heights or exception-handler stack normalization.

It recomputes stack effects and control-flow reachability instead of accepting a compiler's stack declaration. Runtime stack and call-depth checks remain necessary even after successful verification.

### 13.4 Exception and resource verification

The verifier rejects:

- invalid exception kinds, names, ranges, handler/cleanup targets, partial overlaps, mismatched setup records, or excessive exception nesting;
- invalid feature/resource declarations, excessive instruction/table/stack/call/collection requirements, or function parent/free chains beyond their limits;
- forbidden module references, unknown mandatory sections, unknown feature bits, or any attempt to encode host-object, reflection, process-execution, or unrestricted I/O operations.

The verifier recomputes exception nesting, function resource flags, header feature flags, code ranges, and maximum stack requirements. Static verification establishes that a file is structurally safe to admit; it does not replace runtime enforcement.

### 13.5 Static versus runtime enforcement

| Stage | Responsibility |
| --- | --- |
| Static loading/verification | File integrity, versions, section/table bounds, opcode and operand validity, references, CFG/stack effects, jump and exception targets, metadata consistency, declared resource ceilings, and registry name checks. |
| Runtime enforcement | Actual instruction budget, operand/call stack depth, managed memory and collection limits, recursion, iterator invalidation, ordinary exceptions, cancellation, and device operation costs. |
| Capability layer | Module availability, API version, attribute access, and capability checks at import and call time. The device profile is authoritative and can be more restrictive than PBC. |

A verified file is not automatically authorized to run on every device. Bytecode never grants a capability, and a checksum never makes untrusted content trusted.

## 14. Persistence, integrity, and recovery

PBC files use the explicit binary format above, never Java native object serialization. The implemented `PbcCodec` writes canonical bytes and strictly decodes and verifies them. `ProgramRepository` stores those bytes through the bounded storage backend using temporary records, validation, generation replacement, and explicit recovery. The current file backend is synchronous and host-driven; asynchronous I/O remains deferred. NeoForge computer persistence uses the separate bounded in-memory/NBT `ComputerStorageBackend` described in the storage specification.

A loader selects a valid generation and reconciles incomplete temporary or backup records during explicit `recover()`. Corrupt, truncated, unsupported, or unverifiable bytecode is rejected with a controlled load diagnostic; it is never partially executed or silently repaired. A cache is not updated with an invalid generation. The [storage specification](storage-specification.md) governs atomic writes, quotas, recovery, and cache invalidation.

Cache invalidation includes source generation, PBC format/language/compiler versions, module/API versions, capability changes, and device identity or reset. CRC-32 is only accidental-corruption detection. A future signature or trusted-origin mechanism must be separately versioned and must not be represented as a checksum.

## 15. Conceptual examples

These examples are documentation-only conceptual assembly. They are not encoder output or implementation tests. Constant and name indexes are symbolic where convenient; offsets and stack effects follow the rules above.

### 15.1 Simple arithmetic and assignment

Source intent: `x = 2 + 3 * 4`. The module has declared global slot 0 for `x`; constants `#0 = 2`, `#1 = 3`, and `#2 = 4`.

| Offset | Instruction | Stack after instruction |
| ---: | --- | --- |
| 0 | `LOAD_CONST #0` | `[2]` |
| 5 | `LOAD_CONST #1` | `[2, 3]` |
| 10 | `LOAD_CONST #2` | `[2, 3, 4]` |
| 15 | `MUL` | `[2, 12]` |
| 16 | `ADD` | `[14]` |
| 17 | `STORE_GLOBAL 0` | `[]` |
| 20 | `HALT` | `[]` |

The module code range is `[0, 21)`, with seven instructions and `max_stack = 3`. `STORE_GLOBAL` consumes the result, and `HALT` is reached with stack height zero. No exception or module feature is required.

### 15.2 Conditional control flow

Source intent: `if 1 > 0: x = 2 else: x = 3`. Constants are `#0 = 0`, `#1 = 1`, `#2 = 2`, and `#3 = 3`; global slot 0 is declared `x`.

| Offset | Instruction | Stack after instruction / control |
| ---: | --- | --- |
| 0 | `LOAD_CONST #1` | `[1]` |
| 5 | `LOAD_CONST #0` | `[1, 0]` |
| 10 | `COMPARE_GT` | `[true]` |
| 11 | `JUMP_IF_FALSE +13` | `[]`; false target is offset 29, true falls through to 16 |
| 16 | `LOAD_CONST #2` | `[2]` |
| 21 | `STORE_GLOBAL 0` | `[]` |
| 24 | `JUMP +8` | `[]`; next offset 29 plus 8 targets offset 37 |
| 29 | `LOAD_CONST #3` | `[3]` |
| 34 | `STORE_GLOBAL 0` | `[]` |
| 37 | `HALT` | `[]` |

At offset 11 the next instruction is offset 16, so `16 + 13 = 29`. At offset 24 the next instruction is offset 29, so `29 + 8 = 37`. Both targets are instruction boundaries in the module range `[0, 38)`. The maximum stack depth is 2, and both conditional paths have stack height zero after the conditional jump.

### 15.3 Nested function and closure capture

Source intent:

```text
def outer():
    x = 1
    def inner():
        return x
    return inner
```

Function IDs are module 0, `outer` 1, and `inner` 2. Constant `#0` is integer 1. The module has declared global slot 0 for `outer`. `outer` has local slot 0 for `x` (cell-backed) and local slot 1 for `inner` (uncaptured). Cell slot 0 maps to local slot 0. `inner` has one free descriptor: name `x`, depth 1, declaring cell slot 0.

| Function | Offset | Instruction | Stack after instruction |
| --- | ---: | --- | --- |
| module | 0 | `MAKE_FUNCTION 1` | `[outer closure]` |
| module | 3 | `STORE_GLOBAL 0` | `[]` |
| module | 6 | `HALT` | `[]` |
| `outer` | 7 | `LOAD_CONST #0` | `[1]` |
| `outer` | 12 | `STORE_CELL 0` | `[]` |
| `outer` | 15 | `MAKE_FUNCTION 2` | `[inner closure]` |
| `outer` | 18 | `STORE_LOCAL 1` | `[]` |
| `outer` | 21 | `LOAD_LOCAL 1` | `[inner closure]` |
| `outer` | 24 | `RETURN` | `[]` |
| `inner` | 25 | `LOAD_FREE 0` | `[x]` |
| `inner` | 28 | `RETURN` | `[]` |

The function code ranges are module `[0, 7)`, `outer` `[7, 25)`, and `inner` `[25, 29)`, so the ranges are contiguous and cover the 29-byte stream. Each function has `max_stack = 1`; the module and both nested functions carry the closure feature because function creation or capture metadata is present. The outer and inner recursion declarations may be any value from 1 through 64; the module declaration is zero.

`MAKE_FUNCTION 2` captures the outer invocation's capture environment. `LOAD_FREE 0` follows depth 1 to outer cell slot 0, which maps to `x`. A later `STORE_CELL 0` in `outer` would therefore be visible to `inner` through late binding. The uncaptured local `inner` is not copied into the closure, and the closure does not retain the complete outer frame; it retains only the required captured cell and capture chain.

## 16. Implemented compiler, verifier, and VM, and deferred implementation decisions

The JDK-only `dev.powerup.compiler.Compiler` API accepts an immutable AST through `compile(Program)` or `compile(Program, CompilerOptions)`. It returns an immutable `CompilationResult` with either a decoded `PbcModule` or deterministic compiler diagnostics. The compiler runs the existing validator and name resolver, builds canonical constant/name/function tables, emits structured instructions with labels, removes unreachable instructions, relocates relative jumps, computes exact stack requirements, and calls the verifier before returning success. It emits PBC-local dense function and slot IDs, not resolver scope or symbol IDs. The compiler returns the decoded module model; `PbcCodec` separately performs canonical serialization and deserialization, including magic, footer, section CRC bytes, and optional-section payloads. Source-map generation remains a separate compiler conformance task.

The compiler supports the current AST subset: assignments, expression statements, literals, names, unary minus and `not`, arithmetic, comparisons, short-circuit `and`/`or`, if/elif/else, while, for, break, continue, pass, function definitions, calls, returns, attribute access, nested functions, capture metadata, `try`/`except`/`else`/`finally`, and expression `raise`. Integer literals accept the lexer's decimal and base-prefixed forms after underscore removal and must fit signed 64 bits. Floating-point literals use decimal Binary64 parsing, including IEEE infinity results. String constants decode quoted source text with `\\`, quote, `n`, `r`, `t`, `b`, `f`, `v`, `a`, `xHH`, `uHHHH`, and `UHHHHHHHH` escapes; invalid or unsupported escapes produce `INVALID_LITERAL`. Unary plus produces `UNSUPPORTED_AST` because PBC v1.0 has no unary-plus opcode and no faithful substitute preserves type and signed-zero behavior. Collection literals, subscription, imports, `global`, `nonlocal`, bare `raise`, and advanced exception features remain unsupported by the current parser/AST. The compiler emits verified exception records and does not execute code or allocate runtime closure cells.

The JDK-only `dev.powerup.runtime.vm.VirtualMachine` executes verified in-memory modules through `execute` and `executeFunction`, and creates resumable sessions through `createSession`. It uses an iterative instruction loop and explicit VM call frames, shared capture cells with filtered closure environments, the existing runtime values and iterators, and the `int`, `iter`, `len`, `next`, `range`, `print`, and closed guest-exception constructor built-ins. Every public execution entry point verifies once before execution. The VM enforces instruction, call-depth, operand-stack, logical-memory, collection, exception-nesting, and argument limits. One instruction costs one budget unit. `LOAD_ATTR` is denied without a capability adapter. Collection, import, and other unavailable opcodes produce explicit unsupported results rather than no-ops. `SETUP_EXCEPT`, `SETUP_FINALLY`, `RAISE`, and `END_FINALLY` implement ordinary guest exception dispatch and pending `finally` actions. In a scheduler-controlled session, `YIELD` returns a `YIELDED` slice and resumes at the next instruction while preserving pending exception, return, and cleanup state; legacy synchronous execution reports `SCHEDULER_UNAVAILABLE`. Verified V2 async modules additionally execute `AWAIT` through the cooperative guest task runtime, with bounded task state and the same frame/exception preservation guarantees.

The JDK-only `dev.powerup.runtime.scheduler.Scheduler` registers verified sessions as independent tasks and advances them with deterministic round-robin quanta and bounded cycles. It supports logical deadlines, admission/work limits, host-requested non-ordinary cancellation with required `finally` cleanup, immutable task snapshots, GC between cycles, and versioned checkpoint/restore of ready or waiting tasks. Each task has an isolated VM context and managed heap. Source-level `yield`, event/device waits, and NeoForge integration remain unimplemented.

The JDK-only `dev.powerup.runtime.pbc` package implements the decoded-module verifier. Its public entry points are `PbcVerifier.verify(PbcModule)` and `PbcVerifier.verify(PbcModule, PbcVerificationProfile)`. `PbcVerificationResult` exposes an immutable, deterministically ordered list of `PbcDiagnostic` values with stable `PBC_*` codes, function IDs, and bytecode offsets. `PbcModule`, `PbcLimits`, and `PbcVerificationProfile` provide the immutable input model and verification policy.

The implemented stages are metadata and section-size validation, bounded instruction decoding, reference and jump checks, per-function control-flow construction with a bounded exceptional-CFG fixpoint, iterative stack data-flow analysis, exception-region and handler-stack checks, closure capture/forwarding checks, feature recomputation, and static resource/profile checks. The verifier recomputes `max_stack` and rejects unreachable instructions; it does not trust compiler declarations.

The verifier accepts an already-decoded in-memory `PbcModule`. The separate `PbcCodec` reads and writes PBC files, validates magic/footer/section CRC bytes, and invokes the verifier before returning a module for execution. Neither component executes instructions. Runtime instruction budgets, memory budgets, scheduling, device capability enforcement, and NeoForge adapters are not implemented by the verifier.

The following remain implementation work, not hidden parts of the v1 format:

- Source-map generation and additional compiler conformance vectors for constructs beyond the current AST subset;
- Additional PBC codec conformance vectors and source-map generation;
- runtime slice descriptor integration and list slicing;
- advanced exception features (bare `raise`, custom classes, exception groups, and source-level `yield`), module adapters, and event/device waits;
- cryptographic signatures or trusted-origin metadata, if required by a future threat model;
- device-specific lower resource profiles and their configuration registry.

No deferred item changes the requirement that untrusted PBC be bounded, verified, and capability-checked before execution.

## 17. Related contracts

- [Value model](value-model.md) — runtime values, equality, identity, collections, strings, ranges, and iterators.
- [Name resolution](name-resolution.md) — compile-time scopes, binding categories, and capture metadata.
- [Execution semantics](execution-semantics.md) — calls, frames, returns, control flow, and cooperative execution.
- [Async runtime](async-specification.md) — guest tasks, scheduling, cancellation, resources, and the V2 async extension.
- [Exception model](exception-model.md) — ordinary exceptions, unwinding, `finally`, and hard failures.
- [Memory management](memory-management.md) — logical accounting, managed heap ownership, roots, and bounded mark-and-sweep collection.
- [Storage specification](storage-specification.md) — persistent artifacts, atomic writes, quotas, and recovery.
- [Device API contract](device-api-contract.md) — module registry, capabilities, and adapters.
- [Security model](security-model.md) — sandbox and trust boundaries.
