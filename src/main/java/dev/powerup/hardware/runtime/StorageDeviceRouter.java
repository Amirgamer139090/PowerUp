package dev.powerup.hardware.runtime;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.StorageQuota;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.OptionalDouble;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

public final class StorageDeviceRouter implements StorageBackend {
    private final List<Device> devices;
    private final Device defaultDevice;
    private final Map<String, Device> byKey;

    public StorageDeviceRouter(List<Device> devices, String defaultKey) {
        Objects.requireNonNull(devices, "devices");
        Objects.requireNonNull(defaultKey, "defaultKey");
        if (devices.isEmpty() || devices.size() > 64) {
            throw new IllegalArgumentException("Storage router requires one to 64 devices");
        }
        this.devices = List.copyOf(devices);
        this.byKey = new HashMap<>();
        for (Device device : devices) {
            if (byKey.putIfAbsent(device.key(), device) != null) {
                throw new IllegalArgumentException("Duplicate storage device key");
            }
        }
        this.defaultDevice = byKey.get(defaultKey);
        if (defaultDevice == null) {
            throw new IllegalArgumentException("Unknown default storage device");
        }
    }

    @Override
    public byte[] read(StorageIdentifier id) {
        Device device = route(id);
        byte[] result = device.backend().read(id);
        device.recordRead(result.length);
        return result;
    }

    @Override
    public void write(StorageIdentifier id, byte[] payload) {
        Device device = route(id);
        device.backend().write(id, payload);
        device.recordWrite(payload.length);
    }

