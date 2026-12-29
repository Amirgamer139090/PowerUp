# Wireless and hybrid networking

> **Status (M33):** implemented at the JDK-only runtime contract, the NeoForge platform boundary, and the live server level. Wireless communication extends the existing M27 wired networking into one unified `powerup.network` system: both transports share device addressing, message encoding, queues, delivery results, and error handling. No second networking runtime is introduced. Wireless behavior is verified by unit tests and by the server integration test (`POWERUP_ROBOT_IT`) on a real NeoForge server with real computers and robots, including a compiled robot program that transmits wirelessly. The complete in-game player workflow still requires manual verification.

## 1. Unified transport architecture

The networking core (`dev.powerup.runtime.network`) now models transport explicitly:

- `Transport` — `WIRED` (`wired:` prefix, cable-topology scopes) or `WIRELESS` (`wireless:` prefix, channel/dimension/range links).
- `NetworkAddress` — unified addressing for both transports. `NetworkAddress.of(id)` keeps the M27 wired semantics; `NetworkAddress.of(Transport.WIRELESS, id)` creates a wireless address. Parsing accepts both prefixes, so existing wired address strings remain valid.
- `NetworkPayload`, `NetworkPacket`, and `NetworkSendResult` — shared message, packet, and result contracts for both transports. The payload protocol ceiling remains the shared 1 KiB `NetworkPayload` limit for wired and wireless alike.

`powerup.network.send(address, message)` routes by address prefix: `wired:` addresses use the existing `WiredNetworkManager` cable topology; `wireless:` addresses use the `WirelessNetworkManager`. A device with both transports (a computer) can therefore talk to wired cable networks and to wireless devices with the same application-level call. `receive()` and `pending()` drain and count both transports a device is attached to; wired-only behavior is unchanged when no wireless peer exists.

## 2. Wireless hardware

| Module | Tier | Capability | Range | Queued messages | Transmission energy |
| --- | --- | --- | ---: | ---: | --- |
| `basic_wireless_module` | 1 | `network` | 32 blocks | 16 | 1 FE + 1 FE per 512 payload bytes |
| `advanced_wireless_module` | 2 | `network` | 128 blocks | 64 | 2 FE + 1 FE per 256 payload bytes |

Wireless modules are `TOOL`-category robot modules installed at the assembly station (requiring the `advanced_chassis` tool slots), appear in the creative tab, and persist through hardware snapshots, pickup, and redeployment. A robot's wireless tier is the highest tier of its installed wireless modules; without one, all wireless operations report unavailable. Computers include a built-in tier-1 wireless transceiver gated on their existing `network` capability. Programmable machines are recipe devices and do not carry radios in this milestone.

## 3. Discovery, range, and signal model

Devices register bounded endpoints (identity, dimension, position, tier, channel, availability) when their block entity loads and unregister on unload, destruction, or pickup. Registration implies a loaded chunk; no query ever force-loads chunks, and stale connections cannot outlive the device. Re-registration after relocation (robot movement, chunk reload) updates the endpoint position.

A wireless link requires:

- Same dimension (cross-dimension communication is not supported).
- Same channel identifier.
- Both endpoints registered and available (operational, powered).
- Chebyshev distance within the **minimum** of both tiers' ranges.

Signal quality is a bounded deterministic value in `1..100`: `100 - floor(distance * 99 / linkRange)`, so co-located devices report 100 and the range edge reports 1. Unlinkable peers report 0. **Only distance and hardware tier affect signal quality** — this milestone implements no obstruction ray tracing, interference randomness, or channel contention, so results are fully deterministic and testable.

Discovery (`powerup.network.wirelessScan()`) returns at most 32 peers sorted by distance, each with its wireless address, distance, and signal. The registry is bounded at 256 devices.

## 4. Delivery semantics and energy

