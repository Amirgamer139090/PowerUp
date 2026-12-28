# Changelog

All notable changes to Power Up! are documented here.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project follows semantic versioning ideas where practical.

## [Unreleased]

### Added

- **Stage 12: Debugging & Source Maps** — immutable source spans with explicit UTF-16 offset and code-point column conventions; deterministic, strictly validated source-map codec with bounded size and entry limits; optional PBC source-map section (`0x0108`) preserving PBC V1/V2 decoding and execution without metadata; opt-in compiler emission with release stripping; guest exception tracebacks with source locations, call sites, context chaining, cancellation visibility, and safe offset-only fallback; host-authorized debugger sessions with continue/pause/resume, step into/over/out, line-resolved breakpoints, read-only bounded call-stack/local/global/operand-stack/task inspection, and async scheduler-aware debugging with explicit limitations. See `docs/runtime/source-maps.md` and `docs/runtime/debugging.md`.
- **Stage 13: IDE & Developer Tools** — bounded JSON-RPC/LSP stdio server with versioned UTF-16 documents, frontend diagnostics, resolver-backed completion/navigation/hover/signature help, open-workspace symbols, conservative formatting, a host-side DAP adapter for the existing debugger, and static `check`/`check-json`/`format`/`version` CLI commands. See `docs/tooling/README.md`.
- **Stage 14: Standalone Runtime** — JDK-only standalone host and source set with explicit runtime/session lifecycle, verified source/PBC execution, cooperative cancellation, bounded host I/O and resource limits, default-deny capabilities, confined VFS/package loading, debugger/DAP integration, `run` CLI execution, cross-host conformance tests, and a standalone JAR. See `docs/standalone/README.md`.
- **Stage 15: Final Validation & Optimization** — complete subsystem and execution-path audit; correctness, PBC V1/V2 compatibility, adversarial security, stress, cross-host conformance, and reproducible benchmark campaigns; bounded debugger snapshots that prevent mutation through inspection; final technical status and measured limitations. See `docs/stage15-final-validation.md`.
- **Ultimate Computer System Stage 1: Hardware Foundation** — immutable hardware model registry with typed category specifications and revision/origin handling; UUID component instances with independent validated custom names, ownership, manufacturing metadata, and condition state; bounded versioned model/instance codecs; and a minimal persistent hardware item adapter. See `docs/hardware-foundation.md`.
- **Ultimate Computer System Stage 2: Hardware Compatibility Engine** — deterministic pairwise and whole-configuration validation across physical, electrical/power, interface/protocol, and firmware/platform dimensions; structured statuses and stable diagnostics; typed slots, ports, connections, platform context, negotiation, bounded evaluation, unknown-data handling, and Stage 1 codec-compatible enum extensions. See `docs/hardware-compatibility.md`.
- **Ultimate Computer System Stage 3: Standard Manufacturing System** — immutable manufacturing catalog and definitions; resource-aware job lifecycle with atomic reservation/commit/rollback; station capabilities and host-neutral transactions; validated NFC instance naming and provenance; versioned defensive job/ledger persistence with explicit interrupted-job recovery; and a server-authoritative NeoForge adapter reusing the existing hardware item and instance component. See `docs/hardware-manufacturing.md`.
- **Ultimate Computer System Stage 4: Custom Engineering** — immutable typed design revisions, data-driven tier-1/tier-2 constraint profiles, deterministic nine-dimension validation with stable diagnostics, non-consuming resource/energy estimates, ownership-checked model and Stage 3 definition registration, defensive versioned persistence, reload reconstruction, and a minimal server-authoritative NeoForge API. See `docs/custom-engineering.md`.
- **Ultimate Computer System Stage 5: Desktop Computer System** — persistent desktop identities and typed platform slots; atomic component installation/removal/replacement and data/power connections; deterministic physical, electrical, interface, firmware, structural, and POST/readiness validation; defensive versioned saved data; and a minimal server-authoritative NeoForge adapter. See `docs/desktop-computer-system.md`.
- **Ultimate Computer System Stage 6: Peripheral & Connectivity** — typed peripheral categories and specifications with independent Stage 1 component identities; wired/wireless endpoint connections; connector/protocol/direction/capability negotiation; display, audio, webcam, power, and host-port validation; atomic connection replacement; defensive versioned persistence; deterministic fixtures; and a minimal per-server NeoForge adapter. See `docs/peripheral-connectivity.md`.
- **Ultimate Computer System Stage 7: Device Platforms** — laptop, server, microcontroller, and embedded platform definitions with integrated and replaceable components, typed GPIO/serial pins and host ports, battery/power/thermal validation, deterministic positive and negative fixtures, versioned defensive definition and instance persistence, and server-authoritative NeoForge integration. See `docs/device-platforms.md`.
- **Ultimate Computer System Stage 8: Runtime Integration & Validation** — canonical VM execution on immutable hardware execution profiles; deterministic CPU budgets, multi-program scheduling, logical RAM/GC accounting, bounded storage routing and modeled I/O backpressure, battery/thermal behavior, guest inspection APIs, ownership-checked lifecycle, defensive runtime snapshots, per-server NeoForge integration, and reproducible hardware experiments. See `docs/runtime-integration.md`.
- **Programmable OS ecosystem architecture specification (documentation only)** — comprehensive proposed architecture for PIOS/custom firmware, multi-boot, Power Up! kernels, standard/custom/advanced drivers, storage/packages, lazy loading, security, recovery, developer tooling, and an optional future GUI. This adds no OS, firmware, bootloader, kernel, driver, GUI, or production runtime implementation. See `docs/os/README.md`.
- **OS-0: Architecture contract freeze (documentation only)** — formal Architecture Decision Records (ADR-A through ADR-L) freezing the foundational OS ecosystem contracts; authoritative contracts, security model, platform compatibility matrix, and implementation readiness assessment. Eleven decisions ACCEPTED; ADR-H (driver binding authorization) DEFERRED pending a host binding extension design; priority scheduling sub-decision DEFERRED. No OS, firmware, bootloader, kernel, driver, GUI, or production code implemented. See `docs/os/decisions.md`.
- **OS-1: Firmware Storage Foundation** — motherboard-bound firmware storage with bounded primary/custom/recovery regions, immutable image identity and SHA-256 integrity metadata, compatibility diagnostics, atomic installation and selection, recovery-region protection, deterministic interrupted-update reconciliation, defensive versioned persistence, and a minimal server-authoritative NeoForge adapter. Firmware execution, PIOS, bootloader, kernel, drivers, recovery execution, and GUI remain unimplemented. See `docs/os/firmware.md`.
- **OS-2: Restricted Firmware Execution & PIOS** — restricted firmware execution environment with `FirmwareExecutionProfile` (capability allowlist enforced in canonical constructor, bounded memory/instructions/tasks, fully immutable), real PIOS guest program written in Power Up! (`src/main/resources/dev/powerup/firmware/pios.pu`) using the supported language subset (scalar arguments, integer return codes), host-controlled non-blocking firmware lifecycle via `FirmwareExecutionCoordinator` using the canonical Scheduler with tick-based advancement, platform-neutral `FirmwareHardwareContext` for hardware discovery, atomic session registration via `putIfAbsent`, idempotent PIOS provisioning via `PiosProvisioner`, comprehensive failure handling, and security tests proving default-deny behavior. Firmware executes through the canonical compiler → PBC → verifier → scheduler → VM pipeline. Bootloader, kernel, drivers, recovery execution, and GUI remain unimplemented. See `docs/os/firmware.md` §7.

