package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class EnergyStoreAdvancedTest {
    @Test
    void generationConsumptionAndTransferAreBoundedAndConserved() {
        EnergyStore source = new EnergyStore(10, 0, 3, 0);
        EnergyStore destination = new EnergyStore(10, 2, 0, 0);
        assertEquals(10, source.generate(20));
        assertEquals(10, source.getStored());
        assertEquals(0, source.generate(1));
        assertEquals(2, source.transferTo(destination, 10));
        assertEquals(8, source.getStored());
        assertEquals(2, destination.getStored());
        assertEquals(8, source.consume(20));
        assertEquals(0, source.getStored());
        assertEquals(2, source.getStored() + destination.getStored());
        assertEquals(0, source.transferTo(source, 1));
    }
}
