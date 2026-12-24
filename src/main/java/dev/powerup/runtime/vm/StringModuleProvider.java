package dev.powerup.runtime.vm;

import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native implementation of the "string" standard library module.
 * Provides string utility functions using java.lang.String.
 */
public final class StringModuleProvider implements NativeModuleProvider {
    @Override
    public String moduleName() {
        return "string";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new HashMap<>();

        java.util.function.Function<Value, String> str = v -> {
            if (v instanceof StringValue s) return s.value();
            throw ctx.typeError("Expected string value");
        };

        exports.put("upper", ctx.nativeFunction("upper", (c, args) -> {
            if (args.size() != 1) throw c.typeError("upper expects 1 argument");
            return c.string(str.apply(args.get(0)).toUpperCase());
        }, 1, 1));

        exports.put("lower", ctx.nativeFunction("lower", (c, args) -> {
            if (args.size() != 1) throw c.typeError("lower expects 1 argument");
            return c.string(str.apply(args.get(0)).toLowerCase());
        }, 1, 1));

        exports.put("capitalize", ctx.nativeFunction("capitalize", (c, args) -> {
            if (args.size() != 1) throw c.typeError("capitalize expects 1 argument");
            String s = str.apply(args.get(0));
            if (s.isEmpty()) return c.string(s);
            return c.string(Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase());
        }, 1, 1));

        exports.put("title", ctx.nativeFunction("title", (c, args) -> {
            if (args.size() != 1) throw c.typeError("title expects 1 argument");
            String s = str.apply(args.get(0));
            StringBuilder sb = new StringBuilder();
            boolean capNext = true;
            for (char ch : s.toCharArray()) {
                if (Character.isLetterOrDigit(ch)) {
                    sb.append(capNext ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                    capNext = false;
                } else {
                    sb.append(ch);
                    capNext = true;
                }
            }
            return c.string(sb.toString());
        }, 1, 1));

        exports.put("strip", ctx.nativeFunction("strip", (c, args) -> {
            if (args.size() != 1) throw c.typeError("strip expects 1 argument");
            return c.string(str.apply(args.get(0)).strip());
        }, 1, 1));

        exports.put("lstrip", ctx.nativeFunction("lstrip", (c, args) -> {
            if (args.size() != 1) throw c.typeError("lstrip expects 1 argument");
            return c.string(str.apply(args.get(0)).stripLeading());
        }, 1, 1));

        exports.put("rstrip", ctx.nativeFunction("rstrip", (c, args) -> {
            if (args.size() != 1) throw c.typeError("rstrip expects 1 argument");
            return c.string(str.apply(args.get(0)).stripTrailing());
        }, 1, 1));

        exports.put("startswith", ctx.nativeFunction("startswith", (c, args) -> {
            if (args.size() != 2) throw c.typeError("startswith expects 2 arguments");
            return c.bool(str.apply(args.get(0)).startsWith(str.apply(args.get(1))));
        }, 2, 2));

        exports.put("endswith", ctx.nativeFunction("endswith", (c, args) -> {
            if (args.size() != 2) throw c.typeError("endswith expects 2 arguments");
            return c.bool(str.apply(args.get(0)).endsWith(str.apply(args.get(1))));
        }, 2, 2));

        exports.put("find", ctx.nativeFunction("find", (c, args) -> {
            if (args.size() != 2) throw c.typeError("find expects 2 arguments");
            return c.integer((long) str.apply(args.get(0)).indexOf(str.apply(args.get(1))));
        }, 2, 2));

        exports.put("rfind", ctx.nativeFunction("rfind", (c, args) -> {
            if (args.size() != 2) throw c.typeError("rfind expects 2 arguments");
            return c.integer((long) str.apply(args.get(0)).lastIndexOf(str.apply(args.get(1))));
        }, 2, 2));

        exports.put("count", ctx.nativeFunction("count", (c, args) -> {
            if (args.size() != 2) throw c.typeError("count expects 2 arguments");
            String s = str.apply(args.get(0));
            String sub = str.apply(args.get(1));
            if (sub.isEmpty()) return c.integer((long) s.length() + 1);
            long count = 0;
            int idx = 0;
            while ((idx = s.indexOf(sub, idx)) >= 0) {
                count++;
                idx += sub.length();
            }
            return c.integer(count);
        }, 2, 2));

        exports.put("replace", ctx.nativeFunction("replace", (c, args) -> {
            if (args.size() != 3) throw c.typeError("replace expects 3 arguments");
            return c.string(str.apply(args.get(0)).replace(
                    str.apply(args.get(1)), str.apply(args.get(2))));
        }, 3, 3));

        exports.put("split", ctx.nativeFunction("split", (c, args) -> {
            if (args.size() < 1 || args.size() > 2) {
                throw c.typeError("split expects 1 or 2 arguments");
            }
            String s = str.apply(args.get(0));
            String sep = args.size() == 2 ? str.apply(args.get(1)) : null;
            String[] parts = sep == null ? s.strip().split("\\s+") : s.split(java.util.regex.Pattern.quote(sep));
            if (sep == null && s.isBlank()) parts = new String[0];
            List<Value> items = new ArrayList<>();
            for (String p : parts) items.add(c.string(p));
            return c.list(items);
        }, 1, 2));

        exports.put("join", ctx.nativeFunction("join", (c, args) -> {
            if (args.size() != 2) throw c.typeError("join expects 2 arguments");
            String sep = str.apply(args.get(0));
            if (!(args.get(1) instanceof dev.powerup.runtime.ListValue list)) {
                throw c.typeError("join expects a list as second argument");
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(sep);
                Value item = list.get(i);
                if (!(item instanceof StringValue sv)) {
                    throw c.typeError("join expects a list of strings");
                }
                sb.append(sv.value());
            }
            return c.string(sb.toString());
        }, 2, 2));

        exports.put("isalpha", ctx.nativeFunction("isalpha", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isalpha expects 1 argument");
            String s = str.apply(args.get(0));
            if (s.isEmpty()) return c.bool(false);
            for (char ch : s.toCharArray()) {
                if (!Character.isLetter(ch)) return c.bool(false);
            }
            return c.bool(true);
        }, 1, 1));

        exports.put("isdigit", ctx.nativeFunction("isdigit", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isdigit expects 1 argument");
            String s = str.apply(args.get(0));
            if (s.isEmpty()) return c.bool(false);
            for (char ch : s.toCharArray()) {
                if (!Character.isDigit(ch)) return c.bool(false);
            }
            return c.bool(true);
        }, 1, 1));

