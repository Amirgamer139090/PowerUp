package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.PowerUpMod;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;

public final class RobotComponents {
    public static final Identifier HARDWARE_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot_hardware");
    public static final Identifier PROGRAM_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot_program");
    public static final Identifier OWNER_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot_owner");
    public static final Identifier DIRECTION_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot_direction");
    public static final DataComponentType<String> HARDWARE = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();
    public static final DataComponentType<String> PROGRAM = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();
    public static final DataComponentType<String> OWNER = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();
    public static final DataComponentType<String> DIRECTION = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();

    private RobotComponents() {
    }
}
