package dev.powerup.hardware;

import java.util.Objects;

public record HardwareModelProvenance(String definitionSource, String author, String documentationUri) {
    public HardwareModelProvenance {
        definitionSource = HardwareSpecSupport.text("definitionSource", definitionSource, 256);
        author = HardwareSpecSupport.text("author", author, 128);
        documentationUri = HardwareSpecSupport.text("documentationUri", documentationUri, 512);
    }

    public static HardwareModelProvenance of(String definitionSource, String author, String documentationUri) {
        return new HardwareModelProvenance(definitionSource, author, documentationUri);
    }
}
