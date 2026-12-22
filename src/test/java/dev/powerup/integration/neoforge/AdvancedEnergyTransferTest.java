package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import org.junit.jupiter.api.Test;

class AdvancedEnergyTransferTest {
    @Test
    void multipleGeneratorsAndConsumersShareDeterministically() {
        SimpleEnergyHandler firstGenerator = new SimpleEnergyHandler(100, 0, 8, 8);
        SimpleEnergyHandler secondGenerator = new SimpleEnergyHandler(100, 0, 8, 8);
        SimpleEnergyHandler cable = new SimpleEnergyHandler(100, 10, 10, 0);
        SimpleEnergyHandler firstConsumer = new SimpleEnergyHandler(100, 100, 0, 0);
        SimpleEnergyHandler secondConsumer = new SimpleEnergyHandler(100, 100, 0, 0);
        EnergyCableTransfer.TransferState state = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.Endpoint cableEndpoint = new EnergyCableTransfer.Endpoint(cable,
                EnergyCableTransfer.Role.CABLE, state);
        List<EnergyCableTransfer.Endpoint> adjacent = List.of(
                endpoint(firstGenerator, EnergyCableTransfer.Role.GENERATOR),
                endpoint(secondGenerator, EnergyCableTransfer.Role.GENERATOR),
                endpoint(firstConsumer, EnergyCableTransfer.Role.COMPUTER),
                endpoint(secondConsumer, EnergyCableTransfer.Role.COMPUTER));

        EnergyCableTransfer.tickWithResult(cableEndpoint, adjacent, state);
        EnergyCableTransfer.tickWithResult(cableEndpoint, adjacent, state);

        assertEquals(8, firstConsumer.getAmountAsLong());
        assertEquals(8, secondConsumer.getAmountAsLong());
        assertEquals(16, firstGenerator.getAmountAsLong() + secondGenerator.getAmountAsLong()
                + cable.getAmountAsLong() + firstConsumer.getAmountAsLong() + secondConsumer.getAmountAsLong());
    }

    @Test
    void transformerBridgesCompatibleSectionsWithoutCreatingEnergy() {
        SimpleEnergyHandler lowCable = new SimpleEnergyHandler(100, 10, 10, 5);
        SimpleEnergyHandler transformer = new SimpleEnergyHandler(100, 20, 20, 0);
        SimpleEnergyHandler highConsumer = new SimpleEnergyHandler(100, 100, 0, 0);
        EnergyCableTransfer.TransferState lowState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.TransferState transformerState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.Endpoint low = new EnergyCableTransfer.Endpoint(lowCable,
                EnergyCableTransfer.Role.CABLE, 1, lowState);
        EnergyCableTransfer.Endpoint transformerEndpoint = new EnergyCableTransfer.Endpoint(transformer,
                EnergyCableTransfer.Role.TRANSFORMER, Set.of(1, 2), transformerState);
        EnergyCableTransfer.Endpoint high = new EnergyCableTransfer.Endpoint(highConsumer,
                EnergyCableTransfer.Role.COMPUTER, 2);

        EnergyCableTransfer.tickWithResult(low, List.of(transformerEndpoint, high), lowState);
        EnergyCableTransfer.tickWithResult(transformerEndpoint, List.of(low, high), transformerState);

        assertEquals(5, highConsumer.getAmountAsLong());
        assertEquals(5, lowCable.getAmountAsLong() + transformer.getAmountAsLong() + highConsumer.getAmountAsLong());
        assertEquals(0, lowCable.getAmountAsLong() + transformer.getAmountAsLong());
    }

