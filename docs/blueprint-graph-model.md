# Blueprint graph model

> **Status (M17–M20):** the immutable graph model and structural validator (M17), node registry (M18), graph-to-AST compiler (M19), and bounded editor/persistence layer (M20) are implemented. The core model remains in the JDK-only `dev.powerup.blueprint` package. Blueprint is a visual source representation for the existing Power Up! language, not a second language or runtime. The core model has no PBC change, VM change, or Minecraft/NeoForge dependency; the M20 editor and `BPG1` format are documented separately.

## 1. Purpose and pipeline

A Blueprint graph describes nodes, typed pins, and explicit connections for a future visual frontend. Node positions and metadata are editor information only; they never determine execution order or program meaning. Structural validation checks that a graph is well formed, not that its node types have executable semantics.

The intended future pipeline is:

```text
BlueprintGraph
    -> BlueprintGraphValidator (implemented in M17)
    -> BlueprintRegistryGraphValidator and Node Registry (implemented in M18)
    -> Graph-to-AST compiler (implemented in M19)
    -> existing immutable AST
    -> existing AST-to-PBC compiler
    -> PBC v1.0
    -> existing VM and scheduler
```

There is no Blueprint runtime. A graph is compiled into the existing AST and then follows the same compiler, verifier, VM, scheduler, storage, and capability contracts as text-authored programs.

## 2. Domain model

All model types are immutable records or enums. Collections and metadata maps are defensively copied, sorted deterministically, and exposed as unmodifiable views. Scalar values are retained so invalid user-authored input can be reported by the validator instead of causing constructor exceptions during graph validation.

- `BlueprintGraph` — graph identifier, graph version, extensible string metadata, nodes, and connections.
- `BlueprintNode` — stable node identifier, node type identifier, node type version, position metadata, node metadata, and pins.
- `BlueprintPin` — stable pin identifier, direction, data type identifier, and connection cardinality.
- `BlueprintConnection` — stable connection identifier and explicit source/destination node and pin identifiers.
- `BlueprintIdentifier` — stable identifier value with syntax and configurable length validation through `isValid(...)` and the graph validator.
- `BlueprintVersion` — major/minor version value used for graph and node-type versions.
- `BlueprintPosition` — finite-or-invalid double coordinates retained as metadata for later validation.
- `BlueprintMetadata` — sorted, unmodifiable string-to-string metadata entries.

Entity identifiers use an ASCII syntax of an initial letter or digit followed by letters, digits, `.`, `_`, or `-`. The default entity identifier limit is 64 bytes. Type identifiers additionally support namespaced forms such as `powerup:math/add`; their limits are configurable independently. Pin identifiers are unique within each node identity, and connection references always include both node and pin identifiers so repeated definition pins on different node instances remain unambiguous.

## 3. Pins, directions, types, and cardinality

`BlueprintPinDirection` is `INPUT` or `OUTPUT`. A connection must start at an `OUTPUT` pin and end at an `INPUT` pin. Data types are exact, case-sensitive identifiers in M17; no implicit conversions or type hierarchy are assumed.

`BlueprintPinCardinality` applies to incoming connections for an input pin and outgoing connections for an output pin:

| Value | Minimum | Maximum | Intended use |
| --- | ---: | ---: | --- |
| `ZERO_OR_ONE` | 0 | 1 | Optional single input |
| `ONE` | 1 | 1 | Required single input or output |
| `MANY` | 0 | unbounded by the enum | Fan-out or fan-in |
| `NONE` | 0 | 0 | Pin must remain unconnected |

The validator counts only resolvable, correctly owned, correctly directed endpoints when checking cardinality. Malformed connections still receive their own reference, ownership, direction, and type diagnostics.

## 4. Structural validation

`BlueprintGraphValidator.validate(graph)` uses `BlueprintValidationLimits.defaults()`. `validate(graph, limits)` and `validateGraphs(graphs, limits)` accept custom limits. `validateGraphs` also checks graph-count and duplicate graph identifier rules. Results contain an immutable, deterministically ordered list of `BlueprintDiagnostic` values with stable `BLUEPRINT_*` codes and context strings.