### Fixed

- **OS-2 remediation 2: firmware profile security and non-blocking lifecycle** — `FirmwareExecutionProfile` now rejects null capabilities with `NullPointerException` at the canonical constructor boundary (unauthorized capabilities remain `IllegalArgumentException`); `FirmwareExecutionCoordinator` no longer force-removes non-terminal scheduler tasks during termination, shutdown, or superseded startup (cancellation is requested through `Scheduler.cancel` and the per-session scheduler is discarded), terminal sessions are removed from the active registry while their final `FirmwareSessionState` remains inspectable through a bounded last-state registry, `getSessionState` reports `REGISTERED` before the first executed instruction and `EXECUTING` afterwards, terminal task states and PIOS guest status codes are converted into `READY`/`INCOMPATIBLE`/`FAILED`/`TIMEOUT`/`TERMINATED`, and session scheduler operations are synchronized per session so termination racing with tick advancement is safe. Adds end-to-end PIOS tests (READY on fully-equipped hardware, INCOMPATIBLE on unknown-firmware platforms, insufficient-hardware rejection), multi-tick bounded execution, instruction-exhaustion `TIMEOUT`, malformed-PBC rejection before `Scheduler.register`, concurrent-start exclusion, independent per-computer sessions, and all-five-platform-family hardware context coverage. See `docs/os/firmware.md` §7.
- Desktop assembly compatibility: fixed the Stage 2 interface rule to evaluate a valid single data connection without sorting an immutable candidate list.
- Stage 12 acceptance remediation: imported-module breakpoints now resolve with module-view identity and lazy imported-module cleanup; compiler-generated instructions carry explicit synthetic provenance without changing user-authored spans; exception cause/context chains retain independent bounded traceback snapshots across finally re-dispatch.
- Stage 15 validation fixes: bounded traceback context chains and decoder allocation counts; consistent standalone limits; async limit checks before task side effects; clean standalone debugger reattachment; detached, cycle-safe debugger inspection snapshots.

