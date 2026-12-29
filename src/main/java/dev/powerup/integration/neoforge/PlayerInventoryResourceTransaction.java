package dev.powerup.integration.neoforge;

import dev.powerup.hardware.manufacturing.ManufacturingEnergy;
import dev.powerup.hardware.manufacturing.ManufacturingEnergyUnit;
import dev.powerup.hardware.manufacturing.ManufacturingMaterial;
import dev.powerup.hardware.manufacturing.ManufacturingResourceException;
import dev.powerup.hardware.manufacturing.ManufacturingResourceRequest;
import dev.powerup.hardware.manufacturing.ManufacturingResourceReservation;
import dev.powerup.hardware.manufacturing.ManufacturingResourceState;
import dev.powerup.hardware.manufacturing.ManufacturingResourceTransaction;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.server.level.ServerPlayer;

final class PlayerInventoryResourceTransaction implements ManufacturingResourceTransaction {
    private static final int MAX_REFUND_STACKS = 2_048;

    private final ServerPlayer player;
    private final dev.powerup.hardware.manufacturing.ManufacturingResourceLedger energy;

    PlayerInventoryResourceTransaction(ServerPlayer player,
                                       dev.powerup.hardware.manufacturing.ManufacturingResourceLedger energy) {
        this.player = Objects.requireNonNull(player, "player");
        this.energy = Objects.requireNonNull(energy, "energy");
    }

    @Override
    public ManufacturingResourceReservation reserve(ManufacturingResourceRequest request) {
        Objects.requireNonNull(request, "request");
        for (ManufacturingMaterial material : request.materials()) {
            if (balance(material.resourceId()) < material.quantity()) {
                throw new ManufacturingResourceException("INSUFFICIENT_MATERIALS",
                        "Player inventory lacks material: " + material.resourceId());
            }
        }
        if (request.energy().isPresent()) {
            ManufacturingEnergy required = request.energy().orElseThrow();
            if (!energy.supportedEnergyUnits().contains(required.unit())) {
                throw new ManufacturingResourceException("UNSUPPORTED_ENERGY_UNIT",
                        "Energy unit is not supported: " + required.unit());
            }
            if (energy.balance(required.unit()) < required.amount()) {
                throw new ManufacturingResourceException("INSUFFICIENT_ENERGY", "Insufficient station energy");
            }
        }
        ManufacturingResourceReservation energyReservation = request.energy().isPresent()
                ? energy.reserve(new ManufacturingResourceRequest(List.of(), request.energy())) : null;
        try {
            consumeMaterials(request);
        } catch (RuntimeException error) {
            if (energyReservation != null) {
                energyReservation.rollback();
            }
            throw error;
        }
        return new PlayerReservation(request, energyReservation);
    }

    @Override
    public long balance(String resourceId) {
        Item expected = item(resourceId);
        if (expected == null) {
            return 0;
        }
        long count = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (is(stack, expected, resourceId)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    @Override
    public long balance(ManufacturingEnergyUnit unit) {
        return energy.balance(unit);
    }

    @Override
    public Set<ManufacturingEnergyUnit> supportedEnergyUnits() {
        return energy.supportedEnergyUnits();
    }

    @Override
    public void refund(ManufacturingResourceRequest request) {
        refundMaterials(request.materials());
        request.energy().ifPresent(amount -> energy.refund(
                new ManufacturingResourceRequest(List.of(), java.util.Optional.of(amount))));
    }

    private void consumeMaterials(ManufacturingResourceRequest request) {
        Map<String, Long> consumed = new TreeMap<>();
        try {
            for (ManufacturingMaterial material : request.materials()) {
                Item expected = item(material.resourceId());
                long remaining = material.quantity();
                for (int slot = 0; slot < player.getInventory().getContainerSize() && remaining > 0; slot++) {
                    ItemStack stack = player.getInventory().getItem(slot);
                    if (!is(stack, expected, material.resourceId())) {
                        continue;
                    }
                    int removed = (int) Math.min(remaining, stack.getCount());
                    stack.shrink(removed);
                    remaining -= removed;
                    consumed.merge(material.resourceId(), (long) removed, Long::sum);
                }
                if (remaining > 0) {
                    throw new ManufacturingResourceException("INSUFFICIENT_MATERIALS",
                            "Player inventory changed during material reservation");
                }
            }
            player.getInventory().setChanged();
        } catch (RuntimeException error) {
            refundMaterials(consumed.entrySet().stream().map(entry ->
                    ManufacturingMaterial.of(entry.getKey(), entry.getValue())).toList());
            throw error;
        }
    }

    private void refundMaterials(List<ManufacturingMaterial> materials) {
        int stacks = 0;
        for (ManufacturingMaterial material : materials) {
            Item item = item(material.resourceId());
            if (item == null) {
                throw new ManufacturingResourceException("RESOURCE_REFUND_FAILED",
                        "Cannot resolve material for refund: " + material.resourceId());
            }
            long remaining = material.quantity();
            while (remaining > 0) {
                if (++stacks > MAX_REFUND_STACKS) {
                    throw new ManufacturingResourceException("RESOURCE_REFUND_LIMIT",
                            "Refund exceeds the bounded stack count");
                }
                int count = (int) Math.min(remaining, item.getDefaultMaxStackSize());
                ItemStack remainingStack = new ItemStack(item, count);
                player.getInventory().add(remainingStack);
                if (!remainingStack.isEmpty()) {
                    player.drop(remainingStack, false);
                }
                remaining -= count;
            }
        }
        player.getInventory().setChanged();
    }

    private static Item item(String resourceId) {
        Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(resourceId));
        return item == null || item == Items.AIR ? null : item;
    }

    private static boolean is(ItemStack stack, Item expected, String resourceId) {
        if (stack.isEmpty() || stack.getItem() != expected || !stack.getComponentsPatch().isEmpty()) {
            return false;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key != null && key.toString().equals(resourceId);
    }

    private final class PlayerReservation implements ManufacturingResourceReservation {
        private final ManufacturingResourceRequest request;
        private final ManufacturingResourceReservation energyReservation;
        private ManufacturingResourceState state = ManufacturingResourceState.RESERVED;

        private PlayerReservation(ManufacturingResourceRequest request,
                                  ManufacturingResourceReservation energyReservation) {
            this.request = request;
            this.energyReservation = energyReservation;
        }

        @Override
        public boolean commit() {
            if (state != ManufacturingResourceState.RESERVED) {
                return false;
            }
            if (energyReservation != null && !energyReservation.commit()) {
                state = ManufacturingResourceState.RECOVERY_REQUIRED;
                return false;
            }
            state = ManufacturingResourceState.COMMITTED;
            return true;
        }

        @Override
        public boolean rollback() {
            if (state == ManufacturingResourceState.RELEASED || state == ManufacturingResourceState.RECOVERY_REQUIRED) {
                return false;
            }
            boolean released = true;
            try {
                refundMaterials(request.materials());
            } catch (RuntimeException error) {
                released = false;
            }
            try {
                if (energyReservation != null && !energyReservation.rollback()) {
                    released = false;
                }
            } catch (RuntimeException error) {
                released = false;
            }
            state = released ? ManufacturingResourceState.RELEASED : ManufacturingResourceState.RECOVERY_REQUIRED;
            return released;
        }

        @Override
        public ManufacturingResourceState state() {
            return state;
        }
    }
}
