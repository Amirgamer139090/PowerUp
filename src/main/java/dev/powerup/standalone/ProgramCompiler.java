package dev.powerup.standalone;

import dev.powerup.compiler.CompilationDiagnostic;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.NameResolver;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.language.ResolutionResult;
import dev.powerup.language.ValidationResult;
import dev.powerup.language.Validator;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcDiagnostic;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class ProgramCompiler {
    private ProgramCompiler() {
    }

    public static SourceCompilationResult compile(ProgramSource program, RuntimeLimits limits, boolean sourceMaps) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(limits, "limits");
        String programId = program.moduleName();
        VmExecutionProfile profile = limits.toVmExecutionProfile();
        if (program.sizeBytes() > (program.isPbc() ? limits.maxPbcBytes() : limits.maxSourceBytes())) {
            return failure(programId, program.isPbc() ? SourceDiagnostic.Stage.VERIFIER : SourceDiagnostic.Stage.LEXER,
                    program.isPbc() ? "PBC_LIMIT_EXCEEDED" : "SOURCE_LIMIT_EXCEEDED",
                    program.isPbc() ? "PBC exceeds the configured size limit" : "Source exceeds the configured size limit");
        }
        if (program.isPbc()) {
            return compilePbc(program, programId, profile);
        }
        return compileSource(program, programId, profile, sourceMaps);
    }

    private static SourceCompilationResult compileSource(ProgramSource program, String programId,
                                                          VmExecutionProfile profile, boolean sourceMaps) {
        SourceDiagnostic.Stage stage = SourceDiagnostic.Stage.LEXER;
        try {
            String source = program.source();
            validateSource(source);
            LexerResult lexed;
            try {
                lexed = Lexer.lex(source);
            } catch (RuntimeException error) {
                return failure(programId, stage, List.of(new SourceDiagnostic(stage, "LEXER_FAILURE",
                        "The lexer could not scan this source", 1, 1, 0)));
            }
            if (lexed.hasErrors()) {
                return failure(programId, stage, lexical(lexed.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.PARSER;
            ParseResult parsed;
            try {
                parsed = Parser.parse(lexed.tokens());
            } catch (RuntimeException error) {
                return failure(programId, stage, List.of(new SourceDiagnostic(stage, "PARSER_FAILURE",
                        "The parser could not read this source", 1, 1, 0)));
            }
            if (parsed.hasErrors()) {
                return failure(programId, stage, parser(parsed.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.VALIDATOR;
            ValidationResult validation = Validator.validate(parsed.program());
            if (validation.hasErrors()) {
                return failure(programId, stage, validation(validation.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.RESOLVER;
            ResolutionResult resolution = NameResolver.resolve(parsed.program(), BuiltinRegistry.defaults());
            if (resolution.hasErrors()) {
                return failure(programId, stage, resolution(resolution.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.COMPILER;
            CompilerOptions options = new CompilerOptions(BuiltinRegistry.defaults(), profile.verificationProfile(),
                    64, sourceMaps, programId);
            CompilationResult compiled = Compiler.compile(parsed.program(), options);
            if (!compiled.isSuccess()) {
                return failure(programId, stage, compilation(compiled.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.VERIFIER;
            PbcVerificationResult verification = PbcVerifier.verify(compiled.moduleOrThrow(), profile.verificationProfile());
            if (!verification.isValid()) {
                return failure(programId, stage, pbc(verification.diagnostics()));
            }
            stage = SourceDiagnostic.Stage.ENCODER;
            PbcEncodingResult encoded = PbcCodec.encode(compiled.moduleOrThrow(), profile.verificationProfile());
            if (!encoded.isSuccess()) {
                return failure(programId, stage, pbc(encoded.diagnostics()));
            }
            byte[] bytes = encoded.bytesOrThrow();
            PbcDecodingResult decoded = PbcCodec.decode(bytes, profile.verificationProfile());
            if (!decoded.isSuccess()) {
                return failure(programId, SourceDiagnostic.Stage.VERIFIER, pbc(decoded.diagnostics()));
            }
            return SourceCompilationResult.success(programId, -1, -1, List.of(), decoded.moduleOrThrow(), bytes);
        } catch (RuntimeException error) {
            return failure(programId, stage, List.of(new SourceDiagnostic(stage, "COMPILATION_FAILURE",
                    "Compilation failed without exposing host details", 1, 1, 0)));
        }
    }

    private static SourceCompilationResult compilePbc(ProgramSource program, String programId,
                                                       VmExecutionProfile profile) {
        try {
            PbcDecodingResult decoded = PbcCodec.decode(program.pbc(), profile.verificationProfile());
            if (!decoded.isSuccess()) {
                return failure(programId, SourceDiagnostic.Stage.VERIFIER, pbc(decoded.diagnostics()));
            }
            return SourceCompilationResult.success(programId, -1, -1, List.of(), decoded.moduleOrThrow(), program.pbc());
        } catch (RuntimeException error) {
            return failure(programId, SourceDiagnostic.Stage.VERIFIER,
                    List.of(new SourceDiagnostic(SourceDiagnostic.Stage.VERIFIER, "PBC_INVALID",
                            "PBC decoding or verification failed", 1, 1, 0)));
        }
    }

    private static void validateSource(String source) {
        for (int index = 0; index < source.length(); index++) {
            char character = source.charAt(index);
            if (Character.isSurrogate(character)) {
                if (Character.isHighSurrogate(character)) {
                    if (index + 1 >= source.length() || !Character.isLowSurrogate(source.charAt(index + 1))) {
                        throw new IllegalArgumentException("Source contains invalid Unicode");
                    }
                    index++;
                } else if (index == 0 || !Character.isHighSurrogate(source.charAt(index - 1))) {
                    throw new IllegalArgumentException("Source contains invalid Unicode");
                }
            }
        }
    }

    private static SourceCompilationResult failure(String programId, SourceDiagnostic.Stage stage,
                                                    List<SourceDiagnostic> diagnostics) {
        List<SourceDiagnostic> ordered = new ArrayList<>(diagnostics);
        ordered.sort(Comparator.comparingInt((SourceDiagnostic diagnostic) -> diagnostic.stage().ordinal())
                .thenComparingInt(SourceDiagnostic::line).thenComparingInt(SourceDiagnostic::column)
                .thenComparingInt(SourceDiagnostic::offset).thenComparing(SourceDiagnostic::code)
                .thenComparing(SourceDiagnostic::message));
        if (ordered.size() > 32) {
            ordered = new ArrayList<>(ordered.subList(0, 31));
            ordered.add(new SourceDiagnostic(stage, "DIAGNOSTIC_LIMIT", "Additional diagnostics were omitted", 1, 1, 0));
        }
        if (ordered.isEmpty()) {
            ordered.add(new SourceDiagnostic(stage, "COMPILATION_FAILED", "Compilation failed", 1, 1, 0));
        }
        return SourceCompilationResult.failure(programId, -1, List.copyOf(ordered));
    }

    private static SourceCompilationResult failure(String programId, SourceDiagnostic.Stage stage, String code,
                                                    String message) {
        return failure(programId, stage, List.of(new SourceDiagnostic(stage, code, message, 1, 1, 0)));
    }

    private static List<SourceDiagnostic> lexical(List<dev.powerup.language.LexicalDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (dev.powerup.language.LexicalDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.LEXER, diagnostic.location(), diagnostic.code(), diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> parser(List<dev.powerup.language.ParserDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (dev.powerup.language.ParserDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.PARSER, diagnostic.location(), diagnostic.code(), diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> validation(List<dev.powerup.language.ValidationDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (dev.powerup.language.ValidationDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.VALIDATOR, diagnostic.location(), diagnostic.code(), diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> resolution(List<dev.powerup.language.ResolutionDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (dev.powerup.language.ResolutionDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.RESOLVER, diagnostic.location(), diagnostic.code(), diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> compilation(List<CompilationDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (CompilationDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.COMPILER, diagnostic.location(), diagnostic.code(), diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> pbc(List<PbcDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (PbcDiagnostic diagnostic : diagnostics) {
            int offset = (int) Math.min(Integer.MAX_VALUE, Math.max(0, diagnostic.offset()));
            result.add(new SourceDiagnostic(SourceDiagnostic.Stage.VERIFIER, diagnostic.code(), diagnostic.message(), 1, 1, offset));
        }
        return result;
    }

    private static SourceDiagnostic diagnostic(SourceDiagnostic.Stage stage,
                                                dev.powerup.language.SourceLocation location, String code, String message) {
        return new SourceDiagnostic(stage, code, message, location.line(), location.column(), location.offset());
    }
}
