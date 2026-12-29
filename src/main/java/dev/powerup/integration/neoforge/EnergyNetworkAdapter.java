package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import dev.powerup.runtime.energy.EnergyNetwork;
import dev.powerup.runtime.energy.EnergyNetworkLink;
import dev.powerup.runtime.energy.EnergyNetworkNode;
import dev.powerup.runtime.energy.EnergyNetworkResult;
import dev.powerup.runtime.energy.EnergyStore;
import java.util.ArrayList;
import java.util.List;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;

final class EnergyNetworkAdapter {
    private static final String CABLE_ID = "cable";
    private static final EnergyCableTransfer.Role[] SOURCE_PRIORITY = {
            EnergyCableTransfer.Role.GENERATOR, EnergyCableTransfer.Role.CABLE,
            EnergyCableTransfer.Role.TRANSFORMER, EnergyCableTransfer.Role.OTHER, EnergyCableTransfer.Role.BATTERY
    };
    private static final EnergyCableTransfer.Role[] CHARGE_DESTINATIONS = {
            EnergyCableTransfer.Role.BATTERY, EnergyCableTransfer.Role.COMPUTER, EnergyCableTransfer.Role.CABLE,
            EnergyCableTransfer.Role.TRANSFORMER, EnergyCableTransfer.Role.OTHER
    };
    private static final EnergyCableTransfer.Role[] DISCHARGE_DESTINATIONS = {
            EnergyCableTransfer.Role.COMPUTER, EnergyCableTransfer.Role.OTHER, EnergyCableTransfer.Role.CABLE,
            EnergyCableTransfer.Role.TRANSFORMER, EnergyCableTransfer.Role.BATTERY
    };

    private EnergyNetworkAdapter() {
    }

    static EnergyCableTransfer.Result tick(EnergyCableTransfer.Endpoint cable,
                                           List<EnergyCableTransfer.Endpoint> adjacent,
                                           EnergyCableTransfer.TransferState state, long tick) {
        if (cable == null || adjacent == null || state == null) {
            throw new NullPointerException("Cable, adjacent endpoints, and transfer state are required");
        }
        if (cable.role() == EnergyCableTransfer.Role.TRANSFORMER
                || adjacent.stream().anyMatch(endpoint -> endpoint.role() == EnergyCableTransfer.Role.TRANSFORMER)) {
            return plannedTick(cable, adjacent, state, tick);
        }
        return legacyTick(cable, adjacent, state, tick);
    }

    private static EnergyCableTransfer.Result plannedTick(EnergyCableTransfer.Endpoint cable,
                                                           List<EnergyCableTransfer.Endpoint> adjacent,
                                                           EnergyCableTransfer.TransferState state, long tick) {
        long rate = transferRate(cable);
        List<EnergyNetworkNode> nodes = new ArrayList<>();
        List<EnergyNetworkLink> links = new ArrayList<>();
        nodes.add(node(CABLE_ID, cable, rate));
        for (int index = 0; index < adjacent.size(); index++) {
            EnergyCableTransfer.Endpoint endpoint = adjacent.get(index);
            if (!cable.compatibleWith(endpoint)) {
                continue;
            }
            String endpointId = "endpoint-" + index;
            nodes.add(node(endpointId, endpoint, rate));
            Direction direction = direction(cable, endpoint, state, adjacent, tick);
            if (direction == Direction.FROM_ENDPOINT) {
                links.add(new EnergyNetworkLink("link-" + index, endpointId, CABLE_ID, rate));
            } else if (direction == Direction.TO_ENDPOINT) {
                links.add(new EnergyNetworkLink("link-" + index, CABLE_ID, endpointId, rate));
            }
        }
        EnergyNetworkResult planned = new EnergyNetwork(nodes, links).tick(state.nextPlanTick());
        long pulled = 0;
        long pushed = 0;
        for (EnergyNetworkResult.Transfer transfer : planned.transfers()) {
            int index = Integer.parseInt(transfer.linkId().substring("link-".length()));
            EnergyCableTransfer.Endpoint endpoint = adjacent.get(index);
            boolean fromCable = transfer.source().equals(CABLE_ID);
            EnergyHandler from = fromCable ? cable.handler() : endpoint.handler();
            EnergyHandler to = fromCable ? endpoint.handler() : cable.handler();
            int moved = EnergyCableTransfer.move(from, to, (int) Math.min(Integer.MAX_VALUE, transfer.amount()));
            if (moved <= 0) {
                continue;
            }
            if (fromCable) {
                pushed += moved;
                cable.state().recordPush(endpoint.handler(), tick);
                if (isCableLike(endpoint.role())) {
                    endpoint.state().recordPull(cable.handler(), tick);
                }
            } else {
                pulled += moved;
                cable.state().recordPull(endpoint.handler(), tick);
                if (isCableLike(endpoint.role())) {
                    endpoint.state().recordPush(cable.handler(), tick);
                }
            }
        }
        return new EnergyCableTransfer.Result(pulled + pushed > 0, pulled, pushed);
    }

