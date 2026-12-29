package dev.powerup.runtime.vm;

import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.Values;
import dev.powerup.runtime.pbc.PbcOpcode;
import java.math.BigDecimal;
import java.math.BigInteger;

final class VmOperators {
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final BigInteger TWO_52 = BigInteger.ONE.shiftLeft(52);
    private static final BigInteger TWO_53 = BigInteger.ONE.shiftLeft(53);
    private static final long SIGN_BIT = 1L << 63;
    private static final long MAX_EXACT_POWER_EXPONENT = 1_024;
    private static final long MAX_EXACT_POWER_BITS = 65_536;

    private final VmExecutionContext context;

    VmOperators(VmExecutionContext context) {
        this.context = context;
    }

    Value apply(PbcOpcode opcode, Value left, Value right) {
        return switch (opcode) {
            case ADD -> add(left, right);
            case SUB -> subtract(left, right);
            case MUL -> multiply(left, right);
            case DIV -> divide(left, right);
            case FLOOR_DIV -> floorDivide(left, right);
            case MOD -> modulo(left, right);
            case POW -> power(left, right);
            case COMPARE_EQ -> bool(Values.equal(left, right));
            case COMPARE_NE -> bool(Values.notEqual(left, right));
            case COMPARE_LT, COMPARE_LE, COMPARE_GT, COMPARE_GE -> ordering(left, right, opcode);
            case IS -> bool(Values.identical(left, right));
            case IS_NOT -> bool(!Values.identical(left, right));
            default -> throw context.failure(VmExecutionStatus.UNSUPPORTED_INSTRUCTION,
                    "UNSUPPORTED_OPCODE", "Operator is not supported by the VM");
        };
    }

    Value negate(Value value) {
        if (value instanceof IntValue integer) {
            return integer(Values.negateExact(integer.value()));
        }
        if (value instanceof FloatValue floating) {
            long bits = Double.doubleToRawLongBits(floating.value()) ^ (1L << 63);
            return floating(Double.longBitsToDouble(bits));
        }
        throw typeError("Unary minus requires a numeric operand");
    }

    Value not(Value value) {
        return bool(!Values.truthy(value));
    }

    private Value add(Value left, Value right) {
        if (left instanceof IntValue a && right instanceof IntValue b) {
            return integer(Values.addExact(a.value(), b.value()));
        }
        requireNumeric(left, right);
        if (isNonFinite(left) || isNonFinite(right)) {
            return floating(doubleValue(left) + doubleValue(right));
        }
        if (left instanceof FloatValue a && right instanceof FloatValue b) {
            return floating(a.value() + b.value());
        }
        if (hasFloat(left, right) && (isZero(left) || isZero(right))) {
            return floating(doubleValue(left) + doubleValue(right));
        }
        return floating(exact(left).add(exact(right)).doubleValue());
    }

    private Value subtract(Value left, Value right) {
        if (left instanceof IntValue a && right instanceof IntValue b) {
            return integer(Values.subtractExact(a.value(), b.value()));
        }
        requireNumeric(left, right);
        if (isNonFinite(left) || isNonFinite(right)) {
            return floating(doubleValue(left) - doubleValue(right));
        }
        if (left instanceof FloatValue a && right instanceof FloatValue b) {
            return floating(a.value() - b.value());
        }
        if (hasFloat(left, right) && (isZero(left) || isZero(right))) {
            return floating(doubleValue(left) - doubleValue(right));
        }
        return floating(exact(left).subtract(exact(right)).doubleValue());
    }

    private Value multiply(Value left, Value right) {
        if (left instanceof IntValue a && right instanceof IntValue b) {
            return integer(Values.multiplyExact(a.value(), b.value()));
        }
        requireNumeric(left, right);
        if (isNonFinite(left) || isNonFinite(right)) {
            return floating(doubleValue(left) * doubleValue(right));
        }
        if (left instanceof FloatValue a && right instanceof FloatValue b) {
            return floating(a.value() * b.value());
        }
        if (hasFloat(left, right) && (isZero(left) || isZero(right))) {
            return floating(doubleValue(left) * doubleValue(right));
        }
        return floating(exact(left).multiply(exact(right)).doubleValue());
    }

