package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.RenewableEnvironment;
import dev.powerup.runtime.energy.RenewableGeneratorType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

final class RenewableEnvironmentSampler {
    private RenewableEnvironmentSampler() {
    }

    static RenewableEnvironment sample(Level level, BlockPos pos, RenewableGeneratorType type) {
        int dayTime = (int) Math.floorMod(level.getDayTime(), 24_000L);
        int daylight = dayTime < 12_000 ? 100 : 0;
        boolean skyVisible = hasSkyAccess(level, pos);
        int rainfall = Math.round(level.getRainLevel(1.0F) * 100);
        if (level.isRainingAt(pos)) {
            rainfall = Math.max(rainfall, 50);
        }
        rainfall = clampPercent(rainfall);
        if (type == RenewableGeneratorType.SOLAR_PANEL) {
            return new RenewableEnvironment(daylight, skyVisible, rainfall, 0, 0, false, 0);
        }
        if (type == RenewableGeneratorType.WIND_TURBINE) {
            int wind = clampPercent(25 + rainfall / 2 + (level.isThundering() ? 25 : 0));
            return new RenewableEnvironment(daylight, skyVisible, rainfall, wind, exposure(level, pos), false, 0);
        }
        WaterSample water = water(level, pos);
        return new RenewableEnvironment(daylight, skyVisible, rainfall, 0, 0, water.connected(), water.flow());
    }

    private static boolean hasSkyAccess(Level level, BlockPos pos) {
        for (int distance = 1; distance <= 3; distance++) {
            BlockPos check = pos.above(distance);
            if (!level.isLoaded(check) || !level.getBlockState(check).isAir()) {
                return false;
            }
        }
        return true;
    }

    private static int exposure(Level level, BlockPos pos) {
        int exposed = 0;
        for (Direction direction : Direction.values()) {
            BlockPos check = pos.relative(direction);
            if (level.isLoaded(check) && level.getBlockState(check).isAir()) {
                exposed++;
            }
        }
        return Math.min(3, exposed);
    }

    private static WaterSample water(Level level, BlockPos pos) {
        boolean connected = false;
        int flow = 0;
        for (Direction direction : Direction.values()) {
            BlockPos check = pos.relative(direction);
            if (!level.isLoaded(check)) {
                continue;
            }
            FluidState fluid = level.getFluidState(check);
            if (!fluid.is(FluidTags.WATER) || fluid.getAmount() <= 0) {
                continue;
            }
            connected = true;
            int current = fluid.isSourceOfType(Fluids.WATER) ? 100 : Math.max(1, fluid.getAmount() * 100 / 8);
            flow = Math.max(flow, current);
        }
        return new WaterSample(connected, flow);
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private record WaterSample(boolean connected, int flow) {
    }
}
