package dev.powerup.runtime.vm;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native implementation of the "json" standard library module.
 * Provides a bounded JSON parser and serializer.
 * Supports: null, booleans, numbers, strings, arrays, objects.
 *
 * Memory accounting:
 * - The parser builds guest values DIRECTLY (no intermediate host
 *   ArrayList/HashMap object graph). Each guest value is created through
 *   NativeCallContext, which routes through ValueRuntime/ResourceAccounting/
 *   ManagedHeap. List and dict growth is accounted via collectionGrown().
 * - String parsing uses a JVM StringBuilder as a temporary buffer. This is
 *   bounded JVM overhead (max input 1M chars); the final guest StringValue
 *   is accounted via ctx.string().
 * - Serialization builds a JVM StringBuilder. Its growth is bounded by the
 *   size of the guest value being serialized (which is itself bounded by
 *   the VM memory budget). The final guest StringValue is accounted via
 *   ctx.string(). A pre-flight size estimate rejects output exceeding
 *   MAX_OUTPUT_LENGTH before buffer expansion.
 */
public final class JsonModuleProvider implements NativeModuleProvider {
    private static final int MAX_DEPTH = 64;
    private static final int MAX_INPUT_LENGTH = 1_000_000;
    private static final int MAX_OUTPUT_LENGTH = 1_000_000;

    @Override
    public String moduleName() {
        return "json";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new HashMap<>();

        exports.put("loads", ctx.nativeFunction("loads", (c, args) -> {
            if (args.size() != 1) throw c.typeError("loads expects 1 argument");
            if (!(args.get(0) instanceof StringValue sv)) {
                throw c.typeError("loads expects a string");
            }
            String input = sv.value();
            if (input.length() > MAX_INPUT_LENGTH) {
                throw c.valueError("JSON input too large");
            }
            try {
                return new Parser(input, c).parse();
            } catch (JsonException e) {
                throw c.valueError("Invalid JSON: " + e.getMessage());
            }
        }, 1, 1));

        exports.put("dumps", ctx.nativeFunction("dumps", (c, args) -> {
            if (args.size() < 1 || args.size() > 2) {
                throw c.typeError("dumps expects 1 or 2 arguments");
            }
            // Pre-flight: estimate serialized size to bound StringBuilder growth.
            // Estimation consumes work budget proportionally to traversal size.
            long estimatedSize = estimateSerializedSize(c, args.get(0), 0);
            if (estimatedSize > MAX_OUTPUT_LENGTH) {
                throw c.valueError("JSON output too large (estimated " + estimatedSize + " chars)");
            }
            StringBuilder sb = new StringBuilder((int) Math.min(estimatedSize, 65536));
            try {
                writeGuest(c, args.get(0), sb, 0);
            } catch (JsonException e) {
                throw c.valueError(e.getMessage());
            }
            if (sb.length() > MAX_OUTPUT_LENGTH) {
                throw c.valueError("JSON output exceeds maximum length");
            }
            return c.string(sb.toString());
        }, 1, 2));

        return Map.copyOf(exports);
    }

    // === Parser: builds guest values directly ===

    private static final class JsonException extends RuntimeException {
        JsonException(String message) { super(message); }
    }

    private static final class Parser {
        private final String input;
        private final VmNativeFunction.NativeCallContext ctx;
        private int pos;

        Parser(String input, VmNativeFunction.NativeCallContext ctx) {
            this.input = input;
            this.ctx = ctx;
        }

        Value parse() {
            skipWhitespace();
            Value result = parseValue(0);
            skipWhitespace();
            if (pos != input.length()) {
                throw new JsonException("Unexpected trailing characters");
            }
            return result;
        }

        private void work(int units) {
            ctx.consumeWork(units);
        }

