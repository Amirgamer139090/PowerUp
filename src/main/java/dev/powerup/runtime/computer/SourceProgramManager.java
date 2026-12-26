package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.LoadedProgram;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.VirtualEntry;
import dev.powerup.runtime.storage.VirtualPath;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class SourceProgramManager {
    private static final VirtualPath PROGRAMS = VirtualPath.parse("/programs");
    private final ComputerFileSystem files;
    private final VmExecutionProfile executionProfile;

    public SourceProgramManager(ComputerFileSystem files) {
        this(files, ComputerHardwareProfile.defaults());
    }

    public SourceProgramManager(ComputerFileSystem files, ComputerHardwareProfile hardware) {
        this(files, (RuntimeHardwareProfile) hardware);
    }

    public SourceProgramManager(ComputerFileSystem files, RuntimeHardwareProfile hardware) {
        this.files = Objects.requireNonNull(files, "files");
        Objects.requireNonNull(hardware, "hardware");
        VmExecutionProfile base = hardware.toVmExecutionProfile();
        PbcVerificationProfile verification = base.verificationProfile();
        PbcLimits limits = PbcLimits.builder(verification.limits())
                .maxInstructions(Math.min(verification.limits().maxInstructions(), base.maxInstructions()))
                .maxFunctionCodeSize(Math.min(verification.limits().maxFunctionCodeSize(), base.maxInstructions()))
                .maxStack(Math.min(verification.limits().maxStack(), base.maxOperandStack()))
                .maxCallDepth(Math.min(verification.limits().maxCallDepth(), base.maxCallDepth()))
                .build();
        this.executionProfile = new VmExecutionProfile(verification.withLimits(limits), base.maxInstructions(),
                base.maxCallDepth(), base.maxOperandStack(), base.maxMemoryBytes(), base.maxCollectionElements(),
                base.maxCallArguments());
    }

    public List<SourceFileInfo> list() {
        List<SourceFileInfo> result = new ArrayList<>();
        for (VirtualEntry entry : files.list(PROGRAMS.value())) {
            if (entry.directory() || !entry.name().endsWith(".pys")) {
                continue;
            }
            result.add(info(entry.path().value()));
        }
        result.sort(Comparator.comparing(SourceFileInfo::path));
        if (result.size() > SourceEditorLimits.MAX_FILES) {
            throw new StorageException("LIMIT_EXCEEDED", "Too many source files");
        }
        return List.copyOf(result);
    }

    public SourceFileInfo info(String path) {
        VirtualPath source = sourcePath(path);
        VirtualEntry entry = files.stat(source.value());
        if (entry.directory()) {
            throw new StorageException("IS_A_DIRECTORY", "Source path is a directory");
        }
        return new SourceFileInfo(source.value(), programId(source), entry.size(), entry.generation(),
                compiledRevision(source));
    }

    public String read(String path) {
        VirtualPath source = sourcePath(path);
        byte[] bytes = files.read(source.value());
        if (bytes.length > SourceEditorLimits.MAX_SOURCE_BYTES) {
            throw new StorageException("LIMIT_EXCEEDED", "Source file exceeds the editor byte limit");
        }
        final String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException error) {
            throw new StorageException("INVALID_SOURCE", "Source file is not valid UTF-8");
        }
        try {
            SourceEditorLimits.validateSource(text);
        } catch (IllegalArgumentException error) {
            throw new StorageException("INVALID_SOURCE", "Source file exceeds the editor limits");
        }
        return text;
    }

    public long create(String path, String source) {
        VirtualPath destination = sourcePath(path);
        SourceEditorLimits.validateSource(source);
        List<VirtualEntry> entries = files.list(PROGRAMS.value());
        boolean exists = entries.stream().anyMatch(entry -> entry.path().equals(destination));
        long sourceFiles = entries.stream().filter(entry -> !entry.directory() && entry.name().endsWith(".pys")).count();
        if (!exists && sourceFiles >= SourceEditorLimits.MAX_FILES) {
            throw new StorageException("LIMIT_EXCEEDED", "Too many source files");
        }
        files.writeRevised(destination.value(), bytes(source), -1);
        return files.stat(destination.value()).generation();
    }

    public long save(String path, String source, long expectedRevision) {
        VirtualPath destination = sourcePath(path);
        SourceEditorLimits.validateSource(source);
        files.writeRevised(destination.value(), bytes(source), expectedRevision);
        return files.stat(destination.value()).generation();
    }

    public SourceFileInfo rename(String sourcePath, String destinationPath, long expectedRevision) {
        SourceFileInfo source = info(sourcePath);
        requireRevision(source.revision(), expectedRevision);
        VirtualPath destination = sourcePath(destinationPath);
        files.rename(source.path(), destination.value());
        return info(destination.value());
    }

    public void delete(String path, long expectedRevision) {
        SourceFileInfo source = info(path);
        requireRevision(source.revision(), expectedRevision);
        files.deleteFile(source.path());
    }

    public SourceCompilationResult compile(String path, long expectedSourceRevision, long expectedProgramRevision) {
        SourceFileInfo source = info(path);
        requireRevision(source.revision(), expectedSourceRevision);
        requireRevision(source.compiledRevision(), expectedProgramRevision);
        String sourceText = read(path);
        SourceCompilationResult compiled = SourceCompiler.compile(sourceText, source.programId(), executionProfile);
        if (!compiled.success()) {
            return SourceCompilationResult.failure(source.programId(), source.revision(), compiled.diagnostics());
        }
        long published = files.publishProgram(source.programId(), compiled.pbc(), expectedProgramRevision);
        return SourceCompilationResult.success(source.programId(), source.revision(), published, List.of(),
                compiled.module(), compiled.pbc());
    }

    public LoadedProgram loadCompiled(String path) {
        SourceFileInfo source = info(path);
        return files.loadProgram(source.programId());
    }

    public long compiledRevision(String path) {
        return compiledRevision(sourcePath(path));
    }

    private long compiledRevision(VirtualPath source) {
        String programId = programId(source);
        if (!files.programIds().contains(programId)) {
            return -1;
        }
        VirtualEntry compiled = files.stat("/programs/" + programId + ".pbc");
        if (compiled.directory()) {
            throw new StorageException("CORRUPT_RECORD", "Compiled program path is a directory");
        }
        return compiled.generation();
    }

    private static VirtualPath sourcePath(String path) {
        VirtualPath source = VirtualPath.parse(path);
        if (!PROGRAMS.equals(source.parent()) || !source.name().endsWith(".pys")) {
            throw new StorageException("INVALID_PATH", "Source files must be direct /programs/*.pys files");
        }
        programId(source);
        return source;
    }

    private static String programId(VirtualPath source) {
        String name = source.name();
        if (!name.endsWith(".pys") || name.length() == 4) {
            throw new StorageException("INVALID_PATH", "Invalid source file name");
        }
        try {
            return ProgramId.of(name.substring(0, name.length() - 4)).value();
        } catch (IllegalArgumentException error) {
            throw new StorageException("INVALID_PATH", "Invalid source program identifier");
        }
    }

    private static void requireRevision(long actual, long expected) {
        if (actual != expected) {
            throw new StorageException("CONFLICT", "Source or compiled program revision does not match");
        }
    }

    private static byte[] bytes(String source) {
        return source.getBytes(StandardCharsets.UTF_8);
    }
}
