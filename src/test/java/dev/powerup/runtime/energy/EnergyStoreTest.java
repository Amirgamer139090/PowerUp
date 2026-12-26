package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EnergyStoreTest {

    @Test
    void insertRespectsCapacityAndMaxInput() {
        EnergyStore store = new EnergyStore(1_000, 100, 100, 0);
        assertEquals(100, store.insert(500));
        assertEquals(100, store.getStored());
        assertEquals(100, store.insert(500));
        assertEquals(200, store.getStored());
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        store.insert(500);
        assertEquals(1_000, store.getStored());
        assertTrue(store.isFull());
        assertEquals(0, store.insert(100));
    }

    @Test
    void extractRespectsStoredAndMaxOutput() {
        EnergyStore store = new EnergyStore(1_000, 100, 100, 500);
        assertEquals(100, store.extract(500));
        assertEquals(400, store.getStored());
        assertEquals(100, store.extract(500));
        assertEquals(300, store.getStored());
        store.extract(100);
        store.extract(100);
        store.extract(100);
        assertEquals(0, store.getStored());
        assertTrue(store.isEmpty());
        assertEquals(0, store.extract(100));
    }

    @Test
    void noNegativeEnergyAndNoOverflow() {
        EnergyStore store = new EnergyStore(1_000, 100, 100, 500);
        assertEquals(0, store.insert(-1));
        assertEquals(0, store.extract(-1));
        assertEquals(500, store.getStored());
        assertEquals(0, store.insert(0));
        assertEquals(0, store.extract(0));
        assertEquals(500, store.getStored());
    }

    @Test
    void constructorValidatesBounds() {
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(-1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, 0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, 0, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, 0, 0, 1_001));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, 1_001, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new EnergyStore(1_000, 0, 1_001, 0));
    }

    @Test
    void setStoredValidatesBounds() {
        EnergyStore store = new EnergyStore(1_000, 100, 100, 0);
        store.setStored(500);
        assertEquals(500, store.getStored());
        assertThrows(IllegalArgumentException.class, () -> store.setStored(-1));
        assertThrows(IllegalArgumentException.class, () -> store.setStored(1_001));
    }

    @Test
    void energyConservationAcrossTransfers() {
        EnergyStore source = new EnergyStore(1_000, 100, 100, 800);
        EnergyStore dest = new EnergyStore(1_000, 100, 100, 200);
        long totalBefore = source.getStored() + dest.getStored();
        for (int i = 0; i < 10; i++) {
            long extracted = source.extract(100);
            long inserted = dest.insert(extracted);
            if (inserted < extracted) {
                source.insert(extracted - inserted);
            }
        }
        long totalAfter = source.getStored() + dest.getStored();
        assertEquals(totalBefore, totalAfter, "Energy must be conserved");
    }
}
