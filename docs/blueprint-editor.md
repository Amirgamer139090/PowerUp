# Blueprint visual editor

> **Status (M20):** the JDK-only editor state, bounded `BPG1` graph codec/repository/service, NeoForge payloads, server-authoritative computer sessions, and a Vanilla client screen are implemented and compile against Minecraft Java Edition 1.21.11 / NeoForge 21.11.48. Focused JUnit tests cover editing, persistence, compilation, and payload contracts. No Minecraft client/server launch, GameTest, or in-game UI verification has been performed in this environment.

## 1. Architecture and authoritative pipeline

The editor is a visual frontend for the existing Power Up! language, not a second language or runtime:

```text
Vanilla Blueprint screen
    -> immutable BlueprintEditor snapshots
    -> bounded BlueprintEditorRequestPayload
    -> server session/ownership/revision validation
    -> BlueprintGraphRepository and registry validation
    -> BlueprintCompiler (M19)
    -> existing Ast.Program
    -> existing Compiler
    -> PBC module and PbcVerifier
    -> stopped computer program installation
```

`dev.powerup.blueprint.editor` is JDK-only and contains no Minecraft or NeoForge imports. `dev.powerup.integration.neoforge` owns payloads, sessions, computer integration, and server requests. `dev.powerup.integration.neoforge.client` owns the payload handler, screen controller, canvas view/renderer/input controller, and panel renderer. Rendering and input code only read editor snapshots or request editor operations; it does not mutate authoritative server state. No editor code adds a VM, PBC opcode, guest-language construct, or execution engine.

The main core types are:

- `BlueprintEditor` — immutable graph snapshots, editing operations, selection, viewport, pending connections, validation, and bounded undo/redo history.
- `BlueprintEditorState`, `BlueprintViewport`, `BlueprintPinRef` — immutable client/editor state values with deterministic selection ordering.
- `BlueprintEditorLayout`, `BlueprintCanvasTransform`, and `BlueprintEditorSyncPolicy` — responsive screen geometry, cursor-anchored transforms, and explicit stale/dirty snapshot decisions.
- `BlueprintEditorOperationResult` and `BlueprintEditorDiagnosticCodes` — structured operation results and stable diagnostic codes.
- `BlueprintGraphCodec` — deterministic, bounded `BPG1` encoding and strict/editing decode paths.
- `BlueprintGraphRepository` — generation-checked storage records under `data/blueprint/<graphId>`.
- `BlueprintEditorService` — open, draft save, reset, reload, and explicit compile coordination, including existing compiler/PBC verification.

## 2. Screen and editing operations

Sneak-right-click a loaded `powerup:computer` to open its editor. Normal right-click retains the M16 start/stop behavior. The screen contains:

1. **Toolbar:** program name, Save, Compile, Undo, Redo, Reload, Fit, Grid, and Reset, plus status, dirty state, and server revision.
2. **Node library:** search, expandable/collapsible categories for every registered category (including `DEVICE`), paging, descriptions, and click-to-add nodes.
3. **Canvas:** transformed grid, viewport culling, node cards, pin labels/directions, connection wires, multi-selection, atomic group dragging, panning, cursor-anchored zoom, Fit/Reset view, connection previews, and a context menu.
4. **Inspector:** selected node type, description, configuration or constant value, pin information, Apply, Delete, and Disconnect. Multi-selection remains available without replacing it with a single-node inspector.
5. **Diagnostics:** local validation and server-returned structured diagnostics, with click navigation to a referenced node when its context identifies one.

Editing produces new immutable `BlueprintGraph` values. Node movement changes position metadata only. A group drag is committed as one `moveNodes` operation and therefore one undo/redo entry. New node, pin, and connection IDs are deterministic within the editor session; duplicate IDs are rejected. Deleting a node removes its attached connections. Pin direction, data type, execution-flow kind, and cardinality are checked before a connection is published. Connections support both click-click and drag wiring with valid/invalid preview colors. Undo/redo restores exact graph snapshots and is bounded to 64 entries by default. Selection and viewport changes do not create graph-history entries. Read-only sessions retain selection, search, pan, zoom, Fit, and Reload, but all graph-mutation inputs are guarded.

A draft may be saved with `BLUEPRINT_REQUIRED_INPUT_MISSING` diagnostics. All structural, registry, type, direction, ownership, and cardinality errors are still rejected. **Compile** is strict: incomplete or unsupported graphs do not produce or install a program.

## 3. Computer ownership and network trust

The first player to open a computer becomes its persistent editor owner. The owner UUID is stored in block-entity NBT (`PowerUpEditorOwner`); malformed ownership data fails closed. Other players may open and reload the graph read-only, but Save, Compile, Reset, and all other mutation requests are rejected with `EDITOR_UNAUTHORIZED`.

The custom payloads are `blueprint_editor_request` (client to server) and `blueprint_editor_sync` (server to client). They are not a container menu and do not trust client-provided PBC or runtime objects.

For every request the server checks:

- the sending player has an active editor session;
- the session player UUID, device ID, block position, and loaded computer agree;
- the player is within six blocks of the computer;
- the requested action is supported and the player is the owner for mutations;
- the expected storage generation matches the session, except for an explicit Reload, which is the recovery operation;
- graph bytes, strings, diagnostics, node/connection counts, and codec work are within their limits.