    @Test
    void transformerPlanSharesGeneratorEnergyWithBatteryAndConsumer() {
        SimpleEnergyHandler generator = new SimpleEnergyHandler(100, 0, 8, 16);
        SimpleEnergyHandler transformer = new SimpleEnergyHandler(100, 20, 20, 0);
        SimpleEnergyHandler battery = new SimpleEnergyHandler(100, 100, 100, 0);
        SimpleEnergyHandler consumer = new SimpleEnergyHandler(100, 100, 0, 0);
        EnergyCableTransfer.TransferState state = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.Endpoint transformerEndpoint = new EnergyCableTransfer.Endpoint(transformer,
                EnergyCableTransfer.Role.TRANSFORMER, Set.of(1, 2), state);
        List<EnergyCableTransfer.Endpoint> adjacent = List.of(
                endpoint(generator, EnergyCableTransfer.Role.GENERATOR),
                endpoint(battery, EnergyCableTransfer.Role.BATTERY),
                endpoint(consumer, EnergyCableTransfer.Role.COMPUTER, 2));

        EnergyCableTransfer.tickWithResult(transformerEndpoint, adjacent, state);
        EnergyCableTransfer.tickWithResult(transformerEndpoint, adjacent, state);

        assertEquals(8, battery.getAmountAsLong());
        assertEquals(8, consumer.getAmountAsLong());
        assertEquals(16, generator.getAmountAsLong() + transformer.getAmountAsLong()
                + battery.getAmountAsLong() + consumer.getAmountAsLong());
    }

    @Test
    void incompatibleSectionsAndCableBackflowAreBlocked() {
        SimpleEnergyHandler lowCable = new SimpleEnergyHandler(100, 10, 10, 5);
        SimpleEnergyHandler highConsumer = new SimpleEnergyHandler(100, 100, 0, 0);
        EnergyCableTransfer.Endpoint low = endpoint(lowCable, EnergyCableTransfer.Role.CABLE, 1);
        EnergyCableTransfer.Endpoint high = endpoint(highConsumer, EnergyCableTransfer.Role.COMPUTER, 2);
        EnergyCableTransfer.tickWithResult(low, List.of(high));
        assertEquals(5, lowCable.getAmountAsLong());
        assertEquals(0, highConsumer.getAmountAsLong());

        SimpleEnergyHandler firstCable = new SimpleEnergyHandler(100, 10, 10, 8);
        SimpleEnergyHandler secondCable = new SimpleEnergyHandler(100, 10, 10, 0);
        EnergyCableTransfer.TransferState firstState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.TransferState secondState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.Endpoint first = new EnergyCableTransfer.Endpoint(firstCable,
                EnergyCableTransfer.Role.CABLE, firstState);
        EnergyCableTransfer.Endpoint second = new EnergyCableTransfer.Endpoint(secondCable,
                EnergyCableTransfer.Role.CABLE, secondState);
        EnergyCableTransfer.tickWithResult(first, List.of(second), firstState);
        EnergyCableTransfer.tickWithResult(second, List.of(first), secondState);
        assertEquals(0, firstCable.getAmountAsLong());
        assertEquals(8, secondCable.getAmountAsLong());
    }

    @Test
    void cableDirectionCanReverseAfterThePreviousTick() {
        SimpleEnergyHandler firstCable = new SimpleEnergyHandler(100, 10, 10, 8);
        SimpleEnergyHandler secondCable = new SimpleEnergyHandler(100, 10, 10, 0);
        EnergyCableTransfer.TransferState firstState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.TransferState secondState = new EnergyCableTransfer.TransferState();
        EnergyCableTransfer.Endpoint first = new EnergyCableTransfer.Endpoint(firstCable,
                EnergyCableTransfer.Role.CABLE, firstState);
        EnergyCableTransfer.Endpoint second = new EnergyCableTransfer.Endpoint(secondCable,
                EnergyCableTransfer.Role.CABLE, secondState);

        EnergyCableTransfer.tickWithResult(first, List.of(second), firstState, 10);
        EnergyCableTransfer.tickWithResult(second, List.of(first), secondState, 10);
        assertEquals(0, firstCable.getAmountAsLong());
        assertEquals(8, secondCable.getAmountAsLong());

        EnergyCableTransfer.tickWithResult(first, List.of(second), firstState, 11);
        EnergyCableTransfer.tickWithResult(second, List.of(first), secondState, 11);
        assertEquals(8, firstCable.getAmountAsLong());
        assertEquals(0, secondCable.getAmountAsLong());
    }

    private static EnergyCableTransfer.Endpoint endpoint(SimpleEnergyHandler handler,
                                                          EnergyCableTransfer.Role role) {
        return new EnergyCableTransfer.Endpoint(handler, role);
    }

    private static EnergyCableTransfer.Endpoint endpoint(SimpleEnergyHandler handler,
                                                          EnergyCableTransfer.Role role, int tier) {
        return new EnergyCableTransfer.Endpoint(handler, role, tier);
    }
}