Validation covers:

- invalid or empty graph, node, pin, connection, reference, node-type, and data-type identifiers;
- invalid graph or node-type versions, directions, and cardinality values;
- duplicate graph, node, pin, and connection identifiers;
- missing node and pin references and pin/node ownership mismatches;
- invalid source/destination directions and exact data-type mismatches;
- input/output cardinality violations and duplicate connection edges;
- invalid metadata entries, non-finite positions, and coordinates outside configured bounds;
- graph, node, total-pin, per-node-pin, connection, metadata-entry, metadata-key/value, identifier, type, and position resource limits.

When a graph exceeds a count limit, the validator reports `BLUEPRINT_LIMIT_EXCEEDED` and stops further structural checks for that graph so validation remains bounded. Exact-limit graphs are accepted when all other rules pass. Invalid scalar values are diagnostics; invalid validator configuration itself is a programmatic error.

The public M17 validator remains strict about exact connection types and generic cardinality. The M18 registry-aware layer uses a separate structural path that defers those two checks to definition-aware semantic validation; see [the node registry contract](blueprint-node-registry.md).

Diagnostic codes are centralized in `BlueprintDiagnosticCodes`, including `BLUEPRINT_INVALID_GRAPH_IDENTIFIER`, `BLUEPRINT_DUPLICATE_NODE_IDENTIFIER`, `BLUEPRINT_MISSING_PIN_REFERENCE`, `BLUEPRINT_PIN_OWNERSHIP_MISMATCH`, `BLUEPRINT_INVALID_CONNECTION_DIRECTION`, `BLUEPRINT_INCOMPATIBLE_DATA_TYPES`, `BLUEPRINT_CARDINALITY_VIOLATION`, `BLUEPRINT_DUPLICATE_CONNECTION`, and `BLUEPRINT_LIMIT_EXCEEDED`.

### Cycle policy

Cycles are **not** blanket-rejected. A graph may contain loops, including execution-flow loops, provided its connections are otherwise structurally valid. Cycle semantics, termination rules, and any compiler-specific acyclicity requirements belong to later semantic validation and Graph-to-AST compilation stages.

## 5. Serialization decision

M17 intentionally does not add serialization. The model is an editable in-memory source representation, and a persistent format is not required for the graph model or validator to be coherent. If a later milestone needs persistence, it must define a separate versioned, bounded Blueprint format with its own compatibility and integrity rules. It must not modify PBC v1.0 or reuse Java object serialization.

## 6. Future milestones and deferred work

For planning, the remaining Blueprint work is deferred as follows:

- **M18:** Node Registry and Pin Type System (implemented in M18; see [the node registry contract](blueprint-node-registry.md)).
- **M19:** Graph-to-AST compilation, executable semantic validation, and execution-flow semantics are implemented; see [the compiler contract](blueprint-compiler.md). Graph persistence remains deferred.
- **M20:** the separate `dev.powerup.blueprint.editor` package implements immutable editing and bounded `BPG1` persistence; the NeoForge client/integration packages implement the screen and payloads. The core graph model still contains no widgets, rendering, packets, or interaction code. See [the editor contract](blueprint-editor.md).

These milestones will reuse the existing AST, compiler, PBC verifier, VM, scheduler, and device capability layers rather than introducing another runtime.

## 7. Tests

`BlueprintGraphModelTest` covers valid construction, defensive copies, immutable collections, deterministic ordering, and stable identifier/version/position values. `BlueprintGraphValidatorTest` covers valid graphs and cycles, missing references, ownership mismatches, direction/type incompatibilities, cardinality, duplicate identifiers and edges, invalid values, resource limits and boundaries, duplicate graph IDs, and deterministic immutable diagnostics. M18 adds `BlueprintNodeRegistryTest` and `BlueprintRegistryGraphValidatorTest` for definitions, registration, compatibility, and registry-aware validation. M19 adds `BlueprintCompilerTest` and `BlueprintCompilerValidationTest` for graph-to-AST lowering, diagnostics, limits, source mappings, determinism, and end-to-end PBC verification. All tests are JDK-only JUnit tests and do not launch Minecraft.
