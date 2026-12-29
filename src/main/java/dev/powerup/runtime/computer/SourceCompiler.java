package dev.powerup.runtime.computer;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.compiler.CompilationDiagnostic;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.LexicalDiagnostic;
import dev.powerup.language.NameResolver;
import dev.powerup.language.Parser;
import dev.powerup.language.ParserDiagnostic;
import dev.powerup.language.ParseResult;
import dev.powerup.language.ResolutionDiagnostic;
import dev.powerup.language.ResolutionResult;
import dev.powerup.language.SourceLocation;
import dev.powerup.language.ValidationDiagnostic;
import dev.powerup.language.ValidationResult;
import dev.powerup.language.Validator;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcDiagnostic;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class SourceCompiler {
    private SourceCompiler() {
    }

    public static SourceCompilationResult compile(String source, String programId, VmExecutionProfile executionProfile) {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(executionProfile, "executionProfile");
        SourceDiagnostic.Stage stage = SourceDiagnostic.Stage.LEXER;
        try {
            SourceEditorLimits.validateSource(source);
            final LexerResult lexed;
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
            final ParseResult parsed;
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
            PbcVerificationProfile verificationProfile = executionProfile.verificationProfile();
            CompilationResult compiled = Compiler.compile(parsed.program(),
                    new CompilerOptions(BuiltinRegistry.defaults(), verificationProfile, 64));
            if (!compiled.isSuccess()) {
                return failure(programId, stage, compilation(compiled.diagnostics()));
            }
            PbcModule module = compiled.moduleOrThrow();

            stage = SourceDiagnostic.Stage.VERIFIER;
            PbcVerificationResult verification = PbcVerifier.verify(module, verificationProfile);
            if (!verification.isValid()) {
                return failure(programId, stage, pbc(stage, verification.diagnostics(), parsed.program().location()));
            }

            stage = SourceDiagnostic.Stage.ENCODER;
            PbcEncodingResult encoded = PbcCodec.encode(module, verificationProfile);
            if (!encoded.isSuccess()) {
                return failure(programId, stage, pbc(stage, encoded.diagnostics(), parsed.program().location()));
            }
            byte[] bytes = encoded.bytesOrThrow();
            PbcDecodingResult decoded = PbcCodec.decode(bytes, verificationProfile);
            if (!decoded.isSuccess()) {
                return failure(programId, SourceDiagnostic.Stage.VERIFIER,
                        pbc(SourceDiagnostic.Stage.VERIFIER, decoded.diagnostics(), parsed.program().location()));
            }
            return SourceCompilationResult.success(programId, -1, -1, List.of(), decoded.moduleOrThrow(), bytes);
        } catch (RuntimeException error) {
            return failure(programId, stage, List.of(new SourceDiagnostic(stage, "COMPILATION_FAILURE",
                    "Compilation failed without exposing host details", 1, 1, 0)));
        }
    }

    private static SourceCompilationResult failure(String programId, SourceDiagnostic.Stage stage,
                                                    List<SourceDiagnostic> diagnostics) {
        List<SourceDiagnostic> ordered = new ArrayList<>(diagnostics);
        ordered.sort(Comparator.comparingInt((SourceDiagnostic diagnostic) -> diagnostic.stage().ordinal())
                .thenComparingInt(SourceDiagnostic::line).thenComparingInt(SourceDiagnostic::column)
                .thenComparingInt(SourceDiagnostic::offset).thenComparing(SourceDiagnostic::code)
                .thenComparing(SourceDiagnostic::message));
        if (ordered.size() > SourceEditorLimits.MAX_DIAGNOSTICS) {
            ordered = new ArrayList<>(ordered.subList(0, SourceEditorLimits.MAX_DIAGNOSTICS - 1));
            ordered.add(new SourceDiagnostic(stage, "DIAGNOSTIC_LIMIT", "Additional diagnostics were omitted",
                    1, 1, 0));
        }
        if (ordered.isEmpty()) {
            ordered.add(new SourceDiagnostic(stage, "COMPILATION_FAILED", "Compilation failed", 1, 1, 0));
        }
        return SourceCompilationResult.failure(programId, -1, ordered);
    }

    private static List<SourceDiagnostic> lexical(List<LexicalDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (LexicalDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.LEXER, diagnostic.location(), diagnostic.code(),
                    diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> parser(List<ParserDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (ParserDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.PARSER, diagnostic.location(), diagnostic.code(),
                    diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> validation(List<ValidationDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (ValidationDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.VALIDATOR, diagnostic.location(), diagnostic.code(),
                    diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> resolution(List<ResolutionDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (ResolutionDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic(SourceDiagnostic.Stage.RESOLVER, diagnostic.location(), diagnostic.code(),
                    diagnostic.message()));
        }
        return result;
    }

    private static List<SourceDiagnostic> compilation(List<CompilationDiagnostic> diagnostics) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (CompilationDiagnostic diagnostic : diagnostics) {
            String message = diagnostic.code().equals("INTERNAL_COMPILATION_ERROR") ? "Compilation failed"
                    : diagnostic.message();
            result.add(diagnostic(SourceDiagnostic.Stage.COMPILER, diagnostic.location(), diagnostic.code(), message));
        }
        return result;
    }

    private static List<SourceDiagnostic> pbc(SourceDiagnostic.Stage stage, List<PbcDiagnostic> diagnostics,
                                              SourceLocation location) {
        List<SourceDiagnostic> result = new ArrayList<>();
        for (PbcDiagnostic diagnostic : diagnostics) {
            result.add(new SourceDiagnostic(stage, diagnostic.code(), diagnostic.message(),
                    location.line(), location.column(), location.offset()));
        }
        return result;
    }

    private static SourceDiagnostic diagnostic(SourceDiagnostic.Stage stage, SourceLocation location,
                                                String code, String message) {
        return new SourceDiagnostic(stage, code, message, location.line(), location.column(), location.offset());
    }
}
