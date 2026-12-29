# M40 visual polish and UI/UX report

> **Status (M40):** presentation milestone. The existing terminal and Blueprint
> editor screens were already built on a coherent dark industrial design; the
> audit confirmed this by inspection and documented it as a design system. Two
> genuine defects were found and fixed (terminal header text overflow; duplicated
> block item models with vanilla textures), and a complete set of original
> 16×16 pixel textures replaced all vanilla look-alike assets. **No graphical
> client was available in this environment**: every rendering claim below is
> verified by code inspection and automated geometry/resource tests, and the
> visual result must be confirmed manually (checklist updated).

## 1. UI inventory (Phase 1)

| Surface | Implementation | Findings |
| --- | --- | --- |
| Computer terminal + source editor | `ComputerTerminalScreen` (1054 lines) | Coherent dark design, state colors, syntax palette, `drawFit` overflow handling. **One layout defect**: header panel 54 px tall but the Energy/CPU/RAM line draws at y=51 with a 9 px font (rows 51–59) — 6 rows spilled outside the header. |
| Blueprint editor | `BlueprintEditorScreen` + canvas renderer/input (2100+ lines) | Structured layout via `BlueprintEditorLayout`; category node colors, pin colors, selected/hovered states, valid/invalid wire colors. No defect found by inspection. |
| Robot assembly station | Chat-message interaction (no screen) | Player-driven item insertion; underlying `RobotAssembly` runtime unit-tested; player interaction remains manual. |
| Computer/robot/energy/network/sensor feedback | In-world diagnostics via interaction messages + terminal sync | Consistent messaging; no screen changes needed. |
| Blocks and items | 14 block models, 27 item models | **Two defects**: all models referenced vanilla Minecraft textures (no original assets), and 8 block item models were standalone `cube_all` duplicates instead of parenting the block model (asset duplication, inconsistent inventory/world appearance). |
| Translations | `en_us.json` (45 keys) | Complete for all 27 creative tab entries, but coverage was not automatically tested. |

## 2. Design system (Phase 2)

Created [`docs/ui-design-system.md`](ui-design-system.md) documenting the tokens
actually used by the screens and the new textures: surface colors, text hierarchy,
state/accent colors, syntax palette, Blueprint node category colors, texture
palette, layout patterns (margins, line heights, overflow handling), and reusable
patterns (state color + text, panel nesting, tier trim). No rendering code was
restructured to introduce the system — the existing palettes were already
coherent and were documented rather than changed.

## 3. Changes (Phases 3–6)

### 3.1 Terminal header overflow fix

- **Defect:** header panel `fill(0, 0, width, 54)` but the Energy/CPU/RAM line
  draws at y=51 with font height 9 → rows 54–59 rendered outside the header
  panel in both terminal and source modes.
- **Fix:** header height raised to 62 px (extracted as the package-private
  constant `HEADER_HEIGHT`); the next content row (cwd line at y=75, source
  panel at y=136) is unaffected.
- **Regression test:** `ComputerTerminalScreenLayoutTest` asserts the header
  height contains the lowest header text row (≥ 60 px).
- **File:** `ComputerTerminalScreen.java` (+2/−1).

### 3.2 Original texture set (28 textures)

- **Defect:** every block and component item used vanilla Minecraft textures
  (`iron_block`, `furnace_front`, …) — the mod had no original visual identity
  and blocks were visually indistinguishable from vanilla.
- **Fix:** 28 original 16×16 pixel textures generated with a coherent
  industrial palette (dark slate casings, energy yellow, screen green, water
  blue, fire orange): 14 block textures (`textures/block/`) and 14 component
  item textures (`textures/item/`). All block models now reference
  `powerup:block/<name>`; all component item models reference
  `powerup:item/<name>`. Original assets only; no third-party assets copied.
- **Files:** 28 new PNGs + 28 updated model JSONs.

### 3.3 Block item model deduplication

- **Defect:** 8 block item models (`battery`, `coal_generator`, `energy_cable`,
  `hydroelectric_generator`, `network_cable`, `solar_panel`, `transformer`,
  `wind_turbine`) were standalone `cube_all` copies with their own vanilla
  textures instead of parenting the block model — duplicated assets and
  divergent inventory vs. world appearance.
- **Fix:** all 8 now use `{"parent": "powerup:block/<name>"}`, matching the 6
  already-correct block item models. Inventory and world appearances are now
  identical by construction.
- **Files:** 8 item model JSONs.

### 3.4 Automated coverage added

- `PowerUpTextureTest` (3 tests): every block model references its own
  existing valid 16×16 RGBA PNG; every component item model references its own
  valid PNG; every block item model parents its block model.
- `PowerUpCreativeTabTest.everyCreativeTabEntryHasAnEnglishName` (new test):
  every creative tab entry has an English translation.
- `ComputerTerminalScreenLayoutTest` (1 test): header geometry regression.

## 4. Screens deliberately not changed (Phases 3–5)

- **Blueprint editor**: layout, colors, and states inspected and found
  coherent and consistent with the design system; changing rendering without
  graphical verification ability would risk regressions for no measured
  benefit. Graph semantics and the graph→AST→PBC pipeline untouched.
- **Assembly station**: no screen exists (chat-message interaction by design);
  the assembly runtime logic is unit-tested; player interaction is on the
  manual checklist.
- No gameplay, balance, language, or runtime changes were made.

## 5. Verification status (honest)

- **Automated:** all new tests pass (texture integrity, model references, lang
  coverage, header geometry); full unit + integration suites pass (§6).
- **Graphical client:** **not performed** — no graphical client is available in
  this environment (CI runs only NeoForge's headless self-test). Every visual
  claim in this report is from code inspection and automated resource/geometry
  tests. The updated `docs/manual-testing-checklist.md` contains a dedicated
  visual verification section for the project owner.

## 6. Validation results (all executed)

| Suite | Result |
| --- | --- |
| Unit tests | **729 tests, 0 failures** (724 + 5 new: 3 texture + 1 lang + 1 layout) |
| Robot integration | **135 PASS / 0 FAIL** |
| M37 matrix write / read | **27 PASS / 4 PASS** |
| M38 energy systems | **11 PASS / 0 FAIL** |
| JSON validation | **124 files, 0 invalid** (M40 changed 22 existing model JSONs and added no new JSON files; textures are PNGs) |
| Clean build + JAR | successful; JAR inspected (§7) |
| CI | run after push |

## 7. Release JAR integrity

- `build/libs/powerup-0.1.0-alpha.1.jar`, 1,558,675 bytes,
  SHA-256 `fc0ff49821786b35c94bc0ea839e51d64b2174bb891bb680b48d26b312d5272f`.
- Zero test/harness classes; all 28 original textures packaged under
  `assets/powerup/textures/`; `authors="TheAGX"`; version `0.1.0-alpha.1`
  unchanged; no new dependencies.

## 8. Remaining visual limitations

- Texture art is simple original pixel art (flat shapes, no shading); it is
  intentionally Vanilla-compatible but not detailed artwork.
- Screen rendering (terminal, Blueprint editor) could not be visually verified
  without a graphical client; layout correctness is verified geometrically.
- The assembly station has no dedicated screen; its interaction feedback is
  chat-based by design.
- **Release blocker (unchanged, owner action required):** MIT license declared
  with no LICENSE file and no verified copyright holder.

## 9. Manual verification

See the updated [manual-testing-checklist.md](manual-testing-checklist.md) —
new "Visual and rendering checks (M40)" section covering textures, the terminal
header fix, narrow-window behavior, and Blueprint editor states.
