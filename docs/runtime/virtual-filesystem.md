# Computer virtual filesystem and shell

> **Status (M24 + Stage 10):** implemented in the JDK-only runtime and covered by filesystem, shell, protocol, PBC, PCDS reload, guest file API, security, and failure-injection tests. The NeoForge terminal integration compiles against Minecraft Java Edition 1.21.11 / NeoForge 21.11.48. No live Minecraft client or server launch has been performed for this milestone.

## 1. Architecture and isolation

`ComputerFileSystem` is a computer-owned virtual namespace backed by the existing `StorageBackend`. It does not use `java.io.File`, `java.nio.file.Path`, host processes, host sockets, reflection, or a second runtime. Each `ComputerBlockEntity` constructs its own filesystem over its own `ComputerStorageBackend`; records from one computer are never shared with another.

The existing storage contract remains the persistence boundary. Ordinary directories and files are represented by bounded records in the `data` namespace below `vfs/d/` and `vfs/f/`. Virtual path segments are UTF-8 encoded into the storage identifier alphabet, so spaces and other valid virtual names do not become host paths. `ComputerStorageBackend` continues to serialize these records in its existing version-1 `PCDS` payload inside block-entity NBT. No new NBT format or live VM/scheduler object serialization was added.

The root contains the reserved, implicitly available directories `/system`, `/programs`, `/data`, `/config`, and `/logs`. Reserved directories cannot be removed. Other directories are created explicitly with `mkdir`.

Guest file API paths are confined to `/data`. For isolation, the guest `/data` root of program `P` maps to the computer-owned `/data/programs/P` subtree. Other programs cannot address that subtree through the guest API. The shared `/data/programs` parent is storage metadata, not part of a program's private usage total.

## 2. Paths and errors

Shell virtual paths are absolute, normalized, host-independent strings. Repeated separators and `.` segments are normalized; `..` may move within the virtual root but an escape above `/` is rejected. Relative shell arguments are resolved against the server-side working directory. Backslashes, colons (including drive-letter paths), control characters, oversized paths/segments, and unrepresentable storage identifiers are rejected.

Guest API paths are stricter than shell paths: they must be canonical absolute virtual paths at `/data` or below it. Relative paths, empty/dot/dot-dot segments, repeated separators, backslashes, drive/UNC forms, null bytes, and other control characters are rejected before storage access. No host path is accepted or returned.

Operations return deterministic storage error codes including `INVALID_PATH`, `NOT_FOUND`, `ALREADY_EXISTS`, `NOT_A_DIRECTORY`, `IS_A_DIRECTORY`, `DIRECTORY_NOT_EMPTY`, `PERMISSION_DENIED`, `QUOTA_EXCEEDED`, `LIMIT_EXCEEDED`, `CONFLICT`, and `CORRUPT_RECORD`. A failed individual write validates before replacement and leaves the previous record intact when the backend rejects the write. Guest API errors are surfaced as structured `FILE_*` device errors and, where catchable, as guest `ValueError` or `PermissionError`; hard quota, capability, and adapter failures remain non-catchable.

## 3. Files, quotas, and programs

The filesystem supports directory creation/listing, file create/read/write/append/touch, rename, copy, delete, metadata, and quota queries. File sizes and writes are bounded by the computer's `StorageProfile`; whole-computer quota and record-count accounting remain in the existing storage backend. Directory records consume the same quota accounting as other records.

New VFS records use a flat `v1` + Base64URL encoding of the complete virtual path when it fits the existing bounded storage identifier. This avoids host directory/file collisions for nested directories. Legacy hierarchical `s...` records remain readable, listable, and updatable; duplicate old/new representations are rejected as corrupt. A direct child named `/programs/<programId>.pbc` maps to the existing `program/<programId>` record. Reads and writes use `ProgramRepository`, so PBC is decoded and verified before a program is published or executed. Existing `ProgramRepository` entries and Blueprint-compiled programs therefore appear in the same virtual `/programs` listing and remain executable through `ComputerRuntime` and the existing VM. Program IDs remain subject to the existing `ProgramId` rules; nested program IDs are not introduced.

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


## 7. Guest file API (Stage 10)

The capability-gated `powerup.file` namespace is available through the normal `powerup` builtin and the existing compiler → PBC → verifier → VM → device bridge pipeline. It uses synchronous, bounded text I/O; it does not add bytecode, a PBC section, a second execution model, or asynchronous I/O.

```python
handle = powerup.file.open('/data/notes.txt', 'w+')
powerup.file.write(handle, 'hello')
powerup.file.seek(handle, 0)
text = powerup.file.read(handle, -1)
powerup.file.close(handle)
```

The operations are:

| Operation | Contract |
| --- | --- |
| `open(path, mode)` | Returns an opaque integer handle owned by the current scheduler task. |
| `read(handle, size)` | Returns UTF-8 text. `size = -1` reads all remaining code points; otherwise reads at most `size`. |
| `write(handle, text)` | Overwrites at the current position, or appends in append mode, and returns the number of input code points written. |
| `seek(handle, position)` | Sets a position from zero through the current content length and returns it. |
| `tell(handle)` | Returns the current code-point position. |
| `flush(handle)` | Validates the handle. Writes are already committed synchronously, so this is a no-op. |
| `close(handle)` | Closes the handle. Invalid or already-closed handles produce `ValueError`. |
| `exists(path)`, `list(path)`, `stat(path)` | Query existence, child names, or `{path, directory, size, generation}` metadata. |
| `mkdir(path)`, `remove(path)`, `removeDirectory(path)`, `rename(source, destination)` | Perform confined directory/file operations. The guest `/data` root cannot be removed or renamed. |

Supported modes are `r`, `w`, `a`, `r+`, `w+`, and `a+`. `r`/`r+` require an existing regular file. `w`/`w+` create or truncate. `a`/`a+` create if needed and always write at the end. `+` permits reading and writing; without it, the mode is read-only or write-only as appropriate. Positions are Unicode code-point indices, matching guest string indexing, not host byte offsets. The initial position is zero; append writes still go to the end. Seeking beyond the current content is rejected.

Each write reads the current bounded text, applies the edit, and commits through the existing generation-checked atomic storage protocol. A concurrent generation change produces `FILE_CONFLICT` instead of silently losing another writer's update. Handles are path-based: removing or renaming a file does not transfer an open handle to the new path; later operations on the old path fail, and create/append modes may recreate it.

There are at most 16 open handles per task, 1,000,000 code points per file/operation, and the existing `StorageProfile`, backend quota, record/list limits, and per-task `DeviceQuota` limits apply. Per-program subtree usage is checked against the adapter's device storage profile; the backend's whole-computer quota remains a separate hard limit. Handles are host-side task state, not guest object references, and are closed on task termination, session release, capability revocation, and computer-runtime shutdown. Checkpoints are rejected while any handle is open; handle state is never serialized.

The guest API currently supports deterministic UTF-8 text only. Binary buffers, asynchronous file I/O, host filesystem paths, Java file objects/descriptors, process execution, networking, and unrestricted host storage are not exposed. `ComputerDeviceAdapter` connects the API to the computer's `ComputerFileSystem`; `TestDeviceAdapter` provides the deterministic in-memory adapter. A future standalone or Minecraft storage adapter implements the same `StorageDeviceAdapter` methods while enforcing its own root confinement and quota policy. Live Minecraft client/server verification and asynchronous tick-budgeted host I/O remain deferred.
