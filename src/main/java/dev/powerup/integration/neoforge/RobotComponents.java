package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.PowerUpMod;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;

public final class RobotComponents {
    public static final Identifier HARDWARE_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot_hardware");
    public static final DataComponentType<String> HARDWARE = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();

    private RobotComponents() {
    }
}
