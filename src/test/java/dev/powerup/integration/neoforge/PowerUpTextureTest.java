package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Resource integrity tests for the M40 original texture set: every block and
 * component item model must reference an existing texture, and every referenced
 * texture must be a valid 16x16 RGBA PNG. Textures are loaded from the test
 * classpath resources.
 */
class PowerUpTextureTest {
    private static final List<String> BLOCK_NAMES = List.of(
            "computer", "coal_generator", "solar_panel", "wind_turbine", "hydroelectric_generator",
            "battery", "energy_cable", "transformer", "network_cable", "programmable_processor",
            "programmable_sorter", "programmable_fabricator", "robot_assembly_station", "robot");
    private static final List<String> COMPONENT_NAMES = List.of(
            "basic_chassis", "advanced_chassis", "basic_processor", "advanced_processor",
            "basic_battery", "advanced_battery", "basic_motor", "advanced_motor",
            "generic_tool_module", "advanced_tool_module", "basic_sensor_module",
            "advanced_sensor_module", "basic_wireless_module", "advanced_wireless_module");

    @Test
    void everyBlockModelReferencesAnExistingValidTexture() throws Exception {
        for (String name : BLOCK_NAMES) {
            String model = resource("/assets/powerup/models/block/" + name + ".json");
            assertTrue(model.contains("\"powerup:block/" + name + "\""),
                    "Block model powerup:block/" + name + " must reference its own texture");
            assertValidPng("/assets/powerup/textures/block/" + name + ".png");
        }
    }

    @Test
    void everyComponentItemModelReferencesAnExistingValidTexture() throws Exception {
        for (String name : COMPONENT_NAMES) {
            String model = resource("/assets/powerup/models/item/" + name + ".json");
            assertTrue(model.contains("\"powerup:item/" + name + "\""),
                    "Item model powerup:item/" + name + " must reference its own texture");
            assertValidPng("/assets/powerup/textures/item/" + name + ".png");
        }
    }

    @Test
    void blockItemModelsStillParentBlockModels() throws Exception {
        for (String name : BLOCK_NAMES) {
            if (name.equals("robot")) {
                continue;
            }
            String model = resource("/assets/powerup/models/item/" + name + ".json");
            assertTrue(model.contains("\"powerup:block/" + name + "\""),
                    "Block item model powerup:item/" + name + " must parent the block model");
        }
    }

    private static void assertValidPng(String path) throws Exception {
        byte[] data;
        try (InputStream input = PowerUpTextureTest.class.getResourceAsStream(path)) {
            assertNotNull(input, "Missing texture " + path);
            data = input.readAllBytes();
        }
        byte[] signature = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        for (int index = 0; index < signature.length; index++) {
            assertEquals(signature[index], data[index], "Bad PNG signature in " + path);
        }
        assertEquals("IHDR", new String(data, 12, 4, StandardCharsets.US_ASCII), "Missing IHDR in " + path);
        int width = readInt(data, 16);
        int height = readInt(data, 20);
        assertEquals(16, width, "Texture width must be 16 in " + path);
        assertEquals(16, height, "Texture height must be 16 in " + path);
        assertEquals(8, data[24], "Texture must use 8-bit channels in " + path);
        assertEquals(6, data[25], "Texture must use RGBA in " + path);
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private static String resource(String path) throws Exception {
        try (InputStream input = PowerUpTextureTest.class.getResourceAsStream(path)) {
            assertNotNull(input, "Missing resource " + path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
