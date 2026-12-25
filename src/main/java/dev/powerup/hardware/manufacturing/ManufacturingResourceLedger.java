package dev.powerup.hardware.manufacturing;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class ManufacturingResourceLedger implements ManufacturingResourceTransaction {
    private final TreeMap<String, Long> materials = new TreeMap<>();
    private final EnumMap<ManufacturingEnergyUnit, Long> energy = new EnumMap<>(ManufacturingEnergyUnit.class);

    public static ManufacturingResourceLedger withDefaults() {
        ManufacturingResourceLedger ledger = new ManufacturingResourceLedger();
        ledger.grant("minecraft:iron_ingot", 64);
        ledger.grant("minecraft:redstone", 64);
        ledger.grant("minecraft:gold_ingot", 64);
        ledger.grant(ManufacturingEnergy.of(100_000, ManufacturingEnergyUnit.RF));
        return ledger;
    }

    public synchronized void grant(String resourceId, long quantity) {
        ManufacturingSupport.resourceId(resourceId);
        ManufacturingSupport.quantity("quantity", quantity, true);
        long updated = Math.addExact(materials.getOrDefault(resourceId, 0L), quantity);
        if (updated > ManufacturingLimits.MAX_QUANTITY) {
            throw new ManufacturingResourceException("RESOURCE_LIMIT_EXCEEDED", "Material balance exceeds its bound");
        }
        materials.put(resourceId, updated);
    }

    public synchronized void grant(ManufacturingEnergy amount) {
        Objects.requireNonNull(amount, "amount");
        long updated = Math.addExact(energy.getOrDefault(amount.unit(), 0L), amount.amount());
        if (updated > ManufacturingLimits.MAX_QUANTITY) {
            throw new ManufacturingResourceException("RESOURCE_LIMIT_EXCEEDED", "Energy balance exceeds its bound");
        }
        energy.put(amount.unit(), updated);
    }

    @Override
    public synchronized ManufacturingResourceReservation reserve(ManufacturingResourceRequest request) {
        Objects.requireNonNull(request, "request");
        for (ManufacturingMaterial material : request.materials()) {
            if (balance(material.resourceId()) < material.quantity()) {
                throw new ManufacturingResourceException("INSUFFICIENT_MATERIALS",
                        "Insufficient material: " + material.resourceId());
            }
        }
        if (request.energy().isPresent()) {
            ManufacturingEnergy required = request.energy().orElseThrow();
            if (!energy.containsKey(required.unit())) {
                throw new ManufacturingResourceException("UNSUPPORTED_ENERGY_UNIT",
                        "Energy unit is not supported: " + required.unit());
            }
            if (balance(required.unit()) < required.amount()) {
                throw new ManufacturingResourceException("INSUFFICIENT_ENERGY", "Insufficient manufacturing energy");
            }
        }
        for (ManufacturingMaterial material : request.materials()) {
            materials.put(material.resourceId(), balance(material.resourceId()) - material.quantity());
        }
        request.energy().ifPresent(required -> energy.put(required.unit(), balance(required.unit()) - required.amount()));
        return new LedgerReservation(request);
    }

    @Override
    public synchronized long balance(String resourceId) {
        return materials.getOrDefault(ManufacturingSupport.resourceId(resourceId), 0L);
    }

    @Override
    public synchronized long balance(ManufacturingEnergyUnit unit) {
        return energy.getOrDefault(Objects.requireNonNull(unit, "unit"), 0L);
    }

    @Override
    public synchronized Set<ManufacturingEnergyUnit> supportedEnergyUnits() {
        return energy.isEmpty() ? Set.of() : EnumSet.copyOf(energy.keySet());
    }

    @Override
    public synchronized void refund(ManufacturingResourceRequest request) {
        Objects.requireNonNull(request, "request");
        for (ManufacturingMaterial material : request.materials()) {
            if (balance(material.resourceId()) > ManufacturingLimits.MAX_QUANTITY - material.quantity()) {
                throw new ManufacturingResourceException("RESOURCE_LIMIT_EXCEEDED",
                        "Material refund would exceed its bound");
            }
        }
        if (request.energy().isPresent()) {
            ManufacturingEnergy amount = request.energy().orElseThrow();
            if (balance(amount.unit()) > ManufacturingLimits.MAX_QUANTITY - amount.amount()) {
                throw new ManufacturingResourceException("RESOURCE_LIMIT_EXCEEDED",
                        "Energy refund would exceed its bound");
            }
        }
        for (ManufacturingMaterial material : request.materials()) {
            grant(material.resourceId(), material.quantity());
        }
        request.energy().ifPresent(this::grant);
    }

    public synchronized ManufacturingResourceLedgerSnapshot snapshot() {
        List<ManufacturingMaterial> materialSnapshot = new ArrayList<>();
        materials.forEach((id, quantity) -> {
            if (quantity > 0) {
                materialSnapshot.add(ManufacturingMaterial.of(id, quantity));
            }
        });
        List<ManufacturingEnergy> energySnapshot = new ArrayList<>();
        energy.forEach((unit, quantity) -> energySnapshot.add(ManufacturingEnergy.of(quantity, unit)));
        return new ManufacturingResourceLedgerSnapshot(materialSnapshot, energySnapshot);
    }

    public synchronized void restore(ManufacturingResourceLedgerSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        materials.clear();
        energy.clear();
        for (ManufacturingMaterial material : snapshot.materials()) {
            grant(material.resourceId(), material.quantity());
        }
        for (ManufacturingEnergy amount : snapshot.energy()) {
            grant(amount);
        }
    }

    private final class LedgerReservation implements ManufacturingResourceReservation {
        private final ManufacturingResourceRequest request;
        private ManufacturingResourceState state = ManufacturingResourceState.RESERVED;

        private LedgerReservation(ManufacturingResourceRequest request) {
            this.request = request;
        }

        @Override
        public synchronized boolean commit() {
            if (state != ManufacturingResourceState.RESERVED) {
                return false;
            }
            state = ManufacturingResourceState.COMMITTED;
            return true;
        }

        @Override
        public synchronized boolean rollback() {
            if (state == ManufacturingResourceState.RELEASED || state == ManufacturingResourceState.RECOVERY_REQUIRED) {
                return false;
            }
            refund(request);
            state = ManufacturingResourceState.RELEASED;
            return true;
        }

        @Override
        public synchronized ManufacturingResourceState state() {
            return state;
        }
    }
}
