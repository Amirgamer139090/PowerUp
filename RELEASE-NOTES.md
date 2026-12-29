# Power Up! 0.1.0-alpha.1 — Release Notes

First public alpha of Power Up!, a modular technology and automation mod for Minecraft Java Edition 1.21.11 with NeoForge 21.11.48 on Java 21.

## Installation

1. Install NeoForge 21.11.48 for Minecraft 1.21.11 (Java 21).
2. Download `powerup-0.1.0-alpha.1.jar` and place it in your `mods/` folder.
3. Verify the SHA-256 checksum published with this release if desired.
4. Start the game; Power Up! items appear in the Power Up! creative tab.

## User-facing highlights

- Computers that boot an operating system and run programs written in a Python-subset language, with an in-game terminal, source editor, and virtual filesystem.
- Modular robots you assemble at a station; they physically move through the world, respect collision, and consume battery energy.
- Programmable processor, sorter, and fabricator machines for automated processing.
- Sensor modules for block, entity, energy, environment, and robot-state observation, enabling automation such as obstacle avoidance and low-battery warnings.
- One messaging system for both cable networks and wireless links (32/128 block range by module tier, with channels and signal quality).
- A visual Blueprint editor that compiles to the same verified bytecode as text programs.
- Survival crafting recipes and recipe unlocks for every device.

## Technical highlights

- Platform-independent, JDK-only language engine: lexer, parser, name resolution, AST-to-PBC compiler, canonical codec, and verified bounded VM with cooperative scheduler, managed heap, and persistent storage.
- Server-authoritative device runtime with capability-based security, ownership checks, bounded execution budgets, and NBT persistence.
- Physical robot world integration with execution-preserving block relocation.
- Repeatable microbenchmark suite and real-server stress harness (1–100 devices).

## Verification status

- Full unit test suite and a real NeoForge server integration suite pass in CI, including a client startup smoke test.
- A clean isolated server install with the release JAR was verified: mod discovery, initialization, resource, recipe, and advancement loading all succeed without errors.
- Graphical client gameplay has not been manually playtested end-to-end; please report issues you find.

## Known limitations

- Alpha quality; expect rough edges.
- No dedicated GUIs for machines, the assembly station, or energy devices yet.
- Machines have no wireless radios; robot movement is one horizontal block per action and orientation-relative.
- No cross-dimension wireless links; nothing force-loads chunks.
- Simple vanilla-texture visuals.

Full details: see `CHANGELOG.md` and `README.md` in the repository.
