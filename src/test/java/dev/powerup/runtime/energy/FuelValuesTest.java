package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FuelValuesTest {

    @Test
    void coalIsSupportedFuel() {
        assertTrue(FuelValues.isFuel("minecraft:coal"));
        FuelValues.FuelValue coal = FuelValues.get("minecraft:coal");
        assertNotNull(coal);
        assertEquals(8_000, coal.totalEnergy());
        assertEquals(800, coal.burnTicks());
    }

    @Test
    void unknownFuelReturnsNull() {
        assertFalse(FuelValues.isFuel("minecraft:dirt"));
        assertNull(FuelValues.get("minecraft:dirt"));
        assertNull(FuelValues.get("unknown:mod"));
    }

    @Test
    void fuelValueValidatesBounds() {
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(0, 100));
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(100, 0));
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(-1, 100));
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(100, -1));
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(2_000_000_000L, 100));
        assertThrows(IllegalArgumentException.class, () -> new FuelValues.FuelValue(100, 100_000));
    }

    @Test
    void supportedFuelsAreNonEmpty() {
        assertFalse(FuelValues.supportedFuels().isEmpty());
        assertTrue(FuelValues.supportedFuels().contains("minecraft:coal"));
    }

    @Test
    void multipleFuelsHaveDistinctValues() {
        FuelValues.FuelValue coal = FuelValues.get("minecraft:coal");
        FuelValues.FuelValue planks = FuelValues.get("minecraft:planks");
        assertNotNull(coal);
        assertNotNull(planks);
        assertTrue(coal.totalEnergy() > planks.totalEnergy());
    }
}
