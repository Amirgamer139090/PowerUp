# Blueprint node registry and pin types

> **Status (M18–M21/M29):** immutable node/pin definitions, a deterministic concurrent node registry, explicit pin compatibility rules, a built-in declarative catalog (including device operation and M29 machine flow nodes), registry-aware graph validation, and the M19 graph-to-AST compiler are implemented in the JDK-only `dev.powerup.blueprint` package. Device operation nodes lower to `powerup.*` attribute-access calls that execute through the secure VM device bridge. No UI, serialization format, PBC change, or Minecraft/NeoForge dependency is included in the Blueprint package itself.

## 1. Architecture and pipeline

The intended pipeline is:

```text
Node Type Definitions -> Node Registry -> Graph Validation -> Graph-to-AST Compiler (M19)
```

M17's `BlueprintGraphValidator` remains the default structural validator. M18 adds `BlueprintRegistryGraphValidator`, a separate registry-aware layer that delegates structural checks and then validates node definitions, versions, instance pins, required inputs, cardinality, and connection compatibility. Blueprint remains a visual frontend for the existing language; the registry describes node types and never executes them.

## 2. Node type definitions

`BlueprintNodeTypeDefinition` is an immutable record containing:

- a stable, namespaced `BlueprintTypeIdentifier`, such as `powerup:math/add`;
- a `BlueprintVersion`;
- human-readable display name and description;
- `BlueprintNodeCategory` and explicit `BlueprintNodeBehavior` classification;
- immutable input and output `BlueprintPinDefinition` lists;
- a bounded configuration schema and extensibility metadata.

The configuration schema is a bounded equivalent represented by `BlueprintMetadata`: entries map configuration field names to data type identifiers. Node metadata is also a bounded string map. Definitions keep input/output declaration order for positional device calls and sort the combined pin catalog deterministically, reject duplicate pin definition IDs, and do not contain executable code or host object references. Node types are not a closed enum; categories and behavior classifications are small extensible enums, while type identifiers are open strings.

## 3. Pin definitions versus graph-instance pins

`BlueprintPinDefinition` describes a pin in a node type. `BlueprintPin` remains the graph-instance value from M17. A graph instance must match its registered definition for pin identity, direction, data type, and expected cardinality.

Pin definitions contain:

- stable pin identifier within the node definition;
- display name;
- `BlueprintPinDirection` (`INPUT` or `OUTPUT`);
- data type identifier;
- `BlueprintPinDefinitionCardinality` (`SINGLE` or `MULTIPLE`);
- required/optional status;
- an optional bounded textual default value;
- `BlueprintPinKind` (`DATA` or `EXECUTION_FLOW`).

Pin identifiers are scoped by node identity in graph validation: `(node ID, pin ID)`. This permits two instances of the same node type to reuse definition pin IDs while M17's explicit node+pin connection references remain unambiguous. Duplicate pins within the same node identity are still rejected.

Required and optional status has two parts:

1. A required definition pin must be present in the graph instance; an optional definition pin may be omitted.
2. A required **input** must have a compatible incoming connection unless it has a default value. Defaults are permitted only for single, non-flow data inputs. A required multiple input needs at least one compatible connection.

The instance cardinality expected by the registry layer is derived deterministically:

| Definition | Expected graph-instance cardinality |
| --- | --- |
| Required single input without default | `ONE` |
| Optional single input, or single input with default | `ZERO_OR_ONE` |
| Multiple input | `MANY` |
| Single output | `ZERO_OR_ONE` |
| Multiple output | `MANY` |

Required output pins are required to be present, but are not required to have outgoing connections. Defaults are definition metadata for a future compiler; they are not runtime values or host objects.

## 4. Data pins and execution-flow pins

`BlueprintPinKind` distinguishes ordinary data from execution flow. Execution-flow pins use the reserved type identifier `powerup:execution`; data pins cannot use that identifier, and flow pins cannot use another data type. Data and flow pins cannot be connected to each other. Execution-flow types cannot participate in data conversion rules.

## 5. Type compatibility

`BlueprintPinTypeSystem` is immutable and exact by default:

- identical data type identifiers are `EXACT`;
- an explicitly registered non-lossy conversion is `CONVERSION`;
- unregistered or lossy conversions are `INCOMPATIBLE`;
- data/flow mismatches are `EXECUTION_FLOW_MISMATCH`.

`withConversion(...)` returns a new type system; it does not mutate the original. Conversion rules are direct only—there are no implicit or transitive conversions, arbitrary Java casts, reflection, or host objects. Lossy conversion rules and conversions involving the execution-flow type are rejected. The initial built-in type system registers no conversions.

## 6. Registry lifecycle and duplicate policy

`BlueprintNodeRegistry` uses a `ConcurrentHashMap` for atomic registration and lookups. It keeps one definition per type identifier:

- registering an existing type identifier is rejected, including an attempt to register a different version under the same identifier;
- `lookup(typeId)` returns the registered definition;
- `lookup(typeId, version)` and `isVersionSupported(...)` require an exact version match;
- `snapshot()` and `snapshotMap()` return immutable, deterministically ordered snapshots;
- registration and lookup do not execute definition code, load plugins, or use reflection.

Definitions remain registered for the registry's lifetime. A future versioned replacement policy can be added explicitly without changing graph-instance semantics.

## 7. Built-in node catalog

