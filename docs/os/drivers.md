# Driver architecture

> **Status: proposed.** Standard, custom, and advanced driver packages, their manifests, dynamic
> bindings, and lifecycle services are not implemented. Existing hardware model/port metadata and
> device capability contracts are reusable foundations, but current device bindings are fixed.
>
> **Authoritative contract:** ADR-H in [decisions.md](decisions.md) — **DEFERRED** pending a
> versioned host-authorized device binding extension. Contract C-08 in [contracts.md](contracts.md).
> Readiness: [implementation-readiness.md](implementation-readiness.md).

## 1. Driver classes

| Class | Origin | Trust and permission model | Typical use |
| --- | --- | --- | --- |
| Standard driver | Shipped with the mod as a verified Power Up! package | Host-pinned identity/hash; ordinary hardware capabilities only | Reference display, storage, USB/audio/network and platform drivers |
| Custom driver | Written and distributed by players through Power Up! packages | Owner/server authorization; explicitly declared capabilities; no self-granted host access | Player-created hardware support and OS extensions |
| Advanced driver | Player or mod-authored driver with broader hardware access | Separate advanced permission, stricter capability restrictions, host review/policy, bounded resources | Advanced platform/control functions that cannot be expressed by standard APIs |

The class is part of the driver manifest and is checked by the host. A player cannot label a driver
`STANDARD` or `ADVANCED` to obtain its privileges. Standard drivers are not automatically trusted to
bypass the sandbox; they are pinned and reviewed like any other guest code.

## 2. Typed driver contract

The following are **proposed conceptual records**, not existing Java classes:

| Record | Fields and invariants |
| --- | --- |
| `DriverManifest` | `driverId`, semantic `version`, `apiVersion`, `driverClass`, target `HardwareModelKey`/platform requirements, `entryPoint`, `requiredCapabilities`, `requestedCapabilities`, `dependencies`, `resourceLimits`, `contentHash`, optional signature reference. |
| `DriverContext` | Computer ID, driver ID/instance ID, device instance ID, host port/endpoint, negotiated protocol/capabilities, logical time, and bounded diagnostic channel. |
| `DriverEvent` | Event type, source device/port, sequence, payload type/size, direction, and timestamp/logical tick. |
| `DriverStatus` | Lifecycle state, diagnostic code, negotiated capability list, resource usage, and dependency state. |
| `DriverLimits` | Maximum RAM bytes, instructions/tick, storage bytes, events/messages, invocation depth and diagnostic count. |

Manifest capabilities are divided into:

- `requiredCapabilities`: hardware capabilities that must be present and validated before loading;
- `requestedCapabilities`: additional host permissions requested by the driver;
- `grantedCapabilities`: the host-authoritative result after validation. A manifest never writes this
  set for itself.

The existing `Capability` enum is the current host grant mechanism. `HardwareFirmwareCapability`,
`PlatformCapability`, `PeripheralCapability`, `HardwareInterfaceSpec.Capability`, and port metadata
are hardware metadata, not automatic guest grants. A proposed versioned `CapabilityId` mapping must
be explicitly authorized by the host. Unknown capabilities produce `INSUFFICIENT_INFORMATION` or
`CAPABILITY_UNSUPPORTED`, never an assumed grant.

## 3. Driver lifecycle

[Driver lifecycle diagram](diagrams/driver-lifecycle.md)

