package dev.powerup.tooling.cli;

import dev.powerup.language.SourceText;
import dev.powerup.standalone.CapabilityPolicy;
import dev.powerup.standalone.HostServices;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.standalone.ProgramSource;
import dev.powerup.standalone.RuntimeConfiguration;
import dev.powerup.standalone.RuntimeLimits;
import dev.powerup.standalone.RuntimeResult;
import dev.powerup.standalone.StandaloneRuntime;
import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lang.LanguageService;
import dev.powerup.tooling.lang.SourceFormatter;
import dev.powerup.tooling.lang.ToolDiagnostic;
import dev.powerup.runtime.vm.VmDiagnostic;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PowerUpTools {
    public static final String VERSION = "0.1.0-alpha.1";
    private static final long MAX_SOURCE_BYTES = 1_000_000;

    private PowerUpTools() {
    }

    public static void main(String[] args) {
        int result = run(args, System.out, System.err);
        if (result != 0) {
            System.exit(result);
        }
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && (args[0].equals("version") || args[0].equals("--version"))) {
            out.println("powerup-tooling " + VERSION);
            return 0;
        }
        if (args.length == 0) {
            usage(err);
            return 2;
        }
        try {
            return switch (args[0]) {
                case "check" -> check(args, out, err, false);
                case "check-json" -> check(args, out, err, true);
                case "format" -> format(args, out, err);
                case "run" -> runProgram(args, out, err);
                default -> {
                    usage(err);
                    yield 2;
                }
            };
        } catch (RuntimeException error) {
            err.println("powerup: " + error.getMessage());
            return 2;
        }
    }

    private static int check(String[] args, PrintStream out, PrintStream err, boolean json) {
        if (args.length != 2) {
            usage(err);
            return 2;
        }
        String path = args[1];
        String source = read(path);
        LanguageService.Analysis analysis = new LanguageService().analyze(path, source);
        if (json) {
            List<Object> diagnostics = new ArrayList<>();
            for (ToolDiagnostic diagnostic : analysis.diagnostics()) {
                SourceText.LineColumn position = SourceText.lineColumnAt(source, diagnostic.startOffset());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("file", path);
                item.put("line", position.line());
                item.put("column", position.column());
                item.put("severity", diagnostic.severity());
                item.put("code", diagnostic.code());
                item.put("message", diagnostic.message());
                diagnostics.add(item);
            }
            out.println(Json.stringify(diagnostics));
        } else {
            for (ToolDiagnostic diagnostic : analysis.diagnostics()) {
                SourceText.LineColumn position = SourceText.lineColumnAt(source, diagnostic.startOffset());
                out.println(path + ":" + position.line() + ":" + position.column() + ": error: "
                        + diagnostic.code() + ": " + diagnostic.message());
            }
        }
        return analysis.diagnostics().isEmpty() ? 0 : 1;
    }

    private static int format(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 2) {
            usage(err);
            return 2;
        }
        String path = args[1];
        String source = read(path);
        LanguageService.Analysis analysis = new LanguageService().analyze(path, source);
        if (!analysis.diagnostics().isEmpty()) {
            for (ToolDiagnostic diagnostic : analysis.diagnostics()) {
                err.println(path + ": " + diagnostic.code() + ": " + diagnostic.message());
            }
            return 1;
        }
        out.print(SourceFormatter.format(source));
        return 0;
    }

    private static int runProgram(String[] args, PrintStream out, PrintStream err) {
        RunOptions options = RunOptions.parse(args);
        if (options == null) {
            usage(err);
            return 2;
        }
        Path file = Path.of(options.file).toAbsolutePath().normalize();
        byte[] payload = readBounded(file, options.limits(), options.pbc);
        ProgramSource program = options.pbc ? ProgramSource.pbc(moduleName(file), payload)
                : ProgramSource.source(moduleName(file), decodeSource(payload));
        CapabilityPolicy capabilities = CapabilityPolicy.defaults();
        if (options.allowStdin) {
            capabilities = capabilities.with(CapabilityPolicy.Capability.STDIN);
        }
        if (options.allowStorage) {
            capabilities = capabilities.with(CapabilityPolicy.Capability.VIRTUAL_STORAGE);
        }
        if (options.allowEnvironment) {
            capabilities = capabilities.with(CapabilityPolicy.Capability.ENVIRONMENT);
        }
        if (options.hostRoot != null) {
            capabilities = capabilities.with(CapabilityPolicy.Capability.HOST_FILESYSTEM,
                    CapabilityPolicy.Capability.VIRTUAL_STORAGE);
        }
        Map<String, String> environment = options.allowEnvironment ? System.getenv() : Map.of();
        HostServices services = options.hostRoot == null
                ? new HostServices(System.in, out, err, new InMemoryStorageBackend(options.limits().toStorageProfile()),
                        options.limits(), environment, options.moduleRoot, false, true)
                : HostServices.fileBacked(options.hostRoot, options.moduleRoot, options.limits(), System.in, out, err, environment);
        RuntimeConfiguration configuration = RuntimeConfiguration.builder().limits(options.limits())
                .capabilities(capabilities).hostServices(services).sourceMaps(!options.noSourceMaps)
                .closeHostServices(true).build();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeResult result = runtime.execute(program);
            report(result, program.moduleName(), err);
            return result.exitCode();
        }
    }

    private static void report(RuntimeResult result, String moduleName, PrintStream err) {
        for (VmDiagnostic diagnostic : result.diagnostics()) {
            err.println("powerup: " + moduleName + ": " + diagnostic.code() + ": " + diagnostic.message());
        }
        if (result.traceback().isPresent()) {
            err.println(result.formattedTraceback());
        }
        if (result.status() == dev.powerup.runtime.vm.VmExecutionStatus.INTERNAL_ERROR) {
            err.println("powerup: host internal error");
        }
    }

    private static byte[] readBounded(Path file, RuntimeLimits limits, boolean pbc) {
        try {
            long maximum = pbc ? limits.maxPbcBytes() : limits.maxSourceBytes();
            if (Files.size(file) > maximum) {
                throw new IOException("Program file exceeds the configured size limit");
            }
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length > maximum) {
                throw new IOException("Program file exceeds the configured size limit");
            }
            return bytes;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read program file: " + file, error);
        }
    }

    private static String moduleName(Path file) {
        String name = file.getFileName().toString();
        int extension = name.lastIndexOf('.');
        if (extension > 0) {
            name = name.substring(0, extension);
        }
        return name.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*") ? name : "program";
    }

    private static String decodeSource(byte[] payload) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(payload)).toString();
        } catch (java.nio.charset.CharacterCodingException error) {
            throw new IllegalArgumentException("Program source is not valid UTF-8", error);
        }
    }

    private static String read(String path) {
        try {
            Path file = Path.of(path);
            if (Files.size(file) > MAX_SOURCE_BYTES) {
                throw new IOException("Source file is too large");
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read source file: " + path, error);
        }
    }

    private static void usage(PrintStream err) {
        err.println("usage: powerup-tools version | check <file.pu> | check-json <file.pu> | format <file.pu>"
                + " | run <file.pu|.pbc> [--pbc] [--allow-stdin] [--allow-virtual-storage]"
                + " [--allow-environment] [--host-root <path>] [--module-root <path>]"
                + " [--max-instructions <n>] [--max-output-bytes <n>] [--max-execution-ms <n>]");
    }

    private static final class RunOptions {
        private String file;
        private boolean pbc;
        private boolean allowStdin;
        private boolean allowStorage;
        private boolean allowEnvironment;
        private boolean noSourceMaps;
        private Path hostRoot;
        private Path moduleRoot;
        private RuntimeLimits.Builder limits = RuntimeLimits.builder();

        private RuntimeLimits limits() {
            return limits.build();
        }

        private static RunOptions parse(String[] args) {
            RunOptions options = new RunOptions();
            Path defaultModuleRoot = null;
            for (int index = 1; index < args.length; index++) {
                String argument = args[index];
                switch (argument) {
                    case "--pbc" -> options.pbc = true;
                    case "--allow-stdin" -> options.allowStdin = true;
                    case "--allow-virtual-storage" -> options.allowStorage = true;
                    case "--allow-environment" -> options.allowEnvironment = true;
                    case "--no-source-maps" -> options.noSourceMaps = true;
                    case "--host-root" -> options.hostRoot = Path.of(next(args, ++index, argument));
                    case "--module-root" -> options.moduleRoot = Path.of(next(args, ++index, argument));
                    case "--max-instructions" -> options.limits.maxInstructions(longValue(next(args, ++index, argument)));
                    case "--max-output-bytes" -> options.limits.maxOutputBytes(longValue(next(args, ++index, argument)));
                    case "--max-execution-ms" -> options.limits.maxExecutionMillis(longValue(next(args, ++index, argument)));
                    case "--max-source-bytes" -> options.limits.maxSourceBytes(longValue(next(args, ++index, argument)));
                    case "--max-pbc-bytes" -> options.limits.maxPbcBytes(longValue(next(args, ++index, argument)));
                    case "--max-memory-bytes" -> options.limits.maxMemoryBytes(longValue(next(args, ++index, argument)));
                    case "--max-storage-bytes" -> options.limits.maxStorageBytes(longValue(next(args, ++index, argument)));
                    default -> {
                        if (argument.startsWith("-") || options.file != null) {
                            return null;
                        }
                        options.file = argument;
                        defaultModuleRoot = Path.of(argument).toAbsolutePath().normalize().getParent();
                    }
                }
            }
            if (options.file == null) {
                return null;
            }
            if (options.moduleRoot == null) {
                options.moduleRoot = defaultModuleRoot;
            }
            options.limits.build();
            return options;
        }

        private static String next(String[] args, int index, String option) {
            if (index >= args.length) {
                throw new IllegalArgumentException("Missing value for " + option);
            }
            return args[index];
        }

        private static long longValue(String value) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Invalid numeric option: " + value);
            }
        }
    }
}
