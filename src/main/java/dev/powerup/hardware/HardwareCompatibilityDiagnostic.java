package dev.powerup.hardware;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record HardwareCompatibilityDiagnostic(HardwareCompatibilityDimension dimension, String code, String message,
                                               List<ComponentRef> components, List<Value> values) {
    private static final java.util.regex.Pattern CODE = java.util.regex.Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public HardwareCompatibilityDiagnostic {
        Objects.requireNonNull(dimension, "dimension");
        code = HardwareSpecSupport.text("code", code, 64);
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Diagnostic code must use stable upper-case identifier syntax");
        }
        message = HardwareSpecSupport.text("message", message, 512);
        List<ComponentRef> sortedComponents = new ArrayList<>(Objects.requireNonNull(components, "components"));
        sortedComponents.sort(Comparator.comparing((ComponentRef value) -> value.modelKey().modelId())
                .thenComparingInt(value -> value.modelKey().revision())
                .thenComparing(value -> value.instanceId().map(UUID::toString).orElse("")));
        components = List.copyOf(sortedComponents);
        List<Value> sortedValues = new ArrayList<>(Objects.requireNonNull(values, "values"));
        sortedValues.sort(Comparator.comparing(Value::name).thenComparing(Value::value).thenComparing(Value::unit));
        values = List.copyOf(sortedValues);
        if (components.size() > 64 || values.size() > 32) {
            throw new IllegalArgumentException("Diagnostic evidence exceeds the supported bound");
        }
    }

    public static HardwareCompatibilityDiagnostic of(HardwareCompatibilityDimension dimension, String code,
                                                      String message, List<HardwareComponentInstance> instances,
                                                      List<Value> values) {
        return new HardwareCompatibilityDiagnostic(dimension, code, message,
                instances.stream().map(ComponentRef::of).toList(), values);
    }

    public static HardwareCompatibilityDiagnostic of(HardwareCompatibilityDimension dimension, String code,
                                                      String message, HardwareComponentInstance instance) {
        return of(dimension, code, message, List.of(instance), List.of());
    }

    public record ComponentRef(HardwareModelKey modelKey, Optional<UUID> instanceId) {
        public ComponentRef {
            Objects.requireNonNull(modelKey, "modelKey");
            Objects.requireNonNull(instanceId, "instanceId");
        }

        public static ComponentRef of(HardwareComponentInstance instance) {
            Objects.requireNonNull(instance, "instance");
            return new ComponentRef(instance.modelKey(), Optional.of(instance.id()));
        }

        public static ComponentRef of(HardwareModel model) {
            Objects.requireNonNull(model, "model");
            return new ComponentRef(model.key(), Optional.empty());
        }
    }

    public record Value(String name, String value, String unit) {
        public Value {
            name = HardwareSpecSupport.text("name", name, 64);
            value = HardwareSpecSupport.text("value", value, 128);
            Objects.requireNonNull(unit, "unit");
            if (unit.length() > 32) {
                throw new IllegalArgumentException("Diagnostic value unit is too long");
            }
            for (int index = 0; index < unit.length(); index++) {
                if (Character.isISOControl(unit.charAt(index))) {
                    throw new IllegalArgumentException("Diagnostic value unit contains a control character");
                }
            }
        }

        public static Value number(String name, double value, String unit) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Diagnostic numeric value must be finite");
            }
            return new Value(name, BigDecimal.valueOf(value).stripTrailingZeros().toPlainString(), unit);
        }

        public static Value text(String name, String value) {
            return new Value(name, value, "");
        }
    }
}
