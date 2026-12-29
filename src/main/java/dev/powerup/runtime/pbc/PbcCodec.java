package dev.powerup.runtime.pbc;

import java.util.zip.CRC32;

public final class PbcCodec {
    private PbcCodec() {
    }

    public static PbcEncodingResult encode(PbcModule module) {
        return PbcEncoder.encode(module);
    }

    public static PbcEncodingResult encode(PbcModule module, PbcVerificationProfile profile) {
        return PbcEncoder.encode(module, profile);
    }

    public static PbcDecodingResult decode(byte[] bytes) {
        return PbcDecoder.decode(bytes);
    }

    public static PbcDecodingResult decode(byte[] bytes, PbcVerificationProfile profile) {
        return PbcDecoder.decode(bytes, profile);
    }

    public static long fingerprint(PbcModule module) {
        return fingerprint(module, PbcVerificationProfile.defaults());
    }

    public static long fingerprint(PbcModule module, PbcVerificationProfile profile) {
        try {
            byte[] bytes = PbcEncoder.encodeCanonical(module, profile);
            CRC32 crc = new CRC32();
            crc.update(bytes, 0, bytes.length);
            return crc.getValue();
        } catch (PbcCodecSupport.CodecException exception) {
            throw new IllegalArgumentException("Cannot fingerprint PBC module", exception);
        }
    }
}
