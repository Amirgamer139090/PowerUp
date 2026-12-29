# Device balancing reference

> **Status (M35):** balancing review completed with measured and documented reasoning. No statistics, energy values, or recipes were changed: the review found the current parameters coherent across tiers and progression stages, and the milestone rules prohibit arbitrary stat changes. All values below are the current implemented values.

## 1. Robot hardware comparison

| Parameter | Basic | Advanced |
| --- | ---: | ---: |
| Chassis module slots | 4 | 6 |
| Chassis tool slots | 1 | 2 |
| Max module weight | 20 | 40 |
| Base durability | 100 | 250 |
| Max processor tier | 1 | 2 |
| Processor instruction budget | 1000 | 4000 |
| Battery capacity (with tier battery) | 2000 FE | 10000 FE |
| Battery max charge/discharge | 500 FE/t | 2000 FE/t |
| Chassis energy capacity cap | 5000 FE | 20000 FE |
| Movement energy cost | 5 FE | 5 FE |
| Turning energy cost | 1 FE | 1 FE |
| Move cooldown | 5 ticks | 5 ticks |
| Turn cooldown | 2 ticks | 2 ticks |

Sensor and wireless modules: basic tier range 32 blocks / 16 queued messages; advanced tier 128 blocks / 64 queued messages.

**Balance reasoning:** the advanced chassis roughly doubles capacity in every relevant dimension (slots, weight, durability, processor budget 4x, battery 5x) at diamond-and-gold recipe cost, while the basic robot remains useful early-game: a 2000 FE battery allows ~400 moves per charge at 5 FE per move, and basic modules craft from iron/copper/redstone. No tier makes another pointless: basic hardware is cheaper and sufficient for simple tasks; advanced hardware pays off for long-running automation. Movement and turning costs are identical across tiers, keeping behavior predictable.

## 2. Machine throughput reference

| Machine | Behavior | Cost |
| --- | --- | ---: |
| Processor / fabricator | 1 recipe step per tick at default speed (configurable 1..N) | 2–3 FE per step |
| `fabricate_torch` recipe | 1 coal + 1 stick → 4 torches in 5 ticks | 10 FE total |
| `stone_to_cobblestone` | 1 stone → 1 cobblestone in 4 ticks | 8 FE total |
| `iron_to_nuggets` | 1 iron ingot → 9 nuggets in 6 ticks | 18 FE total |
| Sorter | routes up to 8 items per tick | 1 FE per item |

**Balance reasoning:** machines are energy-cheap but throughput-bound, so manual play remains relevant at small scales while machines pay off at scale. Pausing with `INSUFFICIENT_ENERGY` (verified by integration test) makes energy starvation visible instead of silently dropping items.

## 3. Energy economy reference

| Device | Rate / capacity |
| --- | ---: |
| Coal generator | 8 FE/t while burning, 1000 FE buffer |
| Solar panel | up to 4 FE/t (daylight), 500 FE buffer |
| Wind turbine | up to 8 FE/t, 750 FE buffer |
| Hydroelectric generator | up to 12 FE/t, 1000 FE buffer |
| Battery | 1000 FE, 100 FE/t charge/discharge |
| Energy cable | 100 FE buffer, 10 FE/t transfer |
| Transformer | 200 FE buffer, 20 FE/t transfer |
| Computer | 10000 FE, 1000 FE/t transfer, ~1 FE/t while executing |

**Balance reasoning:** one coal generator (8 FE/t) sustains roughly eight executing computers; a full battery buffers ~50 s of one computer. Cable transfer (10 FE/t) exceeds single-generator output, so cables never bottleneck one generator. Renewal progression is coherent: coal early, hydroelectric (prismarine) mid, solar/wind late, each without fuel cost. No conversion losses are applied beyond transfer limits.

## 4. Recipe and progression review

All 27 creative-tab devices have survival recipes with recipe-unlock advancements (M34). Review result:

- **No circular dependencies**: every ingredient is a vanilla obtainable item; Power Up! items never appear as ingredients of other Power Up! recipes.
- **Progression curve**: coal/iron/copper → computer and early energy → gold/redstone → machines and basic robot parts → diamonds → advanced tiers. Advanced components require diamonds and are not early-game obtainable.
- **No shapeless ingredient conflicts** (validated by `PowerUpRecipeTest`).
- **No recipe changes made**: the M34 conflict fixes (ingredient multisets) already resolved the only duplication issues found.

## 5. Known balancing limitations

- Energy network planning is bounded at 64 nodes per network; larger energy webs are not fully planned (documented bound, no device breakage).
- Robot durability currently has no active wear mechanic in normal operation; it is tracked and persisted but not consumed by movement.
- Balance values are design targets verified by integration tests for correctness, not by extended survival playtesting; manual gameplay tuning may still be needed.