    private static EnergyCableTransfer.Result legacyTick(EnergyCableTransfer.Endpoint cable,
                                                          List<EnergyCableTransfer.Endpoint> adjacent,
                                                          EnergyCableTransfer.TransferState state, long tick) {
        long pulled = 0;
        long pushed = 0;
        EnergyCableTransfer.Endpoint source = null;
        if (cable.handler().getAmountAsLong() <= 0) {
            LegacyPull pull = legacyPull(cable, adjacent, state, tick);
            if (pull != null) {
                pulled = pull.amount();
                source = pull.endpoint();
            }
        }
        if (cable.handler().getAmountAsLong() > 0) {
            pushed = legacyPush(cable, adjacent, source, state, tick);
        }
        return new EnergyCableTransfer.Result(pulled + pushed > 0, pulled, pushed);
    }

    private static LegacyPull legacyPull(EnergyCableTransfer.Endpoint cable,
                                         List<EnergyCableTransfer.Endpoint> adjacent,
                                         EnergyCableTransfer.TransferState state, long tick) {
        for (EnergyCableTransfer.Role role : SOURCE_PRIORITY) {
            List<EnergyCableTransfer.Endpoint> candidates = new ArrayList<>(adjacent.size());
            for (EnergyCableTransfer.Endpoint endpoint : adjacent) {
                if (endpoint.role() != role || endpoint.handler() == cable.handler()
                        || state.isLastDestination(endpoint.handler(), tick)
                        || !cable.compatibleWith(endpoint) || !canExtract(role)
                        || endpoint.handler().getAmountAsLong() <= 0) {
                    continue;
                }
                if (isRelay(cable, endpoint)
                        && endpoint.handler().getAmountAsLong() <= cable.handler().getAmountAsLong()) {
                    continue;
                }
                candidates.add(endpoint);
            }
            if (candidates.isEmpty()) {
                continue;
            }
            int start = state.nextSource(candidates.size());
            for (int index = 0; index < candidates.size(); index++) {
                EnergyCableTransfer.Endpoint endpoint = candidates.get((start + index) % candidates.size());
                int amount = (int) Math.min(transferRate(cable), cable.handler().getCapacityAsLong()
                        - cable.handler().getAmountAsLong());
                int moved = EnergyCableTransfer.move(endpoint.handler(), cable.handler(), amount);
                if (moved > 0) {
                    cable.state().recordPull(endpoint.handler(), tick);
                    if (isCableLike(endpoint.role())) {
                        endpoint.state().recordPush(cable.handler(), tick);
                    }
                    return new LegacyPull(endpoint, moved);
                }
            }
        }
        return null;
    }

    private static long legacyPush(EnergyCableTransfer.Endpoint cable,
                                   List<EnergyCableTransfer.Endpoint> adjacent,
                                   EnergyCableTransfer.Endpoint source,
                                   EnergyCableTransfer.TransferState state, long tick) {
        EnergyCableTransfer.Role[] priorities = source != null && source.role() == EnergyCableTransfer.Role.BATTERY
                ? DISCHARGE_DESTINATIONS : CHARGE_DESTINATIONS;
        for (EnergyCableTransfer.Role role : priorities) {
            List<EnergyCableTransfer.Endpoint> candidates = new ArrayList<>(adjacent.size());
            for (EnergyCableTransfer.Endpoint endpoint : adjacent) {
                if (endpoint.role() != role || endpoint.handler() == cable.handler()
                        || state.isLastSource(endpoint.handler(), tick)
                        || (source != null && endpoint.handler() == source.handler())
                        || !cable.compatibleWith(endpoint) || !canInsert(role)) {
                    continue;
                }
                if (isRelay(cable, endpoint)
                        && cable.handler().getAmountAsLong() <= endpoint.handler().getAmountAsLong()) {
                    continue;
                }
                candidates.add(endpoint);
            }
            if (candidates.isEmpty()) {
                continue;
            }
            int start = state.nextDestination(candidates.size());
            for (int index = 0; index < candidates.size(); index++) {
                EnergyCableTransfer.Endpoint endpoint = candidates.get((start + index) % candidates.size());
                int amount = (int) Math.min(transferRate(cable), cable.handler().getAmountAsLong());
                int moved = EnergyCableTransfer.move(cable.handler(), endpoint.handler(), amount);
                if (moved > 0) {
                    cable.state().recordPush(endpoint.handler(), tick);
                    if (isCableLike(endpoint.role())) {
                        endpoint.state().recordPull(cable.handler(), tick);
                    }
                    return moved;
                }
            }
        }
        return 0;
    }

