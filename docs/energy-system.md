# Power Up! energy system

> **Status (M22/M28):** the platform-independent energy model and the original coal generator, energy cable, battery, and computer integration are implemented. M28 adds deterministic renewable generators, bounded network planning for transformer-connected sections, transformers, and local diagnostics. All authoritative energy movement still uses the NeoForge energy capability and transactional handlers. No live Minecraft server or client verification has been performed in this environment.

## 1. Energy unit and platform-independent model

Energy is measured in FE, with **1 FE = 1 abstract Power Up! energy unit = 1 RF-equivalent**. There is no voltage-unit conversion in M28. The JDK-only classes in `dev.powerup.runtime.energy` provide:

- bounded storage and per-operation input/output limits;
- checked insert, extract, generate, consume, and atomic transfer operations;
- deterministic renewable output calculations;
- bounded graph planning, diagnostics, and renewable-state serialization.

`EnergyStore` never permits negative energy or capacity overflow. NeoForge block entities remain the authoritative holders of energy; the graph planner works on bounded snapshots and does not create a second runtime or an independent source of truth.

## 2. Blocks and registry IDs

| Block | Registry ID | Capacity | Transfer/generation limit |
| --- | --- | ---: | ---: |
| Coal Generator | `powerup:coal_generator` | 1,000 FE | 8 FE/tick production and output |
| Energy Cable | `powerup:energy_cable` | 100 FE buffer | 10 FE per operation |
| Battery | `powerup:battery` | 1,000 FE | 100 FE input/output per operation |
| Computer | `powerup:computer` | 10,000 FE default | 1,000 FE/tick default transfer |
| Solar Panel | `powerup:solar_panel` | 500 FE | up to 4 FE/tick generation/output |
| Wind Turbine | `powerup:wind_turbine` | 750 FE | up to 8 FE/tick generation/output |
| Hydroelectric Generator | `powerup:hydroelectric_generator` | 1,000 FE | up to 12 FE/tick generation/output |
| Transformer | `powerup:transformer` | 200 FE buffer | 20 FE per operation |

The original M22 blocks and their capability behavior remain supported. Network cables (`powerup:network_cable`) are a separate wired-computer networking system and do not carry FE.

### Original M22 blocks

The **Coal Generator** consumes vanilla fuel items (coal, charcoal, coal block, planks, sticks, and lava bucket), burns them over time, and produces 8 FE/tick while its 1,000 FE buffer has space. Right-click with fuel to insert it; right-click empty-handed for status. It persists stored energy, burn progress, and current fuel.

| Fuel | Total energy | Burn ticks |
| --- | --- | ---: |
| coal / charcoal | 8,000 | 800 |
| coal block | 72,000 | 7,200 |
| planks | 1,500 | 300 |
| stick | 500 | 100 |
| lava bucket | 80,000 | 8,000 |

The **Energy Cable** relays energy through adjacent cables with a 100 FE buffer and 10 FE per-operation transfer. The **Battery** stores up to 1,000 FE with 100 FE input/output per operation, exposes a right-click status, and synchronizes its buffer to clients. The **Computer** consumes energy through its existing `ComputerEnergyHandler`; its default hardware profile has 10,000 FE capacity and 1,000 FE/tick transfer.

### Renewable generators

All three generators are server-authoritative and expose output-only energy through `Capabilities.Energy.BLOCK`. They sample only nearby, already-loaded positions; they do not force chunk loading or scan the world.

- **Solar Panel:** output is zero at night or in full rain. During daylight, sky visibility contributes a factor of `100` when visible and `25` otherwise, and weather contributes `100 - rainfall`. The bounded formula is `4 * daylight * skyFactor * weatherFactor / 1,000,000`, capped at 4 FE/tick. The environment sampler currently uses binary day/night daylight and checks at most three blocks above for sky access.
- **Wind Turbine:** output is zero when wind is zero. Wind is increased by rain and thunder, and exposure is the number of adjacent air positions capped at three. A deterministic persisted generation tick produces gusts in the range 75–125. Output is `8 * wind * (exposure + 1) * gust / 40,000`, capped at 8 FE/tick.
- **Hydroelectric Generator:** at least one adjacent loaded water fluid is required. A water source supplies flow 100; flowing water supplies a bounded flow based on its fluid amount. Positive flow produces at least 1 FE/tick and at most 12 FE/tick. No adjacent water or zero flow produces nothing.

The environment record uses percentages from 0 to 100 and exposure from 0 to 3. These values are inputs to the deterministic JDK calculation, not player- or client-provided permissions.

### Transformer

The transformer is a 200 FE buffer with a 20 FE per-operation limit. It currently exposes voltage tiers **1 and 2** to the bounded planner; ordinary Power Up! energy blocks currently use tier 1. Tier 2 is reserved for future compatible sections. A direct link between incompatible tiers is rejected. The transformer does **not** multiply or convert FE: energy is transferred 1 FE to 1 FE, and total stored energy is conserved.

## 3. Distribution and network planning

