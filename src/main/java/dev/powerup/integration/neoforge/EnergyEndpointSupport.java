package dev.powerup.integration.neoforge;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;

final class EnergyEndpointSupport {
    private EnergyEndpointSupport() {
    }

    static List<EnergyCableTransfer.Endpoint> adjacent(Level level, BlockPos pos) {
        List<EnergyCableTransfer.Endpoint> result = new ArrayList<>(6);
        for (Direction direction : Direction.values()) {
            BlockPos adjacentPos = pos.relative(direction);
            try {
                EnergyHandler handler = level.getCapability(Capabilities.Energy.BLOCK, adjacentPos,
                        direction.getOpposite());
                if (handler != null) {
                    EnergyCableTransfer.Endpoint endpoint = endpoint(handler, level.getBlockEntity(adjacentPos));
                    if (endpoint != null) {
                        result.add(endpoint);
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        return result;
    }

    static EnergyCableTransfer.Endpoint endpoint(EnergyHandler handler, BlockEntity blockEntity) {
        if (handler == null) {
            return null;
        }
        if (blockEntity instanceof CoalGeneratorBlockEntity || blockEntity instanceof RenewableGeneratorBlockEntity) {
            return new EnergyCableTransfer.Endpoint(handler, EnergyCableTransfer.Role.GENERATOR);
        }
        if (blockEntity instanceof TransformerBlockEntity transformer) {
            return transformer.endpoint(handler);
        }
        if (blockEntity instanceof EnergyCableBlockEntity cable) {
            return cable.endpoint(handler);
        }
        if (blockEntity instanceof BatteryBlockEntity) {
            return new EnergyCableTransfer.Endpoint(handler, EnergyCableTransfer.Role.BATTERY);
        }
        if (blockEntity instanceof ComputerBlockEntity) {
            return new EnergyCableTransfer.Endpoint(handler, EnergyCableTransfer.Role.COMPUTER);
        }
        return new EnergyCableTransfer.Endpoint(handler, EnergyCableTransfer.Role.OTHER);
    }
}
