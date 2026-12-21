package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ComputerTickScheduleTest {
    @Test
    void selectionIsBoundedAndRoundRobin() {
        ComputerTickSchedule schedule = new ComputerTickSchedule();
        assertEquals(List.of(0, 1, 2, 3), schedule.select(5, 4));
        schedule.advance(5, 4);
        assertEquals(List.of(4, 0, 1, 2), schedule.select(5, 4));
        schedule.advance(5, 4);
        assertEquals(List.of(1, 0), schedule.select(2, 4));
        assertTrue(schedule.select(0, 4).isEmpty());
        schedule.reset();
        assertEquals(List.of(0, 1), schedule.select(2, 4));
    }
}
