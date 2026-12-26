package dev.powerup.hardware;

import dev.powerup.hardware.peripheral.AudioFormat;
import dev.powerup.hardware.peripheral.AudioSpecification;
import dev.powerup.hardware.peripheral.AudioDirection;
import dev.powerup.hardware.peripheral.DisplayMode;
import dev.powerup.hardware.peripheral.DisplaySpecification;
import dev.powerup.hardware.peripheral.DisplayTechnology;
import dev.powerup.hardware.peripheral.GenericPeripheralSpecification;
import dev.powerup.hardware.peripheral.KeyboardCapability;
import dev.powerup.hardware.peripheral.KeyboardLayout;
import dev.powerup.hardware.peripheral.KeyboardSpecification;
import dev.powerup.hardware.peripheral.MouseSensorClass;
import dev.powerup.hardware.peripheral.MouseSpecification;
import dev.powerup.hardware.peripheral.PeripheralCapability;
import dev.powerup.hardware.peripheral.PeripheralCategory;
import dev.powerup.hardware.peripheral.PeripheralPerformance;
import dev.powerup.hardware.peripheral.PeripheralSpecification;
import dev.powerup.hardware.peripheral.PrinterSpecification;
import dev.powerup.hardware.peripheral.PrintMode;
import dev.powerup.hardware.peripheral.WebcamFormat;
import dev.powerup.hardware.peripheral.WebcamSpecification;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

public final class PeripheralPerformanceCodec {
    private static final int MAX_COLLECTION = 64;

    private PeripheralPerformanceCodec() {
    }

    public static void write(DataOutputStream output, PeripheralPerformance performance) throws IOException {
        PeripheralSpecification specification = performance.specification();
        HardwareCodecIO.writeEnum(output, specification.category());
        if (specification instanceof DisplaySpecification display) {
            writeOptionalMode(output, display.nativeMode());
            output.writeByte(display.supportedModes().size());
            for (DisplayMode mode : display.supportedModes().stream().sorted(ModeOrder.INSTANCE).toList()) {
                writeMode(output, mode);
            }
            HardwareCodecIO.writeEnum(output, display.technology());
            writeEnumSet(output, display.inputProtocols());
            writeOptionalBoolean(output, display.audioOutput());
        } else if (specification instanceof KeyboardSpecification keyboard) {
            HardwareCodecIO.writeEnum(output, keyboard.layout());
            writeEnumSet(output, keyboard.capabilities());
            HardwareCodecIO.writeOptionalDouble(output, keyboard.pollingRateHertz());
        } else if (specification instanceof MouseSpecification mouse) {
            HardwareCodecIO.writeEnum(output, mouse.sensorClass());
            HardwareCodecIO.writeOptionalDouble(output, mouse.minimumDpi());
            HardwareCodecIO.writeOptionalDouble(output, mouse.maximumDpi());
            output.writeInt(mouse.buttons());
            HardwareCodecIO.writeOptionalDouble(output, mouse.pollingRateHertz());
        } else if (specification instanceof AudioSpecification audio) {
            HardwareCodecIO.writeEnum(output, audio.category());
            HardwareCodecIO.writeEnum(output, audio.direction());
            output.writeInt(audio.channels());
            writeIntSet(output, audio.sampleRatesHertz());
            writeEnumSet(output, audio.formats());
            writeOptionalBoolean(output, audio.microphoneCapable());
        } else if (specification instanceof WebcamSpecification webcam) {
            writeOptionalMode(output, webcam.nativeMode());
            writeIntSet(output, webcam.frameRatesHertz());
            writeEnumSet(output, webcam.formats());
            writeOptionalBoolean(output, webcam.audioCapability());
        } else if (specification instanceof PrinterSpecification printer) {
            writeEnumSet(output, printer.modes());
            writeOptionalInt(output, printer.horizontalDpi());
            writeOptionalInt(output, printer.verticalDpi());
            writeOptionalBoolean(output, printer.color());
        } else if (specification instanceof GenericPeripheralSpecification generic) {
            HardwareCodecIO.writeEnum(output, generic.category());
            writeEnumSet(output, generic.capabilities());
            writeOptionalLong(output, generic.capacityBytes());
            writeOptionalInt(output, generic.portCount());
            writeEnumSet(output, generic.wirelessProtocols());
        } else {
            throw new IOException("Unsupported peripheral specification");
        }
    }

