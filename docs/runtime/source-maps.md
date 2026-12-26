# Source locations and source maps (Stage 12)

## Source-location conventions

`dev.powerup.language.SourceSpan` is the immutable source-span model. One convention is used
 everywhere:

- **Offsets** (`startOffset`/`endOffset`) are zero-based indices in **UTF-16 code units** into the
  source text, matching `java.lang.String` indexing and the lexer. The end offset is exclusive.
- **Lines and columns** are one-based. **Columns count Unicode code points**, not UTF-16 code
  units: a supplementary character occupies one column while consuming two offset units.
- `sourceId` identifies the source or module; `functionId` identifies the owning PBC function, or
  `-1` for module scope.
- `synthetic` marks compiler-generated or tool-generated provenance (for example generator-anchor
  instructions).

`dev.powerup.language.SourceText` provides the offset ↔ line/column conversions. Lines are
terminated by `\n`; a lone `\r` counts as an ordinary column character. Offsets that split a
surrogate pair are rejected. The pre-existing `SourceLocation` (offset/line/column) remains
unchanged for diagnostics; `SourceSpan.fromLocation` converts it to a zero-width span.

Spans are immutable values. Runtime code caches decoded maps per module view in immutable
`Optional<SourceMap>` entries; no mutable shared source metadata is overwritten by nested
compilation or execution.

## Source-map model

`dev.powerup.runtime.pbc.SourceMap` holds sorted, non-overlapping `SourceMapEntry` records connecting
bytecode instruction ranges (byte offsets into the PBC instruction stream) to source spans.

- `lookup(functionId, offset)` is a binary search and returns `Optional.empty()` for instructions
  without a direct source span. Release execution never depends on debug metadata.
- **Line-resolution policy for breakpoints:** an entry covers every line from `span.startLine()`
  through `span.endLine()` inclusive. `offsetsForLine` returns matching instruction offsets in
  ascending bytecode order; lines with no executable instructions return an empty list.

## Binary format and compatibility

`SourceMapCodec` implements the deterministic `PSM1` format: big-endian integers, UTF-8 strings,
canonical entry order, no padding. Encoding the same map twice yields identical bytes.

Decoding strictly rejects wrong magic, unsupported versions or flags, truncated records, trailing
bytes, invalid UTF-8, invalid spans, overlapping ranges, and metadata exceeding `SourceMapLimits`
(defaults: 100,000 entries, 1,000,000 bytes). Decoding complexity is linear and bounded.

The map travels in the generic **optional PBC section** mechanism as section `0x0108`
(`PbcModule.SECTION_SOURCE_MAP`, flags `2`, element count `0`):

- **PBC V1 and V2 decoding and semantics are unchanged.** Modules without the section decode and
  execute exactly as before, and existing opcode IDs and operands are never reinterpreted.
- `PbcSourceMaps.attach` / `extract` / `strip` manage the section. Attach and strip rebuild the
  section directory in canonical order with contiguous offsets, as required by `PbcVerifier`.
  Every entry is validated against the instruction stream: the function must exist, the range must
  lie inside the function's code range, and both boundaries must be instruction boundaries.
- `PbcSourceMaps.strip` produces release artifacts without debug metadata; execution is unaffected.

## Development versus release metadata

`CompilerOptions.sourceMaps` controls emission and defaults to **false**, so existing compilation
output, fingerprints, and release artifacts are byte-for-byte unchanged. Debug and development
builds opt in with `CompilerOptions.defaultsWithSourceMaps(sourceId)`; the emitted section is
deterministic and can be stripped for release with `PbcSourceMaps.strip`.

Compiler-emitted spans reference the source construct that produced each instruction. Parser-lowered
comprehension and lambda nodes, compiler-generated control flow and function/class plumbing,
exception setup/cleanup, omitted slice bounds, and generator anchors are marked `synthetic` while
retaining their original source locations. User-authored expressions remain non-synthetic, including
when they occur inside generated constructs. Other AST producers can explicitly provide generated-node
metadata; tool-generated maps may also set `synthetic` directly.

Malformed stored metadata never breaks execution: the VM falls back to offset-only locations when
a module's source map cannot be decoded, while the codec and `PbcSourceMaps` APIs themselves remain
strict and raise `SourceMapException`.
