# Wired computer networking

> **Status (M27):** implemented as a server-authoritative wired-network contract and tested with deterministic JDK tests and real `ComputerRuntime`/VM integration. It uses the existing device API, capability checks, scheduler, VM, values, hardware profiles, and computer identity persistence. It does not add another VM, interpreter, compiler, scheduler, or capability system. No live Minecraft server or in-game cable test has been performed in this environment. M33 extends this document into one unified transport system: see [wireless and hybrid networking](wireless-networking.md) for the wireless transport, unified `powerup.network` routing, and hybrid wired-to-wireless communication.

## 1. Architecture and trust boundaries

The JDK-only `dev.powerup.runtime.network` package contains the transport model:

- `WiredNetworkManager` owns bounded per-world/dimension topology, node registration, connected components, outbound queues, inboxes, sequence numbers, and TTL processing.
- `NetworkScope` separates a server world and dimension. A node or address in one scope is never resolved in another scope.
- `NetworkPos` is a bounded integer block position used only by the host topology adapter. It is not exposed to guest programs.
- `NetworkAddress`, `NetworkPacket`, `NetworkPayload`, `NetworkNodeInfo`, and `NetworkSendResult` are explicit bounded values; there is no arbitrary object serialization.
- `ComputerNetworkService` is the computer-facing diagnostic facade. `ComputerDeviceAdapter` connects it to the existing `NetworkDeviceAdapter` contract.

The NeoForge layer registers `powerup:network_cable` through `NetworkBlocks`. `NetworkCableBlock` and `NetworkCableBlockEntity` register cable positions on load/placement and unregister them on removal or chunk unload. `ComputerServerRuntime` owns one manager per server and updates only already-registered computers and cables. It does not scan the world every tick and does not route from client input.

The existing execution path remains:

```text
guest powerup.network call
    -> DeviceVmBridge
    -> DeviceExecutionContext (capability and quota checks)
    -> DeviceOperationDispatcher
    -> ComputerDeviceAdapter / NetworkDeviceAdapter
    -> WiredNetworkManager
    -> bounded outbound queue -> bounded destination inbox
    -> existing guest receive value model
```

No socket, URL, DNS, HTTP, host filesystem, reflection, process, or arbitrary Java host API is used.

## 2. Topology and connectivity

A computer is a network port only when its hardware profile exposes `Capability.NETWORK`. A cable connects to:

- another adjacent network cable; or
- an adjacent network-capable computer port.

Computer-to-computer connections without a cable are not created. Connections are derived from registered positions, not from client-supplied connection lists. Topology is recomputed only when a node, cable, or availability state changes. Discovery and routing use the cached bounded components.

`connected()` is true when the node is available and its component contains at least one other available network node. A dangling cable, a single isolated computer, a partitioned component, or an unloaded node is not reported as connected. `scan()` excludes the calling node and returns at most 32 other reachable nodes in stable device-ID order.

Cable removal, computer removal, chunk unload, power loss, and shutdown invalidate affected routes. Queued packets that can no longer be routed are discarded rather than delivered after a partition or to an unloaded node. Reconnecting does not resurrect old packets.

## 3. Identity and addresses

Computer identity remains the existing persisted `DeviceId` (`computer-<UUID>`), stored in `PowerUpDeviceId` NBT. Coordinates are not identity. Duplicate identities or position conflicts within a scope are rejected.

The public local address is:

```text
wired:<device-id>
```

For example, `wired:computer-1234`. The address is stable across cable removal and reconnection while the computer identity remains loaded. It is meaningful only inside its `NetworkScope`; the same textual address in another world or dimension denotes a different isolated network namespace. `address()` returns an empty string when the node is not currently available.

## 4. Packet and payload contract

A wired packet contains:

- scope, source node ID, and destination node ID;
- source and destination wired addresses;
- a message type (`message`) and an explicit payload type/value;
- a scope-wide sequence number and equal correlation ID;
- send tick and TTL.

The default TTL is **100 server ticks**, with a maximum of **6,000 ticks**. Expiration is evaluated at the deterministic deadline; expired packets are removed without delivery. Sequence numbers are scoped to the manager's world/dimension state and are not persistent transient queue state.

Supported payload types are only:

| Guest value | Wire type | Size |
| --- | --- | --- |
| string | `text` | strict UTF-8 bytes, at most 1,024 |
| integer | `int` | 8 bytes |
| boolean | `bool` | 1 byte |

Lists, dictionaries, host references, arbitrary Java objects, and other guest values are rejected. Text must be valid UTF-8, including rejection of malformed surrogate input. The source and destination hardware `maxPayloadBytes` limits also apply.

Each node has a bounded outbound queue and each destination has a bounded inbox. The global per-queue maximum is **32 messages**, further reduced by the source/destination hardware `maxMessages` values. A full destination inbox leaves the packet in the bounded outbound queue, providing backpressure. A full outbound queue rejects the send with `DEVICE_NETWORK_QUOTA`. Delivery is deterministic by sequence order among currently deliverable packets. Transient queues are not persisted.

Other bounds are 64 scopes, 64 nodes per scope, 256 cables per scope, and 32 scan results. Topology work is bounded by those registration limits.