    private static boolean canExtract(EnergyCableTransfer.Role role) {
        return role != EnergyCableTransfer.Role.COMPUTER;
    }

    private static boolean canInsert(EnergyCableTransfer.Role role) {
        return role != EnergyCableTransfer.Role.GENERATOR;
    }

    private static Direction direction(EnergyCableTransfer.Endpoint cable,
                                       EnergyCableTransfer.Endpoint endpoint,
                                       EnergyCableTransfer.TransferState state,
                                       List<EnergyCableTransfer.Endpoint> adjacent, long tick) {
        final Direction direction;
        if (endpoint.role() == EnergyCableTransfer.Role.COMPUTER) {
            direction = Direction.TO_ENDPOINT;
        } else if (endpoint.role() == EnergyCableTransfer.Role.GENERATOR) {
            direction = Direction.FROM_ENDPOINT;
        } else if (endpoint.role() == EnergyCableTransfer.Role.BATTERY && hasGeneratorSource(adjacent)) {
            direction = Direction.TO_ENDPOINT;
        } else if (endpoint.handler().getAmountAsLong() > cable.handler().getAmountAsLong()) {
            direction = Direction.FROM_ENDPOINT;
        } else {
            direction = Direction.TO_ENDPOINT;
        }
        if (direction == Direction.FROM_ENDPOINT && state.isLastDestination(endpoint.handler(), tick)) {
            return null;
        }
        if (direction == Direction.TO_ENDPOINT && state.isLastSource(endpoint.handler(), tick)) {
            return null;
        }
        return direction;
    }

    private static boolean hasGeneratorSource(List<EnergyCableTransfer.Endpoint> adjacent) {
        return adjacent.stream().anyMatch(endpoint -> endpoint.role() == EnergyCableTransfer.Role.GENERATOR
                && endpoint.handler().getAmountAsLong() > 0);
    }

    private static EnergyNetworkNode node(String id, EnergyCableTransfer.Endpoint endpoint, long rate) {
        long capacity = endpoint.handler().getCapacityAsLong();
        long operationRate = Math.min(rate, capacity);
        EnergyStore store = new EnergyStore(capacity, operationRate, operationRate,
                endpoint.handler().getAmountAsLong());
        EnergyNetworkNode.Role role = switch (endpoint.role()) {
            case GENERATOR -> EnergyNetworkNode.Role.GENERATOR;
            case CABLE -> EnergyNetworkNode.Role.CABLE;
            case TRANSFORMER -> EnergyNetworkNode.Role.TRANSFORMER;
            case BATTERY -> EnergyNetworkNode.Role.BATTERY;
            case COMPUTER -> EnergyNetworkNode.Role.CONSUMER;
            case OTHER -> EnergyNetworkNode.Role.CABLE;
        };
        if (role == EnergyNetworkNode.Role.TRANSFORMER) {
            return EnergyNetworkNode.transformer(id, store, endpoint.voltageTiers());
        }
        return new EnergyNetworkNode(id, store, role, endpoint.voltageTiers().iterator().next());
    }

    private static long transferRate(EnergyCableTransfer.Endpoint cable) {
        return cable.role() == EnergyCableTransfer.Role.TRANSFORMER ? EnergyConstants.TRANSFORMER_MAX_TRANSFER
                : EnergyConstants.CABLE_MAX_TRANSFER;
    }

    private static boolean isRelay(EnergyCableTransfer.Endpoint cable, EnergyCableTransfer.Endpoint endpoint) {
        return isCableLike(cable.role()) && isCableLike(endpoint.role());
    }

    private static boolean isCableLike(EnergyCableTransfer.Role role) {
        return role == EnergyCableTransfer.Role.CABLE || role == EnergyCableTransfer.Role.TRANSFORMER;
    }

    private record LegacyPull(EnergyCableTransfer.Endpoint endpoint, long amount) {
    }

    private enum Direction {
        FROM_ENDPOINT,
        TO_ENDPOINT
    }
}
