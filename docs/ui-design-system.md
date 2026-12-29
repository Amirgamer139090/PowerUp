# Power Up! UI design system

> **Status (M40):** design tokens and reusable patterns documented from the
> existing screens and the new original texture set. The terminal and Blueprint
> editor already implement a coherent dark industrial aesthetic; this document
> records it so future UI work stays consistent. Rendering changes were
> verified by code inspection and automated layout/resource tests only — see
> the M40 report for the graphical-client verification status.

## 1. Visual direction

Vanilla Minecraft-compatible industrial computing aesthetic:

- Dark neutral panels, 1-pixel outlines, no gradients or glow effects.
- Subtle energy-inspired accents (yellow for energy, green for screens and
  success, blue for water and data, orange for fire and warnings).
- Pixel-compatible 16×16 original textures; no copied third-party assets.
- Text hierarchy through color value (bright primary, muted secondary), not
  through size changes — Minecraft's default font is used everywhere.

## 2. Color tokens

### 2.1 Screen surfaces (terminal and Blueprint editor)

| Token | Value | Usage |
| --- | --- | --- |
| `bg-root` | `#10151B` | Full-screen background fill |
| `bg-header` | `#1B222B` | Terminal header panel |
| `bg-panel` | `#171E26` | Output / context panels |
| `bg-canvas` | `#11161D` | Blueprint canvas and source editor |
| `bg-inset` | `#202833` | Blueprint inspector panel |
| `border-panel` | `#35404D` | Standard panel outline |
| `border-strong` | `#7E8D9E` | Emphasized panel outline |

### 2.2 Text

| Token | Value | Usage |
| --- | --- | --- |
| `text-primary` | `#E4EBF2` | Titles, node labels |
| `text-body` | `#D5DDE8` | Body text, editor text |
| `text-secondary` | `#B7C5D4`, `#9AAABD` | Metadata lines, hints |
| `text-muted` | `#607286`, `#70869A` | Line numbers, comments |

### 2.3 State and accent colors

| Token | Value | Usage |
| --- | --- | --- |
| `state-success` | `#80C998` / `#80E0B0` | Success, output lines, output pins |
| `state-error` | `#FFB0A0` / `#FF7070` | Errors, invalid connections |
| `state-selected` | `#FFD37A` | Selected nodes and rows |
| `state-hover` | `#B9E4FF` / `#D5E5F5` | Hovered nodes and rows |
| `accent-energy` | `#D9B45A` / `#F0D98A` | Energy lines, advanced tier trim |
| `accent-screen` | `#5FBF8F` / `#8FE0B0` | Computer screens |
| `accent-water` | `#4A90D9` / `#7AB8F0` | Water, network data lines |
| `accent-fire` | `#D97B3F` / `#F0A35E` | Generator fire |
| `accent-fabricator` | `#8A6FC0` | Fabricator machinery |

### 2.4 Syntax highlighting (source editor)

| Category | Value |
| --- | ---: |
| Keyword | `#C792EA` |
| Identifier | `#82AAFF` |
| Number | `#F78C6C` |
| String / literal | `#80C998` |
| Comment | `#70869A` |
| Operator | `#89DDFF` |
| Error | `#FFB0A0` |
| Default | `#D5DDE8` |

Only categories the language actually supports are highlighted; unsupported
syntax is never colored as if it were valid.

### 2.5 Blueprint node categories

| Category | Fill |
| --- | ---: |
| Constant | `#294B3A` |
| Math | `#303E5C` |
| Control flow | `#50334E` |
| Sequence | `#504526` |
| Logic | `#3B4650` |
| Device | `#2E4A5E` |

Pins: input `#80BFFF`, output `#80E0B0`. Wires: valid `#80E0B0`, invalid
`#FF7070`, pending target `#70B7FF`.

### 2.6 Texture palette (original 16×16 assets)

Dark slate casings `#23272E` / `#343A42` / `#4A525C`, near-black outlines
`#14171C`, off-white highlights `#C8CCD2`, plus the accent colors above.
All block textures are opaque; component item textures use transparency.

## 3. Layout patterns

- 8-pixel outer margins; panels drawn with `fill` + `renderOutline`.
- Default font line height 9 px; list rows use 12 px line height.
- Header panels must fully contain their lowest text row (regression-tested
  for the terminal: header height ≥ 60 px for the y=51 info line).
- Long text is truncated with the shared `drawFit` helper instead of
  overflowing panel bounds.
- Output and source areas use scissor clipping so content never draws over
  panels or the status bar.
- Blueprint editor uses the shared `BlueprintEditorLayout` for canvas,
  library, and inspector regions; inspector actions anchor to the canvas
  bottom edge.

## 4. Reusable patterns

- **Status line with state color + text**: state changes are always
  accompanied by text (state name, diagnostic, or message), never color alone.
- **Panel + outline + inset content**: consistent nesting depth of at most
  three visual layers.
- **Tier trim**: advanced hardware uses the energy-yellow accent on frames and
  caps; basic hardware uses light slate. Tier is readable without color alone
  because item names and models differ.
