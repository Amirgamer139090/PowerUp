package dev.powerup.tooling.cli;

import dev.powerup.language.SourceText;
import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lang.LanguageService;
import dev.powerup.tooling.lang.SourceFormatter;
import dev.powerup.tooling.lang.ToolDiagnostic;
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
        err.println("usage: powerup-tools version | check <file.pu> | check-json <file.pu> | format <file.pu>");
    }
}
