package dev.powerup.runtime.vm;

@FunctionalInterface
public interface VmOutput {
    int MAX_LINE_CHARS = 512;

    boolean write(String line);
}
