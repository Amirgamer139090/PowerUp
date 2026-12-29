# Device Platforms

Stage 7 extends the existing Power Up! hardware architecture to laptops, rack servers, microcontrollers, and embedded devices. It does not introduce a second hardware registry, compatibility engine, manufacturing system, peripheral connection system, or runtime.

## Platform model and identity

The canonical definitions remain `DesktopPlatformDefinition` values in `DesktopPlatformCatalog`. Stage 7 adds optional typed `DevicePlatformMetadata` to those definitions:

- `PlatformFamily`: `LAPTOP`, `SERVER`, `MICROCONTROLLER`, or `EMBEDDED` (ordinary desktops remain `DESKTOP`).
- `IntegratedComponentDefinition`: a model key, slot, position, role, and required flag.
- `PlatformPortDefinition`: a slot and position, a typed `HardwarePortProfile`, scope, capacity, exclusivity, and an optional device pin.
- `DevicePinDefinition`: typed GPIO/UART/I2C/SPI/CAN/ADC/PWM identity, direction, voltage, protocols, capabilities, and exclusivity.
- `PlatformPowerSpec` and `PlatformThermalSpec`: optional input limits, battery/charging data, PSU counts, heat limits, and cooling capacity.

A platform definition is immutable. A `DesktopComputer` remains the canonical mutable platform instance, with its own UUID, optional owner, component assignments, connections, assembly state, and readiness state. Integrated components receive deterministic, independent `HardwareComponentInstance` UUIDs derived from the computer ID, platform key, slot, position, and model key. They are not model objects and are not shared between computers.

Replaceable slots use the existing desktop installation API. Integrated slots and integrated laptop display/input devices cannot be replaced or removed through the normal service operations. A failed installation, removal, replacement, or connection leaves the previous immutable computer unchanged.

## Validation and diagnostics

`DevicePlatformService` and `DevicePlatformValidator` reuse `DesktopAssemblyValidator` and the Stage 2 compatibility engine. They add platform-specific checks for:

- Integrated component presence, identity, role, and fixed-slot restrictions.
- Laptop battery capacity, voltage, charging limit, and power connection.
- Aggregate platform input power and PSU count.
- Platform heat load and cooling capacity.
- External port scope, capacity, and endpoint conflicts.
- Pin type, protocol, direction, voltage, and capability compatibility.
- Firmware/platform metadata and unresolved model or platform references.

The existing statuses are preserved: compatible, compatible with limitations, incomplete, insufficient information, incompatible, and operationally blocked. Missing metadata produces an insufficient-information diagnostic; it is not silently treated as proof of compatibility or incompatibility. Diagnostics have stable codes and deterministic ordering. Important Stage 7 codes include `INTEGRATED_COMPONENT_MISMATCH`, `BATTERY_CAPACITY_MISMATCH`, `BATTERY_VOLTAGE_MISMATCH`, `BATTERY_CHARGING_INCOMPATIBLE`, `INSUFFICIENT_POWER_CAPACITY`, `THERMAL_OVERLOAD`, `PIN_TYPE_MISMATCH`, `PIN_PROTOCOL_MISMATCH`, `PIN_DIRECTION_MISMATCH`, `PIN_VOLTAGE_MISMATCH`, `PIN_CAPABILITY_UNSUPPORTED`, `PORT_OVERCOMMITTED`, and `PIN_ENDPOINT_CONFLICT`.

Power-source roles (`PSU`, `BATTERY`, and `POWER_CONTROLLER`) contribute output capacity rather than being counted as load. Chassis and other explicitly zero-demand roles are treated as known zero demand; genuinely missing component demand remains unknown. Power and thermal calculations use bounded `BigDecimal` aggregation over the typed model values.

For microcontrollers and embedded devices, desktop PSU-style power-connection and CPU-socket checks are not applicable. Their integrated controller and pin metadata are validated by the Stage 7 rules instead. This does not disable electrical or firmware validation for laptops, servers, or desktops.

## Peripheral and pin connections

`DevicePlatformHostPorts` derives host ports from explicit platform port definitions. External ports are available for peripheral connections; integrated-peripheral ports remain internal and cannot be used as external host endpoints. Desktop platforms continue through the existing desktop host-port derivation.

`DevicePlatformConnectionService` is a facade over the existing `PeripheralConnectionService` and `PeripheralConnectionState`:

- `register` and `unregister` manage independent peripheral instances.
- `connectPin` validates the pin and then atomically connects an external peripheral to a platform host endpoint.
- `replacePin` validates the complete replacement before committing it.
- `disconnect`, `status`, `evaluate`, `hostPorts`, and `requireOwner` expose the existing connection behavior.

A peripheral is not installed into a desktop slot merely to connect it. GPIO, UART, I2C, SPI, CAN, ADC, and PWM connections use the same persistent peripheral connection state as other Stage 6 peripherals. Exclusive host ports and peripheral endpoints are enforced by the existing topology validator.

## Built-in fixtures

`DevicePlatforms.builtins()` registers twelve deterministic definitions:

- `PU-LAPTOP-01`: valid laptop with integrated case, motherboard, CPU, battery, charger, display, keyboard, trackpad, and cooler, plus replaceable DDR5 memory and NVMe storage.
- `PU-LAPTOP-LOW-POWER`: insufficient input power.
- `PU-LAPTOP-THERMAL`: insufficient cooling.
- `PU-LAPTOP-BATTERY-INVALID`: battery capacity, voltage, and charging incompatibility.
- `PU-LAPTOP-FIRMWARE-UNKNOWN`: unknown firmware metadata.
- `PU-SERVER-01`: valid single- or multi-socket rack server with optional memory, storage, PSU, and cooling positions.
- `PU-SERVER-LOW-POWER`: insufficient server input capacity.
- `PU-SERVER-THERMAL`: insufficient server cooling.
- `PU-MCU-01`: valid microcontroller with typed GPIO, UART, I2C, SPI, CAN, ADC, and PWM pins.
- `PU-MCU-FIRMWARE-UNKNOWN`: unknown MCU platform metadata.
- `PU-EMBEDDED-01`: valid embedded profile.
- `PU-EMBEDDED-INVALID`: embedded UART voltage mismatch.

Additional fixture models cover DDR4 memory, SATA storage, LGA1700 CPUs, 5 V UART devices, invalid ADC direction, and unsupported GPIO capabilities. These are illustrative game-level fixtures, not transistor-level or electrical simulations.

A valid laptop becomes `COMPATIBLE` and `READY` after memory/storage installation and its NVMe and battery power connections. Valid single- and multi-socket servers follow the same readiness path. Valid MCU and embedded boards are ready with their integrated components; external pin connections are assessed independently through the peripheral service.

## Persistence and recovery

`DevicePlatformDefinitionCodec` is a versioned binary codec for complete platform definitions, including slots, firmware context, integrated components, ports, pins, power, and thermal metadata. It provides:

- Strict UTF-8 strings and bounded lengths.
- Bounded slot, component, port, pin, enum, and record counts.
- CRC protection, canonical Base64, unsupported-version rejection, duplicate/identity validation, and trailing-data rejection.
- No Java native serialization, reflection, class loading, executable content, or live host references.

`DesktopComputerCodec` continues to persist platform instances and their component/connection records. The new slot enum values are name-based and backward-compatible with existing records. `DesktopSavedData` accepts the original `desktop:` records and additional `platform:` records for non-built-in device definitions. Definitions are restored before computers so platform keys resolve during reload. Built-in definitions are registered from code rather than duplicated in saved data.

`PeripheralConnectionCodec` continues to persist peripheral registrations and connections. Unresolved platform or component references remain diagnosable invalid/insufficient-information states; corrupt records are rejected rather than converted into empty valid platforms.

## NeoForge integration

The existing per-server `DesktopServerRuntime` now uses `DevicePlatformService`, registers the Stage 7 fixtures, and persists through `DesktopSavedData`. `PeripheralServerRuntime` exposes server-authoritative pin connect/replace operations through `DevicePlatformConnectionService` and the existing peripheral saved data. Ownership is checked on the server; client-provided ownership, compatibility results, and resource claims are not trusted.

There is no new item identity, inventory system, GUI, workstation block, or global server state. Each server world has its own runtime and saved-data lifecycle.

## Scope boundaries and limitations

Stage 7 does not implement operating systems, program execution, VM allocation, CPU instruction execution, display rendering, keyboard/mouse event delivery, audio playback, device drivers, networking or clustering, factory automation, Blueprint programming, GUIs, or transistor/circuit simulation. Stage 8 runtime integration has not started.

The initial platform catalog is intentionally small. Power, thermal, firmware, and pin rules are deterministic game-level models with bounded metadata, not exact real-world engineering simulations. Custom platform definitions can be persisted through the codec/API, but there is no player-facing engineering or workstation UI in this stage.