## [0.1.0-alpha.1] - First public alpha

First public alpha release of Power Up! for Minecraft 1.21.11 with NeoForge 21.11.48 on Java 21.

### Added

- **Language engine** — independent lexer, immutable AST, recursive-descent parser, contextual validation, compile-time name resolution, and a supported-subset AST-to-PBC compiler with a canonical bytecode codec and decoded-module verifier.
- **Runtime** — bounded stack VM with incremental sessions, closures, guest exceptions and `finally`, cooperative host-driven scheduler with round-robin quanta, logical waits, cancellation, checkpoint/restore, bounded managed heap with mark-and-sweep garbage collection, and bounded persistent storage.
- **Device API** — host-side unified device API with a default-deny capability layer, per-task quotas, and a guest `powerup` builtin namespace.
- **Computers** — placeable computer block with persistent identity, hardware profiles, transactional energy, bounded round-robin server-tick scheduling, NBT persistence, explicit OFF/BOOTING/READY/RUNNING/WAITING/ERROR lifecycle, a server-authoritative in-game terminal, virtual filesystem with shell commands, replaceable operating system, and an in-game source editor.
- **Energy system** — coal generators, solar panels, wind turbines, and hydroelectric generators; batteries, energy cables, and transformers with bounded distribution, FE capabilities, diagnostics, and CRC-checked renewable persistence.
- **Wired networking (M27)** — server-authoritative cable topology with scoped identity and addressing, bounded typed packets and queues, TTL/backpressure, capability-checked guest APIs, and shell diagnostics.
- **Programmable machines (M29)** — processor, sorter, and fabricator blocks running machine recipes and automation programs with persistent recovery.
- **Blueprint system** — visual node-based editor with immutable editing, undo/redo, searchable palette, `BPG1` persistence, persistent ownership, read-only sessions, validated network requests, and server-side compile and PBC verification; graph-to-AST lowering with a node registry and typed pins.
- **Robot construction (M30)** — modular chassis, processor, battery, motor, and tool module definitions with centralized compatibility validation, a bounded assembly station, robot identity and snapshots, persistent duplicate prevention, deployment and pickup, and a controlled hardware interface. Includes a Power Up! creative tab.
- **Robot programming (M31)** — owner-checked program assignment and lifecycle on the existing VM, controlled `powerup.robot` guest APIs, bounded movement and behavior controllers, Blueprint nodes, persistence, and physical world movement with execution-preserving block relocation, collision checks, and energy costs.
- **Robot lifecycle stabilization (M31.2)** — ownership, discovery, and placement lifecycle fixes, including adjacent robot discovery in all six directions and clear errors for missing, distant, or unauthorized robots.
- **Sensors and automation (M32)** — platform-independent sensor architecture with NeoForge world adapters; block detection, entity proximity, energy, environment, and robot-state sensors; basic and advanced sensor modules; structured and scalar `powerup.sensor` guest APIs; Blueprint sensor nodes; and sensor-driven automation.
- **Wireless and hybrid networking (M33)** — one unified transport system: `wired:` and `wireless:` addresses, basic and advanced wireless modules (32/128 block range, 16/64 message queue), channel configuration, signal quality, bounded discovery and delivery, transmission energy costs, and Blueprint network nodes. Computers have a built-in tier-1 wireless transceiver.
- **Survival recipes and progression (M34)** — crafting recipes and recipe-unlock advancements for all 27 creative-tab devices and robot modules, plus a gameplay guide with progression, device interaction, and automation examples.
- **Automation scenarios** — verified on a real server: programmable sorting, energy-gated fabrication, computer energy monitoring with wireless warnings, robot obstacle avoidance, and wireless robot control.
- **Performance tooling (M35)** — repeatable runtime-core microbenchmarks and a real-server stress harness for 1–100 devices, with documented baselines.

