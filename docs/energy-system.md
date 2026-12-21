# Power Up! energy system

> **Status (M22):** the platform-independent energy model (`EnergyStore`, `FuelValues`, `EnergyConstants`) and the first playable gameplay blocks (coal generator, energy cable, battery) are implemented. Computers integrate with the energy network through the existing NeoForge energy capability. NeoForge block entities use the NeoForge 21.11 transfer API (`SimpleEnergyHandler`, `EnergyHandler`, `Transaction`).

## 1. Energy unit and model

Energy is measured in abstract units (1 unit = 1 RF-equivalent). The platform-independent `EnergyStore` class provides:

- Bounded storage with a fixed capacity
- Per-operation input limit (`maxInput`)
- Per-operation output limit (`maxOutput`)
- Checked arithmetic: no negative energy, no capacity overflow
- Deterministic insert/extract returning the actually-transferred amount

All energy state is server-authoritative. Clients never modify energy directly.

## 2. Blocks

### Coal Generator (`powerup:coal_generator`)

- Consumes vanilla fuel items (coal, charcoal, coal block, planks, sticks, lava bucket)
- Burns fuel over time, producing energy at a fixed rate (8 energy/tick)
- Internal buffer: 1,000 energy capacity, 8 energy/tick max output
- Stops producing when the buffer is full or fuel is exhausted
- Right-click with a fuel item to insert it; right-click empty-handed to view status
- Exposes energy through `Capabilities.Energy.BLOCK` (output)
- Persists stored energy, burn progress, and current fuel

Fuel values:

| Fuel | Total energy | Burn ticks |
| --- | --- | --- |
| coal / charcoal | 8,000 | 800 |
| coal block | 72,000 | 7,200 |
| planks | 1,500 | 300 |
| stick | 500 | 100 |
| lava bucket | 80,000 | 8,000 |

### Energy Cable (`powerup:energy_cable`)

- Small internal buffer: 100 energy capacity, 10 energy/tick transfer
- On each server tick, extracts energy from adjacent energy providers and inserts into adjacent consumers
- Relays energy between adjacent cables, forming a chain
- Exposes energy through `Capabilities.Energy.BLOCK` (input and output)
- Persists buffered energy

Transfer model: each cable independently pulls from adjacent providers and pushes to adjacent consumers. Energy flows through cable chains with per-cable buffering. No global network graph is maintained; connections are discovered by adjacency at tick time.

### Battery (`powerup:battery`)

- Stores energy up to 10,000 capacity
- Accepts up to 100 energy/tick input, outputs up to 100 energy/tick
- Right-click to view stored energy and capacity
- Exposes energy through `Capabilities.Energy.BLOCK` (input and output)
- Persists stored energy

### Computer (`powerup:computer`)

- Existing computer block now connects to the energy network
- Consumes energy through the existing `ComputerEnergyHandler` (NeoForge capability)
- Stops or pauses when energy is insufficient, following the existing runtime contract
- Default hardware: 10,000 energy capacity, 1,000 energy/tick transfer

## 3. Energy flow

```text
Coal Generator → [extract 8/t] → Cable → [extract 10/t] → Cable → [extract 10/t] → Battery → [extract 100/t] → Computer
```

Each block independently attempts to extract from adjacent providers and insert into adjacent consumers during its server tick. The NeoForge `Transaction` API ensures atomic transfers: energy extracted from one block is inserted into the next within the same transaction, preventing duplication or loss.

## 4. Persistence

All energy state (generator buffer, cable buffer, battery buffer, computer buffer) is persisted through the existing `ValueInput`/`ValueOutput` NBT mechanism. On world reload, energy levels are restored from disk.

## 5. Known limitations

- Energy transfer is point-to-point via adjacency; there is no global power grid
- Cables do not have directional flow rules; energy may flow in any direction between adjacent blocks
- No chunk loading is forced; unloaded blocks simply do not tick
- Network traversal is bounded to immediate adjacency (6 directions per cable)
- In-game verification was not performed in this sandbox (Minecraft could not be launched)

## 6. Platform independence

The core energy model (`EnergyStore`, `FuelValues`, `EnergyConstants`) is JDK-only and platform-independent, located in `dev.powerup.runtime.energy`. NeoForge integration is an adapter layer in `dev.powerup.integration.neoforge`.