    public static PeripheralPerformance read(DataInputStream input) throws IOException {
        PeripheralCategory category = HardwareCodecIO.readEnum(input, PeripheralCategory.class);
        PeripheralSpecification specification = switch (category) {
            case DISPLAY -> readDisplay(input);
            case KEYBOARD -> readKeyboard(input);
            case MOUSE -> readMouse(input);
            case HEADSET, HEADPHONES, MICROPHONE, SPEAKERS -> readAudio(input, category);
            case WEBCAM -> readWebcam(input);
            case PRINTER -> readPrinter(input);
            case EXTERNAL_STORAGE, GAME_CONTROLLER, USB_HUB, NETWORK_ADAPTER, OTHER -> readGeneric(input, category);
        };
        return new PeripheralPerformance(specification);
    }

    private static DisplaySpecification readDisplay(DataInputStream input) throws IOException {
        Optional<DisplayMode> nativeMode = readOptionalMode(input);
        int modeCount = input.readUnsignedByte();
        if (modeCount > MAX_COLLECTION || modeCount > input.available()) {
            throw new IOException("Invalid display mode count");
        }
        Set<DisplayMode> modes = new LinkedHashSet<>();
        for (int index = 0; index < modeCount; index++) {
            if (!modes.add(readMode(input))) {
                throw new IOException("Duplicate display mode");
            }
        }
        DisplayTechnology technology = HardwareCodecIO.readEnum(input, DisplayTechnology.class);
        Set<HardwareInterfaceSpec.Protocol> protocols = readEnumSet(input, HardwareInterfaceSpec.Protocol.class);
        Optional<Boolean> audio = readOptionalBoolean(input);
        return new DisplaySpecification(nativeMode, modes, technology, protocols, audio);
    }

    private static KeyboardSpecification readKeyboard(DataInputStream input) throws IOException {
        KeyboardLayout layout = HardwareCodecIO.readEnum(input, KeyboardLayout.class);
        Set<KeyboardCapability> capabilities = readEnumSet(input, KeyboardCapability.class);
        return new KeyboardSpecification(layout, capabilities, HardwareCodecIO.readOptionalDouble(input));
    }

    private static MouseSpecification readMouse(DataInputStream input) throws IOException {
        MouseSensorClass sensor = HardwareCodecIO.readEnum(input, MouseSensorClass.class);
        OptionalDouble minimum = HardwareCodecIO.readOptionalDouble(input);
        OptionalDouble maximum = HardwareCodecIO.readOptionalDouble(input);
        int buttons = input.readInt();
        return new MouseSpecification(sensor, minimum, maximum, buttons, HardwareCodecIO.readOptionalDouble(input));
    }

    private static AudioSpecification readAudio(DataInputStream input, PeripheralCategory expected) throws IOException {
        PeripheralCategory category = HardwareCodecIO.readEnum(input, PeripheralCategory.class);
        if (category != expected) {
            throw new IOException("Audio peripheral category mismatch");
        }
        AudioDirection direction = HardwareCodecIO.readEnum(input, AudioDirection.class);
        int channels = input.readInt();
        Set<Integer> sampleRates = readIntSet(input);
        Set<AudioFormat> formats = readEnumSet(input, AudioFormat.class);
        return new AudioSpecification(category, direction, channels, sampleRates, formats, readOptionalBoolean(input));
    }

    private static WebcamSpecification readWebcam(DataInputStream input) throws IOException {
        Optional<DisplayMode> nativeMode = readOptionalMode(input);
        Set<Integer> frameRates = readIntSet(input);
        Set<WebcamFormat> formats = readEnumSet(input, WebcamFormat.class);
        return new WebcamSpecification(nativeMode, frameRates, formats, readOptionalBoolean(input));
    }

    private static PrinterSpecification readPrinter(DataInputStream input) throws IOException {
        Set<PrintMode> modes = readEnumSet(input, PrintMode.class);
        OptionalInt horizontal = readOptionalInt(input);
        OptionalInt vertical = readOptionalInt(input);
        return new PrinterSpecification(modes, horizontal, vertical, readOptionalBoolean(input));
    }

    private static GenericPeripheralSpecification readGeneric(DataInputStream input, PeripheralCategory expected)
            throws IOException {
        PeripheralCategory category = HardwareCodecIO.readEnum(input, PeripheralCategory.class);
        if (category != expected) {
            throw new IOException("Generic peripheral category mismatch");
        }
        Set<PeripheralCapability> capabilities = readEnumSet(input, PeripheralCapability.class);
        OptionalLong capacity = readOptionalLong(input);
        OptionalInt ports = readOptionalInt(input);
        Set<HardwareInterfaceSpec.Protocol> wireless = readEnumSet(input, HardwareInterfaceSpec.Protocol.class);
        return new GenericPeripheralSpecification(category, capabilities, capacity, ports, wireless);
    }

