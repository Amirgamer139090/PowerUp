# Power Up! developer tools (Stage 13)

Stage 13 provides editor-independent language tooling on the host JDK. It does not start Minecraft,
NeoForge, a guest VM, or a second scheduler. The packages under `dev.powerup.tooling` are separate
from `dev.powerup.integration.neoforge` and do not import Minecraft classes.

## Architecture

- `dev.powerup.tooling.json` implements bounded JSON parsing and deterministic writing. It supports
  the JSON types used by LSP and DAP, including integer and floating-point numbers, Unicode escapes,
  duplicate-key rejection, depth limits, and input limits.
- `dev.powerup.tooling.lsp` implements Content-Length framing, UTF-16 LSP positions, document state,
  and the stdio language server.
- `dev.powerup.tooling.lang` runs the canonical lexer, parser, validator, name resolver, and compiler
  for static diagnostics and resolver-backed language services. It never executes guest code for
  diagnostics.
- `dev.powerup.tooling.dap` adapts an existing `VmExecutionSession` and `VmDebugger`. It does not
  create another VM, debugger, scheduler, or OS thread.
- `dev.powerup.tooling.cli` provides static checking, safe formatting output, and version reporting.

## Build and run

Requirements: Java 21. From the repository root:

```bash
./gradlew build
./gradlew languageServer
```

`languageServer` reads LSP frames from stdin and writes only protocol frames to stdout. Logs and
protocol errors are written to stderr. An editor can use this as its server command:

```json
{
  "command": "./gradlew",
  "args": ["languageServer"],
  "cwd": "/path/to/PowerUp"
}
```

The DAP adapter is embedded by a host that already owns a VM session:

```java
DapAdapter adapter = new DapAdapter(session, null, "main");
adapter.run(System.in, System.out, System.err);
```

The third argument is the root module/source name used when the VM does not expose one in a frame.
The adapter does not provide a standalone guest runtime or a Minecraft-specific UI.

## Developer CLI

```bash
./gradlew powerupTools -PtoolArgs="version"
./gradlew powerupTools -PtoolArgs="check path/to/program.pu"
./gradlew powerupTools -PtoolArgs="check-json path/to/program.pu"
./gradlew powerupTools -PtoolArgs="format path/to/program.pu"
```

- `version` / `--version` prints the tooling version.
- `check` runs lexer, parser, validation, resolution, and available compiler diagnostics without
  executing the program. Human-readable diagnostics go to stdout.
- `check-json` emits a JSON array with file, line, column, severity, code, and message.
- `format` writes safely formatted source to stdout and never rewrites the input file.

Exit codes are deterministic: `0` for success or a valid check, `1` for source diagnostics or an
unsafe format request, and `2` for usage, I/O, or tooling errors.

## LSP capabilities

The server advertises LSP 3.17-style capabilities for:

- initialization, capability negotiation, shutdown, and exit;
- open, incremental/full change, save, and close notifications for up to 64 documents;
- version checking, stale-update rejection, UTF-16 incremental edits, CRLF preservation, and
  supplementary-character positions;
- lexical, parser, validation, resolution, and safely available compiler diagnostics, published as
  `textDocument/publishDiagnostics` and cleared on close or when valid;
- deterministic completion for keywords, built-ins, visible resolver symbols, standard-library
  modules/exports, and open workspace modules/exports;
- definition and references using resolver symbol IDs;
- current-document rename with identifier validation and shadowing-aware edits;
- document symbols and workspace symbols from open documents;
- hover and function signature help from resolver/function metadata;
- conservative whole-document formatting.

Imported definitions and member completion use AST import declarations and exported symbols from
other **open** documents. If multiple workspace documents match a module, no location is guessed.
Cross-document rename is refused whenever more than one document is open; this prevents an unsafe or
incomplete workspace rewrite. Workspace scanning of arbitrary disk files is deliberately not
performed.

The formatter only removes trailing spaces/tabs outside comments and ensures a final newline. It
returns malformed source unchanged. It does not reindent code, format ranges, or attempt to preserve
semantics through AST rewriting. Comment lines and string contents are preserved. Formatting is
idempotent.

No fake type inference, documentation, conditional breakpoints, or unsupported LSP success responses
are provided. Related-information fields are omitted because the existing diagnostic records do not
carry them. Diagnostics are capped at 256 entries with an explicit `DIAGNOSTIC_LIMIT` entry when
truncated.

## DAP subset

The adapter supports `initialize`, `launch`/`attach`, `configurationDone`, `setBreakpoints`,
`continue`, `pause`, `next`, `stepIn`, `stepOut`, `stackTrace`, `scopes`, `variables`, `threads`, and
`disconnect`. Unsupported requests return DAP error responses.

Breakpoints use the existing module-aware debugger, including imported modules. DAP marks a
breakpoint verified only after at least one instruction resolves; pending imports and non-executable
lines include an explanatory message. Conditional breakpoints are rejected. DAP source names or path
basenames are used only as module identifiers;
host paths are not read or returned. Stack frames, scopes, and variables are bounded read-only
snapshots. Scalar and collection values are rendered without exposing host object references.

`threads` represents the root guest task and scheduler guest tasks, not operating-system threads.
Stopped events attempt to identify the active guest task by matching retained frames. Pause is
cooperative: it requests a stop at the next instruction boundary and the stop is emitted by the next
drive operation. Variables for suspended non-current tasks are rejected with an explicit limitation
rather than fabricated data. Unknown source locations remain unknown instead of inventing lines.

Disconnect detaches the debugger and clears adapter references. Terminated sessions are released;
an active session remains owned by the host that supplied it.

## Limits and security

| Resource | Bound |
| --- | --- |
| JSON input / framed message | 1,000,000 characters / bytes |
| Frame header | 8,192 bytes |
| Open documents | 64 |
| Document text | 512 KiB (UTF-16 code units) |
| Diagnostics / completion items | 256 each |
| References / document symbols / workspace symbols | 512 / 256 / 256 |
| DAP inspection handles | 1,024 |
| DAP stack frames per response | 64 |
| VM debugger limits | Existing `VmDebugLimits` defaults and host overrides |

The LSP server does not read workspace files or guest capabilities. The CLI reads only the explicit
host-provided source path. DAP inspection is read-only and does not evaluate guest expressions or
expose host filesystem, network, process, secret, or unrestricted object access. No Java threads are
added to the guest scheduler.

## Known limitations

- Workspace intelligence is limited to open documents; there is no background filesystem indexer.
- Cross-document references/rename and arbitrary package-symbol documentation are not implemented.
- Standard-library completion uses metadata obtainable from the existing standard-module compiler;
  undiscoverable native exports are omitted rather than invented.
- The formatter is intentionally whitespace-only and is not a full pretty-printer.
- DAP suspended-task variable inspection and asynchronous preemptive pause are explicit limitations.
- Stage 14 standalone guest execution is outside this layer.
