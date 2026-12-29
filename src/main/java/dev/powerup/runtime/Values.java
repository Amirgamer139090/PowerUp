package dev.powerup.runtime;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Values {
    private Values() {
    }

    public static boolean equal(Value left, Value right) {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
        checkAcyclic(left);
        checkAcyclic(right);
        return equalInternal(left, right, new EqualityContext());
    }

    public static boolean notEqual(Value left, Value right) {
        return !equal(left, right);
    }

    public static boolean identical(Value left, Value right) {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
        return left.identity().equals(right.identity());
    }

    public static String format(Value value) {
        Objects.requireNonNull(value, "value");
        if (value instanceof StringValue string) {
            return string.value();
        }
        if (value instanceof IntValue integer) {
            return Long.toString(integer.value());
        }
        if (value instanceof BooleanValue bool) {
            return Boolean.toString(bool.value());
        }
        if (value instanceof FloatValue floating) {
            return Double.toString(floating.value());
        }
        if (value instanceof NoneValue) {
            return "none";
        }
        return value.kind().name();
    }

    public static boolean truthy(Value value) {
        Objects.requireNonNull(value, "value");
        return switch (value.kind()) {
            case NONE -> false;
            case BOOL -> ((BooleanValue) value).value();
            case INT -> ((IntValue) value).value() != 0;
            case FLOAT -> ((FloatValue) value).value() != 0.0;
            case STRING -> !((StringValue) value).isEmpty();
            case LIST -> ((ListValue) value).size() != 0;
            case DICT -> ((DictValue) value).size() != 0;
            case RANGE, ITERATOR, CLASS, OBJECT, BOUND_METHOD, SUPER_PROXY, REFERENCE -> true;
        };
    }

    public static long addExact(long left, long right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Integer addition overflow");
        }
    }

    public static long subtractExact(long left, long right) {
        try {
            return Math.subtractExact(left, right);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Integer subtraction overflow");
        }
    }

    public static long multiplyExact(long left, long right) {
        try {
            return Math.multiplyExact(left, right);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Integer multiplication overflow");
        }
    }

    public static long negateExact(long value) {
        try {
            return Math.negateExact(value);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Integer negation overflow");
        }
    }

    public static long intFromFloat(double value) {
        if (Double.isNaN(value)) {
            throw new ValueError("Cannot convert NaN to int");
        }
        if (Double.isInfinite(value)) {
            throw new OverflowError("Cannot convert infinity to int");
        }
        double truncated = value < 0 ? Math.ceil(value) : Math.floor(value);
        if (truncated < -0x1.0p63 || truncated >= 0x1.0p63) {
            throw new OverflowError("Float is outside the signed 64-bit int range");
        }
        return (long) truncated;
    }

    public static int normalizeIndex(long index, long size) {
        if (size < 0) {
            throw new IllegalArgumentException("size must be non-negative");
        }
        long normalized = index;
        if (normalized < 0) {
            normalized += size;
        }
        if (normalized < 0 || normalized >= size) {
            throw new IndexError("Index out of bounds: " + index);
        }
        return (int) normalized;
    }

    private static boolean equalInternal(Value left, Value right, EqualityContext context) {
        if (left instanceof IntValue integer && right instanceof FloatValue floating) {
            return exactIntegerFloatEquals(integer.value(), floating.value());
        }
        if (left instanceof FloatValue floating && right instanceof IntValue integer) {
            return exactIntegerFloatEquals(integer.value(), floating.value());
        }
        if (left.kind() != right.kind()) {
            return false;
        }
        return switch (left.kind()) {
            case NONE -> true;
            case BOOL -> ((BooleanValue) left).value() == ((BooleanValue) right).value();
            case INT -> ((IntValue) left).value() == ((IntValue) right).value();
            case FLOAT -> floatsEqual(((FloatValue) left).value(), ((FloatValue) right).value());
            case STRING -> ((StringValue) left).value().equals(((StringValue) right).value());
            case LIST -> listsEqual((ListValue) left, (ListValue) right, context);
            case DICT -> dictionariesEqual((DictValue) left, (DictValue) right, context);
            case RANGE -> rangesEqual((RangeValue) left, (RangeValue) right);
            case ITERATOR, CLASS, OBJECT, BOUND_METHOD, SUPER_PROXY, REFERENCE -> identical(left, right);
        };
    }

    private static boolean floatsEqual(double left, double right) {
        if (Double.isNaN(left) || Double.isNaN(right)) {
            return false;
        }
        return left == right;
    }

    private static boolean exactIntegerFloatEquals(long integer, double floating) {
        if (Double.isNaN(floating) || Double.isInfinite(floating)) {
            return false;
        }
        if (floating == 0.0) {
            return integer == 0;
        }
        long bits = Double.doubleToRawLongBits(floating);
        boolean negative = (bits & (1L << 63)) != 0;
        int exponentBits = (int) ((bits >>> 52) & 0x7FF);
        long fraction = bits & 0x000FFFFFFFFFFFFFL;
        long significand;
        int exponent;
        if (exponentBits == 0) {
            significand = fraction;
            exponent = -1074;
        } else {
            significand = fraction | (1L << 52);
            exponent = exponentBits - 1023 - 52;
        }
        BigInteger floatingInteger = BigInteger.valueOf(significand);
        if (negative) {
            floatingInteger = floatingInteger.negate();
        }
        BigInteger integerValue = BigInteger.valueOf(integer);
        if (exponent >= 0) {
            return integerValue.equals(floatingInteger.shiftLeft(exponent));
        }
        return integerValue.shiftLeft(-exponent).equals(floatingInteger);
    }

    private static boolean listsEqual(ListValue left, ListValue right, EqualityContext context) {
        Pair pair = new Pair(left.identity(), right.identity());
        Boolean cached = context.completed.get(pair);
        if (cached != null) {
            return cached;
        }
        if (!context.visiting.add(pair)) {
            throw new ValueError("Cyclic collection equality");
        }
        try {
            if (left.size() != right.size()) {
                context.completed.put(pair, false);
                return false;
            }
            for (int index = 0; index < left.size(); index++) {
                if (!equalInternal(left.internalGet(index), right.internalGet(index), context)) {
                    context.completed.put(pair, false);
                    return false;
                }
            }
            context.completed.put(pair, true);
            return true;
        } finally {
            context.visiting.remove(pair);
        }
    }

    private static boolean dictionariesEqual(DictValue left, DictValue right, EqualityContext context) {
        Pair pair = new Pair(left.identity(), right.identity());
        Boolean cached = context.completed.get(pair);
        if (cached != null) {
            return cached;
        }
        if (!context.visiting.add(pair)) {
            throw new ValueError("Cyclic collection equality");
        }
        try {
            if (left.size() != right.size()) {
                context.completed.put(pair, false);
                return false;
            }
            for (int index = 0; index < left.size(); index++) {
                Value key = left.internalKey(index);
                int matchingIndex = findKey(right, key, context);
                if (matchingIndex < 0 || !equalInternal(left.internalValue(index),
                        right.internalValue(matchingIndex), context)) {
                    context.completed.put(pair, false);
                    return false;
                }
            }
            context.completed.put(pair, true);
            return true;
        } finally {
            context.visiting.remove(pair);
        }
    }

    private static int findKey(DictValue dictionary, Value key, EqualityContext context) {
        for (int index = 0; index < dictionary.size(); index++) {
            if (equalInternal(dictionary.internalKey(index), key, context)) {
                return index;
            }
        }
        return -1;
    }

    private static boolean rangesEqual(RangeValue left, RangeValue right) {
        return left.start() == right.start() && left.stop() == right.stop() && left.step() == right.step();
    }

    private static void checkAcyclic(Value root) {
        if (!isCollection(root)) {
            return;
        }
        IdentityHashMap<Value, VisitState> states = new IdentityHashMap<>();
        ArrayDeque<Frame> stack = new ArrayDeque<>();
        states.put(root, VisitState.VISITING);
        stack.push(new Frame(root));
        while (!stack.isEmpty()) {
            Frame frame = stack.peek();
            int childCount = childCount(frame.value);
            if (frame.index >= childCount) {
                states.put(frame.value, VisitState.DONE);
                stack.pop();
                continue;
            }
            Value child = childAt(frame.value, frame.index++);
            if (!isCollection(child)) {
                continue;
            }
            VisitState state = states.get(child);
            if (state == VisitState.VISITING) {
                throw new ValueError("Cyclic collection equality");
            }
            if (state == VisitState.DONE) {
                continue;
            }
            states.put(child, VisitState.VISITING);
            stack.push(new Frame(child));
        }
    }

    private static boolean isCollection(Value value) {
        return value instanceof ListValue || value instanceof DictValue;
    }

    private static int childCount(Value value) {
        if (value instanceof ListValue list) {
            return list.size();
        }
        if (value instanceof DictValue dictionary) {
            return dictionary.size();
        }
        throw new IllegalArgumentException("Not a collection");
    }

    private static Value childAt(Value value, int index) {
        if (value instanceof ListValue list) {
            return list.internalGet(index);
        }
        if (value instanceof DictValue dictionary) {
            return dictionary.internalValue(index);
        }
        throw new IllegalArgumentException("Not a collection");
    }

    private enum VisitState {
        VISITING,
        DONE
    }

    private static final class Frame {
        private final Value value;
        private int index;

        private Frame(Value value) {
            this.value = value;
        }
    }

    private record Pair(ObjectIdentity left, ObjectIdentity right) {
    }

    private static final class EqualityContext {
        private final Map<Pair, Boolean> completed = new HashMap<>();
        private final Set<Pair> visiting = new HashSet<>();
    }
}