| State | Entry contract | Exit / failure behavior |
| --- | --- | --- |
| `INSTALLED` | Package decoded, manifest validated, hash verified and stored in an inactive package slot | `VALIDATING`, `REJECTED`, or removed without affecting active drivers |
| `VALIDATING` | PBC decoded/verified, platform/capability/dependency/version checks completed | `READY` or `INVALID` with stable diagnostics |
| `READY` | Driver is eligible for loading but not initialized | `LOADING`, `REPLACING`, or removed |
| `LOADING` | Bounded module bytes loaded through the canonical module/runtime path | `INITIALIZING` or `LOAD_FAILED`; no partial active driver |
| `INITIALIZING` | Driver `initialize` called with a validated `DriverContext` | `INITIALIZED` or `INIT_FAILED`; failure is contained |
| `INITIALIZED` | Driver is ready for its device | `STARTING`, `STOPPING`, or `UNLOADING` |
| `RUNNING` | Driver `start` completed and device events are enabled | `STOPPING`, `FAILED`, or hardware invalidation |
| `STOPPED` | Driver `stop` completed; device is quiesced | `STARTING`, `UNLOADING`, or `FAILED` |
| `UNLOADING` | No active calls/events/handles; dependents stopped | `UNLOADED` or `UNLOAD_FAILED` with quarantine |
| `UNLOADED` | Module/state released according to canonical module ownership | `READY` for explicit reload or removed |
| `FAILED` / `QUARANTINED` | Failure contained and dependents notified | Explicit repair/replacement/recovery; never silently resumed |

All transitions are validated before mutation. A failed transition leaves the previous valid driver
state unchanged where possible. Driver replacement uses an inactive package generation and an atomic
active-descriptor commit, similar to the existing OS package store but with driver-specific dependency
and capability checks.

## 4. Driver operations and API

A driver package exports a bounded entry module. The proposed lifecycle functions are:

```text
# PROPOSED Power Up! contract notation; not current source/API implementation
initialize(context) -> status
discover(context) -> event-list
start(context) -> status
handleEvent(context, event) -> status
stop(context) -> status
unload(context) -> status
```

The host-side typed contract must define argument and result values using existing bounded guest value
types. It must not accept Java objects, host paths, arbitrary callbacks, or unbounded event payloads.
A proposed host binding can be described as:

```text
DriverBinding:
  moduleId, functionId, apiVersion, requiredCapabilityId,
  parameterTypes, returnType, cost, blocking, checkpointable
```

This is deliberately similar to the existing `DeviceOperationDefinition`, but custom bindings are
**not currently accepted** by `DeviceBindingRegistry`. A future implementation must extend that
registry or add a narrow adapter with equivalent canonical validation. It must not create a second
hardware registry or a parallel VM.

### Proposed driver host operations

| Operation | Contract |
| --- | --- |
| `powerup.driver.install(packageId)` | Host/owner-authorized installation into an inactive driver slot; no execution during installation. |
| `powerup.driver.validate(driverId)` | Return structured manifest/PBC/platform/capability/dependency diagnostics. |
| `powerup.driver.load(driverId, deviceInstanceId)` | Request loading for a discovered compatible device. |
| `powerup.driver.start(driverId)` / `stop(driverId)` | Request lifecycle transitions with atomic validation. |
| `powerup.driver.unload(driverId)` | Unload only after dependents and active calls are stopped. |
| `powerup.driver.replace(driverId, packageId)` | Validate and atomically replace a driver generation. |
| `powerup.driver.status(driverId)` | Return bounded lifecycle, capability, dependency and diagnostic state. |

These are proposed host/guest contracts and require explicit capability grants. They are not present
in `DeviceApis` today.

## 5. Custom hardware capability exposure

Custom hardware models already have a canonical path through Stage 4:

1. `EngineeringDesignService` validates an `EngineeringDesign` against an
   `EngineeringConstraintProfile`.
2. `EngineeringRegistrationService` registers the validated design through the existing registration
   flow.
3. `EngineeringModelConverter.toModel(design)` produces a `HardwareModel` with `HardwareModelOrigin.CUSTOM`.
4. `HardwareModelRegistry` stores the exact model key/revision; `HardwareComponentInstance` retains
   independent manufactured instance identity.
5. The model's `HardwareInterfaceSpec`, `HardwarePortProfile`, compatibility requirements, and
   `HardwarePlatformContext`/`HardwareFirmwareCapability` metadata describe its interfaces and
   firmware capabilities.