    private static void writeMode(DataOutputStream output, DisplayMode mode) throws IOException {
        output.writeInt(mode.widthPixels());
        output.writeInt(mode.heightPixels());
        HardwareCodecIO.writeOptionalDouble(output, mode.refreshRateHertz());
    }

    private static DisplayMode readMode(DataInputStream input) throws IOException {
        return new DisplayMode(input.readInt(), input.readInt(), HardwareCodecIO.readOptionalDouble(input));
    }

    private static void writeOptionalMode(DataOutputStream output, Optional<DisplayMode> mode) throws IOException {
        output.writeBoolean(mode.isPresent());
        if (mode.isPresent()) {
            writeMode(output, mode.orElseThrow());
        }
    }

    private static Optional<DisplayMode> readOptionalMode(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(readMode(input)) : Optional.empty();
    }

    private static void writeOptionalBoolean(DataOutputStream output, Optional<Boolean> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeBoolean(value.orElseThrow());
        }
    }

    private static Optional<Boolean> readOptionalBoolean(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(input.readBoolean()) : Optional.empty();
    }

    private static void writeOptionalInt(DataOutputStream output, OptionalInt value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeInt(value.getAsInt());
        }
    }

    private static OptionalInt readOptionalInt(DataInputStream input) throws IOException {
        return input.readBoolean() ? OptionalInt.of(input.readInt()) : OptionalInt.empty();
    }

    private static void writeOptionalLong(DataOutputStream output, OptionalLong value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeLong(value.getAsLong());
        }
    }

    private static OptionalLong readOptionalLong(DataInputStream input) throws IOException {
        return input.readBoolean() ? OptionalLong.of(input.readLong()) : OptionalLong.empty();
    }

    private static <E extends Enum<E>> void writeEnumSet(DataOutputStream output, Set<E> values) throws IOException {
        if (values.size() > MAX_COLLECTION) {
            throw new IOException("Peripheral enum set exceeds its bound");
        }
        output.writeByte(values.size());
        List<E> sorted = values.stream().sorted((left, right) -> left.name().compareTo(right.name())).toList();
        for (E value : sorted) {
            HardwareCodecIO.writeEnum(output, value);
        }
    }

    private static <E extends Enum<E>> Set<E> readEnumSet(DataInputStream input, Class<E> type) throws IOException {
        int count = input.readUnsignedByte();
        if (count > MAX_COLLECTION || count > input.available()) {
            throw new IOException("Invalid peripheral enum set count");
        }
        EnumSet<E> result = EnumSet.noneOf(type);
        for (int index = 0; index < count; index++) {
            if (!result.add(HardwareCodecIO.readEnum(input, type))) {
                throw new IOException("Duplicate peripheral enum value");
            }
        }
        return java.util.Collections.unmodifiableSet(result);
    }

    private static void writeIntSet(DataOutputStream output, Set<Integer> values) throws IOException {
        if (values.size() > MAX_COLLECTION) {
            throw new IOException("Peripheral integer set exceeds its bound");
        }
        output.writeByte(values.size());
        for (int value : values.stream().sorted().toList()) {
            output.writeInt(value);
        }
    }

    private static Set<Integer> readIntSet(DataInputStream input) throws IOException {
        int count = input.readUnsignedByte();
        if (count > MAX_COLLECTION || count > input.available() / 4) {
            throw new IOException("Invalid peripheral integer set count");
        }
        Set<Integer> result = new LinkedHashSet<>();
        for (int index = 0; index < count; index++) {
            if (!result.add(input.readInt())) {
                throw new IOException("Duplicate peripheral integer value");
            }
        }
        return java.util.Collections.unmodifiableSet(result);
    }

    private static final class ModeOrder implements java.util.Comparator<DisplayMode> {
        private static final ModeOrder INSTANCE = new ModeOrder();

        @Override
        public int compare(DisplayMode left, DisplayMode right) {
            int byWidth = Integer.compare(left.widthPixels(), right.widthPixels());
            if (byWidth != 0) {
                return byWidth;
            }
            int byHeight = Integer.compare(left.heightPixels(), right.heightPixels());
            if (byHeight != 0) {
                return byHeight;
            }
            return Double.compare(left.refreshRateHertz().orElse(0), right.refreshRateHertz().orElse(0));
        }
    }
}