Graph identity is derived on the server from the stable computer device ID using `BlueprintEditorIds`; the client cannot choose another computer's graph or program identity. Sessions are removed on close, logout, computer unload/removal, and server shutdown. No session retains a block entity or world object.

The default network graph payload limit is **16,000 bytes**. Sync diagnostics are limited to 16 entries, with bounded code/message/context strings. These limits also keep custom payloads below the vanilla custom-payload transport budget. Larger graphs are rejected rather than chunked or trusted.

## 4. Persistence format and recovery

`BPG1` is a separate versioned graph format. It is not PBC v1.0 and does not modify the PBC codec. Encoding is deterministic and sorts graph nodes and connections by stable ID. The format includes bounded UTF-8 strings, metadata, positions, pin data, explicit counts, header/payload/footer CRC-32 checks, and post-decode structural/registry validation. Strict decode is used for compilation; the editing decode path permits only missing-required-input draft diagnostics.

Graph records use the existing `StorageBackend` `data` namespace at `data/blueprint/<graphId>`. `ComputerStorageBackend` supplies generation checks, quotas, per-record CRCs, and bounded `PCDS` serialization into computer block-entity NBT. A successful graph save marks the block entity dirty. Loading validates the graph again; corrupt, unsupported, oversized, unknown-type, or malformed records produce structured diagnostics instead of being executed.

Storage generations, not local undo revisions, are the optimistic-concurrency tokens. A stale save returns `BLUEPRINT_EDITOR_STALE_REVISION`; Reload obtains the current server snapshot. Reset also requires the current generation. On the client, older successful sync payloads are ignored. If a newer server graph differs from a dirty local draft, the draft and its revision are preserved and `SERVER_GRAPH_DIFFERS` is shown; only an explicit Reload replaces that draft. An identical server graph marks the local draft saved without discarding its contents.

## 5. Compilation and execution behavior

Save stores a validated graph or draft but does not install or start a program. Compile asks the server to run the M19 compiler, existing AST compiler, and `PbcVerifier`, then stores the graph and installs the verified module as a stopped computer program. Installation uses the existing `ComputerRuntime.installProgram` path, which suspends any previous execution and leaves the computer stopped. Module-level Blueprint programs use the explicit `<module>` host entrypoint; named `main` programs retain their existing entrypoint. Saving or compiling never auto-starts a program. The M23 terminal can select and run the resulting saved module through the same VM path.

The client may display local validation diagnostics, but it cannot supply authoritative PBC, capability grants, device references, or execution state. The server independently compiles and verifies every Compile request.

## 6. Security and resource boundaries

- No Minecraft/NeoForge types enter `dev.powerup.blueprint` or `dev.powerup.blueprint.editor`.
- No reflection, dynamic class loading, arbitrary Java execution, host filesystem access, sockets, or real guest network transport is used.
- Graph and packet inputs are untrusted and bounded; CRC checks detect corruption but are not authentication.
- Server ownership, session, distance, revision, registry, capability, storage, and compiler checks remain authoritative.
- Editor requests perform bounded in-memory storage/compiler work on the server thread. They do not start background threads or executors and do not perform asynchronous disk I/O on the Minecraft tick.
- The runtime's scheduler, energy, checkpoint, and device-capability contracts are unchanged.

## 7. Tests and verification

Focused tests include:

- `BlueprintEditorTest` — editing, connections, configuration, immutable selections, undo/redo, dirty state, invalid operations, deterministic codec round trips, corruption, and unknown types.
- `BlueprintEditorServiceTest` — file-backed persistence, generations, stale updates, corrupt records, draft save/compile separation, and real PBC verification.
- `BlueprintEditorProtocolTest` — real `FriendlyByteBuf` request/sync round trips, payload bounds, and stable computer-derived identifiers.
- `BlueprintCanvasTransformTest` and `BlueprintCanvasInputTest` — screen/world transforms, cursor zoom, read-only selection, click-click wiring, and atomic multi-node drag/undo through the real editor model.
- `BlueprintEditorSyncPolicyTest` — stale snapshot rejection, clean replacement, identical-graph saves, and dirty-draft conflict preservation.

The full repository suite and Gradle gates are run separately. These tests do not launch Minecraft or exercise a real mouse/render pipeline. Headless input tests verify controller decisions, not actual screen rendering. Actual screen rendering, packet delivery between a client and server, chunk reload behavior, and in-game computer interaction remain unverified until a real NeoForge client/server test is performed.

## 8. Deferred work and limitations

- No full terminal, visual operating system, browser-based editor, or custom node execution semantics.
- No guest import syntax, guest device attribute binding, real network transport, robots, machines, sensors, or additional real device adapters.
- No asynchronous storage worker, disk swapping, or unbounded background execution.
- No owner transfer/UI or general player ACL beyond the persistent single-owner/read-only model.
- No graph chunking; graphs above the bounded payload limit are rejected.
- No claim of in-game UI or GameTest verification is made without an actual NeoForge launch.
