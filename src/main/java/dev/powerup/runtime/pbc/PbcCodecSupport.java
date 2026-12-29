package dev.powerup.runtime.pbc;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

final class PbcCodecSupport {
    static final int MAGIC = 0x50424330;
    static final int FOOTER_MAGIC = 0x50424346;
    static final long NO_NAME = 0xFFFFFFFFL;
    static final long NO_OFFSET = 0xFFFFFFFFL;

    private PbcCodecSupport() {
    }

    static final class CodecException extends Exception {
        private final String code;
        private final long offset;

        CodecException(String code, String message, long offset) {
            super(message);
            this.code = code;
            this.offset = offset;
        }

        PbcDiagnostic diagnostic() {
            return new PbcDiagnostic(code, getMessage(), -1, offset);
        }
    }

    static final class Reader {
        private final byte[] data;
        private final int end;
        private int position;

        Reader(byte[] data, int offset, int length) {
            this.data = data;
            this.position = offset;
            this.end = offset + length;
        }

        int position() {
            return position;
        }

        int remaining() {
            return end - position;
        }

        void require(int bytes, String code) throws CodecException {
            if (bytes < 0 || bytes > remaining()) {
                throw new CodecException(code, "Truncated PBC payload", position);
            }
        }

        int u8(String code) throws CodecException {
            require(1, code);
            return data[position++] & 0xFF;
        }

        int u16(String code) throws CodecException {
            require(2, code);
            int value = (data[position] & 0xFF) << 8 | data[position + 1] & 0xFF;
            position += 2;
            return value;
        }

        long u32(String code) throws CodecException {
            require(4, code);
            long value = (long) (data[position] & 0xFF) << 24
                    | (long) (data[position + 1] & 0xFF) << 16
                    | (long) (data[position + 2] & 0xFF) << 8
                    | (long) (data[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        long i64(String code) throws CodecException {
            require(8, code);
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = value << 8 | data[position + index] & 0xFFL;
            }
            position += 8;
            return value;
        }

        byte[] bytes(int length, String code) throws CodecException {
            require(length, code);
            byte[] result = new byte[length];
            System.arraycopy(data, position, result, 0, length);
            position += length;
            return result;
        }

        Reader nested(int length, String code) throws CodecException {
            require(length, code);
            Reader result = new Reader(data, position, length);
            position += length;
            return result;
        }
    }

    static final class Writer {
        private final ByteArrayOutputStream output;

        Writer(int expectedSize) {
            output = new ByteArrayOutputStream(Math.max(0, expectedSize));
        }

        void u8(int value) {
            output.write(value & 0xFF);
        }

        void u16(int value) {
            u8(value >>> 8);
            u8(value);
        }

        void u32(long value) {
            u8((int) (value >>> 24));
            u8((int) (value >>> 16));
            u8((int) (value >>> 8));
            u8((int) value);
        }

        void i64(long value) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                u8((int) (value >>> shift));
            }
        }

        void bytes(byte[] value) {
            output.writeBytes(value);
        }

        byte[] toByteArray() {
            return output.toByteArray();
        }

        int size() {
            return output.size();
        }
    }

    static long crc32(byte[] data, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return crc.getValue();
    }

    static String strictUtf8(byte[] bytes, long maximumBytes, boolean name) throws CodecException {
        if (bytes.length > maximumBytes || name && bytes.length == 0) {
            throw new CodecException(PbcDiagnosticCodes.UTF8_INVALID, "Invalid UTF-8 payload length", -1);
        }
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            if (!java.util.Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8))) {
                throw new CodecException(PbcDiagnosticCodes.UTF8_INVALID, "Non-canonical UTF-8 payload", -1);
            }
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                if (name && character == 0) {
                    throw new CodecException(PbcDiagnosticCodes.NAME_INVALID, "Name contains U+0000", -1);
                }
                if (Character.isHighSurrogate(character)) {
                    if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                        throw new CodecException(PbcDiagnosticCodes.UTF8_INVALID, "Unpaired high surrogate", -1);
                    }
                    index++;
                } else if (Character.isLowSurrogate(character)) {
                    throw new CodecException(PbcDiagnosticCodes.UTF8_INVALID, "Unpaired low surrogate", -1);
                }
            }
            return value;
        } catch (CharacterCodingException exception) {
            throw new CodecException(PbcDiagnosticCodes.UTF8_INVALID, "Invalid UTF-8 payload", -1);
        }
    }

    static int checkedSize(long value, String message) throws CodecException {
        if (value < 0 || value > Integer.MAX_VALUE) {
            throw new CodecException(PbcDiagnosticCodes.CODEC_LIMIT, message, -1);
        }
        return (int) value;
    }

    static long add(long left, long right, String message) throws CodecException {
        long result;
        try {
            result = Math.addExact(left, right);
        } catch (ArithmeticException exception) {
            throw new CodecException(PbcDiagnosticCodes.CODEC_LIMIT, message, -1);
        }
        if (result < 0) {
            throw new CodecException(PbcDiagnosticCodes.CODEC_LIMIT, message, -1);
        }
        return result;
    }

    static long multiply(long left, long right, String message) throws CodecException {
        try {
            long result = Math.multiplyExact(left, right);
            if (result < 0) {
                throw new ArithmeticException();
            }
            return result;
        } catch (ArithmeticException exception) {
            throw new CodecException(PbcDiagnosticCodes.CODEC_LIMIT, message, -1);
        }
    }
}
