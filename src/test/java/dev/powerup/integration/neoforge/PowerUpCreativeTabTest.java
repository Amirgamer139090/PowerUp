package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import org.junit.jupiter.api.Test;

class PowerUpCreativeTabTest {
    @Test
    void entriesAreCompleteOrderedAndUnique() {
        List<Identifier> expected = List.of(
                id("computer"),
                id("coal_generator"),
                id("solar_panel"),
                id("wind_turbine"),
                id("hydroelectric_generator"),
                id("battery"),
                id("energy_cable"),
                id("transformer"),
                id("network_cable"),
                id("programmable_processor"),
                id("programmable_sorter"),
                id("programmable_fabricator"),
                id("robot_assembly_station"),
                id("basic_chassis"),
                id("advanced_chassis"),
                id("basic_processor"),
                id("advanced_processor"),
                id("basic_battery"),
                id("advanced_battery"),
                id("basic_motor"),
                id("advanced_motor"),
                id("basic_sensor_module"),
                id("basic_wireless_module"),
                id("generic_tool_module"),
                id("advanced_sensor_module"),
                id("advanced_tool_module"),
                id("advanced_wireless_module"));
        List<Identifier> actual = PowerUpCreativeTab.entryIds();
        assertEquals(expected, actual);
        assertEquals(27, actual.size());
        assertEquals(actual.size(), new HashSet<>(actual).size());
    }

    @Test
    void tabMetadataUsesPowerUpTitleAndComputerIcon() {
        assertEquals(id("main"), PowerUpCreativeTab.TAB_ID);
        assertEquals("itemGroup.powerup", PowerUpCreativeTab.TITLE_KEY);
        assertEquals(ComputerBlocks.COMPUTER_ID, PowerUpCreativeTab.ICON_ID);
        CreativeModeTab tab = PowerUpCreativeTab.newTab();
        assertEquals(PowerUpCreativeTab.TITLE_KEY, tab.getDisplayName().getString());
    }

    @Test
    void everyCreativeTabEntryHasAnEnglishName() throws Exception {
        String json;
        try (InputStream input = PowerUpCreativeTabTest.class.getResourceAsStream("/assets/powerup/lang/en_us.json")) {
            assertNotNull(input);
            json = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (Identifier entry : PowerUpCreativeTab.entryIds()) {
            String path = entry.getPath();
            boolean hasBlockName = json.contains("\"block.powerup." + path + "\"");
            boolean hasItemName = json.contains("\"item.powerup." + path + "\"");
            assertTrue(hasBlockName || hasItemName,
                    "Missing English translation for creative tab entry powerup:" + path);
        }
    }

    @Test
    void englishTabNameIsPresent() throws Exception {
        try (InputStream input = PowerUpCreativeTabTest.class.getResourceAsStream("/assets/powerup/lang/en_us.json")) {
            assertNotNull(input);
            String json = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(json.contains("\"itemGroup.powerup\": \"Power Up!\""));
        }
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("powerup", path);
    }
}