### Improved

- Unified wired and wireless messaging under one transport architecture with shared addressing, encoding, queues, and delivery results.
- Robot movement is physical and server-authoritative, with collision validation, energy costs, cooldowns, and client-synchronized orientation.
- Computer ticking is bounded by a central round-robin scheduler (at most 4 computer ticks per server tick) instead of per-block ticking.
- All creative-tab items have display names and item models.

### Fixed

- Computers beyond the bounded wired network scope no longer get deactivated; network endpoint registration now degrades gracefully per transport while duplicate device identity is still rejected.
- Removed a computer block entity ticker that double-ticked computers alongside the central runtime loop.
- Shapeless recipe ingredient conflicts between early-game modules.
- Block registration crash from missing item/block IDs in early development.

### Known limitations

- Alpha quality: several systems are verified by automated tests on a real server but have not yet had extended manual gameplay verification.
- No dedicated GUIs for programmable machines, the robot assembly station, or energy devices yet; configuration happens through device APIs, the computer terminal, and the Blueprint editor.
- Programmable machines have no wireless radios (wired networks only).
- Robot movement is one horizontal block per action and must follow or reverse the current orientation; no vertical or diagonal movement.
- No cross-dimension wireless links; sensors and wireless discovery never force-load chunks.
- Wired network scopes and energy networks are bounded at 64 nodes; wireless registrations at 256 devices. Overflow degrades networking gracefully.
- Visual presentation uses simple vanilla-texture models.
- The graphical client has not been manually playtested end-to-end; automated checks cover server behavior, resource loading, and a client startup smoke test.

### Compatibility

- Minecraft Java Edition 1.21.11
- NeoForge 21.11.48
- Java 21

## [Unreleased]

- Added Stage 11 offline package management with deterministic `PUPK` archives and strict manifests, semantic-version constraints and bounded dependency resolution, local/VFS sources, checksummed transactional VFS installation and recovery, deterministic lockfiles and exact reinstall, installed-package module imports, and the capability-gated read-only `powerup.package` API. Remote registries, network downloads, side-by-side package versions, and guest package mutations remain outside Stage 11.
- Added Stage 10 synchronous `powerup.file` UTF-8 text I/O with task-owned opaque handles, confined per-program virtual storage, read/write/append modes, seeking, directory/metadata operations, generation-checked atomic writes, capability/quota enforcement, lifecycle cleanup, and comprehensive security and end-to-end tests. No PBC changes; asynchronous and binary file I/O remain deferred.
- Added cooperative guest async runtime with `async def`, `await`, `spawn`, and `cancel`, bounded task scheduling, suspension/resumption, failure propagation, cancellation, GC integration, host slicing, and V2 `AWAIT` bytecode support.
- Added list and dictionary comprehensions with multiple clauses and filters, isolated scope, recursive targets, and existing bytecode/resource/GC integration.
- Added nested destructuring with verified recursive unpack-pattern descriptors, atomic nested assignment, and bounded starred-capture resource accounting.
- Release preparation: public README, release workflow, packaging and clean-install verification.
