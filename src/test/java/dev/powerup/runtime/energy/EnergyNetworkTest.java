package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EnergyNetworkTest {
    @Test
    void multipleGeneratorsAndConsumersShareNetworkWithoutDuplication() {
        EnergyNetworkNode first = generator("gen-a", 1, 8);
        EnergyNetworkNode second = generator("gen-b", 1, 8);
        EnergyNetworkNode hub = node("hub", EnergyNetworkNode.Role.CABLE, 100, 10, 10, 0, 1);
        EnergyNetworkNode firstConsumer = consumer("consumer-a", 1, 3);
        EnergyNetworkNode secondConsumer = consumer("consumer-b", 1, 3);
        EnergyNetwork network = new EnergyNetwork(List.of(first, second, hub, firstConsumer, secondConsumer), List.of(
                new EnergyNetworkLink("a", "gen-a", "hub", 8),
                new EnergyNetworkLink("b", "gen-b", "hub", 8),
                new EnergyNetworkLink("c", "hub", "consumer-a", 10),
                new EnergyNetworkLink("d", "hub", "consumer-b", 10)));

        long initialStored = network.totalStored();
        EnergyNetworkResult firstTick = network.tick();
        long afterFirstTick = network.totalStored();
        EnergyNetworkResult secondTick = network.tick();
        long afterSecondTick = network.totalStored();

        assertEquals(16, firstTick.generated());
        assertTrue(firstTick.transferred() > 0);
        assertTrue(secondTick.transferred() > 0);
        assertTrue(firstConsumer.store().getStored() > 0);
        assertTrue(secondConsumer.store().getStored() > 0);
        assertEquals(firstTick.generated() - firstTick.consumed(), afterFirstTick - initialStored);
        assertEquals(secondTick.generated() - secondTick.consumed(), afterSecondTick - afterFirstTick);
        assertEquals(1, firstTick.partitions());
        assertFalse(firstTick.overloaded());
    }

    @Test
    void transfersConserveEnergyAndRespectCapacityAndRateLimits() {
        EnergyNetworkNode generator = new EnergyNetworkNode("gen",
                new EnergyStore(10, 0, 5, 0), EnergyNetworkNode.Role.GENERATOR, 1);
        generator.generationRate(10);
        EnergyNetworkNode hub = node("hub", EnergyNetworkNode.Role.CABLE, 10, 3, 3, 0, 1);
        EnergyNetworkNode consumer = consumer("consumer", 1, 0);
        EnergyNetwork network = new EnergyNetwork(List.of(generator, hub, consumer), List.of(
                new EnergyNetworkLink("feed", "gen", "hub", 2),
                new EnergyNetworkLink("use", "hub", "consumer", 2)));

        EnergyNetworkResult result = network.tick();

        assertEquals(10, result.generated());
        assertEquals(2, result.transfers().getFirst().amount());
        assertEquals(4, result.transferred());
        assertEquals(10, network.totalStored() + result.consumed());
        assertEquals(8, generator.store().getStored());
        assertEquals(0, hub.store().getStored());
        assertEquals(2, consumer.store().getStored());
    }

    @Test
    void transformerBridgesCompatibleTiersAtOneToOneFe() {
        EnergyNetworkNode generator = generator("gen", 1, 5);
        EnergyNetworkNode transformer = EnergyNetworkNode.transformer("transformer",
                new EnergyStore(100, 5, 5, 0), Set.of(1, 2));
        EnergyNetworkNode consumer = consumer("consumer", 2, 0);
        EnergyNetwork network = new EnergyNetwork(List.of(generator, transformer, consumer), List.of(
                new EnergyNetworkLink("low", "gen", "transformer", 5),
                new EnergyNetworkLink("high", "transformer", "consumer", 5)));

        EnergyNetworkResult result = network.tick();

        assertEquals(10, result.transferred());
        assertEquals(5, consumer.store().getStored());
        assertEquals(5, network.totalStored());
        assertThrows(IllegalArgumentException.class, () -> new EnergyNetwork(
                List.of(generator("other", 2, 1), consumer("direct", 1, 0)),
                List.of(new EnergyNetworkLink("bad", "other", "direct", 1))));
    }

    @Test
    void cyclesAreRejectedAndOverloadsAreReported() {
        EnergyNetworkNode first = node("a", EnergyNetworkNode.Role.CABLE, 10, 1, 1, 0, 1);
        EnergyNetworkNode second = node("b", EnergyNetworkNode.Role.CABLE, 10, 1, 1, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> new EnergyNetwork(List.of(first, second), List.of(
                new EnergyNetworkLink("ab", "a", "b", 1),
                new EnergyNetworkLink("ba", "b", "a", 1))));

        EnergyNetworkNode full = generator("full", 1, 1);
        full.store().setStored(full.store().getCapacity());
        full.generationRate(1);
        EnergyNetworkResult result = new EnergyNetwork(List.of(full), List.of()).tick();
        assertTrue(result.overloaded());
        assertEquals(EnergyNetworkResult.State.OVERLOADED, result.state());
    }

    @Test
    void partitionsAndSnapshotsAreDeterministic() {
        EnergyNetworkNode first = node("b", EnergyNetworkNode.Role.BATTERY, 10, 1, 1, 4, 1);
        EnergyNetworkNode second = node("a", EnergyNetworkNode.Role.CABLE, 10, 1, 1, 0, 1);
        EnergyNetwork network = new EnergyNetwork(List.of(first, second), List.of());
        EnergyNetworkResult result = network.tick();
        assertEquals(2, result.partitions());
        assertEquals(EnergyNetworkResult.State.ACTIVE, result.state());
        assertEquals(2, network.snapshot().size());
        assertEquals(4, network.totalStored());
    }

    private static EnergyNetworkNode generator(String id, int tier, int output) {
        EnergyNetworkNode node = node(id, EnergyNetworkNode.Role.GENERATOR, 100, 0, output, 0, tier);
        node.generationRate(output);
        return node;
    }

    private static EnergyNetworkNode consumer(String id, int tier, int consumption) {
        EnergyNetworkNode node = node(id, EnergyNetworkNode.Role.CONSUMER, 100, 100, 0, 0, tier);
        node.consumptionRate(consumption);
        return node;
    }

    private static EnergyNetworkNode node(String id, EnergyNetworkNode.Role role, long capacity, long maxInput,
                                           long maxOutput, long stored, int tier) {
        return new EnergyNetworkNode(id, new EnergyStore(capacity, maxInput, maxOutput, stored), role, tier);
    }
}
