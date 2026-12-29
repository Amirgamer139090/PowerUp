package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareDiagnostic;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelRegistry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class ManufacturingJobCodec {
    private static final int MAGIC = 0x484D4A31;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_OUTPUT_BYTES = 4_096;

    private ManufacturingJobCodec() {
    }

    public static byte[] encode(ManufacturingJob job) {
        if (job == null) {
            throw new IllegalArgumentException("Manufacturing job is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            ManufacturingCodecIO.writeUuid(output, job.id());
            ManufacturingCodecIO.writeString(output, job.definitionKey().definitionId(), ManufacturingLimits.MAX_ID_LENGTH);
            output.writeInt(job.definitionKey().revision());
            ManufacturingCodecIO.writeString(output, job.modelKey().modelId(), ManufacturingLimits.MAX_ID_LENGTH);
            output.writeInt(job.modelKey().revision());
            ManufacturingCodecIO.writeString(output, job.stationId(), ManufacturingLimits.MAX_ID_LENGTH);
            writeOptionalUuid(output, job.ownerId());
            writeOptionalString(output, job.requestedName(), 256);
            ManufacturingCodecIO.writeString(output, job.instanceName(), 256);
            writeResources(output, job.resources());
            output.writeLong(job.durationTicks());
            output.writeLong(job.progressTicks());
            ManufacturingCodecIO.writeEnum(output, job.status());
            output.writeLong(job.createdTick());
            writeOptionalLong(output, job.startedTick().isPresent() ? job.startedTick().orElseThrow() : null);
            writeOptionalLong(output, job.completedTick().isPresent() ? job.completedTick().orElseThrow() : null);
            writeOutput(output, job.output());
            output.writeBoolean(job.outputClaimed());
            ManufacturingCodecIO.writeEnum(output, job.resourceState());
            output.writeByte(job.diagnostics().size());
            for (HardwareDiagnostic diagnostic : job.diagnostics()) {
                ManufacturingCodecIO.writeString(output, diagnostic.code(), 64);
                ManufacturingCodecIO.writeString(output, diagnostic.message(), 512);
            }
            output.flush();
            return finish(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode manufacturing job", error);
        }
    }

    public static ManufacturingJob decode(byte[] record, HardwareModelRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Hardware model registry is required");
        }
        if (record == null || record.length < FOOTER_BYTES || record.length > ManufacturingLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid manufacturing job record length");
        }
        int expected = ManufacturingCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) ManufacturingCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Manufacturing job CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported manufacturing job version");
            }
            UUID id = ManufacturingCodecIO.readUuid(input);
            ManufacturingDefinitionKey definitionKey = new ManufacturingDefinitionKey(
                    ManufacturingCodecIO.readString(input, ManufacturingLimits.MAX_ID_LENGTH), input.readInt());
            HardwareModelKey modelKey = new HardwareModelKey(
                    ManufacturingCodecIO.readString(input, ManufacturingLimits.MAX_ID_LENGTH), input.readInt());
            String stationId = ManufacturingCodecIO.readString(input, ManufacturingLimits.MAX_ID_LENGTH);
            Optional<UUID> owner = readOptionalUuid(input);
            Optional<String> requestedName = readOptionalString(input, 256);
            String instanceName = ManufacturingCodecIO.readString(input, 256);
            ManufacturingResourceRequest resources = readResources(input);
            long duration = input.readLong();
            long progress = input.readLong();
            ManufacturingJobStatus status = ManufacturingCodecIO.readEnum(input, ManufacturingJobStatus.class);
            long createdTick = input.readLong();
            Long startedTick = readOptionalLong(input);
            Long completedTick = readOptionalLong(input);
            HardwareComponentInstance output = readOutput(input, registry);
            boolean outputClaimed = input.readBoolean();
            ManufacturingResourceState resourceState = ManufacturingCodecIO.readEnum(input,
                    ManufacturingResourceState.class);
            int diagnosticCount = input.readUnsignedByte();
            if (diagnosticCount > ManufacturingLimits.MAX_DIAGNOSTICS || diagnosticCount > input.available()) {
                throw new IOException("Invalid manufacturing diagnostic count");
            }
            List<HardwareDiagnostic> diagnostics = new ArrayList<>(diagnosticCount);
            for (int index = 0; index < diagnosticCount; index++) {
                diagnostics.add(new HardwareDiagnostic(ManufacturingCodecIO.readString(input, 64),
                        ManufacturingCodecIO.readString(input, 512)));
            }
            if (input.available() != 0) {
                throw new IOException("Trailing manufacturing job data");
            }
            return ManufacturingJob.builder()
                    .id(id)
                    .definitionKey(definitionKey)
                    .modelKey(modelKey)
                    .stationId(stationId)
                    .ownerId(owner.orElse(null))
                    .requestedName(requestedName.orElse(null))
                    .instanceName(instanceName)
                    .resources(resources)
                    .durationTicks(duration)
                    .progressTicks(progress)
                    .status(status)
                    .createdTick(createdTick)
                    .startedTick(startedTick)
                    .completedTick(completedTick)
                    .output(output)
                    .outputClaimed(outputClaimed)
                    .resourceState(resourceState)
                    .diagnostics(diagnostics)
                    .build();
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode manufacturing job", error);
        }
    }

    public static ManufacturingJob decode(byte[] record, ManufacturingCatalog catalog) {
        ManufacturingJob job = decode(record, catalog.modelRegistry());
        ManufacturingDefinition definition = catalog.find(job.definitionKey()).orElseThrow(() ->
                new IllegalArgumentException("Persisted manufacturing definition is unknown"));
        if (!definition.targetModel().equals(job.modelKey()) || !definition.resources().equals(job.resources())
                || definition.durationTicks() != job.durationTicks()) {
            throw new IllegalArgumentException("Persisted job does not match its manufacturing definition");
        }
        return job;
    }

    public static String encodeBase64(ManufacturingJob job) {
        String encoded = Base64.getEncoder().encodeToString(encode(job));
        if (encoded.length() > ManufacturingLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded manufacturing job is too large");
        }
        return encoded;
    }

    public static ManufacturingJob decodeBase64(String encoded, HardwareModelRegistry registry) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > ManufacturingLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded manufacturing job");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded), registry);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded manufacturing job", error);
        }
    }

    public static ManufacturingJob decodeBase64(String encoded, ManufacturingCatalog catalog) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > ManufacturingLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded manufacturing job");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded), catalog);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded manufacturing job", error);
        }
    }

    private static void writeResources(DataOutputStream output, ManufacturingResourceRequest resources) throws IOException {
        output.writeByte(resources.materials().size());
        for (ManufacturingMaterial material : resources.materials()) {
            ManufacturingCodecIO.writeString(output, material.resourceId(), ManufacturingLimits.MAX_ID_LENGTH);
            output.writeLong(material.quantity());
        }
        output.writeBoolean(resources.energy().isPresent());
        if (resources.energy().isPresent()) {
            ManufacturingEnergy energy = resources.energy().orElseThrow();
            output.writeLong(energy.amount());
            ManufacturingCodecIO.writeEnum(output, energy.unit());
        }
    }

    private static ManufacturingResourceRequest readResources(DataInputStream input) throws IOException {
        int materialCount = input.readUnsignedByte();
        if (materialCount > ManufacturingLimits.MAX_MATERIALS || materialCount > input.available()) {
            throw new IOException("Invalid manufacturing material count");
        }
        List<ManufacturingMaterial> materials = new ArrayList<>(materialCount);
        for (int index = 0; index < materialCount; index++) {
            materials.add(ManufacturingMaterial.of(
                    ManufacturingCodecIO.readString(input, ManufacturingLimits.MAX_ID_LENGTH), input.readLong()));
        }
        Optional<ManufacturingEnergy> energy = input.readBoolean()
                ? Optional.of(ManufacturingEnergy.of(input.readLong(),
                ManufacturingCodecIO.readEnum(input, ManufacturingEnergyUnit.class))) : Optional.empty();
        return new ManufacturingResourceRequest(materials, energy);
    }

    private static void writeOutput(DataOutputStream output, Optional<HardwareComponentInstance> instance)
            throws IOException {
        output.writeBoolean(instance.isPresent());
        if (instance.isPresent()) {
            byte[] encoded = HardwareComponentInstanceCodec.encode(instance.orElseThrow());
            if (encoded.length > MAX_OUTPUT_BYTES) {
                throw new IOException("Nested hardware instance exceeds its byte limit");
            }
            output.writeInt(encoded.length);
            output.write(encoded);
        }
    }

    private static HardwareComponentInstance readOutput(DataInputStream input, HardwareModelRegistry registry)
            throws IOException {
        if (!input.readBoolean()) {
            return null;
        }
        int length = input.readInt();
        if (length <= 0 || length > MAX_OUTPUT_BYTES || length > input.available()) {
            throw new IOException("Invalid nested hardware instance length");
        }
        return HardwareComponentInstanceCodec.decode(input.readNBytes(length), registry);
    }

    private static void writeOptionalUuid(DataOutputStream output, Optional<UUID> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            ManufacturingCodecIO.writeUuid(output, value.orElseThrow());
        }
    }

    private static Optional<UUID> readOptionalUuid(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(ManufacturingCodecIO.readUuid(input)) : Optional.empty();
    }

    private static void writeOptionalString(DataOutputStream output, Optional<String> value, int maximumBytes)
            throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            ManufacturingCodecIO.writeString(output, value.orElseThrow(), maximumBytes);
        }
    }

    private static Optional<String> readOptionalString(DataInputStream input, int maximumBytes) throws IOException {
        return input.readBoolean() ? Optional.of(ManufacturingCodecIO.readString(input, maximumBytes)) : Optional.empty();
    }

    private static void writeOptionalLong(DataOutputStream output, Long value) throws IOException {
        output.writeBoolean(value != null);
        if (value != null) {
            output.writeLong(value);
        }
    }

    private static Long readOptionalLong(DataInputStream input) throws IOException {
        return input.readBoolean() ? input.readLong() : null;
    }

    private static byte[] finish(byte[] payload) {
        if (payload.length + FOOTER_BYTES > ManufacturingLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Manufacturing job exceeds its byte limit");
        }
        byte[] record = new byte[payload.length + FOOTER_BYTES];
        System.arraycopy(payload, 0, record, 0, payload.length);
        ManufacturingCodecIO.putInt(record, payload.length,
                (int) ManufacturingCodecIO.crc(payload, 0, payload.length));
        return record;
    }
}
