# Power Up!

A modular technology and automation mod for Minecraft Java Edition, featuring a custom Python-subset programming language and a platform-independent language engine.

Power Up! lets you build computers that run programs, robots that move and work in the world, programmable machines that process and sort items, and sensor-driven automation — all connected through wired and wireless networks and powered by an in-game energy system.

**Alpha release:** this is a first public alpha. Expect rough edges; see [Known limitations](#known-limitations) and [Bug reporting](#bug-reporting).

## Supported versions

| Component | Version |
| --- | --- |
| Minecraft Java Edition | 1.21.11 |
| NeoForge | 21.11.48 |
| Java | 21 |

## Installation

1. Install **NeoForge 21.11.48** for Minecraft 1.21.11 (Java 21) using the official installer.
2. Download `powerup-0.1.0-alpha.1.jar` from the [releases page](https://github.com/Amirgamer139090/PowerUp/releases) (or build it from source, see below).
3. Place the JAR into your Minecraft `mods/` folder.
4. Start the game or server. Power Up! appears in the mod list and its items are in the **Power Up!** creative tab.

Verify the download with its SHA-256 checksum if you want to be sure the file is intact.

## Feature overview

- **Energy system** — coal generators, solar panels, wind turbines, and hydroelectric generators feed batteries, energy cables, and transformers.
- **Computers** — placeable computers boot an operating system, run programs written in a Python-subset language, and connect over networks.
- **Robots** — build modular robots at an assembly station (chassis, processor, battery, motor, tool modules), then assign and run programs that move them physically through the world.
- **Programmable machines** — processors, sorters, and fabricators run machine recipes and automation programs.
- **Sensors and automation** — sensor modules let computers and robots observe blocks, entities, energy, the environment, and robot state, and react to them in programs.
- **Wired and wireless networking** — one messaging system with cable networks (`wired:` addresses) and wireless modules or built-in computer transceivers (`wireless:` addresses).
- **Blueprint visual programming** — design programs visually in an in-game Blueprint editor; they compile to the same verified bytecode as text programs.
- **Offline package management** — deterministic package archives, semantic-version dependency resolution, transactional VFS installation, lockfiles, installed-module imports, and a read-only `powerup.package` guest API. Remote registries and network downloads are not included.
- **Developer tooling** — a JDK-only LSP server with diagnostics and resolver-backed language services, a debugger adapter for the existing VM, and static developer CLI commands. See [the tooling guide](docs/tooling/README.md).
- **Standalone and validation tooling** — a JDK-only standalone runtime with bounded capabilities and resource limits, plus Stage 15 correctness, security, stress, cross-host, and benchmark evidence. See [the standalone guide](docs/standalone/README.md) and [the final validation report](docs/stage15-final-validation.md).
- **Ultimate Computer System hardware foundation and compatibility** — immutable data-driven hardware models, typed component specifications, UUID component instances with independent custom names, versioned persistence, and deterministic physical/electrical/interface/firmware configuration validation. See [the hardware foundation guide](docs/hardware-foundation.md) and [the compatibility guide](docs/hardware-compatibility.md).
- **Ultimate Computer System manufacturing and custom engineering** — validated manufacturing definitions, resource-aware jobs, constrained player designs, technology profiles, deterministic feasibility diagnostics, cost estimates, custom model registration, and persistent Stage 3 integration. See [the manufacturing guide](docs/hardware-manufacturing.md) and [the custom engineering guide](docs/custom-engineering.md).
- **Ultimate Computer System desktop assembly** — persistent desktop identities, typed platform slots and connections, atomic component installation, deterministic compatibility diagnostics, POST/readiness assessment, defensive saved data, and a minimal server-authoritative NeoForge API. See [the desktop computer system guide](docs/desktop-computer-system.md).
- **Ultimate Computer System peripherals and connectivity** — typed peripheral models and independent component instances, wired/wireless connections, capability and protocol negotiation, desktop host-port derivation, deterministic diagnostics, defensive persistence, and a minimal server-authoritative NeoForge API. See [the peripheral connectivity guide](docs/peripheral-connectivity.md).
- **Ultimate Computer System device platforms** — laptop, rack-server, microcontroller, and embedded platform definitions with integrated/replaceable components, typed pins and ports, platform power/thermal/battery validation, deterministic fixtures, defensive definition/instance persistence, and server-authoritative NeoForge integration. See [the device platforms guide](docs/device-platforms.md).
- **Ultimate Computer System runtime integration** — canonical VM execution on validated hardware profiles with deterministic CPU/RAM/storage accounting, power/thermal behavior, multi-program scheduling, guest inspection APIs, defensive runtime persistence, and reproducible Stage 8 experiments. See [the runtime integration guide](docs/runtime-integration.md).
- **OS-1 firmware storage foundation** — motherboard-bound persistent storage for primary, custom, and recovery firmware images with bounded capacities, SHA-256 integrity metadata, compatibility diagnostics, atomic installation/selection, recovery protection, and host-only NeoForge persistence. Firmware execution, PIOS, bootloader, kernel, drivers, recovery execution, and GUI are not included. See [the firmware storage contract](docs/os/firmware.md).
- **Programmable OS ecosystem architecture** — proposed PIOS/custom firmware execution, multi-boot, Power Up! kernel, driver, package, recovery, security, and optional GUI architecture built on the existing runtime. Only the OS-1 firmware storage foundation is implemented; the remaining execution and OS components are specification only. See [the OS architecture specification](docs/os/README.md).

## First-time survival progression

Every device has a survival crafting recipe with recipe-book unlocks. A typical path:

1. **Early energy** — craft a coal generator, energy cables, and a battery; charge the battery.
2. **Computer** — craft a computer (iron + copper + redstone), place it, right-click to open the terminal, and write your first program.
3. **Machines** — craft a programmable processor, sorter, or fabricator (gold + diamond based) for automated processing.
4. **Robots** — craft a robot assembly station and basic chassis/modules; assemble a robot and place it in the world.
5. **Sensors and wireless** — add sensor and wireless modules for world observation and long-range messaging; upgrade to advanced tiers for longer range.

See [docs/gameplay-guide.md](docs/gameplay-guide.md) for the full progression, device interaction instructions, and automation examples.

## Energy system overview

Generators produce FE, cables distribute it, batteries store it, and transformers connect bounded networks. Devices consume energy while operating; when power runs out they pause with a visible diagnostic instead of failing silently. See [docs/energy-system.md](docs/energy-system.md) for details.

## Computer and programming workflow

Programs are written in a Python-subset language and compiled to verified bytecode that runs in a bounded virtual machine on the server. Use the in-game terminal to edit, save, and run programs, or the Blueprint editor for visual programming. Guest programs access devices through the `powerup` APIs (`powerup.robot`, `powerup.sensor`, `powerup.network`, and others) with capability and ownership checks.

## Robot assembly and control

Insert a chassis, processor, battery, and motor at the assembly station, start assembly, and claim the finished robot. Place it in the world; only the owner can assign and control programs. Robot movement is physical: robots relocate their block in the world, respect collision, and consume battery energy per action.

## Programmable machines

Processors and fabricators execute machine recipes (for example coal + stick → torches) when supplied with items and energy; sorters route input items to two outputs by configurable rules. Machines run the same verified programs as computers.

## Sensors and automation

Sensor modules (basic and advanced tiers) provide block detection, entity proximity, energy readings, environment readings, and robot state through the `powerup.sensor` API. Combine readings with robot movement and networking for automation such as obstacle avoidance, low-battery warnings, and wireless robot control. Examples are in [docs/gameplay-guide.md](docs/gameplay-guide.md).

## Wired and wireless networking

One messaging system covers both transports: cable networks use `wired:` addresses, and wireless modules or the built-in computer transceiver use `wireless:` addresses with channels, range limits (32/128 blocks by tier), and signal quality. See [docs/runtime/wireless-networking.md](docs/runtime/wireless-networking.md).

## Blueprint overview

The in-game Blueprint editor provides visual node-based programming with validation, undo/redo, and server-side compile and bytecode verification. Blueprint programs use the same runtime and device APIs as text programs. See [docs/blueprint-editor.md](docs/blueprint-editor.md).

## Building from source

```bash
./gradlew build
./gradlew languageServer   # optional stdio LSP server
./gradlew powerupTools -PtoolArgs="version"
./gradlew standaloneJar   # JDK-only standalone runtime and tools
java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar run examples/standalone/hello.pu
```

Requires Java 21 and produces `build/libs/powerup-0.1.0-alpha.1.jar`. The language server, developer CLI, and standalone runtime do not require Minecraft to be running; see [the tooling guide](docs/tooling/README.md) and [the standalone guide](docs/standalone/README.md) for capabilities, security, and limits.

## Documentation

- [Gameplay guide](docs/gameplay-guide.md) — progression, device interaction, automation examples, known limitations
- [Performance benchmarks](docs/performance-benchmarks.md) — benchmark methodology and measurements
- [Balancing reference](docs/balancing-reference.md) — hardware tiers, machine throughput, energy economy
- [Runtime documentation](docs/runtime/README.md) — language, VM, scheduler, package management, storage, and device API contracts
- [Package management guide](docs/runtime/packages.md) — package format, resolver, lockfiles, security, and limits
- [Developer tools](docs/tooling/README.md) — LSP, DAP, CLI, resource limits, and editor integration
- [Standalone runtime](docs/standalone/README.md) — JDK-only execution, host API, capabilities, CLI, and security
- [Stage 15 final validation](docs/stage15-final-validation.md) — subsystem audit, security review, stress results, benchmarks, and verification boundaries
- [Ultimate Computer System hardware foundation](docs/hardware-foundation.md) — model/instance architecture, typed specifications, registry, persistence, and Stage 1 limits
- [Hardware compatibility engine](docs/hardware-compatibility.md) — pairwise and whole-configuration physical, electrical, interface, firmware, and structural validation
- [Standard manufacturing system](docs/hardware-manufacturing.md) — validated manufacturing catalog, resource-aware jobs, unique named component instances, NeoForge server integration, and recovery guarantees
- [Custom engineering system](docs/custom-engineering.md) — constrained designs, technology profiles, validation diagnostics, cost estimates, registration, persistence, and recovery
- [Desktop computer system](docs/desktop-computer-system.md) — platform slots, atomic assembly, compatibility and POST validation, persistence, and server integration
- [Peripheral and connectivity system](docs/peripheral-connectivity.md) — typed peripherals, wired/wireless connections, host capabilities, persistence, and server integration
- [Runtime integration and validation](docs/runtime-integration.md) — Stage 8 hardware execution profiles, canonical VM integration, resource accounting, guest APIs, persistence, and measurements
- [Programmable OS ecosystem architecture](docs/os/README.md) — architecture contracts, implementation readiness, and the implemented OS-1 motherboard-bound firmware storage foundation
- [Changelog](CHANGELOG.md) — alpha release notes

## Known limitations

- **Alpha quality**: some systems are verified by automated tests but not yet by extended manual gameplay; expect rough edges.
- No dedicated GUIs yet for programmable machines, the assembly station, or energy devices; configuration currently happens through device APIs and the computer terminal/Blueprint editor.
- Programmable machines have no wireless radios (wired networks only).
- Robot movement is one horizontal block per action and must follow or reverse the robot's current orientation.
- No cross-dimension wireless links; sensors and wireless discovery only observe loaded chunks (chunks are never force-loaded).
- Visual presentation is functional but plain (vanilla-texture models).

## Troubleshooting

- **Mod not detected**: confirm you installed NeoForge 21.11.48 for Minecraft 1.21.11 with Java 21, and that the JAR is in `mods/`.
- **Computer does nothing**: make sure it has energy and that its chunk is loaded; programs only run on the server.
- **Robot does not move**: check battery charge, motor installation, ownership, and that the movement direction matches the robot's facing.
- **Wireless link fails**: devices must be in the same dimension, on the same channel, within range, and in loaded chunks.

## Bug reporting

Please report bugs through the [GitHub issue tracker](https://github.com/Amirgamer139090/PowerUp/issues). Include the mod version (`0.1.0-alpha.1`), Minecraft/NeoForge versions, what you did, what you expected, and what happened; server logs from `logs/latest.log` are helpful.
