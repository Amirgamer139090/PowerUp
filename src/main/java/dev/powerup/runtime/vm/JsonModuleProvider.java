package dev.powerup.runtime.vm;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native implementation of the "json" standard library module.
 * Provides a bounded JSON parser and serializer.
 * Supports: null, booleans, numbers, strings, arrays, objects.
 */
public final class JsonModuleProvider implements NativeModuleProvider {
    private static final int MAX_DEPTH = 64;
    private static final int MAX_INPUT_LENGTH = 1_000_000;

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
                Object parsed = new Parser(input, c).parse();
                return toGuest(c, parsed, 0);
            } catch (JsonException e) {
                throw c.valueError("Invalid JSON: " + e.getMessage());
            }
        }, 1, 1));

        exports.put("dumps", ctx.nativeFunction("dumps", (c, args) -> {
            if (args.size() < 1 || args.size() > 2) {
                throw c.typeError("dumps expects 1 or 2 arguments");
            }
            StringBuilder sb = new StringBuilder();
            try {
                writeGuest(c, args.get(0), sb, 0);
            } catch (JsonException e) {
                throw c.valueError(e.getMessage());
            }
            return c.string(sb.toString());
        }, 1, 2));

        return Map.copyOf(exports);
    }

    // === Parser ===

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

        Object parse() {
            skipWhitespace();
            Object result = parseValue(0);
            skipWhitespace();
            if (pos != input.length()) {
                throw new JsonException("Unexpected trailing characters");
            }
            return result;
        }

        private void work(int units) {
            try {
                ctx.consumeWork(units);
            } catch (VmFailure e) {
                throw e;
            }
        }

        private Object parseValue(int depth) {
            if (depth > MAX_DEPTH) throw new JsonException("Nesting too deep");
            work(1);
            skipWhitespace();
            if (pos >= input.length()) throw new JsonException("Unexpected end of input");
            char ch = input.charAt(pos);
            return switch (ch) {
                case 'n' -> parseLiteral("null", null);
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case '"' -> parseString();
                case '[' -> parseArray(depth);
                case '{' -> parseObject(depth);
                default -> parseNumber();
            };
        }

        private Object parseLiteral(String literal, Object value) {
            if (!input.startsWith(literal, pos)) {
                throw new JsonException("Invalid literal");
            }
            pos += literal.length();
            return value;
        }

        private String parseString() {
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

        private List<Object> parseArray(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                work(1);
                list.add(parseValue(depth + 1));
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect(']');
                return list;
            }
        }

        private Map<String, Object> parseObject(int depth) {
            expect('{');
            Map<String, Object> map = new HashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                work(1);
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object value = parseValue(depth + 1);
                map.put(key, value); // Last duplicate key wins
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                expect('}');
                return map;
            }
        }

        private Object parseNumber() {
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
                    return Double.parseDouble(numStr);
                }
                return Long.parseLong(numStr);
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

    private static void writeGuest(VmNativeFunction.NativeCallContext ctx, Value value,
            StringBuilder sb, int depth) {
        if (depth > MAX_DEPTH) throw new JsonException("Nesting too deep");
        try {
            ctx.consumeWork(1);
        } catch (VmFailure e) {
            throw e;
        }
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
            try {
                ctx.consumeWork(1);
            } catch (VmFailure e) {
                throw e;
            }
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

    // === Conversion ===

    private static Value toGuest(VmNativeFunction.NativeCallContext ctx, Object obj, int depth) {
        if (depth > MAX_DEPTH) throw new JsonException("Nesting too deep");
        try {
            ctx.consumeWork(1);
        } catch (VmFailure e) {
            throw e;
        }
        if (obj == null) return ctx.none();
        if (obj instanceof Boolean b) return ctx.bool(b);
        if (obj instanceof Long l) return ctx.integer(l);
        if (obj instanceof Double d) return ctx.floating(d);
        if (obj instanceof String s) return ctx.string(s);
        if (obj instanceof List<?> list) {
            List<Value> items = new ArrayList<>();
            for (Object item : list) items.add(toGuest(ctx, item, depth + 1));
            return ctx.list(items);
        }
        if (obj instanceof Map<?, ?> map) {
            Map<Value, Value> entries = new HashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                entries.put(ctx.string((String) entry.getKey()),
                        toGuest(ctx, entry.getValue(), depth + 1));
            }
            return ctx.dict(entries);
        }
        throw new JsonException("Unsupported parsed value");
    }
}
