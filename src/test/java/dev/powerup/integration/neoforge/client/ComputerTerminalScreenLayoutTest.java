package dev.powerup.integration.neoforge.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Layout regression test for the computer terminal header. The header panel
 * must be tall enough to contain every header text row: the Energy/CPU/RAM
 * line is drawn at y=51 and the default font line height is 9 pixels, so the
 * header must be at least 60 pixels tall (M40 fix: it was 54 and the line
 * overflowed the panel).
 */
class ComputerTerminalScreenLayoutTest {
    @Test
    void headerContainsTheLowestHeaderTextRow() {
        int lowestTextRow = 51 + 9;
        assertTrue(ComputerTerminalScreen.HEADER_HEIGHT >= lowestTextRow,
                "Header height " + ComputerTerminalScreen.HEADER_HEIGHT
                        + " must contain the text row ending at " + lowestTextRow);
    }
}