    private Value divide(Value left, Value right) {
        requireNumeric(left, right);
        checkZeroDivisor(right);
        if (isNonFinite(left) || isNonFinite(right)) {
            return floating(doubleValue(left) / doubleValue(right));
        }
        ExactRatio quotient = ratio(left).divide(ratio(right));
        if (quotient.numerator().signum() == 0) {
            return floating(doubleValue(left) / doubleValue(right));
        }
        return floating(quotient);
    }

    private Value floorDivide(Value left, Value right) {
        requireNumeric(left, right);
        checkZeroDivisor(right);
        if (isNonFinite(left) || isNonFinite(right)) {
            throw valueError("Floor division with a non-finite operand is not supported");
        }
        if (left instanceof IntValue a && right instanceof IntValue b) {
            return integer(floorQuotient(a.value(), b.value()));
        }
        ExactRatio quotient = ratio(left).divide(ratio(right));
        BigInteger floor = floor(quotient);
        if (floor.signum() == 0) {
            if (quotient.numerator().signum() == 0) {
                return floating(Math.floor(doubleValue(left) / doubleValue(right)));
            }
            return floating(0.0);
        }
        return floating(new ExactRatio(floor, BigInteger.ONE));
    }

    private Value modulo(Value left, Value right) {
        requireNumeric(left, right);
        checkZeroDivisor(right);
        if (isNonFinite(left) || isNonFinite(right)) {
            throw valueError("Modulo with a non-finite operand is not supported");
        }
        if (left instanceof IntValue a && right instanceof IntValue b) {
            BigInteger quotient = floorQuotient(a.value(), b.value());
            BigInteger result = BigInteger.valueOf(a.value())
                    .subtract(quotient.multiply(BigInteger.valueOf(b.value())));
            return integer(result.longValueExact());
        }
        ExactRatio dividend = ratio(left);
        ExactRatio divisor = ratio(right);
        BigInteger floor = floor(dividend.divide(divisor));
        ExactRatio result = dividend.subtract(new ExactRatio(floor, BigInteger.ONE).multiply(divisor));
        if (result.numerator().signum() == 0) {
            return floating(isNegative(right) ? -0.0 : 0.0);
        }
        return floating(result);
    }

    private Value power(Value left, Value right) {
        requireNumeric(left, right);
        if (isZero(left) && isNegative(right)) {
            throw context.failure(VmExecutionStatus.FAILED, "ZERO_DIVISION_ERROR",
                    "Zero cannot be raised to a negative power");
        }
        if (left instanceof IntValue a && right instanceof IntValue b && b.value() >= 0) {
            return integer(integerPower(a.value(), b.value()));
        }
        if (isFinite(left) && isFinite(right) && isNegative(left) && !isIntegral(right)) {
            throw valueError("A negative base requires an integral exponent");
        }
        if (isFinite(left) && isFinite(right) && isIntegral(right) && !isZero(left)) {
            Long exponent = integralExponent(right);
            if (exponent != null && exactPowerSupported(left, exponent)) {
                return floating(ratio(left).power(exponent));
            }
        }
        return floating(Math.pow(doubleValue(left), doubleValue(right)));
    }

    private Long integralExponent(Value value) {
        if (value instanceof IntValue integer) {
            return integer.value();
        }
        if (value instanceof FloatValue floating && Double.isFinite(floating.value())
                && isIntegral(value)) {
            double exponent = floating.value();
            if (exponent >= -MAX_EXACT_POWER_EXPONENT && exponent <= MAX_EXACT_POWER_EXPONENT) {
                return (long) exponent;
            }
        }
        return null;
    }

    private boolean exactPowerSupported(Value value, long exponent) {
        if (exponent == Long.MIN_VALUE || Math.abs(exponent) > MAX_EXACT_POWER_EXPONENT) {
            return false;
        }
        ExactRatio base = ratio(value);
        long bits = (long) base.numerator().abs().bitLength() + base.denominator().bitLength();
        return bits * Math.abs(exponent) <= MAX_EXACT_POWER_BITS;
    }