        exports.put("isalnum", ctx.nativeFunction("isalnum", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isalnum expects 1 argument");
            String s = str.apply(args.get(0));
            if (s.isEmpty()) return c.bool(false);
            for (char ch : s.toCharArray()) {
                if (!Character.isLetterOrDigit(ch)) return c.bool(false);
            }
            return c.bool(true);
        }, 1, 1));

        exports.put("isspace", ctx.nativeFunction("isspace", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isspace expects 1 argument");
            String s = str.apply(args.get(0));
            if (s.isEmpty()) return c.bool(false);
            for (char ch : s.toCharArray()) {
                if (!Character.isWhitespace(ch)) return c.bool(false);
            }
            return c.bool(true);
        }, 1, 1));

        exports.put("center", ctx.nativeFunction("center", (c, args) -> {
            if (args.size() != 2) throw c.typeError("center expects 2 arguments");
            String s = str.apply(args.get(0));
            long width = asLong(c, args.get(1));
            if (width <= s.length()) return c.string(s);
            int totalPad = (int) (width - s.length());
            int leftPad = totalPad / 2;
            int rightPad = totalPad - leftPad;
            return c.string(" ".repeat(leftPad) + s + " ".repeat(rightPad));
        }, 2, 2));

        exports.put("ljust", ctx.nativeFunction("ljust", (c, args) -> {
            if (args.size() != 2) throw c.typeError("ljust expects 2 arguments");
            String s = str.apply(args.get(0));
            long width = asLong(c, args.get(1));
            if (width <= s.length()) return c.string(s);
            return c.string(s + " ".repeat((int) (width - s.length())));
        }, 2, 2));

        exports.put("rjust", ctx.nativeFunction("rjust", (c, args) -> {
            if (args.size() != 2) throw c.typeError("rjust expects 2 arguments");
            String s = str.apply(args.get(0));
            long width = asLong(c, args.get(1));
            if (width <= s.length()) return c.string(s);
            return c.string(" ".repeat((int) (width - s.length())) + s);
        }, 2, 2));

        return Map.copyOf(exports);
    }

    private static long asLong(VmNativeFunction.NativeCallContext ctx, Value v) {
        if (v instanceof dev.powerup.runtime.IntValue i) return i.value();
        throw ctx.typeError("Expected integer value");
    }
}
