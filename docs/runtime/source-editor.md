# In-game source editor

> **Status (M25):** implemented at the runtime, protocol, and terminal-screen contract level. The editor uses the existing lexer, parser, AST, validator, name resolver, compiler, PBC verifier, `ComputerRuntime`, scheduler, and VM. No live Minecraft GUI session has been verified in this environment.

## 1. Source files and program association

Native source files use the `.pys` extension and must be direct children of `/programs`:

- `/programs/example.pys` is source text in strict UTF-8.
- `/programs/example.pbc` is the independently executable, verified PBC artifact for program ID `example`.
- The source filename without `.pys` must satisfy the existing `ProgramId` rules.

`SourceProgramManager` provides create, read, list, save, rename, delete, compile, and compiled-program loading operations over `ComputerFileSystem`; it does not create another filesystem or program repository. Source saves use revision-checked VFS writes. Compilation uses both the source revision and expected compiled-program revision, preventing stale requests from replacing newer files or artifacts.

Renaming or deleting a source file does not implicitly delete or rename its compiled PBC artifact. A compiled program remains independently executable until it is explicitly replaced or deleted through the existing program/filesystem workflows. Compilation requires the saved source; unsaved editor text is never silently compiled.

The editor limits are 16,384 UTF-16 code units and 65,536 UTF-8 bytes per source document, 32 source files per computer, 32 diagnostics, 32 output lines, and 64 undo snapshots. The filesystem's own record, quota, and hardware limits still apply. The source toolbar includes a client-only Clear action for diagnostics; leaving the editor with unsaved changes is blocked until they are saved or explicitly reloaded.

## 2. Editor and text model

The existing computer terminal has a source mode. It retains the shell, program selection, Run/Stop/Restart, Refresh, and Blueprint controls when source mode is exited. The source mode provides a file browser/path field, New, Save As, Rename, Delete, Reload, Save, Compile, Run, Stop, and Back controls.

`SourceEditorDocument` is a bounded client-side editing model with code-point-aware cursor movement, selection, insertion/deletion, multiline text, clipboard operations, and bounded undo/redo. Newlines are normalized to `\n`; isolated surrogate values and oversized documents are rejected. Unsaved changes are indicated with `*` and guard file switching, deletion, and reload. Reload requires a second confirmation click while dirty. Compile and Run require a saved document.

The canvas provides line numbers, syntax-colored spans, cursor visibility, vertical scrolling, and a combined scrollable diagnostics/output panel. Selection is available through keyboard selection and Shift-click; drag selection, horizontal scrolling, and advanced IDE features are not included in M25.

## 3. Lexer reuse and highlighting

`SourceHighlighter` calls the existing `Lexer` and uses its tokens and `SourceLocation` offsets. It does not introduce another parser or language grammar. Token categories cover keywords, identifiers, numeric and literal values, strings, operators, comments, and erroneous/incomplete input. Comment spans are derived from lexer token coverage so hashes inside strings are not treated as comments. Unterminated strings and incomplete delimiters produce resilient highlight spans instead of editor crashes. No lexer or token-position compatibility change was required.

## 4. Diagnostics and compilation

`SourceCompiler` explicitly runs and labels these stages:

1. `LEXER` — `Lexer` diagnostics.
2. `PARSER` — `Parser` diagnostics.
3. `VALIDATOR` — `Validator` diagnostics.
4. `RESOLVER` — `NameResolver` diagnostics.
5. `COMPILER` — existing AST-to-PBC compiler diagnostics.
6. `VERIFIER` — PBC verification and decode verification diagnostics.
7. `ENCODER` — PBC encoding diagnostics.

Diagnostics contain stage, stable code, message, source line, column, and offset, with deterministic ordering and a bounded count. Internal host exception details and stack traces are not sent to players.

The compiler uses the hardware-derived execution profile, including instruction, function-code, stack, and call-depth limits. Runtime execution continues to use the hardware memory and instruction budgets. Generated PBC is verified before encoding and decoded and verified again before publication. `ComputerFileSystem.publishProgram` delegates to `ProgramRepository` for validated storage and generation-checked replacement.

A failed compilation does not modify the previous PBC artifact or install a new runtime program. A successful compilation publishes the artifact and installs its verified module through `ComputerRuntime`; Run and Stop retain the M23 lifecycle, scheduler, and energy behavior. Source-generated and Blueprint-generated PBC therefore share the same execution path.

## 5. Networking and security

The separate bounded `computer_source_request` and `computer_source_sync` payloads preserve the M23 terminal and M24 shell protocols. Source text is included only for open/reload/create/rename/delete responses that need it, not for ordinary refreshes, saves, compiles, or run status.

Every request is checked on the server for computer identity, loaded state, block position, interaction distance, active terminal session, editor ownership, action, path, source size, and revisions. Compile and Run additionally reject active execution states. Run requires the expected compiled-program revision and power through the existing lifecycle. Source sessions are bounded and are removed on terminal close, player logout, chunk unload, and server shutdown.

Clients cannot publish PBC, execute code, grant capabilities, or mutate authoritative filesystem state directly. Diagnostics and runtime output are bounded and contain no host stack traces.

## 6. Verification and remaining limitations

Automated tests cover source CRUD and persistence, stale revisions, failed-compilation artifact preservation, Unicode editing and undo bounds, lexer-backed highlighting with incomplete input, frontend diagnostics, payload limits and round trips, hardware instruction limits, and execution of a source-compiled module through the real `ComputerRuntime`.

Still requiring live Minecraft testing: GUI layout at different window sizes, keyboard/mouse focus and clipboard behavior, packet delivery, world/chunk reload in-game, and the complete create → edit → save → compile → run → output workflow. Blueprint graph editing remains a separate existing feature; this milestone does not replace it or add a desktop OS.