6. `DevicePlatformService`, `DesktopHostPorts`, and `DevicePlatformHostPorts` derive host ports from
   installed components/platform definitions. `PeripheralConnectionService` validates peripheral
   connections.

This allows a custom driver to reference a custom model key/revision and declared capability IDs
without changing Java model classes. It does **not** automatically make a new guest operation
callable. The host must also publish a validated driver binding and adapter implementation for the
operation. Until that future binding exists, the correct result is
`DRIVER_CAPABILITY_UNSUPPORTED`, not a simulated device.

## 6. Dependencies, versions, and resources

A driver manifest declares dependencies by driver/package ID and version constraint. Validation must
reject:

- duplicate driver IDs or ambiguous module exports;
- unsupported API versions or incompatible target model/platform revisions;
- missing required capabilities or unapproved requested capabilities;
- dependency cycles, missing dependencies, or incompatible versions;
- excessive resource limits, event rates, invocation depth, or diagnostic counts;
- invalid entry points, corrupt PBC, hash mismatches, and unsafe paths.

Resource limits are enforced by the host using the existing VM/scheduler/device/storage profiles.
Drivers cannot request unlimited memory, instructions, storage, network, or host operations.

## 7. Failure isolation and recovery

A driver failure is contained according to criticality:

1. Stop the failed driver's event delivery and active calls at a safe boundary.
2. Mark it `FAILED`/`QUARANTINED` with a stable diagnostic.
3. Stop or degrade dependent services/drivers according to their declared policy.
4. Retry initialization once at most, or select a validated standard fallback driver.
5. Keep the kernel and unrelated devices running when the failed driver is non-critical.
6. Enter recovery boot only when a critical boot device, kernel service, or firmware dependency cannot
   be recovered safely.

A driver crash must not corrupt committed storage or grant capabilities to another driver. A full
computer restart is not required for an ordinary non-critical driver failure. Hardware removal or a
profile change triggers revalidation and safe suspension rather than stale driver execution.

## 8. Driver component contract

| Contract element | Specification |
| --- | --- |
| Purpose | Support standard, custom, and advanced Power Up! drivers with explicit capabilities and isolation. |
| Responsibilities | Installation, validation, loading, initialization, start/stop/unload, replacement, dependencies, discovery and failure containment. |
| Dependencies | Kernel device manager, hardware model/port metadata, existing device binding/extension point, package/storage services. |
| Public interfaces | Proposed `DriverManifest`, `DriverContext`, `DriverEvent`, `DriverStatus`, lifecycle functions and host operations. |
| Data ownership | Driver packages are persistent records; loaded state is bounded and owned by the driver/kernel/host according to the lifecycle. |
| Resource limits | Bounded drivers/dependencies/events plus per-driver RAM, instruction, storage and work limits. |
| Failure behavior | Quarantine failed drivers, stop dependents, use fallback/recovery without unnecessary reboot. |
| Security implications | No arbitrary host access; advanced drivers require separate explicit permission and stricter grants. |
| Test requirements | Lifecycle atomicity, malicious manifests/PBC, capability spoofing, version/dependency conflicts, device removal, crash recovery and unload safety. |

## 9. Required future tests

- Every driver class has valid and invalid manifests, PBC, versions, dependencies and resource limits.
- Standard/custom/advanced permission separation prevents self-elevation.
- Custom model capabilities are discovered from existing hardware metadata and rejected when no
  authorized binding exists.
- Connect/disconnect/replace operations are atomic; failed operations leave the original driver state
  unchanged.
- Driver crashes, malformed events, resource exhaustion and device removal are contained without
  corrupting storage or affecting unrelated computers.
- Unload is rejected while calls, events, handles, or dependents remain active.
- Existing Stage 1–8 hardware, compatibility, manufacturing, engineering, desktop, peripheral and
  runtime regression tests remain unchanged.
