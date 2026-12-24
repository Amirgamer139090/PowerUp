package dev.powerup.runtime.vm;

import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.Values;
import java.util.List;

final class VmBuiltins {
    private static final int MAX_PRINT_LINE_CHARS = VmOutput.MAX_LINE_CHARS;

    private final VmExecutionContext context;

    VmBuiltins(VmExecutionContext context) {
        this.context = context;
    }

    Value call(VmBuiltin builtin, List<Value> arguments) {
        return switch (builtin.name()) {
            case "int" -> intValue(arguments);
            case "iter" -> iter(arguments);
            case "len" -> len(arguments);
            case "next" -> next(arguments);
            case "close" -> close(arguments);
            case "range" -> range(arguments);
            case "print" -> print(arguments);
            case "spawn" -> spawn(arguments);
            case "cancel" -> cancel(arguments);
            default -> {
                GuestExceptionType exceptionType = GuestExceptionType.fromName(builtin.name());
                if (exceptionType == null) {
                    throw context.failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                            "UNSUPPORTED_BUILTIN", "Built-in is not implemented by this VM");
                }
                yield exception(exceptionType, arguments);
            }
        };
    }

    private Value exception(GuestExceptionType type, List<Value> arguments) {
        if (arguments.size() > 1) {
            throw typeError(type.languageName() + " expects zero or one message argument");
        }
        String message = "";
        if (!arguments.isEmpty()) {
            if (!(arguments.get(0) instanceof StringValue string)) {
                throw typeError(type.languageName() + " message must be a string");
            }
            message = string.value();
        }
        return context.runtime().guestException(type, message);
    }

    private Value intValue(List<Value> arguments) {
        requireArity(arguments, 1, "int");
        Value value = arguments.get(0);
        if (value instanceof IntValue) {
            return value;
        }
        if (value instanceof dev.powerup.runtime.FloatValue floating) {
            return context.runtime().integerFromFloat(floating.value());
        }
        throw typeError("int expects an int or float argument");
    }

    private Value iter(List<Value> arguments) {
        requireArity(arguments, 1, "iter");
        return context.runtime().iterator(arguments.get(0));
    }

    private Value len(List<Value> arguments) {
        requireArity(arguments, 1, "len");
        Value value = arguments.get(0);
        long length = switch (value) {
            case StringValue string -> string.length();
            case ListValue list -> list.size();
            case DictValue dictionary -> dictionary.size();
            case RangeValue range -> range.length();
            default -> throw typeError("len expects a string, list, dictionary, or range");
        };
        return context.runtime().integer(length);
    }

    private Value next(List<Value> arguments) {
        requireArity(arguments, 1, "next");
        if (!(arguments.get(0) instanceof IteratorValue iterator)) {
            throw typeError("next expects an iterator");
        }
        if (iterator instanceof VmGenerator generator) {
            return context.nextFromGenerator(generator);
        }
        return iterator.next();
    }

    private Value close(List<Value> arguments) {
        requireArity(arguments, 1, "close");
        if (!(arguments.get(0) instanceof VmGenerator generator)) {
            throw typeError("close expects a generator");
        }
        return generator.close();
    }

    private Value range(List<Value> arguments) {
        if (arguments.size() < 1 || arguments.size() > 3) {
            throw typeError("range expects one to three integer arguments");
        }
        for (Value argument : arguments) {
            if (!(argument instanceof IntValue)) {
                throw typeError("range arguments must be integers");
            }
        }
        long start = arguments.size() == 1 ? 0 : ((IntValue) arguments.get(0)).value();
        long stop = arguments.size() == 1 ? ((IntValue) arguments.get(0)).value()
                : ((IntValue) arguments.get(1)).value();
        long step = arguments.size() == 3 ? ((IntValue) arguments.get(2)).value() : 1;
        return context.runtime().range(start, stop, step);
    }

    private Value spawn(List<Value> arguments) {
        requireArity(arguments, 1, "spawn");
        return context.spawnTask(arguments.get(0));
    }

    private Value cancel(List<Value> arguments) {
        requireArity(arguments, 1, "cancel");
        return context.cancelTask(arguments.get(0));
    }

    private Value print(List<Value> arguments) {
        VmOutput output = context.output();
        if (output == null) {
            throw outputUnavailable();
        }
        StringBuilder line = new StringBuilder(Math.min(MAX_PRINT_LINE_CHARS, 64));
        for (int index = 0; index < arguments.size(); index++) {
            if (index > 0 && line.length() < MAX_PRINT_LINE_CHARS) {
                line.append(' ');
            }
            Value argument = arguments.get(index);
            appendBounded(line, argument instanceof StringValue string
                    ? string.value() : Values.format(argument));
        }
        if (!output.write(line.toString())) {
            throw outputUnavailable();
        }
        return context.runtime().none();
    }

    private static void appendBounded(StringBuilder target, String value) {
        int offset = 0;
        while (offset < value.length() && target.length() < MAX_PRINT_LINE_CHARS) {
            int codePoint = value.codePointAt(offset);
            int chars = Character.charCount(codePoint);
            if (target.length() + chars > MAX_PRINT_LINE_CHARS) {
                return;
            }
            target.appendCodePoint(codePoint);
            offset += chars;
        }
    }

    private VmFailure outputUnavailable() {
        return context.failure(VmExecutionStatus.UNSUPPORTED_FEATURE, "OUTPUT_UNAVAILABLE",
                "No host output capability is available for print");
    }

    private void requireArity(List<Value> arguments, int expected, String name) {
        if (arguments.size() != expected) {
            throw typeError(name + " expects " + expected + " argument(s), got " + arguments.size());
        }
    }

    private VmFailure typeError(String message) {
        return context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR", message);
    }
}