M28 deliberately preserves the proven M22 path for ordinary cables:

- each cable independently performs at most one pull and one push per server tick;
- generators are sources only and computers are destinations only;
- per-block round-robin cursors share multiple sources and destinations;
- NeoForge `EnergyHandlerUtil.move` transactions prevent duplication or loss when a transfer cannot complete;
- weak source/destination references suppress immediate same-game-tick backflow, but expire on the next game tick so a later partition or cable rearrangement cannot strand energy forever.

When a cable or one of its adjacent endpoints is a transformer, the adapter uses the JDK `EnergyNetwork` planner for that bounded local endpoint graph. The planner:

- validates compatible voltage tiers and rejects cycles;
- processes nodes deterministically in topological order;
- rotates outgoing links for fair sharing;
- enforces per-node input/output budgets and per-link limits;
- is bounded by 64 nodes, 256 links, and 256 transfer operations per tick.

The planned moves are then executed through the existing NeoForge transactional energy handlers. Actual moved amounts, rather than planned amounts, are used for transfer state and diagnostics. There is no central server energy registry, no full-world scan every tick, and no second VM or execution engine.

`EnergyNetworkResult.transferred()` is a **link-operation total**, not a unique-energy total. For example, 5 FE crossing two transformer hops reports 10 transferred operation-FE while only 5 FE changes location. Block-entity diagnostics report the larger of inbound and outbound throughput for the local block, avoiding double-counting a simple pull-and-push.

## 4. Diagnostics

Right-clicking an energy cable, transformer, or renewable generator sends a server-authoritative chat diagnostic containing:

- stored energy and capacity;
- generation rate where applicable;
- local transfer rate;
- consumption rate where applicable;
- network state (`IDLE`, `ACTIVE`, `BUFFERED`, `GENERATING`, `DISCHARGING`, `BUFFER_FULL`, `ENVIRONMENT_UNAVAILABLE`, or `PERSISTENCE_INVALID`);
- an `OVERLOADED` marker when a full buffer cannot accept the requested generation/transfer.

Blocks that do not directly consume energy report a consumption rate of zero. The existing battery status and computer terminal energy display remain available. These are local block diagnostics, not a claim of precise whole-grid metering; NeoForge's transactional handler API does not expose a commit hook for every possible external consumer.

## 5. Persistence and synchronization

Existing generator, cable, battery, transformer, and computer energy buffers use the existing block-entity `ValueInput`/`ValueOutput` NBT mechanisms. Renewable generators additionally persist a bounded `RenewableState` record containing stored FE, the deterministic generation tick, and the last actual generation. The record is encoded as a 32-byte `RGS1` record with CRC32 and stored as an NBT int array.

Malformed, corrupt, negative, or out-of-range renewable state is reset safely and marks the generator `PERSISTENCE_INVALID`; its energy capability is suppressed instead of trusting corrupt state. The `PersistenceValid` NBT marker preserves that disabled state across subsequent saves. Renewable block entities request client synchronization at a bounded 20-tick interval. Transient planner state, weak handler references, and transfer cursors are not persisted.

## 6. Security and resource boundaries

- Energy changes occur only on the server through registered NeoForge capabilities.
- No host filesystem, process, arbitrary network, reflection, or Java host access is introduced.
- Environmental sampling is local and bounded; unloaded positions are treated as unavailable rather than loaded.
- Planner allocations and transfer operations are capped as described above.
- Existing capability and hardware-profile checks remain authoritative.

## 7. Tests and verification

The M28 tests cover solar day/night/sky/rain behavior, wind exposure and deterministic gusts, hydro placement and flow, multiple generators and consumers, conservation, capacity/rate limits, transformer tier bridging and incompatibility, cycle/overload detection, partitions, fair sharing, backflow expiration, renewable-state corruption, NBT representation, and the existing M22 energy tests.

Useful verification commands are:

```bash
CI=true ./gradlew test --no-daemon --rerun-tasks
CI=true ./gradlew clean build --no-daemon --rerun-tasks
```

See `docs/integration/neoforge.md` for integration status and limitations.

## 8. Concise in-game test procedure

1. Place a solar panel in open sky during the day and right-click it; generation should be nonzero. At night or under a roof/full rain it should fall to zero or the documented reduced rate.
2. Place a wind turbine in an exposed position during rain/thunder and compare it with a sheltered turbine; output should vary with exposure and deterministic gusts.
3. Place a hydroelectric generator beside a water source, then remove the water or use an invalid placement; right-click diagnostics should show generation stopping.
4. Connect multiple generators and consumers with ordinary energy cables and observe deterministic sharing and conserved stored energy.
5. Place a transformer between compatible cable sections and verify transfer through it; direct incompatible-tier links are rejected by the planner contract.
6. Right-click cables, transformers, and generators to inspect stored energy, rates, network state, and overload markers.
7. Save and reload the world and confirm renewable buffers, generation ticks, and existing energy buffers are restored. No live verification is claimed from the sandbox test run.
