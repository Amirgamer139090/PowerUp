package dev.powerup.runtime.vm;

/**
 * Embedded Power Up! source code for standard library modules.
 * Modules are compiled on first access by StandardLibraryModuleLoader.
 *
 * Currently implemented functions use only existing guest language
 * features (comparison, arithmetic, recursion, int conversion).
 * Functions requiring native math (sqrt, sin, cos, etc.) or string
 * manipulation (which requires string indexing/concatenation not yet
 * supported by the guest language) are deferred.
 */
final class StandardSources {
    private StandardSources() {
    }

    static final String MATH = """
            # Standard library: math
            # Constants
            pi = 3.141592653589793
            e = 2.718281828459045
            tau = 6.283185307179586

            def abs(x):
                if x < 0:
                    return -x
                return x

            def floor(x):
                return int(x)

            def ceil(x):
                i = int(x)
                if i < x:
                    return i + 1
                return i

            def trunc(x):
                return int(x)

            def gcd(a, b):
                a = abs(a)
                b = abs(b)
                while b != 0:
                    t = b
                    b = a % b
                    a = t
                return a

            def lcm(a, b):
                if a == 0 or b == 0:
                    return 0
                return abs(a * b) / gcd(a, b)

            def factorial(n):
                if n < 0:
                    return 0
                result = 1
                i = 1
                while i <= n:
                    result = result * i
                    i = i + 1
                return result

            def pow(x, y):
                return x ** y

            export pi, e, tau, abs, floor, ceil, trunc, gcd, lcm, factorial, pow
            """;

    static final String ITERTOOLS = """
            # Standard library: itertools
            # NOTE: Full iterator protocol support requires native
            # iterator helpers. This module provides basic generators
            # using only supported guest language features.

            def count(start, step):
                value = start
                while value < 1000000:
                    yield value
                    value = value + step

            def repeat(value, times):
                i = 0
                while i < times:
                    yield value
                    i = i + 1

            def enumerate(items, start):
                index = start
                for item in items:
                    yield [index, item]
                    index = index + 1

            export count, repeat, enumerate
            """;

    static final String STATISTICS = """
            # Standard library: statistics
            # NOTE: median/median_low/median_high require list sorting
            # and mutation (append, index assignment) not yet supported
            # by the guest language. Deferred.
            # Implemented: mean, variance, pvariance, stdev, pstdev

            def mean(data):
                n = len(data)
                if n == 0:
                    raise ValueError("mean requires at least one data point")
                total = 0
                for x in data:
                    total = total + x
                return total / n

            def variance(data):
                n = len(data)
                if n < 2:
                    raise ValueError("variance requires at least two data points")
                m = mean(data)
                total = 0
                for x in data:
                    d = x - m
                    total = total + d * d
                return total / (n - 1)

            def pvariance(data):
                n = len(data)
                if n == 0:
                    raise ValueError("pvariance requires at least one data point")
                m = mean(data)
                total = 0
                for x in data:
                    d = x - m
                    total = total + d * d
                return total / n

            def stdev(data):
                return variance(data) ** 0.5

            def pstdev(data):
                return pvariance(data) ** 0.5

            export mean, variance, pvariance, stdev, pstdev
            """;

    static final String JSON = """
            # Standard library: json
            # NOTE: Full JSON parsing requires native string manipulation
            # (indexing, concatenation) not yet available in the guest
            # language. This module is a placeholder.
            # Deferred: loads, dumps
            """;

    static final String RANDOM = """
            # Standard library: random
            # NOTE: Deterministic PRNG requires native implementation
            # for reproducibility and security. Deferred.
            # Deferred: seed, random, randint, randrange, choice, shuffle
            """;

    static final String STRING = """
            # Standard library: string
            # NOTE: String utilities require native string indexing,
            # slicing, and concatenation not yet available in the guest
            # language. Deferred.
            # Deferred: split, join, strip, replace, find, upper, lower, etc.
            """;

    static final String COLLECTIONS = """
            # Standard library: collections
            # NOTE: Counter, defaultdict, deque require new guest value
            # kinds with full GC lifecycle. Deferred.
            """;
}
