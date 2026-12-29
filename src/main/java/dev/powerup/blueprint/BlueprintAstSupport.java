package dev.powerup.blueprint;

import dev.powerup.language.ast.Ast;
import java.math.BigInteger;
import java.util.List;

final class BlueprintAstSupport {
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private BlueprintAstSupport() {
    }

    static Ast.Expression literal(String raw, String dataType, BlueprintCompilationContext.NodeContext context) {
        if ("int".equals(dataType)) {
            return integer(raw, context);
        }
        if ("bool".equals(dataType)) {
            if ("true".equals(raw)) {
                return new Ast.Literal(Ast.LiteralKind.TRUE, "true", context.location());
            }
            if ("false".equals(raw)) {
                return new Ast.Literal(Ast.LiteralKind.FALSE, "false", context.location());
            }
            return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                    "Boolean constant must be 'true' or 'false'", "node=" + BlueprintCompilationContext.value(context.node().id()));
        }
        if ("str".equals(dataType)) {
            return new Ast.Literal(Ast.LiteralKind.STRING, quote(raw, context), context.location());
        }
        return context.owner().fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_DATA_TYPE,
                "Unsupported Blueprint data type: " + dataType, "node=" + BlueprintCompilationContext.value(context.node().id()));
    }

    static Ast.BinaryOperator arithmeticOperator(String typeId) {
        return switch (typeId) {
            case "powerup:math/add" -> Ast.BinaryOperator.PLUS;
            case "powerup:math/subtract" -> Ast.BinaryOperator.MINUS;
            case "powerup:math/multiply" -> Ast.BinaryOperator.STAR;
            case "powerup:math/divide" -> Ast.BinaryOperator.SLASH_SLASH;
            default -> null;
        };
    }

    static Ast.ComparisonOperator comparisonOperator(String value) {
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "==" -> Ast.ComparisonOperator.EQUAL_EQUAL;
            case "!=" -> Ast.ComparisonOperator.NOT_EQUAL;
            case "<" -> Ast.ComparisonOperator.LESS;
            case "<=" -> Ast.ComparisonOperator.LESS_EQUAL;
            case ">" -> Ast.ComparisonOperator.GREATER;
            case ">=" -> Ast.ComparisonOperator.GREATER_EQUAL;
            default -> null;
        };
    }

    static Ast.Expression deviceCall(String module, String function, List<Ast.Expression> arguments,
                                     dev.powerup.language.SourceLocation location) {
        Ast.Expression moduleRef = new Ast.AttributeAccess(new Ast.Name("powerup", location),
                new Ast.Name(module.substring("powerup.".length()), location), location);
        Ast.Expression functionRef = new Ast.AttributeAccess(moduleRef,
                new Ast.Name(function, location), location);
        return new Ast.FunctionCall(functionRef, arguments, location);
    }

    private static Ast.Expression integer(String raw, BlueprintCompilationContext.NodeContext context) {
        if (raw == null || !raw.matches("-?[0-9]+")) {
            return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                    "Integer constant must be a signed decimal value", "node=" + BlueprintCompilationContext.value(context.node().id()));
        }
        final BigInteger value;
        try {
            value = new BigInteger(raw);
        } catch (NumberFormatException exception) {
            return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                    "Invalid integer constant", "node=" + BlueprintCompilationContext.value(context.node().id()));
        }
        if (value.compareTo(LONG_MIN) < 0 || value.compareTo(LONG_MAX) > 0) {
            return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                    "Integer constant is outside the signed 64-bit range", "node=" + BlueprintCompilationContext.value(context.node().id()));
        }
        if (value.equals(LONG_MIN)) {
            Ast.Expression maximum = new Ast.Literal(Ast.LiteralKind.INTEGER, LONG_MAX.toString(), context.location());
            Ast.Expression negativeMaximum = new Ast.UnaryExpression(Ast.UnaryOperator.MINUS, maximum, context.location());
            Ast.Expression one = new Ast.Literal(Ast.LiteralKind.INTEGER, "1", context.location());
            return new Ast.BinaryExpression(negativeMaximum, Ast.BinaryOperator.MINUS, one, context.location());
        }
        if (value.signum() < 0) {
            Ast.Literal magnitude = new Ast.Literal(Ast.LiteralKind.INTEGER, value.negate().toString(),
                    context.location());
            return new Ast.UnaryExpression(Ast.UnaryOperator.MINUS, magnitude, context.location());
        }
        return new Ast.Literal(Ast.LiteralKind.INTEGER, value.toString(), context.location());
    }

    private static String quote(String raw, BlueprintCompilationContext.NodeContext context) {
        if (raw == null) {
            return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                    "String constant is missing", "node=" + BlueprintCompilationContext.value(context.node().id()));
        }
        StringBuilder result = new StringBuilder("\"");
        for (int offset = 0; offset < raw.length();) {
            char character = raw.charAt(offset);
            if (Character.isHighSurrogate(character)) {
                if (offset + 1 >= raw.length() || !Character.isLowSurrogate(raw.charAt(offset + 1))) {
                    return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                            "String constant contains an unpaired surrogate",
                            "node=" + BlueprintCompilationContext.value(context.node().id()));
                }
                result.appendCodePoint(Character.toCodePoint(character, raw.charAt(offset + 1)));
                offset += 2;
                continue;
            }
            if (Character.isLowSurrogate(character)) {
                return context.owner().fail(BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE,
                        "String constant contains an unpaired surrogate",
                        "node=" + BlueprintCompilationContext.value(context.node().id()));
            }
            int codePoint = character;
            offset++;
            switch (codePoint) {
                case '\\' -> result.append("\\\\");
                case '"' -> result.append("\\\"");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                case '\b' -> result.append("\\b");
                case '\f' -> result.append("\\f");
                case '\u000B' -> result.append("\\v");
                case '\u0007' -> result.append("\\a");
                default -> {
                    if (codePoint < 0x20 || codePoint == 0x7f) {
                        result.append(unicodeEscape(codePoint));
                    } else {
                        result.appendCodePoint(codePoint);
                    }
                }
            }
        }
        return result.append('"').toString();
    }

    private static String unicodeEscape(int codePoint) {
        String hex = Integer.toHexString(codePoint);
        return "\\u" + "0".repeat(4 - hex.length()) + hex;
    }
}