    private Value ordering(Value left, Value right, PbcOpcode opcode) {
        Integer comparison = compare(left, right);
        if (comparison == null) {
            return bool(false);
        }
        return switch (opcode) {
            case COMPARE_LT -> bool(comparison < 0);
            case COMPARE_LE -> bool(comparison <= 0);
            case COMPARE_GT -> bool(comparison > 0);
            case COMPARE_GE -> bool(comparison >= 0);
            default -> throw new IllegalArgumentException("Not an ordering opcode");
        };
    }

    private Integer compare(Value left, Value right) {
        if (left instanceof StringValue a && right instanceof StringValue b) {
            return compareStrings(a, b);
        }
        requireNumeric(left, right);
        if (isNaN(left) || isNaN(right)) {
            return null;
        }
        if (left instanceof FloatValue a && right instanceof FloatValue b) {
            double x = a.value();
            double y = b.value();
            return x == y ? 0 : x < y ? -1 : 1;
        }
        if (left instanceof FloatValue floating && floating.isInfinite()) {
            return floating.value() > 0 ? 1 : -1;
        }
        if (right instanceof FloatValue floating && floating.isInfinite()) {
            return floating.value() > 0 ? -1 : 1;
        }
        if (left instanceof IntValue a && right instanceof IntValue b) {
            return Long.compare(a.value(), b.value());
        }
        return exact(left).compareTo(exact(right));
    }

