package dev.powerup.standalone;

import dev.powerup.runtime.vm.VmOutput;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

final class BoundedOutput implements VmOutput {
    static final class Budget {
        private final long maximumBytes;
        private long writtenBytes;
        private boolean limitExceeded;

        Budget(long maximumBytes) {
            this.maximumBytes = maximumBytes;
        }

        synchronized boolean tryWrite(long bytes) {
            if (limitExceeded || bytes < 0 || writtenBytes > maximumBytes - bytes) {
                limitExceeded = true;
                return false;
            }
            writtenBytes += bytes;
            return true;
        }

        synchronized boolean limitExceeded() {
            return limitExceeded;
        }

        synchronized long writtenBytes() {
            return writtenBytes;
        }
    }

    private final HostServices services;
    private final boolean error;
    private final Budget budget;

    BoundedOutput(HostServices services, boolean error, Budget budget) {
        this.services = Objects.requireNonNull(services, "services");
        this.error = error;
        this.budget = Objects.requireNonNull(budget, "budget");
    }

    @Override
    public boolean write(String line) {
        return write(line, true);
    }

    boolean writeRaw(String text) {
        return write(text, false);
    }

    private boolean write(String text, boolean newline) {
        if (text == null) {
            return false;
        }
        long bytes = text.getBytes(StandardCharsets.UTF_8).length + (newline ? 1 : 0);
        if (!budget.tryWrite(bytes)) {
            return false;
        }
        return error ? services.writeError(text, newline) : services.writeOutput(text, newline);
    }

    boolean limitExceeded() {
        return budget.limitExceeded();
    }

    long writtenBytes() {
        return budget.writtenBytes();
    }
}
