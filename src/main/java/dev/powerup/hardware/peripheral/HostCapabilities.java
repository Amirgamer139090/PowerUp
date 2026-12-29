package dev.powerup.hardware.peripheral;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public record HostCapabilities(Optional<Set<DisplayMode>> displayModes,
                               Optional<Set<DisplayMode>> captureModes,
                               Optional<Set<WebcamFormat>> captureFormats,
                               Optional<Set<Integer>> audioSampleRatesHertz,
                               Optional<Set<AudioFormat>> audioFormats) {
    public HostCapabilities {
        Objects.requireNonNull(displayModes, "displayModes");
        Objects.requireNonNull(captureModes, "captureModes");
        Objects.requireNonNull(captureFormats, "captureFormats");
        Objects.requireNonNull(audioSampleRatesHertz, "audioSampleRatesHertz");
        Objects.requireNonNull(audioFormats, "audioFormats");
        displayModes = displayModes.map(HostCapabilities::modes);
        captureModes = captureModes.map(HostCapabilities::modes);
        captureFormats = captureFormats.map(HostCapabilities::webcamFormats);
        audioSampleRatesHertz = audioSampleRatesHertz.map(HostCapabilities::sampleRates);
        audioFormats = audioFormats.map(HostCapabilities::formats);
    }

    public static HostCapabilities unknown() {
        return new HostCapabilities(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static HostCapabilities of(Optional<Set<DisplayMode>> displayModes,
                                      Optional<Set<DisplayMode>> captureModes,
                                      Optional<Set<WebcamFormat>> captureFormats,
                                      Optional<Set<Integer>> audioSampleRatesHertz,
                                      Optional<Set<AudioFormat>> audioFormats) {
        return new HostCapabilities(displayModes, captureModes, captureFormats, audioSampleRatesHertz, audioFormats);
    }

    private static Set<DisplayMode> modes(Set<DisplayMode> values) {
        List<DisplayMode> sorted = new ArrayList<>(Objects.requireNonNull(values, "modes"));
        sorted.sort(Comparator.comparingInt(DisplayMode::widthPixels).thenComparingInt(DisplayMode::heightPixels)
                .thenComparingDouble(mode -> mode.refreshRateHertz().orElse(0)));
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(sorted));
    }

    private static Set<Integer> sampleRates(Set<Integer> values) {
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(new TreeSet<>(
                Objects.requireNonNull(values, "audioSampleRatesHertz"))));
    }

    private static Set<AudioFormat> formats(Set<AudioFormat> values) {
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(values, "audioFormats")));
    }

    private static Set<WebcamFormat> webcamFormats(Set<WebcamFormat> values) {
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(values, "captureFormats")));
    }
}