    @Override
    public void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
        Device device = route(id);
        device.backend().atomicReplace(id, payload, expectedGeneration);
        device.recordWrite(payload.length);
    }

    @Override
    public boolean delete(StorageIdentifier id) {
        return route(id).backend().delete(id);
    }

    @Override
    public boolean exists(StorageIdentifier id) {
        return route(id).backend().exists(id);
    }

    @Override
    public StorageMetadata metadata(StorageIdentifier id) {
        return route(id).backend().metadata(id);
    }

    @Override
    public StorageQuota quota() {
        long used = 0;
        long capacity = 0;
        int records = 0;
        int maximumRecords = 0;
        for (Device device : devices) {
            StorageQuota quota = device.backend().quota();
            used = Math.addExact(used, quota.usedBytes());
            capacity = Math.addExact(capacity, quota.quotaBytes());
            records = Math.addExact(records, quota.recordCount());
            maximumRecords = Math.addExact(maximumRecords, quota.maxRecords());
        }
        return new StorageQuota(used, capacity, records, maximumRecords);
    }

    @Override
    public List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
        if (limit <= 0 || limit > 256) {
            throw new StorageException("LIMIT_EXCEEDED", "Invalid storage listing limit");
        }
        List<StorageMetadata> result = new ArrayList<>();
        for (Device device : devices) {
            device.requireAvailable();
            result.addAll(device.backend().list(namespace, prefix, after, Math.min(limit, 256)));
        }
        result.sort(Comparator.comparing(metadata -> metadata.id().value()));
        if (after != null) {
            result.removeIf(metadata -> metadata.id().value().compareTo(after.value()) <= 0);
        }
        if (result.size() > limit) {
            return List.copyOf(result.subList(0, limit));
        }
        return List.copyOf(result);
    }

    @Override
    public void recover() {
        for (Device device : devices) {
            if (!device.unavailable()) {
                device.backend().recover();
            }
        }
    }

    public void resetModeledIo() {
        for (Device device : devices) {
            device.modeledIoNanoseconds = 0;
        }
    }

    public long modeledIoNanoseconds() {
        long total = 0;
        for (Device device : devices) {
            total = saturatedAdd(total, device.modeledIoNanoseconds);
        }
        return total;
    }

    public long readOperations() {
        long total = 0;
        for (Device device : devices) {
            total = saturatedAdd(total, device.readOperations);
        }
        return total;
    }

    public long writeOperations() {
        long total = 0;
        for (Device device : devices) {
            total = saturatedAdd(total, device.writeOperations);
        }
        return total;
    }

    public void setUnavailable(String key, boolean unavailable) {
        Device device = byKey.get(key);
        if (device == null) {
            throw new IllegalArgumentException("Unknown storage device");
        }
        device.unavailable = unavailable;
    }

    public void setAllUnavailable(boolean unavailable) {
        for (Device device : devices) {
            device.unavailable = unavailable;
        }
    }

    public boolean isUnavailable(String key) {
        Device device = byKey.get(key);
        return device == null || device.unavailable;
    }

    public List<String> deviceKeys() {
        return devices.stream().map(Device::key).toList();
    }

    private static long operationCost(int bytes, double megabytesPerSecond, OptionalDouble latencyNanoseconds) {
        if (bytes < 0 || !Double.isFinite(megabytesPerSecond) || megabytesPerSecond <= 0) {
            return 0;
        }
        long cost = 0;
        if (latencyNanoseconds.isPresent() && Double.isFinite(latencyNanoseconds.getAsDouble())) {
            try {
                cost = BigDecimal.valueOf(latencyNanoseconds.getAsDouble()).setScale(0, RoundingMode.CEILING)
                        .longValueExact();
            } catch (ArithmeticException error) {
                cost = Long.MAX_VALUE;
            }
        }
        if (bytes == 0) {
            return cost;
        }
        BigDecimal rate = BigDecimal.valueOf(megabytesPerSecond).multiply(BigDecimal.valueOf(1_048_576L));
        try {
            long transfer = BigDecimal.valueOf(bytes).multiply(BigDecimal.valueOf(1_000_000_000L))
                    .divide(rate, 0, RoundingMode.CEILING).longValueExact();
            if (transfer > 0 && cost > Long.MAX_VALUE - transfer) {
                return Long.MAX_VALUE;
            }
            return cost + transfer;
        } catch (ArithmeticException error) {
            return Long.MAX_VALUE;
        }
    }

    private static long saturatedAdd(long first, long second) {
        if (second > 0 && first > Long.MAX_VALUE - second) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private Device route(StorageIdentifier id) {
        if (id.isData()) {
            String key = dataDeviceKey(id.path());
            Device selected = key == null ? null : byKey.get(key);
            if (selected != null) {
                selected.requireAvailable();
                return selected;
            }
        }
        defaultDevice.requireAvailable();
        return defaultDevice;
    }

    private String dataDeviceKey(String path) {
        String guestPath = null;
        if (path.startsWith("vfs/f/") || path.startsWith("vfs/d/")) {
            String encoded = path.substring(path.indexOf('/') + 1 + 2);
            try {
                if (encoded.startsWith("v1")) {
                    guestPath = new String(Base64.getUrlDecoder().decode(encoded.substring(2)), StandardCharsets.UTF_8);
                } else {
                    StringBuilder decoded = new StringBuilder();
                    for (String segment : encoded.split("/")) {
                        if (segment.length() < 2 || segment.charAt(0) != 's') {
                            return null;
                        }
                        decoded.append('/').append(new String(Base64.getUrlDecoder().decode(segment.substring(1)),
                                StandardCharsets.UTF_8));
                    }
                    guestPath = decoded.toString();
                }
            } catch (IllegalArgumentException error) {
                return null;
            }
        } else {
            int separator = path.indexOf('/');
            return separator < 0 ? path : path.substring(0, separator);
        }
        if (guestPath == null) {
            return null;
        }
        String[] segments = guestPath.split("/");
        if (segments.length >= 3 && segments[0].isEmpty() && segments[1].equals("data")) {
            return segments[2];
        }
        return null;
    }

    public static final class Device {
        private final String key;
        private final StorageBackend backend;
        private final double readMegabytesPerSecond;
        private final double writeMegabytesPerSecond;
        private final OptionalDouble latencyNanoseconds;
        private boolean unavailable;
        private long modeledIoNanoseconds;
        private long readOperations;
        private long writeOperations;

        public Device(String key, StorageBackend backend) {
            this(key, backend, 0, 0, OptionalDouble.empty());
        }

        public Device(String key, StorageBackend backend, double readMegabytesPerSecond,
                      double writeMegabytesPerSecond, OptionalDouble latencyNanoseconds) {
            this.key = Objects.requireNonNull(key, "key");
            this.backend = Objects.requireNonNull(backend, "backend");
            this.readMegabytesPerSecond = readMegabytesPerSecond;
            this.writeMegabytesPerSecond = writeMegabytesPerSecond;
            this.latencyNanoseconds = Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        }

        public String key() {
            return key;
        }

        public StorageBackend backend() {
            return backend;
        }

        public boolean unavailable() {
            return unavailable;
        }

        private void recordRead(int bytes) {
            readOperations = saturatedAdd(readOperations, 1);
            modeledIoNanoseconds = saturatedAdd(modeledIoNanoseconds,
                    operationCost(bytes, readMegabytesPerSecond, latencyNanoseconds));
        }

        private void recordWrite(int bytes) {
            writeOperations = saturatedAdd(writeOperations, 1);
            modeledIoNanoseconds = saturatedAdd(modeledIoNanoseconds,
                    operationCost(bytes, writeMegabytesPerSecond, latencyNanoseconds));
        }

        private void requireAvailable() {
            if (unavailable) {
                throw new StorageException("DEVICE_UNAVAILABLE", "Storage device is unavailable");
            }
        }
    }
}
