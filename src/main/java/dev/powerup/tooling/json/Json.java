package dev.powerup.tooling.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class Json {
    public static final int MAX_INPUT_CHARS = 1_000_000;
    public static final int MAX_DEPTH = 64;

    private Json() {
    }

    public static Object parse(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_INPUT_CHARS) {
            throw new IllegalArgumentException("Invalid JSON input size");
        }
        Parser parser = new Parser(input);
        Object value = parser.value(0);
        parser.whitespace();
        if (parser.position != input.length()) {
            throw new IllegalArgumentException("Trailing JSON data");
        }
        return value;
    }

    public static String stringify(Object value) {
        StringBuilder output = new StringBuilder();
        write(value, output, 0);
        return output.toString();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected JSON object");
        }
        for (Object key : map.keySet()) {
            if (!(key instanceof String)) {
                throw new IllegalArgumentException("JSON object key is not a string");
            }
        }
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("Expected JSON array");
        }
        return (List<Object>) list;
    }

    public static String string(Object value) {
        if (!(value instanceof String string)) {
            throw new IllegalArgumentException("Expected JSON string");
        }
        return string;
    }

    public static long integer(Object value) {
        if (!(value instanceof Long number)) {
            throw new IllegalArgumentException("Expected JSON integer");
        }
        return number;
    }

    public static boolean bool(Object value) {
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException("Expected JSON boolean");
        }
        return bool;
    }

    private static void write(Object value, StringBuilder output, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("JSON nesting is too deep");
        }
        if (value == null) {
            output.append("null");
        } else if (value instanceof String string) {
            writeString(string, output);
        } else if (value instanceof Boolean bool) {
            output.append(bool);
        } else if (value instanceof Long || value instanceof Integer) {
            output.append(value);
        } else if (value instanceof Double number) {
            if (!Double.isFinite(number)) {
                throw new IllegalArgumentException("Non-finite JSON number");
            }
            output.append(Double.toString(number));
        } else if (value instanceof List<?> list) {
            output.append('[');
            for (int index = 0; index < list.size(); index++) {
                if (index > 0) {
                    output.append(',');
                }
                write(list.get(index), output, depth + 1);
            }
            output.append(']');
        } else if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object key is not a string");
                }
                sorted.put(key, entry.getValue());
            }
            output.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                if (!first) {
                    output.append(',');
                }
                first = false;
                writeString(entry.getKey(), output);
                output.append(':');
                write(entry.getValue(), output, depth + 1);
            }
            output.append('}');
        } else {
            throw new IllegalArgumentException("Unsupported JSON value");
        }
    }

    private static void writeString(String value, StringBuilder output) {
        output.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> output.append("\\\"");
                case '\\' -> output.append("\\\\");
                case '\b' -> output.append("\\b");
                case '\f' -> output.append("\\f");
                case '\n' -> output.append("\\n");
                case '\r' -> output.append("\\r");
                case '\t' -> output.append("\\t");
                default -> {
                    if (character < 0x20 || character == '\u2028' || character == '\u2029'
                            || Character.isSurrogate(character)) {
                        output.append(String.format("\\u%04x", (int) character));
                    } else {
                        output.append(character);
                    }
                }
            }
        }
        output.append('"');
    }

    private static final class Parser {
        private final String input;
        private int position;
        private long work;

        private Parser(String input) {
            this.input = input;
        }

        private Object value(int depth) {
            if (depth > MAX_DEPTH || ++work > 2_000_000) {
                throw new IllegalArgumentException("JSON work limit exceeded");
            }
            whitespace();
            if (position >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            return switch (input.charAt(position)) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Map<String, Object> object(int depth) {
            position++;
            LinkedHashMap<String, Object> result = new LinkedHashMap<>();
            whitespace();
            if (take('}')) {
                return result;
            }
            while (true) {
                whitespace();
                if (position >= input.length() || input.charAt(position) != '"') {
                    throw new IllegalArgumentException("Expected JSON object key");
                }
                String key = string();
                whitespace();
                require(':');
                Object value = value(depth + 1);
                if (result.containsKey(key)) {
                    throw new IllegalArgumentException("Duplicate JSON object key");
                }
                result.put(key, value);
                whitespace();
                if (take('}')) {
                    return result;
                }
                require(',');
            }
        }

        private List<Object> array(int depth) {
            position++;
            ArrayList<Object> result = new ArrayList<>();
            whitespace();
            if (take(']')) {
                return result;
            }
            while (true) {
                result.add(value(depth + 1));
                whitespace();
                if (take(']')) {
                    return result;
                }
                require(',');
            }
        }

        private String string() {
            require('"');
            StringBuilder result = new StringBuilder();
            while (position < input.length()) {
                char character = input.charAt(position++);
                if (character == '"') {
                    return result.toString();
                }
                if (character < 0x20) {
                    throw new IllegalArgumentException("Control character in JSON string");
                }
                if (character != '\\') {
                    if (Character.isSurrogate(character)) {
                        if (Character.isHighSurrogate(character) && position < input.length()
                                && Character.isLowSurrogate(input.charAt(position))) {
                            result.append(character).append(input.charAt(position++));
                        } else {
                            throw new IllegalArgumentException("Unpaired surrogate in JSON string");
                        }
                    } else {
                        result.append(character);
                    }
                    continue;
                }
                if (position >= input.length()) {
                    throw new IllegalArgumentException("Truncated JSON escape");
                }
                char escape = input.charAt(position++);
                switch (escape) {
                    case '"' -> result.append('"');
                    case '\\' -> result.append('\\');
                    case '/' -> result.append('/');
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> result.append(unicode());
                    default -> throw new IllegalArgumentException("Invalid JSON escape");
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private String unicode() {
            char first = hexChar();
            if (Character.isHighSurrogate(first)) {
                if (position + 2 > input.length() || input.charAt(position) != '\\'
                        || input.charAt(position + 1) != 'u') {
                    throw new IllegalArgumentException("Unpaired JSON surrogate");
                }
                position += 2;
                char second = hexChar();
                if (!Character.isLowSurrogate(second)) {
                    throw new IllegalArgumentException("Invalid JSON surrogate pair");
                }
                return new String(new char[]{first, second});
            }
            if (Character.isLowSurrogate(first)) {
                throw new IllegalArgumentException("Unpaired JSON surrogate");
            }
            return String.valueOf(first);
        }

        private char hexChar() {
            if (position + 4 > input.length()) {
                throw new IllegalArgumentException("Truncated JSON unicode escape");
            }
            int value = 0;
            for (int index = 0; index < 4; index++) {
                int digit = Character.digit(input.charAt(position++), 16);
                if (digit < 0) {
                    throw new IllegalArgumentException("Invalid JSON unicode escape");
                }
                value = value * 16 + digit;
            }
            return (char) value;
        }

        private Object literal(String text, Object value) {
            if (!input.startsWith(text, position)) {
                throw new IllegalArgumentException("Invalid JSON literal");
            }
            position += text.length();
            return value;
        }

        private Object number() {
            int start = position;
            if (take('-') && position >= input.length()) {
                throw new IllegalArgumentException("Invalid JSON number");
            }
            if (take('0')) {
                if (position < input.length() && Character.isDigit(input.charAt(position))) {
                    throw new IllegalArgumentException("Leading zero in JSON number");
                }
            } else {
                digits(true);
            }
            boolean floating = false;
            if (take('.')) {
                floating = true;
                digits(true);
            }
            if (position < input.length() && (input.charAt(position) == 'e'
                    || input.charAt(position) == 'E')) {
                floating = true;
                position++;
                if (position < input.length() && (input.charAt(position) == '+'
                        || input.charAt(position) == '-')) {
                    position++;
                }
                digits(true);
            }
            String number = input.substring(start, position);
            try {
                if (floating) {
                    double value = Double.parseDouble(number);
                    if (!Double.isFinite(value)) {
                        throw new IllegalArgumentException("JSON number is out of range");
                    }
                    return value;
                }
                return Long.valueOf(number);
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Invalid JSON number", error);
            }
        }

        private void digits(boolean requireDigit) {
            int start = position;
            while (position < input.length() && Character.isDigit(input.charAt(position))) {
                position++;
            }
            if (requireDigit && start == position) {
                throw new IllegalArgumentException("Expected JSON digits");
            }
        }

        private void whitespace() {
            while (position < input.length()) {
                char character = input.charAt(position);
                if (character != ' ' && character != '\t' && character != '\n' && character != '\r') {
                    return;
                }
                position++;
            }
        }

        private boolean take(char expected) {
            if (position < input.length() && input.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void require(char expected) {
            if (!take(expected)) {
                throw new IllegalArgumentException("Expected '" + expected + "'");
            }
        }
    }
}