- A successful send validates everything first, charges energy, then **delivers immediately** into the destination inbox (`SENT`). There is no store-and-forward queue for unavailable destinations: an unavailable, out-of-range, wrong-channel, or wrong-dimension destination is rejected with a meaningful result (`DEVICE_NETWORK_ENDPOINT`, `DEVICE_NETWORK_DISCONNECTED`, `DEVICE_NETWORK_CHANNEL`, `DEVICE_NETWORK_DIMENSION`) instead of pretending delivery succeeded.
- Delivery is **not guaranteed** across chunk unload, destruction, or pickup: removing an endpoint clears its inbox, and re-registration starts empty. Messages expire after the shared packet TTL (100 ticks) and are purged on server ticks.
- Inboxes are bounded per tier (16/64 messages, minimum of both tiers); a full inbox rejects with `DEVICE_NETWORK_QUOTA`.
- **Energy is charged only on the sender, only after all validation passes**, and only when the message is accepted. The charge is all-or-nothing: insufficient energy rejects with `DEVICE_INSUFFICIENT_ENERGY` without charging or delivering. Receiving is free (documented policy; no per-message receive cost).

## 5. Channels and access control

Each wireless device has a channel identifier (default `"default"`, max 32 characters, no control characters). Channel matching is required for discovery and delivery. `powerup.network.channel()` reads and `powerup.network.setChannel(channel)` configures the device channel; robot and computer channels persist in block-entity NBT and survive restart and chunk reload. Invalid configurations are rejected without changing state.

Access control reuses the existing capability architecture: both endpoints need the `network` capability (wireless hardware for robots, the computer transceiver for computers) and an available operational state. Ownership-based access restrictions are not part of the M27 networking model and remain out of scope, consistent with wired networking.

## 6. Guest API

Existing M27 operations are preserved: `address()`, `scan()`, `send(address, message)`, `receive()`, `pending()`, `connected()` keep their wired semantics. New wireless operations:

| Operation | Result |
| --- | --- |
| `powerup.network.wirelessAvailable()` | Boolean: wireless link available on this device. |
| `powerup.network.wirelessAddress()` | String: own `wireless:` address, or empty. |
| `powerup.network.wirelessScan()` | List of dictionaries: `address`, `nodeId`, `distance`, `signal`. |
| `powerup.network.signal(address)` | Integer signal quality `0..100` to a wireless address. |
| `powerup.network.channel()` | String: current channel. |
| `powerup.network.setChannel(channel)` | Boolean: configuration applied. |

`send()` accepts both `wired:` and `wireless:` addresses and routes by transport. `receive()` returns the next message dictionary from either transport (wired first), or `None`. `pending()` counts both transports. Because the guest language has no dictionary subscription, scalar operations (`signal`, `pending`, `wirelessAvailable`, `channel`) are the program-consumable readings; structured results remain available to Blueprint nodes and host tooling.

Robots expose only the wireless transport: `address()` returns empty, `scan()` returns an empty list, `connected()` is false, and `send()` rejects `wired:` addresses with `DEVICE_NETWORK_DISCONNECTED`.

## 7. Blueprint nodes

Ten network nodes lower through the existing device-call pipeline: `powerup:device/network/wirelessAvailable`, `wirelessAddress`, `wirelessScan`, `signal`, `send`, `receive`, `pending`, `connected`, `channel`, and `setChannel`. Text and Blueprint programs use the same underlying networking implementation.

## 8. Example programs

### Wireless computer-to-robot command

```python
def main():
    if powerup.network.wirelessAvailable():
        powerup.network.send("wireless:robot-123", "RETURN_TO_BASE")
    return 0
```

### Wireless sensor-monitoring robot

```python
def main():
    if powerup.sensor.energyLow():
        powerup.network.send("wireless:computer-1", "LOW_ENERGY")
        return 2
    if powerup.network.pending() > 0:
        powerup.robot.turnLeft()
    return 0
```

The robot reports low battery to a computer and turns when a command message is pending, using only scalar readings the language can consume.

### Hybrid wired-to-wireless relay

```python
def main():
    wired = powerup.network.address()
    if wired != "":
        powerup.network.send(wired, "WIRED_OK")
    if powerup.network.wirelessAvailable():
        powerup.network.send("wireless:robot-123", "HYBRID_OK")
    return 0
```

A computer with both transports uses one `send` call shape for cable-network and wireless destinations.