`BlueprintBuiltinNodes` provides 26 declarative definitions, all version 1.0:

| Type identifier | Purpose |
| --- | --- |
| `powerup:control/entry` | Entry / Start flow output |
| `powerup:control/end` | End flow input |
| `powerup:constant/integer` | Integer constant output |
| `powerup:constant/boolean` | Boolean constant output |
| `powerup:constant/string` | String constant output |
| `powerup:math/add` | Integer addition definition |
| `powerup:math/subtract` | Integer subtraction definition |
| `powerup:math/multiply` | Integer multiplication definition |
| `powerup:math/divide` | Integer division definition |
| `powerup:logic/compare` | Integer comparison to boolean |
| `powerup:control/branch` | Boolean-controlled flow branch |
| `powerup:control/sequence` | Sequential flow definition |
| `powerup:device/system/info` | Get computer system information (returns dict) |
| `powerup:device/time/logicalTime` | Get scheduler logical time (returns int) |
| `powerup:device/energy/state` | Get energy state (returns list) |
| `powerup:device/energy/extract` | Extract energy (int input, returns int) |
| `powerup:device/energy/insert` | Insert energy (int input, returns int) |
| `powerup:device/machine/identity` | Read targeted machine identity/status (returns dict) |
| `powerup:device/machine/inputs` | Read targeted machine inputs (returns dict) |
| `powerup:device/machine/outputs` | Read targeted machine outputs (returns dict) |
| `powerup:device/machine/energy` | Read targeted machine energy (returns list) |
| `powerup:device/machine/state` | Read targeted machine state (returns string) |
| `powerup:device/machine/progress` | Read targeted machine progress (returns int) |
| `powerup:device/machine/start` | Execution-flow targeted machine start |
| `powerup:device/machine/stop` | Execution-flow targeted machine stop/refund |
| `powerup:device/machine/configure` | Execution-flow targeted machine configuration |

Device operation nodes carry `module` and `function` metadata that the graph-to-AST compiler lowers to the corresponding `powerup.*` attribute-access call (for example, `powerup.energy.state()`). M29 machine start/stop/configure nodes additionally carry execution-flow pins and lower to executable expression statements rather than unused pure outputs. These definitions are declarative; the registry never executes them. M19 lowers the supported built-ins into the existing AST as documented in [the compiler contract](blueprint-compiler.md). Built-in data outputs use `MULTIPLE` cardinality for fan-out, and Branch/Sequence/End flow inputs use `MULTIPLE` so structural validation can represent joins and cycles for the compiler's stricter semantic diagnostics. Custom definitions retain their declared cardinality rules.

## 8. Registry-aware graph validation

Use:

```java
BlueprintValidationResult result = BlueprintRegistryGraphValidator.validate(graph, registry);
BlueprintValidationResult converted = BlueprintRegistryGraphValidator.validate(graph, registry, typeSystem);
```

The registry-aware layer delegates M17 structural checks with registry-only deferral of exact connection-type and generic cardinality checks, then performs semantic checks. The public M17 `BlueprintGraphValidator` remains strict and its existing tests/contracts remain intact. Semantic diagnostics include:

- `BLUEPRINT_UNKNOWN_NODE_TYPE`
- `BLUEPRINT_UNSUPPORTED_NODE_TYPE_VERSION`
- `BLUEPRINT_MISSING_DEFINITION_PIN`
- `BLUEPRINT_UNKNOWN_INSTANCE_PIN`
- `BLUEPRINT_INSTANCE_PIN_DIRECTION_MISMATCH`
- `BLUEPRINT_INSTANCE_PIN_TYPE_MISMATCH`
- `BLUEPRINT_INSTANCE_PIN_CARDINALITY_MISMATCH`
- `BLUEPRINT_REQUIRED_INPUT_MISSING`
- `BLUEPRINT_INCOMPATIBLE_PIN_KINDS`
- existing incompatible-type and cardinality codes

Unknown node types and unsupported versions produce diagnostics rather than exceptions. Structural and semantic results are immutable and deterministic.

## 9. Security boundaries and deferred work

The registry and validator are JDK-only and do not permit arbitrary Java execution, reflection-based discovery, host object references, UI/rendering, network access, or runtime execution. The registry itself introduces no serialization; M20's separate editor package defines the bounded `BPG1` graph format.

- **M19:** Graph-to-AST compilation and executable semantic checks are implemented; see [the compiler contract](blueprint-compiler.md). Graph persistence remains deferred.
- **M20:** the visual editor consumes this registry for palette definitions and registry-aware validation. Minecraft-specific screen/payload code remains in the NeoForge integration layer; the registry does not execute nodes or add a runtime.

The existing AST, compiler, PBC verifier, VM, scheduler, and device capability layers remain the execution path; this registry does not become a second runtime.

## 10. Tests

`BlueprintNodeRegistryTest` covers definition immutability, namespaced identifiers, pin kinds, exact/conversion compatibility, lossy rejection, registry registration/lookup, duplicate policy, deterministic immutable snapshots, concurrent access, and the built-in catalog. `BlueprintRegistryGraphValidatorTest` covers valid built-in data/flow graphs, unknown types, version mismatches, instance-pin mismatches, required inputs, definition cardinality, explicit conversions, flow/data separation, M17 strictness, and deterministic immutable results. M19 compiler tests cover registry-aware compilation and its diagnostics. All tests are JDK-only JUnit tests.