    private int compareStrings(StringValue left, StringValue right) {
        int[] a = left.codePoints();
        int[] b = right.codePoints();
        int common = Math.min(a.length, b.length);
        for (int index = 0; index < common; index++) {
            int comparison = Integer.compare(a[index], b[index]);
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    private BigInteger floorQuotient(long left, long right) {
        BigInteger a = BigInteger.valueOf(left);
        BigInteger b = BigInteger.valueOf(right);
        BigInteger[] division = a.divideAndRemainder(b);
        if (division[1].signum() != 0 && (left < 0) != (right < 0)) {
            return division[0].subtract(BigInteger.ONE);
        }
        return division[0];
    }

    private long integerPower(long base, long exponent) {
        if (base == 0) {
            return exponent == 0 ? 1 : 0;
        }
        if (base == 1) {
            return 1;
        }
        if (base == -1) {
            return exponent % 2 == 0 ? 1 : -1;
        }
        BigInteger result = BigInteger.ONE;
        BigInteger factor = BigInteger.valueOf(base);
        long remaining = exponent;
        while (remaining > 0) {
            if ((remaining & 1) != 0) {
                result = result.multiply(factor);
                checkIntegerRange(result);
            }
            remaining >>>= 1;
            if (remaining > 0) {
                factor = factor.multiply(factor);
                checkIntegerRange(factor);
            }
        }
        return result.longValueExact();
    }

    private void checkIntegerRange(BigInteger value) {
        if (value.compareTo(LONG_MIN) < 0 || value.compareTo(LONG_MAX) > 0) {
            throw context.failure(VmExecutionStatus.FAILED, "OVERFLOW_ERROR",
                    "Integer exponentiation exceeds the signed 64-bit range");
        }
    }

    private void requireNumeric(Value left, Value right) {
        if (!isNumeric(left) || !isNumeric(right)) {
            throw typeError("Numeric operands are required");
        }
    }

    private boolean isNumeric(Value value) {
        return value instanceof IntValue || value instanceof FloatValue;
    }

    private boolean hasFloat(Value left, Value right) {
        return left instanceof FloatValue || right instanceof FloatValue;
    }

    private boolean isZero(Value value) {
        if (value instanceof IntValue integer) {
            return integer.value() == 0;
        }
        if (value instanceof FloatValue floating) {
            return floating.value() == 0.0;
        }
        return false;
    }

    private boolean isNegative(Value value) {
        if (value instanceof IntValue integer) {
            return integer.value() < 0;
        }
        if (value instanceof FloatValue floating) {
            return floating.value() < 0.0;
        }
        return false;
    }

    private boolean isIntegral(Value value) {
        if (value instanceof IntValue) {
            return true;
        }
        if (value instanceof FloatValue floating) {
            double number = floating.value();
            return Double.isFinite(number) && number == Math.rint(number);
        }
        return false;
    }

    private boolean isNaN(Value value) {
        return value instanceof FloatValue floating && floating.isNaN();
    }

    private boolean isFinite(Value value) {
        return value instanceof IntValue || value instanceof FloatValue floating && !floating.isInfinite()
                && !floating.isNaN();
    }

    private boolean isNonFinite(Value value) {
        return value instanceof FloatValue floating && !Double.isFinite(floating.value());
    }

    private double doubleValue(Value value) {
        if (value instanceof IntValue integer) {
            return integer.value();
        }
        if (value instanceof FloatValue floating) {
            return floating.value();
        }
        throw typeError("Numeric operand is required");
    }

    private BigDecimal exact(Value value) {
        if (value instanceof IntValue integer) {
            return BigDecimal.valueOf(integer.value());
        }
        if (value instanceof FloatValue floating && Double.isFinite(floating.value())) {
            return new BigDecimal(floating.value());
        }
        throw valueError("Exact numeric value is not finite");
    }

    private ExactRatio ratio(Value value) {
        if (value instanceof IntValue integer) {
            return new ExactRatio(BigInteger.valueOf(integer.value()), BigInteger.ONE);
        }
        if (value instanceof FloatValue floating && Double.isFinite(floating.value())) {
            long bits = Double.doubleToRawLongBits(floating.value());
            boolean negative = (bits & SIGN_BIT) != 0;
            int exponentBits = (int) ((bits >>> 52) & 0x7FF);
            BigInteger significand = BigInteger.valueOf(bits & 0x000FFFFFFFFFFFFFL);
            int exponent;
            if (exponentBits == 0) {
                exponent = -1074;
            } else {
                significand = significand.setBit(52);
                exponent = exponentBits - 1023 - 52;
            }
            if (significand.signum() == 0) {
                return new ExactRatio(BigInteger.ZERO, BigInteger.ONE);
            }
            BigInteger numerator = significand;
            BigInteger denominator = BigInteger.ONE;
            if (exponent >= 0) {
                numerator = numerator.shiftLeft(exponent);
            } else {
                denominator = denominator.shiftLeft(-exponent);
            }
            if (negative) {
                numerator = numerator.negate();
            }
            return new ExactRatio(numerator, denominator);
        }
        throw valueError("Exact numeric value is not finite");
    }

    private static BigInteger floor(ExactRatio value) {
        BigInteger[] division = value.numerator().divideAndRemainder(value.denominator());
        if (division[1].signum() != 0 && value.numerator().signum() < 0) {
            return division[0].subtract(BigInteger.ONE);
        }
        return division[0];
    }

    private static double ratioToDouble(BigInteger numerator, BigInteger denominator) {
        if (numerator.signum() == 0) {
            return 0.0;
        }
        boolean negative = numerator.signum() < 0;
        BigInteger n = negative ? numerator.negate() : numerator;
        BigInteger d = denominator;
        int exponent = n.bitLength() - d.bitLength();
        if (compareWithPower(n, d, exponent) < 0) {
            exponent--;
        }
        if (compareWithPower(n, d, exponent + 1) >= 0) {
            exponent++;
        }
        if (exponent > 1023) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        long bits;
        if (exponent >= -1022) {
            int shift = 52 - exponent;
            BigInteger scaledNumerator = shift >= 0 ? n.shiftLeft(shift) : n;
            BigInteger scaledDenominator = shift >= 0 ? d : d.shiftLeft(-shift);
            BigInteger[] division = scaledNumerator.divideAndRemainder(scaledDenominator);
            BigInteger significand = division[0];
            int rounding = division[1].shiftLeft(1).compareTo(scaledDenominator);
            if (rounding > 0 || rounding == 0 && significand.testBit(0)) {
                significand = significand.add(BigInteger.ONE);
            }
            if (significand.equals(TWO_53)) {
                significand = TWO_52;
                exponent++;
            }
            if (exponent > 1023) {
                return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            }
            long fraction = significand.subtract(TWO_52).longValue();
            bits = ((long) (exponent + 1023) << 52) | fraction;
        } else {
            BigInteger[] division = n.shiftLeft(1074).divideAndRemainder(d);
            BigInteger significand = division[0];
            int rounding = division[1].shiftLeft(1).compareTo(d);
            if (rounding > 0 || rounding == 0 && significand.testBit(0)) {
                significand = significand.add(BigInteger.ONE);
            }
            if (significand.signum() == 0) {
                return negative ? -0.0 : 0.0;
            }
            if (significand.compareTo(TWO_52) >= 0) {
                long fraction = significand.subtract(TWO_52).longValue();
                bits = (1L << 52) | fraction;
            } else {
                bits = significand.longValue();
            }
        }
        return Double.longBitsToDouble(bits | (negative ? SIGN_BIT : 0));
    }

    private static int compareWithPower(BigInteger numerator, BigInteger denominator, int exponent) {
        if (exponent >= 0) {
            return numerator.compareTo(denominator.shiftLeft(exponent));
        }
        return numerator.shiftLeft(-exponent).compareTo(denominator);
    }

    private void checkZeroDivisor(Value value) {
        if (isZero(value)) {
            throw context.failure(VmExecutionStatus.FAILED, "ZERO_DIVISION_ERROR",
                    "Division or modulo by zero");
        }
    }

    private VmFailure typeError(String message) {
        return context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR", message);
    }

    private VmFailure valueError(String message) {
        return context.failure(VmExecutionStatus.FAILED, "VALUE_ERROR", message);
    }

    private Value integer(long value) {
        return context.runtime().integer(value);
    }

    private Value integer(BigInteger value) {
        try {
            return integer(value.longValueExact());
        } catch (ArithmeticException exception) {
            throw context.failure(VmExecutionStatus.FAILED, "OVERFLOW_ERROR",
                    "Integer result exceeds the signed 64-bit range");
        }
    }

    private Value floating(double value) {
        return context.runtime().floating(value);
    }

    private Value floating(ExactRatio value) {
        return floating(ratioToDouble(value.numerator(), value.denominator()));
    }

    private Value bool(boolean value) {
        return context.runtime().bool(value);
    }

    private record ExactRatio(BigInteger numerator, BigInteger denominator) {
        private ExactRatio {
            if (denominator.signum() <= 0) {
                throw new IllegalArgumentException("Exact ratio denominator must be positive");
            }
        }

        private ExactRatio multiply(ExactRatio other) {
            return new ExactRatio(numerator.multiply(other.numerator), denominator.multiply(other.denominator));
        }

        private ExactRatio divide(ExactRatio other) {
            BigInteger resultNumerator = numerator.multiply(other.denominator);
            BigInteger resultDenominator = denominator.multiply(other.numerator);
            if (resultDenominator.signum() < 0) {
                resultNumerator = resultNumerator.negate();
                resultDenominator = resultDenominator.negate();
            }
            return new ExactRatio(resultNumerator, resultDenominator);
        }

        private ExactRatio subtract(ExactRatio other) {
            BigInteger resultNumerator = numerator.multiply(other.denominator)
                    .subtract(other.numerator.multiply(denominator));
            return new ExactRatio(resultNumerator, denominator.multiply(other.denominator));
        }

        private ExactRatio power(long exponent) {
            boolean reciprocal = exponent < 0;
            long remaining = reciprocal ? -exponent : exponent;
            ExactRatio result = new ExactRatio(BigInteger.ONE, BigInteger.ONE);
            ExactRatio factor = this;
            while (remaining > 0) {
                if ((remaining & 1) != 0) {
                    result = result.multiply(factor);
                }
                remaining >>>= 1;
                if (remaining > 0) {
                    factor = factor.multiply(factor);
                }
            }
            return reciprocal ? result.reciprocal() : result;
        }

        private ExactRatio reciprocal() {
            if (numerator.signum() < 0) {
                return new ExactRatio(denominator.negate(), numerator.negate());
            }
            return new ExactRatio(denominator, numerator);
        }
    }
}
