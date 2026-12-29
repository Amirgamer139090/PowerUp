# Ultimate Computer System — Stage 6: Peripheral & Connectivity

## Scope

Stage 6 adds a reusable peripheral and connectivity domain under
`dev.powerup.hardware.peripheral`. It reuses the Stage 1 `HardwareModel`,
`HardwareComponentInstance`, `HardwareModelRegistry`, and codecs; the Stage 2 protocol negotiation;
the Stage 3/4 manufacturing and engineering foundations; and the Stage 5 desktop identity, assembly,
and server runtime. It does not create a second hardware registry, instance identity system,
compatibility engine, manufacturing system, VM, or language runtime.

A peripheral model is an immutable technical definition. A peripheral instance is one manufactured
`HardwareComponentInstance` with its own UUID, custom name, optional owner, manufacturing provenance,
and condition. Connections refer to those instance and host-port identities; they never clone a
component or turn it into a model.

**Stage 7 and Stage 8 have not started.** Laptop/server/microcontroller platforms, hardware-backed
Power Up! runtime enforcement, a graphical computer interface, guest input delivery, rendering,
audio playback, printing/capture drivers, network packet routing, full radio simulation, and
Blueprint visual programming are outside this stage.

## Typed peripheral taxonomy

`PeripheralPerformance` implements the existing `HardwarePerformanceSpec` through a sealed-compatible
bridge and carries a `PeripheralSpecification`. The legacy `HardwarePeripheralPerformance` and
version-1 model codec representation remain unchanged. `HardwareModelCodec` explicitly dispatches the
new `PERIPHERAL_TYPED` kind; it does not reinterpret old records.

The initial categories are:

| Category | Typed specification |
| --- | --- |
| Display | `DisplaySpecification`: native/supported `DisplayMode` values, technology, input protocols, optional audio output. |
| Keyboard | `KeyboardSpecification`: layout, capabilities, optional polling rate. |
| Mouse | `MouseSpecification`: sensor class, bounded DPI range, buttons, optional polling rate. |
| Headset, headphones, microphone, speakers | `AudioSpecification`: category, direction, channels, sample rates, formats, microphone capability. |
| Webcam | `WebcamSpecification`: native mode, frame rates, formats, optional audio capability. |
| Printer | `PrinterSpecification`: print modes, optional horizontal/vertical DPI, color capability. |
| External storage, game controller, USB hub, network adapter, other | `GenericPeripheralSpecification`: capabilities, optional capacity/port count, wireless protocols. |

Collections are bounded and defensively copied. Dimensions, rates, channel counts, DPI ranges, and
other numeric values are validated at construction. Missing technical metadata remains unknown; it is
not replaced with zero, unlimited bandwidth, or assumed support.

## Identity and ports

`PeripheralEndpoint` identifies a peripheral instance and a typed port ID. `HostEndpoint` identifies a
desktop, an installed component instance, and a host port ID. `PeripheralPorts` derives peripheral
ports from the existing model interface list. `DesktopHostPorts` derives host ports only from
interfaces explicitly declared by installed desktop components; it does not invent motherboard USB,
display, audio, Ethernet, or wireless capabilities.

`HostCapabilities` is transient host metadata for display modes, webcam capture modes/formats, and
audio sample rates/formats. A host with no such metadata produces an unknown result rather than a
compatible result. The deterministic fixture platform supplies explicit capabilities for tests; a
production host can provide them through the same typed API when its installed hardware declares them.

## Connections and operational states

`PeripheralConnection` stores a stable connection ID, a peripheral endpoint, a host endpoint, and a
`PeripheralConnectionKind` (`WIRED` or `WIRELESS`). `PeripheralConnectionState` is an immutable bounded
collection of registered peripheral instances and connections. It rejects duplicate instance IDs,
connection IDs, peripheral endpoints, and multiple exclusive connections for one peripheral instance.

`PeripheralConnectionService` provides:

- registration, unregistration, endpoint enumeration, and host-port inspection;
- pairwise evaluation and immutable connect, disconnect, and atomic replacement;
- duplicate endpoint, host-capacity, exclusive-port, ownership, and whole-topology checks;
- wired versus wireless validation and deterministic operational status; and
- exact-decimal power-demand aggregation and PSU capacity checks.

A failed operation throws `PeripheralException` and leaves the original state unchanged. Unknown
metadata can be represented as an insufficient-information connection, but unresolved identities,
unresolved models/ports, genuine incompatibilities, unavailable host capabilities, insufficient
power, and non-operational devices are not committed.

