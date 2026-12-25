package dev.powerup.standalone;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

public final class ProgramSource {
    public enum Kind {
        SOURCE,
        PBC
    }

    private static final Pattern MODULE_NAME = Pattern.compile(
            "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
    private final String moduleName;
    private final Kind kind;
    private final String source;
    private final byte[] pbc;

    private ProgramSource(String moduleName, Kind kind, String source, byte[] pbc) {
        this.moduleName = validateModuleName(moduleName);
        this.kind = Objects.requireNonNull(kind, "kind");
        this.source = source;
        this.pbc = pbc == null ? null : pbc.clone();
        if (kind == Kind.SOURCE && source == null || kind == Kind.PBC && pbc == null) {
            throw new IllegalArgumentException("Program payload is missing");
        }
    }

    public static ProgramSource source(String moduleName, String source) {
        return new ProgramSource(moduleName, Kind.SOURCE, Objects.requireNonNull(source, "source"), null);
    }

    public static ProgramSource ofSource(String moduleName, String source) {
        return source(moduleName, source);
    }

    public static ProgramSource fromSource(String moduleName, String source) {
        return source(moduleName, source);
    }

    public static ProgramSource pbc(String moduleName, byte[] pbc) {
        return new ProgramSource(moduleName, Kind.PBC, null, Objects.requireNonNull(pbc, "pbc"));
    }

    public static ProgramSource ofPbc(String moduleName, byte[] pbc) {
        return pbc(moduleName, pbc);
    }

    public static ProgramSource fromPbc(String moduleName, byte[] pbc) {
        return pbc(moduleName, pbc);
    }

    private static String validateModuleName(String moduleName) {
        Objects.requireNonNull(moduleName, "moduleName");
        if (moduleName.length() > 255 || !MODULE_NAME.matcher(moduleName).matches()) {
            throw new IllegalArgumentException("Invalid module name: " + moduleName);
        }
        return moduleName;
    }

    public String moduleName() {
        return moduleName;
    }

    public Kind kind() {
        return kind;
    }

    public boolean isPbc() {
        return kind == Kind.PBC;
    }

    public String source() {
        return source;
    }

    public Optional<String> sourceText() {
        return Optional.ofNullable(source);
    }

    public byte[] pbc() {
        return pbc == null ? null : pbc.clone();
    }

    public Optional<byte[]> pbcBytes() {
        return pbc == null ? Optional.empty() : Optional.of(pbc.clone());
    }

    public byte[] bytes() {
        return kind == Kind.SOURCE ? source.getBytes(StandardCharsets.UTF_8) : pbc.clone();
    }

    public long sizeBytes() {
        return kind == Kind.SOURCE ? source.getBytes(StandardCharsets.UTF_8).length : pbc.length;
    }

    public ProgramSource withModuleName(String newModuleName) {
        return kind == Kind.SOURCE ? source(newModuleName, source) : pbc(newModuleName, pbc);
    }
}
