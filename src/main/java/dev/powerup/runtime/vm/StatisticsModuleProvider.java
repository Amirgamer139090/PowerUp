package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Native implementation of the "statistics" standard library module.
 */
public final class StatisticsModuleProvider implements NativeModuleProvider {
    @Override
    public String moduleName() {
        return "statistics";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new HashMap<>();

        java.util.function.Function<Value, List<Double>> toDoubles = v -> {
            if (!(v instanceof ListValue list)) {
                throw ctx.typeError("Expected a list of numbers");
            }
            List<Double> result = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                Value item = list.get(i);
                if (item instanceof IntValue iv) {
                    result.add((double) iv.value());
                } else if (item instanceof dev.powerup.runtime.FloatValue fv) {
                    result.add(fv.value());
                } else {
                    throw ctx.typeError("Expected numeric values in list");
                }
            }
            return result;
        };

        exports.put("mean", ctx.nativeFunction("mean", (c, args) -> {
            if (args.size() != 1) throw c.typeError("mean expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            if (data.isEmpty()) throw c.valueError("mean requires at least one data point");
            double sum = 0;
            for (double d : data) sum += d;
            return c.floating(sum / data.size());
        }, 1, 1));

        exports.put("median", ctx.nativeFunction("median", (c, args) -> {
            if (args.size() != 1) throw c.typeError("median expects 1 argument");
            List<Double> data = new ArrayList<>(toDoubles.apply(args.get(0)));
            if (data.isEmpty()) throw c.valueError("median requires at least one data point");
            data.sort(Double::compareTo);
            int n = data.size();
            if (n % 2 == 1) return c.floating(data.get(n / 2));
            return c.floating((data.get(n / 2 - 1) + data.get(n / 2)) / 2.0);
        }, 1, 1));

        exports.put("median_low", ctx.nativeFunction("median_low", (c, args) -> {
            if (args.size() != 1) throw c.typeError("median_low expects 1 argument");
            List<Double> data = new ArrayList<>(toDoubles.apply(args.get(0)));
            if (data.isEmpty()) throw c.valueError("median_low requires at least one data point");
            data.sort(Double::compareTo);
            return c.floating(data.get((data.size() - 1) / 2));
        }, 1, 1));

        exports.put("median_high", ctx.nativeFunction("median_high", (c, args) -> {
            if (args.size() != 1) throw c.typeError("median_high expects 1 argument");
            List<Double> data = new ArrayList<>(toDoubles.apply(args.get(0)));
            if (data.isEmpty()) throw c.valueError("median_high requires at least one data point");
            data.sort(Double::compareTo);
            return c.floating(data.get(data.size() / 2));
        }, 1, 1));

        exports.put("mode", ctx.nativeFunction("mode", (c, args) -> {
            if (args.size() != 1) throw c.typeError("mode expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            if (data.isEmpty()) throw c.valueError("mode requires at least one data point");
            TreeMap<Double, Integer> counts = new TreeMap<>();
            for (double d : data) counts.merge(d, 1, Integer::sum);
            int maxCount = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            // Return the first value with max frequency (smallest value in case of ties)
            for (Map.Entry<Double, Integer> e : counts.entrySet()) {
                if (e.getValue() == maxCount) return c.floating(e.getKey());
            }
            return c.floating(0);
        }, 1, 1));

        exports.put("multimode", ctx.nativeFunction("multimode", (c, args) -> {
            if (args.size() != 1) throw c.typeError("multimode expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            if (data.isEmpty()) throw c.valueError("multimode requires at least one data point");
            TreeMap<Double, Integer> counts = new TreeMap<>();
            for (double d : data) counts.merge(d, 1, Integer::sum);
            int maxCount = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            List<Value> result = new ArrayList<>();
            for (Map.Entry<Double, Integer> e : counts.entrySet()) {
                if (e.getValue() == maxCount) result.add(c.floating(e.getKey()));
            }
            return c.list(result);
        }, 1, 1));

        exports.put("variance", ctx.nativeFunction("variance", (c, args) -> {
            if (args.size() != 1) throw c.typeError("variance expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            int n = data.size();
            if (n < 2) throw c.valueError("variance requires at least two data points");
            double mean = data.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double sum = 0;
            for (double d : data) {
                double diff = d - mean;
                sum += diff * diff;
            }
            return c.floating(sum / (n - 1));
        }, 1, 1));

        exports.put("pvariance", ctx.nativeFunction("pvariance", (c, args) -> {
            if (args.size() != 1) throw c.typeError("pvariance expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            int n = data.size();
            if (n == 0) throw c.valueError("pvariance requires at least one data point");
            double mean = data.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double sum = 0;
            for (double d : data) {
                double diff = d - mean;
                sum += diff * diff;
            }
            return c.floating(sum / n);
        }, 1, 1));

        exports.put("stdev", ctx.nativeFunction("stdev", (c, args) -> {
            if (args.size() != 1) throw c.typeError("stdev expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            int n = data.size();
            if (n < 2) throw c.valueError("stdev requires at least two data points");
            double mean = data.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double sum = 0;
            for (double d : data) {
                double diff = d - mean;
                sum += diff * diff;
            }
            return c.floating(Math.sqrt(sum / (n - 1)));
        }, 1, 1));

        exports.put("pstdev", ctx.nativeFunction("pstdev", (c, args) -> {
            if (args.size() != 1) throw c.typeError("pstdev expects 1 argument");
            List<Double> data = toDoubles.apply(args.get(0));
            int n = data.size();
            if (n == 0) throw c.valueError("pstdev requires at least one data point");
            double mean = data.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double sum = 0;
            for (double d : data) {
                double diff = d - mean;
                sum += diff * diff;
            }
            return c.floating(Math.sqrt(sum / n));
        }, 1, 1));

        return Map.copyOf(exports);
    }
}
