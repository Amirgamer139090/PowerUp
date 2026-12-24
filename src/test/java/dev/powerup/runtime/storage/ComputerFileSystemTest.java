package dev.powerup.runtime.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.integration.neoforge.ComputerStorageBackend;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComputerFileSystemTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void pathsAreNormalizedAndHostTraversalIsRejected() {
        assertEquals("/data/a/file.txt", VirtualPath.parse("/data//./a/../a/file.txt").value());
        assertEquals("/data/file.txt", VirtualPath.resolve(VirtualPath.parse("/data"), "file.txt").value());
        assertEquals("/file.txt", VirtualPath.resolve(VirtualPath.parse("/data"), "../file.txt").value());
        assertEquals("/file.txt", VirtualPath.resolve(VirtualPath.root(), "file.txt").value());
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("//server/share/file"));
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("../../etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("relative/path"));
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("C:/Windows/file"));
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("/data/../.."));
        assertThrows(IllegalArgumentException.class, () -> VirtualPath.parse("/data\\file"));
    }

    @Test
    void filesDirectoriesCopyRenameAndPersistenceWork() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        files.createDirectory("/data/documents");
        files.write("/data/documents/hello world.txt", bytes("hello"));
        files.append("/data/documents/hello world.txt", bytes(" world"));
        assertArrayEquals(bytes("hello world"), files.read("/data/documents/hello world.txt"));
        files.createDirectory("/data/documents/nested");
        files.write("/data/documents/nested/deep.txt", bytes("deep"));
        assertArrayEquals(bytes("deep"), files.read("/data/documents/nested/deep.txt"));
        assertEquals("hello world.txt", files.list("/data/documents").getFirst().name());
        files.copy("/data/documents/hello world.txt", "/data/copy.txt");
        files.rename("/data/copy.txt", "/data/renamed.txt");
        assertArrayEquals(bytes("hello world"), files.read("/data/renamed.txt"));
        assertThrows(StorageException.class, () -> files.deleteDirectory("/data/documents"));

        ComputerStorageBackend serialized = new ComputerStorageBackend(StorageProfile.defaults());
        ComputerFileSystem original = files(serialized, StorageProfile.defaults());
        original.createDirectory("/data/docs");
        original.write("/data/docs/persisted.txt", bytes("persisted"));
        ComputerStorageBackend restored = ComputerStorageBackend.deserialize(serialized.serialize(),
                StorageProfile.defaults());
        ComputerFileSystem reloaded = files(restored, StorageProfile.defaults());
        assertArrayEquals(bytes("persisted"), reloaded.read("/data/docs/persisted.txt"));
        assertEquals("docs", reloaded.list("/data").getFirst().name());
    }

    @Test
    void legacyHierarchicalRecordsRemainReadableAndUpdatable() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        StorageIdentifier legacy = StorageIdentifier.of("data", "vfs/f/sZGF0YQ/" + encodeSegment("legacy.txt"));
        backend.write(legacy, bytes("old"));
        assertArrayEquals(bytes("old"), files.read("/data/legacy.txt"));
        assertEquals("legacy.txt", files.list("/data").stream().filter(entry -> !entry.directory())
                .findFirst().orElseThrow().name());
        files.write("/data/legacy.txt", bytes("new"));
        assertArrayEquals(bytes("new"), backend.read(legacy));
    }

    @Test
    void programFilesUseValidatedProgramRepositoryRecords() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        PbcModule module = module();
        byte[] encoded = PbcCodec.encode(module, PbcVerificationProfile.defaults()).bytesOrThrow();
        files.write("/programs/demo.pbc", encoded);
        assertEquals(List.of("demo"), files.programIds());
        assertArrayEquals(encoded, files.read("/programs/demo.pbc"));
        assertEquals("demo", files.loadProgram("demo").id().path());
        assertThrows(StorageException.class, () -> files.write("/programs/demo.pbc", bytes("not pbc")));
        assertArrayEquals(encoded, files.read("/programs/demo.pbc"));
        String longId = "a".repeat(64);
        files.write("/programs/" + longId + ".pbc", encoded);
        assertTrue(files.programIds().contains(longId));
        assertArrayEquals(encoded, files.read("/programs/" + longId + ".pbc"));
    }

    @Test
    void quotasAndFailedWritesPreserveExistingContent() {
        StorageProfile profile = new StorageProfile(128, 128, 128, 128, 128, 150, 16, 16);
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, profile);
        ComputerFileSystem files = files(backend, profile);
        files.write("/data/file.txt", new byte[80]);
        assertThrows(StorageException.class, () -> files.write("/data/other.txt", new byte[80]));
        assertEquals(80, files.read("/data/file.txt").length);
    }

    @Test
    void invalidWritesDoNotReplaceExistingFiles() {
        StorageProfile profile = new StorageProfile(128, 128, 128, 128, 128, 180, 16, 16);
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, profile);
        ComputerFileSystem files = files(backend, profile);
        files.write("/data/file.txt", bytes("original"));
        assertThrows(StorageException.class, () -> files.write("/data/file.txt", new byte[200]));
        assertArrayEquals(bytes("original"), files.read("/data/file.txt"));
        assertThrows(StorageException.class, () -> files.write("/data/missing/file.txt", bytes("x")));
        assertThrows(StorageException.class, () -> files.deleteDirectory("/data"));
    }

    @Test
    void computerNamespacesAreIsolated() {
        ComputerFileSystem first = files(new FileStorageBackend(temporaryDirectory.resolve("first")),
                StorageProfile.defaults());
        ComputerFileSystem second = files(new FileStorageBackend(temporaryDirectory.resolve("second")),
                StorageProfile.defaults());
        first.write("/data/private.txt", bytes("first"));
        assertThrows(StorageException.class, () -> second.read("/data/private.txt"));
        assertEquals(List.of("config", "data", "logs", "programs", "system"),
                first.list("/").stream().map(VirtualEntry::name).sorted().toList());
    }

    private static ComputerFileSystem files(StorageBackend backend, StorageProfile profile) {
        return new ComputerFileSystem(backend, profile, new ProgramRepository(backend, PbcVerificationProfile.defaults()));
    }

    private static PbcModule module() {
        String source = "def main():\n    return 1\n";
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static String encodeSegment(String segment) {
        return "s" + Base64.getUrlEncoder().withoutPadding().encodeToString(segment.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
