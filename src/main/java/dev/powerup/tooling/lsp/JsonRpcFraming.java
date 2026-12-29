package dev.powerup.tooling.lsp;

import dev.powerup.tooling.json.Json;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class JsonRpcFraming {
    public static final int MAX_MESSAGE_BYTES = 1_000_000;
    public static final int MAX_HEADER_BYTES = 8_192;

    private JsonRpcFraming() {
    }

    public static String encode(Object message) {
        String json = Json.stringify(message);
        int length = json.getBytes(StandardCharsets.UTF_8).length;
        if (length > MAX_MESSAGE_BYTES) {
            throw new IllegalArgumentException("JSON-RPC message is too large");
        }
        return "Content-Length: " + length + "\r\n\r\n" + json;
    }

    public static String decode(String framed) {
        Decoder decoder = new Decoder();
        byte[] bytes = framed.getBytes(StandardCharsets.UTF_8);
        decoder.feed(bytes, 0, bytes.length);
        String result = decoder.next();
        if (result == null || decoder.next() != null) {
            throw new IllegalArgumentException("Expected exactly one JSON-RPC frame");
        }
        return result;
    }

    public static final class Decoder {
        private byte[] pending = new byte[0];

        public void feed(byte[] bytes, int offset, int length) {
            if (bytes == null || offset < 0 || length < 0 || offset + length > bytes.length) {
                throw new IllegalArgumentException("Invalid input buffer");
            }
            if (length == 0) {
                return;
            }
            if (pending.length + length > MAX_MESSAGE_BYTES + MAX_HEADER_BYTES) {
                pending = new byte[0];
                throw new IllegalArgumentException("JSON-RPC frame exceeds limit");
            }
            pending = Arrays.copyOf(pending, pending.length + length);
            System.arraycopy(bytes, offset, pending, pending.length - length, length);
        }

        public String next() {
            int headerEnd = findHeaderEnd();
            if (headerEnd < 0) {
                if (pending.length > MAX_HEADER_BYTES) {
                    pending = new byte[0];
                    throw new IllegalArgumentException("JSON-RPC header is too large");
                }
                return null;
            }
            int separatorLength = separatorLength(headerEnd);
            String header = new String(pending, 0, headerEnd, StandardCharsets.ISO_8859_1);
            int contentLength = contentLength(header);
            int bodyStart = headerEnd + separatorLength;
            long frameEnd = (long) bodyStart + contentLength;
            if (frameEnd > MAX_MESSAGE_BYTES + MAX_HEADER_BYTES) {
                pending = new byte[0];
                throw new IllegalArgumentException("JSON-RPC message is too large");
            }
            if (pending.length < frameEnd) {
                return null;
            }
            String body;
            try {
                body = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(pending, bodyStart, contentLength)).toString();
            } catch (CharacterCodingException error) {
                pending = Arrays.copyOfRange(pending, (int) frameEnd, pending.length);
                throw new IllegalArgumentException("JSON-RPC body is not valid UTF-8", error);
            }
            pending = Arrays.copyOfRange(pending, (int) frameEnd, pending.length);
            return body;
        }

        private int findHeaderEnd() {
            for (int index = 0; index + 3 < pending.length; index++) {
                if (pending[index] == '\r' && pending[index + 1] == '\n'
                        && pending[index + 2] == '\r' && pending[index + 3] == '\n') {
                    return index;
                }
            }
            for (int index = 0; index + 1 < pending.length; index++) {
                if (pending[index] == '\n' && pending[index + 1] == '\n') {
                    return index;
                }
            }
            return -1;
        }

        private int separatorLength(int headerEnd) {
            return headerEnd + 3 < pending.length && pending[headerEnd] == '\r' ? 4 : 2;
        }

        private int contentLength(String header) {
            Integer result = null;
            for (String line : header.split("\\r?\\n")) {
                int colon = line.indexOf(':');
                if (colon < 0) {
                    continue;
                }
                if (!line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    continue;
                }
                if (result != null) {
                    throw new IllegalArgumentException("Duplicate Content-Length header");
                }
                try {
                    result = Integer.valueOf(line.substring(colon + 1).trim());
                } catch (NumberFormatException error) {
                    throw new IllegalArgumentException("Invalid Content-Length header", error);
                }
            }
            if (result == null || result < 0 || result > MAX_MESSAGE_BYTES) {
                throw new IllegalArgumentException("Missing or invalid Content-Length header");
            }
            return result;
        }
    }
}