The status model distinguishes `DISCONNECTED`, `CONNECTED`, `COMPATIBLE`,
`COMPATIBLE_WITH_LIMITATIONS`, `CONNECTED_WITH_LIMITATIONS`, `INSUFFICIENT_INFORMATION`,
`INCOMPATIBLE`, `HOST_CAPABILITY_UNAVAILABLE`, `POWER_UNAVAILABLE`, and `OPERATIONALLY_BLOCKED`.
`PeripheralConnectionEvaluation` also retains the Stage 2-style compatibility status, stable
human/machine diagnostics, negotiated protocol mode, negotiated bandwidth, and power values.

## Compatibility rules

The service delegates protocol generation negotiation to `HardwareProtocolCompatibility` and adds
peripheral-specific checks for:

- physical connector and interface type, including the distinction between USB-A and USB-C;
- protocol mismatch versus reduced-generation negotiation and negotiated bandwidth;
- input/output/bidirectional direction, requiring complementary display/audio roles when neither
  endpoint is bidirectional;
- required data, video, audio, and network capabilities, with unknown capability metadata kept
  distinct from a proven missing capability;
- display resolution/refresh rate and webcam capture resolution/frame rate/format;
- audio sample-rate and format intersection;
- lane requirements, power demand, power availability, and explicitly declared power connectors;
- duplicate host endpoints, port capacity/exclusivity, and aggregate desktop plus peripheral power.

A physically similar connector never implies protocol compatibility. A reduced-generation link is
reported as limited, not as a full-speed link. Missing bandwidth, capability, display, capture, audio,
or power metadata produces `INSUFFICIENT_INFORMATION` instead of silently becoming compatible.

## Persistence and recovery

`PeripheralConnectionCodec` provides version-1 binary and canonical Base64 records with CRC
protection, strict UTF-8, bounded record/count/string sizes, explicit enum and identifier validation,
duplicate rejection, deterministic ordering, and trailing-data rejection. Nested peripheral instances
use the existing `HardwareComponentInstanceCodec`; model references are resolved through the existing
`HardwareModelRegistry` after reload. Unknown or obsolete references remain diagnostically unresolved
instead of being silently deleted or converted into empty valid state.

The format uses no Java native serialization, reflection-based construction, arbitrary class
loading, executable content, or live world/player/inventory/station references. Corrupt records are
rejected. Current bounds include 128 registered peripherals, 256 connections, 65,536 bytes per record,
and 87,500 Base64 characters.

## NeoForge server integration

`PeripheralSavedData` stores the bounded state through the normal server `SavedData` lifecycle.
`PeripheralServerRuntime` keeps per-server state in a weak server map, reuses
`ManufacturingServerRuntime.modelRegistry(server)`, and exposes server-side register, connect,
replace, disconnect, status, host-port, and inspection methods. `DesktopServerRuntime` registers the
Stage 6 fixture platform/models in the same desktop runtime rather than creating another desktop
store.

The minimal held-item path reads the existing `powerup:hardware_component` item and
`powerup:hardware_component_instance` data component. Player overloads derive the server and owner
from `ServerPlayer`; ownership, compatibility, endpoint, and resource decisions are made on the
server. There is no new item identity or parallel peripheral inventory. No GUI or workstation block
is included.

## Deterministic fixtures

`PeripheralFixtureModels` registers illustrative built-in models through the existing registry and
provides a separate Stage 6 host motherboard/platform variant. It covers every peripheral category,
USB-A/USB-C, HDMI/DisplayPort, analog audio, Ethernet, Bluetooth, compatible and incompatible
connectors/protocols, reduced USB generation, display resolution/refresh limits, webcam capture
metadata, audio sample-rate limits, wireless/wired distinctions, unknown protocol metadata, and
insufficient power. The Stage 5 motherboard and its `data-2` NVMe fixture connection are unchanged.

## Validation and extension points

The focused `PeripheralConnectivityTest` suite covers typed model/instance round trips, every
category, real desktop host derivation, connection and replacement atomicity, protocol/connector/
direction/capability/power/display/audio/webcam behavior, persistence corruption and unresolved
reloads, ownership, independent stores, bounds, and deterministic results. The complete available
JDK-only regression suite is run separately from NeoForge adapter compilation and the full Gradle
build; infrastructure failures are reported separately from implementation failures.

Future stages can add laptop/server/microcontroller host types, peripheral input/rendering drivers,
and hardware-backed runtime enforcement without changing the model/instance identity or connection
persistence architecture. Those implementations are explicitly deferred.
