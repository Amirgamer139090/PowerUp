package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RenewableGeneratorTypeTest {
    @Test
    void solarOutputFollowsDaylightSkyAndRain() {
        assertEquals(4, RenewableGeneratorType.SOLAR_PANEL.output(RenewableEnvironment.clearDay(), 0));
        assertEquals(0, RenewableGeneratorType.SOLAR_PANEL.output(RenewableEnvironment.night(), 0));
        assertEquals(1, RenewableGeneratorType.SOLAR_PANEL.output(
                new RenewableEnvironment(100, false, 0, 0, 0, false, 0), 0));
        assertEquals(0, RenewableGeneratorType.SOLAR_PANEL.output(
                new RenewableEnvironment(100, true, 100, 0, 0, false, 0), 0));
        assertEquals(2, RenewableGeneratorType.SOLAR_PANEL.output(
                new RenewableEnvironment(100, true, 50, 0, 0, false, 0), 0));
    }

    @Test
    void windOutputUsesEnvironmentExposureAndDeterministicGusts() {
        RenewableEnvironment calm = new RenewableEnvironment(100, true, 0, 0, 3, false, 0);
        RenewableEnvironment sheltered = new RenewableEnvironment(100, true, 0, 100, 0, false, 0);
        RenewableEnvironment exposed = new RenewableEnvironment(100, true, 0, 100, 3, false, 0);
        assertEquals(0, RenewableGeneratorType.WIND_TURBINE.output(calm, 0));
        long shelteredOutput = RenewableGeneratorType.WIND_TURBINE.output(sheltered, 0);
        long exposedOutput = RenewableGeneratorType.WIND_TURBINE.output(exposed, 0);
        assertTrue(shelteredOutput > 0);
        assertTrue(exposedOutput > shelteredOutput);
        assertEquals(exposedOutput, RenewableGeneratorType.WIND_TURBINE.output(exposed, 0));
        assertTrue(RenewableGeneratorType.WIND_TURBINE.output(exposed, 1) != exposedOutput);
        assertTrue(RenewableGeneratorType.WIND_TURBINE.output(exposed, 100) <= 8);
    }

    @Test
    void hydroOutputRequiresConnectedWaterAndUsesFlow() {
        assertEquals(0, RenewableGeneratorType.HYDROELECTRIC.output(
                new RenewableEnvironment(100, true, 0, 0, 0, false, 100), 0));
        assertEquals(0, RenewableGeneratorType.HYDROELECTRIC.output(
                new RenewableEnvironment(100, true, 0, 0, 0, true, 0), 0));
        assertEquals(12, RenewableGeneratorType.HYDROELECTRIC.output(
                new RenewableEnvironment(100, true, 0, 0, 0, true, 100), 0));
        assertEquals(3, RenewableGeneratorType.HYDROELECTRIC.output(
                new RenewableEnvironment(100, true, 0, 0, 0, true, 25), 0));
        assertEquals(1, RenewableGeneratorType.HYDROELECTRIC.output(
                new RenewableEnvironment(100, true, 0, 0, 0, true, 1), 0));
    }

    @Test
    void environmentAndTickAreValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> new RenewableEnvironment(101, true, 0, 0, 0, false, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new RenewableEnvironment(100, true, 0, 0, 4, false, 0));
        assertThrows(IllegalArgumentException.class,
                () -> RenewableGeneratorType.SOLAR_PANEL.output(RenewableEnvironment.clearDay(), -1));
    }
}