        private Value parseValue(int depth) {
            if (depth > MAX_DEPTH) throw new JsonException("Nesting too deep");
            work(1);
            skipWhitespace();
            if (pos >= input.length()) throw new JsonException("Unexpected end of input");
            char ch = input.charAt(pos);
            return switch (ch) {
                case 'n' -> parseLiteral("null", ctx.none());
                case 't' -> parseLiteral("true", ctx.bool(true));
                case 'f' -> parseLiteral("false", ctx.bool(false));
                case '"' -> ctx.string(parseStringRaw());
                case '[' -> parseArray(depth);
                case '{' -> parseObject(depth);
                default -> parseNumber();
            };
        }

        private Value parseLiteral(String literal, Value value) {
            if (!input.startsWith(literal, pos)) {
                throw new JsonException("Invalid literal");
            }
            pos += literal.length();
            return value;
        }

        /**
         * Parses a JSON string and returns the raw Java String.
         * Used for dict keys (which need a raw String before creating
         * a guest StringValue) and for string values (wrapped by ctx.string()).
         * The StringBuilder is bounded JVM overhead (max input 1M chars).
         */
        private String parseStringRaw() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                work(1);
                char ch = input.charAt(pos++);
                if (ch == '"') return sb.toString();
                if (ch == '\\') {
                    if (pos >= input.length()) throw new JsonException("Invalid escape");
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) throw new JsonException("Invalid unicode escape");
                            String hex = input.substring(pos, pos + 4);
                            sb.append((char) Integer.parseInt(hex, 16));
                            pos += 4;
                        }
                        default -> throw new JsonException("Invalid escape character");
                    }
                } else {
                    sb.append(ch);
                }
            }
            throw new JsonException("Unterminated string");
        }

        private Value parseArray(int depth) {
            expect('[');
            // Create an empty guest ListValue — header is accounted via ctx.list()
            ListValue list = (ListValue) ctx.list(List.of());
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                work(1);
                Value element = parseValue(depth + 1);
                try {
                    // list.add() accounts via accounting.collectionGrown()
                    list.add(element);
                } catch (dev.powerup.runtime.MemoryError e) {
                    throw ctx.memoryError("JSON array growth exceeded memory budget: " + e.getMessage());
                }
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect(']');
                return list;
            }
        }

        private Value parseObject(int depth) {
            expect('{');
            // Create an empty guest DictValue — header is accounted via ctx.dict()
            DictValue dict = (DictValue) ctx.dict(Map.of());
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return dict;
            }
            while (true) {
                work(1);
                skipWhitespace();
                String rawKey = parseStringRaw();
                skipWhitespace();
                expect(':');
                Value value = parseValue(depth + 1);
                try {
                    Value keyValue = ctx.string(rawKey);
                    // dict.put() accounts via accounting.collectionGrown() for new entries
                    dict.put(keyValue, value);
                } catch (dev.powerup.runtime.TypeError e) {
                    throw ctx.typeError("Invalid JSON object key: " + e.getMessage());
                } catch (dev.powerup.runtime.MemoryError e) {
                    throw ctx.memoryError("JSON object growth exceeded memory budget: " + e.getMessage());
                }
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect('}');
                return dict;
            }
        }

        private Value parseNumber() {
            work(1);
            int start = pos;
            if (peek('-')) pos++;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            if (peek('.')) {
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            }
            if (peek('e') || peek('E')) {
                pos++;
                if (peek('+') || peek('-')) pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            }
            if (start == pos) throw new JsonException("Invalid number");
            String numStr = input.substring(start, pos);
            try {
                if (numStr.contains(".") || numStr.contains("e") || numStr.contains("E")) {
                    return ctx.floating(Double.parseDouble(numStr));
                }
                return ctx.integer(Long.parseLong(numStr));
            } catch (NumberFormatException e) {
                throw new JsonException("Invalid number: " + numStr);
            }
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) pos++;
        }

        private boolean peek(char ch) {
            return pos < input.length() && input.charAt(pos) == ch;
        }

        private void expect(char ch) {
            if (!peek(ch)) throw new JsonException("Expected '" + ch + "'");
            pos++;
        }
    }

    // === Serializer ===

    /**
     * Estimates the serialized size of a guest value to bound StringBuilder
     * growth before expansion. Returns an upper-bound estimate in chars.
     * Consumes work budget proportionally to traversal size to prevent
     * CPU-work bypass on large nested structures.
     */
    private static long estimateSerializedSize(VmNativeFunction.NativeCallContext ctx,
            Value value, int depth) {
        if (depth > MAX_DEPTH) return MAX_OUTPUT_LENGTH + 1;
        ctx.consumeWork(1);
        if (value instanceof NoneValue) return 4; // "null"
        if (value instanceof BooleanValue) return 5; // "true"/"false"
        if (value instanceof IntValue iv) {
            return Math.max(1, Long.toString(iv.value()).length());
        }
        if (value instanceof FloatValue fv) {
            return Math.max(1, Double.toString(fv.value()).length());
        }
        if (value instanceof StringValue sv) {
            // Each char may need escaping (up to 6 chars for unicode escape)
            ctx.consumeWork(sv.value().length() / 64 + 1);
            return 2L + 6L * sv.value().length();
        }
        if (value instanceof ListValue lv) {
            long total = 2; // [ ]
            for (int i = 0; i < lv.size(); i++) {
                if (i > 0) total += 1; // ,
                total += estimateSerializedSize(ctx, lv.get(i), depth + 1);
                if (total > MAX_OUTPUT_LENGTH) return total;
            }
            return total;
        }
        if (value instanceof DictValue dv) {
            long total = 2; // { }
            boolean first = true;
            for (dev.powerup.runtime.DictionaryEntry entry : dv.entries()) {
                if (!first) total += 1; // ,
                first = false;
                if (!(entry.key() instanceof StringValue sk)) return MAX_OUTPUT_LENGTH + 1;
                total += 2L + 6L * sk.value().length(); // "key"
                total += 1; // :
                total += estimateSerializedSize(ctx, entry.value(), depth + 1);
                if (total > MAX_OUTPUT_LENGTH) return total;
            }
            return total;
        }
        return MAX_OUTPUT_LENGTH + 1; // unsupported type
    }

    private static void writeGuest(VmNativeFunction.NativeCallContext ctx, Value value,
            StringBuilder sb, int depth) {
        if (depth > MAX_DEPTH) throw new JsonException("Nesting too deep");
        ctx.consumeWork(1);
        if (value instanceof NoneValue) {
            sb.append("null");
        } else if (value instanceof BooleanValue bv) {
            sb.append(bv.value() ? "true" : "false");
        } else if (value instanceof IntValue iv) {
            sb.append(iv.value());
        } else if (value instanceof FloatValue fv) {
            double d = fv.value();
            if (!Double.isFinite(d)) throw new JsonException("Non-finite number cannot be serialized");
            sb.append(d);
        } else if (value instanceof StringValue sv) {
            writeString(ctx, sb, sv.value());
        } else if (value instanceof ListValue lv) {
            sb.append('[');
            for (int i = 0; i < lv.size(); i++) {
                if (i > 0) sb.append(',');
                writeGuest(ctx, lv.get(i), sb, depth + 1);
            }
            sb.append(']');
        } else if (value instanceof DictValue dv) {
            sb.append('{');
            boolean first = true;
            for (dev.powerup.runtime.DictionaryEntry entry : dv.entries()) {
                if (!first) sb.append(',');
                first = false;
                if (!(entry.key() instanceof StringValue sk)) {
                    throw new JsonException("JSON object keys must be strings");
                }
                writeString(ctx, sb, sk.value());
                sb.append(':');
                writeGuest(ctx, entry.value(), sb, depth + 1);
            }
            sb.append('}');
        } else {
            throw new JsonException("Unsupported value type for JSON serialization");
        }
    }

    private static void writeString(VmNativeFunction.NativeCallContext ctx, StringBuilder sb, String s) {
        sb.append('"');
        for (char ch : s.toCharArray()) {
            ctx.consumeWork(1);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
    }
}
