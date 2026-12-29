package dev.powerup.runtime.vm;

import dev.powerup.runtime.MemoryError;
import dev.powerup.runtime.RuntimeError;
import dev.powerup.runtime.pbc.PbcDiagnostic;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcCodec;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

/** Encodes and restores bounded, verified VM suspension records. */
public final class VmCheckpointCodec {
    private static final byte[] MAGIC = new byte[]{'V', 'M', 'C', 'K', 'P', 'T', '1', 0};
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 90;
    private static final int FOOTER_SIZE = 4;
    private static final int OVERHEAD = HEADER_SIZE + FOOTER_SIZE;
    private static final int HASH_BYTES = 32;

    private VmCheckpointCodec() {
    }

    public static VmCheckpointResult encode(VmExecutionSession session, VmCheckpointProfile profile) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(profile, "profile");
        try {
            VmExecutionContext context = session.context();
            if (!context.checkpointEligible()) {
                return VmCheckpointResult.failure(List.of(diagnostic("CHECKPOINT_NOT_ELIGIBLE",
                        "VM session is not at a checkpointable suspension point")));
            }
            if (context.moduleView().formatVersion() == PbcModule.FORMAT_V2) {
                return VmCheckpointResult.failure(List.of(diagnostic("CHECKPOINT_NOT_ELIGIBLE",
                        "V2 suspended execution state requires a future checkpoint representation")));
            }
            PbcModule module = context.moduleView().module();
            PbcEncodingResult encoded = PbcCodec.encode(module, context.profile().verificationProfile());
            if (!encoded.isSuccess()) {
                return VmCheckpointResult.failure(diagnostics(encoded.diagnostics()));
            }
            byte[] moduleHash = sha256(encoded.bytesOrThrow());
            byte[] profileHash = sha256(profileString(context.profile()));
            VmCheckpointGraph.Graph graph = new VmCheckpointGraph.Builder().build(context.checkpointState(), profile);
            long maximumPayload = profile.maxBytes() - OVERHEAD;
            if (maximumPayload <= 0 || maximumPayload > Integer.MAX_VALUE - OVERHEAD) {
                return VmCheckpointResult.failure(List.of(diagnostic("CHECKPOINT_LIMIT_EXCEEDED",
                        "Checkpoint byte limit is too small for the envelope")));
            }
            byte[] payload = VmCheckpointBinary.encode(graph, maximumPayload);
            byte[] record = envelope(moduleHash, profileHash, payload);
            if (record.length > profile.maxBytes()) {
                return VmCheckpointResult.failure(List.of(diagnostic("CHECKPOINT_LIMIT_EXCEEDED",
                        "Checkpoint record exceeds its byte limit")));
            }
            return VmCheckpointResult.success(record);
        } catch (VmCheckpointBinary.CheckpointException error) {
            return VmCheckpointResult.failure(List.of(new VmDiagnostic(error.code(), error.getMessage(), -1,
                    Math.max(-1, error.offset()))));
        } catch (MemoryError error) {
            return VmCheckpointResult.failure(List.of(diagnostic("MEMORY_LIMIT_EXCEEDED", error.getMessage())));
        } catch (RuntimeError error) {
            return VmCheckpointResult.failure(List.of(diagnostic(runtimeCode(error), error.getMessage())));
        } catch (IllegalArgumentException error) {
            return VmCheckpointResult.failure(List.of(diagnostic("CHECKPOINT_INVALID", error.getMessage())));
        } catch (RuntimeException error) {
            return VmCheckpointResult.failure(List.of(diagnostic("INTERNAL_ERROR",
                    "Checkpoint encoding failed: " + error.getClass().getSimpleName())));
        }
    }

    public static VmSessionCreationResult decode(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                 VmCheckpointProfile checkpointProfile) {
        return decode(record, module, vmProfile, checkpointProfile, null);
    }

    public static VmSessionCreationResult decode(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                 VmCheckpointProfile checkpointProfile,
                                                 VmDeviceBridge deviceBridge) {
        return decode(record, module, vmProfile, checkpointProfile, deviceBridge, null);
    }

    public static VmSessionCreationResult decode(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                 VmCheckpointProfile checkpointProfile,
                                                 VmDeviceBridge deviceBridge, VmOutput output) {
        return decode(record, module, vmProfile, checkpointProfile, deviceBridge, output, null, null);
    }

    public static VmSessionCreationResult decode(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                 VmCheckpointProfile checkpointProfile,
                                                 VmDeviceBridge deviceBridge, VmOutput output,
                                                 VmModuleLoader moduleLoader, NativeModuleRegistry nativeRegistry) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(vmProfile, "vmProfile");
        Objects.requireNonNull(checkpointProfile, "checkpointProfile");
        if (module.header().formatVersion() == PbcModule.FORMAT_V2) {
            return VmSessionCreationResult.failure(List.of(diagnostic("CHECKPOINT_NOT_ELIGIBLE",
                    "V2 suspended execution state requires a future checkpoint representation")));
        }
        try {
            DecodedEnvelope envelope = decodeEnvelope(record, checkpointProfile.maxBytes());
            PbcEncodingResult encoded = PbcCodec.encode(module, vmProfile.verificationProfile());
            if (!encoded.isSuccess()) {
                return VmSessionCreationResult.failure(diagnostics(encoded.diagnostics()));
            }
            if (!MessageDigest.isEqual(envelope.moduleHash(), sha256(encoded.bytesOrThrow()))) {
                return VmSessionCreationResult.failure(List.of(diagnostic("CHECKPOINT_COMPATIBILITY",
                        "Checkpoint module identity does not match the supplied PBC module")));
            }
            if (!MessageDigest.isEqual(envelope.profileHash(), sha256(profileString(vmProfile)))) {
                return VmSessionCreationResult.failure(List.of(diagnostic("CHECKPOINT_COMPATIBILITY",
                        "Checkpoint execution profile is incompatible")));
            }
            VmCheckpointGraph.Graph graph = VmCheckpointBinary.decode(envelope.payload(),
                    envelope.payload().length, checkpointProfile.maxObjects());
            String requestedFunction = (String) graph.node(graph.rootId).values.get(0);
            VmExecutionContext context = VmExecutionContext.restore(module, vmProfile, requestedFunction, null, graph,
                    checkpointProfile.maxGraphWork(), deviceBridge, output);
            if (moduleLoader != null) {
                context.setModuleLoader(moduleLoader);
            }
            if (nativeRegistry != null) {
                context.setNativeRegistry(nativeRegistry);
            }
            return VmSessionCreationResult.success(new VmExecutionSession(context));
        } catch (VmCheckpointBinary.CheckpointException error) {
            return VmSessionCreationResult.failure(List.of(new VmDiagnostic(error.code(), error.getMessage(), -1,
                    Math.max(-1, error.offset()))));
        } catch (MemoryError error) {
            return VmSessionCreationResult.failure(List.of(diagnostic("MEMORY_LIMIT_EXCEEDED", error.getMessage())));
        } catch (RuntimeError error) {
            return VmSessionCreationResult.failure(List.of(diagnostic(runtimeCode(error), error.getMessage())));
        } catch (VmFailure error) {
            return VmSessionCreationResult.failure(List.of(error.diagnostic()));
        } catch (IllegalArgumentException error) {
            return VmSessionCreationResult.failure(List.of(diagnostic("CHECKPOINT_INVALID", error.getMessage())));
        } catch (RuntimeException error) {
            return VmSessionCreationResult.failure(List.of(diagnostic("INTERNAL_ERROR",
                    "Checkpoint restoration failed: " + error.getClass().getSimpleName())));
        }
    }

    private static byte[] envelope(byte[] moduleHash, byte[] profileHash, byte[] payload) {
        byte[] record = new byte[OVERHEAD + payload.length];
        ByteBuffer output = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN);
        output.put(MAGIC);
        output.putShort((short) VERSION);
        output.putInt(HEADER_SIZE);
        output.putInt(payload.length);
        output.put(moduleHash);
        output.put(profileHash);
        output.putInt(0);
        output.putInt(crc(payload));
        output.put(payload);
        output.putInt((int) crc(record, 0, record.length - FOOTER_SIZE));
        return record;
    }

    private static DecodedEnvelope decodeEnvelope(byte[] record, long maximumBytes) throws VmCheckpointBinary.CheckpointException {
        if (record.length < OVERHEAD) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_INVALID", "Truncated checkpoint envelope", 0);
        }
        if (record.length > maximumBytes || record.length > Integer.MAX_VALUE) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_LIMIT_EXCEEDED",
                    "Checkpoint record exceeds its byte limit", -1);
        }
        ByteBuffer input = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN);
        byte[] magic = new byte[MAGIC.length];
        input.get(magic);
        if (!Arrays.equals(MAGIC, magic)) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint magic", 0);
        }
        int version = Short.toUnsignedInt(input.getShort());
        int headerSize = input.getInt();
        long payloadLength = Integer.toUnsignedLong(input.getInt());
        if (version != VERSION || headerSize != HEADER_SIZE) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_INVALID", "Unsupported checkpoint version", 8);
        }
        if (payloadLength != record.length - OVERHEAD || payloadLength > Integer.MAX_VALUE) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_INVALID", "Checkpoint payload length is inconsistent", 14);
        }
        byte[] moduleHash = new byte[HASH_BYTES];
        byte[] profileHash = new byte[HASH_BYTES];
        input.get(moduleHash);
        input.get(profileHash);
        int flags = input.getInt();
        int payloadCrc = input.getInt();
        if (flags != 0) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_INVALID", "Checkpoint reserved flags are nonzero", 82);
        }
        byte[] payload = new byte[(int) payloadLength];
        input.get(payload);
        int expectedFooter = input.getInt();
        int actualFooter = (int) crc(record, 0, record.length - FOOTER_SIZE);
        if (expectedFooter != actualFooter || payloadCrc != (int) crc(payload)) {
            throw new VmCheckpointBinary.CheckpointException("CHECKPOINT_CRC_MISMATCH", "Checkpoint integrity check failed",
                    record.length - FOOTER_SIZE);
        }
        return new DecodedEnvelope(moduleHash, profileHash, payload);
    }

    private static int crc(byte[] bytes) {
        return (int) crc(bytes, 0, bytes.length);
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static byte[] sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String profileString(VmExecutionProfile profile) {
        return profile.toString();
    }

    private static List<VmDiagnostic> diagnostics(List<PbcDiagnostic> diagnostics) {
        return diagnostics.stream().map(diagnostic -> new VmDiagnostic(diagnostic.code(), diagnostic.message(),
                diagnostic.functionId(), diagnostic.offset())).toList();
    }

    private static VmDiagnostic diagnostic(String code, String message) {
        return new VmDiagnostic(code, message == null || message.isBlank() ? code : message, -1, -1);
    }

    private static String runtimeCode(RuntimeError error) {
        return error.getClass().getSimpleName().replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase();
    }

    private record DecodedEnvelope(byte[] moduleHash, byte[] profileHash, byte[] payload) {
    }
}
