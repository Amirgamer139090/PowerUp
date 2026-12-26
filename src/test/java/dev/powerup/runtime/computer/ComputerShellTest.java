package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComputerShellTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void shellSupportsQuotedPathsAndFilesystemCommands() {
        ComputerShell shell = shell();
        assertTrue(shell.execute("mkdir /data/docs", "/").success());
        assertTrue(shell.execute("write /data/docs/\\ hello\\ world.txt hello", "/").success());
        ComputerShell.Result read = shell.execute("cat /data/docs/\\ hello\\ world.txt", "/");
        assertTrue(read.success());
        assertEquals("hello", read.output().getFirst());
        assertTrue(shell.execute("write /data/docs/\\ hello\\ world.txt 'hello world'", "/").success());
        assertEquals("hello world", shell.execute("cat /data/docs/\\ hello\\ world.txt", "/").output().getFirst());
        assertTrue(shell.execute("append /data/docs/\\ hello\\ world.txt '!'", "/").success());
        assertTrue(shell.execute("cp /data/docs/\\ hello\\ world.txt /data/copy.txt", "/").success());
        assertTrue(shell.execute("mv /data/copy.txt /data/moved.txt", "/").success());
        assertTrue(shell.execute("rm /data/moved.txt", "/").success());
        assertTrue(shell.execute("rmdir /data/docs", "/").success() == false);
        assertEquals("/data", shell.execute("cd /data", "/").workingDirectory());
        assertEquals("/data", shell.execute("pwd", "/data").output().getFirst());
        assertTrue(shell.execute("df", "/data").success());
        assertTrue(shell.execute("stat /data", "/").success());
        assertTrue(shell.execute("clear", "/data").clearScreen());
    }

    @Test
    void shellCoversTouchListingAndDirectoryRemoval() {
        ComputerShell shell = shell();
        assertTrue(shell.execute("help", "/").success());
        assertTrue(shell.execute("touch /data/empty.txt", "/").success());
        assertTrue(shell.execute("ls /data", "/").output().contains("empty.txt"));
        assertTrue(shell.execute("mkdir /data/empty-dir", "/").success());
        assertTrue(shell.execute("rmdir /data/empty-dir", "/").success());
        assertTrue(shell.execute("rm /data/empty.txt", "/").success());
        assertEquals("/", shell.execute("cd /", "/data").workingDirectory());
    }

    @Test
    void shellRejectsChainingMalformedInputAndTraversal() {
        ComputerShell shell = shell();
        for (String command : new String[] {"write /data/a x; rm /data/a", "write /data/a x && id",
                "cat /data/a | cat", "cat /data/a > /tmp/x", "cat /data/a\nid", "cat '/data/a"}) {
            ComputerShell.Result result = shell.execute(command, "/");
            assertFalse(result.success(), command);
        }
        assertFalse(shell.execute("cat ../../etc/passwd", "/").success());
        assertFalse(shell.execute("cat C:/Windows/win.ini", "/").success());
        assertFalse(shell.execute("unknown", "/").success());
        assertFalse(shell.execute("write /data/a", "/").success());
    }

    @Test
    void shellOutputAndArgumentsAreBounded() {
        ComputerShell shell = shell();
        assertFalse(shell.execute("help " + "x".repeat(ComputerShell.MAX_COMMAND_CHARS), "/").success());
        assertFalse(shell.execute("write /data/a " + "x".repeat(ComputerShell.MAX_COMMAND_CHARS), "/").success());
        ComputerShell.Result result = shell.execute("help", "/");
        assertTrue(result.output().size() <= ComputerShell.MAX_OUTPUT_LINES);
        assertTrue(result.output().stream().allMatch(line -> line.length() <= ComputerShell.MAX_LINE_CHARS));
    }

    private ComputerShell shell() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        return new ComputerShell(new ComputerFileSystem(backend, StorageProfile.defaults(),
                new ProgramRepository(backend, PbcVerificationProfile.defaults())));
    }
}
