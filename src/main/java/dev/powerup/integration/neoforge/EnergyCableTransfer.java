package dev.powerup.integration.neoforge;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;

final class EnergyCableTransfer {
    enum Role {
        GENERATOR,
        CABLE,
        TRANSFORMER,
        BATTERY,
        COMPUTER,
        OTHER
    }

    record Endpoint(EnergyHandler handler, Role role, Set<Integer> voltageTiers, TransferState state) {
        public Endpoint(EnergyHandler handler, Role role) {
            this(handler, role, Set.of(1), new TransferState());
        }

        public Endpoint(EnergyHandler handler, Role role, TransferState state) {
            this(handler, role, Set.of(1), state);
        }

        public Endpoint(EnergyHandler handler, Role role, int voltageTier) {
            this(handler, role, Set.of(voltageTier), new TransferState());
        }

        public Endpoint(EnergyHandler handler, Role role, int voltageTier, TransferState state) {
            this(handler, role, Set.of(voltageTier), state);
        }

        public Endpoint(EnergyHandler handler, Role role, Set<Integer> voltageTiers) {
            this(handler, role, voltageTiers, new TransferState());
        }

        public Endpoint {
            if (handler == null || role == null || state == null) {
                throw new NullPointerException("Energy endpoint requires a handler, role, and transfer state");
            }
            if (voltageTiers == null || voltageTiers.isEmpty() || voltageTiers.size() > 4) {
                throw new IllegalArgumentException("An endpoint requires one to four voltage tiers");
            }
            TreeSet<Integer> tiers = new TreeSet<>();
            for (int tier : voltageTiers) {
                if (tier <= 0 || tier > 1_024) {
                    throw new IllegalArgumentException("Voltage tiers must be between 1 and 1024");
                }
                tiers.add(tier);
            }
            if (role != Role.TRANSFORMER && tiers.size() != 1) {
                throw new IllegalArgumentException("Only transformers may bridge multiple voltage tiers");
            }
            if (role == Role.TRANSFORMER && tiers.size() < 2) {
                throw new IllegalArgumentException("A transformer requires at least two voltage tiers");
            }
            voltageTiers = Collections.unmodifiableSet(tiers);
        }

        boolean compatibleWith(Endpoint other) {
            if (other == null) {
                return false;
            }
            for (int tier : voltageTiers) {
                if (other.voltageTiers.contains(tier)) {
                    return true;
                }
            }
            return false;
        }
    }

    record Result(boolean changed, long pulled, long pushed) {
    }

    static final class TransferState {
        private long tick = -1;
        private long planTick;
        private int sourceCursor;
        private int destinationCursor;
        private long lastSourceTick = Long.MIN_VALUE;
        private long lastDestinationTick = Long.MIN_VALUE;
        private WeakReference<EnergyHandler> lastSource = new WeakReference<>(null);
        private WeakReference<EnergyHandler> lastDestination = new WeakReference<>(null);

        long nextTick() {
            tick = tick == Long.MAX_VALUE ? 0 : tick + 1;
            return tick;
        }

        void beginTick(long tick) {
            if (tick < 0) {
                throw new IllegalArgumentException("Transfer tick must be non-negative");
            }
            this.tick = tick;
        }

        long nextPlanTick() {
            long result = planTick;
            planTick = planTick == Long.MAX_VALUE ? 0 : planTick + 1;
            return result;
        }

        int nextSource(int size) {
            int result = Math.floorMod(sourceCursor, size);
            sourceCursor = sourceCursor == Integer.MAX_VALUE ? 0 : sourceCursor + 1;
            return result;
        }

        int nextDestination(int size) {
            int result = Math.floorMod(destinationCursor, size);
            destinationCursor = destinationCursor == Integer.MAX_VALUE ? 0 : destinationCursor + 1;
            return result;
        }

        boolean isLastSource(EnergyHandler handler, long tick) {
            return lastSourceTick == tick && lastSource.get() == handler;
        }

        boolean isLastDestination(EnergyHandler handler, long tick) {
            return lastDestinationTick == tick && lastDestination.get() == handler;
        }

        void recordPull(EnergyHandler source, long tick) {
            lastSource = new WeakReference<>(source);
            lastSourceTick = tick;
        }

        void recordPush(EnergyHandler destination, long tick) {
            lastDestination = new WeakReference<>(destination);
            lastDestinationTick = tick;
        }
    }

    private EnergyCableTransfer() {
    }

    static boolean tick(EnergyHandler cable, List<Endpoint> adjacent) {
        return tickWithResult(cable, adjacent).changed();
    }

    static Result tickWithResult(EnergyHandler cable, List<Endpoint> adjacent) {
        return tickWithResult(new Endpoint(cable, Role.CABLE), adjacent);
    }

    static Result tickWithResult(Endpoint cable, List<Endpoint> adjacent) {
        return tickWithResult(cable, adjacent, new TransferState());
    }

    static Result tickWithResult(Endpoint cable, List<Endpoint> adjacent, TransferState state) {
        return tickWithResult(cable, adjacent, state, state.nextTick());
    }

    static Result tickWithResult(Endpoint cable, List<Endpoint> adjacent, TransferState state, long tick) {
        state.beginTick(tick);
        return EnergyNetworkAdapter.tick(cable, adjacent, state, tick);
    }

    static int move(EnergyHandler from, EnergyHandler to, int amount) {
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