## 5. Public Power Up! API

All operations require `Capability.NETWORK` and use the existing nonblocking device-operation model.

| Operation | Result |
| --- | --- |
| `powerup.network.address()` | Current wired address string, or `""` when unavailable. |
| `powerup.network.connected()` | Boolean component availability as defined above. |
| `powerup.network.scan()` | List of dictionaries with `address` and `nodeId`, excluding the caller, at most 32 entries. |
| `powerup.network.send(address, message)` | Sequence integer for an accepted sent or queued packet. |
| `powerup.network.receive()` | `None` when empty, otherwise a message dictionary. |
| `powerup.network.pending()` | Number of currently queued receive messages. |

A received dictionary contains `source`, `sourceId`, `destination`, `payload`, `type`, `messageType`, `sequence`, `correlation`, `sentAt`, and `ttl`. `source` and `destination` are wired addresses; `sourceId` is the stable device identity. The payload retains its explicit text, integer, or boolean type.

Send failures use structured device errors, including `DEVICE_NETWORK_TARGET` for an unknown/invalid destination, `DEVICE_NETWORK_DISCONNECTED` for a partition, `DEVICE_NETWORK_ENDPOINT` for an unavailable node, `DEVICE_NETWORK_PAYLOAD` for an invalid or excessive payload, and `DEVICE_NETWORK_QUOTA` for backpressure exhaustion. Permission failures remain `DEVICE_PERMISSION_DENIED` or the legacy endpoint-denied form and are non-catchable security failures.

The original same-registry test-adapter `send(targetDeviceId, payload)`/`receive()` behavior remains available for legacy adapters. Computer adapters explicitly select wired address routing; the legacy target checks are not removed or weakened.

## 6. Shell diagnostics

The existing server-side shell supports:

```text
net status
net address
net scan
net pending
net help
```

Examples of output are `connected=true`, `address=wired:computer-...`, `node=<id> address=wired:<id>`, and `pending=<n>`. Output retains the existing 32-line and 512-character bounds. There is deliberately no `net send` command: sending remains a capability-checked guest operation, not a shell bypass.

## 7. Capability, persistence, and lifecycle

- Default computer hardware exposes `network` in addition to its existing capabilities. Custom hardware profiles without it remain default-deny.
- The hardware profile and current device metadata are authoritative. OS manifests cannot add a capability or grant network access.
- Only network-capable, available nodes are registered as routable endpoints. Source and destination identity, current scope, availability, and component membership are checked on every send.
- Stable computer IDs persist through the existing block-entity NBT. Cable positions and transient queues are reconstructed or discarded on lifecycle events; no packet queue is written to NBT.
- Computer unload/removal and cable unload/removal unregister their topology entries. Server shutdown clears the per-server manager.
- Existing `.pys`, `.pbc`, Blueprint, OS, shell, and VM execution paths are unchanged apart from the canonical network operation additions.

## 8. In-game test procedure

These are contract-level instructions; they have not been executed in a live Minecraft server in this environment.

1. Place two powered `powerup:computer` blocks with a continuous line of `powerup:network_cable` blocks between adjacent computer faces. Energy cables are separate and are not used.
2. Open the server-side shell on the first computer and run:

   ```text
   net status
   net address
   net scan
   ```

   Confirm `connected=true`, record the first address, and confirm the second computer appears in `net scan`.
3. On the second computer run `net address` and record its address. Replace `<address-b>` below with that exact value.
4. On the first computer, create `/programs/net_send.pys` in the source editor:

   ```python
   def main():
       return powerup.network.send("<address-b>", "hello")
   ```

   Compile and run it with the existing source-editor controls. On the second computer, create `/programs/net_receive.pys`:

   ```python
   def main():
       return powerup.network.receive()
   ```

   Compile and run it after the send. At the API contract level, the returned dictionary contains `payload="hello"`; dictionary rendering in the live terminal is not claimed as verified. `net pending` on the second computer changes from `1` to `0` after receipt. Integer and boolean payloads use the same API with `42` and `True`/`False` literals.
5. Remove one cable and run `net status`/`net scan` on both computers. They must become disconnected and no longer discover one another. Replace the cable and confirm reconnection without expecting old queued messages to return.

The existing M26 asynchronous boot contract also applies: immediately after OS installation, `os launch` can return `OS_NOT_READY`; after the normal boot ticks and `os status` reports `READY`, `os launch` uses the existing VM. This behavior is covered by a regression test and is not silently bypassed by networking.

## 9. Verification and limitations

Deterministic tests cover topology, discovery, two-computer and multi-component routing, partition/reconnect, chunk-style availability changes, typed messages, ordering, correlation, TTL, queue backpressure, payload limits, invalid destinations, capability denial, world/dimension isolation, duplicate identities, restart identity, real-VM bidirectional execution, shell diagnostics, and legacy compatibility.

Still requiring live Minecraft verification: block placement/removal and chunk-unload events, actual NeoForge registration/resources, terminal shell packet delivery, GUI presentation, world reload, power transitions, and real two-player/two-computer message exchange. The implementation does not claim Internet or wireless networking and does not persist transient packets.
