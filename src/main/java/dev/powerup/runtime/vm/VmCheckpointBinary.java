package dev.powerup.runtime.vm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class VmCheckpointBinary {
    private static final int MAX_ITEMS = 1_000_000;

    private VmCheckpointBinary() {
    }

    static byte[] encode(VmCheckpointGraph.Graph graph, long maximumBytes) throws CheckpointException {
        Writer output = new Writer(maximumBytes);
        output.u32(graph.nodes.size());
        output.u32(graph.rootId);
        for (VmCheckpointGraph.Node node : graph.nodes) {
            output.u8(node.type);
            writeNode(output, node);
        }
        return output.toByteArray();
    }

    static VmCheckpointGraph.Graph decode(byte[] bytes, long maximumBytes, long maximumObjects) throws CheckpointException {
        if (bytes.length > maximumBytes) {
            throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Checkpoint graph exceeds its byte limit", -1);
        }
        Reader input = new Reader(bytes, maximumBytes, maximumObjects);
        long count = input.u32();
        long rootId = input.u32();
        if (count <= 0 || count > maximumObjects || count > Integer.MAX_VALUE || count > input.remaining()) {
            throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint node count", 0);
        }
        List<VmCheckpointGraph.Node> nodes = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            int type = input.u8();
            nodes.add(new VmCheckpointGraph.Node(type, readNode(input, type)));
        }
        if (input.remaining() != 0) {
            throw new CheckpointException("CHECKPOINT_INVALID", "Trailing checkpoint graph data", input.position());
        }
        if (rootId <= 0 || rootId > count || rootId > Integer.MAX_VALUE) {
            throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint root ID", 4);
        }
        VmCheckpointGraph.Graph graph = new VmCheckpointGraph.Graph(nodes, (int) rootId);
        validateReferences(graph);
        return graph;
    }

    private static void writeNode(Writer output, VmCheckpointGraph.Node node) throws CheckpointException {
        List<Object> values = node.values;
        switch (node.type) {
            case VmCheckpointGraph.CONTEXT -> {
                require(values, 21, node.type);
                output.string((String) values.get(0));
                output.refs(values.get(1));
                output.ref(values.get(2));
                output.ref(values.get(3));
                output.bool((Boolean) values.get(4));
                output.bool((Boolean) values.get(5));
                output.bool((Boolean) values.get(6));
                output.ref(values.get(7));
                output.ref(values.get(8));
                output.refs(values.get(9));
                output.refs(values.get(10));
                output.refs(values.get(11));
                output.booleans(values.get(12));
                output.refs(values.get(13));
                output.intList(values.get(14));
                output.intList(values.get(15));
                output.i64((Long) values.get(16));
                output.i64((Long) values.get(17));
                output.i64((Long) values.get(18));
                output.bool((Boolean) values.get(19));
                output.ref(values.get(20));
            }
            case VmCheckpointGraph.FRAME -> {
                require(values, 9, node.type);
                output.i64((Long) values.get(0));
                output.i64((Long) values.get(1));
                output.refs(values.get(2));
                output.booleans(values.get(3));
                output.refs(values.get(4));
                output.ref(values.get(5));
                output.ref(values.get(6));
                output.refs(values.get(7));
                output.refs(values.get(8));
            }
            case VmCheckpointGraph.CELL -> {
                require(values, 2, node.type);
                output.ref(values.get(0));
                output.bool((Boolean) values.get(1));
            }
            case VmCheckpointGraph.ENVIRONMENT -> {
                require(values, 4, node.type);
                output.i64((Long) values.get(0));
                output.refs(values.get(1));
                output.ref(values.get(2));
                output.intList(values.get(3));
            }
            case VmCheckpointGraph.CLOSURE -> {
                require(values, 2, node.type);
                output.i64((Long) values.get(0));
                output.ref(values.get(1));
            }
            case VmCheckpointGraph.BUILTIN -> {
                require(values, 1, node.type);
                output.string((String) values.get(0));
            }
            case VmCheckpointGraph.EXCEPTION_REGION -> {
                require(values, 9, node.type);
                output.i64((Long) values.get(0));
                output.i64((Long) values.get(1));
                output.u8((Integer) values.get(2));
                output.u8((Integer) values.get(3));
                output.ref(values.get(4));
                output.i64((Long) values.get(5));
                output.i64((Long) values.get(6));
                output.ref(values.get(7));
                output.i64((Long) values.get(8));
            }
            case VmCheckpointGraph.GUEST_EXCEPTION -> {
                require(values, 3, node.type);
                output.string((String) values.get(0));
                output.string((String) values.get(1));
                output.ref(values.get(2));
            }
            case VmCheckpointGraph.LIST, VmCheckpointGraph.DICT -> {
                require(values, 2, node.type);
                output.refs(values.get(0));
                output.i64((Long) values.get(1));
            }
            case VmCheckpointGraph.RANGE -> {
                require(values, 3, node.type);
                output.i64((Long) values.get(0));
                output.i64((Long) values.get(1));
                output.i64((Long) values.get(2));
            }
            case VmCheckpointGraph.STRING -> {
                require(values, 1, node.type);
                output.string((String) values.get(0));
            }
            case VmCheckpointGraph.INTEGER, VmCheckpointGraph.FLOAT -> {
                require(values, 1, node.type);
                output.i64((Long) values.get(0));
            }
            case VmCheckpointGraph.BOOLEAN -> {
                require(values, 1, node.type);
                output.bool((Boolean) values.get(0));
            }
            case VmCheckpointGraph.NONE -> require(values, 0, node.type);
            case VmCheckpointGraph.ITERATOR -> {
                require(values, 5, node.type);
                output.u8((Integer) values.get(0));
                output.ref(values.get(1));
                output.i64((Long) values.get(2));
                output.i64((Long) values.get(3));
                output.bool((Boolean) values.get(4));
            }
            default -> throw new CheckpointException("CHECKPOINT_INVALID", "Unknown checkpoint node type", -1);
        }
    }

    private static List<Object> readNode(Reader input, int type) throws CheckpointException {
        List<Object> values = new ArrayList<>();
        switch (type) {
            case VmCheckpointGraph.CONTEXT -> {
                values.add(input.string());
                values.add(input.refs());
                values.add(input.ref());
                values.add(input.ref());
                values.add(input.bool());
                values.add(input.bool());
                values.add(input.bool());
                values.add(input.ref());
                values.add(input.ref());
                values.add(input.refs());
                values.add(input.refs());
                values.add(input.refs());
                values.add(input.booleans());
                values.add(input.refs());
                values.add(input.intList());
                values.add(input.intList());
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.bool());
                values.add(input.ref());
            }
            case VmCheckpointGraph.FRAME -> {
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.refs());
                values.add(input.booleans());
                values.add(input.refs());
                values.add(input.ref());
                values.add(input.ref());
                values.add(input.refs());
                values.add(input.refs());
            }
            case VmCheckpointGraph.CELL -> {
                values.add(input.ref());
                values.add(input.bool());
            }
            case VmCheckpointGraph.ENVIRONMENT -> {
                values.add(input.i64());
                values.add(input.refs());
                values.add(input.ref());
                values.add(input.intList());
            }
            case VmCheckpointGraph.CLOSURE -> {
                values.add(input.i64());
                values.add(input.ref());
            }
            case VmCheckpointGraph.BUILTIN -> values.add(input.string());
            case VmCheckpointGraph.EXCEPTION_REGION -> {
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.u8());
                values.add(input.u8());
                values.add(input.ref());
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.ref());
                values.add(input.i64());
            }
            case VmCheckpointGraph.GUEST_EXCEPTION -> {
                values.add(input.string());
                values.add(input.string());
                values.add(input.ref());
            }
            case VmCheckpointGraph.LIST, VmCheckpointGraph.DICT -> {
                values.add(input.refs());
                values.add(input.i64());
            }
            case VmCheckpointGraph.RANGE -> {
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.i64());
            }
            case VmCheckpointGraph.STRING -> values.add(input.string());
            case VmCheckpointGraph.INTEGER, VmCheckpointGraph.FLOAT -> values.add(input.i64());
            case VmCheckpointGraph.BOOLEAN -> values.add(input.bool());
            case VmCheckpointGraph.NONE -> {
            }
            case VmCheckpointGraph.ITERATOR -> {
                values.add(input.u8());
                values.add(input.ref());
                values.add(input.i64());
                values.add(input.i64());
                values.add(input.bool());
            }
            default -> throw new CheckpointException("CHECKPOINT_INVALID", "Unknown checkpoint node type", input.position());
        }
        return values;
    }

    private static void require(List<Object> values, int count, int type) throws CheckpointException {
        if (values.size() != count) {
            throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint node field count for type " + type, -1);
        }
    }

    private static void validateReferences(VmCheckpointGraph.Graph graph) throws CheckpointException {
        if (graph.rootId <= 0 || graph.rootId > graph.nodes.size()
                || graph.nodes.get(graph.rootId - 1).type != VmCheckpointGraph.CONTEXT) {
            throw new CheckpointException("CHECKPOINT_INVALID", "Checkpoint root is not a context", -1);
        }
        for (VmCheckpointGraph.Node node : graph.nodes) {
            validateValue(node.values, graph.nodes.size());
        }
    }

    private static void validateValue(Object value, int nodeCount) throws CheckpointException {
        if (value instanceof VmCheckpointGraph.Ref reference) {
            if (reference.id() <= 0 || reference.id() > nodeCount) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Checkpoint reference is outside the graph", -1);
            }
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                validateValue(element, nodeCount);
            }
        }
    }

    static final class CheckpointException extends Exception {
        private final String code;
        private final long offset;

        CheckpointException(String code, String message, long offset) {
            super(message);
            this.code = code;
            this.offset = offset;
        }

        String code() {
            return code;
        }

        long offset() {
            return offset;
        }
    }

    private static final class Writer {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final long maximum;

        private Writer(long maximum) {
            this.maximum = maximum;
        }

        private void require(long amount) throws CheckpointException {
            if (amount < 0 || output.size() > maximum - amount) {
                throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Checkpoint graph byte limit exceeded", -1);
            }
        }

        private void u8(int value) throws CheckpointException {
            require(1);
            output.write(value & 0xFF);
        }

        private void u32(long value) throws CheckpointException {
            for (int shift = 24; shift >= 0; shift -= 8) {
                u8((int) (value >>> shift));
            }
        }

        private void i64(long value) throws CheckpointException {
            for (int shift = 56; shift >= 0; shift -= 8) {
                u8((int) (value >>> shift));
            }
        }

        private void bool(boolean value) throws CheckpointException {
            u8(value ? 1 : 0);
        }

        private void ref(Object value) throws CheckpointException {
            VmCheckpointGraph.Ref reference = (VmCheckpointGraph.Ref) value;
            if (reference == null) {
                u8(0);
            } else {
                u8(1);
                u32(reference.id());
            }
        }

        private void refObject(Object value) throws CheckpointException {
            ref((VmCheckpointGraph.Ref) value);
        }

        private void refs(Object value) throws CheckpointException {
            if (value == null) {
                u8(0);
                return;
            }
            List<?> references = (List<?>) value;
            u8(1);
            u32(references.size());
            for (Object reference : references) {
                refObject(reference);
            }
        }

        private void booleans(Object value) throws CheckpointException {
            List<?> values = (List<?>) value;
            u32(values.size());
            for (Object item : values) {
                bool((Boolean) item);
            }
        }

        private void intList(Object value) throws CheckpointException {
            List<?> values = (List<?>) value;
            u32(values.size());
            for (Object item : values) {
                i64((Integer) item);
            }
        }

        private void string(String value) throws CheckpointException {
            if (value == null) {
                u8(0);
                return;
            }
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            u8(1);
            u32(bytes.length);
            require(bytes.length);
            output.writeBytes(bytes);
        }

        private byte[] toByteArray() {
            return output.toByteArray();
        }
    }

    private static final class Reader {
        private final byte[] bytes;
        private final int end;
        private final long maximum;
        private final long maximumObjects;
        private int position;

        private Reader(byte[] bytes, long maximum, long maximumObjects) {
            this.bytes = bytes;
            this.end = bytes.length;
            this.maximum = maximum;
            this.maximumObjects = maximumObjects;
        }

        private int position() {
            return position;
        }

        private int remaining() {
            return end - position;
        }

        private void require(int amount) throws CheckpointException {
            if (amount < 0 || amount > remaining() || position > maximum - amount) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Truncated checkpoint graph", position);
            }
        }

        private int u8() throws CheckpointException {
            require(1);
            return bytes[position++] & 0xFF;
        }

        private long u32() throws CheckpointException {
            require(4);
            long value = (long) (bytes[position] & 0xFF) << 24 | (long) (bytes[position + 1] & 0xFF) << 16
                    | (long) (bytes[position + 2] & 0xFF) << 8 | (long) (bytes[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        private long i64() throws CheckpointException {
            require(8);
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = value << 8 | bytes[position + index] & 0xFFL;
            }
            position += 8;
            return value;
        }

        private boolean bool() throws CheckpointException {
            int value = u8();
            if (value > 1) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint boolean", position - 1);
            }
            return value == 1;
        }

        private VmCheckpointGraph.Ref ref() throws CheckpointException {
            int present = u8();
            if (present == 0) {
                return null;
            }
            if (present != 1) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint reference tag", position - 1);
            }
            long id = u32();
            if (id > Integer.MAX_VALUE) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Checkpoint reference is too large", position - 4);
            }
            return new VmCheckpointGraph.Ref((int) id);
        }

        private List<VmCheckpointGraph.Ref> refs() throws CheckpointException {
            int present = u8();
            if (present == 0) {
                return null;
            }
            if (present != 1) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint reference-list tag", position - 1);
            }
            long count = u32();
            if (count > maximumObjects || count > remaining()) {
                throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Invalid checkpoint reference-list length", position - 4);
            }
            List<VmCheckpointGraph.Ref> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                result.add(ref());
            }
            return result;
        }

        private List<Boolean> booleans() throws CheckpointException {
            long count = u32();
            if (count > maximumObjects || count > remaining()) {
                throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Invalid checkpoint boolean-list length", position - 4);
            }
            List<Boolean> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                result.add(bool());
            }
            return result;
        }

        private List<Integer> intList() throws CheckpointException {
            long count = u32();
            if (count > maximumObjects || count > remaining() / 8) {
                throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Invalid checkpoint integer-list length", position - 4);
            }
            List<Integer> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                long value = i64();
                if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                    throw new CheckpointException("CHECKPOINT_INVALID", "Checkpoint integer is out of range", position - 8);
                }
                result.add((int) value);
            }
            return result;
        }

        private String string() throws CheckpointException {
            int present = u8();
            if (present == 0) {
                return null;
            }
            if (present != 1) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint string tag", position - 1);
            }
            long length = u32();
            if (length > remaining() || length > maximum) {
                throw new CheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Invalid checkpoint string length", position - 4);
            }
            require((int) length);
            byte[] bytes = new byte[(int) length];
            System.arraycopy(this.bytes, position, bytes, 0, bytes.length);
            position += bytes.length;
            try {
                String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
                if (!java.util.Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8))) {
                    throw new CheckpointException("CHECKPOINT_INVALID", "Non-canonical checkpoint UTF-8", position - length);
                }
                return value;
            } catch (CharacterCodingException exception) {
                throw new CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint UTF-8", position - length);
            }
        }
    }
}
