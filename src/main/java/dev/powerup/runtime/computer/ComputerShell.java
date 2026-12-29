package dev.powerup.runtime.computer;

import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.robot.RobotProgramResult;
import dev.powerup.runtime.computer.os.ComputerOperatingSystem;
import dev.powerup.runtime.computer.os.OsBuiltinPackageProvider;
import dev.powerup.runtime.computer.os.OsPackage;
import dev.powerup.runtime.computer.os.OsPackageCodec;
import dev.powerup.runtime.computer.os.OsPackageStore;
import dev.powerup.runtime.network.NetworkNodeInfo;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageQuota;
import dev.powerup.runtime.storage.VirtualEntry;
import dev.powerup.runtime.storage.VirtualPath;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class ComputerShell {
    public static final int MAX_COMMAND_CHARS = 1_024;
    public static final int MAX_ARGUMENTS = 16;
    public static final int MAX_OUTPUT_LINES = 32;
    public static final int MAX_LINE_CHARS = 512;

    private final ComputerFileSystem files;
    private final ComputerOperatingSystem operatingSystem;
    private final Supplier<ComputerNetworkService> networkServices;
    private final Supplier<RobotComputerService> robotServices;

    public ComputerShell(ComputerFileSystem files) {
        this(files, null, null);
    }

    public ComputerShell(ComputerFileSystem files, ComputerOperatingSystem operatingSystem) {
        this(files, operatingSystem, null);
    }

    public ComputerShell(ComputerFileSystem files, ComputerOperatingSystem operatingSystem,
                         Supplier<ComputerNetworkService> networkServices) {
        this(files, operatingSystem, networkServices, null);
    }

    public ComputerShell(ComputerFileSystem files, ComputerOperatingSystem operatingSystem,
                         Supplier<ComputerNetworkService> networkServices,
                         Supplier<RobotComputerService> robotServices) {
        this.files = Objects.requireNonNull(files, "files");
        this.operatingSystem = operatingSystem;
        this.networkServices = networkServices;
        this.robotServices = robotServices;
    }

    public Result execute(String command, String workingDirectory) {
        return execute(command, workingDirectory, null);
    }

    public Result execute(String command, String workingDirectory, UUID owner) {
        final VirtualPath cwd;
        try {
            cwd = VirtualPath.parse(workingDirectory);
        } catch (RuntimeException error) {
            return failure("INVALID_PATH", "Invalid working directory", "/");
        }
        try {
            List<String> arguments = parse(command);
            if (arguments.isEmpty()) {
                return new Result(true, cwd.value(), List.of(), false, "OK");
            }
            String name = arguments.getFirst();
            List<String> args = arguments.subList(1, arguments.size());
            return switch (name) {
                case "help" -> help(cwd, args);
                case "pwd" -> pwd(cwd, args);
                case "ls" -> ls(cwd, args);
                case "cd" -> cd(cwd, args);
                case "mkdir" -> mkdir(cwd, args);
                case "touch" -> touch(cwd, args);
                case "cat" -> cat(cwd, args);
                case "write" -> write(cwd, args, false);
                case "append" -> write(cwd, args, true);
                case "rm" -> rm(cwd, args);
                case "rmdir" -> rmdir(cwd, args);
                case "mv" -> mv(cwd, args);
                case "cp" -> cp(cwd, args);
                case "df" -> df(cwd, args);
                case "stat" -> stat(cwd, args);
                case "clear" -> clear(cwd, args);
                case "os" -> os(cwd, args);
                case "net" -> net(cwd, args);
                case "robot" -> robot(cwd, args, owner);
                default -> throw new ShellException("UNKNOWN_COMMAND", "Unsupported shell command");
            };
        } catch (ShellException error) {
            return failure(error.code(), error.getMessage(), cwd.value());
        } catch (StorageException error) {
            return failure(error.code(), "The virtual filesystem rejected the request", cwd.value());
        } catch (IllegalArgumentException error) {
            return failure("INVALID_PATH", "Invalid virtual path or shell argument", cwd.value());
        } catch (RuntimeException error) {
            return failure("SHELL_ERROR", "The shell request could not be completed", cwd.value());
        }
    }

    private Result help(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 0);
        Output output = new Output();
        output.add("help pwd ls cd mkdir touch cat write append rm rmdir mv cp df stat clear os net robot");
        output.add("Paths are virtual and server-side. Quote paths containing spaces. Use os help or net help for services.");
        return new Result(true, cwd.value(), output.lines(), false, "OK");
    }

    private Result pwd(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 0);
        return new Result(true, cwd.value(), List.of(cwd.value()), false, "OK");
    }

    private Result ls(VirtualPath cwd, List<String> args) throws ShellException {
        requireMaxCount(args, 1);
        VirtualPath path = args.isEmpty() ? cwd : resolve(cwd, args.getFirst());
        Output output = new Output();
        for (VirtualEntry entry : files.list(path.value())) {
            output.add(entry.name() + (entry.directory() ? "/" : ""));
        }
        return new Result(true, cwd.value(), output.lines(), false, "OK");
    }

    private Result cd(VirtualPath cwd, List<String> args) throws ShellException {
        requireMaxCount(args, 1);
        VirtualPath destination = args.isEmpty() ? VirtualPath.root() : resolve(cwd, args.getFirst());
        if (!files.stat(destination.value()).directory()) {
            throw new ShellException("NOT_A_DIRECTORY", "Virtual path is not a directory");
        }
        return new Result(true, destination.value(), List.of(), false, "OK");
    }

    private Result mkdir(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        files.createDirectory(resolve(cwd, args.getFirst()).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result touch(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        files.touch(resolve(cwd, args.getFirst()).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result cat(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        byte[] bytes = files.read(resolve(cwd, args.getFirst()).value());
        final String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException error) {
            throw new ShellException("BINARY_FILE", "File is not bounded UTF-8 text");
        }
        Output output = new Output();
        if (!text.isEmpty()) {
            for (String line : text.split("\\n", -1)) {
                output.add(line);
            }
        }
        return new Result(true, cwd.value(), output.lines(), false, "OK");
    }

    private Result write(VirtualPath cwd, List<String> args, boolean append) throws ShellException {
        if (args.size() < 2) {
            throw new ShellException("INVALID_ARGUMENTS", "write and append require a path and text");
        }
        String path = resolve(cwd, args.getFirst()).value();
        byte[] payload = String.join(" ", args.subList(1, args.size())).getBytes(StandardCharsets.UTF_8);
        if (append) {
            files.append(path, payload);
        } else {
            files.write(path, payload);
        }
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result rm(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        files.deleteFile(resolve(cwd, args.getFirst()).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result rmdir(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        files.deleteDirectory(resolve(cwd, args.getFirst()).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result mv(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 2);
        files.rename(resolve(cwd, args.get(0)).value(), resolve(cwd, args.get(1)).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result cp(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 2);
        files.copy(resolve(cwd, args.get(0)).value(), resolve(cwd, args.get(1)).value());
        return new Result(true, cwd.value(), List.of(), false, "OK");
    }

    private Result df(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 0);
        StorageQuota quota = files.quota();
        return new Result(true, cwd.value(), List.of("used=" + quota.usedBytes() + " quota=" + quota.quotaBytes()
                + " records=" + quota.recordCount() + "/" + quota.maxRecords()), false, "OK");
    }

    private Result stat(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 1);
        VirtualEntry entry = files.stat(resolve(cwd, args.getFirst()).value());
        return new Result(true, cwd.value(), List.of((entry.directory() ? "directory" : "file") + " "
                + entry.path().value() + " size=" + entry.size() + " generation=" + entry.generation()), false, "OK");
    }

    private Result robot(VirtualPath cwd, List<String> args, UUID owner) throws ShellException {
        RobotComputerService service = robotServices == null ? null : robotServices.get();
        if (service == null) {
            throw new ShellException("ROBOT_UNAVAILABLE", "Robot services are unavailable on this computer");
        }
        if (owner == null) {
            throw new ShellException("OWNER_REQUIRED", "An authenticated terminal owner is required");
        }
        if (args.isEmpty()) {
            return osResult(cwd, List.of("robot list assign start stop pause resume status"));
        }
        String action = args.getFirst();
        List<String> rest = args.subList(1, args.size());
        try {
            return switch (action) {
                case "list" -> {
                    requireCount(rest, 0);
                    List<String> robots = service.list(owner);
                    if (robots.isEmpty()) {
                        yield osResult(cwd, List.of("robots=0"));
                    }
                    yield osResult(cwd, robots);
                }
                case "assign" -> {
                    requireCount(rest, 2);
                    RobotProgramResult result = service.assign(owner, rest.get(0), rest.get(1));
                    if (!result.success()) {
                        throw new ShellException(result.code(), result.diagnostic());
                    }
                    yield osResult(cwd, List.of("assigned=" + rest.get(0) + " program=" + rest.get(1)));
                }
                case "start", "stop", "pause", "resume", "status" -> {
                    requireCount(rest, 1);
                    RobotProgramResult result = switch (action) {
                        case "start" -> service.start(owner, rest.getFirst());
                        case "stop" -> service.stop(owner, rest.getFirst());
                        case "pause" -> service.pause(owner, rest.getFirst());
                        case "resume" -> service.resume(owner, rest.getFirst());
                        default -> service.status(owner, rest.getFirst());
                    };
                    if (!result.success()) {
                        throw new ShellException(result.code(), result.diagnostic());
                    }
                    yield osResult(cwd, List.of(result.diagnostic()));
                }
                case "help" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, List.of("robot list assign start stop pause resume status"));
                }
                default -> throw new ShellException("UNKNOWN_ROBOT_COMMAND", "Unsupported robot shell command");
            };
        } catch (RuntimeException error) {
            throw new ShellException("ROBOT_ERROR", "The robot request was rejected");
        }
    }

    private Result net(VirtualPath cwd, List<String> args) throws ShellException {
        ComputerNetworkService service = networkServices == null ? null : networkServices.get();
        if (service == null) {
            throw new ShellException("NETWORK_UNAVAILABLE", "Wired networking is not available on this computer");
        }
        if (args.isEmpty()) {
            return osResult(cwd, service.status());
        }
        String action = args.getFirst();
        List<String> rest = args.subList(1, args.size());
        try {
            return switch (action) {
                case "help" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, List.of("net status address scan pending"));
                }
                case "status" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, service.status());
                }
                case "address" -> {
                    requireCount(rest, 0);
                    String address = service.address();
                    yield osResult(cwd, List.of("address=" + (address.isEmpty() ? "none" : address)));
                }
                case "scan" -> {
                    requireCount(rest, 0);
                    Output output = new Output();
                    List<NetworkNodeInfo> nodes = service.scan();
                    if (nodes.isEmpty()) {
                        output.add("nodes=0");
                    } else {
                        for (NetworkNodeInfo node : nodes) {
                            output.add("node=" + node.nodeId().value() + " address=" + node.address().value());
                        }
                    }
                    yield osResult(cwd, output.lines());
                }
                case "pending" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, List.of("pending=" + service.pending()));
                }
                default -> throw new ShellException("UNKNOWN_NET_COMMAND", "Unsupported network shell command");
            };
        } catch (RuntimeException error) {
            throw new ShellException("NETWORK_ERROR", "The network diagnostic request was rejected");
        }
    }

    private Result os(VirtualPath cwd, List<String> args) throws ShellException {
        if (operatingSystem == null) {
            throw new ShellException("OS_UNAVAILABLE", "Operating system services are unavailable");
        }
        if (args.isEmpty()) {
            return osResult(cwd, operatingSystem.services().status());
        }
        String action = args.getFirst();
        List<String> rest = args.subList(1, args.size());
        try {
            return switch (action) {
                case "help" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, List.of("os info version status inspect files programs storage validate install upgrade uninstall recover reboot shutdown restart launch",
                            "builtin package: os install builtin:powerup-basic"));
                }
                case "info" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().systemInfo());
                }
                case "version" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().version());
                }
                case "status" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().status());
                }
                case "files" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().fileInfo());
                }
                case "programs" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().programInfo());
                }
                case "storage" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, operatingSystem.services().storageInfo());
                }
                case "inspect" -> {
                    requireCount(rest, 0);
                    yield osResult(cwd, inspectOs());
                }
                case "validate" -> {
                    requireCount(rest, 1);
                    OsPackage pkg = readPackage(cwd, rest.getFirst());
                    operatingSystem.validate(pkg);
                    yield osResult(cwd, List.of("valid=" + pkg.manifest().osId()));
                }
                case "install", "upgrade" -> {
                    requireCount(rest, 1);
                    String reference = rest.getFirst();
                    final OsPackage installed;
                    if (OsBuiltinPackageProvider.isBuiltinReference(reference)) {
                        installed = action.equals("install") ? operatingSystem.installBuiltin(reference)
                                : operatingSystem.upgradeBuiltin(reference);
                    } else {
                        OsPackage pkg = readPackage(cwd, reference);
                        installed = action.equals("install") ? operatingSystem.install(pkg)
                                : operatingSystem.upgrade(pkg);
                    }
                    yield osResult(cwd, List.of("installed=" + installed.manifest().osId() + " version="
                            + installed.manifest().version()));
                }
                case "uninstall" -> {
                    requireCount(rest, 0);
                    operatingSystem.uninstall();
                    yield osResult(cwd, List.of("uninstalled"));
                }
                case "recover" -> {
                    requireCount(rest, 0);
                    OsPackage recovered = operatingSystem.recover();
                    yield osResult(cwd, List.of("recovered=" + recovered.manifest().osId()));
                }
                case "reboot" -> {
                    requireCount(rest, 0);
                    operatingSystem.reboot();
                    yield osResult(cwd, List.of("reboot=requested"));
                }
                case "shutdown" -> {
                    requireCount(rest, 0);
                    ComputerRuntimeResult result = operatingSystem.shutdown();
                    if (!result.isSuccess()) {
                        throw new ShellException(result.code(), "The OS shutdown request was rejected");
                    }
                    yield osResult(cwd, List.of("shutdown=requested"));
                }
                case "restart" -> {
                    requireCount(rest, 0);
                    ComputerRuntimeResult result = operatingSystem.restart();
                    if (!result.isSuccess()) {
                        throw new ShellException(result.code(), "The OS restart request was rejected");
                    }
                    yield osResult(cwd, List.of("restart=requested"));
                }
                case "launch" -> {
                    requireCount(rest, 0);
                    ComputerRuntimeResult result = operatingSystem.launchApplication();
                    if (!result.isSuccess()) {
                        throw new ShellException(result.code(), "The OS application launch was rejected");
                    }
                    yield osResult(cwd, List.of("launch=OK"));
                }
                default -> throw new ShellException("UNKNOWN_OS_COMMAND", "Unsupported OS shell command");
            };
        } catch (StorageException error) {
            throw new ShellException(error.code(), "The OS request was rejected");
        }
    }

    private List<String> inspectOs() {
        OsPackageStore.Inspection inspection = operatingSystem.inspect();
        List<String> result = new ArrayList<>();
        result.add("active-error=" + (inspection.activeError() == null ? "none" : inspection.activeError()));
        OsPackageStore.ActiveDescriptor active = inspection.active();
        if (active == null || !active.present()) {
            result.add("active=none");
        } else if (!active.active()) {
            result.add("active=inactive");
        } else {
            result.add("active=slot" + active.slot() + " sequence=" + active.sequence());
        }
        for (OsPackageStore.SlotInfo slot : inspection.slots()) {
            StringBuilder line = new StringBuilder("slot").append(slot.slot()).append('=');
            if (!slot.present()) {
                line.append("missing");
            } else if (!slot.valid()) {
                line.append(slot.error());
            } else {
                line.append("valid");
                if (slot.pkg() != null) {
                    line.append(" id=").append(slot.pkg().manifest().osId())
                            .append(" version=").append(slot.pkg().manifest().version());
                }
            }
            result.add(line.toString());
        }
        return List.copyOf(result);
    }

    private OsPackage readPackage(VirtualPath cwd, String path) throws ShellException {
        if (OsBuiltinPackageProvider.isBuiltinReference(path)) {
            return operatingSystem.loadBuiltin(path);
        }
        final VirtualPath virtual;
        try {
            virtual = OsPackageStore.validatePackagePath(resolve(cwd, path).value());
        } catch (IllegalArgumentException error) {
            throw new ShellException("INVALID_PATH", "Invalid OS package path");
        }
        try {
            return OsPackageCodec.decode(files.read(virtual.value()));
        } catch (StorageException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new ShellException("INVALID_OS_PACKAGE", "OS package decoding failed");
        }
    }

    private static Result osResult(VirtualPath cwd, List<String> lines) {
        return new Result(true, cwd.value(), lines, false, "OK");
    }

    private Result clear(VirtualPath cwd, List<String> args) throws ShellException {
        requireCount(args, 0);
        return new Result(true, cwd.value(), List.of(), true, "OK");
    }

    private static VirtualPath resolve(VirtualPath cwd, String path) {
        return VirtualPath.resolve(cwd, path);
    }

    private static void requireCount(List<String> args, int count) throws ShellException {
        if (args.size() != count) {
            throw new ShellException("INVALID_ARGUMENTS", "Wrong number of shell arguments");
        }
    }

    private static void requireMaxCount(List<String> args, int count) throws ShellException {
        if (args.size() > count) {
            throw new ShellException("INVALID_ARGUMENTS", "Too many shell arguments");
        }
    }

    private static List<String> parse(String command) throws ShellException {
        if (command == null || command.isEmpty() || command.length() > MAX_COMMAND_CHARS) {
            throw new ShellException("INVALID_COMMAND", "Shell command is empty or too long");
        }
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        char quote = 0;
        boolean escaped = false;
        boolean started = false;
        for (int index = 0; index < command.length(); index++) {
            char character = command.charAt(index);
            if (character == '\n' || character == '\r') {
                throw new ShellException("INVALID_COMMAND", "Command chaining is not allowed");
            }
            if (escaped) {
                current.append(character);
                escaped = false;
                started = true;
                continue;
            }
            if (character == '\\') {
                escaped = true;
                started = true;
                continue;
            }
            if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                } else {
                    current.append(character);
                }
                started = true;
                continue;
            }
            if (character == '\'' || character == '"') {
                quote = character;
                started = true;
                continue;
            }
            if (Character.isWhitespace(character)) {
                if (started) {
                    result.add(current.toString());
                    current.setLength(0);
                    started = false;
                }
                continue;
            }
            if (character == ';' || character == '&' || character == '|' || character == '<' || character == '>'
                    || character == '`' || character == '$') {
                throw new ShellException("INVALID_COMMAND", "Shell chaining and redirection are not allowed");
            }
            current.append(character);
            started = true;
        }
        if (escaped || quote != 0) {
            throw new ShellException("INVALID_COMMAND", "Unterminated shell quote or escape");
        }
        if (started) {
            result.add(current.toString());
        }
        if (result.size() > MAX_ARGUMENTS) {
            throw new ShellException("INVALID_ARGUMENTS", "Too many shell arguments");
        }
        return List.copyOf(result);
    }

    private static Result failure(String code, String message, String cwd) {
        String safeCode = code == null || code.isBlank() ? "SHELL_ERROR" : cleanLine(code);
        if (safeCode.length() > 64) {
            safeCode = safeCode.substring(0, 64);
        }
        String safeMessage = message == null || message.isBlank() ? "Shell request failed" : message;
        return new Result(false, cwd, List.of(("ERROR " + safeCode + ": " + safeMessage)), false, safeCode);
    }

    public record Result(boolean success, String workingDirectory, List<String> output, boolean clearScreen,
                         String code) {
        public Result {
            VirtualPath.parse(workingDirectory);
            if (output == null || output.size() > MAX_OUTPUT_LINES || code == null || code.length() > 64) {
                throw new IllegalArgumentException("Invalid shell result");
            }
            output = output.stream().map(ComputerShell::cleanLine).toList();
        }
    }

    private static String cleanLine(String line) {
        if (line == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(Math.min(line.length(), MAX_LINE_CHARS));
        for (int index = 0; index < line.length() && result.length() < MAX_LINE_CHARS; index++) {
            char character = line.charAt(index);
            result.append(Character.isISOControl(character) ? ' ' : character);
        }
        return result.toString();
    }

    private static final class Output {
        private final List<String> lines = new ArrayList<>();

        private void add(String line) {
            if (lines.size() == MAX_OUTPUT_LINES) {
                lines.set(lines.size() - 1, "... output truncated ...");
                return;
            }
            lines.add(cleanLine(line));
        }

        private List<String> lines() {
            return List.copyOf(lines);
        }
    }

    private static final class ShellException extends Exception {
        private final String code;

        private ShellException(String code, String message) {
            super(message);
            this.code = code;
        }

        private String code() {
            return code;
        }
    }
}
