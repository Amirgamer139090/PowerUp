package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import java.util.List;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;

final class EnergyCableTransfer {
    enum Role {
        GENERATOR,
        CABLE,
        BATTERY,
        COMPUTER,
        OTHER
    }

    record Endpoint(EnergyHandler handler, Role role) {
        Endpoint {
            if (handler == null || role == null) {
                throw new NullPointerException("Energy endpoint requires a handler and role");
            }
        }
    }

    private static final Role[] SOURCE_PRIORITY = {
            Role.GENERATOR, Role.CABLE, Role.OTHER, Role.BATTERY
    };
    private static final Role[] CHARGE_DESTINATIONS = {
            Role.BATTERY, Role.COMPUTER, Role.CABLE, Role.OTHER
    };
    private static final Role[] DISCHARGE_DESTINATIONS = {
            Role.COMPUTER, Role.OTHER, Role.CABLE, Role.BATTERY
    };

    private EnergyCableTransfer() {
    }

    static boolean tick(EnergyHandler cable, List<Endpoint> adjacent) {
        boolean changed = false;
        Endpoint source = null;
        if (cable.getAmountAsLong() <= 0) {
            source = pull(cable, adjacent);
            changed = source != null;
        }
        if (cable.getAmountAsLong() > 0) {
            changed |= push(cable, adjacent, source);
        }
        return changed;
    }

    private static Endpoint pull(EnergyHandler cable, List<Endpoint> adjacent) {
        for (Role role : SOURCE_PRIORITY) {
            for (Endpoint endpoint : adjacent) {
                if (endpoint.role() != role || endpoint.handler() == cable
                        || !canExtract(role) || endpoint.handler().getAmountAsLong() <= 0) {
                    continue;
                }
                int amount = (int) Math.min(EnergyConstants.CABLE_MAX_TRANSFER,
                        cable.getCapacityAsLong() - cable.getAmountAsLong());
                if (move(endpoint.handler(), cable, amount) > 0) {
                    return endpoint;
                }
            }
        }
        return null;
    }

    private static boolean push(EnergyHandler cable, List<Endpoint> adjacent, Endpoint source) {
        Role[] priorities = source != null && source.role() == Role.BATTERY
                ? DISCHARGE_DESTINATIONS : CHARGE_DESTINATIONS;
        for (Role role : priorities) {
            for (Endpoint endpoint : adjacent) {
                if (endpoint.role() != role || endpoint.handler() == cable
                        || (source != null && endpoint.handler() == source.handler())
                        || !canInsert(role)) {
                    continue;
                }
                int amount = (int) Math.min(EnergyConstants.CABLE_MAX_TRANSFER,
                        cable.getAmountAsLong());
                if (move(cable, endpoint.handler(), amount) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean canExtract(Role role) {
        return role != Role.COMPUTER;
    }

    private static boolean canInsert(Role role) {
        return role != Role.GENERATOR;
    }

    private static int move(EnergyHandler from, EnergyHandler to, int amount) {
        if (amount <= 0) {
            return 0;
        }
        try {
            return EnergyHandlerUtil.move(from, to, amount, null);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }
}
