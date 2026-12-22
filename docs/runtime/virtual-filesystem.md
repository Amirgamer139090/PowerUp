# Computer virtual filesystem and shell

> **Status (M24):** implemented in the JDK-only runtime and covered by filesystem, shell, protocol, PBC, and PCDS reload tests. The NeoForge terminal integration compiles against Minecraft Java Edition 1.21.11 / NeoForge 21.11.48. No live Minecraft client or server launch has been performed for this milestone.

## 1. Architecture and isolation

`ComputerFileSystem` is a computer-owned virtual namespace backed by the existing `StorageBackend`. It does not use `java.io.File`, `java.nio.file.Path`, host processes, host sockets, reflection, or a second runtime. Each `ComputerBlockEntity` constructs its own filesystem over its own `ComputerStorageBackend`; records from one computer are never shared with another.

The existing storage contract remains the persistence boundary. Ordinary directories and files are represented by bounded records in the `data` namespace below `vfs/d/` and `vfs/f/`. Virtual path segments are UTF-8 encoded into the storage identifier alphabet, so spaces and other valid virtual names do not become host paths. `ComputerStorageBackend` continues to serialize these records in its existing version-1 `PCDS` payload inside block-entity NBT. No new NBT format or live VM/scheduler object serialization was added.

The root contains the reserved, implicitly available directories `/system`, `/programs`, `/data`, `/config`, and `/logs`. Reserved directories cannot be removed. Other directories are created explicitly with `mkdir`.

## 2. Paths and errors

Virtual paths are absolute, normalized, host-independent strings. Repeated separators and `.` segments are normalized; `..` may move within the virtual root but an escape above `/` is rejected. Relative shell arguments are resolved against the server-side working directory. Backslashes, colons (including drive-letter paths), control characters, oversized paths/segments, and unrepresentable storage identifiers are rejected.

Operations return deterministic storage error codes including `INVALID_PATH`, `NOT_FOUND`, `ALREADY_EXISTS`, `NOT_A_DIRECTORY`, `IS_A_DIRECTORY`, `DIRECTORY_NOT_EMPTY`, `PERMISSION_DENIED`, `QUOTA_EXCEEDED`, `LIMIT_EXCEEDED`, `CONFLICT`, and `CORRUPT_RECORD`. A failed individual write validates before replacement and leaves the previous record intact when the backend rejects the write.

## 3. Files, quotas, and programs

The filesystem supports directory creation/listing, file create/read/write/append/touch, rename, copy, delete, metadata, and quota queries. File sizes and writes are bounded by the computer's `StorageProfile`; whole-computer quota and record-count accounting remain in the existing storage backend. Directory records consume the same quota accounting as other records.

A direct child named `/programs/<programId>.pbc` maps to the existing `program/<programId>` record. Reads and writes use `ProgramRepository`, so PBC is decoded and verified before a program is published or executed. Existing `ProgramRepository` entries and Blueprint-compiled programs therefore appear in the same virtual `/programs` listing and remain executable through `ComputerRuntime` and the existing VM. Program IDs remain subject to the existing `ProgramId` rules; nested program IDs are not introduced.

## 4. Shell

The server-side shell supports:

`help`, `pwd`, `ls`, `cd`, `mkdir`, `touch`, `cat`, `write`, `append`, `rm`, `rmdir`, `mv`, `cp`, `df`, `stat`, `clear`, `os`, and `net`. The `os` and `net` service contracts are documented in [the OS guide](operating-system.md) and [the wired-network guide](wired-network.md).

The parser supports single/double quotes, backslash escapes, and spaces in paths. Commands, argument counts, output lines, line lengths, and client history are bounded. Newlines, command chaining, redirection, command substitution, and host-command syntax are rejected; no host shell or process is invoked. `cat` accepts bounded UTF-8 text and reports binary input instead of dumping arbitrary bytes.

The terminal's command input, bounded history, scrollback, working directory, and storage usage are client presentation only. Shell requests use separate bounded `computer_shell_request` / `computer_shell_sync` payloads; the M23 terminal request and sync wire formats are unchanged.

## 5. Server validation and persistence

Every shell request is checked on the server for a loaded computer, stable device ID, block position, interaction distance, active terminal session, and editor ownership. The working directory is held in a bounded server-side per-player/per-computer session map, not trusted from the client. Filesystem mutations never accept client-provided quotas, record generations, device identities, or host paths.

Filesystem contents survive chunk unload/reload and world save/reload through the existing computer storage serialization. Corrupt storage is rejected by the existing CRC/version checks; malformed virtual records produce structured errors rather than host exception details. Multi-record rename/copy operations are deterministic but are not a single transaction across all records; individual record replacement remains generation- and quota-checked.

## 6. Deferred and verification limits

No source-code editor, shell scripting language, process execution, host filesystem access, cross-computer namespace sharing, or second program execution engine is included. Live Minecraft rendering, packet delivery, chunk unload/reload, and in-game command interaction still require a real client/server verification run.
